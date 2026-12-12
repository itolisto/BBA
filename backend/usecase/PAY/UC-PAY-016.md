### UC-PAY-016: List the ISR withholdings

**Goal:** The accountant sees what the company has withheld from suppliers, what it still owes SAT and what is overdue.

**Description:** Returns the company's ISR withholdings with filters by month, supplier, status and overdue, and a `summary` of what is pending to be paid to SAT (`PENDIENTE_SAT`), in total, overdue and per month with its due date. The screen "Retenciones ISR" (`/compras/retenciones-isr`) shows the KPIs "Pendiente por enterar" and "Vencidas" from the summary, the table, and "Pagar a SAT" per pending month (UC-PAY-020).

| Field | Value |
|---|---|
| Primary Actor | Accountant, treasurer, auditor |
| Trigger | Opens Compras, Retenciones ISR; filters |

**Preconditions:** Permission `payment.read`.

**Postconditions (Success):** none; a read.

**Revision 14c-1 stage b (2026-12-11; BR-PAY-046):** a withholding is of source `SUPPLIER_PAYMENT` (one per payment line with ISR) or `SUPPLIER_INVOICE` (the ISR withheld when an invoice applies an advance, line 1); each row adds `sourceType`, and `paymentId` and `paymentNumber` are null for an invoice's. Both kinds go into a month's payment to SAT alike (TC-PAY-003-61, TC-PAY-004-24).

**Rules:** BR-PAY-005, BR-TAX-025, BR-APR-005

**Prototype:** "Retenciones ISR" (`VISTAS.retencionesProveedores` L5936, V136 L6367). Deliberate differences: the certificate and the due date of BR-TAX-025; "Registrar pago SAT" is UC-PAY-020, prepared and approved.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Retenciones ISR" |
| 2 | Web | Sends `GET /api/v1/isr-withholdings` with the filters in the URL |
| 3 | System | Validates the parameters; reads the withholdings under RLS, ordered, one page plus one row, with the suppliers' and invoices' data and each payment to SAT's number and status; computes the `summary` over all the company's `PENDIENTE_SAT` withholdings in one grouped statement (not narrowed by the filters), the overdue ones being those whose `dueDate` is before today in Guatemala |
| 4 | System | Answers `200` with `items`, `page` and `summary` |
| 5 | Web | Shows the KPIs and the table (Fecha, Pago, Proveedor, NIT, Factura, Base, Retención, Vence, Constancia, Estado, Pago SAT); a row opens the certificate dialog for `isr_withholding.update` (UC-PAY-017); the empty state "Aún no hay retenciones de ISR." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005): `403` with `params.permission` = `payment.read`.

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`: an unknown parameter, a `month` that is not `YYYY-MM`, a `supplierId` that is not a UUID, a `status` outside the four, an `overdue` that is not `true` or `false`: `400 QUERY_PARAM_INVALID` with `params.param`.

#### Alternative Flows

**A1: Filters** (at Step 2): `month` (the withholding's month), `supplierId`, `status` (repeatable), `overdue=true` (pending and past due), `q` (the payment's number, the invoice's number or the certificate's number, at most 50 characters); an id of another tenant matches nothing.

#### API Endpoint

`GET /api/v1/isr-withholdings`: synchronous. **Offset pagination** (default 50, at most 200). Sortable fields: `withholdingDate`, `dueDate`, `amount`; default `-withholdingDate` (then `id` descending). Indexes: `isr_withholding_date_idx (tenant_id, withholding_date, id)`, `isr_withholding_pending_idx (tenant_id, period_month, id) WHERE status = 'PENDIENTE_SAT'` (the summary and the SAT preparation), `isr_withholding_supplier_idx (tenant_id, supplier_id, id)`; plans with the migration. **Counts:** none but the summary's, aggregated over the partial index (a company withholds a few hundred a year; measured with the migration).

**Sample Response** `200`, shortened:

```json
{ "items": [ { "id": "…", "paymentId": "…", "paymentNumber": "PAG-2026-000012", "lineNo": 1,
               "supplier": { "id": "…", "code": "PRV-2026-000007", "legalName": "Servicios Gómez, S.A.", "nit": "1234567" },
               "invoice": { "id": "…", "number": "CMP-2026-000031", "dteSeries": "A", "dteNumber": "1042" },
               "base": 1000000, "suggested": 50000, "amount": 25000, "adjusted": true,
               "withholdingDate": "2026-12-04", "periodMonth": "2026-12-01", "dueDate": "2027-01-15", "overdue": false,
               "certificateNumber": null, "certificateDate": null, "status": "PENDIENTE_SAT", "satPayment": null, "version": 1 } ],
  "page": { "size": 50, "hasNext": false },
  "summary": { "pendingCount": 1, "pendingTotal": 25000, "overdueCount": 0, "overdueTotal": 0,
               "months": [ { "month": "2026-12-01", "count": 1, "total": 25000, "dueDate": "2027-01-15", "overdue": false } ] } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-016-01 | Withholdings and KPIs on screen | A payment with a withheld invoice, posted by the spec | The accountant opens "Retenciones ISR" | The KPI "Pendiente por enterar" and the row with its due date and "Pendiente por enterar" | The accountant has "Registrar constancia" but no "Pagar a SAT" (it holds no `payment.prepare`); the treasurer has "Pagar a SAT" on the month; the auditor sees the table with no button | e2e |
| TC-PAY-016-02 | Body, order and summary | Three posted withholdings in two months, one overdue (a past due date by direct SQL) | `GET /isr-withholdings` | `200`, the newest first | `summary.pendingTotal` the sum, `overdueCount` 1, `months` ordered with `dueDate`; no `total` in `page` | api |
| TC-PAY-016-03 | Filters and sort | Withholdings of two suppliers, one `ANULADA`, one in a payment to SAT | `month`; `supplierId`; `status=ANULADA`; `overdue=true`; `q` the invoice's number; `sort=amount`; `sort=-dueDate`; `sort=supplier` | The matching rows; `400 SORT_FIELD_INVALID` | The summary is not narrowed by the filters; the id breaks a tie | api |
| TC-PAY-016-04 | Invalid parameters | none | `month=2026-13`; `status=X`; `overdue=1`; `size=201`; `foo=1` | `400` with the code of E2 | `params.param` | api |
| TC-PAY-016-05 | Tenant isolation and permission | Withholdings in tenants A and B; a user without `payment.read` | `GET` as B; as the user | Only B's; `403` | A's rows do not show | api |

---
