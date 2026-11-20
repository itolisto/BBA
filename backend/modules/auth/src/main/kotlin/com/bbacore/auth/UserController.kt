package com.bbacore.auth

import com.bbacore.kernel.SortKey
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.http.IfMatch
import com.bbacore.platform.api.idempotency.Created
import com.bbacore.platform.api.idempotency.Idempotency
import com.bbacore.platform.api.list.ListResponse
import com.bbacore.platform.api.list.ListSpec
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.enums.ParameterIn
import io.swagger.v3.oas.annotations.headers.Header
import io.swagger.v3.oas.annotations.media.ArraySchema
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.util.Locale
import java.util.UUID
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

/** The body of `POST /users`, for the OpenAPI document (UC-AUTH-007). */
internal data class UserInviteRequest(
    @field:Schema(maxLength = 200)
    val name: String,
    @field:Schema(maxLength = 254)
    val email: String,
    val profileId: UUID,
)

/** The body of `PATCH /users/{id}`, for the OpenAPI document: a merge patch, send only what changes (UC-AUTH-008). */
internal data class UserPatchRequest(
    @field:Schema(maxLength = 200)
    val name: String?,
    val profileId: UUID?,
    val active: Boolean?,
)

/** UC-AUTH-005..009 and UC-AUTH-014: the company's users and profiles. */
@RestController
@RequestMapping("/api/v1")
@Tag(name = "AUTH")
internal class UserController(
    private val users: UserService,
    private val idempotency: Idempotency,
) {
    // UC-AUTH-005: offset paging, sortable by name (default), email and createdAt.
    private val usersSpec =
        ListSpec(
            sortable = setOf("name", "email", "createdAt"),
            defaultSort = listOf(SortKey("name")),
            filters = setOf(STATUS, PROFILE_ID, QUERY),
        )

    // UC-AUTH-014: a fixed order and no parameter at all.
    private val profilesSpec = ListSpec(sortable = setOf("name"), defaultSort = listOf(SortKey("name")), paged = false)

    @RequiresPermission(AuthPermissions.USER_READ)
    @GetMapping("/users")
    @Operation(operationId = "listUsers", summary = "UC-AUTH-005: List the company's users")
    @Parameter(
        name = STATUS,
        `in` = ParameterIn.QUERY,
        description = "Repeatable.",
        array = ArraySchema(schema = Schema(implementation = UserStatus::class)),
    )
    @Parameter(name = PROFILE_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(
        name = QUERY,
        `in` = ParameterIn.QUERY,
        description = "In the name or the email",
        schema = Schema(type = "string", maxLength = 100),
    )
    @Parameter(name = "page", `in` = ParameterIn.QUERY, schema = Schema(type = "integer", minimum = "1", defaultValue = "1"))
    @Parameter(
        name = "size",
        `in` = ParameterIn.QUERY,
        schema = Schema(type = "integer", minimum = "1", maximum = "200", defaultValue = "50"),
    )
    @Parameter(
        name = "sort",
        `in` = ParameterIn.QUERY,
        description = "`name`, `email` or `createdAt`, `-` for descending; default `name`",
        schema = Schema(type = "string"),
    )
    fun list(request: HttpServletRequest): ListResponse<UserResponse> {
        val list = usersSpec.parse(request.parameterMap)
        val statuses =
            list.filter(STATUS).map { value -> UserStatus.entries.firstOrNull { it.name == value } ?: throw invalidParam(STATUS) }.toSet()
        val profileId = list.filter(PROFILE_ID).singleOrNull()?.let { JsonBody.parseUuid(it) ?: throw invalidParam(PROFILE_ID) }
        if (list.filter(PROFILE_ID).size > 1) throw invalidParam(PROFILE_ID)
        val query =
            list.filter(QUERY).let { values ->
                if (values.size > 1) throw invalidParam(QUERY)
                values.singleOrNull()?.trim()?.takeIf { it.isNotEmpty() }?.also {
                    if (it.length > QUERY_MAX_LENGTH || JsonBody.hasControlCharacter(it)) throw invalidParam(QUERY)
                }
            }
        return users.list(list, UserFilter(statuses, profileId, query?.lowercase(Locale.ROOT)))
    }

    @RequiresPermission(AuthPermissions.USER_READ)
    @GetMapping("/users/{id}")
    @Operation(operationId = "getUser", summary = "UC-AUTH-006: Get a user")
    fun get(
        @PathVariable id: UUID,
    ): ResponseEntity<UserResponse> = withEtag(users.get(id))

    @RequiresPermission(AuthPermissions.USER_CREATE)
    @PostMapping("/users")
    @Operation(
        operationId = "inviteUser",
        summary = "UC-AUTH-007: Invite a user",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The new user, pending until the person accepts",
                headers = [
                    Header(name = HttpHeaders.LOCATION, schema = Schema(type = "string")),
                    Header(name = HttpHeaders.ETAG, schema = Schema(type = "string")),
                ],
                content = [Content(schema = Schema(implementation = UserResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = UserInviteRequest::class))])
    fun invite(
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val fields = JsonBody.of(body, NAME, EMAIL, PROFILE_ID)
        val name = fields.string(NAME, required = true, maxLength = AuthPolicy.NAME_MAX_LENGTH, trim = true, singleLine = true)
        val email = fields.string(EMAIL, required = true, maxLength = AuthPolicy.EMAIL_MAX_LENGTH, trim = true, pattern = EMAIL_SHAPE)
        val profileId = fields.uuid(PROFILE_ID)
        fields.validate() // E2
        return idempotency
            .run(key, "POST", "/api/v1/users", body, session.userId) {
                val created = users.invite(InviteCommand(checkNotNull(name), checkNotNull(email), checkNotNull(profileId)), session)
                Created(
                    201,
                    mapOf(HttpHeaders.LOCATION to "/api/v1/users/${created.id}", HttpHeaders.ETAG to IfMatch.etag(created.version)),
                    created,
                )
            }.toResponseEntity()
    }

    @RequiresPermission(AuthPermissions.USER_UPDATE)
    @PatchMapping("/users/{id}")
    @Operation(operationId = "updateUser", summary = "UC-AUTH-008: Change a user")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = UserPatchRequest::class))])
    fun update(
        @PathVariable id: UUID,
        @Parameter(description = "The version the client read, quoted: `\"3\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<UserResponse> {
        val expectedVersion = IfMatch.parse(ifMatch) // E1
        val fields = JsonBody.of(body, NAME, PROFILE_ID, ACTIVE)
        val name =
            if (fields.has(
                    NAME,
                )
            ) {
                fields.string(NAME, required = true, maxLength = AuthPolicy.NAME_MAX_LENGTH, trim = true, singleLine = true)
            } else {
                null
            }
        val profileId = if (fields.has(PROFILE_ID)) fields.uuid(PROFILE_ID) else null
        val active = fields.patchBoolean(ACTIVE)
        fields.validate() // E3
        return withEtag(users.update(id, expectedVersion, UserPatch(name, profileId, active), session))
    }

    @RequiresPermission(AuthPermissions.USER_CREATE)
    @PostMapping("/users/{id}/invitation")
    @Operation(operationId = "resendInvitation", summary = "UC-AUTH-009: Send the invitation again")
    fun resend(
        @PathVariable id: UUID,
        @Parameter(description = "The version the client read, quoted: `\"3\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<UserResponse> = withEtag(users.resendInvitation(id, IfMatch.parse(ifMatch), session))

    @RequiresPermission(AuthPermissions.PROFILE_READ)
    @GetMapping("/profiles")
    @Operation(operationId = "listProfiles", summary = "UC-AUTH-014: List the profiles and what they grant")
    fun profiles(request: HttpServletRequest): ListResponse<ProfileResponse> {
        // No parameter is accepted, not even `sort`: the order is fixed (name, then id).
        if (request.parameterMap.isNotEmpty()) {
            throw invalidParam(
                request.parameterMap.keys
                    .sorted()
                    .first(),
            )
        }
        profilesSpec.parse(request.parameterMap)
        return users.profiles()
    }

    private fun withEtag(user: UserResponse): ResponseEntity<UserResponse> =
        ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(user.version)).body(user)

    private fun invalidParam(name: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to name))

    private companion object {
        const val STATUS = "status"
        const val PROFILE_ID = "profileId"
        const val QUERY = "q"
        const val NAME = "name"
        const val EMAIL = "email"
        const val ACTIVE = "active"
        const val QUERY_MAX_LENGTH = 100

        /** UC-AUTH-007 step 4: one `@` with text on both sides and no spaces. Whether it exists is the email's business. */
        val EMAIL_SHAPE = Regex("[^\\s@]+@[^\\s@]+")
    }
}
