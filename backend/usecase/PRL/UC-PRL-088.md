### UC-PRL-088: Record an employee's deductions in a settlement (judicial, loan and fee overrides, salary advances)

**Goal:** The preparer states, for one employee of the month's closing run, the judicial amount with its court order, the month's override of the loan's instalment and of the association fee, and which salary advance is discounted or deferred.

**Description:** T-PRL-RUN RUN-4 (2026-12-20; V338:Q7, V3-C6, C7, C8; V338 L35152-L35219; BR-PRL-058, BR-PRL-059, BR-PRL-060). The *settlement* is the `ORDINARIA` run of a `Q2` or `MES` period. One row per run and file (`payroll_run_deduction`) holds the judicial amount and its court order, the loan's instalment and its document reference, and the fee's mode (`TASA`, `MONTO`, `NINGUNA` or none) with its amount and authorisation. The salary advances are not stored by payroll: their decisions (`DESCONTAR` or `DIFERIR` with a reason) are T-TRE's rows, written through `SalaryAdvances.decide`, which replaces the run's whole set; this use case therefore **locks the run `FOR NO KEY UPDATE` before `decide`, reads the run's current decisions through `open(the run's employees, runId)`, replaces only this employee's, and sends exactly what `open` returned** (an advance id `open` did not return for the employee is refused). A change after the computation leaves the run stale: the submission and the approval refuse it (`PRL_DEDUCTION_CHANGED`) until it is recomputed. Whoever saves a deduction, an override or a decision is recorded as a maker of the run (`payroll_run_maker`, source `DEDUCTION`, BR-PRL-053): that person can neither approve the run nor release a held case of it. A recomputation after a return decides again, without them, for an employee the run no longer pays. Built in two stages: without the advances, then with them through T-TRE's seam.

| Field | Value |
|---|---|
| Primary Actor | Human resources (`payroll.prepare`) |
| Trigger | "Descuentos" on an employee of the draft settlement |

**Preconditions:** Permission `payroll.prepare`; the run is an `ORDINARIA` run of a `Q2` or `MES` period, `BORRADOR`; the employee is one of the run's.

**Postconditions (Success):** The employee's row is stored; the decisions of the advances are T-TRE's; an `audit_event` `payroll_run.deductions`.

**Rules:** BR-PRL-058, BR-PRL-059, BR-PRL-060, BR-PRL-026

**Prototype:** V338 `PayrollGT` L35152, L35198-L35219, L35255-L35259 (judicial, loan, fee, advance).

**Implementation Status:** Built (T-PRL-RUN RUN-4, 2026-12-20). **Stage 3, the screen:** the "Descuentos del mes" panel of the run's page (`web/projects/areas/payroll/src/runs/run-deductions.ts`, `bba-run-deductions-panel`, with `deduction-dialog.ts` and `deduction-rules.ts`): per employee the judicial, loan, fee and ISR the run's lines hold, the advances' standing, and "Descuentos" on a draft by whoever holds `payroll.prepare`; the dialog saves the whole row and the decision on each advance listed by UC-PRL-090 (`DESCONTAR`, or `DIFERIR` with its reason; none refuses the submission). A save replaces the whole row, so the dialog starts from the row the run stores (UC-PRL-127, read with the panel), whole after a reload too; TC-PRL-088-12 (`web/e2e/payroll.runs.spec.ts`). **Stages 1 and 2 (backend):** the advances (`advances` in the body, `RunDeductionService.decide` through `SalaryAdvances`, `PRL_SALARY_ADVANCE_REFUSED`, the line `ANTICIPO_EXTRAORDINARIO`, the NOM credit to the stored account, `settle` at the payment, `release` at discard and void, `unsettle` at void; tests `RunSalaryAdvanceApiTest` in `purchasing`, which owns the advance, TC-PRL-088-08..10) and, in stage 1, the judicial deduction, the fee and loan overrides: `RunDeductionService.saveDeductions`, `RunDeductionController`, `RunDeductionChecks`, migration `V20261219062100__prl_run_deductions` (`payroll_run_deduction`, its guard); TC-PRL-088-01..07, 088-11, 088-13.

**Implementation Status (GEN-11):** Web 2026-12-22: the conflict step of the errors (`web/projects/areas/payroll/src/conflict/`). Another person's save of the same row is caught by the row's own version (`expectedRowVersion` in, `rowVersion` out; `RunDeductionService.rowCheck`; TC-PRL-088-24..29).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `PUT /api/v1/payroll/runs/{id}/deductions/{employeeId}` with `{judicialAmount, courtOrder?, loanAmount?, loanReference?, feeMode?, feeAmount?, feeReference?, advances: [{advanceId, decision, reason?}], expectedRowVersion}` and the run's `If-Match` |
| 2 | System | Holds the period and the run `FOR NO KEY UPDATE` (RUN-1's order), checks the run is a `BORRADOR` settlement and the run's version (E2, E3); then, before anything is decided or written, that the version of the employee's stored row is `expectedRowVersion`, 0 meaning no row (E3) |
| 3 | System | Checks the amounts and the references (E4); a loan amount above the loan's balance is refused (E5) |
| 4 | System | Replaces the employee's row and raises its version by one (a change of the decisions alone too; a save that changes nothing keeps it); moves the row's `saved_at` after the lock (the run is stale against it). The run's version does not move |
| 5 | System | With advances sent: reads `open(the run's employees, runId)`, replaces this employee's decisions with the ones sent (each id must be one `open` returned for the employee, E6) and calls `decide(runId, runNumber, monthEnd, the whole set, actor)`; a refusal answers E7 and rolls back |
| 6 | System | Writes the audit event; answers `200` with the run's deductions of the employee, the row's `rowVersion` (0 when nothing is stored) and the version of the run |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` |

**E2: The run is not a draft settlement** (at Step 2) `PRL_RUN_STATUS_INVALID` (BR-PRL-030)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409`; nothing written |

**E3: Stale, unknown** (at Step 2) `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` (the run's `If-Match` is stale, or `expectedRowVersion` is not the stored row's version, `params.current` that version; nothing written, even when the body equals the row), `428`, `404` (a run of another company, an employee that is not in the run) |
| 2 | Web | The answer never overwrites by itself (GEN-9, GEN-11, case 2; two versions are sent, the run's `If-Match` and the row's `expectedRowVersion`): the dialog reads the run's stored deductions (UC-PRL-127) and the salary advances (UC-PRL-090) again and takes both versions from that read. Another employee's save is no conflict; after a recomputation this employee's data did not move: it says so and "Guardar" saves. This employee's data moved: it lists those fields, "Guardado ahora" against "Lo que usted guardará", offers "Usar lo guardado", and only "Sobrescribir" writes over them. A read that fails keeps the old versions |

**E4: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-PRL-058, BR-PRL-060)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` field errors: an amount out of 0 to Q1,000,000.00; a court order, loan reference or fee reference outside 3 to 120 characters when an amount or an override is set; `feeMode` unknown; `feeAmount` with a mode other than `MONTO`; a reason outside 3 to 200 characters on a `DIFERIR`; `expectedRowVersion` absent (`REQUIRED`) or below 0 |

**E5: A loan amount above the balance** (at Step 3) `PRL_LOAN_OVERRIDE_INVALID` (BR-PRL-060)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422`, `params.balance`; nothing written |

**E6: An advance that is not open for the employee** (at Step 5) `PRL_SALARY_ADVANCE_REFUSED` (BR-PRL-059)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422`, `params.advances` (the ids), `params.reason` `NOT_OPEN`; nothing written |

**E7: T-TRE refuses a decision** (at Step 5) `PRL_SALARY_ADVANCE_REFUSED` (BR-PRL-059)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422`, `params.advances`, `params.reason` one of `NOT_OPEN`, `NOT_CONFIRMED`, `NOT_DUE`, `CLAIMED`; the transaction rolls back, so no row of this call stays |

#### Alternative Flows

**A1: The default** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A row with no judicial amount, no override and no advance is kept as a tombstone of defaults, never deleted (its `saved_at` is what the staleness check compares, so a removal after the computation is a change, `PRL_DEDUCTION_CHANGED`): the standing loan and fee and the due advances' absent decisions apply. A save that changes nothing (a first save of the defaults, or the same values) writes nothing and no audit event |

**A2: Without the salary-advance seam** (at Step 5)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | With no implementation of `SalaryAdvances` wired payroll sees no advances: `advances` must be empty (E6 otherwise) |

#### API Endpoint

`PUT /api/v1/payroll/runs/{id}/deductions/{employeeId}`: synchronous, `If-Match` the run's version, and `expectedRowVersion` in the body for the employee's row (`API_CONVENTIONS.md`, section 7).

**Error codes:** `VALIDATION_FAILED` (400), `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404), `PRL_RUN_STATUS_INVALID` (409), `VERSION_CONFLICT` (412), `PRL_LOAN_OVERRIDE_INVALID` (422), `PRL_SALARY_ADVANCE_REFUSED` (422), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-088-01 | A judicial deduction on its own role | A draft `MES` settlement, a file with a net of Q4,000 | Q500.00 with its court order; recompute; approve and pay | `200`; the run's line `RETENCION_JUDICIAL` of 50 000, after the advance | The NOM credits `JUDICIAL_WITHHOLDINGS_PAYABLE`, not `ISR_SALARIES_WITHHELD` or IRTRA's account; the net is lowered by it; one audit event | api |
| TC-PRL-088-02 | The fee at 3 % and as an amount | A file with a standing fee | `TASA`; `MONTO` Q75.00; `NINGUNA`, each with its reference | `200` | The fee line is 300 bp of the salary after absences, half up; the amount; none; the standing fee unchanged | api |
| TC-PRL-088-03 | A loan override | A file with a loan of balance Q1,000.00 | An instalment of the whole balance; then 0; then Q1,000.01 | `200`; `200`; `422` `PRL_LOAN_OVERRIDE_INVALID` | The loan is lowered by the paid lot only (BR-PRL-046); `params.balance` | api |
| TC-PRL-088-04 | The body | The same | A judicial amount with no court order; a court order of 2 characters; a negative amount | `400` with the field errors | Nothing written | api |
| TC-PRL-088-05 | The run is not a draft | A submitted run | A save | `409` `PRL_RUN_STATUS_INVALID` | The row unchanged | api |
| TC-PRL-088-06 | A change after the computation | A computed run; a deduction saved afterwards | Submit; recompute; submit | `409` `PRL_DEDUCTION_CHANGED`; `200` | The second submission passes | api |
| TC-PRL-088-07 | A net that goes negative | A judicial amount above what is left of the pay | Recompute | `422` `PRL_NET_NEGATIVE` | Nothing written by the recomputation | api |
| TC-PRL-088-08 | The first recovering run does not trip the book check | A paid salary advance of Q1,000.00 on `ADVANCES`, discounted whole; a fortnight advance of the same month | Approve and pay the lot | `200`; the lot posts | No `PRL_ADVANCE_UNRECONCILED`; the NOM credits the advance's stored account with `ANTICIPO_EXTRAORDINARIO`, which the reconciliation (UC-PRL-084) subtracts per account | api |
| TC-PRL-088-09 | Discounted, deferred, refused | An advance due; another not due; one claimed by another live run | `DESCONTAR`; `DIFERIR` with a reason; the others | `200`; `200`; `422` `PRL_SALARY_ADVANCE_REFUSED` | The decisions are T-TRE's rows; `decide` got exactly what `open` returned with this employee's replaced; the refusal's `reason` and ids | api |
| TC-PRL-088-10 | Two employees save at once | Two employees of one run | Two saves in parallel | Both `200` in turn | The second waits for the run's lock; neither loses the other's decision | api |
| TC-PRL-088-11 | Another company's run or employee; no permission | Two companies | Each | `404`; `403` | Nothing written | api |
| TC-PRL-088-12 | On screen | A draft settlement | "Descuentos" of an employee: a judicial amount and its order, a fee override | The row shows the deductions; the totals change after "Recalcular" | | e2e |

---
| TC-PRL-088-13 | The database proves the row | A draft settlement; a file with a line and one without | Direct writes by the owner: a row for the file with no line; a second row of one file; a court order with no amount; a `saved_at` that does not move forward; any write once the run is submitted | `23514` (a duplicate `23505`) | The guard `payroll_run_deduction_guard` and the checks refuse each | api |
| TC-PRL-088-14 | A held employee's advance is settled by its own lot | Two employees with a discounted advance each, one held; the decision of the held one saved by a third person | Approve (by the saver: refused), approve; pay the first lot; answer; release (by the saver: refused; with the case's advance account altered: refused); release; pay the complementary lot; void it | `422` `PRL_MAKER_NOT_INDEPENDENT`; the first payment settles one advance only; `500` for the altered line; the second settles the other; the void opens that one again | The books on the advance's account: 100,000, then 0, then 100,000 | api |
| TC-PRL-088-15 | A held Alta withdrawn frees the employee's decision | A settlement of two employees with a discounted advance each, B's Alta registered in the month and held, the first lot paid | Void and return with the case open; answer `RETIRAR_ALTA`; release | `409` `PRL_CASES_OPEN` for the void and the return; the release `200` | A's decision `LIQUIDADA`, B's `LIBERADA`, B's advance `PAGADO` and offered with no claim, no case line, the run `PAGADA`, the books: B's advance still on the account | api |
| TC-PRL-088-16 | A zero-net run | One employee whose judicial deduction takes what the advance leaves | Approve; void | `CERRADA`; the entry credits the advance's account and `RETENCION_JUDICIAL`'s own; void: the advance `PAGADO`, the decision `LIBERADA` | The books on both accounts | api |
| TC-PRL-088-17 | A zero lot of a held employee | A held employee whose net is 0 after the advance | Release after the first lot is paid | The zero lot posts and settles the advance | The books on the advance's account: 0 | api |
| TC-PRL-088-18 | A roster that drops an employee after a return | A returned draft with two decisions | The employee leaves the roster; the control is confirmed again; recompute | The dropped employee's decision `LIBERADA`, the other stands; the run is sent again | No `ANTICIPO_EXTRAORDINARIO` line of the dropped employee | api |
| TC-PRL-088-19 | The void of an approved run frees the decisions | An approved run with a discounted advance, unpaid; another with its payment voided | Void the run | `200`; the decisions `LIBERADA`, the advance `PAGADO` | The books on the advance's account: 100,000 | api |
| TC-PRL-088-20 | A held case answered `SUELDO_ANTERIOR` keeps the advance line | A held employee with a discounted advance and a salary change in the month; the first lot paid | Answer `SUELDO_ANTERIOR`; release; pay the complementary lot; a second line of the same advance in the case | `200`; the case's lines carry the advance whole; the decision `LIQUIDADA` by the complementary lot; a duplicate line `23505` | The advance `LIQUIDADO`; the books: 0 on its account | api |
| TC-PRL-088-21 | A held case answered `RETIRAR_BAJA` keeps the advance line | The same, with the employee's Baja registered in the month | Answer `RETIRAR_BAJA`; release; pay the complementary lot | `200`; the decision `LIQUIDADA` | The advance `LIQUIDADO`; the books: 0 on its account | api |
| TC-PRL-088-22 | A lot with a live discount of its employee and no line for it is refused | An approved settlement; another advance of the same employee given a live `DESCONTAR` decision of the run as the owner | The lot's proof (`payroll_lot_agrees`) | Passes before; refused after, with `check_violation` | The text: each live discount has exactly one line in the lot | db |
| TC-PRL-088-23 | Saved by another while editing (GEN-11) | A draft settlement; the dialog open | Another employee's row saved, then Guardar; the run recomputed, then Guardar; the same employee's row saved, then Guardar | Saved with no notice; "los de este empleado no cambiaron", saved on the next press; then the table and "Sobrescribir" | Nothing written by a refused press | e2e |
| TC-PRL-088-24 | Two people who saw no row | A draft settlement | Two saves with the run's version and `expectedRowVersion` 0 | `200`; `412` | The row, the audit events and the makers unchanged | api |
| TC-PRL-088-25 | Two people who saw the same row | A stored row | Two saves from one row version, also with the stored values; then an unchanged save with the version answered | `412`; `200` | Nothing written by a refused save; an unchanged save keeps the version; the run's version does not move | api |
| TC-PRL-088-26 | No false conflict | Two employees | Both rows and one ISR entry saved from the same read | `200` each | | api |
| TC-PRL-088-27 | Another preparer; a reopened period | A draft settlement | Another holder of `payroll.prepare` saves; the period is reopened and the row saved | `200` | | api |
| TC-PRL-088-28 | No row version | A draft settlement | A body without `expectedRowVersion`, and with -1 | `400`, `REQUIRED` | Nothing written | api |
| TC-PRL-088-29 | A stale save and the advances | A row with a discounted advance | A deferral from row version 0; then from the row's | `412`; `200` | The decision unchanged, then the row's version up with the decision alone | api |
