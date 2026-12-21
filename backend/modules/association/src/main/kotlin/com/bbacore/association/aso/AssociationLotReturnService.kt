package com.bbacore.association.aso

import com.bbacore.kernel.UuidV7
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.files.DeclaredPart
import com.bbacore.platform.api.files.FilePolicy
import com.bbacore.platform.api.files.FileStorage
import com.bbacore.platform.api.files.StoredFile
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.tenant.TenantTransaction
import org.slf4j.LoggerFactory
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.nio.file.Files
import java.time.Clock
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID

/**
 * UC-ASO-074 (asking to upload HR's return) and UC-ASO-065 (confirming it) (BR-ASO-025). The confirm is three steps and never one
 * transaction, as the pagaré's filing is (`AssociationReleaseService.confirm`): the client keeps its presigned `PUT` until it expires, so
 * what is read and hashed is the server's own copy.
 * 1. A short transaction: the lot `FOR SHARE`, its state, the entry's date, the attach of the client's upload.
 * 2. No transaction: the upload is streamed into a temporary file while its SHA-256 is computed, the file is stored as the lot's own
 *    copy (part `retorno-copia`) and read cell by cell.
 * 3. A short transaction: the lot again `FOR SHARE`, the checks against the entry, the return's insert (a return with errors is kept),
 *    the audit. A refusal after the attach releases the upload and the copy; a return with errors answers 422 after it commits.
 */
@Service
internal class AssociationLotReturnService(
    private val jdbc: JdbcClient,
    private val gate: AssociationGate,
    private val journal: AssociationJournal,
    private val store: AssociationLotStore,
    private val checks: AsoLotEntryChecks,
    private val files: FileStorage,
    private val hasher: PromissoryHasher,
    private val tenants: TenantTransaction,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(AssociationLotReturnService::class.java)

    /** UC-ASO-074: the ticket to send HR's file; nothing changes and nothing is audited. */
    @Transactional
    fun askUpload(
        id: UUID,
        contentType: String,
        size: Long,
        session: CurrentSession,
    ): AssociationLotUploadResponse {
        gate.require()
        checkTakesReturn(store.require(id))
        val upload = files.prepare(RETURN_PURPOSE, id, session.userId, listOf(DeclaredPart(RETURN_PART, contentType, size, POLICY)))
        val target = checkNotNull(upload.parts[RETURN_PART])
        return AssociationLotUploadResponse(upload.uploadId, upload.expiresAt, AssociationLotUploadLink(target.url, target.headers))
    }

    /**
     * UC-ASO-065. `NOT_SUPPORTED`: the idempotency's transaction is suspended around the whole of it, because the copy is stored by
     * `FileStorage.put`, which never runs inside one (ADR-0019, amendment 3).
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    fun confirm(
        id: UUID,
        request: AssociationLotReturnRequest,
        session: CurrentSession,
    ): AssociationLotReturnResponse {
        val tenant = TenantContext.require()
        val upload = tenants.execute(tenant) { attachUpload(id, request, session) }
        var copy: StoredFile? = null
        val answer =
            try {
                read(tenant, id, request, upload, session) { copy = it }
            } catch (failure: Exception) {
                cleanUp(tenant, id, upload.id, copy?.id)
                throw failure
            }
        if (!answer.clean) {
            throw ApiException(
                AsoErrorCode.ASO_LOT_RETURN_INVALID,
                mapOf(
                    "returnId" to answer.id,
                    "cells" to answer.errors.map { linkedMapOf("cell" to it.cell, "code" to it.code) },
                    "count" to answer.errorCount,
                ),
            )
        }
        return answer
    }

    /** Steps 2 and 3. */
    private fun read(
        tenant: UUID,
        id: UUID,
        request: AssociationLotReturnRequest,
        upload: StoredFile,
        session: CurrentSession,
        copied: (StoredFile) -> Unit,
    ): AssociationLotReturnResponse {
        val temporary = Files.createTempFile("retorno-", ".xlsx")
        try {
            val link =
                tenants.execute(tenant) { files.downloadLinks(listOf(upload.id))[upload.id] }
                    ?: throw ApiException(GenericErrorCode.SERVICE_UNAVAILABLE, headers = mapOf("Retry-After" to "5"))
            val hash =
                hasher.copy(link.url, MAX_SIZE, temporary)
                    ?: throw ApiException(GenericErrorCode.FILE_TOO_LARGE, mapOf("part" to RETURN_PART, "max" to MAX_SIZE))
            val bytes = Files.readAllBytes(temporary)
            val stored = files.put(tenant, RETURN_PURPOSE, id, session.userId, COPY_PART, FileStorage.XLSX, temporary)
            copied(stored)
            return tenants.execute(tenant) { write(id, request, upload, stored, hash, bytes, session) }
        } finally {
            Files.deleteIfExists(temporary)
        }
    }

    private fun attachUpload(
        id: UUID,
        request: AssociationLotReturnRequest,
        session: CurrentSession,
    ): StoredFile {
        gate.require()
        // No lock: `attach` reads the object back from the store, and a lock must not wait on the network. The write (step 3) takes the lot
        // `FOR SHARE` and checks the state and the date again.
        val lot = store.require(id)
        checkTakesReturn(lot)
        checkDate(lot, request.payrollEntryDate)
        return checkNotNull(files.attach(request.uploadId, RETURN_PURPOSE, id, session.userId, mapOf(RETURN_PART to POLICY))[RETURN_PART])
    }

    /** The entry's date is not after today (Guatemala) and not before the lot's month: a field error of the body (E3). */
    private fun checkDate(
        lot: LotRecord,
        date: LocalDate,
    ) {
        if (date.isAfter(clock.today()) || YearMonth.from(date).isBefore(YearMonth.parse(lot.month))) {
            throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors = listOf(FieldError("payrollEntryDate", FieldErrorCode.OUT_OF_RANGE)),
            )
        }
    }

    /** E4, E5: a sent lot with no cancellation waiting takes a return. */
    private fun checkTakesReturn(lot: LotRecord) {
        if (lot.status == "EMITIDO" && !lot.cancelPending) throw ApiException(AsoErrorCode.ASO_LOT_NOT_SENT, mapOf("status" to lot.status))
        if (lot.status != "ENVIADO" || lot.cancelPending) {
            throw ApiException(
                AsoErrorCode.ASO_LOT_STATUS_INVALID,
                listOfNotNull(
                    "status" to lot.status,
                    "action" to "RETURN",
                    ("reason" to "CANCEL_PENDING").takeIf { lot.cancelPending },
                ).toMap(),
            )
        }
    }

    private fun write(
        id: UUID,
        request: AssociationLotReturnRequest,
        upload: StoredFile,
        copy: StoredFile,
        hash: String,
        bytes: ByteArray,
        session: CurrentSession,
    ): AssociationLotReturnResponse {
        gate.require()
        val lot = store.require(id, share = true)
        checkTakesReturn(lot)
        checkDate(lot, request.payrollEntryDate)
        checks.period(request.payrollEntryDate) // BR-ASO-029: a closed month is refused here, not left for the posting queue
        val rows = store.rows(lot).map { store.row(it) }
        val reading = AsoLotReturnReader.read(bytes, lot.number, rows)
        val clean = reading.errors.isEmpty()
        val actual = reading.deductions.sumOf { it.deducted }
        if (clean) {
            checks.date(rows.map { it.loanId }, request.payrollEntryDate)
            checks.reference(lot.id, rows.map { it.loanId }, request.payrollEntryReference)
            checks.hash(lot.id, hash)
            if (actual != request.payrollEntryTotal) {
                throw ApiException(
                    AsoErrorCode.ASO_LOT_TOTAL_MISMATCH,
                    mapOf("expected" to request.payrollEntryTotal, "actual" to actual),
                )
            }
        }
        val returnId = UuidV7.generate(clock.instant())
        jdbc
            .sql(
                "INSERT INTO association_lot_return (id, tenant_id, lot_id, file_id, " +
                    "sha256, payroll_entry_reference, payroll_entry_date, " +
                    "payroll_entry_total, errors, deductions, actual_total, created_at, created_by) VALUES (:id, :tenant, :lot, :file, " +
                    ":hash, :reference, :date, :total, CAST(:errors AS jsonb), CAST(:deductions AS jsonb), :actual, :at, :by)",
            ).param("id", returnId)
            .param("tenant", TenantContext.require())
            .param("lot", id)
            .param("file", copy.id)
            .param("hash", hash)
            .param("reference", request.payrollEntryReference)
            .param("date", request.payrollEntryDate)
            .param("total", request.payrollEntryTotal)
            .param("errors", Json.write(reading.errors.map { linkedMapOf("cell" to it.cell, "code" to it.code) }))
            .param(
                "deductions",
                Json.write(
                    reading.deductions.map {
                        linkedMapOf(
                            "loanId" to it.loanId.toString(),
                            "deducted" to it.deducted,
                            "reason" to it.reason,
                        )
                    },
                ),
            ).param("actual", if (clean) actual else null)
            .param("at", clock.instant().toSqlTimestamp())
            .param("by", session.userId)
            .update()
        files.release(listOf(upload.id))
        journal.record(
            session.userId,
            "association_lot.return",
            SUBJECT,
            id,
            mapOf(
                "number" to lot.number,
                "returnId" to returnId,
                "clean" to clean,
                "errors" to reading.errors.size,
                "reference" to request.payrollEntryReference,
                "total" to request.payrollEntryTotal,
            ),
        )
        // The transaction commits with the return kept, unclean or not; the caller answers the 422 of an unclean one afterwards.
        return response(checkNotNull(store.returns(id).firstOrNull { it.id == returnId }), last = true)
    }

    /** The return as the answer shows it, the first 50 errors and the count whole. */
    internal fun response(
        record: ReturnRecord,
        last: Boolean,
    ): AssociationLotReturnResponse {
        val errors = store.errors(record)
        return AssociationLotReturnResponse(
            record.id,
            record.lotId,
            record.sha256,
            record.reference,
            record.date,
            record.total,
            record.actualTotal,
            errors.size,
            errors.take(AssociationLotStore.MAX_LISTED_ERRORS),
            errors.isEmpty(),
            last,
            record.createdAt,
            record.createdBy,
        )
    }

    /**
     * What a failed confirm leaves: the client's upload is released, and so is the copy unless a return names it (step 3 may have
     * committed and its acknowledgement been lost). Best effort, each in its own transaction.
     */
    private fun cleanUp(
        tenant: UUID,
        lotId: UUID,
        uploadId: UUID,
        copyId: UUID?,
    ) {
        val keepCopy =
            copyId != null &&
                try {
                    tenants.execute(tenant) { store.returns(lotId).any { it.fileId == copyId } }
                } catch (_: Exception) {
                    true
                }
        try {
            tenants.execute(tenant) { files.release(listOfNotNull(uploadId, copyId.takeUnless { keepCopy })) }
        } catch (failure: Exception) {
            log.warn("The return's files were not released: {}", failure.javaClass.simpleName)
        }
    }

    companion object {
        const val SUBJECT = "ASSOCIATION_LOT"
        const val RETURN_PURPOSE = "association-lot-return"
        const val RETURN_PART = "retorno"
        const val COPY_PART = "retorno-copia"
        const val MAX_SIZE = 12_000_000L
        val POLICY = FilePolicy(setOf(FileStorage.XLSX), MAX_SIZE)
    }
}
