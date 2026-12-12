package com.bbacore.auth

import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.http.IfMatch
import com.bbacore.platform.api.idempotency.Created
import com.bbacore.platform.api.idempotency.Idempotency
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.headers.Header
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.util.UUID
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

/** The body of `POST /profiles`, for the OpenAPI document (UC-AUTH-016). */
internal data class ProfileCopyRequest(
    val copyOf: UUID,
    @field:Schema(description = "3 to 30 characters: A-Z, digits and `_`, starting with a letter", pattern = "^[A-Z][A-Z0-9_]{2,29}$")
    val code: String,
    @field:Schema(maxLength = 120)
    val name: String,
)

/** The body of `PUT /profiles/{id}`, for the OpenAPI document: the name and the whole set of codes (UC-AUTH-017). */
internal data class ProfileUpdateRequest(
    @field:Schema(maxLength = 120)
    val name: String,
    val permissions: List<String>,
)

/** UC-AUTH-016..019: a company's own profiles. Listing them is UC-AUTH-014, `UserController`. */
@RestController
@RequestMapping("/api/v1")
@Tag(name = "AUTH")
internal class ProfileController(
    private val profiles: ProfileService,
    private val idempotency: Idempotency,
) {
    @RequiresPermission(AuthPermissions.PROFILE_UPDATE)
    @PostMapping("/profiles")
    @Operation(
        operationId = "copyProfile",
        summary = "UC-AUTH-016: Copy a profile as one of the company's own",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The new custom profile",
                headers = [
                    Header(name = HttpHeaders.LOCATION, schema = Schema(type = "string")),
                    Header(name = HttpHeaders.ETAG, schema = Schema(type = "string")),
                ],
                content = [Content(schema = Schema(implementation = ProfileResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = ProfileCopyRequest::class))])
    fun copy(
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val fields = JsonBody.of(body, COPY_OF, CODE, NAME)
        val copyOf = fields.uuid(COPY_OF)
        val code = fields.string(CODE, required = true, maxLength = CODE_MAX, trim = true, pattern = CODE_SHAPE)
        val name = fields.string(NAME, required = true, maxLength = NAME_MAX, trim = true, singleLine = true)
        fields.validate() // E1
        return idempotency
            .run(key, "POST", "/api/v1/profiles", body, session.userId) {
                val created = profiles.copy(checkNotNull(copyOf), checkNotNull(code), checkNotNull(name), session)
                Created(
                    201,
                    mapOf(HttpHeaders.LOCATION to "/api/v1/profiles/${created.id}", HttpHeaders.ETAG to IfMatch.etag(created.version)),
                    created,
                )
            }.toResponseEntity()
    }

    @RequiresPermission(AuthPermissions.PROFILE_UPDATE)
    @PutMapping("/profiles/{id}")
    @Operation(operationId = "updateProfile", summary = "UC-AUTH-017: Change a custom profile's name and codes")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = ProfileUpdateRequest::class))])
    fun update(
        @PathVariable id: UUID,
        @Parameter(description = "The version the client read, quoted: `\"3\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<ProfileResponse> {
        val expectedVersion = IfMatch.parse(ifMatch) // E1
        val fields = JsonBody.of(body, NAME, PERMISSIONS)
        val name = fields.string(NAME, required = true, maxLength = NAME_MAX, trim = true, singleLine = true)
        fields.validate()
        val codes = permissionsOf(body, fields)
        return withEtag(profiles.update(id, expectedVersion, checkNotNull(name), codes, session))
    }

    @RequiresPermission(AuthPermissions.PROFILE_UPDATE)
    @PostMapping("/profiles/{id}/deactivate")
    @Operation(operationId = "deactivateProfile", summary = "UC-AUTH-018: Deactivate a custom profile no active user holds")
    fun deactivate(
        @PathVariable id: UUID,
        @Parameter(description = "The version the client read, quoted: `\"3\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<ProfileResponse> = withEtag(profiles.setActive(id, IfMatch.parse(ifMatch), false, session))

    @RequiresPermission(AuthPermissions.PROFILE_UPDATE)
    @PostMapping("/profiles/{id}/reactivate")
    @Operation(operationId = "reactivateProfile", summary = "UC-AUTH-019: Reactivate a custom profile")
    fun reactivate(
        @PathVariable id: UUID,
        @Parameter(description = "The version the client read, quoted: `\"3\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<ProfileResponse> = withEtag(profiles.setActive(id, IfMatch.parse(ifMatch), true, session))

    /**
     * `permissions`: an array of codes of the `module.action` shape, at most [PERMISSIONS_MAX]; an empty array is a profile that
     * grants nothing (BR-APR-006). Absent, not an array, a non-text item or a malformed code is a field error.
     */
    private fun permissionsOf(
        body: JsonNode?,
        fields: JsonBody,
    ): Set<String> {
        val array = body?.get(PERMISSIONS)
        if (array == null || array.isNull) fieldError(PERMISSIONS, FieldErrorCode.REQUIRED)
        if (!array.isArray) fieldError(PERMISSIONS, FieldErrorCode.INVALID_FORMAT)
        if (array.size() > PERMISSIONS_MAX) fieldError(PERMISSIONS, FieldErrorCode.TOO_LONG)
        val bad = array.withIndex().firstOrNull { (_, item) -> !item.isString || !PERMISSION_SHAPE.matches(item.stringValue()) }
        if (bad != null) fieldError("$PERMISSIONS[${bad.index}]", FieldErrorCode.INVALID_FORMAT)
        return array.map { it.stringValue() }.toSet()
    }

    private fun fieldError(
        field: String,
        code: FieldErrorCode,
    ): Nothing = throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = listOf(FieldError(field, code.name)))

    private fun withEtag(profile: ProfileResponse): ResponseEntity<ProfileResponse> =
        ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(profile.version)).body(profile)

    private companion object {
        const val COPY_OF = "copyOf"
        const val CODE = "code"
        const val NAME = "name"
        const val PERMISSIONS = "permissions"
        const val CODE_MAX = 30
        const val NAME_MAX = 120
        const val PERMISSIONS_MAX = 500

        /** BR-AUTH-012: 3 to 30 characters, starting with a letter. */
        val CODE_SHAPE = Regex("[A-Z][A-Z0-9_]{2,29}")

        /** The shape of every permission code (`profile_permission_permission_check`). */
        val PERMISSION_SHAPE = Regex("[a-z_]+\\.[a-z_]+")
    }
}
