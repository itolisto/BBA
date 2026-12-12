### UC-SUP-015: Deactivate or reactivate an employee

**Goal:** Stop an employee from being chosen for new pay, or bring it back, keeping why.

**Description:** A holder of `employee.block` makes an `ACTIVO` employee `INACTIVO`, or an `INACTIVO` one `ACTIVO`, always with a reason (BR-SUP-023). The record and its number stay; an inactive employee's bank details cannot be verified (UC-SUP-014 E2), and a manual entry may still name it (BR-JRN-017, any status). Slice 14b stage 4.

| Field | Value |
|---|---|
| Primary Actor | Finance manager (`employee.block`) |
| Trigger | "Desactivar" or "Reactivar" on the employee's page |

**Preconditions:** Permission `employee.block`; the version the client read.

**Postconditions (Success):** The new status with `statusReason`, `statusChangedBy` and `statusChangedAt` (the database stamps the last two); `version` + 1; an `audit_event` `employee.deactivate` (WARNING) or `employee.reactivate` (INFO) with the reason.

**Rules:** BR-SUP-023, BR-APR-005

**Prototype:** V231 hides an `EM` partner whose status reads inactive (L17134) and has no screen that sets it. Deliberate: a reason each way, as a supplier's stop.

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `POST /api/v1/employees/{id}/status` with `{ "status", "reason" }` and `If-Match` |
| 2 | System | Runs the checks of "Every authenticated request"; reads the body |
| 3 | System | Locks the employee; checks the version and that the status changes |
| 4 | System | Writes the status and its reason; writes the audit event |
| 5 | System | Answers `200` with the employee and `ETag` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `employee.block` |

**E2: Invalid body** (at Step 2) `VALIDATION_FAILED` (BR-SUP-023)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `status` missing (`REQUIRED`) or not `ACTIVO` or `INACTIVO` (`NOT_ALLOWED_VALUE`); `reason` missing or blank (`REQUIRED`), over 500 (`TOO_LONG`) or the same as the last change's word for word (`NOT_UNIQUE`: each change keeps a reason of its own, which the database requires); another field (`UNKNOWN_FIELD`). `400` |

**E3: Already in that status** (at Step 3) `SUP_EMPLOYEE_STATUS_INVALID` (BR-SUP-023)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.status` the current one |

**E4: Stale or missing version, not found** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428`; `404` |

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/employees/{id}/status`: synchronous. **`If-Match` required.** Body `{ "status": "INACTIVO", "reason": "Baja laboral" }`.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `SUP_EMPLOYEE_STATUS_INVALID` (409).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SUP-015-01 | Deactivated and reactivated | An active employee | `INACTIVO` with a reason; a change of its name; `ACTIVO` with another reason | `200` each | `statusReason`, `statusChangedBy`, `statusChangedAt` each time; `audit_event` `employee.deactivate` WARNING then `employee.reactivate` INFO; the inactive one changed | api |
| TC-SUP-015-02 | Refused | An active employee; one deactivated with the reason "Licencia" | `ACTIVO` again; no reason; `status` `BAJA`; the second reactivated with "Licencia"; without `employee.block`; `If-Match` `"9"` | `409`, `400`, `400`, `400`, `403`, `412` | `params.status` `ACTIVO`; `REQUIRED` on `reason`; `NOT_ALLOWED_VALUE` on `status`; `NOT_UNIQUE` on `reason` | api |

---
