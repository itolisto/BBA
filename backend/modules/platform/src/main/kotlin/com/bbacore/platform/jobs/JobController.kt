package com.bbacore.platform.jobs

import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.jobs.JobView
import com.bbacore.platform.api.jobs.Jobs
import com.bbacore.platform.api.security.AuthenticatedOnly
import com.bbacore.platform.api.security.CurrentSession
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.time.Instant
import java.util.UUID

/** `API_CONVENTIONS.md` section 9: the job's state, as its poll answers it. */
internal data class JobResponse(
    val id: UUID,
    val type: String,
    val status: String,
    val progress: JobProgress,
    val result: Map<String, Any?>?,
    val error: JobError?,
    val createdAt: Instant,
    val finishedAt: Instant?,
)

internal data class JobProgress(
    val done: Long,
    val total: Long,
)

internal data class JobError(
    val code: String,
    val params: Map<String, Any?>,
)

/**
 * UC-ORG-008: follow a job (the poll). Only the job's creator reads it; any other id is a `404`. Written under ORG until a platform
 * use-case file exists.
 */
@RestController
@RequestMapping("/api/v1")
@Tag(name = "ORG")
internal class JobController(
    private val jobs: Jobs,
) {
    @AuthenticatedOnly
    @GetMapping("/jobs/{id}")
    @Operation(operationId = "getJob", summary = "UC-ORG-008: Follow a background job")
    fun get(
        @PathVariable id: UUID,
        @Parameter(hidden = true) session: CurrentSession,
    ): JobResponse = respond(jobs.find(id, session.userId) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND))

    private fun respond(job: JobView) =
        JobResponse(
            id = job.id,
            type = job.type,
            status = job.status,
            progress = JobProgress(job.progressDone, job.progressTotal),
            result = job.result,
            error = job.errorCode?.let { JobError(it, job.errorParams ?: emptyMap()) },
            createdAt = job.createdAt,
            finishedAt = job.finishedAt,
        )
}
