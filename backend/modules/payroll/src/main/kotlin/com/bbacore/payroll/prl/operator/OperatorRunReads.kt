package com.bbacore.payroll.prl.operator

import com.bbacore.audit.api.ActorDirectory
import com.bbacore.payroll.prl.PayrollRunService
import com.bbacore.payroll.prl.RunStatus
import org.springframework.stereotype.Component
import java.util.UUID

/**
 * UC-PRL-019 (T-PRL-RUN RUN-5, read-only half): what the run's own response says about the cards (UC-PRL-091) and the latest operator report
 * (UC-PRL-092), read from their stores with the stamps computed now. Writes nothing and takes no lock; it is a [Component] apart from the
 * services so that the run's service can read it without depending on the services that depend on it.
 */
@Component
internal class OperatorRunReads(
    private val store: OperatorStore,
    private val composition: OperatorComposition,
    private val actors: ActorDirectory,
) {
    /**
     * The saved card of each employee that has one, by labour file id; null for a run with no cards. `current` is computed only while the run is a
     * draft: once it has left, the monthly entries are frozen and the review compares the figures.
     */
    fun cards(run: PayrollRunService.Run): Map<UUID, RunEmployeeCard>? {
        if (!OperatorCardService.hasCards(run)) return null
        val saved = store.cards(run.id)
        if (saved.isEmpty()) return emptyMap()
        val stamps = if (run.status == RunStatus.BORRADOR) composition.cardStamps(run) else emptyMap()
        val names = actors.namesOf(saved.map { it.savedBy })
        return saved.associate {
            it.employeeId to
                RunEmployeeCard(
                    savedBy = it.savedBy,
                    savedByName = names[it.savedBy],
                    savedAt = it.savedAt,
                    current = if (run.status == RunStatus.BORRADOR) it.stamp == stamps[it.employeeId] else null,
                )
        }
    }

    /** The run's latest report, or null when none was generated. */
    fun latestReport(run: PayrollRunService.Run): RunOperatorReport? {
        val row = store.latestReport(run.id) ?: return null
        val names = actors.namesOf(listOfNotNull(row.generatedBy, row.checkedBy))
        return RunOperatorReport(
            id = row.id,
            number = row.number,
            revision = row.revision,
            generatedBy = row.generatedBy,
            generatedByName = names[row.generatedBy],
            generatedAt = row.generatedAt,
            checkedBy = row.checkedBy,
            checkedByName = row.checkedBy?.let(names::get),
            checkedAt = row.checkedAt,
            current = if (run.status == RunStatus.BORRADOR) row.stamp == composition.reportStamp(run) else null,
        )
    }
}
