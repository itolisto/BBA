package com.bbacore.purchasing.pay

import com.bbacore.approval.api.Approvals
import com.bbacore.approval.api.RoundStatus
import com.bbacore.approval.api.RoundSummary
import com.bbacore.approval.api.Subject
import com.bbacore.approval.api.SubjectType
import com.bbacore.approval.api.barredFor
import com.bbacore.audit.api.ActorDirectory
import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditSeverity
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.UuidV7
import com.bbacore.ledger.api.Accounts
import com.bbacore.ledger.api.DocumentRef
import com.bbacore.ledger.api.DocumentType
import com.bbacore.ledger.api.PostingCommand
import com.bbacore.ledger.api.PostingLine
import com.bbacore.ledger.api.PostingPurpose
import com.bbacore.ledger.api.Postings
import com.bbacore.ledger.api.SystemAccounts
import com.bbacore.ledger.api.refuseVoidByAuthor
import com.bbacore.numbering.api.NumberSequences
import com.bbacore.partners.api.Suppliers
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.ListResponse
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.persistence.instantOrNull
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.purchasing.pur.PurErrorCode
import com.bbacore.treasury.api.BankAccountRef
import com.bbacore.treasury.api.BankAccounts
import com.bbacore.treasury.api.BankReconciliations
import com.bbacore.treasury.api.BankReferences
import com.bbacore.treasury.api.VoucherKind
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.sql.ResultSet
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * UC-PAY-018..024: the payments of a month's ISR withholdings to SAT (BR-PAY-027) and, since slice 14h, of another tax (the kind
 * `IMPUESTO`, BR-PAY-030: one tax type for one month, a typed amount, one line debiting the account fixed at the preparation, no
 * withholding). Plain SQL with a lock and a conditional update for
 * every write, as the supplier payments; the database keeps the same rules (migration `pay_sat_payment`). A payment is prepared (all
 * the month's `PENDIENTE_SAT` withholdings, which become `EN_PAGO_SAT`), approved through the approval engine by another person,
 * which posts its entry through `ledger.api.Postings` in the same transaction (ADR-0016) and makes them `PAGADA_SAT`, or rejected;
 * a posted one is voided, which reverses its entry and returns them to `PENDIENTE_SAT`. BancaSAT's reference is completed after
 * posting (BR-PAY-029).
 *
 * Lock order. Prepare: the month's `PENDIENTE_SAT` withholdings `FOR NO KEY UPDATE` in id order, the bank account `FOR SHARE`, the
 * `PSA` counter (an `IMPUESTO` payment: the bank account, the counter). Approve: the payment, its round, its withholdings in id order, the bank account `FOR NO KEY UPDATE`
 * (`BankAccounts.markUsed`), the posting. Reject: the payment, its round, its withholdings. Void: the payment, its withholdings in id
 * order, the void of the entry. A supplier payment's void locks its own withholdings in the same id order after its invoices and
 * supplier, so the two cannot deadlock on a withholding.
 */
@Service
internal class SatPaymentService(
    private val jdbc: JdbcClient,
    private val suppliers: Suppliers,
    private val bankAccounts: BankAccounts,
    private val bankReconciliations: BankReconciliations,
    /** Since slice 14b: BR-TRE-018, the BancaSAT reference once per bank account (decision 14). */
    private val bankReferences: BankReferences,
    private val accounts: Accounts,
    private val approvals: Approvals,
    private val numbers: NumberSequences,
    private val postings: Postings,
    private val systemAccounts: SystemAccounts,
    /** Since slice 14h: BR-TAX-026, the tax types and their accounts. */
    private val taxTypes: SatPaymentTypes,
    private val actors: ActorDirectory,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    private class Row(
        val id: UUID,
        val number: String,
        val kind: SatPaymentKind,
        val taxType: String?,
        val status: SatPaymentStatus,
        val periodMonth: LocalDate,
        val bankAccountId: UUID,
        val bankLedgerAccountId: UUID,
        val method: SatPaymentMethod,
        val reference: String?,
        val referenceSetAt: Instant?,
        val referenceSetBy: UUID?,
        val paymentDate: LocalDate,
        val currency: String,
        val total: Long,
        val lineCount: Int,
        val notes: String?,
        val roundId: UUID,
        val entryId: UUID?,
        val voidReason: String?,
        val voidedAt: Instant?,
        val voidedBy: UUID?,
        val version: Long,
        val createdAt: Instant,
        val createdBy: UUID,
        val updatedAt: Instant,
        val updatedBy: UUID?,
    )

    /** A withholding of the month, as the preparation locks it. */
    private class Pending(
        val id: UUID,
        val amount: Long,
        val withholdingDate: LocalDate,
    )

    /** A withholding named by a payment, as the approval, the rejection and the void lock it. */
    private class Named(
        val id: UUID,
        val accountId: UUID,
        val amount: Long,
        val status: String,
        val satPaymentId: UUID?,
    )

    // ---- UC-PAY-018, UC-PAY-019 ---------------------------------------------------------------------------------------------------

    /** UC-PAY-018. */
    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        filter: SatPaymentFilter,
        session: CurrentSession,
    ): ListResponse<SatPaymentResponse> {
        val conditions = mutableListOf("tenant_id = :tenant")
        val params = mutableMapOf<String, Any?>("tenant" to TenantContext.require())
        val statuses = filter.statuses.distinct()
        when (statuses.size) {
            0 -> Unit
            // A literal, so the pending tray reads sat_payment_pending_idx (a partial index needs its condition in the text).
            1 ->
                conditions +=
                    if (statuses.single() == SatPaymentStatus.PENDIENTE_APROBACION) {
                        "status = 'PENDIENTE_APROBACION'"
                    } else {
                        params["status"] = statuses.single().name
                        "status = :status"
                    }
            else -> {
                conditions += "status = ANY(:statuses)"
                params["statuses"] = SqlArrayValue("text", *statuses.map { it.name }.toTypedArray())
            }
        }
        filter.kind?.let {
            conditions += "kind = :kind"
            params["kind"] = it.name
        }
        filter.taxType?.let {
            conditions += "tax_type = :taxType"
            params["taxType"] = it
        }
        filter.month?.let {
            conditions += "period_month = :month"
            params["month"] = it
        }
        filter.bankAccountId?.let {
            conditions += "bank_account_id = :bank"
            params["bank"] = it
        }
        filter.from?.let {
            conditions += "payment_date >= :from"
            params["from"] = it
        }
        filter.to?.let {
            conditions += "payment_date <= :to"
            params["to"] = it
        }
        filter.q?.let {
            conditions += "(number ILIKE :q ESCAPE '\\' OR reference ILIKE :q ESCAPE '\\')"
            params["q"] = "%" + it.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"
        }
        val order =
            request.sort.joinToString(", ") { key ->
                val direction = if (key.descending) " DESC" else " ASC"
                when (key.field) {
                    "paymentDate" -> "payment_date$direction, number$direction"
                    "number" -> "number$direction"
                    "total" -> "total$direction"
                    else -> error("not a sortable field: ${key.field}")
                }
            } + ", id" + if (request.sort.first().descending) " DESC" else " ASC"
        val rows =
            jdbc
                .sql(
                    "SELECT $COLUMNS FROM sat_payment WHERE ${conditions.joinToString(" AND ")} " +
                        "ORDER BY $order LIMIT :limit OFFSET :offset",
                ).params(params + mapOf("limit" to request.size + 1, "offset" to request.offset))
                .query { rs, _ -> row(rs) }
                .list()
        return ListResponse(responses(rows.take(request.size), session), PageInfo(size = request.size, hasNext = rows.size > request.size))
    }

    /** UC-PAY-019. */
    @Transactional(readOnly = true)
    fun get(
        id: UUID,
        session: CurrentSession,
    ): SatPaymentResponse = detail(find(id, lock = false) ?: throw notFound(), session)

    // ---- UC-PAY-020 ---------------------------------------------------------------------------------------------------------------

    /** UC-PAY-020. Runs in the transaction of the idempotent request. The step and flow numbers are the use case's. */
    @Transactional
    fun prepare(
        command: SatPaymentCommand,
        session: CurrentSession,
    ): SatPaymentResponse {
        if (command.kind == SatPaymentKind.IMPUESTO) return prepareTax(command, session)
        if (command.kind == SatPaymentKind.DUCA) return prepareDuca(command, session)
        val tenant = TenantContext.require()
        // Step 4: the month's pending withholdings, locked in id order (E4); the total and the count the page showed (E5).
        val pending = lockPending(command.month)
        if (pending.isEmpty()) {
            throw ApiException(PayErrorCode.PAY_SAT_NOTHING_PENDING, mapOf("month" to command.month.toString().take(MONTH_TEXT)))
        }
        val total = pending.sumOf { it.amount }
        if (total != command.total || pending.size != command.count) {
            throw ApiException(PayErrorCode.PAY_SAT_TOTAL_CHANGED, mapOf("total" to total, "count" to pending.size))
        }
        // Step 5: the date against the latest withholding (E3), then the bank account, shared (E6).
        val errors = mutableListOf<FieldError>()
        val latest = pending.maxOf { it.withholdingDate }
        if (command.paymentDate.isBefore(latest)) {
            errors += FieldError(PAYMENT_DATE, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to latest.toString()))
        }
        if (pending.size > MAX_LINES) errors += FieldError(COUNT, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to 1, "max" to MAX_LINES))
        val bank = shareBank(command.bankAccountId, errors)
        // BR-PAY-027, BR-TRE-018: a BancaSAT reference once per bank account among the live documents (E9).
        val now = clock.instant()
        val id = UuidV7.generate(now)
        command.reference?.let { claimReference(bank.id, it, id, session, replace = false) }

        // Step 6: the number, the round, the payment, its lines, the withholdings.
        val number = numbers.next(SERIES, command.paymentDate.year)
        val round = approvals.submit(Subject(SubjectType.SAT_PAYMENT, id), session.userId)
        jdbc
            .sql(
                "INSERT INTO sat_payment (id, tenant_id, number, period_month, bank_account_id, bank_ledger_account_id, reference, " +
                    "reference_set_at, reference_set_by, payment_date, total, line_count, notes, current_round_id, created_at, " +
                    "created_by, updated_at, updated_by) VALUES (:id, :tenant, :number, :month, :bank, :ledger, :reference, " +
                    ":referenceAt, :referenceBy, :date, :total, :lineCount, :notes, :round, :now, :user, :now, :user)",
            ).params(
                mapOf(
                    "id" to id,
                    "tenant" to tenant,
                    "number" to number,
                    "month" to command.month,
                    "bank" to bank.id,
                    "ledger" to bank.ledgerAccountId,
                    "reference" to command.reference,
                    "referenceAt" to command.reference?.let { now.toSqlTimestamp() },
                    "referenceBy" to command.reference?.let { session.userId },
                    "date" to command.paymentDate,
                    "total" to total,
                    "lineCount" to pending.size,
                    "notes" to command.notes,
                    "round" to round.id,
                    "now" to now.toSqlTimestamp(),
                    "user" to session.userId,
                ),
            ).update()
        // The lines in withholding id order, from the rows just locked; then the withholdings name the payment.
        val lines =
            jdbc
                .sql(
                    "INSERT INTO sat_payment_line (tenant_id, payment_id, line_no, withholding_id, amount) " +
                        "SELECT tenant_id, :payment, row_number() OVER (ORDER BY id), id, amount FROM isr_withholding " +
                        "WHERE tenant_id = :tenant AND period_month = :month AND status = 'PENDIENTE_SAT'",
                ).param("tenant", tenant)
                .param("payment", id)
                .param("month", command.month)
                .update()
        val named =
            jdbc
                .sql(
                    "UPDATE isr_withholding SET status = 'EN_PAGO_SAT', sat_payment_id = :payment, updated_at = :now, " +
                        "updated_by = :user, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND period_month = :month AND status = 'PENDIENTE_SAT'",
                ).param("tenant", tenant)
                .param("payment", id)
                .param("month", command.month)
                .param("now", now.toSqlTimestamp())
                .param("user", session.userId)
                .update()
        check(lines == pending.size && named == pending.size) { "the withholdings were locked, so the same rows are found" }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "sat_payment.prepare",
                entityType = ENTITY,
                entityId = id,
                after =
                    mapOf(
                        "number" to number,
                        "status" to SatPaymentStatus.PENDIENTE_APROBACION.name,
                        "kind" to SatPaymentKind.ISR_RETENCIONES.name,
                        "month" to command.month.toString().take(MONTH_TEXT),
                        "bankAccount" to bank.name,
                        "paymentDate" to command.paymentDate.toString(),
                        "reference" to command.reference,
                        "total" to total,
                        "count" to pending.size,
                        "withholdings" to pending.take(MAX_AUDITED).map { it.id },
                    ),
            ),
        )
        return get(id, session)
    }

    /**
     * UC-PAY-020 A1 (BR-PAY-030): a payment of another tax. No withholding is read: the type on the payment date (E10), the account,
     * the type's role's or the one sent (E11, E12), the bank account (E6), the reference (E9), then the number, the round, the payment
     * and its one line. Lock order: the bank account `FOR SHARE`, the registry's row, the `PSA` counter.
     */
    private fun prepareTax(
        command: SatPaymentCommand,
        session: CurrentSession,
    ): SatPaymentResponse {
        val tenant = TenantContext.require()
        val type = taxTypes.type(checkNotNull(command.taxType), command.paymentDate)
        val accountId = taxTypes.accountFor(type, command.paymentDate, command.accountId)
        val account = checkNotNull(accounts.find(listOf(accountId))[accountId]) { "a role names an account of the company" }
        val errors = mutableListOf<FieldError>()
        // No status check: a role's account stays an active posting account (account_system_role_guard, BR-COA-007).
        val bank = shareBank(command.bankAccountId, errors)
        val now = clock.instant()
        val id = UuidV7.generate(now)
        command.reference?.let { claimReference(bank.id, it, id, session, replace = false) }
        val number = numbers.next(SERIES, command.paymentDate.year)
        val round = approvals.submit(Subject(SubjectType.SAT_PAYMENT, id), session.userId)
        jdbc
            .sql(
                "INSERT INTO sat_payment (id, tenant_id, number, kind, tax_type, period_month, bank_account_id, bank_ledger_account_id, " +
                    "reference, reference_set_at, reference_set_by, payment_date, total, line_count, notes, current_round_id, " +
                    "created_at, " +
                    "created_by, updated_at, updated_by) VALUES (:id, :tenant, :number, 'IMPUESTO', :taxType, :month, :bank, :ledger, " +
                    ":reference, :referenceAt, :referenceBy, :date, :total, 1, :notes, :round, :now, :user, :now, :user)",
            ).params(
                mapOf(
                    "id" to id,
                    "tenant" to tenant,
                    "number" to number,
                    "taxType" to type.code,
                    "month" to command.month,
                    "bank" to bank.id,
                    "ledger" to bank.ledgerAccountId,
                    "reference" to command.reference,
                    "referenceAt" to command.reference?.let { now.toSqlTimestamp() },
                    "referenceBy" to command.reference?.let { session.userId },
                    "date" to command.paymentDate,
                    "total" to command.total,
                    "notes" to command.notes,
                    "round" to round.id,
                    "now" to now.toSqlTimestamp(),
                    "user" to session.userId,
                ),
            ).update()
        jdbc
            .sql(
                "INSERT INTO sat_payment_line (tenant_id, payment_id, line_no, line_kind, account_id, amount) " +
                    "VALUES (:tenant, :payment, 1, 'IMPUESTO', :account, :amount)",
            ).param("tenant", tenant)
            .param("payment", id)
            .param("account", accountId)
            .param("amount", command.total)
            .update()
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "sat_payment.prepare",
                entityType = ENTITY,
                entityId = id,
                after =
                    mapOf(
                        "number" to number,
                        "status" to SatPaymentStatus.PENDIENTE_APROBACION.name,
                        "kind" to SatPaymentKind.IMPUESTO.name,
                        "taxType" to type.code,
                        "month" to command.month.toString().take(MONTH_TEXT),
                        "bankAccount" to bank.name,
                        "paymentDate" to command.paymentDate.toString(),
                        "reference" to command.reference,
                        "total" to command.total,
                        "account" to account.code,
                        "accountChosen" to (command.accountId != null && command.accountId != systemAccounts.accountFor(type.role)),
                    ),
            ),
        )
        return get(id, session)
    }

    /**
     * UC-PAY-020 A2 (BR-PUR-017, slice 16f): a payment of a DUCA's payable. The DUCA is locked `FOR NO KEY UPDATE` first (its void and a
     * second payment of it wait), it must be live and not held by a payment that is pending or posted (`PUR_DUCA_PAID`), and the date
     * not before the DUCA's; the amount is the DUCA's DAI plus IVA and the one line debits the payable account the DUCA credited.
     * Lock order: the DUCA, the bank account `FOR SHARE`, the registry's row, the `PSA` counter.
     */
    private fun prepareDuca(
        command: SatPaymentCommand,
        session: CurrentSession,
    ): SatPaymentResponse {
        val tenant = TenantContext.require()
        val ducaId = checkNotNull(command.ducaId)
        val duca =
            jdbc
                .sql(
                    "SELECT duca_number, duca_date, dai + iva AS total, status, payable_account_id FROM import_duca " +
                        "WHERE tenant_id = :tenant AND id = :id FOR NO KEY UPDATE",
                ).param("tenant", tenant)
                .param("id", ducaId)
                .query { rs, _ ->
                    DucaToPay(
                        number = rs.getString("duca_number"),
                        date = rs.getObject("duca_date", LocalDate::class.java),
                        total = rs.getLong("total"),
                        status = rs.getString("status"),
                        payableAccountId = rs.getObject("payable_account_id", UUID::class.java),
                    )
                }.optional()
                .orElse(null)
        if (duca == null) {
            throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors = listOf(FieldError(DUCA_ID, FieldErrorCode.REFERENCE_NOT_FOUND)),
            )
        }
        if (duca.status != "CONTABILIZADA") {
            throw ApiException(PurErrorCode.PUR_DUCA_STATUS_INVALID, mapOf("status" to duca.status))
        }
        holder(ducaId)?.let { throw ApiException(PurErrorCode.PUR_DUCA_PAID, mapOf("duca" to duca.number, "payment" to it)) }
        val errors = mutableListOf<FieldError>()
        if (command.paymentDate.isBefore(duca.date)) {
            errors += FieldError(PAYMENT_DATE, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to duca.date.toString()))
        }
        val bank = shareBank(command.bankAccountId, errors)
        val account = checkNotNull(accounts.find(listOf(duca.payableAccountId))[duca.payableAccountId]) { "an account of the company" }
        val month = duca.date.withDayOfMonth(1)
        val now = clock.instant()
        val id = UuidV7.generate(now)
        command.reference?.let { claimReference(bank.id, it, id, session, replace = false) }
        val number = numbers.next(SERIES, command.paymentDate.year)
        val round = approvals.submit(Subject(SubjectType.SAT_PAYMENT, id), session.userId)
        jdbc
            .sql(
                "INSERT INTO sat_payment (id, tenant_id, number, kind, period_month, bank_account_id, bank_ledger_account_id, " +
                    "reference, reference_set_at, reference_set_by, payment_date, total, line_count, notes, current_round_id, " +
                    "created_at, created_by, updated_at, updated_by) VALUES (:id, :tenant, :number, 'DUCA', :month, :bank, :ledger, " +
                    ":reference, :referenceAt, :referenceBy, :date, :total, 1, :notes, :round, :now, :user, :now, :user)",
            ).params(
                mapOf(
                    "id" to id,
                    "tenant" to tenant,
                    "number" to number,
                    "month" to month,
                    "bank" to bank.id,
                    "ledger" to bank.ledgerAccountId,
                    "reference" to command.reference,
                    "referenceAt" to command.reference?.let { now.toSqlTimestamp() },
                    "referenceBy" to command.reference?.let { session.userId },
                    "date" to command.paymentDate,
                    "total" to duca.total,
                    "notes" to command.notes,
                    "round" to round.id,
                    "now" to now.toSqlTimestamp(),
                    "user" to session.userId,
                ),
            ).update()
        jdbc
            .sql(
                "INSERT INTO sat_payment_line (tenant_id, payment_id, line_no, line_kind, account_id, duca_id, amount) " +
                    "VALUES (:tenant, :payment, 1, 'DUCA', :account, :duca, :amount)",
            ).param("tenant", tenant)
            .param("payment", id)
            .param("account", duca.payableAccountId)
            .param("duca", ducaId)
            .param("amount", duca.total)
            .update()
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "sat_payment.prepare",
                entityType = ENTITY,
                entityId = id,
                after =
                    mapOf(
                        "number" to number,
                        "status" to SatPaymentStatus.PENDIENTE_APROBACION.name,
                        "kind" to SatPaymentKind.DUCA.name,
                        "month" to month.toString().take(MONTH_TEXT),
                        "bankAccount" to bank.name,
                        "paymentDate" to command.paymentDate.toString(),
                        "reference" to command.reference,
                        "total" to duca.total,
                        "account" to account.code,
                        "duca" to duca.number,
                    ),
            ),
        )
        return get(id, session)
    }

    /** UC-PAY-070: the live DUCAs no pending or posted payment to SAT holds, the newest first (at most [MAX_PAYABLE_DUCAS]). */
    @Transactional(readOnly = true)
    fun payableDucas(): ListResponse<SatPayableDuca> {
        val rows =
            jdbc
                .sql(
                    "SELECT d.id, d.duca_number, d.duca_date, d.dai + d.iva AS total, d.payable_account_id, f.id AS file_id, " +
                        "f.number AS file_number FROM import_duca d JOIN import_file f ON f.tenant_id = d.tenant_id AND f.id = d.file_id " +
                        "WHERE d.tenant_id = :tenant AND d.status = 'CONTABILIZADA' AND NOT EXISTS (" +
                        "SELECT 1 FROM sat_payment_line l JOIN sat_payment p ON p.tenant_id = l.tenant_id AND p.id = l.payment_id " +
                        "WHERE l.tenant_id = d.tenant_id AND l.duca_id = d.id AND p.status IN ('PENDIENTE_APROBACION', 'CONTABILIZADO')) " +
                        "ORDER BY d.duca_date DESC, d.id DESC LIMIT :limit",
                ).param("tenant", TenantContext.require())
                .param("limit", MAX_PAYABLE_DUCAS)
                .query { rs, _ ->
                    arrayOf<Any>(
                        rs.getObject("id", UUID::class.java),
                        rs.getString("duca_number"),
                        rs.getObject("duca_date", LocalDate::class.java),
                        rs.getLong("total"),
                        rs.getObject("payable_account_id", UUID::class.java),
                        rs.getObject("file_id", UUID::class.java),
                        rs.getString("file_number"),
                    )
                }.list()
        val refs = accounts.find(rows.map { it[4] as UUID }.distinct())
        return ListResponse.ofAll(
            rows.map {
                val account = refs.getValue(it[4] as UUID)
                SatPayableDuca(
                    id = it[0] as UUID,
                    ducaNumber = it[1] as String,
                    ducaDate = it[2] as LocalDate,
                    total = it[3] as Long,
                    fileId = it[5] as UUID,
                    fileNumber = it[6] as String,
                    account = InvoiceAccountRef(account.id, account.code, account.name),
                )
            },
        )
    }

    /** The `PSA` number of the payment, pending or posted, that holds the DUCA [ducaId]; null when none does. */
    private fun holder(ducaId: UUID): String? =
        jdbc
            .sql(
                "SELECT p.number FROM sat_payment_line l JOIN sat_payment p ON p.tenant_id = l.tenant_id AND p.id = l.payment_id " +
                    "WHERE l.tenant_id = :tenant AND l.duca_id = :duca AND p.status IN ('PENDIENTE_APROBACION', 'CONTABILIZADO') " +
                    "ORDER BY p.number LIMIT 1",
            ).param("tenant", TenantContext.require())
            .param("duca", ducaId)
            .query(String::class.java)
            .optional()
            .orElse(null)

    private class DucaToPay(
        val number: String,
        val date: LocalDate,
        val total: Long,
        val status: String,
        val payableAccountId: UUID,
    )

    /** UC-PAY-020 Step 5 (E6): the bank account `FOR SHARE`, active and in GTQ; throws with [errors] and its own when any. */
    private fun shareBank(
        bankAccountId: UUID,
        errors: MutableList<FieldError>,
    ): BankAccountRef {
        val bank = bankAccounts.find(listOf(bankAccountId), forShare = true)[bankAccountId]
        when {
            bank == null -> errors += FieldError(BANK_ACCOUNT_ID, FieldErrorCode.REFERENCE_NOT_FOUND)
            !bank.active -> errors += FieldError(BANK_ACCOUNT_ID, FieldErrorCode.REFERENCE_INACTIVE)
            bank.currency != SupplierPaymentService.CURRENCY_GTQ ->
                errors += FieldError(BANK_ACCOUNT_ID, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to listOf("GTQ")))
        }
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
        return checkNotNull(bank)
    }

    // ---- UC-PAY-021 ---------------------------------------------------------------------------------------------------------------

    /** UC-PAY-021. The step and flow numbers are the use case's. */
    @Transactional
    fun approve(
        id: UUID,
        expectedVersion: Long,
        session: CurrentSession,
    ): SatPaymentResponse {
        // Step 3.
        val row = pending(id, expectedVersion)
        // Step 4: the engine applies BR-APR-002 and closes the one-step round (E2); the withholdings are as prepared (E4).
        approvals.approve(row.roundId, session.userId)
        val tax = row.kind != SatPaymentKind.ISR_RETENCIONES
        // A1 (BR-PAY-030): another tax or a DUCA names no withholding and needs no role; its line's account was fixed at the preparation.
        val withholdings = if (tax) emptyList() else lockNamed(id)
        if (!tax) {
            checkAsPrepared(row, withholdings, WITHHOLDING_IN_SAT)
            // Step 5: the role account is still named (E5).
            systemAccounts.accountFor(ROLE_ISR_WITHHELD)
                ?: throw ApiException(PayErrorCode.PAY_SYSTEM_ACCOUNT_MISSING, mapOf("role" to ROLE_ISR_WITHHELD))
        }
        // Step 6: the bank account, marked only when still usable (E6, E7).
        val bank = checkNotNull(bankAccounts.markUsed(row.bankAccountId, row.bankLedgerAccountId, session.userId)) { "a foreign key" }
        if (!bank.active) throw ApiException(PayErrorCode.PAY_BANK_ACCOUNT_INACTIVE)
        if (bank.ledgerAccountId != row.bankLedgerAccountId) throw ApiException(PayErrorCode.PAY_BANK_ACCOUNT_CHANGED)
        // Step 7: the entry, one debit per account the withholdings credited (in the order of their first withholding) and the bank's
        // credit last; no dimension on any line.
        val month = row.periodMonth.toString().take(MONTH_TEXT)
        val debits =
            if (tax) {
                listOf(
                    PostingLine(
                        accountId = taxLineAccount(id),
                        debit = row.total,
                        credit = 0,
                        description = "${row.taxType ?: "DUCA"} $month · ${row.number}",
                    ),
                )
            } else {
                withholdings
                    .groupBy { it.accountId }
                    .map { (account, group) ->
                        PostingLine(
                            accountId = account,
                            debit = group.sumOf { it.amount },
                            credit = 0,
                            description = "Retenciones ISR $month · ${row.number}",
                        )
                    }
            }
        val what = if (tax) "${row.taxType ?: "DUCA"} $month" else "ISR retenciones $month"
        val entry =
            postings.post(
                PostingCommand(
                    document = DocumentRef(DocumentType.SAT_PAYMENT, id),
                    purpose = PostingPurpose.MAIN,
                    type = SupplierPaymentService.ENTRY_TYPE,
                    date = row.paymentDate,
                    concept = "Pago a SAT ${row.number} · $what · ${row.method.name}".take(MAX_CONCEPT),
                    reference = row.number,
                    lines =
                        debits +
                            PostingLine(
                                accountId = row.bankLedgerAccountId,
                                debit = 0,
                                credit = row.total,
                                description = "${row.method.name} · ${row.number}",
                            ),
                    actor = session.userId,
                ),
            )
        setStatus(row, "status = 'CONTABILIZADO', entry_id = :entry", mapOf("entry" to entry.id), session)
        if (!tax) moveWithholdings(id, WITHHOLDING_IN_SAT, "status = 'PAGADA_SAT'", withholdings.size, session)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "sat_payment.approve",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("number" to row.number, "status" to row.status.name),
                after =
                    mapOf(
                        "number" to row.number,
                        "status" to SatPaymentStatus.CONTABILIZADO.name,
                        "total" to row.total,
                        "count" to row.lineCount,
                        "entry" to entry.number,
                    ),
            ),
        )
        return get(id, session)
    }

    // ---- UC-PAY-022 ---------------------------------------------------------------------------------------------------------------

    /** UC-PAY-022. */
    @Transactional
    fun reject(
        id: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): SatPaymentResponse {
        val row = pending(id, expectedVersion)
        approvals.reject(row.roundId, session.userId, reason) // E3
        val tax = row.kind != SatPaymentKind.ISR_RETENCIONES // revision 14h and 16f: another tax or a DUCA names no withholding
        val withholdings = if (tax) emptyList() else lockNamed(id)
        if (!tax) checkAsPrepared(row, withholdings, WITHHOLDING_IN_SAT)
        setStatus(row, "status = 'RECHAZADO'", emptyMap(), session)
        bankReferences.release(DocumentRef(DocumentType.SAT_PAYMENT, id), session.userId) // BR-TRE-018
        if (!tax) {
            moveWithholdings(id, WITHHOLDING_IN_SAT, "status = 'PENDIENTE_SAT', sat_payment_id = NULL", withholdings.size, session)
        }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "sat_payment.reject",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("number" to row.number, "status" to row.status.name),
                after = mapOf("number" to row.number, "status" to SatPaymentStatus.RECHAZADO.name, "reason" to reason),
                severity = AuditSeverity.WARNING,
            ),
        )
        return get(id, session)
    }

    // ---- UC-PAY-023 ---------------------------------------------------------------------------------------------------------------

    /** UC-PAY-023. The step and flow numbers are the use case's. */
    @Transactional
    fun void(
        id: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): SatPaymentResponse {
        val row = find(id, lock = true) ?: throw notFound()
        refuseVoidByAuthor(DocumentType.SAT_PAYMENT, row.createdBy, session.userId) // E5, BR-APR-007: the preparer
        if (row.status != SatPaymentStatus.CONTABILIZADO) {
            throw ApiException(PayErrorCode.PAY_SAT_PAYMENT_STATUS_INVALID, mapOf("status" to row.status.name)) // E3
        }
        if (row.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to row.version))
        val tax = row.kind != SatPaymentKind.ISR_RETENCIONES // A1, A2: another tax or a DUCA names no withholding
        val withholdings = if (tax) emptyList() else lockNamed(id)
        if (!tax) checkAsPrepared(row, withholdings, WITHHOLDING_PAID_SAT)
        val voided = postings.voidFor(DocumentRef(DocumentType.SAT_PAYMENT, id), reason, session.userId) // E4, E6
        check(voided.size == 1) { "a posted payment has exactly one live entry (the database checks it at commit)" }
        setStatus(
            row,
            "status = 'ANULADO', void_reason = :reason, voided_at = :now, voided_by = :user",
            mapOf("reason" to reason),
            session,
        )
        if (!tax) {
            moveWithholdings(id, WITHHOLDING_PAID_SAT, "status = 'PENDIENTE_SAT', sat_payment_id = NULL", withholdings.size, session)
        }
        bankReferences.release(DocumentRef(DocumentType.SAT_PAYMENT, id), session.userId) // BR-TRE-018: a void frees it (c-82 c)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "sat_payment.void",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("number" to row.number, "status" to row.status.name, "entry" to voided.single().number),
                after =
                    mapOf(
                        "number" to row.number,
                        "status" to SatPaymentStatus.ANULADO.name,
                        "reason" to reason,
                        "reversal" to voided.single().reversalNumber,
                    ),
            ),
        )
        return get(id, session)
    }

    // ---- UC-PAY-024 ---------------------------------------------------------------------------------------------------------------

    /** UC-PAY-024. The step and flow numbers are the use case's. */
    @Transactional
    fun setReference(
        id: UUID,
        expectedVersion: Long,
        reference: String,
        session: CurrentSession,
    ): SatPaymentResponse {
        val row = find(id, lock = true) ?: throw notFound()
        if (row.status != SatPaymentStatus.CONTABILIZADO) {
            throw ApiException(PayErrorCode.PAY_SAT_PAYMENT_STATUS_INVALID, mapOf("status" to row.status.name)) // E3
        }
        if (row.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to row.version))
        // E5, BR-PAY-029: the entry locked FOR NO KEY UPDATE (since slice 14b), so a match of it, which takes it FOR SHARE, waits or
        // is seen; frozen from the first match, open or closed.
        val entryId = checkNotNull(row.entryId) { "a posted payment has its entry" }
        checkNotNull(postings.lockEntry(entryId)) { "a foreign key" }
        if (bankReconciliations.matches(listOf(entryId)).isNotEmpty()) {
            throw ApiException(PayErrorCode.PAY_REFERENCE_FROZEN)
        }
        claimReference(row.bankAccountId, reference, id, session, replace = true) // E6
        val now = clock.instant()
        setStatus(
            row,
            "reference = :reference, reference_set_at = :now, reference_set_by = :user",
            mapOf("reference" to reference),
            session,
        )
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "sat_payment.reference",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("number" to row.number, "reference" to row.reference),
                after = mapOf("number" to row.number, "reference" to reference, "setAt" to now.toString()),
            ),
        )
        return get(id, session)
    }

    // ---- helpers ------------------------------------------------------------------------------------------------------------------

    /**
     * BR-PAY-027, BR-TRE-018: claims the BancaSAT [reference] on [bankAccountId] for the payment [id] (or, with [replace], changes
     * its claim), answering `PAY_SAT_REFERENCE_DUPLICATE` with the holder's number when another live payment to SAT holds it, or
     * without one when two requests raced and the registry's index refused the second.
     */
    private fun claimReference(
        bankAccountId: UUID,
        reference: String,
        id: UUID,
        session: CurrentSession,
        replace: Boolean,
    ) {
        val document = DocumentRef(DocumentType.SAT_PAYMENT, id)
        bankReferences.holder(bankAccountId, VoucherKind.BANCASAT, reference)?.takeIf { it != document }?.let { holder ->
            throw ApiException(PayErrorCode.PAY_SAT_REFERENCE_DUPLICATE, mapOf("payment" to numberOf(holder.id)))
        }
        try {
            if (replace) {
                bankReferences.replace(bankAccountId, VoucherKind.BANCASAT, reference, document, session.userId)
            } else {
                bankReferences.claim(bankAccountId, VoucherKind.BANCASAT, reference, document, session.userId)
            }
        } catch (raced: ApiException) {
            if (raced.errorCode.code != TRE_REFERENCE_DUPLICATE) throw raced
            throw ApiException(PayErrorCode.PAY_SAT_REFERENCE_DUPLICATE)
        }
    }

    /** The account the one line of the `IMPUESTO` or `DUCA` payment [paymentId] debits, fixed at its preparation (BR-PAY-030). */
    private fun taxLineAccount(paymentId: UUID): UUID =
        jdbc
            .sql(
                "SELECT account_id FROM sat_payment_line WHERE tenant_id = :tenant AND payment_id = :payment AND line_kind <> 'RETENCION'",
            ).param("tenant", TenantContext.require())
            .param("payment", paymentId)
            .query(UUID::class.java)
            .single()

    /** The number of the payment to SAT [id]. */
    private fun numberOf(id: UUID): String? =
        jdbc
            .sql("SELECT number FROM sat_payment WHERE tenant_id = :tenant AND id = :id")
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query(String::class.java)
            .optional()
            .orElse(null)

    /** The payment [id] locked, pending and at [expectedVersion] (UC-PAY-021 E3, E9; UC-PAY-022 E4, E5). */
    private fun pending(
        id: UUID,
        expectedVersion: Long,
    ): Row {
        val row = find(id, lock = true) ?: throw notFound()
        if (row.status != SatPaymentStatus.PENDIENTE_APROBACION) {
            throw ApiException(PayErrorCode.PAY_SAT_PAYMENT_STATUS_INVALID, mapOf("status" to row.status.name))
        }
        if (row.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to row.version))
        return row
    }

    /** The month's `PENDIENTE_SAT` withholdings `FOR NO KEY UPDATE` in id order, on `isr_withholding_pending_idx`. */
    private fun lockPending(month: LocalDate): List<Pending> =
        jdbc
            .sql(
                "SELECT id, amount, withholding_date FROM isr_withholding WHERE tenant_id = :tenant AND period_month = :month " +
                    "AND status = 'PENDIENTE_SAT' ORDER BY id FOR NO KEY UPDATE",
            ).param("tenant", TenantContext.require())
            .param("month", month)
            .query { rs, _ ->
                Pending(
                    rs.getObject("id", UUID::class.java),
                    rs.getLong("amount"),
                    rs.getObject("withholding_date", LocalDate::class.java),
                )
            }.list()

    /** The withholdings naming the payment, locked `FOR NO KEY UPDATE` in id order. */
    private fun lockNamed(paymentId: UUID): List<Named> =
        jdbc
            .sql(
                "SELECT id, account_id, amount, status, sat_payment_id FROM isr_withholding WHERE tenant_id = :tenant " +
                    "AND sat_payment_id = :payment ORDER BY id FOR NO KEY UPDATE",
            ).param("tenant", TenantContext.require())
            .param("payment", paymentId)
            .query { rs, _ ->
                Named(
                    rs.getObject("id", UUID::class.java),
                    rs.getObject("account_id", UUID::class.java),
                    rs.getLong("amount"),
                    rs.getString("status"),
                    rs.getObject("sat_payment_id", UUID::class.java),
                )
            }.list()

    /** The withholdings are the payment's lines and each is in [status] (PAY_WITHHOLDING_STATUS_INVALID otherwise). */
    private fun checkAsPrepared(
        row: Row,
        withholdings: List<Named>,
        status: String,
    ) {
        val bad = withholdings.firstOrNull { it.status != status }
        if (bad != null || withholdings.size != row.lineCount || withholdings.sumOf { it.amount } != row.total) {
            throw ApiException(PayErrorCode.PAY_WITHHOLDING_STATUS_INVALID, mapOf("status" to (bad?.status ?: status)))
        }
    }

    /** The payment's withholdings (all in [from], locked) moved by [assignments], in one statement, [count] of them. */
    private fun moveWithholdings(
        paymentId: UUID,
        from: String,
        assignments: String,
        count: Int,
        session: CurrentSession,
    ) {
        val moved =
            jdbc
                .sql(
                    "UPDATE isr_withholding SET $assignments, updated_at = :now, updated_by = :user, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND sat_payment_id = :payment AND status = :from",
                ).param("now", clock.instant().toSqlTimestamp())
                .param("user", session.userId)
                .param("tenant", TenantContext.require())
                .param("payment", paymentId)
                .param("from", from)
                .update()
        check(moved == count) { "the withholdings were locked and in $from, so the same rows are found" }
    }

    /** The status change of [row], which was locked; the version one higher. */
    private fun setStatus(
        row: Row,
        assignments: String,
        params: Map<String, Any?>,
        session: CurrentSession,
    ) {
        val updated =
            jdbc
                .sql(
                    "UPDATE sat_payment SET $assignments, updated_at = :now, updated_by = :user, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version AND status = :status",
                ).params(
                    params +
                        mapOf(
                            "now" to clock.instant().toSqlTimestamp(),
                            "user" to session.userId,
                            "tenant" to TenantContext.require(),
                            "id" to row.id,
                            "version" to row.version,
                            "status" to row.status.name,
                        ),
                ).update()
        check(updated == 1) { "the payment was locked, so the conditional update must find it" }
    }

    private fun notFound() = ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun find(
        id: UUID,
        lock: Boolean,
    ): Row? =
        jdbc
            .sql("SELECT $COLUMNS FROM sat_payment WHERE tenant_id = :tenant AND id = :id" + if (lock) " FOR NO KEY UPDATE" else "")
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> row(rs) }
            .optional()
            .orElse(null)

    private fun row(rs: ResultSet): Row =
        Row(
            id = rs.getObject("id", UUID::class.java),
            number = rs.getString("number"),
            kind = SatPaymentKind.valueOf(rs.getString("kind")),
            taxType = rs.getString("tax_type"),
            status = SatPaymentStatus.valueOf(rs.getString("status")),
            periodMonth = rs.getObject("period_month", LocalDate::class.java),
            bankAccountId = rs.getObject("bank_account_id", UUID::class.java),
            bankLedgerAccountId = rs.getObject("bank_ledger_account_id", UUID::class.java),
            method = SatPaymentMethod.valueOf(rs.getString("method")),
            reference = rs.getString("reference"),
            referenceSetAt = rs.instantOrNull("reference_set_at"),
            referenceSetBy = rs.getObject("reference_set_by", UUID::class.java),
            paymentDate = rs.getObject("payment_date", LocalDate::class.java),
            currency = rs.getString("currency"),
            total = rs.getLong("total"),
            lineCount = rs.getInt("line_count"),
            notes = rs.getString("notes"),
            roundId = rs.getObject("current_round_id", UUID::class.java),
            entryId = rs.getObject("entry_id", UUID::class.java),
            voidReason = rs.getString("void_reason"),
            voidedAt = rs.instantOrNull("voided_at"),
            voidedBy = rs.getObject("voided_by", UUID::class.java),
            version = rs.getLong("version"),
            createdAt = checkNotNull(rs.instantOrNull("created_at")),
            createdBy = rs.getObject("created_by", UUID::class.java),
            updatedAt = checkNotNull(rs.instantOrNull("updated_at")),
            updatedBy = rs.getObject("updated_by", UUID::class.java),
        )

    /** One payment with its lines (UC-PAY-019): a withholding's with what it names, an `IMPUESTO` line's with its account. */
    private fun detail(
        row: Row,
        session: CurrentSession,
    ): SatPaymentResponse {
        val lines =
            jdbc
                .sql(
                    "SELECT l.line_no, l.line_kind, l.amount, l.account_id AS line_account_id, l.duca_id, d.duca_number, d.duca_date, " +
                        "f.id AS duca_file_id, f.number AS duca_file_number, " +
                        "w.id, w.supplier_id, w.invoice_id, w.base, " +
                        "w.withholding_date, w.certificate_number, p.id AS payment_id, p.number AS payment_number, " +
                        "i.number AS invoice_number, i.dte_series, " +
                        "i.dte_number FROM sat_payment_line l " +
                        "LEFT JOIN isr_withholding w ON w.tenant_id = l.tenant_id AND w.id = l.withholding_id " +
                        "LEFT JOIN supplier_payment p ON p.tenant_id = w.tenant_id AND p.id = w.payment_id " +
                        "LEFT JOIN supplier_invoice i ON i.tenant_id = w.tenant_id AND i.id = w.invoice_id " +
                        "LEFT JOIN import_duca d ON d.tenant_id = l.tenant_id AND d.id = l.duca_id " +
                        "LEFT JOIN import_file f ON f.tenant_id = d.tenant_id AND f.id = d.file_id " +
                        "WHERE l.tenant_id = :tenant AND l.payment_id = :payment ORDER BY l.line_no",
                ).param("tenant", TenantContext.require())
                .param("payment", row.id)
                .query { rs, _ -> LineRow(rs) }
                .list()
        val supplierMap = suppliers.find(lines.mapNotNull { it.withholding?.supplierId }.distinct())
        val accountMap = accounts.find(lines.mapNotNull { it.accountId }.distinct())
        return responses(listOf(row), session).single().copy(
            lines =
                lines.map { line ->
                    SatPaymentLineView(
                        lineNo = line.lineNo,
                        lineKind = line.lineKind,
                        amount = line.amount,
                        withholding =
                            line.withholding?.let { w ->
                                val supplier = supplierMap.getValue(w.supplierId)
                                SatLineWithholding(
                                    id = w.id,
                                    supplier = WithholdingSupplierRef(supplier.id, supplier.code, supplier.legalName, supplier.nit),
                                    invoice = WithholdingInvoiceRef(w.invoiceId, w.invoiceNumber, w.dteSeries, w.dteNumber),
                                    base = w.base,
                                    withholdingDate = w.withholdingDate,
                                    paymentNumber = w.paymentNumber,
                                    paymentId = w.paymentId,
                                    certificateNumber = w.certificateNumber,
                                )
                            },
                        account = line.accountId?.let { accountMap.getValue(it) }?.let { InvoiceAccountRef(it.id, it.code, it.name) },
                        duca = line.duca,
                    )
                },
        )
    }

    private class LineRow(
        rs: ResultSet,
    ) {
        val lineNo: Int = rs.getInt("line_no")
        val lineKind: SatPaymentLineKind = SatPaymentLineKind.valueOf(rs.getString("line_kind"))
        val amount: Long = rs.getLong("amount")
        val accountId: UUID? = rs.getObject("line_account_id", UUID::class.java)
        val duca: SatLineDuca? =
            rs.getObject("duca_id", UUID::class.java)?.let {
                SatLineDuca(
                    id = it,
                    ducaNumber = rs.getString("duca_number"),
                    ducaDate = rs.getObject("duca_date", LocalDate::class.java),
                    fileNumber = rs.getString("duca_file_number"),
                    fileId = rs.getObject("duca_file_id", UUID::class.java),
                )
            }
        val withholding: LineWithholding? = rs.getObject("id", UUID::class.java)?.let { LineWithholding(it, rs) }
    }

    private class LineWithholding(
        val id: UUID,
        rs: ResultSet,
    ) {
        val supplierId: UUID = rs.getObject("supplier_id", UUID::class.java)
        val invoiceId: UUID = rs.getObject("invoice_id", UUID::class.java)
        val base: Long = rs.getLong("base")
        val withholdingDate: LocalDate = rs.getObject("withholding_date", LocalDate::class.java)
        val certificateNumber: String? = rs.getString("certificate_number")
        val paymentId: UUID? = rs.getObject("payment_id", UUID::class.java)
        val paymentNumber: String? = rs.getString("payment_number")
        val invoiceNumber: String = rs.getString("invoice_number")
        val dteSeries: String = rs.getString("dte_series")
        val dteNumber: String = rs.getString("dte_number")
    }

    /** The answers of [rows], with what they name read in one call per kind of reference. */
    private fun responses(
        rows: List<Row>,
        session: CurrentSession,
    ): List<SatPaymentResponse> {
        if (rows.isEmpty()) return emptyList()
        val banks = bankAccounts.find(rows.map { it.bankAccountId }.distinct())
        val ledger = accounts.find(rows.map { it.bankLedgerAccountId }.distinct())
        val rounds: Map<UUID, RoundSummary> = approvals.summaries(rows.map { it.roundId })

        // BR-APR-008 (UX-19): a payment waiting for an approval the session may give, from which segregation bars it (BR-APR-002).
        val open = approvals.openAmong(rounds.values.filter { it.status == RoundStatus.OPEN }.map { it.id }, session.userId)
        val mayApprove = PayPermissions.PAYMENT_APPROVE in session.permissions
        val entries = postings.states(rows.mapNotNull { it.entryId })
        val people =
            actors.namesOf(
                (
                    rows.map { it.createdBy } + rows.mapNotNull { it.voidedBy } + rows.mapNotNull { it.referenceSetBy } +
                        rounds.values.mapNotNull { it.closedBy }
                ).toSet(),
            )
        return rows.map { row ->
            val bank = banks.getValue(row.bankAccountId)
            val account = ledger.getValue(row.bankLedgerAccountId)
            val round = checkNotNull(rounds[row.roundId]) { "a payment's round exists (a foreign key)" }
            val decided = round.status == RoundStatus.APPROVED || round.status == RoundStatus.REJECTED
            val entry = row.entryId?.let { checkNotNull(entries[it]) { "a payment's entry exists (a foreign key)" } }
            SatPaymentResponse(
                id = row.id,
                number = row.number,
                kind = row.kind,
                taxType = row.taxType,
                status = row.status,
                periodMonth = row.periodMonth,
                bankAccount = PaymentBankAccountRef(bank.id, bank.name, bank.bankName, bank.accountNumber, bank.active),
                bankLedgerAccount = InvoiceAccountRef(account.id, account.code, account.name),
                method = row.method,
                reference = row.reference,
                referenceSetAt = row.referenceSetAt,
                referenceSetBy = row.referenceSetBy?.let { InvoicePerson(it, people[it]) },
                paymentDate = row.paymentDate,
                currency = row.currency,
                total = row.total,
                lineCount = row.lineCount,
                notes = row.notes,
                round =
                    PaymentRoundRef(
                        number = round.number,
                        status = round.status.name,
                        stepCount = round.stepCount,
                        submittedBy = round.submittedBy,
                        closedBy = round.closedBy,
                        rejectionReason = round.reason,
                    ),
                preparedBy = InvoicePerson(row.createdBy, people[row.createdBy]),
                decidedBy = if (decided) round.closedBy?.let { InvoicePerson(it, people[it]) } else null,
                decidedAt = if (decided) round.closedAt else null,
                barred = open.barredFor(row.roundId) { mayApprove },
                entry = entry?.let { InvoiceEntryRef(it.id, it.number, it.status) },
                reversal = entry?.reversalId?.let { InvoiceReversalRef(it, checkNotNull(entry.reversalNumber)) },
                voidReason = row.voidReason,
                voidedAt = row.voidedAt,
                voidedBy = row.voidedBy?.let { InvoicePerson(it, people[it]) },
                version = row.version,
                createdAt = row.createdAt,
                createdBy = row.createdBy,
                updatedAt = row.updatedAt,
                updatedBy = row.updatedBy,
            )
        }
    }

    companion object {
        const val ENTITY = "sat_payment"
        const val SERIES = "PSA"
        const val BANK_ACCOUNT_ID = "bankAccountId"
        const val PAYMENT_DATE = "paymentDate"
        const val COUNT = "count"
        const val DUCA_ID = "ducaId"

        /** The check on `sat_payment.line_count`, and the most a payment to SAT pays at once. */
        const val MAX_LINES = 10_000
        private const val MAX_AUDITED = 200
        private const val MAX_PAYABLE_DUCAS = 200
        private const val MONTH_TEXT = 7
        private const val WITHHOLDING_IN_SAT = "EN_PAGO_SAT"
        private const val WITHHOLDING_PAID_SAT = "PAGADA_SAT"
        private const val ROLE_ISR_WITHHELD = "ISR_WITHHELD"
        private const val MAX_CONCEPT = 200
        private const val TRE_REFERENCE_DUPLICATE = "TRE_REFERENCE_DUPLICATE"

        private const val COLUMNS =
            "id, number, kind, tax_type, status, period_month, bank_account_id, bank_ledger_account_id, method, reference, " +
                "reference_set_at, " +
                "reference_set_by, payment_date, currency, total, line_count, notes, current_round_id, entry_id, void_reason, " +
                "voided_at, voided_by, version, created_at, created_by, updated_at, updated_by"
    }
}
