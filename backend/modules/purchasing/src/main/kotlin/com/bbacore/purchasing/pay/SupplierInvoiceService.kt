package com.bbacore.purchasing.pay

import com.bbacore.audit.api.ActorDirectory
import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.inventory.api.ItemAccounts
import com.bbacore.inventory.api.Products
import com.bbacore.inventory.api.StockDocument
import com.bbacore.inventory.api.StockDocumentType
import com.bbacore.inventory.api.StockEntries
import com.bbacore.inventory.api.StockEntryLine
import com.bbacore.inventory.api.productNotForPurchase
import com.bbacore.kernel.UuidV7
import com.bbacore.ledger.api.AccountHolds
import com.bbacore.ledger.api.Accounts
import com.bbacore.ledger.api.ControlledAccounts
import com.bbacore.ledger.api.DocumentRef
import com.bbacore.ledger.api.DocumentType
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
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.ListResponse
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.persistence.Constraints
import com.bbacore.platform.api.persistence.instantOrNull
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.time.BusinessDate
import com.bbacore.purchasing.api.BulkInvoiceRefused
import com.bbacore.purchasing.api.ExpenseInvoiceCommand
import com.bbacore.purchasing.api.InvoiceDteType
import com.bbacore.purchasing.pur.LineKind
import com.bbacore.purchasing.pur.OrderStatus
import com.bbacore.purchasing.pur.PurPermissions
import com.bbacore.tax.api.TaxRates
import org.springframework.dao.DuplicateKeyException
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.sql.ResultSet
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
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
    private val holds: List<AccountHolds>,
    /** Since slice 12a stage 3: the accounts of `inventory`'s nodes and products (BR-INV-015, BR-PAY-009 as widened). */
    private val controlled: List<ControlledAccounts>,
    private val dimensions: Dimensions,
    private val numbers: NumberSequences,
    private val postings: Postings,
    private val stock: StockEntries,
    private val taxRates: TaxRates,
    private val actors: ActorDirectory,
    private val audit: AuditWriter,
    private val clock: Clock,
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
        val stockDate: LocalDate,
        val dimensions: Map<DimensionKind, UUID?>,
        val purchaseOrderId: UUID?,
        val vatCredit: Boolean,
        val vatRateBp: Int,
        val currency: String,
        val total: Long,
        val baseTotal: Long,
        val vatTotal: Long,
        val lineCount: Int,
        val notes: String?,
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
        val quantity: Long,
    )

    /** What a record leaves (`purchasing.api.RecordedInvoice`): the invoice, its entry, its IVA, and its supplier as locked. */
    class Recorded(
        val id: UUID,
        val number: String,
        val entryId: UUID,
        val entryNumber: String,
        val total: Long,
        val vat: Long,
        val supplierId: UUID,
        val supplierNit: String,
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
    ): ListResponse<SupplierInvoiceResponse> {
        val conditions = mutableListOf("tenant_id = :tenant")
        val params = mutableMapOf<String, Any?>("tenant" to TenantContext.require())
        filter.supplierId?.let {
            conditions += "supplier_id = :supplier"
            params["supplier"] = it
        }
        filter.statuses.distinct().takeIf { it.size == 1 }?.let {
            conditions += "status = :status"
            params["status"] = it.single().name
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
        return ListResponse(responses(rows.take(request.size)), PageInfo(size = request.size, hasNext = rows.size > request.size))
    }

    /** UC-PAY-002. The invoice's payments only for [permissions] holding `payment.read`. */
    @Transactional(readOnly = true)
    fun get(
        id: UUID,
        permissions: Set<String>,
    ): SupplierInvoiceResponse = detail(find(id, lock = false) ?: throw notFound(), permissions)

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
        acceptSupplier(supplier, command.vatCredit, command.dteType)
        return post(command, order, supplier, session)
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
                recorded[index] = post(expense(command), null, supplier, session)
            } catch (refused: ApiException) {
                if (refused.errorCode == GenericErrorCode.SERVICE_UNAVAILABLE || refused.errorCode is AccessErrorCode) throw refused
                throw BulkInvoiceRefused(index, refused)
            }
        }
        return recorded.map { checkNotNull(it) }
    }

    /** UC-PAY-003 step 4's checks of the locked supplier: E4, E5, E6 (since slice 11a-1 also an FPEQ's credit). */
    private fun acceptSupplier(
        supplier: SupplierTerms,
        vatCredit: Boolean,
        dteType: InvoiceDteType,
    ) {
        if (supplier.status != SUPPLIER_ACTIVE) {
            throw ApiException(PayErrorCode.PAY_SUPPLIER_NOT_ACTIVE, mapOf("supplier" to supplier.code, "status" to supplier.status)) // E4
        }
        if (withholdingRequired(supplier)) {
            throw ApiException(
                PayErrorCode.PAY_WITHHOLDING_NOT_AVAILABLE,
                mapOf("mode" to supplier.isrWithholdingMode, "regime" to supplier.isrRegime),
            ) // E5
        }
        if (vatCredit && supplier.vatRegime != VAT_GENERAL) {
            throw ApiException(PayErrorCode.PAY_VAT_CREDIT_NOT_ALLOWED, mapOf("vatRegime" to supplier.vatRegime)) // E6
        }
        // E6 as widened (slice 11a-1; BR-PAY-008, BR-TAX-006): a small taxpayer's DTE gives no IVA credit, whatever the regime.
        if (vatCredit && dteType == InvoiceDteType.FPEQ) {
            throw ApiException(PayErrorCode.PAY_VAT_CREDIT_NOT_ALLOWED, mapOf("dteType" to dteType.name)) // E6
        }
    }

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
            lines = listOf(InvoiceLineCommand(LineKind.GASTO, null, null, command.description, command.accountId, ONE, command.total)),
        )

    /** UC-PAY-003 steps 5 to 12, under the locks of step 4: the order (when billing one) and the supplier. */
    @Suppress("CyclomaticComplexMethod", "LongMethod")
    private fun post(
        command: InvoiceCommand,
        order: OrderRow?,
        supplier: SupplierTerms,
        session: CurrentSession,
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
            line.accountId?.let { id -> accountError(id, lineAccounts)?.let { errors += FieldError("lines[$index].accountId", it) } }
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
        val priced =
            packed.map { line ->
                val amount = line.amount
                val base = if (command.vatCredit) baseOf(amount, rate) else amount
                Priced(line, amount, base, amount - base)
            }
        val total = priced.sumOf { it.amount }
        val baseTotal = priced.sumOf { it.base }
        val vatTotal = priced.sumOf { it.vat }

        // Step 6.
        val dueDate = command.invoiceDate.plusDays(supplier.creditDays.toLong())
        val now = clock.instant()
        val stockDate = now.atZone(BusinessDate.ZONE).toLocalDate()

        // Step 7: the order, under its lock.
        val newOrderStatus = order?.let { checkOrder(it, supplier, packed) }

        // Step 8: the duplicate, the credit limit, the accounts of the posting.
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
        if (supplier.creditLimit > 0) {
            val balance = balanceOf(supplier.id)
            if (balance + total > supplier.creditLimit) {
                throw ApiException(
                    PayErrorCode.PAY_CREDIT_LIMIT_EXCEEDED,
                    mapOf("limit" to supplier.creditLimit, "balance" to balance, "total" to total),
                ) // E10
            }
        }
        // Slice 12b (BR-PAY-012, BR-INV-015): the inventory lines' products locked in id order and their inventory account fixed
        // before the entry posts, so the ledger debits the account the product keeps (E18 under the lock); E11 for a product with
        // none, its nodes naming none and the role naming none.
        val items = itemAccounts.fixInventory(command.lines.filter { it.kind == LineKind.INVENTARIO }.mapNotNull { it.productId })
        if (items.values.any { it.inventoryAccountId == null }) {
            throw ApiException(PayErrorCode.PAY_SYSTEM_ACCOUNT_MISSING, mapOf("role" to ROLE_INVENTORY)) // E11
        }
        val vatAccount = if (vatTotal > 0) supplier.vatCreditAccountId ?: roleAccount(ROLE_VAT_CREDIT) else null
        val payablesAccount = supplier.payablesAccountId ?: roleAccount(ROLE_SUPPLIERS)
        // E16 (BR-SUP-010): the supplier's own accounts the posting uses, tested again here, since a supplier saved before the rule
        // may name one that is not beside its role's account.
        listOfNotNull(
            supplier.vatCreditAccountId?.takeIf { vatTotal > 0 }?.let { SupplierAccount.VAT_CREDIT to it },
            supplier.payablesAccountId?.let { SupplierAccount.PAYABLES to it },
        ).firstOrNull { (kind, account) -> !supplierAccounts.allowed(kind, account) }
            ?.let { (kind, account) ->
                throw ApiException(
                    PayErrorCode.PAY_SUPPLIER_ACCOUNT_NOT_ALLOWED,
                    mapOf("field" to kind.field, "account" to accounts.find(listOf(account)).getValue(account).code),
                )
            }

        // Step 9: the number, then the entry.
        val number = numbers.next(SERIES, command.invoiceDate.year)
        val id = UuidV7.generate(now)

        fun posting(
            account: UUID,
            debit: Long,
            credit: Long,
            description: String?,
            businessLine: UUID? = command.businessLineId,
        ) = PostingLine(
            accountId = account,
            debit = debit,
            credit = credit,
            description = description,
            branchId = command.branchId,
            costCenterId = command.costCenterId,
            businessLineId = businessLine,
            projectId = command.projectId,
        )
        val lines =
            priced.map {
                val description = it.line.description ?: it.line.productId?.let { p -> found.getValue(p).name }
                if (it.line.kind == LineKind.INVENTARIO) {
                    // BR-DIM-002 as revised (D3b): the item's business line on its line, else the invoice's.
                    val item = items.getValue(checkNotNull(it.line.productId))
                    posting(checkNotNull(item.inventoryAccountId), it.base, 0, description, item.businessLineId ?: command.businessLineId)
                } else {
                    posting(checkNotNull(it.line.accountId), it.base, 0, description)
                }
            } + listOfNotNull(vatAccount?.let { posting(it, vatTotal, 0, null) }) + posting(payablesAccount, 0, total, null)
        val entry =
            postings.post(
                PostingCommand(
                    document = DocumentRef(DocumentType.SUPPLIER_INVOICE, id),
                    purpose = PostingPurpose.MAIN,
                    type = ENTRY_TYPE,
                    date = command.invoiceDate,
                    concept = "${command.dteSeries}-${command.dteNumber} ${supplier.legalName}".take(MAX_CONCEPT),
                    reference = number,
                    lines = lines,
                    actor = session.userId,
                ),
            )

        // Step 10: the invoice and its lines (the balance trigger raises supplier_balance), then the order.
        val tenant = TenantContext.require()
        try {
            jdbc
                .sql(
                    "INSERT INTO supplier_invoice (id, tenant_id, number, supplier_id, supplier_nit, supplier_name, dte_type, " +
                        "dte_series, dte_number, dte_authorization, invoice_date, due_date, stock_date, branch_id, cost_center_id, " +
                        "business_line_id, project_id, purchase_order_id, vat_credit, vat_rate_bp, total, base_total, vat_total, " +
                        "line_count, notes, entry_id, created_at, created_by, updated_at, updated_by) VALUES (:id, :tenant, :number, " +
                        ":supplier, :supplierNit, :supplierName, :dteType, :series, :dteNumber, :authorization, :date, :due, :stock, " +
                        ":branch, :costCenter, :businessLine, :project, :order, :vatCredit, :rate, :total, :base, :vat, :lineCount, " +
                        ":notes, :entry, :now, :user, :now, :user)",
                ).params(
                    mapOf(
                        "id" to id,
                        "tenant" to tenant,
                        "number" to number,
                        "supplier" to supplier.id,
                        // Step 4 (slice 11a-1, D3): the supplier's NIT and legal name as read under its lock, copied.
                        "supplierNit" to supplier.nit,
                        "supplierName" to supplier.legalName,
                        "dteType" to command.dteType.name,
                        "series" to command.dteSeries,
                        "dteNumber" to command.dteNumber,
                        "authorization" to command.dteAuthorization,
                        "date" to command.invoiceDate,
                        "due" to dueDate,
                        "stock" to stockDate,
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
                        "lineCount" to priced.size,
                        "notes" to command.notes,
                        "entry" to entry.id,
                        "now" to now.toSqlTimestamp(),
                        "user" to session.userId,
                    ),
                ).update()
        } catch (duplicate: DuplicateKeyException) {
            // E17: another supplier's live invoice of the authorisation, recorded at the same moment, committed while this insert waited
            // on the index. The failed insert aborts the transaction, so the other invoice's number cannot be read here: no params
            // (as PAY_CHEQUE_DUPLICATE). In a bulk record this is the refusal of this invoice (BulkInvoiceRefused, UC-INT-005 E5).
            if (Constraints.violated(duplicate) == AUTHORIZATION_INDEX) throw ApiException(PayErrorCode.PAY_DUPLICATE_AUTHORIZATION)
            throw duplicate
        }
        priced.forEachIndexed { index, it ->
            jdbc
                .sql(
                    "INSERT INTO supplier_invoice_line (tenant_id, invoice_id, line_no, kind, purchase_order_id, order_line_no, " +
                        "product_id, description, account_id, quantity, unit_price, base, vat, presentation, factor) VALUES (:tenant, " +
                        ":invoice, :lineNo, :kind, :order, :orderLine, :product, :description, :account, :quantity, :unitPrice, :base, " +
                        ":vat, :presentation, :factor)",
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
                        "base" to it.base,
                        "vat" to it.vat,
                    ),
                ).update()
        }
        order?.let { setOrderStatus(it, checkNotNull(newOrderStatus), session) }

        // Step 11: the stock, in product id order.
        stock.purchaseIn(
            StockDocument(StockDocumentType.SUPPLIER_INVOICE, id, number),
            command.branchId,
            stockDate,
            priced.filter { it.line.kind == LineKind.INVENTARIO }.map {
                StockEntryLine(
                    checkNotNull(it.line.productId),
                    it.line.baseQuantity,
                    it.base,
                )
            },
            session.userId,
        )

        // Step 12.
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "supplier_invoice.record",
                entityType = ENTITY,
                entityId = id,
                after =
                    mapOf(
                        "number" to number,
                        "supplier" to supplier.code,
                        "dteType" to command.dteType.name,
                        "dteSeries" to command.dteSeries,
                        "dteNumber" to command.dteNumber,
                        "invoiceDate" to command.invoiceDate.toString(),
                        "total" to total,
                        "base" to baseTotal,
                        "vat" to vatTotal,
                        "lineCount" to priced.size,
                        "branch" to values.getValue(DimensionKind.BRANCH).getValue(command.branchId).code,
                        "costCenter" to command.costCenterId?.let { values.getValue(DimensionKind.COST_CENTER).getValue(it).code },
                        "businessLine" to command.businessLineId?.let { values.getValue(DimensionKind.BUSINESS_LINE).getValue(it).code },
                        "project" to command.projectId?.let { values.getValue(DimensionKind.PROJECT).getValue(it).code },
                        "order" to order?.number,
                        "orderStatus" to newOrderStatus?.name,
                        "entry" to entry.number,
                    ),
            ),
        )
        return Recorded(id, number, entry.id, entry.number, total, vatTotal, supplier.id, supplier.nit)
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
        val balance = invoiceBalance(row.status, row.total, paid)
        if (balance < row.total) throw ApiException(PayErrorCode.PAY_INVOICE_PAID, mapOf("balance" to balance, "total" to row.total))
        if ((paid?.pending ?: 0) > 0) {
            val pending = invoicePayments(jdbc, id).first { it.status == PaymentStatus.PENDIENTE_APROBACION }
            throw ApiException(PayErrorCode.PAY_INVOICE_PAYMENT_PENDING, mapOf("payment" to pending.number))
        }
        val order = row.purchaseOrderId?.let { checkNotNull(lockOrder(it)) { "a foreign key" } }
        checkNotNull(suppliers.lock(row.supplierId)) { "a foreign key" }
        val voided = postings.voidFor(DocumentRef(DocumentType.SUPPLIER_INVOICE, id), reason, session.userId) // E6
        check(voided.size == 1) { "a recorded invoice has exactly one live entry (the database checks it at commit)" }
        // One instant for the exits' date and voided_at: the database compares them (supplier_invoice_stock_agrees).
        val instant = clock.instant()
        val today = instant.atZone(BusinessDate.ZONE).toLocalDate()
        val moved = stock.purchaseVoid(StockDocument(StockDocumentType.SUPPLIER_INVOICE, id, row.number), today, session.userId)
        if (moved.isNotEmpty()) {
            // E5: the first line of a product whose stock moved since.
            val productIds = moved.map { it.productId }.toSet()
            val line = lines(id).first { it.productId in productIds }
            val code = moved.first { it.productId == line.productId }.code
            throw ApiException(PayErrorCode.PAY_STOCK_MOVED, mapOf("line" to line.lineNo, "product" to code))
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
        val orderStatus =
            order?.let {
                val status = if (billed(it.id).values.sum() > 0) OrderStatus.FACTURADA_PARCIAL else OrderStatus.APROBADA
                setOrderStatus(it, status, session)
                status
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
                    ),
            ),
        )
        return get(id, session.permissions)
    }

    // ---- helpers ------------------------------------------------------------------------------------------------------------------

    /**
     * BR-PAY-009 (BR-TRE-005's rule for a document's own account): an active posting account no system role names, not beside the
     * receivables, suppliers or inventory account, and not a bank account's ledger account; since slice 12a stage 3 not an account a
     * catalogue node or a product names, nor one in the group of one named as inventory (BR-INV-015).
     */
    private fun accountError(
        id: UUID,
        found: Map<UUID, com.bbacore.ledger.api.AccountRef>,
    ): FieldErrorCode? {
        val account = found[id] ?: return FieldErrorCode.REFERENCE_NOT_FOUND
        val held = holds.any { it.holder(EXPENSE_HOLD_ROLE, id) != null } || controlled.any { id in it.controlledAmong(listOf(id)) }
        return expenseAccountError(account, held = held)
    }

    private fun roleAccount(role: String): UUID =
        systemAccounts.accountFor(role) ?: throw ApiException(PayErrorCode.PAY_SYSTEM_ACCOUNT_MISSING, mapOf("role" to role)) // E11

    /**
     * Step 7 (BR-PUR-004, BR-PUR-005): the order is the supplier's and open, each line names one of its lines once with its kind and
     * product, and no line bills above its pending quantity. Answers the order's status once this invoice bills it.
     */
    private fun checkOrder(
        order: OrderRow,
        supplier: SupplierTerms,
        lines: List<InvoiceLineCommand>,
    ): OrderStatus {
        if (order.supplierId != supplier.id) {
            throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors = listOf(FieldError(PURCHASE_ORDER_ID, FieldErrorCode.REFERENCE_NOT_ALLOWED)),
            )
        }
        if (order.status != OrderStatus.APROBADA && order.status != OrderStatus.FACTURADA_PARCIAL) {
            throw ApiException(PayErrorCode.PAY_ORDER_NOT_OPEN, mapOf("status" to order.status.name)) // E7
        }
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
        val billed = billed(order.id)
        lines.forEachIndexed { index, line ->
            val ordered = orderLines.getValue(checkNotNull(line.orderLineNo))
            val pending = ordered.quantity - (billed[ordered.lineNo] ?: 0)
            if (line.baseQuantity > pending) {
                throw ApiException(PayErrorCode.PAY_QUANTITY_ABOVE_PENDING, mapOf("line" to index + 1, "pending" to pending)) // E8
            }
        }
        val after = lines.associate { checkNotNull(it.orderLineNo) to it.baseQuantity }
        val complete = orderLines.values.all { (billed[it.lineNo] ?: 0) + (after[it.lineNo] ?: 0) == it.quantity }
        return if (complete) OrderStatus.FACTURADA else OrderStatus.FACTURADA_PARCIAL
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
                "SELECT line_no, kind, product_id, quantity FROM purchase_order_line WHERE tenant_id = :tenant AND order_id = :order " +
                    "ORDER BY line_no",
            ).param("tenant", TenantContext.require())
            .param("order", orderId)
            .query { rs, _ ->
                OrderLine(
                    rs.getInt("line_no"),
                    LineKind.valueOf(rs.getString("kind")),
                    rs.getObject("product_id", UUID::class.java),
                    rs.getLong("quantity"),
                )
            }.list()
            .associateBy { it.lineNo }

    /** BR-PUR-004: what the live invoices bill of each line of [orderId] (thousandths), summed, never stored. */
    private fun billed(orderId: UUID): Map<Int, Long> =
        jdbc
            .sql(
                "SELECT l.order_line_no, sum(l.quantity) AS billed FROM supplier_invoice_line l JOIN supplier_invoice i " +
                    "ON i.tenant_id = l.tenant_id AND i.id = l.invoice_id AND i.status = 'CONTABILIZADA' " +
                    "WHERE l.tenant_id = :tenant AND l.purchase_order_id = :order GROUP BY l.order_line_no ORDER BY l.order_line_no",
            ).param("tenant", TenantContext.require())
            .param("order", orderId)
            .query { rs, _ -> rs.getInt("order_line_no") to rs.getLong("billed") }
            .list()
            .toMap()

    /** The order's status from its invoices, the version one higher (BR-PUR-004); the order was locked first. */
    private fun setOrderStatus(
        order: OrderRow,
        status: OrderStatus,
        session: CurrentSession,
    ) {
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
    }

    /** BR-PAY-002: the number of a live invoice of [supplierId] with the DTE series and number, ignoring case. */
    private fun duplicateOf(
        supplierId: UUID,
        series: String,
        number: String,
    ): String? =
        jdbc
            .sql(
                "SELECT number FROM supplier_invoice WHERE tenant_id = :tenant AND supplier_id = :supplier AND dte_series_key = :series " +
                    "AND dte_number_key = :number AND status <> 'ANULADA'",
            ).param("tenant", TenantContext.require())
            .param("supplier", supplierId)
            .param("series", series.uppercase(Locale.ROOT))
            .param("number", number.uppercase(Locale.ROOT))
            .query(String::class.java)
            .optional()
            .orElse(null)

    /**
     * BR-PAY-002 as widened (2026-11-28): the number of the company's live invoice, of any supplier, that carries [authorization]
     * (`supplier_invoice_dte_authorization_uq`, partial on the literal `status <> 'ANULADA'`).
     */
    private fun liveWithAuthorization(authorization: UUID): String? =
        jdbc
            .sql(
                "SELECT number FROM supplier_invoice WHERE tenant_id = :tenant AND dte_authorization = :authorization " +
                    "AND status <> 'ANULADA'",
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
                    "presentation, factor, presentation_quantity " +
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
            total = rs.getLong("total"),
            baseTotal = rs.getLong("base_total"),
            vatTotal = rs.getLong("vat_total"),
            lineCount = rs.getInt("line_count"),
            notes = rs.getString("notes"),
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

    /** One invoice with its lines (UC-PAY-002; also the answer of every write). */
    private fun detail(
        row: Row,
        permissions: Set<String>,
    ): SupplierInvoiceResponse {
        val stored = lines(row.id)
        val found = products.find(stored.mapNotNull { it.productId }.distinct())
        // Each invoice line is its entry's line of the same number (BR-PAY-012), so the account an INVENTARIO line debits is there.
        val entryLines = postings.lines(row.entryId).associateBy { it.lineNo }
        val accountIds = stored.map { it.accountId ?: entryLines.getValue(it.lineNo).accountId }
        val named = accounts.find(accountIds.distinct())
        return responses(listOf(row)).single().copy(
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
                        account = named[accountIds[index]]?.let { InvoiceAccountRef(it.id, it.code, it.name) },
                        presentation = line.presentation,
                        factor = line.factor,
                        quantity = line.presentationQuantity,
                        baseQuantity = line.quantity,
                        unitPrice = line.unitPrice,
                        amount = line.amount,
                        base = line.base,
                        vat = line.vat,
                    )
                },
            payments = if (PayPermissions.PAYMENT_READ in permissions) invoicePayments(jdbc, row.id) else null,
        )
    }

    /** The answers of [rows], with what they name read in one call per kind of reference. */
    private fun responses(rows: List<Row>): List<SupplierInvoiceResponse> {
        if (rows.isEmpty()) return emptyList()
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
        val entries = postings.states(rows.map { it.entryId })
        val paid = invoicePaid(jdbc, rows.map { it.id })
        val people = actors.namesOf((rows.map { it.createdBy } + rows.mapNotNull { it.voidedBy }).toSet())
        return rows.map { row ->
            val supplier = supplierMap.getValue(row.supplierId)
            val entry = checkNotNull(entries[row.entryId]) { "an invoice's entry exists (a foreign key)" }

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
                total = row.total,
                base = row.baseTotal,
                vat = row.vatTotal,
                balance = invoiceBalance(row.status, row.total, paid[row.id]),
                pendingPayments = paid[row.id]?.pending ?: 0,
                lineCount = row.lineCount,
                notes = row.notes,
                entry = InvoiceEntryRef(entry.id, entry.number, entry.status),
                reversal = entry.reversalId?.let { InvoiceReversalRef(it, checkNotNull(entry.reversalNumber)) },
                recordedBy = InvoicePerson(row.createdBy, people[row.createdBy]),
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
        private const val ROLE_SUPPLIERS = "SUPPLIERS"

        private const val MAX_CONCEPT = 200
        private const val MAX_BULK = 50

        /** One unit, in thousandths. */
        private const val ONE = 1000L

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
        private const val OPEN_CONDITION =
            "(status = 'CONTABILIZADA' AND total > (SELECT coalesce(sum(l.amount), 0) FROM supplier_payment_line l " +
                "JOIN supplier_payment p ON p.tenant_id = l.tenant_id AND p.id = l.payment_id AND p.status = 'CONTABILIZADO' " +
                "WHERE l.tenant_id = supplier_invoice.tenant_id AND l.invoice_id = supplier_invoice.id))"
        private const val COLUMNS =
            "id, number, status, supplier_id, supplier_nit, supplier_name, dte_type, dte_type_inferred, dte_series, dte_number, " +
                "dte_authorization, invoice_date, due_date, stock_date, branch_id, " +
                "cost_center_id, business_line_id, project_id, purchase_order_id, vat_credit, vat_rate_bp, currency, total, base_total, " +
                "vat_total, line_count, notes, entry_id, void_reason, voided_at, voided_by, version, created_at, created_by, updated_at, " +
                "updated_by"
    }
}
