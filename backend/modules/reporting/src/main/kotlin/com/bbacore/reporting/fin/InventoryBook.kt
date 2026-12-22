package com.bbacore.reporting.fin

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.export.Csv
import com.bbacore.platform.api.list.ListSpec
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import com.bbacore.platform.api.tenant.TenantContext
import io.swagger.v3.oas.annotations.Hidden
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.enums.ParameterIn
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletRequest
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
import java.time.ZoneId
import java.util.UUID

@Schema(description = "A branch as the inventory book shows it")
internal data class BookBranch(
    val id: UUID,
    val code: String,
    val name: String,
    val active: Boolean,
)

@Schema(description = "One row of the inventory book: a product at a branch")
internal data class InventoryBookRow(
    val productId: UUID,
    val productCode: String,
    val productName: String,
    val unit: String,
    val branch: BookBranch,
    @field:Schema(description = "Thousandths") val quantity: Long,
    @field:Schema(description = "Cents per unit, rounded half up") val averageCost: Long,
    @field:Schema(description = "Cents") val value: Long,
)

@Schema(description = "An inventory account as the comparison names it")
internal data class BookAccount(
    val id: UUID,
    val code: String,
    val name: String,
)

@Schema(description = "One inventory account: the book's value of the products fixed on it against its ledger balance (BR-INV-042)")
internal data class InventoryLedgerAccount(
    val account: BookAccount,
    @field:Schema(description = "Cents: the value of the book's rows of the products whose inventory account this is") val bookValue: Long,
    @field:Schema(description = "Cents: the account's posted lines dated on or before the cut date, debits less credits")
    val ledgerBalance: Long,
    @field:Schema(description = "Cents: bookValue less ledgerBalance") val difference: Long,
)

@Schema(description = "The sums of the comparison, cents")
internal data class InventoryLedgerTotal(
    val bookValue: Long,
    val ledgerBalance: Long,
    val difference: Long,
)

@Schema(description = "The stock the comparison leaves out: products with stock at the cut date and no fixed inventory account")
internal data class InventoryLedgerExcluded(
    @field:Schema(description = "How many products") val products: Int,
    @field:Schema(description = "Cents: the book's value of their stock") val value: Long,
)

@Schema(description = "The book against the ledger, per inventory account (UC-INV-007 revision UX-30, BR-INV-042)")
internal data class InventoryLedger(
    val accounts: List<InventoryLedgerAccount>,
    val total: InventoryLedgerTotal,
    val excluded: InventoryLedgerExcluded,
    @field:Schema(
        description =
            "True when every difference is 0 and nothing is excluded; false when one differs; null when nothing differs but " +
                "stock is excluded (the comparison cannot say the book agrees)",
        nullable = true,
    )
    val balanced: Boolean?,
)

@Schema(description = "UC-INV-007: the inventory book at a cut date")
internal data class InventoryBookResponse(
    val date: LocalDate,
    @field:Schema(description = "The branch filter's choices: every branch that has held stock, in code order")
    val branches: List<BookBranch>,
    val items: List<InventoryBookRow>,
    val page: PageInfo,
    @field:Schema(description = "Cents, every row of the filter") val totalValue: Long,
    @field:Schema(description = "The comparison with the ledger; null under a branch or a text filter (BR-INV-042)")
    val ledger: InventoryLedger?,
)

/**
 * UC-INV-007 (BR-INV-008): for each product and branch, the balance its last movement on or before the cut date left (the kardex
 * carries it; dates never go backwards within a product and branch, BR-INV-009), leaving out what holds neither quantity nor
 * value. One of the books, so it lives here with them and reads the inventory's tables as the other books read the ledger's.
 */
@Service
internal class InventoryBookService(
    private val jdbc: JdbcClient,
    private val finData: FinData,
) {
    /**
     * The book's total value at [date] for every product and branch (no filter): the same rows and sum as [book]'s `totalValue`.
     * Slice 11a-2: UC-REP-003's "Inventario valorizado" before today (at today it reads the stored balances, C-003).
     */
    fun totalValue(date: LocalDate): Long =
        jdbc
            .sql(TOTAL_SQL)
            .param("tenant", TenantContext.require())
            .param("date", date)
            .query(Long::class.java)
            .single()

    /** [size] null reads every row (the CSV). */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun book(
        date: LocalDate,
        branchId: UUID?,
        text: String?,
        page: Int,
        size: Int?,
    ): InventoryBookResponse {
        val conditions = mutableListOf("b.tenant_id = :tenant")
        val params = mutableMapOf<String, Any?>("tenant" to TenantContext.require(), "date" to date)
        if (branchId != null) {
            conditions += "b.branch_id = :branch"
            params["branch"] = branchId
        }
        text?.let {
            conditions += "(${folded("p.code")} LIKE :q ESCAPE '\\' OR ${folded("p.name")} LIKE :q ESCAPE '\\')"
            params["q"] = like(fold(it))
        }
        val from = bookFrom(conditions)
        val rows =
            jdbc
                .sql(
                    "SELECT p.id, p.code, p.name, p.unit, br.id AS branch_id, br.code AS branch_code, br.name AS branch_name, " +
                        "br.active AS branch_active, m.balance_quantity, m.balance_value $from " +
                        "ORDER BY p.code, br.code, p.id" + if (size != null) " LIMIT :limit OFFSET :offset" else "",
                ).params(params + if (size != null) mapOf("limit" to size + 1, "offset" to (page - 1) * size) else emptyMap())
                .query { rs, _ ->
                    val quantity = rs.getLong("balance_quantity")
                    val value = rs.getLong("balance_value")
                    InventoryBookRow(
                        productId = rs.getObject("id", UUID::class.java),
                        productCode = rs.getString("code"),
                        productName = rs.getString("name"),
                        unit = rs.getString("unit"),
                        branch =
                            BookBranch(
                                rs.getObject("branch_id", UUID::class.java),
                                rs.getString("branch_code"),
                                rs.getString("branch_name"),
                                rs.getBoolean("branch_active"),
                            ),
                        quantity = quantity,
                        averageCost = if (quantity > 0) (value * 2000 + quantity) / (quantity * 2) else 0,
                        value = value,
                    )
                }.list()
        val (count, total) =
            jdbc
                .sql("SELECT count(*), coalesce(sum(m.balance_value), 0)::bigint $from")
                .params(params)
                .query { rs, _ -> rs.getLong(1) to rs.getLong(2) }
                .single()
        val items = if (size != null) rows.take(size) else rows
        // The filter's choices come with the book, so whoever may read it can filter it without reading the stock or the dimensions.
        val branches =
            jdbc
                .sql(
                    "SELECT br.id, br.code, br.name, br.active FROM branch br WHERE br.tenant_id = :tenant AND EXISTS " +
                        "(SELECT 1 FROM stock_balance b WHERE b.tenant_id = br.tenant_id AND b.branch_id = br.id) ORDER BY br.code, br.id",
                ).param("tenant", TenantContext.require())
                .query { rs, _ ->
                    BookBranch(rs.getObject("id", UUID::class.java), rs.getString("code"), rs.getString("name"), rs.getBoolean("active"))
                }.list()
        return InventoryBookResponse(
            date,
            branches,
            items,
            PageInfo(size = size ?: items.size, hasNext = size != null && rows.size > size, total = count),
            total,
            if (branchId == null && text == null) ledger(date) else null,
        )
    }

    /**
     * BR-INV-042, in the book's snapshot: every account some product has fixed as its inventory account (BR-INV-015; the index
     * `product_inventory_account_idx`), the book's value of those products at [date] and the account's ledger balance at [date], from
     * the lines (`journal_entry_line_account_book_idx`; a voided entry and its reversal net to nothing, as in the ledger's balances).
     */
    private fun ledger(date: LocalDate): InventoryLedger {
        val tenant = TenantContext.require()
        val accounts =
            jdbc
                .sql(
                    "SELECT a.id, a.code, a.name FROM account a WHERE a.tenant_id = :tenant AND EXISTS " +
                        "(SELECT 1 FROM product p WHERE p.tenant_id = a.tenant_id AND p.inventory_account_id = a.id) ORDER BY a.code, a.id",
                ).param("tenant", tenant)
                .query { rs, _ -> BookAccount(rs.getObject("id", UUID::class.java), rs.getString("code"), rs.getString("name")) }
                .list()
        val book =
            jdbc
                .sql(
                    "SELECT p.inventory_account_id AS account_id, sum(m.balance_value)::bigint AS value " +
                        "${bookFrom(
                            listOf("b.tenant_id = :tenant", "p.inventory_account_id IS NOT NULL"),
                        )} GROUP BY p.inventory_account_id",
                ).param("tenant", tenant)
                .param("date", date)
                .query { rs, _ -> rs.getObject("account_id", UUID::class.java) to rs.getLong("value") }
                .list()
                .toMap()
        val excluded =
            jdbc
                .sql(
                    "SELECT count(DISTINCT p.id)::int AS products, coalesce(sum(m.balance_value), 0)::bigint AS value " +
                        "${bookFrom(listOf("b.tenant_id = :tenant", "p.inventory_account_id IS NULL"))}",
                ).param("tenant", tenant)
                .param("date", date)
                .query { rs, _ -> InventoryLedgerExcluded(rs.getInt("products"), rs.getLong("value")) }
                .single()
        // The ledger's balance of each account to the date, closing lines and voided entries included: the stored balances of the whole
        // months plus the cut month's lines (FinData.balancesAt, the read of the dashboards' key figures, UC-REP-003), never a sum of the
        // account's whole history. Measured in ReportPlanTest.
        val inventory = accounts.map { it.id }.toSet()
        val balances =
            if (inventory.isEmpty()) {
                emptyMap()
            } else {
                finData
                    .balancesAt(date)
                    .filter { it.account.id in inventory }
                    .associate { balance ->
                        balance.account.id to balance.withClosing().let { it.priorYears + it.yearBefore + it.range }.net
                    }
            }
        val rows =
            accounts.map {
                val bookValue = book[it.id] ?: 0L
                val ledgerBalance = balances[it.id] ?: 0L
                InventoryLedgerAccount(it, bookValue, ledgerBalance, bookValue - ledgerBalance)
            }
        val total =
            InventoryLedgerTotal(rows.sumOf { it.bookValue }, rows.sumOf { it.ledgerBalance }, rows.sumOf { it.difference })
        val agrees = rows.all { it.difference == 0L }
        return InventoryLedger(
            rows,
            total,
            excluded,
            if (!agrees) {
                false
            } else if (excluded.products > 0) {
                null
            } else {
                true
            },
        )
    }

    internal companion object {
        private val ACCENTS = mapOf('á' to 'a', 'é' to 'e', 'í' to 'i', 'ó' to 'o', 'ú' to 'u', 'ü' to 'u')

        private fun fold(text: String): String = text.lowercase().map { ACCENTS[it] ?: it }.joinToString("")

        private fun like(text: String) = "%" + text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"

        private fun folded(column: String) = "translate(lower(coalesce($column, '')), 'áéíóúü', 'aeiouu')"

        /** The book's rows at `:date`: each product and branch's last movement on or before it, what holds nothing left out. */
        fun bookFrom(conditions: List<String>): String =
            "FROM stock_balance b JOIN product p ON p.tenant_id = b.tenant_id AND p.id = b.product_id " +
                "JOIN branch br ON br.tenant_id = b.tenant_id AND br.id = b.branch_id " +
                "CROSS JOIN LATERAL (SELECT m.balance_quantity, m.balance_value FROM stock_movement m " +
                "WHERE m.tenant_id = b.tenant_id AND m.product_id = b.product_id AND m.branch_id = b.branch_id " +
                "AND m.movement_date <= :date ORDER BY m.movement_date DESC, m.sequence DESC LIMIT 1) m " +
                "WHERE ${conditions.joinToString(" AND ")} AND (m.balance_quantity <> 0 OR m.balance_value <> 0)"

        /** The book's total of every row at `:date` (one backward probe of `stock_movement_book_idx` per pair). */
        val TOTAL_SQL = "SELECT coalesce(sum(m.balance_value), 0)::bigint ${bookFrom(listOf("b.tenant_id = :tenant"))}"
    }
}

/** UC-INV-007 as a file: every row of the filter, audited as `report.export` in the transaction that read it. */
@Service
internal class InventoryBookExport(
    private val books: InventoryBookService,
    private val audit: AuditWriter,
) {
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    fun book(
        date: LocalDate,
        branchId: UUID?,
        text: String?,
        session: CurrentSession,
    ): Csv {
        val book = books.book(date, branchId, text, 1, null)
        val csv = Csv().row("Código", "Producto", "Unidad", "Sucursal", "Cantidad", "Costo promedio", "Valor")
        book.items.forEach {
            csv.row(
                it.productCode,
                it.productName,
                it.unit,
                "${it.branch.code} ${it.branch.name}",
                Csv.quantity(it.quantity),
                Csv.money(it.averageCost),
                Csv.money(it.value),
            )
        }
        csv.row(null, null, null, "Valor total", null, null, Csv.money(book.totalValue))
        book.ledger?.let { ledger ->
            ledger.accounts.forEach {
                csv.row(it.account.code, it.account.name, null, "Según contabilidad", null, null, Csv.money(it.ledgerBalance))
                csv.row(it.account.code, it.account.name, null, "Diferencia", null, null, Csv.money(it.difference))
            }
            csv.row(null, null, null, "Según contabilidad (total)", null, null, Csv.money(ledger.total.ledgerBalance))
            csv.row(null, null, null, "Diferencia (total)", null, null, Csv.money(ledger.total.difference))
            if (ledger.excluded.products > 0) {
                csv.row(
                    null,
                    null,
                    null,
                    "Fuera de la comparación: ${ledger.excluded.products} productos sin cuenta de inventario",
                    null,
                    null,
                    Csv.money(ledger.excluded.value),
                )
            }
        }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "report.export",
                entityType = "report",
                entityId = null,
                after =
                    mapOf("report" to "inventory-book", "format" to "csv", "date" to date.toString()) +
                        listOfNotNull(branchId?.let { "branchId" to it.toString() }, text?.let { "q" to it }),
            ),
        )
        return csv
    }
}

/** UC-INV-007, tagged with its use case's module like every operation (the tag is the use-case prefix, not the Kotlin module). */
@RestController
@Tag(name = "INV")
internal class InventoryBookController(
    private val books: InventoryBookService,
    private val exports: InventoryBookExport,
    private val clock: Clock,
) {
    @RequiresPermission(RepPermissions.REPORT_READ)
    @GetMapping("/api/v1/inventory-book", produces = [MediaType.APPLICATION_JSON_VALUE])
    @Operation(operationId = "getInventoryBook", summary = "UC-INV-007: See the inventory book at a date")
    @Parameter(
        name = DATE,
        `in` = ParameterIn.QUERY,
        required = true,
        description = "Not after today",
        schema = Schema(type = "string", format = "date"),
    )
    @Parameter(name = BRANCH_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(name = Q, `in` = ParameterIn.QUERY, description = "Product code or name", schema = Schema(type = "string", maxLength = 50))
    @Parameter(name = PAGE, `in` = ParameterIn.QUERY, schema = Schema(type = "integer", minimum = "1", defaultValue = "1"))
    @Parameter(
        name = SIZE,
        `in` = ParameterIn.QUERY,
        schema = Schema(type = "integer", minimum = "1", maximum = "200", defaultValue = "50"),
    )
    fun book(request: HttpServletRequest): InventoryBookResponse {
        val params = Params(request, DATE, BRANCH_ID, Q, PAGE, SIZE)
        return books.book(params.date(), params.branch(), params.text(), params.page(), params.size())
    }

    @Hidden
    @RequiresPermission(RepPermissions.REPORT_READ)
    @GetMapping("/api/v1/inventory-book", produces = [Csv.MEDIA_TYPE_VALUE])
    fun bookCsv(
        request: HttpServletRequest,
        session: CurrentSession,
    ): ResponseEntity<ByteArray> {
        val params = Params(request, DATE, BRANCH_ID, Q)
        val date = params.date()
        return exports.book(date, params.branch(), params.text(), session).toResponse("libro-de-inventarios-$date.csv")
    }

    /** The query string: only [accepted] names, each once (a `sort` is refused: the order is fixed). */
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

        /** E2: a date written `YYYY-MM-DD`, not after today in Guatemala. */
        fun date(): LocalDate {
            val text = one(DATE) ?: throw invalid(DATE)
            val date = if (DATE_FORMAT.matches(text)) runCatching { LocalDate.parse(text) }.getOrNull() else null
            if (date == null || date.isAfter(LocalDate.now(clock.withZone(GUATEMALA)))) throw invalid(DATE)
            return date
        }

        fun branch(): UUID? = one(BRANCH_ID)?.let { JsonBody.parseUuid(it) ?: throw invalid(BRANCH_ID) }

        fun text(): String? =
            one(Q)?.trim()?.takeIf { it.isNotEmpty() }?.also {
                if (it.length > MAX_Q || JsonBody.hasControlCharacter(it)) throw invalid(Q)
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
        const val DATE = "date"
        const val BRANCH_ID = "branchId"
        const val Q = "q"
        const val PAGE = "page"
        const val SIZE = "size"
        const val MAX_Q = 50
        val DATE_FORMAT = Regex("^\\d{4}-\\d{2}-\\d{2}$")
        val GUATEMALA: ZoneId = ZoneId.of("America/Guatemala")
    }
}
