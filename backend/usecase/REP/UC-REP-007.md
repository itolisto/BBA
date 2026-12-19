### UC-REP-007: Results month by month ("Resultados mensuales")

**Goal:** The finance manager and the board see how the year went month by month: each month's net sales, costs, expenses and result, adding up to the year's figures.

**Description:** At a date `asOf`, today in `America/Guatemala` by default, of fiscal year Y, the answer lists every month from January of Y to `asOf`'s month, in calendar order. Each month carries the sections of BR-FIN-004 over the entries dated in it on or before `asOf`, posted and voided alike (BR-FIN-001), computed as UC-FIN-004 computes them (BR-REP-011):

| Field | Sections of UC-FIN-004 | Sign |
|---|---|---|
| `netSales` | `NET_SALES`: family 41 less the discount accounts under 4110105 and 4110205 | credit less debit |
| `costOfSales` | `COST_OF_SALES`: family 5 | debit less credit |
| `operatingExpenses` | `OPERATING_EXPENSES`: family 6 without the accounts under 6130101 and 6130102 | debit less credit |
| `otherIncome` | `OTHER_INCOME`: family 4 outside 41 | credit less debit |
| `financial` | `FINANCIAL_INCOME` − `FINANCIAL_EXPENSES`, as UC-REP-002's column | signed |
| `result` | `RESULT_BEFORE_TAX` = `netSales` − `costOfSales` − `operatingExpenses` + `otherIncome` + `financial` | signed |
| `grossProfit` (since slice 18b) | `GROSS_PROFIT` = `netSales` − `costOfSales`, for the Panel's "Evolución de la operación" (UC-REP-008) | signed |
| `operatingResult` (since slice 18b) | `OPERATING_RESULT` = `grossProfit` − `operatingExpenses` | signed |

A month before `asOf`'s is whole: its figures are the stored balances of its period (C-001), so they equal UC-FIN-004 for that month alone. `asOf`'s month runs from its first day to `asOf`: when `asOf` is not the month's last day, its figures are the month's lines dated on or before `asOf`, as UC-REP-003 reads them, so an entry dated after `asOf` in the same month is not counted (`to` says where the month stops). **`totals`** are the sums of the months, which equal, section by section and to the cent, the income statement of January 1 of Y to `asOf`: UC-REP-003's `results` at the same `asOf` (`netSales`, `costOfSales`, `operatingExpenses`, `result`), and UC-FIN-004 from January to `asOf`'s month when `asOf` is that month's last day. A month's figures may be negative (returns above sales, a month of expenses with no sales): they are signed integers in cents, never clipped. Preliminary, as the income statement is (BR-FIN-004 is Draft).

**The budget** (since slice 18d, BR-REP-021; the "no budget series" of 2026-12-01 superseded by c-112 b): for a holder of `budget.read`, each month also carries `budget`, `{ netSales, result }`, that month's figures in Y's budget in force, the month whole even when `asOf` cuts the actual (the user's decision 1 of the 18d list): `netSales` its lines of family 41 less those of the contra accounts under 4110105 and 4110205, `result` its lines cut by the same sections as the actual (net sales − cost of sales − operating expenses + other income + financial income under 6130102 − financial expenses under 6130101), every line in its own direction (BR-REP-014); `totals.budget` is the months' sums. `budget` is `null` on every month and on the totals without `budget.read` (BR-REP-008) and when Y has no approved version (A3): the card draws the series only when it comes. Read in the same snapshot as the actual: the version in force when the read runs.

**The parameter is a date, not a year.** The approval of 2026-12-01 wrote `?year`. The parameter is `asOf` (the coordinator's call, 2026-12-01) because the chart sits on two pages that cut at a date: "Inicio" at its `?fecha=`, whose "Ventas netas" and "Resultado" run from January 1 to that date (UC-REP-003), and "Junta directiva" at its own `asOf`, December 31 of a past year or today for the current one (UC-REP-005). A year alone could not stop the current month at an earlier date of "Inicio", so the months would not add up to its tile. The year is `asOf`'s year; the board passes December 31 of the year it shows (or nothing, for today).

**Served by** `reporting` (package `reporting.rep`), with the income statement's own computation: `FinData.balances` for a month's stored balances, `FinData.balancesAt`'s reading of a month's lines for `asOf`'s month, and `StatementService.income` for the sections (`reporting.fin`, the helpers UC-REP-003 shares since commit a455d7d), so each figure has one definition ("Entities", "Slice 11b").

| Field | Value |
|---|---|
| Primary Actor | Books reader |
| Trigger | Opens "Inicio ejecutivo" ("Inicio" until ADR-0024) or "Junta directiva" (the card "Ventas y resultado por mes"), changes the date or the year |

**Preconditions:** Permission `report.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-REP-011, BR-FIN-001, BR-FIN-004, BR-FIN-007, BR-APR-005, BR-REP-008 (the card of "Inicio ejecutivo" only for `report.read`; the budget only for `budget.read`), BR-REP-021

**Prototype:** `corrPanelDireccion` L4480 (the Panel de Dirección's monthly income and budget columns) and the dead `monthlySeries` L2626-2629. Deliberate differences: the parity table "Charts (slice 11b)".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Inicio ejecutivo" (or "Junta directiva") holding `report.read` |
| 2 | Web | Sends `GET /api/v1/reports/monthly-results`, with no `asOf` when the page's date is today (as UC-REP-003 step 2), else `?asOf=` with the page's date (on the board, December 31 of a past year) |
| 3 | System | Validates the parameter. In one read-only transaction (one snapshot), for each month of Y from January to `asOf`'s month, reads its stored balances (or, for `asOf`'s month cut before its end, its lines up to `asOf`) and cuts them into the sections of BR-FIN-004 with the income statement's code ("Entities") |
| 4 | System | Sums the months into `totals`; answers `200` |
| 5 | Web | Draws the card "Ventas y resultado por mes": a column of `netSales` per month and a line of `result`, one axis in GTQ, with "Ver tabla", and the tag "Preliminar" in its head while `preliminary` is `true` (UC-REP-003 and UC-REP-005; "Web of slice 11b"). Since slice 18d, when `budget` comes, the budgeted net sales as an outlined column beside each month's and the budgeted result as a dashed line, "Ver tabla" with their columns ("Web of slice 18d") |

#### Error Flows

Beyond the common error flows of `UseCase-FIN.md` ("Common to every report": `AUTH_FORBIDDEN` with `params.permission` `report.read`, BR-APR-005):

**E1: Invalid date** (at Step 3) [api] `QUERY_PARAM_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `400` with `params.param` `asOf` when it is not a date `YYYY-MM-DD`, is before 2026-01-01, or is after today in `America/Guatemala` (as UC-REP-003 E1); with `params.param` naming it when the request has an unknown parameter (`year` and `sort` included) |

**E2: Not signed in** [api] `AUTH_UNAUTHENTICATED`: `401`, as every authenticated request (UseCase-AUTH.md).

#### Alternative Flows

**A1: A year not opened** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Y has no periods (a company that has not opened it), so nothing is posted in it. Answers `200` with every month from January to `asOf`'s month at zero and `totals` at zero, as UC-REP-003 answers its `results` (A2) and UC-REP-002 its rows (A1) |
| 2 | Web | The card shows its empty state "Sin ventas ni resultados registrados en {año}." (every value 0, "Web of slice 11b") |

**A2: An earlier date** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | "Inicio" at an earlier date (UC-REP-003 A3), or the board of a past year, sends `?asOf=` |
| 2 | System | The months stop at that date's month, cut at the date; a past year's December 31 gives the twelve whole months |

**A3: No budget** (at Step 3; slice 18d, BR-REP-021, BR-REP-008)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Without `budget.read` nothing of the budget is read, and every `budget` is `null`; with it, every `budget` is `null` too when Y has no approved version. A month the version in force does not budget (lines at 0 that month) carries `budget` with zeros |
| 2 | Web | Draws no budget series and no budget columns in "Ver tabla"; the board's tile says which case it is (UC-REP-005 A3) |

#### API Endpoint

`GET /api/v1/reports/monthly-results`: synchronous, read-only, not a list and not paginated (at most twelve months, in calendar order; no sort parameter). No `If-Match`, no `Idempotency-Key` (a read). No CSV: the income statement (UC-FIN-004) has one per range.

- **Parameters:** `asOf` (optional, `YYYY-MM-DD`, default today in `America/Guatemala`, from 2026-01-01 to today). **Filter whitelist:** `asOf`.
- **Answer:** `asOf`, `year` (`asOf`'s), `preliminary` (`true` while BR-FIN-004 is Draft), `months` and `totals`.
  - `months`: `[{ month, from, to, netSales, costOfSales, grossProfit, operatingExpenses, operatingResult, otherIncome, financial, result, budget }]`, January first; `month` is `YYYY-MM`, `from` the month's first day and `to` its last day, or `asOf` for `asOf`'s month (dates `YYYY-MM-DD`).
  - `totals`: `{ from, to, netSales, costOfSales, grossProfit, operatingExpenses, operatingResult, otherIncome, financial, result, budget }`, `from` January 1 of Y and `to` `asOf`.
  - `budget` (slice 18d): `{ netSales, result }` in cents, or `null` (A3).

  Amounts in cents, integers, signed as the table above says.
- **Counts:** none. The months are the stored balances (C-001) of at most eleven whole periods plus at most one month of lines ("Entities", "Slice 11b"); the budget, the version in force by its unique index and its lines by the primary key ("Slice 18d").

**Sample Response** `200`, `asOf` 2026-03-17, shortened

```json
{ "asOf": "2026-03-17", "year": 2026, "preliminary": true,
  "months": [
    { "month": "2026-01", "from": "2026-01-01", "to": "2026-01-31", "netSales": 1800000, "costOfSales": 1150000,
      "operatingExpenses": 400000, "otherIncome": 0, "financial": -5000, "result": 245000 },
    { "month": "2026-02", "from": "2026-02-01", "to": "2026-02-28", "netSales": 1200000, "costOfSales": 800000,
      "operatingExpenses": 450000, "otherIncome": 10000, "financial": 0, "result": -40000 },
    { "month": "2026-03", "from": "2026-03-01", "to": "2026-03-17", "netSales": 900000, "costOfSales": 560000,
      "operatingExpenses": 210000, "otherIncome": 0, "financial": -2000, "result": 128000 } ],
  "totals": { "from": "2026-01-01", "to": "2026-03-17", "netSales": 3900000, "costOfSales": 2510000,
              "operatingExpenses": 1060000, "otherIncome": 10000, "financial": -7000, "result": 333000 } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400).

#### Test Cases

The api tests live in `reporting`. They post entries through the ledger's API (manual entries on the result accounts, and their voids) and compare with the reports these figures repeat. The charts that draw this answer are tested through their pages: TC-REP-003-12 ("Inicio") and TC-REP-005-07 ("Junta directiva").

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-REP-007-01 | The months add up to the income statement | This year, in January, February and April: sales, a sales discount, a cost of sales, an operating expense, a financial expense (under 6130101) and a financial income (under 6130102), other income (family 42); nothing in March; an entry of last year | `asOf` the last day of April; then UC-FIN-004 for January to April, and for each month alone | `200` with four months, March at zero | For each section, the sum of the months equals UC-FIN-004's for January to April to the cent: `netSales` its `NET_SALES`, `costOfSales` `COST_OF_SALES`, `operatingExpenses` `OPERATING_EXPENSES`, `otherIncome` `OTHER_INCOME`, `financial` `FINANCIAL_INCOME` − `FINANCIAL_EXPENSES`, `result` its `result`; each month equals UC-FIN-004 for that month alone; `totals` are the months' sums; every month's `result` = `netSales` − `costOfSales` − `operatingExpenses` + `otherIncome` + `financial`; last year's entry in no month (BR-FIN-007) | api |
| TC-REP-007-02 | The months add up to the home page's year | Entries in several months of this year (sales, a sales discount, a cost of sales, an operating expense, other income, a financial expense) and one of last year; a sale on the 3rd and a cost of sales on the 20th of this month; the clock on the 25th | `asOf` the 15th of this month; then UC-REP-003 at the same `asOf` | `200` | `totals.netSales`, `costOfSales`, `operatingExpenses` and `result` equal UC-REP-003's `results` at that date to the cent; `totals.from` January 1 | api |
| TC-REP-007-03 | The last month cut at the date | The clock on the 20th of March; entries dated March 10, March 15 and March 16 | `asOf=…-03-15`; then no `asOf`; then `asOf` the last day of February | `200` | At the 15th: three months, March's `to` the 15th, holding the entries of the 10th and the 15th, not the 16th's. With no `asOf`: today's date, March to the 20th, the 16th's entry counted. At February's end: two whole months, no March | api |
| TC-REP-007-04 | A month below zero | February: returns (a sales discount) and expenses above its sales | `asOf` the last day of February | `200` | February's `netSales` and `result` are negative integers; the totals still equal UC-FIN-004's; JSON numbers are integers | api |
| TC-REP-007-05 | A void and its reversal (BR-FIN-001) | An expense entry of January voided in February (the reversal on the entry's own date, UC-JRN-004); another expense entry of February; the clock on February's last day | `asOf` the last day of February (both months whole, read from their stored balances) | `200` | The voided entry and its reversal net to zero in January, as UC-FIN-004 for January counts them; February holds only its own expense | api |
| TC-REP-007-06 | A year not opened | A company with no period this year; another with last year's books and this year not opened | `GET` | `200` | Every month from January to today's month at zero, `totals` at zero (A1); last year's figures in none | api |
| TC-REP-007-07 | Invalid parameters | none | `asOf` tomorrow; `asOf=2025-12-31`; `asOf=2026-13-01`; `asOf=x`; `year=2026`; `sort=month` | `400 QUERY_PARAM_INVALID` six times | `params.param` `asOf` for the first four, then `year`, then `sort` | api |
| TC-REP-007-08 | Permission and session (BR-APR-005) | Users with each seeded profile; a user with no permission | `GET` as each; with no session | `200` for `ADMIN`, `CONTADOR`, `TESORERIA`, `FIN_GER`, `AUDITOR`; `403 AUTH_FORBIDDEN` with `params.permission` `report.read` for every other profile and the user with none; `401 AUTH_UNAUTHENTICATED` | Exactly the holders of `report.read`, the same as UC-REP-003's `results` tile (TC-REP-003-05) | api |
| TC-REP-007-09 | Tenant isolation | Entries in tenants A and B in the same months | `GET` as a reader of B | `200` | Every month and total is B's; A's entries change none of them | api |
| TC-REP-007-10 | The budget by month (slice 18d) | A version in force with lines on a sale, a discount under 4110105, a cost of sales, an operating expense, other income, a financial expense under 6130101 and a financial income under 6130102, months set apart; the clock on 2026-11-17; then a modification approved | `asOf` 2026-11-15 as a holder of `report.read` and `budget.read`; then again after the modification | `200` | Each month's `budget.netSales` = its sale line − its discount line; `budget.result` = net sales − cost − expense + other income + financial income − financial expense; November whole though the actual stops at the 15th; `totals.budget` the months' sums; after the modification, the new version's figures for every month | api |
| TC-REP-007-11 | No budget (slice 18d) | Entries this year; a holder of `report.read` alone and one with `budget.read` too; the year with a draft only, then with a version approved | `GET` as each | `200` | `report.read` alone: every `budget` `null`, even with a version approved; with `budget.read` and a draft only: every `budget` `null`; the actual's figures identical in the four answers | api |
| TC-REP-007-12 | Each month's gross profit and operating result (slice 18b) | Sales, costs and an operating expense in March and April | `asOf` April 30 | `200` | Each month's `grossProfit` and `operatingResult` are UC-FIN-004's `GROSS_PROFIT` and `OPERATING_RESULT` for that month; the totals' equal them for January to April | api |
| TC-REP-007-30 | An own chart (T-ASOC S1, V338:Q14, BR-FIN-004) | A company with scheme `OWN`, entries and an approved budget on its result accounts | `GET` the months and the budgeted statement | `200` | The months' sections and the budget's sections are the accounts' own, and each month's result equals the statement's | api (`OwnChartStatementsApiTest`) |

**As built (backend, 2026-12-01, slice 11b).** `reporting.rep.MonthlyResultsService` and `MonthlyResultsController` (`rep/MonthlyResults.kt`), `@RequiresPermission("report.read")`, no session argument; today read once per request by the controller and `asOf` checked by `RepQuery.asOf`, UC-REP-003's own check (the service refuses a date after today with the same `400 QUERY_PARAM_INVALID`, for a caller that skips the query; fix round of slice 11b, security I3). Each whole month is `FinData.balances(Y, m, m)` cut by `StatementService.income`; `asOf`'s month, when `asOf` is not its last day, is `FinData.monthLines(asOf)`, the read `FinData.balancesAt` already made, now a function of its own that `balancesAt` calls, so UC-REP-003 and this use case share one statement. `totals` are the months' sums. One read-only `REPEATABLE READ` transaction. The api tests TC-REP-007-01..09 are `rep.MonthlyResultsApiTest`; TC-REP-007-08 runs the twelve seeded profiles (`VENTAS_REV` and `COM_GER` with all their codes, the others from the tests' `Profiles`) and the user with no code, and checks the same holders read UC-REP-003's `results` tile. Measured at volume: "Entities", "Slice 11b". No departure from the use case.

---
