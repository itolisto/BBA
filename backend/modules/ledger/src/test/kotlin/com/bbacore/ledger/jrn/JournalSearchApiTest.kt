package com.bbacore.ledger.jrn

import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestDimensions
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/** UC-JRN-002 A1: "Consultar partidas", the register's wide search (V338, BR-JRN-024). */
class JournalSearchApiTest : JournalApiTest() {
    private fun World.find(q: String): List<String> =
        client
            .get("/api/v1/journal-entries", "q" to q)
            .andExpect(status().isOk)
            .read<List<String>>("$.items[*].number")
            .sorted()

    private fun dimLine(
        account: UUID,
        debit: Long,
        credit: Long,
        description: String?,
        vararg dimensions: Pair<String, UUID>,
    ): String =
        line(account, debit, credit, description).removeSuffix("}") + dimensions.joinToString("") { (f, id) -> ",\"$f\":\"$id\"" } + "}"

    private fun World.entryOf(
        date: String,
        concept: String,
        reference: String,
        vararg lines: String,
        client: TestClient = this.client,
    ): String {
        val body = """{"date":"$date","concept":"$concept","reference":"$reference","lines":[${lines.joinToString(",")}]}"""
        return post(body, client = client).andExpect(status().isCreated).read("$.number")
    }

    @Test
    fun `TC-JRN-002-19 a token per field, two tokens ANDed`() {
        val w = World()
        val me: String = w.client.get("/api/v1/me").read("$.user.id")
        w.owner("UPDATE app_user SET name = 'Ángela Pérez' WHERE id = '$me'")
        val region = TestDimensions.region(w.tenant, "01")
        val branch = TestDimensions.branch(w.tenant, region, "0107", "Zona Doce")
        val centre = TestDimensions.costCenter(w.tenant, "03", "Operaciones")
        val line = TestDimensions.businessLine(w.tenant, "05", "Abarrotes")
        val project = TestDimensions.project(w.tenant, "001", "Apertura")
        val a =
            w.entryOf(
                "2026-03-15",
                "Compra de papelería",
                "FAC-8841",
                dimLine(
                    w.suppliers,
                    125000,
                    0,
                    "Resma de papel carta",
                    "branchId" to branch,
                    "costCenterId" to centre,
                    "businessLineId" to line,
                    "projectId" to project,
                ),
                line(w.cash, 0, 125000),
            )
        val second = w.other("journal.post", "journal.read")
        val b =
            w.entryOf(
                "2026-04-10",
                "Combustible",
                "REC-77",
                line(w.accounts.getValue("111010102"), 5000, 0),
                line(w.cash, 0, 5000),
                client = second,
            )
        val supplierName: String = w.rows("SELECT name FROM account WHERE code = '211010101'").single()["name"] as String

        // One token per field: each finds the entry that holds it, and not the other.
        mapOf(
            "fac-8841" to "the reference, any case",
            "papeleria" to "the concept, without the accent",
            "211010101" to "an account's code",
            supplierName to "an account's name",
            "operaciones" to "a cost centre's name",
            "abarrotes" to "a business line's name",
            "05" to "a business line's code",
            "apertura" to "a project's name",
            "0107" to "a branch's code",
            "zona doce" to "a branch's name",
            "angela" to "the recorder, without the accent",
            "PÉREZ" to "the recorder, with it",
            "1250" to "an amount",
            "1,250.00" to "an amount with its thousands",
            "q 1,250.00" to "an amount with the quetzal sign",
            "15/03/2026" to "a date",
        ).forEach { (token, what) -> assertEquals(listOf(a), w.find(token), "$what: $token") }
        assertEquals(listOf(b), w.find("111010102"))
        assertEquals(listOf(b), w.find("rec-77"))
        assertEquals(listOf(a, b).sorted(), w.find("2026"), "the number of both")
        // Every token must match, each wherever it likes.
        assertEquals(listOf(a), w.find("papeleria operaciones 15/03/2026"))
        assertEquals(emptyList<String>(), w.find("papeleria combustible"))
        assertEquals(emptyList<String>(), w.find("nada"))
        // A line's description is not searched (UC-JRN-002 A1: no index serves it at volume).
        assertEquals(emptyList<String>(), w.find("resma"))
        // A token that reads as an amount is exact, not a substring of one.
        assertEquals(emptyList<String>(), w.find("125"))
    }

    @Test
    fun `TC-JRN-002-21 too many tokens, wildcards as text, another company's names`() {
        val w = World()
        val b = World()
        val bMe: String = b.client.get("/api/v1/me").read("$.user.id")
        b.owner("UPDATE app_user SET name = 'Fulano Forastero' WHERE id = '$bMe'")
        b.owner("UPDATE account SET name = 'Cuenta Secreta Ajena' WHERE code = '111010102'")
        b.entryOf("2026-03-10", "Descuento 10% _especial", "X-1", line(b.suppliers, 100, 0), line(b.cash, 0, 100))
        w.entryOf("2026-03-10", "Descuento normal", "X-2", line(w.suppliers, 100, 0), line(w.cash, 0, 100))

        // Nine words are refused; eight are not.
        w.client
            .get("/api/v1/journal-entries", "q" to "a b c d e f g h i")
            .expectError(400, "QUERY_PARAM_INVALID")
            .andExpect(jsonPath("$.params.param").value("q"))
        w.client.get("/api/v1/journal-entries", "q" to "a b c d e f g h").andExpect(status().isOk)
        // `%` and `_` are text.
        assertEquals(1, b.find("10%").size)
        assertEquals(1, b.find("_especial").size)
        assertEquals(0, w.find("%").size)
        assertEquals(0, w.find("_").size)
        // Another company's account name or user name finds nothing.
        assertEquals(0, w.find("secreta").size)
        assertEquals(0, w.find("forastero").size)
        assertEquals(1, b.find("forastero").size)
    }
}
