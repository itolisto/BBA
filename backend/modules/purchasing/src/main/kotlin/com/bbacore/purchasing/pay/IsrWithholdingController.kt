package com.bbacore.purchasing.pay

import com.bbacore.kernel.SortKey
import com.bbacore.platform.api.error.AccessErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.http.IfMatch
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.ListSpec
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.enums.ParameterIn
import io.swagger.v3.oas.annotations.media.ArraySchema
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.time.LocalDate
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

/** UC-PAY-016 and UC-PAY-017: the ISR withheld from suppliers and its SAT certificate. */
@RestController
@Tag(name = "PAY")
internal class IsrWithholdingController(
    private val withholdings: IsrWithholdingService,
) {
    // UC-PAY-016: offset paging, default `-withholdingDate` (then the id, descending).
    private val listSpec =
        ListSpec(
            sortable = setOf("withholdingDate", "dueDate", "amount"),
            defaultSort = listOf(SortKey("withholdingDate", descending = true)),
            filters = setOf(MONTH, SUPPLIER_ID, STATUS, OVERDUE, Q),
        )

    @RequiresPermission(PayPermissions.PAYMENT_READ)
    @GetMapping(PATH)
    @Operation(operationId = "listIsrWithholdings", summary = "UC-PAY-016: List the ISR withholdings and what is pending to SAT")
    @Parameter(
        name = MONTH,
        `in` = ParameterIn.QUERY,
        description = "The withholding's month, `YYYY-MM`",
        schema = Schema(type = "string", pattern = "^\\d{4}-\\d{2}$"),
    )
    @Parameter(name = SUPPLIER_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(name = STATUS, `in` = ParameterIn.QUERY, array = ArraySchema(schema = Schema(implementation = WithholdingStatus::class)))
    @Parameter(
        name = OVERDUE,
        `in` = ParameterIn.QUERY,
        description = "`true`: pending to SAT and past its due date; `false`: the rest",
        schema = Schema(type = "boolean"),
    )
    @Parameter(
        name = Q,
        `in` = ParameterIn.QUERY,
        description = "Part of the payment's number, the invoice's number or the certificate's number, any case",
        schema = Schema(type = "string", maxLength = MAX_Q),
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
        description = "`withholdingDate`, `dueDate`, `amount`, with `-` for descending",
        schema = Schema(type = "string"),
    )
    fun list(request: HttpServletRequest): IsrWithholdingList {
        val list = listSpec.parse(request.parameterMap)
        val month =
            single(list, MONTH)?.let {
                if (!MONTH_FORMAT.matches(it)) throw invalid(MONTH)
                runCatching { LocalDate.parse("$it-01") }.getOrNull() ?: throw invalid(MONTH)
            }
        val supplier = single(list, SUPPLIER_ID)?.let { JsonBody.parseUuid(it) ?: throw invalid(SUPPLIER_ID) }
        val statuses =
            list.filter(STATUS).map { value -> WithholdingStatus.entries.firstOrNull { it.name == value } ?: throw invalid(STATUS) }
        val overdue =
            single(list, OVERDUE)?.let {
                when (it) {
                    "true" -> true
                    "false" -> false
                    else -> throw invalid(OVERDUE)
                }
            }
        val q =
            single(list, Q)?.let {
                if (it.length > MAX_Q || JsonBody.hasControlCharacter(it)) throw invalid(Q)
                it.trim().ifEmpty { null }
            }
        return withholdings.list(list, IsrWithholdingFilter(month, supplier, statuses, overdue, q))
    }

    @RequiresPermission(PayPermissions.ISR_WITHHOLDING_UPDATE)
    @PatchMapping("$PATH/{id}")
    @Operation(
        operationId = "updateIsrWithholdingCertificate",
        summary = "UC-PAY-017: Record, change or clear the SAT certificate of a withholding",
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = IsrCertificateRequest::class))])
    fun certificate(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The version the client read, quoted: `\"1\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<IsrWithholdingResponse> {
        // E1 before the body: an invalid one answers 403 too. The annotation is the endpoint's own code; `payment.read` is the use
        // case's second precondition (the answer shows the payment's number), the service checks the first again under its transaction.
        if (PayPermissions.PAYMENT_READ !in session.permissions) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to PayPermissions.PAYMENT_READ))
        }
        val withholdingId = JsonBody.parseUuid(id) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        val (number, date) = parseCertificate(body)
        val version = IfMatch.parse(ifMatch)
        val answer = withholdings.certificate(withholdingId, version, number, date, session)
        return ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(answer.version)).body(answer)
    }

    /** UC-PAY-017 E2: both fields given, or both null to clear; every fault in one answer. */
    private fun parseCertificate(body: JsonNode?): Pair<String?, LocalDate?> {
        val fields = JsonBody.of(body, NUMBER, DATE)
        val extra = mutableListOf<FieldError>()
        val rawNumber = body?.get(NUMBER)
        val rawDate = body?.get(DATE)
        val hasNumber = rawNumber != null && !rawNumber.isNull
        val hasDate = rawDate != null && !rawDate.isNull
        val number =
            if (hasNumber) {
                fields.string(
                    NUMBER,
                    required = true,
                    maxLength = MAX_NUMBER,
                    trim = true,
                    singleLine = true,
                    pattern = NUMBER_FORMAT,
                )
            } else {
                null
            }
        val date = if (hasDate) fields.date(DATE) else null
        if (hasNumber && !hasDate) extra += FieldError(DATE, FieldErrorCode.REQUIRED)
        if (hasDate && !hasNumber) extra += FieldError(NUMBER, FieldErrorCode.REQUIRED)
        if (!hasNumber && !hasDate && (rawNumber == null || rawDate == null)) {
            // Both must be said, even to clear them: an absent one is a mistake, not a clear.
            if (rawNumber == null) extra += FieldError(NUMBER, FieldErrorCode.REQUIRED)
            if (rawDate == null) extra += FieldError(DATE, FieldErrorCode.REQUIRED)
        }
        try {
            fields.validate()
        } catch (refused: ApiException) {
            throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = refused.fieldErrors + extra)
        }
        if (extra.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = extra)
        return number to date
    }

    private fun single(
        list: ListRequest,
        name: String,
    ): String? =
        list.filter(name).let {
            if (it.size > 1) throw invalid(name)
            it.firstOrNull()
        }

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    private companion object {
        const val PATH = "/api/v1/isr-withholdings"
        const val MONTH = "month"
        const val SUPPLIER_ID = "supplierId"
        const val STATUS = "status"
        const val OVERDUE = "overdue"
        const val Q = "q"
        const val NUMBER = "certificateNumber"
        const val DATE = "certificateDate"
        const val MAX_Q = 50
        const val MAX_NUMBER = 40
        val MONTH_FORMAT = Regex("^\\d{4}-\\d{2}$")
        val NUMBER_FORMAT = Regex("^[A-Za-z0-9/ -]+$")
    }
}

@Schema(description = "The body of UC-PAY-017: both fields, or both null to clear the certificate")
internal data class IsrCertificateRequest(
    @field:Schema(maxLength = 40, pattern = "^[A-Za-z0-9/ -]+$", nullable = true) val certificateNumber: String?,
    @field:Schema(type = "string", format = "date", nullable = true) val certificateDate: LocalDate?,
)
