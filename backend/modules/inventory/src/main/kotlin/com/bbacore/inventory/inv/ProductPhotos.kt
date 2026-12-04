package com.bbacore.inventory.inv

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.files.DeclaredPart
import com.bbacore.platform.api.files.FilePolicy
import com.bbacore.platform.api.files.FileStorage
import com.bbacore.platform.api.http.IfMatch
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import com.bbacore.platform.api.tenant.TenantContext
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.time.Clock
import java.time.Instant
import java.util.UUID
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

@Schema(description = "A file the client is about to send: its type and its size in bytes (UC-INV-016)")
internal data class DeclaredFile(
    @field:Schema(example = "image/jpeg") val contentType: String,
    val size: Long,
)

@Schema(description = "UC-INV-016: the photo as picked and its thumbnail, made in the browser")
internal data class PhotoUploadRequest(
    @field:Schema(description = "JPEG, PNG or WebP, at most 10 000 000 bytes (BR-INV-019)") val photo: DeclaredFile,
    @field:Schema(description = "JPEG, at most 200 000 bytes (BR-INV-019)") val thumbnail: DeclaredFile,
)

@Schema(description = "A presigned `PUT`: send the file's bytes to `url` with exactly `headers` (ADR-0019)")
internal data class UploadLink(
    val url: String,
    val headers: Map<String, String>,
)

@Schema(description = "UC-INV-016: one upload id for both parts, and the link of each")
internal data class PhotoUploadResponse(
    val uploadId: UUID,
    @field:Schema(description = "After this the links and the upload id no longer work") val expiresAt: Instant,
    val photo: UploadLink,
    val thumbnail: UploadLink,
)

@Schema(description = "UC-INV-017: the upload whose two files become the product's photo")
internal data class PhotoSetRequest(
    val uploadId: UUID,
)

/**
 * UC-INV-016..018: a product's photo and its thumbnail (BR-INV-019), kept in the file store (`platform.api.files`, ADR-0019). Every
 * change locks the product first, then the files (the store's own order), and releases the former files in the transaction that
 * stops naming them, so a product never names a file the purge may take (`V20261204110000__inv_product_photo`).
 */
@Service
internal class ProductPhotoService(
    private val jdbc: JdbcClient,
    private val files: FileStorage,
    private val products: ProductService,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    private class Current(
        val version: Long,
        val code: String,
        val photoId: UUID?,
        val thumbnailId: UUID?,
    )

    /** UC-INV-016. */
    @Transactional
    fun askUpload(
        productId: UUID,
        photo: DeclaredFile,
        thumbnail: DeclaredFile,
        session: CurrentSession,
    ): PhotoUploadResponse {
        current(productId, lock = false) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND) // E2
        val upload =
            files.prepare(
                PURPOSE,
                productId,
                session.userId,
                listOf(
                    DeclaredPart(PHOTO, photo.contentType, photo.size, PHOTO_POLICY),
                    DeclaredPart(THUMBNAIL, thumbnail.contentType, thumbnail.size, THUMBNAIL_POLICY),
                ), // E3 (BR-INV-019)
            )
        val link = { part: String -> checkNotNull(upload.parts[part]).let { UploadLink(it.url, it.headers) } }
        return PhotoUploadResponse(upload.uploadId, upload.expiresAt, link(PHOTO), link(THUMBNAIL))
    }

    /** UC-INV-017. */
    @Transactional
    fun set(
        productId: UUID,
        expectedVersion: Long,
        uploadId: UUID,
        session: CurrentSession,
    ): ProductResponse {
        val current = locked(productId, expectedVersion) // E2
        val attached = files.attach(uploadId, PURPOSE, productId, session.userId, POLICIES) // E3, E4, E5
        val photo = checkNotNull(attached[PHOTO]).id
        val thumbnail = checkNotNull(attached[THUMBNAIL]).id
        files.release(listOfNotNull(current.photoId, current.thumbnailId)) // A1
        write(productId, current, photo, thumbnail, session)
        return products.get(productId, session)
    }

    /** UC-INV-018. */
    @Transactional
    fun remove(
        productId: UUID,
        expectedVersion: Long,
        session: CurrentSession,
    ): ProductResponse {
        val current = locked(productId, expectedVersion) // E2
        if (current.photoId != null) {
            files.release(listOfNotNull(current.photoId, current.thumbnailId))
            write(productId, current, null, null, session)
        } // A1: no photo, nothing changes
        return products.get(productId, session)
    }

    private fun locked(
        productId: UUID,
        expectedVersion: Long,
    ): Current {
        val current = current(productId, lock = true) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        if (current.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to current.version))
        return current
    }

    private fun write(
        productId: UUID,
        current: Current,
        photo: UUID?,
        thumbnail: UUID?,
        session: CurrentSession,
    ) {
        val updated =
            jdbc
                .sql(
                    "UPDATE product SET photo_file_id = :photo, photo_thumbnail_id = :thumbnail, updated_at = :at, updated_by = :by, " +
                        "version = version + 1 WHERE tenant_id = :tenant AND id = :id AND version = :version",
                ).param("photo", photo)
                .param("thumbnail", thumbnail)
                .param("at", clock.instant().toSqlTimestamp())
                .param("by", session.userId)
                .param("tenant", TenantContext.require())
                .param("id", productId)
                .param("version", current.version)
                .update()
        check(updated == 1) { "the product was locked, so the conditional update must find it" }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "product.update",
                entityType = ProductService.ENTITY,
                entityId = productId,
                before = mapOf("code" to current.code, "photo" to current.photoId),
                after = mapOf("code" to current.code, "photo" to photo),
            ),
        )
    }

    private fun current(
        productId: UUID,
        lock: Boolean,
    ): Current? =
        jdbc
            .sql(
                "SELECT version, code, photo_file_id, photo_thumbnail_id FROM product WHERE tenant_id = :tenant AND id = :id" +
                    if (lock) " FOR UPDATE" else "",
            ).param("tenant", TenantContext.require())
            .param("id", productId)
            .query { rs, _ ->
                Current(
                    rs.getLong("version"),
                    rs.getString("code"),
                    rs.getObject("photo_file_id", UUID::class.java),
                    rs.getObject("photo_thumbnail_id", UUID::class.java),
                )
            }.optional()
            .orElse(null)

    companion object {
        const val PURPOSE = "product-photo"
        const val PHOTO = "photo"
        const val THUMBNAIL = "thumbnail"
        const val PHOTO_MAX = 10_000_000L
        const val THUMBNAIL_MAX = 200_000L

        /** BR-INV-019. */
        val PHOTO_POLICY = FilePolicy(setOf(FileStorage.JPEG, FileStorage.PNG, FileStorage.WEBP), PHOTO_MAX)
        val THUMBNAIL_POLICY = FilePolicy(setOf(FileStorage.JPEG), THUMBNAIL_MAX)
        val POLICIES = linkedMapOf(PHOTO to PHOTO_POLICY, THUMBNAIL to THUMBNAIL_POLICY)
    }
}

/** UC-INV-016..018. */
@RestController
@Tag(name = "INV")
internal class ProductPhotoController(
    private val photos: ProductPhotoService,
) {
    @RequiresPermission(InvPermissions.PRODUCT_UPDATE)
    @PostMapping("/api/v1/products/{id}/photo/uploads")
    @Operation(
        operationId = "askProductPhotoUpload",
        summary = "UC-INV-016: Ask to upload a product's photo",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The upload id and a presigned PUT per part",
                content = [Content(schema = Schema(implementation = PhotoUploadResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = PhotoUploadRequest::class))])
    fun askUpload(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<PhotoUploadResponse> {
        val productId = uuid(id)
        val fields = JsonBody.of(body, PHOTO, THUMBNAIL)
        val photo = fields.nested(PHOTO, CONTENT_TYPE, SIZE)?.let { declared(it) }
        val thumbnail = fields.nested(THUMBNAIL, CONTENT_TYPE, SIZE)?.let { declared(it) }
        fields.validate()
        return ResponseEntity
            .status(HttpStatus.CREATED)
            .body(photos.askUpload(productId, checkNotNull(photo), checkNotNull(thumbnail), session))
    }

    @RequiresPermission(InvPermissions.PRODUCT_UPDATE)
    @PutMapping("/api/v1/products/{id}/photo")
    @Operation(operationId = "setProductPhoto", summary = "UC-INV-017: Set a product's photo")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = PhotoSetRequest::class))])
    fun set(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<ProductResponse> {
        val productId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        val fields = JsonBody.of(body, UPLOAD_ID)
        val uploadId = fields.uuid(UPLOAD_ID)
        fields.validate()
        return answer(photos.set(productId, version, checkNotNull(uploadId), session))
    }

    @RequiresPermission(InvPermissions.PRODUCT_UPDATE)
    @DeleteMapping("/api/v1/products/{id}/photo")
    @Operation(operationId = "removeProductPhoto", summary = "UC-INV-018: Remove a product's photo")
    fun remove(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<ProductResponse> {
        val productId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        return answer(photos.remove(productId, version, session))
    }

    private fun declared(fields: JsonBody): DeclaredFile? {
        val type = fields.string(CONTENT_TYPE, required = true, maxLength = 100, singleLine = true)
        val size = fields.integer(SIZE, min = 1, max = Long.MAX_VALUE)
        return if (type != null && size != null) DeclaredFile(type, size) else null
    }

    private fun answer(product: ProductResponse): ResponseEntity<ProductResponse> =
        ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(product.version)).body(product)

    /** A path id that is not a UUID is a product that does not exist. */
    private fun uuid(text: String): UUID = JsonBody.parseUuid(text) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private companion object {
        const val PHOTO = "photo"
        const val THUMBNAIL = "thumbnail"
        const val CONTENT_TYPE = "contentType"
        const val SIZE = "size"
        const val UPLOAD_ID = "uploadId"
        const val IF_MATCH_TEXT = "The product's version, as its `ETag` gave it"
    }
}
