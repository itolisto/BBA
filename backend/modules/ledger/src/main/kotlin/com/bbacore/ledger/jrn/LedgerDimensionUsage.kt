package com.bbacore.ledger.jrn

import com.bbacore.org.api.DimensionKind
import com.bbacore.org.api.DimensionUsage
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import java.util.UUID

/**
 * What of the ledger uses a dimension value (UC-DIM-001 "N mov.", UC-DIM-004): the journal lines that carry it, counted to
 * [DimensionUsage.LIMIT] over the partial index of its column (migration `jrn_line_dimensions`; never stored on the value's
 * row, which would serialise every posting on it: ADR-0015), and the accounts that name it as a default.
 */
@Component
internal class LedgerDimensionUsage(
    private val jdbc: JdbcClient,
) : DimensionUsage {
    override fun lineCounts(
        kind: DimensionKind,
        ids: Collection<UUID>,
    ): Map<UUID, Int> {
        val column = LINE_COLUMN[kind] ?: return emptyMap()
        val distinct = ids.distinct()
        if (distinct.isEmpty()) return emptyMap()
        // One branch per value, each read through the partial index of its column, at most 1 001 entries of it. A sequential
        // scan is switched off for this statement and switched back after: with it, the planner may scan for a value correlated on
        // `unnest(:ids)` at the average estimate (the whole table for an unused value), and for a value on most lines that sits in
        // the late part of the heap it reads all the lines before them (db-reviewer, 2026-11-20).
        jdbc.sql("SET LOCAL enable_seqscan = off").update()
        val sql =
            distinct.indices.joinToString(" UNION ALL ") { i ->
                "SELECT CAST(:id$i AS uuid) AS id, (SELECT count(*) FROM (SELECT 1 FROM journal_entry_line l WHERE l.tenant_id = :tenant " +
                    "AND l.$column = :id$i LIMIT ${DimensionUsage.LIMIT}) s) AS n"
            } + " ORDER BY id"
        var statement = jdbc.sql(sql).param("tenant", TenantContext.require())
        distinct.forEachIndexed { i, id -> statement = statement.param("id$i", id) }
        val counts =
            statement
                .query { row, _ -> row.getObject("id", UUID::class.java) to row.getInt("n") }
                .list()
                .toMap()
        jdbc.sql("SET LOCAL enable_seqscan TO DEFAULT").update()
        return counts
    }

    override fun defaultOf(
        kind: DimensionKind,
        id: UUID,
    ): String? {
        val column = DEFAULT_COLUMN[kind] ?: return null
        return jdbc
            .sql("SELECT code FROM account WHERE tenant_id = :tenant AND $column = :id ORDER BY code LIMIT 1")
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query(String::class.java)
            .optional()
            .orElse(null)
    }

    private companion object {
        val LINE_COLUMN =
            mapOf(
                DimensionKind.BRANCH to "branch_id",
                DimensionKind.COST_CENTER to "cost_center_id",
                DimensionKind.BUSINESS_LINE to "business_line_id",
                DimensionKind.PROJECT to "project_id",
            )
        val DEFAULT_COLUMN =
            mapOf(
                DimensionKind.COST_CENTER to "default_cost_center_id",
                DimensionKind.BUSINESS_LINE to "default_business_line_id",
                DimensionKind.PROJECT to "default_project_id",
            )
    }
}
