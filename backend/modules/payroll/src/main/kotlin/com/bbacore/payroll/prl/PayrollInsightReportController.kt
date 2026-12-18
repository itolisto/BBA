package com.bbacore.payroll.prl

import com.bbacore.audit.api.AuditSeverity
import com.bbacore.kernel.SortKey
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.export.Csv
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.ListSpec
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import io.swagger.v3.oas.annotations.Hidden
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.enums.ParameterIn
import io.swagger.v3.oas.annotations.media.ArraySchema
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit
import java.util.UUID

/**
 * UC-PRL-064 (the month's provisions), UC-PRL-065 (every employee's benefit balances) and UC-PRL-066 (payroll's event log), T-PRL P4:
 * payroll's read-only reports with the filters, sorts and refusals of their use cases. The first two have a CSV twin (the same `GET` with
 * `Accept: text/csv`, hidden from the OpenAPI snapshot as the other reports' are); the log is read by cursor.
 */
@RestController
@RequestMapping(PayrollReportController.PATH)
@Tag(name = "PRL")
internal class PayrollInsightReportController(
    private val provisionReport: PayrollProvisionReport,
    private val balances: PayrollBenefitBalanceReport,
    private val log: PayrollEventLog,
) {
    private val provisionSpec =
        ListSpec(
            sortable = setOf("employeeCode", "total"),
            defaultSort = listOf(SortKey("employeeCode")),
            filters = setOf(MONTH, GROUP_BY, EMPLOYEE_ID, BRANCH_ID, COST_CENTRE_ID, BUSINESS_LINE_ID),
            paged = false,
        )

    private val balanceSpec =
        ListSpec(
            sortable = setOf("employeeCode", "aguinaldo", "bono14", "vacation", "severance"),
            defaultSort = listOf(SortKey("employeeCode")),
            filters = setOf(DATE, STATUS, BRANCH_ID, COST_CENTRE_ID, BUSINESS_LINE_ID),
        )

    // ---- UC-PRL-064 ---------------------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.READ)
    @GetMapping("/provisions", produces = [MediaType.APPLICATION_JSON_VALUE])
    @Operation(operationId = "getPayrollProvisions", summary = "UC-PRL-064: A month's four provisions per employee and dimension")
    @Parameter(
        name = MONTH,
        `in` = ParameterIn.QUERY,
        required = true,
        description = "`YYYY-MM`",
        schema = Schema(type = "string", pattern = "^[0-9]{4}-(0[1-9]|1[0-2])$"),
    )
    @Parameter(
        name = GROUP_BY,
        `in` = ParameterIn.QUERY,
        schema = Schema(allowableValues = ["BRANCH", "COST_CENTRE", "BUSINESS_LINE"]),
    )
    @Parameter(
        name = EMPLOYEE_ID,
        `in` = ParameterIn.QUERY,
        description = "A labour file's id",
        schema = Schema(type = "string", format = "uuid"),
    )
    @Parameter(name = BRANCH_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(name = COST_CENTRE_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(name = BUSINESS_LINE_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(
        name = "sort",
        `in` = ParameterIn.QUERY,
        description = "`employeeCode` or `total`, `-` for descending; default `employeeCode`",
        schema = Schema(type = "string"),
    )
    fun provisions(request: HttpServletRequest): ProvisionReportResponse {
        val read = provisionRequest(request)
        return provisionReport.report(read.month, read.groupBy, read.filter, read.sort)
    }

    @Hidden
    @RequiresPermission(PrlPermissions.READ)
    @GetMapping("/provisions", produces = [Csv.MEDIA_TYPE_VALUE])
    fun provisionsCsv(
        request: HttpServletRequest,
        session: CurrentSession,
    ): ResponseEntity<ByteArray> {
        val read = provisionRequest(request)
        return provisionReport.csv(read.month, read.filter, read.sort, session).toResponse("provisiones-${read.month}.csv")
    }

    private class ProvisionRequest(
        val month: YearMonth,
        val groupBy: String?,
        val filter: ProvisionFilter,
        val sort: List<SortKey>,
    )

    private fun provisionRequest(request: HttpServletRequest): ProvisionRequest {
        val parsed = provisionSpec.parse(request.parameterMap)
        val month = one(parsed, MONTH)?.let { PayrollContributionController.month(it) } ?: throw invalidQuery(MONTH)
        val groupBy = one(parsed, GROUP_BY)?.also { if (it !in PayrollProvisionReport.GROUPS) throw invalidQuery(GROUP_BY) }
        val filter =
            ProvisionFilter(
                employeeId = uuid(parsed, EMPLOYEE_ID),
                branchId = uuid(parsed, BRANCH_ID),
                costCentreId = uuid(parsed, COST_CENTRE_ID),
                businessLineId = uuid(parsed, BUSINESS_LINE_ID),
            )
        return ProvisionRequest(month, groupBy, filter, parsed.sort)
    }

    // ---- UC-PRL-065 ---------------------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.READ)
    @GetMapping("/benefits", produces = [MediaType.APPLICATION_JSON_VALUE])
    @Operation(operationId = "getPayrollBenefitBalances", summary = "UC-PRL-065: Every employee's benefit balances at a date")
    @Parameter(
        name = DATE,
        `in` = ParameterIn.QUERY,
        description = "ISO date; today by default",
        schema = Schema(type = "string", format = "date"),
    )
    @Parameter(name = STATUS, `in` = ParameterIn.QUERY, array = ArraySchema(schema = Schema(implementation = FileStatus::class)))
    @Parameter(name = BRANCH_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(name = COST_CENTRE_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(name = BUSINESS_LINE_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(name = "page", `in` = ParameterIn.QUERY, schema = Schema(type = "integer", minimum = "1", defaultValue = "1"))
    @Parameter(
        name = "size",
        `in` = ParameterIn.QUERY,
        schema = Schema(type = "integer", minimum = "1", maximum = "200", defaultValue = "50"),
    )
    @Parameter(
        name = "sort",
        `in` = ParameterIn.QUERY,
        description = "`employeeCode`, `aguinaldo`, `bono14`, `vacation` or `severance`, `-` for descending; default `employeeCode`",
        schema = Schema(type = "string"),
    )
    fun benefits(request: HttpServletRequest): BenefitBalanceReportResponse {
        val parsed = balanceSpec.parse(request.parameterMap)
        return balances.report(balanceFilter(parsed), parsed.sort, parsed.page, parsed.size)
    }

    @Hidden
    @RequiresPermission(PrlPermissions.READ)
    @GetMapping("/benefits", produces = [Csv.MEDIA_TYPE_VALUE])
    fun benefitsCsv(
        request: HttpServletRequest,
        session: CurrentSession,
    ): ResponseEntity<ByteArray> {
        val parsed = balanceSpec.parse(request.parameterMap)
        val filter = balanceFilter(parsed)
        return balances.csv(filter, parsed.sort, session).toResponse("saldos-de-prestaciones.csv")
    }

    private fun balanceFilter(parsed: ListRequest): BenefitBalanceFilter {
        val statuses = parsed.filter(STATUS)
        if (statuses.any { it !in FileStatus.entries.map { status -> status.name } }) throw invalidQuery(STATUS)
        return BenefitBalanceFilter(
            date = date(parsed, DATE),
            statuses = statuses,
            branchId = uuid(parsed, BRANCH_ID),
            costCentreId = uuid(parsed, COST_CENTRE_ID),
            businessLineId = uuid(parsed, BUSINESS_LINE_ID),
        )
    }

    // ---- UC-PRL-066 ---------------------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.READ)
    @GetMapping("/events")
    @Operation(operationId = "getPayrollEvents", summary = "UC-PRL-066: Payroll's event log (its audit events)")
    @Parameter(name = DATE_FROM, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "date"))
    @Parameter(name = DATE_TO, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "date"))
    @Parameter(
        name = ENTITY_TYPE,
        `in` = ParameterIn.QUERY,
        description = "Repeatable: one of payroll's entity types",
        array = ArraySchema(schema = Schema(type = "string")),
    )
    @Parameter(
        name = ENTITY_ID,
        `in` = ParameterIn.QUERY,
        description = "Needs one `entityType`",
        schema = Schema(type = "string", format = "uuid"),
    )
    @Parameter(
        name = ACTION,
        `in` = ParameterIn.QUERY,
        description = "Repeatable, at most 20",
        array = ArraySchema(schema = Schema(type = "string")),
    )
    @Parameter(name = ACTOR_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(name = SEVERITY, `in` = ParameterIn.QUERY, array = ArraySchema(schema = Schema(implementation = AuditSeverity::class)))
    @Parameter(name = "cursor", `in` = ParameterIn.QUERY, schema = Schema(type = "string"))
    @Parameter(
        name = "size",
        `in` = ParameterIn.QUERY,
        schema = Schema(type = "integer", minimum = "1", maximum = "200", defaultValue = "50"),
    )
    @Parameter(
        name = "sort",
        `in` = ParameterIn.QUERY,
        description = "`occurredAt`, `-` for descending; default `-occurredAt`",
        schema = Schema(type = "string"),
    )
    fun events(request: HttpServletRequest): PayrollEventPage {
        val query = Query(request)
        val from = query.date(DATE_FROM)
        val to = query.date(DATE_TO)
        if (from != null && to != null && ChronoUnit.DAYS.between(from, to) !in 0..MAX_RANGE_DAYS) throw invalidQuery(DATE_TO)
        val types = query.all(ENTITY_TYPE)
        if (types.any { it !in PayrollEventLog.ENTITY_TYPES }) throw invalidQuery(ENTITY_TYPE)
        val entityId = query.uuid(ENTITY_ID)
        if (entityId != null && types.distinct().size != 1) throw invalidQuery(ENTITY_ID)
        val actions = query.all(ACTION).distinct()
        if (actions.size > MAX_ACTIONS ||
            actions.any { it.isEmpty() || it.length > MAX_ACTION_LENGTH || JsonBody.hasControlCharacter(it) }
        ) {
            throw invalidQuery(ACTION)
        }
        val severities =
            query.all(SEVERITY).distinct().map { text ->
                AuditSeverity.entries.firstOrNull { it.name == text }
                    ?: throw invalidQuery(SEVERITY)
            }
        val descending =
            when (val sort = query.one(SORT)) {
                null, "-occurredAt" -> true
                "occurredAt" -> false
                else ->
                    throw ApiException(
                        GenericErrorCode.SORT_FIELD_INVALID,
                        mapOf("field" to sort.removePrefix("-"), "allowed" to listOf("occurredAt")),
                    )
            }
        val size =
            query.one(SIZE)?.let { text ->
                val n = text.toIntOrNull() ?: throw invalidQuery(SIZE)
                if (n !in 1..ListSpec.MAX_SIZE) throw ApiException(GenericErrorCode.PAGE_SIZE_INVALID, mapOf("max" to ListSpec.MAX_SIZE))
                n
            } ?: ListSpec.DEFAULT_SIZE
        val cursor = query.one(CURSOR)?.also { if (it.length > MAX_CURSOR) throw invalidQuery(CURSOR) }
        return log.page(
            PayrollEventFilter(
                dateFrom = from,
                dateTo = to,
                entityTypes = types.distinct(),
                entityId = entityId,
                actions = actions,
                actorId = query.uuid(ACTOR_ID),
                severities = severities,
                descending = descending,
                cursor = cursor,
                size = size,
            ),
        )
    }

    // ---- query --------------------------------------------------------------------------------------------------------------

    /** The query string of the log: only the parameters it takes, each single-valued unless it is repeatable. */
    private class Query(
        private val request: HttpServletRequest,
    ) {
        init {
            request.parameterMap.keys
                .sorted()
                .firstOrNull { it !in EVENT_PARAMS }
                ?.let { throw invalidQuery(it) }
        }

        fun all(name: String): List<String> {
            val values = request.parameterMap[name]?.toList().orEmpty()
            if (values.any { it.isEmpty() || JsonBody.hasControlCharacter(it) }) throw invalidQuery(name)
            return values
        }

        fun one(name: String): String? {
            val values = all(name)
            if (values.size > 1) throw invalidQuery(name)
            return values.singleOrNull()
        }

        fun uuid(name: String): UUID? = one(name)?.let { JsonBody.parseUuid(it) ?: throw invalidQuery(name) }

        fun date(name: String): LocalDate? = one(name)?.let { parseDate(it, name) }
    }

    companion object {
        private const val MONTH = "month"
        private const val GROUP_BY = "groupBy"
        private const val EMPLOYEE_ID = "employeeId"
        private const val BRANCH_ID = "branchId"
        private const val COST_CENTRE_ID = "costCentreId"
        private const val BUSINESS_LINE_ID = "businessLineId"
        private const val DATE = "date"
        private const val STATUS = "status"
        private const val DATE_FROM = "dateFrom"
        private const val DATE_TO = "dateTo"
        private const val ENTITY_TYPE = "entityType"
        private const val ENTITY_ID = "entityId"
        private const val ACTION = "action"
        private const val ACTOR_ID = "actorId"
        private const val SEVERITY = "severity"
        private const val SORT = "sort"
        private const val SIZE = "size"
        private const val CURSOR = "cursor"
        private const val MAX_RANGE_DAYS = 366L
        private const val MAX_ACTIONS = 20
        private const val MAX_ACTION_LENGTH = 80
        private const val MAX_CURSOR = 2_000
        private val EVENT_PARAMS =
            setOf(DATE_FROM, DATE_TO, ENTITY_TYPE, ENTITY_ID, ACTION, ACTOR_ID, SEVERITY, SORT, SIZE, CURSOR)
        private val DATE_FORMAT = Regex("^\\d{4}-\\d{2}-\\d{2}$")

        private fun parseDate(
            text: String,
            name: String,
        ): LocalDate {
            if (!DATE_FORMAT.matches(text)) throw invalidQuery(name)
            return try {
                LocalDate.parse(text)
            } catch (_: DateTimeParseException) {
                throw invalidQuery(name)
            }
        }

        /** A filter that is sent once at most, as text; `QUERY_PARAM_INVALID` when sent twice, empty or with a control character. */
        private fun one(
            parsed: ListRequest,
            name: String,
        ): String? {
            val values = parsed.filter(name)
            if (values.size > 1 || values.any { it.isEmpty() || JsonBody.hasControlCharacter(it) }) throw invalidQuery(name)
            return values.singleOrNull()
        }

        private fun uuid(
            parsed: ListRequest,
            name: String,
        ): UUID? = one(parsed, name)?.let { JsonBody.parseUuid(it) ?: throw invalidQuery(name) }

        private fun date(
            parsed: ListRequest,
            name: String,
        ): LocalDate? = one(parsed, name)?.let { parseDate(it, name) }
    }
}
