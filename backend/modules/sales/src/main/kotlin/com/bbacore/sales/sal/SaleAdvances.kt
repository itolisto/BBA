package com.bbacore.sales.sal

import com.bbacore.partners.api.Customers
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.ListResponse
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.tenant.TenantContext
import io.swagger.v3.oas.annotations.media.Schema
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate
import java.util.UUID

/** An advance (BR-SAL-033) as a sale applying it reads it, under its lock, with its live applications' sums (BR-SAL-034). */
internal class AdvanceRow(
    val id: UUID,
    val number: String,
    val customerId: UUID,
    val status: SaleStatus,
    val felStatus: FelStatus,
    val saleDate: LocalDate,
    val total: Long,
    val baseTotal: Long,
    val vatTotal: Long,
    val used: AdvanceUse,
    /** The authorised credit notes' total on the advance (slice 15d stage 5, UC-SAL-036 A3, BR-SAL-033). */
    val credited: Long = 0,
) {
    /** The open balance: the total less the live applications (those of a sale still EMITIDA) and the authorised credit notes. */
    val balance: Long get() = total - used.amount - credited
}

/** The live applications' sums of one advance, cents. */
internal class AdvanceUse(
    val amount: Long,
    val base: Long,
    val vat: Long,
)

/** UC-SAL-026's filters. */
internal class CustomerAdvanceFilter(
    val customerId: UUID?,
    val open: Boolean?,
    val from: LocalDate?,
    val to: LocalDate?,
)

@Schema(description = "UC-SAL-026: a customer's advance with its open balance (BR-SAL-033); cents")
internal data class CustomerAdvanceResponse(
    val id: UUID,
    @field:Schema(description = "VTA-YYYY-NNNNNN") val number: String,
    val customer: CustomerAdvanceCustomer,
    val saleDate: LocalDate,
    val status: SaleStatus,
    val felStatus: FelStatus,
    @field:Schema(description = "The advance line's description") val description: String,
    @field:Schema(description = "IVA included") val total: Long,
    @field:Schema(description = "The live applications' sum") val applied: Long,
    @field:Schema(description = "The authorised credit notes' sum (UC-SAL-036 A3)") val credited: Long,
    @field:Schema(description = "total - applied - credited while EMITIDA, else 0") val balance: Long,
)

internal data class CustomerAdvanceCustomer(
    val id: UUID,
    val code: String,
    val legalName: String,
)

/**
 * The advances of `sales.sal` (slice 14f stage 3, BR-SAL-033, BR-SAL-034): the lock a sale applying them takes, their balances, a
 * sale's applications both ways, and UC-SAL-026's list. An application is live while its applying sale is `EMITIDA`; nothing is
 * stored about it beyond its row (the database's `sale_advance_holds` reads it the same way).
 */
@Component
internal class SaleAdvances(
    private val jdbc: JdbcClient,
    private val customers: Customers,
) {
    /**
     * UC-SAL-003 step 3b: the advances among [ids] locked `FOR NO KEY UPDATE` in id order, after the quote and before the customer
     * (UseCase-SAL.md, "Lock order"), with their live sums read under the lock. An id that is not an advance of the company is absent.
     */
    fun lock(ids: Collection<UUID>): Map<UUID, AdvanceRow> {
        if (ids.isEmpty()) return emptyMap()
        val tenant = TenantContext.require()
        val rows =
            jdbc
                .sql(
                    "SELECT id, number, customer_id, status, fel_status, sale_date, total, base_total, vat_total FROM sale " +
                        "WHERE tenant_id = :tenant AND id IN (:ids) AND kind = 'ANTICIPO' ORDER BY id FOR NO KEY UPDATE",
                ).param("tenant", tenant)
                .param("ids", ids.distinct())
                .query { rs, _ ->
                    arrayOf<Any>(
                        rs.getObject("id", UUID::class.java),
                        rs.getString("number"),
                        rs.getObject("customer_id", UUID::class.java),
                        SaleStatus.valueOf(rs.getString("status")),
                        FelStatus.valueOf(rs.getString("fel_status")),
                        rs.getObject("sale_date", LocalDate::class.java),
                        rs.getLong("total"),
                        rs.getLong("base_total"),
                        rs.getLong("vat_total"),
                    )
                }.list()
        val used = used(rows.map { it[0] as UUID })
        val credited = credited(rows.map { it[0] as UUID })
        return rows.associate {
            val id = it[0] as UUID
            id to
                AdvanceRow(
                    id,
                    it[1] as String,
                    it[2] as UUID,
                    it[3] as SaleStatus,
                    it[4] as FelStatus,
                    it[5] as LocalDate,
                    it[6] as Long,
                    it[7] as Long,
                    it[8] as Long,
                    used[id] ?: NONE,
                    credited[id] ?: 0,
                )
        }
    }

    /** The authorised credit notes' totals of [advanceIds] (UC-SAL-036 A3); an advance with none is absent. */
    fun credited(advanceIds: Collection<UUID>): Map<UUID, Long> {
        if (advanceIds.isEmpty()) return emptyMap()
        return jdbc
            .sql(
                "SELECT n.sale_id, sum(n.total) AS total FROM sale_note n " +
                    "WHERE n.tenant_id = :tenant AND n.sale_id IN (:ids) AND n.type = 'NCV' AND n.status = 'AUTORIZADA' " +
                    "GROUP BY n.sale_id ORDER BY n.sale_id",
            ).param("tenant", TenantContext.require())
            .param("ids", advanceIds.distinct())
            .query { rs, _ -> rs.getObject("sale_id", UUID::class.java) to rs.getLong("total") }
            .list()
            .toMap()
    }

    /** The live applications' sums of [advanceIds] (those of a sale still EMITIDA); an advance with none is absent. */
    fun used(advanceIds: Collection<UUID>): Map<UUID, AdvanceUse> {
        if (advanceIds.isEmpty()) return emptyMap()
        return jdbc
            .sql(
                "SELECT a.advance_sale_id, sum(a.amount) AS amount, sum(a.base) AS base, sum(a.vat) AS vat " +
                    "FROM sale_advance_application a JOIN sale s ON s.tenant_id = a.tenant_id AND s.id = a.sale_id " +
                    "WHERE a.tenant_id = :tenant AND a.advance_sale_id IN (:ids) AND s.status = 'EMITIDA' " +
                    "GROUP BY a.advance_sale_id ORDER BY a.advance_sale_id",
            ).param("tenant", TenantContext.require())
            .param("ids", advanceIds.distinct())
            .query { rs, _ ->
                rs.getObject("advance_sale_id", UUID::class.java) to
                    AdvanceUse(rs.getLong("amount"), rs.getLong("base"), rs.getLong("vat"))
            }.list()
            .toMap()
    }

    /** UC-SAL-002: the advances [saleId] applies, in its order. */
    fun applicationsOf(saleId: UUID): List<SaleAdvanceApplicationView> =
        jdbc
            .sql(
                "SELECT v.id, v.number, v.sale_date, v.status, a.amount, a.base, a.vat FROM sale_advance_application a " +
                    "JOIN sale v ON v.tenant_id = a.tenant_id AND v.id = a.advance_sale_id " +
                    "WHERE a.tenant_id = :tenant AND a.sale_id = :sale ORDER BY a.line_no",
            ).param("tenant", TenantContext.require())
            .param("sale", saleId)
            .query { rs, _ -> view(rs) }
            .list()

    /** UC-SAL-002: the sales that apply the advance [advanceId], any status, oldest first. */
    fun appliedBy(advanceId: UUID): List<SaleAdvanceApplicationView> =
        jdbc
            .sql(
                "SELECT v.id, v.number, v.sale_date, v.status, a.amount, a.base, a.vat FROM sale_advance_application a " +
                    "JOIN sale v ON v.tenant_id = a.tenant_id AND v.id = a.sale_id " +
                    "WHERE a.tenant_id = :tenant AND a.advance_sale_id = :advance ORDER BY v.sale_date, v.number, v.id",
            ).param("tenant", TenantContext.require())
            .param("advance", advanceId)
            .query { rs, _ -> view(rs) }
            .list()

    /** UC-SAL-026. */
    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        filter: CustomerAdvanceFilter,
    ): ListResponse<CustomerAdvanceResponse> {
        val conditions = mutableListOf("s.tenant_id = :tenant", "s.kind = 'ANTICIPO'")
        val params = mutableMapOf<String, Any?>("tenant" to TenantContext.require())
        filter.customerId?.let {
            conditions += "s.customer_id = :customer"
            params["customer"] = it
        }
        filter.from?.let {
            conditions += "s.sale_date >= :from"
            params["from"] = it
        }
        filter.to?.let {
            conditions += "s.sale_date <= :to"
            params["to"] = it
        }
        val open = "(s.status = 'EMITIDA' AND s.total > coalesce(u.amount, 0) + coalesce(c.amount, 0))"
        filter.open?.let { conditions += if (it) open else "NOT $open" }
        val direction = if (request.sort.first().descending) " DESC" else " ASC"
        val order =
            request.sort.joinToString(", ") { key ->
                val dir = if (key.descending) " DESC" else " ASC"
                when (key.field) {
                    "saleDate" -> "s.sale_date$dir, s.number$dir"
                    "number" -> "s.number$dir"
                    else -> error("not a sortable field: ${key.field}") // ListSpec's whitelist comes first
                }
            } + ", s.id$direction"
        val rows =
            jdbc
                .sql(
                    "SELECT s.id, s.number, s.customer_id, s.sale_date, s.status, s.fel_status, s.total, l.description, " +
                        "coalesce(u.amount, 0) AS applied, coalesce(c.amount, 0) AS credited FROM sale s " +
                        "JOIN sale_line l ON l.tenant_id = s.tenant_id AND l.sale_id = s.id AND l.line_no = 1 " +
                        "LEFT JOIN LATERAL (SELECT sum(a.amount) AS amount FROM sale_advance_application a " +
                        "JOIN sale f ON f.tenant_id = a.tenant_id AND f.id = a.sale_id " +
                        "WHERE a.tenant_id = s.tenant_id AND a.advance_sale_id = s.id AND f.status = 'EMITIDA') u ON true " +
                        "LEFT JOIN LATERAL (SELECT sum(n.total) AS amount FROM sale_note n " +
                        "WHERE n.tenant_id = s.tenant_id AND n.sale_id = s.id AND n.type = 'NCV' AND n.status = 'AUTORIZADA') c ON true " +
                        "WHERE ${conditions.joinToString(" AND ")} ORDER BY $order LIMIT :limit OFFSET :offset",
                ).params(params + mapOf("limit" to request.size + 1, "offset" to request.offset))
                .query { rs, _ ->
                    val status = SaleStatus.valueOf(rs.getString("status"))
                    val total = rs.getLong("total")
                    val applied = rs.getLong("applied")
                    val credited = rs.getLong("credited")
                    PartialAdvance(
                        rs.getObject("id", UUID::class.java),
                        rs.getString("number"),
                        rs.getObject("customer_id", UUID::class.java),
                        rs.getObject("sale_date", LocalDate::class.java),
                        status,
                        FelStatus.valueOf(rs.getString("fel_status")),
                        rs.getString("description"),
                        total,
                        applied,
                        credited,
                        if (status == SaleStatus.EMITIDA) total - applied - credited else 0,
                    )
                }.list()
        val page = rows.take(request.size)
        val names = customers.find(page.map { it.customerId }.distinct())
        return ListResponse(
            page.map {
                val customer = names.getValue(it.customerId)
                CustomerAdvanceResponse(
                    it.id,
                    it.number,
                    CustomerAdvanceCustomer(customer.id, customer.code, customer.legalName),
                    it.saleDate,
                    it.status,
                    it.felStatus,
                    it.description,
                    it.total,
                    it.applied,
                    it.credited,
                    it.balance,
                )
            },
            PageInfo(size = request.size, hasNext = rows.size > request.size),
        )
    }

    private class PartialAdvance(
        val id: UUID,
        val number: String,
        val customerId: UUID,
        val saleDate: LocalDate,
        val status: SaleStatus,
        val felStatus: FelStatus,
        val description: String,
        val total: Long,
        val applied: Long,
        val credited: Long,
        val balance: Long,
    )

    private fun view(rs: java.sql.ResultSet) =
        SaleAdvanceApplicationView(
            rs.getObject("id", UUID::class.java),
            rs.getString("number"),
            rs.getObject("sale_date", LocalDate::class.java),
            SaleStatus.valueOf(rs.getString("status")),
            rs.getLong("amount"),
            rs.getLong("base"),
            rs.getLong("vat"),
        )

    private companion object {
        val NONE = AdvanceUse(0, 0, 0)
    }
}
