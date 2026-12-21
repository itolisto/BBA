package com.bbacore.org.dim

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditSeverity
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.SortKey
import com.bbacore.kernel.UuidV7
import com.bbacore.org.api.DimensionUsage
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.ListResponse
import com.bbacore.platform.api.persistence.Constraints
import com.bbacore.platform.api.persistence.instant
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.dao.DuplicateKeyException
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.sql.ResultSet
import java.time.Clock
import java.util.UUID

/** The filters of UC-DIM-001, already checked by the controller. */
internal data class DimensionFilter(
    val active: Boolean?,
    val text: String?,
    val regionId: UUID?,
)

/**
 * UC-DIM-001..004. Each method is one transaction bound to the session's tenant. Five tables of one shape (ADR-0015) are served
 * by this one class with plain SQL: the table and column names come from [KindSpec], never from the client. The database checks
 * the code shapes, the codes' uniqueness and immutability, a branch's region, and that nothing referenced is deleted (migration
 * `dim_dimension_values`); this class checks the same first, so the answer is a code and not a database error.
 */
@Service
internal class DimensionService(
    private val jdbc: JdbcClient,
    private val audit: AuditWriter,
    private val usages: List<DimensionUsage>,
    private val clock: Clock,
) {
    private class Row(
        val response: DimensionValueResponse,
        val extra: String?,
    )

    /** UC-DIM-001. */
    @Transactional(readOnly = true)
    fun list(
        spec: KindSpec,
        request: ListRequest,
        filter: DimensionFilter,
    ): ListResponse<DimensionValueResponse> {
        val where = StringBuilder("tenant_id = :tenant")
        val parameters = linkedMapOf<String, Any?>("tenant" to TenantContext.require())
        filter.active?.let {
            where.append(" AND active = :active")
            parameters["active"] = it
        }
        filter.regionId?.let {
            where.append(" AND region_id = :region")
            parameters["region"] = it
        }
        filter.text?.let {
            // The text anywhere in the code, the name or the kind's own text (a cost centre's owner, a business line's earlier
            // code), ignoring case and the accents of Spanish, as the prototype's search (`standardList35` L10256).
            val own =
                spec.extra
                    ?.takeIf { extra ->
                        extra != Extra.DEPARTMENT
                    }?.let { extra -> " OR ${folded(extra.column)} LIKE :contains ESCAPE '\\'" }
                    ?: ""
            where.append(" AND (code LIKE :contains ESCAPE '\\' OR ${folded("name")} LIKE :contains ESCAPE '\\'$own)")
            parameters["contains"] = "%${escapeLike(fold(it))}%"
        }
        parameters["limit"] = request.size + 1
        parameters["offset"] = request.offset
        var statement = jdbc.sql("${select(spec)} WHERE $where ORDER BY ${orderBy(request.sort)} LIMIT :limit OFFSET :offset")
        parameters.forEach { (name, value) -> statement = statement.param(name, value) }
        val fetched = statement.query { row, _ -> row.toRow(spec).response }.list()
        // The usage of the page's values only: the row past the page tells there is a next one and is not answered.
        return ListResponse.ofFetched(withUsage(spec, fetched.take(request.size)) + fetched.drop(request.size), request.size)
    }

    /** UC-DIM-002. The step and flow numbers are the use case's. */
    @Transactional
    fun create(
        spec: KindSpec,
        command: CreateDimensionCommand,
        session: CurrentSession,
    ): DimensionValueResponse {
        // Step 5: a branch's region, and its code inside the region's (E5, E6).
        val regionCode =
            if (spec == KindSpec.BRANCHES) {
                // Locked shared: a delete of the region waits for this creation and then finds its branch (UC-DIM-004 E2).
                val region =
                    find(KindSpec.REGIONS, checkNotNull(command.regionId), lock = "FOR SHARE")
                        ?: throw ApiException(
                            GenericErrorCode.VALIDATION_FAILED,
                            fieldErrors = listOf(FieldError(REGION_ID, FieldErrorCode.REFERENCE_NOT_FOUND)),
                        )
                if (!command.code.startsWith(region.response.code)) {
                    throw ApiException(DimErrorCode.DIM_BRANCH_CODE_NOT_UNDER_REGION, mapOf("region" to region.response.code))
                }
                region.response.code
            } else {
                null
            }

        // Step 5: a branch's establishment, held shared so its deactivation waits for this creation (BR-ORG-003; E9, E10).
        command.establishmentId?.let { checkEstablishment(it) }

        // Step 6: the value and its audit event in one transaction. A code in use, or two creations of one code at once: the
        // unique index decides (E3).
        val id = UuidV7.generate(clock.instant())
        val now = clock.instant().toSqlTimestamp()
        val columns = mutableListOf("id", "tenant_id", "code", "name", "created_at", "created_by", "updated_at", "updated_by")
        val values = mutableListOf(":id", ":tenant", ":code", ":name", ":now", ":user", ":now", ":user")
        if (spec == KindSpec.BRANCHES) {
            columns += listOf("region_id", "region_code", "establishment_id")
            values += listOf(":region", ":regionCode", ":establishment")
        }
        spec.extra?.let {
            columns += it.column
            values += ":extra"
        }
        try {
            jdbc
                .sql("INSERT INTO ${spec.table} (${columns.joinToString()}) VALUES (${values.joinToString()})")
                .param("id", id)
                .param("tenant", TenantContext.require())
                .param("code", command.code)
                .param("name", command.name)
                .param("now", now)
                .param("user", session.userId)
                .param("region", command.regionId)
                .param("regionCode", regionCode)
                .param("extra", command.extra)
                .param("establishment", command.establishmentId)
                .update()
        } catch (_: DuplicateKeyException) {
            throw ApiException(DimErrorCode.DIM_CODE_TAKEN, mapOf("code" to command.code))
        }
        val created = checkNotNull(find(spec, id))
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "dimension.create",
                entityType = spec.table,
                entityId = id,
                after = describe(spec, created),
            ),
        )
        return withUsage(spec, listOf(created.response)).single()
    }

    /** UC-DIM-003. */
    @Transactional
    fun update(
        spec: KindSpec,
        id: UUID,
        expectedVersion: Long,
        patch: DimensionPatch,
        session: CurrentSession,
    ): DimensionValueResponse {
        val current = find(spec, id) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND) // E5
        // E2: the version the client read is checked even when nothing would change (A1).
        if (current.response.version != expectedVersion) throw versionConflict(current.response.version)
        val name = patch.name ?: current.response.name
        val active = patch.active ?: current.response.active
        val extra = if (patch.extra != null) patch.extra.value else current.extra
        val establishment = if (patch.establishment != null) patch.establishment.value else current.response.establishmentId
        val branch = spec == KindSpec.BRANCHES
        val before =
            mapOf<String, Any?>("name" to current.response.name, "active" to current.response.active) +
                (spec.extra?.let { mapOf(it.field to current.extra) } ?: emptyMap()) +
                (if (branch) mapOf(ESTABLISHMENT_ID to current.response.establishmentId) else emptyMap())
        val after =
            mapOf<String, Any?>("name" to name, "active" to active) + (spec.extra?.let { mapOf(it.field to extra) } ?: emptyMap()) +
                (if (branch) mapOf(ESTABLISHMENT_ID to establishment) else emptyMap())
        val changed = after.keys.filter { after[it] != before[it] }
        if (changed.isEmpty()) return withUsage(spec, listOf(current.response)).single() // A1

        // Step 3: an establishment newly named must be the company's (E10); one the branch will be active on, newly named or kept
        // through its reactivation, must be active and is held shared until the commit, so its deactivation waits (BR-ORG-003, E9).
        if (branch && establishment != null) {
            val named = establishment != current.response.establishmentId
            if (named || (active && !current.response.active)) checkEstablishment(establishment, requireActive = active)
        }

        // Step 4: the update and its audit event in one transaction.
        val extraSet = (spec.extra?.let { ", ${it.column} = :extra" } ?: "") + (if (branch) ", establishment_id = :establishment" else "")
        val updated =
            jdbc
                .sql(
                    "UPDATE ${spec.table} SET name = :name, active = :active$extraSet, updated_at = :now, updated_by = :user, " +
                        "version = version + 1 WHERE tenant_id = :tenant AND id = :id AND version = :version",
                ).param("name", name)
                .param("active", active)
                .param("extra", extra)
                .param("establishment", establishment)
                .param("now", clock.instant().toSqlTimestamp())
                .param("user", session.userId)
                .param("tenant", TenantContext.require())
                .param("id", id)
                .param("version", expectedVersion)
                .update()
        if (updated == 0) throw versionConflict(find(spec, id)?.response?.version ?: expectedVersion) // saved meanwhile
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "dimension.update",
                entityType = spec.table,
                entityId = id,
                before = mapOf("code" to current.response.code) + before.filterKeys { it in changed },
                after = mapOf("code" to current.response.code) + after.filterKeys { it in changed },
            ),
        )
        return withUsage(spec, listOf(checkNotNull(find(spec, id)).response)).single()
    }

    /**
     * UC-DIM-004. The value is locked first: a posting that names it holds a key-share lock until it commits, so the delete waits
     * for it and then sees its lines (E1). The foreign keys decide in the end; a refusal by one of them is E1 as well.
     */
    @Transactional
    fun delete(
        spec: KindSpec,
        id: UUID,
        expectedVersion: Long,
        session: CurrentSession,
    ) {
        val current = find(spec, id, lock = "FOR UPDATE") ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        if (current.response.version != expectedVersion) throw versionConflict(current.response.version) // E4

        // Step 4.
        if (spec == KindSpec.REGIONS) {
            val branches = branchCounts(listOf(id))[id] ?: 0
            if (branches > 0) throw ApiException(DimErrorCode.DIM_REGION_HAS_BRANCHES, mapOf("branches" to branches)) // E2
        } else {
            if (lineCounts(spec, listOf(id)).getOrDefault(id, 0) > 0) throw ApiException(DimErrorCode.DIM_VALUE_IN_USE) // E1
            usages.firstNotNullOfOrNull { it.defaultOf(spec.kind, id) }?.let {
                throw ApiException(DimErrorCode.DIM_VALUE_IS_ACCOUNT_DEFAULT, mapOf("account" to it)) // E3
            }
        }

        // Step 5.
        try {
            jdbc
                .sql("DELETE FROM ${spec.table} WHERE tenant_id = :tenant AND id = :id")
                .param("tenant", TenantContext.require())
                .param("id", id)
                .update()
        } catch (refused: DataIntegrityViolationException) {
            // Out of reach while the value is locked first (every reference takes a key-share lock on it), and answered by the
            // constraint that refused, in case a writer ever references a value without one.
            val constraint = Constraints.violated(refused) ?: ""
            throw when {
                constraint == "branch_region_fk" -> ApiException(DimErrorCode.DIM_REGION_HAS_BRANCHES, mapOf("branches" to null))
                constraint.startsWith(
                    "account_default_",
                ) -> ApiException(DimErrorCode.DIM_VALUE_IS_ACCOUNT_DEFAULT, mapOf("account" to null))
                else -> ApiException(DimErrorCode.DIM_VALUE_IN_USE)
            }
        }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "dimension.delete",
                entityType = spec.table,
                entityId = id,
                severity = AuditSeverity.WARNING,
                before = describe(spec, current),
            ),
        )
    }

    /**
     * BR-ORG-003: the establishment a branch names, read `FOR SHARE` (an establishment's deactivation takes it `FOR NO KEY UPDATE`,
     * so one waits for the other); unknown or another company's is E10, and inactive is E9 when [requireActive] (the branch will
     * be active on it).
     */
    private fun checkEstablishment(
        id: UUID,
        requireActive: Boolean = true,
    ) {
        val found =
            jdbc
                .sql("SELECT code, active FROM fel_establishment WHERE tenant_id = :tenant AND id = :id FOR SHARE")
                .param("tenant", TenantContext.require())
                .param("id", id)
                .query { row, _ -> row.getInt("code") to row.getBoolean("active") }
                .optional()
                .orElse(null)
                ?: throw ApiException(
                    GenericErrorCode.VALIDATION_FAILED,
                    fieldErrors = listOf(FieldError(ESTABLISHMENT_ID, FieldErrorCode.REFERENCE_NOT_FOUND)),
                )
        if (requireActive &&
            !found.second
        ) {
            throw ApiException(DimErrorCode.DIM_BRANCH_ESTABLISHMENT_INACTIVE, mapOf("establishment" to found.first))
        }
    }

    // ---- reads ---------------------------------------------------------------------------------------------------

    private fun find(
        spec: KindSpec,
        id: UUID,
        /** `FOR SHARE` or `FOR UPDATE`, a constant of this class; null reads without a lock. */
        lock: String? = null,
    ): Row? =
        jdbc
            .sql("${select(spec)} WHERE tenant_id = :tenant AND id = :id${lock?.let { " $it" } ?: ""}")
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query { row, _ -> row.toRow(spec) }
            .optional()
            .orElse(null)

    private fun withUsage(
        spec: KindSpec,
        values: List<DimensionValueResponse>,
    ): List<DimensionValueResponse> {
        if (values.isEmpty()) return values
        val ids = values.map { it.id }
        return if (spec == KindSpec.REGIONS) {
            val counts = branchCounts(ids)
            values.map { it.copy(branchCount = counts[it.id] ?: 0) }
        } else {
            val counts = lineCounts(spec, ids)
            values.map { it.copy(lineCount = counts[it.id] ?: 0) }
        }
    }

    /** Every module that references the values counts its own lines; the sum keeps the bound. */
    private fun lineCounts(
        spec: KindSpec,
        ids: List<UUID>,
    ): Map<UUID, Int> {
        val counted = usages.map { it.lineCounts(spec.kind, ids) }
        return ids.associateWith { id -> counted.sumOf { it[id] ?: 0 }.coerceAtMost(DimensionUsage.LIMIT) }
    }

    private fun branchCounts(regions: List<UUID>): Map<UUID, Int> =
        jdbc
            .sql(
                "SELECT region_id, count(*) AS n FROM branch WHERE tenant_id = :tenant AND region_id IN (:regions) " +
                    "GROUP BY region_id ORDER BY region_id",
            ).param("tenant", TenantContext.require())
            .param("regions", regions)
            .query { row, _ -> row.getObject("region_id", UUID::class.java) to row.getInt("n") }
            .list()
            .toMap()

    /** The value as an audit event records it: its code, name and the kind's own fields. */
    private fun describe(
        spec: KindSpec,
        row: Row,
    ): Map<String, Any?> =
        mapOf("code" to row.response.code, "name" to row.response.name) +
            (
                if (spec == KindSpec.BRANCHES) {
                    mapOf("region" to row.response.regionCode, ESTABLISHMENT_ID to row.response.establishmentId)
                } else {
                    emptyMap()
                }
            ) +
            (spec.extra?.let { mapOf(it.field to row.extra) } ?: emptyMap())

    private fun select(spec: KindSpec): String {
        val branch =
            if (spec == KindSpec.BRANCHES) {
                // The establishment's code by a scalar subquery: a join would make the list's unqualified columns ambiguous.
                "region_id, region_code, establishment_id, (SELECT e.code FROM fel_establishment e " +
                    "WHERE e.tenant_id = branch.tenant_id AND e.id = branch.establishment_id) AS establishment_code"
            } else {
                "NULL::uuid AS region_id, NULL AS region_code, NULL::uuid AS establishment_id, NULL::integer AS establishment_code"
            }
        val extra = spec.extra?.let { "${it.column} AS extra" } ?: "NULL AS extra"
        return "SELECT id, code, name, active, $branch, $extra, version, created_at, created_by, updated_at, updated_by " +
            "FROM ${spec.table}"
    }

    /** The list's `ORDER BY`: each key is a column the endpoint knows, and the id breaks a tie of names. */
    private fun orderBy(sort: List<SortKey>): String =
        (
            sort.map { key ->
                val direction = if (key.descending) "DESC" else "ASC"
                when (key.field) {
                    "code" -> "code $direction"
                    "name" -> "name $direction"
                    else -> error("not in the whitelist: ${key.field}")
                }
            } + "id ASC"
        ).joinToString(", ")

    private fun ResultSet.toRow(spec: KindSpec): Row {
        val extra = getString("extra")
        return Row(
            DimensionValueResponse(
                id = getObject("id", UUID::class.java),
                code = getString("code"),
                name = getString("name"),
                active = getBoolean("active"),
                regionId = getObject("region_id", UUID::class.java),
                regionCode = getString("region_code"),
                department = if (spec.extra == Extra.DEPARTMENT) extra else null,
                establishmentId = getObject("establishment_id", UUID::class.java),
                establishmentCode = getObject("establishment_code") as Int?,
                owner = if (spec.extra == Extra.OWNER) extra else null,
                legacyCode = if (spec.extra == Extra.LEGACY_CODE) extra else null,
                branchCount = null,
                lineCount = null,
                version = getLong("version"),
                createdAt = instant("created_at"),
                createdBy = getObject("created_by", UUID::class.java),
                updatedAt = instant("updated_at"),
                updatedBy = getObject("updated_by", UUID::class.java),
            ),
            extra,
        )
    }

    private fun versionConflict(current: Long) = ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to current))

    companion object {
        private const val REGION_ID = "regionId"
        private const val ESTABLISHMENT_ID = "establishmentId"

        /** [column] in lower case without the accents of Spanish, in SQL; [fold] does the same to the search text. */
        fun folded(column: String) = "translate(lower($column), 'áéíóúü', 'aeiouu')"

        fun fold(text: String): String =
            text
                .lowercase()
                .map {
                    when (it) {
                        'á' -> 'a'
                        'é' -> 'e'
                        'í' -> 'i'
                        'ó' -> 'o'
                        'ú', 'ü' -> 'u'
                        else -> it
                    }
                }.joinToString("")

        fun escapeLike(text: String): String = text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
    }
}
