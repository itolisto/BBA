### UC-PAY-047: Record an advance to an employee

**Goal:** Money given to an employee ahead of its spending is recorded, waiting for its payment.

**Description:** Slice 14c-2 (BR-PAY-045, BR-PAY-044). Body `{ employeeId, branchId, advanceDate, amount, purpose }`. The employee must be `ACTIVO`; the advance takes an `ANT-YYYY-NNNNNN` number and starts `PENDIENTE_PAGO`, posting nothing. Served apart from the supplier advances (UC-PAY-029).

| Field | Value |
|---|---|
| Primary Actor | Treasurer |
| Trigger | "Nuevo anticipo a empleado" |

**Preconditions:** Permission `advance.create`.

**Postconditions (Success):** The advance of kind `EMPLEADO`; one `audit_event` `advance.create`.

**Rules:** BR-PAY-045, BR-PAY-044, BR-NUM-002

**Counts:** none.

**API Endpoint:** `POST /api/v1/employee-advances` with `Idempotency-Key`; answers `201` with `Location` and `ETag`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Fills the form |
| 2 | System | Validates the body, shares the employee and the branch |
| 3 | System | Takes the number, writes the advance, audits |

#### Error Flows

**E1** `AUTH_FORBIDDEN`. **E2** `VALIDATION_FAILED`. **E3** `PAY_EMPLOYEE_NOT_ACTIVE`. **E4** `IDEMPOTENCY_KEY_REQUIRED`, `IDEMPOTENCY_KEY_REUSED`.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-047-01 | The call answers as the use case says | A paid or waiting employee advance as the call needs | The call | its success | status, entry | api |
| TC-PAY-047-02 | On screen: record an advance (slice W1) | The administrator; an active employee | "Nuevo anticipo a empleado" on "Anticipos a empleados" | The advance's page, waiting for payment | The status, the amount, "Registrar pago" and no "Liquidar" | e2e |
