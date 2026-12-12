package com.bbacore.reporting.rep

import com.bbacore.reporting.rep.Dash.Companion.CAPITAL
import com.bbacore.testsupport.AbstractApiTest
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * UC-REP-025, the treasury tray (slice 14g, BR-TRE-025): each kind gated by its document's own read code. The clock is at
 * 2026-11-17 in Guatemala.
 */
class TreasuryTrayApiTest : AbstractApiTest() {
    @BeforeEach
    fun fixedToday() {
        clock.setTo(Instant.parse("2026-11-17T18:00:00Z"))
    }

    private fun today(): LocalDate = clock.instant().atZone(ZoneId.of("America/Guatemala")).toLocalDate()

    private fun company() = Dash({ tenant, codes -> signedIn(tenant, *codes) }, ::today)

    /** A deposit into the company's bank account on [date], credited to capital; its id. */
    private fun Dash.deposit(
        date: String,
        amount: Long,
        reference: String,
    ): String =
        JsonPath.read(
            client("bank.read", "bank_movement.create", "account.read", "dimension.read")
                .post(
                    "/api/v1/bank-movements",
                    """{"kind":"DEPOSITO","bankAccountId":"$bank","date":"$date","amount":$amount,"bankReference":"$reference",""" +
                        """"concept":"Aporte","counterpartAccountId":"${id(CAPITAL)}"}""",
                    key(),
                ).andExpect(status().isCreated)
                .andReturn()
                .response.contentAsString,
            "$.id",
        )

    @Test
    fun `TC-REP-025-01 every kind the session reads, newest first, with its direction, amount and status`() {
        val c = company()
        // A sale is dated at most five days back (its DTE's deadline), so the month's documents fall from the 12th.
        val sale = c.sale(11_200, LocalDate.parse("2026-11-12"))
        val receipt = c.receipt(sale, 11_200, LocalDate.parse("2026-11-13"))
        val voided = c.receipt(c.sale(5_600, LocalDate.parse("2026-11-12")), 5_600, LocalDate.parse("2026-11-14"))
        c.voidReceipt(voided)
        val deposit = c.deposit("2026-11-16", 300_000, "DEP-1")
        c.deposit("2026-10-10", 1_000, "DEP-OCT")
        val reader = c.client("receipt.read", "bank.read", "payment.read", "advance.read", "cash.read")

        val json = reader.get(PATH).json()
        assertEquals(listOf(deposit, voided, receipt), JsonPath.read<List<String>>(json, "$.items[*].id"), "the current month only")
        assertEquals(listOf("BANK_MOVEMENT", "RECEIPT", "RECEIPT"), JsonPath.read<List<String>>(json, "$.items[*].kind"))
        assertEquals(listOf("ENTRADA", "ENTRADA", "ENTRADA"), JsonPath.read<List<String>>(json, "$.items[*].direction"))
        assertEquals(listOf(300_000L, 5_600L, 11_200L), JsonPath.read<List<Number>>(json, "$.items[*].amount").map { it.toLong() })
        assertEquals(listOf("CONTABILIZADO", "ANULADO", "CONTABILIZADO"), JsonPath.read<List<String>>(json, "$.items[*].status"))
        assertEquals("ANULADO", JsonPath.read(json, "$.items[1].documentStatus"))
        assertEquals(c.bank.toString(), JsonPath.read(json, "$.items[0].bankAccount.id"))
        assertEquals("DEP-1", JsonPath.read(json, "$.items[0].number"))
        assertEquals(receipt, JsonPath.read(json, "$.items[2].linkId"))
        assertFalse(JsonPath.read<Boolean>(json, "$.page.hasNext"))

        val oldest = reader.get(PATH, "from" to "2026-10-01", "to" to "2026-11-30", "sort" to "date", "size" to "1").json()
        assertEquals("DEP-OCT", JsonPath.read(oldest, "$.items[0].number"))
        assertEquals(true, JsonPath.read<Boolean>(oldest, "$.page.hasNext"))
    }

    @Test
    fun `TC-REP-025-02 a kind the session may not read is not listed, none of the codes is refused`() {
        val c = company()
        val receipt = c.receipt(c.sale(11_200), 11_200)
        c.deposit("2026-11-10", 300_000, "DEP-1")
        val json = c.client("receipt.read").get(PATH).json()
        assertEquals(listOf(receipt), JsonPath.read<List<String>>(json, "$.items[*].id"))
        val asked = c.client("receipt.read").get(PATH, "kind" to "BANK_MOVEMENT").json()
        assertEquals(0, JsonPath.read<List<Any>>(asked, "$.items").size)
        c.client("sale.read").get(PATH).andExpect(status().isForbidden)
        // Another company's documents never show.
        val other = company()
        assertEquals(0, JsonPath.read<List<Any>>(other.client("receipt.read", "bank.read").get(PATH).json(), "$.items").size)
    }

    @Test
    fun `TC-REP-025-03 the filters, and each bad parameter named`() {
        val c = company()
        val receipt = c.receipt(c.sale(11_200), 11_200)
        val deposit = c.deposit("2026-11-10", 300_000, "DEP-1")
        val other = c.bankAccount("111020102")
        val reader = c.client("receipt.read", "bank.read")

        fun ids(vararg query: Pair<String, String>) = JsonPath.read<List<String>>(reader.get(PATH, *query).json(), "$.items[*].id")
        assertEquals(listOf(deposit), ids("kind" to "BANK_MOVEMENT"))
        // The receipt is today's, the deposit the 10th's: newest first.
        assertEquals(listOf(receipt, deposit), ids("bankAccountId" to "${c.bank}"))
        assertEquals(emptyList<String>(), ids("bankAccountId" to "$other"))
        assertEquals(emptyList<String>(), ids("status" to "ANULADO"))
        assertEquals(listOf(receipt, deposit), ids("status" to "CONTABILIZADO", "status" to "ANULADO"))
        for (query in listOf(
            listOf("from" to "2026-11-30", "to" to "2026-11-01") to "from",
            listOf("from" to "2025-11-01", "to" to "2026-11-30") to "from",
            listOf("from" to "2026-1-01") to "from",
            listOf("kind" to "SALE") to "kind",
            listOf("status" to "PAGADO") to "status",
            listOf("bankAccountId" to "x") to "bankAccountId",
            listOf("x" to "1") to "x",
        )) {
            reader
                .get(PATH, *query.first.toTypedArray())
                .andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.code").value("QUERY_PARAM_INVALID"))
                .andExpect(jsonPath("$.params.param").value(query.second))
        }
    }

    private companion object {
        const val PATH = "/api/v1/reports/treasury-tray"
    }
}
