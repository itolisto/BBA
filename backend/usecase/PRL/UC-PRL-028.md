### UC-PRL-028: Payslips to print and sign

**Goal:** Each employee gets a payslip with every concept and a signature line.

**Description:** Slice 20e, revised by T-PRL P1 (R-40; **not built**). For a `CERRADA` or `PAGADA` run (the run has its entry and its figures are final): one page per employee (V231's "Imprimir / PDF"), filtered by `employeeId`. Each payslip shows the employee's payment method (`TRANSFERENCIA` or `CHEQUE`) and, once the run is paid, the cheque's number.

| Field | Value |
|---|---|
| Primary Actor | Payroll reader (`payroll.read`) |
| Trigger | "Boletas" |

**Preconditions:** Permission `payroll.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-PRL-033

**Implementation Status:** Partly built (T-PRL P1, 2026-12-14): the payslips are served for a `CERRADA` or `PAGADA` run; each payslip's payment method and the cheque number are not built (they wait for the payment's cheques). `PayrollPaymentService`; TC-PRL-026-01.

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

**E2: Not closed yet** (at Step 1) `PRL_RUN_STATUS_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` |

#### API Endpoint

`GET /api/v1/payroll/runs/{id}/payslips`: synchronous.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404), `PRL_RUN_STATUS_INVALID` (409).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-028-01 | The payslips | A closed run | GET | `200` | One per employee, its net the run's; the method of each | api |
| TC-PRL-028-02 | A cheque employee, a run not closed | A paid run with a cheque employee; a run `APROBADA` | GET each | `200`; `409` | The cheque's number on that payslip only; `PRL_RUN_STATUS_INVALID` | api |

---
