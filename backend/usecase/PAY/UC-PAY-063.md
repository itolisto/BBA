### UC-PAY-063: Reject a payment to an employee

**Goal:** A payment that does not proceed is closed with a reason.

**Description:** Slice 14c-2 (BR-PAY-044). The payment is `RECHAZADO`; its reference is freed.

| Field | Value |
|---|---|
| Primary Actor | Finance manager |
| Trigger | "Rechazar" |

**Preconditions:** Permission `payment.approve`; not the preparer.

**Postconditions (Success):** The payment `RECHAZADO`; one `audit_event` `supplier_payment.reject`.

**Rules:** BR-PAY-044, BR-APR-002

**Counts:** none.

**API Endpoint:** `POST /api/v1/employee-payments/{id}/reject` with `{ "reason": "..." }` and `If-Match`; answers `200`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Rejects with a reason |
| 2 | System | Locks the payment, rejects the round, sets the status, audits |

#### Error Flows

**E1** `AUTH_FORBIDDEN`. **E2** `RESOURCE_NOT_FOUND`, `PAY_PAYMENT_STATUS_INVALID`. **E3** `APR_SEGREGATION_OF_DUTIES`. **E4** `VALIDATION_FAILED`. **E5** `VERSION_CONFLICT`.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-063-01 | The call answers as the use case says | A paid or waiting employee advance as the call needs | The call | its success | status, entry | api |
| TC-PAY-063-02 | On screen: reject a pending payment (slice W1) | A pending payment | The finance manager rejects with a reason | `RECHAZADO` | The status, no actions left | e2e |
| TC-PAY-063-03 | A rejected payment cancels its salary advance | A pending salary advance payment | Reject it with a reason | `200`; the advance `CANCELADO` with the reason | status, audit `advance.cancel` | api |

#### Revision of T-TRE stage 2 (2026-12-19)

The rejection of a payment of a `SUELDO` advance cancels the advance (`PENDIENTE_PAGO` to `CANCELADO`, the rejection's reason as the cancellation's; audit `advance.cancel`) (BR-PAY-053, TC-PAY-063-03). A rejected payment of any other advance leaves it waiting.
