### UC-PRL-028: Payslips to print and sign

**Goal:** Each employee gets a payslip with every concept and a signature line.

**Description:** Slice 20e. For an `APROBADA` or `PAGADA` run: one page per employee (V231's "Imprimir / PDF"), filtered by `employeeId`.

| Field | Value |
|---|---|
| Primary Actor | Payroll reader (`payroll.read`) |
| Trigger | "Boletas" |

**Preconditions:** Permission `payroll.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-PRL-033

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `GET /api/v1/payroll/runs/{id}/payslips` |
| 2 | System | `200` with the payslips |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` |

**E2: A draft** (at Step 1) `PRL_RUN_STATUS_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` |

#### API Endpoint

`GET /api/v1/payroll/runs/{id}/payslips`: synchronous.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404), `PRL_RUN_STATUS_INVALID` (409).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-028-01 | The payslips | An approved run | GET | `200` | One per employee, its net the run's | api |

---
