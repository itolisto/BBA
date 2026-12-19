package com.bbacore.payroll.prl

import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.http.IfMatch
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.AuthenticatedOnly
import com.bbacore.platform.api.security.CurrentSession
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/** UC-PRL-074: a payment lot of a payroll run, with its lines (BR-PRL-051). */
@RestController
@RequestMapping("/api/v1/payroll/lots")
@Tag(name = "PRL")
internal class PayrollLotController(
    private val lots: PayrollLotService,
) {
    @AuthenticatedOnly
    @GetMapping("/{id}")
    @Operation(operationId = "getPayrollLot", summary = "UC-PRL-074: See a payment lot of a payroll run (payroll.read or payroll.pay)")
    fun get(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<PayrollLotResponse> {
        val lot = lots.get(JsonBody.parseUuid(id) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND), session)
        return ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(lot.version)).body(lot)
    }
}
