### UC-PAY-013: Reject an invoice's differences

**Goal:** Someone other than the recorder turns the differences down, with the reason, so Purchasing revises the order.

**Description:** Moves a `PENDIENTE_AUTORIZACION` invoice to `DIFERENCIA_RECHAZADA` with a reason of 1 to 500 characters (slice 12c stage 3, list approved by the user 2026-12-07; BR-PAY-022): under the invoice's and the order's locks it compares the invoice again and, when the differences are those its round was opened on, rejects the round (`Approvals.reject`, BR-APR-002). Nothing is posted. The invoice keeps its number, its DTE and what it holds of the order; it waits for the order's revision (UC-PUR-011, stage 4) and the comparison again (UC-PAY-014), or is discarded (UC-PAY-015). A pending revision of the order does not hold the rejection back: the user decision of 2026-12-07 (a) holds what posts or compares (UC-PAY-003 E20, UC-PAY-012 E9, UC-PAY-014 E4), and a rejection posts nothing.

| Field | Value |
|---|---|
| Primary Actor | Logistics manager (`LOG_GER`) or the administrator |
| Trigger | "Rechazar diferencia" on a waiting invoice's page (stage 5), writes the reason, confirms |

**Preconditions:** Permissions `supplier_invoice.read` and `supplier_invoice.approve`; the invoice is `PENDIENTE_AUTORIZACION`; the caller did not record it.

**Postconditions (Success):** Status `DIFERENCIA_RECHAZADA`; the round `REJECTED` with the `REJECT` step and its reason; `version` one higher; an `audit_event` `supplier_invoice.reject_difference` (WARNING) with the number and the reason.

**Rules:** BR-PAY-022, BR-PUR-009, BR-APR-002, BR-APR-005

**Prototype:** none (as UC-PAY-012).

**Lock order:** the invoice `FOR NO KEY UPDATE` → the order → its round.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Rechazar diferencia"; a dialog asks for "Motivo del rechazo" (required, up to 500 characters); confirms |
| 2 | Web | Sends `POST /api/v1/supplier-invoices/{id}/reject-difference` with `{ "reason": "…" }` and `If-Match` |
| 3 | System | Validates the body; in one transaction locks the invoice; checks it is `PENDIENTE_AUTORIZACION`, then the version; refuses its recorder |
| 4 | System | Locks the order, compares again and checks the fingerprint (as UC-PAY-012 step 5) |
| 5 | System | Adds the `REJECT` step with the reason (`Approvals.reject`, which closes the round `REJECTED`); sets `DIFERENCIA_RECHAZADA`; inserts the `audit_event`; answers `200` with the invoice and the new `ETag` |
| 6 | Web | Shows "Se rechazó la diferencia. Compras debe revisar la orden." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `supplier_invoice.approve` |

**E2: No reason** (at Step 3) `VALIDATION_FAILED` (BR-PAY-022)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `reason` absent, `null` or blank: `REQUIRED`; over 500 characters: `TOO_LONG`; any other field: `UNKNOWN_FIELD` |

**E3: The recorder** (at Step 3) `APR_SEGREGATION_OF_DUTIES` (BR-PAY-022, BR-APR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.step` `REJECT` and `params.role` `SUBMITTER`; nothing changes |

**E4: Wrong status** (at Step 3) `PAY_INVOICE_STATUS_INVALID` (BR-PAY-022)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The invoice is not `PENDIENTE_AUTORIZACION`. Answers `409` with `params.status` |

**E5: The differences changed** (at Step 4) `PAY_DIFFERENCES_CHANGED` (BR-PAY-022)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-PAY-012 E6: `409`, nothing saved; the invoice is compared again (UC-PAY-014, user decision 2026-12-07 (b)) or discarded |

**E6: Stale or missing version, not found** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428`; `404` |

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/supplier-invoices/{id}/reject-difference`: synchronous. **`If-Match` required.** Body `{ "reason": "…" }` (1 to 500 characters).

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Response** `200`, `ETag: "2"`: the invoice with `status` `DIFERENCIA_RECHAZADA`, `entry` `null`, its `differences` as they stand and `rounds` `[{ "status": "REJECTED", "steps": [SUBMIT, REJECT with its reason] }]`.

**Error codes:** `VALIDATION_FAILED` (400), `APR_SEGREGATION_OF_DUTIES` (422), `PAY_INVOICE_STATUS_INVALID` (409), `PAY_DIFFERENCES_CHANGED` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-013-01 | A rejected difference waits for the order's revision | A waiting invoice with a price difference | Reject with a reason; then authorise it | `200` `DIFERENCIA_RECHAZADA`, the round `REJECTED` with the reason on its `REJECT` step, the differences still shown; then `409 PAY_INVOICE_STATUS_INVALID` | It still holds its quantity (`heldQuantity`); one `supplier_invoice.reject_difference` | api |
| TC-PAY-013-02 | The recorder never rejects; a reason is required | A user with `.post` and `.approve` records it | Reject as that user; as the accountant; as the approver with a blank reason, `{}`, 501 characters, an unknown field | `422 APR_SEGREGATION_OF_DUTIES` with `REJECT`/`SUBMITTER`; `403` with `supplier_invoice.approve`; `400` four times | The invoice still waits, its round open | api |
| TC-PAY-013-03 | Status, version, tenant and the differences changed | A posted invoice; a waiting one of 12 against a pending of 11 | Reject the posted one; the waiting one with `If-Match: "0"`, without it, as another company's approver; void the posted one and reject | `409 PAY_INVOICE_STATUS_INVALID`; `412`; `428`; `404`; `409 PAY_DIFFERENCES_CHANGED` | Nothing saved by a refusal | api |
| TC-PAY-013-04 | Reject on screen, then discard (slice 12c stage 5, with UC-PAY-015) | An invoice the accountant records at Q454.50 against Q450.00 | The logistics manager reads "Diferencias con la orden", "Rechazar diferencia" with a reason; the accountant "Descartar" with a reason | The price row Q450.00 ordered, Q454.50 invoiced; "Se rechazó la diferencia. Compras debe revisar la orden."; "Diferencia rechazada", "Comparar con la orden" offered; "Se descartó la factura {número}."; "Descartada" with the reason | — | e2e |
