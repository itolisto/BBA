package com.bbacore.inventory.inv

import com.bbacore.audit.api.ActorDirectory
import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.inventory.api.CostSource
import com.bbacore.inventory.api.DiscountSegment
import com.bbacore.inventory.api.LastPurchases
import com.bbacore.inventory.api.MarginPricing
import com.bbacore.inventory.api.PriceSource
import com.bbacore.inventory.api.SegmentRates
import com.bbacore.kernel.UuidV7
import com.bbacore.org.api.DimensionKind
import com.bbacore.org.api.DimensionRef
import com.bbacore.org.api.Dimensions
import com.bbacore.platform.api.error.AccessErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.persistence.instantOrNull
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.time.BusinessDate
import com.bbacore.tax.api.TaxRates
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.json.JsonMapper
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** A price asked as a margin on a cost (BR-INV-040), before the server computes it. */
internal data class MarginAsk(
    val marginBp: Int,
    val costSource: CostSource,
)

/** UC-INV-026's filters: [branchId] a branch, or [baseOnly] the base and tier changes; [batchNumber] a batch's rows (BR-INV-040). */
internal class PriceChangeFilter(
    val productId: UUID?,
    val branchId: UUID?,
    val baseOnly: Boolean,
    val from: LocalDate?,
    val to: LocalDate?,
    val batchNumber: String? = null,
)

/**
 * UC-INV-023..028 (slice 12d): the price at a branch, the base and tier prices, the price history and the associate rate. Plain SQL
 * with locks and conditional updates, as the products: every change of a price inserts its history row in the same transaction,
 * which the database proves at commit (BR-INV-025, `product_price_change_required`). Lock order: the product `FOR NO KEY UPDATE`,
 * then its branch price row; the average cost is read without a lock (BR-INV-026 checks a figure of the moment).
 */
@Service
internal class PricingService(
    private val jdbc: JdbcClient,
    private val dimensions: Dimensions,
    private val taxRates: TaxRates,
    private val products: ProductService,
    private val audit: AuditWriter,
    private val actors: ActorDirectory,
    private val lights: MarginLightService,
    /** `purchasing`'s, when it is deployed (always in the application; absent in this module's own tests). */
    private val lastPurchases: List<LastPurchases>,
    private val clock: Clock,
) {
    private class Locked(
        val id: UUID,
        val code: String,
        val kind: ProductKind,
        val version: Long,
    )

    private class Stored(
        val unitPrice: Long,
        val version: Long,
    )

    /** One branch where a price was checked against the average cost (BR-INV-026). */
    private class Check(
        val branch: DimensionRef,
        val averageCost: Long,
        val unitPrice: Long,
        val netPrice: Long,
    ) {
        val below: Boolean get() = netPrice < averageCost
    }

    // ---- UC-INV-023 ------------------------------------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    fun priceList(
        branchId: UUID,
        text: String?,
        request: ListRequest,
        session: CurrentSession,
    ): SalePriceListResponse {
        val branch = dimensions.find(DimensionKind.BRANCH, listOf(branchId))[branchId] ?: throw notFound()
        val costs = InvPermissions.STOCK_COST_READ in session.permissions
        val rate = storeRate(jdbc)
        val vat = taxRates.vatRateBp(today())
        val order =
            request.sort.joinToString { key ->
                (if (key.field == "name") "p.name" else "p.code") + if (key.descending) " DESC" else ""
            } + ", p.id"
        val params =
            mutableMapOf<String, Any?>(
                "tenant" to TenantContext.require(),
                "branch" to branchId,
                "limit" to request.size + 1,
                "offset" to request.offset,
            )
        val search =
            text?.let {
                params["q"] = ProductService.like(ProductService.fold(it))
                " AND (${ProductService.folded("p.code")} LIKE :q OR ${ProductService.folded("p.name")} LIKE :q " +
                    "OR ${ProductService.folded("p.barcode")} LIKE :q)"
            } ?: ""

        class Row(
            val item: SalePriceItem,
            val chain: List<UUID?>,
        )
        val rows =
            jdbc
                .sql(
                    "SELECT p.id, p.code, p.name, p.kind, p.unit, p.class_id, c.parent_id AS parent1, c1.parent_id AS parent2, " +
                        "bp.unit_price AS branch_price, bp.version AS branch_version, " +
                        "(SELECT t.unit_price FROM product_price_tier t WHERE t.tenant_id = p.tenant_id AND t.product_id = p.id " +
                        "AND t.from_quantity = 0) AS base_price, EXISTS (SELECT 1 FROM product_price_tier t WHERE " +
                        "t.tenant_id = p.tenant_id AND t.product_id = p.id AND t.from_quantity > 0) AS tiered, " +
                        "b.quantity, b.value FROM product p " +
                        "LEFT JOIN product_branch_price bp ON bp.tenant_id = p.tenant_id AND bp.product_id = p.id " +
                        "AND bp.branch_id = :branch " +
                        "LEFT JOIN stock_balance b ON b.tenant_id = p.tenant_id AND b.product_id = p.id AND b.branch_id = :branch " +
                        "LEFT JOIN item_class c ON c.tenant_id = p.tenant_id AND c.id = p.class_id " +
                        "LEFT JOIN item_class c1 ON c1.tenant_id = c.tenant_id AND c1.id = c.parent_id " +
                        "WHERE p.tenant_id = :tenant AND p.active AND p.sellable$search ORDER BY $order LIMIT :limit OFFSET :offset",
                ).params(params)
                .query { rs, _ ->
                    val kind = ProductKind.valueOf(rs.getString("kind"))
                    val branchPrice = rs.getObject("branch_price") as Number?
                    val list = branchPrice?.toLong() ?: rs.getLong("base_price")
                    val store = storePrice(list, rate)
                    val cost =
                        if (costs && kind == ProductKind.PRODUCTO) {
                            ProductService.averageCost(rs.getLong("value"), rs.getLong("quantity"))
                        } else {
                            null
                        }
                    val item =
                        SalePriceItem(
                            product =
                                PricedProduct(
                                    rs.getObject("id", UUID::class.java),
                                    rs.getString("code"),
                                    rs.getString("name"),
                                    kind,
                                    rs.getString("unit"),
                                ),
                            listPrice = list,
                            source = if (branchPrice != null) PriceSource.BRANCH else PriceSource.TIER,
                            tiered = rs.getBoolean("tiered"),
                            branchPriceVersion = (rs.getObject("branch_version") as Number?)?.toLong() ?: 0,
                            storePrice = store,
                            averageCost = cost,
                            publicMarginBp = vat?.let { margin(netOf(list, it), cost) },
                            storeMarginBp = vat?.let { margin(netOf(store, it), cost) },
                            lastPurchase = null,
                            lastPurchaseMarginBp = null,
                            light = null,
                            lightRule = null,
                        )
                    Row(
                        item,
                        listOf(
                            rs.getObject("class_id", UUID::class.java),
                            rs.getObject("parent1", UUID::class.java),
                            rs.getObject("parent2", UUID::class.java),
                        ),
                    )
                }.list()
        val page = rows.take(request.size)
        val items =
            if (!costs) {
                page.map { it.item }
            } else {
                // BR-INV-027, BR-INV-028: the last net purchase of the page's goods, read once, and each one's light.
                val goods = page.filter { it.item.product.kind == ProductKind.PRODUCTO }.map { it.item.product.id }
                val last = lastPurchases.firstOrNull()?.of(goods, session.permissions).orEmpty()
                val rules = lights.rules()
                page.map { row ->
                    val item = row.item
                    val goodsRow = item.product.kind == ProductKind.PRODUCTO
                    val bought = if (goodsRow) last[item.product.id] else null
                    val rule = if (goodsRow) rules.ruleFor(row.chain) else null
                    item.copy(
                        lastPurchase = bought?.let { LastPurchaseRef(it.unitCost, it.date, it.invoiceNumber, it.supplierName) },
                        lastPurchaseMarginBp = bought?.let { b -> vat?.let { margin(netOf(item.listPrice, it), b.unitCost) } },
                        light = item.publicMarginBp?.let { m -> rule?.let { LightRules.light(m, it) } },
                        lightRule = rule,
                    )
                }
            }
        return SalePriceListResponse(
            branch = branch.ref(),
            storeDiscountBp = rate,
            vatRateBp = vat,
            items = items,
            page = PageInfo(size = request.size, hasNext = rows.size > request.size),
        )
    }

    // ---- UC-INV-024 ------------------------------------------------------------------------------------------------------------

    @Transactional
    fun setBranchPrice(
        productId: UUID,
        branchId: UUID,
        expectedVersion: Long,
        typed: Long?,
        ask: MarginAsk?,
        reason: String,
        confirmBelowCost: Boolean,
        session: CurrentSession,
    ): BranchPriceResponse {
        val costs = InvPermissions.STOCK_COST_READ in session.permissions
        val product = lockProduct(productId) ?: throw notFound()
        mayPrice(product.kind, costs) // E6
        if (ask != null) mayPrice(ProductKind.PRODUCTO, costs) // a margin is taken on a cost (BR-INV-040), so it needs `stock_cost.read`
        val branch = dimensions.find(DimensionKind.BRANCH, listOf(branchId), forShare = true)[branchId] ?: throw notFound() // E1
        val stored = storedPrice(productId, branchId)
        val version = stored?.version ?: 0
        if (version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to version)) // E3
        // E7 (BR-INV-040): the price a margin gives on the branch's average cost or on the last net purchase.
        val basis =
            ask?.let {
                val cost =
                    when (it.costSource) {
                        CostSource.AVERAGE ->
                            if (product.kind == ProductKind.PRODUCTO) costsAt(productId, listOf(branchId))[branchId] else null
                        CostSource.LAST_PURCHASE -> lastPurchase(productId)
                    }
                marginBasis(productId, it, cost)
            }
        val unitPrice = basis?.let { priceOf(it) } ?: typed
        if (stored?.unitPrice == unitPrice) {
            return BranchPriceResponse(productId, branch.ref(), unitPrice, version, false.takeIf { costs }) // A1
        }
        if (unitPrice != null && !branch.active) {
            // E4: a price stays at an inactive branch, and is removed there, but is not set there.
            throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors = listOf(FieldError(BRANCH_ID, FieldErrorCode.REFERENCE_INACTIVE)),
            )
        }
        // E5 (BR-INV-026): a good's price checked against the branch's average cost; the cost of the moment is recorded either way.
        // Only a holder of `stock_cost.read` gets here with a good (E6), so the refusal shows nothing they may not see.
        val averageCost = if (product.kind == ProductKind.PRODUCTO) costsAt(productId, listOf(branchId))[branchId] else null
        val check =
            if (unitPrice != null && averageCost != null) {
                Check(branch, averageCost, unitPrice, netOf(storePrice(unitPrice, storeRate(jdbc)), vatToday()))
            } else {
                null
            }
        val below = check?.below == true
        if (below && !confirmBelowCost) throw belowCost(listOfNotNull(check))

        val now = clock.instant()
        insertChange(
            jdbc,
            now,
            productId,
            branchId,
            listOfNotNull(stored?.let { PriceTier(0, it.unitPrice) }),
            listOfNotNull(unitPrice?.let { PriceTier(0, it) }),
            reason,
            below,
            averageCost,
            session.userId,
            basis,
        )
        val tenant = TenantContext.require()
        when {
            unitPrice == null ->
                jdbc
                    .sql("DELETE FROM product_branch_price WHERE tenant_id = :tenant AND product_id = :product AND branch_id = :branch")
                    .param("tenant", tenant)
                    .param("product", productId)
                    .param("branch", branchId)
                    .update()
            stored == null ->
                jdbc
                    .sql(
                        "INSERT INTO product_branch_price (tenant_id, product_id, branch_id, unit_price, created_at, created_by, " +
                            "updated_at, updated_by) VALUES (:tenant, :product, :branch, :price, :now, :user, :now, :user)",
                    ).param("tenant", tenant)
                    .param("product", productId)
                    .param("branch", branchId)
                    .param("price", unitPrice)
                    .param("now", now.toSqlTimestamp())
                    .param("user", session.userId)
                    .update()
            else ->
                jdbc
                    .sql(
                        "UPDATE product_branch_price SET unit_price = :price, updated_at = :now, updated_by = :user, " +
                            "version = version + 1 WHERE tenant_id = :tenant AND product_id = :product AND branch_id = :branch " +
                            "AND version = :version",
                    ).param("price", unitPrice)
                    .param("now", now.toSqlTimestamp())
                    .param("user", session.userId)
                    .param("tenant", tenant)
                    .param("product", productId)
                    .param("branch", branchId)
                    .param("version", version)
                    .update()
                    .also { check(it == 1) { "the row was locked, so the conditional update must find it" } }
        }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "product.branch_price_update",
                entityType = ProductService.ENTITY,
                entityId = productId,
                before = mapOf("code" to product.code, "branch" to branch.code, "unitPrice" to stored?.unitPrice),
                after =
                    mapOf(
                        "code" to product.code,
                        "branch" to branch.code,
                        "unitPrice" to unitPrice,
                        "reason" to reason,
                        "belowCost" to below,
                        "method" to (if (basis == null) PriceMethod.TYPED else PriceMethod.MARGIN).name,
                        "marginBp" to basis?.marginBp,
                        "costSource" to basis?.costSource?.name,
                        "costBasis" to basis?.costBasis,
                    ),
            ),
        )
        val after = storedPrice(productId, branchId)
        return BranchPriceResponse(productId, branch.ref(), after?.unitPrice, after?.version ?: 0, below.takeIf { costs })
    }

    // ---- UC-INV-025 ------------------------------------------------------------------------------------------------------------

    @Transactional
    fun setTiers(
        productId: UUID,
        expectedVersion: Long,
        typed: List<PriceTier>?,
        ask: MarginAsk?,
        reason: String,
        confirmBelowCost: Boolean,
        session: CurrentSession,
    ): ProductResponse {
        val costs = InvPermissions.STOCK_COST_READ in session.permissions
        val product = lockProduct(productId) ?: throw notFound()
        mayPrice(product.kind, costs) // E4
        if (ask != null) mayPrice(ProductKind.PRODUCTO, costs) // a margin is taken on a cost (BR-INV-040)
        if (product.version != expectedVersion) {
            throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to product.version)) // E3
        }
        val current = tiersOf(productId)
        // E6 (BR-INV-040): the base price a margin gives; the tiers above the base stay as they are.
        val basis =
            ask?.let {
                val cost =
                    when (it.costSource) {
                        CostSource.AVERAGE -> if (product.kind == ProductKind.PRODUCTO) baseAverageCost(productId) else null
                        CostSource.LAST_PURCHASE -> lastPurchase(productId)
                    }
                marginBasis(productId, it, cost)
            }
        val wanted =
            if (basis != null) {
                (listOf(PriceTier(0, priceOf(basis))) + current.filter { it.fromQuantity > 0 }).sortedBy { it.fromQuantity }
            } else {
                checkNotNull(typed).sortedBy { it.fromQuantity }
            }
        if (wanted == current) return products.get(productId, session) // A1
        // E5 (BR-INV-026): every tier, at every branch where the good has stock and no price of its own; the lowest tier decides.
        val checks =
            if (product.kind == ProductKind.PRODUCTO) {
                val costs = costsAt(productId, null)
                val branches = dimensions.find(DimensionKind.BRANCH, costs.keys)
                val rate = storeRate(jdbc)
                val vat = vatToday()
                val lowest = wanted.minOf { it.unitPrice }
                costs.entries
                    .sortedBy { branches[it.key]?.code }
                    .map { (branchId, cost) -> Check(branches.getValue(branchId), cost, lowest, netOf(storePrice(lowest, rate), vat)) }
            } else {
                emptyList()
            }
        val belowAt = checks.filter { it.below }
        if (belowAt.isNotEmpty() && !confirmBelowCost) throw belowCost(belowAt)

        val now = clock.instant()
        val tenant = TenantContext.require()
        insertChange(jdbc, now, productId, null, current, wanted, reason, belowAt.isNotEmpty(), null, session.userId, basis)
        jdbc
            .sql(
                "UPDATE product SET updated_at = :now, updated_by = :user, version = version + 1 WHERE tenant_id = :tenant " +
                    "AND id = :id AND version = :version",
            ).param("now", now.toSqlTimestamp())
            .param("user", session.userId)
            .param("tenant", tenant)
            .param("id", productId)
            .param("version", product.version)
            .update()
            .also { check(it == 1) { "the product was locked, so the conditional update must find it" } }
        jdbc
            .sql("DELETE FROM product_price_tier WHERE tenant_id = :tenant AND product_id = :id")
            .param("tenant", tenant)
            .param("id", productId)
            .update()
        insertTiers(jdbc, productId, wanted)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "product.price_tiers_update",
                entityType = ProductService.ENTITY,
                entityId = productId,
                before = mapOf("code" to product.code, "priceTiers" to current.map { it.asMap() }),
                after =
                    mapOf(
                        "code" to product.code,
                        "priceTiers" to wanted.map { it.asMap() },
                        "reason" to reason,
                        "belowCost" to belowAt.isNotEmpty(),
                        "belowCostAt" to belowAt.map { mapOf("branch" to it.branch.code, "averageCost" to it.averageCost) },
                        "method" to (if (basis == null) PriceMethod.TYPED else PriceMethod.MARGIN).name,
                        "marginBp" to basis?.marginBp,
                        "costSource" to basis?.costSource?.name,
                        "costBasis" to basis?.costBasis,
                    ),
            ),
        )
        return products.get(productId, session)
    }

    // ---- UC-INV-026 ------------------------------------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    fun history(
        filter: PriceChangeFilter,
        request: ListRequest,
        session: CurrentSession,
    ): com.bbacore.platform.api.list.ListResponse<PriceChangeResponse> {
        val conditions = mutableListOf("c.tenant_id = :tenant")
        val params =
            mutableMapOf<String, Any?>("tenant" to TenantContext.require(), "limit" to request.size + 1, "offset" to request.offset)
        filter.productId?.let {
            conditions += "c.product_id = :product"
            params["product"] = it
        }
        filter.branchId?.let {
            conditions += "c.branch_id = :branch"
            params["branch"] = it
        }
        if (filter.baseOnly) conditions += "c.branch_id IS NULL"
        filter.batchNumber?.let {
            // The batch's id by its unique number, then its rows by `product_price_change_batch_idx`.
            conditions += "c.batch_id = (SELECT b.id FROM price_batch b WHERE b.tenant_id = :tenant AND b.number = :batch)"
            params["batch"] = it
        }
        filter.from?.let {
            conditions += "c.changed_at >= :from"
            params["from"] = it.atStartOfDay(BusinessDate.ZONE).toInstant().toSqlTimestamp()
        }
        filter.to?.let {
            conditions += "c.changed_at < :to"
            params["to"] =
                it
                    .plusDays(1)
                    .atStartOfDay(BusinessDate.ZONE)
                    .toInstant()
                    .toSqlTimestamp()
        }
        val descending = request.sort.single().descending
        val direction = if (descending) "DESC" else "ASC"
        val costs = InvPermissions.STOCK_COST_READ in session.permissions

        class Raw(
            val response: PriceChangeResponse,
            val branchId: UUID?,
        )
        val rows =
            jdbc
                .sql(
                    "SELECT c.id, c.product_id, p.code, p.name, p.kind, p.unit, c.branch_id, c.before_prices::text AS before_prices, " +
                        "c.after_prices::text AS after_prices, c.reason, c.below_cost, c.avg_cost, c.method, c.margin_bp, c.cost_source, " +
                        "c.cost_basis, c.changed_by, c.changed_at, pb.number AS batch_number " +
                        "FROM product_price_change c JOIN product p ON p.tenant_id = c.tenant_id AND p.id = c.product_id " +
                        "LEFT JOIN price_batch pb ON pb.tenant_id = c.tenant_id AND pb.id = c.batch_id " +
                        "WHERE ${conditions.joinToString(" AND ")} ORDER BY c.changed_at $direction, c.id $direction " +
                        "LIMIT :limit OFFSET :offset",
                ).params(params)
                .query { rs, _ ->
                    Raw(
                        PriceChangeResponse(
                            id = rs.getObject("id", UUID::class.java),
                            product =
                                PricedProduct(
                                    rs.getObject("product_id", UUID::class.java),
                                    rs.getString("code"),
                                    rs.getString("name"),
                                    ProductKind.valueOf(rs.getString("kind")),
                                    rs.getString("unit"),
                                ),
                            branch = null,
                            before = parseTiers(rs.getString("before_prices")),
                            after = parseTiers(rs.getString("after_prices")),
                            reason = rs.getString("reason"),
                            belowCost = if (costs) rs.getBoolean("below_cost") else null,
                            averageCost = if (costs) (rs.getObject("avg_cost") as Number?)?.toLong() else null,
                            method = rs.getString("method")?.let { PriceMethod.valueOf(it) } ?: PriceMethod.TYPED,
                            marginBp = if (costs) (rs.getObject("margin_bp") as Number?)?.toInt() else null,
                            costSource = rs.getString("cost_source")?.let { CostSource.valueOf(it) },
                            costBasis = if (costs) (rs.getObject("cost_basis") as Number?)?.toLong() else null,
                            batchNumber = rs.getString("batch_number"),
                            changedBy = PersonRef(rs.getObject("changed_by", UUID::class.java), null),
                            changedAt = checkNotNull(rs.instantOrNull("changed_at")),
                        ),
                        rs.getObject("branch_id", UUID::class.java),
                    )
                }.list()
        val page = rows.take(request.size)
        val branches = dimensions.find(DimensionKind.BRANCH, page.mapNotNull { it.branchId }.distinct())
        val names = actors.namesOf(page.map { it.response.changedBy.id }.distinct())
        return com.bbacore.platform.api.list.ListResponse(
            page.map { raw ->
                raw.response.copy(
                    branch = raw.branchId?.let { branches[it]?.ref() },
                    changedBy = PersonRef(raw.response.changedBy.id, names[raw.response.changedBy.id]),
                )
            },
            PageInfo(size = request.size, hasNext = rows.size > request.size),
        )
    }

    // ---- UC-INV-027, UC-INV-028 ------------------------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    fun settings(): PriceSettingsResponse {
        val found = settingRow(lock = false)?.second ?: DEFAULT_SETTINGS
        return found.copy(changes = settingChanges())
    }

    /**
     * UC-INV-028 (stage 5, R-14 b): one segment's rate changed, with a reason; the history row is written in the same transaction
     * (`price_setting_change`, proved at commit). The version is the whole row's: a change of any segment raises it.
     */
    @Transactional
    fun changeSettings(
        expectedVersion: Long,
        segment: DiscountSegment,
        rate: Int,
        reason: String,
        session: CurrentSession,
    ): PriceSettingsResponse {
        val current = settingRow(lock = true)
        val version = current?.second?.version ?: 0
        if (version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to version)) // E2
        val rates = current?.second?.rates() ?: DEFAULT_RATES
        val before = rates.of(segment)
        if (before == rate) return settings() // A1: nothing changes, no history row
        val after =
            when (segment) {
                DiscountSegment.SOCIO -> rates.copy(socioBp = rate)
                DiscountSegment.EMPLEADO -> rates.copy(empleadoBp = rate)
                DiscountSegment.INSTITUCIONAL -> rates.copy(institucionalBp = rate)
            }
        val now = clock.instant()
        val id = current?.first ?: UuidV7.generate(now)
        // The history row first: the deferred check of the setting's row reads it at commit.
        jdbc
            .sql(
                "INSERT INTO price_setting_change (id, tenant_id, segment, before_bp, after_bp, reason, changed_by, changed_at) " +
                    "VALUES (:id, :tenant, :segment, :before, :after, :reason, :user, :now)",
            ).param("id", UuidV7.generate(now))
            .param("tenant", TenantContext.require())
            .param("segment", segment.name)
            .param("before", before)
            .param("after", rate)
            .param("reason", reason)
            .param("user", session.userId)
            .param("now", now.toSqlTimestamp())
            .update()
        if (current == null) {
            // Two first changes at once: the second waits on the unique tenant key, inserts nothing and answers the real version.
            val inserted =
                jdbc
                    .sql(
                        "INSERT INTO price_setting (id, tenant_id, socio_bp, empleado_bp, institucional_bp, created_at, created_by, " +
                            "updated_at, updated_by) VALUES (:id, :tenant, :socio, :empleado, :institucional, :now, :user, :now, :user) " +
                            "ON CONFLICT (tenant_id) DO NOTHING",
                    ).param("id", id)
                    .param("tenant", TenantContext.require())
                    .param("socio", after.socioBp)
                    .param("empleado", after.empleadoBp)
                    .param("institucional", after.institucionalBp)
                    .param("now", now.toSqlTimestamp())
                    .param("user", session.userId)
                    .update()
            if (inserted == 0) {
                throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to (settingRow(lock = false)?.second?.version ?: 0)))
            }
        } else {
            jdbc
                .sql(
                    "UPDATE price_setting SET socio_bp = :socio, empleado_bp = :empleado, institucional_bp = :institucional, " +
                        "updated_at = :now, updated_by = :user, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version",
                ).param("socio", after.socioBp)
                .param("empleado", after.empleadoBp)
                .param("institucional", after.institucionalBp)
                .param("now", now.toSqlTimestamp())
                .param("user", session.userId)
                .param("tenant", TenantContext.require())
                .param("id", id)
                .param("version", version)
                .update()
                .also { check(it == 1) { "the row was locked, so the conditional update must find it" } }
        }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "price_setting.update",
                entityType = SETTING_ENTITY,
                entityId = id,
                before = mapOf("segment" to segment.name, "rateBp" to before),
                after = mapOf("segment" to segment.name, "rateBp" to rate, "reason" to reason),
            ),
        )
        return settings()
    }

    /** The latest [HISTORY_SIZE] changes of the segments' rates, newest first (UC-INV-027). */
    private fun settingChanges(): List<PriceSettingChangeResponse> {
        val rows =
            jdbc
                .sql(
                    "SELECT id, segment, before_bp, after_bp, reason, changed_by, changed_at FROM price_setting_change " +
                        "WHERE tenant_id = :tenant ORDER BY changed_at DESC, id DESC LIMIT :limit",
                ).param("tenant", TenantContext.require())
                .param("limit", HISTORY_SIZE)
                .query { rs, _ ->
                    PriceSettingChangeResponse(
                        id = rs.getObject("id", UUID::class.java),
                        segment = DiscountSegment.valueOf(rs.getString("segment")),
                        beforeBp = rs.getInt("before_bp"),
                        afterBp = rs.getInt("after_bp"),
                        reason = rs.getString("reason"),
                        changedBy = PersonRef(rs.getObject("changed_by", UUID::class.java), null),
                        changedAt = checkNotNull(rs.instantOrNull("changed_at")),
                    )
                }.list()
        val names = actors.namesOf(rows.map { it.changedBy.id }.distinct())
        return rows.map { it.copy(changedBy = PersonRef(it.changedBy.id, names[it.changedBy.id])) }
    }

    // ---- helpers -------------------------------------------------------------------------------------------------------------

    /** BR-INV-028: the product's last net purchase per unit, when `purchasing` is deployed and the product has one. */
    private fun lastPurchase(productId: UUID): Long? =
        lastPurchases
            .firstOrNull()
            ?.of(listOf(productId), emptySet())
            ?.get(productId)
            ?.unitCost

    /**
     * BR-INV-040 for a base price: the average over the branches the base applies to with stock (those without a price of their
     * own, BR-INV-026's set): their stock value × 1 000 / their quantity, half away from zero; null when none has stock.
     */
    private fun baseAverageCost(productId: UUID): Long? =
        jdbc
            .sql(
                "SELECT coalesce(sum(b.value), 0) AS value, coalesce(sum(b.quantity), 0) AS quantity FROM stock_balance b " +
                    "WHERE b.tenant_id = :tenant AND b.product_id = :product AND b.quantity > 0 AND NOT EXISTS (SELECT 1 " +
                    "FROM product_branch_price bp WHERE bp.tenant_id = b.tenant_id AND bp.product_id = b.product_id " +
                    "AND bp.branch_id = b.branch_id)",
            ).param("tenant", TenantContext.require())
            .param("product", productId)
            .query { rs, _ -> ProductService.averageCost(rs.getLong("value"), rs.getLong("quantity")) }
            .single()

    /** E7 of UC-INV-024 (E6 of UC-INV-025): no cost of the chosen source, or none above 0, refuses the margin. */
    private fun marginBasis(
        productId: UUID,
        ask: MarginAsk,
        cost: Long?,
    ): MarginBasis {
        if (cost == null || cost < 1) {
            throw ApiException(InvErrorCode.INV_MARGIN_COST_MISSING, mapOf("productId" to productId, "costSource" to ask.costSource.name))
        }
        return MarginBasis(ask.marginBp, ask.costSource, cost)
    }

    /** BR-INV-040's price at today's IVA rate; above the highest price a list holds, the margin is refused (`OUT_OF_RANGE`). */
    private fun priceOf(basis: MarginBasis): Long {
        val price = MarginPricing.priceFor(basis.costBasis, basis.marginBp, vatToday())
        if (price > MAX_PRICE) {
            throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors =
                    listOf(
                        FieldError(
                            MARGIN_BP,
                            FieldErrorCode.OUT_OF_RANGE,
                            mapOf(
                                "min" to 0,
                                "max" to MarginPricing.MAX_MARGIN_BP,
                            ),
                        ),
                    ),
            )
        }
        return price
    }

    private fun lockProduct(id: UUID): Locked? =
        jdbc
            .sql("SELECT id, code, kind, version FROM product WHERE tenant_id = :tenant AND id = :id FOR NO KEY UPDATE")
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ ->
                Locked(
                    rs.getObject("id", UUID::class.java),
                    rs.getString("code"),
                    ProductKind.valueOf(rs.getString("kind")),
                    rs.getLong("version"),
                )
            }.optional()
            .orElse(null)

    private fun storedPrice(
        productId: UUID,
        branchId: UUID,
    ): Stored? =
        jdbc
            .sql(
                "SELECT unit_price, version FROM product_branch_price WHERE tenant_id = :tenant AND product_id = :product " +
                    "AND branch_id = :branch FOR UPDATE",
            ).param("tenant", TenantContext.require())
            .param("product", productId)
            .param("branch", branchId)
            .query { rs, _ -> Stored(rs.getLong("unit_price"), rs.getLong("version")) }
            .optional()
            .orElse(null)

    private fun tiersOf(productId: UUID): List<PriceTier> =
        jdbc
            .sql(
                "SELECT from_quantity, unit_price FROM product_price_tier WHERE tenant_id = :tenant AND product_id = :id " +
                    "ORDER BY from_quantity",
            ).param("tenant", TenantContext.require())
            .param("id", productId)
            .query { rs, _ -> PriceTier(rs.getLong("from_quantity"), rs.getLong("unit_price")) }
            .list()

    /**
     * The average cost (cents per unit) of [productId] at each branch with stock: among [branchIds], or, when null, every branch
     * where the product has no price of its own (a base or tier change, BR-INV-026).
     */
    private fun costsAt(
        productId: UUID,
        branchIds: List<UUID>?,
    ): Map<UUID, Long> =
        jdbc
            .sql(
                "SELECT b.branch_id, b.quantity, b.value FROM stock_balance b WHERE b.tenant_id = :tenant AND b.product_id = :product " +
                    "AND b.quantity > 0 " +
                    (
                        if (branchIds != null) {
                            "AND b.branch_id IN (:branches) "
                        } else {
                            "AND NOT EXISTS (SELECT 1 FROM product_branch_price bp WHERE bp.tenant_id = b.tenant_id " +
                                "AND bp.product_id = b.product_id AND bp.branch_id = b.branch_id) "
                        }
                    ) + "ORDER BY b.branch_id",
            ).param("tenant", TenantContext.require())
            .param("product", productId)
            .apply { if (branchIds != null) param("branches", branchIds) }
            .query { rs, _ ->
                rs.getObject("branch_id", UUID::class.java) to
                    checkNotNull(ProductService.averageCost(rs.getLong("value"), rs.getLong("quantity")))
            }.list()
            .toMap()

    /**
     * UC-INV-024 E6 and UC-INV-025 E4 (BR-INV-026, user decision 2026-12-07): a good's prices are checked against its cost, so
     * whoever sets them needs `stock_cost.read` as well as `sale_price.update`; a service has no cost and needs the first alone.
     * Asked after the product is found (an unknown id stays `404`) and before anything else is read.
     */
    private fun mayPrice(
        kind: ProductKind,
        costs: Boolean,
    ) {
        if (kind == ProductKind.PRODUCTO && !costs) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to InvPermissions.STOCK_COST_READ))
        }
    }

    /** E5's refusal; only a user with `stock_cost.read` reaches it ([mayPrice]), so it shows the costs. */
    private fun belowCost(checks: List<Check>): ApiException =
        ApiException(
            InvErrorCode.INV_PRICE_BELOW_COST,
            mapOf(
                "branches" to
                    checks.map {
                        mapOf(
                            "branch" to it.branch.code,
                            "unitPrice" to it.unitPrice,
                            "averageCost" to it.averageCost,
                            "netPrice" to it.netPrice,
                        )
                    },
            ),
        )

    private fun settingRow(lock: Boolean): Pair<UUID, PriceSettingsResponse>? =
        jdbc
            .sql(
                "SELECT id, socio_bp, empleado_bp, institucional_bp, version, updated_at, updated_by FROM price_setting " +
                    "WHERE tenant_id = :tenant" + if (lock) " FOR UPDATE" else "",
            ).param("tenant", TenantContext.require())
            .query { rs, _ ->
                rs.getObject("id", UUID::class.java) to
                    PriceSettingsResponse(
                        rs.getInt("socio_bp"),
                        rs.getInt("empleado_bp"),
                        rs.getInt("institucional_bp"),
                        rs.getLong("version"),
                        rs.instantOrNull("updated_at"),
                        rs.getObject("updated_by", UUID::class.java),
                        emptyList(),
                    )
            }.optional()
            .orElse(null)

    private fun today(): LocalDate = clock.instant().atZone(BusinessDate.ZONE).toLocalDate()

    /** The IVA rate in force today (BR-TAX-001); before the first rate on record, none. */
    private fun vatToday(): Int = taxRates.vatRateBp(today()) ?: 0

    private fun notFound() = ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    companion object {
        const val SETTING_ENTITY = "price_setting"
        const val BRANCH_ID = "branchId"
        const val MARGIN_BP = "marginBp"

        /** The highest price a branch or a tier may hold, cents (UC-INV-024 E2). */
        const val MAX_PRICE = 99_999_999_999L

        /** BR-SAL-024: the SOCIO's 5 % until the company changes it (D5); EMPLEADO and INSTITUCIONAL 0. */
        const val DEFAULT_RATE = 500
        const val MAX_RATE = 5000
        const val BP = 10_000L

        /** How many changes UC-INV-027 lists. */
        const val HISTORY_SIZE = 50
        val DEFAULT_RATES = SegmentRates(DEFAULT_RATE, 0, 0)
        val DEFAULT_SETTINGS = PriceSettingsResponse(DEFAULT_RATE, 0, 0, 0, null, null, emptyList())

        private val mapper = JsonMapper.builder().build()

        /** BR-SAL-024: the company's rate of each segment, the defaults without a row. */
        fun rates(jdbc: JdbcClient): SegmentRates =
            jdbc
                .sql("SELECT socio_bp, empleado_bp, institucional_bp FROM price_setting WHERE tenant_id = :tenant")
                .param("tenant", TenantContext.require())
                .query { rs, _ -> SegmentRates(rs.getInt("socio_bp"), rs.getInt("empleado_bp"), rs.getInt("institucional_bp")) }
                .optional()
                .orElse(DEFAULT_RATES)

        /** BR-INV-026 (4-L a): the highest rate a store customer can take on its own, the SOCIO's or the EMPLEADO's. */
        fun storeRate(jdbc: JdbcClient): Int = rates(jdbc).store()

        /** BR-INV-026: the store-segment price, round half up(price × (10 000 − rate) / 10 000). */
        fun storePrice(
            price: Long,
            rateBp: Int,
        ): Long = halfUp(price * (BP - rateBp), BP)

        /** BR-SAL-005's base of a price that includes IVA: round half up(price × 10 000 / (10 000 + rate)). */
        fun netOf(
            price: Long,
            vatBp: Int,
        ): Long = halfUp(price * BP, BP + vatBp)

        /** (net − cost) ÷ net in basis points, half away from zero; null without a cost or a price. */
        fun margin(
            net: Long,
            cost: Long?,
        ): Long? {
            if (cost == null || net <= 0) return null
            return BigDecimal
                .valueOf((net - cost) * BP)
                .divide(BigDecimal.valueOf(net), 0, RoundingMode.HALF_UP)
                .toLong()
        }

        private fun halfUp(
            numerator: Long,
            denominator: Long,
        ): Long = (numerator * 2 + denominator) / (denominator * 2)

        /** BR-INV-025: one history row, inserted before the price it records changes (the database checks it at commit). */
        fun insertChange(
            jdbc: JdbcClient,
            now: Instant,
            productId: UUID,
            branchId: UUID?,
            before: List<PriceTier>,
            after: List<PriceTier>,
            reason: String?,
            belowCost: Boolean,
            averageCost: Long?,
            user: UUID,
            basis: MarginBasis? = null,
            batchId: UUID? = null,
        ) {
            jdbc
                .sql(
                    "INSERT INTO product_price_change (id, tenant_id, product_id, branch_id, before_prices, after_prices, reason, " +
                        "below_cost, avg_cost, changed_by, changed_at, method, margin_bp, cost_source, cost_basis, batch_id) " +
                        "VALUES (:id, :tenant, :product, :branch, CAST(:before AS jsonb), CAST(:after AS jsonb), :reason, :below, :cost, " +
                        ":user, " +
                        ":now, :method, :margin, :source, :basis, :batch)",
                ).param("id", UuidV7.generate(now))
                .param("method", (if (basis == null) PriceMethod.TYPED else PriceMethod.MARGIN).name)
                .param("margin", basis?.marginBp)
                .param("source", basis?.costSource?.name)
                .param("basis", basis?.costBasis)
                .param("batch", batchId)
                .param("tenant", TenantContext.require())
                .param("product", productId)
                .param("branch", branchId)
                .param("before", mapper.writeValueAsString(before.map { it.asMap() }))
                .param("after", mapper.writeValueAsString(after.map { it.asMap() }))
                .param("reason", reason)
                .param("below", belowCost)
                .param("cost", averageCost)
                .param("user", user)
                .param("now", now.toSqlTimestamp())
                .update()
        }

        fun insertTiers(
            jdbc: JdbcClient,
            productId: UUID,
            tiers: List<PriceTier>,
        ) {
            tiers.sortedBy { it.fromQuantity }.forEach {
                jdbc
                    .sql(
                        "INSERT INTO product_price_tier (tenant_id, product_id, from_quantity, unit_price) " +
                            "VALUES (:tenant, :id, :from, :price)",
                    ).param("tenant", TenantContext.require())
                    .param("id", productId)
                    .param("from", it.fromQuantity)
                    .param("price", it.unitPrice)
                    .update()
            }
        }

        fun parseTiers(json: String): List<PriceTier> =
            mapper.readTree(json).map { PriceTier(it.get("fromQuantity").longValue(), it.get("unitPrice").longValue()) }

        private fun PriceTier.asMap() = mapOf("fromQuantity" to fromQuantity, "unitPrice" to unitPrice)
    }
}
