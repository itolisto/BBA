package com.bbacore.org.dim

import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestDimensions
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/** UC-DIM-001..003 as revised by slice 23a: a branch's FEL establishment (BR-ORG-003). */
class BranchEstablishmentApiTest : AbstractApiTest() {
    private val all = arrayOf("dimension.read", "dimension.create", "dimension.update")

    private fun ResultActions.expectError(
        httpStatus: Int,
        code: String,
    ): ResultActions = andExpect(status().`is`(httpStatus)).andExpect(jsonPath("$.code").value(code))

    private fun key() = mapOf("Idempotency-Key" to UUID.randomUUID().toString())

    private fun establishment(
        tenant: UUID,
        code: Int,
        active: Boolean = true,
    ): UUID {
        val id = UUID.randomUUID()
        TestTenants.asOwner(tenant) {
            it.createStatement().executeUpdate(
                "INSERT INTO fel_establishment (id, tenant_id, code, name, address, active) " +
                    "VALUES ('$id', '$tenant', $code, 'Establecimiento $code', 'Dirección $code', $active)",
            )
        }
        return id
    }

    @Test
    fun `TC-DIM-001-13 a branch's establishment`() {
        val tenant = TestTenants.create()
        val one = establishment(tenant, 1)
        val region = TestDimensions.region(tenant, "01")
        val on = TestDimensions.branch(tenant, region, "0101")
        TestDimensions.branch(tenant, region, "0102")
        TestTenants.asOwner(tenant) {
            it.createStatement().executeUpdate("UPDATE branch SET establishment_id = '$one', version = version + 1 WHERE id = '$on'")
        }
        TestDimensions.costCenter(tenant, "01")
        val client = signedIn(tenant, "dimension.read")
        client
            .get("/api/v1/dimensions/branches")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.items[0].establishmentId").value(one.toString()))
            .andExpect(jsonPath("$.items[0].establishmentCode").value(1))
            .andExpect(jsonPath("$.items[1].establishmentId").value(null as Any?))
            .andExpect(jsonPath("$.items[1].establishmentCode").value(null as Any?))
        client
            .get("/api/v1/dimensions/cost-centers")
            .andExpect(jsonPath("$.items[0].establishmentId").value(null as Any?))
            .andExpect(jsonPath("$.items[0].establishmentCode").value(null as Any?))
    }

    @Test
    fun `TC-DIM-002-13 a branch on an establishment`() {
        val tenant = TestTenants.create()
        val one = establishment(tenant, 1)
        val two = establishment(tenant, 2, active = false)
        val foreign = establishment(TestTenants.create(), 1)
        val region = TestDimensions.region(tenant, "01")
        val client = signedIn(tenant, *all)

        client
            .post(
                "/api/v1/dimensions/branches",
                """{"code":"0101","name":"Zona 12","regionId":"$region","establishmentId":"$one"}""",
                key(),
            ).andExpect(status().isCreated)
            .andExpect(jsonPath("$.establishmentId").value(one.toString()))
            .andExpect(jsonPath("$.establishmentCode").value(1))
        assertTrue(auditEvents(tenant, "dimension.create").single().after!!.contains(one.toString()))
        client
            .post("/api/v1/dimensions/branches", """{"code":"0102","name":"Dos","regionId":"$region","establishmentId":"$two"}""", key())
            .expectError(422, "DIM_BRANCH_ESTABLISHMENT_INACTIVE")
            .andExpect(jsonPath("$.params.establishment").value(2))
        client
            .post(
                "/api/v1/dimensions/branches",
                """{"code":"0103","name":"Tres","regionId":"$region","establishmentId":"$foreign"}""",
                key(),
            ).expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("establishmentId"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("REFERENCE_NOT_FOUND"))
        client
            .post("/api/v1/dimensions/cost-centers", """{"code":"01","name":"Ventas","establishmentId":"$one"}""", key())
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].code").value("UNKNOWN_FIELD"))
        assertEquals(1, TestTenants.query(tenant, "SELECT id FROM branch").size)
    }

    @Test
    fun `TC-DIM-003-14 a branch's establishment set, cleared and refused`() {
        val tenant = TestTenants.create()
        val one = establishment(tenant, 1)
        val two = establishment(tenant, 2, active = false)
        val region = TestDimensions.region(tenant, "01")
        val branch = TestDimensions.branch(tenant, region, "0101")
        val client = signedIn(tenant, *all)
        val path = "/api/v1/dimensions/branches/$branch"

        client
            .patch(path, """{"establishmentId":"$one"}""", "\"1\"")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.establishmentCode").value(1))
        client
            .patch(path, """{"establishmentId":null}""", "\"2\"")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.establishmentId").value(null as Any?))
        client
            .patch(path, """{"establishmentId":"$two"}""", "\"3\"")
            .expectError(422, "DIM_BRANCH_ESTABLISHMENT_INACTIVE")
            .andExpect(jsonPath("$.params.establishment").value(2))
        val events = auditEvents(tenant, "dimension.update")
        assertEquals(2, events.size)
        assertTrue(events[0].after!!.contains(one.toString()) && events[0].before!!.contains("\"establishmentId\": null"))
        assertTrue(events[1].before!!.contains(one.toString()) && events[1].after!!.contains("\"establishmentId\": null"))

        // An unknown establishment is refused even where the branch ends inactive.
        for (body in listOf(
            """{"establishmentId":"${UUID.randomUUID()}"}""",
            """{"establishmentId":"${UUID.randomUUID()}","active":false}""",
        )) {
            client
                .patch(path, body, "\"3\"")
                .expectError(400, "VALIDATION_FAILED")
                .andExpect(jsonPath("$.fieldErrors[0].field").value("establishmentId"))
                .andExpect(jsonPath("$.fieldErrors[0].code").value("REFERENCE_NOT_FOUND"))
        }

        // A reactivation keeps the branch's establishment, which must then be active.
        client.patch(path, """{"establishmentId":"$one","active":false}""", "\"3\"").andExpect(status().isOk)
        TestTenants.asOwner(tenant) {
            it.createStatement().executeUpdate("UPDATE fel_establishment SET active = false, version = version + 1 WHERE id = '$one'")
        }
        client
            .patch(path, """{"active":true}""", "\"4\"")
            .expectError(422, "DIM_BRANCH_ESTABLISHMENT_INACTIVE")
            .andExpect(jsonPath("$.params.establishment").value(1))
        assertEquals(false, TestTenants.query(tenant, "SELECT active FROM branch").single()["active"])

        // An inactive branch may name an inactive establishment: BR-ORG-003 binds only an active branch.
        client
            .patch(path, """{"establishmentId":"$two"}""", "\"4\"")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.establishmentCode").value(2))
    }
}
