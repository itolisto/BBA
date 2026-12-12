### UC-INV-025: Change a product's base and tier prices

**Goal:** The price manager changes a product's list of prices for every branch that has no price of its own.

**Description:** Replaces the product's tiers as a whole (BR-INV-006), with a reason. For a good, the lowest tier's store-segment price net of IVA is compared with the average cost at each branch where the product has stock and no branch price (BR-INV-026). Writes one history row with no branch (BR-INV-025) and raises the product's version. Since slice 12d this is the only change of the tiers (UC-INV-005 no longer takes them). Slice 12d (backend built 2026-12-07, stage 1). **Revised by T-PRICE stage 1 (2026-12-08):** the base price may be asked as a margin on a cost (BR-INV-040): on the average over the branches where the good has stock and no price of its own (BR-INV-026's set), or on the last net purchase; the margin's price replaces the tier from 0 and the tiers above it stay.

| Field | Value |
|---|---|
| Primary Actor | Price manager |
| Trigger | "Precios por volumen" on a product of the price list, the tiers and a reason, "Guardar" |

**Preconditions:** Permission `sale_price.update`.

**Postconditions (Success):** The tiers replaced, the product's `version` + 1; one `product_price_change` row with no branch; an `audit_event` `product.price_tiers_update` (INFO) with the code, the tiers before and after, the reason, `belowCost` and the branches below cost with their average cost.

**Rules:** BR-INV-006, BR-INV-024, BR-INV-025, BR-INV-026, BR-INV-028, BR-INV-040, BR-APR-005

**Prototype:** none: V136 sets the volume prices in its item master and records no history. Deliberate differences: "Fijación de precios" in "Prototype parity".

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Edits the tiers, types the reason, "Guardar" |
| 2 | Web | Sends `PUT /api/v1/products/{id}/price-tiers` with the product's `If-Match` |
| 3 | System | Checks `sale_price.update`; validates the body (UC-INV-004's tier checks) |
| 4 | System | In one transaction: locks the product `FOR NO KEY UPDATE` and checks its version; for a good, checks the lowest tier at each branch with stock and no branch price (BR-INV-026) |
| 5 | System | Inserts the history row; raises the product's version; replaces the tiers; writes the audit event |
| 6 | System | Answers `200` with the product (UC-INV-002's shape) and its `ETag` |

#### Error Flows

**E1: Not found** (at Step 4) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another company's product, a random id, not a UUID: `404` |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-INV-006, BR-INV-024)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `REQUIRED` (`priceTiers`, `reason`), `NOT_ALLOWED_VALUE` (no tier from 0, two tiers from one quantity), `OUT_OF_RANGE` (a quantity or a price outside the limits, more than 10 tiers), `TOO_SHORT`, `TOO_LONG`, `UNKNOWN_FIELD` |
| 2 | System | With `method` `MARGIN`: as UC-INV-024 E2, `priceTiers` taking the place of `unitPrice` (`NOT_ALLOWED_VALUE` when sent) |

**E3: Stale version** (at Step 4) `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; no `If-Match`: `428` |

**E4: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005, BR-INV-026)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `sale_price.update`; for a good's tiers, without `stock_cost.read`, `403` with `params.permission` = `stock_cost.read`, as UC-INV-024 E6 (BR-INV-026, user decision 2026-12-07) |

**E5: Below the average cost** (at Step 4) `INV_PRICE_BELOW_COST` (BR-INV-026)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | At one branch or more, without `confirmBelowCost`: `409` with `params.branches` (each branch, the lowest tier, its cost and net price), by branch code; nothing saved. Only a holder of `stock_cost.read` sets a good's tiers (E4) |

**E6: No cost for the margin** (at Step 4) `INV_MARGIN_COST_MISSING` (BR-INV-040)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `AVERAGE` with no stock at any branch without its own price, `LAST_PURCHASE` for a good never bought, or a service: `422` with `params.productId` and `params.costSource`; nothing saved |

#### Alternative Flows

**A1: Nothing changes** (at Step 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The same tiers (in any order): `200` with the product as it is, the same version, no history row, no audit event |

#### API Endpoint

`PUT /api/v1/products/{id}/price-tiers`: synchronous. **`If-Match` required** (the product's version). Body: `method` (`TYPED`, the default, or `MARGIN`); for `TYPED` `priceTiers` [{`fromQuantity`, `unitPrice`}]; for `MARGIN` `marginBp` and `costSource` instead; `reason` (5 to 200, one line), `confirmBelowCost` (default false).

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "4"`

```json
{ "priceTiers": [ { "fromQuantity": 0, "unitPrice": 1050 }, { "fromQuantity": 12000, "unitPrice": 900 } ], "reason": "Lista de enero" }
```

**Sample Response** `200`, `ETag: "5"`: the product.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `VALIDATION_FAILED` (400), `INV_PRICE_BELOW_COST` (409), `VERSION_CONFLICT` (412), `INV_MARGIN_COST_MISSING` (422), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-025-01 | Change the tiers; history, audit; nothing changes | A product at 1 000, version 1 | Two tiers out of order with a reason; the same tiers again | `200`, `ETag` 2, base 1 050, tiers ascending; then `200` `ETag` 2 | The history rows (no branch) newest first: the change, then the creation's with no reason; one audit event | api |
| TC-INV-025-02 | Below the cost at a branch without its own price | A good with stock at two branches at 10.00, the second with a price of its own | A lowest tier of 1 120; with `confirmBelowCost`; then a lowest tier of 1 110 by a user with `sale_price.update` and without `stock_cost.read`; that user on a service's tiers | `409` naming only the first branch; `200`; `403 AUTH_FORBIDDEN` `permission` `stock_cost.read` (user decision 2026-12-07); `200` | The history row below cost; the audit event names the branch | api |
| TC-INV-025-03 | Faults | A product at version 1 | No tier from 0; no reason; `"7"`; a user with `product.update` only; a random id | `400 NOT_ALLOWED_VALUE`; `400` on `reason`; `412`; `403`; `404` | | api |
| TC-INV-025-04 | The database's guard | A product | As the owner: a tier changed with no history row; a branch price inserted with none; the history updated or deleted | Each refused | The tier unchanged | api |
| TC-INV-025-05 | Change the tiers on screen (stage 4) | The administrator of the second demo company | "Precios por volumen", a second tier and a reason | The product's page shows the tiers | | e2e |
| TC-INV-025-06 | The base from a margin keeps the tiers above (T-PRICE) | Tiers 20.00 and 18.00 from 10; stock at 8.00 at one branch and at 50.00 at another with its own price | 20 % on `AVERAGE`; then `MARGIN` with `priceTiers` | `200` with tiers 11.20 and 18.00; `400` | The history row `MARGIN` with cost 800 (the branch with its own price left out) | api |
