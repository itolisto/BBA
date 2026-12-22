### UC-INV-009: Request a stock transfer

**Goal:** The purchasing assistant asks for stock of one or more products to move from one branch to another.

**Description:** Creates the transfer in `PENDIENTE` with the next `TRA` number and opens its approval round with the requester as submitter. The request checks the origin's current stock; the stock does not move and is not reserved until the transfer is authorised (UC-INV-010), which checks again (BR-INV-002). A transfer has 1 to 100 lines, each a product once (revision UX-31). A service cannot be transferred (BR-INV-003) and an inactive product cannot (BR-INV-010).

| Field | Value |
|---|---|
| Primary Actor | Purchasing assistant |
| Trigger | "Nuevo traslado" on the transfers screen, fills the dialog, "Solicitar" |

**Preconditions:** Permissions `stock_transfer.read` and `stock_transfer.create`.

**Postconditions (Success):** A transfer in `PENDIENTE` with its number and its round `OPEN` with the `SUBMIT` step by the requester; an `audit_event` `stock_transfer.create` with the number, the branches, the product and the quantity. No movement.

**Rules:** BR-INV-002, BR-INV-003, BR-INV-005, BR-INV-010, BR-INV-043, BR-NUM-002, BR-APR-005

**Revision UX-31 (designed 2026-12-21; the user's decision UX-31, "several lines"; BR-INV-043; built 2026-12-21, backend and web (the form is a page, `/inventario/traslados/nuevo`, that replaces the dialog); provisional on the limit of 100 lines and the all-or-nothing checks, Claude's recommendation, user pre-authorised 2026-12-21):** the body carries `lines`, 1 to 100 of `{ productId, quantity }`, instead of one `productId` and `quantity`; a product appears once. Everything the request checks for the one product it checks for each line, in line order; the first short line refuses the whole request (nothing is saved, no number is taken). The number, the round, the single audit event and the idempotency are unchanged; the audit event holds the lines. The dialog "Nuevo traslado" becomes a form with the branches above and an editable table of lines under them (product, the origin's stock, quantity, "Agregar línea", a remove button), "Producto" marked required (the review's INVENTORY-14), each line showing "Existencia en origen: N" once both a branch and a product are chosen. The old body (`productId` and `quantity` at the top) is refused with `UNKNOWN_FIELD`; the web is the only client.

**Prototype:** `transferAdd` L2700, the modal of `VISTAS.traspasos` L2699-2701. Deliberate differences: rows of "Prototype parity".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Nuevo traslado": origin, destination, and the lines (product of kind PRODUCTO and active, quantity; the form shows the origin's current stock of each product); clicks "Solicitar" |
| 2 | Web | Sends `POST /api/v1/stock-transfers` with the body and an `Idempotency-Key` |
| 3 | System | Validates the body (types, limits, codes; unknown fields refused; the branches differ; 1 to 100 lines, a product once); checks that the branches are active branches of the company and every line's product an active PRODUCTO, reading them shared |
| 4 | System | In one transaction: reads the origin's balance of each line's product; refuses when one is below its quantity; takes the next `TRA` number for the year of today in Guatemala; inserts the transfer `PENDIENTE` and its lines with its round (`Approvals.submit`, the requester as submitter); inserts the `audit_event` `stock_transfer.create` |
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
| 1 | System | Every field error in one answer: `REQUIRED` (`originBranchId`, `destinationBranchId`, `lines`, and each line's `productId` and `quantity`, as `lines[2].quantity`), `INVALID_FORMAT` (an id that is not a UUID), `OUT_OF_RANGE` (a line's `quantity` not above 0 or above 999 999 999 999; `lines` empty or above 100), `NOT_UNIQUE` on `lines[n].productId` for a product that appears twice, `UNKNOWN_FIELD` (`status`, `number`, a top-level `productId` or `quantity`, or an unknown field), `NOT_ALLOWED_VALUE` on `destinationBranchId` when it equals the origin (the prototype's "Origen y destino deben ser distintos") |
| 2 | Web | Shows each error under its field |

**E3: A reference cannot be used** (at Step 3) `VALIDATION_FAILED` (BR-INV-003, BR-INV-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An id that is not a product or a branch of the company: `REFERENCE_NOT_FOUND`; a product of kind SERVICIO (BR-INV-003): `REFERENCE_NOT_ALLOWED` on `lines[n].productId`; an inactive product (BR-INV-010) or an inactive branch: `REFERENCE_INACTIVE` |

**E4: Not enough stock at the origin** (at Step 4) `INV_INSUFFICIENT_STOCK` (BR-INV-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The origin's balance of some line's product (0 when it never moved there) is below that line's `quantity`; the first such line in line order decides, and the product (once per transfer) names it. Answers `422` with `params.product` (the code), `params.branch` (the origin's code), `params.available`, `params.requested`; nothing is saved and no number is taken |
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

`POST /api/v1/stock-transfers`: synchronous. **`Idempotency-Key` required** (a number is taken). Body: `originBranchId`, `destinationBranchId`, `lines` (1 to 100 of `{ productId, quantity }`, a product once; `quantity` in thousandths, above 0 and at most 999 999 999 999).

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "originBranchId": "0193c1a0-2b00-7a10-8c01-000000000b01", "destinationBranchId": "0193c1a0-2b00-7a10-8c01-000000000b02",
  "lines": [ { "productId": "0193c1a0-2b00-7a10-8c01-000000000p01", "quantity": 6000 },
             { "productId": "0193c1a0-2b00-7a10-8c01-000000000p02", "quantity": 2500 } ] }
```

**Sample Response** `201`, `Location: /api/v1/stock-transfers/{id}`, `ETag: "1"`: the transfer of UC-INV-008's shape with `number` `TRA-2026-000001`, `status` `PENDIENTE`, `lineCount` 2, `value` `null`, `round` `{ "number": 1, "status": "OPEN", "submittedBy": "<the caller>" }`.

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
| TC-INV-009-07 | Several lines (revision UX-31) | Two products with stock at the origin | The sample request | `201` | One number; two lines kept in order; one `audit_event` `stock_transfer.create` holding both; no movement; the response `lineCount` 2 | api (designed UX-31, not built) |
| TC-INV-009-08 | The lines' limits (revision UX-31) | none | `lines` empty; 101 lines; a product twice; a top-level `productId`; a line with `quantity` 0 and a service in another | `400 VALIDATION_FAILED` each | `OUT_OF_RANGE` on `lines`; `NOT_UNIQUE` on `lines[1].productId`; `UNKNOWN_FIELD`; `OUT_OF_RANGE` on `lines[0].quantity`; `REFERENCE_NOT_ALLOWED` on `lines[1].productId`; no number taken | api (designed UX-31, not built) |
| TC-INV-009-09 | One short line refuses all (revision UX-31) | Two products, the second with 2 000 at the origin | Lines of 6 000 and 2 500 | `422 INV_INSUFFICIENT_STOCK` | `params.product` the second; `params.available` 2 000, `params.requested` 2 500; no transfer, no number | api (designed UX-31, not built) |
| TC-INV-009-10 | The form with lines on screen (revision UX-31) | The purchasing assistant; two products with stock | "Nuevo traslado", two lines, "Solicitar" | The notice with the number; the row shows two products | "Existencia en origen" per line; "Producto" marked required | e2e |
| TC-INV-009-11 | A product twice is a coded refusal, never a 500 (revision UX-31) | Two products with stock | A request naming the first product on two lines; the owner inserts a second line with a taken key | `400 VALIDATION_FAILED` with `NOT_UNIQUE` on `lines[1].productId`; `23505` for the owner's insert | No transfer, no number consumed; the table's unique keys are the second line of defence | api (built 2026-12-22) |
