package com.bbacore.integrations.sal

import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.YearMonth
import java.time.ZoneOffset
import java.util.UUID

/**
 * UC-SAL-057 A2 and UC-SAL-058 (V270 build, track T-AR slice A2; BR-SAL-047, BR-SAL-049): the ledger of an associate after the batches,
 * the outside money and the holds, its month, its parameters and a hold that follows a fiscal note. Every associate is invented.
 */
class StoreCreditLedgerApiTest : StoreCreditBatchFixture() {
    private val ledger = "/api/v1/store-credit/ledger"

    private fun SalesCompany.ledgerOf(
        customer: UUID,
        month: String = month(),
        by: com.bbacore.testsupport.TestClient = preparer(),
    ) = by.get(ledger, "month" to month, "customerId" to customer.toString())

    private fun ResultActions.list(path: String): List<Any> = JsonPath.read(body(), path)

    @Test
    fun `TC-SAL-058-02 the payments applied, and a voided receipt`() {
        val c = twoYears()
        val f = Fixture(c)
        val batch = c.emit()
        c.load(batch, rows(Triple("DEMO-T001", 100_000, 10_000), Triple("DEMO-T002", 20_000, 0))).andExpect(status().isOk)
        val applier = signedIn(c.tenant, "store_credit.read", "store_credit.post", "bank.read", "sale.read")
        c.apply(batch, 130_000, by = applier, reference = "TRF-58").andExpect(status().isOk)
        val saleNumber = c.query("SELECT number FROM sale WHERE id = ?::uuid", f.saleOne).single()["number"]
        val receipt =
            c
                .query(
                    "SELECT id, number, version FROM receipt WHERE store_credit_batch_id = ?::uuid AND customer_id = ?::uuid",
                    batch,
                    f.one.toString(),
                ).single()

        // One row per batch line paid: in the order of the batch month, receipt, sale and group (Abarrotes first).
        val paid = c.ledgerOf(f.one).andExpect(status().isOk)
        paid.andExpect(jsonPath("$.payments.length()").value(2))
        paid.andExpect(jsonPath("$.payments[0].batchId").value(batch))
        paid.andExpect(jsonPath("$.payments[0].batchMonth").value(c.month()))
        paid.andExpect(jsonPath("$.payments[0].receiptId").value(receipt["id"].toString()))
        paid.andExpect(jsonPath("$.payments[0].receiptNumber").value(receipt["number"]))
        paid.andExpect(jsonPath("$.payments[0].receiptDate").value(c.today().toString()))
        paid.andExpect(jsonPath("$.payments[0].receiptStatus").value("CONTABILIZADO"))
        paid.andExpect(jsonPath("$.payments[0].saleNumber").value(saleNumber))
        paid.andExpect(jsonPath("$.payments[0].group").value("AB"))
        paid.andExpect(jsonPath("$.payments[0].amount").value(100_000))
        paid.andExpect(jsonPath("$.payments[1].group").value("SO"))
        paid.andExpect(jsonPath("$.payments[1].amount").value(10_000))
        paid.andExpect(jsonPath("$.totals.groceriesPaid").value(100_000))
        paid.andExpect(jsonPath("$.totals.souvenirsPaid").value(10_000))
        paid.andExpect(jsonPath("$.totals.groceriesDue").value(0))
        paid.andExpect(jsonPath("$.totals.souvenirsDue").value(0))
        assertEquals(listOf(0), paid.list("$.plans[0].lines[?(@.group == 'AB')].left").map { (it as Number).toInt() })

        // The receipt is voided by another person: the payment is still listed, as ANULADO, and the lines are owed again.
        desk(c)
            .finance
            .post("/api/v1/receipts/${receipt["id"]}/void", """{"reason":"Planilla mal aplicada"}""", ifMatch(receipt["version"]!!) + key())
            .andExpect(status().isOk)
        val voided = c.ledgerOf(f.one).andExpect(status().isOk)
        voided.andExpect(jsonPath("$.payments.length()").value(2))
        voided.andExpect(jsonPath("$.payments[0].receiptStatus").value("ANULADO"))
        voided.andExpect(jsonPath("$.payments[1].receiptStatus").value("ANULADO"))
        voided.andExpect(jsonPath("$.payments[0].amount").value(100_000))
        voided.andExpect(jsonPath("$.totals.groceriesPaid").value(0))
        voided.andExpect(jsonPath("$.totals.souvenirsPaid").value(0))
        voided.andExpect(jsonPath("$.totals.groceriesDue").value(100_000))
        voided.andExpect(jsonPath("$.totals.souvenirsDue").value(10_000))
        voided.andExpect(jsonPath("$.plans[0].lines[?(@.group == 'AB')].paid").value(0))
        voided.andExpect(jsonPath("$.plans[0].lines[?(@.group == 'AB')].left").value(100_000))
        // The other associate's receipt stays.
        c
            .ledgerOf(f.two)
            .andExpect(jsonPath("$.payments[0].receiptStatus").value("CONTABILIZADO"))
            .andExpect(jsonPath("$.totals.groceriesPaid").value(20_000))
    }

    @Test
    fun `TC-SAL-058-03 the money outside the batches and the holds on the ledger`() {
        val c = twoYears()
        var third = ""
        val f =
            Fixture(c) { fixture ->
                val buyer = c.associate("DEMO-T003")
                c.sold(buyer, c.line(fixture.so))
                c.sold(buyer, c.line(fixture.so))
                third = c.sold(buyer, c.line(fixture.so))
            }
        val first = c.ledgerOf(f.one).andExpect(status().isOk)
        first.andExpect(jsonPath("$.plans[0].held.length()").value(0))

        // An ordinary receipt holds the invoice: listed with the hold, nothing yet collected by the batches.
        c.ordinaryReceipt(f.saleOne, f.one, 30_000)
        val held = c.ledgerOf(f.one).andExpect(status().isOk)
        held.andExpect(jsonPath("$.plans[0].held[0]").value("OUTSIDE_PAYMENT"))
        held.andExpect(jsonPath("$.payments.length()").value(0))

        // Reconciled: the split counts as collected, oldest instalment first, and the ledger shows no payment of a batch.
        c.reconcile(f.saleOne, outsideBody(20_000, 10_000)).andExpect(status().isOk)
        val lifted = c.ledgerOf(f.one).andExpect(status().isOk)
        lifted.andExpect(jsonPath("$.plans[0].held.length()").value(0))
        lifted.andExpect(jsonPath("$.payments.length()").value(0))
        lifted.andExpect(jsonPath("$.plans[0].lines[?(@.group == 'AB')].paid").value(20_000))
        lifted.andExpect(jsonPath("$.plans[0].lines[?(@.group == 'AB')].left").value(80_000))
        lifted.andExpect(jsonPath("$.plans[0].lines[?(@.group == 'SO' && @.instalment == 1)].paid").value(10_000))
        lifted.andExpect(jsonPath("$.plans[0].lines[?(@.group == 'SO' && @.instalment == 2)].paid").value(0))
        lifted.andExpect(jsonPath("$.totals.groceriesPaid").value(20_000))
        lifted.andExpect(jsonPath("$.totals.souvenirsPaid").value(10_000))
        lifted.andExpect(jsonPath("$.totals.groceriesDue").value(80_000))
        lifted.andExpect(jsonPath("$.totals.souvenirsDue").value(0))

        // Another receipt: held again.
        c.ordinaryReceipt(f.saleOne, f.one, 5_000)
        c.ledgerOf(f.one).andExpect(jsonPath("$.plans[0].held[0]").value("OUTSIDE_PAYMENT"))

        // A third purchase: its Souvenirs are held and carry no label until their instalments are set by hand.
        val buyer = UUID.fromString(c.query("SELECT customer_id FROM sale WHERE id = ?::uuid", third).single()["customer_id"].toString())
        val pending = c.ledgerOf(buyer).andExpect(status().isOk)
        pending.andExpect(jsonPath("$.plans.length()").value(3))
        pending.andExpect(jsonPath("$.plans[0].purchase").value("PRIMERA"))
        pending.andExpect(jsonPath("$.plans[1].purchase").value("SEGUNDA"))
        pending.andExpect(jsonPath("$.plans[2].purchase").value(null as String?))
        pending.andExpect(jsonPath("$.plans[2].held[0]").value("THIRD_PURCHASE"))
        pending.andExpect(jsonPath("$.plans[2].lines.length()").value(0))
        c
            .reconcile(
                third,
                """{"kind":"THIRD_PURCHASE","instalments":5,"reason":"Plazo acordado por la Gerencia"}""",
            ).andExpect(status().isOk)
        val set = c.ledgerOf(buyer).andExpect(status().isOk)
        set.andExpect(jsonPath("$.plans[2].purchase").value("PLAZO_ANTERIOR"))
        set.andExpect(jsonPath("$.plans[2].instalments").value(5))
        set.andExpect(jsonPath("$.plans[2].held.length()").value(0))
        set.andExpect(jsonPath("$.plans[2].lines.length()").value(5))
        set.andExpect(jsonPath("$.plans[2].lines[0].scheduled").value(8_000))
    }

    @Test
    fun `TC-SAL-058-04 the month cuts the plans and the amounts due, and defaults to the current one`() {
        val c = twoYears()
        val f = Fixture(c)
        val current = YearMonth.from(c.today())
        val batch = c.emit()
        c.load(batch, rows(Triple("DEMO-T001", 100_000, 10_000), Triple("DEMO-T002", 20_000, 0))).andExpect(status().isOk)
        c.apply(batch, 130_000).andExpect(status().isOk)

        // Before the plan's first month the plan is not listed, but what was paid is as of now, whatever the month.
        val before = c.ledgerOf(f.one, current.minusMonths(1).toString()).andExpect(status().isOk)
        before.andExpect(jsonPath("$.month").value(current.minusMonths(1).toString()))
        before.andExpect(jsonPath("$.plans.length()").value(0))
        before.andExpect(jsonPath("$.payments.length()").value(2))
        before.andExpect(jsonPath("$.totals.groceriesScheduled").value(0))
        before.andExpect(jsonPath("$.totals.souvenirsDue").value(0))

        // The batch's own month: the whole schedule is listed; what falls due on or before it is paid.
        val now = c.ledgerOf(f.one, current.toString()).andExpect(status().isOk)
        now.andExpect(jsonPath("$.plans.length()").value(1))
        now.andExpect(jsonPath("$.totals.souvenirsScheduled").value(40_000))
        now.andExpect(jsonPath("$.totals.souvenirsPaid").value(10_000))
        now.andExpect(jsonPath("$.totals.souvenirsDue").value(0))

        // Two months later two more instalments fall due: the totals' `due` follows the month, the lines do not change.
        val later = c.ledgerOf(f.one, current.plusMonths(2).toString()).andExpect(status().isOk)
        later.andExpect(jsonPath("$.totals.souvenirsScheduled").value(40_000))
        later.andExpect(jsonPath("$.totals.souvenirsPaid").value(10_000))
        later.andExpect(jsonPath("$.totals.souvenirsDue").value(20_000))
        later.andExpect(jsonPath("$.totals.groceriesDue").value(0))
        assertEquals(5, later.list("$.plans[0].lines[*]").size)

        // An associate with no credit sale: empty, no error (A4).
        val none = c.associate("DEMO-T010")
        c
            .ledgerOf(none)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.plans.length()").value(0))
            .andExpect(jsonPath("$.payments.length()").value(0))
            .andExpect(jsonPath("$.totals.groceriesScheduled").value(0))
            .andExpect(jsonPath("$.totals.souvenirsDue").value(0))

        // The default: the current month in Guatemala, not in UTC.
        clock.setTo(
            YearMonth
                .from(c.today())
                .plusMonths(1)
                .atDay(1)
                .atTime(2, 0)
                .toInstant(ZoneOffset.UTC),
        )
        val guatemala = YearMonth.from(c.today())
        c
            .preparer()
            .get(
                ledger,
                "customerId" to f.one.toString(),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.month").value(guatemala.toString()))
        c
            .preparer()
            .get("$ledger.xlsx", "customerId" to f.one.toString())
            .andExpect(status().isOk)
            .andExpect(
                org.springframework.test.web.servlet.result.MockMvcResultMatchers.header().string(
                    "Content-Disposition",
                    "attachment; filename=\"cedula-DEMO-T001-$guatemala.xlsx\"",
                ),
            )
    }

    @Test
    fun `TC-SAL-058-05 the ledger's parameters, customer, company and permission`() {
        val c = twoYears()
        val f = Fixture(c)
        val reader = c.preparer()
        val id = f.one.toString()
        reader.get(ledger).expectError(400, "QUERY_PARAM_INVALID").andExpect(jsonPath("$.params.param").value("customerId"))
        reader
            .get(
                ledger,
                "customerId" to "x",
            ).expectError(400, "QUERY_PARAM_INVALID")
            .andExpect(jsonPath("$.params.param").value("customerId"))
        reader
            .get(ledger, "customerId" to id, "customerId" to id)
            .expectError(400, "QUERY_PARAM_INVALID")
            .andExpect(jsonPath("$.params.param").value("customerId"))
        for (bad in listOf("2026-13", "2025-12", "abc", "2027-1")) {
            reader
                .get(ledger, "customerId" to id, "month" to bad)
                .expectError(400, "QUERY_PARAM_INVALID")
                .andExpect(jsonPath("$.params.param").value("month"))
        }
        reader
            .get(ledger, "customerId" to id, "month" to "2027-01", "month" to "2027-02")
            .expectError(400, "QUERY_PARAM_INVALID")
            .andExpect(jsonPath("$.params.param").value("month"))
        // Another parameter is ignored.
        reader.get(ledger, "customerId" to id, "x" to "1").andExpect(status().isOk).andExpect(jsonPath("$.employeeCode").value("DEMO-T001"))
        // Unknown, not an associate, another company's.
        reader.get(ledger, "customerId" to UUID.randomUUID().toString()).expectError(404, "RESOURCE_NOT_FOUND")
        reader.get(ledger, "customerId" to c.credit.toString()).expectError(404, "RESOURCE_NOT_FOUND")
        val other = twoYears()
        other.preparer().get(ledger, "customerId" to id).expectError(404, "RESOURCE_NOT_FOUND")
        reader.get(ledger, "customerId" to other.associate("DEMO-T001").toString()).expectError(404, "RESOURCE_NOT_FOUND")
        // The permission.
        signedIn(c.tenant, "sale.read")
            .get(ledger, "customerId" to id)
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("store_credit.read"))
        signedIn(c.tenant, "store_credit.prepare").get(ledger, "customerId" to id).expectError(403, "AUTH_FORBIDDEN")
        client().get(ledger, "customerId" to id).expectError(401, "AUTH_UNAUTHENTICATED")
    }

    @Test
    fun `TC-SAL-057-03 an invoice changed by a fiscal note is held until it is reconciled, a debit note included`() {
        val c = twoYears()
        val f = Fixture(c)
        val n = SaleNoteDesk(c) { permissions -> signedIn(c.tenant, *permissions) }

        // A credit note on the second associate's invoice, authorised after the sale: the invoice is held `CHANGED`.
        val credit = n.requested(n.body(f.saleTwo, n.lines(1 to 5_000L)))
        n.authorized(credit)
        val held = c.preview().andExpect(status().isOk)
        held.andExpect(jsonPath("$.holds[?(@.saleId == '${f.saleTwo}')].reasons[0]").value("CHANGED"))
        held.andExpect(jsonPath("$.holds[?(@.saleId == '${f.saleTwo}')].part").value("WHOLE"))
        held.andExpect(jsonPath("$.holds[?(@.saleId == '${f.saleTwo}')].liftable").value(true))
        held.andExpect(jsonPath("$.associates.length()").value(1))
        // The manager states the split of what was settled outside: at most what the note took (the 5000 of its balance).
        c
            .reconcile(f.saleTwo, """{"kind":"CHANGED","groceriesOutside":6000,"souvenirsOutside":0,"reason":"Nota de crédito"}""")
            .expectError(422, "SAL_STORE_CREDIT_HOLD_INVALID")
            .andExpect(jsonPath("$.params.reason").value("OUTSIDE_TOTAL"))
        c
            .reconcile(f.saleTwo, """{"kind":"CHANGED","groceriesOutside":0,"souvenirsOutside":0,"reason":"Nota de crédito"}""")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.kind").value("CHANGED"))
        // Lifted: the associate is sent what the invoice still owes (the credit note's 5000 is not collected twice).
        val lifted = c.preview().andExpect(status().isOk)
        lifted.andExpect(jsonPath("$.holds.length()").value(0))
        lifted.andExpect(jsonPath("$.associates[?(@.employeeCode == 'DEMO-T002')].total").value(15_000))

        // A debit note on the first associate's invoice also holds it, and any outside kind with nothing outside lifts it.
        val debit = n.debitRequested(n.debitBody(f.saleOne, n.lines(1 to 10_000L)))
        n.authorized(debit)
        val debited = c.preview().andExpect(status().isOk)
        debited.andExpect(jsonPath("$.holds[?(@.saleId == '${f.saleOne}')].reasons[0]").value("CHANGED"))
        debited.andExpect(jsonPath("$.associates.length()").value(1))
        c.reconcile(f.saleOne, outsideBody(0, 0)).andExpect(status().isOk)
        val after = c.preview().andExpect(status().isOk)
        after.andExpect(jsonPath("$.holds.length()").value(0))
        after.andExpect(jsonPath("$.associates.length()").value(2))
        after.andExpect(jsonPath("$.associates[?(@.employeeCode == 'DEMO-T001')].total").value(110_000))

        // A later note holds the invoice again: the reconciliation covered the movements of its moment only.
        val second = n.debitRequested(n.debitBody(f.saleOne, n.lines(1 to 2_000L)))
        n.authorized(second)
        c.preview().andExpect(jsonPath("$.holds[?(@.saleId == '${f.saleOne}')].reasons[0]").value("CHANGED"))
        assertEquals(2L, c.query("SELECT count(*) AS n FROM sale_store_credit_reconciliation").single()["n"].long())
    }
}
