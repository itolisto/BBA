package com.bbacore.sales.sal

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.payroll.api.ActiveEmployeeFile
import com.bbacore.payroll.api.EmployeeFiles
import com.bbacore.payroll.api.StoreCreditDeductions
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.time.BusinessDate
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID

/**
 * UC-SAL-047, UC-SAL-048 and UC-SAL-003 A17 (slice 20f, BR-PRL-034, BR-PRL-014): an associate's credit sale recovered in the pay periods
 * of its employee, the plan set when the sale is issued and lengthened by `customer.approve`, and the list "Cuotas de nómina".
 * Plain SQL under the sale's lock.
 */
@Service
internal class PayrollInstalmentService(
    private val jdbc: JdbcClient,
    private val clock: Clock,
    private val audit: AuditWriter,
    private val collections: SaleCollections,
    private val employeeFiles: EmployeeFiles,
    private val deductions: StoreCreditDeductions,
) {
    // ---- UC-SAL-003 A17 -----------------------------------------------------------------------------------------------------------

    /**
     * The default plan of a `SOCIO`'s credit sale: 5 instalments from the first pay period that ends after the sale's date, by the
     * employee's frequency when a file matches the customer's employee code, else fortnightly. In the sale's transaction.
     */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    fun insertDefault(
        saleId: UUID,
        customerId: UUID,
        saleDate: LocalDate,
        session: CurrentSession,
    ) {
        val code =
            jdbc
                .sql("SELECT employee_code FROM customer WHERE tenant_id = :tenant AND id = :id")
                .param("tenant", TenantContext.require())
                .param("id", customerId)
                .query(String::class.java)
                .optional()
                .orElse(null)
        val monthly = code?.let { employeeFiles.activeByCodes(listOf(it))[it]?.frequency == MENSUAL } ?: false
        val now = clock.instant().toSqlTimestamp()
        jdbc
            .sql(
                "INSERT INTO sale_payroll_plan (tenant_id, sale_id, instalments, first_period_end, set_by, created_at, created_by, " +
                    "updated_at, updated_by) VALUES (:tenant, :sale, :instalments, :first, :user, :now, :user, :now, :user)",
            ).param("tenant", TenantContext.require())
            .param("sale", saleId)
            .param("instalments", PayrollInstalmentMath.MIN_INSTALMENTS)
            .param("first", PayrollInstalmentMath.firstPeriodEndAfter(saleDate, monthly))
            .param("user", session.userId)
            .param("now", now)
            .update()
    }

    // ---- UC-SAL-048 ---------------------------------------------------------------------------------------------------------------

    @Transactional
    fun setPlan(
        saleId: UUID,
        expectedVersion: Long,
        command: PayrollPlanCommand,
        session: CurrentSession,
    ): PayrollInstalmentItem {
        val tenant = TenantContext.require()
        val sale =
            jdbc
                .sql(
                    "SELECT s.number, s.status, s.fel_status, s.condition, s.sale_date, p.version, p.instalments, p.first_period_end " +
                        "FROM sale s LEFT JOIN sale_payroll_plan p ON p.tenant_id = s.tenant_id AND p.sale_id = s.id " +
                        "WHERE s.tenant_id = :tenant AND s.id = :id FOR NO KEY UPDATE OF s",
                ).param("tenant", tenant)
                .param("id", saleId)
                .query { rs, _ ->
                    StoredSale(
                        rs.getString("number"),
                        rs.getString("status"),
                        rs.getString("fel_status"),
                        rs.getString("condition"),
                        rs.getObject("sale_date", LocalDate::class.java),
                        rs.getLong("version"),
                        rs.getInt("instalments").takeUnless { rs.wasNull() },
                        rs.getObject("first_period_end", LocalDate::class.java),
                    )
                }.optional()
                .orElse(null) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        if (sale.instalments == null || sale.status != "EMITIDA" || sale.felStatus !in LIVE_FEL) {
            throw ApiException(SalErrorCode.SAL_STATUS_INVALID, mapOf("status" to sale.status, "felStatus" to sale.felStatus))
        }
        if (sale.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to sale.version))
        val taken = takenOf(saleId)
        val balance = sale.balanceOf(saleId)
        val current = checkNotNull(sale.firstPeriodEnd) { "a plan has its first period" }
        val first = command.firstPeriodEnd ?: current
        val invalid =
            balance <= 0 ||
                command.instalments !in PayrollInstalmentMath.MIN_INSTALMENTS..PayrollInstalmentMath.MAX_INSTALMENTS ||
                command.instalments < taken.live + 1 ||
                (first != current && (taken.ever > 0 || !PayrollInstalmentMath.isPeriodEnd(first) || !first.isAfter(sale.saleDate)))
        if (invalid) {
            throw ApiException(
                SalErrorCode.SAL_PAYROLL_PLAN_INVALID,
                mapOf("min" to PayrollInstalmentMath.MIN_INSTALMENTS, "max" to PayrollInstalmentMath.MAX_INSTALMENTS),
            )
        }
        val now = clock.instant().toSqlTimestamp()
        jdbc
            .sql(
                "UPDATE sale_payroll_plan SET instalments = :instalments, first_period_end = :first, set_by = :user, " +
                    "updated_at = :now, updated_by = :user, version = version + 1 WHERE tenant_id = :tenant AND sale_id = :id",
            ).param("instalments", command.instalments)
            .param("first", first)
            .param("user", session.userId)
            .param("now", now)
            .param("tenant", tenant)
            .param("id", saleId)
            .update()
        // The sale row is not touched (its guard admits only a status or certifier transition, BR-SAL-010): the plan carries its own
        // version, the `If-Match` of this call and the `version` of the item (the database's guard raises it by one).
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "sale.payroll_plan",
                entityType = "sale",
                entityId = saleId,
                before =
                    mapOf(
                        "number" to sale.number,
                        "instalments" to sale.instalments,
                        "firstPeriodEnd" to sale.firstPeriodEnd.toString(),
                    ),
                after = mapOf("number" to sale.number, "instalments" to command.instalments, "firstPeriodEnd" to first.toString()),
            ),
        )
        return checkNotNull(items(listOf(saleId), currentMonth()).singleOrNull()) { "the sale has its plan" }
    }

    private class StoredSale(
        val number: String,
        val status: String,
        val felStatus: String,
        val condition: String,
        val saleDate: LocalDate,
        val version: Long,
        val instalments: Int?,
        val firstPeriodEnd: LocalDate?,
    )

    private fun StoredSale.balanceOf(saleId: UUID): Long {
        val total =
            jdbc
                .sql(
                    "SELECT total FROM sale WHERE tenant_id = :tenant AND id = :id",
                ).param("tenant", TenantContext.require())
                .param("id", saleId)
                .query(Long::class.java)
                .single()
        return total - (collections.collected(listOf(saleId))[saleId] ?: 0)
    }

    private class Taken(
        val live: Int,
        val ever: Int,
    )

    private fun takenOf(saleId: UUID): Taken =
        jdbc
            .sql(
                "SELECT count(*) FILTER (WHERE released_at IS NULL) AS live, count(*) AS ever FROM sale_payroll_deduction " +
                    "WHERE tenant_id = :tenant AND sale_id = :id",
            ).param("tenant", TenantContext.require())
            .param("id", saleId)
            .query { rs, _ -> Taken(rs.getInt("live"), rs.getInt("ever")) }
            .single()

    // ---- UC-SAL-047 ---------------------------------------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    fun list(
        month: YearMonth,
        states: Set<InstalmentState>,
        customerId: UUID?,
        request: ListRequest,
    ): PayrollInstalmentsResponse {
        val tenant = TenantContext.require()
        val from = month.atDay(1)
        val to = month.atEndOfMonth()
        val ids =
            jdbc
                .sql(
                    "SELECT id FROM sale WHERE tenant_id = :tenant AND condition = 'CREDITO' AND status = 'EMITIDA' " +
                        "AND id IN (SELECT sale_id FROM sale_payroll_plan WHERE tenant_id = :tenant) " +
                        (if (customerId != null) "AND customer_id = :customer " else "") +
                        "AND (${SaleCollections.OPEN} " +
                        "OR id IN (SELECT d.sale_id FROM sale_payroll_deduction d WHERE d.tenant_id = :tenant " +
                        "AND (d.applied_at AT TIME ZONE 'America/Guatemala')::date BETWEEN :from AND :to) " +
                        "OR id IN (SELECT x.sale_id FROM receipt_application x JOIN receipt r ON r.tenant_id = x.tenant_id " +
                        "AND r.id = x.receipt_id WHERE x.tenant_id = :tenant AND x.sale_id IS NOT NULL " +
                        "AND r.status = 'CONTABILIZADO' AND r.receipt_date BETWEEN :from AND :to)) ORDER BY id",
                ).param("tenant", tenant)
                .param("from", from)
                .param("to", to)
                .also { if (customerId != null) it.param("customer", customerId) }
                .query(UUID::class.java)
                .list()
                .filterNotNull()
        val all = items(ids, month)
        val summary = summaryOf(all, month)
        val kept = all.filter { states.isEmpty() || it.state in states }
        val sorted =
            kept.sortedWith(
                request.sort
                    .map { key ->
                        val base: Comparator<PayrollInstalmentItem> =
                            when (key.field) {
                                "saleDate" -> compareBy { it.sale.saleDate }
                                "balance" -> compareBy { it.balance }
                                "customer" -> compareBy { it.customer.legalName.lowercase() }
                                else -> error("not a sortable field: ${key.field}")
                            }
                        if (key.descending) base.reversed() else base
                    }.fold(Comparator<PayrollInstalmentItem> { _, _ -> 0 }) { acc, next -> acc.then(next) }
                    .thenComparing(compareBy<PayrollInstalmentItem> { it.customer.legalName.lowercase() })
                    .thenComparing(compareBy { it.sale.saleDate })
                    .thenComparing(compareBy { it.sale.id }),
            )
        val page = sorted.drop(request.offset).take(request.size)
        return PayrollInstalmentsResponse(
            month = month.toString(),
            items = page,
            summary = summary,
            page = PageInfo(request.size, sorted.size > request.offset + request.size, total = sorted.size.toLong()),
        )
    }

    /** The month's figures: per pay period the instalments the run will deduct, and the open balance of the unmatched. */
    private fun summaryOf(
        all: List<PayrollInstalmentItem>,
        month: YearMonth,
    ): PayrollInstalmentSummary {
        val matched = all.filter { it.state == InstalmentState.DEDUCIENDO }
        val files = filesOf(matched.mapNotNull { it.customer.employeeCode })
        val periods =
            PayrollInstalmentMath.periodEnds(month).map { end ->
                val codes =
                    files.values
                        .filter { end == month.atEndOfMonth() || it.frequency != MENSUAL }
                        .map { it.employeeCode }
                val due = deductions.due(codes, end)
                PayrollInstalmentPeriod(end, due.size, due.sumOf { it.amount })
            }
        val unmatched = all.filter { it.state == InstalmentState.SIN_EXPEDIENTE }
        return PayrollInstalmentSummary(periods, PayrollInstalmentUnmatched(unmatched.size, unmatched.sumOf { it.balance }))
    }

    private fun filesOf(codes: Collection<String>): Map<String, ActiveEmployeeFile> = employeeFiles.activeByCodes(codes.distinct())

    /** The items of [ids] (UC-SAL-047's row), in no particular order. */
    private fun items(
        ids: List<UUID>,
        month: YearMonth,
    ): List<PayrollInstalmentItem> {
        if (ids.isEmpty()) return emptyList()
        val tenant = TenantContext.require()

        class Row(
            val id: UUID,
            val number: String,
            val saleDate: LocalDate,
            val total: Long,
            val version: Long,
            val customerId: UUID,
            val code: String,
            val legalName: String,
            val employeeCode: String?,
            val instalments: Int,
            val firstPeriodEnd: LocalDate,
        )
        val rows =
            jdbc
                .sql(
                    "SELECT s.id, s.number, s.sale_date, s.total, p.version, c.id AS customer_id, c.code, c.legal_name, " +
                        "c.employee_code, p.instalments, p.first_period_end FROM sale s " +
                        "JOIN customer c ON c.tenant_id = s.tenant_id AND c.id = s.customer_id " +
                        "JOIN sale_payroll_plan p ON p.tenant_id = s.tenant_id AND p.sale_id = s.id " +
                        "WHERE s.tenant_id = :tenant AND s.id = ANY(:ids) ORDER BY s.id",
                ).param("tenant", tenant)
                .param("ids", SqlArrayValue("uuid", *ids.distinct().toTypedArray()))
                .query { rs, _ ->
                    Row(
                        rs.getObject("id", UUID::class.java),
                        rs.getString("number"),
                        rs.getObject("sale_date", LocalDate::class.java),
                        rs.getLong("total"),
                        rs.getLong("version"),
                        rs.getObject("customer_id", UUID::class.java),
                        rs.getString("code"),
                        rs.getString("legal_name"),
                        rs.getString("employee_code"),
                        rs.getInt("instalments"),
                        rs.getObject("first_period_end", LocalDate::class.java),
                    )
                }.list()
        val collected = collections.collected(rows.map { it.id })

        class Live(
            val count: Int,
            val sum: Long,
            val last: LocalDate?,
        )
        val live =
            jdbc
                .sql(
                    "SELECT sale_id, count(*) AS n, sum(amount) AS total, max(period_end) AS last FROM sale_payroll_deduction " +
                        "WHERE tenant_id = :tenant AND sale_id = ANY(:ids) AND released_at IS NULL GROUP BY sale_id ORDER BY sale_id",
                ).param("tenant", tenant)
                .param("ids", SqlArrayValue("uuid", *rows.map { it.id }.toTypedArray()))
                .query { rs, _ ->
                    rs.getObject("sale_id", UUID::class.java) to
                        Live(rs.getInt("n"), rs.getLong("total"), rs.getObject("last", LocalDate::class.java))
                }.list()
                .toMap()
        val files = filesOf(rows.mapNotNull { it.employeeCode })
        return rows.map { row ->
            val balance = row.total - (collected[row.id] ?: 0)
            val mine = live[row.id]
            val taken = mine?.count ?: 0
            val file = row.employeeCode?.let { files[it] }
            val state =
                when {
                    balance <= 0 -> InstalmentState.SALDADA
                    file != null -> InstalmentState.DEDUCIENDO
                    else -> InstalmentState.SIN_EXPEDIENTE
                }
            val monthly = file?.frequency == MENSUAL
            val next =
                if (balance <= 0) {
                    null
                } else {
                    val earliest = maxOf(row.firstPeriodEnd, mine?.last?.plusDays(1) ?: row.firstPeriodEnd, month.atDay(1))
                    PayrollInstalmentNext(
                        PayrollInstalmentMath.firstPeriodEndOnOrAfter(earliest, monthly),
                        PayrollInstalmentMath.nextAmount(balance, row.instalments, taken),
                    )
                }
            PayrollInstalmentItem(
                sale = PayrollInstalmentSale(row.id, row.number, row.saleDate, row.total),
                customer = PayrollInstalmentCustomer(row.customerId, row.code, row.legalName, row.employeeCode),
                plan = PayrollInstalmentPlan(row.instalments, row.firstPeriodEnd),
                deducted = mine?.sum ?: 0,
                balance = balance,
                instalmentsLeft = if (balance <= 0) 0 else PayrollInstalmentMath.instalmentsLeft(row.instalments, taken),
                next = next,
                state = state,
                version = row.version,
            )
        }
    }

    fun currentMonth(): YearMonth = YearMonth.from(BusinessDate.today(clock))

    companion object {
        private const val MENSUAL = "MENSUAL"
        private val LIVE_FEL = setOf("PENDIENTE", "CERTIFICADO")
    }
}
