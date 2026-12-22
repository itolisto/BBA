package com.bbacore.purchasing.pay

import com.bbacore.approval.api.Approvals
import com.bbacore.approval.api.Barred
import com.bbacore.approval.api.RoundRole
import com.bbacore.approval.api.StepKind
import com.bbacore.approval.api.Subject
import com.bbacore.approval.api.SubjectType
import com.bbacore.approval.api.barredFor
import com.bbacore.approval.api.segregationOfDuties
import com.bbacore.audit.api.ActorDirectory
import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditSeverity
import com.bbacore.audit.api.AuditWriter
import com.bbacore.inventory.api.ItemAccounts
import com.bbacore.inventory.api.Products
import com.bbacore.inventory.api.StockDocument
import com.bbacore.inventory.api.StockDocumentType
import com.bbacore.inventory.api.StockEntries
import com.bbacore.inventory.api.StockEntryLine
import com.bbacore.inventory.api.StockLateCostLine
import com.bbacore.inventory.api.productNotForPurchase
import com.bbacore.kernel.UuidV7
import com.bbacore.ledger.api.Accounts
import com.bbacore.ledger.api.DocumentRef
import com.bbacore.ledger.api.DocumentType
import com.bbacore.ledger.api.ExchangeRates
import com.bbacore.ledger.api.PostingCommand
import com.bbacore.ledger.api.PostingLine
import com.bbacore.ledger.api.PostingPurpose
import com.bbacore.ledger.api.Postings
import com.bbacore.ledger.api.SystemAccounts
import com.bbacore.ledger.api.refuseVoidByAuthor
import com.bbacore.numbering.api.NumberSequences
import com.bbacore.org.api.DimensionKind
import com.bbacore.org.api.DimensionRef
import com.bbacore.org.api.Dimensions
import com.bbacore.partners.api.SupplierAccount
import com.bbacore.partners.api.SupplierAccounts
import com.bbacore.partners.api.SupplierTerms
import com.bbacore.partners.api.Suppliers
import com.bbacore.platform.api.error.AccessErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.files.FileStorage
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.ListResponse
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.persistence.Constraints
import com.bbacore.platform.api.persistence.instantOrNull
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.time.BusinessDate
import com.bbacore.purchasing.api.AssetInvoice
import com.bbacore.purchasing.api.AssetInvoiceLine
import com.bbacore.purchasing.api.BulkInvoiceRefused
import com.bbacore.purchasing.api.ExpenseInvoiceCommand
import com.bbacore.purchasing.api.FixedAssetIntake
import com.bbacore.purchasing.api.InvoiceDteType
import com.bbacore.purchasing.imp.ImportControlPanel
import com.bbacore.purchasing.pur.BudgetCellView
import com.bbacore.purchasing.pur.CellLine
import com.bbacore.purchasing.pur.LineAccountChecks
import com.bbacore.purchasing.pur.LineBilling
import com.bbacore.purchasing.pur.LineCells
import com.bbacore.purchasing.pur.LineKind
import com.bbacore.purchasing.pur.OrderStatus
import com.bbacore.purchasing.pur.PurErrorCode
import com.bbacore.purchasing.pur.PurPermissions
import com.bbacore.purchasing.pur.orderBilling
import com.bbacore.purchasing.pur.pendingRevisionOf
import com.bbacore.tax.api.TaxRates
import com.bbacore.tax.api.WithholdingParameters
import org.springframework.beans.factory.ObjectProvider
import org.springframework.dao.DuplicateKeyException
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.security.MessageDigest
import java.sql.ResultSet
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.util.HexFormat
import java.util.Locale
import java.util.UUID

/**
 * UC-PAY-001..004: supplier invoices. Plain SQL with a lock and a conditional update for every write, as the other guarded
 * documents (backend/CLAUDE.md, "Persistence"); the database keeps the same rules (migration `pay_supplier_invoice`). Recording
 * one posts its entry through `ledger.api.Postings`, brings its stock in through `inventory.api.StockEntries` and bills its order,
 * in one transaction (ADR-0016); voiding one undoes the three.
 *
 * Lock order (UseCase-PAY.md, "Lock order"). Record: the order `FOR NO KEY UPDATE`, the supplier `FOR NO KEY UPDATE`
 * (`Suppliers.lock`), the branch and the other dimension values `FOR SHARE`, the `CMP` counter, the posting, the products and their
 * movements. Void: the invoice `FOR NO KEY UPDATE`, the order, the supplier, the void of the entry, the stock exits. So two
 * invoices, a void and a stop of one supplier wait for each other and never deadlock.
 */
@Service
internal class SupplierInvoiceService(
    private val jdbc: JdbcClient,
    private val suppliers: Suppliers,
    private val supplierAccounts: SupplierAccounts,
    private val products: Products,
    private val itemAccounts: ItemAccounts,
    private val accounts: Accounts,
    private val systemAccounts: SystemAccounts,
    /** BR-PAY-009 and BR-AST-007's tests of a line's account, shared with the purchase order (BR-PUR-026). */
    private val accountChecks: LineAccountChecks,
    /** BR-PUR-027: a waiting invoice's cells, resolved as its posting will. */
    private val lineCells: LineCells,
    private val dimensions: Dimensions,
    private val numbers: NumberSequences,
    private val postings: Postings,
    private val stock: StockEntries,
    private val taxRates: TaxRates,
    /** Since slice 14a: the ISR the invoice's payments will suggest (BR-TAX-009). */
    private val withholding: WithholdingParameters,
    private val actors: ActorDirectory,
    private val audit: AuditWriter,
    private val clock: Clock,
    /** Since slice 12c: the rounds of a waiting invoice (ADR-0017, amendment 5; `SUPPLIER_INVOICE`). */
    private val approvals: Approvals,
    /** Since slice 19a stage 2: the assets of the `ACTIVO_FIJO` lines (BR-AST-005, BR-AST-007, BR-AST-013), implemented by `assets`. */
    private val assetIntake: ObjectProvider<FixedAssetIntake>,
    /** Since slice 14b stage 2: a NOFEL invoice's support (BR-PAY-041, ADR-0019 as amended). */
    private val files: FileStorage,
    /** Since slice 14c-1 part b: the advance an invoice applies (BR-PAY-032, BR-PAY-046). */
    private val advances: AdvanceService,
    /** Since slice 16b: the day's exchange rate a US dollar invoice converts at (BR-INT-003, BR-PUR-022). */
    private val rates: ExchangeRates,
) {
    private class Row(
        val id: UUID,
        val number: String,
        val status: InvoiceStatus,
        val supplierId: UUID,
        val supplierNit: String,
        val supplierName: String,
        val dteType: InvoiceDteType,
        val dteTypeInferred: Boolean,
        val dteSeries: String,
        val dteNumber: String,
        val dteAuthorization: UUID?,
        val invoiceDate: LocalDate,
        val dueDate: LocalDate,
        val stockDate: LocalDate?,
        val dimensions: Map<DimensionKind, UUID?>,
        val purchaseOrderId: UUID?,
        val vatCredit: Boolean,
        val vatRateBp: Int,
        val currency: String,
        val rate: java.math.BigDecimal?,
        val rateDate: LocalDate?,
        val importFileId: UUID?,
        val lateCost: Boolean,
        val total: Long,
        val baseTotal: Long,
        val vatTotal: Long,
        val idp: Long,
        val lineCount: Int,
        val notes: String?,
        val isrMode: String?,
        val isrBase: Long?,
        val entryId: UUID?,
        val voidReason: String?,
        val voidedAt: Instant?,
        val voidedBy: UUID?,
        val roundId: UUID?,
        val differencesFingerprint: String?,
        val postedAt: Instant?,
        val postedBy: UUID?,
        val discardReason: String?,
        val discardedAt: Instant?,
        val discardedBy: UUID?,
        val supportFileId: UUID?,
        val supportReviewedAt: Instant?,
        val supportReviewedBy: UUID?,
        val advanceId: UUID?,
        val independentOfAdvance: Boolean?,
        val advanceApplied: Long,
        val advanceIsr: Long,
        /** BR-PAY-049 (slice 14d-1): the part of the total live credit notes took off. */
        val creditApplied: Long,
        val version: Long,
        val createdAt: Instant,
        val createdBy: UUID,
        val updatedAt: Instant,
        val updatedBy: UUID?,
    ) {
        /** BR-PAY-032, BR-PAY-049: what the supplier is owed for it, the total less the advance it applies and its credit notes. */
        val payable: Long get() = total - advanceApplied - creditApplied
    }

    /** UC-PAY-003 step 4 (slice 14c-1 part b): the advance an invoice applies, locked, or its statement of independence (N-13 a). */
    private class AdvanceChoice(
        val advance: AdvanceService.Locked?,
        val independent: Boolean?,
    )

    /**
     * BR-PAY-032, BR-PAY-046 at the posting: the part of the total the advance pays ([applied], min(total, its balance)), the ISR
     * withheld at the application ([isr], BR-TAX-009 on the invoice's base at its date) and the accounts they post to.
     */
    private class Application(
        val advance: AdvanceService.Locked,
        val accountId: UUID,
        val applied: Long,
        val isr: Long,
        val isrAccountId: UUID?,
    )

    private class StoredLine(
        val lineNo: Int,
        val kind: LineKind,
        val orderLineNo: Int?,
        val productId: UUID?,
        val description: String?,
        val accountId: UUID?,
        val quantity: Long,
        val unitPrice: Long,
        val amount: Long,
        val base: Long,
        val vat: Long,
        val presentation: String,
        val factor: Int,
        val presentationQuantity: Long,
        val authorizedExcess: Long,
        val rubro: String?,
        val currency: String,
        val rate: java.math.BigDecimal?,
        val amountForeign: Long?,
    )

    private class OrderRow(
        val id: UUID,
        val number: String,
        val status: OrderStatus,
        val supplierId: UUID,
        val version: Long,
    )

    private class OrderLine(
        val lineNo: Int,
        val kind: LineKind,
        val productId: UUID?,
        /** Thousandths of the base unit. */
        val quantity: Long,
        /** Cents per presentation. */
        val unitPrice: Long,
        val factor: Int,
    )

    /** What a record leaves (`purchasing.api.RecordedInvoice`): the invoice, its entry once posted, its IVA, its supplier as locked. */
    class Recorded(
        val id: UUID,
        val number: String,
        /** Null while the invoice waits (BR-PAY-021). */
        val entryId: UUID?,
        val entryNumber: String?,
        val total: Long,
        val vat: Long,
        val supplierId: UUID,
        val supplierNit: String,
        val status: InvoiceStatus,
    )

    /** A line with its split (BR-PAY-008). */
    private class Priced(
        val line: InvoiceLineCommand,
        val amount: Long,
        val base: Long,
        val vat: Long,
    )

    // ---- UC-PAY-001, UC-PAY-002 ---------------------------------------------------------------------------------------------------

    /** UC-PAY-001. */
    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        filter: InvoiceFilter,
        session: CurrentSession,
    ): ListResponse<SupplierInvoiceResponse> {
        val conditions = mutableListOf("tenant_id = :tenant")
        val params = mutableMapOf<String, Any?>("tenant" to TenantContext.require())
        filter.supplierId?.let {
            conditions += "supplier_id = :supplier"
            params["supplier"] = it
        }
        filter.statuses.distinct().takeIf { it.isNotEmpty() && it.size < InvoiceStatus.entries.size }?.let { statuses ->
            conditions += "status IN (:statuses)"
            params["statuses"] = statuses.map { it.name }
            // The chip "Por autorizar": a literal predicate, so a generic plan may read `supplier_invoice_waiting_idx` (W2).
            if (statuses.all { it in WAITING_STATUSES }) conditions += WAITING_CONDITION
        }
        filter.from?.let {
            conditions += "invoice_date >= :from"
            params["from"] = it
        }
        filter.to?.let {
            conditions += "invoice_date <= :to"
            params["to"] = it
        }
        filter.purchaseOrderId?.let {
            conditions += "purchase_order_id = :order"
            params["order"] = it
        }
        filter.q?.let {
            conditions += "(number ILIKE :q ESCAPE '\\' OR dte_number ILIKE :q ESCAPE '\\')"
            params["q"] = "%" + it.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"
        }
        // BR-PAY-013: open is a recorded invoice whose posted payments are below its total (UseCase-PAY.md, "The balance").
        filter.open?.let { conditions += if (it) OPEN_CONDITION else "NOT ($OPEN_CONDITION)" }
        // BR-PAY-041: "Soporte por revisar", `supplier_invoice_support_pending_idx`'s own predicate written literally.
        filter.supportPending?.let { conditions += if (it) SUPPORT_PENDING_CONDITION else "NOT ($SUPPORT_PENDING_CONDITION)" }
        val order =
            request.sort.joinToString(", ") { key ->
                val direction = if (key.descending) " DESC" else " ASC"
                when (key.field) {
                    "invoiceDate" -> "invoice_date$direction, number$direction"
                    "number" -> "number$direction"
                    "total" -> "total$direction"
                    "dueDate" -> "due_date$direction"
                    else -> error("not a sortable field: ${key.field}")
                }
            } + ", id" + if (request.sort.first().descending) " DESC" else " ASC"
        val rows =
            jdbc
                .sql(
                    "SELECT $COLUMNS FROM supplier_invoice WHERE ${conditions.joinToString(" AND ")} " +
                        "ORDER BY $order LIMIT :limit OFFSET :offset",
                ).params(params + mapOf("limit" to request.size + 1, "offset" to request.offset))
                .query { rs, _ -> row(rs) }
                .list()
        return ListResponse(
            responses(rows.take(request.size), session, filter.isrDate),
            PageInfo(size = request.size, hasNext = rows.size > request.size),
        )
    }

    /** UC-PAY-002. The invoice's payments only for a [session] holding `payment.read`. */
    @Transactional(readOnly = true)
    fun get(
        id: UUID,
        session: CurrentSession,
        isrDate: LocalDate? = null,
    ): SupplierInvoiceResponse = detail(find(id, lock = false) ?: throw notFound(), session, isrDate)

    // ---- UC-PAY-003 ---------------------------------------------------------------------------------------------------------------

    /**
     * UC-PAY-003. Runs in the caller's transaction: the idempotent request of its controller, or a record of a received DTE through
     * `purchasing.api.SupplierInvoices.record` (UC-INT-004), which call this same method; the controller then reads the invoice's
     * answer (`get`). The step and flow numbers are the use case's. The session must hold `supplier_invoice.post` (E1): the controller
     * checks it before the body, and this method again for a caller in another module.
     */
    @Transactional
    fun record(
        command: InvoiceCommand,
        session: CurrentSession,
    ): Recorded {
        requirePost(session)
        // Step 4: the order first, then the supplier, both locked.
        val order = command.purchaseOrderId?.let { lockOrder(it) }
        val supplier = suppliers.lock(command.supplierId)
        if (supplier == null) {
            throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors =
                    listOfNotNull(
                        FieldError(SUPPLIER_ID, FieldErrorCode.REFERENCE_NOT_FOUND),
                        FieldError(PURCHASE_ORDER_ID, FieldErrorCode.REFERENCE_NOT_FOUND).takeIf {
                            command.purchaseOrderId != null && order == null
                        },
                    ),
            )
        }
        acceptSupplier(supplier, command.vatCredit, command.dteType, command)
        acceptSupport(command, supplier.id, session) // E22, E23
        val choice = chooseAdvance(command, supplier.id) // E24, E25 (slice 14c-1 part b)
        return post(command, order, supplier, session, advance = choice)
    }

    /**
     * UC-PAY-003 E24, E25 (slice 14c-1 part b; BR-PAY-032, N-13 a), under the supplier's lock: the advance the invoice names, locked
     * `FOR NO KEY UPDATE` after the supplier and checked applicable; or, naming none while the supplier has an open advance, the
     * invoice's statement that it is independent of them.
     */
    private fun chooseAdvance(
        command: InvoiceCommand,
        supplierId: UUID,
    ): AdvanceChoice {
        val id = command.advanceId
        // BR-PAY-032, BR-PUR-021 (slice 16f-a): an import advance is applied by a US dollar document of the open file it is attached to
        // (live); no other import document applies one, and no advance but an import's goes on a file's document. The file is held
        // `FOR SHARE` before the advance is locked, as the close, the attach and the detach take them.
        if (id != null && (command.importFileId != null || command.lines.any { it.kind == LineKind.IMPORTACION })) {
            val fileId = command.importFileId
            if (fileId == null || command.currency != USD || !attachedLive(fileId, id)) {
                throw ApiException(PayErrorCode.PAY_ADVANCE_NOT_ALLOWED, mapOf("reason" to ADVANCE_IMPORT))
            }
        }
        if (id == null) {
            val open = advances.openOf(supplierId)
            if (open.isEmpty()) return AdvanceChoice(null, null)
            if (!command.independentOfAdvance) {
                throw ApiException(PayErrorCode.PAY_ADVANCE_CONFIRMATION_REQUIRED, mapOf("advances" to open)) // E24
            }
            return AdvanceChoice(null, true)
        }
        val advance =
            advances.lockAll(listOf(id))[id]
                ?: throw ApiException(
                    GenericErrorCode.VALIDATION_FAILED,
                    fieldErrors = listOf(FieldError(ADVANCE_ID, FieldErrorCode.REFERENCE_NOT_FOUND)),
                )
        applicable(advance, supplierId, command.branchId, command.purchaseOrderId, command.invoiceDate, command.importFileId != null)
        return AdvanceChoice(advance, null)
    }

    /**
     * BR-PUR-021 (slice 16f-a): whether [advanceId] is attached, live, to the file [fileId] and the file is open. Takes the file
     * `FOR SHARE` (the first lock of a file's invoice after the supplier's) and the attachment's row `FOR SHARE`.
     */
    private fun attachedLive(
        fileId: UUID,
        advanceId: UUID,
    ): Boolean {
        val tenant = TenantContext.require()
        val open =
            jdbc
                .sql("SELECT status FROM import_file WHERE tenant_id = :tenant AND id = :file FOR SHARE")
                .param("tenant", tenant)
                .param("file", fileId)
                .query(String::class.java)
                .optional()
                .orElse(null) == "ABIERTO"
        return open &&
            jdbc
                .sql(
                    "SELECT 1 FROM import_file_advance WHERE tenant_id = :tenant AND file_id = :file AND advance_id = :advance " +
                        "AND detached_at IS NULL FOR SHARE",
                ).param("tenant", tenant)
                .param("file", fileId)
                .param("advance", advanceId)
                .query(Int::class.java)
                .optional()
                .isPresent
    }

    /**
     * E25 (BR-PAY-032, BR-PAY-045): the locked [advance] may go on an invoice of [supplierId] at [branchId] billing [orderId] dated
     * [invoiceDate]: the supplier's own (`SUPPLIER`), a supplier's advance, not an import's or an employee's (`KIND`, slices 16 and
     * 14c-2), paid (`PAY_ADVANCE_STATUS_INVALID`), of the invoice's branch (`BRANCH`), of the invoice's order when it was given for
     * one (`ORDER`, c-27 a), dated on or before the invoice (`DATE`) and still holding a balance (`BALANCE`). Answers the balance.
     */
    private fun applicable(
        advance: AdvanceService.Locked,
        supplierId: UUID,
        branchId: UUID,
        orderId: UUID?,
        invoiceDate: LocalDate,
        onFile: Boolean = false,
    ): Long {
        fun refuse(reason: String): Nothing =
            throw ApiException(PayErrorCode.PAY_ADVANCE_NOT_ALLOWED, mapOf("reason" to reason, "advance" to advance.number))
        // Slice 16f-a: a file's document applies an import advance, and an import advance goes on a file's document only.
        if (onFile != (advance.kind == AdvanceKind.IMPORTACION)) refuse(if (onFile) ADVANCE_IMPORT else ADVANCE_KIND)
        // Slice 14c-2 (BR-PAY-032, BR-PAY-047): an employee's advance is applied by any supplier's invoice, whole (the posting checks it).
        // T-TRE stage 2 (BR-PAY-054): a salary advance is recovered by payroll alone.
        if (advance.kind == AdvanceKind.SUELDO) refuse(ADVANCE_KIND)
        if (advance.kind != AdvanceKind.EMPLEADO) {
            if (advance.supplierId != supplierId) refuse(ADVANCE_SUPPLIER)
            if (advance.kind != AdvanceKind.PROVEEDOR && advance.kind != AdvanceKind.IMPORTACION) refuse(ADVANCE_KIND)
        }
        if (advance.status != AdvanceStatus.PAGADO) {
            throw ApiException(PayErrorCode.PAY_ADVANCE_STATUS_INVALID, mapOf("status" to advance.status.name, "advance" to advance.number))
        }
        if (advance.branchId != branchId) refuse(ADVANCE_BRANCH)
        if (advance.purchaseOrderId != null && advance.purchaseOrderId != orderId) refuse(ADVANCE_ORDER)
        if (invoiceDate.isBefore(advance.advanceDate)) refuse(ADVANCE_DATE)
        val balance = advances.balance(advance.id)
        if (balance <= 0) refuse(ADVANCE_BALANCE)
        return balance
    }

    /**
     * BR-PAY-032, BR-PAY-046 at the posting, under the supplier's and the advance's locks (UC-PAY-003 step 8, UC-PAY-012 step 6): the
     * advance still applicable (E25), its account an active posting account with no required dimension that no line of the invoice
     * debits (`ACCOUNT`), read `FOR SHARE` until the posting; the part applied min([total], its balance); and, on an invoice with ISR
     * ([isrMode], [isrBase]), the ISR withheld whole at the application, BR-TAX-009 at the invoice's date (decision 7 of the 14c-1
     * list, a-61 a provisional), credited to the role `ISR_WITHHELD`'s account (E11 when it names none), only for a supplier whose
     * "perfil fiscal verificado" is set, as a payment's withholding (BR-PAY-026; E26).
     */
    private fun application(
        advance: AdvanceService.Locked,
        supplier: SupplierTerms,
        branchId: UUID,
        orderId: UUID?,
        invoiceDate: LocalDate,
        total: Long,
        lines: List<PostLine>,
        isrMode: String?,
        isrBase: Long?,
        onFile: Boolean = false,
    ): Application {
        val balance = applicable(advance, supplier.id, branchId, orderId, invoiceDate, onFile)
        // An employee's advance is applied to a whole invoice only: its balance covers the invoice's total (the database checks it too).
        if (advance.kind == AdvanceKind.EMPLEADO && balance < total) {
            throw ApiException(
                PayErrorCode.PAY_ADVANCE_NOT_ALLOWED,
                mapOf("reason" to ADVANCE_BALANCE, "advance" to advance.number),
            )
        }
        val accountId = checkNotNull(advance.accountId) { "a paid advance has its account (advance_guard)" }
        val account = accounts.find(listOf(accountId), forShare = true)[accountId]
        // A file's import lines debit the role `ADVANCES`'s account: it must still be the account the advance lives on (the entry's
        // agreement proves the debits on the advance's own account), so a role pointed elsewhere since its payment is refused with a code.
        val roleMoved = onFile && roleAccount(ROLE_ADVANCES) != accountId
        val unfit =
            account == null || !account.usable || account.requiredDimensions.isNotEmpty() || lines.any { it.accountId == accountId }
        if (roleMoved || unfit) {
            throw ApiException(
                PayErrorCode.PAY_ADVANCE_NOT_ALLOWED,
                mapOf("reason" to ADVANCE_ACCOUNT, "advance" to advance.number, "account" to (account?.code ?: "")),
            )
        }
        val isr = if (isrMode != null && isrBase != null) withholding.isrSuggested(isrBase, invoiceDate) else 0L
        if (isr > 0 && !supplier.fiscalVerified) {
            throw ApiException(PayErrorCode.PAY_SUPPLIER_FISCAL_NOT_VERIFIED, mapOf("supplier" to supplier.code)) // E26
        }
        return Application(
            advance = advance,
            accountId = accountId,
            applied = minOf(total, balance),
            isr = isr,
            isrAccountId = if (isr > 0) roleAccount(ROLE_ISR_WITHHELD) else null,
        )
    }

    /** BR-PAY-046: the withholding of the ISR an application withheld, after the invoice's insert or posting. */
    private fun withholdApplication(
        invoiceId: UUID,
        supplierId: UUID,
        invoiceDate: LocalDate,
        isrBase: Long?,
        application: Application?,
        session: CurrentSession,
    ) {
        if (application == null || application.isr == 0L) return
        InvoiceWithholdings.insert(
            jdbc,
            InvoiceWithholdings.Facts(
                invoiceId = invoiceId,
                supplierId = supplierId,
                base = checkNotNull(isrBase) { "an invoice with ISR has its base" },
                amount = application.isr,
                accountId = checkNotNull(application.isrAccountId),
                date = invoiceDate,
                dueDate = withholding.isrDueDate(invoiceDate),
            ),
            session.userId,
            clock.instant(),
        )
    }

    /**
     * `purchasing.api.SupplierInvoices.recordExpenses` (UC-INT-005; UseCase-PAY.md, "What increment 10b adds"): one-line `GASTO`
     * invoices in the caller's transaction, all or none. Every supplier `FOR NO KEY UPDATE` in id order first (the byte order of the
     * database's `uuid`), then the branches and the cost centres `FOR SHARE`, then each invoice as [record] does from its step 4's
     * checks on, ordered by the year of its date and then as given: the `CMP` and `CO` counters are rows per year, so a request that
     * took December's and then January's while another took them the other way round would deadlock. A refusal of one invoice is
     * [BulkInvoiceRefused] with its index; a lock timeout (503) and a missing permission (403) pass as they are.
     */
    @Transactional
    fun recordExpenses(
        commands: List<ExpenseInvoiceCommand>,
        session: CurrentSession,
    ): List<Recorded> {
        requirePost(session)
        require(commands.size in 1..MAX_BULK) { "a bulk record holds 1 to $MAX_BULK invoices" }
        val locked =
            commands
                .map { it.supplierId }
                .distinct()
                .sortedBy { it.toString() }
                .associateWith { suppliers.lock(it) }
        val branches = commands.map { it.branchId }.distinct()
        val values =
            dimensions.findAll(
                mapOf(
                    DimensionKind.BRANCH to branches,
                    DimensionKind.COST_CENTER to commands.mapNotNull { it.costCenterId }.distinct(),
                ),
                forShare = true,
            )
        branches.forEach { id ->
            val branch = values[DimensionKind.BRANCH]?.get(id)
            when {
                branch == null -> FieldErrorCode.REFERENCE_NOT_FOUND
                !branch.active -> FieldErrorCode.REFERENCE_INACTIVE
                else -> null
            }?.let { throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = listOf(FieldError("branchId", it))) }
        }
        val recorded = arrayOfNulls<Recorded>(commands.size)
        commands.indices.sortedWith(compareBy({ commands[it].invoiceDate.year }, { it })).forEach { index ->
            val command = commands[index]
            try {
                val supplier =
                    locked[command.supplierId]
                        ?: throw ApiException(
                            GenericErrorCode.VALIDATION_FAILED,
                            fieldErrors = listOf(FieldError(SUPPLIER_ID, FieldErrorCode.REFERENCE_NOT_FOUND)),
                        )
                acceptSupplier(supplier, command.vatCredit, command.dteType)
                // E24 (slice 14c-1 part b, N-13 a): a bulk row cannot say it is independent of the supplier's open advances.
                advances.openOf(supplier.id).takeIf { it.isNotEmpty() }?.let {
                    throw ApiException(PayErrorCode.PAY_ADVANCE_CONFIRMATION_REQUIRED, mapOf("advances" to it))
                }
                // The 12c list's decision 1 (UC-INT-005, c-63 a): a supplier with an order open for invoicing gets a waiting invoice,
                // whose authoriser confirms it is no order's (it posts as an expense) or rejects it.
                val waitFor = if (hasOpenOrders(supplier.id)) listOf(OPEN_ORDER_DIFFERENCE) else emptyList()
                recorded[index] = post(expense(command), null, supplier, session, waitFor)
            } catch (refused: ApiException) {
                if (refused.errorCode == GenericErrorCode.SERVICE_UNAVAILABLE || refused.errorCode is AccessErrorCode) throw refused
                throw BulkInvoiceRefused(index, refused)
            }
        }
        return recorded.map { checkNotNull(it) }
    }

    /**
     * UC-PAY-003 step 4's checks of the locked supplier: E21 (since slice T-SUP: a supplier from abroad, whose invoices wait for
     * slice 16, BR-SUP-022), E4, E5, E6 (since slice 11a-1 also an FPEQ's credit).
     */
    private fun acceptSupplier(
        supplier: SupplierTerms,
        vatCredit: Boolean,
        dteType: InvoiceDteType,
        document: InvoiceCommand? = null,
    ) {
        // E21 as lifted by slice 16b (BR-SUP-022, c-102 a): a supplier from abroad's document is an import document in US dollars,
        // every line `IMPORTACION`, a NOFEL (no FEL abroad); any other document of it is still refused. A local supplier bills in GTQ.
        val importOnly = document != null && document.lines.isNotEmpty() && document.lines.all { it.kind == LineKind.IMPORTACION }
        if (supplier.origin != ORIGIN_LOCAL && !(importOnly && document != null && document.currency == USD)) {
            throw ApiException(PayErrorCode.PAY_FOREIGN_SUPPLIER_NOT_AVAILABLE) // E21
        }
        // An import line is a US dollar line of a supplier from abroad (BR-PUR-022), or, since slice 16f-b, a cost line in quetzales
        // of a local supplier's document that names an import file, every line of it an import cost (BR-PUR-025: no merchandise, whose
        // allocation base is dollars exact). (A local supplier's USD document is the next check's, c-102 a; a supplier from abroad's
        // GTQ one was refused above, E21.)
        val localCost =
            document != null &&
                document.currency != USD &&
                document.importFileId != null &&
                document.lines.all { it.kind == LineKind.IMPORTACION && it.rubro != null && it.rubro != RUBRO_MERCHANDISE }
        if (document != null && document.lines.any { it.kind == LineKind.IMPORTACION } && document.currency != USD && !localCost) {
            throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors =
                    listOf(
                        FieldError(
                            "lines",
                            FieldErrorCode.NOT_ALLOWED_VALUE,
                            mapOf(
                                "allowed" to listOf("INVENTARIO", "ACTIVO_FIJO", "GASTO"),
                            ),
                        ),
                    ),
            )
        }
        if (document != null) {
            val foreign = supplier.origin != ORIGIN_LOCAL
            if (!foreign && document.currency == USD) {
                throw ApiException(
                    GenericErrorCode.VALIDATION_FAILED,
                    fieldErrors = listOf(FieldError(CURRENCY_FIELD, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to listOf("GTQ")))),
                ) // c-102 a
            }
            if (foreign && document.dteType != InvoiceDteType.NOFEL) {
                throw ApiException(
                    GenericErrorCode.VALIDATION_FAILED,
                    fieldErrors = listOf(FieldError("dteType", FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to listOf("NOFEL")))),
                )
            }
        }
        if (supplier.status != SUPPLIER_ACTIVE) {
            throw ApiException(PayErrorCode.PAY_SUPPLIER_NOT_ACTIVE, mapOf("supplier" to supplier.code, "status" to supplier.status)) // E4
        }
        // E5 is lifted for a supplier from abroad's import document (a-41 a: no withholding on foreign goods, BR-PAY-010 as revised).
        if (withholdingRequired(supplier) && !(supplier.origin != ORIGIN_LOCAL && document != null)) {
            throw ApiException(
                PayErrorCode.PAY_WITHHOLDING_NOT_AVAILABLE,
                mapOf("mode" to supplier.isrWithholdingMode, "regime" to supplier.isrRegime),
            ) // E5
        }
        if (vatCredit && supplier.vatRegime != VAT_GENERAL) {
            throw ApiException(PayErrorCode.PAY_VAT_CREDIT_NOT_ALLOWED, mapOf("vatRegime" to supplier.vatRegime)) // E6
        }
        // E6 as widened (slice 11a-1; BR-PAY-008, BR-TAX-006): a small taxpayer's DTE gives no IVA credit, whatever the regime;
        // since slice 14b stage 2 nor does a non-FEL document (BR-PAY-041).
        if (vatCredit && dteType in NO_VAT_TYPES) {
            throw ApiException(PayErrorCode.PAY_VAT_CREDIT_NOT_ALLOWED, mapOf("dteType" to dteType.name)) // E6
        }
    }

    /**
     * UC-PAY-003 E22, E23 (slice 14b stage 2, BR-PAY-041): a NOFEL invoice cites a support confirmed for its supplier by the person
     * recording it, which no other invoice cites; read under the supplier's lock, which the clean-up of uncited supports takes before
     * it releases one (`InvoiceSupportService.releaseUncited`). The deferred `supplier_invoice_support_check` proves it again.
     */
    private fun acceptSupport(
        command: InvoiceCommand,
        supplierId: UUID,
        session: CurrentSession,
    ) {
        if (command.dteType != InvoiceDteType.NOFEL) return
        val fileId = command.supportFileId ?: throw ApiException(PayErrorCode.PAY_SUPPORT_REQUIRED) // E22
        val file =
            jdbc
                .sql(
                    "SELECT f.owner_id, f.created_by, f.status, f.purpose, f.part, EXISTS (SELECT 1 FROM supplier_invoice i " +
                        "WHERE i.tenant_id = f.tenant_id AND i.support_file_id = f.id) AS cited FROM stored_file f " +
                        "WHERE f.tenant_id = :tenant AND f.id = :id",
                ).param("tenant", TenantContext.require())
                .param("id", fileId)
                .query { rs, _ ->
                    SupportFacts(
                        rs.getObject("owner_id", UUID::class.java),
                        rs.getObject("created_by", UUID::class.java),
                        rs.getString("status") == ATTACHED && !rs.getBoolean("cited"),
                        rs.getString("purpose") == InvoiceSupportService.PURPOSE && rs.getString("part") == InvoiceSupportService.PART,
                    )
                }.optional()
                .orElse(null)
        if (file == null || !file.purpose) {
            throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors = listOf(FieldError(SUPPORT_FILE_ID, FieldErrorCode.REFERENCE_NOT_FOUND)),
            )
        }
        val reason =
            when {
                file.ownerId != supplierId -> SUPPORT_SUPPLIER
                !file.usable -> SUPPORT_STATUS
                file.createdBy != session.userId -> SUPPORT_OWNER
                else -> null
            }
        reason?.let { throw ApiException(PayErrorCode.PAY_SUPPORT_NOT_ALLOWED, mapOf("reason" to it)) } // E23
    }

    private class SupportFacts(
        val ownerId: UUID,
        val createdBy: UUID,
        val usable: Boolean,
        val purpose: Boolean,
    )

    /** BR-PAY-050 (UC-PAY-003 E27): the invoice a debit note cites, read under the supplier's lock. */
    private fun checkCited(
        cited: UUID,
        supplierId: UUID,
        command: InvoiceCommand,
    ) {
        fun refuse(reason: String): Nothing = throw ApiException(PayErrorCode.PAY_CITED_INVOICE_INVALID, mapOf("reason" to reason))
        val row =
            jdbc
                .sql("SELECT supplier_id, status, invoice_date FROM supplier_invoice WHERE tenant_id = :tenant AND id = :id")
                .param("tenant", TenantContext.require())
                .param("id", cited)
                .query { rs, _ ->
                    Triple(
                        rs.getObject("supplier_id", UUID::class.java),
                        rs.getString("status"),
                        rs.getObject("invoice_date", LocalDate::class.java),
                    )
                }.optional()
                .orElse(null)
        when {
            row == null || row.first != supplierId -> refuse("SUPPLIER")
            row.second != InvoiceStatus.CONTABILIZADA.name -> refuse("STATUS")
            row.third.isAfter(command.invoiceDate) -> refuse("DATE")
            command.lines.any { it.kind != LineKind.GASTO } -> refuse("LINES")
            command.purchaseOrderId != null -> refuse("ORDER")
        }
    }

    /** A LOCAL supplier's NIT: E21 refused any other before this point (BR-SUP-022). */
    private fun localNit(supplier: SupplierTerms): String =
        checkNotNull(supplier.nit ?: supplier.foreignTaxId) { "a supplier's document copies its NIT, or its tax id abroad" }

    /** UC-PAY-003 E1, checked by the service too, so a caller in another module cannot record without the permission. */
    private fun requirePost(session: CurrentSession) {
        if (PurPermissions.SUPPLIER_INVOICE_POST !in session.permissions) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to PurPermissions.SUPPLIER_INVOICE_POST))
        }
    }

    /** A bulk record's one-line expense invoice as UC-PAY-003's command (quantity 1, the total its unit price). */
    private fun expense(command: ExpenseInvoiceCommand) =
        InvoiceCommand(
            supplierId = command.supplierId,
            dteType = command.dteType,
            dteSeries = command.dteSeries,
            dteNumber = command.dteNumber,
            dteAuthorization = command.dteAuthorization,
            invoiceDate = command.invoiceDate,
            branchId = command.branchId,
            costCenterId = command.costCenterId,
            businessLineId = null,
            projectId = null,
            purchaseOrderId = null,
            vatCredit = command.vatCredit,
            notes = null,
            lines =
                listOf(
                    InvoiceLineCommand(
                        LineKind.GASTO,
                        null,
                        null,
                        command.description,
                        command.accountId,
                        ONE,
                        command.total - command.idp,
                    ),
                ),
            idp = command.idp,
        )

    /**
     * UC-PAY-003 steps 5 to 12, under the locks of step 4: the order (when billing one) and the supplier. [waitFor] is a difference
     * the caller found already (a bulk row of a supplier with open orders, UC-INT-005): the invoice then waits whatever its order.
     */
    @Suppress("CyclomaticComplexMethod", "LongMethod")
    private fun post(
        command: InvoiceCommand,
        order: OrderRow?,
        supplier: SupplierTerms,
        session: CurrentSession,
        waitFor: List<InvoiceDifference> = emptyList(),
        advance: AdvanceChoice = AdvanceChoice(null, null),
    ): Recorded {
        // Step 5: the dimension values shared, the products and the accounts read (the ledger and the stock check them again).
        val errors = mutableListOf<FieldError>()
        if (command.purchaseOrderId != null && order == null) errors += FieldError(PURCHASE_ORDER_ID, FieldErrorCode.REFERENCE_NOT_FOUND)
        val wanted =
            listOfNotNull(
                DimensionKind.BRANCH to command.branchId,
                command.costCenterId?.let { DimensionKind.COST_CENTER to it },
                command.businessLineId?.let { DimensionKind.BUSINESS_LINE to it },
                command.projectId?.let { DimensionKind.PROJECT to it },
            )
        val values = dimensions.findAll(wanted.associate { (kind, id) -> kind to listOf(id) }, forShare = true)
        wanted.forEach { (kind, id) ->
            val value = values[kind]?.get(id)
            when {
                value == null -> errors += FieldError(DIMENSION_FIELD.getValue(kind), FieldErrorCode.REFERENCE_NOT_FOUND)
                !value.active -> errors += FieldError(DIMENSION_FIELD.getValue(kind), FieldErrorCode.REFERENCE_INACTIVE)
            }
        }
        val found = products.find(command.lines.mapNotNull { it.productId }.distinct())
        val lineAccounts = accounts.find(command.lines.mapNotNull { it.accountId }.distinct())
        val assetAccounts = accountChecks.assetAccountsOf(command.lines.map { it.kind to it.accountId })
        command.lines.forEachIndexed { index, line ->
            line.productId?.let { id ->
                val product = found[id]
                when {
                    product == null -> FieldErrorCode.REFERENCE_NOT_FOUND
                    product.kind != PRODUCT_KIND -> FieldErrorCode.REFERENCE_NOT_ALLOWED
                    !product.active -> FieldErrorCode.REFERENCE_INACTIVE
                    else -> null
                }?.let { errors += FieldError("lines[$index].productId", it) }
            }
            line.accountId?.let { id ->
                accountChecks.assetLineError(line.kind, id, lineAccounts, assetAccounts)?.let {
                    errors +=
                        FieldError("lines[$index].accountId", it)
                }
            }
        }
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
        // BR-PUR-008 (slice 12c): an INVENTARIO line copies its item's purchase presentation unless it is in the base unit; its base
        // quantity stays within the line's bound (E2).
        val packed =
            command.lines.map { line ->
                val product = line.productId?.let { found[it] }
                if (product == null ||
                    line.inBaseUnit
                ) {
                    line
                } else {
                    line.copy(presentation = product.purchasePresentation, factor = product.unitsPerPresentation)
                }
            }
        packed.forEachIndexed { index, line ->
            if (line.baseQuantity > MAX_BASE_QUANTITY) {
                errors +=
                    FieldError(
                        "lines[$index].quantity",
                        FieldErrorCode.OUT_OF_RANGE,
                        mapOf(
                            "min" to 1,
                            "max" to MAX_BASE_QUANTITY / line.factor,
                        ),
                    )
            }
        }
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
        // E19 (BR-INV-017, slice 12a-2): an inventory line's product not for purchase, an approved order's line too; checked again
        // under the products' lock at step 8 (`ItemAccounts.fixInventory`).
        command.lines.forEachIndexed { index, line ->
            val product = line.productId?.let { found[it] } ?: return@forEachIndexed
            if (!product.purchasable) throw productNotForPurchase(product.code, index + 1)
        }
        val rate = checkNotNull(taxRates.vatRateBp(command.invoiceDate)) { "the controller refuses a date before the first rate" }
        // BR-PUR-022 (slice 16b): a US dollar invoice converts every line at the stored rate of its date (or of the 7 days before),
        // read FOR SHARE so the rate's void waits for it (BR-INT-014); the quetzal amounts are fixed here (a-49 a).
        val converted =
            if (command.currency == USD) {
                rates.share(command.invoiceDate, USD)
                    ?: throw ApiException(PayErrorCode.PAY_RATE_MISSING, mapOf("date" to command.invoiceDate.toString())) // E27
            } else {
                null
            }
        val late = checkImportFile(command, supplier, errors)
        val priced =
            packed.map { line ->
                val amount = line.amountAt(converted?.rate)
                val base = if (command.vatCredit) baseOf(amount, rate) else amount
                Priced(line, amount, base, amount - base)
            }
        // BR-AST-005: each unit of an asset line costs at least a cent.
        priced.forEachIndexed { index, it ->
            if (it.line.kind == LineKind.ACTIVO_FIJO && it.base < it.line.baseQuantity / ONE) {
                errors += FieldError("lines[$index]", FieldErrorCode.OUT_OF_RANGE, mapOf("min" to it.line.baseQuantity / ONE))
            }
        }
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
        // BR-TAX-030 (slice 17-rest stage 5): the IDP is outside the lines and the IVA; the total is what the supplier is owed.
        val linesTotal = priced.sumOf { it.amount }
        val idp = command.idp
        val total = linesTotal + idp
        val baseTotal = priced.sumOf { it.base }
        val vatTotal = priced.sumOf { it.vat }

        // Step 6.
        val dueDate = command.invoiceDate.plusDays(supplier.creditDays.toLong())
        val now = clock.instant()
        val stockDate = now.atZone(BusinessDate.ZONE).toLocalDate()

        // Step 7: the order, under its lock (E3, E7), compared with the invoice (BR-PUR-009, slice 12c): a difference makes the
        // invoice wait instead of refusing it.
        order?.let { validateOrder(it, supplier, packed) }
        val compared =
            order?.let { compare(it.id, priced.mapIndexed { index, it -> facts(index + 1, it.line) }, except = null) }
        val differences = waitFor + (compared?.differences ?: emptyList())

        // BR-PAY-050 (slice 14d-1): a debit note cites a posted invoice of this supplier dated on or before it, has expense lines only
        // and no order. Read under the supplier's lock (a void of the cited invoice takes it too, after its own lock).
        command.citedInvoiceId?.let { checkCited(it, supplier.id, command) }
        // Step 8: the duplicate, then (posting now) the credit limit and the accounts of the posting.
        duplicateOf(supplier.id, command.dteSeries, command.dteNumber)?.let {
            throw ApiException(PayErrorCode.PAY_DUPLICATE_INVOICE, mapOf("invoice" to it)) // E9
        }
        // E17 (BR-PAY-002 as widened 2026-11-28): no other live invoice of the company, of any supplier, carries the authorisation.
        // Another supplier's invoice does not wait for this supplier's lock, so the insert below may still meet one recorded at the
        // same moment: the unique index refuses it there, and the same code answers.
        command.dteAuthorization?.let { authorization ->
            liveWithAuthorization(authorization)?.let {
                throw ApiException(PayErrorCode.PAY_DUPLICATE_AUTHORIZATION, mapOf("invoice" to it))
            }
        }
        // BR-PAY-025: an OPCIONAL_SIMPLIFICADO supplier in mode AUTO or MANUAL, read under its lock, makes the invoice carry ISR; the
        // base is the amount without IVA (decision 8 of the 14a list, a-75, provisional), frozen with the mode.
        val isrMode = supplier.isrWithholdingMode.takeIf { withholdsIsr(supplier) }
        val isrBase =
            when {
                isrMode == null -> null
                command.vatCredit -> baseTotal
                command.dteType !in NO_VAT_TYPES && supplier.vatRegime == VAT_GENERAL ->
                    priced.sumOf { baseOf(it.amount, rate) }
                else -> linesTotal
            }?.coerceAtLeast(1L)
        val header =
            Header(
                command.invoiceDate,
                command.dteSeries,
                command.dteNumber,
                command.branchId,
                command.costCenterId,
                command.businessLineId,
                command.projectId,
            )
        val postLines =
            priced.map {
                PostLine(
                    kind = it.line.kind,
                    productId = it.line.productId,
                    accountId = it.line.accountId,
                    description = it.line.description ?: it.line.productId?.let { p -> found.getValue(p).name },
                    base = it.base,
                    baseQuantity = it.line.baseQuantity,
                )
            }
        val tenant = TenantContext.require()
        val id = UuidV7.generate(now)

        fun insertInvoice(
            number: String,
            status: InvoiceStatus,
            entryId: UUID?,
            roundId: UUID?,
            fingerprint: String?,
            application: Application? = null,
        ) {
            val posted = status == InvoiceStatus.CONTABILIZADA
            try {
                jdbc
                    .sql(
                        "INSERT INTO supplier_invoice (id, tenant_id, number, supplier_id, supplier_nit, supplier_name, dte_type, " +
                            "dte_series, dte_number, dte_authorization, invoice_date, due_date, stock_date, branch_id, cost_center_id, " +
                            "business_line_id, project_id, purchase_order_id, vat_credit, vat_rate_bp, total, base_total, vat_total, " +
                            "idp, line_count, notes, isr_mode, isr_base, status, entry_id, current_round_id, differences_fingerprint, " +
                            "posted_at, posted_by, support_file_id, advance_id, independent_of_advance, advance_applied, advance_isr, " +
                            "currency, rate, rate_id, rate_date, import_file_id, late_cost, cited_invoice_id, created_at, created_by, " +
                            "updated_at, updated_by) " +
                            "VALUES (:id, " +
                            ":tenant, :number, " +
                            ":supplier, :supplierNit, :supplierName, :dteType, :series, :dteNumber, :authorization, :date, :due, :stock, " +
                            ":branch, :costCenter, :businessLine, :project, :order, :vatCredit, :rate, :total, :base, :vat, :idp, " +
                            ":lineCount, :notes, :isrMode, :isrBase, :status, " +
                            ":entry, :round, :fingerprint, :postedAt, :postedBy, :support, :advance, :independent, :applied, " +
                            ":advanceIsr, :currency, :fxRate, :fxRateId, :fxRateDate, :importFile, :late, :cited, :now, :user, :now, :user)",
                    ).params(
                        mapOf(
                            "id" to id,
                            "tenant" to tenant,
                            "number" to number,
                            "supplier" to supplier.id,
                            // Step 4 (slice 11a-1, D3): the supplier's NIT and legal name as read under its lock, copied.
                            "supplierNit" to localNit(supplier),
                            "supplierName" to supplier.legalName,
                            "dteType" to command.dteType.name,
                            "series" to command.dteSeries,
                            "dteNumber" to command.dteNumber,
                            "authorization" to command.dteAuthorization,
                            "date" to command.invoiceDate,
                            "due" to dueDate,
                            "stock" to stockDate.takeIf { posted },
                            "branch" to command.branchId,
                            "costCenter" to command.costCenterId,
                            "businessLine" to command.businessLineId,
                            "project" to command.projectId,
                            "order" to command.purchaseOrderId,
                            "vatCredit" to command.vatCredit,
                            "rate" to rate,
                            "total" to total,
                            "base" to baseTotal,
                            "vat" to vatTotal,
                            "idp" to idp,
                            "lineCount" to priced.size,
                            "notes" to command.notes,
                            "isrMode" to isrMode,
                            "isrBase" to isrBase,
                            "status" to status.name,
                            "entry" to entryId,
                            "round" to roundId,
                            "fingerprint" to fingerprint,
                            "postedAt" to now.toSqlTimestamp().takeIf { posted },
                            "postedBy" to session.userId.takeIf { posted },
                            "support" to command.supportFileId,
                            "advance" to advance.advance?.id,
                            "independent" to advance.independent,
                            "applied" to (application?.applied ?: 0L),
                            "advanceIsr" to (application?.isr ?: 0L),
                            "currency" to command.currency,
                            "fxRate" to converted?.rate,
                            "fxRateId" to converted?.id,
                            "fxRateDate" to converted?.rateDate,
                            "importFile" to command.importFileId,
                            "late" to late,
                            "cited" to command.citedInvoiceId,
                            "now" to now.toSqlTimestamp(),
                            "user" to session.userId,
                        ),
                    ).update()
            } catch (duplicate: DuplicateKeyException) {
                // E17: another supplier's live invoice of the authorisation, recorded at the same moment, committed while this insert
                // waited on the index. The failed insert aborts the transaction, so the other invoice's number cannot be read here: no
                // params (as PAY_CHEQUE_DUPLICATE). In a bulk record this is the refusal of this invoice (BulkInvoiceRefused, UC-INT-005
                // E5).
                if (Constraints.violated(duplicate) == AUTHORIZATION_INDEX) throw ApiException(PayErrorCode.PAY_DUPLICATE_AUTHORIZATION)
                throw duplicate
            }
            priced.forEachIndexed { index, it ->
                jdbc
                    .sql(
                        "INSERT INTO supplier_invoice_line (tenant_id, invoice_id, line_no, kind, purchase_order_id, order_line_no, " +
                            "product_id, description, account_id, quantity, unit_price, base, vat, presentation, factor, currency, rate, " +
                            "rubro) VALUES " +
                            "(:tenant, :invoice, :lineNo, :kind, :order, :orderLine, :product, :description, :account, :quantity, " +
                            ":unitPrice, :base, :vat, :presentation, :factor, :currency, :fxRate, :rubro)",
                    ).params(
                        mapOf(
                            "tenant" to tenant,
                            "invoice" to id,
                            "lineNo" to index + 1,
                            "kind" to it.line.kind.name,
                            "order" to command.purchaseOrderId,
                            "orderLine" to it.line.orderLineNo,
                            "product" to it.line.productId,
                            "description" to it.line.description,
                            "account" to it.line.accountId,
                            "quantity" to it.line.baseQuantity,
                            "unitPrice" to it.line.unitPrice,
                            "presentation" to it.line.presentation,
                            "factor" to it.line.factor,
                            "currency" to command.currency,
                            "fxRate" to converted?.rate,
                            "rubro" to it.line.rubro,
                            "base" to it.base,
                            "vat" to it.vat,
                        ),
                    ).update()
            }
        }

        fun auditRecord(
            number: String,
            status: InvoiceStatus,
            entryNumber: String?,
            orderStatus: OrderStatus?,
            application: Application? = null,
        ) = audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "supplier_invoice.record",
                entityType = ENTITY,
                entityId = id,
                after =
                    mapOf(
                        "number" to number,
                        "status" to status.name,
                        "supplier" to supplier.code,
                        "dteType" to command.dteType.name,
                        "support" to command.supportFileId?.toString(),
                        "dteSeries" to command.dteSeries,
                        "dteNumber" to command.dteNumber,
                        "invoiceDate" to command.invoiceDate.toString(),
                        "isrMode" to isrMode,
                        "isrBase" to isrBase,
                        "total" to total,
                        "base" to baseTotal,
                        "vat" to vatTotal,
                        "idp" to idp.takeIf { it > 0 },
                        "lineCount" to priced.size,
                        "branch" to values.getValue(DimensionKind.BRANCH).getValue(command.branchId).code,
                        "costCenter" to command.costCenterId?.let { values.getValue(DimensionKind.COST_CENTER).getValue(it).code },
                        "businessLine" to command.businessLineId?.let { values.getValue(DimensionKind.BUSINESS_LINE).getValue(it).code },
                        "project" to command.projectId?.let { values.getValue(DimensionKind.PROJECT).getValue(it).code },
                        "order" to order?.number,
                        "orderStatus" to orderStatus?.name,
                        "entry" to entryNumber,
                        "differences" to differences.size.takeIf { it > 0 },
                        "advance" to advance.advance?.number,
                        "advanceApplied" to application?.applied,
                        "advanceIsr" to application?.isr?.takeIf { it > 0 },
                        "independentOfAdvance" to advance.independent,
                    ),
            ),
        )

        if (differences.isNotEmpty()) {
            // A5 (slice 12c, BR-PAY-021): the invoice waits. The month it would post in now is held shared (Postings.postingDate:
            // its date's while open, else the current one, BR-JRN-018 since slice 13b), as an invoice that posts would hold it; its
            // number is taken, its round submitted by the recorder; nothing posts, no stock moves, the supplier owes nothing yet, and
            // the order's status stays (its lines' quantities are held).
            // The CMP counter before the period, the posting's order (step 9: the number, then the entry's shared hold of the period).
            val number = numbers.next(SERIES, command.invoiceDate.year)
            postings.postingDate(command.invoiceDate)
            val round = approvals.submit(Subject(SubjectType.SUPPLIER_INVOICE, id), session.userId)
            insertInvoice(number, InvoiceStatus.PENDIENTE_AUTORIZACION, null, round.id, fingerprintOf(differences))
            auditRecord(number, InvoiceStatus.PENDIENTE_AUTORIZACION, null, null)
            return Recorded(id, number, null, null, total, vatTotal, supplier.id, localNit(supplier), InvoiceStatus.PENDIENTE_AUTORIZACION)
        }

        // Slice 14c-1 part b (BR-PAY-032, BR-PAY-046): the advance applied, under its lock (E25).
        val application =
            advance.advance?.let {
                application(
                    it,
                    supplier,
                    command.branchId,
                    command.purchaseOrderId,
                    command.invoiceDate,
                    total,
                    postLines,
                    isrMode,
                    isrBase,
                    command.importFileId != null,
                )
            }
        // Slice 16e-a (BR-PUR-024): a cost after the file's close is split before its entry posts, under the products' locks.
        val latePlan = if (late) lateCostPlan(checkNotNull(command.importFileId), command.branchId, baseTotal) else null
        val prepared = preparePosting(postLines, total, vatTotal, idp, supplier, application, latePlan) // E10, E11, E16

        // Step 9: the number, then the entry.
        val number = numbers.next(SERIES, command.invoiceDate.year)
        val entry = postEntry(id, number, header, prepared, supplier, session)

        // Step 10: the invoice and its lines (the balance trigger raises supplier_balance by its payable part), then the order.
        insertInvoice(number, InvoiceStatus.CONTABILIZADA, entry.id, null, null, application)
        latePlan?.let { insertLateSplit(id, checkNotNull(command.importFileId), it, session) }
        withholdApplication(id, supplier.id, command.invoiceDate, isrBase, application, session) // BR-PAY-046
        createAssets(id, number, command.invoiceDate, postLines, session) // BR-AST-005 (slice 19a stage 2)
        val newOrderStatus = compared?.statusIfPosted
        order?.let { setOrderStatus(it, checkNotNull(newOrderStatus), session) }

        // Step 11: the stock, in product id order.
        stockIn(id, number, command.branchId, stockDate, postLines, session)
        latePlan?.let { plan ->
            stock.lateCost(
                StockDocument(StockDocumentType.SUPPLIER_INVOICE, id, number),
                command.branchId,
                stockDate,
                plan.rows.filter { it.stockPart > 0 }.map { StockLateCostLine(it.productId, it.stockPart) },
                session.userId,
            )
        }

        // Step 12.
        auditRecord(number, InvoiceStatus.CONTABILIZADA, entry.number, newOrderStatus, application)
        return Recorded(id, number, entry.id, entry.number, total, vatTotal, supplier.id, localNit(supplier), InvoiceStatus.CONTABILIZADA)
    }

    /** What the posting of an invoice reads from it, whether it posts at its recording or at its authorisation. */
    private class Header(
        val invoiceDate: LocalDate,
        val dteSeries: String,
        val dteNumber: String,
        val branchId: UUID,
        val costCenterId: UUID?,
        val businessLineId: UUID?,
        val projectId: UUID?,
    )

    /** A line as its posting and its stock read it: [base] in cents, [baseQuantity] in thousandths of the base unit. */
    private class PostLine(
        val kind: LineKind,
        val productId: UUID?,
        val accountId: UUID?,
        val description: String?,
        val base: Long,
        val baseQuantity: Long,
    )

    /** The accounts a posting debits and credits, checked (step 8). */
    private class Prepared(
        val lines: List<PostLine>,
        val total: Long,
        val vatTotal: Long,
        val items: Map<UUID, com.bbacore.inventory.api.ItemPostingAccounts>,
        val vatAccount: UUID?,
        val payablesAccount: UUID,
        val idp: Long,
        val idpAccount: UUID?,
        /** Slice 14c-1 part b: the advance's application, null when the invoice applies none. */
        val application: Application?,
        /** Slice 16b (BR-PUR-016): the account the role ADVANCES names, debited by the import lines; null when there is none. */
        val importAccount: UUID? = null,
        /** Slice 16e-a (BR-PUR-024): the split of a cost after the close, whose debits replace the import lines'; null for any other. */
        val late: LatePlan? = null,
    ) {
        /** BR-PAY-032: the payables credit, the total less the applied part (0, and no line, when the advance pays it whole). */
        val payable: Long get() = total - (application?.applied ?: 0L)
    }

    /**
     * Step 8's checks of a posting, under the supplier's lock: the credit limit (E10), the inventory lines' products locked in id order
     * and their inventory account fixed (slice 12b, BR-PAY-012, BR-INV-015; E11, E19 again under the lock), and the supplier's own
     * accounts (E16, BR-SUP-010); since slice 17-rest stage 5 the role FUEL_IDP's account for an invoice with IDP (E11, BR-TAX-030).
     */
    private fun preparePosting(
        lines: List<PostLine>,
        total: Long,
        vatTotal: Long,
        idp: Long,
        supplier: SupplierTerms,
        application: Application?,
        late: LatePlan? = null,
    ): Prepared {
        // E10 on the payable part (BR-PAY-032, slice 14c-1 part b): what an advance pays was owed nothing.
        val payable = total - (application?.applied ?: 0L)
        if (supplier.creditLimit > 0 && payable > 0) {
            val balance = balanceOf(supplier.id)
            if (balance + payable > supplier.creditLimit) {
                throw ApiException(
                    PayErrorCode.PAY_CREDIT_LIMIT_EXCEEDED,
                    mapOf("limit" to supplier.creditLimit, "balance" to balance, "total" to payable),
                ) // E10
            }
        }
        val items = itemAccounts.fixInventory(lines.filter { it.kind == LineKind.INVENTARIO }.mapNotNull { it.productId })
        if (items.values.any { it.inventoryAccountId == null }) {
            throw ApiException(PayErrorCode.PAY_SYSTEM_ACCOUNT_MISSING, mapOf("role" to ROLE_INVENTORY)) // E11
        }
        val vatAccount = if (vatTotal > 0) supplier.vatCreditAccountId ?: roleAccount(ROLE_VAT_CREDIT) else null
        // BR-TAX-030 (provisional on a-66): the IDP's account is the role's, never the supplier's own (E11 when the role names none).
        val idpAccount = if (idp > 0) roleAccount(ROLE_FUEL_IDP) else null
        // BR-PAY-012 as revised by slice T-SUP: the payables role by the supplier's origin (an EXTERIOR one never reaches here, E21).
        val payables = if (supplier.origin == ORIGIN_LOCAL) SupplierAccount.PAYABLES else SupplierAccount.PAYABLES_FOREIGN
        val payablesAccount = supplier.payablesAccountId ?: roleAccount(payables.role)
        // E16 (BR-SUP-010): the supplier's own accounts the posting uses, tested again here, since a supplier saved before the rule
        // may name one that is not beside its role's account.
        listOfNotNull(
            supplier.vatCreditAccountId?.takeIf { vatTotal > 0 }?.let { SupplierAccount.VAT_CREDIT to it },
            supplier.payablesAccountId?.let { payables to it },
        ).firstOrNull { (kind, account) -> !supplierAccounts.allowed(kind, account) }
            ?.let { (kind, account) ->
                throw ApiException(
                    PayErrorCode.PAY_SUPPLIER_ACCOUNT_NOT_ALLOWED,
                    mapOf("field" to kind.field, "account" to accounts.find(listOf(account)).getValue(account).code),
                )
            }
        val importAccount = if (late == null && lines.any { it.kind == LineKind.IMPORTACION }) roleAccount(ROLE_ADVANCES) else null // E11
        return Prepared(lines, total, vatTotal, items, vatAccount, payablesAccount, idp, idpAccount, application, importAccount, late)
    }

    /**
     * Step 9's entry (BR-PAY-012): each line's debit (line n of the invoice is line n of its entry), then since slice 17-rest stage 5
     * the IDP's debit on the role FUEL_IDP's account (BR-TAX-030), the IVA credit, the payables' credit; dated the invoice date.
     */
    private fun postEntry(
        id: UUID,
        number: String,
        header: Header,
        prepared: Prepared,
        supplier: SupplierTerms,
        session: CurrentSession,
    ): com.bbacore.ledger.api.PostedEntry {
        fun posting(
            account: UUID,
            debit: Long,
            credit: Long,
            description: String?,
            businessLine: UUID? = header.businessLineId,
        ) = PostingLine(
            accountId = account,
            debit = debit,
            credit = credit,
            description = description,
            branchId = header.branchId,
            costCenterId = header.costCenterId,
            businessLineId = businessLine,
            projectId = header.projectId,
        )
        val late = prepared.late
        val lines =
            (
                if (late != null) {
                    lateDebits(late, { a, d, c, text, line -> posting(a, d, c, text, line) }, header)
                } else {
                    prepared.lines.map {
                        if (it.kind == LineKind.INVENTARIO) {
                            // BR-DIM-002 as revised (D3b): the item's business line on its line, else the invoice's.
                            val item = prepared.items.getValue(checkNotNull(it.productId))
                            posting(
                                checkNotNull(item.inventoryAccountId),
                                it.base,
                                0,
                                it.description,
                                item.businessLineId ?: header.businessLineId,
                            )
                        } else if (it.kind == LineKind.IMPORTACION) {
                            // BR-PUR-016, a-52 a: the merchandise and every cost of an import are debited to the import cost account until
                            // the import's close allocates them (slice 16d).
                            posting(checkNotNull(prepared.importAccount), it.base, 0, it.description)
                        } else {
                            posting(checkNotNull(it.accountId), it.base, 0, it.description)
                        }
                    }
                }
            ) + listOfNotNull(prepared.idpAccount?.let { posting(it, prepared.idp, 0, null) }) +
                listOfNotNull(prepared.vatAccount?.let { posting(it, prepared.vatTotal, 0, null) }) +
                listOfNotNull(posting(prepared.payablesAccount, 0, prepared.payable, null).takeIf { prepared.payable > 0 }) +
                advanceLines(prepared.application, number)
        return postings.post(
            PostingCommand(
                document = DocumentRef(DocumentType.SUPPLIER_INVOICE, id),
                purpose = PostingPurpose.MAIN,
                type = ENTRY_TYPE,
                date = header.invoiceDate,
                concept = "${header.dteSeries}-${header.dteNumber} ${supplier.legalName}".take(MAX_CONCEPT),
                reference = number,
                lines = lines,
                actor = session.userId,
            ),
        )
    }

    /**
     * BR-PUR-024: a cost after the close debits each product's inventory account with the part its stock holds (with the item's
     * business line, as an inventory line does) and the account of the role COST_OF_SALES with the part already sold, with the
     * invoice's dimensions.
     */
    private fun lateDebits(
        plan: LatePlan,
        posting: (UUID, Long, Long, String?, UUID?) -> PostingLine,
        header: Header,
    ): List<PostingLine> =
        plan.rows.filter { it.stockPart > 0 }.map {
            val item = plan.items.getValue(it.productId)
            posting(checkNotNull(item.inventoryAccountId), it.stockPart, 0, DESCRIPTION_LATE, item.businessLineId ?: header.businessLineId)
        } + listOfNotNull(plan.costAccount?.let { posting(it, plan.soldTotal, 0, DESCRIPTION_LATE, header.businessLineId) })

    /**
     * BR-PAY-032, BR-PAY-046 (slice 14c-1 part b): after the payables credit (always the entry's first credit, the line a payment
     * copies, BR-JRN-015), the advance's account credited with the part applied, then debited with the ISR withheld ("ISR por
     * recuperar"), both with the advance's branch alone, and the ISR credited to the role `ISR_WITHHELD`'s account with no dimension.
     */
    private fun advanceLines(
        application: Application?,
        number: String,
    ): List<PostingLine> {
        if (application == null) return emptyList()
        val advance = application.advance
        return listOfNotNull(
            PostingLine(
                application.accountId,
                0,
                application.applied,
                "Aplicación anticipo ${advance.number}",
                branchId = advance.branchId,
            ),
            PostingLine(application.accountId, application.isr, 0, "ISR por recuperar ${advance.number}", branchId = advance.branchId)
                .takeIf { application.isr > 0 },
            application.isrAccountId?.let { PostingLine(it, 0, application.isr, "Retención ISR factura $number") },
        )
    }

    /** Step 11: the inventory lines' stock, in product id order, on [stockDate] (BR-INV-011 as revised: the day the invoice posts). */
    private fun stockIn(
        id: UUID,
        number: String,
        branchId: UUID,
        stockDate: LocalDate,
        lines: List<PostLine>,
        session: CurrentSession,
    ) {
        stock.purchaseIn(
            StockDocument(StockDocumentType.SUPPLIER_INVOICE, id, number),
            branchId,
            stockDate,
            lines.filter { it.kind == LineKind.INVENTARIO }.map { StockEntryLine(checkNotNull(it.productId), it.baseQuantity, it.base) },
            session.userId,
        )
    }

    // ---- UC-PAY-004 ---------------------------------------------------------------------------------------------------------------

    /** UC-PAY-004. The step and flow numbers are the use case's. */
    @Transactional
    fun void(
        id: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): SupplierInvoiceResponse {
        val row = find(id, lock = true) ?: throw notFound() // E2
        refuseVoidByAuthor(DocumentType.SUPPLIER_INVOICE, row.createdBy, session.userId) // E13, BR-APR-007
        if (row.status != InvoiceStatus.CONTABILIZADA) {
            throw ApiException(PayErrorCode.PAY_INVOICE_STATUS_INVALID, mapOf("status" to row.status.name)) // E3
        }
        if (row.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to row.version)) // E8
        // E4 and E12 (BR-PAY-011): nothing paid and nothing pending, read under the invoice's lock, which every payment writer takes
        // first; the database refuses it again at commit (supplier_invoice_payments_hold).
        val paid = invoicePaid(jdbc, listOf(id))[id]
        val balance = invoiceBalance(row.status, row.payable, paid)
        if (balance < row.payable) throw ApiException(PayErrorCode.PAY_INVOICE_PAID, mapOf("balance" to balance, "total" to row.payable))
        if ((paid?.pending ?: 0) > 0) {
            val pending = invoicePayments(jdbc, id).first { it.status == PaymentStatus.PENDIENTE_APROBACION }
            throw ApiException(PayErrorCode.PAY_INVOICE_PAYMENT_PENDING, mapOf("payment" to pending.number))
        }
        val order = row.purchaseOrderId?.let { checkNotNull(lockOrder(it)) { "a foreign key" } }
        checkNotNull(suppliers.lock(row.supplierId)) { "a foreign key" }
        // BR-PAY-049, BR-PAY-050 (slice 14d-1): a live credit note or debit note cites it, so its notes are voided first (the database
        // refuses it again at commit, supplier_invoice_notes_hold); read after the supplier's lock, which a note's record takes.
        jdbc
            .sql(
                "SELECT number FROM (SELECT number FROM supplier_credit_note WHERE tenant_id = :tenant AND cited_invoice_id = :id " +
                    "AND status = 'CONTABILIZADA' UNION ALL SELECT number FROM supplier_invoice WHERE tenant_id = :tenant " +
                    "AND cited_invoice_id = :id AND status IN ('CONTABILIZADA', 'PENDIENTE_AUTORIZACION', 'DIFERENCIA_RECHAZADA')) n " +
                    "ORDER BY number LIMIT 1",
            ).param("tenant", TenantContext.require())
            .param("id", id)
            .query(String::class.java)
            .optional()
            .ifPresent { throw ApiException(PayErrorCode.PAY_CREDIT_NOTE_IN_USE, mapOf("note" to it)) }
        // Slice 14c-1 part b (BR-PAY-032, BR-PAY-046): the advance it applies, after the supplier, then its withholding, which no
        // payment to SAT may hold (E15); the void gives the application back (advance_balance counts posted invoices only).
        row.advanceId?.let { advanceId ->
            val advance = advances.lockAll(listOf(advanceId)).getValue(advanceId)
            // E18: the ISR to recover it added may already be applied by a later invoice; giving the application back would leave
            // the advance below 0 (advance_agrees), so that invoice is voided first.
            if (advances.balance(advanceId) - row.advanceIsr + row.advanceApplied < 0) {
                throw ApiException(
                    PayErrorCode.PAY_ADVANCE_IN_USE,
                    mapOf(
                        "advance" to advance.number,
                        // Slice 14c-1 part c: a live refund that returned the ISR to recover, else the later invoice that applied it.
                        "document" to (advances.liveRefund(advanceId) ?: advances.applyingInvoice(advanceId, except = id)),
                    ),
                )
            }
        }
        // E14 (slice 19a stage 2, BR-AST-013): the invoice's assets locked in id order, none with a live depreciation.
        assetIntake.ifAvailable?.checkVoid(id)
        InvoiceWithholdings.void(jdbc, id, session.userId, clock.instant()) // E15
        val voided = postings.voidFor(DocumentRef(DocumentType.SUPPLIER_INVOICE, id), reason, session.userId) // E6
        check(voided.size == 1) { "a recorded invoice has exactly one live entry (the database checks it at commit)" }
        // One instant for the exits' date and voided_at: the database compares them (supplier_invoice_stock_agrees).
        val instant = clock.instant()
        val today = instant.atZone(BusinessDate.ZONE).toLocalDate()
        val moved =
            stock.purchaseVoid(StockDocument(StockDocumentType.SUPPLIER_INVOICE, id, row.number), today, session.userId) +
                // Slice 16e-a (BR-PUR-024): a cost after the close takes its late costs back, refused if the stock moved since.
                (
                    if (row.lateCost) {
                        stock.lateCostVoid(StockDocument(StockDocumentType.SUPPLIER_INVOICE, id, row.number), today, session.userId)
                    } else {
                        emptyList()
                    }
                )
        if (moved.isNotEmpty()) {
            // E5: the first line of a product whose stock moved since.
            val productIds = moved.map { it.productId }.toSet()
            // A cost after the close has no product on its lines: the line is the first, the product the first moved.
            val line = lines(id).firstOrNull { it.productId in productIds }
            val code = moved.first { line == null || it.productId == line.productId }.code
            throw ApiException(PayErrorCode.PAY_STOCK_MOVED, mapOf("line" to (line?.lineNo ?: 1), "product" to code))
        }
        val now = instant.toSqlTimestamp()
        val updated =
            jdbc
                .sql(
                    "UPDATE supplier_invoice SET status = 'ANULADA', void_reason = :reason, voided_at = :now, voided_by = :user, " +
                        "updated_at = :now, updated_by = :user, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version AND status = 'CONTABILIZADA'",
                ).param("reason", reason)
                .param("now", now)
                .param("user", session.userId)
                .param("tenant", TenantContext.require())
                .param("id", id)
                .param("version", row.version)
                .update()
        check(updated == 1) { "the invoice was locked, so the conditional update must find it" }
        assetIntake.ifAvailable?.voided(id, reason, session.userId, instant) // BR-AST-013: its assets ANULADO
        val orderStatus =
            order?.let {
                // BR-PUR-004 as revised: from what the posted invoices still bill; with an authorised excess, another invoice may
                // still fill every line.
                val billing = orderBilling(jdbc, listOf(it.id)).getValue(it.id)
                val ordered = orderLines(it.id).values
                val status =
                    when {
                        billing.values.sumOf { b -> b.posted } == 0L -> OrderStatus.APROBADA
                        ordered.all { line -> (billing[line.lineNo]?.posted ?: 0) >= line.quantity } -> OrderStatus.FACTURADA
                        else -> OrderStatus.FACTURADA_PARCIAL
                    }
                setOrderStatus(it, status, session)
            }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "supplier_invoice.void",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("number" to row.number, "status" to row.status.name, "entry" to voided.single().number),
                after =
                    mapOf(
                        "number" to row.number,
                        "status" to InvoiceStatus.ANULADA.name,
                        "reason" to reason,
                        "reversal" to voided.single().reversalNumber,
                        "order" to order?.number,
                        "orderStatus" to orderStatus?.name,
                        "advanceReleased" to row.advanceApplied.takeIf { it > 0 },
                    ),
            ),
        )
        return get(id, session)
    }

    // ---- UC-PAY-012, UC-PAY-013, UC-PAY-015 (slice 12c) ----------------------------------------------------------------------------

    /**
     * UC-PAY-012: authorises a waiting invoice's differences, which posts it now (BR-PAY-022). Lock order: the invoice, the order,
     * the supplier, the products (`fixInventory`), the `CO` counter (the posting), the stock; the `CMP` number was taken at recording.
     * Every check of UC-PAY-003 that can have changed runs again under those locks.
     */
    @Transactional
    fun authorize(
        id: UUID,
        expectedVersion: Long,
        session: CurrentSession,
    ): SupplierInvoiceResponse {
        val row = waiting(id, expectedVersion, setOf(InvoiceStatus.PENDIENTE_AUTORIZACION))
        // E4 (BR-PAY-022): the recorder never authorises, whoever submitted the round; the engine bars the round's submitter.
        if (session.userId == row.createdBy) throw segregationOfDuties(StepKind.APPROVE, RoundRole.SUBMITTER)
        val order = row.purchaseOrderId?.let { checkNotNull(lockOrder(it)) { "a foreign key" } }
        // E9 (BR-PUR-010, user decision 2026-12-07): an order under revision is held; no invoice of it is authorised meanwhile.
        order?.let { pendingRevisionOf(jdbc, it.id) }?.let {
            throw ApiException(PayErrorCode.PAY_ORDER_UNDER_REVISION, mapOf("revision" to it))
        }
        val supplier = checkNotNull(suppliers.lock(row.supplierId)) { "a foreign key" }
        acceptSupplier(supplier, row.vatCredit, row.dteType) // E5
        val stored = lines(id)
        val compared = order?.let { compare(it.id, stored.map { line -> facts(line) }, except = id) }
        sameDifferences(row, compared) // E6
        val result = postWaiting(row, order, supplier, stored, compared, session, approve = true)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "supplier_invoice.authorize",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("number" to row.number, "status" to row.status.name),
                after =
                    mapOf(
                        "number" to row.number,
                        "status" to InvoiceStatus.CONTABILIZADA.name,
                        "entry" to result.entryNumber,
                        "stockDate" to result.stockDate.toString(),
                        "order" to order?.number,
                        "orderStatus" to result.orderStatus?.name,
                        "differences" to (compared?.differences?.size ?: 1),
                        "advanceApplied" to result.application?.applied,
                        "advanceIsr" to result.application?.isr?.takeIf { it > 0 },
                    ),
            ),
        )
        return get(id, session)
    }

    /** What posting a waiting invoice gave: its entry's number, its stock date and its order's new status. */
    private class PostedWaiting(
        val entryNumber: String,
        val stockDate: LocalDate,
        val orderStatus: OrderStatus?,
        /** Slice 14c-1 part b: the advance's application, null when the invoice applies none. */
        val application: Application?,
    )

    /**
     * UC-PAY-012 steps 4-9 and UC-PAY-014 A1: posts the locked waiting invoice [row], with every check of UC-PAY-003 that can have
     * changed run again under the locks taken (the invoice, its [order], the [supplier]). [approve]: the caller authorises, so the
     * round is approved and each line's excess written; a comparison that found no difference posts with its round left rejected
     * (BR-PAY-023).
     */
    private fun postWaiting(
        row: Row,
        order: OrderRow?,
        supplier: SupplierTerms,
        stored: List<StoredLine>,
        compared: Compared?,
        session: CurrentSession,
        approve: Boolean,
    ): PostedWaiting {
        val id = row.id
        // Slice 14c-1 part b (BR-PAY-032): the advance it names, locked after the supplier; applied when it posts (E10).
        val advance = row.advanceId?.let { advances.lockAll(listOf(it)).getValue(it) }
        // E5: the dimension values shared, as at recording (UC-PAY-003 step 5); one deactivated since refuses.
        val wanted = row.dimensions.mapNotNull { (kind, value) -> value?.let { kind to it } }
        val values = dimensions.findAll(wanted.associate { (kind, value) -> kind to listOf(value) }, forShare = true)
        wanted
            .mapNotNull { (kind, value) ->
                val ref = values[kind]?.get(value)
                when {
                    ref == null -> FieldErrorCode.REFERENCE_NOT_FOUND
                    !ref.active -> FieldErrorCode.REFERENCE_INACTIVE
                    else -> null
                }?.let { FieldError(DIMENSION_FIELD.getValue(kind), it) }
            }.takeIf { it.isNotEmpty() }
            ?.let { throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = it) }
        val found = products.find(stored.mapNotNull { it.productId }.distinct())
        stored.forEach { line ->
            val product = line.productId?.let { found[it] } ?: return@forEach
            if (!product.active) {
                throw ApiException(
                    GenericErrorCode.VALIDATION_FAILED,
                    fieldErrors = listOf(FieldError("lines[${line.lineNo - 1}].productId", FieldErrorCode.REFERENCE_INACTIVE)),
                ) // E5
            }
        }
        // E5 (BR-PAY-009): an asset or expense line's account may still be posted (a system role or a controlled account since).
        val lineAccounts = accounts.find(stored.mapNotNull { it.accountId }.distinct())
        val assetAccounts = accountChecks.assetAccountsOf(stored.map { it.kind to it.accountId }) // BR-AST-007 again (slice 19a stage 2)
        stored.forEach { line ->
            val accountId = line.accountId ?: return@forEach
            accountChecks.assetLineError(line.kind, accountId, lineAccounts, assetAccounts)?.let {
                throw ApiException(
                    GenericErrorCode.VALIDATION_FAILED,
                    fieldErrors = listOf(FieldError("lines[${line.lineNo - 1}].accountId", it)),
                )
            }
        }
        if (approve) approvals.approve(checkNotNull(row.roundId), session.userId) // E4: the engine's bar
        // BR-PAY-022: each line's excess over its order line's pending, written once while the invoice still waits; a comparison
        // that posts has none to write (UC-PAY-014).
        compared?.pending?.takeIf { approve }?.let { pending ->
            stored.forEach { line ->
                val excess = (line.quantity - (pending[checkNotNull(line.orderLineNo)] ?: 0)).coerceAtLeast(0)
                if (excess > 0) {
                    jdbc
                        .sql(
                            "UPDATE supplier_invoice_line SET authorized_excess = :excess " +
                                "WHERE tenant_id = :tenant AND invoice_id = :invoice AND line_no = :lineNo AND authorized_excess = 0",
                        ).param("excess", excess)
                        .param("tenant", TenantContext.require())
                        .param("invoice", id)
                        .param("lineNo", line.lineNo)
                        .update()
                }
            }
        }
        val postLines =
            stored.map {
                PostLine(
                    it.kind,
                    it.productId,
                    it.accountId,
                    it.description ?: it.productId?.let { p ->
                        found.getValue(p).name
                    },
                    it.base,
                    it.quantity,
                )
            }
        val application =
            advance?.let {
                application(
                    it,
                    supplier,
                    checkNotNull(row.dimensions[DimensionKind.BRANCH]),
                    row.purchaseOrderId,
                    row.invoiceDate,
                    row.total,
                    postLines,
                    row.isrMode,
                    row.isrBase,
                ) // E10
            }
        val prepared = preparePosting(postLines, row.total, row.vatTotal, row.idp, supplier, application) // E7
        val header =
            Header(
                row.invoiceDate,
                row.dteSeries,
                row.dteNumber,
                checkNotNull(row.dimensions[DimensionKind.BRANCH]),
                row.dimensions[DimensionKind.COST_CENTER],
                row.dimensions[DimensionKind.BUSINESS_LINE],
                row.dimensions[DimensionKind.PROJECT],
            )
        val entry = postEntry(id, row.number, header, prepared, supplier, session) // E8: the invoice date's month must be open
        val now = clock.instant()
        val stockDate = now.atZone(BusinessDate.ZONE).toLocalDate()
        posted(row, entry.id, stockDate, now, session, application)
        withholdApplication(id, row.supplierId, row.invoiceDate, row.isrBase, application, session) // BR-PAY-046
        createAssets(id, row.number, row.invoiceDate, postLines, session) // BR-AST-005 (slice 19a stage 2)
        val orderStatus = order?.let { setOrderStatus(it, checkNotNull(compared).statusIfPosted, session) }
        stockIn(id, row.number, header.branchId, stockDate, postLines, session)
        return PostedWaiting(entry.number, stockDate, orderStatus, application)
    }

    /**
     * UC-PAY-014: compares a rejected invoice with its order again (BR-PAY-023), under the order's lock: with no difference it
     * posts as an authorisation does, its round left rejected; with one, a new round opens, submitted by the person comparing, and
     * the invoice waits again. Since the user decision of 2026-12-07 a waiting invoice whose differences changed since its round
     * opened (an approved revision of its order among the causes) is compared the same way: its open round is withdrawn by the
     * person comparing (ADR-0017, amendment 5), then it posts or waits in a new round; one whose differences are unchanged still
     * waits for its authorisation (E2). Lock order: the invoice, the order, the supplier, then as UC-PAY-012.
     */
    @Transactional
    fun compareAgain(
        id: UUID,
        expectedVersion: Long,
        session: CurrentSession,
    ): SupplierInvoiceResponse {
        val row = waiting(id, expectedVersion, WAITING_STATUSES) // E2, E3
        val orderId =
            row.purchaseOrderId ?: throw when (row.status) {
                // E2: a waiting direct invoice's differences never change; it waits for their authorisation.
                InvoiceStatus.PENDIENTE_AUTORIZACION ->
                    ApiException(PayErrorCode.PAY_INVOICE_STATUS_INVALID, mapOf("status" to row.status.name))
                else -> ApiException(PayErrorCode.PAY_INVOICE_WITHOUT_ORDER) // E5
            }
        val order = checkNotNull(lockOrder(orderId)) { "a foreign key" }
        // E4 (BR-PUR-010): the order's pending revision is decided first.
        pendingRevisionOf(jdbc, orderId)?.let { throw ApiException(PayErrorCode.PAY_ORDER_UNDER_REVISION, mapOf("revision" to it)) }
        val supplier = checkNotNull(suppliers.lock(row.supplierId)) { "a foreign key" }
        val stored = lines(id)
        val compared = compare(order.id, stored.map { line -> facts(line) }, except = id)
        if (row.status == InvoiceStatus.PENDIENTE_AUTORIZACION) {
            // E2 (BR-PAY-023): its differences unchanged since its round opened, it still waits for their authorisation.
            if (fingerprintOf(compared.differences) == row.differencesFingerprint) {
                throw ApiException(PayErrorCode.PAY_INVOICE_STATUS_INVALID, mapOf("status" to row.status.name))
            }
            // A2: its open round ends, withdrawn by the person comparing, before it posts or a new round opens.
            approvals.withdraw(checkNotNull(row.roundId), session.userId)
        }
        if (compared.differences.isNotEmpty()) {
            // A2: a new round, submitted by the person comparing; the recorder stays barred from authorising it (BR-PAY-022).
            val round = approvals.submit(Subject(SubjectType.SUPPLIER_INVOICE, id), session.userId)
            transition(
                row,
                InvoiceStatus.PENDIENTE_AUTORIZACION,
                mapOf("current_round_id" to round.id, "differences_fingerprint" to fingerprintOf(compared.differences)),
                session,
            )
            audit.write(
                AuditEvent(
                    actor = AuditActor.User(session.userId),
                    action = "supplier_invoice.compare",
                    entityType = ENTITY,
                    entityId = id,
                    before = mapOf("number" to row.number, "status" to row.status.name),
                    after =
                        mapOf(
                            "number" to row.number,
                            "status" to InvoiceStatus.PENDIENTE_AUTORIZACION.name,
                            "order" to order.number,
                            "differences" to compared.differences.size,
                        ),
                ),
            )
            return get(id, session)
        }
        acceptSupplier(supplier, row.vatCredit, row.dteType) // E6
        val result = postWaiting(row, order, supplier, stored, compared, session, approve = false) // E6
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "supplier_invoice.compare",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("number" to row.number, "status" to row.status.name),
                after =
                    mapOf(
                        "number" to row.number,
                        "status" to InvoiceStatus.CONTABILIZADA.name,
                        "entry" to result.entryNumber,
                        "stockDate" to result.stockDate.toString(),
                        "order" to order.number,
                        "orderStatus" to result.orderStatus?.name,
                        "advanceApplied" to result.application?.applied,
                        "advanceIsr" to result.application?.isr?.takeIf { it > 0 },
                    ),
            ),
        )
        return get(id, session)
    }

    /** UC-PAY-013: rejects a waiting invoice's differences with [reason]; it waits for its order's revision (BR-PAY-022, the revision of stage 4). */
    @Transactional
    fun rejectDifference(
        id: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): SupplierInvoiceResponse {
        val row = waiting(id, expectedVersion, setOf(InvoiceStatus.PENDIENTE_AUTORIZACION))
        if (session.userId == row.createdBy) throw segregationOfDuties(StepKind.REJECT, RoundRole.SUBMITTER) // E4
        val order = row.purchaseOrderId?.let { checkNotNull(lockOrder(it)) { "a foreign key" } }
        val compared = order?.let { compare(it.id, lines(id).map { line -> facts(line) }, except = id) }
        sameDifferences(row, compared) // E6
        approvals.reject(checkNotNull(row.roundId), session.userId, reason) // E4: the engine's bar
        transition(row, InvoiceStatus.DIFERENCIA_RECHAZADA, emptyMap(), session)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "supplier_invoice.reject_difference",
                entityType = ENTITY,
                entityId = id,
                severity = AuditSeverity.WARNING,
                before = mapOf("number" to row.number, "status" to row.status.name),
                after = mapOf("number" to row.number, "status" to InvoiceStatus.DIFERENCIA_RECHAZADA.name, "reason" to reason),
            ),
        )
        return get(id, session)
    }

    /**
     * UC-PAY-015: discards a waiting invoice with [reason] (BR-PAY-023): it keeps its number, frees its DTE and posts nothing. Its
     * open round is withdrawn by the discarder (the invoice's guard checks it); a rejected invoice's round is already closed.
     */
    @Transactional
    fun discard(
        id: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): SupplierInvoiceResponse {
        requirePost(session)
        val row = waiting(id, expectedVersion, setOf(InvoiceStatus.PENDIENTE_AUTORIZACION, InvoiceStatus.DIFERENCIA_RECHAZADA))
        row.purchaseOrderId?.let { checkNotNull(lockOrder(it)) { "a foreign key" } }
        // BR-PAY-023: a waiting invoice's open round ends with it (ADR-0017, amendment 5: withdrawn); a rejected one's is closed.
        if (row.status == InvoiceStatus.PENDIENTE_AUTORIZACION) approvals.withdraw(checkNotNull(row.roundId), session.userId)
        val now = clock.instant().toSqlTimestamp()
        transition(
            row,
            InvoiceStatus.DESCARTADA,
            mapOf("discard_reason" to reason, "discarded_at" to now, "discarded_by" to session.userId),
            session,
        )
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "supplier_invoice.discard",
                entityType = ENTITY,
                entityId = id,
                severity = AuditSeverity.WARNING,
                before = mapOf("number" to row.number, "status" to row.status.name),
                after = mapOf("number" to row.number, "status" to InvoiceStatus.DESCARTADA.name, "reason" to reason),
            ),
        )
        return get(id, session)
    }

    /** The invoice [id] locked, in one of [statuses] (E3) at [expectedVersion] (E9); 404 when it is not the tenant's (E2). */
    private fun waiting(
        id: UUID,
        expectedVersion: Long,
        statuses: Set<InvoiceStatus>,
    ): Row {
        val row = find(id, lock = true) ?: throw notFound()
        if (row.status !in statuses) throw ApiException(PayErrorCode.PAY_INVOICE_STATUS_INVALID, mapOf("status" to row.status.name))
        if (row.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to row.version))
        return row
    }

    /** E6 (BR-PAY-022): the differences now are those the round was opened on; a direct invoice waits for its open orders only. */
    private fun sameDifferences(
        row: Row,
        compared: Compared?,
    ) {
        val now = compared?.differences ?: listOf(OPEN_ORDER_DIFFERENCE)
        if (fingerprintOf(now) != row.differencesFingerprint) throw ApiException(PayErrorCode.PAY_DIFFERENCES_CHANGED)
    }

    /** The waiting invoice posted (the guard checks who and the round): its entry, stock date and who posted it. */
    private fun posted(
        row: Row,
        entryId: UUID,
        stockDate: LocalDate,
        now: Instant,
        session: CurrentSession,
        application: Application?,
    ) = transition(
        row,
        InvoiceStatus.CONTABILIZADA,
        mapOf(
            "entry_id" to entryId,
            "stock_date" to stockDate,
            "posted_at" to now.toSqlTimestamp(),
            "posted_by" to session.userId,
            // BR-PAY-032 (slice 14c-1 part b): the application, written when the invoice posts.
            "advance_applied" to (application?.applied ?: 0L),
            "advance_isr" to (application?.isr ?: 0L),
        ),
        session,
    )

    /** One conditional update of a locked invoice from its status to [status], with [columns] (names of this class's own). */
    private fun transition(
        row: Row,
        status: InvoiceStatus,
        columns: Map<String, Any?>,
        session: CurrentSession,
    ) {
        val set = columns.keys.joinToString("") { "$it = :$it, " }
        val updated =
            jdbc
                .sql(
                    "UPDATE supplier_invoice SET status = :status, $set" +
                        "updated_at = :now, updated_by = :user, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version AND status = :from",
                ).params(
                    columns +
                        mapOf(
                            "status" to status.name,
                            "now" to clock.instant().toSqlTimestamp(),
                            "user" to session.userId,
                            "tenant" to TenantContext.require(),
                            "id" to row.id,
                            "version" to row.version,
                            "from" to row.status.name,
                        ),
                ).update()
        check(updated == 1) { "the invoice was locked, so the conditional update must find it" }
    }

    // ---- the comparison (BR-PUR-009) ----------------------------------------------------------------------------------------------

    /** A line as the comparison reads it: its number, its order line, its price per presentation, its factor and base quantity. */
    private class Facts(
        val lineNo: Int,
        val orderLineNo: Int,
        val unitPrice: Long,
        val factor: Int,
        val baseQuantity: Long,
    )

    private fun facts(
        lineNo: Int,
        line: InvoiceLineCommand,
    ) = Facts(lineNo, checkNotNull(line.orderLineNo), line.unitPrice, line.factor, line.baseQuantity)

    private fun facts(line: StoredLine) = Facts(line.lineNo, checkNotNull(line.orderLineNo), line.unitPrice, line.factor, line.quantity)

    /** The differences, each order line's pending before this invoice, and the order's status once this invoice posts. */
    private class Compared(
        val differences: List<InvoiceDifference>,
        val pending: Map<Int, Long>,
        val statusIfPosted: OrderStatus,
    )

    /**
     * BR-PUR-009 under the order's lock: the price per base unit by cross-multiplication (exact, no tolerance), and the base quantity
     * against the order line's pending (its quantity and authorised excess less what posted invoices bill and other waiting ones
     * hold; [except] is the invoice itself once it waits).
     */
    private fun compare(
        orderId: UUID,
        lines: List<Facts>,
        except: UUID?,
    ): Compared {
        val ordered = orderLines(orderId)
        val billing = orderBilling(jdbc, listOf(orderId), except).getValue(orderId)
        val pending = ordered.mapValues { (no, line) -> (billing[no] ?: LineBilling()).pendingOf(line.quantity) }
        val differences =
            lines.flatMap { line ->
                val order = ordered.getValue(line.orderLineNo)
                listOfNotNull(
                    InvoiceDifference(
                        kind = DifferenceKind.PRICE,
                        lineNo = line.lineNo,
                        orderLineNo = line.orderLineNo,
                        orderedUnitPrice = order.unitPrice,
                        orderedFactor = order.factor,
                        invoicedUnitPrice = line.unitPrice,
                        invoicedFactor = line.factor,
                        pending = null,
                        invoiced = null,
                    ).takeIf {
                        line.unitPrice.toBigInteger() * order.factor.toBigInteger() !=
                            order.unitPrice.toBigInteger() * line.factor.toBigInteger()
                    },
                    InvoiceDifference(
                        kind = DifferenceKind.QUANTITY,
                        lineNo = line.lineNo,
                        orderLineNo = line.orderLineNo,
                        orderedUnitPrice = null,
                        orderedFactor = null,
                        invoicedUnitPrice = null,
                        invoicedFactor = null,
                        pending = pending.getValue(line.orderLineNo),
                        invoiced = line.baseQuantity,
                    ).takeIf { line.baseQuantity > pending.getValue(line.orderLineNo) },
                )
            }
        val after = lines.associate { it.orderLineNo to it.baseQuantity }
        val complete = ordered.values.all { (billing[it.lineNo]?.posted ?: 0) + (after[it.lineNo] ?: 0) >= it.quantity }
        return Compared(differences, pending, if (complete) OrderStatus.FACTURADA else OrderStatus.FACTURADA_PARCIAL)
    }

    /** BR-PAY-022: the fingerprint of [differences], kept when a round opens and compared at its decision. */
    private fun fingerprintOf(differences: List<InvoiceDifference>): String {
        val text =
            differences.joinToString("\n") {
                listOf(
                    it.kind,
                    it.lineNo,
                    it.orderLineNo,
                    it.orderedUnitPrice,
                    it.orderedFactor,
                    it.invoicedUnitPrice,
                    it.invoicedFactor,
                    it.pending,
                    it.invoiced,
                ).joinToString("|")
            }
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8)))
    }

    /**
     * Whether the supplier has an order open for invoicing with a line still pending (UC-INT-005, the 12c list's decision 1): the
     * orders UC-INT-003's analysis offers (`ReceivedDtes.openOrders`, the issue `OPEN_ORDERS`), by the same sums (BR-PUR-004 as
     * revised), read under the supplier's lock.
     */
    private fun hasOpenOrders(supplierId: UUID): Boolean =
        jdbc
            .sql(
                "SELECT EXISTS (SELECT 1 FROM purchase_order o JOIN purchase_order_line l ON l.tenant_id = o.tenant_id " +
                    "AND l.order_id = o.id WHERE o.tenant_id = :tenant AND o.supplier_id = :supplier " +
                    "AND o.status IN ('APROBADA', 'FACTURADA_PARCIAL') AND l.quantity > coalesce((SELECT sum(il.quantity - " +
                    "il.authorized_excess) FROM supplier_invoice_line il JOIN supplier_invoice i ON i.tenant_id = il.tenant_id " +
                    "AND i.id = il.invoice_id AND i.status IN ('CONTABILIZADA', 'PENDIENTE_AUTORIZACION', 'DIFERENCIA_RECHAZADA') " +
                    "WHERE il.tenant_id = l.tenant_id AND il.purchase_order_id = l.order_id AND il.order_line_no = l.line_no), 0))",
            ).param("tenant", TenantContext.require())
            .param("supplier", supplierId)
            .query(Boolean::class.java)
            .single()

    // ---- helpers ------------------------------------------------------------------------------------------------------------------

    /** The assets module (fail closed: an asset line is never posted without it, `FixedAssetIntake`). */
    private fun assetIntake(): FixedAssetIntake =
        checkNotNull(assetIntake.ifAvailable) { "no FixedAssetIntake is wired: an ACTIVO_FIJO line needs the assets module" }

    /** BR-AST-005: the pending assets of the posted invoice's `ACTIVO_FIJO` lines, after its lines are written. */
    private fun createAssets(
        id: UUID,
        number: String,
        invoiceDate: LocalDate,
        lines: List<PostLine>,
        session: CurrentSession,
    ) {
        val assetLines =
            lines.mapIndexedNotNull { index, line ->
                if (line.kind != LineKind.ACTIVO_FIJO) return@mapIndexedNotNull null
                AssetInvoiceLine(
                    lineNo = index + 1,
                    accountId = checkNotNull(line.accountId),
                    description = checkNotNull(line.description),
                    units = (line.baseQuantity / ONE).toInt(),
                    base = line.base,
                )
            }
        if (assetLines.isNotEmpty()) assetIntake().created(AssetInvoice(id, number, invoiceDate, assetLines), session.userId)
    }

    /**
     * UC-PAY-003 as revised (slice 16c, BR-PUR-022): an import document's file is the supplier's, open and in US dollars, held
     * `FOR SHARE` after the supplier and the rate (so its cancel, its DUCA's void and a change of its lines wait for this invoice, and
     * the database's `supplier_invoice_import_agrees` proves it again); merchandise is recorded once the file's DUCA fixed its rate
     * (a-64 a) and names products of the file's lines.
     */
    private fun checkImportFile(
        command: InvoiceCommand,
        supplier: SupplierTerms,
        errors: MutableList<FieldError>,
    ): Boolean {
        val fileId = command.importFileId ?: return false
        val file =
            jdbc
                .sql(
                    "SELECT number, supplier_id, status, rate, branch_id FROM import_file WHERE tenant_id = :tenant AND id = :id FOR SHARE",
                ).param("tenant", TenantContext.require())
                .param("id", fileId)
                .query { rs, _ ->
                    arrayOf<Any?>(
                        rs.getString("number"),
                        rs.getObject("supplier_id", UUID::class.java),
                        rs.getString("status"),
                        rs.getBigDecimal("rate"),
                        rs.getObject("branch_id", UUID::class.java),
                    )
                }.optional()
                .orElse(null)
        if (file == null) {
            errors += FieldError(IMPORT_FILE_ID, FieldErrorCode.REFERENCE_NOT_FOUND)
            return false
        }
        // A US dollar document is the file's own supplier's; a quetzal one (slice 16f-b, BR-PUR-025) is a local supplier's cost on
        // an open file (acceptSupplier already refused any other), never a cost after the close.
        val local = command.currency != USD
        if (if (local) file[1] == supplier.id else file[1] != supplier.id) {
            errors += FieldError(IMPORT_FILE_ID, FieldErrorCode.REFERENCE_NOT_ALLOWED)
            return false
        }
        if (local && file[2] != "ABIERTO") {
            throw ApiException(PurErrorCode.PUR_IMPORT_STATUS_INVALID, mapOf("status" to file[2], "file" to file[0]))
        }
        // Slice 16e-a (BR-PUR-024, a-65 b): a closed file takes a cost document, never merchandise, at the file's branch; the close is
        // not changed (c-37 a), the document's own entry splits the cost between the stock left and the cost of sales.
        if (file[2] == "CERRADO" && command.lines.none { it.rubro == RUBRO_MERCHANDISE }) {
            if (command.branchId != file[4]) errors += FieldError(BRANCH_ID, FieldErrorCode.REFERENCE_NOT_ALLOWED)
            return true
        }
        if (file[2] != "ABIERTO") {
            throw ApiException(PurErrorCode.PUR_IMPORT_STATUS_INVALID, mapOf("status" to file[2], "file" to file[0]))
        }
        val merchandise = command.lines.withIndex().filter { it.value.rubro == RUBRO_MERCHANDISE }
        if (merchandise.isNotEmpty() && file[3] == null) {
            throw ApiException(PurErrorCode.PUR_IMPORT_RATE_MISSING, mapOf("file" to file[0]))
        }
        if (merchandise.isNotEmpty()) {
            val inFile =
                jdbc
                    .sql("SELECT product_id FROM import_file_line WHERE tenant_id = :tenant AND file_id = :file")
                    .param("tenant", TenantContext.require())
                    .param("file", fileId)
                    .query(UUID::class.java)
                    .list()
                    .toSet()
            merchandise.forEach { (index, line) ->
                if (line.productId !in inFile) errors += FieldError("lines[$index].productId", FieldErrorCode.REFERENCE_NOT_ALLOWED)
            }
        }
        return false
    }

    /** One row of a cost after the close's split: a line of the file, its share, the stock in hand and the part that stock holds. */
    private class LateRow(
        val lineNo: Int,
        val productId: UUID,
        val share: Long,
        val onHand: Long,
        val stockPart: Long,
    ) {
        val soldPart: Long get() = share - stockPart
    }

    /** BR-PUR-024: the split, the products' accounts and the account of the cost of sales (null when nothing was sold). */
    private class LatePlan(
        val rows: List<LateRow>,
        val items: Map<UUID, com.bbacore.inventory.api.ItemPostingAccounts>,
        val costAccount: UUID?,
    ) {
        val soldTotal: Long get() = rows.sumOf { it.soldPart }
    }

    /**
     * BR-PUR-024 (a-65 b, slice 16e-a): the cost of a document after the close, [costs] cents, spread over the closed file's lines by
     * each line's base as BR-PUR-020 does, then each share split between the stock still on hand at [branchId] (the lesser of the
     * quantity in stock and the quantity the close brought, over that quantity, half up) and the cost of sales (the rest). The
     * products are locked in id order and the stock read under those locks, before the entry posts; the database proves it again
     * (`import_late_cost_guard`, `import_late_cost_agrees`).
     */
    private fun lateCostPlan(
        fileId: UUID,
        branchId: UUID,
        costs: Long,
    ): LatePlan {
        class FileLine(
            val lineNo: Int,
            val productId: UUID,
            val quantity: Long,
            val base: Long,
        )
        val lines =
            jdbc
                .sql(
                    "SELECT line_no, product_id, quantity, base_gtq FROM import_file_line " +
                        "WHERE tenant_id = :tenant AND file_id = :file AND base_gtq IS NOT NULL ORDER BY line_no",
                ).param("tenant", TenantContext.require())
                .param("file", fileId)
                .query { rs, _ ->
                    FileLine(
                        rs.getInt("line_no"),
                        rs.getObject("product_id", UUID::class.java),
                        rs.getLong("quantity"),
                        rs.getLong("base_gtq"),
                    )
                }.list()
        check(lines.isNotEmpty()) { "a closed file has its lines allocated" }
        val ids = lines.map { it.productId }
        val onHand = stock.onHand(branchId, ids)
        val items = itemAccounts.posting(ids, null)
        val shares = ImportControlPanel.allocate(lines.map { it.base }, costs)
        val rows =
            lines.mapIndexed { index, line ->
                val share = shares[index]
                val held = onHand.getValue(line.productId)
                val counted = java.math.BigInteger.valueOf(minOf(held, line.quantity))
                val twice = java.math.BigInteger.valueOf(2)
                val stockPart =
                    (twice * java.math.BigInteger.valueOf(share) * counted + java.math.BigInteger.valueOf(line.quantity))
                        .divide(twice * java.math.BigInteger.valueOf(line.quantity))
                        .toLong()
                LateRow(line.lineNo, line.productId, share, held, stockPart)
            }
        if (rows.any { it.stockPart > 0 && items[it.productId]?.inventoryAccountId == null }) {
            throw ApiException(PayErrorCode.PAY_SYSTEM_ACCOUNT_MISSING, mapOf("role" to ROLE_INVENTORY)) // E11
        }
        val costAccount = if (rows.sumOf { it.soldPart } > 0) roleAccount(ROLE_COST_OF_SALES) else null
        // The entry holds 500 lines at most: a debit per product with a part in stock, one for the sold part, the payables' credit.
        if (rows.count { it.stockPart > 0 } + (if (costAccount != null) 1 else 0) + 1 > MAX_ENTRY_LINES) {
            throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors = listOf(FieldError(IMPORT_FILE_ID, FieldErrorCode.OUT_OF_RANGE, mapOf("max" to MAX_ENTRY_LINES - 2))),
            )
        }
        return LatePlan(rows, items, costAccount)
    }

    private fun insertLateSplit(
        invoiceId: UUID,
        fileId: UUID,
        plan: LatePlan,
        session: CurrentSession,
    ) {
        val now = clock.instant().toSqlTimestamp()
        plan.rows.forEach { row ->
            jdbc
                .sql(
                    "INSERT INTO import_late_cost (tenant_id, invoice_id, file_id, line_no, product_id, share, on_hand, stock_part, " +
                        "sold_part, created_at, created_by) VALUES (:tenant, :invoice, :file, :lineNo, :product, :share, :onHand, " +
                        ":stockPart, :soldPart, :now, :user)",
                ).params(
                    mapOf(
                        "tenant" to TenantContext.require(),
                        "invoice" to invoiceId,
                        "file" to fileId,
                        "lineNo" to row.lineNo,
                        "product" to row.productId,
                        "share" to row.share,
                        "onHand" to row.onHand,
                        "stockPart" to row.stockPart,
                        "soldPart" to row.soldPart,
                        "now" to now,
                        "user" to session.userId,
                    ),
                ).update()
        }
    }

    private fun roleAccount(role: String): UUID =
        systemAccounts.accountFor(role) ?: throw ApiException(PayErrorCode.PAY_SYSTEM_ACCOUNT_MISSING, mapOf("role" to role)) // E11

    /**
     * Step 7 (BR-PUR-005): the order is the supplier's and open (E7), and each line names one of its lines once with its kind and
     * product (E3). Whether it differs from the order is [compare]'s (BR-PUR-009, slice 12c), no longer a refusal.
     */
    private fun validateOrder(
        order: OrderRow,
        supplier: SupplierTerms,
        lines: List<InvoiceLineCommand>,
    ) {
        if (order.supplierId != supplier.id) {
            throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors = listOf(FieldError(PURCHASE_ORDER_ID, FieldErrorCode.REFERENCE_NOT_ALLOWED)),
            )
        }
        if (order.status != OrderStatus.APROBADA && order.status != OrderStatus.FACTURADA_PARCIAL) {
            throw ApiException(PayErrorCode.PAY_ORDER_NOT_OPEN, mapOf("status" to order.status.name)) // E7
        }
        // E20 (BR-PUR-010): an order with a pending revision takes no new invoice; read under the order's lock.
        pendingRevisionOf(jdbc, order.id)?.let { throw ApiException(PayErrorCode.PAY_ORDER_UNDER_REVISION, mapOf("revision" to it)) }
        val orderLines = orderLines(order.id)
        val errors = mutableListOf<FieldError>()
        val seen = mutableSetOf<Int>()
        lines.forEachIndexed { index, line ->
            val no = checkNotNull(line.orderLineNo) { "the controller requires it on an order's invoice" }
            val ordered = orderLines[no]
            when {
                ordered == null -> errors += FieldError("lines[$index].orderLineNo", FieldErrorCode.REFERENCE_NOT_FOUND)
                !seen.add(no) -> errors += FieldError("lines[$index].orderLineNo", FieldErrorCode.NOT_UNIQUE)
                ordered.kind != line.kind ->
                    errors +=
                        FieldError("lines[$index].kind", FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to listOf(ordered.kind.name)))
                ordered.productId != line.productId ->
                    errors +=
                        FieldError(
                            "lines[$index].productId",
                            FieldErrorCode.NOT_ALLOWED_VALUE,
                            mapOf("allowed" to listOf(ordered.productId?.toString())),
                        )
            }
        }
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors) // E3
    }

    private fun lockOrder(id: UUID): OrderRow? =
        jdbc
            .sql(
                "SELECT id, number, status, supplier_id, version FROM purchase_order WHERE tenant_id = :tenant AND id = :id " +
                    "FOR NO KEY UPDATE",
            ).param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ ->
                OrderRow(
                    rs.getObject("id", UUID::class.java),
                    rs.getString("number"),
                    OrderStatus.valueOf(rs.getString("status")),
                    rs.getObject("supplier_id", UUID::class.java),
                    rs.getLong("version"),
                )
            }.optional()
            .orElse(null)

    private fun orderLines(orderId: UUID): Map<Int, OrderLine> =
        jdbc
            .sql(
                "SELECT line_no, kind, product_id, quantity, unit_price, factor FROM purchase_order_line " +
                    "WHERE tenant_id = :tenant AND order_id = :order ORDER BY line_no",
            ).param("tenant", TenantContext.require())
            .param("order", orderId)
            .query { rs, _ ->
                OrderLine(
                    rs.getInt("line_no"),
                    LineKind.valueOf(rs.getString("kind")),
                    rs.getObject("product_id", UUID::class.java),
                    rs.getLong("quantity"),
                    rs.getLong("unit_price"),
                    rs.getInt("factor"),
                )
            }.list()
            .associateBy { it.lineNo }

    /** The order's status from its invoices, the version one higher (BR-PUR-004); the order was locked first. */
    private fun setOrderStatus(
        order: OrderRow,
        status: OrderStatus,
        session: CurrentSession,
    ): OrderStatus {
        val updated =
            jdbc
                .sql(
                    "UPDATE purchase_order SET status = :status, updated_at = :now, updated_by = :user, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version",
                ).param("status", status.name)
                .param("now", clock.instant().toSqlTimestamp())
                .param("user", session.userId)
                .param("tenant", TenantContext.require())
                .param("id", order.id)
                .param("version", order.version)
                .update()
        check(updated == 1) { "the order was locked, so the conditional update must find it" }
        return status
    }

    /** BR-PAY-002 as revised: the number of a live (not voided, not discarded) invoice of [supplierId] with the DTE series and number, ignoring case. */
    private fun duplicateOf(
        supplierId: UUID,
        series: String,
        number: String,
    ): String? =
        jdbc
            .sql(
                "SELECT number FROM supplier_invoice WHERE tenant_id = :tenant AND supplier_id = :supplier AND dte_series_key = :series " +
                    "AND dte_number_key = :number AND status NOT IN ('ANULADA', 'DESCARTADA')",
            ).param("tenant", TenantContext.require())
            .param("supplier", supplierId)
            .param("series", series.uppercase(Locale.ROOT))
            .param("number", number.uppercase(Locale.ROOT))
            .query(String::class.java)
            .optional()
            .orElse(null)

    /**
     * BR-PAY-002 as widened (2026-11-28): the number of the company's live invoice, of any supplier, that carries [authorization]
     * (`supplier_invoice_dte_authorization_uq`, partial on the literal `status NOT IN ('ANULADA', 'DESCARTADA')`).
     */
    private fun liveWithAuthorization(authorization: UUID): String? =
        jdbc
            .sql(
                "SELECT number FROM supplier_invoice WHERE tenant_id = :tenant AND dte_authorization = :authorization " +
                    "AND status NOT IN ('ANULADA', 'DESCARTADA')",
            ).param("tenant", TenantContext.require())
            .param("authorization", authorization)
            .query(String::class.java)
            .optional()
            .orElse(null)

    private fun balanceOf(supplierId: UUID): Long = storedBalance(jdbc, supplierId)

    private fun notFound() = ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun find(
        id: UUID,
        lock: Boolean,
    ): Row? =
        jdbc
            .sql("SELECT $COLUMNS FROM supplier_invoice WHERE tenant_id = :tenant AND id = :id" + if (lock) " FOR NO KEY UPDATE" else "")
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> row(rs) }
            .optional()
            .orElse(null)

    private fun lines(invoiceId: UUID): List<StoredLine> =
        jdbc
            .sql(
                "SELECT line_no, kind, order_line_no, product_id, description, account_id, quantity, unit_price, amount, base, vat, " +
                    "presentation, factor, presentation_quantity, authorized_excess, rubro, currency, rate, amount_foreign " +
                    "FROM supplier_invoice_line WHERE tenant_id = :tenant AND invoice_id = :invoice ORDER BY line_no",
            ).param("tenant", TenantContext.require())
            .param("invoice", invoiceId)
            .query { rs, _ ->
                StoredLine(
                    lineNo = rs.getInt("line_no"),
                    kind = LineKind.valueOf(rs.getString("kind")),
                    orderLineNo = rs.getObject("order_line_no", Integer::class.java)?.toInt(),
                    productId = rs.getObject("product_id", UUID::class.java),
                    description = rs.getString("description"),
                    accountId = rs.getObject("account_id", UUID::class.java),
                    quantity = rs.getLong("quantity"),
                    unitPrice = rs.getLong("unit_price"),
                    amount = rs.getLong("amount"),
                    base = rs.getLong("base"),
                    vat = rs.getLong("vat"),
                    presentation = rs.getString("presentation"),
                    factor = rs.getInt("factor"),
                    presentationQuantity = rs.getLong("presentation_quantity"),
                    authorizedExcess = rs.getLong("authorized_excess"),
                    rubro = rs.getString("rubro"),
                    currency = rs.getString("currency"),
                    rate = rs.getBigDecimal("rate"),
                    amountForeign = rs.getObject("amount_foreign", java.lang.Long::class.java)?.toLong(),
                )
            }.list()

    private fun row(rs: ResultSet): Row =
        Row(
            id = rs.getObject("id", UUID::class.java),
            number = rs.getString("number"),
            status = InvoiceStatus.valueOf(rs.getString("status")),
            supplierId = rs.getObject("supplier_id", UUID::class.java),
            supplierNit = rs.getString("supplier_nit"),
            supplierName = rs.getString("supplier_name"),
            dteType = InvoiceDteType.valueOf(rs.getString("dte_type")),
            dteTypeInferred = rs.getBoolean("dte_type_inferred"),
            dteSeries = rs.getString("dte_series"),
            dteNumber = rs.getString("dte_number"),
            dteAuthorization = rs.getObject("dte_authorization", UUID::class.java),
            invoiceDate = rs.getObject("invoice_date", LocalDate::class.java),
            dueDate = rs.getObject("due_date", LocalDate::class.java),
            stockDate = rs.getObject("stock_date", LocalDate::class.java),
            dimensions = DIMENSION_COLUMN.mapValues { (_, column) -> rs.getObject(column, UUID::class.java) },
            purchaseOrderId = rs.getObject("purchase_order_id", UUID::class.java),
            vatCredit = rs.getBoolean("vat_credit"),
            vatRateBp = rs.getInt("vat_rate_bp"),
            currency = rs.getString("currency"),
            rate = rs.getBigDecimal("rate"),
            rateDate = rs.getObject("rate_date", LocalDate::class.java),
            importFileId = rs.getObject("import_file_id", UUID::class.java),
            lateCost = rs.getBoolean("late_cost"),
            total = rs.getLong("total"),
            baseTotal = rs.getLong("base_total"),
            vatTotal = rs.getLong("vat_total"),
            idp = rs.getLong("idp"),
            lineCount = rs.getInt("line_count"),
            notes = rs.getString("notes"),
            isrMode = rs.getString("isr_mode"),
            isrBase = rs.getObject("isr_base", java.lang.Long::class.java)?.toLong(),
            entryId = rs.getObject("entry_id", UUID::class.java),
            voidReason = rs.getString("void_reason"),
            voidedAt = rs.instantOrNull("voided_at"),
            voidedBy = rs.getObject("voided_by", UUID::class.java),
            roundId = rs.getObject("current_round_id", UUID::class.java),
            differencesFingerprint = rs.getString("differences_fingerprint"),
            postedAt = rs.instantOrNull("posted_at"),
            postedBy = rs.getObject("posted_by", UUID::class.java),
            discardReason = rs.getString("discard_reason"),
            discardedAt = rs.instantOrNull("discarded_at"),
            discardedBy = rs.getObject("discarded_by", UUID::class.java),
            supportFileId = rs.getObject("support_file_id", UUID::class.java),
            supportReviewedAt = rs.instantOrNull("support_reviewed_at"),
            supportReviewedBy = rs.getObject("support_reviewed_by", UUID::class.java),
            advanceId = rs.getObject("advance_id", UUID::class.java),
            independentOfAdvance = rs.getObject("independent_of_advance", java.lang.Boolean::class.java)?.booleanValue(),
            advanceApplied = rs.getLong("advance_applied"),
            advanceIsr = rs.getLong("advance_isr"),
            creditApplied = rs.getLong("credit_applied"),
            version = rs.getLong("version"),
            createdAt = checkNotNull(rs.instantOrNull("created_at")),
            createdBy = rs.getObject("created_by", UUID::class.java),
            updatedAt = checkNotNull(rs.instantOrNull("updated_at")),
            updatedBy = rs.getObject("updated_by", UUID::class.java),
        )

    /** One invoice with its lines (UC-PAY-002; also the answer of every write). */
    private fun detail(
        row: Row,
        session: CurrentSession,
        isrDate: LocalDate? = null,
    ): SupplierInvoiceResponse {
        val stored = lines(row.id)
        val found = products.find(stored.mapNotNull { it.productId }.distinct())
        // Each invoice line is its entry's line of the same number (BR-PAY-012), so the account an INVENTARIO line debits is there;
        // a waiting invoice has no entry yet, and its INVENTARIO lines no account.
        val entryLines = row.entryId?.let { entry -> postings.lines(entry).associateBy { it.lineNo } } ?: emptyMap()
        val accountIds = stored.map { it.accountId ?: entryLines[it.lineNo]?.accountId }
        val waits = row.status == InvoiceStatus.PENDIENTE_AUTORIZACION || row.status == InvoiceStatus.DIFERENCIA_RECHAZADA
        // BR-PUR-009: a waiting invoice's differences with its order as it stands now (no lock: a read).
        val differences =
            if (!waits) {
                null
            } else {
                row.purchaseOrderId?.let { order -> compare(order, stored.map { facts(it) }, except = row.id).differences }
                    ?: listOf(OPEN_ORDER_DIFFERENCE)
            }
        val history = approvals.history(Subject(SubjectType.SUPPLIER_INVOICE, row.id))
        val names = actors.namesOf(history.flatMap { round -> round.steps.map { it.actorId } }.toSet())
        val named = accounts.find(accountIds.filterNotNull().distinct())
        val cells = cellsOf(row, stored, entryLines)
        return responses(listOf(row), session, isrDate).single().copy(
            lines =
                stored.mapIndexed { index, line ->
                    InvoiceLineView(
                        lineNo = line.lineNo,
                        kind = line.kind,
                        orderLineNo = line.orderLineNo,
                        product =
                            line.productId
                                ?.let {
                                    found.getValue(
                                        it,
                                    )
                                }?.let { InvoiceProductRef(it.id, it.code, it.name, it.unit, it.active) },
                        description = line.description,
                        account = accountIds[index]?.let { named[it] }?.let { InvoiceAccountRef(it.id, it.code, it.name) },
                        cell = cells[index],
                        presentation = line.presentation,
                        factor = line.factor,
                        quantity = line.presentationQuantity,
                        baseQuantity = line.quantity,
                        unitPrice = line.unitPrice,
                        amount = line.amount,
                        base = line.base,
                        vat = line.vat,
                        authorizedExcess = line.authorizedExcess,
                        rubro = line.rubro,
                        currency = line.currency,
                        rate = line.rate?.setScale(RATE_SCALE)?.toPlainString(),
                        amountForeign = line.amountForeign,
                    )
                },
            payments = if (PayPermissions.PAYMENT_READ in session.permissions) invoicePayments(jdbc, row.id) else null,
            differences = differences,
            differencesChanged =
                differences
                    ?.takeIf { row.status == InvoiceStatus.PENDIENTE_AUTORIZACION }
                    ?.let { fingerprintOf(it) != row.differencesFingerprint },
            orderPendingRevision = row.purchaseOrderId?.takeIf { waits }?.let { pendingRevisionOf(jdbc, it) },
            rounds =
                history.map { round ->
                    InvoiceRoundView(
                        number = round.number,
                        status = round.status.name,
                        openedAt = round.openedAt,
                        closedAt = round.closedAt,
                        steps =
                            round.steps.map {
                                InvoiceStepView(
                                    it.kind.name,
                                    InvoicePerson(it.actorId, names[it.actorId]),
                                    it.occurredAt,
                                    it.reason,
                                )
                            },
                    )
                },
        )
    }

    /**
     * BR-PUR-027: each line's cell. A posted (or voided) invoice's is its entry line's, as posted (line n of the invoice is line n of
     * its entry, BR-PAY-012); an `IMPORTACION` line's and a late cost's account is none (the role's account stands for it, so the
     * cell would not name a budget line), with the invoice's dimensions. A waiting invoice's is resolved as its posting will.
     */
    private fun cellsOf(
        row: Row,
        stored: List<StoredLine>,
        entryLines: Map<Int, com.bbacore.ledger.api.PostedLine>,
    ): List<BudgetCellView> {
        val costCenter = row.dimensions[DimensionKind.COST_CENTER]
        val businessLine = row.dimensions[DimensionKind.BUSINESS_LINE]
        return when {
            row.lateCost -> lineCells.named(costCenter, stored.map { null to businessLine })
            row.entryId != null ->
                lineCells.named(
                    costCenter,
                    stored.map { line ->
                        val posted = entryLines[line.lineNo]
                        val account = posted?.accountId?.takeIf { line.kind != LineKind.IMPORTACION }
                        account to (posted?.businessLineId ?: businessLine)
                    },
                )
            else -> lineCells.resolve(costCenter, businessLine, stored.map { CellLine(it.kind, it.productId, it.accountId) })
        }
    }

    /** Slice 14c-1 part b: the numbers of the advances [ids] (one statement). */
    private fun advanceNumbersOf(ids: List<UUID>): Map<UUID, String> {
        if (ids.isEmpty()) return emptyMap()
        return jdbc
            .sql("SELECT id, number FROM advance WHERE tenant_id = :tenant AND id = ANY(:ids) ORDER BY id")
            .param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *ids.distinct().toTypedArray()))
            .query { rs, _ -> rs.getObject("id", UUID::class.java) to rs.getString("number") }
            .list()
            .toMap()
    }

    /** BR-PAY-041: each support's type, size and download link, from the file store's register (one statement and one signing). */
    private fun supportsOf(fileIds: List<UUID>): Map<UUID, Triple<String, Long, InvoiceSupportDownload?>> {
        if (fileIds.isEmpty()) return emptyMap()
        val links = files.downloadLinks(fileIds)
        return jdbc
            .sql("SELECT id, content_type, size FROM stored_file WHERE tenant_id = :tenant AND id = ANY(:ids) ORDER BY id")
            .param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *fileIds.toTypedArray()))
            .query { rs, _ ->
                val id = rs.getObject("id", UUID::class.java)
                id to
                    Triple(
                        rs.getString("content_type"),
                        rs.getLong("size"),
                        links[id]?.let { InvoiceSupportDownload(it.url, it.expiresAt) },
                    )
            }.list()
            .toMap()
    }

    /** The answers of [rows], with what they name read in one call per kind of reference. */
    private fun responses(
        rows: List<Row>,
        session: CurrentSession,
        isrDate: LocalDate? = null,
    ): List<SupplierInvoiceResponse> {
        if (rows.isEmpty()) return emptyList()
        // BR-APR-008 (UX-19): an invoice waiting for the authorisation the session may give, from which segregation bars it: the
        // recorder first (BR-PAY-022, E4), then the engine's bar on the open round (BR-APR-002). An order under revision is not a bar.
        val open =
            approvals.openAmong(
                rows.filter { it.status == InvoiceStatus.PENDIENTE_AUTORIZACION }.mapNotNull { it.roundId },
                session.userId,
            )
        val mayApprove = PurPermissions.SUPPLIER_INVOICE_APPROVE in session.permissions
        // BR-PAY-026: the ISR each invoice with a mode would suggest at [isrDate] (default today in Guatemala), and what its posted
        // and pending payments withhold (an annulled withholding no longer counts).
        val suggestOn = isrDate ?: BusinessDate.today(clock)
        val withheld =
            jdbc
                .sql(
                    "SELECT l.invoice_id, sum(l.isr_amount) AS isr FROM supplier_payment_line l " +
                        "JOIN supplier_payment p ON p.tenant_id = l.tenant_id AND p.id = l.payment_id AND p.status = 'CONTABILIZADO' " +
                        "WHERE l.tenant_id = :tenant AND l.invoice_id = ANY(:ids) AND l.isr_amount > 0 GROUP BY l.invoice_id " +
                        "ORDER BY l.invoice_id",
                ).param("tenant", TenantContext.require())
                .param("ids", SqlArrayValue("uuid", *rows.filter { it.isrMode != null }.map { it.id }.toTypedArray()))
                .query { rs, _ -> rs.getObject("invoice_id", UUID::class.java) to rs.getLong("isr") }
                .list()
                .toMap()
        val supplierMap = suppliers.find(rows.map { it.supplierId }.distinct())
        val values = dimensions.findAll(DIMENSION_COLUMN.keys.associateWith { kind -> rows.mapNotNull { it.dimensions[kind] }.distinct() })
        val orderIds = rows.mapNotNull { it.purchaseOrderId }.distinct()
        val orders =
            if (orderIds.isEmpty()) {
                emptyMap()
            } else {
                jdbc
                    .sql("SELECT id, number, status FROM purchase_order WHERE tenant_id = :tenant AND id = ANY(:ids) ORDER BY id")
                    .param("tenant", TenantContext.require())
                    .param("ids", SqlArrayValue("uuid", *orderIds.toTypedArray()))
                    .query {
                        rs,
                        _,
                        ->
                        InvoiceOrderRef(rs.getObject("id", UUID::class.java), rs.getString("number"), rs.getString("status"))
                    }.list()
                    .associateBy { it.id }
            }
        val entries = postings.states(rows.mapNotNull { it.entryId })
        val paid = invoicePaid(jdbc, rows.map { it.id })
        val supports = supportsOf(rows.mapNotNull { it.supportFileId })
        val advanceNumbers = advanceNumbersOf(rows.mapNotNull { it.advanceId })
        val people =
            actors.namesOf(
                (
                    rows.map { it.createdBy } + rows.mapNotNull { it.voidedBy } + rows.mapNotNull { it.postedBy } +
                        rows.mapNotNull { it.discardedBy } + rows.mapNotNull { it.supportReviewedBy }
                ).toSet(),
            )
        return rows.map { row ->
            val supplier = supplierMap.getValue(row.supplierId)
            val entry = row.entryId?.let { checkNotNull(entries[it]) { "an invoice's entry exists (a foreign key)" } }

            fun value(kind: DimensionKind): InvoiceDimensionRef? =
                row.dimensions[kind]?.let { values.getValue(kind).getValue(it) }?.let { v: DimensionRef ->
                    InvoiceDimensionRef(v.id, v.code, v.name, v.active)
                }
            SupplierInvoiceResponse(
                id = row.id,
                number = row.number,
                status = row.status,
                supplier = InvoiceSupplierRef(supplier.id, supplier.code, supplier.legalName, supplier.nit, supplier.status),
                supplierNit = row.supplierNit,
                supplierName = row.supplierName,
                dteType = row.dteType,
                dteTypeInferred = row.dteTypeInferred,
                dteSeries = row.dteSeries,
                dteNumber = row.dteNumber,
                dteAuthorization = row.dteAuthorization,
                invoiceDate = row.invoiceDate,
                dueDate = row.dueDate,
                stockDate = row.stockDate,
                branch = checkNotNull(value(DimensionKind.BRANCH)),
                costCenter = value(DimensionKind.COST_CENTER),
                businessLine = value(DimensionKind.BUSINESS_LINE),
                project = value(DimensionKind.PROJECT),
                purchaseOrder = row.purchaseOrderId?.let { orders.getValue(it) },
                vatCredit = row.vatCredit,
                vatRate = row.vatRateBp,
                currency = row.currency,
                rate = row.rate?.setScale(RATE_SCALE)?.toPlainString(),
                rateDate = row.rateDate,
                importFileId = row.importFileId,
                total = row.total,
                base = row.baseTotal,
                vat = row.vatTotal,
                idp = row.idp,
                support =
                    row.supportFileId?.let { file ->
                        val facts = checkNotNull(supports[file]) { "an invoice's support exists (a foreign key)" }
                        InvoiceSupport(
                            facts.first,
                            facts.second,
                            facts.third,
                            row.supportReviewedBy?.let { InvoicePerson(it, people[it]) },
                            row.supportReviewedAt,
                        )
                    },
                payable = row.payable,
                creditApplied = row.creditApplied,
                advance =
                    row.advanceId?.let {
                        InvoiceAdvance(it, advanceNumbers.getValue(it), row.advanceApplied, row.advanceIsr)
                    },
                independentOfAdvance = row.independentOfAdvance,
                balance = invoiceBalance(row.status, row.payable, paid[row.id]),
                pendingPayments = paid[row.id]?.pending ?: 0,
                isr =
                    row.isrMode?.let { mode ->
                        val base = checkNotNull(row.isrBase) { "a mode has its base (supplier_invoice_isr_ck)" }
                        // BR-PAY-046 (slice 14c-1 part b): an invoice an advance paid part of withheld its ISR at the application;
                        // its payment suggests none, and what it withheld counts with its payments'.
                        val suggested = if (row.advanceApplied > 0) 0L else withholding.isrSuggested(base, suggestOn)
                        InvoiceIsr(mode, base, suggested, (withheld[row.id] ?: 0L) + row.advanceIsr)
                    },
                lineCount = row.lineCount,
                notes = row.notes,
                entry = entry?.let { InvoiceEntryRef(it.id, it.number, it.status) },
                reversal = entry?.reversalId?.let { InvoiceReversalRef(it, checkNotNull(entry.reversalNumber)) },
                recordedBy = InvoicePerson(row.createdBy, people[row.createdBy]),
                postedAt = row.postedAt,
                postedBy = row.postedBy?.let { InvoicePerson(it, people[it]) },
                voidReason = row.voidReason,
                voidedAt = row.voidedAt,
                voidedBy = row.voidedBy?.let { InvoicePerson(it, people[it]) },
                discardReason = row.discardReason,
                discardedAt = row.discardedAt,
                discardedBy = row.discardedBy?.let { InvoicePerson(it, people[it]) },
                version = row.version,
                createdAt = row.createdAt,
                createdBy = row.createdBy,
                updatedAt = row.updatedAt,
                updatedBy = row.updatedBy,
                barred =
                    if (row.status != InvoiceStatus.PENDIENTE_AUTORIZACION || !mayApprove) {
                        null
                    } else if (row.createdBy == session.userId) {
                        Barred(RoundRole.SUBMITTER)
                    } else {
                        open.barredFor(row.roundId) { true }
                    },
            )
        }
    }

    companion object {
        const val ENTITY = "supplier_invoice"
        const val SERIES = "CMP"
        const val ENTRY_TYPE = "CO"
        const val SUPPLIER_ID = "supplierId"
        const val PURCHASE_ORDER_ID = "purchaseOrderId"
        private const val AUTHORIZATION_INDEX = "supplier_invoice_dte_authorization_uq"
        private const val SUPPLIER_ACTIVE = "ACTIVO"
        private const val PRODUCT_KIND = "PRODUCTO"
        private const val VAT_GENERAL = "GENERAL_12"
        private const val ROLE_INVENTORY = "INVENTORY"
        private const val ROLE_VAT_CREDIT = "VAT_CREDIT"
        private const val ROLE_FUEL_IDP = "FUEL_IDP"
        private const val ORIGIN_LOCAL = "LOCAL"
        private const val RATE_SCALE = 6
        private const val ROLE_ADVANCES = "ADVANCES"
        private const val ROLE_COST_OF_SALES = "COST_OF_SALES"
        private const val BRANCH_ID = "branchId"
        private const val MAX_ENTRY_LINES = 500
        private const val DESCRIPTION_LATE = "Costo posterior de importación"
        private const val IMPORT_FILE_ID = "importFileId"
        private const val RUBRO_MERCHANDISE = "MERCADERIA"
        private const val USD = "USD"
        private const val ATTACHED = "ATTACHED"
        private const val SUPPORT_FILE_ID = "supportFileId"
        private const val CURRENCY_FIELD = "currency"
        private const val SUPPORT_SUPPLIER = "SUPPLIER"
        private const val SUPPORT_STATUS = "STATUS"
        private const val SUPPORT_OWNER = "OWNER"
        private const val ADVANCE_ID = "advanceId"
        private const val ROLE_ISR_WITHHELD = "ISR_WITHHELD"

        /** `PAY_ADVANCE_NOT_ALLOWED`'s reasons (UC-PAY-003 E25, UC-PAY-012 E10). */
        private const val ADVANCE_SUPPLIER = "SUPPLIER"
        private const val ADVANCE_KIND = "KIND"
        private const val ADVANCE_BRANCH = "BRANCH"
        private const val ADVANCE_ORDER = "ORDER"
        private const val ADVANCE_DATE = "DATE"
        private const val ADVANCE_BALANCE = "BALANCE"
        private const val ADVANCE_ACCOUNT = "ACCOUNT"
        private const val ADVANCE_IMPORT = "IMPORT"

        /** BR-PAY-008, BR-PAY-041: the documents that give no IVA credit, whatever the supplier's regime. */
        private val NO_VAT_TYPES = setOf(InvoiceDteType.FPEQ, InvoiceDteType.NOFEL)

        /** `supplier_invoice_support_pending_idx`'s own predicate (UC-PAY-001's "Soporte por revisar"). */
        private const val SUPPORT_PENDING_CONDITION =
            "(support_file_id IS NOT NULL AND support_reviewed_at IS NULL AND status NOT IN ('ANULADA', 'DESCARTADA'))"

        private const val MAX_CONCEPT = 200
        private const val MAX_BULK = 50

        /** One unit, in thousandths. */
        private const val ONE = 1000L

        /** A bulk record's one difference (UC-INT-005, the 12c list's decision 1). */
        private val OPEN_ORDER_DIFFERENCE =
            InvoiceDifference(DifferenceKind.OPEN_ORDER_NOT_BILLED, null, null, null, null, null, null, null, null)

        /** The largest base quantity of a line (BR-PUR-008): the bound a quantity in units always had. */
        private const val MAX_BASE_QUANTITY = 1_000_000_000L

        /** The body field of each dimension kind. */
        val DIMENSION_FIELD =
            linkedMapOf(
                DimensionKind.BRANCH to "branchId",
                DimensionKind.COST_CENTER to "costCenterId",
                DimensionKind.BUSINESS_LINE to "businessLineId",
                DimensionKind.PROJECT to "projectId",
            )
        private val DIMENSION_COLUMN =
            linkedMapOf(
                DimensionKind.BRANCH to "branch_id",
                DimensionKind.COST_CENTER to "cost_center_id",
                DimensionKind.BUSINESS_LINE to "business_line_id",
                DimensionKind.PROJECT to "project_id",
            )

        /**
         * UC-PAY-001's `open`: a recorded invoice whose posted payments, summed through `supplier_payment_line_invoice_idx`, are below
         * its total.
         */
        private val WAITING_STATUSES = setOf(InvoiceStatus.PENDIENTE_AUTORIZACION, InvoiceStatus.DIFERENCIA_RECHAZADA)

        /** `supplier_invoice_waiting_idx`'s own predicate, written literally (a bound list never matches a partial index). */
        private const val WAITING_CONDITION = "status IN ('PENDIENTE_AUTORIZACION', 'DIFERENCIA_RECHAZADA')"
        private const val OPEN_CONDITION =
            "(status = 'CONTABILIZADA' AND total - advance_applied - credit_applied > " +
                "(SELECT coalesce(sum(l.amount), 0) FROM supplier_payment_line l " +
                "JOIN supplier_payment p ON p.tenant_id = l.tenant_id AND p.id = l.payment_id AND p.status = 'CONTABILIZADO' " +
                "WHERE l.tenant_id = supplier_invoice.tenant_id AND l.invoice_id = supplier_invoice.id))"
        private const val COLUMNS =
            "id, number, status, supplier_id, supplier_nit, supplier_name, dte_type, dte_type_inferred, dte_series, dte_number, " +
                "dte_authorization, invoice_date, due_date, stock_date, branch_id, " +
                "cost_center_id, business_line_id, project_id, purchase_order_id, vat_credit, vat_rate_bp, currency, rate, rate_date, " +
                "import_file_id, late_cost, " +
                "total, base_total, " +
                "vat_total, idp, line_count, notes, isr_mode, isr_base, entry_id, void_reason, voided_at, voided_by, current_round_id, " +
                "differences_fingerprint, " +
                "posted_at, posted_by, discard_reason, discarded_at, discarded_by, support_file_id, support_reviewed_at, " +
                "support_reviewed_by, advance_id, independent_of_advance, advance_applied, advance_isr, credit_applied, version, " +
                "created_at, created_by, " +
                "updated_at, updated_by"
    }
}
