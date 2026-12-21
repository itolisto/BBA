### UC-PRL-048: Review a run (the accountant's validation step)

**Goal:** The accountant checks a submitted run whole and passes it to Gerencia, or sends it back (UC-PRL-023).

**Description:** T-PRL P1 (R-39, V270 L33729: RRHH sends, CONTADOR reviews). At the run's version, while `EN_REVISION`, by a holder of `payroll.review` who is neither the run's preparer nor an editor of its round (the engine's bar, BR-APR-002) nor the person who validated the period's novedades (the subject's bar, `PRL_APPROVER_IS_VALIDATOR`, BR-PRL-030). In one transaction: the period locked `FOR NO KEY UPDATE`, the run locked, the engine's `VALIDATE` step (`Approvals.validate`), the run `VALIDADA` with `reviewed_by` and `reviewed_at`. The review posts nothing and changes no figure: the run is the version the reviewer read (`If-Match`; V270's "visto" tick, L33725, is left out, the version stamp does its work).

**T-PRL-RUN RUN-1 (2026-12-19).** The makers of the run (BR-PRL-053) are noted as editors of its round at the submission (UC-PRL-021), so **the engine bars them from the review**: `APR_SEGREGATION_OF_DUTIES` with `params.role` `EDITOR`. Nothing else changes in the review.

**V338 HR-4 (designed 2026-12-20; BR-PRL-081).** The review also refuses a run whose **personnel annex changed** since the submission: `PayrollRunService.review` calls `annexes.requireUnchanged(id)` (one line) **right after `requireRoster`** and before the engine's `VALIDATE` step (E7). The annex is the one frozen at the run's latest submission (UC-PRL-126). Deciding a pay change or a file change as a holder of `payroll_change.approve` makes no one a maker, so a reviewer who decided one is not barred by it (TC-PRL-126-14).

**T-PRL-RUN RUN-5 (designed 2026-12-20, not built; BR-PRL-062).** The reviewer reads the report the operator checked (UC-PRL-093: the run's figures, each employee with their card, who the run leaves out, the four-dimension readout) before "Revisar"; **the run's version stays the `If-Match`** of the review and the review changes nothing else. The report's checked columns were set once by the submission (UC-PRL-092, UC-PRL-021). The card savers and the report's generator are makers of the run, so, with the preparer and the other makers, **the engine already bars them from this step** (`APR_SEGREGATION_OF_DUTIES`, `EDITOR`; TC-PRL-091-14).

| Field | Value |
|---|---|
| Primary Actor | Accountant (`payroll.review`, profile `CONTADOR`) |
| Trigger | "Revisar" on a run `EN_REVISION` |

**Preconditions:** Permission `payroll.review`.

**Postconditions (Success):** The run `VALIDADA`, `reviewed_by` and `reviewed_at` set, its round holding the `VALIDATE` step; an `audit_event` `payroll_run.review`.

**Entities:** `payroll_run` (`reviewed_by`, `reviewed_at`, the status) and the engine's `approval_step`; `payroll_run_guard` ties `VALIDADA` to a round that holds its `VALIDATE` step.

**Rules:** BR-PRL-062, BR-PRL-030, BR-APR-001, BR-APR-002, BR-APR-005, BR-PRL-053, BR-PRL-075, BR-PRL-076, BR-PRL-081

**Prototype:** V270's accountant review (L33725-33729): the reviewer's "visto" is the `If-Match` on the version read (parity notes of the T-PRL list).

**Implementation Status:** Built (T-PRL-RUN RUN-1, 2026-12-19; backend and web): the makers' bar; TC-PRL-048-08. Before RUN-1: Built (T-PRL P1, 2026-12-14). `PayrollRunController.review`, `PayrollRunService.review`; TC-PRL-048-01 to TC-PRL-048-06. Web built (T-PRL P1 stage 3, 2026-12-15): "Revisar" on an `EN_REVISION` run for `payroll.review` (a confirmation, the run is the version read), and the run waits in "Autorizaciones", tray "Por revisar"; TC-PRL-048-07.

**Implementation Status (V338 HR-2 stage 2a):** Built 2026-12-20 (backend): the gate at the review (E6), `PayrollRunService.requireRoster` and `PersonnelControl.requireConfirmed`; TC-PRL-048-09.

**Implementation Status (T-PRL-RUN RUN-5):** Not built (designed 2026-12-20): the reviewer reads the checked report; the cases are hosted under UC-PRL-091 (TC-PRL-091-14, the saver barred) and UC-PRL-093 (TC-PRL-093-08, on screen), as this use case is built.

**Implementation Status (V338 HR-4):** Built 2026-12-20 (backend, stage 1): E7, `PersonnelAnnexes.requireUnchanged` after `requireRoster`; TC-PRL-126-10, 126-12, 126-14 (the annex's cases are all under UC-PRL-126).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/runs/{id}/review` with `If-Match` |
| 2 | System | Locks the period, then the run; checks it `EN_REVISION`; for an `ORDINARIA` run or an `ANTICIPO` checks the personnel control is confirmed and the run's roster current (BR-PRL-076), then that the personnel annex is the one frozen at the submission (BR-PRL-081) |
| 3 | System | Refuses the period's validator; the engine's `VALIDATE` step refuses the preparer and the round's editors |
| 4 | System | Sets `VALIDADA`, `reviewed_by`, `reviewed_at`; writes the audit event |
| 5 | System | `200` with the run and its `ETag` |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.review` |

**E2: Not in review** (at Step 2) `PRL_RUN_STATUS_INVALID` (BR-PRL-030)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The run is not `EN_REVISION` (a second review included): `409`, `params.status` |

**E3: The preparer or an editor reviews** (at Step 3) `APR_SEGREGATION_OF_DUTIES` (BR-APR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422`, `params.step` `VALIDATE`, `params.role` `SUBMITTER` or `EDITOR` |

**E4: The period's validator reviews** (at Step 3) `PRL_APPROVER_IS_VALIDATOR` (BR-PRL-030)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`. The period's validator is barred from both steps of the round (ADR-0017, amendment 12 kept) |

**E6: The personnel control is not confirmed, or the run's roster moved** (at Step 2) `PRL_PERSONNEL_NOT_CONFIRMED` (BR-PRL-076)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Only for an `ORDINARIA` run or an `ANTICIPO` (BR-PRL-076; a benefit or a complementary run is outside the gate): the control of the run's period and frequency is not confirmed on the roster as it stands, or the roster the run was computed on is no longer the fortnight's. `409`, `params.reason` (`DECLARATION_MISSING`, `DECLARATION_STALE`, `HR_PENDING`, `NOT_CONFIRMED`, or `ROSTER_CHANGED`: the control's roster moved since its confirmation, or the run's stored fingerprint differs from the roster now, however many times HR declared and confirmed in between) and `params.kinds`; nothing written, the run stays `EN_REVISION`. The reviewer returns the run (UC-PRL-023); the preparer has HR confirm the control again, recomputes and submits again |

**E7: The personnel annex changed, or the run has none** (at Step 2, after the gate of E6) `PRL_ANNEX_CHANGED` (BR-PRL-081, BR-PRL-030)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Only for an `ORDINARIA` run or an `ANTICIPO` (a benefit or a complementary run has no annex and is never checked), after the personnel gate of E6 has passed: the annex is rebuilt from the control as it stands and its fingerprint compared with the one frozen at the run's latest submission (UC-PRL-126 states the composition: no status, no time). `409`, `params.reason` `CHANGED` (the fingerprints differ) with `params.employees` (the codes of the employees whose records or pay changes differ, at most 10, sorted; empty when only a declaration differs), nothing written, the run stays `EN_REVISION`. The way out is the return (UC-PRL-023), then, as the gate asks, the control confirmed again and the run recomputed, and a new submission, which freezes a new annex |
| 2 | System | A run past its draft with **no annex row** (submitted before this slice; no migration writes one) is refused the same way, `params.reason` `NO_ANNEX`: nothing frozen vouches for it. The way out is the return and a new submission (TC-PRL-126-12, as TC-PRL-022-69 for the roster); the return never reads the annex |
| 3 | System | **A held case never meets this check**: a case is marked while the run is `VALIDADA` (UC-PRL-075) and is answered and released only once it is `APROBADA` (UC-PRL-077, 078), after this step, so a `RETIRAR_ALTA` withdraws its movement after the last comparison; the frozen annex is not rewritten (TC-PRL-126-13) |

**E5: Not found, stale, no version** (at Step 2) `RESOURCE_NOT_FOUND`, `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404` (another company's run included); `412` with `params.current`; `428` |

#### API Endpoint

`POST /api/v1/payroll/runs/{id}/review`: synchronous, no body. **`If-Match` required.** `Idempotency-Key` not used (the version guards a second call: it finds the run `VALIDADA` and answers E2).

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `PRL_RUN_STATUS_INVALID` (409), `APR_SEGREGATION_OF_DUTIES` (422), `PRL_APPROVER_IS_VALIDATOR` (403), `PRL_PERSONNEL_NOT_CONFIRMED` (409), `PRL_ANNEX_CHANGED` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-048-01 | Reviewed | A submitted run; a holder of `payroll.review` who is a third person | Review | `200` | `VALIDADA`; `reviewedBy` and `reviewedAt` set; the round holds its `VALIDATE` step; one `audit_event` `payroll_run.review`; no entry posted | api |
| TC-PRL-048-02 | The bars | The preparer (also a holder); the period's validator (also a holder) | Review each | `422` `APR_SEGREGATION_OF_DUTIES`; `403` `PRL_APPROVER_IS_VALIDATOR` | The run stays `EN_REVISION` | api |
| TC-PRL-048-03 | Wrong status, stale, no version | A draft run; a reviewed run; a submitted run at an old version; no `If-Match` | Review each | `409`, `409`, `412`, `428` | `PRL_RUN_STATUS_INVALID` with `params.status`; `VERSION_CONFLICT` | api |
| TC-PRL-048-04 | No permission | A holder of `payroll.approve` only | Review | `403` | `params.permission` `payroll.review` | api |
| TC-PRL-048-05 | Another tenant's run | A run of company B | Company A reviews it | `404` | | api |
| TC-PRL-048-06 | The database refuses | The owner role writes `VALIDADA` on a run whose round has no `VALIDATE` step, and `EN_REVISION` with no `OPEN` round | Write each | Refused with the guard's own text | `payroll_run_guard` | api |
| TC-PRL-048-07 | On screen | The accountant opens a submitted run | "Revisar" | The run `VALIDADA`; "Autorizar" appears for the approver | | e2e |
| TC-PRL-048-08 | A maker is barred from the review (RUN-1) | A run whose period holds a pay change proposed by user X | X reviews | `422` | `APR_SEGREGATION_OF_DUTIES` with `params.step` `VALIDATE` and `params.role` `EDITOR`; the run stays `EN_REVISION` | api |
| TC-PRL-048-09 | The gate at the review, each reason (V338 HR-2 stage 2a) | A submitted run; its roster changed after the submission by a raise, a pending file change and a corrected movement, each in its turn (written by the owner: the API shuts the period once the run leaves its draft) | Review | `409` `PRL_PERSONNEL_NOT_CONFIRMED` with `ROSTER_CHANGED`, `HR_PENDING`, `DECLARATION_STALE` | The run stays `EN_REVISION`; the control cannot be confirmed again while the run is past its draft: the reviewer returns the run | api |

---
