package com.bbacore.sales.rec

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.partners.api.Customers
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.export.Csv
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate
import java.util.UUID

/**
 * UC-SAL-025 (BR-SAL-032): a customer's statement of account over `from`..`to`. The opening and the closing are the receivables
 * aging's totals of the customer at `from - 1` and at `to` ([ReceivablesService.totals], BR-SAL-021), so the statement and the aging
 * have one home; the movements between them are read on BR-SAL-021's dates, the open documents are the aging's own rows at `to`
 * ([ReceivablesService.openSales]). One snapshot (repeatable read): the balances, the movements and the open documents agree.
 */
@Service
internal class CustomerStatementService(
    private val jdbc: JdbcClient,
    private val customers: Customers,
    private val receivables: ReceivablesService,
    private val audit: AuditWriter,
) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun statement(
        customerId: UUID,
        from: LocalDate,
        to: LocalDate,
    ): CustomerStatementResponse = read(customerId, from, to)

    /** A4: the statement as a CSV, audited as `report.export` in the transaction that read it. */
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    fun csv(
        customerId: UUID,
        from: LocalDate,
        to: LocalDate,
        session: CurrentSession,
    ): Csv {
        val statement = read(customerId, from, to)
        val csv =
            Csv()
                .row("Estado de cuenta", statement.customer.code, statement.customer.legalName, statement.customer.nit)
                .row("Desde", from.toString(), "Hasta", to.toString())
                .row("Fecha", "Movimiento", "Documento", "Referencia", "Vencimiento", "Cargo", "Abono", "Saldo")
        csv.row(from.toString(), "Saldo inicial", "", "", "", m(0), m(0), m(statement.openingBalance))
        statement.movements.forEach {
            csv.row(
                it.date.toString(),
                KINDS.getValue(it.kind),
                it.number,
                it.reference,
                it.dueDate?.toString(),
                m(it.charge),
                m(it.credit),
                m(it.balance),
            )
        }
        csv.row(to.toString(), "Totales", "", "", "", m(statement.totals.charges), m(statement.totals.credits), m(statement.closingBalance))
        csv.row().row("Documentos abiertos").row("Documento", "Fecha", "Vencimiento", "Total", "Saldo", "Días vencidos")
        statement.openDocuments.forEach {
            csv.row(it.number, it.date.toString(), it.dueDate.toString(), m(it.total), m(it.balance), it.daysPastDue)
        }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "report.export",
                entityType = "report",
                entityId = null,
                after =
                    mapOf(
                        "report" to REPORT,
                        "format" to "csv",
                        "customerId" to customerId.toString(),
                        "from" to from.toString(),
                        "to" to to.toString(),
                    ),
            ),
        )
        return csv
    }

    private fun m(cents: Long): Csv.Cell = Csv.money(cents)

    private fun read(
        customerId: UUID,
        from: LocalDate,
        to: LocalDate,
    ): CustomerStatementResponse {
        val customer = customers.find(listOf(customerId))[customerId] ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        val opening = receivables.totals(from.minusDays(1), customerId).second.total
        var balance = opening
        val movements =
            jdbc
                .sql(MOVEMENTS)
                .params(mapOf("tenant" to TenantContext.require(), "customer" to customerId, "from" to from, "to" to to))
                .query { rs, _ ->
                    val charge = rs.getLong("charge")
                    val credit = rs.getLong("credit")
                    balance += charge - credit
                    CustomerStatementMovement(
                        date = rs.getObject("day", LocalDate::class.java),
                        kind = CustomerStatementKind.valueOf(rs.getString("kind")),
                        documentType = CustomerStatementDocument.valueOf(rs.getString("document_type")),
                        documentId = rs.getObject("document_id", UUID::class.java),
                        number = rs.getString("number"),
                        reference = rs.getString("reference"),
                        dueDate = rs.getObject("due_date", LocalDate::class.java),
                        charge = charge,
                        credit = credit,
                        balance = balance,
                    )
                }.list()
        return CustomerStatementResponse(
            customer = StatementCustomerRef(customer.id, customer.code, customer.legalName, customer.nit, customer.status),
            from = from,
            to = to,
            openingBalance = opening,
            movements = movements,
            totals = StatementTotals(charges = movements.sumOf { it.charge }, credits = movements.sumOf { it.credit }),
            closingBalance = receivables.totals(to, customerId).second.total,
            openDocuments = receivables.openSales(to, customerId),
        )
    }

    companion object {
        /** The report's name in the `report.export` event (UC-SAL-025 A2). */
        const val REPORT = "CUSTOMER_ACCOUNT_STATEMENT"

        /** The CSV's names of the kinds (the file is the server's own document, in Spanish). */
        private val KINDS =
            mapOf(
                CustomerStatementKind.SALE to "Factura de venta",
                CustomerStatementKind.SALE_VOID to "Anulación de factura",
                CustomerStatementKind.RECEIPT to "Recibo",
                CustomerStatementKind.RECEIPT_VOID to "Anulación de recibo",
                CustomerStatementKind.CHEQUE_RETURN to "Cheque devuelto",
                CustomerStatementKind.CHEQUE_RETURN_VOID to "Anulación de la devolución",
                CustomerStatementKind.NOTE_CARGO to "Nota de cargo",
                CustomerStatementKind.NOTE_CARGO_VOID to "Anulación de nota de cargo",
                CustomerStatementKind.NOTE_ABONO to "Nota de abono",
                CustomerStatementKind.NOTE_ABONO_VOID to "Anulación de nota de abono",
                CustomerStatementKind.SALE_NOTE to "Nota de crédito",
                CustomerStatementKind.SALE_NOTE_VOID to "Anulación de nota de crédito",
                CustomerStatementKind.DEBIT_NOTE to "Nota de débito",
                CustomerStatementKind.DEBIT_NOTE_VOID to "Anulación de nota de débito",
                CustomerStatementKind.PAYROLL_DEDUCTION to "Descuento de nómina",
                CustomerStatementKind.PAYROLL_DEDUCTION_RELEASE to "Anulación de descuento de nómina",
            )

        private const val GT = "AT TIME ZONE 'America/Guatemala')::date"

        /**
         * Whether the receipt `r` is returned at the date [day] (an SQL expression): a return of it dated on or before that day and not
         * voided by then, BR-SAL-021's clause as the aging reads it.
         */
        private fun returned(day: String) =
            "EXISTS (SELECT 1 FROM receipt_return u WHERE u.tenant_id = r.tenant_id AND u.receipt_id = r.id AND u.return_date <= $day " +
                "AND (u.status = 'REGISTRADA' OR (u.voided_at $GT > $day))"

        /**
         * The movements of `:customer` dated `:from`..`:to` (BR-SAL-032 on BR-SAL-021's clauses), by date, then the event's time, then
         * the document's id and the kind. A sale the certifier rejected and a cash sale never appear; every receipt was posted at its
         * insert, so each appears on its date, and its void on its own. As measured (AccountStatementPlanTest, 150 sales and receipts of
         * a customer in a year of 6 000): the sales and their voids through `sale_credit_customer_idx`, the receipts and their voids
         * through `receipt_customer_idx`, each receipt's returns through `receipt_return_receipt_idx`; 2.1 ms for a customer whose 150 receipts were all returned. A receipt's return
         * and its void are read as the days its returned state changes (BR-SAL-021's clause before and on each day a return of it is
         * dated or voided), so a second return dated inside the first one's days moves the balance once, as the aging does.
         */
        val MOVEMENTS =
            "SELECT day, at, kind, document_type, document_id, number, reference, due_date, charge, credit FROM (" +
                "SELECT s.sale_date AS day, s.created_at AS at, 'SALE' AS kind, 'SALE' AS document_type, s.id AS document_id, " +
                "s.number, NULL::text AS reference, s.due_date, s.total AS charge, 0::bigint AS credit FROM sale s " +
                "WHERE s.tenant_id = :tenant AND s.customer_id = :customer AND s.condition = 'CREDITO' AND s.fel_status <> 'RECHAZADO' " +
                "AND s.sale_date BETWEEN :from AND :to " +
                "UNION ALL " +
                "SELECT (s.voided_at $GT, s.voided_at, 'SALE_VOID', 'SALE', s.id, s.number, NULL, s.due_date, 0, s.total FROM sale s " +
                "WHERE s.tenant_id = :tenant AND s.customer_id = :customer AND s.condition = 'CREDITO' AND s.fel_status <> 'RECHAZADO' " +
                "AND s.status = 'ANULADA' AND (s.voided_at $GT BETWEEN :from AND :to " +
                "UNION ALL " +
                // Slice 14f (BR-SAL-035): a receipt credits its applications' sum, the money received plus the IVA withheld.
                // Slice 15c (BR-SAL-036): a posted cargo charges its amount on its date, an abono credits it; each void reverses on its own.
                "SELECT n.note_date, n.created_at, CASE n.kind WHEN 'CARGO' THEN 'NOTE_CARGO' ELSE 'NOTE_ABONO' END, 'NOTE', n.id, " +
                "n.number, NULL, n.due_date, CASE n.kind WHEN 'CARGO' THEN n.amount ELSE 0 END, " +
                "CASE n.kind WHEN 'CARGO' THEN 0 ELSE n.amount END FROM customer_note n " +
                "WHERE n.tenant_id = :tenant AND n.customer_id = :customer AND n.status IN ('CONTABILIZADA', 'ANULADA') " +
                "AND n.note_date BETWEEN :from AND :to " +
                "UNION ALL " +
                "SELECT (n.voided_at $GT, n.voided_at, CASE n.kind WHEN 'CARGO' THEN 'NOTE_CARGO_VOID' ELSE 'NOTE_ABONO_VOID' END, " +
                "'NOTE', " +
                "n.id, n.number, NULL, n.due_date, CASE n.kind WHEN 'CARGO' THEN 0 ELSE n.amount END, " +
                "CASE n.kind WHEN 'CARGO' THEN n.amount ELSE 0 END FROM customer_note n " +
                "WHERE n.tenant_id = :tenant AND n.customer_id = :customer AND n.status = 'ANULADA' " +
                "AND (n.voided_at $GT BETWEEN :from AND :to " +
                "UNION ALL " +
                // Slice 15d (BR-SAL-040): an authorised credit note refunded to the balance credits its total on its date, its
                // cancellation charges it back on its own.
                "SELECT t.note_date, t.created_at, 'SALE_NOTE', 'SALE_NOTE', t.id, t.number, NULL, NULL, 0, t.total FROM sale_note t " +
                "WHERE t.tenant_id = :tenant AND t.customer_id = :customer AND t.type = 'NCV' AND t.refund_form = 'SALDO' " +
                "AND t.status IN ('AUTORIZADA', 'ANULADA') AND t.note_date BETWEEN :from AND :to " +
                "UNION ALL " +
                "SELECT (t.voided_at $GT, t.voided_at, 'SALE_NOTE_VOID', 'SALE_NOTE', t.id, t.number, NULL, NULL, t.total, 0 " +
                "FROM sale_note t " +
                "WHERE t.tenant_id = :tenant AND t.customer_id = :customer AND t.type = 'NCV' AND t.refund_form = 'SALDO' " +
                "AND t.status = 'ANULADA' AND (t.voided_at $GT BETWEEN :from AND :to " +
                "UNION ALL " +
                // Slice 15d stage 5 (BR-SAL-041): an authorised debit note charges its total on its date, its cancellation credits it
                // back on its own (a note the certifier rejected is never shown, as a sale's).
                "SELECT t.note_date, t.created_at, 'DEBIT_NOTE', 'DEBIT_NOTE', t.id, t.number, NULL, t.due_date, t.total, 0 " +
                "FROM sale_note t WHERE t.tenant_id = :tenant AND t.customer_id = :customer AND t.type = 'NDV' " +
                "AND t.fel_status IS DISTINCT FROM 'RECHAZADO' AND t.status IN ('AUTORIZADA', 'ANULADA') " +
                "AND t.note_date BETWEEN :from AND :to " +
                "UNION ALL " +
                "SELECT (t.voided_at $GT, t.voided_at, 'DEBIT_NOTE_VOID', 'DEBIT_NOTE', t.id, t.number, NULL, t.due_date, 0, t.total " +
                "FROM sale_note t WHERE t.tenant_id = :tenant AND t.customer_id = :customer AND t.type = 'NDV' " +
                "AND t.fel_status IS DISTINCT FROM 'RECHAZADO' AND t.status = 'ANULADA' AND (t.voided_at $GT BETWEEN :from AND :to " +
                "UNION ALL " +
                // Slice 20f (BR-PRL-034): a payroll deduction credits its amount on the day it was applied, under the run's number with
                // the pay period as reference; its release charges it back on its own day.
                "SELECT (d.applied_at $GT, d.applied_at, 'PAYROLL_DEDUCTION', 'SALE', s.id, pr.number, " +
                "CASE WHEN pr.frequency IN ('MENSUAL', 'MENSUAL_ANTICIPO') THEN 'MES' WHEN extract(day FROM d.period_end) = 15 THEN 'Q1' " +
                "ELSE 'Q2' END || ' ' || " +
                "to_char(d.period_end, 'YYYY-MM'), NULL, 0, " +
                "d.amount FROM sale_payroll_deduction d JOIN sale s ON s.tenant_id = d.tenant_id AND s.id = d.sale_id " +
                "JOIN payroll_run pr ON pr.tenant_id = d.tenant_id AND pr.id = d.payroll_run_id " +
                "WHERE d.tenant_id = :tenant AND s.customer_id = :customer AND (d.applied_at $GT BETWEEN :from AND :to " +
                "UNION ALL " +
                "SELECT (d.released_at $GT, d.released_at, 'PAYROLL_DEDUCTION_RELEASE', 'SALE', s.id, pr.number, " +
                "CASE WHEN pr.frequency IN ('MENSUAL', 'MENSUAL_ANTICIPO') THEN 'MES' WHEN extract(day FROM d.period_end) = 15 THEN 'Q1' " +
                "ELSE 'Q2' END || ' ' || " +
                "to_char(d.period_end, 'YYYY-MM'), " +
                "NULL, d.amount, 0 FROM sale_payroll_deduction d JOIN sale s ON s.tenant_id = d.tenant_id AND s.id = d.sale_id " +
                "JOIN payroll_run pr ON pr.tenant_id = d.tenant_id AND pr.id = d.payroll_run_id " +
                "WHERE d.tenant_id = :tenant AND s.customer_id = :customer AND d.released_at IS NOT NULL " +
                "AND (d.released_at $GT BETWEEN :from AND :to " +
                "UNION ALL " +
                "SELECT r.receipt_date, r.created_at, 'RECEIPT', 'RECEIPT', r.id, r.number, r.reference, NULL, 0, " +
                "r.amount + r.vat_withheld " +
                "FROM receipt r " +
                "WHERE r.tenant_id = :tenant AND r.customer_id = :customer AND r.receipt_date BETWEEN :from AND :to " +
                "UNION ALL " +
                "SELECT (r.voided_at $GT, r.voided_at, 'RECEIPT_VOID', 'RECEIPT', r.id, r.number, r.reference, NULL, " +
                "r.amount + r.vat_withheld, 0 " +
                "FROM receipt r WHERE r.tenant_id = :tenant AND r.customer_id = :customer AND r.status = 'ANULADO' " +
                "AND (r.voided_at $GT BETWEEN :from AND :to " +
                "UNION ALL " +
                "SELECT x.day, x.at, CASE WHEN x.now_returned THEN 'CHEQUE_RETURN' ELSE 'CHEQUE_RETURN_VOID' END, 'RECEIPT', r.id, " +
                "r.number, r.reference, NULL, CASE WHEN x.now_returned THEN r.amount + r.vat_withheld ELSE 0 END, " +
                "CASE WHEN x.now_returned THEN 0 ELSE r.amount + r.vat_withheld END " +
                "FROM receipt r CROSS JOIN LATERAL (" +
                "SELECT e.day, max(e.at) AS at, ${returned("e.day")} AS now_returned, ${returned("e.day - 1")} AS was_returned FROM (" +
                "SELECT t.return_date AS day, t.created_at AS at FROM receipt_return t " +
                "WHERE t.tenant_id = r.tenant_id AND t.receipt_id = r.id " +
                "UNION ALL " +
                "SELECT (t.voided_at $GT, t.voided_at FROM receipt_return t " +
                "WHERE t.tenant_id = r.tenant_id AND t.receipt_id = r.id AND t.status = 'ANULADA'" +
                ") e WHERE e.day BETWEEN :from AND :to GROUP BY e.day" +
                ") x WHERE r.tenant_id = :tenant AND r.customer_id = :customer AND x.now_returned <> x.was_returned" +
                ") m ORDER BY day, at, document_id, kind"
    }
}
