package com.bbacore.payroll.prl

import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.security.RequiresPermission
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.enums.ParameterIn
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletRequest
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.time.YearMonth
import java.time.format.DateTimeParseException

/** UC-PRL-084: the advance ledger of a month (BR-PRL-056). */
@RestController
@RequestMapping("/api/v1/payroll/advances")
@Tag(name = "PRL")
internal class PayrollAdvanceLedgerController(
    private val ledger: PayrollAdvanceLedger,
) {
    @RequiresPermission(PrlPermissions.READ)
    @GetMapping
    @Operation(
        operationId = "getPayrollAdvanceLedger",
        summary = "UC-PRL-084: The advance ledger of a month, with its reconciliation with the books",
    )
    @Parameter(
        name = MONTH,
        `in` = ParameterIn.QUERY,
        required = true,
        description = "`YYYY-MM`",
        schema = Schema(type = "string", pattern = "^[0-9]{4}-(0[1-9]|1[0-2])$"),
    )
    fun get(request: HttpServletRequest): AdvanceLedgerResponse {
        val values = request.parameterMap
        values.keys.firstOrNull { it != MONTH }?.let { throw invalid(it) }
        val text = values[MONTH]?.singleOrNull() ?: throw invalid(MONTH)
        val month =
            try {
                if (Regex("^[0-9]{4}-(0[1-9]|1[0-2])$").matches(text)) YearMonth.parse(text) else null
            } catch (_: DateTimeParseException) {
                null
            } ?: throw invalid(MONTH)
        return ledger.ledger(month)
    }

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    private companion object {
        const val MONTH = "month"
    }
}
