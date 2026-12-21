### UC-INV-032: Request a stock adjustment

**Goal:** A person asks to bring stock in, or take it out, of one branch for one reason.

**Description:** Creates the adjustment `PENDIENTE` with the next `AJI` number and opens its approval round with the requester as submitter. Nothing moves and nothing posts until another person approves it (UC-INV-033), which checks everything again. Each exit is checked against the branch's stock now (BR-INV-002); the stock is not reserved. An entry's value may be sent, or left for the approver: a requester who may not see costs sends none.

| Field | Value |
|---|---|
| Primary Actor | Requester (cashier, purchasing, logistics, accountant, finance manager) |
| Trigger | "Nuevo ajuste" on "Ajustes de inventario", fills the form, "Solicitar" |

**Preconditions:** Permissions `stock_adjustment.read` and `stock_adjustment.create`.

**The pickers (2026-12-21, BR-AUTH-017):** the consumption account of a `CONSUMO_INTERNO` request is chosen from UC-COA-010 with `purpose=CONSUMPTION` (the accounts BR-INV-032's test allows, `account.lookup` or `account.read`), which replaces the expense family's list of UC-COA-002; the cost centre reads UC-DIM-005. `CAJERO` holds the lookup codes and requests a consumption adjustment (TC-INV-032-09). E5 stays as the server's check at the request and the approval.

**Postconditions (Success):** An adjustment `PENDIENTE` with its number, its lines and its round `OPEN` with the `SUBMIT` step by the requester; an `audit_event` `stock_adjustment.request` with the number, the branch, the reason and the lines (products and quantities; no value). No movement and no entry.

**Rules:** BR-INV-030, BR-INV-032, BR-INV-017, BR-INV-002, BR-NUM-002, BR-APR-005

**Prototype:** V231's adjustment form (reasons, branch, lines with the unit cost). Deliberate differences: V231's four-decimal unit cost and its fixed cost centre CC-03 are not ported; the cost centre is chosen (or none); the value is the line's total in cents.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Nuevo ajuste": branch, reason, the reason's extra, an optional cost centre (offered to holders of `dimension.lookup` or `dimension.read`, UC-DIM-005, BR-AUTH-017, 2026-12-21), notes, and 1 to 100 lines (product, direction when the reason is `CAMBIO_PROVEEDOR`, quantity, and for an entry an optional value, pre-filled for a holder of `stock_cost.read` from the product's average at the branch or, with no stock there, its last purchase's net unit cost when the user may read purchases); the form shows each exit's stock at the branch; "Solicitar" |
| 2 | Web | Sends `POST /api/v1/stock-adjustments` with the body and an `Idempotency-Key` |
| 3 | System | Validates the body (types, limits, the reason's extras, the lines' directions, a product once; unknown fields refused) |
| 4 | System | Reads shared: the branch (active, the company's), the cost centre (active), the supplier (the company's), the consumption account (BR-INV-032) and the products (the company's, active, `PRODUCTO`; for `CONSUMO_INTERNO` each for consumption, BR-INV-017) |
| 5 | System | In one transaction: reads each exit's balance at the branch and refuses one above it; takes the next `AJI` number for the year of today in Guatemala; inserts the adjustment `PENDIENTE` and its lines with its round (`Approvals.submit`, the requester as submitter); inserts the `audit_event` |
| 6 | System | Answers `201` with the adjustment of UC-INV-031's shape, `Location` and `ETag` |
| 7 | Web | Opens the adjustment's page with "Se solicitó el ajuste AJI-…." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `stock_adjustment.create` |
| 2 | Web | A user without it sees no "Nuevo ajuste" |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-INV-030)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Every field error in one answer: `REQUIRED` (`branchId`, `reason`, `lines`, a line's `productId` and `quantity`; `supplierId` for `REGALIA_PROVEEDOR` and `CAMBIO_PROVEEDOR`; `countReference` for `SOBRANTE_CONTEO` and `FALTANTE_CONTEO`; `consumptionAccountId` for `CONSUMO_INTERNO`; a line's `direction` for `CAMBIO_PROVEEDOR`), `INVALID_FORMAT` (an id that is not a UUID, a `reason` or `direction` outside its values, control characters), `TOO_LONG` (`countReference` over 60, `notes` over 500), `OUT_OF_RANGE` (`lines` empty or over 100, a `quantity` not above 0 or above 999 999 999 999, a `value` not above 0 or above 99 999 999 999 999), `NOT_ALLOWED_VALUE` (an extra the reason does not take; a `direction` other than the reason's; a `value` on an exit; a `CAMBIO_PROVEEDOR` without an entry and an exit, on `lines`), `NOT_UNIQUE` (a product on a second line, on `lines[i].productId`), `UNKNOWN_FIELD` (`status`, `number` or an unknown field) |
| 2 | Web | Shows each error under its field |

**E3: A reference cannot be used** (at Step 4) `VALIDATION_FAILED` (BR-INV-030)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An id that is not a branch, cost centre, supplier, account or product of the company: `REFERENCE_NOT_FOUND`; an inactive branch, cost centre or product: `REFERENCE_INACTIVE`; a product of kind `SERVICIO`: `REFERENCE_NOT_ALLOWED` on `lines[i].productId` (BR-INV-003) |

**E4: Not for consumption** (at Step 4) `INV_PRODUCT_NOT_FOR_CONSUMPTION` (BR-INV-032, BR-INV-017)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A line of a `CONSUMO_INTERNO` adjustment names a product not available for internal consumption: `422` with `params.line` (1-based) and `params.product` (the code); nothing is saved |

**E5: Consumption account not allowed** (at Step 4) `INV_CONSUMPTION_ACCOUNT_NOT_ALLOWED` (BR-INV-032)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The consumption account fails BR-INV-032's test: `422` with `params.reason` (`NOT_POSTING`, `INACTIVE`, `NOT_EXPENSE` (not family 6), `SYSTEM_ROLE`, `SUBLEDGER_GROUP`, `BANK_ACCOUNT`, `ITEM_ACCOUNT`) |

**E6: Not enough stock** (at Step 5) `INV_INSUFFICIENT_STOCK` (BR-INV-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An exit's quantity is above the branch's balance of its product (0 when it never moved there): `422` with `params.product`, `params.branch`, `params.available`, `params.requested`; nothing is saved and no number is taken |

**E7: Missing, replayed or reused key; a lock wait** (at Step 2) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`, `SERVICE_UNAVAILABLE` (BR-NUM-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-INV-009 E5 and E6 |

#### Alternative Flows

**A1: An entry with no value** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Saves the line with `value` null; the approver sets it (UC-INV-033 A1) |

#### API Endpoint

`POST /api/v1/stock-adjustments`: synchronous. **`Idempotency-Key` required** (a number is taken). Body: `branchId`, `costCenterId` (optional), `reason`, `supplierId`, `countReference`, `consumptionAccountId` (each as the reason takes it), `notes` (optional), `lines`: `[{ productId, direction (only for CAMBIO_PROVEEDOR), quantity, value (optional, an entry only) }]`.

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "branchId": "0193c1a0-2b00-7a10-8c01-000000000b01", "reason": "CONSUMO_INTERNO",
  "consumptionAccountId": "0193c1a0-2b00-7a10-8c01-000000000c61", "notes": "Agua para la sala de espera",
  "lines": [ { "productId": "0193c1a0-2b00-7a10-8c01-000000000p01", "quantity": 12000 } ] }
```

**Sample Response** `201`, `Location: /api/v1/stock-adjustments/{id}`, `ETag: "1"`: UC-INV-031's shape with `number` `AJI-2026-000001`, `status` `PENDIENTE`.

**Error codes:** `VALIDATION_FAILED` (400), `INV_PRODUCT_NOT_FOR_CONSUMPTION` (422), `INV_CONSUMPTION_ACCOUNT_NOT_ALLOWED` (422), `INV_INSUFFICIENT_STOCK` (422), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-032-01 | Request on screen | The purchasing assistant of the second demo company; a product with stock | "Nuevo ajuste", branch, "Producto dañado", one line, "Solicitar" | The notice with the number; the page "Pendiente" | The form showed the stock; no value field on the exit | e2e |
| TC-INV-032-02 | A request opens a round, takes a number, audits | A product with 60 000 at the branch | One request of each reason with its extra | `201`, `Location`, `ETag: "1"` each | Numbers `AJI-<year>-000001` onward for a new company; `PENDIENTE`; round 1 `OPEN` with one `SUBMIT` by the caller; one `audit_event` `stock_adjustment.request` each, with no value; no movement, no entry, the balance unchanged | api |
| TC-INV-032-03 | Invalid bodies | none | Each `REQUIRED`, `INVALID_FORMAT`, `TOO_LONG`, `OUT_OF_RANGE`, `NOT_ALLOWED_VALUE`, `NOT_UNIQUE` and `UNKNOWN_FIELD` of E2 | `400 VALIDATION_FAILED` each, every error of one body in one answer | No number taken | api |
| TC-INV-032-04 | References | An inactive branch, cost centre and product; a service; another tenant's supplier | Each | `400 VALIDATION_FAILED`: `REFERENCE_INACTIVE`, `REFERENCE_NOT_ALLOWED`, `REFERENCE_NOT_FOUND` on their fields | | api |
| TC-INV-032-05 | Internal consumption | A product for consumption and one not; a group account, an inactive expense account, an asset account, the account a system role names, and one of family 6 allowed | A `CONSUMO_INTERNO` request with each | The allowed one `201`; `422 INV_PRODUCT_NOT_FOR_CONSUMPTION` with `params.line`; `422 INV_CONSUMPTION_ACCOUNT_NOT_ALLOWED` with `params.reason` `NOT_POSTING`, `INACTIVE`, `NOT_EXPENSE`, `SYSTEM_ROLE` (the later reasons of E5, `SUBLEDGER_GROUP`, `BANK_ACCOUNT` and `ITEM_ACCOUNT`, name accounts outside family 6 in the V41 chart, so the family refuses them first) | No number taken by a refusal | api |
| TC-INV-032-06 | Not enough stock | A product with 6 000 at the branch; another with no record there | An exit of 6 001; an exit of the other; an entry of the other | `422 INV_INSUFFICIENT_STOCK` twice, `params.available` 6 000 then 0; the entry `201` | Exactly 6 000 succeeds | api |
| TC-INV-032-07 | Idempotent replay and no permission | A user with `stock_adjustment.read` only | The same key and body twice; the same key with another body; a request as that user | The stored `201` twice, one adjustment; `422 IDEMPOTENCY_KEY_REUSED`; `403` with `params.permission` `stock_adjustment.create` | One number taken | api |
| TC-INV-032-08 | A requested product keeps its kind | A product with no movement named by a pending entry adjustment | Change its kind (UC-INV-005); as the owner role, the same `UPDATE` | `409 INV_PRODUCT_HAS_HISTORY` with `params.history` `["STOCK_ADJUSTMENT"]`; the database refuses it (BR-INV-010) | The kind unchanged | api |
| TC-INV-032-09 | The cashier requests "Consumo interno" with the lookups only (BR-AUTH-017, 2026-12-21) | The seeded cashier (`cajero`: `stock_adjustment.create`, `account.lookup`, `dimension.lookup`, no `account.read` nor `dimension.read`); a product available for consumption with stock at 0101 | "Nuevo ajuste", reason "Consumo interno": the consumption account picker (`purpose=CONSUMPTION`), an expense account, a cost centre, a product line, "Solicitar" | The request is accepted `PENDIENTE` with its number | The account picker lists only accounts that pass E5 (none a system role, bank or item names); the cost centre picker lists the active cost centres; no `/api` answer is a 403 | e2e |
