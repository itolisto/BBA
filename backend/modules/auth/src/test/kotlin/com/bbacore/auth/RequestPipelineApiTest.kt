package com.bbacore.auth

import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

/**
 * "Every authenticated request" (UseCase-AUTH.md) and the error envelope (API_CONVENTIONS.md, sections 11
 * and 12), seen through a permission-checked endpoint.
 */
class RequestPipelineApiTest : AuthApiTest() {
    @Test
    fun `the checks run in order - session, then CSRF, then permission`() {
        val tenant = TestTenants.create()
        val anonymous = client().apply { sendXsrfHeader = false }
        val reader = signedIn(tenant, "probe.read")

        // No session: 401, even though the XSRF header is missing too.
        anonymous.post("/api/v1/probe").expectError(401, "AUTH_UNAUTHENTICATED")
        // A session without the XSRF header: 403 CSRF, even though the permission is missing too.
        reader.sendXsrfHeader = false
        reader.post("/api/v1/probe").expectError(403, "CSRF_TOKEN_INVALID")
        // A session with the header but without the permission.
        reader.sendXsrfHeader = true
        reader
            .post("/api/v1/probe")
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("probe.write"))
        reader.get("/api/v1/probe").andExpect(status().isOk)
    }

    @Test
    fun `a non-GET from another origin is refused`() {
        val tenant = TestTenants.create()
        val writer = signedIn(tenant, "probe.write")
        val cookies = listOf("bba_access", "XSRF-TOKEN").map { jakarta.servlet.http.Cookie(it, writer.cookie(it)) }.toTypedArray()

        fun postFrom(origin: String?) =
            mockMvc.perform(
                MockMvcRequestBuilders
                    .post("/api/v1/probe")
                    .cookie(*cookies)
                    .header("X-XSRF-TOKEN", writer.cookie("XSRF-TOKEN")!!)
                    .apply { origin?.let { header("Origin", it) } },
            )

        postFrom("https://evil.example").expectError(403, "CSRF_TOKEN_INVALID")
        postFrom(null).expectError(403, "CSRF_TOKEN_INVALID")
        postFrom(TestClient.ORIGIN).andExpect(status().isOk)
    }

    @Test
    fun `an error is the envelope with the trace id of the response header`() {
        val response =
            client()
                .get("/api/v1/me")
                .expectError(401, "AUTH_UNAUTHENTICATED")
                .andExpect(jsonPath("$.params").isMap)
                .andExpect(jsonPath("$.fieldErrors").isArray)
                .andExpect(jsonPath("$.message").doesNotExist())
                .andReturn()
                .response

        val traceId = response.getHeader("X-Trace-Id")!!
        assertTrue(Regex("^[0-9a-f]{32}$").matches(traceId), traceId)
        assertEquals(
            traceId,
            com.jayway.jsonpath.JsonPath
                .read<String>(response.contentAsString, "$.traceId"),
        )
    }

    @Test
    fun `a traceparent header gives the trace id`() {
        client()
            .apply { extraHeaders["traceparent"] = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01" }
            .get("/api/v1/me")
            .andExpect(header().string("X-Trace-Id", "4bf92f3577b34da6a3ce929d0e0e4736"))
            .andExpect(jsonPath("$.traceId").value("4bf92f3577b34da6a3ce929d0e0e4736"))
    }

    @Test
    fun `framework failures are codes, never text`() {
        val client = client()

        client.get("/api/v1/no-such-thing").expectError(404, "RESOURCE_NOT_FOUND")
        client.get("/api/v1/auth/sign-in").expectError(405, "METHOD_NOT_ALLOWED").andExpect(jsonPath("$.params.allowed[0]").value("POST"))
        client.post("/api/v1/auth/sign-in", "{not json").expectError(400, "MALFORMED_REQUEST")
        client.post("/api/v1/auth/sign-in", "[1, 2]").expectError(400, "MALFORMED_REQUEST")
        client.post("/api/v1/auth/sign-in").expectError(400, "MALFORMED_REQUEST")
        mockMvc
            .perform(
                MockMvcRequestBuilders
                    .post("/api/v1/auth/sign-in")
                    .cookie(jakarta.servlet.http.Cookie("XSRF-TOKEN", "t"))
                    .header("X-XSRF-TOKEN", "t")
                    .header("Origin", TestClient.ORIGIN)
                    .contentType(MediaType.TEXT_PLAIN)
                    .content("email=a"),
            ).expectError(415, "UNSUPPORTED_MEDIA_TYPE")
    }

    @Test
    fun `responses are not cached`() {
        client().get("/api/v1/me").andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")))
    }
}
