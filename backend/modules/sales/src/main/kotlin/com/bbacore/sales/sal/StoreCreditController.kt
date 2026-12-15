package com.bbacore.sales.sal

import com.bbacore.kernel.SortKey
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.list.ListSpec
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.RequiresPermission
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.enums.ParameterIn
import io.swagger.v3.oas.annotations.media.ArraySchema
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletRequest
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController
import java.time.YearMonth

/** UC-SAL-049 (V270 build, T-AR A1): "Descuentos por planilla", the plans per invoice (BR-SAL-046). */
@RestController
@Tag(name = "SAL")
internal class StoreCreditController(
    private val plans: StoreCreditPlanService,
) {
    private val plansSpec =
        ListSpec(
            sortable = setOf("customer", "saleDate"),
            defaultSort = listOf(SortKey("customer")),
            filters = setOf(MONTH, STATE, CUSTOMER_ID),
        )

    @RequiresPermission(SalPermissions.STORE_CREDIT_READ)
    @GetMapping("/api/v1/store-credit/plans")
    @Operation(operationId = "listStoreCreditPlans", summary = "UC-SAL-049: The store-credit plans per invoice")
    @Parameter(name = MONTH, `in` = ParameterIn.QUERY, schema = Schema(type = "string", example = "2026-12"))
    @Parameter(name = STATE, `in` = ParameterIn.QUERY, array = ArraySchema(schema = Schema(implementation = StoreCreditPlanState::class)))
    @Parameter(name = CUSTOMER_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(name = "page", `in` = ParameterIn.QUERY, schema = Schema(type = "integer", minimum = "1", defaultValue = "1"))
    @Parameter(
        name = "size",
        `in` = ParameterIn.QUERY,
        schema = Schema(type = "integer", minimum = "1", maximum = "200", defaultValue = "50"),
    )
    @Parameter(
        name = "sort",
        `in` = ParameterIn.QUERY,
        description = "`customer` (default) or `saleDate`, with `-` for descending",
        schema = Schema(type = "string"),
    )
    fun list(request: HttpServletRequest): StoreCreditPlansResponse {
        val list = plansSpec.parse(request.parameterMap)
        val months = list.filter(MONTH)
        if (months.size > 1) throw invalid(MONTH)
        val month =
            months.firstOrNull()?.let {
                val parsed = if (MONTH_FORMAT.matches(it)) runCatching { YearMonth.parse(it) }.getOrNull() else null
                if (parsed == null || parsed.isBefore(YearMonth.of(2026, 1))) throw invalid(MONTH)
                parsed
            } ?: plans.currentMonth()
        val states =
            list
                .filter(STATE)
                .map { value -> StoreCreditPlanState.entries.firstOrNull { it.name == value } ?: throw invalid(STATE) }
                .toSet()
        val customers = list.filter(CUSTOMER_ID)
        if (customers.size > 1) throw invalid(CUSTOMER_ID)
        val customerId = customers.firstOrNull()?.let { JsonBody.parseUuid(it) ?: throw invalid(CUSTOMER_ID) }
        return plans.list(month, states, customerId, list)
    }

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    private companion object {
        const val MONTH = "month"
        const val STATE = "state"
        const val CUSTOMER_ID = "customerId"
        val MONTH_FORMAT = Regex("^\\d{4}-\\d{2}$")
    }
}
