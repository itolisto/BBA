package com.bbacore.sales.sal

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditSeverity
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.UuidV7
import com.bbacore.ledger.api.DocumentRef
import com.bbacore.ledger.api.DocumentType
import com.bbacore.ledger.api.PostingCommand
import com.bbacore.ledger.api.PostingLine
import com.bbacore.ledger.api.PostingPurpose
import com.bbacore.ledger.api.Postings
import com.bbacore.ledger.api.SystemAccounts
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate
import java.util.UUID
import kotlin.math.abs

/**
 * BR-SAL-050: what is owed back to the customer on each credit sale, the only writer of `customer_refund_movement`. What is moved to the
 * payable is `max(N + M + W + B - T, refunds posted, 0)` (N credit notes, M money received, W IVA withheld, B abonos, T the total) and the
 * sale's balance `T - N - M - W - B` plus it. One movement per ledger effect on the payable: a credit note's credit to it, its reversal,
 * and a transfer `AJ` between the payable and the sale's receivable whenever an event moves N, M, W or B. Every caller holds the sale's
 * lock. `customer_balance` follows the movements by their trigger, so a movement that raises it is written before the update that lowers
 * it, and one that lowers it after the update that raises it. Deferred checks prove the movements at commit. A sale's payable is never
 * below 0 at any date: a transfer that lowers it is dated no earlier than the sale's latest movement.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class SaleRefundPayables(
    private val jdbc: JdbcClient,
    private val collections: SaleCollections,
    private val postings: Postings,
    private val systemAccounts: SystemAccounts,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    /**
     * The payable account of [saleId]: the one its first movement fixed, else the role's (held shared), which is never [receivable], the
     * account the sale debited. Refused as other missing roles when there is none to use.
     */
    fun accountFor(
        saleId: UUID,
        receivable: UUID,
    ): UUID =
        jdbc
            .sql(
                "SELECT account_id FROM customer_refund_movement WHERE tenant_id = :tenant AND sale_id = :sale ORDER BY created_at, id LIMIT 1",
            ).param("tenant", TenantContext.require())
            .param("sale", saleId)
            .query(UUID::class.java)
            .optional()
            .orElse(null)
            ?: systemAccounts.accountForShare(ROLE)?.takeIf { it != receivable }
            ?: throw ApiException(SalErrorCode.SAL_SYSTEM_ACCOUNT_MISSING, mapOf("role" to ROLE))

    /** The credit note's credit to the payable: [amount] of the note [noteId], on the line of its entry [entryId], dated [noteDate]. */
    fun noteMoved(
        saleId: UUID,
        customerId: UUID,
        noteId: UUID,
        amount: Long,
        accountId: UUID,
        entryId: UUID,
        noteDate: LocalDate,
        actor: UUID,
    ) = insert(saleId, customerId, KIND_NOTE, amount, accountId, DocumentRef(DocumentType.SALE_NOTE, noteId), entryId, noteDate, actor)

    /** The reversal of [noteMoved] once the note's entry is reversed by [reversalId]: it gives [amount] back. */
    fun noteGivenBack(
        saleId: UUID,
        customerId: UUID,
        noteId: UUID,
        amount: Long,
        accountId: UUID,
        reversalId: UUID,
        eventDate: LocalDate,
        actor: UUID,
    ) = insert(
        saleId,
        customerId,
        KIND_NOTE_VOID,
        -amount,
        accountId,
        DocumentRef(DocumentType.SALE_NOTE, noteId),
        reversalId,
        eventDate,
        actor,
    )

    /** A posted refund's debit of the payable (BR-SAL-051): [amount] of the refund [refundId] on its entry [entryId], dated [refundDate]. */
    fun refundPaid(
        saleId: UUID,
        customerId: UUID,
        refundId: UUID,
        amount: Long,
        accountId: UUID,
        entryId: UUID,
        refundDate: LocalDate,
        actor: UUID,
    ) = insert(
        saleId,
        customerId,
        KIND_REFUND,
        -amount,
        accountId,
        DocumentRef(DocumentType.CUSTOMER_REFUND, refundId),
        entryId,
        refundDate,
        actor,
    )

    /** The reversal of [refundPaid] once the refund's entry is reversed by [reversalId]: the payable holds [amount] again. */
    fun refundGivenBack(
        saleId: UUID,
        customerId: UUID,
        refundId: UUID,
        amount: Long,
        accountId: UUID,
        reversalId: UUID,
        eventDate: LocalDate,
        actor: UUID,
    ) = insert(
        saleId,
        customerId,
        KIND_REFUND_VOID,
        amount,
        accountId,
        DocumentRef(DocumentType.CUSTOMER_REFUND, refundId),
        reversalId,
        eventDate,
        actor,
    )

    /**
     * BR-SAL-051, "a refund is never dated before the payable": for each sale of [amounts], the first day from which what is owed on it
     * holds the amount at every later date, by the movements' event dates and by their entries' dates (a note booked late in a closed
     * month has its entry after its date). A sale whose payable never holds its amount is missing.
     */
    fun heldFrom(amounts: Map<UUID, Long>): Map<UUID, PayableHeld> {
        if (amounts.isEmpty()) return emptyMap()
        val history = history(amounts.keys.sorted())
        val entryDates = postings.states(history.values.flatten().map { it.entryId })
        return amounts.entries
            .mapNotNull { (saleId, amount) ->
                val movements = history[saleId].orEmpty()
                val byEvent = firstDayHolding(movements.map { it.eventDate to it.amount }, amount)
                val byEntry = firstDayHolding(movements.map { entryDates.getValue(it.entryId).date to it.amount }, amount)
                if (byEvent == null || byEntry == null) null else saleId to PayableHeld(byEvent, byEntry)
            }.toMap()
    }

    private fun firstDayHolding(
        lines: List<Pair<LocalDate, Long>>,
        amount: Long,
    ): LocalDate? {
        var running = 0L
        var from: LocalDate? = null
        lines.groupBy({ it.first }, { it.second }).toSortedMap().forEach { (day, amounts) ->
            running += amounts.sum()
            if (running < amount) {
                from = null
            } else if (from == null) {
                from = day
            }
        }
        return from
    }

    /**
     * UC-SAL-004 A7: the sale [saleId] is voided with [receipts] applied to it: one transfer to the payable per receipt, each of what
     * it applies to this sale, dated the later of [reversalDate] (the sale's reversal) and the receipt's entry, so the payable never
     * precedes the money, and shown by the receivables reports on [voidDay]. Not [settle], which posts one transfer with one date.
     * Written before the sale's update, which lowers the customer's balance by the total. Answers the cents moved.
     */
    fun saleVoided(
        saleId: UUID,
        receipts: List<LiveReceipt>,
        reversalDate: LocalDate,
        voidDay: LocalDate,
        actor: UUID,
        auditActor: AuditActor,
    ): Long {
        if (receipts.isEmpty()) return 0
        val sale = sales(listOf(saleId)).single()
        val entryDates = postings.states(receipts.map { it.entryId })
        receipts
            .sortedWith(compareBy({ entryDates.getValue(it.entryId).date }, { it.number }))
            .forEach {
                val date = maxOf(reversalDate, entryDates.getValue(it.entryId).date)
                transfer(sale, it.amount, DocumentRef(DocumentType.RECEIPT, it.id), voidDay, date, actor, auditActor)
            }
        return receipts.sumOf { it.amount }
    }

    /**
     * Moves to the payable, or back from it, what [source] changed on each of [saleIds]: one transfer entry per sale whose figure moved,
     * dated [entryDate] (the date of the event's entry; a closed month posts today, BR-JRN-018) and shown by the receivables reports on
     * [eventDate]. [arriving] is what each sale is about to count and has not yet (a return's void moves before its receipt counts again).
     * A transfer that lowers the payable takes the later of those dates and of the latest `event_date` of the sale's movements (a returned
     * cheque dated before the note that made the customer owed). A cancelled note's reversal takes its credit out from the note's own
     * date: what an earlier transfer had already taken back of it is first put back on [entryDate], and then the rest moves.
     */
    fun settle(
        saleIds: Collection<UUID>,
        source: DocumentRef,
        eventDate: LocalDate,
        entryDate: LocalDate,
        actor: UUID,
        auditActor: AuditActor = AuditActor.User(actor),
        arriving: Map<UUID, Long> = emptyMap(),
    ) {
        val ids = saleIds.distinct().sorted()
        if (ids.isEmpty()) return
        val paid = collections.collected(ids)
        val figures = collections.refundFigures(ids)
        val history = history(ids)
        val entryDates = postings.states(history.values.flatten().map { it.entryId })
        sales(ids).forEach { sale ->
            val moved = figures[sale.id]?.moved ?: 0
            val refunded = figures[sale.id]?.refunded ?: 0
            val over = (paid[sale.id] ?: 0) + (arriving[sale.id] ?: 0) - if (sale.voided) 0 else sale.total
            val delta = maxOf(over, refunded, 0) - moved
            val movements = history[sale.id].orEmpty()
            val short = shortfall(movements.map { entryDates.getValue(it.entryId).date to it.amount })
            if (short > 0) transfer(sale, short, source, eventDate, entryDate, actor, auditActor)
            val rest = delta - short
            if (rest > 0) transfer(sale, rest, source, eventDate, entryDate, actor, auditActor)
            if (rest < 0) {
                // Both dates of every movement: a note booked late in a closed month has its entry after its date.
                val dates = movements.flatMap { listOf(it.eventDate, entryDates.getValue(it.entryId).date) }
                val floor = (dates + listOfNotNull(eventDate.takeIf { short > 0 })).maxOrNull() ?: eventDate
                transfer(sale, rest, source, maxOf(eventDate, floor), maxOf(entryDate, floor), actor, auditActor)
            }
        }
    }

    private class Movement(
        val saleId: UUID,
        val amount: Long,
        val eventDate: LocalDate,
        val entryId: UUID,
    )

    private fun history(ids: List<UUID>): Map<UUID, List<Movement>> =
        jdbc
            .sql(
                "SELECT sale_id, amount, event_date, entry_id FROM customer_refund_movement " +
                    "WHERE tenant_id = :tenant AND sale_id = ANY(:ids) ORDER BY sale_id, created_at, id",
            ).param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *ids.toTypedArray()))
            .query { rs, _ ->
                Movement(
                    saleId = rs.getObject("sale_id", UUID::class.java),
                    amount = rs.getLong("amount"),
                    eventDate = rs.getObject("event_date", LocalDate::class.java),
                    entryId = rs.getObject("entry_id", UUID::class.java),
                )
            }.list()
            .groupBy { it.saleId }

    /** How far below 0 the payable of a sale goes at its worst date, [lines] being each movement's entry date and amount. */
    private fun shortfall(lines: List<Pair<LocalDate, Long>>): Long {
        var running = 0L
        var lowest = 0L
        lines
            .groupBy({ it.first }, { it.second })
            .toSortedMap()
            .values
            .forEach {
                running += it.sum()
                lowest = minOf(lowest, running)
            }
        return -lowest
    }

    private class SaleRow(
        val id: UUID,
        val number: String,
        val customerId: UUID,
        val total: Long,
        val voided: Boolean,
        val entryId: UUID,
    )

    private fun sales(ids: List<UUID>): List<SaleRow> =
        jdbc
            .sql(
                "SELECT id, number, customer_id, total, status = 'ANULADA' AS voided, entry_id FROM sale " +
                    "WHERE tenant_id = :tenant AND id = ANY(:ids) AND condition = 'CREDITO' ORDER BY id",
            ).param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *ids.toTypedArray()))
            .query { rs, _ ->
                SaleRow(
                    id = rs.getObject("id", UUID::class.java),
                    number = rs.getString("number"),
                    customerId = rs.getObject("customer_id", UUID::class.java),
                    total = rs.getLong("total"),
                    voided = rs.getBoolean("voided"),
                    entryId = rs.getObject("entry_id", UUID::class.java),
                )
            }.list()

    private fun transfer(
        sale: SaleRow,
        delta: Long,
        source: DocumentRef,
        eventDate: LocalDate,
        entryDate: LocalDate,
        actor: UUID,
        auditActor: AuditActor,
    ) {
        // The receivable line of the sale's entry, copied with its account and dimensions (BR-JRN-016).
        val receivable = postings.lines(sale.entryId).first { it.lineNo == 1 }
        val payable = accountFor(sale.id, receivable.accountId)
        val amount = abs(delta)
        val text =
            if (delta > 0) {
                "Traslado a reembolso por pagar · factura ${sale.number}"
            } else {
                "Traslado al saldo de la factura ${sale.number}"
            }

        fun line(
            account: UUID,
            debit: Long,
            credit: Long,
        ) = PostingLine(
            accountId = account,
            debit = debit,
            credit = credit,
            description = text,
            branchId = receivable.branchId,
            costCenterId = receivable.costCenterId,
            businessLineId = receivable.businessLineId,
            projectId = receivable.projectId,
        )
        val movementId = UuidV7.generate(clock.instant())
        val entry =
            postings.post(
                PostingCommand(
                    document = DocumentRef(DocumentType.CUSTOMER_REFUND_TRANSFER, movementId),
                    purpose = PostingPurpose.MAIN,
                    type = TRANSFER_TYPE,
                    date = entryDate,
                    concept = text,
                    reference = sale.number,
                    lines =
                        listOf(
                            line(if (delta > 0) receivable.accountId else payable, amount, 0),
                            line(if (delta > 0) payable else receivable.accountId, 0, amount),
                        ),
                    actor = actor,
                ),
            )
        insert(sale.id, sale.customerId, KIND_TRANSFER, delta, payable, source, entry.id, eventDate, actor, movementId)
        audit.write(
            AuditEvent(
                actor = auditActor,
                action = "customer_refund_payable.transfer",
                entityType = "sale",
                entityId = sale.id,
                after =
                    mapOf(
                        "number" to sale.number,
                        "amount" to delta,
                        "entry" to entry.number,
                        "source" to source.type.name,
                        "sourceId" to source.id.toString(),
                    ),
                severity = AuditSeverity.WARNING,
            ),
        )
    }

    private fun insert(
        saleId: UUID,
        customerId: UUID,
        kind: String,
        amount: Long,
        accountId: UUID,
        source: DocumentRef,
        entryId: UUID,
        eventDate: LocalDate,
        actor: UUID,
        id: UUID = UuidV7.generate(clock.instant()),
    ) {
        jdbc
            .sql(
                "INSERT INTO customer_refund_movement (id, tenant_id, sale_id, customer_id, kind, amount, account_id, document_type, " +
                    "document_id, entry_id, event_date, created_at, created_by) VALUES (:id, :tenant, :sale, :customer, :kind, :amount, " +
                    ":account, :type, :document, :entry, :date, :now, :user)",
            ).param("id", id)
            .param("tenant", TenantContext.require())
            .param("sale", saleId)
            .param("customer", customerId)
            .param("kind", kind)
            .param("amount", amount)
            .param("account", accountId)
            .param("type", source.type.name)
            .param("document", source.id)
            .param("entry", entryId)
            .param("date", eventDate)
            .param("now", clock.instant().toSqlTimestamp())
            .param("user", actor)
            .update()
    }

    private companion object {
        const val ROLE = "CUSTOMER_REFUNDS_PAYABLE"
        const val TRANSFER_TYPE = "AJ"
        const val KIND_NOTE = "NOTA"
        const val KIND_NOTE_VOID = "NOTA_ANULADA"
        const val KIND_TRANSFER = "TRASLADO"
        const val KIND_REFUND = "REEMBOLSO"
        const val KIND_REFUND_VOID = "REEMBOLSO_ANULADO"
    }
}

/** The first day from which a sale's payable holds an amount, by the movements' dates ([byEvent]) and by their entries' ([byEntry]). */
internal class PayableHeld(
    val byEvent: LocalDate,
    val byEntry: LocalDate,
)
