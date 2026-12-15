package com.bbacore.reporting.rep

import com.bbacore.testsupport.TestDimensions
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID

/**
 * TC-REP-013-07: the database's guards of `budget_version` and `budget_line` (migrations `rep_budget_version` and `rep_budget_cells`),
 * broken as the owner role, for the transitions that need no approval round. The round's transitions are in [BudgetRoundApiTest] and
 * TC-REP-015-06. TC-REP-030-04: the append-only `budget_warning_threshold`.
 */
class BudgetGuardApiTest : BudgetApiBase() {
    private fun refused(
        message: String?,
        expected: String,
    ) {
        assertNotNull(message, "refused: $expected")
        assertTrue(message!!.contains(expected), "expected \"$expected\" in: $message")
    }

    @Test
    fun `TC-REP-013-07 the database's guards as the owner role (no round needed)`() {
        val c = Company()
        val u = c.person("budget.read", "budget.prepare")
        val w = c.person("budget.approve")
        val discarded = c.draft(u, SALES to 12_000)
        u.client.discard(discarded, c.version(discarded)).ok()
        val draft = c.draft(u, SALES to 12_000)
        val sales = c.account(SALES)
        val months = "1000, 1000, 1000, 1000, 1000, 1000, 1000, 1000, 1000, 1000, 1000, 1000"

        fun insertLine(
            version: UUID,
            code: String,
            m: String = months,
            extraColumns: String = "",
            extraValues: String = "",
        ) = "INSERT INTO budget_line (tenant_id, version_id, account_id, m01, m02, m03, m04, m05, m06, m07, m08, m09, m10, m11, " +
            "m12$extraColumns) VALUES ('${c.tenant}', '$version', '${c.account(code)}', $m$extraValues)"

        fun change(
            id: UUID,
            set: String,
        ) = "UPDATE budget_version SET $set, version = version + 1 WHERE id = '$id'"

        // budget_line: only while its version is BORRADOR.
        refused(c.attempt(insertLine(discarded, COST)), "only while it is BORRADOR")
        refused(c.attempt("UPDATE budget_line SET m01 = m01 WHERE version_id = '$discarded'"), "only while it is BORRADOR")
        refused(c.attempt("DELETE FROM budget_line WHERE version_id = '$discarded'"), "only while it is BORRADOR")
        // Its account a posting account of any family; its amounts: any sign within ±30 000 000 000, the annual a generated sum.
        refused(c.attempt(insertLine(draft, GROUP)), "not a posting account")
        refused(
            c.attempt(insertLine(draft, COST, m = "30000000001, " + List(11) { "0" }.joinToString())),
            "budget_line_m01_ck",
        )
        refused(
            c.attempt(insertLine(draft, COST, m = List(11) { "0" }.joinToString() + ", -30000000001")),
            "budget_line_m12_ck",
        )
        refused(c.attempt(insertLine(draft, COST, extraColumns = ", annual", extraValues = ", 12000")), "generated column")
        refused(c.attempt("UPDATE budget_line SET annual = 24000 WHERE version_id = '$draft'"), "generated column")
        refused(c.attempt("UPDATE budget_line SET account_id = '${c.account(COST)}' WHERE version_id = '$draft'"), "keeps its version")
        val centre = TestDimensions.costCenter(c.tenant, "77")
        refused(
            c.attempt("UPDATE budget_line SET cost_center_id = '$centre' WHERE version_id = '$draft' AND account_id = '$sales'"),
            "keeps its version, account and dimensions",
        )
        refused(
            c.attempt(insertLine(draft, COST, extraColumns = ", cost_center_id", extraValues = ", '${UUID.randomUUID()}'")),
            "budget_line_cost_center_fk",
        )
        refused(
            c.attempt(insertLine(draft, COST, extraColumns = ", business_line_id", extraValues = ", '${UUID.randomUUID()}'")),
            "budget_line_business_line_fk",
        )
        // One line per cell; an empty dimension equals another empty one (`NULLS NOT DISTINCT`), whoever writes it.
        refused(c.attempt(insertLine(draft, SALES)), "budget_line_cell_uq")
        // Families 1 to 6, negative months, a cell with its dimensions, "Sin asignar" beside it: a draft's lines are written, changed
        // and deleted (UC-REP-013's writes).
        assertNull(
            c.attempt(
                insertLine(draft, CASH, m = "-100, " + List(11) { "110" }.joinToString()),
                "INSERT INTO budget_line (tenant_id, version_id, account_id, cost_center_id, m01, m02, m03, m04, m05, m06, m07, m08, " +
                    "m09, m10, m11, m12) VALUES ('${c.tenant}', '$draft', '$sales', '$centre', $months)",
                "UPDATE budget_line SET m12 = 13000 WHERE version_id = '$draft' AND account_id = '$sales' AND cost_center_id IS NULL",
                "DELETE FROM budget_line WHERE version_id = '$draft' AND account_id = '$sales' AND cost_center_id IS NULL",
            ),
        )

        // budget_version: inserted BORRADOR, version 1, with the next number of its year, copying only its year's version in force.
        fun insertVersion(
            columns: String = "",
            values: String = "",
            number: String = "(SELECT max(number) + 1 FROM budget_version WHERE fiscal_year = 2027)",
            year: Int = 2027,
        ) = "INSERT INTO budget_version (id, tenant_id, fiscal_year, number, created_by$columns) VALUES ('${UUID.randomUUID()}', " +
            "'${c.tenant}', $year, coalesce($number, 1), '${u.id}'$values)"
        refused(c.attempt(insertVersion(", status, current_round_id", ", 'APROBADA', NULL")), "inserted BORRADOR")
        refused(c.attempt(insertVersion(", version", ", 2")), "inserted BORRADOR")
        refused(c.attempt(insertVersion(number = "7")), "must be number 1")
        refused(c.attempt(insertVersion(", based_on_id, reason", ", '$draft', 'Una copia'")), "copies its year's version in force")
        refused(c.attempt(insertVersion(year = YEAR, number = "3")), "budget_version_open_uq")
        refused(c.attempt(insertVersion(", reason", ", ' corta '")), "budget_version_reason_text_ck")
        assertNull(c.attempt(insertVersion()), "a first version of a free year")

        // The year, number, copy, reason and creator never change; the version steps by one.
        refused(c.attempt(change(draft, "fiscal_year = 2027")), "touches a column it may not")
        refused(c.attempt(change(draft, "number = 9")), "touches a column it may not")
        refused(c.attempt(change(draft, "based_on_id = '$discarded'")), "touches a column it may not")
        refused(c.attempt(change(draft, "reason = 'Otra razón'")), "touches a column it may not")
        refused(c.attempt(change(draft, "created_by = '${w.id}'")), "touches a column it may not")
        refused(c.attempt("UPDATE budget_version SET updated_at = now() WHERE id = '$draft'"), "version goes up by one")
        // A draft goes nowhere else without a round.
        refused(c.attempt(change(draft, "status = 'APROBADA'")), "cannot go APROBADA")
        refused(c.attempt(change(draft, "status = 'EN_APROBACION'")), "submitted only in a new open BUDGET round")
        refused(
            c.attempt(change(draft, "status = 'EN_APROBACION', current_round_id = '${UUID.randomUUID()}'")),
            "submitted only in a new open BUDGET round",
        )
        refused(c.attempt(change(draft, "status = 'REEMPLAZADA', superseded_at = now()")), "cannot go REEMPLAZADA")
        // DESCARTADA only from BORRADOR, by its creator or a holder of budget.approve; then final.
        val discard = { by: UUID -> change(draft, "status = 'DESCARTADA', discarded_by = '$by', discarded_at = now()") }
        refused(c.attempt(discard(UUID.randomUUID())), "discarded only by its creator or a holder of budget.approve")
        refused(c.attempt(discard(c.person("budget.prepare").id)), "discarded only by its creator or a holder of budget.approve")
        c.owner("UPDATE app_user SET active = false WHERE id = '${w.id}'")
        refused(c.attempt(discard(w.id)), "discarded only by its creator or a holder of budget.approve")
        c.owner("UPDATE app_user SET active = true WHERE id = '${w.id}'")
        assertNull(c.attempt(discard(w.id)), "a holder of budget.approve")
        assertNull(c.attempt(discard(u.id)), "its creator")
        refused(c.attempt(change(draft, "status = 'DESCARTADA', discarded_by = '${u.id}'")), "budget_version_discarded_ck")
        refused(c.attempt(change(discarded, "status = 'BORRADOR', discarded_by = NULL, discarded_at = NULL")), "never changes")
        refused(c.attempt(change(discarded, "updated_by = '${u.id}'")), "never changes")
        // Never deleted, never truncated.
        refused(c.attempt("DELETE FROM budget_version WHERE id = '$discarded'"), "")
        refused(c.attempt("TRUNCATE budget_version CASCADE"), "")
        refused(c.attempt("TRUNCATE budget_line"), "")
    }

    @Test
    fun `TC-REP-030-04 the year's threshold history is append-only, as the owner role`() {
        val c = Company()
        val u = c.person("budget.read", "budget.configure")

        fun insert(
            percent: Int,
            year: Int = YEAR,
        ) = "INSERT INTO budget_warning_threshold (tenant_id, fiscal_year, percent, set_by, set_at) " +
            "VALUES ('${c.tenant}', $year, $percent, '${u.id}', now())"
        assertNull(c.attempt(insert(85)), "a valid row")
        c.owner(insert(85))
        refused(c.attempt(insert(0)), "budget_warning_threshold_percent_ck")
        refused(c.attempt(insert(101)), "budget_warning_threshold_percent_ck")
        refused(c.attempt(insert(80, year = 1999)), "budget_warning_threshold_year_ck")
        refused(c.attempt("UPDATE budget_warning_threshold SET percent = 90"), "never an update")
        refused(c.attempt("DELETE FROM budget_warning_threshold"), "")
        refused(c.attempt("TRUNCATE budget_warning_threshold"), "")
    }
}
