### UC-PAY-065: Record a voucher of a petty-cash fund

**Goal:** Account, as it happens, for what the custodian spent from the box.

**Description:** Slice 14c-3 (BR-PAY-048, BR-PAY-043). Body `{ fundId, voucherDate, description, documentKind, documentRef, issuerNit?, issuerName?, accountId, branchId, costCenterId?, businessLineId?, projectId?, amount }`. Only the fund's custodian; posts nothing; the voucher takes the next number of the fund and starts `ABIERTO`.

| Field | Value |
|---|---|
| Primary Actor | The fund's custodian |
| Trigger | "Nuevo comprobante" |

**Preconditions:** Permission `petty_cash.operate`, and the caller is the custodian of the fund.

**Postconditions (Success):** The voucher; one `audit_event` `petty_cash_voucher.record`.

**Revision B3 (V270, T-BUD B3, the list approved 2026-12-14; ADR-0029, BR-REP-034):** the form shows the budget hint beside the voucher's line as it is filled (A1); the body, the record and the answer are unchanged.

**Rules:** BR-PAY-048, BR-PAY-043, BR-REP-034

**Counts:** none.

**API Endpoint:** `POST /api/v1/petty-cash-vouchers` with `Idempotency-Key`; answers `201` with `Location` and `ETag`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Fills the form |
| 2 | System | Validates the body (all faults in one answer) |
| 3 | System | Locks the fund; checks the caller is its custodian and that it is active |
| 4 | System | Checks the date and the dimension values and account, shared |
| 5 | System | Checks the open vouchers plus this one against the fund's amount |
| 6 | System | Takes the next number under the fund's lock, writes the voucher and audits |

#### Error Flows

**E1** `AUTH_FORBIDDEN`. **E2** `VALIDATION_FAILED` (fields; an unknown one). **E3** `PAY_FUND_NOT_CUSTODIAN`. **E4** `PAY_FUND_NOT_ACTIVE`. **E5** `VALIDATION_FAILED` (the date after today; a dimension; `REFERENCE_NOT_FOUND` for the fund). **E6** `PAY_ADJUSTMENT_ACCOUNT_NOT_ALLOWED` (the account: a system role, a bank account, a fund, an item or an excluded group). **E7** `PAY_FUND_OVER_AMOUNT`. **E8** `IDEMPOTENCY_KEY_REQUIRED`, `IDEMPOTENCY_KEY_REUSED`.

#### Alternative Flows

**A1: The budget hint** (BR-REP-034, ADR-0029; web, B3 stage 4): each line already carries its account and dimensions, so with `budget_availability.read` or `budget.read` the web asks UC-REP-040 for them with the document's month, the line's base and `documentType` `PETTY_CASH_VOUCHER` with this document's id; the hint shows beside the line while the document is not posted and warns when the cell would go below zero or past the year's threshold. Nothing is stored or refused because of it.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-065-01 | The custodian records within the amount; another person and an excess are refused | A fund of Q5,000 | The vouchers | `201`, `403`, `422` | number 1, status `ABIERTO`, codes | api |
| TC-PAY-065-02 | The database keeps a fund, its vouchers, its report and its payment together | A funded fund | Owner SQL | refused | messages (the fund's account and close, the voucher's custodian, cap and transitions, the report's lines, the restoring line, the custodian replaced) | api |
| TC-PAY-065-06 | The hint on a voucher on screen (B3; A1) | The shared fund; a cell with nothing left | A voucher on the expense account | The form shows the overdraw warning; the voucher records and its page shows the hint while it is open | `data-warning` | e2e |
