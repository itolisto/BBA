package com.bbacore.platform.jobs

import com.bbacore.kernel.UuidV7
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.jobs.JobContext
import com.bbacore.platform.api.jobs.JobHandler
import com.bbacore.platform.api.jobs.JobLeaseLostException
import com.bbacore.platform.api.jobs.JobView
import com.bbacore.platform.api.jobs.Jobs
import com.bbacore.platform.api.persistence.instant
import com.bbacore.platform.api.persistence.instantOrNull
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.tenant.TenantTransaction
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager
import tools.jackson.core.type.TypeReference
import tools.jackson.databind.json.JsonMapper
import java.time.Clock
import java.time.Duration
import java.util.UUID
import java.util.concurrent.Executors

/**
 * [Jobs] on the `job` table (ADR-0026). The claim is a conditional update that takes a `QUEUED` job or a `RUNNING` one whose lease ran
 * out, counts the attempt and sets the lease; the end state is written only for that attempt, so a worker that lost its lease writes
 * nothing. After a commit the job goes to a small pool of threads when [kick] is on (off in tests, which call `runPending`).
 */
@Component
internal class JobRunner(
    private val jdbc: JdbcClient,
    private val tenantTransaction: TenantTransaction,
    private val json: JsonMapper,
    private val clock: Clock,
    handlers: List<JobHandler>,
    @param:Value("\${bba.jobs.kick:true}") private val kick: Boolean,
) : Jobs {
    private val log = LoggerFactory.getLogger(JobRunner::class.java)
    private val handlers: Map<String, JobHandler> = handlers.associateBy { it.type }
    private val pool =
        Executors.newFixedThreadPool(2) { task ->
            Thread(task, "job-worker").also { it.isDaemon = true }
        }

    @Transactional(propagation = Propagation.MANDATORY)
    override fun enqueue(
        type: String,
        createdBy: UUID,
    ): UUID {
        val tenant = TenantContext.require()
        val now = clock.instant()
        val id = UuidV7.generate(now)
        jdbc
            .sql(
                "INSERT INTO job (id, tenant_id, type, created_by, created_at, updated_at) " +
                    "VALUES (:id, :tenant, :type, :by, :now, :now)",
            ).param("id", id)
            .param("tenant", tenant)
            .param("type", type)
            .param("by", createdBy)
            .param("now", now.toSqlTimestamp())
            .update()
        if (kick) {
            TransactionSynchronizationManager.registerSynchronization(
                object : TransactionSynchronization {
                    override fun afterCommit() {
                        pool.execute {
                            runCatching { runPending(tenant) }.onFailure { log.warn("A job run failed: {}", it.javaClass.simpleName) }
                        }
                    }
                },
            )
        }
        return id
    }

    @Transactional(readOnly = true)
    override fun find(
        id: UUID,
        createdBy: UUID,
    ): JobView? =
        jdbc
            .sql(
                "SELECT id, type, status, progress_done, progress_total, result::text AS result, error_code, " +
                    "error_params::text AS error_params, created_at, finished_at FROM job " +
                    "WHERE tenant_id = :tenant AND id = :id AND created_by = :by",
            ).param("tenant", TenantContext.require())
            .param("id", id)
            .param("by", createdBy)
            .query { rs, _ ->
                JobView(
                    id = rs.getObject("id", UUID::class.java),
                    type = rs.getString("type"),
                    status = rs.getString("status"),
                    progressDone = rs.getLong("progress_done"),
                    progressTotal = rs.getLong("progress_total"),
                    result = rs.getString("result")?.let { read(it) },
                    errorCode = rs.getString("error_code"),
                    errorParams = rs.getString("error_params")?.let { read(it) },
                    createdAt = rs.instant("created_at"),
                    finishedAt = rs.instantOrNull("finished_at"),
                )
            }.optional()
            .orElse(null)

    override fun runPendingAsync(tenant: UUID) {
        pool.execute {
            runCatching { runPending(tenant) }.onFailure { log.warn("A job run failed: {}", it.javaClass.simpleName) }
        }
    }

    override fun runPending(tenant: UUID): Int {
        var ran = 0
        while (true) {
            val claimed = tenantTransaction.execute(tenant) { claim(tenant) } ?: return ran
            execute(tenant, claimed)
            ran++
        }
    }

    private class Claimed(
        val id: UUID,
        val type: String,
        val createdBy: UUID,
        val attempt: Int,
    )

    private fun claim(tenant: UUID): Claimed? {
        val now = clock.instant()
        val row =
            jdbc
                .sql(
                    "SELECT id, type, created_by, attempts FROM job WHERE tenant_id = :tenant " +
                        "AND (status = 'QUEUED' OR (status = 'RUNNING' AND claimed_until < :now)) " +
                        "ORDER BY created_at, id LIMIT 1 FOR UPDATE SKIP LOCKED",
                ).param("tenant", tenant)
                .param("now", now.toSqlTimestamp())
                .query { rs, _ ->
                    Claimed(
                        rs.getObject("id", UUID::class.java),
                        rs.getString("type"),
                        rs.getObject("created_by", UUID::class.java),
                        rs.getInt("attempts") + 1,
                    )
                }.optional()
                .orElse(null) ?: return null
        jdbc
            .sql(
                "UPDATE job SET status = 'RUNNING', attempts = :attempt, claimed_until = :until, updated_at = :now, " +
                    "version = version + 1 WHERE tenant_id = :tenant AND id = :id",
            ).param("attempt", row.attempt)
            .param("until", now.plus(LEASE).toSqlTimestamp())
            .param("now", now.toSqlTimestamp())
            .param("tenant", tenant)
            .param("id", row.id)
            .update()
        return row
    }

    private fun execute(
        tenant: UUID,
        claimed: Claimed,
    ) {
        val context =
            object : JobContext {
                override val tenant = tenant
                override val jobId = claimed.id
                override val createdBy = claimed.createdBy
                override val attempt = claimed.attempt

                override fun progress(
                    done: Long,
                    total: Long,
                ) {
                    val renewed = tenantTransaction.execute(tenant) { renew(tenant, claimed, done, total) }
                    if (renewed == 0) throw JobLeaseLostException()
                }
            }
        try {
            val handler = handlers[claimed.type] ?: throw ApiException(GenericErrorCode.INTERNAL_ERROR, mapOf("jobType" to claimed.type))
            val result = handler.run(context)
            tenantTransaction.execute(tenant) { finish(tenant, claimed, result, null, null) }
        } catch (_: JobLeaseLostException) {
            // Another attempt owns the job now: this one writes nothing (the end state is fenced by the attempt anyway).
            log.warn("Job {} lost its lease at attempt {}", claimed.id, claimed.attempt)
        } catch (failure: ApiException) {
            tenantTransaction.execute(tenant) { finish(tenant, claimed, null, failure.errorCode.code, failure.params) }
        } catch (failure: Exception) {
            log.warn("Job {} of type {} failed: {}", claimed.id, claimed.type, failure.javaClass.simpleName)
            tenantTransaction.execute(tenant) { finish(tenant, claimed, null, GenericErrorCode.INTERNAL_ERROR.code, emptyMap()) }
        }
    }

    private fun renew(
        tenant: UUID,
        claimed: Claimed,
        done: Long,
        total: Long,
    ): Int {
        val now = clock.instant()
        return jdbc
            .sql(
                "UPDATE job SET progress_done = :done, progress_total = :total, claimed_until = :until, updated_at = :now, " +
                    "version = version + 1 WHERE tenant_id = :tenant AND id = :id AND status = 'RUNNING' AND attempts = :attempt",
            ).param("done", done)
            .param("total", total)
            .param("until", now.plus(LEASE).toSqlTimestamp())
            .param("now", now.toSqlTimestamp())
            .param("tenant", tenant)
            .param("id", claimed.id)
            .param("attempt", claimed.attempt)
            .update()
    }

    private fun finish(
        tenant: UUID,
        claimed: Claimed,
        result: Map<String, Any?>?,
        errorCode: String?,
        errorParams: Map<String, Any?>?,
    ) {
        val now = clock.instant()
        jdbc
            .sql(
                "UPDATE job SET status = :status, result = CAST(:result AS jsonb), error_code = :code, " +
                    "error_params = CAST(:params AS jsonb), claimed_until = NULL, finished_at = :now, updated_at = :now, " +
                    "version = version + 1 " +
                    "WHERE tenant_id = :tenant AND id = :id AND status = 'RUNNING' AND attempts = :attempt",
            ).param("status", if (errorCode == null) "SUCCEEDED" else "FAILED")
            .param("result", result?.let { json.writeValueAsString(it) })
            .param("code", errorCode)
            .param("params", errorCode?.let { json.writeValueAsString(errorParams ?: emptyMap<String, Any?>()) })
            .param("now", now.toSqlTimestamp())
            .param("tenant", tenant)
            .param("id", claimed.id)
            .param("attempt", claimed.attempt)
            .update()
    }

    private fun read(text: String): Map<String, Any?> = json.readValue(text, MAP)

    private companion object {
        /** How long a worker holds a job without reporting progress before another may take it. */
        val LEASE: Duration = Duration.ofMinutes(10)
        val MAP = object : TypeReference<Map<String, Any?>>() {}
    }
}
