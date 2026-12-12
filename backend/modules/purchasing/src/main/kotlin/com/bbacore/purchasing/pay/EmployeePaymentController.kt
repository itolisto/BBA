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
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.time.Clock
import java.time.LocalDate
import java.util.UUID
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

private const val EMPLOYEE_ADVANCES = "/api/v1/employee-advances"
private const val EMPLOYEE_PAYMENTS = "/api/v1/employee-payments"
private const val MAX_TEXT = 500
private const val MAX_PURPOSE = 500
private const val MAX_REFERENCE = 40
private const val MAX_METHOD = 20
private const val MAX_ADVANCES = 20
private const val MAX_AMOUNT = 1_000_000_000_000L
private val MIN_DATE: LocalDate = LocalDate.of(2026, 1, 1)

private fun uuidOf(text: String): UUID = JsonBody.parseUuid(text) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

private fun reasonOf(body: JsonNode?): String {
    val fields = JsonBody.of(body, "reason")
    val reason = fields.string("reason", required = true, maxLength = MAX_TEXT, trim = true)
    fields.validate()
    return checkNotNull(reason)
}

/** UC-PAY-029 as revised by slice 14c-2: the advances to employees (BR-PAY-044). */
@RestController
@Tag(name = "PAY")
internal class EmployeeAdvanceController(
    private val advances: AdvanceService,
    private val idempotency: Idempotency,
    private val clock: Clock,
) {
    @RequiresPermission(PayPermissions.ADVANCE_CREATE)
    @PostMapping(EMPLOYEE_ADVANCES)
    @Operation(operationId = "createEmployeeAdvance", summary = "UC-PAY-047: Record an advance to an employee, waiting for its payment")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = EmployeeAdvanceRequest::class))])
    fun create(
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val fields = JsonBody.of(body, "employeeId", "branchId", "advanceDate", "amount", "purpose")
        val extra = mutableListOf<FieldError>()
        val today = BusinessDate.today(clock)
        val employee = fields.uuid("employeeId")
        val branch = fields.uuid("branchId")
        val date =
            fields.date("advanceDate")?.also {
                if (it.isAfter(today)) extra += FieldError("advanceDate", FieldErrorCode.OUT_OF_RANGE, mapOf("max" to today.toString()))
                if (it.isBefore(MIN_DATE)) {
                    extra +=
                        FieldError("advanceDate", FieldErrorCode.OUT_OF_RANGE, mapOf("min" to MIN_DATE.toString()))
                }
            }
        val amount = fields.integer("amount", 1, MAX_AMOUNT)
        val purpose = fields.string("purpose", required = true, maxLength = MAX_PURPOSE, trim = true, singleLine = true)
        try {
            fields.validate()
        } catch (refused: ApiException) {
            throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = refused.fieldErrors + extra)
        }
        if (extra.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = extra)
        val command =
            EmployeeAdvanceCommand(
                checkNotNull(employee),
                checkNotNull(branch),
                checkNotNull(date),
                checkNotNull(amount),
                checkNotNull(purpose),
            )
        return idempotency
            .run(key, "POST", EMPLOYEE_ADVANCES, body, session.userId) {
                val created = advances.createForEmployee(command, session)
                Created(
                    201,
                    mapOf(HttpHeaders.LOCATION to "$EMPLOYEE_ADVANCES/${created.id}", HttpHeaders.ETAG to IfMatch.etag(created.version)),
                    created,
                )
            }.toResponseEntity()
    }

    @RequiresPermission(PayPermissions.ADVANCE_READ)
    @GetMapping("$EMPLOYEE_ADVANCES/{id}")
    @Operation(operationId = "getEmployeeAdvance", summary = "UC-PAY-048: See an employee advance with its balance")
    fun get(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
    ): ResponseEntity<EmployeeAdvanceResponse> {
        val advance = advances.getEmployeeAdvance(uuidOf(id))
        return ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(advance.version)).body(advance)
    }
}

/** UC-PAY-006..011 as revised by slice 14c-2: the payments to employees (BR-PAY-044), served apart from the suppliers'. */
@RestController
@Tag(name = "PAY")
internal class EmployeePaymentController(
    private val payments: EmployeePaymentService,
    private val idempotency: Idempotency,
    private val clock: Clock,
) {
    @RequiresPermission(PayPermissions.PAYMENT_READ)
    @GetMapping("$EMPLOYEE_PAYMENTS/{id}")
    @Operation(operationId = "getEmployeePayment", summary = "UC-PAY-061: See a payment to an employee")
    fun get(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
    ): ResponseEntity<EmployeePaymentResponse> = answer(payments.get(uuidOf(id)))

    @RequiresPermission(PayPermissions.PAYMENT_PREPARE)
    @PostMapping(EMPLOYEE_PAYMENTS)
    @Operation(
        operationId = "prepareEmployeePayment",
        summary = "UC-PAY-060: Prepare a payment of employee advances, for another person to approve",
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = EmployeePaymentRequest::class))])
    fun prepare(
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val command = parse(body)
        return idempotency
            .run(key, "POST", EMPLOYEE_PAYMENTS, body, session.userId) {
                val created = payments.prepare(command, session)
                Created(
                    201,
                    mapOf(HttpHeaders.LOCATION to "$EMPLOYEE_PAYMENTS/${created.id}", HttpHeaders.ETAG to IfMatch.etag(created.version)),
                    created,
                )
            }.toResponseEntity()
    }

    @RequiresPermission(PayPermissions.PAYMENT_APPROVE)
    @PostMapping("$EMPLOYEE_PAYMENTS/{id}/approve")
    @Operation(operationId = "approveEmployeePayment", summary = "UC-PAY-062: Approve a payment to an employee, which posts its entry")
    fun approve(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The version the client read, quoted: `\"1\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<EmployeePaymentResponse> {
        val paymentId = uuidOf(id)
        return answer(payments.approve(paymentId, IfMatch.parse(ifMatch), session))
    }

    @RequiresPermission(PayPermissions.PAYMENT_APPROVE)
    @PostMapping("$EMPLOYEE_PAYMENTS/{id}/reject")
    @Operation(operationId = "rejectEmployeePayment", summary = "UC-PAY-063: Reject a payment to an employee")
    fun reject(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The version the client read, quoted: `\"1\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<EmployeePaymentResponse> {
        val paymentId = uuidOf(id)
        val reason = reasonOf(body)
        return answer(payments.reject(paymentId, IfMatch.parse(ifMatch), reason, session))
    }

    @RequiresPermission(PayPermissions.PAYMENT_VOID)
    @PostMapping("$EMPLOYEE_PAYMENTS/{id}/void")
    @Operation(operationId = "voidEmployeePayment", summary = "UC-PAY-064: Void a payment to an employee, not one the caller prepared")
    fun void(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The version the client read, quoted: `\"1\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<EmployeePaymentResponse> {
        val paymentId = uuidOf(id)
        val reason = reasonOf(body)
        return answer(payments.void(paymentId, IfMatch.parse(ifMatch), reason, session))
    }

    private fun parse(body: JsonNode?): EmployeePaymentCommand {
        val fields = JsonBody.of(body, "employeeId", "bankAccountId", "method", "reference", "paymentDate", "advanceIds", "funds", "notes")
        val extra = mutableListOf<FieldError>()
        val today = BusinessDate.today(clock)
        val employee = fields.uuid("employeeId")
        val bank = fields.uuid("bankAccountId")
        val method =
            fields.string("method", required = true, maxLength = MAX_METHOD)?.let { value ->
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
                maxLength = MAX_REFERENCE,
                trim = true,
                singleLine = true,
            )
        if (method == PaymentMethod.CHEQUE && reference != null && !SupplierPaymentService.CHEQUE_NUMBER.matches(reference)) {
            extra += FieldError("reference", FieldErrorCode.INVALID_FORMAT)
        }
        val date =
            fields.date("paymentDate")?.also {
                if (it.isAfter(today)) extra += FieldError("paymentDate", FieldErrorCode.OUT_OF_RANGE, mapOf("max" to today.toString()))
                if (it.isBefore(MIN_DATE)) {
                    extra +=
                        FieldError("paymentDate", FieldErrorCode.OUT_OF_RANGE, mapOf("min" to MIN_DATE.toString()))
                }
            }
        val notes = fields.string("notes", required = false, maxLength = MAX_TEXT, trim = true)
        // 0 to 20 advances, each a UUID, none twice; 0 to 20 funds, each a UUID with an amount, none twice; at least one line in all.
        val raw = body?.get("advanceIds")
        val advanceIds = mutableListOf<UUID>()
        if (raw == null || raw.isNull) {
            // none
        } else if (!raw.isArray || raw.size() > MAX_ADVANCES) {
            extra += FieldError("advanceIds", FieldErrorCode.OUT_OF_RANGE, mapOf("min" to 0, "max" to MAX_ADVANCES))
        } else {
            raw.forEachIndexed { index, item ->
                val id = if (item.isString) JsonBody.parseUuid(item.asString()) else null
                if (id == null) {
                    extra += FieldError("advanceIds[$index]", FieldErrorCode.INVALID_FORMAT)
                } else if (id in advanceIds) {
                    extra += FieldError("advanceIds[$index]", FieldErrorCode.NOT_UNIQUE)
                } else {
                    advanceIds += id
                }
            }
        }
        val rawFunds = body?.get("funds")
        val funds = mutableListOf<EmployeePaymentCommand.Fund>()
        if (rawFunds != null && !rawFunds.isNull) {
            fields.objects("funds", MAX_ADVANCES, "fundId", "amount")?.forEach { line ->
                val fundId = line.uuid("fundId")
                val amount = line.integer("amount", 1, MAX_AMOUNT)
                if (fundId != null && amount != null) funds += EmployeePaymentCommand.Fund(fundId, amount)
            }
            if (funds.map { it.fundId }.toSet().size != funds.size) extra += FieldError("funds", FieldErrorCode.NOT_UNIQUE)
        }
        val hasFunds = rawFunds != null && rawFunds.isArray && rawFunds.size() > 0
        if (advanceIds.isEmpty() && !hasFunds) extra += FieldError("advanceIds", FieldErrorCode.REQUIRED)
        try {
            fields.validate()
        } catch (refused: ApiException) {
            throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = refused.fieldErrors + extra)
        }
        if (extra.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = extra)
        return EmployeePaymentCommand(
            checkNotNull(employee),
            checkNotNull(bank),
            checkNotNull(method),
            reference,
            checkNotNull(date),
            advanceIds,
            funds,
            notes?.takeIf { it.isNotEmpty() },
        )
    }

    private fun answer(payment: EmployeePaymentResponse): ResponseEntity<EmployeePaymentResponse> =
        ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(payment.version)).body(payment)
}
