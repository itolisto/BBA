package com.bbacore.payroll.prl.hr

import org.springframework.stereotype.Component
import java.util.UUID

/**
 * HR-4's personnel annex of a run (`docs/decisions/lists/v338/T-PRL-HR.md`, HR-4 "Design"; RECONCILE.md, contract 1): [freeze] when the
 * run is submitted (UC-PRL-021), [requireUnchanged] before its review and approval (UC-PRL-048, UC-PRL-022). Declared by PRL-0 with a
 * no-op implementation ([NoPersonnelAnnexes]); HR-4 replaces it and writes the calls into the run's services.
 */
internal interface PersonnelAnnexes {
    fun freeze(runId: UUID)

    fun requireUnchanged(runId: UUID)
}

/** PRL-0's placeholder: freezes nothing and finds nothing changed. */
@Component
internal class NoPersonnelAnnexes : PersonnelAnnexes {
    override fun freeze(runId: UUID) = Unit

    override fun requireUnchanged(runId: UUID) = Unit
}
