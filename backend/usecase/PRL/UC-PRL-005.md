### UC-PRL-005: See a labour file

**Goal:** Human resources and the approvers see one file whole: its data, salary history, post (20b), vacation balance and deductions (20f).

**Description:** Slice 20a. The file with the employee partner's `EMP-` code, name and status; `salaries`, every row newest first (with who set it and why); `salaryInForce` today; `vacation`: days earned (15 per completed year of service from `hireDate`, BR-PRL-011, in thousandths), days taken (the `VACACION_DIAS` novedades of the file, from 20c) and the balance; from 20b `postAssignments` and from 20f the store deductions. A path id that is not a file of the company answers `404`.

**Revision, T-PRL P3 (N-37, N-38, N-40, R-43; designed 2026-12-14, not built).** The file also answers what the tabs "Cambios de pago", "Préstamos" and "Documentos" need: `pendingChange` (the one `PENDIENTE` pay change, UC-PRL-051's shape, or `null`: the previous value is still the one paid, BR-PRL-042); `concepts`, the concepts and the opt-in in force today (`kind`, `amount` or `optIn`, `validFrom`, `changeId`; those the last approved change ended are absent, BR-PRL-043, BR-PRL-045); `loans`, the file's loans (UC-PRL-055's items, BR-PRL-046); and `pendingDocuments`, the count of its `PENDIENTE` staff documents (the list is UC-PRL-057 with `employeeId`, BR-PRL-047). Each row of `salaries` gains `changeId` (null for the opening salary): `setBy` is the approver of its change, who differs from the proposer. A run's submission is refused while the change or a document is pending (UC-PRL-021), so the page shows both so that human resources can chase them.

| Field | Value |
|---|---|
| Primary Actor | Payroll reader (`payroll.read`) |
| Trigger | Opens a file from "Expedientes" |

**Preconditions:** Permission `payroll.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-PRL-019, BR-PRL-011, BR-PRL-042, BR-PRL-043, BR-PRL-046, BR-PRL-047

**Implementation Status:** Revised, backend built 2026-12-15 (T-PRL P3 code stage; web pending; `LabourFileService.responseOf` reads `pendingChange`, `concepts`, `loans`, `pendingDocuments` and `changeId` on each salary; TC-PRL-005-04 and TC-PRL-005-05 (the database keeps salaries, moved from TC-PRL-007-04) in `PayChangeApiTest` and `LabourFileApiTest`); as built before it: built (backend and web, slice 20a, 2026-12-11).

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
  "pendingChange": null, "concepts": [ { "kind": "COMISION", "amount": 150000, "validFrom": "2027-02-01", "changeId": "0193…" } ],
  "loans": [], "pendingDocuments": 0,
  "version": 1, "createdAt": "…", "createdBy": "0193…", "updatedAt": "…", "updatedBy": "0193…" }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-005-01 | A file with two salaries and a year of service | A file hired 2025-01-01 with its salary from 2026-01-01, a raise from 2026-06-01; the clock at 2026-07-01 | GET | `200` | `salaries` newest first; `salaryInForce` the raise; `vacation.earned` 15 000 | api |
| TC-PRL-005-02 | Another tenant's file, and a bad id | A file of company B | Company A GETs it; GETs `abc` | `404` twice | `RESOURCE_NOT_FOUND` | api |
| TC-PRL-005-03 | No permission | A user with `payroll.validate` alone | GET | `403` | Salaries are `payroll.read`'s (BR-PRL-019) | api |
| TC-PRL-005-04 | The pending change, the concepts and the documents (T-PRL P3) | A file with a pending salary change, a commission in force, an ended fee, a loan and two pending documents | GET | `200` | `pendingChange` the pending one; `concepts` holds the commission and not the fee; `loans` the loan; `pendingDocuments` 2; the raise's row of `salaries` has its `changeId` | api |
| TC-PRL-005-05 | The database keeps salaries | A file with its opening salary | The application role updates and deletes it; the owner role updates and deletes it | Refused each | `permission denied`; the table is append-only (moved from TC-PRL-007-04) | api |

---
