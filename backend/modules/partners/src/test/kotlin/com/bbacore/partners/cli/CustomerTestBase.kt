package com.bbacore.partners.cli

import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.LedgerSeed
import com.bbacore.testsupport.PostgresTestContainer
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestTenants
import com.jayway.jsonpath.JsonPath
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.sql.SQLException
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/** UC-CLI-001..009: what the customer tests share (the supplier tests' fixture, `partners.sup.SupplierApiTest`, for customers). */
abstract class CustomerTestBase : AbstractApiTest() {
    protected val path = "/api/v1/customers"

    /** Today's business date in Guatemala, by the service's own expression (the test clock is UTC whatever zone it is given). */
    protected val today: LocalDate get() = clock.instant().atZone(ZoneId.of("America/Guatemala")).toLocalDate()
    protected val year get() = today.year

    /**
     * A company with its consumer final (made as the company's creation will make it: the owner calls the migration's function) and
     * its four people: the assistant requests, the reviewer validates, the manager approves and stops.
     */
    protected inner class Company(
        val tenant: UUID = TestTenants.create(),
    ) {
        val finalConsumer: String =
            TestTenants
                .asOwner(tenant) { connection ->
                    connection.prepareStatement("SELECT customer_final_consumer_create(?)").use {
                        it.setObject(1, tenant)
                        it.executeQuery().use { rows -> rows.next().let { rows.getObject(1, UUID::class.java) } }
                    }
                }.toString()
        val assistant = signedIn(tenant, READ, CREATE, UPDATE)
        val reviewer = signedIn(tenant, READ, REVIEW)
        val manager = signedIn(tenant, READ, APPROVE, BLOCK)
        val admin = signedIn(tenant, READ, CREATE, UPDATE, REVIEW, APPROVE, BLOCK)

        fun idOf(client: TestClient): String = client.get("/api/v1/me").read("$.user.id")

        /** A customer requested by [by] with [fields] over a qualified body; returns its id. */
        fun request(
            fields: String = "",
            by: TestClient = assistant,
            nit: String = nextNit(),
            name: String = "Cliente $nit, S.A.",
        ): String = create(by, body(nit, fields, name)).andExpect(status().isCreated).read("$.id")

        fun version(id: String): String = assistant.get("$path/$id").read<Int>("$.version").toString()

        fun validate(
            id: String,
            by: TestClient = reviewer,
        ): ResultActions = by.post("$path/$id/validate", null, ifMatch(version(id)))

        fun approve(
            id: String,
            by: TestClient = manager,
        ): ResultActions = by.post("$path/$id/approve", null, ifMatch(version(id)))

        fun stop(
            id: String,
            status: String,
            by: TestClient = manager,
        ): ResultActions = by.post("$path/$id/stop", """{"status":"$status","reason":"Motivo de prueba"}""", ifMatch(version(id)))

        /**
         * An active customer made ANTERIOR, as the T-AR migration leaves a customer from before (BR-CLI-013); the owner role alone may
         * write it (`customer_segment_guard`). Its version goes up by one.
         */
        fun anterior(fields: String = ""): String {
            val id = active(fields)
            check(owner(tenant, "UPDATE customer SET segment = 'ANTERIOR', version = version + 1 WHERE id = '$id'") == null)
            return id
        }

        /** A customer taken to ACTIVO by three people. */
        fun active(fields: String = ""): String {
            val id = request(fields)
            validate(id).andExpect(status().isOk)
            approve(id).andExpect(status().isOk)
            return id
        }

        fun query(
            sql: String,
            vararg parameters: Any?,
        ) = TestTenants.query(tenant, sql, *parameters)

        fun roundId(customer: String): UUID =
            query("SELECT current_round_id FROM customer WHERE id = ?", UUID.fromString(customer)).single()["current_round_id"] as UUID

        fun rounds(customer: String): List<String?> =
            query("SELECT status FROM approval_round WHERE subject_id = ? ORDER BY number", UUID.fromString(customer)).map {
                it["status"] as String?
            }

        /** The V41 chart in this company with [roles] naming accounts by code, as the owner role; the ids by code. */
        fun chart(vararg roles: Pair<String, String>): Map<String, UUID> {
            val chart = LedgerSeed.chart(tenant)
            roles.forEach { (role, code) -> role(chart, role, code) }
            return chart
        }

        fun role(
            chart: Map<String, UUID>,
            role: String,
            code: String,
        ) = owner(tenant, "INSERT INTO system_account (tenant_id, role, account_id) VALUES ('$tenant', '$role', '${chart.getValue(code)}')")
            .also { check(it == null) { "role $role: $it" } }
    }

    private var nits = 5_000_000L

    protected fun nextNit(): String = "${nits++}1"

    /**
     * A body that passes BR-CLI-010: the fiscal mark on, on cash, not exempt; segment INSTITUCIONAL (BR-CLI-013: credit allowed, no
     * employee code) unless [fields] names one.
     */
    protected fun body(
        nit: String,
        fields: String = "",
        name: String = "Cliente $nit, S.A.",
    ): String =
        """{"legalName":"$name","nit":"$nit","fiscalVerified":true""" +
            (if ("\"segment\"" in fields) "" else ""","segment":"INSTITUCIONAL"""") +
            (if (fields.isEmpty()) "" else ",$fields") + "}"

    private var codes = 1_000

    /** A new employee code of the company's own form (synthetic: never a real one). */
    protected fun nextCode(): String = "E-${codes++}"

    protected fun create(
        client: TestClient,
        json: String,
        key: String = UUID.randomUUID().toString(),
    ): ResultActions = client.post(path, json, mapOf("Idempotency-Key" to key))

    protected fun ifMatch(version: String) = mapOf("If-Match" to "\"$version\"")

    protected fun ResultActions.expectError(
        httpStatus: Int,
        code: String,
    ): ResultActions = andExpect(status().`is`(httpStatus)).andExpect(jsonPath("$.code").value(code))

    protected fun ResultActions.body(): String = andReturn().response.contentAsString

    protected fun <T> ResultActions.read(path: String): T = JsonPath.read(body(), path)

    protected fun ResultActions.fieldErrors(): Set<Pair<String, String>> =
        JsonPath
            .read<List<String>>(
                body(),
                "$.fieldErrors[*].field",
            ).zip(JsonPath.read<List<String>>(body(), "$.fieldErrors[*].code"))
            .toSet()

    /** The SQLState of a statement run as the owner with [tenant] bound, or null when it succeeds. */
    protected fun owner(
        tenant: UUID,
        sql: String,
    ): String? =
        runCatching { TestTenants.asOwner(tenant) { it.createStatement().executeUpdate(sql) } }
            .exceptionOrNull()
            ?.let { (it as SQLException).sqlState }

    /** The rows of [sql] read as the application role with [tenant] bound: what RLS alone lets it see. Rolled back. */
    protected fun asApp(
        tenant: UUID,
        sql: String,
    ): Result<List<Map<String, Any?>>> =
        PostgresTestContainer.appConnection().use { connection ->
            connection.autoCommit = false
            try {
                connection.prepareStatement("SELECT set_config('app.tenant_id', ?, true)").use {
                    it.setString(1, tenant.toString())
                    it.execute()
                }
                runCatching {
                    connection.createStatement().use { statement ->
                        if (!statement.execute(sql)) return@runCatching emptyList()
                        statement.resultSet.use { rows ->
                            val columns = (1..rows.metaData.columnCount).map { rows.metaData.getColumnLabel(it) }
                            buildList { while (rows.next()) add(columns.associateWith { rows.getObject(it) }) }
                        }
                    }
                }
            } finally {
                connection.rollback()
            }
        }

    protected companion object {
        const val READ = "customer.read"
        const val CREATE = "customer.create"
        const val UPDATE = "customer.update"
        const val REVIEW = "customer.review"
        const val APPROVE = "customer.approve"
        const val BLOCK = "customer.block"
        const val CHECK = "23514"
    }
}
