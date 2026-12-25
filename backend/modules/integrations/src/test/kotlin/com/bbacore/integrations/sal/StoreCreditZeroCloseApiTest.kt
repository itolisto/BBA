package com.bbacore.integrations.sal

import com.bbacore.testsupport.PostgresTestContainer
import com.bbacore.testsupport.TestClient
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.sql.SQLException
import java.util.UUID

/**
 * UC-SAL-056 A6 (BR-SAL-048, V344:zero-return): a batch whose return deducts nothing is closed at zero, by someone else than its
 * emitter and only when the request says so; no receipt, no entry, and everything stays due. Every associate is invented.
 */
class StoreCreditZeroCloseApiTest : StoreCreditBatchFixture() {
    private val confirmed = """{"received":0,"closeWithoutDeductions":true}"""

    private val zeroRows = rows(Triple("DEMO-T001", 0, 0), Triple("DEMO-T002", 0, 0))

    private val fullRows = rows(Triple("DEMO-T001", 100_000, 10_000), Triple("DEMO-T002", 20_000, 0))

    private fun SalesCompany.close(
        batch: String,
        by: TestClient = applier(),
        version: Long = batchVersion(batch),
        body: String = confirmed,
        headers: Map<String, String> = key() + ifMatch(version),
    ): ResultActions = by.post("$batches/$batch/apply", body, headers)

    private fun SalesCompany.count(sql: String): Long = query(sql).single()["n"].long()

    private fun SalesCompany.batchRow(batch: String) =
        query(
            "SELECT status, version, received, reference, pay_date, bank_account_id, applied_by, applied_at, emitted_by " +
                "FROM store_credit_batch WHERE id = ?::uuid",
            batch,
        ).single()

    /** What a refused close must leave: the batch open at [version], with nothing of an application. */
    private fun SalesCompany.assertOpen(
        batch: String,
        version: Long,
    ) {
        val row = batchRow(batch)
        assertEquals("EMITIDA", row["status"])
        assertEquals(version, row["version"].long())
        assertEquals(null, row["received"])
        assertEquals(null, row["applied_by"])
        assertEquals(0, auditEvents(tenant, "store_credit_batch.apply").size)
    }

    @Test
    fun `TC-SAL-056-19 a return that deducts nothing closes the batch with no receipt, entry or number, and says who and when`() {
        val c = twoYears()
        val f = Fixture(c)
        val batch = c.emit()
        c.load(batch, zeroRows).andExpect(status().isOk)
        val version = c.batchVersion(batch)
        val number = c.counter("REC")
        val entries = c.count("SELECT count(*) AS n FROM journal_entry")

        c
            .close(batch)
            .andExpect(status().isOk)
            .andExpect(header().string("ETag", "\"${version + 1}\""))
            .andExpect(jsonPath("$.status").value("APLICADA"))
            .andExpect(jsonPath("$.received").value(0))
            .andExpect(jsonPath("$.returnTotal").value(0))
            .andExpect(jsonPath("$.receipts.length()").value(0))
            .andExpect(jsonPath("$.associates[0].shortfall").value(110_000))
            .andExpect(jsonPath("$.associates[0].lines[0].allocated").value(0))
            .andExpect(jsonPath("$.associates[1].shortfall").value(20_000))

        val row = c.batchRow(batch)
        assertEquals("APLICADA", row["status"])
        assertEquals(listOf(null, null, null), listOf(row["reference"], row["pay_date"], row["bank_account_id"]))
        assertNotNull(row["applied_at"])
        assertNotEquals(row["emitted_by"], row["applied_by"])
        assertEquals(number, c.counter("REC"))
        assertEquals(entries, c.count("SELECT count(*) AS n FROM journal_entry"))
        assertEquals(0L, c.count("SELECT count(*) AS n FROM receipt"))
        assertEquals(0L, c.count("SELECT count(*) AS n FROM store_credit_application"))
        assertEquals(0L, c.count("SELECT count(*) AS n FROM bank_reference WHERE document_type = 'STORE_CREDIT_BATCH'"))
        assertEquals(140_000L, c.balance(f.one))
        assertEquals(20_000L, c.balance(f.two))

        val event = auditEvents(c.tenant, "store_credit_batch.apply").single()
        assertEquals("WARNING", event.severity)
        assertEquals(row["applied_by"], event.actorId)
        val after = JsonPath.parse(event.after)
        assertEquals(c.month(), after.read<String>("$.month"))
        assertEquals(0, after.read<Int>("$.received"))
        assertEquals(0, after.read<Int>("$.receipts"))
        assertEquals(130_000, after.read<Int>("$.sent"))
        assertTrue(after.read<Boolean>("$.closedWithoutDeductions"))

        // The history and the associate's ledger read a batch with no receipt.
        val reader = c.preparer()
        reader.get(batches).andExpect(jsonPath("$.items[0].status").value("APLICADA")).andExpect(jsonPath("$.items[0].received").value(0))
        reader
            .get("/api/v1/store-credit/ledger", "customerId" to f.one.toString())
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.payments.length()").value(0))
            .andExpect(jsonPath("$.totals.groceriesPaid").value(0))
    }

    @Test
    fun `TC-SAL-056-20 a zero close is refused unconfirmed, with a deposit, by the emitter, and leaves nothing`() {
        val c = twoYears()
        Fixture(c)
        val emitter = signedIn(c.tenant, "store_credit.read", "store_credit.prepare", "store_credit.post", "sale.read")
        val batch = c.emit(by = emitter)

        // A return that deducts something is not closed at zero, whatever the request confirms.
        c.load(batch, fullRows, by = emitter).andExpect(status().isOk)
        val loaded = c.batchVersion(batch)
        c
            .close(batch)
            .expectError(422, "SAL_STORE_CREDIT_TOTAL_MISMATCH")
            .andExpect(jsonPath("$.params.file").value(130_000))
            .andExpect(jsonPath("$.params.received").value(0))
        c.assertOpen(batch, loaded)

        c.load(batch, zeroRows, by = emitter).andExpect(status().isOk)
        val version = c.batchVersion(batch)
        val applier = c.applier()

        fun refusedOn(
            field: String,
            body: String,
        ) {
            val answer = c.close(batch, by = applier, body = body).expectError(400, "VALIDATION_FAILED")
            assertTrue(answer.fieldErrors().any { it.first == field }, "$field in ${answer.body()}")
        }
        // Without the confirmation, or with it denied or not a boolean.
        refusedOn("closeWithoutDeductions", """{"received":0}""")
        refusedOn("closeWithoutDeductions", """{"received":0,"closeWithoutDeductions":false}""")
        refusedOn("closeWithoutDeductions", """{"received":0,"closeWithoutDeductions":"true"}""")
        // A zero close names no deposit; money received confirms no close.
        refusedOn("reference", """{"received":0,"closeWithoutDeductions":true,"reference":"TRF-1"}""")
        refusedOn("payDate", """{"received":0,"closeWithoutDeductions":true,"payDate":"${c.today()}"}""")
        refusedOn("bankAccountId", """{"received":0,"closeWithoutDeductions":true,"bankAccountId":"${c.bank}"}""")
        val deposit = """"reference":"TRF-1","payDate":"${c.today()}","bankAccountId":"${c.bank}""""
        refusedOn("closeWithoutDeductions", """{$deposit,"received":1,"closeWithoutDeductions":true}""")
        // Money declared over a return of nothing is refused as before.
        c
            .close(batch, by = applier, body = """{$deposit,"received":1}""")
            .expectError(422, "SAL_STORE_CREDIT_TOTAL_MISMATCH")
            .andExpect(jsonPath("$.params.file").value(0))
        // The emitter, a user without the permission, a stale or missing version, another company, no session.
        c.close(batch, by = emitter).expectError(403, "SAL_STORE_CREDIT_EMITTER_NOT_APPLY")
        c.close(batch, by = c.preparer()).expectError(403, "AUTH_FORBIDDEN")
        c.close(batch, by = applier, version = 99).expectError(412, "VERSION_CONFLICT")
        c.close(batch, by = applier, headers = key()).expectError(428, "VERSION_REQUIRED")
        c.close(batch, by = twoYears().applier()).expectError(404, "RESOURCE_NOT_FOUND")
        c.close(batch, by = client()).expectError(401, "AUTH_UNAUTHENTICATED")
        c.assertOpen(batch, version)

        // Nothing is deposited, so no bank permission is needed; the key replays the same answer and another is refused.
        val noBank = signedIn(c.tenant, "store_credit.read", "store_credit.post")
        val headers = key() + ifMatch(version)
        val first = c.close(batch, by = noBank, headers = headers).andExpect(status().isOk)
        assertEquals(first.body(), c.close(batch, by = noBank, headers = headers).andExpect(status().isOk).body())
        c.close(batch, by = noBank).expectError(409, "SAL_STORE_CREDIT_STATUS_INVALID")
        assertEquals(1, auditEvents(c.tenant, "store_credit_batch.apply").size)
    }

    @Test
    fun `TC-SAL-056-21 after a zero close the sales can be voided and the next month sends the arrears once`() {
        val c = twoYears()
        val f = Fixture(c)
        val batch = c.emit()
        val voider = signedIn(c.tenant, SALE_READ, SALE_VOID)

        fun askVoid(sale: String) =
            c.void(sale, version = c.query("SELECT version FROM sale WHERE id = ?::uuid", sale).single()["version"].long(), by = voider)
        certifier.reset()
        askVoid(f.saleTwo).expectError(409, "SAL_IN_STORE_CREDIT_BATCH")

        // No return loaded is a return of nothing too: the confirmation closes it.
        c.close(batch).andExpect(status().isOk)
        askVoid(f.saleTwo).andExpect(status().isOk).andExpect(jsonPath("$.status").value("ANULADA"))

        moveToMidMonth(1)
        val next = c.emit()
        c
            .preparer()
            .get("$batches/$next")
            // What was not deducted (100000 and 10000) once, with the month's Souvenirs instalment.
            .andExpect(jsonPath("$.total").value(120_000))
            .andExpect(jsonPath("$.lineCount").value(3))
            .andExpect(jsonPath("$.associateCount").value(1))
        assertEquals(
            0L,
            c.count(
                "SELECT count(*) AS n FROM (SELECT sale_id, grp, instalment FROM store_credit_batch_line WHERE batch_id = '$next' " +
                    "GROUP BY sale_id, grp, instalment HAVING count(*) > 1) x",
            ),
        )
        // A return that deducts something works as before after a month closed at zero.
        c.load(next, rows(Triple("DEMO-T001", 100_000, 5_000))).andExpect(status().isOk)
        c.apply(next, 105_000).andExpect(status().isOk).andExpect(jsonPath("$.receipts.length()").value(1))
        assertEquals(35_000L, c.balance(f.one))
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
    }

    @Test
    fun `TC-SAL-056-22 an invoice paid outside or fully credited since the emission does not block a zero close`() {
        val c = twoYears()
        val f = Fixture(c)
        val batch = c.emit()
        c.load(batch, fullRows).andExpect(status().isOk)
        c.ordinaryReceipt(f.saleOne, f.one, 5_000)
        RefundDesk(c) { permissions -> signedIn(c.tenant, *permissions) }.noted(f.saleTwo, 20_000)

        // A return that pays is still refused, loaded or applied.
        c.load(batch, fullRows).expectError(409, "SAL_STORE_CREDIT_INVOICE_CHANGED")
        c.apply(batch, 130_000).expectError(409, "SAL_STORE_CREDIT_INVOICE_CHANGED")
        // One that pays nothing replaces it, and closes the batch.
        c.load(batch, zeroRows).andExpect(status().isOk)
        c.close(batch).andExpect(status().isOk).andExpect(jsonPath("$.received").value(0))
        assertEquals(0L, c.count("SELECT count(*) AS n FROM receipt WHERE store_credit_batch_id IS NOT NULL"))
    }

    @Test
    fun `TC-SAL-056-23 two zero closes at once, one passes`() {
        repeat(2) {
            val c = twoYears()
            Fixture(c)
            val batch = c.emit()
            val first = c.applier()
            val second = c.applier()
            val version = c.batchVersion(batch)
            val both =
                desk(c).concurrently(
                    { c.close(batch, by = first, version = version) },
                    { c.close(batch, by = second, version = version) },
                )
            assertEquals(1, both.count { it.httpStatus() == 200 }, both.joinToString { it.body() })
            val loser = both.single { it.httpStatus() != 200 }
            assertEquals(409, loser.httpStatus(), loser.body())
            assertEquals("SAL_STORE_CREDIT_STATUS_INVALID", JsonPath.read<String>(loser.body(), "$.code"))
            assertEquals(version + 1, c.batchVersion(batch))
            assertEquals(1, auditEvents(c.tenant, "store_credit_batch.apply").size)
        }
    }

    @Test
    fun `TC-SAL-056-24 the database keeps the zero close`() {
        val c = twoYears()
        Fixture(c)
        val batch = c.emit()
        c.load(batch, fullRows).andExpect(status().isOk)
        val other = UUID.randomUUID()

        fun refused(
            expect: String,
            sql: String,
        ) {
            val message = c.ownerError(sql)
            assertNotNull(message, "refused: $sql")
            assertTrue(message!!.contains(expect), "'$expect' in: $message")
        }

        fun closing(
            by: String = "'$other'",
            extra: String = "",
        ) = "UPDATE store_credit_batch SET status = 'APLICADA', received = 0, applied_by = $by, applied_at = now()$extra, " +
            "version = version + 1 WHERE id = '$batch'"

        // Over a return that deducts something, at the commit.
        refused("the applications of each associate equal RR.HH.'s return", closing())
        // A zero close names no deposit, and is not the emitter's.
        refused("store_credit_batch_applied_ck", closing(extra = ", reference = 'X-1'"))
        refused("store_credit_batch_applied_ck", closing(extra = ", pay_date = current_date"))
        refused("store_credit_batch_applied_ck", closing(extra = ", bank_account_id = '${c.bank}'"))
        refused("store_credit_batch_segregation_ck", closing(by = "emitted_by"))

        // The check at the commit sees nothing from another company's session, and does not take that for a return of 0.
        val blind = c.ownerError(closing(), "SET LOCAL app.tenant_id = '${company().tenant}'")
        assertTrue(blind!!.contains("checked by its own company only"), blind)

        c.load(batch, zeroRows).andExpect(status().isOk)
        // A return being written holds the batch: a close waits for it.
        val row =
            "INSERT INTO store_credit_return_row (tenant_id, batch_id, customer_id, groceries, souvenirs, created_by) " +
                "SELECT tenant_id, batch_id, customer_id, 1, 0, created_by FROM store_credit_batch_line WHERE batch_id = '$batch' LIMIT 1"
        PostgresTestContainer.ownerConnection().use { writing ->
            writing.autoCommit = false
            writing.createStatement().use { st ->
                st.execute("SET LOCAL app.tenant_id = '${c.tenant}'")
                st.execute(row)
            }
            refusedWhileWriting(c, closing())
            writing.rollback()
        }
        // A close that read before a return was committed would not see it: only a read committed transaction closes.
        listOf("REPEATABLE READ", "SERIALIZABLE").forEach { level ->
            val message = closedAt(level, c, closing())
            assertTrue(message.orEmpty().contains("READ COMMITTED"), "$level: $message")
        }
        c.close(batch).andExpect(status().isOk)
        refused("an applied batch never changes", "UPDATE store_credit_batch SET received = 1, version = version + 1 WHERE id = '$batch'")
        refused(
            "the return changes only while its batch is EMITIDA",
            row,
        )
    }

    /** The refusal of [closing] and its commit in an owner's transaction at [level], or null when it commits. */
    private fun closedAt(
        level: String,
        c: SalesCompany,
        closing: String,
    ): String? =
        PostgresTestContainer.ownerConnection().use { connection ->
            connection.autoCommit = false
            try {
                connection.createStatement().use { st ->
                    st.execute("SET TRANSACTION ISOLATION LEVEL $level")
                    st.execute("SET LOCAL app.tenant_id = '${c.tenant}'")
                    st.execute(closing)
                }
                connection.commit()
                null
            } catch (e: SQLException) {
                connection.rollback()
                e.message
            }
        }

    private fun refusedWhileWriting(
        c: SalesCompany,
        closing: String,
    ) {
        val message = c.ownerError("SET LOCAL lock_timeout = '300ms'", closing)
        assertTrue(message.orEmpty().contains("lock timeout"), message)
    }
}
