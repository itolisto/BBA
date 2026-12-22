### UC-INV-007: See the inventory book at a date

**Goal:** The accountant sees what the company held, valued, at a cut date, as the commercial book of inventories.

**Description:** For a cut date, the last balance of each product and branch that has a non-zero quantity or value (BR-INV-008): the last movement with `movement_date` on or before the date, taking the highest sequence (BR-INV-009). From increment 6c-1 the movements of supplier invoices (`COMPRA`, `ANULACION_COMPRA`) count like any other, at their stock date, the recording's (BR-INV-011): an invoice recorded in the month after its date is in the book of the month of recording, while its entry is in the invoice's month (tested by TC-PAY-003-27, whose test lives in `reporting`). **7b-1** (designed with UC-SAL, built with it): a sale's `VENTA` and its `ANULACION_VENTA` count the same way, at the issue's and the void's business dates (BR-INV-013; tested by TC-SAL-003-26 in `reporting`). The book lists balances, not movements, so it names no kind or document; the kardex does (UC-INV-003). Rows by product code, then branch code, with the quantity, the average cost and the value at the cut, and the total value. The same endpoint with `Accept: text/csv` answers a file; the web prints the screen through its print layout.

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens Inventarios, Libro de Inventarios; picks the cut date and filters; "Imprimir" or "Descargar CSV" |

**Preconditions:** Permission `report.read`.

**Postconditions (Success):** none; a read (a CSV download writes `report.export`).

**Rules:** BR-INV-008, BR-INV-009, BR-INV-042, BR-APR-005

**Revision UX-30 (designed 2026-12-21; the user's decision UX-30, "yes: Cuadra or the difference"; BR-INV-042; backend built 2026-12-21, web adoption pending; provisional on the grouping, the omission under a filter and the non-blocking, Claude's recommendation, user pre-authorised 2026-12-21):** the book also answers `ledger`, the comparison of its value with the ledger's accounts, as the asset book does (UC-AST-010). A product's inventory account is its own, fixed at its first movement (BR-INV-015), so there is no single account: the comparison is per account, over every account that some product has fixed as its inventory account (including one whose products now hold no stock, so a ledger balance with no stock shows). For each: `account` (`{ id, code, name }`), `bookValue` (the value of the book's rows of the products on it, cents), `ledgerBalance` (the account's posted entries dated on or before the cut date, debits less credits, cents) and `difference` (`bookValue` minus `ledgerBalance`); `ledger.total` holds the three sums. A product with stock at the cut date and no fixed inventory account (one that never moved by a document, BR-INV-015) has no account to compare, so it is counted apart: `ledger.excluded` is `{ products, value }` (how many products and the book's value of their stock, cents). `ledger.balanced` is `true` when every difference is 0 and `excluded.products` is 0, `false` when some difference is not 0, and `null` when every difference is 0 but stock is excluded: the comparison cannot say the book agrees (revision 2026-12-22, the orchestrator). The web shows a card "Contra contabilidad" under the table: a tag "Cuadra" only when `balanced` is `true`; with `null`, "No se puede confirmar" and the excluded products and value; else each account with its difference in a warning tone and an ⓘ naming the usual causes (a purchase recorded in a later month than its invoice, BR-INV-011; a manual entry on the account; an opening balance outside an opening load). Never blocking. With `branchId` or `q` the answer has `ledger` `null` and the card says the comparison needs the whole book. The CSV adds, after the products and the total row, one row per account ("Según contabilidad" and "Diferencia"), a total (A3) and, when something is excluded, one row "Fuera de la comparación: N productos sin cuenta de inventario" with its value. The permission is the book's own, `report.read`, so there is no variant without the ledger side. **Volume (2026-12-22, `ReportPlanTest` "the dashboards", 720 000 lines):** the ledger's balance of each account is `FinData.balancesAt(date)` (the stored months plus the cut month's lines, as UC-REP-003 reads), 9.0 ms median for the whole read against the 60 ms budget (asserted); a sum of each account's whole history was planned beside it (an index range per account, linear in its lines) and not used.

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

**A3: The comparison with the ledger** (at Step 4; revision UX-30) [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | In the same snapshot as the book, when neither `branchId` nor `q` is given, reads each distinct fixed inventory account of the products and its posted ledger balance at the cut date, and answers `ledger` as above; with a filter answers `ledger` `null` |
| 2 | Web | Shows "Cuadra" or each account's difference; with `ledger` `null` shows the note |

#### API Endpoint

`GET /api/v1/inventory-book`: synchronous. **Offset pagination** (`page`, `size` up to 200; ignored by the CSV). Parameters: `date` (required), `branchId`, `q` (at most 50 characters). Sort: product `code`, then branch `code`, fixed (no `sort` parameter). The last movement per product and branch at the cut is one backward probe per stock record of `stock_movement (tenant_id, product_id, branch_id, movement_date, sequence)`; the count and the total are one aggregate. Measured (db-reviewer, 2026-11-21, 17 928 pairs and 982 204 movements, warm): the first page 0.43 ms, a deep page 26 ms, the count and total 41 to 88 ms, over the 60 ms budget at that size: accepted for a report that is read a few times a month, recorded here. The endpoint is served by the `reporting` module with the other books (it reads the inventory's tables as they read the ledger's); the use case stays INV.

The answer also carries `branches` `[{ id, code, name, active }]`: every branch that has held stock, in code order, the branch filter's choices (so a reader of the book needs neither `stock.read` nor `dimension.read`). Item: `productId`, `productCode`, `productName`, `unit`, `branch` `{ id, code, name, active }`, `quantity` (thousandths), `averageCost` (cents per unit, the value over the quantity rounded half up; 0 when the quantity is 0), `value` (cents). The book is a report: its permission is `report.read` and it shows cost and value to everyone who may read it, as the other books do.

**Sample Response** `200`, shortened to one item

```json
{ "items": [ { "productId": "…", "productCode": "AB-001", "productName": "Agua pura 600 ml", "unit": "unidad",
               "branch": { "id": "…", "code": "0101", "name": "Sucursal Centro", "active": true },
               "quantity": 60000, "averageCost": 210, "value": 12600 } ],
  "totalValue": 12600, "page": { "size": 50, "hasNext": false, "total": 1 },
  "ledger": { "accounts": [ { "account": { "id": "…", "code": "113010101", "name": "Inventario de mercadería" },
                              "bookValue": 12600, "ledgerBalance": 12600, "difference": 0 } ],
              "total": { "bookValue": 12600, "ledgerBalance": 12600, "difference": 0 }, "excluded": { "products": 0, "value": 0 }, "balanced": true } }
```

**Query for the comparison:** the distinct `inventory_account_id` of the products (`product (tenant_id, inventory_account_id)` serves it; to be indexed with the build if the measure shows a scan) and one aggregate of the posted lines of those accounts up to the cut date through the ledger's account-and-date index, as UC-AST-010 reads its two accounts.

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
| TC-INV-007-07 | The comparison with the ledger (revision UX-30) | Stock bought and sold through the documents (their entries post to the products' accounts); a manual entry of Q100.00 debiting one inventory account | `GET ?date=` today, no filter | `200` with `ledger` | Per account `bookValue`, `ledgerBalance` and `difference`; the account with the manual entry differs by Q100.00 and `balanced` is false; the others 0; `total` is the sums; an account whose products have no stock but a balance is listed | api (built 2026-12-21: InventoryBookLedgerApiTest) |
| TC-INV-007-08 | A filter drops the comparison (revision UX-30) | The same | `?branchId=…`; `?q=agua` | `200` | `ledger` `null` in both; `items` and `totalValue` as before | api (built 2026-12-21: InventoryBookLedgerApiTest) |
| TC-INV-007-09 | A purchase recorded a month late (revision UX-30, BR-INV-011) | An invoice dated in May and recorded in June | The book and the ledger at 31 May | `ledger.accounts` | The stock is not in May's book (its stock date is June) and its entry is in May's ledger: `difference` is minus the invoice's value | api (built 2026-12-21: InventoryBookLedgerApiTest) |
| TC-INV-007-10 | CSV carries the comparison (revision UX-30) | TC-INV-007-07's company | `Accept: text/csv` | The file | After the total row, one "Según contabilidad" and one "Diferencia" row per account and a total | api (built 2026-12-21: InventoryBookLedgerApiTest) |
| TC-INV-007-12 | Stock with no fixed account is not called balanced (revision UX-30) | One product fixed on an account whose ledger agrees; one product with stock and no inventory account | `GET /inventory-book` at today; again with a manual entry; again before the stock; `Accept: text/csv` | `200` | `excluded` `{ products: 1, value }` and `balanced` `null`; `false` once an account differs; `excluded.products` 0 before the stock existed; the CSV names the excluded products | api (built 2026-12-22: InventoryBookLedgerApiTest) |
| TC-INV-007-11 | "Cuadra" on screen (revision UX-30) | The accountant; stock whose entries all came from documents | Open "Libro de Inventarios" | The card "Contra contabilidad" with "Cuadra"; with the manual entry, the account's difference | A branch filter replaces the card with the note | e2e (designed UX-30, not built) |
