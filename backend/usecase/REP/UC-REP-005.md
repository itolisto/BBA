### UC-REP-005: Board view of a year ("Junta directiva")

**Goal:** The finance manager prepares the board's view of a year or one of its months: its sales and operating result, each business line's part, how the years compare and where the sales came from by region, on screen and printed.

**Revision 2026-12-08 (slice 18b, V231 round 7: N-16 a, F-3 b, F-4 c; the 18b list):** the board takes V231's content (`board` L28898-28910). It reads a year and an optional month (BR-REP-024); with a month, each year's card shows that month. The cards are net sales, the operating result and margin, and the budget (18d's, as built: `budget`, BR-REP-021). The table by business line is new. The regions show their net sales (F-3 b). The ratios and margins with levels (`kpis`) leave for "Gerencia" (UC-REP-009).

**Description:** For a fiscal year Y (the current one by default) and an optional month m, over the board's range (BR-REP-024), the answer has these parts:

- **`results`:** UC-REP-003's results shape over the range: `netSales`, `operatingResult` and `operatingMarginBp` (no level, BR-REP-007) on the cards, with the other figures beside them.
- **`budget`** (the cards' "Presupuesto de ingresos", V231 L28900) (since slice 18d, BR-REP-021; only for a holder of `budget.read`, else `null`, BR-REP-008): the tile "Presupuesto de ventas netas". `annual`, the net sales of Y's budget in force (its lines of family 41 less those of the contra accounts under 4110105 and 4110205); `toDate`, the same from January to `asOf`'s month, that month whole (for a past year `asOf` is December 31, so `toDate` = `annual`); `actual`, `kpis.results.netSales`, which is Y's year card's `netSales` (0 when Y is not opened, A1) (net sales on both sides, the user's decision 2 of the 18d list; other income on neither); `variation` = `actual` − `toDate`; `executionBp` = `actual` ÷ `annual` in basis points, rounded half away from zero, `null` when `annual` is 0 or below; `original`, the original's `annual` (per cell since V270, T-BUD B2, BR-REP-017: each net-sales cell in the first approved version that carried it), `null` when the version in force is the original (BR-REP-017); `versionNumber`, the version in force's number. Read in the board's snapshot: the version in force when the read runs, so a modification approved later restates a past year's tile.
- **`byLine`:** UC-REP-008's table by business line, "Desempeño por línea de negocio".
- **`years`:** for each fiscal year the company has opened (it has periods, UC-PER-002) from 2026 up to Y, at most the last five: its net sales, its operating result and its operating margin (BR-REP-006), over the same window as Y's range: the whole year, or the month m of that year. A past year's window is whole; the current year's is cut at today. A year's figures are the income statement's (UC-FIN-004) over its window, from the stored balances, plus the current month's lines dated on or before today. "Comparativo por ejercicio".
- **`regions`:** UC-REP-002's answer for `kind=regions` over the range's whole months: January to December for a past year, January to the current month for the current one, or the month m alone. The rows are the regions and "Sin asignar" ("Sin región asignada" on this board), each with its net sales (`netSales`, BR-REP-005 as revised), its income and its share, and the totals. "Ingresos por región" shows Región, Ventas netas and Participación, the share of the net sales computed by the web from `netSales` over `totals.netSales` (the row's `incomeShareBp` is UC-REP-002's share of the income).

The current month's regions run to the month's end while the other parts stop at today, as before; the screen says "Cifras al {fecha}". Preliminary, as the statements are.

| Field | Value |
|---|---|
| Primary Actor | Books reader |
| Trigger | Opens "Junta Directiva" (the boards' tab), changes the year or the month, or prints |

**Preconditions:** Permission `report.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-REP-024, BR-REP-006, BR-REP-007, BR-REP-005, BR-REP-023, BR-FIN-004, BR-FIN-007, BR-APR-005, BR-REP-021, BR-REP-017, BR-REP-008 (the `budget` part only for `budget.read`)

**Prototype:** V231 `board` L28898-28910 in `tableros-astra` L28790-28993; before it `bbafBoard` L4053-4077, `bbafStats` L4042-4051 (V52). Deliberate differences: the parity tables "V231's five boards" and "Junta Directiva".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Junta Directiva"; the year is the current one in `America/Guatemala`, the whole year |
| 2 | Web | Sends `GET /api/v1/reports/board?year=2026` (and `&month=` with a month chosen) |
| 3 | System | Validates the parameters (BR-REP-024). In one read-only transaction (one snapshot), reads the company's opened years from 2026 to Y (`accounting_period`), keeps the last five, sums each year's window into the sections of BR-FIN-004, reads the range's results and the table by business line as UC-REP-008 does, runs UC-REP-002's statement for the regions over the range's whole months, and, for a holder of `budget.read`, reads Y's version in force and its original with their lines and computes `budget` (BR-REP-021, as slice 18d built it) |
| 4 | System | Answers `200` |
| 5 | Web | Shows the filter "Ejercicio" and "Período" (`?anio=`, `?mes=`), the tag "Preliminar", the cards "Ventas netas", "Resultado operativo", "Margen operativo" and, when `budget` came back, "Presupuesto de ingresos"; then "Desempeño por línea de negocio" (as UC-REP-008, each line's name opening the matrix), "Comparativo por ejercicio" (Ejercicio, Ventas netas, Resultado operativo, Margen; oldest first, "—" for an empty margin) and "Ingresos por región" (Región, Ventas netas, Participación; "Sin región asignada" last; "Total"). Since slice 11b, the charts: "Ventas y resultado por mes" for the range (UC-REP-007 at the range's end, a request of its own), "Comparación de años" beside the years (net sales and operating result per year; drawn only from two years, one year would be a single bar, UX audit REP-10), and "Ingresos por región" beside the regions (ranked bars of each row's net sales). The three print with the board. Since slice 18d (designed 2026-12-08), for a holder of `budget.read`, the tile "Presupuesto de ventas netas" (as built, a card in "Indicadores", after "Liquidez"): the annual amount, "Ejecución {x} %", "Variación al {mes}: Q…" in the success tone when at or above the budget to date and the error tone below, "Original: Q…" when it differs; the monthly card draws the budget (UC-REP-007) ("Web of slice 18d") |

#### Error Flows

Beyond the common error flows of `UseCase-FIN.md` ("Common to every report": `AUTH_FORBIDDEN` with `report.read`):

**E1: Invalid period** (at Step 3) [api] `QUERY_PARAM_INVALID` (BR-REP-024)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `400` with `params.param` `year` when it is not an integer, is before 2026, or is after the current year; `month` when it is not an integer from 1 to 12 or its month starts after today; with `params.param` naming it when the request has an unknown parameter |

#### Alternative Flows

**A1: A year not opened** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Y has no periods: `years` holds only the opened years before it (none before 2026), `regions` answers as UC-REP-002's A1 (every active region and "Sin asignar" at zero), `results` and `byLine` at zero with every margin `null` |

**A2: Print** (at Step 5)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Imprimir / PDF" in the boards' frame (ADR-0024 stage 5b: the frame's button runs the board's own print) |
| 2 | Web | Prints landscape (V231 L28645-28653): the company, "Junta Directiva", the period, "PRELIMINAR", the cards and the sections; the filter and the links are not on paper; no request beyond the read |

**A3: The budget tile** (at Step 3; slice 18d, BR-REP-021, BR-REP-008)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Without `budget.read`, `budget` is `null` and nothing of the budget is read; the web shows no tile |
| 2 | System | With `budget.read` and no approved version for Y (none ever approved, only drafts, or a year with no periods), `budget` carries `actual` and `versionNumber` `null` with `annual`, `toDate`, `variation`, `executionBp` and `original` `null`; the web's tile says "Sin presupuesto" with the actual. So a `null` part means the person may not read it, never that there is no budget |

#### API Endpoint

`GET /api/v1/reports/board`: synchronous, read-only, not a list.

- **Parameters:** `year` (optional, integer, default the current year), `month` (optional, 1 to 12). **Filter whitelist:** those two. No sort, no pagination. No `If-Match`, no `Idempotency-Key`.
- **Answer:** `year`, `month` (or `null`), `from`, `to` (the range, `to` cut at today), `preliminary`, and:
  - `results`: UC-REP-003's shape;
  - `budget` (slice 18d): `{ versionNumber, annual, toDate, actual, variation, executionBp, original }`, cents and basis points, every field but `actual` nullable (A3), or `null` without `budget.read`;
  - `byLine`: UC-REP-008's table;
  - `years`: `[{ year, from, to, netSales, operatingResult, operatingMarginBp }]`, oldest first, `from` and `to` dates (`YYYY-MM-DD`), `operatingMarginBp` a figure with no level;
  - `regions`: UC-REP-002's answer for its whole months `{ kind, from, to, preliminary, rows, totals }` (`from`, `to` as `YYYY-MM`), with `netSales` on each row and in `totals`.
- **Counts:** none. Stored balances (C-001), at most one month of lines, and UC-REP-002's lines for the regions and the matrix's for the table by business line (their plans, "Entities"); the budget's two versions by their unique indexes and their lines by the primary key ("Slice 18d").

**Sample Response** `200`, shortened

```json
{ "year": 2026, "month": null, "from": "2026-01-01", "to": "2026-12-08", "preliminary": true,
  "results": { "netSales": 5000000, "costOfSales": 3200000, "grossProfit": 1800000, "operatingExpenses": 1100000,
               "operatingResult": 700000, "result": 690000, "grossMarginBp": { "value": 3600, "level": "GOOD" },
               "operatingMarginBp": { "value": 1400, "level": null }, "netMarginBp": { "value": 1380, "level": "GOOD" } },
  "budget": null,
  "byLine": { "rows": [], "total": { "netSales": 5000000, "costOfSales": 3200000, "operatingExpenses": 1100000,
              "operatingResult": 700000, "operatingMarginBp": 1400 } },
  "years": [ { "year": 2026, "from": "2026-01-01", "to": "2026-12-08", "netSales": 5000000, "operatingResult": 700000,
               "operatingMarginBp": { "value": 1400, "level": null } } ],
  "regions": { "kind": "regions", "from": "2026-01", "to": "2026-12", "preliminary": true,
               "rows": [ { "value": { "id": "0193a5c2-…", "code": "01", "name": "Región Metropolitana", "active": true },
                           "netSales": 4000000, "income": 4000000, "cost": 2500000, "expenses": 900000, "financial": 0,
                           "result": 600000, "incomeShareBp": 8000 } ],
               "totals": { "netSales": 5000000, "income": 5000000, "cost": 3200000, "expenses": 1100000, "financial": 0,
                           "result": 700000 } } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400).

#### Test Cases

**Revision of slice 18b.** The cases below test the contract of slice 11a-2 as built; slice 18b's stage 3 revises them with their tests (the period, the operating figures, `budget`, `byLine`, the years' window and the regions' net sales).

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-REP-005-01 | Board on screen and in print | The demo company's year with sales on branches of two regions; signed in as `FIN_GER` | Open "Junta directiva"; print | The year's card, the regions with "GRAN TOTAL", the key figures with their levels | The tag "Preliminar"; the year in the URL; the print layout shows the company, the year and "PRELIMINAR" | e2e |
| TC-REP-005-02 | The years, the range's results and a month chosen | Periods of 2026 and 2027 opened, the clock in November 2027; sales and costs in both | `year=2027`; `year=2026`; `year=2027&month=3`; `month=11` | `200` | `years` 2026 (January 1 to December 31) and 2027 (to today), each equal to UC-FIN-004's net sales and operating result over the window; `results` equal UC-REP-003's; with a month, each year's card is that month and the range the month's, the current month cut at today; `operatingMarginBp` has no level | api |
| TC-REP-005-03 | Regions equal the result by dimension | Income on branches of two regions and with no branch | `GET` | `200` | `regions` equals UC-REP-002's answer for `kind=regions` over the year's whole months: rows, shares and totals. Its `totals.income` equals the year card's `netSales` + `otherIncome` for a past year, and for the current year when no line is dated after today (a sale dated after today shows the difference: in the regions, not in the card) | api |
| TC-REP-005-04 | At most five years, from 2026 | Every year 2026 to 2032 opened, the clock in 2032 | `year=2032`; `year=2029` | `200` | 2028 to 2032; then 2026 to 2029 | api |
| TC-REP-005-05 | Parameters and a year not opened | 2026 opened; the clock in 2027, 2027 not opened | No parameters; `year=2025`; `year=2028`; `year=x`; `month=0`, `13`, `x`, a month starting after today; `sort=year` | No parameters give 2027 (A1: `years` holds 2026 only, `results` at 0); each other `400 QUERY_PARAM_INVALID` naming the parameter | api |
| TC-REP-005-06 | Permission and tenant isolation | Figures in tenants A and B; a user without `report.read` | `GET` as a reader of B; as the user | B's figures only; `403 AUTH_FORBIDDEN` with `params.permission` `report.read` | A's regions never appear | api |
| TC-REP-005-07 | The board's charts (slice 11b) | As TC-REP-005-01 | Open "Junta directiva"; "Ver tabla" on each chart; print | "Ventas y resultado por mes" with a column per month to the current one and the tag "Preliminar" in its head; "Comparación de años" with the year's net sales and result; "Ingresos por región" with a bar per region and "Sin asignar", the largest first | Each table view holds the figures of what it charts: the years' equal the year cards, the regions' income and share equal the regions table, the months' "Total" equals the year card's net sales and result; the three charts print with the board, the monthly card with its tag | e2e |
| TC-REP-005-08 | The budget tile on the board (slice 18d) | As TC-REP-003-13 | Open "Junta directiva" of the current year as `FIN_GER`; then as the treasurer | The card "Presupuesto de ventas netas" with "Versión {n} en vigor" | Its annual amount, execution, actual, budget and variation to the date's month, the judgement "A favor" or "En contra" and the original, each as UC-REP-005's `budget`; the treasurer's board without the card | e2e |
| TC-REP-005-09 | The tile's figures (slice 18d) | The clock on 2026-11-17; a version in force with a sales line of 1 200.00 a month, a discount line of 100.00 a month and an other-income line; sales, a discount and other income posted in several months and one sale dated after today | `GET` as a holder of `report.read` and `budget.read` | `200` | `annual` = 12 × (1 200.00 − 100.00); `toDate` = 11 × that (November whole); `actual` = the year card's `netSales`, the sale after today in neither; `variation` = `actual` − `toDate`; `executionBp` = `actual` ÷ `annual` rounded half away from zero; other income on neither side; `original` `null`, `versionNumber` 1 | api |
| TC-REP-005-10 | A past year, a modification and no version (slice 18d) | 2026 and 2027 opened, the clock in 2027; 2026's version 1 approved, then version 2 replacing it; 2027 with a draft only; a holder of `report.read` alone | `year=2026`; `year=2027`; `year=2026` as the holder of `report.read` alone | `200` | 2026: `toDate` = `annual` (December 31), version 2's figures with `original` version 1's annual; 2027: `versionNumber` and the budget figures `null`, `actual` the year card's; the holder of `report.read` alone: `budget` `null` | api |

---
