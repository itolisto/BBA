package com.bbacore.auth

import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.http.CookiePolicy
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.AuthenticatedOnly
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.PublicEndpoint
import com.bbacore.platform.api.security.SessionCookies
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.CookieValue
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

/**
 * UC-AUTH-001..004. The session lives in two httpOnly cookies set here (ADR-0006); no token is ever in a
 * response body. The three `/auth` endpoints are public because they are how a session starts, is renewed
 * and ends; all three are non-GET, so the CSRF check applies to them.
 */
@RestController
@RequestMapping("/api/v1")
@Tag(name = "AUTH")
internal class AuthController(
    private val signIn: SignInService,
    private val switch: SwitchService,
    private val sessions: SessionService,
    private val cookies: CookiePolicy,
) {
    @PublicEndpoint
    @PostMapping("/auth/sign-in")
    @Operation(operationId = "signIn", summary = "UC-AUTH-001: Sign in")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = SignInRequest::class))])
    fun signIn(
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) @CookieValue(name = SessionCookies.ACCESS, required = false) previousAccessToken: String?,
        response: HttpServletResponse,
    ): SignInResponse {
        val fields = JsonBody.of(body, "email", "password", "tenantId")
        val email = fields.string("email", required = true, maxLength = AuthPolicy.EMAIL_MAX_LENGTH)
        val password = fields.string("password", required = true, maxLength = AuthPolicy.PASSWORD_MAX_LENGTH)
        val tenantId = fields.optionalUuid("tenantId")
        fields.validate()

        return when (val result = signIn.signIn(email!!, password!!, tenantId, previousAccessToken)) {
            is SignInResult.SignedIn -> {
                setSessionCookies(response, result.tokens)
                SignInResponse(SignInStatus.SIGNED_IN, result.me, null)
            }
            is SignInResult.TenantSelectionRequired -> SignInResponse(SignInStatus.TENANT_SELECTION_REQUIRED, null, result.tenants)
        }
    }

    @AuthenticatedOnly
    @PostMapping("/auth/switch")
    @Operation(operationId = "switchCompany", summary = "UC-AUTH-020: Switch to another company of mine")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = SwitchRequest::class))])
    fun switchCompany(
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
        response: HttpServletResponse,
    ): SignInResponse {
        val fields = JsonBody.of(body, "tenantId", "password")
        val tenantId = fields.uuid("tenantId")
        val password = fields.string("password", required = true, maxLength = AuthPolicy.PASSWORD_MAX_LENGTH)
        fields.validate()

        val result = switch.switchCompany(session, tenantId!!, password!!)
        setSessionCookies(response, result.tokens)
        return SignInResponse(SignInStatus.SIGNED_IN, result.me, null)
    }

    @PublicEndpoint
    @PostMapping("/auth/refresh")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(operationId = "refreshSession", summary = "UC-AUTH-002: Renew the session")
    fun refresh(
        @Parameter(hidden = true) @CookieValue(name = SessionCookies.REFRESH, required = false) refreshToken: String?,
        response: HttpServletResponse,
    ) {
        val tokens =
            try {
                sessions.renew(refreshToken)
            } catch (refusal: ApiException) {
                // Every refusal of a renewal also clears the cookies (UC-AUTH-002, "Error Flows"). A CSRF
                // refusal does not reach this method, so it keeps them (E6).
                clearSessionCookies(response)
                throw refusal
            }
        setSessionCookies(response, tokens)
    }

    @PublicEndpoint
    @PostMapping("/auth/sign-out")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(operationId = "signOut", summary = "UC-AUTH-003: Sign out")
    fun signOut(
        @Parameter(hidden = true) @CookieValue(name = SessionCookies.ACCESS, required = false) accessToken: String?,
        response: HttpServletResponse,
    ) {
        sessions.signOut(accessToken)
        clearSessionCookies(response)
    }

    @AuthenticatedOnly
    @GetMapping("/me")
    @Operation(operationId = "getMe", summary = "UC-AUTH-004: Get the current user and permissions")
    fun me(
        @Parameter(hidden = true) session: CurrentSession,
    ): MeResponse = sessions.me(session)

    private fun setSessionCookies(
        response: HttpServletResponse,
        tokens: IssuedTokens,
    ) {
        val access = cookies.cookie(SessionCookies.ACCESS, tokens.accessToken, ACCESS_PATH, AuthPolicy.ACCESS_TOKEN_TTL, httpOnly = true)
        val refresh = cookies.cookie(SessionCookies.REFRESH, tokens.refreshToken, REFRESH_PATH, tokens.refreshTtl, httpOnly = true)
        response.addHeader(HttpHeaders.SET_COOKIE, access.toString())
        response.addHeader(HttpHeaders.SET_COOKIE, refresh.toString())
    }

    private fun clearSessionCookies(response: HttpServletResponse) {
        response.addHeader(HttpHeaders.SET_COOKIE, cookies.expired(SessionCookies.ACCESS, ACCESS_PATH, httpOnly = true).toString())
        response.addHeader(HttpHeaders.SET_COOKIE, cookies.expired(SessionCookies.REFRESH, REFRESH_PATH, httpOnly = true).toString())
    }

    private companion object {
        /** The access cookie goes to the whole API; the refresh cookie only to the renewal endpoint (ADR-0006). */
        const val ACCESS_PATH = "/api/v1"
        const val REFRESH_PATH = "/api/v1/auth/refresh"
    }
}
