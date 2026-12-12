### UC-PAY-011: Reject a supplier payment

**Goal:** A finance manager who did not prepare the payment turns it down with the reason, freeing what it held.

**Description:** Moves a `PENDIENTE_APROBACION` payment to `RECHAZADO` with a reason (1 to 500 characters), closing the round `REJECTED` (`Approvals.reject`; the preparer cannot reject, BR-APR-002). Nothing is posted; the amounts it held on its invoices and its cheque number are free again (BR-PAY-013, BR-PAY-016); it keeps its `PAG` number, so the series has no gap (BR-NUM-002). A rejected payment is terminal: the treasurer prepares a new one (BR-PAY-017).

| Field | Value |
|---|---|
| Primary Actor | Finance manager |
| Trigger | "Rechazar" on a pending payment's page, writes the reason, confirms |

**Preconditions:** Permissions `payment.read` and `payment.approve`; the payment is `PENDIENTE_APROBACION`.

**Postconditions (Success):** Status `RECHAZADO`; the round `REJECTED` with the `REJECT` step and its reason; `version` one higher; the invoices' `pendingPayments` lower by its amounts; an `audit_event` `supplier_payment.reject` (WARNING) with the number and the reason.

**Rules:** BR-PAY-017, BR-APR-002, BR-APR-005, BR-NUM-002

**Prototype:** none: the prototype has no approval of payments (the plan 'PAY' L6791 is text). Deliberate differences: rows of "Prototype parity", "Payments".

**Lock order:** the payment `FOR NO KEY UPDATE` → its round. The invoices are not locked: a rejection only lowers what is held, and every writer that raises it locks the invoice.

**Revision 14b stage 1** (2026-12-11, BR-TRE-018): the rejection releases the payment's reference in the bank reference registry, a cheque's number too (BR-PAY-016).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Rechazar"; a dialog asks for "Motivo del rechazo" (required, up to 500 characters); confirms |
| 2 | Web | Sends `POST /api/v1/supplier-payments/{id}/reject` with `{ "reason": "…" }` and `If-Match` |
| 3 | System | Validates the body; in one transaction locks the payment by its id; checks it is `PENDIENTE_APROBACION`, then the version |
| 4 | System | Adds the `REJECT` step with the reason (`Approvals.reject`, which applies BR-APR-002 and closes the round `REJECTED`); sets `RECHAZADO`; inserts the `audit_event` |
| 5 | System | Answers `200` with the payment and the new `ETag` |
| 6 | Web | Shows "Se rechazó el pago."; the page shows the reason |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `payment.approve` |

**E2: No reason** (at Step 3) `VALIDATION_FAILED` (BR-PAY-017)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `reason` absent, `null` or blank: `REQUIRED`; over 500 characters: `TOO_LONG`; any other field: `UNKNOWN_FIELD` |
| 2 | Web | The dialog keeps the confirm button disabled until there is a reason |

**E3: Segregation of duties** (at Step 4) `APR_SEGREGATION_OF_DUTIES` (BR-APR-002, BR-PAY-017)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The person prepared the payment: `422` with `params.step` `REJECT` and `params.role` `SUBMITTER`; nothing changes |
| 2 | Web | "Rechazar" was already disabled with "Usted preparó este pago" |

**E4: Wrong status** (at Step 3) `PAY_PAYMENT_STATUS_INVALID` (BR-PAY-017)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The payment is not pending. Answers `409` with `params.status` |

**E5: Stale or missing version, not found** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428`; `404` |

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/supplier-payments/{id}/reject`: synchronous. **`If-Match` required.** `Idempotency-Key` not used: the version guards it. Body `{ "reason": "…" }` (1 to 500 characters).

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "1"`

```json
{ "reason": "El cheque se emitirá desde la cuenta de proveedores; preparar de nuevo." }
```

**Sample Response** `200`, `ETag: "2"`: the payment with `status` `RECHAZADO`, `round` `{ "status": "REJECTED", "closedBy": "<the caller>", "rejectionReason": "…" }`, `decidedBy` the caller, `entry` `null`, `payee` `null`.

**Error codes:** `VALIDATION_FAILED` (400), `APR_SEGREGATION_OF_DUTIES` (422), `PAY_PAYMENT_STATUS_INVALID` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-011-01 | Reject on screen | A payment the spec prepares as the treasurer | The finance manager opens it, "Rechazar", writes a reason, confirms | The notice; "Rechazado" with the reason | No action is left on the page; the treasurer's view shows the reason; the invoice is open again with nothing pending | e2e |
| TC-PAY-011-02 | Rejected with a reason, amounts and number freed | A pending cheque payment `000777` of 60 000 on an invoice of 100 000, prepared by A | B rejects with a reason; then a payment of 100 000 on the invoice and a cheque `000777` from the same bank account | `200`, `RECHAZADO`; then `201` | Round `REJECTED` with the reason on its `REJECT` step; one `audit_event` `supplier_payment.reject` WARNING with the reason; no entry; the `PAG` series' last value unchanged by the rejection (the payment keeps its number) | api |
| TC-PAY-011-03 | The preparer cannot, reason required, wrong status, tenant | A payment prepared by A at version 1; a posted payment; a payment of tenant B | A rejects; B rejects with `{}`, `{ "reason": "  " }` and 501 characters; B rejects the posted one; `If-Match: "0"`; no header; B's id as a user of A; as the treasurer | `422 APR_SEGREGATION_OF_DUTIES` with `params.step` `REJECT` and `params.role` `SUBMITTER`; `400` with `REQUIRED` twice and `TOO_LONG`; `409 PAY_PAYMENT_STATUS_INVALID`; `412`; `428`; `404`; `403` with `payment.approve` | The pending payment unchanged after each refusal | api |
| TC-PAY-011-04 | The rejection frees the reference (slice 14b) | A pending `ELECTRONICO` payment `E-1` | Reject it; prepare another `ELECTRONICO` `E-1` from the account | `200`; `201` | The registry's row released | api |
