package com.bbacore.payroll.prl

import com.bbacore.kernel.SortKey
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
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
import java.util.UUID
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

/** UC-PRL-075..080: the held cases (BR-PRL-052, BR-PRL-053): Gerencia holds an employee out of a run, the accountant answers, Gerencia releases. */
@RestController
@RequestMapping("/api/v1/payroll")
@Tag(name = "PRL")
internal class PayrollHeldCaseController(
    private val cases: PayrollHeldCaseService,
    private val idempotency: Idempotency,
) {
    private val listSpec =
        ListSpec(
            sortable = setOf("markedAt", "stage", "employeeCode"),
            defaultSort = listOf(SortKey("markedAt", descending = true)),
            filters = setOf(PayrollHeldCaseService.STAGE, PayrollHeldCaseService.RUN_ID, PayrollHeldCaseService.EMPLOYEE_ID),
        )

    // ---- UC-PRL-075 ---------------------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.APPROVE)
    @PostMapping("/runs/{id}/held-cases")
    @Operation(
        operationId = "markPayrollHeldCase",
        summary = "UC-PRL-075: Hold an employee out of a reviewed payroll run",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The case, marked",
                headers = [
                    Header(name = HttpHeaders.LOCATION, schema = Schema(type = "string")),
                    Header(name = HttpHeaders.ETAG, schema = Schema(type = "string")),
                ],
                content = [Content(schema = Schema(implementation = HeldCaseResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = HeldCaseMarkRequest::class))])
    fun mark(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = RUN_IF_MATCH, required = true) @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch:
            String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<HeldCaseResponse> {
        val runId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        val fields = JsonBody.of(body, EMPLOYEE_ID, NOTE)
        val employee = fields.uuid(EMPLOYEE_ID)
        val note = note(fields)
        fields.validate()
        val created = cases.mark(runId, version, HeldCaseMarkRequest(checkNotNull(employee), checkNotNull(note)), session)
        return ResponseEntity
            .status(201)
            .header(HttpHeaders.ETAG, IfMatch.etag(created.version))
            .header(HttpHeaders.LOCATION, "/api/v1/payroll/held-cases/${created.id}")
            .body(created)
    }

    // ---- UC-PRL-076 ---------------------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.APPROVE)
    @PostMapping("/held-cases/{id}/remove")
    @Operation(operationId = "removePayrollHeldCase", summary = "UC-PRL-076: Take back a hold not yet sent to the accountant")
    fun remove(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = CASE_IF_MATCH, required = true) @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch:
            String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<HeldCaseResponse> = answer(cases.remove(uuid(id), IfMatch.parse(ifMatch), session))

    // ---- UC-PRL-077 ---------------------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.REVIEW)
    @PostMapping("/held-cases/{id}/answer")
    @Operation(operationId = "answerPayrollHeldCase", summary = "UC-PRL-077: The accountant's answer to a held case, with its outcome")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = HeldCaseAnswerRequest::class))])
    fun answer(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = CASE_IF_MATCH, required = true) @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch:
            String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<HeldCaseResponse> {
        val caseId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        val fields = JsonBody.of(body, OUTCOME, NOTE)
        val extra = mutableListOf<FieldError>()
        val outcome = fields.string(OUTCOME, required = true, maxLength = MAX_OUTCOME, trim = true, singleLine = true)
        val parsed = outcome?.let { name -> CaseOutcome.entries.firstOrNull { it.name == name } }
        if (outcome != null && parsed == null) extra += FieldError(OUTCOME, FieldErrorCode.NOT_ALLOWED_VALUE)
        val note = note(fields)
        if (extra.isNotEmpty()) {
            fields.validate()
            throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = extra)
        }
        fields.validate()
        return answer(cases.answer(caseId, version, HeldCaseAnswerRequest(checkNotNull(parsed), checkNotNull(note)), session))
    }

    // ---- UC-PRL-078 ---------------------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.APPROVE)
    @PostMapping("/held-cases/{id}/release")
    @Operation(
        operationId = "releasePayrollHeldCase",
        summary = "UC-PRL-078: Gerencia releases an answered case: its employee joins a payment lot",
        responses = [
            ApiResponse(
                responseCode = "200",
                description = "The case, released",
                headers = [Header(name = HttpHeaders.ETAG, schema = Schema(type = "string"))],
                content = [Content(schema = Schema(implementation = HeldCaseResponse::class))],
            ),
        ],
    )
    fun release(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = CASE_IF_MATCH, required = true) @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch:
            String?,
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val caseId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        return idempotency
            .run(key, "POST", "/api/v1/payroll/held-cases/$caseId/release", null, session.userId) {
                val released = cases.release(caseId, version, session)
                Created(200, mapOf(HttpHeaders.ETAG to IfMatch.etag(released.version)), released)
            }.toResponseEntity()
    }

    // ---- UC-PRL-079 ---------------------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.APPROVE)
    @PostMapping("/held-cases/{id}/ask")
    @Operation(
        operationId = "askPayrollHeldCase",
        summary = "UC-PRL-079: Gerencia sends an answered case back to the accountant with a question",
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = HeldCaseAskRequest::class))])
    fun ask(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = CASE_IF_MATCH, required = true) @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch:
            String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<HeldCaseResponse> {
        val caseId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        val fields = JsonBody.of(body, NOTE)
        val note = note(fields)
        fields.validate()
        return answer(cases.ask(caseId, version, HeldCaseAskRequest(checkNotNull(note)), session))
    }

    // ---- UC-PRL-080 ---------------------------------------------------------------------------------------------------------

    @AuthenticatedOnly
    @GetMapping("/held-cases")
    @Operation(
        operationId = "listPayrollHeldCases",
        summary = "UC-PRL-080: List the held cases (payroll.read, payroll.review or payroll.approve)",
    )
    @Parameter(
        name = PayrollHeldCaseService.STAGE,
        `in` = ParameterIn.QUERY,
        array = ArraySchema(schema = Schema(implementation = CaseStage::class)),
    )
    @Parameter(name = PayrollHeldCaseService.RUN_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(name = PayrollHeldCaseService.EMPLOYEE_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(name = "page", `in` = ParameterIn.QUERY, schema = Schema(type = "integer", minimum = "1", defaultValue = "1"))
    @Parameter(
        name = "size",
        `in` = ParameterIn.QUERY,
        schema = Schema(type = "integer", minimum = "1", maximum = "200", defaultValue = "50"),
    )
    @Parameter(
        name = "sort",
        `in` = ParameterIn.QUERY,
        description = "`markedAt`, `stage` or `employeeCode`, `-` for descending; default `-markedAt`, then id",
        schema = Schema(type = "string"),
    )
    fun list(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): HeldCaseListResponse {
        val parsed = listSpec.parse(request.parameterMap)
        if (parsed.filter(PayrollHeldCaseService.STAGE).any { it !in CaseStage.entries.map(CaseStage::name) }) {
            throw invalid(PayrollHeldCaseService.STAGE)
        }
        listOf(PayrollHeldCaseService.RUN_ID, PayrollHeldCaseService.EMPLOYEE_ID).forEach { param ->
            parsed.filter(param).let { values ->
                if (values.size > 1 || values.any { JsonBody.parseUuid(it) == null }) throw invalid(param)
            }
        }
        return cases.list(parsed, session)
    }

    private fun note(fields: JsonBody): String? =
        fields.string(NOTE, required = true, minLength = MIN_NOTE, maxLength = MAX_NOTE, trim = true, singleLine = true).also { text ->
            // "no" and its like say nothing: a note must explain (UC-PRL-075 E3).
            if (text != null && text.lowercase() in EMPTY_NOTES) {
                throw ApiException(
                    GenericErrorCode.VALIDATION_FAILED,
                    fieldErrors = listOf(FieldError(NOTE, FieldErrorCode.INVALID_FORMAT)),
                )
            }
        }

    private fun answer(case: HeldCaseResponse): ResponseEntity<HeldCaseResponse> =
        ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(case.version)).body(case)

    private fun uuid(text: String): UUID = JsonBody.parseUuid(text) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    private companion object {
        const val EMPLOYEE_ID = "employeeId"
        const val NOTE = "note"
        const val OUTCOME = "outcome"
        const val MIN_NOTE = 3
        const val MAX_NOTE = 400
        const val MAX_OUTCOME = 30
        const val RUN_IF_MATCH = "The run's version as the client read it, quoted: `\"3\"`"
        const val CASE_IF_MATCH = "The case's version as the client read it, quoted: `\"3\"`"
        val EMPTY_NOTES = setOf("no", "n/a", "na", "-", "ok")
    }
}
