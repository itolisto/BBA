package com.bbacore.payroll.prl

import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.export.Csv
import com.bbacore.platform.api.http.IfMatch
import com.bbacore.platform.api.idempotency.Created
import com.bbacore.platform.api.idempotency.Idempotency
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.enums.ParameterIn
import io.swagger.v3.oas.annotations.headers.Header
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
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.util.UUID
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

/** UC-PRL-026..029: the payment of a payroll run, its bank file, its payslips and its void (BR-PRL-033). */
@RestController
@RequestMapping(PayrollRunController.PATH)
@Tag(name = "PRL")
internal class PayrollPaymentController(
    private val payments: PayrollPaymentService,
    private val idempotency: Idempotency,
) {
    // ---- UC-PRL-026 ---------------------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.PAY)
    @PostMapping("/{id}/payment")
    @Operation(
        operationId = "payPayrollRun",
        summary = "UC-PRL-026: Pay a payment lot of an approved payroll run: one transfer and a cheque per employee paid by cheque",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The run, now paid, with its payment",
                headers = [
                    Header(name = HttpHeaders.LOCATION, schema = Schema(type = "string")),
                    Header(name = HttpHeaders.ETAG, schema = Schema(type = "string")),
                ],
                content = [Content(schema = Schema(implementation = PayrollRunResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = PayrollPaymentRequest::class))])
    fun pay(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val runId = uuid(id)
        val fields = JsonBody.of(body, BANK_ACCOUNT_ID, DATE, TRANSFER_REFERENCE, CHEQUES, LOT_ID)
        val bankAccountId = fields.uuid(BANK_ACCOUNT_ID)
        val lotId = fields.optionalUuid(LOT_ID)
        val date = fields.date(DATE)
        val reference =
            fields.string(
                TRANSFER_REFERENCE,
                required = false,
                maxLength = MAX_REFERENCE,
                trim = true,
                singleLine = true,
                minLength = MIN_REFERENCE,
            )
        // No `cheques` is none; a run with nobody paid by cheque takes none.
        val items = if (fields.has(CHEQUES)) fields.objects(CHEQUES, MAX_CHEQUES, EMPLOYEE_ID, NUMBER).orEmpty() else emptyList()
        val cheques =
            items.mapNotNull { item ->
                val employee = item.uuid(EMPLOYEE_ID)
                // The pattern, not the length, refuses 21 digits (`INVALID_FORMAT`).
                val number = item.string(NUMBER, required = true, maxLength = MAX_FIELD, trim = true, pattern = CHEQUE_NUMBER)
                if (employee == null || number == null) null else PayrollChequeRequest(employee, number)
            }
        fields.validate() // E3 of the body
        // E3: a number repeated in the payment, compared as the registry does (a cheque's digits without leading zeros, BR-PAY-016).
        val repeated =
            cheques.withIndex().filter { (index, cheque) ->
                cheques.take(index).any { it.number.trimStart('0') == cheque.number.trimStart('0') }
            }
        if (repeated.isNotEmpty()) {
            throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors = repeated.map { FieldError("$CHEQUES[${it.index}].$NUMBER", FieldErrorCode.NOT_UNIQUE) },
            )
        }
        return idempotency
            .run(key, "POST", "${PayrollRunController.PATH}/$runId/payment", body, session.userId) {
                val run =
                    payments.pay(
                        runId,
                        PayrollPaymentRequest(checkNotNull(bankAccountId), checkNotNull(date), reference, cheques, lotId),
                        session,
                    )
                Created(
                    201,
                    mapOf(HttpHeaders.ETAG to IfMatch.etag(run.version), HttpHeaders.LOCATION to "${PayrollRunController.PATH}/${run.id}"),
                    run,
                )
            }.toResponseEntity()
    }

    // ---- UC-PRL-027 ---------------------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.PAY)
    @GetMapping("/{id}/payment/bank-file")
    @Operation(
        operationId = "exportPayrollBankFile",
        summary = "UC-PRL-027: The payment's bank file, as CSV",
        responses = [
            ApiResponse(
                responseCode = "200",
                description = "One row per employee with a net above 0: account, account type, name, amount, reference",
                content = [Content(mediaType = Csv.MEDIA_TYPE_VALUE, schema = Schema(type = "string", format = "binary"))],
            ),
        ],
    )
    @Parameter(
        name = LOT_ID,
        `in` = ParameterIn.QUERY,
        description = "The payment lot whose file this is; required for a run with lots",
        schema = Schema(type = "string", format = "uuid"),
    )
    fun bankFile(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(hidden = true) @RequestParam(name = LOT_ID, required = false) lotId: String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<ByteArray> {
        val runId = uuid(id)
        return payments.bankFile(runId, lotParam(lotId), session).toResponse("planilla-$runId-banco.csv")
    }

    // ---- UC-PRL-028 ---------------------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.READ)
    @GetMapping("/{id}/payslips")
    @Operation(operationId = "getPayrollPayslips", summary = "UC-PRL-028: The payslips of a payroll run, to print and sign")
    @Parameter(
        name = EMPLOYEE_ID,
        `in` = ParameterIn.QUERY,
        description = "A labour file's id: only that employee's payslip",
        schema = Schema(type = "string", format = "uuid"),
    )
    @Parameter(
        name = LOT_ID,
        `in` = ParameterIn.QUERY,
        description = "A payment lot's id: only the payslips of its employees, once it is paid",
        schema = Schema(type = "string", format = "uuid"),
    )
    fun payslips(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(hidden = true) @RequestParam(name = EMPLOYEE_ID, required = false) employeeId: String?,
        @Parameter(hidden = true) @RequestParam(name = LOT_ID, required = false) lotId: String?,
    ): PayslipsResponse {
        val file =
            employeeId?.let {
                JsonBody.parseUuid(it) ?: throw ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to EMPLOYEE_ID))
            }
        return payments.payslips(uuid(id), file, lotParam(lotId))
    }

    // ---- UC-PRL-029 ---------------------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.VOID)
    @PostMapping("/{id}/payment/void")
    @Operation(operationId = "voidPayrollPayment", summary = "UC-PRL-029: Void a payroll run's payment")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = PayrollRunReasonRequest::class))])
    @Parameter(
        name = LOT_ID,
        `in` = ParameterIn.QUERY,
        description = "The payment lot whose payment is voided; required for a run with lots",
        schema = Schema(type = "string", format = "uuid"),
    )
    fun void(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(hidden = true) @RequestParam(name = LOT_ID, required = false) lotId: String?,
        @Parameter(description = "The run's version as the client read it, quoted: `\"3\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<PayrollRunResponse> {
        val runId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        val fields = JsonBody.of(body, REASON)
        val reason = fields.string(REASON, required = true, maxLength = MAX_VOID_REASON, trim = true, singleLine = true)
        fields.validate()
        val run = payments.void(runId, lotParam(lotId), version, checkNotNull(reason), session)
        return ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(run.version)).body(run)
    }

    private fun lotParam(text: String?): UUID? =
        text?.let { JsonBody.parseUuid(it) ?: throw ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to LOT_ID)) }

    /** A path id that is not a UUID names nothing of the company. */
    private fun uuid(text: String): UUID = JsonBody.parseUuid(text) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private companion object {
        const val BANK_ACCOUNT_ID = "bankAccountId"
        const val LOT_ID = "lotId"
        const val DATE = "date"
        const val TRANSFER_REFERENCE = "transferReference"
        const val CHEQUES = "cheques"
        const val REASON = "reason"
        const val EMPLOYEE_ID = "employeeId"
        const val NUMBER = "number"
        const val MAX_VOID_REASON = 500
        const val MIN_REFERENCE = 3
        const val MAX_REFERENCE = 40
        const val MAX_FIELD = 100
        const val MAX_CHEQUES = 500
        val CHEQUE_NUMBER = Regex("^[0-9]{1,20}$")
    }
}
