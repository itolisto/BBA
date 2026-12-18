### UC-REP-046: Budgeted income statement and the annual goal

**Goal:** The finance manager sees the year's budget as an income statement, beside the original and the actual, and how far the budgeted result is from the goal the company set.

**Description:** *V270, N-29 (T-BUD B4).* For a fiscal year, answers BR-FIN-004's sections of the income statement (UC-FIN-004's keys: `GROSS_SALES`, `SALES_DISCOUNTS`, `NET_SALES`, `COST_OF_SALES`, `GROSS_PROFIT`, `OPERATING_EXPENSES`, `OPERATING_RESULT`, `OTHER_INCOME`, `FINANCIAL_INCOME`, `FINANCIAL_EXPENSES`, `RESULT_BEFORE_TAX`) in four figures, in cents in each section's natural sign: `real` (the year's actual, `DimensionActuals`, BR-REP-020; for a year in progress, to date), `original` (the year's first approved version, per cell, BR-REP-017; `null` when the version shown is the original or the year has none), `budget` (the version shown: the year's version in force, or the one named by `versionId`, which may be a draft) and `variation` (`real` − `budget`). Each account section lists its accounts with any figure (`rows`); the computed sections have none. The budget's sections classify and subtract as the income statement does (a contra account of net sales, a financial expense), over the families 4 to 6 of the version's cells; the balance-sheet cells are not part of it. With no filter, `real`'s sections equal UC-FIN-004's for January to December of the year to the cent. `costCenterId` and `businessLineId` (`none` or a UUID) narrow every figure.

When the version shown carries an annual goal (BR-REP-037) the answer adds the `goal` block: the `goal`, the `projected` result before tax (that version's `RESULT_BEFORE_TAX` budget), the `difference` (`projected` − `goal`: positive is a surplus, negative a shortfall), `grossMarginBp` (the budget's gross profit over its net sales in basis points, half away from zero, `null` when net sales are 0 or below) and, only for a shortfall with 0 < gross profit ≤ net sales (a margin above 0 and up to 100 %), `extraSales`: the shortfall times net sales divided by gross profit, rounded up, the other expenses held constant (V270 `goalSummary` L31617). It is computed in exact integer arithmetic wider than 64 bits, never in floating point. Under a cost centre or business line filter the `goal` block is `null`, since the goal is the company's. *Provisional (design, 2026-12-15):* the statement is preliminary like the income statement (`preliminary: true`).

| Field | Value |
|---|---|
| Primary Actor | Budget reader holding `budget.read` and `report.read` |
| Trigger | "Estado de resultados" and "Meta anual de utilidad" on "Plan operativo" (`budgets`); changes the year, the version or a filter |

**Preconditions:** Permissions `budget.read` and `report.read` (the actual is the books'); `year` from the current fiscal year −3 to +5.

**Postconditions (Success):** none.

**Rules:** BR-REP-037, BR-FIN-004, BR-REP-017, BR-REP-020, BR-REP-014, BR-FIN-018, BR-FIN-001, BR-APR-005

**Prototype:** V270 L31448-31452 (the statement: net sales, cost, gross profit, operating expenses, operating result, other income, the two financial lines, the result before tax; Real, base, current, Real − current), `goalSummary` L31617 (the goal, the projected result, the surplus or shortfall, the extra sales), the goal's bounds at L30434. Left out: the in-table drill by family and the "selección" partial subtotals of V270's view (the account rows replace them).

**Counts:** none; one read of the year's approved versions and the version shown (at most 2 000 cells each), and one statement of the actual by cell (`DimensionActuals`, families 4 to 6, the dimension filters in SQL), all in one read-only transaction.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Estado de resultados" on "Plan operativo" for a year; optionally chooses a version or a filter |
| 2 | Web | Sends `GET /api/v1/reports/budget-income-statement?year=2027&versionId=<uuid>&businessLineId=<uuid>&costCenterId=none` |
| 3 | System | Checks both codes (E1) and the parameters (E2, E3) |
| 4 | System | In one read-only transaction (one snapshot): reads the year's approved versions and the version shown, their cells of families 4 to 6, and the year's actual by cell |
| 5 | System | Classifies each account with `IncomeSection`, sums each section for `real`, `original` and `budget` in its natural sign, computes the computed sections (BR-FIN-004), the `variation`, and, when the version shown has a goal and no filter is set, the `goal` block |
| 6 | System | Answers `200` |
| 7 | Web | Shows the table (Rubro, Real, Original, Presupuesto, Real − presupuesto) with each section's accounts under it, and "Meta anual de la empresa Q…, Resultado proyectado Q…, Excedente sobre la meta Q…" or "Faltante para la meta Q…" and, with `extraSales`, "Ventas adicionales estimadas Q… al margen bruto proyectado, manteniendo los demás gastos constantes" |

#### Error Flows

Beyond the common error flows of `UseCase-FIN.md` ("Common to every report"):

**E1: No permission** [api] `AUTH_FORBIDDEN` (BR-APR-005): `403` with `params.permission` `budget.read` when the person lacks it, else `report.read`.

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID` (BR-REP-037): `year` missing, repeated or not an integer from the current fiscal year −3 to +5; `versionId` not a UUID; `costCenterId` or `businessLineId` neither `none` nor a UUID; any other parameter: `400`, `params.param` naming it. A `versionId` of a version of another year: `400` with `params.param` `versionId`.

**E3: Not found** (at Step 3) [api] `RESOURCE_NOT_FOUND` (ADR-0004): a version, cost centre or business line that does not exist or belongs to another company: `404`, the same in every case.

**E4: Not signed in** [api] `AUTH_UNAUTHENTICATED`: `401`.

#### Alternative Flows

**A1: A year with no version** (at Step 4): no `versionId` and no version in force: `version` is `null`, `original` and `budget` and `variation` are `null`, `goal` is `null`; `real` is still shown (BR-REP-017: "Sin presupuesto").

**A2: The version shown is the original** (at Step 5): `original` is `null` in every section and `originalNumber` is `null`; when another version is shown, `originalNumber` is the first approved version's number (BR-REP-017).

**A3: No goal** (at Step 5): the version shown has none: `goal` is `null`; a goal of 0 is a goal (a result of 0 is its difference of 0). A goal of any sign within ±3 000 000 000 000 cents is shown as saved (BR-REP-037).

**A4: A surplus, a met goal, a margin out of reach** (at Step 5) (BR-REP-037): `difference` ≥ 0 gives `extraSales` `null`; a shortfall with gross profit 0 or below, or above net sales (a margin over 100 %), or net sales 0 or below, also gives `null`: the margin cannot answer.

**A5: A filter** (at Step 5): under `businessLineId` or `costCenterId` every figure is that dimension's and `goal` is `null`; for every account and month the filtered cells (the line's, "Sin asignar" included) sum to the unfiltered ones, as BR-REP-020 says.

#### API Endpoint

`GET /api/v1/reports/budget-income-statement`: synchronous, no paging, `200`. Parameters: `year` (required), `versionId`, `costCenterId`, `businessLineId` (optional; the last two `none` or a UUID). Sections in the order above; each section's `rows` by account code, then id. Money is integer cents.

**Sample Response** `200`

```json
{
  "year": 2027, "preliminary": true,
  "version": { "id": "0193a5c2-8a00-7b10-9c01-0000000000b1", "number": 3, "status": "APROBADA" }, "originalNumber": 1,
  "sections": [
    { "key": "NET_SALES", "real": 900000, "original": 950000, "budget": 1000000, "variation": -100000,
      "rows": [ { "accountId": "0193a5c2-8a00-7b10-9c01-0000000000a1", "real": 900000, "original": 950000, "budget": 1000000, "variation": -100000 } ] },
    { "key": "GROSS_PROFIT", "real": 280000, "original": 300000, "budget": 300000, "variation": -20000, "rows": [] }
  ],
  "goal": { "goal": 200000, "projected": 100000, "difference": -100000, "grossMarginBp": 3000, "extraSales": 333334 }
}
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `RESOURCE_NOT_FOUND` (404)

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-REP-046-01 | The statement and the goal on screen | A draft of next year (a fixture through the API) with net sales 10 000 000 cents, cost of sales 6 000 000 and operating expenses 3 000 000 (a result of 1 000 000) and a goal of 2 500 000; `contador@` | Opens "Plan operativo", the draft, "Estado de resultados" and "Meta anual de utilidad" | The sections with Real, Original, Presupuesto and the difference; the goal Q25,000.00, the projected result Q10,000.00, "Faltante para la meta" Q15,000.00 and "Ventas adicionales estimadas" Q37,500.00 (15 000 ÷ 40 % margin) | The draft is discarded in `finally` | e2e |
| TC-REP-046-02 | The sections and the variation | A version in force: gross sales 1 200 000, discounts 200 000, cost of sales 600 000, operating expenses 250 000, other income 20 000, financial income 10 000, financial expenses 30 000; the books with other figures | `GET` for the year | `NET_SALES` budget 1 000 000, `GROSS_PROFIT` 400 000, `OPERATING_RESULT` 150 000, `RESULT_BEFORE_TAX` 150 000; each `variation` is `real` − `budget`; the balance-sheet cells are in no section | With no filter `real`'s sections equal UC-FIN-004's for the same months to the cent | api |
| TC-REP-046-03 | The goal, the surplus and the extra sales | Net sales 1 000 000, cost of sales 700 000, operating expenses 200 000 (gross profit 300 000, result 100 000) | A goal of 200 000; of 100 000; of 50 000; of −2 000 000; of 0 | `difference` −100 000, `grossMarginBp` 3 000 and `extraSales` 333 334 (100 000 × 1 000 000 ÷ 300 000 = 333 333.3, up); 0 and `null`; 50 000 and `null`; 2 100 000 and `null`; 100 000 and `null` (a goal of 0 is a goal) | `projected` is 100 000 in each; `extraSales` is exact at the bounds: a shortfall of 3 000 000 000 000 against net sales of 700 000 000 000 000 and gross profit of 300 000 000 000 000 gives 7 000 000 000 000 (the product exceeds 64 bits) | api |
| TC-REP-046-04 | A margin that cannot answer | A shortfall with gross profit 0 (cost equals net sales); with cost above net sales (gross profit −100 000); with cost of −200 000 (gross profit above net sales); net sales 0 | `GET` each | `goal` with `difference` negative and `extraSales` `null` in each; `grossMarginBp` `null` when net sales are 0 | | api |
| TC-REP-046-05 | Which version | Version 1 approved (the original), version 2 in force (goal 100 000), a draft 3 (goal 500 000), a version of another year | `GET` with no version; with the draft; with version 1; a year with none; with the other year's version; with another company's id | Version 2's figures, `originalNumber` 1, its goal; the draft's figures and goal with the original beside it; version 1 with `original` `null`; `version` `null`, `real` still shown, `goal` `null`; `400 QUERY_PARAM_INVALID` with `params.param` `versionId`; `404 RESOURCE_NOT_FOUND` | | api |
| TC-REP-046-06 | Filters | Two business lines and cells with none; a cost centre | `GET` with each line, `none`, a cost centre, and the three summed | Each answer is that dimension's; the lines' and "Sin asignar" figures add up to the unfiltered ones; `goal` `null` under every filter | | api |
| TC-REP-046-07 | Permissions, parameters and tenant isolation | A user with only `budget.read`; one with only `report.read`; another company's version and business line | `GET`; a year −4 and +6; an unknown parameter; `versionId=abc` | `403 AUTH_FORBIDDEN` with `params.permission` `report.read`, then `budget.read`; `400 QUERY_PARAM_INVALID` with `params.param`; `404 RESOURCE_NOT_FOUND`, the same for a missing id | No figure of another company in any answer | api |

---
