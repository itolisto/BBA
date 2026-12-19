### UC-REP-002: Result by dimension for a range of months

**Goal:** The finance manager sees how much each region, branch, cost centre, business line or project earned and spent in a range of months, and its share of the income.

**Description:** For a kind of dimension and a range of whole months of one fiscal year (BR-FIN-007), the system reads the journal lines of the range on accounts of families 4, 5 and 6, posted and voided alike (BR-FIN-001: an entry and its reversal net to zero, as in the stored balances). It sums them by the line's value of the kind; for `regions` that is the region of the line's branch (BR-ORG-001).

Each row's columns are sums of the sections of BR-FIN-004 for its lines (Claude's choice, for the accountant with BR-FIN-004):

| Column | Sections of UC-FIN-004 | Sign |
|---|---|---|
| `netSales` ("Ventas netas", since slice 18b) | `NET_SALES`: family 41 less the discount accounts under 4110105 and 4110205 (BR-REP-005 as revised 2026-12-08, F-3 b: the Junta's regions show it) | credit less debit |
| `income` ("Ingresos") | `NET_SALES` + `OTHER_INCOME`: family 41 less the discount accounts under 4110105 and 4110205, plus family 4 outside 41 | credit less debit |
| `cost` ("Costos") | `COST_OF_SALES`: family 5 | debit less credit |
| `expenses` ("Gastos") | `OPERATING_EXPENSES`: family 6 without the accounts under 6130101 and 6130102 | debit less credit |
| `financial` ("Financieros") | `FINANCIAL_INCOME` − `FINANCIAL_EXPENSES`: the accounts under 6130102 (credit less debit) less those under 6130101 (debit less credit) | signed |
| `result` ("Resultado") | `income` − `cost` − `expenses` + `financial` = `RESULT_BEFORE_TAX` | signed |
| `incomeShareBp` ("% participación") | `income` × 10 000 ÷ the total income, rounded half away from zero (it differs from half up only for a negative income, a row of returns), in basis points; `null` when the total income is 0 | signed |

**Which rows.** There is one row for every active value of the kind, with zeros when it has no lines. There is one for an inactive value only when it has lines in the range (Claude's choice: the prototype lists every value, `ENT.regions` L4083). Then one row "Sin asignar" (`value: null`), always last and always present, holds the lines that carry no value of the kind (BR-REP-005). For regions and branches, those are the lines without a branch. No value is guessed (BR-DIM-002).

**The totals** are the sums of the rows. They equal UC-FIN-004's for the same range to the cent: `totals.result` is its `result`, and `totals.income`, `cost`, `expenses` and `financial` are its sections combined as above (BR-REP-005). The shares are rounded one by one and need not add to 10 000.

The report is preliminary, as the income statement is (BR-FIN-004 is Draft): `preliminary: true`.

| Field | Value |
|---|---|
| Primary Actor | Books reader |
| Trigger | Opens Reportes, Resultado por región (until slice 18b also por línea de negocio, which opened the same screen with that kind; since then that entry opens the matrix, UC-REP-018), changes the kind or the range |

**Preconditions:** Permission `report.read`.

**Postconditions (Success):** none; a read (a CSV download writes `report.export`).

**Rules:** BR-REP-005, BR-FIN-001, BR-FIN-004, BR-FIN-007, BR-DIM-002, BR-ORG-001, BR-APR-005

**Prototype:** `bbafRegion` L4081-4090, `bbafBusinessLine` L4092-4100. Deliberate differences: the parity table "Resultado por Región".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Resultado por región"; the kind is `regions` and the range January to the current month of the current year in `America/Guatemala` |
| 2 | Web | Sends `GET /api/v1/reports/results-by-dimension?kind=regions&from=2026-01&to=2026-11` |
| 3 | System | Validates the parameters. In one read-only transaction (one snapshot), checks that the range's year has periods (else A1), then reads the lines dated in the range (an entry's date lies in its period) on accounts of families 4 to 6, joined to the chart for the family. It sums them by the value of the kind (the branch's region for `regions`) and by the section of BR-FIN-004, with a null value for the lines without one (the index and the plan: "Entities"), and reads the kind's values |
| 4 | System | Builds a row per value (Description, "Which rows"), the "Sin asignar" row last, each row's result and share, and the totals |
| 5 | System | Answers `200` |
| 6 | Web | Shows the kind picker, the range and the tag "Preliminar". Then the table: the value's code and name (or "Sin asignar"), Ingresos, % participación (one decimal; "—" when `null`), Costos, Gastos, Financieros, Resultado (a negative result in the error tone), and the footer "GRAN TOTAL" with the totals and "100.0 %" when the total income is not 0. "Imprimir" and "Descargar CSV". Since slice 11b (designed 2026-12-01), above the table the chart "Resultado por {tipo}": diverging horizontal bars of each row's `result`, "Sin asignar" included, ranked from the highest to the lowest, with "Ver tabla" ("Web of slice 11b") |

#### Error Flows

Beyond the common error flows of `UseCase-FIN.md`:

**E1: Invalid kind or range** (at Step 3) [api] `QUERY_PARAM_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `400` with `params.param` when: `kind` is missing or none of `regions`, `branches`, `cost-centers`, `business-lines`, `projects`; `from` or `to` is missing or not `YYYY-MM`; `from` is after `to`; the two are in different years (BR-FIN-007, as UC-FIN-004); or the request has an unknown parameter (`sort` included) |

#### Alternative Flows

**A1: A year not opened** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The range's year has no periods (a year before the first one opened, or after the current one), so nothing moved in it; the year is not otherwise bounded, unlike UC-REP-001's months (E1). Answers `200` with every active value and "Sin asignar" at zero, totals 0 and every share `null`, as a year not opened answers in UC-FIN-001 (A1) |

**A2: CSV** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | With `Accept: text/csv`, answers `resultado-por-<tipo>-<desde>-<hasta>.csv`, `<tipo>` a Spanish slug of the kind (`regiones`, `sucursales`, `centros-de-costo`, `lineas-de-negocio`, `proyectos`; the coordinator's call, 2026-11-30), `<desde>` and `<hasta>` as `YYYY-MM`, in the common format: the header (Código, Nombre, Ingresos, % participación, Costos, Gastos, Financieros, Resultado), one row per value (code, name, the columns, the share as a decimal percentage with two places, empty when `null`), "Sin asignar" with an empty code, and the totals row "Gran total" (its share 100.00 when the total income is not 0, else empty); no "PRELIMINAR" row. Writes `report.export` with the kind and the range. The file is at most the values of one kind (tens of rows), so it has no size cap |

#### API Endpoint

`GET /api/v1/reports/results-by-dimension`: synchronous, read-only, not paginated (the values of one kind, tens of rows, plus one).

- **Parameters:** `kind` (required: `regions`, `branches`, `cost-centers`, `business-lines`, `projects`, the path tokens of UC-DIM-001), `from`, `to` (`YYYY-MM`, required, same year). **Filter whitelist:** those three. **Sort:** fixed. The values come in code ascending (for branches the code, which begins with the region's), then `id`, and "Sin asignar" is last. No sort parameter. No `If-Match`, no `Idempotency-Key` (a read).
- **Row:** `{ value: { id, code, name, active } | null, netSales, income, cost, expenses, financial, result, incomeShareBp }`, amounts in cents; `value` `null` is "Sin asignar".
- **`totals`:** `{ netSales, income, cost, expenses, financial, result }`; `totals.netSales` equals UC-FIN-004's `NET_SALES` for the range (since slice 18b). The CSV keeps its columns.
- **`preliminary`:** `true` (BR-FIN-004 is Draft).
- **Counts:** none (no count of rows or lines). The rows are sums of journal lines aggregated in SQL (justified: the stored balances carry no dimension, and the plan is measured at build, "Entities"). A row has no count of lines.

**Sample Response** `200`, shortened

```json
{ "kind": "regions", "from": "2026-01", "to": "2026-11", "preliminary": true,
  "rows": [
    { "value": { "id": "0193a5c2-…", "code": "01", "name": "Región Metropolitana", "active": true },
      "income": 800000, "cost": 300000, "expenses": 200000, "financial": -5000, "result": 295000, "incomeShareBp": 8000 },
    { "value": null, "income": 200000, "cost": 50000, "expenses": 100000, "financial": 0, "result": 50000, "incomeShareBp": 2000 }
  ],
  "totals": { "income": 1000000, "cost": 350000, "expenses": 300000, "financial": -5000, "result": 345000 } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400).

#### Test Cases

The api tests live in `reporting`. They post entries through the ledger's API with dimensions on their lines, and sales and invoices through their modules' APIs.

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-REP-002-01 | Result by region on screen | Entries this year on branches of two regions, one entry with no branch | Open "Resultado por región"; then choose "Líneas de negocio" | The regions' rows and "Sin asignar", the totals and "GRAN TOTAL"; then the business lines' rows | The tag "Preliminar"; the kind and the range in the URL; print shows the company and the range | e2e |
| TC-REP-002-02 | Rows, columns and the unassigned row | This year: a sale on branch 0101, a cost of sales on 0101, an expense on 0201, a financial expense (under 6130101) on 0201, an income line with no branch, a sales discount on 0101 | `kind=branches` for the year to date | `200` | 0101's `income` is the sale less the discount, its `cost` the cost of sales. 0201's `expenses` excludes the financial expense, which is its `financial` (negative). The income with no branch is in "Sin asignar", last. Every active branch has a row, zero if it has no lines. `result` = income − cost − expenses + financial on each row | api |
| TC-REP-002-03 | The totals equal the income statement | The same, plus other income (family 42) and a voided expense entry | Each of the five kinds over the same range; then UC-FIN-004 for it | `200` | For every kind, `totals.result` equals UC-FIN-004's `result`; `totals.income` its `NET_SALES` + `OTHER_INCOME`; `totals.cost` its `COST_OF_SALES`; `totals.expenses` its `OPERATING_EXPENSES`; `totals.financial` its `FINANCIAL_INCOME` − `FINANCIAL_EXPENSES`, to the cent. The voided entry and its reversal net to zero in their row (BR-FIN-001) | api |
| TC-REP-002-04 | Region through the branch; values with no movement | Two regions, three branches (two in one region), a region with an inactive branch; an inactive cost centre with lines and another without | `kind=regions`; `kind=cost-centers` | The region's row sums its two branches' lines. The inactive cost centre with lines has a row (`active` false), the one without has none | Order by code, "Sin asignar" last; ids as tiebreak | api |
| TC-REP-002-05 | The share | Income on two values in the ratio 2 : 1; then a range with no income | `kind=business-lines`; the second range | `incomeShareBp` 6667 and 3333 (half away from zero), "Sin asignar" 0; then every share `null` | Integers only | api |
| TC-REP-002-06 | Only the range and one year | Lines in February and May; lines in 2025 | `from=2026-03&to=2026-05`; `from=2025-12&to=2026-01` | May's lines only; `400 QUERY_PARAM_INVALID` with `params.param` naming the range | 2025 never counts in 2026 (BR-FIN-007) | api |
| TC-REP-002-07 | Invalid parameters | none | No `kind`; `kind=agencies`; `from=2026-13`; `from` after `to`; `sort=result` | `400 QUERY_PARAM_INVALID` | `params.param` names each | api |
| TC-REP-002-08 | CSV | Entries this year | `Accept: text/csv` | One row per value, "Sin asignar", the totals row | Byte order mark; amounts and the share as decimal text; one `report.export` with the kind and the range | api |
| TC-REP-002-09 | Tenant isolation and no permission | Entries and values in tenants A and B; a user without `report.read` | `GET` as a reader of B; as the user | Only B's values and figures; `403 AUTH_FORBIDDEN` with `params.permission` `report.read` | A's values never appear, not even at zero | api |
| TC-REP-002-10 | The chart of the result (slice 11b) | As TC-REP-002-01, the entry on one region a loss (expenses above its income) | Open "Resultado por región"; move to a bar with the keyboard; "Ver tabla"; "Ver gráfica"; print | The diverging chart with one bar per row, "Sin asignar" included, the profits to the right and the loss to the left, highest first; the focused bar's tooltip gives its value and result; the table view lists each value with the same "Resultado" as the report's table | The loss reads "-Q …" in the tooltip and the table view; the chart prints with the page, "Ver tabla" does not | e2e |
| TC-REP-002-11 | Net sales by value (slice 18b) | Sales of goods and services with their discounts on business line 01; other income and an operating expense on 02; a line with no business line | `kind=business-lines`, the year to today | `200` | Each row's `netSales` is its family 41 less the discounts; `totals.netSales` equals UC-FIN-004's `NET_SALES` for the range; 02's other income is in `income`, not in `netSales` | api |
| TC-REP-002-30 | An own chart (T-ASOC S1, V338:Q14, BR-REP-020) | A company with scheme `OWN`; entries on its result accounts with a branch and a cost centre | `GET` each `kind` | `200` | The sections of each kind are the account's own and their total equals the income statement's result | api (`OwnChartStatementsApiTest`) |

---
