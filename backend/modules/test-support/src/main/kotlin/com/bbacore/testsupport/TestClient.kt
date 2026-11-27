package com.bbacore.testsupport

import jakarta.servlet.http.Cookie
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.MvcResult
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/**
 * One browser talking to the API in a test: it keeps the cookies the API sets (with their paths, so the
 * refresh cookie really goes only to the renewal endpoint), and on a non-GET it sends the `Origin` and the
 * `X-XSRF-TOKEN` header the way the web application does (ADR-0006).
 *
 * Each client has its own network [address], never used by another client of the same run: the sign-in lock counts
 * per address (BR-AUTH-003), and the database is shared by every test, so a repeated address would carry one test's
 * failures into another.
 */
class TestClient(
    private val mockMvc: MockMvc,
    var address: String = nextAddress(),
) {
    private data class StoredCookie(
        val value: String,
        val path: String,
    )

    private val jar = mutableMapOf<String, StoredCookie>()

    /** Set to false to send a non-GET without the XSRF header, as another site would. */
    var sendXsrfHeader: Boolean = true

    /** Extra request headers for every call, for example a forged `X-Forwarded-For`. */
    val extraHeaders = mutableMapOf<String, String>()

    fun cookie(name: String): String? = jar[name]?.value

    fun setCookie(
        name: String,
        value: String,
        path: String = "/",
    ) {
        jar[name] = StoredCookie(value, path)
    }

    fun dropCookie(name: String) {
        jar.remove(name)
    }

    fun get(
        path: String,
        vararg query: Pair<String, String>,
    ): ResultActions = send(HttpMethod.GET, path, null, emptyMap(), query.toList())

    /** A GET with request headers, for example `Accept: text/csv`. */
    fun getWith(
        path: String,
        headers: Map<String, String>,
        vararg query: Pair<String, String>,
    ): ResultActions = send(HttpMethod.GET, path, null, headers, query.toList())

    fun post(
        path: String,
        body: String? = null,
        headers: Map<String, String> = emptyMap(),
    ): ResultActions = send(HttpMethod.POST, path, body, headers, emptyList())

    fun patch(
        path: String,
        body: String,
        ifMatch: String? = null,
    ): ResultActions = send(HttpMethod.PATCH, path, body, ifMatch?.let { mapOf(HttpHeaders.IF_MATCH to it) } ?: emptyMap(), emptyList())

    fun put(
        path: String,
        body: String,
        ifMatch: String? = null,
    ): ResultActions = send(HttpMethod.PUT, path, body, ifMatch?.let { mapOf(HttpHeaders.IF_MATCH to it) } ?: emptyMap(), emptyList())

    fun delete(
        path: String,
        ifMatch: String? = null,
    ): ResultActions = send(HttpMethod.DELETE, path, null, ifMatch?.let { mapOf(HttpHeaders.IF_MATCH to it) } ?: emptyMap(), emptyList())

    /** A DELETE with a body and headers (UC-TRE-023: a match removed with its reason, `If-Match`). */
    fun deleteWith(
        path: String,
        body: String?,
        headers: Map<String, String> = emptyMap(),
    ): ResultActions = send(HttpMethod.DELETE, path, body, headers, emptyList())

    /** `POST /api/v1/auth/sign-in` (UC-AUTH-001). */
    fun signIn(
        email: String,
        password: String = TestUsers.PASSWORD,
        tenantId: UUID? = null,
    ): ResultActions {
        val tenant = tenantId?.let { "\"$it\"" } ?: "null"
        return post("/api/v1/auth/sign-in", """{"email":"$email","password":"$password","tenantId":$tenant}""")
    }

    private fun send(
        method: HttpMethod,
        path: String,
        body: String?,
        headers: Map<String, String>,
        query: List<Pair<String, String>>,
    ): ResultActions {
        if (method != HttpMethod.GET && XSRF_COOKIE !in jar) {
            // What the web's first call does: any response hands out the XSRF cookie.
            send(HttpMethod.GET, "/api/v1/me", null, emptyMap(), emptyList())
        }
        val request = MockMvcRequestBuilders.request(method, path)
        query.forEach { (name, value) -> request.queryParam(name, value) }
        val cookies = jar.filterValues { path.startsWith(it.path) }.map { (name, stored) -> Cookie(name, stored.value) }
        if (cookies.isNotEmpty()) request.cookie(*cookies.toTypedArray())
        if (method != HttpMethod.GET) {
            request.header(HttpHeaders.ORIGIN, ORIGIN)
            if (sendXsrfHeader) jar[XSRF_COOKIE]?.let { request.header("X-XSRF-TOKEN", it.value) }
        }
        if (body != null) request.contentType(MediaType.APPLICATION_JSON).content(body)
        (extraHeaders + headers).forEach { (name, value) -> request.header(name, value) }
        request.with {
            it.remoteAddr = address
            it
        }
        val result = mockMvc.perform(request)
        keepCookies(result.andReturn())
        return result
    }

    private fun keepCookies(result: MvcResult) {
        result.response.cookies.forEach { cookie ->
            if (cookie.maxAge == 0) jar.remove(cookie.name) else jar[cookie.name] = StoredCookie(cookie.value, cookie.path ?: "/")
        }
    }

    companion object {
        /** The origin the `test` profile allows (`bba.http.allowed-origins`). */
        const val ORIGIN = "http://app.test"
        private const val XSRF_COOKIE = "XSRF-TOKEN"

        private val addresses = AtomicInteger(1)

        /** 198.18.0.0/15 is reserved for benchmarking, so no real address collides; 130,000 clients fit in a run. */
        private fun nextAddress(): String {
            val n = addresses.getAndIncrement()
            return "198.${18 + (n shr 16)}.${(n shr 8) and 0xFF}.${n and 0xFF}"
        }
    }
}
