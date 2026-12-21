package com.bbacore.association.aso

import com.bbacore.kernel.SortKey
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.http.IfMatch
import com.bbacore.platform.api.idempotency.Created
import com.bbacore.platform.api.idempotency.Idempotency
import com.bbacore.platform.api.list.ListSpec
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.AuthenticatedOnly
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
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.time.LocalDate
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

/**
 * UC-ASO-071 (request an exception), UC-ASO-072 (decide it) and UC-ASO-073 (the queue) (BR-ASO-028). The decision is `@AuthenticatedOnly`:
 * the permission it needs depends on the loan's amount and the limit in force, so the service asks for it (BR-ASO-016).
 */
@RestController
@RequestMapping("/api/v1/association")
@Tag(name = "ASO")
internal class AssociationExceptionController(
    private val exceptions: AssociationExceptionService,
    private val idempotency: Idempotency,
) {
    private val listSpec =
        ListSpec(
            sortable = setOf("status", "dueOn", "number", "amount", "loanNumber", "memberName", "createdAt"),
            defaultSort = listOf(SortKey("status", false), SortKey("dueOn", false), SortKey("number", false)),
            filters = setOf(STATUS, LOAN_ID, DUE_FROM, DUE_TO),
        )

    @RequiresPermission(AsoPermissions.LOAN_READ)
    @GetMapping("/exceptions")
    @Operation(operationId = "listAssociationExceptions", summary = "UC-ASO-073: The exceptions queue, pending first")
    @Parameter(
        name = STATUS,
        `in` = ParameterIn.QUERY,
        description = "Repeatable",
        array = ArraySchema(schema = Schema(allowableValues = ["PENDIENTE", "AUTORIZADA", "RECHAZADA", "REVOCADA"])),
    )
    @Parameter(name = LOAN_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(name = DUE_FROM, `in` = ParameterIn.QUERY, description = "`YYYY-MM-DD`", schema = Schema(type = "string", format = "date"))
    @Parameter(name = DUE_TO, `in` = ParameterIn.QUERY, description = "`YYYY-MM-DD`", schema = Schema(type = "string", format = "date"))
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
        description =
            "`status` (pending first), `dueOn`, `number`, `amount`, `loanNumber`, `memberName`, `createdAt`, with `-` for descending; " +
                "default `status,dueOn,number`, then the id",
        schema = Schema(type = "string"),
    )
    fun list(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): AssociationExceptionListResponse {
        val list = listSpec.parse(request.parameterMap)
        val statuses = list.filter(STATUS)
        if (statuses.any { it !in STATUSES }) throw AsoHttp.invalid(STATUS)
        val loans = list.filter(LOAN_ID)
        if (loans.size > 1) throw AsoHttp.invalid(LOAN_ID)
        val loan = loans.singleOrNull()?.let { JsonBody.parseUuid(it) ?: throw AsoHttp.invalid(LOAN_ID) }
        return exceptions.list(
            list,
            ExceptionFilter(statuses.distinct(), loan, date(list.filter(DUE_FROM), DUE_FROM), date(list.filter(DUE_TO), DUE_TO)),
        )
    }

    @RequiresPermission(AsoPermissions.EXCEPTION_CREATE)
    @PostMapping("/loans/{id}/exceptions")
    @Operation(
        operationId = "createAssociationException",
        summary = "UC-ASO-071: Request an exception for the loan's next instalment",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The exception, numbered `EX-YYYY-NNNNNN`, `PENDIENTE`; its `ETag` is the `If-Match` of its decision",
                headers = [
                    Header(name = HttpHeaders.LOCATION, schema = Schema(type = "string")),
                    Header(name = HttpHeaders.ETAG, schema = Schema(type = "string")),
                ],
                content = [Content(schema = Schema(implementation = AssociationExceptionResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = AssociationExceptionRequest::class))])
    fun create(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val loanId = AsoHttp.uuid(id)
        val fields = JsonBody.of(body, AMOUNT, REASON, REFERENCE)
        val extra = mutableListOf<FieldError>()
        val amount = fields.integer(AMOUNT, min = 0, max = MAX_AMOUNT)
        val reason = fields.string(REASON, required = true, maxLength = MAX_REASON_CODE, trim = true)
        if (reason != null && reason !in REASONS) extra += FieldError(REASON, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to REASONS))
        val reference = fields.string(REFERENCE, required = true, maxLength = MAX_REFERENCE, trim = true, singleLine = true)
        AsoHttp.refuse(fields, extra)
        val command = ExceptionCommand(checkNotNull(amount), checkNotNull(reason), checkNotNull(reference))
        return idempotency
            .run(key, "POST", "$BASE/loans/$loanId/exceptions", body, session.userId) {
                val exception = exceptions.request(loanId, command, session)
                Created(
                    201,
                    mapOf(
                        HttpHeaders.LOCATION to "$BASE/exceptions/${exception.id}",
                        HttpHeaders.ETAG to IfMatch.etag(exception.version),
                    ),
                    exception,
                )
            }.toResponseEntity()
    }

    @AuthenticatedOnly
    @PostMapping("/exceptions/{id}/decide")
    @Operation(
        operationId = "decideAssociationException",
        summary = "UC-ASO-072: Decide an exception: authorise or reject it, by the credit's route",
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = AssociationExceptionDecisionRequest::class))])
    fun decide(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = AsoHttp.IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<AssociationExceptionResponse> {
        exceptions.requireDecider(session)
        val exceptionId = AsoHttp.uuid(id)
        val version = IfMatch.parse(ifMatch)
        val fields = JsonBody.of(body, DECISION, REFERENCE)
        val extra = mutableListOf<FieldError>()
        val decision = fields.string(DECISION, required = true, maxLength = MAX_DECISION, trim = true)
        if (decision != null &&
            decision !in DECISIONS
        ) {
            extra += FieldError(DECISION, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to DECISIONS))
        }
        val reference = fields.string(REFERENCE, required = true, maxLength = MAX_DECISION_REFERENCE, trim = true, singleLine = true)
        AsoHttp.refuse(fields, extra)
        val decided = exceptions.decide(exceptionId, version, decision == AUTHORISE, checkNotNull(reference), session)
        return ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(decided.version)).body(decided)
    }

    @AuthenticatedOnly
    @PostMapping("/exceptions/{id}/revoke")
    @Operation(
        operationId = "revokeAssociationException",
        summary = "UC-ASO-077: Revoke an authorised exception whose instalment is not taken (another person than its requester)",
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = AssociationExceptionRevokeRequest::class))])
    fun revoke(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = AsoHttp.IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<AssociationExceptionResponse> {
        exceptions.requireDecider(session)
        val exceptionId = AsoHttp.uuid(id)
        val version = IfMatch.parse(ifMatch)
        val fields = JsonBody.of(body, REASON)
        val reason = fields.string(REASON, required = true, maxLength = MAX_REVOKE_REASON, trim = true, singleLine = true)
        AsoHttp.refuse(fields, emptyList())
        val revoked = exceptions.revoke(exceptionId, version, checkNotNull(reason), session)
        return ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(revoked.version)).body(revoked)
    }

    private fun date(
        values: List<String>,
        param: String,
    ): LocalDate? {
        if (values.size > 1) throw AsoHttp.invalid(param)
        val text = values.singleOrNull() ?: return null
        if (!DATE.matches(text)) throw AsoHttp.invalid(param)
        return runCatching { LocalDate.parse(text) }.getOrNull() ?: throw AsoHttp.invalid(param)
    }

    private companion object {
        const val BASE = "/api/v1/association"
        const val STATUS = "status"
        const val LOAN_ID = "loanId"
        const val DUE_FROM = "dueFrom"
        const val DUE_TO = "dueTo"
        const val AMOUNT = "amount"
        const val REASON = "reason"
        const val REFERENCE = "reference"
        const val DECISION = "decision"
        const val AUTHORISE = "AUTORIZAR"
        val STATUSES = listOf("PENDIENTE", "AUTORIZADA", "RECHAZADA", "REVOCADA")
        val REASONS = listOf("EMERGENCIA_FAMILIAR", "SUSPENSION_O_ACCIDENTE", "FALLECIMIENTO_FAMILIAR", "OTRA")
        val DECISIONS = listOf(AUTHORISE, "RECHAZAR")
        val DATE = Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}")
        const val MAX_AMOUNT = 1_000_000_000_000L
        const val MAX_REASON_CODE = 30
        const val MAX_REFERENCE = 90
        const val MAX_DECISION = 20
        const val MAX_DECISION_REFERENCE = 120
        const val MAX_REVOKE_REASON = 300
    }
}
