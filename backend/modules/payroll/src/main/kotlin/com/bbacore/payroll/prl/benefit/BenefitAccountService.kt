package com.bbacore.payroll.prl.benefit

import com.bbacore.payroll.prl.BenefitBalances
import com.bbacore.payroll.prl.FileBenefitBalances
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.time.BusinessDate
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate
import java.util.UUID

/** The facts of a labour file the benefit accounts and their applications need. */
internal class BenefitFile(
    val id: UUID,
    val code: String,
    val employeeId: UUID,
    val status: String,
    val hireDate: LocalDate,
    val branchId: UUID,
    val costCentreId: UUID?,
    val businessLineId: UUID?,
)

/** One benefit's account for one cycle, at a date: the figures of UC-PRL-060 (cents) and, for vacation, the days (thousandths). */
internal class BenefitAccount(
    val benefit: BenefitKind,
    val cycleStart: LocalDate,
) {
    var opening = 0L
    var accrued = 0L
    var paid = 0L
    var applied = 0L
    var authorised = 0L
    var daysOpening = 0L
    var daysEarned = 0L
    var daysTaken = 0L

    /** BR-PRL-049: the day the cycle's approved vacation opening was recorded (`America/Guatemala`); the accrual counts after it. */
    var openedOn: LocalDate? = null

    val balance: Long get() = opening + accrued - paid - applied

    /** The balance less what the cycle's `AUTORIZADA` applications reserve; below 0 when they reserve more than is left. */
    val available: Long get() = balance - authorised

    val daysBalance: Long get() = daysOpening + daysEarned - daysTaken

    val isEmpty: Boolean
        get() =
            opening == 0L &&
                accrued == 0L &&
                paid == 0L &&
                applied == 0L &&
                authorised == 0L &&
                daysOpening == 0L &&
                daysEarned == 0L &&
                daysTaken == 0L
}

/**
 * UC-PRL-060 (BR-PRL-048, BR-PRL-049): the benefit accounts of one labour file, a read of payroll's records with no movement table.
 * For each benefit and cycle: the approved openings, the `PROVISION_*` lines of the closed and paid runs, less the benefit runs'
 * payment lines, the vacation lines (charged to the oldest cycle that holds a balance) and the paid applications no run netted; the
 * `AUTORIZADA` applications reserve balance without moving it. Voided runs and applications and the ones still waiting are left out.
 * The requests, the approvals and the payment of an application ask the same read for the cycle's available balance ([availableFor]).
 */
@Service
internal class BenefitAccountService(
    private val jdbc: JdbcClient,
    private val clock: Clock,
) : BenefitBalances {
    private class OpeningRow(
        val fileId: UUID,
        val benefit: BenefitKind,
        val cycleStart: LocalDate,
        val amount: Long,
        val days: Long?,
        val recordedOn: LocalDate,
    )

    private class LineRow(
        val fileId: UUID,
        val concept: String,
        val amount: Long,
        val quantity: Long,
        val periodEnd: LocalDate,
    )

    private class ApplicationRow(
        val fileId: UUID,
        val id: UUID,
        val benefit: BenefitKind,
        val cycleStart: LocalDate,
        val amount: Long,
        val status: String,
        val nettedRunId: UUID?,
        val applicationDate: LocalDate,
        val paymentDate: LocalDate?,
    )

    /** What the accounts of several files are computed from: one batch of reads, grouped by file. */
    private class Facts(
        val openings: Map<UUID, List<OpeningRow>>,
        val lines: Map<UUID, List<LineRow>>,
        val applications: Map<UUID, List<ApplicationRow>>,
        val unclosedDays: Map<UUID, Long>,
    )

    // ---- UC-PRL-060 ---------------------------------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    fun read(
        fileId: UUID,
        date: LocalDate?,
    ): BenefitsResponse {
        val today = BusinessDate.today(clock)
        if (date != null && date.isAfter(today.plusYears(1))) {
            throw ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to "date"))
        }
        val at = date ?: today
        val file = file(fileId, "") ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        val accounts =
            accounts(file, at, at, null)
                .filterNot { it.isEmpty }
                .map { account ->
                    BenefitAccountResponse(
                        benefit = account.benefit,
                        cycleStart = account.cycleStart,
                        cycleEnd = BenefitCycles.end(account.benefit, account.cycleStart, file.hireDate),
                        opening = account.opening,
                        accrued = account.accrued,
                        paid = account.paid,
                        applied = account.applied,
                        authorised = account.authorised,
                        balance = account.balance,
                        available = maxOf(account.available, 0L),
                        days =
                            if (account.benefit == BenefitKind.VACACION) {
                                BenefitDays(account.daysOpening, account.daysEarned, account.daysTaken, account.daysBalance)
                            } else {
                                null
                            },
                    )
                }
        val openings =
            jdbc
                .sql(
                    "$OPENING_SELECT WHERE o.tenant_id = :tenant AND o.payroll_employee_id = :file " +
                        "ORDER BY o.created_at DESC, o.id DESC",
                ).param("tenant", TenantContext.require())
                .param("file", fileId)
                .query { rs, _ -> openingOf(rs) }
                .list()
        val applications =
            jdbc
                .sql(
                    "$APPLICATION_SELECT WHERE a.tenant_id = :tenant AND a.payroll_employee_id = :file " +
                        "ORDER BY a.created_at DESC, a.id DESC",
                ).param("tenant", TenantContext.require())
                .param("file", fileId)
                .query { rs, _ -> applicationOf(rs) }
                .list()
        return BenefitsResponse(fileId, at, accounts, openings, applications)
    }

    // ---- the read the applications share ------------------------------------------------------------------------------------

    /**
     * The labour file [id], or null. [lock] is an SQL locking clause written by the caller (`""`, `" FOR SHARE"`, `" FOR NO KEY UPDATE"`),
     * never a client value.
     */
    fun file(
        id: UUID,
        lock: String,
    ): BenefitFile? =
        jdbc
            .sql(
                "SELECT id, employee_code, employee_id, status, hire_date, branch_id, cost_centre_id, business_line_id " +
                    "FROM payroll_employee WHERE tenant_id = :tenant AND id = :id$lock",
            ).param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ ->
                BenefitFile(
                    id = rs.getObject("id", UUID::class.java),
                    code = rs.getString("employee_code"),
                    employeeId = rs.getObject("employee_id", UUID::class.java),
                    status = rs.getString("status"),
                    hireDate = rs.getObject("hire_date", LocalDate::class.java),
                    branchId = rs.getObject("branch_id", UUID::class.java),
                    costCentreId = rs.getObject("cost_centre_id", UUID::class.java),
                    businessLineId = rs.getObject("business_line_id", UUID::class.java),
                )
            }.optional()
            .orElse(null)

    /**
     * What the cycle of [benefit] starting on [cycleStart] has available at [date] (UC-PRL-067, UC-PRL-069, UC-PRL-071): its balance less
     * the other `AUTORIZADA` applications of the cycle, [excluding] the application being decided; every paid application counts, whenever
     * it was paid. Below 0 when the reserved amounts exceed the balance.
     */
    fun availableFor(
        file: BenefitFile,
        benefit: BenefitKind,
        cycleStart: LocalDate,
        date: LocalDate,
        excluding: UUID?,
    ): Long =
        accounts(file, date, null, excluding)
            .firstOrNull { it.benefit == benefit && it.cycleStart == cycleStart }
            ?.available ?: 0L

    /**
     * Every account of [file] at [date]: the cycles with a movement, an opening or (vacation) days, from the earliest to the one that holds
     * the date. [until] limits the paid and the authorised applications to those dated on or before it (null: all of them); [excluding] is
     * an application left out of the `AUTORIZADA` ones.
     */
    private fun accounts(
        file: BenefitFile,
        date: LocalDate,
        until: LocalDate?,
        excluding: UUID?,
    ): List<BenefitAccount> = accounts(file, date, until, excluding, facts(listOf(file.id), date))

    private fun accounts(
        file: BenefitFile,
        date: LocalDate,
        until: LocalDate?,
        excluding: UUID?,
        facts: Facts,
    ): List<BenefitAccount> {
        val byKey = LinkedHashMap<Pair<BenefitKind, LocalDate>, BenefitAccount>()

        fun account(
            benefit: BenefitKind,
            start: LocalDate,
        ) = byKey.getOrPut(benefit to start) { BenefitAccount(benefit, start) }

        fun cycle(
            benefit: BenefitKind,
            on: LocalDate,
        ) = BenefitCycles.start(benefit, on, file.hireDate)

        for (row in facts.openings[file.id].orEmpty()) {
            val target = account(row.benefit, cycle(row.benefit, row.cycleStart))
            target.opening += row.amount
            target.daysOpening += row.days ?: 0L
            if (row.benefit == BenefitKind.VACACION) target.openedOn = row.recordedOn
        }
        var vacationPaid = 0L
        var vacationDays = 0L
        for (line in facts.lines[file.id].orEmpty()) {
            when (line.concept) {
                "PROVISION_AGUINALDO" -> account(BenefitKind.AGUINALDO, cycle(BenefitKind.AGUINALDO, line.periodEnd)).accrued += line.amount
                "PROVISION_BONO14" -> account(BenefitKind.BONO14, cycle(BenefitKind.BONO14, line.periodEnd)).accrued += line.amount
                "PROVISION_SEVERANCE" ->
                    account(BenefitKind.INDEMNIZACION, cycle(BenefitKind.INDEMNIZACION, line.periodEnd)).accrued += line.amount
                "PROVISION_VACATION" -> account(BenefitKind.VACACION, cycle(BenefitKind.VACACION, line.periodEnd)).accrued += line.amount
                "AGUINALDO_PAGO" -> account(BenefitKind.AGUINALDO, cycle(BenefitKind.AGUINALDO, line.periodEnd)).paid += line.amount
                "BONO14_PAGO" -> account(BenefitKind.BONO14, cycle(BenefitKind.BONO14, line.periodEnd)).paid += line.amount
                "VACACION" -> {
                    vacationPaid += line.amount
                    vacationDays += line.quantity
                }
            }
        }
        for (row in facts.applications[file.id].orEmpty()) {
            if (row.benefit == BenefitKind.VACACION || row.id == excluding) continue
            val target = account(row.benefit, row.cycleStart)
            val paidInTime = until == null || row.paymentDate?.isAfter(until) == false
            val dueInTime = until == null || !row.applicationDate.isAfter(until)
            when {
                row.status == "PAGADA" && row.nettedRunId == null && paidInTime -> target.applied += row.amount
                row.status == "AUTORIZADA" && dueInTime -> target.authorised += row.amount
            }
        }
        vacationDays += facts.unclosedDays[file.id] ?: 0L
        vacation(file, date, byKey.values.filter { it.benefit == BenefitKind.VACACION }.map { it.cycleStart }) { start ->
            account(BenefitKind.VACACION, start)
        }.let { cycles ->
            cycles.forEach { it.daysEarned = BenefitCycles.earnedDays(it.cycleStart, date, it.openedOn, it.daysOpening) }
            allocate(cycles.map { it.opening + it.accrued }, vacationPaid).forEachIndexed { index, part -> cycles[index].paid = part }
            allocate(cycles.map { it.daysOpening + it.daysEarned }, vacationDays).forEachIndexed { index, part ->
                cycles[index].daysTaken = part
            }
        }
        return byKey.values.sortedWith(compareBy<BenefitAccount>({ it.benefit.ordinal }, { it.cycleStart }))
    }

    /** BR-PRL-049: the vacation cycles from the earliest with a movement (or the one that holds [date]) to the one that holds it. */
    private fun vacation(
        file: BenefitFile,
        date: LocalDate,
        known: List<LocalDate>,
        account: (LocalDate) -> BenefitAccount,
    ): List<BenefitAccount> {
        val last = BenefitCycles.anniversary(file.hireDate, date)
        var start = (known + last).min()
        val cycles = mutableListOf<BenefitAccount>()
        while (!start.isAfter(last)) {
            cycles += account(start)
            start = BenefitCycles.nextAnniversary(file.hireDate, start)
        }
        return cycles.sortedBy { it.cycleStart }
    }

    /** BR-PRL-048: a payment is charged to the oldest cycle that holds a balance; what no cycle holds goes to the newest one. */
    private fun allocate(
        capacity: List<Long>,
        total: Long,
    ): List<Long> {
        var left = total
        val parts =
            capacity
                .map { cap ->
                    val part = minOf(left, maxOf(cap, 0L))
                    left -= part
                    part
                }.toMutableList()
        if (left > 0 && parts.isNotEmpty()) parts[parts.lastIndex] = parts.last() + left
        return parts
    }

    private fun facts(
        fileIds: Collection<UUID>,
        date: LocalDate,
    ): Facts {
        val ids = SqlArrayValue("uuid", *fileIds.toTypedArray())
        return Facts(
            openings = openings(ids, date).groupBy { it.fileId },
            lines = lines(ids, date).groupBy { it.fileId },
            applications = applications(ids).groupBy { it.fileId },
            unclosedDays = unclosedVacationDays(ids, date),
        )
    }

    private fun openings(
        ids: SqlArrayValue,
        date: LocalDate,
    ): List<OpeningRow> =
        jdbc
            .sql(
                "SELECT payroll_employee_id, benefit, cycle_start, amount, days, " +
                    "(created_at AT TIME ZONE 'America/Guatemala')::date AS recorded_on FROM payroll_benefit_opening " +
                    "WHERE tenant_id = :tenant " +
                    "AND payroll_employee_id = ANY(:files) AND status = 'APROBADO' AND cycle_start <= :date ORDER BY cycle_start, id",
            ).param("tenant", TenantContext.require())
            .param("files", ids)
            .param("date", date)
            .query { rs, _ ->
                OpeningRow(
                    rs.getObject("payroll_employee_id", UUID::class.java),
                    BenefitKind.valueOf(rs.getString("benefit")),
                    rs.getObject("cycle_start", LocalDate::class.java),
                    rs.getLong("amount"),
                    rs.getLong("days").takeUnless { rs.wasNull() },
                    rs.getObject("recorded_on", LocalDate::class.java),
                )
            }.list()

    /** The employees' lines of the closed and paid runs that end on or before [date] and move an account. */
    private fun lines(
        ids: SqlArrayValue,
        date: LocalDate,
    ): List<LineRow> =
        jdbc
            .sql(
                "SELECT l.payroll_employee_id, l.concept, l.amount, l.quantity, r.period_end FROM payroll_run_line l " +
                    "JOIN payroll_run r ON r.tenant_id = l.tenant_id AND r.id = l.run_id " +
                    "WHERE l.tenant_id = :tenant AND l.payroll_employee_id = ANY(:files) AND r.status IN ('CERRADA', 'PAGADA') " +
                    "AND r.period_end <= :date AND l.concept = ANY(:concepts) " +
                    "ORDER BY l.payroll_employee_id, r.period_end, l.run_id, l.line_no",
            ).param("tenant", TenantContext.require())
            .param("files", ids)
            .param("date", date)
            .param("concepts", SqlArrayValue("text", *CONCEPTS.toTypedArray()))
            .query { rs, _ ->
                LineRow(
                    rs.getObject("payroll_employee_id", UUID::class.java),
                    rs.getString("concept"),
                    rs.getLong("amount"),
                    rs.getLong("quantity"),
                    rs.getObject("period_end", LocalDate::class.java),
                )
            }.list()

    private fun applications(ids: SqlArrayValue): List<ApplicationRow> =
        jdbc
            .sql(
                "SELECT payroll_employee_id, benefit, cycle_start, amount, status, netted_run_id, application_date, payment_date, id " +
                    "FROM payroll_benefit_application WHERE tenant_id = :tenant AND payroll_employee_id = ANY(:files) " +
                    "AND status IN ('AUTORIZADA', 'PAGADA') ORDER BY payroll_employee_id, id",
            ).param("tenant", TenantContext.require())
            .param("files", ids)
            .query { rs, _ ->
                ApplicationRow(
                    rs.getObject("payroll_employee_id", UUID::class.java),
                    rs.getObject("id", UUID::class.java),
                    BenefitKind.valueOf(rs.getString("benefit")),
                    rs.getObject("cycle_start", LocalDate::class.java),
                    rs.getLong("amount"),
                    rs.getString("status"),
                    rs.getObject("netted_run_id", UUID::class.java),
                    rs.getObject("application_date", LocalDate::class.java),
                    rs.getObject("payment_date", LocalDate::class.java),
                )
            }.list()

    /** BR-PRL-049: the `VACACION_DIAS` novedades of periods up to [date] whose employee has no line in a closed run of the period yet. */
    private fun unclosedVacationDays(
        ids: SqlArrayValue,
        date: LocalDate,
    ): Map<UUID, Long> =
        jdbc
            .sql(
                "SELECT n.payroll_employee_id, sum(n.quantity) AS days FROM payroll_novelty n " +
                    "JOIN payroll_period p ON p.tenant_id = n.tenant_id AND p.id = n.period_id " +
                    "WHERE n.tenant_id = :tenant AND n.payroll_employee_id = ANY(:files) AND n.kind = 'VACACION_DIAS' " +
                    "AND p.start_date <= :date " +
                    "AND NOT EXISTS (SELECT 1 FROM payroll_run r JOIN payroll_run_line l " +
                    "ON l.tenant_id = r.tenant_id AND l.run_id = r.id " +
                    "WHERE r.tenant_id = n.tenant_id AND r.period_id = n.period_id AND r.status IN ('CERRADA', 'PAGADA') " +
                    "AND l.payroll_employee_id = n.payroll_employee_id) " +
                    "GROUP BY n.payroll_employee_id",
            ).param("tenant", TenantContext.require())
            .param("files", ids)
            .param("date", date)
            .query { rs, _ -> rs.getObject("payroll_employee_id", UUID::class.java) to rs.getLong("days") }
            .list()
            .toMap()

    // ---- UC-PRL-065 -----------------------------------------------------------------------------------------------------------

    /** The balances of many files at [date] (UC-PRL-065): one batch of reads, whatever the number of files; the figures of UC-PRL-060. */
    @Transactional(readOnly = true)
    override fun balancesAt(
        fileIds: Collection<UUID>,
        date: LocalDate,
    ): Map<UUID, FileBenefitBalances> {
        if (fileIds.isEmpty()) return emptyMap()
        val ids = fileIds.distinct()
        val facts = facts(ids, date)
        val files =
            jdbc
                .sql("SELECT id, hire_date FROM payroll_employee WHERE tenant_id = :tenant AND id = ANY(:files) ORDER BY id")
                .param("tenant", TenantContext.require())
                .param("files", SqlArrayValue("uuid", *ids.toTypedArray()))
                .query { rs, _ -> rs.getObject("id", UUID::class.java) to rs.getObject("hire_date", LocalDate::class.java) }
                .list()
        return files.associate { (id, hire) ->
            val accounts = accounts(BenefitFile(id, "", id, "", hire, id, null, null), date, date, null, facts)

            fun sum(benefit: BenefitKind) = accounts.filter { it.benefit == benefit }.sumOf { it.balance }
            id to
                FileBenefitBalances(
                    aguinaldo = sum(BenefitKind.AGUINALDO),
                    bono14 = sum(BenefitKind.BONO14),
                    vacation = sum(BenefitKind.VACACION),
                    vacationDays = accounts.filter { it.benefit == BenefitKind.VACACION }.sumOf { it.daysBalance },
                    severance = sum(BenefitKind.INDEMNIZACION),
                )
        }
    }

    companion object {
        private val CONCEPTS =
            listOf(
                "PROVISION_AGUINALDO",
                "PROVISION_BONO14",
                "PROVISION_SEVERANCE",
                "PROVISION_VACATION",
                "AGUINALDO_PAGO",
                "BONO14_PAGO",
                "VACACION",
            )
    }
}
