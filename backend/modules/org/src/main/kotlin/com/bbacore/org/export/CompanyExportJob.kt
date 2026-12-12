package com.bbacore.org.export

import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.export.CompanyExporter
import com.bbacore.platform.api.files.FileStorage
import com.bbacore.platform.api.jobs.JobContext
import com.bbacore.platform.api.jobs.JobHandler
import com.bbacore.platform.api.jobs.JobLeaseLostException
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.tenant.TenantTransaction
import org.slf4j.LoggerFactory
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.time.Clock
import java.util.HexFormat
import java.util.UUID

/**
 * The job of UC-ORG-005 (ADR-0026): the engine writes the ZIP to a temporary file, the file store takes it, and the export row
 * becomes `READY` with the file, its size, its SHA-256 and the counts. A failure marks the row `FAILED` (which frees the company for a
 * new request) and is stored as the job's error. Run twice after a crash, it lets go of what the first run wrote and starts over on the
 * same row; a worker that lost its lease stops and writes nothing (`JobLeaseLostException`), and a file whose row did not become
 * `READY` is released.
 */
@Component
internal class CompanyExportJob(
    private val exporter: CompanyExporter,
    private val storage: FileStorage,
    private val tenantTransaction: TenantTransaction,
    private val jdbc: JdbcClient,
    private val clock: Clock,
) : JobHandler {
    private val log = LoggerFactory.getLogger(CompanyExportJob::class.java)
    override val type = CompanyExportService.JOB_TYPE

    private class Target(
        val id: UUID,
        val status: String,
    )

    override fun run(context: JobContext): Map<String, Any?> {
        val tenant = context.tenant
        val target =
            tenantTransaction.execute(tenant) {
                jdbc
                    .sql("SELECT id, status FROM company_export WHERE tenant_id = :tenant AND job_id = :job")
                    .param("tenant", tenant)
                    .param("job", context.jobId)
                    .query { rs, _ -> Target(rs.getObject("id", UUID::class.java), rs.getString("status")) }
                    .optional()
                    .orElse(null)
            } ?: throw ApiException(GenericErrorCode.INTERNAL_ERROR, mapOf("job" to "no export row"))
        if (target.status == "READY") return mapOf("exportId" to target.id.toString())
        // A row that is not PENDING (failed by an earlier attempt, say) has nobody waiting for a file.
        if (target.status != "PENDING") throw ApiException(GenericErrorCode.INTERNAL_ERROR, mapOf("job" to "export is ${target.status}"))
        var temporary: Path? = null
        var tablesDone = 0L
        var tablesTotal = 0L
        try {
            // What an earlier attempt of this job wrote before it died: no one names it, so let it go before writing the next. The
            // export row is locked and still PENDING, so a newer attempt's finished file is never the one released.
            val stillPending =
                tenantTransaction.execute(tenant) {
                    val pending =
                        jdbc
                            .sql("SELECT 1 FROM company_export WHERE tenant_id = :tenant AND id = :id AND status = 'PENDING' FOR UPDATE")
                            .param("tenant", tenant)
                            .param("id", target.id)
                            .query(Int::class.java)
                            .optional()
                            .isPresent
                    if (pending) storage.releaseOwned(PURPOSE, target.id)
                    pending
                }
            if (!stillPending) throw JobLeaseLostException()
            temporary = Files.createTempFile("company-export-", ".zip")
            val summary =
                exporter.write(tenant, temporary, { done, total ->
                    tablesDone = done
                    tablesTotal = total
                    context.progress(done, total)
                })
            // The lease is renewed before the long steps that report nothing: the digest and the upload.
            context.progress(tablesDone, tablesTotal)
            val size = Files.size(temporary)
            val sha = sha256(temporary)
            context.progress(tablesDone, tablesTotal)
            val file = storage.put(tenant, PURPOSE, target.id, context.createdBy, PART, FileStorage.ZIP, temporary)
            val now = clock.instant()
            val ready =
                tenantTransaction.execute(tenant) {
                    jdbc
                        .sql(
                            "UPDATE company_export SET status = 'READY', file_id = :file, sha256 = :sha, size_bytes = :size, " +
                                "table_count = :tables, row_count = :rows, expires_at = :expires, updated_at = :now, " +
                                "version = version + 1 WHERE tenant_id = :tenant AND id = :id AND status = 'PENDING'",
                        ).param("file", file.id)
                        .param("sha", sha)
                        .param("size", size)
                        .param("tables", summary.tables)
                        .param("rows", summary.rows)
                        .param("expires", now.plus(CompanyExportService.KEEP).toSqlTimestamp())
                        .param("now", now.toSqlTimestamp())
                        .param("tenant", tenant)
                        .param("id", target.id)
                        .update()
                }
            if (ready == 0) {
                // The row is no longer PENDING (another attempt finished it): this file is nobody's, so let it go.
                tenantTransaction.execute(tenant) { storage.release(listOf(file.id)) }
                throw JobLeaseLostException()
            }
            return mapOf("exportId" to target.id.toString(), "tables" to summary.tables, "rows" to summary.rows, "sizeBytes" to size)
        } catch (lost: JobLeaseLostException) {
            // Another attempt owns the job: it decides what the row says.
            throw lost
        } catch (failure: Exception) {
            log.warn("The company export {} failed: {}", target.id, failure.javaClass.simpleName)
            // Only the attempt that still holds the lease says the export failed (progress throws when it does not).
            context.progress(tablesDone, tablesTotal)
            tenantTransaction.execute(tenant) {
                jdbc
                    .sql(
                        "UPDATE company_export SET status = 'FAILED', updated_at = :now, version = version + 1 " +
                            "WHERE tenant_id = :tenant AND id = :id AND status = 'PENDING'",
                    ).param("now", clock.instant().toSqlTimestamp())
                    .param("tenant", tenant)
                    .param("id", target.id)
                    .update()
            }
            throw failure
        } finally {
            temporary?.let { Files.deleteIfExists(it) }
        }
    }

    private fun sha256(path: Path): String {
        val digest = MessageDigest.getInstance("SHA-256")
        Files.newInputStream(path).use { input ->
            val buffer = ByteArray(BUFFER)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return HexFormat.of().formatHex(digest.digest())
    }

    private companion object {
        const val PURPOSE = "company-export"
        const val PART = "export"
        const val BUFFER = 64 * 1024
    }
}
