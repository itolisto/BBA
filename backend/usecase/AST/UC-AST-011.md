### UC-AST-011: Request an asset's movement

**Goal:** A holder of `fixed_asset.move` asks for an asset to be moved to another location or, since stage 2, written off, so that another holder authorises it.

**Description:** Slice 19b stage 1 (the 19b list, approved by the user 2026-12-08). A movement of kind `TRASLADO` (a transfer) names an `ACTIVO` asset, a reason (1 to 500 characters), the destination branch and cost centre (active, at least one different from where the asset is) and optionally a new custodian; it is numbered `MAF-YYYY-NNNNNN` (BR-NUM-002, the year of the business date) and keeps where the asset was when requested (`from`: branch, cost centre and custodian). It opens a one-step `FIXED_ASSET_MOVEMENT` round submitted by the requester (BR-AST-016), and waits `PENDIENTE`: the asset does not move until it is approved (UC-AST-013). An asset has at most one waiting movement. Stage 2 adds the kind `BAJA` (a write-off, BR-AST-015): a cause (`ROBO`, `EXTRAVIO`, `INSERVIBLE`, `OTRO`), the day it occurred (`occurredOn`, not after the business date of the request) and an evidence reference (1 to 100 characters, one line; required for `ROBO` and `EXTRAVIO`, kept with any other cause); it names no destination, and its `from` is where the asset is. Slice 19c stage 1 adds the kind `VENTA`, the authorisation of a sale of the asset (BR-AST-017; the 19c list, decision 1 option (b)): it names the lowest unit price the sale may ask (`price`, cents, IVA included, 1 or more) and a reason, no destination and no cause; it moves nothing and posts nothing when approved (UC-AST-013), and while it is in force (from its approval through the last day of the month after it) it counts as a movement waiting, so the asset is not moved, written off or authorised again and its invoice is not voided (BR-AST-016); a sale invoice uses it (`sales.api.FixedAssetSales`, UC-SAL-003). The fields of the other kind are refused (`UNKNOWN_FIELD`): a transfer or a write-off naming `price`, a sale naming a destination or a cause.

| Field | Value |
|---|---|
| Primary Actor | Asset mover |
| Trigger | "Trasladar" or, since stage 2, "Dar de baja" on an `ACTIVO` asset's page |

**Preconditions:** Permission `fixed_asset.move`; the asset `ACTIVO` with no movement waiting.

**Postconditions (Success):** One `fixed_asset_movement` `PENDIENTE` at version 1 with its code, its `from` and `to`, its round `OPEN` (one step, submitted by the requester); the asset unchanged; an `audit_event` `fixed_asset_movement.request` (INFO) with the asset, the kind, the reason, the origin and the destination (a write-off: its cause, day and reference).

**Rules:** BR-AST-014, BR-AST-015, BR-AST-016, BR-AST-017, BR-NUM-002, BR-APR-001

**Prototype:** "Traslados de activos fijos" (V231 L21623, no menu entry, "Proceso pendiente de configuración": origin, destination, custodian, authorisation and history); the plan "Baja / traslado de activo" (V231 L14829, three steps: one here, plan §5f).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Trasladar" on the asset's page: the dialog shows "Ubicación actual" (branch, cost centre, custodian) and asks "Sucursal destino", "Centro de costo destino" (active values), "Nuevo custodio" (optional) and "Motivo"; "Solicitar traslado" |
| 2 | Web | Sends `POST /api/v1/fixed-asset-movements` with `{ "assetId", "kind": "TRASLADO", "reason", "toBranchId", "toCostCenterId", "toCustodian"? }` and an `Idempotency-Key` |
| 3 | System | Checks the permission and the body; locks the asset `FOR NO KEY UPDATE`; checks it `ACTIVO` and that no movement of it waits |
| 4 | System | Reads the destination's branch and cost centre `FOR SHARE`, both active; checks the destination differs from the asset's location |
| 5 | System | Takes the `MAF` number of the business date's year; submits the round (`Approvals.submit`, subject `FIXED_ASSET_MOVEMENT`, the movement's id) |
| 6 | System | Inserts the movement with the asset's branch, cost centre and custodian as its `from`; writes `fixed_asset_movement.request` |
| 7 | System | Answers `201` with the movement (UC-AST-012's row), `ETag: "1"` |
| 8 | Web | "Traslado solicitado. Queda por autorizar."; the asset's page shows the waiting movement |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `fixed_asset.move` |

**E2: Invalid body** (at Step 3) [api] `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `assetId`, `kind`, `reason`, `toBranchId` or `toCostCenterId` missing; `kind` other than `TRASLADO` and `BAJA` (`NOT_ALLOWED_VALUE`); for a write-off, `cause` missing or outside its values (`NOT_ALLOWED_VALUE`), `occurredOn` missing or not a date, `evidenceReference` missing for `ROBO` or `EXTRAVIO`, above 100 characters or on several lines, or a transfer's field (`UNKNOWN_FIELD`), and for a transfer a write-off's field; `reason` blank or above 500 characters; `toCustodian` above 100 characters or on several lines; an unknown field: `400`, every field error in one answer |

**E3: Unknown asset** (at Step 3) [api] `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An asset of no company or of another company: `404` |

**E4: The asset is not `ACTIVO`** (at Step 3) `AST_ASSET_STATUS_INVALID` (BR-AST-016)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.status` (`PENDIENTE`: it is completed first, UC-AST-004; `ANULADO`; `BAJA` since stage 2) |

**E5: A movement of the asset waits** (at Step 3) `AST_MOVEMENT_PENDING` (BR-AST-016)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.movementId` and `params.code`; it is decided first (UC-AST-013, UC-AST-014). Two requests at once are ordered by the asset's lock; `fixed_asset_movement_pending_uq` backs it |

**E6: The destination is unknown or inactive** (at Step 4) [api] `VALIDATION_FAILED` (BR-AST-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` with `REFERENCE_NOT_FOUND` (another company's value too) or `REFERENCE_INACTIVE` on `toBranchId` or `toCostCenterId` |

**E7: The destination is where the asset is** (at Step 4) `AST_TRANSFER_SAME_LOCATION` (BR-AST-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The same branch and cost centre: `422`. Another cost centre at the same branch, or the reverse, is a transfer |

**E8: Missing, replayed or reused key** (at Step 2) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A missing key: `400`; the same key with the same body: the first answer again; with another body: `422`; while the first runs: `409` |

**E9: Waited too long for a lock** (at Steps 3 to 6) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `503` with `Retry-After: 1`; nothing saved |

**E10: A write-off occurred after today** (at Step 3) [api] `VALIDATION_FAILED` (BR-AST-015; stage 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `occurredOn` after the business date: `400` with `OUT_OF_RANGE` and `params.max` today on `occurredOn`; the database refuses it too (`fixed_asset_movement_guard`) |

#### Alternative Flows

**A1: No new custodian** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Leaves "Nuevo custodio" empty: the movement's `to.custodian` is `null` and the asset keeps its custodian when it moves |

**A2: The user cancels** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Cancelar". Nothing is sent |

#### API Endpoint

`POST /api/v1/fixed-asset-movements`: synchronous. **`Idempotency-Key` required.** Body `{ "assetId": "…", "kind": "TRASLADO", "reason": "…", "toBranchId": "…", "toCostCenterId": "…", "toCustodian": "…" }` (`toCustodian` optional); since stage 2 a write-off's `{ "assetId": "…", "kind": "BAJA", "reason": "…", "cause": "ROBO", "occurredOn": "2026-06-10", "evidenceReference": "Denuncia MP-2026-0456" }`, answered with `to` null and `writeOff` `{ "cause", "occurredOn", "evidenceReference", "cost": null, "accumulated": null, "bookValue": null, "entry": null }` (filled at its approval, UC-AST-013). A sale authorisation's `{ "assetId": "…", "kind": "VENTA", "reason": "…", "price": 750000 }`, answered with `to` null, `writeOff` null and `sale` `{ "price", "authorizedUntil": null, "saleId": null, "saleNumber": null, "saleDate": null, "saleLineNo": null, "cost": null, "accumulated": null, "bookValue": null, "entry": null }`. Lock order: the asset `FOR NO KEY UPDATE`, the destination's values `FOR SHARE`, the `MAF` counter, the round, the insert (whose guard reads the asset `FOR SHARE` again in the same transaction). E5 also refuses an asset whose authorisation of a sale is in force (`AST_MOVEMENT_PENDING` with that movement's id and code).

**Sample Response** `201`, `ETag: "1"`

```json
{ "id": "0193f1c0-…", "code": "MAF-2026-000001",
  "asset": { "id": "0193e2a0-…", "code": "AF-2026-000001", "description": "Pick-up Toyota Hilux 2023" },
  "kind": "TRASLADO", "status": "PENDIENTE", "reason": "Reasignado a la sede de Xela",
  "from": { "branch": { "id": "…", "code": "0101", "name": "ASTRA Zona 12" }, "costCenter": { "id": "…", "code": "03", "name": "Operaciones" }, "custodian": "Gerencia de operaciones" },
  "to": { "branch": { "id": "…", "code": "0201", "name": "ASTRA Xela" }, "costCenter": { "id": "…", "code": "03", "name": "Operaciones" }, "custodian": "Supervisor Xela" },
  "requestedBy": "…", "requestedByName": "Ana López", "requestedAt": "2026-06-15T18:00:00Z",
  "decidedBy": null, "decidedByName": null, "decidedAt": null, "rejectReason": null, "effectiveDate": null,
  "mayDecide": false, "barredReason": "REQUESTER", "version": 1 }
```

**Error codes:** `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `AST_ASSET_STATUS_INVALID` (409), `AST_MOVEMENT_PENDING` (409), `AST_TRANSFER_SAME_LOCATION` (422), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-AST-011-01 | A transfer requested | An asset at 0101 / 01 with custodian "Contabilidad" | Request it to 0201 / 03 with a new custodian | `201`, `ETag: "1"`, `MAF-2026-000001`, `PENDIENTE`, `from` 0101 / 01 / "Contabilidad", `to` 0201 / 03 with the custodian, `mayDecide` false with `barredReason` `REQUESTER` | The asset unchanged; one `FIXED_ASSET_MOVEMENT` round `OPEN` of one step; one `audit_event` `fixed_asset_movement.request` | api |
| TC-AST-011-02 | Validation (E2) | An asset | Bodies without `assetId`, `reason`, `toBranchId`, `toCostCenterId`; `kind` `BAJA`; a reason of 501 characters; an unknown field | `400` with the field's code each | No movement | api |
| TC-AST-011-03 | The destination's references (E6) | An inactive cost centre | A random branch and the inactive cost centre | `400`: `REFERENCE_NOT_FOUND` on `toBranchId`, `REFERENCE_INACTIVE` on `toCostCenterId` | | api |
| TC-AST-011-04 | The same location (E7) | An asset at 0101 / 01 | Request 0101 / 01; then 0101 / 03 | `422 AST_TRANSFER_SAME_LOCATION`; `201` | | api |
| TC-AST-011-05 | Only an `ACTIVO` asset (E3, E4) | An `ANULADO` asset; an invoice's pending asset | Request it; request a random id | `409 AST_ASSET_STATUS_INVALID` with `ANULADO`; `404` | A `PENDIENTE` asset (an invoice's, not completed) answers `409` with `PENDIENTE` | api |
| TC-AST-011-06 | A movement already waiting (E5) | A waiting transfer | Another holder requests the asset again | `409 AST_MOVEMENT_PENDING` with the first's id and code | | api |
| TC-AST-011-07 | No permission (E1) | A reader; the accountant (`fixed_asset.update`, no `fixed_asset.move`) | Request | `403` both | | api |
| TC-AST-011-08 | Tenant isolation | Company B's asset and branch | Request B's asset as company A; A's asset to B's branch | `404`; `400 REFERENCE_NOT_FOUND` | | api |
| TC-AST-011-09 | A replayed key (E8) | none | The same key and body twice; the same key with another reason | `201` twice with one id; `422 IDEMPOTENCY_KEY_REUSED` | One movement | api |
| TC-AST-011-10 | The database refuses a movement out of its shape, whoever writes it | An asset with a custodian | As the owner role: the service's shape; then inserted `APROBADO`, from another branch, without the custodian, to the same location, naming a round of another subject | The first passes; each other is refused (`fixed_asset_movement_guard`, `fixed_asset_movement_transfer_ck`) | Every attempt rolled back | api |
| TC-AST-011-12 | A write-off requested (stage 2) | An `ACTIVO` asset at 0101 | Request it `BAJA`, `ROBO`, the 10th of June, with a reference | `201`, `PENDIENTE`, `to` null, `from` 0101, `writeOff` with the cause, day and reference and no amounts or entry, `mayVoid` false | The asset `ACTIVO`; the request's audit event carries the cause | api |
| TC-AST-011-13 | A write-off's validation (E2, E10) | An asset | No `cause`; `cause` `VENDIDO`; no `occurredOn`; `ROBO` and `EXTRAVIO` without a reference (blank); a write-off naming `toBranchId`; a transfer naming `cause`; `occurredOn` tomorrow; `INSERVIBLE` with a reference | `400` with `REQUIRED`, `NOT_ALLOWED_VALUE`, `REQUIRED`, `REQUIRED` twice, `UNKNOWN_FIELD` twice, `OUT_OF_RANGE`; the last `201` | No movement before the last | api |
| TC-AST-011-14 | A sale authorisation requested (slice 19c) | An `ACTIVO` asset | Request it `VENTA` at a price of 750 000 | `201`, `PENDIENTE`, `to` and `writeOff` null, `sale.price` 750 000, `sale.authorizedUntil` null, `mayVoid` false | The asset `ACTIVO`; one `audit_event` `fixed_asset_movement.request` with the price | api |
| TC-AST-011-15 | A sale authorisation's validation (E2) | An asset | No `price`; `price` 0; 1.5; `cause` or `toBranchId` on a sale; `price` on a write-off and on a transfer | `400`: `REQUIRED`, `OUT_OF_RANGE`, `INVALID_FORMAT`, `UNKNOWN_FIELD` each on its field | No movement | api |
| TC-AST-011-16 | A sale authorisation requested on screen (slice 19c; with TC-SAL-003-69) | An `ACTIVO` asset of the spec's own | "Autorizar venta" on the asset's page, price 4500, reason, "Solicitar autorización" | "Autorización de venta solicitada. Queda por autorizar."; the banner of the waiting movement says "Venta" | The asset's page offers no other movement while it waits | e2e |
| TC-AST-011-11 | A transfer requested on screen | An `ACTIVO` asset; the accountant holding `fixed_asset.move` | "Trasladar", the destination, "Motivo", "Solicitar traslado" | "Traslado solicitado. Queda por autorizar." | The asset's page shows the waiting transfer and no "Trasladar" | e2e |
