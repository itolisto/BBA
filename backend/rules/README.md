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
| 1 | BR-COA-001 | BR-COA-002 | Prototype carries 4-digit legacy accounts and the official 9-digit V41 catalogue; the legacy map still drives some postings. | Mauricio / ASTRA accountant | 2026-11-03 |
| 2 | BR-APR-004 | BR-APR-005 | Prototype has two permission models: 4 legacy coarse roles (CAJERO, CONTADOR, GERENTE, AUDITOR) and the 8 fine-grained profiles of `PROFILES27`; both are still live in the file. | Mauricio | 2026-11-03 |

## Modules

| File | Rules |
|---|---|
| `BR-JRN.md` | Journal entries and periods |
| `BR-COA.md` | Chart of accounts |
| `BR-APR.md` | Approvals and segregation of duties |
| `BR-SUP.md` | Suppliers |
| `BR-PUR.md` | Purchasing |
| `BR-TAX.md` | Guatemalan taxes and contributions |
| `BR-NUM.md` | Document numbering |
