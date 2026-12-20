### UC-PAY-048: See an advance to an employee

**Goal:** See the advance with its balance.

**Description:** Slice 14c-2 (BR-PAY-045). Answers the advance, its employee, status and open balance.

| Field | Value |
|---|---|
| Primary Actor | Treasurer |
| Trigger | An advance's page |

**Preconditions:** Permission `advance.read`.

**Postconditions (Success):** None.

**Rules:** BR-PAY-045

**Counts:** none.

**API Endpoint:** `GET /api/v1/employee-advances/{id}` answers `200` with `ETag`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the advance |
| 2 | System | Reads it with its balance |

#### Error Flows

**E1** `AUTH_FORBIDDEN`. **E2** `RESOURCE_NOT_FOUND`.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-048-01 | The call answers as the use case says | A paid or waiting employee advance as the call needs | The call | its success | status, entry | api |

#### Revision of T-TRE stage 2 (2026-12-19)

`kind` (`EMPLEADO` or `SUELDO`), `discountDate`, `confirmed` (a salary advance's payment is a cheque, or a transfer whose reference is recorded) and `payroll` `{ status (SIN_CONFIRMAR, PENDIENTE, EN_CORRIDA, DESCONTADO), runNumber, decision, reason, entryNumber }` are answered for a `SUELDO` advance, null/absent otherwise (BR-PAY-054). A settled one answers balance 0. Built by `SalaryAdvanceStates`, TC-PAY-071-01, TC-PAY-071-09.
