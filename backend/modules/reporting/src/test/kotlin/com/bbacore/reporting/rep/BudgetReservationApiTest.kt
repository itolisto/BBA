package com.bbacore.reporting.rep

import com.bbacore.purchasing.api.BudgetDocument
import com.bbacore.purchasing.api.BudgetDocumentRef
import com.bbacore.purchasing.api.BudgetDocumentState
import com.bbacore.purchasing.api.BudgetDocumentType
import com.bbacore.purchasing.api.InvoicedBase
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestDimensions
import com.bbacore.testsupport.TestTenants
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * UC-REP-040..043, the budget's reservations and the available-budget read (BR-REP-033, BR-REP-034, ADR-0029), and the floor of UC-REP-015
 * that now counts them (BR-REP-032). The clock is 2026-11-17. Reservations and the read run on [Company] with manual entries as the
 * actual; the settling by a document runs on a [Purchases] company, whose invoices are recorded and voided through purchasing's API.
 */
class BudgetReservationApiTest : BudgetApiBase() {
    private val maker = arrayOf("budget_reservation.create")
    private val reader = arrayOf("budget.read")
    private val approver = arrayOf("budget.read", "budget.approve")

    /** The year's version in force with [cells] (account code to the same amount in each of the twelve months). */
    private fun Company.force(vararg cells: Pair<String, Long>): UUID =
        BudgetSeed.approvedCells(
            tenant,
            YEAR,
            cells.associate { (code, amount) ->
                BudgetSeed.Cell(account(code)) to BudgetSeed.flat(amount)
            },
        )

    private fun body(
        account: UUID,
        month: Int = 3,
        amount: Long = 30_000,
        reference: String = "R-1",
        year: Int = YEAR,
        costCenter: UUID? = null,
        document: Pair<String, UUID>? = null,
    ): String =
        "{\"year\":$year,\"month\":$month,\"cell\":{\"accountId\":\"$account\",\"costCenterId\":${costCenter?.let { "\"$it\"" }}," +
            "\"businessLineId\":null},\"amount\":$amount,\"reference\":\"$reference\"" +
            (document?.let { ",\"document\":{\"type\":\"${it.first}\",\"id\":\"${it.second}\"}" } ?: "") + "}"

    private fun TestClient.reserve(
        body: String,
        key: String = UUID.randomUUID().toString(),
    ): ResultActions = post(RESERVATIONS, body, mapOf("Idempotency-Key" to key))

    private fun TestClient.reserved(body: String): UUID = UUID.fromString(created(reserve(body)).read<String>("$.id"))

    private fun TestClient.release(
        id: UUID,
        version: Long? = 1,
    ): ResultActions = post("$RESERVATIONS/$id/release", null, version?.let { mapOf("If-Match" to etag(it)) } ?: emptyMap())

    private fun TestClient.available(
        month: Int,
        vararg cells: String,
        year: Int = YEAR,
        extra: List<Pair<String, String>> = emptyList(),
    ): ResultActions =
        get(AVAILABILITY, *(listOf("year" to "$year", "month" to "$month") + cells.map { "cell" to it } + extra).toTypedArray())

    private fun cellOf(
        account: UUID,
        amount: Long? = null,
    ) = "$account:::${amount ?: ""}"

    private fun codeOf(text: String): String = JsonPath.read<String>(text, "$.code")

    private fun ResultActions.item(index: Int = 0): Map<String, Any?> = read("$.items[$index]")

    private fun Map<String, Any?>.num(field: String): Long = (this[field] as Number).toLong()

    private fun Company.audits(action: String): Long =
        (TestTenants.query(tenant, "SELECT count(*) AS n FROM audit_event WHERE action = ?", action).single()["n"] as Number).toLong()

    // ---- UC-REP-040, UC-REP-042 -------------------------------------------------------------------------------------------------

    @Test
    fun `TC-REP-042-01 and TC-REP-040-01 reserve, count, and the figures with their warning`() {
        val c = Company()
        c.force(EXPENSE to 1_000_000, SALES to 500_000)
        c.post("2026-03-05", EXPENSE, CASH, 400_000)
        val accountant = c.person(*maker)
        val created =
            created(accountant.client.reserve(body(c.account(EXPENSE), amount = 150_000)))
                .andExpect(header().string("ETag", "\"1\""))
        assertTrue(
            created
                .andReturn()
                .response
                .getHeader("Location")!!
                .startsWith("$RESERVATIONS/"),
        )
        assertEquals("PENDIENTE", created.read<String>("$.status"))
        assertEquals(150_000, created.read<Number>("$.counted").toLong())
        assertEquals(false, created.read<Boolean>("$.settled"))
        assertEquals(c.account(EXPENSE).toString(), created.read<String>("$.cell.account.id"))
        assertEquals(1L, c.audits("budget_reservation.create"))
        val expense = c.account(EXPENSE)
        val availability = c.person("budget_availability.read")
        val plain = availability.client.available(3, cellOf(expense)).andExpect(status().isOk)
        assertEquals(1, plain.read<Int>("$.versionNumber"))
        assertEquals(80, plain.read<Int>("$.thresholdPercent"))
        val figures = plain.item()
        assertEquals(
            listOf(1_000_000L, 400_000L, 150_000L, 450_000L, 5_500L),
            listOf("authorized", "actual", "committed", "available", "usedBp").map { figures.num(it) },
        )
        assertEquals("DISPONIBLE", figures["state"])
        assertNull(figures["warning"])
        assertNull(figures["amount"])
        // Another month has no reservation.
        assertEquals(
            0L,
            availability.client
                .available(4, cellOf(expense))
                .item()
                .num("committed"),
        )
        val over = availability.client.available(3, cellOf(expense, 600_000)).item()
        assertEquals(
            listOf(600_000L, 600_000L, -150_000L, 11_500L),
            listOf("amount", "counted", "availableAfter", "usedAfterBp").map { over.num(it) },
        )
        assertEquals("SOBREGIRADO", over["stateAfter"])
        assertEquals("OVERDRAWN", over["warning"])
        val near = availability.client.available(3, cellOf(expense, 300_000)).item()
        assertEquals(150_000L, near.num("availableAfter"))
        assertEquals("ALERTA", near["stateAfter"])
        assertEquals("THRESHOLD", near["warning"])
        val fine = availability.client.available(3, cellOf(expense, 100_000)).item()
        assertEquals("DISPONIBLE", fine["stateAfter"])
        assertNull(fine["warning"])
        // UC-REP-016 reads the same Comprometido: the cell's row, the metrics, and the account filter that leaves it out.
        val executive = c.person("report.read", "budget.read").client

        fun report(vararg query: Pair<String, String>) =
            executive
                .get(
                    EXECUTION,
                    "year" to "2026",
                    "fromMonth" to "3",
                    "toMonth" to "3",
                    "view" to "CELLS",
                    *query,
                ).andExpect(status().isOk)
        val row = report().read<List<Map<String, Any?>>>("$.rows").single { (it["account"] as Map<*, *>)["id"] == expense.toString() }
        val rowFigures = row["figures"] as Map<*, *>
        assertEquals(
            listOf(1_000_000L, 400_000L, 150_000L, 450_000L),
            listOf("authorized", "actual", "committed", "available").map {
                (rowFigures[it] as Number).toLong()
            },
        )
        assertEquals(150_000L, report().read<Number>("$.metrics.committed").toLong())
        assertEquals(0L, report("accountId" to c.account(SALES).toString()).read<Number>("$.metrics.committed").toLong())
        assertEquals(
            0L,
            executive
                .get(
                    EXECUTION,
                    "year" to "2026",
                    "fromMonth" to "4",
                    "toMonth" to "4",
                    "view" to "CELLS",
                ).read<Number>("$.metrics.committed")
                .toLong(),
        )
        // Two cells in the order asked; the credit side is outside a narrow reader's scope (TC-REP-040-08): no figure, no state.
        val two = availability.client.available(3, cellOf(c.account(SALES), 10_000), cellOf(expense))
        assertEquals(c.account(SALES).toString(), two.read<String>("$.items[0].cell.accountId"))
        assertEquals(expense.toString(), two.read<String>("$.items[1].cell.accountId"))
        assertNull(two.item(0)["state"])
        assertNull(two.item(0)["warning"])
        assertNull(two.item(0)["committed"])
    }

    @Test
    fun `TC-REP-040-04 no version, no row, credit side`() {
        val c = Company()
        c.force(SALES to 500_000)
        // A reader of the budget: a narrow reader's blanks are TC-REP-040-08.
        val u = c.person("budget.read")
        val noVersion = u.client.available(3, cellOf(c.account(EXPENSE), 1_000), year = 2027).andExpect(status().isOk)
        assertNull(noVersion.read<Any?>("$.versionNumber"))
        assertEquals(false, noVersion.item()["accountBudgeted"])
        assertNull(noVersion.item()["authorized"])
        assertNull(noVersion.item()["warning"])
        val noRow = u.client.available(3, cellOf(c.account(EXPENSE), 1_000)).item()
        assertEquals(false, noRow["accountBudgeted"])
        assertEquals("OVERDRAWN", noRow["warning"], "the figures are still answered; the web shows no hint for an account with no row")
        val income = u.client.available(3, cellOf(c.account(SALES))).item()
        assertEquals(true, income["accountBudgeted"])
        assertNull(income["state"])
    }

    @Test
    fun `TC-REP-040-08 a reader with budget_availability alone gets no figure outside the cells they can reserve`() {
        val c = Company()
        c.owner("UPDATE account SET budgetable = true WHERE code = '$CASH'")
        c.force(EXPENSE to 100_000, SALES to 500_000, CASH to 300_000)
        c.post("2026-03-05", EXPENSE, CASH, 40_000)
        val narrow = c.person("budget_availability.read").client
        // A debit-side account the version carries: figures.
        val own = narrow.available(3, cellOf(c.account(EXPENSE), 10_000)).item()
        assertEquals(true, own["accountBudgeted"])
        assertEquals(40_000L, own.num("actual"))
        // A budgeted asset account is a debit-side cell they can reserve: figures too (UC-REP-040 A4).
        val asset = narrow.available(3, cellOf(c.account(CASH))).item()
        assertEquals(true, asset["accountBudgeted"])
        assertEquals(300_000L, asset.num("authorized"))
        // A credit-side account the version carries, and an account it does not carry: no figure at all.
        listOf(SALES, SALARIES).forEach { code ->
            val item = narrow.available(3, cellOf(c.account(code), 1_000)).item()
            assertEquals(false, item["accountBudgeted"], code)
            assertNull(item["actual"], code)
            assertNull(item["authorized"], code)
            assertNull(item["warning"], code)
        }
        // Whoever reads the budget or the reports keeps the figures.
        assertEquals(
            500_000L,
            c
                .person("budget.read")
                .client
                .available(3, cellOf(c.account(SALES)))
                .item()
                .num("authorized"),
        )
        assertNotNull(
            c
                .person("budget_availability.read", "report.read")
                .client
                .available(3, cellOf(c.account(SALARIES)))
                .item()["actual"],
        )
    }

    @Test
    fun `TC-REP-040-05 permissions`() {
        val c = Company()
        c.force(EXPENSE to 100_000)
        val cell = cellOf(c.account(EXPENSE))
        c
            .person("budget_availability.read")
            .client
            .available(3, cell)
            .andExpect(status().isOk)
        c
            .person("budget.read")
            .client
            .available(3, cell)
            .andExpect(status().isOk)
        c
            .person("journal.read")
            .client
            .available(3, cell)
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.code").value("AUTH_FORBIDDEN"))
            .andExpect(jsonPath("$.params.permission").value("budget_availability.read"))
    }

    @Test
    fun `TC-REP-040-06 invalid parameters and tenant isolation`() {
        val c = Company()
        c.force(EXPENSE to 100_000)
        val other = Company()
        val u = c.person("budget_availability.read").client
        val cell = cellOf(c.account(EXPENSE))

        fun refused(
            actions: ResultActions,
            param: String,
        ) = actions
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("QUERY_PARAM_INVALID"))
            .andExpect(jsonPath("$.params.param").value(param))
        refused(u.available(3), "cell")
        refused(u.available(3, *Array(51) { cell }), "cell")
        refused(u.available(3, "not-an-id:::"), "cell")
        refused(u.available(3, "${c.account(EXPENSE)}::"), "cell")
        refused(u.available(3, "${c.account(EXPENSE)}:::12.5"), "cell")
        refused(u.available(3, "${c.account(EXPENSE)}:::3000000000001"), "cell")
        val header =
            TestTenants
                .query(
                    c.tenant,
                    "SELECT id FROM account WHERE role <> 'POSTING' ORDER BY code LIMIT 1",
                ).single()["id"] as UUID
        u.available(3, cellOf(header)).andExpect(status().isNotFound)
        refused(u.available(13, cell), "month")
        refused(u.available(3, cell, year = 2040), "year")
        refused(u.available(3, cell, extra = listOf("documentType" to "PURCHASE_ORDER")), "documentId")
        refused(
            u.available(3, cell, extra = listOf("documentType" to "OTRO", "documentId" to UUID.randomUUID().toString())),
            "documentType",
        )
        refused(u.available(3, cell, extra = listOf("oops" to "1")), "oops")
        // Another company's account, and a document that is not found: the same answer.
        val foreign =
            u
                .available(3, cellOf(other.account(EXPENSE)))
                .andExpect(status().isNotFound)
                .andReturn()
                .response.contentAsString
        val missing =
            u
                .available(3, cell, extra = listOf("documentType" to "PURCHASE_ORDER", "documentId" to UUID.randomUUID().toString()))
                .andExpect(status().isNotFound)
                .andReturn()
                .response
                .contentAsString
        assertEquals(codeOf(foreign), codeOf(missing))
        u
            .available(3, cell, extra = listOf("documentType" to "PURCHASE_ORDER", "documentId" to UUID.randomUUID().toString()))
            .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"))
    }

    @Test
    fun `TC-REP-042-04 the same reference twice`() {
        val c = Company()
        c.force(EXPENSE to 1_000_000)
        BudgetSeed.approvedCells(c.tenant, 2027, mapOf(BudgetSeed.Cell(c.account(EXPENSE)) to BudgetSeed.flat(1_000_000)))
        val u = c.person(*maker).client
        val expense = c.account(EXPENSE)
        u.reserved(body(expense, reference = "R-1"))
        for (again in listOf("R-1", " r-1 ")) {
            u
                .reserve(body(expense, reference = again))
                .andExpect(status().isConflict)
                .andExpect(jsonPath("$.code").value("REP_BUDGET_RESERVATION_REFERENCE_TAKEN"))
                .andExpect(jsonPath("$.params.reference").value(again.trim()))
        }
        u.reserve(body(expense, reference = "R-1", year = 2027)).andExpect(status().isCreated)
        assertEquals(2L, c.audits("budget_reservation.create"), "two created in all, the refused ones audit nothing")
    }

    @Test
    fun `TC-REP-042-05 the cell and the year`() {
        val c = Company()
        c.force(EXPENSE to 1_000_000)
        val other = Company()
        val u = c.person(*maker).client
        val inactive = TestDimensions.costCenter(c.tenant, "09", active = false)

        fun refused(
            body: String,
            field: String,
            reason: String,
        ) = u
            .reserve(body)
            .andExpect(status().isUnprocessableContent)
            .andExpect(jsonPath("$.code").value("REP_BUDGET_RESERVATION_CELL_INVALID"))
            .andExpect(jsonPath("$.params.field").value(field))
            .andExpect(jsonPath("$.params.reason").value(reason))
        refused(body(c.account(SALES)), "accountId", "NOT_DEBIT_SIDE")
        refused(body(c.account(EXPENSE), costCenter = inactive), "costCenterId", "INACTIVE")
        refused(body(c.account(EXPENSE), costCenter = UUID.randomUUID()), "costCenterId", "NOT_FOUND")
        val header =
            TestTenants
                .query(
                    c.tenant,
                    "SELECT id FROM account WHERE role <> 'POSTING' ORDER BY code LIMIT 1",
                ).single()["id"] as UUID
        refused(body(header), "accountId", "NOT_POSTING")
        refused(body(other.account(EXPENSE)), "accountId", "NOT_FOUND")
        u
            .reserve(body(c.account(EXPENSE), year = 2028))
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("REP_BUDGET_NO_VERSION_IN_FORCE"))
            .andExpect(jsonPath("$.params.year").value(2028))
        u
            .reserve(body(c.account(EXPENSE), year = 2000))
            .andExpect(status().isUnprocessableContent)
            .andExpect(jsonPath("$.code").value("REP_BUDGET_YEAR_INVALID"))
        // A document that does not exist, or is another company's, is not found.
        u
            .reserve(body(c.account(EXPENSE), document = "PURCHASE_ORDER" to UUID.randomUUID()))
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"))
        assertEquals(0L, c.audits("budget_reservation.create"))
    }

    @Test
    fun `TC-REP-042-06 invalid body, permission and replay`() {
        val c = Company()
        c.force(EXPENSE to 1_000_000)
        val u = c.person(*maker).client
        val expense = c.account(EXPENSE)
        u.reserve(body(expense, amount = 0)).andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        u
            .reserve(body(expense).replace(",\"reference\":\"R-1\"", ""))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.fieldErrors[0].field").value("reference"))
        u
            .reserve(body(expense).dropLast(1) + ",\"document\":{\"type\":\"PURCHASE_ORDER\"}}")
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.fieldErrors[0].field").value("document.id"))
        u
            .reserve(body(expense).dropLast(1) + ",\"oops\":1}")
            .andExpect(status().isBadRequest)
        u.reserve(body(expense, month = 13)).andExpect(status().isBadRequest)
        u.reserve(body(expense, reference = "x".repeat(81))).andExpect(status().isBadRequest)
        c
            .person(*reader)
            .client
            .reserve(body(expense))
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.params.permission").value("budget_reservation.create"))
        val key = UUID.randomUUID().toString()
        val first = u.reserve(body(expense, reference = "K-1"), key).andExpect(status().isCreated).read<String>("$.id")
        assertEquals(first, u.reserve(body(expense, reference = "K-1"), key).andExpect(status().isCreated).read<String>("$.id"))
        u
            .reserve(body(expense, reference = "K-2"), key)
            .andExpect(status().isUnprocessableContent)
            .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"))
        u.post(RESERVATIONS, body(expense, reference = "K-3"), emptyMap()).andExpect(status().isBadRequest)
        assertEquals(1L, c.audits("budget_reservation.create"), "a replay audits nothing more")
    }

    @Test
    fun `TC-REP-042-07 the floor sees a reservation`() {
        val c = Company()
        c.force(SALARIES to 100_000)
        c.post("2026-03-05", SALARIES, CASH, 40_000)
        val accountant = c.person(*maker)
        accountant.client.reserved(body(c.account(SALARIES), month = 3, amount = 30_000))
        val preparer = c.person("budget.read", "budget.prepare")
        val approving = c.person(*approver)
        val draft = c.create(preparer, reason = "Bajar marzo")
        val march = MutableList(12) { 100_000L }.also { it[2] = 60_000 }
        preparer.client.put(linesPath(draft), "{\"lines\":[${c.line(SALARIES, march.sum(), march)}]}", etag(c.version(draft))).ok()
        preparer.client.post("$PATH/$draft/submit", null, mapOf("If-Match" to etag(c.version(draft)))).ok()
        val attempt = { approving.client.post("$PATH/$draft/approve", null, mapOf("If-Match" to etag(c.version(draft)))) }
        attempt()
            .andExpect(status().isUnprocessableContent)
            .andExpect(jsonPath("$.code").value("REP_BUDGET_BELOW_FLOOR"))
            .andExpect(jsonPath("$.params.month").value(3))
            .andExpect(jsonPath("$.params.floor").value(70_000))
            .andExpect(jsonPath("$.params.amount").value(60_000))
        // Released, the reservation no longer counts: the floor is the Real alone.
        val id = UUID.fromString(TestTenants.query(c.tenant, "SELECT id FROM budget_reservation").single()["id"].toString())
        accountant.client.release(id).ok()
        attempt().ok()
    }

    // ---- UC-REP-041 -----------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-REP-041-02 and TC-REP-041-03 visibility, default order and a tie`() {
        val c = Company()
        c.force(EXPENSE to 1_000_000)
        val expense = c.account(EXPENSE)
        val a = c.person(*maker)
        val b = c.person(*maker)
        val boss = c.person(*reader)
        val first = a.client.reserved(body(expense, reference = "A-1"))
        val second = a.client.reserved(body(expense, reference = "A-2"))
        val third = b.client.reserved(body(expense, reference = "B-1"))
        val all = boss.client.get(RESERVATIONS).andExpect(status().isOk)
        val ids = all.read<List<String>>("$.items[*].id")
        assertEquals(setOf(first, second, third).map { it.toString() }.toSet(), ids.toSet())
        // One instant, so the id breaks the tie, newest first.
        assertEquals(ids.sortedDescending(), ids)
        assertFalse(all.read<Boolean>("$.page.hasNext"))
        val own =
            a.client
                .get(RESERVATIONS)
                .andExpect(status().isOk)
                .read<List<String>>("$.items[*].id")
        assertEquals(setOf(first, second).map { it.toString() }.toSet(), own.toSet())
        assertEquals(
            listOf("A-1", "A-2", "B-1"),
            boss.client.get(RESERVATIONS, "sort" to "reference").read<List<String>>("$.items[*].reference"),
        )
        assertEquals(
            listOf("B-1", "A-2", "A-1"),
            boss.client.get(RESERVATIONS, "sort" to "-reference").read<List<String>>("$.items[*].reference"),
        )
        val page = boss.client.get(RESERVATIONS, "size" to "2").andExpect(status().isOk)
        assertEquals(2, page.read<List<Any>>("$.items").size)
        assertTrue(page.read<Boolean>("$.page.hasNext"))
        assertEquals(
            1,
            boss.client
                .get(RESERVATIONS, "year" to "2026", "month" to "3", "size" to "2", "page" to "2")
                .read<List<Any>>("$.items")
                .size,
        )
        assertEquals(
            0,
            boss.client
                .get(RESERVATIONS, "year" to "2025")
                .read<List<Any>>("$.items")
                .size,
        )
    }

    @Test
    fun `TC-REP-041-04 invalid sort and filters, no permission`() {
        val c = Company()
        val boss = c.person(*reader).client
        boss.get(RESERVATIONS, "sort" to "oops").andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("SORT_FIELD_INVALID"))
        boss.get(RESERVATIONS, "size" to "201").andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("PAGE_SIZE_INVALID"))
        for ((param, value) in listOf("status" to "OTRO", "month" to "13", "documentType" to "OTRO", "documentId" to "x", "year" to "26")) {
            boss
                .get(RESERVATIONS, param to value)
                .andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.code").value("QUERY_PARAM_INVALID"))
                .andExpect(jsonPath("$.params.param").value(param))
        }
        c
            .person("journal.read")
            .client
            .get(RESERVATIONS)
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.params.permission").value("budget.read"))
    }

    @Test
    fun `TC-REP-041-05 and TC-REP-043-03 tenant isolation`() {
        val c = Company()
        c.force(EXPENSE to 1_000_000)
        val other = Company()
        other.force(EXPENSE to 1_000_000)
        val theirs = other.person(*maker).client.reserved(body(other.account(EXPENSE)))
        val boss = c.person(*reader, "budget.approve").client
        assertEquals(0, boss.get(RESERVATIONS).read<List<Any>>("$.items").size)
        boss.release(theirs).andExpect(status().isNotFound).andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"))
        boss.release(UUID.randomUUID()).andExpect(status().isNotFound)
    }

    // ---- UC-REP-043 -------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-REP-043-01 release by its creator and by an approver, not by another accountant`() {
        val c = Company()
        c.force(EXPENSE to 1_000_000)
        val expense = c.account(EXPENSE)
        val creator = c.person(*maker)
        val other = c.person(*maker)
        val boss = c.person(*approver)
        val first = creator.client.reserved(body(expense, reference = "A-1", amount = 100_000))
        val second = creator.client.reserved(body(expense, reference = "A-2", amount = 50_000))
        val reads = c.person("budget_availability.read").client
        assertEquals(150_000L, reads.available(3, cellOf(expense)).item().num("committed"))
        other
            .client
            .release(first)
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.code").value("AUTH_FORBIDDEN"))
            .andExpect(jsonPath("$.params.permission").value("budget.approve"))
        creator.client.release(first, version = null).andExpect(status().isPreconditionRequired)
        creator.client.release(first, version = 7).andExpect(status().isPreconditionFailed)
        val released =
            creator.client
                .release(first)
                .andExpect(status().isOk)
                .andExpect(header().string("ETag", "\"2\""))
        assertEquals("LIBERADA", released.read<String>("$.status"))
        assertEquals(0, released.read<Number>("$.counted").toLong().toInt())
        assertNotNull(released.read<String>("$.releasedAt"))
        creator
            .client
            .release(first, version = 2)
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("REP_BUDGET_RESERVATION_NOT_OPEN"))
            .andExpect(jsonPath("$.params.status").value("LIBERADA"))
        assertEquals(50_000L, reads.available(3, cellOf(expense)).item().num("committed"), "Comprometido falls back")
        boss.client
            .release(second)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.releasedBy.id").value(boss.id.toString()))
        assertEquals(0L, reads.available(3, cellOf(expense)).item().num("committed"))
        assertEquals(2L, c.audits("budget_reservation.release"))
    }

    @Test
    fun `TC-REP-043-02 the database keeps it`() {
        val c = Company()
        c.force(EXPENSE to 1_000_000)
        val u = c.person(*maker)
        val id = u.client.reserved(body(c.account(EXPENSE)))

        fun refused(sql: String) = assertNotNull(c.attempt(sql), sql)
        refused("UPDATE budget_reservation SET amount = 1 WHERE id = '$id'")
        refused("DELETE FROM budget_reservation WHERE id = '$id'")
        refused("TRUNCATE budget_reservation")
        refused(
            "UPDATE budget_reservation SET status = 'LIBERADA', released_by = '${UUID.randomUUID()}', released_at = now(), version = 2 WHERE id = '$id'",
        )
        refused(
            "UPDATE budget_reservation SET status = 'LIBERADA', released_by = '${u.id}', released_at = now(), version = 3 WHERE id = '$id'",
        )
        refused(
            "UPDATE budget_reservation SET status = 'LIBERADA', released_by = '${u.id}', released_at = now(), version = 2, amount = 5 WHERE id = '$id'",
        )
        assertNull(
            c.attempt(
                "UPDATE budget_reservation SET status = 'LIBERADA', released_by = '${u.id}', released_at = now(), version = 2 WHERE id = '$id'",
            ),
        )
        u.client.release(id, version = 1).andExpect(status().isOk)
        refused("UPDATE budget_reservation SET status = 'PENDIENTE', released_by = NULL, released_at = NULL, version = 3 WHERE id = '$id'")
        refused("UPDATE budget_reservation SET reference = 'otra' WHERE id = '$id'")
        refused(
            "INSERT INTO budget_reservation (tenant_id, fiscal_year, month, account_id, amount, reference, status, created_by) VALUES " +
                "('${c.tenant}', 2026, 3, '${c.account(EXPENSE)}', 100, 'X', 'LIBERADA', '${u.id}')",
        )
    }

    // ---- the documents settle a reservation ----------------------------------------------------------------------------------

    private fun company() = Purchases { tenant, permissions -> signedIn(tenant, *permissions) }

    @Test
    fun `TC-REP-042-02 and TC-REP-040-03 an invoice settles a reservation and its void brings it back`() {
        val c = company()
        val expense = c.accounts.getValue(Purchases.EXPENSE)
        BudgetSeed.approvedCells(c.tenant, 2026, mapOf(BudgetSeed.Cell(expense) to BudgetSeed.flat(1_000_000)))
        val u = signedIn(c.tenant, "budget.read", "budget_reservation.create", "budget_availability.read")
        val invoice = c.record(listOf(c.expense(448_000)), LocalDate.of(2026, 11, 5))
        val base = c.bases(invoice).getValue("GASTO")
        val doc = "SUPPLIER_INVOICE" to UUID.fromString(invoice)
        val extra = listOf("documentType" to doc.first, "documentId" to doc.second.toString())
        // A reservation that names a posted invoice is settled at once: it counts nothing.
        val id = UUID.fromString(created(u.reserve(body(expense, month = 11, amount = 150_000, document = doc))).read<String>("$.id"))
        val listed = u.get(RESERVATIONS).andExpect(status().isOk).read<Map<String, Any?>>("$.items[0]")
        assertEquals(true, listed["settled"])
        assertEquals(0L, listed.num("counted"))
        assertEquals(c.stored(invoice)["number"], (listed["document"] as Map<*, *>)["number"])
        val posted = u.available(11, cellOf(expense, 600_000), extra = extra).item()
        assertEquals(
            listOf(base, 0L, 0L),
            listOf("actual", "committed", "counted").map { posted.num(it) },
            "the Real holds the invoice, Comprometido does not",
        )
        // Its void: the Real nets to nothing and the reservation counts again, until a person releases it.
        c.void(invoice)
        val voided = u.get(RESERVATIONS).read<Map<String, Any?>>("$.items[0]")
        assertEquals(false, voided["settled"])
        assertEquals(150_000L, voided.num("counted"))
        val after = u.available(11, cellOf(expense, 600_000), extra = extra).item()
        assertEquals(listOf(0L, 150_000L, 600_000L), listOf("actual", "committed", "counted").map { after.num(it) })
        assertEquals(150_000L, u.available(11, cellOf(expense)).item().num("committed"))
        u.release(id).ok()
        assertEquals(0L, u.available(11, cellOf(expense), extra = extra).item().num("committed"))
    }

    private fun Purchases.order(status: String): UUID {
        val id = UUID.randomUUID()
        val round = UUID.randomUUID()
        val number = "OC-2026-" + "%06d".format((System.nanoTime() % 900_000) + 1)
        val statements =
            mutableListOf(
                "ALTER TABLE purchase_order DISABLE TRIGGER USER",
                "ALTER TABLE approval_round DISABLE TRIGGER USER",
            )
        if (status != "BORRADOR") {
            statements +=
                "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at, step_count) VALUES ('$round', " +
                "'$tenant', 'PURCHASE_ORDER', '$id', 1, now(), 1)"
        }
        statements +=
            "INSERT INTO purchase_order (id, tenant_id, number, order_date, required_date, supplier_id, branch_id, status, total, " +
            "line_count, current_round_id, created_by) VALUES ('$id', '$tenant', '$number', '2026-11-02', '2026-11-30', '$supplier', " +
            "'$branch', '$status', 500000, 1, ${if (status == "BORRADOR") "NULL" else "'$round'"}, '${UUID.randomUUID()}')"
        statements += "ALTER TABLE purchase_order ENABLE TRIGGER USER"
        statements += "ALTER TABLE approval_round ENABLE TRIGGER USER"
        owner(*statements.toTypedArray())
        return id
    }

    @Test
    fun `TC-REP-042-03 and TC-REP-040-02 an order's reservation`() {
        val c = company()
        val expense = c.accounts.getValue(Purchases.EXPENSE)
        BudgetSeed.approvedCells(c.tenant, 2026, mapOf(BudgetSeed.Cell(expense) to BudgetSeed.flat(1_000_000)))
        val u = signedIn(c.tenant, "budget.read", "budget_reservation.create", "budget_availability.read")
        val open = c.order("BORRADOR")
        val billed = c.order("FACTURADA")
        val a =
            UUID.fromString(
                created(
                    u.reserve(
                        body(
                            expense,
                            month = 11,
                            amount = 500_000,
                            reference = "OC-A",
                            document =
                                "PURCHASE_ORDER" to open,
                        ),
                    ),
                ).read("$.id"),
            )
        val b = created(u.reserve(body(expense, month = 11, amount = 200_000, reference = "OC-B", document = "PURCHASE_ORDER" to billed)))
        assertEquals(true, b.read<Boolean>("$.settled"), "a FACTURADA order settles its reservation")
        assertEquals(0L, b.read<Number>("$.counted").toLong())
        val rows = u.get(RESERVATIONS).read<List<Map<String, Any?>>>("$.items").associateBy { it["reference"] }
        assertEquals(500_000L, rows.getValue("OC-A").num("counted"))
        assertEquals(false, rows.getValue("OC-A")["settled"])
        assertTrue(((rows.getValue("OC-A")["document"] as Map<*, *>)["number"] as String).startsWith("OC-2026-"))
        // Comprometido is the open order's alone; with that order named, its own reservation leaves and its amount is asked beside.
        assertEquals(500_000L, u.available(11, cellOf(expense)).item().num("committed"))
        val own =
            u
                .available(
                    11,
                    cellOf(expense, 500_000),
                    extra =
                        listOf(
                            "documentType" to "PURCHASE_ORDER",
                            "documentId" to open.toString(),
                        ),
                ).item()
        assertEquals(listOf(0L, 500_000L), listOf("committed", "counted").map { own.num(it) })
        assertEquals(500_000L, own.num("availableAfter"))
        u.release(a).ok()
    }

    /** An approved level-1 order of [units] of one GASTO line at [price] (IVA included each), through purchasing's API; its id. */
    private fun Purchases.approvedOrder(
        units: Long,
        price: Long,
    ): String {
        val buyer = signedIn(tenant, "purchase_order.read", "purchase_order.create")
        val reviewer = signedIn(tenant, "purchase_order.read", "purchase_order.review")
        val line =
            """{"kind":"GASTO","description":"Servicio","accountId":"${accounts.getValue(Purchases.EXPENSE)}",""" +
                """"quantity":${units * 1000},"unitPrice":$price}"""
        val id =
            buyer
                .post(
                    "/api/v1/purchase-orders",
                    """{"orderDate":"2026-11-02","requiredDate":"2026-11-30","supplierId":"$supplier","branchId":"$branch",""" +
                        """"quoteReference":"COT-1","lines":[$line]}""",
                    mapOf("Idempotency-Key" to UUID.randomUUID().toString()),
                ).andExpect(status().isCreated)
                .read<String>("$.id")

        fun version() = "\"" + buyer.get("/api/v1/purchase-orders/$id").read<Number>("$.version") + "\""
        buyer.post("/api/v1/purchase-orders/$id/submit", null, mapOf("If-Match" to version())).andExpect(status().isOk)
        reviewer.post("/api/v1/purchase-orders/$id/review", null, mapOf("If-Match" to version())).andExpect(status().isOk)
        assertEquals("APROBADA", buyer.get("/api/v1/purchase-orders/$id").read<String>("$.status"))
        return id
    }

    /** An invoice of one unit of [order]'s line 1 at [price], recorded on [date] through purchasing's API; its id. */
    private fun Purchases.billing(
        order: String,
        price: Long,
        date: String,
    ): String =
        accountant
            .post(
                "/api/v1/supplier-invoices",
                """{"supplierId":"$supplier","dteType":"FACT","dteSeries":"A","dteNumber":"${Purchases.dte()}","invoiceDate":"$date",""" +
                    """"branchId":"$branch","vatCredit":true,"purchaseOrderId":"$order","lines":[{"kind":"GASTO","orderLineNo":1,""" +
                    """"description":"Servicio","accountId":"${accounts.getValue(
                        Purchases.EXPENSE,
                    )}","quantity":1000,"unitPrice":$price}]}""",
                mapOf("Idempotency-Key" to UUID.randomUUID().toString()),
            ).andExpect(status().isCreated)
            .read("$.id")

    @Test
    fun `TC-REP-042-03 an order's reservation counts its amount less the base its invoices billed, and settles when FACTURADA`() {
        val c = company()
        val expense = c.accounts.getValue(Purchases.EXPENSE)
        BudgetSeed.approvedCells(c.tenant, 2026, mapOf(BudgetSeed.Cell(expense) to BudgetSeed.flat(1_000_000)))
        val u = signedIn(c.tenant, "budget.read", "budget_reservation.create", "budget_availability.read")
        val order = c.approvedOrder(units = 2, price = 11_200)
        u.reserved(body(expense, month = 11, amount = 20_000, reference = "OC-1", document = "PURCHASE_ORDER" to UUID.fromString(order)))

        fun counted(): Pair<Boolean, Long> =
            u.get(RESERVATIONS).read<Map<String, Any?>>("$.items[0]").let {
                it["settled"] as Boolean to
                    it.num("counted")
            }
        assertEquals(false to 20_000L, counted())
        val first = c.billing(order, 11_200, "2026-11-10")
        assertEquals(c.bases(first).getValue("GASTO"), 10_000L)
        assertEquals(false to 10_000L, counted(), "the invoice moved its base to the Real")
        val cell = u.available(11, cellOf(expense)).item()
        assertEquals(listOf(10_000L, 10_000L), listOf("actual", "committed").map { cell.num(it) })
        // The second invoice bills the rest: purchasing sets the order FACTURADA and the reservation is settled.
        c.billing(order, 11_200, "2026-11-11")
        assertEquals(
            "FACTURADA",
            TestTenants.query(c.tenant, "SELECT status FROM purchase_order WHERE id = ?::uuid", order).single()["status"],
        )
        assertEquals(true to 0L, counted())
        assertEquals(0L, u.available(11, cellOf(expense)).item().num("committed"))
    }

    @Test
    fun `TC-REP-042-03 two reservations on one order share its invoiced base once, whichever page the list shows`() {
        val c = company()
        val expense = c.accounts.getValue(Purchases.EXPENSE)
        BudgetSeed.approvedCells(c.tenant, 2026, mapOf(BudgetSeed.Cell(expense) to BudgetSeed.flat(1_000_000)))
        val u = signedIn(c.tenant, "budget.read", "budget_reservation.create", "budget_availability.read")
        val order = c.approvedOrder(units = 2, price = 11_200)
        val document = "PURCHASE_ORDER" to UUID.fromString(order)
        u.reserved(body(expense, month = 11, amount = 20_000, reference = "OC-1", document = document))
        u.reserved(body(expense, month = 11, amount = 30_000, reference = "OC-2", document = document))
        c.billing(order, 11_200, "2026-11-10")
        // The invoice moved 10 000 to the Real: it comes off the older reservation only, once.
        val all = u.get(RESERVATIONS).read<List<Map<String, Any?>>>("$.items").associate { it["reference"] to it.num("counted") }
        assertEquals(mapOf<Any?, Long>("OC-1" to 10_000L, "OC-2" to 30_000L), all)
        // The page of the newer reservation alone (the list's newest first) answers the same figure.
        val page = u.get("$RESERVATIONS?size=1").read<List<Map<String, Any?>>>("$.items")
        assertEquals(listOf("OC-2"), page.map { it["reference"] })
        assertEquals(30_000L, page.single().num("counted"))
        assertEquals(40_000L, u.available(11, cellOf(expense)).item().num("committed"))
    }

    @Test
    fun `TC-REP-042-09 reserve, post, void - available returns to what the reservation left, and to its start on release`() {
        val c = company()
        val expense = c.accounts.getValue(Purchases.EXPENSE)
        BudgetSeed.approvedCells(c.tenant, 2026, mapOf(BudgetSeed.Cell(expense) to BudgetSeed.flat(1_000_000)))
        val u = signedIn(c.tenant, "budget.read", "budget_reservation.create", "budget_availability.read")
        val order = c.approvedOrder(units = 2, price = 11_200)

        fun cell() =
            u.available(11, cellOf(expense)).item().let { listOf("actual", "committed", "available").map { field -> it.num(field) } }
        val start = cell()
        assertEquals(listOf(0L, 0L, 1_000_000L), start, "nothing reserved or posted: the whole month is available")
        val id =
            u.reserved(
                body(
                    expense,
                    month = 11,
                    amount = 20_000,
                    reference = "OC-1",
                    document =
                        "PURCHASE_ORDER" to UUID.fromString(order),
                ),
            )
        val reserved = cell()
        assertEquals(listOf(0L, 20_000L, 980_000L), reserved, "the reservation holds 20 000 as Comprometido")
        // The invoice moves 10 000 of the reservation to the Real: the money held is the same, so is what is available.
        val invoice = c.billing(order, 11_200, "2026-11-10")
        assertEquals(10_000L, c.bases(invoice).getValue("GASTO"))
        assertEquals(listOf(10_000L, 10_000L, 980_000L), cell(), "Real 10 000 and Comprometido 10 000: available unchanged")
        // Its void gives the 10 000 back to the reservation.
        c.void(invoice)
        assertEquals(reserved, cell(), "the void returns the figures to what the reservation left")
        u.release(id).ok()
        assertEquals(start, cell(), "released: the month is whole again")
    }

    @Test
    fun `TC-REP-040-09 an order's invoices come off the amount asked for its cell, once, and the void gives it back`() {
        val c = company()
        val expense = c.accounts.getValue(Purchases.EXPENSE)
        BudgetSeed.approvedCells(c.tenant, 2026, mapOf(BudgetSeed.Cell(expense) to BudgetSeed.flat(1_000_000)))
        val u = signedIn(c.tenant, "budget.read", "budget_availability.read")
        val order = c.approvedOrder(units = 2, price = 11_200)
        val named = listOf("documentType" to "PURCHASE_ORDER", "documentId" to order)

        fun counted(
            vararg amounts: Long,
            extra: List<Pair<String, String>> = named,
        ) = u.available(11, *amounts.map { cellOf(expense, it) }.toTypedArray(), extra = extra).let { r ->
            amounts.indices.map { r.item(it).num("counted") }
        }
        // Nothing invoiced yet: the whole amount counts.
        assertEquals(listOf(20_000L), counted(20_000))
        val invoice = c.billing(order, 11_200, "2026-11-10")
        assertEquals(10_000L, c.bases(invoice).getValue("GASTO"))
        // 10 000 of the base is in the Real: it comes off the amount, so the cell does not count it twice.
        assertEquals(listOf(10_000L), counted(20_000))
        val after = u.available(11, cellOf(expense, 20_000), extra = named).item()
        assertEquals(listOf(10_000L, 980_000L), listOf("actual", "availableAfter").map { after.num(it) })
        assertEquals(listOf(0L), counted(4_000), "never below 0")
        assertEquals(listOf(5_000L, 15_000L), counted(15_000, 15_000), "two asks of one cell share the invoiced base once, in order")
        assertEquals(listOf(20_000L), counted(20_000, extra = emptyList()), "no document named: the whole amount")
        // The void takes the invoice out of the Real: the whole amount counts again.
        c.void(invoice)
        assertEquals(listOf(20_000L), counted(20_000))
    }

    // ---- what counts, as a rule ---------------------------------------------------------------------------------------------------

    private fun row(
        amount: Long,
        document: BudgetDocumentRef? = null,
        status: ReservationStatus = ReservationStatus.PENDIENTE,
        cell: BudgetCell = BudgetCell(ACCOUNT, null, null),
    ) = ReservationRow(
        UUID.randomUUID(),
        2026,
        3,
        cell,
        amount,
        "R",
        document?.type,
        document?.id,
        status,
        UUID.randomUUID(),
        Instant.parse("2026-11-17T18:00:00Z"),
        null,
        null,
        1,
    )

    @Test
    fun `TC-REP-040-09 netOfInvoiced, the base of a cell comes off its asks once, in order, never below zero`() {
        val a = BudgetCell(ACCOUNT, null, null)
        val b = BudgetCell(ACCOUNT, UUID.randomUUID(), null)
        val net = BudgetAvailabilityService.Companion::netOfInvoiced
        assertEquals(listOf<Long?>(30_000L, null, 0L), net(listOf(a to 40_000L, a to null, b to 0L), mapOf(a to 10_000L)))
        assertEquals(listOf<Long?>(0L, 5_000L, 7_000L), net(listOf(a to 4_000L, a to 9_000L, b to 7_000L), mapOf(a to 8_000L)))
        assertEquals(listOf<Long?>(5L, null, 9L), net(listOf(a to 5L, null, b to 9L), emptyMap()), "a cell out of scope takes nothing")
    }

    @Test
    fun `TC-REP-041-01 and BR-REP-033 what counts, an order less the base its invoices debited to the cell, never below zero`() {
        val order = BudgetDocumentRef(BudgetDocumentType.PURCHASE_ORDER, UUID.randomUUID())
        val invoice = BudgetDocumentRef(BudgetDocumentType.SUPPLIER_INVOICE, UUID.randomUUID())
        val doc = BudgetDocument(order, "OC-2026-000001", BudgetDocumentState.NOT_POSTED)

        fun counted(
            r: ReservationRow,
            states: Map<BudgetDocumentRef, BudgetDocument>,
            billed: List<InvoicedBase> = emptyList(),
        ) = BudgetCommitments.decide(listOf(r), states, mapOf(order.id to billed)).getValue(r.id)

        assertEquals(500_000L, counted(row(500_000, order), mapOf(order to doc)).counted)
        assertEquals(
            300_000L,
            counted(row(500_000, order), mapOf(order to doc), listOf(InvoicedBase(ACCOUNT, null, null, 200_000))).counted,
        )
        assertEquals(
            0L,
            counted(row(500_000, order), mapOf(order to doc), listOf(InvoicedBase(ACCOUNT, null, null, 700_000))).counted,
            "never below 0",
        )
        assertEquals(
            500_000L,
            counted(
                row(500_000, order),
                mapOf(order to doc),
                listOf(InvoicedBase(UUID.randomUUID(), null, null, 200_000), InvoicedBase(ACCOUNT, UUID.randomUUID(), null, 9)),
            ).counted,
            "only the same cell",
        )
        val facturada = counted(row(500_000, order), mapOf(order to doc.copy(fullyInvoiced = true)))
        assertEquals(true, facturada.settled)
        assertEquals(0L, facturada.counted)
        assertEquals(0L, counted(row(500_000, order, ReservationStatus.LIBERADA), mapOf(order to doc)).counted)
        // Missing documents, and an invoice: posted settles, voided and not posted count.
        assertEquals(500_000L, counted(row(500_000, order), emptyMap()).counted)
        val posted = BudgetDocument(invoice, "F-1", BudgetDocumentState.POSTED)
        assertEquals(
            0L,
            BudgetCommitments
                .decide(listOf(row(9, invoice)), mapOf(invoice to posted), emptyMap())
                .values
                .single()
                .counted,
        )
        listOf(BudgetDocumentState.VOIDED, BudgetDocumentState.NOT_POSTED).forEach {
            assertEquals(
                9L,
                BudgetCommitments
                    .decide(
                        listOf(row(9, invoice)),
                        mapOf(invoice to posted.copy(state = it)),
                        emptyMap(),
                    ).values
                    .single()
                    .counted,
            )
        }
    }

    @Test
    fun `TC-REP-041-01 two reservations on one order and cell share the base its invoices billed once`() {
        val order = BudgetDocumentRef(BudgetDocumentType.PURCHASE_ORDER, UUID.randomUUID())
        val doc = BudgetDocument(order, "OC-2026-000001", BudgetDocumentState.NOT_POSTED)
        val a = row(500_000, order)
        val b = row(300_000, order)
        val counts =
            BudgetCommitments.decide(
                listOf(a, b),
                mapOf(order to doc),
                mapOf(order.id to listOf(InvoicedBase(ACCOUNT, null, null, 200_000))),
            )
        // The 200 000 the invoices moved to the Real leave the pair once, not once each: 800 000 less 200 000.
        assertEquals(600_000L, counts.values.sumOf { it.counted })
        // Billing more than the first covers: the rest comes off the next, and nothing goes below zero.
        val more =
            BudgetCommitments.decide(
                listOf(a, b),
                mapOf(order to doc),
                mapOf(order.id to listOf(InvoicedBase(ACCOUNT, null, null, 650_000))),
            )
        assertEquals(150_000L, more.values.sumOf { it.counted })
        assertEquals(true, more.values.all { it.counted >= 0 })
        // Another cell of the same order keeps its own base.
        val other = row(100_000, order, cell = BudgetCell(UUID.randomUUID(), null, null))
        val apart =
            BudgetCommitments.decide(
                listOf(a, other),
                mapOf(order to doc),
                mapOf(
                    order.id to listOf(InvoicedBase(ACCOUNT, null, null, 200_000)),
                ),
            )
        assertEquals(300_000L + 100_000L, apart.values.sumOf { it.counted })
    }

    private companion object {
        const val RESERVATIONS = "/api/v1/budget-reservations"
        const val AVAILABILITY = "/api/v1/budget-availability"
        const val EXECUTION = "/api/v1/reports/budget-execution"
        val ACCOUNT: UUID = UUID.randomUUID()
    }
}
