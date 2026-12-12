### UC-INV-002: See a product with its prices and stock

**Goal:** The user reads a product, its volume prices and how much of it each branch holds.

**Description:** Returns the product, its tiers and its stock per branch, with the low flag of each branch (BR-INV-004). The product's page shows the data, the prices, the stock table and, for a user with `stock.read`, the kardex of a branch (UC-INV-003). A user with `product.update` sees "Editar".

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens a product from the list or the stock screen |

**Preconditions:** Permission `product.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-INV-004, BR-INV-006, BR-INV-014, BR-INV-015, BR-INV-019, BR-INV-024, BR-INV-033, BR-APR-005

**Revision 12d (backend built 2026-12-07, stage 1):** the answer carries `branchPrices`, the product's own prices per branch (BR-INV-024), by branch code; the page shows them in its prices (stage 4). Tested by TC-INV-024-01.

**Revision 12a (designed 2026-12-01; backend built 2026-12-01, stage 2a):** the product's shape gains `itemClass` (`{ id, code, name, path }` or `null`; the list carries it too), the product's own `inventoryAccount`, `salesAccount`, `costAccount` and `businessLine` (each `{ id, code, name }` or `null`), `effective` (the same four, each with a `source`: `PRODUCT`, `NODE` or, for an account, `ROLE`; `null` when nothing names one, and for a SERVICIO the inventory and cost accounts are always `null`, BR-INV-015) and, from slice 12b, `inventoryAccountFixed` (true once the product has a stock movement). The accounts are shown to every holder of `product.read`. Since stage 4b (2026-12-02), for a holder of `product.update` only, `history`: the sources of the product's history in the fixed order of `INV_PRODUCT_HAS_HISTORY` (`STOCK_MOVEMENT`, `STOCK_TRANSFER`, `STOCK_ADJUSTMENT` since slice 17-adj, `PURCHASE_ORDER`, `SUPPLIER_INVOICE`, `SALE`, `CONTRACT_LINE` since slice 21a), empty while its kind may change, read without a lock (a hint for UC-INV-005's dialog, A3; E7 decides under the lock); `null` for anyone else and in the list (TC-INV-002-05).

**Revision 12a-2 (designed 2026-12-03; stage 1 built 2026-12-03 for the origin, the main supplier and the coverage days):** the shape gains `purchasable`, `sellable`, `consumable`, `origin`, `coverageDays` and `mainSupplier` (`{ id, code, name, status }`, read through `partners.api.Suppliers`; `null` without `supplier.read`, A3). The page shows them in the product's data ("Disponible para compras", "Disponible para ventas", "Consumo interno", "Origen", "Proveedor principal" with its state when it is no longer `ACTIVO`, "Cobertura deseada") and, for a holder of `supplier_invoice.read`, the tab "Compras" with the purchase history (UC-INV-015).

**Revision 12c (slice 12c stage 2, BR-INV-016):** the shape gains `purchasePresentation` and `unitsPerPresentation` (every product: `UNIDAD` and 1 until its card says otherwise, a SERVICIO always), in the list (UC-INV-001) and in the product's own answer. Tested by TC-INV-004-17.

**Revision 12a-3 (designed 2026-12-04; backend built 2026-12-04, stage 2):** the shape gains `photo`: `null`, or `{ url, thumbnailUrl, expiresAt }`, two presigned `GET`s of 15 minutes (ADR-0019, BR-INV-019); the answers of UC-INV-005, UC-INV-017 and UC-INV-018 carry it too. The page shows the thumbnail at the top of "Datos del producto" (128 px, `bba-thumbnail` `lg`), or the placeholder "Sin foto"; a click on the thumbnail opens the photo full size in a dialog; for `product.update`, "Agregar foto" or "Cambiar foto" and "Quitar foto" (UC-INV-016..018). A link that expired while the page was open is renewed by reading the product again. Its test case is UC-INV-017's (TC-INV-017-11).

**Revision 12g (slice 12g stage 1, backend built 2026-12-08; BR-INV-033):** the shape gains `reviewNote`, the note the item import left on the product (`null` when none); the list carries it too. The page shows it as a notice above the product's data, to everyone who reads the product. Its test cases are UC-INV-036's (TC-INV-036-01) and UC-INV-005's (TC-INV-005-29).

**Prototype:** `verProducto` L1811-1852. Deliberate differences: rows of "Prototype parity".

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens a product |
| 2 | Web | Sends `GET /api/v1/products/{id}` and, when the user holds `stock.read`, `GET /api/v1/products/{id}/movements` for the first branch of the stock table |
| 3 | System | Reads the product under RLS, its tiers and its stock balances with the branches' codes and names |
| 4 | System | Answers `200` with the product, `stock` and the `ETag` |
| 5 | Web | Shows the page |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `product.read` |

**E2: Not found** (at Step 3) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The id does not exist, belongs to another tenant, or is not a UUID. Answers `404` |
| 2 | Web | Shows the not-found state with a link to the list |

#### Alternative Flows

**A1: A service** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A SERVICIO has no stock: `stock` is an empty list. The page shows no stock table and no kardex |

**A2: No `stock_cost.read`** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `averageCost` and `value` of every stock row are `null`; the page leaves the columns out |

**A3: No `supplier.read`** (at Step 3) (revision 12a-2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `mainSupplier` is `null` even when the product names one (the supplier's code, name and state are `supplier.read`'s, `PERMISSIONS.md`); the page shows no "Proveedor principal" |

#### API Endpoint

`GET /api/v1/products/{id}`: synchronous. Answers the product's shape plus `stock`: `[{ branch: { id, code, name }, quantity, low, averageCost, value }]` for every branch where the product has a stock record (it has moved there), in branch code order, including an inactive branch that holds stock; `low` follows BR-INV-004; `averageCost` and `value` need `stock_cost.read`. `ETag` is the version.

**Sample Response** `200`, `ETag: "2"`, the stock only

```json
{ "stock": [ { "branch": { "id": "…", "code": "0101", "name": "Sucursal Centro" }, "quantity": 60000, "low": false, "averageCost": 210, "value": 12600 },
             { "branch": { "id": "…", "code": "0201", "name": "Sucursal Norte" }, "quantity": 18000, "low": true, "averageCost": 210, "value": 3780 } ] }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-002-01 | Product page on screen | A seeded product with two price tiers and stock at three branches | Open it from the list | Its data, its tiers, the stock per branch, the kardex of the first branch | "Editar" shown to the logistics manager | e2e |
| TC-INV-002-02 | Stock per branch and the low flag | A product with minimum 20 000 holding 60 000 at one branch and 18 000 at another; a branch with no record | `GET /products/{id}` | `200`, `ETag` | Two stock rows (no row for the branch with no record); `low` false and true; a product with minimum 0 is never low | api |
| TC-INV-002-03 | Not found and tenant isolation | A product of tenant A | `GET` it as a user of B; a random id; `abc` | `404 RESOURCE_NOT_FOUND` each time | | api |
| TC-INV-002-04 | Class and effective accounts (revision 12a) | A class naming an inventory account and a business line, a family under it, a product on the family naming its sales account | `GET /products/{id}` | `200` | `itemClass` is the family; `effective.salesAccount.source` `PRODUCT`, `inventoryAccount` `NODE`, `costAccount` `ROLE`, `businessLine` `NODE`; a SERVICIO on the same family has no effective inventory or cost account (`null`, not the role's); the list carries `itemClass` and no `effective` | api |
| TC-INV-002-05 | The product's history, for who may change its kind (revision 12a, stage 4b) | A product with no history, one with a stock movement, one an upper module holds | `GET /products/{id}` as a holder of `product.update`; as a reader with `product.read` only; the list | `200` | `history` is `[]`, `["STOCK_MOVEMENT"]`, `["PURCHASE_ORDER", "SALE"]` (the fixed order); `null` for the reader and in the list | api |
| TC-INV-002-06 | The card's fields and the main supplier's visibility (revision 12a-2, stage 1) | A product with origin `IMPORTADO`, 30 coverage days and an `ACTIVO` main supplier, later blocked | `GET /products/{id}` as a holder of `supplier.read`; as a reader without it; after the supplier is blocked | `200` each | `origin` and `coverageDays` present; `mainSupplier` with code, name and `ACTIVO`, then `null` for the reader without `supplier.read`, then with `BLOQUEADO` (a product keeps a supplier stopped after it was named) | api |
