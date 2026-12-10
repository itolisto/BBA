package com.bbacore.integrations.dte

import com.bbacore.audit.api.ActorDirectory
import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.integrations.dte.DteItemKeys.GOOD
import com.bbacore.kernel.UuidV7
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
import com.bbacore.purchasing.api.PurchasableProduct
import com.bbacore.purchasing.api.PurchasableProducts
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.sql.ResultSet
import java.time.Clock
import java.time.Instant
import java.util.UUID

/** A save's values once validated (UC-INT-012 E2): the NIT normalised, the keys computed. */
internal data class DteItemMapValues(
    val issuerNit: String,
    val descriptionKey: String,
    val unitKey: String,
    val productId: UUID,
    val factor: Long,
)

/** UC-INT-013's filters. */
internal data class DteItemMapFilter(
    val nit: String?,
    val productId: UUID?,
    val q: String?,
)

/** One stored equivalence. */
internal data class StoredItemMap(
    val id: UUID,
    val version: Long,
    val issuerNit: String,
    val descriptionKey: String,
    val unitKey: String,
    val kind: String,
    val productId: UUID,
    val factor: Long,
    val createdAt: Instant,
    val createdBy: UUID,
    val updatedAt: Instant,
    val updatedBy: UUID,
)

/**
 * UC-INT-012..014: a supplier's item equivalences (BR-INT-010), `dte_item_map`, and the lookup UC-INT-011 resolves a row's lines
 * with. The items are inventory's, read through `purchasing.api.PurchasableProducts` (`integrations` may not depend on `inventory`).
 * Lock order: the key's row `FOR NO KEY UPDATE` (or the insert's unique key), then the product `FOR SHARE`.
 */
@Service
internal class DteItemMapService(
    private val jdbc: JdbcClient,
    private val products: PurchasableProducts,
    private val actors: ActorDirectory,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    /** UC-INT-012: create the key's equivalence or replace its item and factor; A1 when nothing changes. */
    @Transactional
    fun save(
        values: DteItemMapValues,
        expectedVersion: Long,
        session: CurrentSession,
    ): DteItemMapResponse {
        requireProductRead(session)
        val tenant = TenantContext.require()
        // Step 4 (E3): the key's row, locked; its version, 0 when it has none.
        val current = byKey(values.issuerNit, values.descriptionKey, values.unitKey, lock = true)
        val version = current?.version ?: 0
        if (version != expectedVersion) throw versionConflict(version)
        // E2: a product of the company; E4: an active good for purchase, held shared until the commit.
        val product =
            products.find(listOf(values.productId), forShare = true)[values.productId]
                ?: throw ApiException(
                    GenericErrorCode.VALIDATION_FAILED,
                    fieldErrors = listOf(FieldError(PRODUCT_ID, FieldErrorCode.REFERENCE_NOT_FOUND)),
                )
        product.unavailable?.let {
            throw ApiException(IntErrorCode.INT_MAP_PRODUCT_NOT_ALLOWED, mapOf("productId" to product.id, "reason" to it))
        }
        if (current != null && current.productId == values.productId && current.factor == values.factor) {
            return response(current, product) // A1
        }
        val now = clock.instant().toSqlTimestamp()
        if (current == null) {
            // Two first saves of one key at once: the second waits on the unique key, inserts nothing and answers the real version.
            val inserted =
                jdbc
                    .sql(
                        "INSERT INTO dte_item_map (id, tenant_id, issuer_nit, description_key, unit_key, kind, product_id, factor, " +
                            "created_at, created_by, updated_at, updated_by) VALUES (:id, :tenant, :nit, :description, :unit, :kind, " +
                            ":product, :factor, :now, :user, :now, :user) " +
                            "ON CONFLICT (tenant_id, issuer_nit, description_key, unit_key, kind) DO NOTHING",
                    ).param("id", UuidV7.generate(clock.instant()))
                    .param("tenant", tenant)
                    .param("nit", values.issuerNit)
                    .param("description", values.descriptionKey)
                    .param("unit", values.unitKey)
                    .param("kind", GOOD)
                    .param("product", values.productId)
                    .param("factor", values.factor)
                    .param("now", now)
                    .param("user", session.userId)
                    .update()
            if (inserted == 0) {
                throw versionConflict(byKey(values.issuerNit, values.descriptionKey, values.unitKey, lock = false)?.version ?: 0)
            }
        } else {
            val updated =
                jdbc
                    .sql(
                        "UPDATE dte_item_map SET product_id = :product, factor = :factor, updated_at = :now, updated_by = :user, " +
                            "version = version + 1 WHERE tenant_id = :tenant AND id = :id AND version = :version",
                    ).param("product", values.productId)
                    .param("factor", values.factor)
                    .param("now", now)
                    .param("user", session.userId)
                    .param("tenant", tenant)
                    .param("id", current.id)
                    .param("version", current.version)
                    .update()
            check(updated == 1) { "the row was locked, so the conditional update must find it" }
        }
        val saved = checkNotNull(byKey(values.issuerNit, values.descriptionKey, values.unitKey, lock = false))
        val previous = current?.let { products.find(listOf(it.productId))[it.productId] }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "dte_item_map.save",
                entityType = ENTITY,
                entityId = saved.id,
                before = current?.let { mapOf("product" to previous?.code, "factor" to it.factor) },
                after =
                    linkedMapOf(
                        "nit" to saved.issuerNit,
                        "description" to saved.descriptionKey,
                        "unit" to saved.unitKey,
                        "product" to product.code,
                        "factor" to saved.factor,
                    ),
            ),
        )
        return response(saved, product)
    }

    /** UC-INT-013: one page plus one row, newest change first by default (then the id); the page's items read in one statement. */
    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        filter: DteItemMapFilter,
        session: CurrentSession,
    ): ListResponse<DteItemMapResponse> {
        requireProductRead(session)
        val conditions = mutableListOf("tenant_id = :tenant")
        val params = mutableMapOf<String, Any?>("tenant" to TenantContext.require())
        filter.nit?.let {
            conditions += "issuer_nit = :nit"
            params["nit"] = it
        }
        filter.productId?.let {
            conditions += "product_id = :product"
            params["product"] = it
        }
        filter.q?.let {
            // The search is a key itself (letters, digits and single spaces), so no LIKE wildcard reaches the pattern.
            conditions += "description_key LIKE :q"
            params["q"] = "%$it%"
        }
        val key = request.sort.first()
        val direction = if (key.descending) " DESC" else " ASC"
        val order =
            when (key.field) {
                UPDATED_AT -> "updated_at$direction, id$direction"
                ISSUER_NIT -> "issuer_nit$direction, id$direction"
                else -> error("not a sortable field: ${key.field}")
            }
        val rows =
            jdbc
                .sql(
                    "SELECT $COLUMNS FROM dte_item_map WHERE ${conditions.joinToString(
                        " AND ",
                    )} ORDER BY $order LIMIT :limit OFFSET :offset",
                ).params(params + mapOf("limit" to request.size + 1, "offset" to request.offset))
                .query { rs, _ -> stored(rs) }
                .list()
        val page = rows.take(request.size)
        val items = products.find(page.map { it.productId }.toSet())
        val names = actors.namesOf(page.flatMap { listOf(it.createdBy, it.updatedBy) }.toSet())
        return ListResponse(
            page.map { response(it, checkNotNull(items[it.productId]), names) },
            PageInfo(size = request.size, hasNext = rows.size > request.size),
        )
    }

    /** UC-INT-014: the row of that id and version deleted (E2, E3), with its audit event. */
    @Transactional
    fun remove(
        id: UUID,
        expectedVersion: Long,
        session: CurrentSession,
    ) {
        val tenant = TenantContext.require()
        val current =
            jdbc
                .sql("SELECT $COLUMNS FROM dte_item_map WHERE tenant_id = :tenant AND id = :id FOR UPDATE")
                .param("tenant", tenant)
                .param("id", id)
                .query { rs, _ -> stored(rs) }
                .optional()
                .orElse(null) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        if (current.version != expectedVersion) throw versionConflict(current.version)
        jdbc
            .sql("DELETE FROM dte_item_map WHERE tenant_id = :tenant AND id = :id AND version = :version")
            .param("tenant", tenant)
            .param("id", id)
            .param("version", current.version)
            .update()
            .also { check(it == 1) { "the row was locked, so the delete must find it" } }
        val product = products.find(listOf(current.productId))[current.productId]
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "dte_item_map.remove",
                entityType = ENTITY,
                entityId = current.id,
                before =
                    linkedMapOf(
                        "nit" to current.issuerNit,
                        "description" to current.descriptionKey,
                        "unit" to current.unitKey,
                        "product" to product?.code,
                        "factor" to current.factor,
                    ),
                after = null,
            ),
        )
    }

    /** UC-INT-011: the equivalences of [keys] (description key, unit key) under [issuerNit], in one statement; no lock. */
    fun equivalences(
        issuerNit: String,
        keys: Collection<Pair<String, String>>,
    ): Map<Pair<String, String>, StoredItemMap> {
        if (keys.isEmpty()) return emptyMap()
        val distinct = keys.toSet().toList()
        return jdbc
            .sql(
                "SELECT $COLUMNS FROM dte_item_map m WHERE m.tenant_id = :tenant AND m.issuer_nit = :nit AND m.kind = :kind " +
                    "AND (m.description_key, m.unit_key) IN (SELECT * FROM unnest(:descriptions, :units))",
            ).param("tenant", TenantContext.require())
            .param("nit", issuerNit)
            .param("kind", GOOD)
            .param("descriptions", SqlArrayValue("text", *distinct.map { it.first }.toTypedArray()))
            .param("units", SqlArrayValue("text", *distinct.map { it.second }.toTypedArray()))
            .query { rs, _ -> stored(rs) }
            .list()
            .associateBy { it.descriptionKey to it.unitKey }
    }

    private fun byKey(
        nit: String,
        description: String,
        unit: String,
        lock: Boolean,
    ): StoredItemMap? =
        jdbc
            .sql(
                "SELECT $COLUMNS FROM dte_item_map WHERE tenant_id = :tenant AND issuer_nit = :nit AND description_key = :description " +
                    "AND unit_key = :unit AND kind = :kind" + if (lock) " FOR NO KEY UPDATE" else "",
            ).param("tenant", TenantContext.require())
            .param("nit", nit)
            .param("description", description)
            .param("unit", unit)
            .param("kind", GOOD)
            .query { rs, _ -> stored(rs) }
            .optional()
            .orElse(null)

    private fun response(
        row: StoredItemMap,
        product: PurchasableProduct,
        names: Map<UUID, String?> = actors.namesOf(setOf(row.createdBy, row.updatedBy)),
    ): DteItemMapResponse =
        DteItemMapResponse(
            id = row.id,
            version = row.version,
            issuerNit = row.issuerNit,
            descriptionKey = row.descriptionKey,
            unitKey = row.unitKey,
            kind = row.kind,
            product = productView(product),
            factor = row.factor,
            createdAt = row.createdAt,
            createdBy = DtePerson(row.createdBy, names[row.createdBy]),
            updatedAt = row.updatedAt,
            updatedBy = DtePerson(row.updatedBy, names[row.updatedBy]),
        )

    private fun requireProductRead(session: CurrentSession) {
        if (IntPermissions.PRODUCT_READ !in session.permissions) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to IntPermissions.PRODUCT_READ))
        }
    }

    private fun versionConflict(current: Long) = ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to current))

    companion object {
        const val ENTITY = "dte_item_map"
        const val PRODUCT_ID = "productId"
        const val UPDATED_AT = "updatedAt"
        const val ISSUER_NIT = "issuerNit"
        const val COLUMNS =
            "id, version, issuer_nit, description_key, unit_key, kind, product_id, factor, created_at, created_by, updated_at, updated_by"

        fun productView(product: PurchasableProduct) =
            DteItemMapProduct(
                id = product.id,
                code = product.code,
                name = product.name,
                unit = product.unit,
                active = product.active,
                good = product.good,
                purchasable = product.purchasable,
                unavailable = product.unavailable,
            )

        fun stored(rs: ResultSet) =
            StoredItemMap(
                id = rs.getObject("id", UUID::class.java),
                version = rs.getLong("version"),
                issuerNit = rs.getString("issuer_nit"),
                descriptionKey = rs.getString("description_key"),
                unitKey = rs.getString("unit_key"),
                kind = rs.getString("kind"),
                productId = rs.getObject("product_id", UUID::class.java),
                factor = rs.getLong("factor"),
                createdAt = rs.getTimestamp("created_at").toInstant(),
                createdBy = rs.getObject("created_by", UUID::class.java),
                updatedAt = rs.getTimestamp("updated_at").toInstant(),
                updatedBy = rs.getObject("updated_by", UUID::class.java),
            )
    }
}
