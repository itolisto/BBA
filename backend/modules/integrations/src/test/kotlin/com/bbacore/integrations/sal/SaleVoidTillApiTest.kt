package com.bbacore.integrations.sal

import com.bbacore.integrations.api.SimulatedMode
import com.bbacore.integrations.pos.PosDesk
import com.bbacore.testsupport.PostgresTestContainer
import com.bbacore.testsupport.TestClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * UC-SAL-004 by `sale.void_till` alone (V344:R-74a, BR-POS-005, BR-APR-007): the store supervisor voids a cash sale to the consumer
 * final while the cash session that counts it is open, and no other sale.
 */
class SaleVoidTillApiTest : SaleTestBase() {
    private fun supervisor(c: SalesCompany): TestClient = signedIn(c.tenant, SALE_VOID_TILL, SALE_READ)

    private fun cashier(c: SalesCompany): TestClient = signedIn(c.tenant, SALE_CREATE, SALE_READ, CASH_OPERATE)

    /** The open session of [by] at [branch]. */
    private fun session(
        c: SalesCompany,
        by: TestClient,
        branch: UUID = c.b1,
    ): String = checkNotNull(c.openSessionOf(by, branch))["id"].toString()

    private fun read(
        by: TestClient,
        session: String,
        field: String,
    ): Long = by.get("$CASH_SESSIONS/$session").read<Number>("$.$field").toLong()

    /** UC-POS-005 by its cashier, [short] below the expected cash. */
    private fun close(
        by: TestClient,
        session: String,
        short: Long = 0,
        expected: Long = read(by, session, "expectedCash"),
        version: Long = read(by, session, "version"),
    ): ResultActions =
        by.post(
            "$CASH_SESSIONS/$session/close",
            """{"countedCash":${expected - short},"expectedCash":$expected""" + (if (short == 0L) "" else ""","notes":"Faltante"""") + "}",
            ifMatch(version) + key(),
        )

    private fun assertRefused(
        answer: ResultActions,
        permission: String = SALE_VOID,
    ) {
        answer.expectError(403, "AUTH_FORBIDDEN").also { assertEquals(permission, it.read<String>("$.params.permission")) }
    }

    private fun sessionStatus(
        c: SalesCompany,
        sale: String,
    ): String = c.sale(sale).read("$.cashSession.status")

    @Test
    fun `TC-SAL-004-20 the store supervisor voids a cash sale to the consumer final while its session is open`() {
        val c = company()
        val boss = supervisor(c)
        val till = cashier(c)
        c.openSession(till, float = 10_000).andExpect(status().isCreated)
        val id = c.issue(c.cash(), till).andExpect(status().isCreated).read<String>("$.id")
        val session = session(c, till)
        assertEquals(10_000L + c.sale(id).read<Number>("$.total").toLong(), read(till, session, "expectedCash"))
        assertEquals("ABIERTA", sessionStatus(c, id))
        certifier.reset()
        val key = key()
        val version = c.version(id)
        val answer = c.void(id, version = version, by = boss, key = key).andExpect(status().isOk)
        assertEquals("ANULADA", answer.read("$.status"))
        assertEquals("ANULADO", answer.read("$.felStatus"))
        assertEquals(c.idOf(boss).toString(), answer.read("$.voidedBy.id"))
        assertTrue(c.entries(id).all { it["status"] == "VOIDED" })
        assertEquals(10_000L, read(till, session, "expectedCash"))
        assertEquals(1, auditEvents(c.tenant, "sale.void").size)
        // The same request again, after the session closed: the stored answer of step 4, and nothing asked twice (E11).
        close(till, session).andExpect(status().isOk)
        assertEquals("CERRADA", sessionStatus(c, id))
        c
            .void(id, version = version, by = boss, key = key)
            .andExpect(status().isOk)
            .also { assertEquals("ANULACION_PENDIENTE", it.read<String>("$.felStatus")) }
        assertEquals(1, certifier.cancelCalls.get())
        // A new request on the voided sale is answered by its state.
        c.void(id, by = boss).expectError(409, "SAL_STATUS_INVALID")
    }

    @Test
    fun `TC-SAL-004-21 the till's permission covers no other sale`() {
        val c = company()
        val other = company()
        val boss = supervisor(c)
        c.role("CARD_RECEIVABLES", PosDesk.CARD)
        val named = c.customer(limit = 0)

        // Each in an open session of the accountant: card, mixed, bank, credit and a named customer.
        fun received(json: String) = c.issued(c.cash(extra = """"receivedIn":$json"""))
        val card = received("""{"kind":"CARD","reference":"VOU-1"}""")
        val mixed = received("""{"kind":"MIXED","cashAmount":4000,"cardAmount":1000,"reference":"VOU-2"}""")
        val bank = received("""{"kind":"BANK_ACCOUNT","bankAccountId":"${c.bank}","reference":"TRF-1"}""")
        val credit = c.issued(c.body())
        val theirs = c.issued(c.cash(customer = named))
        // A session closed, and one whose close waits for review.
        val first = cashier(c)
        c.openSession(first).andExpect(status().isCreated)
        val closed = c.issue(c.cash(), first).andExpect(status().isCreated).read<String>("$.id")
        close(first, session(c, first)).andExpect(status().isOk)
        val second = cashier(c)
        c.openSession(second, float = 20_000).andExpect(status().isCreated)
        val waiting = c.issue(c.cash(), second).andExpect(status().isCreated).read<String>("$.id")
        close(second, session(c, second), short = 15_000).andExpect(status().isOk)
        assertEquals("EN_REVISION", sessionStatus(c, waiting))
        assertEquals("CERRADA", sessionStatus(c, closed))
        certifier.reset()
        listOf(card, mixed, bank, credit, theirs, closed, waiting).forEach { id ->
            val version = c.version(id)
            assertRefused(c.void(id, by = boss))
            assertEquals(version, c.version(id))
            assertEquals("CERTIFICADO", c.felStatus(id))
        }
        assertEquals(0, certifier.cancelCalls.get())
        assertEquals(0, auditEvents(c.tenant, "sale.void_request").size)
        // Its own sale (BR-APR-007), another company's (404), and no sale.read or neither permission.
        val both = signedIn(c.tenant, SALE_VOID_TILL, SALE_READ, SALE_CREATE, CASH_OPERATE)
        val own = c.issue(c.cash(), both).andExpect(status().isCreated).read<String>("$.id")
        c.void(own, by = both).expectError(422, "JRN_VOID_BY_AUTHOR")
        val foreign = other.issued(other.cash())
        c.void(foreign, version = 2, by = boss).expectError(404, "RESOURCE_NOT_FOUND")
        assertEquals("CERTIFICADO", other.felStatus(foreign))
        val good = c.issued(c.cash())
        assertRefused(c.void(good, by = signedIn(c.tenant, SALE_VOID_TILL)), SALE_READ)
        assertRefused(c.void(good, by = signedIn(c.tenant, SALE_READ)))
        assertEquals(0, certifier.cancelCalls.get())
        // Who holds sale.void voids them as before, the supervisor's permission beside it or not.
        val finance = signedIn(c.tenant, SALE_READ, SALE_VOID, SALE_VOID_TILL)
        listOf(card, closed, waiting).forEach { c.void(it, by = finance).andExpect(status().isOk) }
    }

    @Test
    fun `TC-SAL-004-22 a sale pending certification or cancellation, by the till's permission`() {
        val c = company()
        val boss = supervisor(c)
        val till = cashier(c)
        c.openSession(till).andExpect(status().isCreated)
        val session = session(c, till)

        fun issued(body: String) = c.issue(body, till).andExpect(status().isCreated).read<String>("$.id")
        mode(SimulatedMode.UNREACHABLE)
        val named = issued(c.cash(customer = c.customer(limit = 0)))
        val unknown = issued(c.cash())
        mode(SimulatedMode.TIMEOUT_AFTER_SUCCESS)
        val certified = issued(c.cash())
        mode(SimulatedMode.SUCCEED)
        certifier.reset()
        // A sale the till does not cover asks the certifier nothing (A3).
        assertRefused(c.void(named, by = boss))
        assertEquals(0, certifier.findCalls.get())
        // One it covers is resolved first, as for anyone.
        c.void(unknown, by = boss).expectError(409, "SAL_FEL_PENDING")
        assertEquals(1, certifier.findCalls.get())
        c.void(certified, by = boss).andExpect(status().isOk).also { assertEquals("ANULADO", it.read<String>("$.felStatus")) }
        val asked = issued(c.cash())
        mode(SimulatedMode.UNREACHABLE)
        c.void(asked, by = boss).andExpect(status().isOk).also { assertEquals("ANULACION_PENDIENTE", it.read<String>("$.felStatus")) }
        c.void(asked, by = boss).expectError(409, "SAL_STATUS_INVALID")
        // The cancellation left pending holds the session open until the sale is reversed (BR-POS-006).
        close(till, session).expectError(409, "POS_SALES_PENDING_CERTIFICATION")
        mode(SimulatedMode.SUCCEED)
        runWorkerFor(c)
        assertEquals("ANULADO", c.felStatus(asked))
        assertEquals("ABIERTA", sessionStatus(c, asked))
    }

    @Test
    fun `TC-SAL-004-23 the till's void and the session's close do not both happen`() {
        val c = company()
        val boss = supervisor(c)
        val till = cashier(c)
        val desk = till(c)
        repeat(4) {
            c.openSession(till).andExpect(status().isCreated)
            val session = session(c, till)
            val id = c.issue(c.cash(), till).andExpect(status().isCreated).read<String>("$.id")
            val saleVersion = c.version(id)
            val expected = read(till, session, "expectedCash")
            val sessionVersion = read(till, session, "version")
            val (voided, closed) =
                desk.concurrently(
                    { c.void(id, version = saleVersion, by = boss) },
                    { close(till, session, expected = expected, version = sessionVersion) },
                )
            val statuses = listOf(voided.andReturn().response.status, closed.andReturn().response.status)
            assertEquals(1, statuses.count { it == 200 }, "$statuses")
            if (statuses.first() == 200) {
                assertEquals("ANULADA", c.sale(id).read<String>("$.status"))
                assertEquals("ABIERTA", sessionStatus(c, id))
                close(till, session).andExpect(status().isOk)
            } else {
                assertRefused(voided)
                assertEquals("CERTIFICADO", c.felStatus(id))
                assertEquals("CERRADA", sessionStatus(c, id))
            }
        }
        // The void waits for whoever holds the session as a close does, before anything is asked of the certifier.
        c.openSession(till).andExpect(status().isCreated)
        val session = session(c, till)
        val id = c.issue(c.cash(), till).andExpect(status().isCreated).read<String>("$.id")
        val version = c.version(id)
        certifier.reset()
        val pool = Executors.newSingleThreadExecutor()
        try {
            PostgresTestContainer.ownerConnection().use { holder ->
                holder.autoCommit = false
                holder.createStatement().use {
                    it.execute("SELECT set_config('app.tenant_id', '${c.tenant}', true)")
                    it.execute("SELECT id FROM cash_session WHERE id = '$session' FOR NO KEY UPDATE")
                }
                val voided = pool.submit<ResultActions> { c.void(id, version = version, by = boss) }
                assertThrows(TimeoutException::class.java) { voided.get(1, TimeUnit.SECONDS) }
                assertEquals(0, certifier.cancelCalls.get())
                holder.rollback()
                voided.get(60, TimeUnit.SECONDS).andExpect(status().isOk)
            }
        } finally {
            pool.shutdownNow()
        }
        assertEquals(1, certifier.cancelCalls.get())
    }
}
