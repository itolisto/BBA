package com.bbacore.association.aso

import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.http.IfMatch
import com.bbacore.platform.api.idempotency.Created
import com.bbacore.platform.api.idempotency.Idempotency
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.headers.Header
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.time.Clock
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

/**
 * UC-ASO-069 (record a manual payment) and UC-ASO-070 (void it) (BR-ASO-022, BR-ASO-023). Each route holds its own code.
 */
@RestController
@RequestMapping("/api/v1/association")
@Tag(name = "ASO")
internal class AssociationPaymentController(
    private val payments: AssociationPaymentService,
    private val idempotency: Idempotency,
    private val clock: Clock,
) {
    @RequiresPermission(AsoPermissions.PAYMENT_CREATE)
    @PostMapping("/loans/{id}/payments")
    @Operation(
        operationId = "createAssociationPayment",
        summary = "UC-ASO-069: Record a manual payment: an instalment, a recovery of arrears or an extra capital payment",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The payment, numbered `CB-NNNNNN`; `ETag` is the loan's new version, the payment's own is its `version`",
                headers = [
                    Header(name = HttpHeaders.LOCATION, schema = Schema(type = "string")),
                    Header(name = HttpHeaders.ETAG, schema = Schema(type = "string")),
                ],
                content = [Content(schema = Schema(implementation = AssociationPaymentResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = AssociationPaymentRequest::class))])
    fun create(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val loanId = AsoHttp.uuid(id)
        val fields = JsonBody.of(body, KIND, AMOUNT, PAID_ON, REFERENCE, REASON)
        val extra = mutableListOf<FieldError>()
        val kind = fields.string(KIND, required = true, maxLength = MAX_KIND, trim = true)
        if (kind != null && kind !in KINDS) extra += FieldError(KIND, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to KINDS))
        val amount = fields.integer(AMOUNT, min = 1, max = MAX_AMOUNT)
        val paidOn = fields.date(PAID_ON)
        if (paidOn != null && paidOn.isAfter(clock.today())) {
            extra += FieldError(PAID_ON, FieldErrorCode.OUT_OF_RANGE, mapOf("max" to clock.today().toString()))
        }
        val reference = fields.string(REFERENCE, required = true, maxLength = MAX_REFERENCE, trim = true, singleLine = true)
        val reason = fields.string(REASON, required = false, maxLength = MAX_REASON, trim = true, singleLine = true, minLength = MIN_REASON)
        // Only an instalment below the planned amount takes a reason (the service checks the amount against the plan).
        if (reason != null && kind in KINDS && kind != CUOTA) extra += FieldError(REASON, FieldErrorCode.NOT_ALLOWED_VALUE)
        AsoHttp.refuse(fields, extra)
        val command = PaymentCommand(checkNotNull(kind), checkNotNull(amount), checkNotNull(paidOn), checkNotNull(reference), reason)
        return idempotency
            .run(key, "POST", "$BASE/loans/$loanId/payments", body, session.userId) {
                val payment = payments.create(loanId, command, session)
                Created(
                    201,
                    mapOf(
                        HttpHeaders.LOCATION to "$BASE/payments/${payment.id}",
                        HttpHeaders.ETAG to IfMatch.etag(payment.loan.version),
                    ),
                    payment,
                )
            }.toResponseEntity()
    }

    @RequiresPermission(AsoPermissions.PAYMENT_VOID)
    @PostMapping("/payments/{id}/void")
    @Operation(
        operationId = "voidAssociationPayment",
        summary = "UC-ASO-070: Void a manual payment (another person than its recorder): the loan's standing returns to before it",
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = AssociationPaymentVoidRequest::class))])
    fun void(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = AsoHttp.IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<AssociationPaymentResponse> {
        val paymentId = AsoHttp.uuid(id)
        val version = IfMatch.parse(ifMatch)
        val fields = JsonBody.of(body, REASON)
        val reason = fields.string(REASON, required = true, maxLength = MAX_VOID_REASON, trim = true, singleLine = true)
        AsoHttp.refuse(fields, emptyList())
        val voided = payments.void(paymentId, version, checkNotNull(reason), session)
        return ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(voided.version)).body(voided)
    }

    private companion object {
        const val BASE = "/api/v1/association"
        const val KIND = "kind"
        const val AMOUNT = "amount"
        const val PAID_ON = "paidOn"
        const val REFERENCE = "reference"
        const val REASON = "reason"
        const val CUOTA = "CUOTA"
        val KINDS = listOf(CUOTA, "RECUPERACION", "ABONO_CAPITAL")
        const val MAX_KIND = 20
        const val MAX_REFERENCE = 80
        const val MAX_REASON = 300
        const val MIN_REASON = 3
        const val MAX_VOID_REASON = 200
        const val MAX_AMOUNT = 1_000_000_000_000L
    }
}
