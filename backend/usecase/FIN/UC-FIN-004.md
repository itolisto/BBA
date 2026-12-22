### UC-FIN-004: Income statement

**Goal:** The user sees the result of a range of months and, beside it, the result of another period with the variation.

**Description:** Net sales, cost of sales, gross profit, operating expenses, operating result, other income, financial items and the result before ISR (BR-FIN-004), with the accounts of each section at level 5 as detail. No ISR is computed. Preliminary. Since slice 18a, a comparative column for a range of months of one fiscal year that ends before the statement's starts (BR-FIN-010; c-44 c, c-113 a): computed by the same sections, with the variation in Q and in % of the comparative's absolute value, or "no data" when that period has no journal line. Since slice F1-2 the answer also carries `operatingExpenseAccounts` (BR-FIN-019, N-50): the posting accounts under 612 with a debit or a credit in the range, each its debit less credit, which add up to the posting part of the named row "Gastos de operación (612)"; filtered with the statement, with no comparative column. The web shows it in a collapsed "Ver cuentas de gastos de operación".

| Field | Value |
|---|---|
| Primary Actor | Accounting user |
| Trigger | Opens Reportes, Estado de resultados, or changes the range or the comparative |

**Preconditions:** Permission `report.read`.

**Postconditions (Success):** none; a read (a CSV download writes `report.export`).

**Rules:** BR-FIN-004, BR-FIN-007, BR-FIN-010, BR-FIN-016, BR-FIN-017, BR-FIN-019, BR-APR-005

**Revised by slice 18g (BR-FIN-016, BR-FIN-017):** four optional filters `regionId`, `branchId`, `costCenterId` and `businessLineId` (all together, ANDed) read the journal lines they keep instead of the stored balances; the comparative column is filtered alike; the answer says `filtered: true` (absent otherwise), and its result for one value equals UC-REP-002's row for it (BR-REP-005). A filter naming another company's value is `404 RESOURCE_NOT_FOUND`; one that is not an id, `400 QUERY_PARAM_INVALID`. Each section of gross sales, cost of sales and operating expenses also carries `groups`, the named rows of BR-FIN-017 (`GOODS_SALES`, `SERVICE_INCOME`, `OTHER_SALES`; `PRODUCT_COSTS`, `SERVICE_COSTS`, `OTHER_COSTS`; `OPERATING_612`, `OTHER_EXPENSES`; "the rest" only when not zero), which add up to the section and, with a comparative, carry their own `compare`. The sections' amounts are unchanged. The CSV lists the named rows before the section's accounts.

**Prototype:** V136 `renderER` L12775-12780, `resultRows` L12756-12772, `statementCompare` L12754 (the same dates a year earlier, "Comparativo sin datos" and the note of L12755). Deliberate differences: whole months; the sections are computed so that their result always equals income less costs and expenses of the range (the figure the other two statements use); the comparative's period chosen by the user, and the variation (V136 shows none).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the income statement; the range is January to the current month, and "Comparar con" the same months a year earlier (on by default, changeable, removable) |
| 2 | Web | Sends `GET /api/v1/reports/income-statement?from=2026-01&to=2026-11&compareFrom=2025-01&compareTo=2025-11` |
| 3 | System | Sums the stored balances of the range for families 4, 5 and 6 into the sections of BR-FIN-004 |
| 4 | System | With a comparative, in the same snapshot: whether the compared months hold any journal line (`line_count`), and their stored balances summed into the same sections (BR-FIN-010); each row present in either column shows in both |
| 5 | System | Answers `200` with each section's amount, its detail rows and the result, each with its comparison when one was asked |
| 6 | Web | Shows the statement with a "Preliminar" tag and the columns Actual, Comparativo, Variación and Var. %; without data the comparative has one column, its head reading "Sin datos" with the compared period and its cells "—", and the Variación and Var. % columns are not drawn (UX audit REP-05) |

#### Error Flows

**E1: Invalid range or comparative** [api] `QUERY_PARAM_INVALID` (BR-FIN-007, BR-FIN-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-FIN-001 E1 in months (`from`, `to` as `YYYY-MM`), without `level`; and `compareFrom` or `compareTo` not `YYYY-MM` (it), only one of them (the missing one), `compareFrom` after `compareTo` (`compareFrom`), the two in different years (`compareTo`), or `compareTo` not before `from` (`compareTo`): `400` with `params.param` |

#### Alternative Flows

**A1: CSV** (at Step 2): with `Accept: text/csv`, one row per section and detail row; with a comparative, the columns "Comparativo", "Variación" and "Variación %" after "Importe" (the percentage with two decimals; empty cells without data or on a zero base); writes `report.export` with the comparative's months.

**A2: No data in the compared period** (at Step 4) [BR-FIN-010]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No journal line in the compared months: `comparative.hasData` is false and every comparative figure (`amount`, `variation`, `variationBp`) is `null`, never zero. An entry and its void in those months are data: their figures are zero |

**A3: Without a comparative** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Without `compareFrom` and `compareTo` the answer is the one before slice 18a: no `comparative` and no `compare` on any section or row |

**A4: The 612 breakdown** (at Step 3) [BR-FIN-019]: the rows `{code, name, amount, accountStatus}` of the posting accounts of the range's balances whose code starts `612` and that have a debit or a credit in it (an account whose debit and credit net to zero still shows, at 0), in code order, from the balances the statement already reads, so no new SQL; with a filter, the matching lines' accounts. With `Accept: text/csv` the rows follow the sections under "Cuentas de gastos de operación (612)".

#### API Endpoint

`GET /api/v1/reports/income-statement`: synchronous, not paginated. Parameters: `from`, `to` (`YYYY-MM`, required, same year); `compareFrom`, `compareTo` (`YYYY-MM`, both or neither, same year, `compareTo` before `from`); `regionId`, `branchId`, `costCenterId`, `businessLineId` (ids, optional, all together, slice 18g). The answer's `operatingExpenseAccounts` (slice F1-2, BR-FIN-019) is always present, an empty list when no 612 account moved.

**Counts:** stored balances (C-001); "no data" from the stored `line_count` of the compared months, not from their amounts.

**The comparison** (BR-FIN-010), only when asked: the answer gains `comparative` {`from`, `to`, `hasData`, `result`}, and every section and row a `compare` object {`amount`, `variation`, `variationBp`}: the comparative amount, the variation (current less comparative) and the variation in basis points of the comparative's absolute value (`(amount - comparative) × 10 000 / |comparative|`, rounded half away from zero; `null` when the comparative is zero). `comparative.result` compares `result`. A row only in the comparative carries `amount` 0; a row only in the current period a comparative `amount` of 0 (with data). Without data all three figures are `null`.

**Sections** (`key`, in order; `amount` in the natural sign of the section):

| Key | Holds | Sign |
|---|---|---|
| `GROSS_SALES` | Family 41 without the discount accounts 4110105 and 4110205 | credit less debit |
| `SALES_DISCOUNTS` | Accounts under 4110105 and 4110205 | debit less credit |
| `NET_SALES` | `GROSS_SALES` less `SALES_DISCOUNTS` | computed |
| `COST_OF_SALES` | Family 5 | debit less credit |
| `GROSS_PROFIT` | `NET_SALES` less `COST_OF_SALES` | computed |
| `OPERATING_EXPENSES` | Family 6 without 6130101 and 6130102 | debit less credit |
| `OPERATING_RESULT` | `GROSS_PROFIT` less `OPERATING_EXPENSES` | computed |
| `OTHER_INCOME` | Family 4 outside 41 (42 today) | credit less debit |
| `FINANCIAL_INCOME` | Accounts under 6130102 | credit less debit |
| `FINANCIAL_EXPENSES` | Accounts under 6130101 | debit less credit |
| `RESULT_BEFORE_TAX` | `OPERATING_RESULT` plus `OTHER_INCOME` plus `FINANCIAL_INCOME` less `FINANCIAL_EXPENSES` | computed |

**Sample Response** `200`, shortened (with a comparative; without one, no `comparative` and no `compare`)

```json
{
  "from": "2026-01", "to": "2026-11", "preliminary": true,
  "sections": [
    { "key": "GROSS_SALES", "amount": 500000, "compare": { "amount": 400000, "variation": 100000, "variationBp": 2500 },
      "rows": [ { "code": "4110101", "name": "VENTAS DE ABARROTES", "amount": 500000,
                  "compare": { "amount": 400000, "variation": 100000, "variationBp": 2500 } } ] },
    { "key": "NET_SALES", "amount": 500000, "compare": { "amount": 400000, "variation": 100000, "variationBp": 2500 }, "rows": [] }
  ],
  "result": 120000,
  "comparative": { "from": "2025-01", "to": "2025-11", "hasData": true,
                   "result": { "amount": -30000, "variation": 150000, "variationBp": 50000 } }
}
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-FIN-004-01 | Income statement on screen | Sales and expenses this year | Open the statement; then compare with months of this year; then remove the comparative | The sections with their amounts and the result; the comparative a year earlier reads "Sin datos" with "—" and no Variación or Var. % column; then the columns Comparativo, Variación and Var. % with figures; then one column | A "Preliminar" tag; the comparative is in the URL | e2e |
| TC-FIN-004-02 | Sections | A sale, a discount, a cost, an expense, other income and a financial expense | The range of all | Each section's amount | `NET_SALES`, `GROSS_PROFIT`, `OPERATING_RESULT` and `result` follow BR-FIN-004; an account under 6130102 is financial income, not a negative expense | api |
| TC-FIN-004-03 | The result is income less costs and expenses | The same | The range | `result` equals credits less debits of families 4, 5 and 6 | The same figure as UC-FIN-005's `yearResult` for the year to date | api |
| TC-FIN-004-04 | Only the range | Sales in February and May | `from=2026-03&to=2026-05` | May only | | api |
| TC-FIN-004-05 | Invalid parameters, permission, tenant | none | Two years; no permission; tenant B | `400`, `403`, B's figures only | | api |
| TC-FIN-004-06 | CSV | Sales this year | `Accept: text/csv` | Sections and detail rows | `report.export` written | api |
| TC-FIN-004-07 | The comparative | Sales and expenses in 2025 and in 2026, an account only in 2025, a section zero in 2025 | `from=2026-01&to=2026-03&compareFrom=2025-01&compareTo=2025-03`; then `Accept: text/csv` | Each section, row and the result with its comparison | Amounts as BR-FIN-004 for 2025's months; variation and basis points rounded half away from zero; `variationBp` `null` on a zero comparative; the 2025-only row shows with `amount` 0; the CSV has "Comparativo", "Variación", "Variación %" and its audit event the comparative's months | api |
| TC-FIN-004-08 | No data | Nothing in 2025; then an entry and its void in March 2025 | The same | `hasData` false, every comparative figure `null`; then `hasData` true with zeros | | api |
| TC-FIN-004-09 | Without a comparative | Entries this year | `from`, `to` only | The answer before slice 18a | No `comparative` key and no `compare` key anywhere | api |
| TC-FIN-004-10 | Invalid comparative | none | `compareFrom` alone; `compareTo=2025-13`; `compareFrom=2025-05&compareTo=2025-03`; two years; `compareTo` equal to `from` | `400 QUERY_PARAM_INVALID` | `params.param` as E1 | api |
| TC-FIN-004-11 | By dimension (slice 18g, BR-FIN-016) | Lines on two regions, three branches, a cost centre and two business lines, and a line with none | The statement with `branchId`, `regionId`, `businessLineId`, `costCenterId`, two together, and a comparative | `filtered: true`; the result of each filter is that of the matching lines, the region's that of its branches, two filters ANDed, the comparative filtered alike | The branch's result equals UC-REP-002's row for it; an unfiltered answer is unchanged and has no `filtered` | api |
| TC-FIN-004-12 | The named rows (BR-FIN-017) | Sales of goods, a service cost, a 612 expense and another family-6 expense | `GET` | `groups` on gross sales, cost of sales and operating expenses | Each section's groups add up to its amount; "the rest" rows only when not zero; the sections' amounts are unchanged | api |
| TC-FIN-004-13 | Bad filters | Another company's branch | `branchId` of another company; `branchId=no`; `projectId` | `404 RESOURCE_NOT_FOUND`; `400 QUERY_PARAM_INVALID` for the others | UC-FIN-006 answers the same | api |
| TC-FIN-004-14 | By dimension on screen, the named rows (slice 18g) | The demo company | Open the income statement; choose a branch; reload; choose "Todas" | The named rows "Ventas de bienes y productos", "Ingresos por servicios y arrendamientos" and "Gastos de operación (612)"; with a branch the banner of the filtered figures and `sucursal=` in the URL, kept on reload and removed by "Todas" | | e2e |
| TC-FIN-004-15 | The 612 breakdown (slice F1-2, BR-FIN-019) | Expenses on two 612 accounts, one net of zero, one financial 613 expense, with branches | `GET`, with `branchId`, with a cost centre that has none, and `Accept: text/csv` | `operatingExpenseAccounts` lists the 612 posting accounts with movement in code order, the net-zero one at 0 and no 613 account; with the filter only the matching accounts; none for a cost centre with no line | The rows add up to the named row `OPERATING_612`, filtered alike; the CSV carries them under "Cuentas de gastos de operación (612)" | api |
| TC-FIN-004-16 | The operating expense accounts on screen (slice F1-3, BR-FIN-019) | An entry on the 612 account "Comisiones" | Open the income statement; open "Ver cuentas de gastos de operación"; choose a branch | The list is closed at first; then its columns "N.º de cuenta", "Descripción de la cuenta" and "Gasto del período" and a row for 612010102 with 125.00, every code under 612; with the branch (no line carries it) the account is gone | | e2e |
| TC-FIN-004-30 | An own chart's sections (T-ASOC S1, V338:Q14, BR-FIN-004) | A company with scheme `OWN` and accounts that name their own family and `result_section`: 4x sales, 42 and 43 income, 511 cost, 512 and 513 expenses, 52 financial expense | `GET` the statement | `200` | Each amount lands in the section the account names (511 is cost, the rest of family 5 expenses); the result is the sum with signs; the V41 named rows stay empty and the amounts fall to "the rest" | api (`OwnChartStatementsApiTest`) |
| TC-FIN-004-31 | An own chart's families (T-ASOC S1, V338:Q14, BR-FIN-004) | The same company | `GET` the trial balance and the balance sheet | `200` | Each row carries the family its account names; debits equal credits; the balance sheet's groups are the same five and its difference is 0 | api (`OwnChartStatementsApiTest`) |

---
