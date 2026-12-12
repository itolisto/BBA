### UC-AST-016: Cancel an approved sale authorisation nobody used

**Goal:** Another holder of `fixed_asset.move` than the one who asked ends an approved authorisation to sell an asset that no sale used, so the asset is free to be asked for again at another price or left alone.

**Description:** Slice 19c stage 2, the user's decision of 2026-12-09 (point 2 of the slice's answers): an `APROBADO` movement of kind `VENTA` that no sale has used (BR-AST-017) is cancelled with a reason (1 to 500 characters) by a holder of `fixed_asset.move` who is not its requester (BR-APR-007; its approver may cancel it). The movement becomes `CANCELADO` with the reason, the canceller and the time, and keeps its number and its price; nothing is posted and the asset, which never left `ACTIVO`, takes a new request at once (one request waits per asset, BR-AST-016, and an authorisation in force is not a waiting one, so none was in the way). A movement a sale used is `APLICADO` and is not cancelled: its way back is the sale's void (UC-SAL-004), which leaves it `ANULADO`. A lapsed authorisation (past `authorized_until`) stays `APROBADO` and is cancellable, which only tidies the tray.

| Field | Value |
|---|---|
| Primary Actor | Asset mover |
| Trigger | "Cancelar autorización" on a `VENTA` movement's row in "Historial" or on the asset's page |

**Preconditions:** Permission `fixed_asset.move`; the movement an `APROBADO` `VENTA`; the canceller is not its requester.

**Postconditions (Success):** The movement `CANCELADO`, `version` + 1, with `voidReason`, `voidedBy`, `voidedAt`; the asset unchanged; an `audit_event` `fixed_asset_movement.cancel` (WARNING) with the code, the asset, the reason and the requester.

**Rules:** BR-AST-017, BR-AST-016, BR-APR-007

**Prototype:** None (the prototype has no sale of an asset).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Cancelar autorización": the dialog shows the movement (code, asset, price, in force through) and asks "Motivo"; "Cancelar autorización" |
| 2 | Web | Sends `POST /api/v1/fixed-asset-movements/{id}/cancel` with `{ "reason": "…" }` and `If-Match` |
| 3 | System | Checks the permission and the body; reads the movement's asset and locks it `FOR NO KEY UPDATE`, then the movement `FOR UPDATE`; checks the version, that it is `APROBADO` and a `VENTA` |
| 4 | System | Refuses its requester (`refuseVoidByAuthor`, `FIXED_ASSET_MOVEMENT`) |
| 5 | System | Sets the movement `CANCELADO` with the reason, the canceller and the time (`fixed_asset_movement_guard` allows only this change of an approved sale authorisation, by another person than its requester); writes `fixed_asset_movement.cancel` |
| 6 | System | Answers `200` with the movement, `ETag` its version, `mayCancel` false |
| 7 | Web | "Autorización cancelada. El activo puede solicitarse de nuevo." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `fixed_asset.move` |

**E2: Not a cancellable movement** (at Step 3) `AST_MOVEMENT_STATUS_INVALID` (BR-AST-017)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.status` and `params.kind`: a `PENDIENTE`, `RECHAZADO`, `ANULADO`, `APLICADO` or `CANCELADO` movement, or an approved movement of another kind. Tested by TC-AST-016-02 |

**E3: Invalid body, not found, stale or missing version** (at Step 3) [api] `VALIDATION_FAILED`, `RESOURCE_NOT_FOUND`, `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `reason` missing, blank or above 500 characters, or another field: `400`; an unknown movement or another company's: `404`; `If-Match` stale: `412`; missing: `428` |

**E4: Its requester cancels it** (at Step 4) `JRN_VOID_BY_AUTHOR` (BR-APR-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.document` `FIXED_ASSET_MOVEMENT`, administrator included; the database refuses it too (`fixed_asset_movement_guard`). Tested by TC-AST-016-02 |

**E5: A sale uses it first** (at Steps 3 to 5) `AST_MOVEMENT_STATUS_INVALID` (BR-AST-017)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A sale invoice and this cancellation lock the asset first, so one of them goes first: a sale that went first leaves the movement `APLICADO` and the cancellation answers E2; a cancellation that went first leaves the sale refused with `AST_SALE_NOT_AUTHORIZED` (UC-SAL-003 E-asset) |

**E6: Waited too long for a lock** (at Steps 3 to 5) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `503` with `Retry-After: 1` |

#### Alternative Flows

**A1: The user cancels the dialog** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Cerrar". Nothing is sent |

**A2: The requester sees the action** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | The movement's `mayCancel` is false for its requester: "Cancelar autorización" shows disabled with "Usted solicitó esta venta" |

#### API Endpoint

`POST /api/v1/fixed-asset-movements/{id}/cancel`: synchronous. **`If-Match` required.** Body `{ "reason": "…" }`. Lock order: the movement's asset `FOR NO KEY UPDATE`, the movement `FOR UPDATE`, as UC-AST-013.

**Sample Response** `200`, `ETag: "3"`: the movement as UC-AST-011, `status` `CANCELADO`, `voidReason`, `voidedBy`, `voidedByName`, `voidedAt`, `mayCancel` false.

**Error codes:** `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `AST_MOVEMENT_STATUS_INVALID` (409), `JRN_VOID_BY_AUTHOR` (422), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-AST-016-01 | An authorisation cancelled by another holder | An approved `VENTA` nobody used | Cancel as the approver; sell at the old price; ask again at another price and sell | `200` `CANCELADO`, `mayCancel` false; `409 AST_SALE_NOT_AUTHORIZED`; `201`, `201` | The reason, the canceller and the time kept; `fixed_asset_movement.cancel` (WARNING) with the reason; the asset `ACTIVO` after the cancellation and `VENDIDO` after the second sale | api |
| TC-AST-016-02 | The refusals (E2, E3, E4) | An approved `VENTA`; a pending one; a sale of the first | Cancel as its requester; the pending one; a stale version; an empty reason; the one a sale used | `422 JRN_VOID_BY_AUTHOR` with `FIXED_ASSET_MOVEMENT`; `409 AST_MOVEMENT_STATUS_INVALID`; `412 VERSION_CONFLICT`; `400`; `409 AST_MOVEMENT_STATUS_INVALID` | Nothing changes; the used movement stays `APLICADO`; no `fixed_asset_movement.cancel` event | api |
| TC-AST-016-03 | An authorisation cancelled on screen | A sale authorisation requested by the accountant and approved by the finance manager | As the administrator: "Cancelar autorización" in "Historial", "Motivo", "Cancelar autorización"; as the accountant | "Autorización cancelada. El activo puede solicitarse de nuevo."; the row `Cancelada`; the button disabled with the reason | | e2e |
