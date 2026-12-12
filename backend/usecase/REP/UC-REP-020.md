### UC-REP-020: Margins per family ("Márgenes por familia")

**Goal:** The price manager sees, for a range of dates, how much each family of goods sold, what it cost and the margin it left, and what a target margin would make of it.

**Description:** For a range of dates (both included, at most 366 days, from 2026-01-01 to today in `America/Guatemala`) and optionally one branch, the live sales of goods (`PRODUCTO` lines) summed per family of the catalogue (BR-REP-025): the products sold, the quantity, the net sales (the lines' bases after their share of the header discount, net of IVA), the cost (the stock exits' value, BR-SAL-015), the gain and the weighted margin. A live sale is one `EMITIDA`: a voided sale is reversed on its own date (BR-JRN-014), so it counts nowhere, as in the books. The goods on a class with no family form a row of their class; the goods on no node, a last row. The totals add every row. The sales come from `sales.api.SaleLineFacts` (by product), placed on the catalogue by `reporting` ("Entities", T-PRICE stage 3). A target margin per family is the web's: the net sales that would have covered the same cost at it, `ceil(cost × 10 000 ÷ (10 000 − target))`, and the gain at it; "Revisar artículos" opens "Modificar precios" (UC-INV-041) with the family and the margin. Nothing is published here (UC-INV-042). Read only, CSV and print. T-PRICE stage 3. A sale counts on its own date (`sale_date`) while it is issued; since slice 13b the ledger and the sales book differ from this in two cases: a sale voided after its month closed stays in that month's books (its reversal dated today, BR-JRN-019) but no longer counts here, and a sale dated in a closed month is booked in the month it posts (ADR-0023 amendments 1 and 3) but counts here in its own. The same holds for UC-REP-021. Left as is, a management report rather than a book, until the user decides (asked with T-PRICE's merge, 2026-12-08).

**Dates (user, 2026-12-09):** the report counts a sale by its own date and leaves out a voided sale altogether, so a sale certified or voided in a later month (since slice 13b a document dated in a closed month posts today, BR-JRN-018, and a void across a closed month reverses today, BR-JRN-019) can differ from the books and the income statement, which take it in the month of its posting. The page says so under the filters ("Las ventas se cuentan por la fecha de su documento…", `inventory.pricing.report.dateNote`); `SaleLineFacts` is unchanged.

| Field | Value |
|---|---|
| Primary Actor | Price manager |
| Trigger | The tab "Márgenes por familia" of "Fijación de precios", or a change of the range or the branch |

**Preconditions:** Permissions `report.read` and `stock_cost.read` (a cost is shown).

**Postconditions (Success):** None (read only); a CSV writes `report.export`.

**Rules:** BR-REP-025, BR-SAL-015, BR-JRN-014, BR-APR-005

**Prototype:** V231 "Márgenes por familia" and its `stageFamilyPlan` (L25459-25467). Deliberate differences: the target margin's figures are computed on the family's cost as a whole, not line by line (the price of each line at its own cost differs from it by the rounding up of each price only); the staging goes to UC-INV-041's preview, which computes each product's price.

**Counts:** none: at most one row per family.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the tab, picks the range and the branch |
| 2 | Web | Sends `GET /api/v1/reports/family-margins?from=&to=&branchId=` |
| 3 | System | Checks `report.read` and `stock_cost.read`; validates the parameters; in one read-only transaction reads the range's sales by product (`SaleLineFacts.byProduct`), keeps the goods, places each product on its class and family, sums them |
| 4 | System | Answers `200` with the rows by class code, then family code, and the totals |
| 5 | Web | Shows the table; a target margin typed on a row shows the net sales and gain at it; "Revisar artículos" opens `?vista=modificar` with the family and the margin |

#### Error Flows

Beyond the common error flows of `UseCase-FIN.md` ("Common to every report"):

**E1: No `stock_cost.read`** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `stock_cost.read` |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `from` or `to` missing, not `YYYY-MM-DD`, before 2026-01-01 or after today: `params.param` names it; `from` after `to`, or more than 366 days: `from`; `branchId` not a UUID or not a branch of the company: `branchId`; an unknown parameter: its name |

#### Alternative Flows

**A1: No sales** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No rows; the totals at zero with `marginBp` null |

#### API Endpoint

`GET /api/v1/reports/family-margins`: synchronous, read only, not paginated. Parameters: `from`, `to` (required), `branchId`. `Accept: text/csv`: the same rows as a file.

**Sample Response** `200`

```json
{ "from": "2026-11-01", "to": "2026-11-30", "branch": null,
  "items": [ { "family": { "id": "…", "code": "AB/BEB", "name": "Bebidas" }, "klass": { "id": "…", "code": "AB", "name": "Abarrotes" },
    "products": 12, "quantity": 480000, "netSales": 535700, "cost": 384000, "gain": 151700, "marginBp": 2832 } ],
  "totals": { "family": null, "klass": null, "products": 12, "quantity": 480000, "netSales": 535700, "cost": 384000, "gain": 151700,
    "marginBp": 2832 } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-REP-020-01 | Per family | Goods in two families of one class, one on the class alone, one on no node, a service; sales of each, one voided, one at another branch | The month; then the first branch | A row per family, one for the class alone and one for no node, the service and the voided sale left out; net, cost, gain and margin; the totals; the branch's rows only | BR-REP-025 | api |
| TC-REP-020-02 | Faults | none | A user without `stock_cost.read`; no `to`; `from` after `to`; 367 days; `to` tomorrow; a bad branch; another company's branch; `sort` | `403`; `400` with the parameter each time | BR-APR-005 | api |
| TC-REP-020-03 | The CSV | A sale | `Accept: text/csv` | The rows and the totals; one `report.export` | | api |
| TC-REP-020-09 | A credit note is netted | 10 waters sold and 2 returned by an authorised credit note (refund to the balance) the same month | The range, all branches | Net sales, cost and gain are those of 8 waters; a note cancelled with its goods kept (BR-SAL-043) takes off the goods and their cost only (not tested: needs a stock-short rejection) | BR-REP-025, BR-SAL-043 | api |
| TC-REP-020-10 | A note whose sale is out of the range, and the branch filter | 10 waters sold two days ago, 2 returned by a note today | The range of today alone, all branches, each branch, the ABC report by item and family, the CSV | Net sales -2 000 and cost -1 400 (negative, no line of its own), the note's branch only, `200` everywhere | BR-REP-025, BR-REP-026 | api |
