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

@Schema(description = "One DTE of the sales book (UC-SAL-005); a cancelled one has every amount 0")
internal data class SalesBookRow(
    val saleId: UUID,
    val saleDate: LocalDate,
    @field:Schema(allowableValues = ["FACT"]) val dteType: String,
    val dteSeries: String,
    val dteNumber: String,
    @field:Schema(description = "The internal VTA number") val number: String,
    val receiverNit: String,
    val receiverName: String,
    val cancelled: Boolean,
    @field:Schema(description = "Cents: the taxed base of the goods") val goodsBase: Long,
    @field:Schema(description = "Cents: the taxed base of the services") val servicesBase: Long,
    @field:Schema(description = "Cents: the total of an exempt sale, whose bases are then 0") val exempt: Long,
    @field:Schema(description = "Cents: 0 until exports exist") val exports: Long,
    @field:Schema(description = "Cents") val vat: Long,
    @field:Schema(description = "Cents") val total: Long,
)

@Schema(description = "The month's summary over every row, the cancelled ones counted apart and not summed")
internal data class SalesBookSummary(
    val validCount: Long,
    val cancelledCount: Long,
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
 * UC-SAL-005 (BR-REP-002, BR-INT-001, BR-SAL-011): the month's sales that obtained a DTE (`CERTIFICADO`, `ANULACION_PENDIENTE`,
 * `ANULADO`), in the book's order (the sale date, then the DTE's series and number, then the id), through `sale_book_idx`. A
 * cancelled DTE stays as a row with its amounts at 0; a sale pending certification or rejected has no DTE and is left out. One of
 * the books, so it lives here with them and reads the sales table as the inventory book reads the stock's (backend/CLAUDE.md,
 * "Modules": `reporting` only reads the modules below it).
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
        val params =
            mapOf<String, Any?>("tenant" to TenantContext.require(), "first" to month.atDay(1), "last" to month.atEndOfMonth())
        val rows =
            jdbc
                .sql(
                    "SELECT id, sale_date, fel_series, fel_number, number, receiver_nit, receiver_name, fel_status, vat_exempt, " +
                        "goods_base, services_base, vat_total, total $FROM ORDER BY sale_date, fel_series, fel_number, id" +
                        if (size != null) " LIMIT :limit OFFSET :offset" else "",
                ).params(params + if (size != null) mapOf("limit" to size + 1, "offset" to (page - 1) * size) else emptyMap())
                .query { rs, _ ->
                    val cancelled = rs.getString("fel_status") == CANCELLED
                    val exempt = rs.getBoolean("vat_exempt")
                    val live = !cancelled
                    SalesBookRow(
                        saleId = rs.getObject("id", UUID::class.java),
                        saleDate = rs.getObject("sale_date", LocalDate::class.java),
                        dteType = DTE_TYPE,
                        dteSeries = rs.getString("fel_series"),
                        dteNumber = rs.getString("fel_number"),
                        number = rs.getString("number"),
                        receiverNit = rs.getString("receiver_nit"),
                        receiverName = rs.getString("receiver_name"),
                        cancelled = cancelled,
                        goodsBase = if (live && !exempt) rs.getLong("goods_base") else 0,
                        servicesBase = if (live && !exempt) rs.getLong("services_base") else 0,
                        exempt = if (live && exempt) rs.getLong("total") else 0,
                        exports = 0,
                        vat = if (live) rs.getLong("vat_total") else 0,
                        total = if (live) rs.getLong("total") else 0,
                    )
                }.list()
        // The summary aggregated in SQL over the whole month, whatever the page (db/CLAUDE.md, "Queries").
        val summary =
            jdbc
                .sql(
                    "SELECT count(*) FILTER (WHERE fel_status <> '$CANCELLED') AS " +
                        "valid, count(*) FILTER (WHERE fel_status = '$CANCELLED') " +
                        "AS cancelled, coalesce(sum(goods_base) FILTER (WHERE fel_status <> '$CANCELLED' AND NOT vat_exempt), 0)::bigint " +
                        "AS goods, coalesce(sum(services_base) FILTER (WHERE fel_status <> '$CANCELLED' AND NOT vat_exempt), 0)::bigint " +
                        "AS services, coalesce(sum(total) FILTER (WHERE fel_status " +
                        "<> '$CANCELLED' AND vat_exempt), 0)::bigint AS exempt, " +
                        "coalesce(sum(vat_total) FILTER (WHERE fel_status <> '$CANCELLED'), 0)::bigint AS vat, " +
                        "coalesce(sum(total) FILTER (WHERE fel_status <> '$CANCELLED'), 0)::bigint AS total $FROM",
                ).params(params)
                .query { rs, _ ->
                    SalesBookSummary(
                        validCount = rs.getLong("valid"),
                        cancelledCount = rs.getLong("cancelled"),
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
            .sql("SELECT count(*) FROM (SELECT 1 $FROM LIMIT :limit) capped")
            .param("tenant", TenantContext.require())
            .param("first", month.atDay(1))
            .param("last", month.atEndOfMonth())
            .param("limit", limit + 1)
            .query(Long::class.java)
            .single()

    private companion object {
        const val DTE_TYPE = "FACT"
        const val CANCELLED = "ANULADO"

        /** The partial index's predicate repeated, so the planner proves sale_book_idx serves it. */
        const val FROM =
            "FROM sale WHERE tenant_id = :tenant AND sale_date BETWEEN :first AND :last " +
                "AND fel_status IN ('CERTIFICADO', 'ANULACION_PENDIENTE', 'ANULADO')"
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
                "NIT",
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
            "${s.validCount} vigentes · ${s.cancelledCount} anuladas",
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
