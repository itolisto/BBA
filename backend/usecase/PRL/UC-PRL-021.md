### UC-PRL-021: Submit a run for review and approval

**Goal:** Human resources send a draft run to the accountant's review and then to Gerencia.

**Description:** Slice 20d, revised by T-PRL P1 (R-39; built 2026-12-14). At the run's version, while `BORRADOR`; opens a `PAYROLL` round of two steps (`SUBMIT` by the preparer, `VALIDATE` by a holder of `payroll.review`, `APPROVE` by a holder of `payroll.approve`; BR-APR-001, ADR-0017's `PAYROLL` {1, 2} amendment) and notes the preparer and the period's validator as the round's editors (`recordEdit`), so the engine bars both from the two steps; the run turns `EN_REVISION`. Every run kind takes the flow (`ORDINARIA`, `COMPLEMENTARIA`, `AGUINALDO`, `BONO14`; P2's `ANTICIPO` is paid from `APROBADA`). A run returned (UC-PRL-023) is recomputed and submitted again on a new round.

**T-PRL P3 (N-37, N-40; built 2026-12-15).** A run is not submitted while an employee of it has a pay change `PENDIENTE` that takes effect on or before the period's end (UC-PRL-051, BR-PRL-042) or a staff document `PENDIENTE` whose span overlaps the period (UC-PRL-056, BR-PRL-047): the run would pay the previous value and the reviewer would read a figure that the approval is about to change. The check is made under the period's and the run's locks, reads the run's own employees, and answers `PRL_CHANGES_PENDING` naming them (at most 100, as the other lists of employees); nothing is written and the run stays `BORRADOR`. A change dated after the period's end does not block it, and a decided one never does. The way out is to approve or reject the change or the document (UC-PRL-053, UC-PRL-054, UC-PRL-058, UC-PRL-059); a document stuck on a `VALIDADO` period is rejected or the period reopened (UC-PRL-058, E5). The run's page shows the pending ones (UC-PRL-019). A document of a kind that is only a record (`CONTRATO`, `PERMISO_CON_GOCE`) blocks the same way, taken provisionally so that every pending paper is decided before review.

**T-PRL-RUN RUN-1 (2026-12-19; V338:Q5, V338:Q6; V338 L35417, L35872, L35896).** The submission also takes **the recipients' snapshot**: for each employee of the run, in `payroll_run_recipient`, the payment method and, for a transfer, the bank details (bank, account type, account number) read from the employee's record and the net; the snapshot is what the approver sees and what the lot pays (BR-PRL-051), never re-read at the payment. A transfer recipient whose bank details are not verified (BR-SUP-023, BR-PAY-015) refuses the submission (`PRL_BANK_NOT_VERIFIED`, naming them; moved here from the payment, UC-PRL-026 E4); an `ANTICIPO` run needs every employee verified, whatever the method of the file. **The makers** of the run (BR-PRL-053: the preparer and everyone who recorded an input of the period: pay changes taking effect in it now; the monthly entries, deductions, ISR, cards and report of the later slices; the personnel movements and declarations of T-PRL-HR) are recorded in `payroll_run_maker` and noted as editors of the round (`recordEdit`), so the engine bars them from the review and the approval. A recomputation of the draft (UC-PRL-020) replaces the snapshot and the makers. The checks of the entry's size (BR-PRL-031, E4) now size a lot's NOM and PROV.

**T-PRL-RUN RUN-2 (2026-12-19; BR-PRL-054, BR-PRL-055).** The submission of an `ANTICIPO` run is refused unless, in this order: its load is confirmed **by the submitter** with a current stamp (`PRL_ADVANCE_LOAD_UNCONFIRMED`, 409); no file is over its ceiling (`PRL_ADVANCE_OVER_CEILING`); the excess over what is earned to the 15th is confirmed (`PRL_ADVANCE_EXCESS_UNCONFIRMED`); the month is confirmed (`PRL_ADVANCE_MONTH_UNCONFIRMED`); and, when the cut pays, its asset account and its bank are valid (`PRL_ADVANCE_ACCOUNT_INVALID`) or, when it pays nothing, that is confirmed (`PRL_ADVANCE_ZERO_UNCONFIRMED`). The preparer may then recall the submitted advance (UC-PRL-083).

**V338 HR-4 (designed 2026-12-20; BR-PRL-081).** The submission of an `ORDINARIA` run or an `ANTICIPO` **freezes the run's personnel annex**: one row of `payroll_run_annex` for `(tenant, run, submission)`, the submission number being one more than the run's highest (read under the period's and the run's locks already held), holding the annex built from the control as it stands, its fingerprint and the submitter (UC-PRL-126 states what the annex holds and the fingerprint's exact composition). A run returned (UC-PRL-023) or recalled (UC-PRL-083) and submitted again freezes a **new** annex, the earlier ones kept. A benefit or complementary run (`COMPLEMENTARIA`, `AGUINALDO`, `BONO14`) freezes none. The call is the one line `annexes.freeze(id)` in `PayrollRunService.submit`, immediately after the status update to `EN_REVISION` (so `submitted_by` is set; every check of E2 to E9 and the makers come before it, and a refused submission rolls back whole); it writes the audit event `payroll_run.annex_freeze`. Tests: TC-PRL-126-01, 126-07, 126-08.

| Field | Value |
|---|---|
| Primary Actor | Human resources (`payroll.prepare`) |
| Trigger | "Enviar a aprobación" |

**Preconditions:** Permission `payroll.prepare`.

**Postconditions (Success):** The run `EN_REVISION` with its round of two steps; an `audit_event` `payroll_run.submit`.

**Rules:** BR-PRL-062, BR-PRL-030, BR-PRL-081, BR-APR-001, BR-PRL-031, BR-JRN-001, BR-PRL-042, BR-PRL-047, BR-PRL-051, BR-PRL-053, BR-PRL-054, BR-PRL-055, BR-PRL-071, BR-PRL-075, BR-PRL-076, BR-PRL-057, BR-PRL-059, BR-PRL-061

**Revised by T-PRL-RUN RUN-4 (built 2026-12-20, backend):** the submission also refuses an employee with a salary advance due and no decision (`PRL_SALARY_ADVANCE_UNDECIDED`, `params.employees`), an `OPERADOR` file without its ISR entry (`PRL_ISR_ENTRY_MISSING`), and a deduction or ISR row saved after the computation or an advance changed or voided since (`PRL_DEDUCTION_CHANGED`).

**Revised by T-PRL-RUN RUN-5 (designed 2026-12-20, built 2026-12-21 after RUN-4's merge; V338:Q6, V3-C12, C-L6; BR-PRL-062).** The submission of an `ORDINARIA` run or an `ANTICIPO` takes the body `{"operatorReportId": "<uuid>", "checked": true}` (a run of another kind keeps no body) and, after every check above (E2 to E11, RUN-4's included) and before the annex's freeze, refuses in this order: a card unsaved or stale in a `MES` or `Q2` `ORDINARIA` run (E12, `PRL_CARDS_UNSAVED`, 409, `params.employees`, at most 100 codes); a report that is not the run's latest revision, is already checked or whose stamp moved (E13, `PRL_OPERATOR_REPORT_STALE`, 409, `params.reason` `SUPERSEDED`, `CHANGED` or `ALREADY_CHECKED`); no report named, `checked` not `true` or a report generated by another user than the submitter (E14, `PRL_OPERATOR_REPORT_NOT_CHECKED`, 422, `params.reason` `NO_REPORT`, `NOT_CONFIRMED` or `OTHER_AUTHOR`). The stamps are UC-PRL-091's and UC-PRL-092's (the lines, RUN-4's deductions, ISR entries and advance decisions, the monthly entries, the roster's exclusions and the annex's fingerprint). On success the submission sets the report's `checked_by` and `checked_at` once and has recorded, as makers (BR-PRL-053), every user who saved a card of the run, a replaced saver included, at each save (source `CARD`), and records the report's generator (source `OPERATOR_REPORT`): the **engine bars them from the review and the approval** (`APR_SEGREGATION_OF_DUTIES`, `params.role` `EDITOR`, the same bar as every maker, UC-PRL-048 and UC-PRL-022), and **payroll bars them from returning an `APROBADA` run, from answering or releasing a held case and from paying a lot** (`PRL_MAKER_NOT_INDEPENDENT`, `PRL_PAYER_NOT_INDEPENDENT`, BR-PRL-040); the submitter need only hold `payroll.prepare` (`PayrollRunService.submit` does not require the run's preparer), so the new bars fall on **a card saver who is not the submitter** and, when the submitter is not the run's preparer, on **the submitter too** (the report's generator, source `OPERATOR_REPORT`) from payroll's own steps (the engine already bars the sender from the review and the approval); an administrator included, and no other bar is added. The gate's cases are TC-PRL-091-11..14 and TC-PRL-092-09..12.

**Implementation Status:** **RUN-5 gate built (2026-12-21, backend; `OperatorGate`, `PayrollRunService.submit`, `PayrollRunSubmitRequest`; TC-PRL-021-31 and 021-32 in `PayrollRunApiTest`, the gate's own cases in `OperatorGateApiTest`: TC-PRL-091-11..13 and 17, 092-09..12, 15, 16, 093-05).** Built (T-PRL-RUN RUN-2, 2026-12-19; backend and web): the advance's cut is checked at the submission (E8; TC-PRL-021-16). Built (T-PRL-RUN RUN-1, 2026-12-19; backend and web): the recipients' snapshot, the makers; TC-PRL-021-06..10. **V338 HR-1 review (2026-12-20):** E7 (HR-1's stopgap `PRL_RUN_MOVEMENTS_CHANGED`) is retired; `payroll_run.computed_at` is still written, and RUN-3's `PRL_RUN_ENTRIES_CHANGED` (E10) reads it. **V338 HR-2 stage 2a (2026-12-20):** E9, the "Control de personal" gate at the submission (`PayrollRunService.requireRoster`, `PersonnelControl.requireConfirmed`, `payroll_run.roster_fingerprint`, `V20261219061200__prl_run_roster_fingerprint`; TC-PRL-021-11..15, 17..19). Before RUN-1: Revised, backend built 2026-12-15 (T-PRL P3 code stage; web built 2026-12-15, T-PRL P3 web stage: the submit confirmation names the files in `PRL_CHANGES_PENDING`; e2e TC-PRL-021-05 in `payroll.runs.spec.ts`; `PayrollRunService.submit` answers `PRL_CHANGES_PENDING`; TC-PRL-021-03, TC-PRL-021-04 in `PayrollConceptsRunApiTest`). As built before it: Built (slice 20d, revised by T-PRL P1 on 2026-12-14): the round has two steps and the run turns `EN_REVISION`. `PayrollRunService.submit`; TC-PRL-021-01, TC-PRL-017-03. Web built (T-PRL P1 stage 3, 2026-12-15): "Enviar a revisión" for the preparer of a draft; the run shows "En revisión". RUN-3 (2026-12-20): the submission refuses a run stale against an entry (`PRL_RUN_ENTRIES_CHANGED`) or a permission withdrawn (`PRL_CONCEPT_NOT_ALLOWED`) and freezes the entries (`MonthlyEntryService.requireCurrent`, `requireAllowed`, `freeze`; the savers are makers); TC-PRL-021-24..26. **V338 HR-4 (designed 2026-12-20):** the annex frozen at the submission (UC-PRL-126; BR-PRL-081); to build: the migration `prl_run_annex`, `PersonnelAnnexService.freeze` and its one call in `PayrollRunService.submit`; TC-PRL-126-01, 07, 08. Web built 2026-12-21 (`run-page.ts`, `operator-rules.ts` `submitBlock`/`submitBody`): for a draft `ORDINARIA` run or an `ANTICIPO` the preparer ticks "He revisado el reporte del operador" (`operator-checked`) and "Enviar" sends `{operatorReportId, checked: true}`; the box and the button wait for the cards saved and current, a current report the sender generated and unchecked (`operator-hint` names which is missing); E15..E17 show their messages (`PRL_CARDS_UNSAVED` names the employees). Every e2e spec that submits such a run makes the check first (`support/operator.ts`, TC-PRL-092-14 on screen).

**Implementation Status (V338 HR-4):** Built 2026-12-20 (backend, stage 1): `PersonnelAnnexes.freeze` right after the status update to `EN_REVISION` (an `ORDINARIA` run or an `ANTICIPO` only; the submission number is the run's highest plus one, under the run's lock); audit `payroll_run.annex_freeze`; TC-PRL-126-01, 126-07, 126-08.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/runs/{id}/submit` with `If-Match` |
| 2 | System | Locks the period, then the run; refuses a run whose employees have a pending change or document (P3); locks the employees' records in id order, refuses unverified transfer details (RUN-1), and writes the recipients' snapshot and the makers; opens the round of two steps; notes the editors (the preparer, the period's validator and the makers); updates the status; for an `ORDINARIA` run or an `ANTICIPO` freezes the personnel annex (HR-4, UC-PRL-126) |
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

**E6: A recipient's bank details are not verified** (at Step 2) `PRL_BANK_NOT_VERIFIED` (BR-PRL-051, BR-SUP-023)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An employee paid by transfer (every employee of an `ANTICIPO` run) has no verified bank details: `422`, `params.employees` (their codes, at most 100); nothing written, the run stays `BORRADOR` |


**E7: (retired, V338 HR-2 stage 2a, 2026-12-20)** HR-1's stopgap `PRL_RUN_MOVEMENTS_CHANGED` (a movement of the fortnight changed after the run was computed) is replaced by E9; its code stays in the registry marked retired and is never raised or reused.

**E9: The personnel control is not confirmed, or the run's roster moved** (at Step 2) `PRL_PERSONNEL_NOT_CONFIRMED` (BR-PRL-076, BR-PRL-030)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Only for an `ORDINARIA` run or an `ANTICIPO` (BR-PRL-076; a benefit or a complementary run is outside the gate): the control of the run's period and frequency is not confirmed on the roster as it stands, or the roster the run was computed on is no longer the fortnight's. `409`, `params.reason` (`DECLARATION_MISSING`, `DECLARATION_STALE`, `HR_PENDING`, `NOT_CONFIRMED`, or `ROSTER_CHANGED`: the control's roster moved since its confirmation, or the run's stored fingerprint differs from the roster now, however many times HR declared and confirmed in between) and `params.kinds`; nothing written, the run stays `BORRADOR`. A movement registered, corrected (also out of the fortnight) or withdrawn after the confirmation turns the kind's declaration stale; a movement draft or a pending file change of the staff is `HR_PENDING`. The preparer has HR declare and confirm again (UC-PRL-110, UC-PRL-111), then recomputes (UC-PRL-020) and submits again |

**E8: The cut is not ready** (at Step 2) `PRL_ADVANCE_LOAD_UNCONFIRMED`, `PRL_ADVANCE_OVER_CEILING`, `PRL_ADVANCE_EXCESS_UNCONFIRMED`, `PRL_ADVANCE_MONTH_UNCONFIRMED`, `PRL_ADVANCE_ZERO_UNCONFIRMED`, `PRL_ADVANCE_ACCOUNT_INVALID` (BR-PRL-054, BR-PRL-055)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An `ANTICIPO` run whose cut fails a check above, in that order: `409` for the load, `422` for the others, `params.employees` or `params.field`; nothing is written and the run stays `BORRADOR` |

**E10: A monthly entry changed after the run was computed** (at Step 2) `PRL_RUN_ENTRIES_CHANGED` (BR-PRL-057)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Only for an `ORDINARIA` run of a `Q2` or `MES` period: a monthly entry of the period for a file of the run's frequency (UC-PRL-095, UC-PRL-087) was saved or discarded after the run's last computation (`payroll_run.computed_at` against the entry's `saved_at`, which only a save or a discard sets: the run's own freeze, integration and thaw never move it): `409`, `params.employees` (the codes, at most 100); the run is recomputed first. Nothing is written |

**E11: An entry or a line the file does not allow** (at Step 2) `PRL_CONCEPT_NOT_ALLOWED` (BR-PRL-057, BR-PRL-070)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Only for an `ORDINARIA` run: a run line `HORAS_EXTRA` of a `SALARIO_FIJO` file with the overtime permission off, or `INCENTIVO_PRODUCTIVIDAD` of a file with the productivity permission off (the permission was withdrawn after the entry or the standing concept): `422`, `params.concept`, `params.employees`. Nothing is written |

**E12: A deduction or an ISR entry changed after the run was computed** (at Step 2) `PRL_DEDUCTION_CHANGED` (BR-PRL-058, BR-PRL-060, BR-PRL-061)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Only for an `ORDINARIA` run of a `Q2` or `MES` period: a deduction row (UC-PRL-088) or an ISR entry (UC-PRL-089) of the run was saved after the run's last computation (`saved_at` against `payroll_run.computed_at`; a removal is a save, the row stays as a tombstone of defaults; the ISR's `estimated`, written by a recomputation, never moves `saved_at`): `409`, `params.employees` (the codes, at most 100); the run is recomputed first. Nothing is written |

**E13: An `OPERADOR` file with no ISR entry** (at Step 2) `PRL_ISR_ENTRY_MISSING` (BR-PRL-061)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Only for an `ORDINARIA` run of a `Q2` or `MES` period (the month's close): a file of the run whose `isr_method` is `OPERADOR` has no entry of mode `OPERADOR` (UC-PRL-089): `422`, `params.employees` (the codes, at most 100). Nothing is written |

**E14: A salary advance due with no decision** (at Step 2) `PRL_SALARY_ADVANCE_UNDECIDED` (BR-PRL-059)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Only for an `ORDINARIA` run of a `Q2` or `MES` period with a `SalaryAdvances` implementation wired: an employee of the run has a salary advance that is confirmed, due by the month's end, not claimed by another live run, and has no decision of this run (UC-PRL-088, UC-PRL-090): `422`, `params.employees` (the codes, at most 100). Nothing is written |

**E15: A card is unsaved or stale** (at Step 2, RUN-5 gate) `PRL_CARDS_UNSAVED` (BR-PRL-062)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409`, `params.employees` (the codes, at most 100) of the employees of a `MES` or `Q2` `ORDINARIA` run with no card or a stale one; nothing written (TC-PRL-091-11, 091-12) |

**E16: The report is stale** (at Step 2, RUN-5 gate) `PRL_OPERATOR_REPORT_STALE` (BR-PRL-062)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409`, `params.reason`: `SUPERSEDED` (the named report is not the run's latest revision or belongs to another run), `CHANGED` (its stamp is not the stamp now), `ALREADY_CHECKED` (an earlier submission checked it); nothing written (TC-PRL-092-11) |

**E17: The report is not checked** (at Step 2, RUN-5 gate) `PRL_OPERATOR_REPORT_NOT_CHECKED` (BR-PRL-062)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422`, `params.reason`: `NO_REPORT` (no body or no `operatorReportId`), `NOT_CONFIRMED` (`checked` is not `true`), `OTHER_AUTHOR` (the report was generated by another user than the submitter); nothing written (TC-PRL-092-10) |

**A-entries: The submission freezes the entries** (at Step 5): the monthly entries of the run's period and frequency that are `BORRADOR` and whose file the run pays (it has a line) become `EN_PLANILLA` with the run's id; an entry of a file the roster leaves out stays a draft, and the database refuses to freeze one into a run with no line of its file; their savers are makers of the run (`payroll_run_maker.source` `MONTHLY_ENTRY`, BR-PRL-053).

#### API Endpoint

`POST /api/v1/payroll/runs/{id}/submit`: synchronous, body `{"operatorReportId": "<uuid>", "checked": true}` for an `ORDINARIA` run or an `ANTICIPO` (RUN-5; both fields optional on the wire, what a missing one means is E17), none for any other kind. **`If-Match` required.**

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `PRL_RUN_STATUS_INVALID` (409), `PRL_ENTRY_TOO_LARGE` (422), `PRL_CHANGES_PENDING` (409), `PRL_BANK_NOT_VERIFIED` (422), `PRL_PERSONNEL_NOT_CONFIRMED` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `PRL_ADVANCE_LOAD_UNCONFIRMED` (409), `PRL_ADVANCE_OVER_CEILING` (422), `PRL_ADVANCE_EXCESS_UNCONFIRMED` (422), `PRL_ADVANCE_MONTH_UNCONFIRMED` (422), `PRL_ADVANCE_ZERO_UNCONFIRMED` (422), `PRL_ADVANCE_ACCOUNT_INVALID` (422), `PRL_RUN_ENTRIES_CHANGED` (409), `PRL_CONCEPT_NOT_ALLOWED` (422), `PRL_DEDUCTION_CHANGED` (409), `PRL_ISR_ENTRY_MISSING` (422), `PRL_SALARY_ADVANCE_UNDECIDED` (422); RUN-5 gate: `PRL_CARDS_UNSAVED` (409), `PRL_OPERATOR_REPORT_STALE` (409), `PRL_OPERATOR_REPORT_NOT_CHECKED` (422).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-021-01 | Submitted | A draft run | Submit | `200` | `EN_REVISION`; a round `OPEN` of two steps holding the `SUBMIT` step; the preparer and the period's validator noted as editors | api |
| TC-PRL-021-02 | Twice | A submitted run | Submit | `409` | | api |
| TC-PRL-021-03 | A pending change refuses the submission (T-PRL P3) | A draft run; one employee with a commission `PENDIENTE` from the period's month, one with a raise `PENDIENTE` dated after the period's end | Submit; approve the commission; submit again | `409`, then `200` | `PRL_CHANGES_PENDING` with `params.employees` naming the first employee only; the run `BORRADOR` and no round opened after the first; `EN_REVISION` after the second | api |
| TC-PRL-021-04 | A pending document refuses it (T-PRL P3) | A draft run; a suspension `PENDIENTE` overlapping the period for one employee; a contract `PENDIENTE` dated in another month | Submit; reject the suspension; submit again | `409`, then `200` | `PRL_CHANGES_PENDING` with that employee's code; the contract of another month does not block; a document stuck on a `VALIDADO` period is cleared by its rejection | api |
| TC-PRL-021-05 | On screen (T-PRL P3) | Human resources; a draft run and a file with a pending change | "Enviar a revisión" | The dialog names the file; after the change is decided the run is sent | | e2e |
| TC-PRL-021-06 | The snapshot is taken | A draft run with two transfer employees (details verified) and one cheque employee | Submit | `200` | `payroll_run_recipient` holds three rows with the method, the bank details of the transfer ones (none for the cheque) and the net; the cheque employee needs no verified details | api |
| TC-PRL-021-07 | Unverified transfer details are refused here | One employee paid by transfer with unverified details; an `ANTICIPO` run with a cheque-method employee unverified | Submit each | `422`, `422` | `PRL_BANK_NOT_VERIFIED` with `params.employees`; nothing written; the run `BORRADOR` | api |
| TC-PRL-021-08 | The makers are recorded and barred | A draft run with a pay change taking effect in its period proposed by user X | Submit; X reviews; the reviewer approves | `200`, `422`, `200` | `payroll_run_maker` rows `PREPARER` and `PAY_CHANGE`; X is barred from the review by the engine (`APR_SEGREGATION_OF_DUTIES`, `params.role` `EDITOR`) | api |
| TC-PRL-021-09 | A recomputation replaces the snapshot and the makers | A draft with a snapshot; the employee's bank details change; recompute and submit again | Recompute, submit | `200` | The new snapshot has the new details | api |
| TC-PRL-021-10 | The database proves the snapshot | The owner role inserts a recipient with a cheque and bank details, a transfer with none, or two rows for one employee; updates a row | Write each | Refused with the constraint's own text | `payroll_run_recipient`'s checks and its append-only guard | api |
| TC-PRL-021-11 | A Baja recorded after the confirmation refuses the submission until the control is confirmed again and the run recomputed (rewritten, V338 HR-2 stage 2a; was the stopgap) | A prepared draft of a monthly file; a Baja then recorded for it | Submit; declare and confirm again, submit; recompute, submit | `409` `PRL_PERSONNEL_NOT_CONFIRMED` `DECLARATION_STALE` with `params.kinds` `BAJA`; then `409` `ROSTER_CHANGED` (the run's fingerprint is the old roster's); then `200` and the leaver's lines pay to the Baja's date | The draft stays `BORRADOR` after each refusal | api |
| TC-PRL-021-12 | A draft and a withdrawal after the confirmation (rewritten; was the stopgap) | A prepared draft read a registered Baja; a draft Baja saved for another file; the Baja then withdrawn | Submit; discard the draft; submit; recompute, submit | `409` `HR_PENDING` (kinds `BAJA`) while the draft stands; `409` `DECLARATION_STALE` after the withdrawal; then the recomputation pays the file the whole month and the run is submitted | A draft never reaches the roster but blocks the control | api |
| TC-PRL-021-13 | A benefit run is outside the gate | A prepared aguinaldo run; a registered movement of the period changed after it (written by the owner: the API shuts the period once the ordinary run leaves its draft) | Submit | `200` | Only `ORDINARIA` runs and `ANTICIPO` runs are gated; no control is read | api |
| TC-PRL-021-14 | A Baja corrected out of the fortnight after the confirmation (rewritten; was the stopgap) | A prepared monthly draft read a registered Baja; the Baja then corrected to a date of the next fortnight | Submit; declare and confirm again, recompute, submit | `409` `DECLARATION_STALE` (the kind's list changed); after the recomputation `200` and the file is paid the whole fortnight | The movement now sits in another period | api |
| TC-PRL-021-15 | An Alta corrected to another frequency (rewritten; was the stopgap) | A prepared draft of a fortnightly frequency read a registered Alta; the Alta then corrected so that its file takes the monthly frequency | Submit; confirm again, recompute, submit | `409` `DECLARATION_STALE` / `ROSTER_CHANGED`; `200` after the recomputation | The hire leaves the fortnightly roster | api |
| TC-PRL-021-16 | The advance's cut is checked at the submission (RUN-2) | A draft advance | Submit with no seal; seal and submit with an amount above the 15th's, then with the excess confirmed | `409`, `422`, `200` | `PRL_ADVANCE_LOAD_UNCONFIRMED`; `PRL_ADVANCE_EXCESS_UNCONFIRMED` naming the file; then `EN_REVISION` (TC-PRL-081-03, TC-PRL-082-01, TC-PRL-081-05, TC-PRL-081-06 cover the rest) | api |
| TC-PRL-021-17 | A file's salary changed after the confirmation changes the roster | A prepared draft; an approved raise taking effect inside the period after the control was confirmed | Submit; confirm again, submit; recompute, submit | `409` `ROSTER_CHANGED` twice (the control's, then the run's own); `200` | The fingerprint covers each file's salary in force | api |
| TC-PRL-021-18 | A pending file change of the staff | A prepared draft; a `PENDIENTE` file change of one of its files proposed after the confirmation | Submit; decide the request, confirm again, recompute, submit | `409` `HR_PENDING`; then `200` | The pending change of a file blocks the confirmation (BR-PRL-076) | api |
| TC-PRL-021-19 | The gate at the submission, each reason | A prepared draft on a confirmed control; then a raise, a pending file change and a corrected movement, each in its turn | Submit | `409` `PRL_PERSONNEL_NOT_CONFIRMED` with `ROSTER_CHANGED`, `HR_PENDING`, `DECLARATION_STALE` | The run stays `BORRADOR` | api |
| TC-PRL-021-20 | A Baja corrected inside the fortnight, the person still in it | A prepared monthly draft read a registered Baja of the 12th; the Baja corrected to the 20th | Submit; confirm the control again; submit; recompute; submit | `409` `PRL_PERSONNEL_NOT_CONFIRMED`; `409` `ROSTER_CHANGED`; `200` (the leaver's `SALARIO` 160 091, then 266 819); `200` | The projected termination date is in the fingerprint | api |
| TC-PRL-021-21 | A suspension's span changed (its revision unchanged) | A prepared monthly draft with a suspension of the 10th to the 20th with an adjustment of 110 000; its end moved to the 25th by the owner | As TC-PRL-021-20 | The same sequence | The suspension's dates are in the fingerprint | api |
| TC-PRL-021-22 | A suspension's salary adjustment changed (its revision unchanged) | The same draft; the adjustment changed to 55 000 by the owner | As TC-PRL-021-20 | The same sequence; `AUSENCIA` -110 000, then -55 000 | The adjustment is in the fingerprint | api |
| TC-PRL-021-23 | A suspension's start corrected moves the leaver's pay end (HR-2c) | A monthly draft: a leaver on the 20th with a suspension from the 10th to the 30th (paid the 1st to the 9th, 120 068); the suspension's start moved to the 12th by the owner | Submit; confirm the control again; submit; recompute; submit | `409` `PRL_PERSONNEL_NOT_CONFIRMED`; `409` `ROSTER_CHANGED`; `200` (`SALARIO` 146 750, the 1st to the 11th); `200` | The projected termination (the pay end) and the suspension's line are in the fingerprint | api |
| TC-PRL-021-24 | A monthly entry saved or discarded after the computation trips the check, and a recomputation clears it | A prepared monthly draft | Save an entry; submit; recompute; discard it; submit; recompute; submit | `409` `PRL_RUN_ENTRIES_CHANGED` with the code; `200`; `409`; `200` | Nothing written by the refused calls; the entries read are the ones at the recomputation | api |
| TC-PRL-021-25 | The submission freezes the entries and makes their savers makers | A draft with an entry saved by another user | Submit; then a save; then the saver reviews | `200` and the entry `EN_PLANILLA`; `409` `PRL_MONTHLY_ENTRY_FROZEN`; `422` `APR_SEGREGATION_OF_DUTIES` (`EDITOR`) | A `payroll_run_maker` row of source `MONTHLY_ENTRY` | api |
| TC-PRL-021-26 | A permission withdrawn after the entry refuses the submission | An entry with hours; the file's overtime permission set off by the owner | Submit | `422` `PRL_CONCEPT_NOT_ALLOWED` | `params.concept` `HORAS_EXTRA` | api |
| TC-PRL-021-27 | The saver of an entry is barred, an administrator too, and a return keeps the bar | A quincenal month with guards and a fixed-salary file whose entry is saved by a person holding every payroll permission; a held case of a guard | Submit and review; the saver approves; a return and a new submission; the saver approves again; the approver approves; the saver releases the case | `422` `APR_SEGREGATION_OF_DUTIES` (`EDITOR`) twice; `422` `PRL_MAKER_NOT_INDEPENDENT` (`RELEASER`, source `MONTHLY_ENTRY`) | The entry is `BORRADOR` after the return and `EN_PLANILLA` after the second submission; another person releases the case (BR-PRL-053, BR-PRL-057) | api |
| TC-PRL-021-28 | An entry of a file the roster leaves out is not frozen or integrated while unpaid | Two fortnightly fixed-salary files with an entry each, saved by two people; the second file's hire moved after the cut-off (the owner's correction) | Prepare; submit and approve; the owner freezes the second entry into the run | The run has one employee; `23514` for the owner's freeze | The paid file's entry is `INTEGRADA`, the other's stays `BORRADOR` with no run; the second saver is no maker; the paid total is 10 000 and 0 (BR-PRL-057) | api |

---
| TC-PRL-021-29 | A deduction or an ISR entry changed after the computation trips the check; an `OPERADOR` file with no entry is refused | A prepared monthly draft | Save a deduction; submit; recompute; submit; (an `OPERADOR` file) submit with no entry | `409` `PRL_DEDUCTION_CHANGED` with `params.employees`; `200`; `422` `PRL_ISR_ENTRY_MISSING` | A reset to the defaults after the computation is a change too | api |
| TC-PRL-021-30 | A salary advance due with no decision refuses the submission; one changed after the computation too | A settlement with two employees, each with an advance due | Submit; decide one; submit; recompute; submit; defer the other; recompute; change a decision through the seam; submit | `422` `PRL_SALARY_ADVANCE_UNDECIDED` with `params.employees`; `409` `PRL_DEDUCTION_CHANGED`; `200` | The line copies the advance's id, number and account; a save once the run is submitted is refused | api |
| TC-PRL-021-31 | A card saver, replaced or not, is barred from the approval and a held case, an administrator too | A run with a card saved by X, then taken over by Y, both holding every payroll permission; the submitter's own cards replace the rest | Submit; review; mark a case; X and Y approve; approve; answer; X and Y release | `422` `APR_SEGREGATION_OF_DUTIES` (`EDITOR`) each; `200`; `422` `PRL_MAKER_NOT_INDEPENDENT` (`RELEASER`, source `CARD`) each | BR-PRL-053: the savers are makers whoever else saved the card after them | api |
| TC-PRL-021-32 | The generator of the report, when another prepared the run, is barred the same way | A run submitted by a user who did not prepare it, holding every payroll permission | Submit; review; mark a case; the submitter approves; releases | `422` `APR_SEGREGATION_OF_DUTIES`; `422` `PRL_MAKER_NOT_INDEPENDENT` (`RELEASER`) | One `payroll_run_maker` row of source `OPERATOR_REPORT`, the submitter's | api |
