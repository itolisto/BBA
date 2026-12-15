### UC-REP-016: Budget execution and alerts ("Ejecución y alertas")

**Goal:** The finance manager and the accountant see, by group, by cell and by month, how much of the budget the company approved is spent, how much is left, and which cells need attention; the year before is beside it.

**Description:** For a range of whole months of one fiscal year Y (BR-FIN-007) the answer compares the year's budget in force (BR-REP-017), by cell (account × cost centre × business line, each dimension "Sin asignar" when empty, BR-REP-014), with the actual of the books (BR-REP-020). V270 reworked the report (user, 2026-12-14, N-26; decision recorded in `docs/decisions/lists/v270/T-BUD.md`); the 18d report by account and month is gone.

- **The actual** of a cell and month is the movement of its journal lines in the account's own direction (credit less debit for a credit-direction account, debit less credit for the rest, BR-REP-014), posted and voided entries alike (BR-FIN-001), the year-end closing lines apart (BR-FIN-015), read from the one aggregate of the lines by dimension, `reporting.fin.DimensionActuals` (BR-FIN-018). For every account and month the cells (with "Sin asignar") add up to the account's movement in `account_period_balance`; `rep.BudgetActualInvariantTest` asserts it through the report.
- **The cells of the report** are matched by account, cost centre and business line, "Sin asignar" equal to itself and to nothing else: the cells of the version in force, those of the original when it is another version, and, for the families 4 to 6, every cell the books touched in the range with a net amount (a cell no version carries has nothing authorized and is "Sin presupuesto" on the debit side). The balance-sheet families (1 to 3) show only the cells a version carries.
- **The figures** of a cell, a group or the whole (BR-REP-028), in cents: `authorized` (the amount in force, summed over the range), `actual`, `committed` (the reservations that count, BR-REP-033 and UC-REP-042: each `PENDIENTE` one in its month on the cell, unless settled; an order's less the base its posted invoices billed in the cell; 0 while none exists; B3 stage 3 fills it), `available` (`authorized` − `actual` − `committed`), `usedBp` (`actual` + `committed` in basis points of `authorized`, half away from zero, `null` when `authorized` is 0 or below) and `state`, only on a cell or group of the debit side (`null` on the credit side): `SIN_PRESUPUESTO` (`authorized` 0 or below and something consumed), `SOBREGIRADO` (`available` below 0), `SIN_ASIGNACION` (`authorized` 0 or below and nothing consumed), `AGOTADO` (`available` 0), `ALERTA` (`usedBp` at or above the year's threshold, BR-REP-029, 80 % by default) and `DISPONIBLE`, tested in that order.
- **The groups** (BR-REP-028): the five sections of BR-FIN-004 for the families 4 to 6 (`NET_SALES`, `COST_OF_SALES`, `OPERATING_EXPENSES`, `OTHER_INCOME`, `FINANCIAL_ITEMS`, each account to its section by `IncomeSection`, the income statement's own classifier) and `ASSET`, `LIABILITY`, `EQUITY` for 1 to 3. A group's figures are in its direction and subtract the cells of the other (a contra account of net sales, a financial expense): so the actual of each of the five sections, and `result` (`NET_SALES` − `COST_OF_SALES` − `OPERATING_EXPENSES` + `OTHER_INCOME` + `FINANCIAL_ITEMS`), equal UC-FIN-004's for the same months to the cent. `result` is `null` under a filter.
- **The views** (`view`): `GROUPS` (the default; the groups only), `CELLS` (one row per cell for the whole range), `ALERTS` (one row per cell and month, each month on its own, only the cells on the debit side whose state that month is `SIN_PRESUPUESTO`, `SOBREGIRADO`, `AGOTADO` or `ALERTA`) and `HISTORY` (the `CELLS` rows, each with `previous`: the same figures, `authorized` and `actual`, of the year before, in the same months, from that year's version in force; a cell only the year before had is a row). Every view answers `groups` and `metrics`.
- **The metrics** add up the cells on the debit side (what is spent) in the answer's filter and count them by state.
- **Which version:** the one in force when the read runs, whatever the months, so a modification approved later restates the comparison; its number is in the answer. The original stays beside it (BR-REP-017): each row and group carries `original`, the original's amount of the range (per cell since V270, T-BUD B2, BR-REP-017: each cell's amounts in the first approved version that carried it, so a cell a later version added has its own first amounts), `null` when the version in force is the original or there is none.

Preliminary, as the income statement is (BR-FIN-004 is Draft): `preliminary: true`.

| Field | Value |
|---|---|
| Primary Actor | Budget reader holding `budget.read` and `report.read` |
| Trigger | Opens Reportería, "Ejecución y alertas"; changes the year, the months, the view or a filter; prints or downloads |

**Preconditions:** Permissions `budget.read` and `report.read` (the actual is the books').

**Postconditions (Success):** none; a read (a CSV download writes `report.export`).

**Revision B3 (V270, T-BUD B3):** `committed` is filled from the reservations (UC-REP-042, BR-REP-033), settled from the documents' state through `purchasing.api.BudgetDocuments`; `available`, `usedBp`, `state` and the metrics follow it as BR-REP-028 says, and the floor of UC-REP-015 and UC-REP-037 counts it. No other part of the answer changes.

**Rules:** BR-REP-020, BR-REP-028, BR-REP-029, BR-REP-017, BR-REP-014, BR-FIN-018, BR-FIN-004, BR-FIN-001, BR-FIN-007, BR-REP-008, BR-APR-005, BR-REP-033

**Prototype:** V270 `usage` (L30217-30222) and the execution views (L32403); V231 `bbafBudget` L12109 for the report it replaces. Deliberate differences: `docs/decisions/lists/v270/T-BUD.md`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Ejecución y alertas"; the year is the current one in `America/Guatemala`, the months January to the current one, the view `GROUPS` |
| 2 | Web | Sends `GET /api/v1/reports/budget-execution?year=2026&fromMonth=1&toMonth=11&view=GROUPS` |
| 3 | System | Checks both codes (E1) and the parameters (E2). In one read-only transaction (one snapshot): reads the year's approved versions (`APROBADA`, `REEMPLAZADA`) and their cells (BR-REP-017), the year's threshold (BR-REP-029) and the cells of the range from `DimensionActuals` (the year before's too in `HISTORY`), only the families the cells and the families 4 to 6 need |
| 4 | System | Matches the cells, applies the filters (A2), builds the figures, the groups, the metrics, the rows of the view and `result`; answers `200` |
| 5 | Web | Shows "Ejecución y alertas {año}" with the tag "Preliminar", the year and the months (`?anio=&de=&a=&vista=`), the version in force ("Versión {n}, aprobada el {fecha}") and the original's number when it differs; the metrics strip (Autorizado, Real, Comprometido, Disponible, % usado and the count of each state); four tabs (Grupos, Celdas, Alertas, Año anterior) with sticky headers; the state in words and a `bba-status-tag`; "Imprimir" and "Descargar CSV" |

#### Error Flows

Beyond the common error flows of `UseCase-FIN.md` ("Common to every report"):

**E1: No permission** [api] `AUTH_FORBIDDEN` (BR-APR-005, BR-REP-008)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` `budget.read` when the person lacks it, else `report.read` when they lack that |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `400` with `params.param` naming it when: `year` is not an integer or is outside the current year minus three to the current year plus five (the years a version may exist for, BR-REP-015); `fromMonth` or `toMonth` is not an integer from 1 to 12; `fromMonth` is after `toMonth` (`params.param` `fromMonth`); `view` is not one of the four; `group` is not one of the eight; `accountId` is not a UUID or names no posting account of the company; `costCenterId` or `businessLineId` is neither `none` nor the UUID of a cost centre or business line of the company (another company's id answers the same, never its figures); or the request has an unknown parameter (`sort` included) |

**E3: Not signed in** [api] `AUTH_UNAUTHENTICATED`: `401`, as every authenticated request (UseCase-AUTH.md).

#### Alternative Flows

**A1: No approved version** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The year has no version `APROBADA` (none ever approved, or only drafts): `version` and `original` `null`; every `authorized` 0 and the rows are the cells the books touched (families 4 to 6). A year with no periods answers no group and zeros |
| 2 | Web | Says "Sin presupuesto aprobado para {año}" above the actual, with a link to "Presupuestos" |

**A2: Filters** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | The line, the centre (`none` is "Sin asignar"), the group and the account of a row narrow the answer: `businessLineId`, `costCenterId`, `group`, `accountId`, together |
| 2 | System | Keeps the cells that match all of them; `groups`, `metrics` and the rows follow, and `result` is `null` (only the whole report adds up to the income statement). `costCenterId=none` keeps the cells with no centre |

**A3: CSV** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | With `Accept: text/csv`, answers `ejecucion-y-alertas-<año>-<vista>-<desde>-<hasta>.csv` (`<vista>` lower case, `<desde>`, `<hasta>` the months as two digits) in the common format: `GROUPS` one line per group (Grupo, Autorizado, Real, Comprometido, Disponible, % usado, Estado); the other views one line per row (Grupo, Código, Cuenta, Centro de costo, Línea de negocio, Mes only in `ALERTS`, Original, then the same figures, and in `HISTORY` Autorizado and Real del año anterior); "Sin asignar" for an empty dimension; the percentage as a decimal with two places, empty when `null`; no "PRELIMINAR" line. Writes `report.export` with the view, the year and the months. At most the cells of one year, so no size cap |

**A4: Print** (at Step 5)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Prints the company, "Ejecución y alertas {año}", the months, "PRELIMINAR", the version's number, and the tab as shown; no request beyond the read |

#### API Endpoint

`GET /api/v1/reports/budget-execution`: synchronous, read-only, not a list and not paginated (a fixed order: the groups in the order above, then the cells by group, account code, cost centre code and business line code, "Sin asignar" last; `ALERTS` by month, state in the order above, then the same). No `If-Match`, no `Idempotency-Key`. CSV through `Accept: text/csv` (A3).

- **Parameters:** `year` (optional, integer, default the current fiscal year, from three before to five after), `fromMonth` (optional, 1..12, default 1), `toMonth` (optional, 1..12, default the current month for the current year and 12 for any other), `view` (optional, `GROUPS` by default), `group`, `accountId`, `costCenterId`, `businessLineId` (optional filters). **Filter whitelist:** those eight. No sort.
- **Answer:** `year`, `fromMonth`, `toMonth`, `view`, `preliminary`, `version` (`{ id, number, approvedAt }` or `null`), `original` (`{ id, number }`, `null` when it is the version in force or there is none), `thresholdPercent`, `metrics`, `groups`, `rows`, `result`.
  - `figures`: `{ authorized, actual, committed, available, usedBp, state }`, amounts in cents (signed integers), `usedBp` and `state` nullable.
  - `metrics`: `{ authorized, actual, committed, available, usedBp, states }`, `states` the count of cells by state (the six keys always present).
  - `groups`: `[{ key, creditSide, cellCount, original, figures, previous }]`, only the groups with a cell; `previous` (`{ authorized, actual }`) only in `HISTORY`.
  - `rows`: empty in `GROUPS`; else `[{ month, account: { id, code, name, status }, costCenter, businessLine, group, creditSide, original, figures, previous }]` (`month` 1..12 only in `ALERTS`; `costCenter` and `businessLine` `{ id, code, name }` or `null` for "Sin asignar"; `creditSide` the account's own direction, in which the row's figures are).
  - `result`: `{ authorized, actual }`, `null` under a filter (A2).
- **Counts:** none. The actual is one statement over the year's journal lines (`DimensionActuals.CELLS_SQL`, measured in `ReportPlanTest`: "the budget by cell against the actual at three years of a busy tenant", `UseCase-REP.md`, "Volume plan"), the budget the cells of at most three versions.

**Sample Response** `200`, `view=CELLS`, shortened

```json
{ "year": 2026, "fromMonth": 1, "toMonth": 2, "view": "CELLS", "preliminary": true,
  "version": { "id": "0193b1…", "number": 2, "approvedAt": "2026-03-02T16:00:00Z" },
  "original": { "id": "0193a7…", "number": 1 }, "thresholdPercent": 80,
  "metrics": { "authorized": 120000, "actual": 77000, "committed": 0, "available": 43000, "usedBp": 6417,
               "states": { "SIN_PRESUPUESTO": 1, "SOBREGIRADO": 0, "SIN_ASIGNACION": 0, "AGOTADO": 0, "ALERTA": 0, "DISPONIBLE": 1 } },
  "groups": [ { "key": "OPERATING_EXPENSES", "creditSide": false, "cellCount": 2, "original": 0, "previous": null,
                "figures": { "authorized": 120000, "actual": 77000, "committed": 0, "available": 43000, "usedBp": 6417, "state": "DISPONIBLE" } } ],
  "rows": [ { "month": null, "account": { "id": "0193…", "code": "612010101", "name": "Salarios", "status": "ACTIVE" },
              "costCenter": { "id": "0193…", "code": "02", "name": "Operaciones" }, "businessLine": null,
              "group": "OPERATING_EXPENSES", "creditSide": false, "original": 0, "previous": null,
              "figures": { "authorized": 120000, "actual": 70000, "committed": 0, "available": 50000, "usedBp": 5833, "state": "DISPONIBLE" } } ],
  "result": { "authorized": -120000, "actual": -77000 } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400).

#### Test Cases

The api tests live in `reporting` (`rep.BudgetExecutionApiTest`, `rep.BudgetActualInvariantTest`). They post manual entries through the ledger's API (with a cost centre and a business line where a case needs them), and write the budget's versions as the owner past their guards' valid path, as `BudgetSeed` does (the budget's own endpoints are 18c's tests).

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-REP-016-01 | The report on screen | The current year's budget in force a modification of its original (the e2e stack seeds no budget: the spec makes and approves it, `approvedModification`); signed in as `FIN_GER`, then as the treasurer | Open "Ejecución y alertas"; change the tab to Celdas, Alertas and Año anterior; filter by line and centre; print; download the CSV | The groups with their figures and states, the metrics strip, the cells with "Sin asignar", the alerts by month, the year before | The year, the months and the view in the URL; the tag "Preliminar"; the print shows the company, the year and "PRELIMINAR"; the CSV downloads; the treasurer has no entry | e2e |
| TC-REP-016-02 | Agreement with the income statement | 2026: entries in January, February and April on an account of each of the seven sections of UC-FIN-004 (a sale, a sales discount under 4110105, a cost of sales, an operating expense, other income of family 42, a financial expense under 6130101, a financial income under 6130102), and a second operating expense on an account with no budget line; an expense entry voided; a version in force with lines on the seven first accounts; an entry of 2025 | `year=2026&fromMonth=1&toMonth=4`; then UC-FIN-004 for January to April and for each month alone (`fromMonth=toMonth`); `view=CELLS` | `200` | For every month and for the range: each of the five groups' `actual` equals UC-FIN-004's section (`FINANCIAL_ITEMS` its `FINANCIAL_INCOME` − `FINANCIAL_EXPENSES`), `result.actual` its `result`, to the cent; the budget of each group in its direction and `result.authorized`; the discount's cell positive, the financial income's `creditSide` true; the unbudgeted expense a cell in `SIN_PRESUPUESTO`; the voided entry and its reversal net to a cell that does not appear; 2025 counts nowhere | api |
| TC-REP-016-03 | The cells, the original and a modification | Version 1 approved with cells A (sales) and B (cost); version 2 approved replacing it, with A changed, A with a cost centre and a business line, B removed and C (salaries) added; actual on each and on A with a centre only and an expense with no cell | `view=CELLS` for the year | `200` | `version` 2 and `original` 1; the cells by group, account, centre and line, "Sin asignar" last; A's `original`, `authorized` and `actual` per cell, the dimensioned cell matched on its own; A with a centre only a cell of its own, `authorized` 0; B (only in the original) `authorized` 0, `original` its amount and `SIN_PRESUPUESTO`; the credit-side cells with no state; the group sums in its direction; with version 1 alone in force `original` `null` everywhere | api |
| TC-REP-016-04 | The figures and the six states | Cells in `AGOTADO`, `SOBREGIRADO`, `ALERTA` (85 %), `DISPONIBLE` (10 %), `SIN_ASIGNACION` (a cell at 0 with no actual), `SIN_PRESUPUESTO` (a discount with no cell) and a sales cell above its budget | `view=CELLS`; then the year's threshold set to 90 and the same read | `200` | Each cell's `authorized`, `actual`, `committed` 0, `available` and `usedBp` (`null` when `authorized` is 0 or below); the credit-side cell with figures and `state` `null`; `metrics` the sums of the six debit-side cells and their count by state; at 90 the cell at 85 % is `DISPONIBLE` and `thresholdPercent` 90 (BR-REP-029) | api |
| TC-REP-016-05 | No approved version | 2026 with a draft only, and actual in January; then 2027 (no periods) | `year=2026&view=CELLS`; `year=2027` | `200` | `version` and `original` `null`; the cells the books touched with `authorized` 0 and no `original`, the expense `SIN_PRESUPUESTO`; `thresholdPercent` 80; 2027 no group, `toMonth` 12 and zeros | api |
| TC-REP-016-06 | The filters | As TC-REP-016-03 | `group`; `accountId`; `costCenterId` of the centre and `none`; `businessLineId`; centre and `businessLineId=none`; a centre and an account of another company; a group account | `200`; the last three `400 QUERY_PARAM_INVALID` with `params.param` the parameter | The cells that match all the filters; `groups`, `metrics` and the rows follow; `result` `null`; another company's figures never appear | api |
| TC-REP-016-07 | Parameters | The clock in November 2026 | No parameter; `year=2023` and `2031`; then `year=2022`, `2032`, `x`; `fromMonth=0`; `toMonth=13`; `fromMonth=5&toMonth=4`; `view=TABLE`; `group=OTHER`; `accountId=x`; `costCenterId=x`; `businessLineId=x`; `sort=code` | No parameter: 2026, January to November, `GROUPS`, no row; the two limits `200`; then `400 QUERY_PARAM_INVALID` for each | `params.param` names each (`fromMonth` for the reversed range) | api |
| TC-REP-016-08 | Permission and session (BR-APR-005, BR-REP-008) | Users with each seeded profile; users with `budget.read` alone and `report.read` alone | `GET` as each; with no session | `200` for `ADMIN`, `CONTADOR`, `FIN_GER`, `AUDITOR`; `403 AUTH_FORBIDDEN` with `params.permission` `budget.read` for `TESORERIA`, `VENTAS_AUX`, `CAJERO`, `COMPRAS_AUX`, `COMPRAS_REV`, `LOG_GER`, `report.read` alone and no permission, with `report.read` for `budget.read` alone; `401` with no session | The same refusals for the CSV | api |
| TC-REP-016-09 | CSV | As TC-REP-016-03, January to February | `Accept: text/csv` for each of the four views; then `CELLS` with `accountId` | `GROUPS` one line per group; the other views one line per row, with the headers of A3 | Byte order mark; the file name carries the view; amounts and the percentage as decimal text, "Sin asignar" for an empty dimension, "Original" empty when `null`; one `report.export` for each download with the view, the year and the months | api |
| TC-REP-016-10 | Tenant isolation | Versions, lines and entries in tenants A and B | `GET` as a reader of B | `200` | B's version, cells and actual only; A's accounts appear in no row | api |
| TC-REP-016-11 | The alerts by month | Expense cells at 1 000.00 a month: actual 1 200.00 in January, 500.00 in February, 900.00 in March; a second at 1 000.00 spent in March; an unbudgeted expense in March; a sales cell | `view=ALERTS` | `200` | Only January's `SOBREGIRADO`, March's `SIN_PRESUPUESTO`, `AGOTADO` and `ALERTA`, in that order (month, then state); February, the credit side and the cells with nothing to say are not listed | api |
| TC-REP-016-12 | The year before | 2025 and 2026 versions in force; entries in both years, one expense cell only 2025 had | `view=HISTORY&fromMonth=1&toMonth=2`; then `CELLS` | `200` | `previous` `authorized` and `actual` of 2025 in the same two months for each cell and group; the cell only 2025 had a row with `authorized` 0; the other views carry `previous` `null` | api |
| TC-REP-016-13 | The balance-sheet families | A version in force with a cell on an asset account and one on an expense; entries on the asset, on a liability and on the expense | `view=CELLS` | `200` | The asset's cell has its movement (debit less credit) as `actual`; the liability, which no version carries, is no cell; the `ASSET` group; `result` is the income statement groups' alone | api |
| TC-REP-016-14 | The actual equals the stored balances (BR-REP-020, BR-FIN-018) | 2025 with sales and expenses in cells with both dimensions, one and none, a void on its own day and a reversal dated in a later month; then a closed year | `view=CELLS`, one month at a time, for the year | `200` | For every result account and month, the cells' `actual` added up equals `account_period_balance`'s movement in the account's direction, before and after the year close (`rep.BudgetActualInvariantTest`); the cells with no dimension are in the sum | api |
