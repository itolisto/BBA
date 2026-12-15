package com.bbacore.partners.cli

import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestTenants
import com.bbacore.testsupport.TestUsers
import com.jayway.jsonpath.JsonPath
import org.springframework.test.web.servlet.ResultActions
import java.util.UUID

/**
 * The fixtures of the store-credit matrix's tests (UC-CLI-026..033, V270 build, track T-AR slice A1): a company, its people and the
 * versions in each state, all through the API; the owner role writes only what a test breaks on purpose.
 */
abstract class StoreCreditMatrixTestBase : AbstractApiTest() {
    protected val path = "/api/v1/store-credit-matrices"
    protected val preparer = arrayOf("store_credit.read", "store_credit_matrix.prepare")
    protected val approver = arrayOf("store_credit.read", "store_credit_matrix.approve")

    protected class Person(
        val client: TestClient,
        val id: UUID,
    )

    protected inner class Company {
        val tenant: UUID = TestTenants.create()

        fun person(vararg permissions: String): Person {
            val p = TestUsers.createUser(tenant, *permissions)
            val id = TestTenants.query(tenant, "SELECT id FROM app_user WHERE identity_id = ?", p.identityId).single()["id"] as UUID
            return Person(client().also { it.signIn(p.email) }, id)
        }

        fun row(
            id: String,
            columns: String,
        ): Map<String, Any?> =
            TestTenants.query(tenant, "SELECT $columns FROM store_credit_matrix WHERE id = ?", UUID.fromString(id)).single()

        fun version(id: String): Long = (row(id, "version")["version"] as Number).toLong()

        fun status(id: String): String = row(id, "status")["status"] as String

        fun rangeRows(id: String): List<Map<String, Any?>> =
            TestTenants.query(
                tenant,
                "SELECT row_no, ceiling, first_purchase, second_purchase FROM store_credit_matrix_range WHERE matrix_id = ? ORDER BY row_no",
                UUID.fromString(id),
            )

        /** The message of what the owner role's [sql] broke, or null when it went through. */
        fun attempt(vararg sql: String): String? = TestTenants.ownerAttempt(tenant, *sql)

        fun owner(vararg sql: String) {
            TestTenants.asOwner(tenant) { c -> c.createStatement().use { st -> sql.forEach { st.execute(it) } } }
        }

        fun events(action: String) = auditEvents(tenant, action)

        /** UC-CLI-027 as [who]: a draft. */
        fun draft(who: Person): String =
            createdBy(who)
                .andExpect(
                    org.springframework.test.web.servlet.result.MockMvcResultMatchers
                        .status()
                        .isCreated,
                ).read("$.id")

        fun createdBy(who: Person): ResultActions = who.client.post(path, null, mapOf("Idempotency-Key" to UUID.randomUUID().toString()))

        fun act(
            who: Person,
            id: String,
            action: String,
            body: String? = null,
            version: Long? = version(id),
        ): ResultActions = who.client.post("$path/$id/$action", body, version?.let { mapOf("If-Match" to "\"$it\"") } ?: emptyMap())

        fun put(
            who: Person,
            id: String,
            body: String,
            version: Long? = version(id),
        ): ResultActions =
            if (version ==
                null
            ) {
                who.client.put("$path/$id/ranges", body)
            } else {
                who.client.put("$path/$id/ranges", body, "\"$version\"")
            }

        /** [id] submitted by [by]. */
        fun submitted(
            by: Person,
            id: String,
        ): String = id.also { act(by, it, "submit").ok() }

        /** A version created by [by] and approved by [approver], with [body]'s ranges when given: it is in force. */
        fun inForce(
            by: Person,
            approver: Person,
            body: String? = null,
        ): String {
            val id = draft(by)
            if (body != null) put(by, id, body).ok()
            submitted(by, id)
            act(approver, id, "approve").ok()
            return id
        }
    }

    protected fun ResultActions.ok(): ResultActions = also { check(andReturn().response.status == 200) { body() } }

    protected fun ResultActions.body(): String = andReturn().response.contentAsString

    protected fun <T> ResultActions.read(path: String): T = JsonPath.read(body(), path)

    protected fun ranges(vararg rows: Triple<Long, Int, Int>): String =
        rows.joinToString(
            prefix = "{\"ranges\":[",
            postfix = "]}",
        ) { (c, f, s) -> "{\"ceiling\":$c,\"firstPurchase\":$f,\"secondPurchase\":$s}" }
}
