package com.bbacore.integrations.dte

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.purchasing.api.BulkInvoiceRefused
import com.bbacore.purchasing.api.DteCheck
import com.bbacore.purchasing.api.ExpenseInvoiceCommand
import com.bbacore.purchasing.api.InvoiceDteType
import com.bbacore.purchasing.api.ReceivedDteChecks
import com.bbacore.purchasing.api.RecordedInvoice
import com.bbacore.purchasing.api.SupplierInvoiceCommand
import com.bbacore.purchasing.api.SupplierInvoices
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.Locale
import java.util.UUID

/**
 * UC-INT-004 (record one row through UC-PAY-003's body) and UC-INT-005 (record the ready rows in bulk as one-line expense invoices),
 * increment 10b stage 2. Every invoice is recorded by purchasing (`purchasing.api.SupplierInvoices`, UC-PAY-003's own code); this
 * module only checks that the invoice is the row's DTE and links the row to it.
 *
 * Lock order (UseCase-INT.md, "Lock order"): the batch `FOR NO KEY UPDATE`, then its rows in id order, then purchasing's (the
 * order, the supplier, the branch and the cost centres, the counters, the posting). Under the batch's and the rows' locks every row
 * is analysed again (BR-INT-004); purchasing then checks its own rules under its locks, an invoice of the same authorisation
 * recorded by hand meanwhile included (`PAY_DUPLICATE_AUTHORIZATION`, BR-PAY-002 as widened 2026-11-28, its check and its unique
 * index). What can still change between the analysis and the supplier's lock (a supplier's NIT) is checked again once the invoices
 * are recorded, with the supplier still locked: so whatever the deferred `dte_import_row_invoice_check` would refuse at commit is
 * answered first with a code (`INT_ROW_MISMATCH`, `INT_ROW_NOT_READY`), never a `500`.
 */
@Service
internal class DteRecordService(
    private val jdbc: JdbcClient,
    private val store: DteStore,
    private val analysis: DteAnalysis,
    private val checks: ReceivedDteChecks,
    private val invoices: SupplierInvoices,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    /** UC-INT-004. The step and flow numbers are the use case's. */
    @Transactional
    fun record(
        batchId: UUID,
        rowId: UUID,
        expectedVersion: Long,
        command: SupplierInvoiceCommand,
        session: CurrentSession,
    ): DteRowResponse {
        // Step 4: the batch, then the row of that batch; its version; the analysis again under the locks.
        val batch = store.batch(batchId, DteLock.NO_KEY_UPDATE) ?: throw notFound() // E2
        val row = store.row(batchId, rowId, DteLock.NO_KEY_UPDATE) ?: throw notFound()
        if (row.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to row.version)) // E5
        val had = analysis.analysed(listOf(row)).single()
        if (had.row.status != DteRowState.LISTA && had.row.status != DteRowState.CON_OC) throw statusInvalid(had.row) // E3

        // Step 5: the body is the row's DTE (E4).
        mismatch(row, had.check, command)?.let { throw it }

        // Step 6: purchasing records it (UC-PAY-003 steps 4 to 12; its refusals pass unchanged, E6).
        val recorded = invoices.record(command, session)
        when (val change = verify(listOf(row to recorded)).firstOrNull()?.second) {
            is Change.Supplier -> throw mismatch(SUPPLIER_ID, change.now) // E4
            is Change.Duplicate -> throw ApiException(
                IntErrorCode.INT_ROW_STATUS_INVALID,
                mapOf(
                    "status" to DUPLICADA,
                    "issues" to listOf(DUPLICATE),
                ),
            ) // E3
            null -> Unit
        }

        // Step 7.
        val now = clock.instant()
        link(row, recorded, now, session)
        store.touch(batch, now, session.userId)
        val previous = row.invoiceId?.let { invoices.states(listOf(it))[it]?.number }
        auditRecord(batch.id, row, had.row.status, recorded, previous, MODE_ONE, session)
        return analysis.analyse(listOf(checkNotNull(store.row(batchId, rowId, DteLock.NONE))), session.permissions).single()
    }

    /** UC-INT-005. The step and flow numbers are the use case's. */
    @Transactional
    fun recordBulk(
        batchId: UUID,
        expectedVersion: Long,
        branchId: UUID,
        rowIds: List<UUID>,
        session: CurrentSession,
    ): DteBatchResponse {
        // Step 4: the batch and its version, then the rows named in id order; the analysis again under the locks.
        val batch = store.batch(batchId, DteLock.NO_KEY_UPDATE) ?: throw notFound() // E3
        if (batch.version != expectedVersion) {
            throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to batch.version)) // E6
        }
        val locked = store.rowsByIds(batchId, rowIds, DteLock.NO_KEY_UPDATE).associateBy { it.id }
        val missing = rowIds.withIndex().filter { it.value !in locked }
        if (missing.isNotEmpty()) {
            throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors = missing.map { FieldError("$ROW_IDS[${it.index}]", FieldErrorCode.REFERENCE_NOT_FOUND) },
            ) // E2
        }
        val rows = locked.values.sortedBy { it.position }
        val analysed = analysis.analysed(rows)
        analysed.firstOrNull { it.row.status != DteRowState.LISTA || !it.row.bulkReady }?.let { throw notReady(it.row) } // E4

        // Step 5: one one-line expense invoice per row, in row order, through purchasing (all or none, E5).
        val commands =
            analysed.map { a ->
                val supplier = checkNotNull(a.check.supplier) { "a LISTA row names a supplier" }
                val expense = checkNotNull(a.check.expense) { "a LISTA row has its expense check" }
                val row = rows.single { it.id == a.row.id }
                ExpenseInvoiceCommand(
                    supplierId = supplier.id,
                    // Slice 11a-1 (BR-INT-005): the invoice takes the row's type; a bulk-ready row is FACT, FCAM or FPEQ (BR-INT-004).
                    dteType = InvoiceDteType.valueOf(row.dteType),
                    dteSeries = row.series,
                    dteNumber = row.number,
                    dteAuthorization = row.authorization,
                    invoiceDate = row.issueDate,
                    branchId = branchId,
                    costCenterId = expense.costCenter?.id,
                    vatCredit = expense.vatCredit,
                    accountId = checkNotNull(expense.account) { "a bulk-ready row has a debit account" }.id,
                    description = description(row),
                    total = row.total,
                    // Slice 17-rest stage 5 (BR-TAX-030): the DTE's IDP, outside the expense line.
                    idp = row.idp ?: 0,
                )
            }
        val recorded =
            try {
                invoices.recordExpenses(commands, session)
            } catch (refused: BulkInvoiceRefused) {
                val row = rows[refused.index]
                throw ApiException(
                    IntErrorCode.INT_BULK_ROW_REFUSED,
                    mapOf(
                        "row" to row.position,
                        "rowId" to row.id,
                        "reason" to refused.refusal.errorCode.code,
                        "reasonParams" to reasonParams(refused.refusal),
                    ),
                )
            }
        val pairs = rows.zip(recorded)
        verify(pairs).firstOrNull()?.let { (row, change) ->
            // In bulk, a row that is no longer the DTE's invoice is a row no longer ready (E4), with its state as it is now apart from
            // the invoice this request recorded: another live invoice of the DTE, or no supplier (or another one) with its NIT.
            val (status, issues) =
                when (change) {
                    is Change.Duplicate -> DUPLICADA to listOf(DUPLICATE)
                    is Change.Supplier -> {
                        val unknown = change.now == null
                        if (unknown) DteRowState.EXCEPCION.name to listOf(SUPPLIER_UNKNOWN) else DteRowState.LISTA.name to emptyList()
                    }
                }
            throw ApiException(
                IntErrorCode.INT_ROW_NOT_READY,
                mapOf("row" to row.position, "rowId" to row.id, "status" to status, "issues" to issues),
            )
        }

        // Step 6.
        val now = clock.instant()
        val states = analysed.associate { it.row.id to it.row.status }
        val previous = invoices.states(rows.mapNotNull { it.invoiceId })
        pairs.forEach { (row, invoice) ->
            link(row, invoice, now, session)
            auditRecord(batch.id, row, states.getValue(row.id), invoice, row.invoiceId?.let { previous[it]?.number }, MODE_BULK, session)
        }
        store.touch(batch, now, session.userId)
        val fresh = checkNotNull(store.batch(batchId, DteLock.NONE))
        return store.responses(listOf(fresh)).single().copy(
            recorded =
                pairs.map { (row, invoice) ->
                    DteRecordedView(row.id, row.position, DteRecordedInvoice(invoice.id, invoice.number))
                },
        )
    }

    /**
     * UC-INT-004 E4 (BR-INT-005): the first field of the body that is not the row's DTE, in the use case's order, or null. The
     * supplier is the one the row's NIT names now (the analysis under the row's lock).
     */
    private fun mismatch(
        row: StoredRow,
        check: DteCheck,
        command: SupplierInvoiceCommand,
    ): ApiException? {
        val supplier = check.supplier?.id
        return when {
            command.supplierId != supplier -> mismatch(SUPPLIER_ID, supplier)
            upper(command.dteSeries) != upper(row.series) -> mismatch(DTE_SERIES, row.series)
            upper(command.dteNumber) != upper(row.number) -> mismatch(DTE_NUMBER, row.number)
            command.dteAuthorization != row.authorization -> mismatch(DTE_AUTHORIZATION, row.authorization)
            command.invoiceDate != row.issueDate -> mismatch(INVOICE_DATE, row.issueDate.toString())
            command.total != row.total -> mismatch(TOTAL, row.total)
            // Slice 17-rest stage 5 (BR-TAX-030): the invoice carries the DTE's IDP, none when the file gave none.
            command.idp != (row.idp ?: 0L) -> mismatch(IDP, row.idp ?: 0L)
            // Slice 11a-1: the DTE type is the row's (prefilled read-only on the form).
            command.dteType.name != row.dteType -> mismatch(DTE_TYPE, row.dteType)
            // A small taxpayer's invoice gives no IVA credit (BR-TAX-016), whatever the supplier's regime on record.
            command.vatCredit && row.dteType == SMALL_TAXPAYER -> mismatch(VAT_CREDIT, false)
            // SAT's file gives the IVA as 0 (the user, 2026-11-28, M1; BR-INT-005): no IVA credit the DTE does not carry. An absent IVA
            // (null: the file has no such column) is never a reason; any other difference is recorded in the audit event instead.
            command.vatCredit && row.vat == 0L -> mismatch(VAT_CREDIT, false)
            else -> null
        }
    }

    /**
     * What the deferred `dte_import_row_invoice_check` proves at commit, checked now with the suppliers still locked by purchasing,
     * so a change since the analysis is a code and not a `500`: each invoice's supplier, read under its lock, still has the row's
     * NIT; and no other live invoice records the DTE. Since the 10b fix round purchasing refuses another live invoice of the
     * authorisation itself (`PAY_DUPLICATE_AUTHORIZATION`, and `supplier_invoice_dte_authorization_uq` behind it) and of the
     * supplier's series and number (`PAY_DUPLICATE_INVOICE`), so the duplicate branch is a second line that no interleaving is known
     * to reach. The invoice's series, number, authorisation, date and total are the row's by construction (E4 above, or built from
     * the row). One call to purchasing for every row.
     */
    private fun verify(pairs: List<Pair<StoredRow, RecordedInvoice>>): List<Pair<StoredRow, Change>> {
        val again = checks.check(pairs.map { DteAnalysis.candidate(it.first) })
        return pairs.mapNotNull { (row, invoice) ->
            val check = checkNotNull(again[row.id]) { "every candidate is answered" }
            when {
                invoice.supplierNit != row.issuerNit || check.supplier?.id != invoice.supplierId ->
                    row to
                        Change.Supplier(check.supplier?.id)
                check.duplicates.any { it.id != invoice.id } -> row to Change.Duplicate
                else -> null
            }
        }
    }

    /** What changed since the analysis, found once the invoices are recorded under the suppliers' locks. */
    private sealed interface Change {
        /** No supplier has the row's NIT now, or another one ([now]) has it. */
        class Supplier(
            val now: UUID?,
        ) : Change

        /** Another live invoice records the DTE. */
        data object Duplicate : Change
    }

    /**
     * The row `REGISTRADA` with [invoice]: a conditional update on the version read under its lock. A row recorded again after its
     * invoice was voided (UC-INT-004 A2) takes a record time after the previous one, as the row's guard asks.
     */
    private fun link(
        row: StoredRow,
        invoice: RecordedInvoice,
        now: Instant,
        session: CurrentSession,
    ) {
        val recordedAt =
            row.recordedAt
                ?.truncatedTo(
                    ChronoUnit.MICROS,
                )?.takeIf { !now.truncatedTo(ChronoUnit.MICROS).isAfter(it) }
                ?.plus(1, ChronoUnit.MICROS)
                ?: now
        val updated =
            jdbc
                .sql(
                    "UPDATE dte_import_row SET status = 'REGISTRADA', invoice_id = :invoice, recorded_at = :recordedAt, " +
                        "recorded_by = :user, version = version + 1, updated_at = :now, updated_by = :user " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version AND status IN ('PENDIENTE', 'REGISTRADA')",
                ).param("invoice", invoice.id)
                .param("recordedAt", recordedAt.toSqlTimestamp())
                .param("user", session.userId)
                .param("now", now.toSqlTimestamp())
                .param("tenant", TenantContext.require())
                .param("id", row.id)
                .param("version", row.version)
                .update()
        check(updated == 1) { "the row was locked, so the conditional update must find it" }
    }

    @Suppress("LongParameterList")
    private fun auditRecord(
        batch: UUID,
        row: StoredRow,
        had: DteRowState,
        invoice: RecordedInvoice,
        previous: String?,
        mode: String,
        session: CurrentSession,
    ) = audit.write(
        AuditEvent(
            actor = AuditActor.User(session.userId),
            action = "dte_import_row.record",
            entityType = DteImportService.ROW_ENTITY,
            entityId = row.id,
            before = mapOf("status" to had.name, "invoice" to previous),
            after =
                linkedMapOf(
                    "batch" to batch,
                    "position" to row.position,
                    "nit" to row.issuerNit,
                    "series" to row.series,
                    "number" to row.number,
                    "invoice" to invoice.number,
                    "previousInvoice" to previous,
                    "mode" to mode,
                    // The IVA the invoice computed and the one SAT's file gives (null when it gives none), so a difference that
                    // UC-INT-004 allows stays on record (the user, 2026-11-28, M1; BR-INT-005).
                    "vat" to invoice.vat,
                    "fileVat" to row.vat,
                    "vatDiffers" to (row.vat != null && row.vat != invoice.vat),
                ),
        ),
    )

    /**
     * UC-INT-005: "DTE {serie}-{número} {emisor}", one line: a control character (the issuer's tab) and a Unicode format character
     * (category Cf: the bidirectional controls, the zero-width ones) become a space (Claude's choice, 2026-11-28, L4), then cut at 200
     * code points (the columns' `char_length`), never inside a surrogate pair.
     */
    private fun description(row: StoredRow): String {
        val text = "DTE ${row.series}-${row.number} ${row.issuerName}"
        val out = StringBuilder()
        var points = 0
        var index = 0
        while (index < text.length && points < MAX_DESCRIPTION) {
            val point = text.codePointAt(index)
            val blank = Character.isISOControl(point) || Character.getType(point) == Character.FORMAT.toInt()
            if (blank) out.append(' ') else out.appendCodePoint(point)
            points++
            index += Character.charCount(point)
        }
        return out.toString().trimEnd()
    }

    /** The refusal's params; a `VALIDATION_FAILED` carries its field errors there (it has no params of its own). */
    private fun reasonParams(refusal: ApiException): Map<String, Any?> =
        if (refusal.fieldErrors.isEmpty()) {
            refusal.params
        } else {
            refusal.params +
                (
                    "fieldErrors" to
                        refusal.fieldErrors.map { mapOf("field" to it.field, "code" to it.code, "params" to it.params) }
                )
        }

    private fun statusInvalid(row: DteRowResponse) =
        ApiException(IntErrorCode.INT_ROW_STATUS_INVALID, mapOf("status" to row.status.name, "issues" to row.issues.map { it.code }))

    private fun notReady(row: DteRowResponse) =
        ApiException(
            IntErrorCode.INT_ROW_NOT_READY,
            mapOf("row" to row.position, "rowId" to row.id, "status" to row.status.name, "issues" to row.issues.map { it.code }),
        )

    private fun mismatch(
        field: String,
        expected: Any?,
    ) = ApiException(IntErrorCode.INT_ROW_MISMATCH, mapOf("field" to field, "expected" to expected))

    private fun upper(text: String) = text.uppercase(Locale.ROOT)

    private fun notFound() = ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private companion object {
        const val MODE_ONE = "ONE"
        const val MODE_BULK = "BULK"
        const val ROW_IDS = "rowIds"
        const val SUPPLIER_ID = "supplierId"
        const val DTE_SERIES = "dteSeries"
        const val DTE_NUMBER = "dteNumber"
        const val DTE_AUTHORIZATION = "dteAuthorization"
        const val INVOICE_DATE = "invoiceDate"
        const val TOTAL = "total"
        const val IDP = "idp"
        const val DTE_TYPE = "dteType"
        const val VAT_CREDIT = "vatCredit"
        const val SMALL_TAXPAYER = "FPEQ"
        const val DUPLICADA = "DUPLICADA"
        const val DUPLICATE = "DUPLICATE_INVOICE"
        const val SUPPLIER_UNKNOWN = "SUPPLIER_UNKNOWN"
        const val MAX_DESCRIPTION = 200
    }
}
