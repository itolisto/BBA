### UC-PRL-020: Recompute a draft run

**Goal:** Human resources compute a draft run again after a correction (a reopened and revalidated period, a salary, a rejected approval).

**Description:** Slice 20d. At the run's version, while `BORRADOR`, by the run's own preparer (a holder of `payroll.prepare` who is not the period's validator; another holder is refused `AUTH_FORBIDDEN`, so no one rewrites a draft he will later approve, BR-PRL-030); the period must be `VALIDADO` again. The lines are replaced as UC-PRL-017 computes them; the number stays.

| Field | Value |
|---|---|
| Primary Actor | Human resources (`payroll.prepare`) |
| Trigger | "Recalcular" on a draft run |

**Preconditions:** Permission `payroll.prepare`.

**Postconditions (Success):** The run's lines replaced, one version up; an `audit_event` `payroll_run.recompute` with the totals before and after.

**Rules:** BR-PRL-030

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/runs/{id}/recompute` with `If-Match` |
| 2 | System | Locks the period, then the run; checks; computes as UC-PRL-017; replaces the lines |
| 3 | System | `200` with the run |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` |

**E2: Not a draft, not validated, the validator, a parameter missing** (at Step 2) `PRL_RUN_STATUS_INVALID`, `PRL_NOVELTIES_NOT_VALIDATED`, `PRL_PREPARER_IS_VALIDATOR`, `PRL_LEGAL_PARAMETER_MISSING` (BR-PRL-030)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409`, `409`, `403`, `422` |

**E3: Not found, stale** (at Step 2) `RESOURCE_NOT_FOUND`, `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404`; `412`; `428` |

#### API Endpoint

`POST /api/v1/payroll/runs/{id}/recompute`: synchronous, no body. **`If-Match` required.**

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `PRL_RUN_STATUS_INVALID` (409), `PRL_NOVELTIES_NOT_VALIDATED` (409), `PRL_PREPARER_IS_VALIDATOR` (403), `PRL_LEGAL_PARAMETER_MISSING` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-020-01 | Recomputed after a correction | A draft run; the period reopened, corrected and validated | Recompute | `200` | The new figures; the same number | api |
| TC-PRL-020-02 | Refused | An approved run; a reopened period's draft | Recompute each | `409` twice | | api |

---
