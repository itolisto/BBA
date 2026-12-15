package com.bbacore.purchasing.pur

import com.bbacore.platform.api.error.AccessErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.AuthenticatedOnly
import com.bbacore.platform.api.security.CurrentSession
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.enums.ParameterIn
import io.swagger.v3.oas.annotations.media.ArraySchema
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletRequest
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

/** UC-PUR-033: the budget cells of a document's draft lines, as they would post (BR-PUR-027, BR-REP-034). */
@RestController
@RequestMapping("/api/v1/purchasing/budget-cells")
@Tag(name = "PUR")
internal class BudgetCellController(
    private val cells: BudgetCellService,
) {
    // Either permission (UC-PUR-033 E1): the order's draft and the invoice's draft both ask the cells they would post to.
    @AuthenticatedOnly
    @GetMapping
    @Operation(operationId = "listBudgetCells", summary = "UC-PUR-033: The budget cells of a document's draft lines, as they would post")
    @Parameter(
        name = LINE,
        `in` = ParameterIn.QUERY,
        required = true,
        description =
            "`KIND:id`, repeated 1 to 50 times: `INVENTARIO:<productId>`, `GASTO:<accountId>` or `ACTIVO_FIJO:<accountId>`. " +
                "An `IMPORTACION` line is refused",
        array = ArraySchema(schema = Schema(type = "string")),
    )
    @Parameter(name = COST_CENTER_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(name = BUSINESS_LINE_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    fun cells(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): BudgetCellsResponse {
        if (PurPermissions.PURCHASE_ORDER_CREATE !in session.permissions && PurPermissions.SUPPLIER_INVOICE_POST !in session.permissions) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to PurPermissions.PURCHASE_ORDER_CREATE)) // E1
        }
        val unknown = request.parameterMap.keys - setOf(LINE, COST_CENTER_ID, BUSINESS_LINE_ID)
        if (unknown.isNotEmpty()) throw invalid(unknown.sorted().first()) // E2
        val costCenter = single(request, COST_CENTER_ID)
        val businessLine = single(request, BUSINESS_LINE_ID)
        val raw = request.parameterMap[LINE].orEmpty()
        if (raw.size !in 1..MAX_LINES) throw invalid(LINE)
        val lines =
            raw.map { text ->
                if (JsonBody.hasControlCharacter(text)) throw invalid(LINE)
                val kind = text.substringBefore(':', "")
                val id = JsonBody.parseUuid(text.substringAfter(':', ""))
                val parsed = LineKind.entries.firstOrNull { it.name == kind }
                if (parsed == null || parsed !in LineKind.ORDERABLE || id == null) throw invalid(LINE)
                parsed to id
            }
        return cells.cells(costCenter, businessLine, lines)
    }

    private fun single(
        request: HttpServletRequest,
        name: String,
    ): UUID? {
        val values = request.parameterMap[name] ?: return null
        if (values.size > 1) throw invalid(name)
        return JsonBody.parseUuid(values.first()) ?: throw invalid(name)
    }

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    private companion object {
        const val LINE = "line"
        const val COST_CENTER_ID = "costCenterId"
        const val BUSINESS_LINE_ID = "businessLineId"
        const val MAX_LINES = 50
    }
}
