package com.bbacore.reporting.rep

import com.bbacore.platform.api.error.AccessErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.ListResponse
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import io.swagger.v3.oas.annotations.media.Schema
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate
import java.util.UUID

/** UC-REP-025: the kinds of the treasury tray, each with its own document's read code (BR-TRE-025). */
internal enum class TrayKind(
    val readCode: String,
    /** Whether [readCode] alone opens the tray (E2). A sales reading code does not: it only adds its kind for who already opens it. */
    val opens: Boolean = true,
) {
    SUPPLIER_PAYMENT(RepCodes.PAYMENT_READ),
    SAT_PAYMENT(RepCodes.PAYMENT_READ),
    ADVANCE_REFUND(RepCodes.ADVANCE_READ),
    RECEIPT(RepCodes.RECEIPT_READ),
    RECEIPT_RETURN(RepCodes.RECEIPT_READ),
    CASH_DEPOSIT(RepCodes.CASH_READ),

    /** Since slice 14e: the bank's credit (or its absence) of a deposit in transit, read as the deposits are (UC-POS-023). */
    CASH_DEPOSIT_CONFIRMATION(RepCodes.CASH_READ),
    CASH_DEPOSIT_CORRECTION(RepCodes.CASH_READ),
    CASH_SHORTAGE_REPAYMENT(RepCodes.CASH_READ),
    CARD_SETTLEMENT(RepCodes.BANK_READ),
    BANK_MOVEMENT(RepCodes.BANK_READ),

    /** V344 T-REF: the money a credit note on a sale gave back, in cash at the till or to a bank account (BR-SAL-040). */
    SALE_NOTE_REFUND(RepCodes.SALE_READ, opens = false),

    /** V344 T-REF: a refund to a customer of what is owed on a credit sale, by cheque or transfer (BR-SAL-051). */
    CUSTOMER_REFUND(RepCodes.CUSTOMER_REFUND_READ),
}

/** The cash's way: in, out, or between the company's own cash and banks. */
internal enum class TrayDirection { ENTRADA, SALIDA, TRASPASO }

/** The tray's common status; the document's own is `documentStatus`. */
internal enum class TrayStatus { PENDIENTE, CONTABILIZADO, RECHAZADO, ANULADO }

internal data class TrayBankAccount(
    val id: UUID,
    val name: String,
)

@Schema(description = "UC-REP-025: a payment or a collection; `linkId` is the id of the page that shows it")
internal data class TrayRow(
    val kind: TrayKind,
    val id: UUID,
    val number: String,
    val date: LocalDate,
    val direction: TrayDirection,
    val amount: Long,
    val bankAccount: TrayBankAccount?,
    val party: String?,
    val status: TrayStatus,
    val documentStatus: String,
    @field:Schema(
        description =
            "The receipt of a returned cheque; the cash session of a deposit, its confirmation, its correction or a repayment; " +
                "else the id",
    )
    val linkId: UUID,
)

internal class TrayFilter(
    val from: LocalDate,
    val to: LocalDate,
    val kinds: Set<TrayKind>,
    val bankAccountId: UUID?,
    val statuses: Set<TrayStatus>,
)

/**
 * UC-REP-025: the treasury tray (slice 14g, BR-TRE-025). Read only: one `UNION ALL` of the kinds the session may read, each branch
 * on its document's date (through its table's date index, but for the deposits, their confirmations and corrections and the cheque
 * returns, which have none: small tables, read by tenant), then the bank account and status filters, sorted by date (newest first),
 * kind, number and id.
 */
@Service
internal class TreasuryTrayService(
    private val jdbc: JdbcClient,
) {
    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        filter: TrayFilter,
        session: CurrentSession,
    ): ListResponse<TrayRow> {
        val readable = TrayKind.entries.filter { it.readCode in session.permissions }.toSet()
        // E2: none of the codes that open it (BR-TRE-025: `sale.read` alone does not).
        if (readable.none { it.opens }) throw ApiException(AccessErrorCode.AUTH_FORBIDDEN)
        val kinds = if (filter.kinds.isEmpty()) readable else filter.kinds intersect readable
        if (kinds.isEmpty()) return ListResponse(emptyList(), PageInfo(size = request.size, hasNext = false))
        val conditions = mutableListOf<String>()
        val params =
            mutableMapOf<String, Any?>(
                "tenant" to TenantContext.require(),
                "from" to filter.from,
                "to" to filter.to,
                "limit" to request.size + 1,
                "offset" to request.offset,
            )
        filter.bankAccountId?.let {
            conditions += "(u.bank_account_id = :bank OR u.destination_id = :bank)"
            params["bank"] = it
        }
        if (filter.statuses.isNotEmpty()) {
            conditions += "u.status IN (${filter.statuses.joinToString { "'${it.name}'" }})"
        }
        val union = kinds.sortedBy { it.ordinal }.joinToString(" UNION ALL ") { BRANCHES.getValue(it) }
        val descending = request.sort.firstOrNull()?.descending ?: true
        val order = if (descending) "u.date DESC, u.kind, u.number DESC, u.id DESC" else "u.date, u.kind, u.number, u.id"
        val rows =
            jdbc
                .sql(
                    "SELECT u.*, b.name AS bank_name FROM ($union) u " +
                        "LEFT JOIN bank_account b ON b.tenant_id = :tenant AND b.id = u.bank_account_id" +
                        (if (conditions.isEmpty()) "" else " WHERE ${conditions.joinToString(" AND ")}") +
                        " ORDER BY $order LIMIT :limit OFFSET :offset",
                ).params(params)
                .query { rs, _ ->
                    TrayRow(
                        kind = TrayKind.valueOf(rs.getString("kind")),
                        id = rs.getObject("id", UUID::class.java),
                        number = rs.getString("number"),
                        date = rs.getObject("date", LocalDate::class.java),
                        direction = TrayDirection.valueOf(rs.getString("direction")),
                        amount = rs.getLong("amount"),
                        bankAccount =
                            rs.getObject("bank_account_id", UUID::class.java)?.let { TrayBankAccount(it, rs.getString("bank_name")) },
                        party = rs.getString("party"),
                        status = TrayStatus.valueOf(rs.getString("status")),
                        documentStatus = rs.getString("document_status"),
                        linkId = rs.getObject("link_id", UUID::class.java),
                    )
                }.list()
        return ListResponse(rows.take(request.size), PageInfo(size = request.size, hasNext = rows.size > request.size))
    }

    internal companion object {
        /** The longest range a request reads (UC-REP-025 E1). */
        const val MAX_DAYS = 366L

        private const val COLUMNS =
            "kind, id, number, date, direction, amount, bank_account_id, destination_id, party, status, document_status, link_id"

        private fun branch(
            kind: TrayKind,
            select: String,
        ): Pair<TrayKind, String> = kind to "SELECT * FROM (SELECT $select) AS ${kind.name.lowercase()} ($COLUMNS)"

        private const val LIVE_PENDING =
            "CASE %s WHEN 'PENDIENTE_APROBACION' THEN 'PENDIENTE' ELSE %s END"

        /**
         * One branch per kind, each naming the tenant and the range on the document's own date. The numbers are
         * compared in the "C" collation, as the documents' own columns are.
         */
        val BRANCHES: Map<TrayKind, String> =
            mapOf(
                branch(
                    TrayKind.SUPPLIER_PAYMENT,
                    "'SUPPLIER_PAYMENT', p.id, p.number COLLATE \"C\", p.payment_date, 'SALIDA', p.bank_amount, p.bank_account_id, " +
                        "NULL::uuid, coalesce(s.legal_name, e.name), ${LIVE_PENDING.format("p.status", "p.status")}, p.status, p.id " +
                        // Since slice 14c-2 a payment may be an employee's: the party is its supplier's name or the employee's name (TREASURY-12).
                        "FROM supplier_payment p LEFT JOIN supplier s ON s.tenant_id = p.tenant_id AND s.id = p.supplier_id " +
                        "LEFT JOIN employee e ON e.tenant_id = p.tenant_id AND e.id = p.employee_id " +
                        "WHERE p.tenant_id = :tenant AND p.payment_date BETWEEN :from AND :to",
                ),
                branch(
                    TrayKind.SAT_PAYMENT,
                    "'SAT_PAYMENT', p.id, p.number COLLATE \"C\", p.payment_date, 'SALIDA', p.total, p.bank_account_id, NULL::uuid, " +
                        "'SAT', ${LIVE_PENDING.format("p.status", "p.status")}, p.status, p.id FROM sat_payment p " +
                        "WHERE p.tenant_id = :tenant AND p.payment_date BETWEEN :from AND :to",
                ),
                branch(
                    TrayKind.ADVANCE_REFUND,
                    "'ADVANCE_REFUND', r.id, r.number COLLATE \"C\", r.refund_date, 'ENTRADA', r.amount, r.bank_account_id, NULL::uuid, " +
                        "s.legal_name, r.status, r.status, r.id FROM advance_refund r " +
                        "JOIN advance a ON a.tenant_id = r.tenant_id AND a.id = r.advance_id " +
                        "LEFT JOIN supplier s ON s.tenant_id = a.tenant_id AND s.id = a.supplier_id " +
                        "WHERE r.tenant_id = :tenant AND r.refund_date BETWEEN :from AND :to",
                ),
                branch(
                    TrayKind.RECEIPT,
                    "'RECEIPT', r.id, r.number COLLATE \"C\", r.receipt_date, 'ENTRADA', r.amount, r.bank_account_id, NULL::uuid, " +
                        "c.legal_name, CASE r.status WHEN 'ANULADO' THEN 'ANULADO' ELSE 'CONTABILIZADO' END, r.status, r.id " +
                        "FROM receipt r JOIN customer c ON c.tenant_id = r.tenant_id AND c.id = r.customer_id " +
                        "WHERE r.tenant_id = :tenant AND r.receipt_date BETWEEN :from AND :to",
                ),
                branch(
                    TrayKind.RECEIPT_RETURN,
                    "'RECEIPT_RETURN', t.id, r.number COLLATE \"C\", t.return_date, 'SALIDA', t.amount, r.bank_account_id, NULL::uuid, " +
                        "c.legal_name, CASE t.status WHEN 'ANULADA' THEN 'ANULADO' ELSE 'CONTABILIZADO' END, t.status, r.id " +
                        "FROM receipt_return t JOIN receipt r ON r.tenant_id = t.tenant_id AND r.id = t.receipt_id " +
                        "JOIN customer c ON c.tenant_id = r.tenant_id AND c.id = r.customer_id " +
                        "WHERE t.tenant_id = :tenant AND t.return_date BETWEEN :from AND :to",
                ),
                // A deposit moves cash within the company's cash: to the bank before slice 14e, to the transit account since
                // (`in_transit`, which names the intended bank as its destination only: the bank holds nothing until the confirmation).
                branch(
                    TrayKind.CASH_DEPOSIT,
                    "'CASH_DEPOSIT', d.id, d.slip_reference COLLATE \"C\", d.deposit_date, 'TRASPASO', d.amount, " +
                        "CASE WHEN d.in_transit THEN NULL ELSE d.bank_account_id END, " +
                        "CASE WHEN d.in_transit THEN d.bank_account_id END, NULL::text, " +
                        "CASE d.status WHEN 'ANULADO' THEN 'ANULADO' ELSE 'CONTABILIZADO' END, d.status, " +
                        "d.cash_session_id FROM cash_deposit d WHERE d.tenant_id = :tenant AND d.deposit_date BETWEEN :from AND :to",
                ),
                // Slice 14e (UC-POS-021): the collection the bank credits, on its account; never credited, the deposit's amount
                // leaves the cash (the EG entry's debit to the difference). It writes no bank movement, so nothing is counted twice.
                branch(
                    TrayKind.CASH_DEPOSIT_CONFIRMATION,
                    "'CASH_DEPOSIT_CONFIRMATION', c.id, d.slip_reference COLLATE \"C\", c.confirmation_date, " +
                        "CASE c.kind WHEN 'ACREDITADO' THEN 'ENTRADA' ELSE 'SALIDA' END, " +
                        "CASE c.kind WHEN 'ACREDITADO' THEN c.credited_amount ELSE d.amount END, c.bank_account_id, NULL::uuid, " +
                        "NULL::text, CASE c.status WHEN 'ANULADA' THEN 'ANULADO' ELSE 'CONTABILIZADO' END, c.status, d.cash_session_id " +
                        "FROM cash_deposit_confirmation c JOIN cash_deposit d ON d.tenant_id = c.tenant_id AND d.id = c.cash_deposit_id " +
                        "WHERE c.tenant_id = :tenant AND c.confirmation_date BETWEEN :from AND :to",
                ),
                branch(
                    TrayKind.CASH_DEPOSIT_CORRECTION,
                    "'CASH_DEPOSIT_CORRECTION', k.id, d.slip_reference COLLATE \"C\", k.correction_date, " +
                        "CASE k.kind WHEN 'OTRA_CUENTA' THEN 'TRASPASO' WHEN 'FALTANTE' THEN 'SALIDA' ELSE 'ENTRADA' END, k.amount, " +
                        // From the deposit's bank; a move to another account names that one as its destination (UC-REP-025).
                        "d.bank_account_id, k.target_bank_account_id, NULL::text, " +
                        "CASE k.status WHEN 'ANULADA' THEN 'ANULADO' ELSE 'CONTABILIZADO' END, k.status, k.cash_session_id " +
                        "FROM cash_deposit_correction k JOIN cash_deposit d ON d.tenant_id = k.tenant_id AND d.id = k.cash_deposit_id " +
                        "WHERE k.tenant_id = :tenant AND k.correction_date BETWEEN :from AND :to",
                ),
                branch(
                    TrayKind.CASH_SHORTAGE_REPAYMENT,
                    "'CASH_SHORTAGE_REPAYMENT', f.id, f.number COLLATE \"C\", f.repayment_date, 'ENTRADA', f.amount, NULL::uuid, " +
                        "NULL::uuid, NULL::text, CASE f.status WHEN 'ANULADO' THEN 'ANULADO' ELSE 'CONTABILIZADO' END, f.status, " +
                        "f.cash_session_id FROM cash_shortage_repayment f " +
                        "WHERE f.tenant_id = :tenant AND f.repayment_date BETWEEN :from AND :to",
                ),
                branch(
                    TrayKind.CARD_SETTLEMENT,
                    "'CARD_SETTLEMENT', s.id, s.processor_reference COLLATE \"C\", s.settlement_date, 'ENTRADA', s.net, " +
                        "s.bank_account_id, NULL::uuid, s.processor, " +
                        "CASE s.status WHEN 'ANULADA' THEN 'ANULADO' ELSE 'CONTABILIZADO' END, s.status, s.id FROM card_settlement s " +
                        "WHERE s.tenant_id = :tenant AND s.settlement_date BETWEEN :from AND :to",
                ),
                branch(
                    TrayKind.BANK_MOVEMENT,
                    "'BANK_MOVEMENT', m.id, m.bank_reference COLLATE \"C\", m.movement_date, " +
                        "CASE m.kind WHEN 'DEPOSITO' THEN 'ENTRADA' WHEN 'NOTA_CREDITO_BANCARIA' THEN 'ENTRADA' " +
                        "WHEN 'TRANSFERENCIA' THEN 'TRASPASO' ELSE 'SALIDA' END, m.amount, m.bank_account_id, " +
                        "m.destination_bank_account_id, NULL::text, " +
                        "CASE m.status WHEN 'ANULADO' THEN 'ANULADO' ELSE 'CONTABILIZADO' END, m.status, m.id FROM bank_movement m " +
                        "WHERE m.tenant_id = :tenant AND m.movement_date BETWEEN :from AND :to",
                ),
                // V344 T-REF: only the credit notes that pay money out; one that lowers the sale's balance moves none. A withdrawn
                // request, never posted, is listed as rejected.
                branch(
                    TrayKind.SALE_NOTE_REFUND,
                    "'SALE_NOTE_REFUND', n.id, n.number COLLATE \"C\", n.note_date, 'SALIDA', n.total, n.bank_account_id, NULL::uuid, " +
                        "n.receiver_name, CASE n.status WHEN 'PENDIENTE' THEN 'PENDIENTE' WHEN 'AUTORIZADA' THEN 'CONTABILIZADO' " +
                        "WHEN 'ANULADA' THEN 'ANULADO' ELSE 'RECHAZADO' END, n.status, n.id FROM sale_note n " +
                        "WHERE n.tenant_id = :tenant AND n.note_date BETWEEN :from AND :to " +
                        "AND n.type = 'NCV' AND n.refund_form IN ('EFECTIVO', 'BANCO')",
                ),
                // V344 T-REF: a withdrawn request, never posted, is listed as rejected.
                branch(
                    TrayKind.CUSTOMER_REFUND,
                    "'CUSTOMER_REFUND', f.id, f.number COLLATE \"C\", f.refund_date, 'SALIDA', f.amount, f.bank_account_id, NULL::uuid, " +
                        "f.payee_name, CASE f.status WHEN 'PENDIENTE' THEN 'PENDIENTE' WHEN 'CONTABILIZADO' THEN 'CONTABILIZADO' " +
                        "WHEN 'ANULADO' THEN 'ANULADO' ELSE 'RECHAZADO' END, f.status, f.id FROM customer_refund f " +
                        "WHERE f.tenant_id = :tenant AND f.refund_date BETWEEN :from AND :to",
                ),
            )
    }
}

/** UC-REP-025 E1: the range's checks, shared with the controller. */
internal fun trayRange(
    from: LocalDate,
    to: LocalDate,
): ApiException? =
    when {
        from.isAfter(to) -> ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to "from"))
        java.time.temporal.ChronoUnit.DAYS
            .between(
                from,
                to,
            ) >= TreasuryTrayService.MAX_DAYS -> ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to "from"))
        else -> null
    }
