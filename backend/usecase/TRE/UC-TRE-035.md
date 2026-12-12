### UC-TRE-035: Change a petty-cash fund or close it

**Goal:** Move a box's amount or custodian, or close it for good.

**Description:** Slice 14c-3 (BR-TRE-019). Merge patch of `{ name?, custodianUserId?, amount?, status? }` with `If-Match`; `status` only to `CERRADO`. The account and the branch never change. A change that alters nothing answers the fund as it is.

| Field | Value |
|---|---|
| Primary Actor | Finance manager |
| Trigger | "Editar" or "Cerrar fondo" |

**Preconditions:** Permission `petty_cash.configure`.

**Postconditions (Success):** The fund; one `audit_event` `petty_cash_fund.update` or `petty_cash_fund.close`.

**Rules:** BR-TRE-019, BR-PAY-048, BR-APR-007

**Counts:** none.

**API Endpoint:** `PATCH /api/v1/petty-cash-funds/{id}` with `If-Match`; answers `200` with `ETag`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Edits |
| 2 | System | Locks the fund, checks the version |
| 3 | System | Checks the new custodian, the amount against the open vouchers and, to close, the ledger balance and the open documents |
| 4 | System | Updates under the version and audits |

#### Error Flows

**E1** `AUTH_FORBIDDEN`. **E2** `VALIDATION_FAILED` (fields; an unknown one, `status` other than `CERRADO`). **E3** `VERSION_CONFLICT`, `PRECONDITION_REQUIRED`. **E4** `TRE_FUND_STATUS_INVALID` (a closed fund is final). **E5** `TRE_FUND_BALANCE_OPEN`. **E6** `TRE_FUND_HAS_OPEN_DOCUMENTS` (an open voucher, a report or a restoring payment waiting for approval). **E7** `TRE_FUND_AMOUNT_BELOW_OPEN`. **E8** `VALIDATION_FAILED` (the custodian, `REFERENCE_NOT_FOUND`, `REFERENCE_INACTIVE`). **E9** `TRE_FUND_CUSTODIAN_LOCKED` (BR-APR-007, BR-PAY-048: the custodian changes only while the fund has no open voucher and no report or restoring payment waiting for approval, the three a close waits for too; the database refuses the same change in `petty_cash_fund_voucher_guard`). To hand a fund over, resolve or discard the open vouchers and wait for the waiting documents first; only the custodian discards a voucher, so a custodian who has left is replaced after their vouchers are reported or discarded (provisional: an administrator's discard is not built).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-035-01 | A fund changes, and closes only empty and with nothing open | Funds with a voucher open and a balance | The patches | `200`, `409`, `422` | codes, a closed fund final | api |
| TC-TRE-035-03 | The custodian changes only with nothing open or waiting (E9) | A fund with an open voucher; a report waiting; a restoring payment waiting; each then resolved | The patch of `custodianUserId` | `409` while open or waiting, `200` once resolved, the custodian unchanged and no audit event on a refusal | the code, the custodian, the audit events | api |
| TC-TRE-035-04 | The database keeps the custodian around an approval (E9) | A fund with a report and a restoring payment waiting; a posted report | Owner SQL: the custodian swapped and the approval stamped in one transaction, the agreement called with the approver as custodian | each refused with the text of its own clause | the clauses' texts | api |
| TC-TRE-035-02 | On screen: change the amount and close an empty fund (slice W2) | A fund with nothing in its box | "Editar", then "Cerrar fondo" | The new amount; the fund closed with no action left | The amount, the status, the note | e2e |
