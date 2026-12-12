### UC-AST-005: Change an asset, or void a mistaken opening asset

**Goal:** The accountant corrects an asset's data and, while nothing has been depreciated, its class and amounts; or takes out an opening asset loaded by mistake.

**Description:** A merge patch of an `ACTIVO` asset (a `PENDIENTE` one is completed instead, UC-AST-004). Always changeable: `description`, `serial`, `custodian` and, on an opening asset, `previousCode` and `reference`. Changeable while the asset has no live depreciation, which until stage 4 is always: `classId` (an opening asset's class; its asset account follows it, BR-AST-006, and its rate becomes the new class's unless `rateBp` is sent), `rateBp` (above 0, at most the class's, BR-AST-002, provisional a-76), `businessLineId`, `startMonth`, and an opening asset's `acquisitionDate`, `cost`, `openingAccumulated` and `depreciatedThrough` (BR-AST-008). Never changeable here: the code, the origin, the branch and the cost centre (an `ACTIVO` asset moves only by slice 19b's transfer; the database refuses it too). The result is checked as the opening load checks a row: the start month not before the acquisition month, the opening amount 0 to the cost with its month named exactly when above 0 and not before the start month, the acquisition date not after today, the dimensions the class's expense account requires (BR-AST-006), and, when the first month or the remaining value changed, the first month not in a closed period (BR-AST-008). Since stage 4, a change of those fields (`classId`, `rateBp`, `businessLineId`, `startMonth`, `acquisitionDate`, `cost`, `openingAccumulated`, `depreciatedThrough`) of an asset with a live depreciation, or its void, answers `AST_ASSET_DEPRECIATED` (E12); its runs are voided first (UC-AST-009).

**The void of a mistaken opening asset (decision 9 of the 19 list):** `status` `ANULADO` with a `reason`; the asset then never changes again and leaves the register's default view, the book and (from stage 5) the close's check, which it would otherwise hold until depreciated. An opening asset posts nothing (c-120 a), yet its void follows BR-APR-007 like every other void: whoever loaded it does not void it, the administrator included, and another holder of `fixed_asset.update` does (E13; the user's decision 2026-12-08, replacing the stage 1 text that let the loader take it out). An invoice asset (stage 2) is cancelled only by its invoice's void (BR-AST-013), and keeps what its invoice line set: its class, rate, cost and acquisition date, and it has no previous code, reference nor opening amount (E11); its description, serial, custodian, business line and start month change as an opening asset's.

| Field | Value |
|---|---|
| Primary Actor | Accountant |
| Trigger | "Editar" or "Anular carga" on the asset's page |

**Preconditions:** Permissions `fixed_asset.read` and `fixed_asset.update`; the asset `ACTIVO`.

**Postconditions (Success):** The asset changed, `version` + 1; an `audit_event` `fixed_asset.update` with the changed fields before and after, or `fixed_asset.void` (WARNING) with the reason.

**Rules:** BR-AST-002, BR-AST-005, BR-AST-006, BR-AST-008, BR-AST-011, BR-AST-013, BR-AST-016, BR-APR-007

**Revision 19b stage 1 (BR-AST-016, BR-AST-008):** an opening asset is not voided while a movement of it waits (E14); its other fields still change. The branch and cost centre change only through an approved transfer (UC-AST-013).

**Prototype:** none (V136 edits no asset).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Editar" on the asset's page: the dialog shows the fields; changes some; "Guardar" |
| 2 | Web | Sends `PATCH /api/v1/fixed-assets/{id}` with the fields changed and `If-Match` |
| 3 | System | Validates the body (types, limits, unknown fields) |
| 4 | System | Locks the asset `FOR NO KEY UPDATE`; checks the version and its status; reads the new class (not locked: the application cannot change a class, and the database checks it again) and the business line (`FOR SHARE`) when sent; merges the change and checks the result (the rate, the months, the amounts, the dimensions); when the first month or the remaining value changed and the first month is at or before the current month (Guatemala), holds its period through `ledger.api.Postings.checkPeriod` on its last day, so a close waits |
| 5 | System | Updates the asset, `version` + 1; writes the `audit_event` |
| 6 | System | Answers `200` with the asset as UC-AST-003 and its `ETag` |
| 7 | Web | "Activo actualizado."; the page shows it |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `fixed_asset.update` |
| 2 | Web | A user without it sees no "Editar" nor "Anular carga" |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Every field error in one answer: `REQUIRED` (`description` sent `null` or blank; `reason` with `status`), `INVALID_FORMAT` (an id, a date, a month not `YYYY-MM`, an amount not an integer; a control character), `TOO_LONG` (`description` 200, `serial` 60, `custodian` 100, `previousCode` 40, `reference` 100, `reason` 500), `OUT_OF_RANGE` (`cost` 0 or above 100 000 000 000 000 cents; `openingAccumulated` below 0; `rateBp` 0 or above 10 000), `NOT_ALLOWED_VALUE` (`status` other than `ANULADO`; a field sent with `status`; `reason` without `status`), `UNKNOWN_FIELD` (`code`, `origin`, `branchId`, `costCenterId`, any other) |

**E3: Not found** (at Step 4) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The id does not exist, belongs to another tenant, or is not a UUID: `404` |

**E4: The asset is `ANULADO`, `PENDIENTE` or, since slice 19b stage 2, `BAJA`** (at Step 4) [api] `AST_ASSET_STATUS_INVALID` (BR-AST-008, BR-AST-006, BR-AST-015)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `409` with `params.status` (`ANULADO`, or `PENDIENTE`: complete it first, UC-AST-004); nothing changes (the database refuses it too) |
| 2 | Web | An `ANULADO` asset's page offers no action |

**E5: Class or rate not allowed** (at Step 4) `VALIDATION_FAILED` (BR-AST-002, BR-AST-006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `classId` not a class of the company: `REFERENCE_NOT_FOUND`; an inactive class: `REFERENCE_INACTIVE`; `businessLineId` not found or inactive: the same codes; `rateBp` above the class's: `OUT_OF_RANGE` with `max` the class's rate |

**E6: A dimension the class's expense account requires** (at Step 4) `AST_DIMENSION_REQUIRED` (BR-AST-006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | After the change the class's expense account requires a business line the asset does not carry, or a project (an asset carries none): `422` with `params.dimension` (`BUSINESS_LINE`, `PROJECT`) |
| 2 | Web | Says the class's depreciation account requires that dimension |

**E7: Inconsistent amounts or months** (at Step 4) `VALIDATION_FAILED` (BR-AST-008)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The merged asset breaks a check: `acquisitionDate` after today (`OUT_OF_RANGE` with `max`); `startMonth` before the acquisition month (`OUT_OF_RANGE` with `min`); `openingAccumulated` above the cost (`OUT_OF_RANGE` with `max`); `depreciatedThrough` missing while `openingAccumulated` is above 0 (`REQUIRED`), sent while it is 0 (`NOT_ALLOWED_VALUE`), or before `startMonth` (`OUT_OF_RANGE` with `min`). Each error names the field the request sent, or the stored field it conflicts with |

**E8: The first month's period is closed or missing** (at Step 4) `JRN_PERIOD_CLOSED`, `JRN_PERIOD_MISSING` (BR-AST-008)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The asset's new first month is at or before the current month and its period is closed (`409 JRN_PERIOD_CLOSED`) or not opened (`409 JRN_PERIOD_MISSING`), with `params.year` and `month`: a month already closed would never get its depreciation; nothing changes |

**E9: Stale or missing version** (at Step 4) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `If-Match` differs from the stored version: `412` with `params.current`; missing: `428` |
| 2 | Web | Reloads the asset and asks to review the change |

**E10: Waited too long for a lock** (at Step 4) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A close holds the period past the lock timeout: `503` with `Retry-After: 1` |

**E11: An invoice asset's fixed fields, or its void** (at Step 4) `VALIDATION_FAILED`, `AST_ASSET_STATUS_INVALID` (BR-AST-005, BR-AST-013; slice 19a stage 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | On an asset of origin `FACTURA`: `previousCode`, `reference`, `depreciatedThrough` or an `openingAccumulated` above 0 sent, or a `classId`, `rateBp`, `acquisitionDate` or `cost` other than the stored one: `400` with `NOT_ALLOWED_VALUE` and `params.origin` `FACTURA` on each; `status` `ANULADO`: `409 AST_ASSET_STATUS_INVALID` with `params.status` and `params.origin` `FACTURA` (only its invoice's void cancels it); nothing changes |

**E12: The asset has a live depreciation** (at Step 4, under the asset's lock) `AST_ASSET_DEPRECIATED` (BR-AST-006, BR-AST-011; slice 19a stage 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A field the depreciation freezes is sent with another value, or `status` `ANULADO`, while the asset has a live depreciation line: `409` with `params.code` and, for a change, `params.fields` (the frozen fields sent, in name order); nothing changes. The database refuses it too (`fixed_asset_depreciated_tg`). The fields that never freeze (`description`, `serial`, `custodian`, `previousCode`, `reference`) still change |

**E13: The loader voids an opening asset** (at Step 4, under the asset's lock, before E12) `JRN_VOID_BY_AUTHOR` (BR-APR-007; the user's decision 2026-12-08)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `status` `ANULADO` sent by the person who loaded the asset (its `createdBy`), whatever their profile: `422` with `params.document` `FIXED_ASSET`; nothing changes. The database refuses it too (`fixed_asset_void_author_tg`, `V20261208160000__ast_opening_void_author`). The loader still changes the asset's other fields |
| 2 | Web | On the asset's page "Anular" shows disabled, with "Usted lo cargó: debe anularlo otra persona." |

**E14: A movement of the asset waits** (at Step 4, under the asset's lock, after E13) `AST_MOVEMENT_PENDING` (BR-AST-016, BR-AST-008; slice 19b)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `status` `ANULADO` while a movement of the asset is `PENDIENTE`, or (slice 19c) an approved authorisation of its sale is in force today: `409` with `params.movementId` and `params.code`; nothing changes; the movement is decided first (an authorisation is cancelled, UC-AST-016, or lapses). The database refuses both too (`fixed_asset_guard`: a waiting one since `V20261209002000`; one in force on the void's date, `voided_at` in Guatemala, since `V20261210100000`). Tested by TC-AST-005-17, TC-AST-005-18 |

#### Alternative Flows

**A1: Nothing changes** (at Step 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Every field sent equals the stored one: `200` with the asset as it is, the same version, no `audit_event` |

**A2: Void a mistaken opening asset** (at Step 1) (BR-AST-008)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Anular carga" on an opening asset's page: the confirmation "Anular el activo {código}. Úselo solo para un activo cargado por error: deja de contar en el registro y en el libro, y no se puede revertir." with "Motivo" (required); "Anular" |
| 2 | Web | Sends `{ "status": "ANULADO", "reason": "…" }` with `If-Match` |
| 3 | System | Checks the voider is not the loader (E13); sets `ANULADO` with the reason, the time and the user; `audit_event` `fixed_asset.void` (WARNING); answers `200` |
| 4 | Web | "Activo anulado."; the page shows the state and the reason, with no action |

**A3: A class change** (at Step 4) (BR-AST-006, BR-AST-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `classId` changes on an opening asset: its asset account becomes the new class's; its rate becomes the new class's unless `rateBp` is sent (E5 when above) |

#### API Endpoint

`PATCH /api/v1/fixed-assets/{id}`: synchronous, a merge patch (`application/json`). **`If-Match` required.** No `Idempotency-Key` (`If-Match` makes a repeat harmless). Body fields: `description`, `serial`, `custodian`, `previousCode`, `reference` (texts trimmed; `null` clears the optional ones), `classId`, `rateBp`, `businessLineId` (`null` clears it), `startMonth` (`YYYY-MM`), `acquisitionDate`, `cost`, `openingAccumulated`, `depreciatedThrough` (`YYYY-MM` or `null`); or `status` (`ANULADO`) with `reason`.

**Sample Request**

```json
{ "custodian": "Jefatura de tecnología", "rateBp": 2500 }
```

**Sample Response** `200`, `ETag: "2"`: the asset as UC-AST-003.

**Error codes:** `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `AST_ASSET_STATUS_INVALID` (409), `AST_ASSET_DEPRECIATED` (409, stage 4), `AST_MOVEMENT_PENDING` (409, E14, slice 19b), `AST_DIMENSION_REQUIRED` (422), `JRN_VOID_BY_AUTHOR` (422, E13), `JRN_PERIOD_CLOSED` (409), `JRN_PERIOD_MISSING` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-AST-005-01 | Edit on screen | The seeded desks (ANT-0003); the accountant | "Editar", change the custodian, "Guardar"; in `finally` the custodian back | "Activo actualizado."; the page shows it | | e2e |
| TC-AST-005-02 | Change and audit | An opening asset | `{ "description": "…", "serial": null, "custodian": "…" }` | `200`, `version` 2, `ETag: "2"` | The fields changed, `serial` cleared; one `audit_event` `fixed_asset.update` with before and after of the three fields only | api |
| TC-AST-005-03 | Class, rate and amounts (A3, BR-AST-002, BR-AST-006) | A COMP asset at 3333 | `classId` MOB; then `rateBp` 1500; then `rateBp` 2500 with MOB at 2000; then `cost`, `openingAccumulated` and `depreciatedThrough` changed together | `200` with MOB's asset account and rate 2000; `200` with 1500; `400` `OUT_OF_RANGE` on `rateBp` with `max` 2000; `200` | `assetAccount` follows the class; the book value follows the amounts | api |
| TC-AST-005-04 | Validation (E2, E7) | An opening asset with an opening amount | `description` `null`; `code`; `branchId`; `status` `ACTIVO`; `status` `ANULADO` without `reason`; `status` with `custodian`; `startMonth` `2026-13`; `startMonth` before the acquisition; `openingAccumulated` above the cost; `openingAccumulated` 0 with `depreciatedThrough` kept; `acquisitionDate` tomorrow | `400 VALIDATION_FAILED` each, the field and code of E2 or E7 | Nothing changes | api |
| TC-AST-005-05 | References (E5) | An inactive class and an inactive business line (owner role) | `classId` random; `classId` the inactive class; `businessLineId` the inactive line | `400` `REFERENCE_NOT_FOUND`; `REFERENCE_INACTIVE`; `REFERENCE_INACTIVE` | | api |
| TC-AST-005-06 | Dimension required (E6) | MOB's expense account requiring a business line and LAV's a project (owner role) | Clear the business line of a MOB asset; move an asset to LAV | `422 AST_DIMENSION_REQUIRED` with `dimension` `BUSINESS_LINE`; with `PROJECT` | Nothing changes | api |
| TC-AST-005-07 | Closed and missing periods (E8) | 2026 open with January closed; 2025 not opened; an asset depreciated through 2025-11 | `depreciatedThrough` `2025-12` (first month January, closed); `depreciatedThrough` `2025-10` (first month November 2025, no period); `startMonth` and amounts making it fully depreciated in a closed month; `startMonth` in 2027 with no opening amount | `409 JRN_PERIOD_CLOSED` with year 2026 and month 1; `409 JRN_PERIOD_MISSING` with 2025 and 11; `200` (nothing left to depreciate); `200` (a future month is not checked) | | api |
| TC-AST-005-08 | Void a mistaken opening asset (A2, E4) | An opening asset | `{ "status": "ANULADO", "reason": "Cargado dos veces" }`; then any change | `200` `ANULADO` with the reason, `voidedBy`, `voidedAt`; then `409 AST_ASSET_STATUS_INVALID` with `status` `ANULADO` | One `audit_event` `fixed_asset.void` (WARNING) with the reason (an asset whose loader is not the voider: E13 is TC-AST-005-15); as the owner role, an update of an `ANULADO` asset, a change of an `ACTIVO` asset's branch a status back to `ACTIVO` and a void that also changes the cost are refused by the guard | api |
| TC-AST-005-09 | Nothing changes (A1) | An opening asset | Its own custodian | `200`, the same version | No `audit_event` | api |
| TC-AST-005-10 | Stale and missing version | An opening asset changed once | `If-Match: "1"`; no `If-Match` | `412 VERSION_CONFLICT` with `params.current` 2; `428 VERSION_REQUIRED` | | api |
| TC-AST-005-11 | No permission and tenant isolation | Tenants A and B | As a reader of A (`fixed_asset.read` only); as B's accountant on A's asset | `403 AUTH_FORBIDDEN` with `fixed_asset.update`; `404 RESOURCE_NOT_FOUND` | A's asset unchanged | api |
| TC-AST-005-13 | An invoice asset (E4, E11; stage 2) | A pending asset of a posted invoice | A change while pending; complete it; then `cost`, `acquisitionDate`, `classId` and `rateBp` together; `status` `ANULADO`; `serial`, `custodian` and `startMonth` | `409 AST_ASSET_STATUS_INVALID` with `status` `PENDIENTE`; `200`; `400` with four `NOT_ALLOWED_VALUE` (`origin` `FACTURA`); `409 AST_ASSET_STATUS_INVALID` with `origin` `FACTURA`; `200` | | api |
| TC-AST-005-14 | A live depreciation freezes it (E12, stage 4) | An asset depreciated for June | `cost`; `status` `ANULADO` with a reason; `serial` and `custodian`; after the run's void, `cost` again | `409 AST_ASSET_DEPRECIATED` with `fields` [`cost`]; `409 AST_ASSET_DEPRECIATED`; `200`; `200` | The database's freeze: TC-AST-007-05 | api |
| TC-AST-005-15 | The loader does not void it (E13, BR-APR-007) | An opening asset loaded by the administrator, who holds every asset permission | Its void by the administrator; a change of its custodian by the administrator; as the owner role, its void naming the loader as voider and, rolled back, another voider; its void by another holder of `fixed_asset.update` | `422 JRN_VOID_BY_AUTHOR` with `document` `FIXED_ASSET`, the asset `ACTIVO` and no `audit_event`; `200`; the guard refuses the first ("does not void it") and passes the second; `200` `ANULADO` | | api |
| TC-AST-005-16 | The loader's "Anular" on screen (E13) | Two assets the second company's administrator loads (TC-AST-006-01) | The administrator opens one | "Anular" disabled, with "Usted lo cargó: debe anularlo otra persona." | The external accountant voids both in `finally` | e2e |
| TC-AST-005-17 | Not voided while a movement waits (E14, slice 19b) | An opening asset with a waiting transfer | Its void by the accountant; its custodian changed; as the owner role, its void | `409 AST_MOVEMENT_PENDING` with the movement; `200`; refused by `fixed_asset_guard` | | api |
| TC-AST-005-18 | Not voided while an authorisation of its sale is in force (E14, slice 19c) | An opening asset with an approved `VENTA` in force through 31/07/2026 | Its void by the administrator; as the owner role, its void dated 31/07/2026 23:30 in Guatemala, then 01/08/2026 00:30 | `409 AST_MOVEMENT_PENDING` with the authorisation; refused by `fixed_asset_guard`; then passes every guard (the attempt rolled back) | Refused only while in force | api |
| TC-AST-005-12 | The asset guard (BR-AST-002, BR-AST-006, BR-AST-008) | An opening asset of COMP; OTR made inactive (owner role) | As the owner role: its asset account to MOB's; its rate to 4000; its code; its origin; a version step of 2 and of 0; an opening amount above the cost; an insert into OTR; an insert `ANULADO` | Each refused by the database; a valid insert passes | The guard's and the constraints' messages | api |
