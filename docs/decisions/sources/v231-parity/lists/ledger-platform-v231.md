# Ledger, reporting, purchasing, imports and platform: use-case lists (draft, 2026-12-11)

These lists cover ten gaps of `v231-parity-plan.md`: G-01, G-02, G-03, G-04, G-26, G-31, G-50, G-51, G-52 and G-53. The reference is V231. The base brief is `v136-parity/LIST-BRIEF.md`, with the changes in `LIST-BRIEF-2026-12-11.md`.

Every point the user would have decided at this list is taken under the user's standing decision of 2026-12-11 ("go with the recommended option, to reach parity as soon as possible"), and is listed under "What the user decides" of its slice as already taken. Every point that waits on the accountant or the client is drafted on its recommendation, marked **provisional**, and listed under "Accountant flags".

Main is at release 0.200.9. Two tracks are in flight:
- `track/pos-15b` (stages 4-6): it restates `system_account_role_ck` and, at stage 5, `journal_entry_document_ck`;
- `track/fx-16a`, the exchange rates: its worktree is still at main `b627fe35`, so the design of `exchange_rate` below is 16-v231's (`lists/16-v231.md:51-55`), not code.

V231 lookups were made by the prototype scout (line numbers are V231's, last definition).

## Across the slices

### Ids taken

Every range was checked by grep of `backend/`, `docs/` and `~/.claude/plans/`. None collides.

| Prefix | Taken | Slice | Spare |
|---|---|---|---|
| UC-COA | 008, 009 | T1-inact | 010..012 |
| BR-COA | 009 | T1-inact | 010..012 |
| UC-PER | 010, 011, 012 | 22 | (highest built is 009) |
| BR-PER | 012, 013 | 22 | 014, 015 (highest built is 010; 011 left unused, as the prompt asked "above") |
| UC-JRN | 005, 006, 007 | 22 | 008 |
| BR-JRN | 020, 021, 022 | 22 | 023 |
| UC-FIN | none | 18g revises UC-FIN-003, 004, 006 and 010 | 013..016 (013/014 are also 18e's spares) |
| BR-FIN | 015, 016, 017 | 22 (015), 18g (016, 017) | 018 |
| UC-PUR | 030 | 12h | |
| UC-PUR | 031 | 16e | 032..035 |
| BR-PUR | 023 | 12h | |
| BR-PUR | 024 | 16e | 025, 026 |
| UC-INT | 015, 016 | 23c | |
| UC-INT | 017 | 16e (Banguat fetch) | 018..020 |
| BR-INT | 011 | 23c | |
| BR-INT | 012 | 16e | |
| BR-INT | 013 | 23e | 014, 015 |
| UC-AUTH | 016, 017, 018, 019 | 23b | 020 |
| BR-AUTH | 012, 013 | 23b | 014, 015 |
| UC-ORG | 005..008 | 23d | 009, 010 |
| BR-ORG | 004, 005 | 23d | 006..008 |
| UC-REP | none | 22 and 23d revise UC-REP-004 | 028..030 |

Notes on the ids:
- UC-AUTH-016 was T2's and left unused by 12d (`v136-parity/lists/12d.md:32`). The `UC-AUTH-016..019` hits under `~/.claude/plans/i-want-to-review-frolicking-locket/` are another project's JSON (sessions, linked providers), not BBA's.
- 23-split had reserved UC-INT-007 and BR-INT-008 for the integrations centre. Neither appears in any use case or rule of the repo (only in plans), so they stay unused. This list takes UC-INT-015 and BR-INT-011 from its given range; the orchestrator may swap them back.

### Serial order and the whole constraints each stage restates

**Ledger core, one track at a time** (the parallel-tracks rule):
1. **T1-inact**, first (G-01). It restates no whole constraint. It adds the account's inactivation guard and an `account` column grant.
2. **22** (G-02), after T1-inact. It also comes after 15b stage 5 and after 16c/16d if they merge first; whichever merges later restates from main. It restates whole:
   - `journal_entry_type_check` (+`CI`);
   - `journal_entry_origin_check` (+`LEDGER`);
   - `journal_entry_origin_type_ck` (+`LEDGER`/`CI`);
   - `journal_entry_document_ck` (+`YEAR_CLOSE`);
   - `system_account_role_ck` (+`YEAR_RESULT`);
   - `approval_round_subject_type_ck` and `approval_round_step_count_ck` (+`YEAR_CLOSE`).

   It also changes three functions:
   - the stored-balance trigger `account_period_balance_add`, with the drift check `account_period_balance_drift`;
   - the journal line guard;
   - the reversal mirror check.

**Reporting reads, any time:** 18g (G-03, G-04). If 18g merges first, 22 adapts 18g's new line readers. If 22 merges first, 18g's readers exclude the closing lines from the start.

**Purchasing:**
- 12h (G-26) any time: no migration.
- 16e (G-31) after 16d. The late-cost part restates:
  - the stock constraints `stock_movement_kind_ck`, `stock_movement_kind_direction_ck`, `stock_movement_document_type_ck` and `stock_movement_document_kind_ck`;
  - the costing trigger `stock_movement_apply`;
  - the supplier invoice's agreement with its entry.

  The Banguat fetch only needs 16a.

**Platform:**
- 23b (G-52) runs alone on `auth`, and not beside any other `auth` change.
- 23c (G-50) runs after 16a and adds the module edge `integrations -> treasury`.
- 23d (G-53) runs last, so that every table it exports has settled.
- 23e (G-51): only its credential-free part is buildable.

**ADR numbers:**
- New ADRs:
  - **ADR-0026**, the job runner and the export parts (23d);
  - **ADR-0027**, the exchange-rate source (16e).

  These are the next free numbers at writing (the last is 0025), assigned in build order.
- Amendments:
  - ADR-0017's next free amendment (12 or later; 16's `IMPORT_CLOSE` and 14c-2's settlement also claim one): `YEAR_CLOSE`;
  - ADR-0023 amendment 4 (the closing entry's date);
  - ADR-0016 amendment 6 (a ledger-owned document);
  - ADR-0018 amendment 3 (the issuer on the DTE);
  - ADR-0019 amendment 2 (a file written by the server).

---

# Slice T1-inact: account inactivation (G-01)

**What it delivers.** An administrator inactivates a posting account, or a grouping account whose descendants are all inactive, and reactivates it, under these rules:
- A balance-sheet account (families 1 to 3) needs a zero balance counted over every dated line, later dates included.
- A result account (families 4 to 6) may be inactivated at any time (c-109 c, user 2026-12-07).
- The account is never deleted or re-coded, and its stored balances are never touched.
- The reports tag it "Inactiva" (`18-split.md:11-24`).

Today only the seeds set `INACTIVE` (`UseCase-COA.md:11,15`).

The holds come from the card's recommendation (`drafts/D-reports-admin.json`, "inactivar una cuenta"). An account is not inactivated while any of these names it:
- a system role;
- an item or a catalogue node (account or branch sales account);
- a bank account;
- a supplier's or customer's own account;
- an asset class.

**Provisional:** none.

### Entities (owner `ledger`)

**`account`.** The application gains `UPDATE (status, updated_at, updated_by, version)`. Today it holds only the defaults' and `partner_kind`'s columns (`V20261120170200`, `V20261207150000`).

New guard `account_status_guard`, `BEFORE UPDATE OF status`. It refuses:
- an inactivation of a family 1 to 3 posting account whose summed stored balance (`account_period_balance`, every period, the lifetime net) is not zero;
- a group with an active child;
- a reactivation under an inactive parent.

The existing `account_system_role_guard` already keeps a role's account active (BR-COA-007).

**Lock order.**
1. The account `FOR NO KEY UPDATE`. This conflicts with the `FOR SHARE` that `Postings` and UC-JRN-001 take on accounts.
2. The holds, asked through a **new interface of its own, `ledger.api.AccountInactivationHolds`** (`holder(accountId): String?`). It is implemented by:
   - `treasury`: bank accounts;
   - `inventory`: items, nodes and their branch sales accounts, as `ControlledAccounts` reads them;
   - `partners`: a supplier's or customer's own accounts;
   - `assets`: the asset class accounts.

   `AccountHolds` is **not** reused (`ledger/api/AccountHolds.kt:5-28`): it answers "may a system role name this account" and is asked by UC-COA-007 and by the DTE analysis's `heldAmong`. A supplier's own payables account may legitimately be the `SUPPLIERS` role's (BR-SUP-010), so implementing `AccountHolds` in `partners` would start refusing it there.
3. The balance.

**Reports.** Every row that names an account gains `accountStatus`:
- UC-FIN-001, 003, 004, 005, 010;
- UC-COA-002 and 003 already show it ("Baja"; the label becomes "Inactiva").

### Use cases

| UC | Title | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-COA-008 (new) | Inactivate an account, with a reason (1 to 500) | `POST /api/v1/accounts/{id}/deactivate` (`If-Match`) | `account.update` | BR-COA-009, BR-COA-007, BR-JRN-011 |
| UC-COA-009 (new) | Reactivate an account | `POST /api/v1/accounts/{id}/reactivate` (`If-Match`) | `account.update` | BR-COA-009, BR-COA-006 |
| UC-COA-002, UC-COA-003 (rev.) | "Inactiva" and the reason; the card's buttons "Inactivar" and "Reactivar" | as built | as built | BR-COA-009 |
| UC-FIN-001, 003, 004, 005, 010 (rev.) | `accountStatus` on each account row; the web tags "Inactiva" | as built | `report.read` | BR-COA-009, BR-FIN-002 |
| UC-REP-013 (unchanged) | Already refuses a new budget line on an inactive account (`INACTIVE`, `UseCase-REP.md:1867`) | | | |

**Codes:**
- `COA_ACCOUNT_HAS_BALANCE` 422 (`balance`, `side`);
- `COA_ACCOUNT_HELD` 409 (`holder`: `SYSTEM_ROLE`, `ITEM`, `ITEM_CLASS`, `BANK_ACCOUNT`, `SUPPLIER`, `CUSTOMER`, `ASSET_CLASS`, with the holder's code);
- `COA_GROUP_HAS_ACTIVE_CHILD` 409;
- `COA_ACCOUNT_STATUS_INVALID` 409 (already in that state);
- `COA_PARENT_INACTIVE` reused for a reactivation.

**Audit:** `account.deactivate` and `account.reactivate`, CRITICAL.

### Rules

- **BR-COA-009 (new), inactivating an account.** It is decided by c-109 c, user 2026-12-07, and the B4 adoption of 2026-12-01.
  - A posting account of families 1 to 3 is inactivated only when its balance over every dated line is zero. One of families 4 to 6 may be inactivated at any time.
  - A grouping account may be inactivated only when every descendant is inactive.
  - It is refused while a system role, an item, a catalogue node, a bank account, a supplier's or customer's own account or an asset class names it.
  - It is never deleted, re-coded or rebalanced. It stays in every report with its status.
  - It is reactivated under an active parent.
  - Both acts need a reason, are audited CRITICAL and are done with `account.update`.
- **BR-JRN-011 (Confirmed): unchanged.** The inactive account takes no new line. The BR-JRN-015/016 copies and reversals already pass it, so a result account inactivated with a balance can still receive a payment's or receipt's copied line. That is accepted and shown in its ledger, with the tag.
- **BR-COA-001 (Draft):** the "estatus A/B" field now changes by UC-COA-008/009 (Related).

### Design

**Web.** On the account's card (UC-COA-003), "Inactivar" and "Reactivar" open a reason dialog. Each refusal names its holder.

**Pickers.**
- The journal-entry form and the document forms already list active accounts.
- The ledger's account picker keeps inactive ones, tagged.

**Known edge, accepted.** A supplier invoice waiting for the authorisation of its differences (BR-PAY-021), with a line on a result account inactivated since, is refused at its authorisation by `JRN_ACCOUNT_INACTIVE`. The person reactivates the account or discards the invoice. The inactivation is not refused for it, because waiting invoices are not account holders today.

**Tests:**
- the balance counted with a line dated next month;
- a concurrent posting against an inactivation: one of them waits on the lock;
- each holder;
- a group with an active child;
- reactivation under an inactive parent;
- the guard broken in SQL.

### Stages

1. **Text and the codes** (glossary "inactivar cuenta" exists as "Baja"; relabel).
2. **Backend and its migration** (the grant and the guard). The partners and assets `AccountHolds` implementations. db-reviewer; **advisor** (ledger core).
3. **Web:** the card, the tags in the five reports, e2e.

### Touches the serial core

Ledger core: the `account` row and its guard, but no posting path. It runs first, alone. It changes no whole constraint.

### Conflicts

None. BR-JRN-011 (Confirmed) is applied, not changed.

### What the user decides (taken under the standing decision, 2026-12-11)

1. **`account.update`, not a new code.** It is ADMIN only, like the system accounts.
2. **The reason is required** (as 5-K a for customers).
3. **The holds list** above, including suppliers', customers' and asset classes' own accounts, through an interface of its own.
4. **A waiting invoice does not hold an account** (the known edge above).
5. **A grouping account may be inactivated** once all its descendants are, and a child is reactivated only under an active parent (c-109 speaks of accounts; the group rule is Claude's).

### V231 parity notes

V231's `toggle22` (V231 L17470) refuses any account with postings or children, with no family distinction, and its reports tag nothing. Its newest chart view (`openPlan41` L20388) shows no toggle. Ours follows c-109 c (a user decision), so this is a deliberate difference.

---

# Slice 22: the year-end closing entry CI (G-02)

**What it delivers.**
- A closing document per fiscal year, built by the system and never typed (c-20 c restricted by c-130 a).
- It is requested by one holder of `year_close.post` and approved by another (c-130 a, user 2026-12-07). The approval posts the CI entries dated 31 December in December's period.
- The CI takes each result account's balance for the year, by dimension, to zero, and the net to 311040101 «Ganancia del Ejercicio» (c-56 a, user 2026-12-07).
- It is made while December is open. A later adjustment voids the closing, is recorded, and the closing is generated again (c-131 a).
- The move from 311040101 to 311020101 «Resultados Acumulados» stays a manual entry when the assembly decides (c-56 a).

V231 has no year-end close (scout: "CI · Cierre" appears only in type lists, L10780, L11267; its balance check keeps "Resultado del ejercicio no trasladado al patrimonio", L20885). The CI is ours (A1, 2026-12-01).

**Provisional assumptions and unverified points.**
- Not verified: no role or catalogue node holds 311040101 (check the seeds), and how the line trigger copies the entry's fields (`closing`).
- **a-55** (the accountant's card, blank) is drafted on its recommendation a, which the user's c-56 a already chose: `drafts/F-provisional-values.json`, a-55.
- **a-60** (December stays open until 31 March, built in 13a) stays as built.
- The role `YEAR_RESULT` is Claude's name. Its account is V41's 311040101, named by c-56 a. No role or catalogue node holds it today (to verify at build against the seeds).

### Entities

**`year_close`** (new, owner `ledger`, package `ledger.per`). Columns:
- `id`, `tenant_id`;
- `fiscal_year` (unique among live ones: `PENDIENTE` or `CONTABILIZADO`);
- `status`: `PENDIENTE`, `RECHAZADO`, `CONTABILIZADO`, `ANULADO`;
- `requested_by`, `requested_at`, `round_id` (its `YEAR_CLOSE` round);
- `fingerprint`: the hash of the preview's lines, checked again at the approval, as 16's import close does;
- `decided_by`, `decided_at`, `reject_reason`;
- `void_reason`, `voided_by`, `voided_at`;
- the standard columns and `version`.

Guards:
- one live row per year;
- the requester never decides (BR-APR-002);
- the voider is neither the requester nor the approver (BR-APR-007 widened);
- every other column is frozen.

**`year_close_part`** (new). Columns: `year_close_id`, `part_no` (1..), `entry_id`, `line_count`. Each part is one CI entry: at most 499 result lines plus one line on `YEAR_RESULT`, balanced on its own.

The parts exist because `journal_entry_line.line_no` is checked `BETWEEN 1 AND 500` (`V20261117110300__jrn_journal_entry.sql:77`). Splitting by part keeps BR-JRN-010 and the one-live-entry-per-document key (`journal_entry_document_uq`) unchanged.

The parts are ordered by account code, then branch, cost centre, business line and project.

**`journal_entry`:**
- type `CI`, origin `LEDGER` (new: the ledger's own document; `MANUAL` cannot carry a document);
- document type `YEAR_CLOSE`, `document_id` = the part's id, purpose `MAIN`;
- `document_date` = 31 December, which satisfies `journal_entry_document_date_ck` (`document_date <= entry_date`) because the entry is dated the same day.

Whole restatements, each from main's latest text at the merge:
- `journal_entry_type_check` (live: `V20261209002100:…`, adds `CI`);
- `journal_entry_origin_check` (`V20261208170000`, adds `LEDGER`);
- `journal_entry_origin_type_ck` (`V20261209002500`, adds `(origin = 'LEDGER' AND type = 'CI')`);
- `journal_entry_document_ck` (`V20261210100300`, or 15b's stage 5 text if merged; adds `(origin = 'LEDGER' AND type = 'CI' AND document_type = 'YEAR_CLOSE' AND document_id IS NOT NULL AND document_purpose = 'MAIN')`).

**`journal_entry_line.closing`** (new, boolean). It is set by the line trigger from the entry, as `entry_date` and `period_id` are copied today (`V20261119100000`; how the copy is made is to be verified at build). It is true on **every** line of a CI, the `YEAR_RESULT` line included, and on every line of an `RV` whose `reversal_of` is a CI.

**`account_period_balance`** gains `closing_debit` and `closing_credit`.
- `account_period_balance_add` routes `closing` lines there.
- `account_period_balance_drift` (the weekly check) compares both pairs.

**One reading rule, for every reader:**
- **Result readers** read `debit`/`credit` only, so they leave the closing out. They are:
  - the income statement and its comparative;
  - the trial balance's period columns;
  - `FinData.balances` and `monthsOfYear` for families 4 to 6;
  - the budgets' actual, the boards, the matrix, UC-REP-002 and UC-REP-007.

  These readers are unchanged, because the existing columns keep meaning "the year's operations".
- **Every other reader** adds both pairs, for every family: 311040101's credit is a closing line, so a family 3 reader must add it. They are:
  - the balance sheet and its "resultado del ejercicio no trasladado";
  - the equity statement and BR-FIN-007's computed "Resultados de ejercicios anteriores";
  - the trial balance's opening and closing balances, which show the closing in their own "Cierre" column;
  - `ledger.api.AccountLines` (bank reconciliation reads);
  - the chart's balance (UC-COA-002/003);
  - the weekly balance check;
  - T1-inact's zero-balance guard.

  With these readers, a result account reads zero after the closing and 311040101 carries the year's result. Each listed reader gets a test that compares its answer before the closing, after it, and after its void.

**`system_account`:** role `YEAR_RESULT` (BR-COA-007; `system_account_role_ck` restated whole from main's latest, which is 15b's 21 roles if merged).

**`approval`:** subject `YEAR_CLOSE`, one step (`approval_round_subject_type_ck`, `approval_round_step_count_ck` restated from `V20261210100400`). Its plan `YearCloseApprovalPlans` is added to `ApprovalPlans` (UC-APR-001).

**`ledger.per` close check** `YEAR_CLOSE_MISSING`. It is BLOCKING for a person's close of a December whose year has result lines and no `CONTABILIZADO` closing (BR-PER-008 revised). The forced close of 1 April (a-60) records it in `pending_snapshot` as it records every blocking check.

### Use cases

| UC | Title | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-JRN-005 (new) | List a year's closings (live and past), with the preview of a new one: each account and dimension's year balance, the net, the parts | `GET /api/v1/year-closes?year=` | `period.read` with `report.read` (the preview shows balances) | BR-JRN-020, BR-FIN-015 |
| UC-JRN-007 (new) | Get one closing with its entries | `GET /api/v1/year-closes/{id}` | `period.read` with `report.read` | BR-JRN-020 |
| UC-PER-010 (new) | Request the closing of a year: the fingerprint is stored and a `YEAR_CLOSE` round opens | `POST /api/v1/year-closes` `{ year }` (`Idempotency-Key`) | `year_close.post` | BR-JRN-020, BR-PER-012, BR-APR-001 |
| UC-PER-011 (new) | Approve it: the preview is computed again and refused when the fingerprint changed; the parts are posted dated 31/12 | `POST /api/v1/year-closes/{id}/approve` (`If-Match`) | `year_close.post`, never the requester | BR-JRN-020, BR-PER-012, BR-APR-002 |
| UC-PER-012 (new) | Reject it with a reason (1 to 500) | `POST /api/v1/year-closes/{id}/reject` (`If-Match`) | `year_close.post`, never the requester | BR-APR-002 |
| UC-JRN-006 (new) | Void the closing: every part reversed, dated 31/12; refused while December is closed | `POST /api/v1/year-closes/{id}/void` (`If-Match`, reason 1 to 500) | `year_close.post`, neither its requester nor its approver | BR-JRN-020, BR-JRN-022, BR-APR-007 |
| UC-PER-001, UC-PER-006, UC-PER-003 (rev.) | December's row shows the closing's state; the new blocking check `YEAR_CLOSE_MISSING` | as built | as built | BR-PER-008, BR-PER-012 |
| UC-JRN-001, UC-JRN-004 and every module's posting (rev., text only) | A line dated in a year with a live closing on a result account is refused, `JRN_YEAR_CLOSED` | as built | as built | BR-JRN-021 |
| UC-FIN-001, 003, 004, 005, 006, 010; UC-REP-002, 007, 016, 018 (rev.) | The closing in the books and the statements (BR-FIN-015) | as built | as built | BR-FIN-007, BR-FIN-015 |
| UC-REP-004 (rev.) | "Por atender": "Cierre del ejercicio por aprobar" for holders of `year_close.post` but its requester | as built | | BR-APR-002 |
| UC-COA-006, UC-COA-007 (rev.) | The role `YEAR_RESULT` | as built | as built | BR-COA-007 |

**Codes:**
- `PER_YEAR_CLOSE_EXISTS` 409;
- `PER_YEAR_CLOSE_STATUS_INVALID` 409;
- `PER_YEAR_CLOSE_CHANGED` 409 (fingerprint);
- `PER_YEAR_CLOSE_NOTHING` 422 (no result line in the year);
- `PER_DECEMBER_CLOSED` 409 (December closed: reopen it first, BR-PER-009);
- `PER_YEAR_NOT_ENDED` 409 (requested before 31/12's business date);
- `PER_YEAR_CLOSE_CHECKS_FAILED` 409 (`failed`: December's blocking checks);
- `JRN_YEAR_CLOSED` 409 (`year`);
- `SYSTEM_ACCOUNT_MISSING` with `role` `YEAR_RESULT` (ledger's own code, e.g. `PER_SYSTEM_ACCOUNT_MISSING`);
- reused: `APR_SEGREGATION_OF_DUTIES`, `JRN_VOID_BY_AUTHOR`, `VERSION_CONFLICT`.

**Permission:** `year_close.post` (PER) to `CONTADOR`, `FIN_GER` and `ADMIN`.

**Audit:** `year_close.request`, `.approve`, `.reject`, `.void`, all CRITICAL.

### Rules

- **BR-JRN-020 (new), the year-end closing entry** (A1; c-20 c restricted by c-130 a; c-56 a; c-130 a; c-131 a; provisional on a-55).
  - Once a fiscal year's 31 December has passed and while its December is open, a holder of `year_close.post` requests the year's closing and another approves it.
  - The approval posts entries of class CI, origin `LEDGER`, dated 31 December. Their lines carry, for each result account (families 4 to 6) and each combination of branch, cost centre, business line and project with a non-zero balance for the year, that balance on the opposite side. The net goes to the `YEAR_RESULT` role's account.
  - There are at most 499 result lines per entry, each entry balanced by its own `YEAR_RESULT` line.
  - Nobody types a CI.
  - The lines are exempt from the active-account and active-dimension checks (BR-JRN-011, BR-JRN-013), as a reversal's are, because they copy balances.
  - A later adjustment needs the closing voided first. The void is by another person than its requester and its approver, reversed on 31 December while December is open, and never across a closed December (BR-JRN-022). The closing is then generated again.
- **BR-JRN-021 (new), a closed year takes no result line.** While a fiscal year has a live closing:
  - a line on an account of families 4 to 6 dated in that year is refused (`JRN_YEAR_CLOSED`), except the closing's own reversal;
  - lines on families 1 to 3 dated in December are not refused;
  - a late document dated in a closed month of that year already posts in the current month (BR-JRN-018), so it falls in the next year.

  It is enforced by the journal line guard (a lookup of `year_close` by the line's year, `CONTABILIZADO`) and by `Postings`.
- **BR-JRN-022 (new), the closing's date is strict.** This is an exception to BR-JRN-018 and BR-JRN-019 (both Draft), as ADR-0023 amendment 1 point 1 made for depreciation runs:
  - the CI is dated 31 December and refused when December is closed;
  - its void is refused across a closed December.
- **BR-PER-012 (new), December's close needs the closing.** A person's close of December is refused while its year has result lines and no live closing (check `YEAR_CLOSE_MISSING`, BLOCKING). The forced close records it (BR-PER-007). After that, the closing needs December reopened by request (BR-PER-009, its seven days).
- **BR-PER-013 (new), who closes a year.** One holder of `year_close.post` requests, another approves or rejects (one step), and a third person, or the requester's peer other than both, voids. The rule is stated with BR-APR-002 and BR-APR-007.
- **BR-FIN-015 (new), the closing in the reports.**
  - Every statement's answer is the same, to the cent, with or without a live closing.
  - Read without the closing lines: the income statement, the trial balance's period columns, the result by dimension, the monthly results, the budget against the actual, the boards and the matrix.
  - The trial balance shows the closing in a column of its own, "Cierre", between the period and the closing balance, so the period still balances (BR-FIN-003).
  - The balance sheet's "resultado del ejercicio no trasladado" and the equity's "Resultados de ejercicios anteriores" read the result accounts **with** the closing lines, so a transferred result is counted once, in 311040101.
  - The journal book and the general ledger show the CI like any entry.
  - The cash flow already leaves it out (BR-FIN-013: no cash line).
- **BR-FIN-007 (Confirmed): its statement is revised.** See Conflicts #18.
- **BR-NUM-001 (Draft):** CI is "kept for the closing entry (slice 22)" (`BR-NUM.md:8`); now origin `LEDGER`, numbered `CI-YYYY-NNNNNN` by the entry's year. No new series (BR-NUM-002 untouched).
- **BR-PER-008 (Draft):** the seventh check. **BR-COA-007 (Draft):** `YEAR_RESULT`. **BR-APR-001 (Draft):** `YEAR_CLOSE`. **BR-APR-007 (Draft):** widened to the closing's void (its requester and its approver).

### Design

**Preview.**
- `SELECT` the year's result lines from `journal_entry_line` by account and the four dimensions, `NOT closing`, live and voided both (they net, BR-FIN-001).
- Read under `REPEATABLE READ`; the fingerprint is the SHA-256 of the sorted rows.
- **Plan test:** the year's lines grouped. The volume is that of `UseCase-REP.md`'s result by dimension (55-71 ms a year). The approval holds December's period `FOR SHARE` (as `Postings` does), so no December posting lands between the check and the post.

**December's close checks first.** The request and the approval both refuse while any of December's **blocking** close checks fails, every one but `YEAR_CLOSE_MISSING` (`PeriodCloseChecks`, asked with `lock` at the approval; `PER_YEAR_CLOSE_CHECKS_FAILED` 409 with the failing codes). The checks are: sales pending certification or cancellation, cash closes in review, open sessions, the month's reconciliations, waiting invoices, the depreciation and the balance check.

Without them, three December postings that no person makes would meet `JRN_YEAR_CLOSED` after the closing:
- the system's void of a sale the certifier rejects;
- a cash close's confirmation;
- a waiting invoice's authorisation.

While the closing is live, any new December document is refused (BR-JRN-021); the person voids the closing first (c-131 a).

**Approval lock order.**
1. `year_close` `FOR NO KEY UPDATE`.
2. The round.
3. December's period `FOR SHARE`, checked `OPEN`, and its blocking checks with `lock`.
4. The preview again, and the fingerprint.
5. `SystemAccounts` (`YEAR_RESULT`).
6. The `CI` counter.
7. One `Postings`-internal post per part (the ledger posts its own document; ADR-0016 amendment 6 records a ledger-owned document type).
8. The rows.

**Void.**
1. `year_close`.
2. December `FOR SHARE`, `OPEN`.
3. `refuseVoidByAuthor` plus the approver check.
4. Each part's entry reversed dated 31/12 (`RV`, its lines `closing`).

The reversal mirror check (the void guard, `V20261117110300:162-172`) compares `line_no, account_id, debit, credit` and is unchanged.

**The journal line guard** gains BR-JRN-021's refusal and BR-JRN-020's exemption: the active and dimension checks skip `closing` lines, as they skip a reversal's.

**Reports.**
- The reading rule under "Entities" applies.
- The line readers add `AND NOT l.closing` where they read results: `FinData.monthLines`, `balancesBetween`'s cut months, `ResultsByDimension`, the matrix, the budget's actual, and 18g's new readers.
- The general ledger and the journal book show every line, the closing included.
- `IncomeSection` is untouched.
- TC per report: the same answer before and after a closing, and after its void.

**Web.**
- "Cierre del ejercicio" under Contabilidad > Períodos: the year's preview (accounts, dimensions, the net), "Solicitar cierre", "Aprobar" and "Rechazar" for the other holder, "Anular".
- December's row in "Períodos" shows the closing's state.

**Glossary:** cierre del ejercicio (year close), partida de cierre (closing entry), ganancia del ejercicio.

**Demo:** the story closes 2025 if the seeds open it (verify), otherwise none until 2027.

### Stages

1. **Text:**
   - the rules and the conflict (#18) to the orchestrator;
   - the use cases;
   - ADR-0016 amendment 6, ADR-0017's `YEAR_CLOSE` amendment, ADR-0023 amendment 4;
   - the glossary, ERROR_CODES, PERMISSIONS.

   **Advisor.**
2. **Ledger migration:**
   - the constraints listed above;
   - `closing` and the balance columns, the trigger and the drift check;
   - the line guard;
   - `year_close`, `year_close_part`, the role, the subject.

   UC-JRN-005, UC-JRN-007, UC-PER-010..012, UC-JRN-006, the close check. **db-reviewer and advisor.**
3. **Reports** (`reporting.fin`, `reporting.rep`): BR-FIN-015 everywhere, with the same-answer tests.
4. **Web and e2e**; the architecture document (section 3.6: the CI among the entries; the closing columns).

### Touches the serial core

**All of this slice touches the serial core:**
- posting: a new origin and document;
- the journal line guard;
- the stored balances;
- the period close: a new check;
- the approval engine: a new subject.

It runs alone among ledger-core tracks, after T1-inact. It restates the six whole constraints named above from main's latest. 15b stage 5 (`journal_entry_document_ck`, `system_account_role_ck`), 16c/16d (document types, roles, subjects) and 14h/14c (roles, subjects) restate the same ones, so whichever merges later restates from main.

### Conflicts (to be recorded in the Open conflicts table as decided under the standing decision)

Numbers: the next free conflict numbers at the build (#18 and #19 at writing; #17 is the last decided, `backend/rules/README.md`).

- **#18: BR-FIN-007 (Confirmed, user 2026-11-18) against BR-JRN-020 and BR-FIN-015.**
  - BR-FIN-007 says "No closing entry is posted at year end". Its own Related says a closing entry "must not change these reports' answers".
  - The CI keeps every total, but one equity row changes: 311040101 shows what was the computed "Resultados de ejercicios anteriores".
  - **Recommended resolution** (the user's c-56 a and c-130 a, with a-55 a provisional): revise BR-FIN-007 to "A year opens by computation, and a year-end closing entry (BR-JRN-020) may also transfer the result. Accounts of families 4, 5 and 6 open each fiscal year at zero; the result of earlier years appears once in equity, in the result account where a closing transferred it, else as 'Resultados de ejercicios anteriores'; every report's totals are the same with or without a closing (BR-FIN-015)."
- **#19: BR-JRN-011 (Confirmed) against BR-JRN-020's exemption.** CI lines may land on an account inactivated with a balance (G-01 lets a result account go so).
  - **Recommended:** a refinement in BR-JRN-011's Related, as BR-JRN-015 and BR-JRN-016 already refine it for copied lines. The statement is unchanged.

### What the user decides (taken under the standing decision, 2026-12-11)

1. **One code `year_close.post`** for request, decision and void, to CONTADOR, FIN_GER and ADMIN. The persons are kept apart by the engine and the guard (the 19b precedent). The card's alternative was "FIN_GER and ADMIN only".
2. **Parts of at most 500 lines**, not a wider line cap.
3. **`YEAR_CLOSE_MISSING` is BLOCKING** for a person's close of December. The forced close records it, and the closing then needs a reopening (c-131 a).
4. **The trial balance's "Cierre" column**, from the a-55 card's text.
5. **Lines by account and all four dimensions** (the card's "por dimensión"), not by account alone.
6. **The void needs a third holder** of `year_close.post`, neither the requester nor the approver (BR-APR-007 widened). Whoever posted it cannot undo it.
7. **December's blocking checks are cleared before the request and the approval**, so no system posting meets a closed year.

### Accountant flags

- **a-55** (the procedure).
- **a-60** (31 March).
- Whether 311040101 is the right account and when it moves to 311020101 (a manual entry).
- Whether the CI by dimension suits the auditor.

---

# Slice 18g: the books by dimension and the income statement's rows (G-03, G-04)

**What it delivers.**

The parity of `astra-v41-pdf-plan-logica` (V231 L20041). The scout read:
- `renderMayor41` (L20439): columns Fecha, Partida, Concepto, Sucursal (branch code · agency name), Línea de negocio, Debe, Haber, Saldo, with a "Saldo inicial" row;
- the filter bar (L20414): Región, Sucursal, Centro de costo and, on the income statement only, Línea de negocio;
- `report41('ER')` (L20445): sub-rows by level 1 to 6;
- `equityView` (L11827): filters by region, agency, branch, cost centre and business line.

The slice delivers four things:
- **(a)** the general ledger (UC-FIN-003, UC-FIN-010) shows each line's branch and business line, and filters by region, branch, cost centre and business line;
- **(b)** the income statement (UC-FIN-004) takes an optional business-line filter (and, the same reader, branch, region and cost centre);
- **(c)** the income statement's named sub-rows of P9 (goods and services income, the costs of products, of services and other, "Gastos de operación (612)" apart from other family-6 expenses);
- **(d)** the changes in equity (UC-FIN-006) by dimension.

**Provisional:**
- **11a-2-B** (the accountant's, `UseCase-REP.md:514`) and **P9** (`docs/reviews/2026-11-20-prototype-coverage.md:113`): drafted on the recommendation, marked provisional.
- The sub-row grouping is V231's `finance` and `resultRows` (L20785-20797, L20838-20852, last definitions, read for this list).
- Not verified: the scout inferred that V231 shows the Línea de negocio filter only in the income statement's mode. This list puts all four filters on every reader anyway.

### Entities

None.
- The ledger's dimension columns exist (`V20261120170200__jrn_line_dimensions`).
- A filtered statement reads `journal_entry_line` by dimension, as UC-REP-002 and the matrix do, not the stored balances.
- Index: none in advance. The plan test decides, against `UseCase-REP.md`'s volume (the result by dimension's year at 55-71 ms with no new index).

### Use cases (all revisions; no new id)

| UC | Change | Rules |
|---|---|---|
| UC-FIN-003, UC-FIN-010 (rev.) | Each line carries `branch` and `businessLine` (code and name; null shown "Sin asignar"). Optional filters `regionId`, `branchId`, `costCenterId` and `businessLineId`: with a filter, "Saldo anterior" and the running balance are those of the matching lines. The CSV gains the two columns | BR-FIN-016, BR-FIN-011, BR-DIM-002 |
| UC-FIN-004 (rev.) | Optional `regionId`, `branchId`, `costCenterId` and `businessLineId`. With any filter, the comparative is filtered alike. Each section's rows gain the named sub-rows of BR-FIN-017. A filtered answer says `filtered: true` and its totals equal UC-REP-002's row for that value | BR-FIN-004, BR-FIN-016, BR-FIN-017, BR-REP-005 |
| UC-FIN-006 (rev.) | The same four filters: the opening, the movements of family 3 and the period result read only the matching lines, and a note says equity accounts rarely carry a dimension | BR-FIN-006, BR-FIN-016 |

### Rules

- **BR-FIN-016 (new), a book or statement by dimension** (V231 L20414, L11827; the user's deferrals of 2026-11-28 and 2026-11-30 are overturned under the standing decision, see below).
  - A filter keeps the lines whose value is the one named. A region filter keeps the branches of that region (BR-ORG-001).
  - Opening balances under a filter are those of the matching lines (BR-FIN-007's year reset unchanged).
  - A line with no value never matches a filter and shows "Sin asignar" (BR-DIM-002).
  - Unfiltered answers are unchanged to the cent.
- **BR-FIN-017 (new, provisional P9), the income statement's named rows** (V231 `finance` L20785-20797, `resultRows` L20838-20852, last definitions). Inside each section of BR-FIN-004, rows that add up to the section:
  - **net sales:**
    - "Ventas de bienes y productos": the credits of 41101 plus the debits of 4110105;
    - "Ingresos por servicios y arrendamientos": the credits of 41102 plus the debits of 4110205;
    - "(-) Devoluciones y descuentos": 4110105 and 4110205;
  - **cost of sales:**
    - "Costos de productos": 51101;
    - "Costos de servicios y arrendamientos": 51102;
    - "Otros costos comerciales": the rest of family 5, shown only when not zero;
  - **expenses:**
    - "Gastos de operación (612)";
    - "Otros gastos clasificados en 6": family 6 less 612 and the financial lines already apart, 6130101 and 6130102, shown only when not zero.

  BR-FIN-004's section totals and `IncomeSection` are untouched, so budgets, boards and the matrix keep agreeing. The prefixes are V231's and wait for the accountant's P9.
- **BR-FIN-004 and BR-FIN-006 (Draft):** Enforced by. **BR-FIN-002:** unchanged.

### Design

**Readers.**
- `reporting.fin` gains a line reader by dimension for the year's months, reusing `balancesBetween`'s shape.
- Unfiltered requests keep the stored-balance path.
- Lines with `closing` (slice 22) are left out of the income statement as BR-FIN-015 says.

**Plan tests** (kept out of the suite, `-PvolumeTests`):
- the year's income statement for one business line;
- the year's general ledger of every account for one branch;
- the changes in equity for one region.

Measure; add an index only from the figures.

**Web.**
- The general-ledger pages gain the two columns and a filter bar (Región, Sucursal, Centro de costo, Línea de negocio) in V231's order.
- The income statement and the changes in equity gain the filter bar. The sub-rows are bold subtotals inside the sections.
- Print and CSV follow.

### Stages

1. Text (BR-FIN-016/017, UC-FIN revisions).
2. Backend and plan tests.
3. Web and e2e.

**No db-reviewer** unless an index is added.

### Touches the serial core

None. It is a read. It shares `FinData.kt` and `UseCase-FIN.md` with slice 22 (see the serial order).

### Conflicts

None. BR-FIN-004 and BR-FIN-006 are Draft; their totals are unchanged.

### What the user decides (taken under the standing decision, 2026-12-11)

1. **Equity and the income statement by dimension are built**, against the user's deferrals of 2026-11-28 and 2026-11-30 (`UseCase-FIN.md:98`, `UseCase-REP.md:23`), because V231 has both filters. This overturns those deferrals; the user may put them back.
2. **The four filters on every reader**, not only the business line V231 puts on the income statement: one reader, one test.
3. **No balance-sheet by dimension** (V231 has none). Families 1 to 3 rarely carry a dimension.
4. **The ledger's filter changes "Saldo anterior"** to the matching lines (V231's).

### Accountant flags

- 11a-2-B (which equity accounts should carry a dimension).
- P9 (the rows inside the subtotals).
- BR-FIN-004's remaining text.

---

# Slice 12h: a purchase order's proposed cost (G-26)

**What it delivers** (V231 §2.12, `docs/reviews/2026-12-08-prototype-v231.md:421-422`; scout: `costoReferencia` L25946, `sugerirCosto` L21661, `line()` L21661-21671, label L21649).
- An `INVENTARIO` line of a purchase order proposes a price per presentation: the item's last net purchase (BR-INV-028) times the presentation's units, plus IVA at `TaxRates`' rate of the order date when the supplier's `vat_regime` is `GENERAL_12`.
- The proposal is dropped once a price is typed.
- "Costo de referencia sin IVA" is shown under the line.

**Provisional:** none.

**Not verified:** that V231's `line()` is the purchase-order form rather than the invoice's (the scout's caveat). The review §2.12 says purchase order.

### Entities

None. The proposal is a read of `supplier_invoice_line` through `purchasing`'s own `JdbcLastPurchases` (the implementation of `inventory.api.LastPurchases`, `backend/CLAUDE.md:44`), and the supplier's `vat_regime` through `partners.api.Suppliers.terms`.

### Use cases

| UC | Title | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-PUR-030 (new) | The proposed cost of items for a supplier's order | `GET /api/v1/purchase-orders/cost-proposals?supplierId=&date=&productId=…` (at most 50 products, the order's line cap) | `purchase_order.create` with `supplier_invoice.read` | BR-PUR-023, BR-INV-028, BR-PUR-008, BR-TAX-001 |
| UC-PUR-003, UC-PUR-004, UC-PUR-011 (rev., web) | The line form prefills the proposal and shows "Costo de referencia sin IVA"; the body is unchanged | as built | as built | BR-PUR-023 |

The answer, per product:
- `lastNetCost` (per base unit, cents, with its date), or null when never bought;
- `presentation` and `factor`;
- `proposedPrice` (per presentation, IVA included when GENERAL, else net);
- `vatAdded` (bool).

### Rules

- **BR-PUR-023 (new), a proposed purchase price** (V231 §2.12; standing decision).
  - The proposal for an `INVENTARIO` line is the item's last net purchase (BR-INV-028, any branch) per base unit, times the line's units per presentation (BR-PUR-008), plus IVA at the rate in force on the order date (BR-TAX-001) when the supplier's IVA regime is `GENERAL_12`, rounded half away from zero to the cent.
  - An item never bought gets no proposal.
  - It is a suggestion only: the person's typed price is the order's (BR-PUR-001 levels read the typed total).
  - The average cost is never proposed or shown.
- **BR-INV-028 (Draft): the statement is revised.** Today it reads "shown ... only with `stock_cost.read`" (`BR-INV.md:259`). It adds: "and, as a purchase order's proposed price (BR-PUR-023), to a holder of `purchase_order.create` with `supplier_invoice.read`, being an invoice's own price (`PERMISSIONS.md`, the 12a-2 note)". The margin and the average stay with `stock_cost.read`.

### Design

**Web.**
- The proposal is fetched when a product is picked or the supplier changes, not on a branch change (ours is company-wide).
- It is shown in grey until typed over.
- The line is labelled "Costo de referencia sin IVA: Q…".
- `ACTIVO_FIJO` and `GASTO` lines get none.

**Tests:** GENERAL against PEQUENO and EXENTO; a presentation of 12; never bought; another tenant's product (404); without `supplier_invoice.read` (403).

### Stages

1. Text.
2. Backend.
3. Web and e2e.

No migration.

### Touches the serial core

None.

### Conflicts

None.

### What the user decides (taken under the standing decision, 2026-12-11)

1. **The last net purchase only.** No average cost (COMPRAS_AUX lacks `stock_cost.read`) and no price master: V231's fallbacks are its "branch reference" and its sale price master, and ours has no typed reference cost (BR-INV-028).
2. **Company-wide, not per branch**, so a branch change does not refresh (V231 refreshes, L23923).
3. **`supplier_invoice.read` gates it.**

### V231 parity notes

V231 leaves the price blank for a supplier whose regime is `PENDIENTE`. Ours has no pending regime value, so a non-GENERAL regime gets the net price.

---

# Slice 16e: a cost after an import's close, and the automatic Banguat rate (G-31)

**What it delivers.**
- **Part A** (a-65 b, provisional; c-37 a). A supplier invoice that brings a capitalisable import cost for an import file already `CERRADO` posts that cost split between the stock still on hand and the cost of sales, instead of to 112040105.
- **Part B** (a-48 c, a-27 b: "Banguat's rate of the DUCA's date, fetched"). The day's rate is fetched from Banguat by a scheduled job and on request, through a port with a simulated provider (as ADR-0018's certifier), never overwriting a manual rate.

**Built on paper only.** 16c and 16d (the file, the DUCA, the close) are approved (`lists/16-v231.md`) but not built. Part A is designed on that list's entities (`import_file`, `import_file_line` with `base_gtq`, `allocated`, `landed_total`; the stock kind `IMPORTACION`). Part B needs 16a's `exchange_rate` (in build).

**Provisional:**
- **a-65 b** (unanswered).
- **The Banguat web service's contract.** V231 calls the SOAP service `TipoCambio.asmx`, operation `TipoCambioRango` (V231 L15304, L15318, `bba32FetchRate` L15319). The endpoint, operation and fields are to be verified against Banguat's published service at build, not written from memory.

### Entities

**Part A** (owner `purchasing.imp` and `inventory`):
- The supplier invoice's `IMPORTACION` line (16's kind) may name a `CERRADO` file. Its posting then follows BR-PUR-024.
- New table **`import_late_cost`** (owner `purchasing`). Columns: `invoice_id`, `line_no`, `product_id`, `branch_id`, `share` (cents, the line's allocated part), `to_stock`, `to_cost` (cents), `stock_quantity` and `entered_quantity` (thousandths, as read). Written once with the invoice's posting; the record behind the split.
- `stock_movement` gains kinds `COSTO_POSTERIOR` (a value-only inflow: quantity 0, `value_in` > 0) and `ANULACION_COSTO_POSTERIOR` (its value-only undo, `value_out` > 0), with document type `SUPPLIER_INVOICE`. Restated whole from main's latest:
  - `stock_movement_kind_ck`;
  - `stock_movement_kind_direction_ck`;
  - `stock_movement_document_type_ck`;
  - `stock_movement_document_kind_ck`;
  - **`stock_movement_direction_ck`**: today exactly one quantity is above 0 (`V20261121120100__inv_stock.sql:205`); the two new kinds have none;
  - **`stock_movement_value_side_ck`**: today a value needs its quantity (`:207`); the two new kinds are exempt.
- The costing trigger `stock_movement_apply` admits a value-only movement only on a positive stock (it raises the value, the average follows; BR-INV-001 unchanged). `stock_balance_empty_ck` (`quantity > 0 OR value = 0`) is the backstop. **Not read for this list:** the trigger's live text, which is restated from main's latest (`V20261209002800__inv_stock_adjustment.sql:17-25` and 16d's `IMPORTACION`). The kardex and the inventory book must show a row with no quantity.
- `inventory.api.StockEntries` gains `lateCost(...)` and `lateCostVoid(...)`.
- The supplier invoice's entry agreement (purchasing's `*_entry_agrees`, after 16b's and 17-rest's IDP versions) is restated: the late-cost lines debit each product's inventory account (`ItemAccounts.fixInventory`) and its cost account (`ItemAccounts.posting`'s cost, else the `COST_OF_SALES` role).

**Part B** (owner `ledger`, port; `integrations`, adapter):
- `ledger.api.ExchangeRateSource` with `fetch(from, to): List<FetchedRate>` and the outcomes `UNREACHABLE` and `ERROR`.
- Implemented in `integrations` by `BanguatRateSource` (`bba.fx.source=banguat`) and `SimulatedRateSource` (`dev`, `test` only; fails closed in `prod` like `SimulatedFelCertifier`, `integrations/fel/SimulatedFelCertifier.kt:41-50`).
- New table **`exchange_rate_fetch`** (owner `ledger`, tenant, RLS): each attempt's day, outcome, rates stored, skipped (a `MANUAL` rate present), `error`. It is the integrations centre's Banguat card (23c).
- `exchange_rate` (16a) is unchanged: `source` `BANGUAT` already exists.

### Use cases

| UC | Title | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-PUR-031 (new) | Preview a late import cost's split for a closed file | `GET /api/v1/import-files/{id}/late-cost-preview?amount=` | `supplier_invoice.post` with `import_file.read` | BR-PUR-024, BR-PUR-020 |
| UC-PAY-003 (rev.) | An `IMPORTACION` line on a `CERRADO` file is accepted (16's E for a closed file narrowed) and posts per BR-PUR-024 | as built | as built | BR-PUR-024, BR-PUR-015 |
| UC-PAY-004 (rev.) | The void of such an invoice undoes the value movements; refused while a later movement of that product and branch follows them (`PAY_LATE_COST_MOVED`) | as built | as built | BR-PUR-024, BR-INV-012 |
| UC-PUR-021 (rev.) | The file's page lists its late costs | as built | | BR-PUR-024 |
| UC-PAY-008 (16's revision, revised again) | 16-v231 lets a payment after the close pay "only an invoice included in it"; a late-cost invoice of that closed file is payable too | as revised by 16 | as built | BR-PUR-024 |
| UC-INT-017 (new) | Fetch Banguat's rates for a range of days (at most 31) now | `POST /api/v1/exchange-rates/fetch` `{ from, to }` (synchronous; `Idempotency-Key`) | `exchange_rate.create` | BR-INT-012, BR-INT-003 |
| UC-INT-009 (rev.) | Each rate shows its source and when it was fetched | as built | | BR-INT-003 |

**Codes:**
- `PUR_IMPORT_NOT_CLOSED` (when a late-cost preview names an open file);
- `PAY_LATE_COST_MOVED` 409;
- `INT_RATE_SOURCE_UNAVAILABLE` 503 (`outcome`);
- `INT_RATE_SOURCE_NOT_CONFIGURED` 409 (production with no source).

**Audit:** `exchange_rate.fetch` (INFO, with counts).

### Rules

- **BR-PUR-024 (new, provisional a-65 b), a cost after an import's close.**
  - A capitalisable import cost (BR-PUR-016's rubros) invoiced after its file closed is spread over the file's lines by value (BR-PUR-020).
  - For each line, the share of the stock still on hand is `min(stock now at the file's branch, quantity the close entered) ÷ quantity the close entered`. That part debits the product's inventory account and raises the branch's stock value by a value-only movement (`COSTO_POSTERIOR`). The rest debits the product's cost of sales.
  - The invoice's IVA and payable are as any.
  - The record is kept per line. The void is allowed only while no movement follows those value movements at the product and branch (BR-INV-012's pattern).
  - The stock left is an estimate under the moving average (BR-INV-001), provisional.
- **BR-INT-012 (new), the rate fetched from Banguat** (a-48 c, a-27 b; ADR-0027).
  - A scheduled job fetches each business day's reference rate (and the days since the last stored one, at most 31) and stores it per company as `BANGUAT`.
  - A person may ask for a range.
  - A day with a `MANUAL` rate keeps it; a `BANGUAT` rate already stored is not changed.
  - A failure stores nothing and is recorded. The manual rate with its source stays the fallback (V231's message, L15322).
  - Production with no source configured fetches nothing.
- **BR-INT-003 (Draft), Related.** **BR-PUR-015 (16, Draft):** a closed file now takes late costs. **BR-INV-001 (Confirmed):** unchanged, but a value-only inflow is a new movement shape; its Related grows.

### Design

**ADR-0027** (new, Proposed; accepted at build under the standing decision). *The exchange-rate source*:
- a port in `ledger.api`, the adapter in `integrations`;
- a simulated source outside production, which fails closed;
- the scheduled fetch per tenant through the existing housekeeping pattern (`auth_housekeeping_tenants()`), at 18:00 Guatemala and again at 07:00;
- a 10-second call timeout, no retry loop within a run.

**Locks (Part A).** The invoice's posting takes:
1. the file `FOR SHARE` (checked `CERRADO`);
2. the products `FOR NO KEY UPDATE` in id order (`fixInventory`);
3. the stock balance of each product and branch (the movement's own lock).

**Web.**
- "Registrar factura" of a closed file's cost shows UC-PUR-031's split before posting.
- "Tipos de cambio" gains "Consultar Banguat" and the source column.

**Tests:**
- a split with half the stock sold;
- all sold (only cost);
- the void refused after a later sale;
- the trigger refusing a value-only movement on zero stock;
- the fetch with a manual rate present;
- unreachable;
- production with no source.

### Stages

**After 16d:**
1. **Part B** (needs 16a only): ADR-0027, the port, the simulated source, the job, UC-INT-017, `exchange_rate_fetch`. db-reviewer.
2. **Part A** (after 16d merges): migration (stock kinds, trigger, `import_late_cost`, the agreement), UC-PUR-031, UC-PAY-003/004 revisions, web. **db-reviewer and advisor** (posting, stock costing).

### Touches the serial core

- **Part A:** posting (the invoice's entry and its agreement), the stock constraints and the costing trigger. It runs after 16d, alone on inventory's constraints.
- **Part B:** none. It is an outbound read; it writes `exchange_rate` through 16a's path.

### Conflicts

None. BR-INV-001 (Confirmed) is applied: a value inflow raises the average, as BR-INV-001's moving average already does with a `COMPRA`.

### What the user decides (taken under the standing decision, 2026-12-11)

1. **The late cost rides on the invoice**, with no approval round (c-37 a: "a new document"; the invoice is it). The close's approval (c-104 b) is not extended to it.
2. **The stock-left formula** `min(stock, entered) ÷ entered`.
3. **The fetch never overwrites a manual rate.**
4. **The schedule:** twice a day.
5. **Fetch on request** with `exchange_rate.create`.

### Accountant flags

- a-65 (provisional b).
- Whether the cost-of-sales share should go to a cost account of its own.
- The formula counts stock moved to another branch since the close as sold, so its share goes to cost of sales. Following transfers is not designed.

### V231 parity notes

V231's `imp162PayClosedDemo` (L23740) is a demo payment after the close that never touches cost. Ours follows a-65 b.

---

# Slice 23b: custom profiles (G-52)

**What it delivers** (c-137 b, user 2026-12-07).
- The administrator copies a seeded profile into a profile of the company's own.
- They then add or remove permission codes, rename it, and deactivate it while no active user holds it.
- Seeded profiles never change. Every change is audited CRITICAL.
- V231 has fixed profiles (`PROFILES27` L14802, read only, L14843); this is ours by decision.

### Entities (owner `auth`)

**`profile`** gains:
- `origin` (`SEEDED`, `CUSTOM`);
- `based_on_id`;
- `active`;
- `version`, `updated_at`, `updated_by`.

Grants today are `SELECT` only (`V20261113120100__auth_profile_and_user.sql:33,58`). This slice grants `INSERT` and `UPDATE (name, active, version, updated_*)` on `profile`, and `INSERT` and `DELETE` on `profile_permission`.

Guard `profile_guard`:
- refuses any write to a `SEEDED` row or its permissions;
- `code` matches `^[A-Z][A-Z0-9_]{2,29}$`, unique, never a seeded code, never changed;
- a permission row only names a code from the declared catalogue, checked in the service: the database cannot read the enum, so it gets a reference table `permission_code`, seeded and refreshed by migration;
- deactivation only while no active `app_user` holds it.

Every write raises `permission_version` of the profile's users (`app_user`, `:71`). Check 5 of "Every authenticated request" already reads `profile_permission` per request (`UseCase-AUTH.md:29`).

### Use cases

| UC | Title | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-AUTH-016 (new) | Copy a profile as one of the company's own: `{ copyOf, code, name }` | `POST /api/v1/profiles` (`Idempotency-Key`) | `profile.update` | BR-AUTH-012, BR-AUTH-013 |
| UC-AUTH-017 (new) | Change a custom profile's name and codes (the whole set) | `PUT /api/v1/profiles/{id}` (`If-Match`) | `profile.update` | BR-AUTH-012, BR-AUTH-013, BR-AUTH-009 |
| UC-AUTH-018 (new) | Deactivate a custom profile no active user holds | `POST /api/v1/profiles/{id}/deactivate` (`If-Match`) | `profile.update` | BR-AUTH-012 |
| UC-AUTH-019 (new) | Reactivate a custom profile | `POST /api/v1/profiles/{id}/reactivate` (`If-Match`) | `profile.update` | BR-AUTH-012 |
| UC-AUTH-014 (rev.) | Shows origin, based-on, active; each code's module and meaning | as built | `profile.read` | BR-AUTH-012 |
| UC-AUTH-007, UC-AUTH-008 (rev.) | Only an active profile is assigned | as built | as built | BR-AUTH-012, BR-AUTH-009 |

**Codes:**
- `AUTH_PROFILE_SEEDED` 409;
- `AUTH_PROFILE_CODE_TAKEN` 409;
- `AUTH_PROFILE_IN_USE` 409;
- `AUTH_PROFILE_INACTIVE` 422;
- `AUTH_PERMISSION_UNKNOWN` 422;
- `AUTH_PERMISSION_NOT_HELD` 403 (escalation, `code`);
- `AUTH_PERMISSION_NEEDS` 422 (`code`, `needs`);
- reused: `AUTH_LAST_USER_ADMIN` 422 (BR-AUTH-009's existing code, `backend/ERROR_CODES.md:85`).

**Permission:** `profile.update` (AUTH, new), ADMIN only. It also lets ADMIN give `audit.export` to a custom profile (`PERMISSIONS.md:55`).

### Rules

- **BR-AUTH-012 (new), a company's own profiles.**
  - A custom profile is a copy of a seeded or custom profile under its own code.
  - It grants only declared codes, and respects the codes another needs (`PERMISSIONS.md`'s "assumed grants": `receipt.create` and `receipt.void` need `sale.read` and `receipt.read`; `purchase_order.approve_unlimited` needs `purchase_order.approve`; the rest as declared in a `needs` table in `auth`).
  - Seeded profiles never change.
  - A custom profile is deactivated only while no active user holds it, and is never deleted.
  - A code declared later is never added to a custom profile by itself.
- **BR-AUTH-013 (new), no escalation.** The editor grants only codes they hold. Segregation of duties stays per person (BR-APR-002, BR-APR-007), whatever a profile holds.
- **BR-AUTH-009 (Draft):** an edit that removes `user.update` from the profile of the last active administrators is refused.
- **BR-APR-005 (Confirmed):** revised by the user's decision c-137 b (2026-12-07), cited as such: "the seeded profiles, and profiles a company copies from them (BR-AUTH-012)". This is a revision by the user's answer, not a conflict.

### Design

**Lock order.**
1. The profile `FOR NO KEY UPDATE`.
2. For BR-AUTH-009, the company's administrators' `app_user` rows `FOR SHARE`. UC-AUTH-008 takes the same lock.
3. The writes.
4. `permission_version` raised.

**Checked: no authorisation keyed on a profile code.** A grep of `backend/modules/*/src/main` for `"ADMIN"` finds nothing; the profile code appears only in the `ProfileView` reads (`auth/UserStore.kt:71`, `auth/SessionStore.kt:196`). So a copy of ADMIN is treated by its codes alone. The web is to be grepped the same way at build.

**Web.** In "Usuarios y perfiles" > "Perfiles y permisos", "Copiar perfil" and "Editar" on a custom profile: a matrix of codes by module, the codes the editor lacks disabled.

### Stages

1. Text and codes.
2. Migration (`permission_code`, the columns, grants, guard), backend. **db-reviewer and advisor** (auth, serial core).
3. Web and e2e.

### Touches the serial core

**`auth`:**
- the profile grants;
- check 5 reads the new rows;
- `GET /api/v1/me`.

It runs alone on `auth`. Nothing else touches `auth` meanwhile.

### Conflicts

None. BR-APR-005 is revised by the user's answer c-137 b.

### What the user decides (taken under the standing decision, 2026-12-11)

1. **One code `profile.update`**, ADMIN only.
2. **A copy of a custom profile is allowed.**
3. **The dependency table** of codes.
4. **New codes never reach copies by themselves.**
5. **Custom codes are chosen by the administrator**, with the pattern above.

---

# Slice 23c: the integrations centre and the FEL queue (G-50)

**What it delivers** (c-135 b, user 2026-12-07). One read-only page with one figure set per connection, each linking to its screen:
- **FEL:** sales pending certification, cancellation pending, and rejected in the last 30 days;
- **received DTEs:** the latest batches and those with alerts;
- **bank statements:** the latest per active bank account;
- **Banguat:** the latest rate and the last fetch's outcome (16e Part B).

The rail's `integrations-centre` and `fel-queue` (`web/projects/web/src/app/shell/rail.ts:131,175-176`) open it and the FEL queue list. V231 has a "Centro de Integraciones" (`integrations()` L13310, an architecture view of connections) and no FEL queue view.

### Entities

None. New reads in owners' `api`:
- `sales.api.FelQueue`: the counts, and a page of the sales pending, in cancellation, or rejected, with attempts and last error from the outbox;
- `treasury.api.StatementStatus`: the last statement month per active bank account;
- `integrations`' own DTE batches (`ReceivedDteAlerts` exists);
- `ledger.api.ExchangeRates` (16a) with `exchange_rate_fetch` (16e).

**New module edge `integrations -> treasury`**, in `backend/CLAUDE.md`'s table first. It points down, with no cycle.

### Use cases

| UC | Title | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-INT-015 (new) | The state of each connection | `GET /api/v1/integrations/status` | any session; each part only with its owner's read code (FEL `sale.read`, DTE `dte_import.read`, statements `bank.read`, Banguat any session) | BR-INT-011, BR-REP-008 |
| UC-INT-016 (new) | The FEL queue: sales waiting for the certifier or rejected, sortable by date and attempts, offset pages | `GET /api/v1/integrations/fel-queue?state=` | `sale.read` | BR-INT-011, BR-SAL-010 |

### Rules

- **BR-INT-011 (new), the integrations centre** (c-135 b).
  - Read only: no retry, no action. The FEL worker already retries (ADR-0018).
  - Each figure comes from its owner's read, not a copy of its SQL.
  - Each part is shown only with its owner's permission, as the dashboards (BR-REP-008).
  - A connection not configured shows "No conectado".

### Design

**Web.** Area `integrations`:
- "Centro de integraciones" with four cards;
- "Cola FEL" as a table with links to each sale.

The rail's `COMING_SOON` entries are removed.

**Plan:** the counts read `sale_fel_outbox` (`V20261125100300__sal_sale.sql:237`) and `sale.fel_status`. Their indexes are to be verified by a plan test; UC-REP-006 already counts pending sales.

### Stages

1. Text, the module-table edge.
2. Backend (the two `api` reads, UC-INT-015/016).
3. Web and e2e.

No migration unless a plan test asks.

### Touches the serial core

None.

### Conflicts

None.

### What the user decides (taken under the standing decision, 2026-12-11)

1. **UC-INT-015/BR-INT-011, not the 23-split's reserved UC-INT-007/BR-INT-008.**
2. **The FEL queue lists the last 30 days' rejections.**
3. **After 16a and 16e Part B**, so no card is built twice.

---

# Slice 23d: the company's data export ("Configuración y respaldos", G-53)

**What it delivers** (c-134 a, user 2026-12-07). The administrator asks for an export of every record of the company. A job builds one file in the file store, and the administrator downloads it through a short-lived link. There is no restore and no reset.

V231's "Datos y respaldo" (`enterpriseBackup` L10718, a JSON of the browser state, with restore L10719 and reset L10720) is not ported beyond the export (c-134 a).

**It is the first asynchronous job** (`API_CONVENTIONS.md` §9; `platform` has only `scheduling/SchedulingConfig.kt`, no jobs package).

### Entities

**`platform.job`** (new; ADR-0026). Columns:
- `id`, `tenant_id`, `type`, `status` (`QUEUED`, `RUNNING`, `SUCCEEDED`, `FAILED`);
- `progress_done`, `progress_total`;
- `result` (jsonb), `error_code`, `error_params`;
- `created_by`, `created_at`, `claimed_until`, `attempts`, `finished_at`.

It is under RLS. A worker claims with `FOR UPDATE SKIP LOCKED` per tenant (the FEL outbox's fenced-claim pattern).

`platform.api.jobs.JobHandler` is registered by type by the owner module. `batch billing` (21) is its second user.

**`platform.api.export.ExportPart`** (new). Each module streams its own tables into the archive (one owner per table). Implemented by every module with tables, `auth` and `audit` included, since `platform` is below them.

**`company_export`** (owner `org`). Columns:
- `job_id`, `status`, `file_id` (`stored_file`), `sha256`;
- `table_count`, `row_count`;
- `expires_at` (7 days, then the nightly purge releases the file);
- `requested_by`, `downloaded_count`.

**`FileStorage`** gains a server-side `put` (stream to S3 under the company's prefix, ADR-0019 amendment 2). The bytes never pass through the browser. The download is a presigned `GET` with `attachment`.

### Use cases

| UC | Title | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-ORG-005 (new) | Ask for an export of the company's data | `POST /api/v1/company/exports` → `202`, `Location: /api/v1/jobs/{id}` (`Idempotency-Key`); one running export per company | `company.export` | BR-ORG-004, BR-ORG-005 |
| UC-ORG-006 (new) | List the company's exports | `GET /api/v1/company/exports` | `company.export` | BR-ORG-005 |
| UC-ORG-007 (new) | A download link for an export | `POST /api/v1/company/exports/{id}/download` → `{ url, expiresAt }` (POST: it is audited) | `company.export` | BR-ORG-005 |
| UC-ORG-008 (new) | Follow a job (generic, `API_CONVENTIONS.md` §9; served by `platform`; written here as its first use) | `GET /api/v1/jobs/{id}` | the job's creator only; any other id `404` | BR-ORG-005 |
| UC-REP-004 (rev.) | "Por atender": none (an export is followed on its page) | | | |

**Codes:**
- `ORG_EXPORT_RUNNING` 409;
- `ORG_EXPORT_EXPIRED` 410;
- `JOB_NOT_FOUND` as `RESOURCE_NOT_FOUND`.

**Permission:** `company.export` (ORG, new), ADMIN only.

**Audit:** `company_export.request` and `.download`, CRITICAL (all personal data leaves).

### Rules

- **BR-ORG-004 (new), what an export holds.**
  - Every row of the company's own tables, one CSV per table (UTF-8, header row, ISO dates, cents and thousandths as integers), with a `manifest.json` (schema version, the migration version, each table's row count and SHA-256), in one ZIP.
  - Never exported:
    - credentials and password hashes;
    - tokens, sessions, links and their hashes;
    - throttles and idempotency keys;
    - outbox and job rows;
    - co-signature proofs' values;
    - platform tables (`tenant` beyond the company's name, `auth_identity`);
    - files' bytes (the file register is listed, not its objects).
  - Read in one `REPEATABLE READ` snapshot, so the tables agree.
- **BR-ORG-005 (new), who exports and for how long.**
  - Only `company.export`, with one export running at a time.
  - The file lives 7 days. Each request and each download is audited CRITICAL.
  - Nothing is restored or reset from the application; a restore is asked of support (c-134 a).

### Design

**ADR-0026** (new, Proposed; accepted at build under the standing decision). *Background jobs and the export parts*:
- the `job` table;
- the worker (one per instance, a claim with a lease, per-tenant binding through `TenantTransaction`);
- progress;
- the export interface in `platform.api`;
- the file written server-side.

It amends ADR-0019 (server `put`).

**Volume.** ASTRA's volume (about 500 000 stock movements, 240 000 journal lines a year): stream, never in memory. A long snapshot holds `xmin` for the minutes it takes. Measure one run on the volume database and state its time.

**Web.** "Configuración y respaldos" (the rail's `settings-backups`, `rail.ts:153,177`): "Exportar datos", the list with state and progress, "Descargar".

### Stages

1. ADR-0026, the text, the codes. **Advisor.**
2. `platform` jobs and the poll (UC-ORG-008), with a test handler.
3. The export parts in every module, `org`'s export, the file `put`. **db-reviewer.**
4. Web and e2e.

**Last among the buildable slices** (every table settled). Each later table adds its part (a check in `app`'s architecture tests: every tenant table is claimed by a part or listed as never exported).

### Touches the serial core

`auth` and `audit` implement a read-only part (no change to sign-in). The jobs are new in `platform`.

### Conflicts

None.

### What the user decides (taken under the standing decision, 2026-12-11)

1. **ZIP of CSVs with a manifest**, not V231's single JSON.
2. **7 days' retention.**
3. **`company.export`**, ADMIN only.
4. **The poll written under ORG** until a platform use-case file exists.

---

# Slice 23e: the real certifier, the part buildable without the contract (G-51)

**Blocked outside, and stays so:** a-11 a, c-57 a. The INFILE contract and its test credentials come from the client. This list builds only what needs neither.

### Buildable now

- **The issuer on the DTE** (ADR-0018 amendment 3).
  - `sales.api.FelDocument` (`sales/api/FelCertifier.kt:24-35`) gains `issuer` (NIT, legal name, trade name, fiscal address, DTE email, from `org.api.CompanyProfile`) and `establishment` (code, name, address, from the sale's branch's establishment, a new `org.api` read).
  - `sales` fills both at the issue. The simulated certifier ignores them.
- **BR-INT-013 (new), an issuer complete before a real certifier.**
  - With a real certifier configured, a sale is refused locally when the company profile lacks its NIT, legal name or fiscal address, or the sale's branch has no active establishment (`SAL_FEL_ISSUER_INCOMPLETE` 409, `missing`).
  - With the simulated certifier nothing changes.
  - BR-ORG-003's "Once a certifier is connected, a DTE carries its branch's establishment" becomes enforced.
- **The connector's switch, off.**
  - `bba.fel.certifier=infile` selects an `InfileFelCertifier` bean in `integrations`. Its configuration (base URLs, timeouts under ADR-0018's 10-second fence) is read from properties.
  - Each company's credentials are never in the database: a secret reference per tenant in a new `fel_certifier_setting` (owner `integrations`: `tenant_id`, `provider` `INFILE`, `secret_ref`, `active`), resolved from the secret store at call time.
  - With no setting, or the property unset, production still fails closed (BR-INT-006).
  - **Until the mapping exists, the application refuses to start whenever `infile` is selected**, in every profile. A bean that answered at call time would leave sales pending forever. A test proves it.
- **The integrations centre** (23c) shows "No conectado" for FEL in production until then.

### Needs the credentials (not built)

- INFILE's request and answer mapping for `certify`, `cancel` and `find`, its signing step, and its error codes to `Rejected` and `Refused`.
- The contingency (BR-INT-002) and its SAT report.
- The verification of the Draft parameters (the emission-date tolerance, the cancellation window; ADR-0018 "Not now") and of BR-ORG-003's code range 1 to 999.
- The test-environment run.

### Ids

BR-INT-013. No UC: no endpoint until the connector. A settings endpoint for `fel_certifier_setting` waits for the contract, to know its fields.

### Stages

1. ADR-0018 amendment 3, BR-INT-013, the `FelDocument` change, the local check (TC: incomplete profile, branch without establishment, simulated unaffected).
2. The switch and the setting table. db-reviewer.

### Touches the serial core

The sale's issue path (a local refusal before posting). Not posting itself.

### What the user decides (taken under the standing decision, 2026-12-11)

1. **The issuer snapshotted on the sale at its issue** (new `sale` columns: issuer NIT, legal name, establishment code), filled by `sales`, not by the adapter. `SaleFelRecorder.document(saleId)` (`sales/sal/SaleFel.kt:60-65`) builds the document again from the rows on every attempt, so without the snapshot a profile change between attempts would change what is sent. With it, the document sent is the document recorded. This adds a migration to stage 1 (db-reviewer).
2. **Credentials as a secret reference only.**
