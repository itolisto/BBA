package com.bbacore.payroll.prl

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.payroll.prl.PayrollRunService.Run
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.LocalDate
import java.util.UUID

/**
 * What a 20h run (`AGUINALDO`, `BONO14`) reads of the benefit accounts and writes on their applications (T-PRL P4, BR-PRL-036 rev.,
 * BR-PRL-048, BR-PRL-050): the approved openings that count in the provision held, the `PAGADA` applications it nets (read `FOR SHARE`
 * at its preparation and recompute, `FOR NO KEY UPDATE` at its close, always in id order), the `netted_run_id` the close sets and the
 * void clears. Joins the caller's transaction; the run's own locks are taken by [PayrollRunService]. The tables are payroll's own
 * (`payroll_benefit_opening`, `payroll_benefit_application`, `V20261214580100`).
 */
@Component
internal class BenefitRunReads(
    private val jdbc: JdbcClient,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    /** One `PAGADA` application of an employee of a run, as the close locks it. */
    internal class Application(
        val id: UUID,
        val fileId: UUID,
        val code: String,
        val amount: Long,
    )

    /** The approved openings (cents) of each file for [kind]'s benefit, of the cycles that start on or before [cycle] (BR-PRL-048). */
    fun openings(
        ids: List<UUID>,
        kind: RunKind,
        cycle: LocalDate,
    ): Map<UUID, Long> {
        if (ids.isEmpty()) return emptyMap()
        return jdbc
            .sql(
                "SELECT payroll_employee_id, sum(amount)::bigint AS amount FROM payroll_benefit_opening " +
                    "WHERE tenant_id = :tenant AND payroll_employee_id = ANY(:ids) AND benefit = :benefit AND status = 'APROBADO' " +
                    "AND cycle_start <= :cycle GROUP BY payroll_employee_id ORDER BY payroll_employee_id",
            ).param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *ids.toTypedArray()))
            .param("benefit", kind.name)
            .param("cycle", cycle)
            .query { rs, _ -> rs.getObject("payroll_employee_id", UUID::class.java) to rs.getLong("amount") }
            .list()
            .toMap()
    }

    /**
     * The sum, for each file, of its `PAGADA` applications of [kind]'s benefit and of the cycle that starts on [cycle] that no run has
     * netted, read `FOR SHARE` in id order (UC-PRL-017 a; the lock lasts the preparation, the close reads them again).
     */
    fun paidApplications(
        ids: List<UUID>,
        kind: RunKind,
        cycle: LocalDate,
    ): Map<UUID, Long> =
        read(ids, kind, cycle, "FOR SHARE")
            .groupBy({ it.fileId }, { it.amount })
            .mapValues { it.value.sum() }

    private fun read(
        ids: List<UUID>,
        kind: RunKind,
        cycle: LocalDate,
        lock: String,
    ): List<Application> {
        if (ids.isEmpty()) return emptyList()
        return jdbc
            .sql(
                "SELECT a.id, a.payroll_employee_id, f.employee_code, a.amount FROM payroll_benefit_application a " +
                    "JOIN payroll_employee f ON f.tenant_id = a.tenant_id AND f.id = a.payroll_employee_id " +
                    "WHERE a.tenant_id = :tenant AND a.payroll_employee_id = ANY(:ids) AND a.benefit = :benefit " +
                    "AND a.cycle_start = :cycle AND a.status = 'PAGADA' AND a.netted_run_id IS NULL ORDER BY a.id $lock OF a",
            ).param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *ids.toTypedArray()))
            .param("benefit", kind.name)
            .param("cycle", cycle)
            .query { rs, _ ->
                Application(
                    id = rs.getObject("id", UUID::class.java),
                    fileId = rs.getObject("payroll_employee_id", UUID::class.java),
                    code = rs.getString("employee_code"),
                    amount = rs.getLong("amount"),
                )
            }.list()
    }

    /** What the run's `APLICACION_NETEADA` lines hold for each file, as a positive sum (UC-PRL-049). */
    private fun netted(runId: UUID): Map<UUID, Long> =
        jdbc
            .sql(
                "SELECT payroll_employee_id, -sum(amount)::bigint AS amount FROM payroll_run_line " +
                    "WHERE tenant_id = :tenant AND run_id = :run AND concept = 'APLICACION_NETEADA' " +
                    "GROUP BY payroll_employee_id ORDER BY payroll_employee_id",
            ).param("tenant", TenantContext.require())
            .param("run", runId)
            .query { rs, _ -> rs.getObject("payroll_employee_id", UUID::class.java) to rs.getLong("amount") }
            .list()
            .toMap()

    private fun fileIds(runId: UUID): List<UUID> =
        jdbc
            .sql("SELECT DISTINCT payroll_employee_id FROM payroll_run_line WHERE tenant_id = :tenant AND run_id = :run ORDER BY 1")
            .param("tenant", TenantContext.require())
            .param("run", runId)
            .query(UUID::class.java)
            .list()
            .filterNotNull()

    /**
     * UC-PRL-049 (T-PRL P4): the close's second look at the applications of a `FULL` or `SECOND_HALF` benefit run, locked `FOR NO KEY
     * UPDATE` in id order. Answers the applications to mark once the run is `CERRADA` (the database allows `netted_run_id` only then),
     * or throws `PRL_DEDUCTION_CHANGED` naming the files whose paid applications differ from the run's `APLICACION_NETEADA` line
     * (one paid or voided since the preparation). A run of another kind nets nothing. A first half nets nothing either, but its close
     * takes the same locks (the caller then re-applies the preparation's ceiling, `PayrollRunService.refuseOverCeiling`): an
     * application paid since the preparation is counted by the second half, so it may no longer fit.
     */
    fun lockForClose(run: Run): List<Application> = lockForFiles(run, fileIds(run.id), netted(run.id))

    /** The lot's own (T-PRL-RUN RUN-1): the applications of the lot's employees, against the lot's `APLICACION_NETEADA` lines. */
    fun lockForLot(
        run: Run,
        lotId: UUID,
    ): List<Application> {
        val lines =
            jdbc
                .sql(
                    "SELECT payroll_employee_id, -sum(amount)::bigint AS amount FROM payroll_lot_lines(:tenant, :lot) " +
                        "GROUP BY payroll_employee_id ORDER BY payroll_employee_id",
                ).param("tenant", TenantContext.require())
                .param("lot", lotId)
                .query { rs, _ -> rs.getObject("payroll_employee_id", UUID::class.java) to rs.getLong("amount") }
                .list()
        val files = lines.map { it.first }
        val stored =
            jdbc
                .sql(
                    "SELECT payroll_employee_id, -sum(amount)::bigint AS amount FROM payroll_lot_lines(:tenant, :lot) " +
                        "WHERE concept = 'APLICACION_NETEADA' GROUP BY payroll_employee_id ORDER BY payroll_employee_id",
                ).param("tenant", TenantContext.require())
                .param("lot", lotId)
                .query { rs, _ -> rs.getObject("payroll_employee_id", UUID::class.java) to rs.getLong("amount") }
                .list()
                .toMap()
        return lockForFiles(run, files, stored)
    }

    private fun lockForFiles(
        run: Run,
        files: List<UUID>,
        stored: Map<UUID, Long>,
    ): List<Application> {
        if (run.kind != RunKind.AGUINALDO && run.kind != RunKind.BONO14) return emptyList()
        if (run.aguinaldoPart == AguinaldoPart.FIRST_HALF) {
            read(files, run.kind, PayrollBenefits.windowStart(run.periodEnd), "FOR NO KEY UPDATE")
            return emptyList()
        }
        val found = read(files, run.kind, PayrollBenefits.windowStart(run.periodEnd), "FOR NO KEY UPDATE")
        val sums = found.groupBy({ it.fileId }, { it.amount }).mapValues { it.value.sum() }
        val differing = sortedSetOf<String>()
        for (fileId in (sums.keys + stored.keys)) {
            if ((sums[fileId] ?: 0L) != (stored[fileId] ?: 0L)) {
                differing += found.firstOrNull { it.fileId == fileId }?.code ?: codeOf(fileId)
            }
        }
        if (differing.isNotEmpty()) throw ApiException(PrlErrorCode.PRL_DEDUCTION_CHANGED, mapOf("employees" to differing.toList()))
        return found
    }

    /** UC-PRL-049: marks the applications [found] by [lockForClose] as netted by [run] (already `CERRADA`), with an event each. */
    fun markNetted(
        run: Run,
        found: List<Application>,
        userId: UUID,
    ) {
        if (found.isEmpty()) return
        val now = clock.instant().toSqlTimestamp()
        val updated =
            jdbc
                .sql(
                    "UPDATE payroll_benefit_application SET netted_run_id = :run, updated_at = :now, updated_by = :user, " +
                        "version = version + 1 WHERE tenant_id = :tenant AND id = ANY(:ids) AND status = 'PAGADA' " +
                        "AND netted_run_id IS NULL",
                ).param("run", run.id)
                .param("now", now)
                .param("user", userId)
                .param("tenant", TenantContext.require())
                .param("ids", SqlArrayValue("uuid", *found.map { it.id }.toTypedArray()))
                .update()
        check(updated == found.size) { "the applications were locked, so the conditional update must find each" }
        val after = mapOf("number" to run.number, "run" to run.id.toString())
        found.forEach { record(it, userId, "payroll_benefit_application.net", after) }
    }

    /**
     * UC-PRL-025 (T-PRL P4): the applications a run netted, locked `FOR NO KEY UPDATE` in id order (after the loans, before the entry's
     * reversal). Empty for a run that netted none.
     */
    fun lockNetted(runId: UUID): List<Application> =
        jdbc
            .sql(
                "SELECT a.id, a.payroll_employee_id, f.employee_code, a.amount FROM payroll_benefit_application a " +
                    "JOIN payroll_employee f ON f.tenant_id = a.tenant_id AND f.id = a.payroll_employee_id " +
                    "WHERE a.tenant_id = :tenant AND a.netted_run_id = :run ORDER BY a.id FOR NO KEY UPDATE OF a",
            ).param("tenant", TenantContext.require())
            .param("run", runId)
            .query { rs, _ ->
                Application(
                    id = rs.getObject("id", UUID::class.java),
                    fileId = rs.getObject("payroll_employee_id", UUID::class.java),
                    code = rs.getString("employee_code"),
                    amount = rs.getLong("amount"),
                )
            }.list()

    /** T-PRL-RUN RUN-1: the applications a run netted for the files [files] (a lot's employees), locked as [lockNetted] does. */
    fun lockNettedFor(
        runId: UUID,
        files: Collection<UUID>,
    ): List<Application> {
        if (files.isEmpty()) return emptyList()
        return jdbc
            .sql(
                "SELECT a.id, a.payroll_employee_id, f.employee_code, a.amount FROM payroll_benefit_application a " +
                    "JOIN payroll_employee f ON f.tenant_id = a.tenant_id AND f.id = a.payroll_employee_id " +
                    "WHERE a.tenant_id = :tenant AND a.netted_run_id = :run AND a.payroll_employee_id = ANY(:files) " +
                    "ORDER BY a.id FOR NO KEY UPDATE OF a",
            ).param("tenant", TenantContext.require())
            .param("run", runId)
            .param("files", SqlArrayValue("uuid", *files.toTypedArray()))
            .query { rs, _ ->
                Application(
                    id = rs.getObject("id", UUID::class.java),
                    fileId = rs.getObject("payroll_employee_id", UUID::class.java),
                    code = rs.getString("employee_code"),
                    amount = rs.getLong("amount"),
                )
            }.list()
    }

    /** UC-PRL-025: clears `netted_run_id` of the applications [locked] by [lockNetted], once the run is `ANULADA`. */
    fun release(
        run: Run,
        locked: List<Application>,
        userId: UUID,
    ) {
        if (locked.isEmpty()) return
        val updated =
            jdbc
                .sql(
                    "UPDATE payroll_benefit_application SET netted_run_id = NULL, updated_at = :now, updated_by = :user, " +
                        "version = version + 1 WHERE tenant_id = :tenant AND id = ANY(:ids) AND netted_run_id = :run",
                ).param("now", clock.instant().toSqlTimestamp())
                .param("user", userId)
                .param("tenant", TenantContext.require())
                .param("run", run.id)
                .param("ids", SqlArrayValue("uuid", *locked.map { it.id }.toTypedArray()))
                .update()
        check(updated == locked.size) { "the applications were locked, so the conditional update must find each" }
        val after = mapOf("number" to run.number, "run" to run.id.toString())
        locked.forEach { record(it, userId, "payroll_benefit_application.release", after) }
    }

    private fun record(
        application: Application,
        userId: UUID,
        action: String,
        after: Map<String, Any?>,
    ) {
        audit.write(
            AuditEvent(
                actor = AuditActor.User(userId),
                action = action,
                entityType = APPLICATION_ENTITY,
                entityId = application.id,
                after = after + mapOf("employeeCode" to application.code, "amount" to application.amount),
            ),
        )
    }

    private fun codeOf(fileId: UUID): String =
        jdbc
            .sql("SELECT employee_code FROM payroll_employee WHERE tenant_id = :tenant AND id = :id")
            .param("tenant", TenantContext.require())
            .param("id", fileId)
            .query(String::class.java)
            .single()

    companion object {
        const val APPLICATION_ENTITY = "payroll_benefit_application"
    }
}
