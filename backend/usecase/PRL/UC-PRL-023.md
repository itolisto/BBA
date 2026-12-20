### UC-PRL-023: Return a run to draft with a reason

**Goal:** The reviewer or Gerencia sends a run back to its preparer.

**Description:** Slice 20d, revised by T-PRL P1 (R-39; built 2026-12-14; slice 20d rejected from `EN_APROBACION` by the approver only). With a `reason`, at the run's version: a holder of `payroll.review` from `EN_REVISION`, or a holder of `payroll.approve` from `VALIDADA`, with the bars of the step they take (UC-PRL-048 or UC-PRL-022). The round closes rejected through the engine, the run returns to `BORRADOR` (its reviewer stamp cleared), to be recomputed or discarded, and the return replaces V231's "reject" (audit `payroll_run.return`, formerly `.reject`). The endpoint's path stays `reject` (the contract is kept, the list names it as existing); the screen says "Devolver". An `APROBADA` run is returned only as the **T-PRL-RUN RUN-1** paragraph says; otherwise it is voided (UC-PRL-025).

**T-PRL-RUN RUN-1 (2026-12-19; V338:Q5; V338 L35859, L35911-35913).** A run may also be returned **from `APROBADA`**, by a holder of `payroll.approve` who is none of the run's makers (BR-PRL-053), its reviewer or its approver, with a reason, **only while** its first lot is `POR_PAGAR`, no held case is open or released and no earlier lot exists (a run with a paid lot, or a case sent, is voided or its payment is voided first: `PRL_CASES_OPEN`, `PRL_LOT_STATUS_INVALID`). The round of the run is already `APPROVED`, so the engine's rejection is not used: the return writes the reason and `from: APROBADA` into the audit event, drops the lot (`ANULADO`, its lines kept) and the snapshot stays; the run returns to `BORRADOR` with its reviewer, approver and round stamps cleared (`payroll_run_guard`, restated), and the next submission opens a new round and a new snapshot. **Nothing is posted and nothing reversed.** The marked-and-sent cases of the run make the return impossible (`PRL_CASES_OPEN`).

| Field | Value |
|---|---|
| Primary Actor | Accountant (`payroll.review`) or Finance manager (`payroll.approve`), by the run's status |
| Trigger | "Devolver" |

**Preconditions:** Permission `payroll.review` while `EN_REVISION`, `payroll.approve` while `VALIDADA`: the permission of the step the return replaces, the exception `PERMISSIONS.md` states for a rejection (the endpoint is open to any session and the service checks the code the run's status asks for, as UC-SUP-007 and UC-PUR-008).

**Postconditions (Success):** The run `BORRADOR`; the round rejected with its reason; an `audit_event` `payroll_run.return` carrying the reason and the status it came from.

**Rules:** BR-PRL-030, BR-APR-001, BR-APR-002, BR-PRL-051, BR-PRL-053, BR-PRL-057

**Implementation Status:** Built (T-PRL-RUN RUN-1, 2026-12-19; backend and web): the return from `APROBADA`; TC-PRL-023-06..11 (no live entry left, 11). Before RUN-1: Built (slice 20d, revised by T-PRL P1 on 2026-12-14): the path stays `/reject`, the permission is read by status (`payroll.review` from `EN_REVISION`, `payroll.approve` from `VALIDADA`), the audit event is `payroll_run.return` and `reviewed_by` and `reviewed_at` are cleared. `PayrollRunService.reject`; TC-PRL-023-01, TC-PRL-023-03, TC-PRL-023-04. Web built (T-PRL P1 stage 3, 2026-12-15): "Devolver" with a reason (a confirmation dialog), offered to `payroll.review` on an `EN_REVISION` run and to `payroll.approve` on a `VALIDADA` one; the draft shows the reason in a banner; TC-PRL-023-05. RUN-3 (2026-12-20): a return thaws the entries (`MonthlyEntryService.thaw`); TC-PRL-023-12.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/runs/{id}/reject` with `If-Match` and `{reason}` |
| 2 | System | Locks the period, then the run; reads its status and takes the permission and the engine step it asks for (`VALIDATE` or `APPROVE`; from `APROBADA` the permission `payroll.approve` and payroll's own bars, RUN-1) |
| 3 | System | The engine's rejection at that step (the bars of the step); from `APROBADA`, checks the makers' bar, that the first lot is unpaid and no case exists, and drops the lot; updates the run |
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

**E6: A maker returns an approved run** (at Step 3) `PRL_MAKER_NOT_INDEPENDENT` (BR-PRL-053)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | From `APROBADA`, a maker of the run (or its reviewer, approver): `422`, `params.role` `RETURNER`, `params.source` |

**E7: A lot paid, a case open** (at Step 3) `PRL_CASES_OPEN`, `PRL_LOT_STATUS_INVALID` (BR-PRL-030, BR-PRL-052)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | From `APROBADA`, a held case of the run is open or released: `409` `PRL_CASES_OPEN`, `params.cases`; the first lot is paid or a second lot exists: `409` `PRL_LOT_STATUS_INVALID`, `params.status` |

**A-entries: A return thaws the entries** (at Step 4): the entries of the run (`EN_PLANILLA`, or `INTEGRADA` for a run returned from `APROBADA`) become `BORRADOR` again with no run, to be edited and read by the next preparation; the returned run is stale against them only if they change.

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
| TC-PRL-023-06 | Returned from `APROBADA` | An approved run, its lot unpaid, no case | Return with a reason, as a fourth person with `payroll.approve` | `200` | `BORRADOR`; the lot `ANULADO`; no journal entry; the audit event `payroll_run.return` with `from` `APROBADA` and the reason; the run can be recomputed and submitted again, making a new lot at its approval | api |
| TC-PRL-023-07 | The bars | A maker (a pay change's proposer, the preparer), the reviewer, the approver | Return each | `422` four times | `PRL_MAKER_NOT_INDEPENDENT` with `params.role` `RETURNER` and `params.source`; the run `APROBADA` | api |
| TC-PRL-023-08 | Not once a case or a payment exists | A run with a case sent to the accountant; a run whose lot was paid | Return each | `409`, `409` | `PRL_CASES_OPEN`; `PRL_LOT_STATUS_INVALID`; nothing changed | api |
| TC-PRL-023-09 | The database refuses | The owner role: `APROBADA` to `BORRADOR` with a live lot, with an entry, or leaving the round's people | Write each | Refused with the guard's own text | `payroll_run_guard` | api |
| TC-PRL-023-10 | Returned an approved run, on screen | Gerencia opens an approved run | "Devolver" with a reason | The draft shows the reason; no lot is listed | | e2e |
| TC-PRL-023-11 | A return leaves no live entry | An approved run with its lot unpaid | Return it (the period's validator (`validated_by`), the reviewer and the approver are barred first: `403` `PRL_APPROVER_IS_VALIDATOR`; `422` `APR_SEGREGATION_OF_DUTIES` with `role` `VALIDATOR`, `SUBMITTER`) | `200` | The lot `ANULADO`; no `POSTED` entry of the run, its lots or its payments; a paid zero lot is refused (`409` `PRL_LOT_STATUS_INVALID`, and the run's void `PRL_RUN_PAID`) and its PL stays live (TC-PRL-022-23) | api |
| TC-PRL-023-12 | A return thaws the entries | A submitted run with an entry; an approved run with an entry | Return each | `200`; the entry `BORRADOR` with no run | A save over it succeeds | api |
| TC-PRL-023-13 | A return thaws the entries and the recomputed run pays them once | A submitted run with an entry | A reviewer returns it; the entry is saved again with another bonus; submit; recompute; approve | The entry `BORRADOR`; `409` `PRL_RUN_ENTRIES_CHANGED`; `200`; the entry `INTEGRADA` | The line holds the new bonus once (25 000) and the live runs' total is 25 000 | api |

---
