package com.bbacore.payroll.prl

import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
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
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.util.UUID
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

/** UC-PRL-088 (without the salary advances), UC-PRL-089 (T-PRL-RUN RUN-4; BR-PRL-058, BR-PRL-060, BR-PRL-061): a settlement's deductions and ISR. */
@RestController
@RequestMapping("/api/v1/payroll/runs")
@Tag(name = "PRL")
internal class RunDeductionController(
    private val deductions: RunDeductionService,
) {
    // ---- UC-PRL-088 ---------------------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.PREPARE)
    @PutMapping("/{id}/deductions/{employeeId}")
    @Operation(operationId = "saveRunDeductions", summary = "UC-PRL-088: Record an employee's deductions in a settlement")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = RunDeductionRequest::class))])
    fun saveDeductions(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The labour file's id", schema = Schema(type = "string", format = "uuid")) @PathVariable employeeId:
            String,
        @Parameter(description = "The run's version", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): RunDeductionResponse {
        val runId = uuid(id)
        val fileId = uuid(employeeId)
        val version = IfMatch.parse(ifMatch)
        val fields = JsonBody.of(body, JUDICIAL, COURT_ORDER, LOAN, LOAN_REFERENCE, FEE_MODE, FEE_AMOUNT, FEE_REFERENCE)
        val node = checkNotNull(body)
        val extra = mutableListOf<FieldError>()
        val judicial = if (present(node, JUDICIAL)) fields.integer(JUDICIAL, 0, MAX_CENTS) else 0L
        val order = text(fields, COURT_ORDER, MAX_REFERENCE)
        val loan = if (present(node, LOAN)) fields.integer(LOAN, 0, MAX_LOAN) else null
        val loanReference = text(fields, LOAN_REFERENCE, MAX_REFERENCE)
        val feeMode = enumOf<FeeMode>(node, FEE_MODE, extra)
        val feeAmount = if (present(node, FEE_AMOUNT)) fields.integer(FEE_AMOUNT, 0, MAX_CENTS) else null
        val feeReference = text(fields, FEE_REFERENCE, MAX_REFERENCE)
        // The pairs: a court order with a judicial amount above 0 and only then; a loan reference with the loan amount; a fee reference with its
        // mode, the fee amount with `MONTO`.
        pair(judicial != null && judicial > 0, order != null, COURT_ORDER, extra)
        pair(loan != null, loanReference != null, LOAN_REFERENCE, extra)
        pair(feeMode != null, feeReference != null, FEE_REFERENCE, extra)
        pair(feeMode == FeeMode.MONTO, feeAmount != null, FEE_AMOUNT, extra)
        val errors =
            try {
                fields.validate()
                extra
            } catch (refused: ApiException) {
                refused.fieldErrors + extra
            }
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
        val request = RunDeductionRequest(checkNotNull(judicial), order, loan, loanReference, feeMode, feeAmount, feeReference)
        return deductions.saveDeductions(runId, fileId, version, request, session)
    }

    // ---- UC-PRL-089 ---------------------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.PREPARE)
    @PutMapping("/{id}/isr/{employeeId}")
    @Operation(operationId = "saveRunIsrEntry", summary = "UC-PRL-089: Record an employee's ISR for the month")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = RunIsrEntryRequest::class))])
    fun saveIsr(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The labour file's id", schema = Schema(type = "string", format = "uuid")) @PathVariable employeeId:
            String,
        @Parameter(description = "The run's version", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<RunIsrEntryResponse> {
        val runId = uuid(id)
        val fileId = uuid(employeeId)
        val version = IfMatch.parse(ifMatch)
        val fields = JsonBody.of(body, MODE, AMOUNT, REFERENCE)
        val node = checkNotNull(body)
        val extra = mutableListOf<FieldError>()
        val mode = enumOf<IsrMode>(node, MODE, extra)
        if (mode == null && extra.isEmpty()) extra += FieldError(MODE, FieldErrorCode.REQUIRED)
        val operator = mode == IsrMode.OPERADOR
        val amount = if (operator) fields.integer(AMOUNT, 0, MAX_CENTS) else null
        val reference = if (operator) fields.string(REFERENCE, true, MAX_ISR_REFERENCE, true, true, minLength = MIN_TEXT) else null
        val errors =
            try {
                fields.validate()
                extra
            } catch (refused: ApiException) {
                refused.fieldErrors + extra
            }
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
        val saved = deductions.saveIsr(runId, fileId, version, RunIsrEntryRequest(checkNotNull(mode), amount, reference), session)
        return ResponseEntity.ok().body(saved)
    }

    private fun present(
        body: JsonNode,
        field: String,
    ): Boolean = body.get(field)?.isNull == false

    private fun text(
        fields: JsonBody,
        field: String,
        max: Int,
    ): String? = fields.string(field, required = false, maxLength = max, trim = true, singleLine = true, minLength = MIN_TEXT)

    /** [given] and [value] go together: a value with nothing to belong to, or none where one is needed, is a field error on the value's field. */
    private fun pair(
        given: Boolean,
        value: Boolean,
        field: String,
        errors: MutableList<FieldError>,
    ) {
        if (given && !value) errors += FieldError(field, FieldErrorCode.REQUIRED)
        if (!given && value) errors += FieldError(field, FieldErrorCode.NOT_ALLOWED_VALUE)
    }

    private inline fun <reified E : Enum<E>> enumOf(
        body: JsonNode,
        field: String,
        errors: MutableList<FieldError>,
    ): E? {
        val node = body.get(field)?.takeUnless { it.isNull } ?: return null
        val parsed = if (node.isString) enumValues<E>().firstOrNull { it.name == node.stringValue() } else null
        if (parsed == null) errors += FieldError(field, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to enumValues<E>().map { it.name }))
        return parsed
    }

    /** A path id that is not a UUID names nothing of the company. */
    private fun uuid(text: String): UUID = JsonBody.parseUuid(text) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private companion object {
        const val JUDICIAL = "judicialAmount"
        const val COURT_ORDER = "courtOrder"
        const val LOAN = "loanAmount"
        const val LOAN_REFERENCE = "loanReference"
        const val FEE_MODE = "feeMode"
        const val FEE_AMOUNT = "feeAmount"
        const val FEE_REFERENCE = "feeReference"
        const val MODE = "mode"
        const val AMOUNT = "amount"
        const val REFERENCE = "reference"
        const val MAX_CENTS = 100_000_000L
        const val MAX_LOAN = 1_000_000_000_000L
        const val MIN_TEXT = 3
        const val MAX_REFERENCE = 120
        const val MAX_ISR_REFERENCE = 160
    }
}
