### UC-PRL-025: Void an approved run with no paid lot, or a closed one

**Goal:** Gerencia undoes an approved or closed run before it is paid.

**Description:** Slice 20d, revised by T-PRL P1 (R-39; built 2026-12-14). While `APROBADA` or `CERRADA` and unpaid, by a holder of `payroll.void` who is neither the run's closer (the recorder of its entry, BR-APR-007) nor its preparer, with a reason. A `CERRADA` run: `Postings.voidFor` reverses its entry (BR-JRN-019) (slice 20f's release of the store deductions was removed by V270 slice A3: a run deducts nothing from the store credit). **T-PRL P3 (R-43; built 2026-12-15).** The void of a `CERRADA` run also restores the balance of each loan the close lowered, by the amount of the run's `PRESTAMO_ABONO` line of its employee (a `SALDADO` loan whose balance rises above 0 is `ACTIVO` again), and the `payroll_loan.update` audit event records each; the loans are locked in id order after the run (BR-PRL-046, BR-PRL-032). An `APROBADA` run lowered none. An `APROBADA` run has no entry yet, so its void **skips the reversal**: only the status changes. The run turns `ANULADA` (a closed run keeps its entry and the reversal; an approved one has none); the period may be prepared again. The closer is barred through `refuseVoidByAuthor` on the entry's recorder; the preparer by the run's own stamp.

**Revision, T-PRL P4 (N-41; built 2026-12-15).** The void of a `CERRADA` `AGUINALDO` or `BONO14` run also clears `netted_run_id` of the applications it netted (those holding the run's id, locked in id order after the loans), so that they can be voided (UC-PRL-072) or netted by the next run; an `APROBADA` run netted none. The balance of each employee's account returns to what it was before the run (BR-PRL-048).

**T-PRL-RUN RUN-1 (2026-12-19; V338:Q5).** An `APROBADA` run has no entry and holds lots: its void drops its `POR_PAGAR` lot (`ANULADO`, an `audit_event` `payroll_lot.drop`) and any open case is closed with the run; it is **refused while a lot is paid** (`PRL_RUN_PAID`: the lot's payment is voided first, UC-PRL-029) **or a case was released** (`PRL_CASES_OPEN`). The `CERRADA` run now means a zero-net run (its one PL is reversed, its approver barred from voiding it, BR-APR-007) or a legacy run closed before RUN-1 (as built: its closer barred, loans restored, applications freed). The loans, the applications and the salary advances of a lot move at its payment, so the void of an approved run has none to restore.

| Field | Value |
|---|---|
| Primary Actor | Finance manager (`payroll.void`) |
| Trigger | "Anular" |

**Preconditions:** Permission `payroll.void`.

**Postconditions (Success):** The run `ANULADA`; its entry reversed when it was `CERRADA`; an `audit_event` `payroll_run.void` (WARNING) with the status it came from.

**Rules:** BR-PRL-032, BR-APR-007, BR-PRL-046, BR-PRL-050, BR-PRL-036, BR-PRL-051, BR-PRL-052, BR-PRL-057, BR-PRL-059

**Revised by T-PRL-RUN RUN-4 (built 2026-12-20, backend):** the void of a run discarded or voided before its payment calls `SalaryAdvances.release` (the status is set first, then the release; the database refuses to release a discount of a run that stands); the void of a `CERRADA` zero-net run calls `unsettle` with its entry, and a void after the payment calls `unsettle` through UC-PRL-029. A recall of a submitted run to its draft keeps the decisions (they are the draft's; a save replaces the whole set), so it calls nothing; the next recomputation decides again, without them, for an employee the run no longer pays (`RunDeductionChecks.pruneDecisions`), and the database proves both ways at every move past the draft that each `DESCONTAR` decision the run holds has its `ANTICIPO_EXTRAORDINARIO` line and each such line its decision (`payroll_run_totals_agree`). Confirmed by the orchestrator 2026-12-20.

**Implementation Status:** Built (T-PRL-RUN RUN-1, 2026-12-19; backend and web): lots and held cases; TC-PRL-025-06..09. Before RUN-1: Revised, backend built 2026-12-15 (T-PRL P3 code stage; web: no screen of its own to build, the void's button and reason are the built ones and the restored balance is read on the file's tab "Préstamos" and in the loans report (UC-PRL-055, TC-PRL-055-04 and -06), checked 2026-12-18; `PayLoanService.restoreForVoid`; TC-PRL-025-04 with TC-PRL-049-14 in `PayrollConceptsRunApiTest`). As built before it: Built (slice 20d, revised by T-PRL P1 on 2026-12-14): an `APROBADA` run is voided with no entry, a `CERRADA` one reverses its entry; the preparer is barred, and the closer from a `CERRADA` run. `PayrollRunService.void`; TC-PRL-025-01, TC-PRL-025-02, TC-PRL-025-03, TC-PRL-032-05. Web built (T-PRL P1 stage 3, 2026-12-15): "Anular" for `payroll.void` on an `APROBADA` or `CERRADA` run, with a reason. RUN-3 (2026-12-20): the void thaws the entries for the next run; TC-PRL-025-10.

**Implementation Status (T-PRL P4):** Built 2026-12-15 (T-PRL P4 stage 2, backend; web built the same day against hand-written models until the snapshot is regenerated, e2e specs written, run green with the whole suite on 2026-12-18 (releases 0.231.9 and 0.231.10)): the void of a closed benefit run clears `netted_run_id` after the run is `ANULADA` (`BenefitRunReads.release`; TC-PRL-025-05 in `PayrollRunApiTest`, tests written, run green by `scripts/verify.sh` on 2026-12-18 (releases 0.231.9 and 0.231.10)).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/runs/{id}/void` with `If-Match` and `{reason}` |
| 2 | System | Locks the period, then the run, then its employees' loans in id order (P3); checks; reverses the entry of a `CERRADA` run (an `APROBADA` run has none); restores the loans' balances; updates the run |
| 3 | System | `200` |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` |

**E2: The closer or the preparer voids** (at Step 2) `JRN_VOID_BY_AUTHOR` (BR-PRL-032, BR-APR-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` (the registry's status), an administrator included: the closer of a `CERRADA` run, the preparer of either |

**E3: Paid, not approved or closed** (at Step 2) `PRL_RUN_PAID`, `PRL_RUN_STATUS_INVALID` (BR-PRL-032)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` |

**E4: A first half with a second half after it** (at Step 2) `PRL_BENEFIT_HALF_IN_USE` (BR-PRL-036, slice 20h)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A `FIRST_HALF` aguinaldo run is not voided while a live second half of its year pays one of its employees. `409`, `params.run` (the second half's id). The database proves it too (`payroll_run_benefit_agrees`) |

**E5: A paid lot, a released case** (at Step 2) `PRL_RUN_PAID`, `PRL_CASES_OPEN` (BR-PRL-032, BR-PRL-052)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An `APROBADA` run with a `PAGADO` lot: `409` `PRL_RUN_PAID`; one with a released case (its employee is in a lot or was paid): `409` `PRL_CASES_OPEN`, `params.cases`; nothing written; a zero lot is a paid lot here: its `PL` is permanent and a correction is a `COMPLEMENTARIA` run (T-PRL-RUN RUN-2, provisional; a zero lot only exists beside a held case, which cannot be taken back once sent) |

**E6: The zero-net approver voids** (at Step 2) `JRN_VOID_BY_AUTHOR` (BR-PRL-032, BR-APR-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The approver of a zero-net `CERRADA` run, the recorder of its entry, an administrator included: `422` |

**A-entries: The void thaws the entries** (at the void): the monthly entries of the run (`INTEGRADA`) become `BORRADOR` again with no run, so the next run's submission freezes them and records their savers as makers (BR-PRL-057).

#### API Endpoint

`POST /api/v1/payroll/runs/{id}/void`: synchronous. **`If-Match` required.**

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `JRN_VOID_BY_AUTHOR` (422), `PRL_RUN_PAID` (409), `PRL_CASES_OPEN` (409), `PRL_RUN_STATUS_INVALID` (409), `PRL_BENEFIT_HALF_IN_USE` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-025-01 | Voided, closed | A closed run | Void by a person who is neither its closer nor its preparer | `200` | `ANULADA`; the entry reversed | api |
| TC-PRL-025-02 | Refused | The preparer; the closer of a closed run; a paid run; a run `VALIDADA` | Void each | `422`, `422`, `409`, `409` | `JRN_VOID_BY_AUTHOR` twice; `PRL_RUN_PAID`; `PRL_RUN_STATUS_INVALID` | api |
| TC-PRL-025-03 | Voided, approved | An approved run (no entry) | Void by another person | `200` | `ANULADA`; no reversal, no entry | api |
| TC-PRL-025-04 | The loans' balances are restored (T-PRL P3) | A closed run whose close lowered a loan from Q12,000.00 to Q11,500.00 and settled another of Q300.00 | Void it | `200` | The balances Q12,000.00 and Q300.00 again, the second loan `ACTIVO` again; a `payroll_loan.update` audit event for each; the balances never above the principal | api |
| TC-PRL-025-05 | The void frees the applications (T-PRL P4) | A closed aguinaldo run that netted an application | Void the run; void the application | `200`, `200` | `netted_run_id` null after the first; the application `ANULADA` after the second; the account's balance as before the run | api |
| TC-PRL-025-06 | Voided, approved, with a lot | An approved run with its lot `POR_PAGAR` and an open case | Void by another person | `200` | `ANULADA`; the lot `ANULADO`; no entry, no reversal; `payroll_lot.drop` audited | api |
| TC-PRL-025-07 | Refused with a paid lot or a released case | An approved run with a paid lot; one with a released case | Void each | `409`, `409` | `PRL_RUN_PAID`; `PRL_CASES_OPEN`; nothing changed | api |
| TC-PRL-025-08 | A zero-net run | A `CERRADA` zero-net run | Void by its approver; by another person | `422`, `200` | `JRN_VOID_BY_AUTHOR`; then `ANULADA` and its PL reversed | api |
| TC-PRL-025-09 | A legacy closed run | A run closed before RUN-1 (the owner role writes it as the old close did) | Void | `200` | As TC-PRL-025-01 and -04: the entry reversed, the loans restored | api |
| TC-PRL-025-10 | The void thaws the month's entries | An approved run holding an entry of a fixed-salary file | Void the run | `200`; the entry `BORRADOR` with no run | A new run's submission freezes it | api |
| TC-PRL-025-11 | An entry is paid once whatever the runs | A paid-for entry of Q100.00 in an approved run | A second run of the month; void and a new run, twice | `409` `PRL_RUN_EXISTS`; each new run pays 10 000 | The total of the lines of the month's live runs is 10 000 after each step and 0 between a void and the next run; one entry row, `INTEGRADA` at the end | api |

---
