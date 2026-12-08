package com.bbacore.reporting.rep

import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID

/**
 * TC-REP-013-07: the database's guards of `budget_version` and `budget_line` (migration `rep_budget_version`), broken as the owner
 * role, for the transitions that need no approval round. The round's transitions are in [BudgetRoundApiTest] and TC-REP-015-06.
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
            annual: Long = 12_000,
            m: String = months,
        ) = "INSERT INTO budget_line (tenant_id, version_id, account_id, annual, m01, m02, m03, m04, m05, m06, m07, m08, m09, m10, m11, " +
            "m12) VALUES ('${c.tenant}', '$version', '${c.account(code)}', $annual, $m)"

        fun change(
            id: UUID,
            set: String,
        ) = "UPDATE budget_version SET $set, version = version + 1 WHERE id = '$id'"

        // budget_line: only while its version is BORRADOR.
        refused(c.attempt(insertLine(discarded, COST)), "only while it is BORRADOR")
        refused(c.attempt("UPDATE budget_line SET annual = annual WHERE version_id = '$discarded'"), "only while it is BORRADOR")
        refused(c.attempt("DELETE FROM budget_line WHERE version_id = '$discarded'"), "only while it is BORRADOR")
        // Its account a posting account of families 4, 5 and 6; its amounts.
        refused(c.attempt(insertLine(draft, GROUP)), "not a posting account of families 4, 5 or 6")
        refused(c.attempt(insertLine(draft, CASH)), "not a posting account of families 4, 5 or 6")
        refused(c.attempt(insertLine(draft, COST, annual = 12_001)), "budget_line_months_ck")
        refused(c.attempt(insertLine(draft, COST, annual = 0, m = List(12) { "0" }.joinToString())), "budget_line_annual_ck")
        refused(c.attempt(insertLine(draft, COST, annual = 1_110, m = "-100, " + List(11) { "110" }.joinToString())), "budget_line_m01_ck")
        refused(c.attempt("UPDATE budget_line SET account_id = '${c.account(COST)}' WHERE version_id = '$draft'"), "keeps its version")
        // A draft's lines are written, changed and deleted (UC-REP-013's writes).
        assertNull(
            c.attempt(
                insertLine(draft, COST),
                "UPDATE budget_line SET annual = 24000, m12 = 13000 WHERE version_id = '$draft' AND account_id = '$sales'",
                "DELETE FROM budget_line WHERE version_id = '$draft' AND account_id = '$sales'",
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
}
