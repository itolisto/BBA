package com.bbacore.platform.files

import com.bbacore.kernel.UuidV7
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.files.DeclaredPart
import com.bbacore.platform.api.files.DownloadLink
import com.bbacore.platform.api.files.FilePolicy
import com.bbacore.platform.api.files.FileStorage
import com.bbacore.platform.api.files.PreparedUpload
import com.bbacore.platform.api.files.StoredFile
import com.bbacore.platform.api.files.UploadTarget
import com.bbacore.platform.api.persistence.instant
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.tenant.TenantTransaction
import org.slf4j.LoggerFactory
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import software.amazon.awssdk.core.exception.SdkException
import software.amazon.awssdk.core.sync.RequestBody
import software.amazon.awssdk.services.s3.S3Client
import software.amazon.awssdk.services.s3.model.NoSuchKeyException
import software.amazon.awssdk.services.s3.model.S3Exception
import software.amazon.awssdk.services.s3.presigner.S3Presigner
import java.nio.file.Files
import java.nio.file.Path
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime
import java.util.UUID

/**
 * [FileStorage] on S3 (ADR-0019). The register's rows come and go in the caller's transaction; the objects are written by the
 * client through the presigned `PUT`, read back here at the confirm, and deleted at a refused confirm or by the purge.
 *
 * Two clocks: the application's ([clock], moved by the tests) decides the rows' expiry; the presigner signs with the real time,
 * because the store checks a signature against it ([realClock]).
 */
@Component
internal class S3FileStorage(
    private val jdbc: JdbcClient,
    private val s3: S3Client,
    private val presigner: S3Presigner,
    private val bucket: StorageBucket,
    private val clock: Clock,
    private val tenantTransaction: TenantTransaction,
) : FileStorage {
    private val log = LoggerFactory.getLogger(S3FileStorage::class.java)
    private val realClock: Clock = Clock.systemUTC()

    @Transactional(propagation = Propagation.MANDATORY)
    override fun prepare(
        purpose: String,
        ownerId: UUID,
        askedBy: UUID,
        parts: List<DeclaredPart>,
    ): PreparedUpload {
        require(parts.isNotEmpty() && parts.map { it.name }.toSet().size == parts.size) { "distinct parts" }
        parts.forEach { part ->
            if (part.contentType !in part.policy.allowedTypes) throw typeNotAllowed(part.name, part.policy)
            if (part.size > part.policy.maxSize) throw tooLarge(part.name, part.policy.maxSize)
        }
        val tenant = TenantContext.require()
        val now = clock.instant()
        val expiresAt = now.plus(FileStorage.UPLOAD_TTL)
        val uploadId = UuidV7.generate(now)
        val targets =
            parts.associate { part ->
                val id = UuidV7.generate(now)
                val key = "t/$tenant/$purpose/$ownerId/$id"
                jdbc
                    .sql(
                        "INSERT INTO stored_file (id, tenant_id, upload_id, part, purpose, owner_id, object_key, content_type, size, " +
                            "expires_at, created_by) VALUES (:id, :tenant, :upload, :part, :purpose, :owner, :key, :type, :size, :expires, :by)",
                    ).param("id", id)
                    .param("tenant", tenant)
                    .param("upload", uploadId)
                    .param("part", part.name)
                    .param("purpose", purpose)
                    .param("owner", ownerId)
                    .param("key", key)
                    .param("type", part.contentType)
                    .param("size", part.size)
                    .param("expires", expiresAt.toSqlTimestamp())
                    .param("by", askedBy)
                    .update()
                part.name to presignPut(key, part.contentType, part.size)
            }
        return PreparedUpload(uploadId, expiresAt, targets)
    }

    @Transactional(propagation = Propagation.MANDATORY)
    override fun attach(
        uploadId: UUID,
        purpose: String,
        ownerId: UUID,
        askedBy: UUID,
        policies: Map<String, FilePolicy>,
    ): Map<String, StoredFile> {
        val rows =
            jdbc
                .sql(
                    "SELECT id, part, purpose, owner_id, created_by, status, expires_at, content_type, size, object_key " +
                        "FROM stored_file WHERE tenant_id = :tenant AND upload_id = :upload ORDER BY part, id FOR UPDATE",
                ).param("tenant", TenantContext.require())
                .param("upload", uploadId)
                .query { rs, _ ->
                    Row(
                        id = rs.getObject("id", UUID::class.java),
                        part = rs.getString("part"),
                        purpose = rs.getString("purpose"),
                        ownerId = rs.getObject("owner_id", UUID::class.java),
                        createdBy = rs.getObject("created_by", UUID::class.java),
                        status = rs.getString("status"),
                        expiresAt = rs.instant("expires_at"),
                        contentType = rs.getString("content_type"),
                        size = rs.getLong("size"),
                        key = rs.getString("object_key"),
                    )
                }.list()
        val now = clock.instant()
        val usable =
            rows.isNotEmpty() &&
                rows.map { it.part }.toSet() == policies.keys &&
                rows.all {
                    it.purpose == purpose && it.ownerId == ownerId && it.createdBy == askedBy && it.status == PENDING && now < it.expiresAt
                }
        if (!usable) throw ApiException(GenericErrorCode.FILE_UPLOAD_NOT_FOUND)
        val byPart = rows.associateBy { it.part }
        try {
            policies.forEach { (part, policy) -> check(checkNotNull(byPart[part]), policy) }
        } catch (refusal: ApiException) {
            rows.forEach { deleteObject(it.key) }
            throw refusal
        } catch (failure: SdkException) {
            // The store is down or slow (its timeouts): nothing is attached, the upload stays usable until it expires.
            log.warn("The file store did not answer a confirm: {}", failure.javaClass.simpleName)
            throw ApiException(GenericErrorCode.SERVICE_UNAVAILABLE, headers = mapOf("Retry-After" to "5"))
        }
        jdbc
            .sql(
                "UPDATE stored_file SET status = 'ATTACHED', updated_at = :now, version = version + 1 " +
                    "WHERE tenant_id = :tenant AND upload_id = :upload AND status = 'PENDING'",
            ).param("now", now.toSqlTimestamp())
            .param("tenant", TenantContext.require())
            .param("upload", uploadId)
            .update()
        return rows.associate { it.part to StoredFile(it.id, it.part, it.contentType, it.size) }
    }

    /**
     * ADR-0019 amendment 3: three steps, never a connection across the upload. The `PENDING` row commits first (so a crash leaves a row
     * the purge deletes with whatever object it names), the object is written outside any transaction, and a second transaction
     * attaches the row. A failed write deletes the row and its object.
     */
    @Transactional(propagation = Propagation.NEVER)
    override fun put(
        tenant: UUID,
        purpose: String,
        ownerId: UUID,
        askedBy: UUID,
        name: String,
        contentType: String,
        path: Path,
    ): StoredFile {
        val size = Files.size(path)
        val now = clock.instant()
        val id = UuidV7.generate(now)
        val key = "t/$tenant/$purpose/$ownerId/$id"
        tenantTransaction.execute(tenant) {
            jdbc
                .sql(
                    "INSERT INTO stored_file (id, tenant_id, upload_id, part, purpose, owner_id, object_key, content_type, size, " +
                        "expires_at, created_by) VALUES (:id, :tenant, :upload, :part, :purpose, :owner, :key, :type, :size, :expires, :by)",
                ).param("id", id)
                .param("tenant", tenant)
                .param("upload", UuidV7.generate(now))
                .param("part", name)
                .param("purpose", purpose)
                .param("owner", ownerId)
                .param("key", key)
                .param("type", contentType)
                .param("size", size)
                .param("expires", now.plus(PUT_TTL).toSqlTimestamp())
                .param("by", askedBy)
                .update()
        }
        try {
            s3.putObject({ it.bucket(bucket.name).key(ownKey(key, tenant)).contentType(contentType) }, RequestBody.fromFile(path))
        } catch (failure: SdkException) {
            log.warn("The file store did not take a written file: {}", failure.javaClass.simpleName)
            deleteObject(key, tenant, id)
            tenantTransaction.execute(tenant) {
                jdbc
                    .sql(
                        "DELETE FROM stored_file WHERE tenant_id = :tenant AND id = :id AND status = 'PENDING'",
                    ).param("tenant", tenant)
                    .param("id", id)
                    .update()
            }
            throw ApiException(GenericErrorCode.SERVICE_UNAVAILABLE, headers = mapOf("Retry-After" to "5"))
        }
        tenantTransaction.execute(tenant) {
            jdbc
                .sql(
                    "UPDATE stored_file SET status = 'ATTACHED', updated_at = :now, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND status = 'PENDING'",
                ).param("now", clock.instant().toSqlTimestamp())
                .param("tenant", tenant)
                .param("id", id)
                .update()
        }
        return StoredFile(id, name, contentType, size)
    }

    @Transactional(propagation = Propagation.MANDATORY)
    override fun release(fileIds: Collection<UUID>) {
        if (fileIds.isEmpty()) return
        val now = clock.instant().toSqlTimestamp()
        jdbc
            .sql(
                "UPDATE stored_file SET status = 'RELEASED', released_at = :now, updated_at = :now, version = version + 1 " +
                    "WHERE tenant_id = :tenant AND id IN (:ids) AND status = 'ATTACHED'",
            ).param("now", now)
            .param("tenant", TenantContext.require())
            .param("ids", fileIds)
            .update()
    }

    @Transactional(propagation = Propagation.MANDATORY)
    override fun releaseOwned(
        purpose: String,
        ownerId: UUID,
    ) {
        val now = clock.instant().toSqlTimestamp()
        jdbc
            .sql(
                "UPDATE stored_file SET status = 'RELEASED', released_at = :now, updated_at = :now, version = version + 1 " +
                    "WHERE tenant_id = :tenant AND purpose = :purpose AND owner_id = :owner AND status = 'ATTACHED'",
            ).param("now", now)
            .param("tenant", TenantContext.require())
            .param("purpose", purpose)
            .param("owner", ownerId)
            .update()
    }

    @Transactional(propagation = Propagation.MANDATORY)
    override fun downloadLinks(fileIds: Collection<UUID>): Map<UUID, DownloadLink> {
        if (fileIds.isEmpty()) return emptyMap()
        return jdbc
            .sql(
                "SELECT id, object_key, content_type FROM stored_file WHERE tenant_id = :tenant AND id IN (:ids) " +
                    "AND status = 'ATTACHED' ORDER BY id",
            ).param("tenant", TenantContext.require())
            .param("ids", fileIds.toSet())
            .query { rs, _ -> Triple(rs.getObject("id", UUID::class.java), rs.getString("object_key"), rs.getString("content_type")) }
            .list()
            .associate { (id, key, type) -> id to presignGet(key, type) }
    }

    /**
     * Never inside a transaction: the rows due are read in one short transaction, their objects deleted with no lock held, and the
     * rows whose object went are deleted in another, still due (ADR-0019). A row not attached is due an hour after its upload's
     * expiry: an upload confirmed just before it expired has committed long before its object could be taken, and a released file's
     * upload link, which still works until that expiry, can no longer bring its object back after the purge.
     */
    @Transactional(propagation = Propagation.NEVER)
    override fun purge(
        tenant: UUID,
        now: Instant,
        limit: Int,
    ): Int {
        val pendingBefore = now.minus(PENDING_GRACE).toSqlTimestamp()
        val due =
            tenantTransaction.execute(tenant) {
                jdbc
                    .sql(
                        "SELECT id, object_key FROM stored_file WHERE tenant_id = :tenant AND status <> 'ATTACHED' " +
                            "AND expires_at <= :before ORDER BY id LIMIT :limit",
                    ).param("tenant", tenant)
                    .param("before", pendingBefore)
                    .param("limit", limit)
                    .query { rs, _ -> rs.getObject("id", UUID::class.java) to rs.getString("object_key") }
                    .list()
            }
        if (due.isEmpty()) return 0
        // The objects first: a row is deleted only once its object is gone, so no object is ever left without its row.
        val gone = due.filter { (id, key) -> deleteObject(key, tenant, id) }.map { it.first }
        if (gone.isEmpty()) return 0
        return try {
            deleteRows(tenant, gone, pendingBefore)
        } catch (_: DataIntegrityViolationException) {
            // A row its owner still names (only by direct SQL or a bug: the owner releases what it stops naming) must not stall the
            // rest of the batch every night: one by one, the one that fails is logged and left (db review of 2026-12-04).
            gone.sumOf { id ->
                try {
                    deleteRows(tenant, listOf(id), pendingBefore)
                } catch (_: DataIntegrityViolationException) {
                    log.warn("Stored file {} is released but still named by its owner; left for an operator", id)
                    0
                }
            }
        }
    }

    private fun deleteRows(
        tenant: UUID,
        ids: List<UUID>,
        pendingBefore: OffsetDateTime,
    ): Int =
        tenantTransaction.execute(tenant) {
            jdbc
                .sql(
                    "DELETE FROM stored_file WHERE tenant_id = :tenant AND id IN (:ids) AND status <> 'ATTACHED' " +
                        "AND expires_at <= :before",
                ).param("tenant", tenant)
                .param("ids", ids)
                .param("before", pendingBefore)
                .update()
        }

    /** One part read back: present, not larger than declared, and its first bytes the declared type's signature. */
    private fun check(
        row: Row,
        policy: FilePolicy,
    ) {
        val size =
            try {
                s3.headObject { it.bucket(bucket.name).key(ownKey(row.key)) }.contentLength()
            } catch (_: NoSuchKeyException) {
                throw ApiException(GenericErrorCode.FILE_NOT_UPLOADED, mapOf("part" to row.part))
            } catch (missing: S3Exception) {
                if (missing.statusCode() == NOT_FOUND) throw ApiException(GenericErrorCode.FILE_NOT_UPLOADED, mapOf("part" to row.part))
                throw missing
            }
        if (size > row.size || size > policy.maxSize) throw tooLarge(row.part, minOf(row.size, policy.maxSize))
        val head =
            s3
                .getObjectAsBytes { it.bucket(bucket.name).key(ownKey(row.key)).range("bytes=0-${SIGNATURE_BYTES - 1}") }
                .asByteArray()
        val sniffed = FileSignatures.typeOf(head)
        if (sniffed == null || sniffed != row.contentType || sniffed !in policy.allowedTypes) throw typeNotAllowed(row.part, policy)
    }

    private fun presignPut(
        key: String,
        contentType: String,
        size: Long,
    ): UploadTarget {
        val signed =
            presigner.presignPutObject { request ->
                request
                    .signatureDuration(FileStorage.UPLOAD_TTL)
                    .putObjectRequest {
                        it
                            .bucket(bucket.name)
                            .key(ownKey(key))
                            .contentType(contentType)
                            .contentLength(size)
                    }
            }
        return UploadTarget(signed.url().toString(), mapOf("Content-Type" to contentType))
    }

    /** A PDF downloads, an image shows: the disposition is decided here from the stored type, never by the caller (ADR-0019). */
    private fun presignGet(
        key: String,
        contentType: String,
    ): DownloadLink {
        val expiresAt = realClock.instant().plus(FileStorage.DOWNLOAD_TTL)
        val signed =
            presigner.presignGetObject { request ->
                request.signatureDuration(FileStorage.DOWNLOAD_TTL).getObjectRequest {
                    it.bucket(bucket.name).key(ownKey(key))
                    if (contentType == FileStorage.PDF || contentType == FileStorage.ZIP) it.responseContentDisposition(ATTACHMENT)
                }
            }
        return DownloadLink(signed.url().toString(), expiresAt)
    }

    /**
     * Deletes one object (a missing key is no error) and answers whether it went. A failure is logged and answered false: its row
     * stays for the next run, and never lets a store error hide the refusal a confirm is answering.
     */
    private fun deleteObject(
        key: String,
        tenant: UUID = TenantContext.require(),
        fileId: UUID? = null,
    ): Boolean =
        try {
            s3.deleteObject { it.bucket(bucket.name).key(ownKey(key, tenant)) }
            true
        } catch (failure: SdkException) {
            log.warn("Could not delete the stored object of file {}: {}", fileId, failure.javaClass.simpleName)
            false
        }

    /** The key, refused unless it is under [tenant]'s prefix (ADR-0004, ADR-0019). Visible to this module's tests. */
    internal fun ownKey(
        key: String,
        tenant: UUID = TenantContext.require(),
    ): String {
        check(key.startsWith("t/$tenant/")) { "a stored object of another company" }
        return key
    }

    private fun typeNotAllowed(
        part: String,
        policy: FilePolicy,
    ) = ApiException(GenericErrorCode.FILE_TYPE_NOT_ALLOWED, mapOf("part" to part, "allowed" to policy.allowedTypes.sorted()))

    private fun tooLarge(
        part: String,
        max: Long,
    ) = ApiException(GenericErrorCode.FILE_TOO_LARGE, mapOf("part" to part, "max" to max))

    private class Row(
        val id: UUID,
        val part: String,
        val purpose: String,
        val ownerId: UUID,
        val createdBy: UUID,
        val status: String,
        val expiresAt: Instant,
        val contentType: String,
        val size: Long,
        val key: String,
    )

    private companion object {
        const val PENDING = "PENDING"
        const val NOT_FOUND = 404
        const val SIGNATURE_BYTES = 16
        const val ATTACHMENT = "attachment"

        /** How long after its expiry an unconfirmed upload waits for the purge (see [purge]). */
        val PENDING_GRACE: Duration = Duration.ofHours(1)

        /** A server-side write's row expires after this unless the write is attached (ADR-0019 amendment 3). */
        val PUT_TTL: Duration = Duration.ofHours(1)
    }
}

/** The type a file's first bytes say it is, among the ones [FileStorage] reads: JPEG, PNG, WebP, PDF; null for anything else. */
internal object FileSignatures {
    private const val PDF = "%PDF-"
    private val PNG = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    private val ZIP_HEADER = byteArrayOf(0x50, 0x4B, 0x03, 0x04)

    fun typeOf(head: ByteArray): String? =
        when {
            head.size >= 3 && head[0] == 0xFF.toByte() && head[1] == 0xD8.toByte() && head[2] == 0xFF.toByte() -> FileStorage.JPEG
            head.size >= PNG.size && head.copyOfRange(0, PNG.size).contentEquals(PNG) -> FileStorage.PNG
            head.size >= 12 && head.ascii(0, 4) == "RIFF" && head.ascii(8, 12) == "WEBP" -> FileStorage.WEBP
            head.size >= PDF.length && head.ascii(0, PDF.length) == PDF -> FileStorage.PDF
            // A zip's local header: an XLSX is one, and the owner's reader (`api.xlsx`) tells a spreadsheet from any other zip.
            head.size >= ZIP_HEADER.size && head.copyOfRange(0, ZIP_HEADER.size).contentEquals(ZIP_HEADER) -> FileStorage.XLSX
            else -> null
        }

    private fun ByteArray.ascii(
        from: Int,
        to: Int,
    ): String = String(copyOfRange(from, to), Charsets.US_ASCII)
}
