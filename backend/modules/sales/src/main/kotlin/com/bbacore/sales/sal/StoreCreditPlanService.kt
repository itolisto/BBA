package com.bbacore.sales.sal

import com.bbacore.partners.api.StoreCreditMatrices
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.time.BusinessDate
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID

/**
 * UC-SAL-003 A20 and UC-SAL-049 (V270 build, track T-AR, slice A1; BR-SAL-046): an associate's credit sale gets its store-credit plan
 * written with it, and the plans per invoice are read. The matrix in force is read through `partners.api.StoreCreditMatrices`
 * without a lock; a sale keeps the version stamped on it. Plain SQL under the sale's own locks (the customer's lock is held).
 */
@Service
internal class StoreCreditPlanService(
    private val jdbc: JdbcClient,
    private val matrices: StoreCreditMatrices,
    private val collections: SaleCollections,
    private val clock: Clock,
) {
    // ---- UC-SAL-003 A20 -----------------------------------------------------------------------------------------------------------

    /**
     * The plan of a `SOCIO`'s credit sale, in the sale's transaction, after its lines are in: the split of its total into Abarrotes,
     * Souvenirs and the rest by the top-level class of each line's product (each line's amount net of its discount, IVA included),
     * the turn (1 plus the associate's open Souvenirs plans at the sale's date) and, with a version in force and an amount in its
     * range, the Souvenirs instalments (BR-SAL-046). Souvenirs with no version, above the last ceiling or a third purchase stay
     * pending (UC-SAL-054, slice A2).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    fun insert(
        saleId: UUID,
        customerId: UUID,
        saleDate: LocalDate,
        total: Long,
        session: CurrentSession,
    ) {
        val tenant = TenantContext.require()
        val split =
            jdbc
                .sql(
                    "SELECT coalesce(sum(l.base + l.vat) FILTER (WHERE split_part(k.path, '/', 1) = 'AB'), 0) AS groceries, " +
                        "coalesce(sum(l.base + l.vat) FILTER (WHERE split_part(k.path, '/', 1) = 'SO'), 0) AS souvenirs " +
                        "FROM sale_line l LEFT JOIN product p ON p.tenant_id = l.tenant_id AND p.id = l.product_id " +
                        "LEFT JOIN item_class k ON k.tenant_id = p.tenant_id AND k.id = p.class_id " +
                        "WHERE l.tenant_id = :tenant AND l.sale_id = :sale",
                ).param("tenant", tenant)
                .param("sale", saleId)
                .query { rs, _ -> rs.getLong("groceries") to rs.getLong("souvenirs") }
                .single()
        val (groceries, souvenirs) = split
        val other = total - groceries - souvenirs
        var matrixId: UUID? = null
        var turn: Int? = null
        var instalments: Int? = null
        if (souvenirs > 0) {
            val candidate = openSouvenirPlans(customerId, saleDate, saleId) + 1
            val matrix = matrices.inForce()
            val count = matrix?.instalmentsFor(souvenirs, candidate)
            if (matrix != null && count != null) {
                matrixId = matrix.id
                turn = candidate
                instalments = count
            }
        }
        val now = clock.instant().toSqlTimestamp()
        jdbc
            .sql(
                "INSERT INTO sale_store_credit (tenant_id, sale_id, customer_id, matrix_id, groceries, souvenirs, other, turn, " +
                    "instalments, first_month, created_at, created_by, updated_at, updated_by) VALUES (:tenant, :sale, :customer, " +
                    ":matrix, :groceries, :souvenirs, :other, :turn, :instalments, :first, :now, :user, :now, :user)",
            ).param("tenant", tenant)
            .param("sale", saleId)
            .param("customer", customerId)
            .param("matrix", matrixId)
            .param("groceries", groceries)
            .param("souvenirs", souvenirs)
            .param("other", other)
            .param("turn", turn)
            .param("instalments", instalments)
            .param("first", YearMonth.from(saleDate).plusMonths(1).atDay(1))
            .param("now", now)
            .param("user", session.userId)
            .update()
    }

    /**
     * The associate's Souvenirs plans open at [asOf] (V270's `pendientes`, L28785): a live plan of an earlier or same-day sale, other
     * than [excluding], whose Souvenirs are not all paid by then. In slice A1 nothing pays Souvenirs yet (the monthly batch is slice
     * A2), so every earlier plan with Souvenirs counts.
     */
    fun openSouvenirPlans(
        customerId: UUID,
        asOf: LocalDate,
        excluding: UUID,
    ): Int =
        jdbc
            .sql(
                "SELECT count(*) FROM sale_store_credit q JOIN sale s ON s.tenant_id = q.tenant_id AND s.id = q.sale_id " +
                    "WHERE q.tenant_id = :tenant AND q.customer_id = :customer AND q.sale_id <> :sale AND q.souvenirs > 0 " +
                    "AND s.status = 'EMITIDA' AND s.sale_date <= :asOf " +
                    // Slice A2: a plan whose Souvenirs the batch's applied receipts have fully paid is closed, not open.
                    "AND q.souvenirs > (SELECT COALESCE(sum(a.amount), 0) FROM store_credit_application a " +
                    "JOIN store_credit_batch_line bl ON bl.tenant_id = a.tenant_id AND bl.batch_id = a.batch_id " +
                    "AND bl.line_no = a.line_no " +
                    "JOIN receipt r ON r.tenant_id = a.tenant_id AND r.id = a.receipt_id AND r.status = 'CONTABILIZADO' " +
                    "WHERE bl.tenant_id = q.tenant_id AND bl.sale_id = q.sale_id AND bl.grp = 'SO')",
            ).param("tenant", TenantContext.require())
            .param("customer", customerId)
            .param("sale", excluding)
            .param("asOf", asOf)
            .query(Int::class.java)
            .single()

    // ---- UC-SAL-049 ---------------------------------------------------------------------------------------------------------------

    fun currentMonth(): YearMonth = YearMonth.from(BusinessDate.today(clock))

    /**
     * The plans per invoice with an open balance whose first month is on or before [month] (V270 L29201-29204): the split, the plan
     * and its schedule, and what falls due in [month]. Sorted in memory, as the 20f list (a company's open associate sales are
     * a few thousand).
     */
    @Transactional(readOnly = true)
    fun list(
        month: YearMonth,
        states: Set<StoreCreditPlanState>,
        customerId: UUID?,
        request: ListRequest,
    ): StoreCreditPlansResponse {
        val tenant = TenantContext.require()
        val ids =
            jdbc
                .sql(
                    "SELECT id FROM sale WHERE tenant_id = :tenant AND condition = 'CREDITO' AND status = 'EMITIDA' " +
                        "AND id IN (SELECT sale_id FROM sale_store_credit WHERE tenant_id = :tenant AND first_month <= :to" +
                        (if (customerId != null) " AND customer_id = :customer" else "") +
                        ") AND ${SaleCollections.OPEN} ORDER BY id",
                ).param("tenant", tenant)
                .param("to", month.atEndOfMonth())
                .also { if (customerId != null) it.param("customer", customerId) }
                .query(UUID::class.java)
                .list()
                .filterNotNull()
        val all = items(ids, month)
        val summary =
            StoreCreditPlansSummary(
                plans = all.size,
                groceriesDue =
                    all.sumOf { item ->
                        item.schedule.filter { it.group == StoreCreditPlanMath.AB && it.month == month.toString() }.sumOf { it.amount }
                    },
                souvenirsDue =
                    all.sumOf { item ->
                        item.schedule.filter { it.group == StoreCreditPlanMath.SO && it.month == month.toString() }.sumOf { it.amount }
                    },
                pending = all.count { it.state == StoreCreditPlanState.SOUVENIRS_PENDIENTES },
            )
        val kept = all.filter { states.isEmpty() || it.state in states }
        val sorted =
            kept.sortedWith(
                request.sort
                    .map { key ->
                        val base: Comparator<StoreCreditPlanItem> =
                            when (key.field) {
                                "saleDate" -> compareBy { it.sale.saleDate }
                                "customer" -> compareBy { it.customer.legalName.lowercase() }
                                else -> error("not a sortable field: ${key.field}")
                            }
                        if (key.descending) base.reversed() else base
                    }.fold(Comparator<StoreCreditPlanItem> { _, _ -> 0 }) { acc, next -> acc.then(next) }
                    .thenComparing(compareBy<StoreCreditPlanItem> { it.customer.legalName.lowercase() })
                    .thenComparing(compareBy { it.sale.saleDate })
                    .thenComparing(compareBy { it.sale.id }),
            )
        val page = sorted.drop(request.offset).take(request.size)
        return StoreCreditPlansResponse(
            month = month.toString(),
            items = page,
            summary = summary,
            page = PageInfo(request.size, sorted.size > request.offset + request.size, total = sorted.size.toLong()),
        )
    }

    private fun items(
        ids: List<UUID>,
        month: YearMonth,
    ): List<StoreCreditPlanItem> {
        if (ids.isEmpty()) return emptyList()

        class Row(
            val id: UUID,
            val number: String,
            val saleDate: LocalDate,
            val total: Long,
            val customerId: UUID,
            val code: String,
            val legalName: String,
            val employeeCode: String?,
            val groceries: Long,
            val souvenirs: Long,
            val other: Long,
            val turn: Int?,
            val instalments: Int?,
            val firstMonth: LocalDate,
            val matrixId: UUID?,
            val matrixNumber: Int?,
            val version: Long,
        )
        val rows =
            jdbc
                .sql(
                    "SELECT s.id, s.number, s.sale_date, s.total, c.id AS customer_id, c.code, c.legal_name, c.employee_code, " +
                        "q.groceries, q.souvenirs, q.other, q.turn, q.instalments, q.first_month, q.matrix_id, " +
                        "m.number AS matrix_number, " +
                        "q.version FROM sale s JOIN sale_store_credit q ON q.tenant_id = s.tenant_id AND q.sale_id = s.id " +
                        "JOIN customer c ON c.tenant_id = s.tenant_id AND c.id = s.customer_id " +
                        "LEFT JOIN store_credit_matrix m ON m.tenant_id = q.tenant_id AND m.id = q.matrix_id " +
                        "WHERE s.tenant_id = :tenant AND s.id = ANY(:ids) ORDER BY s.id",
                ).param("tenant", TenantContext.require())
                .param(
                    "ids",
                    org.springframework.jdbc.support
                        .SqlArrayValue("uuid", *ids.distinct().toTypedArray()),
                ).query { rs, _ ->
                    Row(
                        rs.getObject("id", UUID::class.java),
                        rs.getString("number"),
                        rs.getObject("sale_date", LocalDate::class.java),
                        rs.getLong("total"),
                        rs.getObject("customer_id", UUID::class.java),
                        rs.getString("code"),
                        rs.getString("legal_name"),
                        rs.getString("employee_code"),
                        rs.getLong("groceries"),
                        rs.getLong("souvenirs"),
                        rs.getLong("other"),
                        (rs.getObject("turn") as Number?)?.toInt(),
                        (rs.getObject("instalments") as Number?)?.toInt(),
                        rs.getObject("first_month", LocalDate::class.java),
                        rs.getObject("matrix_id", UUID::class.java),
                        (rs.getObject("matrix_number") as Number?)?.toInt(),
                        rs.getLong("version"),
                    )
                }.list()
        val collected = collections.collected(rows.map { it.id })
        return rows.map { row ->
            val schedule =
                StoreCreditPlanMath.schedule(row.groceries, row.souvenirs, row.instalments, YearMonth.from(row.firstMonth))
            StoreCreditPlanItem(
                sale = StoreCreditPlanSale(row.id, row.number, row.saleDate, row.total),
                customer = StoreCreditPlanCustomer(row.customerId, row.code, row.legalName, row.employeeCode),
                groceries = row.groceries,
                souvenirs = row.souvenirs,
                other = row.other,
                turn = row.turn,
                instalments = row.instalments,
                firstMonth = YearMonth.from(row.firstMonth).toString(),
                matrix = row.matrixId?.let { StoreCreditPlanMatrix(it, checkNotNull(row.matrixNumber)) },
                balance = row.total - (collected[row.id] ?: 0),
                dueInMonth = schedule.filter { it.month == month }.sumOf { it.amount },
                state =
                    if (row.souvenirs > 0 && row.instalments == null) {
                        StoreCreditPlanState.SOUVENIRS_PENDIENTES
                    } else {
                        StoreCreditPlanState.PROGRAMADA
                    },
                schedule = schedule.map { StoreCreditScheduleLine(it.group, it.no, it.of, it.month.toString(), it.amount) },
                version = row.version,
            )
        }
    }
}
