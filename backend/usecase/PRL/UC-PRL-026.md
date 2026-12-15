### UC-PRL-026: Pay a closed run: one transfer and a cheque per employee paid by cheque

**Goal:** Treasury pays a run's net: one bank transfer for the employees paid by transfer, and one cheque for each employee paid by cheque (c-124 b, reversed in part by R-40).

**Description:** Slice 20e, revised by T-PRL P1 (R-40, R-48; built 2026-12-14: slice 20e paid an `APROBADA` run's whole net in one bank movement). For a `CERRADA` run, unpaid, from an active GTQ bank account (`BankAccounts` shared, `markUsed`). The payment method is each employee's `payment_method` (`TRANSFERENCIA`, the default, or `CHEQUE`) **read at payment**. The body is `{bankAccountId, date, transferReference, cheques: [{employeeId, number}]}`: `cheques` holds exactly one entry for each employee of the run with a net above 0 whose method is `CHEQUE`, with the cheque's number typed (1 to 20 digits; there is no cheque book or printing), and `transferReference` (3 to 40 characters) is required when at least one such employee is paid by transfer and refused otherwise. Verified bank details (BR-SUP-023) are required **only for the employees paid by transfer**. The payer, whoever creates the payment, is none of the run's preparer, reviewer, approver and closer (BR-PRL-040). One EG entry (origin `PAYROLL`) debits `SALARIES_PAYABLE` per branch, cost centre and business line of the run's lines and credits the bank's account with **one line for the transfer total and one line per cheque**, so each bank movement is one book item (BR-TRE-011); the entry is dated on the payment's date. The transfer reference and each cheque number claim a bank reference of the account (`BankReferences.claim`, kind `PAYROLL_PAYMENT`, `TRANSFERENCIA` and `CHEQUE`; a reference already in use answers treasury's own code, `TRE_REFERENCE_DUPLICATE`). The payment stores `transfer_amount`, `transfer_reference` and its cheques (`payroll_payment_cheque`: employee, number, amount), checked by `amount = transfer_amount + Σ cheques`. The run turns `PAGADA`. 

**The fortnight advance (T-PRL P2, R-44; designed 2026-12-14, not built; BR-PRL-021, BR-PRL-033).** A run of kind `ANTICIPO` (UC-PRL-017) is paid from `APROBADA`: it has no entry and is never `CERRADA`, and the payment guard accepts a `CERRADA` run or an `APROBADA` one of kind `ANTICIPO`. The body, the method of each file (transfer, or a cheque for each `CHEQUE` file), the bank checks, the references and the date (not before the period's end, the 15th) are as above, for the advance each file is owed. The EG (document `PAYROLL_PAYMENT`) debits the role `PAYROLL_ADVANCES` (112040113 in the demo, provisional on a-71; the user's decision T-PRL D-1) for each branch, cost centre and business line of the run's lines instead of `SALARIES_PAYABLE`, and credits the bank as above: one line for each bank movement, the transfer total and one for each cheque (taken from the list's "credits the bank in one line", read as one line per movement so that each movement is one book item, BR-TRE-011); the payment's entry check (`payroll_payment_agrees`) is restated for that role. The payer is none of the run's preparer, reviewer and approver (an advance has no closer). The run turns `PAGADA`. The month's settlement waits for this payment (`PRL_ADVANCE_UNPAID`, UC-PRL-017) and credits the role back with the advance netted (UC-PRL-049); the payment's void is UC-PRL-029.

| Field | Value |
|---|---|
| Primary Actor | Treasury (`payroll.pay`) |
| Trigger | "Pagar planilla" on a closed run |

**Preconditions:** Permission `payroll.pay`.

**Postconditions (Success):** A `payroll_payment` with its cheques and its entry; the run `PAGADA`; an `audit_event` `payroll_payment.create` carrying the method split (the transfer total and count, the cheques' total and count).

**Entities:** `payroll_payment` (`transfer_amount`, `transfer_reference`), `payroll_payment_cheque` (new: `payment_id`, `payroll_employee_id`, `cheque_number`, `amount`, unique per payment and employee), `payroll_employee.payment_method`; `payroll_payment_guard` adds the payer bar and `payroll_payment_agrees` is restated (the amounts, the entry's bank lines).

**Rules:** BR-PRL-033, BR-PRL-021, BR-COA-007, BR-PRL-040, BR-NUM-001, BR-TRE-011, BR-SUP-023, BR-TRE-018, BR-JRN-001

**Implementation Status:** The advance's payment: backend built 2026-12-14 (T-PRL P2; web built 2026-12-15, stage 3: "Pagar planilla" on an `APROBADA` advance, the dialog asking the bank, the date and the transfer's reference only, with a note and no cheque field whatever the files' method; TC-PRL-026-12): paid from `APROBADA` whole by one transfer, **never by cheque** (the guard of `payroll_payment` forbids it, so a body with `cheques` is `PRL_CHEQUES_MISMATCH`; the cheque of this use case's text and TC-PRL-026-10 is not built), every employee needs verified bank details, the EG debits `PAYROLL_ADVANCES` for each branch, cost centre and business line and credits the bank in one line, the payer is none of preparer, reviewer and approver; TC-PRL-026-10 and -11 (`PayrollAdvanceApiTest`). Built (T-PRL P1, 2026-12-14); web built (T-PRL P1 stage 3, 2026-12-15): "Pagar planilla" on a `CERRADA` run for `payroll.pay`, a dialog with the bank, the date, the transfer's reference (only when someone is paid by transfer) and one cheque number per `CHEQUE` employee, the errors `PRL_CHEQUES_MISMATCH`, `PRL_PAYER_NOT_INDEPENDENT`, `PRL_BANK_NOT_VERIFIED` and `TRE_REFERENCE_DUPLICATE` translated; TC-PRL-026-08 and TC-PRL-026-05 (the mismatch) run on screen; the payer bar (TC-PRL-026-06) is the API's. A `CERRADA` run is paid by one transfer for the employees paid by transfer and one cheque for each employee paid by cheque (the method of each labour file read at payment, the files held `FOR SHARE` in id order); the body is `{bankAccountId, date, transferReference, cheques: [{employeeId, number}]}`, `employeeId` being the labour file's id (as the run's adjustments take it). Lock order: the period, the run, the labour files, the transfer employees' bank details (`Employees.lockAll`), the bank account (`markUsed`), the bank references (the transfer, then the cheques by file id), the posting, the payment. The entry credits the bank with one line for the transfer total and one for each cheque (its description names the cheque's number and employee code); a cheque number repeated in a body is `NOT_UNIQUE` by the registry's key (leading zeros do not tell two numbers apart). The payer bar (`PRL_PAYER_NOT_INDEPENDENT`), `PRL_CHEQUES_MISMATCH` (an id outside the run is named by itself) and treasury's `TRE_REFERENCE_DUPLICATE` answer as above; nothing is kept on a refusal. The audit event carries the split (`transferTotal`, `transferCount`, `transferReference`, `chequesTotal`, `chequesCount`). `PayrollPaymentService`; TC-PRL-026-02, -04, -05, -06, -09.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/runs/{id}/payment` with `Idempotency-Key` and `{bankAccountId, date, transferReference, cheques}` |
| 2 | System | Locks the period, then the run (it must be `CERRADA`, or `APROBADA` of kind `ANTICIPO`), the employees in id order (`Employees.lockAll`), the bank account (shared, `markUsed`) |
| 3 | System | Checks the payer is none of the preparer, reviewer, approver and closer; reads each employee's method; checks the bank details of the transfer employees only (BR-SUP-023) and the cheques against the `CHEQUE` employees |
| 4 | System | Claims the bank references: the transfer's, then the cheques' by employee id |
| 5 | System | Posts the entry EG (debit `SALARIES_PAYABLE`; credit the bank: the transfer total, then each cheque) dated on the payment's date, not before the period's end (field `date`, `OUT_OF_RANGE`) |
| 6 | System | Inserts the payment and its cheques; the run `PAGADA`; writes the audit event |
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

**E10: The advance's role names no account** (at Step 5) `PRL_SYSTEM_ACCOUNT_MISSING` (BR-COA-007)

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

#### API Endpoint

`POST /api/v1/payroll/runs/{id}/payment`: synchronous. **`Idempotency-Key` required.** `If-Match` not used (the run's status decides; a second call finds it `PAGADA`).

```json
{ "bankAccountId": "0193…", "date": "2026-12-16", "transferReference": "TR-0015",
  "cheques": [ { "employeeId": "0193…", "number": "004521" } ] }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `PRL_RUN_STATUS_INVALID` (409), `PRL_BANK_NOT_VERIFIED` (422), `PRL_CHEQUES_MISMATCH` (422), `PRL_PAYER_NOT_INDEPENDENT` (422), `PRL_RUN_EMPTY` (422), `PRL_ENTRY_TOO_LARGE` (422), `PRL_SYSTEM_ACCOUNT_MISSING` (422), `TRE_REFERENCE_DUPLICATE` (409), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409).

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
| TC-PRL-026-11 | The advance's refusals (T-PRL P2) | A `BORRADOR` `ANTICIPO` run; the role `PAYROLL_ADVANCES` with no account; the advance's preparer, reviewer and approver each holding `payroll.pay`, then a fourth person | Pay each | `409`, `422`, `422` three times, `201` | `PRL_RUN_STATUS_INVALID`; `PRL_SYSTEM_ACCOUNT_MISSING` with `params.role` `PAYROLL_ADVANCES`; `PRL_PAYER_NOT_INDEPENDENT` with `params.role` `PREPARER`, `REVIEWER`, `APPROVER` (never `CLOSER`) | api |
| TC-PRL-026-12 | The advance on screen (T-PRL P2) | Treasury opens an approved advance | "Pagar planilla": the bank, the date, the reference | "Pagada"; the advance in "Lotes de nómina" with its split | | e2e |

---
