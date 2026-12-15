### UC-PRL-021: Submit a run for review and approval

**Goal:** Human resources send a draft run to the accountant's review and then to Gerencia.

**Description:** Slice 20d, revised by T-PRL P1 (R-39; built 2026-12-14). At the run's version, while `BORRADOR`; opens a `PAYROLL` round of two steps (`SUBMIT` by the preparer, `VALIDATE` by a holder of `payroll.review`, `APPROVE` by a holder of `payroll.approve`; BR-APR-001, ADR-0017's `PAYROLL` {1, 2} amendment) and notes the preparer and the period's validator as the round's editors (`recordEdit`), so the engine bars both from the two steps; the run turns `EN_REVISION`. Every run kind takes the flow (`ORDINARIA`, `COMPLEMENTARIA`, `AGUINALDO`, `BONO14`; P2's `ANTICIPO` is paid from `APROBADA`). A run returned (UC-PRL-023) is recomputed and submitted again on a new round.

**T-PRL P3 (N-37, N-40; designed 2026-12-14, not built).** A run is not submitted while an employee of it has a pay change `PENDIENTE` that takes effect on or before the period's end (UC-PRL-051, BR-PRL-042) or a staff document `PENDIENTE` whose span overlaps the period (UC-PRL-056, BR-PRL-047): the run would pay the previous value and the reviewer would read a figure that the approval is about to change. The check is made under the period's and the run's locks, reads the run's own employees, and answers `PRL_CHANGES_PENDING` naming them (at most 100, as the other lists of employees); nothing is written and the run stays `BORRADOR`. A change dated after the period's end does not block it, and a decided one never does. The way out is to approve or reject the change or the document (UC-PRL-053, UC-PRL-054, UC-PRL-058, UC-PRL-059); a document stuck on a `VALIDADO` period is rejected or the period reopened (UC-PRL-058, E5). The run's page shows the pending ones (UC-PRL-019). A document of a kind that is only a record (`CONTRATO`, `PERMISO_CON_GOCE`) blocks the same way, taken provisionally so that every pending paper is decided before review.

| Field | Value |
|---|---|
| Primary Actor | Human resources (`payroll.prepare`) |
| Trigger | "Enviar a aprobación" |

**Preconditions:** Permission `payroll.prepare`.

**Postconditions (Success):** The run `EN_REVISION` with its round of two steps; an `audit_event` `payroll_run.submit`.

**Rules:** BR-PRL-030, BR-APR-001, BR-PRL-031, BR-JRN-001, BR-PRL-042, BR-PRL-047

**Implementation Status:** Revised, backend built 2026-12-15 (T-PRL P3 code stage; web built 2026-12-15, T-PRL P3 web stage: the submit confirmation names the files in `PRL_CHANGES_PENDING`; e2e TC-PRL-021-05 in `payroll.runs.spec.ts`; `PayrollRunService.submit` answers `PRL_CHANGES_PENDING`; TC-PRL-021-03, TC-PRL-021-04 in `PayrollConceptsRunApiTest`). As built before it: Built (slice 20d, revised by T-PRL P1 on 2026-12-14): the round has two steps and the run turns `EN_REVISION`. `PayrollRunService.submit`; TC-PRL-021-01, TC-PRL-017-03. Web built (T-PRL P1 stage 3, 2026-12-15): "Enviar a revisión" for the preparer of a draft; the run shows "En revisión".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/runs/{id}/submit` with `If-Match` |
| 2 | System | Locks the period, then the run; refuses a run whose employees have a pending change or document (P3); opens the round of two steps; notes the editors; updates the status |
| 3 | System | `200` with the run |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` |

**E2: Not a draft** (at Step 2) `PRL_RUN_STATUS_INVALID` (BR-PRL-030)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409`, `params.status` |

**E3: Not found, stale** (at Step 2) `RESOURCE_NOT_FOUND`, `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404`; `412`; `428` |

**E4: Too many lines** (at Step 2) `PRL_ENTRY_TOO_LARGE` (BR-PRL-031, BR-JRN-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The entry PL would hold more than 500 lines (UC-PRL-049 E6): `422`, `params.lines`, `params.maximum`; the run stays `BORRADOR` |

**E5: A change or a document is pending** (at Step 2) `PRL_CHANGES_PENDING` (BR-PRL-042, BR-PRL-047)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An employee of the run has a `PENDIENTE` pay change effective on or before the period's end, or a `PENDIENTE` staff document overlapping the period: `409`, `params.employees` (their codes); the run stays `BORRADOR` (T-PRL P3) |

#### API Endpoint

`POST /api/v1/payroll/runs/{id}/submit`: synchronous, no body. **`If-Match` required.**

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `PRL_RUN_STATUS_INVALID` (409), `PRL_ENTRY_TOO_LARGE` (422), `PRL_CHANGES_PENDING` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-021-01 | Submitted | A draft run | Submit | `200` | `EN_REVISION`; a round `OPEN` of two steps holding the `SUBMIT` step; the preparer and the period's validator noted as editors | api |
| TC-PRL-021-02 | Twice | A submitted run | Submit | `409` | | api |
| TC-PRL-021-03 | A pending change refuses the submission (T-PRL P3) | A draft run; one employee with a commission `PENDIENTE` from the period's month, one with a raise `PENDIENTE` dated after the period's end | Submit; approve the commission; submit again | `409`, then `200` | `PRL_CHANGES_PENDING` with `params.employees` naming the first employee only; the run `BORRADOR` and no round opened after the first; `EN_REVISION` after the second | api |
| TC-PRL-021-04 | A pending document refuses it (T-PRL P3) | A draft run; a suspension `PENDIENTE` overlapping the period for one employee; a contract `PENDIENTE` dated in another month | Submit; reject the suspension; submit again | `409`, then `200` | `PRL_CHANGES_PENDING` with that employee's code; the contract of another month does not block; a document stuck on a `VALIDADO` period is cleared by its rejection | api |
| TC-PRL-021-05 | On screen (T-PRL P3) | Human resources; a draft run and a file with a pending change | "Enviar a revisión" | The dialog names the file; after the change is decided the run is sent | | e2e |

---
