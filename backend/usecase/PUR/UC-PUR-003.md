### UC-PUR-003: Create a purchase order as a draft

**Goal:** The purchasing assistant records an order to an active supplier, with its lines, to submit it now or later.

**Description:** Creates the order in `BORRADOR` with the next `OC` number of the order date's year (BR-NUM-002), its lines and their amounts, the total and the level. Nothing is submitted: the round opens with UC-PUR-005. The new-order page offers "Guardar borrador" (this use case) and "Guardar y enviar a revisión" (this use case, then UC-PUR-005 on the saved draft; if the submission is refused, the page opens the saved draft and says why).

**Revision 12c (slice 12c stage 2, list approved by the user 2026-12-07; BR-PUR-008, BR-INV-016):** a line's `quantity` is in its presentation and `unitPrice` per presentation, IVA included. An INVENTARIO line copies its product's `purchasePresentation` and `unitsPerPresentation` (read under the share lock the products already take), unless the body says `"inBaseUnit": true` (decision 2: `UNIDAD`, factor 1, for a remainder that is not a whole presentation); an ACTIVO_FIJO or GASTO line is `UNIDAD`/1. The stored `quantity` is the base quantity; E2 also refuses a base quantity above 1 000 000 000 thousandths (`OUT_OF_RANGE` on `lines[i].quantity` with the largest quantity of that presentation as `params.max`). The amount, the total and the level are the same expression as before (presentations × price). Web: the line of a product bought in another presentation says it under the quantity ("Caja de 24 · 48 unidades") with the switch "En unidades"; the price column reads "Precio por presentación (IVA incluido)". Tested by TC-PUR-003-10 and TC-PUR-003-11 (e2e, written, not yet run).

| Field | Value |
|---|---|
| Primary Actor | Purchasing assistant |
| Trigger | "Nueva orden" on the list; fills the header and the lines; "Guardar borrador" or "Guardar y enviar a revisión" |

**Preconditions:** Permissions `purchase_order.read` and `purchase_order.create`.

**Postconditions (Success):** An order in `BORRADOR` with its number, lines, `total`, `lineCount`, `approvalLevel` and the caller as its creator; an `audit_event` `purchase_order.create` with the number, the supplier, the branch, the total, the level and the number of lines (the lines summarised, not copied).

**Revision B3 (V270, T-BUD B3, the list approved 2026-12-14; ADR-0029, BR-PUR-026, BR-PUR-027, BR-REP-034):** the body gains `businessLineId` (optional, an active business line, BR-DIM-001) and each line `accountId`: required on a `GASTO` or `ACTIVO_FIJO` line (an `ACTIVO_FIJO` line's must be an active class's asset account, BR-AST-007; a `GASTO` line's an account BR-PAY-009 accepts, the test the invoice applies), absent on an `INVENTARIO` line. The answer carries the order's `businessLine` and each line's `account` and `cell` (UC-PUR-002). The audit event's `after` gains `businessLineId`. The cells of the draft's lines are answered before saving by UC-PUR-033.

**Rules:** BR-PUR-002, BR-PUR-006, BR-PUR-007, BR-SUP-003, BR-INV-003, BR-INV-017, BR-DIM-001, BR-NUM-002, BR-APR-005, BR-PUR-026, BR-PUR-027, BR-AST-007, BR-PAY-009, BR-REP-034

**Revision 12a-2 (designed 2026-12-03; built 2026-12-03, stage 2):** an `INVENTARIO` line's product must be available for purchase (E6, BR-INV-017).

**Prototype:** `window.bba34NewPO` L7315, `validate` L7308, `save` L7309. Deliberate differences: rows of "Prototype parity".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Nueva orden" (`/compras/ordenes/nueva`): the header (Proveedor with its info line, Fecha de la orden and Fecha requerida with today, Sucursal, Centro de costo for who may read them, Referencia de cotización, Observaciones) and one line (Tipo, Artículo or Descripción, Cantidad, Precio unitario (IVA incluido), Importe); adds lines; the summary shows the total, the level and the steps it needs, and warns when the total is above Q5,000.00 and the quote reference is empty; clicks "Guardar borrador" |
| 2 | Web | Sends `POST /api/v1/purchase-orders` with the body and an `Idempotency-Key` |
| 3 | System | Validates the body (types, limits, codes; unknown fields refused; the line rules of BR-PUR-006); checks, reading them `FOR SHARE`, that the supplier is a supplier of the company in `ACTIVO` (BR-PUR-007), the branch and the cost centre active values of the company, and each `INVENTARIO` line's product an active `PRODUCTO` (BR-INV-003, BR-PUR-006) |
| 4 | System | In one transaction: computes each amount and the total; takes the next `OC` number of the order date's year; inserts the order (`BORRADOR`) and its lines; inserts the `audit_event` |
| 5 | System | Answers `201` with the order (and its `lines`), `Location` and `ETag` |
| 6 | Web | Shows "Se guardó el borrador {número}." and opens the order's page |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `purchase_order.create` |
| 2 | Web | A user without it sees no "Nueva orden" |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-PUR-006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Every field error in one answer: `REQUIRED` (`orderDate`, `requiredDate`, `supplierId`, `branchId`, `lines`; `lines[n].kind`; `lines[n].productId` on an `INVENTARIO` line; `lines[n].description` on an `ACTIVO_FIJO` or `GASTO` line), `INVALID_FORMAT` (a date or a UUID), `TOO_LONG` (`quoteReference` over 60, `notes` over 500, a description over 200), `OUT_OF_RANGE` (`orderDate` after today with `params.max`; `requiredDate` before `orderDate` with `params.min`; `lines` empty or over 50; a `quantity` or `unitPrice` below 1 or above its limit; on `lines[n]` a line whose amount rounds to 0 or is above 1 000 000 000 000 cents), `NOT_ALLOWED_VALUE` (`kind` outside the three; `currency` other than `GTQ`; `productId` on a line that is not `INVENTARIO`), `UNKNOWN_FIELD` (`number`, `status`, `total`, `amount`, `lineNo` or an unknown field) |
| 2 | Web | Shows each error under its field and line |

**E3: A reference cannot be used** (at Step 3) `VALIDATION_FAILED` (BR-PUR-007, BR-SUP-003, BR-INV-003, BR-PUR-006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An id that is not a supplier, branch, cost centre or product of the company: `REFERENCE_NOT_FOUND`; a supplier that is not `ACTIVO` (BR-PUR-007), an inactive branch, cost centre or product: `REFERENCE_INACTIVE`; a product of kind `SERVICIO` on an `INVENTARIO` line (BR-INV-003): `REFERENCE_NOT_ALLOWED` on `lines[n].productId` |

**E4: Missing, replayed or reused key** (at Step 2) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No `Idempotency-Key` or one that is not a UUID: `400 VALIDATION_FAILED` naming the header. The same key and body answer the stored `201` again, with no second order and no number taken; another body `422 IDEMPOTENCY_KEY_REUSED`; while the first runs `409 IDEMPOTENCY_IN_PROGRESS` (`API_CONVENTIONS.md`, section 8) |

**E5: Waited too long for the number** (at Step 4) [api] `SERVICE_UNAVAILABLE` (BR-NUM-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another request holds the `OC` counter past the lock timeout: nothing is saved, `503` with `Retry-After: 1` |

**E6: A product not for purchase** (at Step 3) `INV_PRODUCT_NOT_FOR_PURCHASE` (BR-INV-017) (revision 12a-2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An `INVENTARIO` line names a product that is not available for purchase, read under the share lock the order takes on its products: `422` with `params.product` (its code) and `params.lineNo`, the first such line; nothing is saved. The form's picker offers only products for purchase (UC-INV-001's `purchasable=true`), so this answers a product turned off while the form was open. Submitting, reviewing and authorising the order check nothing more |

**E7: A line without its account** (at Step 3, after E2 and E3) `PUR_LINE_ACCOUNT_REQUIRED` (BR-PUR-026)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A `GASTO` or `ACTIVO_FIJO` line names no account: `422` with `params.lineNo` (the first such line); nothing is saved |

**E8: An account the line may not have** (at Step 3, after E2 and E3) `PUR_LINE_ACCOUNT_NOT_ALLOWED` (BR-PUR-026, BR-PAY-009, BR-AST-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An `INVENTARIO` line with an account (`params.reason` `NOT_FOR_INVENTORY`), a `GASTO` line whose account fails BR-PAY-009's test (a system role's, a subledger's, a bank's, an item's or a node's account or one in their groups: `EXPENSE_ACCOUNT`), an `ACTIVO_FIJO` line whose account is no active class's asset account (`ASSET_ACCOUNT`): `422` with `params.lineNo` and `params.reason`; an account or business line that does not exist or is inactive is E3's `REFERENCE_NOT_FOUND` or `REFERENCE_INACTIVE` on `lines[n].accountId` or `businessLineId` |

#### Alternative Flows

**A1: Save and submit** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Guardar y enviar a revisión" |
| 2 | Web | After the `201`, sends UC-PUR-005 with the new `ETag`; on success shows "Se envió la orden {número} a revisión."; on a refusal (for instance `PUR_QUOTE_REFERENCE_REQUIRED`) opens the saved draft with the reason |

**A2: Kind changed on a line** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Changing a line's kind clears its product and description (as the prototype) |

**A3: The budget hint** (at Step 1) (BR-REP-034, ADR-0029; web, B3 stage 4): with `budget_availability.read` or `budget.read`, the web asks UC-PUR-033 for the cells of the draft's lines and UC-REP-040 for each cell with an account, with the order's date month and the line's base (IVA credited out); beside the line it shows "Disponible Q…" and the state, and a notice when the line would leave the cell below zero or at or above the year's threshold. Saving, submitting and approving go on exactly as without it: nothing is stored on the order and nothing is refused because of a budget (R-24). For an order already invoiced in part the server takes the invoiced base off the amount (UC-REP-040 A6).

#### API Endpoint

`POST /api/v1/purchase-orders`: synchronous. **`Idempotency-Key` required** (a number is taken). Body: the draft's body (above).

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "orderDate": "2026-11-23", "requiredDate": "2026-11-30",
  "supplierId": "0193c1a0-2b00-7a10-8c01-000000000s01", "branchId": "0193c1a0-2b00-7a10-8c01-000000000b01",
  "quoteReference": "COT-4587 / 2026", "notes": "Entrega en bodega central.",
  "lines": [ { "kind": "INVENTARIO", "productId": "0193c1a0-2b00-7a10-8c01-000000000p01", "quantity": 12000, "unitPrice": 45000 },
             { "kind": "GASTO", "description": "Servicio de fumigación de bodega", "quantity": 1000, "unitPrice": 150000 } ] }
```

**Sample Response** `201`, `Location: /api/v1/purchase-orders/{id}`, `ETag: "1"`: the order with `number` `OC-2026-000001`, `status` `BORRADOR`, `currency` `GTQ`, `total` 690000, `lineCount` 2, `approvalLevel` 2, `creator` the caller, `round` `null`, and its `lines` with `amount` 540000 and 150000.

**Error codes:** `VALIDATION_FAILED` (400), `INV_PRODUCT_NOT_FOR_PURCHASE` (422, revision 12a-2, built), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401)., `PUR_LINE_ACCOUNT_REQUIRED` (422), `PUR_LINE_ACCOUNT_NOT_ALLOWED` (422)

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PUR-003-01 | New order page with lines | The purchasing assistant of the first demo company; a seeded active supplier, branch and products | "Nueva orden"; pick the supplier, the branch; an Inventario line with a product, quantity and price; "Agregar línea", a Gasto line with a description; "Guardar borrador" | The notice with the number; the order's page "Borrador" with both lines | The summary showed the total, "Nivel 2" and the quote warning while the reference was empty; changing a line's kind cleared it | e2e |
| TC-PUR-003-02 | Created, amounts and level | none | The sample request | `201`, `Location`, `ETag: "1"` | Number `OC-<year>-000001` for a new company; `BORRADOR`; amounts 540000 and 150000; `total` 690000; `approvalLevel` 2; `round` `null`; no `approval_round` row | api |
| TC-PUR-003-03 | Rounding and level limits | none | A line of 1 500 thousandths at 333 cents; a line of 1 thousandth at 1 cent; totals of exactly 500 000, 500 001, 2 500 000 and 2 500 001 cents | `201` with amount 500 (half up); `400` with `OUT_OF_RANGE` on `lines[0]` (amount 0); `201` four times | Levels 1, 2, 2 and 3 | api |
| TC-PUR-003-04 | Audit event | none | Create an order | `201` | One `audit_event` `purchase_order.create` with `number`, `supplier`, `branch`, `total`, `approvalLevel`, `lineCount` in `after`; no line array | api |
| TC-PUR-003-05 | Invalid body | none | No lines; 51 lines; an `INVENTARIO` line without product; a `GASTO` line with a product and no description; `quantity` 0; `unitPrice` 1 000 000 000 001; `orderDate` 1999-12-31 (`OUT_OF_RANGE` with `min` 2000-01-01); a line of 1 000 000 000 thousandths at 1 000 000 000 000 cents; `requiredDate` before `orderDate`; `orderDate` tomorrow; `currency` `USD`; `"status": "APROBADA"`; `quoteReference` of 61 characters | `400 VALIDATION_FAILED` for each | The field codes of E2 on the paths named there; no number taken | api |
| TC-PUR-003-06 | References | A supplier `PENDIENTE_VALIDACION`, one `INACTIVO`; an inactive branch, cost centre and product; a `SERVICIO`; random ids | Each in turn | `400 VALIDATION_FAILED` | `REFERENCE_INACTIVE` on `supplierId` (both), `branchId`, `costCenterId`, `lines[0].productId`; `REFERENCE_NOT_ALLOWED` for the service; `REFERENCE_NOT_FOUND` for the random ids | api |
| TC-PUR-003-07 | Idempotent replay | none | The same key and body twice; the same key with another body; no key | The stored `201` twice, one order; `422 IDEMPOTENCY_KEY_REUSED`; `400 VALIDATION_FAILED` naming `Idempotency-Key` | One number taken | api |
| TC-PUR-003-08 | No permission and tenant isolation | The reviewer (no `purchase_order.create`); a supplier of tenant A | `POST` as the reviewer; as a user of B naming A's supplier | `403 AUTH_FORBIDDEN` with `purchase_order.create`; `400` with `REFERENCE_NOT_FOUND` on `supplierId` | Nothing saved in either tenant | api |
| TC-PUR-003-09 | A product not for purchase (revision 12a-2, stage 2; E6) | A good not for purchase; a good for purchase | An order with the second on line 1 and the first on line 2; then with the second only | `422 INV_PRODUCT_NOT_FOR_PURCHASE` with `params.product` and `params.lineNo` 2; `201` | Nothing saved on the refusal; an order approved before the flag was turned off still submits, reviews and authorises (TC-PAY-003-38 refuses its invoice) | api |
| TC-PUR-003-10 | The line copies the card's presentation (slice 12c stage 2; BR-PUR-008) | A good in `CAJA` of 24; a good in `UNIDAD` | A draft with 2 `CAJA` of the first at Q240.00, one of 5 of the first `inBaseUnit`, 10 of the second, a GASTO line; then the card changed to `PAQUETE` of 6 and the draft read again; a line of 50 000 boxes | `201`: `presentation` `CAJA`, `factor` 24, `quantity` 2000, `baseQuantity` 48000, `amount` 48000; `UNIDAD`/1 with 5000; `UNIDAD`/1 twice; the total the sum of presentations × price; the read keeps `CAJA`/24; `400 OUT_OF_RANGE` on `lines[0].quantity` with `max` 41666666 | Stored `quantity` in base units | api |
| TC-PUR-003-11 | A line in boxes on screen (slice 12c stage 2; BR-PUR-008) | A new good of the first demo company in `CAJA` of 24, created by the administrator | "Nueva orden", the product, quantity 2, "En unidades" on and off, price 240, "Guardar borrador" | The hint "Caja de 24 · 48 unidades", then "En unidades sueltas."; amount 480.00; the order's line "2 Caja de 24 · 48 unidad" and total Q 480.00 | The draft left rejected or cancelled (`finish`) | e2e |
| TC-PUR-003-12 | An asset line in whole units (revision 19a stage 2, BR-AST-007) | none | An `ACTIVO_FIJO` line of 2.5 units; of 101 units; of 3 units | `400` `NOT_ALLOWED_VALUE` on `lines[0].quantity`; `400` `OUT_OF_RANGE` on it; `201` | The same check on a change (UC-PUR-004) and a revision (UC-PUR-011) shares the code | api |
| TC-PUR-003-13 | The business line and the lines' accounts are saved and answered (B3; BR-PUR-026, BR-PUR-027) | An active business line and cost centre | The body of TC-PUR-002-06 | `201`; the answer carries the business line and each line's account and cell; the audit event names `businessLineId` | See TC-PUR-002-06 | api |
| TC-PUR-003-14 | Refused accounts and business lines (B3; E3, E7, E8) | An asset class; another company's account; an inactive business line | A `GASTO` line with no account; an `INVENTARIO` line with one; a `GASTO` line on a group account; an `ACTIVO_FIJO` line on an expense account; an account that does not exist or is another company's; an inactive and an unknown business line | `422` `PUR_LINE_ACCOUNT_REQUIRED` with `lineNo`; `422` `PUR_LINE_ACCOUNT_NOT_ALLOWED` with `lineNo` and `reason` `NOT_FOR_INVENTORY`, `EXPENSE_ACCOUNT`, `ASSET_ACCOUNT`; `400` `VALIDATION_FAILED` with `lines[0].accountId` or `businessLineId` `REFERENCE_NOT_FOUND` or `REFERENCE_INACTIVE`; an asset account and an expense account are accepted | No number is taken | api |
| TC-PUR-003-15 | The business line and a `GASTO` line's account on screen (B3; A3, BR-PUR-026, BR-PUR-027) | An administrator, who reads the dimensions | A new order with the business line `01` and a `GASTO` line; save with no account, then with "Papelería y útiles" | The draft is not saved without the account; once saved the order page names the business line and, under the line, its cell | `order-data`, `line-cell` | e2e |
