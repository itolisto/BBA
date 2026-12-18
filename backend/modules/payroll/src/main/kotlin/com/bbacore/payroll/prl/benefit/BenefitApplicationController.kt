package com.bbacore.payroll.prl.benefit

import com.bbacore.kernel.SortKey
import com.bbacore.payroll.prl.PrlPermissions
import com.bbacore.payroll.prl.benefit.BenefitControllerSupport.IF_MATCH_TEXT
import com.bbacore.payroll.prl.benefit.BenefitControllerSupport.MAX_CHOICE
import com.bbacore.payroll.prl.benefit.BenefitControllerSupport.MAX_REFERENCE
import com.bbacore.payroll.prl.benefit.BenefitControllerSupport.MIN_REFERENCE
import com.bbacore.payroll.prl.benefit.BenefitControllerSupport.PATH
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
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

/**
 * UC-PRL-067..072: the cash applications of aguinaldo, Bono 14 and severance (BR-PRL-050). A request takes the labour file's id; the
 * decisions, the payment and the void take the application's.
 */
@RestController
@RequestMapping(PATH)
@Tag(name = "PRL")
internal class BenefitApplicationController(
    private val applications: BenefitApplicationService,
    private val idempotency: Idempotency,
) {
    private val listSpec =
        ListSpec(
            sortable = setOf("createdAt", "date", "amount", "employeeCode"),
            defaultSort = listOf(SortKey("createdAt", descending = true)),
            filters = setOf(STATUS, BENEFIT, EMPLOYEE_ID, DATE_FROM, DATE_TO),
        )

    // ---- UC-PRL-067 ---------------------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.EMPLOYEE)
    @PostMapping("/employees/{id}/benefit-applications")
    @Operation(
        operationId = "requestBenefitApplication",
        summary = "UC-PRL-067: Request a cash application against the cycle's balance",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The application, PENDIENTE",
                headers = [Header(name = HttpHeaders.ETAG, schema = Schema(type = "string"))],
                content = [Content(schema = Schema(implementation = BenefitApplicationResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = BenefitApplicationRequest::class))])
    fun request(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val fileId = BenefitControllerSupport.uuid(id)
        val input = readRequest(body)
        return idempotency
            .run(key, "POST", "$PATH/employees/$fileId/benefit-applications", body, session.userId) {
                val created = applications.request(fileId, input, session)
                Created(201, mapOf(HttpHeaders.ETAG to IfMatch.etag(created.version)), created)
            }.toResponseEntity()
    }

    // ---- UC-PRL-068 ---------------------------------------------------------------------------------------------------------

    @AuthenticatedOnly
    @GetMapping("/benefit-applications")
    @Operation(operationId = "listBenefitApplications", summary = "UC-PRL-068: List applications (payroll.read or payroll.pay)")
    @Parameter(name = STATUS, `in` = ParameterIn.QUERY, array = ArraySchema(schema = Schema(implementation = ApplicationStatus::class)))
    @Parameter(name = BENEFIT, `in` = ParameterIn.QUERY, array = ArraySchema(schema = Schema(implementation = BenefitKind::class)))
    @Parameter(name = EMPLOYEE_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(name = DATE_FROM, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "date"))
    @Parameter(name = DATE_TO, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "date"))
    @Parameter(name = "page", `in` = ParameterIn.QUERY, schema = Schema(type = "integer", minimum = "1", defaultValue = "1"))
    @Parameter(
        name = "size",
        `in` = ParameterIn.QUERY,
        schema = Schema(type = "integer", minimum = "1", maximum = "200", defaultValue = "50"),
    )
    @Parameter(
        name = "sort",
        `in` = ParameterIn.QUERY,
        description = "`createdAt`, `date`, `amount` or `employeeCode`, `-` for descending; default `-createdAt`, then `-id`",
        schema = Schema(type = "string"),
    )
    fun list(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): BenefitApplicationListResponse {
        val parsed = listSpec.parse(request.parameterMap)
        val statuses = parsed.filter(STATUS)
        val benefits = parsed.filter(BENEFIT)
        BenefitControllerSupport.allowed(statuses, ApplicationStatus.entries.map { it.name }, STATUS)
        BenefitControllerSupport.allowed(benefits, BenefitKind.entries.filter { it.cashApplicable }.map { it.name }, BENEFIT)
        val filter =
            BenefitApplicationFilter(
                statuses,
                benefits,
                BenefitControllerSupport.optionalUuid(parsed.filter(EMPLOYEE_ID), EMPLOYEE_ID),
                BenefitControllerSupport.optionalDate(parsed.filter(DATE_FROM), DATE_FROM),
                BenefitControllerSupport.optionalDate(parsed.filter(DATE_TO), DATE_TO),
            )
        return applications.list(parsed, filter, session)
    }

    // ---- UC-PRL-069, UC-PRL-070 ---------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.CHANGE_APPROVE)
    @PostMapping("/benefit-applications/{id}/approve")
    @Operation(
        operationId = "approveBenefitApplication",
        summary = "UC-PRL-069: Approve an application (balance checked again)",
        responses = [
            ApiResponse(
                responseCode = "200",
                headers = [Header(name = HttpHeaders.ETAG, schema = Schema(type = "string"))],
                content = [Content(schema = Schema(implementation = BenefitApplicationResponse::class))],
            ),
        ],
    )
    fun approve(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<BenefitApplicationResponse> {
        val applicationId = BenefitControllerSupport.uuid(id)
        val version = IfMatch.parse(ifMatch)
        return answer(applications.approve(applicationId, version, session))
    }

    @RequiresPermission(PrlPermissions.CHANGE_APPROVE)
    @PostMapping("/benefit-applications/{id}/reject")
    @Operation(
        operationId = "rejectBenefitApplication",
        summary = "UC-PRL-070: Reject an application with a reason",
        responses = [
            ApiResponse(
                responseCode = "200",
                headers = [Header(name = HttpHeaders.ETAG, schema = Schema(type = "string"))],
                content = [Content(schema = Schema(implementation = BenefitApplicationResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = BenefitReasonRequest::class))])
    fun reject(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<BenefitApplicationResponse> {
        val applicationId = BenefitControllerSupport.uuid(id)
        val version = IfMatch.parse(ifMatch)
        val reason = BenefitControllerSupport.reason(body)
        return answer(applications.reject(applicationId, version, reason, session))
    }

    // ---- UC-PRL-071 ---------------------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.PAY)
    @PostMapping("/benefit-applications/{id}/payment")
    @Operation(
        operationId = "payBenefitApplication",
        summary = "UC-PRL-071: Pay an application from a bank account, posting EG",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The application, PAGADA, with its entry",
                headers = [Header(name = HttpHeaders.ETAG, schema = Schema(type = "string"))],
                content = [Content(schema = Schema(implementation = BenefitApplicationResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = BenefitPaymentRequest::class))])
    fun pay(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val applicationId = BenefitControllerSupport.uuid(id)
        val input = readPayment(body)
        return idempotency
            .run(key, "POST", "$PATH/benefit-applications/$applicationId/payment", body, session.userId) {
                val paid = applications.pay(applicationId, input, session)
                Created(201, mapOf(HttpHeaders.ETAG to IfMatch.etag(paid.version)), paid)
            }.toResponseEntity()
    }

    // ---- UC-PRL-072 ---------------------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.VOID)
    @PostMapping("/benefit-applications/{id}/void")
    @Operation(
        operationId = "voidBenefitApplication",
        summary = "UC-PRL-072: Void a paid application",
        responses = [
            ApiResponse(
                responseCode = "200",
                headers = [Header(name = HttpHeaders.ETAG, schema = Schema(type = "string"))],
                content = [Content(schema = Schema(implementation = BenefitApplicationResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = BenefitReasonRequest::class))])
    fun void(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<BenefitApplicationResponse> {
        val applicationId = BenefitControllerSupport.uuid(id)
        val version = IfMatch.parse(ifMatch)
        val reason = BenefitControllerSupport.reason(body)
        return answer(applications.void(applicationId, version, reason, session))
    }

    // ---- reading ------------------------------------------------------------------------------------------------------------

    /** UC-PRL-067 E3: the shape of each field, every error at once; vacation has no cash application. */
    private fun readRequest(body: JsonNode?): BenefitApplicationInput {
        val fields = JsonBody.of(body, BENEFIT, AMOUNT, DATE, REFERENCE)
        val extra = mutableListOf<FieldError>()
        val benefitText = fields.string(BENEFIT, required = true, maxLength = MAX_CHOICE)
        val benefit = BenefitKind.entries.firstOrNull { it.name == benefitText && it.cashApplicable }
        if (benefitText != null && benefit == null) {
            val allowed = BenefitKind.entries.filter { it.cashApplicable }.map { it.name }
            extra += FieldError(BENEFIT, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to allowed))
        }
        val amount = fields.integer(AMOUNT, 1, MAX_AMOUNT)
        val date = fields.date(DATE)
        val reference =
            fields.string(REFERENCE, required = true, maxLength = MAX_REFERENCE, trim = true, singleLine = true, minLength = MIN_REFERENCE)
        val errors =
            try {
                fields.validate()
                extra
            } catch (refused: ApiException) {
                refused.fieldErrors + extra
            }
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
        return BenefitApplicationInput(checkNotNull(benefit), checkNotNull(amount), checkNotNull(date), checkNotNull(reference))
    }

    /** UC-PRL-071 E5: the shape of each field and the voucher against its method; the bank account and the dates are the service's. */
    private fun readPayment(body: JsonNode?): BenefitPaymentInput {
        val fields = JsonBody.of(body, BANK_ACCOUNT, DATE, METHOD, REFERENCE)
        val extra = mutableListOf<FieldError>()
        val bank = fields.uuid(BANK_ACCOUNT)
        val date = fields.date(DATE)
        val methodText = fields.string(METHOD, required = true, maxLength = MAX_CHOICE)
        val method = VoucherMethod.entries.firstOrNull { it.name == methodText }
        if (methodText != null && method == null) {
            extra += FieldError(METHOD, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to VoucherMethod.entries.map { it.name }))
        }
        val reference =
            when (method) {
                VoucherMethod.CHEQUE ->
                    fields.string(REFERENCE, required = true, maxLength = MAX_CHEQUE, trim = true, singleLine = true, pattern = DIGITS)
                else ->
                    fields.string(
                        REFERENCE,
                        required = true,
                        maxLength = MAX_TRANSFER,
                        trim = true,
                        singleLine = true,
                        minLength = MIN_REFERENCE,
                    )
            }
        val errors =
            try {
                fields.validate()
                extra
            } catch (refused: ApiException) {
                refused.fieldErrors + extra
            }
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
        return BenefitPaymentInput(checkNotNull(bank), checkNotNull(date), checkNotNull(method), checkNotNull(reference))
    }

    private fun answer(application: BenefitApplicationResponse): ResponseEntity<BenefitApplicationResponse> =
        ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(application.version)).body(application)

    companion object {
        private const val STATUS = "status"
        private const val BENEFIT = "benefit"
        private const val EMPLOYEE_ID = "employeeId"
        private const val DATE_FROM = "dateFrom"
        private const val DATE_TO = "dateTo"
        private const val AMOUNT = "amount"
        private const val DATE = "date"
        private const val REFERENCE = "reference"
        private const val BANK_ACCOUNT = "bankAccountId"
        private const val METHOD = "method"
        private const val MAX_AMOUNT = 1_000_000_000L
        private const val MAX_CHEQUE = 20
        private const val MAX_TRANSFER = 40
        private val DIGITS = Regex("^[0-9]+$")
    }
}
