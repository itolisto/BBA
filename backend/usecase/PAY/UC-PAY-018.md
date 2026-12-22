### UC-PAY-018: List payments to SAT

**Goal:** The user finds the payments to SAT, of a month, of a kind or waiting for approval.

**Description:** Returns the company's payments to SAT, newest payment date first, with filters by status, kind, month, dates and a search of the number or the reference. The screen "Pagos a SAT" (`/compras/pagos-sat`) is shaped as "Pagos a proveedores" (UC-PAY-006): its first option for a user with `payment.approve` is "Por aprobar".

| Field | Value |
|---|---|
| Primary Actor | Payables reader |
| Trigger | Opens Compras, Pagos a SAT |

**Preconditions:** Permission `payment.read`.

**Rules:** BR-PAY-027, BR-PAY-030, BR-APR-005, BR-APR-008

**Revision UX-19 (designed 2026-12-21; the user's decision UX-19, "show, marked"; BR-APR-008; backend built 2026-12-21 (track `api-queues`), web adoption pending; provisional on the field's name and shape, Claude's recommendation, user pre-authorised 2026-12-21):** each item also answers `barred`: `null` when the session may act on it or it is not waiting for a decision the session holds the permission for, else `{ "role": "SUBMITTER" | "EDITOR" | "VALIDATOR" }`, the role BR-APR-002 bars the user as on that item's open round. The web shows the row marked ("Usted lo registró", "Usted lo modificó" or "Usted lo revisó") with no action; the server refuses the action as before. No parameter, filter or error changes.

**Prototype:** none (V136's "Registrar pago SAT" L6368 has no list).

**Revision 14h** (2026-12-11, BR-PAY-030): every kind is listed; a row answers `taxType` (null for `ISR_RETENCIONES`); a new filter `taxType` (one of BR-TAX-026's codes, E2 otherwise); the screen's column "Retenciones" reads "Concepto", "Retenciones ISR: n" or the tax type's name for an `IMPUESTO` row; the screen adds no kind filter in this slice (the API's `kind` and `taxType` serve one later).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Pagos a SAT" |
| 2 | Web | Sends `GET /api/v1/sat-payments` (with `status=PENDIENTE_APROBACION` for a user with `payment.approve`) |
| 3 | System | Validates the parameters; reads the payments under RLS, ordered, one page plus one row, with the bank accounts' names, the rounds' summaries and the entries' numbers (`Postings.states`, one call) |
| 4 | System | Answers `200` with the page |
| 5 | Web | Shows the table (Fecha, Número, Mes, Cuenta bancaria, Referencia BancaSAT, Total, Retenciones, Estado, Partida); a row opens the payment (UC-PAY-019); "Nuevo pago a SAT" for `payment.prepare`; the empty state "Aún no hay pagos a SAT." |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN` with `params.permission` `payment.read`. **E2: Invalid parameters** [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`: a `status` outside the four, a `kind` outside the list, a `month` that is not `YYYY-MM`, a `bankAccountId` that is not a UUID, a `from` or `to` that is not a date, `from` after `to`, `q` over 50 characters.

#### Alternative Flows

**A1: Filters:** `status` (repeatable), `kind`, `taxType` (since slice 14h), `month`, `bankAccountId`, `from` and `to` (the payment date, inclusive), `q` (the PSA number or the reference, ignoring case).

#### API Endpoint

`GET /api/v1/sat-payments`: synchronous. **Offset pagination** (default 50, at most 200). Sortable fields: `paymentDate`, `number`, `total`; default `-paymentDate` (then number descending, then `id`). Indexes `sat_payment_date_idx (tenant_id, payment_date, number, id)`, `sat_payment_number_key (tenant_id, number)`, `sat_payment_total_idx (tenant_id, total, id)`, `sat_payment_month_idx (tenant_id, period_month, id)`. **Counts:** none (`hasNext`).

**Sample Response** `200`, shortened:

```json
{ "items": [ { "id": "…", "number": "PSA-2026-000001", "kind": "ISR_RETENCIONES", "status": "PENDIENTE_APROBACION",
               "periodMonth": "2026-12-01", "bankAccount": { "id": "…", "name": "BI Monetaria principal" },
               "bankLedgerAccount": { "id": "…", "code": "111020101", "name": "Banco Industrial, S.A." },
               "method": "BANCASAT", "reference": null, "referenceSetAt": null, "paymentDate": "2027-01-12",
               "total": 25000, "lineCount": 1, "notes": null,
               "round": { "number": 1, "status": "OPEN", "stepCount": 1, "submittedBy": "…", "closedBy": null, "rejectionReason": null },
               "preparedBy": { "id": "…", "name": "Tesorería Demo" }, "entry": null, "version": 1 } ],
  "page": { "size": 50, "hasNext": false } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-018-01 | List on screen | A payment to SAT the spec prepares as the treasurer | The finance manager opens "Pagos a SAT" | The page opens on "Por aprobar" with the row | The row opens the page; the auditor sees no "Nuevo pago a SAT"; in `finally` the payment is rejected | e2e |
| TC-PAY-018-02 | Body and default order | Three payments to SAT (two dated alike) | `GET /sat-payments` | `200`, newest date then number first | Every field of the shape; `entry` null while pending; no `total` in `page` | api |
| TC-PAY-018-03 | Sort, filters, invalid parameters | Payments in the four states, two months | `sort=total`; `sort=supplier`; `status`; `month`; `q`; `status=X`; `size=201`; `foo=1` | The matching rows; `400` with the codes of E2 | `params.param` names the parameter | api |
| TC-PAY-018-04 | Tenant isolation and permission | Payments in tenants A and B; a user without `payment.read` | `GET` as B; as the user | Only B's; `403` | | api |
| TC-PAY-018-05 | The kind and the tax type (revision 14h) | A payment of withholdings, an IVA payment and an ISO payment | `kind=IMPUESTO`; `taxType=ISO`; `kind=ISR_RETENCIONES`; `taxType=IVA_X` | The two tax payments; the ISO one; the withholdings' one; `400 QUERY_PARAM_INVALID` | `taxType` null on the withholdings' row | api |
| TC-PAY-018-06 | A payment to SAT the session prepared | A payment to SAT prepared by a holder of `payment.approve` | The list and the page as the preparer, another approver and a reader; the preparer approves and rejects | `SUBMITTER` for the preparer only; `422 APR_SEGREGATION_OF_DUTIES` | An approved payment is not marked | api |

---
