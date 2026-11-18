package com.bbacore.ledger

import com.bbacore.testsupport.AbstractApiTest
import com.jayway.jsonpath.JsonPath
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/** What the UC-PER and UC-JRN tests share. */
abstract class LedgerApiTest : AbstractApiTest() {
    protected fun ResultActions.expectError(
        httpStatus: Int,
        code: String,
    ): ResultActions = andExpect(status().`is`(httpStatus)).andExpect(jsonPath("$.code").value(code))

    protected fun ResultActions.body(): String = andReturn().response.contentAsString

    protected fun <T> ResultActions.read(path: String): T = JsonPath.read(body(), path)

    protected fun key(): Map<String, String> = mapOf("Idempotency-Key" to UUID.randomUUID().toString())
}
