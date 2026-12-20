### UC-PRL-082: Confirm the advance's load

**Goal:** The operator seals the load of the advance (its rules, salaries and ceilings) before it is submitted, and the seal breaks if any of it moves.

**Description:** T-PRL-RUN RUN-2 (2026-12-19; V338 L35016-35036). At the run's version, while an `ANTICIPO` run is `BORRADOR`, by a holder of `payroll.prepare`: the system computes the cut now, checks the lines the run holds are those it computes (a salary or an approved document moved since the draft was prepared: the draft is stale, `PRL_ADVANCE_LOAD_UNCONFIRMED` with `params.stale`, and is recomputed first), checks no file is over its ceiling and stores who confirmed, when, and the **stamp**, a SHA-256 of the general rate and each file's rule, salary, amount, ceilings and dimensions (BR-PRL-054). The submission needs the load confirmed by the person who submits and the stamp still current (UC-PRL-021 E7); the approval checks it again (UC-PRL-022 E10). A change of the cut (UC-PRL-081), a recomputation or a return clears it.

| Field | Value |
|---|---|
| Primary Actor | The operator (`payroll.prepare`) |
| Trigger | "Confirmar carga" |

**Preconditions:** Permission `payroll.prepare`; an `ANTICIPO` run in `BORRADOR`.

**Postconditions (Success):** `load_confirmed_by`, `load_confirmed_at` and `load_stamp` stored; an `audit_event` `payroll_run.load_confirm`.

**Rules:** BR-PRL-054

**Prototype:** V338 `PayrollGT` L35016-35036.

**Implementation Status:** Built (T-PRL-RUN RUN-2, 2026-12-19, backend and web): `PayrollAdvanceService.confirmLoad`; TC-PRL-082-01.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/runs/{id}/load-confirmation` with `If-Match` |
| 2 | System | Locks the period, then the run; checks an `ANTICIPO` `BORRADOR` and the version |
| 3 | System | Computes the cut; checks the stored lines are current and no file is over its ceiling |
| 4 | System | Stores the confirmation and the stamp; writes the audit event |
| 5 | System | `200` with the run |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` |

**E2: Not a draft advance, not found, stale version** (at Step 2) `PRL_RUN_STATUS_INVALID`, `RESOURCE_NOT_FOUND`, `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409`, `404`, `412`, `428` |

**E3: The draft is stale** (at Step 3) `PRL_ADVANCE_LOAD_UNCONFIRMED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The lines the run holds are not those the cut computes now: `409`, `params.stale` true; nothing written. The preparer recomputes and confirms again |

**E4: An amount over what is earned** (at Step 3) `PRL_ADVANCE_OVER_CEILING`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422`, `params.employees`; nothing written |

#### API Endpoint

`POST /api/v1/payroll/runs/{id}/load-confirmation`: synchronous. **`If-Match` required.** Permission `payroll.prepare`.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `PRL_RUN_STATUS_INVALID` (409), `PRL_ADVANCE_LOAD_UNCONFIRMED` (409), `PRL_ADVANCE_OVER_CEILING` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-082-01 | The seal | A draft advance | Submit with no seal; another operator seals and the preparer submits; the preparer changes the rate; seals; a cost centre of a file moves (V338 HR-2: a salary moved is the personnel roster's, TC-PRL-021-17); recomputes and seals; submits; seals a submitted run | `409`, `409`, `200`, `409`, `200`, `200`, `409` | `PRL_ADVANCE_LOAD_UNCONFIRMED` each time until the preparer's own current seal; the change of the cut clears the seal; `PRL_RUN_STATUS_INVALID` past the draft | api |

---
