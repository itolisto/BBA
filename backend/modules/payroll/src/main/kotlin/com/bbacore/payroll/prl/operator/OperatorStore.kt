package com.bbacore.payroll.prl.operator

import com.bbacore.kernel.UuidV7
import com.bbacore.platform.api.persistence.instant
import com.bbacore.platform.api.persistence.instantOrNull
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Component
import java.sql.ResultSet
import java.time.Clock
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID

/** One `payroll_run_card` row (UC-PRL-091). */
internal class CardRow(
    val id: UUID,
    val runId: UUID,
    val employeeId: UUID,
    val stamp: String,
    val savedBy: UUID,
    val savedAt: Instant,
)

/** A labour file's code and employee partner. */
internal class FileRow(
    val id: UUID,
    val code: String,
    val partnerId: UUID,
)

/** One `payroll_operator_report` row (UC-PRL-092). */
internal class ReportRow(
    val id: UUID,
    val runId: UUID,
    val revision: Int,
    val number: String,
    val stamp: String,
    val generatedBy: UUID,
    val generatedAt: Instant,
    val checkedBy: UUID?,
    val checkedAt: Instant?,
)

/**
 * The plain SQL of `payroll_run_card` and `payroll_operator_report` (`V20261219062200__prl_operator_report`) and the reads their stamps are made
 * of. Every method runs in the caller's transaction with the tenant bound; the services hold the period and the run's lock when they write.
 */
@Component
internal class OperatorStore(
    private val jdbc: JdbcClient,
    private val clock: Clock,
) {
    /** Every line of a run, by employee id then line number; only [employeeId]'s when given. */
    fun lines(
        runId: UUID,
        employeeId: UUID? = null,
    ): List<StampLine> =
        jdbc
            .sql(
                "SELECT payroll_employee_id, line_no, concept, quantity, amount, branch_id, cost_centre_id, business_line_id, " +
                    "project_id, adjust_reason, salary_changed FROM payroll_run_line WHERE tenant_id = :tenant AND run_id = :run " +
                    (if (employeeId == null) "" else "AND payroll_employee_id = :employee ") + "ORDER BY payroll_employee_id, line_no",
            ).param("tenant", TenantContext.require())
            .param("run", runId)
            .let { if (employeeId == null) it else it.param("employee", employeeId) }
            .query { rs, _ ->
                StampLine(
                    employeeId = rs.getObject("payroll_employee_id", UUID::class.java),
                    lineNo = rs.getInt("line_no"),
                    concept = rs.getString("concept"),
                    quantity = rs.getLong("quantity").takeUnless { rs.wasNull() },
                    amount = rs.getLong("amount"),
                    branchId = rs.getObject("branch_id", UUID::class.java),
                    costCentreId = rs.getObject("cost_centre_id", UUID::class.java),
                    businessLineId = rs.getObject("business_line_id", UUID::class.java),
                    projectId = rs.getObject("project_id", UUID::class.java),
                    adjustReason = rs.getString("adjust_reason"),
                    salaryChanged = rs.getBoolean("salary_changed"),
                )
            }.list()

    /** The live (not discarded) monthly entry of each file of [periodId] (UC-PRL-095: one per file and period). */
    fun entries(periodId: UUID): Map<UUID, StampEntry> =
        jdbc
            .sql(
                "SELECT payroll_employee_id, id, saved_at FROM payroll_monthly_entry WHERE tenant_id = :tenant AND period_id = :period " +
                    "AND status <> 'DESCARTADA' ORDER BY payroll_employee_id",
            ).param("tenant", TenantContext.require())
            .param("period", periodId)
            .query { rs, _ ->
                rs.getObject("payroll_employee_id", UUID::class.java) to
                    StampEntry(rs.getObject("id", UUID::class.java), ChronoUnit.MICROS.between(Instant.EPOCH, rs.instant("saved_at")))
            }.list()
            .toMap()

    private fun micros(rs: ResultSet) = ChronoUnit.MICROS.between(Instant.EPOCH, rs.instant("saved_at"))

    /** The run's deduction rows (RUN-4), one per file. */
    fun deductions(runId: UUID): List<StampDeduction> =
        jdbc
            .sql(
                "SELECT payroll_employee_id, judicial_amount, court_order, loan_amount, loan_reference, fee_mode, fee_amount, " +
                    "fee_reference, saved_at FROM payroll_run_deduction WHERE tenant_id = :tenant AND run_id = :run " +
                    "ORDER BY payroll_employee_id",
            ).param("tenant", TenantContext.require())
            .param("run", runId)
            .query { rs, _ ->
                StampDeduction(
                    employeeId = rs.getObject("payroll_employee_id", UUID::class.java),
                    judicialAmount = rs.getLong("judicial_amount"),
                    courtOrder = rs.getString("court_order"),
                    loanAmount = rs.getLong("loan_amount").takeUnless { rs.wasNull() },
                    loanReference = rs.getString("loan_reference"),
                    feeMode = rs.getString("fee_mode"),
                    feeAmount = rs.getLong("fee_amount").takeUnless { rs.wasNull() },
                    feeReference = rs.getString("fee_reference"),
                    savedAtMicros = micros(rs),
                )
            }.list()

    /** The run's ISR entries (RUN-4), one per file. */
    fun isrEntries(runId: UUID): List<StampIsr> =
        jdbc
            .sql(
                "SELECT payroll_employee_id, mode, amount, reference, saved_at FROM payroll_run_isr_entry WHERE tenant_id = :tenant " +
                    "AND run_id = :run ORDER BY payroll_employee_id",
            ).param("tenant", TenantContext.require())
            .param("run", runId)
            .query { rs, _ ->
                StampIsr(
                    employeeId = rs.getObject("payroll_employee_id", UUID::class.java),
                    mode = rs.getString("mode"),
                    amount = rs.getLong("amount").takeUnless { rs.wasNull() },
                    reference = rs.getString("reference"),
                    savedAtMicros = micros(rs),
                )
            }.list()

    /** The code and the employee partner of each labour file among [ids]. */
    fun files(ids: Collection<UUID>): Map<UUID, FileRow> =
        if (ids.isEmpty()) {
            emptyMap()
        } else {
            jdbc
                .sql("SELECT id, employee_code, employee_id FROM payroll_employee WHERE tenant_id = :tenant AND id = ANY(:ids) ORDER BY id")
                .param("tenant", TenantContext.require())
                .param("ids", SqlArrayValue("uuid", *ids.toTypedArray()))
                .query { rs, _ ->
                    FileRow(
                        rs.getObject("id", UUID::class.java),
                        rs.getString("employee_code"),
                        rs.getObject("employee_id", UUID::class.java),
                    )
                }.list()
                .associateBy { it.id }
        }

    // ---- the cards -----------------------------------------------------------------------------------------------------------

    private fun cardOf(rs: ResultSet) =
        CardRow(
            id = rs.getObject("id", UUID::class.java),
            runId = rs.getObject("run_id", UUID::class.java),
            employeeId = rs.getObject("payroll_employee_id", UUID::class.java),
            stamp = rs.getString("stamp"),
            savedBy = rs.getObject("saved_by", UUID::class.java),
            savedAt = rs.instant("saved_at"),
        )

    fun cards(runId: UUID): List<CardRow> =
        jdbc
            .sql(
                "SELECT id, run_id, payroll_employee_id, stamp, saved_by, saved_at FROM payroll_run_card " +
                    "WHERE tenant_id = :tenant AND run_id = :run ORDER BY payroll_employee_id",
            ).param("tenant", TenantContext.require())
            .param("run", runId)
            .query { rs, _ -> cardOf(rs) }
            .list()

    fun card(
        runId: UUID,
        employeeId: UUID,
    ): CardRow? =
        jdbc
            .sql(
                "SELECT id, run_id, payroll_employee_id, stamp, saved_by, saved_at FROM payroll_run_card " +
                    "WHERE tenant_id = :tenant AND run_id = :run AND payroll_employee_id = :employee",
            ).param("tenant", TenantContext.require())
            .param("run", runId)
            .param("employee", employeeId)
            .query { rs, _ -> cardOf(rs) }
            .optional()
            .orElse(null)

    /** The first save of an employee's card. */
    fun insertCard(
        runId: UUID,
        employeeId: UUID,
        stamp: String,
        by: UUID,
    ): CardRow {
        val now = clock.instant()
        val id = UuidV7.generate(now)
        jdbc
            .sql(
                "INSERT INTO payroll_run_card (id, tenant_id, run_id, payroll_employee_id, stamp, saved_by, saved_at) " +
                    "VALUES (:id, :tenant, :run, :employee, :stamp, :by, :now)",
            ).param("id", id)
            .param("tenant", TenantContext.require())
            .param("run", runId)
            .param("employee", employeeId)
            .param("stamp", stamp)
            .param("by", by)
            .param("now", now.toSqlTimestamp())
            .update()
        return CardRow(id, runId, employeeId, stamp, by, now)
    }

    /** A new save replaces the card in place (the earlier saver stays in the audit events only). */
    fun replaceCard(
        card: CardRow,
        stamp: String,
        by: UUID,
    ): CardRow {
        val now = clock.instant()
        jdbc
            .sql("UPDATE payroll_run_card SET stamp = :stamp, saved_by = :by, saved_at = :now WHERE tenant_id = :tenant AND id = :id")
            .param("stamp", stamp)
            .param("by", by)
            .param("now", now.toSqlTimestamp())
            .param("tenant", TenantContext.require())
            .param("id", card.id)
            .update()
        return CardRow(card.id, card.runId, card.employeeId, stamp, by, now)
    }

    // ---- the reports ---------------------------------------------------------------------------------------------------------

    private fun reportOf(rs: ResultSet) =
        ReportRow(
            id = rs.getObject("id", UUID::class.java),
            runId = rs.getObject("run_id", UUID::class.java),
            revision = rs.getInt("revision"),
            number = rs.getString("number"),
            stamp = rs.getString("stamp"),
            generatedBy = rs.getObject("generated_by", UUID::class.java),
            generatedAt = rs.instant("generated_at"),
            checkedBy = rs.getObject("checked_by", UUID::class.java),
            checkedAt = rs.instantOrNull("checked_at"),
        )

    /** The run's newest revision, or null. */
    fun latestReport(runId: UUID): ReportRow? =
        jdbc
            .sql("$REPORT_SELECT WHERE tenant_id = :tenant AND run_id = :run ORDER BY revision DESC LIMIT 1")
            .param("tenant", TenantContext.require())
            .param("run", runId)
            .query { rs, _ -> reportOf(rs) }
            .optional()
            .orElse(null)

    fun report(id: UUID): ReportRow? =
        jdbc
            .sql("$REPORT_SELECT WHERE tenant_id = :tenant AND id = :id")
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> reportOf(rs) }
            .optional()
            .orElse(null)

    fun insertReport(
        runId: UUID,
        revision: Int,
        number: String,
        stamp: String,
        by: UUID,
    ): ReportRow {
        val now = clock.instant()
        val id = UuidV7.generate(now)
        jdbc
            .sql(
                "INSERT INTO payroll_operator_report (id, tenant_id, run_id, revision, number, stamp, generated_by, generated_at) " +
                    "VALUES (:id, :tenant, :run, :revision, :number, :stamp, :by, :now)",
            ).param("id", id)
            .param("tenant", TenantContext.require())
            .param("run", runId)
            .param("revision", revision)
            .param("number", number)
            .param("stamp", stamp)
            .param("by", by)
            .param("now", now.toSqlTimestamp())
            .update()
        return ReportRow(id, runId, revision, number, stamp, by, now, null, null)
    }

    /** The submission checks the report: its two columns, once (the update guard refuses a second time and a draft run). */
    fun checkReport(
        id: UUID,
        by: UUID,
    ) {
        val changed =
            jdbc
                .sql(
                    "UPDATE payroll_operator_report SET checked_by = :by, checked_at = :now WHERE tenant_id = :tenant AND id = :id " +
                        "AND checked_by IS NULL",
                ).param("by", by)
                .param("now", clock.instant().toSqlTimestamp())
                .param("tenant", TenantContext.require())
                .param("id", id)
                .update()
        check(changed == 1) { "the report is checked once" }
    }

    /** BR-PRL-053: [user] is a maker of the run from [source] (`CARD`); written once, never removed. */
    fun recordMaker(
        runId: UUID,
        user: UUID,
        source: String,
    ) {
        jdbc
            .sql(
                "INSERT INTO payroll_run_maker (tenant_id, run_id, user_id, source, created_at) " +
                    "VALUES (:tenant, :run, :user, :source, :now) ON CONFLICT DO NOTHING",
            ).param("tenant", TenantContext.require())
            .param("run", runId)
            .param("user", user)
            .param("source", source)
            .param("now", clock.instant().toSqlTimestamp())
            .update()
    }

    private companion object {
        const val REPORT_SELECT =
            "SELECT id, run_id, revision, number, stamp, generated_by, generated_at, checked_by, checked_at FROM payroll_operator_report"
    }
}
