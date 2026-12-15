package com.bbacore.reporting.rep

import com.bbacore.testsupport.TestTenants
import java.util.UUID

/**
 * Budget versions for slice 18d's tests (UC-REP-016, the board's and the monthly results' `budget`), written as the owner role past
 * the guards' valid path, as `BudgetFixture` writes its rounds: a draft with its lines, submitted in a `BUDGET` round by its creator,
 * then approved by another person, replacing the year's version in force (BR-REP-015). The budget's own endpoints are 18c's tests.
 */
internal object BudgetSeed {
    /** A cell of a version: an account, a cost centre and a business line, each of the last two null for "Sin asignar". */
    data class Cell(
        val account: UUID,
        val costCenter: UUID? = null,
        val businessLine: UUID? = null,
    )

    /** Twelve months of [monthly] each. */
    fun flat(monthly: Long): List<Long> = List(12) { monthly }

    /** An approved version of [year] in [tenant] with [lines] (account id to its twelve months); its id. */
    fun approved(
        tenant: UUID,
        year: Int,
        lines: Map<UUID, List<Long>>,
    ): UUID = approvedCells(tenant, year, lines.mapKeys { Cell(it.key) })

    /** An approved version of [year] in [tenant] with [cells] (a cell to its twelve months); its id. */
    fun approvedCells(
        tenant: UUID,
        year: Int,
        cells: Map<Cell, List<Long>>,
    ): UUID {
        val id = draftCells(tenant, year, cells)
        val creator = UUID.randomUUID()
        val round = UUID.randomUUID()
        TestTenants.asOwner(tenant) { connection ->
            connection.createStatement().use { st ->
                st.execute(
                    "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at) VALUES ('$round', " +
                        "'$tenant', 'BUDGET', '$id', 1, now() - interval '1 hour')",
                )
                st.execute(
                    "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) VALUES ('$tenant', '$round', 'SUBMIT', " +
                        "(SELECT created_by FROM budget_version WHERE id = '$id'), now() - interval '1 hour')",
                )
                st.execute(
                    "UPDATE budget_version SET status = 'EN_APROBACION', current_round_id = '$round', version = version + 1 " +
                        "WHERE id = '$id'",
                )
                st.execute(
                    "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) VALUES ('$tenant', '$round', " +
                        "'APPROVE', '$creator', now())",
                )
                st.execute(
                    "UPDATE budget_version SET status = 'REEMPLAZADA', superseded_at = now(), version = version + 1 " +
                        "WHERE status = 'APROBADA' AND fiscal_year = $year",
                )
                st.execute("UPDATE budget_version SET status = 'APROBADA', version = version + 1 WHERE id = '$id'")
            }
        }
        return id
    }

    /**
     * A draft of [year] with [lines]: a modification of the year's version in force when there is one (its `based_on_id` and a
     * reason; its lines are [lines], not a copy); its id.
     */
    fun draft(
        tenant: UUID,
        year: Int,
        lines: Map<UUID, List<Long>>,
    ): UUID = draftCells(tenant, year, lines.mapKeys { Cell(it.key) })

    /** [draft] with cells. */
    fun draftCells(
        tenant: UUID,
        year: Int,
        lines: Map<Cell, List<Long>>,
    ): UUID {
        val id = UUID.randomUUID()
        val inForce =
            TestTenants
                .query(tenant, "SELECT id FROM budget_version WHERE fiscal_year = ? AND status = 'APROBADA'", year)
                .singleOrNull()
                ?.get("id")
        TestTenants.asOwner(tenant) { connection ->
            connection.createStatement().use { st ->
                st.execute(
                    "INSERT INTO budget_version (id, tenant_id, fiscal_year, number, based_on_id, reason, created_by) VALUES ('$id', " +
                        "'$tenant', $year, (SELECT coalesce(max(number), 0) + 1 FROM budget_version WHERE fiscal_year = $year), " +
                        (inForce?.let { "'$it', 'Modificación de prueba'" } ?: "NULL, NULL") + ", '${UUID.randomUUID()}')",
                )
                lines.forEach { (cell, months) ->
                    st.addBatch(
                        "INSERT INTO budget_line (tenant_id, version_id, account_id, cost_center_id, business_line_id, " +
                            (1..12).joinToString(", ") { "m%02d".format(it) } + ") VALUES ('$tenant', '$id', '${cell.account}', " +
                            "${cell.costCenter?.let { "'$it'" }}, ${cell.businessLine?.let { "'$it'" }}, ${months.joinToString(", ")})",
                    )
                }
                st.executeBatch()
            }
        }
        return id
    }
}
