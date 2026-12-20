### UC-PRL-075: Hold an employee out of a run under review (Gerencia's note)

**Goal:** Gerencia, before approving, marks an employee whose pay it doubts, with a note: the employee is left out of the lot and goes to the accountant.

**Description:** T-PRL-RUN RUN-1 (2026-12-19; V338:Q5, V338:Q6; V338 L35707-35790, P2-10, C-L2). At the run's version, while the run is `VALIDADA`, a holder of `payroll.approve` who may approve it (none of the run's preparer, editors, reviewer or the period's validator: the approval's own bars, UC-PRL-022 E3, E4) marks one employee of the run with a `note` of 3 to 400 characters. One live case per run and employee. The case is `MARCADA` and stays so until the approval (UC-PRL-022) sends every mark to the accountant; Gerencia may take a mark back before then (UC-PRL-076). A run's lines, figures and recipients are not changed by a mark. In one transaction: the period `FOR SHARE`, the run `FOR NO KEY UPDATE`, the case inserted, the run's version moved (so a concurrent approval reads the marks).

| Field | Value |
|---|---|
| Primary Actor | Finance manager (`payroll.approve`) |
| Trigger | "Retener a esta persona" on a reviewed run |

**Preconditions:** Permission `payroll.approve`; the run `VALIDADA`.

**Postconditions (Success):** A `payroll_held_case` `MARCADA` with the note and `marked_by`; an `audit_event` `payroll_held_case.mark`.

**Rules:** BR-PRL-052, BR-PRL-053, BR-APR-002

**Prototype:** V338 `PayrollGT` L35707-35790 (the hold and its note; "no" is not a note).

**Implementation Status:** Built (T-PRL-RUN RUN-1, 2026-12-19; backend and web).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/runs/{id}/held-cases` with `If-Match` and `{employeeId, note}` |
| 2 | System | Locks the period, then the run; checks it `VALIDADA` and the version |
| 3 | System | Checks the marker may approve it (not the preparer, an editor, the reviewer or the period's validator) |
| 4 | System | Checks the employee is on the run and has no live case; checks the note (3 to 400 characters, not only a refusal such as "no") |
| 5 | System | Inserts the case `MARCADA`; moves the run's version; writes the audit event |
| 6 | System | `201` with the case, `Location` its URL |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.approve` |

**E2: The run is not under review** (at Step 2) `PRL_RUN_STATUS_INVALID` (BR-PRL-052)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The run is not `VALIDADA`: `409`, `params.status` |

**E3: The marker may not approve** (at Step 3) `APR_SEGREGATION_OF_DUTIES`, `PRL_APPROVER_IS_VALIDATOR` (BR-APR-002, BR-PRL-053)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The preparer, an editor or the reviewer marks: `422`, `params.step` `APPROVE`, `params.role`; the period's validator: `403` `PRL_APPROVER_IS_VALIDATOR` |

**E4: The employee is not on the run, or is already marked; a bad note** (at Step 4) `VALIDATION_FAILED`, `PRL_CASE_STATUS_INVALID` (BR-PRL-052)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `employeeId` not among the run's employees (`REFERENCE_NOT_FOUND`), a note of fewer than 3 or more than 400 characters (`TOO_SHORT`, `TOO_LONG`), a note of only "no" (`INVALID_FORMAT`): `400`; the employee already has a live case: `409` `PRL_CASE_STATUS_INVALID`, `params.stage` |
**E5: Not found, stale, no version** (at Step 2) `RESOURCE_NOT_FOUND`, `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404` (another company's id included, ADR-0004); `412` with `params.current`; `428`, as `API_CONVENTIONS.md`, section 8 |

#### API Endpoint

`POST /api/v1/payroll/runs/{id}/held-cases`: synchronous. **`If-Match` required (the run's version); `Idempotency-Key` not required** (a repeat finds the live case and answers E4).

```json
{ "employeeId": "0193…", "note": "El sueldo del mes no coincide con el contrato; confirmar con RR.HH." }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `PRL_RUN_STATUS_INVALID` (409), `PRL_CASE_STATUS_INVALID` (409), `APR_SEGREGATION_OF_DUTIES` (422), `PRL_APPROVER_IS_VALIDATOR` (403), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-075-01 | A hold | A `VALIDADA` run; a fourth person with `payroll.approve` | Mark an employee with a note | `201` | The case `MARCADA` with `markedBy`, the note; the run's lines, net and recipients unchanged; one `audit_event` `payroll_held_case.mark` | api |
| TC-PRL-075-02 | The marker's bars | The preparer, an editor, the reviewer, the period's validator | Mark as each | `422` three times, `403` | `APR_SEGREGATION_OF_DUTIES` with `params.role`; `PRL_APPROVER_IS_VALIDATOR`; no case | api |
| TC-PRL-075-03 | Wrong status; a second mark; bad bodies | A run `EN_REVISION`; a `VALIDADA` run with a live case; notes of 2 and 401 characters and "no"; an employee not on the run | Mark each | `409`, `409`, `400` three times, `400` | `PRL_RUN_STATUS_INVALID`; `PRL_CASE_STATUS_INVALID`; `TOO_SHORT`, `TOO_LONG`, `INVALID_FORMAT`; `REFERENCE_NOT_FOUND` | api |
| TC-PRL-075-04 | Stale version, no permission, another company | A stale `If-Match`; no version; a holder of `payroll.review` only; a run of company B | Mark each | `412`, `428`, `403`, `404` | `VERSION_CONFLICT` with `params.current`; `VERSION_REQUIRED`; `params.permission` `payroll.approve` | api |
| TC-PRL-075-05 | On screen | Gerencia opens a reviewed run | "Retener a esta persona" with a note | The employee shows "Retenido" and the case is listed in the run's cases tab | | e2e |

---
