package com.bbacore.payroll.api

import java.time.LocalDate
import java.util.UUID

/** What "Por atender" shows of one payroll line: those [userId] may act on ([count]) of all that wait ([waiting]). */
data class PayrollPendingCount(
    val count: Long,
    val waiting: Long,
) {
    /**
     * UC-REP-004's `oldest`: the business date the oldest counted item has waited since, null when nothing is counted. No part of the
     * count's identity, so two counts compare by what they count.
     */
    var oldest: LocalDate? = null
        private set

    fun since(oldest: LocalDate?): PayrollPendingCount = also { it.oldest = oldest }
}

/**
 * UC-REP-004 "Lotes por pagar" (T-PRL-RUN RUN-1, BR-PRL-037, BR-PRL-040): the payment lots `POR_PAGAR` of approved runs and the runs built
 * before lots that wait for their payment. [PayrollPendingCount.count] leaves out the lots of a run [userId] prepared, reviewed, approved,
 * made an input of or decided a held case of (the payer bar). Declared and implemented by `payroll`; a read in the caller's read-only
 * snapshot, no lock, no permission check (the caller shows the line only to a holder of `payroll.pay` and `payroll.read`, BR-REP-008).
 */
interface PayrollLotsToPay {
    fun count(userId: UUID): PayrollPendingCount
}

/**
 * UC-REP-004 "Casos retenidos" (T-PRL-RUN RUN-1, BR-PRL-052, BR-PRL-053): the held cases waiting for the accountant (`CONTABILIDAD`,
 * counted when [mayAnswer], for who neither sent the case nor is a maker of its run) and for Gerencia (`GERENCIA`, counted when
 * [mayRelease], for who is none of the run's makers, its reviewer, the case's marker and the accountant who answered). Declared and
 * implemented by `payroll`; a read in the caller's read-only snapshot, no lock, no permission check.
 */
interface HeldCasesToDecide {
    fun count(
        userId: UUID,
        mayAnswer: Boolean,
        mayRelease: Boolean,
    ): PayrollPendingCount
}
