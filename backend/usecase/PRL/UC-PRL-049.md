### UC-PRL-049: Close an approved run, posting its PL

**Goal:** The accountant closes a run Gerencia approved: its entry posts and the run waits for payment.

**Description:** T-PRL P1 (R-39, R-48; V270: CONTADOR or ADMIN closes and posts). The posting that UC-PRL-022 did at the approval moves here. At the run's version, while `APROBADA`, by a holder of `payroll.close` who is neither the run's preparer nor its approver (payroll's own check, BR-PRL-040; the reviewer may close, taken provisionally). In one transaction, in this lock order: the period `FOR NO KEY UPDATE`, the run, then `Postings.post` of the entry PL (origin `PAYROLL`, document `PAYROLL_RUN`, dated on the period's end, BR-JRN-018; BR-PRL-031's lines; a role with no account refuses with the ledger's code), and the run `CERRADA` with `closed_by` and `closed_at`. The entry exists from `CERRADA` on.

**T-PRL P2 (R-46, N-45; built 2026-12-14).** A settlement's PL (a `MENSUAL_ANTICIPO` month's `ORDINARIA` run, UC-PRL-017) also credits the role `PAYROLL_ADVANCES` with what was netted (the sum of the run's `ANTICIPO_APLICADO` lines, on each employee's own dimensions), clearing what the advance's payment debited (UC-PRL-026); the PL is dated at the period's end. Before `Postings.post` the close runs payroll's own check (BR-PRL-041): every line carries a cost centre and a business line (`PRL_EMPLOYEE_DIMENSION_MISSING`, E9), and each pair of business line and cost centre nets to 0, which preparation guarantees, so a pair that does not net is a defect and stops as an internal error. BR-JRN-001 is unchanged. An `ANTICIPO` run is never closed here: it is paid from `APROBADA` (UC-PRL-026).

**T-PRL P3 (R-43, N-38; built 2026-12-15).** The close also lowers the balance of each loan the run's `PRESTAMO_ABONO` lines deduct (BR-PRL-046): after the run is locked, the employees' loans are locked in id order, each is read again, its instalment capped at its balance is compared with the line, and the balance goes down by it (a loan reaching 0 is `SALDADO`; one `payroll_loan.update` audit event each). When a balance moved since the run was prepared (a void of an earlier run restored it, or a loan was settled) the amount due differs from the line and the close refuses with `PRL_DEDUCTION_CHANGED` (E7, `params.employees`): the run is voided and prepared again. The lock order of the close becomes: the period, the run, the loans in id order (slice 20f's store-credit sales, which came after them, were removed by V270 slice A3). The PL (BR-PRL-031) also debits `PAYROLL_COMMISSIONS` for the commission and `PAYROLL_INCENTIVE_BONUS` for the extra bonus and the productivity incentive, and credits `EMPLOYEE_LOANS` for the instalments and `ASSOCIATION_FEES_PAYABLE` for the fees, each on the employee's own business line and cost centre, so the per-pair check (BR-PRL-041) holds with no exception; a role with no account stops the close (E5). The void restores the balances (UC-PRL-025). The loans' disbursement and the fees' payment to the association are outside payroll (a manual entry or an employee payment).
**The close nets the applications (T-PRL P4, N-41; built 2026-12-15; provisional, money).** For an `AGUINALDO` or `BONO14` run, after the loans and before the posting, the close reads the `PAGADA` applications of each employee's benefit and cycle whose `netted_run_id` is null `FOR NO KEY UPDATE`, in id order, and compares their sum with the run's `APLICACION_NETEADA` line of the employee. **A difference** (an application paid or voided since the run was prepared) **answers `PRL_DEDUCTION_CHANGED`**, widened to name these employees; the run stays `APROBADA` and is voided and prepared again, as for a deduction (E7). Otherwise the PL posts and the close sets `netted_run_id` to the run on those applications (the database allows it only for a run of the application's own benefit that is `APROBADA`, `CERRADA` or `PAGADA`), so that UC-PRL-072 refuses their void (`PRL_APPLICATION_NETTED`). Lock order: the run, the loans, the applications, then the posting. **A first half** (BR-PRL-036 rev., provisional 2026-12-18) nets nothing, but its close locks the same applications and re-applies the ceiling its preparation used (what the second half can still net: the statutory amount less this payment): an employee whose applications now exceed it (one paid since the preparation) answers `PRL_DEDUCTION_CHANGED` with `params.employees`, the run stays `APROBADA` and is voided and prepared again, where the preparation answers `PRL_NET_NEGATIVE`.

| Field | Value |
|---|---|
| Primary Actor | Accountant (`payroll.close`, profile `CONTADOR`) |
| Trigger | "Cerrar y contabilizar" on an approved run |

**Preconditions:** Permission `payroll.close`.

**Postconditions (Success):** The run `CERRADA` with its entry PL, `closed_by` and `closed_at`; an `audit_event` `payroll_run.close`.

**Entities:** `payroll_run` (`closed_by`, `closed_at`, the entry link, the status), `journal_entry` and its lines through `Postings`. `payroll_run_guard` checks on the transition that `closed_by` is neither the preparer nor the approver and that the entry is the run's own PL; `payroll_run_entry_agrees` proves the entry against the run (restated for the new statuses).

**Rules:** BR-PRL-046, BR-PRL-041, BR-PRL-021, BR-PRL-030, BR-PRL-031, BR-PRL-040, BR-NUM-001, BR-COA-007, BR-APR-005, BR-PRL-035, BR-JRN-001, BR-PRL-050, BR-PRL-048, BR-PRL-036

**Prototype:** V270's close (L33729): the accountant "closes" and the entries post; ours posts one PL with the provisions where V270 has separate NOM and PROV entries (parity notes of the T-PRL list).

**Implementation Status:** Revised, backend built 2026-12-15 (T-PRL P3 code stage; web built 2026-12-15, T-PRL P3 web stage: the lines `PRESTAMO_ABONO` and `CUOTA_ASOCIACION` on the deduction side of the run and its pay slips; `PayLoanService.lowerForClose`; TC-PRL-049-14 and TC-PRL-049-15 in `PayrollConceptsRunApiTest`). As built before it: The advance role and the per-dimension check: backend built 2026-12-14 (T-PRL P2; web built 2026-12-15, stage 3: no "Cerrar y contabilizar" on an advance, and `PRL_EMPLOYEE_DIMENSION_MISSING` translated): the PL credits `PAYROLL_ADVANCES` with the advance netted, `PRL_EMPLOYEE_DIMENSION_MISSING` stops the close, an advance is never closed (`PRL_RUN_STATUS_INVALID`); TC-PRL-049-11, -12 and -13 (`PayrollAdvanceApiTest`, `PayrollRunEntryTest`). Built (T-PRL P1, 2026-12-14). `PayrollRunController.close`, `PayrollRunService.close`; TC-PRL-049-01, TC-PRL-049-02, TC-PRL-049-03, TC-PRL-049-05, TC-PRL-049-07, TC-PRL-049-08, TC-PRL-049-10 (the migration's backfill), TC-DB-20F-P1. Web built (T-PRL P1 stage 3, 2026-12-15): "Cerrar y contabilizar" on an `APROBADA` run for `payroll.close`, with one `Idempotency-Key` for the intention; the run reads "Cerrada" with its entry's number; TC-PRL-049-09.

**Implementation Status (T-PRL P4):** Built 2026-12-15 (T-PRL P4 stage 2, backend; web built the same day against hand-written models until the snapshot is regenerated, e2e specs written, run green with the whole suite on 2026-12-18 (releases 0.231.9 and 0.231.10)): the netting at the close (`BenefitRunReads.lockForClose` and `markNetted`; `netted_run_id` is set once the run is `CERRADA`, which is what the database guard allows); `PRL_DEDUCTION_CHANGED` widened (TC-PRL-049-16 and -17 in `PayrollRunApiTest`, tests written, run green by `scripts/verify.sh` on 2026-12-18 (releases 0.231.9 and 0.231.10)). A first half's close re-applies the preparation's ceiling (2026-12-18, `PayrollRunService.refuseOverCeiling`; TC-PRL-049-18 in `PayrollRunApiTest`); TC-PRL-049-05 is asserted in TC-PRL-022-02's test.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/runs/{id}/close` with `If-Match` and `Idempotency-Key` |
| 2 | System | Locks the period, then the run; checks it `APROBADA` and that no live contribution payment of its month blocks it (`PRL_RUN_CONTRIBUTIONS_PAID`, BR-PRL-035) |
| 3 | System | Checks the closer is neither the preparer nor the approver |
| 4 | System | Locks the employees' loans in id order and lowers their balances by the run's `PRESTAMO_ABONO` lines (P3); locks a 20h run's applications and compares them with its `APLICACION_NETEADA` lines (P4; a changed one refuses); checks every line has its two dimensions and each pair nets to 0 (BR-PRL-041); posts the entry PL; updates the run |
| 5 | System | Writes the audit event; `200` with the run and its entry's number |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.close` |

**E2: Not approved** (at Step 2) `PRL_RUN_STATUS_INVALID` (BR-PRL-030)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The run is not `APROBADA` (a second close included): `409`, `params.status` |

**E3: The closer is not independent** (at Step 3) `PRL_CLOSER_NOT_INDEPENDENT` (BR-PRL-040)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The closer prepared or approved the run, an administrator included: `422`, `params.role` `PREPARER` or `APPROVER`. The database proves it too (`payroll_run_guard`) |

**E4: A contribution payment covers the month** (at Step 2) `PRL_RUN_CONTRIBUTIONS_PAID` (BR-PRL-035)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A live IGSS or IRTRA payment of the run's month covers a kind the run holds: `409`, `params.payment`, `params.kind`. The payment's void comes first |

**E5: A role without account, a closed period** (at Step 4) `PRL_SYSTEM_ACCOUNT_MISSING` (BR-COA-007) and the ledger's codes

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A role the entry posts to names no account: `422`, `params.role`; else as `Postings.post` answers; nothing written. The preview (UC-PRL-019) shows the roles with no account |

**E6: Too many lines** (at Step 4, and at the submission, UC-PRL-021) `PRL_ENTRY_TOO_LARGE` (BR-PRL-031, BR-JRN-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The entry PL would hold more than 500 lines: `422`, `params.lines`, `params.maximum`; nothing is written and the run stays `APROBADA`. Moved from UC-PRL-022 (E7); the submission still refuses it first |

**E7: A deduction changed** (at Step 4) `PRL_DEDUCTION_CHANGED` (BR-PRL-046, BR-PRL-050)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | From T-PRL P3 a loan's instalment, or from T-PRL P4 the benefit applications a 20h run nets, differs from the run's (for a `FIRST_HALF`, which nets nothing: the applications now exceed what its second half can net, BR-PRL-036): `409`, `params.employees`. The run stays `APROBADA`: it is voided (UC-PRL-025, which has no entry to reverse) and prepared again, since only a run in review or `VALIDADA` is returned (UC-PRL-023) |

**E9: A line without its dimensions** (at Step 4) `PRL_EMPLOYEE_DIMENSION_MISSING` (BR-PRL-041)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A line of the entry has no cost centre or no business line: `422`, `params.employees`; nothing is posted and the run stays `APROBADA` (T-PRL P2, N-45). An `ANTICIPO` run answers `PRL_RUN_STATUS_INVALID` here: it is not closed |

**E8: Not found, stale, no version, idempotency** (at Steps 1, 2) `RESOURCE_NOT_FOUND`, `VERSION_CONFLICT`, `VERSION_REQUIRED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404`; `412` with `params.current`; `428`; `422`; `409`, as `API_CONVENTIONS.md`, section 8 |

#### Alternative Flows

**A1: The same request again** (at Step 1): the stored answer, `200` with the same run.

#### API Endpoint

`POST /api/v1/payroll/runs/{id}/close`: synchronous, no body. **`If-Match` and `Idempotency-Key` required.**

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `PRL_RUN_STATUS_INVALID` (409), `PRL_CLOSER_NOT_INDEPENDENT` (422), `PRL_RUN_CONTRIBUTIONS_PAID` (409), `PRL_SYSTEM_ACCOUNT_MISSING` (422), `PRL_ENTRY_TOO_LARGE` (422), `PRL_EMPLOYEE_DIMENSION_MISSING` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), and the ledger's posting codes.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-049-01 | Closed and posted | An approved run; a holder of `payroll.close` who prepared and approved nothing (the reviewer may) | Close | `200` | `CERRADA`; one PL entry that balances, its lines by role and project; `closedBy`, `closedAt`; one `audit_event` `payroll_run.close`; the approval (UC-PRL-022) posted nothing | api |
| TC-PRL-049-02 | The closer bar | The preparer; the approver (each holds `payroll.close`; an administrator among them) | Close each | `422` twice | `PRL_CLOSER_NOT_INDEPENDENT` `params.role` `PREPARER`, `APPROVER`; no entry; the run `APROBADA` | api |
| TC-PRL-049-03 | Wrong status, replay | A validated run; a closed run; the same key again | Close each | `409`, `409`; the replay `200` | `PRL_RUN_STATUS_INVALID` with `params.status`; the replay the same run and one entry | api |
| TC-PRL-049-04 | An entry over the cap | A run over so many projects that its entry would hold more than 500 lines | Close | `422` `PRL_ENTRY_TOO_LARGE` with the count; the run stays `APROBADA` | The unit test builds the entry and shows the cap is passed | api |
| TC-PRL-049-05 | A role without account | A role with no account | Close | `422` `PRL_SYSTEM_ACCOUNT_MISSING` | Nothing written; the run `APROBADA` |  api |
| TC-PRL-049-06 | A contribution payment covers the month | A live IGSS payment of the run's month | Close | `409` `PRL_RUN_CONTRIBUTIONS_PAID` | `params.payment`, `params.kind` | api |
| TC-PRL-049-07 | Stale, no permission, another tenant | A stale version; a holder of `payroll.approve` only; a run of company B | Close each | `412`, `403`, `404` | `params.permission` `payroll.close` | api |
| TC-PRL-049-08 | The database refuses | The owner role writes `CERRADA` with `closed_by` the preparer, then the approver, and with no entry or another document's entry | Write each | Refused with the guard's own text | `payroll_run_guard`, `payroll_run_entry_agrees` | api |
| TC-PRL-049-09 | On screen | The accountant opens an approved run | "Cerrar y contabilizar" | "Cerrada" with the entry's number; "Pagar" for treasury | | e2e |
| TC-PRL-049-10 | The migration's backfill | A scratch database before the migration: an `APROBADA` run holding its PL entry, a `PAGADA` and an `ANULADA` run with theirs, a draft, a discarded run, and a payment | Migrate | The rest of the schema | `APROBADA` becomes `CERRADA` with `closed_by` and `closed_at` taken from its approval, the same entry and no second one; the others keep their status; the payment gets its transfer split; a run still `EN_APROBACION` stops the migration | api |
| TC-PRL-049-11 | The settlement credits the advance role (T-PRL P2) | An approved settlement netting two advances paid | Close | `200` | The PL credits `PAYROLL_ADVANCES` for the sum of the `ANTICIPO_APLICADO` lines and `SALARIES_PAYABLE` for the net; the PL dated on the period's end; the entry's debits equal its credits | api |
| TC-PRL-049-12 | The per-dimension check (T-PRL P2) | A settlement with files on two pairs; a line with no business line written by the owner role | Close; run payroll's check on the second | `200`; `422` | Every pair's debits equal its credits in the first; `PRL_EMPLOYEE_DIMENSION_MISSING` with `params.employees` in the second, nothing posted, the run `APROBADA`; a pair that does not net is an internal error in a unit test | api |
| TC-PRL-049-13 | An advance is not closed (T-PRL P2) | An `APROBADA` `ANTICIPO` run | Close | `409` | `PRL_RUN_STATUS_INVALID`; no entry | api |
| TC-PRL-049-14 | The close lowers the loans and posts the new lines (T-PRL P3) | An approved run with a commission, an extra bonus, a productivity incentive, a loan instalment of Q500.00 on a balance of Q11,500.00 and a fee of Q50.00 | Close | `200` | The balance Q11,000.00 and a `payroll_loan.update` audit event; a loan at Q300.00 `SALDADO` after its last instalment; the PL debits `PAYROLL_COMMISSIONS` and `PAYROLL_INCENTIVE_BONUS` and credits `EMPLOYEE_LOANS` and `ASSOCIATION_FEES_PAYABLE` on each file's pair, and nets to 0 per pair | api |
| TC-PRL-049-15 | A loan moved since the preparation (T-PRL P3) | A prepared and approved run; the loan's balance changed (an earlier run voided between) | Close | `409` | `PRL_DEDUCTION_CHANGED` with `params.employees`; no balance changed; the run `APROBADA` | api |
| TC-PRL-049-16 | The close nets the applications (T-PRL P4) | An approved aguinaldo run with an `APLICACION_NETEADA` of Q3,000.00 for one employee | Close | `200` | The application's `netted_run_id` is the run; UC-PRL-072 on it answers `PRL_APPLICATION_NETTED`; the entry as TC-PRL-017-26 | api |
| TC-PRL-049-17 | An application changed since the preparation (T-PRL P4) | The same run; a second application of the employee paid after the preparation, or the first voided | Close | `409` | `PRL_DEDUCTION_CHANGED` with `params.employees`; the run stays `APROBADA`; no entry; no `netted_run_id` set | api |
| TC-PRL-049-18 | A first half closed after an application was paid is refused (T-PRL P4) | An approved first half of an aguinaldo for an employee whose application fitted the ceiling at the preparation; a second application paid after it so that the two exceed the statutory amount less the half; a draft first half of another employee in the same state | Close the approved run; recompute the draft | `409`; `422` | `PRL_DEDUCTION_CHANGED` with `params.employees`, the run `APROBADA`, no entry, no `netted_run_id`; the recompute `PRL_NET_NEGATIVE` with the same employee and the draft's lines unchanged | api |

---
