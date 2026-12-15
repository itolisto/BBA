### UC-PAY-043: Submit an expense report of an employee advance

**Goal:** Account for what the employee spent with receipts that have no FEL document, for another person to approve.

**Description:** Slice 14c-2 (BR-PAY-047, BR-PAY-043, R-5 B). Body `{ advanceId, reportDate, lines: [{ description, documentRef, documentDate, issuerName?, accountId, branchId, costCenterId?, businessLineId?, projectId?, amount }] }`, 0 to 100 lines. Posts nothing: it takes a `GAS-YYYY-NNNNNN` number (BR-NUM-002) and starts `PENDIENTE_APROBACION` with its round.

| Field | Value |
|---|---|
| Primary Actor | Treasurer or accountant |
| Trigger | "Nueva liquidación" |

**Preconditions:** Permission `expense_report.create`.

**Postconditions (Success):** The report, its receipts and its round; one `audit_event` `expense_report.submit`.

**Revision B3 (V270, T-BUD B3, the list approved 2026-12-14; ADR-0029, BR-REP-034):** the form shows the budget hint beside each receipt's line as it is filled (A1); the body, the submission and the answer are unchanged.

**Rules:** BR-PAY-047, BR-PAY-043, BR-NUM-002, BR-APR-002, BR-REP-034

**Counts:** none.

**API Endpoint:** `POST /api/v1/expense-reports` with `Idempotency-Key`; answers `201` with `Location` and `ETag`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Fills the form |
| 2 | System | Validates the body (all faults in one answer) |
| 3 | System | Locks the advance |
| 4 | System | Checks the date and each receipt's dimension values and account, shared |
| 5 | System | Checks the receipts' total against the advance's balance |
| 6 | System | Takes the number, submits the round, writes the report and its receipts, audits |

#### Error Flows

**E1** `AUTH_FORBIDDEN`. **E2** `VALIDATION_FAILED` (fields). **E3** `VALIDATION_FAILED`, `REFERENCE_NOT_FOUND` (the advance). **E4** `PAY_ADVANCE_NOT_ALLOWED` (`KIND`: not an employee's). **E5** `PAY_ADVANCE_STATUS_INVALID` (not paid). **E6** `PAY_REPORT_ADVANCE_HAS_REPORT`. **E7** `VALIDATION_FAILED` (the date outside the advance's date and today; a receipt dated after the report). **E8** `PAY_ADJUSTMENT_ACCOUNT_NOT_ALLOWED` (a receipt's account). **E9** `VALIDATION_FAILED` (a dimension). **E10** `PAY_REPORT_ABOVE_BALANCE`. **E11** `IDEMPOTENCY_KEY_REQUIRED`, `IDEMPOTENCY_KEY_REUSED`.

#### Alternative Flows

**A1: The budget hint** (BR-REP-034, ADR-0029; web, B3 stage 4): each line already carries its account and dimensions, so with `budget_availability.read` or `budget.read` the web asks UC-REP-040 for them with the document's month, the line's base and `documentType` `EXPENSE_REPORT` with this document's id; the hint shows beside the line while the document is not posted and warns when the cell would go below zero or past the year's threshold. Nothing is stored or refused because of it.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-043-01 | A report that spends the whole advance posts its entry and settles it | A paid employee advance | Two receipts, then the approval | `201`, `200` | number GAS, entry CO, advance `LIQUIDADO`, balance 0 | api |
| TC-PAY-043-02 | Receipts above the balance, a second live report, an unpaid advance | Paid and unpaid advances | The submissions | `422`, `409`, `409` | codes | api |
| TC-PAY-043-03 | On screen: settle an advance, approve and void the report (slice W1) | A paid employee advance of Q200.00 | "Liquidar" on the advance's page, a receipt of Q200.00; the finance manager approves, then voids | `CONTABILIZADA`, the advance `LIQUIDADO`, then `ANULADA` | The form's balance left, the entry's link, the advance's status, the void's reason | e2e |
| TC-PAY-044-03 | The custodian does not approve the report that replenishes the fund | A pending petty-cash report | The custodian's approval | `422` | `PAY_FUND_CUSTODIAN_APPROVAL`, the vouchers still `EN_REPOSICION`; another person then approves | api |
| TC-PAY-043-05 | A petty-cash report is submitted, approved, rejected and voided; its vouchers follow | A funded fund with vouchers | The calls | `201`, `200` | kind `CAJA_CHICA`, voucher states, the entry's lines, the fund's balance | api |
| TC-PAY-043-06 | A report above the box's balance, an unknown fund, an advance with a fund | A fund never restored | The submissions | `422`, `400` | codes | api |
| TC-PAY-043-07 | On screen: the replenishment page of a fund (slice W2) | A fund with an open voucher and nothing in its box; the treasurer | "Reponer" on the fund's page | The open vouchers picked, the total, and the refusal of a box that cannot cover them; nothing to send with none picked | The rows, the totals, the banner, the disabled button | e2e |
| TC-PAY-043-08 | The hint on a receipt on screen (B3; A1) | A paid advance; a cell with nothing left | A receipt on the expense account for more than is left | The form shows the overdraw warning; the report saves and its page shows the hint while it waits | `data-warning` | e2e |
