### UC-PRL-005: See a labour file

**Goal:** Human resources and the approvers see one file whole: its data, salary history, post (20b), vacation balance.

**Description:** Slice 20a. The file with the employee partner's `EMP-` code, name and status; `salaries`, every row newest first (with who set it and why); `salaryInForce` today; `vacation`: days earned (15 per completed year of service from `hireDate`, BR-PRL-011, in thousandths), days taken (the `VACACION_DIAS` novedades of the file, from 20c) and the balance; from 20b `postAssignments` (slice 20f's store deductions were removed by V270 slice A3). A path id that is not a file of the company answers `404`.

| Field | Value |
|---|---|
| Primary Actor | Payroll reader (`payroll.read`) |
| Trigger | Opens a file from "Expedientes" |

**Preconditions:** Permission `payroll.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-PRL-019, BR-PRL-011

**Prototype:** "Abrir ficha" (`btShowEmployee` L12721).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `GET /api/v1/payroll/employees/{id}` |
| 2 | System | Reads the file, its salaries and its employee |
| 3 | System | `200` with the file and `ETag` |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.read` |

**E2: Not found** (at Step 2) `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Not a file of the company, or not a UUID: `404` |

#### API Endpoint

`GET /api/v1/payroll/employees/{id}`: synchronous.

```json
{ "id": "0193…", "employee": { "id": "0193…", "code": "EMP-2026-000001", "name": "Colaborador demo 1", "status": "ACTIVO" },
  "employeeCode": "G-0101", "scheme": "TURNOS", "frequency": "QUINCENAL", "position": "Agente de seguridad",
  "hireDate": "2026-02-01", "terminationDate": null, "terminationReason": null, "workCentre": "CE1", "activity": "NO_AGRICOLA",
  "igssNumber": "1234567890", "restWeekday": null, "branchId": "0193…", "costCentreId": null, "businessLineId": null,
  "projectId": null, "status": "ACTIVO", "salaryInForce": 400228,
  "salaries": [ { "validFrom": "2026-02-01", "monthlySalary": 400228, "kind": "INGRESO", "reason": null,
                  "setBy": "0193…", "setAt": "2026-12-11T15:00:00Z" } ],
  "vacation": { "earned": 0, "taken": 0, "balance": 0 }, "postAssignments": [],
  "version": 1, "createdAt": "…", "createdBy": "0193…", "updatedAt": "…", "updatedBy": "0193…" }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-005-01 | A file with two salaries and a year of service | A file hired 2025-01-01 with its salary from 2026-01-01, a raise from 2026-06-01; the clock at 2026-07-01 | GET | `200` | `salaries` newest first; `salaryInForce` the raise; `vacation.earned` 15 000 | api |
| TC-PRL-005-02 | Another tenant's file, and a bad id | A file of company B | Company A GETs it; GETs `abc` | `404` twice | `RESOURCE_NOT_FOUND` | api |
| TC-PRL-005-03 | No permission | A user with `payroll.validate` alone | GET | `403` | Salaries are `payroll.read`'s (BR-PRL-019) | api |

---
