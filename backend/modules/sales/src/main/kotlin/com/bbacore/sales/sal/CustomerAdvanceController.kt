package com.bbacore.sales.sal

import com.bbacore.kernel.SortKey
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.ListResponse
import com.bbacore.platform.api.list.ListSpec
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.enums.ParameterIn
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletRequest
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController
import java.time.LocalDate

/** UC-SAL-026 (slice 14f stage 3): the customers' advances with their open balance (BR-SAL-033). */
@RestController
@Tag(name = "SAL")
internal class CustomerAdvanceController(
    private val advances: SaleAdvances,
) {
    // Offset paging, default `saleDate` ascending (then number and id): the oldest open advance first, the one to apply first.
    private val listSpec =
        ListSpec(
            sortable = setOf("saleDate", "number"),
            defaultSort = listOf(SortKey("saleDate")),
            filters = setOf(CUSTOMER_ID, OPEN, FROM, TO),
        )

    @RequiresPermission(SalPermissions.SALE_READ)
    @GetMapping(PATH)
    @Operation(operationId = "listCustomerAdvances", summary = "UC-SAL-026: List the customers' advances with their open balance")
    @Parameter(name = CUSTOMER_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(
        name = OPEN,
        `in` = ParameterIn.QUERY,
        description = "Default `true`: the EMITIDA advances with a balance above 0; `false`: the others",
        schema = Schema(type = "boolean", defaultValue = "true"),
    )
    @Parameter(
        name = FROM,
        `in` = ParameterIn.QUERY,
        description = "Advance date, inclusive",
        schema = Schema(type = "string", format = "date"),
    )
    @Parameter(
        name = TO,
        `in` = ParameterIn.QUERY,
        description = "Advance date, inclusive",
        schema = Schema(type = "string", format = "date"),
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
        description = "`saleDate` (default) or `number`, with `-` for descending",
        schema = Schema(type = "string"),
    )
    fun list(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): ListResponse<CustomerAdvanceResponse> {
        val list = listSpec.parse(request.parameterMap)
        val customer = single(list, CUSTOMER_ID)?.let { JsonBody.parseUuid(it) ?: throw invalid(CUSTOMER_ID) }
        val open =
            when (single(list, OPEN)) {
                null, "true" -> true
                "false" -> false
                else -> throw invalid(OPEN)
            }
        val from = date(list, FROM)
        val to = date(list, TO)
        if (from != null && to != null && from.isAfter(to)) throw invalid(FROM)
        return advances.list(list, CustomerAdvanceFilter(customer, open, from, to))
    }

    private fun single(
        list: ListRequest,
        name: String,
    ): String? =
        list.filter(name).let {
            if (it.size > 1) throw invalid(name)
            it.firstOrNull()
        }

    private fun date(
        list: ListRequest,
        name: String,
    ): LocalDate? =
        single(list, name)?.let {
            if (!DATE_FORMAT.matches(it)) throw invalid(name)
            runCatching { LocalDate.parse(it) }.getOrNull() ?: throw invalid(name)
        }

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    private companion object {
        const val PATH = "/api/v1/customer-advances"
        const val CUSTOMER_ID = "customerId"
        const val OPEN = "open"
        const val FROM = "from"
        const val TO = "to"
        val DATE_FORMAT = Regex("^\\d{4}-\\d{2}-\\d{2}$")
    }
}
