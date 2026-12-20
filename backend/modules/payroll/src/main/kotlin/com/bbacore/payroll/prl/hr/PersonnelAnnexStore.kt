package com.bbacore.payroll.prl.hr

import com.bbacore.kernel.UuidV7
import com.bbacore.payroll.prl.PayFrequency
import com.bbacore.payroll.prl.RunKind
import com.bbacore.payroll.prl.RunStatus
import com.bbacore.platform.api.persistence.instant
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** The run's columns the annex reads (UC-PRL-126). */
internal class AnnexRun(
    val id: UUID,
    val number: String,
    val kind: RunKind,
    val frequency: PayFrequency,
    val periodId: UUID,
    val status: RunStatus,
    val preparedBy: UUID,
    val submittedBy: UUID?,
    val reviewedBy: UUID?,
    val approvedBy: UUID?,
)

/** One `payroll_run_annex` row. */
internal class AnnexRow(
    val id: UUID,
    val submission: Int,
    val folio: String,
    val annex: String,
    val fingerprint: String,
    val createdBy: UUID,
    val createdAt: Instant,
)

/** What a movement of the control adds to the control's own list (UC-PRL-126): its recorder and its backed adjustment. */
internal class AnnexMovementFacts(
    val recordedBy: UUID,
    val adjustment: Long?,
)

/** What the annex shows of a labour file at the period's end. */
internal class AnnexFileFacts(
    val id: UUID,
    val partnerId: UUID,
    val code: String,
    val givenNames: String?,
    val surnames: String?,
    val position: String,
    val overtimeAllowed: Boolean,
    val productivityAllowed: Boolean,
    val salary: Long?,
    val extraBonus: Long,
)

/** A file "En expediente": a file of the frequency whose hire or termination date is in the window with no movement of that kind. */
internal class AnnexFileEvent(
    val kind: MovementKind,
    val employeeId: UUID,
    val date: LocalDate,
)

/**
 * The plain SQL of `payroll_run_annex` (`V20261219061500__prl_run_annex`) and the reads the annex is made of. Every method runs in the
 * caller's transaction with the tenant bound; the run's services hold the run's lock when they freeze or compare.
 */
@Component
internal class PersonnelAnnexStore(
    private val jdbc: JdbcClient,
    private val clock: Clock,
) {
    fun run(id: UUID): AnnexRun? =
        jdbc
            .sql(
                "SELECT id, number, kind, frequency, period_id, status, prepared_by, submitted_by, reviewed_by, approved_by " +
                    "FROM payroll_run " +
                    "WHERE tenant_id = :tenant AND id = :id",
            ).param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ ->
                AnnexRun(
                    rs.getObject("id", UUID::class.java),
                    rs.getString("number"),
                    RunKind.valueOf(rs.getString("kind")),
                    PayFrequency.valueOf(rs.getString("frequency")),
                    rs.getObject("period_id", UUID::class.java),
                    RunStatus.valueOf(rs.getString("status")),
                    rs.getObject("prepared_by", UUID::class.java),
                    rs.getObject("submitted_by", UUID::class.java),
                    rs.getObject("reviewed_by", UUID::class.java),
                    rs.getObject("approved_by", UUID::class.java),
                )
            }.optional()
            .orElse(null)

    /** The annex of the run's latest submission, or null. */
    fun latest(runId: UUID): AnnexRow? =
        jdbc
            .sql(
                "SELECT id, submission, folio, annex::text AS annex, fingerprint, created_by, created_at FROM payroll_run_annex " +
                    "WHERE tenant_id = :tenant AND run_id = :run ORDER BY submission DESC LIMIT 1",
            ).param("tenant", TenantContext.require())
            .param("run", runId)
            .query { rs, _ ->
                AnnexRow(
                    rs.getObject("id", UUID::class.java),
                    rs.getInt("submission"),
                    rs.getString("folio"),
                    rs.getString("annex"),
                    rs.getString("fingerprint"),
                    rs.getObject("created_by", UUID::class.java),
                    rs.instant("created_at"),
                )
            }.optional()
            .orElse(null)

    fun highestSubmission(runId: UUID): Int =
        jdbc
            .sql("SELECT coalesce(max(submission), 0) FROM payroll_run_annex WHERE tenant_id = :tenant AND run_id = :run")
            .param("tenant", TenantContext.require())
            .param("run", runId)
            .query(Int::class.java)
            .single()

    fun insert(
        runId: UUID,
        submission: Int,
        folio: String,
        annex: String,
        fingerprint: String,
        actor: UUID,
    ): UUID {
        val id = UuidV7.generate(clock.instant())
        jdbc
            .sql(
                "INSERT INTO payroll_run_annex (id, tenant_id, run_id, submission, folio, annex, fingerprint, created_by, created_at) " +
                    "VALUES (:id, :tenant, :run, :submission, :folio, CAST(:annex AS jsonb), :fingerprint, :actor, :now)",
            ).param("id", id)
            .param("tenant", TenantContext.require())
            .param("run", runId)
            .param("submission", submission)
            .param("folio", folio)
            .param("annex", annex)
            .param("fingerprint", fingerprint)
            .param("actor", actor)
            .param("now", clock.instant().toSqlTimestamp())
            .update()
        return id
    }

    /** The recorder and the backed adjustment of the movements [ids]. */
    fun movementFacts(ids: Collection<UUID>): Map<UUID, AnnexMovementFacts> =
        if (ids.isEmpty()) {
            emptyMap()
        } else {
            jdbc
                .sql(
                    "SELECT id, recorded_by, salary_adjustment FROM payroll_personnel_movement " +
                        "WHERE tenant_id = :tenant AND id = ANY(:ids) " +
                        "ORDER BY id",
                ).param("tenant", TenantContext.require())
                .param("ids", SqlArrayValue("uuid", *ids.toTypedArray()))
                .query { rs, _ ->
                    rs.getObject("id", UUID::class.java) to
                        AnnexMovementFacts(
                            rs.getObject("recorded_by", UUID::class.java),
                            rs.getLong("salary_adjustment").takeUnless { rs.wasNull() },
                        )
                }.list()
                .toMap()
        }

    /**
     * The files "En expediente" (V338 L35633): a file of [frequency], `ACTIVO` or `BAJA`, hired in the control's window with no registered or
     * authorised Alta movement of that file, or terminated in the window with no registered or authorised Baja movement of that file.
     * A file `ALTA_REGISTRADA` has its registered Alta as a record already, an `ALTA_RETIRADA` one is out.
     */
    fun fileEvents(
        frequency: PayFrequency,
        windowStart: LocalDate,
        end: LocalDate,
    ): List<AnnexFileEvent> =
        jdbc
            .sql(
                "SELECT f.id, 'ALTA' AS kind, f.hire_date AS on_date FROM payroll_employee f WHERE f.tenant_id = :tenant " +
                    "AND f.frequency = :frequency AND f.status IN ('ACTIVO', 'BAJA') AND f.hire_date BETWEEN :windowStart AND :end " +
                    "AND NOT EXISTS (SELECT 1 FROM payroll_personnel_movement m WHERE m.tenant_id = f.tenant_id " +
                    "AND m.payroll_employee_id = f.id AND m.kind = 'ALTA' AND m.status IN ('REGISTRADA', 'AUTORIZADA')) " +
                    "UNION ALL SELECT f.id, 'BAJA', f.termination_date FROM payroll_employee f WHERE f.tenant_id = :tenant " +
                    "AND f.frequency = :frequency AND f.status IN ('ACTIVO', 'BAJA') " +
                    "AND f.termination_date BETWEEN :windowStart AND :end " +
                    "AND NOT EXISTS (SELECT 1 FROM payroll_personnel_movement m WHERE m.tenant_id = f.tenant_id " +
                    "AND m.payroll_employee_id = f.id AND m.kind = 'BAJA' AND m.status IN ('REGISTRADA', 'AUTORIZADA')) " +
                    "ORDER BY 1, 2",
            ).param("tenant", TenantContext.require())
            .param("frequency", frequency.name)
            .param("windowStart", windowStart)
            .param("end", end)
            .query { rs, _ ->
                AnnexFileEvent(
                    MovementKind.valueOf(rs.getString("kind")),
                    rs.getObject("id", UUID::class.java),
                    rs.getObject("on_date", LocalDate::class.java),
                )
            }.list()

    /** The labour files [ids] as the annex shows them: the identity, the position, the permissions, the salary and the bonus in force on [end]. */
    fun fileFacts(
        ids: Collection<UUID>,
        end: LocalDate,
    ): Map<UUID, AnnexFileFacts> =
        if (ids.isEmpty()) {
            emptyMap()
        } else {
            jdbc
                .sql(
                    "SELECT f.id, f.employee_id, f.employee_code, f.given_names, f.surnames, f.position, f.overtime_allowed, " +
                        "f.productivity_allowed, " +
                        "(SELECT s.monthly_salary FROM payroll_salary s WHERE s.tenant_id = f.tenant_id AND s.payroll_employee_id = f.id " +
                        "AND s.kind <> 'CASO' AND s.valid_from <= :end ORDER BY s.valid_from DESC LIMIT 1) AS salary, " +
                        "coalesce((SELECT c.amount FROM payroll_pay_concept c WHERE c.tenant_id = f.tenant_id " +
                        "AND c.payroll_employee_id = f.id AND c.kind = 'BONO_EXTRA' AND c.valid_from <= :end " +
                        "ORDER BY c.valid_from DESC LIMIT 1), 0) AS extra_bonus " +
                        "FROM payroll_employee f WHERE f.tenant_id = :tenant AND f.id = ANY(:ids) ORDER BY f.id",
                ).param("tenant", TenantContext.require())
                .param("ids", SqlArrayValue("uuid", *ids.toTypedArray()))
                .param("end", end)
                .query { rs, _ ->
                    AnnexFileFacts(
                        rs.getObject("id", UUID::class.java),
                        rs.getObject("employee_id", UUID::class.java),
                        rs.getString("employee_code"),
                        rs.getString("given_names"),
                        rs.getString("surnames"),
                        rs.getString("position"),
                        rs.getBoolean("overtime_allowed"),
                        rs.getBoolean("productivity_allowed"),
                        rs.getLong("salary").takeUnless { rs.wasNull() },
                        rs.getLong("extra_bonus"),
                    )
                }.list()
                .associateBy { it.id }
        }

    /** The approved pay changes dated from [start] to [end] (a loan is not a compensation change) on files of [frequency], by id. */
    fun payChanges(
        frequency: PayFrequency,
        start: LocalDate,
        end: LocalDate,
    ): List<PersonnelAnnexPayChange> =
        jdbc
            .sql(
                "SELECT c.id, c.payroll_employee_id, f.employee_code, f.given_names, f.surnames, c.kind, c.previous_amount, c.amount, " +
                    "c.opt_in, c.effective_from, c.proposed_by, c.resolved_by, c.support FROM payroll_pay_change c " +
                    "JOIN payroll_employee f ON f.tenant_id = c.tenant_id AND f.id = c.payroll_employee_id " +
                    "WHERE c.tenant_id = :tenant AND c.status = 'APROBADO' AND c.kind <> 'PRESTAMO' " +
                    "AND c.effective_from BETWEEN :start AND :end AND f.frequency = :frequency ORDER BY c.id",
            ).param("tenant", TenantContext.require())
            .param("frequency", frequency.name)
            .param("start", start)
            .param("end", end)
            .query { rs, _ ->
                PersonnelAnnexPayChange(
                    rs.getObject("id", UUID::class.java),
                    rs.getObject("payroll_employee_id", UUID::class.java),
                    rs.getString("employee_code"),
                    rs.getString("given_names"),
                    rs.getString("surnames"),
                    rs.getString("kind"),
                    rs.getLong("previous_amount").takeUnless { rs.wasNull() },
                    rs.getLong("amount"),
                    rs.getBoolean("opt_in").takeUnless { rs.wasNull() },
                    rs.getObject("effective_from", LocalDate::class.java).toString(),
                    rs.getObject("proposed_by", UUID::class.java),
                    rs.getObject("resolved_by", UUID::class.java),
                    rs.getString("support"),
                )
            }.list()
}
