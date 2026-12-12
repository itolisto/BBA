### UC-AST-009: Void a depreciation run

**Goal:** Someone other than its generator takes back a run posted by mistake (a wrong class, rate or start month), so the month waits again.

**Description:** A `CONTABILIZADA` run is voided with a reason (1 to 500 characters): its entry is reversed through `Postings.voidFor` (in the run's month, which must be open), the run becomes `ANULADA` and its lines stop being live, so its assets' accumulated depreciation drops back and the month waits for them again; the assets' frozen fields may change again once no live line remains (UC-AST-005). Refused while one of its assets has a live depreciation of a later month (the latest month is voided first, BR-AST-011), and to its generator (BR-APR-007).

| Field | Value |
|---|---|
| Primary Actor | Depreciation voider |
| Trigger | "Anular" on a run of the screen "Depreciación" |

**Preconditions:** Permission `depreciation.void`; the run `CONTABILIZADA`; the voider is not its generator.

**Postconditions (Success):** The run `ANULADA` with the reason, the voider and the time, `version` + 1; its lines not live; its entry `VOIDED` with its reversal; an `audit_event` `depreciation_run.void` (WARNING) with the reason.

**Rules:** BR-AST-011, BR-AST-015, BR-APR-007, BR-JRN-005

**Prototype:** none (V136 voids no depreciation).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Anular" on a run: the confirmation "Anular la depreciación de {mes}. Se revierte su partida y el mes queda pendiente." with "Motivo" (required); "Anular" |
| 2 | Web | Sends `POST /api/v1/depreciation-runs/{id}/void` with `{ "reason": "…" }` and `If-Match` |
| 3 | System | Checks the permission and the body; takes the company's depreciation lock and the run `FOR NO KEY UPDATE`; checks its version and status, and that the voider is not its generator |
| 4 | System | Locks its assets in id order; checks none has a live depreciation of a later month |
| 5 | System | Voids the entry (`Postings.voidFor`: the period open, the reversal numbered `RV-…`) |
| 6 | System | Sets the run `ANULADA` and its lines not live; writes `depreciation_run.void`; at commit the database checks the run against its entry |
| 7 | System | Answers `200` with the run, `ETag: "2"` |
| 8 | Web | "Depreciación anulada."; the month shows among those waiting |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `depreciation.void` |

**E2: Invalid body, not found, stale or missing version** (at Step 3) [api] `VALIDATION_FAILED`, `RESOURCE_NOT_FOUND`, `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `reason` missing, blank or above 500 characters, or another field: `400`; an unknown run or another company's: `404`; `If-Match` stale: `412` with `params.current`; missing: `428` |

**E3: Already voided** (at Step 3) `AST_RUN_STATUS_INVALID` (BR-AST-011)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.status` `ANULADA` |

**E4: Its generator voids it** (at Step 3) `JRN_VOID_BY_AUTHOR` (BR-APR-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.document` `DEPRECIATION_RUN`, administrator included; the database refuses it too (`depreciation_run_guard`) |

**E5: A later month is depreciated** (at Step 4) `AST_RUN_NOT_LATEST` (BR-AST-011)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | One of its assets has a live depreciation of a later month: `409` with that month's `year` and `month`; that run is voided first |

**E6: The run's month is closed** (at Step 5) `JRN_PERIOD_CLOSED` (BR-JRN-005, BR-AST-011)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.year` and `params.month`; nothing changes Since slice 13b the entry's closed month alone no longer refuses: the reversal is dated today in the current month (UC-JRN-004 A4, BR-JRN-019); `JRN_PERIOD_CLOSED` then names the current month, closed too. |

**E7: Waited too long for a lock** (at Steps 3 to 5) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `503` with `Retry-After: 1` |

**E8: One of its assets is written off** (at Step 4, under the assets' locks; slice 19b stage 2) `AST_ASSET_DISPOSED` (BR-AST-011, BR-AST-015)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.code` (the first by code); nothing changes. Its write-off is voided first (UC-AST-015). The database refuses the line's void too (`depreciation_line_disposed_tg`). Tested by TC-AST-015-01 |

#### Alternative Flows

**A1: The user cancels** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Chooses "Cancelar". Nothing is sent |

#### API Endpoint

`POST /api/v1/depreciation-runs/{id}/void`: synchronous. **`If-Match` required.** Body `{ "reason": "…" }`.

**Sample Response** `200`, `ETag: "2"`: the run as UC-AST-007, `status` `ANULADA`, `voidReason`, `voidedAt`, `voidedBy`, `voidedByName`, and its entry `VOIDED` with `reversalNumber`.

**Error codes:** `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `AST_RUN_STATUS_INVALID` (409), `AST_RUN_NOT_LATEST` (409), `AST_ASSET_DISPOSED` (409, slice 19b), `JRN_VOID_BY_AUTHOR` (422), `JRN_PERIOD_CLOSED` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-AST-009-01 | A run voided | June generated by the generator | Void it as the voider; list; generate June again | `200`, `ETag: "2"`, `ANULADA` with the reason, the entry `VOIDED` with its reversal; June waiting; a new run `DEP-2026-000002` | Its lines not live; one `audit_event` `depreciation_run.void`; the asset's accumulated back to 0 and its months empty | api |
| TC-AST-009-02 | Refusals (E1 to E6) | May and June generated for one asset | Void May; a run voided by its generator (holding both codes); a stale version; as the generator alone; a random id; a blank reason; void June, then again; close May and June and void May; reopen June and void May (slice 13b) | `409 AST_RUN_NOT_LATEST` with June; `422 JRN_VOID_BY_AUTHOR`; `412`; `403`; `404`; `400`; `200` then `409 AST_RUN_STATUS_INVALID`; `409 JRN_PERIOD_CLOSED` for June; `200` | The last reversal dated today (15/06), the entry staying on 31/05 (BR-JRN-019) | api |
| TC-AST-009-03 | Tenant isolation | Company A's run | Void it as company B's voider | `404 RESOURCE_NOT_FOUND`; A's run unchanged | Covered by TC-AST-008-02 | api |
| TC-AST-009-04 | Void on screen | January 2026 generated by the accountant | As the finance manager: "Anular" on the run, "Motivo", "Anular" | "Depreciación anulada." | No "Generar" for the finance manager; the month waiting again; the run `ANULADA` with its reason | e2e |
| TC-AST-009-05 | A month's run voided while the next month's lives (BR-AST-011) | An opening computer with its last Q10.00 for May; a new one starting in June; May and June generated | Void May's run; read the runs; generate June; generate May | `200` (E5 is per asset: none of May's assets has a live June line); `waiting` May and June, one asset each; `409 AST_EARLIER_MONTH_WAITING` with May; `201` of Q10.00 | Then nothing waits; the old asset accumulated to its cost; June answers `AST_NOTHING_TO_DEPRECIATE` | api |
| TC-AST-009-06 | A run's void after the asset moved (slice 19b's transfer, simulated) | An asset depreciated for June in 0101 / 01 | As the owner role with the asset's guard lifted for its one statement, the asset moved to 0201 / 03; void the run; generate June again | `200`: the reversal's lines in 0101 / 01, as the run's lines kept them; the new run's line in 0201 / 03 | The run's agreement reads its own lines, never the asset's current dimensions | api |
