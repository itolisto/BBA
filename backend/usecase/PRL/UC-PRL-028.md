### UC-PRL-028: Payslips to print and sign

**Goal:** Each employee gets a payslip with every concept and a signature line.

**Description:** Slice 20e, revised by T-PRL P1 (R-40; built 2026-12-14). For a `CERRADA` or `PAGADA` run (the run has its entry and its figures are final): one page per employee (V231's "Imprimir / PDF"), filtered by `employeeId`. Each payslip shows the employee's payment method (`TRANSFERENCIA` or `CHEQUE`) and, once the run is paid, the cheque's number.

**T-PRL-RUN RUN-1 (2026-12-19).** The payslips are read for the employees whose lot is `PAGADO` (and those of a `CERRADA` or `PAGADA` legacy or zero-net run): `GET /api/v1/payroll/runs/{id}/payslips?lotId=&employeeId=`; a run with several lots may be read lot by lot. The method and the cheque number are the lot's.

| Field | Value |
|---|---|
| Primary Actor | Payroll reader (`payroll.read`) |
| Trigger | "Boletas" |

**Preconditions:** Permission `payroll.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-PRL-033, BR-PRL-051, BR-PRL-061

**Revised by T-PRL-RUN RUN-4 (designed 2026-12-20, not built):** the ISR total and the certificate take the typed amount of an employee's ISR entry when there is one.

**Implementation Status:** Built (T-PRL-RUN RUN-1, 2026-12-19; backend and web): payslips by lot; TC-PRL-028-05. Before RUN-1: Built (T-PRL P1, 2026-12-14); web built (T-PRL P1 stage 3, 2026-12-15: each slip shows the method and the cheque's number; the page opens from a `CERRADA` or `PAGADA` run; TC-PRL-028-04): each payslip carries `paymentMethod` (the file's method until the run is paid, then the method its live payment used) and `chequeNumber` (the cheque of the live payment, null for a transfer employee). `PayrollRunService.staff`; TC-PRL-028-01, TC-PRL-028-02 (`PayrollRunApiTest`, TC-PRL-026-04 and TC-PRL-026-09).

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
| TC-PRL-028-04 | On screen | A paid run with a cheque employee and a transfer employee | The pay slips page | The cheque employee's slip shows "Cheque" and its number, the other "Transferencia" | | e2e |
| TC-PRL-028-05 | Payslips by lot (RUN-1) | A run with a paid first lot and an unpaid complementary lot | Read the payslips; with `lotId` of each | `200`; `409` for the unpaid | Only the paid lot's employees; `PRL_LOT_STATUS_INVALID` for the unpaid lot | api |

---
