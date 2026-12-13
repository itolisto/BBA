# Increment 15 (sales completion) split into slices (draft for approval, 2026-12-07)

**Scope and ids.** Track T4. It takes these answers:
- c-40..c-43, a-12 and a-36 (review 2026-12-01, 4i);
- c-51 b, c-52 a and c-92 a..c-101 a (2026-12-07);
- c-69 c, whose customer document lands here (plan §5e).

Ids reserved for T4: UC-SAL-020..034, UC-POS-012..019, UC-BIL-001..009 and UC-CLI-010..012; BR-SAL-030..044, BR-POS-010..019, BR-BIL-005..012 and BR-CLI-013..015. The ids below are proposals; each slice confirms them in its own list.

**Order:** 15a, then 15b, then 15c, then 15d, then increment 21. Every card sits in exactly one slice.

**15a: quotes and statements of account (c-96 b, c-97 a, c-98 b). It can start now.** A quote is a priced offer to an `ACTIVO` customer or to a prospect: catalogue lines, a header discount and a validity in days, printed through the browser. It is copied into a new sale with the quoted prices while it is still valid, and one quote gives one live sale. The customer and supplier statements of account cover a date range: opening balance, movements, closing balance and open documents, with a print layout and a CSV. The slice posts nothing and touches no void path, period, approval or ledger table. Nothing in 12d, 12e or 13 changes it, which is why it goes first. It does touch other ground: one numbering series type (`COT`), an optional `quoteId` on UC-SAL-003, which T2 and T3 also revise, and the supplier's statement in `purchasing` (T3's module). Ids: UC-SAL-020..025 and BR-SAL-030..032. The supplier's statement needs one UC-PAY id and one BR-PAY id from the orchestrator. Full list: `15a.md`.

**15b: POS completion (c-40, c-42 with c-93 a, c-43, c-52 a provisional, c-92 a, c-94 b, c-101 a). Designed now; built after 12d and 12e merge.**
- **What it builds:**
  - payment references required at the counter: the transfer reference and the card voucher's authorisation number (c-40);
  - cash terminals: one open session per terminal, the cashier picking a free terminal of the branch, which revises BR-POS-001 (c-42, c-93 a);
  - ASTRA's cash-difference limit at Q0, through the seeds (c-43);
  - mixed payment: cash plus card, both above 0, adding up exactly to the total, with no change given (c-92 a);
  - two system roles that replace the single `CASH_DIFFERENCE`, both provisional until a-32 is confirmed (c-52 a): 112040111 for a shortage owed by the cashier and 421010105 for an overage;
  - the reviewer deciding, with a reason, whether the cashier or the company absorbs a shortage (c-94 b);
  - the seeded profile "Supervisor de tienda" (c-101 a).
- **It is not posting-free:**
  - c-92 gives the sale entry two debit lines, so the single debit line in `sale_entry_agrees` must change (`UseCase-SAL.md:108`; BR-SAL-014 and BR-POS-003 are revised);
  - c-52 and c-94 rewrite the close's entry (BR-POS-006, BR-POS-007) and add system roles in `ledger` (BR-COA-007).
- **Questions for its own list:**
  - which account takes a shortage the company absorbs, since c-52's card leaves 613010108 unused (proposed: keep `CASH_DIFFERENCE`, provisional, as the loss role);
  - what a difference within a non-zero limit does;
  - whether the supervisor's codes are company-wide, as every code is today.
- **When the profile lands.** 12d (T2) creates c-41/c-66 a's price-authorisation code, and this profile is its holder at the store. The 15d guard below needs the same profile. So the profile and its seed are proposed as 15b's first stage, right after 12d merges. Until then, 12d could grant the code to `ADMIN` only; that is T2's call.
- **Collisions:**
  - T3's c-85 a, c-86 a and c-87 c rewrite the deposit's posting in `sales.pos`, and c-86 a replaces UC-POS-010/011 using the a-32 accounts. Proposed: 15b builds the roles, and T3's deposit work rebases on them.
  - 13's forced close (c-71 a) meets sessions in review.
  - 12d also edits the counter screen.
- **Ids:** UC-POS-012..014 and BR-POS-010..014.

**15c: the customer regularisation note, carrying the returned cheque's administrative note (c-69 c, a-36, c-95 a). After 12e merges and after 14's receipt changes.**
- **The document.** A non-fiscal "nota de cargo" or "nota de abono" to a customer: no DTE, no IVA, authorised by another person (c-69 c). Besides sales, receipts and the notes, it is the only document that moves a customer's balance.
- **The returned cheque's fee (a-36)** is a "nota de cargo" created from the return. Its amount is the bank's debit note for that return, the UC-TRE-012 movement, which the note links to (c-95 a).
- **What it changes:**
  - it posts through `ledger.api.Postings`;
  - it changes C-005 (BR-CLI-005, `customer_balance_write()`), the aging at a date (BR-SAL-021) and 15a's statements;
  - receipts must apply to a "nota de cargo" as they do to a sale (`receipt_application`, BR-SAL-017, BR-SAL-019).
- **Proposed guard:** an abono may not credit a sales account or an IVA-debit account. A fiscal reduction is 15d's credit note.
- **Serial core.** The authorisation is a new approval subject (an ADR-0017 amendment).
- **Order against T3.** T3's 14 also writes `sales.rec`: c-88 b's withholding at the receipt, and R2. Proposed: those go first.
- **Not here:** the supplier side is 14's (plan:250).
- **Ids:** UC-SAL-026..028 and BR-SAL-033..035. UC-CLI-010..012 and BR-CLI-013..015 are kept for whatever this list finds on the customer side.

**15d: fiscal credit and debit notes (c-51 b provisional, c-99 b, c-100 a, a-12). After 12e, 13, 15b and 15c.**
- **Conflict #6.** c-51 b decides it provisionally until a-05: BR-SAL-002 (Draft) is revised to V136's behaviour, BR-SAL-003 is superseded when this slice is written, and the conflict row stays, marked provisional.
- **The flow:**
  - a partial NCRE or NDEB posts when issued, with no approval;
  - a total annulment by note, for the exact total and leaving the sale `ANULADA_CON_NCV`, goes through request, authorisation by another person and posting;
  - BR-TAX-003's window of 60 days applies (a-02).
- **Returned goods (c-99 b):** a returned line comes back to stock at the cost it left with and reverses its cost of sales. That needs a new kind in `inventory.api.StockEntries`, T2's module.
- **Refunds (c-100 a):** cash from the open session, which lowers its expected cash (BR-POS-001), or transfer or cheque through an approved payment.
- **The void window (a-12):** a sale is voided only until the end of its issue month, which changes `dteCancellationDeadline` (BR-SAL-001) together with 13's c-75 a. It belongs here because shrinking the window before notes exist leaves no way out.
- **Certification:** the certifier gains NCRE and NDEB (`sales.api.FelCertifier`; the simulator is in `integrations`, T7).
- **Accounts:** the note's account is a provisional value. V136 posts to the legacy 4190; the V41 candidates are 4110105 and 4110205.
- **Design point: refunds by payment.** Neither `sales` nor `purchasing` depends on the other (`backend/CLAUDE.md:31-32`). A refund paid as an approved payment therefore needs either an interface in `purchasing.api` that `sales` implements, or a refund payment owned by `sales` and approved through the engine.
  - Not verified: whether 14 makes customers payees. Plan §2 line 56 reads "employees/customers as payees (c-31 a)", while review 4i reads c-31 a as "employees as payees and credit customers".
- **Money hole, to put to the user in 15d's list:**
  - c-51 b posts a partial credit note with no second person, and c-100 a refunds it in cash from the open till.
  - A seller could therefore issue a sale, then a "partial" note for 99 % of it, and take the cash out. That is a void by its author with cash leaving the till (BR-APR-007), and it bypasses `sale.void`, held only by `FIN_GER` and `ADMIN`. Two notes of 50 % each do the same, so any guard must be cumulative per sale.
  - Proposed guards:
    - (a) cash leaves the till for a note only with the authorisation of the c-101 supervisor, by c-66 a's mechanism, never the note's author;
    - (b) a note against a sale the note's author issued needs that second person too;
    - (c) cash is refunded only up to what that sale put in a drawer as cash;
    - (d) the alternative to (b): a sale's notes above a cumulative share of its total (50 %) need the annulment's authorisation.
  - Recommendation: (a), (b) and (c). A supervisor on the spot keeps ordinary returns fast.
- **Ids:** UC-SAL-029..034 and BR-SAL-036..044; UC-POS-015..016 if the till refund needs its own use case.
- **Serial core:** posting, voids, the period, an approval subject and certification. The advisor is consulted before this list.

**Then increment 21: batch billing (c-126 b..c-129 b). After payroll (20) records verified hours (BR-BIL-001).**
- **What it builds:**
  - a service contract with posts, each with its schedule, monthly hours and hourly rate (c-126 b);
  - billing of the verified hours up to the contract, plus extra services the customer requested (c-127 b);
  - a pre-invoice reviewed by another person, whose amount changes only by correcting hours, with a reason (c-128 b);
  - a frequency per contract, with one invoice per contract and period, one line per post, dated the end of the period (c-129 b).
- **How invoices issue:** each through UC-SAL-003's path, one result per invoice; an invoice over the credit limit is refused (§5d).
- **Ownership:** `sales` owns the contracts and reads the hours through `payroll`'s `api` (the edge exists).
- **Ids:** UC-BIL-001..009 and BR-BIL-005..012.

## Changed by the user (2026-12-07)
c-51 is now **a**: every note is authorised by another person; at the till by the supervisor's co-signature (12d, UC-AUTH-015, purpose `CREDIT_NOTE`). 15d's money-hole guards are dropped; the single flow closes it (plan §5f).
