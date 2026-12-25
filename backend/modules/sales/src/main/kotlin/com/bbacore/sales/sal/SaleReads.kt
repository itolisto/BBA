package com.bbacore.sales.sal

import com.bbacore.audit.api.ActorDirectory
import com.bbacore.auth.api.CoSignatures
import com.bbacore.inventory.api.Products
import com.bbacore.ledger.api.Postings
import com.bbacore.org.api.DimensionKind
import com.bbacore.org.api.Dimensions
import com.bbacore.partners.api.CustomerContracts
import com.bbacore.partners.api.Customers
import com.bbacore.platform.api.persistence.instantOrNull
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.sales.pos.CashSessions
import com.bbacore.tax.api.SalesParameters
import com.bbacore.treasury.api.BankAccounts
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import java.sql.ResultSet
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** One stored sale, as the reads and the writes of `sales.sal` see it. */
internal class SaleRow(
    val id: UUID,
    val number: String,
    val status: SaleStatus,
    val felStatus: FelStatus,
    val customerId: UUID,
    val receiverNit: String,
    val receiverIdKind: String,
    val receiverName: String,
    val saleDate: LocalDate,
    val dueDate: LocalDate,
    val stockDate: LocalDate,
    val dimensions: Map<DimensionKind, UUID?>,
    val condition: SaleCondition,
    val bankAccountId: UUID?,
    /** 7d: `CASH`, `CARD` or `BANK_ACCOUNT` on a CONTADO sale (since slice 15b stage 3 also `MIXED`); null on credit. */
    val receivedIn: String?,
    val cashSessionId: UUID?,
    val cashTendered: Long?,
    val paymentReference: String?,
    /** Slice 15b stage 3 (BR-POS-012): a MIXED sale's two parts. */
    val cashAmount: Long?,
    val cardAmount: Long?,
    val debitAccountId: UUID,
    val vatExempt: Boolean,
    val exemptionDocument: String?,
    val vatRateBp: Int,
    val currency: String,
    val subtotal: Long,
    val discount: Long,
    /** `NONE`, `MANUAL`, `ASSOCIATE` (before T-PRICE stage 5) or `SEGMENT`; null on a sale issued before slice 12d. */
    val storedDiscountKind: String?,
    val associateRateBp: Int?,
    val discountSegment: String?,
    val segmentRateBp: Int?,
    val discountCosignatureId: UUID?,
    val total: Long,
    val baseTotal: Long,
    val vatTotal: Long,
    val goodsBase: Long,
    val servicesBase: Long,
    val lineCount: Int,
    val notes: String?,
    val felUuid: UUID?,
    val felSeries: String?,
    val felNumber: String?,
    val felCertifiedAt: Instant?,
    val felRejectCode: String?,
    val felCancelRefusalCode: String?,
    val felCancelledAt: Instant?,
    val entryId: UUID,
    val costEntryId: UUID?,
    val voidReason: String?,
    val goodsOutcome: SaleNoteGoodsOutcome?,
    val goodsReference: String?,
    val voidRequestedAt: Instant?,
    val voidRequestedBy: UUID?,
    val voidedAt: Instant?,
    val voidedBy: UUID?,
    val version: Long,
    val createdAt: Instant,
    val createdBy: UUID,
    val updatedAt: Instant,
    val updatedBy: UUID?,
    /** 15a: the quote the sale converts (BR-SAL-031). */
    val quoteId: UUID? = null,
    /** Slice 19c (BR-AST-017): a sale of fixed assets. */
    val assetSale: Boolean = false,
    /** Slice 14f (BR-SAL-033, BR-SAL-034): VENTA or ANTICIPO; the advances a sale applies, IVA included, and their base. */
    val kind: SaleKind = SaleKind.VENTA,
    val advanceApplied: Long = 0,
    val advanceBase: Long = 0,
    /** Slice 21b (BR-BIL-012): the service contract the sale names. */
    val contractId: UUID? = null,
) {
    /** Whether a void can still be asked of it (UC-SAL-004 E3): live, certified or still pending certification (A3). */
    val voidable: Boolean
        get() = status == SaleStatus.EMITIDA && (felStatus == FelStatus.PENDIENTE || felStatus == FelStatus.CERTIFICADO)

    /**
     * "The balance of a sale" (UseCase-SAL.md, BR-SAL-017): a credit sale's total, 0 once annulled, less what counts against it
     * ([settled]: what was collected less what was moved to what is owed to the customer, BR-SAL-050; `SaleCollections.settled`); a
     * cash sale's is 0. An annulled sale owes again only when its money was refunded and its cheque then returned.
     */
    fun balance(settled: Long): Long =
        if (condition == SaleCondition.CREDITO) (if (status == SaleStatus.EMITIDA) total else 0) - settled else 0

    /** BR-SAL-006 as revised (slice 12d): a sale issued before states no kind; its discount was a manual one. */
    val discountKind: String
        get() = storedDiscountKind ?: if (discount > 0) SaleService.DISCOUNT_MANUAL else SaleService.DISCOUNT_NONE
}

/** One stored line. */
internal class SaleLineRow(
    val lineNo: Int,
    val productId: UUID?,
    val productKind: String,
    val description: String?,
    val quantity: Long,
    val listPrice: Long,
    val unitPrice: Long,
    val amount: Long,
    val discount: Long,
    val base: Long,
    val vat: Long,
    val cost: Long?,
    val priceCosignatureId: UUID? = null,
    /** Slice 19c: the asset of an asset line and its code as the sale copied it. */
    val fixedAssetId: UUID? = null,
    val assetCode: String? = null,
    /** Slice 14f (BR-SAL-034): the line's share of the advances applied, IVA included, and of their base. */
    val advanceShare: Long = 0,
    val advanceBase: Long = 0,
    /** Slice 21b (BR-BIL-012): the contract line the line sells. */
    val contractLineId: UUID? = null,
)

/**
 * The reads of `sales.sal`: one sale (locked or not), its lines, and the answers with what they name, read in one call per kind
 * of reference. Joins the caller's transaction (a read needs one: outside it no row is visible).
 */
@Component
internal class SaleReads(
    private val jdbc: JdbcClient,
    private val customers: Customers,
    private val dimensions: Dimensions,
    private val bankAccounts: BankAccounts,
    private val products: Products,
    private val postings: Postings,
    private val actors: ActorDirectory,
    private val parameters: SalesParameters,
    private val collections: SaleCollections,
    private val cashSessions: CashSessions,
    private val coSignatures: CoSignatures,
    private val advances: SaleAdvances,
    private val contracts: CustomerContracts,
    private val voidMoney: SaleVoidMoney,
) {
    fun find(
        id: UUID,
        lock: Boolean,
    ): SaleRow? =
        jdbc
            .sql("SELECT $COLUMNS FROM sale WHERE tenant_id = :tenant AND id = :id" + if (lock) " FOR NO KEY UPDATE" else "")
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> row(rs) }
            .optional()
            .orElse(null)

    fun lines(saleId: UUID): List<SaleLineRow> =
        jdbc
            .sql(
                "SELECT line_no, product_id, product_kind, description, quantity, list_price, unit_price, amount, discount, base, vat, " +
                    "cost, price_cosignature_id, fixed_asset_id, asset_code, advance_share, advance_base, " +
                    "contract_line_id FROM sale_line " +
                    "WHERE tenant_id = :tenant AND sale_id = :sale ORDER BY line_no",
            ).param("tenant", TenantContext.require())
            .param("sale", saleId)
            .query { rs, _ ->
                SaleLineRow(
                    lineNo = rs.getInt("line_no"),
                    productId = rs.getObject("product_id", UUID::class.java),
                    productKind = rs.getString("product_kind"),
                    description = rs.getString("description"),
                    quantity = rs.getLong("quantity"),
                    listPrice = rs.getLong("list_price"),
                    unitPrice = rs.getLong("unit_price"),
                    amount = rs.getLong("amount"),
                    discount = rs.getLong("discount"),
                    base = rs.getLong("base"),
                    vat = rs.getLong("vat"),
                    cost = rs.getObject("cost", java.lang.Long::class.java)?.toLong(),
                    priceCosignatureId = rs.getObject("price_cosignature_id", UUID::class.java),
                    fixedAssetId = rs.getObject("fixed_asset_id", UUID::class.java),
                    assetCode = rs.getString("asset_code"),
                    advanceShare = rs.getLong("advance_share"),
                    advanceBase = rs.getLong("advance_base"),
                    contractLineId = rs.getObject("contract_line_id", UUID::class.java),
                )
            }.list()

    /** UC-SAL-002 (and the answer of every write): the sale with its lines and its cancellation deadline. */
    fun detail(
        row: SaleRow,
        permissions: Set<String>,
    ): SaleResponse {
        val stored = lines(row.id)
        val found = products.find(stored.mapNotNull { it.productId }.distinct())
        val costs = SalPermissions.STOCK_COST_READ in permissions
        // Slice 12d (BR-SAL-023): who co-signed each price off the list and the manual discount, from auth's proofs.
        val signed = coSignatures.find(stored.mapNotNull { it.priceCosignatureId } + listOfNotNull(row.discountCosignatureId))
        val people = actors.namesOf(signed.values.map { it.cosignerId }.toSet())

        fun authorization(id: UUID?) =
            id
                ?.let {
                    signed.getValue(
                        it,
                    )
                }?.let { SaleAuthorization(SalePerson(it.cosignerId, people[it.cosignerId]), it.reason, it.createdAt) }
        // Slice 21b (BR-BIL-012): the contract the sale names and each line's contract line, from partners.
        val contract = row.contractId?.let { contracts.contracts(listOf(it))[it] }
        val contractLines = contracts.lines(stored.mapNotNull { it.contractLineId }.distinct())
        val head = responses(listOf(row), permissions).single()
        return head.copy(
            contract = contract?.let { SaleContractRef(it.id, it.reference) },
            discountAuthorization = authorization(row.discountCosignatureId),
            lines =
                stored.map { line ->
                    val product = line.productId?.let { found.getValue(it) }
                    SaleLineView(
                        lineNo = line.lineNo,
                        product = product?.let { SaleProductRef(it.id, it.code, it.name, it.unit, line.productKind, it.active) },
                        fixedAsset =
                            line.fixedAssetId?.let {
                                SaleAssetRef(
                                    it,
                                    checkNotNull(line.assetCode),
                                    checkNotNull(line.description),
                                )
                            },
                        description = line.description,
                        quantity = line.quantity,
                        listPrice = line.listPrice,
                        unitPrice = line.unitPrice,
                        amount = line.amount,
                        discount = line.discount,
                        base = line.base,
                        vat = line.vat,
                        cost = if (costs) line.cost else null,
                        priceAuthorization = authorization(line.priceCosignatureId),
                        advanceShare = line.advanceShare,
                        contractLine = line.contractLineId?.let { id -> contractLines[id]?.let { SaleContractLineRef(id, it.number) } },
                    )
                },
            // Slice 14f (BR-SAL-034): a sale's applied advances, or the sales that apply an advance.
            advanceApplications = if (row.kind == SaleKind.ANTICIPO) advances.appliedBy(row.id) else advances.applicationsOf(row.id),
            voidableUntil =
                if (row.felStatus == FelStatus.CERTIFICADO) {
                    parameters.dteCancellationDeadline(row.saleDate, head.customer.finalConsumer) // BR-SAL-001
                } else {
                    null
                },
            // 7b-2: the receipts for who handles the money (receipt.read); the sales profiles see the balance only.
            receipts = if (SalPermissions.RECEIPT_READ in permissions) collections.receiptsOf(row.id) else null,
        )
    }

    /**
     * The answers of [rows], in their order. A cash sale's bank account is named only for a holder of `bank.read` (the user's
     * decision 2026-11-25, security review L3); without it `receivedIn` says only that it was a bank account.
     */
    fun responses(
        rows: List<SaleRow>,
        permissions: Set<String>,
    ): List<SaleResponse> {
        if (rows.isEmpty()) return emptyList()
        val namesBanks = SalPermissions.BANK_READ in permissions
        val customerMap = customers.find(rows.map { it.customerId }.distinct())
        val values = dimensions.findAll(DIMENSION_COLUMN.keys.associateWith { kind -> rows.mapNotNull { it.dimensions[kind] }.distinct() })
        val banks = if (namesBanks) bankAccounts.find(rows.mapNotNull { it.bankAccountId }.distinct()) else emptyMap()
        val entries = postings.states(rows.map { it.entryId } + rows.mapNotNull { it.costEntryId })
        val credit = rows.filter { it.condition == SaleCondition.CREDITO }.map { it.id }
        val settled = collections.settled(credit)
        val refunds = collections.refundFigures(credit)
        val taken = collections.noteTaken(credit, pending = true)
        // UC-SAL-004: what a void of each live, certified credit sale would meet.
        val voidable =
            rows
                .filter {
                    it.condition == SaleCondition.CREDITO && it.status == SaleStatus.EMITIDA && it.felStatus == FelStatus.CERTIFICADO
                }.mapTo(mutableSetOf()) { it.id }
        val money = voidMoney.of(voidable)
        val sessions = cashSessions.refs(rows.mapNotNull { it.cashSessionId }.distinct())
        val quotes = quoteNumbers(rows.mapNotNull { it.quoteId }.distinct())
        val used = advances.used(rows.filter { it.kind == SaleKind.ANTICIPO }.map { it.id })
        val credited = advances.credited(rows.filter { it.kind == SaleKind.ANTICIPO }.map { it.id })
        val people =
            actors.namesOf((rows.map { it.createdBy } + rows.mapNotNull { it.voidRequestedBy } + rows.mapNotNull { it.voidedBy }).toSet())
        val goods = withGoods(rows.map { it.id })
        return rows.map { row ->
            val customer = customerMap.getValue(row.customerId)
            val entry = checkNotNull(entries[row.entryId]) { "a sale's entry exists (a foreign key)" }
            val costEntry = row.costEntryId?.let { checkNotNull(entries[it]) { "a sale's cost entry exists (a foreign key)" } }

            fun value(kind: DimensionKind): SaleDimensionRef? =
                row.dimensions[kind]
                    ?.let {
                        values
                            .getValue(
                                kind,
                            ).getValue(it)
                    }?.let { SaleDimensionRef(it.id, it.code, it.name, it.active) }
            SaleResponse(
                id = row.id,
                number = row.number,
                status = row.status,
                felStatus = row.felStatus,
                customer =
                    SaleCustomerRef(customer.id, customer.code, customer.legalName, customer.nit, customer.status, customer.finalConsumer),
                receiver = SaleReceiver(row.receiverNit, row.receiverName, row.receiverIdKind),
                saleDate = row.saleDate,
                dueDate = row.dueDate,
                stockDate = row.stockDate,
                branch = checkNotNull(value(DimensionKind.BRANCH)),
                costCenter = value(DimensionKind.COST_CENTER),
                businessLine = value(DimensionKind.BUSINESS_LINE),
                project = value(DimensionKind.PROJECT),
                condition = row.condition,
                receivedIn =
                    when {
                        row.condition == SaleCondition.CREDITO -> null
                        row.bankAccountId == null ->
                            SaleReceivedIn(row.receivedIn ?: RECEIVED_CASH, cashAmount = row.cashAmount, cardAmount = row.cardAmount)
                        !namesBanks -> SaleReceivedIn(RECEIVED_BANK)
                        else ->
                            banks.getValue(row.bankAccountId).let {
                                SaleReceivedIn(RECEIVED_BANK, SaleBankAccountRef(it.id, it.name, it.bankName))
                            }
                    },
                cashSession =
                    row.cashSessionId?.let {
                        sessions.getValue(it).let { s ->
                            SaleCashSessionRef(s.id, s.number, s.status.name)
                        }
                    },
                quote = row.quoteId?.let { SaleQuoteRef(it, quotes.getValue(it)) },
                cashTendered = row.cashTendered,
                change = row.cashTendered?.let { it - row.total },
                paymentReference = row.paymentReference,
                vatExempt = row.vatExempt,
                exemptionDocument = row.exemptionDocument,
                vatRate = row.vatRateBp,
                currency = row.currency,
                subtotal = row.subtotal,
                discount = row.discount,
                discountKind = row.discountKind,
                associateRate = row.associateRateBp,
                discountSegment = row.discountSegment,
                segmentRate = row.segmentRateBp,
                total = row.total,
                base = row.baseTotal,
                vat = row.vatTotal,
                goodsBase = row.goodsBase,
                servicesBase = row.servicesBase,
                balance = row.balance(settled[row.id] ?: 0),
                refundOwed = refunds[row.id]?.owed ?: 0,
                voidBlockedBy = money[row.id]?.blockedBy,
                voidWouldOwe = if (row.id in voidable) money[row.id]?.received ?: 0 else null,
                creditNoteAvailable =
                    if (row.status == SaleStatus.EMITIDA && row.condition == SaleCondition.CREDITO) {
                        maxOf(0, row.total - (taken[row.id] ?: 0))
                    } else {
                        null
                    },
                lineCount = row.lineCount,
                assetSale = row.assetSale,
                kind = row.kind,
                advanceApplied = row.advanceApplied,
                advanceBalance =
                    if (row.kind != SaleKind.ANTICIPO) {
                        null
                    } else if (row.status == SaleStatus.EMITIDA) {
                        row.total - (used[row.id]?.amount ?: 0) - (credited[row.id] ?: 0)
                    } else {
                        0
                    },
                notes = row.notes,
                fel =
                    SaleFelView(
                        row.felUuid,
                        row.felSeries,
                        row.felNumber,
                        row.felCertifiedAt,
                        row.felRejectCode,
                        row.felCancelRefusalCode,
                        row.felCancelledAt,
                    ),
                entry = SaleEntryRef(entry.id, entry.number, entry.status),
                costEntry = costEntry?.let { SaleEntryRef(it.id, it.number, it.status) },
                reversal = entry.reversalId?.let { SaleReversalRef(it, checkNotNull(entry.reversalNumber)) },
                costReversal = costEntry?.reversalId?.let { SaleReversalRef(it, checkNotNull(costEntry.reversalNumber)) },
                issuedBy = SalePerson(row.createdBy, people[row.createdBy]),
                voidReason = row.voidReason,
                voidRequestedAt = row.voidRequestedAt,
                voidRequestedBy = row.voidRequestedBy?.let { SalePerson(it, people[it]) },
                voidedAt = row.voidedAt,
                voidedBy = row.voidedBy?.let { SalePerson(it, people[it]) },
                goodsOutcome = row.goodsOutcome,
                goodsReference = row.goodsReference,
                voidReturnsGoods = row.voidable && row.id in goods,
                version = row.version,
                createdAt = row.createdAt,
                createdBy = row.createdBy,
                updatedAt = row.updatedAt,
                updatedBy = row.updatedBy,
            )
        }
    }

    /**
     * The sales among [ids] whose void puts units back in stock: those with a product line, each of which has its `VENTA` (BR-INV-013,
     * proved at the sale's commit), which is what `StockEntries.saleReturn` gives back. A sale's lines never change.
     */
    fun withGoods(ids: Collection<UUID>): Set<UUID> {
        if (ids.isEmpty()) return emptySet()
        return jdbc
            .sql(
                "SELECT DISTINCT sale_id FROM sale_line WHERE tenant_id = :tenant AND sale_id IN (:ids) " +
                    "AND product_kind = 'PRODUCTO' ORDER BY sale_id",
            ).param("tenant", TenantContext.require())
            .param("ids", ids)
            .query { rs, _ -> rs.getObject("sale_id", UUID::class.java) }
            .list()
            .toSet()
    }

    /** 15a: the numbers of the quotes some sales convert (the same module's table, `sales.quote`). */
    private fun quoteNumbers(ids: List<UUID>): Map<UUID, String> {
        if (ids.isEmpty()) return emptyMap()
        return jdbc
            .sql("SELECT id, number FROM quote WHERE tenant_id = :tenant AND id IN (:ids) ORDER BY id")
            .param("tenant", TenantContext.require())
            .param("ids", ids)
            .query { rs, _ -> rs.getObject("id", UUID::class.java) to rs.getString("number") }
            .list()
            .toMap()
    }

    fun row(rs: ResultSet): SaleRow =
        SaleRow(
            id = rs.getObject("id", UUID::class.java),
            number = rs.getString("number"),
            status = SaleStatus.valueOf(rs.getString("status")),
            felStatus = FelStatus.valueOf(rs.getString("fel_status")),
            customerId = rs.getObject("customer_id", UUID::class.java),
            receiverNit = rs.getString("receiver_nit"),
            receiverIdKind = rs.getString("receiver_id_kind"),
            receiverName = rs.getString("receiver_name"),
            saleDate = rs.getObject("sale_date", LocalDate::class.java),
            dueDate = rs.getObject("due_date", LocalDate::class.java),
            stockDate = rs.getObject("stock_date", LocalDate::class.java),
            dimensions = DIMENSION_COLUMN.mapValues { (_, column) -> rs.getObject(column, UUID::class.java) },
            condition = SaleCondition.valueOf(rs.getString("condition")),
            bankAccountId = rs.getObject("bank_account_id", UUID::class.java),
            receivedIn = rs.getString("received_in"),
            cashSessionId = rs.getObject("cash_session_id", UUID::class.java),
            cashTendered = rs.getObject("cash_tendered", java.lang.Long::class.java)?.toLong(),
            paymentReference = rs.getString("payment_reference"),
            cashAmount = rs.getObject("cash_amount", java.lang.Long::class.java)?.toLong(),
            cardAmount = rs.getObject("card_amount", java.lang.Long::class.java)?.toLong(),
            debitAccountId = rs.getObject("debit_account_id", UUID::class.java),
            vatExempt = rs.getBoolean("vat_exempt"),
            exemptionDocument = rs.getString("exemption_document"),
            vatRateBp = rs.getInt("vat_rate_bp"),
            currency = rs.getString("currency"),
            subtotal = rs.getLong("subtotal"),
            discount = rs.getLong("discount"),
            storedDiscountKind = rs.getString("discount_kind"),
            associateRateBp = rs.getObject("associate_rate_bp", Integer::class.java)?.toInt(),
            discountSegment = rs.getString("discount_segment"),
            segmentRateBp = rs.getObject("segment_rate_bp", Integer::class.java)?.toInt(),
            discountCosignatureId = rs.getObject("discount_cosignature_id", UUID::class.java),
            total = rs.getLong("total"),
            baseTotal = rs.getLong("base_total"),
            vatTotal = rs.getLong("vat_total"),
            goodsBase = rs.getLong("goods_base"),
            servicesBase = rs.getLong("services_base"),
            lineCount = rs.getInt("line_count"),
            notes = rs.getString("notes"),
            felUuid = rs.getObject("fel_uuid", UUID::class.java),
            felSeries = rs.getString("fel_series"),
            felNumber = rs.getString("fel_number"),
            felCertifiedAt = rs.instantOrNull("fel_certified_at"),
            felRejectCode = rs.getString("fel_reject_code"),
            felCancelRefusalCode = rs.getString("fel_cancel_refusal_code"),
            felCancelledAt = rs.instantOrNull("fel_cancelled_at"),
            entryId = rs.getObject("entry_id", UUID::class.java),
            costEntryId = rs.getObject("cost_entry_id", UUID::class.java),
            voidReason = rs.getString("void_reason"),
            goodsOutcome = rs.getString("goods_outcome")?.let { SaleNoteGoodsOutcome.valueOf(it) },
            goodsReference = rs.getString("goods_reference"),
            voidRequestedAt = rs.instantOrNull("void_requested_at"),
            voidRequestedBy = rs.getObject("void_requested_by", UUID::class.java),
            voidedAt = rs.instantOrNull("voided_at"),
            voidedBy = rs.getObject("voided_by", UUID::class.java),
            version = rs.getLong("version"),
            createdAt = checkNotNull(rs.instantOrNull("created_at")),
            createdBy = rs.getObject("created_by", UUID::class.java),
            updatedAt = checkNotNull(rs.instantOrNull("updated_at")),
            updatedBy = rs.getObject("updated_by", UUID::class.java),
            quoteId = rs.getObject("quote_id", UUID::class.java),
            assetSale = rs.getBoolean("asset_sale"),
            kind = SaleKind.valueOf(rs.getString("kind")),
            advanceApplied = rs.getLong("advance_applied"),
            advanceBase = rs.getLong("advance_base"),
            contractId = rs.getObject("contract_id", UUID::class.java),
        )

    companion object {
        const val RECEIVED_CASH = "CASH"
        const val RECEIVED_BANK = "BANK_ACCOUNT"
        const val RECEIVED_CARD = "CARD"
        const val RECEIVED_MIXED = "MIXED"

        val DIMENSION_COLUMN =
            linkedMapOf(
                DimensionKind.BRANCH to "branch_id",
                DimensionKind.COST_CENTER to "cost_center_id",
                DimensionKind.BUSINESS_LINE to "business_line_id",
                DimensionKind.PROJECT to "project_id",
            )

        const val COLUMNS =
            "id, number, status, fel_status, customer_id, receiver_nit, receiver_id_kind, receiver_name, sale_date, due_date, " +
                "stock_date, branch_id, " +
                "cost_center_id, business_line_id, project_id, condition, bank_account_id, received_in, cash_session_id, cash_tendered, " +
                "cash_amount, card_amount, " +
                "payment_reference, debit_account_id, vat_exempt, " +
                "exemption_document, vat_rate_bp, currency, subtotal, discount, discount_kind, associate_rate_bp, " +
                "discount_segment, segment_rate_bp, discount_cosignature_id, " +
                "total, base_total, vat_total, goods_base, services_base, " +
                "line_count, notes, fel_uuid, fel_series, fel_number, fel_certified_at, fel_reject_code, fel_cancel_refusal_code, " +
                "fel_cancelled_at, entry_id, cost_entry_id, void_reason, void_requested_at, void_requested_by, voided_at, voided_by, " +
                "goods_outcome, goods_reference, " +
                "version, created_at, created_by, updated_at, updated_by, quote_id, asset_sale, kind, advance_applied, advance_base, contract_id"
    }
}
