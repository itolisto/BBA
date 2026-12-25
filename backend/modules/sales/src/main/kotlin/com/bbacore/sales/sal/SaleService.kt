package com.bbacore.sales.sal

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditSeverity
import com.bbacore.audit.api.AuditWriter
import com.bbacore.auth.api.CoSignUse
import com.bbacore.auth.api.CoSignatureRefused
import com.bbacore.auth.api.CoSignatures
import com.bbacore.inventory.api.ItemAccounts
import com.bbacore.inventory.api.ItemPostingAccounts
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
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.time.BusinessDate
import com.bbacore.sales.api.FixedAssetSales
import com.bbacore.sales.api.SaleAsset
import com.bbacore.sales.api.SaleAssetLine
import com.bbacore.sales.api.SoldAssetLine
import com.bbacore.sales.api.SoldAssets
import com.bbacore.sales.pos.CashSessions
import com.bbacore.sales.pos.PosErrorCode
import com.bbacore.sales.pos.PosPermissions
import com.bbacore.sales.quote.QuoteService
import com.bbacore.tax.api.SalesParameters
import com.bbacore.tax.api.TaxRates
import com.bbacore.treasury.api.BankAccountRef
import com.bbacore.treasury.api.BankAccounts
import org.springframework.beans.factory.ObjectProvider
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Clock
import java.util.UUID

/**
 * UC-SAL-001..004: sale invoices. Plain SQL with a lock and a conditional update for every write, as the other guarded documents
 * (backend/CLAUDE.md, "Persistence"); the database keeps the same rules (migration `sal_sale`). Issuing one posts its sale and cost
 * entries through `ledger.api.Postings`, takes its stock out through `inventory.api.StockEntries` and, on credit, raises the
 * customer's balance (the definer trigger), in one transaction (ADR-0016); the certifier is asked after the commit ([SaleFel]).
 *
 * Lock order (UseCase-SAL.md, "Lock order"). Issue: (slice 15a) a conversion's quote `FOR NO KEY UPDATE` first, (slice 14f) the
 * advances the sale applies `FOR NO KEY UPDATE` in id order, then the customer (`Customers.lock` on credit, `Customers.share` for cash) before
 * anything that references it, the dimension values `FOR SHARE`, the service products `FOR SHARE` (slice 12a stage 2b), (7d) for a sale in Caja or by card the issuer's open cash session
 * `FOR SHARE` (UseCase-POS.md, "Lock order"), the bank account (`markUsed` or `FOR SHARE`), (slice 12d) the co-signatures
 * `FOR UPDATE` (the discount's, then the lines' in line order), the `VTA` counter,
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
    /** V344 T-REF stage 6: the money on a sale as its void sees it, and where it goes. */
    private val voidMoney: SaleVoidMoney,
    private val payables: SaleRefundPayables,
    private val refundHolds: CustomerRefundHolds,
    private val cashSessions: CashSessions,
    private val coSignatures: CoSignatures,
    private val quotes: QuoteService,
    private val issuers: SaleIssuerSnapshot,
    private val advances: SaleAdvances,
    private val saleContracts: SaleContracts,
    private val storeCreditPlans: StoreCreditPlanService,
    private val fixedAssets: ObjectProvider<FixedAssetSales>,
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
        filter.quoteId?.let {
            conditions += "quote_id = :quote"
            params["quote"] = it
        }
        filter.open?.let {
            // A2 (7b-2): the balance read per sale through receipt_application_sale_idx.
            conditions += if (it) SaleCollections.OPEN else "NOT ${SaleCollections.OPEN}"
        }
        filter.creditable?.let {
            // T-REF stage 4 (BR-SAL-050): a paid sale takes a credit note too, so the note's form asks for this, not for `open`.
            conditions += if (it) SaleCollections.CREDITABLE else "NOT ${SaleCollections.CREDITABLE}"
        }
        filter.q?.let { text ->
            val authorisation = JsonBody.parseUuid(text)
            if (authorisation != null) {
                // V344 N-107: a whole authorisation number finds its DTE alone, through sale_fel_uuid_key.
                conditions += "fel_uuid = :felUuid"
                params["felUuid"] = authorisation
            } else {
                // The VTA number, the DTE's series and number ("series-number", or either alone) or the receiver's name anywhere,
                // ignoring case and accents; the NIT when the text normalises to one.
                val searched =
                    mutableListOf(
                        "number ILIKE :q ESCAPE '\\'",
                        "(fel_series || '-' || fel_number) ILIKE :q ESCAPE '\\'",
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
     * The FEL state of [id] (null when it is not a sale of the tenant), read before a void's transaction (UC-SAL-004 A3). The void is
     * refused first when `sale.void_till` alone does not cover the sale (E1, V344:R-74a) and when the voider issued it (E15,
     * BR-APR-007), so neither attempt asks a certifier. What the sale is never changes after the insert (sale_guard), so this read
     * needs no lock; the cash session's state is read only while the sale is pending, the one case the certifier is asked before
     * `requestVoid` (a replay of a void already asked is never pending, so its stored answer is given whatever the session is now).
     * `requestVoid` checks it all again under the lock.
     */
    @Transactional(readOnly = true)
    fun felStatusForVoid(
        id: UUID,
        goods: GoodsStatement,
        session: CurrentSession,
    ): FelStatus? =
        reads.find(id, lock = false)?.let {
            if (voidsAtTillOnly(session)) requireTillVoid(it, sessionMustBeOpen = it.felStatus == FelStatus.PENDIENTE, share = false)
            refuseVoidByAuthor(DocumentType.SALE, it.createdBy, session.userId)
            // E23, only where a void can follow: any other state is answered by E3, and a replay (never voidable) by its stored answer.
            if (it.voidable) checkVoidGoods(it, goods)
            it.felStatus
        }

    /**
     * UC-SAL-004 E23 (V344:N-103b, BR-SAL-039): a void that puts units back in stock says what happened to them, as a credit note does;
     * a cash sale counted in a cash session, whose cash goes back from the drawer, may leave the receipt out. It reads only facts fixed
     * at the sale's issue (its lines, how it was paid), so it holds as read before the lock too.
     */
    private fun checkVoidGoods(
        row: SaleRow,
        goods: GoodsStatement,
    ) {
        val cashAtTill =
            row.condition == SaleCondition.CONTADO &&
                row.cashSessionId != null &&
                (row.receivedIn ?: SaleReads.RECEIVED_CASH) == SaleReads.RECEIVED_CASH
        val errors = goodsErrors(goods, unitsBack = row.id in reads.withGoods(listOf(row.id)), referenceOptional = cashAtTill)
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
    }

    /** UC-SAL-004 E1: the controller let them in without `sale.void`, so by `sale.void_till` and `sale.read`. */
    private fun voidsAtTillOnly(session: CurrentSession) = SalPermissions.SALE_VOID !in session.permissions

    /** Whether [row] was sold to the consumer final, by its customer (V344:R-74, R-76b): a CF sale's receiver derives from that flag. */
    private fun finalConsumer(row: SaleRow): Boolean = customers.find(listOf(row.customerId)).getValue(row.customerId).finalConsumer

    /**
     * V344:R-74a (BR-POS-005): `sale.void_till` covers a `CONTADO` sale to the consumer final paid whole in cash and counted in a cash
     * session, while that session is `ABIERTA`. Any other sale answers as to a person who may not void: 403 `sale.void`. With [share]
     * the session stays locked to the end of the transaction (lock order: the sale, then its session); once the void is asked the
     * close is refused by the pending cancellation (BR-POS-006) until the sale is reversed or certified again.
     */
    private fun requireTillVoid(
        row: SaleRow,
        sessionMustBeOpen: Boolean,
        share: Boolean,
    ) {
        val countedIn =
            row.cashSessionId?.takeIf {
                row.condition == SaleCondition.CONTADO &&
                    row.bankAccountId == null &&
                    (row.receivedIn ?: SaleReads.RECEIVED_CASH) == SaleReads.RECEIVED_CASH &&
                    finalConsumer(row)
            }
        if (countedIn == null || (sessionMustBeOpen && !cashSessions.isOpen(countedIn, share))) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to SalPermissions.SALE_VOID))
        }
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
        /** Slice 19c: what `assets` answered for an asset line, else null. */
        val asset: SaleAsset? = null,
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
        // person whose permission was removed with a session still open cannot keep counting in it. A SOCIO's credit sale is counted
        // in one too (T-PRICE stage 5), so it asks the same once the customer is read (step 4, below).
        // Slice 15b stage 3 (BR-POS-012): a mixed sale is counted as a sale in Caja or by card.
        val countedInCash =
            !credit &&
                (command.receivedIn is ReceivedIn.Cash || command.receivedIn is ReceivedIn.Card || command.receivedIn is ReceivedIn.Mixed)
        if (countedInCash && PosPermissions.CASH_OPERATE !in session.permissions) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to PosPermissions.CASH_OPERATE))
        }

        // E31 (23e, BR-INT-013): with a real certifier, the issuer and the branch's establishment must be known before anything is
        // locked or posted; the snapshot is written with the sale (ADR-0018 amendment 3).
        val issuer = issuers.take(command.branchId)

        // Step 3a (15a, BR-SAL-031): the quote the sale converts, locked before the sale's own locks; E24, E25.
        val quoteNumber = command.quoteId?.let { quotes.lockForSale(it, command.customerId) }

        // Step 3b (slice 14f, BR-SAL-033, BR-SAL-034): an advance applies none (E30 ADVANCE_SALE); the advances the sale applies,
        // locked `FOR NO KEY UPDATE` in id order after the quote and before the customer (a sale's void or rejection locks the sale,
        // then the customer), each one that is not an advance of the company answered as a reference not found.
        val advance = command.kind == SaleKind.ANTICIPO
        if (advance && command.advanceApplications.isNotEmpty()) {
            throw ApiException(SalErrorCode.SAL_ADVANCE_NOT_APPLICABLE, mapOf("reason" to REASON_ADVANCE_SALE))
        }
        val appliedAdvances = advances.lock(command.advanceApplications.map { it.advanceSaleId })
        command.advanceApplications
            .withIndex()
            .filter { it.value.advanceSaleId !in appliedAdvances }
            .map { FieldError("$ADVANCE_APPLICATIONS[${it.index}].$ADVANCE_SALE_ID", FieldErrorCode.REFERENCE_NOT_FOUND) }
            .takeIf { it.isNotEmpty() }
            ?.let { throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = it) }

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
            // E6 (T-AR, BR-SAL-004 as revised): a segment that buys on cash only (BR-CLI-013), or a customer without credit.
            val reason = if (customer.segment in CASH_ONLY_SEGMENTS) CREDIT_REFUSED_SEGMENT else CREDIT_REFUSED_NO_CREDIT
            throw ApiException(SalErrorCode.SAL_CREDIT_NOT_ALLOWED, mapOf("customer" to customer.code, "reason" to reason)) // E6
        }
        // T-PRICE stage 5 (BR-POS-004 as revised, user decision 2026-12-08): a SOCIO's credit sale is counted in its issuer's open
        // cash session whatever its discount, so its issuer holds cash.operate now (E18, the same test as a sale in Caja).
        val assetSale = command.assetSale
        // BR-AST-017: an asset sale is never counted in a session
        val socioCredit = credit && customer.segment == SEGMENT_SOCIO && !assetSale
        if (socioCredit && PosPermissions.CASH_OPERATE !in session.permissions) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to PosPermissions.CASH_OPERATE))
        }
        val validUntil = customer.exemptionValidUntil
        if (customer.vatExempt && validUntil != null && validUntil.isBefore(command.saleDate)) {
            throw ApiException(SalErrorCode.SAL_EXEMPTION_EXPIRED, mapOf("validUntil" to validUntil.toString())) // E8
        }
        // Slice 14f (BR-SAL-033, Claude's decision, Draft): the consumer final takes no advance, which only its own customer applies.
        if (advance && customer.finalConsumer) {
            throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = listOf(FieldError(KIND, FieldErrorCode.NOT_ALLOWED_VALUE)))
        }
        // E30, E29 (BR-SAL-034): each advance of this customer, live and certified, dated on or before the sale, within its balance
        // read under its lock.
        command.advanceApplications.forEachIndexed { index, application ->
            val row = appliedAdvances.getValue(application.advanceSaleId)
            val where = mapOf("line" to index + 1, "advance" to row.number)
            val reason =
                when {
                    row.customerId != customer.id -> REASON_OTHER_CUSTOMER
                    row.status != SaleStatus.EMITIDA || row.felStatus != FelStatus.CERTIFICADO -> REASON_NOT_CERTIFIED
                    row.saleDate.isAfter(command.saleDate) -> REASON_LATER_DATE
                    else -> null
                }
            if (reason != null) throw ApiException(SalErrorCode.SAL_ADVANCE_NOT_APPLICABLE, where + ("reason" to reason))
            if (application.amount > row.balance) {
                throw ApiException(SalErrorCode.SAL_ADVANCE_ABOVE_BALANCE, where + ("available" to row.balance))
            }
        }
        // Slice 21b (BR-BIL-012, E28, A16): the contract the sale names, read after the customer's lock; its project comes before none.
        val contractSale = saleContracts.resolve(command, customer.id)
        val projectId = command.projectId ?: contractSale?.contract?.projectId
        val receiverNit = if (customer.finalConsumer) FINAL_CONSUMER_NIT else customer.nit
        // T-AR (BR-CLI-002 as revised): the kind of the receiver's identification, copied from the customer; CF for the consumer final.
        val receiverIdKind = if (customer.finalConsumer) FINAL_CONSUMER_KIND else customer.idKind
        val receiverName = if (customer.finalConsumer) FINAL_CONSUMER_NAME else customer.legalName

        // Step 5: the dimension values shared; the products and the bank account read (the stock trigger, the ledger and markUsed
        // check them again under their locks).
        val errors = mutableListOf<FieldError>()
        val wanted =
            listOfNotNull(
                DimensionKind.BRANCH to command.branchId,
                command.costCenterId?.let { DimensionKind.COST_CENTER to it },
                command.businessLineId?.let { DimensionKind.BUSINESS_LINE to it },
                projectId?.let { DimensionKind.PROJECT to it },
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
        command.lines.forEachIndexed { index, line ->
            if (line.productId == null) return@forEachIndexed // an asset line: `assets` answers for it (BR-AST-017)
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
            val product = found[line.productId] ?: return@forEachIndexed
            if (!product.sellable) throw productNotForSale(product.code, index + 1)
        }
        // BR-INV-010 (slice 12a stage 2b): the services shared from here, so their kind cannot change before the commit; one that
        // is a good under the lock answers INV_PRODUCT_KIND_CHANGED (E19). The goods are locked by `StockEntries.saleOut` in step
        // 10, never shared first (two sales would each hold a share and wait to upgrade it).
        products.shareServices(found.values.filter { it.kind == SERVICE }.map { it.id })

        // Step 5: the list prices at the sale's branch (BR-INV-024: the branch's price, else the tier, BR-INV-006), the rate
        // (BR-TAX-001) and the split (BR-SAL-005, BR-SAL-006).
        // An asset sale has no list: its line's price is the price asked, and its list price the same (BR-AST-017).
        val listPrices =
            if (assetSale || advance) {
                null // an advance's line is its amount, one unit (BR-SAL-033)
            } else {
                // Slice 21b (A16): a contract line lists at its rate in force; the other lines at the branch's price.
                val ordinary = command.lines.filter { it.contractLineId == null }
                val fromList = products.salePrices(command.branchId, ordinary.map { checkNotNull(it.productId) to it.quantity })
                contractSale?.listPrices(command.lines, fromList) ?: fromList
            }
        val priceErrors = mutableListOf<FieldError>()
        val prices =
            command.lines.mapIndexed { index, line ->
                val tier =
                    if (listPrices == null) {
                        checkNotNull(line.unitPrice) { "an asset line and an advance's line carry their price" }
                    } else {
                        checkNotNull(listPrices.lines[index]) { "every product has the tier from 0" }.unitPrice
                    }
                val price = line.unitPrice ?: tier
                if (line.unitPrice == null && price < 1) {
                    priceErrors += FieldError("lines[$index].unitPrice", FieldErrorCode.OUT_OF_RANGE, mapOf("min" to 1)) // A9
                } else if (SaleMoney.amountOf(line.quantity, price).toLong() !in 1..MAX_AMOUNT) {
                    priceErrors += FieldError("lines[$index]", FieldErrorCode.OUT_OF_RANGE, mapOf("min" to 1, "max" to MAX_AMOUNT))
                }
                tier to price
            }
        // BR-SAL-023 (slice 12d): a line at its list price names no co-signature.
        command.lines.forEachIndexed { index, line ->
            if (line.priceCosignatureId != null && prices[index].first == prices[index].second) {
                priceErrors += FieldError("$LINES[$index].$PRICE_COSIGNATURE_ID", FieldErrorCode.NOT_ALLOWED_VALUE)
            }
        }
        // BR-SAL-024 (T-PRICE stage 5): the discount of the customer's segment, which the server computes from what it holds (the
        // customer's segment, the sale's form and condition, the rate in force) and never from a flag the screen sends; a manual
        // discount on it is refused (the slice 12d list's decision 3). The session counts a sale in Caja or by card and a SOCIO's
        // credit sale (BR-POS-004).
        // BR-AST-017 (user decision 2026-12-09): an asset sale is exempt from the segment rules: no segment discount, INSTITUCIONAL
        // included, and never counted in a cash session. The controller refuses a discount on it; the database refuses both (sale_asset_sale_ck).
        val counted = countedInCash || socioCredit
        // BR-BIL-012: a sale naming a contract sells at the contract's rates, so the segment's discount does not apply.
        val segmentDiscount =
            if (listPrices == null || contractSale != null) null else segmentDiscountOf(customer.segment, counted, listPrices.rates)
        if (assetSale && (command.discount > 0 || command.discountCosignatureId != null || command.quoteId != null)) {
            priceErrors += FieldError(DISCOUNT, FieldErrorCode.NOT_ALLOWED_VALUE)
        }
        if (segmentDiscount != null) {
            if (command.discount > 0) priceErrors += FieldError(DISCOUNT, FieldErrorCode.NOT_ALLOWED_VALUE)
            if (command.discountCosignatureId != null) priceErrors += FieldError(DISCOUNT_COSIGNATURE_ID, FieldErrorCode.NOT_ALLOWED_VALUE)
        }
        if (priceErrors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = priceErrors)
        val amounts = command.lines.mapIndexed { index, line -> SaleMoney.amountOf(line.quantity, prices[index].second).toLong() }
        val subtotal = amounts.sum()
        val discount = segmentDiscount?.let { SaleMoney.segmentDiscount(subtotal, it.rateBp) } ?: command.discount
        if (discount > subtotal) {
            throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors = listOf(FieldError(DISCOUNT, FieldErrorCode.OUT_OF_RANGE, mapOf("max" to subtotal))),
            )
        }
        if (discount == subtotal) {
            throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors = listOf(FieldError(LINES, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to 1))), // a total of 0
            )
        }
        // Slice 14f (BR-SAL-034): the advances applied leave a balance of at least a cent (a sale's total is never 0).
        val advanceApplied = command.advanceApplications.sumOf { it.amount }
        if (advanceApplied > 0 && advanceApplied >= subtotal - discount) {
            throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors =
                    listOf(FieldError(ADVANCE_APPLICATIONS, FieldErrorCode.OUT_OF_RANGE, mapOf("max" to subtotal - discount - 1))),
            )
        }
        // E21 (BR-SAL-023, slice 12d): a line priced off its list price, in either direction, and a manual discount each need a
        // supervisor's co-signature; the first line without one, then the discount.
        command.lines.forEachIndexed { index, line ->
            val (list, price) = prices[index]
            if (price != list && line.priceCosignatureId == null) {
                throw ApiException(SalErrorCode.SAL_PRICE_COSIGNATURE_REQUIRED, mapOf("lineNo" to index + 1, "listPrice" to list))
            }
        }
        if (segmentDiscount == null && discount > 0 && command.discountCosignatureId == null) {
            throw ApiException(SalErrorCode.SAL_PRICE_COSIGNATURE_REQUIRED, mapOf("field" to DISCOUNT))
        }
        val discountKind =
            when {
                segmentDiscount != null -> DISCOUNT_SEGMENT
                discount > 0 -> DISCOUNT_MANUAL
                else -> DISCOUNT_NONE
            }
        val rate = checkNotNull(taxRates.vatRateBp(command.saleDate)) { "the controller refuses a date before the first rate" }
        // Slice 14f (BR-SAL-034): each application's base and IVA in its advance's proportion, within what is left of each; the
        // applied amount and its base shared among the lines as the discount is (BR-SAL-005 as widened, conflict #20).
        val splits = command.advanceApplications.map { applicationSplit(appliedAdvances.getValue(it.advanceSaleId), it.amount) }
        val advanceBase = splits.sumOf { it.base }
        val figures = SaleMoney.split(amounts, discount, rate, customer.vatExempt, advanceApplied, advanceBase)
        // BR-AST-017 (slice 19c): `assets` checks each asset sellable on the sale's date at its price and locks it, after the customer
        // and before the counter and the ledger (the lock order of the 19c list); a line of an asset copies its code and description.
        val sellable =
            if (assetSale) {
                fixedAssets()
                    .prepare(
                        command.lines.mapIndexed {
                            index,
                            line,
                            ->
                            SaleAssetLine(checkNotNull(line.fixedAssetId), prices[index].second)
                        },
                        command.saleDate,
                    )
            } else {
                emptyList()
            }
        val priced =
            command.lines.mapIndexed { index, line ->
                val product = line.productId?.let { found.getValue(it) }
                if (advance) {
                    val text = checkNotNull(line.description) { "an advance's line has its description" }
                    Priced(line, ADVANCE, text, prices[index].first, prices[index].second, figures[index])
                } else if (product == null) {
                    val asset = sellable[index]
                    Priced(line, ASSET, asset.description, prices[index].first, prices[index].second, figures[index], asset)
                } else {
                    Priced(line, product.kind, product.name, prices[index].first, prices[index].second, figures[index])
                }
            }
        val total = subtotal - discount - advanceApplied
        val baseTotal = figures.sumOf { it.base }
        val vatTotal = figures.sumOf { it.vat }
        val goodsBase = priced.filter { it.kind == PRODUCT || it.kind == ASSET }.sumOf { it.figures.base }
        val servicesBase = baseTotal - goodsBase

        // Step 5, 7d (BR-POS-004, E18): a sale in Caja or by card needs the issuer's open cash session at the branch, shared until
        // the commit, before any number is taken; with the cash tendered, at least the total (BR-POS-003, E2).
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
        // Slice 15b stage 3 (BR-POS-012, E27): a mixed sale's parts add up exactly to the total the server computed, its segment
        // discount taken; no change.
        (command.receivedIn as? ReceivedIn.Mixed)?.let {
            if (it.cashAmount + it.cardAmount != total) {
                throw ApiException(
                    SalErrorCode.SAL_MIXED_SUM_MISMATCH,
                    mapOf("total" to total, "cashAmount" to it.cashAmount, "cardAmount" to it.cardAmount),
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
            // an asset's revenue is its own role's, an advance's credit the CUSTOMER_ADVANCES role's (BR-SAL-033)
            customer.salesAccountId?.takeUnless { assetSale || advance }?.let { CustomerAccount.SALES to it },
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
        // Slice 15b stage 3 (BR-POS-012, BR-SAL-014): a mixed sale's card part, line 2 of its entry.
        val mixed = command.receivedIn as? ReceivedIn.Mixed
        val cardPartAccount = mixed?.let { roleAccount(ROLE_CARD_RECEIVABLES) }
        // Slice 14f (BR-SAL-033, BR-SAL-034): an advance credits its base, and a sale applying advances debits their base, to the
        // account the CUSTOMER_ADVANCES role names (E10).
        val advancesAccount = if (advance || advanceBase > 0) roleAccount(ROLE_CUSTOMER_ADVANCES) else null
        // Slice 12b (BR-SAL-014, BR-SAL-015, BR-INV-015): each line's accounts and business line from its item, read plainly (they
        // follow the item at each posting), at the sale's branch (T-PRICE stage 4, R-21 b). The item's sales account first (its
        // own, its node's for the branch, its node's); the customer's own only where the item's would be the role's (D3 narrowed,
        // BR-SAL-014 as revised); else the role's. E10 in the order the roles were asked.
        val items = itemAccounts.posting(priced.mapNotNull { it.line.productId }.distinct(), command.branchId)

        fun item(line: Priced) = items.getValue(checkNotNull(line.line.productId))
        val assetRevenue = if (assetSale) roleAccount(ROLE_ASSET_SALE_REVENUE) else null // BR-AST-017, E10
        val salesAccounts =
            priced.map {
                if (it.asset != null) return@map checkNotNull(assetRevenue)
                if (it.kind == ADVANCE) return@map checkNotNull(advancesAccount)
                val accounts = item(it)
                accounts.salesAccountId?.takeIf { accounts.salesAccountSource != ItemPostingAccounts.SOURCE_ROLE }
                    ?: customer.salesAccountId
                    ?: accounts.salesAccountId
                    ?: roleAccount(ROLE_SALES)
            }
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

        // Step 8: the co-signatures (slice 12d, BR-SAL-023, BR-AUTH-011), each locked and used by this sale, the discount's first,
        // then the lines' in line order, after the bank account and before the number (UseCase-SAL.md, "Lock order"); then the
        // stock date and the number.
        val now = clock.instant()
        val id = UuidV7.generate(now)
        command.discountCosignatureId?.let { proof ->
            use(
                proof,
                SaleCoSignBounds.SALE_DISCOUNT,
                SaleCoSignBounds.discount(command.branchId, customer.id, subtotal, discount),
                session,
                id,
                0,
            )
        }
        priced.forEachIndexed { index, line ->
            line.line.priceCosignatureId?.let { proof ->
                val bound =
                    SaleCoSignBounds.line(
                        command.branchId,
                        customer.id,
                        checkNotNull(line.line.productId) { "an asset line has no price co-signature" },
                        line.line.quantity,
                        line.listPrice,
                        line.unitPrice,
                    )
                use(proof, SaleCoSignBounds.PRICE_OVERRIDE, bound, session, id, index + 1)
            }
        }
        val stockDate = now.atZone(BusinessDate.ZONE).toLocalDate()
        val number = numbers.next(SERIES, command.saleDate.year)
        val document = DocumentRef(DocumentType.SALE, id)

        fun posting(
            account: UUID,
            debit: Long,
            credit: Long,
            description: String?,
            businessLine: UUID? = command.businessLineId,
            branch: UUID = command.branchId,
            costCenter: UUID? = command.costCenterId,
        ) = PostingLine(
            accountId = account,
            debit = debit,
            credit = credit,
            description = description,
            branchId = branch,
            costCenterId = costCenter,
            businessLineId = businessLine,
            projectId = projectId,
        )

        // BR-DIM-002 as revised (D3b): a line that names an item carries the item's business line, else the sale's; an asset line the
        // asset's (BR-AST-017).
        fun lineOf(line: Priced) =
            when {
                line.asset != null -> line.asset.businessLineId ?: command.businessLineId
                line.kind == ADVANCE -> command.businessLineId // no item: the sale's (slice 14f)
                else -> item(line).businessLineId ?: command.businessLineId
            }

        // Step 9: the sale entry: the debit of the total, a credit per line with a base, the IVA.
        // A card sale's debit says what it waits for, as the prototype writes it (postSale38 L10974; parity-7d P9, parity-10a P8).
        val debitDescription = CARD_DEBIT_DESCRIPTION.takeIf { command.receivedIn is ReceivedIn.Card }
        val concept =
            ((if (advance) "Anticipo" else "Venta") + " $number · $receiverName" + if (customer.vatExempt) " · Cliente exento IVA" else "")
                .take(MAX_CONCEPT)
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
                        (
                            if (mixed == null) {
                                listOf(posting(debitAccount, total, 0, debitDescription))
                            } else {
                                listOf(
                                    posting(debitAccount, mixed.cashAmount, 0, null),
                                    posting(checkNotNull(cardPartAccount), mixed.cardAmount, 0, CARD_DEBIT_DESCRIPTION),
                                )
                            }
                        ) +
                            // Slice 14f (BR-SAL-034): the base of the advances applied, debited after the money's lines.
                            listOfNotNull(
                                advancesAccount?.takeIf { advanceBase > 0 }?.let {
                                    posting(it, advanceBase, 0, ADVANCE_DEBIT_DESCRIPTION)
                                },
                            ) +
                            // Each line's sales account credited its base and its share of the applied base (BR-SAL-014 as revised).
                            priced.withIndex().filter { it.value.figures.base + it.value.figures.advanceBase > 0 }.map { (index, line) ->
                                // An asset's revenue carries the asset's own branch and cost centre, as its disposal entry does (BR-AST-017).
                                val asset = line.asset
                                val credit = line.figures.base + line.figures.advanceBase
                                if (asset == null) {
                                    posting(salesAccounts[index], 0, credit, line.name, lineOf(line))
                                } else {
                                    posting(
                                        salesAccounts[index],
                                        0,
                                        credit,
                                        line.name,
                                        lineOf(line),
                                        asset.branchId,
                                        asset.costCenterId,
                                    )
                                }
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
                goodsLines.map { StockExitLine(checkNotNull(it.value.line.productId), it.value.line.quantity) },
                session.userId,
            )
        val costs = goodsLines.withIndex().associate { (position, line) -> line.index to exitValues[position] }

        // The inventory accounts the exits fixed, read under the products' locks `saleOut` took.
        val fixed = itemAccounts.posting(goodsLines.map { checkNotNull(it.value.line.productId) }.distinct(), command.branchId)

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
                                    val inventory = fixed.getValue(checkNotNull(line.line.productId)).inventoryAccountId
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
                "INSERT INTO sale (id, tenant_id, number, customer_id, receiver_nit, receiver_id_kind, receiver_name, sale_date, " +
                    "due_date, stock_date, " +
                    "branch_id, cost_center_id, business_line_id, project_id, condition, bank_account_id, received_in, cash_session_id, " +
                    "cash_tendered, cash_amount, card_amount, payment_reference, debit_account_id, vat_exempt, " +
                    "exemption_document, vat_rate_bp, subtotal, discount, discount_kind, discount_segment, " +
                    "segment_rate_bp, discount_cosignature_id, " +
                    "total, base_total, vat_total, goods_base, services_base, " +
                    "line_count, notes, entry_id, cost_entry_id, quote_id, asset_sale, kind, advance_applied, advance_base, contract_id, " +
                    "issuer_nit, issuer_legal_name, issuer_trade_name, issuer_fiscal_address, issuer_dte_email, " +
                    "establishment_code, establishment_name, establishment_address, " +
                    "created_at, created_by, updated_at, updated_by) " +
                    "VALUES (:id, :tenant, :number, :customer, :receiverNit, :receiverIdKind, :receiverName, :saleDate, :dueDate, " +
                    ":stockDate, " +
                    ":branch, :costCenter, " +
                    ":businessLine, :project, :condition, :bank, :receivedIn, :cashSession, :cashTendered, " +
                    ":cashAmount, :cardAmount, :paymentReference, :debit, " +
                    ":exempt, :exemption, " +
                    ":rate, :subtotal, :discount, :discountKind, :discountSegment, :segmentRate, :discountProof, :total, " +
                    ":base, :vat, :goods, :services, :lineCount, :notes, :entry, :costEntry, :quote, :assetSale, :kind, :advanceApplied, " +
                    ":advanceBase, :contract, :issuerNit, :issuerLegalName, :issuerTradeName, :issuerAddress, :issuerEmail, " +
                    ":establishmentCode, :establishmentName, :establishmentAddress, " +
                    ":now, :user, :now, :user)",
            ).params(
                mapOf(
                    "id" to id,
                    "tenant" to tenant,
                    "number" to number,
                    "customer" to customer.id,
                    "receiverNit" to receiverNit,
                    "receiverIdKind" to receiverIdKind,
                    "receiverName" to receiverName,
                    "saleDate" to command.saleDate,
                    "dueDate" to dueDate,
                    "stockDate" to stockDate,
                    "branch" to command.branchId,
                    "costCenter" to command.costCenterId,
                    "businessLine" to command.businessLineId,
                    "project" to projectId,
                    "condition" to command.condition.name,
                    "bank" to bank?.id,
                    "receivedIn" to
                        when (command.receivedIn) {
                            null -> null
                            ReceivedIn.Cash -> SaleReads.RECEIVED_CASH
                            ReceivedIn.Card -> SaleReads.RECEIVED_CARD
                            is ReceivedIn.Bank -> SaleReads.RECEIVED_BANK
                            is ReceivedIn.Mixed -> SaleReads.RECEIVED_MIXED
                        },
                    "cashSession" to cashSession?.id,
                    "cashTendered" to command.cashTendered,
                    "paymentReference" to command.paymentReference,
                    "cashAmount" to mixed?.cashAmount,
                    "cardAmount" to mixed?.cardAmount,
                    "quote" to command.quoteId,
                    "assetSale" to assetSale,
                    "kind" to command.kind.name,
                    "advanceApplied" to advanceApplied,
                    "advanceBase" to advanceBase,
                    "contract" to command.contractId,
                    "issuerNit" to issuer.issuer?.nit,
                    "issuerLegalName" to issuer.issuer?.legalName,
                    "issuerTradeName" to issuer.issuer?.tradeName,
                    "issuerAddress" to issuer.issuer?.fiscalAddress,
                    "issuerEmail" to issuer.issuer?.dteEmail,
                    "establishmentCode" to issuer.establishment?.code,
                    "establishmentName" to issuer.establishment?.name,
                    "establishmentAddress" to issuer.establishment?.address,
                    "debit" to debitAccount,
                    "exempt" to customer.vatExempt,
                    "exemption" to if (customer.vatExempt) customer.exemptionDocument else null,
                    "rate" to rate,
                    "subtotal" to subtotal,
                    "discount" to discount,
                    "discountKind" to discountKind,
                    "discountSegment" to segmentDiscount?.segment,
                    "segmentRate" to segmentDiscount?.rateBp,
                    "discountProof" to command.discountCosignatureId,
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
                    "INSERT INTO sale_line (tenant_id, sale_id, line_no, product_id, fixed_asset_id, asset_code, product_kind, " +
                        "description, quantity, list_price, " +
                        "unit_price, price_cosignature_id, discount, base, vat, cost, advance_share, advance_base, " +
                        "contract_line_id) VALUES (:tenant, " +
                        ":sale, :lineNo, :product, :asset, :assetCode, :kind, :description, :quantity, " +
                        ":listPrice, :unitPrice, :proof, :discount, :base, :vat, :cost, :advanceShare, :advanceBase, :contractLine)",
                ).params(
                    mapOf(
                        "tenant" to tenant,
                        "sale" to id,
                        "lineNo" to index + 1,
                        "product" to it.line.productId,
                        "asset" to it.line.fixedAssetId,
                        "assetCode" to it.asset?.code,
                        "kind" to it.kind,
                        // An asset line keeps the asset's description, the line's own text after it, within 200 characters.
                        "description" to
                            if (it.asset == null) {
                                it.line.description
                            } else {
                                clip(listOfNotNull(it.asset.description, it.line.description).joinToString(" "))
                            },
                        "quantity" to it.line.quantity,
                        "listPrice" to it.listPrice,
                        "unitPrice" to it.unitPrice,
                        "proof" to it.line.priceCosignatureId,
                        "discount" to it.figures.discount,
                        "base" to it.figures.base,
                        "vat" to it.figures.vat,
                        "cost" to costs[index],
                        "advanceShare" to it.figures.advanceShare,
                        "advanceBase" to it.figures.advanceBase,
                        "contractLine" to it.line.contractLineId,
                    ),
                ).update()
        }
        // Slice 14f (BR-SAL-034): the applications, written once with the sale (the database checks them at commit under each
        // advance's lock, `sale_advance_holds`).
        command.advanceApplications.forEachIndexed { index, application ->
            jdbc
                .sql(
                    "INSERT INTO sale_advance_application (tenant_id, sale_id, line_no, advance_sale_id, amount, base, vat) " +
                        "VALUES (:tenant, :sale, :lineNo, :advance, :amount, :base, :vat)",
                ).param("tenant", tenant)
                .param("sale", id)
                .param("lineNo", index + 1)
                .param("advance", application.advanceSaleId)
                .param("amount", application.amount)
                .param("base", splits[index].base)
                .param("vat", splits[index].vat)
                .update()
        }
        // UC-SAL-003 (V270 build, T-AR A1, BR-SAL-046): a SOCIO's credit sale is recovered by the monthly batch; its plan is written with it.
        if (socioCredit) storeCreditPlans.insert(id, customer.id, command.saleDate, total, session)
        // The row is inserted claimed by this request (ADR-0018): nothing else certifies the sale until the request's own attempt
        // ends or its claim expires.
        // BR-AST-017 (slice 19c): the assets' side, once the lines exist: each authorisation applied to its line, the disposal entry
        // BAJ posted after the sale's VE (the lock order of the 19c list) and the asset VENDIDO, in this very transaction.
        if (assetSale) {
            fixedAssets().sold(
                SoldAssets(
                    id,
                    number,
                    command.saleDate,
                    priced.mapIndexed { index, line -> SoldAssetLine(index + 1, checkNotNull(line.line.fixedAssetId), line.unitPrice) },
                ),
                session.userId,
            )
        }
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
                        "receiverIdKind" to receiverIdKind,
                        "saleDate" to command.saleDate.toString(),
                        "condition" to command.condition.name,
                        "total" to total,
                        "discount" to discount,
                        "discountKind" to discountKind,
                        "discountSegment" to segmentDiscount?.segment,
                        "segmentRate" to segmentDiscount?.rateBp,
                        "cosignedLines" to priced.count { it.line.priceCosignatureId != null },
                        "assetSale" to assetSale,
                        "kind" to command.kind.name,
                        "advanceApplied" to advanceApplied,
                        "advances" to command.advanceApplications.map { appliedAdvances.getValue(it.advanceSaleId).number },
                        "base" to baseTotal,
                        "vat" to vatTotal,
                        "lineCount" to priced.size,
                        "branch" to code(values, DimensionKind.BRANCH, command.branchId),
                        "costCenter" to command.costCenterId?.let { code(values, DimensionKind.COST_CENTER, it) },
                        "businessLine" to command.businessLineId?.let { code(values, DimensionKind.BUSINESS_LINE, it) },
                        "project" to projectId?.let { code(values, DimensionKind.PROJECT, it) },
                        "contractId" to command.contractId?.toString(),
                        "contract" to contractSale?.contract?.reference,
                        "billBillId" to command.billId?.toString(),
                        "receivedIn" to
                            when {
                                credit -> null
                                bank != null -> bank.name
                                command.receivedIn is ReceivedIn.Card -> SaleReads.RECEIVED_CARD
                                mixed != null -> SaleReads.RECEIVED_MIXED
                                else -> SaleReads.RECEIVED_CASH
                            },
                        "cashAmount" to mixed?.cashAmount,
                        "cardAmount" to mixed?.cardAmount,
                        "cashSession" to cashSession?.number,
                        "cashTendered" to command.cashTendered,
                        "paymentReference" to command.paymentReference,
                        "quoteId" to command.quoteId?.toString(),
                        "quote" to quoteNumber,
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
        goods: GoodsStatement,
        session: CurrentSession,
    ): SaleResponse {
        val row = reads.find(id, lock = true) ?: throw notFound() // E2
        // E1 (V344:R-74a), under the sale's lock: a sale already voided or being voided is answered by its state below (E3), whatever
        // its session is now.
        if (voidsAtTillOnly(session)) {
            val live = row.status == SaleStatus.EMITIDA && row.felStatus != FelStatus.ANULACION_PENDIENTE
            requireTillVoid(row, sessionMustBeOpen = live, share = live)
        }
        refuseVoidByAuthor(DocumentType.SALE, row.createdBy, session.userId) // E15, BR-APR-007: the issuer (also before A3, below)
        if (row.felStatus == FelStatus.PENDIENTE) throw ApiException(SalErrorCode.SAL_FEL_PENDING) // E4
        if (row.status != SaleStatus.EMITIDA || row.felStatus != FelStatus.CERTIFICADO) {
            throw ApiException(SalErrorCode.SAL_STATUS_INVALID, mapOf("status" to row.status.name, "felStatus" to row.felStatus.name)) // E3
        }
        checkVoidGoods(row, goods) // E23 again, under the lock: the state may have changed since the read before it
        // E9; A3: the version read while pending, only when this request's find certified it (one version up since).
        val accepted =
            row.version == expectedVersion ||
                (certifiedFrom != null && expectedVersion == certifiedFrom && row.version == certifiedFrom + 1)
        if (!accepted) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to row.version))
        val now = clock.instant()
        val until = parameters.dteCancellationDeadline(row.saleDate, finalConsumer(row)) // BR-SAL-001
        if (now.atZone(BusinessDate.ZONE).toLocalDate().isAfter(until)) {
            throw ApiException(SalErrorCode.SAL_VOID_WINDOW_CLOSED, mapOf("until" to until.toString())) // E5
        }
        // E21 (BR-SAL-048): a sale in a batch still EMITIDA is not voided: RR.HH.'s return could then be neither loaded nor applied.
        refuseSentInBatch(id)
        // E6 (BR-SAL-009): a posted receipt that withheld the sale's IVA, or a posted abono, is voided first; money receipts do not
        // stop the void (A7). Read under the sale's lock, which every receipt and note writer takes first.
        voidMoney.of(listOf(id))[id]?.blockedBy?.let { blocked ->
            val balance = row.balance(collections.settled(listOf(id))[id] ?: 0)
            throw ApiException(
                SalErrorCode.SAL_HAS_COLLECTIONS,
                mapOf("reason" to blocked.name, "balance" to balance, "total" to row.total),
            )
        }
        // E20 (slice 15d, BR-SAL-043): a note that stands on the sale: authorised, or cancelled with its returned goods kept in
        // stock; read under the sale's lock.
        val notes =
            jdbc
                .sql(
                    "SELECT number FROM sale_note WHERE tenant_id = :tenant AND sale_id = :id " +
                        "AND (status = 'AUTORIZADA' OR (status = 'ANULADA' AND stock_kept)) ORDER BY number",
                ).param("tenant", TenantContext.require())
                .param("id", id)
                .query(String::class.java)
                .list()
        if (notes.isNotEmpty()) throw ApiException(SalErrorCode.SAL_HAS_NOTES, mapOf("notes" to notes))
        refundHolds.requireNone(listOf(id)) // BR-SAL-052
        // E22 (A7): money receipts apply, so the certifier's acceptance moves it to what is owed: the payable's account, held now.
        val collected = voidMoney.liveReceipts(id)
        if (collected.isNotEmpty()) payables.accountFor(id, postings.lines(row.entryId).first { it.lineNo == 1 }.accountId)
        // E19 (slice 14f, BR-SAL-034): an advance a live sale applies, read under the advance's lock, which a sale applying it takes.
        if (row.kind == SaleKind.ANTICIPO) {
            val live = advances.appliedBy(id).filter { it.status == SaleStatus.EMITIDA }
            if (live.isNotEmpty()) throw ApiException(SalErrorCode.SAL_ADVANCE_APPLIED, mapOf("sales" to live.map { it.number }))
        }
        // Slice 19c: an asset sale's disposal entries, their assets locked first (BR-AST-017), and E17 (BR-AST-019); nothing for
        // another sale. Before the sale's own entries, so the depreciation's advisory lock comes before the period's row, the order of
        // the issue, of the certifier's rejection and of a run's generation.
        if (row.assetSale) fixedAssets().checkVoid(id, keepDate = true)
        // E7, the period held shared to the end of this transaction: the entries' own month, a closed one refusing (BR-JRN-019, a-12).
        postings.checkVoid(DocumentRef(DocumentType.SALE, id), keepDate = true)
        // E7 (A7): each transfer can be posted, dated the later of the sale's and its receipt's entry (BR-JRN-018), so a closed
        // current month is refused before the certifier is asked.
        if (collected.isNotEmpty()) {
            val dates = postings.states(collected.map { it.entryId } + row.entryId)
            val reversal = dates.getValue(row.entryId).date
            collected
                .map { maxOf(reversal, dates.getValue(it.entryId).date) }
                .distinct()
                .sorted()
                .forEach { postings.postingDate(it) }
        }
        val updated =
            jdbc
                .sql(
                    "UPDATE sale SET fel_status = 'ANULACION_PENDIENTE', void_reason = :reason, void_requested_at = :now, " +
                        "void_requested_by = :user, goods_outcome = :goodsOutcome, goods_reference = :goodsReference, " +
                        "updated_at = :now, updated_by = :user, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version AND fel_status = 'CERTIFICADO'",
                ).param("reason", reason)
                .param("goodsOutcome", goods.outcome?.name)
                .param("goodsReference", goods.reference)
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
                after = voidRequestAudit(row.number, reason) + goodsAudit(goods.outcome, goods.reference),
                severity = AuditSeverity.WARNING,
            ),
        )
        return reads.detail(checkNotNull(reads.find(id, lock = false)), session.permissions)
    }

    private fun voidRequestAudit(
        number: String,
        reason: String,
    ) = mapOf("number" to number, "felStatus" to FelStatus.ANULACION_PENDIENTE.name, "reason" to reason)

    /**
     * UC-SAL-004 E21. Read under the sale's lock, which an emission takes `FOR SHARE` before it writes its lines; the batch is not
     * locked, since its application locks the batch and then the sales.
     */
    private fun refuseSentInBatch(saleId: UUID) {
        // At most one batch is EMITIDA (store_credit_batch_open_uq).
        jdbc
            .sql(
                "SELECT to_char(b.month, 'YYYY-MM') FROM store_credit_batch b WHERE b.tenant_id = :tenant AND b.status = 'EMITIDA' " +
                    "AND EXISTS (SELECT 1 FROM store_credit_batch_line l " +
                    "WHERE l.tenant_id = b.tenant_id AND l.batch_id = b.id AND l.sale_id = :id)",
            ).param("tenant", TenantContext.require())
            .param("id", saleId)
            .query(String::class.java)
            .optional()
            .ifPresent { throw ApiException(SalErrorCode.SAL_IN_STORE_CREDIT_BATCH, mapOf("month" to it)) }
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

    /**
     * Step 8 (BR-SAL-023, BR-AUTH-011): uses the proof [id] for [purpose] on [bound] in this sale [saleId], line [lineNo] (0: the
     * discount). E22: a proof that is not the issuer's (or unknown) answers as a reference not found; used or expired,
     * `SAL_COSIGNATURE_INVALID`; given for other values, the same, unless only the list price moved since (`SAL_LIST_PRICE_CHANGED`
     * with the new one, so the page asks again).
     */
    private fun use(
        id: UUID,
        purpose: String,
        bound: Map<String, Any?>,
        session: CurrentSession,
        saleId: UUID,
        lineNo: Int,
    ) {
        val field = if (lineNo == 0) DISCOUNT_COSIGNATURE_ID else "$LINES[${lineNo - 1}].$PRICE_COSIGNATURE_ID"
        val where = if (lineNo == 0) mapOf("field" to DISCOUNT) else mapOf("lineNo" to lineNo)
        try {
            coSignatures.consume(id, purpose, bound, session.userId, CoSignUse(DOCUMENT_TYPE, saleId, lineNo))
        } catch (refused: CoSignatureRefused) {
            when (refused.reason) {
                CoSignatureRefused.Reason.NOT_FOUND ->
                    throw ApiException(
                        GenericErrorCode.VALIDATION_FAILED,
                        fieldErrors = listOf(FieldError(field, FieldErrorCode.REFERENCE_NOT_FOUND)),
                    )
                CoSignatureRefused.Reason.MISMATCH ->
                    if (lineNo > 0 && listPriceMoved(refused.stored, bound)) {
                        throw ApiException(
                            SalErrorCode.SAL_LIST_PRICE_CHANGED,
                            mapOf("lineNo" to lineNo, "listPrice" to bound[SaleCoSignBounds.LIST_PRICE]),
                        )
                    }
                else -> Unit
            }
            throw ApiException(SalErrorCode.SAL_COSIGNATURE_INVALID, mapOf("reason" to refused.reason.name) + where)
        }
    }

    /** Whether [stored] (a proof's bound values) differs from [bound] in the list price alone. */
    private fun listPriceMoved(
        stored: Map<String, Any?>?,
        bound: Map<String, Any?>,
    ): Boolean {
        if (stored == null) return false
        val key = SaleCoSignBounds.LIST_PRICE

        fun text(values: Map<String, Any?>) = values.mapValues { it.value?.toString() }
        return text(stored)[key] != text(bound)[key] && text(stored - key) == text(bound - key)
    }

    /**
     * An asset line's description cut to [MAX_DESCRIPTION]: never ending in a space (`sale_line_description_ck` trims) nor in half a
     * surrogate pair.
     */
    private fun clip(text: String): String =
        text.take(MAX_DESCRIPTION).let { if (it.isNotEmpty() && it.last().isHighSurrogate()) it.dropLast(1) else it }.trimEnd()

    /** The assets module (fail closed: an asset sale is never issued or voided without it, `FixedAssetSales`). */
    private fun fixedAssets(): FixedAssetSales =
        checkNotNull(fixedAssets.ifAvailable) { "no FixedAssetSales is wired: a sale of assets needs the assets module" }

    private fun roleAccount(role: String): UUID =
        systemAccounts.accountFor(role) ?: throw ApiException(SalErrorCode.SAL_SYSTEM_ACCOUNT_MISSING, mapOf("role" to role)) // E10

    /**
     * BR-SAL-034: an application of [amount] (IVA included) to [row]'s base and IVA, in the advance's proportion rounded half up, kept
     * within what its live applications leave of each, so the one that exhausts the advance takes exactly what is left.
     */
    private fun applicationSplit(
        row: AdvanceRow,
        amount: Long,
    ): AdvanceUse {
        val leftBase = row.baseTotal - row.used.base
        val leftVat = row.vatTotal - row.used.vat
        val proportional =
            BigDecimal
                .valueOf(amount)
                .multiply(BigDecimal.valueOf(row.baseTotal))
                .divide(BigDecimal.valueOf(row.total), 0, RoundingMode.HALF_UP)
                .toLong()
        val base = minOf(maxOf(proportional, amount - leftVat, 0L), leftBase)
        return AdvanceUse(amount, base, amount - base)
    }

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
        const val DISCOUNT_COSIGNATURE_ID = "discountCosignatureId"
        const val PRICE_COSIGNATURE_ID = "priceCosignatureId"
        const val LINES = "lines"
        const val DOCUMENT_TYPE = "SALE"
        const val DISCOUNT_NONE = "NONE"
        const val DISCOUNT_MANUAL = "MANUAL"
        const val DISCOUNT_ASSOCIATE = "ASSOCIATE"
        const val DISCOUNT_SEGMENT = "SEGMENT"
        const val SEGMENT_SOCIO = "SOCIO"
        const val MAX_QUANTITY = 1_000_000_000L
        const val MAX_UNIT_PRICE = 1_000_000_000_000L
        const val MAX_TOTAL = 50_000_000_000_000L
        const val BANK_ACCOUNT_ID = "receivedIn.bankAccountId"
        const val CASH_TENDERED = "cashTendered"
        const val CURRENCY = "GTQ"
        const val PRODUCT = "PRODUCTO"
        const val SERVICE = "SERVICIO"
        const val ASSET = "ACTIVO_FIJO"

        /** Slice 14f (BR-SAL-033): an advance's one line. */
        const val ADVANCE = "ANTICIPO"
        const val KIND = "kind"
        const val ADVANCE_APPLICATIONS = "advanceApplications"
        const val ADVANCE_SALE_ID = "advanceSaleId"
        const val REASON_OTHER_CUSTOMER = "OTHER_CUSTOMER"
        const val REASON_NOT_CERTIFIED = "NOT_CERTIFIED"
        const val REASON_LATER_DATE = "LATER_DATE"
        const val REASON_ADVANCE_SALE = "ADVANCE_SALE"
        private const val ROLE_CUSTOMER_ADVANCES = "CUSTOMER_ADVANCES"
        private const val ADVANCE_DEBIT_DESCRIPTION = "Anticipos aplicados"
        const val FINAL_CONSUMER_NIT = "CF"

        /** BR-CLI-013: the segments that buy on cash only, the consumer final's `PUBLICO` among them. */
        val CASH_ONLY_SEGMENTS = setOf("EMPLEADO", "PUBLICO")
        const val CREDIT_REFUSED_SEGMENT = "SEGMENT"
        const val CREDIT_REFUSED_NO_CREDIT = "NO_CREDIT"

        /** The receiver's identification kind on a sale to the consumer final (`sale.receiver_id_kind`, T-AR). */
        const val FINAL_CONSUMER_KIND = "CF"
        const val FINAL_CONSUMER_NAME = "Consumidor Final"
        const val MAX_AMOUNT = 1_000_000_000_000L
        private const val MAX_CONCEPT = 200
        private const val CUSTOMER_ACTIVE = "ACTIVO"
        private const val ROLE_RECEIVABLES = "RECEIVABLES"
        private const val ROLE_CASH = "CASH"
        private const val ROLE_CARD_RECEIVABLES = "CARD_RECEIVABLES"
        private const val CARD_DEBIT_DESCRIPTION = "Cobro tarjeta pendiente de liquidación"
        private const val ROLE_SALES = "SALES"
        private const val ROLE_ASSET_SALE_REVENUE = "ASSET_SALE_REVENUE"
        private const val MAX_DESCRIPTION = 200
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
