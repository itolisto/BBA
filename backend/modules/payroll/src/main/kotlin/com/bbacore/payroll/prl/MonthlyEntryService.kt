package com.bbacore.payroll.prl

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.UuidV7
import com.bbacore.partners.api.Employees
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.sql.ResultSet
import java.time.Clock
import java.util.UUID

/**
 * UC-PRL-095, UC-PRL-086, UC-PRL-087 (T-PRL-RUN RUN-3; BR-PRL-057): the month's entries of overtime hours, extra bonus and productivity of a
 * fixed-salary file, and what the run does with them (the freeze at its submission, the integration at its approval, the thaw when it returns,
 * is voided or dropped, the checks of a stale or a barred entry).
 *
 * Lock order: a write of an entry holds the period `FOR SHARE` (as a movement write does), then the file, then the entry; a run's preparation
 * holds the period `FOR NO KEY UPDATE`, so the two are ordered. The run's own steps (the hooks below) run under the run's lock order (the
 * period, the run) and write the entries last.
 */
@Service
internal class MonthlyEntryService(
    private val jdbc: JdbcClient,
    private val audit: AuditWriter,
    private val clock: Clock,
    private val periods: PayrollPeriodService,
    private val computation: PayrollRunComputation,
    private val employees: Employees,
) {
    private class FileRow(
        val id: UUID,
        val employeeId: UUID,
        val code: String,
        val scheme: String,
        val frequency: PayFrequency,
        val overtimeAllowed: Boolean,
        val productivityAllowed: Boolean,
    )

    private class Stored(
        val id: UUID,
        val fileId: UUID,
        val periodId: UUID,
        val status: MonthlyEntryStatus,
        val version: Long,
    )

    // ---- UC-PRL-095 ---------------------------------------------------------------------------------------------------------

    /** Saves [fileId]'s entry of [periodId]; answers the row and whether the entry is new. */
    @Transactional
    fun save(
        periodId: UUID,
        fileId: UUID,
        expectedVersion: Long?,
        request: MonthlyEntryRequest,
        session: CurrentSession,
    ): Pair<MonthlyEntryRow, Boolean> {
        val period = closingPeriod(periodId)
        lockPeriodShared(periodId)
        val file = file(fileId, period) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        requireFits(file, period)
        // E4: the file's permissions for what is above 0.
        if (request.overtimeHours > 0 && !file.overtimeAllowed) throw notAllowed(PayrollCalculator.HORAS_EXTRA, file.code)
        if (request.productivity > 0 && !file.productivityAllowed) throw notAllowed(PayrollCalculator.INCENTIVO_PRODUCTIVIDAD, file.code)
        // E2: the support of what differs from the standing value (the application knows it, the database does not).
        val standing = standingOf(listOf(file.id), period).getValue(file.id)
        val errors = mutableListOf<FieldError>()
        val changed =
            request.overtimeHours > 0 || request.extraBonus != standing.extraBonus || request.productivity != standing.productivity
        if (changed && request.support == null) errors += FieldError(SUPPORT, FieldErrorCode.REQUIRED)
        if (request.productivity > 0 &&
            request.productivity != standing.productivity &&
            (request.agreement == null || request.indicator == null)
        ) {
            if (request.agreement == null) errors += FieldError(AGREEMENT, FieldErrorCode.REQUIRED)
            if (request.indicator == null) errors += FieldError(INDICATOR, FieldErrorCode.REQUIRED)
        }
        if ((request.agreement == null) != (request.indicator == null)) {
            errors += FieldError(if (request.agreement == null) AGREEMENT else INDICATOR, FieldErrorCode.REQUIRED)
        }
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors.distinct())
        requireRunDraft(period.id, file.frequency) // E5
        val live = live(period.id, file.id, lock = true)
        val now = clock.instant()
        val created = live == null
        val id: UUID
        if (live == null) {
            if (expectedVersion != null) throw ApiException(GenericErrorCode.VERSION_CONFLICT)
            id = UuidV7.generate(now)
            jdbc
                .sql(
                    "INSERT INTO payroll_monthly_entry (id, tenant_id, period_id, payroll_employee_id, overtime_hours, " +
                        "extra_bonus, productivity, " +
                        "support, agreement, indicator, status, saved_by, saved_at, created_at, created_by, updated_at, " +
                        "updated_by) VALUES (:id, " +
                        ":tenant, :period, :file, :hours, :bonus, :productivity, :support, :agreement, :indicator, " +
                        "'BORRADOR', :user, :now, :now, " +
                        ":user, :now, :user)",
                ).param("id", id)
                .param("tenant", TenantContext.require())
                .param("period", period.id)
                .param("file", file.id)
                .params(values(request))
                .param("user", session.userId)
                .param("now", now.toSqlTimestamp())
                .update()
        } else {
            if (expectedVersion == null) throw ApiException(GenericErrorCode.VERSION_REQUIRED)
            if (expectedVersion != live.version) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to live.version))
            if (live.status != MonthlyEntryStatus.BORRADOR) throw frozen(live.status.name)
            id = live.id
            val updated =
                jdbc
                    .sql(
                        "UPDATE payroll_monthly_entry SET overtime_hours = :hours, extra_bonus = :bonus, productivity = :productivity, " +
                            "support = :support, agreement = :agreement, indicator = :indicator, saved_by = :user, saved_at = :now, " +
                            "updated_at = :now, updated_by = :user, version = version + 1 WHERE tenant_id = :tenant AND " +
                            "id = :id AND version = :version",
                    ).param("id", id)
                    .param("tenant", TenantContext.require())
                    .param("version", live.version)
                    .params(values(request))
                    .param("user", session.userId)
                    .param("now", now.toSqlTimestamp())
                    .update()
            check(updated == 1) { "the entry is locked, so its version is the one read" }
        }
        val saved = checkNotNull(entriesOf(period.id, listOf(file.id))[file.id])
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "payroll_monthly_entry.save",
                entityType = ENTITY,
                entityId = id,
                before = live?.let { mapOf("status" to it.status.name, "version" to it.version) },
                after =
                    mapOf(
                        "employee" to file.code,
                        "period" to period.month.toString(),
                        "overtimeHours" to request.overtimeHours,
                        "extraBonus" to request.extraBonus,
                        "productivity" to request.productivity,
                    ),
            ),
        )
        val row = row(file, standing, saved, names(listOf(file)))
        return row to created
    }

    // ---- UC-PRL-086 ---------------------------------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    fun list(periodId: UUID): MonthlyEntriesResponse {
        val period = closingPeriod(periodId)
        val frequencies = frequenciesOf(period.kind).map { it.name }
        val files =
            jdbc
                .sql(
                    "SELECT f.id, f.employee_id, f.employee_code, f.scheme, f.frequency, f.overtime_allowed, f.productivity_allowed " +
                        "FROM payroll_employee f WHERE f.tenant_id = :tenant AND f.scheme = 'SALARIO_FIJO' AND f.status " +
                        "<> 'ALTA_RETIRADA' " +
                        "AND f.frequency = ANY(:frequencies) AND f.hire_date <= :end AND (f.termination_date IS NULL OR " +
                        "f.termination_date >= :start) " +
                        "ORDER BY f.employee_code, f.id",
                ).param("tenant", TenantContext.require())
                .param("frequencies", SqlArrayValue("text", *frequencies.toTypedArray()))
                .param("start", period.startDate)
                .param("end", period.endDate)
                .query { rs, _ -> fileOf(rs) }
                .list()
        val ids = files.map { it.id }
        val standing = standingOf(ids, period)
        val entries = entriesOf(period.id, ids)
        val names = names(files)
        return MonthlyEntriesResponse(files.map { row(it, standing.getValue(it.id), entries[it.id], names) })
    }

    // ---- UC-PRL-087 ---------------------------------------------------------------------------------------------------------

    @Transactional
    fun discard(
        id: UUID,
        expectedVersion: Long,
        session: CurrentSession,
    ): MonthlyEntryRow {
        // The period and the file are read unlocked, the period locked, then the entry re-read FOR UPDATE (never the entry first).
        val peek =
            jdbc
                .sql("SELECT period_id, payroll_employee_id FROM payroll_monthly_entry WHERE tenant_id = :tenant AND id = :id")
                .param("tenant", TenantContext.require())
                .param("id", id)
                .query { rs, _ -> rs.getObject("period_id", UUID::class.java) to rs.getObject("payroll_employee_id", UUID::class.java) }
                .optional()
                .orElse(null) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        val period = closingPeriod(peek.first)
        lockPeriodShared(period.id)
        val file = checkNotNull(file(peek.second, period, windowed = false)) { "an entry's file exists" }
        val entry = live(period.id, file.id, lock = true)?.takeIf { it.id == id } ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        if (entry.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to entry.version))
        if (entry.status != MonthlyEntryStatus.BORRADOR) throw frozen(entry.status.name)
        requireRunDraft(period.id, file.frequency)
        val now = clock.instant().toSqlTimestamp()
        jdbc
            .sql(
                "UPDATE payroll_monthly_entry SET status = 'DESCARTADA', saved_by = :user, saved_at = :now, updated_at = " +
                    ":now, updated_by = :user, " +
                    "version = version + 1 WHERE tenant_id = :tenant AND id = :id AND version = :version",
            ).param("tenant", TenantContext.require())
            .param("id", id)
            .param("version", entry.version)
            .param("user", session.userId)
            .param("now", now)
            .update()
            .also { check(it == 1) { "the entry is locked" } }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "payroll_monthly_entry.discard",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("status" to MonthlyEntryStatus.BORRADOR.name, "employee" to file.code),
                after = mapOf("status" to MonthlyEntryStatus.DESCARTADA.name, "period" to period.month.toString()),
            ),
        )
        val discarded = discardedRow(id, period.id, file.id)
        return row(file, standingOf(listOf(file.id), period).getValue(file.id), discarded, names(listOf(file)))
    }

    // ---- the run's hooks ----------------------------------------------------------------------------------------------------

    /**
     * UC-PRL-021: the submission freezes the entries of the run's period for the files of its frequency that the run pays (`BORRADOR` to
     * `EN_PLANILLA`, with the run; an entry of a file the roster leaves out stays a draft). Their savers are makers of the run (BR-PRL-053): `PayrollLotService.recordMakers` reads them by the run.
     */
    fun freeze(run: PayrollRunService.Run) {
        if (!closes(run)) return
        jdbc
            .sql(
                "UPDATE payroll_monthly_entry e SET status = 'EN_PLANILLA', run_id = :run, updated_at = :now, version = e.version + 1 " +
                    "FROM payroll_employee f WHERE e.tenant_id = :tenant AND e.period_id = :period AND e.status = 'BORRADOR' " +
                    "AND f.tenant_id = e.tenant_id AND f.id = e.payroll_employee_id AND f.frequency = :frequency " +
                    // Only a file the run pays: an entry of one the roster leaves out stays a draft, never marked paid while unpaid.
                    "AND EXISTS (SELECT 1 FROM payroll_run_line l WHERE l.tenant_id = e.tenant_id AND l.run_id = :run " +
                    "AND l.payroll_employee_id = e.payroll_employee_id)",
            ).param("tenant", TenantContext.require())
            .param("run", run.id)
            .param("period", run.periodId)
            .param("frequency", run.frequency.name)
            .param("now", clock.instant().toSqlTimestamp())
            .update()
    }

    /** UC-PRL-022: the approval integrates the run's entries. */
    fun integrate(run: PayrollRunService.Run) {
        if (!closes(run)) return
        jdbc
            .sql(
                "UPDATE payroll_monthly_entry SET status = 'INTEGRADA', updated_at = :now, version = version + 1 " +
                    "WHERE tenant_id = :tenant AND run_id = :run AND status = 'EN_PLANILLA'",
            ).param("tenant", TenantContext.require())
            .param("run", run.id)
            .param("now", clock.instant().toSqlTimestamp())
            .update()
    }

    /**
     * UC-PRL-023, UC-PRL-025: the run is a draft again or voided; its entries (`EN_PLANILLA` or `INTEGRADA`) are drafts again with no run. Called
     * after the run's own update (the database proves the run's status).
     */
    fun thaw(runId: UUID) {
        jdbc
            .sql(
                "UPDATE payroll_monthly_entry SET status = 'BORRADOR', run_id = NULL, updated_at = :now, version = version + 1 " +
                    "WHERE tenant_id = :tenant AND run_id = :run AND status IN ('EN_PLANILLA', 'INTEGRADA')",
            ).param("tenant", TenantContext.require())
            .param("run", runId)
            .param("now", clock.instant().toSqlTimestamp())
            .update()
    }

    /**
     * UC-PRL-021 E9, UC-PRL-022 E13: a run computed before an entry of its period and frequency was saved or discarded is stale
     * (`saved_at` is moved by those two only).
     */
    fun requireCurrent(run: PayrollRunService.Run) {
        if (!closes(run)) return
        val changed =
            jdbc
                .sql(
                    "SELECT f.employee_code FROM payroll_monthly_entry e JOIN payroll_employee f ON f.tenant_id = e.tenant_id " +
                        "AND f.id = e.payroll_employee_id WHERE e.tenant_id = :tenant AND e.period_id = :period AND " +
                        "f.frequency = :frequency " +
                        "AND e.saved_at > :computedAt ORDER BY f.employee_code LIMIT :limit",
                ).param("tenant", TenantContext.require())
                .param("period", run.periodId)
                .param("frequency", run.frequency.name)
                .param("computedAt", run.computedAt.toSqlTimestamp())
                .param("limit", MAX_LISTED)
                .query(String::class.java)
                .list()
                .filterNotNull()
        if (changed.isNotEmpty()) throw ApiException(PrlErrorCode.PRL_RUN_ENTRIES_CHANGED, mapOf("employees" to changed))
    }

    /**
     * UC-PRL-021 E10, UC-PRL-022 E13: a run line of hours of a fixed-salary file or of productivity for a file whose permission is off (taken
     * back after the entry or the standing concept was set). A guard's hours are its attendance's and are never bound.
     */
    fun requireAllowed(run: PayrollRunService.Run) {
        if (run.kind != RunKind.ORDINARIA) return
        val found =
            jdbc
                .sql(
                    "SELECT DISTINCT l.concept, f.employee_code FROM payroll_run_line l JOIN payroll_employee f ON " +
                        "f.tenant_id = l.tenant_id " +
                        "AND f.id = l.payroll_employee_id WHERE l.tenant_id = :tenant AND l.run_id = :run AND l.amount <> 0 AND " +
                        "((l.concept = 'INCENTIVO_PRODUCTIVIDAD' AND NOT f.productivity_allowed) OR " +
                        "(l.concept = 'HORAS_EXTRA' AND f.scheme = 'SALARIO_FIJO' AND NOT f.overtime_allowed)) ORDER BY " +
                        "l.concept, f.employee_code",
                ).param("tenant", TenantContext.require())
                .param("run", run.id)
                .query { rs, _ -> rs.getString("concept") to rs.getString("employee_code") }
                .list()
        val first = found.firstOrNull()?.first ?: return
        throw notAllowed(first, *found.filter { it.first == first }.map { it.second }.toTypedArray())
    }

    // ---- reads --------------------------------------------------------------------------------------------------------------

    /** An entry is read by the ordinary run that closes the month: a `Q2` or a `MES` period (BR-PRL-043). */
    private fun closes(run: PayrollRunService.Run): Boolean = run.kind == RunKind.ORDINARIA && run.periodKind != PayrollPeriodKind.Q1

    private fun closingPeriod(periodId: UUID): PayrollPeriodService.Stored {
        val period = periods.stored(periodId, lock = false) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        if (period.kind == PayrollPeriodKind.Q1) {
            throw ApiException(PrlErrorCode.PRL_MONTHLY_ENTRY_PERIOD_INVALID, mapOf("periodKind" to period.kind.name))
        }
        return period
    }

    private fun lockPeriodShared(periodId: UUID) {
        jdbc
            .sql("SELECT id FROM payroll_period WHERE tenant_id = :tenant AND id = :id FOR SHARE")
            .param("tenant", TenantContext.require())
            .param("id", periodId)
            .query(UUID::class.java)
            .list()
    }

    /** The frequencies whose month [kind] closes: `Q2` the fortnightly files, `MES` the monthly ones (BR-PRL-043). */
    private fun frequenciesOf(kind: PayrollPeriodKind): List<PayFrequency> =
        if (kind == PayrollPeriodKind.Q2) listOf(PayFrequency.QUINCENAL) else listOf(PayFrequency.MENSUAL, PayFrequency.MENSUAL_ANTICIPO)

    /** The file, in the period's window; with [windowed] false any file of the company (a discard reads a file that has since left). */
    private fun file(
        fileId: UUID,
        period: PayrollPeriodService.Stored,
        windowed: Boolean = true,
    ): FileRow? =
        jdbc
            .sql(
                "SELECT f.id, f.employee_id, f.employee_code, f.scheme, f.frequency, f.overtime_allowed, " +
                    "f.productivity_allowed FROM payroll_employee f " +
                    "WHERE f.tenant_id = :tenant AND f.id = :id " +
                    (
                        if (windowed) {
                            "AND f.status <> 'ALTA_RETIRADA' AND f.hire_date <= :end " +
                                "AND (f.termination_date IS NULL OR f.termination_date >= :start) "
                        } else {
                            ""
                        }
                    ) + "FOR SHARE",
            ).param("tenant", TenantContext.require())
            .param("id", fileId)
            .apply {
                if (windowed) {
                    param("start", period.startDate)
                    param("end", period.endDate)
                }
            }.query { rs, _ -> fileOf(rs) }
            .optional()
            .orElse(null)

    private fun fileOf(rs: ResultSet) =
        FileRow(
            id = rs.getObject("id", UUID::class.java),
            employeeId = rs.getObject("employee_id", UUID::class.java),
            code = rs.getString("employee_code"),
            scheme = rs.getString("scheme"),
            frequency = PayFrequency.valueOf(rs.getString("frequency")),
            overtimeAllowed = rs.getBoolean("overtime_allowed"),
            productivityAllowed = rs.getBoolean("productivity_allowed"),
        )

    /** E3, E4: a guard has no entry; the period closes the frequency of the file. */
    private fun requireFits(
        file: FileRow,
        period: PayrollPeriodService.Stored,
    ) {
        if (file.scheme == "TURNOS") throw notAllowed("MONTHLY_ENTRY", file.code)
        if (file.frequency !in frequenciesOf(period.kind)) {
            throw ApiException(
                PrlErrorCode.PRL_MONTHLY_ENTRY_PERIOD_INVALID,
                mapOf("periodKind" to period.kind.name, "frequency" to file.frequency.name),
            )
        }
    }

    /** E5: the period's `ORDINARIA` run of [frequency], when it exists, is a draft. */
    private fun requireRunDraft(
        periodId: UUID,
        frequency: PayFrequency,
    ) {
        val run =
            jdbc
                .sql(
                    "SELECT number, status FROM payroll_run WHERE tenant_id = :tenant AND period_id = :period AND frequency = :frequency " +
                        "AND kind = 'ORDINARIA' AND status NOT IN ('ANULADA', 'DESCARTADA')",
                ).param("tenant", TenantContext.require())
                .param("period", periodId)
                .param("frequency", frequency.name)
                .query { rs, _ -> rs.getString("number") to rs.getString("status") }
                .optional()
                .orElse(null)
        if (run != null && run.second != RunStatus.BORRADOR.name) throw frozen(run.second, run.first)
    }

    private fun live(
        periodId: UUID,
        fileId: UUID,
        lock: Boolean,
    ): Stored? =
        jdbc
            .sql(
                "SELECT id, payroll_employee_id, period_id, status, version FROM payroll_monthly_entry WHERE tenant_id = " +
                    ":tenant AND period_id = :period " +
                    "AND payroll_employee_id = :file AND status <> 'DESCARTADA'" + if (lock) " FOR UPDATE" else "",
            ).param("tenant", TenantContext.require())
            .param("period", periodId)
            .param("file", fileId)
            .query { rs, _ ->
                Stored(
                    id = rs.getObject("id", UUID::class.java),
                    fileId = rs.getObject("payroll_employee_id", UUID::class.java),
                    periodId = rs.getObject("period_id", UUID::class.java),
                    status = MonthlyEntryStatus.valueOf(rs.getString("status")),
                    version = rs.getLong("version"),
                )
            }.optional()
            .orElse(null)

    private fun entriesOf(
        periodId: UUID,
        ids: List<UUID>,
    ): Map<UUID, MonthlyEntryResponse> =
        if (ids.isEmpty()) {
            emptyMap()
        } else {
            jdbc
                .sql(
                    ENTRY_SELECT +
                        "WHERE e.tenant_id = :tenant AND e.period_id = :period AND e.status <> 'DESCARTADA' AND " +
                        "e.payroll_employee_id = ANY(:ids)",
                ).param("tenant", TenantContext.require())
                .param("period", periodId)
                .param("ids", SqlArrayValue("uuid", *ids.toTypedArray()))
                .query { rs, _ -> rs.getObject("payroll_employee_id", UUID::class.java) to entryOf(rs) }
                .list()
                .toMap()
        }

    private fun discardedRow(
        id: UUID,
        periodId: UUID,
        fileId: UUID,
    ): MonthlyEntryResponse =
        jdbc
            .sql(ENTRY_SELECT + "WHERE e.tenant_id = :tenant AND e.id = :id AND e.period_id = :period AND e.payroll_employee_id = :file")
            .param("tenant", TenantContext.require())
            .param("id", id)
            .param("period", periodId)
            .param("file", fileId)
            .query { rs, _ -> entryOf(rs) }
            .single()

    private fun entryOf(rs: ResultSet) =
        MonthlyEntryResponse(
            id = rs.getObject("id", UUID::class.java),
            status = MonthlyEntryStatus.valueOf(rs.getString("status")),
            overtimeHours = rs.getLong("overtime_hours"),
            extraBonus = rs.getLong("extra_bonus"),
            productivity = rs.getLong("productivity"),
            support = rs.getString("support"),
            agreement = rs.getString("agreement"),
            indicator = rs.getString("indicator"),
            runNumber = rs.getString("run_number"),
            savedBy = rs.getObject("saved_by", UUID::class.java),
            savedAt = rs.getTimestamp("saved_at").toInstant(),
            version = rs.getLong("version"),
        )

    private fun standingOf(
        ids: List<UUID>,
        period: PayrollPeriodService.Stored,
    ): Map<UUID, StandingValues> {
        val concepts = computation.concepts(ids, period)
        return ids.associateWith { StandingValues(concepts[it]?.extraBonus ?: 0, concepts[it]?.productivity ?: 0) }
    }

    private fun names(files: List<FileRow>): Map<UUID, String?> =
        employees.byIds(files.map { it.employeeId }.distinct()).mapValues { it.value.name }

    private fun row(
        file: FileRow,
        standing: StandingValues,
        entry: MonthlyEntryResponse?,
        names: Map<UUID, String?>,
    ) = MonthlyEntryRow(file.id, file.code, names[file.employeeId], file.overtimeAllowed, file.productivityAllowed, standing, entry)

    private fun values(request: MonthlyEntryRequest): Map<String, Any?> =
        mapOf(
            "hours" to request.overtimeHours,
            "bonus" to request.extraBonus,
            "productivity" to request.productivity,
            "support" to request.support,
            "agreement" to request.agreement,
            "indicator" to request.indicator,
        )

    private fun frozen(
        status: String,
        runNumber: String? = null,
    ) = ApiException(PrlErrorCode.PRL_MONTHLY_ENTRY_FROZEN, listOfNotNull("status" to status, runNumber?.let { "runNumber" to it }).toMap())

    private fun notAllowed(
        concept: String,
        vararg codes: String,
    ) = ApiException(PrlErrorCode.PRL_CONCEPT_NOT_ALLOWED, mapOf("concept" to concept, "employees" to codes.toList()))

    companion object {
        internal const val ENTITY = "payroll_monthly_entry"
        internal const val SUPPORT = "support"
        internal const val AGREEMENT = "agreement"
        internal const val INDICATOR = "indicator"
        private const val MAX_LISTED = 100
        private const val ENTRY_SELECT =
            "SELECT e.id, e.payroll_employee_id, e.status, e.overtime_hours, e.extra_bonus, e.productivity, e.support, " +
                "e.agreement, e.indicator, " +
                "r.number AS run_number, e.saved_by, e.saved_at, e.version FROM payroll_monthly_entry e " +
                "LEFT JOIN payroll_run r ON r.tenant_id = e.tenant_id AND r.id = e.run_id "
    }
}
