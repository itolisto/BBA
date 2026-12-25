package com.bbacore.sales.sal

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditSeverity
import com.bbacore.audit.api.AuditWriter
import com.bbacore.inventory.api.StockDocument
import com.bbacore.inventory.api.StockDocumentType
import com.bbacore.inventory.api.StockEntries
import com.bbacore.ledger.api.DocumentRef
import com.bbacore.ledger.api.DocumentType
import com.bbacore.ledger.api.PostingPurpose
import com.bbacore.ledger.api.Postings
import com.bbacore.ledger.api.VoidedEntry
import com.bbacore.partners.api.Customers
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.tenant.TenantTransaction
import com.bbacore.platform.api.time.BusinessDate
import com.bbacore.sales.api.FelAuthorization
import com.bbacore.sales.api.FelCancellation
import com.bbacore.sales.api.FelCertification
import com.bbacore.sales.api.FelCertifier
import com.bbacore.sales.api.FelDocument
import com.bbacore.sales.api.FelItem
import com.bbacore.sales.api.FelLookup
import com.bbacore.sales.api.FelTimeoutException
import com.bbacore.sales.api.FelUnreachableException
import com.bbacore.treasury.api.BankReferences
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.ObjectProvider
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** The refusals of the stock when a note's goods cannot go out again (sold since, or their value or date no longer fits). */
internal val STOCK_SHORT_CODES = setOf("INV_INSUFFICIENT_STOCK", "INV_RETURN_STOCK_VALUE", "INV_MOVEMENT_BEFORE_LAST")

/** A note's claim on the certifier: [mine] fences every write of the attempt (the sale's outbox rows do the same, ADR-0018). */
internal class NoteClaim(
    val id: UUID,
    val felStatus: FelStatus,
    val unknown: Boolean,
    val attempts: Int,
    val voidReason: String?,
    val mine: Instant,
)

/**
 * The writes that settle a note with the certifier's answer (UC-SAL-038 step 8, UC-SAL-041), each one short transaction that locks the
 * note, then its sale and customer, as the authorisation does. The note is its own queue (`fel_attempts`, `fel_next_attempt_at`,
 * `fel_claimed_until`, `fel_last_error`: the database lets those move with no new version), so a note needs no outbox row: the
 * request tries once after it commits and [SaleNoteFel.runDue] retries from the worker, `find` first when an outcome is unknown.
 */
@Component
internal class SaleNoteFelRecorder(
    private val jdbc: JdbcClient,
    private val postings: Postings,
    private val stock: StockEntries,
    private val customers: Customers,
    private val bankReferences: BankReferences,
    private val audit: AuditWriter,
    private val clock: Clock,
    private val refunds: SaleRefundPayables,
) {
    /** The authorised notes with something to send, due and not held by a live claim, oldest first (`sale_note_fel_open_idx`). */
    @Transactional(readOnly = true)
    fun due(limit: Int): List<UUID> =
        jdbc
            .sql(
                "SELECT id FROM sale_note WHERE tenant_id = :tenant AND status = 'AUTORIZADA' " +
                    "AND fel_status IN ('PENDIENTE', 'ANULACION_PENDIENTE') " +
                    "AND (fel_next_attempt_at IS NULL OR fel_next_attempt_at <= :now) " +
                    "AND (fel_claimed_until IS NULL OR fel_claimed_until < :now) " +
                    "ORDER BY fel_next_attempt_at NULLS FIRST, id LIMIT :limit",
            ).param("tenant", TenantContext.require())
            .param("now", clock.instant().toSqlTimestamp())
            .param("limit", limit)
            .query { rs, _ -> rs.getObject("id", UUID::class.java) }
            .list()

    /** Claims the note for one attempt: null when it has nothing to send, is not due, or another holds it. */
    @Transactional
    fun claim(id: UUID): NoteClaim? {
        val now = clock.instant()
        val until = now.plus(CLAIM)
        return jdbc
            .sql(
                "UPDATE sale_note SET fel_claimed_until = :until, fel_attempts = fel_attempts + 1 WHERE tenant_id = :tenant AND id = :id " +
                    "AND status = 'AUTORIZADA' AND fel_status IN ('PENDIENTE', 'ANULACION_PENDIENTE') " +
                    "AND (fel_claimed_until IS NULL OR fel_claimed_until < :now) " +
                    "AND (fel_next_attempt_at IS NULL OR fel_next_attempt_at <= :now) " +
                    "RETURNING fel_status, fel_last_error, fel_attempts, void_reason, fel_claimed_until",
            ).param("until", until.toSqlTimestamp())
            .param("now", now.toSqlTimestamp())
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ ->
                NoteClaim(
                    id = id,
                    felStatus = FelStatus.valueOf(rs.getString("fel_status")),
                    unknown = rs.getString("fel_last_error") != null,
                    attempts = rs.getInt("fel_attempts"),
                    voidReason = rs.getString("void_reason"),
                    mine = checkNotNull(rs.getTimestamp("fel_claimed_until")).toInstant(),
                )
            }.optional()
            .orElse(null)
    }

    /** The DTE of [id] (an `NCRE`) as the certifier gets it (ADR-0018): one item per line of the note, the sale's DTE as the reference. */
    @Transactional(readOnly = true)
    fun document(id: UUID): FelDocument {
        val tenant = TenantContext.require()
        val note =
            jdbc
                .sql(
                    "SELECT n.number, n.note_date, n.sale_id, n.receiver_nit, n.receiver_id_kind, n.receiver_name, n.vat, n.total, " +
                        "n.type, " +
                        "s.vat_exempt, s.currency FROM sale_note n JOIN sale s ON s.tenant_id = n.tenant_id AND s.id = n.sale_id " +
                        "WHERE n.tenant_id = :tenant AND n.id = :id",
                ).param("tenant", tenant)
                .param("id", id)
                .query { rs, _ ->
                    FelDocument(
                        reference = id,
                        number = rs.getString("number"),
                        date = rs.getObject("note_date", LocalDate::class.java),
                        receiverNit = rs.getString("receiver_nit"),
                        receiverIdKind = rs.getString("receiver_id_kind"),
                        receiverName = rs.getString("receiver_name"),
                        vatExempt = rs.getBoolean("vat_exempt"),
                        currency = rs.getString("currency"),
                        items = emptyList(),
                        total = rs.getLong("total"),
                        vat = rs.getLong("vat"),
                        type = if (rs.getString("type") == "NDV") "NDEB" else "NCRE",
                        relatedReference = rs.getObject("sale_id", UUID::class.java),
                    )
                }.single()
        val items =
            jdbc
                .sql(
                    "SELECT x.line_no, x.amount, x.base, x.vat, l.product_kind, l.description FROM sale_note_line x " +
                        "JOIN sale_line l ON l.tenant_id = x.tenant_id AND l.sale_id = x.sale_id AND l.line_no = x.sale_line_no " +
                        "WHERE x.tenant_id = :tenant AND x.note_id = :id ORDER BY x.line_no",
                ).param("tenant", tenant)
                .param("id", id)
                .query { rs, _ ->
                    FelItem(
                        lineNo = rs.getInt("line_no"),
                        goods = rs.getString("product_kind") != SaleService.SERVICE,
                        description = rs.getString("description") ?: "Línea ${rs.getInt("line_no")}",
                        quantity = ONE,
                        unitPrice = rs.getLong("amount"),
                        discount = 0,
                        base = rs.getLong("base"),
                        vat = rs.getLong("vat"),
                        total = rs.getLong("amount"),
                    )
                }.list()
        return note.copy(items = items)
    }

    /** Gives the claim back after a failed attempt with its error and the next attempt's time (the backoff grows with the attempts). */
    @Transactional
    fun release(
        claim: NoteClaim,
        error: String,
    ): Boolean {
        val now = clock.instant()
        val next = now.plus(Duration.ofSeconds(minOf(MAX_BACKOFF_SECONDS, BACKOFF_SECONDS * claim.attempts.toLong() * claim.attempts)))
        return jdbc
            .sql(
                "UPDATE sale_note SET fel_claimed_until = NULL, fel_last_error = :error, fel_next_attempt_at = :next " +
                    "WHERE tenant_id = :tenant AND id = :id AND fel_claimed_until = :mine",
            ).param("error", error)
            .param("next", next.toSqlTimestamp())
            .param("tenant", TenantContext.require())
            .param("id", claim.id)
            .param("mine", claim.mine.toSqlTimestamp())
            .update() == 1
    }

    /** A claim given back with nothing learned (no DTE found for an unknown outcome): the note keeps its error and next attempt. */
    @Transactional
    fun unclaim(claim: NoteClaim): Boolean =
        jdbc
            .sql(
                "UPDATE sale_note SET fel_claimed_until = NULL WHERE tenant_id = :tenant AND id = :id AND fel_claimed_until = :mine",
            ).param("tenant", TenantContext.require())
            .param("id", claim.id)
            .param("mine", claim.mine.toSqlTimestamp())
            .update() == 1

    private class Locked(
        val number: String,
        val saleId: UUID,
        val customerId: UUID,
        val entryId: UUID,
        val noteDate: LocalDate,
        val authorisedBy: UUID,
        val voidReason: String?,
        val voidRequestedBy: UUID?,
        val felStatus: FelStatus,
        val version: Long,
        val claimedUntil: Instant?,
        val refundPayableAmount: Long,
        val refundPayableAccountId: UUID?,
    )

    /**
     * BR-SAL-043: the goods the note put back go out of stock again, dated today, before its entries are reversed; the stock refuses
     * goods sold since (INV_INSUFFICIENT_STOCK), which leaves the note as it was for the next attempt. Nothing for a note with none.
     */
    private fun takeGoodsOut(
        claim: NoteClaim,
        locked: Locked,
        actor: UUID,
    ) = stock.saleNoteReturnVoid(
        StockDocument(StockDocumentType.SALE_NOTE, claim.id, locked.number),
        clock.instant().atZone(BusinessDate.ZONE).toLocalDate(),
        actor,
    )

    /** The note locked, then its sale and customer (a receipt's order); null when the claim [mine] no longer holds it in [expected]. */
    private fun lock(
        claim: NoteClaim,
        expected: FelStatus,
    ): Locked? {
        val tenant = TenantContext.require()
        val note =
            jdbc
                .sql(
                    "SELECT number, sale_id, customer_id, entry_id, note_date, authorised_by, void_reason, void_requested_by, " +
                        "fel_status, " +
                        "version, fel_claimed_until, refund_payable_amount, refund_payable_account_id FROM sale_note " +
                        "WHERE tenant_id = :tenant AND id = :id AND status = 'AUTORIZADA' " +
                        "FOR NO KEY UPDATE",
                ).param("tenant", tenant)
                .param("id", claim.id)
                .query { rs, _ ->
                    Locked(
                        number = rs.getString("number"),
                        saleId = rs.getObject("sale_id", UUID::class.java),
                        customerId = rs.getObject("customer_id", UUID::class.java),
                        entryId = rs.getObject("entry_id", UUID::class.java),
                        noteDate = rs.getObject("note_date", LocalDate::class.java),
                        authorisedBy = rs.getObject("authorised_by", UUID::class.java),
                        voidReason = rs.getString("void_reason"),
                        voidRequestedBy = rs.getObject("void_requested_by", UUID::class.java),
                        felStatus = FelStatus.valueOf(rs.getString("fel_status")),
                        version = rs.getLong("version"),
                        claimedUntil = rs.getTimestamp("fel_claimed_until")?.toInstant(),
                        refundPayableAmount = rs.getLong("refund_payable_amount"),
                        refundPayableAccountId = rs.getObject("refund_payable_account_id", UUID::class.java),
                    )
                }.optional()
                .orElse(null)
                ?.takeIf { it.felStatus == expected && it.claimedUntil == claim.mine } ?: return null
        jdbc
            .sql("SELECT 1 FROM sale WHERE tenant_id = :tenant AND id = :id FOR NO KEY UPDATE")
            .param("tenant", tenant)
            .param("id", note.saleId)
            .query(Int::class.java)
            .list()
        customers.lock(note.customerId)
        // Slice 15d stage 4 (BR-POS-005): a cash refund's session, after the customer, as a sale issued in Caja takes them, so that a close counting
        // the refund waits for the answer that reverses it (and the reverse).
        jdbc
            .sql(
                "SELECT 1 FROM cash_session WHERE tenant_id = :tenant AND id = " +
                    "(SELECT cash_session_id FROM sale_note WHERE tenant_id = :tenant AND id = :note) FOR NO KEY UPDATE",
            ).param("tenant", tenant)
            .param("note", claim.id)
            .query(Int::class.java)
            .list()
        return note
    }

    private fun update(
        claim: NoteClaim,
        locked: Locked,
        sets: String,
        params: Map<String, Any?>,
    ): Instant {
        val now = clock.instant()
        val updated =
            jdbc
                .sql(
                    "UPDATE sale_note SET $sets, fel_claimed_until = NULL, fel_last_error = NULL, fel_next_attempt_at = NULL, " +
                        "updated_at = :now, version = version + 1 WHERE tenant_id = :tenant AND id = :id AND version = :version",
                ).params(
                    mapOf(
                        "now" to now.toSqlTimestamp(),
                        "tenant" to TenantContext.require(),
                        "id" to claim.id,
                        "version" to locked.version,
                    ) + params,
                ).update()
        check(updated == 1) { "the note was locked, so the conditional update must find it" }
        return now
    }

    /**
     * BR-SAL-050, after the note is `ANULADA` (so that the customer's balance has its total back first): what it had moved to the payable
     * is given back with the reversal of its entry, and a transfer follows when what the sale's money and credit call for changed since.
     */
    private fun settleRefunds(
        claim: NoteClaim,
        locked: Locked,
        reversed: List<VoidedEntry>,
        at: Instant,
        actor: UUID,
        auditActor: AuditActor,
    ) {
        val reversal = reversed.single { it.id == locked.entryId }
        val day = at.atZone(BusinessDate.ZONE).toLocalDate()
        if (locked.refundPayableAmount > 0) {
            refunds.noteGivenBack(
                locked.saleId,
                locked.customerId,
                claim.id,
                locked.refundPayableAmount,
                checkNotNull(locked.refundPayableAccountId),
                reversal.reversalId,
                day,
                actor,
            )
        }
        refunds.settle(
            listOf(locked.saleId),
            DocumentRef(DocumentType.SALE_NOTE, claim.id),
            day,
            reversal.reversalDate,
            actor,
            auditActor,
        )
    }

    /** UC-SAL-038 step 8: the certifier authorised the DTE; the note is booked on the day its entry's month allows (ADR-0023 amendment 3). */
    @Transactional
    fun certified(
        claim: NoteClaim,
        authorization: FelAuthorization,
    ): Boolean {
        val locked = lock(claim, FelStatus.PENDIENTE) ?: return false
        val entryDate = checkNotNull(postings.states(listOf(locked.entryId))[locked.entryId]) { "a note's entry exists" }.date
        update(
            claim,
            locked,
            "fel_status = 'CERTIFICADO', fel_uuid = :uuid, fel_series = :series, fel_number = :felNumber, " +
                "fel_certified_at = :certifiedAt, book_date = :bookDate",
            mapOf(
                "uuid" to authorization.uuid,
                "series" to authorization.series,
                "felNumber" to authorization.number,
                "certifiedAt" to authorization.certifiedAt.toSqlTimestamp(),
                "bookDate" to postings.postingDate(entryDate),
            ),
        )
        audit.write(
            AuditEvent(
                actor = AuditActor.System,
                action = "sale_note.certify",
                entityType = SaleNoteService.ENTITY,
                entityId = claim.id,
                before = mapOf("number" to locked.number, "felStatus" to FelStatus.PENDIENTE.name),
                after =
                    mapOf(
                        "number" to locked.number,
                        "felStatus" to FelStatus.CERTIFICADO.name,
                        "uuid" to authorization.uuid.toString(),
                        "series" to authorization.series,
                        "dteNumber" to authorization.number,
                    ),
            ),
        )
        return true
    }

    /** BR-SAL-043: the certifier rejected the DTE, so the system cancels the note: its entries reversed, `ANULADA` / `RECHAZADO`. */
    @Transactional
    fun rejected(
        claim: NoteClaim,
        code: String,
    ): Boolean = reject(claim, code, keepGoods = false)

    /**
     * BR-SAL-043's terminal outcome: the same rejection when the goods the note put back cannot go out of stock (sold since). The MAIN
     * entry is reversed and the balance given back, the returns and the COST entry stand, and the note is flagged `stock_kept` for the
     * accountant's review. Run by [SaleNoteFel] in a transaction of its own after [rejected] refused for the stock.
     */
    @Transactional
    fun rejectedKeepingGoods(
        claim: NoteClaim,
        code: String,
    ): Boolean = reject(claim, code, keepGoods = true)

    private fun reject(
        claim: NoteClaim,
        code: String,
        keepGoods: Boolean,
    ): Boolean {
        val locked = lock(claim, FelStatus.PENDIENTE) ?: return false
        val reason = if (keepGoods) "Rechazo FEL $code; mercadería conservada" else "Rechazo FEL $code"
        val reversed = reverseEntries(claim, locked, reason, locked.authorisedBy, keepGoods)
        val at =
            update(
                claim,
                locked,
                "status = 'ANULADA', fel_status = 'RECHAZADO', fel_reject_code = :code, void_reason = :reason, voided_at = :now, " +
                    "voided_by = :by, stock_kept = :kept",
                mapOf("code" to code, "reason" to reason, "by" to locked.authorisedBy, "kept" to keepGoods),
            )
        settleRefunds(claim, locked, reversed, at, locked.authorisedBy, AuditActor.System)
        audit.write(
            AuditEvent(
                actor = AuditActor.System,
                action = "sale_note.reject_fel",
                entityType = SaleNoteService.ENTITY,
                entityId = claim.id,
                before = mapOf("number" to locked.number, "felStatus" to FelStatus.PENDIENTE.name),
                after =
                    mapOf(
                        "number" to locked.number,
                        "status" to SaleNoteStatus.ANULADA.name,
                        "felStatus" to FelStatus.RECHAZADO.name,
                        "felCode" to code,
                        "stockKept" to keepGoods,
                    ),
                severity = AuditSeverity.WARNING,
            ),
        )
        return true
    }

    /**
     * What a cancellation does to the books: the goods out of stock again and every live entry reversed, or, for a note that keeps
     * its goods, only its MAIN entry reversed (the COST entry and the returns stand). Either way the note is `ANULADA` afterwards, so
     * a bank refund's reference is freed (BR-TRE-018); a note that holds none releases nothing.
     */
    private fun reverseEntries(
        claim: NoteClaim,
        locked: Locked,
        reason: String,
        actor: UUID,
        keepGoods: Boolean,
    ): List<VoidedEntry> {
        val document = DocumentRef(DocumentType.SALE_NOTE, claim.id)
        val reversed =
            if (keepGoods) {
                postings.voidPurposes(document, setOf(PostingPurpose.MAIN), reason, actor)
            } else {
                takeGoodsOut(claim, locked, actor)
                postings.voidFor(document, reason, actor)
            }
        bankReferences.release(document, actor)
        return reversed
    }

    /** UC-SAL-041: the certifier cancelled the DTE, so the note is cancelled: its entry reversed, `ANULADA` / `ANULADO`. */
    @Transactional
    fun cancelled(
        claim: NoteClaim,
        cancelledAt: Instant,
    ): Boolean = cancel(claim, cancelledAt, keepGoods = false)

    /** BR-SAL-043's terminal outcome for a cancellation whose goods cannot go out of stock again: see [rejectedKeepingGoods]. */
    @Transactional
    fun cancelledKeepingGoods(
        claim: NoteClaim,
        cancelledAt: Instant,
    ): Boolean = cancel(claim, cancelledAt, keepGoods = true)

    private fun cancel(
        claim: NoteClaim,
        cancelledAt: Instant,
        keepGoods: Boolean,
    ): Boolean {
        val locked = lock(claim, FelStatus.ANULACION_PENDIENTE) ?: return false
        val person = checkNotNull(locked.voidRequestedBy) { "a pending cancellation names who asked it" }
        val reversed = reverseEntries(claim, locked, checkNotNull(locked.voidReason), person, keepGoods)
        val at =
            update(
                claim,
                locked,
                "status = 'ANULADA', fel_status = 'ANULADO', fel_cancelled_at = :cancelledAt, voided_at = :now, voided_by = :by, " +
                    "stock_kept = :kept",
                mapOf("cancelledAt" to cancelledAt.toSqlTimestamp(), "by" to person, "kept" to keepGoods),
            )
        settleRefunds(claim, locked, reversed, at, person, AuditActor.User(person))
        audit.write(
            AuditEvent(
                actor = AuditActor.User(person),
                action = "sale_note.void",
                entityType = SaleNoteService.ENTITY,
                entityId = claim.id,
                before = mapOf("number" to locked.number, "felStatus" to FelStatus.ANULACION_PENDIENTE.name),
                after =
                    mapOf(
                        "number" to locked.number,
                        "status" to SaleNoteStatus.ANULADA.name,
                        "felStatus" to FelStatus.ANULADO.name,
                        "reason" to locked.voidReason,
                        "stockKept" to keepGoods,
                    ),
                severity = AuditSeverity.CRITICAL,
            ),
        )
        return true
    }

    /**
     * Whether the goods the note put back can go out of stock now, the products locked as [takeGoodsOut] locks them. The stock's
     * refusal (one of [STOCK_SHORT_CODES]) is the caller's to read, so it is asked in a transaction of its own that writes nothing.
     */
    @Transactional(readOnly = true)
    fun goodsCanLeave(claim: NoteClaim) {
        val number =
            jdbc
                .sql("SELECT number FROM sale_note WHERE tenant_id = :tenant AND id = :id")
                .param("tenant", TenantContext.require())
                .param("id", claim.id)
                .query(String::class.java)
                .single()
        stock.saleNoteReturnVoidable(
            StockDocument(StockDocumentType.SALE_NOTE, claim.id, number),
            clock.instant().atZone(BusinessDate.ZONE).toLocalDate(),
        )
    }

    /** The certifier refused the cancellation: back to `CERTIFICADO` with its code, the request cleared. */
    @Transactional
    fun cancelRefused(
        claim: NoteClaim,
        code: String,
    ): Boolean {
        val locked = lock(claim, FelStatus.ANULACION_PENDIENTE) ?: return false
        update(
            claim,
            locked,
            "fel_status = 'CERTIFICADO', fel_cancel_refusal_code = :code, void_reason = NULL, void_requested_at = NULL, " +
                "void_requested_by = NULL",
            mapOf("code" to code),
        )
        audit.write(
            AuditEvent(
                actor = AuditActor.System,
                action = "sale_note.void_refused",
                entityType = SaleNoteService.ENTITY,
                entityId = claim.id,
                before = mapOf("number" to locked.number, "felStatus" to FelStatus.ANULACION_PENDIENTE.name),
                after = mapOf("number" to locked.number, "felStatus" to FelStatus.CERTIFICADO.name, "felCode" to code),
                severity = AuditSeverity.WARNING,
            ),
        )
        return true
    }

    private companion object {
        val CLAIM: Duration = Duration.ofSeconds(60)
        const val ONE = 1_000L
        const val BACKOFF_SECONDS = 30L
        const val MAX_BACKOFF_SECONDS = 3_600L
    }
}

/**
 * The note's attempts at the certifier (ADR-0018 as the notes use it): one right after the authorisation or the cancellation's
 * request commits, and the worker's from [runDue], each claimed on the note itself, each call made with no transaction open, `find`
 * before anything is sent again when the last outcome is unknown. Nothing here throws to the caller: a failure leaves the note
 * pending with its error and its next attempt, so the month stays held (BR-PER-005) until the certifier answers.
 */
@Component
internal class SaleNoteFel(
    private val certifiers: ObjectProvider<FelCertifier>,
    private val recorder: SaleNoteFelRecorder,
    private val tenantTransaction: TenantTransaction,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(SaleNoteFel::class.java)

    /** One attempt on [noteId] of [tenant]. */
    fun attempt(
        tenant: UUID,
        noteId: UUID,
    ) {
        val certifier = certifiers.ifAvailable ?: return
        try {
            val claim = tenantTransaction.execute(tenant) { recorder.claim(noteId) } ?: return
            when (claim.felStatus) {
                FelStatus.PENDIENTE -> certify(tenant, certifier, claim)
                FelStatus.ANULACION_PENDIENTE -> cancel(tenant, certifier, claim)
                else -> Unit
            }
        } catch (failure: RuntimeException) {
            log.error("FEL notes: note {} failed ({})", noteId, failure.javaClass.simpleName)
        }
    }

    /** The worker's pass over one company: the due notes, oldest first (up to [BATCH]). */
    fun runDue(tenant: UUID): Int {
        if (certifiers.ifAvailable == null) return 0
        val due = tenantTransaction.execute(tenant) { recorder.due(BATCH) }
        due.forEach { attempt(tenant, it) }
        return due.size
    }

    private fun certify(
        tenant: UUID,
        certifier: FelCertifier,
        claim: NoteClaim,
    ) {
        try {
            if (claim.unknown) {
                when (val lookup = certifier.find(claim.id)) {
                    is FelLookup.Valid -> {
                        record(tenant, claim) { recorder.certified(claim, lookup.authorization) }
                        return
                    }
                    is FelLookup.Cancelled -> {
                        log.error("FEL notes: note {} is pending while the certifier holds its DTE cancelled", claim.id)
                        release(tenant, claim, "CERTIFIER_ERROR")
                        return
                    }
                    FelLookup.None -> Unit
                }
            }
            val document = tenantTransaction.execute(tenant) { recorder.document(claim.id) }
            when (val answer = certifier.certify(document)) {
                is FelCertification.Certified -> record(tenant, claim) { recorder.certified(claim, answer.authorization) }
                is FelCertification.Rejected ->
                    record(tenant, claim, { recorder.rejectedKeepingGoods(claim, answer.code) }) { recorder.rejected(claim, answer.code) }
            }
        } catch (failure: RuntimeException) {
            release(tenant, claim, errorOf(failure))
        }
    }

    private fun cancel(
        tenant: UUID,
        certifier: FelCertifier,
        claim: NoteClaim,
    ) {
        try {
            if (claim.unknown) {
                val lookup = certifier.find(claim.id)
                if (lookup is FelLookup.Cancelled) {
                    record(tenant, claim, { recorder.cancelledKeepingGoods(claim, lookup.cancelledAt) }) {
                        recorder.cancelled(claim, lookup.cancelledAt)
                    }
                    return
                }
            }
            // The request's check can have raced a sale of the goods: asked again before the certifier is, so its cancellation is not
            // given for a note whose goods cannot leave (BR-SAL-043); the note then stands, with the code of why.
            if (!goodsCanLeave(tenant, claim)) {
                record(tenant, claim) { recorder.cancelRefused(claim, STOCK_SOLD) }
                return
            }
            when (val answer = certifier.cancel(claim.id, checkNotNull(claim.voidReason))) {
                is FelCancellation.Cancelled ->
                    record(tenant, claim, { recorder.cancelledKeepingGoods(claim, answer.cancelledAt) }) {
                        recorder.cancelled(claim, answer.cancelledAt)
                    }
                is FelCancellation.Refused -> record(tenant, claim) { recorder.cancelRefused(claim, answer.code) }
            }
        } catch (failure: RuntimeException) {
            release(tenant, claim, errorOf(failure))
        }
    }

    /** Whether the goods can leave stock now: false only for the stock's own refusals; anything else is raised for the caller's release. */
    private fun goodsCanLeave(
        tenant: UUID,
        claim: NoteClaim,
    ): Boolean =
        try {
            tenantTransaction.execute(tenant) { recorder.goodsCanLeave(claim) }
            true
        } catch (refused: ApiException) {
            if (refused.errorCode.code !in STOCK_SHORT_CODES) throw refused
            false
        }

    /**
     * Runs [write] in its own transaction. When the stock refuses to take the goods out ([STOCK_SHORT_CODES]), [keepGoods] runs in a
     * fresh one: the terminal outcome of BR-SAL-043 (the goods stay, the note ends flagged), so the worker never retries a note that
     * can never succeed. Any other failure marks the note `RECORD_FAILED` (an unknown outcome) and is left to the worker.
     */
    private fun record(
        tenant: UUID,
        claim: NoteClaim,
        keepGoods: (() -> Boolean)? = null,
        write: () -> Boolean,
    ) {
        try {
            if (!tenantTransaction.execute(tenant) { write() }) {
                log.warn("FEL notes: note {}'s claim ran out and another holds it; this attempt writes nothing", claim.id)
            }
        } catch (refused: ApiException) {
            if (keepGoods != null && refused.errorCode.code in STOCK_SHORT_CODES) {
                log.warn("FEL notes: note {}'s goods cannot leave stock ({}); it ends keeping them", claim.id, refused.errorCode.code)
                record(tenant, claim) { keepGoods() }
            } else {
                log.warn("FEL notes: the certifier's answer for note {} could not be recorded: {}", claim.id, refused.errorCode.code)
                release(tenant, claim, "RECORD_FAILED")
            }
        } catch (failure: RuntimeException) {
            log.warn("FEL notes: the certifier's answer for note {} could not be recorded: {}", claim.id, failure.javaClass.simpleName)
            release(tenant, claim, "RECORD_FAILED")
        }
    }

    private fun release(
        tenant: UUID,
        claim: NoteClaim,
        error: String,
    ) {
        try {
            tenantTransaction.execute(tenant) { recorder.release(claim, error) }
        } catch (failure: RuntimeException) {
            log.error("FEL notes: note {} could not be released ({})", claim.id, failure.javaClass.simpleName)
        }
    }

    private fun errorOf(failure: RuntimeException): String =
        when (failure) {
            is FelUnreachableException -> "UNREACHABLE"
            is FelTimeoutException -> "TIMEOUT"
            else -> "CERTIFIER_ERROR"
        }

    private companion object {
        const val BATCH = 50
        const val STOCK_SOLD = "STOCK_SOLD"
    }
}
