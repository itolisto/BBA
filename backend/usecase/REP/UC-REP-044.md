### UC-REP-044: Last year's actual as a base, by cell

**Goal:** A person who prepares the budget of a year starts from what the books say happened the year before, cell by cell, instead of typing it.

**Description:** *V270, N-24 (T-BUD B4).* For a budget year Y, answers the actual of year Y − 1 by cell (account, cost centre, business line, each dimension optional, "Sin asignar" where a line carries none): twelve monthly amounts in integer cents in the account's own direction (BR-REP-014), read as the execution report reads the actual (posted and voided entries alike, the year-end closing lines apart, `reporting.fin.DimensionActuals`, BR-REP-020, BR-FIN-018). December is the average of January to November, rounded half away from zero, while December's accounting period of Y − 1 is not `CLOSED`, and the real December once it is closed (BR-REP-036); `decemberBasis` says which. Only the cells of a budgetable, active posting account (BR-REP-014) with an amount in some month are listed, so every row can be saved in a draft. `families` (1 to 6, default 4, 5 and 6) and the optional cost centre and business line narrow it. A base of more than 2 000 cells is refused, the cap of a version (BR-REP-014). A read: nothing is stored or audited; the web feeds the rows to UC-REP-045. A year before the books began answers an empty list. *Provisional (design, 2026-12-15):* a holder of `budget_segment.prepare` alone is answered only for the business lines they manage (BR-REP-030), so this read never shows an actual the person could not prepare; a holder of `budget.prepare` is answered whole.

| Field | Value |
|---|---|
| Primary Actor | Budget preparer (`budget.prepare`) or line manager (`budget_segment.prepare`) |
| Trigger | "Simulación": the person chooses the year and the families and asks for the base |

**Preconditions:** Permission `budget.prepare` or `budget_segment.prepare`; `year` from the current fiscal year −3 to +5.

**Postconditions (Success):** none.

**Rules:** BR-REP-036, BR-REP-020, BR-REP-014, BR-REP-030, BR-APR-005

**Prototype:** V270 `projected` L30244 and the plan's `history` (the real year a plan is built from, L30424-30425); the December average is V270's base rule (N-24).

**Counts:** none; one statement of the year Y − 1's cells (`DimensionActuals`, with the families and dimension filters in SQL, no new index), one read of December's period and one of the accounts' flags, all in the request.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Simulación", chooses the year, the families and, optionally, a cost centre and a business line, and asks for the base |
| 2 | Web | Sends `GET /api/v1/budget-years/2027/base?families=4,5,6&businessLineId=<uuid>&costCenterId=none` |
| 3 | System | Checks the permission (E1) and the parameters (E2); for a caller with `budget_segment.prepare` alone, narrows to the business lines they manage (E4) |
| 4 | System | In one read-only transaction: reads the cells of year Y − 1 from `DimensionActuals`, the budgetable active posting accounts among them, and the status of December's period of Y − 1 (a period that does not exist counts as not closed) |
| 5 | System | Builds each cell's twelve months in its direction; while December is not `CLOSED`, sets December to the average of January to November, `round_half_away_from_zero(sum ÷ 11)`; leaves out a cell whose twelve months are all 0; refuses more than 2 000 cells (E3) |
| 6 | System | Answers `200` with the cells ordered by account code, cost centre code, business line code, an empty dimension last, then ids |
| 7 | Web | Shows the base, "Diciembre: promedio de enero a noviembre" or "Diciembre real", and offers "Simular" |

#### Error Flows

**E1: No permission** [api] `AUTH_FORBIDDEN` (BR-APR-005): without `budget.prepare` and without `budget_segment.prepare`: `403` with `params.permission` `budget.prepare`.

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID` (BR-REP-036): `year` missing, repeated or not an integer from the current fiscal year −3 to +5; `families` not a list of distinct digits 1 to 6; `costCenterId` or `businessLineId` neither `none` nor a UUID; any other parameter (`sort` included): `400`, `params.param` naming it. A cost centre or business line that does not exist or belongs to another company: `404 RESOURCE_NOT_FOUND`, the same in every case (ADR-0004).

**E3: Too many cells** (at Step 5) `REP_BUDGET_BASE_TOO_LARGE` (BR-REP-036, BR-REP-014): more than 2 000 cells after the filters: `422` with `params.count` and `params.max` (2000); the person narrows the families or the dimensions.

**E4: A business line the caller does not manage** (at Step 3) `REP_BUDGET_LINE_NOT_MANAGED` (BR-REP-030): a caller with `budget_segment.prepare` alone names a `businessLineId` they do not manage, or `none`: `403` with `params.businessLineId` (absent for `none`); a caller holding `budget.prepare` is never refused.

**E5: Not signed in** [api] `AUTH_UNAUTHENTICATED`: `401`, as every authenticated request.

#### Alternative Flows

**A1: December closed** (at Step 5) (BR-REP-036): the period of December of Y − 1 is `CLOSED`: December is the real month, `decemberBasis` `ACTUAL`; while it is `FUTURE` or `OPEN`, `decemberBasis` is `AVERAGE`.

**A2: A line manager with no lines** (at Step 3): a caller with `budget_segment.prepare` alone who manages no business line answers `200` with an empty list.

**A3: Nothing in the year before** (at Step 4): no cell has an amount: `200` with `items` empty; the simulation then answers `EMPTY` (UC-REP-045 E2).

#### API Endpoint

`GET /api/v1/budget-years/{year}/base`: synchronous, no paging (at most 2 000 cells), `200`, fixed order as Step 6 says, no `sort`. Parameters: `families` (optional, comma-separated), `costCenterId` and `businessLineId` (optional: `none` or a UUID). Money is integer cents.

**Sample Response** `200`

```json
{
  "year": 2027, "baseYear": 2026, "decemberBasis": "AVERAGE", "families": [4, 5, 6],
  "items": [
    { "accountId": "0193a5c2-8a00-7b10-9c01-0000000000a1", "costCenterId": "0193a5c2-8a00-7b10-9c01-0000000000d1", "businessLineId": null,
      "creditSide": false, "months": [100000, 100000, 100000, 100000, 100000, 100000, 100000, 100000, 100000, 100000, 100000, 100000], "annual": 1200000 }
  ]
}
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `REP_BUDGET_LINE_NOT_MANAGED` (403), `QUERY_PARAM_INVALID` (400), `RESOURCE_NOT_FOUND` (404), `REP_BUDGET_BASE_TOO_LARGE` (422)

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-REP-044-01 | The base by cell in its direction | 2026 postings: an expense account debited 1 000.00 in January and credited 200.00 in February on one cost centre; an income account credited; a posted entry later voided; a year-end closing | `GET` the base of 2027 for families 4, 5 and 6 | January 100 000 and February −20 000 on the expense cell (debit less credit), the income cell in credit less debit; the voided entry counts as the books count it (BR-FIN-001); the closing lines are out | For each account and month the cells add up to its movement in `account_period_balance` | api |
| TC-REP-044-02 | December as the average, then real | January to November of a cell sum 1 000 005 cents and 1 000 004 for another; December's period `OPEN`; then closed with 80 000 posted | `GET` before and after the close; a cell whose January to November sum is −1 000 005 | December 90 910 (1 000 005 ÷ 11 = 90 909.54…, up) and 90 909 (1 000 004 ÷ 11 = 90 909.45…, down), −90 910 for the negative cell (half away from zero); after the close 80 000 | `decemberBasis` `AVERAGE`, then `ACTUAL`; January to November unchanged | api |
| TC-REP-044-03 | Families, filters, eligible cells | Cells in families 1, 4 and 6, two cost centres and two business lines; an account not budgetable; a cell whose twelve months are all 0 | No parameter; `families=1`; `businessLineId=<id>`; `costCenterId=none` | Families 4 and 6 by default; the asset cell with `families=1`; only the line's cells; only the cells with no cost centre; the non-budgetable account and the all-zero cell absent | The order is account code, cost centre code, business line code, an empty one last | api |
| TC-REP-044-04 | The cap and an empty year | A tenant with 2 001 active cells of actual (fixture); a year with no 2026 books | `GET` the base; narrow with `families`; `GET` in the empty tenant | `422 REP_BUDGET_BASE_TOO_LARGE` with `params.count` 2001 and `params.max` 2000; the narrowed one `200`; `200` with `items` empty | | api |
| TC-REP-044-05 | A line manager sees only their lines | A manager of line 01 (`budget_segment.prepare` only); cells of lines 01, 02 and none; a preparer | `GET` with no filter; with line 02; with `none`; the preparer with no filter | Only line 01's cells; `403 REP_BUDGET_LINE_NOT_MANAGED` with `params.businessLineId`; `403` with none; the preparer all of them | A manager of no line gets `200` with no items | api |
| TC-REP-044-06 | Permissions, parameters and tenant isolation | A user with neither code; another company's business line and cost centre | `GET`; a year −4 and +6; `families=7`; `families=4,4`; an unknown parameter; another company's business line | `403 AUTH_FORBIDDEN` with `params.permission` `budget.prepare`; `400 QUERY_PARAM_INVALID` with `params.param`; `404 RESOURCE_NOT_FOUND` | Same body for a missing and a foreign id; no actual of another company in any answer | api |

---
