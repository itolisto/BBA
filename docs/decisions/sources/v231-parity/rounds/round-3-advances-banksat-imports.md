# Round 3: advances, BancaSAT and imports (R-4..R-10, N-9..N-13, N-15, and the import-advance gap)

Drafted 2026-12-08 for the chat round (plan §4, round 3).
- Every V231 line was re-checked by grep on `docs/prototype3/ASTRA_V231.html`:
  - purchasing's script `astra-v66-purchase-script`: advances L21690–21830, import payments L21860–21890, close L23360–23480, control
    L23668–23740, liquidation L23744–23767, local advances L23909–23918;
  - Treasury's `astra-v109-treasury` (L26440–26930).
- The c-cards are quoted from `~/.claude/plans/v136-parity/decisions-2026-12-07.txt` (letters in `answers-2026-12-07.txt`). Declined
  options come from `v136-parity/drafts/B-payments-treasury.json` and `C-sales-imports-inventory.json`.
- Earlier answers (c-25, c-27, c-31, c-37, a-15/a-16, a-45, a-52, a-53, a-54) are quoted from `docs/reviews/2026-12-01-prototype-v136-and-manuals.md:270–272`
  or `~/.claude/plans/based-on-the-pdf-jazzy-ripple-…md:136–150`, with that file named.
- Default for a reversal of an answer or a Confirmed rule: **ours stands**, unless V231 shows a concrete reason. Where it does, the point
  says so. For each reversal the card's declined option that V231 matches is named.
- How to answer: one line per point, for example `R-4 b, R-5 c, …`. A point you skip takes its recommendation.

**Where each point lands** (lists `v136-parity/lists/14-split.md`, `14a.md`):
- 14a: ISR at payment and the payment to SAT; **approved**.
- 14b: payment lines, references, payees and "registrar y pagar".
- 14c: supplier and employee advances.
- 16: imports. **No list yet**, only the plan row `v136-parity-plan.md:143`; T7, after 14c.

| # | Point | Recommendation | Lands in | Accountant |
|---|---|---|---|---|
| 3.1 | R-4 liquidation above the advance | b: the excess goes to payables for supplier and import advances; employee funds as V231 (refused) | 14c, 16 | no |
| 3.2 | R-5 employee advance settlement | c: c-78 b's document and second person stay; its FEL purchases are recorded as invoices from the DTE base | 14c | yes |
| 3.3 | R-6 advances with no approval | a: ours stands (c-25 a) | 14c | no |
| 3.4 | R-7 employees' bank verification | a: ours stands (c-79 b) | 14b | no |
| 3.5 | R-8 BancaSAT, one person, no withholdings | a: ours stands (c-81 b, 14a) | 14a | no |
| 3.6 | R-9 DUCA paid with no approval | a: ours stands (c-103 a) | 16 | no |
| 3.7 | R-10 import close by the preparer | a: ours stands (c-104 b) | 16 | no |
| 3.8 | N-9 BancaSAT for nine tax types | b + b1: more kinds of 14a's SAT payment, typed amount, approved; tax accounts closed to bank movements | 14h (new), 16, 20 | yes |
| 3.9 | N-10 refunds with a voucher | b: a refund document into a bank account, with voucher and void | 14c | no |
| 3.10 | N-11 import advance liquidation from a DTE | a: the supplier invoice applies the advance (CMP), picked from the DTE base | 14c, 16 | no |
| 3.11 | N-12 import control panel, evidence, save and stay open | a: in, with c-104 b's approval | 16 | yes (credit expenses) |
| 3.12 | N-13 DTE picker in "registrar y pagar" | a: picker from LISTA rows; ours is stricter on open orders | 14b | no |
| 3.13 | N-15 bank evidence in the reconciliation | follows round 2, R-23 (2.5) | 14b | no |
| 3.14 | Gap: an import advance's leftover with no way out | a+b: a refund for any advance, and the leftover may be detached from the file | 14c, 16 | no |

**Already agreed with V231, not asked:**
- 112040105 shared by advances and imports (a-52 a). V231 posts every advance and liquidation there (L21824, L23765).
- A closed import is corrected by a new document (c-37 a). After the close, V231 pays only an invoice included in the close
  (`imp162ClosedInvoice` L23739).
- BancaSAT only for SAT (c-83 b). V231 refuses a partner or a third party on BancaSAT ("BancaSAT no admite proveedor ni tercero", L26471).
- An order with an unsettled advance is blocked; its invoice applies the advance (c-27 a). V231 asks a signed confirmation for an invoice
  independent of the advance (3.12).
- One employee advance covers the whole invoice (c-76 a). V231's local funds do this (`requireAdvance78` L21705).

---

## 3.1 R-4. A liquidation invoice above the advance

**V231**
- Import advances (`liq157Plan` L23765): `applied=Math.min(total,a.balance)`, `due=total-applied`.
  - The entry credits 112040105 by `applied`.
  - It credits the supplier's payables account (`/^21101/`) by `due`, "Saldo por pagar".
  - The invoice is recorded `condicion: due?'CREDITO':'ANTICIPO'` (L23767).
- **Employee funds** (`requireAdvance78` L21705) still refuse an invoice the balance does not cover: «Anticipo no disponible o
  insuficiente».

**Ours**
- **c-76 a:** «Se rechaza: un solo anticipo que cubra toda la factura — Como el prototipo.»
  - Marked NOT RECOMMENDED: the recommendation was b.
  - The declined b was «La factura aplica lo que quede del anticipo y el resto queda por pagar». **V231 now does b for imports.**
- c-27 a (plan `based-on-the-pdf…md:138`): «Bloquear hasta liquidarlos (V135)». An order with an unsettled advance is blocked until its
  invoice applies the advance.
- 14-split, 14c: «One advance must cover the whole invoice, else refused (c-76 a).»

**The concrete reason.** With c-27 a and c-76 a together, an invoice larger than its advance cannot be recorded against the order, and
the order stays blocked. A real FEL cannot be split to fit. For an import it is worse: V231's close refuses any open advance
(`imp162Control` L23711), and N-12 brings that check to ours. c-76 a was taken "as the prototype"; the prototype has since moved to b
for imports.

**Options**
- **a) Ours stands:** refused everywhere.
- **b) The excess goes to payables for supplier and import advances; employee funds keep refusing,** as V231. For an employee the excess
  was paid by the employee, not owed to the supplier, so it belongs in 3.2's settlement.
- **c) b everywhere,** employee funds included.

**Recommendation: b.** It removes the deadlock and is now the prototype's own design. It reverses the user's c-76 a for supplier and import
advances only, so it needs the user's word.

**What it changes**
- **14c:** the rule written for c-76 a becomes:
  - the invoice applies `min(total, balance)`;
  - the rest is payable like any invoice (BR-PAY-013's balance and BR-PAY-003's credit limit on the excess).
  - Several advances on one invoice (the declined c-76 c) stay out.
- c-77 a is unchanged: a leftover stays open.
- **16:** the import liquidation uses the same application (3.10).
- ISR: a-45 a («se retiene al aplicarlo a la factura») and the unanswered a-61 stay as 14c drafts them. V231 withholds no ISR at
  liquidation: there is none in L23744–23767, and `liq157Providers` L23746 checks only NIT and IVA regime.

---

## 3.2 R-5. How an employee advance is settled

**V231**
- **Delivery** (`postAdvance` L21805–21824, Treasury L26858): Dr 112040105 with partner EM, Cr the funds account, origin `ANTICIPO_COMPRAS`.
  One person with `invoice.post`.
- **Buying with the funds** (L23917):
  - an order with condition ANTICIPO, method `CAJA_CHICA`, 0 days, still through the order's approval;
  - then an ordinary supplier invoice that applies the advance (`requireAdvance78` L21705);
  - entry: Dr lines and IVA, Cr 112040105 (partner EM).
- **The leftover** is a refund (3.9) by one person.
- The screen checks the advance's integrity (`localAdvanceValid173` L21702).

**Ours**
- **c-78 b:** «Con una liquidación de gastos aprobada por otra persona — Un documento con los comprobantes, cada uno a su cuenta de gasto; el
  sobrante se deposita.»
- V231 matches the declined **c-78 a**: «Con facturas de proveedores aplicadas al anticipo y devolución del sobrante».
- c-31 a: employees are paid from Treasury now.
- c-108 c: «Desde un fondo de caja chica — Un responsable registra cada gasto con su comprobante; el fondo se repone con un pago aprobado»
  (slice 17).

**The concrete reason to revisit part of it.** A FEL invoice an employee buys in ASTRA's name arrives in SAT's received DTEs (UC-INT-002).
- If the settlement records it as a plain expense line, its DTE row stays pending forever (BR-INT-004).
- Its IVA is either lost or claimed outside the purchases book (UC-REP-001).
- BR-INT-005 says a received DTE «becomes accounting only as a regular supplier invoice recorded through purchasing».

**Options**
- **a) Ours stands as worded.** One settlement document whose lines are receipts, each to an expense account, approved by another person.
  FEL purchases go in as expense lines.
- **b) V231.** Each purchase is an ordinary supplier invoice applying the advance, and the refund is done by one person. This is the
  declined c-78 a, without its second person.
- **c) A hybrid.** c-78 b's settlement document and its approval by another person stay.
  - Its FEL purchases are supplier invoices picked from the DTE base (UC-INT-004 through UC-PAY-003), each applying the employee's
    advance.
  - Its non-FEL receipts (tolls, small shops) are expense lines.
  - The leftover is a refund (3.9), named in the settlement.
  - When each part posts:
    - the FEL invoices post when recorded, like every supplier invoice in ours (UC-PAY-003, one person);
    - the refund posts when recorded (3.9);
    - the receipt lines post only when the other person approves the settlement.
  - The approval reviews the whole set and is what marks the advance settled. A wrong invoice or refund found then is voided by another
    person (BR-APR-007).
  - No `CAJA_CHICA` order: c-108 c's fund is a separate thing, in 17.

**Recommendation: c.** It keeps the user's control (c-78 b) and the DTE base's integrity (BR-INT-005).

**Accountant:**
- an invoice in ASTRA's name bought by an employee: IVA credit and the purchases book;
- non-FEL receipts as deductible expenses. Built provisionally until answered.

**What it changes**
- **14c** («settled by an expense report that another person approves (c-78 b); the leftover is deposited»):
  - the report's lines gain a kind: INVOICE, linking a supplier invoice that applies the advance, or RECEIPT;
  - a new approval subject (ADR-0017 amendment);
  - the id budget note in 14-split («employee advance settlements, if they stay in `purchasing`») is confirmed: they stay in
    `purchasing`.
- BR-INT-005 is unchanged: each FEL still goes through purchasing.

---

## 3.3 R-6. Advances posted with no approval round

**V231**
- Purchasing's "Entrega de fondos para compra": `postAdvance` L21805 needs only `invoice.post` (L21808): «Contabilidad debe registrar la entrega
  autorizada».
- Treasury's "Anticipo sin factura" goes through `commit111` (L26854), which checks only `canPost111` (`invoice.post` or
  `journal.post`, L26442).
- No second person anywhere.

**Ours**
- c-25 a (plan `based-on-the-pdf…md:136`, options): «a) Compras registra; Tesorería paga con aprobación, como un pago».
- V231 matches the declined **c-25 b**, «Una sola operación de Tesorería para todo desembolso», without the approval.
- BR-PAY-017: payments are approved by another person.

**Options**
- **a) Ours stands.** Purchasing records the advance; Treasury pays it through an approved payment.
- **b) V231:** one person posts the advance.

**Recommendation: a.** Money leaves the bank. V231 gives no reason beyond removing the step, and it already differs on every payment
(BR-PAY-017, a recorded difference).

**What it changes:** nothing. 14c as listed.

---

## 3.4 R-7. Employees paid with no bank verification

**V231**
- Employees (EM) are read from `ENT.employees` (`BBA136Partners` L17134) with no verification of their own.
- Treasury's script (`astra-v109-treasury`, L26285–26930) reads no bank-details mark for anyone. The only verification it reads is
  `verificadoFiscal`, the supplier's ISR profile (L26607, L26670).
- An uncapped grep finds `verificadoBancario` in 24 lines. All are supplier forms, seeds, or the older qualification check (L14859);
  none is a payment path. As far as the grep shows, V231 also pays a supplier by transfer without the mark.

**Ours**
- **c-79 b:** «Ficha mínima; otra persona verifica los datos bancarios — Los mismos controles de pago que un proveedor (BR-PAY-015 y
  BR-PAY-020).»
- V231 matches the declined **c-79 a**: «Ficha mínima, se paga al guardarla».
- **BR-PAY-015 (Draft):** «A supplier payment by TRANSFERENCIA, ACH or ELECTRONICO is prepared and approved only while the supplier's
  "datos bancarios verificados" (`bankVerified`) is set».

**Options**
- **a) Ours stands.**
- **b) V231:** no verification for employees.

**Recommendation: a.** An unverified account on a person record is the cheapest way to pay a fictitious employee. V231 is no argument
here, since its Treasury reads the mark for no payee at all.

**What it changes:** nothing. 14b as listed.

---

## 3.5 R-8. BancaSAT: one person, a lump sum, no link to the withholdings

**V231**
- `taxPlan152` (L26471) and `commit111` (L26865): a tax payment of a type with its suggested account (`taxOptions152` L26461).
- The operator confirms «Confirme que el pago ya fue debitado», types BancaSAT's real reference, an amount and an optional period
  `YYYY-MM`.
- It is stored `DEBITO_DECLARADO_POR_OPERADOR`. Prepared with `canPrepare111`, posted with `canPost111`: one person may do both.
- Nothing links it to the withholdings that make up the amount.

**Ours**
- **c-81 b:** «Las de un mes, preparado y aprobado por otra persona — Como un pago a proveedor (BR-PAY-017).»
- V231 matches the declined **c-81 c**, «Las de un mes, al instante — El pago ya se hizo en BancaSAT; solo se registra», and then drops
  even the month's withholdings.
- **BR-PAY-005 (Draft), in the registry today:** «Each withholding creates a retention record PENDIENTE_SAT; paying SAT needs a reference,
  pays all pending records at once, debits the withholding account and credits the chosen bank, and marks them PAGADA_SAT.»
  - It still pays "all pending records at once", with no second person named, which sits closer to V231 than c-81 b does.
  - The approved 14a list revises it to one month's withholdings, which 14a's new BR-PAY-027 pays: prepared and approved by another
    person, number PSA. The revision is written when 14a's stage 1 is built.

**Options**
- **a) Ours stands** for the ISR withholdings: 14a as approved.
- **b) V231:** one person records an amount already debited, with no link.

**Recommendation: a.** The withholdings ledger is how ASTRA proves to SAT what it withheld from whom.

V231 does show one real thing: **the BancaSAT reference exists only after paying.** That is answered by round 2's 2.5 c: the reference
is completed after approval, frozen once matched. The second person approves the amount before the money moves.

**What it changes**
- **14a:** only through round 2's 2.5: `sat_payment.reference` filled after approval instead of at preparation.
- The approval itself is unchanged.

---

## 3.6 R-9. DUCA taxes paid with no approval

**V231**
- The DUCA is a document of the customs "supplier" in the import file, with the rubro `dai` (`baseRubrics118` L21846).
- The live path is Treasury's "Factura de gasto de importación y pago" (`importExpense` in `kinds115` L26498), posted by `commit111`
  (L26854) with only `canPost111` (`invoice.post` or `journal.post`, L26442).
  - Treasury's BancaSAT refuses a partner (L26471), so this path pays the customs supplier by cheque or transfer.
- The import screen's own payment register (`imp85RegisterPay` L21875) allows `BANCA_SAT`, but it is a trial path. It stamps
  `REGISTRO_DEMO_IMPORTACIONES` (`imp85Meta` L21873), and `imp85Can` says «referencias de prueba» (L21869).
- Separately, a BancaSAT tax payment of type DAI to 211020208 (`taxOptions152` L26461) has no import link: `taxPlan152` returns
  `assignment:null` (L26471).
- No second person on any path.

**Ours**
- **c-103 a:** «Por pagar a SAT y pagada con un pago aprobado (BancaSAT) — Como el prototipo.»
- V231 now matches the declined **c-103 b**: «Registrada ya pagada desde una cuenta bancaria — Un paso: se paga al declarar, sin
  aprobación aparte.»
- a-53 (a) (2026-12-01 review): «a DUCA document with IVA credit».
- 14a: `sat_payment` was «written to serve 16's DUCA payment (c-103 a) as another `kind`».

**Options**
- **a) Ours stands:** the DUCA is a payable to SAT, paid by a SAT payment of kind DUCA, approved by another person.
- **b) V231:** one person records it already paid.

**Recommendation: a.** Same as R-8: tax money leaves the bank. 14a has already shaped `sat_payment` for it.

**What it changes:** nothing beyond 16's plan. **16** adds the kind DUCA to `sat_payment`. The import file's close checks that the
DUCA's payable is settled (3.11).

---

## 3.7 R-10. The import close by any `invoice.post` holder, the preparer included

**V231**
- `imp98Confirm` (L23473) re-plans through `imp98Plan` (L23370), whose only access check is `imp86Auth` → `imp85Can`
  (`invoice.post`, L22194, L21869).
- It records `x.closedBy` (L23477) but never compares it with whoever prepared the file or its costs.

**Ours**
- **c-104 b:** «Lo aprueba otra persona — Quien preparó la cédula no puede cerrarla.»
- V231 matches the declined **c-104 a**: «Lo cierra quien tiene el permiso — Como el prototipo.»

**Options**
- **a) Ours stands:** a close request and its approval by another person.
- **b) V231.**

**Recommendation: a.** The close fixes the cost of the whole shipment and is corrected only by another document (c-37 a).

**What it changes:** nothing. **16** designs the request and approval. The control panel (3.11) runs at both steps.

---

## 3.8 N-9. BancaSAT for nine tax types

**V231** (`taxOptions152` L26461; the account may be changed among `2110202xx`/`1120201xx` by Contabilidad, audited
`BANCA_SAT_CAMBIO_CUENTA`, L26465–26469, L26865)

| V231 type | Suggested account | Who produces the amount in ours |
|---|---|---|
| IVA | 211020201 | the month's IVA return (nothing computes the net today) |
| ISR (por pagar) | 211020202 | management (a-15/a-16) |
| ISR retenido a proveedores | 211020204 | 14a's withholdings ledger |
| ISR relación de dependencia | 211020203 | payroll (20) |
| ISR anual | 211020205 | management (a-15/a-16) |
| ISR pagos trimestrales | 112020103 | management (a-15/a-16) |
| DAI | 211020208 | the DUCA (16) |
| IVA facturas especiales | 211020206 | special invoices (not designed) |
| ISO | 211020209 | management |

**Ours**
- a-15 (a) and a-16 (2026-12-01 review, line 272): «ASTRA is in the Utilidades regime and **BBA CORE computes no ISR payment** (management
  decides it from the statements; BR-TAX-005 stays as the law, nothing computes it)».
- 14a covers only the withholdings. 14a's `sat_payment.kind` (`ISR_RETENCIONES`) was designed to take more kinds.
- c-83 b: BancaSAT «Retenciones, IVA de importación e impuestos; nunca a un proveedor».

**Options**
- **a) Only what 14a and 16 already plan:** the withholdings and the DUCA. Other taxes have no document of their own.
  - What that means today: of the nine accounts, only 211020201 is named by a system role (`VAT_DEBIT`,
    `db/seeds/070_demo_system_accounts.sql:39`), and 14a adds 211020204 (`ISR_WITHHELD`).
  - The other seven are open to a bank debit note (BR-TRE-005 refuses only role accounts and the groups of `RECEIVABLES`, `SUPPLIERS`
    and `INVENTORY`, and says «The accounts beside a bank or a tax account stay allowed»).
  - A bank movement needs no approval (BR-TRE-004). So under a, those taxes are paid today the V231 way: one person.
- **b) More kinds of 14a's SAT payment for the other taxes.**
  - Each kind has its suggested account, changeable among the tax accounts by Contabilidad, audited.
  - The amount is typed, with a required period `YYYY-MM`.
  - It is prepared and approved by another person (c-81 b's stance) and numbered PSA. The BancaSAT reference follows round 2's 2.5.
  - Salaries' ISR waits for 20 and DAI is 16's DUCA kind.
- **c) V231:** a one-person record of an amount already debited.

**Recommendation: b.** Recording an amount someone typed is not "computing" it, so a-15/a-16 hold. Every tax payment gets one document,
one approval and one reference. It reuses 14a's tables, guard and screens.

**Sub-question with b.** Should the tax accounts a SAT payment kind names then be closed to bank movements, so b is the only path?
- **b1) Yes.** BR-TRE-005 is widened to the accounts of the tax kinds' list. BR-TRE-005 is Confirmed and says «The accounts beside a bank
  or a tax account stay allowed», so this needs your word.
- **b2) No.** b is offered, and a bank debit note still works.
- **Recommended: b1.** Otherwise the approval in b is optional.

**Accountant:**
- the account for each tax (the nine above);
- whether the quarterly ISR prepayment debits 112020103 (an asset) or the payable;
- whether the IVA payment needs the month's IVA declaration figure from the system later.
Built provisionally until answered.

**What it changes**
- **New slice 14h** (after 14a stage 3; small):
  - `sat_payment.kind` gains `IMPUESTO` with a `tax_type`;
  - a line kind with a typed amount and account instead of withholdings;
  - BR-PAY-027 widened (or a new BR-PAY in T3's range);
  - a dated list of tax types in `tax`;
  - under b1, BR-TRE-005 widened (Confirmed: your word recorded), as BR-TRE-007 does through `ledger.api.AccountHolds`.
- **14a** is unchanged; its kind column already allows this.
- **16:** the DUCA kind. **20:** the salaries kind.

---

## 3.9 N-10. Employee advance refunds ("reintegros") with a voucher

**V231** (`localReturnPlan173` L23915, accounts `localReturnAccounts173` L23914, voucher L21696–21699)
- The refund goes into cash (`1110101xx`/`1110102xx`) or one of four bank accounts.
  - Its date lies between the advance's date and today, in an open period.
  - The amount is above 0 and at most the balance.
  - A reference of at most 100 characters, unique per receiving account, and «confirme la recepción efectiva del dinero».
- Entry: Dr the receiving account / Cr 112040105 (partner EM), class IN, origin `REINTEGRO_ANTICIPO_LOCAL`, with a printable voucher.
- One person (`invoice.post` or `journal.post`), no approval, no void.
- Only **local** employee advances: `localEmployee173` L21694 excludes import advances (`!po107IsImport(a)`). See 3.14.

**Ours**
- c-78 b: «el sobrante se deposita».
- **BR-TRE-005 (Confirmed):** a bank movement's other side is «not named by any system role […] and since 2026-11-26 cash too: cash
  reaches a bank account only through a cash session's deposit, BR-POS-002».
  - If 14c names 112040105 by a system role, a deposit against it is refused too. 14c says only that the advance «sits on 112040105 with
    its partner».
  - Either way, c-69 c applies.
- c-69 c: a partner's balance moves only through a document of its own.
- BR-POS-002: a session's deposit is the only way the cash account's money reaches a bank.

**Options**
- **a) The leftover is only a line of the settlement (3.2).** Its deposit slip is typed there, and the whole settlement is approved by
  another person.
- **b) A refund document of its own,** in `purchasing` with the advances.
  - Into a bank account of the company only: Dr the bank's ledger account / Cr the advance account with the employee as partner.
  - Its reference is unique per bank account (c-82 c's registry, 14b).
  - It may be recorded from a bank statement line (BR-TRE-016's claim, through `treasury.api.StatementPostings`), with a printable
    voucher.
  - Recorded by one person, as a receipt is, and voided by another (BR-APR-007).
  - The settlement (3.2 c) names it.
  - Cash refunds wait for c-108 c's fund (17).
- **c) V231:** cash or bank, one person, no void.

**Recommendation: b.** Money coming in needs no approval in ours (a receipt has none); the reconciliation proves it. A document of its own
breaks neither BR-TRE-005 nor BR-POS-002. Cash outside a cash session is the hole c would open.

**What it changes**
- **14c:**
  - a new document "reintegro de anticipo" (UC-PAY ids, T3's range; the budget note in 14-split grows by about 3);
  - a new ledger document type (IN, origin PURCHASING);
  - `BookItemDetails` and `BookItemChains` implemented for it;
  - a printable voucher (web print, as quotes in 15a).
- 3.14 widens it to every advance.

---

## 3.10 N-11. Import advance liquidation from a DTE

**V231** (`liq157Open` L23752, `liq157Plan` L23765, `liq157Post` L23767; button `liq157Button111` L26912)
- From Treasury's "Anticipos por liquidar". The invoice comes only from the central DTE base, or an XML loaded there.
  - A supplier advance takes the same NIT; an EM import advance takes any active supplier (`liq157Providers` L23746).
  - GTQ, no goods. IVA 12 % only for GENERAL. The rubro must be capitalisable, not merchandise.
- **Entry, class AJ, origin `LIQUIDACION_ANTICIPO_IMPORTACION`:**
  - Dr 112040105 the base (partner the issuer), Dr 112020101 the IVA;
  - Cr 112040105 the applied part (partner the responsible), Cr payables the excess (3.1).
- It also writes:
  - a supplier invoice with a `CMP` number, plus a separate `LIQ-` number (round 2, 2.2);
  - applications on the file (`importApplications85`);
  - the advance `LIQUIDADO` at 0.
- `imp85Apply` now refuses a bare application of an advance: «Los anticipos se liquidan con la factura y su partida» (L21876).

**Ours**
- c-27 a: the invoice applies the advance. a-52 a: 112040105 shared with imports. a-45 a: ISR withheld at the application.
- BR-INT-005: a received DTE «becomes accounting only as a regular supplier invoice recorded through purchasing».
- 14c: «Purchasing records a supplier advance and Treasury pays it through an approved payment (c-25 a). It sits on 112040105 with its
  partner». Slice 16: the import file and its allocation (plan row 16).

**Options**
- **a) The liquidation is the supplier invoice.**
  - It is recorded through UC-PAY-003 (from a received DTE row through UC-INT-004, or a non-FEL foreign document with its support,
    3.11) and applies the advance (14c).
  - CMP number, entry type CO, no LIQ number.
  - An employee's import advance may be applied by any active supplier's invoice, as V231.
  - The file picks up the invoice as a capitalisable cost (16).
- **b) V231's separate LIQ document,** an AJ entry beside the CMP invoice.

**Recommendation: a.** It is V231's own logic (it also records a CMP invoice), with one document instead of two. It keeps BR-INT-005, the
purchases book and the ISR at application (a-45 a, which V231 omits).

**What it changes**
- **14c:** the advance application accepts an EM import advance on another supplier's invoice. The partner on the credit line is the
  employee and on the debit the issuer, which fits c-17 a/a-56 b only if 12e's one-partner-per-entry rule allows two partners on an
  advance application. **Flag for 14c's list:** V231's entry carries two partners (L23765, `issuer` and `responsible`).
- **16:** the file reads applied invoices as costs.

---

## 3.11 N-12. The import control panel, document evidence, and "save and stay open"

**V231**
- **"Guardar y dejar abierto"** (L22048): the costs are saved with no close and no stock entry.
- **The control** (`imp162Control` L23695–23721) refuses the close while:
  - a movement has no source;
  - an advance's balance differs from its applications;
  - **any advance still has a balance** (L23711);
  - a document lacks valid support;
  - a step-2 movement is unconfirmed;
  - **the merchandise invoice is missing or unsupported** (L23716);
  - payments are unapplied (L23718).
  Rubros with no movement must be ticked as reviewed (`p162RubrosOK`, L23473).
- **Evidence per document** (`imp162Evidence` L23668–23693):
  - either one exact match in the DTE base (issuer and receiver NIT, total, IVA, linked to this record, not annulled, not repeated), shown
    as «FEL vinculado en base única»;
  - or, for a non-FEL document, an attached original marked reviewed and fingerprinted;
  - a DEMO DTE never supports a real close.
- **Unpaid credit expenses count:** `creditDue` sums the open balances of the file's documents (L23720), so a posted invoice on credit is
  a cost at close.
- **Confirm** (L23473) re-plans and compares the control's fingerprint before posting. The entry is unchanged from V136: Dr inventory per
  item / Cr 112040105.

**Ours**
- c-104 b (3.7), c-37 a, a-48..a-54 (2026-12-01 review, line 270).
- a-54 (a) has two paraphrases in our records, so neither is quoted as verbatim:
  - the review: «imported stock dated at the close»;
  - the c-103 card's facts: «se cierra la importación con los gastos registrados y pagados».
- The file store is ADR-0019 (JPEG, PNG and WebP today; PDF added in round 2, 2.4).

**Options**
- **a) In.** The file is saved and stays open, and the seven checks run at the close request and again at its approval (c-104 b).
  - FEL evidence is the invoice's link to its received DTE (BR-INT-005), never a match typed by hand.
  - Non-FEL evidence is a PDF or image through ADR-0019, marked reviewed by a person.
  - Demo DTEs never count.
  - Posted credit invoices count as cost; their payment is Treasury's.
- **b) As a, but every expense paid before the close** (the "registrados y pagados" reading of a-54).
- **c) Later:** a close with no control panel.

**Recommendation: a.** The checks are cheap reads and stop the commonest mistakes before an irreversible close. A cost is a cost when it
is invoiced.

**Accountant:** whether a-54 requires the expenses paid, or only recorded, before the close. Built on a until answered.

**What it changes**
- **16** (no list yet): its close use case gets the checks as error flows, its draft "guardar" and an evidence use case.
- Built: `platform.api.files.FileStorage` gets a new purpose.

---

## 3.12 N-13. The DTE picker in "registrar y pagar", its exclusions, and BR-PAY-021

**V231**
- **Picker** (`expenseDtePanel158` L26603, `availableExpenseDtes164` L26601, `validateDte158` L26605):
  - only the supplier's free DTEs from the central base;
  - the reference and total may not be edited («No modifique la referencia ni el total de la factura recuperada»).
- Typing a UUID for a local supplier is refused (`directPlan117` L26607: «Para una factura FEL seleccione el documento de la base única
  SAT/FEL»). «Otro documento no FEL» allows a manual capture (L26606).
- **Exclusions with their reason** (`treasuryDtes158` L23888–23905, plus `expenseDtes158` L26595):
  - linked to an order;
  - «Posible orden de compra por el mismo importe» (an open order of the exact amount);
  - the supplier's usual purchase is ACTIVO;
  - contains goods;
  - incomplete date or amount;
  - not GTQ;
  - IVA missing or not 12 % for GENERAL;
  - «Emisión posterior a la fecha del pago».
- **"Pago independiente del anticipo"** (L26602, L26607, audit `FACTURA_INDEPENDIENTE_ANTICIPO` L26859): with an advance pending, the
  invoice is paid only after a ticked confirmation bound to those advances. A DTE meant to settle an advance cannot be paid here.

**Ours**
- 14-split, 14b: «A4 "registrar y pagar": one screen over UC-PAY-003 and UC-PAY-008. The payment keeps its approval.»
- **BR-INT-004 (Draft):** the states DESCARTADA, REGISTRADA, ANULADA_SAT, DUPLICADA, EXCEPCION, BLOQUEADA, CON_OC and LISTA; «Only LISTA and
  CON_OC rows are recorded.»
- **BR-PAY-021 (Draft, slice 12c):** «a bulk-recorded received DTE whose supplier has an order open for invoicing (BR-INT-005) is recorded
  PENDIENTE_AUTORIZACION».
  - **Ours is already stricter than V231**: any open order of the supplier, not only one of the same amount. The plan's Appendix B line
    ("our bulk path bypasses D4") is out of date since 12c.
- c-54 a: the bulk excludes rows of a supplier whose usual purchase is «Activo» or whose debit account is an asset.

**Options**
- **a) The picker lists the supplier's rows that UC-INT-003 analyses as LISTA,** with each excluded row's reason shown.
  - A row of a supplier with an order open for invoicing, or of an asset supplier (c-54 a), is shown but excluded: «registrar en
    Compras».
  - Our wait (BR-PAY-021) cannot be paid in the same act anyway.
  - A FEL is never typed: manual capture only for a non-FEL document.
  - V231's «independiente del anticipo» confirmation is adopted: a flag on the invoice, audited, required while the supplier has an open
    advance (c-27 a covers only the order's own invoice).
- **b) V231's exact-amount exclusion instead of BR-PAY-021.** It loosens 12c; not recommended.
- **c) Typed invoices allowed too,** relying on UC-PAY-003's duplicate checks.

**Recommendation: a.** One analysis (BR-INT-004) serves bulk, one-by-one and Treasury alike. It keeps 12c's stricter rule. A FEL that
cannot be typed cannot be recorded twice.

**What it changes**
- **14b's A4:** the screen reads UC-INT-003's analysis (no new rule).
  - UC-PAY-003 gains an optional `independentOfAdvance` flag with its audit, once 14c exists.
  - One rule line in BR-INT-005: the A4 path, one row at a time.
- No change to 12c's built code (`purchasing/pay/ReceivedDtes.kt`, `WaitingInvoices.kt`).

---

## 3.13 N-15. The bank evidence used by the reconciliation

**V231**
- `bankEvidence152` (reference and lot, entered after posting, `saveBankEvidence152` L26880) is added to the book item's references by
  `refsFor` (L26299, L26305).
- The suggestion therefore matches on the bank's real reference, not on the internal `ACH-`/`TRF-` number.

**Ours**
- UC-TRE-022: pairs scored on «the line's and the item's `bankReference` or entry reference, both normalised as BR-TRE-010 does».
- The payment's `bankReference` is the reference typed at preparation (BR-PAY-006), served by purchasing's `PaymentBookItems.kt` through
  `treasury.api.BookItemDetails`.

**Options**
- This follows round 2, **2.5 (R-23)**.
  - Under 2.5 c, `BookItemDetails` answers the late reference when present, and the lot is shown. UC-TRE-022 needs no change.
  - Under 2.5 a, nothing changes.

**Recommendation:** as 2.5. No separate decision.

**What it changes:** under 2.5 c, 14b, `PaymentBookItems.kt`, and UC-TRE-021's item shape (`lot`).

---

## 3.14 The gap: an import advance's leftover has no way out, and the close refuses it

**V231**
- The refund (3.9) excludes import advances: `localEmployee173` L21694, `!po107IsImport(a)`.
- A supplier's leftover has no refund at all.
- Yet the close refuses any advance with a balance (`imp162Control` L23711: «Hay … anticipo(s) pendientes de liquidación documental»).
- An import advance whose invoices total less than it therefore blocks its file's close forever. V231's only way out would be a manual
  entry.

**Ours**
- **c-77 a:** «Queda abierto hasta la próxima factura — Como el prototipo: solo se liquida aplicándolo a facturas; el saldo se ve en el
  auxiliar.»
  - Marked NOT RECOMMENDED: the recommendation was b.
  - The declined b was «El proveedor lo devuelve: un ingreso al banco contra el anticipo — Acredita 112040105 con el socio; mientras tanto el
    saldo queda abierto».
- c-69 c: a manual entry with a partner does not move a partner's balance.
- So in ours the leftover would be stuck too, once N-12's check exists.

**The concrete reason.** c-77 a plus N-12's close check is a deadlock for every import whose advance is larger than its documented costs.
That is common with a customs agent's or freight forwarder's float.

**Options**
- **a) A refund document for every advance** (3.9 b widened to supplier and import advances): the supplier or employee returns the
  leftover into a bank account. This takes the declined c-77 b alongside c-77 a.
- **b) The leftover may be detached from the file.** It stays an open advance of its supplier or employee (c-77 a holds) and no longer
  counts in the close. Done by a person with a reason, and shown in the close's control.
- **c) The close allows an open advance with a reason,** and the approver sees it (c-104 b).

**Recommendation: a and b together.** a is the real return of money. b covers the advance kept for the supplier's next shipment, which
is what c-77 a intended. Without at least one of them, 16's close cannot work. c hides the balance inside a closed file.

**What it changes**
- **14c:** 3.9's refund also serves supplier advances (a document per partner kind, one rule).
- **16:** a "detach the leftover" action on the file with its audit, and the control reads only attached balances.
- c-77 a is kept and widened, not reversed. The user confirms the widening.

---

## Summary of changes to the approved 14 lists (if every recommendation is taken)

- **14a** (approved): only the BancaSAT reference completed after approval (round 2, 2.5 c; 3.5).
- **14b:**
  - A4's picker reads UC-INT-003's analysis, with the exclusions and the "independiente del anticipo" flag (3.12);
  - the late bank reference and lot feed `BookItemDetails` (3.13).
- **14c:**
  - c-76 a's rule becomes "apply up to the balance, the rest payable" for supplier and import advances; employee funds keep refusing
    (3.1);
  - the employee settlement gains INVOICE lines from the DTE base (3.2);
  - a refund document for every advance (3.9, 3.14);
  - an EM import advance applied by another supplier's invoice, with the two-partner flag for 12e's rule (3.10);
  - ids: about 3 more UC-PAY in T3's range (16..29, 31..39).
- **14h (new, small):** more kinds of the SAT payment for the other taxes, and under b1 those accounts closed to bank movements (3.8).
- **16** (no list yet):
  - the DUCA kind of `sat_payment` (3.6);
  - the close as request and approval (3.7);
  - the control panel, evidence and "guardar" (3.11);
  - detaching a leftover (3.14);
  - liquidation through the invoice (3.10).
- Unchanged: 14d, 14e, 14f, 14g.
