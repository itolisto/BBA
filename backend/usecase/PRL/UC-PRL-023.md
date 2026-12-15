### UC-PRL-023: Return a run to draft with a reason

**Goal:** The reviewer or Gerencia sends a run back to its preparer.

**Description:** Slice 20d, revised by T-PRL P1 (R-39; built 2026-12-14; slice 20d rejected from `EN_APROBACION` by the approver only). With a `reason`, at the run's version: a holder of `payroll.review` from `EN_REVISION`, or a holder of `payroll.approve` from `VALIDADA`, with the bars of the step they take (UC-PRL-048 or UC-PRL-022). The round closes rejected through the engine, the run returns to `BORRADOR` (its reviewer stamp cleared), to be recomputed or discarded, and the return replaces V231's "reject" (audit `payroll_run.return`, formerly `.reject`). The endpoint's path stays `reject` (the contract is kept, the list names it as existing); the screen says "Devolver". An `APROBADA` run is not returned: it is voided (UC-PRL-025).

| Field | Value |
|---|---|
| Primary Actor | Accountant (`payroll.review`) or Finance manager (`payroll.approve`), by the run's status |
| Trigger | "Devolver" |

**Preconditions:** Permission `payroll.review` while `EN_REVISION`, `payroll.approve` while `VALIDADA`: the permission of the step the return replaces, the exception `PERMISSIONS.md` states for a rejection (the endpoint is open to any session and the service checks the code the run's status asks for, as UC-SUP-007 and UC-PUR-008).

**Postconditions (Success):** The run `BORRADOR`; the round rejected with its reason; an `audit_event` `payroll_run.return` carrying the reason and the status it came from.

**Rules:** BR-PRL-030, BR-APR-001, BR-APR-002

**Implementation Status:** Built (slice 20d, revised by T-PRL P1 on 2026-12-14): the path stays `/reject`, the permission is read by status (`payroll.review` from `EN_REVISION`, `payroll.approve` from `VALIDADA`), the audit event is `payroll_run.return` and `reviewed_by` and `reviewed_at` are cleared. `PayrollRunService.reject`; TC-PRL-023-01, TC-PRL-023-03, TC-PRL-023-04. Web built (T-PRL P1 stage 3, 2026-12-15): "Devolver" with a reason (a confirmation dialog), offered to `payroll.review` on an `EN_REVISION` run and to `payroll.approve` on a `VALIDADA` one; the draft shows the reason in a banner; TC-PRL-023-05.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/runs/{id}/reject` with `If-Match` and `{reason}` |
| 2 | System | Locks the period, then the run; reads its status and takes the permission and the engine step it asks for (`VALIDATE` or `APPROVE`) |
| 3 | System | The engine's rejection at that step (the bars of the step); updates the run |
| 4 | System | Writes the audit event; `200` with the run |

#### Error Flows

**E1: No permission** (at Steps 1, 2) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` the one the run's status asks for (`payroll.review` or `payroll.approve`) |

**E2: No reason, wrong status, a barred person** (at Steps 2, 3) `VALIDATION_FAILED`, `PRL_RUN_STATUS_INVALID`, `APR_SEGREGATION_OF_DUTIES`, `PRL_APPROVER_IS_VALIDATOR` (BR-PRL-030)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` (`REQUIRED` on `reason`); `409` (the run is neither `EN_REVISION` nor `VALIDADA`); `422` (the preparer, an editor, or at `APPROVE` the reviewer); `403` (the period's validator) |

**E3: Not found, stale, no version** (at Step 2) `RESOURCE_NOT_FOUND`, `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404`; `412`; `428` |

#### API Endpoint

`POST /api/v1/payroll/runs/{id}/reject`: synchronous. **`If-Match` required.** Body `{ "reason": "…" }`.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `PRL_RUN_STATUS_INVALID` (409), `APR_SEGREGATION_OF_DUTIES` (422), `PRL_APPROVER_IS_VALIDATOR` (403), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-023-01 | Returned by the reviewer, resubmitted | A submitted run | Return as the reviewer; recompute; submit | `200` each | `BORRADOR`; a new round of two steps; `audit_event` `payroll_run.return` with the reason | api |
| TC-PRL-023-02 | No reason | A submitted run | Return without one | `400` | `VALIDATION_FAILED` | api |
| TC-PRL-023-03 | Returned by the approver | A reviewed run | Return as the approver; a reviewer returns a `VALIDADA` run | `200`; `403` | `BORRADOR`; the reviewer lacks `payroll.approve` for that status | api |
| TC-PRL-023-04 | An approved run | An `APROBADA` run | Return | `409` | `PRL_RUN_STATUS_INVALID`; it is voided instead | api |
| TC-PRL-023-05 | On screen | The accountant opens a submitted run | "Devolver" with a reason | "Borrador"; the preparer sees the reason on the draft and discards it | | e2e |

---
