### UC-REP-016: Budget against actual ("Presupuesto y ejecución")

**Goal:** The finance manager and the accountant see, account by account and month by month, how the books compare with the budget the company approved, and where the difference is against them.

**Description:** For a range of whole months of one fiscal year Y (BR-FIN-007), the answer compares the year's budget in force (BR-REP-017), with the original beside it when they differ, with the actual of the books (BR-REP-020):

- **The actual** of an account and month is its movement in the month in the account's own direction, from the month's stored balances (C-001), posted and voided entries alike (BR-FIN-001): credit less debit for an account of a credit section of BR-FIN-004 (gross sales, other income, the financial income under 6130102), debit less credit for the rest (the contra accounts of net sales under 4110105 and 4110205, cost of sales, operating expenses, the financial expenses under 6130101). The budget is in the same direction (BR-REP-014).
- **The sections** are BR-FIN-004's, in the order of the version's page (UC-REP-011): `NET_SALES`, `COST_OF_SALES`, `OPERATING_EXPENSES`, `OTHER_INCOME`, `FINANCIAL_ITEMS`. Each account goes to its section by the income statement's own classifier (`StatementService`), the same for the actual and the budget lines, never by a copy of the prefixes.
- **The rows** of a section: every posting account with a line in the version in force or in the original, by code; then "Sin presupuesto" (`account: null`), always last and always present, with the actual of the section's accounts that have a line in neither, its budget 0.
- **A section's figures** sum its rows with the sign of BR-FIN-004: `NET_SALES` is its income accounts less its contra accounts and `FINANCIAL_ITEMS` its financial income less its financial expenses, both in the credit direction; the other three are plain sums. The "Sin presupuesto" row of a section is in the section's direction. **`result`** is `NET_SALES` − `COST_OF_SALES` − `OPERATING_EXPENSES` + `OTHER_INCOME` + `FINANCIAL_ITEMS`, the income statement's `RESULT_BEFORE_TAX`. So the actual of each section and of the result equals UC-FIN-004's for the same months to the cent (`NET_SALES`, `COST_OF_SALES`, `OPERATING_EXPENSES`, `OTHER_INCOME`, and `FINANCIAL_INCOME` − `FINANCIAL_EXPENSES`).
- **Each figure** (a row's month, a row's range, a section's month or range, the result's) carries `original` (the original version's amount, `null` when the version in force is the original or there is no approved version), `budget` (the version in force's, 0 without one), `actual`, `variation` (`actual` − `budget`), `variationBp` (the variation in basis points of `budget`'s absolute value, rounded half away from zero, `null` when `budget` is 0, as BR-FIN-010) and `favourable` (`true` when the actual is at or above the budget on the credit side, an income account, `NET_SALES`, `OTHER_INCOME`, `FINANCIAL_ITEMS` and the result, and at or below it on the debit side, a contra account, a cost, an expense, a financial expense; `null` on the "Sin presupuesto" rows and on every figure while the year has no approved version).
- **Which version:** the one in force when the read runs, whatever the months, so a modification approved later restates the comparison; its number is in the answer. The original stays beside it (BR-REP-017).

Preliminary, as the income statement is (BR-FIN-004 is Draft): `preliminary: true`.

| Field | Value |
|---|---|
| Primary Actor | Budget reader holding `report.read` |
| Trigger | Opens Reportería, "Presupuesto y ejecución", changes the year, the months or the account, prints or downloads |

**Preconditions:** Permissions `budget.read` and `report.read` (decision 3 of the 18d list: the actual is the books').

**Postconditions (Success):** none; a read (a CSV download writes `report.export`).

**Rules:** BR-REP-020, BR-REP-017, BR-REP-014, BR-FIN-004, BR-FIN-001, BR-FIN-007, BR-REP-008, BR-APR-005

**Prototype:** V231 `bbafBudget` L12109 (render L12114-12130; wins for `VISTAS.presupuestos` at L12298). Deliberate differences: the parity table "Presupuestos (slice 18c)" and its rows of slice 18d.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Presupuesto y ejecución"; the year is the current one in `America/Guatemala` and the months January to the current one |
| 2 | Web | Sends `GET /api/v1/reports/budget-execution?year=2026&fromMonth=1&toMonth=11` |
| 3 | System | Checks both codes (E1) and the parameters (E2). In one read-only transaction (one snapshot): reads the year's approved versions (`APROBADA`, `REEMPLAZADA`) by number, the version in force and the original (BR-REP-017), and the lines of each; reads the range's months of the year's stored balances in one statement (`FinData.monthsOfYear`, each month what UC-FIN-004's read gives for that month alone; UC-REP-007 reads them so too); classifies every result account by the income statement's sections |
| 4 | System | Builds the rows, the sections' figures, the result and each figure's variation and judgement (Description); answers `200` |
| 5 | Web | Shows "Presupuesto y ejecución {año}" with the tag "Preliminar", the year and the months (`?anio=&de=&a=`), the version in force ("Versión {n}, aprobada el {fecha}") and the original's number when it differs. A table by section: Cuenta, Original (only when it differs), Presupuesto, Real, Variación, Var. %, the variation in the success tone when favourable and the error tone when not; each section's total and the result; the "Sin presupuesto" rows in italics. A row opens its months. "Imprimir" and "Descargar CSV" ("Web of slice 18d") |

#### Error Flows

Beyond the common error flows of `UseCase-FIN.md` ("Common to every report"):

**E1: No permission** [api] `AUTH_FORBIDDEN` (BR-APR-005, BR-REP-008)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` `budget.read` when the person lacks it, else `report.read` when they lack that |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `400` with `params.param` naming it when: `year` is not an integer, is before 2026 or after the next fiscal year (the years a version may exist for, BR-REP-015); `fromMonth` or `toMonth` is not an integer from 1 to 12; `fromMonth` is after `toMonth` (`params.param` `fromMonth`); `accountId` is not a UUID, or names no posting account of families 4, 5 and 6 of the company (another company's account answers the same, never its figures); or the request has an unknown parameter (`sort` included) |

**E3: Not signed in** [api] `AUTH_UNAUTHENTICATED`: `401`, as every authenticated request (UseCase-AUTH.md).

#### Alternative Flows

**A1: No approved version** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The year has no version `APROBADA` (none ever approved, or only drafts): `version` and `original` `null`; each section holds only its "Sin presupuesto" row with the actual of all its accounts; every `budget` 0, every `original`, `variationBp` and `favourable` `null`. A year with no periods (the next one, or one not opened) answers the same actual at zero |
| 2 | Web | Says "Sin presupuesto aprobado para {año}" above the actual, with a link to "Presupuestos" |

**A2: One account** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Opening an account's months (step 5), or the account card's link, sends `accountId` |
| 2 | System | `sections` holds only that account's section with its one row (its line in either version, or a budget of 0 when neither carries it), no "Sin presupuesto" row; the section's figures are that row's, and `result` is `null` (only the whole report adds up to the income statement) |

**A3: CSV** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | With `Accept: text/csv`, answers `presupuesto-y-ejecucion-<año>-<desde>-<hasta>.csv` (`<desde>`, `<hasta>` the months as two digits) in the common format: the header (Sección, Código, Cuenta, Mes, Original, Presupuesto, Real, Variación, Var. %), one line per row and month in the screen's order ("Sin presupuesto" with an empty code), then each section's total per month ("Total {sección}") and the result per month ("Resultado"); the percentage as a decimal with two places, empty when `null`; "Original" empty when `null`; no "PRELIMINAR" line. With `accountId`, that account's lines only. Writes `report.export` with the year and the months. At most a few hundred accounts by twelve months, so no size cap |

**A4: Print** (at Step 5)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Prints the company, "Presupuesto y ejecución {año}", the months, "PRELIMINAR", the version's number, and the table as shown; no request beyond the read |

#### API Endpoint

`GET /api/v1/reports/budget-execution`: synchronous, read-only, not a list and not paginated (a fixed order: the sections of BR-FIN-004, the accounts by code, "Sin presupuesto" last). No `If-Match`, no `Idempotency-Key`. CSV through `Accept: text/csv` (A3).

- **Parameters:** `year` (optional, integer, default the current fiscal year, from 2026 to the next one), `fromMonth` (optional, 1..12, default 1), `toMonth` (optional, 1..12, default the current month for the current year and 12 for any other), `accountId` (optional, UUID). **Filter whitelist:** those four. No sort.
- **Answer:** `year`, `fromMonth`, `toMonth`, `preliminary`, `version` (`{ id, number, approvedAt }` or `null`), `original` (`{ id, number }`, `null` when it is the version in force or there is none), `sections`, `result`.
  - A **figure:** `{ original, budget, actual, variation, variationBp, favourable }`, amounts in cents (signed integers), `original`, `variationBp` and `favourable` nullable. A **month:** a figure with `month` (`YYYY-MM`).
  - `sections`: `[{ key, rows, months, range }]`, `key` one of `NET_SALES`, `COST_OF_SALES`, `OPERATING_EXPENSES`, `OTHER_INCOME`, `FINANCIAL_ITEMS`; `rows`: `[{ account: { id, code, name, status, creditSide } | null, months, range }]` (`creditSide` the account's own direction, as UC-REP-011's lines carry it: the row's figures are in it); `months` the range's months in calendar order; `range` the figure over the whole range.
  - `result`: `{ months, range }`, `null` with `accountId` (A2).
- **Counts:** none. The actual is sums of the stored balances (C-001) of at most twelve months, the budget the lines of two versions ("Entities", "Slice 18d").

**Sample Response** `200`, shortened

```json
{ "year": 2026, "fromMonth": 1, "toMonth": 2, "preliminary": true,
  "version": { "id": "0193b1…", "number": 2, "approvedAt": "2026-03-02T16:00:00Z" },
  "original": { "id": "0193a7…", "number": 1 },
  "sections": [
    { "key": "NET_SALES",
      "rows": [
        { "account": { "id": "0193…", "code": "411010101", "name": "Ventas de servicios", "status": "ACTIVE", "creditSide": true },
          "months": [ { "month": "2026-01", "original": 1000000, "budget": 1100000, "actual": 1210000, "variation": 110000, "variationBp": 1000, "favourable": true },
                      { "month": "2026-02", "original": 1000000, "budget": 1100000, "actual": 990000, "variation": -110000, "variationBp": -1000, "favourable": false } ],
          "range": { "original": 2000000, "budget": 2200000, "actual": 2200000, "variation": 0, "variationBp": 0, "favourable": true } },
        { "account": null,
          "months": [ { "month": "2026-01", "original": 0, "budget": 0, "actual": 5000, "variation": 5000, "variationBp": null, "favourable": null }, … ],
          "range": { "original": 0, "budget": 0, "actual": 5000, "variation": 5000, "variationBp": null, "favourable": null } } ],
      "months": [ … ], "range": { "original": 2000000, "budget": 2200000, "actual": 2205000, "variation": 5000, "variationBp": 23, "favourable": true } } ],
  "result": { "months": [ … ], "range": { "original": 400000, "budget": 450000, "actual": 380000, "variation": -70000, "variationBp": -1556, "favourable": false } } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400).

#### Test Cases

The api tests live in `reporting` (`rep.BudgetExecutionApiTest`). They post manual entries on the result accounts through the ledger's API, and write the budget's versions as the owner past their guards' valid path, as `BudgetFixture` does (the budget's own endpoints are 18c's tests).

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-REP-016-01 | The report on screen | The current year's budget in force a modification of its original (the e2e stack seeds no budget: the spec makes and approves it, `approvedModification`); signed in as `FIN_GER`, then as the treasurer | Open "Presupuesto y ejecución"; open a row's months; print; download the CSV | The sections with their accounts, "Original" beside "Presupuesto", the variations in their tones, "Sin presupuesto" in italics, the result | The year and the months in the URL; the tag "Preliminar"; the print shows the company, the year and "PRELIMINAR"; the CSV downloads | e2e |
| TC-REP-016-02 | Agreement with the income statement | 2026: entries in January, February and April on an account of each of the seven sections of UC-FIN-004 (a sale, a sales discount under 4110105, a cost of sales, an operating expense, other income of family 42, a financial expense under 6130101, a financial income under 6130102), and a second operating expense on an account with no budget line; an expense entry voided; a version in force with lines on the seven first accounts; an entry of 2025 | `year=2026&fromMonth=1&toMonth=4`; then UC-FIN-004 for January to April and for each month alone | `200` | For every month and for the range: `NET_SALES`' actual equals UC-FIN-004's `NET_SALES`, `COST_OF_SALES`, `OPERATING_EXPENSES` and `OTHER_INCOME` theirs, `FINANCIAL_ITEMS` its `FINANCIAL_INCOME` − `FINANCIAL_EXPENSES`, the result its `result`, to the cent; the discount's row positive and subtracted in `NET_SALES`; the financial income's row credit less debit; each row's `account.creditSide` (sales and financial income `true`, the discount and the financial expense `false`); the voided entry and its reversal net to zero; 2025's entry in no figure | api |
| TC-REP-016-03 | The rows, the original and a modification | Version 1 approved with lines A and B; version 2 approved replacing it, with A changed, B removed and C added; actual on A, B, C and D (no line in either) | `GET` for the year | `200` | `version` 2 and `original` 1; rows A, B, C by code then "Sin presupuesto" holding D's actual; B's `budget` 0 and its `original` version 1's; A's `original` and `budget` differ month by month; in another company with version 1 alone in force, `original` `null` and every figure's `original` `null` | api |
| TC-REP-016-04 | Variation, basis points and favourable | A sales line of 1 000.00 a month and actual 1 100.00; a cost line of 500.00 and actual 550.00; an expense line with a month at 0 and actual 10.00 in it; a discount line of 100.00 and actual 80.00 | `GET` | `200` | Sales: variation 100.00, `variationBp` 1000, favourable; cost: 50.00, 1000, not favourable; the month at 0: `variationBp` `null`, `favourable` false; discount: −20.00, −2000, favourable (a contra account is a cost); a variation of 2 over a budget of 3 rounds to 6667 (half away from zero) | api |
| TC-REP-016-05 | No approved version | 2026 with a draft only, and actual in January; then 2027 (no periods) | `year=2026`; `year=2027` | `200` | `version` and `original` `null`; each section only its "Sin presupuesto" row with the actual; every `budget` 0, every `variationBp` and `favourable` `null`; 2027 all at zero, January to December | api |
| TC-REP-016-06 | One account | As TC-REP-016-03 | `accountId` of A; of D; of a group account; of an asset account; of another company's account | A: its section alone with its row, no "Sin presupuesto", `result` `null`; D: its row with `budget` 0; the other three `400 QUERY_PARAM_INVALID` with `params.param` `accountId` | Another company's figures never appear | api |
| TC-REP-016-07 | Parameters | The clock in November 2026 | No parameter; `year=2025`; `year=2028`; `year=x`; `fromMonth=0`; `toMonth=13`; `fromMonth=5&toMonth=4`; `accountId=x`; `sort=code` | No parameter: 2026, January to November; then `400 QUERY_PARAM_INVALID` eight times | `params.param` names each (`fromMonth` for the reversed range) | api |
| TC-REP-016-08 | Permission and session (BR-APR-005, BR-REP-008) | Users with each seeded profile; users with `budget.read` alone and `report.read` alone | `GET` as each; with no session | `200` for `ADMIN`, `CONTADOR`, `FIN_GER`, `AUDITOR`; `403 AUTH_FORBIDDEN` with `params.permission` `budget.read` for `TESORERIA`, `VENTAS_AUX`, `CAJERO`, `COMPRAS_AUX`, `COMPRAS_REV`, `LOG_GER`, `report.read` alone and no permission, with `report.read` for `budget.read` alone; `401` with no session | The same refusals for the CSV | api |
| TC-REP-016-09 | CSV | As TC-REP-016-03, January to February | `Accept: text/csv`; then with `accountId` | One line per row and month, the sections' totals and the result per month | Byte order mark; amounts and the percentage as decimal text, "Original" empty when `null`; one `report.export` with the year and the months; with `accountId` that account's lines only | api |
| TC-REP-016-10 | Tenant isolation | Versions, lines and entries in tenants A and B | `GET` as a reader of B | `200` | B's version, rows and actual only; A's accounts appear in no row | api |

---
