package com.bbacore.payroll.prl.hr

import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.files.FileStorage
import com.bbacore.platform.api.files.StoredFile
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.tenant.TenantTransaction
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import tools.jackson.databind.JsonNode
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID

/**
 * What the proof's copy step left for the movement's own transaction (BR-PRL-073): nothing to attach, the copy the server made, or the
 * refusal that step met, thrown where the transaction would have attached the upload (so a body's own errors are still answered first,
 * and a replay of a recorded request never reaches it).
 */
internal sealed interface ProofCopy {
    data object None : ProofCopy

    class Failed(
        val failure: ApiException,
    ) : ProofCopy

    class Copied(
        val upload: StoredFile,
        val copy: StoredFile,
        val key: String,
        val movementId: UUID?,
        val employeeId: UUID?,
    ) : ProofCopy

    /** The server's copy the movement is to keep. */
    fun stored(): StoredFile =
        when (this) {
            is Copied -> copy
            is Failed -> throw failure
            None -> throw ApiException(GenericErrorCode.FILE_UPLOAD_NOT_FOUND)
        }
}

/**
 * BR-PRL-073, UC-PRL-103, UC-PRL-104: the proof a suspension keeps is a server-owned copy of the client's upload. The client holds a
 * presigned `PUT` for its upload (ADR-0019) until it expires and could overwrite the object after the store checked it, so the movement
 * never names the upload. Before the movement's transaction (never inside one, so none is held across the copy): a short transaction
 * attaches the upload (the store reads it back and checks its size and type), the object is streamed into a file of the server's, the
 * file's signature is checked again against the type declared (the bytes read now are not the bytes checked then), and
 * `FileStorage.put` stores that file as the proof's own object, under a key no client holds a link for. After the movement's
 * transaction ([finish]): the client's upload is released, and the copy too unless a movement names it. The upload is spent from the
 * attach on, whatever the movement's transaction answers: the client asks for another.
 */
@Component
internal class SuspensionProofCopier(
    private val storage: FileStorage,
    private val hasher: SuspensionProofHasher,
    private val tenants: TenantTransaction,
    private val store: MovementStore,
) {
    /** UC-PRL-103: the copy for a new suspension, when the body names an upload and is not a draft. */
    fun forRecord(
        body: JsonNode?,
        session: CurrentSession,
    ): ProofCopy {
        val uploadId = uploadOf(body) ?: return ProofCopy.None
        return copy(uploadId, null, uuidOf(body, "employeeId"), session)
    }

    /** UC-PRL-104: the copy for a correction or the completion of a draft, when the movement is a suspension and the body names an upload. */
    fun forUpdate(
        movementId: UUID,
        body: JsonNode?,
        session: CurrentSession,
    ): ProofCopy {
        val uploadId = uploadOf(body) ?: return ProofCopy.None
        val kind = tenants.execute(TenantContext.require()) { store.find(movementId, lock = false)?.kind }
        if (kind != MovementKind.SUSPENSION) return ProofCopy.None
        return copy(uploadId, movementId, null, session)
    }

    private fun copy(
        uploadId: UUID,
        movementId: UUID?,
        employeeId: UUID?,
        session: CurrentSession,
    ): ProofCopy {
        val tenant = TenantContext.require()
        var upload: StoredFile? = null
        var copy: StoredFile? = null
        try {
            val attached =
                tenants.execute(tenant) {
                    checkNotNull(
                        storage.attach(
                            uploadId,
                            SuspensionProof.PURPOSE,
                            session.userId,
                            session.userId,
                            mapOf(SuspensionProof.PART to SuspensionProof.POLICY),
                        )[SuspensionProof.PART],
                    )
                }
            upload = attached
            val temporary = Files.createTempFile("suspension-proof-", ".bin")
            try {
                val link =
                    tenants.execute(tenant) { storage.downloadLinks(listOf(attached.id))[attached.id] }
                        ?: throw ApiException(GenericErrorCode.SERVICE_UNAVAILABLE, headers = mapOf("Retry-After" to "5"))
                if (!hasher.copy(link.url, SuspensionProof.MAX_SIZE, temporary)) throw tooLarge()
                if (!signatureMatches(temporary, attached.contentType)) throw notAllowed()
                val stored =
                    storage.put(
                        tenant,
                        SuspensionProof.PURPOSE,
                        session.userId,
                        session.userId,
                        SuspensionProof.PART,
                        attached.contentType,
                        temporary,
                    )
                copy = stored
                return ProofCopy.Copied(
                    attached,
                    stored,
                    SuspensionProof.key(tenant, session.userId, stored.id),
                    movementId,
                    employeeId,
                )
            } finally {
                Files.deleteIfExists(temporary)
            }
        } catch (failure: ApiException) {
            release(tenant, listOfNotNull(upload?.id, copy?.id))
            return ProofCopy.Failed(failure)
        } catch (failure: Exception) {
            release(tenant, listOfNotNull(upload?.id, copy?.id))
            throw failure
        }
    }

    /**
     * After the movement's transaction, committed or not, answered or lost: the client's upload is spent and released; the copy is
     * released unless a movement of the company names it (a recorded movement whose acknowledgement was lost keeps its proof).
     */
    fun finish(proof: ProofCopy) {
        if (proof !is ProofCopy.Copied) return
        val tenant = TenantContext.require()
        val named =
            try {
                tenants.execute(tenant) { store.namesProof(proof.key, proof.movementId, proof.employeeId) }
            } catch (_: Exception) {
                true
            }
        release(tenant, listOfNotNull(proof.upload.id, proof.copy.id.takeUnless { named }))
    }

    /** Best effort, in its own transaction: a file left attached is harmless (no movement names it, nothing serves it). */
    private fun release(
        tenant: UUID,
        fileIds: List<UUID>,
    ) {
        if (fileIds.isEmpty()) return
        try {
            tenants.execute(tenant) { storage.release(fileIds) }
        } catch (failure: Exception) {
            log.warn("The suspension proof's files were not released: {}", failure.javaClass.simpleName)
        }
    }

    private fun uploadOf(body: JsonNode?): UUID? {
        if (body == null || !body.isObject) return null
        if (body.get("draft")?.let { it.isBoolean && it.booleanValue() } == true) return null
        return uuidOf(body, "uploadId")
    }

    private fun uuidOf(
        body: JsonNode?,
        field: String,
    ): UUID? {
        val value = body?.get(field)
        if (value == null || !value.isString) return null
        return try {
            UUID.fromString(value.stringValue())
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    /** The first bytes of the copy against the declared type (the same signatures the store reads at the attach). */
    private fun signatureMatches(
        file: Path,
        contentType: String,
    ): Boolean {
        val head = Files.newInputStream(file).use { it.readNBytes(HEAD) }
        val signature =
            when (contentType) {
                FileStorage.PDF -> PDF
                FileStorage.JPEG -> JPEG
                FileStorage.PNG -> PNG
                else -> return false
            }
        return head.size >= signature.size && signature.indices.all { head[it] == signature[it] }
    }

    private fun tooLarge() =
        ApiException(
            GenericErrorCode.FILE_TOO_LARGE,
            mapOf(
                "part" to SuspensionProof.PART,
                "max" to SuspensionProof.MAX_SIZE,
            ),
        )

    private fun notAllowed() =
        ApiException(
            GenericErrorCode.FILE_TYPE_NOT_ALLOWED,
            mapOf("part" to SuspensionProof.PART, "allowed" to SuspensionProof.POLICY.allowedTypes.sorted()),
        )

    private companion object {
        const val HEAD = 8
        val PDF = "%PDF-".toByteArray(Charsets.US_ASCII)
        val JPEG = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())
        val PNG = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)
        val log = LoggerFactory.getLogger(SuspensionProofCopier::class.java)
    }
}
