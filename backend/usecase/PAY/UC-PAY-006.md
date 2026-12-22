### UC-PAY-006: List supplier payments

**Goal:** The user finds a payment, the payments of a supplier or of a bank account, or the payments waiting for approval.

**Description:** Returns the company's supplier payments, newest payment date first, with filters by supplier, status, bank account, dates and a search of the number or the reference. The screen "Pagos a proveedores" shows the table with a status selector whose first option for a user with `payment.approve` is "Por aprobar" (`status=PENDIENTE_APROBACION`); a supplier's page lists its latest payments (UC-SUP-002, revised with 6c-2); a bank account's page links its payments (UC-TRE-002, revised with 6c-2).

| Field | Value |
|---|---|
| Primary Actor | Payables reader |
| Trigger | Opens Compras, Pagos a proveedores; filters or searches; or "Ver todos los pagos" on a supplier's page, "Ver pagos a proveedores" on a bank account's page |

**Preconditions:** Permission `payment.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-APR-005, BR-APR-008

**Revision UX-19 (designed 2026-12-21; the user's decision UX-19, "show, marked"; BR-APR-008; backend built 2026-12-21 (track `api-queues`), web adoption pending; provisional on the field's name and shape, Claude's recommendation, user pre-authorised 2026-12-21):** each item also answers `barred`: `null` when the session may act on it or it is not waiting for a decision the session holds the permission for, else `{ "role": "SUBMITTER" | "EDITOR" | "VALIDATOR" }`, the role BR-APR-002 bars the user as on that item's open round. The web shows the row marked ("Usted lo registró", "Usted lo modificó" or "Usted lo revisó") with no action; the server refuses the action as before. No parameter, filter or error changes.

**Prototype:** none: the prototype has no payments list (the dead "Historial de pagos" L5794). Deliberate differences: rows of "Prototype parity", "Payments".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Pagos a proveedores" |
| 2 | Web | Sends `GET /api/v1/supplier-payments` (with `status=PENDIENTE_APROBACION` for a user with `payment.approve`, who lands on "Por aprobar") |
| 3 | System | Validates the parameters; reads the tenant's payments with the filters under RLS, ordered, one page plus one row, with the suppliers' and bank accounts' names, the rounds' summaries and the entries' numbers (`Postings.states`, one call for the page) |
| 4 | System | Answers `200` with the page |
| 5 | Web | Shows the table (Fecha, Número, Proveedor, Cuenta bancaria, Método, Referencia, Total, Estado, Partida); a row opens the payment's page; "Registrar pago" for a user with `payment.prepare` (UC-PAY-008); the empty state "Aún no hay pagos registrados." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `payment.read` |
| 2 | Web | The menu entry is hidden for a user without it |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown parameter, a `status` outside the four, a `supplierId` or `bankAccountId` that is not a UUID, a `from` or `to` that is not a date, `from` after `to`, `q` over 50 characters: `400 QUERY_PARAM_INVALID` with `params.param`. A sort field outside the whitelist: `400 SORT_FIELD_INVALID`. A `size` above 200: `400 PAGE_SIZE_INVALID` |

#### Alternative Flows

**A1: Filters** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends any of `supplierId`, `status` (repeated), `bankAccountId`, `from` and `to` (the payment date, inclusive), `q`; they are kept in the URL |
| 2 | System | Keeps the payments matching all of them; `q` matches the PAG number or the reference anywhere, ignoring case; an id of another tenant matches nothing |

#### API Endpoint

`GET /api/v1/supplier-payments`: synchronous. **Offset pagination** (`page`, `size`; default 50, at most 200). Filter whitelist: `supplierId`, `status` (repeatable), `bankAccountId`, `from` and `to` (payment date, no default: all dates), `q` (at most 50 characters). Sortable fields: `paymentDate`, `number`, `total`; default `-paymentDate` (payment date descending, then number descending, then `id`). `paymentDate` is served by `supplier_payment_date_idx`, `number` by `supplier_payment_number_key`, `total` by `supplier_payment_total_idx`; the supplier filter by `supplier_payment_supplier_idx`, the bank account filter by `supplier_payment_bank_account_idx`, `status=PENDIENTE_APROBACION` by `supplier_payment_pending_idx`; another status and `q` read the tenant's payments (a few thousand a year; plans with the migration `pay_supplier_payment`).

**Counts:** none (`hasNext`): the list grows with the company and its filters are free (`backend/CLAUDE.md`, "Counts"). The approver's tray has no badge yet; a count of pending payments would be a counter (`db/COUNTERS.md`, the prototype's candidate "pending approvals per profile").

**Sample Response** `200`, shortened to one item

```json
{ "items": [ { "id": "0193d7b2-3c00-7a10-8c01-000000000a01", "number": "PAG-2026-000001", "status": "PENDIENTE_APROBACION",
               "supplier": { "id": "…", "code": "PRV-2026-000001", "legalName": "Distribuidora La Económica, S.A.", "nit": "45871236", "status": "ACTIVO" },
               "bankAccount": { "id": "…", "name": "BI Monetaria principal", "bankName": "Banco Industrial", "accountNumber": "000-123456-7", "active": true },
               "bankLedgerAccount": { "id": "…", "code": "111020101", "name": "Banco Industrial, S.A." },
               "method": "TRANSFERENCIA", "reference": "TRF-88412", "paymentDate": "2026-11-23", "currency": "GTQ",
               "total": 849600, "lineCount": 2, "notes": null,
               "round": { "number": 1, "status": "OPEN", "stepCount": 1, "submittedBy": "…", "closedBy": null, "rejectionReason": null },
               "preparedBy": { "id": "…", "name": "Tesorería Demo" }, "decidedBy": null, "decidedAt": null,
               "entry": null, "reversal": null, "voidReason": null, "voidedAt": null, "voidedBy": null,
               "version": 1, "…": "the standard fields" } ],
  "page": { "size": 50, "hasNext": false } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-006-01 | List on screen | In the first demo company, a payment the spec prepares as the treasurer (`tesoreria@example.test`) with a reference unique to the run | The finance manager (`finanzas@example.test`) opens "Pagos a proveedores"; then searches the reference | The page opens on "Por aprobar" with the row; the search finds it with its number, supplier, total and "Pendiente de aprobación" | A row opens the payment's page; the auditor sees the list and no "Registrar pago"; in `finally` the payment is rejected | e2e |
| TC-PAY-006-02 | Body and default order | Three payments: two dated today (numbers 000002 and 000003), one yesterday | `GET /supplier-payments` | `200`; 000003, 000002, then yesterday's | Every field of the shape; `round` with `stepCount` 1; `entry` null while pending; `page.hasNext` false and no `total` | api |
| TC-PAY-006-03 | Sort and invalid sort | Payments with different totals, two with the same total | `sort=total`; `sort=-number`; `sort=supplier` | Totals ascending with the id as tie break; numbers descending; `400 SORT_FIELD_INVALID` with `params.allowed` | | api |
| TC-PAY-006-04 | Filters | Payments of two suppliers from two bank accounts, one pending, one posted, one rejected, one voided, on three dates | `supplierId`; `status=PENDIENTE_APROBACION`; `status=CONTABILIZADO&status=ANULADO`; `bankAccountId`; `from`/`to`; `q` with part of a reference in lower case; `q=000002`; `size=1` | The matching rows each time | `hasNext` true with `size=1` and more rows | api |
| TC-PAY-006-05 | Invalid parameters | none | `status=APLICADO`; `supplierId=abc`; `bankAccountId=abc`; `from=2026-13-01`; `from` after `to`; `q` of 51 characters; `size=201`; `foo=1` | `400` with the code of E2 | `params.param` names the parameter | api |
| TC-PAY-006-06 | Tenant isolation and no permission | Payments in tenants A and B; the reviewer of purchases (no `payment.read`) | `GET` as a user of B; with A's supplier as `supplierId`; as the reviewer | Only B's; no rows; `403 AUTH_FORBIDDEN` with `params.permission` `payment.read` | A's numbers do not show | api |
| TC-PAY-006-07 | A payment the session prepared | A payment prepared by a holder of `payment.approve` | The list and the page as the preparer, another approver and a reader; the preparer approves | `SUBMITTER` for the preparer only; `422 APR_SEGREGATION_OF_DUTIES` | An approved payment is not marked | api |
