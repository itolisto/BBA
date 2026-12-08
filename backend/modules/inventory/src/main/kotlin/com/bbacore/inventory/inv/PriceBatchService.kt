package com.bbacore.inventory.inv

import com.bbacore.audit.api.ActorDirectory
import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.inventory.api.CostSource
import com.bbacore.inventory.api.LastPurchase
import com.bbacore.inventory.api.LastPurchases
import com.bbacore.inventory.api.MarginPricing
import com.bbacore.kernel.UuidV7
import com.bbacore.numbering.api.NumberSequences
import com.bbacore.org.api.DimensionKind
import com.bbacore.org.api.DimensionRef
import com.bbacore.org.api.Dimensions
import com.bbacore.platform.api.error.AccessErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.time.BusinessDate
import com.bbacore.tax.api.TaxRates
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * UC-INV-041 and UC-INV-042 (T-PRICE stage 2, BR-INV-040): the preview and the publication of a price batch for one list, the base
 * prices or one branch. Set-based: every read of the batch's products is one statement for all of them (the products, their prices
 * at the list, their costs, their last purchases, the light rules), so a batch of 500 lines costs a fixed number of reads; the
 * writes are one history row and one price per line. Lock order (UC-INV-042): the products `FOR NO KEY UPDATE` in id order, the
 * branch `FOR SHARE`, the branch price rows `FOR UPDATE`; the number last, after every check, so a refused batch takes none.
 */
@Service
internal class PriceBatchService(
    private val jdbc: JdbcClient,
    private val dimensions: Dimensions,
    private val taxRates: TaxRates,
    private val audit: AuditWriter,
    private val actors: ActorDirectory,
    private val lights: MarginLightService,
    private val numbers: NumberSequences,
    /** `purchasing`'s, when it is deployed (always in the application; absent in this module's own tests). */
    private val lastPurchases: List<LastPurchases>,
    private val clock: Clock,
) {
    /** A product of the batch with what the list holds for it now. */
    private class Item(
        val product: PricedProduct,
        val active: Boolean,
        val sellable: Boolean,
        val productVersion: Long,
        val chain: List<UUID?>,
    ) {
        val id: UUID get() = product.id
        val goods: Boolean get() = product.kind == ProductKind.PRODUCTO
        val forSale: Boolean get() = active && sellable
    }

    /** What the batch's list holds for its products, read once. */
    private class ListState(
        val branchPrices: Map<UUID, Pair<Long, Long>>,
        val tiers: Map<UUID, List<PriceTier>>,
        /** The average cost a line is measured on: the branch's, or for the base list the average where the base applies. */
        val averageCosts: Map<UUID, Long>,
        /** BR-INV-026's branches for the base list: each product's (branch, average cost) where it has stock and no own price. */
        val baseBranchCosts: Map<UUID, List<Pair<UUID, Long>>>,
    ) {
        fun basePrice(id: UUID): Long? = tiers[id]?.firstOrNull { it.fromQuantity == 0L }?.unitPrice

        fun current(
            id: UUID,
            branch: Boolean,
        ): Long? = if (branch) branchPrices[id]?.first ?: basePrice(id) else basePrice(id)

        fun version(
            item: Item,
            branch: Boolean,
        ): Long = if (branch) branchPrices[item.id]?.second ?: 0 else item.productVersion
    }

    /** One branch where a line's price was checked against the average cost (BR-INV-026). */
    private class Check(
        val branchId: UUID,
        val averageCost: Long,
        val unitPrice: Long,
        val netPrice: Long,
    ) {
        val below: Boolean get() = netPrice < averageCost
    }

    // ---- UC-INV-041 ------------------------------------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    fun preview(
        branchId: UUID?,
        selection: BatchSelection,
        method: PriceMethod,
        ask: MarginAsk?,
        typed: Map<UUID, Long>,
        session: CurrentSession,
    ): PriceBatchPreviewResponse {
        mayBatch(session)
        val branch = branchId?.let { dimensions.find(DimensionKind.BRANCH, listOf(it))[it] ?: throw notFound() }
        val ids: List<UUID> = selection.productIds ?: picked(selection.nodeId, selection.q)
        val items = products(ids, lock = false)
        val state = listState(items.filter { it.forSale }.map { it.id }, branchId, lock = false)
        val vatRate = taxRates.vatRateBp(today())
        val vat = vatRate ?: 0
        val rate = PricingService.associateRate(jdbc)
        val rules = lights.rules()
        val last = lastPurchases.firstOrNull()?.of(items.filter { it.goods && it.forSale }.map { it.id }, session.permissions).orEmpty()
        val known = items.map { it.id }.toSet()
        // A4: an id the company does not have is its own problem line, after the others.
        val unknown = selection.productIds.orEmpty().filter { it !in known }
        val lines =
            items.sortedWith(compareBy({ it.product.code }, { it.id })).map { item ->
                val current = state.current(item.id, branch != null) ?: 0
                val version = state.version(item, branch != null)
                if (!item.forSale) return@map problemLine(item.product, version, current, null, InvErrorCode.INV_PRODUCT_NOT_FOR_SALE.name)
                val bought = if (item.goods) last[item.id] else null
                val average = if (item.goods) state.averageCosts[item.id] else null
                val basis =
                    ask?.let {
                        val cost = costOf(item, it.costSource, average, bought)
                        if (cost == null || cost < 1) {
                            return@map problemLine(item.product, version, current, bought, InvErrorCode.INV_MARGIN_COST_MISSING.name)
                        }
                        MarginBasis(it.marginBp, it.costSource, cost)
                    }
                val proposed = basis?.let { MarginPricing.priceFor(it.costBasis, it.marginBp, vat) } ?: typed[item.id] ?: current
                if (proposed > PricingService.MAX_PRICE) {
                    return@map problemLine(item.product, version, current, bought, GenericErrorCode.VALIDATION_FAILED.name)
                }
                val net = vatRate?.let { PricingService.netOf(proposed, it) }
                val margin = net?.let { PricingService.margin(it, average) }
                val below = checks(item, proposed, branchId, state, rate, vat).any { it.below }
                PriceBatchPreviewLine(
                    product = item.product,
                    version = version,
                    currentPrice = current,
                    proposedPrice = proposed.takeIf { it > 0 },
                    costBasis = basis?.costBasis,
                    averageCost = average,
                    lastPurchase = bought?.let { LastPurchaseRef(it.unitCost, it.date, it.invoiceNumber, it.supplierName) },
                    netPrice = net,
                    gain = if (net != null && average != null) net - average else null,
                    marginBp = margin,
                    light = margin?.let { m -> if (item.goods) LightRules.light(m, rules.ruleFor(item.chain)) else null },
                    belowCost = below,
                    // A product with no price yet and none typed: no proposal until a price is typed (A3).
                    problem = null,
                )
            } +
                unknown.map { id ->
                    problemLine(PricedProduct(id, "", "", ProductKind.PRODUCTO, ""), 0, 0, null, GenericErrorCode.RESOURCE_NOT_FOUND.name)
                }
        return PriceBatchPreviewResponse(
            branch = branch?.ref(),
            vatRateBp = vatRate,
            method = method,
            marginBp = ask?.marginBp,
            costSource = ask?.costSource,
            lines = lines,
            lineCount = lines.size,
            belowCostCount = lines.count { it.belowCost },
            problemCount = lines.count { it.problem != null },
        )
    }

    // ---- UC-INV-042 ------------------------------------------------------------------------------------------------------------

    @Transactional
    fun publish(
        branchId: UUID?,
        reason: String,
        confirmBelowCost: Boolean,
        asked: List<BatchLineAsk>,
        session: CurrentSession,
    ): PriceBatchResponse {
        mayBatch(session)
        // Step 4: the products in id order, then the branch, then its price rows.
        val items = products(asked.map { it.productId }, lock = true).associateBy { it.id }
        val branch: DimensionRef? =
            branchId?.let { dimensions.find(DimensionKind.BRANCH, listOf(it), forShare = true)[it] ?: throw notFound() }
        if (branch != null && !branch.active) {
            throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors = listOf(FieldError(BRANCH_ID, FieldErrorCode.REFERENCE_INACTIVE)),
            )
        }
        val state = listState(items.keys.toList(), branchId, lock = true)
        val vat = vatToday()
        val rate = PricingService.associateRate(jdbc)
        val needsLast = asked.any { it.ask?.costSource == CostSource.LAST_PURCHASE }
        val last = if (needsLast) lastPurchases.firstOrNull()?.of(items.keys, emptySet()).orEmpty() else emptyMap()

        class Planned(
            val line: Int,
            val item: Item,
            val before: Long?,
            val after: Long,
            val basis: MarginBasis?,
            val checks: List<Check>,
        ) {
            val below: Boolean get() = checks.any { it.below }
        }
        val planned =
            asked
                .mapIndexed { line, a ->
                    val item = items[a.productId] ?: throw lineRefused(line, a.productId, GenericErrorCode.RESOURCE_NOT_FOUND.name)
                    if (!item.forSale) {
                        throw lineRefused(
                            line,
                            a.productId,
                            InvErrorCode.INV_PRODUCT_NOT_FOR_SALE.name,
                            mapOf(
                                "product" to item.product.code,
                            ),
                        )
                    }
                    val version = state.version(item, branchId != null)
                    if (version != a.version) {
                        throw lineRefused(line, a.productId, GenericErrorCode.VERSION_CONFLICT.name, mapOf("current" to version))
                    }
                    val basis =
                        a.ask?.let {
                            val average = if (item.goods) state.averageCosts[item.id] else null
                            val cost = costOf(item, it.costSource, average, last[item.id])
                            if (cost == null || cost < 1) {
                                throw lineRefused(
                                    line,
                                    a.productId,
                                    InvErrorCode.INV_MARGIN_COST_MISSING.name,
                                    mapOf("productId" to a.productId, "costSource" to it.costSource.name),
                                )
                            }
                            MarginBasis(it.marginBp, it.costSource, cost)
                        }
                    val price = basis?.let { MarginPricing.priceFor(it.costBasis, it.marginBp, vat) } ?: checkNotNull(a.unitPrice)
                    if (price > PricingService.MAX_PRICE) {
                        throw lineRefused(
                            line,
                            a.productId,
                            GenericErrorCode.VALIDATION_FAILED.name,
                            mapOf(
                                "fieldErrors" to
                                    listOf(
                                        mapOf(
                                            "field" to MARGIN_BP,
                                            "code" to FieldErrorCode.OUT_OF_RANGE.name,
                                            "params" to mapOf("min" to 0, "max" to MarginPricing.MAX_MARGIN_BP),
                                        ),
                                    ),
                            ),
                        )
                    }
                    val before = if (branchId != null) state.branchPrices[item.id]?.first else state.basePrice(item.id)
                    // A2 (BR-INV-025): a line at the price it already has changes nothing and is left out.
                    if (before ==
                        price
                    ) {
                        null
                    } else {
                        Planned(line, item, before, price, basis, checks(item, price, branchId, state, rate, vat))
                    }
                }.filterNotNull()
        if (planned.isEmpty()) {
            // E2: every line at its current price, so the batch would change nothing.
            throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors = listOf(FieldError(LINES, FieldErrorCode.NOT_ALLOWED_VALUE)),
            )
        }
        // E4 (BR-INV-026): one confirmation for every line below cost.
        val belowLines = planned.filter { it.below }
        if (belowLines.isNotEmpty() && !confirmBelowCost) {
            val names = dimensions.find(DimensionKind.BRANCH, belowLines.flatMap { l -> l.checks.map { it.branchId } }.toSet())
            throw ApiException(
                InvErrorCode.INV_PRICE_BELOW_COST,
                mapOf(
                    "lines" to
                        belowLines.map { p ->
                            mapOf(
                                "line" to p.line,
                                "productId" to p.item.id,
                                "branches" to
                                    p.checks.filter { it.below }.map {
                                        mapOf(
                                            "branch" to names[it.branchId]?.code,
                                            "unitPrice" to it.unitPrice,
                                            "averageCost" to it.averageCost,
                                            "netPrice" to it.netPrice,
                                        )
                                    },
                            )
                        },
                ),
            )
        }

        // Step 5: the number, the batch, then per line its history row and its price.
        val now = clock.instant()
        val tenant = TenantContext.require()
        val number = numbers.next(SERIES, today().year)
        val batchId = UuidV7.generate(now)
        jdbc
            .sql(
                "INSERT INTO price_batch (id, tenant_id, number, branch_id, reason, line_count, below_cost_count, created_by, " +
                    "created_at) VALUES (:id, :tenant, :number, :branch, :reason, :lines, :below, :user, :now)",
            ).param("id", batchId)
            .param("tenant", tenant)
            .param("number", number)
            .param("branch", branchId)
            .param("reason", reason)
            .param("lines", planned.size)
            .param("below", belowLines.size)
            .param("user", session.userId)
            .param("now", now.toSqlTimestamp())
            .update()
        val published =
            planned.map { p ->
                if (branchId != null) {
                    publishBranchLine(p.item, p.before, p.after, p.basis, p.below, state, branchId, reason, batchId, now, session.userId)
                } else {
                    publishBaseLine(p.item, p.after, p.basis, p.below, state, reason, batchId, now, session.userId)
                }.let { version -> PriceBatchLine(p.item.product, p.before, p.after, version, methodOf(p.basis), p.below) }
            }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "price_batch.publish",
                entityType = ENTITY,
                entityId = batchId,
                before = null,
                after =
                    mapOf(
                        "number" to number,
                        "branch" to branch?.code,
                        "reason" to reason,
                        "lineCount" to published.size,
                        "belowCostCount" to belowLines.size,
                        "lines" to
                            published.map {
                                mapOf(
                                    "code" to it.product.code,
                                    "before" to it.before,
                                    "after" to it.after,
                                    "method" to it.method.name,
                                    "belowCost" to it.belowCost,
                                )
                            },
                    ),
            ),
        )
        return PriceBatchResponse(
            id = batchId,
            number = number,
            branch = branch?.ref(),
            reason = reason,
            lineCount = published.size,
            belowCostCount = belowLines.size,
            lines = published,
            createdBy = PersonRef(session.userId, actors.namesOf(listOf(session.userId))[session.userId]),
            createdAt = now,
        )
    }

    /** A branch line: the history row (BR-INV-025), then the branch's price inserted or changed; answers its new version. */
    private fun publishBranchLine(
        item: Item,
        before: Long?,
        after: Long,
        basis: MarginBasis?,
        below: Boolean,
        state: ListState,
        branchId: UUID,
        reason: String,
        batchId: UUID,
        now: Instant,
        user: UUID,
    ): Long {
        val stored = state.branchPrices[item.id]
        PricingService.insertChange(
            jdbc,
            now,
            item.id,
            branchId,
            listOfNotNull(before?.let { PriceTier(0, it) }),
            listOf(PriceTier(0, after)),
            reason,
            below,
            if (item.goods) state.averageCosts[item.id] else null,
            user,
            basis,
            batchId,
        )
        val tenant = TenantContext.require()
        if (stored == null) {
            jdbc
                .sql(
                    "INSERT INTO product_branch_price (tenant_id, product_id, branch_id, unit_price, created_at, created_by, " +
                        "updated_at, updated_by) VALUES (:tenant, :product, :branch, :price, :now, :user, :now, :user)",
                ).param("tenant", tenant)
                .param("product", item.id)
                .param("branch", branchId)
                .param("price", after)
                .param("now", now.toSqlTimestamp())
                .param("user", user)
                .update()
            return 1
        }
        jdbc
            .sql(
                "UPDATE product_branch_price SET unit_price = :price, updated_at = :now, updated_by = :user, version = version + 1 " +
                    "WHERE tenant_id = :tenant AND product_id = :product AND branch_id = :branch AND version = :version",
            ).param("price", after)
            .param("now", now.toSqlTimestamp())
            .param("user", user)
            .param("tenant", tenant)
            .param("product", item.id)
            .param("branch", branchId)
            .param("version", stored.second)
            .update()
            .also { check(it == 1) { "the row was locked, so the conditional update must find it" } }
        return stored.second + 1
    }

    /** A base line: the history row, the product's version + 1, its tier from 0 replaced, the higher tiers kept. */
    private fun publishBaseLine(
        item: Item,
        after: Long,
        basis: MarginBasis?,
        below: Boolean,
        state: ListState,
        reason: String,
        batchId: UUID,
        now: Instant,
        user: UUID,
    ): Long {
        val current = state.tiers[item.id].orEmpty()
        val wanted = (listOf(PriceTier(0, after)) + current.filter { it.fromQuantity > 0 }).sortedBy { it.fromQuantity }
        PricingService.insertChange(jdbc, now, item.id, null, current, wanted, reason, below, null, user, basis, batchId)
        val tenant = TenantContext.require()
        jdbc
            .sql(
                "UPDATE product SET updated_at = :now, updated_by = :user, version = version + 1 WHERE tenant_id = :tenant " +
                    "AND id = :id AND version = :version",
            ).param("now", now.toSqlTimestamp())
            .param("user", user)
            .param("tenant", tenant)
            .param("id", item.id)
            .param("version", item.productVersion)
            .update()
            .also { check(it == 1) { "the product was locked, so the conditional update must find it" } }
        jdbc
            .sql("DELETE FROM product_price_tier WHERE tenant_id = :tenant AND product_id = :id")
            .param("tenant", tenant)
            .param("id", item.id)
            .update()
        PricingService.insertTiers(jdbc, item.id, wanted)
        return item.productVersion + 1
    }

    // ---- reads ---------------------------------------------------------------------------------------------------------------

    /** UC-INV-041 E3: the active products for sale under [nodeId] (its subtree) matching [q], at most [MAX_LINES], in code order. */
    private fun picked(
        nodeId: UUID?,
        q: String?,
    ): List<UUID> {
        val params = mutableMapOf<String, Any?>("tenant" to TenantContext.require(), "limit" to MAX_LINES + 1)
        val conditions = mutableListOf("p.tenant_id = :tenant", "p.active", "p.sellable")
        nodeId?.let { id ->
            val path =
                jdbc
                    .sql("SELECT path FROM item_class WHERE tenant_id = :tenant AND id = :id")
                    .param("tenant", TenantContext.require())
                    .param("id", id)
                    .query(String::class.java)
                    .optional()
                    .orElseThrow { notFound() }
            params["path"] = path
            params["prefix"] = "$path/"
            conditions +=
                "p.class_id IN (SELECT c.id FROM item_class c WHERE c.tenant_id = :tenant AND (c.path = :path " +
                "OR left(c.path, length(:prefix)) = :prefix))"
        }
        q?.let {
            params["q"] = ProductService.like(ProductService.fold(it))
            conditions += "(${ProductService.folded("p.code")} LIKE :q OR ${ProductService.folded("p.name")} LIKE :q " +
                "OR ${ProductService.folded("p.barcode")} LIKE :q)"
        }
        val ids =
            jdbc
                .sql("SELECT p.id FROM product p WHERE ${conditions.joinToString(" AND ")} ORDER BY p.code, p.id LIMIT :limit")
                .params(params)
                .query { rs, _ -> rs.getObject(1, UUID::class.java) }
                .list()
        if (ids.size > MAX_LINES) {
            throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors = listOf(FieldError(if (nodeId != null) NODE_ID else Q, FieldErrorCode.TOO_LONG, mapOf("max" to MAX_LINES))),
            )
        }
        return ids
    }

    /** The products among [ids] of the company, with their node chain; locked `FOR NO KEY UPDATE` in id order when [lock]. */
    private fun products(
        ids: Collection<UUID>,
        lock: Boolean,
    ): List<Item> {
        if (ids.isEmpty()) return emptyList()
        return jdbc
            .sql(
                "SELECT p.id, p.code, p.name, p.kind, p.unit, p.active, p.sellable, p.version, p.class_id, c.parent_id AS parent1, " +
                    "c1.parent_id AS parent2 FROM product p " +
                    "LEFT JOIN item_class c ON c.tenant_id = p.tenant_id AND c.id = p.class_id " +
                    "LEFT JOIN item_class c1 ON c1.tenant_id = c.tenant_id AND c1.id = c.parent_id " +
                    "WHERE p.tenant_id = :tenant AND p.id = ANY(:ids) ORDER BY p.id" + if (lock) " FOR NO KEY UPDATE OF p" else "",
            ).param("tenant", TenantContext.require())
            .param("ids", ids.distinct().toTypedArray())
            .query { rs, _ ->
                Item(
                    PricedProduct(
                        rs.getObject("id", UUID::class.java),
                        rs.getString("code"),
                        rs.getString("name"),
                        ProductKind.valueOf(rs.getString("kind")),
                        rs.getString("unit"),
                    ),
                    rs.getBoolean("active"),
                    rs.getBoolean("sellable"),
                    rs.getLong("version"),
                    listOf(
                        rs.getObject("class_id", UUID::class.java),
                        rs.getObject("parent1", UUID::class.java),
                        rs.getObject("parent2", UUID::class.java),
                    ),
                )
            }.list()
    }

    /** The list's prices and costs of [ids]: one statement each. The branch price rows `FOR UPDATE` when [lock]. */
    private fun listState(
        ids: List<UUID>,
        branchId: UUID?,
        lock: Boolean,
    ): ListState {
        if (ids.isEmpty()) return ListState(emptyMap(), emptyMap(), emptyMap(), emptyMap())
        val tenant = TenantContext.require()
        val array = ids.toTypedArray()
        val branchPrices =
            if (branchId == null) {
                emptyMap()
            } else {
                jdbc
                    .sql(
                        "SELECT product_id, unit_price, version FROM product_branch_price WHERE tenant_id = :tenant " +
                            "AND branch_id = :branch AND product_id = ANY(:ids) ORDER BY product_id" + if (lock) " FOR UPDATE" else "",
                    ).param("tenant", tenant)
                    .param("branch", branchId)
                    .param("ids", array)
                    .query { rs, _ -> rs.getObject("product_id", UUID::class.java) to (rs.getLong("unit_price") to rs.getLong("version")) }
                    .list()
                    .toMap()
            }
        val tiers =
            jdbc
                .sql(
                    "SELECT product_id, from_quantity, unit_price FROM product_price_tier WHERE tenant_id = :tenant " +
                        "AND product_id = ANY(:ids) ORDER BY product_id, from_quantity",
                ).param("tenant", tenant)
                .param("ids", array)
                .query { rs, _ ->
                    rs.getObject("product_id", UUID::class.java) to
                        PriceTier(rs.getLong("from_quantity"), rs.getLong("unit_price"))
                }.list()
                .groupBy({ it.first }, { it.second })
        return if (branchId != null) {
            val costs =
                jdbc
                    .sql(
                        "SELECT product_id, quantity, value FROM stock_balance WHERE tenant_id = :tenant AND branch_id = :branch " +
                            "AND product_id = ANY(:ids) AND quantity > 0 ORDER BY product_id",
                    ).param("tenant", tenant)
                    .param("branch", branchId)
                    .param("ids", array)
                    .query { rs, _ ->
                        rs.getObject("product_id", UUID::class.java) to
                            checkNotNull(ProductService.averageCost(rs.getLong("value"), rs.getLong("quantity")))
                    }.list()
                    .toMap()
            ListState(branchPrices, tiers, costs, emptyMap())
        } else {
            // BR-INV-026's branches for the base list: those with stock and no price of their own.
            class Row(
                val product: UUID,
                val branch: UUID,
                val quantity: Long,
                val value: Long,
            )
            val rows =
                jdbc
                    .sql(
                        "SELECT b.product_id, b.branch_id, b.quantity, b.value FROM stock_balance b WHERE b.tenant_id = :tenant " +
                            "AND b.product_id = ANY(:ids) AND b.quantity > 0 AND NOT EXISTS (SELECT 1 FROM product_branch_price bp " +
                            "WHERE bp.tenant_id = b.tenant_id AND bp.product_id = b.product_id AND bp.branch_id = b.branch_id) " +
                            "ORDER BY b.product_id, b.branch_id",
                    ).param("tenant", tenant)
                    .param("ids", array)
                    .query { rs, _ ->
                        Row(
                            rs.getObject("product_id", UUID::class.java),
                            rs.getObject("branch_id", UUID::class.java),
                            rs.getLong("quantity"),
                            rs.getLong("value"),
                        )
                    }.list()
                    .groupBy { it.product }
            ListState(
                branchPrices,
                tiers,
                rows
                    .mapValues { (_, list) -> ProductService.averageCost(list.sumOf { it.value }, list.sumOf { it.quantity }) }
                    .filterValues { it != null }
                    .mapValues { checkNotNull(it.value) },
                rows.mapValues { (_, list) ->
                    list.map { it.branch to checkNotNull(ProductService.averageCost(it.value, it.quantity)) }
                },
            )
        }
    }

    // ---- helpers -------------------------------------------------------------------------------------------------------------

    /** BR-INV-040's cost of the chosen source: the average (none for a service), or the last net purchase. */
    private fun costOf(
        item: Item,
        source: CostSource,
        average: Long?,
        bought: LastPurchase?,
    ): Long? =
        when (source) {
            CostSource.AVERAGE -> if (item.goods) average else null
            CostSource.LAST_PURCHASE -> bought?.unitCost
        }

    /**
     * BR-INV-026's check of a good's [price]: at the branch, or for the base list at each branch it applies to with stock, the
     * lowest tier after the change deciding (UC-INV-025 E5).
     */
    private fun checks(
        item: Item,
        price: Long,
        branchId: UUID?,
        state: ListState,
        rate: Int,
        vat: Int,
    ): List<Check> {
        if (!item.goods || price < 1) return emptyList()
        if (branchId != null) {
            val cost = state.averageCosts[item.id] ?: return emptyList()
            return listOf(Check(branchId, cost, price, PricingService.netOf(PricingService.associatePrice(price, rate), vat)))
        }
        val lowest =
            (
                state.tiers[item.id]
                    .orEmpty()
                    .filter { it.fromQuantity > 0 }
                    .map { it.unitPrice } + price
            ).min()
        val net = PricingService.netOf(PricingService.associatePrice(lowest, rate), vat)
        return state.baseBranchCosts[item.id].orEmpty().map { (branch, cost) -> Check(branch, cost, lowest, net) }
    }

    private fun problemLine(
        product: PricedProduct,
        version: Long,
        current: Long,
        bought: LastPurchase?,
        problem: String,
    ) = PriceBatchPreviewLine(
        product = product,
        version = version,
        currentPrice = current,
        proposedPrice = null,
        costBasis = null,
        averageCost = null,
        lastPurchase = bought?.let { LastPurchaseRef(it.unitCost, it.date, it.invoiceNumber, it.supplierName) },
        netPrice = null,
        gain = null,
        marginBp = null,
        light = null,
        belowCost = false,
        problem = problem,
    )

    /** Both permissions (UC-INV-041 E1, UC-INV-042 E1): `sale_price.update` is the endpoint's; the costs are shown and used. */
    private fun mayBatch(session: CurrentSession) {
        if (InvPermissions.STOCK_COST_READ !in session.permissions) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to InvPermissions.STOCK_COST_READ))
        }
    }

    private fun lineRefused(
        line: Int,
        productId: UUID,
        reason: String,
        params: Map<String, Any?> = emptyMap(),
    ) = ApiException(
        InvErrorCode.INV_PRICE_BATCH_LINE_REFUSED,
        mapOf("line" to line, "productId" to productId, "reason" to reason, "reasonParams" to params),
    )

    private fun methodOf(basis: MarginBasis?) = if (basis == null) PriceMethod.TYPED else PriceMethod.MARGIN

    private fun today(): LocalDate = clock.instant().atZone(BusinessDate.ZONE).toLocalDate()

    private fun vatToday(): Int = taxRates.vatRateBp(today()) ?: 0

    private fun notFound() = ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    companion object {
        const val ENTITY = "price_batch"
        const val SERIES = "MP"

        /** User answer 4 (a), 2026-12-08: at most 500 lines a batch, one transaction. */
        const val MAX_LINES = 500
        const val BRANCH_ID = "branchId"
        const val NODE_ID = "nodeId"
        const val Q = "q"
        const val MARGIN_BP = "marginBp"
        const val LINES = "lines"
    }
}
