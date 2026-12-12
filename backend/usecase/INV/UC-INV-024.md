### UC-INV-024: Set or remove a product's price at a branch

**Goal:** The price manager gives a product its own price at a branch, changes it, or returns the branch to the list.

**Description:** Sets the product's price at the branch, which replaces its tiers there (BR-INV-024), or removes it (`unitPrice` `null`). A reason is required. A good's price whose store-segment price falls below the branch's average cost is refused until confirmed (BR-INV-026). Each change writes one history row with the average cost then (BR-INV-025). Slice 12d (backend built 2026-12-07, stage 1). **Revised by T-PRICE stage 1 (2026-12-08, N-3a, R-13 c, 4-K c):** the price may be asked as a margin on the branch's average cost or on the last net purchase instead of typed (`method` `MARGIN`); the server computes it (BR-INV-040), checks it like a typed one and records the method, the margin, the source and the cost on the history row.

| Field | Value |
|---|---|
| Primary Actor | Price manager |
| Trigger | "Fijar precio" on a row of the branch's price list, a price and a reason, "Guardar" |

**Preconditions:** Permission `sale_price.update`.

**Postconditions (Success):** The branch's price set, changed or removed; one `product_price_change` row (with its `method` and, for a margin, `margin_bp`, `cost_source`, `cost_basis`); an `audit_event` `product.branch_price_update` (INFO) with the product's code, the branch's code, the price before and after, the reason, `belowCost` and the method, margin, source and cost.

**Rules:** BR-INV-024, BR-INV-025, BR-INV-026, BR-INV-028, BR-INV-040, BR-APR-005

**Prototype:** V136 `PRICE67` L15370-15373 ("Fijar precio", the reason, the below-cost confirmation); V231 `targetPrice` L24411-24416 (the margin's price). Deliberate differences: "Fijación de precios" in "Prototype parity".

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Fijar precio", types the price and the reason, "Guardar" |
| 2 | Web | Sends `PUT /api/v1/products/{id}/branch-prices/{branchId}` with the `If-Match` of the row's version it shows (`"0"` when the branch has no price) |
| 3 | System | Checks `sale_price.update`; validates the body |
| 4 | System | In one transaction: locks the product `FOR NO KEY UPDATE`, reads the branch (shared); for a margin, takes the cost of the source asked (the branch's average cost, or the last net purchase through `inventory.api.LastPurchases`) and computes the price (BR-INV-040); locks the branch's price row and checks its version; for a good with stock at the branch, compares the store-segment price net of IVA with the average cost (BR-INV-026) |
| 5 | System | Inserts the history row, then inserts, updates (version + 1) or deletes the price; writes the audit event |
| 6 | System | Answers `200` with the branch's price, its version (`ETag`) and `belowCost` (`null` without `stock_cost.read`: a service's price, E6) |
| 7 | Web | Shows the new price on the row; the notice "Precio actualizado." |

#### Error Flows

**E1: Not found** (at Step 4) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another company's product or branch, a random id, not a UUID: `404` |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-INV-024)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Every field error in one answer: `REQUIRED` (`unitPrice` absent, `reason`), `OUT_OF_RANGE` (`unitPrice` below 1 or above 99 999 999 999), `TOO_SHORT` or `TOO_LONG` (`reason` outside 5 to 200 after trimming), `INVALID_FORMAT` (a line break in the reason; a `method` other than `TYPED` or `MARGIN`), `UNKNOWN_FIELD` |
| 2 | System | With `method` `MARGIN` (BR-INV-040): `REQUIRED` (`marginBp`, `costSource`), `OUT_OF_RANGE` (`marginBp` outside 0 to 9 999), `INVALID_FORMAT` (a `costSource` other than `AVERAGE` or `LAST_PURCHASE`), `NOT_ALLOWED_VALUE` on `unitPrice` when sent; a typed price (no `method`, or `TYPED`) with `marginBp` or `costSource`: `NOT_ALLOWED_VALUE` on each. A margin whose price would pass 99 999 999 999: `OUT_OF_RANGE` on `marginBp`, at Step 4 |

**E3: Stale version** (at Step 4) `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A version other than the row's (0 when none): `412` with `params.current`; no `If-Match`: `428` |

**E4: Inactive branch** (at Step 4) `VALIDATION_FAILED` (BR-INV-024)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Setting a price at an inactive branch: `400` with `REFERENCE_INACTIVE` on `branchId`; removing one there is allowed |

**E5: Below the average cost** (at Step 4) `INV_PRICE_BELOW_COST` (BR-INV-026)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The store-segment price net of IVA is below the branch's average cost and `confirmBelowCost` is not true: `409` with `params.branches` `[{branch, unitPrice, averageCost, netPrice}]`; nothing saved. Only a holder of `stock_cost.read` sets a good's price (E6), so the refusal shows nothing they may not see (the security review of 2026-12-07: it tells how a price compares with the cost) |
| 2 | Web | Asks "El precio de tienda queda por debajo del costo promedio. ¿Guardar de todos modos?"; "Guardar" sends again with `confirmBelowCost: true` |

**E6: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005, BR-INV-026)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `sale_price.update`. A good's price (`PRODUCTO`) needs `stock_cost.read` as well, since it is checked against the cost (E5; BR-INV-026, user decision 2026-12-07): without it, `403` with `params.permission` = `stock_cost.read`, asked once the product is found (an unknown product stays E1), before anything else; a service's typed price needs `sale_price.update` alone, but a margin, taken on a cost, needs `stock_cost.read` for a service too (BR-INV-040) |
| 2 | Web | Without `stock_cost.read`, "Fijar precio" and "Precios por volumen" are not offered on a good's row of "Listas de precios"; a service's row keeps them |

**E7: No cost for the margin** (at Step 4) `INV_MARGIN_COST_MISSING` (BR-INV-040)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `AVERAGE` with no stock at the branch, `LAST_PURCHASE` for a good never bought (or whose purchases are all voided), or a service: `422` with `params.productId` and `params.costSource`; nothing saved |
| 2 | Web | "No hay costo para calcular el margen: el artículo no tiene existencia en la sucursal" (or "no tiene compras"), the dialog kept open |

#### Alternative Flows

**A1: Nothing changes** (at Step 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The same price, or a removal where there is none: `200` with the row as it is, no history row, no audit event; a margin that gives the price already set likewise |

**A2: A service, no stock** (at Step 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A SERVICIO, or a good without stock at the branch, is not checked (BR-INV-026); its history row has no average cost |

#### API Endpoint

`PUT /api/v1/products/{id}/branch-prices/{branchId}`: synchronous. **`If-Match` required**: the branch price's version, `"0"` when the branch has none. `Idempotency-Key` not used (guarded by the version). Body: `method` (`TYPED`, the default, or `MARGIN`); for `TYPED` `unitPrice` (cents with IVA, 1 to 99 999 999 999, or `null` to remove); for `MARGIN` `marginBp` (0 to 9 999) and `costSource` (`AVERAGE`, `LAST_PURCHASE`) instead; `reason` (5 to 200, one line), `confirmBelowCost` (default false).

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "0"`

```json
{ "unitPrice": 1150, "reason": "Precio de la zona", "confirmBelowCost": false }
```

**Sample Request** (a margin) `If-Match: "1"`

```json
{ "method": "MARGIN", "marginBp": 2500, "costSource": "AVERAGE", "reason": "Margen de la zona" }
```

**Sample Response** `200`, `ETag: "1"`

```json
{ "productId": "…", "branch": { "id": "…", "code": "0101", "name": "Central" }, "unitPrice": 1150, "version": 1, "belowCost": false }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `VALIDATION_FAILED` (400), `INV_PRICE_BELOW_COST` (409), `VERSION_CONFLICT` (412), `INV_MARGIN_COST_MISSING` (422), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-024-01 | Set, change, remove; history, audit, the product page | A product at 1 000 | 1 100 at `"0"`; 1 150 at `"1"`; `null` at `"2"` | `200` with `ETag` 1, 2, then 0 | The product's `branchPrices` shows 1 150 at 0101 and then nothing; three history rows newest first with before and after; the audit event with the reason and the branch | api |
| TC-INV-024-02 | Below the cost, confirmed; a good's price only with `stock_cost.read` | A good with stock at 10.00 a unit | 1 120 (associate 950 net); with `confirmBelowCost`; then 1 110 by a user with `sale_price.update` and without `stock_cost.read`; that user on a service at 0.01; a branch without stock | `409 INV_PRICE_BELOW_COST` with the branch, cost 1 000 and net 950; `200` `belowCost` true; `403 AUTH_FORBIDDEN` `permission` `stock_cost.read` (user decision 2026-12-07); `200` `belowCost` `null`; `200` | The history row marked below cost with the cost; a reader without `stock_cost.read` sees neither the cost nor the mark | api |
| TC-INV-024-03 | Faults | A price at version 1; an inactive branch; company B | `"0"`; no `If-Match`; a price of 0, a reason of 2, an unknown field; no `unitPrice`; the inactive branch; a random branch and product; a user with `product.update` only; B's admin | `412` with `current` 1; `428`; `400` on the three fields; `400 REQUIRED`; `400 REFERENCE_INACTIVE`; `404` twice; `403`; `404` | | api |
| TC-INV-024-04 | Nothing changes | A price of 1 100 | 1 100 again; a removal at a branch with none | `200` with the same version each | One history row and one audit event in all | api |
| TC-INV-024-05 | Set a price on screen (stage 4) | The administrator of the second demo company | "Fijar precio", a price and a reason | The row shows the price, the source "Sucursal" | | e2e |
| TC-INV-024-06 | A margin on the average cost (T-PRICE) | A good with stock at 8.00 | 25 % on `AVERAGE`; then 0 % | `200` 11.95 (ceil(800 × 11 200 / 7 500)), `ETag` 1; `409 INV_PRICE_BELOW_COST` at 8.96 | The history row `MARGIN`, 2 500, `AVERAGE`, 800; the earlier row `TYPED`; a reader without `stock_cost.read` sees the method and source but no margin nor cost; the audit event carries the method and margin | api |
| TC-INV-024-07 | A margin's faults (T-PRICE) | A good without stock; a service | `AVERAGE` on each; `MARGIN` with `unitPrice`, 10 000 and no source; a typed price with `marginBp`; `method` `OTRO`; a margin on the service by a user without `stock_cost.read` | `422 INV_MARGIN_COST_MISSING` twice; `400` on `unitPrice` (`NOT_ALLOWED_VALUE`), `marginBp` (`OUT_OF_RANGE`), `costSource` (`REQUIRED`); `400` on `marginBp`; `400`; `403` `stock_cost.read` | | api |
| TC-INV-024-09 | The method's shape is checked by the database (T-PRICE) | A product | As the application, history rows: `MARGIN` with none of the three, without a source, a cost of 0, a margin of 10 000; `TYPED` with a margin; no method with a source; a method `OTRO` | Each refused by `product_price_change_method_ck` (or its value check) | | api |
| TC-INV-024-08 | A margin on the last net purchase (T-PRICE; in `purchasing`) | A good bought at 10.00 and later at 20.00 net; a good never bought | 20 % on `LAST_PURCHASE`; the same on the other | `200` 28.00; `422 INV_MARGIN_COST_MISSING` `LAST_PURCHASE` | The history row's cost 2 000 and the average 1 500 then | api |
