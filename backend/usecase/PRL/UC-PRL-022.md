### UC-PRL-022: Approve a reviewed run (Gerencia's final step)

**Goal:** Gerencia gives the final approval to a run the accountant reviewed.

**Description:** Slice 20d, revised by T-PRL-RUN RUN-1 (below), by T-PRL P1 (R-39; built 2026-12-14; slice 20d approved a submitted run in one step and posted its entry). At the run's version, while `VALIDADA`, by a holder of `payroll.approve` who is none of the round's submitter, editors or validator (the engine, BR-APR-002) and not the period's validator (the subject's bar, `PRL_APPROVER_IS_VALIDATOR`, BR-PRL-030). In one transaction: the period locked, the run locked, the engine's `APPROVE` step (which closes the round `APPROVED`), the run `APROBADA` with `approved_by` and `approved_at`. **The approval no longer posts:** the entry PL and its checks moved to the close (UC-PRL-049); slice 20f's store deductions, which moved there with it, were removed by V270 slice A3.

**T-PRL-RUN RUN-1 (2026-12-19; V338:Q5, V338:Q6, V338:Q16 RUN-D1; V338 L35859-35968, L36009).** The approval now **makes the first payment lot** and sends the held marks to the accountant. In the same transaction as before, and in this order: the engine's `APPROVE` step; the marked cases move to `CONTABILIDAD` (`sent_by` the approver; a marked case with no note refuses, `PRL_CASE_STATUS_INVALID`); the recipients are read again from `partners.api.Employees.lockAll` and compared with the submission's snapshot (a changed method or bank details answers `PRL_RECIPIENT_CHANGED`, naming them; the run stays `VALIDADA`); lot 0 is inserted, number `LOT-YYYY-MM-<Q1, Q2 or MES>`, with every non-held employee, the zero nets included, copied from the snapshot (BR-PRL-051). **A run whose non-held total is 0 and has no case** posts its one `PL` (NOM and PROV together, document `PAYROLL_RUN`, dated on the period's end, BR-PRL-031) and ends **`CERRADA`** with `closed_by` the approver; no lot is made and nothing is paid (V338 L35968). **A lot whose total is 0 while a case is open** is `PAGADO` at once with its one `PL` on `PAYROLL_LOT` and no payment (BR-PRL-031, provisional). An advance (`ANTICIPO`) makes its lot the same way, with the transfer method for everyone; a zero advance ends `PAGADA` with no payment (V338 L35962, L36009; `payroll_run_advance_open_ck` holds). The approval still posts nothing for a positive net: the payment of each lot does (UC-PRL-026). The approver is none of the run's makers (the engine, noted at the submission, UC-PRL-021). Lock order: the period, the run, the employees' records (`Employees.lockAll`, in id order), the lot's counter, then (a zero-net run) `Postings.post`. `HR-1`'s `authoriseWithRun(runId, periodId, frequency, approver, heldEmployeeIds)` is called after the lot is made (a no-op until T-PRL-HR HR-1).

**T-PRL-HR HR-1 stage 3 (2026-12-19; V338:Q6, BR-PRL-071, BR-PRL-072).** The approval also **authorises the fortnight's personnel movements**, in the same transaction and after the lot is made: every `REGISTRADA` movement of the run's period and frequency (an Alta, a Baja, an IGSS suspension) becomes `AUTORIZADA` with `run_id`, `authorised_by` (the approver) and `authorised_at`, its version up once; the audit event `payroll_movement.authorise` is written for each. Only a run of kind `ORDINARIA` or `ANTICIPO` authorises (the database guard `payroll_personnel_movement_guard` demands it and the round `APPROVED`). The effect on the file, in the order **period, run, the files in id order, the movements in id order, the partner, the settings row**: an **Alta** turns its file `ALTA_REGISTRADA` into `ACTIVO` (event `payroll_employee.update`), and verifies the new bank details only when the approver holds `employee.verify` (carried explicitly through the seam as `mayVerify`, taken from the approver's session by the caller) and the bars of BR-SUP-023 allow it (otherwise they stay unverified, as at the Alta's registration). A transfer Alta that is in the run (a recomputation after its registration puts it there) has its details verified **before the submission** (BR-PRL-051, UC-PRL-021 E6): a holder of `employee.verify` who did not set them verifies them through the employee's endpoint (UC-SUP-014, BR-SUP-023), so the stopgap of UC-PRL-021 E7 deadlocks nothing and the approval's own verification matters only for a hire the submission did not ask it of (a held or zero-net one); the first Alta's employer IGSS number is written to the company settings when they hold none (the number the settings already hold is never replaced; a later change through UC-PRL-041 is not refused, see there); a **Baja** ends its file on its date (`BAJA`, reason, the open post assignment ended on that date, event `payroll_employee.terminate` WARNING), after checking the date against the file's latest salary and post (`PRL_MOVEMENT_DATE_INVALID`); a **suspension** changes no file. A held person's movement (a case marked) is **not** authorised: it waits for the case's release, which confirms it (`CONFIRMAR`) or withdraws it (`RETIRAR_ALTA` for an Alta, `RETIRAR_BAJA` for a Baja; UC-PRL-077 and UC-PRL-078). An authorisation is final: the run's later return (UC-PRL-023) or void does not undo it, the database never changes an `AUTORIZADA` row. The seam is `prl.hr.PersonnelMovements` (`authoriseWithRun(..., mayVerify)`, `authoriseForCase(..., mayVerify)`, `withdrawForCase`), built in `MovementAuthorisation`. UC-PRL-009 (the direct termination) is retired by this change.

**V338 HR-4 (designed 2026-12-20; BR-PRL-081).** The approval also refuses a run whose **personnel annex changed** since its submission (E14): `PayrollRunService.approve` calls `annexes.requireUnchanged(id)` (one line) **right after `requireRoster` (E13) and before everything else of the approval**, in particular before the engine's `APPROVE` step and before `PersonnelMovements.authoriseWithRun`, so this approval's own authorisation of the movements can never change what it compares (and the fingerprint holds no movement status anyway, UC-PRL-126). The held cases are not compared: they are answered and released only after the approval (TC-PRL-126-13). Deciding a pay change or a file change as a holder of `payroll_change.approve` makes no one a maker: the approver who decided one on the board is not barred by the annex (TC-PRL-126-14, TC-PRL-125-13).

**T-PRL-RUN RUN-2 (2026-12-19; BR-PRL-054, BR-PRL-055).** The approval of an `ANTICIPO` run checks the cut again, under the run's lock: the load still current, no amount over its ceiling, the confirmations and the account and bank (the submission's checks, UC-PRL-021 E8), because a salary or a document may have moved since. A cut that pays nothing (net 0, no held case) goes to `PAGADA` at the approval with no lot and no payment (BR-PRL-021, built in RUN-1).

| Field | Value |
|---|---|
| Primary Actor | Finance manager (`payroll.approve`) |
| Trigger | "Autorizar" on a reviewed run |

**Preconditions:** Permission `payroll.approve`.

**Postconditions (Success):** The run `APROBADA`, the round closed `APPROVED`; the first lot `POR_PAGAR` (an `audit_event` `payroll_lot.create`); the held cases `CONTABILIDAD`; no entry unless the run's net is 0 (then the run is `CERRADA` with its one PL and an `audit_event` `payroll_run.close`); an `audit_event` `payroll_run.approve`.

**Rules:** BR-PRL-030, BR-PRL-081, BR-APR-001, BR-APR-002, BR-PRL-051, BR-PRL-052, BR-PRL-053, BR-PRL-031, BR-PRL-054, BR-PRL-055, BR-PRL-071, BR-PRL-072, BR-PRL-075, BR-PRL-076, BR-PRL-057, BR-PRL-059, BR-PRL-061

**Revised by T-PRL-RUN RUN-4 (built 2026-12-20, backend):** the approval refuses the same stale deductions (`PRL_DEDUCTION_CHANGED`).

**Implementation Status:** Built (T-PRL-RUN RUN-2, 2026-12-19, backend; web pending). Built (T-PRL-RUN RUN-1, 2026-12-19; backend and web): the first lot, the held marks sent, the zero-net run; TC-PRL-022-21..47 (the database's guards one test each, TC-PRL-022-27, 30..45; the case salary 46, 47). Before RUN-1: Built (slice 20d, revised by T-PRL P1 on 2026-12-14): approves a `VALIDADA` run to `APROBADA`, posts nothing; the posting is UC-PRL-049's. `PayrollRunService.approve`; TC-PRL-022-02, TC-PRL-022-04, TC-PRL-049-01. Web built (T-PRL P1 stage 3, 2026-12-15): "Autorizar" on a `VALIDADA` run for `payroll.approve`; the run reads "Autorizada" (the status `APROBADA`) with its entry still a preview; TC-PRL-022-03. RUN-3 (2026-12-20): the approval re-checks both and integrates the entries (`MonthlyEntryService.integrate`); TC-PRL-022-70, 022-71. **V338 HR-4 (designed 2026-12-20):** E14, the annex compared at the approval (`PersonnelAnnexes.requireUnchanged` after `requireRoster`); TC-PRL-126-11, 126-12, 126-13.

**Implementation Status (V338 HR-1 stage 3):** Built 2026-12-19 (backend; the web shows the authorised movements in stage 5): `prl.hr.MovementAuthorisation` (called by `PayrollRunService.approve` and `PayrollHeldCaseService.release`), `LabourFileService.activate`/`endByBaja`/`terminationFloor`, migration `V20261219060500__prl_baja_by_movement.sql` (an active file ends only with its authorised Baja, on its date; the authorised Baja and its file move together; a post is taken for `ALTA_REGISTRADA` files). TC-PRL-022-55..60 in `PayrollRunApiTest`; TC-PRL-101-08 in `PersonnelMovementGuardsTest`. **V338 HR-1 review (2026-12-20):** the movements' recorders are makers of the run (`prl.hr.MovementPersonnelControl`, BR-PRL-053; TC-PRL-022-61, 62), and the movement's update is conditional on the status and version read (`MovementStore.update`, TC-PRL-022-63); E11 (HR-1's stopgap `PRL_RUN_MOVEMENTS_CHANGED`) is retired by E13, the "Control de personal" gate at the approval (V338 HR-2 stage 2a, 2026-12-20: `PayrollRunService.requireRoster`, `payroll_run.roster_fingerprint`; TC-PRL-022-64, 022-66).

**Implementation Status (V338 HR-4):** Built 2026-12-20 (backend, stage 1): E14, `PersonnelAnnexes.requireUnchanged` right after `requireRoster` and before any other approval work, `PersonnelMovements.authoriseWithRun` included; TC-PRL-126-11, 126-12, 126-13.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/runs/{id}/approve` with `If-Match` |
| 2 | System | Locks the period, then the run; checks it `VALIDADA` |
| 3 | System | Refuses the period's validator; the engine's `APPROVE` step refuses the preparer, the editors and the reviewer |
| 4 | System | Sends the marked cases to the accountant; compares the recipients with the snapshot; makes the first lot (a zero-net run posts its PL and is `CERRADA`); updates the run; writes the audit events |
| 4a | System | Authorises the fortnight's registered movements (HR-1 stage 3): the files and movements in id order, the Alta's file `ACTIVO`, the Baja's file `BAJA`, the audit events; a held person's movement waits |
| 5 | System | `200` with the run and its lot |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` |

**E2: Not reviewed** (at Step 2) `PRL_RUN_STATUS_INVALID` (BR-PRL-030)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The run is not `VALIDADA` (still `EN_REVISION`, or approved already): `409`, `params.status` |

**E3: The preparer, an editor or the reviewer approves** (at Step 3) `APR_SEGREGATION_OF_DUTIES` (BR-APR-001, BR-APR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422`, `params.step` `APPROVE`, `params.role` `SUBMITTER`, `EDITOR` or `VALIDATOR` |

**E4: The period's validator approves** (at Step 3) `PRL_APPROVER_IS_VALIDATOR` (BR-PRL-030)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` |

**E5: Not found, stale, no version** (at Step 2) `RESOURCE_NOT_FOUND`, `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404`; `412`; `428` |

The entry's errors of slice 20d (`PRL_SYSTEM_ACCOUNT_MISSING`, `PRL_ENTRY_TOO_LARGE`) are now UC-PRL-026's (E5, E9), and the zero-net run's (E9 below); `PRL_DEDUCTION_CHANGED` (slice 20f's E6) is retired with the store deduction (V270 slice A3, never reused).

**E8: A recipient changed since the submission** (at Step 4) `PRL_RECIPIENT_CHANGED` (BR-PRL-051)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The payment method or the bank details of an employee of the run differ from the snapshot: `409`, `params.employees`; nothing written; the run stays `VALIDADA` and is returned (UC-PRL-023) and submitted again |

**E9: A role without account, too many lines, a closed period** (at Step 4) `PRL_SYSTEM_ACCOUNT_MISSING`, `PRL_ENTRY_TOO_LARGE`, the ledger's codes (BR-COA-007, BR-JRN-001, BR-PRL-041)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Only for a zero-net run, which posts at its approval (and a zero lot): as UC-PRL-026 E5, E9; `PRL_EMPLOYEE_DIMENSION_MISSING` as there; nothing written, the run stays `VALIDADA` |

**E10: A Baja dated before the file's latest salary or post** (at Step 4a) `PRL_MOVEMENT_DATE_INVALID` (BR-PRL-071)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A salary or post that starts after the Baja's date was added since the Baja was recorded: `422`, `params.min` the floor, `params.movement`; the whole approval rolls back (the run stays `VALIDADA`); the recorder withdraws or corrects the Baja after the run is returned |

**E11: (retired, V338 HR-2 stage 2a, 2026-12-20)** HR-1's stopgap `PRL_RUN_MOVEMENTS_CHANGED` is replaced by E13; its code stays in the registry marked retired and is never raised or reused.

**E13: The personnel control is not confirmed, or the run's roster moved** (at Step 3, before the authorisation of Step 4a) `PRL_PERSONNEL_NOT_CONFIRMED` (BR-PRL-076, BR-PRL-030)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Only for an `ORDINARIA` run or an `ANTICIPO` (BR-PRL-076; a benefit or a complementary run is outside the gate): the control of the run's period and frequency is not confirmed on the roster as it stands, or the roster the run was computed on is no longer the fortnight's. `409`, `params.reason` (`DECLARATION_MISSING`, `DECLARATION_STALE`, `HR_PENDING`, `NOT_CONFIRMED`, or `ROSTER_CHANGED`: the control's roster moved since its confirmation, or the run's stored fingerprint differs from the roster now, however many times HR declared and confirmed in between) and `params.kinds`; nothing written, the run stays `VALIDADA`. The check runs before the approval's own authorisation, so the movements this approval authorises never change the roster it checks. The run is returned (UC-PRL-023), the control confirmed again, the run recomputed (UC-PRL-020) and submitted again |
| 2 | System | A run past its draft with **no stored fingerprint** (an `ORDINARIA` or `ANTICIPO` computed before the gate existed; no migration touches such a row) is refused the same way, `ROSTER_CHANGED`: it was never computed on a confirmed roster, so a control confirmed now does not vouch for its lines. The way out is the existing one: return (UC-PRL-023), confirm the control, recompute (which writes the fingerprint), submit again; the same at the submission, the review and this approval (decision of the HR-2 advisor review, 2026-12-20) |

**E14: The personnel annex changed, or the run has none** (at Step 3, after E13 and before the authorisation of Step 4a) `PRL_ANNEX_CHANGED` (BR-PRL-081, BR-PRL-030)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Only for an `ORDINARIA` run or an `ANTICIPO` (a benefit or a complementary run has no annex and is never checked), after the personnel gate of E13 has passed: the annex is rebuilt from the control as it stands and its fingerprint compared with the one frozen at the run's latest submission (UC-PRL-126 states the composition: no status, no time). `409`, `params.reason` `CHANGED` (the fingerprints differ) with `params.employees` (the codes of the employees whose records or pay changes differ, at most 10, sorted; empty when only a declaration differs), nothing written, the run stays `VALIDADA`. The way out is the return (UC-PRL-023), then, as the gate asks, the control confirmed again and the run recomputed, and a new submission, which freezes a new annex |
| 2 | System | A run past its draft with **no annex row** (submitted before this slice; no migration writes one) is refused the same way, `params.reason` `NO_ANNEX`: nothing frozen vouches for it. The way out is the return and a new submission (TC-PRL-126-12, as TC-PRL-022-69 for the roster); the return never reads the annex |
| 3 | System | **A held case never meets this check**: a case is marked while the run is `VALIDADA` (UC-PRL-075) and is answered and released only once it is `APROBADA` (UC-PRL-077, 078), after this step, so a `RETIRAR_ALTA` withdraws its movement after the last comparison; the frozen annex is not rewritten (TC-PRL-126-13) |

**E12: The cut is no longer ready** (at Step 3) `PRL_ADVANCE_LOAD_UNCONFIRMED`, `PRL_ADVANCE_OVER_CEILING`, `PRL_ADVANCE_ACCOUNT_INVALID` (BR-PRL-054, BR-PRL-055)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The advance's stamp or ceilings or accounts no longer hold (UC-PRL-021 E8): the status code of that error; the round is not approved and the run stays as it was |

**E14: A monthly entry changed after the run was computed, or a permission withdrawn** (at Step 3) `PRL_RUN_ENTRIES_CHANGED`, `PRL_CONCEPT_NOT_ALLOWED` (BR-PRL-057)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-PRL-021 E10 and E11 at the approval: an entry saved or discarded after the last computation, or a line the file's permissions no longer allow: `409` or `422`; the run stays as it was |

**E15: A deduction or an ISR entry changed after the run was computed** (at Step 3) `PRL_DEDUCTION_CHANGED` (BR-PRL-058, BR-PRL-060, BR-PRL-061)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-PRL-021 E12 at the approval: a deduction row or an ISR entry saved after the last computation: `409`, `params.employees`; the run stays as it was |

**E16: An `OPERADOR` file with no ISR entry** (at Step 3) `PRL_ISR_ENTRY_MISSING` (BR-PRL-061)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-PRL-021 E13 at the approval: `422`, `params.employees` |

**A-entries: The approval integrates the entries** (at Step 4): the entries `EN_PLANILLA` of the run become `INTEGRADA`; a return of the run (UC-PRL-023) sets them `BORRADOR` again; the void of an approved run (UC-PRL-025) thaws them the same way, so the next run's submission freezes them again and their savers are its makers.

#### API Endpoint

`POST /api/v1/payroll/runs/{id}/approve`: synchronous, no body. **`If-Match` required.**

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `PRL_RUN_STATUS_INVALID` (409), `APR_SEGREGATION_OF_DUTIES` (422), `PRL_APPROVER_IS_VALIDATOR` (403), `PRL_RECIPIENT_CHANGED` (409), `PRL_SYSTEM_ACCOUNT_MISSING` (422), `PRL_ENTRY_TOO_LARGE` (422), `PRL_EMPLOYEE_DIMENSION_MISSING` (422), `PRL_MOVEMENT_DATE_INVALID` (422), `PRL_PERSONNEL_NOT_CONFIRMED` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), and the ledger's posting codes, `PRL_ADVANCE_LOAD_UNCONFIRMED` (409), `PRL_ADVANCE_OVER_CEILING` (422), `PRL_ADVANCE_ACCOUNT_INVALID` (422), `PRL_RUN_ENTRIES_CHANGED` (409), `PRL_CONCEPT_NOT_ALLOWED` (422), `PRL_DEDUCTION_CHANGED` (409), `PRL_ISR_ENTRY_MISSING` (422), `PRL_ANNEX_CHANGED` (409).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-022-01 | Approved, not posted | A reviewed run; a fourth person | Approve | `200` | `APROBADA`; `approvedBy` set; no journal entry; the round `APPROVED` | api |
| TC-PRL-022-02 | The bars | The preparer; the period's validator; the reviewer | Approve each | `422`, `403`, `422` | `APR_SEGREGATION_OF_DUTIES` with `role` `SUBMITTER`, `VALIDATOR`; `PRL_APPROVER_IS_VALIDATOR`; the run stays `VALIDADA` | api |
| TC-PRL-022-03 | On screen | Gerencia | "Autorizar" on a reviewed run | "Autorizada"; the run's first lot appears in its lots tab and "Pagar" for treasury; no "Cerrar y contabilizar" | | e2e |
| TC-PRL-022-04 | The database refuses | The owner role breaks each guard: a status not allowed, a stamp copied wrongly, `APROBADA` with a round not `APPROVED`, `VALIDADA` with no `VALIDATE` step, a voider who prepared the run | Write each | Refused, with the guard's own text | `payroll_run_guard` | api |
| TC-PRL-022-05 | Not reviewed | A run `EN_REVISION` | Approve | `409` `PRL_RUN_STATUS_INVALID` | `params.status` `EN_REVISION` | api |
| TC-PRL-022-21 | The approval makes the first lot | A reviewed run of three employees, one marked | Approve | `200` | `APROBADA`; a lot `LOT-2026-12-Q1` `POR_PAGAR` with the two unmarked employees from the snapshot, `amount` their nets; the marked case `CONTABILIDAD` with `sentBy` the approver; no journal entry | api |
| TC-PRL-022-22 | The zero-net run is posted and closed | A reviewed run whose every net is 0 | Approve | `200` | `CERRADA` with `closedBy` the approver; one `PL` entry on `PAYROLL_RUN`; no lot, no payment; a repeat answers `409` | api |
| TC-PRL-022-23 | A zero lot with an open case | Every payable employee held | Approve | `200` | The lot `PAGADO` at creation with one `PL` on `PAYROLL_LOT`, no bank line and no payment; the run `APROBADA` while the case is open | api |
| TC-PRL-022-24 | A changed recipient is refused | After the submission an employee's method or bank details changed | Approve | `409` | `PRL_RECIPIENT_CHANGED` with `params.employees`; the run `VALIDADA`; no lot | api |
| TC-PRL-022-25 | The advance's lot, a zero advance | An `ANTICIPO` run; one whose total is 0 | Approve each | `200` | The first has a lot with every employee by transfer; the second is `PAGADA` with no lot and no payment | api |
| TC-PRL-022-26 | A marked case without a note | A case written with no note by the owner role | Approve | `409` | `PRL_CASE_STATUS_INVALID`; nothing sent | api |
| TC-PRL-022-27 | A second lot to pay | The owner role inserts a second `POR_PAGAR` lot of an approved run | Write | Refused with the unique index `payroll_lot_open_uq` | At most one lot to pay per run | api |
| TC-PRL-022-30 | An employee in two live lots | A lot paid, its complementary lot `-C01` to pay; the owner inserts a line of an employee already in the first | Write | Refused: "an employee is paid in one live lot of the run" | `payroll_lot_line_guard` | api |
| TC-PRL-022-31 | Closed with a net | An approved run with a net above 0 | The owner role sets `CERRADA` | Refused by `payroll_run_guard` | The run stays `APROBADA` | api |
| TC-PRL-022-32 | A legacy closed run keeps its entry's proof | A run `CERRADA` under the flow before RUN-1 (its one PL on `PAYROLL_RUN`, no lot) | The owner role voids its PL alone (the journal's guards and the entry's own trigger off) and keeps the run `CERRADA` | Refused at the commit: "its entry must be its own PL ... posted while the run stands" | `payroll_run_entry_agrees` | api |
| TC-PRL-022-33 | A diverted recipient | A draft run; verified bank details | The owner role inserts a recipient with another account | Refused: a transfer recipient takes the employee's verified bank details | `payroll_run_recipient_guard` | api |
| TC-PRL-022-34 | A diverted lot line | An approved run | The owner role inserts a lot line paying another account than the snapshot | Refused: "a line pays as the run's snapshot says" | `payroll_lot_line_guard` | api |
| TC-PRL-022-35 | A held employee in the lot | A held case of an approved run | The owner role inserts a `RUN` lot line of the held employee | Refused: the employee is not held | `payroll_lot_line_guard` | api |
| TC-PRL-022-36 | Written once | The snapshot, the lot lines and the makers of a run | The owner role updates a row of each table | Refused: "a row is written once and never updated" | `payroll_written_once_guard` | api |
| TC-PRL-022-37 | A case line of another employee | A case with the accountant | The owner role writes a case line for another employee | Refused: written for the case's employee while the case is with the accountant | `payroll_held_case_line_guard` | api |
| TC-PRL-022-38 | A case line after the answer | A case answered | The owner role writes a case line | Refused as above | `payroll_held_case_line_guard` | api |
| TC-PRL-022-39 | A case salary of a case not answered with the previous salary | A case with the accountant | The owner role writes a `CASO` salary | Refused: a case salary belongs to the employee's held case answered with the previous salary | `payroll_salary_guard` | api |
| TC-PRL-022-40 | The run's bank | An approved run | The owner role sets `bank_account_id` | Refused: an approved run changes only its bank with a lot's payment | `payroll_run_guard` | api |
| TC-PRL-022-41 | The advance account | An approved run | The owner role sets `advance_account_id` | Refused by `payroll_run_guard` | The column moves only with its own transition | api |
| TC-PRL-022-42 | An answer by whoever held the case | A case with the accountant | The owner role answers as the case's marker | Refused: answered by the round's submitter | `payroll_held_case_guard` | api |
| TC-PRL-022-43 | A held case's note after the answer | A case answered | The owner role changes its note | Refused: its run, employee, note and mark never change | `payroll_held_case_guard` | api |
| TC-PRL-022-44 | A case in another case's round | Two cases answered | The owner role gives a case the other's round | Refused: a move changes its own columns only | `payroll_held_case_guard` | api |
| TC-PRL-022-45 | A release by whoever held the case | A case answered | The owner role releases it as the marker | Refused: released by the approver of its round, who did not hold or answer it | `payroll_held_case_guard` | api |
| TC-PRL-022-46 | A case salary stays out of the salary readers | A case answered `SUELDO_ANTERIOR` and released | Read the employee's labour file | `200` | The file's salaries list the opening and the raise only; the `CASO` row is kept for the record | api |
| TC-PRL-022-47 | One case salary for each case | A released `SUELDO_ANTERIOR` case with its `CASO` row | The owner role writes a second one for the case (the guard off) | Refused by the unique index `payroll_salary_case_uq` | One row | api |
| TC-PRL-022-28 | A role without account on the zero-net post | The roles of the PL name no account | Approve a zero-net run | `422` | `PRL_SYSTEM_ACCOUNT_MISSING` with `params.role`; the run stays `VALIDADA` | api |
| TC-PRL-022-29 | Held cases on screen | Gerencia marks an employee, approves | The lots tab and the cases tab | The employee is in the cases tab as "En contabilidad"; the lot has the others | | e2e |
| TC-PRL-022-55 | The approval authorises the fortnight's movements | A run with an Alta (cheque, employer number "999"), a Baja with a reason, a Baja of a held person and a registered suspension | Review, mark the held person, approve | `200` | The Alta, the Baja and the suspension `AUTORIZADA` with `run_id`, `authorised_by`, version 2; the Alta's file `ACTIVO`; the Baja's file `BAJA` with its date and reason and its post ended that day; the held person's movement `REGISTRADA`, file `ACTIVO`; three `payroll_movement.authorise` events and one `payroll_employee.terminate`; the settings' employer number "999"; withdrawing an authorised movement answers `PRL_MOVEMENT_STATUS_INVALID` | api |
| TC-PRL-022-56 | A held case withdraws or confirms its movement | A run with two Bajas, each held, and an authorised Alta | `RETIRAR_ALTA` on a Baja; `RETIRAR_BAJA` and `CONFIRMAR` answered, then released | `422` `PRL_CASE_OUTCOME_INVALID` (`reason` `NO_MOVEMENT`); `RETIRADA` with the note as reason, the file `ACTIVO`; `AUTORIZADA` with the run, the file `BAJA` | An answer decides nothing until the release; one `payroll_movement.withdraw` event | api |
| TC-PRL-022-57 | An authorisation survives the return and the void | An approved run with a Baja; another with an Alta and a Baja | Return the first; approve it again; void the second | The movement stays `AUTORIZADA`, the file `BAJA`, `authorised_at` unchanged by the second approval | Withdrawing it answers `PRL_MOVEMENT_STATUS_INVALID` | api |
| TC-PRL-022-58 | A Baja before the latest salary | A file with a salary from 2026-11-20 | A Baja on 2026-11-18; one on 2026-11-20; then a salary from 2026-11-22 and the approval | `422` with `params.min` 2026-11-20; `201`; `422` `PRL_MOVEMENT_DATE_INVALID` with `params.min` 2026-11-22 | The run stays `VALIDADA`, the movement `REGISTRADA`, the file `ACTIVO`; the seam refuses a run that is not approved (`PRL_RUN_STATUS_INVALID`) | api |
| TC-PRL-022-59 | A case withdraws an Alta | A registered Alta; an authorised one | `withdrawForCase` on each (through the seam: an Alta has no run line before HR-2's roster) | `RETIRADA`, the file `ALTA_RETIRADA`; the authorised one `PRL_MOVEMENT_STATUS_INVALID` | | api |
| TC-PRL-022-60 | The right to verify travels with the seam call | A held Alta (its file marked, bank details unverified), a run approved | `authoriseForCase` for the Alta with `mayVerify` false, then (another company) true | The Alta `AUTORIZADA` in both | The bank details verified only with `true`; the `payroll_movement.authorise` event's `bankVerified` says which; TC-PRL-100-17 covers the run's approval of a hire whose details were verified before the submission | api |
| TC-PRL-022-61 | A movement's recorder is a maker of the run (V338 HR-1 review, BR-PRL-053) | A Baja recorded by one holder of `payroll.employee`, another recorded and withdrew one; the run sent and reviewed | Approve as the first recorder; as the second; the first returns the approved run | `422` `APR_SEGREGATION_OF_DUTIES` with `params.role` `EDITOR`, the run stays `VALIDADA`; `200` (a withdrawn movement names no maker); `422` `PRL_MAKER_NOT_INDEPENDENT` with `params.source` `MOVEMENT` | `payroll_run_maker` holds the preparer and the first recorder only; the first recorder's Baja is `AUTORIZADA` | api |
| TC-PRL-022-62 | The recorder of a held person's Baja cannot release the case that authorises it | A Baja of a held person recorded by a holder of `payroll.approve`; the run approved, the case answered `CONFIRMAR` | Release as the recorder; as another approver | `422` `PRL_MAKER_NOT_INDEPENDENT` (`role` `RELEASER`, `source` `MOVEMENT`), the Baja stays `REGISTRADA`; `200`, the Baja `AUTORIZADA` and the file `BAJA` | | api |
| TC-PRL-022-63 | An authorisation read before a withdrawal is refused, not overwritten | A registered Baja read, then withdrawn | The store's update of the stale row to `AUTORIZADA` | `409` `PRL_MOVEMENT_STATUS_INVALID` with `params.status` `RETIRADA` | The movement stays `RETIRADA`; the transaction rolls back (the lock order serialises the real paths; the update is conditional on the read version and status as defence in depth) | api |
| TC-PRL-022-48 | A zero advance is approved to `PAGADA` (RUN-2) | A submitted advance whose files are all omitted, confirmed | Review and approve | `200` | `PAGADA`, no lot, no payment, no line (TC-PRL-081-06) | api |
| TC-PRL-022-64 | A roster changed after the submission refuses the approval, and a return, a new confirmation and a recomputation clear it (rewritten, V338 HR-2 stage 2a; was the stopgap) | A run submitted and reviewed; a registered Baja then changed (written by the owner) | Approve; return; confirm the control again; recompute; submit, review, approve | `409` `PRL_PERSONNEL_NOT_CONFIRMED` (`DECLARATION_STALE`), the run stays `VALIDADA` and nothing is authorised; after the return, the new confirmation and the recomputation the approval passes and authorises the movements | The leaver's line pays to the Baja's date; the movements this approval authorises never change the roster it checks | api |
| TC-PRL-022-66 | The gate at the approval, each reason | A run submitted and reviewed; a raise, a pending file change and a corrected movement, each in its turn (written by the owner) | Approve | `409` `PRL_PERSONNEL_NOT_CONFIRMED` with `ROSTER_CHANGED`, `HR_PENDING`, `DECLARATION_STALE` | The run stays `VALIDADA`, nothing authorised; the control cannot be confirmed again while the run is past its draft, so the way out is the return (UC-PRL-023) | api |
| TC-PRL-022-67 | The control's declarant and confirmer are makers of the run and cannot approve it | Two users, other than the preparer, who declared and confirmed the control; a run submitted and reviewed | Each approves; another approves; each returns the approved run | `422` `APR_SEGREGATION_OF_DUTIES` (`EDITOR`) for each, `200`, then `422` `PRL_MAKER_NOT_INDEPENDENT` (`DECLARATION`) for each | `payroll_run_maker` holds both with source `DECLARATION` (BR-PRL-053); the engine's own refusal comes first for the approval, the maker's own code once the run is approved | api |
| TC-PRL-022-68 | The control's declarant and confirmer cannot release a held case | The same two users; a case marked on the run, the run approved and the case answered | Each releases the case; another releases it | `422` `PRL_MAKER_NOT_INDEPENDENT` (`RELEASER`, source `DECLARATION`) for each, `200` | As TC-PRL-022-62 for a movement's recorder | api |
| TC-PRL-022-69 | A run past its draft with no fingerprint is refused, and a return and a recomputation clear it | A submitted run whose stored fingerprint the owner erased (as a run computed before the migration has none); the same again after the review | Review (then approve); return; recompute; submit; review; approve | `409` `PRL_PERSONNEL_NOT_CONFIRMED` (`ROSTER_CHANGED`) each time; after the return and the recomputation the fingerprint is written and the steps pass | E13 step 2 | api |
| TC-PRL-022-70 | The approval integrates the entries | A submitted and reviewed run with an entry | Approve | `200` and the entry `INTEGRADA` with the run | The run's lines paid the entry's values | api |
| TC-PRL-022-71 | A permission withdrawn between the submission and the approval | A reviewed run with an entry of hours; the file's overtime permission set off by the owner | Approve | `422` `PRL_CONCEPT_NOT_ALLOWED` | The run stays `VALIDADA`; the entry `EN_PLANILLA` | api |
| TC-PRL-022-72 | A deduction saved after the computation | A reviewed run whose deduction row is newer than its computation | Approve | `409` `PRL_DEDUCTION_CHANGED` with `params.employees` | The run stays `VALIDADA` | api |

---
