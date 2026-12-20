package com.bbacore.payroll.prl.hr

import com.bbacore.payroll.prl.PayFrequency
import com.bbacore.payroll.prl.PayrollMath
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import java.security.MessageDigest
import java.time.LocalDate
import java.util.UUID

/** The texts the control's fingerprints are made of (UC-PRL-109; `db/SCHEMA_NOTES.md`, V20261219061100): canonical, order-stable, no times. */
internal object ControlFingerprints {
    private const val NONE = "-"

    private fun field(value: Any?): String = value?.toString() ?: NONE

    /** A kind's list: the movements of that kind of the control that take effect, by id. */
    fun ofKind(
        kind: MovementKind,
        period: UUID,
        frequency: PayFrequency,
        movements: List<ListedMovement>,
    ): String =
        sha256(
            listOf("KIND1|${kind.name}|$period|${frequency.name}") +
                movements
                    .filter { it.kind == kind }
                    .sortedBy { it.id }
                    .map { "${it.id}|${it.employeeId}|${it.effectiveFrom}|${field(it.effectiveTo)}|${it.revision}" },
        )

    fun movementLine(movement: ListedMovement): String =
        "M|${movement.id}|${movement.kind.name}|${movement.employeeId}|${movement.effectiveFrom}|${field(
            movement.effectiveTo,
        )}|${movement.revision}"

    fun fileLine(
        id: UUID,
        hire: LocalDate,
        projected: LocalDate?,
        payEnd: LocalDate?,
        salary: Long?,
        reason: String?,
    ): String = "F|$id|$hire|${field(projected)}|${field(payEnd)}|${field(salary)}|${if (reason == null) "I" else "X"}|${field(reason)}"

    fun sha256(lines: List<String>): String =
        MessageDigest
            .getInstance("SHA-256")
            .digest(lines.joinToString("\n").toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    fun optional(value: Any?): String = field(value)
}

/**
 * BR-PRL-075: the roster of a fortnight's control, read from the labour files, the movements and the staff documents as they stand.
 * Every file of the frequency but a withdrawn Alta's, hired by the cut-off, not ended before the period's start, with a registered or
 * authorised Baja of the period cutting its termination. The run reads its staff from here (`PayrollRunComputation.files`).
 */
@Component
internal class PersonnelRosterReader(
    private val jdbc: JdbcClient,
) {
    private data class Candidate(
        val id: UUID,
        val code: String,
        val scheme: String,
        val hire: LocalDate,
        val projected: LocalDate?,
        val salary: Long?,
        val suspendedFrom: LocalDate?,
        val payEnd: LocalDate? = null,
    )

    /** The roster of [period] and [frequency]; [live] are the control's movements that take effect (they are part of the fingerprint). */
    fun read(
        period: PersonnelControlPeriod,
        frequency: PayFrequency,
        live: List<ListedMovement>,
    ): PersonnelRoster {
        val cutoff = period.end
        val candidates = candidates(period, frequency).map { paidTo(it, period) }
        val adjustments = adjustments(period, frequency, candidates)
        val spans = suspensionSpans(period, frequency)
        val included = mutableListOf<RosterEntry>()
        val excluded = mutableListOf<RosterExclusion>()
        val lines = mutableListOf("ROSTER1|${period.id}|${frequency.name}")
        for (file in candidates) {
            val reason =
                when {
                    file.hire > cutoff -> ALTA_POSTERIOR
                    file.suspendedFrom != null -> SUSPENSION_VIGENTE
                    else -> null
                }
            if (reason == null) {
                included +=
                    RosterEntry(
                        file.id,
                        file.code,
                        file.scheme,
                        file.projected,
                        file.payEnd,
                        adjustments[file.id] ?: 0L,
                        spans[file.id].orEmpty(),
                    )
            } else {
                excluded += RosterExclusion(file.id, file.code, reason)
            }
            lines += ControlFingerprints.fileLine(file.id, file.hire, file.projected, file.payEnd, file.salary, reason)
        }
        lines += documents(period, frequency)
        lines += suspensions(period, frequency)
        lines += live.sortedBy { it.id }.map { ControlFingerprints.movementLine(it) }
        return PersonnelRoster(included, excluded, ControlFingerprints.sha256(lines))
    }

    /**
     * BR-PRL-075 (V338:Q7-SUSP, the user's decision of 2026-12-20: pay the worked days): a file of any scheme with a suspension in force on the
     * cut-off stays on the roster, paid from the period's start (or its hire) to its pay end, the earlier of its Baja's date (if it has one in
     * the fortnight) and the day before the suspension begins. The suspension's days are not paid. A person who is not leaving is not terminated:
     * the pay end is only the run's computation end, and he is paid again in the first fortnight where the suspension is no longer in force on
     * the cut-off. With no day to pay (the suspension began before the period or the hire, or on its first day) the file keeps `SUSPENSION_VIGENTE`.
     * A file with no suspension in force is paid to its Baja's date, if any.
     */
    private fun paidTo(
        file: Candidate,
        period: PersonnelControlPeriod,
    ): Candidate {
        val from = file.suspendedFrom ?: return file.copy(payEnd = file.projected)
        val end = listOfNotNull(file.projected, from.minusDays(1)).min()
        return if (end >= maxOf(period.start, file.hire)) file.copy(suspendedFrom = null, payEnd = end) else file
    }

    private fun candidates(
        period: PersonnelControlPeriod,
        frequency: PayFrequency,
    ): List<Candidate> =
        jdbc
            .sql(
                "SELECT f.id, f.employee_code, f.scheme, f.hire_date, LEAST(f.termination_date, b.on_date) AS projected, " +
                    "(SELECT s.monthly_salary FROM payroll_salary s WHERE s.tenant_id = f.tenant_id AND s.payroll_employee_id = f.id " +
                    "AND s.kind <> 'CASO' AND s.valid_from <= :end ORDER BY s.valid_from DESC LIMIT 1) AS salary, " +
                    "(SELECT min(m.effective_from) FROM payroll_personnel_movement m WHERE m.tenant_id = f.tenant_id " +
                    "AND m.payroll_employee_id = f.id " +
                    "AND m.kind = 'SUSPENSION' AND m.status IN ('REGISTRADA', 'AUTORIZADA') AND m.effective_from <= :end " +
                    "AND m.effective_to >= :end) AS suspended_from " +
                    "FROM payroll_employee f LEFT JOIN LATERAL (SELECT min(m.effective_from) AS on_date " +
                    "FROM payroll_personnel_movement m " +
                    "WHERE m.tenant_id = f.tenant_id AND m.payroll_employee_id = f.id AND m.kind = 'BAJA' " +
                    "AND m.effective_from BETWEEN :start AND :end AND m.status IN ('REGISTRADA', 'AUTORIZADA')) b ON true " +
                    "WHERE f.tenant_id = :tenant AND f.status <> 'ALTA_RETIRADA' AND f.frequency = :frequency " +
                    "AND (LEAST(f.termination_date, b.on_date) IS NULL OR LEAST(f.termination_date, b.on_date) >= :start) " +
                    "ORDER BY f.id",
            ).param("tenant", TenantContext.require())
            .param("frequency", frequency.name)
            .param("start", period.start)
            .param("end", period.end)
            .query { rs, _ ->
                Candidate(
                    rs.getObject("id", UUID::class.java),
                    rs.getString("employee_code"),
                    rs.getString("scheme"),
                    rs.getObject("hire_date", LocalDate::class.java),
                    rs.getObject("projected", LocalDate::class.java),
                    rs.getLong("salary").takeUnless { rs.wasNull() },
                    rs.getObject("suspended_from", LocalDate::class.java),
                )
            }.list()

    /**
     * BR-PRL-073: what each `SALARIO_FIJO` file's backed adjustments deduct from the period's pay, in cents. Every live suspension (`REGISTRADA`
     * or `AUTORIZADA`) and every approved `AUSENCIA_SIN_GOCE` that carries a `salary_adjustment` and overlaps the period gives
     * `round_half_up(adjustment x days of its span inside the days the file is paid / days of its span)`; a file's amounts are summed. The days
     * the file is paid are the period's from the later of its start and the file's hire date, to the earlier of its end and the file's projected
     * termination (a Baja's date, as the run pays them): a day after a Baja is not paid, so no adjustment deducts it a second time. A document
     * with no adjustment gives nothing here (its days are the novedades' path, BR-PRL-005).
     */
    private fun adjustments(
        period: PersonnelControlPeriod,
        frequency: PayFrequency,
        candidates: List<Candidate>,
    ): Map<UUID, Long> {
        val files = candidates.associateBy { it.id }
        return jdbc
            .sql(
                "SELECT m.payroll_employee_id AS file_id, m.effective_from AS span_from, m.effective_to AS span_to, " +
                    "m.salary_adjustment AS adjustment FROM payroll_personnel_movement m JOIN payroll_employee f " +
                    "ON f.tenant_id = m.tenant_id AND f.id = m.payroll_employee_id WHERE m.tenant_id = :tenant " +
                    "AND f.frequency = :frequency AND f.scheme = 'SALARIO_FIJO' AND m.kind = 'SUSPENSION' " +
                    "AND m.status IN ('REGISTRADA', 'AUTORIZADA') AND m.salary_adjustment IS NOT NULL " +
                    "AND m.effective_from <= :end AND m.effective_to >= :start " +
                    "UNION ALL SELECT d.payroll_employee_id, d.date_from, d.date_to, d.salary_adjustment " +
                    "FROM payroll_staff_document d JOIN payroll_employee f ON f.tenant_id = d.tenant_id AND f.id = d.payroll_employee_id " +
                    "WHERE d.tenant_id = :tenant AND f.frequency = :frequency AND f.scheme = 'SALARIO_FIJO' " +
                    "AND d.kind = 'AUSENCIA_SIN_GOCE' AND d.status = 'APROBADO' AND d.salary_adjustment IS NOT NULL " +
                    "AND d.date_from <= :end AND d.date_to >= :start",
            ).param("tenant", TenantContext.require())
            .param("frequency", frequency.name)
            .param("start", period.start)
            .param("end", period.end)
            .query { rs, _ ->
                val from = rs.getObject("span_from", LocalDate::class.java)
                val to = rs.getObject("span_to", LocalDate::class.java)
                val id = rs.getObject("file_id", UUID::class.java)
                val file = files[id]
                val last = listOfNotNull(to, period.end, file?.payEnd).min()
                val first = listOfNotNull(from, period.start, file?.hire).max()
                val inside = maxOf(0L, last.toEpochDay() - first.toEpochDay() + 1)
                val total = to.toEpochDay() - from.toEpochDay() + 1
                id to PayrollMath.mulDiv(rs.getLong("adjustment"), inside, total)
            }.list()
            .groupBy({ it.first }, { it.second })
            .mapValues { it.value.sum() }
    }

    /** A guard's live suspensions that touch the period, by file: the days inside them are paid no attendance (BR-PRL-073, V338:Q11). */
    private fun suspensionSpans(
        period: PersonnelControlPeriod,
        frequency: PayFrequency,
    ): Map<UUID, List<DateSpan>> =
        jdbc
            .sql(
                "SELECT m.payroll_employee_id, m.effective_from, m.effective_to FROM payroll_personnel_movement m " +
                    "JOIN payroll_employee f ON f.tenant_id = m.tenant_id AND f.id = m.payroll_employee_id " +
                    "WHERE m.tenant_id = :tenant AND f.frequency = :frequency AND f.scheme = 'TURNOS' AND m.kind = 'SUSPENSION' " +
                    "AND m.status IN ('REGISTRADA', 'AUTORIZADA') AND m.effective_from <= :end AND m.effective_to >= :start " +
                    "ORDER BY m.effective_from, m.id",
            ).param("tenant", TenantContext.require())
            .param("frequency", frequency.name)
            .param("start", period.start)
            .param("end", period.end)
            .query { rs, _ ->
                rs.getObject("payroll_employee_id", UUID::class.java) to
                    DateSpan(rs.getObject("effective_from", LocalDate::class.java), rs.getObject("effective_to", LocalDate::class.java))
            }.list()
            .groupBy({ it.first }, { it.second })

    /** The staff documents (not the contract) of the frequency's files that overlap the control's window, by id. */
    private fun documents(
        period: PersonnelControlPeriod,
        frequency: PayFrequency,
    ): List<String> =
        jdbc
            .sql(
                "SELECT d.id, d.payroll_employee_id, d.kind, d.status, d.date_from, d.date_to, d.days, d.salary_adjustment, d.revision " +
                    "FROM payroll_staff_document d JOIN payroll_employee f ON f.tenant_id = d.tenant_id AND f.id = d.payroll_employee_id " +
                    "WHERE d.tenant_id = :tenant AND f.frequency = :frequency AND d.kind <> 'CONTRATO' AND d.date_from <= :end " +
                    "AND d.date_to >= :windowStart ORDER BY d.id",
            ).param("tenant", TenantContext.require())
            .param("frequency", frequency.name)
            .param("end", period.end)
            .param("windowStart", period.windowStart(frequency))
            .query { rs, _ ->
                "D|${rs.getObject(
                    "id",
                    UUID::class.java,
                )}|${rs.getObject("payroll_employee_id", UUID::class.java)}|${rs.getString("kind")}|" +
                    "${rs.getString("status")}|${rs.getObject("date_from", LocalDate::class.java)}|" +
                    "${rs.getObject("date_to", LocalDate::class.java)}|${rs.getLong("days")}|" +
                    "${ControlFingerprints.optional(rs.getLong("salary_adjustment").takeUnless { rs.wasNull() })}|${rs.getInt("revision")}"
            }.list()

    /** The live suspensions of the frequency's files that overlap the window, whatever their period, by id. */
    private fun suspensions(
        period: PersonnelControlPeriod,
        frequency: PayFrequency,
    ): List<String> =
        jdbc
            .sql(
                "SELECT m.id, m.payroll_employee_id, m.effective_from, m.effective_to, m.revision, m.salary_adjustment " +
                    "FROM payroll_personnel_movement m JOIN payroll_employee f ON f.tenant_id = m.tenant_id " +
                    "AND f.id = m.payroll_employee_id WHERE m.tenant_id = :tenant AND m.kind = 'SUSPENSION' " +
                    "AND m.status IN ('REGISTRADA', 'AUTORIZADA') AND f.frequency = :frequency AND m.effective_from <= :end " +
                    "AND m.effective_to >= :windowStart ORDER BY m.id",
            ).param("tenant", TenantContext.require())
            .param("frequency", frequency.name)
            .param("end", period.end)
            .param("windowStart", period.windowStart(frequency))
            .query { rs, _ ->
                "S|${rs.getObject("id", UUID::class.java)}|${rs.getObject("payroll_employee_id", UUID::class.java)}|" +
                    "${rs.getObject("effective_from", LocalDate::class.java)}|${rs.getObject("effective_to", LocalDate::class.java)}|" +
                    "${rs.getInt("revision")}|${ControlFingerprints.optional(rs.getLong("salary_adjustment").takeUnless { rs.wasNull() })}"
            }.list()

    companion object {
        const val ALTA_POSTERIOR = "ALTA_POSTERIOR"
        const val SUSPENSION_VIGENTE = "SUSPENSION_VIGENTE"
        private const val SALARIO_FIJO = "SALARIO_FIJO"
    }
}
