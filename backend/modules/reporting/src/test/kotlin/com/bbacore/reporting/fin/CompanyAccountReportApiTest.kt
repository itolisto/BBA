package com.bbacore.reporting.fin

import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/** UC-COA-005 seen from the books: a sub-account the company creates takes entries and the reports add it under its parent. */
class CompanyAccountReportApiTest : ReportApiTest() {
    @Test
    fun `TC-COA-005-16 a new account in the books`() {
        val w = World("report.read", "journal.post", "journal.read", "account.read", "account.create")
        val created =
            w.client
                .post(
                    "/api/v1/accounts",
                    """{"parentId":"${w.id("1110101")}","code":"111010103","name":"Caja Sucursal Norte"}""",
                    mapOf("Idempotency-Key" to UUID.randomUUID().toString()),
                ).andExpect(status().isCreated)
                .andReturn()
                .response.contentAsString
        val account = JsonPath.read<String>(created, "$.id")
        val entry =
            """{"date":"2026-03-10","concept":"Fondo de la sucursal","reference":null,"lines":[""" +
                """{"accountId":"$account","description":null,"debit":50000,"credit":0},""" +
                """{"accountId":"${w.id(SUPPLIERS)}","description":null,"debit":0,"credit":50000}]}"""
        w.client
            .post("/api/v1/journal-entries", entry, mapOf("Idempotency-Key" to UUID.randomUUID().toString()))
            .andExpect(status().isCreated)

        val six = w.json("trial-balance", "from" to "2026-03-01", "to" to "2026-03-31", "level" to "6")
        assertEquals(50_000, (row(six, "rows", "111010103")["closingDebit"] as Number).toLong())
        val five = w.json("trial-balance", "from" to "2026-03-01", "to" to "2026-03-31", "level" to "5")
        assertEquals(50_000, (row(five, "rows", "1110101")["closingDebit"] as Number).toLong())
        for (body in listOf(six, five)) {
            assertEquals(amount(body, "$.totals.debit"), amount(body, "$.totals.credit"))
            assertTrue(read<Boolean>(body, "$.balanced.closing"))
        }
    }

    @Test
    fun `TC-COA-005-16 a chain under a new group of a root lands in a section of each statement`() {
        val w = World("report.read", "journal.post", "journal.read", "account.read", "account.create")

        /** Creates the chain of codes under [root], one level at a time; returns the posting account's id. */
        fun chain(
            root: String,
            vararg codes: String,
        ): String =
            codes.fold(w.id(root).toString()) { parent, code ->
                val answer =
                    w.client
                        .post(
                            "/api/v1/accounts",
                            """{"parentId":"$parent","code":"$code","name":"Cuenta propia $code"}""",
                            mapOf("Idempotency-Key" to UUID.randomUUID().toString()),
                        ).andExpect(status().isCreated)
                        .andReturn()
                        .response.contentAsString
                JsonPath.read(answer, "$.id")
            }

        fun post(
            debit: String,
            credit: String,
        ) {
            val entry =
                """{"date":"2026-03-10","concept":"Cuenta propia","reference":null,"lines":[""" +
                    """{"accountId":"$debit","description":null,"debit":70000,"credit":0},""" +
                    """{"accountId":"$credit","description":null,"debit":0,"credit":70000}]}"""
            w.client
                .post("/api/v1/journal-entries", entry, mapOf("Idempotency-Key" to UUID.randomUUID().toString()))
                .andExpect(status().isCreated)
        }

        // An asset under a new level-2 group of the root 1, against an income under a new level-2 group of the root 4.
        val asset = chain("1", "14", "141", "14101", "1410101", "141010101")
        val income = chain("4", "43", "431", "43101", "4310101", "431010101")
        post(asset, income)

        val sheet = w.json("balance-sheet", "asOf" to "2026-03", "level" to "6")
        assertEquals(0, amount(sheet, "$.difference"))
        assertEquals(70_000, amount(sheet, "$.totalAssets"))
        assertEquals(70_000, section(sheet, "groups", "NON_CURRENT_ASSETS"))
        assertEquals(70_000, amount(sheet, "$.yearResult"))
        val statement = w.json("income-statement", "from" to "2026-01", "to" to "2026-03")
        assertEquals(70_000, section(statement, "sections", "OTHER_INCOME"))
        assertEquals(70_000, amount(statement, "$.result"))
    }

    /** The amount of the one section of [list] with [key]. */
    private fun section(
        json: String,
        list: String,
        key: String,
    ): Long = read<List<Number>>(json, "$.$list[?(@.key == '$key')].amount").single().toLong()

    private companion object {
        const val SUPPLIERS = "211010101"
    }
}
