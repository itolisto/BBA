### UC-PAY-001: List supplier invoices

**Goal:** The user finds a supplier invoice, or the open invoices of a supplier.

**Description:** Returns the company's supplier invoices, newest invoice date first, with filters by supplier, status, dates, the order they bill, a number search and "con saldo". The screen "Facturas de proveedor" shows the table; a row of "Cuentas por pagar" opens it filtered by the supplier and `open=true`; an order's page lists its invoices (UC-PUR-002). **6c-2 (built):** each item's `balance` subtracts its posted payments and `pendingPayments` says what pending payments hold (BR-PAY-013); the payment's page (UC-PAY-008) lists a supplier's invoices with `supplierId` and `open=true`; tested under UC-PAY-009 (TC-PAY-009-02) and UC-PAY-010 (TC-PAY-010-02).

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens Compras, Facturas de proveedor; filters or searches; or a supplier's row of "Cuentas por pagar" |

**Preconditions:** Permission `supplier_invoice.read`.

**Postconditions (Success):** none; a read.

**Revision 12c, the waiting invoice (slice 12c stage 3, list approved by the user 2026-12-07; BR-PAY-021, BR-PAY-023):** `status` filters and answers five values: `CONTABILIZADA`, `ANULADA`, `PENDIENTE_AUTORIZACION` (it waits for the authorisation of its differences), `DIFERENCIA_RECHAZADA` (its differences were rejected; it waits for its order's revision) and `DESCARTADA` (discarded, terminal). A waiting or discarded invoice has no entry (`entry` `null`), `balance` 0 and is never `open`. Web (stage 5): the chips "Por autorizar" and "Diferencia rechazada". Tested by TC-PAY-003-40.

**Revision 14b stage 2 (BR-PAY-041):** each item also answers `support` (`{ contentType, size, download, reviewedBy, reviewedAt }`, null on a DTE), and the filter `supportPending` (`true`: the live `NOFEL` invoices whose support waits for its review, the chip "Soporte por revisar"; `false`: the others; through `supplier_invoice_support_pending_idx`).

**Revision 16b (slice 16b stage 2, 2026-12-11; the approved list `16-v231.md`, gap G-28; BR-PUR-016, BR-PUR-022, BR-PAY-009 and BR-PAY-010 as revised, BR-INT-003, BR-INT-014; provisional on the import cost account, a-52 a):** an invoice of a supplier from abroad (`EXTERIOR`) is accepted, as an import document in US dollars: the body takes `"currency": "USD"`, every line has `kind` `IMPORTACION` with its `rubro` (`MERCADERIA`, naming its `productId`, or `FLETE_INTERNACIONAL`, `SEGURO`, `DAI`, `AGENTE_ADUANERO`, `TRANSPORTE_LOCAL`, `IMPUESTOS_NO_RECUPERABLES`, `OTROS_COSTOS`, naming none and no account), `quantity` in thousandths and `unitPrice` in dollar cents (E2: `rubro` required for `IMPORTACION` and refused on any other kind, `productId` required for `MERCADERIA` and refused for a cost, a local supplier's `currency` `USD` is `NOT_ALLOWED_VALUE`, an `IMPORTACION` line in a `GTQ` document is `NOT_ALLOWED_VALUE` on `lines` (a local supplier's import costs come with slice 16c), and a supplier from abroad's `dteType` other than `NOFEL`, which cites its support as BR-PAY-041 says). E21 is lifted for such a document only: any other document of a supplier from abroad, and one in `GTQ`, is still `PAY_FOREIGN_SUPPLIER_NOT_AVAILABLE`; E5 is lifted for it (a-41 a: no withholding on foreign goods). Step 5 reads the stored rate of the invoice date, or of the last of the 7 days before it, `FOR SHARE` (`ledger.api.ExchangeRates.share`), and refuses the document without one: **E27** `PAY_RATE_MISSING` (422, `params.date`). Each line's quetzal amount is its dollar amount (quantity x unit price / 1000, to the cent) times the rate, rounded half up once per line (the generated `amount`, a-49 a), with no IVA; the line keeps `currency`, `rate` and `amountForeign`, and the invoice its `currency`, `rate` and `rateDate`; the total is the sum in quetzales, the balance is owed and paid in quetzales. Step 9's entry debits each import line's base to the account the role `ADVANCES` names (a-52 a; E11 when it names none) and credits the supplier from abroad's payables (`SUPPLIERS_FOREIGN`); no stock moves (the goods enter at the import's close, slice 16d). The supplier's NIT column holds its tax id abroad. An import line applies no advance (`PAY_ADVANCE_NOT_ALLOWED`, `reason` `IMPORT`; the liquidation is slice 16c's) and a purchase order has no import line. The void is as any invoice's; the rate it cited cannot be voided while it is posted (UC-INT-018 E5). The file, its DUCA and the rate fixed by the DUCA's date are slice 16c's. Tests TC-PAY-003-80..83.

**Revision 16c (slice 16c, 2026-12-11; BR-PUR-015, BR-PUR-017, BR-PUR-022 as revised; the approved list `16-v231.md`):** the body of an import document takes an optional `importFileId`: the supplier's own `ABIERTO` import file in US dollars (a foreign supplier's document is otherwise a free-standing one, as in 16b). Under the supplier's lock and the rate's `FOR SHARE`, Step 4 locks the file `FOR SHARE`: another supplier's file or a file for a `GTQ` document is `REFERENCE_NOT_ALLOWED` on `importFileId`, an unknown one `REFERENCE_NOT_FOUND`, a file not `ABIERTO` `PUR_IMPORT_STATUS_INVALID` (409). A `MERCADERIA` line of a file's document needs the file's DUCA recorded first, which fixes its rate (a-64 a): `PUR_IMPORT_RATE_MISSING` (422, `params.file`); its product must be one of the file's lines (`REFERENCE_NOT_ALLOWED` on `lines[n].productId`). A cost rubro of the file's document is recorded at any time. The invoice still converts at its own date's stored rate (a-49 a); the file's rate is the allocation's base at the close (slice 16d). The invoice's answer carries `importFileId`, and the database proves it again at commit (`supplier_invoice_import_agrees`). The invoice's void is as any invoice's; the advance of the file is not applied by it yet (16d). Tests TC-PAY-003-90, TC-PAY-003-91.

**Revision 14c-1 stage b (2026-12-11; BR-PAY-032, BR-PAY-013):** each row carries `payable` (the total less what an advance pays) and its `advance` `{ id, number, applied, isr }` or null; `balance` and the open filter count the payable part, so an invoice an advance pays whole is never open (TC-PAY-003-59).

**Rules:** BR-PAY-013, BR-PAY-021, BR-PAY-041, BR-APR-005, BR-APR-008

**Revision UX-19 (designed 2026-12-21; the user's decision UX-19, "show, marked"; BR-APR-008; backend built 2026-12-21 (track `api-queues`), web adoption pending; provisional on the field's name and shape, Claude's recommendation, user pre-authorised 2026-12-21):** each item also answers `barred`: `null` when the session may act on it or it is not waiting for a decision the session holds the permission for, else `{ "role": "SUBMITTER" | "EDITOR" | "VALIDATOR" }`, the role BR-APR-002 bars the user as on that item's open round. The web shows the row marked ("Usted lo registró", "Usted lo modificó" or "Usted lo revisó") with no action; the server refuses the action as before. No parameter, filter or error changes.

**Prototype:** `invoicesView` L7731-7737, table "Documentos contabilizados" L7736. Deliberate differences: rows of "Prototype parity".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Facturas de proveedor" |
| 2 | Web | Sends `GET /api/v1/supplier-invoices` |
| 3 | System | Validates the parameters; reads the tenant's invoices with the filters under RLS, ordered, one page plus one row, with the suppliers' names, the orders' numbers and the entries' numbers (`Postings.states`, one call for the page) |
| 4 | System | Answers `200` with the page |
| 5 | Web | Shows the table (Número, Fecha, Proveedor, Factura (serie-número), OC (or "Directa"), Total, Saldo, Vence, Estado, Partida); a row opens the invoice's page; "Registrar factura" for a user with `supplier_invoice.post`. 6c-2: "Saldo" is the balance less the posted payments, and a `CONTABILIZADA` invoice with balance 0 shows the tag "Pagada" beside its status |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `supplier_invoice.read` |
| 2 | Web | The menu entry is hidden for a user without it |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown parameter, a `status` outside the two, a `supplierId` or `purchaseOrderId` that is not a UUID, a `from` or `to` that is not a date, `from` after `to`, `open` that is not `true` or `false`, `q` over 50 characters: `400 QUERY_PARAM_INVALID` with `params.param`. A sort field outside the whitelist: `400 SORT_FIELD_INVALID`. A `size` above 200: `400 PAGE_SIZE_INVALID` |

#### Alternative Flows

**A1: Filters** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends any of `supplierId`, `status` (repeated), `from` and `to` (the invoice date, inclusive), `purchaseOrderId`, `q`, `open`; they are kept in the URL |
| 2 | System | Keeps the invoices matching all of them; `q` matches the CMP number or the DTE number anywhere, ignoring case; `open=true` keeps those with a balance above 0 (in 6c-1 the `CONTABILIZADA` ones; from 6c-2 the `CONTABILIZADA` ones not paid in full), `open=false` the others; an id of another tenant matches nothing |

#### API Endpoint

`GET /api/v1/supplier-invoices`: synchronous. **Offset pagination** (`page`, `size`; default 50, at most 200). Filter whitelist: `supplierId`, `status` (repeatable), `from` and `to` (invoice date, no default: all dates), `purchaseOrderId`, `q` (at most 50 characters), `open` (`true` or `false`). Sortable fields: `invoiceDate`, `number`, `total`, `dueDate`; default `-invoiceDate` (invoice date descending, then number descending, then `id`). `invoiceDate` is served by `supplier_invoice_date_idx`, `number` by `supplier_invoice_number_key`, `total` by `supplier_invoice_total_idx`, `dueDate` by `supplier_invoice_due_idx`; the supplier filter by `supplier_invoice_supplier_idx`, the order filter by `supplier_invoice_order_idx`, `open=true` by `supplier_invoice_open_idx`. `q` scans the tenant's rows (a few thousand a year; plans in the migration `pay_supplier_invoice`). 6c-2: `balance` and `pendingPayments` are summed for the page's rows in one grouped read of `supplier_payment_line_invoice_idx` joined to the payments by their primary key; `open=true` keeps the candidates of `supplier_invoice_open_idx` (the `CONTABILIZADA` invoices, of the supplier when `supplierId` is given) whose posted amounts, read through the same index, are below their total (plans with the migration `pay_supplier_payment`).

**Counts:** none (`hasNext`): the list grows with the company and its filters are free, so no total is kept (`backend/CLAUDE.md`, "Counts").

**Sample Response** `200`, shortened to one item

```json
{ "items": [ { "id": "0193d6a1-2b00-7a10-8c01-000000000f01", "number": "CMP-2026-000001", "status": "CONTABILIZADA",
               "supplier": { "id": "…", "code": "PRV-2026-000001", "legalName": "Distribuidora La Económica, S.A.", "nit": "45871236", "status": "ACTIVO" },
               "dteSeries": "A1B2C3D4", "dteNumber": "1234567890", "dteAuthorization": "a1b2c3d4-0000-4e5f-8a9b-0c1d2e3f4a5b",
               "invoiceDate": "2026-11-23", "dueDate": "2026-12-23", "stockDate": "2026-11-23",
               "branch": { "id": "…", "code": "0101", "name": "Sucursal Centro", "active": true }, "costCenter": null, "businessLine": null, "project": null,
               "purchaseOrder": null, "vatCredit": true, "vatRate": 1200, "currency": "GTQ",
               "total": 649600, "base": 580000, "vat": 69600, "balance": 649600, "lineCount": 2, "notes": null,
               "entry": { "id": "…", "number": "CO-2026-000001", "status": "POSTED" }, "reversal": null,
               "recordedBy": { "id": "…", "name": "Contador Demo" },
               "voidReason": null, "voidedAt": null, "voidedBy": null, "version": 1, "…": "the standard fields" } ],
  "page": { "size": 50, "hasNext": false } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-001-01 | List on screen | In the first demo company, an invoice the spec records as the accountant (`contador@example.test`) with a DTE number unique to the run | Open "Facturas de proveedor"; search its DTE number | The row with its number, supplier, total, "Contabilizada" and the entry's number | A row opens the invoice's page; the auditor sees the list and no "Registrar factura" | e2e |
| TC-PAY-001-02 | Body and default order | Three invoices: two dated today (numbers 000002 and 000003), one yesterday | `GET /supplier-invoices` | `200`; 000003, 000002, then yesterday's | Every field of the shape; `entry` with its number and state; `balance` equals `total`; `page.hasNext` false and no `total` | api |
| TC-PAY-001-03 | Sort and invalid sort | Invoices with different totals and due dates, two with the same total | `sort=total`; `sort=-number`; `sort=dueDate`; `sort=supplier` | Totals ascending with the id as tie break; numbers descending; due dates ascending; `400 SORT_FIELD_INVALID` with `params.allowed` | | api |
| TC-PAY-001-04 | Filters | Invoices of two suppliers, one voided, one billing an order, on three dates | `supplierId`; `status=ANULADA`; `from`/`to`; `purchaseOrderId`; `q` with part of a DTE number in lower case; `q=000002`; `open=true`; `open=false`; `size=1` | The matching rows each time | The voided one only with `open=false` or `status=ANULADA`; `hasNext` true with `size=1` and more rows | api |
| TC-PAY-001-05 | Invalid parameters | none | `status=PAGADA`; `supplierId=abc`; `from=2026-13-01`; `from` after `to`; `open=maybe`; `q` of 51 characters; `size=201`; `foo=1` | `400` with the code of E2 | `params.param` names the parameter | api |
| TC-PAY-001-06 | Tenant isolation and no permission | Invoices in tenants A and B; a user without `supplier_invoice.read` | `GET` as a user of B; with A's supplier as `supplierId`; as the user without the permission | Only B's; no rows; `403 AUTH_FORBIDDEN` with `params.permission` `supplier_invoice.read` | A's numbers do not show | api |
| TC-PAY-001-07 | "Soporte por revisar" (revision 14b stage 2) | Two `NOFEL` invoices, one reviewed; a voided `NOFEL` one; a `FACT` | `supportPending=true`; `false`; `supportPending=yes` | The unreviewed live one; the others; `400` | Each item's `support` null on the `FACT` | api |
| TC-PAY-001-08 | A waiting invoice the session recorded | An invoice that waits for its authorisation, recorded by a holder of `supplier_invoice.approve` | The list and the page as the recorder, another approver and a recorder without the code; authorise and reject as the recorder | `SUBMITTER` for the recorder only (BR-PAY-022 E4); `422 APR_SEGREGATION_OF_DUTIES` | A posted invoice is not marked | api |
