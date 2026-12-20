### UC-PRL-083: Recall a submitted advance to edit it

**Goal:** The preparer takes back an advance already sent to the review, to correct its cut, before anyone has approved it.

**Description:** T-PRL-RUN RUN-2 (2026-12-19; V338 L35072-35092, RECONCILE section 2). At the run's version, while an `ANTICIPO` run is `EN_REVISION` or `VALIDADA`, **only by its preparer** (another holder of `payroll.prepare` answers `PRL_RECALL_NOT_PREPARER`). In one transaction, in this order: the period and the run are locked; the engine withdraws the run's round (a `PAYROLL` round is withdrawable by its submitter since RUN-2, `Approvals.withdraw`); the run returns to `BORRADOR` with its review and its load's confirmation cleared (it keeps its cut and its rules); the marks of held cases not yet sent are taken back (BR-PRL-052, as a return does); a revision is appended to `payroll_run_revision` (tied to the withdrawn round) with the cut, the rules and the lines as they stood, the reviewer and the recaller. An approved advance is not recalled (it has a lot; it is voided or returned instead). The database enforces it: it admits the withdrawal of a `PAYROLL` round only with the recall (`approval_round_withdrawn_check`) and only for an advance by its preparer.

| Field | Value |
|---|---|
| Primary Actor | Human resources (`payroll.prepare`), the run's preparer |
| Trigger | "Retirar para editar" |

**Preconditions:** Permission `payroll.prepare`; an `ANTICIPO` run `EN_REVISION` or `VALIDADA` prepared by the caller.

**Postconditions (Success):** The run `BORRADOR`; the round `WITHDRAWN`; a revision kept; an `audit_event` `payroll_run.recall`.

**Rules:** BR-PRL-054, BR-PRL-030

**Prototype:** V338 `PayrollGT` L35072-35092.

**Implementation Status:** Built (T-PRL-RUN RUN-2, 2026-12-19, backend and web): `PayrollAdvanceService.recall`; migration `V20261219060700__prl_advance_rules_v338` (`approval_step_guard`, `approval_round_withdrawn_check`); TC-PRL-083-01.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/runs/{id}/recall` with `If-Match` |
| 2 | System | Locks the period, then the run; checks an `ANTICIPO` `EN_REVISION` or `VALIDADA`, the version and that the caller is its preparer |
| 3 | System | Withdraws the round; returns the run to `BORRADOR`; clears the review and the load's confirmation |
| 4 | System | Appends the revision; writes the audit event |
| 5 | System | `200` with the run |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` |

**E2: Not a recallable advance, not found, stale version** (at Step 2) `PRL_RUN_STATUS_INVALID`, `RESOURCE_NOT_FOUND`, `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A draft, an approved or a run of another kind: `409`; `404`, `412`, `428` |

**E3: Not the preparer** (at Step 2) `PRL_RECALL_NOT_PREPARER` (BR-PRL-054)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422`; nothing written |

#### API Endpoint

`POST /api/v1/payroll/runs/{id}/recall`: synchronous. **`If-Match` required.** Permission `payroll.prepare`.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `PRL_RUN_STATUS_INVALID` (409), `PRL_RECALL_NOT_PREPARER` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-083-01 | Recall | A submitted advance | Another preparer; a stale version; the preparer; again; submit, review, recall; submit, review, approve, recall | `422`, `412`, `200`, `409`, `200`, `409` | `PRL_RECALL_NOT_PREPARER`; the round `WITHDRAWN`; the run `BORRADOR` with the seal cleared and `advance.revisions` 1, then 2; a draft and an approved advance are not recalled; the revision table refuses a delete and an update | api |
| TC-PRL-083-02 | The marks not yet sent | A reviewed advance with a case marked by Gerencia | Recall; omit the marked file; submit again | `200`, `200`, `200` | The mark is taken back with the recall (BR-PRL-052), as a return does | api |
| TC-PRL-083-04 | A recall clears the validation and the resubmitted round records its editors again | An advance with a pay change of its period by a maker, sent, then validated by the reviewer | Recall; submit again; the maker validates; the reviewer validates again; the same person approves | `200`, `200`, `422` `APR_SEGREGATION_OF_DUTIES` (`EDITOR`), `200`, `422` `APR_SEGREGATION_OF_DUTIES` (`VALIDATOR`) | The recall clears `reviewedBy` and withdraws the round; the second round has its own `EDIT` step for the maker, who stays barred | api |
| TC-PRL-083-05 | A movement's recorder stays a maker of the resubmitted round after a recall | An advance whose person has a Baja of the 15th recorded by another user, sent | Recall; submit again; the reviewer validates; the Baja's recorder approves; another approves | `200`, `200`, `200`, `422` `APR_SEGREGATION_OF_DUTIES` (`EDITOR`), `200` | The second round has its own `EDIT` step for the recorder (BR-PRL-053), who stays barred | api |
| TC-PRL-083-06 | The control's declarant and confirmer stay makers of the resubmitted round | An advance whose control was declared and confirmed by two users other than the preparer, sent | Recall; submit again; the reviewer validates; each of the two approves; another approves | `200`, `200`, `200`, `422` `APR_SEGREGATION_OF_DUTIES` (`EDITOR`) for each, `200` | Both are `EDIT` steps of each round (BR-PRL-053) | api |
| TC-PRL-083-03 | On screen | The preparer opens a submitted advance | "Retirar para editar" | The run reads "Borrador" and the cut is editable | | e2e |

---
