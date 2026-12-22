### UC-PRL-008: Assign a guard to a post from a date

**Goal:** Human resources place a guard at a contract's post, so the guard's shifts there are its own (`TURNO`) and its pay and hours go to that contract's project.

**Description:** Slice 20b. For an `ACTIVO` `TURNOS` file: `contractLineId` names a `PUESTO` line of an `INSTITUCIONAL` customer's contract (UC-CLI-023), in force with its contract on `validFrom` (read and shared through `partners.api.CustomerContracts`); `validFrom` on or after the hire date and after the open assignment's own `validFrom`. The open assignment, if any, is ended the day before (`validTo` = `validFrom` − 1), and the new one opens. One open assignment per guard (a partial unique index). An assignment is never deleted.

| Field | Value |
|---|---|
| Primary Actor | Human resources (`payroll.employee`) |
| Trigger | "Asignar puesto" on the file's page |

**Preconditions:** Permission `payroll.employee`.

**Postconditions (Success):** The previous open assignment ended; a new `payroll_post_assignment` row; the file one version up; an `audit_event` `payroll_employee.assign_post` with the posts before and after.

**Rules:** BR-PRL-022

**Implementation Status (V338 HR-1 stage 3):** Revised 2026-12-19: a post is also taken for an `ALTA_REGISTRADA` file (a hired guard's post may start on its first day, before the run authorises the Alta); a file `BAJA` or `ALTA_RETIRADA` refuses it (`PRL_EMPLOYEE_NOT_ACTIVE`). Withdrawing an Alta (UC-PRL-105, a held case) ends the file's open post on its own start date. The database guard `payroll_post_assignment_guard` accepts `ACTIVO` and `ALTA_REGISTRADA` (migration `V20261219060500`). TC-PRL-008-05 in `PayrollRunApiTest`.

**Implementation Status (GEN-11):** Web 2026-12-22: the conflict step of the errors (`web/projects/areas/payroll/src/conflict/`).

**Prototype:** "Cliente base" and "Turno" of `BT_EMPLOYEES` (hard-coded).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/employees/{id}/post-assignments` with `If-Match` (the file's) and `{contractLineId, validFrom}` |
| 2 | System | Locks the file; compares its version; checks it `ACTIVO` and `TURNOS` |
| 3 | System | Shares the line through `CustomerContracts.shareLine`; checks a `PUESTO` in force on `validFrom` |
| 4 | System | Ends the open assignment; inserts the new one; raises the file's version; writes the audit event |
| 5 | System | `201` with the file and its `ETag` |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.employee` |

**E2: Invalid body** (at Steps 2-4) `VALIDATION_FAILED` (BR-PRL-022)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A field missing (`REQUIRED`); `contractLineId` not a line of the company (`REFERENCE_NOT_FOUND`); `validFrom` before the hire date or not after the open assignment's start (`OUT_OF_RANGE`); the file `SALARIO_FIJO` (`NOT_ALLOWED_VALUE` on `contractLineId`). `400` |

**E3: File ended** (at Step 2) `PRL_EMPLOYEE_NOT_ACTIVE` (BR-PRL-019)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409`, `params.status` |

**E4: Not a post in force** (at Step 3) `PRL_POST_NOT_IN_FORCE` (BR-PRL-022)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The line is a `RENTA`, or it or its contract is not in force on `validFrom`, or its customer is not `INSTITUCIONAL`: `422` |

**E5: Not found, stale** (at Step 2) `RESOURCE_NOT_FOUND`, `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404`; `412`; `428` |
| 2 | Web | Never an overwrite (GEN-9, GEN-11, case 3): the dialog reads the labour file (UC-PRL-005) again, shows it, lists what moved ("Antes" against "Ahora") and clears the chosen post, so the person picks it again; a file that no longer takes a post (`PRL_EMPLOYEE_NOT_ACTIVE`) leaves "Asignar" disabled with the reason. A read that fails keeps the old version |

#### API Endpoint

`POST /api/v1/payroll/employees/{id}/post-assignments`: synchronous. **`If-Match` required** (the file's).

```json
{ "contractLineId": "0193…", "validFrom": "2026-12-01" }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `PRL_EMPLOYEE_NOT_ACTIVE` (409), `PRL_POST_NOT_IN_FORCE` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-008-01 | Assigned, then moved | A guard's file; two posts in force | Assign from 2026-11-01; then from 2026-12-01 to the other | `201` twice | The first ended 2026-11-30; one open; `audit_event` each | api |
| TC-PRL-008-02 | A rental, an ended contract, an administrator | A `RENTA` line; a contract ended; a `SALARIO_FIJO` file | Assign each | `422`, `422`, `400` | `PRL_POST_NOT_IN_FORCE` twice; `NOT_ALLOWED_VALUE` | api |
| TC-PRL-008-03 | A date before the open one, another tenant's line | An open assignment from 2026-12-01; a line of company B | From 2026-11-15; B's line | `400` twice | `OUT_OF_RANGE`; `REFERENCE_NOT_FOUND` | api |
| TC-PRL-008-04 | On screen | Human resources; the demo contract's post | "Asignar puesto", the post and date, "Guardar" | The file shows the post | | e2e |
| TC-PRL-008-05 | A registered hire takes a post, a withdrawn one does not | A `TURNOS` Alta registered with a hire date of 2026-11-17 | A post from the hire date; withdraw the Alta; a post again | `201`; `409` `PRL_EMPLOYEE_NOT_ACTIVE` | The first post ended on 2026-11-17 by the withdrawal | api |

---
