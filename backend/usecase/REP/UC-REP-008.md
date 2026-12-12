### UC-REP-008: Panel de control

**Goal:** The finance manager sees, for a year or one of its months, the company's sales and what backs them (receivables, stock, cash), the activity of each business line, the months one by one, and four counts of the operation.

**Description:** The board "Panel de control" (`/tableros/panel-de-control`), the second tab of the boards' frame (ADR-0024). The page needs `report.read`; inside it each part is cut by the code that shows its data elsewhere (BR-REP-008), `null` otherwise. Over the board's range (BR-REP-024: a year from 2026, the current one by default, and optionally one month; cut at today):

| Part (`field`) | Shown to | Computed as | Date |
|---|---|---|---|
| Ventas netas (`netSales`) | `report.read` | `NET_SALES` of BR-FIN-004 over the range (BR-REP-006); its sub-line "{n} facturas emitidas" is `control.invoices` | the range |
| Cuentas por cobrar a clientes (`receivables`) | `sale.read` | What customers owe on their live credit sales less their receipts: C-005 at today, UC-SAL-006's total before (BR-SAL-021), through `sales.api.ReceivablesTotal` (F-2 a) | the range's end |
| Inventario valorizado (`inventory`) | `stock.read` and `stock_cost.read` (and `report.read` before today, which the page requires anyway) | The stock's value: C-003 at today, UC-INV-007's book total before (F-2 a) | the range's end |
| Caja y bancos (`cashAndBanks`) | `bank.read` and `report.read` | Every posting account under group 111, active or not, debit less credit; `accounts` is how many such accounts the chart has (F-1 b, provisional, the accountant's 11a-2-A(4); decision 1 of the 18b list: the boards and 18e read the same set) | the range's end |
| Actividad por línea de negocio (`byLine`) | `report.read` | UC-REP-018's table cut to five columns (below) | the range |
| Evolución de la operación (`months`) | `report.read` | Each month of the range (January to the range's end, or the month chosen): `netSales`, `grossProfit`, `operatingResult`, UC-REP-007's months (BR-REP-011), the last one cut at the range's end | the range |
| Control operativo (`control`) | each count by its own code (BR-REP-012): `entries` `journal.read`, `invoices` `sale.read`, `stockAlerts` `stock.read`, `criticalEvents` `audit.read` | The journal entries dated in the range (every type and status); the sales `EMITIDA` dated in the range; at today, the active products of kind `PRODUCTO` with a minimum above 0 and a stock record whose quantity summed over every branch is at or below it; the audit events `CRITICAL` whose Guatemala day falls in the range (read through `audit.api.AuditCounts`) | the range; the stock alerts at today |

**The by-line table** (`byLine`, shared by UC-REP-003, UC-REP-005, UC-REP-008 and UC-REP-009): one row per business line of UC-REP-018's columns (active, or inactive with lines in the range, by code) and "Sin línea asignada" last, each with `netSales`, `costOfSales`, `operatingExpenses`, `operatingResult` and `operatingMarginBp` (BR-REP-023 rows 4, 8, 10, 11 and 12), and `total`, the same five over the company (UC-FIN-004's sections to the cent). It is the matrix's own service, so the two never differ. It is `null` without `report.read`.

`preliminary` is `true` while BR-FIN-004 and BR-REP-006 are Draft.

| Field | Value |
|---|---|
| Primary Actor | Books reader |
| Trigger | Opens "Panel de control" (the boards' tab, the rail's "Tableros"), changes the year or the month, or prints |

**Preconditions:** Permission `report.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-REP-012, BR-REP-024, BR-REP-006, BR-REP-008, BR-REP-023, BR-INV-004, BR-FIN-004, BR-FIN-007, BR-APR-005

**Prototype:** V231 `panel` L28932-28937 in `tableros-astra` L28790-28993. Deliberate differences: the parity table "V231's five boards".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Panel de control" |
| 2 | Web | Sends `GET /api/v1/reports/panel?year=2026` (and `&month=` with a month chosen) |
| 3 | System | Validates the parameters (BR-REP-024). In one read-only transaction (one snapshot), reads the ledger's balances of the range and at its end (`FinData.balancesBetween`), cuts them with the income statement's code, and for each part the session may read computes it as the table says; a part it may not read is not computed |
| 4 | System | Answers `200` |
| 5 | Web | Shows the tiles "Ventas netas" ("{n} facturas emitidas" under it for `sale.read`), "Cuentas por cobrar a clientes", "Inventario valorizado" and "Caja y bancos", then "Actividad por línea de negocio" (Línea de negocio, Ventas netas, Costo de ventas, Gastos operativos, Resultado operativo, Margen; "Total" as the footer; each line's name opens the matrix filtered to it), "Evolución de la operación" (Período, Ventas netas, Utilidad bruta, Resultado operativo; a row per month, "Total" when there is more than one) and "Control operativo" (Partidas del período, Facturas emitidas en el período, Alertas de existencias actuales, Eventos críticos en el período; each only when it came back, the stock alerts linking the stock list and the critical events the audit log filtered by severity) |

#### Error Flows

Beyond the common error flows of `UseCase-FIN.md` ("Common to every report": `AUTH_FORBIDDEN` with `report.read`, BR-APR-005):

**E1: Invalid period** (at Step 3) [api] `QUERY_PARAM_INVALID` (BR-REP-024)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `400` with `params.param` `year` when it is not an integer, is before 2026 or after the current year; `month` when it is not an integer from 1 to 12 or its month starts after today; the parameter's name for an unknown one |

#### Alternative Flows

**A1: A year not opened** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The year has no periods: the results, the months and the by-line table at zero, every margin `null`; the balances carry the earlier years (as UC-REP-003 A2); the counts count what exists (none, but a stock alert at today) |

**A2: Print** (at Step 5)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Imprimir / PDF" in the boards' frame |
| 2 | Web | Prints landscape (V231 L28645-28653): the heading (the company, its NIT, "Panel de control", the period, "PRELIMINAR"), the tiles and the three sections; the filters and the links are not on paper |

#### API Endpoint

`GET /api/v1/reports/panel`: synchronous, read-only, not a list.

- **Parameters:** `year` (optional, integer, default the current year), `month` (optional, 1 to 12). **Filter whitelist:** those two. No sort. No `If-Match`, no `Idempotency-Key`.
- **Answer:** `year`, `month` (or `null`), `from`, `to` (the range, `to` cut at today), `preliminary`, `netSales`, `receivables` `{ amount, source }`, `inventory` `{ amount }`, `cashAndBanks` `{ amount, accounts }`, `byLine` `{ rows: [{ line: { id, code, name, active } | null, netSales, costOfSales, operatingExpenses, operatingResult, operatingMarginBp }], total: { netSales, costOfSales, operatingExpenses, operatingResult, operatingMarginBp } }`, `months` `[{ month, from, to, netSales, grossProfit, operatingResult }]` and `control` `{ entries, invoices, stockAlerts, criticalEvents }`; every part the session may not read `null` (BR-REP-008). Amounts in cents; margins in basis points or `null` (no level, BR-REP-007).
- **Counts:** the four counts of `control` are `COUNT`s read when the board opens (`db/CLAUDE.md`, "Counters", rule 2: each is behind its own code, and the entries' and invoices' over an arbitrary range): the entries through `journal_entry_register_idx` over the range's dates, the sales through `sale_date_idx`, the low products over `stock_balance` joined to `product` (a few thousand pairs), the critical events through `audit_event_tenant_notable_idx` (a partial index on the rare severities). Measured at build ("Entities", "Slice 18b").

**Sample Response** `200`, for `FIN_GER` (no `audit.read`), shortened

```json
{ "year": 2026, "month": null, "from": "2026-01-01", "to": "2026-12-08", "preliminary": true,
  "netSales": 5000000, "receivables": { "amount": 450000, "source": "STORED" }, "inventory": { "amount": 900000 },
  "cashAndBanks": { "amount": 1250000, "accounts": 14 },
  "byLine": { "rows": [ { "line": { "id": "0193a5c2-…", "code": "01", "name": "Transporte", "active": true },
                          "netSales": 3000000, "costOfSales": 1800000, "operatingExpenses": 600000, "operatingResult": 600000,
                          "operatingMarginBp": 2000 } ],
              "total": { "netSales": 5000000, "costOfSales": 3200000, "operatingExpenses": 1100000, "operatingResult": 700000,
                         "operatingMarginBp": 1400 } },
  "months": [ { "month": "2026-01", "from": "2026-01-01", "to": "2026-01-31", "netSales": 400000, "grossProfit": 150000,
                "operatingResult": 60000 } ],
  "control": { "entries": 312, "invoices": 140, "stockAlerts": 3, "criticalEvents": null } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400).

#### Test Cases

The api tests live in `reporting`. They post through the modules' APIs and compare with the reports these figures repeat.

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-REP-008-01 | "Panel de control" on screen | The demo company with sales this year; signed in as `ADMIN` | Open the board from the rail; choose a month; print | The four tiles, "Actividad por línea de negocio" with "Corporativo" and "Total", "Evolución de la operación", "Control operativo" with its four counts; then the month's figures | The period in the URL; a line's name opens the matrix filtered to it; the print stub runs | e2e |
| TC-REP-008-02 | The figures equal their sources | This year: sales and costs on two business lines and one with none, an expense, a sale voided, a credit sale; stock at two branches; the clock mid-month | No month; then last month | `200` | `netSales` and `months` equal UC-FIN-004's and UC-REP-007's for the range; `byLine.total` equals UC-FIN-004's `NET_SALES`, `COST_OF_SALES`, `OPERATING_EXPENSES` and `OPERATING_RESULT`; `receivables` and `inventory` equal UC-REP-003's sources at the range's end; with a month, `months` holds that month only | api |
| TC-REP-008-03 | Cash is all of group 111 (F-1 b) | A movement on a petty-cash account (1110102), on a bank account's ledger account, on two accounts under 11102 that no bank account names, and on the cash account; one of them after the month chosen | `GET` | `200` | `cashAndBanks.amount` is the balance of every account under 111 at the range's end; `accounts` the chart's posting accounts under 111 | api |
| TC-REP-008-04 | The four counts (BR-REP-012) | In the range: three entries (one voided, so its reversal too) and one dated the month before; two sales `EMITIDA` and one `ANULADA`; a product at two branches whose total is at its minimum while one branch alone is below; a product with a minimum and no stock record; an inactive product under its minimum; one `CRITICAL` audit event in the range and one the day before the range in Guatemala but the same day in UTC | `GET` with the month | `200` | `entries` 4, `invoices` 2, `stockAlerts` 1 (the product with no record and the inactive one not counted), `criticalEvents` 1 | api |
| TC-REP-008-05 | Each count by its code (BR-REP-008) | A profile with `report.read` only; then with each of `journal.read`, `sale.read`, `stock.read`, `audit.read` | `GET` as each | `200` | With `report.read` alone every count, `receivables`, `inventory` and `cashAndBanks` are `null`, never 0; each code adds its own count only | api |
| TC-REP-008-06 | Invalid parameters | the clock on 2026-12-08 | `year=2025`; `year=2027`; `month=13`; `month=0`; `month=x`; `sort=year` | `400 QUERY_PARAM_INVALID` naming `year`, `year`, `month`, `month`, `month`, `sort` | No parameter gives the current year to today | api |
| TC-REP-008-07 | Permission and tenant isolation | Figures in tenants A and B; a user without `report.read` | `GET` as a reader of B; as the user | B's figures only; `403 AUTH_FORBIDDEN` with `params.permission` `report.read` | A's lines, sales, stock and events change nothing | api |
| TC-REP-008-08 | A profile lacking a count's code on screen | A user whose profile holds `report.read` but not `audit.read` | Open "Panel de control" | "Control operativo" without "Eventos críticos en el período" | No "0" shown in its place | e2e |

---
