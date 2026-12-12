### UC-PRL-023: Reject a run with a reason

**Goal:** Gerencia sends a run back to draft.

**Description:** Slice 20d. While `EN_APROBACION`, by a holder of `payroll.approve` (the same bars as UC-PRL-022), with a `reason`; the round closes rejected and the run returns to `BORRADOR`, to be recomputed or discarded.

| Field | Value |
|---|---|
| Primary Actor | Finance manager (`payroll.approve`) |
| Trigger | "Rechazar" |

**Preconditions:** Permission `payroll.approve`.

**Postconditions (Success):** The run `BORRADOR`; the round rejected with its reason; an `audit_event` `payroll_run.reject`.

**Rules:** BR-PRL-030, BR-APR-001

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/runs/{id}/reject` with `If-Match` and `{reason}` |
| 2 | System | Locks the period, then the run; the engine's rejection; updates the run |
| 3 | System | `200` with the run |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` |

**E2: No reason, not submitted, a barred person** (at Step 2) `VALIDATION_FAILED`, `PRL_RUN_STATUS_INVALID`, `APR_SEGREGATION_OF_DUTIES`, `PRL_APPROVER_IS_VALIDATOR`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400`, `409`, `403`, `403` |

#### API Endpoint

`POST /api/v1/payroll/runs/{id}/reject`: synchronous. **`If-Match` required.**

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `PRL_RUN_STATUS_INVALID` (409), `APR_SEGREGATION_OF_DUTIES` (422), `PRL_APPROVER_IS_VALIDATOR` (403), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-023-01 | Rejected, resubmitted | A submitted run | Reject; recompute; submit | `200` each | A new round | api |
| TC-PRL-023-02 | No reason | A submitted run | Reject without one | `400` | | api |

---
