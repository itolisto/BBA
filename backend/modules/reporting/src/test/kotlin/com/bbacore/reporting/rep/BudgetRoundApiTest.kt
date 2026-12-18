package com.bbacore.reporting.rep

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/**
 * UC-REP-010..013 and UC-REP-023 with versions in approval, approved and replaced (slice 18c). Their rounds are written as the owner
 * (`BudgetApiBase.Company.submit`, `approve`): a BUDGET round, its creator's SUBMIT step, another user's APPROVE step, then the
 * version's transitions, through every guard (the engine's BUDGET subject, migration `apr_budget_subject`). The submission, the
 * approval and the rejection through the API are `BudgetDecisionApiTest`'s.
 */
class BudgetRoundApiTest : BudgetApiBase() {
    private val twelve = { amount: Long -> List(12) { amount } }

    @Test
    fun `TC-REP-010-01 and TC-REP-010-02 the year's versions and one account's amount`() {
        val c = Company()
        val u = c.person("budget.read", "budget.prepare")
        val v1 = c.draft(u, SALES to 120_000)
        c.inForce(v1)
        val v2 = c.create(u, reason = "Ajuste de ventas")
        c.save(u, v2, SALES to 240_000, COST to 60_000)
        c.inForce(v2)
        val v3 = c.create(u, reason = "Tercera versión")
        c.submit(v3)
        c.draft(u, year = YEAR + 1)

        val list = u.client.get(PATH, "year" to "$YEAR").ok()
        assertEquals(listOf(3, 2, 1), list.read<List<Int>>("$.items[*].number"), "the next year's draft absent")
        assertEquals(listOf("EN_APROBACION", "APROBADA", "REEMPLAZADA"), list.read<List<String>>("$.items[*].status"))
        assertEquals(v2.toString(), list.read<String>("$.inForce.id"))
        assertEquals(2, list.read<Int>("$.inForce.number"))
        assertNotNull(list.read<String?>("$.inForce.approvedAt"))
        assertEquals(v1.toString(), list.read<String>("$.original.id"))
        assertEquals(2, list.read<Int>("$.items[0].basedOn.number"))
        assertEquals("Tercera versión", list.read<String>("$.items[0].reason"))
        assertEquals(1, list.read<Int>("$.items[1].basedOn.number"))
        assertNull(list.read<Any?>("$.items[2].basedOn"))
        assertEquals(listOf(2, 2, 1), list.read<List<Int>>("$.items[*].lineCount"))

        // TC-REP-010-02: A in versions 1 and 2, B only in 2, C in none.
        val a = u.client.get(PATH, "year" to "$YEAR", "accountId" to c.account(SALES).toString()).ok()
        assertEquals(2, a.read<Int>("$.account.inForce.versionNumber"))
        assertEquals(240_000L, a.read<Number>("$.account.inForce.annual").toLong())
        assertEquals(twelve(20_000), a.read<List<Number>>("$.account.inForce.months").map { it.toLong() })
        assertEquals(1, a.read<Int>("$.account.original.versionNumber"))
        assertEquals(120_000L, a.read<Number>("$.account.original.annual").toLong())
        val b = u.client.get(PATH, "year" to "$YEAR", "accountId" to c.account(COST).toString()).ok()
        assertEquals(60_000L, b.read<Number>("$.account.inForce.annual").toLong())
        // A cell version 2 added has its own first amounts as its original (BR-REP-017, per cell since V270).
        assertEquals(60_000L, b.read<Number>("$.account.original.annual").toLong())
        listOf(c.account(EXPENSE), UUID.randomUUID()).forEach { account ->
            val none = u.client.get(PATH, "year" to "$YEAR", "accountId" to account.toString()).ok()
            assertEquals(0L, none.read<Number>("$.account.inForce.annual").toLong())
            assertEquals(twelve(0), none.read<List<Number>>("$.account.inForce.months").map { it.toLong() })
            assertEquals(0L, none.read<Number>("$.account.original.annual").toLong())
        }
        val nextYear = u.client.get(PATH, "year" to "${YEAR + 1}", "accountId" to c.account(SALES).toString()).ok()
        assertNull(nextYear.read<Any?>("$.account.inForce"), "a year with no version approved")
        assertNull(nextYear.read<Any?>("$.account.original"))
        // With only one version ever approved, the original is the version in force: null.
        val single = Company()
        val s = single.person("budget.read", "budget.prepare")
        single.inForce(single.draft(s, SALES to 1_200))
        val one = s.client.get(PATH, "accountId" to single.account(SALES).toString()).ok()
        assertNull(one.read<Any?>("$.original"))
        assertNull(one.read<Any?>("$.account.original"))
    }

    @Test
    fun `TC-REP-011-01 a version with its original, and the original itself`() {
        val c = Company()
        val u = c.person("budget.read", "budget.prepare")
        val v1 = c.draft(u, SALES to 120_000, SALARIES to 24_000)
        c.inForce(v1)
        val v2 = c.create(u, reason = "Nueva línea de costo")
        c.save(u, v2, SALES to 144_000, SALARIES to 24_000, COST to 12_000)
        c.inForce(v2)
        c.closeMonth(1)
        c.closeMonth(2)

        val page = u.client.get("$PATH/$v2").ok()
        assertEquals(listOf(SALES, COST, SALARIES), page.read<List<String>>("$.lines[*].account.code"), "by section, then code")
        assertEquals(v1.toString(), page.read<String>("$.original.id"))
        assertEquals(1, page.read<Int>("$.basedOn.number"))
        assertNotNull(page.read<String?>("$.approvedAt"))
        assertEquals(listOf(1, 2), page.read<List<Int>>("$.closedMonths"))
        assertEquals(120_000L, page.read<Number>("$.lines[0].original.annual").toLong())
        assertEquals(12_000L, page.read<Number>("$.lines[1].original.annual").toLong(), "the new account's own first amounts")
        assertEquals(twelve(1_000), page.read<List<Number>>("$.lines[1].original.months").map { it.toLong() })
        assertEquals(24_000L, page.read<Number>("$.lines[2].original.annual").toLong())
        // Each line's account carries its own direction (BR-FIN-004): the sales on the credit side, the cost and salaries on the debit.
        assertEquals(listOf(true, false, false), page.read<List<Boolean>>("$.lines[*].account.creditSide"))

        // The original itself: no original anywhere.
        val original = u.client.get("$PATH/$v1").ok()
        assertEquals("REEMPLAZADA", original.read<String>("$.status"))
        assertNull(original.read<Any?>("$.original"))
        assertNull(original.read<Any?>("$.lines[0].original"))
        assertNotNull(original.read<String?>("$.approvedAt"))

        // TC-REP-011-03: the CSV of a modification carries the original's annual amount.
        val csv = u.client.getWith("$PATH/$v2", mapOf("Accept" to "text/csv")).andExpect(status().isOk)
        val lines =
            csv
                .andReturn()
                .response.contentAsString
                .removePrefix("")
                .trim()
                .lines()
        assertTrue(lines[0].endsWith("\"Original anual\""), lines[0])
        assertTrue(lines[2].contains(COST) && lines[2].trimEnd('"').endsWith("0.00"), lines[2])
    }

    @Test
    fun `TC-REP-011-02 the original itself and a rejected round`() {
        val c = Company()
        val u = c.person("budget.read", "budget.prepare")
        val v1 = c.draft(u, SALES to 12_000)
        c.inForce(v1)
        val v2 = c.create(u, reason = "Segunda versión")
        c.submit(v2)
        c.reject(v2, "Falta el costo")
        c.submit(v2)

        val original = u.client.get("$PATH/$v1").ok()
        assertNull(original.read<Any?>("$.original"))
        assertNull(original.read<Any?>("$.lines[0].original"))
        val draft = u.client.get("$PATH/$v2").ok()
        assertEquals("EN_APROBACION", draft.read<String>("$.status"))
        assertEquals(listOf(2, 1), draft.read<List<Int>>("$.rounds[*].number"), "newest first")
        assertEquals(listOf("OPEN", "REJECTED"), draft.read<List<String>>("$.rounds[*].status"))
        assertEquals("Falta el costo", draft.read<String>("$.rounds[1].reason"))
        assertEquals(u.id.toString(), draft.read<String>("$.rounds[0].submittedBy"))
    }

    @Test
    fun `TC-REP-012-03 a modification copies the version in force`() {
        val c = Company()
        val u = c.person("budget.read", "budget.prepare")
        val v1 = c.draft(u, SALES to 120_000, COST to 60_000, SALARIES to 24_000)
        c.inForce(v1)
        c.owner("UPDATE account SET budgetable = false, status = 'INACTIVE' WHERE code = '$SALARIES'")

        u.client
            .create(YEAR)
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.fieldErrors[0].field").value("reason"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("REQUIRED"))
        val copy = u.client.create(YEAR, "Ajuste de mitad de año").andExpect(status().isCreated)
        assertEquals(2, copy.read<Int>("$.number"))
        assertEquals(v1.toString(), copy.read<String>("$.basedOn.id"))
        assertEquals(listOf(SALES, COST, SALARIES), copy.read<List<String>>("$.lines[*].account.code"), "the inactive account's line too")
        assertEquals(listOf(120_000, 60_000, 24_000), copy.read<List<Number>>("$.lines[*].annual").map { it.toInt() })
        assertTrue(auditEvents(c.tenant, "budget_version.create").last().after!!.contains("\"lineCount\": 3"))
    }

    @Test
    fun `TC-REP-012-04 TC-REP-013-05 TC-REP-023-02 a version in approval or approved`() {
        val c = Company()
        val u = c.person("budget.read", "budget.prepare", "budget.approve")
        val next = c.draft(u, SALES to 1_200, year = YEAR + 1)
        c.submit(next)
        u.client
            .create(YEAR + 1)
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("REP_BUDGET_VERSION_OPEN"))
            .andExpect(jsonPath("$.params.versionId").value(next.toString()))
        u.client
            .put(linesPath(next), "{\"lines\":[]}", etag(c.version(next)))
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("REP_BUDGET_STATUS_INVALID"))
            .andExpect(jsonPath("$.params.status").value("EN_APROBACION"))
        u.client
            .discard(next, c.version(next))
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("REP_BUDGET_STATUS_INVALID"))
        c.approve(next)
        u.client
            .discard(next, c.version(next))
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.params.status").value("APROBADA"))
    }

    @Test
    fun `TC-REP-013-06 closed months kept (BR-REP-018)`() {
        val c = Company()
        val u = c.person("budget.read", "budget.prepare")
        val v1 = c.draft(u, SALARIES to 12_000, COST to 12_000)
        c.inForce(v1)
        c.closeMonth(1)
        c.closeMonth(2)
        val v2 = c.create(u, reason = "Cambio de marzo")
        val cost = c.line(COST, 12_000)

        fun put(vararg lines: String) =
            u.client.put(linesPath(v2), lines.joinToString(prefix = "{\"lines\":[", postfix = "]}"), etag(c.version(v2)))

        put(c.line(SALARIES, 12_000, listOf(1_000L, 1_000, 2_000) + List(8) { 1_000L } + 0), cost).ok()
        put(c.line(SALARIES, 12_000, listOf(1_000L, 2_000) + List(9) { 1_000L } + 0), cost)
            .andExpect(status().isUnprocessableContent)
            .andExpect(jsonPath("$.code").value("REP_BUDGET_PAST_MONTH_CHANGED"))
            .andExpect(jsonPath("$.params.accountId").value(c.account(SALARIES).toString()))
            .andExpect(jsonPath("$.params.month").value(2))
        put(c.line(SALARIES, 12_000), cost, c.line(EXPENSE, 100, listOf(100L) + List(11) { 0L }))
            .andExpect(status().isUnprocessableContent)
            .andExpect(jsonPath("$.params.accountId").value(c.account(EXPENSE).toString()))
            .andExpect(jsonPath("$.params.month").value(1))
        put(c.line(SALARIES, 12_000))
            .andExpect(status().isUnprocessableContent)
            .andExpect(jsonPath("$.params.accountId").value(c.account(COST).toString()))
            .andExpect(jsonPath("$.params.month").value(1))
        // A first version (no copy) is free in closed months.
        val next = Company()
        val n = next.person("budget.prepare")
        next.closeMonth(1)
        next.draft(n, SALES to 1_200)
    }

    @Test
    fun `TC-REP-013-07 the database's guards with a round`() {
        val c = Company()
        val u = c.person("budget.read", "budget.prepare")
        val v1 = c.draft(u, SALES to 12_000)
        // Submitted only in a round of its own whose SUBMIT step is by its creator.
        val round = UUID.randomUUID()
        val stranger =
            c.attempt(
                "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at) " +
                    "VALUES ('$round', '${c.tenant}', 'BUDGET', '$v1', 1, now())",
                "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) " +
                    "VALUES ('${c.tenant}', '$round', 'SUBMIT', '${UUID.randomUUID()}', now())",
                "UPDATE budget_version SET status = 'EN_APROBACION', current_round_id = '$round', version = version + 1 WHERE id = '$v1'",
            )
        assertTrue(stranger!!.contains("by its creator"), stranger)
        c.submit(v1)
        assertTrue(c.attempt("DELETE FROM budget_line WHERE version_id = '$v1'")!!.contains("only while it is BORRADOR"))
        assertTrue(
            c
                .attempt("UPDATE budget_version SET status = 'APROBADA', version = version + 1 WHERE id = '$v1'")!!
                .contains("only with its round approved"),
        )
        assertTrue(
            c
                .attempt("UPDATE budget_version SET status = 'BORRADOR', version = version + 1 WHERE id = '$v1'")!!
                .contains("only with its round rejected"),
        )
        assertTrue(
            c
                .attempt(
                    "UPDATE budget_version SET status = 'DESCARTADA', discarded_by = '${u.id}', discarded_at = now(), " +
                        "version = version + 1 WHERE id = '$v1'",
                )!!
                .contains("cannot go DESCARTADA"),
        )
        // A draft with no line is not submitted (UC-REP-014 E5).
        val empty = c.draft(u, year = YEAR + 1)
        val emptyRound = UUID.randomUUID()
        val noLine =
            c.attempt(
                "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at) " +
                    "VALUES ('$emptyRound', '${c.tenant}', 'BUDGET', '$empty', 1, now())",
                "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) " +
                    "VALUES ('${c.tenant}', '$emptyRound', 'SUBMIT', '${u.id}', now())",
                "UPDATE budget_version SET status = 'EN_APROBACION', current_round_id = '$emptyRound', version = version + 1 " +
                    "WHERE id = '$empty'",
            )
        assertTrue(noLine!!.contains("with a line at least"), noLine)
        c.approve(v1)
        // While the year has a version in force, a new version copies it (db-reviewer 2026-12-08).
        val noCopy =
            c.attempt(
                "INSERT INTO budget_version (id, tenant_id, fiscal_year, number, reason, created_by) " +
                    "VALUES ('${UUID.randomUUID()}', '${c.tenant}', $YEAR, 2, 'Sin copia', '${u.id}')",
            )
        assertTrue(noCopy!!.contains("has a version in force"), noCopy)
        // A copy says why.
        assertTrue(
            c
                .attempt(
                    "INSERT INTO budget_version (id, tenant_id, fiscal_year, number, based_on_id, created_by) " +
                        "VALUES ('${UUID.randomUUID()}', '${c.tenant}', $YEAR, 2, '$v1', '${u.id}')",
                )!!
                .contains("budget_version_reason_ck"),
        )
        // Two versions in force: the new one approved before the old one is replaced.
        val v2 = c.create(u, reason = "Segunda versión")
        c.submit(v2)
        val twoInForce =
            c.attempt(
                "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) VALUES ('${c.tenant}', " +
                    "(SELECT current_round_id FROM budget_version WHERE id = '$v2'), 'APPROVE', '${UUID.randomUUID()}', now())",
                "UPDATE budget_version SET status = 'APROBADA', version = version + 1 WHERE id = '$v2'",
            )
        assertTrue(twoInForce!!.contains("budget_version_in_force_uq"), twoInForce)
        // Replaced only by a newer version in force at commit.
        val alone =
            runCatching {
                c.owner("UPDATE budget_version SET status = 'REEMPLAZADA', superseded_at = now(), version = version + 1 WHERE id = '$v1'")
            }.exceptionOrNull()
        assertTrue(alone?.message?.contains("REEMPLAZADA only by a newer version") == true, alone?.message)
        // UC-REP-015's order passes: the old one replaced, then the new one approved.
        c.approve(v2)
        assertEquals("REEMPLAZADA", c.row(v1, "status")["status"])
        assertTrue(
            c
                .attempt(
                    "UPDATE budget_version SET updated_by = '${u.id}', version = version + 1 WHERE id = '$v2'",
                )!!
                .contains("changes only its status"),
        )
    }
}
