package com.bbacore.integrations.sal

import com.bbacore.integrations.api.SimulatedMode
import com.bbacore.integrations.fel.SimulatedFelCertifier
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.mock.env.MockEnvironment
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Clock
import java.time.Duration

/** UC-SAL-003 A1 to A3 and UC-PER-003 E7: every path of the certifier after an issue, the worker, and production failing closed. */
class SaleFelApiTest : SaleTestBase() {
    @Test
    fun `TC-SAL-003-16 rejected - the system voids it (A2)`() {
        val c = company()
        val stock = c.stockOf()
        certifier.rejectCode = "2.1.4"
        mode(SimulatedMode.REJECT)
        val answer = c.issue(c.body(listOf(c.line(c.goods, 10_000), c.line(c.service)))).andExpect(status().isCreated)
        val id = answer.read<String>("$.id")
        assertEquals("ANULADA", answer.read("$.status"))
        assertEquals("RECHAZADO", answer.read("$.felStatus"))
        assertEquals("2.1.4", answer.read("$.fel.rejectCode"))
        assertEquals("VTA-${c.today().year}-000001", answer.read("$.number"))
        assertEquals(c.idOf(c.accountant).toString(), answer.read("$.voidedBy.id"))
        val entries = c.entries(id)
        assertEquals(listOf("VOIDED", "VOIDED"), entries.map { it["status"] })
        entries.forEach { entry ->
            val reversal = c.query("SELECT number, entry_date FROM journal_entry WHERE id = ?", entry["reversed_by"]).single()
            assertTrue((reversal["number"] as String).startsWith("RV-"))
            assertEquals(c.today(), (reversal["entry_date"] as java.sql.Date).toLocalDate())
        }
        val moves = c.movements(id)
        assertEquals(listOf("VENTA", "ANULACION_VENTA"), moves.map { it["kind"] })
        assertEquals(moves[0]["value_out"], moves[1]["value_in"])
        assertEquals(moves[0]["quantity_out"], moves[1]["quantity_in"])
        assertEquals(stock, c.stockOf())
        assertEquals(0, c.balance())
        val reject = auditEvents(c.tenant, "sale.reject").single()
        assertEquals("WARNING", reject.severity)
        assertEquals("USER", reject.actorType)
        assertTrue(reject.after!!.contains("2.1.4"))
        assertEquals(listOf(true), c.outbox(id).map { it["done_at"] != null })
    }

    @Test
    fun `TC-SAL-003-17 unreachable, then the worker certifies (A1)`() {
        val c = company()
        mode(SimulatedMode.UNREACHABLE)
        val answer = c.issue(c.body()).andExpect(status().isCreated)
        val id = answer.read<String>("$.id")
        assertEquals("PENDIENTE", answer.read("$.felStatus"))
        val row = c.outbox(id).single()
        assertEquals("UNREACHABLE", row["last_error"])
        assertNull(row["claimed_until"])
        assertNull(row["done_at"])
        assertEquals(
            1,
            c.auditor
                .get(SALES, "felStatus" to "PENDIENTE")
                .read<List<Any>>("$.items")
                .size,
        )
        mode(SimulatedMode.SUCCEED)
        certifier.reset()
        assertEquals(1, runWorkerFor(c))
        assertEquals("CERTIFICADO", c.felStatus(id))
        assertEquals(0, certifier.findCalls.get()) // UNREACHABLE: nothing was sent, so no find first
        assertEquals(1, certifier.certifyCalls.get())
        assertNotNull(c.outbox(id).single()["done_at"])
        val certify = auditEvents(c.tenant, "sale.certify").single()
        assertEquals("SYSTEM", certify.actorType)
        assertEquals(
            0,
            c.auditor
                .get(SALES, "felStatus" to "PENDIENTE")
                .read<List<Any>>("$.items")
                .size,
        )
        // The worker reached only that company: a run for another one attempts nothing of it.
        assertEquals(0, runWorkerFor(company()))
    }

    @Test
    fun `TC-SAL-003-19 timeout after success - resolved by find (A3)`() {
        val c = company()
        mode(SimulatedMode.TIMEOUT_AFTER_SUCCESS)
        val answer = c.issue(c.body()).andExpect(status().isCreated)
        val id = answer.read<String>("$.id")
        assertEquals("PENDIENTE", answer.read("$.felStatus"))
        assertEquals("TIMEOUT", c.outbox(id).single()["last_error"])
        mode(SimulatedMode.SUCCEED)
        runWorkerFor(c)
        assertEquals("CERTIFICADO", c.felStatus(id))
        assertEquals(1, certifier.certifyCalls.get())
        assertEquals(1, certifier.findCalls.get())
        // One DTE for the sale: the one the certifier holds.
        assertEquals(
            c.sale(id).read<String>("$.fel.uuid"),
            (certifier.find(java.util.UUID.fromString(id)) as com.bbacore.sales.api.FelLookup.Valid).authorization.uuid.toString(),
        )
    }

    @Test
    fun `TC-SAL-003-18 a period with a pending sale cannot be closed (UC-PER-003 E7, BR-PER-005), TC-PER-006-03 the sales' line`() {
        val c = company()
        val date = c.today().minusDays(1)
        mode(SimulatedMode.UNREACHABLE)
        val id = c.issued(c.body(date = date))
        val period = c.periods.getValue(date.year).getValue(date.monthValue)

        fun close() =
            c.closer.post(
                "/api/v1/periods/$period/close",
                null,
                ifMatch(
                    c.closer
                        .get(
                            "/api/v1/periods",
                            "year" to date.year.toString(),
                        ).read<List<Number>>("$.items[?(@.id == '$period')].version")
                        .single(),
                ),
            )
        close()
            .expectError(409, "PER_DOCUMENTS_PENDING")
            .also {
                assertEquals("SALE", it.read<String>("$.params.holder"))
                assertEquals("SAL_SALES_FEL_WAITING", it.read<String>("$.params.check"))
                assertEquals(1, it.read<Number>("$.params.count").toInt())
            }
        val line =
            signedIn(c.tenant, "period.read", "sale.read")
                .get("/api/v1/periods/$period/checks")
                .read<List<Map<String, Any?>>>("$.items[?(@.code == 'SAL_SALES_FEL_WAITING')]")
                .single()
        assertEquals(listOf(false, 1, "SALE"), listOf(line["passed"], line["count"], line["holder"]))
        assertEquals("OPEN", c.query("SELECT status FROM accounting_period WHERE id = ?", period).single()["status"])
        assertTrue(auditEvents(c.tenant, "period.close").isEmpty())
        mode(SimulatedMode.SUCCEED)
        runWorkerFor(c)
        assertEquals("CERTIFICADO", c.felStatus(id))
        close().andExpect(status().isOk)
    }

    @Test
    fun `TC-SAL-003-20 production fails closed (BR-INT-006)`() {
        // The simulated certifier refuses to exist under prod, or under no development or test profile: the application does not start.
        listOf(arrayOf("prod"), arrayOf("prod", "test"), emptyArray()).forEach { profiles ->
            val environment = MockEnvironment().apply { setActiveProfiles(*profiles) }
            assertThrows(IllegalStateException::class.java) { SimulatedFelCertifier(environment, Clock.systemUTC(), "") }
        }
        SimulatedFelCertifier(MockEnvironment().apply { setActiveProfiles("test") }, Clock.systemUTC(), "")
        // With no certifier configured an issue is refused: SaleNoCertifierApiTest in `sales`, whose tests have none.
    }

    @Test
    fun `the worker keeps an unknown outcome safe and never gives a row up (ADR-0018)`() {
        val c = company()
        mode(SimulatedMode.UNREACHABLE)
        val id = c.issued(c.body())
        // Still unreachable on the worker's runs: the row backs off and stays open, attempts growing.
        repeat(3) { runWorkerFor(c) }
        val row = c.outbox(id).single()
        assertEquals(4, row["attempts"])
        assertNull(row["done_at"])
        assertEquals("PENDIENTE", c.felStatus(id))
        // A claim that expired without an outcome is unknown: find first.
        c.owner("UPDATE sale_fel_outbox SET claimed_until = now() - interval '1 hour', last_error = NULL WHERE sale_id = '$id'")
        mode(SimulatedMode.SUCCEED)
        certifier.reset()
        runWorkerFor(c)
        assertEquals(1, certifier.findCalls.get())
        assertEquals("CERTIFICADO", c.felStatus(id))
    }

    @Test
    fun `a rejection settled by the worker is the system's, its reversals the issuer's (A2)`() {
        val c = company()
        mode(SimulatedMode.UNREACHABLE)
        val id = c.issued(c.body())
        mode(SimulatedMode.REJECT)
        runWorkerFor(c)
        val sale = c.sale(id)
        assertEquals("ANULADA" to "RECHAZADO", sale.read<String>("$.status") to sale.read<String>("$.felStatus"))
        assertNull(sale.read<Any?>("$.voidedBy"))
        assertEquals("SYSTEM", auditEvents(c.tenant, "sale.reject").single().actorType)
        val issuer = c.idOf(c.accountant)
        c.entries(id).forEach { entry ->
            assertEquals(issuer, c.query("SELECT created_by FROM journal_entry WHERE id = ?", entry["reversed_by"]).single()["created_by"])
        }
        assertEquals(0, c.balance())
    }

    @Test
    fun `a certifier's code outside the stored format is not recorded, the row stays open (security review L2)`() {
        val c = company()
        certifier.rejectCode = "2 1/4"
        mode(SimulatedMode.REJECT)
        val answer = c.issue(c.body()).andExpect(status().isCreated)
        val id = answer.read<String>("$.id")
        assertEquals("PENDIENTE", answer.read("$.felStatus"))
        val row = c.outbox(id).single()
        assertEquals("CERTIFIER_ERROR", row["last_error"])
        assertNull(row["claimed_until"])
        assertNull(row["done_at"])
        assertTrue(auditEvents(c.tenant, "sale.reject").isEmpty())
        // Once the adapter maps it, the worker settles the row (find first: the outcome was unknown).
        certifier.rejectCode = "2.1.4"
        runWorkerFor(c)
        assertEquals("RECHAZADO", c.felStatus(id))
    }

    /** A pending sale whose last outcome is unknown, so the worker asks `find` before it sends (A3). */
    private fun unknownOutcome(c: SalesCompany): String {
        mode(SimulatedMode.UNREACHABLE)
        val id = c.issued(c.body())
        c.owner("UPDATE sale_fel_outbox SET last_error = 'TIMEOUT' WHERE sale_id = '$id'")
        mode(SimulatedMode.SUCCEED)
        certifier.reset()
        return id
    }

    @Test
    fun `a worker whose claim another holder took sends nothing (security review M1)`() {
        val c = company()
        val id = unknownOutcome(c)
        // While the worker asks find, another holder takes the row (its claim expired there, and a second worker claimed it).
        certifier.onCall = { call ->
            if (call == "find") {
                c.owner(
                    "UPDATE sale_fel_outbox SET claimed_until = claimed_until + interval '1 second', attempts = attempts + 1 " +
                        "WHERE sale_id = '$id'",
                )
            }
        }
        assertEquals(1, runWorkerFor(c))
        assertEquals(1, certifier.findCalls.get())
        assertEquals(0, certifier.certifyCalls.get()) // the fence: the other holder may already have sent the DTE
        assertEquals("PENDIENTE", c.felStatus(id))
        val row = c.outbox(id).single()
        assertEquals(3, row["attempts"])
        assertEquals("TIMEOUT", row["last_error"]) // nothing written: the row is the other holder's
        assertNotNull(row["claimed_until"])
        // That claim runs out with no outcome: the next run asks find first and certifies once.
        certifier.reset()
        runWorkerFor(c)
        assertEquals(1, certifier.findCalls.get())
        assertEquals(1, certifier.certifyCalls.get())
        assertEquals("CERTIFICADO", c.felStatus(id))
    }

    @Test
    fun `a worker whose claim ran out sends nothing (security review M1)`() {
        val c = company()
        val id = unknownOutcome(c)
        var moved = Duration.ZERO
        // The answer to find comes after the claim has run out: another worker could take the row now.
        certifier.onCall = { call ->
            if (call == "find") {
                clock.advance(OUT_OF_CLAIM)
                moved = moved.plus(OUT_OF_CLAIM)
            }
        }
        try {
            assertEquals(1, runWorkerFor(c))
        } finally {
            clock.advance(moved.negated())
        }
        assertEquals(1, certifier.findCalls.get())
        assertEquals(0, certifier.certifyCalls.get())
        assertEquals("PENDIENTE", c.felStatus(id))
        val row = c.outbox(id).single()
        assertEquals(2, row["attempts"]) // claimed once in the run: a row is attempted at most once a run
        assertEquals("TIMEOUT", row["last_error"])
        certifier.reset()
        runWorkerFor(c)
        assertEquals(1, certifier.certifyCalls.get())
        assertEquals("CERTIFICADO", c.felStatus(id))
    }

    @Test
    fun `the worker claims each row right before its attempt (security review M1)`() {
        val c = company()
        mode(SimulatedMode.UNREACHABLE)
        val first = c.issued(c.body())
        val second = c.issued(c.body())
        mode(SimulatedMode.SUCCEED)
        certifier.reset()
        var moved = Duration.ZERO
        // Each certification takes longer than a claim: a batch claimed at once would reach the second row after its claim ran out.
        certifier.onCall = { call ->
            if (call == "certify") {
                clock.advance(OUT_OF_CLAIM)
                moved = moved.plus(OUT_OF_CLAIM)
            }
        }
        try {
            assertEquals(2, runWorkerFor(c))
        } finally {
            clock.advance(moved.negated())
        }
        assertEquals(2, certifier.certifyCalls.get())
        assertEquals(listOf("CERTIFICADO", "CERTIFICADO"), listOf(c.felStatus(first), c.felStatus(second)))
    }

    private companion object {
        /** Past the outbox claim of 60 s (`SaleFelOutbox.CLAIM`). */
        val OUT_OF_CLAIM: Duration = Duration.ofSeconds(61)
    }
}
