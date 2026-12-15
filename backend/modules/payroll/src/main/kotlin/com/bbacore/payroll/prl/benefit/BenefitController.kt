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
 * UC-PRL-060..063 and UC-PRL-073: an employee's benefit accounts and their openings (BR-PRL-048, BR-PRL-049). The account and the
 * recording take the labour file's id; the decisions take the opening's.
 */
@RestController
@RequestMapping(PATH)
@Tag(name = "PRL")
internal class BenefitController(
    private val accounts: BenefitAccountService,
    private val openings: BenefitOpeningService,
    private val idempotency: Idempotency,
) {
    private val listSpec =
        ListSpec(
            sortable = setOf("createdAt", "amount", "employeeCode"),
            defaultSort = listOf(SortKey("createdAt", descending = false)),
            filters = setOf(STATUS, EMPLOYEE_ID),
        )

    // ---- UC-PRL-060 ---------------------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.READ)
    @GetMapping("/employees/{id}/benefits")
    @Operation(operationId = "getEmployeeBenefits", summary = "UC-PRL-060: An employee's benefit accounts by benefit and cycle, at a date")
    @Parameter(
        name = "date",
        `in` = ParameterIn.QUERY,
        description = "The date of the figures, default today; not after today plus one year",
        schema = Schema(type = "string", format = "date"),
    )
    fun benefits(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        request: HttpServletRequest,
    ): BenefitsResponse {
        val fileId = BenefitControllerSupport.uuid(id)
        val parameters = request.parameterMap
        parameters.keys
            .sorted()
            .firstOrNull { it != DATE }
            ?.let { throw BenefitControllerSupport.invalid(it) }
        val date = BenefitControllerSupport.optionalDate(parameters[DATE]?.toList() ?: emptyList(), DATE)
        return accounts.read(fileId, date)
    }

    // ---- UC-PRL-061 ---------------------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.EMPLOYEE)
    @PostMapping("/employees/{id}/benefit-openings")
    @Operation(
        operationId = "recordBenefitOpening",
        summary = "UC-PRL-061: Record an opening balance",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The opening, PENDIENTE",
                headers = [Header(name = HttpHeaders.ETAG, schema = Schema(type = "string"))],
                content = [Content(schema = Schema(implementation = BenefitOpeningResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = BenefitOpeningRequest::class))])
    fun record(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val fileId = BenefitControllerSupport.uuid(id)
        val input = readOpening(body)
        return idempotency
            .run(key, "POST", "$PATH/employees/$fileId/benefit-openings", body, session.userId) {
                val created = openings.record(fileId, input, session)
                Created(201, mapOf(HttpHeaders.ETAG to IfMatch.etag(created.version)), created)
            }.toResponseEntity()
    }

    // ---- UC-PRL-062, UC-PRL-063 ---------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.CHANGE_APPROVE)
    @PostMapping("/benefit-openings/{id}/approve")
    @Operation(
        operationId = "approveBenefitOpening",
        summary = "UC-PRL-062: Approve an opening",
        responses = [
            ApiResponse(
                responseCode = "200",
                headers = [Header(name = HttpHeaders.ETAG, schema = Schema(type = "string"))],
                content = [Content(schema = Schema(implementation = BenefitOpeningResponse::class))],
            ),
        ],
    )
    fun approve(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<BenefitOpeningResponse> {
        val openingId = BenefitControllerSupport.uuid(id)
        val version = IfMatch.parse(ifMatch)
        return answer(openings.approve(openingId, version, session))
    }

    @RequiresPermission(PrlPermissions.CHANGE_APPROVE)
    @PostMapping("/benefit-openings/{id}/reject")
    @Operation(
        operationId = "rejectBenefitOpening",
        summary = "UC-PRL-063: Reject an opening with a reason",
        responses = [
            ApiResponse(
                responseCode = "200",
                headers = [Header(name = HttpHeaders.ETAG, schema = Schema(type = "string"))],
                content = [Content(schema = Schema(implementation = BenefitOpeningResponse::class))],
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
    ): ResponseEntity<BenefitOpeningResponse> {
        val openingId = BenefitControllerSupport.uuid(id)
        val version = IfMatch.parse(ifMatch)
        val reason = BenefitControllerSupport.reason(body)
        return answer(openings.reject(openingId, version, reason, session))
    }

    // ---- UC-PRL-073 ---------------------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.READ)
    @GetMapping("/benefit-openings")
    @Operation(operationId = "listBenefitOpenings", summary = "UC-PRL-073: List the opening balances (the pending ones to decide)")
    @Parameter(name = STATUS, `in` = ParameterIn.QUERY, array = ArraySchema(schema = Schema(implementation = OpeningStatus::class)))
    @Parameter(name = EMPLOYEE_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(name = "page", `in` = ParameterIn.QUERY, schema = Schema(type = "integer", minimum = "1", defaultValue = "1"))
    @Parameter(
        name = "size",
        `in` = ParameterIn.QUERY,
        schema = Schema(type = "integer", minimum = "1", maximum = "200", defaultValue = "50"),
    )
    @Parameter(
        name = "sort",
        `in` = ParameterIn.QUERY,
        description = "`createdAt`, `amount` or `employeeCode`, `-` for descending; default `createdAt`, then id",
        schema = Schema(type = "string"),
    )
    fun list(request: HttpServletRequest): BenefitOpeningListResponse {
        val parsed = listSpec.parse(request.parameterMap)
        val statuses = parsed.filter(STATUS)
        BenefitControllerSupport.allowed(statuses, OpeningStatus.entries.map { it.name }, STATUS)
        val employee = BenefitControllerSupport.optionalUuid(parsed.filter(EMPLOYEE_ID), EMPLOYEE_ID)
        return openings.list(parsed, BenefitOpeningFilter(statuses, employee))
    }

    // ---- reading ------------------------------------------------------------------------------------------------------------

    /** UC-PRL-061 E3: the shape of each field, every error at once; what needs the file's hire date is the service's. */
    private fun readOpening(body: JsonNode?): BenefitOpeningInput {
        val fields = JsonBody.of(body, BENEFIT, CYCLE_START, AMOUNT, DAYS, REFERENCE)
        val node = checkNotNull(body)
        val extra = mutableListOf<FieldError>()
        val benefitText = fields.string(BENEFIT, required = true, maxLength = MAX_CHOICE)
        val benefit = BenefitKind.entries.firstOrNull { it.name == benefitText }
        if (benefitText != null && benefit == null) {
            extra += FieldError(BENEFIT, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to BenefitKind.entries.map { it.name }))
        }
        val cycleStart = fields.date(CYCLE_START)
        val amount = fields.integer(AMOUNT, 0, MAX_OPENING)
        val days = if (node.get(DAYS)?.isNull ?: true) null else fields.integer(DAYS, 0, MAX_DAYS)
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
        return BenefitOpeningInput(checkNotNull(benefit), checkNotNull(cycleStart), checkNotNull(amount), days, checkNotNull(reference))
    }

    private fun answer(opening: BenefitOpeningResponse): ResponseEntity<BenefitOpeningResponse> =
        ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(opening.version)).body(opening)

    companion object {
        private const val STATUS = "status"
        private const val EMPLOYEE_ID = "employeeId"
        private const val DATE = "date"
        private const val BENEFIT = "benefit"
        private const val CYCLE_START = "cycleStart"
        private const val AMOUNT = "amount"
        private const val DAYS = "days"
        private const val REFERENCE = "reference"
        private const val MAX_OPENING = 1_000_000_000L
        private const val MAX_DAYS = 1_000_000L
    }
}
