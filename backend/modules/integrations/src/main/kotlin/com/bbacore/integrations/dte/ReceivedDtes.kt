package com.bbacore.integrations.dte

import com.bbacore.kernel.SortKey
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.ListResponse
import com.bbacore.platform.api.list.ListSpec
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import com.bbacore.platform.api.time.BusinessDate
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.enums.ParameterIn
import io.swagger.v3.oas.annotations.media.ArraySchema
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletRequest
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController
import java.time.Clock
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** UC-INT-008's parameters, valid. */
internal class IssuerFilter(
    val nit: String,
    val from: LocalDate,
    val to: LocalDate,
    val states: Set<DteRowState>,
)

/**
 * UC-INT-008: the received DTEs of one issuer NIT across batches, each analysed now as UC-INT-003 analyses a batch's rows (BR-INT-004;
 * the same [DteAnalysis], a fixed number of set queries), filtered by state, sorted and paged in memory over a bounded range (at
 * most 366 days of one NIT, read through `dte_import_row_issuer_idx`). A read: nothing is written.
 */
@Service
internal class ReceivedDteService(
    private val store: DteStore,
    private val analysis: DteAnalysis,
) {
    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        filter: IssuerFilter,
        session: CurrentSession,
    ): ListResponse<DteRowResponse> {
        val stored = store.rowsOfIssuer(filter.nit, filter.from, filter.to)
        val batches = store.batches(stored.map { it.batchId })
        val batchOf = stored.associate { it.id to it.batchId }
        val matching = analysis.analysed(stored).map { it.row }.filter { filter.states.isEmpty() || it.status in filter.states }
        val sorted = matching.sortedWith(comparator(request))
        val page =
            sorted.drop(request.offset).take(request.size).map { row ->
                val batch = batches.getValue(batchOf.getValue(row.id))
                analysis.visible(row, session.permissions).copy(batch = DteRowBatch(batch.id, batch.fileName, batch.createdAt))
            }
        return ListResponse(
            page,
            PageInfo(size = request.size, hasNext = sorted.size > request.offset + request.size, total = sorted.size.toLong()),
        )
    }

    /** The main key, then the id in the same direction: a stable order across pages. */
    private fun comparator(request: ListRequest): Comparator<DteRowResponse> {
        val key = request.sort.first()
        val main: Comparator<DteRowResponse> =
            when (key.field) {
                ISSUE_DATE -> compareBy<DteRowResponse> { it.issueDate }.thenBy { it.id }
                TOTAL -> compareBy<DteRowResponse> { it.total }.thenBy { it.id }
                else -> error("not a sortable field: ${key.field}") // ListSpec's whitelist comes first
            }
        return if (key.descending) main.reversed() else main
    }

    companion object {
        const val ISSUE_DATE = "issueDate"
        const val TOTAL = "total"
    }
}

/** UC-INT-008. */
@RestController
@Tag(name = "INT")
internal class ReceivedDteController(
    private val received: ReceivedDteService,
    private val clock: Clock,
) {
    // UC-INT-008: offset paging; default -issueDate (then the id, descending).
    private val spec =
        ListSpec(
            sortable = setOf(ReceivedDteService.ISSUE_DATE, ReceivedDteService.TOTAL),
            defaultSort = listOf(SortKey(ReceivedDteService.ISSUE_DATE, descending = true)),
            filters = setOf(NIT, FROM, TO, STATUS),
        )

    @RequiresPermission(IntPermissions.DTE_IMPORT_READ)
    @GetMapping("/api/v1/received-dtes")
    @Operation(operationId = "listReceivedDtes", summary = "UC-INT-008: List the received DTEs of one NIT")
    @Parameter(
        name = NIT,
        `in` = ParameterIn.QUERY,
        required = true,
        description = "The issuer's NIT, normalised as BR-SUP-007",
        schema = Schema(type = "string", maxLength = 20),
    )
    @Parameter(
        name = FROM,
        `in` = ParameterIn.QUERY,
        description = "Issue date; default 364 days before `to`",
        schema = Schema(type = "string", format = "date"),
    )
    @Parameter(
        name = TO,
        `in` = ParameterIn.QUERY,
        description = "Issue date; default today in Guatemala; at most 366 days after `from`",
        schema = Schema(type = "string", format = "date"),
    )
    @Parameter(
        name = STATUS,
        `in` = ParameterIn.QUERY,
        description = "Repeatable: a state of the analysis",
        array = ArraySchema(schema = Schema(implementation = DteRowState::class)),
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
        description = "`issueDate`, `total`, with `-` for descending; `-issueDate` by default",
        schema = Schema(type = "string"),
    )
    fun list(
        @Parameter(hidden = true) request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): ListResponse<DteRowResponse> {
        val list = spec.parse(request.parameterMap)
        val nit = single(list, NIT)?.let { DteController.normaliseNit(it.trim()) } ?: throw invalid(NIT)
        val to = date(list, TO) ?: BusinessDate.today(clock)
        val from = date(list, FROM) ?: to.minusDays(DEFAULT_DAYS)
        if (from.isAfter(to)) throw invalid(FROM)
        if (ChronoUnit.DAYS.between(from, to) + 1 > MAX_DAYS) throw invalid(FROM)
        val states =
            list.filter(STATUS).mapTo(mutableSetOf()) { value ->
                DteRowState.entries.firstOrNull { it.name == value } ?: throw invalid(STATUS)
            }
        return received.list(list, IssuerFilter(nit, from, to, states), session)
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
            if (!DteController.DATE_FORMAT.matches(it)) throw invalid(name)
            runCatching { LocalDate.parse(it) }.getOrNull() ?: throw invalid(name)
        }

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    private companion object {
        const val NIT = "nit"
        const val FROM = "from"
        const val TO = "to"
        const val STATUS = "status"

        /** The default range: the 365 days up to `to`, both ends included. */
        const val DEFAULT_DAYS = 364L
        const val MAX_DAYS = 366L
    }
}
