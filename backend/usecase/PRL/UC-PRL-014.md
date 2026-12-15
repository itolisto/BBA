### UC-PRL-014: Record an employee's novedades of a period

**Goal:** Human resources record an employee's days of absence and vacation and the overtime and double hours of a period, mostly for staff on a fixed salary.

**Description:** Slice 20c. *T-PRL P3 (designed 2026-12-14, not built): V270's overtime hours entered as a pay change (L33677) are not taken; they stay novedades here (`HORAS_EXTRA`, `HORAS_DOBLES`), and the days of an approved staff document are added to `AUSENCIA_DIAS` by the run without a row being written here (UC-PRL-017, BR-PRL-047).* A whole replacement of the employee's novedades of the period: `AUSENCIA_DIAS`, `VACACION_DIAS`, `HORAS_EXTRA`, `HORAS_DOBLES`, each a quantity in thousandths (0 removes it; days up to the period's days, hours up to 24 000 a day of the period) with a `reason`, for an `ACTIVO` file (or one ended within the period) of the period's frequency (`NOT_ALLOWED_VALUE` on `employeeId` otherwise, slice 20c), at the period's version, while it is `ABIERTO` or `REABIERTO`. The answer is the employee's novedades now and the period's new version (`periodVersion`, also the `ETag`); they are replaced by deleting the employee's rows of the period and inserting the kept ones. Vacation days count against the balance (UC-PRL-005; a balance below zero is shown, not refused: the labour reviewer's point). The recorder joins the period's `contributors`.

| Field | Value |
|---|---|
| Primary Actor | Human resources (`payroll.attendance`) |
| Trigger | "Novedades" on an employee of the period |

**Preconditions:** Permission `payroll.attendance`.

**Postconditions (Success):** The employee's `payroll_novelty` rows replaced; the period one version up; an `audit_event` `payroll_novelty.update` with before and after.

**Rules:** BR-PRL-023, BR-PRL-011

**Prototype:** None: V231 hard-codes each employee's overtime (`BT_EMPLOYEES`).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `PUT /api/v1/payroll/periods/{id}/novelties/{employeeId}` with `If-Match` (the period's) and `{items}` |
| 2 | System | Locks the period; compares its version; checks the status and the file |
| 3 | System | Replaces the rows; adds the contributor; raises the period's version; writes the audit event |
| 4 | System | `200` with the employee's novedades and the period's new `ETag` |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.attendance` |

**E2: Invalid body** (at Step 2) `VALIDATION_FAILED` (BR-PRL-023)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A kind repeated (`NOT_UNIQUE`) or unknown; a quantity out of range; a reason missing for a quantity above 0; the employee id not a labour file of the company (`REFERENCE_NOT_FOUND`), or one ended before the period (`OUT_OF_RANGE`). `400` |

**E3: Period frozen** (at Step 2) `PRL_PERIOD_STATUS_INVALID` (BR-PRL-023)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409`, `params.status` |

**E4: Not found, stale** (at Step 2) `RESOURCE_NOT_FOUND`, `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404`; `412`; `428` |

#### API Endpoint

`PUT /api/v1/payroll/periods/{id}/novelties/{employeeId}`: synchronous; `{employeeId}` is the labour file's id. **`If-Match` required** (the period's).

```json
{ "items": [ { "kind": "HORAS_EXTRA", "quantity": 6000, "reason": "Inventario de cierre" },
             { "kind": "VACACION_DIAS", "quantity": 2000, "reason": "Vacaciones" } ] }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `PRL_PERIOD_STATUS_INVALID` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-014-01 | Recorded, then replaced | An open period; an administrator's file | Overtime and vacation; then absence alone | `200` twice | The second leaves one row; the vacation balance moves on the file; the recorder a contributor | api |
| TC-PRL-014-02 | Refused | A frozen period; an open one | Any; a kind twice; a file ended before the period | `409`, `400`, `400` | | api |
| TC-PRL-014-03 | On screen | Human resources; an administrator's file of the spec's own; its own `MES` of 2026-08 | "Registrar novedades", the employee, overtime, "Guardar novedades" | The employee's novedades | | e2e |

---
