package com.bbacore.payroll.prl.hr

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.UuidV7
import com.bbacore.numbering.api.NumberSequences
import com.bbacore.payroll.prl.FileField
import com.bbacore.payroll.prl.FileStatus
import com.bbacore.payroll.prl.LabourFileService
import com.bbacore.payroll.prl.PayFrequency
import com.bbacore.payroll.prl.PrlErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.files.DeclaredPart
import com.bbacore.platform.api.files.FilePolicy
import com.bbacore.platform.api.files.FileStorage
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.dao.DuplicateKeyException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.JsonNode
import java.time.Clock
import java.time.LocalDate
import java.util.UUID

/** The suspension proof's file policy and its key (BR-PRL-073, ADR-0019): owned by `payroll`, kept with its movement. */
internal object SuspensionProof {
    const val PURPOSE = "payroll-suspension-proof"
    const val PART = "file"
    const val MAX_SIZE = 1_048_576L
    val POLICY = FilePolicy(setOf(FileStorage.PDF, FileStorage.JPEG, FileStorage.PNG), MAX_SIZE)

    /** The register's key of the file: `t/<tenant>/<purpose>/<owner>/<file>` (the check `stored_file_key_ck`). */
    fun key(
        tenant: UUID,
        owner: UUID,
        fileId: UUID,
    ): String = "t/$tenant/$PURPOSE/$owner/$fileId"

    /** The file id a [key] ends with, or null for a key of another shape. */
    fun fileId(key: String): UUID? = JsonBody.parseUuid(key.substringAfterLast('/'))

    fun extension(mime: String): String =
        when (mime) {
            FileStorage.PDF -> "pdf"
            FileStorage.JPEG -> "jpg"
            else -> "png"
        }
}

/**
 * UC-PRL-102, UC-PRL-103, UC-PRL-104 (a suspension), UC-PRL-108 (V338 HR-1 stage 2; BR-PRL-071, BR-PRL-073, BR-PRL-078): an IGSS
 * suspension is recorded in the open fortnight it overlaps, with its dates, document reference, backed salary adjustment and proof
 * file; corrected, withdrawn and discarded like the other movements ([MovementService] dispatches). It registers only: what the run does
 * with it is T-PRL-RUN's. The proof object's key is never answered, audited or logged.
 */
@Service
internal class SuspensionService(
    private val store: MovementStore,
    private val views: MovementViews,
    private val files: LabourFileService,
    private val window: MovementWindow,
    private val numbers: NumberSequences,
    private val storage: FileStorage,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    // ---- UC-PRL-102 ---------------------------------------------------------------------------------------------------------

    /** Asks the store for one upload of the proof, owned by the person (UC-PRL-103 attaches it). */
    @Transactional
    fun askUpload(
        file: SuspensionProofFile,
        session: CurrentSession,
    ): SuspensionProofUploadResponse {
        val upload =
            storage.prepare(
                SuspensionProof.PURPOSE,
                session.userId,
                session.userId,
                listOf(DeclaredPart(SuspensionProof.PART, file.contentType, file.size, SuspensionProof.POLICY)),
            ) // E2
        val link = checkNotNull(upload.parts[SuspensionProof.PART])
        return SuspensionProofUploadResponse(upload.uploadId, upload.expiresAt, SuspensionProofUploadLink(link.url, link.headers))
    }

    // ---- UC-PRL-103 ---------------------------------------------------------------------------------------------------------

    private class Input(
        val draft: Boolean,
        val employeeId: UUID?,
        val from: LocalDate?,
        val to: LocalDate?,
        val reference: String?,
        val uploadId: UUID?,
        val adjustment: Long,
        val proofName: String?,
        val typed: Map<String, Any?>,
    )

    private class Proof(
        val key: String,
        val name: String,
        val mime: String,
        val size: Long,
    )

    @Transactional
    fun record(
        body: JsonNode?,
        session: CurrentSession,
    ): MovementRow {
        val input = read(body, withEmployee = true, uploadRequired = true)
        val employeeId = checkNotNull(input.employeeId)
        val file =
            files.rowOf(employeeId) ?: throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors = listOf(FieldError(EMPLOYEE_ID, FieldErrorCode.REFERENCE_NOT_FOUND)),
            )
        requireActive(file.status)
        val id = UuidV7.generate(clock.instant())
        if (input.draft) {
            checkNoLive(employeeId)
            val typed = mapOf("status" to MovementStatus.BORRADOR.name, "draft_data" to input.typed)
            return insert(id, numberNext(), employeeId, typed, input.draft, session)
        }
        val frequency = PayFrequency.valueOf(file.values[FileField.FREQUENCY] as String)
        val fortnight = window.resolve(checkNotNull(input.from), frequency, file.hireDate, checkNotNull(input.to))
        val locked = checkNotNull(files.lockedRow(employeeId))
        requireActive(locked.status)
        checkNoLive(employeeId)
        checkAdjustment(employeeId, input.adjustment)
        val attached = attach(checkNotNull(input.uploadId), session)
        val number = numberNext()
        val proof = proofOf(attached, input.proofName, number, session)
        val values = placement(fortnight.periodId, frequency, input, proof) + mapOf("status" to MovementStatus.REGISTRADA.name)
        return insert(id, number, employeeId, values, input.draft, session)
    }

    private fun insert(
        id: UUID,
        number: String,
        employeeId: UUID,
        extra: Map<String, Any?>,
        draft: Boolean,
        session: CurrentSession,
    ): MovementRow {
        val now = clock.instant().toSqlTimestamp()
        try {
            store.insert(
                mapOf(
                    "id" to id,
                    "tenant_id" to TenantContext.require(),
                    "number" to number,
                    "kind" to MovementKind.SUSPENSION.name,
                    "payroll_employee_id" to employeeId,
                    "revision" to 1,
                    "recorded_by" to session.userId,
                    "created_at" to now,
                    "created_by" to session.userId,
                    "updated_at" to now,
                    "updated_by" to session.userId,
                ) + extra,
            )
        } catch (duplicate: DuplicateKeyException) {
            if (duplicate.mostSpecificCause.message?.contains("payroll_movement_live_uq") == true) throw pending(employeeId)
            throw duplicate
        }
        val row = checkNotNull(store.find(id, lock = false))
        write("payroll_movement.create", row, null, session, mapOf("draft" to draft))
        return row
    }

    // ---- UC-PRL-104 (a suspension) ------------------------------------------------------------------------------------------

    /** The caller has checked the recorder, the status and the version (`MovementService`). */
    fun update(
        seen: MovementRow,
        expected: Long,
        body: JsonNode?,
        session: CurrentSession,
    ): MovementRow {
        val input = read(body, withEmployee = false, uploadRequired = false)
        if (input.draft) {
            if (seen.status != MovementStatus.BORRADOR) throw draftRefused()
            val row = lockedAgain(seen, expected)
            store.update(row, mapOf("draft_data" to input.typed), session.userId)
            return reread(row, "payroll_movement.update", session, emptyMap())
        }
        val fileId = checkNotNull(seen.employeeId)
        val file = checkNotNull(files.rowOf(fileId))
        val frequency = PayFrequency.valueOf(file.values[FileField.FREQUENCY] as String)
        if (seen.status == MovementStatus.REGISTRADA) window.requireOpen(checkNotNull(seen.periodId), checkNotNull(seen.frequency))
        requireActive(file.status)
        val fortnight = window.resolve(checkNotNull(input.from), frequency, file.hireDate, checkNotNull(input.to))
        requireActive(checkNotNull(files.lockedRow(fileId)).status)
        val row = lockedAgain(seen, expected)
        checkAdjustment(fileId, input.adjustment)
        val proof: Proof =
            if (input.uploadId != null) {
                proofOf(attach(input.uploadId, session), input.proofName, row.number, session)
            } else if (row.proof != null && row.proofKey != null) {
                // A correction keeps the proof it holds; a name given alone renames it.
                Proof(row.proofKey, input.proofName ?: row.proof.name, row.proof.mime, row.proof.size)
            } else {
                throw ApiException(
                    GenericErrorCode.VALIDATION_FAILED,
                    fieldErrors = listOf(FieldError(UPLOAD_ID, FieldErrorCode.REQUIRED)),
                )
            }
        val values = placement(fortnight.periodId, frequency, input, proof)
        if (row.status == MovementStatus.BORRADOR) {
            store.update(row, values + mapOf("status" to MovementStatus.REGISTRADA.name, "draft_data" to null), session.userId)
        } else {
            store.keepRevision(row, snapshot(row), session.userId)
            store.update(row, values + mapOf("revision" to row.revision + 1), session.userId)
        }
        return reread(row, "payroll_movement.update", session, mapOf("values" to views.auditValues(row)))
    }

    private fun placement(
        periodId: UUID,
        frequency: PayFrequency,
        input: Input,
        proof: Proof,
    ): Map<String, Any?> =
        mapOf(
            "period_id" to periodId,
            "frequency" to frequency.name,
            "effective_from" to input.from,
            "effective_to" to input.to,
            "reference" to input.reference,
            "salary_adjustment" to input.adjustment,
            "proof_key" to proof.key,
            "proof_name" to proof.name,
            "proof_mime" to proof.mime,
            "proof_size" to proof.size,
        )

    /**
     * BR-PRL-078: what a correction leaves in its revision. The replaced proof's object stays attached in the register (nothing
     * releases it); the revision names its file id, never its key.
     */
    private fun snapshot(row: MovementRow): Map<String, Any?> =
        mapOf(
            "status" to row.status.name,
            "periodId" to row.periodId?.toString(),
            "frequency" to row.frequency?.name,
            "effectiveFrom" to row.effectiveFrom?.toString(),
            "effectiveTo" to row.effectiveTo?.toString(),
            "reference" to row.reference,
            "salaryAdjustment" to row.salaryAdjustment,
            "proof" to row.proof?.let { mapOf("name" to it.name, "mime" to it.mime, "size" to it.size) },
            "proofFileId" to row.proofKey?.let { SuspensionProof.fileId(it)?.toString() },
            "values" to views.auditValues(row),
        )

    // ---- UC-PRL-108 ---------------------------------------------------------------------------------------------------------

    /** The link to the proof of a suspension of this company, a withdrawn one included; any other row is not found. */
    @Transactional(readOnly = true)
    fun proof(id: UUID): MovementProofDownload {
        val row = store.find(id, lock = false) ?: throw MovementChecks.notFound()
        val proof = row.proof
        val fileId = row.proofKey?.let { SuspensionProof.fileId(it) }
        if (row.kind != MovementKind.SUSPENSION || proof == null || fileId == null) throw MovementChecks.notFound()
        val link = storage.downloadLinks(listOf(fileId))[fileId] ?: throw MovementChecks.notFound()
        return MovementProofDownload(link.url, link.expiresAt, proof.name, proof.mime, proof.size)
    }

    // ---- the body -----------------------------------------------------------------------------------------------------------

    private fun read(
        body: JsonNode?,
        withEmployee: Boolean,
        uploadRequired: Boolean,
    ): Input {
        val accepted =
            listOfNotNull(
                EMPLOYEE_ID.takeIf { withEmployee },
                DRAFT,
                DATE_FROM,
                DATE_TO,
                REFERENCE,
                UPLOAD_ID,
                SALARY_ADJUSTMENT,
                PROOF_NAME,
            )
        val fields = JsonBody.of(body, *accepted.toTypedArray())
        val node = checkNotNull(body)
        val extra = mutableListOf<FieldError>()
        val draftNode = node.get(DRAFT)
        val draft =
            when {
                draftNode == null || draftNode.isNull -> false
                draftNode.isBoolean -> draftNode.booleanValue()
                else -> false.also { extra += FieldError(DRAFT, FieldErrorCode.INVALID_FORMAT, mapOf("format" to "boolean")) }
            }
        val employeeId = if (withEmployee) fields.uuid(EMPLOYEE_ID) else null
        var from: LocalDate? = null
        var to: LocalDate? = null
        var reference: String? = null
        var uploadId: UUID? = null
        var adjustment = 0L
        var proofName: String? = null
        val typed = linkedMapOf<String, Any?>()
        if (draft) {
            for (name in listOf(DATE_FROM, DATE_TO, REFERENCE, PROOF_NAME)) {
                val value = node.get(name)
                when {
                    value == null || value.isNull -> Unit
                    !value.isString -> extra += FieldError(name, FieldErrorCode.INVALID_FORMAT)
                    JsonBody.hasControlCharacter(value.stringValue()) -> extra += FieldError(name, FieldErrorCode.INVALID_FORMAT)
                    value.stringValue().length > MAX_DRAFT_TEXT ->
                        extra += FieldError(name, FieldErrorCode.TOO_LONG, mapOf("max" to MAX_DRAFT_TEXT))
                    else -> typed[name] = value.stringValue()
                }
            }
            val typedAdjustment = node.get(SALARY_ADJUSTMENT)
            when {
                typedAdjustment == null || typedAdjustment.isNull -> Unit
                !typedAdjustment.isIntegralNumber || !typedAdjustment.canConvertToLong() ->
                    extra += FieldError(SALARY_ADJUSTMENT, FieldErrorCode.INVALID_FORMAT, mapOf("format" to "integer"))
                typedAdjustment.longValue() !in 0..MAX_ADJUSTMENT ->
                    extra += FieldError(SALARY_ADJUSTMENT, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to 0, "max" to MAX_ADJUSTMENT))
                else -> typed[SALARY_ADJUSTMENT] = typedAdjustment.longValue()
            }
            // A draft holds no proof: the file is attached when the draft is completed.
            if (node.get(UPLOAD_ID)?.isNull == false) extra += FieldError(UPLOAD_ID, FieldErrorCode.NOT_ALLOWED_VALUE)
        } else {
            from = fields.date(DATE_FROM)
            to = fields.date(DATE_TO)
            reference =
                fields.string(
                    REFERENCE,
                    required = true,
                    maxLength = MAX_REFERENCE,
                    trim = true,
                    singleLine = true,
                    minLength = MIN_REFERENCE,
                )
            uploadId = if (uploadRequired) fields.uuid(UPLOAD_ID) else fields.optionalUuid(UPLOAD_ID)
            val given = node.get(SALARY_ADJUSTMENT)
            if (given != null && !given.isNull) adjustment = fields.integer(SALARY_ADJUSTMENT, 0, MAX_ADJUSTMENT) ?: 0L
            proofName = fields.string(PROOF_NAME, required = false, maxLength = MAX_PROOF_NAME, trim = true, singleLine = true)
            if (from != null && to != null && to < from) {
                extra += FieldError(DATE_TO, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to from.toString()))
            }
        }
        val errors =
            try {
                fields.validate()
                extra
            } catch (refused: ApiException) {
                refused.fieldErrors + extra
            }
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
        return Input(draft, employeeId, from, to, reference, uploadId, adjustment, proofName, typed)
    }

    // ---- shared -------------------------------------------------------------------------------------------------------------

    /** BR-PRL-073: the backed adjustment is at most the monthly salary in force today (`OUT_OF_RANGE`, `params.max`). */
    private fun checkAdjustment(
        fileId: UUID,
        adjustment: Long,
    ) {
        val salary = files.salaryInForce(fileId, LocalDate.now(clock.withZone(LabourFileService.GUATEMALA)))
        if (adjustment > salary) {
            throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors = listOf(FieldError(SALARY_ADJUSTMENT, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to 0, "max" to salary))),
            )
        }
    }

    /** The store reads the upload back and checks its size and its type from the stored bytes (`FILE_TOO_LARGE`, `FILE_TYPE_NOT_ALLOWED`). */
    private fun attach(
        uploadId: UUID,
        session: CurrentSession,
    ) = checkNotNull(
        storage.attach(
            uploadId,
            SuspensionProof.PURPOSE,
            session.userId,
            session.userId,
            mapOf(SuspensionProof.PART to SuspensionProof.POLICY),
        )[SuspensionProof.PART],
    )

    private fun proofOf(
        stored: com.bbacore.platform.api.files.StoredFile,
        name: String?,
        number: String,
        session: CurrentSession,
    ): Proof =
        Proof(
            key = SuspensionProof.key(TenantContext.require(), session.userId, stored.id),
            name = name ?: "respaldo-${number.lowercase()}.${SuspensionProof.extension(stored.contentType)}",
            mime = stored.contentType,
            size = stored.size,
        )

    private fun numberNext(): String = numbers.next(HireService.SERIES, LocalDate.now(clock.withZone(LabourFileService.GUATEMALA)).year)

    private fun requireActive(status: FileStatus) {
        if (status != FileStatus.ACTIVO) throw ApiException(PrlErrorCode.PRL_EMPLOYEE_NOT_ACTIVE, mapOf("status" to status.name))
    }

    private fun checkNoLive(employeeId: UUID) {
        store.liveOf(employeeId)?.let { throw pending(employeeId, it) }
    }

    private fun pending(
        employeeId: UUID,
        movement: UUID? = null,
    ): ApiException =
        ApiException(PrlErrorCode.PRL_MOVEMENT_PENDING, mapOf("movement" to (movement ?: store.liveOf(employeeId))?.toString()))

    private fun draftRefused() =
        ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = listOf(FieldError(DRAFT, FieldErrorCode.NOT_ALLOWED_VALUE)))

    private fun lockedAgain(
        seen: MovementRow,
        expected: Long,
    ): MovementRow {
        val row = store.find(seen.id, lock = true) ?: throw MovementChecks.notFound()
        MovementChecks.editable(row)
        MovementChecks.version(row, expected)
        return row
    }

    private fun reread(
        before: MovementRow,
        action: String,
        session: CurrentSession,
        extra: Map<String, Any?>,
    ): MovementRow {
        val row = checkNotNull(store.find(before.id, lock = false))
        write(action, row, before, session, extra)
        return row
    }

    /** The audit event: the dates, the reference, the adjustment and the proof's name, type and size; never the proof's key. */
    private fun write(
        action: String,
        row: MovementRow,
        before: MovementRow?,
        session: CurrentSession,
        extra: Map<String, Any?>,
    ) {
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = action,
                entityType = HireService.ENTITY,
                entityId = row.id,
                before = before?.let { mapOf("number" to it.number, "status" to it.status.name, "revision" to it.revision) },
                after =
                    mapOf(
                        "number" to row.number,
                        "kind" to row.kind.name,
                        "status" to row.status.name,
                        "revision" to row.revision,
                        "effectiveFrom" to row.effectiveFrom?.toString(),
                        "effectiveTo" to row.effectiveTo?.toString(),
                        "salaryAdjustment" to row.salaryAdjustment,
                        "proof" to row.proof?.let { mapOf("name" to it.name, "mime" to it.mime, "size" to it.size) },
                        "values" to views.auditValues(row),
                    ) + extra,
            ),
        )
    }

    companion object {
        private const val EMPLOYEE_ID = "employeeId"
        private const val DRAFT = "draft"
        private const val DATE_FROM = "dateFrom"
        private const val DATE_TO = "dateTo"
        private const val REFERENCE = "reference"
        private const val UPLOAD_ID = "uploadId"
        private const val SALARY_ADJUSTMENT = "salaryAdjustment"
        private const val PROOF_NAME = "proofName"
        private const val MIN_REFERENCE = 3
        private const val MAX_REFERENCE = 100
        private const val MAX_PROOF_NAME = 100
        private const val MAX_DRAFT_TEXT = 500

        /** The column's own bound; the application's is the salary in force. */
        private const val MAX_ADJUSTMENT = 1_000_000_000L
    }
}
