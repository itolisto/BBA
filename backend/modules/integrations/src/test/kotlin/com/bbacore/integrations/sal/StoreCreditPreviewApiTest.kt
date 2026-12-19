package com.bbacore.integrations.sal

import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.core.env.Environment
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.YearMonth
import java.time.ZoneOffset
import java.util.UUID

/**
 * UC-SAL-050, UC-SAL-052 and UC-SAL-053 (V270 build, track T-AR slice A2; BR-SAL-047, BR-SAL-048): the month's preview, a batch's page
 * and the emission, read through the API only (B-030). Every associate is invented.
 */
class StoreCreditPreviewApiTest : StoreCreditBatchFixture() {
    @Autowired
    private lateinit var environment: Environment

    private fun ResultActions.allocated(associate: Int): List<Int> = read("$.associates[$associate].lines[*].allocated")

    // ---- UC-SAL-050 ---------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-SAL-050-03 a reconciliation lifts a hold and a new receipt holds the invoice again`() {
        val c = twoYears()
        val f = Fixture(c) { c.sold(c.associate("DEMO-T003"), c.line(c.product("SERVICIO", 20_000))) }
        // A mixed invoice (`other` above 0) is held whole and never liftable (A2).
        val mixed = c.preview().andExpect(status().isOk)
        mixed.andExpect(jsonPath("$.holds.length()").value(1))
        mixed.andExpect(jsonPath("$.holds[0].reasons[0]").value("OTHER"))
        mixed.andExpect(jsonPath("$.holds[0].part").value("WHOLE"))
        mixed.andExpect(jsonPath("$.holds[0].liftable").value(false))
        mixed.andExpect(jsonPath("$.associates.length()").value(2))

        // An ordinary receipt after the plan holds the first associate's invoice whole: it is out of the figures, with its plan's version.
        c.ordinaryReceipt(f.saleOne, f.one, 30_000)
        val held = c.preview().andExpect(status().isOk)
        held.andExpect(jsonPath("$.canEmit").value(true))
        held.andExpect(jsonPath("$.associates.length()").value(1))
        held.andExpect(jsonPath("$.associates[0].employeeCode").value("DEMO-T002"))
        held.andExpect(jsonPath("$.totals.total").value(20_000))
        val hold = held.andExpect(jsonPath("$.holds.length()").value(2))
        hold.andExpect(jsonPath("$.holds[?(@.saleId == '${f.saleOne}')].reasons[0]").value("OUTSIDE_PAYMENT"))
        hold.andExpect(jsonPath("$.holds[?(@.saleId == '${f.saleOne}')].part").value("WHOLE"))
        hold.andExpect(jsonPath("$.holds[?(@.saleId == '${f.saleOne}')].planVersion").value(1))
        hold.andExpect(jsonPath("$.holds[?(@.saleId == '${f.saleOne}')].liftable").value(true))
        hold.andExpect(jsonPath("$.holds[?(@.saleId == '${f.saleOne}')].customerCode").isNotEmpty)

        // The mixed invoice's hold is never lifted: the reconciliation is refused (E3).
        val mixedSale = c.query("SELECT sale_id FROM sale_store_credit WHERE other > 0").single()["sale_id"].toString()
        c
            .reconcile(mixedSale, outsideBody(0, 0))
            .expectError(422, "SAL_STORE_CREDIT_HOLD_INVALID")
            .andExpect(jsonPath("$.params.reason").value("NOT_LIFTABLE"))

        // The reconciliation lifts the hold: the associate is sent what is left, and the plan's version moves.
        c.reconcile(f.saleOne, outsideBody(20_000, 10_000)).andExpect(status().isOk).andExpect(jsonPath("$.planVersion").value(2))
        val lifted = c.preview().andExpect(status().isOk)
        lifted.andExpect(jsonPath("$.holds.length()").value(1))
        lifted.andExpect(jsonPath("$.associates.length()").value(2))
        lifted.andExpect(jsonPath("$.associates[0].employeeCode").value("DEMO-T001"))
        lifted.andExpect(jsonPath("$.associates[0].groceries").value(80_000))
        lifted.andExpect(jsonPath("$.associates[0].souvenirs").value(0))

        // Another receipt: the outside movements differ from the reconciled ones, so it is held again, at the new version.
        c.ordinaryReceipt(f.saleOne, f.one, 5_000)
        val again = c.preview().andExpect(status().isOk)
        again.andExpect(jsonPath("$.holds[?(@.saleId == '${f.saleOne}')].reasons[0]").value("OUTSIDE_PAYMENT"))
        again.andExpect(jsonPath("$.holds[?(@.saleId == '${f.saleOne}')].planVersion").value(2))
        again.andExpect(jsonPath("$.associates.length()").value(1))
    }

    @Test
    fun `TC-SAL-050-04 canEmit over the states of the batches and the months`() {
        val c = twoYears()
        Fixture(c)
        val current = YearMonth.from(c.today())

        // Nothing is due before the sales' first month; the next month is not yet the batch's (after the current one).
        c
            .preview(current.minusMonths(1).toString())
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.associates.length()").value(0))
            .andExpect(jsonPath("$.canEmit").value(false))
            .andExpect(jsonPath("$.batch").value(null as String?))
        c
            .preview(current.plusMonths(1).toString())
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.associates.length()").value(2))
            .andExpect(jsonPath("$.canEmit").value(false))
        c.preview().andExpect(jsonPath("$.canEmit").value(true)).andExpect(jsonPath("$.batch").value(null as String?))

        // An emitted batch: the month has its batch, and no other can be emitted while it waits.
        val first = c.emit()
        c
            .preview()
            .andExpect(jsonPath("$.canEmit").value(false))
            .andExpect(jsonPath("$.batch.id").value(first))
            .andExpect(jsonPath("$.batch.status").value("EMITIDA"))
        c
            .preview(
                current.plusMonths(1).toString(),
            ).andExpect(jsonPath("$.canEmit").value(false))
            .andExpect(jsonPath("$.batch").value(null as String?))

        // Applied: still no emission for that month, and the next month is not the current one yet.
        c.settle(first)
        c.preview().andExpect(jsonPath("$.canEmit").value(false)).andExpect(jsonPath("$.batch.status").value("APLICADA"))
        c.preview(current.plusMonths(1).toString()).andExpect(jsonPath("$.canEmit").value(false))

        // The next month arrives: it follows the last emitted month and something is due (the Souvenirs' second instalment).
        moveToMidMonth(1)
        c.preview().andExpect(jsonPath("$.canEmit").value(true)).andExpect(jsonPath("$.associates.length()").value(1))
        // A month before the last emitted one is still answered, from the live data, with its batch and no emission (A3).
        c
            .preview(current.toString())
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.canEmit").value(false))
            .andExpect(jsonPath("$.batch.id").value(first))
            .andExpect(jsonPath("$.batch.status").value("APLICADA"))
        val second = c.emit()
        c.preview().andExpect(jsonPath("$.canEmit").value(false)).andExpect(jsonPath("$.batch.id").value(second))
        c.preview(current.toString()).andExpect(jsonPath("$.canEmit").value(false)).andExpect(jsonPath("$.batch.id").value(first))

        // A company with nothing due cannot emit.
        val empty = twoYears()
        empty
            .preview()
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.canEmit").value(false))
            .andExpect(jsonPath("$.associates.length()").value(0))
            .andExpect(jsonPath("$.holds.length()").value(0))
            .andExpect(jsonPath("$.totals.total").value(0))
    }

    @Test
    fun `TC-SAL-050-05 the default month by Guatemala's date, the parameters and the permission`() {
        val c = twoYears()
        Fixture(c)
        // 02:00 UTC of the 1st is 20:00 of the last day of the month before, in Guatemala: its month is still the earlier one.
        val guatemala = YearMonth.from(c.today())
        clock.setTo(
            guatemala
                .plusMonths(1)
                .atDay(1)
                .atTime(2, 0)
                .toInstant(ZoneOffset.UTC),
        )
        assertEquals(guatemala, YearMonth.from(c.today()))
        val reader = c.preparer()
        reader.get("$batches/preview").andExpect(status().isOk).andExpect(jsonPath("$.month").value(guatemala.toString()))
        reader.get("$batches/preview", "month" to "").andExpect(status().isOk).andExpect(jsonPath("$.month").value(guatemala.toString()))
        reader
            .get("$batches/preview", "month" to "2027-01", "other" to "x")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.month").value("2027-01"))

        for (bad in listOf("2026-13", "2025-12", "abc", "2027-1", "2027-01-01", "2026-00")) {
            reader
                .get("$batches/preview", "month" to bad)
                .expectError(400, "QUERY_PARAM_INVALID")
                .andExpect(jsonPath("$.params.param").value("month"))
        }
        reader
            .get("$batches/preview", "month" to "2027-01", "month" to "2027-02")
            .expectError(400, "QUERY_PARAM_INVALID")
            .andExpect(jsonPath("$.params.param").value("month"))

        signedIn(c.tenant, "sale.read")
            .get("$batches/preview")
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("store_credit.read"))
        c.applier().get("$batches/preview").andExpect(status().isOk)
        client().get("$batches/preview").expectError(401, "AUTH_UNAUTHENTICATED")
    }

    @Test
    fun `TC-SAL-050-06 the preview is the company's own`() {
        val c = twoYears()
        Fixture(c)
        val month = c.month()
        val first = c.emit()
        val other = twoYears()
        // A company with no sales sees nothing of the first one's batch or associates.
        other
            .preview()
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.batch").value(null as String?))
            .andExpect(jsonPath("$.associates.length()").value(0))
            .andExpect(jsonPath("$.holds.length()").value(0))
            .andExpect(jsonPath("$.canEmit").value(false))
        // A second company with the same codes (`DEMO-T001`, `DEMO-T002`) has its own figures, not the sum of both.
        val third = twoYears()
        Fixture(third)
        third
            .preview()
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.associates.length()").value(2))
            .andExpect(jsonPath("$.totals.total").value(130_000))
            .andExpect(jsonPath("$.batch").value(null as String?))
            .andExpect(jsonPath("$.canEmit").value(true))
        val own = third.emit()
        assertTrue(own != first)
        third.preview().andExpect(jsonPath("$.batch.id").value(own))
        c.preview(month).andExpect(jsonPath("$.batch.id").value(first)).andExpect(jsonPath("$.totals.total").value(130_000))
    }

    // ---- UC-SAL-052 ---------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-SAL-052-01 the batch before and after the return`() {
        val c = twoYears()
        val f = Fixture(c)
        val batch = c.emit()
        val before = c.preparer().get("$batches/$batch").andExpect(status().isOk)
        before.andExpect(header().string("ETag", "\"1\""))
        before.andExpect(jsonPath("$.status").value("EMITIDA"))
        before.andExpect(jsonPath("$.returnTotal").value(null as Long?))
        before.andExpect(jsonPath("$.reference").value(null as String?))
        before.andExpect(jsonPath("$.receipts.length()").value(0))
        before.andExpect(jsonPath("$.associates.length()").value(2))
        before.andExpect(jsonPath("$.associates[0].employeeCode").value("DEMO-T001"))
        before.andExpect(jsonPath("$.associates[0].sentGroceries").value(100_000))
        before.andExpect(jsonPath("$.associates[0].sentSouvenirs").value(10_000))
        before.andExpect(jsonPath("$.associates[0].returnedGroceries").value(null as Long?))
        before.andExpect(jsonPath("$.associates[0].returnedSouvenirs").value(null as Long?))
        before.andExpect(jsonPath("$.associates[0].shortfall").value(null as Long?))
        before.andExpect(jsonPath("$.associates[0].lines.length()").value(2))
        assertEquals(listOf(0, 0), before.allocated(0))
        before.andExpect(jsonPath("$.associates[1].shortfall").value(null as Long?))

        // DEMO-T001 returned short by 5000 of Souvenirs; DEMO-T002 is not listed.
        c.load(batch, rows(Triple("DEMO-T001", 100_000, 5_000))).andExpect(status().isOk)
        val after = c.preparer().get("$batches/$batch").andExpect(status().isOk)
        after.andExpect(header().string("ETag", "\"2\""))
        after.andExpect(jsonPath("$.returnTotal").value(105_000))
        after.andExpect(jsonPath("$.associates[0].returnedGroceries").value(100_000))
        after.andExpect(jsonPath("$.associates[0].returnedSouvenirs").value(5_000))
        after.andExpect(jsonPath("$.associates[0].shortfall").value(5_000))
        // The allocation is computed, oldest due first: the Abarrotes line whole and 5000 of the first Souvenirs instalment.
        after.andExpect(jsonPath("$.associates[0].lines[?(@.group == 'AB')].allocated").value(100_000))
        after.andExpect(jsonPath("$.associates[0].lines[?(@.group == 'SO')].allocated").value(5_000))
        // The associate the return does not list: nothing returned, and the whole of what was sent is its shortfall.
        after.andExpect(jsonPath("$.associates[1].employeeCode").value("DEMO-T002"))
        after.andExpect(jsonPath("$.associates[1].returnedGroceries").value(null as Long?))
        after.andExpect(jsonPath("$.associates[1].returnedSouvenirs").value(null as Long?))
        after.andExpect(jsonPath("$.associates[1].shortfall").value(20_000))
        after.andExpect(jsonPath("$.associates[1].lines[0].allocated").value(0))
        assertEquals(
            f.saleTwo,
            c
                .query(
                    "SELECT sale_id FROM store_credit_batch_line WHERE customer_id = ?::uuid",
                    f.two.toString(),
                ).single()["sale_id"]
                .toString(),
        )
    }

    @Test
    fun `TC-SAL-052-02 an applied batch with its receipts, and a voided receipt`() {
        val c = twoYears()
        val f = Fixture(c)
        val batch = c.emit()
        c.load(batch, rows(Triple("DEMO-T001", 100_000, 10_000), Triple("DEMO-T002", 20_000, 0))).andExpect(status().isOk)
        val applier = signedIn(c.tenant, "store_credit.read", "store_credit.post", "bank.read", "sale.read")
        c.apply(batch, 130_000, by = applier, reference = "TRF-52").andExpect(status().isOk)
        val applied = c.preparer().get("$batches/$batch").andExpect(status().isOk)
        applied.andExpect(header().string("ETag", "\"3\""))
        applied.andExpect(jsonPath("$.status").value("APLICADA"))
        applied.andExpect(jsonPath("$.reference").value("TRF-52"))
        applied.andExpect(jsonPath("$.payDate").value(c.today().toString()))
        applied.andExpect(jsonPath("$.bankAccountId").value(c.bank.toString()))
        applied.andExpect(jsonPath("$.received").value(130_000))
        applied.andExpect(jsonPath("$.appliedBy").value(c.idOf(applier).toString()))
        applied.andExpect(jsonPath("$.appliedAt").isNotEmpty)
        applied.andExpect(jsonPath("$.returnTotal").value(130_000))
        assertEquals(listOf(100_000, 10_000), applied.allocated(0))
        applied.andExpect(jsonPath("$.associates[1].lines[0].allocated").value(20_000))
        applied.andExpect(jsonPath("$.receipts.length()").value(2))
        assertEquals(listOf("CONTABILIZADO", "CONTABILIZADO"), applied.read<List<String>>("$.receipts[*].status"))
        applied.andExpect(jsonPath("$.receipts[?(@.customerId == '${f.one}')].amount").value(110_000))
        applied.andExpect(jsonPath("$.receipts[?(@.customerId == '${f.two}')].amount").value(20_000))
        val numbers =
            c
                .query(
                    "SELECT number FROM receipt WHERE store_credit_batch_id = ?::uuid ORDER BY number",
                    batch,
                ).map { it["number"] }
        assertEquals(numbers, JsonPath.read<List<String>>(applied.body(), "$.receipts[*].number"))

        // A receipt voided by another person: the batch stays APLICADA and shows the receipt as ANULADO; what each line was allocated stays.
        val receipt =
            c
                .query(
                    "SELECT id, version FROM receipt WHERE store_credit_batch_id = ?::uuid AND customer_id = ?::uuid",
                    batch,
                    f.one.toString(),
                ).single()
        desk(c)
            .finance
            .post("/api/v1/receipts/${receipt["id"]}/void", """{"reason":"Planilla mal aplicada"}""", ifMatch(receipt["version"]!!) + key())
            .andExpect(status().isOk)
        val voided = c.preparer().get("$batches/$batch").andExpect(status().isOk)
        voided.andExpect(jsonPath("$.status").value("APLICADA"))
        voided.andExpect(jsonPath("$.receipts[?(@.customerId == '${f.one}')].status").value("ANULADO"))
        voided.andExpect(jsonPath("$.receipts[?(@.customerId == '${f.two}')].status").value("CONTABILIZADO"))
        voided.andExpect(jsonPath("$.receipts.length()").value(2))
        assertEquals(listOf(100_000, 10_000), voided.allocated(0))
    }

    @Test
    fun `TC-SAL-052-03 the lines are the snapshot of the emission, not the live data`() {
        val c = twoYears()
        val f = Fixture(c)
        val batch = c.emit()
        val sent = c.preparer().get("$batches/$batch").andExpect(status().isOk)
        sent.andExpect(jsonPath("$.lineCount").value(3))
        sent.andExpect(jsonPath("$.associates[0].lines[0].lineNo").value(1))
        sent.andExpect(jsonPath("$.associates[0].lines[0].group").value("AB"))
        sent.andExpect(jsonPath("$.associates[0].lines[0].instalment").value(1))
        sent.andExpect(jsonPath("$.associates[0].lines[0].ofInstalments").value(1))
        sent.andExpect(jsonPath("$.associates[0].lines[0].scheduled").value(100_000))
        sent.andExpect(jsonPath("$.associates[0].lines[0].amount").value(100_000))
        sent.andExpect(jsonPath("$.associates[0].lines[1].lineNo").value(2))
        sent.andExpect(jsonPath("$.associates[0].lines[1].group").value("SO"))
        sent.andExpect(jsonPath("$.associates[0].lines[1].instalment").value(1))
        sent.andExpect(jsonPath("$.associates[0].lines[1].ofInstalments").value(4))
        sent.andExpect(jsonPath("$.associates[0].lines[1].amount").value(10_000))
        sent.andExpect(jsonPath("$.associates[0].lines[1].dueMonth").value(c.month()))
        sent.andExpect(jsonPath("$.associates[1].lines[0].lineNo").value(3))
        val saleNumber = c.query("SELECT number FROM sale WHERE id = ?::uuid", f.saleTwo).single()["number"]
        sent.andExpect(jsonPath("$.associates[1].lines[0].saleNumber").value(saleNumber))
        val snapshot = sent.body()

        // Live money outside the batch moves the preview, never the batch.
        c.ordinaryReceipt(f.saleTwo, f.two, 5_000)
        c.preview().andExpect(jsonPath("$.associates.length()").value(1)).andExpect(jsonPath("$.holds.length()").value(1))
        assertEquals(
            snapshot,
            c
                .preparer()
                .get("$batches/$batch")
                .andExpect(status().isOk)
                .body(),
        )
    }

    @Test
    fun `TC-SAL-052-05 the batch's page needs store_credit_read`() {
        val c = twoYears()
        Fixture(c)
        val batch = c.emit()
        signedIn(c.tenant, "sale.read")
            .get("$batches/$batch")
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("store_credit.read"))
        signedIn(c.tenant, "store_credit.prepare").get("$batches/$batch").expectError(403, "AUTH_FORBIDDEN")
        client().get("$batches/$batch").expectError(401, "AUTH_UNAUTHENTICATED")
        c.applier().get("$batches/$batch").andExpect(status().isOk)
        c.preparer().get("$batches/not-a-uuid").expectError(404, "RESOURCE_NOT_FOUND")
    }

    // ---- UC-SAL-053 ---------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-SAL-053-03 the batch is always on since slice A3, with no switch`() {
        // The switch and its refusal were removed with slice 20f (E5, A3): no property, and nothing refuses a batch for being off.
        assertNull(environment.getProperty("bba.sales.store-credit-batch.enabled"))
        val c = twoYears()
        Fixture(c)
        val emitted = c.preparer().post(batches, """{"month":"${c.month()}"}""", key()).andExpect(status().isCreated)
        assertFalse(emitted.body().contains("SAL_STORE_CREDIT_BATCH_OFF"))
        val batch = emitted.read<String>("$.id")
        c.preparer().get("$batches/preview").andExpect(status().isOk)
        c.load(batch, rows(Triple("DEMO-T001", 1, 0))).andExpect(status().isOk)
        c.apply(batch, 1).andExpect(status().isOk)
        assertEquals(1L, c.query("SELECT count(*) AS n FROM store_credit_batch WHERE status = 'APLICADA'").single()["n"].long())
    }

    @Test
    fun `TC-SAL-053-11 a plan counts as open for the next turn until its Souvenirs are applied`() {
        val c = twoYears()
        c.rates(socio = 0)
        // One instalment for any amount up to Q10,000.00, first and second purchase: a batch pays a Souvenirs plan whole.
        c.matrixInForce("""{"ranges":[{"ceiling":1000000,"firstPurchase":1,"secondPurchase":1}]}""")
        val so = c.item(40_000, c.klass("SO"))
        val socio = c.associate("DEMO-T006")
        val a = c.sold(socio, c.line(so))
        moveToMidMonth(1)

        // The clock moved a month: a seller signed in now sells (the first one's session has expired).
        val seller = signedIn(c.tenant, SALE_READ, SALE_CREATE, "stock_cost.read", "journal.read", "bank.read", CASH_OPERATE)

        fun sell() = c.issue(c.body(listOf(c.line(so)), customer = socio), by = seller).andExpect(status().isCreated).read<String>("$.id")

        fun turn(sale: String) = c.query("SELECT turn FROM sale_store_credit WHERE sale_id = ?::uuid", sale).single()["turn"]?.long()
        assertEquals(1L, turn(a))

        val batch = c.emit()
        c.load(batch, rows(Triple("DEMO-T006", 0, 40_000))).andExpect(status().isOk)
        // Sent and returned, not applied yet: A is still open, so the next purchase is the second.
        val b = sell()
        assertEquals(2L, turn(b))
        c.apply(batch, 40_000).andExpect(status().isOk)
        // A is applied whole and closed; B is open: the next purchase is the second again, never the third.
        val third = sell()
        assertEquals(2L, turn(third))
        assertNotNull(c.query("SELECT instalments FROM sale_store_credit WHERE sale_id = ?::uuid", third).single()["instalments"])
        // A voided receipt of the batch opens the plan again.
        val receipt = c.query("SELECT id, version FROM receipt WHERE store_credit_batch_id = ?::uuid", batch).single()
        desk(c)
            .finance
            .post("/api/v1/receipts/${receipt["id"]}/void", """{"reason":"Planilla mal aplicada"}""", ifMatch(receipt["version"]!!) + key())
            .andExpect(status().isOk)
        val fourth = sell()
        assertNull(turn(fourth), "A, B and the third are open: the fourth purchase is beyond the matrix")
    }

    @Test
    fun `TC-SAL-053-12 the Souvenirs that stay pending at the emission stay held and out of the batch`() {
        val c = twoYears()
        var third = ""
        var above = ""
        val f =
            Fixture(c) { fixture ->
                val buyer = c.associate("DEMO-T007")
                c.sold(buyer, c.line(fixture.so))
                c.sold(buyer, c.line(fixture.so))
                third = c.sold(buyer, c.line(fixture.so))
                // Above the matrix's last ceiling (Q2,000.00).
                above = c.sold(c.associate("DEMO-T008"), c.line(c.item(250_000, fixture.soClass)))
            }

        fun plan(sale: String) =
            c.query("SELECT turn, instalments, matrix_id, version FROM sale_store_credit WHERE sale_id = ?::uuid", sale).single()
        val thirdBefore = plan(third)
        val aboveBefore = plan(above)
        assertNull(thirdBefore["instalments"])
        assertNull(aboveBefore["instalments"])

        val preview = c.preview().andExpect(status().isOk)
        preview.andExpect(jsonPath("$.holds[?(@.saleId == '$third')].reasons[0]").value("THIRD_PURCHASE"))
        preview.andExpect(jsonPath("$.holds[?(@.saleId == '$third')].part").value("SOUVENIRS"))
        preview.andExpect(jsonPath("$.holds[?(@.saleId == '$above')].reasons[0]").value("OUT_OF_RANGE"))
        preview.andExpect(jsonPath("$.holds[?(@.saleId == '$above')].part").value("SOUVENIRS"))
        preview.andExpect(jsonPath("$.holds[?(@.liftable == false)]").isEmpty)

        // The emission sends the first two purchases (the first instalment of 4 and of 2) and leaves both held parts out.
        val batch = c.emit()
        val sent = c.preparer().get("$batches/$batch").andExpect(status().isOk)
        sent.andExpect(jsonPath("$.total").value(160_000))
        sent.andExpect(jsonPath("$.lineCount").value(5))
        sent.andExpect(jsonPath("$.associateCount").value(3))
        assertEquals(
            0L,
            c
                .query(
                    "SELECT count(*) AS n FROM store_credit_batch_line WHERE sale_id IN (?::uuid, ?::uuid)",
                    third,
                    above,
                ).single()["n"]
                .long(),
        )
        // The plans are untouched: pending, at the same version, until a person reconciles them (UC-SAL-057).
        assertEquals(thirdBefore["version"], plan(third)["version"])
        assertEquals(aboveBefore["version"], plan(above)["version"])
        assertNull(plan(third)["instalments"])
        assertNull(plan(above)["instalments"])
        assertNull(plan(third)["matrix_id"])
        val after = c.preview().andExpect(status().isOk)
        after.andExpect(jsonPath("$.holds[?(@.saleId == '$third')].reasons[0]").value("THIRD_PURCHASE"))
        after.andExpect(jsonPath("$.holds[?(@.saleId == '$above')].reasons[0]").value("OUT_OF_RANGE"))
        assertEquals(
            f.one,
            c.query("SELECT customer_id FROM sale_store_credit WHERE sale_id = ?::uuid", f.saleOne).single()["customer_id"] as UUID,
        )
    }
}
