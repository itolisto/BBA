# T-BUD use-case lists (draft for approval, 2026-12-14)

T-BUD (`track/budgets-v270`) reworks the 18c/18d budget into V270's: rows by account × cost centre × business line, families 1-6, negative months, years current −3..+5, execution and alerts with a warning threshold per year (B1); segments sent by line managers and approved one by one, with the floor (B2); manual reservations, the available-budget read and the warning on the purchasing documents, with the order's new columns (B3); the simulation, the annual goal and the budgeted P&L (B4). Driving answers (register "V270"): R-24 (warn, never block), R-25 + N-23 (cells), R-26, R-27, R-31, R-28/R-29/N-25 (segments), R-30 and "R-30 × R-31 × N-25" (floor; past years load freely), N-24, N-26, N-27, N-28, N-29, N-30; ADR-0029 (accepted) with "ADR-0029 op. 1-3". Nothing posts or refuses because of a budget; the module order does not change. Owner of every new budget table: `reporting` (`reporting.rep`); the order's columns: `purchasing`. Provisional points are listed per slice; the ADR-0017 amendment (subject `BUDGET_SEGMENT`) is drafted in B2. **B1 rebases on T-FIN's F1-1** (`reporting.fin.DimensionActuals`, BR-FIN-018; `docs/decisions/lists/v270/T-FIN.md:52-58`), and on T-UI's U1 for `MenuEntry.group: 'budgets'` (`T-UI.md:135`).

> **Note (2026-12-14, after approval):** the V270 registration migration `V20261214000000__reg_v270_codes` (merged in 5ec0bd38; ADR-0017 amendments 19-22) widened every shared closed list this list's lines say a slice restates: the approval subjects, `system_account_role_ck`, `journal_entry_document_ck` and `bank_reference_document_kind_ck`. Those lines are superseded: no slice restates those objects, except T-PRL's P1, which restates `approval_round_step_count_ck` and `approval_subject_steps()` to take `PAYROLL` to two steps (amendment 22).

## B1: cells, years, families, negatives; the actual from the journal lines; execution and alerts; the year's threshold

### 1. Entities
- **Owner** `reporting`; migration `rep_budget_cells` (restates `budget_line_guard` and `budget_version_guard`'s year-free parts whole from `V20261209002300__rep_budget_version.sql`).
- **`budget_line`** (`V20261209002300:88-116`): add `id uuid PK DEFAULT uuidv7()`, `cost_center_id`, `business_line_id` (nullable, FKs with `tenant_id`, partial indexes `WHERE … IS NOT NULL`); drop `budget_line_pk`; add `budget_line_cell_uq UNIQUE NULLS NOT DISTINCT (tenant_id, version_id, account_id, cost_center_id, business_line_id)` — **the repository's first `NULLS NOT DISTINCT`**: Postgres 18 everywhere (`docker-compose.yml:24,112`, `PostgresTestContainer.kt:91`, `infra/aws-demo/variables.tf:35` "18.7"); flag it to the db-reviewer. Months `m01..m12` any sign, each `|m| ≤ 30 000 000 000` (Q300,000,000.00, V270 L30211); `annual` becomes `GENERATED ALWAYS AS (m01+…+m12) STORED` (drop `budget_line_annual_ck`, `budget_line_months_ck`, the `≥ 0` checks; the `INSERT`/`UPDATE` grants lose `annual`). Existing rows keep their months and get both dimensions null ("Sin asignar").
- **`budget_line_guard`**: any `POSTING` account (families 1-6; drop `a.family NOT IN ('INCOME','COST','EXPENSE')`, `:291`); BORRADOR only, as today.
- **`budget_warning_threshold`** (new, append-only): `id`, `tenant_id`, `fiscal_year`, `percent` (1..100), `set_by`, `set_at`; no update or delete (`refuse_delete`, `refuse_truncate`); the current one is the latest, 80 when none (V270 L30216). Index `(tenant_id, fiscal_year, set_at DESC)`.
- `fiscal_year` keeps its 2000..2999 check; current −3..+5 is the application's (it moves each year).
- **Lock order** unchanged (year advisory lock → version → round). **Audit:** `budget_threshold.set`; `budget_version.*` unchanged.

### 2. Use cases
| UC | Title | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-REP-029 (new) | A year's budget settings: the threshold in force and its history | `GET /api/v1/budget-years/{year}` | `budget.read` | BR-REP-029 |
| UC-REP-030 (new) | Set the year's warning threshold | `PUT /api/v1/budget-years/{year}/threshold` | `budget.configure` | BR-REP-029 |
| UC-REP-010, 011 (rev.) | Versions and lines by cell; `accountId` answers the account's cells and their sum | existing | `budget.read` | BR-REP-014, 017 |
| UC-REP-012..015, 023, 024 (rev.) | Cells, families 1-6, negatives, years −3..+5, past years free | existing | existing | BR-REP-014, 015, 016, 018 |
| UC-REP-016 (rev.) | "Ejecución y alertas": views `GROUPS`, `CELLS`, `ALERTS`, `HISTORY`; filters line, centre (`none` = Sin asignar), group, account, months; CSV | existing | `budget.read` + `report.read` | BR-REP-020, 028, 029 |
| UC-REP-005, 007 (rev.) | Board tile and budget by month sum the cells | existing | existing | BR-REP-021 |
| UC-COA-003 (rev., web) | The card shows the sum of the account's cells in force and their count | none new | `budget.read` | BR-REP-017 |

### 3. Rules
- **BR-REP-014 (rev.)** R-25, R-26, R-27, op. 3: one line per cell (account × cost centre × business line, each dimension optional and "Sin asignar" when empty, empty equal to empty); any budgetable active posting account (BR-COA-004) of families 1-6; months of any sign within ±Q300,000,000.00, the annual their sum; at most 2 000 cells per version; direction: families 1 and 5-6 debits (contra and financial exceptions as now), 2-3 and BR-FIN-004's credit sections credits; annual-only input: January..November `annual ÷ 12` truncated toward zero, December the rest.
- **BR-REP-015 (rev.)** R-31: years current −3..+5 (drop "current or next"; a past year's draft is no longer discard-only).
- **BR-REP-018 (rev.)** "R-30 × R-31 × N-25": closed months frozen for the current and later years only; a year before the current one loads freely.
- **BR-REP-020 (rev.)** ADR-0029: the actual per cell and month from `DimensionActuals` (BR-FIN-018), closing lines apart, in the cell's direction; the cells of every account and month sum to `account_period_balance`'s movement.
- **BR-REP-021 (rev.)**: sums of the cells (families 4-6 only, unchanged meaning).
- **BR-REP-028 (new)** N-26: Autorizado (in force), Real, Comprometido (B3; 0 until), Disponible = Autorizado − Real − Comprometido, % used in basis points half away from zero, null when Autorizado ≤ 0; states (V270 `usage`, L30217-30222) in order: Sin presupuesto (≤ 0 and consumed > 0), Sobregirado (< 0), Sin asignación (≤ 0, nothing consumed), Agotado (= 0), Alerta (% ≥ threshold), Disponible; states only on debit-direction cells. Groups: BR-FIN-004's sections for 4-6, and Activo, Pasivo, Capital for 1-3.
- **BR-REP-029 (new)** N-27: one warning % per year, integer 1..100, 80 by default, every change kept with who and when; never a closed mode.
- BR-COA-004 Related: the flag now admits families 1-3 to the budget.

### 4. Design
- **The actual** is `DimensionActuals.cells(year, 1, 12, families)` (`T-FIN.md:52-56`); `reporting.rep` applies the direction and labels nulls. If F1's interface differs on merge, B1 adapts to it, never a second SQL. `BudgetExecutionService`'s `FinData.monthsOfYear` read goes.
- **Errors:** `REP_BUDGET_YEAR_INVALID` gains `min`, `max`; `REP_BUDGET_ACCOUNT_NOT_BUDGETABLE` drops `FAMILY`; new `REP_BUDGET_CELL_DUPLICATE` 422 (`accountId`, `costCenterId`, `businessLineId`), `REP_BUDGET_DIMENSION_INVALID` 422 (`field`, `reason` `INACTIVE`|`NOT_FOUND`), `REP_BUDGET_TOO_MANY_LINES` 422 (`max`); `REP_BUDGET_MONTHS_MISMATCH` kept for a line sent with both annual and months.
- **Permission:** `budget.configure` (ADMIN, FIN_GER): threshold, and line managers in B2.
- **Web** (area `reporting`): the version grid gains Centro and Línea columns ("Sin asignar"), negative cells; "Ejecución y alertas" replaces "Presupuesto y ejecución" (metrics strip, four tabs as V270 L32403, sticky headers, CSV); the threshold with its history under "Control presupuestario". Menu: `budgets` (Preparación) and `budget-execution`, `budget-control` (Después de la aprobación), all `group: 'budgets'`, ids as `T-UI.md:27-34`.
- **Volume:** `ReportPlanTest` (`@Tag("volume")`, runs only under `scripts/verify.sh --full`, i.e. `-PvolumeTests`; never in the ordinary gate) gains "the budget's year by cell": UC-REP-016 over the year, families 1-6, on `RepVolume` with a version of one cell per account × 3 centres × 3 lines, with and without the parked `journal_entry_line_result_idx (… closing)` created in the test; 60 ms asserted on the median for the `CELLS` year view (the index question rests on it); `HISTORY` (two years) recorded only. A fail goes to the user (`docs/decisions/pending.md:33`), B1 does not apply the index.

### 5. Stages
1. Docs: rules, use cases, `ERROR_CODES.md`, `PERMISSIONS.md`, glossary (`budgetCell`, `warningThreshold`, "Sin asignar"), `backend/CLAUDE.md:40`'s note, ADR-0013's note.
2. Migration + backend (after F1-1 merges): UC-REP-010..016, 023, 024, 029, 030; `BudgetSeed`, `BudgetFixture` moved to cells; `rep.BudgetApiTest`, `BudgetGuardApiTest` (the unique cell with two nulls broken as the owner role), `BudgetExecutionApiTest`, `BudgetBesideActualApiTest`; **`rep.BudgetActualInvariantTest`**: per account and month, cells (with "Sin asignar") sum to `account_period_balance` with a void, a reversal and a year close. One `--full` run records `ReportPlanTest`.
3. Web: e2e `reporting.budget.spec.ts`, `reporting.budget-execution.spec.ts` (TC-REP-016-01 rewritten), `coa.chart.spec.ts` (TC-COA-003-11), `reporting.home.spec.ts` (TC-REP-003-13).
4. Close: `db/seeds/020_demo_profiles.sql` gains `budget.configure` (three companies); `scripts/demo-data.py` §9b (L899-925) lines get dimensions, one "Sin asignar"; `arquitectura-tecnica.md` §L213 revised with its version line in `docs/status.md`.

### 6. Touches the serial core and other tracks
No posting, void, period close, sign-in or shared constraint. T-FIN: B1 waits for F1-1 and shares `ReportPlanTest.kt` (own methods). T-UI: `group: 'budgets'` compiles after U1.

### 7. Conflicts
None. `backend/rules/` searched for budget, presupuest, reserv, comprom, simul, meta: only BR-REP-014..021 (Draft, revised by the register) and BR-TRE-023 (a cash reserve, unrelated). Open conflicts #39 and #40 are payroll's.

### 8. Taken provisionally
- Annual-only split: truncated toward zero, December the rest (V270 spreads the residue over the first months).
- Families 1-3 direction by family (contra-assets not special-cased).
- Six states (V270's "Sin presupuesto" kept beside ADR-0029's five); states only on debit-direction cells.
- Groups = BR-FIN-004's sections + Activo/Pasivo/Capital; 612 not split by centre code.
- 2 000 cells per version; threshold append-only, 80 by default.

### 9. What the user decides
None new (the index stays `pending.md:33`, asked only if the measurement fails).

### 10. V270 parity notes
Left out: `localStorage`/"Muestra 2027" data source, the 80-plan cap (versions are numbered, not named scenarios), profile-name gating (L31269), 612's split into "Gastos de venta/administración" by hard-coded centre codes (L31816-31829), V270's `?` "pending dimension" marker (ours: empty = Sin asignar).

## B2: segments by line managers, their approval and merge, the floor

### 1. Entities
- **Owner** `reporting`; migration `rep_budget_segment`.
- **`budget_line_manager`** (new): `id`, `tenant_id`, `business_line_id`, `user_id`, `created_by/at`; unique `(tenant_id, business_line_id, user_id)`; deletable (audited). Per company, not per year.
- **`budget_segment`** (new): `id`, `tenant_id`, `fiscal_year`, `number` (per year), `kind` (`INICIAL`, `AJUSTE` = ampliación o disminución), `status` (`BORRADOR`, `EN_APROBACION`, `APROBADA`, `DESCARTADA`), `scope` (≤ 300), `based_on_id` (the version in force when sent), `current_round_id`, `merged_version_id`, `created_by/at`, `version`. Never deleted.
- **`budget_segment_line`**: `id`, `tenant_id`, `segment_id`, the cell, `before_m01..12` (in force when saved, 0 for a new cell), `m01..m12`; `budget_segment_line_cell_uq NULLS NOT DISTINCT` per segment; same bounds as `budget_line`.
- **`budget_segment_editor`**: `(tenant_id, segment_id, user_id)`: whoever saved it.
- **`budget_version`**: + `segment_id` (the segment whose approval made it); `budget_version_open_uq` rebuilt `WHERE … AND segment_id IS NULL`.
- **Guards:** `budget_segment_guard` (BORRADOR → EN_APROBACION names a new `OPEN` `BUDGET_SEGMENT` round of the segment submitted by an editor; → APROBADA only with it `APPROVED` and `merged_version_id` set; EN_APROBACION → BORRADOR only `REJECTED`; BORRADOR → DESCARTADA; lines change only in BORRADOR); `budget_version_guard` restated whole: an insert with `segment_id` goes BORRADOR → APROBADA in the same transaction only when that segment's round is `APPROVED` (deferred check: a version with `segment_id` is APROBADA or REEMPLAZADA at commit).
- **A segment-made version** carries the segment's round as `current_round_id` (`budget_version_round_ck` holds; `approvedAt` is that round's closing), `based_on_id` the version it copied, and the reason "Segmento {n}: {scope}" cut to 200 (`budget_version_reason_ck` holds); no check is relaxed.
- **Lock order:** segment (`FOR NO KEY UPDATE`, `If-Match`) → its round → year advisory lock → version in force → the year's periods `FOR SHARE` (as 18c's approval). **Audit:** `budget_segment.create/.update/.discard/.submit/.approve/.reject`, `budget_line_manager.assign/.remove`.

### 2. Use cases
| UC | Title | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-REP-031 (new) | Assign and remove line managers | `PUT /api/v1/budget-line-managers` | `budget.configure` | BR-REP-030 |
| UC-REP-032 (new) | A year's segments ("Aprobación"), by status | `GET /api/v1/budget-segments?year=&status=` | `budget.read` or `budget_segment.prepare` (own lines) | BR-REP-030 |
| UC-REP-033 (new) | See a segment: before/after per cell and month, editors, rounds | `GET /api/v1/budget-segments/{id}` | as UC-REP-032 | BR-REP-030, 031 |
| UC-REP-034 (new) | Create a segment (initial or ampliación/disminución) | `POST /api/v1/budget-segments` (`Idempotency-Key`) | `budget_segment.prepare` or `budget.prepare` | BR-REP-030, 031, 015 |
| UC-REP-035 (new) | Change a segment's lines | `PUT /api/v1/budget-segments/{id}/lines` (`If-Match`) | as UC-REP-034, an editor | BR-REP-014, 018, 030, 031 |
| UC-REP-036 (new) | Send a segment for approval | `POST …/{id}/submit` | an editor | BR-REP-030, 031, BR-APR-001 |
| UC-REP-037 (new) | Approve a segment: merge into a new version in force | `POST …/{id}/approve` | `budget.approve` | BR-REP-031, 032, 018, BR-APR-002 |
| UC-REP-038 (new) | Reject (return) a segment, with a reason | `POST …/{id}/reject` | `budget.approve` | BR-REP-031, BR-APR-002 |
| UC-REP-039 (new) | Discard a segment draft | `POST …/{id}/discard` | its creator or `budget.approve` | BR-REP-031 |
| UC-REP-015 (rev.) | Whole-version approval: base unchanged, floor | existing | existing | BR-REP-032 |
| UC-REP-004, 006, UC-APR-001 (rev.) | "Segmentos por aprobar"; open `BUDGET_SEGMENT` rounds; the plan `BudgetSegmentApprovalPlans` | existing | existing | BR-REP-009, 010 |

UC-REP-004 and UC-REP-006 are outside the revisions this track was named for; a new subject adds its tray line (ADR-0017 amendment 12 pattern), so they are listed here.

### 3. Rules
- **BR-REP-030 (new)** N-25, R-28: a segment is a set of cells of one year; a line manager (`budget_segment.prepare`) creates and edits only cells of the business lines assigned to them (never an empty line); a holder of `budget.prepare` any cell. `INICIAL` names no cell in force; `AJUSTE` starts from the amounts in force (0 for a new cell). Several segments may be open; no two open segments share a cell. Approved, the segment's cells replace theirs in a copy of the version in force, which becomes the new version in force (the old `REEMPLAZADA`); every other cell is kept. Refused when the version in force changed since a cell's `before` was taken.
- **BR-REP-031 (new)** R-29, register R-28/R-29/N-25: who edits inside a segment (Claude's proposal): its creator, the holders of `budget.prepare`, and the managers of the segment's lines; every person who saves it is its editor; none of its editors approves or rejects it (V270 L30442; BR-APR-002 through the engine's `recordEdit`, amendment 12's mechanism); one step; a rejection with a reason returns it to draft, resubmission opens a new round.
- **BR-REP-032 (new)** R-30, ADR-0029: at the approval of a segment or a whole version, every open month of the current or a later year that the approval lowers or newly sets may not go below that cell's Real + Comprometido at that moment (`REP_BUDGET_BELOW_FLOOR`); a later posting may undercut it (shown Sobregirado). Past years free.
- **BR-REP-015, 016 (rev.)**: whole versions stay beside segments (one whole draft a year, by its creator); a whole version is approved only if `based_on_id` is still the version in force.
- **BR-REP-018 (rev.)**: also binds segments.
- **BR-REP-017 (rev.)**: the original becomes per cell: its amounts in the first approved version of the year that carried it (a later segment never moves an earlier cell's original); the version in force as before. UC-REP-005, 011, 016 and B4's statement read it per cell.
- **BR-APR-001 (rev.)**: `BUDGET_SEGMENT`, one step.

### 4. Design
- **ADR-0017 amendment (draft; number given at writing, after T-PRL's and T-AR's):** **`BUDGET_SEGMENT` allows {1}.** Submitted by an editor (`SUBMIT`), approved or rejected by a holder of `budget.approve` who is none of its editors (the submission notes every editor with `recordEdit`). Not withdrawable (`approval_round_withdrawn_ck` unchanged); several rounds per segment. `budget_segment_guard` ties `EN_APROBACION`/`APROBADA`/`BORRADOR` to the round. `approval.api.SubjectType.BUDGET_SEGMENT`; `reporting` declares `BudgetSegmentApprovalPlans`. **Registered by the orchestrator's one migration** (`db/CLAUDE.md:34`); T-BUD writes no approval constraint.
- **Errors:** `REP_BUDGET_SEGMENT_OVERLAP` 409 (`segmentId`, cell), `REP_BUDGET_SEGMENT_CELL_IN_FORCE` 422 (cell), `REP_BUDGET_LINE_NOT_MANAGED` 403 (`businessLineId`), `REP_BUDGET_BASE_CHANGED` 409, `REP_BUDGET_BELOW_FLOOR` 422 (cell, `month`, `amount`, `floor`), `REP_BUDGET_NO_VERSION_IN_FORCE` 409, `REP_BUDGET_NOT_EDITOR` 403.
- **Permission:** `budget_segment.prepare` (ADMIN, CONTADOR, LOG_GER); LOG_GER also gets `budget.read`, so a manager reads the amounts in force (UC-REP-010, 011, 016).
- **Menu entries: the slice that builds each and its code** (ids exactly `T-UI.md` §4, group `budgets`; changes T-UI's soon codes for two ids, `T-UI.md:28,31`). Preparación: `budgets` (built; reworked B1) `budget.read`; `budget-simulation` (B4) `budget_segment.prepare`; `budget-approvals` (B2) `budget.read`. Después de la aprobación: `budget-maintenance` (B2) `budget.read`; `budget-revisions` (B2) `budget_segment.prepare`; `budget-control` (B1: the threshold; B2 adds the line managers) `budget.read`, its actions `budget.configure`; `budget-reservations` (B3) `budget.read`; `budget-execution` (built; reworked B1) `budget.read` (+ `report.read` on the endpoint).
- **Web:** "Aprobación" (`budget-approvals`, Preparación): open segments and versions, before/after diff per cell, Aprobar/Devolver disabled with the reason for editors. "Mantenimiento" (`budget-maintenance`): the version in force by cell, monthly or annual, traced to its segment. "Ampliaciones o disminuciones" (`budget-revisions`): an `AJUSTE` from the version in force. Line managers in "Control presupuestario".

### 5. Stages
1. Docs + the amendment's text. 2. Migration (advisor and db-reviewer; touches approvals) + backend: UC-REP-031..039, UC-REP-015 rev.; `rep.BudgetSegmentApiTest` (overlap, stale base, editor barred incl. ADMIN, the floor), guard breaks as the owner role. Waits for the registration migration. 3. Trays: `Pending.kt`, `Controls.kt`, the plan; `apr.plans.spec.ts`. 4. Web: new `reporting.budget-segments.spec.ts` (TC-REP-034-01 a manager sends; TC-REP-037-01 another approves; TC-REP-037-03 floor). 5. Demo: `020_demo_profiles.sql` gains `budget_segment.prepare` and LOG_GER's `budget.read`; a LOG_GER user manages one line and sends a segment, FIN_GER approves (counts in "Por atender" move).

### 6. Touches the serial core and other tracks
**Approval engine:** a new subject (amendment; the orchestrator's registration migration, shared with T-PRL and T-AR). `Pending.kt`/`Controls.kt` are edited by other tracks' subjects too: rebase.

### 7. Conflicts
None. BR-APR-002 (Confirmed) is applied, not changed: editors barred as UC-SUP-004 binds an editor.

### 8. Taken provisionally
- Editors: creator + `budget.prepare` + the lines' managers; managers per company, not per year; `budget_segment.prepare` to ADMIN, CONTADOR, LOG_GER.
- The floor checks only the cell-months the approval lowers or newly sets (V270's `checkFloors` checks every row, L30231-30237).
- Whole versions stay beside segments; segments not withdrawable (a draft is discarded).
- The original per cell (BR-REP-017); managers read the whole budget through `budget.read` (V270 scopes their views to their lines, L32414).

### 9. What the user decides
None beyond accepting the amendment with the list.

### 10. V270 parity notes
Left out: the approval key (never copied), segment recomputation at send from stored parameters (L30338: ours stores the lines; B4 keeps the parameters for the record), V270's terminal "Devuelta" (ours returns to draft).

## B3: reservations, the available-budget read, the documents' warning, the order's columns

### 1. Entities
- **`budget_reservation`** (`reporting`, new, migration `rep_budget_reservation`): `id`, `tenant_id`, `fiscal_year`, `month` 1..12, the cell, `amount` (1..3 000 000 000 000), `reference` (1..80, unique per tenant and year), `document_type` + `document_id` (both or neither; `SUPPLIER_INVOICE`, `EXPENSE_REPORT`, `PETTY_CASH_VOUCHER`, and `PURCHASE_ORDER` per decision 1), `status` (`PENDIENTE`, `LIBERADA`), `created_by/at`, `released_by/at`, `version`. Settled is never stored. Guard: insert PENDIENTE; PENDIENTE → LIBERADA by its creator or a holder of `budget.approve` (`budget_version_may_approve`); nothing else changes; no delete. Indexes: `(tenant_id, fiscal_year, status)`, `(tenant_id, document_type, document_id) WHERE document_id IS NOT NULL`. A reservation takes the year's advisory lock, so the floor (B2) sees it. Audit `budget_reservation.create/.release`.
- **`purchasing`** (migration `pur_order_budget_columns`): `purchase_order.business_line_id` (nullable FK, partial index; `GRANT INSERT/UPDATE` column lists extended, `V20261123120100:351-357`); `purchase_order_line.account_id` and `purchase_order_revision_line.account_id` (nullable, FK, partial index; check `kind <> 'INVENTARIO' OR account_id IS NULL`); existing rows stay null; the application requires it on GASTO/ACTIVO_FIJO lines saved from B3 on.
- **`purchasing.api.BudgetDocuments`** (new): the posted-and-not-voided state of named documents (a voucher through the fund report copying it), and for orders the invoiced base per cell.

### 2. Use cases
| UC | Title | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-REP-040 (new) | The available budget of 1-50 cells in a month, optionally with a document's amount; with `documentType`+`documentId`, that document's reservations leave Comprometido and, once it is posted, no amount is added (no double count) | `GET /api/v1/budget-availability?year=&month=&cell=acct:cc:bl:amount` (repeated, as UC-PUR-032) | `budget_availability.read` or `budget.read` | BR-REP-028, 034 |
| UC-REP-041 (new) | List a year's reservations | `GET /api/v1/budget-reservations` | `budget.read` or `budget_reservation.create` (own) | BR-REP-033 |
| UC-REP-042 (new) | Reserve | `POST /api/v1/budget-reservations` (`Idempotency-Key`) | `budget_reservation.create` | BR-REP-033 |
| UC-REP-043 (new) | Release | `POST …/{id}/release` (`If-Match`) | its creator or `budget.approve` | BR-REP-033 |
| UC-PUR-033 (new) | The budget cells of a document's draft lines, as they would post | `GET /api/v1/purchasing/budget-cells?costCenterId=&businessLineId=&line=KIND:id` (1-50) | `purchase_order.create` or `supplier_invoice.post` | BR-PUR-027 |
| UC-PUR-002/003/004/010/011 (rev.) | Order: business line, line account, each line's `cell`; A-flow: the warning | existing | existing | BR-PUR-026, 027, BR-AST-007 |
| UC-PAY-002/003 (rev.) | Invoice: each line's `cell` (INVENTARIO: item's account and line, else the invoice's); from an order, account and line proposed; A-flow: the warning | existing | existing | BR-PUR-026, 027 |
| UC-PAY-042/043, 065/067 (rev.) | Expense report, voucher: A-flow: the warning (lines already carry account and dimensions) | existing | existing | BR-REP-034 |
| UC-REP-016 (rev.) | Comprometido filled | existing | existing | BR-REP-028 |

### 3. Rules
- **BR-REP-033 (new)** N-28, ADR-0029: a reservation names a debit-direction cell, a month of a year with a version in force, an amount > 0, a reference unique per year, optionally a document; it counts as Comprometido while PENDIENTE and not settled; settled while its document is posted and not voided (a voided one counts again until released); released by its creator or a holder of `budget.approve`.
- **BR-REP-034 (new)** R-24, ADR-0029: the warning: a document line's cell is the account and dimensions it posts (or will post) to, its month the document's date; beside a line whose account has a row in the version in force, the screen shows the cell's Disponible and warns when the line's amount would leave it below zero or at/above the year's threshold; nothing is stored and nothing refuses.
- **BR-PUR-026 (new)** op. 1: an order's GASTO line names an account BR-PAY-043 accepts, an ACTIVO_FIJO line an active class's asset account (BR-AST-007, revised: "an order line names no account" goes), and the order an optional business line; an invoice billing the order proposes both, editable.
- **BR-PUR-027 (new)** ADR-0029: every line of an order and an invoice exposes its cell, resolved by the posting's own resolver (`SupplierInvoiceService.kt:1359-1368`, `inventory.api.ItemAccounts`; BR-DIM-002), never by the web.

### 4. Design
- Responses: `OrderLineView`, `OpenOrderLineView`, `OrderRevisionLineView`, `InvoiceLineView` (`SupplierInvoiceModels.kt:123`, no business line today) gain `cell {account, costCenter, businessLine}`; the order its `businessLine`. Expense-report and voucher lines already carry them (`ExpenseReportModels.kt:53-66`, `PettyCashVoucherModels.kt:70-73`).
- Web: `budget-hint` component in the purchasing area (UC-PUR-033 for draft cells, then UC-REP-040 via `@bba/api`), on the four forms and pages, hidden without either code; "Reservas y compromisos" (`budget-reservations`) in `reporting`.
- Errors: `REP_BUDGET_RESERVATION_REFERENCE_TAKEN` 409, `REP_BUDGET_RESERVATION_NOT_OPEN` 409, `REP_BUDGET_RESERVATION_CELL_INVALID` 422 (`reason`), `REP_BUDGET_NO_VERSION_IN_FORCE` (B2), `PUR_LINE_ACCOUNT_REQUIRED` 422 (`lineNo`), `PUR_LINE_ACCOUNT_NOT_ALLOWED` 422.
- Permissions: `budget_availability.read` (ADMIN, COMPRAS_AUX, CONTADOR, TESORERIA); `budget_reservation.create` (ADMIN, CONTADOR; both hold `budget.read`, which the screen needs).

### 5. Stages
1. Docs. 2. `purchasing` columns + responses + UC-PUR-033 (`PurchaseOrderApiTest`, `SupplierInvoiceApiTest` cells incl. INVENTARIO). 3. Reservations, UC-REP-040..043, Comprometido in UC-REP-016 and the floor (`rep.BudgetReservationApiTest`: settle, void back, double reference). 4. Web: `pur.purchase-orders.spec.ts`, `pur.order-revisions.spec.ts`, `pay.supplier-invoices.spec.ts`, `pay.employee-advances.spec.ts`, `pay.petty-cash.spec.ts` (each TC-…-A warning), new `reporting.budget-reservations.spec.ts`. 5. Demo: `020_demo_profiles.sql` gains `budget_availability.read` and `budget_reservation.create`; one reservation naming an order (only with decision 1 (a); else naming an invoice).

### 6. Touches the serial core and other tracks
No posting path changes. `purchasing` tables and responses (no other V270 track writes them; T-AR's A3 touches `payroll`/`sales`). The edge `reporting → purchasing` exists.

### 7. Conflicts
None. BR-AST-007 (Draft) "an order line names no account" is revised by op. 1.

### 8. Taken provisionally
- The line's month is the document's date; the amount the line's base (IVA credited out).
- States and warnings only on debit-direction cells; the read caps at 50 cells.
- Existing orders keep null accounts; the invoice's proposal is editable.

### 9. What the user decides
1. **Which documents a reservation may name** (moves Comprometido). (a) **Recommended:** the three posting documents plus purchase orders; an order's reservation counts its amount less the posted, not voided invoices' base billing that order in the cell (never below 0) and is settled when the order is `FACTURADA` — the manual's OC-001 flow (Manual p. 5, 10) without double counting. (b) posting documents only; an order is a free-text reference released by hand. (a) widens ADR-0029's "settled while posted" to orders.

### 10. V270 parity notes
Left out: `directExpense`'s automatic reserve-post-settle (L31541-31571), `guardJournal`/`checkSpending` refusals and closed mode (L32369, L30223; R-24), `presupuestoRef` on the entry, POS cost lines' control (L15117-15126).

## B4: simulation, the annual goal, the budgeted income statement

### 1. Entities
- `budget_version.goal bigint NULL` (|goal| ≤ 3 000 000 000 000; V270 L30434) and `simulation jsonb NULL` on `budget_version` and `budget_segment` (the parameters used, for the record, ≤ 64 KB); migration `rep_budget_goal`. A segment's merge copies the goal in force. Audit inside `budget_version.update`.

### 2. Use cases
| UC | Title | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-REP-044 (new) | Last year's actual as a base, by cell | `GET /api/v1/budget-years/{year}/base?families=&businessLineId=&costCenterId=` | `budget.prepare` or `budget_segment.prepare` | BR-REP-036 |
| UC-REP-045 (new) | Simulate: compute twelve months per cell, store nothing | `POST /api/v1/budget-simulations` | as UC-REP-044 | BR-REP-035 |
| UC-REP-046 (new) | Budgeted income statement and the annual goal | `GET /api/v1/reports/budget-income-statement?year=&versionId=&businessLineId=&costCenterId=` | `budget.read` + `report.read` | BR-REP-037 |
| UC-REP-013, 035 (rev.) | Save `goal` and `simulation` with the lines | existing | existing | BR-REP-037 |

### 3. Rules
- **BR-REP-035 (new)** N-24 (V270 `projected` L30244, `simulate` L30305): rates in basis points −10 000..100 000, rounding half away from zero; a % or a fixed amount over chosen months (fixed split by the cells' weights in the month, largest remainder, as L30317-30324); up to 20 group rates, a cell in one group; per-account exceptions (%, fixed, price × units, no cell-month twice); final monthly overrides (one per cell-month); an even spread only over the whole year; every month within ±Q300,000,000.00.
- **BR-REP-036 (new)** N-24: the base is year − 1's actual by cell in its direction; December is the average of January..November (half away from zero) while December's period is open, the real December once closed.
- **BR-REP-037 (new)** N-29 (L31448-31452, L31617): per version an optional annual goal (cents, any sign); the statement shows by BR-FIN-004's sections Real, Original, in force (or the chosen draft) and Real − budget, then the goal, the projected result before tax, the surplus or shortfall, and the extra sales needed at the projected gross margin (shortfall ÷ margin, rounded up, only when 0 < margin ≤ 1).

### 4. Design
- `reporting.rep.BudgetSimulator`: a pure Kotlin function of (rows, parameters), unit-tested against the manual's trial (5 % on Q1,000/month; August Q1,200: annual Q12,750, Q12,600, Q11,550 with August 0; Manual p. 12). Errors: `REP_BUDGET_SIMULATION_INVALID` 422 (`reason`: `GROUP_OVERLAP`, `EXCEPTION_OVERLAP`, `OVERRIDE_DUPLICATE`, `EVEN_NEEDS_YEAR`, `RATE_RANGE`, `AMOUNT_RANGE`, `EMPTY`).
- Web: "Simulación" (`budget-simulation`, Preparación) applies a result to a whole draft or a segment; "Plan operativo" (`budgets`) gains "Estado de resultados" and "Meta anual de utilidad".

### 5. Stages
1. Docs. 2. Migration + backend: `rep.BudgetSimulatorTest`, `BudgetSimulationApiTest`, `BudgetIncomeStatementApiTest`. 3. Web: new `reporting.budget-simulation.spec.ts` (TC-REP-045-01, TC-REP-046-01). 4. Demo: 2027 draft from 2026's actual + 5 %.

### 6. Touches the serial core and other tracks
None.

### 7. Conflicts
None.

### 8. Taken provisionally
- Parameters stored for the record only, not recomputed at submit; December average only while December is open; groups as B1's.

### 9. What the user decides
None.

### 10. V270 parity notes
Left out: named scenarios and the 80-plan cap (a draft plays that role), the sample mode, the projection's per-unit lists in the account picker by "Clase/Familia" beyond B1's filters.
