package com.bbacore.inventory.inv

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.UuidV7
import com.bbacore.org.api.DimensionKind
import com.bbacore.org.api.DimensionRef
import com.bbacore.org.api.Dimensions
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.list.Cursor
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.ListResponse
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.persistence.instantOrNull
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.dao.DuplicateKeyException
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.sql.ResultSet
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** UC-INV-001 and UC-INV-006 filters. */
internal class ProductFilter(
    val text: String?,
    val kinds: Set<ProductKind> = emptySet(),
    val active: Boolean? = null,
    val low: Boolean = false,
    val branchId: UUID? = null,
)

/** The fields of a create (every one, defaults filled in) or of a change (only those sent). */
internal class ProductValues(
    val code: String? = null,
    val name: String? = null,
    val barcode: Patch<String>? = null,
    val category: Patch<String>? = null,
    val kind: ProductKind? = null,
    val unit: String? = null,
    val minimum: Long? = null,
    val priceTiers: List<PriceTier>? = null,
    val active: Boolean? = null,
)

/** A value a change sent, which may clear the field (null). */
internal class Patch<out T>(
    val value: T?,
)

/**
 * UC-INV-001..006: products, their tiers and their stock. Plain SQL: the balances and the kardex are written by the
 * database's movement trigger (V20261121120100__inv_stock.sql), so this class only reads them; products are a guarded record
 * with a conditional update.
 */
@Service
internal class ProductService(
    private val jdbc: JdbcClient,
    private val dimensions: Dimensions,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    private class Row(
        val id: UUID,
        val code: String,
        val name: String,
        val barcode: String?,
        val category: String?,
        val kind: ProductKind,
        val unit: String,
        val minimum: Long,
        val active: Boolean,
        val basePrice: Long,
        val quantity: Long,
        val value: Long,
        val lowBranches: Int,
        val version: Long,
        val createdAt: Instant,
        val createdBy: UUID?,
        val updatedAt: Instant,
        val updatedBy: UUID?,
    )

    /** UC-INV-001. */
    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        filter: ProductFilter,
        session: CurrentSession,
    ): ListResponse<ProductResponse> {
        val (where, params) = where(filter)
        val order =
            request.sort.joinToString(", ") { key ->
                val column =
                    when (key.field) {
                        "code" -> "p.code"
                        "name" -> "p.name"
                        else -> error("not a sortable field: ${key.field}") // ListSpec's whitelist comes first
                    }
                column + if (key.descending) " DESC" else " ASC"
            } + ", p.id"
        val rows =
            jdbc
                .sql("SELECT $COLUMNS FROM product p $STOCK_JOIN WHERE $where ORDER BY $order LIMIT :limit OFFSET :offset")
                .params(params + mapOf("limit" to request.size + 1, "offset" to request.offset))
                .query { rs, _ -> row(rs) }
                .list()
        val total =
            jdbc
                .sql("SELECT count(*) FROM product p WHERE $where")
                .params(params)
                .query(Long::class.java)
                .single()
        val costs = InvPermissions.STOCK_COST_READ in session.permissions
        return ListResponse(
            rows.take(request.size).map { response(it, costs, null, null) },
            PageInfo(size = request.size, hasNext = rows.size > request.size, total = total),
        )
    }

    /** UC-INV-002. */
    @Transactional(readOnly = true)
    fun get(
        id: UUID,
        session: CurrentSession,
    ): ProductResponse {
        val row = find(id, lock = false) ?: throw notFound()
        return full(row, session)
    }

    /** UC-INV-003: newest first, by date and then sequence (one order, BR-INV-009). */
    @Transactional(readOnly = true)
    fun movements(
        productId: UUID,
        branchId: UUID,
        cursor: String?,
        size: Int,
        session: CurrentSession,
    ): ListResponse<MovementResponse> {
        find(productId, lock = false) ?: throw notFound()
        val scope = "movements:$productId:$branchId"
        val after =
            cursor?.let {
                val parts = Cursor.decode(it, scope, 2)
                val date = runCatching { LocalDate.parse(parts[0]) }.getOrNull() ?: throw Cursor.invalid()
                val sequence = parts[1].toLongOrNull() ?: throw Cursor.invalid()
                date to sequence
            }
        val rows =
            jdbc
                .sql(
                    "SELECT sequence, movement_date, kind, document_type, document_id, document_number, quantity_in, quantity_out, " +
                        "value_in, value_out, balance_quantity, balance_value FROM stock_movement " +
                        "WHERE tenant_id = :tenant AND product_id = :product AND branch_id = :branch" +
                        (if (after != null) " AND (movement_date, sequence) < (:date, :sequence)" else "") +
                        " ORDER BY movement_date DESC, sequence DESC LIMIT :limit",
                ).param("tenant", TenantContext.require())
                .param("product", productId)
                .param("branch", branchId)
                .param("date", after?.first)
                .param("sequence", after?.second)
                .param("limit", size + 1)
                .query { rs, _ -> movement(rs) }
                .list()
        val costs = InvPermissions.STOCK_COST_READ in session.permissions
        val page = rows.take(size)
        val next =
            if (rows.size > size) {
                page.last().let { Cursor.encode(scope, it.date.toString(), it.sequence.toString()) }
            } else {
                null
            }
        val items =
            page.map {
                if (costs) {
                    it
                } else {
                    it.copy(unitCost = null, valueIn = null, valueOut = null, balanceValue = null)
                }
            }
        return ListResponse(items, PageInfo(size = size, hasNext = next != null, nextCursor = next))
    }

    /** UC-INV-004. [values] holds every field. */
    @Transactional
    fun create(
        values: ProductValues,
        session: CurrentSession,
    ): ProductResponse {
        val code = checkNotNull(values.code)
        val kind = checkNotNull(values.kind)
        val minimum = checkNotNull(values.minimum)
        val barcode = values.barcode?.value
        val errors =
            listOfNotNull(
                FieldError(CODE, FieldErrorCode.NOT_UNIQUE).takeIf { taken("code", code, except = null) },
                FieldError(BARCODE, FieldErrorCode.NOT_UNIQUE).takeIf { barcode != null && taken("barcode", barcode, except = null) },
                serviceMinimum(kind, minimum),
            )
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)

        val now = clock.instant()
        val id = UuidV7.generate(now)
        try {
            jdbc
                .sql(
                    "INSERT INTO product (id, tenant_id, code, name, barcode, category, kind, unit, minimum, created_at, created_by, " +
                        "updated_at, updated_by) VALUES (:id, :tenant, :code, :name, :barcode, :category, :kind, :unit, :minimum, " +
                        ":now, :user, :now, :user)",
                ).param("id", id)
                .param("tenant", TenantContext.require())
                .param("code", code)
                .param("name", values.name)
                .param("barcode", barcode)
                .param("category", values.category?.value)
                .param("kind", kind.name)
                .param("unit", values.unit)
                .param("minimum", minimum)
                .param("now", now.toSqlTimestamp())
                .param("user", session.userId)
                .update()
        } catch (duplicate: DuplicateKeyException) {
            throw duplicateOf(duplicate) // two requests at once: the unique index decides
        }
        insertTiers(id, checkNotNull(values.priceTiers))
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "product.create",
                entityType = ENTITY,
                entityId = id,
                after = mapOf("code" to code, "name" to values.name, "kind" to kind.name),
            ),
        )
        return full(checkNotNull(find(id, lock = false)), session)
    }

    /** UC-INV-005. [values] holds the fields the body sent. */
    @Transactional
    fun update(
        id: UUID,
        expectedVersion: Long,
        values: ProductValues,
        session: CurrentSession,
    ): ProductResponse {
        val row = find(id, lock = true) ?: throw notFound()
        if (row.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to row.version))
        val tiers = tiersOf(id)
        val before = mutableMapOf<String, Any?>()
        val after = mutableMapOf<String, Any?>()
        val sets = mutableListOf<String>()
        val params = mutableMapOf<String, Any?>()

        fun change(
            field: String,
            column: String,
            old: Any?,
            new: Any?,
        ) {
            if (old == new) return
            before[field] = old
            after[field] = new
            sets += "$column = :$column"
            params[column] = new
        }
        values.name?.let { change(NAME, "name", row.name, it) }
        values.barcode?.let { change(BARCODE, "barcode", row.barcode, it.value) }
        values.category?.let { change(CATEGORY, "category", row.category, it.value) }
        values.unit?.let { change(UNIT, "unit", row.unit, it) }
        values.minimum?.let { change(MINIMUM, "minimum", row.minimum, it) }
        values.active?.let { change(ACTIVE, "active", row.active, it) }
        val newTiers = values.priceTiers?.sortedBy { it.fromQuantity }?.takeIf { it != tiers }
        if (newTiers != null) {
            before[PRICE_TIERS] = tiers.map { mapOf("fromQuantity" to it.fromQuantity, "unitPrice" to it.unitPrice) }
            after[PRICE_TIERS] = newTiers.map { mapOf("fromQuantity" to it.fromQuantity, "unitPrice" to it.unitPrice) }
        }
        if (sets.isEmpty() && newTiers == null) return full(row, session) // A1

        val barcode = (params["barcode"] as String?)
        val errors =
            listOfNotNull(
                FieldError(BARCODE, FieldErrorCode.NOT_UNIQUE).takeIf {
                    "barcode" in params &&
                        barcode != null &&
                        taken("barcode", barcode, id)
                },
                values.minimum?.let { serviceMinimum(row.kind, it) },
            )
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)

        try {
            val updated =
                jdbc
                    .sql(
                        "UPDATE product SET ${(sets + listOf("updated_at = :updatedAt", "updated_by = :updatedBy", "version = version + 1"))
                            .joinToString()} WHERE tenant_id = :tenant AND id = :id AND version = :version",
                    ).params(
                        params +
                            mapOf(
                                "updatedAt" to clock.instant().toSqlTimestamp(),
                                "updatedBy" to session.userId,
                                "tenant" to TenantContext.require(),
                                "id" to id,
                                "version" to row.version,
                            ),
                    ).update()
            check(updated == 1) { "the product was locked, so the conditional update must find it" }
        } catch (duplicate: DuplicateKeyException) {
            throw duplicateOf(duplicate)
        }
        if (newTiers != null) {
            jdbc
                .sql("DELETE FROM product_price_tier WHERE tenant_id = :tenant AND product_id = :id")
                .param("tenant", TenantContext.require())
                .param("id", id)
                .update()
            insertTiers(id, newTiers)
        }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "product.update",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("code" to row.code) + before,
                after = mapOf("code" to row.code) + after,
            ),
        )
        return full(checkNotNull(find(id, lock = false)), session)
    }

    /** UC-INV-006. Products only (a service holds no stock), in code order. */
    @Transactional(readOnly = true)
    fun stock(
        request: ListRequest,
        filter: ProductFilter,
        session: CurrentSession,
    ): StockResponse {
        val stockFilter = ProductFilter(filter.text, setOf(ProductKind.PRODUCTO), null, filter.low, filter.branchId)
        val (where, params) = where(stockFilter)
        val products =
            jdbc
                .sql(
                    "SELECT p.id, p.code, p.name, p.unit, p.minimum, p.active FROM product p WHERE $where " +
                        "ORDER BY p.code, p.id LIMIT :limit OFFSET :offset",
                ).params(params + mapOf("limit" to request.size + 1, "offset" to request.offset))
                .query { rs, _ ->
                    StockProduct(
                        rs.getObject("id", UUID::class.java),
                        rs.getString("code"),
                        rs.getString("name"),
                        rs.getString("unit"),
                        rs.getLong("minimum"),
                        rs.getBoolean("active"),
                    )
                }.list()
        val total =
            jdbc
                .sql("SELECT count(*) FROM product p WHERE $where")
                .params(params)
                .query(Long::class.java)
                .single()
        val page = products.take(request.size)
        val balances = balancesOf(page.map { it.id }, filter.branchId)
        val costs = InvPermissions.STOCK_COST_READ in session.permissions
        val totalValue =
            if (costs) {
                jdbc
                    .sql(
                        "SELECT coalesce(sum(b.value), 0)::bigint FROM stock_balance b JOIN product p " +
                            "ON p.tenant_id = b.tenant_id AND p.id = b.product_id WHERE $where" +
                            if (filter.branchId != null) " AND b.branch_id = :branch" else "",
                    ).params(params)
                    .query(Long::class.java)
                    .single()
            } else {
                null
            }
        val holding =
            jdbc
                .sql("SELECT DISTINCT branch_id FROM stock_balance WHERE tenant_id = :tenant AND quantity > 0")
                .param("tenant", TenantContext.require())
                .query { rs, _ -> rs.getObject("branch_id", UUID::class.java) }
                .set()
        val branches =
            dimensions
                .all(DimensionKind.BRANCH)
                .filter { (it.active || it.id in holding) && (filter.branchId == null || it.id == filter.branchId) }
                .map { it.ref() }
        val rows =
            page.map { product ->
                val mine = balances[product.id].orEmpty()
                val byBranch = mine.associateBy { it.branchId }
                StockRow(
                    product = product,
                    // One cell per column; a branch with no stock record shows 0 and is never low (BR-INV-004).
                    cells =
                        branches.map { branch ->
                            val balance = byBranch[branch.id]
                            StockCell(branch.id, balance?.quantity ?: 0, balance != null && low(product.minimum, balance.quantity))
                        },
                    quantity = mine.sumOf { it.quantity },
                    value = if (costs) mine.sumOf { it.value } else null,
                )
            }
        return StockResponse(
            branches,
            rows,
            PageInfo(size = request.size, hasNext = products.size > request.size, total = total),
            totalValue,
        )
    }

    /** The product with its tiers and its stock per branch (UC-INV-002, and every write's answer). */
    private fun full(
        row: Row,
        session: CurrentSession,
    ): ProductResponse {
        val costs = InvPermissions.STOCK_COST_READ in session.permissions
        val balances = balancesOf(listOf(row.id), null)[row.id].orEmpty()
        val branches = dimensions.find(DimensionKind.BRANCH, balances.map { it.branchId })
        val order = dimensions.all(DimensionKind.BRANCH).mapIndexed { index, it -> it.id to index }.toMap()
        val stock =
            balances.sortedBy { order[it.branchId] ?: Int.MAX_VALUE }.map {
                BranchStock(
                    branch = checkNotNull(branches[it.branchId]).ref(),
                    quantity = it.quantity,
                    low = low(row.minimum, it.quantity),
                    averageCost = if (costs) averageCost(it.value, it.quantity) else null,
                    value = if (costs) it.value else null,
                )
            }
        return response(row, costs, tiersOf(row.id), stock)
    }

    private fun response(
        row: Row,
        costs: Boolean,
        tiers: List<PriceTier>?,
        stock: List<BranchStock>?,
    ): ProductResponse {
        val service = row.kind == ProductKind.SERVICIO
        return ProductResponse(
            id = row.id,
            code = row.code,
            name = row.name,
            barcode = row.barcode,
            category = row.category,
            kind = row.kind,
            unit = row.unit,
            minimum = row.minimum,
            active = row.active,
            basePrice = row.basePrice,
            quantity = if (service) null else row.quantity,
            lowBranches = row.lowBranches,
            averageCost = if (costs && !service) averageCost(row.value, row.quantity) else null,
            value = if (costs && !service) row.value else null,
            priceTiers = tiers,
            stock = if (service) emptyList<BranchStock>().takeIf { stock != null } else stock,
            version = row.version,
            createdAt = row.createdAt,
            createdBy = row.createdBy,
            updatedAt = row.updatedAt,
            updatedBy = row.updatedBy,
        )
    }

    private class Balance(
        val branchId: UUID,
        val quantity: Long,
        val value: Long,
    )

    private fun balancesOf(
        productIds: List<UUID>,
        branchId: UUID?,
    ): Map<UUID, List<Balance>> {
        if (productIds.isEmpty()) return emptyMap()
        return jdbc
            .sql(
                "SELECT product_id, branch_id, quantity, value FROM stock_balance WHERE tenant_id = :tenant AND product_id = ANY(:ids)" +
                    (if (branchId != null) " AND branch_id = :branch" else "") + " ORDER BY product_id, branch_id",
            ).param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *productIds.toTypedArray()))
            .param("branch", branchId)
            .query { rs, _ ->
                rs.getObject("product_id", UUID::class.java) to
                    Balance(rs.getObject("branch_id", UUID::class.java), rs.getLong("quantity"), rs.getLong("value"))
            }.list()
            .groupBy({ it.first }, { it.second })
    }

    private fun tiersOf(id: UUID): List<PriceTier> =
        jdbc
            .sql(
                "SELECT from_quantity, unit_price FROM product_price_tier WHERE tenant_id = :tenant AND product_id = :id " +
                    "ORDER BY from_quantity",
            ).param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> PriceTier(rs.getLong("from_quantity"), rs.getLong("unit_price")) }
            .list()

    private fun insertTiers(
        id: UUID,
        tiers: List<PriceTier>,
    ) {
        tiers.sortedBy { it.fromQuantity }.forEach {
            jdbc
                .sql(
                    "INSERT INTO product_price_tier (tenant_id, product_id, from_quantity, unit_price) " +
                        "VALUES (:tenant, :id, :from, :price)",
                ).param("tenant", TenantContext.require())
                .param("id", id)
                .param("from", it.fromQuantity)
                .param("price", it.unitPrice)
                .update()
        }
    }

    /** The WHERE of UC-INV-001 and UC-INV-006 over `product p`, and its parameters. */
    private fun where(filter: ProductFilter): Pair<String, Map<String, Any?>> {
        val conditions = mutableListOf("p.tenant_id = :tenant")
        val params = mutableMapOf<String, Any?>("tenant" to TenantContext.require())
        if (filter.kinds.isNotEmpty()) {
            conditions += "p.kind IN (:kinds)"
            params["kinds"] = filter.kinds.map { it.name }
        }
        filter.active?.let {
            conditions += "p.active = :active"
            params["active"] = it
        }
        filter.text?.let {
            conditions +=
                "(" +
                listOf(
                    "p.code",
                    "p.name",
                    "p.barcode",
                    "p.category",
                ).joinToString(" OR ") { c -> "${folded(c)} LIKE :q ESCAPE '\\'" } +
                ")"
            params["q"] = like(fold(it))
        }
        if (filter.branchId != null) params["branch"] = filter.branchId
        if (filter.low) {
            conditions +=
                "p.minimum > 0 AND EXISTS (SELECT 1 FROM stock_balance lb WHERE lb.tenant_id = p.tenant_id AND lb.product_id = p.id " +
                "AND lb.quantity <= p.minimum" + (if (filter.branchId != null) " AND lb.branch_id = :branch" else "") + ")"
        }
        return conditions.joinToString(" AND ") to params
    }

    private fun taken(
        column: String,
        value: String,
        except: UUID?,
    ): Boolean =
        jdbc
            .sql("SELECT count(*) FROM product WHERE tenant_id = :tenant AND $column = :value AND id IS DISTINCT FROM :except")
            .param("tenant", TenantContext.require())
            .param("value", value)
            .param("except", except)
            .query(Long::class.java)
            .single() > 0

    private fun duplicateOf(duplicate: DuplicateKeyException): ApiException {
        val field = if (duplicate.message.orEmpty().contains("product_barcode_uq")) BARCODE else CODE
        return ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = listOf(FieldError(field, FieldErrorCode.NOT_UNIQUE)))
    }

    /** BR-INV-003: a service holds no stock, so its minimum is zero. */
    private fun serviceMinimum(
        kind: ProductKind,
        minimum: Long,
    ): FieldError? =
        FieldError(MINIMUM, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to listOf(0))).takeIf {
            kind == ProductKind.SERVICIO && minimum != 0L
        }

    private fun find(
        id: UUID,
        lock: Boolean,
    ): Row? =
        jdbc
            .sql(
                "SELECT $COLUMNS FROM product p $STOCK_JOIN WHERE p.tenant_id = :tenant AND p.id = :id" +
                    if (lock) " FOR UPDATE OF p" else "",
            ).param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> row(rs) }
            .optional()
            .orElse(null)

    private fun row(rs: ResultSet): Row =
        Row(
            id = rs.getObject("id", UUID::class.java),
            code = rs.getString("code"),
            name = rs.getString("name"),
            barcode = rs.getString("barcode"),
            category = rs.getString("category"),
            kind = ProductKind.valueOf(rs.getString("kind")),
            unit = rs.getString("unit"),
            minimum = rs.getLong("minimum"),
            active = rs.getBoolean("active"),
            basePrice = rs.getLong("base_price"),
            quantity = rs.getLong("stock_quantity"),
            value = rs.getLong("stock_value"),
            lowBranches = rs.getInt("low_branches"),
            version = rs.getLong("version"),
            createdAt = checkNotNull(rs.instantOrNull("created_at")),
            createdBy = rs.getObject("created_by", UUID::class.java),
            updatedAt = checkNotNull(rs.instantOrNull("updated_at")),
            updatedBy = rs.getObject("updated_by", UUID::class.java),
        )

    private fun movement(rs: ResultSet): MovementResponse {
        val quantityIn = rs.getLong("quantity_in")
        val quantityOut = rs.getLong("quantity_out")
        val valueIn = rs.getLong("value_in")
        val valueOut = rs.getLong("value_out")
        return MovementResponse(
            sequence = rs.getLong("sequence"),
            date = rs.getObject("movement_date", LocalDate::class.java),
            kind = MovementKind.valueOf(rs.getString("kind")),
            documentType = rs.getString("document_type"),
            documentId = rs.getObject("document_id", UUID::class.java),
            documentNumber = rs.getString("document_number"),
            quantityIn = quantityIn,
            quantityOut = quantityOut,
            balanceQuantity = rs.getLong("balance_quantity"),
            unitCost = averageCost(valueIn + valueOut, quantityIn + quantityOut),
            valueIn = valueIn,
            valueOut = valueOut,
            balanceValue = rs.getLong("balance_value"),
        )
    }

    private fun notFound() = ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    companion object {
        const val ENTITY = "product"
        const val CODE = "code"
        const val NAME = "name"
        const val BARCODE = "barcode"
        const val CATEGORY = "category"
        const val UNIT = "unit"
        const val MINIMUM = "minimum"
        const val PRICE_TIERS = "priceTiers"
        const val ACTIVE = "active"

        private const val COLUMNS =
            "p.id, p.code, p.name, p.barcode, p.category, p.kind, p.unit, p.minimum, p.active, p.version, p.created_at, " +
                "p.created_by, p.updated_at, p.updated_by, " +
                "(SELECT t.unit_price FROM product_price_tier t WHERE t.tenant_id = p.tenant_id AND t.product_id = p.id " +
                "AND t.from_quantity = 0) AS base_price, s.stock_quantity, s.stock_value, s.low_branches"

        /** A product's stock over every branch, and how many branches it is low at (BR-INV-004). */
        private const val STOCK_JOIN =
            "LEFT JOIN LATERAL (SELECT coalesce(sum(b.quantity), 0)::bigint AS stock_quantity, " +
                "coalesce(sum(b.value), 0)::bigint AS stock_value, " +
                "(count(*) FILTER (WHERE p.minimum > 0 AND b.quantity <= p.minimum))::int AS low_branches " +
                "FROM stock_balance b WHERE b.tenant_id = p.tenant_id AND b.product_id = p.id) s ON true"

        /** BR-INV-004: low where it has a stock record and a minimum, at or below it. */
        fun low(
            minimum: Long,
            quantity: Long,
        ): Boolean = minimum > 0 && quantity <= minimum

        /** Cents per unit from cents and thousandths, half up; null with no quantity. */
        fun averageCost(
            value: Long,
            quantity: Long,
        ): Long? = if (quantity <= 0) null else (value * 2000 + quantity) / (quantity * 2)

        /** Lower case without the accents of Spanish, as [folded] does to a column. */
        fun fold(text: String): String = text.lowercase().map { ACCENTS[it] ?: it }.joinToString("")

        private val ACCENTS = mapOf('á' to 'a', 'é' to 'e', 'í' to 'i', 'ó' to 'o', 'ú' to 'u', 'ü' to 'u')

        /** `%text%` with the wildcards of the text escaped. */
        fun like(text: String) = "%" + text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"

        fun folded(column: String) = "translate(lower(coalesce($column, '')), 'áéíóúü', 'aeiouu')"
    }
}

internal fun DimensionRef.ref() = BranchRef(id, code, name, active)
