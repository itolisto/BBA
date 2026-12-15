### UC-PRL-021: Submit a run for review and approval

**Goal:** Human resources send a draft run to the accountant's review and then to Gerencia.

**Description:** Slice 20d, revised by T-PRL P1 (R-39; built 2026-12-14). At the run's version, while `BORRADOR`; opens a `PAYROLL` round of two steps (`SUBMIT` by the preparer, `VALIDATE` by a holder of `payroll.review`, `APPROVE` by a holder of `payroll.approve`; BR-APR-001, ADR-0017's `PAYROLL` {1, 2} amendment) and notes the preparer and the period's validator as the round's editors (`recordEdit`), so the engine bars both from the two steps; the run turns `EN_REVISION`. Every run kind takes the flow (`ORDINARIA`, `COMPLEMENTARIA`, `AGUINALDO`, `BONO14`; P2's `ANTICIPO` is paid from `APROBADA`). A run returned (UC-PRL-023) is recomputed and submitted again on a new round.

| Field | Value |
|---|---|
| Primary Actor | Human resources (`payroll.prepare`) |
| Trigger | "Enviar a aprobación" |

**Preconditions:** Permission `payroll.prepare`.

**Postconditions (Success):** The run `EN_REVISION` with its round of two steps; an `audit_event` `payroll_run.submit`.

**Rules:** BR-PRL-030, BR-APR-001, BR-PRL-031, BR-JRN-001

**Implementation Status:** Built (slice 20d, revised by T-PRL P1 on 2026-12-14): the round has two steps and the run turns `EN_REVISION`. `PayrollRunService.submit`; TC-PRL-021-01, TC-PRL-017-03. Web built (T-PRL P1 stage 3, 2026-12-15): "Enviar a revisión" for the preparer of a draft; the run shows "En revisión".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/runs/{id}/submit` with `If-Match` |
| 2 | System | Locks the period, then the run; opens the round of two steps; notes the editors; updates the status |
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

#### API Endpoint

`POST /api/v1/payroll/runs/{id}/submit`: synchronous, no body. **`If-Match` required.**

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `PRL_RUN_STATUS_INVALID` (409), `PRL_ENTRY_TOO_LARGE` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-021-01 | Submitted | A draft run | Submit | `200` | `EN_REVISION`; a round `OPEN` of two steps holding the `SUBMIT` step; the preparer and the period's validator noted as editors | api |
| TC-PRL-021-02 | Twice | A submitted run | Submit | `409` | | api |

---
