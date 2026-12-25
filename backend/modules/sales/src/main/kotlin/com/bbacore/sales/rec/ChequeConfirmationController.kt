package com.bbacore.sales.rec

import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.http.IfMatch
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import com.bbacore.sales.sal.SalPermissions
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.util.UUID
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

/**
 * UC-SAL-068 and UC-SAL-069 (BR-SAL-053): the confirmation of a customer's cheque. Both need `bank.read` besides
 * `receipt.confirm_cheque` (the service). Neither takes an `Idempotency-Key`: nothing is posted and the version guards a repeat, as a
 * receipt's void.
 */
@RestController
@Tag(name = "SAL")
internal class ChequeConfirmationController(
    private val confirmations: ChequeConfirmationService,
) {
    @RequiresPermission(SalPermissions.RECEIPT_CONFIRM_CHEQUE)
    @PostMapping("$PATH/{id}/confirm-cheque")
    @Operation(
        operationId = "confirmReceiptCheque",
        summary = "UC-SAL-068: Confirm that the bank released a cheque receipt's funds (bank.read too); posts no entry",
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = ConfirmChequeRequest::class))])
    fun confirm(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The receipt's version the client read, quoted: `\"1\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<ReceiptResponse> {
        val receiptId = uuid(id)
        val field = ChequeConfirmationService.FUNDS_RELEASED_ON
        val fields = JsonBody.of(body, field)
        val day = fields.date(field)
        fields.validate()
        val version = IfMatch.parse(ifMatch)
        return answer(confirmations.confirm(receiptId, version, checkNotNull(day), session))
    }

    @RequiresPermission(SalPermissions.RECEIPT_CONFIRM_CHEQUE)
    @PostMapping("$PATH/{id}/unconfirm-cheque")
    @Operation(
        operationId = "unconfirmReceiptCheque",
        summary = "UC-SAL-069: Remove the confirmation of a cheque receipt's funds (bank.read too); posts no entry",
    )
    fun unconfirm(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The receipt's version the client read, quoted: `\"2\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @Parameter(hidden = true) @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<ReceiptResponse> {
        val receiptId = uuid(id)
        // No field is accepted: an empty object or no body at all.
        if (body != null && !body.isNull) JsonBody.of(body).validate()
        return answer(confirmations.remove(receiptId, IfMatch.parse(ifMatch), session))
    }

    private fun answer(receipt: ReceiptResponse): ResponseEntity<ReceiptResponse> =
        ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(receipt.version)).body(receipt)

    private fun uuid(text: String): UUID = JsonBody.parseUuid(text) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private companion object {
        const val PATH = "/api/v1/receipts"
    }
}
