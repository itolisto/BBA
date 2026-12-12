### UC-REP-003: Home page with the company's key figures

**Goal:** Whoever opens "Inicio ejecutivo" sees, for a year or one of its months, the company's figures their profile may read (net sales, the operating result, what customers owe and what the company owes, the activity of each business line) and reaches the other four boards from it.

**Description:** The board "Inicio ejecutivo" (`/tableros/inicio-ejecutivo`), the first tab of the boards' frame (ADR-0024), in the rail's "Tableros". The endpoint is `@AuthenticatedOnly`: every signed-in user gets an answer, and each part is in it only for a holder of the code that already shows its data elsewhere; otherwise the part is `null`, never zero (BR-REP-008; decision 3 (a) of the 18b list, user 2026-12-08). The rail's entry shows to whoever reads one of its parts (`report.read`, `sale.read` or `supplier_invoice.read`). "Por atender" is UC-REP-004, a page of its own.

**Revision 2026-12-08 (slice 18b, V231 round 7: N-16 a, F-2 a, F-4 c; the 18b list):** the page takes V231's content (`home` L28938-28944). The date `asOf` gives way to the board's period, a year and an optional month (BR-REP-024). Liquidity, cash and the stock's value leave this answer: the ratios and cash are on "Gerencia" (UC-REP-009), cash and the stock's value on "Panel de control" (UC-REP-008). The operating result and margin are new (BR-REP-006 as revised), and so is the table by business line (BR-REP-023).

**Revision 2026-12-08 (ADR-0024, the user's answer 1a to the V231 round 1):** until then this page was "Inicio", the landing after sign-in for every user (user, 2026-11-30), with the welcome, the card "Por atender" and "Su sesión". The landing is now V231's splash, which shows no figure. "Por atender" became its own page, the first entry of the menu for everyone, with the warning for a profile with no permission; "Su sesión" moved to "Mi cuenta". The welcome was dropped.

**Revision 2026-12-08 (ADR-0024 stage 5c, the user's decision):** "Inicio ejecutivo" prints, as V231's board does (A4).

**The parts.** Over the board's range (BR-REP-024: a year from 2026, the current one by default, and optionally one of its months; the results cut at today, the balances at the range's end):

| Part (`field`) | Shown to | Computed as | Date |
|---|---|---|---|
| Tiles to the four other boards ("Panel de control", "Junta Directiva", "Gerencia", "Rentabilidad por línea de negocio", each with V231's description) | `report.read`, the code each of them needs | none: links | |
| Ventas netas, Resultado operativo (`results.netSales`, `.operatingResult`; with them `costOfSales`, `grossProfit`, `operatingExpenses`, `result` and the three margins) | `report.read` | `NET_SALES` and `OPERATING_RESULT` of BR-FIN-004 over the range (BR-REP-006); the operating margin in basis points with no level (BR-REP-007) | the range |
| Saldo de clientes (`receivables`) | `sale.read` | What customers owe on their live credit sales less their receipts: C-005 at today, UC-SAL-006's total before (BR-SAL-021), through `sales.api.ReceivablesTotal` (F-2 a) | the range's end |
| Saldo de proveedores (`payables`) | `supplier_invoice.read`; before today also `payment.read`, UC-PAY-005's own code (else `null`) | What the company owes suppliers on their live invoices less their posted payments: C-004 at today, UC-PAY-005's total before (BR-PAY-007), through `purchasing.api.PayablesTotal` | the range's end |
| Resumen por línea de negocio (`byLine`) | `report.read` | UC-REP-008's by-line table (UC-REP-018's service cut to five columns, BR-REP-023) | the range |

Since slice 11b, one more card, not a part of this answer: "Ventas y resultado por mes" for `report.read` (UC-REP-007 at the range's end: January to the range's end, the last month cut at it); since slice 18d, for `budget.read`, each month's budgeted net sales and result beside them (BR-REP-021), drawn only when UC-REP-007 sends them, the last month's budget whole. It stays after the tiles (the 18b list leaves the charts as built; 18d adds the budget series to it).

`preliminary` is `true` while BR-FIN-004 and BR-REP-006 are Draft, and the screen tags the `report.read` parts "Preliminar". `todayOnly` is `true` when the range ends before today and the payables are `null` there while the session reads them at today (without `payment.read`); the page then says "Algunas cifras solo se muestran a la fecha de hoy.".

| Field | Value |
|---|---|
| Primary Actor | Signed-in user |
| Trigger | Opens "Inicio ejecutivo", or changes the year or the month |

**Preconditions:** Signed in.

**Postconditions (Success):** none; a read.

**Rules:** BR-REP-006, BR-REP-007, BR-REP-008, BR-REP-023, BR-REP-024, BR-FIN-001, BR-FIN-004, BR-FIN-007, BR-SAL-021, BR-PAY-007, BR-APR-005, BR-REP-021 (web: the budget on the monthly card)

**Prototype:** V231 `home` L28938-28944 in `tableros-astra` L28790-28993. Deliberate differences: the parity table "V231's five boards".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Inicio ejecutivo" from the rail ("Tableros") or the boards' tabs |
| 2 | Web | Sends `GET /api/v1/reports/dashboard`, with `?year=` and `?month=` as the filter "Ejercicio" and "Período" say (`?anio=`, `?mes=` in the URL; no parameter for the current year's whole) |
| 3 | System | Validates the parameters (BR-REP-024). In one read-only transaction (one snapshot), for each part the session's permissions allow (BR-REP-008), computes it as the table "The parts" says; a part the session may not read is not computed at all |
| 4 | System | Answers `200` |
| 5 | Web | Shows the filter, the four tiles to the boards (for `report.read`), the tiles "Ventas netas", "Resultado operativo", "Saldo de clientes" and "Saldo de proveedores" that came back, the card "Ventas y resultado por mes" (`report.read`) and "Resumen por línea de negocio" (Línea de negocio, Ventas netas, Costo de ventas, Gastos operativos, Resultado operativo, Margen, "Total"; each line's name opens the matrix filtered to it) |

#### Error Flows

**E1: Invalid period** (at Step 3) [api] `QUERY_PARAM_INVALID` (BR-REP-024)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `400` with `params.param` `year` when it is not an integer, is before 2026 or after the current year; `month` when it is not an integer from 1 to 12 or its month starts after today; the parameter's name for an unknown one (`asOf` included since the revision) |

**E2: Not signed in** [api] `AUTH_UNAUTHENTICATED`: `401`, as every authenticated request (UseCase-AUTH.md).

#### Alternative Flows

**A1: A user who may read none of the parts** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `200` with every part `null` (a cashier holding `sale.read` gets the receivables only, and so on) |
| 2 | Web | Shows the parts it got. With none, it says the profile reads none of the board's figures (`reporting.home.noFigures`). A user who reads none of its parts has no "Inicio ejecutivo" in the rail (opened by its address, the page says the same) |

**A2: A year not opened** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The year has no periods: `results` and `byLine` at 0 with every margin `null`; the subledgers' parts answer as usual |

**A3: An earlier period** (at Step 5)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Picks a past year or month |
| 2 | Web | Sends it and shows every part for that range; "Saldo de clientes" and "Saldo de proveedores" then say "Antigüedad al {fecha}", since they come from the agings at the range's end; with `todayOnly` the page says "Algunas cifras solo se muestran a la fecha de hoy." |

**A4: Print** (at Step 5; the user's decision of 2026-12-08, ADR-0024 stage 5c)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Imprimir / PDF" in the boards' frame (once the figures are in) |
| 2 | Web | Reads the company's legal name and NIT (UC-ORG-001; the name in the system while the profile cannot be read) and prints landscape (V231 L28645-28653): the heading (the company, its NIT, "Inicio ejecutivo", the period, "PRELIMINAR" while the answer is preliminary) and the parts on screen; the filter, the tiles to the boards and the links are not on paper |

#### API Endpoint

`GET /api/v1/reports/dashboard`: `@AuthenticatedOnly`, synchronous, read-only, not a list.

- **Parameters:** `year` (optional, integer, default the current year), `month` (optional, 1 to 12). Nothing else (`asOf` is refused since the revision). No `If-Match`, no `Idempotency-Key` (a read).
- **Answer:** `year`, `month` (or `null`), `from`, `to` (the range, `to` cut at today), `preliminary`, `todayOnly`, and four parts, each an object or `null` when the session may not read it (BR-REP-008; every field present, `API_CONVENTIONS.md` section 1):
  - `results`: `{ netSales, costOfSales, grossProfit, operatingExpenses, operatingResult, result, grossMarginBp, operatingMarginBp, netMarginBp }`, the shared shape of UC-REP-005 and UC-REP-009;
  - `receivables`, `payables`: `{ amount, source }`, `source` `STORED` (at today) or `AGING` (before);
  - `byLine`: UC-REP-008's table.

  Amounts in cents. Each margin is a figure `{ value, level }`: `value` an integer in basis points or `null`, `level` `GOOD`, `WARNING`, `BAD` or `null` (always `null` for the operating margin, BR-REP-007).
- **Counts:** none. The figures are stored balances (C-001, C-004, C-005) plus at most two months of lines; the by-line table is the matrix's read ("Entities", "Slice 18b").

**Sample Response** `200`, for a user with `report.read` and `sale.read` only

```json
{ "year": 2026, "month": null, "from": "2026-01-01", "to": "2026-12-08", "preliminary": true, "todayOnly": false,
  "results": { "netSales": 5000000, "costOfSales": 3200000, "grossProfit": 1800000, "operatingExpenses": 1100000,
               "operatingResult": 700000, "result": 690000, "grossMarginBp": { "value": 3600, "level": "GOOD" },
               "operatingMarginBp": { "value": 1400, "level": null }, "netMarginBp": { "value": 1380, "level": "GOOD" } },
  "receivables": { "amount": 450000, "source": "STORED" },
  "payables": null,
  "byLine": { "rows": [], "total": { "netSales": 5000000, "costOfSales": 3200000, "operatingExpenses": 1100000,
              "operatingResult": 700000, "operatingMarginBp": 1400 } } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `QUERY_PARAM_INVALID` (400).

#### Test Cases

The api tests live in `reporting`. They post through the modules' APIs (entries, sales, receipts, invoices, payments, transfers) and compare with the reports these figures repeat.

**Revision of slice 18b (stage 3, built 2026-12-09).** The cases below test the contract revised to the board's period (BR-REP-024): `year` and `month` in place of `asOf`, `results` over the range with the operating figures, `receivables`, `payables` and `byLine`. Liquidity (TC-REP-003-03), cash (TC-REP-003-06) and the stock's value (TC-REP-003-08) left "Inicio ejecutivo" for UC-REP-009 and UC-REP-008; their cases are UC-REP-009's and UC-REP-008's (`BoardsApiTest`), and the ids stay unused here, never reused.

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-REP-003-01 | "Inicio ejecutivo" on screen | The demo company with sales and invoices; signed in as `ADMIN` | Sign in; open "Inicio ejecutivo" from the menu; then choose a month in the filter | The landing is the splash (ADR-0024); "Inicio ejecutivo" has the filter "Ejercicio" and "Período", "Resultado del período", "Resultado por línea de negocio", "Cuentas por cobrar" and "Cuentas por pagar", the card "Ventas y resultado por mes" and the links to the other boards, and neither "Por atender" nor "Su sesión"; then the figures of that month | The tag "Preliminar"; the period in the URL (`?anio=`, `?mes=`) and carried to the other tabs; "Ver estado de resultados" opens UC-FIN-004 | e2e |
| TC-REP-003-02 | The results equal the income statement over the year to today and over a month | This year: sales, a discount, a cost of sales, an expense, a financial expense, other income, a voided expense entry; entries dated the 10th and the 20th of this month | No parameters; `month=3`; then the clock at the 15th, `month` this month | `200` | `netSales`, `costOfSales`, `operatingExpenses`, `operatingResult` and `result` equal UC-FIN-004's from January to this month, to the cent; for March, its March. At the 15th the range stops there and the cost of the 20th is not in. `byLine.total.netSales` equals `results.netSales`. The margins are the integer formulas of BR-REP-006 | api |
| TC-REP-003-03 | The year's results do not carry last year; a year not reached is refused | A sale last year; this year's capital entry | `GET`; `year` next year | `200`; `400` | `results.netSales` 0; `400 QUERY_PARAM_INVALID` naming `year` | api |
| TC-REP-003-04 | Basis points, empty figures and levels | Net sales of 3 with a gross profit of 2; then net returns above sales | `GET` each time | `200` | `grossMarginBp` 6667 (half away from zero); with net sales below 0 both margins `{ value: null, level: null }`; JSON numbers are integers | api |
| TC-REP-003-05 | Each part only for its reader (BR-REP-008) | Users with the seeded profiles `VENTAS_AUX`, `COMPRAS_AUX`, `LOG_GER`, `TESORERIA`, `FIN_GER`; a custom profile with `stock.read` only; a user with no permission | `GET` as each | `200` for every one | `VENTAS_AUX`: `receivables` only. `COMPRAS_AUX` and `LOG_GER`: `payables` only. `TESORERIA` and `FIN_GER`: `results`, `receivables`, `payables` and `byLine`. `stock.read` only: none. No permission: every part `null`, never 0 | api |
| TC-REP-003-06 | (Removed 2026-12-09: cash left "Inicio ejecutivo"; see UC-REP-008 and UC-REP-009, TC-REP-008-03) | | | | | |
| TC-REP-003-07 | Receivables and payables at today and at the end of an earlier month | Credit sales, a receipt and its void; supplier invoices; a receipt and an invoice dated after the end of last month; a `FIN_GER` user and a `LOG_GER` user (`supplier_invoice.read` without `payment.read`) | No parameters; then last month; as each | `200` | Today: the sum of the stored balances, equal to UC-SAL-006's and UC-PAY-005's totals, `source` `STORED`. At last month's end: their totals then, the later receipt not subtracted, `source` `AGING`. `LOG_GER`: `payables` today, `null` for last month, `todayOnly` true | api |
| TC-REP-003-08 | (Removed 2026-12-09: the stock's value left "Inicio ejecutivo"; see UC-REP-008, TC-REP-008-02) | | | | | |
| TC-REP-003-09 | A year not opened | A company whose year has no periods; then a company with last year's books and this year not opened | `GET` | `200` | `results` and `byLine` at 0, every margin `null`; the subledgers' parts as usual | api |
| TC-REP-003-10 | Invalid parameters | none | `year` 2025, next year, `x`, empty; `month` 0, 13, `x`, a month that starts after today; `asOf` (retired); `sort=amount`; no session | `400 QUERY_PARAM_INVALID` with `params.param` naming each; `401 AUTH_UNAUTHENTICATED` | No parameters answer the year to today | api |
| TC-REP-003-11 | Tenant isolation | Entries, sales and invoices in tenants A and B | `GET` as a `FIN_GER` of B | `200` | Every figure is B's; A's movements change none of them | api |
| TC-REP-003-12 | The monthly chart on "Inicio ejecutivo" (slice 11b) | The demo company with income this year; signed in as `FIN_GER`, then as a cashier (`CAJERO`, no `report.read`) | Open "Inicio ejecutivo"; move along the columns with the keyboard; "Ver tabla"; choose an earlier date; sign in as the cashier | `FIN_GER`: the card "Ventas y resultado por mes" with the tag "Preliminar" in its head, a column per month from January to the current month and the result's line; the focused month's tooltip gives its net sales and result; the table view's "Total" equals the tiles "Ventas netas" and "Resultado"; at the earlier date the months stop at that date's month, cut at the date, which marks it under its column ("dic*") and says where it stops in the caption ("*dic: hasta el 1"). The cashier: no card | No request to `/api/v1/reports/monthly-results` for the cashier; the chart's loading or failure leaves the tiles shown | e2e |
| TC-REP-003-13 | The budget on the monthly card (slice 18d) | The current year's version in force a modification of its original, made and approved in the spec (the e2e stack seeds no budget); signed in as `FIN_GER`, then as the treasurer (`report.read`, no `budget.read`) | Open "Inicio ejecutivo"; "Ver tabla" | The legend "Ventas netas", "Presupuesto ventas", "Resultado", "Presupuesto resultado"; outlined columns and one dashed line | The table's columns Mes, Ventas netas, Presupuesto ventas, Resultado, Presupuesto resultado, each month as UC-REP-007 answers it; the treasurer's card with the actual alone | e2e |

---
