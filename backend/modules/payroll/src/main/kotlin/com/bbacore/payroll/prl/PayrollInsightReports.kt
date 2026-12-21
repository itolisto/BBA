package com.bbacore.payroll.prl

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditEventPage
import com.bbacore.audit.api.AuditEventQuery
import com.bbacore.audit.api.AuditEvents
import com.bbacore.audit.api.AuditSeverity
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.SortKey
import com.bbacore.org.api.DimensionKind
import com.bbacore.org.api.Dimensions
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.export.Csv
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import io.swagger.v3.oas.annotations.media.Schema
import org.springframework.beans.factory.ObjectProvider
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.util.UUID

// ---- UC-PRL-064: the provisions report ----------------------------------------------------------------------------------------------

/** One employee's four provisions of a month (BR-PRL-029), in cents. */
internal data class ProvisionRow(
    val employee: FileRef,
    val branch: DimensionCode?,
    val costCentre: DimensionCode?,
    val businessLine: DimensionCode?,
    val aguinaldo: Long,
    val bono14: Long,
    val vacation: Long,
    val severance: Long,
    @field:Schema(description = "The four provisions added")
    val total: Long,
)

/** The four provisions summed per value of the dimension asked by `groupBy`; a file with none falls in the group with no `id`. */
internal data class ProvisionGroup(
    @field:Schema(allowableValues = ["BRANCH", "COST_CENTRE", "BUSINESS_LINE"])
    val dimension: String,
    val id: UUID?,
    val code: String?,
    val aguinaldo: Long,
    val bono14: Long,
    val vacation: Long,
    val severance: Long,
    val total: Long,
)

internal data class ProvisionTotals(
    val aguinaldo: Long,
    val bono14: Long,
    val vacation: Long,
    val severance: Long,
    val total: Long,
)

/** UC-PRL-064: a month's provisions per employee and dimension, from the closed and paid ordinary and complementary runs. */
internal data class ProvisionReportResponse(
    @field:Schema(description = "`YYYY-MM`")
    val month: String,
    val rows: List<ProvisionRow>,
    @field:Schema(description = "Only when `groupBy` is given")
    val groups: List<ProvisionGroup>?,
    val totals: ProvisionTotals,
)

/** The filters of UC-PRL-064 other than the month, already read by the controller. */
internal data class ProvisionFilter(
    val employeeId: UUID?,
    val branchId: UUID?,
    val costCentreId: UUID?,
    val businessLineId: UUID?,
)

/**
 * UC-PRL-064 (T-PRL P4, N-43; BR-PRL-029): one aggregate over the provision lines of the `ORDINARIA` and `COMPLEMENTARIA` runs that are
 * `CERRADA` or `PAGADA` and whose period ends in the month; a benefit run's shortfall line belongs to a run of another kind and is left
 * out (it is in the account, UC-PRL-060). The dimensions are the labour file's. Not paged: a month holds a row for each employee.
 */
@Service
internal class PayrollProvisionReport(
    private val jdbc: JdbcClient,
    private val dimensions: Dimensions,
    private val audit: AuditWriter,
) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun report(
        month: YearMonth,
        groupBy: String?,
        filter: ProvisionFilter,
        sort: List<SortKey>,
    ): ProvisionReportResponse {
        val conditions =
            mutableListOf(
                "l.tenant_id = :tenant",
                "r.kind IN ('ORDINARIA', 'COMPLEMENTARIA')",
                "p.end_date >= :from",
                "p.end_date <= :to",
                "l.concept IN ('PROVISION_AGUINALDO', 'PROVISION_BONO14', 'PROVISION_VACATION', 'PROVISION_SEVERANCE')",
            )
        val params =
            mutableMapOf<String, Any?>(
                "tenant" to TenantContext.require(),
                "from" to month.atDay(1),
                "to" to month.atEndOfMonth(),
            )
        filter.employeeId?.let {
            conditions += "f.id = :employee"
            params["employee"] = it
        }
        filter.branchId?.let {
            conditions += "f.branch_id = :branch"
            params["branch"] = it
        }
        filter.costCentreId?.let {
            conditions += "f.cost_centre_id = :costCentre"
            params["costCentre"] = it
        }
        filter.businessLineId?.let {
            conditions += "f.business_line_id = :businessLine"
            params["businessLine"] = it
        }
        val order =
            (
                sort.map { key ->
                    val column =
                        when (key.field) {
                            "employeeCode" -> "f.employee_code"
                            "total" -> "sum(l.amount)"
                            else -> error("whitelisted by the list's spec")
                        }
                    if (key.descending) "$column DESC" else column
                } + "f.id"
            ).joinToString()

        class Read(
            val row: ProvisionRow,
            val branchId: UUID,
            val costCentreId: UUID?,
            val businessLineId: UUID?,
        )
        val read =
            jdbc
                .sql(
                    "SELECT f.id, f.employee_code, f.branch_id, f.cost_centre_id, f.business_line_id, " +
                        "coalesce(sum(l.amount) FILTER (WHERE l.concept = 'PROVISION_AGUINALDO'), 0) AS aguinaldo, " +
                        "coalesce(sum(l.amount) FILTER (WHERE l.concept = 'PROVISION_BONO14'), 0) AS bono14, " +
                        "coalesce(sum(l.amount) FILTER (WHERE l.concept = 'PROVISION_VACATION'), 0) AS vacation, " +
                        "coalesce(sum(l.amount) FILTER (WHERE l.concept = 'PROVISION_SEVERANCE'), 0) AS severance, " +
                        "sum(l.amount) AS total FROM payroll_posted_line l " +
                        "JOIN payroll_run r ON r.tenant_id = l.tenant_id AND r.id = l.run_id " +
                        "JOIN payroll_period p ON p.tenant_id = r.tenant_id AND p.id = r.period_id " +
                        "JOIN payroll_employee f ON f.tenant_id = l.tenant_id AND f.id = l.payroll_employee_id " +
                        "WHERE ${conditions.joinToString(" AND ")} " +
                        "GROUP BY f.id, f.employee_code, f.branch_id, f.cost_centre_id, f.business_line_id ORDER BY $order",
                ).params(params)
                .query { rs, _ ->
                    val branchId = rs.getObject("branch_id", UUID::class.java)
                    val costCentreId = rs.getObject("cost_centre_id", UUID::class.java)
                    val businessLineId = rs.getObject("business_line_id", UUID::class.java)
                    Read(
                        ProvisionRow(
                            employee = FileRef(rs.getObject("id", UUID::class.java), rs.getString("employee_code")),
                            branch = null,
                            costCentre = null,
                            businessLine = null,
                            aguinaldo = rs.getLong("aguinaldo"),
                            bono14 = rs.getLong("bono14"),
                            vacation = rs.getLong("vacation"),
                            severance = rs.getLong("severance"),
                            total = rs.getLong("total"),
                        ),
                        branchId,
                        costCentreId,
                        businessLineId,
                    )
                }.list()
        val dims =
            dimensions.findAll(
                mapOf(
                    DimensionKind.BRANCH to read.map { it.branchId },
                    DimensionKind.COST_CENTER to read.mapNotNull { it.costCentreId },
                    DimensionKind.BUSINESS_LINE to read.mapNotNull { it.businessLineId },
                ),
            )

        fun code(
            kind: DimensionKind,
            id: UUID?,
        ): DimensionCode? = id?.let { key -> dims[kind]?.get(key)?.let { DimensionCode(it.id, it.code) } }
        val rows =
            read.map {
                it.row.copy(
                    branch = code(DimensionKind.BRANCH, it.branchId),
                    costCentre = code(DimensionKind.COST_CENTER, it.costCentreId),
                    businessLine = code(DimensionKind.BUSINESS_LINE, it.businessLineId),
                )
            }
        val groups =
            groupBy?.let { dimension ->
                fun keyOf(row: ProvisionRow): DimensionCode? =
                    when (dimension) {
                        BRANCH -> row.branch
                        COST_CENTRE -> row.costCentre
                        else -> row.businessLine
                    }
                rows
                    .groupBy { keyOf(it)?.id }
                    .map { (id, members) ->
                        ProvisionGroup(
                            dimension = dimension,
                            id = id,
                            code = members.firstNotNullOfOrNull { keyOf(it)?.code },
                            aguinaldo = members.sumOf { it.aguinaldo },
                            bono14 = members.sumOf { it.bono14 },
                            vacation = members.sumOf { it.vacation },
                            severance = members.sumOf { it.severance },
                            total = members.sumOf { it.total },
                        )
                    }.sortedWith(compareBy<ProvisionGroup> { it.code == null }.thenBy { it.code }.thenBy { it.id?.toString() })
            }
        val totals =
            ProvisionTotals(
                aguinaldo = rows.sumOf { it.aguinaldo },
                bono14 = rows.sumOf { it.bono14 },
                vacation = rows.sumOf { it.vacation },
                severance = rows.sumOf { it.severance },
                total = rows.sumOf { it.total },
            )
        return ProvisionReportResponse(month.toString(), rows, groups, totals)
    }

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    fun csv(
        month: YearMonth,
        filter: ProvisionFilter,
        sort: List<SortKey>,
        session: CurrentSession,
    ): Csv {
        val report = report(month, null, filter, sort)
        val csv =
            Csv()
                .row("Provisiones de nómina ${report.month}")
                .row(
                    "Código",
                    "Sucursal",
                    "Centro de costo",
                    "Línea de negocio",
                    "Aguinaldo",
                    "Bono 14",
                    "Vacaciones",
                    "Indemnización",
                    "Total",
                )
        report.rows.forEach {
            csv.row(
                it.employee.code,
                it.branch?.code,
                it.costCentre?.code,
                it.businessLine?.code,
                Csv.money(it.aguinaldo),
                Csv.money(it.bono14),
                Csv.money(it.vacation),
                Csv.money(it.severance),
                Csv.money(it.total),
            )
        }
        report.totals.let {
            csv.row(
                "Total",
                "",
                "",
                "",
                Csv.money(it.aguinaldo),
                Csv.money(it.bono14),
                Csv.money(it.vacation),
                Csv.money(it.severance),
                Csv.money(it.total),
            )
        }
        exported(audit, "payroll-provisions", session, "month" to month.toString())
        return csv
    }

    companion object {
        const val BRANCH = "BRANCH"
        const val COST_CENTRE = "COST_CENTRE"
        const val BUSINESS_LINE = "BUSINESS_LINE"
        val GROUPS = listOf(BRANCH, COST_CENTRE, BUSINESS_LINE)
    }
}

// ---- UC-PRL-065: every employee's benefit balances ---------------------------------------------------------------------------------

/**
 * One file's benefit balances at a date, in cents, each the sum over the benefit's cycles of the account's balance (UC-PRL-060's
 * definition: the approved openings plus the accruals, less what was paid and less the paid applications no run nets, BR-PRL-048).
 * [vacationDays] is the vacation days' balance in thousandths (BR-PRL-049).
 */
internal data class FileBenefitBalances(
    val aguinaldo: Long,
    val bono14: Long,
    val vacation: Long,
    val vacationDays: Long,
    val severance: Long,
)

/**
 * What UC-PRL-065 needs of the benefit accounts: the balances of many files at one date, in a fixed number of statements. The benefit
 * account code of T-PRL P4 (UC-PRL-060) implements it; a file missing from the answer has no balance (all zero).
 */
internal interface BenefitBalances {
    fun balancesAt(
        fileIds: Collection<UUID>,
        date: LocalDate,
    ): Map<UUID, FileBenefitBalances>
}

internal data class BenefitBalanceItem(
    val employee: FileRef,
    @field:Schema(allowableValues = ["ACTIVO", "BAJA"])
    val status: String,
    val aguinaldo: Long,
    val bono14: Long,
    val vacation: Long,
    @field:Schema(description = "Thousandths of a day")
    val vacationDays: Long,
    val severance: Long,
)

internal data class BenefitBalanceTotals(
    val aguinaldo: Long,
    val bono14: Long,
    val vacation: Long,
    val vacationDays: Long,
    val severance: Long,
)

/** UC-PRL-065: the page and the totals of the filtered set. */
internal data class BenefitBalanceReportResponse(
    val date: String,
    val items: List<BenefitBalanceItem>,
    val totals: BenefitBalanceTotals,
    val page: PageInfo,
)

/** The filters of UC-PRL-065, already read by the controller. */
internal data class BenefitBalanceFilter(
    val date: LocalDate?,
    val statuses: List<String>,
    val branchId: UUID?,
    val costCentreId: UUID?,
    val businessLineId: UUID?,
)

/**
 * UC-PRL-065 (T-PRL P4, N-43, N-41): the files that match the filters (a company has hundreds), their balances from [BenefitBalances]
 * in one call (taken from an [ObjectProvider]: the benefit account code implements [BenefitBalances], and the application starts
 * without it), sorted in memory by the field asked (the balances are computed, not stored) with the file's id last, and paged by
 * offset. The totals add up the whole filtered set.
 */
@Service
internal class PayrollBenefitBalanceReport(
    private val jdbc: JdbcClient,
    private val balances: ObjectProvider<BenefitBalances>,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    private class Head(
        val id: UUID,
        val code: String,
        val status: String,
    )

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun report(
        filter: BenefitBalanceFilter,
        sort: List<SortKey>,
        page: Int,
        size: Int,
    ): BenefitBalanceReportResponse {
        val all = all(filter, sort)
        val offset = (page - 1) * size
        val slice = all.items.drop(offset).take(size + 1)
        return BenefitBalanceReportResponse(
            date = all.date.toString(),
            items = slice.take(size),
            totals = all.totals,
            page = PageInfo(size = size, hasNext = slice.size > size),
        )
    }

    private class Everything(
        val date: LocalDate,
        val items: List<BenefitBalanceItem>,
        val totals: BenefitBalanceTotals,
    )

    private fun all(
        filter: BenefitBalanceFilter,
        sort: List<SortKey>,
    ): Everything {
        val date = filter.date ?: LocalDate.now(clock.withZone(GUATEMALA))
        val conditions = mutableListOf("f.tenant_id = :tenant")
        val params = mutableMapOf<String, Any?>("tenant" to TenantContext.require())
        if (filter.statuses.isNotEmpty()) {
            conditions += "f.status = ANY(:statuses)"
            params["statuses"] = SqlArrayValue("text", *filter.statuses.toTypedArray())
        }
        filter.branchId?.let {
            conditions += "f.branch_id = :branch"
            params["branch"] = it
        }
        filter.costCentreId?.let {
            conditions += "f.cost_centre_id = :costCentre"
            params["costCentre"] = it
        }
        filter.businessLineId?.let {
            conditions += "f.business_line_id = :businessLine"
            params["businessLine"] = it
        }
        val heads =
            jdbc
                .sql(
                    "SELECT f.id, f.employee_code, f.status FROM payroll_employee f WHERE ${conditions.joinToString(" AND ")} " +
                        "ORDER BY f.employee_code, f.id",
                ).params(params)
                .query { rs, _ -> Head(rs.getObject("id", UUID::class.java), rs.getString("employee_code"), rs.getString("status")) }
                .list()
        val known = balances.getObject().balancesAt(heads.map { it.id }, date)
        val zero = FileBenefitBalances(0, 0, 0, 0, 0)
        val items =
            heads
                .map { head ->
                    val b = known[head.id] ?: zero
                    BenefitBalanceItem(
                        FileRef(head.id, head.code),
                        head.status,
                        b.aguinaldo,
                        b.bono14,
                        b.vacation,
                        b.vacationDays,
                        b.severance,
                    )
                }.sortedWith(comparatorOf(sort))
        val totals =
            BenefitBalanceTotals(
                aguinaldo = items.sumOf { it.aguinaldo },
                bono14 = items.sumOf { it.bono14 },
                vacation = items.sumOf { it.vacation },
                vacationDays = items.sumOf { it.vacationDays },
                severance = items.sumOf { it.severance },
            )
        return Everything(date, items, totals)
    }

    /** The sort keys in order, the file's id last (a tie never reorders between pages). */
    private fun comparatorOf(sort: List<SortKey>): Comparator<BenefitBalanceItem> {
        var comparator: Comparator<BenefitBalanceItem>? = null
        for (key in sort) {
            val part: Comparator<BenefitBalanceItem> =
                when (key.field) {
                    "employeeCode" -> compareBy<BenefitBalanceItem> { it.employee.code }
                    "aguinaldo" -> compareBy<BenefitBalanceItem> { it.aguinaldo }
                    "bono14" -> compareBy<BenefitBalanceItem> { it.bono14 }
                    "vacation" -> compareBy<BenefitBalanceItem> { it.vacation }
                    "severance" -> compareBy<BenefitBalanceItem> { it.severance }
                    else -> error("whitelisted by the list's spec")
                }
            val directed = if (key.descending) part.reversed() else part
            comparator = comparator?.then(directed) ?: directed
        }
        val byId = Comparator<BenefitBalanceItem> { a, b -> a.employee.id.compareTo(b.employee.id) }
        return comparator?.then(byId) ?: byId
    }

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    fun csv(
        filter: BenefitBalanceFilter,
        sort: List<SortKey>,
        session: CurrentSession,
    ): Csv {
        val all = all(filter, sort)
        val csv =
            Csv()
                .row("Saldos de prestaciones al ${all.date}")
                .row("Código", "Estado", "Aguinaldo", "Bono 14", "Vacaciones", "Días de vacaciones", "Indemnización")
        all.items.forEach {
            csv.row(
                it.employee.code,
                it.status,
                Csv.money(it.aguinaldo),
                Csv.money(it.bono14),
                Csv.money(it.vacation),
                it.vacationDays.toString(),
                Csv.money(it.severance),
            )
        }
        all.totals.let {
            csv.row(
                "Total",
                "",
                Csv.money(it.aguinaldo),
                Csv.money(it.bono14),
                Csv.money(it.vacation),
                it.vacationDays.toString(),
                Csv.money(it.severance),
            )
        }
        exported(audit, "payroll-benefits", session, "date" to all.date.toString())
        return csv
    }

    companion object {
        val GUATEMALA: ZoneId = ZoneId.of("America/Guatemala")
    }
}

// ---- UC-PRL-066: payroll's event log ------------------------------------------------------------------------------------------------

/** The actor of an event of the log. */
internal data class PayrollEventActor(
    val type: String,
    val id: UUID?,
    val name: String?,
)

/** One event of payroll's log: no amount and no salary, only the keys that name the record (UC-AUD-001). */
internal data class PayrollEventItem(
    val id: UUID,
    val occurredAt: Instant,
    val severity: AuditSeverity,
    val action: String,
    val entityType: String,
    val entityId: UUID?,
    val actor: PayrollEventActor,
    val summary: Map<String, Any?>,
)

internal data class PayrollEventPage(
    val items: List<PayrollEventItem>,
    val page: PageInfo,
)

/** The filters of UC-PRL-066, already read by the controller. */
internal data class PayrollEventFilter(
    val dateFrom: LocalDate?,
    val dateTo: LocalDate?,
    val entityTypes: List<String>,
    val entityId: UUID?,
    val actions: List<String>,
    val actorId: UUID?,
    val severities: List<AuditSeverity>,
    val descending: Boolean,
    val cursor: String?,
    val size: Int,
)

/**
 * UC-PRL-066 (T-PRL P4, N-43; BR-PRL-015): the `audit_event` rows of payroll's entity types through `audit.api.AuditEvents`, which `audit`
 * owns; the permission (`payroll.read`) is the controller's, so the read does not ask for `audit.read`. The entity types the caller
 * names, or every payroll type when it names none, are the only ones the read can reach.
 */
@Service
internal class PayrollEventLog(
    private val events: AuditEvents,
) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun page(filter: PayrollEventFilter): PayrollEventPage {
        val read: AuditEventPage =
            events.page(
                AuditEventQuery(
                    entityTypes = (filter.entityTypes.ifEmpty { ENTITY_TYPES }).toSet(),
                    entityId = filter.entityId,
                    actions = filter.actions.toSet(),
                    actorId = filter.actorId,
                    severities = filter.severities.toSet(),
                    dateFrom = filter.dateFrom,
                    dateTo = filter.dateTo,
                    descending = filter.descending,
                    cursor = filter.cursor,
                    size = filter.size,
                ),
            )
        return PayrollEventPage(
            items =
                read.items.map {
                    PayrollEventItem(
                        id = it.id,
                        occurredAt = it.occurredAt,
                        severity = it.severity,
                        action = it.action,
                        entityType = it.entityType,
                        entityId = it.entityId,
                        actor = PayrollEventActor(it.actorType, it.actorId, it.actorName),
                        summary = it.summary,
                    )
                },
            page = PageInfo(size = filter.size, hasNext = read.hasNext, nextCursor = read.nextCursor),
        )
    }

    companion object {
        /**
         * The entity types payroll writes to `audit_event` (the part of an action before the dot). One constant; a test fails when a
         * payroll write names a type that is not here. The attendance's two and the contribution's payment are payroll's too.
         */
        val ENTITY_TYPES =
            listOf(
                "payroll_settings",
                "payroll_employee",
                "payroll_period",
                "payroll_novelty",
                "payroll_run",
                "payroll_payment",
                "payroll_lot",
                "payroll_held_case",
                "payroll_contribution",
                "payroll_contribution_payment",
                "payroll_pay_change",
                "payroll_file_change",
                "payroll_monthly_entry",
                "payroll_movement",
                "payroll_hr_control",
                "payroll_hr_declaration",
                "payroll_run_annex",
                "payroll_run_card",
                "payroll_operator_report",
                "payroll_settlement_draft",
                "payroll_loan",
                "payroll_staff_document",
                "payroll_benefit_opening",
                "payroll_benefit_application",
                "attendance_import",
                "attendance_row",
            )
    }
}

// ---- shared -------------------------------------------------------------------------------------------------------------------------

/** The audit event of a CSV download, as the salary book's (`report.export`, ADR-0010). */
internal fun exported(
    audit: AuditWriter,
    report: String,
    session: CurrentSession,
    vararg parameters: Pair<String, Any?>,
) {
    audit.write(
        AuditEvent(
            actor = AuditActor.User(session.userId),
            action = "report.export",
            entityType = "report",
            entityId = null,
            after = mapOf("report" to report, "format" to "csv") + parameters,
        ),
    )
}

/** UC-PRL-064..066: a query value that is not what the endpoint takes. */
internal fun invalidQuery(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))
