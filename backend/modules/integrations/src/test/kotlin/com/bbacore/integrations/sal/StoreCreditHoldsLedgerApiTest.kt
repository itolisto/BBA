package com.bbacore.integrations.sal

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/**
 * UC-SAL-057 to UC-SAL-059 and the void of a batch's receipt (V270 build, track T-AR slice A2; BR-SAL-047, BR-SAL-048, BR-SAL-049):
 * a held invoice is reconciled, the ledger of an associate and its workbook, and what happens after a receipt of the batch is voided.
 * Every associate is invented.
 */
class StoreCreditHoldsLedgerApiTest : StoreCreditBatchFixture() {
    private val reconcile = "/api/v1/sales/%s/store-credit/reconcile"

    private fun SalesCompany.planVersion(sale: String): Long =
        query("SELECT version FROM sale_store_credit WHERE sale_id = ?::uuid", sale).single()["version"].long()

    private fun SalesCompany.ordinaryReceipt(
        sale: String,
        customer: UUID,
        amount: Long,
    ) {
        val d = desk(this)
        d.record(d.body(listOf(sale to amount), customer = customer, form = "TRANSFERENCIA", bank = bank)).andExpect(status().isCreated)
    }

    @Test
    fun `TC-SAL-057-02 an outside payment holds the invoice until it is reconciled, TC-SAL-057-05 and again after another`() {
        val c = twoYears()
        val f = Fixture(c)
        c.ordinaryReceipt(f.saleOne, f.one, 30_000)
        val held = c.preparer().get("$batches/preview", "month" to c.month()).andExpect(status().isOk)
        held.andExpect(jsonPath("$.holds[0].reasons[0]").value("OUTSIDE_PAYMENT"))
        held.andExpect(jsonPath("$.holds[0].part").value("WHOLE"))
        held.andExpect(jsonPath("$.associates.length()").value(1))

        val path = reconcile.format(f.saleOne)
        val body = """{"kind":"OUTSIDE_PAYMENT","groceriesOutside":20000,"souvenirsOutside":10000,"reason":"Pagó en caja"}"""
        c
            .preparer()
            .post(
                path,
                body,
                ifMatch(c.planVersion(f.saleOne)),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.planVersion").value(2))
        // The outside money took Abarrotes 20000 and the Souvenirs instalment that was due: the associate is sent what is left.
        val lifted = c.preparer().get("$batches/preview", "month" to c.month()).andExpect(status().isOk)
        lifted.andExpect(jsonPath("$.holds.length()").value(0))
        lifted.andExpect(jsonPath("$.associates[0].employeeCode").value("DEMO-T001"))
        lifted.andExpect(jsonPath("$.associates[0].groceries").value(80_000))
        lifted.andExpect(jsonPath("$.associates[0].souvenirs").value(0))
        assertEquals(1L, c.query("SELECT count(*) AS n FROM sale_store_credit_reconciliation").single()["n"].long())

        // Another ordinary receipt: the outside movements differ from the ones reconciled, so the hold comes back.
        c.ordinaryReceipt(f.saleOne, f.one, 5_000)
        c.preparer().get("$batches/preview", "month" to c.month()).andExpect(jsonPath("$.holds[0].reasons[0]").value("OUTSIDE_PAYMENT"))
    }

    @Test
    fun `TC-SAL-057-06 what cannot be reconciled, TC-SAL-057-08 versions and permission`() {
        val c = twoYears()
        val f = Fixture(c)
        val path = reconcile.format(f.saleTwo)
        val body = """{"kind":"OUTSIDE_PAYMENT","groceriesOutside":0,"souvenirsOutside":0,"reason":"Sin movimientos"}"""
        // The sale is not held: nothing to lift.
        c.preparer().post(path, body, ifMatch(c.planVersion(f.saleTwo))).expectError(422, "SAL_STORE_CREDIT_HOLD_INVALID")
        c.ordinaryReceipt(f.saleTwo, f.two, 5_000)
        val outside = """{"kind":"OUTSIDE_PAYMENT","groceriesOutside":5000,"souvenirsOutside":0,"reason":"Pagó en caja"}"""
        c.preparer().post(path, outside, ifMatch(99)).expectError(412, "VERSION_CONFLICT")
        c.preparer().post(path, outside).expectError(428, "VERSION_REQUIRED")
        c.applier().post(path, outside, ifMatch(c.planVersion(f.saleTwo))).expectError(403, "AUTH_FORBIDDEN")
        // Outside money above what was collected outside (5000), though within the invoice's group.
        val over = """{"kind":"OUTSIDE_PAYMENT","groceriesOutside":6000,"souvenirsOutside":0,"reason":"Pagó en caja"}"""
        c.preparer().post(path, over, ifMatch(c.planVersion(f.saleTwo))).expectError(422, "SAL_STORE_CREDIT_HOLD_INVALID")
        // Outside money above the invoice's group.
        val above = """{"kind":"OUTSIDE_PAYMENT","groceriesOutside":20001,"souvenirsOutside":0,"reason":"Pagó en caja"}"""
        c.preparer().post(path, above, ifMatch(c.planVersion(f.saleTwo))).expectError(422, "SAL_STORE_CREDIT_HOLD_INVALID")
        val short = """{"kind":"OUTSIDE_PAYMENT","groceriesOutside":5000,"souvenirsOutside":0,"reason":"abc"}"""
        c.preparer().post(path, short, ifMatch(c.planVersion(f.saleTwo))).andExpect(status().isBadRequest)
        c.preparer().post(path, outside, ifMatch(c.planVersion(f.saleTwo))).andExpect(status().isOk)
        // The database keeps the reconciliation: never changed or deleted.
        assertNotNull(c.ownerError("UPDATE sale_store_credit_reconciliation SET reason = 'Otro motivo'"))
        assertNotNull(c.ownerError("DELETE FROM sale_store_credit_reconciliation"))
    }

    @Test
    fun `TC-SAL-057-04 instalments set by hand for a third purchase of Souvenirs`() {
        val c = twoYears()
        c.rates(socio = 0)
        c.matrixInForce()
        val so = c.item(40_000, c.klass("SO"))
        val socio = c.associate("DEMO-T003")
        val first = c.sold(socio, c.line(so))
        val second = c.sold(socio, c.line(so))
        val third = c.sold(socio, c.line(so))
        c.withoutPayrollPlans(first, second, third)
        moveToMidMonth(1)
        val preview = c.preparer().get("$batches/preview", "month" to c.month()).andExpect(status().isOk)
        preview.andExpect(jsonPath("$.holds[0].reasons[0]").value("THIRD_PURCHASE"))
        preview.andExpect(jsonPath("$.holds[0].part").value("SOUVENIRS"))
        // The first two purchases: the first instalment of 4 (10000) and of 2 (20000).
        preview.andExpect(jsonPath("$.associates[0].souvenirs").value(30_000))
        val path = reconcile.format(third)
        val body = """{"kind":"THIRD_PURCHASE","instalments":5,"reason":"Plazo acordado por la Gerencia"}"""
        c.preparer().post(path, body, ifMatch(c.planVersion(third))).andExpect(status().isOk)
        val plan = c.query("SELECT instalments, matrix_id, turn FROM sale_store_credit WHERE sale_id = ?::uuid", third).single()
        assertEquals(5, plan["instalments"].long().toInt())
        c
            .preparer()
            .get("$batches/preview", "month" to c.month())
            .andExpect(jsonPath("$.associates[0].souvenirs").value(38_000))
            .andExpect(jsonPath("$.holds.length()").value(0))
        // Set once: a second reconciliation of the instalments is refused.
        c.preparer().post(path, body, ifMatch(c.planVersion(third))).expectError(422, "SAL_STORE_CREDIT_HOLD_INVALID")
    }

    @Test
    fun `TC-SAL-058-01 the ledger of an associate and TC-SAL-059-01 its workbook`() {
        val c = twoYears()
        val f = Fixture(c)
        val batch = c.emit()
        c.load(batch, rows(Triple("DEMO-T001", 100_000, 5_000), Triple("DEMO-T002", 20_000, 0))).andExpect(status().isOk)
        c.apply(batch, 125_000).andExpect(status().isOk)

        val ledger =
            c.preparer().get("/api/v1/store-credit/ledger", "month" to c.month(), "customerId" to f.one.toString()).andExpect(status().isOk)
        ledger.andExpect(jsonPath("$.employeeCode").value("DEMO-T001"))
        ledger.andExpect(jsonPath("$.plans[0].purchase").value("PRIMERA"))
        ledger.andExpect(jsonPath("$.plans[0].lines.length()").value(5))
        // Abarrotes paid whole; Souvenirs 5000 of the first instalment of 10000 (4 instalments of 10000).
        ledger.andExpect(jsonPath("$.totals.groceriesScheduled").value(100_000))
        ledger.andExpect(jsonPath("$.totals.groceriesPaid").value(100_000))
        ledger.andExpect(jsonPath("$.totals.souvenirsScheduled").value(40_000))
        ledger.andExpect(jsonPath("$.totals.souvenirsPaid").value(5_000))
        ledger.andExpect(jsonPath("$.totals.souvenirsDue").value(5_000))
        ledger.andExpect(jsonPath("$.payments.length()").value(2))
        c.preparer().get("/api/v1/store-credit/ledger", "customerId" to "x").andExpect(status().isBadRequest)
        c.preparer().get("/api/v1/store-credit/ledger", "customerId" to UUID.randomUUID().toString()).expectError(404, "RESOURCE_NOT_FOUND")
        signedIn(
            c.tenant,
            "sale.read",
        ).get("/api/v1/store-credit/ledger", "customerId" to f.one.toString()).expectError(403, "AUTH_FORBIDDEN")

        val file =
            c
                .preparer()
                .get(
                    "/api/v1/store-credit/ledger.xlsx",
                    "month" to c.month(),
                    "customerId" to f.one.toString(),
                ).andExpect(status().isOk)
                .andReturn()
                .response
        assertEquals("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", file.contentType)
        assertTrue(file.contentAsByteArray.size > 100 && file.contentAsByteArray[0] == 'P'.code.toByte())
    }

    @Test
    fun `TC-SAL-056-16 one reference claim, TC-SAL-056-17 a void puts the lines back, TC-SAL-056-18 its applier cannot void`() {
        val c = twoYears()
        val f = Fixture(c)
        val batch = c.emit()
        c.load(batch, rows(Triple("DEMO-T001", 100_000, 10_000), Triple("DEMO-T002", 20_000, 0))).andExpect(status().isOk)
        val applier = signedIn(c.tenant, "store_credit.read", "store_credit.post", "bank.read", "receipt.void", "receipt.read", "sale.read")
        c.apply(batch, 130_000, by = applier, reference = "TRF-77120").andExpect(status().isOk)
        val claims = c.query("SELECT document_type, count(*) AS n FROM bank_reference GROUP BY document_type")
        assertEquals(mapOf("STORE_CREDIT_BATCH" to 1L), claims.associate { it["document_type"] as String to it["n"].long() })
        // The same reference by the ordinary form into the same account is a duplicate.
        val d = desk(c)
        d
            .record(d.body(listOf(f.saleOne to 1_000L), customer = f.one, form = "TRANSFERENCIA", bank = c.bank, reference = "TRF-77120"))
            .expectError(409, "TRE_REFERENCE_DUPLICATE")

        val receipt =
            c
                .query(
                    "SELECT id, version FROM receipt WHERE store_credit_batch_id = ?::uuid AND customer_id = ?::uuid",
                    batch,
                    f.one.toString(),
                ).single()
        // Whoever recorded the receipt, the person who applied the batch, cannot void it (BR-APR-007).
        applier
            .post("/api/v1/receipts/${receipt["id"]}/void", """{"reason":"Planilla mal aplicada"}""", ifMatch(receipt["version"]!!) + key())
            .expectError(422, "JRN_VOID_BY_AUTHOR")
        d.finance
            .post(
                "/api/v1/receipts/${receipt["id"]}/void",
                """{"reason":"Planilla mal aplicada"}""",
                ifMatch(receipt["version"]!!) + key(),
            ).andExpect(status().isOk)
        assertEquals("ANULADO", c.query("SELECT status FROM receipt WHERE id = ?::uuid", receipt["id"].toString()).single()["status"])
        assertEquals("APLICADA", c.query("SELECT status FROM store_credit_batch WHERE id = ?::uuid", batch).single()["status"])
        // The lines are due again: the next batch sees what the voided receipt had paid.
        val next = c.preparer().get("$batches/preview", "month" to c.month()).andExpect(status().isOk)
        next.andExpect(jsonPath("$.associates[0].employeeCode").value("DEMO-T001"))
        next.andExpect(jsonPath("$.associates[0].total").value(110_000))
    }

    @Test
    fun `TC-SAL-050-07 the outside split adds to what was collected outside, and a settled invoice is neither sent nor held`() {
        val c = twoYears()
        val f = Fixture(c)
        // 18000 of the associate's 20000 were collected by an ordinary receipt.
        c.ordinaryReceipt(f.saleTwo, f.two, 18_000)
        val path = reconcile.format(f.saleTwo)
        val none = """{"kind":"OUTSIDE_PAYMENT","groceriesOutside":0,"souvenirsOutside":0,"reason":"Se reparte según el recibo"}"""
        c.preparer().post(path, none, ifMatch(c.planVersion(f.saleTwo))).expectError(422, "SAL_STORE_CREDIT_HOLD_INVALID")
        val split = """{"kind":"OUTSIDE_PAYMENT","groceriesOutside":18000,"souvenirsOutside":0,"reason":"Se reparte según el recibo"}"""
        c.preparer().post(path, split, ifMatch(c.planVersion(f.saleTwo))).andExpect(status().isOk)
        val lifted = c.preparer().get("$batches/preview", "month" to c.month()).andExpect(status().isOk)
        lifted.andExpect(jsonPath("$.associates[?(@.employeeCode == 'DEMO-T002')].total").value(2_000))
        // The invoice is paid in full: no line and no hold, though the new receipt is an outside movement the reconciliation did not see.
        c.ordinaryReceipt(f.saleTwo, f.two, 2_000)
        val settled = c.preparer().get("$batches/preview", "month" to c.month()).andExpect(status().isOk)
        settled.andExpect(jsonPath("$.associates.length()").value(1))
        settled.andExpect(jsonPath("$.holds.length()").value(0))
    }
}
