### UC-PRL-021: Submit a run for review and approval

**Goal:** Human resources send a draft run to the accountant's review and then to Gerencia.

**Description:** Slice 20d, revised by T-PRL P1 (R-39; built 2026-12-14). At the run's version, while `BORRADOR`; opens a `PAYROLL` round of two steps (`SUBMIT` by the preparer, `VALIDATE` by a holder of `payroll.review`, `APPROVE` by a holder of `payroll.approve`; BR-APR-001, ADR-0017's `PAYROLL` {1, 2} amendment) and notes the preparer and the period's validator as the round's editors (`recordEdit`), so the engine bars both from the two steps; the run turns `EN_REVISION`. Every run kind takes the flow (`ORDINARIA`, `COMPLEMENTARIA`, `AGUINALDO`, `BONO14`; P2's `ANTICIPO` is paid from `APROBADA`). A run returned (UC-PRL-023) is recomputed and submitted again on a new round.

**T-PRL P3 (N-37, N-40; built 2026-12-15).** A run is not submitted while an employee of it has a pay change `PENDIENTE` that takes effect on or before the period's end (UC-PRL-051, BR-PRL-042) or a staff document `PENDIENTE` whose span overlaps the period (UC-PRL-056, BR-PRL-047): the run would pay the previous value and the reviewer would read a figure that the approval is about to change. The check is made under the period's and the run's locks, reads the run's own employees, and answers `PRL_CHANGES_PENDING` naming them (at most 100, as the other lists of employees); nothing is written and the run stays `BORRADOR`. A change dated after the period's end does not block it, and a decided one never does. The way out is to approve or reject the change or the document (UC-PRL-053, UC-PRL-054, UC-PRL-058, UC-PRL-059); a document stuck on a `VALIDADO` period is rejected or the period reopened (UC-PRL-058, E5). The run's page shows the pending ones (UC-PRL-019). A document of a kind that is only a record (`CONTRATO`, `PERMISO_CON_GOCE`) blocks the same way, taken provisionally so that every pending paper is decided before review.

**T-PRL-RUN RUN-1 (2026-12-19; V338:Q5, V338:Q6; V338 L35417, L35872, L35896).** The submission also takes **the recipients' snapshot**: for each employee of the run, in `payroll_run_recipient`, the payment method and, for a transfer, the bank details (bank, account type, account number) read from the employee's record and the net; the snapshot is what the approver sees and what the lot pays (BR-PRL-051), never re-read at the payment. A transfer recipient whose bank details are not verified (BR-SUP-023, BR-PAY-015) refuses the submission (`PRL_BANK_NOT_VERIFIED`, naming them; moved here from the payment, UC-PRL-026 E4); an `ANTICIPO` run needs every employee verified, whatever the method of the file. **The makers** of the run (BR-PRL-053: the preparer and everyone who recorded an input of the period: pay changes taking effect in it now; the monthly entries, deductions, ISR, cards and report of the later slices; the personnel movements and declarations of T-PRL-HR) are recorded in `payroll_run_maker` and noted as editors of the round (`recordEdit`), so the engine bars them from the review and the approval. A recomputation of the draft (UC-PRL-020) replaces the snapshot and the makers. The checks of the entry's size (BR-PRL-031, E4) now size a lot's NOM and PROV.

**T-PRL-RUN RUN-2 (2026-12-19; BR-PRL-054, BR-PRL-055).** The submission of an `ANTICIPO` run is refused unless, in this order: its load is confirmed **by the submitter** with a current stamp (`PRL_ADVANCE_LOAD_UNCONFIRMED`, 409); no file is over its ceiling (`PRL_ADVANCE_OVER_CEILING`); the excess over what is earned to the 15th is confirmed (`PRL_ADVANCE_EXCESS_UNCONFIRMED`); the month is confirmed (`PRL_ADVANCE_MONTH_UNCONFIRMED`); and, when the cut pays, its asset account and its bank are valid (`PRL_ADVANCE_ACCOUNT_INVALID`) or, when it pays nothing, that is confirmed (`PRL_ADVANCE_ZERO_UNCONFIRMED`). The preparer may then recall the submitted advance (UC-PRL-083).

| Field | Value |
|---|---|
| Primary Actor | Human resources (`payroll.prepare`) |
| Trigger | "Enviar a aprobación" |

**Preconditions:** Permission `payroll.prepare`.

**Postconditions (Success):** The run `EN_REVISION` with its round of two steps; an `audit_event` `payroll_run.submit`.

**Rules:** BR-PRL-030, BR-APR-001, BR-PRL-031, BR-JRN-001, BR-PRL-042, BR-PRL-047, BR-PRL-051, BR-PRL-053, BR-PRL-054, BR-PRL-055, BR-PRL-071

**Implementation Status:** Built (T-PRL-RUN RUN-2, 2026-12-19; backend and web): the advance's cut is checked at the submission (E8; TC-PRL-021-16). Built (T-PRL-RUN RUN-1, 2026-12-19; backend and web): the recipients' snapshot, the makers; TC-PRL-021-06..10. **V338 HR-1 review (2026-12-20):** E7, `PRL_RUN_MOVEMENTS_CHANGED`, a stopgap retired by HR-2's "Control de personal" gate (`PayrollRunService.requireMovementsUnchanged`, `payroll_run.computed_at`, `V20261219060600__prl_run_computed_at`; TC-PRL-021-11..15). Before RUN-1: Revised, backend built 2026-12-15 (T-PRL P3 code stage; web built 2026-12-15, T-PRL P3 web stage: the submit confirmation names the files in `PRL_CHANGES_PENDING`; e2e TC-PRL-021-05 in `payroll.runs.spec.ts`; `PayrollRunService.submit` answers `PRL_CHANGES_PENDING`; TC-PRL-021-03, TC-PRL-021-04 in `PayrollConceptsRunApiTest`). As built before it: Built (slice 20d, revised by T-PRL P1 on 2026-12-14): the round has two steps and the run turns `EN_REVISION`. `PayrollRunService.submit`; TC-PRL-021-01, TC-PRL-017-03. Web built (T-PRL P1 stage 3, 2026-12-15): "Enviar a revisión" for the preparer of a draft; the run shows "En revisión".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/runs/{id}/submit` with `If-Match` |
| 2 | System | Locks the period, then the run; refuses a run whose employees have a pending change or document (P3); locks the employees' records in id order, refuses unverified transfer details (RUN-1), and writes the recipients' snapshot and the makers; opens the round of two steps; notes the editors (the preparer, the period's validator and the makers); updates the status |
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


**E7: A movement of the fortnight changed after the run was computed** (at Step 2) `PRL_RUN_MOVEMENTS_CHANGED` (BR-PRL-071, BR-PRL-030)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Only for an `ORDINARIA` run or an `ANTICIPO` (a benefit or a complementary run reads no movement): a personnel movement of the run's period and frequency, `REGISTRADA` or `RETIRADA`, was recorded, corrected or withdrawn after the run's last computation (`payroll_run.computed_at`, set by the preparation and each recomputation; the movement's `updated_at`), or was corrected out of the fortnight after it (moved to another fortnight or frequency: the kept revision's snapshot holds the run's period and frequency and its `recorded_at` is later): `409`, `params.movements` (their numbers, at most 10); nothing written, the run stays `BORRADOR`. A draft (`BORRADOR`) takes no effect and an `AUTORIZADA` movement was settled by an approval, so neither counts. The preparer recomputes (UC-PRL-020) and submits again. **Stopgap:** HR-2's "Control de personal" gate retires this check |

**E8: The cut is not ready** (at Step 2) `PRL_ADVANCE_LOAD_UNCONFIRMED`, `PRL_ADVANCE_OVER_CEILING`, `PRL_ADVANCE_EXCESS_UNCONFIRMED`, `PRL_ADVANCE_MONTH_UNCONFIRMED`, `PRL_ADVANCE_ZERO_UNCONFIRMED`, `PRL_ADVANCE_ACCOUNT_INVALID` (BR-PRL-054, BR-PRL-055)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An `ANTICIPO` run whose cut fails a check above, in that order: `409` for the load, `422` for the others, `params.employees` or `params.field`; nothing is written and the run stays `BORRADOR` |

#### API Endpoint

`POST /api/v1/payroll/runs/{id}/submit`: synchronous, no body. **`If-Match` required.**

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `PRL_RUN_STATUS_INVALID` (409), `PRL_ENTRY_TOO_LARGE` (422), `PRL_CHANGES_PENDING` (409), `PRL_BANK_NOT_VERIFIED` (422), `PRL_RUN_MOVEMENTS_CHANGED` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `PRL_ADVANCE_LOAD_UNCONFIRMED` (409), `PRL_ADVANCE_OVER_CEILING` (422), `PRL_ADVANCE_EXCESS_UNCONFIRMED` (422), `PRL_ADVANCE_MONTH_UNCONFIRMED` (422), `PRL_ADVANCE_ZERO_UNCONFIRMED` (422), `PRL_ADVANCE_ACCOUNT_INVALID` (422).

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
| TC-PRL-021-11 | A movement recorded after the run was computed refuses the submission | A prepared draft of a monthly file; a Baja then recorded for it | Submit; recompute; submit | `409` `PRL_RUN_MOVEMENTS_CHANGED` with `params.movements` the Baja's number; after the recomputation `200` and the leaver's lines pay to the Baja's date | The draft stays `BORRADOR` after the refusal; the recomputation moves `computed_at` past the movement's `updated_at` | api |
| TC-PRL-021-12 | A withdrawal after the computation trips it; a draft does not | A prepared draft read a registered Baja; the Baja then withdrawn and a draft Baja saved for another file | Submit, recompute, submit | `409` `PRL_RUN_MOVEMENTS_CHANGED` with `params.movements` the withdrawn movement's number alone (the draft is not listed); after the recomputation `200` and the file is paid the whole month | A movement that did not change never refuses | api |
| TC-PRL-021-13 | A benefit run ignores the check | A prepared aguinaldo run; a registered movement of the period changed after it (written by the owner: the API shuts the period once the ordinary run leaves its draft) | Submit | `200` | Only `ORDINARIA` and `ANTICIPO` runs read the movements | api |
| TC-PRL-021-14 | A Baja corrected out of the fortnight after the computation trips the check | A prepared monthly draft read a registered Baja; the Baja then corrected to a date of the next fortnight (another period of the same frequency) | Submit; recompute; submit | `409` `PRL_RUN_MOVEMENTS_CHANGED` with `params.movements` the Baja's number (once); after the recomputation `200` and the file is paid the whole fortnight | The movement now sits in another period and is found by its kept revision | api |
| TC-PRL-021-15 | An Alta corrected to another frequency trips the check | A prepared draft of a fortnightly frequency read a registered Alta; the Alta then corrected so that its file takes the monthly frequency | Submit; recompute; submit | `409` `PRL_RUN_MOVEMENTS_CHANGED` with the Alta's number; `200` after the recomputation | The kept revision's snapshot holds the old frequency | api |
| TC-PRL-021-16 | The advance's cut is checked at the submission (RUN-2) | A draft advance | Submit with no seal; seal and submit with an amount above the 15th's, then with the excess confirmed | `409`, `422`, `200` | `PRL_ADVANCE_LOAD_UNCONFIRMED`; `PRL_ADVANCE_EXCESS_UNCONFIRMED` naming the file; then `EN_REVISION` (TC-PRL-081-03, TC-PRL-082-01, TC-PRL-081-05, TC-PRL-081-06 cover the rest) | api |

---
