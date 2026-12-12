package com.bbacore.org.export

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditSeverity
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.UuidV7
import com.bbacore.org.org.OrgErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.files.FileStorage
import com.bbacore.platform.api.jobs.Jobs
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.ListResponse
import com.bbacore.platform.api.persistence.instant
import com.bbacore.platform.api.persistence.instantOrNull
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.dao.DuplicateKeyException
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.UUID

/** One export as the list and the request answer it (UC-ORG-005, UC-ORG-006). */
internal data class CompanyExportResponse(
    val id: UUID,
    val jobId: UUID,
    val status: String,
    val requestedBy: UUID,
    val createdAt: Instant,
    val expiresAt: Instant?,
    val sizeBytes: Long?,
    val tableCount: Int?,
    val rowCount: Long?,
    val sha256: String?,
    val downloadedCount: Int,
    val progressDone: Long,
    val progressTotal: Long,
)

/** UC-ORG-007: the presigned link to the file. */
internal data class CompanyExportDownload(
    val url: String,
    val expiresAt: Instant,
)

/**
 * UC-ORG-005..007 and BR-ORG-004, BR-ORG-005 (ADR-0026): asking for the company's data, the list, the download and the seven days.
 * The file itself is built by [CompanyExportJob]; this class never reads company data.
 */
@Service
internal class CompanyExportService(
    private val jdbc: JdbcClient,
    private val jobs: Jobs,
    private val audit: AuditWriter,
    private val storage: FileStorage,
    private val clock: Clock,
) {
    /** UC-ORG-005: records the request and its job; the job runs after the commit. */
    @Transactional
    fun request(session: CurrentSession): CompanyExportResponse {
        val tenant = TenantContext.require()
        val running =
            jdbc
                .sql("SELECT 1 FROM company_export WHERE tenant_id = :tenant AND status = 'PENDING'")
                .param("tenant", tenant)
                .query { _, _ -> 1 }
                .list()
        if (running.isNotEmpty()) throw ApiException(OrgErrorCode.ORG_EXPORT_RUNNING) // E2
        val now = clock.instant()
        val id = UuidV7.generate(now)
        val jobId = jobs.enqueue(JOB_TYPE, session.userId)
        try {
            jdbc
                .sql(
                    "INSERT INTO company_export (id, tenant_id, job_id, requested_by, created_at, updated_at) " +
                        "VALUES (:id, :tenant, :job, :by, :now, :now)",
                ).param("id", id)
                .param("tenant", tenant)
                .param("job", jobId)
                .param("by", session.userId)
                .param("now", now.toSqlTimestamp())
                .update()
        } catch (_: DuplicateKeyException) {
            // The partial unique index under a race: another request for the same company got there first.
            throw ApiException(OrgErrorCode.ORG_EXPORT_RUNNING) // E2
        }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "company_export.request",
                entityType = ENTITY,
                entityId = id,
                after = mapOf("jobId" to jobId.toString()),
                severity = AuditSeverity.CRITICAL,
            ),
        )
        return find(id)
    }

    /** UC-ORG-006: the company's exports, newest first. */
    @Transactional(readOnly = true)
    fun list(request: ListRequest): ListResponse<CompanyExportResponse> {
        val direction = if (request.sort.firstOrNull()?.descending == false) "ASC" else "DESC"
        val fetched =
            jdbc
                .sql(
                    "$SELECT WHERE e.tenant_id = :tenant ORDER BY e.created_at $direction, e.id $direction LIMIT :limit OFFSET :offset",
                ).param("tenant", TenantContext.require())
                .param("limit", request.size + 1)
                .param("offset", request.offset)
                .query { rs, _ -> response(rs) }
                .list()
        return ListResponse.ofFetched(fetched, request.size)
    }

    /** UC-ORG-007: a link to the ZIP of a ready export, valid for 15 minutes. */
    @Transactional
    fun download(
        id: UUID,
        session: CurrentSession,
    ): CompanyExportDownload {
        val export =
            jdbc
                .sql(
                    "SELECT status, file_id, expires_at, downloaded_count, version FROM company_export " +
                        "WHERE tenant_id = :tenant AND id = :id FOR UPDATE",
                ).param("tenant", TenantContext.require())
                .param("id", id)
                .query { rs, _ ->
                    Held(
                        rs.getString("status"),
                        rs.getObject("file_id", UUID::class.java),
                        rs.instantOrNull("expires_at"),
                        rs.getInt("downloaded_count"),
                        rs.getLong("version"),
                    )
                }.optional()
                .orElseThrow { ApiException(GenericErrorCode.RESOURCE_NOT_FOUND) } // E1
        if (export.status == "EXPIRED" || (export.status == "READY" && !clock.instant().isBefore(checkNotNull(export.expiresAt)))) {
            throw ApiException(OrgErrorCode.ORG_EXPORT_EXPIRED) // E3
        }
        if (export.status != "READY") throw ApiException(OrgErrorCode.ORG_EXPORT_NOT_READY) // E4
        val link =
            storage.downloadLinks(listOf(checkNotNull(export.fileId))).values.singleOrNull()
                ?: throw ApiException(OrgErrorCode.ORG_EXPORT_EXPIRED)
        jdbc
            .sql(
                "UPDATE company_export SET downloaded_count = downloaded_count + 1, updated_at = :now, version = version + 1 " +
                    "WHERE tenant_id = :tenant AND id = :id",
            ).param("now", clock.instant().toSqlTimestamp())
            .param("tenant", TenantContext.require())
            .param("id", id)
            .update()
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "company_export.download",
                entityType = ENTITY,
                entityId = id,
                after = mapOf("downloadedCount" to export.downloaded + 1),
                severity = AuditSeverity.CRITICAL,
            ),
        )
        return CompanyExportDownload(link.url, link.expiresAt)
    }

    /**
     * BR-ORG-005: every ready export of the bound company past its seven days becomes `EXPIRED` and lets go of its file, which the
     * nightly purge then deletes. Called inside a company's transaction by the recovery pass. Answers how many expired.
     */
    fun expireDue(): Int {
        val tenant = TenantContext.require()
        // The backstop of the job's own failure mark: an export still PENDING whose job failed (the handler died before it could say
        // so) is FAILED here, so the company is never left unable to ask for another.
        jdbc
            .sql(
                "UPDATE company_export e SET status = 'FAILED', updated_at = :now, version = e.version + 1 " +
                    "WHERE e.tenant_id = :tenant AND e.status = 'PENDING' AND EXISTS (" +
                    "SELECT 1 FROM job j WHERE j.tenant_id = e.tenant_id AND j.id = e.job_id AND j.status = 'FAILED')",
            ).param("now", clock.instant().toSqlTimestamp())
            .param("tenant", tenant)
            .update()
        val due =
            jdbc
                .sql(
                    "SELECT id, file_id, version FROM company_export WHERE tenant_id = :tenant AND status = 'READY' " +
                        "AND expires_at <= :now ORDER BY expires_at, id FOR UPDATE",
                ).param("tenant", tenant)
                .param("now", clock.instant().toSqlTimestamp())
                .query {
                    rs,
                    _,
                    ->
                    Triple(rs.getObject("id", UUID::class.java), rs.getObject("file_id", UUID::class.java), rs.getLong("version"))
                }.list()
        due.forEach { (id, fileId, version) ->
            storage.release(listOf(fileId))
            jdbc
                .sql(
                    "UPDATE company_export SET status = 'EXPIRED', file_id = NULL, updated_at = :now, version = :next " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version",
                ).param("now", clock.instant().toSqlTimestamp())
                .param("next", version + 1)
                .param("tenant", tenant)
                .param("id", id)
                .param("version", version)
                .update()
        }
        return due.size
    }

    private fun find(id: UUID): CompanyExportResponse =
        jdbc
            .sql("$SELECT WHERE e.tenant_id = :tenant AND e.id = :id")
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> response(rs) }
            .single()

    private fun response(rs: java.sql.ResultSet) =
        CompanyExportResponse(
            id = rs.getObject("id", UUID::class.java),
            jobId = rs.getObject("job_id", UUID::class.java),
            status = rs.getString("status"),
            requestedBy = rs.getObject("requested_by", UUID::class.java),
            createdAt = rs.instant("created_at"),
            expiresAt = rs.instantOrNull("expires_at"),
            sizeBytes = rs.getLong("size_bytes").takeUnless { rs.wasNull() },
            tableCount = rs.getInt("table_count").takeUnless { rs.wasNull() },
            rowCount = rs.getLong("row_count").takeUnless { rs.wasNull() },
            sha256 = rs.getString("sha256"),
            downloadedCount = rs.getInt("downloaded_count"),
            progressDone = rs.getLong("progress_done"),
            progressTotal = rs.getLong("progress_total"),
        )

    private class Held(
        val status: String,
        val fileId: UUID?,
        val expiresAt: Instant?,
        val downloaded: Int,
        val version: Long,
    )

    companion object {
        const val JOB_TYPE = "COMPANY_EXPORT"
        const val ENTITY = "company_export"

        /** How long a ready export's file is kept (BR-ORG-005). */
        val KEEP: Duration = Duration.ofDays(7)

        private const val SELECT =
            "SELECT e.id, e.job_id, e.status, e.requested_by, e.created_at, e.expires_at, e.size_bytes, e.table_count, e.row_count, " +
                "e.sha256, e.downloaded_count, j.progress_done, j.progress_total FROM company_export e " +
                "JOIN job j ON j.tenant_id = e.tenant_id AND j.id = e.job_id"
    }
}
