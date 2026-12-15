package com.bbacore.treasury.api

import com.bbacore.ledger.api.DocumentRef
import java.util.UUID

/** The kinds of bank voucher a reference is unique within, per bank account (BR-TRE-018). */
enum class VoucherKind {
    /** An own cheque: its digits without leading zeros (BR-PAY-016). */
    CHEQUE,
    ACH,
    ELECTRONICO,

    /** A payment to SAT through BancaSAT (BR-PAY-027). */
    BANCASAT,

    /** A deposit slip: a bank movement's, a receipt's into a bank account, a cash deposit's. */
    DEPOSITO,
    NOTA_CREDITO,
    NOTA_DEBITO,
    TRANSFERENCIA,
}

/**
 * The bank reference registry (BR-TRE-018; c-28 a, c-82 c; slice 14b): one live claim per bank account, voucher kind and reference,
 * compared by BR-PAY-016's key (a cheque's digits without leading zeros, any other reference upper-cased without spaces). Every
 * document that carries a bank reference claims it when it is recorded and releases it when it is rejected or voided, or when the
 * reference changes; an own cheque that is voided keeps its number (its caller does not release it). Callers: `purchasing` (supplier
 * payments, payments to SAT), `treasury` (bank movements), `sales` (receipts into a bank account, cash deposits), `payroll` (a run's
 * payment: the transfer's reference and each cheque's number). It joins the
 * caller's transaction and reads under the request's tenant; a claim takes no row lock, and waits on the registry's unique index only
 * for a concurrent claim of the same key, so a caller claims after its document's own locks and before its number counter.
 */
interface BankReferences {
    /** The live document holding [reference] on [bankAccountId] as [kind], or null when it is free. */
    fun holder(
        bankAccountId: UUID,
        kind: VoucherKind,
        reference: String,
    ): DocumentRef?

    /**
     * Claims [reference] on [bankAccountId] as [kind] for [document]; refuses `TRE_REFERENCE_DUPLICATE` (409, `documentType`,
     * `documentId`) when another live document holds it, the one that committed first when two claim it at once.
     */
    fun claim(
        bankAccountId: UUID,
        kind: VoucherKind,
        reference: String,
        document: DocumentRef,
        actor: UUID,
    )

    /** Releases every live claim of [document]; nothing happens when it holds none. */
    fun release(
        document: DocumentRef,
        actor: UUID,
    )

    /**
     * Releases the live claims of [document] of one voucher [kind] only; the others it holds stay (a payroll payment's void frees its
     * transfer reference and keeps its own cheques' numbers, UC-PRL-029, c-82 c). Nothing happens when it holds none of that kind.
     */
    fun release(
        document: DocumentRef,
        kind: VoucherKind,
        actor: UUID,
    )

    /**
     * The reference of [document] changes to [reference]: its live claims are released, then [reference] is claimed on
     * [bankAccountId] as [kind] ([claim]'s refusal). Nothing changes when it already holds that key there.
     */
    fun replace(
        bankAccountId: UUID,
        kind: VoucherKind,
        reference: String,
        document: DocumentRef,
        actor: UUID,
    )
}
