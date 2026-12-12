### UC-INV-037: Replenishment of a branch

**Goal:** The buyer sees, for one branch, which items to buy and how many so that the stock covers each item's coverage days, or reaches its minimum.

**Description:** For the branch, every active `PRODUCTO` for purchase with a stock record there, with its stock, what the open orders still have to bring (`pending`), its net units sold in the last 90 days (`sales90`), its minimum and coverage days, and the suggestion of BR-INV-034 in base units and in purchase presentations, with its `basis` (`COVERAGE`, or `MINIMUM` for an item with no coverage days). A row is listed when its suggestion is above 0 or it is low (BR-INV-004, shown). The list price (the branch's price, else the base price, BR-INV-024) is shown, never a cost; the main supplier is shown to group the buying. Nothing is created: no purchase order (decision 9). The page "Reabastecimiento" (`/reportes/compras/reabastecimiento`) with the branch picker and "Descargar CSV".

| Field | Value |
|---|---|
| Primary Actor | Reader (a buyer, holding both codes) |
| Trigger | Opens "Compras › Reabastecimiento", picks a branch |

**Preconditions:** Permissions `stock.read` and `purchase_order.read`.

**Postconditions (Success):** none; a read (the CSV writes `report.export`).

**Rules:** BR-INV-034, BR-INV-004, BR-INV-017, BR-INV-024, BR-PUR-009, BR-APR-005

**Prototype:** V231 `replenish67` L21842 ("Reabastecimiento", the "Bodega" select, L21839). Deliberate differences: rows of "Prototype parity", "Reportes de compras".

**Counts:** none: one branch's whole answer, at most its products with a stock record (about 3 000), not paged.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Reabastecimiento"; the branch picker defaults to the first active branch by code (or the one in the URL, `?sucursal=`) |
| 2 | Web | Sends `GET /api/v1/replenishment` with `branchId` |
| 3 | System | Checks `purchase_order.read` as well (E1); validates the parameters (E2); reads today in Guatemala from the clock; finds the branch (E3) |
| 4 | System | In one read-only snapshot: the branch's active `PRODUCTO` items for purchase with a stock record, with their stock, minimum, coverage days, purchase presentation and units, main supplier and list price; their net sales of the 90 days before today (`VENTA` less `ANULACION_VENTA` movements at the branch, by movement date); and the pending base quantity per item of the branch's open orders (`purchasing.api.OrderPending.byBranch`, one statement) |
| 5 | System | Computes each row by BR-INV-034, keeps those suggested above 0 or low, sorts by `suggested` descending, then the item's code |
| 6 | System | Answers `200` with the branch, `asOf` (today), `salesDays` (90) and the rows |
| 7 | Web | Shows the table: Artículo (code and name), Presentación, Existencia, Pendiente de recibir, Venta 90 días, Mínimo, Cobertura (días), Base ("Cobertura" or "Mínimo"), Sugerido (base units and presentations), Proveedor principal, Precio de lista; a low row tagged "Bajo mínimo"; the note "Sugerencia de compra. No genera órdenes de compra."; empty: "Ningún artículo de esta sucursal necesita reabastecerse." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Without `stock.read`: `403` with `params.permission` = `stock.read`; with it but without `purchase_order.read`: `403` with `params.permission` = `purchase_order.read` |
| 2 | Web | The menu entry shows only to a holder of both |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `branchId` missing or not a UUID, or an unknown parameter: `400` with `params.param` |

**E3: Branch not found** (at Step 3) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The branch does not exist or is another tenant's: `404` |

#### Alternative Flows

**A1: An item with no coverage days** (at Step 5) (BR-INV-034)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Coverage days none or 0: `basis` `MINIMUM`, the suggestion the shortfall to the minimum less stock and pending; with no minimum either, the item is not listed |

**A2: A low item that needs nothing** (at Step 5) (BR-INV-004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An item at or below its minimum whose pending orders already cover its need is listed with `suggested` 0 and `low` true |

**A3: As a file** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | "Descargar CSV": the same `GET` with `Accept: text/csv` (`FileDownload`) |
| 2 | System | The rows as CSV (the books' format), `reabastecimiento-<código de sucursal>-<fecha>.csv`; an `audit_event` `report.export` (INFO) with `report` `replenishment`, the branch and the date |

#### API Endpoint

`GET /api/v1/replenishment` (query `branchId`, required): synchronous, served by `reporting` (tag `INV`). Not paged: the whole answer, ordered by `suggested` descending, then the item's code (unique), computed in memory (a computed order cannot be backed by an index: stated, as for the boards). `Accept: text/csv` for the file. No sort or other filter parameter.

**Sample Response** `200`

```json
{ "branch": { "id": "…", "code": "0101", "name": "Sucursal Centro" }, "asOf": "2026-12-10", "salesDays": 90,
  "items": [
    { "product": { "id": "…", "code": "AB-0101-0001", "name": "Frijol negro 1 lb", "unit": "unidad" },
      "purchasePresentation": "CAJA", "unitsPerPresentation": 24, "stock": 10000, "pending": 24000, "sales90": 180000,
      "minimum": 20000, "coverageDays": 30, "basis": "COVERAGE", "low": true, "suggested": 26000, "suggestedPresentations": 2,
      "mainSupplier": { "id": "…", "code": "PRV-2026-000004", "name": "Distribuidora La Central, S.A." }, "listPrice": 1500 } ] }
```

Quantities in thousandths of the base unit; `listPrice` cents (IVA included) or `null` ("Sin precio"); `suggestedPresentations` whole presentations, `ceil(suggested / (unitsPerPresentation × 1000))`; `mainSupplier` `null` when the item names none.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `RESOURCE_NOT_FOUND` (404).

**Plan (measured at stage 2, 2026-12-10, `PurchaseReportPlanTest`, `-PvolumeTests`):** 2 600 products, 3 000 pairs over 4 branches (every product at the heaviest branch, 400 pairs over the other three), 498 000 stock movements (60 % sales over 12 months), 300 open order lines; the 90-day aggregate of one branch measured as a `LATERAL` probe of `stock_movement_book_idx` per pair and against a partial index on the sales by date; the index added only if the figures ask for it (60 ms budget). Measured at the heaviest branch, warm, the request as a whole (the open orders' pending included): 40 to 43 ms through `stock_movement_book_idx` (the statement 38 ms with node timing off); 15 to 17 ms with a partial covering index `stock_movement (tenant_id, product_id, branch_id, movement_date) INCLUDE (kind, quantity_out, quantity_in) WHERE kind IN ('VENTA', 'ANULACION_VENTA')`, read index-only. Within the budget, so **no index**: the partial index is the recorded option for when a branch's items or sales grow, at the cost of one more index entry on every sale and its void. UC-INV-038's first page of 90 days takes under 1 ms through `supplier_invoice_date_idx` (12 ms with `q`), and UC-INV-039's page and summary of a year 3 ms each, on 11a-1's 15 000 supplier invoices, each with one inventory line.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-037-01 | The replenishment on screen | The first demo company; the buyer | Open "Reabastecimiento", pick a branch | The table, or the empty state; "Descargar CSV" downloads a file | The branch in the URL | e2e |
| TC-INV-037-02 | The coverage formula (BR-INV-034) | An item at a branch with coverage 30 days, sales of 180 units in the last 90 days, one sale today, one sale 91 days ago, a voided sale of 6 within the window, stock 10, an approved order pending 24 of it | `GET` | `200` | `sales90` 174 (today's and the 91-day-old left out, the void subtracted); need `ceil(174 × 30 / 90)` = 58; `suggested` 58 − 10 − 24 = 24; `suggestedPresentations` by its units; `basis` `COVERAGE` | api |
| TC-INV-037-03 | The fallback, the low flag and who is left out (A1, A2) | Items: no coverage days and minimum 20 with stock 5 and nothing pending; coverage 0 and minimum 0; low with its need covered by an order; a service; an inactive good; a good not for purchase; a good with no stock record at the branch | `GET` | `200` | The first `MINIMUM` with `suggested` 15; the second, the service, the inactive, the not-for-purchase and the unmoved ones absent; the third `suggested` 0 and `low` true | api |
| TC-INV-037-04 | The pending is the order's (BR-PUR-009) | An order of the branch `APROBADA` of 2 boxes of 24, 30 units billed by a posted invoice and 6 held by a waiting one; an order of another branch; a cancelled order | `GET` | `200` | `pending` 12 units, the same as UC-PUR-010's pending of that line; the other branch's and the cancelled order's not counted | api |
| TC-INV-037-05 | Order, list price and file | Three suggested items, two with the same suggestion; one with a branch price, one with only a base price, one with a base price of 0 | `GET`; `Accept: text/csv` | `200` | `suggested` descending, the tie by code; `listPrice` the branch's, the base, `null`; the CSV's rows in the same order and one `report.export` event | api |
| TC-INV-037-06 | Permissions, parameters and tenants | A user with `stock.read` only; one with `purchase_order.read` only; another tenant's branch | `GET` as each; `branchId=abc`; no `branchId`; `foo=1`; the other tenant's branch | `403` with `purchase_order.read`, then `stock.read`; `400 QUERY_PARAM_INVALID` three times; `404 RESOURCE_NOT_FOUND` | Nothing of the other tenant in any answer | api |
