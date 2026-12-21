### UC-ASO-053: Record the disbursement of an authorised loan and post its EG; the loan goes `VIGENTE`

**Goal:** The treasurer pays out an authorised loan by cheque, ACH or electronic transfer, so that the money leaves the bank account, the member's receivable is booked and the loan becomes current.

**Description:** Body: `loanId`, `method` (`CHEQUE`, `ACH` or `ELECTRONICO`), `bankAccountId`, `reference` (a cheque's 1 to 20 digits, a transfer's 3 to 40 characters, BR-PAY-016), `amount` and `disbursedOn` (what the review showed and the treasurer confirmed, "Confirmo el documento, el monto y el beneficiario", V338 L28381) and, optionally, `receivableAccountId`. `Idempotency-Key` required. The permission is `association_disbursement.create`, held in the demo association by `TESORERIA` and `ADMIN` and never by a seat profile (`ASO_PRESIDENCIA`, `ASO_VICEPRESIDENCIA`, `ASO_TESORERIA_JD`). **The order:** the loan must be `AUTORIZADO` (`ASO_LOAN_STATUS_INVALID`, `params.action` `DISBURSE`; a loan with a live disbursement is `VIGENTE`, so a second is refused by this and by the database's unique live row). **The amount is the approved amount and the date the planned date**: an `amount` or `disbursedOn` that is not the order's is `ASO_DISBURSEMENT_MISMATCH` (422, `params.field` `AMOUNT` or `DATE`; a planned date after today in Guatemala adds `params.reason` `FUTURE`: the money cannot leave before its date). **The recorder** is neither of the release's two signers, whatever profile they hold, the administrator included (`ASO_DISBURSER_NOT_INDEPENDENT`, 422, `params.seat`; BR-ASO-021, BR-APR-007's family). **Re-checked at the disbursement itself** (money leaves now, not at the release): the member is still `ACTIVO` (`ASO_MEMBER_NOT_ACTIVE`, 422, `params.status`); for every method the member's identity (name and employer code, the SHA-256 of UC-ASO-044) is still the credit's (`ASO_MEMBER_CHANGED`, 409: a cheque is paid to a name); for a transfer (`ACH` or `ELECTRONICO`) in addition the member has bank details (`ASO_BANK_MISSING`, 422) that another person verified (`ASO_BANK_NOT_VERIFIED`, 422, BR-ASO-004), whose current payee fingerprint (the canonical JSON of bank code, account type and account number, SHA-256, the function UC-ASO-050 used) is still the one frozen at the release (`ASO_PAYEE_CHANGED`, 409: a changed account needs a new release; a cheque can still pay the order), and the destination-bank check of BR-PAY-042, **copied into the association** (an `ACH` needs the member's bank to differ from the paying account's, an `ELECTRONICO` the same bank, a bank with no code fits neither: `ASO_DESTINATION_BANK`, 422, `params.method` and `params.reason` `UNKNOWN`, `SAME` or `DIFFERENT`; moving the check to `treasury.api` is in the backlog, BR-ASO-021). **The bank account** is an active GTQ account of the company, locked and marked used (`BankAccounts.markUsed`). **The receivable account** the EG debits is `receivableAccountId` when the recorder names one (an active posting account of the company whose chart code starts with `112`, the receivable group, BR-ASO-021; the same holds for the default), else the product's `LOAN_FINANCIAMIENTO`, `LOAN_EXTRAFINANCIAMIENTO`, `LOAN_BONO14` or `LOAN_AGUINALDO` default of BR-ASO-002; with none named and no default set the body is `VALIDATION_FAILED` on `receivableAccountId` (`REQUIRED`); it is never the bank account's own ledger account. **The reference** is claimed in the bank-reference registry (`BankReferences.claim`, kind = the method, document type `ASSOCIATION_DISBURSEMENT`, BR-TRE-018): a reference already held on the account as the same kind answers `TRE_REFERENCE_DUPLICATE`. The disbursement is numbered `DS-YYYY-NNNNNN` (from the counter of `DS-` of the year of the planned date, BR-NUM-002; its row is the lock, taken after the member's and the loan's row locks). **The EG** (`Postings.post`, origin `ASSOCIATION`, type `EG`, document `ASSOCIATION_DISBURSEMENT`, purpose `MAIN`, dated the planned date, reference the `DS-` number) has **exactly one debit on the receivable account and one credit on the bank account's ledger account, each for the amount, with no dimensions** (BR-ASO-021, BR-JRN-014); it copies no other entry's lines, so no line exemption applies (BR-JRN-016 is about a receipt's copies); the planned date's month must be open: the ledger's strict period check applies and BR-JRN-018's late posting does not (`JRN_PERIOD_CLOSED`, `JRN_PERIOD_MISSING`, `JRN_PERIOD_FUTURE`, BR-JRN-004). The loan then goes `VIGENTE` with its `balance` the approved amount, no interest due and no arrears (S5's payments move them afterwards). The disbursement row keeps the method, the bank account's id, the reference and the order's frozen payee fingerprint, **never the account number**. Lock order: the loan `FOR NO KEY UPDATE`, the member `FOR SHARE`, the bank account (`markUsed`), the bank reference, the number, the posting, the insert, then the loan's update (the database's guards take the same order). A replay of the `Idempotency-Key` answers the stored `201`. Audit `association_disbursement.create` (INFO) and an `association_log` row (codes, numbers, dates and amounts only: never the account number or free text).

| Field | Value |
|---|---|
| Primary Actor | The treasurer (`association_disbursement.create`) |
| Trigger | "Registrar desembolso" on an order of "Desembolso de préstamos", after the review |

**Preconditions:** Permission `association_disbursement.create`; the loan is `AUTORIZADO` with its order; the caller signed neither side of the release; the planned date's month is open.

**Postconditions (Success):** One `association_disbursement` row (`DS-YYYY-NNNNNN`, `REGISTRADO`, version 1) with its posted EG (`entry_id`); the bank reference claimed; the bank account marked used; the loan `VIGENTE` (balance the approved amount, interest due and arrears 0, version one higher); `association_disbursement.create` in the audit and the log.

**Rules:** BR-ASO-021, BR-ASO-002, BR-ASO-004, BR-ASO-020 (the other modules' rules it relies on are cited in its flows and in BR-ASO-021's Related)

**Prototype:** V338's association layer (`ASOC338` `desembolso335` L28417, the booking L28370-28410, the form L28380-28402; the list `docs/decisions/lists/v338/T-ASOC.md`, "S4: The credit workflow and the disbursement"): ported with the deliberate changes of the list (the EG posts through `Postings` and the registry; V338's "transferencia" is offered as `ACH` or `ELECTRONICO` with BR-PAY-042's check; the receivable account may be changed by the recorder; the recorder is neither of the release's signers; V338's per-browser records are not ported).

**Counts:** none (an action on one loan).

**Implementation Status:** Backend implemented (S4 stage 3, 2026-12-20): `AssociationDisbursementService.create`, `POST /api/v1/association/disbursements`, `AssociationDisbursementApiTest` (TC-ASO-053-01..11); the database side is the migration `V20261219060200__aso_disbursement`; web pending (stage 4: the screen is built, 2026-12-20, and its e2e cases are written, not yet run). Numbering since 2026-12-21 (V338:Q17): `TIPO-YYYY-NNNNNN` from `NumberSequences` (migration `V20261219062400__aso_numbering`).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Web sends `POST /api/v1/association/disbursements` with the body and `Idempotency-Key` |
| 2 | System | System runs the checks of "Every authenticated request", validates the body and answers a replay of the key with the stored response |
| 3 | System | System locks the loan `FOR NO KEY UPDATE` and checks that it is `AUTORIZADO`, that `amount` and `disbursedOn` are the order's, that the date is not after today, and that the caller signed neither side of the release |
| 4 | System | System locks the member `FOR SHARE` and checks that the member is `ACTIVO` and that the identity fingerprint is the loan's; for a transfer it checks the verified bank details, the payee fingerprint and the destination bank |
| 5 | System | System locks the bank account and marks it used (`BankAccounts.markUsed`), and resolves the receivable account (the body's, else the product's `LOAN_*` default) |
| 6 | System | System claims the reference (`BankReferences.claim`, kind = the method) |
| 7 | System | System takes the number `DS-YYYY-NNNNNN` from the counter of `DS-` of the planned date's year |
| 8 | System | System posts the EG (`Postings.post`): debit the receivable account, credit the bank account's ledger account, each for the amount, on the planned date |
| 9 | System | System inserts the disbursement with its `entry_id` and moves the loan to `VIGENTE` with its opening balance (a conditional update on the version it read under the lock) |
| 10 | System | System writes the audit event and the log row and answers `201` with the disbursement, its `ETag` and `Location` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `association_disbursement.create` |

**E2: Not an association** (at Step 2) `ASO_NOT_ENABLED` (BR-ASO-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` (the administrator is refused alike) |

**E3: Invalid body** (at Step 2) `VALIDATION_FAILED` (BR-ASO-021, BR-PAY-016, BR-TRE-018)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` with `fieldErrors`: a field missing (`REQUIRED`); an id that is no UUID (`INVALID_FORMAT`); `method` outside the three (`NOT_ALLOWED_VALUE`); `reference` out of its shape (`TOO_SHORT`, `TOO_LONG`, `INVALID_FORMAT`); `bankAccountId` or `receivableAccountId` not an account of the company (`REFERENCE_NOT_FOUND`), the bank account inactive (`REFERENCE_INACTIVE`) or not in GTQ (`NOT_ALLOWED_VALUE`); no `receivableAccountId` and no `LOAN_*` default for the product (`REQUIRED`); `receivableAccountId` (named, or the default) that is not an active posting account under `112`, or is the bank account's own ledger account (`NOT_ALLOWED_VALUE`); an unknown field (`UNKNOWN_FIELD`) |

**E4: Loan not found** (at Step 3) `RESOURCE_NOT_FOUND` (BR-ASO-021)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404` (no such loan, or another company's) |

**E5: The loan is not awaiting its disbursement** (at Step 3) `ASO_LOAN_STATUS_INVALID` (BR-ASO-021)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.status` and `params.action` `DISBURSE`: any status but `AUTORIZADO` (a second disbursement of a `VIGENTE` loan included); nothing is written |

**E6: The amount or the date is not the order's** (at Step 3) `ASO_DISBURSEMENT_MISMATCH` (BR-ASO-021)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.field` `AMOUNT` or `DATE`, and `params.reason` `FUTURE` when the planned date is after today; nothing is written |

**E7: The recorder signed the release** (at Step 3) `ASO_DISBURSER_NOT_INDEPENDENT` (BR-ASO-021, BR-APR-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.seat`: the caller is the first or the second signer of the release, whatever profile they hold (an `ADMIN` who signed included); nothing is written |

**E8: The member is not active** (at Step 4) `ASO_MEMBER_NOT_ACTIVE` (BR-ASO-003, BR-ASO-021)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.status`: the member left or is not active since the loan was authorised; nothing is written |

**E9: The member's identity changed** (at Step 4, every method) `ASO_MEMBER_CHANGED` (BR-ASO-021)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409`: the member's name or employer code is not what the credit was approved for (a cheque is paid to a name); nothing is written |

**E10: No verified bank details** (at Step 4, a transfer) `ASO_BANK_MISSING, ASO_BANK_NOT_VERIFIED` (BR-ASO-004, BR-ASO-021)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422`: the member has no bank details (`ASO_BANK_MISSING`) or they are not verified (`ASO_BANK_NOT_VERIFIED`; a change clears the verification); a cheque needs neither |

**E11: The payee changed since the release** (at Step 4, a transfer) `ASO_PAYEE_CHANGED` (BR-ASO-021, BR-ASO-020)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409`: the member's current bank code, type and number do not hash to the fingerprint frozen at the release; the loan stays `AUTORIZADO` and nothing is written (a cheque can pay the order) |

**E12: The destination bank does not fit the method** (at Step 4, a transfer) `ASO_DESTINATION_BANK` (BR-PAY-042, BR-ASO-021)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.method` and `params.reason`: `UNKNOWN` (either bank has no code), `SAME` (an `ACH` to the paying account's own bank) or `DIFFERENT` (an `ELECTRONICO` to another bank) |

**E13: The reference is in use** (at Step 6) `TRE_REFERENCE_DUPLICATE` (BR-TRE-018)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.documentType` and `params.documentId` of the live holder of the reference on that account as that kind; nothing is written |

**E14: The period is not open** (at Step 8) `JRN_PERIOD_CLOSED, JRN_PERIOD_MISSING, JRN_PERIOD_FUTURE` (BR-JRN-004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The ledger refuses the entry's date as it does every posting: `409`, `params.year` and `params.month`; nothing is written (BR-JRN-018 is not applied to a disbursement) |

**E15: The loan changed meanwhile** (at Step 9) `ASO_LOAN_STATUS_INVALID` (BR-ASO-021)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The conditional update finds another version: the transaction rolls back (the entry and the claim with it) and answers `409` as E5 |

**E16: Same key, another request** (at Step 2) `IDEMPOTENCY_KEY_REUSED` (BR-ASO-021)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422`; the same request with the same key answers the stored `201` and writes nothing again |

#### Alternative Flows

**A1: A cheque** (at Step 4) (BR-ASO-021)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The member needs no verified details and no destination check, but is still `ACTIVO` (E8) and the identity fingerprint is still compared (E9) |

**A2: Another receivable account** (at Step 5) (BR-ASO-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The body names `receivableAccountId`: the EG debits it instead of the product's default |

#### API Endpoint

`POST /api/v1/association/disbursements`: synchronous. **`Idempotency-Key` required**; `If-Match` not used (the loan's status decides). Body:

```json
{ "loanId": "uuid", "method": "ACH", "bankAccountId": "uuid", "reference": "ACH-20261220-01",
  "amount": 300000, "disbursedOn": "2026-12-20", "receivableAccountId": "uuid" }
```

Answers `201` with `ETag` (the disbursement's version, the `If-Match` of its void), `Location` (the loan's detail, `/api/v1/association/loans/{loanId}`, which carries the live `disbursement`; UC-ASO-043) and `DisbursementResponse`: `id`, `number`, `loanId`, `orderNumber`, `loanNumber`, `memberId`, `memberNumber`, `memberName`, `method`, `bankAccountId`, `reference`, `disbursedOn`, `amount`, `receivableAccountId`, `entryId`, `status`, `createdBy`, `createdAt`, `version`, and the loan's `status` (`VIGENTE`) and `version`. The account number is never in the answer. It writes an `audit_event` (`association_disbursement.create`, INFO).

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `ASO_NOT_ENABLED` (409), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `ASO_LOAN_STATUS_INVALID` (409), `ASO_DISBURSEMENT_MISMATCH` (422), `ASO_DISBURSER_NOT_INDEPENDENT` (422), `ASO_MEMBER_NOT_ACTIVE` (422), `ASO_MEMBER_CHANGED` (409), `ASO_BANK_MISSING` (422), `ASO_BANK_NOT_VERIFIED` (422), `ASO_PAYEE_CHANGED` (409), `ASO_DESTINATION_BANK` (422), `TRE_REFERENCE_DUPLICATE` (409), `JRN_PERIOD_CLOSED` (409), `JRN_PERIOD_MISSING` (409), `JRN_PERIOD_FUTURE` (409), `IDEMPOTENCY_KEY_REUSED` (422).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ASO-053-01 | A cheque is disbursed | A loan `AUTORIZADO` released by signers S1 and S2; a treasurer T with `association_disbursement.create` who is neither; an active bank account; the product's `LOAN_*` default set | `POST` as T with a cheque number | `201` | `DS-YYYY-NNNNNN`, `REGISTRADO`; the loan `VIGENTE` with `balance` the amount, `interestDue` 0 and `arrears` 0, its version one higher; the EG posted (origin `ASSOCIATION`, type `EG`, document `ASSOCIATION_DISBURSEMENT`, reference the `DS-` number, the planned date) with exactly one debit on the product's receivable account and one credit on the bank account's ledger account, each the amount; audit and log hold codes and amounts only | api |
| TC-ASO-053-02 | A transfer is disbursed | A loan `AUTORIZADO` whose member has verified details at a bank other than the paying account's; another whose member banks at the paying account's bank | `POST` an `ACH` on the first; an `ELECTRONICO` on the second | `201` each | The reference is claimed as that kind on that bank account; the bank account is marked used; the row holds the method, the bank account id, the reference and the order's payee fingerprint and no account number; the answer, the audit event and the log hold no account number | api |
| TC-ASO-053-03 | A reference already in use | A live record holding `X` as `CHEQUE` on the account (a supplier payment, a payroll payment); a free `X` as `ACH` | `POST` a cheque `X`; an `ACH` `X` | `409`; `201` | `TRE_REFERENCE_DUPLICATE` with the holder's `documentType` and `documentId`; the refusal writes nothing (no entry, claim or number, the loan still `AUTORIZADO`); the kinds are separate | api |
| TC-ASO-053-04 | A transfer needs verified details that still match the order | A member with no bank details; one with details not verified (changed after the release, which clears the flag); one whose details changed and were verified again after the release | `POST` an `ACH` on each; a cheque on each | `422`; `422`; `409`; `201` each | `ASO_BANK_MISSING`; `ASO_BANK_NOT_VERIFIED`; `ASO_PAYEE_CHANGED`, the loan still `AUTORIZADO`; a cheque pays every one whose member is active and unchanged | api |
| TC-ASO-053-05 | The destination bank | A paying account whose bank code is `A`; members with a verified account at `A`, at `B` and at a bank with no code; a paying account with no code | `ACH` to `A`; `ACH` to `B`; `ELECTRONICO` to `A`; `ELECTRONICO` to `B`; each with the no-code bank or account | `422`; `201`; `201`; `422`; `422` | `ASO_DESTINATION_BANK` with `params.method` and `params.reason` `SAME`, `DIFFERENT`, `UNKNOWN`: BR-PAY-042's table | api |
| TC-ASO-053-06 | The recorder signed neither side | A loan released by S1 (an `ADMIN` holding both disbursement codes) and S2; a treasurer T | `POST` as S1; as S2; as T | `422`; `422`; `201` | `ASO_DISBURSER_NOT_INDEPENDENT` with `params.seat` for both signers (the administrator is bound alike); the refusals write nothing; the database refuses a signer's insert too (TC-ASO-053-12) | api |
| TC-ASO-053-07 | The order's amount and date | A loan whose planned date is today; another whose planned date is tomorrow | `POST` with the amount less one cent; with another date; on the second loan with its own date | `422`; `422`; `422` | `ASO_DISBURSEMENT_MISMATCH` with `params.field` `AMOUNT`, `DATE`, and `DATE` with `params.reason` `FUTURE`; nothing written | api |
| TC-ASO-053-08 | The member is re-checked at the disbursement | A loan `AUTORIZADO` whose member is made `INACTIVO`; a second loan whose member's name was edited after the credit | `POST` a cheque on each; the first member `ACTIVO` again, `POST` again | `422`; `409`; `201` | `ASO_MEMBER_NOT_ACTIVE` with `params.status`; `ASO_MEMBER_CHANGED` for a cheque too; the loan still `AUTORIZADO` and no entry, claim or number after a refusal | api |
| TC-ASO-053-09 | Status and a second disbursement | Loans `APROBADO`, `EN_LIBERACION`, `RECHAZADO` and `AUTORIZADO`; the last disbursed once | `POST` on each; a second `POST` on the disbursed loan with a new key; two requests at once on a fresh loan | `409` each; `409`; `201` and `409` | `ASO_LOAN_STATUS_INVALID` with `params.status` and `params.action` `DISBURSE`; exactly one live disbursement and one entry per loan | api |
| TC-ASO-053-10 | The receivable account is a posting account of the `112` group | A loan whose product default is set; the same naming another posting account under `112`; an expense account, the bank account's own ledger account, a group under `112`, an account outside `112` and another company's account named; a default outside `112`; a product with no default and none named | `POST` each | `201`; `201`; `400` each; `400`; `400` | The EG debits the default, then the named account; `VALIDATION_FAILED` on `receivableAccountId` with `NOT_ALLOWED_VALUE` (`REFERENCE_NOT_FOUND` for another company's, `REQUIRED` for none); no entry for a refusal | api |
| TC-ASO-053-11 | A closed period, the bank account, the body, idempotency | A loan whose planned date is in a closed month; an inactive bank account; a bank account of another company; a cheque number `ABC`; an unknown field; a replayed key; the same key with another amount | `POST` each | `409`; `400`; `400`; `400`; `400`; the first `201` again; `422` | `JRN_PERIOD_CLOSED` with `params.year` and `params.month`, nothing written; `VALIDATION_FAILED` with `REFERENCE_INACTIVE`, `REFERENCE_NOT_FOUND`, `INVALID_FORMAT`, `UNKNOWN_FIELD`; the replay writes no second row and consumes no number; `IDEMPOTENCY_KEY_REUSED` | api |
| TC-ASO-053-12 | The database writes a disbursement only for an `AUTORIZADO` loan, once live, whole, by a person who signed neither side | Loans in several shapes and rows of every kind | Rows with another amount, date or fingerprint, a date after today, a signer as recorder, a transfer to unverified details, an inactive bank account or member, a second live row, a duplicate number; delete; truncate | Each refused; the whole row accepted | The guard's messages and the unique indexes by name; the owner cannot delete or truncate (`AssociationDisbursementDatabaseTest`) | db |
| TC-ASO-053-13 | The database keeps the disbursement, its entry, its claim and its loan in agreement at commit | An entry, a claim, a row and a loan in every combination | Wrong total, date, reference, accounts; no claim or another kind; the loan left `AUTORIZADO`; an entry with no row; a live disbursement's entry reversed alone | Each refused at commit; the whole one accepted | The messages of `association_disbursement_agrees` and the two deferred triggers; nothing of a refusal stays | db |
| TC-ASO-053-14 | The database moves a loan to `VIGENTE` only with its live disbursement and the opening standing | An `AUTORIZADO` loan with and without a disbursement | The move by another updater, with a wrong balance, interest or arrears, another column, a version jump; `PAGADO` straight from `AUTORIZADO` (a `VIGENTE` loan reaches it only through a payment, UC-ASO-069); the standing check | Each refused | The loan guard's messages and `association_loan_standing_ck`; every earlier clause of the guard stands | db |
| TC-ASO-053-15 | The database isolates the disbursements by company and grants the application only its columns | Two companies | Read and write from the other company; the privileges of the application role | Refused | No row seen; insert and update only on the listed columns; from S5 the application's update privilege on the loan also covers `payments_applied` and `instalments_taken` (moved only with a payment, UC-ASO-069), never an insert of them | db |
| TC-ASO-053-16 | On screen | The treasurer, an order, a member with verified details | Pick the order, the method, the account and the reference; review and confirm; record | The receipt shows the `DS-` number and the order leaves the list (`aso.disbursements.spec.ts`) | | e2e |
| TC-ASO-053-17 | On screen: a transfer needs verified details | A loan `AUTORIZADO` whose member's bank details are set and not verified | The treasurer opens "Registrar desembolso"; a transfer by the API | Only the cheque is offered and each transfer says another person must verify; the API refuses a transfer with `ASO_BANK_NOT_VERIFIED` and the loan stays `AUTORIZADO` (`aso.disbursements.spec.ts`) | | e2e |
| TC-ASO-053-18 | On screen: a transfer is recorded to verified details | A loan `AUTORIZADO` whose member has verified details at Banco Industrial | The treasurer picks ACH, the BAC account and a reference; review and confirm; record | The review names the payee's whole account number; the receipt shows the `DS-` number and the loan is `VIGENTE` (`aso.disbursements.spec.ts`) | | e2e |

---
