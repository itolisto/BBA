### UC-PAY-046: Void a posted expense report

**Goal:** Undo a settlement entered by mistake; the advance is open again.

**Description:** Slice 14c-2 (BR-PAY-047, BR-APR-007). A person with `expense_report.void` other than the submitter voids a posted report with a reason: the entry is reversed on its date, or today once its month is closed (BR-JRN-019), the report becomes `ANULADO` and the advance `PAGADO`.

| Field | Value |
|---|---|
| Primary Actor | Finance manager |
| Trigger | "Anular" |

**Preconditions:** Permission `expense_report.void`; not the submitter.

**Postconditions (Success):** The report `ANULADO`, the reversal, the advance `PAGADO`; one `audit_event` `expense_report.void`.

**Rules:** BR-PAY-047, BR-APR-007, BR-JRN-019

**Counts:** none.

**API Endpoint:** `POST /api/v1/expense-reports/{id}/void` with `{ "reason": "..." }` and `If-Match`; answers `200`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Voids with a reason |
| 2 | System | Locks the report, refuses its submitter, checks status and version |
| 3 | System | Locks the advance |
| 4 | System | Reverses the entry (none for a report with no receipts) |
| 5 | System | Sets the statuses, audits |

#### Error Flows

**E1** `AUTH_FORBIDDEN`. **E2** `JRN_VOID_BY_AUTHOR`. **E3** `PAY_REPORT_STATUS_INVALID`. **E4** the ledger's refusals of a void (a period, a bank match). **E5** `VALIDATION_FAILED` (reason). **E6** `VERSION_CONFLICT`, `VERSION_REQUIRED`. **E7** `RESOURCE_NOT_FOUND`.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-046-01 | The void reopens the advance; its payment cannot be voided under a live report | A posted report | Void; submit again; void the advance's payment | `200`, `201`, `409` | reversal, advance `PAGADO`, `PAY_ADVANCE_IN_USE` | api |
| TC-PAY-046-02 | The database keeps an employee's payment, an advance and a report together | A posted report | Each break as the owner | every one refused | no drift | api |
| TC-PAY-046-03 | The database keeps an employee's payment to its own advances and its own employee | A paid employee advance | A forged payment of a supplier, of another employee's advance, with an invoice line, by ACH with unverified details, for an inactive employee, and an advance settled with no report, as the owner | every one refused; the same forgery within its rules commits | no drift | api |
| TC-PAY-046-05 | A petty-cash report of a closed fund is not voided | A fund emptied by the report and closed | The void | `409` | `PAY_FUND_NOT_ACTIVE` | api |
| TC-PAY-046-04 | A petty-cash report is not voided when the box would then exceed its amount | A fund restored after the report | The void | `422` | `PAY_FUND_RESTORE_ABOVE`, the voucher still `REPUESTO` | api |
