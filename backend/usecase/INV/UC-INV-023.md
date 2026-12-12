### UC-INV-023: See a branch's price list and margins

**Goal:** The price manager, or anyone who sells, sees what each product costs at a branch and what it leaves.

**Description:** For one branch, the active products available for sale (BR-INV-017) with their list price there (the branch's own price, else the tier from 0, BR-INV-024), its source, whether the product has tiers above the base, the associate price at the company's rate (BR-SAL-024) and, for `stock_cost.read`, the branch's average cost and the public and associate margins in basis points: (net − cost) ÷ net, the net being BR-SAL-005's split at today's IVA rate. Serves V136's tabs "Listas de precios" and "Márgenes de venta". Slice 12d (backend built 2026-12-07, stage 1). **Revised by T-PRICE stage 1 (2026-12-08, R-13 c, N-3c):** for `stock_cost.read`, each good also carries its last net purchase (BR-INV-028: unit cost, date, invoice number, supplier) with the public margin it leaves, and the light of its public margin (BR-INV-027) with the rule that gave it; V231's tab "Lista de venta".

| Field | Value |
|---|---|
| Primary Actor | Reader (price manager) |
| Trigger | "Inventario › Fijación de precios", a branch picked |

**Preconditions:** Permission `product.read`.

**Postconditions (Success):** None (read only).

**Rules:** BR-INV-006, BR-INV-024, BR-INV-027, BR-INV-028, BR-SAL-024, BR-APR-005

**Prototype:** V136 `PRICE67` L15360-15372; V231 `astra-price67-script` (the grid with the light, the last purchase, L24451-24479). Deliberate differences: "Fijación de precios" in "Prototype parity".

**Counts:** none: offset pages with `hasNext`, no total.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Fijación de precios" and picks a branch |
| 2 | Web | Sends `GET /api/v1/sale-prices?branchId=…` with the search and the page |
| 3 | System | Checks `product.read`; validates the parameters; reads the branch (any state; another company's answers `404`) |
| 4 | System | Reads the active, sellable products with the search, ordered, one page plus one row, each with its branch price (and version), its tier from 0, whether it has more tiers, its catalogue node and the two above it and, for `stock_cost.read`, the branch's stock balance; reads the rate (BR-SAL-024) and the IVA rate in force today |
| 4a | System | For `stock_cost.read`: the page's goods' last net purchases in one read (`inventory.api.LastPurchases`, served by `purchasing`, BR-INV-028) and the company's light rules in one read; each good's rule is its nearest node's, else the root's, else 2 000 / 3 000, and its light is its public margin's band (BR-INV-027) |
| 5 | System | Answers `200` with the branch, the rate, the IVA rate and the items |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `product.read` |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `branchId` missing, repeated or not a UUID, `q` above 50 characters or with control characters: `400 QUERY_PARAM_INVALID` with `params.param`; a sort outside `code`, `name`: `400 SORT_FIELD_INVALID` |

**E3: Unknown branch** (at Step 3) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A random id or another company's branch: `404` |

#### Alternative Flows

**A1: No `stock_cost.read`** (at Step 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `averageCost`, `publicMarginBp`, `storeMarginBp`, `lastPurchase`, `lastPurchaseMarginBp`, `light` and `lightRule` are `null` (the keys stay) |

**A1b: `stock_cost.read` without `supplier_invoice.read`** (at Step 4; security review of T-PRICE stage 1, 2026-12-08)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `lastPurchase` keeps `unitCost` and `date` (the cost basis, R-13 c), but its `invoiceNumber` and `supplierName` are `null`: they are purchasing's data, shown with the code of a product's purchase history (UC-INV-015, `supplier_invoice.read`). `purchasing` decides it from the session's permissions passed through `inventory.api.LastPurchases`, as `SupplierHolds` does. The same holds for a batch's preview lines (UC-INV-041) |

**A2: No cost, no price, a service** (at Step 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Without stock at the branch, for a SERVICIO, or before the first IVA rate (`vatRateBp` `null`), the cost and the margins are `null`; a list price of 0 ("Sin precio") has no margin. A good without a margin has no `light`, though it keeps its `lightRule`; a service has neither, nor a last purchase. A good never bought (or whose purchases are all voided) has `lastPurchase` `null` |

#### API Endpoint

`GET /api/v1/sale-prices`: synchronous, offset pages (`page`, `size` 1 to 200, default 50). Filters: `branchId` (required), `q` (code, name or barcode, accents and case ignored). Sort: `code` (default), `name`; the last key is the id.

**Sample Response** `200`

```json
{ "branch": { "id": "…", "code": "0101", "name": "Central" }, "storeDiscountBp": 500, "vatRateBp": 1200,
  "items": [ { "product": { "id": "…", "code": "AB-001", "name": "Agua 600 ml", "kind": "PRODUCTO", "unit": "unidad" },
    "listPrice": 1120, "source": "TIER", "tiered": false, "branchPriceVersion": 0, "storePrice": 1064,
    "averageCost": 800, "publicMarginBp": 2000, "storeMarginBp": 1579,
    "lastPurchase": { "unitCost": 820, "date": "2026-12-01", "invoiceNumber": "CMP-2026-000012", "supplierName": "Distribuidora Central, S.A." },
    "lastPurchaseMarginBp": 1800, "light": "YELLOW",
    "lightRule": { "startBp": 1500, "endBp": 2500, "source": "NODE", "nodeId": "…" } } ],
  "page": { "size": 50, "hasNext": false } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-023-01 | The list at a branch | A good at 1 120 with stock at 8.00; a tiered good with a price of its own at the branch; a service | `GET ?branchId=` the branch; the other branch; `q` | `200` by code | The good: `TIER`, associate 1 064, cost 800, margins 2 000 and 1 579 bp; the tiered good `BRANCH` at its price with version 1 here and `TIER` at the other branch; the search finds the service | api |
| TC-INV-023-02 | Without costs; inactive products left out | A user with `product.read` only; an inactive product | `GET` | `200` | Cost and margins `null`, the store-segment price shown; the inactive product absent | api |
| TC-INV-023-03 | Sort with a tie, pages, faults | Two products of the same name | `sort=name`; `size=2`; `sort=price`; no `branchId`; `branchId=nope`; a random branch; a user with `stock.read` only | The tie by id; `hasNext`; `400 SORT_FIELD_INVALID`; `400 QUERY_PARAM_INVALID` twice; `404`; `403` | | api |
| TC-INV-023-04 | Tenant isolation | Companies A and B | A asks for B's branch; B lists its own | `404`; B sees none of A's products | | api |
| TC-INV-023-05 | The price list on screen (stage 4) | The administrator of the second demo company | "Fijación de precios", a branch | The products with their list and store-segment prices, "Sin precio" where 0, the margins tab | | e2e |
| TC-INV-023-07 | The light of each good from its nearest rule (T-PRICE) | A class AB with a family BEB; goods on BEB at public margins of 55 %, 20 % and on another class at 10.7 %, each with stock; a good without stock; a service; a rule 15 %/25 % on AB | `GET`; then a root rule 5 %/10 %; then a reader without `stock_cost.read` | `GREEN`, `YELLOW` (`NODE`, the class's id), `RED` (`DEFAULT`); no light without stock; none and no rule for the service; the third `GREEN` by `ROOT`; then no light nor rule nor purchase | | api |
| TC-INV-023-08 | The last net purchase (T-PRICE; in `purchasing`) | A good bought at 10.00 and later at 20.00 net, a later purchase at 30.00 voided; a good never bought | `GET ?q=` each, as a pricer (`stock_cost.read`) and as one who also holds `supplier_invoice.read` | The average 15.00, the last purchase 20.00 with its date, its margin on the list price; its number and supplier `null` for the pricer and shown with `supplier_invoice.read` (A1b); none for the other; none without `stock_cost.read` | | api |
