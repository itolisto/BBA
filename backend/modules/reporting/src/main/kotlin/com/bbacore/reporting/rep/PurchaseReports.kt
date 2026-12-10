package com.bbacore.reporting.rep

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.SortKey
import com.bbacore.platform.api.error.AccessErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.export.Csv
import com.bbacore.platform.api.list.ListSpec
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.time.BusinessDate
import com.bbacore.purchasing.api.OrderPending
import com.bbacore.reporting.fin.FinErrorCode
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
import java.util.UUID

// ---- shapes -----------------------------------------------------------------------------------------------------------------------

@Schema(description = "A branch, by code and name")
internal data class RepBranch(
    val id: UUID,
    val code: String,
    val name: String,
)

@Schema(description = "An item, by code and name, with its base unit")
internal data class RepItem(
    val id: UUID,
    val code: String,
    val name: String,
    val unit: String,
)

@Schema(description = "A supplier as the company's record names it")
internal data class RepSupplier(
    val id: UUID,
    val code: String,
    val name: String,
)

@Schema(description = "One item of a branch's replenishment (UC-INV-037, BR-INV-034); quantities in thousandths of the base unit")
internal data class ReplenishmentItem(
    val product: RepItem,
    @field:Schema(allowableValues = ["UNIDAD", "DOCENA", "CAJA", "PAQUETE"]) val purchasePresentation: String,
    val unitsPerPresentation: Int,
    val stock: Long,
    @field:Schema(description = "What the branch's open orders still have to bill (BR-PUR-009)") val pending: Long,
    @field:Schema(description = "Net units sold at the branch in the 90 days before today, never below 0") val sales90: Long,
    val minimum: Long,
    @field:Schema(description = "Null when the item has none (0 counts as none)") val coverageDays: Int?,
    @field:Schema(allowableValues = ["COVERAGE", "MINIMUM"]) val basis: String,
    @field:Schema(description = "BR-INV-004 at the branch") val low: Boolean,
    @field:Schema(description = "Whole base units") val suggested: Long,
    @field:Schema(description = "Whole purchase presentations covering `suggested`") val suggestedPresentations: Long,
    @field:Schema(description = "The item's main supplier, or null") val mainSupplier: RepSupplier?,
    @field:Schema(description = "Cents, IVA included: the branch's price, else the base price; null when neither (\"Sin precio\")")
    val listPrice: Long?,
)

@Schema(description = "UC-INV-037: a branch's replenishment")
internal data class ReplenishmentResponse(
    val branch: RepBranch,
    val asOf: LocalDate,
    val salesDays: Int,
    val items: List<ReplenishmentItem>,
)

@Schema(description = "An invoice as the purchase history names it")
internal data class HistoryInvoice(
    val id: UUID,
    val number: String,
    val dteSeries: String,
    val dteNumber: String,
)

@Schema(description = "The supplier as the invoice copied it (BR-PAY-010)")
internal data class CopiedSupplier(
    val id: UUID,
    val nit: String?,
    val name: String,
)

@Schema(description = "One inventory line of a posted supplier invoice (UC-INV-038, BR-INV-035)")
internal data class PurchaseHistoryItem(
    val invoice: HistoryInvoice,
    val invoiceDate: LocalDate,
    val supplier: CopiedSupplier,
    val branch: RepBranch,
    val product: RepItem,
    val lineNo: Int,
    @field:Schema(allowableValues = ["UNIDAD", "DOCENA", "CAJA", "PAQUETE"]) val presentation: String,
    @field:Schema(description = "Base units per presentation") val factor: Int,
    @field:Schema(description = "Thousandths of presentations") val presentationQuantity: Long,
    @field:Schema(description = "Thousandths of the base unit") val quantity: Long,
    @field:Schema(description = "Cents per presentation, IVA included") val unitPrice: Long,
    @field:Schema(description = "Cents, IVA included") val amount: Long,
    @field:Schema(description = "Cents: what its stock entered at (BR-INV-011)") val base: Long,
    @field:Schema(description = "Cents per base unit without IVA, `base` × 1000 / `quantity` half away from zero") val unitCost: Long,
)

@Schema(description = "UC-INV-038: a page of the purchase history")
internal data class PurchaseHistoryResponse(
    val from: LocalDate,
    val to: LocalDate,
    val items: List<PurchaseHistoryItem>,
    val page: PageInfo,
)

@Schema(description = "One supplier's posted invoices in the range (UC-INV-039, BR-INV-035); cents as stored")
internal data class SupplierPurchases(
    @field:Schema(description = "The NIT and name the latest invoice of the range copied") val supplier: CopiedSupplier,
    val invoiceCount: Long,
    val base: Long,
    val vat: Long,
    val total: Long,
)

@Schema(description = "The range's totals over every supplier, whatever the page")
internal data class SupplierPurchasesSummary(
    val supplierCount: Long,
    val invoiceCount: Long,
    val base: Long,
    val vat: Long,
    val total: Long,
)

@Schema(description = "UC-INV-039: purchases by supplier")
internal data class PurchasesBySupplierResponse(
    val from: LocalDate,
    val to: LocalDate,
    val items: List<SupplierPurchases>,
    val summary: SupplierPurchasesSummary,
    val page: PageInfo,
)

/** The codes of the purchase reports besides [RepCodes] (PERMISSIONS.md; `inventory`'s). */
internal object PurchaseReportCodes {
    const val PRODUCT_READ = "product.read"
}

// ---- UC-INV-037 -------------------------------------------------------------------------------------------------------------------

/**
 * UC-INV-037 (BR-INV-034): one branch's replenishment, computed on request from `stock_balance` (through `stock_balance_branch_idx`),
 * the products and their prices, and the 90 days' sales through `stock_movement_book_idx` per (product, branch); the pending of the
 * open orders from `purchasing.api.OrderPending`, BR-PUR-009's one home. Nothing is stored.
 */
@Service
internal class ReplenishmentService(
    private val jdbc: JdbcClient,
    private val pending: OrderPending,
) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun replenishment(
        branchId: UUID,
        today: LocalDate,
        session: CurrentSession,
    ): ReplenishmentResponse {
        if (RepCodes.PURCHASE_ORDER_READ !in session.permissions) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to RepCodes.PURCHASE_ORDER_READ)) // E1
        }
        val tenant = TenantContext.require()
        val branch =
            jdbc
                .sql("SELECT id, code, name FROM branch WHERE tenant_id = :tenant AND id = :branch")
                .param("tenant", tenant)
                .param("branch", branchId)
                .query { rs, _ -> RepBranch(rs.getObject("id", UUID::class.java), rs.getString("code"), rs.getString("name")) }
                .optional()
                .orElseThrow { ApiException(GenericErrorCode.RESOURCE_NOT_FOUND) } // E3
        val open = pending.byBranch(branchId)
        val items =
            jdbc
                .sql(ITEMS_SQL)
                .param("tenant", tenant)
                .param("branch", branchId)
                .param("first", today.minusDays(SALES_DAYS.toLong()))
                .param("last", today.minusDays(1))
                .query { rs, _ -> rs.toItem(open) }
                .list()
                .filterNotNull()
                .sortedWith(compareByDescending<ReplenishmentItem> { it.suggested }.thenBy { it.product.code })
        return ReplenishmentResponse(branch, today, SALES_DAYS, items)
    }

    private fun ResultSet.toItem(open: Map<UUID, Long>): ReplenishmentItem? {
        val id = getObject("id", UUID::class.java)
        val stock = getLong("stock")
        val minimum = getLong("minimum")
        val coverage = getInt("coverage_days").takeIf { !wasNull() && it > 0 }
        val units = getInt("units_per_presentation")
        val suggestion = suggest(maxOf(0, getLong("sold")), stock, open[id] ?: 0, minimum, coverage) ?: return null
        val low = minimum > 0 && stock <= minimum
        if (suggestion.second == 0L && !low) return null
        val supplierId = getObject("supplier_id", UUID::class.java)
        return ReplenishmentItem(
            product = RepItem(id, getString("code"), getString("name"), getString("unit")),
            purchasePresentation = getString("purchase_presentation"),
            unitsPerPresentation = units,
            stock = stock,
            pending = open[id] ?: 0,
            sales90 = maxOf(0, getLong("sold")),
            minimum = minimum,
            coverageDays = coverage,
            basis = suggestion.first,
            low = low,
            suggested = suggestion.second,
            suggestedPresentations = ceilDiv(suggestion.second, units.toLong() * THOUSANDTHS),
            mainSupplier = supplierId?.let { RepSupplier(it, getString("supplier_code"), getString("supplier_name")) },
            listPrice = getLong("list_price").takeIf { !wasNull() },
        )
    }

    internal companion object {
        const val SALES_DAYS = 90
        private const val THOUSANDTHS = 1000L

        /** Positive divisors only. */
        fun ceilDiv(
            a: Long,
            b: Long,
        ): Long = if (a <= 0) 0 else (a + b - 1) / b

        /**
         * BR-INV-034: the basis and the suggestion in thousandths of whole base units, or null when the item has neither coverage days
         * nor a minimum (never listed). [demand], [stock], [pending] and [minimum] in thousandths.
         */
        fun suggest(
            demand: Long,
            stock: Long,
            pending: Long,
            minimum: Long,
            coverageDays: Int?,
        ): Pair<String, Long>? {
            val (basis, target) =
                when {
                    coverageDays != null -> "COVERAGE" to ceilDiv(demand * coverageDays, SALES_DAYS * THOUSANDTHS) * THOUSANDTHS
                    minimum > 0 -> "MINIMUM" to minimum
                    else -> return null
                }
            return basis to ceilDiv(target - stock - pending, THOUSANDTHS) * THOUSANDTHS
        }

        /**
         * The branch's active goods for purchase with a stock record there and a coverage or a minimum, each with its main supplier, its
         * list price (the branch's, else the tier from 0; a tier of 0 is no price, BR-INV-024) and its net sales of `:first` to `:last`
         * (`VENTA` less `ANULACION_VENTA`) through `stock_movement_book_idx`, one probe per item.
         */
        const val ITEMS_SQL =
            "SELECT p.id, p.code, p.name, p.unit, p.minimum, p.coverage_days, p.purchase_presentation, p.units_per_presentation, " +
                "b.quantity AS stock, s.id AS supplier_id, s.code AS supplier_code, s.legal_name AS supplier_name, " +
                "coalesce(bp.unit_price, nullif(t.unit_price, 0)) AS list_price, m.sold " +
                "FROM stock_balance b JOIN product p ON p.tenant_id = b.tenant_id AND p.id = b.product_id " +
                "LEFT JOIN supplier s ON s.tenant_id = p.tenant_id AND s.id = p.main_supplier_id " +
                "LEFT JOIN product_branch_price bp ON bp.tenant_id = b.tenant_id AND bp.product_id = b.product_id " +
                "AND bp.branch_id = b.branch_id " +
                "LEFT JOIN product_price_tier t ON t.tenant_id = p.tenant_id AND t.product_id = p.id AND t.from_quantity = 0 " +
                "CROSS JOIN LATERAL (SELECT (coalesce(sum(x.quantity_out) FILTER (WHERE x.kind = 'VENTA'), 0) - " +
                "coalesce(sum(x.quantity_in) FILTER (WHERE x.kind = 'ANULACION_VENTA'), 0))::bigint AS sold FROM stock_movement x " +
                "WHERE x.tenant_id = b.tenant_id AND x.product_id = b.product_id AND x.branch_id = b.branch_id " +
                "AND x.movement_date BETWEEN :first AND :last AND x.kind IN ('VENTA', 'ANULACION_VENTA')) m " +
                "WHERE b.tenant_id = :tenant AND b.branch_id = :branch AND p.tenant_id = :tenant AND p.active AND p.kind = 'PRODUCTO' " +
                "AND p.purchasable AND (p.coverage_days > 0 OR p.minimum > 0) ORDER BY p.code, p.id"
    }
}

// ---- UC-INV-038 -------------------------------------------------------------------------------------------------------------------

/** The filters of UC-INV-038, parsed. */
internal class HistoryFilter(
    val from: LocalDate,
    val to: LocalDate,
    val supplierId: UUID?,
    val productId: UUID?,
    val q: String?,
)

/**
 * UC-INV-038 (BR-INV-035): every item's inventory lines of the posted supplier invoices of a range. Served by `reporting`, which
 * reads the invoices with their items and branches as the purchases book reads them, so `q` searches the item's code and name in
 * SQL; UC-INV-015, one product's tab, stays `purchasing`'s. Through `supplier_invoice_date_idx`, or the line's product index or
 * the invoice's supplier index with those filters.
 */
@Service
internal class PurchaseHistoryService(
    private val jdbc: JdbcClient,
) {
    @Transactional(readOnly = true)
    fun history(
        filter: HistoryFilter,
        descending: Boolean,
        page: Int,
        size: Int,
        session: CurrentSession,
    ): PurchaseHistoryResponse {
        if (PurchaseReportCodes.PRODUCT_READ !in session.permissions) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to PurchaseReportCodes.PRODUCT_READ)) // E1
        }
        val conditions = mutableListOf<String>()
        val params =
            mutableMapOf<String, Any?>(
                "tenant" to TenantContext.require(),
                "from" to filter.from,
                "to" to filter.to,
                "limit" to size + 1,
                "offset" to (page - 1) * size,
            )
        filter.supplierId?.let {
            conditions += "i.supplier_id = :supplier"
            params["supplier"] = it
        }
        filter.productId?.let {
            conditions += "l.product_id = :product"
            params["product"] = it
        }
        filter.q?.let {
            conditions += Q_CONDITION
            params["q"] = like(fold(it))
        }
        val rows =
            jdbc
                .sql(historySql(conditions, descending))
                .params(params)
                .query { rs, _ -> rs.toHistory() }
                .list()
        return PurchaseHistoryResponse(filter.from, filter.to, rows.take(size), PageInfo(size = size, hasNext = rows.size > size))
    }

    private fun ResultSet.toHistory(): PurchaseHistoryItem {
        val quantity = getLong("quantity")
        val factor = getInt("factor")
        val base = getLong("base")
        return PurchaseHistoryItem(
            invoice =
                HistoryInvoice(getObject("id", UUID::class.java), getString("number"), getString("dte_series"), getString("dte_number")),
            invoiceDate = getObject("invoice_date", LocalDate::class.java),
            supplier = CopiedSupplier(getObject("supplier_id", UUID::class.java), getString("supplier_nit"), getString("supplier_name")),
            branch = RepBranch(getObject("branch_id", UUID::class.java), getString("branch_code"), getString("branch_name")),
            product =
                RepItem(getObject("product_id", UUID::class.java), getString("product_code"), getString("product_name"), getString("unit")),
            lineNo = getInt("line_no"),
            presentation = getString("presentation"),
            factor = factor,
            presentationQuantity = quantity / factor,
            quantity = quantity,
            unitPrice = getLong("unit_price"),
            amount = getLong("amount"),
            base = base,
            unitCost = (base * 2000 + quantity) / (quantity * 2),
        )
    }

    internal companion object {
        private val ACCENTS = mapOf('á' to 'a', 'é' to 'e', 'í' to 'i', 'ó' to 'o', 'ú' to 'u', 'ü' to 'u')

        /** Lower case without the accents of Spanish, as [folded] does to a column (inventory's `ProductService.fold`). */
        fun fold(text: String): String = text.lowercase().map { ACCENTS[it] ?: it }.joinToString("")

        fun folded(column: String) = "translate(lower(coalesce($column, '')), 'áéíóúü', 'aeiouu')"

        fun like(text: String) = "%" + text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"

        /** `q` (bound as `:q`, folded by [fold] and escaped by [like]): the item's code or name, the invoice's number or series-number. */
        val Q_CONDITION =
            "(${folded("p.code")} LIKE :q ESCAPE '\\' OR ${folded("p.name")} LIKE :q ESCAPE '\\' OR " +
                "i.number ILIKE :q ESCAPE '\\' OR (i.dte_series || '-' || i.dte_number) ILIKE :q ESCAPE '\\')"

        /** The page's statement with [conditions] (fixed texts bound to named parameters) in [descending] or ascending order. */
        fun historySql(
            conditions: List<String>,
            descending: Boolean,
        ): String {
            val direction = if (descending) "DESC" else "ASC"
            return "SELECT i.id, i.number, i.dte_series, i.dte_number, i.invoice_date, i.supplier_id, i.supplier_nit, i.supplier_name, " +
                "br.id AS branch_id, br.code AS branch_code, br.name AS branch_name, p.id AS product_id, p.code AS product_code, " +
                "p.name AS product_name, p.unit, l.line_no, l.presentation, l.factor, l.quantity, l.unit_price, l.amount, l.base " +
                "FROM supplier_invoice i " +
                "JOIN supplier_invoice_line l ON l.tenant_id = i.tenant_id AND l.invoice_id = i.id AND l.kind = 'INVENTARIO' " +
                "JOIN product p ON p.tenant_id = l.tenant_id AND p.id = l.product_id " +
                "JOIN branch br ON br.tenant_id = i.tenant_id AND br.id = i.branch_id " +
                "WHERE i.tenant_id = :tenant AND i.status = 'CONTABILIZADA' AND i.invoice_date BETWEEN :from AND :to " +
                "AND l.tenant_id = :tenant " +
                conditions.joinToString("") { "AND $it " } +
                "ORDER BY i.invoice_date $direction, i.number $direction, l.line_no $direction, i.id $direction " +
                "LIMIT :limit OFFSET :offset"
        }
    }
}

// ---- UC-INV-039 -------------------------------------------------------------------------------------------------------------------

/**
 * UC-INV-039 (BR-INV-035, BR-PAY-008): the posted supplier invoices of a range grouped by supplier, through `supplier_invoice_date_idx`,
 * each supplier named by its latest invoice of the range (`supplier_invoice_supplier_idx`); the summary aggregated in SQL over the
 * range. No balance (the user's decision 6).
 */
@Service
internal class PurchasesBySupplierService(
    private val jdbc: JdbcClient,
) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun report(
        from: LocalDate,
        to: LocalDate,
        page: Int,
        size: Int?,
    ): PurchasesBySupplierResponse {
        val params = mapOf<String, Any?>("tenant" to TenantContext.require(), "from" to from, "to" to to)
        val rows =
            jdbc
                .sql(rowsSql(paged = size != null))
                .params(params + if (size != null) mapOf("limit" to size + 1, "offset" to (page - 1) * size) else emptyMap())
                .query { rs, _ ->
                    SupplierPurchases(
                        supplier =
                            CopiedSupplier(
                                rs.getObject("supplier_id", UUID::class.java),
                                rs.getString("supplier_nit"),
                                rs.getString("supplier_name"),
                            ),
                        invoiceCount = rs.getLong("invoices"),
                        base = rs.getLong("base"),
                        vat = rs.getLong("vat"),
                        total = rs.getLong("total"),
                    )
                }.list()
        val summary =
            jdbc
                .sql(SUMMARY_SQL)
                .params(params)
                .query { rs, _ ->
                    SupplierPurchasesSummary(
                        rs.getLong("suppliers"),
                        rs.getLong("invoices"),
                        rs.getLong("base"),
                        rs.getLong("vat"),
                        rs.getLong("total"),
                    )
                }.single()
        val items = if (size != null) rows.take(size) else rows
        return PurchasesBySupplierResponse(
            from,
            to,
            items,
            summary,
            PageInfo(size = size ?: items.size, hasNext = size != null && rows.size > size),
        )
    }

    internal companion object {
        private const val RANGE = "tenant_id = :tenant AND status = 'CONTABILIZADA' AND invoice_date BETWEEN :from AND :to"
        private const val GROUPED =
            "SELECT supplier_id, count(*) AS invoices, sum(base_total)::bigint AS base, sum(vat_total)::bigint AS vat, " +
                "sum(total)::bigint AS total FROM supplier_invoice WHERE $RANGE GROUP BY supplier_id"

        /** The suppliers of the range, a page of them when [paged] (`:limit`, `:offset`), else every one (the file). */
        fun rowsSql(paged: Boolean): String =
            "SELECT g.supplier_id, g.invoices, g.base, g.vat, g.total, li.supplier_nit, li.supplier_name FROM ($GROUPED) g " +
                "CROSS JOIN LATERAL (SELECT x.supplier_nit, x.supplier_name FROM supplier_invoice x WHERE x.tenant_id = :tenant " +
                "AND x.supplier_id = g.supplier_id AND x.status = 'CONTABILIZADA' AND x.invoice_date BETWEEN :from AND :to " +
                "ORDER BY x.invoice_date DESC, x.number DESC, x.id DESC LIMIT 1) li " +
                "ORDER BY g.total DESC, li.supplier_name, g.supplier_id" +
                if (paged) " LIMIT :limit OFFSET :offset" else ""

        const val SUMMARY_SQL =
            "SELECT count(DISTINCT supplier_id) AS suppliers, count(*) AS invoices, " +
                "coalesce(sum(base_total), 0)::bigint AS base, coalesce(sum(vat_total), 0)::bigint AS vat, " +
                "coalesce(sum(total), 0)::bigint AS total FROM supplier_invoice WHERE $RANGE"
    }
}

/** UC-INV-037 A3 and UC-INV-039 A2 as files, audited as `report.export` in the transaction that read them. */
@Service
internal class PurchaseReportExports(
    private val replenishments: ReplenishmentService,
    private val bySupplier: PurchasesBySupplierService,
    private val audit: AuditWriter,
    @Value("\${bba.reports.csv-max-lines:50000}") private val csvMaxLines: Int,
) {
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    fun replenishment(
        branchId: UUID,
        today: LocalDate,
        session: CurrentSession,
    ): Pair<ReplenishmentResponse, Csv> {
        val answer = replenishments.replenishment(branchId, today, session)
        val csv = Csv()
        csv.row(
            "Código",
            "Artículo",
            "Unidad",
            "Presentación",
            "Unidades por presentación",
            "Existencia",
            "Pendiente de recibir",
            "Venta 90 días",
            "Mínimo",
            "Cobertura (días)",
            "Base",
            "Bajo mínimo",
            "Sugerido",
            "Sugerido (presentaciones)",
            "Proveedor principal",
            "Precio de lista",
        )
        answer.items.forEach {
            csv.row(
                it.product.code,
                it.product.name,
                it.product.unit,
                it.purchasePresentation,
                it.unitsPerPresentation,
                Csv.quantity(it.stock),
                Csv.quantity(it.pending),
                Csv.quantity(it.sales90),
                Csv.quantity(it.minimum),
                it.coverageDays,
                if (it.basis == "COVERAGE") "Cobertura" else "Mínimo",
                if (it.low) "Sí" else "No",
                Csv.quantity(it.suggested),
                it.suggestedPresentations,
                it.mainSupplier?.name,
                it.listPrice?.let { price -> Csv.money(price) },
            )
        }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "report.export",
                entityType = "report",
                entityId = null,
                after =
                    mapOf(
                        "report" to "replenishment",
                        "format" to "csv",
                        "branch" to answer.branch.code,
                        "asOf" to today.toString(),
                    ),
            ),
        )
        return answer to csv
    }

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    fun purchasesBySupplier(
        from: LocalDate,
        to: LocalDate,
        session: CurrentSession,
    ): Csv {
        val answer = bySupplier.report(from, to, 1, null)
        if (answer.items.size > csvMaxLines) {
            throw ApiException(FinErrorCode.FIN_EXPORT_TOO_LARGE, mapOf("max" to csvMaxLines)) // E3
        }
        val csv = Csv()
        csv.row("NIT", "Proveedor", "Facturas", "Base", "IVA", "Total")
        answer.items.forEach {
            csv.row(it.supplier.nit, it.supplier.name, it.invoiceCount, Csv.money(it.base), Csv.money(it.vat), Csv.money(it.total))
        }
        val s = answer.summary
        csv.row(
            "Totales",
            "${s.supplierCount} proveedores",
            s.invoiceCount,
            Csv.money(s.base),
            Csv.money(s.vat),
            Csv.money(s.total),
        )
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "report.export",
                entityType = "report",
                entityId = null,
                after = mapOf("report" to "purchases-by-supplier", "format" to "csv", "from" to from.toString(), "to" to to.toString()),
            ),
        )
        return csv
    }
}

// ---- the query strings ------------------------------------------------------------------------------------------------------------

/** The range of UC-INV-038 and UC-INV-039: ISO dates, `from` not after `to`, at most three years apart. */
internal object PurchaseRange {
    const val FROM = "from"
    const val TO = "to"
    private val DATE_FORMAT = Regex("^\\d{4}-\\d{2}-\\d{2}$")
    private const val MAX_YEARS = 3L

    fun date(
        text: String?,
        name: String,
    ): LocalDate? {
        if (text == null) return null
        if (!DATE_FORMAT.matches(text)) throw RepQuery.invalid(name)
        return runCatching { LocalDate.parse(text) }.getOrElse { throw RepQuery.invalid(name) }
    }

    /** [defaultFrom] gives the start of a range with no `from` from its end. */
    fun of(
        fromText: String?,
        toText: String?,
        today: LocalDate,
        defaultFrom: (LocalDate) -> LocalDate,
    ): Pair<LocalDate, LocalDate> {
        val to = date(toText, TO) ?: today
        val from = date(fromText, FROM) ?: defaultFrom(to)
        if (from.isAfter(to)) throw RepQuery.invalid(FROM)
        if (from.plusYears(MAX_YEARS).isBefore(to)) throw RepQuery.invalid(TO)
        return from to to
    }
}

/** UC-INV-037, UC-INV-038, UC-INV-039: the purchase reports (slice 17-rest), tag `INV` as the use cases' prefix. */
@RestController
@Tag(name = "INV")
internal class PurchaseReportController(
    private val replenishments: ReplenishmentService,
    private val history: PurchaseHistoryService,
    private val bySupplier: PurchasesBySupplierService,
    private val exports: PurchaseReportExports,
    private val clock: Clock,
) {
    // UC-INV-038: offset paging, default `-invoiceDate` (then the number, the line number and the id the same way).
    private val historySpec =
        ListSpec(
            sortable = setOf("invoiceDate"),
            defaultSort = listOf(SortKey("invoiceDate", descending = true)),
            filters = setOf(PurchaseRange.FROM, PurchaseRange.TO, SUPPLIER_ID, PRODUCT_ID, Q),
        )

    @RequiresPermission(RepCodes.STOCK_READ)
    @GetMapping(REPLENISHMENT, produces = [MediaType.APPLICATION_JSON_VALUE])
    @Operation(
        operationId = "getReplenishment",
        summary = "UC-INV-037: Replenishment of a branch",
        description = "Needs `purchase_order.read` as well (403 with `params.permission` `purchase_order.read` otherwise).",
    )
    @Parameter(name = BRANCH_ID, `in` = ParameterIn.QUERY, required = true, schema = Schema(type = "string", format = "uuid"))
    fun replenishment(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): ReplenishmentResponse = replenishments.replenishment(branch(request), BusinessDate.today(clock), session)

    @Hidden
    @RequiresPermission(RepCodes.STOCK_READ)
    @GetMapping(REPLENISHMENT, produces = [Csv.MEDIA_TYPE_VALUE])
    fun replenishmentCsv(
        request: HttpServletRequest,
        session: CurrentSession,
    ): ResponseEntity<ByteArray> {
        val today = BusinessDate.today(clock)
        val (answer, csv) = exports.replenishment(branch(request), today, session)
        return csv.toResponse("reabastecimiento-${answer.branch.code}-$today.csv")
    }

    @RequiresPermission(RepCodes.SUPPLIER_INVOICE_READ)
    @GetMapping(HISTORY)
    @Operation(
        operationId = "listPurchaseHistory",
        summary = "UC-INV-038: Purchase price and cost history of every item",
        description = "Needs `product.read` as well (403 with `params.permission` `product.read` otherwise).",
    )
    @Parameter(name = PurchaseRange.FROM, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "date"))
    @Parameter(name = PurchaseRange.TO, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "date"))
    @Parameter(name = SUPPLIER_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(name = PRODUCT_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(name = Q, `in` = ParameterIn.QUERY, schema = Schema(type = "string", minLength = 1, maxLength = 100))
    @Parameter(name = RepQuery.PAGE, `in` = ParameterIn.QUERY, schema = Schema(type = "integer", minimum = "1", defaultValue = "1"))
    @Parameter(
        name = RepQuery.SIZE,
        `in` = ParameterIn.QUERY,
        schema = Schema(type = "integer", minimum = "1", maximum = "200", defaultValue = "50"),
    )
    @Parameter(
        name = "sort",
        `in` = ParameterIn.QUERY,
        description = "`invoiceDate`, with `-` for descending",
        schema = Schema(type = "string"),
    )
    fun history(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): PurchaseHistoryResponse {
        val list = historySpec.parse(request.parameterMap)

        fun one(name: String): String? {
            val values = list.filter(name)
            if (values.size > 1 || values.any { JsonBody.hasControlCharacter(it) }) throw RepQuery.invalid(name)
            return values.singleOrNull()
        }

        fun uuid(name: String): UUID? = one(name)?.let { JsonBody.parseUuid(it) ?: throw RepQuery.invalid(name) }
        val (from, to) = PurchaseRange.of(one(PurchaseRange.FROM), one(PurchaseRange.TO), BusinessDate.today(clock)) { it.minusDays(89) }
        val q = one(Q)?.also { if (it.isEmpty() || it.length > MAX_Q) throw RepQuery.invalid(Q) }
        val filter = HistoryFilter(from, to, uuid(SUPPLIER_ID), uuid(PRODUCT_ID), q)
        return history.history(filter, list.sort.single().descending, list.page, list.size, session)
    }

    @RequiresPermission(RepCodes.SUPPLIER_INVOICE_READ)
    @GetMapping(BY_SUPPLIER, produces = [MediaType.APPLICATION_JSON_VALUE])
    @Operation(operationId = "getPurchasesBySupplier", summary = "UC-INV-039: Purchases by supplier over a range of dates")
    @Parameter(name = PurchaseRange.FROM, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "date"))
    @Parameter(name = PurchaseRange.TO, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "date"))
    @Parameter(name = RepQuery.PAGE, `in` = ParameterIn.QUERY, schema = Schema(type = "integer", minimum = "1", defaultValue = "1"))
    @Parameter(
        name = RepQuery.SIZE,
        `in` = ParameterIn.QUERY,
        schema = Schema(type = "integer", minimum = "1", maximum = "200", defaultValue = "50"),
    )
    fun purchasesBySupplier(request: HttpServletRequest): PurchasesBySupplierResponse {
        val query = RepQuery(request, PurchaseRange.FROM, PurchaseRange.TO, RepQuery.PAGE, RepQuery.SIZE)
        val (from, to) = range(query)
        return bySupplier.report(from, to, query.page(), query.size())
    }

    @Hidden
    @RequiresPermission(RepCodes.SUPPLIER_INVOICE_READ)
    @GetMapping(BY_SUPPLIER, produces = [Csv.MEDIA_TYPE_VALUE])
    fun purchasesBySupplierCsv(
        request: HttpServletRequest,
        session: CurrentSession,
    ): ResponseEntity<ByteArray> {
        val (from, to) = range(RepQuery(request, PurchaseRange.FROM, PurchaseRange.TO))
        return exports.purchasesBySupplier(from, to, session).toResponse("compras-por-proveedor-$from-$to.csv")
    }

    private fun range(query: RepQuery) =
        PurchaseRange.of(query.one(PurchaseRange.FROM), query.one(PurchaseRange.TO), BusinessDate.today(clock)) { it.withDayOfMonth(1) }

    private fun branch(request: HttpServletRequest): UUID {
        val query = RepQuery(request, BRANCH_ID)
        return query.one(BRANCH_ID)?.let { JsonBody.parseUuid(it) } ?: throw RepQuery.invalid(BRANCH_ID)
    }

    private companion object {
        const val REPLENISHMENT = "/api/v1/replenishment"
        const val HISTORY = "/api/v1/purchase-history"
        const val BY_SUPPLIER = "/api/v1/reports/purchases-by-supplier"
        const val BRANCH_ID = "branchId"
        const val SUPPLIER_ID = "supplierId"
        const val PRODUCT_ID = "productId"
        const val Q = "q"
        const val MAX_Q = 100
    }
}
