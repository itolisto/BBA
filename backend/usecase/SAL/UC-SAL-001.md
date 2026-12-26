### UC-SAL-001: List sales

**Goal:** The user finds a sale, or the sales of a customer, or those waiting for the certifier.

**Description:** Returns the company's sales, newest sale date first, with filters by customer, status, FEL state, condition, branch, dates and a search. The screen "Facturas de venta" shows the table; the customer's page lists its latest ten (UC-CLI-002, 7b-1). The filter `felStatus=PENDIENTE` shows what still waits for the certifier. **7b-2** (designed and built 2026-11-25): each item's `balance` is its total less its receipts (BR-SAL-017), and a filter `open` ("Con saldo") keeps the live credit sales with a balance above 0; the receipt page reads a customer's open sales with it (`customerId`, `open=true`, `sort=dueDate`; UC-SAL-009), and a row of "Cuentas por cobrar" opens the list so filtered (UC-SAL-006). The table shows "Pagada" on a live credit sale whose balance is 0 and whose collections cover its total (`voidWouldOwe`, when the answer sends it), so not on one a credit note brought to 0. Its test cases are UC-SAL-009's (TC-SAL-009-21).

**Slice 19c** (built 2026-12-09): a sale of fixed assets (`assetSale`) is listed like any other, with the flag in the row; its lines name assets, not products, so a filter by product (`productId`) never finds it.

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens Ventas, Facturas de venta; filters or searches; or "Ver todas las facturas" on a customer's page |

**Preconditions:** Permission `sale.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-SAL-010, BR-SAL-017, BR-SAL-031, BR-APR-005, BR-SAL-050

**Prototype:** `VISTAS.ventas` (the wrapper L11081 over L3120), `tablaVentas` L3377. Deliberate differences: the parity table "Facturación y Ventas".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Facturas de venta" |
| 2 | Web | Sends `GET /api/v1/sales` |
| 3 | System | Validates the parameters; reads the tenant's sales with the filters under RLS, ordered, one page plus one row, with the customers' codes and names (`Customers.find`), the branches' and the entries' numbers (`Postings.states`, one call for the page), and a cash sale's bank account only for `bank.read` |
| 4 | System | Answers `200` with the page |
| 5 | Web | Shows the table: Número, Fecha, Cliente (the receiver's name, NIT below), DTE (series-number, or "—"), Condición, Total, Saldo, Vence, Estado (the FEL label with its tag). A row opens the sale's page; "Nueva factura" shows for a user with `sale.create` |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `sale.read` |
| 2 | Web | The menu entry is hidden for a user without it |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `400 QUERY_PARAM_INVALID` with `params.param` for: an unknown parameter; a `status`, `felStatus` or `condition` outside its values; a `customerId` or `branchId` that is not a UUID; a `from` or `to` that is not a date, or `from` after `to`; `q` over 50 characters; 7b-2: `open` that is not `true` or `false` (the same for `creditable`). A sort field outside the whitelist answers `400 SORT_FIELD_INVALID`, and a `size` above 200 `400 PAGE_SIZE_INVALID` |

#### Alternative Flows

**A1: Filters** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends any of `customerId`, `status`, `felStatus` (both repeatable), `condition`, `branchId`, `from` and `to` (the sale date, inclusive), `q`; they are kept in the URL |
| 2 | System | Keeps the sales matching all of them. `q` matches the VTA number, the DTE's series, number or "series-number" or the receiver's name anywhere, ignoring case (and, for the name, accents), and the receiver's NIT when `q` normalises to one. A `q` that is a whole UUID is the DTE's authorisation number and matches only that (V344 N-107, T-NOTE stage N1). An id of another tenant matches nothing |

**A2: Con saldo** (at Step 2) (BR-SAL-017), 7b-2

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `open=true` (the chip "Con saldo"), alone or with the other filters |
| 2 | System | Keeps the `CREDITO` sales whose balance is above 0: live ones in any FEL state (a sale pending certification has a balance but cannot be collected yet: the receipt page shows it disabled with its state), and a voided one that owes again, which only a money receipt settles (V344:R-79b; BR-SAL-050, UC-SAL-009 A9); `open=false` keeps the others |

**A3: Still creditable** (at Step 2) (BR-SAL-050), T-REF stage 4

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `creditable=true`: the sales a further credit note can name, paid ones included |
| 2 | System | Keeps the `EMITIDA`, `CERTIFICADO` `CREDITO` sales whose total is above their authorised and pending balance notes, IVA withheld and abonos added together; `creditable=false` keeps the others. It is computed per row under the other filters, as `open` |

#### API Endpoint

`GET /api/v1/sales`: synchronous. **Offset pagination** (`page`, `size`; default 50, at most 200).

- **Filter whitelist:** `customerId`, `status` (repeatable), `felStatus` (repeatable), `condition`, `branchId`, `from` and `to` (sale date; no default: all dates), `q` (at most 50 characters); 7b-2: `open` (`true` or `false`); T-REF stage 4: `creditable` (`true` or `false`); revision 15a: `quoteId` (the sales that name a quote, any status; tested in TC-SAL-003-42).
- **7b-2:** `balance` is computed per row of the page through `receipt_application_sale_idx`; `open` with `customerId` and `sort=dueDate` reads `sale_credit_customer_idx` (with the default sort, `sale_customer_idx`), alone a scan of the tenant's sales by date (plans with the migration `sal_receipt`).
- **T-REF stage 4** (`SaleRefundPayablePlanTest`, 2026-12-25, 20 000 certified credit sales, all collected, all but 20 credited in full): for one customer, as the forms ask, `open` 3.4 ms and `creditable` 2.8 ms; the whole company is a scan of its sales, `creditable=true` 108 ms (nearly every sale fully credited) and `open=true` 135 ms (every sale paid; about a fifth of its buffers from the movements' subquery, through `customer_refund_movement_sale_idx`).
- **Sortable fields:** `saleDate`, `number`, `total`, `dueDate`; default `-saleDate` (sale date descending, then number descending, then `id`).
- **Indexes:** `saleDate` is served by `sale_date_idx`, `number` by `sale_number_key`, `total` by `sale_total_idx`, `dueDate` by `sale_due_idx`. The customer filter uses `sale_customer_idx`, the branch filter `sale_branch_idx`, and `felStatus=PENDIENTE` or `ANULACION_PENDIENTE` alone `sale_fel_open_idx`. `q` scans the tenant's rows (plans with the migration `sal_sale`); an authorisation number (a UUID) reads `sale_fel_uuid_key`. N-107, measured 2026-12-25 on `SaleRefundPayablePlanTest`'s load of 20 000 sales (a temporary run, not kept): a series and number over the whole company 13 ms with one match and 15 ms with none, within one customer 0.4 ms, a UUID 0.02 ms; no index added.

**Counts:** none (`hasNext`): the list grows with the company and its filters are free (`backend/CLAUDE.md`, "Counts").

**Sample Response** `200`, shortened to one item

```json
{ "items": [ { "id": "0193e1a0-2b00-7a10-8c01-000000005a01", "number": "VTA-2026-000001", "status": "EMITIDA", "felStatus": "CERTIFICADO",
               "customer": { "id": "…", "code": "CLI-2026-000002", "legalName": "Corporación Hotelera del Lago, S.A.", "nit": "56781234", "status": "ACTIVO", "finalConsumer": false },
               "receiver": { "nit": "56781234", "name": "Corporación Hotelera del Lago, S.A." },
               "saleDate": "2026-11-24", "dueDate": "2026-12-24", "stockDate": "2026-11-24",
               "branch": { "id": "…", "code": "0101", "name": "Sucursal Centro", "active": true }, "costCenter": null, "businessLine": null, "project": null,
               "condition": "CREDITO", "receivedIn": null, "vatExempt": false, "exemptionDocument": null, "vatRate": 1200, "currency": "GTQ",
               "subtotal": 1120000, "discount": 20000, "total": 1100000, "base": 982143, "vat": 117857, "goodsBase": 526148, "servicesBase": 455995,
               "balance": 1100000, "lineCount": 2, "notes": null,
               "fel": { "uuid": "5c1f…", "series": "SIM1A2B", "number": "1234567890", "certifiedAt": "2026-11-24T16:02:11Z", "rejectCode": null, "cancelRefusalCode": null, "cancelledAt": null },
               "entry": { "id": "…", "number": "VE-2026-000001", "status": "POSTED" }, "costEntry": { "id": "…", "number": "VE-2026-000002", "status": "POSTED" },
               "reversal": null, "costReversal": null, "issuedBy": { "id": "…", "name": "Vendedor Demo" },
               "voidReason": null, "voidRequestedAt": null, "voidRequestedBy": null, "voidedAt": null, "voidedBy": null, "version": 2, "…": "the standard fields" } ],
  "page": { "size": 50, "hasNext": false } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-001-01 | List on screen | In the first demo company, a sale the spec issues as the seller (`ventas@example.test`, `VENTAS_AUX`), certified by the simulated certifier | Open "Facturas de venta"; search its number | The row with its number, customer, total and "Certificada" | A row opens the sale's page; the auditor sees the list and no "Nueva factura" | e2e |
| TC-SAL-001-02 | Body and default order | Three sales: two dated today (numbers 000002 and 000003), one yesterday | `GET /sales` | `200`; 000003, 000002, then yesterday's | Every field of the shape; `entry` and `costEntry` with their numbers; `balance` equals `total` on credit and 0 for cash; `page.hasNext` false and no `total` | api |
| TC-SAL-001-03 | Sort and invalid sort | Sales with different totals and due dates, two with the same total | `sort=total`; `sort=-number`; `sort=dueDate`; `sort=customer` | Totals ascending with the id as tie break; numbers descending; due dates ascending; `400 SORT_FIELD_INVALID` with `params.allowed` | | api |
| TC-SAL-001-04 | Filters | Sales of two customers and two branches, credit and cash, one pending (the simulated certifier unreachable), one rejected, one voided, on three dates | `customerId`; `status=ANULADA`; `felStatus=PENDIENTE`; `felStatus=RECHAZADO&felStatus=ANULADO`; `condition=CONTADO`; `branchId`; `from`/`to`; `q` with part of the receiver's name in lower case and without accents; `q` with the DTE number; `size=1` | The matching rows each time | `hasNext` true with `size=1` and more rows | api |
| TC-SAL-001-05 | Invalid parameters | none | `status=PAGADA`; `felStatus=DEMO`; `condition=X`; `customerId=abc`; `from=2026-13-01`; `from` after `to`; `q` of 51 characters; `size=201`; `foo=1` | `400` with the code of E2 | `params.param` names the parameter | api |
| TC-SAL-001-06 | Tenant isolation and no permission | Sales in tenants A and B; a user without `sale.read` | `GET` as a user of B; with A's customer as `customerId`; as the user without the permission | Only B's; no rows; `403 AUTH_FORBIDDEN` with `params.permission` `sale.read` | A's numbers do not show | api |
| TC-SAL-001-07 | The DTE's series and authorisation (N-107) | Certified sales of two companies | `q` with a sale's series, its "series-number", its authorisation number; another company's authorisation number and series | The sale each time; no rows for the other company's | An authorisation number matches that DTE only | api |
