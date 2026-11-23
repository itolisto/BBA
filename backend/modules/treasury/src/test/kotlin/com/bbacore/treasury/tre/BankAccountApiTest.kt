package com.bbacore.treasury.tre

import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.LedgerSeed
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestTenants
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.sql.SQLException
import java.util.UUID

/** UC-TRE-001..004: the company's bank accounts (BR-TRE-002, BR-TRE-003). */
class BankAccountApiTest : AbstractApiTest() {
    private val path = "/api/v1/bank-accounts"

    private inner class Company {
        val tenant: UUID = TestTenants.create()
        val accounts: Map<String, UUID> = LedgerSeed.chart(tenant)
        val admin = signedIn(tenant, "bank.read", "bank_account.create", "bank_account.update")
        val reader = signedIn(tenant, "bank.read")

        fun create(
            ledger: String = "111020101",
            number: String = "000-123456-7",
            bank: String = "Banco Industrial",
            name: String = "BI $number",
            by: TestClient = admin,
        ): ResultActions =
            by.post(
                path,
                """{"name":"$name","bankName":"$bank","accountType":"MONETARIA","accountNumber":"$number","ledgerAccountId":"${accounts.getValue(
                    ledger,
                )}"}""",
                key(),
            )

        fun created(
            ledger: String = "111020101",
            number: String = "000-123456-7",
            bank: String = "Banco Industrial",
            name: String = "BI $number",
        ): String = create(ledger, number, bank, name).andExpect(status().isCreated).read("$.id")
    }

    private fun key() = mapOf("Idempotency-Key" to UUID.randomUUID().toString())

    private fun ResultActions.body(): String = andReturn().response.contentAsString

    private fun <T> ResultActions.read(path: String): T = JsonPath.read(body(), path)

    private fun ResultActions.fieldCodes(): List<String> = JsonPath.read(body(), "$.fieldErrors[*].code")

    private fun ResultActions.expectError(
        httpStatus: Int,
        code: String,
    ): ResultActions = andExpect(status().`is`(httpStatus)).andExpect(jsonPath("$.code").value(code))

    @Test
    fun `TC-TRE-001-02 filters, default order and sort`() {
        val c = Company()
        c.created("111020101", "1", "Banco Industrial", "Zeta")
        val bac = c.created("111020102", "2", "BAC Credomatic", "Alfa")
        assertEquals(listOf("Alfa", "Zeta"), c.reader.get(path).read<List<String>>("$.items[*].name"))
        assertEquals(listOf("Alfa", "Zeta"), c.reader.get(path, "sort" to "bankName").read<List<String>>("$.items[*].name"))
        assertEquals(listOf("Zeta"), c.reader.get(path, "q" to "industrial").read<List<String>>("$.items[*].name"))
        c.admin.patch("$path/$bac", """{"active":false}""", "\"1\"").andExpect(status().isOk)
        assertEquals(listOf("Zeta"), c.reader.get(path, "active" to "true").read<List<String>>("$.items[*].name"))
        assertEquals(2, c.reader.get(path).read<Int>("$.page.total"))
        c.reader.get(path, "sort" to "number").expectError(400, "SORT_FIELD_INVALID")
        c.reader.get(path, "active" to "si").expectError(400, "QUERY_PARAM_INVALID")
    }

    @Test
    fun `TC-TRE-001-03 tenant isolation, TC-TRE-001-04 no permission`() {
        val a = Company()
        val b = Company()
        a.created()
        assertEquals(
            0,
            b.reader
                .get(path)
                .read<List<Any>>("$.items")
                .size,
        )
        signedIn(a.tenant, "account.read").get(path).expectError(403, "AUTH_FORBIDDEN")
    }

    @Test
    fun `TC-TRE-002-02 body, not found and tenant isolation`() {
        val c = Company()
        val id = c.created()
        val page =
            c.reader
                .get("$path/$id")
                .andExpect(status().isOk)
                .andExpect(header().string("ETag", "\"1\""))
        assertEquals("GTQ", page.read<String>("$.currency"))
        assertEquals("111020101", page.read<String>("$.ledgerAccount.code"))
        assertEquals("MONETARIA", page.read<String>("$.accountType"))
        Company().reader.get("$path/$id").expectError(404, "RESOURCE_NOT_FOUND")
        c.reader.get("$path/nope").expectError(404, "RESOURCE_NOT_FOUND")
    }

    @Test
    fun `TC-TRE-003-02 created with audit`() {
        val c = Company()
        val created = c.create().andExpect(status().isCreated).andExpect(header().exists("Location"))
        assertEquals(true, created.read<Boolean>("$.active"))
        assertEquals(1, created.read<Int>("$.version"))
        val event = auditEvents(c.tenant, "bank_account.create").single()
        assertTrue(event.after!!.contains("111020101") && event.after!!.contains("000-123456-7"), event.after)
    }

    private fun Company.owner(sql: String) = TestTenants.asOwner(tenant) { it.createStatement().use { s -> s.execute(sql) } }

    private fun Company.role(
        role: String,
        code: String,
    ) = owner("INSERT INTO system_account (tenant_id, role, account_id) VALUES ('$tenant', '$role', '${accounts.getValue(code)}')")

    @Test
    fun `TC-TRE-003-06 a controlled ledger account`() {
        val c = Company()
        mapOf(
            "CASH" to "111010101",
            "BANK" to "111020101",
            "RECEIVABLES" to "112010102",
            "INVENTORY" to "113010201",
            "VAT_CREDIT" to "112020101",
        ).forEach { (role, code) -> c.role(role, code) }
        listOf("111010101", "112010102", "112010103", "112020101").forEachIndexed { i, code ->
            assertEquals(
                listOf("REFERENCE_NOT_ALLOWED"),
                c.create(code, "90$i").expectError(400, "VALIDATION_FAILED").fieldCodes(),
                code,
            )
        }
        assertEquals(0, TestTenants.query(c.tenant, "SELECT 1 FROM bank_account").size)
        c.created("111020101")
        val refused =
            assertThrows(SQLException::class.java) {
                c.owner(
                    "INSERT INTO bank_account (tenant_id, name, bank_name, account_type, account_number, ledger_account_id) VALUES " +
                        "('${c.tenant}', 'X', 'Y', 'MONETARIA', '1', '${c.accounts.getValue("113010201")}')",
                )
            }
        assertTrue(refused.message.orEmpty().contains("BR-TRE-007"), refused.message)
    }

    @Test
    fun `TC-COA-007-13 an account a bank account holds`() {
        val c = Company()
        c.created("111020102")
        val accountant = signedIn(c.tenant, "account.read", "account.update")

        fun put(
            role: String,
            code: String,
        ) = accountant.put("/api/v1/system-accounts/$role", """{"accountId":"${c.accounts.getValue(code)}"}""", "\"0\"")
        put("CASH", "111020102")
            .expectError(422, "COA_ACCOUNT_HELD")
            .andExpect(jsonPath("$.params.account").value("111020102"))
            .andExpect(jsonPath("$.params.holder").value("BANK_ACCOUNT"))
        put("RECEIVABLES", "111020103").expectError(422, "COA_ACCOUNT_HELD")
        assertEquals(0, TestTenants.query(c.tenant, "SELECT 1 FROM system_account").size)
        put("BANK", "111020102").andExpect(status().isOk)
        listOf("CASH" to "111020102", "RECEIVABLES" to "111020103").forEach { (role, code) ->
            val refused = assertThrows(SQLException::class.java) { c.role(role, code) }
            assertTrue(refused.message.orEmpty().contains("BR-TRE-007"), refused.message)
        }
    }

    @Test
    fun `TC-TRE-003-03 validation`() {
        val c = Company()
        c.created()
        assertEquals(
            listOf("NOT_UNIQUE"),
            c.create("111020102", "000 123456 7", "banco industrial").expectError(400, "VALIDATION_FAILED").fieldCodes(),
        )
        assertEquals(listOf("NOT_UNIQUE"), c.create("111020101", "999").expectError(400, "VALIDATION_FAILED").fieldCodes())
        assertEquals(
            listOf("REFERENCE_NOT_ALLOWED"),
            c.create("11102", "998").expectError(400, "VALIDATION_FAILED").fieldCodes(),
            "a group",
        )
        assertEquals(
            listOf("REFERENCE_NOT_ALLOWED"),
            c.create("211010101", "997").expectError(400, "VALIDATION_FAILED").fieldCodes(),
            "a liability",
        )
        TestTenants.asOwner(c.tenant) {
            it.createStatement().executeUpdate("UPDATE account SET status = 'INACTIVE', version = version + 1 WHERE code = '111020103'")
        }
        assertEquals(listOf("REFERENCE_INACTIVE"), c.create("111020103", "996").expectError(400, "VALIDATION_FAILED").fieldCodes())
        val unknown =
            c.admin.post(
                path,
                """{"name":"X","bankName":"B","accountType":"MONETARIA","accountNumber":"1","ledgerAccountId":"${UUID.randomUUID()}"}""",
                key(),
            )
        assertEquals(listOf("REFERENCE_NOT_FOUND"), unknown.expectError(400, "VALIDATION_FAILED").fieldCodes())
        val shape =
            c.admin.post(
                path,
                """{"name":"","bankName":"B","accountType":"CORRIENTE","accountNumber":"12-ab","currency":"USD","ledgerAccountId":"x"}""",
                key(),
            )
        val fields = JsonPath.read<List<String>>(shape.expectError(400, "VALIDATION_FAILED").body(), "$.fieldErrors[*].field").toSet()
        assertEquals(setOf("name", "accountType", "accountNumber", "currency", "ledgerAccountId"), fields)
    }

    @Test
    fun `TC-TRE-003-04 idempotent replay, TC-TRE-003-05 no permission`() {
        val c = Company()
        val k = key()
        val body =
            """{"name":"BI","bankName":"Banco Industrial","accountType":"AHORRO","accountNumber":"5","ledgerAccountId":"${c.accounts.getValue(
                "111020101",
            )}"}"""
        val first = c.admin.post(path, body, k).andExpect(status().isCreated)
        val again = c.admin.post(path, body, k).andExpect(status().isCreated)
        assertEquals(first.read<String>("$.id"), again.read<String>("$.id"))
        assertEquals(1, c.reader.get(path).read<Int>("$.page.total"))
        c.create(by = c.reader, ledger = "111020102").expectError(403, "AUTH_FORBIDDEN")
    }

    @Test
    fun `TC-TRE-004-02 change and audit`() {
        val c = Company()
        val id = c.created()
        val changed =
            c.admin
                .patch("$path/$id", """{"name":"Principal","ledgerAccountId":"${c.accounts.getValue("111020104")}"}""", "\"1\"")
                .andExpect(status().isOk)
                .andExpect(header().string("ETag", "\"2\""))
        assertEquals("Principal", changed.read<String>("$.name"))
        assertEquals("111020104", changed.read<String>("$.ledgerAccount.code"))
        val event = auditEvents(c.tenant, "bank_account.update").single()
        assertTrue(event.before!!.contains("111020101") && event.after!!.contains("111020104"), event.after)
        val same = c.admin.patch("$path/$id", """{"name":"Principal"}""", "\"2\"").andExpect(status().isOk)
        assertEquals(2, same.read<Int>("$.version"))
    }

    @Test
    fun `TC-TRE-004-03 stale and missing If-Match, TC-TRE-004-04 deactivate`() {
        val c = Company()
        val id = c.created()
        c.admin.patch("$path/$id", """{"name":"X"}""", "\"5\"").expectError(412, "VERSION_CONFLICT")
        c.admin.patch("$path/$id", """{"name":"X"}""").expectError(428, "VERSION_REQUIRED")
        val off = c.admin.patch("$path/$id", """{"active":false}""", "\"1\"").andExpect(status().isOk)
        assertEquals(false, off.read<Boolean>("$.active"))
        assertEquals(1, c.reader.get(path).read<Int>("$.page.total"), "never deleted")
        c.reader.patch("$path/$id", """{"active":true}""", "\"2\"").expectError(403, "AUTH_FORBIDDEN")
        c.admin.delete("$path/$id").andExpect(status().`is`(405))
        // A closed account frees its ledger account and its number for a new one; it cannot come back while they are taken.
        c.created()
        val back = c.admin.patch("$path/$id", """{"active":true}""", "\"2\"").expectError(400, "VALIDATION_FAILED")
        assertEquals(listOf("NOT_UNIQUE", "NOT_UNIQUE"), back.fieldCodes())
    }

    @Test
    fun `TC-TRE-004-05 validation`() {
        val c = Company()
        val id = c.created()
        c.created("111020102", "2")
        assertEquals(
            listOf("NOT_UNIQUE"),
            c.admin
                .patch(
                    "$path/$id",
                    """{"ledgerAccountId":"${c.accounts.getValue("111020102")}"}""",
                    "\"1\"",
                ).expectError(400, "VALIDATION_FAILED")
                .fieldCodes(),
        )
        assertEquals(
            listOf("NOT_UNIQUE"),
            c.admin
                .patch("$path/$id", """{"accountNumber":"2"}""", "\"1\"")
                .expectError(400, "VALIDATION_FAILED")
                .fieldCodes(),
        )
        // An inactive account's new ledger account is still checked: a field error, never an internal one.
        val closed = c.created("111020104", "77")
        c.admin.patch("$path/$closed", """{"active":false}""", "\"1\"").andExpect(status().isOk)
        assertEquals(
            listOf("REFERENCE_NOT_ALLOWED"),
            c.admin
                .patch("$path/$closed", """{"ledgerAccountId":"${c.accounts.getValue("211010101")}"}""", "\"2\"")
                .expectError(400, "VALIDATION_FAILED")
                .fieldCodes(),
        )
        assertEquals(
            listOf("UNKNOWN_FIELD"),
            c.admin
                .patch("$path/$id", """{"currency":"USD"}""", "\"1\"")
                .expectError(400, "VALIDATION_FAILED")
                .fieldCodes(),
        )
        assertEquals(
            listOf("REQUIRED"),
            c.admin
                .patch("$path/$id", """{"name":null}""", "\"1\"")
                .expectError(400, "VALIDATION_FAILED")
                .fieldCodes(),
        )
    }
}
