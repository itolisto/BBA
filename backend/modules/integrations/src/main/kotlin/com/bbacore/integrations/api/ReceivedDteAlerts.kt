package com.bbacore.integrations.api

import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** A batch of received DTEs with rows whose alert is set, and how many (UC-INT-003's `counts.alert` of that batch). */
data class DteBatchAlerts(
    val batchId: UUID,
    val importedAt: Instant,
    val dateFrom: LocalDate?,
    val dateTo: LocalDate?,
    val alerts: Int,
)

/**
 * The batches with alerts among those imported on or after [since] (the window, today in Guatemala less
 * [ReceivedDteAlerts.WINDOW_DAYS]); a batch imported before it is not read, and the caller links to the import list for those.
 */
data class DteAlertWindow(
    val since: LocalDate,
    val batches: List<DteBatchAlerts>,
)

/**
 * The received DTE rows with an alert, by batch (slice 11a-2: the home page's "Por atender", UC-REP-004, and the control centre,
 * UC-REP-006; `UseCase-INT.md`, "The alerts of every batch"). In the caller's transaction; no permission check: the caller asks only
 * for a holder of the codes that show the alerts (BR-REP-008).
 */
interface ReceivedDteAlerts {
    /**
     * Every batch imported in the window (on or after today in Guatemala less [WINDOW_DAYS], by the application's clock; user,
     * 2026-11-30) with at least one row whose `alert` is set by UC-INT-003's analysis (BR-INT-004), newest import first (then the
     * id), each with its count, equal to the batch page's `counts.alert`. The analysis runs once over the candidate rows of those
     * batches: those `PENDIENTE`, those `REGISTRADA` whose DTE SAT shows annulled, and those `REGISTRADA` whose invoice was voided; a
     * discarded row, and a recorded one whose invoice is live and whose DTE is valid, carry no alert. A batch with none is left out;
     * the caller cuts the list.
     */
    fun byBatch(): DteAlertWindow

    companion object {
        /** The days of the window: a batch imported more than this many days before today is not read (user, 2026-11-30). */
        const val WINDOW_DAYS = 90L
    }
}
