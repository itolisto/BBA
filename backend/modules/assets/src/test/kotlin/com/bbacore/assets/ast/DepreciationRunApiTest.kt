package com.bbacore.assets.ast

import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.LedgerSeed
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

internal const val DEP_POST = "depreciation.post"
internal const val DEP_VOID = "depreciation.void"

/** Slice 19a stage 4: the monthly depreciation (UC-AST-007..009, BR-AST-002, BR-AST-009, BR-AST-011), on the clock of 2026-06-15. */
class DepreciationRunApiTest : AbstractApiTest() {
    private val runs = "/api/v1/depreciation-runs"
    private val assets = "/api/v1/fixed-assets"
    private val june1: LocalDate = LocalDate.of(2026, 6, 1)

    /** An [AssetCompany] with 2026 open, a generator (`depreciation.post`) and a voider (`depreciation.void`). */
    private inner class Company {
        val c = AssetCompany { tenant, perms -> signedIn(tenant, *perms) }
        val tenant: UUID get() = c.tenant

        init {
            LedgerSeed.openYear(c.tenant, 2026)
        }

        val generator: TestClient = signedIn(c.tenant, ASSET_READ, DEP_POST)
        val voider: TestClient = signedIn(c.tenant, ASSET_READ, DEP_VOID)

        fun generate(
            month: Int,
            by: TestClient = generator,
            year: Int = 2026,
        ): ResultActions = by.post(runs, """{"year":$year,"month":$month}""", key())

        fun runId(month: Int): UUID = UUID.fromString(generate(month).andExpect(status().isCreated).read("$.id"))

        fun void(
            id: UUID,
            version: Int = 1,
            by: TestClient = voider,
            reason: String = "Clase equivocada",
        ): ResultActions = by.post("$runs/$id/void", """{"reason":"$reason"}""", mapOf("If-Match" to "\"$version\""))

        fun query(
            sql: String,
            vararg params: Any?,
        ) = TestTenants.query(c.tenant, sql, *params)

        /** The entry's lines of run [id]: account code, debit, credit, branch, cost centre, business line, in line order. */
        fun entryLines(id: UUID) =
            query(
                "SELECT a.code, l.debit, l.credit, l.branch_id, l.cost_center_id, l.business_line_id FROM depreciation_run r " +
                    "JOIN journal_entry_line l ON l.tenant_id = r.tenant_id AND l.entry_id = r.entry_id " +
                    "JOIN account a ON a.tenant_id = l.tenant_id AND a.id = l.account_id WHERE r.id = ? ORDER BY l.line_no",
                id,
            )
    }

    @BeforeEach
    fun midJune() {
        clock.setTo(Instant.parse("2026-06-15T18:00:00Z"))
    }

    @Test
    fun `TC-AST-007-01 a month's depreciation posts one entry per class account and dimensions`() {
        val k = Company()
        // A computer at Q12,000.00 (33.33 %: Q333.30 a month) and furniture at Q5,000.00 (20 %: Q83.33) with a business line in Xela.
        val computer = k.c.asset("COMP", acquired = june1, cost = 1_200_000, start = "2026-06")
        val furniture = k.c.asset("MOB", acquired = june1, cost = 500_000, start = "2026-06", branch = k.c.b2, businessLine = k.c.line01)
        // Not waiting: one starting in July, one fully depreciated at its load, one whose quota rounds to nothing (8 cents at 20 %).
        k.c.asset("COMP", acquired = june1, start = "2026-07")
        k.c.asset(
            "MOB",
            acquired = LocalDate.of(2020, 1, 10),
            cost = 100_000,
            accumulated = 100_000,
            through = "2024-12",
            start = "2020-01",
        )
        k.c.asset("MOB", acquired = june1, cost = 8, start = "2026-06")
        val created =
            k
                .generate(6)
                .andExpect(status().isCreated)
                .andExpect(header().string("ETag", "\"1\""))
                .andExpect(jsonPath("$.year").value(2026))
                .andExpect(jsonPath("$.month").value(6))
                .andExpect(jsonPath("$.status").value("CONTABILIZADA"))
                .andExpect(jsonPath("$.assetCount").value(2))
                .andExpect(jsonPath("$.total").value(33_330 + 8_333))
                .andExpect(jsonPath("$.entry.number").value("DEP-2026-000001"))
                .andExpect(jsonPath("$.entry.status").value("POSTED"))
        val id = UUID.fromString(created.read("$.id"))
        val entry =
            k
                .query(
                    "SELECT e.origin, e.type, e.entry_date, e.total FROM journal_entry e JOIN depreciation_run r ON r.entry_id = e.id " +
                        "WHERE r.id = ?",
                    id,
                ).single()
        assertEquals("ASSETS", entry["origin"])
        assertEquals("DEP", entry["type"])
        assertEquals(LocalDate.of(2026, 6, 30), (entry["entry_date"] as java.sql.Date).toLocalDate())
        // BR-AST-009: the expense debits, then the accumulated credits, each per branch, cost centre and business line.
        val lines = k.entryLines(id).map { listOf(it["code"], it["debit"], it["credit"]) }
        assertEquals(4, lines.size, lines.toString())
        assertTrue(lines.containsAll(listOf(listOf("612010146", 33_330L, 0L), listOf("612010145", 8_333L, 0L))), lines.toString())
        assertTrue(lines.containsAll(listOf(listOf("121010187", 0L, 33_330L), listOf("121010186", 0L, 8_333L))), lines.toString())
        assertEquals(
            setOf(k.c.line01),
            k
                .entryLines(id)
                .filter { it["branch_id"] == k.c.b2 }
                .map { it["business_line_id"] }
                .toSet(),
        )
        assertEquals(1, auditEvents(k.tenant, "depreciation_run.create").size)
        // TC-AST-003-06 (UC-AST-003): the asset's month with its run's entry; its accumulated and book value.
        k.c.admin
            .get("$assets/$computer")
            .andExpect(jsonPath("$.depreciation.length()").value(1))
            .andExpect(jsonPath("$.depreciation[0].month").value(6))
            .andExpect(jsonPath("$.depreciation[0].amount").value(33_330))
            .andExpect(jsonPath("$.depreciation[0].entryNumber").value("DEP-2026-000001"))
            .andExpect(jsonPath("$.accumulated").value(33_330))
            .andExpect(jsonPath("$.bookValue").value(1_200_000 - 33_330))
        // TC-AST-010-08 (UC-AST-010): the book counts the month from its last day, as the ledger's balance does.
        k.c.admin
            .get("$assets/book", "date" to "2026-06-29")
            .andExpect(jsonPath("$.totals.accumulated").value(100_000))
        k.c.admin
            .get("$assets/book", "date" to "2026-06-30")
            .andExpect(jsonPath("$.totals.accumulated").value(100_000 + 33_330 + 8_333))
        assertNotNull(furniture)
    }

    @Test
    fun `TC-AST-007-02 a later generation of the month posts only the assets still waiting`() {
        val k = Company()
        k.c.asset("COMP", acquired = june1, cost = 1_200_000, start = "2026-06")
        k.generate(6).andExpect(status().isCreated)
        k.generate(6).andExpect(status().isConflict).andExpect(jsonPath("$.code").value("AST_NOTHING_TO_DEPRECIATE"))
        k.c.asset("COMP", acquired = june1, cost = 600_000, start = "2026-06")
        k
            .generate(6)
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.assetCount").value(1))
            .andExpect(jsonPath("$.total").value(16_665))
            .andExpect(jsonPath("$.entry.number").value("DEP-2026-000002"))
    }

    @Test
    fun `TC-AST-007-03 the quota is capped at what remains`() {
        val k = Company()
        // Q1,000.00 at 33.33 % (Q27.78 a month) with Q990.00 depreciated through May: June takes the last Q10.00.
        val id =
            k.c.asset(
                "COMP",
                acquired = LocalDate.of(2023, 1, 5),
                cost = 100_000,
                accumulated = 99_000,
                through = "2026-05",
                start = "2023-01",
            )
        k.generate(6).andExpect(status().isCreated).andExpect(jsonPath("$.total").value(1_000))
        k.c.admin
            .get("$assets/$id")
            .andExpect(jsonPath("$.bookValue").value(0))
            .andExpect(jsonPath("$.firstMonth").doesNotExist())
    }

    @Test
    fun `TC-AST-007-04 refusals`() {
        val k = Company()
        k.c.asset("COMP", acquired = LocalDate.of(2026, 5, 4), cost = 1_200_000, start = "2026-05")
        // E2: after the current month.
        k
            .generate(7)
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.fieldErrors[0].field").value("month"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("OUT_OF_RANGE"))
        // E4: May waits, so June is refused.
        k
            .generate(6)
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("AST_EARLIER_MONTH_WAITING"))
            .andExpect(jsonPath("$.params.year").value(2026))
            .andExpect(jsonPath("$.params.month").value(5))
        // E3: a month with no period; then May closed: its quota is lost and June goes ahead (decision 7).
        k.generate(6, year = 2025).andExpect(status().isConflict).andExpect(jsonPath("$.code").value("JRN_PERIOD_MISSING"))
        k.c.closeMonth(2026, 5)
        k.generate(5).andExpect(status().isConflict).andExpect(jsonPath("$.code").value("JRN_PERIOD_CLOSED"))
        // E1: the permission; the body.
        k.c.admin
            .post(runs, """{"year":2026,"month":6}""", key())
            .andExpect(status().isForbidden)
        k.generator
            .post(runs, """{"year":2026,"month":13,"x":1}""", key())
            .andExpect(status().isBadRequest)
        // A1: a replay answers the first run.
        val replay = key()
        val first =
            k.generator
                .post(runs, """{"year":2026,"month":6}""", replay)
                .andExpect(status().isCreated)
                .read("$.id")
        k.generator
            .post(runs, """{"year":2026,"month":6}""", replay)
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.id").value(first))
    }

    @Test
    fun `TC-AST-008-01 the runs and the months waiting`() {
        val k = Company()
        k.c.asset("COMP", acquired = LocalDate.of(2026, 4, 2), cost = 1_200_000, start = "2026-04")
        k.c.asset("MOB", acquired = june1, cost = 500_000, start = "2026-06")
        k.c.admin
            .get(runs)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.items.length()").value(0))
            .andExpect(jsonPath("$.waiting.length()").value(3))
            .andExpect(jsonPath("$.waiting[0].month").value(4))
            .andExpect(jsonPath("$.waiting[0].assets").value(1))
            .andExpect(jsonPath("$.waiting[2].month").value(6))
            .andExpect(jsonPath("$.waiting[2].assets").value(2))
        k.generate(4).andExpect(status().isCreated)
        k.generate(5).andExpect(status().isCreated)
        k.generate(6).andExpect(status().isCreated)
        k.c.admin
            .get(runs)
            .andExpect(jsonPath("$.items[0].month").value(6))
            .andExpect(jsonPath("$.items[2].month").value(4))
            .andExpect(jsonPath("$.waiting.length()").value(0))
        k.c.admin
            .get(runs, "sort" to "month")
            .andExpect(jsonPath("$.items[0].month").value(4))
        k.c.admin
            .get(runs, "year" to "2025")
            .andExpect(jsonPath("$.items.length()").value(0))
        k.c.admin
            .get(runs, "status" to "ANULADA")
            .andExpect(jsonPath("$.items.length()").value(0))
        k.c.admin
            .get(runs, "sort" to "total")
            .andExpect(status().isBadRequest)
        k.c.admin
            .get(runs, "status" to "X")
            .andExpect(status().isBadRequest)
        k.c.admin
            .get(runs, "year" to "x")
            .andExpect(status().isBadRequest)
    }

    @Test
    fun `TC-AST-008-06 voidable and the blocking month`() {
        val k = Company()
        k.c.asset("COMP", acquired = LocalDate.of(2026, 4, 2), cost = 1_200_000, start = "2026-04")
        val april = k.runId(4)
        val may = k.runId(5)
        val both = signedIn(k.tenant, ASSET_READ, DEP_POST, DEP_VOID)
        val june = UUID.fromString(k.generate(6, by = both).andExpect(status().isCreated).read("$.id"))
        // June is the latest; April and May each have a later live month (UC-AST-009 E5), and the blocking month is the earliest one,
        // the one the void names: May for April, June for May. April and May are the generator's, June is `both`'s.
        k.c.admin
            .get(runs)
            .andExpect(jsonPath("$.items[0].id").value(june.toString()))
            .andExpect(jsonPath("$.items[0].voidable").value(true))
            .andExpect(jsonPath("$.items[0].blockingMonth").doesNotExist())
            .andExpect(jsonPath("$.items[1].voidable").value(false))
            .andExpect(jsonPath("$.items[1].blockingMonth.year").value(2026))
            .andExpect(jsonPath("$.items[1].blockingMonth.month").value(6))
            .andExpect(jsonPath("$.items[2].voidable").value(false))
            .andExpect(jsonPath("$.items[2].blockingMonth.month").value(5))
        // The flag matches what the server refuses (E5), and the generator's own void (E4, BR-APR-007).
        k.void(may).andExpect(status().isConflict).andExpect(jsonPath("$.code").value("AST_RUN_NOT_LATEST"))
        k
            .void(
                april,
            ).andExpect(
                status().isConflict,
            ).andExpect(jsonPath("$.code").value("AST_RUN_NOT_LATEST"))
            .andExpect(jsonPath("$.params.month").value(5))
        k.void(june, by = both).andExpect(status().isUnprocessableEntity).andExpect(jsonPath("$.code").value("JRN_VOID_BY_AUTHOR"))
        // The generator's own run is not voidable for the generator: the session's bar is folded in (the screen offers no dead button).
        both
            .get(
                runs,
            ).andExpect(jsonPath("$.items[0].voidable").value(false))
            .andExpect(jsonPath("$.items[0].blockingMonth").doesNotExist())
        k.void(june).andExpect(status().isOk).andExpect(jsonPath("$.voidable").value(false))
        both
            .get(runs)
            .andExpect(jsonPath("$.items[0].status").value("ANULADA"))
            .andExpect(jsonPath("$.items[0].voidable").value(false))
            .andExpect(jsonPath("$.items[0].blockingMonth").doesNotExist())
            .andExpect(jsonPath("$.items[1].voidable").value(true))
            .andExpect(jsonPath("$.items[1].blockingMonth").doesNotExist())
            .andExpect(jsonPath("$.items[2].voidable").value(false))
            .andExpect(jsonPath("$.items[2].blockingMonth.month").value(5))
        // The generator made May: its own run, so not voidable for the generator although no later month blocks it.
        k.generator
            .get(
                runs,
            ).andExpect(jsonPath("$.items[1].voidable").value(false))
            .andExpect(jsonPath("$.items[1].blockingMonth").doesNotExist())
    }

    @Test
    fun `TC-AST-008-05 a month the calendar has reached waits while its period still says FUTURE`() {
        // Slice 13b: a started month opens at its first posting or check, or at night (BR-PER-006), so its row may still say FUTURE.
        val k = Company()
        TestTenants.asOwner(k.tenant) { connection ->
            connection.createStatement().use { s ->
                s.execute("ALTER TABLE accounting_period DISABLE TRIGGER accounting_period_guard_tg")
                try {
                    s.execute("UPDATE accounting_period SET status = 'FUTURE', version = version + 1 WHERE year = 2026 AND month >= 5")
                } finally {
                    s.execute("ALTER TABLE accounting_period ENABLE TRIGGER accounting_period_guard_tg")
                }
            }
        }
        k.c.asset("COMP", acquired = LocalDate.of(2026, 5, 4), cost = 1_200_000, start = "2026-05")
        k.c.admin
            .get(runs)
            .andExpect(jsonPath("$.waiting.length()").value(2))
            .andExpect(jsonPath("$.waiting[0].month").value(5))
            .andExpect(jsonPath("$.waiting[1].month").value(6))
        // E4 sees May waiting; May's run opens it.
        k.generate(6).andExpect(status().isConflict).andExpect(jsonPath("$.params.month").value(5))
        k.generate(5).andExpect(status().isCreated)
        assertEquals("OPEN", k.query("SELECT status FROM accounting_period WHERE year = 2026 AND month = 5").single()["status"])
        k.c.admin
            .get(runs)
            .andExpect(jsonPath("$.waiting.length()").value(1))
            .andExpect(jsonPath("$.waiting[0].month").value(6))
    }

    @Test
    fun `TC-AST-008-02 a month's runs in a tie and tenant isolation`() {
        val k = Company()
        k.c.asset("COMP", acquired = june1, cost = 1_200_000, start = "2026-06")
        val first = k.runId(6)
        k.c.asset("MOB", acquired = june1, cost = 500_000, start = "2026-06")
        val second = k.runId(6)
        // The same month: the newer run first by default, the older first in ascending order (the id breaks the tie).
        k.c.admin
            .get(runs)
            .andExpect(jsonPath("$.items[0].id").value(second.toString()))
            .andExpect(jsonPath("$.items[1].id").value(first.toString()))
        k.c.admin
            .get(runs, "sort" to "month")
            .andExpect(jsonPath("$.items[0].id").value(first.toString()))
            .andExpect(jsonPath("$.items[1].id").value(second.toString()))
        // TC-AST-009-03: another company sees none of them and voids none.
        val other = Company()
        other.c.admin
            .get(runs)
            .andExpect(jsonPath("$.items.length()").value(0))
        other.void(first).andExpect(status().isNotFound)
        k.c.admin
            .get(runs, "status" to "CONTABILIZADA")
            .andExpect(jsonPath("$.items.length()").value(2))
    }

    @Test
    fun `TC-AST-009-01 a run voided by another person, its entry reversed and the month waiting again`() {
        val k = Company()
        val asset = k.c.asset("COMP", acquired = june1, cost = 1_200_000, start = "2026-06")
        val id = k.runId(6)
        k
            .void(id)
            .andExpect(status().isOk)
            .andExpect(header().string("ETag", "\"2\""))
            .andExpect(jsonPath("$.status").value("ANULADA"))
            .andExpect(jsonPath("$.voidReason").value("Clase equivocada"))
            .andExpect(jsonPath("$.entry.status").value("VOIDED"))
            .andExpect(jsonPath("$.entry.reversalNumber").exists())
        assertEquals(listOf(false), k.query("SELECT live FROM depreciation_line WHERE run_id = ?", id).map { it["live"] })
        assertEquals(1, auditEvents(k.tenant, "depreciation_run.void").size)
        k.c.admin
            .get(
                "$assets/$asset",
            ).andExpect(jsonPath("$.accumulated").value(0))
            .andExpect(jsonPath("$.depreciation.length()").value(0))
        k.c.admin
            .get(runs)
            .andExpect(jsonPath("$.waiting[0].month").value(6))
        // Generated again, it posts a new run.
        k.generate(6).andExpect(status().isCreated).andExpect(jsonPath("$.entry.number").value("DEP-2026-000002"))
    }

    @Test
    fun `TC-AST-009-02 refusals`() {
        val k = Company()
        k.c.asset("COMP", acquired = LocalDate.of(2026, 5, 4), cost = 1_200_000, start = "2026-05")
        val may = k.runId(5)
        val june = k.runId(6)
        // E5: an asset of May's run has June's live depreciation.
        k
            .void(may)
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("AST_RUN_NOT_LATEST"))
            .andExpect(jsonPath("$.params.month").value(6))
        // E4: whoever generated it (BR-APR-007), even holding depreciation.void.
        val both = signedIn(k.tenant, ASSET_READ, DEP_POST, DEP_VOID)
        val july = k.c.asset("COMP", acquired = june1, cost = 600_000, start = "2026-06")
        val second = UUID.fromString(k.generate(6, by = both).andExpect(status().isCreated).read("$.id"))
        k.void(second, by = both).andExpect(status().isUnprocessableEntity).andExpect(jsonPath("$.code").value("JRN_VOID_BY_AUTHOR"))
        // The version, the permission, an unknown run, the reason.
        k.void(june, version = 2).andExpect(status().isPreconditionFailed)
        k.void(june, by = k.generator).andExpect(status().isForbidden)
        k.void(UUID.randomUUID()).andExpect(status().isNotFound)
        k.void(june, reason = " ").andExpect(status().isBadRequest)
        // E3: already voided.
        k.void(june).andExpect(status().isOk)
        k.void(june, version = 2).andExpect(status().isConflict).andExpect(jsonPath("$.code").value("AST_RUN_STATUS_INVALID"))
        // E6 since slice 13b (BR-JRN-019): May closed, the void of its run (June voided, May's is the latest now) is reversed today in
        // June, the entry staying in May; with June closed too it is refused for June.
        k.c.closeMonth(2026, 5)
        k.c.closeMonth(2026, 6)
        k
            .void(may)
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("JRN_PERIOD_CLOSED"))
            .andExpect(jsonPath("$.params.month").value(6))
        k.c.reopenMonth(2026, 6)
        k.void(may).andExpect(status().isOk).andExpect(jsonPath("$.status").value("ANULADA"))
        val dates =
            k
                .query(
                    "SELECT e.entry_date AS original, r.entry_date AS reversal FROM depreciation_run d JOIN journal_entry e " +
                        "ON e.id = d.entry_id JOIN journal_entry r ON r.id = e.reversed_by WHERE d.id = ?",
                    may,
                ).single()
        assertEquals(LocalDate.of(2026, 5, 31), (dates["original"] as java.sql.Date).toLocalDate())
        assertEquals(LocalDate.of(2026, 6, 15), (dates["reversal"] as java.sql.Date).toLocalDate())
        assertNotNull(july)
    }

    @Test
    fun `TC-AST-009-05 a month's run voided while the next month's lives, and what then waits`() {
        val k = Company()
        // An opening computer with its last Q10.00 left for May, and a new one starting in June.
        val last =
            k.c.asset(
                "COMP",
                acquired = LocalDate.of(2023, 1, 5),
                cost = 100_000,
                accumulated = 99_000,
                through = "2026-04",
                start = "2023-01",
            )
        val fresh = k.c.asset("COMP", acquired = june1, cost = 1_200_000, start = "2026-06")
        val may = k.runId(5)
        val june = k.runId(6)
        assertEquals(listOf(last), k.query("SELECT asset_id FROM depreciation_line WHERE run_id = ?", may).map { it["asset_id"] })
        assertEquals(listOf(fresh), k.query("SELECT asset_id FROM depreciation_line WHERE run_id = ?", june).map { it["asset_id"] })
        // E5 is per asset: none of May's assets has a live June line (the old one was done in May), so May's run is voided while
        // June's lives.
        k.void(may).andExpect(status().isOk)
        // "Meses por depreciar" then offers May and June for the old asset, May first; June's generation waits for May's (E4).
        k.c.admin
            .get(runs)
            .andExpect(jsonPath("$.waiting.length()").value(2))
            .andExpect(jsonPath("$.waiting[0].month").value(5))
            .andExpect(jsonPath("$.waiting[0].assets").value(1))
            .andExpect(jsonPath("$.waiting[1].month").value(6))
            .andExpect(jsonPath("$.waiting[1].assets").value(1))
        k
            .generate(6)
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("AST_EARLIER_MONTH_WAITING"))
            .andExpect(jsonPath("$.params.month").value(5))
        // May generated again takes the same last Q10.00; then nothing waits, and the old asset is depreciated exactly to its cost.
        k.generate(5).andExpect(status().isCreated).andExpect(jsonPath("$.total").value(1_000))
        k.c.admin
            .get(runs)
            .andExpect(jsonPath("$.waiting.length()").value(0))
        k.c.admin
            .get("$assets/$last")
            .andExpect(jsonPath("$.accumulated").value(100_000))
            .andExpect(jsonPath("$.bookValue").value(0))
        k.generate(6).andExpect(status().isConflict).andExpect(jsonPath("$.code").value("AST_NOTHING_TO_DEPRECIATE"))
    }

    @Test
    fun `TC-AST-009-06 a run's void reverses the dimensions it posted, not the asset's current ones`() {
        val k = Company()
        val asset = k.c.asset("COMP", acquired = june1, cost = 1_200_000, start = "2026-06")
        val run = k.runId(6)
        assertEquals(
            listOf(k.c.b1),
            k.query("SELECT branch_id FROM depreciation_line WHERE run_id = ?", run).map { it["branch_id"] },
        )
        // A transfer of slice 19b, simulated: the asset moved to another branch and cost centre after its run posted. The guard
        // refuses that move today (an ACTIVO asset keeps its branch), so the fixture lifts it for its one statement.
        k.c.owner(
            "ALTER TABLE fixed_asset DISABLE TRIGGER fixed_asset_guard_tg",
            "UPDATE fixed_asset SET branch_id = '${k.c.b2}', cost_center_id = '${k.c.cc03}', version = version + 1 WHERE id = '$asset'",
            "ALTER TABLE fixed_asset ENABLE TRIGGER fixed_asset_guard_tg",
        )
        // The run's lines keep what posted; its void and the agreement at commit read them, so the void passes and its reversal
        // mirrors the entry's own branch.
        k.void(run).andExpect(status().isOk).andExpect(jsonPath("$.entry.status").value("VOIDED"))
        val reversal =
            k.query(
                "SELECT DISTINCT l.branch_id, l.cost_center_id FROM journal_entry e " +
                    "JOIN depreciation_run r ON e.reversal_of = r.entry_id " +
                    "JOIN journal_entry_line l ON l.tenant_id = e.tenant_id AND l.entry_id = e.id WHERE r.id = ?",
                run,
            )
        assertEquals(listOf(k.c.b1 to k.c.cc01), reversal.map { it["branch_id"] to it["cost_center_id"] })
        // The next generation posts on the asset's new location.
        val again = k.runId(6)
        assertEquals(
            listOf(k.c.b2 to k.c.cc03),
            k.query("SELECT branch_id, cost_center_id FROM depreciation_line WHERE run_id = ?", again).map {
                it["branch_id"] to it["cost_center_id"]
            },
        )
    }

    @Test
    fun `TC-AST-007-08 a second live line of one asset and month is refused by the database's unique index`() {
        val k = Company()
        val asset = k.c.asset("COMP", acquired = june1, cost = 1_200_000, start = "2026-06")
        val june = k.runId(6)
        // A complement run for another asset, voided: its reversal is an entry no run names, for the probe's run.
        k.c.asset("MOB", acquired = june1, cost = 500_000, start = "2026-06")
        val complement = k.runId(6)
        k.void(complement).andExpect(status().isOk)
        val reversal =
            k
                .query(
                    "SELECT e.id FROM journal_entry e JOIN depreciation_run r ON e.reversal_of = r.entry_id WHERE r.id = ?",
                    complement,
                ).single()["id"]
        val by = UUID.randomUUID()
        val computers = k.c.classes.getValue("COMP")
        // A second run of June with the first asset's quota again: the line guard passes it (its quota is still 33 330 cents, and
        // no later month is live), and depreciation_line_live_uq refuses it.
        val error =
            TestTenants.ownerAttempt(
                k.tenant,
                "INSERT INTO depreciation_run (id, tenant_id, year, month, entry_id, asset_count, total, created_by) VALUES " +
                    "('${UUID.randomUUID()}', '${k.tenant}', 2026, 6, '$reversal', 1, 33330, '$by')",
                "INSERT INTO depreciation_line (tenant_id, run_id, asset_id, year, month, amount, expense_account_id, " +
                    "accumulated_account_id, branch_id, cost_center_id, created_by) SELECT '${k.tenant}', r.id, '$asset', 2026, 6, " +
                    "33330, c.expense_account_id, c.accumulated_account_id, '${k.c.b1}', '${k.c.cc01}', '$by' " +
                    "FROM depreciation_run r, fixed_asset_class c WHERE r.tenant_id = '${k.tenant}' AND r.created_by = '$by' " +
                    "AND c.id = '$computers'",
            )
        assertTrue(error!!.contains("depreciation_line_live_uq"), error)
        assertNotNull(june)
    }

    @Test
    fun `TC-AST-005-14 a live depreciation freezes the asset's figures and its void`() {
        val k = Company()
        val id = k.c.asset("COMP", acquired = june1, cost = 1_200_000, start = "2026-06")
        val run = k.runId(6)
        k.c.admin
            .patch("$assets/$id", """{"cost":1300000}""", "\"1\"")
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("AST_ASSET_DEPRECIATED"))
            .andExpect(jsonPath("$.params.fields[0]").value("cost"))
        k.c.admin
            .patch("$assets/$id", """{"status":"ANULADO","reason":"Error"}""", "\"1\"")
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("AST_ASSET_DEPRECIATED"))
        // What a live depreciation does not freeze.
        k.c.admin
            .patch("$assets/$id", """{"serial":"SN-1","custodian":"Tecnología"}""", "\"1\"")
            .andExpect(status().isOk)
        // Once its run is voided, the figures change again.
        k.void(run).andExpect(status().isOk)
        k.c.admin
            .patch("$assets/$id", """{"cost":1300000}""", "\"2\"")
            .andExpect(status().isOk)
    }

    @Test
    fun `TC-AST-007-06 the database refuses a line off its quota, accounts or month order`() {
        val k = Company()
        val asset = k.c.asset("COMP", acquired = LocalDate.of(2026, 4, 2), cost = 1_200_000, start = "2026-04")
        val april = k.runId(4)
        val may = k.runId(5)
        val june = k.runId(6)
        val voider = UUID.randomUUID()
        // BR-AST-011 in the database: May's lines stop being live only once June's have.
        val error =
            TestTenants.ownerAttempt(
                k.tenant,
                "UPDATE depreciation_run SET status = 'ANULADA', void_reason = 'X', voided_at = now(), voided_by = '$voider', " +
                    "version = version + 1 WHERE id = '$may'",
                "UPDATE depreciation_line SET live = false WHERE run_id = '$may'",
            )
        assertTrue(error!!.contains("voided latest first"), error)
        k.void(june).andExpect(status().isOk)
        k.void(may).andExpect(status().isOk)

        // Two entries no run names (June's and May's reversals) carry the probes' runs, which roll back with them.
        fun reversal(run: UUID) =
            k
                .query(
                    "SELECT e.id FROM journal_entry e JOIN depreciation_run r ON e.reversal_of = r.entry_id WHERE r.id = ?",
                    run,
                ).single()["id"]
        val by = UUID.randomUUID()

        fun run(
            month: Int,
            entry: Any?,
        ) = "INSERT INTO depreciation_run (id, tenant_id, year, month, entry_id, asset_count, total, created_by) VALUES " +
            "('${UUID.randomUUID()}', '${k.tenant}', 2026, $month, '$entry', 1, 33330, '$by')"

        fun line(
            month: Int,
            amount: Long = 33_330,
            classCode: String = "COMP",
        ) = "INSERT INTO depreciation_line (tenant_id, run_id, asset_id, year, month, amount, expense_account_id, " +
            "accumulated_account_id, branch_id, cost_center_id, created_by) SELECT '${k.tenant}', r.id, '$asset', 2026, $month, $amount, " +
            "c.expense_account_id, c.accumulated_account_id, '${k.c.b1}', '${k.c.cc01}', '$by' FROM depreciation_run r, " +
            "fixed_asset_class c WHERE r.tenant_id = '${k.tenant}' AND r.year = 2026 AND r.month = $month AND r.created_by = '$by' " +
            "AND c.id = '${k.c.classes.getValue(classCode)}'"

        fun refused(
            fragment: String,
            vararg sql: String,
        ) {
            val message = TestTenants.ownerAttempt(k.tenant, *sql)
            assertNotNull(message, sql.joinToString())
            assertTrue(message!!.contains(fragment), "$fragment not in: $message")
        }
        val r6 = reversal(june)
        val r5 = reversal(may)
        refused("rounded half up", run(5, r5), line(5, amount = 33_331))
        refused("its class's accounts", run(5, r5), line(5, classCode = "MOB"))
        refused("from its first month", run(3, r5), line(3))
        refused("a later month is already depreciated", run(6, r6), line(6), run(5, r5), line(5))
        // The positive control: the same May line alone passes the guard (the probe rolls back before the run's check at commit).
        assertEquals(null, TestTenants.ownerAttempt(k.tenant, run(5, r5), line(5)))
        assertNotNull(april)
    }

    @Test
    fun `TC-AST-007-05 the database keeps the run, its lines and its entry in step`() {
        val k = Company()
        val asset = k.c.asset("COMP", acquired = june1, cost = 1_200_000, start = "2026-06")
        val run = k.runId(6)
        val creator = k.query("SELECT created_by FROM depreciation_run WHERE id = ?", run).single()["created_by"]

        fun refused(
            fragment: String,
            vararg sql: String,
        ) {
            val error = TestTenants.ownerAttempt(k.tenant, "SET CONSTRAINTS ALL IMMEDIATE", *sql)
            assertNotNull(error, sql.joinToString())
            assertTrue(error!!.contains(fragment), "$fragment not in: $error")
        }
        val v = "version = version + 1"
        val voided = "void_reason = 'X', voided_at = now()"
        // The run: its generator never voids it; a void without its entry's; nothing else changes.
        refused("does not void it", "UPDATE depreciation_run SET status = 'ANULADA', $voided, voided_by = '$creator', $v WHERE id = '$run'")
        refused(
            "voided once it is annulled",
            "UPDATE depreciation_run SET status = 'ANULADA', $voided, voided_by = '${UUID.randomUUID()}', $v WHERE id = '$run'",
            "UPDATE depreciation_line SET live = false WHERE run_id = '$run'",
        )
        refused("only its void changes a run", "UPDATE depreciation_run SET total = total + 1, $v WHERE id = '$run'")
        // The entry alone: the ledger's own guard refuses it first (a void names its reversal, BR-JRN-005); the agreement backs it.
        refused(
            "the reversal named by a void",
            "UPDATE journal_entry SET status = 'VOIDED', version = version + 1 " +
                "WHERE id = (SELECT entry_id FROM depreciation_run WHERE id = '$run')",
        )
        // A line: into an earlier transaction's run; turned off while its run lives.
        val classId = k.c.classes.getValue("COMP")
        val other = k.c.asset("COMP", acquired = june1, start = "2026-06")
        refused(
            "generated in this transaction",
            "INSERT INTO depreciation_line (tenant_id, run_id, asset_id, year, month, amount, expense_account_id, " +
                "accumulated_account_id, branch_id, cost_center_id, created_by) SELECT '${k.tenant}', '$run', '$other', 2026, 6, " +
                "33330, expense_account_id, accumulated_account_id, '${k.c.b1}', '${k.c.cc01}', '$creator' FROM fixed_asset_class WHERE id = '$classId'",
        )
        refused("with its run's void", "UPDATE depreciation_line SET live = false WHERE run_id = '$run'")
        // The asset: its figures frozen and not voided while the line lives.
        refused("keeps its figures", "UPDATE fixed_asset SET cost = cost + 1, $v WHERE id = '$asset'")
        refused(
            "keeps its figures",
            "UPDATE fixed_asset SET status = 'ANULADO', $voided, voided_by = '${UUID.randomUUID()}', $v WHERE id = '$asset'",
        )
    }
}
