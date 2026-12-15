### UC-FIN-006: Changes in equity

**Goal:** The user sees how equity moved in a range of months.

**Description:** Opening equity, the direct movements of the accounts of family 3, the result of the range, and closing equity (BR-FIN-006). Opening equity holds family 3 before the range, the prior years' results and the result of the year before the range. Preliminary. Under a dimension filter (BR-FIN-016) the closing entry's lines are left out and the years before open by computation from the matching result lines (BR-FIN-015 revised, slice F1-2): the closing puts a year's profit on the year result account in a line with no dimension, which a filter never matches, so counting the closing lost a closed year's result for the value.

| Field | Value |
|---|---|
| Primary Actor | Accounting user |
| Trigger | Opens Reportes, Cambios en el patrimonio, or changes the range |

**Preconditions:** Permission `report.read`.

**Postconditions (Success):** none; a read (a CSV download writes `report.export`).

**Rules:** BR-FIN-006, BR-FIN-007, BR-FIN-015, BR-FIN-016, BR-APR-005

**Revised by slice 18g (BR-FIN-016, V231 `equityView` L11827):** the same four optional filters: the opening, the movements of the equity accounts and the period result read only the matching lines, the answer says `filtered: true`, and equity accounts rarely carry a dimension (accountant flag 11a-2-B), so a filtered answer is often only the result. Errors as UC-FIN-004.

**Prototype:** `equityView` L3822, `equityRender` L3825. Deliberate differences: whole months; prior years' results are in the opening (BR-FIN-007).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the statement; the range is January to the current month |
| 2 | Web | Sends `GET /api/v1/reports/equity-changes?from=2026-01&to=2026-11` |
| 3 | System | Computes the opening, the movements of family 3 by account at level 3, the result of the range and the closing |
| 4 | System | Answers `200` |
| 5 | Web | Shows the four parts with a "Preliminar" tag |

#### Error Flows

**E1: Invalid range** [api] `QUERY_PARAM_INVALID`: as UC-FIN-001 E1, without `level`.

#### Alternative Flows

**A1: CSV** (at Step 2): with `Accept: text/csv`, one row per part and movement; writes `report.export`.

#### API Endpoint

`GET /api/v1/reports/equity-changes`: synchronous, not paginated. Parameters: `from`, `to` (`YYYY-MM`, required, same year).

**Counts:** stored balances (C-001).

**Sample Response** `200`

```json
{
  "from": "2026-01", "to": "2026-11", "preliminary": true,
  "openingEquity": 1030000,
  "movements": [ { "code": "311", "name": "PATRIMONIO", "amount": 0 } ],
  "periodResult": 120000,
  "closingEquity": 1150000
}
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-FIN-006-01 | Changes in equity on screen | Entries this year | Open the statement | Opening, movements, result, closing | A "Preliminar" tag | e2e |
| TC-FIN-006-02 | The four parts | A capital contribution in February, a sale in March | `from=2026-02&to=2026-03` | The contribution as a movement, the sale in the result | `closingEquity` is the opening plus movements plus result | api |
| TC-FIN-006-03 | Agrees with the balance sheet | The same | The year to March | `closingEquity` equals the balance sheet's equity group plus its two result lines as of March | | api |
| TC-FIN-006-04 | Invalid parameters, permission, tenant | none | Two years; no permission; tenant B | `400`, `403`, B's figures only | | api |
| TC-FIN-006-05 | CSV | Entries this year | `Accept: text/csv` | The four parts and the movements | `report.export` written | api |
| TC-FIN-006-06 | By dimension (slice 18g, BR-FIN-016) | Capital lines with and without a branch, and results on two regions | `GET` with `branchId` and with `regionId` | `filtered: true`; only the matching lines | The period result is the income statement's for the same filter | api |
| TC-FIN-006-07 | By dimension after a closed year (slice F1-2, BR-FIN-015) | A closed year (2025) whose result lines carry two branches of one region, and 2026's capital and sale on the first | `from=2026-01&to=2026-11` with `branchId`, then `regionId`, before and after the closing entry | `openingEquity`, `periodResult` and `closingEquity` are the same to the cent before and after the closing entry; the opening holds the value's 2025 result | An unfiltered answer is unchanged by the closing entry (written to fail first: with the closing counted the filtered opening lost 600.00 of the branch) | api |
