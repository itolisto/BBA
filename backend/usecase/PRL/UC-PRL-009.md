### UC-PRL-009: End an employment

**Goal:** Human resources end a file with its date and reason, so no later run takes the employee.

**Description:** Slice 20a. For an `ACTIVO` file: `terminationDate` on or after the hire date and on or after the last salary's `validFrom`, `reason` 1 to 200 characters. The file turns `BAJA` for good (BR-PRL-019; a re-hire is not designed). From 20b the open post assignment ends on the termination date. A run of a period that ends on or after the termination date still takes the employee up to that date; a run of a later period does not (20d). The settlement (finiquito) waits for its own slice: until then a manual entry consumes the severance and vacation provisions (the list's decision 9). The employee partner keeps its status (`partners`' own, UC-SUP-015).

| Field | Value |
|---|---|
| Primary Actor | Human resources (`payroll.employee`) |
| Trigger | "Dar de baja" on the file's page |

**Preconditions:** Permission `payroll.employee`.

**Postconditions (Success):** The file `BAJA` with its date and reason, one version up; an `audit_event` `payroll_employee.terminate` (WARNING).

**Rules:** BR-PRL-019

**Prototype:** None.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/employees/{id}/termination` with `If-Match` and `{terminationDate, reason}` |
| 2 | System | Locks the file; compares its version; checks it `ACTIVO` |
| 3 | System | Checks the date; updates the file `BAJA`; writes the audit event |
| 4 | System | `200` with the file and its `ETag` |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.employee` |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-PRL-019)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A field missing; `terminationDate` before the hire date or the last salary's date, or (20b) before the open post assignment's start (`OUT_OF_RANGE`); `reason` too long. `400` |

**E3: Already ended** (at Step 2) `PRL_EMPLOYEE_NOT_ACTIVE` (BR-PRL-019)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409`, `params.status` `BAJA` |

**E4: Not found, stale** (at Step 2) `RESOURCE_NOT_FOUND`, `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404`; `412`; `428` |

#### API Endpoint

`POST /api/v1/payroll/employees/{id}/termination`: synchronous. **`If-Match` required.**

```json
{ "terminationDate": "2026-11-30", "reason": "Renuncia voluntaria" }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `PRL_EMPLOYEE_NOT_ACTIVE` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-009-01 | Ended | An active file | A date and reason | `200` | `BAJA` with them; `audit_event` `payroll_employee.terminate` WARNING; a later salary or change answers `PRL_EMPLOYEE_NOT_ACTIVE` | api |
| TC-PRL-009-02 | Date refused, ended twice | A file hired 2026-02-01; a `BAJA` file | 2026-01-31; end it again | `400`, `409` | `OUT_OF_RANGE`; `PRL_EMPLOYEE_NOT_ACTIVE` | api |
| TC-PRL-009-03 | The database keeps `BAJA` | A `BAJA` file | `UPDATE` its status back to `ACTIVO` as the application role | Refused by the guard | | api |
| TC-PRL-009-04 | On screen | Human resources; a demo file | "Dar de baja", date and reason, "Confirmar" | The file "Baja" | | e2e |

---
