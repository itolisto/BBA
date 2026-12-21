package com.bbacore.purchasing.pay

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.UuidV7
import com.bbacore.ledger.api.Postings
import com.bbacore.payroll.api.OpenSalaryAdvance
import com.bbacore.payroll.api.SalaryAdvanceChoice
import com.bbacore.payroll.api.SalaryAdvanceDecision
import com.bbacore.payroll.api.SalaryAdvanceRefusal
import com.bbacore.payroll.api.SalaryAdvanceRefusalReason
import com.bbacore.payroll.api.SalaryAdvances
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate
import java.util.UUID

/**
 * `payroll.api.SalaryAdvances` (BR-PAY-054, T-TRE stage 2): payroll's decisions on the extraordinary salary advances, in the caller's
 * transaction (`MANDATORY`). Every call locks the advances `FOR NO KEY UPDATE` in id order ([AdvanceService.lockAll]) and then their
 * decisions `FOR NO KEY UPDATE`; the database keeps the same rules (`salary_advance_decision_guard`, the claim index, `advance_agrees`).
 * `employeeIds` are the `partners` employees' ids. Audits as `salary_advance.decide`, `.release`, `.settle` and `.unsettle` on the
 * advance, by the actor payroll names.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class JdbcSalaryAdvances(
    private val jdbc: JdbcClient,
    private val advances: AdvanceService,
    private val postings: Postings,
    private val audit: AuditWriter,
    private val clock: Clock,
) : SalaryAdvances {
    private class Decision(
        val id: UUID,
        val advanceId: UUID,
        val runId: UUID,
        val runNumber: String,
        val decision: String,
        val reason: String?,
        val status: String,
        val version: Long,
    )

    @Transactional(propagation = Propagation.MANDATORY, readOnly = true)
    override fun open(
        employeeIds: Collection<UUID>,
        runId: UUID,
    ): List<OpenSalaryAdvance> {
        if (employeeIds.isEmpty()) return emptyList()

        class OpenRow(
            val advance: OpenSalaryAdvance,
            val entryId: UUID?,
        )
        val facts =
            jdbc
                .sql(
                    "SELECT a.id, a.number, a.employee_id, a.amount, a.advance_date, a.discount_date, a.account_id, a.branch_id, " +
                        "p.id AS payment_id, p.number AS payment_number, p.method, p.reference, p.entry_id, " +
                        "own.decision AS own_decision, own.reason AS own_reason, other.run_number AS other_run " +
                        "FROM advance a " +
                        "JOIN supplier_payment_line l ON l.tenant_id = a.tenant_id AND l.advance_id = a.id " +
                        "JOIN supplier_payment p ON p.tenant_id = l.tenant_id AND p.id = l.payment_id AND p.status = 'CONTABILIZADO' " +
                        "LEFT JOIN salary_advance_decision own ON own.tenant_id = a.tenant_id AND own.advance_id = a.id " +
                        "AND own.payroll_run_id = :run AND own.status <> 'LIBERADA' " +
                        "LEFT JOIN salary_advance_decision other ON other.tenant_id = a.tenant_id AND other.advance_id = a.id " +
                        "AND other.payroll_run_id <> :run AND other.decision = 'DESCONTAR' AND other.status <> 'LIBERADA' " +
                        "WHERE a.tenant_id = :tenant AND a.kind = 'SUELDO' AND a.status = 'PAGADO' AND a.employee_id = ANY(:employees) " +
                        "ORDER BY a.number",
                ).param("tenant", TenantContext.require())
                .param("run", runId)
                .param("employees", SqlArrayValue("uuid", *employeeIds.distinct().toTypedArray()))
                .query { rs, _ ->
                    val method = rs.getString("method")
                    val reference = rs.getString("reference")
                    OpenRow(
                        OpenSalaryAdvance(
                            advanceId = rs.getObject("id", UUID::class.java),
                            number = rs.getString("number"),
                            employeeId = rs.getObject("employee_id", UUID::class.java),
                            amount = rs.getLong("amount"),
                            advanceDate = rs.getObject("advance_date", LocalDate::class.java),
                            discountDate = rs.getObject("discount_date", LocalDate::class.java),
                            accountId = rs.getObject("account_id", UUID::class.java),
                            branchId = rs.getObject("branch_id", UUID::class.java),
                            paymentId = rs.getObject("payment_id", UUID::class.java),
                            paymentNumber = rs.getString("payment_number"),
                            method = method,
                            reference = reference,
                            confirmed = method == "CHEQUE" || reference != null,
                            entryNumber = null,
                            decision = rs.getString("own_decision")?.let { SalaryAdvanceDecision.valueOf(it) },
                            reason = rs.getString("own_reason"),
                            claimedByRunNumber = rs.getString("other_run"),
                        ),
                        rs.getObject("entry_id", UUID::class.java),
                    )
                }.list()
        val entries = postings.states(facts.mapNotNull { it.entryId }.distinct())
        return facts.map { fact -> fact.advance.copy(entryNumber = fact.entryId?.let { entries[it]?.number }) }
    }

    override fun decide(
        runId: UUID,
        runNumber: String,
        monthEnd: LocalDate,
        decisions: List<SalaryAdvanceChoice>,
        actor: UUID,
    ): List<SalaryAdvanceRefusal> {
        decisions.forEach { choice ->
            require((choice.decision == SalaryAdvanceDecision.DIFERIR) == (choice.reason != null)) {
                "a reason exactly for a deferral (BR-PAY-054)"
            }
        }
        val tenant = TenantContext.require()
        val own = decisionsOf(runId, lock = false)
        val ids = (decisions.map { it.advanceId } + own.map { it.advanceId }).distinct()
        // Lock order: the advances in id order, then the decisions.
        val locked = advances.lockAll(ids)
        val rows = decisionsOf(runId, lock = true).filter { it.status == "VIGENTE" }.associateBy { it.advanceId }
        val facts = factsOf(locked.keys, runId)
        val refusals = mutableListOf<SalaryAdvanceRefusal>()
        val taken = LinkedHashMap<UUID, SalaryAdvanceChoice>()
        decisions.distinctBy { it.advanceId }.forEach { choice ->
            val advance = locked[choice.advanceId]
            val fact = facts[choice.advanceId]
            val refusal =
                when {
                    advance == null || fact == null || advance.kind != AdvanceKind.SUELDO || advance.status != AdvanceStatus.PAGADO ->
                        SalaryAdvanceRefusalReason.NOT_OPEN
                    !fact.confirmed -> SalaryAdvanceRefusalReason.NOT_CONFIRMED
                    fact.discountDate.isAfter(monthEnd) -> SalaryAdvanceRefusalReason.NOT_DUE
                    choice.decision == SalaryAdvanceDecision.DESCONTAR && fact.claimedByOther -> SalaryAdvanceRefusalReason.CLAIMED
                    else -> null
                }
            if (refusal != null) refusals += SalaryAdvanceRefusal(choice.advanceId, refusal) else taken[choice.advanceId] = choice
        }
        val now = clock.instant().toSqlTimestamp()
        // An advance left out (or refused) loses its live row in the run.
        rows.values.filter { it.advanceId !in taken }.sortedBy { it.id }.forEach { row ->
            release(row, actor, "LEFT_OUT")
        }
        taken.values.sortedBy { it.advanceId }.forEach { choice ->
            val row = rows[choice.advanceId]
            val advance = checkNotNull(locked[choice.advanceId])
            when {
                row == null -> {
                    jdbc
                        .sql(
                            "INSERT INTO salary_advance_decision (id, tenant_id, advance_id, payroll_run_id, run_number, decision, " +
                                "reason, " +
                                "decided_by, decided_at, created_at, created_by, updated_at, updated_by) VALUES (:id, :tenant, :advance, " +
                                ":run, :number, :decision, :reason, :actor, :now, :now, :actor, :now, :actor)",
                        ).params(
                            mapOf(
                                "id" to UuidV7.generate(clock.instant()),
                                "tenant" to tenant,
                                "advance" to choice.advanceId,
                                "run" to runId,
                                "number" to runNumber,
                                "decision" to choice.decision.name,
                                "reason" to choice.reason,
                                "actor" to actor,
                                "now" to now,
                            ),
                        ).update()
                    auditDecision("salary_advance.decide", advance, runNumber, choice, null, actor)
                }
                row.decision != choice.decision.name || row.reason != choice.reason -> {
                    jdbc
                        .sql(
                            "UPDATE salary_advance_decision SET decision = :decision, reason = :reason, decided_by = :actor, " +
                                "decided_at = :now, updated_at = :now, updated_by = :actor, version = version + 1 " +
                                "WHERE tenant_id = :tenant AND id = :id AND version = :version",
                        ).params(
                            mapOf(
                                "decision" to choice.decision.name,
                                "reason" to choice.reason,
                                "actor" to actor,
                                "now" to now,
                                "tenant" to tenant,
                                "id" to row.id,
                                "version" to row.version,
                            ),
                        ).update()
                    auditDecision("salary_advance.decide", advance, runNumber, choice, row.decision, actor)
                }
            }
        }
        return refusals
    }

    override fun release(
        runId: UUID,
        actor: UUID,
    ) {
        val ids = decisionsOf(runId, lock = false).filter { it.status == "VIGENTE" }.map { it.advanceId }.distinct()
        if (ids.isEmpty()) return
        advances.lockAll(ids)
        decisionsOf(runId, lock = true).filter { it.status == "VIGENTE" }.sortedBy { it.id }.forEach { release(it, actor, "RUN_ENDED") }
    }

    override fun releaseEmployees(
        runId: UUID,
        employeeIds: Collection<UUID>,
        actor: UUID,
    ) {
        if (employeeIds.isEmpty()) return
        val employees = employeeIds.toSet()
        val byAdvance = employeesOfAdvances(decisionsOf(runId, lock = false).filter { it.status == "VIGENTE" }.map { it.advanceId })
        val mine = byAdvance.filterValues { it in employees }.keys
        if (mine.isEmpty()) return
        advances.lockAll(mine)
        decisionsOf(runId, lock = true)
            .filter { it.status == "VIGENTE" && it.advanceId in mine }
            .sortedBy { it.id }
            .forEach { release(it, actor, "CASE_WITHDRAWN") }
    }

    override fun settle(
        runId: UUID,
        employeeIds: Collection<UUID>,
        entryId: UUID,
        actor: UUID,
    ) {
        if (employeeIds.isEmpty()) return
        val employees = employeeIds.toSet()
        val byAdvance = employeesOfAdvances(decisionsOf(runId, lock = false).filter { it.status == "VIGENTE" }.map { it.advanceId })
        val mine = byAdvance.filterValues { it in employees }.keys
        if (mine.isEmpty()) return
        val locked = advances.lockAll(mine)
        val rows = decisionsOf(runId, lock = true).filter { it.status == "VIGENTE" && it.advanceId in mine }.sortedBy { it.id }
        val now = clock.instant().toSqlTimestamp()
        rows.forEach { row ->
            val advance = checkNotNull(locked[row.advanceId])
            if (row.decision == SalaryAdvanceDecision.DESCONTAR.name) {
                jdbc
                    .sql(
                        "UPDATE salary_advance_decision SET status = 'LIQUIDADA', entry_id = :entry, settled_by = :actor, " +
                            "settled_at = :now, " +
                            "updated_at = :now, updated_by = :actor, version = version + 1 " +
                            "WHERE tenant_id = :tenant AND id = :id AND version = :version",
                    ).params(
                        mapOf(
                            "entry" to entryId,
                            "actor" to actor,
                            "now" to now,
                            "tenant" to TenantContext.require(),
                            "id" to row.id,
                            "version" to row.version,
                        ),
                    ).update()
                advances.markSettledBy(advance, actor)
                audit.write(
                    AuditEvent(
                        actor = AuditActor.User(actor),
                        action = "salary_advance.settle",
                        entityType = AdvanceService.ENTITY,
                        entityId = advance.id,
                        after = mapOf("advance" to advance.number, "run" to row.runNumber, "amount" to advance.amount),
                    ),
                )
            } else {
                release(row, actor, "SETTLED")
            }
        }
    }

    override fun unsettle(
        entryId: UUID,
        actor: UUID,
    ) {
        val settled =
            jdbc
                .sql(
                    "SELECT advance_id FROM salary_advance_decision WHERE tenant_id = :tenant AND entry_id = :entry AND status = 'LIQUIDADA'",
                ).param("tenant", TenantContext.require())
                .param("entry", entryId)
                .query { rs, _ -> rs.getObject("advance_id", UUID::class.java) }
                .list()
        if (settled.isEmpty()) return
        val locked = advances.lockAll(settled)
        val now = clock.instant().toSqlTimestamp()
        jdbc
            .sql(
                "SELECT id, advance_id, payroll_run_id, run_number, decision, reason, status, version FROM salary_advance_decision " +
                    "WHERE tenant_id = :tenant AND entry_id = :entry AND status = 'LIQUIDADA' ORDER BY id FOR NO KEY UPDATE",
            ).param("tenant", TenantContext.require())
            .param("entry", entryId)
            .query { rs, _ -> decisionOf(rs) }
            .list()
            .forEach { row ->
                val advance = checkNotNull(locked[row.advanceId])
                jdbc
                    .sql(
                        "UPDATE salary_advance_decision SET status = 'VIGENTE', entry_id = NULL, settled_by = NULL, settled_at = NULL, " +
                            "updated_at = :now, updated_by = :actor, version = version + 1 " +
                            "WHERE tenant_id = :tenant AND id = :id AND version = :version",
                    ).params(
                        mapOf(
                            "actor" to actor,
                            "now" to now,
                            "tenant" to TenantContext.require(),
                            "id" to row.id,
                            "version" to row.version,
                        ),
                    ).update()
                advances.markReopenedBy(advance, actor)
                audit.write(
                    AuditEvent(
                        actor = AuditActor.User(actor),
                        action = "salary_advance.unsettle",
                        entityType = AdvanceService.ENTITY,
                        entityId = advance.id,
                        after = mapOf("advance" to advance.number, "run" to row.runNumber),
                    ),
                )
            }
    }

    // ---- helpers ------------------------------------------------------------------------------------------------------------------

    private class Fact(
        val discountDate: LocalDate,
        val confirmed: Boolean,
        val claimedByOther: Boolean,
    )

    /** The salary advances' discount date, the confirmation of their posted payment and whether another run counts them. */
    private fun factsOf(
        ids: Collection<UUID>,
        runId: UUID,
    ): Map<UUID, Fact> {
        if (ids.isEmpty()) return emptyMap()
        return jdbc
            .sql(
                "SELECT a.id, a.discount_date, p.method, p.reference, EXISTS (SELECT 1 FROM salary_advance_decision d " +
                    "WHERE d.tenant_id = a.tenant_id AND d.advance_id = a.id AND d.payroll_run_id <> :run AND d.decision = 'DESCONTAR' " +
                    "AND d.status <> 'LIBERADA') AS claimed FROM advance a " +
                    "JOIN supplier_payment_line l ON l.tenant_id = a.tenant_id AND l.advance_id = a.id " +
                    "JOIN supplier_payment p ON p.tenant_id = l.tenant_id AND p.id = l.payment_id AND p.status = 'CONTABILIZADO' " +
                    "WHERE a.tenant_id = :tenant AND a.kind = 'SUELDO' AND a.id = ANY(:ids)",
            ).param("tenant", TenantContext.require())
            .param("run", runId)
            .param("ids", SqlArrayValue("uuid", *ids.distinct().toTypedArray()))
            .query { rs, _ ->
                rs.getObject("id", UUID::class.java) to
                    Fact(
                        rs.getObject("discount_date", LocalDate::class.java),
                        rs.getString("method") == "CHEQUE" || rs.getString("reference") != null,
                        rs.getBoolean("claimed"),
                    )
            }.list()
            .toMap()
    }

    private fun employeesOfAdvances(ids: Collection<UUID>): Map<UUID, UUID> {
        if (ids.isEmpty()) return emptyMap()
        return jdbc
            .sql("SELECT id, employee_id FROM advance WHERE tenant_id = :tenant AND id = ANY(:ids)")
            .param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *ids.distinct().toTypedArray()))
            .query { rs, _ -> rs.getObject("id", UUID::class.java) to rs.getObject("employee_id", UUID::class.java) }
            .list()
            .toMap()
    }

    private fun decisionsOf(
        runId: UUID,
        lock: Boolean,
    ): List<Decision> =
        jdbc
            .sql(
                "SELECT id, advance_id, payroll_run_id, run_number, decision, reason, status, version FROM salary_advance_decision " +
                    "WHERE tenant_id = :tenant AND payroll_run_id = :run AND status <> 'LIBERADA' ORDER BY id" +
                    if (lock) " FOR NO KEY UPDATE" else "",
            ).param("tenant", TenantContext.require())
            .param("run", runId)
            .query { rs, _ -> decisionOf(rs) }
            .list()

    private fun decisionOf(rs: java.sql.ResultSet) =
        Decision(
            id = rs.getObject("id", UUID::class.java),
            advanceId = rs.getObject("advance_id", UUID::class.java),
            runId = rs.getObject("payroll_run_id", UUID::class.java),
            runNumber = rs.getString("run_number"),
            decision = rs.getString("decision"),
            reason = rs.getString("reason"),
            status = rs.getString("status"),
            version = rs.getLong("version"),
        )

    private fun release(
        row: Decision,
        actor: UUID,
        cause: String,
    ) {
        jdbc
            .sql(
                "UPDATE salary_advance_decision SET status = 'LIBERADA', released_by = :actor, released_at = :now, " +
                    "updated_at = :now, updated_by = :actor, version = version + 1 " +
                    "WHERE tenant_id = :tenant AND id = :id AND version = :version",
            ).params(
                mapOf(
                    "actor" to actor,
                    "now" to clock.instant().toSqlTimestamp(),
                    "tenant" to TenantContext.require(),
                    "id" to row.id,
                    "version" to row.version,
                ),
            ).update()
        audit.write(
            AuditEvent(
                actor = AuditActor.User(actor),
                action = "salary_advance.release",
                entityType = AdvanceService.ENTITY,
                entityId = row.advanceId,
                after = mapOf("run" to row.runNumber, "decision" to row.decision, "cause" to cause),
            ),
        )
    }

    private fun auditDecision(
        action: String,
        advance: AdvanceService.Locked,
        runNumber: String,
        choice: SalaryAdvanceChoice,
        before: String?,
        actor: UUID,
    ) {
        audit.write(
            AuditEvent(
                actor = AuditActor.User(actor),
                action = action,
                entityType = AdvanceService.ENTITY,
                entityId = advance.id,
                before = before?.let { mapOf("decision" to it) },
                after =
                    mapOf(
                        "advance" to advance.number,
                        "run" to runNumber,
                        "decision" to choice.decision.name,
                        "reason" to choice.reason,
                        "amount" to advance.amount,
                    ),
            ),
        )
    }
}
