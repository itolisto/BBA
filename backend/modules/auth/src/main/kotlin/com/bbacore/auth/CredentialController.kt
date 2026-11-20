package com.bbacore.auth

import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.AuthenticatedOnly
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.PublicEndpoint
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

/** The body of `POST /auth/invitations/accept`, for the OpenAPI document (UC-AUTH-010). At most one of the two passwords. */
internal data class InvitationAcceptRequest(
    @field:Schema(maxLength = 64)
    val token: String,
    @field:Schema(description = "A first password, for a person who has none (`NEW_PASSWORD_REQUIRED`)", minLength = 10, maxLength = 128)
    val newPassword: String?,
    @field:Schema(description = "The person's password, for one who has it (`CURRENT_PASSWORD_REQUIRED`)", maxLength = 128)
    val currentPassword: String?,
)

/** The body of `POST /auth/password-reset`, for the OpenAPI document (UC-AUTH-011). */
internal data class PasswordResetRequest(
    @field:Schema(maxLength = 254)
    val email: String,
)

/** The body of `POST /auth/password-reset/confirm`, for the OpenAPI document (UC-AUTH-012). */
internal data class PasswordResetConfirmRequest(
    @field:Schema(maxLength = 64)
    val token: String,
    @field:Schema(minLength = 10, maxLength = 128)
    val newPassword: String,
)

/** The body of `POST /me/password`, for the OpenAPI document (UC-AUTH-013). */
internal data class PasswordChangeRequest(
    @field:Schema(maxLength = 128)
    val currentPassword: String,
    @field:Schema(minLength = 10, maxLength = 128)
    val newPassword: String,
)

/**
 * UC-AUTH-010..013: the person's password. The three link flows are public: a link is how a person without a session proves
 * who they are. All four are non-GET, so the CSRF check applies to them.
 */
@RestController
@RequestMapping("/api/v1")
@Tag(name = "AUTH")
internal class CredentialController(
    private val credentials: CredentialService,
) {
    @PublicEndpoint
    @PostMapping("/auth/invitations/accept")
    @Operation(operationId = "acceptInvitation", summary = "UC-AUTH-010: Accept an invitation")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = InvitationAcceptRequest::class))])
    fun accept(
        @RequestBody(required = false) body: JsonNode?,
    ): InvitationResponse {
        val fields = JsonBody.of(body, TOKEN, NEW_PASSWORD, CURRENT_PASSWORD)
        val token = fields.string(TOKEN, required = true, maxLength = AuthPolicy.TOKEN_MAX_LENGTH)
        val newPassword = newPassword(fields, required = false)
        val currentPassword = fields.string(CURRENT_PASSWORD, required = false, maxLength = AuthPolicy.PASSWORD_MAX_LENGTH)
        val both = fields.has(NEW_PASSWORD) && fields.has(CURRENT_PASSWORD)
        if (both) {
            fields.validate()
            // E5: one step at a time; the second password is the one refused.
            throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors = listOf(FieldError(CURRENT_PASSWORD, FieldErrorCode.UNKNOWN_FIELD.name)),
            )
        }
        fields.validate()
        return credentials.acceptInvitation(checkNotNull(token), newPassword, currentPassword)
    }

    @PublicEndpoint
    @PostMapping("/auth/password-reset")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Operation(operationId = "requestPasswordReset", summary = "UC-AUTH-011: Ask for a reset link")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = PasswordResetRequest::class))])
    fun requestReset(
        @RequestBody(required = false) body: JsonNode?,
    ) {
        val fields = JsonBody.of(body, EMAIL)
        val email = fields.string(EMAIL, required = true, maxLength = AuthPolicy.EMAIL_MAX_LENGTH, trim = true)
        fields.validate() // E2
        credentials.requestReset(checkNotNull(email))
    }

    @PublicEndpoint
    @PostMapping("/auth/password-reset/confirm")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(operationId = "confirmPasswordReset", summary = "UC-AUTH-012: Set a new password with the link")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = PasswordResetConfirmRequest::class))])
    fun confirmReset(
        @RequestBody(required = false) body: JsonNode?,
    ) {
        val fields = JsonBody.of(body, TOKEN, NEW_PASSWORD)
        val token = fields.string(TOKEN, required = true, maxLength = AuthPolicy.TOKEN_MAX_LENGTH)
        val newPassword = newPassword(fields, required = true)
        fields.validate() // E2, E3
        credentials.confirmReset(checkNotNull(token), checkNotNull(newPassword))
    }

    @AuthenticatedOnly
    @PostMapping("/me/password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(operationId = "changeMyPassword", summary = "UC-AUTH-013: Change my password")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = PasswordChangeRequest::class))])
    fun change(
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ) {
        val fields = JsonBody.of(body, CURRENT_PASSWORD, NEW_PASSWORD)
        val currentPassword = fields.string(CURRENT_PASSWORD, required = true, maxLength = AuthPolicy.PASSWORD_MAX_LENGTH)
        val newPassword = newPassword(fields, required = true)
        fields.validate()
        credentials.changePassword(session, checkNotNull(currentPassword), checkNotNull(newPassword))
    }

    /** BR-AUTH-002: 10 to 128 characters; never trimmed, a space is part of a password. */
    private fun newPassword(
        fields: JsonBody,
        required: Boolean,
    ): String? =
        fields.string(
            NEW_PASSWORD,
            required = required,
            maxLength = AuthPolicy.PASSWORD_MAX_LENGTH,
            minLength = AuthPolicy.PASSWORD_MIN_LENGTH,
        )

    private companion object {
        const val TOKEN = "token"
        const val EMAIL = "email"
        const val NEW_PASSWORD = "newPassword"
        const val CURRENT_PASSWORD = "currentPassword"
    }
}
