package com.bbacore.association.aso

import com.bbacore.platform.api.http.IfMatch
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

/** UC-ASO-001, UC-ASO-002, UC-ASO-013, UC-ASO-014: the association's settings and authorisation matrix. */
@RestController
@RequestMapping("/api/v1/association")
@Tag(name = "ASO")
internal class AssociationSettingsController(
    private val settings: AssociationSettingsService,
) {
    @RequiresPermission(AsoPermissions.MEMBER_READ)
    @GetMapping("/settings")
    @Operation(operationId = "getAssociationSettings", summary = "UC-ASO-001: Association settings and the caller's seats")
    fun get(
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<SettingsResponse> = answer(settings.settings(session))

    @RequiresPermission(AsoPermissions.SETTINGS_UPDATE)
    @PutMapping("/settings/accounts/{key}")
    @Operation(operationId = "setAssociationAccountDefault", summary = "UC-ASO-002: Set an operation's default account")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = AccountDefaultRequest::class))])
    fun setDefault(
        @PathVariable key: String,
        @Parameter(description = AsoHttp.IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<SettingsResponse> {
        val version = IfMatch.parse(ifMatch)
        val fields = JsonBody.of(body, "accountId")
        val account = fields.uuid("accountId")
        fields.validate()
        return answer(settings.setDefault(key, checkNotNull(account), version, session))
    }

    @RequiresPermission(AsoPermissions.MEMBER_READ)
    @GetMapping("/matrix")
    @Operation(operationId = "getAssociationMatrix", summary = "UC-ASO-013: The authorisation matrix")
    fun matrix(): ResponseEntity<AuthorisationMatrixResponse> {
        val matrix = settings.matrix()
        return ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(matrix.version)).body(matrix)
    }

    @RequiresPermission(AsoPermissions.POLICY_UPDATE)
    @PutMapping("/matrix/limit")
    @Operation(operationId = "changeAssociationLimit", summary = "UC-ASO-014: Change the Gerencia limit")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = LimitRequest::class))])
    fun changeLimit(
        @Parameter(description = AsoHttp.IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<AuthorisationMatrixResponse> {
        val version = IfMatch.parse(ifMatch)
        val fields = JsonBody.of(body, "approvalLimit", "actReference")
        val amount = fields.integer("approvalLimit", 0, MAX_CENTS)
        val reference = fields.string("actReference", required = true, maxLength = MAX_REFERENCE, trim = true, singleLine = true)
        fields.validate()
        val matrix = settings.changeLimit(checkNotNull(amount), checkNotNull(reference), version, session)
        return ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(matrix.version)).body(matrix)
    }

    private fun answer(response: SettingsResponse): ResponseEntity<SettingsResponse> {
        val ok = ResponseEntity.ok()
        return (response.version?.let { ok.header(HttpHeaders.ETAG, IfMatch.etag(it)) } ?: ok).body(response)
    }

    private companion object {
        const val MAX_CENTS = 1_000_000_000_000L
        const val MAX_REFERENCE = 200
    }
}
