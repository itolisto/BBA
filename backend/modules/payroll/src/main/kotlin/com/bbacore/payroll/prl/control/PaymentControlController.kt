package com.bbacore.payroll.prl.control

import com.bbacore.payroll.prl.PayrollReportController
import com.bbacore.payroll.prl.PrlPermissions
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.RequiresPermission
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.enums.ParameterIn
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.MediaType
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

/**
 * UC-PRL-094: the management payment-control report of one run (BR-PRL-063), read with `payroll.payment_control` (not implied by
 * `payroll.read`, BR-APR-005). Synchronous and unpaged: one run's employees, lots and cases; `runId` is the only parameter.
 */
@RestController
@RequestMapping(PayrollReportController.PATH)
@Tag(name = "PRL")
internal class PaymentControlController(
    private val report: PaymentControlReport,
) {
    @RequiresPermission(PrlPermissions.PAYMENT_CONTROL)
    @GetMapping("/payment-control", produces = [MediaType.APPLICATION_JSON_VALUE])
    @Operation(
        operationId = "getPayrollPaymentControl",
        summary = "UC-PRL-094: A run's payment control: authorised, batched, posted and the difference, per employee",
    )
    @Parameter(
        name = RUN_ID,
        `in` = ParameterIn.QUERY,
        required = true,
        description = "The run's id",
        schema = Schema(type = "string", format = "uuid"),
    )
    fun paymentControl(request: HttpServletRequest): PaymentControlResponse {
        request.parameterMap.keys
            .sorted()
            .firstOrNull { it != RUN_ID }
            ?.let { throw invalid(it) }
        val values = request.parameterMap[RUN_ID]
        if (values == null || values.size != 1 || values[0].isEmpty() || JsonBody.hasControlCharacter(values[0])) throw invalid(RUN_ID)
        val id: UUID = JsonBody.parseUuid(values[0]) ?: throw invalid(RUN_ID)
        return report.report(id)
    }

    private companion object {
        const val RUN_ID = "runId"

        fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))
    }
}
