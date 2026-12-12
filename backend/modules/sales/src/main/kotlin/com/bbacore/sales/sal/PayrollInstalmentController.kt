package com.bbacore.sales.sal

import com.bbacore.kernel.SortKey
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.http.IfMatch
import com.bbacore.platform.api.list.ListSpec
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.enums.ParameterIn
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.time.LocalDate
import java.time.YearMonth
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

@Schema(description = "UC-SAL-048: the plan to set")
internal data class PayrollPlanRequest(
    @field:Schema(description = "5 to 24") val instalments: Int,
    @field:Schema(
        description = "A pay period's end (the 15th or the month's last day) after the sale's date; only while nothing was deducted",
    )
    val firstPeriodEnd: LocalDate? = null,
)

/** UC-SAL-047 and UC-SAL-048 (slice 20f, BR-PRL-034): "Cuotas de nómina" and an associate's instalment plan. */
@RestController
@Tag(name = "SAL")
internal class PayrollInstalmentController(
    private val service: PayrollInstalmentService,
) {
    private val spec =
        ListSpec(
            sortable = setOf("customer", "saleDate", "balance"),
            defaultSort = listOf(SortKey("customer")),
            filters = setOf(MONTH, STATE, CUSTOMER_ID),
        )

    @RequiresPermission(SalPermissions.SALE_READ)
    @GetMapping("/api/v1/payroll-instalments")
    @Operation(operationId = "listPayrollInstalments", summary = "UC-SAL-047: See the payroll instalments")
    @Parameter(name = MONTH, `in` = ParameterIn.QUERY, schema = Schema(type = "string", example = "2026-12"))
    @Parameter(
        name = STATE,
        `in` = ParameterIn.QUERY,
        array =
            io.swagger.v3.oas.annotations.media
                .ArraySchema(schema = Schema(implementation = InstalmentState::class)),
    )
    @Parameter(name = CUSTOMER_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    fun list(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): PayrollInstalmentsResponse {
        val list = spec.parse(request.parameterMap)
        val months = list.filter(MONTH)
        if (months.size > 1) throw invalid(MONTH)
        val month =
            months.firstOrNull()?.let {
                val parsed = if (MONTH_FORMAT.matches(it)) runCatching { YearMonth.parse(it) }.getOrNull() else null
                if (parsed == null || parsed.isBefore(YearMonth.of(2026, 1))) throw invalid(MONTH)
                parsed
            } ?: service.currentMonth()
        val states =
            list
                .filter(STATE)
                .map { value -> InstalmentState.entries.firstOrNull { it.name == value } ?: throw invalid(STATE) }
                .toSet()
        val customers = list.filter(CUSTOMER_ID)
        if (customers.size > 1) throw invalid(CUSTOMER_ID)
        val customerId = customers.firstOrNull()?.let { JsonBody.parseUuid(it) ?: throw invalid(CUSTOMER_ID) }
        return service.list(month, states, customerId, list)
    }

    @RequiresPermission(SalPermissions.CUSTOMER_APPROVE)
    @PutMapping("/api/v1/sales/{id}/payroll-plan")
    @Operation(operationId = "setSalePayrollPlan", summary = "UC-SAL-048: Set a sale's payroll instalment plan")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = PayrollPlanRequest::class))])
    fun set(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The plan's version (the item's version)", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<PayrollInstalmentItem> {
        val saleId = JsonBody.parseUuid(id) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        val version = IfMatch.parse(ifMatch)
        val fields = JsonBody.of(body, INSTALMENTS, FIRST_PERIOD_END)
        val instalments = fields.integer(INSTALMENTS, 0, MAX_INPUT)
        val first = if (fields.has(FIRST_PERIOD_END)) fields.date(FIRST_PERIOD_END) else null
        fields.validate()
        val item = service.setPlan(saleId, version, PayrollPlanCommand(checkNotNull(instalments).toInt(), first), session)
        return ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(item.version)).body(item)
    }

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    companion object {
        const val MONTH = "month"
        const val STATE = "state"
        const val CUSTOMER_ID = "customerId"
        const val INSTALMENTS = "instalments"
        const val FIRST_PERIOD_END = "firstPeriodEnd"
        private const val MAX_INPUT = 1_000_000L
        private val MONTH_FORMAT = Regex("^\\d{4}-\\d{2}$")
    }
}
