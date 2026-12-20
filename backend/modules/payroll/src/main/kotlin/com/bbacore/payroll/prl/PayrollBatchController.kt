package com.bbacore.payroll.prl

import com.bbacore.kernel.SortKey
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.list.ListSpec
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

/** UC-PRL-050: "Lotes de nómina", the payroll batches waiting for payment and the paid ones (BR-PRL-033). */
@RestController
@RequestMapping(PayrollBatchController.PATH)
@Tag(name = "PRL")
internal class PayrollBatchController(
    private val batches: PayrollBatchService,
) {
    private val listSpec =
        ListSpec(
            sortable = setOf("number", "periodStart"),
            defaultSort = listOf(SortKey("number", descending = true)),
            filters = setOf(PayrollBatchService.STATUS, PayrollBatchService.KIND, PayrollBatchService.YEAR, PayrollBatchService.RUN_ID),
        )

    @AuthenticatedOnly
    @GetMapping
    @Operation(operationId = "listPayrollBatches", summary = "UC-PRL-050: Lotes de nómina (payroll.pay or payroll.read)")
    @Parameter(
        name = PayrollBatchService.STATUS,
        `in` = ParameterIn.QUERY,
        array = ArraySchema(schema = Schema(implementation = BatchStatus::class)),
    )
    @Parameter(
        name = PayrollBatchService.KIND,
        `in` = ParameterIn.QUERY,
        array = ArraySchema(schema = Schema(implementation = RunKind::class)),
    )
    @Parameter(name = PayrollBatchService.YEAR, `in` = ParameterIn.QUERY, schema = Schema(type = "integer"))
    @Parameter(name = PayrollBatchService.RUN_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(name = "page", `in` = ParameterIn.QUERY, schema = Schema(type = "integer", minimum = "1", defaultValue = "1"))
    @Parameter(
        name = "size",
        `in` = ParameterIn.QUERY,
        schema = Schema(type = "integer", minimum = "1", maximum = "200", defaultValue = "50"),
    )
    @Parameter(
        name = "sort",
        `in` = ParameterIn.QUERY,
        description = "`number` or `periodStart`, `-` for descending; default `-number`, then id",
        schema = Schema(type = "string"),
    )
    fun list(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): PayrollBatchListResponse {
        val parsed = listSpec.parse(request.parameterMap)
        if (parsed.filter(PayrollBatchService.STATUS).any { it !in PayrollBatchService.FILTER_STATUSES }) {
            throw invalid(PayrollBatchService.STATUS)
        }
        if (parsed.filter(PayrollBatchService.KIND).any { it !in RunKind.entries.map(RunKind::name) }) {
            throw invalid(PayrollBatchService.KIND)
        }
        parsed.filter(PayrollBatchService.YEAR).let { values ->
            if (values.size > 1 || values.any { !YEAR_FORMAT.matches(it) }) throw invalid(PayrollBatchService.YEAR)
        }
        parsed.filter(PayrollBatchService.RUN_ID).let { values ->
            if (values.size > 1 || values.any { JsonBody.parseUuid(it) == null }) throw invalid(PayrollBatchService.RUN_ID)
        }
        return batches.list(parsed, session)
    }

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    companion object {
        const val PATH = "/api/v1/payroll/batches"
        private val YEAR_FORMAT = Regex("^[0-9]{4}$")
    }
}
