package com.bbacore.ledger.coa

import com.bbacore.platform.api.tenant.TenantTransaction
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.simple.JdbcClient
import java.util.UUID

/**
 * BR-COA-006 kept by the database (migration `V20261120130000`), behind the checks of UC-COA-005: what the application role may
 * insert into `account`, and what the check and the trigger refuse when it tries anything else.
 */
class AccountDatabaseTest : AbstractApiTest() {
    @Autowired private lateinit var jdbc: JdbcClient

    @Autowired private lateinit var tenantTransaction: TenantTransaction

    /** Runs [sql] as the application role with [tenant] bound and returns the error's text, or null when it was accepted. */
    private fun refusal(
        tenant: UUID,
        sql: String,
        vararg named: Pair<String, Any?>,
    ): String? =
        runCatching {
            tenantTransaction.execute(tenant) {
                var statement = jdbc.sql(sql).param("tenant", tenant)
                named.forEach { (name, value) -> statement = statement.param(name, value) }
                statement.update()
            }
        }.exceptionOrNull()?.let { error -> generateSequence(error) { it.cause }.mapNotNull { it.message }.joinToString(" | ") }

    private val insert =
        "INSERT INTO account (tenant_id, code, name, parent_id, role) VALUES (:tenant, :code, :name, :parent, :role)"

    @Test
    fun `TC-COA-005-15 the database keeps the rule`() {
        val tenant = TestTenants.create()
        val ids = ChartFixture.load(tenant)

        fun attempt(
            code: String,
            parent: String,
            role: String,
            name: String = "Cuenta de prueba",
        ) = refusal(tenant, insert, "code" to code, "name" to name, "parent" to ids.getValue(parent), "role" to role)

        // The application can never create an official account: it may not name the column.
        val official =
            refusal(
                tenant,
                "INSERT INTO account (tenant_id, code, name, parent_id, role, origin) VALUES (:tenant, '111010109', 'X', :parent, 'POSTING', 'OFFICIAL')",
                "parent" to ids.getValue("1110101"),
            )
        assertTrue(official?.contains("permission denied") == true, official)
        // Nor the status, the settings or the catalogue's own columns.
        val status =
            refusal(
                tenant,
                "INSERT INTO account (tenant_id, code, name, parent_id, role, status) VALUES (:tenant, '111010109', 'X', :parent, 'POSTING', 'INACTIVE')",
                "parent" to ids.getValue("1110101"),
            )
        assertTrue(status?.contains("permission denied") == true, status)

        // The role follows the level.
        val groupAtSix = attempt("111010109", "1110101", "GROUP")
        assertTrue(groupAtSix?.contains("account_company_role_ck") == true, groupAtSix)
        val postingAtFive = attempt("1110109", "11101", "POSTING")
        assertTrue(postingAtFive?.contains("account_company_role_ck") == true, postingAtFive)
        // The parent is an active grouping account whose code the new one extends by exactly one level.
        listOf(
            attempt("111020109", "1110101", "POSTING"),
            attempt("11101019", "1110101", "POSTING"),
            attempt("11101010101", "111010101", "POSTING"),
            attempt("411010309", "4110103", "POSTING"),
        ).forEach { assertTrue(it?.contains("a company account") == true || it?.contains("the code is its parent") == true, it) }
        // No account's code may begin with the new one: 113020201 hangs from 11302.
        val between = attempt("1130202", "11302", "GROUP")
        assertTrue(between?.contains("already begins with it") == true, between)
        // A name with spaces at an end or a control character.
        val padded = attempt("111010109", "1110101", "POSTING", " Caja")
        assertTrue(padded?.contains("account_name_ck") == true, padded)
        val tab = attempt("111010109", "1110101", "POSTING", "Caja\tNorte")
        assertTrue(tab?.contains("account_name_ck") == true, tab)

        // What the application may do: a company account that keeps the rule, marked by the database.
        assertEquals(null, attempt("111010109", "1110101", "POSTING", "Caja Norte"))
        val created = TestTenants.query(tenant, "SELECT origin, status, version FROM account WHERE code = '111010109'").single()
        assertEquals(listOf("COMPANY", "ACTIVE", 1L), listOf(created["origin"], created["status"], created["version"]))
        assertEquals(ChartFixture.rows.size + 1, TestTenants.query(tenant, "SELECT 1 FROM account").size)
        assertEquals(
            ChartFixture.rows.size,
            TestTenants.query(tenant, "SELECT 1 FROM account WHERE origin = 'OFFICIAL'").size,
        )
    }
}
