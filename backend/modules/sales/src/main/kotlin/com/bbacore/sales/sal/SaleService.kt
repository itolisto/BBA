package com.bbacore.sales.sal

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditSeverity
import com.bbacore.audit.api.AuditWriter
import com.bbacore.inventory.api.ItemAccounts
import com.bbacore.inventory.api.Products
import com.bbacore.inventory.api.StockDocument
import com.bbacore.inventory.api.StockDocumentType
import com.bbacore.inventory.api.StockEntries
import com.bbacore.inventory.api.StockExitLine
import com.bbacore.inventory.api.productNotForSale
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
import com.bbacore.org.api.DimensionKind
import com.bbacore.org.api.Dimensions
import com.bbacore.partners.api.CustomerAccount
import com.bbacore.partners.api.CustomerAccounts
import com.bbacore.partners.api.Customers
import com.bbacore.platform.api.error.AccessErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.ListResponse
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.time.BusinessDate
import com.bbacore.sales.pos.CashSessions
import com.bbacore.sales.pos.PosErrorCode
import com.bbacore.sales.pos.PosPermissions
import com.bbacore.tax.api.SalesParameters
import com.bbacore.tax.api.TaxRates
import com.bbacore.treasury.api.BankAccountRef
import com.bbacore.treasury.api.BankAccounts
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.util.UUID

/**
 * UC-SAL-001..004: sale invoices. Plain SQL with a lock and a conditional update for every write, as the other guarded documents
 * (backend/CLAUDE.md, "Persistence"); the database keeps the same rules (migration `sal_sale`). Issuing one posts its sale and cost
 * entries through `ledger.api.Postings`, takes its stock out through `inventory.api.StockEntries` and, on credit, raises the
 * customer's balance (the definer trigger), in one transaction (ADR-0016); the certifier is asked after the commit ([SaleFel]).
 *
 * Lock order (UseCase-SAL.md, "Lock order"). Issue: the customer (`Customers.lock` on credit, `Customers.share` for cash) before
 * anything that references it, the dimension values `FOR SHARE`, the service products `FOR SHARE` (slice 12a stage 2b), (7d) for a sale in Caja or by card the issuer's open cash session
 * `FOR SHARE` (UseCase-POS.md, "Lock order"), the bank account (`markUsed` or `FOR SHARE`), the `VTA` counter,
 * the sale entry, the products and their exits, the cost entry, the inserts. A void's first transaction: the sale, then the period
 * shared (`Postings.checkVoid`).
 */
@Service
internal class SaleService(
    private val jdbc: JdbcClient,
    private val reads: SaleReads,
    private val customers: Customers,
    private val customerAccounts: CustomerAccounts,
    private val products: Products,
    private val itemAccounts: ItemAccounts,
    private val accounts: Accounts,
    private val systemAccounts: SystemAccounts,
    private val dimensions: Dimensions,
    private val bankAccounts: BankAccounts,
    private val numbers: NumberSequences,
    private val postings: Postings,
    private val stock: StockEntries,
    private val taxRates: TaxRates,
    private val parameters: SalesParameters,
    private val outbox: SaleFelOutbox,
    private val collections: SaleCollections,
    private val cashSessions: CashSessions,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    // ---- UC-SAL-001, UC-SAL-002 ---------------------------------------------------------------------------------------------------

    /** UC-SAL-001. */
    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        filter: SaleFilter,
        permissions: Set<String>,
    ): ListResponse<SaleResponse> {
        val conditions = mutableListOf("tenant_id = :tenant")
        val params = mutableMapOf<String, Any?>("tenant" to TenantContext.require())
        filter.customerId?.let {
            conditions += "customer_id = :customer"
            params["customer"] = it
        }
        filter.statuses.distinct().takeIf { it.isNotEmpty() }?.let {
            conditions += "status IN (:statuses)"
            params["statuses"] = it.map { s -> s.name }
        }
        filter.felStatuses.distinct().takeIf { it.isNotEmpty() }?.let {
            // The open states alone are served by the partial index sale_fel_open_idx: the condition repeats its predicate.
            if (it.all { s -> s in OPEN_FEL }) conditions += "fel_status IN ('PENDIENTE', 'ANULACION_PENDIENTE')"
            conditions += "fel_status IN (:felStatuses)"
            params["felStatuses"] = it.map { s -> s.name }
        }
        filter.condition?.let {
            conditions += "condition = :condition"
            params["condition"] = it.name
        }
        filter.branchId?.let {
            conditions += "branch_id = :branch"
            params["branch"] = it
        }
        filter.from?.let {
            conditions += "sale_date >= :from"
            params["from"] = it
        }
        filter.to?.let {
            conditions += "sale_date <= :to"
            params["to"] = it
        }
        filter.open?.let {
            // A2 (7b-2): the balance read per sale through receipt_application_sale_idx.
            conditions += if (it) SaleCollections.OPEN else "NOT ${SaleCollections.OPEN}"
        }
        filter.q?.let { text ->
            // The VTA number, the DTE's number or the receiver's name anywhere, ignoring case and accents; the NIT when the text
            // normalises to one.
            val searched =
                mutableListOf(
                    "number ILIKE :q ESCAPE '\\'",
                    "fel_number ILIKE :q ESCAPE '\\'",
                    "translate(lower(receiver_name), 'áéíóúüñ', 'aeiouun') LIKE :folded ESCAPE '\\'",
                )
            params["q"] = like(text)
            params["folded"] = like(fold(text))
            val nit = text.uppercase().filter { it.isDigit() || it == 'K' }.trimStart('0')
            if (nit.length >= 2 && nit.length == text.count { it.isLetterOrDigit() }) {
                searched += "receiver_nit LIKE :nit ESCAPE '\\'"
                params["nit"] = like(nit)
            }
            conditions += searched.joinToString(" OR ", "(", ")")
        }
        val order =
            request.sort.joinToString(", ") { key ->
                val direction = if (key.descending) " DESC" else " ASC"
                when (key.field) {
                    "saleDate" -> "sale_date$direction, number$direction"
                    "number" -> "number$direction"
                    "total" -> "total$direction"
                    "dueDate" -> "due_date$direction"
                    else -> error("not a sortable field: ${key.field}") // ListSpec's whitelist comes first
                }
            } + ", id" + if (request.sort.first().descending) " DESC" else " ASC"
        val rows =
            jdbc
                .sql(
                    "SELECT ${SaleReads.COLUMNS} FROM sale WHERE ${conditions.joinToString(" AND ")} " +
                        "ORDER BY $order LIMIT :limit OFFSET :offset",
                ).params(params + mapOf("limit" to request.size + 1, "offset" to request.offset))
                .query { rs, _ -> reads.row(rs) }
                .list()
        return ListResponse(
            reads.responses(rows.take(request.size), permissions),
            PageInfo(size = request.size, hasNext = rows.size > request.size),
        )
    }

    /** UC-SAL-002. */
    @Transactional(readOnly = true)
    fun get(
        id: UUID,
        permissions: Set<String>,
    ): SaleResponse = reads.detail(reads.find(id, lock = false) ?: throw notFound(), permissions)

    /**
     * The FEL state of [id] (null when it is not a sale of the tenant), read before a void's transaction (UC-SAL-004 A3). [voider]'s
     * void is refused first when they issued the sale (E15, BR-APR-007), so the issuer's attempt asks no certifier; `created_by`
     * never changes after the insert (sale_guard), so this read needs no lock. `requestVoid` checks it again under the lock.
     */
    @Transactional(readOnly = true)
    fun felStatusForVoid(
        id: UUID,
        voider: UUID,
    ): FelStatus? =
        reads.find(id, lock = false)?.let {
            refuseVoidByAuthor(DocumentType.SALE, it.createdBy, voider)
            it.felStatus
        }

    // ---- UC-SAL-003 ---------------------------------------------------------------------------------------------------------------

    /** A line priced and split (steps 5 and 6). */
    private class Priced(
        val line: SaleLineCommand,
        val kind: String,
        val name: String,
        val listPrice: Long,
        val unitPrice: Long,
        val figures: LineFigures,
    )

    /**
     * UC-SAL-003 steps 4 to 12, in the transaction of the idempotent request. Answers the sale as committed (`PENDIENTE`), which is
     * what a replay answers (A5). The step and flow numbers are the use case's.
     */
    @Transactional
    fun issue(
        command: SaleCommand,
        session: CurrentSession,
    ): SaleResponse {
        // E17 (2026-11-25): a cash sale received on a bank account needs the treasury's bank.read as well, decided here on the server.
        if (command.receivedIn is ReceivedIn.Bank && SalPermissions.BANK_READ !in session.permissions) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to SalPermissions.BANK_READ))
        }
        val credit = command.condition == SaleCondition.CREDITO
        // E18 (fix round of 7d, L1, BR-POS-004): a sale counted in a cash session needs its issuer to hold cash.operate now, so a
        // person whose permission was removed with a session still open cannot keep counting in it.
        if (!credit &&
            (command.receivedIn is ReceivedIn.Cash || command.receivedIn is ReceivedIn.Card) &&
            PosPermissions.CASH_OPERATE !in session.permissions
        ) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to PosPermissions.CASH_OPERATE))
        }

        // Step 4: the customer locked before anything that references it.
        val customer =
            (if (credit) customers.lock(command.customerId) else customers.share(command.customerId))
                ?: throw ApiException(
                    GenericErrorCode.VALIDATION_FAILED,
                    fieldErrors = listOf(FieldError(CUSTOMER_ID, FieldErrorCode.REFERENCE_NOT_FOUND)),
                )
        if (customer.status != CUSTOMER_ACTIVE) {
            throw ApiException(SalErrorCode.SAL_CUSTOMER_NOT_ACTIVE, mapOf("customer" to customer.code, "status" to customer.status)) // E5
        }
        if (credit && !customer.creditEnabled) {
            throw ApiException(SalErrorCode.SAL_CREDIT_NOT_ALLOWED, mapOf("customer" to customer.code)) // E6
        }
        val validUntil = customer.exemptionValidUntil
        if (customer.vatExempt && validUntil != null && validUntil.isBefore(command.saleDate)) {
            throw ApiException(SalErrorCode.SAL_EXEMPTION_EXPIRED, mapOf("validUntil" to validUntil.toString())) // E8
        }
        val receiverNit = if (customer.finalConsumer) FINAL_CONSUMER_NIT else customer.nit
        val receiverName = if (customer.finalConsumer) FINAL_CONSUMER_NAME else customer.legalName

        // Step 5: the dimension values shared; the products and the bank account read (the stock trigger, the ledger and markUsed
        // check them again under their locks).
        val errors = mutableListOf<FieldError>()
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
        val found = products.find(command.lines.map { it.productId }.distinct())
        command.lines.forEachIndexed { index, line ->
            val product = found[line.productId]
            when {
                product == null -> errors += FieldError("lines[$index].productId", FieldErrorCode.REFERENCE_NOT_FOUND)
                !product.active -> errors += FieldError("lines[$index].productId", FieldErrorCode.REFERENCE_INACTIVE) // BR-INV-010
            }
        }
        val bankId = (command.receivedIn as? ReceivedIn.Bank)?.bankAccountId
        val bank: BankAccountRef? =
            bankId?.let { id ->
                bankAccounts.find(listOf(id))[id].also {
                    bankError(it)?.let { code -> errors += FieldError(BANK_ACCOUNT_ID, code) }
                }
            }
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors) // E3
        // E20 (BR-INV-017, slice 12a-2): a product not for sale, the first such line; checked again under the lock the sale takes
        // on it (a service by `shareServices` below, a good by `StockEntries.saleOut` at step 10).
        command.lines.forEachIndexed { index, line ->
            val product = checkNotNull(found[line.productId])
            if (!product.sellable) throw productNotForSale(product.code, index + 1)
        }
        // BR-INV-010 (slice 12a stage 2b): the services shared from here, so their kind cannot change before the commit; one that
        // is a good under the lock answers INV_PRODUCT_KIND_CHANGED (E19). The goods are locked by `StockEntries.saleOut` in step
        // 10, never shared first (two sales would each hold a share and wait to upgrade it).
        products.shareServices(found.values.filter { it.kind == SERVICE }.map { it.id })

        // Step 5: the list prices at the sale's branch (BR-INV-024: the branch's price, else the tier, BR-INV-006), the rate
        // (BR-TAX-001) and the split (BR-SAL-005, BR-SAL-006).
        val listPrices = products.salePrices(command.branchId, command.lines.map { it.productId to it.quantity })
        val priceErrors = mutableListOf<FieldError>()
        val prices =
            command.lines.mapIndexed { index, line ->
                val tier = checkNotNull(listPrices.lines[index]) { "every product has the tier from 0" }.unitPrice
                val price = line.unitPrice ?: tier
                if (line.unitPrice == null && price < 1) {
                    priceErrors += FieldError("lines[$index].unitPrice", FieldErrorCode.OUT_OF_RANGE, mapOf("min" to 1)) // A9
                } else if (SaleMoney.amountOf(line.quantity, price).toLong() !in 1..MAX_AMOUNT) {
                    priceErrors += FieldError("lines[$index]", FieldErrorCode.OUT_OF_RANGE, mapOf("min" to 1, "max" to MAX_AMOUNT))
                }
                tier to price
            }
        if (priceErrors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = priceErrors)
        val amounts = command.lines.mapIndexed { index, line -> SaleMoney.amountOf(line.quantity, prices[index].second).toLong() }
        val subtotal = amounts.sum()
        if (command.discount > subtotal) {
            throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors = listOf(FieldError(DISCOUNT, FieldErrorCode.OUT_OF_RANGE, mapOf("max" to subtotal))),
            )
        }
        if (command.discount == subtotal) {
            throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors = listOf(FieldError(LINES, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to 1))), // a total of 0
            )
        }
        val rate = checkNotNull(taxRates.vatRateBp(command.saleDate)) { "the controller refuses a date before the first rate" }
        val figures = SaleMoney.split(amounts, command.discount, rate, customer.vatExempt)
        val priced =
            command.lines.mapIndexed { index, line ->
                val product = found.getValue(line.productId)
                Priced(line, product.kind, product.name, prices[index].first, prices[index].second, figures[index])
            }
        val total = subtotal - command.discount
        val baseTotal = figures.sumOf { it.base }
        val vatTotal = figures.sumOf { it.vat }
        val goodsBase = priced.filter { it.kind == PRODUCT }.sumOf { it.figures.base }
        val servicesBase = baseTotal - goodsBase

        // Step 5, 7d (BR-POS-004, E18): a sale in Caja or by card needs the issuer's open cash session at the branch, shared until
        // the commit, before any number is taken; with the cash tendered, at least the total (BR-POS-003, E2).
        val counted = !credit && (command.receivedIn is ReceivedIn.Cash || command.receivedIn is ReceivedIn.Card)
        val cashSession =
            if (counted) {
                cashSessions.shareOpen(session.userId, command.branchId)
                    ?: throw ApiException(
                        PosErrorCode.POS_SESSION_REQUIRED,
                        mapOf(
                            "branch" to code(values, DimensionKind.BRANCH, command.branchId),
                        ),
                    )
            } else {
                null
            }
        command.cashTendered?.let {
            if (it < total) {
                throw ApiException(
                    GenericErrorCode.VALIDATION_FAILED,
                    fieldErrors = listOf(FieldError(CASH_TENDERED, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to total))),
                )
            }
        }

        // Step 6: the consumer-final limit (BR-TAX-004), the credit limit under the customer's lock (BR-SAL-004, BR-SAL-011).
        if (customer.finalConsumer) {
            val limit = checkNotNull(parameters.finalConsumerLimit(command.saleDate)) { "a limit from the first sale date on" }
            if (total >= limit) throw ApiException(SalErrorCode.SAL_FINAL_CONSUMER_LIMIT, mapOf("limit" to limit, "total" to total)) // E9
        }
        val dueDate =
            if (credit) {
                val balance = storedBalance(customer.id)
                if (balance + total > customer.creditLimit) {
                    throw ApiException(
                        SalErrorCode.SAL_CREDIT_LIMIT_EXCEEDED,
                        mapOf("limit" to customer.creditLimit, "balance" to balance, "total" to total),
                    ) // E7
                }
                command.saleDate.plusDays(customer.creditDays.toLong())
            } else {
                command.saleDate
            }

        // Step 7: the accounts (BR-SAL-014, BR-SAL-015). E11 first: the customer's own accounts the posting uses (BR-CLI-012),
        // the IVA debit one first; then E10: each role the posting needs where the customer names none.
        listOfNotNull(
            customer.vatDebitAccountId?.takeIf { vatTotal > 0 }?.let { CustomerAccount.VAT_DEBIT to it },
            customer.receivablesAccountId?.takeIf { credit }?.let { CustomerAccount.RECEIVABLES to it },
            customer.salesAccountId?.let { CustomerAccount.SALES to it },
        ).firstOrNull { (kind, account) -> !customerAccounts.allowed(kind, account) }
            ?.let { (kind, account) ->
                throw ApiException(
                    SalErrorCode.SAL_CUSTOMER_ACCOUNT_NOT_ALLOWED,
                    mapOf("field" to kind.field, "account" to accounts.find(listOf(account)).getValue(account).code),
                )
            }
        val debitAccount =
            when {
                credit -> customer.receivablesAccountId ?: roleAccount(ROLE_RECEIVABLES)
                bank != null -> bank.ledgerAccountId
                command.receivedIn is ReceivedIn.Card -> roleAccount(ROLE_CARD_RECEIVABLES) // 7d, BR-POS-003
                else -> roleAccount(ROLE_CASH)
            }
        // Slice 12b (BR-SAL-014, BR-SAL-015, BR-INV-015): each line's accounts and business line from its item, read plainly (they
        // follow the item at each posting); the customer's own sales account first (D3). E10 in the order the roles were asked.
        val items = itemAccounts.posting(priced.map { it.line.productId }.distinct())

        fun item(line: Priced) = items.getValue(line.line.productId)
        val salesAccounts =
            priced.map { customer.salesAccountId ?: item(it).salesAccountId ?: roleAccount(ROLE_SALES) }
        val vatAccount = if (vatTotal > 0) customer.vatDebitAccountId ?: roleAccount(ROLE_VAT_DEBIT) else null
        priced.filter { it.kind == PRODUCT }.let { goods ->
            if (goods.any { item(it).costAccountId == null }) roleAccount(ROLE_COST_OF_SALES)
            if (goods.any { item(it).inventoryAccountId == null }) roleAccount(ROLE_INVENTORY)
        }

        // Step 7, A6 (BR-TRE-008): the bank account locked as the lock order says, checked again under the lock.
        if (bank != null) {
            val locked =
                if (!bank.hasMovements) {
                    bankAccounts.markUsed(bank.id, bank.ledgerAccountId, session.userId)
                } else {
                    bankAccounts.find(listOf(bank.id), forShare = true)[bank.id]
                }
            val code =
                when {
                    locked == null || !locked.active -> FieldErrorCode.REFERENCE_INACTIVE
                    locked.ledgerAccountId != bank.ledgerAccountId || locked.currency != CURRENCY -> FieldErrorCode.REFERENCE_NOT_ALLOWED
                    else -> null
                }
            if (code != null) {
                throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = listOf(FieldError(BANK_ACCOUNT_ID, code)))
            }
        }

        // Step 8: the stock date and the number.
        val now = clock.instant()
        val stockDate = now.atZone(BusinessDate.ZONE).toLocalDate()
        val number = numbers.next(SERIES, command.saleDate.year)
        val id = UuidV7.generate(now)
        val document = DocumentRef(DocumentType.SALE, id)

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

        // BR-DIM-002 as revised (D3b): a line that names an item carries the item's business line, else the sale's.
        fun lineOf(line: Priced) = item(line).businessLineId ?: command.businessLineId

        // Step 9: the sale entry: the debit of the total, a credit per line with a base, the IVA.
        // A card sale's debit says what it waits for, as the prototype writes it (postSale38 L10974; parity-7d P9, parity-10a P8).
        val debitDescription = CARD_DEBIT_DESCRIPTION.takeIf { command.receivedIn is ReceivedIn.Card }
        val concept =
            ("Venta $number · $receiverName" + if (customer.vatExempt) " · Cliente exento IVA" else "").take(MAX_CONCEPT)
        val entry =
            postings.post(
                PostingCommand(
                    document = document,
                    purpose = PostingPurpose.MAIN,
                    type = ENTRY_TYPE,
                    date = command.saleDate,
                    concept = concept,
                    reference = number,
                    lines =
                        listOf(posting(debitAccount, total, 0, debitDescription)) +
                            priced.withIndex().filter { it.value.figures.base > 0 }.map { (index, line) ->
                                posting(salesAccounts[index], 0, line.figures.base, line.name, lineOf(line))
                            } +
                            listOfNotNull(vatAccount?.let { posting(it, 0, vatTotal, null) }),
                    actor = session.userId,
                ),
            )

        // Step 10: the stock of the product lines, at the average cost (BR-INV-013).
        val stockDocument = StockDocument(StockDocumentType.SALE, id, number)
        val goodsLines = priced.withIndex().filter { it.value.kind == PRODUCT }
        val exitValues =
            stock.saleOut(
                stockDocument,
                command.branchId,
                stockDate,
                goodsLines.map { StockExitLine(it.value.line.productId, it.value.line.quantity) },
                session.userId,
            )
        val costs = goodsLines.withIndex().associate { (position, line) -> line.index to exitValues[position] }

        // The inventory accounts the exits fixed, read under the products' locks `saleOut` took.
        val fixed = itemAccounts.posting(goodsLines.map { it.value.line.productId }.distinct())

        // Step 11: the cost entry when some cost is above 0 (BR-SAL-015).
        val costEntry =
            costs.values.filter { it > 0 }.takeIf { it.isNotEmpty() }?.let {
                postings.post(
                    PostingCommand(
                        document = document,
                        purpose = PostingPurpose.COST,
                        type = ENTRY_TYPE,
                        date = command.saleDate,
                        concept = "Costo de venta $number",
                        reference = number,
                        // BR-SAL-015 as revised (slice 12b): per line with a cost, in line order, its item's cost account debited and
                        // its product's fixed inventory account credited (the exit above fixed it under the product's lock).
                        lines =
                            costs.entries
                                .sortedBy { it.key }
                                .filter { it.value > 0 }
                                .flatMap { (index, cost) ->
                                    val line = priced[index]
                                    val inventory = fixed.getValue(line.line.productId).inventoryAccountId
                                    listOf(
                                        posting(checkNotNull(item(line).costAccountId), cost, 0, line.name, lineOf(line)),
                                        posting(checkNotNull(inventory), 0, cost, line.name, lineOf(line)),
                                    )
                                },
                        actor = session.userId,
                    ),
                )
            }

        // Step 12: the sale, its lines (the balance trigger raises customer_balance on credit), its outbox row, the audit event.
        val tenant = TenantContext.require()
        jdbc
            .sql(
                "INSERT INTO sale (id, tenant_id, number, customer_id, receiver_nit, receiver_name, sale_date, due_date, stock_date, " +
                    "branch_id, cost_center_id, business_line_id, project_id, condition, bank_account_id, received_in, cash_session_id, " +
                    "cash_tendered, debit_account_id, vat_exempt, " +
                    "exemption_document, vat_rate_bp, subtotal, discount, total, base_total, vat_total, goods_base, services_base, " +
                    "line_count, notes, entry_id, cost_entry_id, created_at, created_by, updated_at, updated_by) VALUES (:id, :tenant, " +
                    ":number, :customer, :receiverNit, :receiverName, :saleDate, :dueDate, :stockDate, :branch, :costCenter, " +
                    ":businessLine, :project, :condition, :bank, :receivedIn, :cashSession, :cashTendered, :debit, :exempt, :exemption, " +
                    ":rate, :subtotal, :discount, :total, " +
                    ":base, :vat, :goods, :services, :lineCount, :notes, :entry, :costEntry, :now, :user, :now, :user)",
            ).params(
                mapOf(
                    "id" to id,
                    "tenant" to tenant,
                    "number" to number,
                    "customer" to customer.id,
                    "receiverNit" to receiverNit,
                    "receiverName" to receiverName,
                    "saleDate" to command.saleDate,
                    "dueDate" to dueDate,
                    "stockDate" to stockDate,
                    "branch" to command.branchId,
                    "costCenter" to command.costCenterId,
                    "businessLine" to command.businessLineId,
                    "project" to command.projectId,
                    "condition" to command.condition.name,
                    "bank" to bank?.id,
                    "receivedIn" to
                        when (command.receivedIn) {
                            null -> null
                            ReceivedIn.Cash -> SaleReads.RECEIVED_CASH
                            ReceivedIn.Card -> SaleReads.RECEIVED_CARD
                            is ReceivedIn.Bank -> SaleReads.RECEIVED_BANK
                        },
                    "cashSession" to cashSession?.id,
                    "cashTendered" to command.cashTendered,
                    "debit" to debitAccount,
                    "exempt" to customer.vatExempt,
                    "exemption" to if (customer.vatExempt) customer.exemptionDocument else null,
                    "rate" to rate,
                    "subtotal" to subtotal,
                    "discount" to command.discount,
                    "total" to total,
                    "base" to baseTotal,
                    "vat" to vatTotal,
                    "goods" to goodsBase,
                    "services" to servicesBase,
                    "lineCount" to priced.size,
                    "notes" to command.notes,
                    "entry" to entry.id,
                    "costEntry" to costEntry?.id,
                    "now" to now.toSqlTimestamp(),
                    "user" to session.userId,
                ),
            ).update()
        priced.forEachIndexed { index, it ->
            jdbc
                .sql(
                    "INSERT INTO sale_line (tenant_id, sale_id, line_no, product_id, product_kind, description, quantity, list_price, " +
                        "unit_price, discount, base, vat, cost) VALUES (:tenant, " +
                        ":sale, :lineNo, :product, :kind, :description, :quantity, " +
                        ":listPrice, :unitPrice, :discount, :base, :vat, :cost)",
                ).params(
                    mapOf(
                        "tenant" to tenant,
                        "sale" to id,
                        "lineNo" to index + 1,
                        "product" to it.line.productId,
                        "kind" to it.kind,
                        "description" to it.line.description,
                        "quantity" to it.line.quantity,
                        "listPrice" to it.listPrice,
                        "unitPrice" to it.unitPrice,
                        "discount" to it.figures.discount,
                        "base" to it.figures.base,
                        "vat" to it.figures.vat,
                        "cost" to costs[index],
                    ),
                ).update()
        }
        // The row is inserted claimed by this request (ADR-0018): nothing else certifies the sale until the request's own attempt
        // ends or its claim expires.
        outbox.openClaimed(id, OutboxAction.CERTIFY, now)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "sale.issue",
                entityType = ENTITY,
                entityId = id,
                after =
                    mapOf(
                        "number" to number,
                        "customer" to customer.code,
                        "receiverNit" to receiverNit,
                        "saleDate" to command.saleDate.toString(),
                        "condition" to command.condition.name,
                        "total" to total,
                        "discount" to command.discount,
                        "base" to baseTotal,
                        "vat" to vatTotal,
                        "lineCount" to priced.size,
                        "branch" to code(values, DimensionKind.BRANCH, command.branchId),
                        "costCenter" to command.costCenterId?.let { code(values, DimensionKind.COST_CENTER, it) },
                        "businessLine" to command.businessLineId?.let { code(values, DimensionKind.BUSINESS_LINE, it) },
                        "project" to command.projectId?.let { code(values, DimensionKind.PROJECT, it) },
                        "receivedIn" to
                            when {
                                credit -> null
                                bank != null -> bank.name
                                command.receivedIn is ReceivedIn.Card -> SaleReads.RECEIVED_CARD
                                else -> SaleReads.RECEIVED_CASH
                            },
                        "cashSession" to cashSession?.number,
                        "cashTendered" to command.cashTendered,
                        "entry" to entry.number,
                        "costEntry" to costEntry?.number,
                    ),
            ),
        )
        return reads.detail(checkNotNull(reads.find(id, lock = false)), session.permissions)
    }

    // ---- UC-SAL-004 ---------------------------------------------------------------------------------------------------------------

    /**
     * UC-SAL-004 step 4: the local checks and the mark, in the transaction of the idempotent request. [certifiedFrom] is the version
     * of a pending sale this request's own `find` just certified (A3): the client's `If-Match` is accepted when it was that version.
     */
    @Transactional
    fun requestVoid(
        id: UUID,
        expectedVersion: Long,
        certifiedFrom: Long?,
        reason: String,
        session: CurrentSession,
    ): SaleResponse {
        val row = reads.find(id, lock = true) ?: throw notFound() // E2
        refuseVoidByAuthor(DocumentType.SALE, row.createdBy, session.userId) // E15, BR-APR-007: the issuer (also before A3, below)
        if (row.felStatus == FelStatus.PENDIENTE) throw ApiException(SalErrorCode.SAL_FEL_PENDING) // E4
        if (row.status != SaleStatus.EMITIDA || row.felStatus != FelStatus.CERTIFICADO) {
            throw ApiException(SalErrorCode.SAL_STATUS_INVALID, mapOf("status" to row.status.name, "felStatus" to row.felStatus.name)) // E3
        }
        // E9; A3: the version read while pending, only when this request's find certified it (one version up since).
        val accepted =
            row.version == expectedVersion ||
                (certifiedFrom != null && expectedVersion == certifiedFrom && row.version == certifiedFrom + 1)
        if (!accepted) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to row.version))
        val now = clock.instant()
        val until = parameters.dteCancellationDeadline(row.saleDate)
        if (now.atZone(BusinessDate.ZONE).toLocalDate().isAfter(until)) {
            throw ApiException(SalErrorCode.SAL_VOID_WINDOW_CLOSED, mapOf("until" to until.toString())) // E5
        }
        // E6 (BR-SAL-009, 7b-2): no posted receipt applies to it, read under the sale's lock, which every receipt writer takes first.
        val collected = collections.collected(listOf(id))[id] ?: 0
        if (collected > 0) {
            throw ApiException(SalErrorCode.SAL_HAS_COLLECTIONS, mapOf("balance" to row.balance(collected), "total" to row.total))
        }
        postings.checkVoid(DocumentRef(DocumentType.SALE, id)) // E7, the period held shared to the end of this transaction
        val updated =
            jdbc
                .sql(
                    "UPDATE sale SET fel_status = 'ANULACION_PENDIENTE', void_reason = :reason, void_requested_at = :now, " +
                        "void_requested_by = :user, updated_at = :now, updated_by = :user, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version AND fel_status = 'CERTIFICADO'",
                ).param("reason", reason)
                .param("now", now.toSqlTimestamp())
                .param("user", session.userId)
                .param("tenant", TenantContext.require())
                .param("id", id)
                .param("version", row.version)
                .update()
        check(updated == 1) { "the sale was locked, so the conditional update must find it" }
        outbox.openClaimed(id, OutboxAction.CANCEL, now)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "sale.void_request",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("number" to row.number, "felStatus" to row.felStatus.name),
                after = mapOf("number" to row.number, "felStatus" to FelStatus.ANULACION_PENDIENTE.name, "reason" to reason),
                severity = AuditSeverity.WARNING,
            ),
        )
        return reads.detail(checkNotNull(reads.find(id, lock = false)), session.permissions)
    }

    // ---- helpers ------------------------------------------------------------------------------------------------------------------

    private fun code(
        found: Map<DimensionKind, Map<UUID, com.bbacore.org.api.DimensionRef>>,
        kind: DimensionKind,
        id: UUID,
    ): String = found.getValue(kind).getValue(id).code

    private fun bankError(bank: BankAccountRef?): FieldErrorCode? =
        when {
            bank == null -> FieldErrorCode.REFERENCE_NOT_FOUND
            bank.currency != CURRENCY -> FieldErrorCode.REFERENCE_NOT_ALLOWED
            !bank.active -> FieldErrorCode.REFERENCE_INACTIVE
            else -> null
        }

    private fun roleAccount(role: String): UUID =
        systemAccounts.accountFor(role) ?: throw ApiException(SalErrorCode.SAL_SYSTEM_ACCOUNT_MISSING, mapOf("role" to role)) // E10

    /** C-005: the stored balance, read under the customer's lock (every credit writer holds it). */
    private fun storedBalance(customerId: UUID): Long =
        jdbc
            .sql("SELECT balance FROM customer_balance WHERE tenant_id = :tenant AND customer_id = :customer")
            .param("tenant", TenantContext.require())
            .param("customer", customerId)
            .query(Long::class.java)
            .optional()
            .orElse(0L)

    private fun notFound() = ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun like(text: String) = "%" + text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"

    private fun fold(text: String): String = text.lowercase().map { ACCENTS[it] ?: it }.joinToString("")

    companion object {
        const val ENTITY = "sale"
        const val SERIES = "VTA"
        const val ENTRY_TYPE = "VE"
        const val CUSTOMER_ID = "customerId"
        const val DISCOUNT = "discount"
        const val LINES = "lines"
        const val BANK_ACCOUNT_ID = "receivedIn.bankAccountId"
        const val CASH_TENDERED = "cashTendered"
        const val CURRENCY = "GTQ"
        const val PRODUCT = "PRODUCTO"
        const val SERVICE = "SERVICIO"
        const val FINAL_CONSUMER_NIT = "CF"
        const val FINAL_CONSUMER_NAME = "Consumidor Final"
        const val MAX_AMOUNT = 1_000_000_000_000L
        private const val MAX_CONCEPT = 200
        private const val CUSTOMER_ACTIVE = "ACTIVO"
        private const val ROLE_RECEIVABLES = "RECEIVABLES"
        private const val ROLE_CASH = "CASH"
        private const val ROLE_CARD_RECEIVABLES = "CARD_RECEIVABLES"
        private const val CARD_DEBIT_DESCRIPTION = "Cobro tarjeta pendiente de liquidación"
        private const val ROLE_SALES = "SALES"
        private const val ROLE_VAT_DEBIT = "VAT_DEBIT"
        private const val ROLE_COST_OF_SALES = "COST_OF_SALES"
        private const val ROLE_INVENTORY = "INVENTORY"
        private val OPEN_FEL = setOf(FelStatus.PENDIENTE, FelStatus.ANULACION_PENDIENTE)
        private val ACCENTS = mapOf('á' to 'a', 'é' to 'e', 'í' to 'i', 'ó' to 'o', 'ú' to 'u', 'ü' to 'u', 'ñ' to 'n')

        /** The body field of each dimension kind. */
        val DIMENSION_FIELD =
            linkedMapOf(
                DimensionKind.BRANCH to "branchId",
                DimensionKind.COST_CENTER to "costCenterId",
                DimensionKind.BUSINESS_LINE to "businessLineId",
                DimensionKind.PROJECT to "projectId",
            )
    }
}
