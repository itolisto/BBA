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
| 14 | BR-JRN-019 | BR-TRE-011, BR-TRE-013 | BR-JRN-019 (slice 13b, c-75 a) dates a document's void today once its entry's month is closed. BR-TRE-011 says a document's void cancels out on one date (both left out of the book items), and BR-TRE-013 frees a void from a closed reconciliation only for a manual entry's later reversal (conflict #13). The database already reads any later pair as two book items of their own dates (`account_book_lines`, no origin filter) and its reconciled guard frees any later reversal; stage 1 asks the void holds with no date for a document, so a closed reconciliation still refuses it. Options: (a) extend conflict #13's answer to documents (a document's later pair are book items of their dates; a match of a month before the reversal stays; pass the reversal's date to the holds); (b) keep the refusal and reword BR-TRE-011 for the pair the database lists. Recommendation: (a). ADR-0023 amendment 1, point 5 | Mauricio | 2026-12-08 |
| 15 | BR-JRN-019 | BR-TRE-006 (Confirmed) | BR-TRE-006 says a bank movement's void reverses its entry on the entry's date and a closed period refuses it. BR-JRN-019 (the user's c-75 a, ADR-0023, accepted 2026-12-08) dates a document's void today once its entry's month is closed; slice 13b stage 1 builds it for every document, bank movements included (TC-TRE-008-03). Recommendation: BR-JRN-019 wins, BR-TRE-006's statement revised by the user to read "on the entry's date while its month is open, else today (BR-JRN-019)" | Mauricio | 2026-12-08 |

Conflict #2 was decided on 2026-11-04 (BR-APR-005 wins). Conflict #5 was decided on 2026-11-20: only a change of NIT, bank account or credit terms restarts a supplier's approval (BR-SUP-001 wins, BR-SUP-004 superseded). Conflict #8 was decided on 2026-11-18: a period closes in one action with `period.close` now, and when UC-APR exists a tenant can require the PERIOD approval plan (BR-PER-002, BR-APR-001). Conflict #7 was decided on 2026-11-24 (question c-02 answered (a)): receivables are aged from each sale's due date, the sale date plus the customer's credit days (BR-SAL-004 wins, BR-CLI-006 superseded; written with the design of increment 7b-1). Conflicts #3, #4, #9, #10 and #11 were decided on 2026-12-02 from the answers on the question page, reviewed by the accountant and the labour reviewer (review `docs/reviews/2026-12-01-prototype-v136-and-manuals.md`, 4i): #3, a note is refused after the window (a-02 a: BR-TAX-003 wins, BR-TAX-007 stays as the law's IVA effect); #4, contract rates include IVA and IVA is rounded per line (a-03 a, a-04 a: BR-SAL-005 wins, BR-BIL-002 superseded); #9, the incentive bonus is outside the IGSS base (b-02 b: BR-PRL-002 wins); #10, ASTRA's guards fall under art. 124(c), only the time past 12 hours a day is overtime (b-01 b: BR-PRL-010 wins); #11, hours on a holiday or rest day are paid at twice the hourly rate (b-03 b: BR-PRL-007 wins). Conflict #13 (BR-JRN-005 and BR-JRN-008 as revised with slice 12e against BR-TRE-011: a manual entry's reversal dated after it no longer cancels out on one date) was decided on 2026-12-07, relayed by the orchestrator, with option (a): a voided entry and its later reversal are book items of their own dates, the entry and its own reversal alone are one chain, and a match of a month before the reversal stays valid (BR-TRE-011, BR-TRE-012 and BR-TRE-013 revised, none superseded; built in slice 12e stage 1b). Conflict #12 was raised and withdrawn on 2026-11-09: the V41 catalogue has no accounts in families 7, 8 or 9 (364 accounts, families 1 to 6), so the equity statement's references to them are legacy drift covered by #1, not a second definition of the result.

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
