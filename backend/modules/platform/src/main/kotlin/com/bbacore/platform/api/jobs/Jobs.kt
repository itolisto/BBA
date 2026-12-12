package com.bbacore.platform.api.jobs

import java.time.Instant
import java.util.UUID

/**
 * Background jobs (ADR-0026, `API_CONVENTIONS.md` section 9). A use case that can outlast a request enqueues a job in its own transaction
 * and answers `202` with `Location: /api/v1/jobs/{id}`; a worker runs the [JobHandler] of the job's type after the commit.
 */
interface Jobs {
    /**
     * Inserts a `QUEUED` job of [type] for the bound tenant, in the caller's transaction (it needs one), and hands it to the worker after
     * the commit. Answers the job's id.
     */
    fun enqueue(
        type: String,
        createdBy: UUID,
    ): UUID

    /** The job of [id] if the bound tenant's and made by [createdBy]; any other id is null (the poll answers `404`). */
    fun find(
        id: UUID,
        createdBy: UUID,
    ): JobView?

    /**
     * Runs, in the calling thread, every job of [tenant] that is `QUEUED` or `RUNNING` with an expired lease, one at a time, until none is
     * left. The recovery pass and the tests call it; the worker does after a commit. Answers how many ran.
     */
    fun runPending(tenant: UUID): Int

    /** Hands [tenant]'s pending jobs to the worker threads and answers at once (the recovery pass: a long job never holds its caller). */
    fun runPendingAsync(tenant: UUID)
}

/** Thrown by [JobContext.progress] when this worker's lease was lost: another attempt owns the job, so this one stops and writes nothing. */
class JobLeaseLostException : RuntimeException("the job's lease was lost")

/** What the poll answers (API_CONVENTIONS.md section 9). */
data class JobView(
    val id: UUID,
    val type: String,
    val status: String,
    val progressDone: Long,
    val progressTotal: Long,
    val result: Map<String, Any?>?,
    val errorCode: String?,
    val errorParams: Map<String, Any?>?,
    val createdAt: Instant,
    val finishedAt: Instant?,
)

/** The worker's view of the job a handler runs. */
interface JobContext {
    val tenant: UUID
    val jobId: UUID
    val createdBy: UUID

    /** Which run this is: 1 the first time, more after a crash. */
    val attempt: Int

    /** Reports progress and renews the lease; call it as often as work advances. */
    fun progress(
        done: Long,
        total: Long,
    )
}

/**
 * Runs the jobs of one [type]. It runs outside any transaction (it opens its own through `TenantTransaction`), may be run twice for one
 * job after a crash, so it must be safe to repeat. It answers the job's `result`, or throws an `ApiException`, which is stored as the
 * job's error; any other exception is stored as `INTERNAL_ERROR`.
 */
interface JobHandler {
    val type: String

    fun run(context: JobContext): Map<String, Any?>
}
