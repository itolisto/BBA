### UC-PER-001: List the periods of a fiscal year

**Goal:** The user sees the twelve months of a year, which are open, and how many entries each holds.

**Description:** Returns the periods of one fiscal year in month order, each with the number of its entries. Since slice 13a each also says whether it is `FUTURE`, closed by the system (`forced`) or with pending items (`closedWithPending`), until when a reopening keeps it open (`reopenUntil`), its pending reopening request (`pendingReopen`), and for an open month a summary of its close checks (`checks`: how many blocking checks fail and how many warnings; no document counts, which UC-PER-006 gates by read code). A year that has not been opened returns an empty list, and the web then offers to open it (UC-PER-002).

| Field | Value |
|---|---|
| Primary Actor | Accounting user |
| Trigger | Opens Contabilidad, Períodos contables, or changes the year |

**Preconditions:** Permission `period.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-PER-001, BR-APR-005, BR-AUD-005

**Revision UX-6 (designed 2026-12-21; the user's decision UX-6; BR-AUD-005; backend built 2026-12-21, web adoption pending; provisional on the shape, Claude's recommendation, user pre-authorised 2026-12-21):** a period's `closedBy` is `{ id, name }` instead of the bare id, and the pending reopening gives its person as `requester` `{ id, name }` beside `requestedBy` (which stays as the id, as built: the web compares it), in this list and in the answers of UC-PER-003 and UC-PER-004, which answer the period as this does; the page shows "cerrado por <name>".

**Implementation Status:** UX-6 (BR-AUD-005, built 2026-12-21; web adoption pending): a period's `closedBy` is `{ id, name }` in place of the id, in the list and in the answers of UC-PER-002..004 that answer the period; the pending reopening gives `requester` `{ id, name }` beside `requestedBy`, which stays as the id (the web compares it); `PeriodService.named`; TC-PER-003-02 and TC-PER-004-02.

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
