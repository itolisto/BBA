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
import java.time.YearMonth
import java.time.format.DateTimeParseException
import java.util.UUID
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

/** UC-PRL-030..032, UC-PRL-042, UC-PRL-043: the payment of a month's IGSS (with INTECAP) or IRTRA (BR-PRL-035). */
@RestController
@RequestMapping(PayrollContributionController.PATH)
@Tag(name = "PRL")
internal class PayrollContributionController(
    private val contributions: PayrollContributionService,
    private val idempotency: Idempotency,
) {
    private val listSpec =
        ListSpec(
            sortable = setOf("month", "kind", "number"),
            defaultSort = listOf(SortKey("month", descending = true), SortKey("kind")),
            filters = setOf(PayrollContributionService.KIND, PayrollContributionService.STATUS, PayrollContributionService.MONTH),
        )

    // ---- UC-PRL-030 ---------------------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.PAY)
    @PostMapping
    @Operation(
        operationId = "payPayrollContribution",
        summary = "UC-PRL-030: Pay a month's IGSS (with INTECAP) or IRTRA",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The payment, posted",
                headers = [
                    Header(name = HttpHeaders.LOCATION, schema = Schema(type = "string")),
                    Header(name = HttpHeaders.ETAG, schema = Schema(type = "string")),
                ],
                content = [Content(schema = Schema(implementation = ContributionPaymentResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = ContributionRequest::class))])
    fun pay(
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val fields = JsonBody.of(body, KIND, MONTH, BANK_ACCOUNT_ID, DATE)
        val extra = mutableListOf<FieldError>()
        val kindText = fields.string(KIND, required = true, maxLength = MAX_CHOICE)
        val kind = kindText?.let { text -> ContributionKind.entries.firstOrNull { it.name == text } }
        if (kindText != null && kind == null) {
            extra += FieldError(KIND, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to ContributionKind.entries.map { it.name }))
        }
        val monthText = fields.string(MONTH, required = true, maxLength = MAX_CHOICE)
        val month = monthText?.let { month(it) }
        if (monthText != null && month == null) extra += FieldError(MONTH, FieldErrorCode.INVALID_FORMAT)
        val bankAccountId = fields.uuid(BANK_ACCOUNT_ID)
        val date = fields.date(DATE)
        val errors =
            try {
                fields.validate()
                extra
            } catch (refused: ApiException) {
                refused.fieldErrors + extra
            }
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors) // E2
        return idempotency
            .run(key, "POST", PATH, body, session.userId) {
                val payment =
                    contributions.record(
                        ContributionRequest(checkNotNull(kind), checkNotNull(month), checkNotNull(bankAccountId), checkNotNull(date)),
                        session,
                    )
                Created(
                    201,
                    mapOf(HttpHeaders.ETAG to IfMatch.etag(payment.version), HttpHeaders.LOCATION to "$PATH/${payment.id}"),
                    payment,
                )
            }.toResponseEntity()
    }

    // ---- UC-PRL-031 ---------------------------------------------------------------------------------------------------------

    @AuthenticatedOnly
    @GetMapping
    @Operation(
        operationId = "listPayrollContributions",
        summary = "UC-PRL-031: List the contribution payments (payroll.read or payroll.pay)",
    )
    @Parameter(
        name = PayrollContributionService.KIND,
        `in` = ParameterIn.QUERY,
        array = ArraySchema(schema = Schema(implementation = ContributionKind::class)),
    )
    @Parameter(
        name = PayrollContributionService.STATUS,
        `in` = ParameterIn.QUERY,
        array = ArraySchema(schema = Schema(implementation = ContributionStatus::class)),
    )
    @Parameter(
        name = PayrollContributionService.MONTH,
        `in` = ParameterIn.QUERY,
        description = "`YYYY-MM`",
        schema = Schema(type = "string", pattern = "^[0-9]{4}-(0[1-9]|1[0-2])$"),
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
        description = "`month`, `kind` or `number`, `-` for descending; default `-month`, then `kind`, then id",
        schema = Schema(type = "string"),
    )
    fun list(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): ContributionPaymentListResponse {
        val parsed = listSpec.parse(request.parameterMap)
        if (parsed.filter(PayrollContributionService.KIND).any { it !in ContributionKind.entries.map(ContributionKind::name) }) {
            throw invalid(PayrollContributionService.KIND)
        }
        if (parsed.filter(PayrollContributionService.STATUS).any { it !in ContributionStatus.entries.map(ContributionStatus::name) }) {
            throw invalid(PayrollContributionService.STATUS)
        }
        parsed.filter(PayrollContributionService.MONTH).let { values ->
            if (values.size > 1 || values.any { month(it) == null }) throw invalid(PayrollContributionService.MONTH)
        }
        return contributions.list(parsed, session)
    }

    // ---- UC-PRL-043 ---------------------------------------------------------------------------------------------------------

    @AuthenticatedOnly
    @GetMapping("/due")
    @Operation(operationId = "getPayrollContributionsDue", summary = "UC-PRL-043: What a month owes of IGSS and IRTRA")
    @Parameter(
        name = MONTH,
        `in` = ParameterIn.QUERY,
        required = true,
        description = "`YYYY-MM`",
        schema = Schema(type = "string", pattern = "^[0-9]{4}-(0[1-9]|1[0-2])$"),
    )
    fun due(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): ContributionDueResponse {
        val values = request.parameterMap
        values.keys.firstOrNull { it != MONTH }?.let { throw invalid(it) }
        val text = values[MONTH]?.singleOrNull() ?: throw invalid(MONTH)
        return contributions.due(month(text) ?: throw invalid(MONTH), session)
    }

    // ---- UC-PRL-042 ---------------------------------------------------------------------------------------------------------

    @AuthenticatedOnly
    @GetMapping("/{id}")
    @Operation(operationId = "getPayrollContribution", summary = "UC-PRL-042: See a contribution payment")
    fun get(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<ContributionPaymentResponse> = answer(contributions.get(uuid(id), session))

    // ---- UC-PRL-032 ---------------------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.VOID)
    @PostMapping("/{id}/void")
    @Operation(operationId = "voidPayrollContribution", summary = "UC-PRL-032: Void a contribution payment")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = PayrollRunReasonRequest::class))])
    fun void(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The payment's version as the client read it, quoted: `\"1\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<ContributionPaymentResponse> {
        val paymentId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        val fields = JsonBody.of(body, REASON)
        val reason = fields.string(REASON, required = true, maxLength = MAX_VOID_REASON, trim = true, singleLine = true)
        fields.validate()
        return answer(contributions.void(paymentId, version, checkNotNull(reason), session))
    }

    private fun answer(payment: ContributionPaymentResponse): ResponseEntity<ContributionPaymentResponse> =
        ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(payment.version)).body(payment)

    /** A path id that is not a UUID names nothing of the company. */
    private fun uuid(text: String): UUID = JsonBody.parseUuid(text) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    companion object {
        const val PATH = "/api/v1/payroll/contribution-payments"
        private const val KIND = "kind"
        private const val MONTH = "month"
        private const val BANK_ACCOUNT_ID = "bankAccountId"
        private const val DATE = "date"
        private const val REASON = "reason"
        private const val MAX_CHOICE = 20
        private const val MAX_VOID_REASON = 500
        private val MONTH_FORMAT = Regex("^[0-9]{4}-(0[1-9]|1[0-2])$")

        /** `YYYY-MM`, strictly. */
        fun month(text: String): YearMonth? =
            if (!MONTH_FORMAT.matches(text)) {
                null
            } else {
                try {
                    YearMonth.parse(text)
                } catch (_: DateTimeParseException) {
                    null
                }
            }
    }
}
