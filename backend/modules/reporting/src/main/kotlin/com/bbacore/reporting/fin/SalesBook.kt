package com.bbacore.reporting.fin

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.export.Csv
import com.bbacore.platform.api.list.ListSpec
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.time.BusinessDate
import io.swagger.v3.oas.annotations.Hidden
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.enums.ParameterIn
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletRequest
import org.springframework.beans.factory.annotation.Value
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController
import java.time.Clock
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID

@Schema(
    description =
        "One row of the sales book (UC-SAL-005): a DTE booked in the month, a cancelled one with every amount 0; or a reversal row, " +
            "the cancellation in the month of a DTE booked in an earlier one, with every amount negated (slice 13b, provisional a-73)",
)
internal data class SalesBookRow(
    val saleId: UUID,
    @field:Schema(description = "The sale's own date, the DTE's") val saleDate: LocalDate,
    @field:Schema(
        description =
            "The day the row is booked: the sale's entry date (its own date unless it was recorded after its month closed, " +
                "BR-JRN-018) while that month was open at the certification, else the day it was certified; for a reversal row, " +
                "the cancellation's date",
    )
    val bookedOn: LocalDate,
    @field:Schema(description = "A reversal row: the cancellation, in this month, of a DTE an earlier month's book declared (BR-JRN-019)")
    val reversal: Boolean,
    @field:Schema(allowableValues = ["FACT", "NCRE", "NDEB"]) val dteType: String,
    val dteSeries: String,
    val dteNumber: String,
    @field:Schema(description = "The internal VTA number") val number: String,
    @field:Schema(description = "The receiver's NIT, CUI or `CF`, as the DTE names it") val receiverNit: String,
    @field:Schema(
        description = "What receiverNit holds: a NIT, a person's CUI (T-AR, BR-CLI-002) or the consumer final's CF",
        allowableValues = ["NIT", "CUI", "CF"],
    ) val receiverIdKind: String,
    val receiverName: String,
    val cancelled: Boolean,
    @field:Schema(description = "Cents: the taxed base of the goods") val goodsBase: Long,
    @field:Schema(description = "Cents: the taxed base of the services") val servicesBase: Long,
    @field:Schema(description = "Cents: the total of an exempt sale, whose bases are then 0") val exempt: Long,
    @field:Schema(description = "Cents: 0 until exports exist") val exports: Long,
    @field:Schema(description = "Cents") val vat: Long,
    @field:Schema(description = "Cents") val total: Long,
)

@Schema(
    description =
        "The month's summary over every row, the cancelled ones counted apart and not summed; a reversal row counted apart and " +
            "subtracted",
)
internal data class SalesBookSummary(
    val validCount: Long,
    val cancelledCount: Long,
    @field:Schema(description = "The reversal rows: cancellations in the month of DTEs booked in an earlier month") val reversalCount: Long,
    val goodsBase: Long,
    val servicesBase: Long,
    val exempt: Long,
    val exports: Long,
    val vat: Long,
    val total: Long,
)

@Schema(description = "UC-SAL-005: the sales book of a month")
internal data class SalesBookResponse(
    val items: List<SalesBookRow>,
    val summary: SalesBookSummary,
    val page: PageInfo,
)

/**
 * UC-SAL-005 (BR-REP-002, BR-INT-001, BR-SAL-011): the sales that obtained a DTE (`CERTIFICADO`, `ANULACION_PENDIENTE`,
 * `ANULADO`) booked in the month, and the reversal rows of those booked earlier and cancelled in it ([BOOK], slice 13b), in the
 * book's order. A DTE cancelled within its book month stays as a row with its amounts at 0; a sale pending certification or
 * rejected has no DTE and is left out. One of the books, so it lives here with them and reads the sales table as the inventory
 * book reads the stock's (backend/CLAUDE.md, "Modules": `reporting` only reads the modules below it).
 */
@Service
internal class SalesBookService(
    private val jdbc: JdbcClient,
) {
    /** One snapshot for the rows and the summary. [size] null reads every row (the CSV). */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun book(
        month: YearMonth,
        page: Int,
        size: Int?,
    ): SalesBookResponse {
        val params = params(month)
        val rows =
            jdbc
                .sql(rowsSql(paged = size != null))
                .params(
                    params +
                        if (size != null) {
                            mapOf("limit" to size + 1, "offset" to (page - 1) * size, "window" to (page - 1) * size + size + 1)
                        } else {
                            emptyMap()
                        },
                ).query { rs, _ ->
                    val cancelled = rs.getBoolean("cancelled")
                    val reversal = rs.getBoolean("reversal")
                    val dteType = rs.getString("dte_type")
                    // A reversal row and a credit note (NCRE, slice 15d) subtract: a note is a negative row of its own month.
                    val sign = if (reversal || dteType == NOTE_TYPE) -1L else 1L
                    val exempt = rs.getBoolean("vat_exempt")
                    val live = !cancelled
                    SalesBookRow(
                        saleId = rs.getObject("id", UUID::class.java),
                        saleDate = rs.getObject("sale_date", LocalDate::class.java),
                        bookedOn = rs.getObject("booked_on", LocalDate::class.java),
                        reversal = reversal,
                        dteType = dteType,
                        dteSeries = rs.getString("fel_series"),
                        dteNumber = rs.getString("fel_number"),
                        number = rs.getString("number"),
                        receiverNit = rs.getString("receiver_nit"),
                        receiverIdKind = rs.getString("receiver_id_kind"),
                        receiverName = rs.getString("receiver_name"),
                        cancelled = cancelled,
                        goodsBase = if (live && !exempt) sign * rs.getLong("goods_base") else 0,
                        servicesBase = if (live && !exempt) sign * rs.getLong("services_base") else 0,
                        exempt = if (live && exempt) sign * rs.getLong("total") else 0,
                        exports = 0,
                        vat = if (live) sign * rs.getLong("vat_total") else 0,
                        total = if (live) sign * rs.getLong("total") else 0,
                    )
                }.list()
        // The summary aggregated in SQL over the whole month, whatever the page (db/CLAUDE.md, "Queries").
        val summary =
            jdbc
                .sql(SUMMARY_SQL)
                .params(params)
                .query { rs, _ ->
                    SalesBookSummary(
                        validCount = rs.getLong("valid"),
                        cancelledCount = rs.getLong("cancelled"),
                        reversalCount = rs.getLong("reversals"),
                        goodsBase = rs.getLong("goods"),
                        servicesBase = rs.getLong("services"),
                        exempt = rs.getLong("exempt"),
                        exports = 0,
                        vat = rs.getLong("vat"),
                        total = rs.getLong("total"),
                    )
                }.single()
        val items = if (size != null) rows.take(size) else rows
        return SalesBookResponse(items, summary, PageInfo(size = size ?: items.size, hasNext = size != null && rows.size > size))
    }

    /** The month's rows, counted up to one past [limit] (the CSV's cap, E2). */
    @Transactional(readOnly = true)
    fun count(
        month: YearMonth,
        limit: Int,
    ): Long =
        jdbc
            .sql("SELECT count(*) FROM (SELECT 1 FROM ($BOOK) k LIMIT :limit) capped")
            .params(params(month) + mapOf("limit" to limit + 1))
            .query(Long::class.java)
            .single()

    private fun params(month: YearMonth): Map<String, Any?> =
        mapOf("tenant" to TenantContext.require(), "first" to month.atDay(1), "last" to month.atEndOfMonth())

    internal companion object {
        const val DTE_TYPE = "FACT"
        const val NOTE_TYPE = "NCRE"

        private const val COLUMNS =
            "s.id, s.sale_date, s.fel_series, s.fel_number, s.number, s.receiver_nit, s.receiver_id_kind, s.receiver_name, " +
                "s.vat_exempt, s.goods_base, s.services_base, s.vat_total, s.total, 'FACT' AS dte_type"

        /** [BOOK]'s columns, named in every read of it (db/CLAUDE.md, "Queries": no `SELECT *`). */
        private const val BOOK_COLUMNS =
            "id, sale_date, fel_series, fel_number, number, receiver_nit, receiver_id_kind, receiver_name, vat_exempt, goods_base, " +
                "services_base, vat_total, total, dte_type, booked_on, reversal, cancelled"

        /** Cancelled within its book month (a reversal by the month's end): an "Anulada" row with every amount 0, as before 13b. */
        private const val CANCELLED =
            "(s.fel_status = 'ANULADO' AND EXISTS (SELECT 1 FROM journal_entry e JOIN journal_entry r ON r.tenant_id = e.tenant_id " +
                "AND r.id = e.reversed_by WHERE e.tenant_id = s.tenant_id AND e.id = s.entry_id AND r.entry_date <= :last))"

        /**
         * The month's rows (slice 13b, provisional until the accountant answers a-73), read only from facts written once, so that a
         * closed month's book never changes, a reopening of an earlier month included (ADR-0023 amendment 3). 1. The DTEs booked in
         * the month (`sale.book_date`, written at the certification: the entry's date while its month was open, else the day
         * certified), through `sale_book_date_idx`. 2. The reversal rows: a DTE booked in an earlier month and cancelled in this one
         * (BR-JRN-019, ADR-0023 amendment 2), through `journal_entry_reversal_idx`. A sale with no DTE (pending, rejected) has no
         * `book_date` and is in neither. Within its book month a cancelled DTE is a row at 0, as before. This is the booked part of [BOOK]
         * (the paged read uses it as it is; [BOOKED_UNCANCELLED] and [BOOKED_CANCELLED] are it split for the whole-month reads).
         */
        private const val BOOKED =
            "SELECT $COLUMNS, s.book_date AS booked_on, false AS reversal, $CANCELLED AS cancelled FROM sale s " +
                "WHERE s.tenant_id = :tenant AND s.book_date IS NOT NULL AND s.book_date BETWEEN :first AND :last"

        /**
         * [BOOKED] read whole (the summary, the count, the unpaged book), split by the DTE's status so that [CANCELLED]'s `EXISTS` is
         * costed only for the cancelled DTEs, which are few: left in one branch, the planner costs that sublink for every booked sale,
         * the estimate of a busy month crossed `jit_inline_above_cost` and the summary went from 10 ms to 227 ms, 217 of them JIT
         * (ReportPlanTest; the same reading as V20261207150300's). The rows are those of [BOOKED]: a DTE not cancelled has
         * `cancelled` false, which is all [CANCELLED] answers for it.
         */
        private const val BOOKED_UNCANCELLED =
            "SELECT $COLUMNS, s.book_date AS booked_on, false AS reversal, false AS cancelled FROM sale s " +
                "WHERE s.tenant_id = :tenant AND s.book_date IS NOT NULL AND s.book_date BETWEEN :first AND :last " +
                "AND s.fel_status IS DISTINCT FROM 'ANULADO'"

        private const val BOOKED_CANCELLED =
            "SELECT $COLUMNS, s.book_date, false, $CANCELLED FROM sale s " +
                "WHERE s.tenant_id = :tenant AND s.book_date IS NOT NULL AND s.book_date BETWEEN :first AND :last " +
                "AND s.fel_status = 'ANULADO'"

        /** [BOOK]'s last branch: the reversal rows of the month (few). */
        private const val REVERSALS =
            "SELECT $COLUMNS, r.entry_date, true, false FROM journal_entry r " +
                "JOIN sale s ON s.tenant_id = r.tenant_id AND s.entry_id = r.reversal_of " +
                "WHERE r.tenant_id = :tenant AND r.type = 'RV' AND r.entry_date BETWEEN :first AND :last " +
                "AND s.tenant_id = :tenant AND s.fel_status = 'ANULADO' AND s.book_date < :first"

        /**
         * The credit notes (NCRE, slice 15d) booked in the month, through `sale_note_book_idx`: a note is a row of its own, a negative
         * one (the reader signs it), its bases the sum of its lines' by the kind of the sale line they credit. A note cancelled within
         * its month stays as a row at 0, as a sale does; a note cancelled later never occurs (BR-SAL-043: the window is its month).
         */
        private const val NOTES =
            "SELECT n.id, n.note_date, n.fel_series, n.fel_number, n.number, n.receiver_nit, n.receiver_id_kind, n.receiver_name, " +
                "s.vat_exempt, " +
                "CASE WHEN s.vat_exempt THEN 0 ELSE (SELECT coalesce(sum(x.base), 0) FROM sale_note_line x JOIN sale_line l " +
                "ON l.tenant_id = x.tenant_id AND l.sale_id = x.sale_id AND l.line_no = x.sale_line_no " +
                "WHERE x.tenant_id = n.tenant_id AND x.note_id = n.id AND l.product_kind <> 'SERVICIO') END::bigint, " +
                "CASE WHEN s.vat_exempt THEN 0 ELSE (SELECT coalesce(sum(x.base), 0) FROM sale_note_line x JOIN sale_line l " +
                "ON l.tenant_id = x.tenant_id AND l.sale_id = x.sale_id AND l.line_no = x.sale_line_no " +
                "WHERE x.tenant_id = n.tenant_id AND x.note_id = n.id AND l.product_kind = 'SERVICIO') END::bigint, " +
                "n.vat, n.total, CASE n.type WHEN 'NDV' THEN 'NDEB' ELSE 'NCRE' END, n.book_date, false, n.fel_status = 'ANULADO' " +
                "FROM sale_note n JOIN sale s ON s.tenant_id = n.tenant_id AND s.id = n.sale_id " +
                "WHERE n.tenant_id = :tenant AND n.book_date IS NOT NULL AND n.book_date BETWEEN :first AND :last"

        /** The month's rows: [BOOKED] (as [BOOKED_UNCANCELLED] and [BOOKED_CANCELLED]), then [REVERSALS], then [NOTES]. */
        const val BOOK = "$BOOKED_UNCANCELLED UNION ALL $BOOKED_CANCELLED UNION ALL $REVERSALS UNION ALL $NOTES"

        /**
         * The book's order: the day booked, then the DTE's series and number, then the id; `sale_book_date_idx`'s, so a page reads
         * the month's DTEs in index order and only sorts its few reversal rows. A DTE and its reversal row are never in one month
         * (the reversal row only when the DTE was booked in an earlier one), so no key orders them.
         */
        private const val ORDER = "booked_on, fel_series, fel_number, id"

        /** The rows of [BOOK] in the book's order, one page plus one row when [paged] (`:limit`, `:offset`). */
        fun rowsSql(paged: Boolean): String =
            if (paged) {
                // The booked DTEs read in `sale_book_date_idx`'s order up to the page's end (`:window`, offset plus limit), so a
                // busy month's page never reads, nor tells cancelled, the whole month: measured by ReportPlanTest.
                "SELECT $BOOK_COLUMNS FROM (($BOOKED ORDER BY s.book_date, s.fel_series, s.fel_number, s.id LIMIT :window) " +
                    "UNION ALL $REVERSALS UNION ALL $NOTES) k ORDER BY $ORDER LIMIT :limit OFFSET :offset"
            } else {
                "SELECT $BOOK_COLUMNS FROM ($BOOK) k ORDER BY $ORDER"
            }

        /** The month's summary over [BOOK]: the reversal rows counted apart and subtracted, the cancelled ones counted, not summed. */
        const val SUMMARY_SQL =
            "SELECT count(*) FILTER (WHERE NOT cancelled AND NOT reversal) AS valid, count(*) FILTER (WHERE cancelled) AS " +
                "cancelled, count(*) FILTER (WHERE reversal) AS reversals, " +
                "coalesce(sum(sign * goods_base) FILTER (WHERE NOT cancelled AND NOT vat_exempt), 0)::bigint AS goods, " +
                "coalesce(sum(sign * services_base) FILTER (WHERE NOT cancelled AND NOT vat_exempt), 0)::bigint AS services, " +
                "coalesce(sum(sign * total) FILTER (WHERE NOT cancelled AND vat_exempt), 0)::bigint AS exempt, " +
                "coalesce(sum(sign * vat_total) FILTER (WHERE NOT cancelled), 0)::bigint AS vat, " +
                "coalesce(sum(sign * total) FILTER (WHERE NOT cancelled), 0)::bigint AS total " +
                "FROM (SELECT vat_exempt, goods_base, services_base, vat_total, total, reversal, cancelled, " +
                "CASE WHEN reversal OR dte_type = 'NCRE' THEN -1 ELSE 1 END AS sign FROM ($BOOK) k) b"
    }
}

/** UC-SAL-005 A1 as a file: the whole month and its summary, audited as `report.export` in the transaction that read it. */
@Service
internal class SalesBookExport(
    private val books: SalesBookService,
    private val audit: AuditWriter,
    @Value("\${bba.reports.csv-max-lines:50000}") private val csvMaxLines: Int,
) {
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    fun book(
        month: YearMonth,
        session: CurrentSession,
    ): Csv {
        if (books.count(month, csvMaxLines) > csvMaxLines) {
            throw ApiException(FinErrorCode.FIN_EXPORT_TOO_LARGE, mapOf("max" to csvMaxLines)) // E2
        }
        val book = books.book(month, 1, null)
        val csv =
            Csv().row(
                "Fecha",
                "Tipo Doc.",
                "Serie",
                "Número",
                "Interno",
                "Registrada",
                "Reversión",
                "Documento",
                "NIT o CUI",
                "Cliente",
                "Estado",
                "Bienes",
                "Servicios",
                "Exentas",
                "Exportación",
                "IVA",
                "Total",
            )
        book.items.forEach {
            csv.row(
                it.saleDate.toString(),
                it.dteType,
                it.dteSeries,
                it.dteNumber,
                it.number,
                it.bookedOn.toString(),
                if (it.reversal) "Sí" else "No",
                it.receiverIdKind,
                it.receiverNit,
                it.receiverName,
                if (it.cancelled) "Anulada" else "Vigente",
                Csv.money(it.goodsBase),
                Csv.money(it.servicesBase),
                Csv.money(it.exempt),
                Csv.money(it.exports),
                Csv.money(it.vat),
                Csv.money(it.total),
            )
        }
        val s = book.summary
        csv.row(
            "Totales",
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            "${s.validCount} vigentes · ${s.cancelledCount} anuladas · ${s.reversalCount} reversiones",
            null,
            Csv.money(s.goodsBase),
            Csv.money(s.servicesBase),
            Csv.money(s.exempt),
            Csv.money(s.exports),
            Csv.money(s.vat),
            Csv.money(s.total),
        )
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "report.export",
                entityType = "report",
                entityId = null,
                after = mapOf("report" to "sales-book", "format" to "csv", "year" to month.year, "month" to month.monthValue),
            ),
        )
        return csv
    }
}

/** UC-SAL-005, tagged with its use case's module (the tag is the use-case prefix, not the Kotlin module). */
@RestController
@Tag(name = "SAL")
internal class SalesBookController(
    private val books: SalesBookService,
    private val exports: SalesBookExport,
    private val clock: Clock,
) {
    @RequiresPermission(RepPermissions.REPORT_READ)
    @GetMapping(PATH, produces = [MediaType.APPLICATION_JSON_VALUE])
    @Operation(operationId = "getSalesBook", summary = "UC-SAL-005: Sales book of a month")
    @Parameter(name = YEAR, `in` = ParameterIn.QUERY, required = true, schema = Schema(type = "integer", minimum = "2026"))
    @Parameter(name = MONTH, `in` = ParameterIn.QUERY, required = true, schema = Schema(type = "integer", minimum = "1", maximum = "12"))
    @Parameter(name = PAGE, `in` = ParameterIn.QUERY, schema = Schema(type = "integer", minimum = "1", defaultValue = "1"))
    @Parameter(
        name = SIZE,
        `in` = ParameterIn.QUERY,
        schema = Schema(type = "integer", minimum = "1", maximum = "200", defaultValue = "50"),
    )
    fun book(request: HttpServletRequest): SalesBookResponse {
        val params = Params(request, YEAR, MONTH, PAGE, SIZE)
        return books.book(params.month(), params.page(), params.size())
    }

    @Hidden
    @RequiresPermission(RepPermissions.REPORT_READ)
    @GetMapping(PATH, produces = [Csv.MEDIA_TYPE_VALUE])
    fun bookCsv(
        request: HttpServletRequest,
        session: CurrentSession,
    ): ResponseEntity<ByteArray> {
        val month = Params(request, YEAR, MONTH).month()
        return exports.book(month, session).toResponse("libro-de-ventas-${month.year}-${"%02d".format(month.monthValue)}.csv")
    }

    /** The query string: only [accepted] names, each once (a `sort` is refused: the order is the book's). */
    private inner class Params(
        request: HttpServletRequest,
        vararg accepted: String,
    ) {
        private val map: Map<String, Array<String>> = request.parameterMap

        init {
            map.keys
                .sorted()
                .firstOrNull { it !in accepted }
                ?.let { throw invalid(it) }
            map.entries.firstOrNull { it.value.size != 1 }?.let { throw invalid(it.key) }
        }

        private fun one(name: String): String? = map[name]?.single()

        /** E1: a month from January 2026 to the current one (Guatemala). */
        fun month(): YearMonth {
            val year = one(YEAR)?.takeIf { INTEGER.matches(it) }?.toIntOrNull() ?: throw invalid(YEAR)
            val month = one(MONTH)?.takeIf { INTEGER.matches(it) }?.toIntOrNull()?.takeIf { it in 1..12 } ?: throw invalid(MONTH)
            val current = YearMonth.from(BusinessDate.today(clock))
            if (year < FIRST.year || year > current.year) throw invalid(YEAR)
            val value = YearMonth.of(year, month)
            if (value.isBefore(FIRST) || value.isAfter(current)) throw invalid(MONTH)
            return value
        }

        fun page(): Int = one(PAGE)?.let { it.toIntOrNull()?.takeIf { n -> n in 1..ListSpec.MAX_PAGE } ?: throw invalid(PAGE) } ?: 1

        fun size(): Int {
            val text = one(SIZE) ?: return ListSpec.DEFAULT_SIZE
            val n = text.toIntOrNull() ?: throw invalid(SIZE)
            if (n !in 1..ListSpec.MAX_SIZE) throw ApiException(GenericErrorCode.PAGE_SIZE_INVALID, mapOf("max" to ListSpec.MAX_SIZE))
            return n
        }
    }

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    private companion object {
        const val PATH = "/api/v1/reports/sales-book"
        const val YEAR = "year"
        const val MONTH = "month"
        const val PAGE = "page"
        const val SIZE = "size"
        val FIRST: YearMonth = YearMonth.of(2026, 1)
        val INTEGER = Regex("^[0-9]{1,4}$")
    }
}
