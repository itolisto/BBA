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
| 1 | BR-COA-001 | BR-COA-002 | Prototype carries 4-digit legacy accounts and the official 9-digit V41 catalogue; the legacy map still drives some postings. Since 2026-11-09 this also covers the ISR withholding account: 2106 (SAT payment, defaults) versus 2118 (fallback in the invoice posting, BR-PAY-004), and code that still reads families 7, 8 and 9, which V41 does not have (BR-FIN-006). | Mauricio / ASTRA accountant | 2026-11-03 |
| 3 | BR-TAX-003 | BR-TAX-007 | The prototype blocks issuing a note after 60 days; the law ties the two-month term to recording the note and keeping its IVA effect, and SAT allows issuing later. Block, warn, or make the days a tenant setting? | ASTRA accountant | 2026-11-09 |
| 4 | BR-SAL-005 | BR-BIL-002 | Sales back IVA out of an IVA-inclusive total; batch billing adds 12 % on top of the base. Are contract hourly rates IVA-exclusive, and where is rounding done (per line or per document)? | Mauricio / ASTRA accountant | 2026-11-09 |
| 5 | BR-SUP-001 | BR-SUP-004 | Approval restarts only on NIT, bank or credit changes, versus on any save of a supplier (the live prototype form). | Mauricio | 2026-11-09 |
| 6 | BR-SAL-002 | BR-SAL-003 | Two credit-note flows for the same event with different steps, accounts and approvals; the partner flow annuls a sale with no approval. | Mauricio / ASTRA accountant | 2026-11-09 |
| 7 | BR-CLI-006 | BR-SAL-004 | Receivables age from invoice date plus a fixed 30 days, while a credit sale is due on the customer's own credit days. | Mauricio | 2026-11-09 |
| 8 | BR-PER-002 | BR-APR-001 | Closing a period is one click with no confirmation, while the PERIOD approval plan requires capture, review and approval. | Mauricio (interim default in UC-PER-003: one click, `period.close`, critical audit event) | 2026-11-09 |
| 9 | BR-PRL-001 | BR-PRL-002 | The IGSS base in law includes bonuses unless their own law excludes them; the prototype excludes the incentive bonus (and has a second formula on the full salary). The bonus's own law was not found. | ASTRA labour lawyer | 2026-11-09 |
| 10 | BR-PRL-006 | BR-PRL-010 | Overtime is paid at least 1.5 times, but the prototype pays a 12-hour guard shift from the monthly salary with no overtime; art. 124(c) may exempt guard posts, which is unresolved for agency employees. | ASTRA labour lawyer | 2026-11-09 |
| 11 | BR-PRL-007 | BR-PRL-008 | The prototype pays "double" hours at 2 times; the law pays the holiday or rest day and, in addition, the time worked as overtime. | ASTRA labour lawyer | 2026-11-09 |

Conflict #2 was decided on 2026-11-04 (BR-APR-005 wins). Conflict #12 was raised and withdrawn on 2026-11-09: the V41 catalogue has no accounts in families 7, 8 or 9 (364 accounts, families 1 to 6), so the equity statement's references to them are legacy drift covered by #1, not a second definition of the result.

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
