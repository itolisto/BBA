### UC-PRL-076: Take a hold back before the approval

**Goal:** Gerencia withdraws a mark it made, while the run is still under review.

**Description:** T-PRL-RUN RUN-1 (2026-12-19; V338:Q5, V338:Q6; V338 L35707-35790). At the case's version, while the case is `MARCADA` and its run `VALIDADA`, by the holder of `payroll.approve` who marked it or any other who may approve the run. The case is taken out of the live set, not deleted: its `removed_by` and `removed_at` are set, so the marker and the note stay for the audit, and the employee goes into the lot at the approval. After the approval (the case `CONTABILIDAD` or later) a case cannot be taken back: the way is the accountant's answer and the release (UC-PRL-077, UC-PRL-078).

| Field | Value |
|---|---|
| Primary Actor | Finance manager (`payroll.approve`) |
| Trigger | "Quitar la retención" |

**Preconditions:** Permission `payroll.approve`.

**Postconditions (Success):** The case no longer live (`removed_by`, `removed_at`); an `audit_event` `payroll_held_case.unmark`.

**Rules:** BR-PRL-052

**Prototype:** V338 `PayrollGT` L35707-35790.

**Implementation Status:** Built (T-PRL-RUN RUN-1, 2026-12-19; backend and web).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/held-cases/{id}/remove` with `If-Match` |
| 2 | System | Locks the case's run (period, then run), then the case; checks the case `MARCADA` and the run `VALIDADA` |
| 3 | System | Checks the one taking it back may approve the run (UC-PRL-075 E3) |
| 4 | System | Marks the case removed; moves the run's version; writes the audit event |
| 5 | System | `200` with the case |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.approve` |

**E2: Not marked any more** (at Step 2) `PRL_CASE_STATUS_INVALID`, `PRL_RUN_STATUS_INVALID` (BR-PRL-052)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The case is no longer `MARCADA` (sent, answered, released or already removed): `409` `PRL_CASE_STATUS_INVALID`, `params.stage`; the run is not `VALIDADA`: `409` `PRL_RUN_STATUS_INVALID` |
**E3: Not found, stale, no version** (at Step 2) `RESOURCE_NOT_FOUND`, `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404` (another company's id included, ADR-0004); `412` with `params.current`; `428`, as `API_CONVENTIONS.md`, section 8 |

#### API Endpoint

`POST /api/v1/payroll/held-cases/{id}/remove`: synchronous, no body. **`If-Match` required** (the case's version); `Idempotency-Key` not required.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `PRL_CASE_STATUS_INVALID` (409), `PRL_RUN_STATUS_INVALID` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-076-01 | A mark taken back, then approved | A `VALIDADA` run with a marked employee | Remove the case; approve the run | `200`; `200` | The employee is on the first lot; `payroll_held_case.unmark` audited; the case is not live | api |
| TC-PRL-076-02 | Too late | A case sent to the accountant by the approval | Remove it | `409` | `PRL_CASE_STATUS_INVALID` with `params.stage` `CONTABILIDAD`; nothing changed | api |
| TC-PRL-076-03 | Bars, stale version, another company | The preparer; a stale `If-Match`; a case of company B | Remove each | `422`, `412`, `404` | `APR_SEGREGATION_OF_DUTIES`; `VERSION_CONFLICT`; `RESOURCE_NOT_FOUND` | api |

---
