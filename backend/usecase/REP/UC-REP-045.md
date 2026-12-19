### UC-REP-045: Simulate: compute twelve months per cell, store nothing

**Goal:** A person who prepares a budget tries a rate, a fixed amount, a group's rate or an account's exception on a base and sees the twelve months of every cell before saving anything.

**Description:** *V270, N-24 (T-BUD B4).* A calculator: from the rows the web sends (the base of UC-REP-044, or any twelve-month cells of a draft, a segment or the version in force) and the parameters, answers each cell's twelve months in integer cents, and stores nothing. The web then saves the result through UC-REP-013 (a whole draft) or UC-REP-035 (a segment), with the parameters as the record's `simulation` (BR-REP-035). `reporting.rep.BudgetSimulator` is a pure function of the rows and the parameters; the endpoint only validates, resolves the cells' accounts and dimensions and calls it. The computation, in this order (V270 `projected` L30244, BR-REP-035):

1. **The even spread of the base** (`spread` `EVEN`, allowed only when the adjustment covers all twelve months, E1): each row's annual amount is spread in twelve equal parts, January to November `trunc(annual ÷ 12)` toward zero and December the rest (as BR-REP-014; V270 gives the rest to the first months).
2. **The general adjustment** (`adjustment`) over its `months` (distinct 1 to 12, all twelve when absent), on every row. `PERCENT`: each month `n` becomes `round_half_away_from_zero(n × (10 000 + rate) ÷ 10 000)`, the rate in basis points from −10 000 to 100 000 (500 is 5 %); under `EVEN` with all twelve months the percentage is applied to the annual amount and the result spread as in 1. `FIXED`: the amount (cents, any sign, up to ±30 000 000 000) is added in each chosen month to each account, split among that account's rows by the weights `|n|` of their amounts in that month (all weights 0: equal weights); each row gets `floor(|amount| × weight ÷ total weight)`, and the cents left go one each to the rows with the largest remainders `|amount| × weight mod total weight`, a tie going to the row first in the order cost centre id, business line id, an empty id last (V270 L30317-30324); the sign of the amount applies to the shares.
3. **The group rates** (`groups`, at most 20): each names a set of cells and a percentage; the cells' months over the general adjustment's months become the percentage of the **base** (not of step 2's result), replacing it (under `EVEN` a percentage over all twelve months is applied to the annual amount and spread, as in 2). A cell is in at most one group.
4. **The exceptions** (`exceptions`, at most 2 000): each names an account (all its rows, or the distinct `cells` given) and months of its own, with `PERCENT` (of the base, as 2, `EVEN` included), `FIXED` (split as 2 among the named rows only) or `PRICE`: `price` (cents per unit) × `units` (thousandths), `round_half_away_from_zero(price × units ÷ 1 000)` being the target total of the named rows in each of its months, the difference from their base total split as `FIXED`. An exception replaces the result of its cells in its months; no cell and month is under two exceptions.
5. **The final overrides** (`overrides`): one amount per cell and month, replacing whatever the steps before gave.

Every resulting month is within ±30 000 000 000 cents (±Q300,000,000.00) and every rate within its range; a request that breaks a limit is refused whole (`REP_BUDGET_SIMULATION_INVALID`, `reason`), the first failure in the order of Step 4 below. The rows' own accounts and dimensions must exist in the company, not be saveable: UC-REP-013 and UC-REP-035 refuse at the save what a budget may not carry. A line manager (`budget_segment.prepare` alone) may name only cells of the business lines they manage (BR-REP-030).

**The effect on the result before tax** (*V338, C-REP-1; BR-REP-038*): the answer also gives `resultBeforeTax` `{ base, projected }`, twelve months each in cents, for the request's `scope` (`costCenterId`, `businessLineId`, both optional; absent is the whole company). `base[m]` is the result before tax (BR-FIN-004) of the base year's actual (BR-REP-036: December the average of January to November while its period is not closed) of every income-statement account in the scope, in month m: what an account is credited less what it is debited, whichever section it is in. `projected[m]` is `base[m]` plus, for each row, its resulting month less its sent month, signed by its account's section (BR-FIN-004: the credit sections add, the debit sections subtract; an account outside families 4 to 6 weighs nothing). The footer's variation therefore always equals the rows' change, whatever the scope's other accounts hold. A line manager's base holds only the cells of the lines they manage. Nothing is stored, audited or approved; repeating the request gives the same answer.

| Field | Value |
|---|---|
| Primary Actor | Budget preparer (`budget.prepare`) or line manager (`budget_segment.prepare`) |
| Trigger | "Simular" on "Simulación" |

**Preconditions:** Permission `budget.prepare` or `budget_segment.prepare`; `year` from the current fiscal year −3 to +5.

**Postconditions (Success):** none; no row, no `audit_event`.

**Rules:** BR-REP-035, BR-REP-038, BR-REP-014, BR-REP-030, BR-APR-005

**Prototype:** V270 `projected` L30244-L30304 (the order above), `simulate` L30305-30324 (the fixed amount's split), `adjust` L30462 (the percentage and its bounds), the manual's trial (Manual técnico de Presupuestos, p. 12: "Excepción reversible"). Left out (the T-BUD list, B4 section 10): named scenarios and the 80-plan cap (a draft plays that role), the sample mode, the projection's per-unit lists in the account picker beyond B1's filters.

**Counts:** the accounts and dimensions of the rows are resolved in one lookup each; the result before tax (*V338, C-REP-1*) reads the base year's actual of every income-statement account of the scope in one read (`DimensionActuals`, aggregated by account, cost centre, business line and month: there is no cell cap) and the rows' account codes in one lookup; nothing is written.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Has the base loaded (UC-REP-044), chooses the general adjustment, optionally group rates, exceptions and final amounts, and clicks "Simular" |
| 2 | Web | Sends `POST /api/v1/budget-simulations` with the rows and the parameters |
| 3 | System | Checks the permission (E3) and the body's shape (E5); resolves the accounts, cost centres and business lines of the rows in the company (E6); for a caller with `budget_segment.prepare` alone, checks the business lines (E7) |
| 4 | System | Validates the parameters in this order and stops at the first failure: no rows (`EMPTY`), the even spread over less than the whole year (`EVEN_NEEDS_YEAR`), a rate outside its range (`RATE_RANGE`), a fixed amount, a price, units or an override beyond their limits (`AMOUNT_RANGE`), a cell in two groups (`GROUP_OVERLAP`), a cell and month in two exceptions (`EXCEPTION_OVERLAP`), two overrides for a cell and month (`OVERRIDE_DUPLICATE`) |
| 5 | System | Computes the twelve steps above with `BudgetSimulator`, in integers; if a result month is beyond ±30 000 000 000 cents, refuses with `AMOUNT_RANGE` and the cell and month |
| 6 | System | Answers `200` with each row's months in the order sent, its annual amount and its change from the base, and the totals |
| 7 | Web | Shows the result beside the base; "Aplicar a un borrador" or "Aplicar a un segmento" saves it through UC-REP-013 or UC-REP-035 with the parameters as the `simulation` |

#### Error Flows

**E1: The even spread needs the whole year** (at Step 4) `REP_BUDGET_SIMULATION_INVALID` (BR-REP-035): `spread` `EVEN` while `adjustment.months` is not all twelve months: `422` with `params.reason` `EVEN_NEEDS_YEAR`.

**E2: Nothing to simulate** (at Step 4) `REP_BUDGET_SIMULATION_INVALID` (BR-REP-035): `rows` empty, a group with no `cells`, or an exception whose account has no row (or whose `cells` name none of its rows): `422` with `params.reason` `EMPTY` and `params.index` of the group or exception.

**E3: No permission** [api] `AUTH_FORBIDDEN` (BR-APR-005): without `budget.prepare` and without `budget_segment.prepare`: `403` with `params.permission` `budget.prepare`.

**E4: A limit broken** (at Steps 4 and 5) `REP_BUDGET_SIMULATION_INVALID` (BR-REP-035): `422` with `params.reason` and where it applies `params.index` (the position in `groups`, `exceptions` or `overrides`), `params.accountId`, `params.costCenterId`, `params.businessLineId` and `params.month`:

| `reason` | When |
|---|---|
| `RATE_RANGE` | a percentage (general, a group's or an exception's) below −10 000 or above 100 000 basis points |
| `AMOUNT_RANGE` | a fixed amount, an override, `price` or `units` below 0 where it must not be, or beyond ±30 000 000 000 cents (a price times units beyond 30 000 000 000), or a resulting month beyond ±30 000 000 000 |
| `GROUP_OVERLAP` | a cell in two groups (`index` of the later group) |
| `EXCEPTION_OVERLAP` | a cell and month under two exceptions (`index` of the later; `month`) |
| `OVERRIDE_DUPLICATE` | two overrides for one cell and month (`index` of the later; `month`) |

**E5: Invalid shape** (at Step 3) [api] `VALIDATION_FAILED`: `400` with the field codes: `rows[n].months` not twelve integers (`INVALID_FORMAT`) or a month beyond ±30 000 000 000 (`OUT_OF_RANGE`); a cell twice in `rows` (`NOT_UNIQUE`); `adjustment.kind`, `spread` or an exception's `kind` outside their values (`NOT_ALLOWED_VALUE`); a missing `value`, `price` or `units`, or one that is not an integer (`REQUIRED`, `INVALID_FORMAT`); `months` with a value outside 1 to 12 or repeated (`OUT_OF_RANGE`, `NOT_UNIQUE`); a group, exception or override cell that is none of the `rows` (`groups[n].cells[m]`, `exceptions[n].cells[m]`, `overrides[n].cell`: `REFERENCE_NOT_FOUND`); more than 20 `groups`, 2 000 `exceptions` or `rows` × 12 `overrides` (`TOO_LONG` with `max`); an unknown field (`UNKNOWN_FIELD`); more than 2 000 `rows`: `422 REP_BUDGET_TOO_MANY_LINES` with `params.max`, a result a draft could not carry.

**E6: Not found** (at Step 3) [api] `VALIDATION_FAILED` (ADR-0004): an account, cost centre or business line of a row, or the cost centre or business line of the `scope`, that does not exist or belongs to another company: `400` with `rows[n].accountId`, `rows[n].costCenterId`, `rows[n].businessLineId`, `scope.costCenterId` or `scope.businessLineId` `REFERENCE_NOT_FOUND`, the same in every case; a `scope` field that is not one of the two is `UNKNOWN_FIELD`.

**E7: A business line the caller does not manage** (at Step 3) `REP_BUDGET_LINE_NOT_MANAGED` (BR-REP-030): a caller with `budget_segment.prepare` alone sends a row of a business line they do not manage, or with none: `403` with `params.businessLineId` (absent for none); a holder of `budget.prepare` is never refused. The same refusal, with `params.businessLineId`, for a `scope.businessLineId` they do not manage.

**E8: Year out of range, not signed in** (at Step 3) [api] `VALIDATION_FAILED`, `AUTH_UNAUTHENTICATED`: the year is in the body, so `year` outside the current fiscal year −3 to +5 is `400` with `year` `OUT_OF_RANGE`; without a session `401`.

#### Alternative Flows

**A1: The manual's trial** (at Steps 4 and 5) (BR-REP-035): twelve months of Q1,000.00 with `PERCENT` 500: every month 105 000 cents, the year Q12,600.00; an override of 120 000 in August: Q12,750.00; the override removed: Q12,600.00; an override of 0 in August: Q11,550.00 (TC-REP-045-02).

**A2: A group over part of the year** (at Step 5): the general adjustment covers months 1 to 6; a group's rate covers the same months and leaves 7 to 12 at the base.

**A3: A fixed amount on an account with several cells** (at Step 5) (BR-REP-035): each account receives the whole amount in each chosen month, split among its own cells by weights; two accounts never share one amount.

**A4: The result is saved with its parameters** (after Step 7): the web sends the parameters (without the rows) as `simulation` with the lines of UC-REP-013 or UC-REP-035; the system keeps them for the record and never recomputes them (BR-REP-035).

#### API Endpoint

`POST /api/v1/budget-simulations`: synchronous, `200` (nothing is created, so no `201` or `Location`), no `If-Match`, no `Idempotency-Key` (a calculation; repeating it gives the same answer), no paging. Money is integer cents; rates in basis points.

**Sample Request**

```json
{
  "year": 2027,
  "rows": [
    { "accountId": "0193a5c2-8a00-7b10-9c01-0000000000a1", "costCenterId": null, "businessLineId": null,
      "months": [100000, 100000, 100000, 100000, 100000, 100000, 100000, 100000, 100000, 100000, 100000, 100000] }
  ],
  "adjustment": { "kind": "PERCENT", "value": 500, "months": [1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12] },
  "spread": "MONTHLY",
  "groups": [],
  "exceptions": [],
  "overrides": [ { "cell": { "accountId": "0193a5c2-8a00-7b10-9c01-0000000000a1", "costCenterId": null, "businessLineId": null }, "month": 8, "amount": 120000 } ],
  "scope": { "costCenterId": null, "businessLineId": null }
}
```

`adjustment.kind` is `PERCENT` (`value` basis points) or `FIXED` (`value` cents); `spread` `MONTHLY` or `EVEN`; a group is `{ "cells": [{ "accountId", "costCenterId"?, "businessLineId"? }], "rate": 1000 }`; an exception is `{ "accountId", "cells"?: [{ "costCenterId"?, "businessLineId"? }], "kind": "PERCENT" | "FIXED" | "PRICE", "value"? (PERCENT, FIXED), "price"? and "units"? (PRICE, units in thousandths), "months"? }`; an override is `{ "cell", "month", "amount" }`; `scope` is `{ "costCenterId"?, "businessLineId"? }`.

**Sample Response** `200`

```json
{
  "year": 2027,
  "items": [
    { "accountId": "0193a5c2-8a00-7b10-9c01-0000000000a1", "costCenterId": null, "businessLineId": null,
      "months": [105000, 105000, 105000, 105000, 105000, 105000, 105000, 120000, 105000, 105000, 105000, 105000], "annual": 1275000, "base": 1200000, "change": 75000 }
  ],
  "totals": { "base": 1200000, "annual": 1275000, "change": 75000 },
  "resultBeforeTax": { "base": [0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0], "projected": [-5000, -5000, -5000, -5000, -5000, -5000, -5000, -20000, -5000, -5000, -5000, -5000] }
}
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `REP_BUDGET_LINE_NOT_MANAGED` (403), `VALIDATION_FAILED` (400), `REP_BUDGET_TOO_MANY_LINES` (422), `REP_BUDGET_SIMULATION_INVALID` (422)

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-REP-045-01 | Simulate on last year's base and apply it to a draft | A 2026 actual in the demo books; `contador@`; no draft of 2027 | "Simulación": year 2027, families 4 to 6, base from 2026, +5 %, "Simular", "Aplicar a un borrador" | The result shows each cell's annual as the base's annual times 1.05 (rounded per month); the new draft holds the result's lines | The saved version's `simulation` holds the parameters; the draft is discarded in `finally` | e2e |
| TC-REP-045-02 | The manual's trial | One cell, twelve months of 100 000 | `PERCENT` 500 over all months; then an override of 120 000 in August; then the override removed; then an override of 0 in August | Every month 105 000, annual 1 260 000; annual 1 275 000; annual 1 260 000; annual 1 155 000 (August 0) | The totals `change` 60 000, 75 000, 60 000, −45 000; nothing stored, no `audit_event` | api |
| TC-REP-045-03 | Basis points and rounding half away from zero | One cell with months 1 001, 1 010, −1 001, −1 010 and zeros | `PERCENT` 500; `PERCENT` −500; `PERCENT` −10 000; `PERCENT` 100 000; `PERCENT` 100 001; `PERCENT` −10 001 | At +5 %: 1 051 (1 051.05), 1 061 (1 060.5, a half goes up), −1 051, −1 061 (a half goes down for a negative); at −5 %: 951, 960 (959.5), −951, −960; at −100 %: all 0; at +1 000 %: 11 011; `422 REP_BUDGET_SIMULATION_INVALID` `RATE_RANGE` for 100 001 and −10 001 | A half is never rounded toward zero, for a negative amount too | api |
| TC-REP-045-04 | A fixed amount split by the largest remainder | Account A with cells c1 and c2 (c1 first in the order) with January 300 and 100; weights 100 and 200 in February; zeros in March; account B with one cell of 50 in January | `FIXED` 10 over months 1, 2 and 3; `FIXED` 5 over month 3 alone; `FIXED` −10 over month 1; the first again with the rows sent in the other order | January: c1 308, c2 102 (shares 7.5 and 2.5: 7 and 2, one cent left, tied remainders go to c1); February: 103 and 207 (3.33 and 6.67: remainders 100 and 200 of 300, the cent to the larger); March (weights all 0, so equal): 5 and 5 for 10, and with 5: 3 and 2 (2.5 each, the cent to c1); B receives the whole 10 each month (60 in January); at −10 in January: 292 and 98 | The shares sum to the amount in every month and account; the order of the rows sent does not change the result | api |
| TC-REP-045-05 | Group rates | 21 cells in distinct accounts, base 1 000 per month; the general adjustment +5 % over months 1 to 6 | One group of one cell at +10 % (1 000 basis points); then 20 groups; then 21; then one cell in two groups | The group's cell 1 100 in months 1 to 6 (10 % of the base, not of 1 050) and 1 000 in 7 to 12; the others 1 050 in 1 to 6; 20 groups accepted; `400 VALIDATION_FAILED` `groups` `TOO_LONG` with `max` 20; `422 REP_BUDGET_SIMULATION_INVALID` `GROUP_OVERLAP` with `index` 1, `accountId` and the dimensions | A group with no cells: `422` `EMPTY` with `index` | api |
| TC-REP-045-06 | Exceptions: percentage, fixed, price times units, no overlap | Account A with c1 and c2 (300 and 100 in every month), the general adjustment +5 % | An exception of A at −10 % in months 3 and 4; one at `PRICE` price 333 units 1 500 in month 5; two exceptions of A both naming month 3; one naming c1 only in month 3 beside one of the whole account in months 3 and 4; an exception of an account with no row | Months 3 and 4: 270 and 90 (the base less 10 %, not compounded with the +5 %); month 5: target round(333 × 1 500 ÷ 1 000) = round(499.5) = 500, so 375 and 125 (the difference 100 split by 300 and 100); `EXCEPTION_OVERLAP` with `index` 1 and `month` 3 for both overlaps (each in its own request); `EMPTY` with `index` | The month 1, 2, 6 to 12 keep the general +5 % | api |
| TC-REP-045-07 | Final overrides | A cell with a group, an exception and an override on the same month | One override per cell and month; two for one cell and month; an override of 30 000 000 001; of −30 000 000 000; one naming a cell not in the rows | The override wins over the group and the exception; `422 REP_BUDGET_SIMULATION_INVALID` `OVERRIDE_DUPLICATE` with `index` 1 and `month`; `AMOUNT_RANGE`; the negative limit accepted; `400 VALIDATION_FAILED` `overrides[0].cell` `REFERENCE_NOT_FOUND` | | api |
| TC-REP-045-08 | The even spread, only over the whole year | A cell whose months are eleven of 90 909 and a December of 4 (annual 1 000 003); one with the annual −1 000 003 | `EVEN` with `PERCENT` 0 over all months; `EVEN` with `PERCENT` 500; `EVEN` with `PERCENT` 0 over months 1 to 11; `EVEN` with `FIXED` 120 over all months | January to November 83 333 and December 83 340 (1 000 003 = 11 × 83 333 + 83 340); at +5 %: the annual is round(1 000 003 × 1.05) = 1 050 003, January to November 87 500 and December 87 503; `422 REP_BUDGET_SIMULATION_INVALID` `EVEN_NEEDS_YEAR`; with `FIXED` 120: January to November 83 453 and December 83 460; the negative cell: −83 333 and December −83 340 | The twelve months always add up to the annual amount | api |
| TC-REP-045-09 | The monthly limit | A cell with a month of 29 999 999 999 and a zero cell | `PERCENT` 1; `FIXED` 30 000 000 000 on the zero cell; `FIXED` 30 000 000 001; `FIXED` −30 000 000 000; a row with a month of 30 000 000 001 | `422 AMOUNT_RANGE` with `month` and the cell (29 999 999 999 × 1.0001 = 30 002 999 999); 30 000 000 000 accepted; `422 AMOUNT_RANGE` with no cell; −30 000 000 000 accepted; `400 VALIDATION_FAILED` `rows[0].months[n]` `OUT_OF_RANGE` | The first failure in the order of Step 4 wins | api |
| TC-REP-045-10 | Nothing to simulate | | `rows` empty; 2 001 rows; an exception of an account with no row | `422 REP_BUDGET_SIMULATION_INVALID` `EMPTY`; `422 REP_BUDGET_TOO_MANY_LINES` with `params.max`; `EMPTY` with `index` | | api |
| TC-REP-045-11 | Permissions, line manager, tenant isolation, nothing stored | A user with neither code; a manager of line 01 only; another company's account and cost centre | `POST` as each; rows of lines 01, 02 and none as the manager; another company's account; a repeated request; a year −4 | `403 AUTH_FORBIDDEN` with `params.permission` `budget.prepare`; line 01 `200`, line 02 and none `403 REP_BUDGET_LINE_NOT_MANAGED`; `400 VALIDATION_FAILED` `rows[0].accountId` `REFERENCE_NOT_FOUND`, the same for a missing id; the same answer both times; `400` `year` `OUT_OF_RANGE` | No `budget_version`, `budget_segment` or `audit_event` row is added by any call | api |
| TC-REP-045-12 | The effect on the result before tax equals the signed change of the rows (BR-REP-038) | A 2026 sale of 110 000 in January and a cost of 22 000 in February; December of 2026 not closed | `PERCENT` 500 on a sales row of 1 000 a month and a salaries row of 100 a month; then December closed | `base` January 110 000, February −22 000, December 8 000 (each cell's average); `projected` is `base` plus 45 every month (+50 from sales, −5 from salaries); the year's variation 540; with December closed its base is the real 0 | Nothing stored, no `audit_event` | api |
| TC-REP-045-13 | The financial income adds to the result and the financial expense subtracts from it (BR-FIN-004) | Accounts 613010201 (6130102) and 613010101 (6130101) | `FIXED` 100 on a row of each, alone and together | +100, −100 and 0 a month over the base | The section of the code, not the family, decides the sign | api |
| TC-REP-045-14 | The scope, and a line manager's lines | A posted sale with no business line; a manager of line 01 | The company's base; `scope.businessLineId` line 01; another company's cost centre; an unknown scope field; the manager with no scope, with line 01 and with line 02 | The company's base has the sale and line 01's does not; `400` `scope.costCenterId` `REFERENCE_NOT_FOUND`; `UNKNOWN_FIELD`; the manager's base is 0 (the sale has no line), line 01 `200`, line 02 `403 REP_BUDGET_LINE_NOT_MANAGED` with `params.businessLineId` | | api |
| TC-REP-045-15 | The period selector and the footer (BR-REP-038) | `contador@`; the 2026 actual of the demo books | "Simulación": year 2027, families 4 to 6, base from 2026, +5 %, "Calcular"; "Período" "Todo el año", then a month | The figure "Efecto anual en utilidad antes de impuestos" and, under the table, "Utilidad antes de impuestos" with "Utilidad actual", "Utilidad proyectada", "Variación" and "Aumento", "Disminución" or "Sin cambio"; choosing a month changes the figure to "Efecto de {mes} …" and puts `?mes=` in the URL; reloading keeps the month | The sign is in the text; the variation is the sum of the months | e2e |

---
