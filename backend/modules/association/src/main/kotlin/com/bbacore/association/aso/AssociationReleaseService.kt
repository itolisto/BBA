package com.bbacore.association.aso

import com.bbacore.approval.api.Approvals
import com.bbacore.approval.api.StepKind
import com.bbacore.approval.api.Subject
import com.bbacore.approval.api.SubjectType
import com.bbacore.approval.api.segregationOfDuties
import com.bbacore.platform.api.error.AccessErrorCode
import com.bbacore.platform.api.error.ApiException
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
import org.springframework.dao.DuplicateKeyException
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.nio.file.Files
import java.time.Clock
import java.time.LocalDate
import java.util.UUID

/**
 * UC-ASO-059, UC-ASO-049, UC-ASO-050 and UC-ASO-051 (BR-ASO-019, BR-ASO-020; ADR-0017 amendment 26; ADR-0019): asking to upload the
 * signed pagaré, filing it (which opens the release round), the two signatures of the release and a signer's rejection. Plain SQL.
 *
 * Lock order (the one direction of `V20261219060100__aso_release`, `backend/CLAUDE.md`): the loan `FOR NO KEY UPDATE`, the member
 * `FOR SHARE`, the file store's rows (the confirm's attach in its first transaction; its copy's row in its last), the engine's round and step, then, for the second signature only, the
 * counters of `PR-` then `SD-` (each its own row) and the loan's own update. A signature row is written BEFORE the
 * engine's step (the second signature's `APPROVE` closes the round, and the database writes a signature only while it is open), so the
 * segregation of duties is decided first from the engine's own read of the round (`Approvals.open`): the database would otherwise
 * refuse the barred people with a constraint violation, not `APR_SEGREGATION_OF_DUTIES`. The engine still applies its bars to the step.
 */
@Service
internal class AssociationReleaseService(
    private val jdbc: JdbcClient,
    private val gate: AssociationGate,
    private val journal: AssociationJournal,
    private val store: LoanStore,
    private val numbers: LoanNumbers,
    private val approvals: Approvals,
    private val files: FileStorage,
    private val hasher: PromissoryHasher,
    private val tenants: TenantTransaction,
    private val clock: Clock,
) {
    /** UC-ASO-059: the ticket to send the signed pagaré; nothing changes and nothing is audited. */
    @Transactional
    fun askUpload(
        id: UUID,
        contentType: String,
        size: Long,
        session: CurrentSession,
    ): PromissoryUploadResponse {
        gate.require()
        val row = store.require(id)
        checkCanTakeFile(row)
        val upload = files.prepare(PURPOSE, id, session.userId, listOf(DeclaredPart(PART, contentType, size, POLICY)))
        val target = checkNotNull(upload.parts[PART])
        return PromissoryUploadResponse(upload.uploadId, upload.expiresAt, PromissoryUploadLink(target.url, target.headers))
    }

    /**
     * UC-ASO-049, in three steps, never one transaction, so that the filed pagaré is a copy the server owns (BR-ASO-019): the client
     * keeps a presigned `PUT` for its upload (ADR-0019) until it expires and could overwrite that object after the hash was taken.
     * 1. A short transaction: every check that needs no bytes, and the attach of the client's upload.
     * 2. No transaction: the upload's bytes are streamed into a temporary file while the SHA-256 is computed, and `FileStorage.put`
     *    stores that very file as the loan's own copy, under a key no client holds a link for.
     * 3. A short transaction: the checks again (the loan was free in between), the hash's uniqueness, the round, the loan's move to the
     *    copy, and the release of the client's upload. A refusal anywhere after the attach releases the upload and the copy: the
     *    upload is spent, and the client asks for another.
     */
    fun confirm(
        id: UUID,
        expectedVersion: Long,
        uploadId: UUID,
        signedOn: LocalDate,
        reference: String,
        session: CurrentSession,
    ): AssociationLoanResponse {
        val tenant = TenantContext.require()
        val upload = tenants.execute(tenant) { attachUpload(id, expectedVersion, uploadId, signedOn, reference, session) }
        var copy: StoredFile? = null
        try {
            val temporary = Files.createTempFile("pagare-", ".bin")
            try {
                val link =
                    tenants.execute(tenant) { files.downloadLinks(listOf(upload.id))[upload.id] }
                        ?: throw ApiException(GenericErrorCode.SERVICE_UNAVAILABLE, headers = mapOf("Retry-After" to "5"))
                val hash =
                    hasher.copy(link.url, MAX_SIZE, temporary)
                        ?: throw ApiException(GenericErrorCode.FILE_TOO_LARGE, mapOf("part" to PART, "max" to MAX_SIZE))
                copy = files.put(tenant, PURPOSE, id, session.userId, COPY_PART, upload.contentType, temporary)
                val stored = copy
                return tenants.execute(tenant) { file(id, expectedVersion, upload, stored, hash, signedOn, reference, session) }
            } finally {
                Files.deleteIfExists(temporary)
            }
        } catch (failure: Exception) {
            cleanUp(tenant, id, upload.id, copy?.id)
            throw failure
        }
    }

    /** Step 1 of UC-ASO-049: the checks that need no bytes, then the attach of the client's upload (spent from here on). */
    private fun attachUpload(
        id: UUID,
        expectedVersion: Long,
        uploadId: UUID,
        signedOn: LocalDate,
        reference: String,
        session: CurrentSession,
    ): StoredFile {
        gate.require()
        val row = store.require(id, lock = true)
        checkLoanVersion(row, expectedVersion)
        checkCanTakeFile(row)
        store.memberShared(row.memberId) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        checkSigningDate(row, signedOn)
        checkContractReference(row, reference, id)
        return checkNotNull(files.attach(uploadId, PURPOSE, id, session.userId, mapOf(PART to POLICY))[PART])
    }

    /** Step 3 of UC-ASO-049: the loan is read again, locked, and moves to the server's copy; the client's upload is released. */
    private fun file(
        id: UUID,
        expectedVersion: Long,
        upload: StoredFile,
        copy: StoredFile,
        hash: String,
        signedOn: LocalDate,
        reference: String,
        session: CurrentSession,
    ): AssociationLoanResponse {
        gate.require()
        val row = store.require(id, lock = true)
        // A loan filed meanwhile by another request is "already filed" before anything else.
        checkCanTakeFile(row)
        checkLoanVersion(row, expectedVersion)
        store.memberShared(row.memberId) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        checkSigningDate(row, signedOn)
        checkContractReference(row, reference, id)
        otherLoanHolding(hash, id)?.let { throw ApiException(AsoErrorCode.ASO_PROMISSORY_DUPLICATE, mapOf("folio" to it)) }
        val round = approvals.submit(Subject(SubjectType.ASOC_RELEASE, id), session.userId)
        // The people who made the credit and whoever issued the pagaré are the round's editors, so the engine bars each of them from signing
        // and rejecting; the submitter is barred as such and needs no edit of their own. The database's guard requires every one of them noted.
        (store.authors(id) + listOfNotNull(row.analystId, row.approvedBy, row.promissoryIssuedBy))
            .distinct()
            .filter { it != session.userId }
            .forEach { approvals.recordEdit(round.id, it) }
        val now = clock.instant().toSqlTimestamp()
        try {
            val updated =
                jdbc
                    .sql(
                        "UPDATE association_loan SET status = 'EN_LIBERACION', promissory_file_id = :file, promissory_sha256 = :hash, " +
                            "promissory_uploaded_by = :by, promissory_uploaded_at = :at, signed_on = :signedOn, " +
                            "contract_signed_reference = :reference, release_round_id = :round, " +
                            "updated_at = :at, updated_by = :by, version = version + 1 " +
                            "WHERE tenant_id = :tenant AND id = :id AND version = :version AND status = 'APROBADO'",
                    ).param("file", copy.id)
                    .param("hash", hash)
                    .param("by", session.userId)
                    .param("at", now)
                    .param("signedOn", signedOn)
                    .param("reference", reference)
                    .param("round", round.id)
                    .param("tenant", TenantContext.require())
                    .param("id", id)
                    .param("version", expectedVersion)
                    .update()
            check(updated == 1) { "the loan was locked, so the conditional update must find it" }
        } catch (duplicate: DuplicateKeyException) {
            // The unique indexes are the backstop of the checks above (a concurrent filing). The transaction is aborted: no more reads.
            throw backstop(duplicate)
        }
        files.release(listOf(upload.id))
        journal.record(
            session.userId,
            "association_loan.promissory_upload",
            SUBJECT,
            id,
            mapOf(
                "folio" to row.folio,
                "member" to row.memberNumber,
                "contractNumber" to row.contractNumber,
                "promissoryNumber" to row.promissoryNumber,
                "signedOn" to signedOn,
                "sha256" to hash,
            ),
        )
        return answer(id, session)
    }

    /**
     * What a failed filing leaves: the client's upload is released, and so is the copy unless the loan names it (T2 may have committed
     * and its acknowledgement been lost: then the copy is the loan's pagaré). A reading that fails keeps the copy. Best effort, each
     * in its own transaction: a file left attached is harmless (never served unless a loan names it).
     */
    internal fun cleanUp(
        tenant: UUID,
        loanId: UUID,
        uploadId: UUID,
        copyId: UUID?,
    ) {
        val keepCopy =
            copyId != null &&
                try {
                    tenants.execute(tenant) { store.require(loanId).promissoryFileId == copyId }
                } catch (_: Exception) {
                    true
                }
        try {
            tenants.execute(tenant) { files.release(listOfNotNull(uploadId, copyId.takeUnless { keepCopy })) }
        } catch (failure: Exception) {
            log.warn("The filed pagaré's files were not released: {}", failure.javaClass.simpleName)
        }
    }

    /**
     * UC-ASO-050: a seat's signature; the second one authorises the loan. The stored pagaré is hashed with no transaction open and no lock
     * held (a slow store must not hold the loan): a first short transaction runs the checks and names the file, the hash is taken, and
     * the second transaction locks the loan, finds it as it was (version and file) and compares the hash with the one filed.
     */
    fun sign(
        id: UUID,
        expectedVersion: Long,
        requestedSeat: String?,
        actReference: String?,
        session: CurrentSession,
    ): AssociationLoanResponse {
        requireSeatHolder(session)
        val tenant = TenantContext.require()
        val fileId = tenants.execute(tenant) { signable(id, expectedVersion, requestedSeat, session).second }
        // The stored pagaré is the one filed (BR-ASO-020): the file is read again before each signature.
        val hash = tenants.execute(tenant) { files.downloadLinks(listOf(fileId))[fileId] }?.let { hasher.hash(it.url, MAX_SIZE) }
        return tenants.execute(tenant) { signLocked(id, expectedVersion, requestedSeat, actReference, fileId, hash, session) }
    }

    /** The checks of a signature that need no lock and no bytes: the seat and the file the loan names. */
    private fun signable(
        id: UUID,
        expectedVersion: Long,
        requestedSeat: String?,
        session: CurrentSession,
        locked: Boolean = false,
    ): Pair<LoanRow, UUID> {
        gate.require()
        val row = store.require(id, lock = locked)
        checkLoanVersion(row, expectedVersion)
        if (row.status != "EN_LIBERACION") throw loanStatusInvalid(row, "RELEASE_SIGN")
        if (locked) store.memberShared(row.memberId) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        val roundId = checkNotNull(row.releaseRoundId) { "a loan in release has its round" }
        val seat = resolveSeat(session, requestedSeat)
        if (seatSigned(roundId, seat)) throw ApiException(AsoErrorCode.ASO_SEAT_ALREADY_SIGNED, mapOf("seat" to seat))
        return row to checkNotNull(row.promissoryFileId)
    }

    private fun signLocked(
        id: UUID,
        expectedVersion: Long,
        requestedSeat: String?,
        actReference: String?,
        hashedFile: UUID,
        hash: String?,
        session: CurrentSession,
    ): AssociationLoanResponse {
        val (row, fileId) = signable(id, expectedVersion, requestedSeat, session, locked = true)
        // The loan is as it was when the file was read (the version is the one asked for, so this holds); otherwise the client retries.
        if (fileId != hashedFile) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to row.version))
        if (hash != row.promissorySha256) throw ApiException(AsoErrorCode.ASO_PROMISSORY_HASH_MISMATCH)
        val roundId = checkNotNull(row.releaseRoundId)
        val seat = resolveSeat(session, requestedSeat)
        // The engine's own bars, read before the signature row is written (see the class's KDoc): the first signature is the VALIDATE
        // step, the second the APPROVE step; the engine applies them again at the step.
        val turn =
            approvals.open(setOf(SubjectType.ASOC_RELEASE), session.userId).first { it.roundId == roundId }
        turn.barredAs?.let { throw segregationOfDuties(turn.next, it) }
        val second = turn.next == StepKind.APPROVE
        // The second signature authorises the loan, and money leaves at its disbursement: the member must still be active (the credit
        // limit is not read again). The member is locked `FOR SHARE` already; the first signature needs no such check.
        if (second) {
            val member = store.memberShared(row.memberId) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
            if (member.status != "ACTIVO") throw ApiException(AsoErrorCode.ASO_MEMBER_NOT_ACTIVE, mapOf("status" to member.status))
        }
        val now = clock.instant().toSqlTimestamp()
        jdbc
            .sql(
                "INSERT INTO association_release_signature (tenant_id, loan_id, round_id, seat, signer, signed_at, act_reference) " +
                    "VALUES (:tenant, :loan, :round, :seat, :signer, :at, :act)",
            ).param("tenant", TenantContext.require())
            .param("loan", id)
            .param("round", roundId)
            .param("seat", seat)
            .param("signer", session.userId)
            .param("at", now)
            .param("act", actReference)
            .update()
        val detail = mutableMapOf<String, Any?>("folio" to row.folio, "member" to row.memberNumber, "seat" to seat)
        if (!second) {
            approvals.validate(roundId, session.userId)
            detail["position"] = FIRST
        } else {
            approvals.approve(roundId, session.userId)
            val loanNumber = numbers.next(LoanSeries.LOAN_NUMBER, clock.today())
            val orderNumber = numbers.next(LoanSeries.ORDER, clock.today())
            val updated =
                jdbc
                    .sql(
                        "UPDATE association_loan SET status = 'AUTORIZADO', loan_number = :loanNumber, order_number = :orderNumber, " +
                            "payee_fingerprint = :fingerprint, released_at = :at, updated_at = :at, updated_by = :by, " +
                            "version = version + 1 " +
                            "WHERE tenant_id = :tenant AND id = :id AND version = :version AND status = 'EN_LIBERACION'",
                    ).param("loanNumber", loanNumber)
                    .param("orderNumber", orderNumber)
                    .param("fingerprint", store.payeeFingerprint(row.memberId))
                    .param("at", now)
                    .param("by", session.userId)
                    .param("tenant", TenantContext.require())
                    .param("id", id)
                    .param("version", expectedVersion)
                    .update()
            check(updated == 1) { "the loan was locked, so the conditional update must find it" }
            detail["position"] = SECOND
            detail["loanNumber"] = loanNumber
            detail["orderNumber"] = orderNumber
        }
        journal.record(session.userId, "association_loan.sign", SUBJECT, id, detail)
        return answer(id, session)
    }

    /** UC-ASO-051: a signer's rejection ends the loan; the plan, the contract, the pagaré and the signed file stay as history. */
    @Transactional
    fun reject(
        id: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): AssociationLoanResponse {
        requireSeatHolder(session)
        gate.require()
        val row = store.require(id, lock = true)
        checkLoanVersion(row, expectedVersion)
        if (row.status != "EN_LIBERACION") throw loanStatusInvalid(row, "RELEASE_REJECT")
        store.memberShared(row.memberId) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        val roundId = checkNotNull(row.releaseRoundId) { "a loan in release has its round" }
        // The engine bars the creator, the authors, the analyst, the approver and whoever filed the pagaré; the first signer may reject.
        approvals.reject(roundId, session.userId, reason)
        val now = clock.instant().toSqlTimestamp()
        val updated =
            jdbc
                .sql(
                    "UPDATE association_loan SET status = 'RECHAZADO', rejected_by = :by, rejected_at = :at, rejection_reason = :reason, " +
                        "updated_at = :at, updated_by = :by, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version AND status = 'EN_LIBERACION'",
                ).param("by", session.userId)
                .param("at", now)
                .param("reason", reason)
                .param("tenant", TenantContext.require())
                .param("id", id)
                .param("version", expectedVersion)
                .update()
        check(updated == 1) { "the loan was locked, so the conditional update must find it" }
        journal.record(
            session.userId,
            "association_loan.release_reject",
            SUBJECT,
            id,
            mapOf("folio" to row.folio, "member" to row.memberNumber, "amount" to row.amount),
            flag = true,
        )
        return answer(id, session)
    }

    // ---------------------------------------------------------------------------------------------------------------

    /** The caller holds one of the three seat codes (UC-ASO-050 E1, UC-ASO-051 E1); the controller asks before reading anything. */
    fun requireSeatHolder(session: CurrentSession) {
        if (RELEASE_SEATS.none { it.second in session.permissions }) throw forbidden(AsoPermissions.RELEASE_SIGN_PRESIDENCY)
    }

    /** UC-ASO-059 E4/E5 and UC-ASO-049 E5/E6: no signed pagaré yet, the loan `APROBADO` with its pagaré issued. */
    private fun checkCanTakeFile(row: LoanRow) {
        if (row.promissoryFileId != null) throw ApiException(AsoErrorCode.ASO_PROMISSORY_ALREADY_FILED)
        if (row.status != "APROBADO" || row.promissoryNumber == null) throw loanStatusInvalid(row, "PROMISSORY_UPLOAD")
    }

    /** BR-ASO-019: from the pagaré's issue date to the planned disbursement date, both inclusive, and not after today in Guatemala. */
    private fun checkSigningDate(
        row: LoanRow,
        signedOn: LocalDate,
    ) {
        val issued = checkNotNull(row.promissoryIssuedOn)
        val today = clock.today()
        if (signedOn.isBefore(issued)) {
            throw ApiException(AsoErrorCode.ASO_SIGNING_DATE_INVALID, mapOf("reason" to "BEFORE_ISSUE", "min" to issued.toString()))
        }
        // Both upper bounds apply: the earlier of today and the planned date is the one the answer names (today when they meet).
        if (signedOn.isAfter(minOf(today, row.disbursedOn))) {
            if (row.disbursedOn.isBefore(today)) {
                throw ApiException(
                    AsoErrorCode.ASO_SIGNING_DATE_INVALID,
                    mapOf("reason" to "AFTER_DISBURSEMENT", "max" to row.disbursedOn.toString()),
                )
            }
            throw ApiException(AsoErrorCode.ASO_SIGNING_DATE_INVALID, mapOf("reason" to "FUTURE", "max" to today.toString()))
        }
    }

    /** BR-ASO-019: the contract's signed reference is not the request's (exactly) and not another loan's. */
    private fun checkContractReference(
        row: LoanRow,
        reference: String,
        id: UUID,
    ) {
        if (reference ==
            row.requestReference
        ) {
            throw ApiException(AsoErrorCode.ASO_CONTRACT_REFERENCE_DUPLICATE, mapOf("reason" to "REQUEST"))
        }
        val other =
            jdbc
                .sql(
                    "SELECT folio FROM association_loan WHERE tenant_id = :tenant AND contract_signed_reference = :reference " +
                        "AND id <> :id " +
                        "ORDER BY folio LIMIT 1",
                ).param("tenant", TenantContext.require())
                .param("reference", reference)
                .param("id", id)
                .query(String::class.java)
                .optional()
                .orElse(null)
        if (other != null) {
            throw ApiException(AsoErrorCode.ASO_CONTRACT_REFERENCE_DUPLICATE, mapOf("reason" to "LOAN", "folio" to other))
        }
    }

    /** The folio of another live loan of the company holding this file's SHA-256 (a loan `RECHAZADO` or `DESCARTADO` is not live). */
    private fun otherLoanHolding(
        hash: String,
        id: UUID,
    ): String? =
        jdbc
            .sql(
                "SELECT folio FROM association_loan WHERE tenant_id = :tenant AND promissory_sha256 = :hash AND id <> :id " +
                    "AND status NOT IN ('RECHAZADO', 'DESCARTADO') ORDER BY folio LIMIT 1",
            ).param("tenant", TenantContext.require())
            .param("hash", hash)
            .param("id", id)
            .query(String::class.java)
            .optional()
            .orElse(null)

    /** The seat the caller signs as: the one named, which they hold, or the only one they hold (BR-ASO-020). */
    private fun resolveSeat(
        session: CurrentSession,
        requested: String?,
    ): String {
        val held = RELEASE_SEATS.filter { it.second in session.permissions }
        if (requested != null) {
            val code = RELEASE_SEATS.first { it.first == requested }.second
            if (code !in session.permissions) throw forbidden(code)
            return requested
        }
        return when (held.size) {
            1 -> held.single().first
            else -> throw ApiException(AsoErrorCode.ASO_SEAT_AMBIGUOUS, mapOf("seats" to held.map { it.first }))
        }
    }

    private fun seatSigned(
        roundId: UUID,
        seat: String,
    ): Boolean =
        jdbc
            .sql(
                "SELECT EXISTS (SELECT 1 FROM association_release_signature " +
                    "WHERE tenant_id = :tenant AND round_id = :round AND seat = :seat)",
            ).param("tenant", TenantContext.require())
            .param("round", roundId)
            .param("seat", seat)
            .query(Boolean::class.java)
            .single()

    /** The constraint that fired decides the answer; nothing is read after the failed statement. */
    private fun backstop(duplicate: DuplicateKeyException): RuntimeException {
        val text = duplicate.message ?: ""
        return when {
            "association_loan_promissory_sha_uq" in text -> ApiException(AsoErrorCode.ASO_PROMISSORY_DUPLICATE)
            "association_loan_contract_signed_uq" in text ->
                ApiException(AsoErrorCode.ASO_CONTRACT_REFERENCE_DUPLICATE, mapOf("reason" to "LOAN"))
            else -> duplicate
        }
    }

    private fun answer(
        id: UUID,
        session: CurrentSession,
    ): AssociationLoanResponse = store.response(store.require(id), detailed = true, links = AsoPermissions.LOAN_READ in session.permissions)

    private fun forbidden(permission: String) = ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to permission))

    companion object {
        const val PURPOSE = "association-promissory-note"
        const val PART = "pagare"

        /** The server's copy's part name: never the upload's, so the database tells the loan's file from a file a client holds a link for. */
        const val COPY_PART = "pagare-copia"
        const val MAX_SIZE = 8_000_000L

        /** BR-ASO-019. */
        val POLICY = FilePolicy(setOf(FileStorage.PDF, FileStorage.JPEG, FileStorage.PNG), MAX_SIZE)

        /** BR-ASO-033, BR-ASO-020: the three seats of the release, each with the code its holders have, in the order the answers list them. */
        val RELEASE_SEATS =
            listOf(
                "PRESIDENCIA" to AsoPermissions.RELEASE_SIGN_PRESIDENCY,
                "VICEPRESIDENCIA" to AsoPermissions.RELEASE_SIGN_VICE_PRESIDENCY,
                "TESORERIA" to AsoPermissions.RELEASE_SIGN_TREASURY,
            )
        private const val SUBJECT = "ASSOCIATION_LOAN"
        private val log = LoggerFactory.getLogger(AssociationReleaseService::class.java)
        private const val FIRST = "FIRST"
        private const val SECOND = "SECOND"
    }
}
