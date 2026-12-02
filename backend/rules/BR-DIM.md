# BR-DIM: Dimensions

### BR-DIM-001: Dimension masters in use cannot be deleted
| Field | Value |
|---|---|
| Statement | A dimension master (region, branch, cost centre, business line, project) that has movements cannot be deleted, only inactivated; a region with branches pointing at it cannot be deleted either. |
| Source | Prototype `del35` L10273, button state `canDelete` L10257 (overrides L10073); message "No puede eliminarse porque ya tiene movimientos. Inactívelo para conservar trazabilidad." |
| Status | Draft |
| Enforced by | UC-DIM-001 (step 5: the usage, and delete offered only at none), UC-DIM-004 (E1, E2), UC-PUR-003 (a branch or cost centre a purchase order names cannot be deleted); database: the foreign keys of `journal_entry_line`, `branch` and `purchase_order` refuse the delete |
| Related / Conflicts | BR-DIM-002 (a value set as an account's default cannot be deleted either) |
| Last reviewed | 2026-11-20 |

### BR-DIM-002: Default dimensions on a line
| Field | Value |
|---|---|
| Statement | A posting account may name a default cost centre, business line and project; the entry screen prefills a new line on that account with the defaults that are active, and the user may change them. Nothing else gives a line a value: no value is guessed from the account's code and there is no fallback value. A value set as an account's default cannot be deleted while it is set. |
| Source | Prototype account rules `META41` L11378-11382 and the card's selects (L11687-11692), prefilled by `autoDims18` L8991. Revised with the user's approval of increment 2 (2026-11-20, "go with recommendation"; ADR-0015): the prototype's guess from the code's prefix (`inferCC` L2609) matches no V41 code (6101 and 6105 are 4-digit legacy prefixes, so every expense would land in administration), its two posting paths disagree on whether the account's default wins (L2846 against L3976), and its fallback business line `LN-CORP` is a code no screen creates. A line with no business line therefore has none, and the reports by dimension (increment 11) show an "unassigned" row. Answered on the Decisiones page: c-19 a (2026-12-02) |
| Status | Draft |
| Enforced by | UC-COA-004 (E9), UC-JRN-001 (step 1), UC-DIM-004 (E3); UC-PAY-003 (step 9, E12: a supplier invoice's entry lines carry the branch, cost centre, business line and project the invoice names and nothing else; an account that requires one the invoice lacks is refused by the ledger, never filled in); UC-PAY-009 (step 7: a supplier payment's debit lines carry those of the invoice's credit line, its bank line none); database: the defaults' foreign keys, and the check of BR-COA-004 on `account`; UC-SAL-003 (step 9: a sale's entry lines carry the branch, cost centre, business line and project the sale names and nothing else, increment 7b-1); UC-SAL-009 (step 9: no dimension is filled in on the receipt's lines; the credits copy their sales'), designed and built with increment 7b-2 (2026-11-25, backend and web); UC-POS-004 (step 6: a deposit's lines carry the session's branch and nothing else), UC-POS-005 (step 5: the close's lines carry the session's branch and the dimensions the close names), built with increment 7d (2026-11-26); UC-POS-007 (step 5: the confirmation's lines carry the session's branch and the count's dimensions), fix round 2026-11-26; UC-POS-010 (the lines carry the session's branch and the dimensions the correction names, none filled in), designed with increment 10a-2 (2026-11-27), backend and web built the same day (10a-2 stage 1); UC-REP-002 (the row "Sin asignar" for the lines with no value of the kind, none guessed: BR-REP-005; TC-REP-002-02), designed 2026-11-28 (slice 11a-1), backend built 2026-11-30 (slice 11a-1 stage 2); web 2026-11-30 ("Sin asignar" on screen, TC-REP-002-01) |
| Related / Conflicts | BR-COA-004 (the defaults, like the other settings, only on a posting account), BR-JRN-013 |
| Last reviewed | 2026-12-02 (answered on the Decisiones page, review 4i: Source; the answer covers only part of the statement, so it stays Draft); 2026-11-30 (fix round of slice 11a-1, parity D7: Enforced by, the web of stages 1 and 3); 2026-11-30 (slice 11a-1 stage 2 built: Enforced by); 2026-11-28 (slice 11a-1 designed: Enforced by); 2026-11-27 (10a-2 built and committed: Enforced by); 2026-11-26; 2026-11-25; 2026-11-24 |

### BR-DIM-003: Codes of dimension values
| Field | Value |
|---|---|
| Statement | A region's code has 2 digits, a branch's 4 beginning with its region's code, a cost centre's and a business line's 2, and a project's 3; a code is unique among the values of its kind in a company and never changes once created. |
| Source | Prototype `valid35` L10269 (branch `^\d{4}$`, project `^\d{3}$`, the others `^\d{2}$`), `create35` L10270 ("El código de sucursal debe iniciar con el código de su región.", "Ese código de región ya existe.", "Ese código de sucursal ya existe."); the prototype lets a code (and a branch's region) change while the value has no movement (`saveItem35` L10271) and never a region's code; here no code changes, so a code means the same thing in every report. Proposed with increment 2 and approved by the user (2026-11-20, "go with recommendation") |
| Status | Draft |
| Enforced by | UC-DIM-002 (E2, E3, E5), UC-DIM-003 (E3); database: a check per table, a unique `(tenant_id, code)` and a trigger that refuses a change of code |
| Related / Conflicts | BR-ORG-001 |
| Last reviewed | 2026-11-20 |
