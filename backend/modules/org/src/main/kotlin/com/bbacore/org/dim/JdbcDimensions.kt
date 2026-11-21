package com.bbacore.org.dim

import com.bbacore.org.api.DimensionKind
import com.bbacore.org.api.DimensionRef
import com.bbacore.org.api.Dimensions
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Component
import java.util.UUID

/** [Dimensions] for the other modules: one query per kind, in the caller's transaction and tenant. */
@Component
internal class JdbcDimensions(
    private val jdbc: JdbcClient,
) : Dimensions {
    override fun find(
        kind: DimensionKind,
        ids: Collection<UUID>,
        forShare: Boolean,
    ): Map<UUID, DimensionRef> {
        if (ids.isEmpty()) return emptyMap()
        return jdbc
            .sql(
                "SELECT id, code, name, active FROM ${KindSpec.of(
                    kind,
                ).table} WHERE tenant_id = :tenant AND id = ANY(:ids) ORDER BY id${if (forShare) " FOR SHARE" else ""}",
            ).param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *ids.distinct().toTypedArray()))
            .query { row, _ ->
                DimensionRef(
                    id = row.getObject("id", UUID::class.java),
                    code = row.getString("code"),
                    name = row.getString("name"),
                    active = row.getBoolean("active"),
                )
            }.list()
            .associateBy { it.id }
    }

    override fun all(kind: DimensionKind): List<DimensionRef> =
        jdbc
            .sql("SELECT id, code, name, active FROM ${KindSpec.of(kind).table} WHERE tenant_id = :tenant ORDER BY code, id")
            .param("tenant", TenantContext.require())
            .query { row, _ ->
                DimensionRef(
                    id = row.getObject("id", UUID::class.java),
                    code = row.getString("code"),
                    name = row.getString("name"),
                    active = row.getBoolean("active"),
                )
            }.list()

    override fun findAll(
        ids: Map<DimensionKind, Collection<UUID>>,
        forShare: Boolean,
    ): Map<DimensionKind, Map<UUID, DimensionRef>> {
        val asked = ids.filterValues { it.isNotEmpty() }
        if (asked.isEmpty()) return ids.mapValues { emptyMap() }
        // One CTE per kind, each locked in id order when asked (a locking clause is allowed in a WITH query, not beside UNION).
        val lock = if (forShare) " FOR SHARE" else ""
        val kinds = asked.keys.sortedBy { it.ordinal }
        val ctes =
            kinds.joinToString(", ") { kind ->
                "k${kind.ordinal} AS (SELECT '${kind.name}' AS kind, id, code, name, active FROM ${KindSpec.of(kind).table} " +
                    "WHERE tenant_id = :tenant AND id = ANY(:k${kind.ordinal}) ORDER BY id$lock)"
            }
        val union = kinds.joinToString(" UNION ALL ") { "SELECT kind, id, code, name, active FROM k${it.ordinal}" }
        var statement = jdbc.sql("WITH $ctes $union ORDER BY kind, id").param("tenant", TenantContext.require())
        kinds.forEach {
            statement =
                statement.param(
                    "k${it.ordinal}",
                    SqlArrayValue("uuid", *asked.getValue(it).distinct().toTypedArray()),
                )
        }
        val rows =
            statement
                .query { row, _ ->
                    DimensionKind.valueOf(row.getString("kind")) to
                        DimensionRef(
                            id = row.getObject("id", UUID::class.java),
                            code = row.getString("code"),
                            name = row.getString("name"),
                            active = row.getBoolean("active"),
                        )
                }.list()
                .groupBy({ it.first }, { it.second })
        return ids.keys.associateWith { kind -> rows[kind].orEmpty().associateBy { it.id } }
    }
}
