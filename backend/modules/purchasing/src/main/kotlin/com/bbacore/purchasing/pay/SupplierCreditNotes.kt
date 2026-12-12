package com.bbacore.purchasing.pay

import com.bbacore.audit.api.ActorDirectory
import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditSeverity
import com.bbacore.audit.api.AuditWriter
import com.bbacore.inventory.api.StockDocument
import com.bbacore.inventory.api.StockDocumentType
import com.bbacore.inventory.api.StockEntries
import com.bbacore.inventory.api.StockReturnLine
import com.bbacore.kernel.SortKey
import com.bbacore.kernel.UuidV7
import com.bbacore.ledger.api.DocumentRef
import com.bbacore.ledger.api.DocumentType
import com.bbacore.ledger.api.PostedLine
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
import com.bbacore.platform.api.http.IfMatch
import com.bbacore.platform.api.idempotency.Created
import com.bbacore.platform.api.idempotency.Idempotency
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.ListResponse
import com.bbacore.platform.api.list.ListSpec
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.persistence.instantOrNull
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.time.BusinessDate
import com.bbacore.purchasing.pur.PurPermissions
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.enums.ParameterIn
import io.swagger.v3.oas.annotations.headers.Header
import io.swagger.v3.oas.annotations.media.ArraySchema
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseEntity
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.math.BigInteger
import java.sql.ResultSet
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

/**
 * UC-PAY-050..053 (slice 14d-1; BR-PAY-049): a supplier's credit note (NCRE) on a posted invoice: per line, goods returned (the
 * stock leaves at the cost its purchase came in at, `inventory.api.StockEntries.purchaseReturn`) or an expense line's amount lowered;
 * what lowers the invoice's payable (at most what is open and held by no payment) is applied to it, the rest is the supplier's debit
 * balance on the role `SUPPLIER_DEBIT_BALANCES`; posted at once through `ledger.api.Postings` (ADR-0016) as one `CO` entry; voided by
 * another person (BR-APR-007). Plain SQL with a lock and a conditional update; the database keeps the same rules (migrations
 * `inv_purchase_return` and `pay_supplier_credit_note`: the guard and the deferred `supplier_credit_note_agrees`).
 *
 * Lock order (UseCase-PAY.md, "The payments' lock order"). A note: the cited invoice `FOR NO KEY UPDATE`, the supplier, the `NCC`
 * counter, the stock (products in id order), `Postings.post`, the inserts. Its void: the note, the invoice, the supplier,
 * `Postings.voidFor` (`EntryVoidHolds`), the stock's undo, the updates. An invoice's void reads its live notes after the supplier's lock.
 */
@Service
internal class SupplierCreditNoteService(
    private val jdbc: JdbcClient,
    private val suppliers: Suppliers,
    private val systemAccounts: SystemAccounts,
    private val numbers: NumberSequences,
    private val postings: Postings,
    private val stock: StockEntries,
    private val actors: ActorDirectory,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    private class InvoiceHead(
        val id: UUID,
        val number: String,
        val supplierId: UUID,
        val status: String,
        val invoiceDate: LocalDate,
        val branchId: UUID,
        val costCenterId: UUID?,
        val businessLineId: UUID?,
        val projectId: UUID?,
        val vatCredit: Boolean,
        val vatRateBp: Int,
        val total: Long,
        val vatTotal: Long,
        val idp: Long,
        val lineCount: Int,
        val advanceApplied: Long,
        val creditApplied: Long,
        val entryId: UUID,
    ) {
        val payable: Long get() = total - advanceApplied - creditApplied
    }

    private class InvoiceLine(
        val lineNo: Int,
        val kind: String,
        val productId: UUID?,
        val accountId: UUID?,
        val description: String?,
        val quantity: Long,
        val base: Long,
        val vat: Long,
        var usedQuantity: Long,
        var usedBase: Long,
        var usedVat: Long,
    )

    private class NoteLine(
        val lineNo: Int,
        val command: CreditNoteLineCommand,
        val invoiceLine: InvoiceLine,
        var base: Long = 0,
        var vat: Long = 0,
    )

    private class Row(
        val id: UUID,
        val number: String,
        val status: CreditNoteStatus,
        val supplierId: UUID,
        val invoiceId: UUID,
        val branchId: UUID,
        val dteSeries: String,
        val dteNumber: String,
        val dteAuthorization: UUID?,
        val noteDate: LocalDate,
        val stockDate: LocalDate,
        val vatCredit: Boolean,
        val total: Long,
        val baseTotal: Long,
        val vatTotal: Long,
        val applied: Long,
        val debit: Long,
        val reason: String?,
        val entryId: UUID,
        val voidReason: String?,
        val voidedAt: Instant?,
        val voidedBy: UUID?,
        val version: Long,
        val createdAt: Instant,
        val createdBy: UUID,
        val updatedAt: Instant,
        val updatedBy: UUID?,
    )

    /** UC-PAY-050 steps 3 to 11, in the transaction of the idempotent request. The step and flow numbers are the use case's. */
    @Transactional
    @Suppress("LongMethod", "CyclomaticComplexMethod")
    fun record(
        command: CreditNoteCommand,
        session: CurrentSession,
    ): SupplierCreditNoteResponse {
        val tenant = TenantContext.require()
        // Step 3: the cited invoice FOR NO KEY UPDATE (E3), then its supplier (E4), as every writer of its payable takes them.
        val invoice = invoiceHead(command.invoiceId, lock = true) ?: throw field(INVOICE_ID)
        val supplier = checkNotNull(suppliers.lock(invoice.supplierId)) { "a foreign key" }
        if (invoice.status != INVOICE_POSTED) throw cited("STATUS")
        // Slice 16b's import documents of a supplier from abroad are in dollars at a fixed rate: no note on them (BR-PAY-049).
        if (supplier.origin != "LOCAL") throw cited("SUPPLIER")
        val today = BusinessDate.today(clock)
        if (command.noteDate.isBefore(invoice.invoiceDate) || command.noteDate.isAfter(today)) {
            throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors =
                    listOf(
                        FieldError(
                            NOTE_DATE,
                            FieldErrorCode.OUT_OF_RANGE,
                            mapOf("min" to invoice.invoiceDate.toString(), "max" to today.toString()),
                        ),
                    ),
            )
        }
        // E9 (BR-PAY-002 for the note's own DTE): no live note of the supplier has the series and number.
        jdbc
            .sql(
                "SELECT number FROM supplier_credit_note WHERE tenant_id = :tenant AND supplier_id = :supplier AND status <> 'ANULADA' " +
                    "AND dte_series_key = upper(:series) AND dte_number_key = upper(:number)",
            ).param("tenant", tenant)
            .param("supplier", supplier.id)
            .param("series", command.dteSeries)
            .param("number", command.dteNumber)
            .query(String::class.java)
            .optional()
            .ifPresent { throw ApiException(PayErrorCode.PAY_DUPLICATE_INVOICE, mapOf("invoice" to it)) }

        // Step 4: the lines against the invoice's, with what the live notes hold of each (E5, E6).
        val invoiceLines = invoiceLines(invoice.id)
        val byNo = invoiceLines.associateBy { it.lineNo }
        val noteLines =
            command.lines.mapIndexed { index, line ->
                val target = byNo[line.invoiceLineNo]
                val wanted = if (line.kind == CreditNoteLineKind.DEVOLUCION) "INVENTARIO" else "GASTO"
                if (target == null || target.kind != wanted) {
                    throw field("$LINES[$index].$INVOICE_LINE_NO", FieldErrorCode.NOT_ALLOWED_VALUE)
                }
                NoteLine(index + 1, line, target)
            }
        noteLines.forEach { line ->
            val target = line.invoiceLine
            if (line.command.kind == CreditNoteLineKind.DEVOLUCION) {
                val quantity = checkNotNull(line.command.quantity)
                val available = target.quantity - target.usedQuantity
                if (quantity > available) {
                    throw ApiException(PayErrorCode.PAY_RETURN_ABOVE_LINE, mapOf("line" to line.lineNo, "available" to available))
                }
                target.usedQuantity += quantity
            } else {
                val amount = checkNotNull(line.command.amount)
                val base = if (invoice.vatCredit) baseOf(amount, invoice.vatRateBp) else amount
                val vat = amount - base
                val available = (target.base - target.usedBase) + (target.vat - target.usedVat)
                if (base < 1 || base > target.base - target.usedBase || vat > target.vat - target.usedVat) {
                    throw ApiException(PayErrorCode.PAY_RETURN_ABOVE_LINE, mapOf("line" to line.lineNo, "available" to available))
                }
                line.base = base
                line.vat = vat
                target.usedBase += base
                target.usedVat += vat
            }
        }

        // Step 5: the number, then the stock (products in id order inside), valued at each purchase's cost (BR-INV-001 as refined).
        val now = clock.instant()
        val id = UuidV7.generate(now)
        val number = numbers.next(SERIES, command.noteDate.year)
        val returns = noteLines.filter { it.command.kind == CreditNoteLineKind.DEVOLUCION }
        if (returns.isNotEmpty()) {
            val ordinals =
                invoiceLines
                    .filter { it.kind == "INVENTARIO" }
                    .groupBy { it.productId }
                    .mapValues { (_, group) -> group.mapIndexed { ordinal, line -> line.lineNo to ordinal }.toMap() }
            val values =
                stock.purchaseReturn(
                    StockDocument(StockDocumentType.SUPPLIER_CREDIT_NOTE, id, number),
                    StockDocument(StockDocumentType.SUPPLIER_INVOICE, invoice.id, invoice.number),
                    invoice.branchId,
                    today,
                    returns.map {
                        val product = checkNotNull(it.invoiceLine.productId)
                        StockReturnLine(
                            product,
                            ordinals.getValue(product).getValue(it.invoiceLine.lineNo),
                            checkNotNull(it.command.quantity),
                        )
                    },
                    session.userId,
                )
            returns.forEachIndexed { index, line ->
                val target = line.invoiceLine
                val quantity = checkNotNull(line.command.quantity)
                val base = values[index]
                // The IVA in proportion, the rest on the line's last return (BR-PAY-049), within what the live notes left.
                val left = target.vat - target.usedVat
                val vat =
                    if (!invoice.vatCredit) {
                        0L
                    } else if (target.usedQuantity == target.quantity && target.usedQuantity - quantity >= 0 && isLast(returns, line)) {
                        left
                    } else {
                        minOf(left, share(target.vat, quantity, target.quantity))
                    }
                if (base < 1 || base > target.base - target.usedBase) {
                    throw field("$LINES[${line.lineNo - 1}].$QUANTITY", FieldErrorCode.OUT_OF_RANGE, mapOf("min" to 1))
                }
                line.base = base
                line.vat = vat
                target.usedBase += base
                target.usedVat += vat
            }
        }

        // Step 6: the totals, what the invoice's payable takes (BR-PAY-049: at most what is open and held by no payment) and the rest.
        val baseTotal = noteLines.sumOf { it.base }
        val vatTotal = noteLines.sumOf { it.vat }
        val total = baseTotal + vatTotal
        val paid = invoicePaid(jdbc, listOf(invoice.id))[invoice.id]
        val open = maxOf(0L, invoice.payable - (paid?.posted ?: 0) - (paid?.pending ?: 0))
        val applied = minOf(total, open)
        val debit = total - applied

        // Step 7: the accounts: the payables the invoice's entry credits first, the role's debit balances, the IVA it debited.
        val entryLines = postings.lines(invoice.entryId).associateBy { it.lineNo }
        val payablesAccount =
            if (applied > 0) {
                postings
                    .lines(invoice.entryId)
                    .filter { it.credit > 0 }
                    .minBy { it.lineNo }
                    .accountId
            } else {
                null
            }
        val debitAccount = if (debit > 0) roleAccount(ROLE_DEBIT_BALANCES) else null
        val vatLine = entryLines[invoice.lineCount + (if (invoice.idp > 0) 2 else 1)]
        val vatAccount = if (vatTotal > 0) checkNotNull(vatLine) { "an invoice with IVA credit has its IVA line" }.accountId else null

        // Step 8: the entry (BR-PAY-049): debit the payables for what is applied and the debit balances for the rest; credit each
        // line on its invoice's own entry line, then the IVA. Dated the note's date.
        fun dims(
            account: UUID,
            debit: Long,
            credit: Long,
            description: String,
            from: PostedLine?,
        ) = PostingLine(
            accountId = account,
            debit = debit,
            credit = credit,
            description = description,
            branchId = from?.branchId ?: invoice.branchId,
            costCenterId = from?.costCenterId,
            businessLineId = from?.businessLineId,
            projectId = from?.projectId,
        )
        val headerDims =
            PostedLine(0, invoice.id, 0, 0, invoice.branchId, invoice.costCenterId, invoice.businessLineId, invoice.projectId)
        val lines =
            listOfNotNull(
                payablesAccount?.let { dims(it, applied, 0, "Nota de crédito $number · ${invoice.number}", headerDims) },
                debitAccount?.let {
                    PostingLine(it, debit, 0, "Saldo a favor con proveedor $number", branchId = invoice.branchId)
                },
            ) +
                noteLines.map {
                    val source = entryLines.getValue(it.invoiceLine.lineNo)
                    dims(
                        source.accountId,
                        0,
                        it.base,
                        (it.command.description ?: it.invoiceLine.description ?: "Nota de crédito $number").take(MAX_CONCEPT),
                        source,
                    )
                } + listOfNotNull(vatAccount?.let { dims(it, 0, vatTotal, "IVA nota de crédito $number", headerDims) })
        val entry =
            postings.post(
                PostingCommand(
                    document = DocumentRef(DocumentType.SUPPLIER_CREDIT_NOTE, id),
                    purpose = PostingPurpose.MAIN,
                    type = ENTRY_TYPE,
                    date = command.noteDate,
                    concept = "Nota de crédito ${command.dteSeries}-${command.dteNumber} ${supplier.legalName}".take(MAX_CONCEPT),
                    reference = number,
                    lines = lines,
                    actor = session.userId,
                ),
            )

        // Step 9: the note, its lines, the invoice's credit.
        jdbc
            .sql(
                "INSERT INTO supplier_credit_note (id, tenant_id, number, supplier_id, cited_invoice_id, branch_id, dte_series, " +
                    "dte_number, dte_authorization, note_date, stock_date, vat_credit, vat_rate_bp, total, base_total, vat_total, " +
                    "line_count, applied_to_invoice, debit_amount, payables_account_id, debit_account_id, vat_account_id, reason, " +
                    "entry_id, created_at, created_by, updated_at, updated_by) VALUES (:id, :tenant, :number, :supplier, :invoice, " +
                    ":branch, :series, :dteNumber, :authorization, :date, :stock, :vatCredit, :rate, :total, :base, :vat, :lineCount, " +
                    ":applied, :debit, :payables, :debitAccount, :vatAccount, :reason, :entry, :now, :user, :now, :user)",
            ).param("id", id)
            .param("tenant", tenant)
            .param("number", number)
            .param("supplier", supplier.id)
            .param("invoice", invoice.id)
            .param("branch", invoice.branchId)
            .param("series", command.dteSeries)
            .param("dteNumber", command.dteNumber)
            .param("authorization", command.dteAuthorization)
            .param("date", command.noteDate)
            .param("stock", today)
            .param("vatCredit", invoice.vatCredit)
            .param("rate", invoice.vatRateBp)
            .param("total", total)
            .param("base", baseTotal)
            .param("vat", vatTotal)
            .param("lineCount", noteLines.size)
            .param("applied", applied)
            .param("debit", debit)
            .param("payables", payablesAccount)
            .param("debitAccount", debitAccount)
            .param("vatAccount", vatAccount)
            .param("reason", command.reason)
            .param("entry", entry.id)
            .param("now", now.toSqlTimestamp())
            .param("user", session.userId)
            .update()
        noteLines.forEach {
            val returned = it.command.kind == CreditNoteLineKind.DEVOLUCION
            jdbc
                .sql(
                    "INSERT INTO supplier_credit_note_line (tenant_id, note_id, line_no, kind, invoice_line_no, product_id, account_id, " +
                        "description, quantity, base, vat) VALUES (:tenant, :note, :line, :kind, :invoiceLine, :product, :account, " +
                        ":description, :quantity, :base, :vat)",
                ).param("tenant", tenant)
                .param("note", id)
                .param("line", it.lineNo)
                .param("kind", it.command.kind.name)
                .param("invoiceLine", it.invoiceLine.lineNo)
                .param("product", if (returned) it.invoiceLine.productId else null)
                .param("account", if (returned) null else it.invoiceLine.accountId)
                .param(
                    "description",
                    if (returned) {
                        null
                    } else {
                        (it.command.description ?: it.invoiceLine.description ?: "Rebaja de importe").take(
                            MAX_DESCRIPTION,
                        )
                    },
                ).param("quantity", if (returned) it.command.quantity else null)
                .param("base", it.base)
                .param("vat", it.vat)
                .update()
        }
        if (applied > 0) {
            val updated =
                jdbc
                    .sql(
                        "UPDATE supplier_invoice SET credit_applied = credit_applied + :applied, updated_at = :now, updated_by = :user, " +
                            "version = version + 1 WHERE tenant_id = :tenant AND id = :invoice AND status = 'CONTABILIZADA'",
                    ).param("applied", applied)
                    .param("now", now.toSqlTimestamp())
                    .param("user", session.userId)
                    .param("tenant", tenant)
                    .param("invoice", invoice.id)
                    .update()
            check(updated == 1) { "the invoice was locked, so the update must find it" }
        }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "supplier_credit_note.record",
                entityType = ENTITY,
                entityId = id,
                after =
                    linkedMapOf(
                        "number" to number,
                        "invoice" to invoice.number,
                        "supplier" to supplier.code,
                        "noteDate" to command.noteDate.toString(),
                        "total" to total,
                        "appliedToInvoice" to applied,
                        "debitBalance" to debit,
                        "returnedLines" to returns.size,
                        "entry" to entry.number,
                    ),
                severity = AuditSeverity.CRITICAL,
            ),
        )
        return get(id)
    }

    /** UC-PAY-053 steps 3 to 6. The step and flow numbers are the use case's. */
    @Transactional
    fun void(
        id: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): SupplierCreditNoteResponse {
        // Step 3: the note FOR NO KEY UPDATE (E2), not voided by its recorder (E4), posted (E3), at the version read (E5).
        val row = find(id, lock = true) ?: throw notFound()
        refuseVoidByAuthor(DocumentType.SUPPLIER_CREDIT_NOTE, row.createdBy, session.userId)
        if (row.status != CreditNoteStatus.CONTABILIZADA) {
            throw ApiException(PayErrorCode.PAY_CREDIT_NOTE_STATUS_INVALID, mapOf("status" to row.status.name))
        }
        if (row.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to row.version))
        // Step 4: the invoice, then the supplier; the reversal (E6: the ledger's and the reconciliation's refusals); the stock's undo
        // (E7: INV_MOVEMENT_BEFORE_LAST), dated today.
        val invoice = checkNotNull(invoiceHead(row.invoiceId, lock = true)) { "a foreign key" }
        checkNotNull(suppliers.lock(row.supplierId)) { "a foreign key" }
        // Slice 14d-2 (BR-PAY-052, E5): no void while a payment pending approval or posted offsets its debit balance; a payment
        // names its notes before its invoices, so the lock held on the note shows every such payment.
        offsetBy(id)?.let { throw ApiException(PayErrorCode.PAY_NOTE_HELD, mapOf("note" to row.number, "payment" to it)) }
        val document = DocumentRef(DocumentType.SUPPLIER_CREDIT_NOTE, id)
        val voided = postings.voidFor(document, reason, session.userId)
        check(voided.size == 1 && voided.single().id == row.entryId) { "a posted note has exactly its one live entry" }
        val today = BusinessDate.today(clock)
        stock.purchaseReturnVoid(StockDocument(StockDocumentType.SUPPLIER_CREDIT_NOTE, id, row.number), today, session.userId)
        val tenant = TenantContext.require()
        val now = clock.instant().toSqlTimestamp()
        val updated =
            jdbc
                .sql(
                    "UPDATE supplier_credit_note SET status = 'ANULADA', void_reason = :reason, voided_at = :now, voided_by = :user, " +
                        "updated_at = :now, updated_by = :user, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version AND status = 'CONTABILIZADA'",
                ).param("reason", reason)
                .param("now", now)
                .param("user", session.userId)
                .param("tenant", tenant)
                .param("id", id)
                .param("version", row.version)
                .update()
        check(updated == 1) { "the note was locked, so the conditional update must find it" }
        if (row.applied > 0) {
            val restored =
                jdbc
                    .sql(
                        "UPDATE supplier_invoice SET credit_applied = credit_applied - :applied, updated_at = :now, updated_by = :user, " +
                            "version = version + 1 WHERE tenant_id = :tenant AND id = :invoice AND status = 'CONTABILIZADA'",
                    ).param("applied", row.applied)
                    .param("now", now)
                    .param("user", session.userId)
                    .param("tenant", tenant)
                    .param("invoice", invoice.id)
                    .update()
            check(restored == 1) { "the invoice was locked, so the update must find it" }
        }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "supplier_credit_note.void",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("status" to CreditNoteStatus.CONTABILIZADA.name, "entry" to voided.single().number),
                after =
                    linkedMapOf(
                        "number" to row.number,
                        "status" to CreditNoteStatus.ANULADA.name,
                        "invoice" to invoice.number,
                        "total" to row.total,
                        "appliedToInvoice" to row.applied,
                        "reason" to reason,
                        "reversal" to voided.single().reversalNumber,
                    ),
                severity = AuditSeverity.CRITICAL,
            ),
        )
        return get(id)
    }

    /** UC-PAY-052. */
    @Transactional(readOnly = true)
    fun get(id: UUID): SupplierCreditNoteResponse = responses(listOf(find(id, lock = false) ?: throw notFound())).single()

    /** UC-PAY-051. */
    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        filter: CreditNoteFilter,
    ): ListResponse<SupplierCreditNoteResponse> {
        val conditions = mutableListOf("n.tenant_id = :tenant")
        val params = mutableMapOf<String, Any?>("tenant" to TenantContext.require())
        filter.supplierId?.let {
            conditions += "n.supplier_id = :supplier"
            params["supplier"] = it
        }
        filter.invoiceId?.let {
            conditions += "n.cited_invoice_id = :invoice"
            params["invoice"] = it
        }
        filter.statuses.distinct().takeIf { it.isNotEmpty() }?.let {
            conditions += "n.status = ANY(:statuses)"
            params["statuses"] = SqlArrayValue("text", *it.map { s -> s.name }.toTypedArray())
        }
        filter.from?.let {
            conditions += "n.note_date >= :from"
            params["from"] = it
        }
        filter.to?.let {
            conditions += "n.note_date <= :to"
            params["to"] = it
        }
        filter.q?.let {
            conditions += "(n.number ILIKE :q ESCAPE '\\' OR n.dte_number ILIKE :q ESCAPE '\\' OR i.number ILIKE :q ESCAPE '\\')"
            params["q"] = "%" + it.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"
        }
        val direction = if (request.sort.first().descending) " DESC" else " ASC"
        val order =
            request.sort.joinToString(", ") { key: SortKey ->
                val d = if (key.descending) " DESC" else " ASC"
                when (key.field) {
                    "noteDate" -> "n.note_date$d, n.number$d"
                    "number" -> "n.number$d"
                    "total" -> "n.total$d"
                    else -> error("not a sortable field: ${key.field}") // ListSpec's whitelist comes first
                }
            } + ", n.id$direction"
        val rows =
            jdbc
                .sql(
                    "SELECT $COLUMNS FROM supplier_credit_note n JOIN supplier_invoice i ON i.tenant_id = n.tenant_id " +
                        "AND i.id = n.cited_invoice_id WHERE ${conditions.joinToString(
                            " AND ",
                        )} ORDER BY $order LIMIT :limit OFFSET :offset",
                ).params(params + mapOf("limit" to request.size + 1, "offset" to request.offset))
                .query { rs, _ -> row(rs) }
                .list()
        return ListResponse(responses(rows.take(request.size)), PageInfo(size = request.size, hasNext = rows.size > request.size))
    }

    // ---- helpers ------------------------------------------------------------------------------------------------------------------

    /** The number of a live payment whose `COMPENSACION` line offsets the credit note's debit balance, if any (BR-PAY-052). */
    private fun offsetBy(noteId: UUID): String? =
        jdbc
            .sql(
                "SELECT p.number FROM supplier_payment_line l JOIN supplier_payment p ON p.tenant_id = l.tenant_id AND " +
                    "p.id = l.payment_id WHERE l.tenant_id = :tenant AND l.credit_note_id = :note AND " +
                    "p.status IN ('PENDIENTE_APROBACION', 'CONTABILIZADO') ORDER BY p.number LIMIT 1",
            ).param("tenant", TenantContext.require())
            .param("note", noteId)
            .query(String::class.java)
            .optional()
            .orElse(null)

    private fun isLast(
        returns: List<NoteLine>,
        line: NoteLine,
    ): Boolean = returns.last { it.invoiceLine.lineNo == line.invoiceLine.lineNo } === line

    /** The trigger's share rule for the IVA: [value] x [quantity] / [total], half up, in exact integers. */
    private fun share(
        value: Long,
        quantity: Long,
        total: Long,
    ): Long =
        (
            BigInteger.valueOf(value) * BigInteger.valueOf(quantity) * BigInteger.TWO + BigInteger.valueOf(total)
        ).divide(BigInteger.valueOf(total) * BigInteger.TWO).toLong()

    private fun roleAccount(role: String): UUID =
        systemAccounts.accountFor(role) ?: throw ApiException(PayErrorCode.PAY_SYSTEM_ACCOUNT_MISSING, mapOf("role" to role))

    private fun invoiceHead(
        id: UUID,
        lock: Boolean,
    ): InvoiceHead? =
        jdbc
            .sql(
                "SELECT id, number, supplier_id, status, invoice_date, branch_id, cost_center_id, business_line_id, project_id, " +
                    "vat_credit, vat_rate_bp, total, vat_total, idp, " +
                    "line_count, advance_applied, credit_applied, entry_id FROM supplier_invoice WHERE tenant_id = :tenant AND id = :id" +
                    if (lock) " FOR NO KEY UPDATE" else "",
            ).param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ ->
                InvoiceHead(
                    id = rs.getObject("id", UUID::class.java),
                    number = rs.getString("number"),
                    supplierId = rs.getObject("supplier_id", UUID::class.java),
                    status = rs.getString("status"),
                    invoiceDate = rs.getObject("invoice_date", LocalDate::class.java),
                    branchId = rs.getObject("branch_id", UUID::class.java),
                    costCenterId = rs.getObject("cost_center_id", UUID::class.java),
                    businessLineId = rs.getObject("business_line_id", UUID::class.java),
                    projectId = rs.getObject("project_id", UUID::class.java),
                    vatCredit = rs.getBoolean("vat_credit"),
                    vatRateBp = rs.getInt("vat_rate_bp"),
                    total = rs.getLong("total"),
                    vatTotal = rs.getLong("vat_total"),
                    idp = rs.getLong("idp"),
                    lineCount = rs.getInt("line_count"),
                    advanceApplied = rs.getLong("advance_applied"),
                    creditApplied = rs.getLong("credit_applied"),
                    // A posted invoice has its entry; a waiting one has none and is refused by its status.
                    entryId = rs.getObject("entry_id", UUID::class.java) ?: UUID(0, 0),
                )
            }.optional()
            .orElse(null)

    private fun invoiceLines(invoiceId: UUID): List<InvoiceLine> =
        jdbc
            .sql(
                "SELECT il.line_no, il.kind, il.product_id, il.account_id, il.description, il.quantity, il.base, il.vat, " +
                    "coalesce(u.q, 0) AS used_quantity, coalesce(u.b, 0) AS used_base, coalesce(u.v, 0) AS used_vat " +
                    "FROM supplier_invoice_line il LEFT JOIN LATERAL (SELECT sum(l.quantity) AS q, sum(l.base) AS b, sum(l.vat) AS v " +
                    "FROM supplier_credit_note_line l JOIN supplier_credit_note n ON n.tenant_id = l.tenant_id AND n.id = l.note_id " +
                    "WHERE n.tenant_id = il.tenant_id AND n.cited_invoice_id = il.invoice_id AND n.status = 'CONTABILIZADA' " +
                    "AND l.invoice_line_no = il.line_no) u ON true " +
                    "WHERE il.tenant_id = :tenant AND il.invoice_id = :id ORDER BY il.line_no",
            ).param("tenant", TenantContext.require())
            .param("id", invoiceId)
            .query { rs, _ ->
                InvoiceLine(
                    lineNo = rs.getInt("line_no"),
                    kind = rs.getString("kind"),
                    productId = rs.getObject("product_id", UUID::class.java),
                    accountId = rs.getObject("account_id", UUID::class.java),
                    description = rs.getString("description"),
                    quantity = rs.getLong("quantity"),
                    base = rs.getLong("base"),
                    vat = rs.getLong("vat"),
                    usedQuantity = rs.getLong("used_quantity"),
                    usedBase = rs.getLong("used_base"),
                    usedVat = rs.getLong("used_vat"),
                )
            }.list()

    private fun find(
        id: UUID,
        lock: Boolean,
    ): Row? =
        jdbc
            .sql(
                "SELECT $COLUMNS FROM supplier_credit_note n WHERE n.tenant_id = :tenant AND n.id = :id" +
                    if (lock) " FOR NO KEY UPDATE" else "",
            ).param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> row(rs) }
            .optional()
            .orElse(null)

    private fun row(rs: ResultSet): Row =
        Row(
            id = rs.getObject("id", UUID::class.java),
            number = rs.getString("number"),
            status = CreditNoteStatus.valueOf(rs.getString("status")),
            supplierId = rs.getObject("supplier_id", UUID::class.java),
            invoiceId = rs.getObject("cited_invoice_id", UUID::class.java),
            branchId = rs.getObject("branch_id", UUID::class.java),
            dteSeries = rs.getString("dte_series"),
            dteNumber = rs.getString("dte_number"),
            dteAuthorization = rs.getObject("dte_authorization", UUID::class.java),
            noteDate = rs.getObject("note_date", LocalDate::class.java),
            stockDate = rs.getObject("stock_date", LocalDate::class.java),
            vatCredit = rs.getBoolean("vat_credit"),
            total = rs.getLong("total"),
            baseTotal = rs.getLong("base_total"),
            vatTotal = rs.getLong("vat_total"),
            applied = rs.getLong("applied_to_invoice"),
            debit = rs.getLong("debit_amount"),
            reason = rs.getString("reason"),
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

    /** The answers of [rows], with what they name read in one call per kind of reference. */
    private fun responses(rows: List<Row>): List<SupplierCreditNoteResponse> {
        if (rows.isEmpty()) return emptyList()
        val tenant = TenantContext.require()
        val invoices =
            jdbc
                .sql(
                    "SELECT id, number, total - advance_applied - credit_applied AS payable FROM supplier_invoice " +
                        "WHERE tenant_id = :tenant AND id = ANY(:ids) ORDER BY id",
                ).param("tenant", tenant)
                .param("ids", SqlArrayValue("uuid", *rows.map { it.invoiceId }.distinct().toTypedArray()))
                .query { rs, _ ->
                    CreditNoteInvoiceRef(rs.getObject("id", UUID::class.java), rs.getString("number"), rs.getLong("payable"))
                }.list()
                .associateBy { it.id }
        val lines =
            jdbc
                .sql(
                    "SELECT note_id, line_no, kind, invoice_line_no, product_id, account_id, description, quantity, base, vat, amount " +
                        "FROM supplier_credit_note_line WHERE tenant_id = :tenant AND note_id = ANY(:ids) ORDER BY note_id, line_no",
                ).param("tenant", tenant)
                .param("ids", SqlArrayValue("uuid", *rows.map { it.id }.toTypedArray()))
                .query { rs, _ ->
                    rs.getObject("note_id", UUID::class.java) to
                        CreditNoteLineResponse(
                            lineNo = rs.getInt("line_no"),
                            kind = CreditNoteLineKind.valueOf(rs.getString("kind")),
                            invoiceLineNo = rs.getObject("invoice_line_no", Integer::class.java)?.toInt(),
                            productId = rs.getObject("product_id", UUID::class.java),
                            accountId = rs.getObject("account_id", UUID::class.java),
                            description = rs.getString("description"),
                            quantity = rs.getObject("quantity", java.lang.Long::class.java)?.toLong(),
                            base = rs.getLong("base"),
                            vat = rs.getLong("vat"),
                            amount = rs.getLong("amount"),
                        )
                }.list()
                .groupBy({ it.first }, { it.second })
        val supplierMap = suppliers.find(rows.map { it.supplierId }.distinct())
        val entries = postings.states(rows.map { it.entryId })
        val people = actors.namesOf((rows.map { it.createdBy } + rows.mapNotNull { it.voidedBy }).toSet())
        return rows.map { row ->
            val supplier = supplierMap.getValue(row.supplierId)
            val entry = entries.getValue(row.entryId)
            SupplierCreditNoteResponse(
                id = row.id,
                number = row.number,
                status = row.status,
                supplier = InvoiceSupplierRef(supplier.id, supplier.code, supplier.legalName, supplier.nit, supplier.status),
                invoice = invoices.getValue(row.invoiceId),
                branchId = row.branchId,
                dteSeries = row.dteSeries,
                dteNumber = row.dteNumber,
                dteAuthorization = row.dteAuthorization,
                noteDate = row.noteDate,
                stockDate = row.stockDate,
                reason = row.reason,
                currency = CURRENCY_GTQ,
                vatCredit = row.vatCredit,
                total = row.total,
                baseTotal = row.baseTotal,
                vatTotal = row.vatTotal,
                appliedToInvoice = row.applied,
                debitAmount = row.debit,
                lines = lines[row.id].orEmpty(),
                entry = InvoiceEntryRef(entry.id, entry.number, entry.status),
                reversal = entry.reversalId?.let { InvoiceReversalRef(it, checkNotNull(entry.reversalNumber)) },
                voidReason = row.voidReason,
                voidedAt = row.voidedAt,
                voidedBy = row.voidedBy?.let { InvoicePerson(it, people[it]) },
                version = row.version,
                createdAt = row.createdAt,
                createdBy = row.createdBy,
                recordedBy = InvoicePerson(row.createdBy, people[row.createdBy]),
                updatedAt = row.updatedAt,
                updatedBy = row.updatedBy,
            )
        }
    }

    private fun notFound() = ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun cited(reason: String) = ApiException(PayErrorCode.PAY_CITED_INVOICE_INVALID, mapOf("reason" to reason))

    private fun field(
        name: String,
        code: FieldErrorCode = FieldErrorCode.REFERENCE_NOT_FOUND,
        params: Map<String, Any?> = emptyMap(),
    ) = ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = listOf(FieldError(name, code, params)))

    companion object {
        const val ENTITY = "supplier_credit_note"
        const val SERIES = "NCC"
        const val INVOICE_ID = "invoiceId"
        const val NOTE_DATE = "noteDate"
        const val LINES = "lines"
        const val INVOICE_LINE_NO = "invoiceLineNo"
        const val QUANTITY = "quantity"
        const val CURRENCY_GTQ = "GTQ"
        private const val ENTRY_TYPE = "CO"
        private const val INVOICE_POSTED = "CONTABILIZADA"
        private const val ROLE_DEBIT_BALANCES = "SUPPLIER_DEBIT_BALANCES"
        private const val MAX_CONCEPT = 200
        private const val MAX_DESCRIPTION = 200

        private const val COLUMNS =
            "n.id, n.number, n.status, n.supplier_id, n.cited_invoice_id, n.branch_id, n.dte_series, n.dte_number, n.dte_authorization, " +
                "n.note_date, n.stock_date, n.vat_credit, n.total, n.base_total, n.vat_total, n.applied_to_invoice, n.debit_amount, " +
                "n.reason, n.entry_id, n.void_reason, n.voided_at, n.voided_by, n.version, n.created_at, n.created_by, n.updated_at, " +
                "n.updated_by"
    }
}

/** UC-PAY-050..053: a supplier's credit notes (BR-PAY-049, slice 14d-1). */
@RestController
@Tag(name = "PAY")
internal class SupplierCreditNoteController(
    private val notes: SupplierCreditNoteService,
    private val idempotency: Idempotency,
) {
    // UC-PAY-051: offset paging, default `-noteDate` (then number and id, descending).
    private val listSpec =
        ListSpec(
            sortable = setOf("noteDate", "number", "total"),
            defaultSort = listOf(SortKey("noteDate", descending = true)),
            filters = setOf(SUPPLIER_ID, INVOICE_ID, STATUS, FROM, TO, Q),
        )

    @RequiresPermission(PurPermissions.SUPPLIER_INVOICE_READ)
    @GetMapping(PATH)
    @Operation(operationId = "listSupplierCreditNotes", summary = "UC-PAY-051: List the suppliers' credit notes")
    @Parameter(name = SUPPLIER_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(name = INVOICE_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(name = STATUS, `in` = ParameterIn.QUERY, array = ArraySchema(schema = Schema(implementation = CreditNoteStatus::class)))
    @Parameter(
        name = FROM,
        `in` = ParameterIn.QUERY,
        description = "Note date, inclusive",
        schema = Schema(type = "string", format = "date"),
    )
    @Parameter(name = TO, `in` = ParameterIn.QUERY, description = "Note date, inclusive", schema = Schema(type = "string", format = "date"))
    @Parameter(
        name = Q,
        `in` = ParameterIn.QUERY,
        description = "Part of the NCC number, the note's DTE number or the invoice's number, any case",
        schema = Schema(type = "string", maxLength = MAX_Q),
    )
    @Parameter(name = "page", `in` = ParameterIn.QUERY, schema = Schema(type = "integer", minimum = "1", defaultValue = "1"))
    @Parameter(
        name = "size",
        `in` = ParameterIn.QUERY,
        schema = Schema(type = "integer", minimum = "1", maximum = "200", defaultValue = "50"),
    )
    @Parameter(
        name = "sort",
        `in` = ParameterIn.QUERY,
        description = "`noteDate`, `number`, `total`, with `-` for descending",
        schema = Schema(type = "string"),
    )
    fun list(request: HttpServletRequest): ListResponse<SupplierCreditNoteResponse> {
        val list = listSpec.parse(request.parameterMap)
        val supplier = single(list, SUPPLIER_ID)?.let { JsonBody.parseUuid(it) ?: throw invalid(SUPPLIER_ID) }
        val invoice = single(list, INVOICE_ID)?.let { JsonBody.parseUuid(it) ?: throw invalid(INVOICE_ID) }
        val statuses =
            list.filter(STATUS).map { value ->
                CreditNoteStatus.entries.firstOrNull { it.name == value } ?: throw invalid(STATUS)
            }
        val from = date(list, FROM)
        val to = date(list, TO)
        if (from != null && to != null && from.isAfter(to)) throw invalid(FROM)
        val q =
            single(list, Q)?.let {
                if (it.length > MAX_Q || JsonBody.hasControlCharacter(it)) throw invalid(Q)
                it.trim().ifEmpty { null }
            }
        return notes.list(list, CreditNoteFilter(supplier, invoice, statuses, from, to, q))
    }

    @RequiresPermission(PurPermissions.SUPPLIER_INVOICE_READ)
    @GetMapping("$PATH/{id}")
    @Operation(operationId = "getSupplierCreditNote", summary = "UC-PAY-052: See a supplier's credit note with its lines and entry")
    fun get(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
    ): ResponseEntity<SupplierCreditNoteResponse> = answer(notes.get(uuid(id)))

    @RequiresPermission(PurPermissions.SUPPLIER_INVOICE_POST)
    @PostMapping(PATH)
    @Operation(
        operationId = "createSupplierCreditNote",
        summary = "UC-PAY-050: Record a supplier's credit note on a posted invoice, with its returns of stock",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The posted credit note",
                headers = [
                    Header(name = HttpHeaders.LOCATION, schema = Schema(type = "string")),
                    Header(name = HttpHeaders.ETAG, schema = Schema(type = "string")),
                ],
                content = [Content(schema = Schema(implementation = SupplierCreditNoteResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = SupplierCreditNoteRequest::class))])
    fun create(
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val command = parse(body)
        val answer =
            idempotency.run(key, "POST", PATH, body, session.userId) {
                val created = notes.record(command, session)
                Created(
                    201,
                    mapOf(HttpHeaders.LOCATION to "$PATH/${created.id}", HttpHeaders.ETAG to IfMatch.etag(created.version)),
                    created,
                )
            }
        return answer.toResponseEntity()
    }

    @RequiresPermission(PurPermissions.SUPPLIER_INVOICE_VOID)
    @PostMapping("$PATH/{id}/void")
    @Operation(operationId = "voidSupplierCreditNote", summary = "UC-PAY-053: Void a supplier's credit note, not one the caller recorded")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = SupplierCreditNoteVoidRequest::class))])
    fun void(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The version the client read, quoted: `\"1\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<SupplierCreditNoteResponse> {
        val noteId = uuid(id)
        val fields = JsonBody.of(body, REASON)
        val reason = fields.string(REASON, required = true, maxLength = MAX_TEXT, trim = true, singleLine = true)
        fields.validate()
        val version = IfMatch.parse(ifMatch)
        return answer(notes.void(noteId, version, checkNotNull(reason), session))
    }

    /** UC-PAY-050 E2: every fault of the body in one answer. */
    private fun parse(body: JsonNode?): CreditNoteCommand {
        val fields = JsonBody.of(body, INVOICE_ID, DTE_SERIES, DTE_NUMBER, DTE_AUTHORIZATION, NOTE_DATE, REASON, LINES)
        val invoice = fields.uuid(INVOICE_ID)
        val series = fields.string(DTE_SERIES, required = true, maxLength = MAX_DTE, trim = true, singleLine = true, pattern = DTE)
        val number = fields.string(DTE_NUMBER, required = true, maxLength = MAX_DTE, trim = true, singleLine = true, pattern = DTE)
        val authorization = fields.optionalUuid(DTE_AUTHORIZATION)
        val date = fields.date(NOTE_DATE)
        val reason = fields.string(REASON, required = false, maxLength = MAX_TEXT, trim = true, singleLine = true)
        val raw = body?.get(LINES)
        val extra = mutableListOf<FieldError>()
        val parsed =
            fields.objects(LINES, MAX_LINES, KIND, INVOICE_LINE_NO, QUANTITY, AMOUNT, DESCRIPTION)?.mapIndexed { index, line ->
                val sent = raw?.get(index)
                val kind =
                    line.string(KIND, required = true, maxLength = MAX_KIND)?.let { value ->
                        CreditNoteLineKind.entries.firstOrNull { it.name == value }
                            ?: null.also {
                                extra +=
                                    FieldError(
                                        "$LINES[$index].$KIND",
                                        FieldErrorCode.NOT_ALLOWED_VALUE,
                                        mapOf("allowed" to CreditNoteLineKind.entries.map { k -> k.name }),
                                    )
                            }
                    }
                val lineNo = line.integer(INVOICE_LINE_NO, 1, MAX_LINES.toLong())?.toInt()

                fun refused(name: String) {
                    val value = sent?.get(name)
                    if (value != null && !value.isNull) extra += FieldError("$LINES[$index].$name", FieldErrorCode.NOT_ALLOWED_VALUE)
                }
                val quantity =
                    if (kind == CreditNoteLineKind.DEVOLUCION) line.integer(QUANTITY, 1, MAX_QUANTITY) else null.also { refused(QUANTITY) }
                val amount =
                    if (kind == CreditNoteLineKind.IMPORTE) line.integer(AMOUNT, 1, MAX_AMOUNT) else null.also { refused(AMOUNT) }
                val description =
                    if (kind == CreditNoteLineKind.IMPORTE) {
                        line.string(DESCRIPTION, required = false, maxLength = MAX_DESCRIPTION, trim = true, singleLine = true)
                    } else {
                        null.also { refused(DESCRIPTION) }
                    }
                if (kind != null && lineNo != null) CreditNoteLineCommand(kind, lineNo, quantity, amount, description) else null
            }
        fields.validate()
        if (extra.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = extra)
        return CreditNoteCommand(
            invoiceId = checkNotNull(invoice),
            dteSeries = checkNotNull(series),
            dteNumber = checkNotNull(number),
            dteAuthorization = authorization,
            noteDate = checkNotNull(date),
            reason = reason,
            lines = checkNotNull(parsed).map { checkNotNull(it) }.also { if (it.isEmpty()) throw emptyLines() },
        )
    }

    private fun emptyLines() =
        ApiException(
            GenericErrorCode.VALIDATION_FAILED,
            fieldErrors = listOf(FieldError(LINES, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to 1, "max" to MAX_LINES))),
        )

    private fun single(
        list: ListRequest,
        name: String,
    ): String? =
        list.filter(name).let {
            if (it.size > 1) throw invalid(name)
            it.firstOrNull()
        }

    private fun date(
        list: ListRequest,
        name: String,
    ): LocalDate? =
        single(list, name)?.let {
            if (!DATE_FORMAT.matches(it)) throw invalid(name)
            runCatching { LocalDate.parse(it) }.getOrNull() ?: throw invalid(name)
        }

    private fun answer(note: SupplierCreditNoteResponse): ResponseEntity<SupplierCreditNoteResponse> =
        ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(note.version)).body(note)

    private fun uuid(text: String): UUID = JsonBody.parseUuid(text) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    private companion object {
        const val PATH = "/api/v1/supplier-credit-notes"
        const val SUPPLIER_ID = "supplierId"
        const val INVOICE_ID = "invoiceId"
        const val STATUS = "status"
        const val FROM = "from"
        const val TO = "to"
        const val Q = "q"
        const val DTE_SERIES = "dteSeries"
        const val DTE_NUMBER = "dteNumber"
        const val DTE_AUTHORIZATION = "dteAuthorization"
        const val NOTE_DATE = "noteDate"
        const val REASON = "reason"
        const val LINES = "lines"
        const val KIND = "kind"
        const val INVOICE_LINE_NO = "invoiceLineNo"
        const val QUANTITY = "quantity"
        const val AMOUNT = "amount"
        const val DESCRIPTION = "description"
        const val MAX_Q = 50
        const val MAX_TEXT = 500
        const val MAX_DTE = 20
        const val MAX_KIND = 20
        const val MAX_LINES = 50
        const val MAX_DESCRIPTION = 200
        const val MAX_QUANTITY = 1_000_000_000L
        const val MAX_AMOUNT = 1_000_000_000_000L
        val DTE = Regex("^[A-Za-z0-9-]+$")
        val DATE_FORMAT = Regex("^\\d{4}-\\d{2}-\\d{2}$")
    }
}
