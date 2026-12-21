### UC-PRL-026: Pay a payment lot: one transfer and a cheque per employee paid by cheque

**Goal:** Treasury pays a run's net: one bank transfer for the employees paid by transfer, and one cheque for each employee paid by cheque (c-124 b, reversed in part by R-40).

**Description:** Slice 20e, revised by T-PRL P1 (R-40, R-48; built 2026-12-14: slice 20e paid an `APROBADA` run's whole net in one bank movement). For a `CERRADA` run, unpaid, from an active GTQ bank account (`BankAccounts` shared, `markUsed`). The payment method is each employee's `payment_method` (`TRANSFERENCIA`, the default, or `CHEQUE`) **read at payment**. The body is `{bankAccountId, date, transferReference, cheques: [{employeeId, number}]}`: `cheques` holds exactly one entry for each employee of the run with a net above 0 whose method is `CHEQUE`, with the cheque's number typed (1 to 20 digits; there is no cheque book or printing), and `transferReference` (3 to 40 characters) is required when at least one such employee is paid by transfer and refused otherwise. Verified bank details (BR-SUP-023) are required **only for the employees paid by transfer**. The payer, whoever creates the payment, is none of the run's preparer, reviewer, approver and closer (BR-PRL-040). One EG entry (origin `PAYROLL`) debits `SALARIES_PAYABLE` per branch, cost centre and business line of the run's lines and credits the bank's account with **one line for the transfer total and one line per cheque**, so each bank movement is one book item (BR-TRE-011); the entry is dated on the payment's date. The transfer reference and each cheque number claim a bank reference of the account (`BankReferences.claim`, kind `PAYROLL_PAYMENT`, `TRANSFERENCIA` and `CHEQUE`; a reference already in use answers treasury's own code, `TRE_REFERENCE_DUPLICATE`). The payment stores `transfer_amount`, `transfer_reference` and its cheques (`payroll_payment_cheque`: employee, number, amount), checked by `amount = transfer_amount + Σ cheques`. The run turns `PAGADA`. 

**The fortnight advance (T-PRL P2, R-44; built 2026-12-14; BR-PRL-021, BR-PRL-033).** A run of kind `ANTICIPO` (UC-PRL-017) is paid from `APROBADA`: it has no entry and is never `CERRADA`, and the payment guard accepts a `CERRADA` run or an `APROBADA` one of kind `ANTICIPO`. The body, the method of each file (transfer, or a cheque for each `CHEQUE` file), the bank checks, the references and the date (not before the period's end, the 15th) are as above, for the advance each file is owed. The EG (document `PAYROLL_PAYMENT`) debits the role `PAYROLL_ADVANCES` (112040113 in the demo, provisional on a-71; the user's decision T-PRL D-1) for each branch, cost centre and business line of the run's lines instead of `SALARIES_PAYABLE`, and credits the bank as above: one line for each bank movement, the transfer total and one for each cheque (taken from the list's "credits the bank in one line", read as one line per movement so that each movement is one book item, BR-TRE-011); the payment's entry check (`payroll_payment_agrees`) is restated for that role. The payer is none of the run's preparer, reviewer and approver (an advance has no closer). The run turns `PAGADA`. The month's settlement waits for this payment (`PRL_ADVANCE_UNPAID`, UC-PRL-017) and credits the role back with the advance netted (UC-PRL-049); the payment's void is UC-PRL-029.

**T-PRL-RUN RUN-1 (2026-12-19; V338:Q5, V338:Q6, V338:Q16 RUN-D1; V338 L35338-35368, L35468-35480, L35917-35941; the paragraphs above are the payment of a legacy `CERRADA` run and of an advance, as built).** **Treasury pays a lot, not a run.** The body gains `lotId`: `{lotId, bankAccountId, date, transferReference, cheques}`. The lot is `POR_PAGAR` (`PRL_LOT_STATUS_INVALID`) of an `APROBADA` run; the first lot's payment fixes the run's `bank_account_id` and every later lot is paid from it (`PRL_LOT_BANK_MISMATCH`). The method, the bank details and the net of each line are the lot's snapshot, **never re-read** (the lock of the employees' records only proves the details are still verified, BR-SUP-023); one transfer for the transfer lines and one cheque per cheque line; a transfer reference of this lot is not used by another lot of the run (`TRE_REFERENCE_DUPLICATE` covers the account, and payroll checks the run). The payer is none of the run's makers, reviewer, approver and case deciders (BR-PRL-040). `date` is the bank movement's date, not before the period's end; it is kept on the payment and on the bank references, while **the entries are dated on the period's end** (BR-JRN-018 moves them to the recording day when the month is closed), so a December statement line still matches a 30 November item (BR-TRE-011). **It posts two entries, `PL` (BR-PRL-031):** NOM (document `PAYROLL_PAYMENT`, the new payment) with the lot's salary, bonus, commission and employer lines, the withholdings, loans, fees and the advance netted, and the net **credited to the bank, one line per movement (the transfer total and each cheque, RUN-D1 a)**; and PROV (document `PAYROLL_LOT`, the lot) with the four provisions. A role with no account refuses with `PRL_SYSTEM_ACCOUNT_MISSING`; a lot whose NOM or PROV would hold more than 500 lines with `PRL_ENTRY_TOO_LARGE`. **It also does what the close did, for the lot's employees:** `refuseMissingDimensions`, the contribution check (`PRL_RUN_CONTRIBUTIONS_PAID`, BR-PRL-035), the loans lowered (`PRL_DEDUCTION_CHANGED` if one moved, BR-PRL-046), a 20h run's applications compared and netted (BR-PRL-036, BR-PRL-050), the first half's ceiling, and `payroll.api.SalaryAdvances.settle(runId, employeeIds, NOM's entry id, actor)` (T-TRE). Lock order: the period `FOR SHARE`, the run, the lot `FOR NO KEY UPDATE`, the lot's employees' loans in id order, the applications, the bank account (`markUsed`), the bank references, `Postings.post` (NOM, then PROV), `SalaryAdvances.settle`, the payment. The lot becomes `PAGADO` and the run **`PAGADA` only when no lot is `POR_PAGAR` and no held case is open**, else it stays `APROBADA`. A zero lot is never paid (it is `PAGADO` at its creation, UC-PRL-022). A legacy `CERRADA` run is paid exactly as above (no `lotId`: it has no lot, `PRL_LOT_STATUS_INVALID` if one is sent) and an advance's lot posts its EG as built. `payroll_payment` gains `lot_id` (null for a legacy run), and `payroll_payment_guard`, `payroll_payment_agrees` and `payroll_run_payment_agrees` are restated for lots.

**T-PRL-RUN RUN-2 (2026-12-19; BR-PRL-055).** The advance's lot is paid from **the cut's bank** (the run's `bank_account_id`, set at the preparation: another bank is `PRL_LOT_BANK_MISMATCH`) and its `EG` debits **the cut's asset account** (the run's `advance_account_id`; an advance approved before RUN-2 has none and takes the account of `PAYROLL_ADVANCES`, so `PRL_SYSTEM_ACCOUNT_MISSING` stays for that case only). The void keeps the cut's bank on the run.

**T-PRL-RUN RUN-2 (BR-PRL-056).** Before the lot of a settlement posts, the asset account of its advance is checked against the entries already posted on it (UC-PRL-084); a difference refuses the payment, `PRL_ADVANCE_UNRECONCILED` (E12, TC-PRL-084-03).

| Field | Value |
|---|---|
| Primary Actor | Treasury (`payroll.pay`) |
| Trigger | "Pagar" on a payment lot (a legacy closed run: "Pagar planilla") |

**Preconditions:** Permission `payroll.pay`.

**Postconditions (Success):** A `payroll_payment` with its cheques and its entry; the run `PAGADA`; an `audit_event` `payroll_payment.create` carrying the method split (the transfer total and count, the cheques' total and count).

**Entities:** `payroll_payment` (`transfer_amount`, `transfer_reference`), `payroll_payment_cheque` (new: `payment_id`, `payroll_employee_id`, `cheque_number`, `amount`, unique per payment and employee), `payroll_employee.payment_method`; `payroll_payment_guard` adds the payer bar and `payroll_payment_agrees` is restated (the amounts, the entry's bank lines).

**Rules:** BR-PRL-033, BR-PRL-021, BR-COA-007, BR-PRL-040, BR-NUM-001, BR-TRE-011, BR-SUP-023, BR-TRE-018, BR-JRN-001, BR-PRL-051, BR-PRL-052, BR-PRL-053, BR-PRL-031, BR-PRL-035, BR-PRL-046, BR-PRL-036, BR-PRL-050, BR-PRL-055, BR-PRL-056, BR-PRL-058, BR-PRL-059

**Revised by T-PRL-RUN RUN-4 (built 2026-12-20, backend):** the NOM credits `JUDICIAL_WITHHOLDINGS_PAYABLE` for the judicial deductions and, for each recovered salary advance, the account stored on its line; the payment calls `SalaryAdvances.settle(runId, employeeIds, entryId, actor)` for the lot's employees (a zero-net lot and a zero-net run settle at their own posting); the reconciliation check (E12) subtracts the `ANTICIPO_EXTRAORDINARIO` credits per account from the figure it compares.

**Implementation Status:** Built (T-PRL-RUN RUN-2, 2026-12-19, backend; web pending). Built (T-PRL-RUN RUN-1, 2026-12-19; backend and web): lots, NOM and PROV, the payer bar; TC-PRL-026-13..31 (the NOM and the PROV proved line by line in the database, 25..29, 31; the closed month, 14). Before RUN-1: The advance's payment: backend built 2026-12-14 (T-PRL P2; web built 2026-12-15, stage 3: "Pagar planilla" on an `APROBADA` advance, the dialog asking the bank, the date and the transfer's reference only, with a note and no cheque field whatever the files' method; TC-PRL-026-12): paid from `APROBADA` whole by one transfer, **never by cheque** (the guard of `payroll_payment` forbids it, so a body with `cheques` is `PRL_CHEQUES_MISMATCH`; the cheque of this use case's text and TC-PRL-026-10 is not built), every employee needs verified bank details, the EG debits `PAYROLL_ADVANCES` for each branch, cost centre and business line and credits the bank in one line, the payer is none of preparer, reviewer and approver; TC-PRL-026-10 and -11 (`PayrollAdvanceApiTest`). Built (T-PRL P1, 2026-12-14); web built (T-PRL P1 stage 3, 2026-12-15): "Pagar planilla" on a `CERRADA` run for `payroll.pay`, a dialog with the bank, the date, the transfer's reference (only when someone is paid by transfer) and one cheque number per `CHEQUE` employee, the errors `PRL_CHEQUES_MISMATCH`, `PRL_PAYER_NOT_INDEPENDENT`, `PRL_BANK_NOT_VERIFIED` and `TRE_REFERENCE_DUPLICATE` translated; TC-PRL-026-08 and TC-PRL-026-05 (the mismatch) run on screen; the payer bar (TC-PRL-026-06) is the API's. A `CERRADA` run is paid by one transfer for the employees paid by transfer and one cheque for each employee paid by cheque (the method of each labour file read at payment, the files held `FOR SHARE` in id order); the body is `{bankAccountId, date, transferReference, cheques: [{employeeId, number}]}`, `employeeId` being the labour file's id (as the run's adjustments take it). Lock order: the period, the run, the labour files, the transfer employees' bank details (`Employees.lockAll`), the bank account (`markUsed`), the bank references (the transfer, then the cheques by file id), the posting, the payment. The entry credits the bank with one line for the transfer total and one for each cheque (its description names the cheque's number and employee code); a cheque number repeated in a body is `NOT_UNIQUE` by the registry's key (leading zeros do not tell two numbers apart). The payer bar (`PRL_PAYER_NOT_INDEPENDENT`), `PRL_CHEQUES_MISMATCH` (an id outside the run is named by itself) and treasury's `TRE_REFERENCE_DUPLICATE` answer as above; nothing is kept on a refusal. The audit event carries the split (`transferTotal`, `transferCount`, `transferReference`, `chequesTotal`, `chequesCount`). `PayrollPaymentService`; TC-PRL-026-02, -04, -05, -06, -09.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/runs/{id}/payment` with `Idempotency-Key` and `{lotId, bankAccountId, date, transferReference, cheques}` (`lotId` absent only for a legacy `CERRADA` run) |
| 2 | System | Locks the period, then the run (`APROBADA`; or a legacy `CERRADA` run) and the lot (`POR_PAGAR`), the lot's employees' loans and applications, the employees in id order (`Employees.lockAll`), the bank account (shared, `markUsed`; the run's bank once fixed) |
| 3 | System | Checks the payer is none of the makers, reviewer, approver and case deciders (a legacy run: the closer too); reads each line's method from the lot's snapshot; checks the transfer employees' details are still verified (BR-SUP-023) and the cheques against the `CHEQUE` lines |
| 4 | System | Claims the bank references: the transfer's, then the cheques' by employee id |
| 5 | System | Lowers the loans and nets the applications, posts NOM and PROV (type `PL`, dated on the period's end; the bank credited with the transfer total and each cheque) and applies the salary advances; a legacy run posts its EG (debit `SALARIES_PAYABLE`) dated on the payment's date. `date` is not before the period's end (field `date`, `OUT_OF_RANGE`) |
| 6 | System | Inserts the payment and its cheques; the lot `PAGADO`; the run `PAGADA` when nothing else is pending; writes the audit event |
| 7 | System | `201` with the run (`PAGADA`, its `payments` listing the payment with its transfer and cheques), `ETag` the run's version; a run with a net of 0 answers `PRL_RUN_EMPTY` |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` |

**E2: Not closed or paid** (at Step 2) `PRL_RUN_STATUS_INVALID` (BR-PRL-033)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The run is not `CERRADA` (an approved run included, but an `APROBADA` run of kind `ANTICIPO`, which is paid from there, T-PRL P2): `409`, `params.status` |

**E3: An inactive or foreign-currency account, a bad body** (at Steps 2, 3) `VALIDATION_FAILED` (BR-PRL-033)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `REFERENCE_INACTIVE` or `NOT_ALLOWED_VALUE` on `bankAccountId`; `transferReference` outside 3 to 40 characters (`TOO_SHORT`, `TOO_LONG`), missing while someone is paid by transfer (`REQUIRED`) or given when nobody is (`NOT_ALLOWED_VALUE`); a cheque `number` not 1 to 20 digits (`INVALID_FORMAT`) or repeated in the payment (`NOT_UNIQUE`, `cheques[i].number`). `400` |

**E4: Bank details not verified** (at Step 3) `PRL_BANK_NOT_VERIFIED` (BR-PRL-033, BR-SUP-023)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An employee paid by transfer has no verified bank details (employees paid by cheque are not checked): `422`, `params.employees` |

**E5: A date before the period's end, or nothing to pay** (at Steps 3, 7) `VALIDATION_FAILED`, `PRL_RUN_EMPTY` (BR-PRL-033)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `OUT_OF_RANGE` on `date` (`400`); a run whose net is 0 answers `PRL_RUN_EMPTY` (`422`) |

**E6: The cheques do not match** (at Step 3) `PRL_CHEQUES_MISMATCH` (BR-PRL-033)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A `CHEQUE` employee of the run has no cheque, a cheque names an employee who is not paid by cheque (a transfer employee, one with a net of 0, one outside the run) or one employee has two: `422`, `params.employees` (their codes) |

**E7: The payer is not independent** (at Step 3) `PRL_PAYER_NOT_INDEPENDENT` (BR-PRL-040)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The payer prepared, reviewed, approved or closed the run, an administrator included: `422`, `params.role` `PREPARER`, `REVIEWER`, `APPROVER` or `CLOSER`. The database proves it too (`payroll_payment_guard`) |

**E10: The advance's role names no account (an advance approved before RUN-2 only; a cut names its own account)** (at Step 5) `PRL_SYSTEM_ACCOUNT_MISSING` (BR-COA-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An `ANTICIPO` run's payment when `PAYROLL_ADVANCES` names no account, or `SALARIES_PAYABLE` for another run: `422`, `params.role`; nothing written (T-PRL P2) |

**E8: A bank reference in use** (at Step 4) `TRE_REFERENCE_DUPLICATE` (BR-TRE-018)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The transfer reference or a cheque number is held by another live document of the account: `409`, treasury's own params; nothing written |

**E9: Too many lines** (at Step 5) `PRL_ENTRY_TOO_LARGE` (BR-JRN-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The debit lines (one per branch, cost centre and business line), the transfer's line and one line per cheque pass 500: `422`, `params.lines`, `params.maximum` |

**E11: A lot paid from another bank, a lot not payable** (at Step 2) `PRL_LOT_BANK_MISMATCH`, `PRL_LOT_STATUS_INVALID`, `PRL_DEDUCTION_CHANGED`, `PRL_RUN_CONTRIBUTIONS_PAID` (BR-PRL-033, BR-PRL-051, BR-PRL-046, BR-PRL-035)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The run's bank is fixed and the body names another: `422` `PRL_LOT_BANK_MISMATCH`, `params.bankAccountId`; the lot is not `POR_PAGAR` (paid, dropped, a zero lot) or a legacy run is sent a `lotId`: `409` `PRL_LOT_STATUS_INVALID`, `params.status`; a loan or an application moved since the preparation: `409` `PRL_DEDUCTION_CHANGED`, `params.employees`; a live contribution payment covers the month: `409` `PRL_RUN_CONTRIBUTIONS_PAID`; nothing written |

**E12: The advances' account does not agree with the books** (at Step 3) `PRL_ADVANCE_UNRECONCILED` (BR-PRL-056)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A settlement's lot, the account of its advance: payroll's paid advances and settlements (without this run) differ from what their entries hold on it: `409`, `params.account`; nothing written |

#### API Endpoint

`POST /api/v1/payroll/runs/{id}/payment`: synchronous. **`Idempotency-Key` required.** `If-Match` not used (the run's status decides; a second call finds it `PAGADA`).

```json
{ "lotId": "0193…", "bankAccountId": "0193…", "date": "2026-12-16", "transferReference": "TR-0015",
  "cheques": [ { "employeeId": "0193…", "number": "004521" } ] }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `PRL_RUN_STATUS_INVALID` (409), `PRL_BANK_NOT_VERIFIED` (422), `PRL_CHEQUES_MISMATCH` (422), `PRL_PAYER_NOT_INDEPENDENT` (422), `PRL_RUN_EMPTY` (422), `PRL_ENTRY_TOO_LARGE` (422), `PRL_SYSTEM_ACCOUNT_MISSING` (422), `PRL_LOT_BANK_MISMATCH` (422), `PRL_LOT_STATUS_INVALID` (409), `PRL_DEDUCTION_CHANGED` (409), `PRL_RUN_CONTRIBUTIONS_PAID` (409), `PRL_EMPLOYEE_DIMENSION_MISSING` (422), `TRE_REFERENCE_DUPLICATE` (409), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `PRL_ADVANCE_UNRECONCILED` (409).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-026-01 | Paid | A closed run, all transfer employees' details verified, nobody paid by cheque | Pay with a `transferReference` | `201` | One EG entry for the net with one bank credit line; `PAGADA`; `transferAmount` = the net | api |
| TC-PRL-026-02 | Unverified details | One employee paid by transfer unverified; one paid by cheque unverified | Pay | `422`, then `201` once the first is verified | `PRL_BANK_NOT_VERIFIED` names only the transfer employee | api |
| TC-PRL-026-03 | The database's guards | Owner SQL breaking each clause of the payment's guard and agreement | Write | Refused with the clause's own text | Nothing commits; no payment of a run that is not closed, of another net, before its period's end, from an inactive or foreign-currency account, with another document's entry, by the preparer, reviewer, approver or closer, with `amount` other than `transfer_amount` + the cheques, or voided alone; the run `PAGADA` exactly while one live payment stands | api |
| TC-PRL-026-04 | Transfer and cheques | A closed run with 3 employees paid by transfer and 2 by cheque | Pay with the transfer reference and two cheques | `201` | The entry credits the bank with three lines (the transfer total, each cheque); the debit lines unchanged; `amount` = `transferAmount` + the cheques; the two references claimed; `audit_event` with the split | api |
| TC-PRL-026-05 | The cheques do not match; the references | A `CHEQUE` employee without a cheque; a cheque for a transfer employee; a repeated employee; a number of 21 digits; a transfer reference of 2 characters; a reference already claimed on the account | Pay each | `422`, `422`, `422`, `400`, `400`, `409` | `PRL_CHEQUES_MISMATCH` with `params.employees`; `VALIDATION_FAILED` `INVALID_FORMAT`, `TOO_SHORT`; `TRE_REFERENCE_DUPLICATE`; nothing written, no reference kept | api |
| TC-PRL-026-06 | The payer bar | A closed run; the preparer, the reviewer, the approver and the closer each holding `payroll.pay` (an administrator among them); then a fifth person | Pay as each | `422` four times; `201` | `PRL_PAYER_NOT_INDEPENDENT` with `params.role` `PREPARER`, `REVIEWER`, `APPROVER`, `CLOSER`; the run still `CERRADA` after the four | api |
| TC-PRL-026-07 | An approved run, another tenant | An `APROBADA` run of kind other than `ANTICIPO`; a run of company B | Pay | `409`; `404` | `PRL_RUN_STATUS_INVALID`; `RESOURCE_NOT_FOUND` | api |
| TC-PRL-026-08 | On screen | Treasury opens a closed run with a cheque employee | "Pagar planilla": the bank, the date, the reference, a number per cheque | "Pagada"; the batch in "Lotes de nómina" with its split | | e2e |
| TC-PRL-026-09 | All by cheque | A closed run whose employees are all paid by cheque, no bank details verified | Pay with `transferReference` and a cheque each; then without it | `400` `NOT_ALLOWED_VALUE`, then `201` | `transferAmount` 0, `transferReference` null, one bank credit line per cheque; the bank file holds its header row only | api |
| TC-PRL-026-10 | The advance paid (T-PRL P2) | An `APROBADA` `ANTICIPO` run with two employees on two pairs; a body with a cheque | Pay with a cheque; pay with the transfer reference only | `422`, `201` | `PRL_CHEQUES_MISMATCH` (an advance is never paid by cheque, as the guard of `payroll_payment` says); the run `PAGADA`; one EG entry debiting `PAYROLL_ADVANCES` per branch, cost centre and business line and crediting the bank with the transfer's one line; the run holds no PL; `amount` = `transferAmount` | api |
| TC-PRL-026-11 | The advance's refusals (T-PRL P2; RUN-2: the cut names its account, so the role's missing account no longer stops it) | A `BORRADOR` `ANTICIPO` run; the advance's preparer, reviewer and approver each holding `payroll.pay`, then a fourth person | Pay each | `409`, `422` three times, `201` | `PRL_RUN_STATUS_INVALID`; `PRL_PAYER_NOT_INDEPENDENT` with `params.role` `PREPARER`, `REVIEWER`, `APPROVER` (never `CLOSER`) | api |
| TC-PRL-026-12 | The advance on screen (T-PRL P2) | Treasury opens an approved advance | "Pagar planilla": the bank, the date, the reference | "Pagada"; the advance in "Lotes de nómina" with its split | | e2e |
| TC-PRL-026-13 | A lot posts NOM and PROV once | An approved run, its lot unpaid, three transfer employees verified | Pay the lot | `201` | Two `PL` entries dated on the period's end: NOM (document `PAYROLL_PAYMENT`) crediting the bank with one line and with no `SALARIES_PAYABLE` line, PROV (document `PAYROLL_LOT`) with the four provisions; each balances; the lot `PAGADO`, the run `PAGADA`; one `payroll_payment.create` audit | api |
| TC-PRL-026-14 | Paid in a closed month | The period's month is closed after the approval | Pay the lot, dated in the next month | `201` | Both entries keep the period's end as `document_date` and post on the recording day (BR-JRN-018, user's list: a lot paid in a closed month posts on the recording day); the payment's `date` is kept, and each bank line's description carries it as a human aid (the reconciliation matches on the entry's date within its window); a complementary lot (sequence 1) released after the close is paid and dated the same way (provisional, logged) | api |
| TC-PRL-026-15 | Transfer and cheques, one line per movement | A lot with two transfer lines and one cheque line | Pay with a reference and a cheque | `201` | NOM credits the bank with two lines (the transfer total, the cheque) and no more; the bank file holds the transfer lines | api |
| TC-PRL-026-16 | The payer bar | The run's preparer, reviewer, approver, a maker (a pay change's proposer), the accountant who answered a case, the manager who released it; then a seventh person | Pay as each | `422` six times, `201` | `PRL_PAYER_NOT_INDEPENDENT` with `params.role` `PREPARER`, `REVIEWER`, `APPROVER`, `MAKER` with `source`, `CASE_DECIDER` twice | api |
| TC-PRL-026-17 | The snapshot is used, not the file | An employee's method or bank details changed after the submission | Pay the lot | `201` | The bank file and the cheque lines follow the snapshot | api |
| TC-PRL-026-18 | A complementary lot | A held employee released after the first lot was paid | Pay the complementary lot from the run's bank; from another bank | `201`; `422` | Only the released employee's lines posted (NOM and PROV for them); `PRL_LOT_BANK_MISMATCH`; the run `PAGADA` when the complementary lot is paid and no case is open | api |
| TC-PRL-026-19 | The loans, the applications and the salary advances move at the lot | A lot with a loan instalment, a 20h run's application and a salary advance | Pay the lot | `201` | The loan's balance lowered for the lot's employees only; the application netted; `SalaryAdvances.settle` called with the lot's employees and NOM's entry id; a `PRL_DEDUCTION_CHANGED` when one moved | api |
| TC-PRL-026-20 | Wrong status | A lot already paid; a dropped lot; a lot of a `BORRADOR` run; a lot's second payment | Pay each | `409` four times | `PRL_LOT_STATUS_INVALID` or `PRL_RUN_STATUS_INVALID` | api |
| TC-PRL-026-21 | A legacy closed run is paid as built | A run `CERRADA` before RUN-1, unpaid | Pay without `lotId` | `201` | One EG debiting `SALARIES_PAYABLE`; the run `PAGADA`; no lot | api |
| TC-PRL-026-22 | Too many lines, no account | A lot whose NOM would hold more than 500 lines; a role with no account | Pay each | `422`, `422` | `PRL_ENTRY_TOO_LARGE` with the count; `PRL_SYSTEM_ACCOUNT_MISSING`; nothing written, the lot `POR_PAGAR` | api |
| TC-PRL-026-23 | The database refuses | The owner role breaks each clause of the lot's payment guard: a payment by the preparer or a maker, a second live payment of a lot, an amount other than the lot's, a lot of another run, a `PAGADA` run with a lot unpaid | Write each | Refused with the clause's own text | `payroll_payment_guard`, `payroll_payment_agrees`, `payroll_run_payment_agrees` | api |
| TC-PRL-026-24 | On screen | Treasury opens an approved run | "Pagar" on its lot: the bank, the date, the reference, a number per cheque | The lot reads "Pagado" and the run "Pagada"; the lot is in "Lotes de pago" | | e2e |
| TC-PRL-026-25 | A NOM line on another account | A lot paid | The owner role changes the account of a NOM debit line (the journal's own guards off) and the proof runs at the commit | Refused: "the lines of its entry are the lot's NOM" | `payroll_payment_agrees` through `payroll_lot_entry_matches` | api |
| TC-PRL-026-26 | A NOM line with another dimension | A lot paid | The owner role removes the cost centre and business line of a NOM debit line | Refused as above | The dimensions are proved line by line | api |
| TC-PRL-026-27 | A PROV line changed | A lot paid | The owner role changes the account of a PROV credit line | Refused: its entry must be a PL referencing the lot with the lines of the lot's own lines | `payroll_lot_entry_agrees` | api |
| TC-PRL-026-28 | NOM and PROV exactly once | A lot paid | Count the live entries; pay the paid lot again; the owner role writes a second live payment | One live NOM and one live PROV; `409`; refused by `payroll_payment_lot_live_uq` | Nothing more posted | api |
| TC-PRL-026-29 | A PROV voided alone | A lot paid | The owner role voids the PROV only | Refused: a paid lot posts its entry on its own document exactly once | `payroll_lot_entry_agrees` | api |
| TC-PRL-026-31 | A PROV with no reference | A lot paid | The owner role clears the PROV's `reference` | Refused: its entry must be a PL referencing the lot | `payroll_lot_entry_agrees` (the header proof fails closed on a NULL) | api |
| TC-PRL-026-32 | Lines written under a savepoint | A lot paid | The owner role changes the account of a NOM debit line and of a PROV credit line inside a `SAVEPOINT` released before the commit | Refused both: the accounts are compared while the lines belong to the transaction in progress or its subtransactions | `payroll_xid_is_ours` | api |
| TC-PRL-026-33 | A paid lot with no live entry, from the lot's or the payment's own row | A lot paid | The owner role voids the PROV (then the NOM) with the journal's own trigger and the row's BEFORE guard off, and touches the lot's (then the payment's) row | Refused at the commit by the lot row's trigger and by the payment row's trigger, not only by the journal's | `payroll_lot_check_tg`, `payroll_payment_check_tg` | api |
| TC-PRL-026-34 | The advance's EG debits the cut's account and is paid by the cut's bank (RUN-2) | An approved advance whose cut chose its own 11204 account and a bank | Pay from another bank, then from the cut's | `422`, `201` | `PRL_LOT_BANK_MISMATCH`; the EG's debit is on the chosen account (TC-PRL-081-05) | api |

---
