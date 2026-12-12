### UC-AST-004: Complete a pending asset

**Goal:** The accountant gives an asset that came from a supplier invoice its location and its start month, so it starts depreciating.

**Description:** Posting a supplier invoice with an `ACTIVO_FIJO` line created one `PENDIENTE` asset per whole unit of the line (BR-AST-005; UC-PAY-003 as revised): its cost the line's base divided by the units, the last unit taking the remaining cents; its acquisition date the invoice date; its asset account the line's, which names its class (one class per asset account, BR-AST-001) and so its rate (the class's); its description the line's; its AF code from the counter of the business date's year (BR-NUM-002); an `audit_event` `fixed_asset.create` each. Completing it confirms that class (decision 1 of the 19 list: the class is fixed at the invoice, BR-AST-007; another class answers `AST_CLASS_ACCOUNT_MISMATCH`) and sets its branch, cost centre, optional business line, start month and, if sent, a new description (BR-AST-006). The asset becomes `ACTIVO` and depreciates from its start month (stage 4). A pending asset is not depreciated and does not hold the close (decision 6); it is cancelled only by its invoice's void (BR-AST-013; UC-PAY-004 as revised).

| Field | Value |
|---|---|
| Primary Actor | Accountant |
| Trigger | "Completar" on a pending asset's page, or on the master's tab "Por completar" |

**Preconditions:** Permissions `fixed_asset.read` and `fixed_asset.update`; the asset `PENDIENTE`.

**Postconditions (Success):** The asset `ACTIVO` with its location and start month at its class's rate, `version` + 1; an `audit_event` `fixed_asset.complete`.

**Rules:** BR-AST-006, BR-AST-007

**Prototype:** none: V136 creates an asset by hand picking an invoice (`assetAdd` L3758, not ported, c-119 b).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Completar" on a pending asset: the dialog shows its class (read only, the invoice line's), "Sucursal", "Centro de costo", "Línea de negocio" (optional), "Mes de inicio" (the month after the acquisition by default) and "Descripción"; "Completar" |
| 2 | Web | Sends `POST /api/v1/fixed-assets/{id}/complete` with `If-Match` |
| 3 | System | Validates the body |
| 4 | System | Locks the asset `FOR NO KEY UPDATE`; checks the version, the status and the class; reads the branch, cost centre and business line `FOR SHARE`; checks the start month, the dimensions the class's expense account requires, and, when the start month is at or before the current month (Guatemala), holds its period open through `ledger.api.Postings.checkPeriod` on its last day |
| 5 | System | Updates the asset to `ACTIVO` with the class's rate, `version` + 1; writes the `audit_event` |
| 6 | System | Answers `200` with the asset as UC-AST-003 and its `ETag` |
| 7 | Web | "Activo completado."; the page shows it |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `fixed_asset.update` |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Every field error in one answer: `REQUIRED` (`classId`, `branchId`, `costCenterId`, `startMonth`; `description` `null` or blank), `INVALID_FORMAT` (an id; a month not `YYYY-MM`), `TOO_LONG` (`description` 200), `UNKNOWN_FIELD` (any other) |

**E3: Not found** (at Step 4) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The id does not exist, belongs to another tenant, or is not a UUID: `404` |

**E4: Not pending** (at Step 4) [api] `AST_ASSET_NOT_PENDING` (BR-AST-006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The asset is `ACTIVO` (completed already, or an opening asset) or `ANULADO`: `409` with `params.status` |

**E5: Another class** (at Step 4) `AST_CLASS_ACCOUNT_MISMATCH` (BR-AST-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `classId` is not the asset's class (the one whose asset account is the invoice line's): `422` with `params.classId` the asset's class; to put it in another class the invoice is voided and recorded again on that class's account |

**E6: Location not allowed** (at Step 4) `VALIDATION_FAILED` (BR-AST-006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `branchId`, `costCenterId` or `businessLineId` not a value of the company: `REFERENCE_NOT_FOUND`; inactive: `REFERENCE_INACTIVE`; the asset's class made inactive since: `REFERENCE_INACTIVE` on `classId` |

**E7: Start month before the acquisition** (at Step 4) `VALIDATION_FAILED` (BR-AST-006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `startMonth` before the acquisition month: `OUT_OF_RANGE` with `min` the acquisition month |

**E8: A dimension the class's expense account requires** (at Step 4) `AST_DIMENSION_REQUIRED` (BR-AST-006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The class's expense account requires a business line not sent, or a project (an asset carries none): `422` with `params.dimension` |

**E9: The start month's period is closed or missing** (at Step 4) `JRN_PERIOD_CLOSED`, `JRN_PERIOD_MISSING` (BR-AST-006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The start month is at or before the current month and its period is closed or not opened: `409` with `params.year` and `month`; a month already closed would never get its depreciation |

**E10: Stale or missing version** (at Step 4) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `If-Match` differs: `412` with `params.current`; missing: `428` |

**E11: Waited too long for a lock** (at Step 4) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A close holds the period past the lock timeout: `503` with `Retry-After: 1` |

#### Alternative Flows

**A1: A start month in the future** (at Step 4) (provisional a-68 c)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A start month after the current month is accepted without a period check: its close cannot come before it exists |

#### API Endpoint

`POST /api/v1/fixed-assets/{id}/complete`: synchronous. **`If-Match` required.** No `Idempotency-Key` (`If-Match` makes a repeat answer `412` or `409`). Body: `classId`, `branchId`, `costCenterId` (required), `businessLineId` (optional), `startMonth` (`YYYY-MM`, required), `description` (optional; absent keeps the invoice line's).

**Sample Request** (`If-Match: "1"`)

```json
{ "classId": "…", "branchId": "…", "costCenterId": "…", "businessLineId": null, "startMonth": "2026-07",
  "description": "Laptop Lenovo T14" }
```

**Sample Response** `200`, `ETag: "2"`: the asset as UC-AST-003, `status` `ACTIVO`.

**Error codes:** `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `AST_ASSET_NOT_PENDING` (409), `AST_CLASS_ACCOUNT_MISMATCH` (422), `AST_DIMENSION_REQUIRED` (422), `JRN_PERIOD_CLOSED` (409), `JRN_PERIOD_MISSING` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-AST-004-01 | Complete and audit | A pending asset of an invoice dated 10/06/2026 | `classId` its class, branch 0101, cost centre 06, business line 01, `startMonth` `2026-07`, a description; then another with `startMonth` `2026-06` and no business line | `200`, `ETag: "2"`, `ACTIVO` | The location, `startMonth` and `firstMonth` 2026-07, `rateBp` the class's, the description trimmed; one `audit_event` `fixed_asset.complete`; the second keeps the line's description | api |
| TC-AST-004-02 | An invoice posts its pending assets (BR-AST-005) | A class COMP; an invoice with a `GASTO` line and an asset line of three units on 121010103 | Record it (UC-PAY-003) | Three `PENDIENTE` assets of line 2 | Costs the base ÷ 3, the last with the remaining cents; dated the invoice date; class COMP at 3333; codes `AF-2026-000001..3`; three `audit_event` `fixed_asset.create`; listed by `status=PENDIENTE` and `invoiceId`; the page's `invoice`; in the book at the month's end | api |
| TC-AST-004-03 | Refusals | A pending asset; another company | Without `fixed_asset.update`; a body with a bad id, a bad month and an unknown field; another company's asset; a random id; `If-Match: "7"`; class MOB; a random branch and an inactive cost centre; `startMonth` `2026-05`; the expense account requiring a business line; June closed with `startMonth` `2026-06`; an asset completed already | `403`; `400` with every field; `404`; `404`; `412`; `422 AST_CLASS_ACCOUNT_MISMATCH` with the asset's class; `400` `REFERENCE_NOT_FOUND` and `REFERENCE_INACTIVE`; `400` `OUT_OF_RANGE` with `min` `2026-06`; `422 AST_DIMENSION_REQUIRED`; `409 JRN_PERIOD_CLOSED`; `409 AST_ASSET_NOT_PENDING` with `status` `ACTIVO` | The asset stays `PENDIENTE` | api |
| TC-AST-004-04 | The invoice's void (BR-AST-013) | An invoice with two pending assets, one completed | The finance user voids it (UC-PAY-004) | Both `ANULADO` with the invoice's reason, `voidedBy` and `voidedAt` | Two `audit_event` `fixed_asset.void`; a completion afterwards `409 AST_ASSET_NOT_PENDING`; an invoice without asset lines voids as before | api |
| TC-AST-004-05 | The database (BR-AST-005, BR-AST-007, BR-AST-013) | An invoice with a `GASTO` line and two pending assets | As the owner role, each in a transaction rolled back with the deferred checks immediate: a pending asset's description; its completion with its cost changed; `ACTIVO` without location; its line; `ANULADO` (with its reason) while its invoice is posted; a third asset on the line; an asset on the `GASTO` line; an opening asset naming the line; the class's asset account changed; the invoice voided with its assets live; then the assets and the invoice voided together | Each refused by its own message; the last passes | The guard, the checks, the deferred invoice check and `supplier_invoice_fixed_asset_tg` | api |
| TC-AST-004-06 | Complete on screen | A pending asset of an invoice the accountant records with one laptop on 121010103, dated today | "Por completar", "Completar" on its row, "Sucursal" 0101, "Centro de costo" 06, "Completar" | "Activo completado."; the row leaves the tab | The dialog shows the class COMP and the next month as "Mes de inicio" (A1: a future month); the page shows `Activo` and the invoice's number, with no "Completar" and no "Anular" (E11); the finance manager voids the invoice afterwards | e2e |
| TC-AST-004-07 | Not voided while depreciated (BR-AST-013, stage 4) | A completed invoice asset depreciated for June | Void the invoice; void June's run by another person; void the invoice | `409 AST_ASSET_DEPRECIATED` with the asset's code; `200`; `200`, the asset `ANULADO` | Also TC-PAY-004-18 | api |
| TC-AST-004-08 | The invoice's void refused by the database while its asset is depreciated (BR-AST-013) | A completed invoice asset depreciated for June | As the owner role, rolled back: the invoice alone set `ANULADA` with `supplier_invoice_fixed_asset_tg` immediate; the asset and the invoice voided together | Refused: "a voided invoice has no live fixed asset"; refused: "keeps its figures and is not voided" (`fixed_asset_depreciated_tg`) | The asset `ACTIVO`; the application's answer is TC-AST-004-07, the manual journal void refuses a document's entry (`JRN_ENTRY_BELONGS_TO_DOCUMENT`) | api |
| TC-AST-004-09 | A late invoice's asset keeps the invoice date (slice 13b, BR-JRN-018; ADR-0023 amendment 1, point 6, accepted as built, provisional on card a-77) | 15 June, May closed | An invoice dated 20 May with one `ACTIVO_FIJO` unit; the asset book at 31 May | `201`; its entry dated 15 June with `document_date` 20 May; the pending asset's acquisition date 20 May; May's book lists it under its class | The ledger shows the asset's cost only in June (the difference point 6 accepts for the closed month) | api |
| TC-AST-004-10 | Not voided while a movement of its asset waits (BR-AST-013, slice 19b) | A completed invoice asset with a transfer requested | Void the invoice; reject the transfer as another holder; void the invoice | `409 AST_MOVEMENT_PENDING` with the movement's code; `200`; `200`, the asset `ANULADO` | Also TC-PAY-004-19 | api |
