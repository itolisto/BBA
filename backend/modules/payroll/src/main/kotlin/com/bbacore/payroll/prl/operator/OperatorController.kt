package com.bbacore.payroll.prl.operator

import com.bbacore.payroll.prl.PrlPermissions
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
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag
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

/**
 * UC-PRL-091 (an employee's card), UC-PRL-092 (the operator report's generation) and UC-PRL-093 (its reading); T-PRL-RUN RUN-5, read-only half,
 * BR-PRL-062. None of the writes changes the run, so none answers an `ETag`.
 */
@RestController
@RequestMapping("/api/v1/payroll")
@Tag(name = "PRL")
internal class OperatorController(
    private val cards: OperatorCardService,
    private val reports: OperatorReportService,
    private val idempotency: Idempotency,
) {
    // ---- UC-PRL-091 ---------------------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.PREPARE)
    @PostMapping("/runs/{id}/cards/{employeeId}")
    @Operation(
        operationId = "savePayrollRunCard",
        summary = "UC-PRL-091: Save an employee's card (the operator's check of one computed employee)",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The first save of the employee's card; `200` for a replacement",
                content = [Content(schema = Schema(implementation = OperatorCardResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = OperatorCardRequest::class))])
    fun saveCard(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable employeeId: String,
        @Parameter(description = RUN_IF_MATCH, required = true) @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch:
            String?,
        @Parameter(description = "A UUID chosen by the client for this attempt (accepted, not required: a save is a replacement)")
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<out Any> {
        readChecked(body) // E5
        val version = IfMatch.parse(ifMatch)
        val runId = uuid(id)
        val employee = uuid(employeeId)

        fun work(): Created {
            val saved = cards.save(runId, employee, version, session)
            return Created(if (saved.created) 201 else 200, emptyMap(), saved.card)
        }
        if (key == null) {
            val created = work()
            return ResponseEntity.status(created.status).body(created.body)
        }
        return idempotency.run(key, "POST", "$PATH/runs/$runId/cards/$employee", body, session.userId) { work() }.toResponseEntity()
    }

    // ---- UC-PRL-092 ---------------------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.PREPARE)
    @PostMapping("/runs/{id}/operator-reports")
    @Operation(
        operationId = "generatePayrollOperatorReport",
        summary = "UC-PRL-092: Generate the operator report of a draft run",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "A new revision; `200` when the caller's own unchecked report of the same figures is returned again",
                content = [Content(schema = Schema(implementation = OperatorReportResponse::class))],
            ),
        ],
    )
    fun generate(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = RUN_IF_MATCH, required = true) @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch:
            String?,
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val version = IfMatch.parse(ifMatch)
        val runId = uuid(id)
        return idempotency
            .run(key, "POST", "$PATH/runs/$runId/operator-reports", null, session.userId) {
                val made = reports.generate(runId, version, session)
                Created(if (made.created) 201 else 200, emptyMap(), made.report)
            }.toResponseEntity()
    }

    // ---- UC-PRL-093 ---------------------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.READ)
    @GetMapping("/operator-reports/{id}")
    @Operation(operationId = "getPayrollOperatorReport", summary = "UC-PRL-093: See an operator report (what the reviewer reads)")
    fun get(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
    ): OperatorReportResponse = reports.get(uuid(id))

    /** E5: the body is `{"checked": true}`, the attestation (V338 L38153); a missing or false `checked`, or any other field, is refused. */
    private fun readChecked(body: JsonNode?) {
        if (body != null && !body.isObject && !body.isNull) throw ApiException(GenericErrorCode.MALFORMED_REQUEST)
        val errors = mutableListOf<FieldError>()
        body?.takeIf { it.isObject }?.propertyNames()?.filter { it != CHECKED }?.sorted()?.forEach {
            errors += FieldError(it, FieldErrorCode.UNKNOWN_FIELD)
        }
        val value = body?.takeIf { it.isObject }?.get(CHECKED)
        when {
            value == null || value.isNull -> errors += FieldError(CHECKED, FieldErrorCode.REQUIRED)
            !value.isBoolean -> errors += FieldError(CHECKED, FieldErrorCode.INVALID_FORMAT, mapOf("format" to "boolean"))
            !value.booleanValue() -> errors += FieldError(CHECKED, FieldErrorCode.NOT_ALLOWED_VALUE)
        }
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
    }

    private fun uuid(text: String): UUID = JsonBody.parseUuid(text) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    companion object {
        const val PATH = "/api/v1/payroll"
        private const val CHECKED = "checked"
        private const val RUN_IF_MATCH = "The run's version as the client read it, quoted: `\"3\"`"
    }
}

/** UC-PRL-091's body: the preparer attests that they read the employee's figures. */
internal data class OperatorCardRequest(
    @field:Schema(description = "Must be `true`")
    val checked: Boolean,
)
