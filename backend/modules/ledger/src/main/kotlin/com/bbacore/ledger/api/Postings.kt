package com.bbacore.ledger.api

import java.time.LocalDate
import java.util.UUID

/** The module that posts an entry (ADR-0016). Each module that posts joins this list with its first posting. */
enum class PostingOrigin {
    TREASURY,
    PURCHASING,
    SALES,

    /** The fixed assets' monthly depreciation (slice 19a stage 4; entry type `DEP`) and write-offs (slice 19b; `BAJ`), BR-NUM-001. */
    ASSETS,

    /** Since slice 12f (ADR-0016, amendment 4): an opening load of stock; since slice 17-adj, an approved stock adjustment. */
    INVENTORY,

    /** Since slice 22 (ADR-0016 amendment 7): a document the ledger itself owns, the year-end closing entry (`CI`, BR-JRN-020). */
    LEDGER,

    /** Since slice 20d (ADR-0016 amendment 6): a payroll run's entry `PL`; since 20e and 20g its payments' entries `EG`. */
    PAYROLL,

    /** Since T-ASOC S4 (BR-ASO-021): a loan's disbursement entry `EG`; S6's subledger entries `DI` (savings, manual payments, applied lots) join it. */
    ASSOCIATION,
}

/** The kind of document an entry belongs to, and the origin that posts it. */
enum class DocumentType(
    val origin: PostingOrigin,
    /**
     * BR-JRN-015: the debit lines of this document's entry copy the account and the dimension values of another entry's credit
     * lines (a supplier payment's, its invoices'), so the ledger does not refuse them because that account or those values are
     * inactive now, or because the account requires a dimension now that the copied line does not carry (2026-11-24); the
     * document module's deferred check proves the copy (migration `pay_supplier_payment`). Since 10a-2 also a cheque's return
     * ([RECEIPT_RETURN]), whose debit lines copy its receipt's credit lines (BR-JRN-016 as widened; migration `sal_receipt_return`).
     */
    val copiesDebits: Boolean = false,
    /**
     * BR-JRN-016: the credit lines of this document's entry copy the account and the dimension values of another entry's debit
     * line (a receipt's, line 1 of the entry of each sale it collects), exempt as [copiesDebits]'s lines are; the document module's
     * deferred check proves the copy (migration `sal_receipt`).
     */
    val copiesCredits: Boolean = false,
    /**
     * BR-JRN-020: every line of this document's entry copies a balance (the year-end closing's), so the ledger does not refuse any of
     * them for an account or a dimension value inactive now, or for a dimension the account requires now; the database's line guard
     * keeps the same exemption through `journal_entry_line.closing`.
     */
    val copiesAllLines: Boolean = false,
) {
    BANK_MOVEMENT(PostingOrigin.TREASURY),

    /** A card processor's payout (UC-TRE-015): its entry `IN` debits the bank and the commission, credits the card receivable (BR-TRE-014). */
    CARD_SETTLEMENT(PostingOrigin.TREASURY),
    SUPPLIER_INVOICE(PostingOrigin.PURCHASING),
    SUPPLIER_PAYMENT(PostingOrigin.PURCHASING, copiesDebits = true),

    /** A sale invoice (UC-SAL-003): its sale entry ([PostingPurpose.MAIN]) and its cost entry ([PostingPurpose.COST]). */
    SALE(PostingOrigin.SALES),

    /** A customer's receipt (UC-SAL-009): its entry `IN` credits the receivables each collected sale debited (BR-SAL-019). */
    RECEIPT(PostingOrigin.SALES, copiesCredits = true),

    /**
     * A cash session's deposit (UC-POS-004): its entry `IN` credits cash and debits, since slice 14e, the `CASH_IN_TRANSIT` account
     * until its confirmation (BR-POS-015); a deposit made before 14e debited its bank's account (BR-POS-002).
     */
    CASH_DEPOSIT(PostingOrigin.SALES),

    /** A cash session's close with a difference (UC-POS-005): its entry `EG` for a shortage, `IN` for an overage (BR-POS-006). */
    CASH_SESSION(PostingOrigin.SALES),

    /**
     * A correction of a closed cash session's deposit (UC-POS-010, increment 10a-2): its entry `TB` moves the deposit to the bank
     * account the bank credited, `EG` posts a shortage and `IN` an overage against "Diferencias de caja" (BR-POS-009).
     */
    CASH_DEPOSIT_CORRECTION(PostingOrigin.SALES),

    /**
     * The confirmation of a cash deposit in transit (UC-POS-021, slice 14e): its entry `TB`, from the bank statement's credit line,
     * debits the bank the line's amount, posts the difference on `CASH_OVERAGE`, `CASH_SHORTAGE_RECEIVABLE` or `CASH_DIFFERENCE` and
     * credits `CASH_IN_TRANSIT` the deposit's amount; `EG` when the bank never credited it (BR-POS-015, BR-POS-016; the proof is the
     * migration `pos_cash_deposit_confirmation`). Voided by UC-POS-022.
     */
    CASH_DEPOSIT_CONFIRMATION(PostingOrigin.SALES),

    /**
     * A cheque receipt's return (UC-SAL-011, increment 10a-2): its entry `EG` credits the bank the receipt debited and debits, line by
     * line, the receivables the receipt credited, copying those credit lines (BR-SAL-022, BR-JRN-016 as widened; the proof is the
     * migration `sal_receipt_return`).
     */
    RECEIPT_RETURN(PostingOrigin.SALES, copiesDebits = true),

    /**
     * A month's depreciation run (UC-AST-007, slice 19a stage 4): its entry `DEP`, dated the month's last day, debits each class's
     * expense account and credits its accumulated account per branch, cost centre and business line (BR-AST-009; the proof is the
     * migration `ast_depreciation`).
     */
    DEPRECIATION_RUN(PostingOrigin.ASSETS),

    /**
     * An opening load of stock (UC-INV-021, slice 12f; ADR-0016 amendment 4): its entry `AP` debits each line's product's fixed
     * inventory account and credits the load's counter account (BR-INV-021).
     */
    STOCK_OPENING(PostingOrigin.INVENTORY),

    /**
     * An asset's approved write-off (UC-AST-013, slice 19b stage 2): its entry `BAJ`, dated the approval's business date, debits the
     * class's accumulated depreciation and the `ASSET_WRITE_OFF` account for the book value, and credits the asset's account for its
     * cost, with the asset's dimensions (BR-AST-015; the proof is the migration `ast_fixed_asset_write_off`). Voided by UC-AST-015.
     */
    FIXED_ASSET_MOVEMENT(PostingOrigin.ASSETS),

    /**
     * An approved stock adjustment (UC-INV-033, slice 17-adj): its entry `AJ` posts each valued line on its product's fixed inventory
     * account and the net difference per business line on the role `INVENTORY_ADJUSTMENT`'s account or the consumption account
     * (BR-INV-031). Never voided: a mistake is corrected by another adjustment (BR-INV-030).
     */
    STOCK_ADJUSTMENT(PostingOrigin.INVENTORY),

    /**
     * A cashier's shortage repayment (UC-POS-017, slice 15b stage 5): its entry `IN` debits the `CASH` role's account and credits
     * the `CASH_SHORTAGE_RECEIVABLE` role's for the amount, both with the recorder's session's branch and the dimensions it names
     * (BR-POS-014; the proof is the migration `pos_cash_shortage_repayment`). Voided by UC-POS-019.
     */
    CASH_SHORTAGE_REPAYMENT(PostingOrigin.SALES),

    /**
     * A payment of ISR withholdings to SAT (UC-PAY-021, slice 14a stage 3): its entry `EG` debits the accounts the month's
     * withholdings credited (normally the role `ISR_WITHHELD`'s) and credits the bank's ledger account for the total, with no
     * dimension (BR-PAY-027; the proof is the migration `pay_sat_payment`). Voided by UC-PAY-023.
     */
    SAT_PAYMENT(PostingOrigin.PURCHASING),

    /**
     * An advance's refund (UC-PAY-033, slice 14c-1 part c): its entry `IN` debits the bank's ledger account with no dimension and
     * credits the account the advance lives on with the advance's branch, for the amount (BR-PAY-031; the proof is the migration
     * `pay_advance_refund`). Voided by UC-PAY-034.
     */
    ADVANCE_REFUND(PostingOrigin.PURCHASING),

    /**
     * A supplier's credit note (UC-PAY-050, slice 14d-1; BR-PAY-049): its entry `CO` debits the payables account for what lowers the
     * cited invoice's payable and the role `SUPPLIER_DEBIT_BALANCES` for the rest, and credits each returned or lowered line on its
     * invoice's own entry line and the IVA (the proof is the migration `pay_supplier_credit_note`). Voided by UC-PAY-053.
     */
    SUPPLIER_CREDIT_NOTE(PostingOrigin.PURCHASING),

    /**
     * A supplier's regularisation note (UC-PAY-055, slice 14d-2; BR-PAY-051): its entry `AJ`, posted when another person approves it,
     * debits the supplier-side account (the role `SUPPLIER_DEBIT_BALANCES`'s for a `CARGO` note) and credits the chosen account, or,
     * for an `ABONO` note, debits the chosen account and credits the supplier's payables account (the proof is the migration
     * `pay_supplier_regularisation`). Voided by UC-PAY-059.
     */
    SUPPLIER_REGULARISATION(PostingOrigin.PURCHASING),

    /**
     * An employee advance's expense report (UC-PAY-044, slice 14c-2; BR-PAY-047): its entry `CO`, posted when another person approves it,
     * debits each receipt's account and credits the account the advance lives on (the proof is the migration
     * `pay_employee_advance_expense_report`). A report with no receipts posts nothing. Voided by UC-PAY-046.
     */
    EXPENSE_REPORT(PostingOrigin.PURCHASING),

    /**
     * An import file's DUCA (UC-PUR-024, slice 16c): its entry `CO` debits the DAI to the account of the role `ADVANCES` and the IVA
     * to the credit account and credits the role `DUCA_PAYABLE`'s for their sum, each line with the file's branch (BR-PUR-017; the
     * proof is the migration `pur_import_file`). Voided by UC-PUR-025.
     */
    IMPORT_DUCA(PostingOrigin.PURCHASING),

    /**
     * An import file's close (UC-PUR-028, slice 16d): its entry `CO` debits each line's landed total to its product's fixed inventory
     * account and credits the import cost account (the role `ADVANCES`'s) for their sum, each line with the file's branch (BR-PUR-019;
     * the proof is the migration `pur_import_close`). Never voided: a closed import is corrected by a new document (c-37 a).
     */
    IMPORT_FILE(PostingOrigin.PURCHASING),

    /**
     * One part of a fiscal year's closing entry (UC-PER-011, slice 22): its entry `CI`, dated 31 December, takes each result account's
     * balance for the year, by dimension, to zero and the net to the `YEAR_RESULT` role's account, at most 499 result lines a part
     * (BR-JRN-020; the proof is the migration `jrn_year_close`). Voided by UC-JRN-006.
     */
    YEAR_CLOSE(PostingOrigin.LEDGER, copiesAllLines = true),

    /**
     * An approved payroll run (UC-PRL-022, slice 20d; ADR-0016 amendment 6): its entry `PL`, dated the period's last day, debits the
     * salary, bonus, employer contribution and provision-expense roles and credits the payables, the withholdings and the provisions,
     * grouped by account and dimensions with no partner (BR-PRL-031; the proof is the migration `prl_payroll_run`). Voided by
     * UC-PRL-025.
     */
    PAYROLL_RUN(PostingOrigin.PAYROLL),

    /**
     * A payroll run's payment (UC-PRL-026, slice 20e): its entry `EG` debits `SALARIES_PAYABLE` per the dimensions the run's entry
     * credited it with and credits the bank's ledger account for the run's net with no dimension (BR-PRL-033; the proof is the
     * migration `prl_payroll_payment`). Voided by UC-PRL-029.
     */
    PAYROLL_PAYMENT(PostingOrigin.PAYROLL),

    /**
     * A payment lot's provisions (UC-PRL-026, T-PRL-RUN RUN-1): the `PL` PROV of the lot's employees, on the period's last day, posted with
     * the lot's payment and voided with it; a zero lot (no money to move) carries its whole `PL` (NOM and PROV) here (BR-PRL-031, BR-PRL-051;
     * registered by `V20261219000000`).
     */
    PAYROLL_LOT(PostingOrigin.PAYROLL),

    /**
     * A month's payment of the IGSS (the worker's and the employer's shares with INTECAP) or of the IRTRA (UC-PRL-030, slice 20g): its
     * entry `EG` debits the liability roles per the dimensions the runs' entries credited them with and credits the bank's ledger
     * account for the amount with no dimension (BR-PRL-035; the proof is the migration `prl_contribution_payment`). Voided by UC-PRL-032.
     */
    PAYROLL_CONTRIBUTION_PAYMENT(PostingOrigin.PAYROLL),

    /**
     * A benefit application paid in cash (UC-PRL-071, BR-PRL-050; T-PRL P4): its own entry `EG`, a debit of the benefit's provision
     * account on the employee's branch, cost centre and business line and a credit of the bank's ledger account for the amount with no
     * dimension; the document is the application. Voided by UC-PRL-072. The proof is the migration `prl_benefit_posting`.
     */
    PAYROLL_BENEFIT_PAYMENT(PostingOrigin.PAYROLL),

    /**
     * A customer's approved regularisation note (UC-SAL-030, slice 15c): its entry `AJ`, a cargo's debit of the customer's receivables
     * and credit of the counter account, an abono's debit of the counter account and credit, per application, of the receivables its
     * target's entry debited, copying those lines (BR-SAL-036, BR-JRN-016 as widened; the proof is the migration
     * `sal_receivable_documents`). Voided by UC-SAL-033.
     */
    CUSTOMER_NOTE(PostingOrigin.SALES, copiesCredits = true),

    /**
     * A sale's authorised fiscal note (UC-SAL-038, slice 15d): the credit note's entry `VE`, the base to `SALES_RETURNS`, the IVA to
     * `VAT_DEBIT` and the total credited to the receivable account the sale's entry debited, copying that line (BR-SAL-038,
     * BR-JRN-016 as widened; the proof is the migration `sal_sale_note`). Voided by UC-SAL-041.
     */
    SALE_NOTE(PostingOrigin.SALES, copiesCredits = true),

    /**
     * A transfer between what a credit sale still owes and what the company owes back to its customer (BR-SAL-050, T-REF stage 4): its
     * entry `AJ` debits one and credits the other for the amount, the receivable line copying the account and dimensions of the sale's
     * line 1; the document is the `customer_refund_movement` (the proof is the migration `sal_customer_refund_movement`). Never voided:
     * what moves back is another transfer.
     */
    CUSTOMER_REFUND_TRANSFER(PostingOrigin.SALES, copiesDebits = true, copiesCredits = true),

    /**
     * A refund to a customer of what is owed on a credit sale (UC-SAL-064, T-REF stage 5, BR-SAL-051): its entry `EG` debits the
     * payable account the sale's first movement fixed, with the dimensions of the sale's line 1, and credits the bank's ledger account,
     * with none (the proof is the migration `sal_customer_refund`). Voided by UC-SAL-067.
     */
    CUSTOMER_REFUND(PostingOrigin.SALES, copiesDebits = true),

    /**
     * A store-credit batch to RR.HH. (UC-SAL-053, slice A2): posts no entry itself (its receipts post theirs as UC-SAL-009's receipts
     * do, `receipt.store_credit_batch_id`); the document type exists only as the holder of the batch's one bank-reference claim
     * (BR-TRE-018, `bank_reference_document_kind_ck`: `STORE_CREDIT_BATCH` / `TRANSFERENCIA`).
     */
    STORE_CREDIT_BATCH(PostingOrigin.SALES),

    /**
     * An association loan's disbursement (UC-ASO-053, T-ASOC S4; BR-ASO-021): its entry `EG` debits the receivable account the recorder
     * names (the product's `LOAN_*` default) and credits the bank's ledger account, one line each, for the amount, with no dimension. It
     * copies no other entry's lines (so no exemption flag); the proof is the migration `aso_disbursement`. Voided by UC-ASO-054.
     */
    ASSOCIATION_DISBURSEMENT(PostingOrigin.ASSOCIATION),

    /**
     * A member's savings record (UC-ASO-081, T-ASOC S6; BR-ASO-029): its entry `DI`, dated the record's date and referenced `AS-<number>`,
     * credits each positive part's account (a withdrawal's negative parts debit it) against one counterpart, with no dimension. It copies
     * no other entry's lines; the proof is the migration `aso_posting`. Voided by UC-ASO-082.
     */
    ASSOCIATION_SAVING(PostingOrigin.ASSOCIATION),

    /**
     * A manual payment on a loan (UC-ASO-081, T-ASOC S6; BR-ASO-029): its entry `DI` credits the loan's stored receivable account the
     * capital and an income account the interest, against one counterpart. A lot's own `LOTE` payment is never posted alone. Voided by
     * UC-ASO-082.
     */
    ASSOCIATION_PAYMENT(PostingOrigin.ASSOCIATION),

    /**
     * An applied lot of discounts for HR (UC-ASO-081, T-ASOC S6; BR-ASO-029): one entry `DI` dated the applied return's payroll entry,
     * the capital per stored receivable account and the interest, against one counterpart (`EMPLOYER_RECEIVABLE` by default). Voided by
     * UC-ASO-082.
     */
    ASSOCIATION_LOT(PostingOrigin.ASSOCIATION),
}

/** Why a document posts an entry: one document may post more than one (a sale and its cost). One live entry per purpose. */
enum class PostingPurpose {
    MAIN,

    /** The cost of what a sale's stock exit took (BR-SAL-015), beside the sale entry of the same sale. */
    COST,
}

/** The document an entry belongs to. */
data class DocumentRef(
    val type: DocumentType,
    val id: UUID,
)

/**
 * One line of a module's posting. Exactly one of [debit] and [credit] is above zero (cents). The dimension values are the
 * line's (BR-JRN-013): each line must carry what its account requires.
 */
data class PostingLine(
    val accountId: UUID,
    val debit: Long,
    val credit: Long,
    val description: String? = null,
    val branchId: UUID? = null,
    val costCenterId: UUID? = null,
    val businessLineId: UUID? = null,
    val projectId: UUID? = null,
)

/**
 * A module's posting. [type] is the entry type from the catalogue (BR-NUM-001: `IN`, `EG`, `TB` for treasury, `CO`, `EG` and `IN` for purchasing, `VE`, `IN`, `EG` and `TB` for sales, `DEP` for assets, `AP` and `AJ` for inventory), [reference] what
 * the books show beside the number (the document's number, or the bank's reference), [actor] the user the entry is recorded for.
 */
data class PostingCommand(
    val document: DocumentRef,
    val purpose: PostingPurpose,
    val type: String,
    val date: LocalDate,
    val concept: String,
    val reference: String?,
    val lines: List<PostingLine>,
    val actor: UUID,
)

/**
 * An entry as the poster sees it. [status] is `POSTED` or `VOIDED`. [date] is the entry's date: the document's own while its month
 * is open, else the day it was recorded in the current month (BR-JRN-018, slice 13b).
 */
data class PostedEntry(
    val id: UUID,
    val number: String,
    val status: String,
    val date: LocalDate,
)

/**
 * An entry's number and state, and its reversal once voided: what a document's page shows of its entry; and its [date] (since slice
 * 13b: the day a sale's DTE is booked when certified, ADR-0023 amendment 3).
 */
data class EntryState(
    val id: UUID,
    val number: String,
    val status: String,
    val reversalId: UUID?,
    val reversalNumber: String?,
    val date: LocalDate,
)

/**
 * One line of a posted entry: its number (1-based, the order the poster sent), its account, its amounts and the dimension values
 * it carries (BR-JRN-013).
 */
data class PostedLine(
    val lineNo: Int,
    val accountId: UUID,
    val debit: Long,
    val credit: Long,
    val branchId: UUID? = null,
    val costCenterId: UUID? = null,
    val businessLineId: UUID? = null,
    val projectId: UUID? = null,
)

/**
 * A document's entry once voided, with its reversal and the reversal's date: the entry's own while its month is open, else the day
 * of the void in the current month (BR-JRN-019, slice 13b).
 */
data class VoidedEntry(
    val id: UUID,
    val number: String,
    val reversalId: UUID,
    val reversalNumber: String,
    val reversalDate: LocalDate,
)

/**
 * How a module posts to the ledger (ADR-0016), in the caller's transaction: the document and its entries commit or fail together.
 * The checks and the SQL are those of a manual entry (UC-JRN-001) and a void (UC-JRN-004), and so are their failures: an
 * `ApiException` with the ledger's codes (`JRN_PERIOD_CLOSED`, `JRN_ACCOUNT_INACTIVE`, `JRN_LINE_DIMENSION_REQUIRED`...), whose
 * `line` is 1-based in [PostingCommand.lines].
 *
 * The dates (slice 13b, ADR-0023; ADR-0016 amendment 5): a module passes its document's own date as [PostingCommand.date], and the
 * ledger picks the entry's date: that date while its month is open, else today (America/Guatemala) in the current month
 * (BR-JRN-018, a late document); the entry keeps the document's date beside its own (`journal_entry.document_date`), which the
 * document's agreement function compares. A void is dated likewise: the entry's own date while its month is open, else today
 * (BR-JRN-019). A document whose own rule keeps it in its month (a depreciation run, an opening load of stock) checks its period
 * strictly first ([checkPeriod]).
 */
interface Postings {
    /**
     * Posts the entry. Locks, in this order: the accounts (shared, in id order), the dimension values (shared), the period of the
     * date (shared: a close waits) and, when that month is closed, the current month's (shared), the number counter. Refuses
     * `JRN_PERIOD_MISSING` and `JRN_PERIOD_FUTURE` for the document's month, and `JRN_PERIOD_CLOSED` only when the current month is
     * closed too, or the document's month is the current one or later. A second live entry for the same document and purpose is
     * refused by the database (an error, not a code: the caller holds its document locked, so it never asks twice).
     */
    fun post(command: PostingCommand): PostedEntry

    /**
     * Voids every live entry of [document] by a reversal (BR-JRN-014) on the entry's date while its month is open, else today in
     * the current month (BR-JRN-019), locking each entry's period shared (and the current month's when it reverses there) and then
     * the entry. The caller locks its document first, so two voids of one document wait for each other. A closed current month
     * refuses it with `JRN_PERIOD_CLOSED`; with each entry locked, every [EntryVoidHolds] is asked, with the reversal's date when it
     * is not the entry's own (conflict #14), and may refuse it with its own code (`TRE_ENTRY_RECONCILED`, ADR-0016 amendment 2).
     * Answers the entries voided, none when the document has no live entry.
     */
    fun voidFor(
        document: DocumentRef,
        reason: String,
        actor: UUID,
    ): List<VoidedEntry>

    /**
     * [voidFor] for the live entries of [document] whose purpose is among [purposes] only; the others stay posted. A credit note whose
     * returned goods could not go out of stock again voids its MAIN entry and keeps its COST entry (slice 15d, BR-SAL-043's terminal
     * outcome); the caller's own agreement proves the pair. Answers the entries voided, none when no live entry has such a purpose.
     */
    fun voidPurposes(
        document: DocumentRef,
        purposes: Set<PostingPurpose>,
        reason: String,
        actor: UUID,
    ): List<VoidedEntry>

    /**
     * What [voidFor] would refuse for the period, checked without writing (UC-SAL-004 step 4): the period each live entry of
     * [document] would be reversed in ([voidFor]'s rule) is locked shared until the end of the caller's transaction (a close waits)
     * and must be open, else `JRN_PERIOD_CLOSED` with its `year` and `month`; then the live entries are locked `FOR NO KEY UPDATE` in
     * id order and every [EntryVoidHolds] is asked with them and each reversal's date as [voidFor] asks it (ADR-0016, amendment 2:
     * `TRE_ENTRY_RECONCILED`, UC-SAL-004 E16). Nothing happens when the document has no live entry. With [keepDate] each entry's
     * own month must be open, `JRN_PERIOD_CLOSED` once it is closed: a sale, undone after its closed month only by a credit note
     * (BR-JRN-019, a-12; UC-SAL-004 E7), whose cancellation then voids on the entry's date.
     */
    fun checkVoid(
        document: DocumentRef,
        keepDate: Boolean = false,
    )

    /**
     * The period of [date], locked shared until the end of the caller's transaction (a close waits) and open, else
     * `JRN_PERIOD_MISSING`, `JRN_PERIOD_FUTURE` or `JRN_PERIOD_CLOSED` with its `year` and `month`; checked without writing. A
     * document that will post on [date] later holds the period with it (UC-POS-005 A6: a cash close waiting for review, BR-POS-007,
     * BR-PER-005). Strict: a closed month refuses even where [post] would post late, so a document whose own rule keeps it in its
     * month (BR-AST-009, BR-INV-021) asks it before it posts.
     */
    fun checkPeriod(date: LocalDate)

    /**
     * The date an entry of a document dated [date] would post on now, by [post]'s rule (BR-JRN-018): [date] while its month is open,
     * else today in the current month; the periods locked shared until the end of the caller's transaction, and [post]'s refusals.
     * Checked without writing: a document that posts later records with it (a supplier invoice waiting for authorisation, BR-PAY-021).
     */
    fun postingDate(date: LocalDate): LocalDate

    /** The entries among [ids] with their reversals, in one read; an id that is not an entry of the tenant is missing. */
    fun states(ids: Collection<UUID>): Map<UUID, EntryState>

    /**
     * The entry [id] locked `FOR NO KEY UPDATE` until the end of the caller's transaction, with its state; null when it is not an
     * entry of the tenant (since slice 14b, UC-PAY-024 and UC-PAY-025). A document that changes what a bank reconciliation shows of
     * its entry (its bank reference) takes it after the document's own lock and before it asks `treasury.api.BankReconciliations`
     * whether the entry is matched: a match takes the entry `FOR SHARE` ([AccountLines.lock]), so the two serialise, and a void,
     * which takes it `FOR NO KEY UPDATE` after the document, waits as well.
     */
    fun lockEntry(id: UUID): EntryState?

    /**
     * The lines of the entry [entryId] in line order, with their dimension values (what a document's page shows of the accounts
     * its entry used, and what a supplier payment copies from its invoices' entries); empty when it is not an entry of the tenant.
     */
    fun lines(entryId: UUID): List<PostedLine>
}
