package com.bbacore.reporting.rep

import com.bbacore.integrations.api.SimulatedCertifier
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestClient
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/**
 * UC-REP-026 (slice 14f stage 4; BR-SAL-035, BR-TRE-014): the IVA withheld from the company in a month, from the live receipts of an
 * agent customer and the live card settlements, with its totals by source and its CSV. The clock is fixed at 2026-12-11.
 */
class VatWithheldApiTest : AbstractApiTest() {
    @Autowired private lateinit var certifier: SimulatedCertifier

    @BeforeEach
    fun fixedToday() {
        clock.setTo(Instant.parse("2026-12-11T18:00:00Z"))
    }

    @BeforeEach
    @AfterEach
    fun resetCertifier() {
        certifier.reset()
    }

    private fun today(): LocalDate = clock.instant().atZone(ZoneId.of("America/Guatemala")).toLocalDate()

    private fun Dash.agentReceipt(
        sale: String,
        withheld: Long,
        date: LocalDate = today(),
        certificate: String,
        by: TestClient = treasurer,
    ): String =
        JsonPath.read(
            by
                .post(
                    "/api/v1/receipts",
                    """{"customerId":"$customer","receiptDate":"$date","form":"TRANSFERENCIA","bankAccountId":"$bank",""" +
                        """"reference":"TRF-${UUID.randomUUID().toString().take(8)}","amount":${11_200 - withheld},""" +
                        """"applications":[{"saleId":"$sale","amount":11200,"vatWithheld":{"amount":$withheld,""" +
                        """"certificateNumber":"$certificate","certificateDate":"$date"}}]}""",
                    key(),
                ).andExpect(status().isCreated)
                .andReturn()
                .response.contentAsString,
            "$.id",
        )

    @Test
    fun `TC-REP-026-01 the month's withholdings by source, the live ones only, and the CSV`() {
        val c = Dash({ tenant, codes -> signedIn(tenant, *codes) }, ::today)
        c.owner(
            "INSERT INTO system_account (tenant_id, role, account_id) VALUES ('${c.tenant}', 'VAT_WITHHELD_RECEIVED', '${c.id(VAT)}')",
            "INSERT INTO system_account (tenant_id, role, account_id) VALUES ('${c.tenant}', 'CARD_RECEIVABLES', '${c.id(CARD)}')",
            "INSERT INTO system_account (tenant_id, role, account_id) VALUES ('${c.tenant}', 'CARD_FEES', '${c.id("613010104")}')",
            "UPDATE customer SET vat_withholding_agent = true, version = version + 1 WHERE id = '${c.customer}'",
        )
        // One of November, recorded then: another month's.
        clock.setTo(Instant.parse("2026-11-26T18:00:00Z"))
        // Its own sessions: one signed in then is past its 8 hours by December.
        val seller = c.client("sale.read", "sale.create")
        val treasurer = c.client("receipt.read", "receipt.create", "bank.read", "sale.read", "customer.read")
        val november = c.sale(date = LocalDate.of(2026, 11, 25), by = seller)
        c.agentReceipt(november, 180, LocalDate.of(2026, 11, 26), "CR-NOV", treasurer)
        clock.setTo(Instant.parse("2026-12-11T18:00:00Z"))
        // Two receipts of the month withholding 15 % of a sale's Q12.00 IVA (Q1.80) and less, one voided.
        val first = c.sale(date = LocalDate.of(2026, 12, 7))
        val kept = c.agentReceipt(first, 180, LocalDate.of(2026, 12, 8), "CR-001")
        val second = c.sale(date = LocalDate.of(2026, 12, 9))
        c.voidReceipt(c.agentReceipt(second, 150, LocalDate.of(2026, 12, 10), "CR-002"))
        // A card settlement of the month withholding Q3.00, recorded from a line of the bank's December statement.
        val reconciler = c.client("bank.read", "bank.reconcile", "bank_movement.create")
        val statement =
            JsonPath.read<String>(
                reconciler
                    .post(
                        "/api/v1/bank-accounts/${c.bank}/statements",
                        """{"year":2026,"month":12,"source":"MANUAL","openingBalance":0,"lines":[""" +
                            """{"date":"2026-12-08","amount":9200,"reference":"LIQ-77","description":"Liquidación VisaNet"}]}""",
                        key(),
                    ).andExpect(status().isCreated)
                    .andReturn()
                    .response.contentAsString,
                "$.id",
            )
        val line = c.query("SELECT id FROM bank_statement_line WHERE statement_id = ?::uuid", statement).single()["id"]
        c.post("2026-12-01", CARD, "411010201", 10_000)
        reconciler
            .post(
                "/api/v1/card-settlements",
                """{"statementLineId":"$line","bankAccountId":"${c.bank}","date":"2026-12-08","processor":"VisaNet",""" +
                    """"processorReference":"LIQ-77","gross":10000,"fee":500,"vatWithheld":300,""" +
                    """"concept":"Liquidación de ventas con tarjeta"}""",
                key(),
            ).andExpect(status().isCreated)
        val reader = c.client("report.read", "report.export")
        val answer = reader.get("$PATH?month=2026-12").json()
        assertEquals("2026-12", JsonPath.read(answer, "$.month"))
        assertEquals(listOf("RECEIPT", "CARD_SETTLEMENT"), JsonPath.read<List<String>>(answer, "$.items[*].source"))
        assertEquals(kept, JsonPath.read(answer, "$.items[0].documentId"))
        assertEquals("CR-001", JsonPath.read(answer, "$.items[0].certificateNumber"))
        assertEquals("2026-12-08", JsonPath.read(answer, "$.items[0].certificateDate"))
        assertEquals(first, JsonPath.read(answer, "$.items[0].sale.id"))
        assertEquals("LIQ-77", JsonPath.read(answer, "$.items[1].reference"))
        assertEquals("VisaNet", JsonPath.read(answer, "$.items[1].party"))
        assertEquals(listOf(180, 300), JsonPath.read<List<Number>>(answer, "$.items[*].amount").map { it.toInt() })
        assertEquals(180, JsonPath.read<Number>(answer, "$.totals.receipts").toInt())
        assertEquals(300, JsonPath.read<Number>(answer, "$.totals.cardSettlements").toInt())
        assertEquals(480, JsonPath.read<Number>(answer, "$.totals.total").toInt())
        assertEquals(
            listOf("CR-NOV"),
            JsonPath.read<List<String>>(reader.get("$PATH?month=2026-11").json(), "$.items[*].certificateNumber"),
        )
        // The CSV, audited.
        val csv =
            reader
                .getWith(PATH, mapOf("Accept" to "text/csv"), "month" to "2026-12")
                .andExpect(status().isOk)
                .andReturn()
                .response
                .getContentAsString(Charsets.UTF_8)
        assertTrue(csv.contains("CR-001") && csv.contains("LIQ-77") && csv.contains("4.80"), csv)
        assertEquals(1, auditEvents(c.tenant, "report.export").count { it.after.orEmpty().contains("vat-withheld") })
    }

    @Test
    fun `TC-REP-026-02 the month's format, the permission and another company`() {
        val c = Dash({ tenant, codes -> signedIn(tenant, *codes) }, ::today)
        val reader = c.client("report.read")
        for (bad in listOf("2026-13", "2025-12", "2027-01", "2026-1", "diciembre")) {
            reader.get("$PATH?month=$bad").andExpect(status().isBadRequest).andExpect(jsonPath("$.params.param").value("month"))
        }
        reader.get(PATH).andExpect(status().isBadRequest).andExpect(jsonPath("$.params.param").value("month"))
        reader.get("$PATH?month=2026-12&page=1").andExpect(status().isBadRequest).andExpect(jsonPath("$.params.param").value("page"))
        c.client("sale.read").get("$PATH?month=2026-12").andExpect(status().isForbidden)
        val other = Dash({ tenant, codes -> signedIn(tenant, *codes) }, ::today)
        assertEquals(0, JsonPath.read<List<Any>>(other.client("report.read").get("$PATH?month=2026-12").json(), "$.items").size)
    }

    private companion object {
        const val PATH = "/api/v1/reports/vat-withheld"
        const val VAT = "112020106"
        const val CARD = "112010103"
    }
}
