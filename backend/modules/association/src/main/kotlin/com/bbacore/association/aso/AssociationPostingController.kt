package com.bbacore.association.aso

import com.bbacore.kernel.SortKey
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.http.IfMatch
import com.bbacore.platform.api.idempotency.Created
import com.bbacore.platform.api.idempotency.Idempotency
import com.bbacore.platform.api.list.ListSpec
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.enums.ParameterIn
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

/**
 * UC-ASO-080 (the queue of movements to post, and those posted), UC-ASO-081 (post one as a `DI`) and UC-ASO-082 (void its posting)
 * (BR-ASO-029). Each route holds its own code. The body of a post names accounts only: a field it does not use, an amount, a date or a
 * capital account is refused as unknown (BR-ASO-029).
 */
@RestController
@RequestMapping("/api/v1/association/postings")
@Tag(name = "ASO")
internal class AssociationPostingController(
    private val postings: AssociationPostingService,
    private val idempotency: Idempotency,
) {
    private val listSpec =
        ListSpec(
            sortable = setOf("date", "number", "total", "postedAt"),
            defaultSort = listOf(SortKey("date", false)),
            filters = setOf(STATE, KIND, MONTH),
        )

    @RequiresPermission(AsoPermissions.ENTRY_READ)
    @GetMapping
    @Operation(
        operationId = "listAssociationPostings",
        summary = "UC-ASO-080: \"Integración contable\": the savings, payments and lots to post, or posted, with their lines",
    )
    @Parameter(
        name = STATE,
        `in` = ParameterIn.QUERY,
        description = "`UNPOSTED` (default) or `POSTED`",
        schema = Schema(allowableValues = ["UNPOSTED", "POSTED"]),
    )
    @Parameter(name = KIND, `in` = ParameterIn.QUERY, schema = Schema(allowableValues = ["SAVING", "PAYMENT", "LOT"]))
    @Parameter(
        name = MONTH,
        `in` = ParameterIn.QUERY,
        description = "`YYYY-MM`: the month of the movement's date",
        schema = Schema(type = "string", pattern = "^[0-9]{4}-(0[1-9]|1[0-2])$"),
    )
    @Parameter(
        name = "page",
        `in` = ParameterIn.QUERY,
        description = "1-based",
        schema = Schema(type = "integer", minimum = "1", defaultValue = "1"),
    )
    @Parameter(
        name = "size",
        `in` = ParameterIn.QUERY,
        schema = Schema(type = "integer", minimum = "1", maximum = "200", defaultValue = "50"),
    )
    @Parameter(
        name = "sort",
        `in` = ParameterIn.QUERY,
        description = "`date`, `number`, `total`, `postedAt`, with `-` for descending; default `date`, then the kind and the id",
        schema = Schema(type = "string"),
    )
    fun list(request: HttpServletRequest): AssociationPostingListResponse {
        val list = listSpec.parse(request.parameterMap)
        val states = list.filter(STATE)
        val kinds = list.filter(KIND)
        val months = list.filter(MONTH)
        if (states.size > 1 || states.any { it != UNPOSTED && it != POSTED }) throw AsoHttp.invalid(STATE)
        if (kinds.size > 1 || kinds.any { it !in AssociationPostingService.KINDS }) throw AsoHttp.invalid(KIND)
        if (months.size > 1 || months.any { !MONTH_FORMAT.matches(it) }) throw AsoHttp.invalid(MONTH)
        return postings.list(list, PostingFilter(states.singleOrNull() == POSTED, kinds.singleOrNull(), months.singleOrNull()))
    }

    @RequiresPermission(AsoPermissions.ENTRY_POST)
    @PostMapping("/{kind}/{id}")
    @Operation(
        operationId = "postAssociationMovement",
        summary = "UC-ASO-081: Post a savings record, a manual payment or an applied lot as one DI, with the accounts confirmed",
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = AssociationPostingRequest::class))])
    fun post(
        @Parameter(schema = Schema(allowableValues = ["SAVING", "PAYMENT", "LOT"])) @PathVariable kind: String,
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val movementKind = kindOf(kind)
        val movementId = AsoHttp.uuid(id)
        val allowed = if (movementKind == AssociationPostingService.SAVING) SAVING_FIELDS else CAPITAL_FIELDS
        val fields = JsonBody.of(body ?: EMPTY, *allowed.toTypedArray())
        val chosen =
            PostingAccounts(
                counterpart = fields.optionalUuid(COUNTERPART),
                ordinary = if (ORDINARY in allowed) fields.optionalUuid(ORDINARY) else null,
                extraordinary = if (EXTRAORDINARY in allowed) fields.optionalUuid(EXTRAORDINARY) else null,
                employer = if (EMPLOYER in allowed) fields.optionalUuid(EMPLOYER) else null,
                interest = if (INTEREST in allowed) fields.optionalUuid(INTEREST) else null,
            )
        AsoHttp.refuse(fields, emptyList())
        return idempotency
            .run(key, "POST", "$BASE/$movementKind/$movementId", body, session.userId) {
                val posted = postings.post(movementKind, movementId, chosen, session)
                Created(200, mapOf(HttpHeaders.ETAG to IfMatch.etag(posted.version)), posted)
            }.toResponseEntity()
    }

    @RequiresPermission(AsoPermissions.ENTRY_VOID)
    @PostMapping("/{kind}/{id}/void")
    @Operation(
        operationId = "voidAssociationPosting",
        summary = "UC-ASO-082: Void a movement's DI, by another person than whoever posted it; the movement goes back to the queue",
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = AssociationPostingVoidRequest::class))])
    fun void(
        @Parameter(schema = Schema(allowableValues = ["SAVING", "PAYMENT", "LOT"])) @PathVariable kind: String,
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = AsoHttp.IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<AssociationPostingResponse> {
        val movementKind = kindOf(kind)
        val movementId = AsoHttp.uuid(id)
        val version = IfMatch.parse(ifMatch)
        val fields = JsonBody.of(body, REASON)
        val reason = fields.string(REASON, required = true, maxLength = MAX_REASON, trim = true, singleLine = true)
        AsoHttp.refuse(fields, emptyList())
        val voided = postings.void(movementKind, movementId, version, checkNotNull(reason), session)
        return ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(voided.version)).body(voided)
    }

    /** A kind that is none of the three is a resource that does not exist. */
    private fun kindOf(kind: String): String =
        kind.takeIf { it in AssociationPostingService.KINDS } ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private companion object {
        const val BASE = "/api/v1/association/postings"
        const val STATE = "state"
        const val KIND = "kind"
        const val MONTH = "month"
        const val UNPOSTED = "UNPOSTED"
        const val POSTED = "POSTED"
        const val REASON = "reason"
        const val MAX_REASON = 200
        const val COUNTERPART = "counterpartAccountId"
        const val ORDINARY = "ordinaryAccountId"
        const val EXTRAORDINARY = "extraordinaryAccountId"
        const val EMPLOYER = "employerAccountId"
        const val INTEREST = "interestAccountId"
        val SAVING_FIELDS = listOf(COUNTERPART, ORDINARY, EXTRAORDINARY, EMPLOYER)
        val CAPITAL_FIELDS = listOf(COUNTERPART, INTEREST)
        val MONTH_FORMAT = Regex("^[0-9]{4}-(0[1-9]|1[0-2])$")
        val EMPTY: JsonNode =
            tools.jackson.databind.json.JsonMapper
                .builder()
                .build()
                .createObjectNode()
    }
}
