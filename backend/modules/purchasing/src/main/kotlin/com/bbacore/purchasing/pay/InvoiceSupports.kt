package com.bbacore.purchasing.pay

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.auth.api.TenantDirectory
import com.bbacore.partners.api.Suppliers
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.files.DeclaredPart
import com.bbacore.platform.api.files.FilePolicy
import com.bbacore.platform.api.files.FileStorage
import com.bbacore.platform.api.http.IfMatch
import com.bbacore.platform.api.persistence.instant
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.tenant.TenantTransaction
import com.bbacore.purchasing.pur.PurPermissions
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.UUID
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

@Schema(description = "A file the client is about to send: its type and its size in bytes (UC-PAY-035)")
internal data class InvoiceSupportFile(
    @field:Schema(example = "application/pdf") val contentType: String,
    val size: Long,
)

@Schema(description = "UC-PAY-035: the non-FEL document's support as picked")
internal data class InvoiceSupportUploadRequest(
    @field:Schema(description = "PDF, JPEG, PNG or WebP, at most 10 000 000 bytes (BR-PAY-041)") val file: InvoiceSupportFile,
)

@Schema(description = "A presigned `PUT`: send the file's bytes to `url` with exactly `headers` (ADR-0019)")
internal data class InvoiceSupportUploadLink(
    val url: String,
    val headers: Map<String, String>,
)

@Schema(description = "UC-PAY-035: the upload id, which UC-PAY-036 confirms, and the file's link")
internal data class InvoiceSupportUploadResponse(
    val uploadId: UUID,
    @field:Schema(description = "After this the link and the upload id no longer work") val expiresAt: Instant,
    val file: InvoiceSupportUploadLink,
)

@Schema(description = "A presigned `GET` of a support; a PDF's saves the file, an image's opens it (ADR-0019)")
internal data class InvoiceSupportDownload(
    val url: String,
    val expiresAt: Instant,
)

@Schema(description = "UC-PAY-036: a confirmed support, which UC-PAY-003 cites as `supportFileId` (BR-PAY-041)")
internal data class InvoiceSupportResponse(
    @field:Schema(description = "The support's file id: UC-PAY-003's `supportFileId`") val id: UUID,
    val supplierId: UUID,
    @field:Schema(allowableValues = ["application/pdf", "image/jpeg", "image/png", "image/webp"]) val contentType: String,
    val size: Long,
    val download: InvoiceSupportDownload?,
)

/** The support an invoice cites, as UC-PAY-001 and UC-PAY-002 answer it. */
@Schema(description = "BR-PAY-041: a NOFEL invoice's support; its review by another person than the recorder (UC-PAY-037)")
internal data class InvoiceSupport(
    @field:Schema(allowableValues = ["application/pdf", "image/jpeg", "image/png", "image/webp"]) val contentType: String,
    val size: Long,
    val download: InvoiceSupportDownload?,
    @field:Schema(description = "Null until reviewed") val reviewedBy: InvoicePerson?,
    val reviewedAt: Instant?,
)

/**
 * UC-PAY-035..037 (slice 14b stage 2, BR-PAY-041; ADR-0019 as amended): a non-FEL document's support. It is uploaded and confirmed
 * before its invoice exists (an invoice posts at its insert), owned by the supplier (the key `t/<tenant>/invoice-support/<supplier>/
 * <file>`), and cited once by UC-PAY-003, whose deferred check proves it attached, the supplier's, and uploaded by the recorder. The
 * file's facts are the platform's register (`stored_file`), read here and never written but through [FileStorage].
 */
@Service
internal class InvoiceSupportService(
    private val jdbc: JdbcClient,
    private val files: FileStorage,
    private val suppliers: Suppliers,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    /** UC-PAY-035. */
    @Transactional
    fun askUpload(
        supplierId: UUID,
        file: InvoiceSupportFile,
        session: CurrentSession,
    ): InvoiceSupportUploadResponse {
        if (suppliers.find(listOf(supplierId)).isEmpty()) throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND) // E2
        val upload =
            files.prepare(PURPOSE, supplierId, session.userId, listOf(DeclaredPart(PART, file.contentType, file.size, POLICY))) // E3
        val link = checkNotNull(upload.parts[PART])
        return InvoiceSupportUploadResponse(upload.uploadId, upload.expiresAt, InvoiceSupportUploadLink(link.url, link.headers))
    }

    /**
     * UC-PAY-036: the upload's owner (its supplier) read from the register, among this person's uploads of the purpose; then the
     * store reads the file back and checks its type (`FileStorage.attach`). An upload that is not this person's, of this purpose,
     * pending and unexpired is `FILE_UPLOAD_NOT_FOUND`, the store's own answer.
     */
    @Transactional
    fun confirm(
        uploadId: UUID,
        session: CurrentSession,
    ): InvoiceSupportResponse {
        val owner =
            jdbc
                .sql(
                    "SELECT owner_id FROM stored_file WHERE tenant_id = :tenant AND upload_id = :upload AND purpose = :purpose " +
                        "AND part = :part AND created_by = :user",
                ).param("tenant", TenantContext.require())
                .param("upload", uploadId)
                .param("purpose", PURPOSE)
                .param("part", PART)
                .param("user", session.userId)
                .query(UUID::class.java)
                .optional()
                .orElse(null) ?: throw ApiException(GenericErrorCode.FILE_UPLOAD_NOT_FOUND) // E2
        val file = checkNotNull(files.attach(uploadId, PURPOSE, owner, session.userId, mapOf(PART to POLICY))[PART]) // E2, E3
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "invoice_support.confirm",
                entityType = ENTITY,
                entityId = file.id,
                after = mapOf("supplier" to owner.toString(), "contentType" to file.contentType, "size" to file.size),
            ),
        )
        val link = files.downloadLinks(listOf(file.id))[file.id]
        return InvoiceSupportResponse(
            file.id,
            owner,
            file.contentType,
            file.size,
            link?.let { InvoiceSupportDownload(it.url, it.expiresAt) },
        )
    }

    private class Locked(
        val number: String,
        val status: String,
        val createdBy: UUID,
        val supportFileId: UUID?,
        val reviewedAt: Instant?,
        val version: Long,
    )

    /** UC-PAY-037: the invoice locked, then its support's review written once by another person than the recorder. */
    @Transactional
    fun review(
        invoiceId: UUID,
        expectedVersion: Long,
        session: CurrentSession,
    ) {
        val tenant = TenantContext.require()
        val row =
            jdbc
                .sql(
                    "SELECT number, status, created_by, support_file_id, support_reviewed_at, version FROM supplier_invoice " +
                        "WHERE tenant_id = :tenant AND id = :id FOR NO KEY UPDATE",
                ).param("tenant", tenant)
                .param("id", invoiceId)
                .query { rs, _ ->
                    Locked(
                        rs.getString("number"),
                        rs.getString("status"),
                        rs.getObject("created_by", UUID::class.java),
                        rs.getObject("support_file_id", UUID::class.java),
                        rs.getTimestamp("support_reviewed_at")?.toInstant(),
                        rs.getLong("version"),
                    )
                }.optional()
                .orElse(null)
        // E2: no such invoice, or one with no support (the sub-resource does not exist).
        if (row?.supportFileId == null) throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        if (row.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to row.version)) // E3
        if (row.status in CLOSED) throw ApiException(PayErrorCode.PAY_SUPPORT_NOT_ALLOWED, mapOf("reason" to STATUS)) // E4
        if (row.reviewedAt != null) throw ApiException(PayErrorCode.PAY_SUPPORT_NOT_ALLOWED, mapOf("reason" to REVIEWED)) // E4
        if (row.createdBy == session.userId) throw ApiException(PayErrorCode.PAY_SUPPORT_REVIEW_BY_RECORDER) // E5
        val now = clock.instant()
        val updated =
            jdbc
                .sql(
                    "UPDATE supplier_invoice SET support_reviewed_at = :now, support_reviewed_by = :by, updated_at = :now, " +
                        "updated_by = :by, version = version + 1 WHERE tenant_id = :tenant AND id = :id AND version = :version",
                ).param("now", now.toSqlTimestamp())
                .param("by", session.userId)
                .param("tenant", tenant)
                .param("id", invoiceId)
                .param("version", expectedVersion)
                .update()
        check(updated == 1) { "the invoice was locked at that version" }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "supplier_invoice.support_review",
                entityType = SupplierInvoiceService.ENTITY,
                entityId = invoiceId,
                after = mapOf("number" to row.number, "reviewedAt" to now.toString()),
            ),
        )
    }

    /**
     * The nightly clean-up of one company (ADR-0019 as amended): each confirmed support no invoice cites, asked for more than
     * [UNCITED_AFTER] ago, released, under its supplier's lock `FOR NO KEY UPDATE` (the lock UC-PAY-003 holds while it reads the
     * support and inserts the invoice), cited again checked under that lock. At most [limit] a run, oldest first.
     */
    @Transactional
    fun releaseUncited(limit: Int): Int {
        val tenant = TenantContext.require()
        val cutoff = clock.instant().minus(UNCITED_AFTER)
        val candidates =
            jdbc
                .sql(
                    "SELECT f.id, f.owner_id FROM stored_file f WHERE f.tenant_id = :tenant AND f.purpose = :purpose " +
                        "AND f.status = 'ATTACHED' AND f.created_at < :cutoff AND NOT EXISTS (SELECT 1 FROM supplier_invoice i " +
                        "WHERE i.tenant_id = f.tenant_id AND i.support_file_id = f.id) ORDER BY f.created_at, f.id LIMIT :limit",
                ).param("tenant", tenant)
                .param("purpose", PURPOSE)
                .param("cutoff", cutoff.toSqlTimestamp())
                .param("limit", limit)
                .query { rs, _ -> rs.getObject("id", UUID::class.java) to rs.getObject("owner_id", UUID::class.java) }
                .list()
        if (candidates.isEmpty()) return 0
        // The suppliers in id order (the byte order of the database's uuid), as every writer of their payables locks them.
        candidates
            .map { it.second }
            .distinct()
            .sortedBy { it.toString() }
            .forEach { suppliers.lock(it) }
        val uncited =
            jdbc
                .sql(
                    "SELECT f.id FROM stored_file f WHERE f.tenant_id = :tenant AND f.id IN (:ids) AND f.status = 'ATTACHED' " +
                        "AND NOT EXISTS (SELECT 1 FROM supplier_invoice i WHERE i.tenant_id = f.tenant_id AND i.support_file_id = f.id) " +
                        "ORDER BY f.id",
                ).param("tenant", tenant)
                .param("ids", candidates.map { it.first })
                .query(UUID::class.java)
                .list()
        files.release(uncited.filterNotNull())
        return uncited.size
    }

    companion object {
        const val PURPOSE = "invoice-support"
        const val PART = "file"
        const val ENTITY = "invoice_support"
        const val MAX_SIZE = 10_000_000L
        const val STATUS = "STATUS"
        const val REVIEWED = "REVIEWED"
        val CLOSED = setOf("ANULADA", "DESCARTADA")

        /** A confirmed support no invoice cites is released a day after its confirm (provisional, ADR-0019 as amended). */
        val UNCITED_AFTER: Duration = Duration.ofHours(24)

        /** BR-PAY-041: T-SUP's document policy. */
        val POLICY = FilePolicy(setOf(FileStorage.PDF, FileStorage.JPEG, FileStorage.PNG, FileStorage.WEBP), MAX_SIZE)
    }
}

/** The nightly release of uncited supports, in every company, one transaction each; a failure in one leaves the others to run. */
@Component
internal class InvoiceSupportCleanup(
    private val supports: InvoiceSupportService,
    private val tenants: TenantDirectory,
    private val tenantTransaction: TenantTransaction,
) {
    private val log = LoggerFactory.getLogger(InvoiceSupportCleanup::class.java)

    fun run(): Int =
        tenants.tenantsWithUsers().sumOf { tenant ->
            try {
                tenantTransaction.execute(tenant) { supports.releaseUncited(BATCH) }
            } catch (failure: RuntimeException) {
                log.error(
                    "Invoice supports: company {}'s uncited supports could not be released ({})",
                    tenant,
                    failure.javaClass.simpleName,
                )
                0
            }
        }

    private companion object {
        // Each run holds these suppliers' locks until it commits: a small batch keeps the recordings it may queue short.
        const val BATCH = 50
    }
}

/** Runs the clean-up nightly (`bba.invoice-support.cleanup.*`). Off in tests, which call [InvoiceSupportCleanup.run] themselves. */
@Component
@ConditionalOnProperty(prefix = "bba.invoice-support.cleanup", name = ["enabled"], havingValue = "true", matchIfMissing = true)
internal class InvoiceSupportCleanupSchedule(
    private val cleanup: InvoiceSupportCleanup,
) {
    @Scheduled(cron = "\${bba.invoice-support.cleanup.cron:0 40 3 * * *}", zone = "America/Guatemala")
    fun run() {
        cleanup.run()
    }
}

/** UC-PAY-035..037. */
@RestController
@Tag(name = "PAY")
internal class InvoiceSupportController(
    private val supports: InvoiceSupportService,
    private val invoices: SupplierInvoiceService,
) {
    @RequiresPermission(PurPermissions.SUPPLIER_INVOICE_POST)
    @PostMapping("/api/v1/suppliers/{id}/invoice-supports/uploads")
    @Operation(
        operationId = "askInvoiceSupportUpload",
        summary = "UC-PAY-035: Ask to upload a non-FEL document's support for a supplier",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The upload id and a presigned PUT",
                content = [Content(schema = Schema(implementation = InvoiceSupportUploadResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = InvoiceSupportUploadRequest::class))])
    fun askUpload(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<InvoiceSupportUploadResponse> {
        val supplierId = uuid(id)
        val fields = JsonBody.of(body, FILE)
        val file =
            fields.nested(FILE, CONTENT_TYPE, SIZE)?.let { nested ->
                val type = nested.string(CONTENT_TYPE, required = true, maxLength = 100, singleLine = true)
                val size = nested.integer(SIZE, min = 1, max = Long.MAX_VALUE)
                if (type != null && size != null) InvoiceSupportFile(type, size) else null
            }
        fields.validate()
        return ResponseEntity.status(HttpStatus.CREATED).body(supports.askUpload(supplierId, checkNotNull(file), session))
    }

    @RequiresPermission(PurPermissions.SUPPLIER_INVOICE_POST)
    @PutMapping("/api/v1/invoice-supports/{uploadId}/confirm")
    @Operation(
        operationId = "confirmInvoiceSupport",
        summary = "UC-PAY-036: Confirm an uploaded support",
        responses = [
            ApiResponse(
                responseCode = "200",
                description = "The support, whose id UC-PAY-003 cites",
                content = [Content(schema = Schema(implementation = InvoiceSupportResponse::class))],
            ),
        ],
    )
    fun confirm(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable uploadId: String,
        @Parameter(hidden = true) session: CurrentSession,
    ): InvoiceSupportResponse =
        supports.confirm(JsonBody.parseUuid(uploadId) ?: throw ApiException(GenericErrorCode.FILE_UPLOAD_NOT_FOUND), session)

    @RequiresPermission(PurPermissions.SUPPLIER_INVOICE_POST)
    @PostMapping("/api/v1/supplier-invoices/{id}/support/review")
    @Operation(
        operationId = "reviewSupplierInvoiceSupport",
        summary = "UC-PAY-037: Mark an invoice's support reviewed, by another person than the recorder",
        responses = [
            ApiResponse(
                responseCode = "200",
                description = "The invoice",
                content = [Content(schema = Schema(implementation = SupplierInvoiceResponse::class))],
            ),
        ],
    )
    fun review(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The version the client read, quoted: `\"2\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<SupplierInvoiceResponse> {
        val invoiceId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        supports.review(invoiceId, version, session)
        val invoice = invoices.get(invoiceId, session.permissions)
        return ResponseEntity.ok().eTag("\"${invoice.version}\"").body(invoice)
    }

    private fun uuid(text: String): UUID = JsonBody.parseUuid(text) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private companion object {
        const val FILE = "file"
        const val CONTENT_TYPE = "contentType"
        const val SIZE = "size"
    }
}
