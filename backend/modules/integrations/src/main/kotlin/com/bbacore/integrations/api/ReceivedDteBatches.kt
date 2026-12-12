package com.bbacore.integrations.api

import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** One imported batch of received DTEs, as the integrations centre lists it (UC-INT-015). */
data class DteBatchSummary(
    val batchId: UUID,
    val importedAt: Instant,
    val source: String,
    val fileName: String,
    val rowCount: Int,
    val dateFrom: LocalDate?,
    val dateTo: LocalDate?,
)

/**
 * The latest batches of received DTEs (slice 23c, UC-INT-015). A plain read in the caller's transaction; no permission check: the
 * caller shows it only to a holder of `dte_import.read` (BR-INT-011).
 */
interface ReceivedDteBatches {
    /** The [limit] newest batches, newest import first then the id, through `dte_import_batch_created_idx`. */
    fun latest(limit: Int): List<DteBatchSummary>
}
