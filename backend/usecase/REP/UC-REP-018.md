### UC-REP-018: Business-line matrix ("Rentabilidad por línea de negocio")

**Goal:** The finance manager sees, for a year or a month, each business line's sales, costs, expenses and operating result side by side, with the accounts behind them when asked, and which lines contribute to the result.

**Description:** The board "Rentabilidad por línea de negocio" (`/tableros/lineas-de-negocio`), the last tab of the frame and the rail's entry `business-line-profitability` (it takes the slot of customer profitability, dropped by the user, R-16 b); "Resultado por línea de negocio" in "Reportería" opens it too. Over the board's range (BR-REP-024), the journal lines on families 4, 5 and 6 are summed by business line and account in SQL and cut into BR-REP-023's 13 rows.

- **Columns:** each business line that is active, or inactive with lines in the range, by code then id; then "Sin línea asignada" (`line: null`, always present); then `total`.
- **Rows** (each column, `MatrixColumn`): `goodsSales`, `servicesSales`, `returnsAndDiscounts`, `netSales`, `productCost`, `serviceCost`, `otherCosts`, `costOfSales`, `grossProfit`, `operatingExpenses`, `operatingResult`, `operatingMarginBp`, `salesShareBp` (BR-REP-023). The `total` equals UC-FIN-004's sections for the range to the cent.
- **With `accounts=true`:** `accounts` lists every account with movement in the range, by code, with its BR-REP-023 row (`GOODS_SALES`, `SERVICES_SALES`, `RETURNS_AND_DISCOUNTS`, `PRODUCT_COST`, `SERVICE_COST`, `OTHER_COSTS`, `OPERATING_EXPENSES`; the financial accounts, below the operating result, are not listed), its amount per column in the row's sign, and its total. Without it, `accounts` is `null`.
- **The web:** the tiles Ventas netas, Costo de ventas, Resultado operativo, Margen operativo (the chosen line's, or the company's); the filter "Línea de negocio" ("Todas las líneas", or one line: its column alone, `?linea=`, a filter of the screen over the same answer); "Ver cuentas contables" / "Ocultar cuentas" (`?cuentas=1`, which asks `accounts=true`); the bars "Aporte al resultado operativo" (`bba-bar-chart` `diverging`, each line's operating result; only with "Todas las líneas"); CSV and print.

| Field | Value |
|---|---|
| Primary Actor | Books reader |
| Trigger | Opens "Rentabilidad por línea de negocio" (the boards' tab, the rail, or a line's name on another board), changes the year, the month, the line or the accounts, downloads the CSV or prints |

**Preconditions:** Permission `report.read`.

**Postconditions (Success):** none; a read (a CSV download writes `report.export`).

**Rules:** BR-REP-023, BR-REP-024, BR-FIN-004, BR-FIN-001, BR-FIN-007, BR-DIM-002, BR-APR-005

**Prototype:** V231 `matrix` L28869-28891, `columns` L28835-28840, `contributions` L28859, `finance()` L20785-20797. Deliberate differences: the parity table "V231's five boards".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the board |
| 2 | Web | Sends `GET /api/v1/reports/business-line-matrix?year=2026` (with `&month=` and `&accounts=true` as chosen) |
| 3 | System | Validates the parameters. In one read-only transaction, reads the lines of the range on families 4 to 6 by business line and account (UC-REP-002's statement grouped by business line, `entry_date` between the range's days), the business lines, and maps each account to its row by code |
| 4 | System | Answers `200` |
| 5 | Web | Shows the tiles, the matrix (Concepto, a column per line with its code and name, "Sin línea asignada", "Total"; the sums' rows stressed), the accounts when asked ("Cuentas con movimiento", or "Sin movimientos en el período."), and the bars |

#### Error Flows

Beyond the common error flows of `UseCase-FIN.md`:

**E1: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID` (BR-REP-024): as UC-REP-008 E1, and `params.param` `accounts` when it is neither `true` nor `false`.

#### Alternative Flows

**A1: A year not opened, or no movement** (at Step 3): every active line and "Sin línea asignada" at zero, the margins and shares `null`; the screen says "Sin movimientos de resultados contabilizados en el período.".

**A2: CSV** (at Step 2): with `Accept: text/csv`, answers `rentabilidad-por-linea-<año>[-<mes>].csv` in the common format: a header (Concepto, each line "{código} {nombre}", Sin línea asignada, Total), the 13 rows (the margin and the share as decimal percentages with two places, empty when `null`), and with `accounts=true` one row per account ("{código} {nombre}", its row's label). Writes `report.export` with the period. Tens of columns and rows: no cap.

**A3: Print** (at Step 5): "Imprimir / PDF", landscape, the heading with the company and the period, the tiles, the matrix and the accounts as on screen; the filters, the toggle and the bars are not on paper.

**A4: One line** (at Step 5): the user picks a line in "Línea de negocio": the tiles show that line, the matrix that column alone, without "Total" and the bars (as V231). The request does not change.

#### API Endpoint

`GET /api/v1/reports/business-line-matrix`: synchronous, read-only, not paginated (tens of columns and rows).

- **Parameters:** `year`, `month` as UC-REP-008; `accounts` (optional, `true` or `false`, default `false`). **Filter whitelist:** those three. No sort: the columns by code then id, "Sin línea asignada" last; the account rows by code.
- **Answer:** `year`, `month`, `from`, `to`, `preliminary`, `columns` `[{ line: { id, code, name, active } | null, figures: { goodsSales, servicesSales, returnsAndDiscounts, netSales, productCost, serviceCost, otherCosts, costOfSales, grossProfit, operatingExpenses, operatingResult, operatingMarginBp, salesShareBp } }]`, `total` (the same figures), `accounts` `[{ code, name, row, amounts: [one per column, in `columns`' order], total }]` or `null`.
- **Counts:** none. The lines aggregated in SQL by business line and account: UC-REP-002's year read, accepted at 55–71 ms (user, 2026-11-30), measured again at build for the matrix ("Entities", "Slice 18b").

**Sample Response** `200`, shortened

```json
{ "year": 2026, "month": null, "from": "2026-01-01", "to": "2026-12-08", "preliminary": true,
  "columns": [ { "line": { "id": "0193a5c2-…", "code": "01", "name": "Transporte", "active": true },
                 "figures": { "goodsSales": 0, "servicesSales": 3100000, "returnsAndDiscounts": 100000, "netSales": 3000000,
                              "productCost": 0, "serviceCost": 1800000, "otherCosts": 0, "costOfSales": 1800000,
                              "grossProfit": 1200000, "operatingExpenses": 600000, "operatingResult": 600000,
                              "operatingMarginBp": 2000, "salesShareBp": 6000 } },
               { "line": null, "figures": { "…": 0 } } ],
  "total": { "netSales": 5000000, "…": 0 },
  "accounts": null }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-REP-018-01 | The matrix on screen | The demo company with sales on several lines and the Corporativo expenses; signed in as `FIN_GER` | Open the board; "Ver cuentas contables"; pick "Corporativo"; print | The 13 rows per line, "Sin línea asignada" and "Total"; the accounts; then the Corporativo column alone with its tiles | The bars "Aporte al resultado operativo" only with every line; the period and the line in the URL | e2e |
| TC-REP-018-02 | The rows and the lines (BR-REP-023) | This year: a goods sale and a services sale with a discount on line 01, a cost of goods and of services on 01, an operating expense on 02, a cost on a company account the test adds under 51103 (the V41 chart has none outside 51101 and 51102) and a financial expense on 02, an income line with no line, a voided expense | `GET` | `200` | Each row as BR-REP-023 says: the discount in row 3 and out of rows 1 and 2; the cost under 51103 in "other costs"; the financial expense nowhere; the voided entry and its reversal net to zero; the line-less income under "Sin línea asignada"; (1) + (2) − (3) = (4) on every column | api |
| TC-REP-018-03 | The total equals the income statement | The same | A whole month; the year to today | `200` | `total.netSales`, `costOfSales`, `operatingExpenses` and `operatingResult` equal UC-FIN-004's `NET_SALES`, `COST_OF_SALES`, `OPERATING_EXPENSES` and `OPERATING_RESULT` for the range, to the cent; the columns add up to `total`; the by-line table of UC-REP-008 for the same range equals the matrix's | api |
| TC-REP-018-04 | Margins and shares | Two lines' net sales in the ratio 2 : 1; a line with returns above its sales; then a range with no sales | `GET` | `200` | `salesShareBp` 6667 and 3333 (half away from zero); the margin of the line below zero `null`; with no sales every share and margin `null` | api |
| TC-REP-018-05 | The accounts | As TC-REP-018-02 | `accounts=true`; `accounts=false`; none | `200` | With `true`, one row per account with movement by code, each with its row and its amounts per column adding to its total, summing to its row; `null` otherwise | api |
| TC-REP-018-06 | Which columns | An active line without lines; an inactive line with lines in the range; an inactive one without | `GET` | `200` | The active one at zero, the inactive with lines (`active` false), not the inactive without; "Sin línea asignada" last | api |
| TC-REP-018-07 | CSV | Lines this year | `Accept: text/csv`, with and without `accounts=true` | The header, the 13 rows and the accounts | Byte order mark; one `report.export` with the period | api |
| TC-REP-018-08 | Parameters, permission and tenant isolation | Tenants A and B; a user without `report.read` | `accounts=yes`; `month=13`; as a reader of B; as the user | `400 QUERY_PARAM_INVALID` (`accounts`, `month`); B's lines only; `403 AUTH_FORBIDDEN` | A's business lines never appear | api |
| TC-REP-018-30 | An own chart (T-ASOC S1, V338:Q14, BR-REP-020) | A company with scheme `OWN`; lines on its sales, cost and expense accounts | `GET`, with `accounts=true` | `200` | Each account is put in the row its own section maps to (gross sales to "other sales", cost of sales to "other costs"); the total equals the income statement's | api (`OwnChartStatementsApiTest`) |

---
