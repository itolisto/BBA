# 14 split: advances and payments (T3; draft for approval, 2026-12-07)

Increment 14 (plan §5 row 14, §5d, §5e) is cut into seven slices in dependency order. Each slice ends green on `scripts/verify.sh` and
gets its own use-case list. **Nothing of 14 is built before 12e merges** (every void passes through its guards). Slices that rewrite an
`*_entry_agrees` function also wait for 13: 13 rewrites them for the late-posting rule (lists/13.md:128).

Ids are T3's (plan §5e). Their budget is tight; see "Id budget" at the end.

**14a: ISR withheld at payment, the withholdings ledger and the payment to SAT (L).** Unblocks the suppliers BR-PAY-010 refuses today
(every invoice of an Opcional Simplificado supplier, and the DTE rows the import marks `BLOQUEADA`). This is a real operational block
for ASTRA, so it goes first. It fixes the payment line's shape (applied amount, ISR, net to the bank) and the payment entry's proof,
which 14b's new line kinds extend. It also opens the withholding record that 14c's advance applications feed (a-45 a, a-61).
- Cards: c-48 a, c-80 b, c-91 b, a-62 (provisional), c-81 b, c-83 b (BancaSAT for SAT only), a-01 c, a-37 a, a-38 c.
- Full list: `14a.md`.

**14b: payment lines, references, methods and payees (L).** After 14a.
- Adjustment lines on a supplier payment (B1). The excluded account groups are company settings, provisional (c-49 a).
- One bank reference per bank account and kind of voucher, across supplier payments, payments to SAT, receipts, cash deposits and bank
  movements (c-28 a, c-82 c). This is a registry owned by `treasury` and claimed through `treasury.api`; a voided own cheque keeps its
  number.
- Payment methods: c-83 b (cheque, electrónico, ACH, BancaSAT for SAT; transferencia only on payments already recorded), with the
  destination bank checked by method (c-30 a).
- Payees beyond suppliers (c-31 a):
  - Employees, with a minimal record whose bank details another person verifies, then BR-PAY-015 and BR-PAY-020 as for a supplier
    (c-79 b).
  - Customers, for the refunds of 15d.
  - The employee record lives in `partners` as a third party kind. lists/12e.md "Conflicts" 2 flags this as an ownership decision for 14
    and 20; it is put to the user at 14b's list.
- A4 "registrar y pagar": one screen over UC-PAY-003 and UC-PAY-008. The payment keeps its approval. Mostly web.
- The line gets a `kind` (APLICACION, AJUSTE; 14c and 14d add more) on 14a's shape.

**14c: supplier and employee advances (L).** After 14b. Plan §5c: T7's imports (16) wait for it.
- Purchasing records a supplier advance and Treasury pays it through an approved payment (c-25 a). It sits on 112040105 with its
  partner (a-52 a: shared with imports).
- An order with an unsettled advance is blocked; its invoice applies the advance (c-27 a).
- One advance must cover the whole invoice, else refused (c-76 a). A leftover stays open for the next invoice (c-77 a).
- The ISR is withheld when the advance is applied (a-45 a). The withheld amount stays as the advance's balance to recover (a-61 a,
  provisional). That needs a new withholding source in 14a's ledger.
- Employee advances and viáticos are paid from Treasury (c-31 a). They are settled by an expense report that another person approves
  (c-78 b); the leftover is deposited.

**14d: supplier regularisation notes and offsets (M).** After 14b; needs 12e's partner.
- The supplier side of c-69 c: a charge or credit note to a supplier, authorised by another person. It is the only document that moves a
  supplier's balance outside invoices and payments (plan §5e, 12e). T4 does the customer side.
- Offsets (c-84 a): a payment line that credits 112040101 against debit balances of the same supplier, identified by its partner. With
  c-69 c, those balances come from the regularisation note.

**14e: cash deposits in transit (M).** After 13 (c-87 c is a warning among 13's close checks).
- Rebases on 15b, which builds the c-52 shortage and overage roles (lists/15-split.md:59).
- A3 / a-46 a: a deposit posts cash to 111020115 when recorded. Treasury confirms it from the statement line, with the bank's date and
  amount, reconciled in the same act (c-85 a).
- A difference is recorded in the same act against the a-32 / c-52 accounts (c-86 a). This replaces the deposit corrections
  (UC-POS-010/011, BR-POS-009). BR-TRE-005 (Confirmed) stands, because the confirmation posts the session's own deposit.

**14f: the customer side: advance with invoice, IVA withheld by customers, processor withholding (M).** After 14b (references on receipts).
- Before T4's receipt changes (lists/15-split.md:83).
- R2: a customer advance is received only with its own FEL invoice. The final invoice is for the balance only (a-63 a, provisional).
- a-39 a / c-88 b: the IVA a customer withholds is recorded at the receipt that discounts it, once per invoice, with the certificate's
  number and date. Customers are marked as withholding agents.
- c-50 a (provisional): an editable "IVA retenido" on the card settlement. It shares the new role on 112020106 with a-39 (the card
  says so), so the two are one slice.
- A refund of a customer's credit balance waits for a-05 (§5d).

**14g: the single treasury tray and cash-flow planning (L).** Last, because it reads every document above.
- c-89 a: one read-only view with a link to each document. Each row shows only with its own document's permission. It is served by
  `reporting`, as UC-INV-007 is, since `treasury` cannot read the modules above it.
- c-90 c: a catalogue of rubros, with each counterpart account mapped to one. One map, account → rubro → activity, agreed with 18e
  (lists/18-split.md:82).
- The projection follows §5d:
  - open items by due date, the pending ISR (14a's ledger) and planned commitments;
  - an expected date moves with a reason;
  - one minimum reserve per company;
  - scenarios are not saved.

**Dependencies.** 14a → 14b → 14c → 14d. 14e is free after 13 and 15b. 14f comes after 14b. 14g comes last. 14e may run beside 14c
or 14d inside the track.

**Id budget (to the orchestrator).** UC-PAY-016..029 is 14 ids, and 14a takes 8 (UC-PAY-016..023). That leaves 6 for:
- 14c's supplier advances: record, list, see, void, about 4;
- 14d's regularisation note: record, list/see, authorise, void, about 3 to 4;
- employee advance settlements, if they stay in `purchasing`.

Expect a shortfall of 2 to 6 UC-PAY ids. UC-SUP-010..012 (3) is likely short for the employee record (create, change, verify the bank
details, list, see). UC-TRE-026..039 (14) must cover the deposit confirmation, the tray and the planning (rubros, map, commitments,
projection, reserve). That is about 12, if employee advances do not land in `treasury`. If they do, `treasury` would also need new
`approval` and `numbering` edges.
