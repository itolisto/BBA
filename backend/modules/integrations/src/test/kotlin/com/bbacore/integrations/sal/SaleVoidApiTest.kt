package com.bbacore.integrations.sal

import com.bbacore.integrations.api.SimulatedMode
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Duration
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** UC-SAL-004: voiding a sale, its order (BR-SAL-012) and every answer of the certifier. */
class SaleVoidApiTest : SaleTestBase() {
    @Test
    fun `TC-SAL-004-02 void reverses everything (UC-INV-003)`() {
        val c = company()
        val stock = c.stockOf()
        val yesterday = c.today().minusDays(1)
        val id = c.issued(c.body(listOf(c.line(c.goods, 30_000), c.line(c.goods, 50_000), c.line(c.service)), date = yesterday))
        assertEquals(c.sale(id).read<Number>("$.total").toLong(), c.balance())
        certifier.reset()
        val answer = c.void(id).andExpect(status().isOk)
        assertEquals("ANULADA", answer.read("$.status"))
        assertEquals("ANULADO", answer.read("$.felStatus"))
        assertNotNull(answer.read<String>("$.fel.cancelledAt"))
        assertEquals(0, answer.read<Number>("$.balance").toInt())
        assertEquals("\"${answer.read<Number>("$.version")}\"", answer.andReturn().response.getHeader("ETag"))
        assertTrue(answer.read<String>("$.reversal.number").startsWith("RV-"))
        assertTrue(answer.read<String>("$.costReversal.number").startsWith("RV-"))
        c.entries(id).forEach { entry ->
            assertEquals("VOIDED", entry["status"])
            val reversal = c.query("SELECT id, entry_date FROM journal_entry WHERE id = ?", entry["reversed_by"]).single()
            assertEquals(yesterday, (reversal["entry_date"] as java.sql.Date).toLocalDate())
            val original = c.entryLines(entry["id"]).map { Triple(it["code"], it["debit"], it["credit"]) }
            assertEquals(
                original.map {
                    Triple(it.first, it.third, it.second)
                },
                c.entryLines(reversal["id"]).map { Triple(it["code"], it["debit"], it["credit"]) },
            )
        }
        val moves = c.movements(id)
        assertEquals(listOf("VENTA", "VENTA", "ANULACION_VENTA", "ANULACION_VENTA"), moves.map { it["kind"] })
        // The last exit returned first, each of its VENTA's quantity and value, dated today.
        assertEquals(moves[1]["quantity_out"], moves[2]["quantity_in"])
        assertEquals(moves[1]["value_out"], moves[2]["value_in"])
        assertEquals(moves[0]["value_out"], moves[3]["value_in"])
        assertTrue(moves.drop(2).all { (it["movement_date"] as java.sql.Date).toLocalDate() == c.today() })
        assertEquals(stock, c.stockOf())
        assertEquals(0, c.balance())
        assertEquals(1, certifier.cancelCalls.get())
        val kardex =
            signedIn(c.tenant, "product.read", "stock.read").get("/api/v1/products/${c.goods}/movements", "branchId" to c.b1.toString())
        assertEquals("ANULACION_VENTA", kardex.read<List<String>>("$.items[*].kind").first())
        assertEquals(c.sale(id).read<String>("$.number"), kardex.read<List<String?>>("$.items[*].documentNumber").first())
    }

    @Test
    fun `TC-SAL-004-03 the local checks come before the certifier`() {
        val c = company()
        mode(SimulatedMode.REJECT)
        val rejected = c.issued(c.body())
        mode(SimulatedMode.SUCCEED)
        val asked = c.issued(c.body())
        mode(SimulatedMode.UNREACHABLE)
        c.void(asked).andExpect(status().isOk).also { assertEquals("ANULACION_PENDIENTE", it.read<String>("$.felStatus")) }
        mode(SimulatedMode.SUCCEED)
        val closed = c.issued(c.body(listOf(c.line(c.service))))
        val late = c.issued(c.body(listOf(c.line(c.service))))
        val lateVersion = c.version(late)
        certifier.reset()
        val aj = c.counter("RV")
        listOf(rejected to "RECHAZADO", asked to "ANULACION_PENDIENTE").forEach { (id, fel) ->
            c.void(id).expectError(409, "SAL_STATUS_INVALID").also { assertEquals(fel, it.read<String>("$.params.felStatus")) }
        }
        c.closePeriod(c.today().year, c.today().monthValue)
        c.void(closed).expectError(409, "JRN_PERIOD_CLOSED")
        c.owner(
            "UPDATE accounting_period SET status = 'OPEN', closed_at = NULL, closed_by = NULL, version = version + 1 WHERE status = 'CLOSED'",
        )
        // Two months later: past the deadline (the last day of next month, a Draft parameter).
        val saleDate = c.today()
        val deadline = saleDate.plusMonths(1).withDayOfMonth(saleDate.plusMonths(1).lengthOfMonth())
        clock.advance(Duration.ofDays(62))
        val later = signedIn(c.tenant, SALE_READ, SALE_VOID)
        c
            .void(late, version = lateVersion, by = later)
            .expectError(422, "SAL_VOID_WINDOW_CLOSED")
            .also { assertEquals(deadline.toString(), it.read<String>("$.params.until")) }
        assertEquals(0, certifier.cancelCalls.get())
        assertEquals(aj, c.counter("RV", saleDate.year))
        assertEquals("CERTIFICADO", TestQuery.fel(c, late))
    }

    @Test
    fun `TC-SAL-004-04 the certifier refuses (E12)`() {
        val c = company()
        val id = c.issued(c.body())
        certifier.refuseCode = "5.3"
        mode(SimulatedMode.REFUSE_CANCEL)
        c.void(id).expectError(422, "SAL_FEL_CANCEL_REFUSED").also { assertEquals("5.3", it.read<String>("$.params.felCode")) }
        val sale = c.sale(id)
        assertEquals("CERTIFICADO", sale.read("$.felStatus"))
        assertEquals("5.3", sale.read("$.fel.cancelRefusalCode"))
        assertEquals(null, sale.read<String?>("$.voidReason"))
        assertEquals(listOf("POSTED", "POSTED"), c.entries(id).map { it["status"] })
        assertEquals(listOf("VENTA"), c.movements(id).map { it["kind"] })
        assertEquals("WARNING", auditEvents(c.tenant, "sale.void_request").single().severity)
        assertEquals("WARNING", auditEvents(c.tenant, "sale.void_refused").single().severity)
        // It can be asked again, and is cancelled this time.
        mode(SimulatedMode.SUCCEED)
        c.void(id).andExpect(status().isOk).also { assertEquals("ANULADO", it.read<String>("$.felStatus")) }
    }

    @Test
    fun `TC-SAL-004-05 unreachable, then the worker completes it (A2)`() {
        val c = company()
        val date = c.today().minusDays(1)
        val id = c.issued(c.body(date = date))
        mode(SimulatedMode.UNREACHABLE)
        c.void(id).andExpect(status().isOk).also { assertEquals("ANULACION_PENDIENTE", it.read<String>("$.felStatus")) }
        assertEquals("UNREACHABLE", c.outbox(id).single { it["action"] == "CANCEL" }["last_error"])
        val period = c.periods.getValue(date.year).getValue(date.monthValue)
        val version =
            c.closer
                .get(
                    "/api/v1/periods",
                    "year" to date.year.toString(),
                ).read<List<Number>>("$.items[?(@.id == '$period')].version")
                .single()
        c.closer.post("/api/v1/periods/$period/close", null, ifMatch(version)).expectError(409, "PER_DOCUMENTS_PENDING")
        c.void(id).expectError(409, "SAL_STATUS_INVALID")
        mode(SimulatedMode.SUCCEED)
        runWorkerFor(c)
        val sale = c.sale(id)
        assertEquals("ANULADA", sale.read("$.status"))
        assertEquals("ANULADO", sale.read("$.felStatus"))
        assertEquals(c.idOf(c.finance).toString(), sale.read("$.voidedBy.id"))
        c.entries(id).forEach { entry ->
            val reversal = c.query("SELECT entry_date FROM journal_entry WHERE id = ?", entry["reversed_by"]).single()
            assertEquals(date, (reversal["entry_date"] as java.sql.Date).toLocalDate())
        }
        val void = auditEvents(c.tenant, "sale.void").single()
        assertEquals("CRITICAL", void.severity)
        assertEquals("SYSTEM", void.actorType)
    }

    @Test
    fun `TC-SAL-004-06 a pending sale - resolved by find, or refused (A3, E4)`() {
        val c = company()
        mode(SimulatedMode.TIMEOUT_AFTER_SUCCESS)
        val p1 = c.issued(c.body())
        val pendingVersion = c.version(p1)
        mode(SimulatedMode.UNREACHABLE)
        val p2 = c.issued(c.body())
        mode(SimulatedMode.SUCCEED)
        c.void(p1, version = pendingVersion).andExpect(status().isOk).also { assertEquals("ANULADO", it.read<String>("$.felStatus")) }
        assertEquals(1, auditEvents(c.tenant, "sale.certify").size)
        assertEquals(1, auditEvents(c.tenant, "sale.void").size)
        c.void(p2).expectError(409, "SAL_FEL_PENDING")
        assertEquals("PENDIENTE", c.felStatus(p2))
        val row = c.outbox(p2).single()
        assertEquals(null, row["done_at"])
        assertEquals(null, row["claimed_until"])
    }

    @Test
    fun `TC-SAL-004-07 body, versions, key, audit`() {
        val c = company()
        val id = c.issued(c.body())
        assertEquals(2L, c.version(id))

        fun post(
            body: String,
            headers: Map<String, String> = ifMatch(2) + key(),
        ): ResultActions = c.finance.post("$SALES/$id/void", body, headers)
        post("""{}""").expectError(400, "VALIDATION_FAILED").also { assertEquals(setOf("reason" to "REQUIRED"), it.fieldErrors()) }
        post("""{"reason":"   "}""").also { assertEquals(setOf("reason" to "REQUIRED"), it.fieldErrors()) }
        post("""{"reason":"${"x".repeat(501)}"}""").also { assertEquals(setOf("reason" to "TOO_LONG"), it.fieldErrors()) }
        post("""{"reason":"Error","foo":1}""").also { assertEquals(setOf("foo" to "UNKNOWN_FIELD"), it.fieldErrors()) }
        post("""{"reason":"Error"}""", ifMatch(1) + key())
            .expectError(412, "VERSION_CONFLICT")
            .also { assertEquals(2, it.read<Number>("$.params.current").toInt()) }
        post("""{"reason":"Error"}""", key()).expectError(428, "VERSION_REQUIRED")
        post("""{"reason":"Error"}""", ifMatch(2)).expectError(400, "VALIDATION_FAILED")
        certifier.reset()
        val k = key()
        val first = post("""{"reason":"Se facturó al cliente equivocado"}""", ifMatch(2) + k).andExpect(status().isOk)
        assertEquals("ANULADO", first.read("$.felStatus"))
        val replay = post("""{"reason":"Se facturó al cliente equivocado"}""", ifMatch(2) + k).andExpect(status().isOk)
        assertEquals("ANULACION_PENDIENTE", replay.read("$.felStatus")) // E11: the stored answer of step 4
        assertEquals(1, certifier.cancelCalls.get())
        assertEquals(
            2,
            c
                .query("SELECT count(*) AS n FROM journal_entry WHERE origin = 'REVERSAL'")
                .single()["n"]
                .toString()
                .toInt(),
        )
        val request = auditEvents(c.tenant, "sale.void_request").single()
        assertEquals("WARNING", request.severity)
        assertTrue(request.after!!.contains("Se facturó al cliente equivocado"))
        val void = auditEvents(c.tenant, "sale.void").single()
        assertEquals("CRITICAL", void.severity)
        assertTrue(void.after!!.contains("RV-"))
        assertTrue(void.after!!.contains(first.read<String>("$.number")))
        assertEquals(2, auditEvents(c.tenant, "journal_entry.void").size)
    }

    @Test
    fun `TC-SAL-004-08 tenant isolation and no permission`() {
        val c = company()
        val id = c.issued(c.body())
        val other = company()
        other.void(id, version = 2).expectError(404, "RESOURCE_NOT_FOUND")
        c.void(id, version = 2, by = c.seller).expectError(403, "AUTH_FORBIDDEN").also {
            assertEquals("sale.void", it.read<String>("$.params.permission"))
        }
        c.void(id, version = 2, by = c.accountant).expectError(403, "AUTH_FORBIDDEN")
        assertEquals("CERTIFICADO", c.felStatus(id))
    }

    @Test
    fun `TC-SAL-004-09 two voids at once, a void and a stock movement at once`() {
        val c = company()
        val id = c.issued(c.body(listOf(c.line(c.service))))
        certifier.reset()
        val second = signedIn(c.tenant, SALE_READ, SALE_VOID)
        val results = concurrently({ c.void(id, version = 2) }, { c.void(id, version = 2, by = second) })
        assertEquals(listOf(200), results.filter { it == 200 })
        assertTrue(results.all { it in setOf(200, 409, 412) }, "$results")
        assertEquals(1, certifier.cancelCalls.get())

        // A void returning stock and a transfer taking it out of the same branch, at once: both succeed, in some order.
        val stock = c.stockOf()
        val sale = c.issued(c.body(listOf(c.line(c.goods, 10_000))))
        val requester = signedIn(c.tenant, "product.read", "stock.read", "stock_transfer.read", "stock_transfer.create")
        val manager = signedIn(c.tenant, "product.read", "stock.read", "stock_transfer.read", "stock_transfer.approve")
        val transfer =
            requester
                .post(
                    "/api/v1/stock-transfers",
                    """{"originBranchId":"${c.b1}","destinationBranchId":"${c.b2}","productId":"${c.goods}","quantity":20000}""",
                    key(),
                ).andExpect(status().isCreated)
                .read<String>("$.id")
        val transferVersion = manager.get("/api/v1/stock-transfers").read<List<Int>>("$.items[?(@.id == '$transfer')].version").single()
        val both =
            concurrently(
                { c.void(sale, version = 2) },
                { manager.post("/api/v1/stock-transfers/$transfer/approve", null, ifMatch(transferVersion)) },
            )
        assertEquals(listOf(200, 200), both)
        assertEquals(stock.first - 20_000, c.stockOf().first)
    }

    @Test
    fun `a cancellation that timed out after success is found cancelled by the worker, never cancelled twice (A2)`() {
        val c = company()
        val id = c.issued(c.body())
        mode(SimulatedMode.TIMEOUT_AFTER_SUCCESS)
        c.void(id).andExpect(status().isOk).also { assertEquals("ANULACION_PENDIENTE", it.read<String>("$.felStatus")) }
        assertEquals("TIMEOUT", c.outbox(id).single { it["action"] == "CANCEL" }["last_error"])
        mode(SimulatedMode.SUCCEED)
        certifier.reset()
        runWorkerFor(c)
        assertEquals("ANULADO", c.felStatus(id))
        assertEquals(1, certifier.findCalls.get())
        assertEquals(0, certifier.cancelCalls.get())
    }

    @Test
    fun `a reversal refused after the certifier cancelled stays pending and is completed later (E14, RECORD_FAILED)`() {
        val c = company()
        val id = c.issued(c.body())
        mode(SimulatedMode.UNREACHABLE)
        c.void(id).andExpect(status().isOk)
        // The period closed by the owner meanwhile (the close itself is refused while the void is pending, BR-PER-005).
        c.closePeriod(c.today().year, c.today().monthValue)
        mode(SimulatedMode.SUCCEED)
        certifier.reset()
        runWorkerFor(c)
        assertEquals("ANULACION_PENDIENTE", c.felStatus(id))
        assertEquals("RECORD_FAILED", c.outbox(id).single { it["action"] == "CANCEL" }["last_error"])
        assertEquals(1, certifier.cancelCalls.get())
        assertEquals(listOf("POSTED", "POSTED"), c.entries(id).map { it["status"] })
        c.owner(
            "UPDATE accounting_period SET status = 'OPEN', closed_at = NULL, closed_by = NULL, version = version + 1 WHERE status = 'CLOSED'",
        )
        runWorkerFor(c)
        assertEquals("ANULADO", c.felStatus(id))
        assertEquals(1, certifier.cancelCalls.get()) // the DTE was cancelled once: find answered it
        assertEquals(1, certifier.findCalls.get())
        assertEquals(listOf("VOIDED", "VOIDED"), c.entries(id).map { it["status"] })
    }

    // ---- BR-APR-007: whoever issued the sale cannot void it -------------------------------------------------------------

    @Test
    fun `TC-SAL-004-10 the issuer cannot void it, before any certifier call`() {
        val c = company()
        // One person who issues and voids (as ADMIN does).
        val both = signedIn(c.tenant, SALE_READ, SALE_CREATE, SALE_VOID, "stock_cost.read", "journal.read", "bank.read")
        val certified = c.issue(by = both).andExpect(status().isCreated).read<String>("$.id")
        // A pending sale whose DTE the certifier holds: A3's find would certify it, so a find would show.
        mode(SimulatedMode.TIMEOUT_AFTER_SUCCESS)
        val pending = c.issue(by = both).andExpect(status().isCreated).read<String>("$.id")
        mode(SimulatedMode.SUCCEED)
        assertEquals("PENDIENTE", TestQuery.fel(c, pending))
        val versions = listOf(certified, pending).associateWith { c.version(it) }
        certifier.reset()

        for (id in listOf(certified, pending)) {
            c
                .void(id, by = both)
                .expectError(422, "JRN_VOID_BY_AUTHOR")
                .andExpect(jsonPath("$.params.document").value("SALE"))
        }
        assertEquals(0, certifier.findCalls.get(), "no find for the pending sale (A3 comes after E15)")
        assertEquals(0, certifier.cancelCalls.get())
        assertEquals("CERTIFICADO", TestQuery.fel(c, certified))
        assertEquals("PENDIENTE", TestQuery.fel(c, pending))
        assertEquals(versions, listOf(certified, pending).associateWith { c.version(it) })
        assertTrue(c.outbox(certified).none { it["action"] == "CANCEL" })
        assertTrue(auditEvents(c.tenant, "sale.void_request").isEmpty())

        // Another person with sale.void voids it.
        c.void(certified).andExpect(status().isOk).also { assertEquals("ANULADO", it.read<String>("$.felStatus")) }
    }

    @Test
    fun `TC-SAL-004-11 the database refuses the issuer's void request`() {
        val c = company()
        val id = c.issued(c.body())

        fun request(voider: String) =
            TestTenants.ownerAttempt(
                c.tenant,
                "UPDATE sale SET fel_status = 'ANULACION_PENDIENTE', void_reason = 'x', void_requested_at = now(), " +
                    "void_requested_by = $voider, updated_at = now(), updated_by = $voider, version = version + 1 WHERE id = '$id'",
            )

        val refused = request("created_by")
        assertTrue(refused?.contains("whoever issued a sale cannot void it (BR-APR-007)") == true, refused)
        assertEquals(null, request("gen_random_uuid()"), "another person's identical request passes the guard")
        assertEquals("CERTIFICADO", TestQuery.fel(c, id))
    }

    /** Runs [actions] at once and answers their HTTP statuses, in order. */
    private fun concurrently(vararg actions: () -> ResultActions): List<Int> {
        val pool = Executors.newFixedThreadPool(actions.size)
        val start = CountDownLatch(1)
        try {
            val futures =
                actions.map { action ->
                    pool.submit<Int> {
                        start.await()
                        action().andReturn().response.status
                    }
                }
            start.countDown()
            return futures.map { it.get(30, TimeUnit.SECONDS) }
        } finally {
            pool.shutdownNow()
        }
    }
}

/** Reads as the owner, for a sale whose company's clients may hold an expired token after a clock move. */
internal object TestQuery {
    fun fel(
        c: SalesCompany,
        id: String,
    ): String = c.query("SELECT fel_status FROM sale WHERE id = ?", UUID.fromString(id)).single()["fel_status"] as String
}
