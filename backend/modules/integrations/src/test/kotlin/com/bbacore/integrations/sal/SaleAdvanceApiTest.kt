package com.bbacore.integrations.sal

import com.bbacore.integrations.api.SimulatedMode
import com.bbacore.integrations.pos.PosDesk
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/**
 * Slice 14f stage 3 (BR-SAL-033, BR-SAL-034, BR-SAL-005 as widened; a-63 a provisional): a customer's advance with its own invoice
 * (UC-SAL-003 A18), its application to a later sale whose invoice is for the balance (A19, E29, E30), its void refused while applied
 * (UC-SAL-004 E19), the sale's page (UC-SAL-002) and the list of advances (UC-SAL-026).
 */
class SaleAdvanceApiTest : SaleTestBase() {
    private fun SalesCompany.withAdvances() = also { role("CUSTOMER_ADVANCES", ADVANCES) }

    private fun SalesCompany.advanceBody(
        amount: Long = 11_200,
        customer: UUID = credit,
        date: java.time.LocalDate = today(),
        extra: String = "",
    ) = body(
        listOf("""{"description":"Anticipo contrato 2027","amount":$amount}"""),
        customer,
        "CONTADO",
        date = date,
        extra = """"kind":"ANTICIPO"""" + if (extra.isEmpty()) "" else ",$extra",
    )

    private fun applying(vararg applications: Pair<String, Long>) =
        """"advanceApplications":[""" +
            applications.joinToString(",") { (id, amount) -> """{"advanceSaleId":"$id","amount":$amount}""" } + "]"

    private fun SalesCompany.mainLines(sale: String): List<Pair<String, Long>> =
        entryLines(entries(sale).single { it["document_purpose"] == "MAIN" }["id"]).map {
            val debit = (it["debit"] as Number).toLong()
            it["code"] as String to if (debit > 0) debit else -(it["credit"] as Number).toLong()
        }

    @Test
    fun `TC-SAL-003-77 an advance with its own invoice - its entry, the sales book's figures and its balance`() {
        val c = company().withAdvances()
        val answer = c.issue(c.advanceBody()).andExpect(status().isCreated)
        val id = answer.read<String>("$.id")
        assertEquals("ANTICIPO", answer.read("$.kind"))
        assertEquals("CONTADO", answer.read("$.condition"))
        assertEquals("CERTIFICADO", answer.read("$.felStatus"))
        assertEquals(11_200, answer.read<Number>("$.total").toInt())
        assertEquals(10_000, answer.read<Number>("$.base").toInt())
        assertEquals(1_200, answer.read<Number>("$.vat").toInt())
        assertEquals(10_000, answer.read<Number>("$.servicesBase").toInt())
        assertEquals(0, answer.read<Number>("$.goodsBase").toInt())
        assertEquals("NONE", answer.read("$.discountKind"))
        assertEquals(11_200, answer.read<Number>("$.advanceBalance").toInt())
        assertEquals(listOf<Any>(), answer.read<List<Any>>("$.advanceApplications"))
        assertEquals("Anticipo contrato 2027", answer.read("$.lines[0].description"))
        assertEquals(11_200, answer.read<Number>("$.lines[0].amount").toInt())
        assertEquals(1_000, answer.read<Number>("$.lines[0].quantity").toInt())
        // Dr the money, Cr CUSTOMER_ADVANCES the base, Cr VAT_DEBIT the IVA (BR-SAL-033); no cost entry, no stock.
        assertEquals(listOf(Codes.CASH to 11_200L, ADVANCES to -10_000L, Codes.VAT_DEBIT to -1_200L), c.mainLines(id))
        assertEquals(1, c.entries(id).size)
        assertTrue(
            c
                .entries(id)
                .single()["concept"]
                .toString()
                .startsWith("Anticipo VTA-"),
        )
        assertEquals(0, c.movements(id).size)
        assertEquals(0, c.balance(), "an advance is cash: it raises no receivable")
        val event = auditEvents(c.tenant, "sale.issue").single { it.entityId == UUID.fromString(id) }
        assertTrue(event.after.orEmpty().contains("\"kind\": \"ANTICIPO\""), event.after)
        // A SOCIO's advance is at face: no segment discount (BR-SAL-033).
        c.rates(socio = 500)
        val socio = c.customer(associate = true)
        val face = c.issue(c.advanceBody(customer = socio)).andExpect(status().isCreated)
        assertEquals(0, face.read<Number>("$.discount").toInt())
        assertEquals(11_200, face.read<Number>("$.total").toInt())
    }

    @Test
    fun `TC-SAL-003-78 a sale applies an advance - its invoice is for the balance and the entry moves the applied base`() {
        val c = company().withAdvances()
        val advance = c.issued(c.advanceBody())
        val line = c.line(c.service, 1_000, 22_400)
        val answer = c.issue(c.body(listOf(line), extra = applying(advance to 11_200))).andExpect(status().isCreated)
        val sale = answer.read<String>("$.id")
        assertEquals("VENTA", answer.read("$.kind"))
        assertEquals(22_400, answer.read<Number>("$.subtotal").toInt())
        assertEquals(11_200, answer.read<Number>("$.advanceApplied").toInt())
        assertEquals(11_200, answer.read<Number>("$.total").toInt())
        assertEquals(10_000, answer.read<Number>("$.base").toInt())
        assertEquals(1_200, answer.read<Number>("$.vat").toInt())
        assertEquals(11_200, answer.read<Number>("$.lines[0].advanceShare").toInt())
        assertEquals(advance, answer.read("$.advanceApplications[0].saleId"))
        assertEquals(10_000, answer.read<Number>("$.advanceApplications[0].base").toInt())
        assertEquals(1_200, answer.read<Number>("$.advanceApplications[0].vat").toInt())
        // Dr receivables the balance, Dr CUSTOMER_ADVANCES the applied base, Cr sales the line's base and its applied base, Cr IVA the
        // balance's IVA only (BR-SAL-034, BR-SAL-014 as revised).
        assertEquals(
            listOf(Codes.RECEIVABLES to 11_200L, ADVANCES to 10_000L, Codes.SALES to -20_000L, Codes.VAT_DEBIT to -1_200L),
            c.mainLines(sale),
        )
        assertEquals(21_200L, (c.entries(sale).single()["total"] as Number).toLong())
        assertEquals(11_200, c.balance(), "the receivable is the balance")
        // The advance is used up: its page names the sale, the list of open advances leaves it out.
        val page = c.sale(advance)
        assertEquals(0, page.read<Number>("$.advanceBalance").toInt())
        assertEquals(sale, page.read("$.advanceApplications[0].saleId"))
        assertEquals("EMITIDA", page.read("$.advanceApplications[0].status"))
        assertEquals(
            0,
            c.auditor
                .get("$ADVANCES_PATH?customerId=${c.credit}")
                .read<List<Any>>("$.items")
                .size,
        )
        val event = auditEvents(c.tenant, "sale.issue").single { it.entityId == UUID.fromString(sale) }
        assertTrue(event.after.orEmpty().contains("\"advanceApplied\": 11200"), event.after)
        // E19: the advance is not voided while a live sale applies it.
        c
            .void(advance)
            .expectError(409, "SAL_ADVANCE_APPLIED")
            .andExpect(jsonPath("$.params.sales[0]").value(answer.read<String>("$.number")))
        // The sale's void frees it: the balance is back, and then the advance's own void goes through.
        c.void(sale).andExpect(status().isOk)
        assertEquals(11_200, c.sale(advance).read<Number>("$.advanceBalance").toInt())
        assertEquals(
            1,
            c.auditor
                .get("$ADVANCES_PATH?customerId=${c.credit}")
                .read<List<Any>>("$.items")
                .size,
        )
        c.void(advance).andExpect(status().isOk)
        assertEquals(0, c.sale(advance).read<Number>("$.advanceBalance").toInt())
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
    }

    @Test
    fun `TC-SAL-003-79 two partial applications - the base in the advance's proportion, the last takes what is left`() {
        val c = company().withAdvances()
        val advance = c.issued(c.advanceBody())
        val line = c.line(c.service, 1_000, 22_400)
        val first = c.issue(c.body(listOf(line), extra = applying(advance to 5_000))).andExpect(status().isCreated)
        assertEquals(4_464, first.read<Number>("$.advanceApplications[0].base").toInt())
        assertEquals(536, first.read<Number>("$.advanceApplications[0].vat").toInt())
        assertEquals(17_400, first.read<Number>("$.total").toInt())
        assertEquals(15_536, first.read<Number>("$.base").toInt())
        assertEquals(
            listOf(Codes.RECEIVABLES to 17_400L, ADVANCES to 4_464L, Codes.SALES to -20_000L, Codes.VAT_DEBIT to -1_864L),
            c.mainLines(first.read("$.id")),
        )
        assertEquals(6_200, c.sale(advance).read<Number>("$.advanceBalance").toInt())
        // E29: above the balance, with what is available.
        c
            .issue(c.body(listOf(line), extra = applying(advance to 6_201)))
            .expectError(422, "SAL_ADVANCE_ABOVE_BALANCE")
            .andExpect(jsonPath("$.params.available").value(6_200))
            .andExpect(jsonPath("$.params.line").value(1))
        val second = c.issue(c.body(listOf(line), extra = applying(advance to 6_200))).andExpect(status().isCreated)
        assertEquals(5_536, second.read<Number>("$.advanceApplications[0].base").toInt())
        assertEquals(664, second.read<Number>("$.advanceApplications[0].vat").toInt())
        assertEquals(0, c.sale(advance).read<Number>("$.advanceBalance").toInt())
        // A sale of two lines shares the applied amount as it shares a discount (BR-SAL-006's rule).
        val another = c.issued(c.advanceBody())
        val two =
            c
                .issue(
                    c.body(listOf(c.line(c.service, 1_000, 22_400), c.line(c.service, 2_000, 5_600)), extra = applying(another to 11_200)),
                ).andExpect(status().isCreated)
        assertEquals(listOf(7_467, 3_733), two.read<List<Number>>("$.lines[*].advanceShare").map { it.toInt() })
        assertEquals(22_400, two.read<Number>("$.total").toInt())
    }

    @Test
    fun `TC-SAL-003-80 the refusals of an advance and of its application`() {
        val c = company().withAdvances()
        val before = c.counter("VTA")

        fun refused(
            body: String,
            vararg expected: Pair<String, String>,
        ) = c
            .issue(body)
            .expectError(400, "VALIDATION_FAILED")
            .also { assertEquals(expected.toSet(), it.fieldErrors()) }
        val adv = """{"description":"Anticipo","amount":1000}"""
        // An advance: CONTADO, one line of a description and an amount, no discount, quote, product or price.
        refused(c.body(listOf(adv), extra = """"kind":"ANTICIPO""""), "condition" to "NOT_ALLOWED_VALUE")
        refused(
            c.body(listOf(adv), condition = "CONTADO", extra = """"kind":"OTRO""""),
            "kind" to "NOT_ALLOWED_VALUE",
            "lines[0].amount" to "NOT_ALLOWED_VALUE",
            "lines[0].productId" to "REQUIRED",
            "lines[0].quantity" to "REQUIRED",
        )
        refused(c.advanceBody(extra = """"discount":100"""), "discount" to "NOT_ALLOWED_VALUE")
        refused(c.advanceBody(extra = """"quoteId":"${UUID.randomUUID()}""""), "quoteId" to "NOT_ALLOWED_VALUE")
        refused(
            c.body(listOf(adv, adv), condition = "CONTADO", extra = """"kind":"ANTICIPO""""),
            "lines" to "OUT_OF_RANGE",
        )
        refused(
            c.body(
                listOf("""{"amount":1000,"productId":"${c.service}","quantity":1000}"""),
                condition = "CONTADO",
                extra = """"kind":"ANTICIPO"""",
            ),
            "lines[0].description" to "REQUIRED",
            "lines[0].productId" to "NOT_ALLOWED_VALUE",
            "lines[0].quantity" to "NOT_ALLOWED_VALUE",
        )
        refused(
            c.body(listOf("""{"description":"Anticipo"}"""), condition = "CONTADO", extra = """"kind":"ANTICIPO""""),
            "lines[0].amount" to "REQUIRED",
        )
        // The consumer final takes no advance (Claude's decision, Draft).
        refused(c.advanceBody(customer = c.finalConsumer), "kind" to "NOT_ALLOWED_VALUE")
        // The applications' shape.
        val advance = c.issued(c.advanceBody())
        val line = c.line(c.service, 1_000, 22_400)
        refused(c.body(listOf(line), extra = """"advanceApplications":[]"""), "advanceApplications" to "OUT_OF_RANGE")
        refused(
            c.body(listOf(line), extra = applying(advance to 100, advance to 200)),
            "advanceApplications[1].advanceSaleId" to "NOT_UNIQUE",
        )
        refused(c.body(listOf(line), extra = applying(advance to 0)), "advanceApplications[0].amount" to "OUT_OF_RANGE")
        // Not an advance of the company: a sale that is not an advance, or no sale at all.
        val plain = c.issued(c.body(listOf(line)))
        refused(c.body(listOf(line), extra = applying(plain to 100)), "advanceApplications[0].advanceSaleId" to "REFERENCE_NOT_FOUND")
        refused(
            c.body(listOf(line), extra = applying(UUID.randomUUID().toString() to 100)),
            "advanceApplications[0].advanceSaleId" to "REFERENCE_NOT_FOUND",
        )
        // The applied amount leaves a balance of a cent at least.
        refused(
            c.body(listOf(c.line(c.service, 1_000, 11_200)), extra = applying(advance to 11_200)),
            "advanceApplications" to "OUT_OF_RANGE",
        )
        // E30: an advance applies none; another customer's; one dated after the sale; one not certified.
        c
            .issue(c.advanceBody(extra = applying(advance to 100)))
            .expectError(422, "SAL_ADVANCE_NOT_APPLICABLE")
            .andExpect(jsonPath("$.params.reason").value("ADVANCE_SALE"))
        val other = c.customer()
        c
            .issue(c.body(listOf(line), customer = other, extra = applying(advance to 100)))
            .expectError(422, "SAL_ADVANCE_NOT_APPLICABLE")
            .andExpect(jsonPath("$.params.reason").value("OTHER_CUSTOMER"))
        c
            .issue(c.body(listOf(line), date = c.today().minusDays(1), extra = applying(advance to 100)))
            .expectError(422, "SAL_ADVANCE_NOT_APPLICABLE")
            .andExpect(jsonPath("$.params.reason").value("LATER_DATE"))
        mode(SimulatedMode.UNREACHABLE)
        val pending = c.issued(c.advanceBody())
        mode(SimulatedMode.SUCCEED)
        assertEquals("PENDIENTE", c.felStatus(pending))
        c
            .issue(c.body(listOf(line), extra = applying(pending to 100)))
            .expectError(422, "SAL_ADVANCE_NOT_APPLICABLE")
            .andExpect(jsonPath("$.params.reason").value("NOT_CERTIFIED"))
            .andExpect(jsonPath("$.params.advance").value(c.sale(pending).read<String>("$.number")))
        // E10: the role names no account.
        c.role("CUSTOMER_ADVANCES", null)
        c
            .issue(c.advanceBody())
            .expectError(422, "SAL_SYSTEM_ACCOUNT_MISSING")
            .andExpect(jsonPath("$.params.role").value("CUSTOMER_ADVANCES"))
        c
            .issue(c.body(listOf(line), extra = applying(advance to 100)))
            .expectError(422, "SAL_SYSTEM_ACCOUNT_MISSING")
            .andExpect(jsonPath("$.params.role").value("CUSTOMER_ADVANCES"))
        // Only the three sales above were issued.
        assertEquals((before ?: 0) + 3, c.counter("VTA"))
        assertEquals(11_200, c.sale(advance).read<Number>("$.advanceBalance").toInt())
    }

    @Test
    fun `TC-SAL-003-82 a mixed sale applies an advance - the advances' debit after the cash and the card`() {
        val c = company().withAdvances().also { it.role("CARD_RECEIVABLES", PosDesk.CARD) }
        val advance = c.issued(c.advanceBody())
        val line = c.line(c.service, 1_000, 22_400)
        val sale =
            c.issued(
                c.cash(
                    listOf(line),
                    customer = c.credit,
                    extra =
                        """"advanceApplications":[{"advanceSaleId":"$advance","amount":11200}],""" +
                            """"receivedIn":{"kind":"MIXED","cashAmount":6000,"cardAmount":5200,"reference":"VOU-82"}""",
                ),
            )
        assertEquals(
            listOf(
                Codes.CASH to 6_000L,
                PosDesk.CARD to 5_200L,
                ADVANCES to 10_000L,
                Codes.SALES to -20_000L,
                Codes.VAT_DEBIT to -1_200L,
            ),
            c.mainLines(sale),
        )
        assertEquals(0, c.sale(advance).read<Number>("$.advanceBalance").toInt())
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
    }

    @Test
    fun `TC-SAL-026-01 the list of advances - open by default, the filters, the order and the invalid sort`() {
        val c = company().withAdvances()
        val other = c.customer()
        val old = c.issued(c.advanceBody(date = c.today().minusDays(2)))
        val mine = c.issued(c.advanceBody(amount = 5_600))
        val theirs = c.issued(c.advanceBody(customer = other))
        c.issued(c.body(listOf(c.line(c.service, 1_000, 22_400)), extra = applying(old to 11_200)))
        val partly = c.issued(c.body(listOf(c.line(c.service, 1_000, 22_400)), extra = applying(mine to 1_000)))
        val all = c.auditor.get(ADVANCES_PATH).andExpect(status().isOk)
        assertEquals(listOf(mine, theirs), all.read<List<String>>("$.items[*].id"))
        assertEquals(listOf(1_000, 0), all.read<List<Number>>("$.items[*].applied").map { it.toInt() })
        assertEquals(listOf(4_600, 11_200), all.read<List<Number>>("$.items[*].balance").map { it.toInt() })
        assertEquals("Anticipo contrato 2027", all.read<String>("$.items[0].description"))
        assertEquals(other.toString(), all.read<String>("$.items[1].customer.id"))
        assertEquals(listOf(old), c.auditor.get("$ADVANCES_PATH?open=false").read<List<String>>("$.items[*].id"))
        assertEquals(listOf(mine), c.auditor.get("$ADVANCES_PATH?customerId=${c.credit}").read<List<String>>("$.items[*].id"))
        assertEquals(
            listOf(theirs, mine),
            c.auditor.get("$ADVANCES_PATH?sort=-number").read<List<String>>("$.items[*].id"),
        )
        assertEquals(
            listOf(old),
            c.auditor
                .get(
                    "$ADVANCES_PATH?open=false&from=${c.today().minusDays(3)}&to=${c.today().minusDays(1)}",
                ).read<List<String>>("$.items[*].id"),
        )
        c.auditor.get("$ADVANCES_PATH?sort=total").expectError(400, "SORT_FIELD_INVALID")
        c.auditor.get("$ADVANCES_PATH?open=maybe").expectError(400, "QUERY_PARAM_INVALID")
        signedIn(c.tenant, "customer.read").get(ADVANCES_PATH).andExpect(status().isForbidden)
        // The final sale's void gives the partial application back.
        c.void(partly).andExpect(status().isOk)
        assertEquals(
            listOf(5_600),
            c.auditor.get("$ADVANCES_PATH?customerId=${c.credit}").read<List<Number>>("$.items[*].balance").map {
                it.toInt()
            },
        )
    }

    private companion object {
        /** The test chart's 211020101 (Anticipos y Varios por pagar) stands for the demo's provisional 211020111. */
        const val ADVANCES = "211020101"
        const val ADVANCES_PATH = "/api/v1/customer-advances"
    }
}
