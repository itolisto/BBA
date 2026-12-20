### UC-PAY-064: Void a payment to an employee

**Goal:** Undo a payment entered by mistake; its advances wait for payment again.

**Description:** Slice 14c-2 (BR-PAY-044, BR-APR-007). Not the preparer; refused while an invoice applies an advance, a refund returns part of it or an expense report holds it (`PAY_ADVANCE_IN_USE`).

| Field | Value |
|---|---|
| Primary Actor | Finance manager |
| Trigger | "Anular" |

**Preconditions:** Permission `payment.void`; not the preparer.

**Postconditions (Success):** The payment `ANULADO`, the reversal, the advances `PENDIENTE_PAGO`; one `audit_event` `supplier_payment.void`.

**Rules:** BR-PAY-044, BR-APR-007

**Counts:** none.

**API Endpoint:** `POST /api/v1/employee-payments/{id}/void` with `{ "reason": "..." }` and `If-Match`; answers `200`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Voids with a reason |
| 2 | System | Locks the payment, the employee and the advances |
| 3 | System | Reverses the entry, frees the reference, sets the statuses, audits |

#### Error Flows

**E1** `AUTH_FORBIDDEN`. **E2** `JRN_VOID_BY_AUTHOR`. **E3** `PAY_PAYMENT_STATUS_INVALID`. **E4** `PAY_ADVANCE_IN_USE`. **E5** `VERSION_CONFLICT`. **E6** `RESOURCE_NOT_FOUND`.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-064-01 | The payment of an advance is voided by another person and cannot be voided under a live report | A posted payment | Void it, then submit a report and void again | `200`, `409` | `PAY_ADVANCE_IN_USE` | api |
| TC-PAY-064-02 | The void of a salary advance's payment is refused while payroll counts it and cancels the advance afterwards | A posted salary advance payment, a `DESCONTAR` decision, then a `DIFERIR` one | Void it | `409 PAY_ADVANCE_IN_USE` with `params.document`; after the release `200` and the advance `CANCELADO` | code, params, status | api |

#### Revision of T-TRE stage 2 (2026-12-19)

The void of a payment of a `SUELDO` advance is refused while a `DESCONTAR` decision of a payroll run is `VIGENTE` or `LIQUIDADA` (`409 PAY_ADVANCE_IN_USE`, `params.document` the run's number, BR-PAY-054, TC-PAY-064-02). Otherwise the deferrals payroll recorded are released (`salary_advance.release`) and the advance goes `PAGADO`, `PENDIENTE_PAGO`, `CANCELADO` with the void's reason (BR-PAY-053).
