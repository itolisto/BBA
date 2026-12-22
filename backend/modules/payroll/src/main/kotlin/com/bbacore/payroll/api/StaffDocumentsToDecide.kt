package com.bbacore.payroll.api

import java.time.LocalDate
import java.util.UUID

/**
 * UC-REP-004 "Cambios de pago por aprobar" (T-PRL P3, BR-PRL-047): the staff documents `PENDIENTE` that a person may decide. A
 * document has no approval round, so the dashboard counts it here with the engine's pay-change rounds. Declared and implemented by
 * `payroll`; read in the caller's read-only snapshot, no lock, no permission check (the caller shows the line only to a holder of
 * `payroll_change.approve` and `payroll.read`, BR-REP-008).
 */
interface StaffDocumentsToDecide {
    /** The pending documents in all ([waiting]) and those [userId] did not record ([count]). */
    fun count(userId: UUID): StaffDocumentsCount
}

data class StaffDocumentsCount(
    val count: Long,
    val waiting: Long,
) {
    /** UC-REP-004's `oldest`: the business date the oldest counted document was recorded on; no part of the count's identity. */
    var oldest: LocalDate? = null
        private set

    fun since(oldest: LocalDate?): StaffDocumentsCount = also { it.oldest = oldest }
}
