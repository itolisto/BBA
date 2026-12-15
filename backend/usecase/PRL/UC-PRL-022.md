### UC-PRL-022: Approve a reviewed run (Gerencia's final step)

**Goal:** Gerencia gives the final approval to a run the accountant reviewed.

**Description:** Slice 20d, revised by T-PRL P1 (R-39; built 2026-12-14; slice 20d approved a submitted run in one step and posted its entry). At the run's version, while `VALIDADA`, by a holder of `payroll.approve` who is none of the round's submitter, editors or validator (the engine, BR-APR-002) and not the period's validator (the subject's bar, `PRL_APPROVER_IS_VALIDATOR`, BR-PRL-030). In one transaction: the period locked, the run locked, the engine's `APPROVE` step (which closes the round `APPROVED`), the run `APROBADA` with `approved_by` and `approved_at`. **The approval no longer posts:** the entry PL and its checks moved to the close (UC-PRL-049); slice 20f's store deductions, which moved there with it, were removed by V270 slice A3.

| Field | Value |
|---|---|
| Primary Actor | Finance manager (`payroll.approve`) |
| Trigger | "Autorizar" on a reviewed run |

**Preconditions:** Permission `payroll.approve`.

**Postconditions (Success):** The run `APROBADA`, the round closed `APPROVED`; no entry; an `audit_event` `payroll_run.approve`.

**Rules:** BR-PRL-030, BR-APR-001, BR-APR-002

**Implementation Status:** Built (slice 20d, revised by T-PRL P1 on 2026-12-14): approves a `VALIDADA` run to `APROBADA`, posts nothing; the posting is UC-PRL-049's. `PayrollRunService.approve`; TC-PRL-022-02, TC-PRL-022-04, TC-PRL-049-01. Web built (T-PRL P1 stage 3, 2026-12-15): "Autorizar" on a `VALIDADA` run for `payroll.approve`; the run reads "Autorizada" (the status `APROBADA`) with its entry still a preview; TC-PRL-022-03.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/runs/{id}/approve` with `If-Match` |
| 2 | System | Locks the period, then the run; checks it `VALIDADA` |
| 3 | System | Refuses the period's validator; the engine's `APPROVE` step refuses the preparer, the editors and the reviewer |
| 4 | System | Updates the run; writes the audit event |
| 5 | System | `200` with the run |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` |

**E2: Not reviewed** (at Step 2) `PRL_RUN_STATUS_INVALID` (BR-PRL-030)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The run is not `VALIDADA` (still `EN_REVISION`, or approved already): `409`, `params.status` |

**E3: The preparer, an editor or the reviewer approves** (at Step 3) `APR_SEGREGATION_OF_DUTIES` (BR-APR-001, BR-APR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422`, `params.step` `APPROVE`, `params.role` `SUBMITTER`, `EDITOR` or `VALIDATOR` |

**E4: The period's validator approves** (at Step 3) `PRL_APPROVER_IS_VALIDATOR` (BR-PRL-030)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` |

**E5: Not found, stale, no version** (at Step 2) `RESOURCE_NOT_FOUND`, `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404`; `412`; `428` |

The entry's errors of slice 20d (`PRL_SYSTEM_ACCOUNT_MISSING`, `PRL_ENTRY_TOO_LARGE`) are now UC-PRL-049's (E5, E6); `PRL_DEDUCTION_CHANGED` (slice 20f's E6) is retired with the store deduction (V270 slice A3, never reused).

#### API Endpoint

`POST /api/v1/payroll/runs/{id}/approve`: synchronous, no body. **`If-Match` required.**

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `PRL_RUN_STATUS_INVALID` (409), `APR_SEGREGATION_OF_DUTIES` (422), `PRL_APPROVER_IS_VALIDATOR` (403), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-022-01 | Approved, not posted | A reviewed run; a fourth person | Approve | `200` | `APROBADA`; `approvedBy` set; no journal entry; the round `APPROVED` | api |
| TC-PRL-022-02 | The bars | The preparer; the period's validator; the reviewer | Approve each | `422`, `403`, `422` | `APR_SEGREGATION_OF_DUTIES` with `role` `SUBMITTER`, `VALIDATOR`; `PRL_APPROVER_IS_VALIDATOR`; the run stays `VALIDADA` | api |
| TC-PRL-022-03 | On screen | Gerencia | "Autorizar" on a reviewed run | "Autorizada"; "Cerrar y contabilizar" for the accountant | | e2e |
| TC-PRL-022-04 | The database refuses | The owner role breaks each guard: a status not allowed, a stamp copied wrongly, `APROBADA` with a round not `APPROVED`, `VALIDADA` with no `VALIDATE` step, a voider who prepared the run | Write each | Refused, with the guard's own text | `payroll_run_guard` | api |
| TC-PRL-022-05 | Not reviewed | A run `EN_REVISION` | Approve | `409` `PRL_RUN_STATUS_INVALID` | `params.status` `EN_REVISION` | api |

---
