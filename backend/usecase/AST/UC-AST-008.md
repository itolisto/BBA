### UC-AST-008: List depreciation runs and the months waiting

**Goal:** The accountant sees what has been generated and which months still wait.

**Description:** The company's runs, newest month first (then the newest run), offset-paged without a total, each as UC-AST-007 answers it; filters `year` and `status` (repeatable). With them, `waiting`: each open month up to the current one that has assets waiting, oldest first, with how many (`DepreciationQueue.waitingMonths`, the same query the close check of stage 5 will ask, BR-AST-010). A closed month is never listed: its quota is lost (UC-AST-007). Since slice 13b a month the calendar has reached counts as open while its period still says `FUTURE` (it opens at its first posting or check, or at night, BR-PER-006), here and in UC-AST-007 E4 (TC-AST-008-05).

| Field | Value |
|---|---|
| Primary Actor | Asset reader |
| Trigger | Opens "Depreciación" |

**Preconditions:** Permission `fixed_asset.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-AST-009, BR-AST-010, BR-AST-011

**Revision ASSETS-01 (designed 2026-12-21; the audit's accepted fix, UX-39; BR-AST-011; backend built 2026-12-21 (track `api-queues`), web adoption pending; provisional, Claude's recommendation, user pre-authorised 2026-12-21):** each run answers `voidable` (boolean) and, when false because a later month blocks it, `blockingMonth` (`{ year, month }`, the **earliest** month in which any of the run's assets has a live depreciation after the run's own, the month the refusal `AST_RUN_NOT_LATEST` names since the final pass): the rule of UC-AST-009 E5 per asset, computed in the list so the screen can disable "Anular" with the reason "Anule antes MM/AAAA: sus activos tienen depreciación posterior" instead of learning it from a refusal. **Final pass (2026-12-22, the audit's "button that fails"):** `voidable` is also false for the session's own run (E4, BR-APR-007: the generator cannot void it, ADMIN included; the field now depends on the session) and while an asset of the run is written off or sold (E8, `AST_ASSET_DISPOSED`), in which case `disposedAsset` carries the code of the first such asset (by code) and `blockingMonth` is still sent when a later month also blocks; the screen reasons in the server's order (own run, disposed asset, later month). `waiting` already lists the months in order; the screen offers "Generar" only on the oldest and hints "Genere antes MM/AAAA" on the others (no field needed). The server still refuses (`AST_RUN_NOT_LATEST`, `AST_EARLIER_MONTH_WAITING`).

**Prototype:** none (V136 lists no run).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/depreciation-runs` |
| 2 | System | Reads a page of runs with their entries' numbers and states, and the months waiting |
| 3 | System | Answers `200` with `items`, `page` and `waiting` |
| 4 | Web | Shows "Meses por depreciar" (month and the count of assets, with "Generar" for a holder of `depreciation.post`) and the runs ("Mes", "Partida", "Activos", "Total", "Estado", "Generada por"), with "Anular" for a holder of `depreciation.void` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `fixed_asset.read` |

**E2: Invalid parameters** (at Step 2) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `year` not a number, `status` not `CONTABILIZADA` or `ANULADA`: `400 QUERY_PARAM_INVALID` with `params.param`; a sort other than `month`: `400 SORT_FIELD_INVALID` |

#### Alternative Flows

**A1: Oldest first** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `sort=month`: oldest month first, then the oldest run |

#### API Endpoint

`GET /api/v1/depreciation-runs?year=&status=&sort=&page=&size=`: synchronous. Default sort `-month` (year and month descending, then the run's id descending). Sortable: `month`.

**Sample Response** `200`

```json
{ "items": [ { "id": "0193f…", "year": 2026, "month": 6, "status": "CONTABILIZADA", "assetCount": 2, "total": 41663, "entry": { "…": "…" }, "…": "…" } ],
  "page": { "size": 50, "hasNext": false },
  "waiting": [ { "year": 2026, "month": 7, "assets": 3 } ] }
```

**Error codes:** `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `AUTH_FORBIDDEN` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-AST-008-01 | Runs and the months waiting | An asset starting April and one starting June; today 2026-06-15 | List; generate April, May and June; list; `sort=month`; `year=2025`; `status=ANULADA`; `sort=total`; `status=X`; `year=x` | `waiting` April (1), May (1), June (2), no items; then the runs June, May, April and no month waiting; April first; none; none; `400` each | | api |
| TC-AST-008-02 | Default order in a tie, and tenant isolation | Two runs of June (a complement) | List; `sort=month`; list as another company | The newer run first; the older first; no items | Also TC-AST-009-03 | api |
| TC-AST-008-03 | The screen | The seeded assets waiting | Open "Depreciación"; "Estado" Anulada | "Meses por depreciar" as the API's `waiting`, the oldest first with its count and "Generar"; `?estado=ANULADA` in the URL | | e2e |
| TC-AST-008-05 | A started month whose period still says `FUTURE` (slice 13b) | Today 2026-06-15; May and June `FUTURE`; an asset starting May | `GET` the runs; generate June; generate May; `GET` | `waiting` May and June; `409 AST_EARLIER_MONTH_WAITING` with May; `201`; `waiting` June | May `OPEN` after its run | api |
| TC-AST-008-04 | The month's close waits for its depreciation (BR-AST-010, stage 5) | An asset starting April, one fully depreciated; today 2026-06-15 | Close March; close April; UC-PER-006 for April with and without `fixed_asset.read`; generate April; close April | `200`; `409 PER_DOCUMENTS_PENDING`; the line; `201`; `200` | `params.check` `AST_DEPRECIATION_MISSING`, `params.holder` `ASSET`, `params.count` 1; the line `passed` false, `count` 1 with `fixed_asset.read`, null without; April `CLOSED` at last | api |
| TC-AST-008-06 | `voidable` and the blocking month (revision ASSETS-01) | Runs for April, May and June over the same assets | `GET` the runs | `200` | June `voidable` true; April and May false with `blockingMonth` May and June (the earliest later month, the one the refusal names); a run whose assets differ from the later runs' is voidable; the generator of a run reads it not voidable (E4); a run with a written-off asset reads `voidable` false and `disposedAsset` its code (UC-AST-015's test) | api |
