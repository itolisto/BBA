# UseCase-PER

## Module Overview

The accounting periods of a tenant: the twelve calendar months of a fiscal year, each open or closed (BR-PER-001, BR-TAX-014). A period gates the journal: an entry can only be posted into an open period (BR-JRN-004). Backend module `ledger`, package `ledger.per`; web area `ledger`.

Written so far (first ledger slice, designed 2026-11-17): UC-PER-001..004; the number of entries of each period was added to UC-PER-001 on 2026-11-20 (roadmap increment 0, approved by the user). The decisions below are defaults taken when the user answered "continue" to the plan, and are listed in "Open points" to confirm.

Not written yet, with where each belongs:

- The PERIOD approval plan (capture, review, approval before a close): not designed (UC-APR-001 shows the plans the engine runs since slice 23a, none for a period). Until then a close is one action (BR-PER-002, conflict #8).
- Checks before a close (trial balance, pending approvals, earlier periods closed): the prototype has none (`cerrarPeriodo` L2337-2341); they belong with the PERIOD approval plan (not designed) or with a decision of their own; the books and statements add none.
- A year-end closing entry: not in the prototype (no separate fiscal-year close) and not needed by the reports, which open each year by computation (BR-FIN-007). If the accountant wants one in the books, it is a new use case in UseCase-FIN.

## Open points

- **Periods in advance.** The prototype creates a month the first time something is posted into it. Here a year is opened by an action and posting into a month with no period is refused (BR-PER-004, BR-JRN-004). The tenants of the demo seeds get 2026 opened by the seeds. Default taken; to confirm.
- **Close in one action.** Decided 2026-11-18 (conflict #8): one action now; when UC-APR exists a tenant can require the PERIOD approval plan.
- **Severity of the audit events.** Decided 2026-11-18: `audit_event` has a `severity` column (ADR-0010 as amended); closing and reopening write `CRITICAL` (BR-AUD-002).
- **Permissions.** `period.read`, `period.open` and `period.reopen` are new; the prototype's single `cerrar` closed and reopened. Assignment confirmed 2026-11-18 (`PERMISSIONS.md`).
- **Year range.** 2000 to the year after the current one is a proposal (BR-PER-004).

## Entities

| Table | Scope | Holds |
|---|---|---|
| `accounting_period` | tenant, RLS | `year`, `month` (1 to 12), `starts_on` and `ends_on` (the first and last day, computed by the database from year and month), `status` (`OPEN` / `CLOSED`), `closed_at` and `closed_by` (null while open), standard columns |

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
| Checks before a close: none | none | deferred: the PERIOD approval plan, not designed |
| "Reabrir": modal with a required motive ("Indique el motivo."); `PERIODO_REABIERTO`, CRITICO, with the motive (L2343-2358) | UC-PER-004 | same; deliberate: its own permission `period.reopen`, a length limit, `If-Match` |
| Any closed period can be reopened, not only the last one | UC-PER-004 | same |
| A closed period refuses an entry and a reversal (L2849) | UC-JRN-001 E5, UC-JRN-004 E3 | same |
| A year-end closing entry: none (no code produces a `CI` entry) | none | same: the reports open each year by computation (BR-FIN-007) |
| One permission `cerrar` for both buttons (L2913) | `period.read`, `period.open`, `period.close`, `period.reopen` | deliberate: confirmed 2026-11-18 |

---

## Use Cases by Actor

### Accounting user Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-PER-001 | List the periods of a fiscal year | `GET /api/v1/periods` | `period.read` | BR-PER-001, BR-APR-005 |
| UC-PER-002 | Open a fiscal year | `POST /api/v1/fiscal-years` | `period.open` | BR-PER-001, BR-PER-004, BR-TAX-014, BR-APR-005 |
| UC-PER-003 | Close a period | `POST /api/v1/periods/{id}/close` | `period.close` | BR-PER-002, BR-PER-005, BR-AUD-002, BR-APR-005 |
| UC-PER-004 | Reopen a period | `POST /api/v1/periods/{id}/reopen` | `period.reopen` | BR-PER-003, BR-AUD-002, BR-APR-005 |

---

## Use Cases

All four endpoints run the checks of `UseCase-AUTH.md`, "Every authenticated request". Their failures (`AUTH_UNAUTHENTICATED`, `CSRF_TOKEN_INVALID`, `AUTH_FORBIDDEN`) are listed once per use case below and not described again.

### UC-PER-001: List the periods of a fiscal year

**Goal:** The user sees the twelve months of a year, which are open, and how many entries each holds.

**Description:** Returns the periods of one fiscal year in month order, each with the number of its entries. A year that has not been opened returns an empty list, and the web then offers to open it (UC-PER-002).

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
| 5 | Web | Shows one row per month with its dates, its number of entries ("Partidas") and a tag "Abierto" or "Cerrado". With no rows it shows the empty state with "Abrir ejercicio 2026" for a user who holds `period.open` |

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
| TC-PER-001-11 | Entries on screen | An entry posted today | Open the periods screen | The row of the current month shows its number of entries in "Partidas" | The figure equals the API's `entryCount` | e2e |

### UC-PER-002: Open a fiscal year

**Goal:** The user makes a year available for posting.

**Description:** Creates the twelve monthly periods of a year, all open. A year can be opened once. Nothing can be posted into a month whose period does not exist (BR-PER-004).

| Field | Value |
|---|---|
| Primary Actor | Accounting user |
| Trigger | Clicks "Abrir ejercicio" on the periods screen |

**Preconditions:** Permission `period.open`.

**Postconditions (Success):** Twelve `accounting_period` rows exist for the year, all `OPEN`, and an `audit_event` `fiscal_year.open` exists.

**Rules:** BR-PER-001, BR-PER-004, BR-TAX-014, BR-APR-005

**Prototype:** `ledgerAddYear` L2914 (a prompt that defaults to next year, no range check, creates the twelve months). Deliberate differences: the year is range-checked; opening an existing year is refused; the action needs a permission and is audited.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Abrir ejercicio 2027" (or types a year) |
| 2 | Web | Sends `POST /api/v1/fiscal-years` with `{ "year": 2027 }`, `Idempotency-Key` and `X-XSRF-TOKEN` |
| 3 | System | Runs the checks of "Every authenticated request" and validates the body: `year` an integer from 2000 to the year after the current one |
| 4 | System | In one transaction, inserts the twelve periods with status `OPEN` and the `audit_event` `fiscal_year.open` (entity type `fiscal_year`, no entity id; `after` holds the year) |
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

**Sample Response** `201`, `Location: /api/v1/periods?year=2027`: the list shape of UC-PER-001 with twelve items, each `"status": "OPEN"`, `"version": 1`.

**Error codes:** `PER_YEAR_EXISTS` (409), `VALIDATION_FAILED` (400), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PER-002-01 | Open the next year | User with `period.open`, 2027 not opened | Click "Abrir ejercicio 2027" | Twelve open rows appear | The posting screen accepts a date in 2027 afterwards | e2e |
| TC-PER-002-02 | Twelve open periods | 2027 not opened | `POST { "year": 2027 }` | `201`, twelve items | Months 1 to 12, all `OPEN`, `version` 1; `Location` header | api |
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

**Description:** Sets one open period to closed. From then on no entry can be posted into it and no entry of it can be voided (BR-JRN-004, BR-JRN-008). It can be reopened with a motive (UC-PER-004). **7b-1** (designed with UC-SAL, built with it): the close is refused while a document dated in the period waits for an outside party, a sale pending certification or with its cancellation pending (BR-PER-005, ADR-0018), asked of every implementation of `ledger.api.PeriodHolds` (E7; tested under UC-SAL-003, TC-SAL-003-18, whose test lives in `sales`, the holder).

| Field | Value |
|---|---|
| Primary Actor | Accounting user |
| Trigger | Clicks "Cerrar período" on the periods screen and confirms |

**Preconditions:** Permission `period.close`. The period is open.

**Postconditions (Success):** The period is `CLOSED` with `closedAt` and `closedBy`, its `version` is one higher, and a critical `audit_event` `period.close` exists.

**Rules:** BR-PER-002, BR-PER-005, BR-POS-007, BR-AUD-002, BR-APR-005

**Prototype:** `cerrarPeriodo` L2337-2342 (no confirmation, no checks, logs `PERIODO_CERRADO` as CRITICO), button in `ledgerPeriods` L2913. Deliberate differences: the web asks first (a destructive action, `destructive-actions.md`); the action needs the permission in the API and is guarded by the version; the approval plan of BR-APR-001 is not enforced yet (conflict #8).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Cerrar período" on an open month. The web asks "¿Cerrar el período 2026-10?" saying that no entry can be posted or voided in it until it is reopened, and the user confirms |
| 2 | Web | Sends `POST /api/v1/periods/{id}/close` with `If-Match: "<version>"` and `X-XSRF-TOKEN` |
| 3 | System | Runs the checks of "Every authenticated request" |
| 4 | System | In one transaction, updates the row where the id and the version match and the status is `OPEN`, setting `CLOSED`, `closed_at`, `closed_by` and raising the version. The update waits for any posting in flight into this period to finish (the posting holds a shared lock on the row), so no entry can slip in after the close. 7b-1: holding the row, it then asks each `ledger.api.PeriodHolds` for the documents of the period still waiting (E7), so a sale issued or a void asked in the period meanwhile is counted |
| 5 | System | Inserts the `audit_event` `period.close` (entity: the period; `before` holds the status, `after` the status, the year and the month, which name the period in the audit log (UC-AUD-001); `severity` is `CRITICAL`) |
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
| 2 | Web | Says how many sales of the period wait for the FEL certifier and links to the sales list filtered by `felStatus` and the month (for `sale.read`); for `CASH_SESSION`, how many cash closes wait for review, with a link to "Sesiones de caja" filtered to "Pendiente de revisión" (for `cash.read`) |

#### Alternative Flows

**A1: A posting is in flight** (at Step 4) [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An entry is being posted into the period at that moment. The close waits for it; the entry is posted and the period is then closed. An entry whose posting starts after the close is refused with `JRN_PERIOD_CLOSED` (UC-JRN-001, E5) |

**A2: The user cancels** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Chooses "Cancelar" in the question. Nothing is sent |

#### API Endpoint

`POST /api/v1/periods/{id}/close`: synchronous, no body. **`If-Match` required.** `Idempotency-Key` not used (the version makes a repeat harmless: the second attempt gets `412` or `409`).

**Headers Required:** `If-Match`, `X-XSRF-TOKEN`.

**Sample Response** `200`, `ETag: "3"`: the period as in UC-PER-001, with `"status": "CLOSED"`, `"closedAt"` and `"closedBy"` set and `"version": 3`.

**Error codes:** `PER_ALREADY_CLOSED` (409), `PER_DOCUMENTS_PENDING` (409, 7b-1), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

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
| TC-PER-003-12 | Tenant isolation | Period of tenant A | `POST` as a user of B with `period.close` | `404 RESOURCE_NOT_FOUND` | A's period unchanged | api |

### UC-PER-004: Reopen a period

**Goal:** The user lets a closed month receive entries again, and says why.

**Description:** Sets one closed period back to open. A non-empty motive is required and is kept in the audit event. Entries of the period can then be posted and voided again.

| Field | Value |
|---|---|
| Primary Actor | Accounting user |
| Trigger | Clicks "Reabrir período" on a closed month, writes the motive and confirms |

**Preconditions:** Permission `period.reopen`. The period is closed.

**Postconditions (Success):** The period is `OPEN` with `closedAt` and `closedBy` cleared and its `version` one higher, and a critical `audit_event` `period.reopen` with the motive exists.

**Rules:** BR-PER-003, BR-AUD-002, BR-APR-005

**Prototype:** `abrirPeriodo` L2343-2358 (a modal that requires a motive, "Indique el motivo.", logs `PERIODO_REABIERTO` as CRITICO with it). Deliberate differences: the permission is its own (`period.reopen`); the version guards the action; the motive has a length limit.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Reabrir período" on a closed month; a dialog asks for the motive; the user writes it and confirms |
| 2 | Web | Sends `POST /api/v1/periods/{id}/reopen` with `{ "motive": "..." }`, `If-Match: "<version>"` and `X-XSRF-TOKEN` |
| 3 | System | Runs the checks of "Every authenticated request" and validates the body: `motive` text of 1 to 500 characters after trimming |
| 4 | System | In one transaction, updates the row where the id and the version match and the status is `CLOSED`, setting `OPEN`, clearing `closed_at` and `closed_by` and raising the version |
| 5 | System | Inserts the `audit_event` `period.reopen` (entity: the period; `after` holds the status, the year, the month and the `motive`; `severity` is `CRITICAL`) |
| 6 | System | Answers `200` with the period and the new `ETag` |
| 7 | Web | Updates the row to "Abierto" and shows the saved notice |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `period.reopen` |

**E2: No motive** (at Step 3) [api] `VALIDATION_FAILED` (BR-PER-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A missing, `null` or blank `motive` gives `REQUIRED`; one over 500 characters gives `TOO_LONG` with `max`; any other field gives `UNKNOWN_FIELD`. Answers `400`; nothing changes |
| 2 | Web | The dialog keeps the confirm button disabled until there is a motive |

**E3: Period not found** (at Step 4) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `404`, the same for an unknown id, another tenant's id and a malformed one |

**E4: Already open** (at Step 4) `PER_ALREADY_OPEN` (BR-PER-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The version matches but the status is `OPEN`. Answers `409`; nothing changes and no event is written |

**E5: Stale version** (at Step 4) `VERSION_CONFLICT`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `412` with `params.current` |

**E6: Missing `If-Match`** (at Step 3) [api] `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `428` |

**E7: Missing or wrong XSRF header** (at Step 3) [api] `CSRF_TOKEN_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` |

#### API Endpoint

`POST /api/v1/periods/{id}/reopen`: synchronous. **`If-Match` required.** `Idempotency-Key` not used.

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "3"`

```json
{ "motive": "Ajuste de la depreciación de octubre autorizado por gerencia" }
```

**Sample Response** `200`, `ETag: "4"`: the period as in UC-PER-001, with `"status": "OPEN"`, `"closedAt": null`, `"closedBy": null` and `"version": 4`.

**Error codes:** `PER_ALREADY_OPEN` (409), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PER-004-01 | Reopen from the screen | User with `period.reopen`, a closed month | Click "Reabrir período", type a motive, confirm | The row shows "Abierto" | The confirm button stays disabled with an empty motive | e2e |
| TC-PER-004-02 | Reopen | Closed period at version 3 | `POST` with a motive, `If-Match: "3"` | `200`, `ETag: "4"` | `status` `OPEN`, `closedAt` and `closedBy` null | api |
| TC-PER-004-03 | Audit event with the motive | Closed period | `POST` | `200` | One `audit_event` `period.reopen` with the actor, the period id, `after.motive` and `severity` `CRITICAL` | api |
| TC-PER-004-04 | Posting works again | Closed period with a date inside it | Reopen, then post an entry dated in the period | `201` | Before the reopen the same posting was `409 JRN_PERIOD_CLOSED` | api |
| TC-PER-004-05 | Motive required | Closed period | No motive; `null`; `"   "`; 501 characters; an extra field | `400 VALIDATION_FAILED` | `REQUIRED`, `REQUIRED`, `REQUIRED`, `TOO_LONG`, `UNKNOWN_FIELD`; status unchanged; no event | api |
| TC-PER-004-06 | Already open | Open period | `POST` with a motive and the current version | `409 PER_ALREADY_OPEN` | No event; `version` unchanged | api |
| TC-PER-004-07 | Stale version | Period at version 4 | `If-Match: "3"` | `412 VERSION_CONFLICT` | `params.current` is 4 | api |
| TC-PER-004-08 | Missing `If-Match` | Closed period | No header | `428 VERSION_REQUIRED` | Status unchanged | api |
| TC-PER-004-09 | Unknown id | none | Random UUID; `abc` | `404 RESOURCE_NOT_FOUND` for both | Same body | api |
| TC-PER-004-10 | No permission | User with `period.close` but not `period.reopen` | `POST` | `403 AUTH_FORBIDDEN` | `params.permission` is `period.reopen`; status unchanged | api |
| TC-PER-004-11 | Missing XSRF header | User with `period.reopen` | No header | `403 CSRF_TOKEN_INVALID` | Status unchanged | api |
| TC-PER-004-12 | Tenant isolation | Closed period of tenant A | `POST` as a user of B with `period.reopen` | `404 RESOURCE_NOT_FOUND` | A's period still closed | api |

---

## Implementation Status

| UC | Status |
|---|---|
| UC-PER-001 | Implemented (backend and web) |
| UC-PER-002 | Implemented (backend and web) |
| UC-PER-003 | Implemented (backend and web); E7 (`PER_DOCUMENTS_PENDING`, BR-PER-005) designed with increment 7b-1, backend built with UC-SAL (2026-11-25: `ledger.api.PeriodHolds`, implemented by `sales`; TC-SAL-003-18, TC-SAL-004-05); the web's message for it waits for the web of 7b-1 |
| UC-PER-004 | Implemented (backend and web) |

The web (2026-11-18): the periods screen at `/contabilidad/periodos` with the year in the URL. A year that is not opened offers "Abrir ejercicio" to a user with `period.open`. The e2e case TC-PER-002-01 opens the first unopened year in range and is skipped when there is none, because an opened year cannot be undone on a persistent stack.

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
| `period.read` | UC-PER-001 | `ADMIN`, `CONTADOR`, `FIN_GER`, `AUDITOR` |
| `period.open` | UC-PER-002 | `ADMIN`, `FIN_GER` |
| `period.close` | UC-PER-003 | `ADMIN`, `FIN_GER` |
| `period.reopen` | UC-PER-004 | `ADMIN`, `FIN_GER` |

Audit actions written by this module (ADR-0010): `fiscal_year.open`, `period.close`, `period.reopen`.
