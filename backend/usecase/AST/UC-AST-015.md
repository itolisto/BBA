### UC-AST-015: Void an approved write-off

**Goal:** Another person than its requester undoes a write-off approved by mistake, so the asset is in the register again and its month's run may be voided.

**Description:** Slice 19b stage 2, provisional (the user's revision of the 19b list's point 5, 2026-12-08: "allow a void of an approved write-off by another person, so a write-off month's run can be voided again after the write-off is voided"; the id was reserved by the orchestrator and stays provisional until confirmed). An `APROBADO` movement of kind `BAJA` is voided with a reason (1 to 500 characters) by a holder of `fixed_asset.move` who is not its requester (BR-APR-007; its approver may void it). Its entry `BAJ` is reversed through `Postings.voidFor` as every document's (BR-JRN-005, BR-JRN-019 since slice 13b): on the entry's own date while the write-off's month is open, else today in the current month, the entry keeping its date; the movement becomes `ANULADO` with the reason, the voider and the time, and keeps its number, its amounts and its entry; the asset is `ACTIVO` again, its disposal date cleared, its location and figures as they were, and its `last_movement_id` still names the movement. A transfer is never voided: another transfer moves the asset back.

| Field | Value |
|---|---|
| Primary Actor | Asset mover |
| Trigger | "Anular baja" on a `BAJA` asset's page, or on the write-off's row of "Historial" |

**Preconditions:** Permission `fixed_asset.move`; the movement an `APROBADO` write-off; the voider is not its requester; the month the reversal falls in open (the write-off's, or the current one once the write-off's is closed).

**Postconditions (Success):** The movement `ANULADO`, `version` + 1, with `voidReason`, `voidedBy`, `voidedAt`; its entry `VOIDED` with its reversal `RV` on the same date, or today once that month is closed (A3); the asset `ACTIVO`, `version` + 1, `disposed_on` null; an `audit_event` `fixed_asset_movement.void` (WARNING) with the reason and the reversal.

**Rules:** BR-AST-015, BR-APR-007, BR-JRN-005, BR-JRN-019, BR-AST-011, BR-AST-019

**Prototype:** None: V231 has no write-off's void (L21623 "Proceso pendiente de configuración"). The user's revision of the 19b list (2026-12-08).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Anular baja": the dialog shows the write-off (code, cause, book value, entry) and asks "Motivo"; "Anular baja" |
| 2 | Web | Sends `POST /api/v1/fixed-asset-movements/{id}/void` with `{ "reason": "…" }` and `If-Match` |
| 3 | System | Checks the permission and the body; takes the company's depreciation advisory lock (since 2026-12-10, BR-AST-019); reads the movement's asset and locks it `FOR NO KEY UPDATE`, then the movement `FOR UPDATE`; checks the version, that it is `APROBADO` and a `BAJA` |
| 4 | System | Refuses its requester (`refuseVoidByAuthor`, `FIXED_ASSET_MOVEMENT`); then a later open month's run that skipped the asset (E8) |
| 5 | System | Voids the entry (`Postings.voidFor`: the reversal on the entry's date while its month is open, else today, A3) |
| 6 | System | Sets the movement `ANULADO`; sets the asset `ACTIVO` with no disposal date; writes `fixed_asset_movement.void` |
| 7 | System | Answers `200` with the movement, `ETag` its version |
| 8 | Web | "Baja anulada. El activo vuelve al registro." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `fixed_asset.move` |

**E2: Not a voidable movement** (at Step 3) `AST_MOVEMENT_STATUS_INVALID` (BR-AST-015)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.status` and `params.kind`: a `PENDIENTE`, `RECHAZADO` or `ANULADO` movement, or an approved `TRASLADO` |

**E3: Invalid body, not found, stale or missing version** (at Step 3) [api] `VALIDATION_FAILED`, `RESOURCE_NOT_FOUND`, `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `reason` missing, blank or above 500 characters, or another field: `400`; an unknown movement or another company's: `404`; `If-Match` stale: `412`; missing: `428` |

**E4: Its requester voids it** (at Step 4) `JRN_VOID_BY_AUTHOR` (BR-APR-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.document` `FIXED_ASSET_MOVEMENT`, administrator included; the database refuses it too (`fixed_asset_movement_guard`) |

**E5: The month the reversal falls in is closed** (at Step 5) `JRN_PERIOD_CLOSED` (BR-JRN-005, BR-JRN-019)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The month the reversal would fall in is closed (the write-off's while it is the current month, else the current one): `409` with `params.year` and `params.month` of that month; nothing changes. Tested by TC-AST-015-02 |

**E6: The entry is reconciled** (at Step 5) `TRE_ENTRY_RECONCILED` (BR-TRE-013)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Not reachable today (the entry names no bank account); the ledger asks every void (`EntryVoidHolds`) |

**E7: Waited too long for a lock** (at Steps 3 to 6) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `503` with `Retry-After: 1` |

**E8: A later month's run skipped the asset** (at Step 4) `AST_LATER_RUN_SKIPPED` (BR-AST-019), since 2026-12-10

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Under the depreciation's advisory lock (taken before the asset, as a run's generation takes it) and the asset's lock: a live run of a month that starts after the write-off's date and is still `OPEN` has no line of the asset, the month is at or after the asset's first month and its quota is above 0 (`DepreciationQueue.skippedRun`). `409` with `params.year` and `params.month` of the latest such month and `params.code` (the asset); nothing changes. A fully depreciated asset does not hold it, nor a month closed since (its quota is lost, BR-AST-018). Tested by TC-AST-015-05, TC-AST-015-06, TC-AST-015-07 |
| 2 | Web | Says that month's depreciation is voided first (UC-AST-009, latest month first); once the write-off is voided the asset waits for it again |

#### Alternative Flows

**A1: The user cancels** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Cancelar". Nothing is sent |

**A2: The requester sees the action** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | The movement's `mayVoid` is false for its requester: "Anular baja" shows disabled with "Usted solicitó esta baja" |

**A3: The write-off's month is closed** (at Step 5; BR-JRN-019, since slice 13b)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The reversal is dated today, in the current month (open); the write-off and its entry keep their date. The asset is `ACTIVO` again as in the main flow. Tested by TC-AST-015-04 |

#### API Endpoint

`POST /api/v1/fixed-asset-movements/{id}/void`: synchronous. **`If-Match` required.** Body `{ "reason": "…" }`. Lock order: since 2026-12-10 the company's depreciation advisory lock first (BR-AST-019), then the movement's asset `FOR NO KEY UPDATE`, the movement `FOR UPDATE`, then the entry and its period (`Postings.voidFor`), as UC-AST-013.

**Sample Response** `200`, `ETag: "3"`: the movement as UC-AST-011, `status` `ANULADO`, `voidReason`, `voidedBy`, `voidedByName`, `voidedAt`, `writeOff.entry` `{ "id", "number": "BAJ-2026-000001", "status": "VOIDED", "reversalNumber": "RV-2026-000004" }`, `mayVoid` false.

**Error codes:** `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `AST_MOVEMENT_STATUS_INVALID` (409), `JRN_VOID_BY_AUTHOR` (422), `JRN_PERIOD_CLOSED` (409), `AST_LATER_RUN_SKIPPED` (409), `TRE_ENTRY_RECONCILED` (409), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-AST-015-01 | A write-off voided by another person | An asset depreciated for June, written off | Void June's run; void the write-off as a third holder; void the run; generate June; write the asset off again | `409 AST_ASSET_DISPOSED` (UC-AST-009 E8); `200` `ANULADO`, the entry `VOIDED` with its reversal, `mayVoid` false; `200`; `201`; `200` | The asset `ACTIVO` with no disposal date and `last_movement_id` the movement; one `fixed_asset_movement.void` (WARNING) | api |
| TC-AST-015-02 | A void's refusals (E2 to E5) | An approved write-off; a pending one; an approved transfer | Void as its requester; a stale version; as a reader; with no reason; the pending one; the transfer; after June is closed | `422 JRN_VOID_BY_AUTHOR` with `FIXED_ASSET_MOVEMENT`; `412`; `403`; `400 REQUIRED`; `409 AST_MOVEMENT_STATUS_INVALID`; the same with `kind` `TRASLADO`; `409 JRN_PERIOD_CLOSED` | The asset still `BAJA` | api |
| TC-AST-015-03 | A write-off voided on screen | A write-off requested by the accountant and approved by the finance manager | As the administrator: "Anular baja" on the asset's page, "Motivo", "Anular baja"; as the accountant | "Baja anulada. El activo vuelve al registro."; the asset `Activo`; the button disabled with the reason | | e2e |
| TC-AST-015-04 | A write-off's void after its month is closed (A3) | A write-off approved on 15/06/2026; June closed; the clock on 10/07/2026 | Void the write-off as another holder | `200`, `ANULADO` | The entry stays dated 15/06/2026, its reversal dated 10/07/2026; the asset `ACTIVO` | api |
| TC-AST-015-05 | A write-off is not voided while a later run skipped the asset (E8) | A write-off approved in June; another asset depreciated in July's run on 15/07/2026 | Void the write-off; void July's run; void the write-off; generate July | `409 AST_LATER_RUN_SKIPPED` with year 2026, month 7, the asset's code; then `200`, `200`, `201` | The asset `BAJA` and the movement `APROBADO` after the refusal; `ACTIVO` after the void | api |
| TC-AST-015-06 | A fully depreciated asset does not hold its write-off's void (E8) | An asset whose June quota ends its depreciation, written off; July's run generated | Void the write-off | `200` | The asset `ACTIVO` | api |
| TC-AST-015-07 | A month closed since does not hold the void (E8) | A write-off approved in June; July's run generated without the asset; July closed | Void the write-off | `200` | The asset `ACTIVO`; July's quota of the asset is lost | api |
