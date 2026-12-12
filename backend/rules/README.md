# Business rules registry

The single home of every business rule. One file per module, `BR-<module>.md`, using the same prefixes as `backend/usecase/` (`BR-JRN-001` pairs with `UC-JRN-*`). Ids are stable and never reused.

## Rule format

```markdown
### BR-XXX-NNN: Short title
| Field | Value |
|---|---|
| Statement | One testable sentence. |
| Source | Prototype line / client decision (who, date) / law or SAT reference |
| Status | Draft / Confirmed / Superseded by BR-… / Retired |
| Enforced by | UC-XXX-NNN (E2), … |
| Related / Conflicts | BR-… (note) |
| Last reviewed | YYYY-MM-DD |
```

## Statuses

- **Draft**: found in the prototype or proposed, not yet confirmed by the client or the user.
- **Confirmed**: agreed. Must be enforced by at least one use case.
- **Superseded by BR-…**: replaced; kept for history.
- **Retired**: no longer applies; kept for history.

## Keeping it current

1. Every time a use case, an endpoint, a prototype finding or a client conversation introduces a behavior, search this folder first (`grep -ri` on the key nouns: account, period, approval, supplier, amount thresholds).
2. Classify it: **new**, **duplicate** (point to the existing rule), **refines** (narrower case of an existing rule, link both), or **conflicts**.
3. New: add the rule (`add-business-rule` skill) and link it from the use cases that enforce it.
4. Conflict: add a row to *Open conflicts* below, mark both rules' `Related / Conflicts`, and ask the user. Never pick a winner silently. The decision turns the losing rule into `Superseded by` and updates the use cases that cited it.
5. Rules with `Draft` status and no review for 30 days are surfaced at the start of a use-case session.

## Open conflicts

| # | Rule A | Rule B | Why they clash | Decision needed from | Raised |
|---|---|---|---|---|---|
| 1 | BR-COA-001 | BR-COA-002 | Prototype carries 4-digit legacy accounts and the official 9-digit V41 catalogue; the legacy map still drives some postings. Since 2026-11-09 it also covered the ISR withholding account (2106 versus 2118), decided on 2026-12-02 (a-01 c: 211020204); it still covers code that still reads families 7, 8 and 9, which V41 does not have (BR-FIN-006). | Mauricio / ASTRA accountant | 2026-11-03 |
| 6 | BR-SAL-002 | BR-SAL-003 | Two credit-note flows for the same event with different steps, accounts and approvals; the partner flow annuls a sale with no approval. | Mauricio / ASTRA accountant | 2026-11-09 |
| 18 | BR-NUM-002 (Confirmed) | BR-SUP-023 | The employee record (slice 14b stage 4, gap G-15) numbers employees `EMP-YYYY-NNNNNN`, a type the user named in R-3 a (2026-12-08) but the rule's statement did not list (the 14-rest list's conflict 1, its EMP part; RAN, ANT, NCC, REG and GAS come with their own stages). **Decided under the user's standing decision of 2026-12-11** with the list's recommendation: BR-NUM-002's statement widened by EMP; no rule superseded. | Decided (standing decision of 2026-12-11, to report) | 2026-12-11 |
| 19 | BR-TRE-005 (Confirmed) | BR-POS-015 | Slice 14e (gap G-06; a-46 a) names 111020115 "Depósitos en tránsito" as the system role `CASH_IN_TRANSIT`, the debit of every cash deposit until its confirmation; BR-TRE-005's parenthesis gave that account as an allowed other side of a bank movement, which the role now closes through the rule's own role clause. **Decided under the user's standing decision of 2026-12-11** with the 14e list's recommendation: closed (a bank movement on transit would bypass the deposit's confirmation and count the cash twice); BR-TRE-005's parenthesis reworded to name no account, its rule unchanged; no rule superseded. | Decided (standing decision of 2026-12-11, to report) | 2026-12-11 |
| 20 | BR-SAL-005 (Confirmed) | BR-SAL-034 | Slice 14f stage 3 (gap G-39; a-63 a) invoices a sale that applies a customer's advance for its balance only, the advance's IVA having been charged on the advance's own invoice (BR-SAL-033); BR-SAL-005 split each line's net as "its amount less its share of the discount". **Decided under the user's standing decision of 2026-12-11** with the 14f list's recommendation: BR-SAL-005's net widened to "its amount less its share of the discount and its share of the advances applied"; its split, rounding and rate unchanged; no rule superseded. | Decided (standing decision of 2026-12-11, to report) | 2026-12-11 |
| 21 | BR-PRL-037 | BR-PER-008 | Slice 20d reads the close check's "for each frequency with active labour files" over the pay periods that exist: a month with no pay period holds nothing, and a labour file with no period of its month is not a check, or every month of a company that has not started its payroll in the system (the demo companies and their e2e specs) would be blocked. **Decided under the user's standing decision of 2026-12-11** with the recommendation: BR-PRL-037's statement kept, the check `PRL_PERIODS_UNPAID` counts the periods with files to pay that are not `VALIDADO` or have no approved ordinary run; to the reviewer to widen later. Also taken in 20d, none against a Confirmed rule: a part-period is paid by calendar days employed (a thirtieth of the month each, capped), the salary in force at the period's end applies to the whole period, holiday and rest-day hours are paid at 200 % (BR-PRL-007 read literally), and the ISR of the month's last period is the annual projection spread over the months left (BR-PRL-028). | Decided (standing decision of 2026-12-11, to report) | 2026-12-12 |
| 22 | BR-NUM-002 (Confirmed) | BR-PUR-015 | The import file (slice 16c, gap G-29) numbers its files `IMP-YYYY-NNNNNN` (the 16 list's Decision 1), a type the statement of BR-NUM-002 does not list. **Decided under the user's standing decision of 2026-12-11** with the list's recommendation: the type is added, six digits and by the file's date's year as the others; BR-NUM-002's Status records the widening, its rule unchanged; no rule superseded. The list's other two decisions (the close's entry as a `CO` entry of document `IMPORT_FILE`; the DUCA recorded being enough for the close) are slice 16d's and conflict with no rule. | Decided (standing decision of 2026-12-11, to report) | 2026-12-11 |
| 23 | BR-FIN-007 (Confirmed) | BR-FIN-015 | Slice 22 (gap G-02; c-20 c, c-130 a) closes a fiscal year with an entry that takes each result account to zero and puts the profit on the year result account: BR-FIN-007's "a year opens by computation" (the previous years' result computed from the result accounts, shown as one row) then double counts if the closing lines are read as operations. Decided under the standing decision of 2026-12-11 (the recommended option): the closing lines are kept apart (`closing`), the readers of a year's operations read the operations only, and the balance sheet, equity statement, the trial balance's balances, the ledger and the chart's balances add the closing, so the earlier years' result is the year result account's balance once the year is closed and the computed row only for a year not yet closed; the trial balance gains the columns "Cierre". The figures are the same before and after; BR-FIN-007's computation stands for a year with no closing |
| 24 | BR-JRN-011 (Confirmed) | BR-JRN-020 | An inactive account or dimension value refuses a manual line (BR-JRN-011), and T1-inact lets a result account go inactive at any balance, but the closing entry must still close it. Decided under the standing decision of 2026-12-11 (the recommended option): the closing's lines are exempt from the active-account, active-dimension and required-dimension checks, as a reversal's and a payment's copied lines are (BR-JRN-015, BR-JRN-016), because they copy balances; the exemption is the database's (`closing` in `journal_entry_line_account_guard`) and the application's (`DocumentType.copiesAllLines`) |
| 25 | BR-NUM-002 (Confirmed) | BR-PAY-049 | Slice 14d-1 (gap G-22) numbers a supplier's credit note `NCC-YYYY-NNNNNN`, a type V231 names ("NCC Nota de Crédito Compra") that the rule's list of types lacks; widened with NCC as the list 14-rest-v231 recommends (what GAS means is a later stage's). **Decided under the user's standing decision of 2026-12-11**. | Decided (standing decision of 2026-12-11, to report) | 2026-12-11 |
| 26 | BR-INV-001 (Confirmed) | BR-PAY-049 | Slice 14d-1 (c-107 b): a return to the supplier leaves the stock "al costo con que entraron", the cost of the purchase it returns, while BR-INV-001 values every outflow at the moving average. **Decided under the user's standing decision of 2026-12-11** with the list's recommendation: refined as BR-INV-012 refines it for the purchase void (the outflow takes the value its purchase put in); the average is unchanged for every other outflow; refused when the stock's value is below the return's or when the return would empty the stock and leave value (to the accountant). | Decided (standing decision of 2026-12-11, to report) | 2026-12-11 |
| 27 | BR-COA-007 | BR-PAY-049 | Slice 14d-1 puts the role `SUPPLIER_DEBIT_BALANCES` (what a credit note leaves owed by the supplier) on a new company account 112040112 "Saldos a favor con proveedores (provisional)", not on V41's 112040101 the list names, which the seeds and the prototype use for other things; no rule is contradicted, the choice is provisional until the accountant answers. **Decided under the user's standing decision of 2026-12-11**. | Decided (standing decision of 2026-12-11, to report) | 2026-12-11 |
| 28 | BR-NUM-002 (Confirmed) | BR-SAL-036 | Slice 15c (gap G-41; c-69 c) numbers a customer's regularisation note `NRC-YYYY-NNNNNN`, a type the rule's statement did not list (checked free against its list, the entry types and the series of the lists in `v231-parity/lists/`). **Decided under the user's standing decision of 2026-12-11** with the list's recommendation: BR-NUM-002's statement widened by NRC, as it was by MAF, PSA and RF; no rule superseded. | Decided (standing decision of 2026-12-11, to report) | 2026-12-11 |

Conflict #2 was decided on 2026-11-04 (BR-APR-005 wins). Widenings of a Confirmed rule taken under the user's standing decision of 2026-12-11 ("for the remaining V231 work, go with the recommended option"), each recorded in the rule's Status: BR-NUM-002 gains IMP (slice 16c, 2026-12-11; conflict #22), RF (slice 15b, 2026-12-11), and ANT and RAN (slice 14c-1, 2026-12-11; the 14-rest list's conflict 1, its ANT and RAN part); BR-TRE-005 closes the accounts of the tax roles a payment to SAT debits to a bank movement's other side (slice 14h, 2026-12-11; the user's N-9 b1 of 2026-12-08, the 14-rest list's conflict 2, its tax half: the petty-cash fund's half comes with slice 14c-3); with the text of slices 20 and 21 (2026-12-11, the 20-21 list's conflicts): BR-NUM-002 gains NOM, PCS and FM (conflict 1, the entry type PL joining BR-NUM-001, Draft); BR-PRL-010 (conflict 2) stands for scheduled shifts and BR-PRL-002 (conflict 2b) for its base, relief hours paid at the ordinary rate within 12 hours a day (c-122 b) through BR-PRL-012 as revised, BR-PRL-024 and BR-PRL-027 (relief pay in the IGSS, INTECAP and IRTRA base), neither statement edited; BR-TRE-005's effect widens to the accounts of the sixteen payroll roles of BR-COA-007 (conflict 3), its statement unchanged. Not conflicts, recorded with them: BR-PRL-014 against V231's instalments (R-19 a decided ours), BR-APR-002 (Confirmed) to which the validator bar adds, and BR-SAL-005 (Confirmed) winning over V231's batch IVA formula. Slice 14b-5 (2026-12-11; the 14-rest list's conflict 3, decided under the standing decision of 2026-12-11): BR-SUP-001 is widened with the supplier's `bank_code` among the bank details whose change restarts the approval (BR-PAY-042); the one-time backfill of the code from the bank's name, written by the migration with the guards off by name, is exempt from it, a person confirming each supplier's bank afterwards being the control. Conflict #17 (BR-INV-015 against BR-INV-041, N-20) was decided on 2026-12-10: BR-INV-015 stands and the 15 gift certificates and vouchers of V231 are held out of every import and seed until their redemption and its IVA are designed with the accountant; BR-INV-041 stays Draft, held. Conflict #5 was decided on 2026-11-20: only a change of NIT, bank account or credit terms restarts a supplier's approval (BR-SUP-001 wins, BR-SUP-004 superseded). Conflict #8 was decided on 2026-11-18: a period closes in one action with `period.close` now, and when UC-APR exists a tenant can require the PERIOD approval plan (BR-PER-002, BR-APR-001). Conflict #7 was decided on 2026-11-24 (question c-02 answered (a)): receivables are aged from each sale's due date, the sale date plus the customer's credit days (BR-SAL-004 wins, BR-CLI-006 superseded; written with the design of increment 7b-1). Conflicts #3, #4, #9, #10 and #11 were decided on 2026-12-02 from the answers on the question page, reviewed by the accountant and the labour reviewer (review `docs/reviews/2026-12-01-prototype-v136-and-manuals.md`, 4i): #3, a note is refused after the window (a-02 a: BR-TAX-003 wins, BR-TAX-007 stays as the law's IVA effect); #4, contract rates include IVA and IVA is rounded per line (a-03 a, a-04 a: BR-SAL-005 wins, BR-BIL-002 superseded); #9, the incentive bonus is outside the IGSS base (b-02 b: BR-PRL-002 wins); #10, ASTRA's guards fall under art. 124(c), only the time past 12 hours a day is overtime (b-01 b: BR-PRL-010 wins); #11, hours on a holiday or rest day are paid at twice the hourly rate (b-03 b: BR-PRL-007 wins). Conflict #13 (BR-JRN-005 and BR-JRN-008 as revised with slice 12e against BR-TRE-011: a manual entry's reversal dated after it no longer cancels out on one date) was decided on 2026-12-07, relayed by the orchestrator, with option (a): a voided entry and its later reversal are book items of their own dates, the entry and its own reversal alone are one chain, and a match of a month before the reversal stays valid (BR-TRE-011, BR-TRE-012 and BR-TRE-013 revised, none superseded; built in slice 12e stage 1b). Conflicts #14 and #15, raised with slice 13b stage 1 (BR-JRN-019, a document's void dated today once its entry's month is closed), were decided by the user on 2026-12-08, relayed by the coordinator: #14 (against BR-TRE-011 and BR-TRE-013) with option (a), conflict #13's answer covering documents: a document matched in a closed reconciliation may be voided, its reversal dated today is an unmatched book item of the next reconciliation and the closed month keeps the match (BR-TRE-011 and BR-TRE-013 revised, none superseded; built in slice 13b stage 2); #15 (against BR-TRE-006, Confirmed): BR-JRN-019 wins, BR-TRE-006's statement revised by the user's decision to reverse a bank movement on its entry's date while that month is open, else today. Conflict #16 (BR-INV-010 against BR-INV-030: whether a stock adjustment's line freezes its product's kind, raised with slice 17-adj stage 2 as #14 on its track and renumbered #16 at its merge, 13b's #14 and #15 having landed first) was decided on 2026-12-08, relayed by the coordinator: freeze, an adjustment's line of any status fixes its product's kind as a transfer's does (BR-INV-010 and BR-INV-030 stand as built, none superseded). Conflict #12 was raised and withdrawn on 2026-11-09: the V41 catalogue has no accounts in families 7, 8 or 9 (364 accounts, families 1 to 6), so the equity statement's references to them are legacy drift covered by #1, not a second definition of the result.

## Modules

| File | Rules |
|---|---|
| `BR-JRN.md` | Journal entries |
| `BR-PER.md` | Accounting periods |
| `BR-COA.md` | Chart of accounts |
| `BR-FIN.md` | Financial statements |
| `BR-APR.md` | Approvals and segregation of duties |
| `BR-SUP.md` | Suppliers |
| `BR-PUR.md` | Purchasing |
| `BR-PAY.md` | Payables and ISR withholding on suppliers |
| `BR-CLI.md` | Customers and receivables |
| `BR-SAL.md` | Sales, invoicing and credit/debit notes |
| `BR-BIL.md` | Batch billing |
| `BR-POS.md` | Point of sale and cash sessions |
| `BR-TRE.md` | Treasury and cash flow |
| `BR-INV.md` | Inventory |
| `BR-AST.md` | Fixed assets |
| `BR-PRL.md` | Payroll (labour lawyer reviews) |
| `BR-INT.md` | Integrations: FEL, SAT import, Banguat |
| `BR-REP.md` | Books and reporting |
| `BR-AUD.md` | Audit log |
| `BR-DIM.md` | Dimensions |
| `BR-ORG.md` | Organisation |
| `BR-TAX.md` | Guatemalan taxes and contributions (statutory rates and amounts) |
| `BR-NUM.md` | Document numbering |
| `BR-AUTH.md` | Authentication and sessions |

## Law-sourced rules

A rule that cites a law tags each citation with host, copy date and status. The tags' meaning, the index of laws with their rules, reviewer and source URLs, and the list of facts still unverified live in `docs/domain/guatemala.md`. A law fact that could not be read is never turned into a rule.
