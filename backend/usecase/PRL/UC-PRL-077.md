### UC-PRL-077: Answer a held case with an outcome (the accountant), opening its round

**Goal:** The accountant answers a case Gerencia held: confirms the pay, or says what is wrong, with the lines the outcome gives.

**Description:** T-PRL-RUN RUN-1 (2026-12-19; V338:Q5, V338:Q6; V338 L35790-35857). At the case's version, while it is `CONTABILIDAD`, by a holder of `payroll.review` who is not the approver who sent the case (`sent_by`) nor a maker of the run (BR-PRL-053; `PRL_MAKER_NOT_INDEPENDENT`). Body `{outcome, note}`: `CONFIRMAR` (the employee's lines of the run stand), `RETIRAR_ALTA` (a hire recorded for the fortnight is withdrawn and the employee leaves the run), `RETIRAR_BAJA` (a termination or suspension of the fortnight is withdrawn and the employee is paid as active) or `SUELDO_ANTERIOR` (the salary change effective in the period is not applied: the employee is paid at the previous salary); `note` 3 to 400 characters. The outcome's **lines are computed and stored** on the case (`payroll_held_case_line`, the same columns as a run line; empty for `RETIRAR_ALTA`), and the net it gives is `final_net`. An outcome that does not apply answers `PRL_CASE_OUTCOME_INVALID`: `RETIRAR_*` applies only to a movement of the fortnight (from T-PRL-HR HR-1 on; before it none exists and both are refused), `SUELDO_ANTERIOR` only when a salary change took effect in the period. A `RETIRAR_ALTA` answer for an employee whose run lines discount a salary advance is taken: its release frees that employee's decision (UC-PRL-078, RUN-4, BR-PRL-059; provisional, decided by the orchestrator 2026-12-20). The answer submits the case's `PAYROLL_HELD_CASE` round of one step (ADR-0017 amendment 23): the accountant is its submitter, the run's makers and the run's reviewer are noted as its editors (so the engine bars them from releasing), the case becomes `GERENCIA`. The lock order is the period `FOR SHARE`, the run, the case.

| Field | Value |
|---|---|
| Primary Actor | Accountant (`payroll.review`) |
| Trigger | "Responder" on a case under "Por atender" |

**Preconditions:** Permission `payroll.review`.

**Postconditions (Success):** The case `GERENCIA` with its outcome, note, lines and `final_net`, `answered_by`/`answered_at`, its round `OPEN`; an `audit_event` `payroll_held_case.answer`.

**Rules:** BR-PRL-052, BR-PRL-053, BR-APR-002

**Prototype:** V338 `PayrollGT` L35790-35857 (the accountant's answer, the four outcomes).

**Implementation Status:** Built (T-PRL-RUN RUN-1, 2026-12-19; backend and web).

**Implementation Status (GEN-11):** Web 2026-12-22: the conflict step of the errors (`web/projects/areas/payroll/src/conflict/`).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/held-cases/{id}/answer` with `If-Match` and `{outcome, note}` |
| 2 | System | Locks the period (shared), the run, the case; checks the case `CONTABILIDAD` (or `GERENCIA` sent back: UC-PRL-079) |
| 3 | System | Checks the answerer is neither the sender nor a maker of the run |
| 4 | System | Checks the outcome applies; computes and stores its lines and net |
| 5 | System | Opens the case's round (submitter the answerer; the makers and the reviewer noted as editors); the case `GERENCIA`; writes the audit event |
| 6 | System | `200` with the case |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.review` |

**E2: Not awaiting the accountant** (at Step 2) `PRL_CASE_STATUS_INVALID`, `PRL_RUN_STATUS_INVALID` (BR-PRL-052)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The case is not `CONTABILIDAD`: `409`, `params.stage`; the run is not `APROBADA`: `409`, `params.status` |

**E3: The answerer is not independent** (at Step 3) `PRL_MAKER_NOT_INDEPENDENT`, `APR_SEGREGATION_OF_DUTIES` (BR-PRL-053, BR-APR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A maker of the run: `422` `PRL_MAKER_NOT_INDEPENDENT`, `params.role` `ANSWERER`, `params.source`; the approver who sent the case: `422` `APR_SEGREGATION_OF_DUTIES` |

**E4: The outcome does not apply** (at Step 4) `PRL_CASE_OUTCOME_INVALID`, `VALIDATION_FAILED` (BR-PRL-052)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `RETIRAR_ALTA` or `RETIRAR_BAJA` with no movement of the fortnight (always, before T-PRL-HR HR-1), `SUELDO_ANTERIOR` with no salary change in the period: `422`, `params.outcome`; a note of fewer than 3 or more than 400 characters, an unknown outcome: `400` |
**E5: Not found, stale, no version** (at Step 2) `RESOURCE_NOT_FOUND`, `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404` (another company's id included, ADR-0004); `412` with `params.current`; `428`, as `API_CONVENTIONS.md`, section 8 |
| 2 | Web | Never an overwrite (GEN-9, GEN-11, case 3): the dialog reads the case (UC-PRL-080) again, shows it, lists what moved ("Antes" against "Ahora") and clears the outcome, keeping the note; a case no longer in `CONTABILIDAD` (E2 included) leaves "Responder" disabled with the reason. A read that fails keeps the old version |

#### API Endpoint

`POST /api/v1/payroll/held-cases/{id}/answer`: synchronous. **`If-Match` required** (the case's version); `Idempotency-Key` not required (a repeat finds the case `GERENCIA` and answers E2).

```json
{ "outcome": "SUELDO_ANTERIOR", "note": "El aumento rige desde el 16; se paga el sueldo anterior." }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `PRL_CASE_STATUS_INVALID` (409), `PRL_RUN_STATUS_INVALID` (409), `PRL_MAKER_NOT_INDEPENDENT` (422), `APR_SEGREGATION_OF_DUTIES` (422), `PRL_CASE_OUTCOME_INVALID` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-077-01 | Confirm | An `APROBADA` run with a case `CONTABILIDAD`; an accountant who is no maker | Answer `CONFIRMAR` | `200` | The case `GERENCIA`; its lines equal the run's lines of the employee; `finalNet` the run's net; the round open with the answerer as submitter; one `payroll_held_case.answer` audit | api |
| TC-PRL-077-02 | The previous salary | The employee's salary changed effective in the period | Answer `SUELDO_ANTERIOR` | `200` | The stored lines are computed at the previous salary; `finalNet` differs from the run's | api |
| TC-PRL-077-03 | The bars | A maker (the preparer, a pay change's proposer); the approver who sent the case | Answer each | `422`, `422`, `422` | `PRL_MAKER_NOT_INDEPENDENT` with `params.role` `ANSWERER` and `params.source`; `APR_SEGREGATION_OF_DUTIES` | api |
| TC-PRL-077-04 | An outcome that does not apply | No movement of the fortnight (HR-1 not built); no salary change | Answer `RETIRAR_ALTA`, `RETIRAR_BAJA`, `SUELDO_ANTERIOR` | `422` three times | `PRL_CASE_OUTCOME_INVALID` with `params.outcome`; the case stays `CONTABILIDAD` | api |
| TC-PRL-077-05 | Wrong stage, stale version, another company, no permission | A case `GERENCIA`; a stale `If-Match`; a case of company B; a holder of `payroll.approve` only | Answer each | `409`, `412`, `404`, `403` | `PRL_CASE_STATUS_INVALID`; `VERSION_CONFLICT`; `RESOURCE_NOT_FOUND`; `params.permission` `payroll.review` | api |
| TC-PRL-077-06 | `RETIRAR_*` with HR-1 | T-PRL-HR HR-1 merged: a hire and a termination of the fortnight | Answer `RETIRAR_ALTA` and `RETIRAR_BAJA` | `200` twice | Waits for HR-1 (`prl.hr.PersonnelMovements`); the lines without the hire, and the termination withdrawn | api |

---
