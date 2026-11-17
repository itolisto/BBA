package com.bbacore.auth

import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestTenants
import com.jayway.jsonpath.JsonPath
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/** What the UC-AUTH tests share. */
abstract class AuthApiTest : AbstractApiTest() {
    protected val wrongPassword = "no-es-la-clave"

    protected fun ResultActions.expectError(
        httpStatus: Int,
        code: String,
    ): ResultActions = andExpect(status().`is`(httpStatus)).andExpect(jsonPath("$.code").value(code))

    protected fun ResultActions.body(): String = andReturn().response.contentAsString

    protected fun <T> ResultActions.read(path: String): T = JsonPath.read(body(), path)

    protected fun ResultActions.setCookies(): List<String> = andReturn().response.getHeaders("Set-Cookie")

    protected fun TestClient.failSignIn(
        email: String,
        times: Int,
    ) = repeat(times) { signIn(email, wrongPassword).expectError(401, "AUTH_INVALID_CREDENTIALS") }

    protected fun sessions(tenantId: UUID): List<Map<String, Any?>> =
        TestTenants.query(tenantId, "SELECT id, user_id, revoked_reason FROM auth_session ORDER BY signed_in_at, id")
}
