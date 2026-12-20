package com.bbacore.platform.api.files

import java.nio.file.Path
import java.time.Duration
import java.time.Instant
import java.util.UUID

/**
 * The file store (ADR-0019; `API_CONVENTIONS.md`, section 10). `platform` keeps the objects and their register, `stored_file`; the
 * module that owns a file decides what it means, which types and sizes each part may have ([FilePolicy]) and serves the endpoints.
 *
 * Every method but [purge] needs a transaction with the tenant bound, and keys are made here, under `t/<tenant>/`: a key outside the bound
 * tenant's prefix is never signed, read or deleted.
 */
interface FileStorage {
    /**
     * Checks each part's declared type and size against its policy (`FILE_TYPE_NOT_ALLOWED`, `FILE_TOO_LARGE`, with `part`),
     * writes a `PENDING` row per part under one upload id, owned by [ownerId], asked by [askedBy], and signs a `PUT` for each.
     */
    fun prepare(
        purpose: String,
        ownerId: UUID,
        askedBy: UUID,
        parts: List<DeclaredPart>,
    ): PreparedUpload

    /**
     * Locks the upload's rows; refuses with `FILE_UPLOAD_NOT_FOUND` unless they are this tenant's, of [purpose] and [ownerId], asked
     * by [askedBy], `PENDING`, unexpired and exactly the parts of [policies]; then reads each object back (its size and its first
     * bytes) and refuses with `FILE_NOT_UPLOADED`, `FILE_TOO_LARGE` or `FILE_TYPE_NOT_ALLOWED`, deleting the upload's objects at
     * once. Otherwise every part becomes `ATTACHED`, in the caller's transaction. Answers the parts by name.
     */
    fun attach(
        uploadId: UUID,
        purpose: String,
        ownerId: UUID,
        askedBy: UUID,
        policies: Map<String, FilePolicy>,
    ): Map<String, StoredFile>

    /**
     * Writes a file the server built (ADR-0019 amendment 3): the register's row, the object, then the attach, in three steps with no
     * connection held across the upload. Never inside a transaction; [tenant] is the company's, as a job has no session. [name] is the
     * part's name (`^[a-z][a-z0-9-]{0,29}$`). A failed write deletes the row and answers `SERVICE_UNAVAILABLE`.
     */
    fun put(
        tenant: UUID,
        purpose: String,
        ownerId: UUID,
        askedBy: UUID,
        name: String,
        contentType: String,
        path: Path,
    ): StoredFile

    /**
     * Marks `RELEASED` every attached file of [purpose] made for [ownerId], in the caller's transaction: what an earlier attempt of a job
     * left before it died (ADR-0019 amendment 3).
     */
    fun releaseOwned(
        purpose: String,
        ownerId: UUID,
    )

    /** Marks attached files `RELEASED`, in the caller's transaction; the nightly housekeeping deletes them. */
    fun release(fileIds: Collection<UUID>)

    /**
     * A presigned `GET` for each of [fileIds] that is attached, by id, signed without a call to the store; one statement. A PDF's
     * link also signs `response-content-disposition=attachment`, so the browser saves it instead of rendering it from the store's
     * origin; an image's opens inline (ADR-0019 as amended 2026-12-08).
     */
    fun downloadLinks(fileIds: Collection<UUID>): Map<UUID, DownloadLink>

    /**
     * Housekeeping, for [tenant], outside any transaction (it opens its own, and calls the store with no lock held): deletes the
     * objects of up to [limit] rows `RELEASED` or `PENDING` an hour past their upload's expiry at [now], then the rows whose object
     * went.
     * Answers how many rows went; a row whose object the store would not delete stays for the next run.
     */
    fun purge(
        tenant: UUID,
        now: Instant,
        limit: Int,
    ): Int

    companion object {
        /** How long an upload's links and its rows stay usable (ADR-0019). */
        val UPLOAD_TTL: Duration = Duration.ofMinutes(15)

        /** How long a download link works (ADR-0019). */
        val DOWNLOAD_TTL: Duration = Duration.ofMinutes(15)

        /** The types whose signature [attach] reads from the file's first bytes. */
        const val JPEG = "image/jpeg"
        const val PNG = "image/png"
        const val WEBP = "image/webp"

        /** Since slice T-SUP (ADR-0019 as amended 2026-12-08): its first bytes are `%PDF-`. */
        const val PDF = "application/pdf"

        /** A zip the server built (the company export); served as an attachment, like a PDF. */
        const val ZIP = "application/zip"

        /**
         * A spreadsheet (T-ASOC S5, the lot's return): its first bytes are a zip's local header (`PK\u0003\u0004`), which does not tell an
         * XLSX from any other zip; the owner's reader (`api.xlsx.XlsxReader`) decides what the bytes are and answers its own code (`NOT_XLSX`).
         */
        const val XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
    }
}

/** What one part of an upload may be: the owner module's policy. */
data class FilePolicy(
    val allowedTypes: Set<String>,
    /** Bytes. */
    val maxSize: Long,
)

data class DeclaredPart(
    /** `photo`, `thumbnail`: lower case, the name the answers and the refusals' `part` carry. */
    val name: String,
    val contentType: String,
    val size: Long,
    val policy: FilePolicy,
)

data class PreparedUpload(
    val uploadId: UUID,
    /** When the rows expire, by the application's clock. */
    val expiresAt: Instant,
    val parts: Map<String, UploadTarget>,
)

/** A presigned `PUT`: the client sends the file's bytes to [url] with exactly [headers]. */
data class UploadTarget(
    val url: String,
    val headers: Map<String, String>,
)

data class StoredFile(
    val id: UUID,
    val part: String,
    val contentType: String,
    val size: Long,
)

data class DownloadLink(
    val url: String,
    /** When the link stops working, by the real time (the store checks it). */
    val expiresAt: Instant,
)
