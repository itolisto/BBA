package com.bbacore.purchasing.pay

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.partners.api.Suppliers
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
 * UC-PAY-030 (BR-PAY-040): a supplier's statement of account over `from`..`to`. The opening and the closing are the payables aging's
 * totals of the supplier at `from - 1` and at `to` ([PayablesService.totals], BR-PAY-007), the movements between them are read on
 * BR-PAY-007's dates, the open documents are the aging's own rows at `to` ([PayablesService.openInvoices]). One snapshot (repeatable
 * read): the balances, the movements and the open documents agree.
 */
@Service
internal class SupplierStatementService(
    private val jdbc: JdbcClient,
    private val suppliers: Suppliers,
    private val payables: PayablesService,
    private val audit: AuditWriter,
) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun statement(
        supplierId: UUID,
        from: LocalDate,
        to: LocalDate,
    ): SupplierStatementResponse = read(supplierId, from, to)

    /** A2: the statement as a CSV, audited as `report.export` in the transaction that read it. */
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    fun csv(
        supplierId: UUID,
        from: LocalDate,
        to: LocalDate,
        session: CurrentSession,
    ): Csv {
        val statement = read(supplierId, from, to)
        val csv =
            Csv()
                .row("Estado de cuenta", statement.supplier.code, statement.supplier.legalName, statement.supplier.nit)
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
        csv.row().row("Documentos abiertos").row("Factura", "DTE", "Fecha", "Vencimiento", "Total", "Saldo", "Días vencidos")
        statement.openDocuments.forEach {
            csv.row(it.number, it.dte, it.date.toString(), it.dueDate.toString(), m(it.total), m(it.balance), it.daysPastDue)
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
                        "supplierId" to supplierId.toString(),
                        "from" to from.toString(),
                        "to" to to.toString(),
                    ),
            ),
        )
        return csv
    }

    private fun m(cents: Long): Csv.Cell = Csv.money(cents)

    private fun read(
        supplierId: UUID,
        from: LocalDate,
        to: LocalDate,
    ): SupplierStatementResponse {
        val supplier = suppliers.find(listOf(supplierId))[supplierId] ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        val opening = payables.totals(from.minusDays(1), supplierId).second.total
        var balance = opening
        val movements =
            jdbc
                .sql(MOVEMENTS)
                .params(mapOf("tenant" to TenantContext.require(), "supplier" to supplierId, "from" to from, "to" to to))
                .query { rs, _ ->
                    val charge = rs.getLong("charge")
                    val credit = rs.getLong("credit")
                    balance += charge - credit
                    SupplierStatementMovement(
                        date = rs.getObject("day", LocalDate::class.java),
                        kind = SupplierStatementKind.valueOf(rs.getString("kind")),
                        documentType = SupplierStatementDocument.valueOf(rs.getString("document_type")),
                        documentId = rs.getObject("document_id", UUID::class.java),
                        number = rs.getString("number"),
                        reference = rs.getString("reference"),
                        dueDate = rs.getObject("due_date", LocalDate::class.java),
                        charge = charge,
                        credit = credit,
                        balance = balance,
                    )
                }.list()
        return SupplierStatementResponse(
            supplier = StatementSupplierRef(supplier.id, supplier.code, supplier.legalName, supplier.nit, supplier.status),
            from = from,
            to = to,
            openingBalance = opening,
            movements = movements,
            totals = SupplierStatementTotals(charges = movements.sumOf { it.charge }, credits = movements.sumOf { it.credit }),
            closingBalance = payables.totals(to, supplierId).second.total,
            openDocuments = payables.openInvoices(to, supplierId) + payables.openNotes(to, supplierId),
        )
    }

    companion object {
        /** The report's name in the `report.export` event (UC-PAY-030 A2). */
        const val REPORT = "SUPPLIER_ACCOUNT_STATEMENT"

        /** The CSV's names of the kinds (the file is the server's own document, in Spanish). */
        private val KINDS =
            mapOf(
                SupplierStatementKind.INVOICE to "Factura de proveedor",
                SupplierStatementKind.INVOICE_VOID to "Anulación de factura",
                SupplierStatementKind.PAYMENT to "Pago",
                SupplierStatementKind.PAYMENT_VOID to "Anulación de pago",
                SupplierStatementKind.ADVANCE_APPLICATION to "Aplicación de anticipo",
                SupplierStatementKind.ADVANCE_APPLICATION_VOID to "Anulación de aplicación de anticipo",
                SupplierStatementKind.CREDIT_NOTE to "Nota de crédito de proveedor",
                SupplierStatementKind.CREDIT_NOTE_VOID to "Anulación de nota de crédito",
                SupplierStatementKind.REGULARISATION to "Nota de regularización de proveedor",
                SupplierStatementKind.REGULARISATION_VOID to "Anulación de nota de regularización",
            )

        private const val GT = "AT TIME ZONE 'America/Guatemala')::date"

        /**
         * The movements of `:supplier` dated `:from`..`:to` (BR-PAY-040 on BR-PAY-007's clauses), by date, then the event's time, then
         * the document's id, the rank (an invoice's own movement before its application) and the kind. An invoice counts once
         * posted (BR-PAY-007; user, 2026-12-07), on its invoice date, the date of its entry, even when it was recorded or authorised later; a waiting or discarded one, never posted, never appears; a
         * payment counts once posted (`CONTABILIZADO`, or
         * `ANULADO`, which only a posted one becomes), on its payment date, and its void on its own; one pending approval or rejected
         * never appears. Since slice 14c-1 a payment of advances only (`total` 0: its `ANTICIPO` lines touch no payable, BR-PAY-045)
         * never appears either. Since its part b (BR-PAY-032) an invoice that applies an advance charges its total and the application
         * credits the part the advance pays right after it, on the same date (`rank`), so an invoice an advance pays whole shows with
         * its application and moves the balance by nothing; its void credits the total and gives the application back by a charge.
         * Meant to use `supplier_invoice_supplier_idx` and `supplier_payment_supplier_idx`; not measured at volume yet.
         */
        val MOVEMENTS =
            "SELECT day, at, kind, document_type, document_id, number, reference, due_date, charge, credit FROM (" +
                "SELECT i.invoice_date AS day, i.posted_at AS at, 'INVOICE' AS kind, 'SUPPLIER_INVOICE' AS document_type, " +
                "i.id AS document_id, i.number, i.dte_series || '-' || i.dte_number AS reference, i.due_date, i.total AS charge, " +
                "0::bigint AS credit, 0 AS rank FROM supplier_invoice i " +
                "WHERE i.tenant_id = :tenant AND i.supplier_id = :supplier AND i.posted_at IS NOT NULL " +
                "AND i.invoice_date BETWEEN :from AND :to " +
                "UNION ALL " +
                "SELECT i.invoice_date, i.posted_at, 'ADVANCE_APPLICATION', 'SUPPLIER_INVOICE', i.id, i.number, a.number, i.due_date, 0, " +
                "i.advance_applied, 1 FROM supplier_invoice i JOIN advance a ON a.tenant_id = i.tenant_id AND a.id = i.advance_id " +
                "WHERE i.tenant_id = :tenant AND i.supplier_id = :supplier AND i.posted_at IS NOT NULL AND i.advance_applied > 0 " +
                "AND i.invoice_date BETWEEN :from AND :to " +
                "UNION ALL " +
                "SELECT (i.voided_at $GT, i.voided_at, 'INVOICE_VOID', 'SUPPLIER_INVOICE', i.id, i.number, " +
                "i.dte_series || '-' || i.dte_number, i.due_date, 0, i.total, 0 FROM supplier_invoice i " +
                "WHERE i.tenant_id = :tenant AND i.supplier_id = :supplier AND i.status = 'ANULADA' " +
                "AND (i.voided_at $GT BETWEEN :from AND :to " +
                "UNION ALL " +
                "SELECT (i.voided_at $GT, i.voided_at, 'ADVANCE_APPLICATION_VOID', 'SUPPLIER_INVOICE', i.id, i.number, a.number, " +
                "i.due_date, i.advance_applied, 0, 1 FROM supplier_invoice i JOIN advance a ON a.tenant_id = i.tenant_id " +
                "AND a.id = i.advance_id WHERE i.tenant_id = :tenant AND i.supplier_id = :supplier AND i.status = 'ANULADA' " +
                "AND i.advance_applied > 0 AND (i.voided_at $GT BETWEEN :from AND :to " +
                "UNION ALL " +
                "SELECT p.payment_date, p.created_at, 'PAYMENT', 'SUPPLIER_PAYMENT', p.id, p.number, p.reference, NULL, 0, p.total, 0 " +
                "FROM supplier_payment p WHERE p.tenant_id = :tenant AND p.supplier_id = :supplier " +
                "AND p.status IN ('CONTABILIZADO', 'ANULADO') AND p.total > 0 AND p.payment_date BETWEEN :from AND :to " +
                "UNION ALL " +
                "SELECT (p.voided_at $GT, p.voided_at, 'PAYMENT_VOID', 'SUPPLIER_PAYMENT', p.id, p.number, p.reference, NULL, p.total, " +
                "0, 0 FROM supplier_payment p WHERE p.tenant_id = :tenant AND p.supplier_id = :supplier AND p.status = 'ANULADO' " +
                "AND p.total > 0 AND (p.voided_at $GT BETWEEN :from AND :to" +
                " UNION ALL " +
                // Slice 14d-1 (BR-PAY-049): a credit note's applied part credits the supplier on the note's date, shown under the cited
                // invoice (document_id) with the note's own number; its void gives it back on the date of the void.
                "SELECT c.note_date, c.created_at, 'CREDIT_NOTE', 'SUPPLIER_INVOICE', c.cited_invoice_id, c.number, " +
                "c.dte_series || '-' || c.dte_number, NULL, 0, c.applied_to_invoice, 2 FROM supplier_credit_note c " +
                "WHERE c.tenant_id = :tenant AND c.supplier_id = :supplier AND c.applied_to_invoice > 0 " +
                "AND c.note_date BETWEEN :from AND :to " +
                "UNION ALL " +
                "SELECT (c.voided_at $GT, c.voided_at, 'CREDIT_NOTE_VOID', 'SUPPLIER_INVOICE', c.cited_invoice_id, c.number, " +
                "c.dte_series || '-' || c.dte_number, NULL, c.applied_to_invoice, 0, 2 FROM supplier_credit_note c " +
                "WHERE c.tenant_id = :tenant AND c.supplier_id = :supplier AND c.status = 'ANULADA' AND c.applied_to_invoice > 0 " +
                "AND (c.voided_at $GT BETWEEN :from AND :to" +
                " UNION ALL " +
                // Slice 14d-2 (BR-PAY-051): an ABONO note, once approved, is owed to the supplier on the note's date; its void gives it
                // back on the date of the void. A CARGO note is a debit balance, outside the payables.
                "SELECT r.note_date, r.created_at, 'REGULARISATION', 'SUPPLIER_REGULARISATION', r.id, r.number, NULL, NULL, r.amount, " +
                "0::bigint, 0 FROM supplier_regularisation r WHERE r.tenant_id = :tenant AND r.supplier_id = :supplier AND " +
                "r.kind = 'ABONO' AND r.status IN ('CONTABILIZADA', 'ANULADA') AND r.note_date BETWEEN :from AND :to " +
                "UNION ALL " +
                "SELECT (r.voided_at $GT, r.voided_at, 'REGULARISATION_VOID', 'SUPPLIER_REGULARISATION', r.id, r.number, NULL, NULL, " +
                "0, r.amount, 0 FROM supplier_regularisation r WHERE r.tenant_id = :tenant AND r.supplier_id = :supplier AND " +
                "r.kind = 'ABONO' AND r.status = 'ANULADA' AND (r.voided_at $GT BETWEEN :from AND :to" +
                ") m ORDER BY day, at, document_id, rank, kind, number"
    }
}
