package com.bbacore.reporting.rep

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.export.Csv
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.reporting.fin.FinErrorCode
import com.bbacore.reporting.fin.RepPermissions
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
import java.sql.ResultSet
import java.time.Clock
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID

@Schema(
    description =
        "One live supplier invoice of the purchases book (UC-REP-001, BR-REP-004). " +
            "goodsBase + servicesBase + fixedAssetsBase + vat + noCredit + smallTaxpayer = total",
)
internal data class PurchasesBookRow(
    val invoiceId: UUID,
    val invoiceDate: LocalDate,
    @field:Schema(allowableValues = ["FACT", "FCAM", "FPEQ"]) val dteType: String,
    @field:Schema(description = "The type was inferred by the migration that typed the invoices recorded before (D1)")
    val dteTypeInferred: Boolean,
    val dteSeries: String,
    val dteNumber: String,
    @field:Schema(description = "The internal CMP number") val number: String,
    val supplierId: UUID,
    @field:Schema(description = "The supplier's NIT as the invoice copied it at recording (D3)") val supplierNit: String,
    @field:Schema(description = "The supplier's legal name as the invoice copied it at recording (D3)") val supplierName: String,
    val vatCredit: Boolean,
    @field:Schema(description = "Cents: the bases of the INVENTARIO lines; 0 without IVA credit") val goodsBase: Long,
    @field:Schema(description = "Cents: the bases of the GASTO lines; 0 without IVA credit") val servicesBase: Long,
    @field:Schema(description = "Cents: the bases of the ACTIVO_FIJO lines; 0 without IVA credit") val fixedAssetsBase: Long,
    @field:Schema(description = "Cents: the total of an invoice without IVA credit that is not an FPEQ") val noCredit: Long,
    @field:Schema(description = "Cents: the total of an FPEQ, which never claims credit") val smallTaxpayer: Long,
    @field:Schema(description = "Cents: the invoice's IVA; 0 without IVA credit") val vat: Long,
    @field:Schema(description = "Cents") val total: Long,
)

@Schema(description = "The month's summary over every row, whatever the page (BR-REP-002)")
internal data class PurchasesBookSummary(
    val documentCount: Long,
    val goodsBase: Long,
    val servicesBase: Long,
    val fixedAssetsBase: Long,
    val noCredit: Long,
    val smallTaxpayer: Long,
    val vat: Long,
    val total: Long,
)

@Schema(description = "UC-REP-001: the purchases book of a month")
internal data class PurchasesBookResponse(
    val year: Int,
    val month: Int,
    @field:Schema(description = "True until the accountant answers a-24, the book's format") val preliminary: Boolean,
    val items: List<PurchasesBookRow>,
    val summary: PurchasesBookSummary,
    val page: PageInfo,
)

/**
 * UC-REP-001 (BR-REP-002, BR-REP-004, BR-PAY-008): the tenant's live supplier invoices dated in the month, in the book's order
 * (invoice date, internal number, id) through `supplier_invoice_date_idx`, each with its lines' bases summed by kind through the
 * lines' primary key. The supplier's NIT and name are the invoice's copies (D3): the supplier table is not read. Served here with
 * the other books, reading purchasing's tables as the sales book reads the sale's (backend/CLAUDE.md, "Modules").
 */
@Service
internal class PurchasesBookService(
    private val jdbc: JdbcClient,
) {
    /** One snapshot for the rows and the summary. [size] null reads every row (the CSV). */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun book(
        month: YearMonth,
        page: Int,
        size: Int?,
    ): PurchasesBookResponse {
        val params = params(month)
        // The page of invoices first, then each one's lines: the month's lines are never summed for a page.
        val rows =
            jdbc
                .sql(rowsSql(paged = size != null))
                .params(params + if (size != null) mapOf("limit" to size + 1, "offset" to (page - 1) * size) else emptyMap())
                .query { rs, _ -> rs.toRow() }
                .list()
        // The summary aggregated in SQL over the whole month, whatever the page (db/CLAUDE.md, "Queries"), with the rows' rules.
        val summary =
            jdbc
                .sql(SUMMARY_SQL)
                .params(params)
                .query { rs, _ ->
                    PurchasesBookSummary(
                        documentCount = rs.getLong("documents"),
                        goodsBase = rs.getLong("goods"),
                        servicesBase = rs.getLong("services"),
                        fixedAssetsBase = rs.getLong("fixed_assets"),
                        noCredit = rs.getLong("no_credit"),
                        smallTaxpayer = rs.getLong("small"),
                        vat = rs.getLong("vat"),
                        total = rs.getLong("total"),
                    )
                }.single()
        val items = if (size != null) rows.take(size) else rows
        return PurchasesBookResponse(
            year = month.year,
            month = month.monthValue,
            preliminary = PRELIMINARY,
            items = items,
            summary = summary,
            page = PageInfo(size = size ?: items.size, hasNext = size != null && rows.size > size),
        )
    }

    /** The month's rows, counted up to one past [limit] (the CSV's cap, E2). */
    @Transactional(readOnly = true)
    fun count(
        month: YearMonth,
        limit: Int,
    ): Long =
        jdbc
            .sql("SELECT count(*) FROM (SELECT 1 $FROM LIMIT :limit) capped")
            .params(params(month) + mapOf("limit" to limit + 1))
            .query(Long::class.java)
            .single()

    private fun params(month: YearMonth) =
        mapOf<String, Any?>("tenant" to TenantContext.require(), "first" to month.atDay(1), "last" to month.atEndOfMonth())

    /** BR-REP-004 and D4: with IVA credit the bases by kind and the IVA; without it the total, as an FPEQ's or not. */
    private fun ResultSet.toRow(): PurchasesBookRow {
        val credit = getBoolean("vat_credit")
        val type = getString("dte_type")
        val total = getLong("total")
        return PurchasesBookRow(
            invoiceId = getObject("id", UUID::class.java),
            invoiceDate = getObject("invoice_date", LocalDate::class.java),
            dteType = type,
            dteTypeInferred = getBoolean("dte_type_inferred"),
            dteSeries = getString("dte_series"),
            dteNumber = getString("dte_number"),
            number = getString("number"),
            supplierId = getObject("supplier_id", UUID::class.java),
            supplierNit = getString("supplier_nit"),
            supplierName = getString("supplier_name"),
            vatCredit = credit,
            goodsBase = if (credit) getLong("goods") else 0,
            servicesBase = if (credit) getLong("services") else 0,
            fixedAssetsBase = if (credit) getLong("fixed_assets") else 0,
            noCredit = if (!credit && type != SMALL_TAXPAYER) total else 0,
            smallTaxpayer = if (!credit && type == SMALL_TAXPAYER) total else 0,
            vat = if (credit) getLong("vat_total") else 0,
            total = total,
        )
    }

    internal companion object {
        /** Until the accountant answers a-24 (the book's format). */
        const val PRELIMINARY = true
        const val SMALL_TAXPAYER = "FPEQ"

        /** The month's live invoices: a range of supplier_invoice_date_idx, the status checked on the row. */
        const val FROM =
            "FROM supplier_invoice WHERE tenant_id = :tenant AND invoice_date BETWEEN :first AND :last AND status = 'CONTABILIZADA'"

        /** One invoice's line bases by kind, through the lines' primary key (tenant_id, invoice_id, line_no). */
        private const val BASES =
            "SELECT coalesce(sum(l.base) FILTER (WHERE l.kind = 'INVENTARIO'), 0)::bigint AS goods, " +
                "coalesce(sum(l.base) FILTER (WHERE l.kind = 'GASTO'), 0)::bigint AS services, " +
                "coalesce(sum(l.base) FILTER (WHERE l.kind = 'ACTIVO_FIJO'), 0)::bigint AS fixed_assets " +
                "FROM supplier_invoice_line l WHERE l.tenant_id = i.tenant_id AND l.invoice_id = i.id"

        /** A page of the month's rows ([paged]: `:limit` and `:offset`), or every row, each with its bases. */
        fun rowsSql(paged: Boolean): String =
            "SELECT i.id, i.invoice_date, i.dte_type, i.dte_type_inferred, i.dte_series, i.dte_number, i.number, i.supplier_id, " +
                "i.supplier_nit, i.supplier_name, i.vat_credit, i.vat_total, i.total, b.goods, b.services, b.fixed_assets " +
                "FROM (SELECT tenant_id, id, invoice_date, dte_type, dte_type_inferred, dte_series, dte_number, number, " +
                "supplier_id, supplier_nit, supplier_name, vat_credit, vat_total, total $FROM " +
                "ORDER BY invoice_date, number, id" + (if (paged) " LIMIT :limit OFFSET :offset" else "") + ") i " +
                "CROSS JOIN LATERAL ($BASES) b ORDER BY i.invoice_date, i.number, i.id"

        /** The month's summary with the rows' rules (BR-REP-004, D4). */
        const val SUMMARY_SQL =
            "SELECT count(*) AS documents, " +
                "coalesce(sum(b.goods) FILTER (WHERE i.vat_credit), 0)::bigint AS goods, " +
                "coalesce(sum(b.services) FILTER (WHERE i.vat_credit), 0)::bigint AS services, " +
                "coalesce(sum(b.fixed_assets) FILTER (WHERE i.vat_credit), 0)::bigint AS fixed_assets, " +
                "coalesce(sum(i.total) FILTER (WHERE NOT i.vat_credit AND i.dte_type <> '$SMALL_TAXPAYER'), 0)::bigint AS no_credit, " +
                "coalesce(sum(i.total) FILTER (WHERE NOT i.vat_credit AND i.dte_type = '$SMALL_TAXPAYER'), 0)::bigint AS small, " +
                "coalesce(sum(i.vat_total) FILTER (WHERE i.vat_credit), 0)::bigint AS vat, " +
                "coalesce(sum(i.total), 0)::bigint AS total " +
                "FROM (SELECT tenant_id, id, dte_type, vat_credit, vat_total, total $FROM) i CROSS JOIN LATERAL ($BASES) b"
    }
}

/** UC-REP-001 A1 as a file: the whole month and its summary, audited as `report.export` in the transaction that read it. */
@Service
internal class PurchasesBookExport(
    private val books: PurchasesBookService,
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
        val csv = Csv()
        if (book.preliminary) csv.row("PRELIMINAR")
        csv.row(
            "Fecha",
            "Tipo Doc.",
            "Tipo inferido",
            "Serie",
            "Número",
            "Interno",
            "NIT",
            "Proveedor",
            "No genera crédito",
            "Peq. contrib.",
            "Compras",
            "Activos fijos",
            "Servicios",
            "IVA",
            "Total",
        )
        book.items.forEach {
            csv.row(
                it.invoiceDate.toString(),
                it.dteType,
                if (it.dteTypeInferred) "Sí" else "No",
                it.dteSeries,
                it.dteNumber,
                it.number,
                it.supplierNit,
                it.supplierName,
                Csv.money(it.noCredit),
                Csv.money(it.smallTaxpayer),
                Csv.money(it.goodsBase),
                Csv.money(it.fixedAssetsBase),
                Csv.money(it.servicesBase),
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
            "${s.documentCount} documentos",
            Csv.money(s.noCredit),
            Csv.money(s.smallTaxpayer),
            Csv.money(s.goodsBase),
            Csv.money(s.fixedAssetsBase),
            Csv.money(s.servicesBase),
            Csv.money(s.vat),
            Csv.money(s.total),
        )
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "report.export",
                entityType = "report",
                entityId = null,
                after = mapOf("report" to "purchase-book", "format" to "csv", "year" to month.year, "month" to month.monthValue),
            ),
        )
        return csv
    }
}

/** UC-REP-001. */
@RestController
@Tag(name = "REP")
internal class PurchasesBookController(
    private val books: PurchasesBookService,
    private val exports: PurchasesBookExport,
    private val clock: Clock,
) {
    @RequiresPermission(RepPermissions.REPORT_READ)
    @GetMapping(PATH, produces = [MediaType.APPLICATION_JSON_VALUE])
    @Operation(operationId = "getPurchaseBook", summary = "UC-REP-001: Purchases book of a month")
    @Parameter(name = RepQuery.YEAR, `in` = ParameterIn.QUERY, required = true, schema = Schema(type = "integer", minimum = "2026"))
    @Parameter(
        name = RepQuery.MONTH,
        `in` = ParameterIn.QUERY,
        required = true,
        schema = Schema(type = "integer", minimum = "1", maximum = "12"),
    )
    @Parameter(name = RepQuery.PAGE, `in` = ParameterIn.QUERY, schema = Schema(type = "integer", minimum = "1", defaultValue = "1"))
    @Parameter(
        name = RepQuery.SIZE,
        `in` = ParameterIn.QUERY,
        schema = Schema(type = "integer", minimum = "1", maximum = "200", defaultValue = "50"),
    )
    fun book(request: HttpServletRequest): PurchasesBookResponse {
        val query = RepQuery(request, RepQuery.YEAR, RepQuery.MONTH, RepQuery.PAGE, RepQuery.SIZE)
        return books.book(query.bookMonth(clock), query.page(), query.size())
    }

    @Hidden
    @RequiresPermission(RepPermissions.REPORT_READ)
    @GetMapping(PATH, produces = [Csv.MEDIA_TYPE_VALUE])
    fun bookCsv(
        request: HttpServletRequest,
        session: CurrentSession,
    ): ResponseEntity<ByteArray> {
        val month = RepQuery(request, RepQuery.YEAR, RepQuery.MONTH).bookMonth(clock)
        return exports.book(month, session).toResponse("libro-de-compras-${month.year}-${"%02d".format(month.monthValue)}.csv")
    }

    private companion object {
        const val PATH = "/api/v1/reports/purchase-book"
    }
}
