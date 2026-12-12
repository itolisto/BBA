### UC-INV-007: See the inventory book at a date

**Goal:** The accountant sees what the company held, valued, at a cut date, as the commercial book of inventories.

**Description:** For a cut date, the last balance of each product and branch that has a non-zero quantity or value (BR-INV-008): the last movement with `movement_date` on or before the date, taking the highest sequence (BR-INV-009). From increment 6c-1 the movements of supplier invoices (`COMPRA`, `ANULACION_COMPRA`) count like any other, at their stock date, the recording's (BR-INV-011): an invoice recorded in the month after its date is in the book of the month of recording, while its entry is in the invoice's month (tested by TC-PAY-003-27, whose test lives in `reporting`). **7b-1** (designed with UC-SAL, built with it): a sale's `VENTA` and its `ANULACION_VENTA` count the same way, at the issue's and the void's business dates (BR-INV-013; tested by TC-SAL-003-26 in `reporting`). The book lists balances, not movements, so it names no kind or document; the kardex does (UC-INV-003). Rows by product code, then branch code, with the quantity, the average cost and the value at the cut, and the total value. The same endpoint with `Accept: text/csv` answers a file; the web prints the screen through its print layout.

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens Inventarios, Libro de Inventarios; picks the cut date and filters; "Imprimir" or "Descargar CSV" |

**Preconditions:** Permission `report.read`.

**Postconditions (Success):** none; a read (a CSV download writes `report.export`).

**Rules:** BR-INV-008, BR-INV-009, BR-APR-005

**Prototype:** `ledgerInventoryBook` L2897, `ledgerRenderInventoryBook` L2898. Deliberate differences: rows of "Prototype parity".

**Counts:** `total` is a COUNT of the matching rows of the same query (justified: at most the products times the branches, hundreds to a few thousand rows, read when a person opens the book); `totalValue` is a SQL SUM over all matching rows, not only the page (justified: a stored total cannot follow a cut date).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Libro de Inventarios"; the cut date is today; may pick a date, a branch, search a product |
| 2 | Web | Sends `GET /api/v1/inventory-book?date=…` |
| 3 | System | Validates the parameters; for each product and branch finds the last movement with `movement_date` on or before the date (highest sequence), keeps those with a non-zero `balance_quantity` or `balance_value`, orders them, one page plus one row, the count and the sum |
| 4 | System | Answers `200` with the rows, `totalValue` and `page` |
| 5 | Web | Shows the table (Código, Producto, Sucursal, Cantidad, Costo promedio, Valor) and the footer "Valor total"; an empty answer shows "Sin existencias" |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `report.read` |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `date` missing, not a `YYYY-MM-DD` date or after today (Guatemala), `branchId` not a UUID, `q` over 50 characters, an unknown parameter (`sort` included: the order is fixed): `400 QUERY_PARAM_INVALID` with `params.param`. A `size` above 200: `400 PAGE_SIZE_INVALID` |

#### Alternative Flows

**A1: A branch and a search** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `branchId` and `q` |
| 2 | System | Keeps the rows of that branch and the products whose code or name contain `q`, ignoring case and accents; `totalValue` follows the same filters |

**A2: CSV** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends the same request with `Accept: text/csv` |
| 2 | System | Answers every matching row as a file `libro-de-inventarios-<date>.csv`, as the CSV of `UseCase-FIN.md`, "Common to every report" (UTF-8 with a byte order mark, amounts as decimal text with two decimals, quantities with three, ISO dates, apostrophe before a formula start), headers in Spanish, a final row with the total value; writes the `audit_event` `report.export` with the report's name and its parameters. The rows are at most the products times the branches, so there is no row cap and no new error code |

#### API Endpoint

`GET /api/v1/inventory-book`: synchronous. **Offset pagination** (`page`, `size` up to 200; ignored by the CSV). Parameters: `date` (required), `branchId`, `q` (at most 50 characters). Sort: product `code`, then branch `code`, fixed (no `sort` parameter). The last movement per product and branch at the cut is one backward probe per stock record of `stock_movement (tenant_id, product_id, branch_id, movement_date, sequence)`; the count and the total are one aggregate. Measured (db-reviewer, 2026-11-21, 17 928 pairs and 982 204 movements, warm): the first page 0.43 ms, a deep page 26 ms, the count and total 41 to 88 ms, over the 60 ms budget at that size: accepted for a report that is read a few times a month, recorded here. The endpoint is served by the `reporting` module with the other books (it reads the inventory's tables as they read the ledger's); the use case stays INV.

The answer also carries `branches` `[{ id, code, name, active }]`: every branch that has held stock, in code order, the branch filter's choices (so a reader of the book needs neither `stock.read` nor `dimension.read`). Item: `productId`, `productCode`, `productName`, `unit`, `branch` `{ id, code, name, active }`, `quantity` (thousandths), `averageCost` (cents per unit, the value over the quantity rounded half up; 0 when the quantity is 0), `value` (cents). The book is a report: its permission is `report.read` and it shows cost and value to everyone who may read it, as the other books do.

**Sample Response** `200`, shortened to one item

```json
{ "items": [ { "productId": "…", "productCode": "AB-001", "productName": "Agua pura 600 ml", "unit": "unidad",
               "branch": { "id": "…", "code": "0101", "name": "Sucursal Centro", "active": true },
               "quantity": 60000, "averageCost": 210, "value": 12600 } ],
  "totalValue": 12600, "page": { "size": 50, "hasNext": false, "total": 1 } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-007-01 | Book on screen with print and CSV | The seeded demo stock of the first company, accountant profile | Open "Libro de Inventarios", pick a branch, "Imprimir", "Descargar CSV" | The table and the footer; the print layout; a file | The empty state "Sin existencias" for a date before the opening stock | e2e |
| TC-INV-007-02 | The cut date returns the balance at that date | Movements of a product on three dates | `date` before the first, on the first, between, after the last | Nothing; the first balance; the balance after the movement before the date; the last balance | Two movements on one date: the highest sequence counts (BR-INV-009) | api |
| TC-INV-007-03 | Zero rows skipped, filters, `totalValue` | A product emptied to zero at a branch; two products at two branches | `date` today; `branchId`; `q`; `sort=code` | The emptied row is absent; the filtered rows; `400 QUERY_PARAM_INVALID` for `sort` | `totalValue` is the sum of the values of all matching rows with `size=1`; rows by product code then branch code | api |
| TC-INV-007-04 | CSV | A product whose name starts with `=` | `Accept: text/csv` | A file `libro-de-inventarios-<date>.csv` | Byte order mark; header row in Spanish; quantities and amounts as decimal text; the name prefixed with an apostrophe; a total row; one `report.export` audit event with the parameters | api |
| TC-INV-007-05 | Date required and not in the future | none | No `date`; `date=2999-01-01`; `date=21/11/2026`; `branchId=abc`; `size=201` | `400 QUERY_PARAM_INVALID` three times and for `branchId`; `400 PAGE_SIZE_INVALID` | `params.param` names the parameter | api |
| TC-INV-007-06 | No permission | A user without `report.read` | `GET /inventory-book?date=…` | `403 AUTH_FORBIDDEN` | `params.permission` is `report.read` | api |
