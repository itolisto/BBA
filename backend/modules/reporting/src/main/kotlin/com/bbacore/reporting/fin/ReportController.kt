package com.bbacore.reporting.fin

import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.export.Csv
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import io.swagger.v3.oas.annotations.Hidden
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.enums.ParameterIn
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
import java.time.temporal.ChronoUnit
import java.util.UUID

/**
 * UC-FIN-001..006. Each report answers JSON by default and, asked with `Accept: text/csv`, the same data as a file (the CSV handlers
 * are left out of the OpenAPI document: they are the same operation with another representation, and the web downloads them as a
 * file rather than through the generated client).
 */
@RestController
@RequestMapping("/api/v1/reports")
@Tag(name = "FIN")
internal class ReportController(
    private val statements: StatementService,
    private val books: BookService,
    private val ledgerBook: GeneralLedgerBookService,
    private val exports: ReportExports,
) {
    // ---- UC-FIN-001 -------------------------------------------------------------------------------------------------

    @RequiresPermission(RepPermissions.REPORT_READ)
    @GetMapping("/trial-balance", produces = [MediaType.APPLICATION_JSON_VALUE])
    @Operation(operationId = "getTrialBalance", summary = "UC-FIN-001: Trial balance of any dates of one fiscal year")
    @Parameter(name = FROM, `in` = ParameterIn.QUERY, required = true, schema = Schema(type = "string", format = "date"))
    @Parameter(
        name = TO,
        `in` = ParameterIn.QUERY,
        required = true,
        description = "Same year as `from`",
        schema = Schema(type = "string", format = "date"),
    )
    @Parameter(name = LEVEL, `in` = ParameterIn.QUERY, schema = Schema(type = "integer", minimum = "1", maximum = "6", defaultValue = "4"))
    @Parameter(name = REGION_ID, `in` = ParameterIn.QUERY, description = FILTER_REGION, schema = Schema(type = "string", format = "uuid"))
    @Parameter(name = BRANCH_ID, `in` = ParameterIn.QUERY, description = FILTER_BRANCH, schema = Schema(type = "string", format = "uuid"))
    @Parameter(
        name = COST_CENTER_ID,
        `in` = ParameterIn.QUERY,
        description = FILTER_COST,
        schema = Schema(type = "string", format = "uuid"),
    )
    @Parameter(
        name = BUSINESS_LINE_ID,
        `in` = ParameterIn.QUERY,
        description = FILTER_LINE,
        schema = Schema(type = "string", format = "uuid"),
    )
    @Parameter(
        name = ACCOUNTS,
        `in` = ParameterIn.QUERY,
        description = ACCOUNTS_TB,
        schema = Schema(type = "string", allowableValues = ["WITH_ACTIVITY", "ALL"], defaultValue = "WITH_ACTIVITY"),
    )
    fun trialBalance(request: HttpServletRequest): TrialBalanceResponse {
        val query = Query(request, FROM, TO, LEVEL, ACCOUNTS, *DIMENSIONS)
        val (from, to) = query.dates(oneYear = true)
        return statements.trialBalance(from, to, query.level(), query.dimensions(), query.allAccounts())
    }

    @Hidden
    @RequiresPermission(RepPermissions.REPORT_READ)
    @GetMapping("/trial-balance", produces = [Csv.MEDIA_TYPE_VALUE])
    fun trialBalanceCsv(
        request: HttpServletRequest,
        session: CurrentSession,
    ): ResponseEntity<ByteArray> {
        val query = Query(request, FROM, TO, LEVEL, ACCOUNTS, *DIMENSIONS)
        val (from, to) = query.dates(oneYear = true)
        return exports
            .trialBalance(from, to, query.level(), session, query.dimensions(), query.allAccounts())
            .toResponse("balanza-$from-$to.csv")
    }

    // ---- UC-FIN-002 -------------------------------------------------------------------------------------------------

    @RequiresPermission(RepPermissions.REPORT_READ)
    @GetMapping("/journal-book", produces = [MediaType.APPLICATION_JSON_VALUE])
    @Operation(operationId = "getJournalBook", summary = "UC-FIN-002: Journal book of a date range")
    @Parameter(name = FROM, `in` = ParameterIn.QUERY, required = true, schema = Schema(type = "string", format = "date"))
    @Parameter(
        name = TO,
        `in` = ParameterIn.QUERY,
        required = true,
        description = "At most 366 days after `from`",
        schema = Schema(type = "string", format = "date"),
    )
    @Parameter(name = CURSOR, `in` = ParameterIn.QUERY, schema = Schema(type = "string"))
    @Parameter(
        name = SIZE,
        `in` = ParameterIn.QUERY,
        schema = Schema(type = "integer", minimum = "1", maximum = "200", defaultValue = "50"),
    )
    @Parameter(name = REGION_ID, `in` = ParameterIn.QUERY, description = FILTER_REGION, schema = Schema(type = "string", format = "uuid"))
    @Parameter(name = BRANCH_ID, `in` = ParameterIn.QUERY, description = FILTER_BRANCH, schema = Schema(type = "string", format = "uuid"))
    @Parameter(
        name = COST_CENTER_ID,
        `in` = ParameterIn.QUERY,
        description = FILTER_COST,
        schema = Schema(type = "string", format = "uuid"),
    )
    @Parameter(
        name = BUSINESS_LINE_ID,
        `in` = ParameterIn.QUERY,
        description = FILTER_LINE,
        schema = Schema(type = "string", format = "uuid"),
    )
    fun journalBook(request: HttpServletRequest): JournalBookResponse {
        val query = Query(request, FROM, TO, CURSOR, SIZE, *DIMENSIONS)
        val (from, to) = query.dates()
        return books.journalBook(from, to, query.one(CURSOR), query.size(JOURNAL_PAGE), query.dimensions())
    }

    @Hidden
    @RequiresPermission(RepPermissions.REPORT_READ)
    @GetMapping("/journal-book", produces = [Csv.MEDIA_TYPE_VALUE])
    fun journalBookCsv(
        request: HttpServletRequest,
        session: CurrentSession,
    ): ResponseEntity<ByteArray> {
        val query = Query(request, FROM, TO, *DIMENSIONS)
        val (from, to) = query.dates()
        return exports.journalBook(from, to, session, query.dimensions()).toResponse("libro-diario-$from-$to.csv")
    }

    // ---- UC-FIN-003 -------------------------------------------------------------------------------------------------

    @RequiresPermission(RepPermissions.REPORT_READ)
    @GetMapping("/general-ledger", produces = [MediaType.APPLICATION_JSON_VALUE])
    @Operation(operationId = "getGeneralLedger", summary = "UC-FIN-003: General ledger of an account")
    @Parameter(name = ACCOUNT_ID, `in` = ParameterIn.QUERY, required = true, schema = Schema(type = "string", format = "uuid"))
    @Parameter(name = FROM, `in` = ParameterIn.QUERY, required = true, schema = Schema(type = "string", format = "date"))
    @Parameter(
        name = TO,
        `in` = ParameterIn.QUERY,
        required = true,
        description = "Same year as `from`",
        schema = Schema(type = "string", format = "date"),
    )
    @Parameter(name = CURSOR, `in` = ParameterIn.QUERY, schema = Schema(type = "string"))
    @Parameter(
        name = SIZE,
        `in` = ParameterIn.QUERY,
        schema = Schema(type = "integer", minimum = "1", maximum = "200", defaultValue = "100"),
    )
    @Parameter(name = REGION_ID, `in` = ParameterIn.QUERY, description = FILTER_REGION, schema = Schema(type = "string", format = "uuid"))
    @Parameter(name = BRANCH_ID, `in` = ParameterIn.QUERY, description = FILTER_BRANCH, schema = Schema(type = "string", format = "uuid"))
    @Parameter(
        name = COST_CENTER_ID,
        `in` = ParameterIn.QUERY,
        description = FILTER_COST,
        schema = Schema(type = "string", format = "uuid"),
    )
    @Parameter(
        name = BUSINESS_LINE_ID,
        `in` = ParameterIn.QUERY,
        description = FILTER_LINE,
        schema = Schema(type = "string", format = "uuid"),
    )
    fun generalLedger(request: HttpServletRequest): GeneralLedgerResponse {
        val query = Query(request, ACCOUNT_ID, FROM, TO, CURSOR, SIZE, *DIMENSIONS)
        val (from, to) = query.dates(oneYear = true)
        return books.generalLedger(query.accountId(), from, to, query.one(CURSOR), query.size(LEDGER_PAGE), query.dimensions())
    }

    @Hidden
    @RequiresPermission(RepPermissions.REPORT_READ)
    @GetMapping("/general-ledger", produces = [Csv.MEDIA_TYPE_VALUE])
    fun generalLedgerCsv(
        request: HttpServletRequest,
        session: CurrentSession,
    ): ResponseEntity<ByteArray> {
        val query = Query(request, ACCOUNT_ID, FROM, TO, *DIMENSIONS)
        val (from, to) = query.dates(oneYear = true)
        return exports.generalLedger(query.accountId(), from, to, session, query.dimensions()).toResponse("libro-mayor-$from-$to.csv")
    }

    // ---- UC-FIN-010 -------------------------------------------------------------------------------------------------

    @RequiresPermission(RepPermissions.REPORT_READ)
    @GetMapping("/general-ledger-book", produces = [MediaType.APPLICATION_JSON_VALUE])
    @Operation(operationId = "getGeneralLedgerBook", summary = "UC-FIN-010: General ledger of every account or a range of codes")
    @Parameter(name = FROM, `in` = ParameterIn.QUERY, required = true, schema = Schema(type = "string", format = "date"))
    @Parameter(
        name = TO,
        `in` = ParameterIn.QUERY,
        required = true,
        description = "Same year as `from`",
        schema = Schema(type = "string", format = "date"),
    )
    @Parameter(
        name = ACCOUNT_FROM,
        `in` = ParameterIn.QUERY,
        description = "The first account code of the range",
        schema = Schema(type = "string", pattern = "^[0-9]{1,9}$"),
    )
    @Parameter(
        name = ACCOUNT_TO,
        `in` = ParameterIn.QUERY,
        description = "The last account code of the range; a grouping code takes its descendants",
        schema = Schema(type = "string", pattern = "^[0-9]{1,9}$"),
    )
    @Parameter(name = CURSOR, `in` = ParameterIn.QUERY, schema = Schema(type = "string"))
    @Parameter(
        name = SIZE,
        `in` = ParameterIn.QUERY,
        description = "Lines of the page; an account with only its opening counts as one",
        schema = Schema(type = "integer", minimum = "1", maximum = "200", defaultValue = "100"),
    )
    @Parameter(name = REGION_ID, `in` = ParameterIn.QUERY, description = FILTER_REGION, schema = Schema(type = "string", format = "uuid"))
    @Parameter(name = BRANCH_ID, `in` = ParameterIn.QUERY, description = FILTER_BRANCH, schema = Schema(type = "string", format = "uuid"))
    @Parameter(
        name = COST_CENTER_ID,
        `in` = ParameterIn.QUERY,
        description = FILTER_COST,
        schema = Schema(type = "string", format = "uuid"),
    )
    @Parameter(
        name = BUSINESS_LINE_ID,
        `in` = ParameterIn.QUERY,
        description = FILTER_LINE,
        schema = Schema(type = "string", format = "uuid"),
    )
    @Parameter(
        name = ACCOUNTS,
        `in` = ParameterIn.QUERY,
        description = ACCOUNTS_GL,
        schema = Schema(type = "string", allowableValues = ["WITH_ACTIVITY", "ALL"], defaultValue = "WITH_ACTIVITY"),
    )
    fun generalLedgerBook(request: HttpServletRequest): GeneralLedgerBookResponse {
        val query = Query(request, FROM, TO, ACCOUNT_FROM, ACCOUNT_TO, ACCOUNTS, CURSOR, SIZE, *DIMENSIONS)
        val (from, to) = query.dates(oneYear = true)
        val (accountFrom, accountTo) = query.codes()
        return ledgerBook.page(
            from,
            to,
            accountFrom,
            accountTo,
            query.one(CURSOR),
            query.size(LEDGER_PAGE),
            query.dimensions(),
            query.allAccounts(),
        )
    }

    @Hidden
    @RequiresPermission(RepPermissions.REPORT_READ)
    @GetMapping("/general-ledger-book", produces = [Csv.MEDIA_TYPE_VALUE])
    fun generalLedgerBookCsv(
        request: HttpServletRequest,
        session: CurrentSession,
    ): ResponseEntity<ByteArray> {
        val query = Query(request, FROM, TO, ACCOUNT_FROM, ACCOUNT_TO, ACCOUNTS, *DIMENSIONS)
        val (from, to) = query.dates(oneYear = true)
        val (accountFrom, accountTo) = query.codes()
        return exports
            .generalLedgerBook(from, to, accountFrom, accountTo, session, query.dimensions(), query.allAccounts())
            .toResponse("mayor-general-$from-$to.csv")
    }

    // ---- UC-FIN-004..006 --------------------------------------------------------------------------------------------

    @RequiresPermission(RepPermissions.REPORT_READ)
    @GetMapping("/income-statement", produces = [MediaType.APPLICATION_JSON_VALUE])
    @Operation(operationId = "getIncomeStatement", summary = "UC-FIN-004: Income statement of a range of months, with a comparative")
    @Parameter(name = FROM, `in` = ParameterIn.QUERY, required = true, description = "YYYY-MM", schema = Schema(type = "string"))
    @Parameter(
        name = TO,
        `in` = ParameterIn.QUERY,
        required = true,
        description = "YYYY-MM, same year as `from`",
        schema = Schema(type = "string"),
    )
    @Parameter(
        name = COMPARE_FROM,
        `in` = ParameterIn.QUERY,
        description = "YYYY-MM, with `compareTo`: the comparative's first month (BR-FIN-010)",
        schema = Schema(type = "string"),
    )
    @Parameter(
        name = COMPARE_TO,
        `in` = ParameterIn.QUERY,
        description = "YYYY-MM, with `compareFrom`, same year, before `from`",
        schema = Schema(type = "string"),
    )
    @Parameter(name = REGION_ID, `in` = ParameterIn.QUERY, description = FILTER_REGION, schema = Schema(type = "string", format = "uuid"))
    @Parameter(name = BRANCH_ID, `in` = ParameterIn.QUERY, description = FILTER_BRANCH, schema = Schema(type = "string", format = "uuid"))
    @Parameter(
        name = COST_CENTER_ID,
        `in` = ParameterIn.QUERY,
        description = FILTER_COST,
        schema = Schema(type = "string", format = "uuid"),
    )
    @Parameter(
        name = BUSINESS_LINE_ID,
        `in` = ParameterIn.QUERY,
        description = FILTER_LINE,
        schema = Schema(type = "string", format = "uuid"),
    )
    fun incomeStatement(request: HttpServletRequest): IncomeStatementResponse {
        val query = Query(request, FROM, TO, COMPARE_FROM, COMPARE_TO, *DIMENSIONS)
        val (from, to) = query.months()
        return statements.incomeStatement(from, to, query.compareMonths(from), query.dimensions())
    }

    @Hidden
    @RequiresPermission(RepPermissions.REPORT_READ)
    @GetMapping("/income-statement", produces = [Csv.MEDIA_TYPE_VALUE])
    fun incomeStatementCsv(
        request: HttpServletRequest,
        session: CurrentSession,
    ): ResponseEntity<ByteArray> {
        val query = Query(request, FROM, TO, COMPARE_FROM, COMPARE_TO, *DIMENSIONS)
        val (from, to) = query.months()
        return exports
            .incomeStatement(from, to, query.compareMonths(from), session, query.dimensions())
            .toResponse("estado-de-resultados-$from-$to.csv")
    }

    @RequiresPermission(RepPermissions.REPORT_READ)
    @GetMapping("/balance-sheet", produces = [MediaType.APPLICATION_JSON_VALUE])
    @Operation(operationId = "getBalanceSheet", summary = "UC-FIN-005: Balance sheet as of the end of a month, with a comparative")
    @Parameter(name = AS_OF, `in` = ParameterIn.QUERY, required = true, description = "YYYY-MM", schema = Schema(type = "string"))
    @Parameter(name = LEVEL, `in` = ParameterIn.QUERY, schema = Schema(type = "integer", minimum = "1", maximum = "6", defaultValue = "4"))
    @Parameter(
        name = COMPARE_AS_OF,
        `in` = ParameterIn.QUERY,
        description = "YYYY-MM, before `asOf`: the comparative's month (BR-FIN-010)",
        schema = Schema(type = "string"),
    )
    @Parameter(name = REGION_ID, `in` = ParameterIn.QUERY, description = FILTER_REGION, schema = Schema(type = "string", format = "uuid"))
    @Parameter(name = BRANCH_ID, `in` = ParameterIn.QUERY, description = FILTER_BRANCH, schema = Schema(type = "string", format = "uuid"))
    @Parameter(
        name = COST_CENTER_ID,
        `in` = ParameterIn.QUERY,
        description = FILTER_COST,
        schema = Schema(type = "string", format = "uuid"),
    )
    @Parameter(
        name = BUSINESS_LINE_ID,
        `in` = ParameterIn.QUERY,
        description = FILTER_LINE,
        schema = Schema(type = "string", format = "uuid"),
    )
    fun balanceSheet(request: HttpServletRequest): BalanceSheetResponse {
        val query = Query(request, AS_OF, LEVEL, COMPARE_AS_OF, *DIMENSIONS)
        val asOf = query.month(AS_OF)
        return statements.balanceSheet(asOf, query.level(), query.compareAsOf(asOf), query.dimensions())
    }

    @Hidden
    @RequiresPermission(RepPermissions.REPORT_READ)
    @GetMapping("/balance-sheet", produces = [Csv.MEDIA_TYPE_VALUE])
    fun balanceSheetCsv(
        request: HttpServletRequest,
        session: CurrentSession,
    ): ResponseEntity<ByteArray> {
        val query = Query(request, AS_OF, LEVEL, COMPARE_AS_OF, *DIMENSIONS)
        val asOf = query.month(AS_OF)
        return exports
            .balanceSheet(asOf, query.level(), query.compareAsOf(asOf), session, query.dimensions())
            .toResponse("balance-general-$asOf.csv")
    }

    @RequiresPermission(RepPermissions.REPORT_READ)
    @GetMapping("/equity-changes", produces = [MediaType.APPLICATION_JSON_VALUE])
    @Operation(operationId = "getEquityChanges", summary = "UC-FIN-006: Changes in equity of a range of months")
    @Parameter(name = FROM, `in` = ParameterIn.QUERY, required = true, description = "YYYY-MM", schema = Schema(type = "string"))
    @Parameter(
        name = TO,
        `in` = ParameterIn.QUERY,
        required = true,
        description = "YYYY-MM, same year as `from`",
        schema = Schema(type = "string"),
    )
    @Parameter(name = REGION_ID, `in` = ParameterIn.QUERY, description = FILTER_REGION, schema = Schema(type = "string", format = "uuid"))
    @Parameter(name = BRANCH_ID, `in` = ParameterIn.QUERY, description = FILTER_BRANCH, schema = Schema(type = "string", format = "uuid"))
    @Parameter(
        name = COST_CENTER_ID,
        `in` = ParameterIn.QUERY,
        description = FILTER_COST,
        schema = Schema(type = "string", format = "uuid"),
    )
    @Parameter(
        name = BUSINESS_LINE_ID,
        `in` = ParameterIn.QUERY,
        description = FILTER_LINE,
        schema = Schema(type = "string", format = "uuid"),
    )
    fun equityChanges(request: HttpServletRequest): EquityChangesResponse {
        val query = Query(request, FROM, TO, *DIMENSIONS)
        val (from, to) = query.months()
        return statements.equityChanges(from, to, query.dimensions())
    }

    @Hidden
    @RequiresPermission(RepPermissions.REPORT_READ)
    @GetMapping("/equity-changes", produces = [Csv.MEDIA_TYPE_VALUE])
    fun equityChangesCsv(
        request: HttpServletRequest,
        session: CurrentSession,
    ): ResponseEntity<ByteArray> {
        val query = Query(request, FROM, TO, *DIMENSIONS)
        val (from, to) = query.months()
        return exports.equityChanges(from, to, session, query.dimensions()).toResponse("cambios-en-el-patrimonio-$from-$to.csv")
    }

    /** The query string of a report: only the parameters the endpoint takes, each once, each in its format (the use cases' E1). */
    private class Query(
        private val request: HttpServletRequest,
        vararg accepted: String,
    ) {
        init {
            request.parameterMap.keys
                .sorted()
                .firstOrNull { it !in accepted }
                ?.let { throw invalid(it) }
        }

        fun one(name: String): String? {
            val values = request.parameterMap[name] ?: return null
            if (values.size != 1 || JsonBody.hasControlCharacter(values[0])) throw invalid(name)
            return values[0]
        }

        private fun required(name: String): String = one(name)?.takeIf { it.isNotEmpty() } ?: throw invalid(name)

        fun month(name: String): YearMonth {
            val text = required(name)
            if (!MONTH.matches(text)) throw invalid(name)
            return runCatching { YearMonth.parse(text) }.getOrElse { throw invalid(name) }
        }

        /** `from` and `to` as months of one fiscal year, in order. */
        fun months(): Pair<YearMonth, YearMonth> {
            val from = month(FROM)
            val to = month(TO)
            if (from.isAfter(to)) throw invalid(FROM)
            if (from.year != to.year) throw invalid(TO)
            return from to to
        }

        /**
         * `compareFrom` and `compareTo` of an income statement starting at [from] (BR-FIN-010): both or neither, months of one fiscal
         * year in order, the last before [from]. Null when neither is given.
         */
        fun compareMonths(from: YearMonth): Pair<YearMonth, YearMonth>? {
            val given = listOf(COMPARE_FROM, COMPARE_TO).filter { one(it) != null }
            if (given.isEmpty()) return null
            if (given.size == 1) throw invalid(if (given.single() == COMPARE_FROM) COMPARE_TO else COMPARE_FROM)
            val compareFrom = month(COMPARE_FROM)
            val compareTo = month(COMPARE_TO)
            if (compareFrom.isAfter(compareTo)) throw invalid(COMPARE_FROM)
            if (compareFrom.year != compareTo.year || !compareTo.isBefore(from)) throw invalid(COMPARE_TO)
            return compareFrom to compareTo
        }

        /** `compareAsOf` of a balance sheet as of [asOf] (BR-FIN-010): a month before it, or null when not given. */
        fun compareAsOf(asOf: YearMonth): YearMonth? {
            if (one(COMPARE_AS_OF) == null) return null
            return month(COMPARE_AS_OF).takeIf { it.isBefore(asOf) } ?: throw invalid(COMPARE_AS_OF)
        }

        private fun date(name: String): LocalDate {
            val text = required(name)
            if (!DATE.matches(text)) throw invalid(name)
            return runCatching { LocalDate.parse(text) }.getOrElse { throw invalid(name) }
        }

        /**
         * `from` and `to` as dates in order, at most 366 days apart. With [oneYear] both are in one fiscal year: a balance that runs
         * across a year end would carry income and expenses into the next year, against BR-FIN-007.
         */
        fun dates(oneYear: Boolean = false): Pair<LocalDate, LocalDate> {
            val from = date(FROM)
            val to = date(TO)
            if (from.isAfter(to)) throw invalid(FROM)
            if (ChronoUnit.DAYS.between(from, to) >= MAX_DAYS) throw invalid(TO)
            if (oneYear && from.year != to.year) throw invalid(TO)
            return from to to
        }

        fun level(): Int =
            one(LEVEL)?.let { it.toIntOrNull()?.takeIf { n -> n in 1..StatementService.MAX_LEVEL } ?: throw invalid(LEVEL) }
                ?: StatementService.DEFAULT_LEVEL

        fun size(default: Int): Int =
            one(SIZE)?.let {
                val n = it.toIntOrNull() ?: throw invalid(SIZE)
                if (n !in 1..MAX_SIZE) throw ApiException(GenericErrorCode.PAGE_SIZE_INVALID, mapOf("max" to MAX_SIZE))
                n
            } ?: default

        fun accountId(): UUID = JsonBody.parseUuid(required(ACCOUNT_ID)) ?: throw invalid(ACCOUNT_ID)

        /** The four optional dimension filters of BR-FIN-016, each an id; one that is not an id is refused. */
        fun dimensions(): DimensionFilter = DimensionFilter(uuid(REGION_ID), uuid(BRANCH_ID), uuid(COST_CENTER_ID), uuid(BUSINESS_LINE_ID))

        private fun uuid(name: String): UUID? = one(name)?.let { JsonBody.parseUuid(it) ?: throw invalid(name) }

        /**
         * `accountFrom` and `accountTo` of a range of codes (BR-FIN-011), each optional; `accountFrom` above `accountTo` is refused
         * unless it lies under it (`111020101` to `111`).
         */
        fun allAccounts(): Boolean =
            when (one(ACCOUNTS)) {
                null, WITH_ACTIVITY -> false
                ALL -> true
                else -> throw invalid(ACCOUNTS)
            }

        fun codes(): Pair<String?, String?> {
            val accountFrom = code(ACCOUNT_FROM)
            val accountTo = code(ACCOUNT_TO)
            if (accountFrom != null && accountTo != null && accountFrom > accountTo && !accountFrom.startsWith(accountTo)) {
                throw invalid(ACCOUNT_FROM)
            }
            return accountFrom to accountTo
        }

        private fun code(name: String): String? = one(name)?.also { if (!CODE.matches(it)) throw invalid(name) }

        private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))
    }

    private companion object {
        const val FROM = "from"
        const val TO = "to"
        const val AS_OF = "asOf"
        const val COMPARE_FROM = "compareFrom"
        const val COMPARE_TO = "compareTo"
        const val COMPARE_AS_OF = "compareAsOf"
        const val LEVEL = "level"
        const val CURSOR = "cursor"
        const val SIZE = "size"
        const val ACCOUNT_ID = "accountId"
        const val ACCOUNTS = "accounts"
        const val WITH_ACTIVITY = "WITH_ACTIVITY"
        const val ALL = "ALL"
        const val ACCOUNT_FROM = "accountFrom"
        const val ACCOUNT_TO = "accountTo"
        const val REGION_ID = "regionId"
        const val BRANCH_ID = "branchId"
        const val COST_CENTER_ID = "costCenterId"
        const val BUSINESS_LINE_ID = "businessLineId"
        const val ACCOUNTS_TB =
            "WITH_ACTIVITY (default): the accounts with a figure; ALL: every account at the level that a posting account reaches, " +
                "idle and inactive ones with zeros (BR-FIN-003)"
        const val ACCOUNTS_GL =
            "WITH_ACTIVITY (default): the accounts with an opening or a line; ALL: every posting account of the range, any status, " +
                "an idle one as a block with `idle` true (BR-FIN-011)"
        const val FILTER_REGION = "Only the lines of the branches of this region (BR-FIN-016)"
        const val FILTER_BRANCH = "Only the lines of this branch (BR-FIN-016)"
        const val FILTER_COST = "Only the lines of this cost centre (BR-FIN-016)"
        const val FILTER_LINE = "Only the lines of this business line (BR-FIN-016)"
        val DIMENSIONS = arrayOf(REGION_ID, BRANCH_ID, COST_CENTER_ID, BUSINESS_LINE_ID)
        const val JOURNAL_PAGE = 50
        const val LEDGER_PAGE = 100
        const val MAX_SIZE = 200
        const val MAX_DAYS = 366L
        val MONTH = Regex("^\\d{4}-\\d{2}$")
        val DATE = Regex("^\\d{4}-\\d{2}-\\d{2}$")
        val CODE = Regex("^[0-9]{1,9}$")
    }
}
