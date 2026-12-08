package com.bbacore.reporting.rep

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.platform.api.error.AccessErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.export.Csv
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.reporting.fin.RepPermissions
import com.bbacore.sales.api.ProductSales
import com.bbacore.sales.api.SaleLineFacts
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
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.UUID

// ---- the answers ------------------------------------------------------------------------------------------------------------------

@Schema(description = "A branch, a catalogue node, a business line or a supplier, as a group names it")
internal data class GroupRef(
    val id: UUID?,
    val code: String?,
    val name: String?,
)

@Schema(description = "UC-REP-020: one family's sales of goods over the range (BR-REP-025)")
internal data class FamilyMarginRow(
    @field:Schema(description = "The family; null for the goods on a class alone (`klass` set) or on no node (both null)") val family:
        GroupRef?,
    @field:Schema(description = "The family's class, or the class the goods sit on alone; null for the goods on no node") val klass:
        GroupRef?,
    @field:Schema(description = "The products sold") val products: Int,
    @field:Schema(description = "Thousandths") val quantity: Long,
    @field:Schema(description = "Cents: the bases after discount, net of IVA") val netSales: Long,
    @field:Schema(description = "Cents: the stock exits' value (BR-SAL-015)") val cost: Long,
    @field:Schema(description = "Cents: net sales less cost") val gain: Long,
    @field:Schema(description = "Basis points: gain ÷ net sales; null with no net sales") val marginBp: Long?,
)

@Schema(description = "UC-REP-020: margins per family")
internal data class FamilyMarginsResponse(
    val from: LocalDate,
    val to: LocalDate,
    val branch: GroupRef?,
    @field:Schema(description = "By class path, then family path; the goods on a class alone after its families, those on no node last")
    val items: List<FamilyMarginRow>,
    val totals: FamilyMarginRow,
)

@Schema(description = "UC-REP-021: one group's profitability (BR-REP-026)")
internal data class AbcRow(
    val group: GroupRef,
    @field:Schema(description = "Thousandths") val quantity: Long,
    @field:Schema(description = "Cents") val netSales: Long,
    @field:Schema(description = "Cents") val cost: Long,
    @field:Schema(description = "Cents: net sales less cost") val gain: Long,
    @field:Schema(description = "Basis points; null with no net sales") val marginBp: Long?,
    @field:Schema(description = "Basis points of the positive gain of every group; 0 for a group without a positive gain") val shareBp:
        Long,
    @field:Schema(description = "Basis points: the positive gain of this group and those before it") val cumulativeBp: Long,
    @field:Schema(allowableValues = ["A", "B", "C", "PERDIDA", "SIN_APORTE", "SIN_COSTO"]) val abc: String,
)

@Schema(description = "UC-REP-021: ABC profitability")
internal data class AbcResponse(
    val from: LocalDate,
    val to: LocalDate,
    val branch: GroupRef?,
    @field:Schema(allowableValues = ["ITEM", "CLASS", "FAMILY", "BUSINESS_LINE", "SUPPLIER"]) val groupBy: String,
    @field:Schema(description = "True until 15d: credit and debit notes are not allocated (BR-REP-026)") val withoutNotes: Boolean,
    @field:Schema(description = "A and B and C by gain (largest first), then SIN_COSTO, SIN_APORTE and PERDIDA; ties by code, then id")
    val items: List<AbcRow>,
    val totals: AbcRow,
)

// ---- the reads --------------------------------------------------------------------------------------------------------------------

/** A sold product with what a report groups it by. */
private data class Placed(
    val sales: ProductSales,
    val code: String,
    val name: String,
    val klass: GroupRef?,
    val family: GroupRef?,
    val line: GroupRef?,
    val supplier: GroupRef?,
)

private data class Sums(
    var quantity: Long = 0,
    var net: Long = 0,
    var cost: Long = 0,
    var products: Int = 0,
    var noCost: Boolean = false,
) {
    fun add(s: ProductSales) {
        quantity += s.quantity
        net += s.base
        cost += s.cost
        products += 1
        // BR-REP-026: one goods line of no cost makes its group "Sin costo", even when the product's other lines had a cost.
        if (s.noCostLines > 0) noCost = true
    }

    val gain get() = net - cost
    val marginBp: Long? get() = if (net == 0L) null else halfAway(gain * BP, net)
}

private const val GOODS = "PRODUCTO"
private const val BP = 10_000L

/** a ÷ b rounded half away from zero, b > 0. */
private fun halfAway(
    a: Long,
    b: Long,
): Long = if (a >= 0) (2 * a + b) / (2 * b) else -((2 * -a + b) / (2 * b))

/**
 * UC-REP-020 and UC-REP-021: the range's sales by product from `sales.api.SaleLineFacts`, placed on the catalogue, the business line
 * and the main supplier by one read of their products (`product` by its primary key, `item_class`, `business_line`, `supplier`).
 */
@Service
internal class ProductProfitService(
    private val jdbc: JdbcClient,
    private val facts: SaleLineFacts,
) {
    /** UC-REP-021 E3: the main supplier's code and name are `supplier.read`'s (UC-INV-002 A3), so grouping by them needs it. */
    fun mayGroup(
        groupBy: String,
        session: CurrentSession,
    ) {
        if (groupBy == "SUPPLIER" && RepCodes.SUPPLIER_READ !in session.permissions) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to RepCodes.SUPPLIER_READ))
        }
    }

    fun mayRead(session: CurrentSession) {
        if (RepCodes.STOCK_COST_READ !in session.permissions) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to RepCodes.STOCK_COST_READ))
        }
    }

    fun branch(id: UUID?): GroupRef? =
        id?.let {
            jdbc
                .sql("SELECT id, code, name FROM branch WHERE tenant_id = :tenant AND id = :id")
                .param("tenant", TenantContext.require())
                .param("id", it)
                .query { rs, _ -> GroupRef(rs.getObject("id", UUID::class.java), rs.getString("code"), rs.getString("name")) }
                .optional()
                .orElseThrow { RepQuery.invalid(BRANCH) }
        }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun families(
        from: LocalDate,
        to: LocalDate,
        branchId: UUID?,
    ): FamilyMarginsResponse {
        val branch = branch(branchId)
        val placed = place(facts.byProduct(from, to, branchId).filter { it.productKind == GOODS })
        val groups = linkedMapOf<Pair<String?, String?>, Triple<GroupRef?, GroupRef?, Sums>>()
        placed
            .sortedWith(compareBy(nullsLast()) { p: Placed -> p.klass?.code?.let { c -> c + "/" + (p.family?.code ?: "￿") } })
            .forEach { p ->
                val key = p.klass?.id?.toString() to p.family?.id?.toString()
                groups.getOrPut(key) { Triple(p.family, p.klass, Sums()) }.third.add(p.sales)
            }
        val items = groups.values.map { (family, klass, s) -> familyRow(family, klass, s) }
        val all = Sums().also { total -> placed.forEach { total.add(it.sales) } }
        return FamilyMarginsResponse(from, to, branch, items, familyRow(null, null, all))
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun abc(
        from: LocalDate,
        to: LocalDate,
        branchId: UUID?,
        groupBy: String,
    ): AbcResponse {
        val branch = branch(branchId)
        val placed = place(facts.byProduct(from, to, branchId))
        val groups = linkedMapOf<String, Pair<GroupRef, Sums>>()
        placed.forEach { p ->
            val ref: GroupRef =
                when (groupBy) {
                    "ITEM" -> GroupRef(p.sales.productId, p.code, p.name)
                    "CLASS" -> p.klass ?: NONE
                    "FAMILY" -> p.family ?: NONE
                    "BUSINESS_LINE" -> p.line ?: NONE
                    else -> p.supplier ?: NONE
                }
            groups.getOrPut(ref.id?.toString() ?: "") { ref to Sums() }.second.add(p.sales)
        }
        val rows = classify(groups.values.toList())
        val all = Sums().also { total -> placed.forEach { total.add(it.sales) } }
        val positive = rows.sumOf { maxOf(it.gain, 0) }
        val totals =
            AbcRow(
                GroupRef(null, null, null),
                all.quantity,
                all.net,
                all.cost,
                all.gain,
                all.marginBp,
                if (positive > 0) BP else 0,
                if (positive > 0) BP else 0,
                "",
            )
        return AbcResponse(from, to, branch, groupBy, WITHOUT_NOTES, rows, totals)
    }

    /**
     * BR-REP-026: groups with a goods product of no cost are SIN_COSTO; then a gain below 0 PERDIDA, at 0 SIN_APORTE; the others by
     * gain, largest first: A while the positive gain before them is under 80 %, B under 95 %, C after.
     */
    private fun classify(groups: List<Pair<GroupRef, Sums>>): List<AbcRow> {
        val byCode = compareBy<Pair<GroupRef, Sums>, String?>(nullsLast()) { it.first.code }.thenBy(nullsLast()) { it.first.id }
        val ranked =
            groups
                .filter {
                    !it.second.noCost && it.second.gain > 0
                }.sortedWith(compareByDescending<Pair<GroupRef, Sums>> { it.second.gain }.then(byCode))
        val positive = ranked.sumOf { it.second.gain }
        var before = 0L
        val out = mutableListOf<AbcRow>()
        ranked.forEach { (ref, s) ->
            val beforeBp = if (positive == 0L) 0 else before * BP / positive
            val abc =
                if (beforeBp < 8_000) {
                    "A"
                } else if (beforeBp < 9_500) {
                    "B"
                } else {
                    "C"
                }
            before += s.gain
            out += row(ref, s, halfAway(s.gain * BP, positive), halfAway(before * BP, positive), abc)
        }
        val rest = groups.filter { it.second.noCost || it.second.gain <= 0 }
        listOf("SIN_COSTO", "SIN_APORTE", "PERDIDA").forEach { label ->
            rest
                .filter {
                    when (label) {
                        "SIN_COSTO" -> it.second.noCost
                        "SIN_APORTE" -> !it.second.noCost && it.second.gain == 0L
                        else -> !it.second.noCost && it.second.gain < 0
                    }
                }.sortedWith(byCode)
                .forEach { (ref, s) -> out += row(ref, s, 0, if (positive == 0L) 0 else halfAway(before * BP, positive), label) }
        }
        return out
    }

    private fun row(
        ref: GroupRef,
        s: Sums,
        share: Long,
        cumulative: Long,
        abc: String,
    ) = AbcRow(ref, s.quantity, s.net, s.cost, s.gain, s.marginBp, share, cumulative, abc)

    private fun familyRow(
        family: GroupRef?,
        klass: GroupRef?,
        s: Sums,
    ) = FamilyMarginRow(family, klass, s.products, s.quantity, s.net, s.cost, s.gain, s.marginBp)

    /**
     * The products of [sales] with their node, family, class, business line (the product's, else its nearest node's, BR-INV-015) and
     * main supplier, in one statement over the products' primary key.
     */
    private fun place(sales: List<ProductSales>): List<Placed> {
        if (sales.isEmpty()) return emptyList()
        val ids = SqlArrayValue("uuid", *sales.map { it.productId }.distinct().toTypedArray())
        val rows =
            jdbc
                .sql(
                    "SELECT p.id, p.code, p.name, " +
                        "c.id AS c_id, c.code AS c_code, c.name AS c_name, f.id AS f_id, f.path AS f_code, f.name AS f_name, " +
                        "bl.id AS l_id, bl.code AS l_code, bl.name AS l_name, " +
                        "s.id AS s_id, s.code AS s_code, coalesce(s.trade_name, s.legal_name) AS s_name " +
                        "FROM product p " +
                        "LEFT JOIN item_class n ON n.tenant_id = p.tenant_id AND n.id = p.class_id " +
                        "LEFT JOIN item_class n2 ON n2.tenant_id = n.tenant_id AND n2.id = n.parent_id " +
                        "LEFT JOIN item_class n3 ON n3.tenant_id = n2.tenant_id AND n3.id = n2.parent_id " +
                        // The class is the level-1 node on the path, the family the level-2 one.
                        "LEFT JOIN item_class c ON c.tenant_id = p.tenant_id " +
                        "AND c.id = CASE n.level WHEN 1 THEN n.id WHEN 2 THEN n2.id ELSE n3.id END " +
                        "LEFT JOIN item_class f ON f.tenant_id = p.tenant_id " +
                        "AND f.id = CASE n.level WHEN 2 THEN n.id WHEN 3 THEN n2.id END " +
                        "LEFT JOIN business_line bl ON bl.tenant_id = p.tenant_id " +
                        "AND bl.id = coalesce(p.business_line_id, n.business_line_id, n2.business_line_id, n3.business_line_id) " +
                        "LEFT JOIN supplier s ON s.tenant_id = p.tenant_id AND s.id = p.main_supplier_id " +
                        "WHERE p.tenant_id = :tenant AND p.id = ANY(:ids) ORDER BY p.id",
                ).param("tenant", TenantContext.require())
                .param("ids", ids)
                .query { rs, _ ->
                    fun ref(prefix: String) =
                        rs.getObject("${prefix}_id", UUID::class.java)?.let {
                            GroupRef(it, rs.getString("${prefix}_code"), rs.getString("${prefix}_name"))
                        }
                    rs.getObject("id", UUID::class.java) to
                        listOf(rs.getString("code"), rs.getString("name")) to
                        listOf(ref("c"), ref("f"), ref("l"), ref("s"))
                }.list()
                .associate { (head, refs) -> head.first to (head.second to refs) }
        return sales.mapNotNull { s ->
            val (names, refs) = rows[s.productId] ?: return@mapNotNull null
            Placed(s, names[0], names[1], refs[0], refs[1], refs[2], refs[3])
        }
    }

    private companion object {
        val NONE = GroupRef(null, null, null)

        /** BR-REP-026 before 15d: credit and debit notes are not allocated (none exist). */
        const val WITHOUT_NOTES = true
    }
}

// ---- the endpoints ----------------------------------------------------------------------------------------------------------------

private const val BRANCH = "branchId"
private const val GROUP_BY = "groupBy"
private val GROUPS = listOf("ITEM", "CLASS", "FAMILY", "BUSINESS_LINE", "SUPPLIER")
private val DATE = Regex("^\\d{4}-\\d{2}-\\d{2}$")
private val UUID_FORMAT = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")

/** At most a year and a day between `from` and `to` (both included), so one read stays bounded. */
private const val MAX_DAYS = 366L

/** UC-REP-020 E1, UC-REP-021 E1: `from` and `to` dates in order, from 2026-01-01 to today in Guatemala, at most 366 days. */
private fun RepQuery.range(today: LocalDate): Pair<LocalDate, LocalDate> {
    fun date(name: String): LocalDate {
        val text = one(name) ?: throw RepQuery.invalid(name)
        if (!DATE.matches(text)) throw RepQuery.invalid(name)
        val date = runCatching { LocalDate.parse(text) }.getOrElse { throw RepQuery.invalid(name) }
        if (date.isBefore(RepQuery.FIRST_DASHBOARD_DATE) || date.isAfter(today)) throw RepQuery.invalid(name)
        return date
    }
    val from = date(RepQuery.FROM)
    val to = date(RepQuery.TO)
    if (from.isAfter(to) || ChronoUnit.DAYS.between(from, to) >= MAX_DAYS) throw RepQuery.invalid(RepQuery.FROM)
    return from to to
}

private fun RepQuery.branchId(): UUID? =
    one(BRANCH)?.let { text -> if (UUID_FORMAT.matches(text)) UUID.fromString(text) else throw RepQuery.invalid(BRANCH) }

/** UC-REP-020 and UC-REP-021, with their files. */
@RestController
@Tag(name = "REP")
internal class ProductProfitController(
    private val service: ProductProfitService,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    private fun today(): LocalDate = LocalDate.now(clock.withZone(ZoneId.of("America/Guatemala")))

    @RequiresPermission(RepPermissions.REPORT_READ)
    @GetMapping(FAMILIES, produces = [MediaType.APPLICATION_JSON_VALUE])
    @Operation(operationId = "getFamilyMargins", summary = "UC-REP-020: Margins per family")
    @Parameter(name = RepQuery.FROM, `in` = ParameterIn.QUERY, required = true, schema = Schema(type = "string", format = "date"))
    @Parameter(name = RepQuery.TO, `in` = ParameterIn.QUERY, required = true, schema = Schema(type = "string", format = "date"))
    @Parameter(name = BRANCH, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    fun families(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): FamilyMarginsResponse {
        val query = RepQuery(request, RepQuery.FROM, RepQuery.TO, BRANCH)
        service.mayRead(session)
        val (from, to) = query.range(today())
        return service.families(from, to, query.branchId())
    }

    @Hidden
    @RequiresPermission(RepPermissions.REPORT_READ)
    @GetMapping(FAMILIES, produces = [Csv.MEDIA_TYPE_VALUE])
    // One snapshot for the export too (read-write for its audit event), as ResultsByDimension's CSV.
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    fun familiesCsv(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<ByteArray> {
        val query = RepQuery(request, RepQuery.FROM, RepQuery.TO, BRANCH)
        service.mayRead(session)
        val (from, to) = query.range(today())
        val report = service.families(from, to, query.branchId())
        val csv = Csv()
        csv.row("Clase", "Familia", "Artículos", "Cantidad", "Ventas netas", "Costo", "Ganancia", "Margen (pb)")
        (report.items + report.totals).forEachIndexed { i, row ->
            val last = i == report.items.size
            csv.row(
                if (last) "Totales" else row.klass?.let { "${it.code} ${it.name}" } ?: "Sin clasificar",
                if (last) null else row.family?.let { "${it.code} ${it.name}" } ?: "Sin familia",
                row.products,
                row.quantity,
                Csv.money(row.netSales),
                Csv.money(row.cost),
                Csv.money(row.gain),
                row.marginBp,
            )
        }
        exported(session, "family-margins", from, to, report.branch)
        return csv.toResponse("margenes-por-familia-$from-$to.csv")
    }

    @RequiresPermission(RepPermissions.REPORT_READ)
    @GetMapping(ABC, produces = [MediaType.APPLICATION_JSON_VALUE])
    @Operation(operationId = "getAbcProfitability", summary = "UC-REP-021: ABC profitability")
    @Parameter(
        name = GROUP_BY,
        `in` = ParameterIn.QUERY,
        required = true,
        schema = Schema(type = "string", allowableValues = ["ITEM", "CLASS", "FAMILY", "BUSINESS_LINE", "SUPPLIER"]),
    )
    @Parameter(name = RepQuery.FROM, `in` = ParameterIn.QUERY, required = true, schema = Schema(type = "string", format = "date"))
    @Parameter(name = RepQuery.TO, `in` = ParameterIn.QUERY, required = true, schema = Schema(type = "string", format = "date"))
    @Parameter(name = BRANCH, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    fun abc(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): AbcResponse {
        val query = RepQuery(request, GROUP_BY, RepQuery.FROM, RepQuery.TO, BRANCH)
        service.mayRead(session)
        val groupBy = query.one(GROUP_BY)?.takeIf { it in GROUPS } ?: throw RepQuery.invalid(GROUP_BY)
        service.mayGroup(groupBy, session)
        val (from, to) = query.range(today())
        return service.abc(from, to, query.branchId(), groupBy)
    }

    @Hidden
    @RequiresPermission(RepPermissions.REPORT_READ)
    @GetMapping(ABC, produces = [Csv.MEDIA_TYPE_VALUE])
    // One snapshot for the export too (read-write for its audit event), as ResultsByDimension's CSV.
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    fun abcCsv(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<ByteArray> {
        val query = RepQuery(request, GROUP_BY, RepQuery.FROM, RepQuery.TO, BRANCH)
        service.mayRead(session)
        val groupBy = query.one(GROUP_BY)?.takeIf { it in GROUPS } ?: throw RepQuery.invalid(GROUP_BY)
        service.mayGroup(groupBy, session)
        val (from, to) = query.range(today())
        val report = service.abc(from, to, query.branchId(), groupBy)
        val csv = Csv()
        if (report.withoutNotes) csv.row("SIN NOTAS DE CRÉDITO")
        csv.row(
            "Código",
            "Nombre",
            "Cantidad",
            "Ventas netas",
            "Costo",
            "Ganancia",
            "Margen (pb)",
            "Participación (pb)",
            "Acumulado (pb)",
            "Clase",
        )
        report.items.forEach { row ->
            csv.row(
                row.group.code,
                row.group.name ?: "Sin asignar",
                row.quantity,
                Csv.money(row.netSales),
                Csv.money(row.cost),
                Csv.money(row.gain),
                row.marginBp,
                row.shareBp,
                row.cumulativeBp,
                row.abc,
            )
        }
        val t = report.totals
        csv.row("Totales", null, t.quantity, Csv.money(t.netSales), Csv.money(t.cost), Csv.money(t.gain), t.marginBp, null, null, null)
        exported(session, "abc-profitability", from, to, report.branch, groupBy)
        return csv.toResponse("rentabilidad-abc-$from-$to.csv")
    }

    private fun exported(
        session: CurrentSession,
        report: String,
        from: LocalDate,
        to: LocalDate,
        branch: GroupRef?,
        groupBy: String? = null,
    ) = audit.write(
        AuditEvent(
            actor = AuditActor.User(session.userId),
            action = "report.export",
            entityType = "report",
            entityId = null,
            after =
                listOfNotNull(
                    "report" to report,
                    "format" to "csv",
                    "from" to from.toString(),
                    "to" to to.toString(),
                    branch?.code?.let { "branch" to it },
                    groupBy?.let { "groupBy" to it },
                ).toMap(),
        ),
    )

    private companion object {
        const val FAMILIES = "/api/v1/reports/family-margins"
        const val ABC = "/api/v1/reports/abc-profitability"
    }
}
