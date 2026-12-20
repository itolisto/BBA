package com.bbacore.payroll.prl.decisions

import com.bbacore.kernel.SortKey
import com.bbacore.payroll.prl.PrlPermissions
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.idempotency.Created
import com.bbacore.platform.api.idempotency.Idempotency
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
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

/**
 * UC-PRL-124 and UC-PRL-125 (BR-PRL-080): Gerencia's board of waiting requests and her decisions on several at once. The permission is
 * `payroll_change.approve` alone: the approver reads what she decides.
 */
@RestController
@RequestMapping(PayrollDecisionController.PATH)
@Tag(name = "PRL")
internal class PayrollDecisionController(
    private val board: PayrollDecisionBoard,
    private val decisions: PayrollDecisionService,
    private val idempotency: Idempotency,
) {
    private val listSpec =
        ListSpec(
            sortable = setOf(PayrollDecisionBoard.PROPOSED_AT, PayrollDecisionBoard.TYPE, PayrollDecisionBoard.EMPLOYEE_CODE),
            defaultSort = listOf(SortKey(PayrollDecisionBoard.PROPOSED_AT), SortKey(PayrollDecisionBoard.TYPE)),
            filters = setOf(TYPE, EMPLOYEE_ID),
        )

    // ---- UC-PRL-124 ---------------------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.CHANGE_APPROVE)
    @GetMapping
    @Operation(operationId = "listPayrollDecisions", summary = "UC-PRL-124: Gerencia's board of requests waiting for a decision")
    @Parameter(name = TYPE, `in` = ParameterIn.QUERY, array = ArraySchema(schema = Schema(implementation = DecisionType::class)))
    @Parameter(name = EMPLOYEE_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(name = "page", `in` = ParameterIn.QUERY, schema = Schema(type = "integer", minimum = "1", defaultValue = "1"))
    @Parameter(
        name = "size",
        `in` = ParameterIn.QUERY,
        schema = Schema(type = "integer", minimum = "1", maximum = "200", defaultValue = "50"),
    )
    @Parameter(
        name = "sort",
        `in` = ParameterIn.QUERY,
        description = "`proposedAt`, `type` or `employeeCode`, `-` for descending; default `proposedAt` then `type`",
        schema = Schema(type = "string"),
    )
    fun list(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): DecisionBoardResponse {
        val parsed = listSpec.parse(request.parameterMap)
        val types = parsed.filter(TYPE)
        if (types.any { name -> DecisionType.entries.none { it.name == name } }) throw invalid(TYPE)
        val employees = parsed.filter(EMPLOYEE_ID)
        if (employees.size > 1) throw invalid(EMPLOYEE_ID)
        val employeeId = employees.singleOrNull()?.let { JsonBody.parseUuid(it) ?: throw invalid(EMPLOYEE_ID) }
        return board.list(parsed, types.map { DecisionType.valueOf(it) }.toSet(), employeeId, session)
    }

    // ---- UC-PRL-125 ---------------------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.CHANGE_APPROVE)
    @PostMapping
    @Operation(operationId = "savePayrollDecisions", summary = "UC-PRL-125: Decide several requests at once, all or none")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = DecisionBatchRequest::class))])
    fun save(
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val items = DecisionRequestReader.read(body)
        return idempotency
            .run(key, "POST", PATH, body, session.userId) {
                Created(200, emptyMap(), decisions.decide(items, session))
            }.toResponseEntity()
    }

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    companion object {
        const val PATH = "/api/v1/payroll/decisions"
        private const val TYPE = "type"
        private const val EMPLOYEE_ID = "employeeId"
    }
}
