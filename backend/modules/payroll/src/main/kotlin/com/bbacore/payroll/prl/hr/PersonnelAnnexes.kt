package com.bbacore.payroll.prl.hr

import java.util.UUID

/**
 * HR-4's personnel annex of a run (`docs/decisions/lists/v338/T-PRL-HR.md`, HR-4 "Design"; RECONCILE.md, contract 1): [freeze] when the
 * run is submitted (UC-PRL-021), [requireUnchanged] before its review and approval (UC-PRL-048, UC-PRL-022). Declared by PRL-0 with a
 * no-op implementation; HR-4 stage 1 implements it ([PersonnelAnnexService], UC-PRL-126, BR-PRL-081) and writes the three calls into the run's services.
 */
internal interface PersonnelAnnexes {
    /**
     * The submission's annex of an `ORDINARIA` run or an `ANTICIPO`, stored as the run's next submission; nothing for another kind. The run
     * is `EN_REVISION` with `submitted_by` set. The caller holds the run's lock (`PayrollRunService.lockRun`): the table's guard takes it
     * too and counts the submissions under it, so a call without it risks a `check_violation` on a concurrent submission.
     */
    fun freeze(runId: UUID)

    /** The annex rebuilt now is the latest one frozen, or `PRL_ANNEX_CHANGED` (`CHANGED`, or `NO_ANNEX` for a run past its draft with none); nothing for another kind of run. */
    fun requireUnchanged(runId: UUID)
}
