### UC-PAY-005: See the payables aged by supplier

**Revised by slice 14d-2 (BR-PAY-051):** an approved `ABONO` regularisation note, live at the date, is an open document of its supplier (aged from its own date, its balance its amount less the `REGULARIZACION` lines of payments posted by then), so the aging at today equals C-004; a `CARGO` note is a debit balance and is outside it.

**Goal:** The treasurer, the finance manager or the accountant sees what the company owes each supplier at a date and how overdue it is.

**Description:** For a date `asOf` (today in Guatemala by default, never after today), one row per supplier with an open balance: the total and its split by days past due (current, not yet due; 1-30; 31-60; 61-90; 91-120; over 120, since T-AR) (BR-PAY-007), and a totals row. At `asOf`, an invoice counts when it is dated on or before `asOf` and not voided on or before `asOf` (the void's business date), with its balance at that date: its total minus the payments posted on or before it. **6c-2 (built):** the payments subtracted are those applied to the invoice, dated on or before `asOf` and `CONTABILIZADO`, or `ANULADO` with a void business date after `asOf` (BR-PAY-007, mirroring the invoice's clause); a pending or rejected payment never counts, so at today the total equals the stored balances (C-004). An invoice paid in full at `asOf` is left out, and `invoiceCount` counts the invoices with a balance above 0. For a user with `payment.prepare`, each row has "Pagar" (UC-PAY-008 A1). Tested under UC-PAY-010 (TC-PAY-010-07, TC-PAY-010-08). The screen "Cuentas por pagar" shows the tiles of the buckets and the table; a supplier's row opens its open invoices (UC-PAY-001 with `supplierId` and `open=true`).

**Its total for the home page** (slice 11a-2, designed and built 2026-11-30, stage 1): `purchasing.api.PayablesTotal.at(asOf)` answers this use case's total at a date, the sum of the stored balances (C-004) at today, for the home page's "Cuentas por pagar" (UC-REP-003, `UseCase-REP.md`, "Entities"). It is one home for the figure: `reporting` does not copy this statement.

| Field | Value |
|---|---|
| Primary Actor | Payables reader |
| Trigger | Opens Compras, Cuentas por pagar; changes the date or the supplier filter |

**Preconditions:** Permission `payment.read`.

**Postconditions (Success):** none; a read.

**Revision 12c (slice 12c stage 3, list approved by the user 2026-12-07; BR-PAY-007 as revised by the user 2026-12-07 after the merges, BR-PAY-021):** an invoice counts at `asOf` when it is dated on or before `asOf` and **posted now** (`posted_at` set), read in its current state as a payment is: a waiting or discarded invoice never counts, and one recorded or authorised after its date counts from its invoice date, the date of its entry, so the aging at a past date ties to the ledger (TC-PAY-005-03). Slice 12c first counted an invoice from the business date of its `posted_at`; the user replaced that on 2026-12-07, when the demo's statement of account showed a payment dated before its invoice's recording leaving a cut that did not add up. Today's cut (the stored balances, C-004) counts posted invoices only, as before.

**Revision 14c-1 stage b (2026-12-11; BR-PAY-032, BR-PAY-007):** an invoice ages by its payable part (the total less what an advance pays); one an advance pays whole owes nothing and is no row.

**Rules:** BR-PAY-007, BR-PAY-021, BR-APR-005

**Prototype:** `apView` L3792-3795 with `dueInfo` L3791 (bound at L5843). Deliberate differences: rows of "Prototype parity".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Cuentas por pagar"; the date is today |
| 2 | Web | Sends `GET /api/v1/payables` |
| 3 | System | Validates the parameters; reads under RLS the invoices that count at `asOf` with their balance at `asOf` (6c-2: less the payments that count at `asOf`), ages each by `asOf − dueDate` in days (0 or less: current), sums by supplier and bucket, keeps the suppliers with a balance above 0, orders them, one page plus one row, the count and the totals of all rows |
| 4 | System | Answers `200` with the rows, `totals`, `asOf` and `page` |
| 5 | Web | Shows the tiles (Total por pagar, Corriente, 1–30, 31–60, 61–90, 91–120, Más de 120) and the table (Proveedor with its code, NIT, Facturas, Saldo, Corriente, 1–30, 31–60, 61–90, 91–120, Más de 120) with the totals row, an empty bucket as "—" in the rows and the totals row (since 2026-11-25, as "Cuentas por cobrar", UC-SAL-006); an empty answer shows "Sin saldos por pagar"; "Imprimir" (A3); 6c-2: "Pagar" on each row for a user with `payment.prepare`, opening `/compras/pagos/nuevo?proveedor={id}` (UC-PAY-008 A1). Since slice 11b (designed 2026-12-01; `UseCase-REP.md`, "Web of slice 11b"), under the tiles the chart "Antigüedad": `bba-column-chart`, one column per bucket in order (Corriente, 1–30, 31–60, 61–90, Más de 90) from the answer's `totals` (every supplier, not the page; the supplier's alone with A2, the title naming it), one hue in steps from the newest bucket to the oldest, with "Ver tabla" (Antigüedad, Saldo, "Total" equal to the tile "Total por pagar"); no chart when the answer is empty; it prints with the report (A3) |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `payment.read` |
| 2 | Web | The menu entry is hidden for a user without it |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `asOf` not a date or after today (Guatemala), `supplierId` not a UUID, an unknown parameter: `400 QUERY_PARAM_INVALID` with `params.param`. A sort field outside the whitelist: `400 SORT_FIELD_INVALID`. A `size` above 200: `400 PAGE_SIZE_INVALID` |

#### Alternative Flows

**A1: A past date** (at Step 1) (BR-PAY-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Picks an earlier date |
| 2 | System | An invoice dated after it is left out; one voided after it counts as open at it; the due dates are aged against it |

**A2: One supplier** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `supplierId` |
| 2 | System | One row (or none) and the totals of that supplier |

**A3: Print** (at Step 5)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Presses "Imprimir" |
| 2 | Web | Reads every page of the report with the same date, supplier and sort (the screen pages by 50), then opens the browser's print dialog on the print layout the books use (`design-system`, `patterns.md`, "Print"): a heading only paper shows (the company, "Cuentas por pagar", the date and the supplier when filtered), the table with every row and the totals, no filters, tiles or buttons |

#### API Endpoint

`GET /api/v1/payables`: synchronous. **Offset pagination** (`page`, `size`; default 50, at most 200). Filter whitelist: `asOf` (default today in Guatemala, not after it), `supplierId`. Sortable fields: `total`, `name` (the supplier's legal name); default `-total` (balance descending, then the supplier's code, then its id). Item: `supplier` `{ id, code, legalName, nit, status }`, `invoiceCount`, `total`, `current`, `due1To30`, `due31To60`, `due61To90`, `dueOver90` (cents). `totals` carries the same sums over all rows (not only the page). The rows are aggregated from `supplier_invoice` by the supplier: the tenant's invoices are read (the clause "not voided on or before `asOf`" keeps the voided ones in play), 1.5 ms at 5 000 invoices a tenant (db-reviewer 2026-11-23); one supplier through `supplier_invoice_supplier_idx`. 6c-2: the payments that count are summed per invoice through `supplier_payment_line_invoice_idx` joined to their payments by primary key (plans with the migration `pay_supplier_payment`). The supplier's stored `supplier_balance` is today's total, used by UC-PAY-003 and UC-SUP-008, not by this report, whose buckets follow `asOf`.

**Counts:** `page.total` is a COUNT of the suppliers with a balance in the same aggregate, and `totals` a SQL SUM over all of them (justified: hundreds of suppliers, a few thousand invoices a year, read when a person opens the screen; a stored figure per bucket cannot follow `asOf`). Plans in the migration `pay_supplier_invoice`.

**Sample Response** `200`

```json
{ "asOf": "2026-11-23",
  "items": [ { "supplier": { "id": "…", "code": "PRV-2026-000001", "legalName": "Distribuidora La Económica, S.A.", "nit": "45871236", "status": "ACTIVO" },
               "invoiceCount": 3, "total": 1249600, "current": 649600, "due1To30": 600000, "due31To60": 0, "due61To90": 0, "due91To120": 0, "dueOver120": 0 } ],
  "totals": { "invoiceCount": 3, "total": 1249600, "current": 649600, "due1To30": 600000, "due31To60": 0, "due61To90": 0, "due91To120": 0, "dueOver120": 0 },
  "page": { "size": 50, "hasNext": false, "total": 1 } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-005-01 | Payables on screen | An invoice the spec records as the accountant for a supplier of the first demo company | The treasurer (`tesoreria@example.test`) opens "Cuentas por pagar" | The supplier's row with the invoice under "Corriente"; the tiles and the totals row | A row opens "Facturas de proveedor" filtered by the supplier and "Con saldo" | e2e |
| TC-PAY-005-02 | Buckets at their limits | One supplier with invoices whose due dates are `asOf`, and 1, 30, 31, 60, 61, 90, 91, 120 and 121 days before it; a supplier with 0 credit days invoiced today | `GET /payables?asOf=…` | Current: the one due on `asOf` and the 0-day one; 1-30: 1 and 30; 31-60: 31 and 60; 61-90: 61 and 90; 91-120: 91 and 120; over 120: 121 (T-AR); no `dueOver90` | `total` is the sum of the buckets; `invoiceCount` 10 for the first supplier | api |
| TC-PAY-005-03 | A past date | Invoices dated and recorded before and after a date D (each recorded on its date); one voided before D; one voided after D; since slice 12c one dated before D but recorded today | `asOf=D`; then today | Those dated on or before D and posted now, the one recorded today included (BR-PAY-007 as revised by the user 2026-12-07); the one voided after D counts, the one voided before does not | Aged against D | api |
| TC-PAY-005-04 | Order, sort and totals | Three suppliers with balances 300, 500 and 500 (codes 2 and 1 for the 500s); a supplier whose only invoice is voided | none; `sort=name`; `sort=-name`; `sort=nit`; `size=1` | 500 (code 1), 500 (code 2), 300; names ascending, descending; `400 SORT_FIELD_INVALID` with `allowed`; one row with `hasNext` true | The voided-only supplier is absent; `totals` over all three with `size=1`; `page.total` 3 | api |
| TC-PAY-005-05 | Invalid parameters | none | `asOf` tomorrow; `asOf=23/11/2026`; `supplierId=abc`; `size=201`; `foo=1` | `400 QUERY_PARAM_INVALID` four times with `params.param`, `400 PAGE_SIZE_INVALID` | | api |
| TC-PAY-005-06 | Tenant isolation and no permission | Invoices in tenants A and B; the reviewer of purchases (no `payment.read`) | `GET` as a user of B; with A's supplier as `supplierId`; as the reviewer | Only B's; none; `403 AUTH_FORBIDDEN` with `params.permission` `payment.read` | `totals` count B's only | api |
| TC-PAY-005-07 | Print | As TC-PAY-005-01 | The treasurer presses "Imprimir" | The print dialog is asked for, with the paper heading ("Cuentas por pagar", the date) and the rows on the print layout | The filters and the button are not printed | e2e |
| TC-PAY-005-08 | The chart of the buckets (slice 11b) | As TC-PAY-005-01, with a second supplier whose invoice is more than 30 days overdue | The treasurer opens "Cuentas por pagar"; moves along the columns with the keyboard; "Ver tabla"; filters one supplier | The chart "Antigüedad" with five columns in the order Corriente, 1–30, 31–60, 61–90, Más de 90; each focused column's tooltip gives its bucket and amount; the table view's amounts equal the tiles, its "Total" the tile "Total por pagar"; filtered, the chart is that supplier's | The chart draws `totals`, not the page's rows; the spec voids the invoices it recorded in `finally` | e2e |

**Supplier payments (increment 6c-2).** Designed and built 2026-11-23. A payment pays one supplier: one or more of its recorded invoices, an amount for each (partial allowed), from one of the company's bank accounts, by one method with its reference (BR-PAY-006). The treasurer prepares it (UC-PAY-008), which takes its `PAG` number and holds its amounts (BR-PAY-013); a finance manager who did not prepare it approves it, which posts its entry `EG` (UC-PAY-009, BR-PAY-018), or rejects it (UC-PAY-011); a posted payment is voided by a finance manager (UC-PAY-010, BR-PAY-019). Statuses: `PENDIENTE_APROBACION` → `CONTABILIZADO` or `RECHAZADO`; `CONTABILIZADO` → `ANULADO` (BR-PAY-017). The round is the approval engine's, subject type `PAYMENT`, one step (ADR-0017). Web routes: `/compras/pagos` ("Pagos a proveedores", menu "Compras", for `payment.read`), `/compras/pagos/nuevo` (for `payment.prepare`; `?proveedor=` chooses the supplier) and `/compras/pagos/:id`.

**The payment's shape** (`SupplierPaymentResponse`), in every answer:

| Field | Holds |
|---|---|
| `id`, `version`, `createdAt`, `createdBy`, `updatedAt`, `updatedBy` | As in `API_CONVENTIONS.md`, section 3 |
| `number` | `PAG-YYYY-NNNNNN` |
| `status` | `PENDIENTE_APROBACION`, `CONTABILIZADO`, `RECHAZADO`, `ANULADO` |
| `supplier` | `{ id, code, legalName, nit, status }` |
| `bankAccount` | `{ id, name, bankName, accountNumber, active }` |
| `bankLedgerAccount` | `{ id, code, name }`: the account the entry credits, read at preparation |
| `method`, `reference` | `CHEQUE`, `TRANSFERENCIA`, `ACH`, `ELECTRONICO`; the cheque number or the bank's reference |
| `paymentDate`, `currency`, `total`, `lineCount`, `notes` | ISO date; `GTQ`; cents; 1 to 50; text or `null` |
| `round` | `{ number, status, stepCount, submittedBy, closedBy, rejectionReason }` (user ids; `stepCount` 1; `null` while not done), so the screen can say who may act |
| `preparedBy`, `decidedBy`, `decidedAt` | `{ id, name }` of the preparer; of who approved or rejected it and when, `null` while pending |
| `entry`, `reversal` | `{ id, number, status }` of its entry, `null` until approved; `{ id, number }` of the reversal, `null` until voided |
| `voidReason`, `voidedAt`, `voidedBy` | `voidedBy` `{ id, name }`; all `null` unless `ANULADO` |

The detail (UC-PAY-007) adds `lines` `[{ lineNo, invoice: { id, number, dteSeries, dteNumber, invoiceDate, dueDate, total, balance, status }, amount }]` in `lineNo` order, and `payee` `{ beneficiary, bankName, bankAccountType, bankAccountNumber, bankVerified, paymentMethod }`: the supplier's bank details as they are now (read from `partners.api.Suppliers`, not stored with the payment), answered while the payment is `PENDIENTE_APROBACION` so the approver sees where the money goes, and only to a session holding `payment.prepare` or `payment.approve` (user decision 2026-11-23: `CONTADOR` and `AUDITOR`, who hold `payment.read` only, get `null`); `null` otherwise. `beneficiary` is the supplier's, or its legal name when it has none.

**The choices of the payment page** come from the readers' own endpoints: suppliers from `GET /api/v1/suppliers?status=ACTIVO` (UC-SUP-001, `supplier.read`), the supplier's open invoices from UC-PAY-001 (`supplierId`, `open=true`, `supplier_invoice.read`), bank accounts from UC-TRE-001 (`active=true`, `bank.read`). `TESORERIA` holds each; no new grant. The approver's page reads only UC-PAY-007: `FIN_GER` holds `payment.read` and not `supplier.read`, so the payee's bank details come with the payment.
