package com.bbacore.purchasing.pay

import com.bbacore.purchasing.pur.body
import com.bbacore.purchasing.pur.read
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.PostgresTestContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * UC-PAY-003 E17 (BR-PAY-002 as widened by the user on 2026-11-28, fix round of increment 10b): no two live supplier invoices of a
 * company carry one DTE authorisation, whatever their supplier, series and number. The application's check under the supplier's
 * lock answers first with the other invoice's number; two suppliers do not share a lock, so a record at the same moment meets the
 * unique index `supplier_invoice_dte_authorization_uq` at its insert, which answers the same code without the number, never a `500`.
 */
class SupplierInvoiceAuthorizationApiTest : AbstractApiTest() {
    private fun company() = PayCompany(clock, { tenant, permissions -> signedIn(tenant, *permissions) })

    private fun withAuthorization(authorization: UUID) = """"dteAuthorization":"$authorization""""

    private fun ResultActions.httpStatus(): Int = andReturn().response.status

    private fun ResultActions.params(): Map<String, Any?> = read("$.params")

    @Test
    fun `TC-PAY-003-32 a DTE authorisation once among the company's live invoices`() {
        val c = company()
        val other = c.supplier()
        val x = UUID.randomUUID()
        val first = c.record(c.body(extra = withAuthorization(x))).andExpect(status().isCreated)
        val number = first.read<String>("$.number")
        val counter = c.counter("CMP")

        // Another supplier, another series and number, the same authorisation: refused with the live invoice's number.
        val refused =
            c
                .record(
                    c.body(supplier = other, series = "B9", extra = withAuthorization(x)),
                ).refused(409, "PAY_DUPLICATE_AUTHORIZATION")
        assertEquals(number, refused.read<String>("$.params.invoice"))
        // The same supplier with another number: the same refusal (the series and number check does not catch it).
        c.record(c.body(series = "C1", extra = withAuthorization(x))).refused(409, "PAY_DUPLICATE_AUTHORIZATION")
        assertEquals(counter, c.counter("CMP"), "a refusal takes no number")
        assertEquals(1L, c.appCount("SELECT count(*) FROM supplier_invoice WHERE dte_authorization = '$x'"))

        // A voided invoice frees its authorisation (BR-PAY-011), as it frees its series and number.
        c.voided(first.read("$.id"))
        val again = c.recorded(c.body(supplier = other, series = "B9", extra = withAuthorization(x)))
        // Another company may carry the same authorisation: the rule is per company.
        val b = company()
        b.record(b.body(extra = withAuthorization(x))).andExpect(status().isCreated)

        // The partial unique index behind the check, as the owner role: a second live row with the authorisation is refused.
        val reversal = c.entryOf(first.read("$.id"))["reversed_by"]
        val error =
            c.ownerError(
                "INSERT INTO supplier_invoice (id, tenant_id, number, supplier_id, dte_series, dte_number, dte_authorization, " +
                    "invoice_date, due_date, stock_date, branch_id, vat_credit, vat_rate_bp, total, base_total, vat_total, line_count, " +
                    "entry_id, created_by, dte_type, supplier_nit, supplier_name, posted_at, posted_by) " +
                    "SELECT '${UUID.randomUUID()}', tenant_id, " +
                    "'CMP-${c.today().year}-999999', " +
                    "'${c.supplier}', 'Z9', 'Z9', dte_authorization, invoice_date, due_date, stock_date, branch_id, " +
                    "vat_credit, vat_rate_bp, " +
                    "total, base_total, vat_total, line_count, '$reversal', created_by, dte_type, supplier_nit, supplier_name, " +
                    "posted_at, created_by " +
                    "FROM supplier_invoice WHERE id = '$again'",
            )
        assertTrue(error!!.contains("supplier_invoice_dte_authorization_uq"), error)
    }

    @Test
    fun `TC-PAY-003-33 two records of one authorisation at once never answer a 500`() {
        val c = company()
        val other = c.supplier()
        val second = signedIn(c.tenant, INV_READ, INV_POST)
        c.recorded() // the CMP counter of the year exists, so it can be held
        listOf(c.accountant, second).forEach { it.get("/api/v1/me") }

        // A fixed interleaving: the year's CMP counter is held, so both records pass the check (neither invoice exists yet) and wait
        // for the counter; the first then records and commits, and the second's insert meets the unique index.
        val x = UUID.randomUUID()
        val held =
            whileHeld(
                c,
                "SELECT last_value FROM number_sequence WHERE type = 'CMP' AND year = ${c.today().year} FOR UPDATE",
                { c.record(c.body(series = "R1", extra = withAuthorization(x))) },
                { c.record(c.body(supplier = other, series = "R2", extra = withAuthorization(x)), by = second) },
            )
        assertEquals(listOf(201, 409), held.map { it.httpStatus() }.sorted(), held.joinToString { it.body() })
        val lost = held.single { it.httpStatus() == 409 }
        assertEquals("PAY_DUPLICATE_AUTHORIZATION", lost.read<String>("$.code"))
        // Refused by the index at the insert, not by the check: the transaction was aborted, so the number cannot be named.
        assertFalse("invoice" in lost.params(), lost.body())
        assertEquals(1L, c.appCount("SELECT count(*) FROM supplier_invoice WHERE dte_authorization = '$x'"))

        // At once, several times: one is recorded, the other refused with the code, never a 500.
        repeat(RACES) { round ->
            val y = UUID.randomUUID()
            val both =
                together(
                    { c.record(c.body(series = "S$round", extra = withAuthorization(y))) },
                    { c.record(c.body(supplier = other, series = "T$round", extra = withAuthorization(y)), by = second) },
                )
            assertEquals(listOf(201, 409), both.map { it.httpStatus() }.sorted(), both.joinToString { it.body() })
            assertEquals("PAY_DUPLICATE_AUTHORIZATION", both.single { it.httpStatus() == 409 }.read<String>("$.code"))
        }
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
    }

    /**
     * [hold] runs in an owner transaction of the company and takes a lock; each of [requests] starts once the previous one waits for a
     * lock (`pg_locks`); then the holder commits and the requests go on. Their results in order.
     */
    private fun whileHeld(
        c: PayCompany,
        hold: String,
        vararg requests: () -> ResultActions,
    ): List<ResultActions> {
        val pool = Executors.newFixedThreadPool(requests.size)
        try {
            PostgresTestContainer.ownerConnection().use { connection ->
                connection.autoCommit = false
                connection.prepareStatement("SELECT set_config('app.tenant_id', ?, true)").use {
                    it.setString(1, c.tenant.toString())
                    it.execute()
                }
                connection.createStatement().use { it.execute(hold) }

                fun waiting(): Int =
                    connection.createStatement().use { st ->
                        st.executeQuery("SELECT count(*) FROM pg_locks WHERE NOT granted").use { rs ->
                            rs.next()
                            rs.getInt(1)
                        }
                    }
                val futures =
                    requests.map { request ->
                        val before = waiting()
                        val started = CountDownLatch(1)
                        val future =
                            pool.submit<ResultActions> {
                                started.countDown()
                                request()
                            }
                        started.await()
                        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(4)
                        while (waiting() <= before) {
                            check(System.nanoTime() < deadline) { "the request never waited for the held lock" }
                            Thread.sleep(10)
                        }
                        future
                    }
                connection.commit()
                return futures.map { it.get(60, TimeUnit.SECONDS) }
            }
        } finally {
            pool.shutdownNow()
        }
    }

    /** Runs [actions] at once (each signed in already) and answers their results in order. */
    private fun together(vararg actions: () -> ResultActions): List<ResultActions> {
        val pool = Executors.newFixedThreadPool(actions.size)
        val start = CountDownLatch(1)
        try {
            val futures =
                actions.map { action ->
                    pool.submit<ResultActions> {
                        start.await()
                        action()
                    }
                }
            start.countDown()
            return futures.map { it.get(30, TimeUnit.SECONDS) }
        } finally {
            pool.shutdownNow()
        }
    }

    private companion object {
        const val RACES = 4
    }
}
