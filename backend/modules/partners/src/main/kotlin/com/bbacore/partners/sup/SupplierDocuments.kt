package com.bbacore.partners.sup

import com.bbacore.audit.api.ActorDirectory
import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditSeverity
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.SortKey
import com.bbacore.kernel.UuidV7
import com.bbacore.partners.common.RoundActor
import com.bbacore.platform.api.error.AccessErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.files.DeclaredPart
import com.bbacore.platform.api.files.FilePolicy
import com.bbacore.platform.api.files.FileStorage
import com.bbacore.platform.api.http.IfMatch
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.ListResponse
import com.bbacore.platform.api.list.ListSpec
import com.bbacore.platform.api.persistence.instant
import com.bbacore.platform.api.persistence.instantOrNull
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import com.bbacore.platform.api.tenant.TenantContext
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.enums.ParameterIn
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.sql.ResultSet
import java.time.Clock
import java.time.Instant
import java.util.UUID
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

@Schema(description = "A file the client is about to send: its type and its size in bytes (UC-SUP-021)")
internal data class SupplierDocumentFile(
    @field:Schema(example = "application/pdf") val contentType: String,
    val size: Long,
)

@Schema(description = "UC-SUP-021: the document's file as picked")
internal data class SupplierDocumentUploadRequest(
    @field:Schema(description = "PDF, JPEG, PNG or WebP, at most 10 000 000 bytes (BR-SUP-020)") val file: SupplierDocumentFile,
)

@Schema(description = "A presigned `PUT`: send the file's bytes to `url` with exactly `headers` (ADR-0019)")
internal data class SupplierDocumentUploadLink(
    val url: String,
    val headers: Map<String, String>,
)

@Schema(description = "UC-SUP-021: the upload id and the file's link")
internal data class SupplierDocumentUploadResponse(
    val uploadId: UUID,
    @field:Schema(description = "After this the link and the upload id no longer work") val expiresAt: Instant,
    val file: SupplierDocumentUploadLink,
)

@Schema(description = "UC-SUP-022: the upload whose file becomes one of the supplier's documents, and its name")
internal data class SupplierDocumentAttachRequest(
    val uploadId: UUID,
    @field:Schema(description = "1 to 100 characters, one line") val name: String,
)

@Schema(description = "UC-SUP-023: why the document is removed")
internal data class SupplierDocumentRemoveRequest(
    @field:Schema(description = "1 to 500 characters") val reason: String,
)

@Schema(description = "A presigned `GET` of a live document; a PDF's saves the file, an image's opens it (ADR-0019)")
internal data class SupplierDocumentDownload(
    val url: String,
    val expiresAt: Instant,
)

@Schema(description = "UC-SUP-020: one of a supplier's documents (BR-SUP-020)")
internal data class SupplierDocumentResponse(
    val id: UUID,
    val name: String,
    @field:Schema(allowableValues = ["application/pdf", "image/jpeg", "image/png", "image/webp"]) val contentType: String,
    val size: Long,
    @field:Schema(allowableValues = ["VIGENTE", "RETIRADO"]) val status: String,
    @field:Schema(description = "Null once removed") val download: SupplierDocumentDownload?,
    val createdAt: Instant,
    val createdBy: RoundActor,
    val removedAt: Instant?,
    val removedBy: RoundActor?,
    val removedReason: String?,
    val version: Long,
)

@Schema(description = "The supplier's new version, for its `If-Match`")
internal data class SupplierDocumentOwner(
    val id: UUID,
    val version: Long,
)

@Schema(description = "UC-SUP-022, UC-SUP-023: the supplier's new version and the document")
internal data class SupplierDocumentChange(
    val supplier: SupplierDocumentOwner,
    val document: SupplierDocumentResponse,
)

/**
 * UC-SUP-020..023: a supplier's documents (BR-SUP-020), kept in the file store (`platform.api.files`, ADR-0019 as amended
 * 2026-12-08). A change locks the supplier `FOR NO KEY UPDATE` first, then the files (the store's own order), counts the live
 * documents under that lock, and bumps the supplier's version so a screen showing them learns of it. A removal releases the file in
 * the transaction that stops naming it (`V20261209040200__sup_supplier_document`).
 */
@Service
internal class SupplierDocumentService(
    private val jdbc: JdbcClient,
    private val files: FileStorage,
    private val actors: ActorDirectory,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    private class Owner(
        val code: String,
        val version: Long,
    )

    private class Row(
        val id: UUID,
        val fileId: UUID?,
        val name: String,
        val contentType: String,
        val size: Long,
        val createdAt: Instant,
        val createdBy: UUID,
        val removedAt: Instant?,
        val removedBy: UUID?,
        val removedReason: String?,
        val version: Long,
    )

    /** UC-SUP-020. */
    @Transactional(readOnly = true)
    fun list(
        supplierId: UUID,
        request: ListRequest,
    ): ListResponse<SupplierDocumentResponse> {
        owner(supplierId, lock = false) ?: throw notFound() // E2
        val order =
            request.sort.joinToString(", ") { key ->
                val column =
                    when (key.field) {
                        CREATED_AT -> "d.created_at"
                        NAME -> "lower(d.name)"
                        else -> error("not a sortable field: ${key.field}") // ListSpec's whitelist comes first
                    }
                column + if (key.descending) " DESC" else " ASC"
            } + ", d.id" + if (request.sort.last().descending) " DESC" else " ASC"
        val rows =
            jdbc
                .sql("$SELECT WHERE d.tenant_id = :tenant AND d.supplier_id = :supplier ORDER BY $order")
                .param("tenant", TenantContext.require())
                .param("supplier", supplierId)
                .query { rs, _ -> row(rs) }
                .list()
        return ListResponse.ofAll(responses(rows))
    }

    /** UC-SUP-021. */
    @Transactional
    fun askUpload(
        supplierId: UUID,
        file: SupplierDocumentFile,
        session: CurrentSession,
    ): SupplierDocumentUploadResponse {
        owner(supplierId, lock = false) ?: throw notFound() // E2; A1: any status
        val upload =
            files.prepare(PURPOSE, supplierId, session.userId, listOf(DeclaredPart(PART, file.contentType, file.size, POLICY))) // E3
        val link = checkNotNull(upload.parts[PART])
        return SupplierDocumentUploadResponse(upload.uploadId, upload.expiresAt, SupplierDocumentUploadLink(link.url, link.headers))
    }

    /** UC-SUP-022. */
    @Transactional
    fun attach(
        supplierId: UUID,
        expectedVersion: Long,
        uploadId: UUID,
        name: String,
        session: CurrentSession,
    ): SupplierDocumentChange {
        val owner = locked(supplierId, expectedVersion) // E2
        val live =
            jdbc
                .sql("SELECT count(*) FROM supplier_document WHERE tenant_id = :tenant AND supplier_id = :supplier AND removed_at IS NULL")
                .param("tenant", TenantContext.require())
                .param("supplier", supplierId)
                .query(Long::class.java)
                .single()
        if (live >= MAX_LIVE) throw ApiException(SupErrorCode.SUP_DOCUMENT_LIMIT, mapOf("max" to MAX_LIVE)) // E4
        val file = checkNotNull(files.attach(uploadId, PURPOSE, supplierId, session.userId, mapOf(PART to POLICY))[PART]) // E3
        val now = clock.instant()
        val id = UuidV7.generate(now)
        jdbc
            .sql(
                "INSERT INTO supplier_document (id, tenant_id, supplier_id, file_id, name, content_type, size, created_at, created_by, " +
                    "updated_at, updated_by) VALUES (:id, :tenant, :supplier, :file, :name, :type, :size, :now, :by, :now, :by)",
            ).param("id", id)
            .param("tenant", TenantContext.require())
            .param("supplier", supplierId)
            .param("file", file.id)
            .param("name", name)
            .param("type", file.contentType)
            .param("size", file.size)
            .param("now", now.toSqlTimestamp())
            .param("by", session.userId)
            .update()
        val version = bump(supplierId, owner, now, session)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "supplier_document.attach",
                entityType = ENTITY,
                entityId = id,
                after = mapOf("supplier" to owner.code, "name" to name, "contentType" to file.contentType, "size" to file.size),
            ),
        )
        return SupplierDocumentChange(SupplierDocumentOwner(supplierId, version), document(id))
    }

    /** UC-SUP-023. */
    @Transactional
    fun remove(
        supplierId: UUID,
        documentId: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): SupplierDocumentChange {
        // E1: the second code, checked before anything is locked (the annotation checked `supplier.update`).
        if (SupPermissions.SUPPLIER_BLOCK !in session.permissions) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to SupPermissions.SUPPLIER_BLOCK))
        }
        val owner = locked(supplierId, expectedVersion) // E2
        val row =
            jdbc
                .sql("$SELECT WHERE d.tenant_id = :tenant AND d.supplier_id = :supplier AND d.id = :id FOR NO KEY UPDATE OF d")
                .param("tenant", TenantContext.require())
                .param("supplier", supplierId)
                .param("id", documentId)
                .query { rs, _ -> row(rs) }
                .optional()
                .orElse(null) ?: throw notFound() // E2: another supplier's is not found
        if (row.removedAt != null) {
            throw ApiException(SupErrorCode.SUP_DOCUMENT_STATUS_INVALID, mapOf("status" to REMOVED)) // E3
        }
        files.release(listOfNotNull(row.fileId))
        val now = clock.instant()
        val updated =
            jdbc
                .sql(
                    "UPDATE supplier_document SET file_id = NULL, removed_at = :now, removed_by = :by, removed_reason = :reason, " +
                        "updated_at = :now, updated_by = :by, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND removed_at IS NULL",
                ).param("now", now.toSqlTimestamp())
                .param("by", session.userId)
                .param("reason", reason)
                .param("tenant", TenantContext.require())
                .param("id", documentId)
                .update()
        check(updated == 1) { "the document was locked live, so the conditional update must find it" }
        val version = bump(supplierId, owner, now, session)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "supplier_document.remove",
                entityType = ENTITY,
                entityId = documentId,
                before = mapOf("supplier" to owner.code, "name" to row.name, "status" to LIVE),
                after = mapOf("supplier" to owner.code, "name" to row.name, "status" to REMOVED, "reason" to reason),
                severity = AuditSeverity.WARNING,
            ),
        )
        return SupplierDocumentChange(SupplierDocumentOwner(supplierId, version), document(documentId))
    }

    private fun locked(
        supplierId: UUID,
        expectedVersion: Long,
    ): Owner {
        val owner = owner(supplierId, lock = true) ?: throw notFound()
        if (owner.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to owner.version))
        return owner
    }

    private fun owner(
        supplierId: UUID,
        lock: Boolean,
    ): Owner? =
        jdbc
            .sql(
                "SELECT code, version FROM supplier WHERE tenant_id = :tenant AND id = :id" + if (lock) " FOR NO KEY UPDATE" else "",
            ).param("tenant", TenantContext.require())
            .param("id", supplierId)
            .query { rs, _ -> Owner(rs.getString("code"), rs.getLong("version")) }
            .optional()
            .orElse(null)

    /** The supplier's version + 1: nothing else of it changes, so its guard asks no round step (BR-APR-002). */
    private fun bump(
        supplierId: UUID,
        owner: Owner,
        now: Instant,
        session: CurrentSession,
    ): Long {
        val updated =
            jdbc
                .sql(
                    "UPDATE supplier SET updated_at = :now, updated_by = :by, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version",
                ).param("now", now.toSqlTimestamp())
                .param("by", session.userId)
                .param("tenant", TenantContext.require())
                .param("id", supplierId)
                .param("version", owner.version)
                .update()
        check(updated == 1) { "the supplier was locked, so the conditional update must find it" }
        return owner.version + 1
    }

    private fun document(id: UUID): SupplierDocumentResponse =
        responses(
            jdbc
                .sql("$SELECT WHERE d.tenant_id = :tenant AND d.id = :id")
                .param("tenant", TenantContext.require())
                .param("id", id)
                .query { rs, _ -> row(rs) }
                .list(),
        ).single()

    /** The names in one call and the links in one statement. */
    private fun responses(rows: List<Row>): List<SupplierDocumentResponse> {
        val names = actors.namesOf(rows.flatMap { listOfNotNull(it.createdBy, it.removedBy) }.toSet())
        val links = files.downloadLinks(rows.mapNotNull { it.fileId })
        return rows.map { r ->
            SupplierDocumentResponse(
                id = r.id,
                name = r.name,
                contentType = r.contentType,
                size = r.size,
                status = if (r.removedAt == null) LIVE else REMOVED,
                download = r.fileId?.let { links[it] }?.let { SupplierDocumentDownload(it.url, it.expiresAt) },
                createdAt = r.createdAt,
                createdBy = RoundActor(r.createdBy, names[r.createdBy]),
                removedAt = r.removedAt,
                removedBy = r.removedBy?.let { RoundActor(it, names[it]) },
                removedReason = r.removedReason,
                version = r.version,
            )
        }
    }

    private fun row(rs: ResultSet) =
        Row(
            id = rs.getObject("id", UUID::class.java),
            fileId = rs.getObject("file_id", UUID::class.java),
            name = rs.getString("name"),
            contentType = rs.getString("content_type"),
            size = rs.getLong("size"),
            createdAt = rs.instant("created_at"),
            createdBy = rs.getObject("created_by", UUID::class.java),
            removedAt = rs.instantOrNull("removed_at"),
            removedBy = rs.getObject("removed_by", UUID::class.java),
            removedReason = rs.getString("removed_reason"),
            version = rs.getLong("version"),
        )

    private fun notFound() = ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    companion object {
        const val PURPOSE = "supplier-document"
        const val PART = "file"
        const val ENTITY = "supplier_document"
        const val MAX_SIZE = 10_000_000L
        const val MAX_LIVE = 30
        const val LIVE = "VIGENTE"
        const val REMOVED = "RETIRADO"
        const val CREATED_AT = "createdAt"
        const val NAME = "name"

        /** BR-SUP-020. */
        val POLICY = FilePolicy(setOf(FileStorage.PDF, FileStorage.JPEG, FileStorage.PNG, FileStorage.WEBP), MAX_SIZE)

        private const val SELECT =
            "SELECT d.id, d.file_id, d.name, d.content_type, d.size, d.created_at, d.created_by, d.removed_at, d.removed_by, " +
                "d.removed_reason, d.version FROM supplier_document d"
    }
}

/** UC-SUP-020..023. */
@RestController
@Tag(name = "SUP")
internal class SupplierDocumentController(
    private val documents: SupplierDocumentService,
) {
    // UC-SUP-020: unpaged (at most 30 live and the removed ones); newest first, then the id.
    private val listSpec =
        ListSpec(
            sortable = setOf(SupplierDocumentService.CREATED_AT, SupplierDocumentService.NAME),
            defaultSort = listOf(SortKey(SupplierDocumentService.CREATED_AT, descending = true)),
            paged = false,
        )

    @RequiresPermission(SupPermissions.SUPPLIER_READ)
    @GetMapping("/api/v1/suppliers/{id}/documents")
    @Operation(operationId = "listSupplierDocuments", summary = "UC-SUP-020: List a supplier's documents")
    @Parameter(
        name = "sort",
        `in` = ParameterIn.QUERY,
        description = "`createdAt`, `name`, with `-` for descending; `-createdAt` by default",
        schema = Schema(type = "string"),
    )
    fun list(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(hidden = true) request: HttpServletRequest,
    ): ListResponse<SupplierDocumentResponse> {
        val supplierId = uuid(id)
        return documents.list(supplierId, listSpec.parse(request.parameterMap))
    }

    @RequiresPermission(SupPermissions.SUPPLIER_UPDATE)
    @PostMapping("/api/v1/suppliers/{id}/documents/uploads")
    @Operation(
        operationId = "askSupplierDocumentUpload",
        summary = "UC-SUP-021: Ask to upload a supplier's document",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The upload id and a presigned PUT",
                content = [Content(schema = Schema(implementation = SupplierDocumentUploadResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = SupplierDocumentUploadRequest::class))])
    fun askUpload(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<SupplierDocumentUploadResponse> {
        val supplierId = uuid(id)
        val fields = JsonBody.of(body, FILE)
        val file =
            fields.nested(FILE, CONTENT_TYPE, SIZE)?.let { nested ->
                val type = nested.string(CONTENT_TYPE, required = true, maxLength = 100, singleLine = true)
                val size = nested.integer(SIZE, min = 1, max = Long.MAX_VALUE)
                if (type != null && size != null) SupplierDocumentFile(type, size) else null
            }
        fields.validate()
        return ResponseEntity.status(HttpStatus.CREATED).body(documents.askUpload(supplierId, checkNotNull(file), session))
    }

    @RequiresPermission(SupPermissions.SUPPLIER_UPDATE)
    @PostMapping("/api/v1/suppliers/{id}/documents")
    @Operation(
        operationId = "attachSupplierDocument",
        summary = "UC-SUP-022: Attach a supplier's document",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The document and the supplier's new version",
                content = [Content(schema = Schema(implementation = SupplierDocumentChange::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = SupplierDocumentAttachRequest::class))])
    fun attach(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<SupplierDocumentChange> {
        val supplierId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        val fields = JsonBody.of(body, UPLOAD_ID, NAME)
        val uploadId = fields.uuid(UPLOAD_ID)
        val name = fields.string(NAME, required = true, maxLength = 100, trim = true, singleLine = true)
        fields.validate()
        val change = documents.attach(supplierId, version, checkNotNull(uploadId), checkNotNull(name), session)
        return ResponseEntity
            .status(HttpStatus.CREATED)
            .header(HttpHeaders.ETAG, IfMatch.etag(change.supplier.version))
            .body(change)
    }

    @RequiresPermission(SupPermissions.SUPPLIER_UPDATE)
    @PostMapping("/api/v1/suppliers/{id}/documents/{docId}/remove")
    @Operation(
        operationId = "removeSupplierDocument",
        summary = "UC-SUP-023: Remove a supplier's document (also needs supplier.block)",
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = SupplierDocumentRemoveRequest::class))])
    fun remove(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable docId: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<SupplierDocumentChange> {
        val supplierId = uuid(id)
        val documentId = uuid(docId)
        val version = IfMatch.parse(ifMatch)
        val fields = JsonBody.of(body, REASON)
        val reason = fields.string(REASON, required = true, maxLength = 500, trim = true)
        fields.validate()
        val change = documents.remove(supplierId, documentId, version, checkNotNull(reason), session)
        return ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(change.supplier.version)).body(change)
    }

    /** A path id that is not a UUID is a supplier or a document that does not exist. */
    private fun uuid(text: String): UUID = JsonBody.parseUuid(text) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private companion object {
        const val FILE = "file"
        const val CONTENT_TYPE = "contentType"
        const val SIZE = "size"
        const val UPLOAD_ID = "uploadId"
        const val NAME = "name"
        const val REASON = "reason"
        const val IF_MATCH_TEXT = "The supplier's version, as its `ETag` gave it"
    }
}
