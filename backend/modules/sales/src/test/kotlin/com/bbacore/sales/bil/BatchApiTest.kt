package com.bbacore.sales.bil

import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** UC-BIL-004 and UC-BIL-005: a period's generation in one batch, and the batches (BR-BIL-001, BR-BIL-003, BR-BIL-008, BR-BIL-013). */
class BatchApiTest : BillingTestBase() {
    @Test
    fun `TC-BIL-004-02 the computation`() {
        val s = Standard()
        val answer =
            s
                .generate()
                .andExpect(status().isCreated)
                .andExpect(jsonPath("$.batch.number").value("FM-2026-000001"))
                .andExpect(jsonPath("$.batch.frequency").value("QUINCENAL"))
                .andExpect(jsonPath("$.batch.periodStart").value("2026-11-01"))
                .andExpect(jsonPath("$.batch.periodEnd").value("2026-11-15"))
                .andExpect(jsonPath("$.batch.bills").value(1))
                .andExpect(jsonPath("$.bills[0].status").value("BORRADOR"))
                .andExpect(jsonPath("$.bills[0].invoiceDate").value("2026-11-15"))
                .andExpect(jsonPath("$.bills[0].contract.reference").value("CT-1"))
                .andExpect(jsonPath("$.skipped.length()").value(0))
        val id = answer.billId()
        val bill = bill(s.c, id)
        assertEquals(listOf("PUESTO", "PUESTO", "RENTA"), bill.read<List<String>>("$.lines[*].kind"))
        assertEquals(listOf(180_000, 150_000, 2_000), bill.read<List<Int>>("$.lines[*].billableHours"))
        assertEquals(listOf(190_000, 150_000), bill.read<List<Int>>("$.lines[0:2].verifiedHours"))
        assertEquals(20_000, bill.read<Int>("$.lines[0].reliefHours"))
        assertEquals(listOf(1_846_260, 1_538_550, 90_000), bill.read<List<Int>>("$.lines[*].amount"))
        val total = 1_846_260 + 1_538_550 + 90_000
        assertEquals(total, bill.read<Int>("$.total"))
        assertEquals(total, answer.read<Int>("$.batch.total"))
        assertEquals(total, bill.read<Int>("$.base") + bill.read<Int>("$.vat"))
        val bases = bill.read<List<Int>>("$.lines[*].base")
        val vats = bill.read<List<Int>>("$.lines[*].vat")
        assertEquals(listOf(1_846_260, 1_538_550, 90_000), bases.zip(vats) { b, v -> b + v })
        assertEquals("Servicios de seguridad 01/11/2026 al 15/11/2026 · CT-1", bill.read<String>("$.description"))
        assertEquals(1, auditEvents(s.c.tenant, "billing_batch.generate").size)
        // The second quincena, validated with no attendance: its invoice date the month's last day.
        s.c.validated("Q2", "2026-11")
        s
            .generate(half = "Q2")
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.batch.number").value("FM-2026-000002"))
            .andExpect(jsonPath("$.bills[0].invoiceDate").value("2026-11-30"))
    }

    private fun extra(
        s: Standard,
        post: java.util.UUID,
        date: String,
        hours: Long,
    ): String =
        s.c.preparer
            .post(EXTRAS, """{"contractLineId":"$post","workDate":"$date","hours":$hours,"reference":"OS-$date"}""", BillingCompany.key())
            .andExpect(status().isCreated)
            .read("$.id")

    @Test
    fun `TC-BIL-004-03 extras`() {
        val s = Standard()
        val extraA = extra(s, s.postA, "2026-11-04", 12_000)
        val extraB = extra(s, s.postB, "2026-11-05", 8_000)
        val id = s.generate().andExpect(status().isCreated).billId()
        val bill = bill(s.c, id)
        assertEquals(listOf("PUESTO", "PUESTO", "RENTA", "ADICIONAL"), bill.read<List<String>>("$.lines[*].kind"))
        assertEquals(10_000, bill.read<Int>("$.lines[3].billableHours"))
        assertEquals(12_000, bill.read<Int>("$.lines[3].extraHours"))
        assertEquals(s.postA.toString(), bill.read<String>("$.lines[3].contractLine.id"))
        assertEquals(102_570, bill.read<Int>("$.lines[3].amount"))
        assertEquals(setOf(extraA, extraB), bill.read<List<String>>("$.extras[*].id").toSet())
        assertEquals(listOf("FACTURADO", "FACTURADO"), bill.read<List<String>>("$.extras[*].status"))
        assertEquals(listOf(id, id), bill.read<List<String>>("$.extras[*].bill.id"))
    }

    @Test
    fun `TC-BIL-004-04 every contract, skipped and again`() {
        val s = Standard()
        val billed = s.generate().andExpect(status().isCreated).billId()
        val noRate = s.c.contract(s.customer, "CT-2")
        s.c.rental(noRate, 1, 1_000, rate = null)
        val due = s.c.contract(s.customer, "CT-3")
        s.c.rental(due, 1, 1_000)
        val first =
            s
                .generate()
                .andExpect(status().isCreated)
                .andExpect(jsonPath("$.batch.number").value("FM-2026-000002"))
                .andExpect(jsonPath("$.bills.length()").value(1))
                .andExpect(jsonPath("$.bills[0].contract.reference").value("CT-3"))
        assertEquals(
            listOf("CT-1" to "BILLED", "CT-2" to "NO_RATE"),
            first.read<List<String>>("$.skipped[*].contract.reference").zip(first.read<List<String>>("$.skipped[*].reason")),
        )
        s
            .generate()
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.batch").isEmpty)
            .andExpect(jsonPath("$.bills.length()").value(0))
            .andExpect(jsonPath("$.skipped.length()").value(3))
        s.c.preparer
            .post("$BILLS/$billed/discard", """{"reason":"Horas mal cargadas"}""", ifMatch(version(s.c, billed)))
            .andExpect(status().isOk)
        s
            .generate()
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.batch.number").value("FM-2026-000003"))
            .andExpect(jsonPath("$.bills[0].contract.reference").value("CT-1"))
        assertEquals(
            listOf("FM-2026-000001", "FM-2026-000002", "FM-2026-000003"),
            s.c.query("SELECT number FROM billing_batch ORDER BY number").map { it["number"] },
        )
        assertEquals(4, auditEvents(s.c.tenant, "billing_batch.generate").size, "the empty generation is audited too")
    }

    @Test
    fun `TC-BIL-004-05 refusals`() {
        val s = Standard(validateQ1 = false)
        s.c.open("Q1", "2026-11")
        s
            .generate()
            .expectError(409, "BIL_HOURS_NOT_VALIDATED")
            .andExpect(jsonPath("$.params.from").value("2026-11-01"))
            .andExpect(jsonPath("$.params.to").value("2026-11-15"))
        val unbilled = s.c.contract(s.customer, "CT-M", frequency = null)
        s.c.rental(unbilled, 1, 1_000)
        s
            .generate(contracts = listOf(unbilled.id))
            .expectError(422, "BIL_CONTRACT_NOT_BILLABLE")
            .andExpect(jsonPath("$.params.reason").value("NO_FREQUENCY"))
            .andExpect(jsonPath("$.params.contract").value("CT-M"))
        val rentals = s.c.contract(s.customer, "CT-R")
        s.c.rental(rentals, 1, 1_000)
        // A contract of rentals alone needs no validated day.
        val bill = s.generate(contracts = listOf(rentals.id)).andExpect(status().isCreated).billId()
        s
            .generate(contracts = listOf(rentals.id))
            .expectError(409, "BIL_BILL_EXISTS")
            .andExpect(jsonPath("$.params.bill").value(bill))
        assertEquals(1L, s.c.query("SELECT count(*) AS n FROM billing_batch").single()["n"])
    }

    @Test
    fun `TC-BIL-004-06 two generations at once, and a reopening at once`() {
        val s = Standard()
        val pool = Executors.newFixedThreadPool(2)
        try {
            val start = CountDownLatch(1)
            // Each thread its own session (a TestClient is one browser, its cookies not shared across threads).
            val preparers = List(2) { s.c.client(BilPermissions.READ, BilPermissions.PREPARE) }
            val runs =
                preparers.map { preparer ->
                    pool.submit<Int> {
                        start.await()
                        s
                            .generate(by = preparer)
                            .andReturn()
                            .response.status
                    }
                }
            start.countDown()
            assertEquals(listOf(200, 201), runs.map { it.get(60, TimeUnit.SECONDS) }.sorted())
            assertEquals(1L, s.c.query("SELECT count(*) AS n FROM billing_bill").single()["n"])
            // The second quincena: a generation and the period's reopening together; one of them is refused.
            val q2 = s.c.validated("Q2", "2026-11")
            val version = s.c.periodVersion(q2)
            val go = CountDownLatch(1)
            val generation =
                pool.submit<ResultActions> {
                    go.await()
                    s.generate(half = "Q2")
                }
            val reopening =
                pool.submit<ResultActions> {
                    go.await()
                    s.c.validator.post("${BillingCompany.PERIODS}/$q2/reopen", """{"reason":"Corrección de horas"}""", ifMatch(version))
                }
            go.countDown()
            val g = generation.get(60, TimeUnit.SECONDS).andReturn().response
            val r = reopening.get(60, TimeUnit.SECONDS).andReturn().response
            if (g.status == 201) {
                assertEquals(409, r.status, r.contentAsString)
                assertEquals("PRL_NOVELTIES_IN_USE", JsonPath.read<String>(r.contentAsString, "$.code"))
                assertEquals("BILL", JsonPath.read<String>(r.contentAsString, "$.params.reason"))
            } else {
                assertEquals(409, g.status, g.contentAsString)
                assertEquals("BIL_HOURS_NOT_VALIDATED", JsonPath.read<String>(g.contentAsString, "$.code"))
                assertEquals(200, r.status, r.contentAsString)
            }
        } finally {
            pool.shutdown()
        }
    }

    @Test
    fun `UC-PRL-016 E4 the reopening refused while a live pre-invoice holds the days`() {
        val s = Standard()
        val id = s.generate().andExpect(status().isCreated).billId()
        val q1 = checkNotNull(s.q1)
        s.c.validator
            .post("${BillingCompany.PERIODS}/$q1/reopen", """{"reason":"Corrección de horas"}""", ifMatch(s.c.periodVersion(q1)))
            .expectError(409, "PRL_NOVELTIES_IN_USE")
            .andExpect(jsonPath("$.params.reason").value("BILL"))
        s.c.preparer
            .post("$BILLS/$id/discard", """{"reason":"Horas mal cargadas"}""", ifMatch(version(s.c, id)))
            .andExpect(status().isOk)
        s.c.validator
            .post("${BillingCompany.PERIODS}/$q1/reopen", """{"reason":"Corrección de horas"}""", ifMatch(s.c.periodVersion(q1)))
            .andExpect(status().isOk)
    }

    @Test
    fun `TC-BIL-004-07 body, key, permission, tenancy`() {
        val s = Standard(validateQ1 = false)
        val other = company()
        val foreign = other.contract(other.customer(), "CT-X")
        s
            .generate(month = "2026-12", half = "Q1")
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("month"))
        s.generate(month = "2025-12", half = "Q1").expectError(400, "VALIDATION_FAILED")
        s.generate(month = "2026-1", half = "Q1").expectError(400, "VALIDATION_FAILED")
        s
            .generate(half = "Q3")
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("half"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("NOT_ALLOWED_VALUE"))
        s
            .generate(contracts = listOf(s.contract.id, s.contract.id))
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("contractIds[1]"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("NOT_UNIQUE"))
        s.c.preparer
            .post(BATCHES, """{"month":"2026-11","half":"Q1","contractIds":["x"],"other":1}""", BillingCompany.key())
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors.length()").value(2))
        s
            .generate(contracts = listOf(foreign.id))
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("contractIds[0]"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("REFERENCE_NOT_FOUND"))
        s.c.preparer
            .post(BATCHES, """{"month":"2026-11","half":"Q1"}""")
            .expectError(400, "VALIDATION_FAILED")
        s.c
            .client("sale.read", "sale.create")
            .post(BATCHES, """{"month":"2026-11","half":"Q1"}""", BillingCompany.key())
            .andExpect(status().isForbidden)
        s.c.reviewer
            .post(BATCHES, """{"month":"2026-11","half":"Q1"}""", BillingCompany.key())
            .andExpect(status().isForbidden)
        assertEquals(0L, s.c.query("SELECT count(*) AS n FROM billing_batch").single()["n"])
    }

    @Test
    fun `TC-BIL-005-01 order and counts`() {
        val s = Standard()
        val one = s.generate().andExpect(status().isCreated).billId()
        val two = s.c.contract(s.customer, "CT-2")
        s.c.rental(two, 1, 1_000)
        val second = s.generate(contracts = listOf(two.id)).andExpect(status().isCreated)
        s.c.validated("Q2", "2026-11")
        s.generate(half = "Q2").andExpect(status().isCreated)
        review(s.c, one)
        s.c.preparer
            .post("$BILLS/${second.billId()}/discard", """{"reason":"Horas mal cargadas"}""", ifMatch(1))
            .andExpect(status().isOk)
        val list =
            s.c.reader
                .get(BATCHES)
                .andExpect(status().isOk)
        // Two batches end on the 15th: the later number first.
        assertEquals(listOf("FM-2026-000003", "FM-2026-000002", "FM-2026-000001"), list.read<List<String>>("$.items[*].number"))
        assertEquals(listOf("DESCARTADA"), list.read<List<String>>("$.items[1].bills[*].status"))
        assertEquals(listOf(1), list.read<List<Int>>("$.items[1].bills[*].count"))
        assertEquals(listOf(45_000), list.read<List<Int>>("$.items[1].bills[*].total"))
        assertEquals(listOf("REVISADA"), list.read<List<String>>("$.items[2].bills[*].status"))
        assertEquals(listOf("BORRADOR"), list.read<List<String>>("$.items[0].bills[*].status"))
        assertEquals(
            listOf("FM-2026-000001", "FM-2026-000002", "FM-2026-000003"),
            s.c.reader
                .get(BATCHES, "sort" to "number")
                .read<List<String>>("$.items[*].number"),
        )
        assertEquals(
            0,
            s.c.reader
                .get(BATCHES, "from" to "2025-01-01", "to" to "2025-12-31")
                .read<List<Any>>("$.items")
                .size,
        )
    }

    @Test
    fun `TC-BIL-005-02 parameters, permission, tenancy`() {
        val b = Standard()
        b.generate().andExpect(status().isCreated)
        val a = company()
        a.reader.get(BATCHES, "from" to "x").expectError(400, "QUERY_PARAM_INVALID")
        a.reader.get(BATCHES, "sort" to "total").expectError(400, "SORT_FIELD_INVALID")
        a.reader.get(BATCHES, "other" to "1").expectError(400, "QUERY_PARAM_INVALID")
        a.client("sale.read").get(BATCHES).andExpect(status().isForbidden)
        assertEquals(
            0,
            a.reader
                .get(BATCHES)
                .read<List<Any>>("$.items")
                .size,
        )
    }

    @Test
    fun `TC-BIL-004-09 one live pre-invoice per day of a contract`() {
        val c = company()
        val customer = c.customer()
        val contract = c.contract(customer, "CT-F")
        c.rental(contract, 1, 1_000)
        val fortnight = generate(c, "2026-11", "Q2", listOf(contract.id), c.preparer).andExpect(status().isCreated).billId()
        // The contract turns monthly with its second fortnight still live: the month overlaps it, so it is billed already.
        c.owner("UPDATE customer_contract SET frequency = 'MENSUAL', version = version + 1 WHERE id = '${contract.id}'")
        generate(c, "2026-11", null, listOf(contract.id), c.preparer)
            .expectError(409, "BIL_BILL_EXISTS")
            .andExpect(jsonPath("$.params.bill").value(fortnight))
        val all = generate(c, "2026-11", null, null, c.preparer).andExpect(status().isOk).andExpect(jsonPath("$.batch").isEmpty)
        assertEquals(listOf("BILLED"), all.read<List<String>>("$.skipped[*].reason"))

        // The database refuses the same to the owner: an overlapping live pre-invoice, and one of another frequency.
        val monthly = java.util.UUID.randomUUID()
        val fortnightly = java.util.UUID.randomUUID()
        c.owner(
            "INSERT INTO billing_batch (id, tenant_id, number, frequency, period_start, period_end, created_by) VALUES " +
                "('$monthly', '${c.tenant}', 'FM-2026-000901', 'MENSUAL', '2026-11-01', '2026-11-30', '${java.util.UUID.randomUUID()}')",
            "INSERT INTO billing_batch (id, tenant_id, number, frequency, period_start, period_end, created_by) VALUES " +
                "('$fortnightly', '${c.tenant}', 'FM-2026-000902', 'QUINCENAL', '2026-10-01', '2026-10-15', '${java.util.UUID.randomUUID()}')",
        )

        fun bill(
            batch: java.util.UUID,
            from: String,
            to: String,
        ): String {
            val who = java.util.UUID.randomUUID()
            return "INSERT INTO billing_bill (id, tenant_id, batch_id, contract_id, customer_id, period_start, period_end, invoice_date, " +
                "description, total, generated_by, created_by, updated_by) VALUES ('${java.util.UUID.randomUUID()}', '${c.tenant}', " +
                "'$batch', '${contract.id}', '${customer.id}', '$from', '$to', '$to', 'Servicios', 0, '$who', '$who', '$who')"
        }
        assertEquals("23514", c.refused(bill(monthly, "2026-11-01", "2026-11-30")), "overlaps the live fortnight")
        assertEquals("23514", c.refused(bill(fortnightly, "2026-10-01", "2026-10-15")), "a fortnight's batch, a monthly contract")
    }
}
