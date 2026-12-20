package com.bbacore.payroll.prl

import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestDimensions
import com.bbacore.testsupport.TestTenants
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.sql.SQLException
import java.time.Instant
import java.util.UUID

/**
 * UC-PRL-008 (BR-PRL-022): a guard's post from a date, and UC-PRL-009 as revised (the termination ends it); `partners`' contract
 * lines named by an assignment are ended, not deleted (`ContractReferences`). The contracts are written as the owner role: `payroll`'s
 * tests run without `inventory`, whose `ContractServices` UC-CLI-023 needs. Every person here is invented.
 */
class PostAssignmentApiTest : AbstractApiTest() {
    private val path = "/api/v1/payroll/employees"

    @BeforeEach
    fun pinClock() {
        clock.setTo(Instant.parse("2026-07-01T18:00:00Z"))
    }

    private var cuis = 3_000_000_000_000L + (System.nanoTime() % 1_000_000L) * 1_000L

    private inner class Company(
        val tenant: UUID = TestTenants.create(),
    ) {
        val hr =
            signedIn(
                tenant,
                PrlPermissions.READ,
                PrlPermissions.EMPLOYEE,
                "employee.read",
                "employee.create",
                "customer.read",
                "customer.update",
            )
        val branch: UUID = TestDimensions.branch(tenant, TestDimensions.region(tenant, "01"), "0101")
        val project: UUID = TestDimensions.project(tenant, "001")
        private val customer: UUID = customer()
        private val service: UUID =
            UUID.randomUUID().also {
                owner(
                    "INSERT INTO product (id, tenant_id, code, name, kind, purchasable, consumable) VALUES ('$it', '$tenant', " +
                        "'SEG-${it.toString().take(6).uppercase()}', 'Servicio de seguridad', 'SERVICIO', false, false); " +
                        "INSERT INTO product_price_tier (tenant_id, product_id, from_quantity, unit_price) VALUES ('$tenant', '$it', 0, 4500)",
                )
            }

        fun owner(sql: String) = TestTenants.asOwner(tenant) { it.createStatement().executeUpdate(sql) }

        /** An `INSTITUCIONAL` customer under validation, written as `AssetSaleFixture` does: its round, the submission, the row. */
        private fun customer(): UUID {
            val id = UUID.randomUUID()
            val round = UUID.randomUUID()
            TestTenants.asOwner(tenant) { connection ->
                connection.createStatement().use { st ->
                    st.executeUpdate(
                        "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at) " +
                            "VALUES ('$round', '$tenant', 'CUSTOMER', '$id', 1, now())",
                    )
                    st.executeUpdate(
                        "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) " +
                            "VALUES ('$tenant', '$round', 'SUBMIT', '${UUID.randomUUID()}', now())",
                    )
                    st.executeUpdate(
                        "INSERT INTO customer (id, tenant_id, code, status, current_round_id, legal_name, nit, id_kind, customer_type, " +
                            "segment, created_by, updated_by) VALUES ('$id', '$tenant', 'CLI-2026-000001', 'PENDIENTE_VALIDACION', " +
                            "'$round', 'Cliente institucional demo, S.A.', '56781234', 'NIT', 'EMPRESA', 'INSTITUCIONAL', " +
                            "'${UUID.randomUUID()}', '${UUID.randomUUID()}')",
                    )
                }
            }
            return id
        }

        /** A contract with its lines, as the owner role; the lines' ids by number. */
        fun contract(
            reference: String,
            from: String? = null,
            to: String? = null,
            rental: Boolean = false,
        ): List<UUID> {
            val contract = UUID.randomUUID()
            owner(
                "INSERT INTO customer_contract (id, tenant_id, customer_id, reference, unit, valid_from, valid_to, project_id) VALUES " +
                    "('$contract', '$tenant', '$customer', '$reference', 'Sede', ${from?.let { "'$it'" } ?: "NULL"}, " +
                    "${to?.let { "'$it'" } ?: "NULL"}, '$project')",
            )
            val post = UUID.randomUUID()
            owner(
                "INSERT INTO customer_contract_line (id, tenant_id, contract_id, number, kind, product_id, description, schedule, " +
                    "shift_hours, monthly_hours) VALUES ('$post', '$tenant', '$contract', 1, 'PUESTO', '$service', 'Garita', '24x24', " +
                    "24000, 360000)",
            )
            if (!rental) return listOf(post)
            val rent = UUID.randomUUID()
            owner(
                "INSERT INTO customer_contract_line (id, tenant_id, contract_id, number, kind, product_id, quantity) VALUES " +
                    "('$rent', '$tenant', '$contract', 2, 'RENTA', '$service', 1000)",
            )
            return listOf(post, rent)
        }

        fun file(
            code: String,
            scheme: String = "TURNOS",
            salaryFrom: String? = null,
        ): String {
            val partner =
                hr
                    .post("/api/v1/employees", """{"name":"Colaborador demo $code","cui":"${cuis++}"}""", key())
                    .andExpect(status().isCreated)
                    .read<String>("$.id")
            return hr
                .post(
                    path,
                    """{"employeeId":"$partner","employeeCode":"$code","scheme":"$scheme","position":"Agente de seguridad",""" +
                        """"hireDate":"2026-02-01","workCentre":"CE1","activity":"NO_AGRICOLA","branchId":"$branch",""" +
                        """"monthlySalary":400228${salaryFrom?.let { ",\"salaryFrom\":\"$it\"" } ?: ""}""" +
                        """${if (scheme == "SALARIO_FIJO") ",\"restWeekday\":7" else ""}}""",
                    key(),
                ).andExpect(status().isCreated)
                .read("$.id")
        }

        fun version(id: String): String = hr.get("$path/$id").read<Int>("$.version").toString()

        fun assign(
            file: String,
            line: UUID,
            from: String,
        ): ResultActions =
            hr.post(
                "$path/$file/post-assignments",
                """{"contractLineId":"$line","validFrom":"$from"}""",
                mapOf(
                    "If-Match" to "\"${version(file)}\"",
                ),
            )
    }

    private fun key() = mapOf("Idempotency-Key" to UUID.randomUUID().toString())

    private fun <T> ResultActions.read(path: String): T = JsonPath.read(andReturn().response.contentAsString, path)

    private fun ResultActions.expectError(
        httpStatus: Int,
        code: String,
    ): ResultActions = andExpect(status().`is`(httpStatus)).andExpect(jsonPath("$.code").value(code))

    private fun ResultActions.errors(): Set<Pair<String, String>> {
        val body = andReturn().response.contentAsString
        return JsonPath
            .read<List<String>>(body, "$.fieldErrors[*].field")
            .zip(JsonPath.read<List<String>>(body, "$.fieldErrors[*].code"))
            .toSet()
    }

    @Test
    fun `TC-PRL-008-01 assigned, then moved`() {
        val c = Company()
        val first = c.contract("CT-1").single()
        val second = c.contract("CT-2").single()
        val file = c.file("G-1")
        c
            .assign(file, first, "2026-03-01")
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.postAssignments.length()").value(1))
            .andExpect(jsonPath("$.postAssignments[0].contractReference").value("CT-1"))
            .andExpect(jsonPath("$.postAssignments[0].lineNumber").value(1))
        val moved = c.assign(file, second, "2026-04-01").andExpect(status().isCreated)
        assertEquals(listOf("2026-04-01", "2026-03-01"), moved.read<List<String>>("$.postAssignments[*].validFrom"))
        assertEquals("2026-03-31", moved.read<String>("$.postAssignments[1].validTo"))
        assertEquals(null, moved.read<String?>("$.postAssignments[0].validTo"))
        assertEquals(2, auditEvents(c.tenant, "payroll_employee.assign_post").size)
        // The termination ends the open one on its date, and is not dated before its start.
        val bad =
            c.hr.post(
                "$path/$file/termination",
                """{"terminationDate":"2026-03-15","reason":"Renuncia"}""",
                mapOf("If-Match" to "\"${c.version(file)}\""),
            )
        assertEquals(setOf("terminationDate" to "OUT_OF_RANGE"), bad.expectError(400, "VALIDATION_FAILED").errors())
        c.hr
            .post(
                "$path/$file/termination",
                """{"terminationDate":"2026-06-30","reason":"Renuncia"}""",
                mapOf(
                    "If-Match" to "\"${c.version(file)}\"",
                ),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.postAssignments[0].validTo").value("2026-06-30"))
    }

    @Test
    fun `TC-PRL-112-14 a guard's post keeps the file`() {
        val c = Company()
        val line = c.contract("CT-1").single()
        // Paid from April, posted from March: only the post keeps the hire date from moving to mid-March.
        val file = c.file("G-1", salaryFrom = "2026-04-01")
        c.assign(file, line, "2026-03-01").andExpect(status().isCreated)

        // The request of a file change (UC-PRL-112) is refused as the retired direct change was (BR-PRL-022).
        assertEquals(
            setOf("after.hireDate" to "OUT_OF_RANGE"),
            FileChangeFixtures
                .propose(c.hr, file, "hireDate" to "\"2026-03-15\"")
                .expectError(400, "VALIDATION_FAILED")
                .errors(),
        )
        assertEquals(
            setOf("after.scheme" to "NOT_ALLOWED_VALUE"),
            FileChangeFixtures
                .propose(c.hr, file, "scheme" to "\"SALARIO_FIJO\"", "restWeekday" to "7")
                .expectError(400, "VALIDATION_FAILED")
                .errors(),
        )
        // The file's guard keeps them as well, and the assignments' guard keeps them apart.

        fun refused(sql: String) = (runCatching { c.owner(sql) }.exceptionOrNull() as SQLException?)?.sqlState
        val bump = "version = version + 1 WHERE id = '$file'"
        assertEquals("23514", refused("UPDATE payroll_employee SET hire_date = '2026-03-15', $bump"))
        assertEquals("23514", refused("UPDATE payroll_employee SET scheme = 'SALARIO_FIJO', rest_weekday = 7, $bump"))
        assertEquals(
            "23514",
            refused(
                "UPDATE payroll_employee SET status = 'BAJA', termination_date = '2026-06-30', termination_reason = 'x', $bump",
            ),
        )
        // Ended late by hand, the next one may not start inside it.
        c.owner(
            "UPDATE payroll_post_assignment SET valid_to = '2026-05-31', ended_at = now() WHERE payroll_employee_id = '$file'",
        )
        assertEquals(
            "23514",
            refused(
                "INSERT INTO payroll_post_assignment (id, tenant_id, payroll_employee_id, contract_line_id, valid_from) VALUES " +
                    "('${UUID.randomUUID()}', '${c.tenant}', '$file', '$line', '2026-04-01')",
            ),
        )
    }

    @Test
    fun `TC-PRL-008-02 a rental, an ended contract, an administrator`() {
        val c = Company()
        val (_, rent) = c.contract("CT-1", rental = true)
        val ended = c.contract("CT-OLD", to = "2026-01-31").single()
        val guard = c.file("G-1")
        c.assign(guard, rent, "2026-03-01").expectError(422, "PRL_POST_NOT_IN_FORCE")
        c.assign(guard, ended, "2026-03-01").expectError(422, "PRL_POST_NOT_IN_FORCE")
        val admin = c.file("A-1", scheme = "SALARIO_FIJO")
        assertEquals(
            setOf("contractLineId" to "NOT_ALLOWED_VALUE"),
            c.assign(admin, c.contract("CT-2").single(), "2026-03-01").expectError(400, "VALIDATION_FAILED").errors(),
        )
    }

    @Test
    fun `TC-PRL-008-03 a date before the open one, another tenant's line`() {
        val c = Company()
        val line = c.contract("CT-1").single()
        val file = c.file("G-1")
        c.assign(file, line, "2026-05-01").andExpect(status().isCreated)
        assertEquals(
            setOf("validFrom" to "OUT_OF_RANGE"),
            c.assign(file, line, "2026-04-15").expectError(400, "VALIDATION_FAILED").errors(),
        )
        val b = Company()
        assertEquals(
            setOf("contractLineId" to "REFERENCE_NOT_FOUND"),
            c.assign(file, b.contract("CT-B").single(), "2026-06-01").expectError(400, "VALIDATION_FAILED").errors(),
        )
        // The database keeps them: no delete, one open per file, no post before the hire.
        val refused = runCatching { c.owner("DELETE FROM payroll_post_assignment") }.exceptionOrNull() as SQLException?
        assertEquals("P0001", refused?.sqlState)
        val twice =
            runCatching {
                c.owner(
                    "INSERT INTO payroll_post_assignment (id, tenant_id, payroll_employee_id, contract_line_id, valid_from) VALUES " +
                        "('${UUID.randomUUID()}', '${c.tenant}', '$file', '$line', '2026-01-15')",
                )
            }.exceptionOrNull() as SQLException?
        assertEquals("23514", twice?.sqlState)
        // A line named by an assignment cannot be deleted: partners ends it instead (ContractReferences).
        val deleted = runCatching { c.owner("DELETE FROM customer_contract_line WHERE id = '$line'") }.exceptionOrNull() as SQLException?
        assertEquals("23503", deleted?.sqlState)
        assertTrue(
            c.hr
                .get("$path/$file")
                .read<List<Any>>("$.postAssignments")
                .size == 1,
        )
    }
}
