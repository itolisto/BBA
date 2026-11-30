# ADR-0015: Analytic dimensions on journal lines

- **Status:** Accepted (2026-11-20); the cost for 500-line entries, over the gate, accepted by the user the same day
- **Date:** 2026-11-20
- **Deciders:** Mauricio Flores (approved with increment 2, 2026-11-20: "go with recommendation", which also moved P8 to increment 11)

## Context

Increment 2 of the roadmap (2026-11-20) brings the organisation and the analytic dimensions, and lets journal lines carry them. Facts that shape the design:

- **The prototype** (inventory of 2026-11-20, `docs/prototype-map.md`): the dimensions screen (`open35` L10261) keeps five kinds of value. Regions have 2 digits; branches have 4, beginning with their region's code; cost centres have 2 and an owner; business lines have 2 and a legacy code; projects have 3. Each has an active flag. A value with movements cannot be deleted, only made inactive (BR-DIM-001). An "agency" is its single branch in every winning path (`A-<code>`, L10085, L11436, L11457). The journal picks a cost centre, a business line and a project per line, prefilled from the account (`autoDims18` L8991). The branch comes from the document. Nothing enforces the account's "requires" flags (L11553). The reports by region and by business line (L4081, L4092) belong to increment 11.
- **What cannot be ported:** the prototype guesses a missing cost centre from the account's code (`inferCC` L2609). Its 6101 and 6105 tests match no code of the official V41 chart, so every expense would land in "administration". Its two posting paths also disagree on whether the account's default wins (L2846 against L3976). Its business-line default `LN-CORP` is a code no screen creates.
- **Today:** `account` already stores `require_cost_center`, `require_business_line` and `require_project` (UC-COA-004). BR-JRN-009 refuses a line on such an account, because a line cannot carry a dimension yet.
- **The journal line is the hottest table.** Lines are never updated. Triggers copy the entry's date, number and posting order onto them, and a void writes the reversal's lines as a mirror of the original's (`journal_entry_void_only`). Every foreign key is indexed (`db/CLAUDE.md`).
- **The approved plan put "how a statement is answered by dimension" (P8) in this ADR.** No use case of increment 2 reads a statement by dimension; the first readers are increment 11's reports.

## Options considered

**Storage of the values**
1. **One table per kind** (`region`, `branch`, `cost_center`, `business_line`, `project`). A plain foreign key `(tenant_id, x_id)` refuses a business line in the cost-centre column, at no cost. The kinds differ anyway (code width, owner, legacy code, a branch's region). Cost: five similar tables. A UNION view can serve a generic list.
2. **One `dimension_value` table with a `kind` column.** One CRUD. Cost: refusing the wrong kind needs a constant `kind` column per reference on the line, or a trigger, plus columns that only some kinds use.

**On the line**
1. **Four nullable columns** (`branch_id`, `cost_center_id`, `business_line_id`, `project_id`), each with its foreign key and a partial index. The region is not stored: it follows from the branch, which never changes region. Cost: four foreign-key checks per inserted line, and four small indexes.
2. **A separate line-dimension table.** Cost: one more insert per line, and every reader joins it.

**Statements by dimension (P8)**
1. **Decide now:** balances per account, period and dimension value, kept like `account_period_balance`. Cost: up to four more upserts per line, decided before any report needs them.
2. **Decide with the first report that needs it** (increment 11): measure an aggregate over the lines against a stored balance per dimension, on that report's real queries. Cost: P8 moves out of this ADR.

## Decision

Option 1 for the values, option 1 on the line, and option 2 for statements by dimension. P8 moves to increment 11 (approved by the user, 2026-11-20).

- **Values.**
  - One table per kind, under RLS, owned by `org`.
  - A branch belongs to one region. It copies the region's code so that "a branch's code begins with its region's" is a CHECK backed by a composite foreign key. A region's code cannot change while it has branches.
  - Codes are immutable once created, enforced by a trigger.
  - A value is deleted only when nothing references it: the foreign keys refuse it, and the API maps that to its own code (BR-DIM-001). Otherwise it is made inactive.
- **Lines.**
  - Four nullable columns, written once at posting like the rest of the line, with foreign keys and partial indexes (`WHERE x IS NOT NULL`).
  - The indexes serve the delete check and the per-value line count. No index for reporting by dimension is added until a use case names its query.
- **Rules at posting**, in the existing line guard (`journal_entry_line_account_guard`; a BEFORE INSERT row trigger when this was written, one check per statement since the measurement, see "Outcome of the measurement"):
  - A line on an account that requires a dimension must carry it. This replaces BR-JRN-009's refusal.
  - Every value a line carries must be active, read `FOR SHARE` so that a concurrent inactivation waits.
  - The account's defaults (UC-COA-004 gains them) prefill the entry screen. The server does not invent a missing value: no prefix guess and no `LN-CORP`.
- **Reversals** copy the original line's dimensions verbatim, and are exempt from the "required" and "active" checks. The mirror check of a void (`journal_entry_void_only`) gains the four columns, so a reversal cannot differ from what it reverses. A value made inactive after an entry was posted never blocks its void.
- **Cost, measured before it is accepted.**
  - Posting and voiding p95 for a 2-line and a 500-line entry, at 1, 8 and 32 concurrent posters, with the four columns filled and one cost centre holding 60% of lines.
  - WAL per entry, and the lock waits.
  - Accepted if the p95 rises no more than 15% over today's. Otherwise the checks move to an AFTER statement trigger over a transition table, as the stored balances do (C-001).
- **"N mov." beside each value:** a bounded count (`LIMIT 1001`, shown as "1,000+") over the partial index. It is never stored on the value's row, which would serialise every posting on that value. If the measured p95 fails the counters rule (`db/CLAUDE.md`), a side counter table follows that procedure.

## Outcome of the measurement (2026-11-20)

Measured by `JournalPostingCostTest` (figures: migration `jrn_line_dimensions`; three runs, the median of the runs' p95).

- **The row guard failed the gate.** With a lookup of each value per line, a 2-line entry cost +24% and a 500-line entry +61% serially, so the fallback was taken. The guard is now an AFTER INSERT statement trigger over the transition table. It checks the accounts once per statement and locks the distinct values of each kind `FOR SHARE` in id order (an aggregate over the locking select: an outer filter would be pushed into it and lock only the rows it keeps, found by the database review). The posting service reads all its values in one statement, also locked shared.
- **Entries of a few lines meet the gate.** A 2-line entry carrying four dimensions posts 3% slower than one with none, serially, and no slower under concurrency. Read on the same runs: the figures of the schema before the dimensions come from an earlier session, and the difference between sessions is drift.
- **500-line entries do not meet the gate.** Carrying four dimensions costs them +48% to +52% against the same schema with none. Voiding one costs +48% to +59%. The WAL per entry grows 29% for 2 lines and 62% for 500 lines.
- **What remains is the design itself.** It is the four foreign-key checks per line and the four index entries per line. Removing the foreign keys would trade the database's refusal of a wrong kind and of a delete under a posting for triggers on the five tables, which is a change of this decision. It is not taken without the user.
- **Who pays.** The modules that post large entries pay this cost: payroll, batch billing and the SAT imports.
- **The user's call (2026-11-20): accepted** ("go with recommendation"). The foreign keys stay; the alternative is not designed.

## Consequences

- New tables and their CRUD in `org` (UC-DIM). `ledger` reads them through `org`'s `api` for the entry screen and the guard's messages. The module table of `backend/CLAUDE.md` ("Modules") already allows `ledger → org`.
- `journal_entry_line` gains four columns and four partial indexes. The posting measurement goes into the migration's header and `UseCase-JRN.md`.
- `BR-JRN-009` is superseded. Its error code `JRN_ACCOUNT_REQUIRES_DIMENSION` is retired, never reused, and a new code names the missing dimension.
- The demo seeds give 411010101 and 511010101 the prototype's defaults and required flags (P5) together with every fixture, test and spec that posts to them.
- Reports by dimension in increment 11 need an "unassigned" row: a line with no business line has none, since there is no fallback value.
- The approved plan's P8 moves from increment 2 to increment 11 (approved 2026-11-20).
- Follow-up (2026-11-30): P8 was settled with UC-REP-002, the result by dimension (slice 11a-1): option 2 kept, an aggregate over the journal lines by date, with no stored balance per dimension and no `journal_entry_line_result_idx` (a year read in 55-71 ms at volume; the user's decision of 2026-11-30). The figures: `backend/usecase/UseCase-REP.md`, "Volume plan".
