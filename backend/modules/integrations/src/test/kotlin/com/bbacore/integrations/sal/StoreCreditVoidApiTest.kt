package com.bbacore.integrations.sal

import com.bbacore.integrations.api.SimulatedMode
import com.bbacore.testsupport.PostgresTestContainer
import com.bbacore.testsupport.TestClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * UC-SAL-004 E21 and UC-SAL-053 (BR-SAL-048): a sale sent to RR.HH. in a batch still `EMITIDA` is not voided, and a void and an
 * emission never both take the same sale. Every associate is invented.
 */
class StoreCreditVoidApiTest : StoreCreditBatchFixture() {
    private val sent = "SAL_IN_STORE_CREDIT_BATCH"

    private fun SalesCompany.voider(): TestClient = signedIn(tenant, SALE_READ, SALE_VOID)

    /** Read as the owner: the company's own clients signed in before the clock moved. */
    private fun SalesCompany.fel(sale: String): String = TestQuery.fel(this, sale)

    private fun SalesCompany.voidSale(
        sale: String,
        by: TestClient,
    ): ResultActions = void(sale, version = query("SELECT version FROM sale WHERE id = ?::uuid", sale).single()["version"].long(), by = by)

    private fun SalesCompany.linesOf(sale: String): Long =
        query("SELECT count(*) AS n FROM store_credit_batch_line WHERE sale_id = ?::uuid", sale).single()["n"].long()

    private fun SalesCompany.nothingAsked(sale: String) {
        assertEquals(0, certifier.cancelCalls.get())
        assertEquals("CERTIFICADO", fel(sale))
        assertTrue(outbox(sale).none { it["action"] == "CANCEL" })
        assertTrue(auditEvents(tenant, "sale.void_request").isEmpty())
    }

    /** Runs [body] while [lock] is held by another transaction, which is rolled back when [body] calls the release it is given. */
    private fun SalesCompany.holding(
        lock: String,
        body: (submit: (() -> ResultActions) -> Future<ResultActions>, release: () -> Unit) -> Unit,
    ) {
        val pool = Executors.newFixedThreadPool(2)
        try {
            PostgresTestContainer.ownerConnection().use { holder ->
                holder.autoCommit = false
                holder.createStatement().use {
                    it.execute("SELECT set_config('app.tenant_id', '$tenant', true)")
                    it.execute(lock)
                }
                body({ action -> pool.submit<ResultActions> { action() } }, { holder.rollback() })
            }
        } finally {
            pool.shutdownNow()
        }
    }

    private fun Future<ResultActions>.assertWaiting() {
        assertThrows(TimeoutException::class.java) { get(1, TimeUnit.SECONDS) }
    }

    private fun Future<ResultActions>.answer(): ResultActions = get(60, TimeUnit.SECONDS)

    @Test
    fun `TC-SAL-004-28 a sale sent to RR HH is not voided until the batch is applied`() {
        val c = twoYears()
        val f = Fixture(c)
        val batch = c.emit()
        val voider = c.voider()
        certifier.reset()
        c
            .voidSale(f.saleTwo, voider)
            .expectError(409, sent)
            .andExpect(jsonPath("$.params.month").value(c.month()))
        c.nothingAsked(f.saleTwo)

        // Still refused with the return loaded, whatever it says of this associate.
        c.load(batch, rows(Triple("DEMO-T001", 100_000, 10_000))).andExpect(status().isOk)
        c.voidSale(f.saleTwo, voider).expectError(409, sent)
        c.nothingAsked(f.saleTwo)

        // Applied: both are voidable; what the batch paid is owed to its associate (A7).
        c.apply(batch, 110_000).andExpect(status().isOk)
        c.voidSale(f.saleOne, voider).andExpect(status().isOk).andExpect(jsonPath("$.status").value("ANULADA"))
        c.voidSale(f.saleTwo, voider).andExpect(status().isOk).andExpect(jsonPath("$.status").value("ANULADA"))
    }

    @Test
    fun `TC-SAL-004-36 what payroll paid of an associate's invoice is owed to him once it is voided`() {
        val c = twoYears()
        val f = Fixture(c)
        val batch = c.emit()
        c.load(batch, rows(Triple("DEMO-T001", 100_000, 10_000))).andExpect(status().isOk)
        c.apply(batch, 110_000).andExpect(status().isOk)
        val paid =
            c
                .query(
                    "SELECT coalesce(sum(x.amount), 0) AS n FROM receipt_application x JOIN receipt r ON r.id = x.receipt_id " +
                        "WHERE x.sale_id = ?::uuid AND r.status = 'CONTABILIZADO'",
                    f.saleOne,
                ).single()["n"]
                .long()
        assertTrue(paid > 0, "the batch paid the first associate's invoice")

        c.voidSale(f.saleOne, c.voider()).andExpect(status().isOk).andExpect(jsonPath("$.status").value("ANULADA"))

        assertEquals(
            listOf(paid),
            c
                .query("SELECT amount FROM customer_refund_movement WHERE sale_id = ?::uuid AND kind = 'TRASLADO'", f.saleOne)
                .map { it["amount"].long() },
        )
        assertEquals(0L, c.balance(f.one))
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
    }

    @Test
    fun `TC-SAL-004-29 the void and the emission do not both take a sale`() {
        // The emission first: it holds the invoices while it waits to write its lines, and the void waits for it.
        val emitted = twoYears()
        val f = Fixture(emitted)
        val preparer = emitted.preparer()
        val voider = emitted.voider()
        certifier.reset()
        emitted.holding("SELECT id FROM customer WHERE id = '${f.one}' FOR UPDATE") { submit, release ->
            val emission = submit { preparer.post(batches, """{"month":"${emitted.month()}"}""", key()) }
            emission.assertWaiting()
            val voided = submit { emitted.voidSale(f.saleTwo, voider) }
            voided.assertWaiting()
            assertEquals(0, certifier.cancelCalls.get())
            release()
            emission.answer().andExpect(status().isCreated)
            voided.answer().expectError(409, sent)
        }
        emitted.nothingAsked(f.saleTwo)
        assertEquals(1L, emitted.linesOf(f.saleTwo))

        // The void first: it holds the sale while it waits for the period, and the emission waits and leaves the sale out.
        val voided = twoYears()
        val g = Fixture(voided)
        val second = voided.preparer()
        val other = voided.voider()
        voided.holding("SELECT id FROM accounting_period WHERE tenant_id = '${voided.tenant}' FOR UPDATE") { submit, release ->
            val asked = submit { voided.voidSale(g.saleTwo, other) }
            asked.assertWaiting()
            val emission = submit { second.post(batches, """{"month":"${voided.month()}"}""", key()) }
            emission.assertWaiting()
            release()
            asked.answer().andExpect(status().isOk)
            emission.answer().andExpect(status().isCreated).andExpect(jsonPath("$.associates.length()").value(1))
        }
        assertEquals("ANULADO", voided.fel(g.saleTwo))
        assertEquals(0L, voided.linesOf(g.saleTwo))
    }

    @Test
    fun `TC-SAL-053-13 a sale certified while the emission waits is left for the next batch`() {
        val c = twoYears()
        var late = ""
        val f =
            Fixture(c) {
                mode(SimulatedMode.UNREACHABLE)
                late = c.sold(it.two, c.line(it.smallAb))
                mode(SimulatedMode.SUCCEED)
            }
        assertEquals("PENDIENTE", c.fel(late))
        val preparer = c.preparer()
        c.holding("SELECT id FROM sale WHERE id = '${f.saleOne}' FOR NO KEY UPDATE") { submit, release ->
            val emission = submit { preparer.post(batches, """{"month":"${c.month()}"}""", key()) }
            emission.assertWaiting()
            assertEquals(1, runWorkerFor(c))
            assertEquals("CERTIFICADO", c.fel(late))
            release()
            emission.answer().andExpect(status().isCreated)
        }
        assertEquals(0L, c.linesOf(late))
        c.voidSale(late, c.voider()).andExpect(status().isOk)
    }
}
