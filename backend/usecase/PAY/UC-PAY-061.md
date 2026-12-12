### UC-PAY-061: See a payment to an employee

**Goal:** See the payment with its advances.

**Description:** Slice 14c-2 (BR-PAY-044).

| Field | Value |
|---|---|
| Primary Actor | Treasurer |
| Trigger | A payment's page |

**Preconditions:** Permission `payment.read`.

**Postconditions (Success):** None.

**Rules:** BR-PAY-044

**Counts:** none.

**API Endpoint:** `GET /api/v1/employee-payments/{id}` answers `200` with `ETag`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the payment |
| 2 | System | Reads it |

#### Error Flows

**E1** `AUTH_FORBIDDEN`. **E2** `RESOURCE_NOT_FOUND`.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-061-01 | The call answers as the use case says | A paid or waiting employee advance as the call needs | The call | its success | status, entry | api |
