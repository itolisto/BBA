### UC-PAY-062: Approve a payment to an employee, which posts it

**Goal:** Another person releases the payment.

**Description:** Slice 14c-2 (BR-PAY-044). The engine applies BR-APR-002; the employee is still active and its bank details unchanged since the preparation (`PAY_PAYEE_CHANGED`); one entry debits each advance's account and credits the bank; each advance becomes `PAGADO`.

| Field | Value |
|---|---|
| Primary Actor | Finance manager |
| Trigger | "Aprobar" |

**Preconditions:** Permission `payment.approve`; not the preparer.

**Postconditions (Success):** The payment `CONTABILIZADO`, its entry, the advances `PAGADO`; one `audit_event` `supplier_payment.approve`.

**Rules:** BR-PAY-044, BR-APR-002

**Counts:** none.

**API Endpoint:** `POST /api/v1/employee-payments/{id}/approve` with `If-Match`; answers `200`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Approves |
| 2 | System | Locks the payment, applies the round, locks the employee and the advances, re-checks them |
| 3 | System | Posts the entry, sets the statuses, audits |

#### Error Flows

**E1** `AUTH_FORBIDDEN`. **E2** `RESOURCE_NOT_FOUND`, `PAY_PAYMENT_STATUS_INVALID`. **E3** `VERSION_CONFLICT`. **E4** `APR_SEGREGATION_OF_DUTIES`. **E5** `PAY_EMPLOYEE_NOT_ACTIVE`, `PAY_PAYEE_CHANGED`. **E6** `PAY_ADVANCE_STATUS_INVALID`. **E7** `PAY_BANK_ACCOUNT_INACTIVE`, `PAY_BANK_ACCOUNT_CHANGED`.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-062-01 | The call answers as the use case says | A paid or waiting employee advance as the call needs | The call | its success | status, entry | api |
