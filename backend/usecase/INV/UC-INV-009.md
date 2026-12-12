### UC-INV-009: Request a stock transfer

**Goal:** The purchasing assistant asks for stock of one product to move from one branch to another.

**Description:** Creates the transfer in `PENDIENTE` with the next `TRA` number and opens its approval round with the requester as submitter. The request checks the origin's current stock; the stock does not move and is not reserved until the transfer is authorised (UC-INV-010), which checks again (BR-INV-002). One product per transfer. A service cannot be transferred (BR-INV-003) and an inactive product cannot (BR-INV-010).

| Field | Value |
|---|---|
| Primary Actor | Purchasing assistant |
| Trigger | "Nuevo traslado" on the transfers screen, fills the dialog, "Solicitar" |

**Preconditions:** Permissions `stock_transfer.read` and `stock_transfer.create`.

**Postconditions (Success):** A transfer in `PENDIENTE` with its number and its round `OPEN` with the `SUBMIT` step by the requester; an `audit_event` `stock_transfer.create` with the number, the branches, the product and the quantity. No movement.

**Rules:** BR-INV-002, BR-INV-003, BR-INV-005, BR-INV-010, BR-NUM-002, BR-APR-005

**Prototype:** `transferAdd` L2700, the modal of `VISTAS.traspasos` L2699-2701. Deliberate differences: rows of "Prototype parity".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Nuevo traslado": origin, destination, product (kind PRODUCTO, active), quantity; the dialog shows the origin's current stock of the product; clicks "Solicitar" |
| 2 | Web | Sends `POST /api/v1/stock-transfers` with the body and an `Idempotency-Key` |
| 3 | System | Validates the body (types, limits, codes; unknown fields refused; the branches differ); checks that the branches are active branches of the company and the product an active PRODUCTO, reading them shared |
| 4 | System | In one transaction: reads the origin's balance of the product; refuses when it is below the quantity; takes the next `TRA` number for the year of today in Guatemala; inserts the transfer `PENDIENTE` with its round (`Approvals.submit`, the requester as submitter); inserts the `audit_event` `stock_transfer.create` |
| 5 | System | Answers `201` with the transfer, `Location` and `ETag` |
| 6 | Web | Closes the dialog and shows "Se solicitó el traslado." with its number |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `stock_transfer.create` |
| 2 | Web | A user without it sees no "Nuevo traslado" |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-INV-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Every field error in one answer: `REQUIRED` (`originBranchId`, `destinationBranchId`, `productId`, `quantity`), `INVALID_FORMAT` (an id that is not a UUID), `OUT_OF_RANGE` (`quantity` not above 0 or above 999 999 999 999), `UNKNOWN_FIELD` (`status`, `number` or an unknown field), `NOT_ALLOWED_VALUE` on `destinationBranchId` when it equals the origin (the prototype's "Origen y destino deben ser distintos") |
| 2 | Web | Shows each error under its field |

**E3: A reference cannot be used** (at Step 3) `VALIDATION_FAILED` (BR-INV-003, BR-INV-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An id that is not a product or a branch of the company: `REFERENCE_NOT_FOUND`; a product of kind SERVICIO (BR-INV-003): `REFERENCE_NOT_ALLOWED` on `productId`; an inactive product (BR-INV-010) or an inactive branch: `REFERENCE_INACTIVE` |

**E4: Not enough stock at the origin** (at Step 4) `INV_INSUFFICIENT_STOCK` (BR-INV-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The origin's balance (0 when the product never moved there) is below `quantity`. Answers `422` with `params.product` (the code), `params.branch` (the origin's code), `params.available`, `params.requested`; nothing is saved and no number is taken |
| 2 | Web | Shows the available quantity next to the field |

**E5: Missing, replayed or reused key** (at Step 2) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-INV-004 E4: no key `400`, the same key and body the stored `201`, another body `422`, while running `409` |

**E6: Waited too long for the number** (at Step 4) [api] `SERVICE_UNAVAILABLE` (BR-NUM-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another request holds the `TRA` counter past the lock timeout: nothing is saved, `503` with `Retry-After: 1` |

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/stock-transfers`: synchronous. **`Idempotency-Key` required** (a number is taken). Body: `originBranchId`, `destinationBranchId`, `productId`, `quantity` (thousandths, above 0 and at most 999 999 999 999).

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "originBranchId": "0193c1a0-2b00-7a10-8c01-000000000b01", "destinationBranchId": "0193c1a0-2b00-7a10-8c01-000000000b02",
  "productId": "0193c1a0-2b00-7a10-8c01-000000000p01", "quantity": 6000 }
```

**Sample Response** `201`, `Location: /api/v1/stock-transfers/{id}`, `ETag: "1"`: the transfer of UC-INV-008's shape with `number` `TRA-2026-000001`, `status` `PENDIENTE`, `value` `null`, `round` `{ "number": 1, "status": "OPEN", "submittedBy": "<the caller>" }`.

**Error codes:** `VALIDATION_FAILED` (400), `INV_INSUFFICIENT_STOCK` (422), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-009-01 | Request on screen | The purchasing assistant of the second demo company; a product with stock at two branches | "Nuevo traslado", pick origin, destination, product, quantity, "Solicitar" | The notice with the number; the row "Pendiente" | The dialog showed the origin's stock | e2e |
| TC-INV-009-02 | Request opens a round, number, audit | A product with 60 000 at the origin | The sample request | `201`, `Location`, `ETag: "1"` | Number `TRA-<year>-000001` for a new company; status `PENDIENTE`; round 1 `OPEN` with one `SUBMIT` by the caller; one `audit_event` `stock_transfer.create` with number, branches, product and quantity; no `stock_movement`; the balance unchanged | api |
| TC-INV-009-03 | Same branch, service, inactive, unknown references | A SERVICIO, an inactive product, an inactive branch | Origin equal to destination; the service; the inactive product; the inactive branch as origin and as destination; random ids; `"status": "COMPLETADO"`; `quantity` 0 | `400 VALIDATION_FAILED` for each | `NOT_ALLOWED_VALUE` on `destinationBranchId`; `REFERENCE_NOT_ALLOWED` on `productId`; `REFERENCE_INACTIVE`; `REFERENCE_NOT_FOUND`; `UNKNOWN_FIELD`; `OUT_OF_RANGE`; no number taken | api |
| TC-INV-009-04 | Insufficient stock at the origin | A product with 6 000 at the origin; another with no record there | `quantity` 6 001; the other product | `422 INV_INSUFFICIENT_STOCK` each | `params.product`, `params.branch`, `params.available` (6 000, then 0), `params.requested`; no transfer, no number taken; exactly 6 000 succeeds | api |
| TC-INV-009-05 | Idempotent replay | none | The same key and body twice; the same key with another body | The stored `201` twice, one transfer; then `422 IDEMPOTENCY_KEY_REUSED` | One number taken | api |
| TC-INV-009-06 | No permission | A user with `stock_transfer.read` only | `POST /stock-transfers` | `403 AUTH_FORBIDDEN` | `params.permission` is `stock_transfer.create` | api |
