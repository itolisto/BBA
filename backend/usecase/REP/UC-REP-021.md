### UC-REP-021: ABC profitability ("Rentabilidad ABC")

**Goal:** The price manager sees which items, families, classes, business lines or suppliers bring the company's gain, and which bring none or lose.

**Description:** For a range of dates (as UC-REP-020) and optionally one branch, the live sales (goods and services) grouped by item, class, family, business line (the product's, else its nearest node's, BR-INV-015) or main supplier: the quantity, net sales, cost, gain, margin, the share of the positive gain and the class of BR-REP-026 (A, B, C, "Pérdida", "Sin aporte", "Sin costo"). Since slice 15d stage 6 the credit notes of the range are netted from the sales and the cost by the note's own date (BR-REP-025, BR-REP-026): the answer no longer carries `withoutNotes` and the screen's label "Sin notas de crédito" is gone; a note cancelled with its goods kept in stock (BR-SAL-043) nets the goods and their cost, not the revenue. Grouping by the customer's segment waits for T-AR's segments. Read only, CSV and print. T-PRICE stage 3.

**Dates (user, 2026-12-09):** the report counts a sale by its own date and leaves out a voided sale altogether, so a sale certified or voided in a later month (since slice 13b a document dated in a closed month posts today, BR-JRN-018, and a void across a closed month reverses today, BR-JRN-019) can differ from the books and the income statement, which take it in the month of its posting. The page says so under the filters ("Las ventas se cuentan por la fecha de su documento…", `inventory.pricing.report.dateNote`); `SaleLineFacts` is unchanged.

| Field | Value |
|---|---|
| Primary Actor | Price manager |
| Trigger | The tab "Rentabilidad ABC" of "Fijación de precios", or a change of the grouping, the range or the branch |

**Preconditions:** Permissions `report.read` and `stock_cost.read`.

**Postconditions (Success):** None (read only); a CSV writes `report.export`.

**Rules:** BR-REP-026, BR-SAL-015, BR-JRN-014, BR-INV-015, BR-APR-005

**Prototype:** V231 "Rentabilidad ABC": the groupings (L25016), the columns (L25309), the classes (L25354-25356), the notes allocated pro rata (L25326-25358). Deliberate differences: no brand (no product has one), the notes are netted by their own date, not pro rata to the sale (15d stage 6).

**Counts:** none: at most one row per product.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the tab, picks the grouping, the range and the branch |
| 2 | Web | Sends `GET /api/v1/reports/abc-profitability?groupBy=&from=&to=&branchId=` |
| 3 | System | Checks `report.read` and `stock_cost.read`; validates the parameters; reads the range's sales by product, places each product on its group, sums them, classifies the groups (BR-REP-026) |
| 4 | System | Answers `200`: A, B and C by gain (largest first), then "Sin costo", "Sin aporte" and "Pérdida", each by code; the totals |

#### Error Flows

**E1: No `stock_cost.read`** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `stock_cost.read` |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-REP-020 E2, and `groupBy` missing or not one of `ITEM`, `CLASS`, `FAMILY`, `BUSINESS_LINE`, `SUPPLIER`: `groupBy` |

**E3: `groupBy=SUPPLIER` without `supplier.read`** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `supplier.read`: the main supplier's code and name are that code's (UC-INV-002 A3); the web offers the grouping only to a holder of it |

#### Alternative Flows

**A1: A product with no group** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Its sales join a group with no id ("Sin asignar" on screen): no class, family, business line or main supplier |

#### API Endpoint

`GET /api/v1/reports/abc-profitability`: synchronous, read only, not paginated. Parameters: `groupBy`, `from`, `to` (required), `branchId`. `Accept: text/csv`: the same rows as a file, with no note line since 15d stage 6.

**Sample Response** `200`

```json
{ "from": "2026-11-01", "to": "2026-11-30", "branch": null, "groupBy": "FAMILY",
  "items": [ { "group": { "id": "…", "code": "AB/BEB", "name": "Bebidas" }, "quantity": 480000, "netSales": 535700, "cost": 384000,
    "gain": 151700, "marginBp": 2832, "shareBp": 6100, "cumulativeBp": 6100, "abc": "A" } ],
  "totals": { "group": { "id": null, "code": null, "name": null }, "quantity": 480000, "netSales": 535700, "cost": 384000,
    "gain": 151700, "marginBp": 2832, "shareBp": 10000, "cumulativeBp": 10000, "abc": "" } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-REP-021-01 | The classes | Items whose gains are 70 %, 20 %, 6 % and 4 % of the positive gain, one at no gain, one at a loss, one sold at no cost | `groupBy=ITEM` for the range | A, A, B, C in that order (the class goes by the gain before the group) with their shares and cumulative shares; then "Sin costo", "Sin aporte", "Pérdida"; `withoutNotes` true; the totals | BR-REP-026 | api |
| TC-REP-021-02 | The groupings | Goods in families of a class with a business line on the class, a supplier on one, a service | `CLASS`, `FAMILY`, `BUSINESS_LINE`, `SUPPLIER` | The sums per group, the business line inherited, the products with none in one group without id | BR-INV-015 | api |
| TC-REP-021-03 | Faults and the CSV | none | `groupBy=MARCA`; no `groupBy`; a user without `stock_cost.read`; `Accept: text/csv` | `400`; `400`; `403`; the file headed "SIN NOTAS DE CRÉDITO", one `report.export` | | api |
| TC-REP-021-04 | The workbench's reports on screen | A cash sale of the first demo company's snack this month (voided at the end); its administrator | "Márgenes por familia", then "Rentabilidad ABC" by family, then the break-even sheet | The snack's family with its net sales; the ABC table with its totals and "Sin notas de crédito"; the sheet opens | BR-REP-025, BR-REP-026 | e2e |

---
