### UC-REP-009: Gerencia

**Goal:** The manager reads the company's liquidity, its margins and its financial position for a year or a month, each figure with its level and what that level means.

**Description:** The board "Gerencia" (`/tableros/gerencia`). The page needs `report.read`; cash, receivables and payables are also cut by their own codes (BR-REP-008). Over the board's range (BR-REP-024):

- **The tiles:** "Liquidez corriente" and "Prueba ácida" (`liquidity.currentRatio`, `.quickRatio`, with `currentAssets`, `inventories`, `currentLiabilities`: UC-REP-003's former liquidity, BR-REP-006, at the range's end), "Caja y bancos" (`cashAndBanks`, as UC-REP-008, `bank.read` and `report.read`) and "Resultado antes de impuestos" (`results.result`).
- **"Rentabilidad por línea de negocio":** `byLine`, as UC-REP-008.
- **"Situación financiera al corte"** (`position`): Activo (`assets`, UC-FIN-005's `totalAssets`), Pasivo (`liabilities`, its current and non-current liabilities), Patrimonio y resultados acumulados (`equity`, its equity groups plus the year's and the earlier years' results, so `assets` = `liabilities` + `equity` when the books balance), all at the range's end, `report.read` (BR-REP-013); then Cuentas por cobrar a clientes (`receivables`, `sale.read`) and Cuentas por pagar a proveedores (`payables`, `supplier_invoice.read`, before today also `payment.read`), as UC-REP-003's.
- **"Resultados del período"** (`results`): Ventas netas, Utilidad bruta, Margen bruto (with its level), Resultado operativo, Margen operativo (no level, BR-REP-007), Resultado antes de impuestos and Margen neto (with its level).
- **Each figure with a level** (the two ratios and the gross and net margins) shows its interpretation (BR-REP-013): a fixed text per figure and level in the web's translations (`reporting.management.reading.<figure>.<level>`), the level from the server. A figure with no level shows none.
- The links "Estado de resultados" (UC-FIN-004 for the range) and "Balance general" (UC-FIN-005 at the range's end's month), not printed.

`todayOnly` is `true` when the range ends before today and the payables (without `payment.read`) are `null` there although the session reads them at today, as UC-REP-003.

| Field | Value |
|---|---|
| Primary Actor | Books reader |
| Trigger | Opens "Gerencia", changes the year or the month, or prints |

**Preconditions:** Permission `report.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-REP-013, BR-REP-024, BR-REP-006, BR-REP-007, BR-REP-008, BR-REP-023, BR-FIN-004, BR-FIN-005, BR-FIN-007, BR-SAL-021, BR-PAY-007, BR-APR-005

**Prototype:** V231 `manager` L28926-28931; V136 `VISTAS.gerencia` L5585-5620 (the interpretation column). Deliberate differences: the parity table "V231's five boards".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Gerencia" |
| 2 | Web | Sends `GET /api/v1/reports/management?year=2026` (and `&month=`) |
| 3 | System | Validates the parameters (BR-REP-024). In one read-only transaction, reads the ledger's balances of the range and at its end once, cuts them with the income statement's and the balance sheet's own code (`StatementService.income`, `StatementService.sheet`), computes the ratios and margins with their levels (BR-REP-006, BR-REP-007), and each part the session may read |
| 4 | System | Answers `200` |
| 5 | Web | Shows the four tiles (each ratio "1.20" with its level as a status tag and its interpretation under it), "Rentabilidad por línea de negocio", "Situación financiera al corte", "Resultados del período" (each level's interpretation beside its figure) and the two links |

#### Error Flows

Beyond the common error flows of `UseCase-FIN.md`:

**E1: Invalid period** (at Step 3) [api] `QUERY_PARAM_INVALID` (BR-REP-024): as UC-REP-008 E1.

#### Alternative Flows

**A1: A year not opened** (at Step 3): as UC-REP-008 A1; the ratios carry the earlier years' balances, `null` for a company with none.

**A2: An earlier range** (at Step 5): a past year or month; the receivables and payables then come from their agings at the range's end ("Antigüedad al {fecha}"), and with `todayOnly` the page says "Algunas cifras solo se muestran a la fecha de hoy." as UC-REP-003.

**A3: Print** (at Step 5): "Imprimir / PDF", landscape, as UC-REP-008 A2; the interpretations print, the links do not.

#### API Endpoint

`GET /api/v1/reports/management`: synchronous, read-only, not a list.

- **Parameters:** `year`, `month`, as UC-REP-008.
- **Answer:** `year`, `month`, `from`, `to`, `preliminary`, `todayOnly`, `liquidity` `{ currentAssets, inventories, currentLiabilities, currentRatio, quickRatio }`, `cashAndBanks`, `results` `{ netSales, costOfSales, grossProfit, operatingExpenses, operatingResult, result, grossMarginBp, operatingMarginBp, netMarginBp }` (each margin a figure `{ value, level }`, the operating margin's `level` always `null`), `byLine`, `position` `{ assets, liabilities, equity }`, `receivables`, `payables`. A part the session may not read is `null`.
- **Counts:** none. Stored balances (C-001) and at most two months of lines, the subledgers' totals through their owners.

**Sample Response** `200`, shortened

```json
{ "year": 2026, "month": 11, "from": "2026-11-01", "to": "2026-11-30", "preliminary": true, "todayOnly": false,
  "liquidity": { "currentAssets": 2600000, "inventories": 900000, "currentLiabilities": 2000000,
                 "currentRatio": { "value": 13000, "level": "GOOD" }, "quickRatio": { "value": 8500, "level": "GOOD" } },
  "cashAndBanks": { "amount": 1250000, "accounts": 14 },
  "results": { "netSales": 500000, "costOfSales": 320000, "grossProfit": 180000, "operatingExpenses": 110000,
               "operatingResult": 70000, "result": 68000, "grossMarginBp": { "value": 3600, "level": "GOOD" },
               "operatingMarginBp": { "value": 1400, "level": null }, "netMarginBp": { "value": 1360, "level": "GOOD" } },
  "byLine": { "rows": [], "total": { "netSales": 500000, "costOfSales": 320000, "operatingExpenses": 110000,
              "operatingResult": 70000, "operatingMarginBp": 1400 } },
  "position": { "assets": 6100000, "liabilities": 2400000, "equity": 3700000 },
  "receivables": { "amount": 450000, "source": "AGING" }, "payables": { "amount": 300000, "source": "AGING" } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-REP-009-01 | "Gerencia" on screen | The demo company; signed in as `FIN_GER` | Open the board; choose last month | The four tiles with their levels and interpretations, the three sections, the links | The margin without a level shows no interpretation; "Estado de resultados" opens UC-FIN-004 | e2e |
| TC-REP-009-02 | The position equals the balance sheet | Balances on assets, liabilities and equity last year and this year; a result last year and this year | The month that just closed | `200` | `assets` equals UC-FIN-005's `totalAssets` at that month; `liabilities` + `equity` its `totalLiabilitiesAndEquity`; `equity` includes both years' results | api |
| TC-REP-009-03 | The results and their levels | Sales, costs, expenses, a financial expense and other income in the range | `GET` | `200` | `results` equal UC-FIN-004's `NET_SALES`, `GROSS_PROFIT`, `OPERATING_RESULT` and `RESULT_BEFORE_TAX`; the margins the integer formulas; `operatingMarginBp.level` `null` while its value is not; the ratios as UC-REP-003's former liquidity | api |
| TC-REP-009-04 | Who reads each part | `FIN_GER`; a profile with `report.read` only; one with `report.read` and `supplier_invoice.read` without `payment.read` | The current year; then last month | `200` | `FIN_GER`: every part. `report.read` only: `cashAndBanks`, `receivables`, `payables` `null`, never 0. Without `payment.read`: `payables` at today, `null` for last month with `todayOnly` true | api |
| TC-REP-009-05 | Permission, parameters and tenant isolation | Tenants A and B; a user without `report.read` | `GET` as a reader of B; `month=13`; as the user | B's figures only; `400 QUERY_PARAM_INVALID`; `403 AUTH_FORBIDDEN` | | api |
| TC-REP-009-06 | The payables count the suppliers from abroad (slice T-SUP) | A local supplier's posted invoice; an `EXTERIOR` supplier with a stored balance (its invoice cannot be recorded yet, `PAY_FOREIGN_SUPPLIER_NOT_AVAILABLE`, so the fixture writes the balance row its trigger would) | `GET` at today, as a holder of `report.read` and `supplier_invoice.read` | `200` | `payables.amount` is both balances, `source` `STORED`, whatever the account (`SUPPLIERS` or `SUPPLIERS_FOREIGN`) the invoices credit (F-2 a); UC-REP-003's `payables` the same | api |

---
