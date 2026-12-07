package com.bbacore.ledger.coa

import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestTenants
import com.jayway.jsonpath.JsonPath
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/** What the UC-COA tests share. */
abstract class CoaApiTest : AbstractApiTest() {
    protected val read = "account.read"
    protected val update = "account.update"

    protected fun ResultActions.expectError(
        httpStatus: Int,
        code: String,
    ): ResultActions = andExpect(status().`is`(httpStatus)).andExpect(jsonPath("$.code").value(code))

    protected fun ResultActions.body(): String = andReturn().response.contentAsString

    protected fun <T> ResultActions.read(path: String): T = JsonPath.read(body(), path)

    /** The stored row of an account, read with its tenant bound. */
    protected fun accountRow(
        tenantId: UUID,
        id: UUID,
    ): Map<String, Any?> =
        TestTenants
            .query(
                tenantId,
                "SELECT name, budgetable, require_cost_center, require_business_line, require_project, partner_kind, version, updated_by " +
                    "FROM account WHERE id = ?",
                id,
            ).single()
}
