package com.bbacore.association.aso

import com.bbacore.kernel.SortKey
import com.bbacore.platform.api.list.ListSpec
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
import java.util.UUID

/**
 * UC-ASO-085 (the Board report) and UC-ASO-087 (the association's log), BR-ASO-031 and BR-ASO-032. Both are data: the server renders no PDF
 * (ADR-0024), so there is no `format` parameter and sending one is refused. Nothing here writes.
 */
@RestController
@RequestMapping("/api/v1/association")
@Tag(name = "ASO")
internal class AssociationReportController(
    private val board: AssociationBoardReportService,
    private val logs: AssociationLogService,
) {
    private val listSpec =
        ListSpec(
            sortable = setOf(AT),
            defaultSort = listOf(SortKey(AT, true)),
            filters = setOf(SUBJECT_TYPE, SUBJECT_ID, FLAGGED),
        )

    @RequiresPermission(AsoPermissions.REPORT_READ)
    @GetMapping("/board-report")
    @Operation(
        operationId = "getAssociationBoardReport",
        summary = "UC-ASO-085: The Board report: tiles, alerts, every loan with its route and signatures, the log (data to print)",
    )
    fun boardReport(request: HttpServletRequest): BoardReportResponse {
        request.parameterMap.keys
            .sorted()
            .firstOrNull()
            ?.let { throw AsoHttp.invalid(it) }
        return board.report()
    }

    @RequiresPermission(AsoPermissions.REPORT_READ)
    @GetMapping("/log")
    @Operation(
        operationId = "listAssociationLog",
        summary = "UC-ASO-087: The association's log, newest first, by subject; flagged rows marked",
    )
    @Parameter(name = SUBJECT_TYPE, `in` = ParameterIn.QUERY, schema = Schema(type = "string", example = "ASSOCIATION_LOAN"))
    @Parameter(name = SUBJECT_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(name = FLAGGED, `in` = ParameterIn.QUERY, schema = Schema(type = "boolean"))
    @Parameter(
        name = "page",
        `in` = ParameterIn.QUERY,
        description = "1-based",
        schema = Schema(type = "integer", minimum = "1", defaultValue = "1"),
    )
    @Parameter(
        name = "size",
        `in` = ParameterIn.QUERY,
        schema = Schema(type = "integer", minimum = "1", maximum = "200", defaultValue = "50"),
    )
    @Parameter(
        name = "sort",
        `in` = ParameterIn.QUERY,
        description = "`at` with `-` for descending; default `-at`, then the row's id in the same direction",
        schema = Schema(type = "string"),
    )
    fun log(request: HttpServletRequest): LogListResponse {
        val list = listSpec.parse(request.parameterMap)
        val types = list.filter(SUBJECT_TYPE)
        val ids = list.filter(SUBJECT_ID)
        val flags = list.filter(FLAGGED)
        if (types.size > 1 || (types.isNotEmpty() && !SUBJECT_FORMAT.matches(types[0]))) throw AsoHttp.invalid(SUBJECT_TYPE)
        if (ids.size > 1) throw AsoHttp.invalid(SUBJECT_ID)
        val id = ids.singleOrNull()?.let { text -> runCatching { UUID.fromString(text) }.getOrNull() ?: throw AsoHttp.invalid(SUBJECT_ID) }
        if (flags.size > 1 || (flags.isNotEmpty() && flags[0] != "true" && flags[0] != "false")) throw AsoHttp.invalid(FLAGGED)
        return logs.list(list, LogFilter(types.singleOrNull(), id, flags.singleOrNull()?.toBooleanStrict()))
    }

    private companion object {
        const val AT = "at"
        const val SUBJECT_TYPE = "subjectType"
        const val SUBJECT_ID = "subjectId"
        const val FLAGGED = "flagged"
        val SUBJECT_FORMAT = Regex("^[A-Z_]{2,40}$")
    }
}
