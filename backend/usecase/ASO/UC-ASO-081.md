### UC-ASO-081: Post one movement as a DI, with the confirmed accounts

**Goal:** Post a savings record, a manual payment or an applied lot to the ledger as one entry, once.

**Description:** `POST /api/v1/association/postings/{kind}/{id}` (`kind` `SAVING`, `PAYMENT` or `LOT`), with `Idempotency-Key` and a body of **accounts only**, every field optional: `counterpartAccountId` (all kinds), `ordinaryAccountId`, `extraordinaryAccountId`, `employerAccountId` (a saving), `interestAccountId` (a payment and a lot). The permission is `association_entry.post` (provisional: `CONTADOR`, `ADMIN`). **The amounts are the record's; the poster cannot send one, a date or a capital account** (an unknown field is refused). **Lines (BR-ASO-029):** each positive part credits its account, the counterpart debits the sum; a savings withdrawal's negative part debits its account and the counterpart credits; a payment's capital credits the loan's **stored receivable account** (the live disbursement's) and its interest credits `INTEREST_INCOME` unless changed; a lot is **one entry**, its capital grouped per stored receivable account, its interest and its counterpart (`EMPLOYER_RECEIVABLE` by default, as a payroll saving's). One `DI` per movement, origin `ASSOCIATION`, purpose `MAIN`, **reference `AS-<the movement's number>`**, dated on the movement. The movement keeps `entry_id`, `posted_by` and `posted_at` (version one more); the answer is the movement as UC-ASO-080 shows a posted one, with the new `ETag`. **The month is strict:** a movement of a closed month stays in the queue (E9; Open conflict #61).

| Field | Value |
|---|---|
| Primary Actor | A holder of `association_entry.post` |
| Trigger | "Contabilizar" on a movement of the queue |

**Preconditions:** Permission `association_entry.post`; the company is an association; the movement is live and unposted, its date's month open.

**Postconditions (Success):** One `DI` posted; the record holds it; one audit event and one log row `association_entry.post`.

**Rules:** BR-ASO-029, BR-ASO-002

**Prototype:** V338's "Contabilizar" (`ASOC338` L41126-41160, checked 2026-12-20). **Deliberate, brief of 2026-12-20:** accounts only, the capital line fixed, a lot as one entry, the counterpart a chart account (not a bank account), the strict month.

**Counts:** none.

**Implementation Status:** Backend built (T-ASOC S6 stage 1, 2026-12-20): controller, service, the close check, the migration `aso_posting`, api and database tests `TC-ASO-081-*`. Web pending. **Provisional:** the permissions' holders; no bank-book movement; the counterpart not a bank account; the strict month (Open conflict #61).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `POST /api/v1/association/postings/SAVING/{id}` with `Idempotency-Key` and the accounts chosen |
| 2 | System | Runs the checks of "Every authenticated request", the gate, the key and the body |
| 3 | System | Locks the movement in its order (a saving: the member then the saving; a payment: the loan then the payment; a lot: the lot) and reads it |
| 4 | System | Checks that it is live, postable on its own and unposted |
| 5 | System | Resolves each line's account (the body's, else the default) and checks it: active, `POSTING`, no required dimension |
| 6 | System | Builds the lines from the record's parts and checks that a lot's parts equal its total |
| 7 | System | Asks the ledger for the movement's date's period (strict) |
| 8 | System | Posts the `DI` (`Postings.post`), then sets `entry_id`, `posted_by`, `posted_at` and the version |
| 9 | System | Writes the audit event and the log row, answers `200` with the movement and its `ETag` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `association_entry.post` |

**E2: Not an association** (at Step 2) `ASO_NOT_ENABLED` (BR-ASO-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` |

**E3: Bad body or key** (at Step 2) `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS` (BR-ASO-029)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` with `fieldErrors`: no key; a field that is not one of the kind's (`UNKNOWN_FIELD`: an amount, a date, `capitalAccountId`, and `interestAccountId` on a saving); `422` for a key used with another request; `409` while the first request with the key runs |

**E4: Movement not found** (at Step 3) `RESOURCE_NOT_FOUND` (BR-ASO-029)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404`: an unknown kind, an id that is no UUID, an id that is not a movement of the company (another company's included) |

**E5: Not postable** (at Step 4) `ASO_NOT_POSTABLE` (BR-ASO-029)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.reason`: `FROM_LOT` (a lot's own payment), `NOT_LIVE` (a void record, a lot not applied) or `NO_AMOUNT` (nothing to post) |

**E6: Already posted** (at Step 4) `ASO_ALREADY_POSTED` (BR-ASO-029)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.entry` (its number); a double click with another key sees the first posting under the lock; the same key replays the first answer |

**E7: An account is missing or not usable** (at Step 5) `VALIDATION_FAILED` (BR-ASO-029, BR-ASO-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` with `fieldErrors` on the account's field: no account and no default (`REQUIRED`); not an account of the company (`REFERENCE_NOT_FOUND`); inactive (`REFERENCE_INACTIVE`); a group or one that requires a dimension (`NOT_ALLOWED_VALUE`, `params.reason` `GROUP` or `DIMENSION_REQUIRED`); one a system role names (`SYSTEM_ROLE`), one in the group of a subledger role's account (`SUBLEDGER`) or a bank account's ledger account (`BANK_ACCOUNT`), the BR-TRE-005 test, since those move only by their own documents; the counterpart the same as another line's account (`NOT_ALLOWED_VALUE`, `SAME_ACCOUNT`); any account that is some loan's receivable (a stored disbursement account, or a `LOAN_*` default) as the counterpart, the interest or a savings account (`NOT_ALLOWED_VALUE`, `LOAN_RECEIVABLE`) |

**E8: The lot's parts do not equal its total** (at Step 6) `ASO_POSTING_PARTS_MISMATCH` (BR-ASO-029)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.expected` and `params.actual` (cents); the database's agreement refuses it as well |

**E9: The month is not open** (at Step 7) `JRN_PERIOD_CLOSED, JRN_PERIOD_MISSING, JRN_PERIOD_FUTURE` (BR-ASO-029)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.year`, `params.month`; the movement stays in the queue (no late posting; Open conflict #61). **The second line:** a movement is refused at its recording when its month is not open (UC-ASO-020, 021, 065, 066, 069 and the disbursement's UC-ASO-053; the user, 2026-12-21), so only a month that closed after the record was made (a forced close of the nightly pass: the close check blocks a person's) leaves a movement here |

**E10: A stored capital account is not usable** (at Step 8) `JRN_ACCOUNT_INACTIVE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The ledger refuses a line whose stored receivable account is inactive; the capital line cannot be changed to avoid it |

#### Alternative Flows

**A1: A payroll saving** (at Step 5) (BR-ASO-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The counterpart defaults to `EMPLOYER_RECEIVABLE`; the poster may change it; a deposit or a withdrawal has no default counterpart |

**A2: A withdrawal** (at Step 6) (BR-ASO-029)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A negative part debits its savings account and the counterpart credits: the same lines mirrored |

**A3: A lot** (at Step 6) (BR-ASO-026, BR-ASO-029)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | One entry: the capital per stored receivable account, the interest, the counterpart; its own `LOTE` payments carry no entry |

**A4: Posted again after a void** (at Step 4) (BR-ASO-029)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A movement whose posting was voided is posted as a new one, with the same reference; only one entry of a movement is ever live |

#### API Endpoint

`POST /api/v1/association/postings/{kind}/{id}`: synchronous, `Idempotency-Key` required, no `If-Match`. Body `{counterpartAccountId?, ordinaryAccountId?, extraordinaryAccountId?, employerAccountId?, interestAccountId?}` (a saving takes the first four, a payment and a lot the first and the last). `200` with the movement and its `ETag`.

**Sample Request** (invented ids)

```json
{ "counterpartAccountId": "0193d0a0-5a00-7a10-8c01-000000000a03" }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `ASO_NOT_ENABLED` (409), `RESOURCE_NOT_FOUND` (404), `VALIDATION_FAILED` (400), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `ASO_NOT_POSTABLE` (409), `ASO_ALREADY_POSTED` (409), `ASO_POSTING_PARTS_MISMATCH` (422), `JRN_PERIOD_CLOSED` (409), `JRN_PERIOD_MISSING` (409), `JRN_PERIOD_FUTURE` (409), `JRN_ACCOUNT_INACTIVE` (422).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ASO-081-01 | A payroll saving | A saving with ordinary, extraordinary and employer parts; the defaults set | `POST` with no body | `200` | One `DI` `AS-<number>` dated on the saving, three credit lines of the defaults and one debit of `EMPLOYER_RECEIVABLE` of the sum; the record holds `entry_id`, `posted_by`, `posted_at`; `ETag` | api |
| TC-ASO-081-02 | A deposit and a withdrawal | A deposit and a withdrawal; a counterpart account chosen | `POST` each | `200` | The deposit credits the savings account and debits the counterpart; the withdrawal mirrors it; each balances | api |
| TC-ASO-081-03 | A payment | A loan with its disbursement and a manual payment of capital and interest | `POST` with `interestAccountId` | `200` | The capital credits the loan's receivable account, the interest the account chosen, the counterpart debits the amount; a zero part has no line | api |
| TC-ASO-081-04 | The capital line is fixed, and amounts are refused | A payment | `POST` with `capitalAccountId`, `amount`, `date` | `400` | `VALIDATION_FAILED`, `UNKNOWN_FIELD` on each; nothing posted | api |
| TC-ASO-081-05 | An applied lot is one entry | A lot of two loans on two receivable accounts | `POST` | `200` | One `DI` with the capital per receivable account, the interest and the counterpart; the lot's `LOTE` payments hold no entry | api |
| TC-ASO-081-06 | A lot's payment is not posted singly | A `LOTE` payment | `POST` as `PAYMENT` | `409` | `ASO_NOT_POSTABLE` with `reason` `FROM_LOT`; the close check does not count it singly | api |
| TC-ASO-081-07 | Already posted, replay and double click | A posted movement; the same key; another key | `POST` | `409`; replay `200` | `ASO_ALREADY_POSTED`; the replay answers the first answer; one live entry in the ledger | api |
| TC-ASO-081-08 | Accounts | No default and no body; an inactive account; a group; an account requiring a dimension; the counterpart equal to a savings account; the interest account the loan's receivable | `POST` each | `400` | `VALIDATION_FAILED` with the field code and `params.reason` as listed | api |
| TC-ASO-081-18 | A role's, a subledger's and a bank account's account are refused | A system role names an account; `SUPPLIERS` names another and a sibling sits in its group; a bank account's ledger account; a default that is role-named | `POST` a saving with each as the counterpart; a saving whose ordinary default is the role-named account; a payment with the sibling as the interest account | `400` | `NOT_ALLOWED_VALUE` with `params.reason` `SYSTEM_ROLE`, `SUBLEDGER` or `BANK_ACCOUNT` on the field (the default's field when the default is at fault); nothing posted; with the defaults restored the same post goes through | api |
| TC-ASO-081-17 | No loan's receivable is chosen | A disbursed loan; a `LOAN_BONO14` default | `POST` a saving with the loan's receivable as counterpart and as the ordinary account; a payment with it as the interest account; a saving with the `LOAN_BONO14` account as counterpart | `400` | `VALIDATION_FAILED`, `NOT_ALLOWED_VALUE` with `params.reason` `LOAN_RECEIVABLE` on the field; nothing posted; the receivable's balance unchanged | api |
| TC-ASO-081-09 | The receivable follows the book | A disbursement and two posted payments, one voided and posted again | Read the receivable account's balance | The disbursed amount less the capital paid | Equal to the loan's outstanding capital; one live entry per payment | api |
| TC-ASO-081-10 | The database proves the entry | A posting made as the owner with a wrong total, date, reference, capital line or unbalanced | `UPDATE` the record's `entry_id` | Refused at commit | The agreement's message; a record cannot point at another company's, a void one's or a non-`DI` entry; a lot's `LOTE` payment cannot hold an entry | db |
| TC-ASO-081-11 | The month is strict, the second line | A saving recorded while its month was open; the month then closed | `POST` | `409` | `JRN_PERIOD_CLOSED`; the movement is still in the queue and the close check still counts it in its month (recording into the closed month is refused first: TC-ASO-020-10, TC-ASO-021-09, TC-ASO-069-15, TC-ASO-065-11, TC-ASO-066-14) | api |
| TC-ASO-081-12 | A posted record is not voided at its source | A posted saving, a posted payment, a lot's payment after the lot is posted | Void each at its own use case | `409` | `ASO_SAVING_POSTED` (`POSTED`), `ASO_PAYMENT_VOID_REFUSED` (`POSTED`; `FROM_LOT`); never `500` | api |
| TC-ASO-081-13 | The lot's parts | A lot whose `LOTE` rows do not sum to its total (written as the owner with the guards off) | `POST` | `422` | `ASO_POSTING_PARTS_MISMATCH` with `expected` and `actual` | api |
| TC-ASO-081-14 | Permission, gate, tenant, body | No `association_entry.post`; a company without settings; another company's movement; an id that is no UUID; an unknown kind; no `Idempotency-Key` | `POST` each | `403`; `409`; `404`; `404`; `404`; `400` | `AUTH_FORBIDDEN` with `params.permission`; `ASO_NOT_ENABLED`; `RESOURCE_NOT_FOUND` (three); `VALIDATION_FAILED` | api |
| TC-ASO-081-15 | Audit and log | A posting | Read the audit events and the log | One each | `association_entry.post` with the kind, the number, the entry's number, the date and the total | api |
| TC-ASO-081-20 | The close check | An association with two unposted movements in a month, a lot with `LOTE` payments, a zero lot, another company's movement; an ASTRA company | `GET` the month's checks | `200` | `ASO_MOVEMENTS_UNPOSTED` counts the two and the lot once, not the payments, not the zero lot, not the other company's; the close is refused with `PER_DOCUMENTS_PENDING`, holder `ASSOCIATION_MOVEMENT`; ASTRA's list holds no such check | api |
| TC-ASO-081-21 | A lot of nothing is not counted | A lot applied with every deduction at 0 | Read the checks; `GET` the queue | `200` | The count is 0 and the queue is empty (nothing to post) | api |
| TC-ASO-081-22 | The real close of a month | Two unposted savings of a past month; another association's unposted saving of the same month; a company that is not an association | `POST` the period's close for each | `409`; `200`; `200` | `PER_DOCUMENTS_PENDING` with `params.check` `ASO_MOVEMENTS_UNPOSTED`, `holder` `ASSOCIATION_MOVEMENT` and `count` 2, then 1; closes once both are posted; the other company's movement is not counted; the non-association's checks list no such line | api |
| TC-ASO-081-30 | Posting on screen | An unposted saving | Choose the counterpart and post | Screen | The movement moves to "Contabilizadas" with its entry's number (`aso.ledger.spec.ts`; web pending) | e2e |
| TC-ASO-081-31 | A payment's capital line on screen | A manual payment of a loan | Open its post form | Screen | The capital line is the loan's own receivable, read-only; only the counterpart is chosen; the posting is undone by another person (`aso.ledger.spec.ts`; web pending) | e2e |
| TC-ASO-081-32 | The month's close check on screen | An unposted saving of the current month | Open the month's checks in "Períodos" | Screen | `ASO_MOVEMENTS_UNPOSTED` is pending and links to "Integración contable" (`periods.spec.ts`; web pending) | e2e |

---
