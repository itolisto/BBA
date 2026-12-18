### UC-PRL-071: Pay an application from a bank account, posting EG

**Goal:** Treasury pays an authorised benefit application in cash from a bank account, and the books move the money against the benefit's provision.

**Description:** T-PRL P4 (N-41, T-PRL D-2; built 2026-12-15). For an `AUTORIZADA` application, by a holder of `payroll.pay` who is **neither the person who requested it nor the one who approved it** (payroll's own check, BR-PRL-050, as V270 L33873: `PRL_PAYER_NOT_INDEPENDENT`, `params.role` `PROPOSER` or `APPROVER`, an administrator included; the database proves it too). The body is `{bankAccountId, date, method, reference}`: an active GTQ bank account of the company (`BankAccounts` shared, `markUsed`, BR-TRE-008); the payment's `date` (on or after the application's date and not after today); the `method` `TRANSFERENCIA` (`reference` 3 to 40 characters) or `CHEQUE` (`reference` 1 to 20 digits), the voucher that the registry `treasury` owns claims for the bank account (`BankReferences.claim`, document kind `PAYROLL_BENEFIT_PAYMENT`, BR-TRE-018; a reference already in use answers treasury's own `TRE_REFERENCE_DUPLICATE`). **The balance is checked a third time** against the cycle's balance at the application's date less the other `AUTORIZADA` applications (`PRL_BENEFIT_BALANCE_EXCEEDED`).

One entry **EG** (origin `PAYROLL`, document `PAYROLL_BENEFIT_PAYMENT`, already registered in `journal_entry_document_ck` and in `bank_reference_document_kind_ck` by the registration migration `V20261214000000`; nothing is restated here) dated on the payment's `date`, numbered by BR-NUM-001:

- **debit** the benefit's system role, `PROVISION_AGUINALDO`, `PROVISION_BONO14` or, for `INDEMNIZACION`, `PROVISION_SEVERANCE`, for the amount, on the employee's branch, business line and cost centre (the file's dimensions: a file with no cost centre or no business line answers `PRL_EMPLOYEE_DIMENSION_MISSING`, BR-PRL-041);
- **credit** the bank account's ledger account with one line for the amount, so the movement is one book item (BR-TRE-011).

A role that names no account answers `PRL_SYSTEM_ACCOUNT_MISSING` (BR-COA-007). The application turns `PAGADA` with `paid_by`, `paid_at`, `bank_account_id`, `payment_kind`, `payment_reference`, `payment_date` and `entry_id`. **No IGSS contribution and no ISR withholding are posted** (T-PRL D-2, iii, provisional: for severance and for any application made while the employee works; the labour reviewer and the tax reviewer confirm it; an aguinaldo or Bono 14 application's ISR is that of its run, BR-PRL-036). The payment moves no balance except the account's: the amount leaves the cycle's balance as `applied` (UC-PRL-060) until a 20h run nets it. Lock order: the application, the bank account (`FOR SHARE`, `markUsed`), the bank reference, the posting; the file's dimensions are read unlocked. The two deferred triggers that prove the application agrees with its entry (the debit's role and dimensions, the bank line, as `payroll_payment_agrees` does for a run's payment) are written with this use case's migration.

| Field | Value |
|---|---|
| Primary Actor | Treasury (`payroll.pay`) |
| Trigger | "Pagar" on an authorised application in "Lotes de nómina" |

**Preconditions:** Permission `payroll.pay`.

**Postconditions (Success):** The application `PAGADA` with its entry; the bank account's `has_movements` set; the voucher claimed; an `audit_event` `payroll_benefit_application.pay` with the amount, the method and the entry.

**Rules:** BR-PRL-050, BR-SUP-023, BR-PAY-015, BR-TRE-008, BR-TRE-011, BR-TRE-018, BR-NUM-001, BR-COA-007, BR-PRL-041

**Prototype:** V270's payment of an application (L33873: the payer is neither the proposer nor the approver).

**Implementation Status:** Built 2026-12-15 (T-PRL P4 stage 2, backend; web built the same day against hand-written models until the snapshot is regenerated, e2e specs written, run green with the whole suite on 2026-12-18 (releases 0.231.9 and 0.231.10)). The checks run in the order of the flows: status, payer, date, bank details (transfer), bank account, balance, role, dimensions; the database proves the transfer's verified details too (`V20261214540000`).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/benefit-applications/{id}/payment` with `Idempotency-Key` and `{bankAccountId, date, method, reference}` |
| 2 | System | Locks the application (it must be `AUTORIZADA`); checks the payer is neither the requester nor the approver |
| 3 | System | For a transfer, locks the employee's partner record (`Employees.lockAll`) and checks its bank details are verified; locks the bank account (shared, `markUsed`; active, GTQ); validates the date and the voucher |
| 4 | System | Checks the amount against the balance again; claims the bank reference |
| 5 | System | Posts the entry EG (debit the benefit's `PROVISION_*` on the file's dimensions, credit the bank) |
| 6 | System | Marks the application `PAGADA`; writes the audit event |
| 7 | System | `201` with the application and its `ETag` |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.pay` |

**E2: Not found** (at Step 2) `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An application of another company, or not a UUID: `404` |

**E3: Not authorised** (at Step 2) `PRL_BENEFIT_STATUS_INVALID` (BR-PRL-050)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The application is not `AUTORIZADA` (a `PENDIENTE`, a paid one, a second payment included): `409`, `params.status`; the replay of the same `Idempotency-Key` answers the stored `201` |

**E4: The payer is not independent** (at Step 2) `PRL_PAYER_NOT_INDEPENDENT` (BR-PRL-050)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The payer requested or approved the application, an administrator included: `422`, `params.role` `PROPOSER` or `APPROVER`; nothing is written |

**E5: A bad body** (at Steps 3, 4) `VALIDATION_FAILED` (BR-PRL-050)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `bankAccountId` not an account of the company (`REFERENCE_NOT_FOUND`), inactive (`REFERENCE_INACTIVE`) or not in GTQ (`NOT_ALLOWED_VALUE`); `date` before the application's date or after today (`OUT_OF_RANGE`); `method` not `TRANSFERENCIA` or `CHEQUE` (`NOT_ALLOWED_VALUE`); `reference` outside 3 to 40 characters for a transfer (`TOO_SHORT`, `TOO_LONG`) or not 1 to 20 digits for a cheque (`INVALID_FORMAT`); a field missing (`REQUIRED`); an unknown field (`UNKNOWN_FIELD`). `400`, nothing written |

**E5b: Unverified bank details** (at Step 3) `PRL_BANK_NOT_VERIFIED` (BR-PRL-050, BR-SUP-023, BR-PAY-015)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `method` is `TRANSFERENCIA` and the employee's bank details are not verified (the partner's flag, which a change of the details clears): `422`, `params.employees` (the file's code); nothing is written; a `CHEQUE` needs no verified details |

**E6: A bank reference in use** (at Step 4) `TRE_REFERENCE_DUPLICATE` (BR-TRE-018)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The transfer reference or the cheque number is held by another live document of the account: `409`, treasury's own params; nothing written |

**E7: Above the balance** (at Step 4) `PRL_BENEFIT_BALANCE_EXCEEDED` (BR-PRL-050, BR-PRL-048)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The balance fell since the approval (a run's void, a payment of another application): `422`, `params.available` and `params.requested`; nothing written; the application stays `AUTORIZADA` and Treasury asks for it to be voided or the others settled |

**E8: A role names no account** (at Step 5) `PRL_SYSTEM_ACCOUNT_MISSING` (BR-COA-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The benefit's `PROVISION_*` role names no account: `422`, `params.role`; nothing written |

**E9: The file lacks a dimension** (at Step 5) `PRL_EMPLOYEE_DIMENSION_MISSING` (BR-PRL-041)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The file has no cost centre or no business line, so the debit line cannot be placed: `422`, `params.employees` (its code); nothing written |

**E10: The period is not open** (at Step 5) `JRN_PERIOD_CLOSED`, `JRN_PERIOD_MISSING`, `JRN_PERIOD_FUTURE` (BR-JRN-004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The ledger refuses the entry's date as it does every posting: `409`, `params.year` and `params.month`; nothing written |

#### API Endpoint

`POST /api/v1/payroll/benefit-applications/{id}/payment`: synchronous. **`Idempotency-Key` required.** `If-Match` not used (the status decides; a second call finds the application `PAGADA`).

```json
{ "bankAccountId": "0193…", "date": "2027-03-03", "method": "TRANSFERENCIA", "reference": "TR-0042" }
```

The answer is UC-PRL-067's shape with `status` `PAGADA`, `paidBy`, `paidAt`, `bankAccountId` and `payment` `{ "method": "TRANSFERENCIA", "reference": "TR-0042", "date": "2027-03-03", "entryId": "0193…" }`.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `PRL_BENEFIT_STATUS_INVALID` (409), `PRL_PAYER_NOT_INDEPENDENT` (422), `PRL_BANK_NOT_VERIFIED` (422), `PRL_BENEFIT_BALANCE_EXCEEDED` (422), `PRL_SYSTEM_ACCOUNT_MISSING` (422), `PRL_EMPLOYEE_DIMENSION_MISSING` (422), `TRE_REFERENCE_DUPLICATE` (409), `JRN_PERIOD_CLOSED` (409), `JRN_PERIOD_MISSING` (409), `JRN_PERIOD_FUTURE` (409), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-071-01 | An aguinaldo application paid | An `AUTORIZADA` application of Q500.00; an active GTQ bank account; a payer who is neither the requester nor the approver | Pay by transfer with a reference | `201` | `PAGADA` with `paidBy`, `payment` and `entryId`; one EG entry, document `PAYROLL_BENEFIT_PAYMENT`, a debit of Q500.00 to `PROVISION_AGUINALDO` carrying the file's branch, business line and cost centre and a credit of Q500.00 to the bank's account (one line); the reference claimed; `has_movements` set; `audit_event` `payroll_benefit_application.pay`; UC-PRL-060's `applied` rises by Q500.00; no IGSS or ISR line | api |
| TC-PRL-071-02 | Bono 14, severance, by cheque | `AUTORIZADA` applications of Bono 14 and severance | Pay the first by transfer, the second by cheque `004521` | `201` twice | The debits go to `PROVISION_BONO14` and `PROVISION_SEVERANCE`; the cheque claimed as a `CHEQUE` reference | api |
| TC-PRL-071-03 | The payer bar | An `AUTORIZADA` application; the requester, the approver (an administrator among them) each holding `payroll.pay`; then a third person | Pay as each | `422` twice; `201` | `PRL_PAYER_NOT_INDEPENDENT` with `role` `PROPOSER` then `APPROVER`; the application still `AUTORIZADA`; the owner role writing `paid_by` equal to `proposed_by` is refused by the check | api |
| TC-PRL-071-04 | Not authorised, a second payment, a replay | A `PENDIENTE` application; a paid one; the same key again | Pay each | `409`, `409`, the stored `201` | `PRL_BENEFIT_STATUS_INVALID` with `params.status`; one entry only | api |
| TC-PRL-071-05 | A bad body | An inactive account; a USD account; a date before the application's; tomorrow; `method` `EFECTIVO`; a cheque `12A`; a transfer reference of 2 characters | Pay each | `400 VALIDATION_FAILED` | `REFERENCE_INACTIVE`, `NOT_ALLOWED_VALUE`, `OUT_OF_RANGE`, `INVALID_FORMAT`, `TOO_SHORT`; nothing written, no reference kept | api |
| TC-PRL-071-06 | The reference in use | A cheque number claimed by another document of the account | Pay with it | `409` | `TRE_REFERENCE_DUPLICATE`; the application `AUTORIZADA`; no entry | api |
| TC-PRL-071-07 | The balance, the role, the dimensions | A balance that fell below the amount after the approval; `PROVISION_BONO14` with no account; a file with no cost centre | Pay each | `422` three times | `PRL_BENEFIT_BALANCE_EXCEEDED` with `params.available`; `PRL_SYSTEM_ACCOUNT_MISSING` with `params.role`; `PRL_EMPLOYEE_DIMENSION_MISSING` with the file's code; nothing written | api |
| TC-PRL-071-08 | A closed period | The payment's date in a closed month | Pay | `409` | `JRN_PERIOD_CLOSED`; nothing written | api |
| TC-PRL-071-09 | The database keeps the posting | Owner SQL | Mark an application `PAGADA` with another document's entry, with the wrong debit role, with a bank line other than the bank account's ledger account, or with an amount other than the entry's | Refused each | The deferred check's own text; nothing commits | api |
| TC-PRL-071-10 | No permission, another tenant | A user with `payroll_change.approve` only; an application of company B | Pay each | `403`, `404` | `params.permission` `payroll.pay`; `RESOURCE_NOT_FOUND` | api |
| TC-PRL-071-11 | On screen | Treasury; an authorised application | "Pagar": the bank, the date, the reference | The application "Pagada"; out of the queue | | e2e |
| TC-PRL-071-12 | Unverified bank details | A file whose partner record has no verified bank details; an `AUTORIZADA` application | Pay by transfer; pay by cheque | `422`, `201` | `PRL_BANK_NOT_VERIFIED` with `params.employees` the file's code; no entry for the refusal; the cheque pays | api |

---
