package com.bbacore.payroll.prl.settlement

import com.bbacore.kernel.SortKey
import com.bbacore.payroll.prl.PrlPermissions
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.http.IfMatch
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
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.util.UUID
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

/**
 * UC-PRL-036..038 (V338 HR-5 stage 1): the finiquito drafts (BR-PRL-082). The body is read field by field (every problem at once,
 * `UNKNOWN_FIELD` for what the endpoint does not take); the cross-field checks and the computation are the service's.
 */
@RestController
@Tag(name = "PRL")
internal class SettlementController(
    private val settlements: SettlementService,
) {
    private val listSpec =
        ListSpec(
            sortable = setOf("savedAt", "employeeCode", "lastDay"),
            defaultSort = listOf(SortKey("savedAt", descending = true)),
            filters = setOf(DECISION, FILE_STATUS),
        )

    // ---- UC-PRL-036 ---------------------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.EMPLOYEE)
    @PutMapping("$EMPLOYEES/{id}/settlement-draft")
    @Operation(
        operationId = "saveSettlementDraft",
        summary = "UC-PRL-036: Save an employee's finiquito draft (computed and checked)",
        responses = [
            ApiResponse(
                responseCode = "200",
                headers = [Header(name = HttpHeaders.ETAG, schema = Schema(type = "string"))],
                content = [Content(schema = Schema(implementation = SettlementDraftResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = SettlementDraftRequest::class))])
    fun save(
        @Parameter(description = "The labour file's id", schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The draft's version as UC-PRL-037 gave it, quoted; absent for the first save", required = false)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<SettlementDraftResponse> {
        val input = readInput(body) // E2
        val fileId = uuid(id)
        val expected = ifMatch?.let { IfMatch.parse(it) } // E4
        return answer(settlements.save(fileId, expected, input, session))
    }

    // ---- UC-PRL-037 ---------------------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.READ)
    @GetMapping("$EMPLOYEES/{id}/settlement-draft")
    @Operation(
        operationId = "getSettlementDraft",
        summary = "UC-PRL-037: See an employee's finiquito draft and its computation, to print",
        responses = [
            ApiResponse(
                responseCode = "200",
                headers = [Header(name = HttpHeaders.ETAG, schema = Schema(type = "string"))],
                content = [Content(schema = Schema(implementation = SettlementDraftResponse::class))],
            ),
        ],
    )
    fun get(
        @Parameter(description = "The labour file's id", schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
    ): ResponseEntity<SettlementDraftResponse> = answer(settlements.get(uuid(id)))

    // ---- UC-PRL-038 ---------------------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.READ)
    @GetMapping("/api/v1/payroll/settlement-drafts")
    @Operation(operationId = "listSettlementDrafts", summary = "UC-PRL-038: List the finiquito drafts")
    @Parameter(name = DECISION, `in` = ParameterIn.QUERY, array = ArraySchema(schema = Schema(implementation = SeveranceDecision::class)))
    @Parameter(name = FILE_STATUS, `in` = ParameterIn.QUERY, array = ArraySchema(schema = Schema(allowableValues = ["ACTIVO", "BAJA"])))
    @Parameter(name = "page", `in` = ParameterIn.QUERY, schema = Schema(type = "integer", minimum = "1", defaultValue = "1"))
    @Parameter(
        name = "size",
        `in` = ParameterIn.QUERY,
        schema = Schema(type = "integer", minimum = "1", maximum = "200", defaultValue = "50"),
    )
    @Parameter(
        name = "sort",
        `in` = ParameterIn.QUERY,
        description = "`savedAt`, `employeeCode` or `lastDay`, `-` for descending; default `-savedAt`",
        schema = Schema(type = "string"),
    )
    fun list(request: HttpServletRequest): SettlementListResponse {
        val parsed = listSpec.parse(request.parameterMap)
        val decisions = parsed.filter(DECISION)
        val statuses = parsed.filter(FILE_STATUS)
        if (decisions.any { d -> SeveranceDecision.entries.none { it.name == d } }) throw invalid(DECISION)
        if (statuses.any { it != "ACTIVO" && it != "BAJA" }) throw invalid(FILE_STATUS)
        return settlements.list(parsed, SettlementService.Filter(decisions, statuses))
    }

    // ---- the body -----------------------------------------------------------------------------------------------------------

    private fun readInput(body: JsonNode?): SettlementInput {
        val fields = JsonBody.of(body, *FIELDS)
        val lastDay = fields.date(LAST_DAY)
        val causeText = fields.string(CAUSE, required = true, maxLength = MAX_CODE)
        val decisionText = fields.string(DECISION_FIELD, required = true, maxLength = MAX_CODE)
        val basis = fields.string(BASIS, required = true, maxLength = MAX_BASIS, trim = true, singleLine = true, minLength = MIN_BASIS)
        val cents = { name: String -> fields.integer(name, 0, SettlementComputation.MAX_CENTS) }
        val aguinaldoBase = cents(AGUINALDO_BASE)
        val aguinaldoPaid = cents(AGUINALDO_PAID)
        val bono14Base = cents(BONO14_BASE)
        val bono14Paid = cents(BONO14_PAID)
        val carry = fields.integer(CARRY, 0, SettlementComputation.MAX_DAYS)
        val annual = fields.integer(ANNUAL, SettlementComputation.MIN_ANNUAL_DAYS, SettlementComputation.MAX_ANNUAL_DAYS)
        val used = fields.integer(USED, 0, SettlementComputation.MAX_DAYS)
        val vacationBase = cents(VACATION_BASE)
        val severanceBase = cents(SEVERANCE_BASE)
        val months = fields.integer(MONTHS, 1, SettlementComputation.MAX_MONTHS.toLong())
        val aguinaldoInAverage = cents(AGUINALDO_AVERAGE)
        val bono14InAverage = cents(BONO14_AVERAGE)
        val outside = fields.integer(OUTSIDE, 0, SettlementComputation.MAX_PAID_OUTSIDE)

        val cause = causeText?.let { text -> SettlementCause.entries.firstOrNull { it.name == text } }
        val decision = decisionText?.let { text -> SeveranceDecision.entries.firstOrNull { it.name == text } }
        val extra =
            listOfNotNull(
                FieldError(CAUSE, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to SettlementCause.entries.map { it.name }))
                    .takeIf { causeText != null && cause == null },
                FieldError(DECISION_FIELD, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to SeveranceDecision.entries.map { it.name }))
                    .takeIf { decisionText != null && decision == null },
                FieldError(LAST_DAY, FieldErrorCode.OUT_OF_RANGE, mapOf("max" to MAX_LAST_DAY))
                    .takeIf { lastDay != null && lastDay.year !in MIN_YEAR..MAX_YEAR },
            )
        val errors =
            try {
                fields.validate()
                extra
            } catch (refused: ApiException) {
                refused.fieldErrors + extra
            }
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
        return SettlementInput(
            cause = checkNotNull(cause),
            basis = checkNotNull(basis),
            figures =
                SettlementFigures(
                    lastDay = checkNotNull(lastDay),
                    decision = checkNotNull(decision),
                    aguinaldoBase = checkNotNull(aguinaldoBase),
                    aguinaldoPaid = checkNotNull(aguinaldoPaid),
                    bono14Base = checkNotNull(bono14Base),
                    bono14Paid = checkNotNull(bono14Paid),
                    vacationCarryDays = checkNotNull(carry),
                    vacationAnnualDays = checkNotNull(annual),
                    vacationUsedDays = checkNotNull(used),
                    vacationBase = checkNotNull(vacationBase),
                    severanceBase = checkNotNull(severanceBase),
                    averageMonths = checkNotNull(months).toInt(),
                    aguinaldoInAverage = checkNotNull(aguinaldoInAverage),
                    bono14InAverage = checkNotNull(bono14InAverage),
                    severancePaidOutside = checkNotNull(outside),
                ),
        )
    }

    private fun answer(draft: SettlementDraftResponse): ResponseEntity<SettlementDraftResponse> =
        ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(draft.version)).body(draft)

    private fun uuid(text: String): UUID = JsonBody.parseUuid(text) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    private companion object {
        const val EMPLOYEES = "/api/v1/payroll/employees"
        const val DECISION = "severanceDecision"
        const val FILE_STATUS = "fileStatus"
        const val LAST_DAY = "lastDay"
        const val CAUSE = "cause"
        const val DECISION_FIELD = "severanceDecision"
        const val BASIS = "basis"
        const val AGUINALDO_BASE = "aguinaldoBase"
        const val AGUINALDO_PAID = "aguinaldoPaid"
        const val BONO14_BASE = "bono14Base"
        const val BONO14_PAID = "bono14Paid"
        const val CARRY = "vacationCarryDays"
        const val ANNUAL = "vacationAnnualDays"
        const val USED = "vacationUsedDays"
        const val VACATION_BASE = "vacationBase"
        const val SEVERANCE_BASE = "severanceBase"
        const val MONTHS = "averageMonths"
        const val AGUINALDO_AVERAGE = "aguinaldoInAverage"
        const val BONO14_AVERAGE = "bono14InAverage"
        const val OUTSIDE = "severancePaidOutside"
        const val MAX_CODE = 40
        const val MIN_BASIS = 3
        const val MAX_BASIS = 200
        const val MIN_YEAR = 2000
        const val MAX_YEAR = 2199
        const val MAX_LAST_DAY = "2199-12-31"
        val FIELDS =
            arrayOf(
                LAST_DAY,
                CAUSE,
                DECISION_FIELD,
                BASIS,
                AGUINALDO_BASE,
                AGUINALDO_PAID,
                BONO14_BASE,
                BONO14_PAID,
                CARRY,
                ANNUAL,
                USED,
                VACATION_BASE,
                SEVERANCE_BASE,
                MONTHS,
                AGUINALDO_AVERAGE,
                BONO14_AVERAGE,
                OUTSIDE,
            )
    }
}
