# Pending decisions

Every decision still waiting for an answer, one item per decision, grouped by who decides: the user, the accountant, the labour reviewer, the client. This file lists; it decides nothing, and every "as built" line below is a provisional choice, not an answer.
Nothing here is decided until its decider answers. The answer then goes to `docs/decisions/register.md` (and, where it applies, into the rule, ADR or use case it changes) and the item leaves this file.
Last reviewed 2026-12-24 (the V344 review: five items for the accountant, one for the client; 2026-12-23: the item "ADR-0022 amendment 1" added and answered the same day: the Free plan created the distribution; 2026-12-22: the UX build: the item "UX audit" lists six calls; before it, the V338 wave end: the labour reviewer's and the association's items added, the counts recounted).

| Decider | Items |
|---|---|
| The user | 18 |
| The accountant | 54 (35 headed items and 19 rows of the card table) |
| The labour reviewer | 14 |
| The client | 9 |

Total 95. The accountant's minor cards, each with its option already built, are one table at the end of that section; each row counts as one item. Ids: `a-NN`, `b-NN`, `c-NN`, `d-NN` are the question cards of the page "Decisiones BBA CORE" (sources in `docs/decisions/sources/`); `N-`, `R-` are the user's V231 and V270 review answers; `G-` the gaps of the parity plan; `B-` the backlog (`docs/backlog.md`); `conflict #` the table in `backend/rules/README.md`.

## The user

### Conflict 1: close the legacy 4-digit account map
- **Question.** BR-COA-001 (the official 9-digit V41 chart) and BR-COA-002 (the prototype's legacy 4-digit and 6-digit codes) are still an open conflict. Verified 2026-12-12: no production code in `backend/modules` or `backend/app`, and no seed or migration in `db/`, reads a legacy account code (2106, 2118, 1101.. or a MAP41 table); the only "legacy" hits are the business line's `legacy_code` dimension field. The ISR-withheld part was decided on 2026-12-02 (a-01 c: 211020204). BR-FIN-006 reads families 3 to 6 only. So the conflict is a cleanup: close it with BR-COA-001 winning and BR-COA-002 `Superseded by BR-COA-001` (or kept as a historical note).
- **Options.** (a) close: BR-COA-001 wins, BR-COA-002 superseded (recommended); (b) keep it open.
- **Provisional, as built.** The 9-digit V41 chart only; BR-COA-002 is Draft with "Enforced by: none (do not port without a decision)".
- **Blocks / if answered otherwise.** Nothing blocked; option (b) changes no code.
- **Links.** BR-COA-001, BR-COA-002, BR-FIN-006, conflict #1.

### Conflicts 6 and 18 to 22: confirm the standing decision
- **Question.** These six conflicts still read "decided under the user's standing decision of 2026-12-11, to report" (conflicts #23 to #38 were confirmed by the user on 2026-12-12 and are not in this item). Confirm each, or reopen it. #6: one credit/debit-note flow for sales (BR-SAL-003 superseded; the notes' accounts stay with the accountant, item a-05). #18: BR-NUM-002 widened by EMP. #19: BR-TRE-005 closes 111020115 to bank movements. #20: BR-SAL-005's net less the share of advances applied. #21: BR-PRL-037's close check counts only periods that exist (see also the labour reviewer's item "Conflict 21"). #22: BR-NUM-002 widened by IMP.
- **Options.** (a) confirm all as built (recommended); (b) reopen the ones named.
- **Provisional, as built.** Each as its row in `backend/rules/README.md`.
- **Blocks / if answered otherwise.** A reopened row needs a rule revision and the code that follows; nothing else waits.
- **Links.** Conflicts #6, #18, #19, #20, #21, #22; B-024.

### ADR-0017 amendment 9: the `THIRD_PARTY` approval subject
- **Question.** Accept amendment 9 (a new approval subject `THIRD_PARTY`, one step) so the master of authorised third parties can be built. It is Proposed and unbuilt on purpose: it waits for the client's real case (item N-8, the client's section).
- **Options.** (a) leave Proposed until the client's answer (recommended); (b) accept now.
- **Provisional, as built.** Designed only (UC-SUP-024..031); no migration, no code.
- **Blocks / if answered otherwise.** G-17 and G-18 (V231 parity exceptions). Accepting early changes nothing built.
- **Links.** ADR-0017 amendment 9, B-019, BR-SUP-021.

### ADR-0022: the AWS demo environment
- **Question.** The ADR is Proposed. The user decided its points while building it (dedicated account, RDS, one EC2 instance, plain HTTP, a demo seed guard, one guarded change to `db/bootstrap/010-roles.sh`); the text is Claude's, "to be accepted on review". Accept it.
- **Options.** (a) accept as written (recommended); (b) accept with edits.
- **Provisional, as built.** `infra/aws-demo/` runs as the ADR describes.
- **Blocks / if answered otherwise.** Nothing blocked.
- **Links.** ADR-0022, B-024.

### ADR-0018 amendment 3: the real certifier switch
- **Question.** Amendment 3 (slice 23e: the issuer and establishment on the DTE, the local refusal `SAL_FEL_ISSUER_INCOMPLETE`, and the switch `bba.fel.certifier=infile` that fails closed) was taken under the standing decision "to confirm". Confirm it.
- **Options.** (a) confirm as built (recommended); (b) change.
- **Provisional, as built.** The simulated certifier everywhere; selecting `infile` refuses to start the application.
- **Blocks / if answered otherwise.** Nothing blocked; the real connector waits for the client's contract (item G-51).
- **Links.** ADR-0018 amendment 3, BR-INT-013, BR-INT-006, B-019.

### ADR-0020: three deviations from V136's look
- **Question.** Review Claude's three deviations: (1) the primary button's top stop `#0A63F3` instead of V136's `#1477FF` (contrast 5.1:1 against 4.1:1); (2) `border-control` `#7A93AD` instead of `#BFD0DF` (3:1 for a control's boundary); (3) Arial has two weights, so `medium` and `semibold` map to 400 and 700.
- **Options.** (a) accept all three (recommended: each is a WCAG measurement); (b) revert one to V136's value.
- **Provisional, as built.** The three values above, in `references/tokens.json`.
- **Blocks / if answered otherwise.** A token change; the audit script (`.claude/skills/design-system/scripts/design-audit.sh`) re-checks it.
- **Links.** ADR-0020 "Deviations from V136"; ADR-0024 closed its own deviations 8 and 11.

### Design system: open questions 1, 2, 4 and 8
- **Question.** From `.claude/skills/design-system/artifact/open-questions.md`: (1) type scale in px (fixed, dense) or rem (user-scalable); (2) one density or a user-level density setting; (4) the dark palette (every value new, seen only on the artifact page): approve or change direction; (8) the Spanish register for instructions and errors: "usted" ("Revise su conexión") or impersonal ("No se pudo guardar").
- **Options.** Per question, the two named; the page's recommendations are not recorded, so none is marked here.
- **Provisional, as built.** px scale; one density (forms comfortable, tables compact); the dark theme as drawn; no register has been chosen (strings are written case by case).
- **Blocks / if answered otherwise.** (1) and (2) touch every screen's tokens; (4) a token set; (8) every Spanish string. Nothing is blocked.
- **Links.** `foundations.md` "Type" and "Density", `accessibility.md`; ADR-0008, ADR-0020.

### B-001: a "Por atender" line for rejected supplier-invoice differences
- **Question.** An invoice whose price or quantity difference was rejected (`DIFERENCIA_RECHAZADA`) holds its month's close but shows on nobody's "Por atender". Who should see it: the buyer and the accountant, or the buyer only while no revision is pending?
- **Options.** (a) buyer and accountant; (b) buyer only while no revision is pending. No recommendation recorded.
- **Provisional, as built.** No line.
- **Blocks / if answered otherwise.** A revision of UC-REP-004 and BR-REP-009; nothing else.
- **Links.** B-001, B-002, B-003, BR-PER-005.

### B-025: a departed petty-cash custodian blocks the fund's handover
- **Question.** A custodian is not changed while the fund has an open voucher, and only the custodian discards one, so a custodian who leaves with open vouchers blocks the handover. Which fix: an administrator's discard of an open voucher (with reason and audit), or a handover flow?
- **Options.** (a) administrator's discard; (b) handover flow. No recommendation recorded.
- **Provisional, as built.** UC-TRE-035 E9 refuses the change (`TRE_FUND_CUSTODIAN_LOCKED`).
- **Blocks / if answered otherwise.** A fund whose custodian leaves stays stuck until built.
- **Links.** B-025, UC-TRE-035, BR-TRE-019.

### B-014: backfill of open `SOCIO` credit sales
- **Question.** Credit sales to a `SOCIO` issued before slice 20f have no deduction plan and are neither deducted nor listed. Backfill a plan for the open ones, and how?
- **Options.** (a) backfill a plan for each open sale; (b) leave them to be paid by receipts. No recommendation recorded.
- **Provisional, as built.** Not deducted, not listed.
- **Blocks / if answered otherwise.** Their balances are recovered only by the customer's own receipts.
- **Links.** B-014, BR-PRL-034, UseCase-PRL.md.

### B-022: the demo's re-translation and the AWS reseed
- **Question.** Give the go to reseed the AWS demo with release 0.231.0, and have `docs/demo/manual-demo.es.md` re-translated from the refreshed English manual. Also decide whether the "Por atender" payroll lines should show to the payer and the validator without `payroll.read` (B-022 lists it as seen, not changed).
- **Options.** (a) go now; (b) later.
- **Provisional, as built.** The AWS demo runs the earlier data; the Spanish manual is behind.
- **Blocks / if answered otherwise.** Nothing in the code.
- **Links.** B-022, ADR-0022, `infra/aws-demo/README.md`.

### B-007: an employee's linked user can unlink and then verify
- **Question.** A holder of both `employee.update` and `employee.verify` (the seeds: ADMIN alone) can unlink themselves from an unverified employee and then verify it. Build the refusal of a `user_id` change written by the old linked user (one arm in `employee_guard()`, an error flow in UC-SUP-013, two tests)?
- **Options.** (a) build it with 14c-2's follow-ups or before production (recommended by the backlog); (b) accept the risk.
- **Provisional, as built.** The audit event `employee.update` records the unlink.
- **Blocks / if answered otherwise.** Nothing blocked.
- **Links.** B-007, BR-SUP-023.

### The customer's default project
- **Question.** "Contrato / servicio principal" (V231 L6990) is taken as the customer's default project (UC-DIM) rather than free text. Confirm. Slice 21 keeps it as the fallback behind a contract's own project (BR-BIL-005, BR-BIL-012).
- **Options.** (a) a default project (as built); (b) free text.
- **Provisional, as built.** A dimension value on the customer.
- **Blocks / if answered otherwise.** (b) changes UC-CLI and the sale's dimension defaulting.
- **Links.** UseCase-CLI.md "Open questions", BR-CLI, UC-DIM.

### Record retention (ADR-0010)
- **Question.** For how long are the audit log and the records kept? The candidates (4-year prescription, records kept until prescription, 5 years for documents, books for the life of the business, FEL's XML until prescription) rest on a 2022 copy of the Código Tributario and unofficial text. `docs/domain/guatemala.md` says the accountant decides the period; ADR-0010 needs it before the first production release.
- **Options.** The five candidates in `guatemala.md` "Record retention"; none adopted.
- **Provisional, as built.** Nothing purges `audit_event`.
- **Blocks / if answered otherwise.** The first production release (ADR-0010).
- **Links.** ADR-0010, `docs/domain/guatemala.md`; the accountant gives the legal input.

### a-24: is the purchases book's format answered? (a discrepancy)
- **Question.** Answered on the page: a (2026-12-02), computerised sheets enabled by SAT (BBA prints the books with folios for habilitation); still provisional because BR-REP-002's Source says "Answered on the Decisiones page: a-24 a (2026-12-02)", but its Enforced by, UC-REP-001 (`preliminary: true`, "PRELIMINAR" on screen and in print), `PurchasesBook.kt` (`preliminary`) and UseCase-REP.md still wait for the accountant's answer, and the review of 2026-12-02 says the answer covers only part of the statement (the rule stays Draft). State which is right: the book's format answered, so `preliminary` can go, or still open.
- **Options.** (a) answered: drop the preliminary mark and the waiting text; (b) still open: correct the Source line of BR-REP-002.
- **Provisional, as built.** The book is marked preliminary; fixed-asset lines show under "Compras"; the columns T.M. and I.TUR are dropped.
- **Blocks / if answered otherwise.** Nothing blocked.
- **Links.** BR-REP-002, UC-REP-001, `docs/reviews/2026-12-01-prototype-v136-and-manuals.md` 4i.

### T-PRL P4: points built provisional
- **Question.** One point of the benefit accounts (T-PRL P4) that the build exposed (two others, the vacation accrual after an approved opening and the salary book's yearly totals, were decided on 2026-12-18: register rows "T-PRL P4 vacation accrual" and "T-PRL P4 salary book totals"): (2) Neither an approved opening (UC-PRL-061..063) nor an `AUTORIZADA` application (UC-PRL-067..070) can be undone; only a `PAGADA` application can be voided (UC-PRL-072). Should either have a cancel?
- **Provisional, as built.** (2) no undo, as designed (user, 2026-12-18: keep and log).
- **Blocks / if answered otherwise.** (2) a new use case for each cancel.
- **Links.** BR-PRL-048, BR-PRL-049, BR-PRL-050; conflict #40; register row "T-PRL P4 merge" (2026-12-18).
- **Also provisional (2026-12-18).** The vacation accrual of a cycle with an approved opening counts from the day the opening was recorded (`created_at`; the table has no as-of date): a balance entered some days after its as-of date may lose a month's 1.25 days. An as-of date column would settle it.

### UX audit (2026-12-21)
- **Question.** The UX audit's build leaves six calls for the user, the first for the accountant to answer through the user. (1) Which IVA and ISR regimes do ASTRA and the Asociación hold (UX-28, UX-52)? The accountant confirms the values the launch tenants carry in "Empresa". (2) When onboarding brings a per-company module setting, should it replace the profile-based "in use" rule that hides unused approval plans (UX-29, UX-51)? (3) UX-21 against UX-43: the user answered "Tesorería only" for "Lotes de nómina" believing it was only there; it is in both groups (Tesorería and Nóminas) today and was left so. Remove the Nóminas slot? (4) The provisional calls UX-40..UX-81 (the first set decided by Claude's recommendation on 2026-12-21, the last 16, UX-66..UX-81, chosen by the builders on 2026-12-22) and the provisional rules and drafts written for UX-49..UX-65 (BR-AUD-005, BR-APR-008, BR-INV-042, BR-INV-043, BR-ORG-006, BR-TRE-025 as revised, BR-AST-011) await confirmation. (5) Approve B-058: drop `stock_transfer.product_id` and `quantity` (irreversible; nothing reads them since UX-31). (6) The two open items of the final pass that need a reading by the user: ASO-05, which reason an unavailable credit decision gives (B-063), and whether REP-05's comparison default of BR-FIN-010 should change (B-067).
- **Options.** (1) confirm the values per tenant or correct them. (2) keep the profile rule until a setting exists (recommended) or move to the setting then. (3) keep it in both groups (as built) or remove the Nóminas slot. (4) confirm all, or reopen the ones named. (5) approve the migration, or keep the columns. (6) say what the finding meant, or drop it; keep BR-FIN-010 or change it.
- **Provisional, as built.** (1) The lists of UX-52, empty until set; nothing reads them. (2) An active profile of the company grants one of the plan's submit permissions. (3) Both groups. (4) Each rule Draft, its Source line says what is provisional; each provisional register row is built as written. (5) The columns stay NULLable, frozen, with the application role's INSERT revoked (UX-78). (6) Nothing built for ASO-05; the comparison hides its variation columns without a comparison (UX-70).
- **Blocks / if answered otherwise.** Nothing is blocked. (3) a menu change; (4) a reopened rule needs a revision and the code that follows; (5) the migration of B-058.
- **Links.** `docs/reviews/2026-12-21-ux-audit.md`, "Build status"; `docs/backlog.md` B-058, B-059..B-073; register rows UX-21, UX-28, UX-29, UX-43, UX-49..UX-81.

### GEN-11: a notice when only another employee's deductions or ISR changed
- **Question.** The user agreed (2026-12-22) that, when only another employee's data changed, the dialog says so and lets the person save. For deductions and ISR the built save goes through with no notice. Is that enough?
- **Options.** (a) no notice, nothing conflicts (recommended); (b) say it as well.
- **Provisional, as built.** (a). A save names the version of the employee's own row (`expectedRowVersion`), because these saves never moved the run's version; the notice shows after a recomputation. Novedades show it as agreed.
- **Blocks / if answered otherwise.** Nothing blocked. (b) needs the run to change with each save, so a migration of `payroll_run_guard` (BR-PRL-030), or a separate mark.
- **Links.** Register GEN-11; UC-PRL-088, UC-PRL-089.

## The accountant

### a-05: the sales notes' accounts
- **Question.** Which accounts do the credit notes (returns, discounts, errors, a customer's advance) and debit notes of sales post to? The page's card a-05 asks something else ("how many credit-note flows": a only the fiscal flow, b only the partners' flow, c one flow with another person's approval of total voids) and has no option chosen, only the note «Pendiente de validar el módulo que está utilizando los flujos de nota de crédito» (2026-12-02); the rules call "a-05" the notes' accounts, which the page never asked.
- **Options.** The card's options are in the 14-split list; no recommendation is recorded here. V344 adds one: debit the item's own sales account (review V344 R-82); V41 names our 411010501 "Descuento sobre ventas de abarrotes".
- **Provisional, as built.** A credit note debits `SALES_RETURNS` (411010501) and `VAT_DEBIT`, credits the sale's receivable, cash or bank; a note on an advance debits `CUSTOMER_ADVANCES`; a debit note credits each line's sales account and `VAT_DEBIT`. V231's legacy 4190 is not used.
- **Blocks / if answered otherwise.** A data fix of the role's account; BR-SAL-038..044 stay Draft until answered.
- **Links.** BR-SAL-002, BR-SAL-038..044, conflicts #6 and #35 to #38; `14efg-15cd-v231.md` "15d".

### DUCA_PAYABLE: the account of what the DUCA declares
- **Question.** Which account holds what the DUCA declares (DAI and IVA) until SAT is paid? The page's card a-53 does not ask this: it asks the IVA treatment of an import and was answered on the page: a (2026-12-02), a DUCA document with IVA credit, in the purchases book, with its own numbering (settled). The account has no card of its own.
- **Provisional, as built.** `DUCA_PAYABLE` names V41's 211020208 "Impuestos arancelarios".
- **Blocks / if answered otherwise.** Re-map the role's account by data fix; nothing blocked.
- **Links.** BR-PUR-017, `SystemAccounts.kt`, seed 070; register a-53.

### a-55: the account of the year's result
- **Question.** Which account takes the profit or loss in the year-end closing entry? (The page's card a-55 asks when and how the closing entry is made and is blank.)
- **Provisional, as built.** `YEAR_RESULT` names V41's 311040101 "Ganancia del Ejercicio"; the move to 311020101 or 311040102 is a manual entry when the assembly decides (c-56 a).
- **Blocks / if answered otherwise.** Re-map by data fix.
- **Links.** BR-JRN-020, conflicts #23 and #24, slice 22.

### a-61: ISR withheld when an advance covers a whole invoice (with a-45)
- **Question.** When an advance covers the whole invoice, when is the ISR withheld, and only on the applied part? (a-45, on the page, is answered: a, 2026-12-02, none on delivery, withheld when the advance is applied to the invoice.)
- **Options.** The card's recommendation is a.
- **Provisional, as built.** The whole invoice's ISR is taken when the advance is applied, so the invoice's later payment withholds none; paid by the payment to SAT.
- **Blocks / if answered otherwise.** BR-PAY-028's stance and the suggested ISR of BR-PAY-026.
- **Links.** BR-PAY-026, BR-PAY-028, 14-rest list stage 5.

### a-65: a late import cost
- **Question.** An import cost that arrives after the file's close, when part of the goods is already sold: where does it go?
- **Options.** The card's recommendation is b.
- **Provisional, as built.** BR-PUR-024: a `late_cost` invoice adds value-only `COSTO_POSTERIOR` movements; its void is allowed on the closed file. Also open: a rule that a late cost is dated on or after the file's close (B-012).
- **Blocks / if answered otherwise.** B-012's leftovers; the kardex readers.
- **Links.** BR-PUR-024, B-012.

### a-66: the account of fuel's IDP
- **Question.** Which account receives the IDP of fuel purchases? (a-13 a and a-14 b are answered.)
- **Options.** The card's recommendation is b.
- **Provisional, as built.** `FUEL_IDP` names the company account 612010161 "IDP sobre combustibles (provisional)"; V41's 612010128 and 612010129 stay as they are.
- **Blocks / if answered otherwise.** Re-map by data fix.
- **Links.** BR-TAX-030, BR-PAY-009, seed 070.

### a-70: write-off and sale of an asset
- **Question.** Which accounts does the entry of an asset's write-off or sale use?
- **Options.** (a) gross: revenue and cost on their own accounts (recommended on the card); (b) the net result on 613010205 or 613010106.
- **Provisional, as built.** `ASSET_WRITE_OFF` on V41's 613010106; `ASSET_SALE_REVENUE` on 421010101; `ASSET_SALE_COST` on 511020801.
- **Blocks / if answered otherwise.** Option (b) changes UC-AST-016's entry; (a) only data.
- **Links.** BR-AST-015, BR-AST-017, `19b.md`, `19c.md`.

### a-71: the payroll run's accounts
- **Question.** Which accounts does a payroll run post to, and are the benefits provisioned in every run?
- **Options.** The card's recommendation is a (V41 accounts, every benefit provisioned each run); option c (a cost-of-service account in group 5 for the guards) was not taken.
- **Provisional, as built.** Sixteen roles: salaries 612010101, severance 612010103, vacation 612010104, aguinaldo 612010105, Bono 14 612010106, incentive bonus 612010107, employer contributions 612010108; net pay 211030101, worker IGSS 211020103, employer IGSS and INTECAP 211020104, IRTRA the company account 211020112 "Cuota IRTRA por pagar (provisional)", ISR on salaries 211020203; provisions 231010201..204. Rates 8.33, 8.33, 9.72, 4.17 %.
- **Blocks / if answered otherwise.** Re-map by data fix; a group-5 cost account changes BR-PRL-031.
- **Since V270 (user, 2026-12-13, R-45, R-46, R-44).** Provisions move to V270's exact fractions on two bases (aguinaldo and Bono 14 ÷ 12 of ordinary pay; vacation ÷ 24 and severance ÷ 12 + ÷ 72 of pay with overtime), provisional. Four new provisional roles: commissions 612010102, the fortnight advance 112040105, employee loans 112040101, association fees 211020301. IRTRA and INTECAP stay as built.
- **Links.** BR-PRL-029, BR-PRL-031, BR-PRL-033, `20-21-v231.md`.

### a-63: customer advances (with a-39)
- **Question.** How is an advance already invoiced to a customer kept and later applied; and how is the IVA that a withholding customer or card processor withholds recorded? (a-39, on the page, is answered: a, 2026-12-02, yes, 15 % of the IVA in eligible cases with a certificate, to 112020106; what stays open is the advance's account.)
- **Provisional, as built.** `CUSTOMER_ADVANCES` names the company account 211020111 "Anticipos de clientes (provisional)"; `VAT_WITHHELD_RECEIVED` names V41's 112020106 "IVA Retenciones" (the receipt suggests 15 % of the IVA at Q2,500 or more; c-88 b).
- **Blocks / if answered otherwise.** Re-map by data fix.
- **Links.** BR-SAL-033..035, BR-TAX-011, BR-TRE-014.

### a-32: cash shortage and overage (with c-52)
- **Question.** Answered on the page: b (2026-12-02), a shortage is a receivable from the cashier and an overage other income (c-52 a, 2026-12-07, kept the codes provisional); still provisional because the card asked for the accounts in the comment and none were written, so the account codes are the company's own (below).
- **Provisional, as built.** `CASH_SHORTAGE_RECEIVABLE` on the company account 112040111 "Faltantes de caja por cobrar a cajeros (provisional)"; `CASH_OVERAGE` on 421010105 "Sobrantes de caja (provisional)"; `CASH_DIFFERENCE` keeps 613010108 for what the company bears (item below).
- **Blocks / if answered otherwise.** Re-map by data fix.
- **Links.** BR-POS-013, BR-POS-015, UC-POS.

### a-18: the figures of the salary ISR deduction
- **Question.** "¿Confirma las cifras de la deducción en el ISR de sueldos?" Blank on the page. The card's law fact: for 2026 Q48,000 plus Q3,024 transitional (Q51,024 in all); from 1 January 2027, 12 monthly non-agricultural minimum wages with the bonus; scale 5 % to Q300,000, then Q15,000 plus 7 % of the excess (Decreto 13-2026).
- **Options.** (a) confirm the figures (BBA keeps them as parameters with an effective date); (b) correct them.
- **Provisional, as built.** BBA computes the ISR on salaries with dated parameters (c-48 a, a-72 a); runs dated 2027 are refused until the 2027 acuerdo and the deduction are loaded.
- **Blocks / if answered otherwise.** Dated parameter rows only.
- **Links.** BR-TAX-012, BR-PRL-016, BR-PRL-028; register a-18.

### a-40: the accounts of a payment's adjustment lines
- **Question.** "Líneas de ajuste en un pago: ¿qué cuentas se pueden usar?" No option chosen on the page; its note reads «Revisar luego».
- **Options.** (a) any active posting account except the controlled ones (the test that already protects the bank accounts); (b) a list the accountant fixes; (c) any, but a payment with an adjustment needs another approval.
- **Provisional, as built.** Any active posting account except controlled accounts and groups 111, 112, 113, 211, 221 and 231 (c-49 a).
- **Blocks / if answered otherwise.** (b) and (c) change BR-PAY-018's account test or approval; (a) only confirms.
- **Links.** BR-PAY-018, BR-PAY-043, BR-TRE-005; register a-40.

### a-58: do the bulk DTE import's rows exclude assets
- **Question.** "En el registro masivo de DTE del SAT, ¿se excluyen los activos?" No option chosen on the page; its note reads «Revisar luego».
- **Options.** (a) yes, they are excluded and registered one by one; (b) no, they enter as an expense (as the bulk registration does today).
- **Provisional, as built.** Rows of a supplier whose usual purchase is an asset are excluded (c-54 a).
- **Blocks / if answered otherwise.** (b) changes UC-INT-005's exclusion.
- **Links.** BR-INT-005, UC-INT-005; register a-58.

### N-9: the five tax payment accounts
- **Question.** Which accounts do payments to SAT of other taxes debit?
- **Provisional, as built.** `ISR_PAYABLE` 211020202, `ISR_ANNUAL_PAYABLE` 211020205, `ISR_PREPAYMENT` 112020103 (an asset), `ISO_PAYABLE` 211020209, `VAT_SPECIAL_WITHHELD` 211020206 (the accounts V231 names). Each is closed to bank movements and invoice expense lines.
- **Blocks / if answered otherwise.** Re-map by data fix.
- **Links.** BR-TAX-026, BR-PAY-030, BR-TRE-005, conflict #30.

### R-11: the stock adjustment's account
- **Question.** Which account takes an approved stock adjustment (shortages, gifts, exchanges)?
- **Provisional, as built.** `INVENTORY_ADJUSTMENT` on the company account 612010160 "Ajuste de inventario de mermas y regalías (provisional)"; gifts and exchanges were asked to the accountant as well.
- **Blocks / if answered otherwise.** Re-map by data fix.
- **Links.** BR-INV-031, c-53 a.

### R-21: the sales account per branch
- **Question.** Sales revenue per branch: by a separate account or by the branch dimension; which branch is 411010202; the cards a-78 and later (Souvenirs revenue, ABC cost label) were never put on the page.
- **Provisional, as built.** R-21 b: the sales account sits on a catalogue node; the item's account comes first, the customer's only for lines without one.
- **Blocks / if answered otherwise.** Data and item-account mapping; no migration.
- **Links.** BR-INV-015, BR-CLI-012, `answers-2026-12-08.md` R-21.

### N-22: a CUI instead of a NIT
- **Question.** Whether a credit invoice may name a CUI, its check digit, whether it may start with 0, and how it appears in the sales book.
- **Provisional, as built.** A CUI is accepted for a person of the new type `PERSONA` (`sale.receiver_id_kind`); a NIT and a CUI with the same digits are two keys.
- **Blocks / if answered otherwise.** BR-CLI-002's check; the sales book column.
- **Links.** BR-CLI-002, `guatemala.md` "Pending".

### P9: the income statement's named rows
- **Question.** Are the grouping and prefixes of BR-FIN-017's named rows right (gross sales under 41101 and 41102, cost of sales under 51101 and 51102, discounts apart)?
- **Provisional, as built.** Claude's reading of the list's wording; the rows add up to their section.
- **Blocks / if answered otherwise.** The statement's presentation only.
- **Links.** BR-FIN-017, `docs/reviews/2026-11-20-prototype-coverage.md`.

### SUPPLIER_DEBIT_BALANCES: the balance a credit note leaves owed back
- **Question.** (No card id.) Which account holds the balance a supplier's credit note leaves owed back to the company? The list named V41's 112040101, which the seeds and prototype use for other things.
- **Provisional, as built.** The company account 112040112 "Saldos a favor con proveedores (provisional)". The supplier-side of a `CARGO` regularisation note uses it too (conflict #32).
- **Blocks / if answered otherwise.** Re-map the role by data fix.
- **Links.** BR-PAY-049, BR-PAY-051, BR-PAY-052, conflicts #27 and #32, seed 070.

### SUPPLIERS_FOREIGN: payables of a supplier from abroad
- **Question.** (No card id.) Does V41's 211010105 "Proveedores Importaciones" hold the payables of every supplier from abroad? (The page's card a-52, answered a on 2026-12-02, puts the in-transit account on 112040105 and says in its option c to "confirm 211010105 for the foreign supplier"; its answer a does not mention 211010105.)
- **Provisional, as built.** `SUPPLIERS_FOREIGN` names 211010105 (V231 L27127).
- **Blocks / if answered otherwise.** Re-map by data fix.
- **Links.** BR-SUP-010, BR-SUP-022.

### CASH_DIFFERENCE: the company's own cash differences
- **Question.** (No card id.) Which account takes a cash difference the company bears and a deposit's correction?
- **Provisional, as built.** The company account 613010108 "Diferencias de caja (provisional)" under 6130101.
- **Blocks / if answered otherwise.** Re-map by data fix.
- **Links.** BR-POS-013, BR-COA-007, seed 070 (user's decision of 2026-11-26).

### RECEIVABLES: the customers' account
- **Question.** (No card id.) Which account holds every customer's receivable? V231 uses one for all.
- **Provisional, as built.** The company account 112010107 "Clientes locales (provisional)" (N-7 b); 112010101 and 112010102 stay for the customers that name them. A database seeded earlier keeps 112010102 until someone names the new one.
- **Blocks / if answered otherwise.** Re-map by data fix; no entry is moved.
- **Links.** BR-COA-007, BR-CLI-012, seed 070.

### INV_RETURN_STOCK_VALUE: a return that empties the stock
- **Question.** (No card id.) A return to the supplier leaves stock at the purchase's cost. What happens when the stock holds less value than the return, or the return empties the stock and leaves value behind?
- **Provisional, as built.** The return is refused with `INV_RETURN_STOCK_VALUE` (422); the average cost is unchanged for every other outflow.
- **Blocks / if answered otherwise.** B-011's readers wait for it; the refusal is the only code.
- **Links.** BR-INV-001, BR-INV-012, BR-PAY-049, UC-PAY-050 E7, conflict #26.

### 411020112: the security services revenue account
- **Question.** (No card id.) V41 has no revenue account for security services; the demo's service item uses a new one.
- **Provisional, as built.** The company account 411020112 "Servicios de seguridad (provisional)" under 4110201 (`db/seeds/090_demo_inventory.sql`).
- **Blocks / if answered otherwise.** Re-map the item's sales account.
- **Links.** `20-21-v231.md` "Accountant and client flags", R-21 b.

### Conflicts 35 to 38: the sale-note flows
- **Question.** Four choices taken under the standing decision and confirmed "as built" on 2026-12-12, with the accounts left to the accountant: #35 the till's credit note keeps its round (the co-signer approves and the authorisation posts in one request; the row says "provisional"); #36 a paid credit sale has no refund form (a customer's receipt return instead); #37 a returned note whose goods were sold since ends `ANULADA` with `stock_kept`; #38 a debit note stays outside the credit notes' caps, `NINGUNO` refund form, collected by receipts only.
- **Options.** The recommended option of each list was built; the alternatives are in the rows.
- **Provisional, as built.** As the rows in `backend/rules/README.md`.
- **Blocks / if answered otherwise.** Rule revisions (BR-SAL-040, BR-SAL-042, BR-SAL-043, BR-SAL-044) and code for the one changed.
- **Links.** Conflicts #35, #36, #37, #38; item a-05.

### B-005: the IVA of a gift certificate
- **Question.** Is the IVA of a gift certificate due at the sale or at the redemption? V231's 15 certificates and vouchers are held out of every import and seed.
- **Provisional, as built.** BR-INV-015 allows only an income sales account; BR-INV-041 stays Draft, held (conflict #17, decided 2026-12-10).
- **Blocks / if answered otherwise.** The redemption's design, BR-INV-015's revision and the 15 rows (G-55).
- **Links.** B-005, B-019, BR-INV-041.

### B-014: the payroll run's 500-line entry cap
- **Question.** A run's entry holds at most 500 lines (`PRL_ENTRY_TOO_LARGE`), a risk above some 60 to 85 projects. Split the entry by project?
- **Options.** (a) split by project (the backlog's proposal); (b) raise the cap (ADR-0015's status records the user accepting the cost of 500-line entries).
- **Provisional, as built.** One entry per run, refused above 500 lines.
- **Blocks / if answered otherwise.** A revision of the run's entry and UC-REP-004; the demo is far below the cap.
- **Links.** B-014, B-024, ADR-0015, BR-PRL-031.

### Legal texts to verify (tax and books)
- **Question.** The accountant verifies, from SAT or Congress sources, the items in `docs/domain/guatemala.md` "Pending": ISO (Decreto 73-2008) rate and base; Decreto 17-2025; Decreto 22-2026 (fuel IDP and IVA); Decreto 31-2024; Decreto 27-92's current text; a Q500 limit for final-consumer invoices; the FEL cancellation deadline as a date; the days before certification a DTE may be dated (placeholder of 5); Código de Comercio on electronic books, folios and the stamp tariff; the NIT check digit; NIIF; inventory valuation methods; withholding on non-residents; remeasurement; whether the ISR Q30,000 threshold applies per invoice or per month; the holiday of 15 August (kept by the user on 2026-12-10) and the legal calendar of 2026 to 2028.
- **Provisional, as built.** Dated parameters in `tax.api.TaxRates` and `tax.api.SalesParameters`, and the calendar typed in `tax`; not cited as law.
- **Blocks / if answered otherwise.** Dated rows only; a year not typed has weekends as its only non-business days.
- **Links.** `guatemala.md` "Pending", BR-TAX-025, BR-SAL-008, ADR-0012.

### Conflict 62: ISR on the productivity incentive and the Q250 incentive bonus (V338, provisional)
- **Question.** V338 counts the productivity incentive and the Q250 incentive bonus as income for the ISR on salaries (ASTRA338 L35242, L35247): the projected income is the month's wage plus the legal pay plus the productivity, the Q250 in it whether the worker has the IGSS agreement or not. Is each taxable? Our build counts the productivity incentive (V338 wins, V338:Q6) and keeps the Q250 out of the income, as the user kept it in R-42 (2026-12-13), until the accountant settles whether the incentive bonus's exemption holds. Also noted: V338's projection may count the current month twice (L35247 adds the month's salary and 25,000 on top of the gross); ours counts it once.
- **Options.** (a) As built: the productivity incentive taxed, the Q250 not. (b) Both taxed, as V338. (c) Neither taxed (the incentive bonus's own exemption extended). No recommendation recorded.
- **Provisional, as built.** (a) (Open conflict #62 in `backend/rules/README.md`; BR-PRL-028 revised, still Draft; a-72's annual projection unchanged).
- **Blocks / if answered otherwise.** `PayrollCalculator.isrOf` and the operator's typed ISR (BR-PRL-061); a dated parameter if the exemption has a ceiling.
- **Links.** Conflict #62, BR-PRL-028, BR-PRL-044, BR-PRL-045, a-72, a-18; R-42.

### The association's accounts: the roles and defaults left unset (ADR-0030, provisional)
- **Question.** (1) The roles `CASH`, `SALARIES_PAYABLE` and `YEAR_RESULT` are left unset in the association's company (`…0003`; ADR-0030's question 7): which accounts of its own chart do they name? Without them a legacy `CERRADA` run's payment (`SALARIES_PAYABLE`), a card settlement and the year close answer `PRL_SYSTEM_ACCOUNT_MISSING`, `TRE_SYSTEM_ACCOUNT_MISSING` and `PER_SYSTEM_ACCOUNT_MISSING`; the association pays no payroll today and sells nothing, so only the year close matters. (2) Seven of BR-ASO-002's nine default accounts are unset (`SAVINGS_ORDINARY`, `SAVINGS_EXTRAORDINARY`, `EMPLOYER_RECEIVABLE` and the four `LOAN_*`; only `EMPLOYER_CONTRIBUTION` 312 and `INTEREST_INCOME` 42102 are seeded): which account each posts to? (3) The disbursement's debit account, and the `LOAN_*` default, must be a posting account whose code starts with 112 (V338 L28353; coordinator's ruling 2026-12-20): is the whole group 112 right for a loan's receivable? (4) The counterpart of a savings deposit, a withdrawal or a payment is an account the poster names, never a bank account's ledger account, a system role's account or a subledger group (BR-ASO-029, provisional). **Naming `CASH` would not help:** a system-role account is refused as a counterpart (`SYSTEM_ROLE`), so a cash deposit would still have no counterpart. Which account takes the association's cash and its bank deposits? (5) The families and income-statement sections of the association's chart (ADR-0030 question 6).
- **Options.** (a) Name the roles and the seven defaults from the association's chart and keep the counterpart rule. (b) Name them and let the counterpart be the association's own bank accounts through a treasury path (backlog B-048). (c) Leave them unset, the poster naming every account. No recommendation recorded.
- **Provisional, as built.** (c): only two defaults are seeded; the poster names the rest; the year close is blocked until `YEAR_RESULT` is named.
- **Blocks / if answered otherwise.** Seed 200, `association_account_default` and the roles (UC-COA-007); (b) a treasury use case (B-048); the first year close of the association.
- **Links.** ADR-0030 (questions 6 and 7), BR-ASO-002, BR-ASO-021, BR-ASO-029, BR-COA-007; `docs/decisions/lists/v338/T-ASOC.md` ("Taken provisionally", S1 stage 3, S4 stage 3, S6 stage 1); B-048.

### V344: credit notes and voids of a CF sale
- **Question.** The user decided on 2026-12-24 that a CF sale takes no credit note (V344:R-74). (1) Until when can a CF invoice be cancelled: the end of its month, or its day and the next? (2) How is a return by a CF customer documented after that?
- **Options.** (1) (a) As V344: its day and the next. (b) As built. (2) No option recorded.
- **Provisional, as built.** Voided until the end of its month. The refusal of the credit note is built (V344 T-REF stage 1, 2026-12-24), ahead of 0.344.0. To check also against the certifier (G-51).
- **Blocks / if answered otherwise.** BR-SAL-001, BR-SAL-002, UC-SAL-004, UC-SAL-036; the till's returns.
- **Links.** Conflict #68; review V344 R-74, R-75; `docs/domain/guatemala.md` "Pending" (§3.22.6).

### V344: the void of a sale in the following month
- **Question.** The user moved the limit to the end of the next month while the sale's month is open (V344:R-76, R-76b). (1) Is that within SAT's term for cancelling a DTE, and must a void be refused once the sale was in a filed IVA return (V344 asks the user, N-104)? (2) A void in the next month returns the goods on its own day while the cost reverses in the sale's month, so stock and ledger differ at that month's end; and an aging at that date still shows the sale as open. Is that acceptable?
- **Options.** (1) (a) As decided. (b) As decided, plus the question "was it declared?", a yes refusing the void. (c) An earlier date. (2) (a) Accept both, as a purchase's month-end difference already is (BR-INV-011). (b) Another date for the cost or the stock.
- **Provisional, as built.** As decided (V344 T-REF stage 3, 2026-12-24), ahead of 0.344.0: the end of the following month while the sale's month is open, a consumer-final sale until the end of its own.
- **Blocks / if answered otherwise.** BR-SAL-001, `dteCancellationDeadline`, UC-SAL-004.
- **Links.** Conflict #65; a-12; review V344 R-76, N-104.

### V344: the window of a note
- **Question.** Between the 60 days of BR-TAX-003 and the two months of BR-TAX-007 (one day shorter for sales of January, February and 31 December), what happens on the day between?
- **Options.** (a) Refuse the note. (b) Warn that it restores no IVA. (c) Keep 60 days with no notice.
- **Provisional, as built.** (c).
- **Blocks / if answered otherwise.** BR-TAX-003, BR-TAX-007, UC-SAL-036, UC-SAL-037.
- **Links.** Conflict #69; review V344 R-77.

### V344: the refund owed to a customer
- **Question.** (1) Which account holds what a note or a void leaves owed to a customer (role `CUSTOMER_REFUNDS_PAYABLE`)? (2) If the customer withheld IVA on the invoice, is that part refunded in money?
- **Options.** (1) A new sub-account under 2110201 / V344's default 211020101 / another. (2) No, only money received / yes.
- **Provisional, as built (T-REF stage 4, 2026-12-24).** The demo names 211020114 "Reembolsos a clientes por pagar (provisional)", under 2110201, for the role; the association's chart names none. Only money received is owed back, never the IVA withheld. A sale keeps the account of its first movement: a later change of the role's account moves nothing already owed.
- **Blocks / if answered otherwise.** The role's account (a new account takes new sales; balances already on 211020114 would need a manual entry); the refund's cap (BR-SAL-040, BR-SAL-050).
- **Links.** Conflict #36; V344:Q3; review V344 R-81, R-93; a-39, a-63; BR-SAL-050.

### BR-TAX-003: the 60 days of a note are fixed in the code
- **Question.** The Confirmed rule says a configurable number of days, 60 by default; the system applies 60 and no screen or setting changes it (found by the V344 parity check, told to the user on 2026-12-25). Build the setting, or reword the rule?
- **Options.** (a) Leave 60 fixed until the accountant answers conflict #69 (the note's window), then decide. (b) Build the setting. (c) Reword the rule to 60 days.
- **Recommendation.** (a).
- **Provisional, as built.** 60 days, fixed (`SaleNoteService`).
- **Links.** BR-TAX-003, BR-TAX-007, conflict #69; UC-SAL-036.

### V344: notes on an IVA-exempt sale
- **Question.** May a credit or debit note be issued on a sale exempt from IVA? V344 refuses every one until the exemption certificate is reviewed.
- **Options.** (a) Yes, with IVA 0. (b) No.
- **Provisional, as built.** (a).
- **Blocks / if answered otherwise.** BR-SAL-002, BR-SAL-007, UC-SAL-036, UC-SAL-037.
- **Links.** Review V344 R-84.

### V344: a tax id given at the payment
- **Question.** For the accountant: may a sale to a registered customer without a NIT be invoiced to a NIT given at the payment? V344 lets the counter take one, unchecked.
- **Options.** (a) No: the NIT is recorded on the customer first, where it is checked. (b) Yes, checked at the counter.
- **Recommendation.** (a): an unchecked NIT would reach a DTE.
- **Provisional, as built.** (a) (BR-CLI-002).
- **Links.** Review V344 R-87; register V344:Q4.

### V344: who confirms a cheque, and what a voided return leaves
- **Question.** (1) May the person who recorded a cheque receipt confirm its funds? (2) After a cheque's return is voided, is the earlier confirmation still good?
- **Options.** (1) (a) Yes. (b) No, another person. (2) (a) No: it is confirmed again. (b) Yes: it stays.
- **Provisional, as built** (V344 T-REF part 5a, 2026-12-25). (1) (a), with `receipt.confirm_cheque` for `ADMIN` and `TESORERIA`. (2) (a).
- **Blocks / if answered otherwise.** BR-SAL-053, UC-SAL-068, UC-SAL-012 A3; `receipt_guard`; the profiles' seed.
- **Links.** V344:Q3f, Q3g, Q3h; `docs/decisions/lists/v344/T-REF.md`, "Taken provisionally".

### V344: the note buttons of a sale past its 60 days
- **Question.** The approved T-NOTE list (N-110) disables a sale's note buttons past 60 days. BR-TAX-003 limits the note's date, not the day it is made: on day 65 a note dated day 60 is still taken while that month is open. Disable them all the same? Told to the user on 2026-12-25.
- **Options.** (a) Enabled, with a warning that names the last date. (b) Disabled past day 60, as the list says.
- **Recommendation.** (a): (b) would take away a note the rule allows today.
- **Provisional, built so** (V344 T-NOTE stage N4): (a).
- **Links.** BR-TAX-003, conflict #69 (the note's window, with the accountant); UC-SAL-002, UC-SAL-036.

### V344: the warehouse receipt's number when a cash sale is voided at the till
- **Question.** Voiding a sale asks what happened to the goods (V344:N-103b). Is the receipt's number required when a cash sale of a till session is voided and its goods came back? Told to the user on 2026-12-25.
- **Options.** (a) Optional, as on a cash refund at the till (V344:N-103a). (b) Required, as on any other void.
- **Recommendation.** (a): at the till the goods come back over the counter, with no warehouse receipt.
- **Provisional, built so** (V344 T-NOTE stage N4): (a), only when the sale was received wholly in cash; a card or mixed one requires it.
- **Links.** V344:N-103a, N-103b, N-103c; BR-SAL-009, BR-SAL-039; `docs/decisions/lists/v344/T-NOTE.md`.

### V344: the void of a collected credit sale, two departures from the approved list
- **Question.** Two departures from the approved T-REF list, told to the user on 2026-12-25: (1) the date of the transfer to the payable, (2) the two customer-balance functions. (Who settles a voided sale that owes again was answered the same day: V344:R-79b, R-79c.)
- **Options.** (1) (a) The later of the sale's reversal and the receipt's entry date. (b) The later of the sale's and the receipt's dates, as the list says. (2) (a) Unchanged. (b) Restated, as the list says.
- **Recommendation.** (a) in both. (1) equals (b) unless a month was closed by force or the receipt was posted late, where (b) would put the payable before the money. (2) both functions already give the right figure for a voided sale.
- **Provisional, built so** (V344 T-REF stage 6): (a) in both. Technical choices with them: a transfer's event date is the day of the void; a receipt on a voided sale is dated no earlier than the void and the cheque's return; if the payable's role loses its account after the DTE was cancelled, the sale stays `ANULACION_PENDIENTE` and the worker finishes once it is named.
- **Links.** V344:R-79, R-79a, R-86, Q3g; BR-SAL-009, BR-SAL-050; `docs/decisions/lists/v344/T-REF.md` "REF-C".

### Accountant's recommended-option cards
Cards whose recommended or chosen option is already built and which the page did not answer, or answered only in part; each waits for the accountant's confirmation. Any other answer is a rule revision plus the code named.

| Id | Question | Option built | Rule |
|---|---|---|---|
| a-09 (see note) | The ISR a customer withholds from a receipt (not what the page's card a-09 asks: whether ASTRA is an IVA withholding agent, answered b, No, 2026-12-02) | Not recorded: stays the sale's balance (the IVA the customer withholds is built, with a-39) | UC-SAL-009, BR-TAX-011 |
| a-17 | Withholding of ISR from suppliers: rate and floor (blank on the page) | At payment, 5 % and 7 %, none under Q2,500 (c-48 a, provisional) | BR-TAX-009 |
| a-31 | Is the IVA of the bank's card fees a fiscal credit? The page's answer (2026-12-02) is "otra: No se maneja actualmente", which reads as no change but chooses no option, and BR-TRE-014 still waits for it | The fee's IVA stays inside the fee (613010104) | BR-TRE-014 |
| a-34 | The processor's withholdings in a card settlement (blank on the page) | An editable "IVA retenido" field on the settlement, role `VAT_WITHHELD_RECEIVED` (c-50 a) | BR-TRE-014 |
| a-42 | Inventory, sales and cost accounts per item class (page: no option, note «Revisar luego») | The demo catalogue's provisional accounts; none on any node in a new company | BR-INV-014, BR-INV-015 |
| a-59 | Counter account of an opening stock load | b: any active family-3 posting account, not a role's or a bank's | BR-INV-021 |
| a-60 | When December stays open | Until 31 March of the next year, a company parameter | BR-PER-006 |
| a-62 | Due date of the ISR withheld from suppliers | b: the first ten business days of the next month | BR-TAX-025 |
| a-64 | The rate of a commercial invoice from abroad that arrives before the DUCA | a: the DUCA fixes the file's rate; a goods line waits for it | BR-PUR-017 |
| a-67 | Cash flow statement: activity of each movement | a: direct method, by the counterpart | BR-TRE-001, BR-TRE-017, BR-TRE-024 |
| a-68 | When an asset starts to depreciate | c: from the month it starts to be used, full month, no proration | BR-AST-002 |
| a-69 | Asset classes and rates | a: the nine V41 own-property classes at the legal maximum rates | BR-AST-001 |
| a-72 | ISR on salaries: computed by BBA (V270, 2026-12-13: counts the incentive bonus as income; the user kept BR-PRL-028, R-42) | a: annual projection, spread over the months left | BR-PRL-028 |
| a-73 | Which month's book lists a document recorded late | The month it is recorded | BR-JRN-018 |
| a-74 | The month of an ISR retention record | The payment date's month | BR-PAY-005 |
| a-75 | Base of an invoice recorded without IVA credit | The DTE's amount without IVA | BR-PAY-025 |
| a-76 | An opening asset's depreciation rate | Keeps its own rate, at most its class's | BR-AST-002 |
| a-77 | The acquisition date of an asset on a late invoice | Keeps the invoice's date | ADR-0023 amendment 1, TC-AST-004-09 |
| a-79 | A closed month's missing depreciation quota | Booked by a manual adjusting entry (a procedure) | BR-AST-019 |

## The labour reviewer

The reviewer is not named, and every rule of payroll (slice 20) carries "the labour reviewer: pendiente". The user said on 2026-12-02 that the Laboral answers were reviewed by a labour reviewer, yet card c-15 (who) is blank; item "c-15" below states the three places that disagree.

### BR-PRL-070: the file's contract permissions (V338, provisional)
- **Question.** V338 gives each labour file two contract permissions (overtime, productivity), an ISR method (automatic or typed by the operator), names and a licence status. Existing files were given both permissions on, so they keep what they are paid today; new files start with both off, as V338's unchecked boxes. Is that right for the labour reviewer, and is an employee whose contract allows neither still paid overtime the law requires?
- **Provisional, as built.** Existing files: both on; new files: both off; ISR automatic (PRL-0, 2026-12-19; V338:Q7).
- **Blocks / if answered otherwise.** A data fix on the files; RUN-3's monthly entries read the flags.
- **Links.** BR-PRL-070, BR-PRL-019; `docs/decisions/lists/v338/T-PRL-HR.md` "PRL-0".

### Conflict 48: the typed adjustment that replaces salary / 30 x days (V338:Q7, provisional)
- **Decided, so not asked again.** The drop of a person whose IGSS suspension is in force on the cut-off: the user chose "pay worked days" on 2026-12-20 (register `V338:Q7-SUSP`): he is paid to the day before the suspension begins.
- **Question.** BR-PRL-005 (Confirmed) deducts an absence at the monthly salary / 30 for each day. V338 (ASTRA338 L34866-34871, L38582) replaces that, for an IGSS suspension and for an approved unpaid absence whose record carries one, by a typed, backed money adjustment: the line is `min(salary / 30 x days + adjustment, the pay of the days paid)`, the adjustment prorated, half up, by the days of the span inside the days paid. A suspension is no longer in force on the cut-off (so the person is paid, V338:Q7-SUSP) when its days inside the fortnight are deducted by this adjustment (a `SALARIO_FIJO` file) or as absence days at salary / 30 (a guard). May a typed adjustment replace salary / 30 x days under the labour law and the IGSS rules?
- **Options.** (a) As built (V338's adjustment for `SALARIO_FIJO` files, the days path for guards). (b) The days path for every file: no typed adjustment, the suspension's days inside the paid days deducted at salary / 30 (BR-PRL-005 only). No recommendation recorded.
- **Provisional, as built.** (a) (V338:Q7; Open conflict #48 in `backend/rules/README.md`; BR-PRL-005's text unchanged).
- **Blocks / if answered otherwise.** The adjustment in `PersonnelRosterReader.adjustments` and `PayrollCalculator.ordinary`; (b) removes the adjustment and the field `salary_adjustment` of the suspension and of `AUSENCIA_SIN_GOCE` stops mattering to the run.
- **Links.** BR-PRL-005, BR-PRL-073, UC-PRL-017, `docs/decisions/lists/v338/T-PRL-HR.md` "The labour reviewer's questions".

### BR-PRL-057: the monthly entry and the permissions of a guard (V338, provisional)
- **Question.** V338 binds every person's overtime and productivity to the file's permissions and has no guard/fixed split. In our payroll a `SALARIO_FIJO` file's overtime comes only from the month's entry, so its permission binds it; a guard's overtime comes from the hours actually worked in attendance. Does the overtime permission also bind a guard's attendance hours (the pay would be refused or not made)? And is the entry on the closing period only, a `Q1` entry left out?
- **Provisional, as built.** The overtime permission binds a fixed-salary file's entry only (coordinator, 2026-12-20: hours worked must be paid); the productivity permission binds every file; the entry sits on the closing period (RUN-3, V338:Q7).
- **Blocks / if answered otherwise.** A guard's overtime would need the permission set on every guard file, or a refusal in the run.
- **Links.** BR-PRL-057, BR-PRL-070; `docs/decisions/lists/v338/T-PRL-RUN.md` "RUN-3".

### BR-PRL-058: the limits of a judicial deduction (V338, provisional)
- **Question.** Does a court-ordered withholding from pay (retención judicial) have a legal limit (Código de Trabajo arts. 96 and 97) that the run must apply? V338 takes the typed amount as it is.
- **Provisional, as designed.** The typed amount is withheld whole, with its court order's reference; the limits are not applied; the net never goes below 0 (RUN-4, designed 2026-12-20, built since: migration `V20261219062100__prl_run_deductions` is on main).
- **Blocks / if answered otherwise.** A cap per employee and month in the deduction's check, with a refusal code.
- **Links.** BR-PRL-058; `docs/decisions/lists/v338/T-PRL-RUN.md` "RUN-4".

### Conflict 43: recovering a debt in one run against art. 99's five periods (V338:Q13, provisional)
- **Question.** BR-PRL-014 (Draft) says an employer-worker debt is recovered in at least five pay periods unless the worker pays faster (Código de Trabajo art. 99). V338 recovers in one run (a) an extraordinary salary advance, whole, in the month's settlement (BR-PRL-059; ASTRA338 L35155-35163), (b) a loan's whole balance as one month's instalment, which the preparer may type (BR-PRL-060; L35204), and the user chose (c) that an advance the settlement could not absorb is netted whole and first by the next settlement (BR-PRL-056, V338:Q13). Does art. 99 forbid any of the three, or are they allowed because the worker asked for the advance or authorised the loan in writing?
- **Options.** (a) As built: all three, whole, in one run. (b) The five-period minimum for each: the carried balance and a loan's override recovered in instalments over at least five periods. (c) As built, plus the worker's written consent recorded for each recovery. No recommendation recorded.
- **Provisional, as built.** (a) (V338:Q6, V338:Q7, V338:Q13; Open conflict #43 in `backend/rules/README.md`; BR-PRL-014's text unchanged; the use cases marked provisional).
- **Blocks / if answered otherwise.** (b) changes the carry in `payroll_advance_carried`, the loan override's range and the extraordinary advance's recovery (UC-PRL-017, 020, 055, 088); (c) adds a field and a check.
- **Links.** Conflict #43, BR-PRL-014, BR-PRL-056, BR-PRL-059, BR-PRL-060; register V338:Q13; `docs/decisions/lists/v338/T-PRL-RUN.md` "Conflicts" and "Questions for the labour reviewer" 2.

### The advance's earned ceiling and a suspension (V338, provisional)
- **Question.** The fortnight advance (BR-PRL-054) may not exceed what the employee has earned to the month's end: `floor(salary x days in service in the month up to the day / 30)`, less the absence losses of approved documents (V338 L34975-34982; `PRL_ADVANCE_OVER_CEILING`), and an amount above what is earned to the 15th needs a confirmation (L35700-35706). Is that ceiling right under the labour law, and should a suspension (IGSS) or an unpaid absence force the advance's omission instead of only lowering the ceiling? The list promised this question for the labour reviewer (`T-PRL-RUN.md`, "Questions for the labour reviewer" 4) and it was not written.
- **Options.** (a) The design: the earned ceiling, less the absence losses of approved documents; the advance is omitted (held) for a `SALARIO_FIJO` file whose suspension is in force at the cut and for a file with a Baja dated on or before the cut, never for a guard on account of a suspension (V338:Q11; `T-PRL-RUN.md` RUN-2, "The hold"). (b) Any suspension or unpaid absence in force at the cut omits the advance, guards included. No recommendation recorded.
- **Provisional, as built.** The earned ceiling as in (a), taking the approved documents' absences only. Of the hold, RUN-2 stage 1 built the Baja hold only; the suspension hold was left to HR-2's roster (`T-PRL-RUN.md` build log 2026-12-19; BR-PRL-054's Status cell), and this item has not verified that it is built now (RUN-2, 2026-12-19; V338:Q7, V338:Q10, V338:Q11).
- **Blocks / if answered otherwise.** (b) is a roster rule of the advance cut (UC-PRL-019, 081, 085) and BR-PRL-054.
- **Links.** BR-PRL-054, BR-PRL-055, BR-PRL-075; `docs/decisions/lists/v338/T-PRL-RUN.md` RUN-2.

### c-15: who is the labour reviewer
- **Question.** (Blank on the page: no option, no note.) Who reviews payroll and labour rules? `BR-PRL.md` line 5 says "a labour lawyer"; `docs/domain/guatemala.md` says "to be named by the user; until named, every rule in this column stays Draft"; the review of 2026-12-02 (4i) records the user saying a labour reviewer had reviewed the Laboral cards while c-15 stayed blank.
- **Options.** (a) a named lawyer; (b) the accountant covers payroll temporarily. No recommendation recorded.
- **Provisional, as built.** "pendiente" everywhere.
- **Blocks / if answered otherwise.** Nothing in the code; the reviewer's answer unlocks the sign-offs below.
- **Links.** BR-PRL.md header, `guatemala.md` "Reviewers", ADR-0012 amendment 1.

### c-55: signing the legal parameters
- **Question.** Answered on the page: a (2026-12-07), none: ask at the payroll design; still provisional because no reviewer is named. The reviewer signs each `legal_parameter` row, turning `PENDIENTE` into `FIRMADO` by a migration that records who and when. Until then the application uses each row and flags it "Parámetro pendiente de revisión" (BR-PRL-038).
- **Provisional, as built.** Every row loads `PENDIENTE` (ADR-0012 amendment 1). Runs dated 2027 are refused until the 2027 minimum-wage acuerdo and the ISR deduction tied to it are loaded.
- **Blocks / if answered otherwise.** A changed value is a new dated row; nothing blocked.
- **Links.** ADR-0012 amendment 1, BR-PRL-038, BR-TAX-012.

### BR-PRL rules marked "pendiente"
- **Question.** Review BR-PRL-019, 020, 021, 022, 023, 024, 025, 026, 027, 034 and 036. Points the status cells name as labour points: the hour divisor 240 for 12-hour guards (025); the bonus for a partial period in proportion to days, and the net never below 0 (026); Bono 14 outside the IGSS base (BR-TAX-021), the IGSS minimum base not applied, INTECAP's 1 % unrevised (027); since V270's R-33 (user, 2026-12-13), V270's store-credit instalment matrix: 1 to 120 monthly instalments by amount and purchase order, Abarrotes deducted whole the next month, built provisional, so whether a written authorisation allows that and whether it changes for the Asociación (034; R-19 a reversed by R-33); the minimum wage of a guard posted at a client's site; relief pay (c-122 b).
- **Provisional, as built.** Each as its rule states, Draft.
- **Blocks / if answered otherwise.** A rule revision and a dated parameter each; BR-PRL-022 also waits for the client's attendance file (d-06).
- **Links.** BR-PRL-019..027, BR-PRL-034, BR-PRL-036, `20-21-v231.md`.

### Conflict 21: widening the close check
- **Question.** BR-PRL-037's close check counts only the pay periods that exist (`PRL_PERIODS_UNPAID`), so a company that has not started payroll is never blocked. Also taken in slice 20d: a part-period is paid by calendar days employed, the salary in force at the period's end applies to the whole period, holiday and rest-day hours are paid at 200 %, and the ISR of a month's last period is the annual projection spread over the months left. Widen the check, and confirm these four?
- **Provisional, as built.** As in conflict #21's row (decided under the standing decision, to report: see the user's item).
- **Blocks / if answered otherwise.** BR-PRL-037's statement and the check's code.
- **Links.** Conflict #21, BR-PRL-037, BR-PER-008, BR-PRL-007, BR-PRL-028.

### B-014: ISR on a late aguinaldo
- **Question.** An aguinaldo approved after December's closing ordinary run is never taxed. How should its ISR be taken?
- **Provisional, as built.** Not taxed.
- **Blocks / if answered otherwise.** A revision of the run and its ISR; nothing else.
- **Links.** B-014, BR-PRL-028, BR-PRL-036.

### V270 round 4: payroll points built provisional
- **Question.** The user's round-4 answers on V270 (2026-12-13, register section "V270") that the labour reviewer confirms: (1) the IGSS opt-in for the incentive bonus and the productivity incentive (conflict #39, BR-PRL-002); (2) commissions and the extra salary bonus in the IGSS base; (3) vacation days usable as they accrue, 1.25 a month (conflict #40, BR-PRL-011); (4) employee loans and association fees as payroll deductions on a written authorisation, and a negative net refused (BR-PRL-026); (5) since 2026-12-14, severance paid in cash from the benefit account at any time while employed (conflict #41, BR-PRL-013), with the IGSS and ISR treatment of such a payment.
- **Provisional, as built.** As V270, built provisional by the T-PRL track; the Confirmed rules' text unchanged until the reviewer answers.
- **Blocks / if answered otherwise.** A "no" on (1), (3) or (5) closes its conflict for the Confirmed rule and removes the option; (4) revises BR-PRL-026.
- **Links.** Conflicts #39, #40, #41; BR-PRL-002, BR-PRL-011, BR-PRL-013, BR-PRL-026; R-38, R-43, R-47; the T-PRL list's D-2. Waits on c-15, the reviewer still unnamed.

### BR-PRL-082: a negative net severance on the finiquito (V338, provisional)
- **Question.** The finiquito draft nets the severance already paid in cash (the benefit account's `PAGADA` `INDEMNIZACION` applications plus what is typed as paid outside the system) from the severance computed. When the decision is `NO`, or `SI` and what was paid exceeds the computed severance, the net is negative. What should the draft do?
- **Options.** (a) Show the negative net, reduce the total by it and flag the draft for the labour reviewer, as built. (b) Clamp the net at 0 (the excess paid is lost sight of; the total ignores it). (c) Refuse the draft (`PRL_SETTLEMENT_INVALID`) until the figures are corrected.
- **Provisional, as built.** (a): nothing is clamped or refused; `needsReview` is set and the printed draft says it needs the reviewer's review (HR-5, 2026-12-19; V338:Q7, conflict #41).
- **Blocks / if answered otherwise.** The computation's severance line and UC-PRL-036's flows; (b) or (c) is a small change plus a test.
- **Links.** BR-PRL-082, BR-PRL-013, conflict #41; UC-PRL-036; `docs/decisions/lists/v338/T-PRL-HR.md` "HR-5".

### The six unverified labour-law points
- **Question.** The labour lawyer verifies (`docs/domain/guatemala.md` "Pending", Labour): (1) whether art. 124(c) of the Código de Trabajo and AG 346-1960 cover private security agencies' guards (overtime); (2) the statutory hourly and daily divisors, and the weekly day-work limit (44 or 45 hours); (3) Bono 14 under IGSS, Decreto 78-89, and AG 417-2013; (4) IGSS: the 2026 minimum base, who is exempt from IVS, Resolución 08-SGF/2026; (5) IRTRA's scope, INTECAP's 1 %, and the work centre that sets a guard's minimum wage at a client's site; (6) the SAT form numbers for the income certificate, the declaration's deadline and Mintrab's contract-registration deadline.
- **Provisional, as built.** Conflicts #9, #10 and #11 (decided 2026-12-02) give guards art. 124(c), overtime past 12 hours a day, and 200 % on holidays; the rest is the rules' Draft text.
- **Blocks / if answered otherwise.** Rule revisions and dated parameters.
- **Links.** `guatemala.md` lines 105 to 112, BR-PRL.md, BR-TAX.

## The client

### V344: surcharges by debit note, and sales by the association
- **Question.** (1) Does ASTRA charge customers surcharges (administrative service, account handling, late payment) by debit note, and to which income account? (2) Does the association issue sale invoices?
- **Options.** (1) Yes: a reason `RECARGO` with a configured account / no. (2) Yes: its sales roles and notes / no.
- **Provisional, as built.** Neither: a debit note is for an error or an adjustment, and the association sells nothing.
- **Blocks / if answered otherwise.** BR-SAL-041, UC-SAL-037; ADR-0030 and the association's roles.
- **Links.** Review V344 R-83, R-92.

### N-8: a real authorised third party
- **Question.** Does ASTRA have a real case of a person authorised by a supplier to collect its cheques? Without one, the master (UC-SUP-024..031, subject `THIRD_PARTY`, series `TE`) is not built.
- **Options.** (a) a real case: build G-17 and G-18 with our controls (cheque only, the master approved by another person, the payment keeps its approval, the fingerprint gains the party); (b) none: drop them.
- **Provisional, as built.** Designed, unbuilt; one of the four exceptions to V231 parity.
- **Blocks / if answered otherwise.** G-17 and G-18; ADR-0017 amendment 9.
- **Links.** B-019, BR-SUP-021, ADR-0017 amendment 9, `answers-2026-12-08.md` N-8.

### G-51: INFILE contract and credentials (a-11, c-57)
- **Question.** Answered on the page: a-11 a (2026-12-02), INFILE is the certifier, and c-57 a (2026-12-07), a simulator until ASTRA supplies the test environment; still provisional because the contract and credentials are the client's. ASTRA's INFILE contract, its test environment and credentials, and the contingency, rejection and cancellation policy; the DTE issuer data of each establishment.
- **Provisional, as built.** The simulated certifier; the real switch fails closed; the code range 1 to 999 and the profile fields are Draft until checked against INFILE's specification.
- **Blocks / if answered otherwise.** The connector (23e), BR-INT-002, the verification of the Draft parameters.
- **Links.** B-019, ADR-0018 amendment 3, BR-INT-013, UseCase-INT.md.

### ORG: the company's establishments and profile fields
- **Question.** ASTRA's establishments registered with SAT (the demo's establishments 1 and 2 are synthetic), and whether the profile's fields (legal name, trade name, NIT, fiscal address, DTE email) and an establishment's fields are complete.
- **Provisional, as built.** The list's assumptions, `db/seeds/130_demo_company_profiles.sql`.
- **Blocks / if answered otherwise.** Data; confirm with the CFO.
- **Links.** UseCase-ORG.md, BR-ORG-002, BR-ORG-003.

### d-06: how the guards record attendance
- **Question.** How do guards record attendance today, and what is the file's layout?
- **Options.** The card's recommendation is a: the attendance app exports a file, imported each quincena.
- **Provisional, as built.** A file import (BR-PRL-022); the three simulated apps and "Validar integración" are not ported.
- **Blocks / if answered otherwise.** BR-PRL-022 and slice 20c's reader.
- **Links.** BR-PRL-022, UseCase-PRL.md, `20-21-v231.md`.

### c-124: the bank's file layout for the payroll payment
- **Question.** Which bank and which file layout does ASTRA's payroll payment use? The user chose a bank file with a printed payslip to sign (c-124 b).
- **Provisional, as built.** A bank file and one bank movement for the total; no cheque per employee.
- **Blocks / if answered otherwise.** The file's format only.
- **Links.** BR-PRL (run payment), `20-21-v231.md`.

### d-05: are the manuals' acceptance tests the client's acceptance list
- **Question.** "¿Las pruebas de aceptación de los manuales son la lista de aceptación del cliente?" Blank on the page. The manuals carry tests T01-T14 (payments and receipts), IN-01 to IN-14 (inventory), CO-01 to CO-10 and IM-01 to IM-06 (purchases and imports) and 01-18 (finance), mostly PROPUESTA; our use cases' tests are named TC-xxx and do not coincide.
- **Options.** (a) yes, they are the acceptance list (cross-checked with our test cases); (b) a guide, adjusted as each module is built, reviewed with the client at each delivery; (c) no, the client defines its own list.
- **Provisional, as built.** c-59 a (the user, 2026-12-07): the manuals' tests are a cross-check against each increment's test cases.
- **Blocks / if answered otherwise.** Nothing in the code.
- **Links.** Register d-05, `docs/reviews/2026-12-01-prototype-v136-and-manuals.md` 4i.

### B-004: a real "DTE recibidos" export
- **Question.** A real SAT "DTE recibidos" export, redacted, to confirm the column names.
- **Provisional, as built.** Assumed aliases in `DTE_HEADER_ALIASES` (`web/projects/areas/integrations/src/dte-csv.ts`).
- **Blocks / if answered otherwise.** Only the alias table changes.
- **Links.** B-004, UseCase-INT.md.

### The association: UNICO interest, the treasurer's view of accounts, who posts and voids, and the loan wording (ADR-0030, provisional)
- **Question.** (1) After an extra payment on a `UNICO` loan (one payment at maturity, simple interest on days over a base), the revised plan's interest is simple interest on the remaining balance over the full term; V338 gives no rule for it (T-ASOC S5 stage 1, "my choice, to confirm"). Is that right? (2) `TESORERIA` holds `association_member.bank_read`, so the treasurer sees a member's whole account number to make a transfer; without it the number is masked to its last four characters. Should the treasurer see it whole? (3) Who posts and who voids the association's movements (`association_entry.post` and `.void`: `CONTADOR` and `ADMIN`; `.read`: `CONTADOR`, `AUDITOR`, `ADMIN`; no bar between a movement's recorder and its poster or voider, a voider always another person)? The same question for the other documents' holders (lots, payments, exceptions: `ASO_OPERACIONES`, `TESORERIA`, `ASO_GERENCIA`, `ASO_JUNTA`, `CONTADOR`). (4) ADR-0030's client questions: which employer feeds the payroll deductions (only the third company, by Excel, or also ASTRA's association fee on 211020301), the savings yield rate, the rate of the Q100,000.01 to 101,000.00 band, the Gerencia limit, and the contract and pagaré wording, which V338 marks "pendiente de revisión legal" (the print data carries `TEST_MODEL_PENDING_LEGAL_REVIEW`).
- **Options.** (1) a: as built; b: another rule the client names. (2) a: whole for `TESORERIA`, as built; b: masked for the treasurer too. (3) as built, or other holders the client names. No recommendation recorded.
- **Provisional, as built.** (1) a. (2) a (S4 stage 3, 2026-12-20). (3) As in `PERMISSIONS.md`, every holder marked provisional. (4) The values the seed holds, the wording V338's.
- **Blocks / if answered otherwise.** `Amortisation.remaining` (1); the profile grants of `association_member.bank_read` (2) and of `association_entry.*`, `association_lot.*`, `association_payment.*`, `association_exception.*` (3); the print texts and the settings rows (4).
- **Links.** ADR-0030 "Questions for `docs/decisions/pending.md`", BR-ASO-022, BR-ASO-029, BR-ASO-033; `docs/decisions/lists/v338/T-ASOC.md` "Taken provisionally" and the S4 and S5 build logs.

## Review queues

Counts, not rule text. They are heuristics over the rule files (a rule's own "Enforced by" and "Last reviewed" cells), re-run any time with the script below; confirming a rule is the user's or the reviewer's call and none of these queues confirms anything.

```
python3 -I - <<'EOF'
import re, glob, collections
R = {}
for f in sorted(glob.glob('backend/rules/BR-*.md')):
    mod, cur = f.split('/')[-1][3:-3], None
    for l in open(f):
        m = re.match(r'^### (BR-[A-Z]+-\d+)', l)
        if m: cur = m.group(1); R[cur] = {'mod': mod}; continue
        m = re.match(r'^\| (Status|Enforced by|Last reviewed) \| (.*)\|\s*$', l)
        if cur and m: R[cur][m.group(1)] = m.group(2)
D = {k: v for k, v in R.items() if v.get('Status', '').startswith('Draft')}
pat = re.compile(r'TC-\d|\btests?\b|trigger|_guard|_ck\b|constraint|database|`[a-z_]+_(?:uq|agrees|check)`', re.I)
no = lambda v: v['Enforced by'].strip().lower().startswith(('none', 'nothing'))
c = collections.Counter(v['mod'] for v in D.values() if not no(v) and pat.search(v['Enforced by']))
print('queue 1:', sum(c.values()), dict(sorted(c.items())))
print('queue 2:', [k for k, v in D.items() if no(v)])
print('queue 3:', sorted(k for k, v in D.items() if (d := re.findall(r'\d{4}-\d{2}-\d{2}', v.get('Last reviewed', ''))) and max(d) < '2026-11-12'))
EOF
```

### 1. Draft rules already enforced by tests or database guards
378 rules are Draft of 434 (48 Confirmed, 8 Superseded). Of the Draft ones, 215 name a test (`TC-`) or a database guard, trigger or constraint in "Enforced by", per module: PAY 36, SAL 27, PUR 18, AST 15, INV 15, TRE 15, POS 14, JRN 12, BIL 9, CLI 9, SUP 7, TAX 6, INT 5, ORG 5, COA 4, REP 4, DIM 3, PRL 3, APR 2, AUTH 2, PER 2, FIN 1, NUM 1. Each is a candidate for the user's confirmation as built; for a rule with a provisional account or a pending reviewer, the item above comes first.

### 2. Draft rules with no use case
14 Draft rules say "none" or "nothing" in "Enforced by": BR-AUD-003 (enforced by the database, no report), BR-COA-002, BR-COA-003, BR-INT-002 (waits for the INFILE contract), BR-INV-007, BR-INV-041 (held, conflict #17), BR-REP-001, BR-REP-003, BR-TAX-005, BR-TAX-007, BR-TAX-008, BR-TAX-010 (the special invoice is not designed), BR-TAX-013, BR-TAX-015. BR-SAL-039 and BR-SAL-042, named in the audit, are enforced (`SaleNoteService`, `sale_note_guard`) and are not in this queue.

### 3. Draft rules last reviewed before 2026-11-12
19 rules: BR-COA-002, BR-COA-003, BR-INT-002, BR-INV-007, BR-PRL-001, BR-PRL-003, BR-PRL-004, BR-PRL-006, BR-PRL-008, BR-PRL-009, BR-PRL-017, BR-REP-001, BR-REP-003, BR-TAX-005, BR-TAX-007, BR-TAX-008, BR-TAX-013, BR-TAX-014, BR-TAX-015 (all last reviewed 2026-11-09).

### 4. Conflicts awaiting the user's confirmation
Conflicts #6, #18, #19, #20, #21 and #22 (the user's item "Conflicts 6 and 18 to 22" above).
