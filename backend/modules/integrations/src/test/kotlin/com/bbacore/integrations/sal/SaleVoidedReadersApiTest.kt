package com.bbacore.integrations.sal

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/**
 * What a reader says of a sale that money stands on, before and after its void (UC-SAL-004 A7, BR-SAL-050): the two fields of the
 * sale's page, the aging, the statement, the lists, the refunds and the cash-flow planning, which must agree on one figure.
 */
class SaleVoidedReadersApiTest : SaleTestBase() {
    @BeforeEach
    fun fixedToday() = at(day(20))

    private fun day(n: Int): LocalDate = LocalDate.of(2026, 11, n)

    private fun at(day: LocalDate) = clock.setTo(day.atTime(12, 0).atZone(ZoneId.of("America/Guatemala")).toInstant())

    /** The people of the sales' money, signed in at the clock's time: made again after the clock moves. */
    private fun refunds(c: SalesCompany): RefundDesk = RefundDesk(c) { permissions -> signedIn(c.tenant, *permissions) }

    private fun documents(c: SalesCompany): RefundDocDesk = RefundDocDesk(c) { permissions -> signedIn(c.tenant, *permissions) }

    private fun reader(c: SalesCompany) = signedIn(c.tenant, SALE_READ, RECEIPT_READ)

    /** A cheque receipt of [amount] on [sale], its funds confirmed, so that it can be refunded (BR-SAL-051). */
    private fun confirmedCheque(
        c: SalesCompany,
        sale: String,
        amount: Long,
    ): String {
        val r = refunds(c)
        val cheque = r.returns.cheque(listOf(sale to amount))
        documents(c)
            .confirmer
            .post("$RECEIPTS/$cheque/confirm-cheque", """{"fundsReleasedOn":"${c.today()}"}""", ifMatch(r.returns.version(cheque)))
            .andExpect(status().isOk)
        return cheque
    }

    private fun voided(
        c: SalesCompany,
        sale: String,
    ) {
        // The company's own clients signed in on the first day, so a later day's void reads and writes with new sessions.
        val version = reader(c).get("$SALES/$sale").read<Number>("$.version").toLong()
        c.void(sale, version = version, by = refunds(c).returns.finance).andExpect(status().isOk)
    }

    private fun balanceOf(
        c: SalesCompany,
        sale: String,
    ): Long = reader(c).get("$SALES/$sale").read<Number>("$.balance").toLong()

    private fun open(
        c: SalesCompany,
        open: Boolean,
    ): List<String> = reader(c).get(SALES, "customerId" to c.credit.toString(), "open" to "$open").read("$.items[*].id")

    private fun aging(
        c: SalesCompany,
        asOf: LocalDate,
    ): Long =
        reader(c)
            .get(RECEIVABLES, "asOf" to asOf.toString(), "customerId" to c.credit.toString())
            .read<List<Map<String, Any?>>>("$.items")
            .sumOf { it["total"].long() }

    private fun statement(c: SalesCompany): Map<String, Any?> =
        reader(c)
            .get("/api/v1/customers/${c.credit}/account-statement", "from" to "2026-11-01", "to" to c.today().toString())
            .andExpect(status().isOk)
            .read("$")

    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any?>.list(name: String) = this[name] as List<Map<String, Any?>>

    /** Opening and movements make the running balance and the closing, and the open documents add up to it. */
    private fun consistent(statement: Map<String, Any?>): Long {
        var balance = statement["openingBalance"].long()
        statement.list("movements").forEach {
            balance += it["charge"].long() - it["credit"].long()
            assertEquals(balance, it["balance"].long())
        }
        assertEquals(balance, statement["closingBalance"].long(), "$statement")
        assertEquals(balance, statement.list("openDocuments").sumOf { it["balance"].long() }, "$statement")
        return balance
    }

    @Test
    fun `TC-SAL-002-22 what a void would meet and would owe`() {
        val c = company()
        c.role("VAT_WITHHELD_RECEIVED", "112020106")
        val agent = c.customer()
        c.owner("UPDATE customer SET vat_withholding_agent = true, version = version + 1 WHERE id = '$agent'")
        val r = refunds(c)

        fun fields(sale: String): Pair<String?, Long?> {
            val answer = reader(c).get("$SALES/$sale").andExpect(status().isOk)
            return answer.read<String?>("$.voidBlockedBy") to answer.read<Number?>("$.voidWouldOwe")?.toLong()
        }

        val untouched = r.sale()
        assertEquals(null to 0L, fields(untouched))
        val partly = r.sale()
        r.paid(partly, 60_000)
        assertEquals(null to 60_000L, fields(partly), "a money receipt stops nothing")
        val credited = r.sale()
        r.abono(credited, 10_000)
        assertEquals("ABONO" to 0L, fields(credited))
        val withheld = r.sale(112_000, agent)
        r.receipts.recorded(
            """{"customerId":"$agent","receiptDate":"${c.today()}","form":"EFECTIVO","branchId":"${c.b1}","amount":111000,""" +
                """"applications":[{"saleId":"$withheld","amount":112000,"vatWithheld":{"amount":1000,"certificateNumber":"CR-1",""" +
                """"certificateDate":"${c.today()}"}}]}""",
        )
        assertEquals("VAT_WITHHELD" to 112_000L, fields(withheld), "what applies counts the IVA withheld")
        // Any other sale answers neither: a cash sale, and one already voided.
        val cash =
            c
                .issue(c.cash(listOf(c.line(c.service, 1000, 5_000)), customer = c.credit))
                .andExpect(status().isCreated)
                .read<String>("$.id")
        assertEquals(null to null, fields(cash))
        voided(c, untouched)
        assertEquals(null to null, fields(untouched))
        assertNull(reader(c).get("$SALES/$untouched").read<String?>("$.voidBlockedBy"))
    }

    @Test
    fun `TC-SAL-025-10 a transfer a refund's void made names the refund`() {
        val c = company()
        val sale = refunds(c).sale()
        val cheque = confirmedCheque(c, sale, 100_000)
        refunds(c).noted(sale, 30_000)
        val d = documents(c)
        val refund = d.prepared(sale, 30_000)
        d.approved(refund)
        refunds(c).returns.returned(cheque)
        d.void(refund).andExpect(status().isOk)
        val number = c.query("SELECT number FROM customer_refund WHERE id = ?::uuid", refund).single()["number"]
        val statement = statement(c)
        val transfer = statement.list("movements").single { it["kind"] == "REFUND_TRANSFER" && it["reference"] == number }
        assertEquals(30_000L, transfer["credit"].long())
        assertEquals(70_000L, consistent(statement))
    }

    // The two below void a collected sale, which UC-SAL-004 A7 allows.

    @Test
    fun `TC-SAL-006-11 the aging before and after the day a collected sale is voided`() {
        val c = company()
        val sale = refunds(c).sale()
        refunds(c).paid(sale, 60_000)
        at(day(25))
        voided(c, sale)
        assertEquals(40_000L, aging(c, day(24)), "until the day before, what was still to collect")
        assertEquals(0L, aging(c, day(25)), "from the day of the void, nothing, and never below 0")
        assertEquals(0L, balanceOf(c, sale))
        assertEquals(60_000L, reader(c).get("$SALES/$sale").read<Number>("$.refundOwed").toLong())
        assertEquals(emptyList<String>(), open(c, true))
        assertEquals(0L, consistent(statement(c)))
    }

    @Test
    fun `TC-SAL-025-09 a voided sale that owes again, in every figure`() {
        val c = company()
        val sale = refunds(c).sale()
        val cheque = confirmedCheque(c, sale, 100_000)
        at(day(23))
        voided(c, sale)
        at(day(24))
        val d = documents(c)
        val refund = d.prepared(sale, 100_000)
        d.approved(refund)
        at(day(26))
        refunds(c).returns.returned(cheque)

        assertEquals(100_000L, balanceOf(c, sale))
        assertEquals(0L, reader(c).get("$SALES/$sale").read<Number>("$.refundOwed").toLong())
        assertEquals(listOf(sale), open(c, true))
        assertEquals(emptyList<String>(), open(c, false))
        assertEquals(listOf(0L, 0L, 100_000L), listOf(day(22), day(25), day(26)).map { aging(c, it) })
        val statement = statement(c)
        assertEquals(100_000L, consistent(statement))
        assertEquals(listOf(UUID.fromString(sale)), statement.list("openDocuments").map { UUID.fromString(it["id"] as String) })
        assertEquals(100_000L, documents(c).view(refund).read<Number>("$.sale.balance").toLong())
        // UC-TRE-040 and UC-TRE-039: an open item of the projection again, and a document that fulfils a commitment.
        val planner = signedIn(c.tenant, "cash_flow_plan.read", "cash_flow_plan.update")
        planner
            .put("/api/v1/cash-flow/expected-dates/SALE/$sale", """{"expectedDate":"2027-02-01","reason":"Acordado"}""", "\"0\"")
            .andExpect(status().isOk)
        val rubro = UUID.randomUUID()
        c.owner(
            "INSERT INTO cash_flow_rubro (id, tenant_id, code, name, activity) VALUES ('$rubro', '${c.tenant}', 'COBROS', " +
                "'Cobros', 'OPERACION')",
        )
        val commitment =
            planner
                .post(
                    "/api/v1/cash-flow/commitments",
                    """{"direction":"ENTRADA","rubroId":"$rubro","description":"Cobro previsto","amount":100000,""" +
                        """"expectedDate":"2027-01-10"}""",
                    key(),
                ).andExpect(status().isCreated)
                .read<String>("$.id")
        planner
            .post(
                "/api/v1/cash-flow/commitments/$commitment/close",
                """{"status":"CUMPLIDO","documentType":"SALE","documentId":"$sale"}""",
                mapOf("If-Match" to "\"1\""),
            ).andExpect(status().isOk)
    }
}
