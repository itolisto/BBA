### UC-PRL-078: Release a held case: the outcome is applied and the employee joins a lot

**Goal:** Gerencia accepts the accountant's answer: the outcome is applied and the employee is paid in a complementary lot.

**Description:** T-PRL-RUN RUN-1 (2026-12-19; V338:Q5, V338:Q6; V338 L35857, L35445-35466). At the case's version, while the case is `GERENCIA` and its round `OPEN`, by a holder of `payroll.approve` who is neither the run's reviewer, nor the accountant who answered (the round's submitter), nor a maker of the run (BR-PRL-053), and who did not approve the round in any step already (the engine's `APPROVE` step, BR-APR-002). As built, the marker may not release either (T-PRL-RUN RUN-1, security review 2026-12-19: the database guard takes the releaser as the approver of the round who neither held nor answered the case; stricter than V338 L35762, where he may; the rule BR-PRL-052 is unchanged and the build log names the choice). In one transaction, in this lock order: the period `FOR SHARE`, the run, the case, its round, the HR movement (`prl.hr.PersonnelMovements.authoriseForCase`/`withdrawForCase`, a no-op until HR-1), then the lot: **(1)** the outcome's lines are computed again and compared with those stored (a difference answers `PRL_CASE_CHANGED`); **(2)** the engine's `APPROVE` closes the round `APPROVED`; **(3)** `RETIRAR_*` withdraws the movement, `SUELDO_ANTERIOR` writes the previous salary (`payroll_salary` kind `CASO`, BR-PRL-020); **(4)** the case is `RESUELTA` (`released_by`, `released_at`, `final_net`); **(5)** an employee whose lines are not empty joins the run's open `POR_PAGAR` lot while the run has no paid lot, otherwise a new complementary lot (sequence 1, 2, ..., its own `LOT-` number; BR-PRL-051), with the snapshot of the employee's method and bank details taken now for `RETIRAR_ALTA` or `SUELDO_ANTERIOR` as the submission would have; **(6)** a lot of total 0 is `PAGADO` at once with its one `PL` of NOM and PROV (BR-PRL-031, by the releaser). The run stays `APROBADA` while a case is open or a lot unpaid, and is `PAGADA` when neither is left. `Idempotency-Key` required.

| Field | Value |
|---|---|
| Primary Actor | Finance manager (`payroll.approve`) |
| Trigger | "Liberar" on a case under "Por atender" |

**Preconditions:** Permission `payroll.approve`.

**Postconditions (Success):** The case `RESUELTA`, its round `APPROVED`; the employee in a lot; an `audit_event` `payroll_held_case.release` and `payroll_lot.create` when a lot was made.

**Rules:** BR-PRL-052, BR-PRL-051, BR-PRL-053, BR-PRL-031, BR-APR-002

**Prototype:** V338 `PayrollGT` L35857 (the release), L35445-35466 (the complementary lot).

**Implementation Status:** Built (T-PRL-RUN RUN-1, 2026-12-19; backend and web); a released case joins any open lot of its run, each held employee is paid once (TC-PRL-078-09).

**Implementation Status (V338 HR-1 stage 3):** Built 2026-12-19: the release now acts on the held person's registered movement of the fortnight (`PersonnelMovements.withdrawForCase` for `RETIRAR_ALTA` on an Alta and `RETIRAR_BAJA` on a Baja: the movement `RETIRADA` with the case's note, an Alta's file `ALTA_RETIRADA`; `authoriseForCase` for `CONFIRMAR`: the movement `AUTORIZADA` with the run, the Baja's file `BAJA`). An outcome whose movement does not exist or is of the other kind is refused when answered (`PRL_CASE_OUTCOME_INVALID`, `reason` `NO_MOVEMENT`, UC-PRL-077). TC-PRL-022-56 and -59 in `PayrollRunApiTest`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/held-cases/{id}/release` with `If-Match` and `Idempotency-Key` |
| 2 | System | Locks the period (shared), the run, the case; checks the case `GERENCIA` and the run `APROBADA` |
| 3 | System | Checks the releaser is not the run's reviewer, the answerer or a maker; the engine's `APPROVE` refuses the submitter and the editors |
| 4 | System | Computes the outcome's lines again and compares them with the stored ones |
| 5 | System | Applies the outcome (the movement, or the previous salary); closes the round `APPROVED`; the case `RESUELTA` |
| 6 | System | Adds the employee to the open lot, or makes the complementary lot with the snapshot; posts a zero lot's PL |
| 7 | System | Writes the audit events; `200` with the case and its lot |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.approve` |

**E2: Not awaiting Gerencia** (at Step 2) `PRL_CASE_STATUS_INVALID`, `PRL_RUN_STATUS_INVALID` (BR-PRL-052)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The case is not `GERENCIA` (a second release included): `409`, `params.stage`; the run is not `APROBADA`: `409` |

**E3: The releaser is not independent** (at Step 3) `PRL_MAKER_NOT_INDEPENDENT`, `APR_SEGREGATION_OF_DUTIES` (BR-PRL-053, BR-APR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A maker of the run: `422` `PRL_MAKER_NOT_INDEPENDENT`, `params.role` `RELEASER`; the run's reviewer or the accountant who answered: `422` `APR_SEGREGATION_OF_DUTIES`, `params.step` `APPROVE`, `params.role` |

**E4: A role without account, too many lines, a closed period** (at Step 6) `PRL_SYSTEM_ACCOUNT_MISSING`, `PRL_ENTRY_TOO_LARGE`, the ledger's codes (BR-COA-007, BR-JRN-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Only for a zero lot posted at its creation: as UC-PRL-026 E5, E9; nothing written |

**E5: The lines changed since the answer** (at Step 4) `PRL_CASE_CHANGED` (BR-PRL-052)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The outcome's lines now differ (a file or a pay change moved): `409`, `params.employee`; the case is sent back (UC-PRL-079) or answered again; nothing changed |

**E6: Not found, stale, no version, idempotency** (at Steps 1, 2) `RESOURCE_NOT_FOUND`, `VERSION_CONFLICT`, `VERSION_REQUIRED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404`; `412` with `params.current`; `428`; `422`; `409`, as `API_CONVENTIONS.md`, section 8 |

#### Alternative Flows

**A1: The same request again** (at Step 1): the stored answer, `200` with the same case and lot.

**A2: An outcome with no lines** (at Step 5): `RETIRAR_ALTA` leaves the employee out of every lot; the case is `RESUELTA` with `final_net` 0 and no lot is made. RUN-4 (BR-PRL-059): when the employee's run lines discount a salary advance, the release frees the decision in the same transaction (`SalaryAdvances.releaseEmployees`, after the case is `RESUELTA`): the advance stays `PAGADO` and is offered to the next month; the decision guard and the run's proof allow exactly that.

#### API Endpoint

`POST /api/v1/payroll/held-cases/{id}/release`: synchronous, no body. **`If-Match` and `Idempotency-Key` required.**

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `PRL_CASE_STATUS_INVALID` (409), `PRL_RUN_STATUS_INVALID` (409), `PRL_MAKER_NOT_INDEPENDENT` (422), `APR_SEGREGATION_OF_DUTIES` (422), `PRL_CASE_CHANGED` (409), `PRL_SYSTEM_ACCOUNT_MISSING` (422), `PRL_ENTRY_TOO_LARGE` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), and the ledger's posting codes.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-078-01 | A held employee is paid once, through a complementary lot | A run approved with one held employee; the first lot paid | Answer `CONFIRMAR`; release | `200` | The case `RESUELTA`, the round `APPROVED`; a complementary lot with that employee; the run stays `APROBADA` until it is paid, then `PAGADA`; the employee is in one lot only | api |
| TC-PRL-078-02 | The case released before the first lot is paid | The first lot `POR_PAGAR` | Release | `200` | The employee joins the open lot (no complementary lot); its amount grows by the case's net | api |
| TC-PRL-078-03 | The previous salary | `SUELDO_ANTERIOR` answered | Release | `200` | A `payroll_salary` row of kind `CASO` at the previous amount; the lot line is the case's net | api |
| TC-PRL-078-04 | The bars | The run's reviewer; the answering accountant; a maker; then the manager who marked | Release as each | `422` three times, `200` | `APR_SEGREGATION_OF_DUTIES`; `PRL_MAKER_NOT_INDEPENDENT` with `params.role` `RELEASER`; the marker is refused too (`APR_SEGREGATION_OF_DUTIES`, stricter than the first design) | api |
| TC-PRL-078-05 | The lines changed | After the answer an input of the employee moved | Release | `409` | `PRL_CASE_CHANGED` with `params.employee`; nothing changed | api |
| TC-PRL-078-06 | A zero lot | A run whose only payable employee was held and answered to net 0 | Release | `200` | The lot `PAGADO` at creation with one `PL` on `PAYROLL_LOT`, no bank line, no payment | api |
| TC-PRL-078-07 | Idempotency, stale, another company | The same key twice; a stale version; a case of company B | Release | `200` twice the same; `412`; `404` | One lot only; `VERSION_CONFLICT`; `RESOURCE_NOT_FOUND` | api |
| TC-PRL-078-08 | On screen | Gerencia opens "Por atender" | "Liberar" | The case is resolved; the lot appears in "Lotes de pago" | | e2e |
| TC-PRL-078-09 | Each held employee paid once | Two cases released after the first lot was paid | Release both; pay the complementary lot | `200`; `201` | Both join the one lot to pay; every employee of the run is in exactly one paid lot; the live payments add up to the run's net; the run `PAGADA` | api |

---
