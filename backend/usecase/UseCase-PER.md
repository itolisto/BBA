# UseCase-PER

## Module Overview

The accounting periods of a tenant: the twelve calendar months of a fiscal year, each future, open or closed (BR-PER-001, BR-TAX-014, BR-PER-006 since slice 13a). A period gates the journal: an entry can only be posted into an open period (BR-JRN-004). Backend module `ledger`, package `ledger.per`; web area `ledger`.

Slice 13a (list approved by the user 2026-12-07; ADR-0023, accepted 2026-12-08): the states `FUTURE`, `OPEN`, `CLOSED` with at most two open months (R1), the automatic opening, the close checks (BR-PER-008), the reopening as a request another person approves (UC-PER-004 revised, UC-PER-005) and the checks of a period (UC-PER-006); the forced close and the warning emails are slice 13b's stage 3 (2026-12-08): the system's close is UC-PER-003 A3 and the emails UC-PER-003 A4, with "The nightly pass" below. The ids UC-PER-007 and UC-PER-008, named for them in the 13 list and ADR-0023, were never written and are not reused: a use case has an endpoint (root `CLAUDE.md`, "Contract rules"), and the system's close is a close of a period by another actor, on the same row and with the same event. Written so far (first ledger slice, designed 2026-11-17): UC-PER-001..004; the number of entries of each period was added to UC-PER-001 on 2026-11-20 (roadmap increment 0, approved by the user). The decisions below are defaults taken when the user answered "continue" to the plan, and are listed in "Open points" to confirm.

Not written yet, with where each belongs:

- The PERIOD approval plan (capture, review, approval before a close): not designed. Until then a close is one action (BR-PER-002, conflict #8). The reopening has its own one-step plan since slice 13a (`PERIOD_REOPEN`, BR-APR-001 revised by the user's Decision 1 on the 13 list).
- Checks before a close: since slice 13a, BR-PER-008 ("The close checks" below).
- A year-end closing entry: not in the prototype (no separate fiscal-year close) and not needed by the reports, which open each year by computation (BR-FIN-007). If the accountant wants one in the books, it is a new use case in UseCase-FIN.

## Open points

- **Periods in advance.** The prototype creates a month the first time something is posted into it. Here a year is opened by an action and posting into a month with no period is refused (BR-PER-004, BR-JRN-004). Since slice 13a the months after the current one are `FUTURE` and open on their own (BR-PER-006); a year never opened still answers `JRN_PERIOD_MISSING` (ADR-0023, [design]). The tenants of the demo seeds get 2026 opened by the seeds. Default taken; to confirm.
- **Close in one action.** Decided 2026-11-18 (conflict #8): one action now; when UC-APR exists a tenant can require the PERIOD approval plan.
- **Severity of the audit events.** Decided 2026-11-18: `audit_event` has a `severity` column (ADR-0010 as amended); closing and reopening write `CRITICAL` (BR-AUD-002).
- **Permissions.** `period.read`, `period.open` and `period.reopen` are new; the prototype's single `cerrar` closed and reopened. Assignment confirmed 2026-11-18 (`PERMISSIONS.md`).
- **Year range.** 2000 to the year after the current one is a proposal (BR-PER-004).
- **A request outlived by its close.** Closed by slice 13b (stage 3): the forced close writes only `OPEN` months, keeping what was pending with the close itself, and since `V20261209000900__per_forced_close` the database refuses any write of a `CLOSED` month that stays `CLOSED` (for every role but the owner), so a pending request is never outlived by a change of the version it was asked at.

## Entities

| Table | Scope | Holds |
|---|---|---|
| `accounting_period` | tenant, RLS | `year`, `month` (1 to 12), `starts_on` and `ends_on` (the first and last day, computed by the database from year and month), `status` (`FUTURE` / `OPEN` / `CLOSED`, since 13a), `closed_at` and `closed_by` (null unless closed; `closed_by` null with `forced` for the system's close), since 13a `closed_with_pending`, `forced` (false unless closed), `reopen_until` and `reopen_request_id` (set only while open by an approved reopening), `pending_snapshot` (jsonb, 13b's forced close), standard columns |
| `period_reopen_request` (slice 13a) | tenant, RLS | `period_id`, `status` (`PENDIENTE`, `APROBADA`, `RECHAZADA`), `reason` (1 to 500 characters), `requested_by`, `requested_at`, `round_id` (its `PERIOD_REOPEN` round), `period_version` (the period's version when asked: its approval reopens only the close it was asked about, which the period's guard checks, `accounting_period_guard`), `decided_by`, `decided_at`, `reject_reason`, `reopen_until` (an approval's), standard columns. One `PENDIENTE` request per period (`period_reopen_request_pending_uq`, which also serves the period's lookup); a request is never deleted |
| `period_setting` (slice 13a) | tenant, RLS | `december_until_month`, `december_until_day` (default 3 and 31: the next year's date until which December stays open, provisional a-60), standard columns; no row means the default; read by 13b's forced close, no endpoint yet |
| `period_close_warning` (slice 13b) | tenant, RLS | `period_id`, `kind` (`DAY_20`, `LAST_DAY`), `sent_on`, `recipients` (how many holders of `period.close` were written to), `created_at`; one row per period and kind (its key), inserted once by the warnings' job in the transaction that queues their emails (UC-PER-003 A4); never updated or deleted |

Index: unique `(tenant_id, year, month)`. It serves the list (one year, by month) and the lookup of the period of an entry date. EXPLAIN evidence goes at the end of the migration (`db/CLAUDE.md`, "Indexes"). A period row is never deleted. The number of entries of each period (UC-PER-001) is read through the journal's `journal_entry_period_idx` `(tenant_id, period_id)`, which already exists for the foreign key; its plan and time are asserted by `JournalIndexPlanTest`.

## Actors

| Actor | Description |
|---|---|
| Accounting user | A user whose profile grants the permission of the use case |


## Prototype parity

From the inventories of the prototype's winning definitions made for the coverage review of 2026-11-20 (`docs/reviews/2026-11-20-prototype-coverage.md`); the lines behind its findings were re-read in the file, the others come from the inventories (confirm a line before citing it in a rule). Status: `same`, `deliberate: <reason>` or `deferred: <what it waits for>` (format: `README.md`, "Prototype parity").

Screen "Períodos Contables": `ledgerPeriods` L2913 (`VISTAS.periodos` L2927), close `cerrarPeriodo` L2337, reopen `abrirPeriodo` L2343, new year `ledgerAddYear` L2914.

| Prototype (element and line) | Here | Status |
|---|---|---|
| One card per "Ejercicio YYYY", every year at once (L2913) | UC-PER-001 | deliberate: one year at a time, with the year before and after |
| Columns Período, Desde, Hasta, Estado | UC-PER-001 | same |
| Column "Partidas": the entries whose period is this one, any state, voided entries and reversals included (`S.partidas.filter(x => x.periodo === p.nombre)`, L2913) | UC-PER-001 (`entryCount`) | same |
| "Crear ejercicio": a prompt that defaults to next year, no check (L2914) | UC-PER-002 | deliberate: the year is range-checked, an existing year is refused, permission `period.open`, audit `fiscal_year.open` |
| A month is created the first time something is posted into it (`ledgerEnsurePeriod` L2838-2842) | UC-JRN-001 E4 | deliberate: a date with no period is refused (BR-PER-004; question c-06 to confirm) |
| "Cerrar" with no confirmation and no checks; `PERIODO_CERRADO`, CRITICO (L2337-2342) | UC-PER-003 | same severity (`period.close`, `CRITICAL`); deliberate: a confirmation, permission `period.close`, `If-Match`; from 7b-1 refused while a sale of the period waits for the certifier (E7, BR-PER-005) |
| Checks before a close: none | UC-PER-003 E7, E8, UC-PER-006 | deliberate since slice 13a: BR-PER-008 (c-22 c, c-72 b) |
| Months open freely; a month is created when first posted | UC-PER-001, UC-PER-002, UC-JRN-001 E22 | deliberate since slice 13a: `FUTURE` months, at most two open (R1, BR-PER-006) |
| "Reabrir": modal with a required motive ("Indique el motivo."); `PERIODO_REABIERTO`, CRITICO, with the motive (L2343-2358) | UC-PER-004, UC-PER-005, UC-PER-009 | deliberate since slice 13a: a request with a reason approved by another holder of `period.reopen`, open at most 7 days (c-21 b, c-74 b) |
| Any closed period can be reopened, not only the last one | UC-PER-004 | same |
| A closed period refuses an entry and a reversal (L2849) | UC-JRN-001 E5, UC-JRN-004 E3 | same |
| A year-end closing entry: none (no code produces a `CI` entry) | none | same: the reports open each year by computation (BR-FIN-007) |
| One permission `cerrar` for both buttons (L2913) | `period.read`, `period.open`, `period.close`, `period.reopen` | deliberate: confirmed 2026-11-18 |

---

## Use Cases by Actor

### Accounting user Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-PER-001 | List the periods of a fiscal year | `GET /api/v1/periods` | `period.read` | BR-PER-001, BR-PER-006, BR-PER-008, BR-APR-005 |
| UC-PER-002 | Open a fiscal year | `POST /api/v1/fiscal-years` | `period.open` | BR-PER-001, BR-PER-004, BR-PER-006, BR-TAX-014, BR-APR-005 |
| UC-PER-003 | Close a period | `POST /api/v1/periods/{id}/close` | `period.close` | BR-PER-002, BR-PER-005, BR-PER-008, BR-AUD-002, BR-APR-005 |
| UC-PER-004 | Request the reopening of a period | `POST /api/v1/periods/{id}/reopen-requests` | `period.reopen` | BR-PER-003, BR-PER-009, BR-APR-001, BR-AUD-002, BR-APR-005 |
| UC-PER-005 | Approve a reopening | `POST /api/v1/period-reopen-requests/{id}/approve` | `period.reopen` | BR-PER-009, BR-PER-003, BR-APR-001, BR-APR-002, BR-AUD-002, BR-APR-005 |
| UC-PER-006 | The close checks of a period | `GET /api/v1/periods/{id}/checks` | `period.read` | BR-PER-008, BR-PER-005, BR-REP-008, BR-APR-005 |
| UC-PER-009 | Reject a reopening | `POST /api/v1/period-reopen-requests/{id}/reject` | `period.reopen` | BR-PER-009, BR-APR-001, BR-APR-002, BR-AUD-002, BR-APR-005 |
| UC-PER-010 | Request a fiscal year's closing entry | `POST /api/v1/year-closes` | `year_close.post` | BR-JRN-020, BR-JRN-022, BR-PER-012, BR-PER-013, BR-FIN-015, BR-APR-001, BR-APR-002, BR-APR-005 |
| UC-PER-011 | Approve a year's closing | `POST /api/v1/year-closes/{id}/approve` | `year_close.post` | BR-JRN-020, BR-JRN-021, BR-JRN-022, BR-FIN-015, BR-APR-001, BR-APR-002, BR-APR-005 |
| UC-PER-012 | Reject a year's closing | `POST /api/v1/year-closes/{id}/reject` | `year_close.post` | BR-JRN-020, BR-APR-001, BR-APR-002, BR-APR-005 |

---

## Use Cases

Every endpoint runs the checks of `UseCase-AUTH.md`, "Every authenticated request". Their failures (`AUTH_UNAUTHENTICATED`, `CSRF_TOKEN_INVALID`, `AUTH_FORBIDDEN`) are listed once per use case below and not described again.

### UC-PER-001: List the periods of a fiscal year

**Goal:** The user sees the twelve months of a year, which are open, and how many entries each holds.

**Description:** Returns the periods of one fiscal year in month order, each with the number of its entries. Since slice 13a each also says whether it is `FUTURE`, closed by the system (`forced`) or with pending items (`closedWithPending`), until when a reopening keeps it open (`reopenUntil`), its pending reopening request (`pendingReopen`), and for an open month a summary of its close checks (`checks`: how many blocking checks fail and how many warnings; no document counts, which UC-PER-006 gates by read code). A year that has not been opened returns an empty list, and the web then offers to open it (UC-PER-002).

| Field | Value |
|---|---|
| Primary Actor | Accounting user |
| Trigger | Opens Contabilidad, Períodos contables, or changes the year |

**Preconditions:** Permission `period.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-PER-001, BR-APR-005

**Prototype:** `ledgerPeriods` L2913-2919 (grouped by year, columns Período, Desde, Hasta, Partidas, Estado), view `VISTAS.periodos` L2927. Deliberate differences: one year at a time; the screen needs a permission (the prototype checks `ver`, and `cerrar` for the buttons).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the periods screen; the year is the current one in `America/Guatemala` |
| 2 | Web | Sends `GET /api/v1/periods?year=2026` |
| 3 | System | Reads the tenant's periods of that year under RLS, ordered by month, and counts the entries of each: every entry whose period it is, posted or voided, reversals included, as the prototype counts them |
| 4 | System | Answers `200` with the periods (twelve, or none) |
| 5 | Web | Shows one row per month with its dates, its number of entries ("Partidas") and a tag "Por abrir", "Abierto" or "Cerrado" (since 13a, with "Cerrado por el sistema", "Con pendientes", "Reabierto hasta DD/MM/YYYY", "Reapertura solicitada" and, for an open month, "{n} verificaciones pendientes"). With no rows it shows the empty state with "Abrir ejercicio 2026" for a user who holds `period.open` |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `period.read` |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A `year` that is not an integer, or any parameter other than `year`, answers `400` with `params.param`. `page`, `size` and `sort` are not accepted: the list is the fixed set of one year |

#### Alternative Flows

**A1: Without `year`** (at Step 2) [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Uses the current year in `America/Guatemala` |

#### API Endpoint

`GET /api/v1/periods`: synchronous. List shape with a fixed set (at most twelve items): **not paginated**. Filter whitelist: `year` (integer, default the current year). Sort: month ascending, fixed, not client-selectable.

**Counts:** `entryCount` is a COUNT, not a stored counter (`db/CLAUDE.md`, "Counters", rule 5). Measured on 2026-11-20 at the volume of `JournalIndexPlanTest` (three years of a busy tenant, 10 000 entries a month): an index-only scan of `journal_entry_period_idx`, p95 3.4 ms for the twelve months (40 warm runs of the statement on one idle connection), under the 12 ms of rule 3 and the 5 ms of rule 4. Under `EXPLAIN ANALYZE`, the measure the plan tests record, the same statement took 10.8 to 13.1 ms in three runs: that tool times each of the 120 000 rows through each node of the plan, so for a count of many rows it measures mostly itself, and the statement's own time is what decides here. That scan reads pages the visibility map marks all-visible; the newest entries of the current month are read from the table until vacuum marks them, which costs more than measured. The answers of UC-PER-002, UC-PER-003 and UC-PER-004 carry the same figure. Neither period nor entry gets a counter column: every posting into a month would update it, and the posting holds the period row shared.

**Sample Response** `200`, shortened to two items

```json
{
  "items": [
    { "id": "0193b1d0-3a00-7a10-8c01-000000000001", "year": 2026, "month": 1,
      "startsOn": "2026-01-01", "endsOn": "2026-01-31", "status": "CLOSED", "entryCount": 132,
      "closedAt": "2026-02-03T15:10:00Z", "closedBy": "0193a5c2-7d10-7c3a-9f41-2b6e8d0c1a11",
      "version": 2, "createdAt": "2026-01-02T15:00:00Z", "createdBy": "0193a5c2-7d10-7c3a-9f41-2b6e8d0c1a11",
      "updatedAt": "2026-02-03T15:10:00Z", "updatedBy": "0193a5c2-7d10-7c3a-9f41-2b6e8d0c1a11" },
    { "id": "0193b1d0-3a00-7a10-8c01-000000000002", "year": 2026, "month": 2,
      "startsOn": "2026-02-01", "endsOn": "2026-02-28", "status": "OPEN", "entryCount": 0,
      "closedAt": null, "closedBy": null,
      "version": 1, "createdAt": "2026-01-02T15:00:00Z", "createdBy": "0193a5c2-7d10-7c3a-9f41-2b6e8d0c1a11",
      "updatedAt": "2026-01-02T15:00:00Z", "updatedBy": "0193a5c2-7d10-7c3a-9f41-2b6e8d0c1a11" }
  ],
  "page": { "size": 12, "hasNext": false }
}
```

Since slice 13a each item also carries `"closedWithPending": false, "forced": false, "reopenUntil": null, "pendingReopen": null` and `"checks"`: `{ "blocking": 0, "warnings": 0 }` for an `OPEN` period, `null` otherwise; `status` may be `FUTURE`. `pendingReopen` is `{ "id", "reason", "requestedBy", "requestedAt", "version" }` of the month's `PENDIENTE` request. The checks summary asks `PeriodCloseChecks` with `lock = false` for each open month (at most three in a year: the previous, the current and a reopened one).

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PER-001-01 | Periods of an opened year | Year 2026 opened | Open the periods screen | Twelve rows, January to December, each with its dates and state | Dates match the month lengths, February included | e2e |
| TC-PER-001-02 | Body and order | Year opened | `GET ?year=2026` | `200`, twelve items | Months 1 to 12 in order; `startsOn` and `endsOn` are the month's first and last day; `page.hasNext` is false | api |
| TC-PER-001-03 | Year not opened | No periods for 2030 | `GET ?year=2030` | `200`, no items | `page.hasNext` is false | api |
| TC-PER-001-04 | Default year | Current year opened | `GET` without `year` | The periods of the current year in `America/Guatemala` | A clock moved across midnight UTC on 31 December still answers the local year | api |
| TC-PER-001-05 | Invalid parameters | none | `year=abc`; `sort=month`; `size=5` | `400 QUERY_PARAM_INVALID` for each | `params.param` names the parameter | api |
| TC-PER-001-06 | No permission | User without `period.read` | `GET` | `403 AUTH_FORBIDDEN` | `params.permission` is `period.read` | api |
| TC-PER-001-07 | Tenant isolation | Tenants A and B, both with 2026 opened | `GET` as a user of B | Only B's twelve periods | No id of A appears | api |
| TC-PER-001-08 | Year not opened on screen | No periods for the shown year | Open the periods screen; then as a user without `period.open` | The empty state offers "Abrir ejercicio" to the first user and no button to the second | | e2e |
| TC-PER-001-09 | Entries of each period | 2026 opened; two entries on 10 March, one on 5 April, then the first of March voided (its reversal is dated 10 March) | `GET ?year=2026`; then close March (UC-PER-003) | `200` | March `entryCount` 3 (the voided entry, its reversal and the other), April 1, the other ten 0; the answer of the close carries 3 too | api |
| TC-PER-001-10 | Counts are the tenant's own | Tenants A and B with 2026 opened; one entry in A's March | `GET ?year=2026` as a user of B | `200` | Every `entryCount` of B is 0 | api |
| TC-PER-001-12 | The states of 13a | 2026 opened with the clock in November (December `FUTURE`); March closed with a pending request; April reopened until a date; an open month with a balance check difference | `GET ?year=2026` | `200` | December `FUTURE` with `checks` null; March `pendingReopen` with its id, reason and requester; April `reopenUntil`; the open month `checks.blocking` 1; `closedWithPending` and `forced` false everywhere | api |
| TC-PER-001-13 | The states on screen | A `FUTURE` month and a month reopened until a date | Open the periods screen | "Por abrir" with no button; "Reabierto hasta DD/MM/YYYY" | | e2e |
| TC-PER-001-14 | The forced close's marks on screen | A month closed by the nightly pass with what was pending (UC-PER-003 A3: `forced` and `closedWithPending` true); the stack's pass is off (UC-PER-003 A4), so the API's real answer is patched on that month alone | Open the periods screen | "Cerrado" with "Cerrado por el sistema" and the warning tag "Con pendientes" under it; another month, unpatched, shows neither; December put back | | e2e |
| TC-PER-001-11 | Entries on screen | An entry posted today | Open the periods screen | The row of the current month shows its number of entries in "Partidas" | The figure equals the API's `entryCount` | e2e |

### UC-PER-002: Open a fiscal year

**Goal:** The user makes a year available for posting.

**Description:** Creates the twelve monthly periods of a year: since slice 13a (BR-PER-006) the months after the current one (America/Guatemala) are `FUTURE` and the others `OPEN`, so a year before the current one is all open (its old months are closed by 13b's forced close; loading a past year for history belongs to the onboarding plan) and the next year is all `FUTURE`. A year can be opened once. Nothing can be posted into a month whose period does not exist (BR-PER-004).

| Field | Value |
|---|---|
| Primary Actor | Accounting user |
| Trigger | Clicks "Abrir ejercicio" on the periods screen |

**Preconditions:** Permission `period.open`.

**Postconditions (Success):** Twelve `accounting_period` rows exist for the year, `FUTURE` after the current month and `OPEN` up to it, and an `audit_event` `fiscal_year.open` exists.

**Rules:** BR-PER-001, BR-PER-004, BR-TAX-014, BR-APR-005

**Prototype:** `ledgerAddYear` L2914 (a prompt that defaults to next year, no range check, creates the twelve months). Deliberate differences: the year is range-checked; opening an existing year is refused; the action needs a permission and is audited.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Abrir ejercicio 2027" (or types a year) |
| 2 | Web | Sends `POST /api/v1/fiscal-years` with `{ "year": 2027 }`, `Idempotency-Key` and `X-XSRF-TOKEN` |
| 3 | System | Runs the checks of "Every authenticated request" and validates the body: `year` an integer from 2000 to the year after the current one |
| 4 | System | In one transaction, inserts the twelve periods (`FUTURE` after the current month, `OPEN` the others) and the `audit_event` `fiscal_year.open` (entity type `fiscal_year`, no entity id; `after` holds the year) |
| 5 | System | Answers `201` with `Location: /api/v1/periods?year=2027` and the twelve periods in the list shape of UC-PER-001 |
| 6 | Web | Shows the twelve rows and a saved notice |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `period.open` |

**E2: Invalid body** (at Step 3) [api] `VALIDATION_FAILED` (BR-PER-004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A missing `year` gives `REQUIRED`; a value that is not an integer gives `INVALID_FORMAT`; a year outside the range gives `OUT_OF_RANGE` with `min` and `max`; any other field gives `UNKNOWN_FIELD`. Answers `400` with `fieldErrors` and creates nothing |

**E3: The year is already open** (at Step 4) `PER_YEAR_EXISTS` (BR-PER-004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The year already has periods, including when two requests open it at the same moment (the unique index lets one succeed). Answers `409` with `params.year` and creates nothing |
| 2 | Web | Shows the year's existing periods |

**E4: Missing `Idempotency-Key`** (at Step 3) [api] `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `400` with `fieldErrors` naming the header |

**E5: Same key, different request, or the first still running** (at Step 3) [api] `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` for the reused key, `409` while the first request runs (`API_CONVENTIONS.md`, section 8) |

**E6: Missing or wrong XSRF header** (at Step 3) [api] `CSRF_TOKEN_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` and creates nothing |

#### Alternative Flows

**A1: Replayed request** (at Step 2) [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The same key with the same body returns the original `201` and creates nothing more |

#### API Endpoint

`POST /api/v1/fiscal-years`: synchronous. **`Idempotency-Key` required** (a create). No `If-Match` (nothing exists to guard).

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "year": 2027 }
```

**Sample Response** `201`, `Location: /api/v1/periods?year=2027`: the list shape of UC-PER-001 with twelve items, each `"version": 1`; opened in 2026, every `"status"` is `"FUTURE"`.

**Error codes:** `PER_YEAR_EXISTS` (409), `VALIDATION_FAILED` (400), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PER-002-01 | Open the next year | User with `period.open`, 2027 not opened | Click "Abrir ejercicio 2027" | Twelve rows "Por abrir" appear | Since 13a a date in 2027 is refused until January comes (`JRN_PERIOD_FUTURE`) | e2e |
| TC-PER-002-02 | Twelve periods | 2027 not opened, the clock in 2026 | `POST { "year": 2027 }` | `201`, twelve items | Months 1 to 12, all `FUTURE`, `version` 1; `Location` header | api |
| TC-PER-002-13 | The current year (slice 13a) | The clock on 15/05/2026 (Guatemala) in a new company | `POST { "year": 2026 }`; then `{ "year": 2025 }` | `201` each | 2026: January to May `OPEN`, June to December `FUTURE`; 2025: all `OPEN` | api |
| TC-PER-002-14 | The years opened before 13a | Two companies with open months after the current one, one with an entry, a closed one (scratch database migrated to the version before) | Migrate | | The open months after the current one with no entry `FUTURE`, a version higher, in every company; the others unchanged; FORCE and the period's guard back on | api |
| TC-PER-002-03 | Audit event | 2027 not opened | `POST` | `201` | One `audit_event` `fiscal_year.open` with the actor and `after.year` 2027 | api |
| TC-PER-002-04 | Year already open | 2027 opened | `POST { "year": 2027 }` with a new key | `409 PER_YEAR_EXISTS` | `params.year` is 2027; still twelve periods | api |
| TC-PER-002-05 | Two requests at once | 2027 not opened | Two `POST`s at the same instant with different keys | One `201`, one `409 PER_YEAR_EXISTS` | Exactly twelve periods exist | api |
| TC-PER-002-06 | Year out of range | none | `year` 1999, and the year after next | `400 VALIDATION_FAILED` | `fieldErrors` has `year` `OUT_OF_RANGE` with `min` and `max`; nothing created | api |
| TC-PER-002-07 | Invalid body | none | No `year`; `"2027"`; `2027.5`; an extra field | `400 VALIDATION_FAILED` | `REQUIRED`, `INVALID_FORMAT`, `INVALID_FORMAT`, `UNKNOWN_FIELD` | api |
| TC-PER-002-08 | Replayed key | 2027 not opened | The same request twice with one key | The same `201` twice | One set of twelve periods and one audit event | api |
| TC-PER-002-09 | Missing key, reused key | none | No header; one key with two different years | `400 VALIDATION_FAILED`; `422 IDEMPOTENCY_KEY_REUSED` | Nothing created in either case | api |
| TC-PER-002-10 | No permission | User without `period.open` | `POST` | `403 AUTH_FORBIDDEN` | `params.permission` is `period.open`; nothing created | api |
| TC-PER-002-11 | Missing XSRF header | User with `period.open` | No `X-XSRF-TOKEN` | `403 CSRF_TOKEN_INVALID` | Nothing created | api |
| TC-PER-002-12 | Tenant isolation | 2027 opened in tenant A only | `POST { "year": 2027 }` as a user of B | `201` | A's periods unchanged; B has its own twelve | api |

### UC-PER-003: Close a period

**Goal:** The user stops a month from receiving entries.

**Description:** Sets one open period to closed. From then on no entry can be posted into it and no entry of it can be voided (BR-JRN-004, BR-JRN-008; slice 13b posts them in the current month instead). It can be reopened by a request another person approves (UC-PER-004, UC-PER-005). **13a** (BR-PER-008): the close asks every `ledger.api.PeriodCloseChecks` with `lock = true`; a blocking check that fails refuses it (E7), and a warning needs the person's confirmation (E8, `confirmWarnings`). A month reopened by an approval is closed the same way, which ends its reopening (`reopenUntil` cleared). **7b-1** (designed with UC-SAL, built with it): the close is refused while a document dated in the period waits for an outside party, a sale pending certification or with its cancellation pending (BR-PER-005, ADR-0018), asked of every implementation of `ledger.api.PeriodHolds` (E7; tested under UC-SAL-003, TC-SAL-003-18, whose test lives in `sales`, the holder).

| Field | Value |
|---|---|
| Primary Actor | Accounting user |
| Trigger | Clicks "Cerrar período" on the periods screen and confirms |

**Preconditions:** Permission `period.close`. The period is open.

**Postconditions (Success):** The period is `CLOSED` with `closedAt` and `closedBy`, its `version` is one higher, and a critical `audit_event` `period.close` exists.

**Rules:** BR-PER-002, BR-PER-005, BR-POS-007, BR-AUD-002, BR-APR-005, BR-PER-006, BR-PER-007, BR-PER-009, BR-PER-010, BR-PRL-037

**Revised with slice 20 (designed 2026-12-11, built with 20d):** `payroll` implements `ledger.api.PeriodCloseChecks` (`PayrollPeriodChecks`): BLOCKING while a pay period of the month is not `VALIDADO` or its `ORDINARIA` run, for each frequency with active labour files, is not `APROBADA`; WARNING for an approved run unpaid at the month's end (BR-PRL-037).

**Prototype:** `cerrarPeriodo` L2337-2342 (no confirmation, no checks, logs `PERIODO_CERRADO` as CRITICO), button in `ledgerPeriods` L2913. Deliberate differences: the web asks first (a destructive action, `destructive-actions.md`); the action needs the permission in the API and is guarded by the version; the approval plan of BR-APR-001 is not enforced yet (conflict #8).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Cerrar período" on an open month. The web asks "¿Cerrar el período 2026-10?" saying that no entry can be posted or voided in it until it is reopened, and the user confirms |
| 2 | Web | Sends `POST /api/v1/periods/{id}/close` with `If-Match: "<version>"` and `X-XSRF-TOKEN`; since 13a the dialog first shows the month's checks (UC-PER-006) and, when a warning fails, sends `{ "confirmWarnings": true }` once the user accepts it |
| 3 | System | Runs the checks of "Every authenticated request" |
| 4 | System | In one transaction, updates the row where the id and the version match and the status is `OPEN`, setting `CLOSED`, `closed_at`, `closed_by` and raising the version. The update waits for any posting in flight into this period to finish (the posting holds a shared lock on the row), so no entry can slip in after the close. 7b-1: holding the row, it then asks each `ledger.api.PeriodHolds` for the documents of the period still waiting (E7), so a sale issued or a void asked in the period meanwhile is counted. Since 13a: each `ledger.api.PeriodCloseChecks` with `lock = true` (E7, E8); a `FUTURE` period is refused first (E9); `reopen_until` and `reopen_request_id` are cleared |
| 5 | System | Inserts the `audit_event` `period.close` (entity: the period; `before` holds the status, `after` the status, the year and the month (since 13a also `forced` false and `warnings`, the codes of the warnings confirmed), which name the period in the audit log (UC-AUD-001); `severity` is `CRITICAL`) |
| 6 | System | Answers `200` with the period and the new `ETag` |
| 7 | Web | Updates the row to "Cerrado" and shows the saved notice |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `period.close`, whether or not the id exists |

**E2: Period not found** (at Step 4) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The id does not exist, belongs to another tenant or is not a UUID. Answers `404`, the same in the three cases |

**E3: Already closed** (at Step 4) `PER_ALREADY_CLOSED` (BR-PER-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The version matches but the status is `CLOSED` (the same request repeated). Answers `409`; nothing changes and no event is written |
| 2 | Web | Reloads the list |

**E4: Stale version** (at Step 4) `VERSION_CONFLICT`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `412` with `params.current` |
| 2 | Web | Reloads the list and says someone else changed the period |

**E5: Missing `If-Match`** (at Step 3) [api] `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `428` |

**E6: Missing or wrong XSRF header** (at Step 3) [api] `CSRF_TOKEN_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` |

**E7: Documents of the period wait for an outside party** (at Step 4) `PER_DOCUMENTS_PENDING` (BR-PER-005), 7b-1

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A holder answers documents of the period still waiting: `sales`, its sales dated in the month that are `PENDIENTE` (of certification) or `ANULACION_PENDIENTE` (`holder` `SALE`), and, since the fix round of 7d (2026-11-26, BR-POS-007), its cash sessions whose close waits for review with a close date in the month (`holder` `CASH_SESSION`: the review's entry posts on that date); and, since slice 12c stage 3, list approved by the user 2026-12-07 (BR-PER-005 widened by D4), `purchasing`, its supplier invoices dated in the month that wait for the authorisation of their differences (`PENDIENTE_AUTORIZACION` or `DIFERENCIA_RECHAZADA`, `holder` `SUPPLIER_INVOICE`: the authorisation posts on the invoice date; `purchasing.pay.WaitingInvoices`). The bridge until slice 13 takes the same read as its check 5. Answers `409` with `params.holder` and `params.count`; the transaction rolls back, nothing changes and no event is written |
| 1b | System | Since slice 13a every blocking check of BR-PER-008 answers this code ("The close checks"): the first failing one in the order of UC-PER-006, with `params.check` (its code), `params.holder` and `params.count` (ADR-0023, [design]: the code released with 7b-1 is kept) |
| 2 | Web | Says how many sales of the period wait for the FEL certifier and links to the sales list filtered by `felStatus` and the month (for `sale.read`); for `CASH_SESSION`, how many cash closes wait for review, with a link to "Sesiones de caja" filtered to "Pendiente de revisión" (for `cash.read`) |

**E8: A warning not confirmed** (at Step 4) `PER_CLOSE_WARNINGS` (BR-PER-008), slice 13a

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No blocking check fails but a warning does, and the body has no `"confirmWarnings": true`. Answers `409` with `params.check`, `params.holder`, `params.count` (the first failing warning) and `params.warnings` (how many fail); the transaction rolls back |
| 2 | Web | Shows the warnings and asks the user to confirm the close anyway |

**E9: A month the calendar has not reached** (at Step 4) `PER_PERIOD_FUTURE` (BR-PER-006), slice 13a

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The period is `FUTURE`. Answers `409`; nothing changes |

**E10: Invalid body** (at Step 3) [api] `VALIDATION_FAILED`, slice 13a

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The body is optional; `confirmWarnings` must be a boolean (`INVALID_FORMAT`); any other field gives `UNKNOWN_FIELD`. Answers `400` |

#### Alternative Flows

**A1: A posting is in flight** (at Step 4) [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An entry is being posted into the period at that moment. The close waits for it; the entry is posted and the period is then closed. An entry whose posting starts after the close is refused with `JRN_PERIOD_CLOSED` (UC-JRN-001, E5) |

**A2: The user cancels** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Chooses "Cancelar" in the question. Nothing is sent |

**A3: The system closes a month by force** (slice 13b; BR-PER-007, BR-PER-009, BR-PER-006) [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The nightly pass ("The nightly pass" below), for each company, after opening the started months, reads its `OPEN` months that may be due, oldest first: a month whose `reopen_until` has passed (wherever it is: the reopening's limit wins), else a December two or more back once today is after the company's December date of the next year (`period_setting`, default 31 March, a-60; 29 February read as the 28th in a common year), else any month two or more back. The previous and the current month are never closed by it unless reopened and past their limit |
| 2 | System | Each month in its own transaction: locks the row `FOR NO KEY UPDATE` as Step 4 does (a posting in flight commits first; a person's close of the same month waits, and the second to come finds it `CLOSED`), reads its state and due-ness again under the lock, and asks every `ledger.api.PeriodCloseChecks` with `lock = true`. It waits for no check: the month is `CLOSED` with `closed_by` null, `forced` true, `closed_with_pending` true when a blocking check fails, and `pending_snapshot` the failing checks as they counted (each `code`, `severity`, `holder`, `count`, `readCode`; `[]` when none failed); `reopen_until` and `reopen_request_id` are cleared and the version rises. The times are the application's clock |
| 3 | System | Inserts the `audit_event` `period.close` as the system actor, `CRITICAL`, with `after` the status, the year, the month, `forced` true, `reason` (`TWO_BACK`, `REOPEN_EXPIRED` or `DECEMBER_LIMIT`), `closedWithPending` and `pending` (the snapshot) |
| 4 | System | A month that fails (a deadlock with a document's lock, a database error) is logged and its transaction rolls back; the other months and the opening stay done, and the next pass tries it again. What the month left waiting is finished later in the current month: a sale's certification or cancellation (BR-JRN-019; a cancellation already asked, ADR-0023 amendment 2, accepted 2026-12-08), a cash close's review and a supplier invoice's authorisation (BR-JRN-018) |

**A4: The warnings to close the previous month** (slice 13b; BR-PER-010) [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | At 08:00 America/Guatemala, for each company: on the 20th (`DAY_20`) and on the month's last day (`LAST_DAY`), while the previous month is `OPEN` (UC-REP-004's `PERIOD_CLOSE_DUE` condition) |
| 2 | System | Inserts the row of `period_close_warning` for the month and the kind with `ON CONFLICT DO NOTHING`; only when it inserted, queues one email (ADR-0014, templates `ledger/period-close-due` and `ledger/period-close-last-day`) to every active user who accepted their invitation and whose profile grants `period.close` (`auth.api.UserGrants.holders`), naming the company (`tenant.name`), the month and the day the system will close it (A3: the 1st two months on, December after its date, or a reopened month's limit) |
| 3 | System | Any other day nothing is sent, and a day missed (the application down from 08:00 to the day's end) is not sent later; started on the day at 08:00 or later, the start-up run sends it |

#### API Endpoint

`POST /api/v1/periods/{id}/close`: synchronous; since 13a an optional body `{ "confirmWarnings": true }`. **`If-Match` required.** `Idempotency-Key` not used (the version makes a repeat harmless: the second attempt gets `412` or `409`).

**Headers Required:** `If-Match`, `X-XSRF-TOKEN`.

**Sample Response** `200`, `ETag: "3"`: the period as in UC-PER-001, with `"status": "CLOSED"`, `"closedAt"` and `"closedBy"` set and `"version": 3`.

**Error codes:** `PER_ALREADY_CLOSED` (409), `PER_DOCUMENTS_PENDING` (409, 7b-1; every blocking check since 13a), `PER_CLOSE_WARNINGS` (409, 13a), `PER_PERIOD_FUTURE` (409, 13a), `VALIDATION_FAILED` (400, 13a), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

E7 (7b-1) is tested under UC-SAL-003 (TC-SAL-003-18) and UC-SAL-004 (TC-SAL-004-05); its `CASH_SESSION` holder (fix round of 7d) under UC-POS-005 (TC-POS-005-14); its `SUPPLIER_INVOICE` holder (slice 12c stage 3) under UC-PAY-003 (TC-PAY-003-42) and UC-PAY-015 (TC-PAY-015-04).

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PER-003-01 | Close from the screen | User with `period.close`, an open month | Click "Cerrar período", confirm | The row shows "Cerrado" | Cancelling the question changes nothing | e2e |
| TC-PER-003-02 | Close | Open period at version 1 | `POST` with `If-Match: "1"` | `200`, `ETag: "2"` | `status` `CLOSED`, `closedBy` is the caller, `closedAt` set | api |
| TC-PER-003-03 | Audit event | Open period | `POST` | `200` | One `audit_event` `period.close` with the actor, the period id, `severity` `CRITICAL` | api |
| TC-PER-003-04 | Already closed | Closed period | `POST` with the current version | `409 PER_ALREADY_CLOSED` | No second event; `version` unchanged | api |
| TC-PER-003-05 | Stale version | Period at version 2 | `If-Match: "1"` | `412 VERSION_CONFLICT` | `params.current` is 2; status unchanged | api |
| TC-PER-003-06 | Missing `If-Match` | Open period | No header | `428 VERSION_REQUIRED` | Status unchanged | api |
| TC-PER-003-07 | A posting in flight | Open period; an entry posting held inside its transaction | `POST` close while the posting runs, then let it finish | The entry is posted, then the period is closed | The close returned only after the posting committed; a posting started after is `409 JRN_PERIOD_CLOSED` | api |
| TC-PER-003-08 | Closing and posting at the same instant | Open period | A close and 20 postings sent together | Every posting that got a number is in the books, every other is `409 JRN_PERIOD_CLOSED`, the period is closed | Every entry that got a number was committed before `closedAt` | api |
| TC-PER-003-09 | Unknown id | none | Random UUID; `abc` | `404 RESOURCE_NOT_FOUND` for both | Same body | api |
| TC-PER-003-10 | No permission | User without `period.close` | `POST` | `403 AUTH_FORBIDDEN` | `params.permission` is `period.close`; status unchanged | api |
| TC-PER-003-11 | Missing XSRF header | User with `period.close` | No header | `403 CSRF_TOKEN_INVALID` | Status unchanged | api |
| TC-PER-003-13 | A blocking check refuses (slice 13a) | A balance check run with 2 differences; an open month | `POST` close | `409 PER_DOCUMENTS_PENDING` | `params.check` `JRN_BALANCE_DIFFERENCES`, `params.holder` `BALANCE_CHECK`, `params.count` 2; status and version unchanged; no event | api |
| TC-PER-003-14 | A warning needs confirmation (slice 13a) | A test implementation answering one failing warning | `POST` close; then with `{ "confirmWarnings": true }` | `409 PER_CLOSE_WARNINGS`; then `200` | `params.check`, `params.warnings` 1; the event's `after.warnings` names the check | api |
| TC-PER-003-15 | A future month; a body (slice 13a) | A `FUTURE` period; an open one | `POST` close; `{ "confirmWarnings": "yes" }`; `{ "x": 1 }` | `409 PER_PERIOD_FUTURE`; `400 VALIDATION_FAILED` twice | `INVALID_FORMAT`, `UNKNOWN_FIELD` | api |
| TC-PER-003-16 | The checks run under the row's lock (slice 13a) | A test implementation that records how it was called | `POST` close | `200` | It was called with `lock = true` and the period's year and month | api |
| TC-PER-003-17 | The close dialog shows the checks (slice 13a) | An open month with a failing check | Click "Cerrar período" | The dialog lists the failing check and the close is refused with its message | | e2e |
| TC-PER-003-12 | Tenant isolation | Period of tenant A | `POST` as a user of B with `period.close` | `404 RESOURCE_NOT_FOUND` | A's period unchanged | api |
| TC-PER-003-18 | The months two back close by force, once (A3, slice 13b) | 2026 open; the pass of 01/12/2026 for the company | `PeriodJob.runFor` twice, and the next night | January to October `CLOSED`, November and December `OPEN`; then nothing | `forced` true, `closed_with_pending` false, `pending_snapshot` `[]`, `closed_by` null; ten `period.close` events of the system, `CRITICAL`, reason `TWO_BACK` | api |
| TC-PER-003-19 | A failing check closes it with what was pending (A3) | A weekly balance check with 3 differences | The pass of 01/12 | October `CLOSED` | `closed_with_pending` true; the snapshot holds `JRN_BALANCE_DIFFERENCES`, `BLOCKING`, count 3, `report.read`; the event names it; the list (UC-PER-001) shows `forced` and `closedWithPending` | api |
| TC-PER-003-20 | A reopened month stays open until its limit (A3, BR-PER-009) | March closed by the pass, reopened on 08/12 at 10:00 | Passes on 09/12, at 15/12 00:00 less a second, at 15/12 00:00 | Open, open, then `CLOSED` | `forced` true, `reopen_until` null; reason `REOPEN_EXPIRED` | api |
| TC-PER-003-21 | December waits for its date (A3, a-60) | 2026 and 2027 open; another company whose date is 29 February | Passes on 01/03/2027, 31/03/2027, 01/04/2027; the other's on 28/02 and 01/03/2027 | January 2027 closes on 01/03, December 2026 on 01/04; the other's December on 01/03 | Reason `DECEMBER_LIMIT` | api |
| TC-PER-003-22 | A person's close, a posting and the pass at once (A3, A1) | 01/12; October open | The close (`If-Match: "1"`), a posting dated 15/10 and the pass, together, four times | The close `200`, `409` or `412`; the posting `201` or `409`; never a `500` | October `CLOSED` with one `period.close` event; `forced` exactly when the person's close did not win | api |
| TC-PER-003-23 | The database keeps the reopening's limit and the forced marks (A3) | Months closed by the pass; March reopened | As the application role: write a closed month; set `forced` on an open one; a person's close with a snapshot; a forced close naming a person or without a snapshot; insert a closed or a reopened period; move `reopen_until` | Each refused | The guards' messages | api |
| TC-PER-003-24 | The pass at start-up catches a missed night up (A3) | No pass on 01/12; the application ready on 03/12 | The ready event's listener, enabled, over the company | January to October `CLOSED` | The listener is wired to `ApplicationReadyEvent`; it runs under the pass's advisory lock | api |
| TC-PER-003-25 | The warnings on the 20th and the last day, once each (A4) | November open; two holders of `period.close`, a reader | The job on 19, 20 (twice), 21 and 31/12; a company whose November is closed; one whose November was reopened on 18/12 | Emails on 20/12 and 31/12 only, to the two holders, once each; none for the closed one | The subject names the company and "noviembre de 2026", the text the day 01/01/2027 (the reopened one's 25/12/2026, its limit); two rows of `period_close_warning` with 2 recipients | api |
| TC-PER-003-26 | What a forced close left waiting finishes in the current month (A3) | On 20/10: a sale whose cancellation the certifier has not confirmed, a sale waiting for its certification, a cash close in review | The pass of 01/12; the certifier cancels one and rejects the other; the review confirmed | October `CLOSED` with `SAL_SALES_FEL_WAITING` and `POS_CLOSES_IN_REVIEW` pending | Both sales' entries keep 20/10 and are reversed on 01/12; the close's entry posts on 01/12 with its document date 20/10 | api |

### UC-PER-004: Request the reopening of a period

**Goal:** The user asks to reopen a closed month, with a reason, for another person to approve.

**Description:** Since slice 13a (c-21 b, c-74 b, the 13 list's Decision 1; ADR-0023, accepted 2026-12-08) a closed period is no longer reopened in one action: a holder of `period.reopen` records a request with a reason, and another holder approves or rejects it (UC-PER-005). Nothing changes in the period until the approval. Any closed month may be asked for. A month has at most one pending request. The request opens a one-step approval round, subject `PERIOD_REOPEN` (ADR-0017 as amended by ADR-0023), submitted by the requester. Replaces the direct reopening of the first ledger slice (`POST /api/v1/periods/{id}/reopen`, removed).

| Field | Value |
|---|---|
| Primary Actor | Accounting user |
| Trigger | Clicks "Solicitar reapertura" on a closed month, writes the reason and confirms |

**Preconditions:** Permission `period.reopen`. The period is closed and has no pending request.

**Postconditions (Success):** A `period_reopen_request` `PENDIENTE` with the reason and the requester, its open `PERIOD_REOPEN` round of one step, and a critical `audit_event` `period.reopen_request` exist. The period is unchanged.

**Rules:** BR-PER-003, BR-PER-009, BR-APR-001, BR-AUD-002, BR-APR-005

**Prototype:** `abrirPeriodo` L2343-2358 (a modal that requires a motive, "Indique el motivo.", then reopens at once). Deliberate differences: a request approved by another person (c-21 b); the reopening lasts at most 7 days (c-74 b).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Solicitar reapertura" on a closed month; a dialog asks for the reason, says another person must approve it and that the month stays open at most until the end of the 7th day; the user writes it and confirms |
| 2 | Web | Sends `POST /api/v1/periods/{id}/reopen-requests` with `{ "reason": "..." }`, `Idempotency-Key` and `X-XSRF-TOKEN` |
| 3 | System | Runs the checks of "Every authenticated request" and validates the body: `reason` text of 1 to 500 characters after trimming |
| 4 | System | In one transaction, locks the period `FOR NO KEY UPDATE` (the lock order of the close and the approval), checks it is `CLOSED` and has no pending request, inserts the request `PENDIENTE`, opens its round through the approval engine (submitted by the requester) and inserts the `audit_event` `period.reopen_request` (entity: the period; `after` holds the request id, the year, the month and the `reason`; `CRITICAL`) |
| 5 | System | Answers `201` with the request and `Location: /api/v1/periods?year=<year>` |
| 6 | Web | Shows the month's mark "Reapertura solicitada" and a saved notice |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `period.reopen` |

**E2: No reason** (at Step 3) [api] `VALIDATION_FAILED` (BR-PER-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A missing, `null` or blank `reason` gives `REQUIRED`; one over 500 characters gives `TOO_LONG` with `max`; any other field gives `UNKNOWN_FIELD`. Answers `400`; nothing changes |
| 2 | Web | The dialog keeps the confirm button disabled until there is a reason |

**E3: Period not found** (at Step 4) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `404`, the same for an unknown id, another tenant's id and a malformed one |

**E4: The period is not closed** (at Step 4) `PER_ALREADY_OPEN`, `PER_PERIOD_FUTURE` (BR-PER-003, BR-PER-006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An `OPEN` period answers `409 PER_ALREADY_OPEN`; a `FUTURE` one `409 PER_PERIOD_FUTURE`; nothing is written |

**E5: A request already waits** (at Step 4) `PER_REOPEN_PENDING` (BR-PER-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The month has a `PENDIENTE` request, including one sent at the same moment (the period's lock, then the partial unique index, decide). Answers `409` with `params.requestId`; nothing is written |

**E6: Missing `Idempotency-Key`; same key, different request, or the first still running** (at Step 3) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-PER-002 E4 and E5 |

**E7: Missing or wrong XSRF header** (at Step 3) [api] `CSRF_TOKEN_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` |

#### Alternative Flows

**A1: Replayed request** (at Step 2) [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The same key with the same body returns the original `201` and writes nothing more |

#### API Endpoint

`POST /api/v1/periods/{id}/reopen-requests`: synchronous. **`Idempotency-Key` required** (a create). No `If-Match`: the period's lock and the one pending request per month guard it.

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "reason": "Ajuste de la depreciación de octubre autorizado por gerencia" }
```

**Sample Response** `201`, `Location: /api/v1/periods?year=2026`

```json
{ "id": "0193b1d0-3a00-7a10-8c02-000000000001", "periodId": "0193b1d0-3a00-7a10-8c01-000000000010",
  "year": 2026, "month": 10, "status": "PENDIENTE",
  "reason": "Ajuste de la depreciación de octubre autorizado por gerencia",
  "requestedBy": "0193a5c2-7d10-7c3a-9f41-2b6e8d0c1a11", "requestedAt": "2026-12-08T15:10:00Z",
  "decidedBy": null, "decidedAt": null, "rejectReason": null, "reopenUntil": null, "version": 1 }
```

**Error codes:** `PER_ALREADY_OPEN` (409), `PER_PERIOD_FUTURE` (409), `PER_REOPEN_PENDING` (409), `VALIDATION_FAILED` (400), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PER-004-01 | Request from the screen | User with `period.reopen`, a closed month | Click "Solicitar reapertura", type a reason, confirm | The month shows "Reapertura solicitada" and stays "Cerrado" | The confirm button stays disabled with an empty reason | e2e |
| TC-PER-004-02 | Request | Closed period | `POST` with a reason | `201`, `status` `PENDIENTE` | The period is still `CLOSED`, its version unchanged; `GET /periods` shows `pendingReopen` with the request's id and reason; a `PERIOD_REOPEN` round is open with one step | api |
| TC-PER-004-03 | Audit event with the reason | Closed period | `POST` | `201` | One `audit_event` `period.reopen_request` with the actor, the period id, `after.reason` and `severity` `CRITICAL` | api |
| TC-PER-004-04 | Posting still refused | Closed period with a pending request | Post an entry dated in it | `409 JRN_PERIOD_CLOSED` | Nothing changes until the approval | api |
| TC-PER-004-05 | Reason required | Closed period | No reason; `null`; `"   "`; 501 characters; an extra field | `400 VALIDATION_FAILED` | `REQUIRED`, `REQUIRED`, `REQUIRED`, `TOO_LONG`, `UNKNOWN_FIELD`; nothing written | api |
| TC-PER-004-06 | Not closed | An open period; a `FUTURE` one | `POST` | `409 PER_ALREADY_OPEN`; `409 PER_PERIOD_FUTURE` | Nothing written | api |
| TC-PER-004-07 | One pending request | A pending request | A second `POST` with a new key | `409 PER_REOPEN_PENDING` | `params.requestId` is the first's; one request | api |
| TC-PER-004-08 | Two requests at once | Closed period | Two `POST`s at the same instant with different keys | One `201`, one `409 PER_REOPEN_PENDING` | One pending request, one open round | api |
| TC-PER-004-09 | Unknown id | none | Random UUID; `abc` | `404 RESOURCE_NOT_FOUND` for both | Same body | api |
| TC-PER-004-10 | No permission | User with `period.close` but not `period.reopen` | `POST` | `403 AUTH_FORBIDDEN` | `params.permission` is `period.reopen`; nothing written | api |
| TC-PER-004-11 | Missing XSRF header, missing key, replay | User with `period.reopen` | No XSRF header; no key; the same request twice with one key | `403 CSRF_TOKEN_INVALID`; `400 VALIDATION_FAILED`; the same `201` twice | One request | api |
| TC-PER-004-12 | Tenant isolation | Closed period of tenant A | `POST` as a user of B with `period.reopen` | `404 RESOURCE_NOT_FOUND` | No request in A | api |
| TC-PER-004-13 | The database keeps the request | A closed period | As the application role: a second pending request; a request for an open period; a change of a request's reason. As a superuser with the triggers off: a request with a blank reason | Each refused | `period_reopen_request_pending_uq`, `period_reopen_request_reason_ck`, `period_reopen_request_guard` | api |

### UC-PER-005: Approve a reopening

**Goal:** Another person approves a reopening request, and the month opens for a week.

**Description:** A holder of `period.reopen` other than the requester approves a pending request (one step, BR-PER-009; the engine's segregation, BR-APR-002, bars the requester). The approval opens the month until the end of the 7th day counting the day of the approval in America/Guatemala (`reopenUntil`: the start of the 8th day), unless a person closes it before (UC-PER-003); past `reopenUntil` the forced close of slice 13b closes it. The approval answers only the close it was asked about: the request keeps the period's version when it was made, and the database opens the month only at that version (`accounting_period_guard`). Its rejection is UC-PER-009 (one endpoint per use case, as the other approvals: UC-SUP-006 and UC-SUP-007). Slice 13a.

| Field | Value |
|---|---|
| Primary Actor | Accounting user (the approver) |
| Trigger | On the periods screen, reached also from "Por atender", clicks "Aprobar reapertura" on a month with a pending request |

**Preconditions:** Permission `period.reopen`. The request is `PENDIENTE`. The person is not its requester.

**Postconditions (Success):** The request `APROBADA` with `decidedBy`, `decidedAt` and `reopenUntil`; its round `APPROVED`; the period `OPEN` with `reopenUntil` and the request that reopened it, `closedAt` and `closedBy` cleared and `closedWithPending` and `forced` false, its version one higher; a critical `audit_event` `period.reopen`.

**Rules:** BR-PER-009, BR-PER-003, BR-APR-001, BR-APR-002, BR-AUD-002, BR-APR-005

**Prototype:** none (the prototype reopens in one action, `abrirPeriodo` L2343). Deliberate: c-21 b, c-74 b.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Sees the month's pending request, "Reapertura solicitada" with its reason, and clicks "Aprobar reapertura"; the web asks to confirm, repeating the reason and saying until when the month will be open. The requester is not named on the screen (`pendingReopen` carries the id; the audit log names them) [design] |
| 2 | Web | Sends `POST /api/v1/period-reopen-requests/{id}/approve` with `If-Match: "<request version>"` and `X-XSRF-TOKEN` |
| 3 | System | Runs the checks of "Every authenticated request" |
| 4 | System | In one transaction, locks the request's period `FOR NO KEY UPDATE`, then the request `FOR UPDATE`; checks the version and that it is `PENDIENTE`; approves its round through the engine (which refuses the requester); sets the request `APROBADA` and the period `OPEN` until `reopenUntil`; inserts the `audit_event` `period.reopen` (entity: the period; `after` holds the status, the year, the month, the reason, the requester, the request id and `reopenUntil`; `CRITICAL`) |
| 5 | System | Answers `200` with the request and the new `ETag` |
| 6 | Web | Shows the month "Abierto", "Reabierto hasta DD/MM/YYYY" |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `period.reopen` |

**E2: Request not found** (at Step 4) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `404`, the same for an unknown id, another tenant's id and a malformed one |

**E3: The requester approves** (at Step 4) `APR_SEGREGATION_OF_DUTIES` (BR-APR-002, BR-PER-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The requester approves their own request. Answers `422` with `params.step` `APPROVE` and `params.role` `SUBMITTER`; nothing changes |
| 2 | Web | Shows no decision buttons to the requester |

**E4: Not pending** (at Step 4) `PER_REOPEN_NOT_PENDING` (BR-PER-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The request was decided already (the version matched). Answers `409` with `params.status`; nothing changes |

**E5: Stale version; missing `If-Match`** (at Step 4) `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428` without the header |

**E6: Missing or wrong XSRF header** (at Step 3) [api] `CSRF_TOKEN_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` |

#### Alternative Flows

**A1: Reject** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Rechazar" instead: UC-PER-009 |

**A2: The reopened month is closed by hand** (after Step 6)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Closes the month before `reopenUntil` (UC-PER-003): the close clears `reopenUntil` and raises the period's version, so this approval does not open it again; a new request is needed |

**A3: The 7 days pass** (after Step 6)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The first nightly pass from `reopenUntil` on closes the month by force (UC-PER-003 A3, slice 13b; TC-PER-003-20) |

#### API Endpoint

`POST /api/v1/period-reopen-requests/{id}/approve`: synchronous. **`If-Match` required** (the request's version). `Idempotency-Key` not used (the version makes a repeat harmless). No body: one sent is not read, as in every approval (UC-INV-010, UC-SUP-006).

**Headers Required:** `If-Match`, `X-XSRF-TOKEN`.

**Sample Response** `200`, `ETag: "2"`: the request as in UC-PER-004, with `"status": "APROBADA"`, `"decidedBy"`, `"decidedAt"`, `"reopenUntil": "2026-12-15T06:00:00Z"` (the start of the 8th day in Guatemala, approved on 08/12/2026) and `"version": 2`.

**Error codes:** `APR_SEGREGATION_OF_DUTIES` (422), `PER_REOPEN_NOT_PENDING` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PER-005-01 | Approve from the screen | A pending request by another user | Click "Aprobar reapertura", confirm | The month shows "Abierto" and "Reabierto hasta" | The requester sees no decision buttons | e2e |
| TC-PER-005-02 | Approve | A pending request of March, approved on 08/12/2026 at 10:00 Guatemala | `POST approve` by another holder with `If-Match: "1"` | `200`, `ETag: "2"` | Request `APROBADA`, `decidedBy` the caller, `reopenUntil` 2026-12-15T06:00:00Z; March `OPEN` with the same `reopenUntil`, `closedAt` null; the round `APPROVED` | api |
| TC-PER-005-03 | Audit event | A pending request | Approve | `200` | One `period.reopen` by the approver with `after.reason`, `after.requestedBy`, `after.reopenUntil`, `CRITICAL` | api |
| TC-PER-005-04 | Posting after the approval | March closed, a request pending | Post in March; approve; post again | `409 JRN_PERIOD_CLOSED`; `200`; `201` | | api |
| TC-PER-005-05 | The requester cannot approve | A pending request | `approve` by its requester | `422 APR_SEGREGATION_OF_DUTIES` | `params.role` `SUBMITTER`, `params.step` `APPROVE`; nothing changes | api |
| TC-PER-005-06 | Not pending | An approved request | `approve` again with its current version | `409 PER_REOPEN_NOT_PENDING` | `params.status` `APROBADA` | api |
| TC-PER-005-07 | Stale version, missing `If-Match` | A pending request at version 1 | `If-Match: "0"`; none | `412 VERSION_CONFLICT`; `428 VERSION_REQUIRED` | `params.current` 1; nothing changes | api |
| TC-PER-005-08 | No permission, XSRF, unknown id | | Without `period.reopen`; without XSRF; a random id; a malformed one | `403 AUTH_FORBIDDEN`; `403 CSRF_TOKEN_INVALID`; `404 RESOURCE_NOT_FOUND` twice | | api |
| TC-PER-005-09 | Tenant isolation | A pending request of tenant A | `approve` as a holder of B | `404 RESOURCE_NOT_FOUND` | A's request pending | api |
| TC-PER-005-10 | Closed by hand before the limit | An approved reopening | Close the month (UC-PER-003); then, as the application role, open it again naming the same request | `200`; the update refused | `reopenUntil` and the request cleared; the approval does not answer the later close | api |
| TC-PER-005-11 | The database keeps the reopening | A closed period with a pending request | As the application role: set the period `OPEN` with no approved request; approve the request with its round still open; decide it as its requester | Each refused | `accounting_period_guard`, `period_reopen_request_guard` | api |

### UC-PER-006: The close checks of a period

**Goal:** The user sees what would stop a month's close, and where to look.

**Description:** Asks every module's `ledger.api.PeriodCloseChecks` for the period's checks (BR-PER-008), read without locks (`lock = false`): each check with its code, severity, holder, state, count and the permission that reads the list it links to. A line whose read permission the session lacks is still listed with its state, its `count` `null` (as UC-REP-006 gates each section; the close's refusal gives the same count to a holder of `period.close`). Any period: for an open month what its close would meet, for a closed one what is pending now. Slice 13a.

| Field | Value |
|---|---|
| Primary Actor | Accounting user |
| Trigger | Opens "Verificaciones" on a month of the periods screen, or the close's dialog |

**Preconditions:** Permission `period.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-PER-008, BR-PER-005, BR-REP-008, BR-APR-005, BR-PRL-037

**Revised with slice 20 (designed 2026-12-11, built with 20d):** payroll's two checks join the list (BR-PRL-037), each read with `payroll.read`.

**Prototype:** none (no checks, `cerrarPeriodo` L2337). Deliberate: c-22 c, c-72 b, c-87 c, c-118 b.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Verificaciones" on a month |
| 2 | Web | Sends `GET /api/v1/periods/{id}/checks` |
| 3 | System | Reads the period under RLS and asks each implementation for its checks with `lock = false`, in one read-only transaction |
| 4 | System | Answers `200` with the checks: blocking first, then warnings, each by holder and code |
| 5 | Web | Lists each check with a tag "Correcto", "Pendiente" (blocking) or "Aviso", its count and a link to its list for a user who reads it |

A `FUTURE` or `CLOSED` month answers its checks as they stand now, whatever its state: the depreciation's (check 6) then counts every asset whose quota for the month is not posted, a forecast for a `FUTURE` month and a lost quota for a `CLOSED` one. The screen offers "Verificaciones" on an open month only, and the periods' summary (UC-PER-001) and the control centre ask open months and those closed with pending items (Claude's note at 13a's merge, db-reviewer 2026-12-08).

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `period.read` |

**E2: Period not found** (at Step 3) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `404`, the same for an unknown id, another tenant's id and a malformed one |

**E3: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Any query parameter answers `400` with `params.param` |

#### Alternative Flows

**A1: A check the session may not read** (at Step 4) [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The line keeps its code, severity, holder, `passed` and `readCode`, with `count` `null` (BR-REP-008), and `oldestDays` `null` too |

**A2: The oldest's age** (at Step 4) [api] (slice 14e, BR-PER-008)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A line whose owner tells an age (`POS_DEPOSITS_IN_TRANSIT`: the oldest deposit still in transit, in days at the month's last day) carries `oldestDays`; every other line, and a passing one, `null` |

#### API Endpoint

`GET /api/v1/periods/{id}/checks`: synchronous. A fixed set, not paginated; no query parameter. Order fixed: severity (`BLOCKING`, then `WARNING`), holder, code.

**Counts:** each check counts with an aggregate over its owner's indexes (`sale_fel_open_idx`, `cash_session` by status, `bank_statement` by account and month, `account_book_lines` over the journal lines of the month, `supplier_invoice_waiting_idx`, the last `balance_check_run`); a company has a handful of bank accounts and open documents (`db/CLAUDE.md`, "Counters", rule 5). The same counts serve the close and the control centre.

**Sample Response** `200`

```json
{ "periodId": "0193b1d0-3a00-7a10-8c01-000000000011", "year": 2026, "month": 11, "status": "OPEN",
  "items": [
    { "code": "SAL_SALES_FEL_WAITING", "severity": "BLOCKING", "holder": "SALE", "passed": false, "count": 2, "readCode": "sale.read" },
    { "code": "TRE_RECONCILIATIONS_OPEN", "severity": "BLOCKING", "holder": "BANK_ACCOUNT", "passed": true, "count": 0, "readCode": "bank.read" },
    { "code": "POS_DEPOSITS_IN_TRANSIT", "severity": "WARNING", "holder": "CASH_DEPOSIT", "passed": false, "count": 2, "readCode": "cash.read", "oldestDays": 4 }
  ] }
```

**Error codes:** `RESOURCE_NOT_FOUND` (404), `QUERY_PARAM_INVALID` (400), `AUTH_FORBIDDEN` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PER-006-01 | Checks on screen | The demo's current month | Open "Verificaciones" on it | Every check of the month is listed with "Correcto" or "Pendiente" | A failing line links to its list | e2e |
| TC-PER-006-02 | Every check answered | An open month with nothing pending | `GET` | `200` | One line per check of every deployed implementation, each `passed`, with `count` 0 where the user holds its read code, in the fixed order | api |
| TC-PER-006-03 | A failing check per module | A sale pending certification, a cash session open, a bank movement with no closed reconciliation, a waiting invoice, a balance check with differences | `GET` (tested in each owner module) | `200` | Each matching line `passed` false with its count | api |
| TC-PER-006-04 | Counts gated by the read code | A user with `period.read` and not `report.read`; a balance check with differences | `GET` | `200` | `JRN_BALANCE_DIFFERENCES` keeps `passed` false with `count` `null` | api |
| TC-PER-006-05 | Unknown id, parameters, no permission | | A random id; `?x=1`; without `period.read` | `404`; `400 QUERY_PARAM_INVALID`; `403 AUTH_FORBIDDEN` | | api |
| TC-PER-006-06 | Tenant isolation | A balance check with differences in tenant A | `GET` A's period as a user of B; `GET` B's own month | `404`; B's checks all pass | No count of A reaches B | api |
| TC-PER-006-07 | Deposits in transit (slice 14e) | Two deposits in transit of 26/11 and 28/11 | `GET` for November with `cash.read`; without it | `200` | `POS_DEPOSITS_IN_TRANSIT` `WARNING`, count 2, `oldestDays` 4; without `cash.read` `count` and `oldestDays` `null` (tested as TC-POS-021-07) | api |

### UC-PER-009: Reject a reopening

**Goal:** Another person refuses a reopening request, with a reason.

**Description:** A holder of `period.reopen` other than the requester rejects a pending request with a reason (one step, BR-PER-009; the engine's segregation, BR-APR-002, bars the requester). The period does not change; the requester may ask again. Split from UC-PER-005 so each endpoint has its own use case (as UC-SUP-006 and UC-SUP-007). Slice 13a.

| Field | Value |
|---|---|
| Primary Actor | Accounting user (the approver) |
| Trigger | On the periods screen, reached also from "Por atender", clicks "Rechazar" on a month with a pending request |

**Preconditions:** Permission `period.reopen`. The request is `PENDIENTE`. The person is not its requester.

**Postconditions (Success):** The request `RECHAZADA` with `decidedBy`, `decidedAt` and `rejectReason`; its round `REJECTED` with the reason; the period unchanged; an `audit_event` `period.reopen_reject` (`WARNING`).

**Rules:** BR-PER-009, BR-APR-001, BR-APR-002, BR-AUD-002, BR-APR-005

**Prototype:** none (the prototype has no request to reject). Deliberate: c-21 b, c-74 b.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Sees the month's pending request with its reason and requester, clicks "Rechazar", writes the reason and confirms |
| 2 | Web | Sends `POST /api/v1/period-reopen-requests/{id}/reject` with `{ "reason": "..." }`, `If-Match: "<request version>"` and `X-XSRF-TOKEN` |
| 3 | System | Runs the checks of "Every authenticated request" and validates the body |
| 4 | System | In one transaction, locks the request's period `FOR NO KEY UPDATE`, then the request `FOR UPDATE`; checks the version and that it is `PENDIENTE`; rejects its round through the engine with the reason (which refuses the requester); sets the request `RECHAZADA` with `rejectReason`; leaves the period as it is; inserts the `audit_event` `period.reopen_reject` (entity: the period; `after` holds the year, the month, the request id and the reason; `WARNING`) |
| 5 | System | Answers `200` with the request and the new `ETag` |
| 6 | Web | The month shows "Cerrado" with no pending request; the requester may ask again |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `period.reopen` |

**E2: Request not found** (at Step 4) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `404`, the same for an unknown id, another tenant's id and a malformed one |

**E3: The requester rejects** (at Step 4) `APR_SEGREGATION_OF_DUTIES` (BR-APR-002, BR-PER-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The requester rejects their own request. Answers `422` with `params.step` `REJECT` and `params.role` `SUBMITTER`; nothing changes (the requester cannot withdraw a request in 13a) |

**E4: Not pending** (at Step 4) `PER_REOPEN_NOT_PENDING` (BR-PER-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The request was decided already (the version matched). Answers `409` with `params.status`; nothing changes |

**E5: Stale version; missing `If-Match`** (at Step 4) `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428` without the header |

**E6: No reason** (at Step 3) [api] `VALIDATION_FAILED` (BR-APR-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No `reason` of 1 to 500 characters (trimmed): `REQUIRED` or `TOO_LONG`; an unknown field `UNKNOWN_FIELD`. Answers `400` |

**E7: Missing or wrong XSRF header** (at Step 3) [api] `CSRF_TOKEN_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` |

#### Alternative Flows

**A1: Approve** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Aprobar reapertura" instead: UC-PER-005 |

#### API Endpoint

`POST /api/v1/period-reopen-requests/{id}/reject`: synchronous. **`If-Match` required** (the request's version). `Idempotency-Key` not used (the version makes a repeat harmless).

**Headers Required:** `If-Match`, `X-XSRF-TOKEN`, `Content-Type: application/json`.

**Sample Request**

```json
{ "reason": "El ajuste puede registrarse en el mes actual" }
```

**Sample Response** `200`, `ETag: "2"`: the request as in UC-PER-004, with `"status": "RECHAZADA"`, `"decidedBy"`, `"decidedAt"`, `"rejectReason"` and `"version": 2`.

**Error codes:** `APR_SEGREGATION_OF_DUTIES` (422), `PER_REOPEN_NOT_PENDING` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PER-009-01 | Reject from the screen | A pending request by another user | Click "Rechazar", write a reason, confirm | The month shows "Cerrado" with no pending request | | e2e |
| TC-PER-009-02 | Reject | A pending request | `POST reject` by another holder with a reason | `200`, `RECHAZADA` | `rejectReason`; the period still `CLOSED`, its version unchanged; the round `REJECTED`; a new request may then be made | api |
| TC-PER-009-03 | Audit event | A pending request | Reject | `200` | One `period.reopen_reject` with `after.reason`, `WARNING` | api |
| TC-PER-009-04 | The requester cannot reject | A pending request | `reject` by its requester | `422 APR_SEGREGATION_OF_DUTIES` | `params.role` `SUBMITTER`, `params.step` `REJECT`; nothing changes | api |
| TC-PER-009-05 | Not pending | An approved request | `reject` with its current version | `409 PER_REOPEN_NOT_PENDING` | `params.status` `APROBADA` | api |
| TC-PER-009-06 | No reason, stale version | A pending request | `{}`; a blank reason; 501 characters; an extra field; `If-Match: "0"` | `400 VALIDATION_FAILED`; `412 VERSION_CONFLICT` | `REQUIRED`, `REQUIRED`, `TOO_LONG`, `UNKNOWN_FIELD`; nothing changes | api |
| TC-PER-009-07 | No permission, XSRF, unknown id, tenant isolation | A pending request of tenant A | Without `period.reopen`; without XSRF; a random id; as a holder of B | `403`; `403`; `404`; `404` | A's request pending | api |

### UC-PER-010: Request a fiscal year's closing entry

**Goal:** A holder of `year_close.post` asks for the closing entry of a year that has ended, which another person approves.

**Description:** The request is made from 1 January of the next year while December of the year is `OPEN` (BR-JRN-022). It checks December's other blocking checks (BR-PER-008), reads the year's result lines (families 4 to 6, the closing lines left out, BR-FIN-015) and keeps their SHA-256 as the request's `fingerprint`; it opens a one-step `YEAR_CLOSE` round (ADR-0017 amendment 12) and posts nothing. The preview of what the entry would post is UC-JRN-005. Slice 22.

| Field | Value |
|---|---|
| Primary Actor | Accounting user (CONTADOR, FIN_GER or ADMIN) |
| Trigger | On "Cierre del ejercicio" under Periodos, picks the year and clicks "Solicitar cierre" |

**Preconditions:** Permission `year_close.post`. The year has ended in America/Guatemala; its December is `OPEN`; the role `YEAR_RESULT` names an account; no closing of the year is `PENDIENTE` or `CONTABILIZADO`.

**Postconditions (Success):** A `year_close` row `PENDIENTE` with its round `OPEN` (one step) and the fingerprint; no entry; an `audit_event` `year_close.request` (`CRITICAL`) with the year, the lines, the parts and the fingerprint.

**Rules:** BR-JRN-020, BR-JRN-022, BR-PER-012, BR-PER-013, BR-FIN-015, BR-APR-001, BR-APR-002, BR-APR-005, BR-AUD-002

**Prototype:** none (V231 has no year-end closing). Deliberate: c-20 c restricted by c-130 a, c-56 a, c-131 a (user, 2026-12-07); the standing decision of 2026-12-11.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Reads the preview (UC-JRN-005), clicks "Solicitar cierre" and confirms |
| 2 | Web | Sends `POST /api/v1/year-closes` with `{ "year": 2025 }`, `Idempotency-Key` and `X-XSRF-TOKEN` |
| 3 | System | Runs the checks of "Every authenticated request" and validates the body |
| 4 | System | In one transaction: December `FOR SHARE`, December's other blocking checks, the preview, the round, the closing row (`year_close_live_uq` makes a second live request fail), the audit event |
| 5 | System | Answers `201` with the closing and `Location` |

#### Error Flows

**E1: Invalid year** (at Step 3) `VALIDATION_FAILED` (BR-JRN-020)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `year` missing or not an integer of 2000 to 2999. Answers `400` |

**E2: The year has not ended** (at Step 4) `PER_YEAR_NOT_ENDED` (BR-JRN-020)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Today (America/Guatemala) is before 31 December of the year. Answers `409` with `params.year` |

**E3: A closing is live** (at Step 4) `PER_YEAR_CLOSE_EXISTS` (BR-JRN-020)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `PENDIENTE` or `CONTABILIZADO` already. Answers `409` with `params.closeId` and `params.status` |

**E4: December is closed** (at Step 4) `PER_DECEMBER_CLOSED` (BR-JRN-022, BR-PER-013)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `409` with `params.year`; reopen December first (UC-PER-004) |

**E5: Nothing to close** (at Step 4) `PER_YEAR_CLOSE_NOTHING` (BR-JRN-020)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The year has no December or no result account at a balance. Answers `422` |

**E6: No year result account** (at Step 4) `PER_SYSTEM_ACCOUNT_MISSING` (BR-COA-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The role `YEAR_RESULT` names no account. Answers `422` with `params.role` |

**E7: December's other checks** (at Step 4) `PER_YEAR_CLOSE_CHECKS_FAILED` (BR-PER-008)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A blocking check of December other than the closing's own fails. Answers `409` with `params.failed` (the codes) |

**E8: No permission; XSRF; repeated key** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`; `403 CSRF_TOKEN_INVALID`; the same `Idempotency-Key` answers the first answer |

#### Alternative Flows

**A1: Preview first** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the page and sees UC-JRN-005's preview before asking |

#### API Endpoint

`POST /api/v1/year-closes`: synchronous. **`Idempotency-Key` required.**

**Headers Required:** `Idempotency-Key`, `X-XSRF-TOKEN`, `Content-Type: application/json`.

**Sample Request**

```json
{ "year": 2025 }
```

**Sample Response** `201`, `Location: /api/v1/year-closes/{id}`, `ETag: "1"`:

```json
{ "id": "01a1...", "fiscalYear": 2025, "status": "PENDIENTE", "requestedBy": "...", "requestedAt": "2026-01-05T16:00:00Z", "decidedBy": null, "fingerprint": "3baea294...", "parts": [], "version": 1 }
```

**Error codes:** `PER_YEAR_NOT_ENDED` (409), `PER_YEAR_CLOSE_EXISTS` (409), `PER_DECEMBER_CLOSED` (409), `PER_YEAR_CLOSE_NOTHING` (422), `PER_SYSTEM_ACCOUNT_MISSING` (422), `PER_YEAR_CLOSE_CHECKS_FAILED` (409), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401)

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PER-010-01 | Request | A year ended, 2025's result 600.00 | `POST` `{year: 2025}` | `201` `PENDIENTE` | The fingerprint equals the preview's; one round `OPEN` with one step; no entry posted; one `year_close.request`, `CRITICAL` | api |
| TC-PER-010-02 | The year has not ended | Today in 2026 | `POST` `{year: 2026}` | `409 PER_YEAR_NOT_ENDED` |  | api |
| TC-PER-010-03 | One live closing | A closing `PENDIENTE` | `POST` again | `409 PER_YEAR_CLOSE_EXISTS` | `params.closeId` | api |
| TC-PER-010-04 | Nothing to close | A year with no December | `POST` `{year: 2024}` | `422 PER_YEAR_CLOSE_NOTHING` |  | api |
| TC-PER-010-05 | No year result account | A rejected closing; the role removed | `POST` | `422 PER_SYSTEM_ACCOUNT_MISSING` | `params.role` | api |
| TC-PER-010-06 | December closed | December `CLOSED` | `POST` | `409 PER_DECEMBER_CLOSED` |  | api |
| TC-PER-010-07 | December's other checks | A blocking check of December failing | `POST` | `409 PER_YEAR_CLOSE_CHECKS_FAILED` | `params.failed` | api |
| TC-PER-010-08 | Request from the screen | A year ended with result lines | Open "Cierre del ejercicio", pick the year, click "Solicitar cierre" | The page shows the closing "Pendiente" and its fingerprint |  | e2e |

### UC-PER-011: Approve a year's closing

**Goal:** Another holder of `year_close.post` approves the closing, which posts the closing entry.

**Description:** The approval (one step, BR-APR-002 bars the requester) locks the closing, then the year's periods `FOR NO KEY UPDATE` in month order (a posting in flight finishes first and later postings see the standing closing, BR-JRN-022), takes December's other blocking checks with `lock`, approves the round, reads the preview again and refuses a changed book (`PER_YEAR_CLOSE_CHANGED`), then posts each part as an entry `CI` dated 31 December through `Postings` (BR-JRN-020) and marks the closing `CONTABILIZADO`. Slice 22.

| Field | Value |
|---|---|
| Primary Actor | Accounting user (the approver) |
| Trigger | Opens the pending closing and clicks "Aprobar y contabilizar" |

**Preconditions:** Permission `year_close.post`; the closing `PENDIENTE`; the person is not its requester; December `OPEN`.

**Postconditions (Success):** The closing `CONTABILIZADO` with `decidedBy`, `decidedAt` and its parts; one entry `CI-YYYY-NNNNNN` per part posted with closing lines; the stored balances' closing columns; the round `APPROVED`; an `audit_event` `year_close.approve` (`CRITICAL`).

**Rules:** BR-JRN-020, BR-JRN-021, BR-JRN-022, BR-FIN-015, BR-PER-012, BR-APR-001, BR-APR-002, BR-AUD-002, BR-APR-005

**Prototype:** none. Deliberate: c-20 c restricted by c-130 a.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Reads the preview and the fingerprint, clicks "Aprobar y contabilizar" and confirms |
| 2 | Web | Sends `POST /api/v1/year-closes/{id}/approve` with `If-Match: "<version>"` and `X-XSRF-TOKEN` |
| 3 | System | Runs the checks of "Every authenticated request" |
| 4 | System | In one transaction: the closing `FOR NO KEY UPDATE`, the version and status, the year's periods `FOR NO KEY UPDATE`, December's other checks, the round's approval, the preview and its fingerprint, the year result account, each part's number, entry and `year_close_part` row, then the closing's update and the audit event |
| 5 | System | Answers `200` with the closing, its parts and the new `ETag` |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` |

**E2: Not found** (at Step 4) `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404` for an unknown id, another tenant's id and a malformed one |

**E3: The requester approves** (at Step 4) `APR_SEGREGATION_OF_DUTIES` (BR-APR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.role` `SUBMITTER`; nothing changes |

**E4: Not pending** (at Step 4) `PER_YEAR_CLOSE_STATUS_INVALID` (BR-JRN-020)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.status` |

**E5: Stale version; missing `If-Match`** (at Step 4) `VERSION_CONFLICT` (BR-JRN-020)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428` `VERSION_REQUIRED` |

**E6: The books changed** (at Step 4) `PER_YEAR_CLOSE_CHANGED` (BR-JRN-020)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The preview's fingerprint differs from the request's: a result line was posted or voided since. Answers `409`; nothing posts; reject and request again |

**E7: December's other checks, or December closed** (at Step 4) `PER_YEAR_CLOSE_CHECKS_FAILED` (BR-PER-008, BR-JRN-022)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` `PER_YEAR_CLOSE_CHECKS_FAILED` with `params.failed`, or `409 PER_DECEMBER_CLOSED` |

**E8: No year result account; period or account refusals** (at Step 4) `PER_SYSTEM_ACCOUNT_MISSING` (BR-COA-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422`; the posting's own codes (`JRN_PERIOD_CLOSED`, ...) otherwise; nothing posts |

#### Alternative Flows

**A1: Reject** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Rechazar" instead: UC-PER-012 |

#### API Endpoint

`POST /api/v1/year-closes/{id}/approve`: synchronous. **`If-Match` required.** `Idempotency-Key` not used (the version makes a repeat harmless).

**Headers Required:** `If-Match`, `X-XSRF-TOKEN`.

**Sample Request**

```json
(no body)
```

**Sample Response** `200`, `ETag: "2"`: the closing as in UC-PER-010 with `"status": "CONTABILIZADO"`, `"decidedBy"`, `"decidedAt"` and `"parts": [{ "partNo": 1, "entryNumber": "CI-2025-000001", "lineCount": 3 }]`.

**Error codes:** `APR_SEGREGATION_OF_DUTIES` (422), `PER_YEAR_CLOSE_STATUS_INVALID` (409), `PER_YEAR_CLOSE_CHANGED` (409), `PER_YEAR_CLOSE_CHECKS_FAILED` (409), `PER_DECEMBER_CLOSED` (409), `PER_SYSTEM_ACCOUNT_MISSING` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401)

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PER-011-01 | Approve | A pending closing | `POST approve` by another holder | `200` `CONTABILIZADO` | One entry `CI-2025-000001` dated 2025-12-31, origin `LEDGER`, three lines all `closing`; the round `APPROVED`; one `year_close.approve` | api |
| TC-PER-011-02 | Every result account at zero | The 2025 books | Approve | Result accounts net zero | Sales and salaries net 0 at 2025-12-31 operations and closing together, the year result account holds 600.00 credit; the stored closing columns agree with the lines; no drift | api |
| TC-PER-011-03 | The requester cannot approve | A pending closing | Approve by its requester | `422 APR_SEGREGATION_OF_DUTIES` | Nothing posts | api |
| TC-PER-011-04 | The books changed since the request; a stale version | A pending closing, then a new sale in 2025 | Approve; approve with version 7 | `409 PER_YEAR_CLOSE_CHANGED`; `412 VERSION_CONFLICT` | No `CI` entry | api |
| TC-PER-011-05 | Approve from the screen | A pending closing by another user | Click "Aprobar y contabilizar" and confirm | The page shows "Contabilizado" with its entry |  | e2e |
| TC-PER-011-06 | The closing flag is the database's | A posted closing | Read the lines; try to update `closing` as the owner | Closing entries' lines are `closing`, others not; `never update` |  | api |
| TC-PER-011-07 | The stored closing columns and their drift | A posted closing | Tamper a stored closing column as the owner | `account_period_balance_drift()` returns the account until it is put back |  | api |
| TC-PER-011-08 | The line guard refuses a result line in a closed year | A posted closing | As the owner, insert a manual entry with a sales line dated 2025-12-20 | Refused: `BR-JRN-021` |  | api |
| TC-PER-011-09 | An entry of the closing agrees with its part | A posted closing | As the owner, void the `CI` entry alone | Refused at commit; the entry stays `POSTED` |  | api |
| TC-PER-011-10 | An inactive result account is still closed | An income account made inactive with its balance | Request and approve | `CONTABILIZADO`; the closing line on it posts | The exemption of conflict #24 | api |
| TC-PER-011-11 | The year result account is held by its closing | A posted closing | Inactivate `311040101` as the owner | Refused: a balance-sheet account is inactivated at a zero balance | The guard counts the closing columns | api |
| TC-PER-011-12 | The approval waits for a posting in flight | A posting holding December `FOR SHARE` | Approve meanwhile | The approval waits and then answers `200` | BR-JRN-022 | api |
| TC-PER-011-13 | A result line in a closed year | A posted closing | Post a sale dated 2025-12-20 | `409 JRN_YEAR_CLOSED` | BR-JRN-021 | api |
| TC-PER-011-14 | The void of a result entry in a closed year | A posted closing | Void a 2025 sale | `409 JRN_YEAR_CLOSED` |  | api |
| TC-PER-011-15 | A balance-sheet line in a closed year | A posted closing | Post cash against capital dated 2025-12-20 | `201` |  | api |
| TC-PER-011-16 | The readers answer the same before, after and after the void | The 2025 and 2026 books | Read the income statement, the balance sheets and the trial balances before, after and after the void | The income statement is identical; the sheets balance with the same totals; 2026 opens with 600.00 on the year result account and nothing in the earlier years' result; after the void the earlier years' result is 600.00 again | BR-FIN-015 | api |
| TC-PER-011-17 | The trial balance's closing columns | A posted closing | Read the 2025 trial balance | The movement columns are the operations; "Cierre" holds the closing entry and balances; the closing balances are zero on result accounts |  | api |
| TC-PER-011-18 | A closing line on another account | A posted closing | As the owner, move one closing line to the cash account and check at commit | Refused at commit by the closing's agreement | BR-JRN-020 | api |
| TC-PER-011-19 | A part only while pending | A posted closing | As the owner, insert another part | Refused by `year_close_part_guard` | BR-JRN-020 | api |

### UC-PER-012: Reject a year's closing

**Goal:** Another holder refuses the closing request, with a reason.

**Description:** One step (BR-APR-002 bars the requester). Nothing posts; the requester may ask again. Slice 22.

| Field | Value |
|---|---|
| Primary Actor | Accounting user (the approver) |
| Trigger | Clicks "Rechazar" on a pending closing |

**Preconditions:** Permission `year_close.post`; the closing `PENDIENTE`; the person is not its requester.

**Postconditions (Success):** The closing `RECHAZADO` with `decidedBy`, `decidedAt` and `rejectReason`; the round `REJECTED`; an `audit_event` `year_close.reject` (`CRITICAL`).

**Rules:** BR-JRN-020, BR-APR-001, BR-APR-002, BR-AUD-002, BR-APR-005

**Prototype:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Rechazar", writes the reason and confirms |
| 2 | Web | Sends `POST /api/v1/year-closes/{id}/reject` with `{ "reason": "..." }`, `If-Match` and `X-XSRF-TOKEN` |
| 3 | System | Runs the checks and validates the body |
| 4 | System | Locks the closing, checks version and status, rejects the round with the reason, updates the closing, writes the audit event |
| 5 | System | Answers `200` with the closing |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` |

**E2: Not pending** (at Step 4) `PER_YEAR_CLOSE_STATUS_INVALID` (BR-JRN-020)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.status` |

**E3: The requester rejects** (at Step 4) `APR_SEGREGATION_OF_DUTIES` (BR-APR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` |

**E4: No reason** (at Step 3) `VALIDATION_FAILED` (BR-APR-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `reason` of 1 to 500 characters (trimmed): `REQUIRED` or `TOO_LONG`; an unknown field `UNKNOWN_FIELD`. `400` |

#### Alternative Flows

**A1: Approve** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Aprobar y contabilizar" instead: UC-PER-011 |

#### API Endpoint

`POST /api/v1/year-closes/{id}/reject`: synchronous. **`If-Match` required.**

**Headers Required:** `If-Match`, `X-XSRF-TOKEN`, `Content-Type: application/json`.

**Sample Request**

```json
{ "reason": "Falta un asiento de ajuste" }
```

**Sample Response** `200`, `ETag: "2"`: the closing with `"status": "RECHAZADO"` and `"rejectReason"`.

**Error codes:** `APR_SEGREGATION_OF_DUTIES` (422), `PER_YEAR_CLOSE_STATUS_INVALID` (409), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401)

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PER-012-01 | Reject | A pending closing | `POST reject` by another holder | `200` `RECHAZADO` | `rejectReason`; approving it later answers `409 PER_YEAR_CLOSE_STATUS_INVALID` | api |
| TC-PER-012-02 | A new request after a rejection | A rejected closing | `POST` the year again | `201` `PENDIENTE` | Two rows: `RECHAZADO`, `PENDIENTE` | api |
| TC-PER-012-03 | December does not close without its closing | December with result balances, no closing | `POST` December's close; approve a closing; close again | `409 PER_DOCUMENTS_PENDING` with `params.check` `PER_YEAR_CLOSE_MISSING`; then `200` | BR-PER-012 | api |

## The close checks (BR-PER-008, slice 13a)

`ledger.api.PeriodCloseChecks` replaces `ledger.api.PeriodHolds` (the 13 list's design; the other tracks code against this shape): `checks(period: PeriodRef, lock: Boolean): List<CloseCheck>`, a `CloseCheck` with `code`, `severity` (`BLOCKING`, `WARNING`), `count`, `holder` and `readCode`. Each implementation answers every one of its checks, `count` 0 when it passes. The close calls it with `lock = true` after it holds the period's row; UC-PER-006, UC-PER-001's summary and the control centre with `lock = false`. A module locks or reads what it needs, as the holds did: the documents that post in the period hold its row shared, so the close's lock orders them; a reconciliation's close, a cash session's opening and the weekly balance check take no period lock and are read as committed (Claude's choice, recorded). The depreciation check (6) is ordered with a generation or a void of the month and with an asset whose first month is the month (each holds the month's row shared); an asset whose first month is an earlier open month holds that month's row, so it may start waiting for this month while the close runs, uncounted, and its quota for the month is then lost as for any closed month (the 19 list's decision 7; Claude's choice at 13a's merge, recorded).

| Check | Code | Severity | Holder | Owner (class) | Counts | Read code |
|---|---|---|---|---|---|---|
| 1 | `SAL_SALES_FEL_WAITING` | BLOCKING | `SALE` | `sales` (`SalePeriodChecks`) | the sales dated in the month `PENDIENTE` or `ANULACION_PENDIENTE` (BR-PER-005) | `sale.read` |
| 1 | `POS_CLOSES_IN_REVIEW` | BLOCKING | `CASH_SESSION` | `sales` (`CashSessionPeriodChecks`) | the cash sessions `EN_REVISION` closed in the month (BR-POS-007) | `cash.read` |
| 2 | `TRE_RECONCILIATIONS_OPEN` | BLOCKING | `BANK_ACCOUNT` | `treasury` (`ReconciliationPeriodChecks`) | the bank accounts with book items of the month on their ledger account (`account_book_lines`) or a statement of the month not `DESCARTADO`, and no `CERRADO` statement of the month (Decision 5); a month the bank shows nothing in passes with an empty statement closed at the previous balance (UC-TRE-009 A5, slice 13b) | `bank.read` |
| 3 | `POS_SESSIONS_OPEN` | BLOCKING | `CASH_SESSION` | `sales` (`CashSessionPeriodChecks`) | the cash sessions opened in the month still `ABIERTA` | `cash.read` |
| 4 | `JRN_BALANCE_DIFFERENCES` | BLOCKING | `BALANCE_CHECK` | `ledger` (`BalanceCheckPeriodChecks`) | the differences of the last completed run (`OK` or `DIFFERENCES`) of the weekly check; 0 when none ever completed. A `FAILED` run leaves the last completed one in force. A difference blocks every month until a later run finds none (Claude's choice, recorded) | `report.read` |
| 5 | `PER_YEAR_CLOSE_MISSING` | BLOCKING | `YEAR_CLOSE` | `ledger` (`YearCloseCheck`) | for December only: 1 while some result account of the year has a balance and no closing entry stands, from 31 December of the year (BR-PER-012, slice 22); 0 otherwise and for every other month | `period.read` |
| 5 | `PUR_INVOICES_WAITING` | BLOCKING | `SUPPLIER_INVOICE` | `purchasing` (`WaitingInvoices`) | the supplier invoices dated in the month `PENDIENTE_AUTORIZACION` or `DIFERENCIA_RECHAZADA` (BR-PAY-021) | `supplier_invoice.read` |
| 6 | `AST_DEPRECIATION_MISSING` | BLOCKING | `ASSET` | `assets` (`DepreciationPeriodChecks`, slice 19a stage 5, built at 13a's merge) | the `ACTIVO` assets waiting for the month's depreciation (BR-AST-010: first month at or before it, no live depreciation of it, a quota above 0; `DepreciationQueue`, UC-AST-008's count) | `fixed_asset.read` |
| warning | `POS_DEPOSITS_IN_TRANSIT` | WARNING | `CASH_DEPOSIT` | `sales` (`CashSessionPeriodChecks`, slice 14e) | the cash deposits still `EN_TRANSITO` dated on or before the month's last day (BR-POS-015), with `oldestDays`, the oldest's age in days at that day (`CloseCheck.oldestDays`, null for a reader without the read code; `cash_deposit_status_date_idx`) | `cash.read` |
| 7 | `PRL_PERIODS_UNPAID` | BLOCKING | `PAYROLL` | `payroll` (`PayrollPeriodChecks`, slice 20d) | the pay periods of the month with labour files to pay that are not `VALIDADO` or have no `APROBADA` or `PAGADA` `ORDINARIA` run of their frequency (BR-PRL-037; a month with no pay period holds nothing, decided under the standing decision of 2026-12-11) | `payroll.read` |
| warning | `PRL_RUNS_UNPAID` | WARNING | `PAYROLL` | `payroll` (`PayrollPeriodChecks`, slice 20d) | the runs `APROBADA` and not paid whose period ends in the month (BR-PRL-037) | `payroll.read` |

The close's refusal keeps the code `PER_DOCUMENTS_PENDING` (released with 7b-1) for every blocking check, with `params.holder`, `params.count` and, since 13a, `params.check`: the first failing check in the order of UC-PER-006 (ADR-0023, [design]). A warning not confirmed answers `PER_CLOSE_WARNINGS`.

### Plugging a check in (the hand-off of slice 13a, stage 4)

For the tracks that add a check after 13a (19's depreciation, check 6; 14e's deposits in transit, a warning):

1. **Implement** `ledger.api.PeriodCloseChecks` as a Spring `@Component` in the owning module (for `assets`, say `DepreciationPeriodChecks`), beside `sales`'s `SalePeriodChecks` and `CashSessionPeriodChecks`, `treasury`'s `ReconciliationPeriodChecks`, `purchasing`'s `WaitingInvoices` and the ledger's `BalanceCheckPeriodChecks`. `PeriodChecks` collects every bean; nothing in the ledger is edited.
2. **Answer every one of its checks** each time, `count` 0 when it passes: a period's checks always list the same lines. The `code` is stable and prefixed by the owner's use-case prefix (`AST_DEPRECIATION_MISSING`); the `holder` is the module's holder code (`ASSET`), which `PER_DOCUMENTS_PENDING` names in `params.holder`; `readCode` is the permission that reads the list the line links to (a count the session may not read is answered `null`, BR-REP-008).
3. **Order.** The checks are sorted by severity, then holder, then code (`PeriodChecks.of`): the close's refusal names the first failing blocking check of that order (`params.check`). A new holder sorts by its code; nothing else depends on the order.
4. **Locks.** With `lock` true the close holds the period's row `FOR NO KEY UPDATE` and calls the check in its transaction: count what a concurrent document could change under the lock that document takes (a posting holds the period row `FOR SHARE`, so whatever posts is counted or waits). With `lock` false (UC-PER-006, UC-PER-001's summary, UC-REP-006) it is a plain read. Count through an index (`db/CLAUDE.md`, "Counters").
5. **A period's state.** A check reads the period it is given; a module that looks for open months itself (19a-2's depreciation queue reads `accounting_period`) must treat `FUTURE` as not open: since 13a the states are `FUTURE`, `OPEN` and `CLOSED` (BR-PER-006), and a `FUTURE` month refuses postings (`JRN_PERIOD_FUTURE`).
6. **Tests.** The owner module adds its line to TC-PER-006-03 (`GET /api/v1/periods/{id}/checks` with its failing document: the line `passed` false with its count) and a close refused with `PER_DOCUMENTS_PENDING` whose `params.check` is its code (as `SupplierInvoiceWaitingApiTest`, TC-PAY-003-42).
7. **Rows and texts.** Its row in the table above (code, severity, holder, owner, counts, read code), BR-PER-008's Enforced-by line, and on the web the code's name (`ledger.periods.checks.code.<CODE>`), its link (`checkLink` in `web/projects/areas/ledger/src/periods/period-checks.ts`) and its entry in `KNOWN_CHECKS`; until then an unknown code shows as itself.

## The nightly pass (BR-PER-006, slice 13a; BR-PER-007, slice 13b)

`ledger.per.PeriodOpening`, a scheduled job at 00:30 America/Guatemala (the 13 list's Decision 4), one pass at a time across instances (a PostgreSQL advisory lock, as `BalanceCheck`), for every company with users (`ledger.api.PeriodJob.runFor`, one company's pass):

1. **The opening** (13a), in one transaction (`TenantTransaction`): the `FUTURE` periods whose first day is on or before today become `OPEN` by a conditional update, each with the audit event `period.open` (`CRITICAL`, the system actor). Idempotent: a second run, or a posting that opened the month first (UC-JRN-001 A-open), finds nothing to open.
2. **The forced close** (13b, UC-PER-003 A3): each due month in its own transaction, oldest first. A company or a month that fails is logged and the others go on.

**The catch-up** (13b): the same pass runs once when the application is ready (`ApplicationReadyEvent`), so a night the application was down is done at its next start; between starts, the first posting or period check into a started month opens it (13a). The warnings (UC-PER-003 A4, `PeriodWarnings`) run at 08:00, and once at start-up when it is 08:00 or later. Both schedules and both start-up runs are off with `bba.periods.jobs.enabled: false`: on by default (`application.yml`), off on the local and e2e stacks (the `dev` profile) and in the api tests (`application-test.yml`), which run one company's pass by hand, since a pass over the shared database would close the other tests' months; on in production and on the AWS demo (the user, 2026-12-08; ADR-0023 amendment 2, point 5). A failure at start-up is logged and never stops the application.

**The depreciation and the forced close** (noted, not locked; the advisor's call, 13b stage 3): a depreciation run holds its month's row shared while it posts, so the forced close waits for it and counts it, as a person's close does. An asset whose first month is an earlier open month may start waiting for the closing month while the pass runs, uncounted in the snapshot; its quota for that month is then lost as for any closed month (the 19 list's decision 7). Since 13b the depreciation's waiting months (`DepreciationQueue.waitingMonths`) also count a `FUTURE` month the calendar has reached (TC-AST-008-05).

---

## Implementation Status

| UC | Status |
|---|---|
| UC-PER-001 | Implemented (backend and web); slice 13a's states: backend (stage 2) and web (stage 3) implemented |
| UC-PER-002 | Implemented (backend and web); slice 13a's `FUTURE` months: backend (stage 2) and web (stage 3) implemented |
| UC-PER-003 | Implemented (backend and web); A3 and A4 (the system's forced close and the warnings, slice 13b stage 3): backend implemented 2026-12-08 (`PeriodForcedClose`, `PeriodOpening` as `ledger.api.PeriodJob`, `PeriodWarnings`; `V20261209000900__per_forced_close`), the web's marks with stage 4; E7 (`PER_DOCUMENTS_PENDING`, BR-PER-005) designed with increment 7b-1, backend built with UC-SAL (2026-11-25: `ledger.api.PeriodHolds`, implemented by `sales`; TC-SAL-003-18, TC-SAL-004-05); the web's message for it waits for the web of 7b-1; slice 13a's checks (`ledger.api.PeriodCloseChecks`, E7..E9): backend (stage 2) and web (stage 3) implemented |
| UC-PER-004 | Revised with slice 13a (a request): backend (stage 2) and web (stage 3) implemented |
| UC-PER-005 | Implemented (backend and web, slice 13a stages 2 and 3) |
| UC-PER-006 | Implemented (backend and web, slice 13a stages 2 and 3) |
| UC-PER-009 | Implemented (backend and web, slice 13a stages 2 and 3) |
| UC-PER-010 | Implemented (backend and web, slice 22) |
| UC-PER-011 | Implemented (backend and web, slice 22) |
| UC-PER-012 | Implemented (backend and web, slice 22) |

The web (2026-11-18): the periods screen at `/contabilidad/periodos` with the year in the URL. A year that is not opened offers "Abrir ejercicio" to a user with `period.open`. The e2e case TC-PER-002-01 opens the first unopened year in range and is skipped when there is none, because an opened year cannot be undone on a persistent stack.

The web of slice 13a (stage 3, 2026-12-08): on the periods screen each month's state with its marks under it ("Por abrir" in the info tone, "Reabierto hasta el DD/MM/YYYY" (the day before `reopenUntil`), "Cerrado por el sistema", "Con pendientes", "Reapertura solicitada" with the request's reason, and "{n} verificaciones pendientes" from `checks`); "Verificaciones" on an open month and "Cerrar" open one dialog (`period-checks-dialog.ts`) that lists the month's checks (UC-PER-006: "Correcto", "Pendiente", "Aviso", the count for who reads it, "Ver la lista" for a failing check whose list the user reads); in close mode it closes through the API, sending `confirmWarnings` when a warning fails, and shows a refusal inline with the checks read again. It replaces the 7d banner of the cash closes in review (UC-PER-003 E7): each failing check now links to its own list. "Solicitar reapertura" asks with a reason (one `Idempotency-Key` per dialog); "Aprobar" and "Rechazar" (with a reason) are offered to a holder of `period.reopen` who did not ask (the API decides, BR-APR-002), the approval saying until which day the month will be open. The requester is not named on the screen: `pendingReopen` carries the id only [design].

The number of entries (2026-11-20): `entryCount` on every period the API returns (`PeriodEntryCountApiTest`), the column "Partidas" on the screen. Below the sm width the column is hidden with the two dates, so the close and reopen buttons stay in view on a phone.

## Error Codes Used

| Code | HTTP | Used by |
|---|---|---|
| `AUTH_FORBIDDEN` | 403 | UC-PER-001..004 |
| `AUTH_UNAUTHENTICATED` | 401 | UC-PER-001..004 |
| `CSRF_TOKEN_INVALID` | 403 | UC-PER-002..004 |
| `IDEMPOTENCY_IN_PROGRESS` | 409 | UC-PER-002 |
| `IDEMPOTENCY_KEY_REUSED` | 422 | UC-PER-002 |
| `PER_ALREADY_CLOSED` | 409 | UC-PER-003 |
| `PER_ALREADY_OPEN` | 409 | UC-PER-004 |
| `PER_CLOSE_WARNINGS` | 409 | UC-PER-003 (E8, slice 13a) |
| `PER_PERIOD_FUTURE` | 409 | UC-PER-003 (E9), UC-PER-004 (E4), slice 13a |
| `PER_REOPEN_NOT_PENDING` | 409 | UC-PER-005, UC-PER-009 (slice 13a) |
| `PER_REOPEN_PENDING` | 409 | UC-PER-004 (slice 13a) |
| `PER_YEAR_CLOSE_EXISTS` | 409 | UC-PER-010 (E3, slice 22) |
| `PER_YEAR_CLOSE_STATUS_INVALID` | 409 | UC-PER-011, UC-PER-012, UC-JRN-006 (slice 22) |
| `PER_YEAR_CLOSE_CHANGED` | 409 | UC-PER-011 (E6, slice 22) |
| `PER_YEAR_CLOSE_NOTHING` | 422 | UC-PER-010 (E5, slice 22) |
| `PER_DECEMBER_CLOSED` | 409 | UC-PER-010, UC-PER-011, UC-JRN-006 (slice 22) |
| `PER_YEAR_NOT_ENDED` | 409 | UC-PER-010 (E2, slice 22) |
| `PER_YEAR_CLOSE_CHECKS_FAILED` | 409 | UC-PER-010, UC-PER-011 (slice 22) |
| `PER_SYSTEM_ACCOUNT_MISSING` | 422 | UC-PER-010, UC-PER-011 (slice 22) |
| `APR_SEGREGATION_OF_DUTIES` | 422 | UC-PER-005, UC-PER-009 (slice 13a) |
| `PER_DOCUMENTS_PENDING` | 409 | UC-PER-003 (E7, increment 7b-1; `holder` `CASH_SESSION` since the fix round of 7d, `SUPPLIER_INVOICE` since slice 12c) |
| `PER_YEAR_EXISTS` | 409 | UC-PER-002 |
| `QUERY_PARAM_INVALID` | 400 | UC-PER-001 |
| `RESOURCE_NOT_FOUND` | 404 | UC-PER-003, UC-PER-004 |
| `VALIDATION_FAILED` | 400 | UC-PER-002 (field codes `REQUIRED`, `INVALID_FORMAT`, `OUT_OF_RANGE`, `UNKNOWN_FIELD`), UC-PER-004 (`REQUIRED`, `TOO_LONG`, `UNKNOWN_FIELD`) |
| `VERSION_CONFLICT` | 412 | UC-PER-003, UC-PER-004 |
| `VERSION_REQUIRED` | 428 | UC-PER-003, UC-PER-004 |

## Permissions Summary

| Permission | Use cases | Profiles |
|---|---|---|
| `period.read` | UC-PER-001, UC-PER-006 | `ADMIN`, `CONTADOR`, `FIN_GER`, `AUDITOR` |
| `period.open` | UC-PER-002 | `ADMIN`, `FIN_GER` |
| `period.close` | UC-PER-003 | `ADMIN`, `FIN_GER` |
| `period.reopen` | UC-PER-004, UC-PER-005, UC-PER-009 (another holder than the requester) | `ADMIN`, `FIN_GER` |
| `year_close.post` | UC-PER-010, UC-PER-011, UC-PER-012, UC-JRN-006 (the approver is another holder than the requester; the voider a third) | `ADMIN`, `CONTADOR`, `FIN_GER` |

Audit actions written by this module (ADR-0010): `year_close.request`, `year_close.approve`, `year_close.reject` and `year_close.void` (since slice 22, all `CRITICAL`), `fiscal_year.open`, `period.close` (since slice 13b also the system's forced close, A3), `period.reopen` (since 13a written by the approval, UC-PER-005), and since slice 13a `period.open` (the system's opening of a `FUTURE` month, CRITICAL), `period.reopen_request` (CRITICAL) and `period.reopen_reject` (WARNING).
