### UC-PRL-007: Set a salary from a date (retired)

**Goal:** Human resources record a salary change from a date, with its reason, keeping the history.

**RETIRED by T-PRL P3 (N-37; designed 2026-12-14, not built).** A salary is no longer set by a direct request: every salary after the file's first is a `SUELDO` pay change that another person approves (UC-PRL-051 proposes, UC-PRL-053 approves, UC-PRL-054 rejects; BR-PRL-042, BR-PRL-020), and approving types the salary back. The endpoint `POST /api/v1/payroll/employees/{id}/salaries` is removed with the code stage of P3 (the operation leaves `backend/openapi.json`, the web's "Nuevo salario" becomes "Proponer cambio", and TC-PRL-007-01 to -05 are replaced by TC-PRL-051 and TC-PRL-053; this file, its test case ids and its number are kept, never reused). Until then what follows is the contract as built. The checks of the date and the minimum below are UC-PRL-051's (E5, E6, E7) and UC-PRL-053's (E7).

**Description (as built, slice 20a):** Adds a `payroll_salary` row (`kind` `CAMBIO`) to an `ACTIVO` file: `validFrom` on or after the hire date and after the opening salary's date (an employee opened with a 2026 salary has no earlier history), not a date the file has a salary from already; `monthlySalary` 1 to 100 000 000 cents, not below the minimum wage in force on `validFrom` (BR-PRL-020); `reason` 1 to 200 characters. A salary is never changed or deleted: a mistaken amount is corrected by a row from a later date (one row per date, so the same date cannot be typed again; the run of the mistaken period is then corrected by a `COMPLEMENTARIA` run, 20d). The file's version goes one up (the salary is part of what a reader saw). From 20d a run marks the employee "salary changed since the last approved run" (BR-PRL-020).

| Field | Value |
|---|---|
| Primary Actor | Human resources (`payroll.employee`) |
| Trigger | "Nuevo salario" on the file's page |

**Preconditions:** Permission `payroll.employee`.

**Postconditions (Success):** A `payroll_salary` row; the file one version up; an `audit_event` `payroll_employee.salary` with the salary in force before (on `validFrom`) and the new one (the log's readers, `audit.read`, are ADMIN and AUDITOR, who both hold `payroll.read` in the seeded profiles; a per-event gate on the log waits for the company's own profiles, slice 23b).

**Rules:** BR-PRL-020, BR-PRL-017, BR-PRL-038, BR-TAX-023

**Prototype:** None.

**Implementation Status:** Retired by T-PRL P3 (built 2026-12-15): replaced by UC-PRL-051 for `SUELDO`; its endpoint `POST /employees/{id}/salaries` and its tests are removed (TC-PRL-007-04 is now TC-PRL-005-05); as built before it: built (backend and web, slice 20a, 2026-12-11).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/employees/{id}/salaries` with `If-Match` (the file's version) and the body |
| 2 | System | Locks the file; compares the version; checks it `ACTIVO` |
| 3 | System | Checks the date and the amount against the minimum in force on `validFrom` |
| 4 | System | Inserts the salary; raises the file's version; writes the audit event |
| 5 | System | `201` with the file (UC-PRL-005's shape) and its new `ETag` |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.employee` |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-PRL-020)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A field missing (`REQUIRED`); `validFrom` before the hire date or before the opening salary's date (`OUT_OF_RANGE` with `params.min`: the history starts at the `INGRESO`, BR-PRL-020), or a date the file has a salary from (`NOT_UNIQUE`); `monthlySalary` out of range; `reason` too long or not one line. `400` |

**E3: File ended** (at Step 2) `PRL_EMPLOYEE_NOT_ACTIVE` (BR-PRL-019)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409`, `params.status` `BAJA` |

**E4: Below the minimum** (at Step 3) `PRL_SALARY_BELOW_MINIMUM` (BR-PRL-020, BR-PRL-017)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422`, `params.minimum`, `params.key` |

**E5: No minimum wage for the date** (at Step 3) `PRL_LEGAL_PARAMETER_MISSING` (BR-PRL-038)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422`, `params.key`, `params.date` |

**E6: Not found, stale** (at Step 2) `RESOURCE_NOT_FOUND`, `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404`; `412`; `428` |

#### API Endpoint

`POST /api/v1/payroll/employees/{id}/salaries`: synchronous. **`If-Match` required** (the file's version; it stands for the idempotency of this write: a replay finds the version moved, `412`).

```json
{ "validFrom": "2026-07-01", "monthlySalary": 450000, "reason": "Ajuste por desempeño" }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `PRL_EMPLOYEE_NOT_ACTIVE` (409), `PRL_SALARY_BELOW_MINIMUM` (422), `PRL_LEGAL_PARAMETER_MISSING` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-007-01 | A raise | An active file at its opening salary | A raise from 2026-07-01 | `201` | Two salaries; `salaryInForce` the raise when today is after it; the file one version up; `audit_event` `payroll_employee.salary` with before and after | api |
| TC-PRL-007-02 | Dates and amounts refused | A file hired 2026-02-01 with a salary from that date | `validFrom` 2026-01-15; 2026-02-01 again; Q3,000.00 in 2026; a 2027 date | `400`, `400`, `422`, `422` | `OUT_OF_RANGE`; `NOT_UNIQUE` on `validFrom`; `PRL_SALARY_BELOW_MINIMUM`; `PRL_LEGAL_PARAMETER_MISSING` | api |
| TC-PRL-007-03 | Ended file, stale version | A `BAJA` file; an active one read before a change | POST each | `409`, `412` | | api |
| TC-PRL-007-04 | The database keeps salaries | A salary row | `UPDATE` and `DELETE` as the application role | Refused | No privilege; the owner's update refused by the guard | api |
| TC-PRL-007-05 | On screen | Human resources signed in; a demo file | "Nuevo salario", the date, amount and reason, "Guardar" | The history with the new row | | e2e |

---
