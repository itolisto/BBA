package com.bbacore.audit.api

import java.time.LocalDate

/**
 * Counts of the audit log for the boards above (slice 18b; first caller `reporting`, the Panel's "Eventos críticos en el período",
 * UC-REP-008, BR-REP-012). The caller decides who may see a count (`audit.read`); this only counts, in the caller's transaction,
 * bound to its tenant.
 */
interface AuditCounts {
    /** The events of severity `CRITICAL` whose day in `America/Guatemala` lies from [from] to [to], both included. */
    fun critical(
        from: LocalDate,
        to: LocalDate,
    ): Long
}
