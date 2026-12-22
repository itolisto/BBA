package com.bbacore.purchasing.pay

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
import com.bbacore.platform.api.time.BusinessDate
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.enums.ParameterIn
import io.swagger.v3.oas.annotations.headers.Header
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.time.Clock
import java.time.LocalDate
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

private const val SALARY_ADVANCES = "/api/v1/salary-advances"
private const val MAX_PURPOSE_SALARY = 500
private const val MAX_REFERENCE_SALARY = 40
private const val MAX_AMOUNT_SALARY = 1_000_000_000_000L
private const val DEFAULT_PURPOSE = "Anticipo extraordinario de sueldo"
private const val MAX_DISCOUNT_DAYS = 365L
private val MIN_ADVANCE_DATE: LocalDate = LocalDate.of(2026, 1, 1)
private val DATE_PARAM = Regex("^\\d{4}-\\d{2}-\\d{2}$")

/** UC-PAY-071, UC-PAY-073 (BR-PAY-053): the extraordinary salary advance, prepared in one step with its payment. */
@RestController
@Tag(name = "PAY")
internal class SalaryAdvanceController(
    private val salary: SalaryAdvanceService,
    private val payments: EmployeePaymentService,
    private val idempotency: Idempotency,
    private val clock: Clock,
) {
    @RequiresPermission(PayPermissions.PAYMENT_PREPARE)
    @GetMapping("$SALARY_ADVANCES/eligible-employees")
    @Operation(
        operationId = "listSalaryAdvanceEmployees",
        summary = "UC-PAY-073: The employees who may receive a salary advance on a date",
    )
    @Parameter(
        name = "date",
        `in` = ParameterIn.QUERY,
        description = "`YYYY-MM-DD`, not after today; default today",
        schema = Schema(type = "string", format = "date"),
    )
    fun eligible(request: HttpServletRequest): SalaryAdvanceEmployeesResponse {
        val today = BusinessDate.today(clock)
        val values = request.parameterMap["date"].orEmpty()
        if (values.size > 1) throw invalidDate()
        val date =
            values.firstOrNull()?.let {
                if (!DATE_PARAM.matches(it)) throw invalidDate()
                runCatching { LocalDate.parse(it) }.getOrNull() ?: throw invalidDate()
            } ?: today
        if (date.isAfter(today)) throw invalidDate()
        return salary.eligibleEmployees(date)
    }

    @RequiresPermission(PayPermissions.PAYMENT_PREPARE)
    @PostMapping(SALARY_ADVANCES)
    @Operation(
        operationId = "prepareSalaryAdvance",
        summary = "UC-PAY-071: Prepare an extraordinary salary advance and its payment, for another person to approve",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The payment of the advance, waiting for its approval",
                headers = [
                    Header(name = HttpHeaders.LOCATION, schema = Schema(type = "string")),
                    Header(name = HttpHeaders.ETAG, schema = Schema(type = "string")),
                ],
                content = [Content(schema = Schema(implementation = EmployeePaymentResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = SalaryAdvanceRequest::class))])
    fun prepare(
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val command = parse(body)
        return idempotency
            .run(key, "POST", SALARY_ADVANCES, body, session.userId) {
                val created = payments.get(salary.prepare(command, session), session)
                Created(
                    201,
                    mapOf(
                        HttpHeaders.LOCATION to "/api/v1/employee-payments/${created.id}",
                        HttpHeaders.ETAG to IfMatch.etag(created.version),
                    ),
                    created,
                )
            }.toResponseEntity()
    }

    private fun invalidDate() = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to "date"))

    private fun parse(body: JsonNode?): SalaryAdvanceCommand {
        val fields =
            JsonBody.of(
                body,
                "employeeId",
                "branchId",
                "bankAccountId",
                "method",
                "reference",
                "advanceDate",
                "discountDate",
                "amount",
                "purpose",
            )
        val extra = mutableListOf<FieldError>()
        val today = BusinessDate.today(clock)
        val employee = fields.uuid("employeeId")
        val branch = fields.uuid("branchId")
        val bank = fields.uuid("bankAccountId")
        val method =
            fields.string("method", required = true, maxLength = 20)?.let { value ->
                EmployeePaymentService.ALLOWED_METHODS.firstOrNull { it.name == value }
                    ?: null.also {
                        extra +=
                            FieldError(
                                "method",
                                FieldErrorCode.NOT_ALLOWED_VALUE,
                                mapOf("allowed" to EmployeePaymentService.ALLOWED_METHODS.map { m -> m.name }),
                            )
                    }
            }
        val reference =
            fields.string(
                "reference",
                required = method == PaymentMethod.CHEQUE,
                maxLength = MAX_REFERENCE_SALARY,
                trim = true,
                singleLine = true,
            )
        if (method == PaymentMethod.CHEQUE && reference != null && !SupplierPaymentService.CHEQUE_NUMBER.matches(reference)) {
            extra += FieldError("reference", FieldErrorCode.INVALID_FORMAT)
        }
        val advanceDate =
            fields.date("advanceDate")?.also {
                if (it.isAfter(today)) extra += FieldError("advanceDate", FieldErrorCode.OUT_OF_RANGE, mapOf("max" to today.toString()))
                if (it.isBefore(MIN_ADVANCE_DATE)) {
                    extra += FieldError("advanceDate", FieldErrorCode.OUT_OF_RANGE, mapOf("min" to MIN_ADVANCE_DATE.toString()))
                }
            }
        val discountDate =
            fields.date("discountDate")?.also {
                if (advanceDate != null && it.isBefore(advanceDate)) {
                    extra += FieldError("discountDate", FieldErrorCode.OUT_OF_RANGE, mapOf("min" to advanceDate.toString()))
                }
                if (advanceDate != null && it.isAfter(advanceDate.plusDays(MAX_DISCOUNT_DAYS))) {
                    extra +=
                        FieldError(
                            "discountDate",
                            FieldErrorCode.OUT_OF_RANGE,
                            mapOf("max" to advanceDate.plusDays(MAX_DISCOUNT_DAYS).toString()),
                        )
                }
            }
        val amount = fields.integer("amount", 1, MAX_AMOUNT_SALARY)
        val purpose = fields.string("purpose", required = false, maxLength = MAX_PURPOSE_SALARY, trim = true, singleLine = true)
        try {
            fields.validate()
        } catch (refused: ApiException) {
            throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = refused.fieldErrors + extra)
        }
        if (extra.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = extra)
        return SalaryAdvanceCommand(
            checkNotNull(employee),
            checkNotNull(branch),
            checkNotNull(bank),
            checkNotNull(method),
            reference,
            checkNotNull(advanceDate),
            checkNotNull(discountDate),
            checkNotNull(amount),
            purpose?.takeIf { it.isNotEmpty() } ?: DEFAULT_PURPOSE,
        )
    }
}
