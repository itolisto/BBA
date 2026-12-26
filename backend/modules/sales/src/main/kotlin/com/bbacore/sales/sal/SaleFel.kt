package com.bbacore.sales.sal

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditSeverity
import com.bbacore.audit.api.AuditWriter
import com.bbacore.inventory.api.Products
import com.bbacore.inventory.api.StockDocument
import com.bbacore.inventory.api.StockDocumentType
import com.bbacore.inventory.api.StockEntries
import com.bbacore.ledger.api.DocumentRef
import com.bbacore.ledger.api.DocumentType
import com.bbacore.ledger.api.Postings
import com.bbacore.partners.api.Customers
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
import com.bbacore.sales.api.FixedAssetSales
import com.bbacore.sales.bil.EmittedBills
import com.bbacore.sales.pos.CashSessions
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.ObjectProvider
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * The writes that settle a sale with the certifier's answer (UC-SAL-003 steps 13 and 14, A2, A3; UC-SAL-004 steps 6, E12), each one
 * short transaction that locks the sale first, as the issue and the void do. [actor] is the request's user, or null for the worker,
 * whose audit events have the actor type `system`; the entries it reverses are recorded for a person (the issuer of a rejected
 * sale, the one who asked a void), so the journal always names one.
 */
@Component
internal class SaleFelRecorder(
    private val jdbc: JdbcClient,
    private val reads: SaleReads,
    private val outbox: SaleFelOutbox,
    private val customers: Customers,
    private val products: Products,
    private val postings: Postings,
    private val stock: StockEntries,
    private val cashSessions: CashSessions,
    private val fixedAssets: ObjectProvider<FixedAssetSales>,
    private val emittedBills: EmittedBills,
    private val issuers: SaleIssuerSnapshot,
    private val voidMoney: SaleVoidMoney,
    private val payables: SaleRefundPayables,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    /** The DTE of [saleId] as the certifier gets it (ADR-0018). */
    @Transactional(readOnly = true)
    fun document(saleId: UUID): FelDocument {
        val row = checkNotNull(reads.find(saleId, lock = false))
        val lines = reads.lines(saleId)
        val names = products.find(lines.mapNotNull { it.productId }.distinct())
        // The issuer and the establishment the sale recorded at its issue, never read again from the profile (ADR-0018 amendment 3).
        val (issuer, establishment) = issuers.recorded(saleId)
        return FelDocument(
            reference = row.id,
            number = row.number,
            date = row.saleDate,
            receiverNit = row.receiverNit,
            receiverIdKind = row.receiverIdKind,
            receiverName = row.receiverName,
            vatExempt = row.vatExempt,
            currency = row.currency,
            items =
                lines.map {
                    // An asset line (slice 19c) has no product: its description is the asset's, copied at the sale.
                    val name = it.productId?.let { id -> names.getValue(id).name }
                    FelItem(
                        lineNo = it.lineNo,
                        goods = it.productKind == SaleService.PRODUCT || it.productKind == SaleService.ASSET,
                        description = listOfNotNull(name, it.description).joinToString(" "),
                        quantity = it.quantity,
                        unitPrice = it.unitPrice,
                        // Slice 14f (BR-SAL-034, a-63 a): the DTE is for the balance, so the advance applied is the item's discount too.
                        discount = it.discount + it.advanceShare,
                        base = it.base,
                        vat = it.vat,
                        total = it.amount - it.discount - it.advanceShare,
                    )
                },
            total = row.total,
            vat = row.vatTotal,
            issuer = issuer,
            establishment = establishment,
        )
    }

    /** The row of [saleId], claimed. */
    @Transactional
    fun claim(
        saleId: UUID,
        action: OutboxAction,
    ): OutboxClaim? = outbox.claim(saleId, action, clock.instant())

    @Transactional
    fun release(
        saleId: UUID,
        action: OutboxAction,
        error: OutboxError,
        mine: Instant,
    ) = outbox.release(saleId, action, error, clock.instant(), mine)

    /** The claim the request inserted with its row. */
    @Transactional(readOnly = true)
    fun held(
        saleId: UUID,
        action: OutboxAction,
    ): Instant? = outbox.held(saleId, action, clock.instant())

    /** A claim given back with nothing learned: the row keeps its error and its next attempt. */
    @Transactional
    fun unclaim(
        saleId: UUID,
        action: OutboxAction,
        mine: Instant,
    ) = outbox.unclaim(saleId, action, mine)

    /** The reason a pending void was asked with, or null when the sale is no longer `ANULACION_PENDIENTE`. */
    @Transactional(readOnly = true)
    fun voidReason(saleId: UUID): String? =
        reads.find(saleId, lock = false)?.takeIf { it.felStatus == FelStatus.ANULACION_PENDIENTE }?.voidReason

    /** The worker's claim of the bound tenant's oldest due row not in [seen], at the clock's now. */
    @Transactional
    fun claimNext(seen: Collection<UUID>): OutboxClaim? = outbox.claimNext(clock.instant(), seen)

    /** Whether the claim [mine] still holds the row at the clock's now: the fence before each certifier call. */
    @Transactional(readOnly = true)
    fun holds(
        saleId: UUID,
        action: OutboxAction,
        mine: Instant,
    ): Boolean = outbox.holds(saleId, action, mine, clock.instant())

    /** The worker's purge of the bound tenant (90 days after done). */
    @Transactional
    fun purge(): Int = outbox.purge(clock.instant().minus(RETENTION))

    /**
     * Step 14 (and A1, A3 through `find`): `PENDIENTE` to `CERTIFICADO` with the DTE's data. Answers the version the sale had
     * before, or null when it is no longer pending (settled meanwhile).
     */
    @Transactional
    fun certified(
        saleId: UUID,
        authorization: FelAuthorization,
        actor: UUID?,
    ): Long? {
        val row = checkNotNull(reads.find(saleId, lock = true))
        if (row.felStatus != FelStatus.PENDIENTE) return null
        val now = clock.instant()
        // Slice 13b (ADR-0023 amendment 3): the day the DTE is booked, written once: the entry's date while its month is open, else
        // today (a sale pending at a forced close), by the posting's own rule with the periods held shared, so a close waits.
        val entryDate = checkNotNull(postings.states(listOf(row.entryId))[row.entryId]) { "a sale's entry exists" }.date
        val bookDate = postings.postingDate(entryDate)
        update(
            row,
            "fel_status = 'CERTIFICADO', fel_uuid = :uuid, fel_series = :series, fel_number = :felNumber, " +
                "fel_certified_at = :certifiedAt, book_date = :bookDate",
            mapOf(
                "bookDate" to bookDate,
                "uuid" to authorization.uuid,
                "series" to authorization.series,
                "felNumber" to authorization.number,
                "certifiedAt" to authorization.certifiedAt.toSqlTimestamp(),
            ),
            actor,
            now,
        )
        outbox.done(saleId, OutboxAction.CERTIFY, now)
        audit.write(
            AuditEvent(
                actor = actorOf(actor),
                action = "sale.certify",
                entityType = SaleService.ENTITY,
                entityId = saleId,
                before = mapOf("number" to row.number, "felStatus" to row.felStatus.name),
                after =
                    mapOf(
                        "number" to row.number,
                        "felStatus" to FelStatus.CERTIFICADO.name,
                        "uuid" to authorization.uuid.toString(),
                        "series" to authorization.series,
                        "dteNumber" to authorization.number,
                    ),
            ),
        )
        return row.version
    }

    /**
     * A2 (BR-SAL-013): the certifier rejected the sale, so the system voids it at once: its entries reversed on the sale's date,
     * its stock back on today's business date (BR-INV-013, ADR-0018 amendment 1), `RECHAZADO` / `ANULADA`. False when it is no
     * longer pending.
     */
    @Transactional
    fun rejected(
        saleId: UUID,
        code: String,
        actor: UUID?,
    ): Boolean {
        val row = checkNotNull(reads.find(saleId, lock = true))
        if (row.felStatus != FelStatus.PENDIENTE) return false
        val reverser = actor ?: row.createdBy
        val reversals = reverse(row, "Rechazo FEL $code", reverser)
        val now = reversals.at
        update(
            row,
            "status = 'ANULADA', fel_status = 'RECHAZADO', fel_reject_code = :code, voided_at = :voidedAt, voided_by = :voidedBy",
            mapOf("code" to code, "voidedAt" to now.toSqlTimestamp(), "voidedBy" to actor),
            actor,
            now,
        )
        outbox.done(saleId, OutboxAction.CERTIFY, now)
        audit.write(
            AuditEvent(
                actor = actorOf(actor),
                action = "sale.reject",
                entityType = SaleService.ENTITY,
                entityId = saleId,
                before = mapOf("number" to row.number, "status" to row.status.name, "felStatus" to row.felStatus.name),
                after =
                    mapOf(
                        "number" to row.number,
                        "status" to SaleStatus.ANULADA.name,
                        "felStatus" to FelStatus.RECHAZADO.name,
                        "felCode" to code,
                        "reversals" to reversals.numbers,
                    ),
                severity = AuditSeverity.WARNING,
            ),
        )
        return true
    }

    /**
     * UC-SAL-004 step 6: the certifier cancelled the DTE, so the sale is reversed: its entries on the sale's date, its stock on
     * today's business date, `ANULADA` / `ANULADO`. False when it is no longer `ANULACION_PENDIENTE`.
     */
    @Transactional
    fun cancelled(
        saleId: UUID,
        cancelledAt: Instant,
        actor: UUID?,
    ): Boolean {
        val row = checkNotNull(reads.find(saleId, lock = true))
        if (row.felStatus != FelStatus.ANULACION_PENDIENTE) return false
        val person = actor ?: checkNotNull(row.voidRequestedBy)
        // UC-SAL-004 A7: what the posted receipts apply now moves to what is owed to the customer. Its account is held before the
        // entries are reversed; a role left without one rolls the whole acceptance back, and the worker finishes it later.
        val collected = voidMoney.liveReceipts(saleId)
        val reversals =
            reverse(row, checkNotNull(row.voidReason), person) {
                if (collected.isNotEmpty()) payables.accountFor(saleId, postings.lines(row.entryId).first { it.lineNo == 1 }.accountId)
            }
        val now = reversals.at
        // After the stock (the lock order: the products, then the transfers' number), and before the update that lowers the balance.
        val owed =
            payables.saleVoided(
                saleId,
                collected,
                reversals.saleDate,
                now.atZone(BusinessDate.ZONE).toLocalDate(),
                person,
                actorOf(actor),
            )
        update(
            row,
            "status = 'ANULADA', fel_status = 'ANULADO', fel_cancelled_at = :cancelledAt, voided_at = :voidedAt, voided_by = :voidedBy",
            mapOf("cancelledAt" to cancelledAt.toSqlTimestamp(), "voidedAt" to now.toSqlTimestamp(), "voidedBy" to person),
            actor,
            now,
        )
        outbox.done(saleId, OutboxAction.CANCEL, now)
        audit.write(
            AuditEvent(
                actor = actorOf(actor),
                action = "sale.void",
                entityType = SaleService.ENTITY,
                entityId = saleId,
                before = mapOf("number" to row.number, "status" to row.status.name, "felStatus" to row.felStatus.name),
                after =
                    mapOf(
                        "number" to row.number,
                        "status" to SaleStatus.ANULADA.name,
                        "felStatus" to FelStatus.ANULADO.name,
                        "reason" to row.voidReason,
                        "reversals" to reversals.numbers,
                        "cancelledAt" to cancelledAt.toString(),
                    ) + goodsAudit(row.goodsOutcome, row.goodsReference) + if (owed > 0) mapOf("owed" to owed) else emptyMap(),
                severity = AuditSeverity.CRITICAL,
            ),
        )
        return true
    }

    /** E12: the certifier refused the cancellation: back to `CERTIFICADO` with its code, the request cleared. */
    @Transactional
    fun cancelRefused(
        saleId: UUID,
        code: String,
        actor: UUID?,
    ): Boolean {
        val row = checkNotNull(reads.find(saleId, lock = true))
        if (row.felStatus != FelStatus.ANULACION_PENDIENTE) return false
        val now = clock.instant()
        update(
            row,
            "fel_status = 'CERTIFICADO', fel_cancel_refusal_code = :code, void_reason = NULL, void_requested_at = NULL, " +
                "void_requested_by = NULL, goods_outcome = NULL, goods_reference = NULL",
            mapOf("code" to code),
            actor,
            now,
        )
        outbox.done(saleId, OutboxAction.CANCEL, now)
        audit.write(
            AuditEvent(
                actor = actorOf(actor),
                action = "sale.void_refused",
                entityType = SaleService.ENTITY,
                entityId = saleId,
                before = mapOf("number" to row.number, "felStatus" to row.felStatus.name),
                after = mapOf("number" to row.number, "felStatus" to FelStatus.CERTIFICADO.name, "felCode" to code),
                severity = AuditSeverity.WARNING,
            ),
        )
        return true
    }

    /**
     * The reversal of a rejection or a void, in its lock order after the sale: the customer (credit), (7d) the cash session of a
     * counted sale `FOR SHARE` (BR-POS-005: a close or a deposit then sees it annulled or not, never half), the entries' void (the
     * period shared, the `RV` counter, the entries), the stock's return (the products). Answers the reversals' numbers and the instant both
     * the return's date and `voided_at` take (the database compares them).
     */
    private fun reverse(
        row: SaleRow,
        reason: String,
        person: UUID,
        beforeEntries: () -> Unit = {},
    ): Reversal {
        // Slice 21b (BR-BIL-011): the pre-invoice this sale emitted is annulled in this very transaction, locked after the sale and
        // before the customer (its emission locks them in that order); nothing happens for another sale.
        emittedBills.voided(row.id, person, reason)
        if (row.condition == SaleCondition.CREDITO) checkNotNull(customers.lock(row.customerId)) { "a foreign key" }
        row.cashSessionId?.let { cashSessions.share(it) }
        // Slice 19c (BR-AST-017): an asset sale's disposal entries are reversed and its assets given back in this very transaction,
        // before the sale's own entry (the assets first, as the issue locks them); nothing happens for another sale.
        if (row.assetSale) {
            checkNotNull(fixedAssets.ifAvailable) { "no FixedAssetSales is wired: a sale of assets needs the assets module" }
                .voided(row.id, reason, person)
        }
        beforeEntries()
        val voided = postings.voidFor(DocumentRef(DocumentType.SALE, row.id), reason, person)
        val now = clock.instant()
        stock.saleReturn(StockDocument(StockDocumentType.SALE, row.id, row.number), now.atZone(BusinessDate.ZONE).toLocalDate(), person)
        return Reversal(voided.map { it.reversalNumber }, now, voided.single { it.id == row.entryId }.reversalDate)
    }

    /** What [reverse] did: the reversals' numbers, its instant, and the date of the reversal of the sale's entry. */
    private class Reversal(
        val numbers: List<String>,
        val at: Instant,
        val saleDate: LocalDate,
    )

    private fun update(
        row: SaleRow,
        sets: String,
        params: Map<String, Any?>,
        actor: UUID?,
        now: Instant,
    ) {
        val updated =
            jdbc
                .sql(
                    "UPDATE sale SET $sets, updated_at = :now, updated_by = :user, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version",
                ).params(
                    params +
                        mapOf(
                            "now" to now.toSqlTimestamp(),
                            "user" to actor,
                            "tenant" to TenantContext.require(),
                            "id" to row.id,
                            "version" to row.version,
                        ),
                ).update()
        check(updated == 1) { "the sale was locked, so the conditional update must find it" }
    }

    private fun actorOf(actor: UUID?): AuditActor = actor?.let { AuditActor.User(it) } ?: AuditActor.System

    companion object {
        /** ADR-0018: a done row is kept 90 days, then purged by the worker. */
        val RETENTION: java.time.Duration = java.time.Duration.ofDays(90)
    }
}

/** What a void's cancellation came to within the request (UC-SAL-004 steps 5 and 6, E12, A2). */
internal sealed interface CancelOutcome {
    data object Cancelled : CancelOutcome

    data class Refused(
        val code: String,
    ) : CancelOutcome

    data object Pending : CancelOutcome
}

/**
 * Asks the certifier after a commit and settles the sale with its answer (ADR-0018): the request's own attempt after an issue or a
 * void, the void's resolution of a pending sale (A3), and each row the worker claims. No transaction is open while the certifier is
 * called; each settlement is its own short transaction, bound to [tenant] ([TenantTransaction] always starts a new one). A failure
 * leaves the row for the worker with its code; nothing here throws to the caller.
 */
@Component
internal class SaleFel(
    private val certifiers: ObjectProvider<FelCertifier>,
    private val recorder: SaleFelRecorder,
    private val tenantTransaction: TenantTransaction,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(SaleFel::class.java)

    /** BR-INT-006: whether a certifier is configured. */
    fun configured(): Boolean = certifiers.ifAvailable != null

    private fun certifier(): FelCertifier = checkNotNull(certifiers.ifAvailable) { "no FEL certifier is configured (BR-INT-006)" }

    /** UC-SAL-003 step 13: the issue's row is already claimed by the request. */
    fun afterIssue(
        tenant: UUID,
        saleId: UUID,
        actor: UUID?,
    ) {
        val mine = held(tenant, saleId, OutboxAction.CERTIFY) ?: return
        certify(tenant, saleId, actor, unknown = false, mine = mine)
    }

    /** UC-SAL-004 step 5: the void's row is already claimed by the request. */
    fun afterVoidRequest(
        tenant: UUID,
        saleId: UUID,
        reason: String,
        actor: UUID?,
    ): CancelOutcome {
        val mine = held(tenant, saleId, OutboxAction.CANCEL) ?: return CancelOutcome.Pending
        return cancel(tenant, saleId, reason, actor, unknown = false, mine = mine)
    }

    /** The claim the request inserted with its row; null (logged) when the row is gone or, past its claim, another holds it. */
    private fun held(
        tenant: UUID,
        saleId: UUID,
        action: OutboxAction,
    ): Instant? =
        try {
            tenantTransaction.execute(tenant) { recorder.held(saleId, action) }
        } catch (failure: RuntimeException) {
            log.error("FEL outbox: sale {}'s claim could not be read ({})", saleId, failure.javaClass.simpleName)
            null
        }

    /**
     * UC-SAL-004 A3: a pending sale is resolved before its void. Claims its `CERTIFY` row and asks `find`: a DTE found certifies it
     * and answers the version it had while pending; nothing found, no answer, or the row held by another releases it and answers
     * null (the void then refuses with `SAL_FEL_PENDING`).
     */
    fun resolvePending(
        tenant: UUID,
        saleId: UUID,
        actor: UUID?,
    ): Long? {
        val mine = tenantTransaction.execute(tenant) { recorder.claim(saleId, OutboxAction.CERTIFY) }?.claimedUntil ?: return null
        if (!fenced(tenant, saleId, OutboxAction.CERTIFY, mine)) return null
        val lookup =
            try {
                certifier().find(saleId)
            } catch (failure: RuntimeException) {
                release(tenant, saleId, OutboxAction.CERTIFY, errorOf(failure), mine)
                return null
            }
        if (lookup is FelLookup.Valid) {
            if (!recordable(tenant, saleId, OutboxAction.CERTIFY, mine, lookup.authorization)) return null
            return settle(tenant, saleId, OutboxAction.CERTIFY, mine) { recorder.certified(saleId, lookup.authorization, actor) }
        }
        if (lookup is FelLookup.None) {
            // The certifier holds no DTE: the worker certifies it as it would have; the row keeps its error and its next attempt.
            try {
                if (!tenantTransaction.execute(tenant) { recorder.unclaim(saleId, OutboxAction.CERTIFY, mine) }) lost(saleId)
            } catch (failure: RuntimeException) {
                log.error("FEL outbox: sale {} could not be unclaimed ({})", saleId, failure.javaClass.simpleName)
            }
        } else {
            // A DTE found cancelled for a sale still pending has no path here: the worker raises the ops alert.
            release(tenant, saleId, OutboxAction.CERTIFY, OutboxError.CERTIFIER_ERROR, mine)
        }
        return null
    }

    /** The worker's attempt on one claimed row. */
    fun process(
        tenant: UUID,
        claim: OutboxClaim,
    ) {
        if (claim.createdAt.isBefore(clock.instant().minus(ALERT_AFTER))) {
            log.error("FEL outbox: sale {} has waited more than 24 h to {} (attempt {})", claim.saleId, claim.action, claim.attempts)
        }
        when (claim.action) {
            OutboxAction.CERTIFY -> certify(tenant, claim.saleId, null, claim.unknown, claim.claimedUntil)
            OutboxAction.CANCEL -> {
                val reason = tenantTransaction.execute(tenant) { recorder.voidReason(claim.saleId) }
                if (reason == null) {
                    release(tenant, claim.saleId, claim.action, OutboxError.RECORD_FAILED, claim.claimedUntil)
                } else {
                    cancel(tenant, claim.saleId, reason, null, claim.unknown, claim.claimedUntil)
                }
            }
        }
    }

    /** A1 to A3: `find` first when the last outcome is unknown, so one DTE exists for the sale, never two. */
    private fun certify(
        tenant: UUID,
        saleId: UUID,
        actor: UUID?,
        unknown: Boolean,
        mine: Instant,
    ) {
        val certifier = certifier()
        try {
            if (unknown) {
                if (!fenced(tenant, saleId, OutboxAction.CERTIFY, mine)) return
                when (val lookup = certifier.find(saleId)) {
                    is FelLookup.Valid -> {
                        if (recordable(tenant, saleId, OutboxAction.CERTIFY, mine, lookup.authorization)) {
                            settle(tenant, saleId, OutboxAction.CERTIFY, mine) { recorder.certified(saleId, lookup.authorization, actor) }
                        }
                        return
                    }
                    is FelLookup.Cancelled -> {
                        log.error("FEL outbox: sale {} is pending while the certifier holds its DTE cancelled", saleId)
                        release(tenant, saleId, OutboxAction.CERTIFY, OutboxError.CERTIFIER_ERROR, mine)
                        return
                    }
                    FelLookup.None -> Unit
                }
            }
            val document = tenantTransaction.execute(tenant) { recorder.document(saleId) }
            if (!fenced(tenant, saleId, OutboxAction.CERTIFY, mine)) return
            when (val answer = certifier.certify(document)) {
                is FelCertification.Certified ->
                    if (recordable(tenant, saleId, OutboxAction.CERTIFY, mine, answer.authorization)) {
                        settle(tenant, saleId, OutboxAction.CERTIFY, mine) { recorder.certified(saleId, answer.authorization, actor) }
                    }
                is FelCertification.Rejected ->
                    if (recordable(tenant, saleId, OutboxAction.CERTIFY, mine, "rejection code" to codeFits(answer.code))) {
                        settle(tenant, saleId, OutboxAction.CERTIFY, mine) { recorder.rejected(saleId, answer.code, actor) }
                    }
            }
        } catch (failure: RuntimeException) {
            release(tenant, saleId, OutboxAction.CERTIFY, errorOf(failure), mine)
        }
    }

    /** UC-SAL-004 steps 5 and 6, A2: `find` first when the last outcome is unknown. */
    private fun cancel(
        tenant: UUID,
        saleId: UUID,
        reason: String,
        actor: UUID?,
        unknown: Boolean,
        mine: Instant,
    ): CancelOutcome {
        val certifier = certifier()
        try {
            if (unknown) {
                if (!fenced(tenant, saleId, OutboxAction.CANCEL, mine)) return CancelOutcome.Pending
                when (val lookup = certifier.find(saleId)) {
                    is FelLookup.Cancelled -> return cancelledOrPending(tenant, saleId, lookup.cancelledAt, actor, mine)
                    is FelLookup.Valid -> Unit
                    FelLookup.None -> {
                        log.error("FEL outbox: sale {} asks a cancellation but the certifier holds no DTE for it", saleId)
                        release(tenant, saleId, OutboxAction.CANCEL, OutboxError.CERTIFIER_ERROR, mine)
                        return CancelOutcome.Pending
                    }
                }
            }
            if (!fenced(tenant, saleId, OutboxAction.CANCEL, mine)) return CancelOutcome.Pending
            return when (val answer = certifier.cancel(saleId, reason)) {
                is FelCancellation.Cancelled -> cancelledOrPending(tenant, saleId, answer.cancelledAt, actor, mine)
                is FelCancellation.Refused -> {
                    if (!recordable(tenant, saleId, OutboxAction.CANCEL, mine, "cancellation refusal code" to codeFits(answer.code))) {
                        return CancelOutcome.Pending
                    }
                    settle(tenant, saleId, OutboxAction.CANCEL, mine) { recorder.cancelRefused(saleId, answer.code, actor) }
                        ?.let { CancelOutcome.Refused(answer.code) } ?: CancelOutcome.Pending
                }
            }
        } catch (failure: RuntimeException) {
            release(tenant, saleId, OutboxAction.CANCEL, errorOf(failure), mine)
            return CancelOutcome.Pending
        }
    }

    private fun cancelledOrPending(
        tenant: UUID,
        saleId: UUID,
        cancelledAt: Instant,
        actor: UUID?,
        mine: Instant,
    ): CancelOutcome =
        // E14: a reversal that fails (a lock wait, a product's movement dated after today) leaves the sale ANULACION_PENDIENTE with
        // its DTE cancelled; the worker's next attempt asks find first (RECORD_FAILED) and completes it.
        settle(tenant, saleId, OutboxAction.CANCEL, mine) { recorder.cancelled(saleId, cancelledAt, actor) }
            ?.let { CancelOutcome.Cancelled } ?: CancelOutcome.Pending

    private fun recordable(
        tenant: UUID,
        saleId: UUID,
        action: OutboxAction,
        mine: Instant,
        authorization: FelAuthorization,
    ): Boolean =
        recordable(
            tenant,
            saleId,
            action,
            mine,
            "DTE series" to SERIES_FORMAT.matches(authorization.series),
            "DTE number" to SERIES_FORMAT.matches(authorization.number),
        )

    /**
     * The certifier's values in the formats the sale stores (`V20261125100300__sal_sale`; the adapter's duty, [FelCertifier]). One
     * outside them could never be recorded, so it is not tried: an ops alert names the sale and the field (never the value, which is
     * outside text), and the row is released as a certifier error, an unknown outcome retried with its backoff (security review
     * 2026-11-25, L2). The sale stays pending, and its period cannot close, until the adapter maps the value.
     */
    private fun recordable(
        tenant: UUID,
        saleId: UUID,
        action: OutboxAction,
        mine: Instant,
        vararg fields: Pair<String, Boolean>,
    ): Boolean {
        val wrong = fields.filterNot { it.second }.map { it.first }
        if (wrong.isEmpty()) return true
        log.error("FEL outbox ops alert: the certifier's {} for sale {} is outside the stored format; the row is left open", wrong, saleId)
        release(tenant, saleId, action, OutboxError.CERTIFIER_ERROR, mine)
        return false
    }

    private fun codeFits(code: String): Boolean = CODE_FORMAT.matches(code)

    /** Runs [write] in its own transaction; a failure marks the row `RECORD_FAILED` (an unknown outcome) and answers null. */
    private fun <T> settle(
        tenant: UUID,
        saleId: UUID,
        action: OutboxAction,
        mine: Instant,
        write: () -> T,
    ): T? =
        try {
            tenantTransaction.execute(tenant) { write() }.takeUnless { it == false }
        } catch (failure: RuntimeException) {
            log.warn("FEL outbox: the certifier's answer for sale {} could not be recorded: {}", saleId, failure.javaClass.simpleName)
            release(tenant, saleId, action, OutboxError.RECORD_FAILED, mine)
            null
        }

    private fun release(
        tenant: UUID,
        saleId: UUID,
        action: OutboxAction,
        error: OutboxError,
        mine: Instant,
    ) {
        try {
            if (!tenantTransaction.execute(tenant) { recorder.release(saleId, action, error, mine) }) lost(saleId)
        } catch (failure: RuntimeException) {
            // The claim expires on its own: the next attempt treats it as unknown and asks find first.
            log.error("FEL outbox: sale {} could not be released ({})", saleId, failure.javaClass.simpleName)
        }
    }

    /**
     * The fence before each certifier call (security review 2026-11-25, M1): true while the claim [mine] still holds the row and
     * has not run out. False (logged) when it ran out or another holder took the row, or when it cannot be read: nothing is called
     * and nothing written, so the row is left to its holder, or to the next claim, which treats it as unknown and asks `find` first.
     */
    private fun fenced(
        tenant: UUID,
        saleId: UUID,
        action: OutboxAction,
        mine: Instant,
    ): Boolean {
        val held =
            try {
                tenantTransaction.execute(tenant) { recorder.holds(saleId, action, mine) }
            } catch (failure: RuntimeException) {
                log.error("FEL outbox: sale {}'s claim could not be checked ({})", saleId, failure.javaClass.simpleName)
                false
            }
        if (!held) log.warn("FEL outbox: sale {}'s claim ran out or another holder has the row; the certifier is not called", saleId)
        return held
    }

    /** Another holder took the row after this one's claim expired: it is that holder's now, and this attempt writes nothing. */
    private fun lost(saleId: UUID) {
        log.warn("FEL outbox: sale {}'s claim expired and another holder has the row; this attempt's outcome is left to it", saleId)
    }

    private fun errorOf(failure: RuntimeException): OutboxError =
        when (failure) {
            is FelUnreachableException -> OutboxError.UNREACHABLE
            is FelTimeoutException -> OutboxError.TIMEOUT
            else -> {
                log.warn("FEL certifier failed: {}", failure.javaClass.simpleName)
                OutboxError.CERTIFIER_ERROR
            }
        }

    private companion object {
        /** ADR-0018: a row older than this raises an ops alert; it is never given up. */
        val ALERT_AFTER: java.time.Duration = java.time.Duration.ofHours(24)

        /** `sale_fel_series_ck`, `sale_fel_number_ck`. */
        val SERIES_FORMAT = Regex("^[A-Za-z0-9-]{1,40}$")

        /** `sale_fel_reject_code_ck`, `sale_fel_cancel_refusal_code_ck`. */
        val CODE_FORMAT = Regex("^[A-Za-z0-9._-]{1,40}$")
    }
}
