package com.bbacore.payroll.prl.operator

import com.bbacore.audit.api.ActorDirectory
import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.payroll.prl.MonthlyEntryService
import com.bbacore.payroll.prl.PayrollPeriodKind
import com.bbacore.payroll.prl.PayrollRunService
import com.bbacore.payroll.prl.RunKind
import com.bbacore.payroll.prl.RunStatus
import com.bbacore.platform.api.security.CurrentSession
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/**
 * UC-PRL-091 (T-PRL-RUN RUN-5, read-only half; BR-PRL-062): the preparer saves an employee's card, the record that they read the figures the run
 * computed for that person. Writes the card only: no figure and not the run's version.
 */
@Service
internal class OperatorCardService(
    private val runs: PayrollRunService,
    private val store: OperatorStore,
    private val composition: OperatorComposition,
    private val monthlyEntries: MonthlyEntryService,
    private val audit: AuditWriter,
    private val actors: ActorDirectory,
) {
    /** A saved card and whether it was the first save of the employee in the run (`201`) or a replacement (`200`). */
    internal class Saved(
        val card: OperatorCardResponse,
        val created: Boolean,
    )

    @Transactional
    fun save(
        runId: UUID,
        employeeId: UUID,
        expectedVersion: Long,
        session: CurrentSession,
    ): Saved {
        val (run, _) = runs.lockRun(runId) // the period, then the run; 404 for another company's
        if (run.status != RunStatus.BORRADOR) throw runs.statusInvalid(run) // E3
        runs.versionCheck(run, expectedVersion) // E2
        // E4: an advance, a `Q1` run and every other kind have no card; an employee the run does not pay has none either.
        if (!hasCards(run)) throw runs.notFound()
        val stamp = composition.cardStamp(run, employeeId) ?: throw runs.notFound()
        monthlyEntries.requireCurrent(run) // E6
        val existing = store.card(runId, employeeId)
        val saved =
            if (existing == null) {
                store.insertCard(runId, employeeId, stamp, session.userId)
            } else {
                store.replaceCard(existing, stamp, session.userId)
            }
        // BR-PRL-053: whoever saves a card is a maker of the run, a replaced card's earlier saver included (the rows are never removed).
        store.recordMaker(runId, session.userId, "CARD")
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "payroll_run_card.save",
                entityType = ENTITY,
                entityId = saved.id,
                before = existing?.let { mapOf("stamp" to it.stamp, "savedBy" to it.savedBy.toString()) },
                after = mapOf("runId" to runId.toString(), "employeeId" to employeeId.toString(), "stamp" to stamp),
            ),
        )
        return Saved(response(saved, stamp), created = existing == null)
    }

    private fun response(
        card: CardRow,
        currentStamp: String,
    ): OperatorCardResponse {
        val code = checkNotNull(store.files(listOf(card.employeeId))[card.employeeId]) { "a card's file exists" }.code
        return OperatorCardResponse(
            runId = card.runId,
            employeeId = card.employeeId,
            code = code,
            stamp = card.stamp,
            savedBy = card.savedBy,
            savedByName = actors.namesOf(listOf(card.savedBy))[card.savedBy],
            savedAt = card.savedAt,
            current = card.stamp == currentStamp,
        )
    }

    companion object {
        const val ENTITY = "payroll_run_card"

        /** BR-PRL-062: an `ORDINARIA` run of a closing period (`Q2` or `MES`) has cards; an advance, a `Q1` run and the other kinds none. */
        fun hasCards(run: PayrollRunService.Run): Boolean =
            run.kind == RunKind.ORDINARIA && (run.periodKind == PayrollPeriodKind.Q2 || run.periodKind == PayrollPeriodKind.MES)
    }
}
