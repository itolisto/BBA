package com.bbacore.payroll.prl.hr

import com.bbacore.kernel.UuidV7
import com.bbacore.payroll.prl.PayFrequency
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
import java.time.LocalDate
import java.util.UUID

/** A pay period as the control reads it: `kind` is `Q1`, `Q2` or `MES`. */
internal class PersonnelControlPeriod(
    val id: UUID,
    val kind: String,
    val start: LocalDate,
    val end: LocalDate,
) {
    /** The kinds of period a frequency runs on (as [MovementWindow] reads them). */
    fun fits(frequency: PayFrequency): Boolean =
        when (frequency) {
            PayFrequency.QUINCENAL -> kind == "Q1" || kind == "Q2"
            PayFrequency.MENSUAL -> kind == "MES"
            PayFrequency.MENSUAL_ANTICIPO -> kind == "Q1" || kind == "MES"
        }

    /** BR-PRL-075's window (V338 L35553-35555): days 16 to the end for the month period of an advance scheme, the period otherwise. */
    fun windowStart(frequency: PayFrequency): LocalDate =
        if (frequency == PayFrequency.MENSUAL_ANTICIPO && kind == "MES") start.withDayOfMonth(16) else start
}

/** One `payroll_hr_control` row. */
internal class ControlRow(
    val id: UUID,
    val confirmedBy: UUID?,
    val confirmedAt: Instant?,
    val rosterFingerprint: String?,
    val version: Long,
)

/** One `payroll_hr_declaration` row. */
internal class DeclarationRow(
    val id: UUID,
    val kind: MovementKind,
    val answer: Boolean,
    val fingerprint: String,
    val movementIds: List<UUID>,
    val declaredBy: UUID,
    val declaredAt: Instant,
)

/** A movement of the control that takes effect, with the revision the fingerprints read. */
internal class ListedMovement(
    val id: UUID,
    val number: String,
    val kind: MovementKind,
    val status: MovementStatus,
    val employeeId: UUID,
    val employeeCode: String,
    val effectiveFrom: LocalDate,
    val effectiveTo: LocalDate?,
    val revision: Int,
)

/**
 * The plain SQL of `payroll_hr_control` and `payroll_hr_declaration` (`V20261219061100__prl_personnel_control`) and the reads of the
 * movements and file changes the control looks at. Every method runs in the caller's transaction with the tenant bound.
 */
@Component
internal class PersonnelControlStore(
    private val jdbc: JdbcClient,
    private val clock: Clock,
) {
    fun period(id: UUID): PersonnelControlPeriod? =
        jdbc
            .sql("SELECT id, kind, start_date, end_date FROM payroll_period WHERE tenant_id = :tenant AND id = :id")
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ ->
                PersonnelControlPeriod(
                    rs.getObject("id", UUID::class.java),
                    rs.getString("kind"),
                    rs.getObject("start_date", LocalDate::class.java),
                    rs.getObject("end_date", LocalDate::class.java),
                )
            }.optional()
            .orElse(null)

    fun control(
        periodId: UUID,
        frequency: PayFrequency,
        lock: Boolean,
    ): ControlRow? =
        jdbc
            .sql(
                "SELECT id, confirmed_by, confirmed_at, roster_fingerprint, version FROM payroll_hr_control " +
                    "WHERE tenant_id = :tenant AND period_id = :period AND frequency = :frequency" + if (lock) " FOR UPDATE" else "",
            ).param("tenant", TenantContext.require())
            .param("period", periodId)
            .param("frequency", frequency.name)
            .query { rs, _ ->
                ControlRow(
                    rs.getObject("id", UUID::class.java),
                    rs.getObject("confirmed_by", UUID::class.java),
                    rs.instantOrNull("confirmed_at"),
                    rs.getString("roster_fingerprint"),
                    rs.getLong("version"),
                )
            }.optional()
            .orElse(null)

    /** Creates the control of the fortnight when none exists (the first declaration), without failing when one was made meanwhile. */
    fun ensure(
        periodId: UUID,
        frequency: PayFrequency,
        actor: UUID,
    ) {
        val now = clock.instant().toSqlTimestamp()
        jdbc
            .sql(
                "INSERT INTO payroll_hr_control (id, tenant_id, period_id, frequency, created_at, created_by, updated_at, updated_by) " +
                    "VALUES (:id, :tenant, :period, :frequency, :now, :actor, :now, :actor) " +
                    "ON CONFLICT (tenant_id, period_id, frequency) DO NOTHING",
            ).param("id", UuidV7.generate(clock.instant()))
            .param("tenant", TenantContext.require())
            .param("period", periodId)
            .param("frequency", frequency.name)
            .param("now", now)
            .param("actor", actor)
            .update()
    }

    fun confirm(
        control: ControlRow,
        fingerprint: String,
        actor: UUID,
    ) {
        val now = clock.instant().toSqlTimestamp()
        val changed =
            jdbc
                .sql(
                    "UPDATE payroll_hr_control SET confirmed_by = :actor, confirmed_at = :now, roster_fingerprint = :fingerprint, " +
                        "updated_at = :now, updated_by = :actor, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version",
                ).param("actor", actor)
                .param("now", now)
                .param("fingerprint", fingerprint)
                .param("tenant", TenantContext.require())
                .param("id", control.id)
                .param("version", control.version)
                .update()
        check(changed == 1) { "the personnel control ${control.id} changed under its own lock" }
    }

    fun insertDeclaration(
        controlId: UUID,
        kind: MovementKind,
        answer: Boolean,
        fingerprint: String,
        movementIds: List<UUID>,
        actor: UUID,
    ): UUID {
        val id = UuidV7.generate(clock.instant())
        jdbc
            .sql(
                "INSERT INTO payroll_hr_declaration (id, tenant_id, control_id, kind, answer, fingerprint, movement_ids, declared_by, " +
                    "declared_at) VALUES (:id, :tenant, :control, :kind, :answer, :fingerprint, :ids, :actor, :now)",
            ).param("id", id)
            .param("tenant", TenantContext.require())
            .param("control", controlId)
            .param("kind", kind.name)
            .param("answer", answer)
            .param("fingerprint", fingerprint)
            .param("ids", SqlArrayValue("uuid", *movementIds.toTypedArray()))
            .param("actor", actor)
            .param("now", clock.instant().toSqlTimestamp())
            .update()
        return id
    }

    /** Every answer of the control, newest first (the id breaks a tie of the same instant). */
    fun declarations(controlId: UUID): List<DeclarationRow> =
        jdbc
            .sql(
                "SELECT id, kind, answer, fingerprint, movement_ids, declared_by, declared_at FROM payroll_hr_declaration " +
                    "WHERE tenant_id = :tenant AND control_id = :control ORDER BY declared_at DESC, id DESC",
            ).param("tenant", TenantContext.require())
            .param("control", controlId)
            .query { rs, _ -> declarationOf(rs) }
            .list()

    /** The movements of the fortnight's control that take effect (`REGISTRADA`, `AUTORIZADA`), by kind, date and id. */
    fun movements(
        periodId: UUID,
        frequency: PayFrequency,
    ): List<ListedMovement> =
        jdbc
            .sql(
                "SELECT m.id, m.number, m.kind, m.status, m.payroll_employee_id, f.employee_code, m.effective_from, m.effective_to, " +
                    "m.revision FROM payroll_personnel_movement m JOIN payroll_employee f ON f.tenant_id = m.tenant_id " +
                    "AND f.id = m.payroll_employee_id WHERE m.tenant_id = :tenant AND m.period_id = :period " +
                    "AND m.frequency = :frequency AND m.status IN ('REGISTRADA', 'AUTORIZADA') ORDER BY m.kind, m.effective_from, m.id",
            ).param("tenant", TenantContext.require())
            .param("period", periodId)
            .param("frequency", frequency.name)
            .query { rs, _ ->
                ListedMovement(
                    rs.getObject("id", UUID::class.java),
                    rs.getString("number"),
                    MovementKind.valueOf(rs.getString("kind")),
                    MovementStatus.valueOf(rs.getString("status")),
                    rs.getObject("payroll_employee_id", UUID::class.java),
                    rs.getString("employee_code"),
                    rs.getObject("effective_from", LocalDate::class.java),
                    rs.getObject("effective_to", LocalDate::class.java),
                    rs.getInt("revision"),
                )
            }.list()

    /**
     * The movement drafts of each kind that concern the frequency (BR-PRL-076): a Baja's or a suspension's draft holds its file, so its
     * file's frequency decides; an Alta draft holds no file, so its typed `frequency` does, and one that typed none concerns every frequency.
     */
    fun drafts(frequency: PayFrequency): Map<MovementKind, Int> =
        jdbc
            .sql(
                "SELECT m.kind, count(*) AS n FROM payroll_personnel_movement m " +
                    "LEFT JOIN payroll_employee f ON f.tenant_id = m.tenant_id AND f.id = m.payroll_employee_id " +
                    "WHERE m.tenant_id = :tenant AND m.status = 'BORRADOR' AND " +
                    "((m.payroll_employee_id IS NOT NULL AND f.frequency = :frequency) OR (m.payroll_employee_id IS NULL AND " +
                    "(m.draft_data ->> 'frequency' IS NULL OR m.draft_data ->> 'frequency' = :frequency))) GROUP BY m.kind ORDER BY m.kind",
            ).param("tenant", TenantContext.require())
            .param("frequency", frequency.name)
            .query { rs, _ -> MovementKind.valueOf(rs.getString("kind")) to rs.getInt("n") }
            .list()
            .toMap()

    /** The `PENDIENTE` file changes of [files] (BR-PRL-076: a pending change of the control's staff stops the confirmation). */
    fun pendingChanges(files: Collection<UUID>): List<ControlPendingChange> =
        if (files.isEmpty()) {
            emptyList()
        } else {
            jdbc
                .sql(
                    "SELECT c.id, c.number, c.payroll_employee_id, f.employee_code, c.scope FROM payroll_file_change c " +
                        "JOIN payroll_employee f ON f.tenant_id = c.tenant_id AND f.id = c.payroll_employee_id " +
                        "WHERE c.tenant_id = :tenant AND c.status = 'PENDIENTE' AND c.payroll_employee_id = ANY(:files) " +
                        "ORDER BY c.number, c.id",
                ).param("tenant", TenantContext.require())
                .param("files", SqlArrayValue("uuid", *files.toTypedArray()))
                .query { rs, _ ->
                    ControlPendingChange(
                        rs.getObject("id", UUID::class.java),
                        rs.getString("number"),
                        rs.getObject("payroll_employee_id", UUID::class.java),
                        rs.getString("employee_code"),
                        rs.getString("scope"),
                    )
                }.list()
        }

    /**
     * The makers of a control (BR-PRL-076): who gave the latest answer of each kind and who confirmed. A superseded answer takes no effect,
     * as a withdrawn movement's recorder is no maker (BR-PRL-053).
     */
    fun makers(
        periodId: UUID,
        frequency: PayFrequency,
    ): List<UUID> =
        jdbc
            .sql(
                "SELECT u.user_id FROM (SELECT DISTINCT ON (d.kind) d.declared_by AS user_id FROM payroll_hr_declaration d " +
                    "JOIN payroll_hr_control c ON c.tenant_id = d.tenant_id AND c.id = d.control_id WHERE c.tenant_id = :tenant " +
                    "AND c.period_id = :period AND c.frequency = :frequency ORDER BY d.kind, d.declared_at DESC, d.id DESC) u " +
                    "UNION SELECT c.confirmed_by FROM payroll_hr_control c WHERE c.tenant_id = :tenant AND c.period_id = :period " +
                    "AND c.frequency = :frequency AND c.confirmed_by IS NOT NULL ORDER BY 1",
            ).param("tenant", TenantContext.require())
            .param("period", periodId)
            .param("frequency", frequency.name)
            .query(UUID::class.java)
            .list()
            .filterNotNull()

    private fun declarationOf(rs: ResultSet): DeclarationRow =
        DeclarationRow(
            rs.getObject("id", UUID::class.java),
            MovementKind.valueOf(rs.getString("kind")),
            rs.getBoolean("answer"),
            rs.getString("fingerprint"),
            (rs.getArray("movement_ids").array as Array<*>).map { it as UUID },
            rs.getObject("declared_by", UUID::class.java),
            rs.instant("declared_at"),
        )
}
