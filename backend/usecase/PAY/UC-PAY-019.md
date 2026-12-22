### UC-PAY-019: See a payment to SAT

**Goal:** The user reads a payment to SAT with the withholdings it pays, its approval and its entry.

**Description:** Returns one payment to SAT with its lines (each withholding: the supplier, the invoice, the base, the amount and the payment that withheld it), its round, its entry and its void data. For a pending payment and a user with `payment.approve` the page offers "Aprobar" and "Rechazar" (disabled with "Usted preparó este pago" for the preparer); for a posted one "Anular" for `payment.void` (disabled for its preparer) and "Completar referencia bancaria" for `payment_reference.update` (UC-PAY-024).

| Field | Value |
|---|---|
| Primary Actor | Payables reader |
| Trigger | Opens a row of "Pagos a SAT" |

**Preconditions:** Permission `payment.read`.

**Rules:** BR-PAY-027, BR-PAY-029, BR-PAY-030, BR-APR-005

**Prototype:** none.

**Final pass (2026-12-22, the audit's PAG link; built):** a `RETENCION` line's `withholding` also answers `paymentId`, the supplier payment that withheld it (null for an invoice's, as `paymentNumber`), so the page links the number to the payment (UC-PAY-007); TC-PAY-019-02 asserts it.

**Revision 14h** (2026-12-11, BR-PAY-030): each line answers `lineKind` (`RETENCION` or `IMPUESTO`); a `RETENCION` line its `withholding` with `account` null, an `IMPUESTO` line its `account` (`{ id, code, name }`, the account its payment debits) with `withholding` null; the payment answers `taxType`. The page shows, for an `IMPUESTO` payment, the tax type, the month and the account instead of the withholdings table.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/sat-payments/{id}` |
| 2 | System | Reads the payment, its lines with their withholdings, the round's summary, the entry's number and state and the reversal's; answers `200` with the `ETag` |
| 3 | Web | Shows the header, the withholdings table and the actions the status and the permissions allow |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN` (`payment.read`). **E2: Not found** [api] `RESOURCE_NOT_FOUND` (an id of another tenant too).

#### Alternative Flows

none.

#### API Endpoint

`GET /api/v1/sat-payments/{id}`: synchronous; answers `ETag`.

**Sample Response** `200`: the item of UC-PAY-018 plus `lines` (`[ { "lineNo": 1, "amount": 25000, "withholding": { "id": "…", "supplier": { … }, "invoice": { … }, "base": 1000000, "withholdingDate": "2026-12-04", "paymentNumber": "PAG-2026-000012", "paymentId": "…", "certificateNumber": null } } ]`), `entry` (`{ "id": "…", "number": "EG-2027-000004", "status": "POSTED" }`), `reversal`, `voidReason`, `voidedAt`, `voidedBy`.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-019-01 | The page on screen | A pending payment to SAT | The finance manager opens it | The withholdings table and "Aprobar" and "Rechazar" | The preparer sees them disabled with the reason | e2e |
| TC-PAY-019-02 | Body | A pending, a posted and a voided payment | `GET` each | `200` with the lines, the round, the entry and the reversal | `ETag` equals `version`; the withholding data of each line | api |
| TC-PAY-019-03 | Not found, permission | Another tenant's payment; a user without `payment.read` | `GET` | `404`; `403` | | api |
| TC-PAY-019-04 | A tax payment's body (revision 14h) | A pending IVA payment | `GET` | `200` with `kind` `IMPUESTO`, `taxType` `IVA`, one line `IMPUESTO` with its `account` and `withholding` null | | api |

---
