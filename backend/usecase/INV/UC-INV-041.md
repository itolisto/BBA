### UC-INV-041: Preview a price batch

**Goal:** The price manager sees, before publishing, what a set of new prices does to each product's margin and light.

**Description:** For one list (the base prices, or one branch) and up to 500 products, picked by ids or by a catalogue node and a search, the server computes each product's proposed price, by one method for the whole batch: typed prices (each line's own, or its current price when none is typed yet) or one margin on one cost source (BR-INV-040). It answers per line the current and the proposed price, the cost the margin is taken on (and the average cost), the proposed price's net of IVA, the gain per unit and the margin over the average cost, the light (BR-INV-027), the below-cost mark (BR-INV-026), and the version the publish must carry (the branch price's for a branch, the product's for the base). A line whose cost is missing for a margin is answered with its problem, not refused. Nothing is written. V231's "Modificar precios" matrix (L24652ff.), without its Excel load (N-3b). T-PRICE stage 2.

| Field | Value |
|---|---|
| Primary Actor | Price manager |
| Trigger | "Modificar precios": the list, the products, the method, "Ver propuesta" |

**Preconditions:** Permissions `sale_price.update` and `stock_cost.read` (the preview shows costs).

**Postconditions (Success):** None (nothing written, no audit event).

**Rules:** BR-INV-040, BR-INV-026, BR-INV-027, BR-INV-028, BR-APR-005

**Prototype:** V231 "Modificar precios" (L24398, L24611ff.: `evaluate`, `targetPrice` L24411-24414).

**Counts:** none: at most 500 lines.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Picks the list (base or a branch), the products (a class, family or subfamily and a search, or the products ticked), the method and, for a margin, the margin and the cost source; "Ver propuesta" |
| 2 | Web | Sends `POST /api/v1/price-batches/preview` |
| 3 | System | Checks both permissions; validates the body; reads the branch (any state), the products (active and for sale, by ids or under the node and matching the search, in code order, at most 500) |
| 4 | System | Per product: the current price of the list, the proposed price (typed, or BR-INV-040 on the chosen cost), the average cost (the branch's, or for the base the average over the branches it applies to with stock), the last net purchase (BR-INV-028), the net, gain, margin, light and below-cost mark of the proposed price, and the version |
| 5 | System | Answers `200` with the lines in product code order and the totals (lines, below cost, with a problem) |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `sale_price.update` or `stock_cost.read` |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-INV-040)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Every field error in one answer: `REQUIRED` (`method`; `marginBp` and `costSource` for `MARGIN`; a selection: `productIds`, `nodeId` or `q`), `NOT_ALLOWED_VALUE` (`marginBp`, `costSource` with `TYPED`; `prices` with `MARGIN`; `productIds` with `nodeId` or `q`; a product twice), `OUT_OF_RANGE` (`marginBp` outside 0 to 9 999; a typed price outside 1 to 99 999 999 999), `TOO_LONG` (`productIds` or `prices` above 500), `INVALID_FORMAT`, `UNKNOWN_FIELD` |

**E3: Too many products** (at Step 3) `VALIDATION_FAILED` (BR-INV-040)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A node and search that pick more than 500 products: `400` with `TOO_LONG` on `nodeId` and `params.max` 500 |

**E4: Not found** (at Step 3) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The branch or the node another company's or unknown: `404`; a product id among `productIds` another company's or unknown: its line answered with `problem` `RESOURCE_NOT_FOUND` |

#### Alternative Flows

**A1: A line with a problem** (at Step 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A product with no cost of the chosen source: `problem` `INV_MARGIN_COST_MISSING`, no proposed price; inactive or not for sale (picked by id): `problem` `INV_PRODUCT_NOT_FOR_SALE`; a margin whose price passes the highest price: `problem` `VALIDATION_FAILED`. The other lines are answered |

**A2: A service** (at Step 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No cost, no margin, no light; a margin on it has `problem` `INV_MARGIN_COST_MISSING` |

#### API Endpoint

`POST /api/v1/price-batches/preview`: synchronous, writes nothing (`Idempotency-Key` not used). Body: `branchId` (null or absent: the base list), `method` (`TYPED` or `MARGIN`), `marginBp` and `costSource` (with `MARGIN`), the selection: `productIds` (1 to 500) or `nodeId` and/or `q` (a search on code, name and barcode), and with `TYPED` `prices` (`[{productId, unitPrice}]`, up to 500; a product with none is proposed at its current price).

**Headers Required:** `Content-Type: application/json`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "branchId": "…", "method": "MARGIN", "marginBp": 2500, "costSource": "AVERAGE", "nodeId": "…", "q": null }
```

**Sample Response** `200`

```json
{ "branch": { "id": "…", "code": "0101", "name": "Central" }, "vatRateBp": 1200, "method": "MARGIN", "marginBp": 2500,
  "costSource": "AVERAGE",
  "lines": [ { "product": { "id": "…", "code": "AB-001", "name": "Agua 600 ml", "kind": "PRODUCTO", "unit": "unidad" },
    "version": 0, "currentPrice": 1100, "proposedPrice": 1195, "costBasis": 800, "averageCost": 800,
    "lastPurchase": { "unitCost": 780, "date": "2026-12-01", "invoiceNumber": "CMP-2026-000004", "supplierName": "…" },
    "netPrice": 1067, "gain": 267, "marginBp": 2502, "light": "GREEN", "belowCost": false, "problem": null } ],
  "lineCount": 1, "belowCostCount": 0, "problemCount": 0 }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `VALIDATION_FAILED` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-041-01 | A margin and typed prices | A class with a family; a good in each, one with stock at 8.00 at the branch; a good outside | A margin of 25 % on the average by the class; typed prices by ids for the base list | The class's two goods in code order: 11.95 proposed, cost 8.00, net 10.67, gain 2.67, margin 25.02 %, green; the other with `INV_MARGIN_COST_MISSING` and no price, `problemCount` 1; then 7.00 and the current 5.00, the product's version, 7.00 below cost and red; nothing written | BR-INV-040, BR-INV-026 | api |
| TC-INV-041-02 | A preview's faults | A good | Fields of the wrong method, a product twice, an unknown field; no selection; prices with a margin; 501 ids; a user without `stock_cost.read`; one without `sale_price.update`; an unknown branch; an unknown node; another company's product | `400` with every field error; `400`; `400`; `400 TOO_LONG`; `403` naming `stock_cost.read`; `403`; `404`; `404`; a line with `RESOURCE_NOT_FOUND` | BR-INV-040, BR-APR-005, ADR-0004 | api |
