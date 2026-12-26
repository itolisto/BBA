package com.bbacore.reporting.rep

import com.bbacore.integrations.api.SimulatedCertifier
import com.bbacore.integrations.api.SimulatedMode
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestClient
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/**
 * UC-REP-006, the control centre (BR-REP-010, BR-REP-008): the periods and their holds against the period close's own refusal, the
 * weekly check's states (the ledger's half of TC-REP-006-03 is `BalanceDatabaseTest`), each section by its code, and the waiting
 * documents against their lists. The clock is fixed at 2026-11-17.
 */
class ControlsApiTest : AbstractApiTest() {
    @Autowired private lateinit var certifier: SimulatedCertifier

    @BeforeEach
    fun fixedToday() {
        clock.setTo(Instant.parse("2026-11-17T18:00:00Z"))
    }

    @BeforeEach
    @AfterEach
    fun resetCertifier() {
        certifier.reset()
    }

    private fun today(): LocalDate = clock.instant().atZone(ZoneId.of("America/Guatemala")).toLocalDate()

    private fun company() = Dash({ tenant, codes -> signedIn(tenant, *codes) }, ::today)

    private fun TestClient.controls(): String = get(PATH).json()

    private fun count(
        json: String,
        path: String,
    ): Long = (JsonPath.read<Any>(json, path) as Number).toLong()

    /** A run of the weekly check stored for [c] at [ranAt] (the ledger's job writes it; here the owner, append-only). */
    private fun run(
        c: Dash,
        ranAt: Instant,
        status: String,
        rows: Long?,
        differences: Int?,
    ) = c.owner(
        "INSERT INTO balance_check_run (tenant_id, ran_at, status, rows_checked, differences) " +
            "VALUES ('${c.tenant}', '$ranAt', '$status', ${rows ?: "NULL"}, ${differences ?: "NULL"})",
    )

    /** A bank statement of [bank] for [year] and [month], still open, as the owner (its guard off for the one insert). */
    private fun statement(
        c: Dash,
        bank: UUID,
        year: Int,
        month: Int,
    ) = c.owner(
        "ALTER TABLE bank_statement DISABLE TRIGGER USER",
        "INSERT INTO bank_statement (id, tenant_id, bank_account_id, year, month, is_first, opening_balance) " +
            "VALUES ('${UUID.randomUUID()}', '${c.tenant}', '$bank', $year, $month, true, 0)",
        "ALTER TABLE bank_statement ENABLE TRIGGER USER",
    )

    @Test
    fun `TC-REP-006-02 the periods and what holds their close`() {
        val c = company()
        c.owner(
            "ALTER TABLE accounting_period DISABLE TRIGGER USER",
            "UPDATE accounting_period SET status = 'CLOSED', closed_at = now(), closed_by = '${UUID.randomUUID()}', " +
                "version = version + 1 " +
                "WHERE year = 2026 AND month <= 10",
            "ALTER TABLE accounting_period ENABLE TRIGGER USER",
        )
        certifier.mode = SimulatedMode.UNREACHABLE
        c.sale()
        certifier.mode = SimulatedMode.SUCCEED
        c.sessionInReview(cashier = UUID.randomUUID(), closedBy = UUID.randomUUID())
        val body = c.client("report.read", "period.read").controls()

        val periods = JsonPath.read<List<Map<String, Any?>>>(body, "$.periods")
        assertEquals((1..12).toList(), periods.map { it["month"] })
        val stored = c.query("SELECT month, status FROM accounting_period WHERE year = 2026 ORDER BY month")
        assertEquals(stored.map { it["status"] }, periods.map { it["status"] }, "UC-PER-001's states")
        assertNotNull(periods[9]["closedAt"])
        assertNull(periods[10]["closedAt"])
        // Since slice 13a a month closed without pending answers `holds` null (UC-REP-006).
        assertEquals(List<Long?>(10) { null } + listOf(2L, 0L), periods.map { (it["holds"] as Number?)?.toLong() })
        val november = c.periods.getValue(2026).getValue(11)
        val version = c.query("SELECT version FROM accounting_period WHERE id = ?", november).single()["version"] as Number
        c
            .client("period.read", "period.close")
            .post("/api/v1/periods/$november/close", null, ifMatch(version))
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("PER_DOCUMENTS_PENDING"))
        assertEquals(2026, JsonPath.read<Int>(body, "$.year"))
        assertEquals("2026-11-17", JsonPath.read(body, "$.today"))
    }

    @Test
    fun `TC-REP-006-07 the states of 13a in the control centre`() {
        val c = company()
        certifier.mode = SimulatedMode.UNREACHABLE
        c.sale()
        certifier.mode = SimulatedMode.SUCCEED
        // November closed by the system with today's sale pending (slice 13b's forced close writes it so); December not reached.
        c.owner(
            "ALTER TABLE accounting_period DISABLE TRIGGER USER",
            "UPDATE accounting_period SET status = 'CLOSED', closed_at = now(), closed_by = NULL, closed_with_pending = true, " +
                "forced = true, version = version + 1 WHERE year = 2026 AND month = 11",
            "UPDATE accounting_period SET status = 'FUTURE', version = version + 1 WHERE year = 2026 AND month = 12",
            "ALTER TABLE accounting_period ENABLE TRIGGER USER",
        )

        val periods = JsonPath.read<List<Map<String, Any?>>>(c.client("report.read", "period.read").controls(), "$.periods")

        assertEquals("FUTURE", periods[11]["status"])
        assertNull(periods[11]["holds"])
        assertEquals(
            listOf("CLOSED", true, true, 1L),
            periods[10].let { listOf(it["status"], it["closedWithPending"], it["forced"], (it["holds"] as Number).toLong()) },
        )
        assertEquals(
            listOf("OPEN", false, false, 0L),
            periods[9].let {
                listOf(it["status"], it["closedWithPending"], it["forced"], (it["holds"] as Number).toLong())
            },
        )
        assertNull(periods[9]["reopenUntil"])

        // UC-PER-006's balance line with its count for a holder of `report.read` (TC-PER-006-04's other side), and in the holds.
        run(c, Instant.parse("2026-11-16T10:00:00Z"), "DIFFERENCES", 42, 3)
        val october = c.periods.getValue(2026).getValue(10)
        val line =
            JsonPath
                .read<List<Map<String, Any?>>>(
                    c.client("period.read", "report.read").get("/api/v1/periods/$october/checks").json(),
                    "$.items[?(@.code == 'JRN_BALANCE_DIFFERENCES')]",
                ).single()
        assertEquals(listOf(false, 3), listOf(line["passed"], line["count"]))
        val after = JsonPath.read<List<Map<String, Any?>>>(c.client("report.read", "period.read").controls(), "$.periods")
        assertEquals(listOf(3L, 4L), listOf(9, 10).map { (after[it]["holds"] as Number).toLong() })
    }

    @Test
    fun `TC-REP-006-03 the weekly check shown in each of its states, a failure keeping the last completed run`() {
        val c = company()
        val reader = c.client("report.read")
        assertNull(JsonPath.read<Any?>(reader.controls(), "$.balanceCheck"), "never ran")

        // A first run that FAILED, with no completed run before it: lastCompleted says none (null).
        val other = company()
        run(other, clock.instant().minusSeconds(60), "FAILED", null, null)
        val alone = JsonPath.read<Map<String, Any?>>(other.client("report.read").controls(), "$.balanceCheck")
        assertEquals("FAILED", alone["status"])
        assertTrue(alone.containsKey("lastCompleted"))
        assertNull(alone["lastCompleted"], "no run ever completed")

        val first = clock.instant()
        run(c, first, "OK", 42, 0)
        assertEquals(
            mapOf(
                "ranAt" to "$first",
                "status" to "OK",
                "rowsChecked" to 42,
                "differences" to 0,
                "stale" to false,
                "lastCompleted" to null,
            ),
            JsonPath.read<Map<String, Any?>>(reader.controls(), "$.balanceCheck"),
        )
        clock.advance(Duration.ofMinutes(1))
        val differing = clock.instant()
        run(c, differing, "DIFFERENCES", 42, 1)
        assertEquals("DIFFERENCES", JsonPath.read(reader.controls(), "$.balanceCheck.status"))
        assertEquals(1, JsonPath.read<Int>(reader.controls(), "$.balanceCheck.differences"))
        assertNull(JsonPath.read<Any?>(reader.controls(), "$.balanceCheck.lastCompleted"), "only beside a FAILED run")
        clock.advance(Duration.ofMinutes(1))
        run(c, clock.instant(), "FAILED", null, null)
        clock.advance(Duration.ofMinutes(1))
        val failed = clock.instant()
        run(c, failed, "FAILED", null, null)
        // DIFFERENCES, then FAILED twice: the newest run is FAILED and the differences stay shown beside it (BR-REP-010).
        val failure = JsonPath.read<Map<String, Any?>>(reader.controls(), "$.balanceCheck")
        assertEquals("FAILED", failure["status"])
        assertNull(failure["rowsChecked"])
        assertNull(failure["differences"])
        assertEquals(false, failure["stale"])
        assertEquals(
            mapOf("ranAt" to "$differing", "status" to "DIFFERENCES", "rowsChecked" to 42, "differences" to 1),
            failure["lastCompleted"],
        )

        // Stale when the last run is more than eight days old, by the application's clock.
        clock.setTo(failed.plus(Duration.ofDays(8)).minusSeconds(5))
        assertEquals(false, JsonPath.read(c.client("report.read").controls(), "$.balanceCheck.stale"), "just under eight days")
        clock.setTo(failed.plus(Duration.ofDays(8)).plusSeconds(1))
        assertEquals(true, JsonPath.read(c.client("report.read").controls(), "$.balanceCheck.stale"), "just over eight days")
        clock.setTo(failed.plus(Duration.ofDays(9)))
        assertEquals(true, JsonPath.read(c.client("report.read").controls(), "$.balanceCheck.stale"), "nine days")
        assertEquals(4, c.query("SELECT id FROM balance_check_run").size, "each run a row")
        // A completed run replaces the shown differences: OK again, no lastCompleted.
        run(c, clock.instant(), "OK", 42, 0)
        val again = JsonPath.read<Map<String, Any?>>(c.client("report.read").controls(), "$.balanceCheck")
        assertEquals("OK", again["status"])
        assertNull(again["lastCompleted"])
    }

    @Test
    fun `TC-REP-006-04 each section by its permission`() {
        val c = company()
        run(c, clock.instant(), "OK", 1, 0)
        val sections = listOf("periods", "balanceCheck", "sales", "cashReviews", "bankStatements", "dteBatches")

        fun shown(vararg codes: String): Pair<List<String>, List<String>> {
            val body = c.client(*codes).controls()
            return sections.filter { JsonPath.read<Any?>(body, "$.$it") != null } to
                JsonPath.read<List<String>>(body, "$.approvalRounds[*].subject")
        }
        val subjects =
            listOf(
                "SUPPLIER",
                "CUSTOMER",
                "PURCHASE_ORDER",
                "PAYMENT",
                "SAT_PAYMENT",
                "CUSTOMER_REFUND",
                "SUPPLIER_REGULARISATION",
                "STOCK_TRANSFER",
                "BUDGET",
                "BUDGET_SEGMENT",
                "STOCK_ADJUSTMENT",
            )
        assertEquals(sections - "bankStatements" to subjects, shown(*Profiles.CONTADOR), "CONTADOR")
        assertEquals(
            // dteBatches since slice T-SUP (dte_import.read for TESORERIA, the user's answers of 2026-12-08).
            listOf("balanceCheck", "sales", "cashReviews", "bankStatements", "dteBatches") to
                listOf("SUPPLIER", "CUSTOMER", "PAYMENT", "SAT_PAYMENT", "CUSTOMER_REFUND", "SUPPLIER_REGULARISATION"),
            shown(*Profiles.TESORERIA),
            "TESORERIA",
        )
        assertEquals(sections to subjects, shown(*Profiles.AUDITOR), "AUDITOR")
        assertEquals(
            sections - "dteBatches" to
                listOf(
                    "PURCHASE_ORDER",
                    "PAYMENT",
                    "SAT_PAYMENT",
                    "CUSTOMER_REFUND",
                    "SUPPLIER_REGULARISATION",
                    "EXPENSE_REPORT",
                    "STOCK_TRANSFER",
                    "BUDGET",
                    "BUDGET_SEGMENT",
                    "STOCK_ADJUSTMENT",
                ),
            shown(*Profiles.FIN_GER),
            "FIN_GER",
        )
    }

    @Test
    fun `TC-REP-006-05 the waiting documents equal their lists`() {
        val c = company()
        val today = today()
        clock.setTo(Instant.parse("2026-10-17T18:00:00Z"))
        certifier.mode = SimulatedMode.REJECT
        c.sale(date = LocalDate.parse("2026-10-17"), by = c.client("sale.read", "sale.create"))
        clock.setTo(Instant.parse("2026-11-17T18:00:00Z"))
        c.sale(date = today.minusDays(1))
        certifier.mode = SimulatedMode.UNREACHABLE
        c.sale(date = today.minusDays(2))
        c.sale()
        certifier.mode = SimulatedMode.SUCCEED
        val voiding = c.sale()
        certifier.mode = SimulatedMode.UNREACHABLE
        c.voidSale(voiding).andExpect(status().isOk)
        certifier.mode = SimulatedMode.SUCCEED
        c.sessionInReview(cashier = UUID.randomUUID(), closedBy = UUID.randomUUID(), closeDate = today.minusDays(3))
        c.sessionInReview(cashier = UUID.randomUUID(), closedBy = UUID.randomUUID())
        statement(c, c.bankAccount("111020101"), 2026, 10)
        statement(c, c.bankAccount("111020102"), 2026, 11)
        val date = today.minusDays(1)
        c.invoice(11_200, date = date, series = "D7", number = "1", dteType = "FCAM")
        val batch = c.dteBatch(listOf(c.dteRow(c.nitOf(c.supplier), "D7", "1", date), c.dteRow(c.nitOf(c.supplier), "P7", "1", date)))
        val someone = UUID.randomUUID()
        c.openRound("SUPPLIER", someone)
        clock.advance(Duration.ofMinutes(5))
        c.openRound("SUPPLIER", someone)
        c.openRound("PAYMENT", someone)
        c.openRound("STOCK_TRANSFER", someone)
        c.openRound("STOCK_ADJUSTMENT", someone)

        val admin = c.client(*Profiles.ADMIN)
        val body = admin.controls()

        fun items(
            path: String,
            vararg query: Pair<String, String>,
        ): Long = JsonPath.read<List<Any>>(admin.get(path, *query).json(), "$.items").size.toLong()
        assertEquals(items("/api/v1/sales", "felStatus" to "PENDIENTE"), count(body, "$.sales.felPending"))
        assertEquals(2L, count(body, "$.sales.felPending"))
        assertEquals("${today.minusDays(2)}", JsonPath.read(body, "$.sales.felPendingOldest"))
        assertEquals("${today.minusDays(30)}", JsonPath.read(body, "$.sales.since"))
        assertEquals(
            items("/api/v1/sales", "felStatus" to "RECHAZADO", "from" to "${today.minusDays(30)}"),
            count(body, "$.sales.felRejected"),
        )
        assertEquals(1L, count(body, "$.sales.felRejected"), "yesterday's, not the 31-day-old one")
        assertEquals(items("/api/v1/sales", "felStatus" to "ANULACION_PENDIENTE"), count(body, "$.sales.voidPending"))
        assertEquals(1L, count(body, "$.sales.voidPending"))
        assertEquals(items("/api/v1/cash-sessions", "status" to "EN_REVISION"), count(body, "$.cashReviews.count"))
        assertEquals(2L, count(body, "$.cashReviews.count"))
        assertEquals("${today.minusDays(3)}", JsonPath.read(body, "$.cashReviews.oldest"))
        assertEquals(items("/api/v1/bank-statements", "status" to "ABIERTO"), count(body, "$.bankStatements.open"))
        assertEquals(2L, count(body, "$.bankStatements.open"))
        assertEquals(1L, count(body, "$.bankStatements.openBefore"))
        assertEquals(1L, count(body, "$.dteBatches.batches"))
        assertEquals(c.alertCount(batch).toLong(), count(body, "$.dteBatches.alerts"))
        assertEquals("${today.minusDays(90)}", JsonPath.read(body, "$.dteBatches.since"))
        val rounds = JsonPath.read<List<Map<String, Any?>>>(body, "$.approvalRounds")
        assertEquals(
            listOf(
                "SUPPLIER",
                "CUSTOMER",
                "PURCHASE_ORDER",
                "PAYMENT",
                "SAT_PAYMENT",
                "CUSTOMER_REFUND",
                "SUPPLIER_REGULARISATION",
                "EXPENSE_REPORT",
                "STOCK_TRANSFER",
                "BUDGET",
                "BUDGET_SEGMENT",
                "STOCK_ADJUSTMENT",
                "PAYROLL",
            ),
            rounds.map { it["subject"] },
        )
        assertEquals(listOf(2, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 1, 0), rounds.map { it["open"] })
        val oldest = c.query("SELECT min(opened_at) AS at FROM approval_round WHERE subject_type = 'SUPPLIER' AND status = 'OPEN'")
        assertEquals((oldest.single()["at"] as java.sql.Timestamp).toInstant().toString(), rounds[0]["oldestOpenedAt"])
        assertNull(rounds[1]["oldestOpenedAt"])
    }

    @Test
    fun `TC-REP-006-09 the customer refunds in approval are counted for who reads them`() {
        val c = company()
        c.openRound("CUSTOMER_REFUND", UUID.randomUUID())

        fun refunds(vararg codes: String): List<Int> =
            JsonPath.read(c.client(*codes).controls(), "$.approvalRounds[?(@.subject=='CUSTOMER_REFUND')].open")
        assertEquals(listOf(1), refunds("report.read", "customer_refund.read"))
        assertEquals(emptyList<Int>(), refunds("report.read", "customer_refund.approve"), "without the code that reads them")
        assertEquals(emptyList<Int>(), refunds("report.read", "sale.read"))
    }

    @Test
    fun `TC-REP-006-06 permission, parameters and tenant isolation`() {
        val a = company()
        val b = company()
        run(a, clock.instant(), "DIFFERENCES", 10, 3)
        run(b, clock.instant().minusSeconds(60), "OK", 7, 0)
        a.openRound("SUPPLIER", UUID.randomUUID())
        val reader = b.client(*Profiles.AUDITOR)
        val body = reader.controls()
        assertEquals("OK", JsonPath.read(body, "$.balanceCheck.status"))
        assertEquals(7, JsonPath.read<Int>(body, "$.balanceCheck.rowsChecked"))
        assertEquals(0, JsonPath.read<Int>(body, "$.approvalRounds[0].open"))
        reader
            .get(PATH, "year" to "2026")
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("QUERY_PARAM_INVALID"))
            .andExpect(jsonPath("$.params.param").value("year"))
        b
            .client("period.read", "sale.read")
            .get(PATH)
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.code").value("AUTH_FORBIDDEN"))
            .andExpect(jsonPath("$.params.permission").value("report.read"))
    }

    private companion object {
        const val PATH = "/api/v1/reports/controls"
    }
}
