### UC-SAL-006: See the receivables aged by customer

**Goal:** The treasurer, the finance manager, the accountant or a sales manager sees what each customer owes at a date and how overdue it is.

**Description:** For a date `asOf` (today in Guatemala by default, never after today), one row per customer with an open balance: the total and its split by days past each sale's due date (current, not yet due; 1-30; 31-60; 61-90; 91-120; over 120, since T-AR) (BR-SAL-004, BR-SAL-021), and a totals row. At `asOf`, a credit sale counts when it is dated on or before `asOf`, was never rejected by the certifier, and is not annulled on or before `asOf` (the business date of its annulment), with its balance at that date: its total less the applications of its receipts dated on or before `asOf` that are `CONTABILIZADO`, or `ANULADO` with a void business date after `asOf`; **10a-2** (designed and built 2026-11-27, BR-SAL-021 as revised; tested under UC-SAL-011, TC-SAL-011-09): a receipt whose cheque was returned on or before `asOf` by a return not voided on or before `asOf` does not count, and one returned after `asOf` still does (a `DEVUELTO` receipt counts up to its return's date). A sale pending certification or with its cancellation pending counts (it is in the customer's balance, BR-CLI-005), so at today the total equals the stored balances (C-005). A sale collected in full at `asOf` is left out, and `saleCount` counts the sales with a balance above 0. The screen "Cuentas por cobrar" shows the tiles of the buckets and the table; a customer's row opens its open sales (UC-SAL-001 with `customerId` and `open=true`), and for a user with `receipt.create` "Cobrar" opens the receipt page with the customer chosen (UC-SAL-009 A1). Print and CSV as the books. Served by `sales` (as the payables aging is served by `purchasing`), with the CSV writer of `platform`.

**Its total for the home page** (slice 11a-2, designed and built 2026-11-30, stage 1): `sales.api.ReceivablesTotal.at(asOf)` answers this use case's total at a date, the sum of the stored balances (C-005) at today, for the home page's "Cuentas por cobrar" (UC-REP-003, `UseCase-REP.md`, "Entities"). It is one home for the figure: `reporting` does not copy this statement.

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens Ventas, Cuentas por cobrar; changes the date or the customer filter |

**Preconditions:** Permission `sale.read`.

**Postconditions (Success):** none; a read (a CSV download writes `report.export`).

**Rules:** BR-SAL-004, BR-SAL-021, BR-SAL-022, BR-CLI-005, BR-APR-005, BR-SAL-050

**Prototype:** `VISTAS.cartera` L1933-1973. Deliberate differences: the parity table "Cuentas por cobrar".

**Revision 20f removed** (V270 slice A3, 2026-12-15): a sale's balance at `asOf` is again the sale's total less the receipts and notes that apply at `asOf`; there are no payroll deductions to subtract, so the aging at today equals C-005 as it did before slice 20f.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Cuentas por cobrar"; the date is today |
| 2 | Web | Sends `GET /api/v1/receivables` |
| 3 | System | Validates the parameters; reads under RLS, in one read-only transaction (one snapshot), the credit sales with their balance at `asOf` (the total, 0 once voided, less the receipts that count at `asOf`), ages each by `asOf − dueDate` in days (0 or less: current), sums by customer and bucket, keeps the customers with a balance above 0, orders them, one page plus one row, the count and the totals of all rows |
| 4 | System | Answers `200` with the rows, `totals`, `asOf` and `page` |
| 5 | Web | Shows the tiles (Total por cobrar, Corriente, 1–30, 31–60, 61–90, 91–120, Más de 120) and the table (Cliente with its code, NIT, Facturas, Saldo, Corriente, 1–30, 31–60, 61–90, 91–120, +120; 61–90 in the warning tone and 91–120 and +120 in the error tone) with the totals row, an empty bucket as "—"; the customer's legal name opens "Facturas de venta" filtered by the customer and "Con saldo" (the row itself is not a link, parity P7); "Cobrar" on each row for a user with `receipt.create`; "Imprimir" (A3) and "Descargar CSV" (A4); an empty answer shows "Sin saldos pendientes" / "No hay ventas al crédito por cobrar.". Since slice 11b (designed 2026-12-01; `UseCase-REP.md`, "Web of slice 11b"), under the tiles the chart "Antigüedad": `bba-column-chart`, one column per bucket in order (Corriente, 1–30, 31–60, 61–90, Más de 90) from the answer's `totals` (every customer, not the page; the customer's alone with A2, the title naming it), one hue in steps from the newest bucket to the oldest, with "Ver tabla" (Antigüedad, Saldo, "Total" equal to the tile "Total por cobrar"); no chart when the answer is empty; it prints with the report (A3) |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `sale.read` |
| 2 | Web | The menu entry is hidden for a user without it |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `asOf` not a date, after today (Guatemala) or before 2026-01-01; `customerId` not a UUID; an unknown parameter: `400 QUERY_PARAM_INVALID` with `params.param`. A sort field outside the whitelist: `400 SORT_FIELD_INVALID`. A `size` above 200: `400 PAGE_SIZE_INVALID` |

#### Alternative Flows

**A1: A past date** (at Step 1) (BR-SAL-021)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Picks an earlier date |
| 2 | System | A sale dated after it is left out; one annulled after it counts as open at it, and from the day of its void its total is 0, so it is listed only when it owes again (BR-SAL-050); a receipt dated after it does not lower a balance, and one voided after it does; a receipt returned after it does too, and one returned on or before it does not, unless its return was voided by then (10a-2); the due dates are aged against it |

**A2: One customer** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `customerId` (the customer picker, or the link "Antigüedad" on the customer's page) |
| 2 | System | One row (or none) and the totals of that customer |

**A3: Print** (at Step 5)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Presses "Imprimir" |
| 2 | Web | Reads every page of the report with the same date, customer and sort (the screen pages by 50), then opens the browser's print dialog on the print layout the books use (`design-system`, `patterns.md`, "Print"): a heading only paper shows (the company, "Cuentas por cobrar · Antigüedad de saldos", the date and the customer when filtered), the table with every row and the totals, no filters, tiles or buttons |

**A4: CSV** (at Step 5)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | "Descargar CSV" sends the same request with `Accept: text/csv` |
| 2 | System | Answers every row (not only the page) and the totals as its last row, as `antiguedad-cuentas-por-cobrar-<asOf>.csv` in the common format of `UseCase-FIN.md`, "Common to every report" (Spanish headers, amounts as decimal text, the formula prefix), and writes the `audit_event` `report.export` (entity type `report`; `after` holds the report's name `RECEIVABLES_AGING` and its parameters). One row per customer with a balance, so no size limit applies (a company has hundreds of customers) |

#### API Endpoint

`GET /api/v1/receivables`: synchronous, read-only. **Offset pagination** (`page`, `size`; default 50, at most 200).

- **Filter whitelist:** `asOf` (default today in Guatemala, not after it, not before 2026-01-01), `customerId`.
- **Sortable fields:** `total`, `name` (the customer's legal name); default `-total` (balance descending, then the customer's code, then its id).
- **Item:** `customer` `{ id, code, legalName, nit, status }`, `saleCount`, `total`, `current`, `due1To30`, `due31To60`, `due61To90`, `due91To120`, `dueOver120` (cents; T-AR: `dueOver90` split in two, N-19 b). `totals` carries the same sums over all rows (not only the page).
- **Reads:** the tenant's credit sales (a sale annulled on or before `asOf` stays in the read with a total of 0, and the balance above 0 decides; as measured a scan of the tenant's sales, `sale_customer_idx` for one customer), each with the applications that count through `receipt_application_sale_idx` joined to their receipts by primary key; one customer through the same index. The customer's stored `customer_balance` is today's total, used by UC-SAL-003 and UC-CLI-008, not by this report, whose buckets follow `asOf`. Plans with the migration `sal_receipt`.
- `Accept: text/csv` answers the file of A4.

**Counts:** `page.total` is a COUNT of the customers with a balance in the same aggregate, and `totals` a SQL SUM over all of them (justified: rule 2 of `db/CLAUDE.md`, "Counters": the `asOf` filter is free, and a stored figure per bucket cannot follow it; measured 9 ms per aggregate with 6 500 live credit sales of one company, two aggregates per request, below rule 3's 12 ms; revisit at about 9 000 live credit sales of one company; db-reviewer 2026-11-25), as UC-PAY-005.

**Sample Response** `200`

```json
{ "asOf": "2026-11-25",
  "items": [ { "customer": { "id": "…", "code": "CLI-2026-000002", "legalName": "Corporación Hotelera del Lago, S.A.", "nit": "56781234", "status": "ACTIVO" },
               "saleCount": 3, "total": 1650000, "current": 1100000, "due1To30": 550000, "due31To60": 0, "due61To90": 0, "due91To120": 0, "dueOver120": 0 } ],
  "totals": { "saleCount": 3, "total": 1650000, "current": 1100000, "due1To30": 550000, "due31To60": 0, "due61To90": 0, "due91To120": 0, "dueOver120": 0 },
  "page": { "size": 50, "hasNext": false, "total": 1 } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-006-01 | Receivables on screen | A credit sale the spec issues as the seller (`ventas@example.test`) to a seeded credit customer of the first demo company, certified | The treasurer (`tesoreria@example.test`) opens "Cuentas por cobrar" | The customer's row with the sale under "Corriente"; the tiles and the totals row | A row opens "Facturas de venta" filtered by the customer and "Con saldo"; "Cobrar" opens the receipt page with the customer chosen; the auditor sees the report and no "Cobrar"; in `finally` the finance manager voids the sale | e2e |
| TC-SAL-006-02 | Buckets at their limits | One customer with credit sales due on `asOf`, and 1, 30, 31, 60, 61, 90, 91, 120 and 121 days before it; one due after `asOf` | `GET /receivables?asOf=…` | Current: the one due on `asOf` and the one due after; 1-30: 1 and 30; 31-60: 31 and 60; 61-90: 61 and 90; 91-120: 91 and 120; over 120: 121 (T-AR); no `dueOver90` | `total` is the sum of the buckets; `saleCount` 11 | api |
| TC-SAL-006-03 | A past date (BR-SAL-021) | The test clock at D + 20; credit sales: S1 dated D − 10 (100 000); S2 dated D + 2; S3 dated D − 5, voided on D + 10; S4 dated D − 5, voided on D − 1; S5 rejected by the certifier; S6 pending certification (the certifier unreachable) dated D − 1; receipts on S1: 40 000 dated D − 2; 10 000 dated D − 1 and voided on D + 15; 20 000 dated D + 1 | `asOf` = D, D + 16, D + 20 | At D: S1 with 50 000 (100 000 − 40 000 − 10 000), S3 whole, S6 whole; not S2, S4 or S5. At D + 16: S1 with 40 000 (the second receipt voided by then, the third dated after D counts), S2 whole, S6; not S3 or S4. At D + 20: the same | Each aged against its `asOf`; a cash sale never appears; the rejected sale at no date | api |
| TC-SAL-006-04 | Order, sort and totals | Three customers with balances 300, 500 and 500 (codes 2 and 1 for the 500s); a customer whose only sale is collected in full; one whose only sale is voided | none; `sort=name`; `sort=-name`; `sort=nit`; `size=1` | 500 (code 1), 500 (code 2), 300; names ascending, descending; `400 SORT_FIELD_INVALID` with `allowed`; one row with `hasNext` true | The collected and the voided customers are absent; `totals` over all three with `size=1`; `page.total` 3 | api |
| TC-SAL-006-05 | Invalid parameters | none | `asOf` tomorrow; `asOf=2025-12-31`; `asOf=25/11/2026`; `customerId=abc`; `size=201`; `foo=1` | `400 QUERY_PARAM_INVALID` five times with `params.param`, `400 PAGE_SIZE_INVALID` | | api |
| TC-SAL-006-06 | Tenant isolation and no permission | Credit sales in tenants A and B; the reviewer of purchases (no `sale.read`) | `GET` as a user of B; with A's customer as `customerId`; as the reviewer | Only B's; none; `403 AUTH_FORBIDDEN` with `params.permission` `sale.read` | `totals` count B's only | api |
| TC-SAL-006-07 | Print | As TC-SAL-006-01 | The treasurer presses "Imprimir" | The print dialog is asked for, with the paper heading ("Cuentas por cobrar", the date) and the rows on the print layout | The filters, the tiles and the buttons are not printed | e2e |
| TC-SAL-006-08 | CSV | 60 customers with balances, one whose legal name starts with `=` | `Accept: text/csv` | `200`, `Content-Disposition` `antiguedad-cuentas-por-cobrar-<asOf>.csv` | 60 rows and the totals row (not paged); amounts as decimal text; the name prefixed with an apostrophe; one `audit_event` `report.export` with the report's name and `asOf` | api |
| TC-SAL-006-09 | The aging at today equals the stored balances (C-005) | Three customers with credit sales, receipts, a voided receipt, a voided sale, a sale pending certification | `GET /receivables` at today | `200` | Each row's `total` equals the customer's `customer_balance`; `totals.total` their sum | api |
| TC-SAL-006-10 | The chart of the buckets (slice 11b) | As TC-SAL-006-01, with a second customer whose sale is more than 30 days overdue | The treasurer opens "Cuentas por cobrar"; moves along the columns with the keyboard; "Ver tabla"; filters one customer | The chart "Antigüedad" with five columns in the order Corriente, 1–30, 31–60, 61–90, Más de 90; each focused column's tooltip gives its bucket and amount; the table view's amounts equal the tiles, its "Total" the tile "Total por cobrar"; filtered, the chart is that customer's | The chart draws `totals`, not the page's rows (with `size` smaller than the rows, the same five amounts); in `finally` the finance manager voids the sales the spec issued | e2e |
| TC-SAL-006-11 | The aging around a collected sale's void (BR-SAL-021, BR-SAL-050) | A credit sale of the 20th partly collected, voided on the 25th | `GET /receivables` at the 24th and the 25th; the sale's page, the list with `open=true`, the statement | `200` | What was still to collect, then nothing, never below 0; balance 0, `refundOwed` what was received, not listed as open; the statement closes at 0 | api |
