### UC-FIN-005: Balance sheet

**Goal:** The user sees assets, liabilities and equity at the end of a month, whether they balance, and beside them another month-end with the variation.

**Description:** Five groups (BR-FIN-005) with their accounts at the chosen level as detail (1 to 6, default 4, as the trial balance and the prototype's "Nivel de presentación", L12926; since 2026-11-20, review P3), then two computed lines of equity: the result of the year to date, and the result of the years before (BR-FIN-007). The difference between assets and liabilities plus equity is shown and flagged. Preliminary. Since slice 18a, a comparative column at the end of an earlier month (BR-FIN-010; c-44 c, c-113 a), computed by the same groups inside its own fiscal year, with the variation, or "no data" when no journal line exists up to it.

| Field | Value |
|---|---|
| Primary Actor | Accounting user |
| Trigger | Opens Reportes, Balance general, or changes the month or the comparative |

**Preconditions:** Permission `report.read`.

**Postconditions (Success):** none; a read (a CSV download writes `report.export`).

**Rules:** BR-FIN-005, BR-FIN-007, BR-FIN-010, BR-APR-005

**Prototype:** V136 `renderBG` L12784-12812 (groups 11, 12-13, 21, 22-23, 3; "Resultado del ejercicio no trasladado al patrimonio"; a difference line; the comparative at 31 December of the year before, "Anterior sin datos"). Deliberate differences: as of the end of a month; prior years' results are their own line of equity instead of showing as a difference; the comparative's month chosen by the user, and the variation.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the balance sheet; the month is the current one, the level 4, and "Comparar con" December of the year before (on by default, changeable, removable) |
| 2 | Web | Sends `GET /api/v1/reports/balance-sheet?asOf=2026-11&level=4&compareAsOf=2025-12` |
| 3 | System | Sums the stored balances up to that month: all years for families 1 to 3, the year to date for the result, the years before for the prior results |
| 4 | System | With a comparative, in the same snapshot: whether any journal line exists up to `compareAsOf` (`line_count`), and the same sums at its end, inside its own fiscal year (BR-FIN-010); each row present in either column shows in both |
| 5 | System | Answers `200` with the groups, the two result lines, the totals, the difference and `balanced`, each with its comparison when one was asked |
| 6 | Web | Shows assets on one side and liabilities and equity on the other, a "Preliminar" tag, a warning when it does not balance, and the columns Actual, Comparativo, Variación and Var. % ("Sin datos" and "—" without data) |

#### Error Flows

**E1: Invalid month, level or comparative** [api] `QUERY_PARAM_INVALID` (BR-FIN-010): `asOf` missing or not `YYYY-MM`, `level` not 1 to 6, or `compareAsOf` not `YYYY-MM` or not before `asOf` (`params.param` names it).

#### Alternative Flows

**A1: CSV** (at Step 2): with `Accept: text/csv`, one row per group, detail row and total; with a comparative, the columns "Comparativo", "Variación" and "Variación %" after "Importe"; writes `report.export` with `compareAsOf`.

**A2: No data up to the compared month** (at Step 4) [BR-FIN-010]: `comparative.hasData` false and every comparative figure `null`, as UC-FIN-004 A2.

**A3: Without a comparative** (at Step 2): without `compareAsOf` the answer is the one before slice 18a.

#### API Endpoint

`GET /api/v1/reports/balance-sheet`: synchronous, not paginated. Parameters: `asOf` (`YYYY-MM`, required), `level` (1 to 6, default 4: each detail row is an account of that level with its descendants added in, as UC-FIN-001), `compareAsOf` (`YYYY-MM`, optional, before `asOf`, in any earlier year).

**Counts:** stored balances (C-001); "no data" from the stored `line_count` up to `compareAsOf`.

**Groups** (`key`): `CURRENT_ASSETS` (11), `NON_CURRENT_ASSETS` (12, 13), `CURRENT_LIABILITIES` (21), `NON_CURRENT_LIABILITIES` (22, 23), `EQUITY` (3). Assets are debit less credit; liabilities and equity credit less debit.

**The comparison** (BR-FIN-010), only when asked: every group and row gains `compare` {`amount`, `variation`, `variationBp`} as UC-FIN-004, and the answer `comparative` {`asOf`, `hasData`, `yearResult`, `priorYearsResult`, `totalAssets`, `totalLiabilitiesAndEquity`, `difference`}, each line a `compare` object of its own.

**Sample Response** `200`, shortened (with a comparative and no data)

```json
{
  "asOf": "2026-11", "level": 3, "preliminary": true,
  "groups": [ { "key": "CURRENT_ASSETS", "amount": 250000, "compare": { "amount": null, "variation": null, "variationBp": null },
                "rows": [ { "code": "111", "name": "EFECTIVO Y EQUIVALENTES", "amount": 250000,
                            "compare": { "amount": null, "variation": null, "variationBp": null } } ] } ],
  "yearResult": 120000, "priorYearsResult": 30000,
  "totalAssets": 250000, "totalLiabilitiesAndEquity": 250000, "difference": 0, "balanced": true,
  "comparative": { "asOf": "2025-12", "hasData": false,
                   "yearResult": { "amount": null, "variation": null, "variationBp": null }, "…": "…" }
}
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-FIN-005-01 | Balance sheet on screen | Entries this year | Open the balance sheet; then choose level 6; then compare with a month of this year; then remove the comparative | Groups, the result lines, totals; then the posting accounts as rows; the comparative at December of the year before reads "Sin datos"; then figures and variations; then one column | No warning when it balances; the level and the comparative are in the URL and the totals do not change | e2e |
| TC-FIN-005-02 | Groups and balance | A capital contribution, a purchase on credit, a sale | The month of the last | Each group's amount | `totalAssets` equals `totalLiabilitiesAndEquity`; `yearResult` is the sale less its cost | api |
| TC-FIN-005-03 | Prior years | A profit in 2025, entries in 2026 | `asOf=2026-03` | `priorYearsResult` is 2025's result; `yearResult` only 2026's | Still balanced, with no closing entry | api |
| TC-FIN-005-04 | As of a month | Entries in March and May | `asOf=2026-04` | March only | | api |
| TC-FIN-005-05 | Invalid parameters, permission, tenant | none | `asOf=2026`; no permission; tenant B | `400`, `403`, B's figures only | | api |
| TC-FIN-005-06 | CSV | Entries this year | `Accept: text/csv` | Groups, detail rows, totals | `report.export` written | api |
| TC-FIN-005-07 | Level | Entries this year | `level` 2, 3, 6; then 0, 7 and `x` | The detail rows are accounts of that level | Groups and totals the same at every level; `400 QUERY_PARAM_INVALID` with `params.param` `level`; the CSV follows the level | api |
| TC-FIN-005-08 | The comparative | Entries in 2025 and 2026 | `asOf=2026-03&compareAsOf=2025-12`; then `Accept: text/csv` | Each group, row and computed line with its comparison | The comparative equals the balance sheet `asOf=2025-12` (its own fiscal year: 2025's result is its `yearResult`, the years before its prior results); a row in one column only shows in both; the CSV has the three columns | api |
| TC-FIN-005-09 | No data | Entries only from 2026 | `asOf=2026-03&compareAsOf=2025-12` | `hasData` false, every comparative figure `null` | Never zero | api |
| TC-FIN-005-10 | Invalid comparative, unchanged answer | Entries this year | `compareAsOf=2026-03` with `asOf=2026-03`; `compareAsOf=2026-13`; then no `compareAsOf` | `400 QUERY_PARAM_INVALID` with `params.param` `compareAsOf`; then the answer before slice 18a | No `comparative` and no `compare` key without the parameter | api |

---
