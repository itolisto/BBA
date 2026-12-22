### UC-INV-006: See the stock of every branch

**Goal:** The user sees how much of each product every branch holds, which are low, and what the inventory is worth.

**Description:** The screen "Existencias": one row per product (kind PRODUCTO), one column per branch, the total and, with `stock_cost.read`, the value at average cost, and the total value of the inventory. The low flag is per branch, on the cell, never on the total (BR-INV-004, c-09 a). A service never appears (BR-INV-003). Quantities and values are read from the stored balances (`stock_balance`, C-003).

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens Inventarios, Existencias; searches or filters; "Imprimir" |

**Preconditions:** Permission `stock.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-INV-001, BR-INV-003, BR-INV-004, BR-APR-005

**Prototype:** `VISTAS.inventario` L1854 (wrapper L4457). Deliberate differences: rows of "Prototype parity".

**Counts:** `total` is a plain COUNT of the matching products (justified: bounded catalogue, as UC-INV-001); quantities and values are **stored** (counter C-003, `db/COUNTERS.md`, registered with the migration `inv_stock`: the row of `stock_balance` per product and branch, written by the movement trigger in the statement that inserts the movement; its reconciliation `stock_balance_drift()` recomputes it from the kardex and runs weekly like C-001). `totalValue` is a SQL SUM over the balances of the matching products (justified: it must follow the filters, which a stored total cannot).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Existencias" |
| 2 | Web | Sends `GET /api/v1/stock` |
| 3 | System | Validates the parameters; reads the company's branches (active ones in code order, and an inactive one that holds stock), the page of products of kind PRODUCTO with their balances, and the sums |
| 4 | System | Answers `200` with `branches`, `items`, `totalValue` and `page` |
| 5 | Web | Shows the table: Código, Producto, one column per branch (a "Bajo" badge on a low cell), Total, Valor; the footer "Valor total del inventario"; "Imprimir" prints it |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `stock.read` |
| 2 | Web | The menu entry is hidden for a user without it |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown parameter (`sort` included: the order is fixed), `branchId` not a UUID, `low` not `true`, `q` over 50 characters: `400 QUERY_PARAM_INVALID` with `params.param`. A `size` above 200: `400 PAGE_SIZE_INVALID` |

#### Alternative Flows

**A1: One branch** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `branchId` |
| 2 | System | `branches` holds only that branch (an unknown or another tenant's id gives an empty `branches` and no rows with stock); `quantity` and `value` of a row are that branch's, and `totalValue` is over it |

**A2: Search and low** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `q` (code, name, barcode, category, accents ignored) and `low=true` |
| 2 | System | Keeps the products that match and, with `low`, the active ones that are low at a branch shown (BR-INV-004; an inactive product is left out so that "Por atender"'s count and this list agree, user 2026-12-09); `totalValue` follows the same filters |

**A3: No `stock_cost.read`** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `value` of every row and `totalValue` are `null`; the page leaves the column and the footer out |

#### API Endpoint

`GET /api/v1/stock`: synchronous. **Offset pagination** (`page`, `size` up to 200). Filter whitelist: `q` (at most 50 characters), `branchId`, `low` (`true`; it leaves out inactive products, user 2026-12-09), `withStock` (`true`: only the products holding stock, at the branch asked for or at any; final pass 2026-12-22, INVENTORY-02: the screen opens on it, with a switch "Con existencia"; any other value is `400 QUERY_PARAM_INVALID`). Sort: product `code` ascending, fixed (no `sort` parameter), served by the unique `(tenant_id, code)`.

Answer: `branches` `[{ id, code, name, active }]` (every active branch of the company in code order, plus an inactive one that holds stock; only the requested one with `branchId`), `items` `[{ product: { id, code, name, unit, minimum }, cells: [{ branchId, quantity, low }], quantity, value }]` (a branch with no stock record has `quantity` 0 and `low` false; `quantity` is the total of the cells shown; `value` needs `stock_cost.read`), `totalValue` (cents; needs `stock_cost.read`; over every matching product, not only the page) and `page`.

**Sample Response** `200`, shortened to one row

```json
{ "branches": [ { "id": "…", "code": "0101", "name": "Sucursal Centro", "active": true },
                { "id": "…", "code": "0201", "name": "Sucursal Norte", "active": true } ],
  "items": [ { "product": { "id": "…", "code": "AB-001", "name": "Agua pura 600 ml", "unit": "unidad", "minimum": 20000 },
              "cells": [ { "branchId": "…", "quantity": 60000, "low": false }, { "branchId": "…", "quantity": 18000, "low": true } ],
              "quantity": 78000, "value": 16380 } ],
  "totalValue": 16380, "page": { "size": 50, "hasNext": false, "total": 7 } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-006-01 | Stock on screen | The seeded demo stock of the first company (since slice 12g also the catalogue of seed 140, at no stock) | Open "Existencias"; search a demo product, then the service's code; "Imprimir" | The matrix, the totals and the footer; the search leaves the matching rows | A low cell shows "Bajo"; no service row | e2e |
| TC-INV-006-02 | Matrix, totals and `totalValue` | Two products at three branches, one branch inactive with stock, one service | `GET /stock`; `branchId` of one branch; `sort=code`; `foo=1` | `200`; the cells for every branch (0 where no record); only that branch's column; `400 QUERY_PARAM_INVALID` for the last two | `branches` in code order including the inactive one that holds stock; `quantity` is the sum of the cells; `totalValue` equals the sum of the values; the service is absent; product code order | api |
| TC-INV-006-03 | Low per branch, not on the total | A product with minimum 20 000: 18 000 at one branch, 60 000 at another (total 78 000) | `GET /stock`; `low=true` | The first cell low, the second not | No flag on the total (c-09); with a minimum of 0 never low; a branch with no record is not low; `low=true` keeps the row | api |
| TC-INV-006-04 | Value hidden without `stock_cost.read` | A caller with `stock.read` only | `GET /stock` | `200` | `value` and `totalValue` are `null`; quantities present | api |
| TC-INV-006-05 | Tenant isolation | Stock in tenants A and B | `GET /stock` as a user of B | Only B's products, branches and totals | A's codes and values do not show | api |
| TC-INV-006-06 | The low list leaves out an inactive product | Two products low at a branch, one then deactivated | `GET /stock?low=true`; then `GET /stock` | `200` | Only the active one with `low=true`; both without it (BR-INV-004, user 2026-12-09) | api |
| TC-INV-006-07 | `withStock` | Two products with stock (one per branch) and one without | `GET /stock?withStock=true`, with `branchId`, and `withStock=no` | `200`, `200`, `400` | The two with stock, then only the one at that branch; `page.total` follows; the list without it keeps the empty one | api |
