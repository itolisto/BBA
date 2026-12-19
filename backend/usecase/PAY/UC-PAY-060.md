### UC-PAY-060: Prepare a payment of employee advances

**Goal:** Pay one or more advances to an employee, for another person to approve.

**Description:** Slice 14c-2 (BR-PAY-044). Body `{ employeeId, bankAccountId, method (CHEQUE, ACH, ELECTRONICO), reference?, paymentDate, advanceIds (1 to 20), notes? }`. Each advance is paid whole. Lock order: the employee, then the advances in id order.

| Field | Value |
|---|---|
| Primary Actor | Treasurer |
| Trigger | "Preparar pago" |

**Preconditions:** Permission `payment.prepare`.

**Postconditions (Success):** The payment of payee kind employee and its round; one `audit_event` `supplier_payment.prepare`.

**Rules:** BR-PAY-044, BR-PAY-045, BR-PAY-020, BR-PAY-042

**Counts:** none.

**API Endpoint:** `POST /api/v1/employee-payments` with `Idempotency-Key`; answers `201`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Fills the form |
| 2 | System | Validates the body, locks the employee and the advances |
| 3 | System | Checks the employee, the advances, the bank and the destination |
| 4 | System | Takes the number, submits the round, writes the payment and its lines, audits |

#### Error Flows

**E1** `AUTH_FORBIDDEN`. **E2** `VALIDATION_FAILED`. **E3** `PAY_EMPLOYEE_NOT_ACTIVE`. **E4** `PAY_BANK_NOT_VERIFIED`. **E5** `PAY_ADVANCE_NOT_ALLOWED`, `PAY_ADVANCE_STATUS_INVALID`, `PAY_ADVANCE_IN_USE`. **E6** `PAY_DESTINATION_BANK`. **E7** `PAY_CHEQUE_DUPLICATE`. **E8** `PAY_SYSTEM_ACCOUNT_MISSING`.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-060-01 | The call answers as the use case says | A paid or waiting employee advance as the call needs | The call | its success | status, entry | api |
| TC-PAY-060-02 | On screen: prepare the payment and have it approved (slice W1) | A waiting advance of Q250.00 | "Registrar pago" on the advance's page; the finance manager approves on the payment's page | `PENDIENTE_APROBACION`, then `CONTABILIZADO`, the advance `PAGADO` | The status, the entry's link, "Liquidar" offered | e2e |
| TC-PAY-062-02 | The custodian does not approve the payment that restores the fund | A pending restoring payment | The custodian's approval | `422` | `PAY_FUND_CUSTODIAN_APPROVAL`; another person then approves | api |
| TC-PAY-065-03 | The database refuses a report approved by its custodian | A pending petty-cash report | Owner SQL | refused | message | api |
| TC-PAY-065-04 | On screen: the custodian records a voucher (slice W2) | A fund of Q3,000.00 the treasurer keeps | "Nuevo comprobante" on the fund's page | The voucher's page, open, with its amount and description | The status, the amount, the room the form showed | e2e |
| TC-PAY-065-05 | On screen: a user who keeps no fund records none (slice W2) | The administrator, who holds the code but keeps no fund | The form | The notice that no fund is kept, and no button | The notice | e2e |
| TC-PAY-060-03 | A payment restores a fund to its custodian, posts Dr the fund and Cr the bank, and is voided by another person; the payee, the limit and a spent box are refused | A fund and its custodian as an employee | The calls | `201`, `200`, `422` | bank amount, the entry's lines, the fund's balance, codes | api |
| TC-PAY-060-04 | On screen: the restoring payment's page (slice W2) | A fund of Q2,500.00 with nothing in its box; the treasurer | "Restituir" on the fund's page | What the fund lacks, and either the form or the notice that no employee is linked to the custodian | The amount, the form or the notice | e2e |

#### Revision of T-TRE stage 2 (2026-12-19)

A `SUELDO` advance (BR-PAY-053) is never named by this payment: it is paid by the one prepared by UC-PAY-071. The refusal is `422 PAY_ADVANCE_NOT_ALLOWED` with `params.reason` `KIND` (TC-PAY-071-05).
