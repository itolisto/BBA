package com.bbacore.sales.sal

import com.bbacore.inventory.api.StockDocument
import com.bbacore.inventory.api.StockDocumentType
import com.bbacore.inventory.api.StockEntries
import com.bbacore.inventory.api.StockReturnLine
import com.bbacore.ledger.api.Accounts
import com.bbacore.ledger.api.PostedLine
import com.bbacore.ledger.api.PostingLine
import com.bbacore.ledger.api.Postings
import com.bbacore.ledger.api.SystemAccounts
import com.bbacore.org.api.DimensionKind
import com.bbacore.partners.api.CustomerTerms
import com.bbacore.partners.api.Customers
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.treasury.api.BankAccounts
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import java.math.BigInteger
import java.time.LocalDate
import java.util.UUID

/** A line of a note priced: its credit (IVA included), its split at the sale's rate (BR-SAL-005) and the goods it takes back. */
internal class PricedNoteLine(
    val saleLineNo: Int,
    val amount: Long,
    val base: Long,
    val vat: Long,
    val quantityReturned: Long,
)

/** A note's lines priced, and what they add up to. */
internal class NotePrice(
    val lines: List<PricedNoteLine>,
) {
    val total: Long = lines.sumOf { it.amount }
    val base: Long = lines.sumOf { it.base }
    val vat: Long = lines.sumOf { it.vat }
}

/** What a note's entry is built from, the note stored or still to be requested; [number] is blank before one is taken. */
internal class NoteFigures(
    val number: String,
    val refundForm: SaleNoteRefund,
    val bankAccountId: UUID?,
    val reference: String?,
    val base: Long,
    val vat: Long,
    val total: Long,
    val branchId: UUID?,
    val costCenterId: UUID?,
    val businessLineId: UUID?,
    val projectId: UUID?,
)

/** The accounts a credit note's MAIN entry names, the payable aside (BR-SAL-038). */
internal class NoteCreditAccounts(
    val returns: UUID,
    val vat: UUID?,
    val receivable: UUID,
)

/** What a goods line's return is worth (cents), as the stock values it. */
internal class ReturnedGoods(
    val saleLineNo: Int,
    val value: Long,
)

/** BR-SAL-005's split of a credit, half up, as the database proves it (`sale_note_lines_agree`); a sale exempt of IVA has none. */
internal fun splitBase(
    amount: Long,
    vatExempt: Boolean,
    rateBp: Int,
): Long = if (vatExempt) amount else (2 * amount * 10_000 + (10_000 + rateBp)) / (2 * (10_000 + rateBp))

/**
 * What a sale's note is worth and what it posts (BR-SAL-038..041, BR-SAL-044, BR-SAL-050): the refusals, the pricing, the split
 * between the sale's balance and what is owed back, the accounts and the lines of its entries. The request, the authorisation and the
 * preview (UC-SAL-070) all come here, so what is shown before is what is posted after. It reads only and takes no lock: whoever writes
 * holds the sale's (and the customer's) lock before calling it, and the preview holds none.
 */
@Component
internal class SaleNotePosting(
    private val jdbc: JdbcClient,
    private val reads: SaleReads,
    private val collections: SaleCollections,
    private val customers: Customers,
    private val systemAccounts: SystemAccounts,
    private val bankAccounts: BankAccounts,
    private val postings: Postings,
    private val stock: StockEntries,
    private val accounts: Accounts,
) {
    /** What a sale line carries now: its net (base plus IVA), and the credit the live notes (pending or authorised) took from it. */
    private class LineRoom(
        val lineNo: Int,
        val productKind: String,
        val net: Long,
        val taken: Long,
        /** Thousandths the line sold, and the goods the live notes (pending or authorised) already take back (BR-SAL-039). */
        val quantity: Long,
        val returned: Long,
    ) {
        val available: Long get() = net - taken
        val remaining: Long get() = quantity - returned
    }

    // ---- refusals and pricing (UC-SAL-036) ----------------------------------------------------------------------------------------

    /** No note, credit or debit, on a sale to the consumer final (BR-SAL-002, BR-CLI-007). */
    fun finalConsumerRefused() = ApiException(SalErrorCode.SAL_SALE_NOTE_NOT_ALLOWED, mapOf("reason" to "FINAL_CONSUMER"))

    /** Why no note may be made on [sale] (BR-SAL-002, BR-SAL-044), or null. */
    fun notAllowed(
        sale: SaleRow,
        debit: Boolean,
    ): String? =
        when {
            sale.assetSale -> "ASSET_SALE"
            // A customer's advance takes a credit note (UC-SAL-036 A3, BR-SAL-033) but never a debit note; a sale that applied advances
            // takes neither.
            (debit && sale.kind == SaleKind.ANTICIPO) || sale.advanceApplied > 0 -> "ADVANCE"
            sale.felStatus == FelStatus.RECHAZADO -> "REJECTED"
            sale.status == SaleStatus.ANULADA -> "ANNULLED"
            sale.status != SaleStatus.EMITIDA || sale.felStatus != FelStatus.CERTIFICADO -> "NOT_CERTIFIED"
            else -> null
        }

    /** What an authorisation refuses of the note's sale before it looks at its figures (UC-SAL-038 E5). */
    fun checkAuthorisation(
        sale: SaleRow,
        debit: Boolean,
        finalConsumer: Boolean,
    ) {
        notAllowed(sale, debit)?.let { throw ApiException(SalErrorCode.SAL_SALE_NOTE_NOT_ALLOWED, mapOf("reason" to it)) }
        if (finalConsumer) throw finalConsumerRefused()
    }

    /** A credit note's refusals before its refund's source is looked at (E3 to E5, E8). */
    fun checkRequest(
        command: SaleNoteCommand,
        sale: SaleRow,
    ) {
        notAllowed(sale, debit = false)?.let { throw ApiException(SalErrorCode.SAL_SALE_NOTE_NOT_ALLOWED, mapOf("reason" to it)) } // E4
        // E3 (V344:R-74, BR-SAL-002): no note to the consumer final. Read unlocked: the flag never changes (the customer's guard), and
        // the till's refund takes the customer's lock afterwards, which a shared lock here would have to be upgraded to.
        if (customers.find(listOf(sale.customerId)).getValue(sale.customerId).finalConsumer) throw finalConsumerRefused()
        // UC-SAL-036 A3 (BR-SAL-033): a customer's advance takes a credit for an error or a discount, in cash or to a bank account; it has
        // no goods to return and an unapplied advance is voided whole, so no devolution and no annulment.
        val advance = sale.kind == SaleKind.ANTICIPO
        if (advance && command.reasonKind !in ADVANCE_REASONS) {
            throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors = listOf(FieldError("reasonKind", FieldErrorCode.NOT_ALLOWED_VALUE)),
            )
        }
        // E5: not before the sale, and BR-TAX-003's 60 days from it.
        if (command.noteDate.isBefore(sale.saleDate)) {
            throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors =
                    listOf(
                        FieldError(SaleNoteService.NOTE_DATE, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to sale.saleDate.toString())),
                    ),
            )
        }
        val deadline = sale.saleDate.plusDays(SaleNoteService.WINDOW_DAYS)
        if (command.noteDate.isAfter(deadline)) {
            throw ApiException(SalErrorCode.SAL_SALE_NOTE_WINDOW_CLOSED, mapOf("deadline" to deadline.toString()))
        }
        // E8 (BR-SAL-040): a credit sale refunds to its balance (SALDO); a cash sale refunds in cash at the till (EFECTIVO, authorised
        // at once by a supervisor's co-signature) or to a bank account (BANCO); never the other way round.
        if (command.refundForm == SaleNoteRefund.SALDO) {
            if (sale.condition != SaleCondition.CREDITO) {
                throw ApiException(SalErrorCode.SAL_SALE_NOTE_REFUND_NOT_ALLOWED, mapOf("reason" to "NOT_CREDIT"))
            }
            if (command.bankAccountId != null || command.reference != null || command.coSignatureId != null) {
                throw ApiException(SalErrorCode.SAL_SALE_NOTE_REFUND_NOT_ALLOWED, mapOf("reason" to "FORM_FIELDS"))
            }
        } else if (sale.condition != SaleCondition.CONTADO) {
            throw ApiException(SalErrorCode.SAL_SALE_NOTE_REFUND_NOT_ALLOWED, mapOf("reason" to "NOT_PAID"))
        }
    }

    /**
     * A credit note's lines priced against what the sale's live notes left, its caps and what it says of the goods (E6, E7, E9,
     * E11; BR-SAL-039, BR-SAL-040, BR-SAL-044, BR-SAL-050). [cashIn] is the cash the sale brought in, read for `EFECTIVO` only.
     */
    fun price(
        command: SaleNoteCommand,
        sale: SaleRow,
        cashIn: Long,
    ): NotePrice {
        val rooms = rooms(sale.id).associateBy { it.lineNo }
        val annulment = command.reasonKind == SaleNoteReason.ANULACION
        val chosen: List<SaleNoteLineCommand> =
            if (annulment) {
                // A2 (E7): the whole open total takes no lines; each line's rest is credited, and each goods line's rest comes back.
                if (command.lines.isNotEmpty()) {
                    throw ApiException(
                        SalErrorCode.SAL_SALE_NOTE_ANNULMENT_TOTAL,
                        mapOf("open" to rooms.values.sumOf { it.available }),
                    )
                }
                // A goods line whose money and units are not both left cannot be annulled whole (BR-SAL-039, BR-SAL-044).
                if (rooms.values.any { it.productKind == SaleService.PRODUCT && (it.available > 0) != (it.remaining > 0) }) {
                    throw ApiException(SalErrorCode.SAL_SALE_NOTE_ANNULMENT_TOTAL, mapOf("open" to rooms.values.sumOf { it.available }))
                }
                rooms.values
                    .filter { it.available > 0 }
                    .map { SaleNoteLineCommand(it.lineNo, it.available, if (it.productKind == SaleService.PRODUCT) it.remaining else 0) }
            } else {
                command.lines
            }
        if (chosen.isEmpty()) {
            throw ApiException(SalErrorCode.SAL_SALE_NOTE_ABOVE_SALE, mapOf("available" to 0))
        }
        val errors = mutableListOf<FieldError>()
        chosen.forEachIndexed { index, line ->
            val room = rooms[line.saleLineNo]
            if (room == null) {
                errors +=
                    FieldError(
                        "${SaleNoteService.LINES}[$index].${SaleNoteService.SALE_LINE_NO}",
                        FieldErrorCode.REFERENCE_NOT_FOUND,
                    )
            }
        }
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
        // Stage 3 (BR-SAL-039): a goods line under a return takes back its quantity and credits that share of its net, half up (the
        // line's rest when it takes back every unit left); under an annulment the rest of both; every other line takes back no goods
        // and credits the amount asked.
        val price =
            NotePrice(
                chosen.mapIndexed { index, line ->
                    priceLine(line, index, rooms.getValue(line.saleLineNo), sale, command.reasonKind)
                },
            )
        val total = price.total
        // E8: a cash refund is at most the cash the sale brought in, less the cash earlier notes gave back (BR-SAL-040), read under the
        // sale's lock and proved again by the database (`sale_note_caps`).
        if (command.refundForm == SaleNoteRefund.EFECTIVO) {
            val rest = cashIn - cashRefunded(sale.id)
            if (total > rest) {
                throw ApiException(
                    SalErrorCode.SAL_SALE_NOTE_REFUND_NOT_ALLOWED,
                    mapOf(
                        "reason" to "ABOVE_CASH",
                        "available" to maxOf(rest, 0),
                    ),
                )
            }
        }
        // UC-SAL-036 A3: the credit is at most what the advance still holds after its live applications (the lines' rooms already take the
        // pending and authorised notes), read under the advance's lock and proved again by the database (`sale_advance_holds`).
        if (sale.kind == SaleKind.ANTICIPO) {
            val open = rooms.values.sumOf { it.available } - advanceApplied(sale.id)
            if (total > open) {
                throw ApiException(
                    SalErrorCode.SAL_SALE_NOTE_REFUND_NOT_ALLOWED,
                    mapOf("reason" to "ABOVE_BALANCE", "available" to maxOf(open, 0)),
                )
            }
        }
        // E8 (BR-SAL-050): a paid sale takes a note too, the rest becoming owed to the customer; the cap leaves out what was never money
        // received: the live and pending notes, the IVA withheld and the abonos stay within the total.
        if (command.refundForm == SaleNoteRefund.SALDO) {
            val available = sale.total - (collections.noteTaken(listOf(sale.id), pending = true)[sale.id] ?: 0)
            if (total > available) throw aboveBalance(available)
        }
        checkGoods(command, price)
        return price
    }

    /**
     * V344 N-103 (UC-SAL-036 E11, BR-SAL-039): a note that takes units back says what happened to them, and cites the warehouse's
     * receipt when the warehouse received them, which a cash refund at the till may leave out; for goods that never left it is optional
     * (V344:N-103c). One that takes none back says neither. After the pricing, because
     * an annulment's units are known only then.
     */
    private fun checkGoods(
        command: SaleNoteCommand,
        price: NotePrice,
    ) {
        val back = price.lines.any { it.quantityReturned > 0 }
        val errors = mutableListOf<FieldError>()
        if (back) {
            if (command.goodsOutcome == null) errors += FieldError(SaleNoteService.GOODS_OUTCOME, FieldErrorCode.REQUIRED)
            val received = command.goodsOutcome == SaleNoteGoodsOutcome.RECIBIDA
            if (received && command.goodsReference == null && command.refundForm != SaleNoteRefund.EFECTIVO) {
                errors += FieldError(SaleNoteService.GOODS_REFERENCE, FieldErrorCode.REQUIRED)
            }
        } else {
            if (command.goodsOutcome != null) {
                errors += FieldError(SaleNoteService.GOODS_OUTCOME, FieldErrorCode.NOT_ALLOWED_VALUE)
            }
            if (command.goodsReference != null) {
                errors += FieldError(SaleNoteService.GOODS_REFERENCE, FieldErrorCode.NOT_ALLOWED_VALUE)
            }
        }
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
    }

    private fun priceLine(
        line: SaleNoteLineCommand,
        index: Int,
        room: LineRoom,
        sale: SaleRow,
        reasonKind: SaleNoteReason,
    ): PricedNoteLine {
        val annulment = reasonKind == SaleNoteReason.ANULACION
        val goods = room.productKind == SaleService.PRODUCT && reasonKind in GOODS_REASONS
        val at = "${SaleNoteService.LINES}[$index]"
        if (goods && !annulment && line.quantityReturned <= 0) {
            throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors = listOf(FieldError("$at.${SaleNoteService.QUANTITY_RETURNED}", FieldErrorCode.REQUIRED)),
            )
        }
        if (!goods && line.quantityReturned > 0) {
            throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors = listOf(FieldError("$at.${SaleNoteService.QUANTITY_RETURNED}", FieldErrorCode.NOT_ALLOWED_VALUE)),
            )
        }
        if (goods && line.quantityReturned > room.remaining) { // E9, BR-SAL-039
            throw ApiException(
                SalErrorCode.SAL_SALE_NOTE_RETURN_ABOVE_SOLD,
                mapOf("line" to line.saleLineNo, "available" to room.remaining, "index" to index),
            )
        }
        val amount =
            if (goods && !annulment) {
                if (line.quantityReturned == room.remaining) {
                    room.available
                } else {
                    shareOf(room.net, line.quantityReturned, room.quantity)
                }
            } else {
                line.amount
                    ?: throw ApiException(
                        GenericErrorCode.VALIDATION_FAILED,
                        fieldErrors = listOf(FieldError("$at.${SaleNoteService.AMOUNT}", FieldErrorCode.REQUIRED)),
                    )
            }
        if (amount < 1 || amount > room.available) { // E6, BR-SAL-044
            throw ApiException(
                SalErrorCode.SAL_SALE_NOTE_ABOVE_SALE,
                mapOf("line" to line.saleLineNo, "available" to room.available, "index" to index),
            )
        }
        val base = splitBase(amount, sale.vatExempt, sale.vatRateBp)
        return PricedNoteLine(line.saleLineNo, amount, base, amount - base, line.quantityReturned)
    }

    // ---- the split and the accounts (UC-SAL-038) ----------------------------------------------------------------------------------

    /**
     * What a credit note of [total] would move to the payable when authorised now (BR-SAL-050), 0 for a refund in cash or to a bank
     * account, after E6: what the authorised notes and the receipts left, read again under the sale's lock (BR-SAL-040, BR-SAL-044).
     */
    fun owedBack(
        sale: SaleRow,
        form: SaleNoteRefund,
        total: Long,
    ): Long {
        val authorised = authorisedTotal(sale.id)
        // A customer's advance also holds what its live applications took (UC-SAL-036 A3).
        val applied = if (sale.kind == SaleKind.ANTICIPO) advanceApplied(sale.id) else 0
        if (authorised + applied + total > sale.total) {
            throw ApiException(SalErrorCode.SAL_SALE_NOTE_ABOVE_SALE, mapOf("available" to sale.total - authorised - applied))
        }
        if (form != SaleNoteRefund.SALDO) return 0
        val available = sale.total - (collections.noteTaken(listOf(sale.id), pending = false)[sale.id] ?: 0)
        if (total > available) throw aboveBalance(available)
        return movedByNote(sale, total)
    }

    /**
     * Step 5: the accounts, the roles' now (E7), and the receivable account the sale was issued on. A bank refund's account is read
     * again, shared with [lockBank]: deactivated since the request, the authorisation answers 400 on the field instead of the
     * database's refusal at commit (a 500).
     */
    fun creditAccounts(
        sale: SaleRow,
        note: NoteFigures,
        lockBank: Boolean,
    ): NoteCreditAccounts {
        // A credit on a customer's advance debits the CUSTOMER_ADVANCES role's account, which its invoice credited, in place of the
        // returns'.
        val returnsRole =
            if (sale.kind == SaleKind.ANTICIPO) SaleNoteService.ROLE_CUSTOMER_ADVANCES else SaleNoteService.ROLE_RETURNS
        val returns = roleAccount(returnsRole)
        val vatAccount = if (note.vat > 0) roleAccount(SaleNoteService.ROLE_VAT_DEBIT) else null
        // The account the note credits: the sale's receivable (SALDO, a copied line), the CASH role's (EFECTIVO) or the bank account's
        // ledger account (BANCO); the database proves each (sale_note_guard, sale_note_entry_agrees).
        val receivable =
            when (note.refundForm) {
                SaleNoteRefund.SALDO -> {
                    sale.debitAccountId
                }

                SaleNoteRefund.NINGUNO -> {
                    error("a debit note is not a credit")
                }

                SaleNoteRefund.EFECTIVO -> {
                    roleAccount(SaleNoteService.ROLE_CASH)
                }

                SaleNoteRefund.BANCO -> {
                    val bankId = checkNotNull(note.bankAccountId)
                    val bank = bankAccounts.find(listOf(bankId), forShare = lockBank)[bankId]
                    if (bank == null || !bank.active) {
                        throw ApiException(
                            GenericErrorCode.VALIDATION_FAILED,
                            fieldErrors = listOf(FieldError(SaleNoteService.BANK_ACCOUNT_ID, FieldErrorCode.REFERENCE_INACTIVE)),
                        )
                    }
                    bank.ledgerAccountId
                }
            }
        return NoteCreditAccounts(returns, vatAccount, receivable)
    }

    /**
     * The goods of [returned] (sale line and thousandths, in the note's line order) as the stock takes them back: each against the exit
     * of its own sale line, the line's place among the sale's goods lines of its product.
     */
    fun stockReturns(
        sale: SaleRow,
        returned: List<Pair<Int, Long>>,
    ): List<StockReturnLine> {
        val lines = reads.lines(sale.id)
        val goods = lines.filter { it.productKind == SaleService.PRODUCT && it.productId != null }.groupBy { it.productId }
        return returned.map { (lineNo, quantity) ->
            val product = checkNotNull(lines.first { it.lineNo == lineNo }.productId) { "a goods line names its product" }
            StockReturnLine(product, goods.getValue(product).indexOfFirst { it.lineNo == lineNo }, quantity)
        }
    }

    // ---- the lines of the entries -------------------------------------------------------------------------------------------------

    /**
     * Step 6: a credit note's MAIN entry (BR-SAL-038, BR-JRN-016): the base to returns, the IVA to the IVA debit account, the total
     * credited to the account of [accounts] up to what is not [owed] and to [payable] with the rest (BR-SAL-050), each with the note's
     * branch and dimensions.
     */
    fun creditLines(
        sale: SaleRow,
        note: NoteFigures,
        accounts: NoteCreditAccounts,
        owed: Long,
        payable: UUID?,
    ): List<PostingLine> {
        fun line(
            account: UUID,
            debit: Long,
            credit: Long,
            text: String,
        ) = PostingLine(
            accountId = account,
            debit = debit,
            credit = credit,
            description = text.take(MAX_LINE_TEXT),
            branchId = note.branchId,
            costCenterId = note.costCenterId,
            businessLineId = note.businessLineId,
            projectId = note.projectId,
        )
        return listOfNotNull(
            line(
                accounts.returns,
                note.base,
                0,
                "Nota de crédito ${note.number} · ${if (sale.kind == SaleKind.ANTICIPO) "anticipo" else "devolución"}",
            ),
            accounts.vat?.let { line(it, note.vat, 0, "IVA de la nota ${note.number}") },
            line(accounts.receivable, 0, note.total - owed, "Nota de crédito ${note.number} a factura ${sale.number}${refundText(note)}")
                .takeIf { note.total > owed },
            payable?.let { line(it, 0, owed, "Por devolver al cliente, factura ${sale.number}") },
        )
    }

    /**
     * The lines of the note's COST entry, two per returned line worth something, in the note's line order: the inventory account
     * debited and the cost account credited, those of the sale's own cost entry for that sale line (its pair `2r - 1`, `2r`, r being
     * the line's place among the sale's lines with a cost), with its dimensions. None when the returns are worth nothing.
     */
    fun costLines(
        sale: SaleRow,
        number: String,
        returned: List<ReturnedGoods>,
    ): List<PostingLine> {
        val worth = returned.filter { it.value > 0 }
        if (worth.isEmpty()) return emptyList()
        val saleEntry =
            postings
                .lines(
                    checkNotNull(sale.costEntryId) { "a sale with returned value has its cost entry" },
                ).associateBy { it.lineNo }
        val ranked = reads.lines(sale.id).filter { (it.cost ?: 0) > 0 }.map { it.lineNo }
        return worth.flatMap { part ->
            val rank = ranked.indexOf(part.saleLineNo) + 1
            check(rank > 0) { "a returned line with value has a cost" }
            val inventory = saleEntry.getValue(2 * rank)
            val cost = saleEntry.getValue(2 * rank - 1)
            listOf(
                PostingLine(
                    inventory.accountId,
                    part.value,
                    0,
                    "Nota $number · devolución de línea ${part.saleLineNo}".take(MAX_LINE_TEXT),
                    inventory.branchId,
                    inventory.costCenterId,
                    inventory.businessLineId,
                    inventory.projectId,
                ),
                PostingLine(
                    cost.accountId,
                    0,
                    part.value,
                    "Nota $number · costo de línea ${part.saleLineNo}".take(MAX_LINE_TEXT),
                    cost.branchId,
                    cost.costCenterId,
                    cost.businessLineId,
                    cost.projectId,
                ),
            )
        }
    }

    /** A debit note's accounts: the customer's own receivables account ([own]), else the role's; the IVA debit account's with IVA. */
    fun debitAccounts(
        own: UUID?,
        vat: Long,
    ): Pair<UUID, UUID?> =
        (own ?: roleAccount(SaleNoteService.ROLE_RECEIVABLES)) to
            if (vat > 0) roleAccount(SaleNoteService.ROLE_VAT_DEBIT) else null

    /**
     * A debit note's entry (BR-SAL-041): the total to [receivable], each line's base ([noteBases], sale line and base) to the account
     * and dimensions of the sale's own credit line for that sale line, and the IVA to [vatAccount].
     */
    fun debitLines(
        sale: SaleRow,
        note: NoteFigures,
        receivable: UUID,
        vatAccount: UUID?,
        noteBases: List<Pair<Int, Long>>,
    ): List<PostingLine> {
        // The sale's entry: its debit lines first, then one credit per sale line with a base (BR-SAL-014), in line order.
        val saleLines = postings.lines(sale.entryId)
        val debitCount = saleLines.count { it.debit > 0 }
        val credits = saleLines.filter { it.credit > 0 }.sortedBy { it.lineNo }
        val ranked = reads.lines(sale.id).filter { it.base + it.advanceBase > 0 }.map { it.lineNo }

        fun line(
            account: UUID,
            debit: Long,
            credit: Long,
            text: String,
            copied: PostedLine? = null,
        ) = PostingLine(
            accountId = account,
            debit = debit,
            credit = credit,
            description = text.take(MAX_LINE_TEXT),
            branchId = if (copied != null) copied.branchId else note.branchId,
            costCenterId = if (copied != null) copied.costCenterId else note.costCenterId,
            businessLineId = if (copied != null) copied.businessLineId else note.businessLineId,
            projectId = if (copied != null) copied.projectId else note.projectId,
        )
        val lines =
            listOfNotNull(
                line(receivable, note.total, 0, "Nota de débito ${note.number} a factura ${sale.number}"),
            ) +
                noteBases.map { (saleLineNo, base) ->
                    val source = credits[ranked.indexOf(saleLineNo)]
                    line(source.accountId, 0, base, "Nota de débito ${note.number} · línea $saleLineNo", source)
                } +
                listOfNotNull(vatAccount?.let { line(it, 0, note.vat, "IVA de la nota ${note.number}") })
        check(debitCount >= 1) { "a sale's entry debits at least one line" }
        return lines
    }

    // ---- what would post, before it posts (V344 N-108; UC-SAL-035, UC-SAL-070) ----------------------------------------------------

    /**
     * What a credit note of [note] with the goods of [returned] would post if authorised on [date]: the authorisation's checks in its
     * order and its lines, with no lock and no write. What it would refuse is carried in the answer with [carryRefusal], else thrown.
     * The ledger's own checks of the entry (an inactive account or dimension, a required dimension, a closed month) are not run here.
     */
    fun shownCredit(
        sale: SaleRow,
        note: NoteFigures,
        returned: List<Pair<Int, Long>>,
        finalConsumer: Boolean,
        date: LocalDate,
        permissions: Set<String>,
        carryRefusal: Boolean,
    ): SaleNotePostingResponse {
        var owed: Long? = null
        var main: List<PostingLine> = emptyList()
        var cost: List<PostingLine> = emptyList()
        var refusal: SaleNoteRefusal? = null
        try {
            checkAuthorisation(sale, debit = false, finalConsumer)
            val back = owedBack(sale, note.refundForm, note.total)
            owed = back
            val credited = creditAccounts(sale, note, lockBank = false)
            val payable = if (back > 0) payableAccount(sale) else null
            val values = returnValues(sale, note, returned, date)
            main = creditLines(sale, note, credited, back, payable)
            cost = costLines(sale, note.number, values)
        } catch (refused: ApiException) {
            if (!carryRefusal) throw refused
            refusal = refusalOf(refused)
        }
        val lowered = owed?.let { if (note.refundForm == SaleNoteRefund.SALDO) note.total - it else 0 }
        return shown(note, lowered, owed, main, cost, returned.isNotEmpty(), refusal, permissions)
    }

    /** [shownCredit] for a debit note: its entry only, no split, no goods (BR-SAL-041). */
    fun shownDebit(
        sale: SaleRow,
        note: NoteFigures,
        noteBases: List<Pair<Int, Long>>,
        customer: CustomerTerms,
        permissions: Set<String>,
    ): SaleNotePostingResponse {
        var main: List<PostingLine> = emptyList()
        var refusal: SaleNoteRefusal? = null
        try {
            checkAuthorisation(sale, debit = true, customer.finalConsumer)
            val (receivable, vatAccount) = debitAccounts(customer.receivablesAccountId, note.vat)
            main = debitLines(sale, note, receivable, vatAccount, noteBases)
        } catch (refused: ApiException) {
            refusal = refusalOf(refused)
        }
        return shown(note, null, null, main, emptyList(), false, refusal, permissions)
    }

    /**
     * The account `SaleRefundPayables.accountFor` would use for [sale], read without its lock: the one its first movement fixed, else
     * the role's, never the account the sale debited.
     */
    private fun payableAccount(sale: SaleRow): UUID =
        jdbc
            .sql(
                "SELECT account_id FROM customer_refund_movement WHERE tenant_id = :tenant AND sale_id = :sale ORDER BY created_at, id LIMIT 1",
            ).param("tenant", TenantContext.require())
            .param("sale", sale.id)
            .query(UUID::class.java)
            .optional()
            .orElse(null)
            ?: systemAccounts.accountFor(ROLE_REFUNDS_PAYABLE)?.takeIf { it != sale.debitAccountId }
            ?: throw ApiException(SalErrorCode.SAL_SYSTEM_ACCOUNT_MISSING, mapOf("role" to ROLE_REFUNDS_PAYABLE))

    private fun returnValues(
        sale: SaleRow,
        note: NoteFigures,
        returned: List<Pair<Int, Long>>,
        date: LocalDate,
    ): List<ReturnedGoods> {
        if (returned.isEmpty()) return emptyList()
        val values =
            stock.saleNoteReturnValues(
                StockDocument(StockDocumentType.SALE, sale.id, sale.number),
                checkNotNull(note.branchId) { "a sale has its branch" },
                date,
                stockReturns(sale, returned),
            )
        return returned.mapIndexed { index, (lineNo, _) -> ReturnedGoods(lineNo, values[index]) }
    }

    private fun refusalOf(refused: ApiException) = SaleNoteRefusal(refused.errorCode.code, refused.params, refused.fieldErrors)

    /** Today's access (V344:N-108a): the amounts for everyone, the accounts with `journal.read`, the cost also `stock_cost.read`. */
    private fun shown(
        note: NoteFigures,
        balanceLowered: Long?,
        refundOwed: Long?,
        main: List<PostingLine>,
        cost: List<PostingLine>,
        goods: Boolean,
        refusal: SaleNoteRefusal?,
        permissions: Set<String>,
    ): SaleNotePostingResponse {
        val entryHidden = SalPermissions.JOURNAL_READ !in permissions
        val costHidden = goods && (entryHidden || SalPermissions.STOCK_COST_READ !in permissions)
        val visible = if (refusal != null || entryHidden) emptyList() else main + if (costHidden) emptyList() else cost
        val named = accounts.find(visible.map { it.accountId }.distinct(), forShare = false)

        fun entryOf(lines: List<PostingLine>) =
            lines.map {
                val account = named.getValue(it.accountId)
                SaleNoteEntryLine(it.accountId, account.code, account.name, it.debit, it.credit)
            }
        return SaleNotePostingResponse(
            base = note.base,
            vat = note.vat,
            total = note.total,
            balanceLowered = balanceLowered,
            refundOwed = refundOwed,
            entryHidden = entryHidden,
            costEntryHidden = costHidden,
            entry = if (refusal != null || entryHidden) null else entryOf(main),
            costEntry = if (refusal != null || entryHidden || costHidden) null else entryOf(cost),
            refusal = refusal,
        )
    }

    // ---- helpers ------------------------------------------------------------------------------------------------------------------

    /** A note's figures from a request not yet written: the sale's dimensions, which the note copies. */
    fun figures(
        command: SaleNoteCommand,
        sale: SaleRow,
        price: NotePrice,
        number: String,
    ): NoteFigures =
        NoteFigures(
            number = number,
            refundForm = command.refundForm,
            bankAccountId = command.bankAccountId,
            reference = command.reference,
            base = price.base,
            vat = price.vat,
            total = price.total,
            branchId = sale.dimensions[DimensionKind.BRANCH],
            costCenterId = sale.dimensions[DimensionKind.COST_CENTER],
            businessLineId = sale.dimensions[DimensionKind.BUSINESS_LINE],
            projectId = sale.dimensions[DimensionKind.PROJECT],
        )

    private fun roleAccount(role: String): UUID =
        systemAccounts.accountFor(role)
            ?: throw ApiException(SalErrorCode.SAL_SYSTEM_ACCOUNT_MISSING, mapOf("role" to role))

    /** [quantity] of a line's [total] thousandths of its [net], half up in exact integers: what a part of the goods credits (BR-SAL-039). */
    private fun shareOf(
        net: Long,
        quantity: Long,
        total: Long,
    ): Long =
        BigInteger
            .valueOf(net)
            .multiply(BigInteger.valueOf(quantity))
            .multiply(BigInteger.TWO)
            .add(BigInteger.valueOf(total))
            .divide(BigInteger.valueOf(total).multiply(BigInteger.TWO))
            .toLong()

    /** The live applications' total of the advance [advanceId] (those of a sale still EMITIDA), read under the advance's lock. */
    private fun advanceApplied(advanceId: UUID): Long =
        jdbc
            .sql(
                "SELECT coalesce(sum(a.amount), 0) AS amount FROM sale_advance_application a " +
                    "JOIN sale f ON f.tenant_id = a.tenant_id AND f.id = a.sale_id " +
                    "WHERE a.tenant_id = :tenant AND a.advance_sale_id = :advance AND f.status = 'EMITIDA'",
            ).param("tenant", TenantContext.require())
            .param("advance", advanceId)
            .query { rs, _ -> rs.getLong("amount") }
            .single()

    /** Each line of [saleId] with the credit its pending and authorised notes took, read under the sale's lock. */
    private fun rooms(saleId: UUID): List<LineRoom> {
        val taken =
            jdbc
                .sql(
                    "SELECT x.sale_line_no, coalesce(sum(x.amount) FILTER (WHERE t.status <> 'ANULADA'), 0) AS amount, " +
                        "sum(x.quantity_returned) AS quantity FROM sale_note_line x " +
                        "JOIN sale_note t ON t.tenant_id = x.tenant_id AND t.id = x.note_id " +
                        // BR-SAL-043: a cancelled note whose goods stayed in stock still counts its returned quantities.
                        "WHERE x.tenant_id = :tenant AND x.sale_id = :sale AND t.type = 'NCV' AND " +
                        "(t.status IN ('PENDIENTE', 'AUTORIZADA') OR (t.status = 'ANULADA' AND t.stock_kept)) " +
                        "GROUP BY x.sale_line_no ORDER BY x.sale_line_no",
                ).param("tenant", TenantContext.require())
                .param("sale", saleId)
                .query { rs, _ -> rs.getInt("sale_line_no") to (rs.getLong("amount") to rs.getLong("quantity")) }
                .list()
                .toMap()
        return reads.lines(saleId).map {
            val took = taken[it.lineNo]
            LineRoom(it.lineNo, it.productKind, it.base + it.vat, took?.first ?: 0, it.quantity, took?.second ?: 0)
        }
    }

    /** BR-SAL-050: what a credit of [total] moves to the payable of [sale], under its lock: what it takes past the open balance. */
    private fun movedByNote(
        sale: SaleRow,
        total: Long,
    ): Long {
        val paid = collections.collected(listOf(sale.id))[sale.id] ?: 0
        val figures = collections.refundFigures(listOf(sale.id))[sale.id]
        return maxOf(paid + total - sale.total, figures?.refunded ?: 0, 0) - (figures?.moved ?: 0)
    }

    private fun aboveBalance(available: Long) =
        ApiException(SalErrorCode.SAL_SALE_NOTE_REFUND_NOT_ALLOWED, mapOf("reason" to "ABOVE_BALANCE", "available" to maxOf(available, 0)))

    private fun cashRefunded(saleId: UUID): Long =
        jdbc
            .sql(
                "SELECT coalesce(sum(total), 0) FROM sale_note WHERE tenant_id = :tenant AND sale_id = :sale " +
                    "AND status = 'AUTORIZADA' AND type = 'NCV' AND refund_form = 'EFECTIVO'",
            ).param("tenant", TenantContext.require())
            .param("sale", saleId)
            .query(Long::class.java)
            .single()

    private fun authorisedTotal(saleId: UUID): Long =
        jdbc
            .sql(
                "SELECT coalesce(sum(total), 0) FROM sale_note WHERE tenant_id = :tenant AND sale_id = :sale " +
                    "AND status = 'AUTORIZADA' AND type = 'NCV'",
            ).param("tenant", TenantContext.require())
            .param("sale", saleId)
            .query(Long::class.java)
            .single()

    private fun refundText(note: NoteFigures): String =
        when (note.refundForm) {
            SaleNoteRefund.SALDO, SaleNoteRefund.NINGUNO -> ""
            SaleNoteRefund.EFECTIVO -> " · reintegro en efectivo"
            SaleNoteRefund.BANCO -> " · reintegro por banco ${note.reference.orEmpty()}"
        }

    private companion object {
        private val ADVANCE_REASONS = setOf(SaleNoteReason.ERROR, SaleNoteReason.DESCUENTO)

        /** The reasons under which a goods line takes its goods back (BR-SAL-039); a discount or an error credits money only. */
        private val GOODS_REASONS = setOf(SaleNoteReason.DEVOLUCION, SaleNoteReason.ANULACION)
        private const val MAX_LINE_TEXT = 200
        private const val ROLE_REFUNDS_PAYABLE = "CUSTOMER_REFUNDS_PAYABLE"
    }
}
