### UC-PAY-044: Approve an expense report, which posts it and settles the advance

**Goal:** Another person signs the settlement.

**Description:** Slice 14c-2 (BR-PAY-047). The engine applies BR-APR-002 and closes the one-step round. The advance must still be paid and hold exactly the receipts' total. One entry of type `CO` dated the report date (BR-JRN-018): a debit for each receipt on its account with its dimensions, and a credit of the total on the advance's account with the advance's branch; none for a report with no receipts. The report becomes `CONTABILIZADO` and the advance `LIQUIDADO`.

| Field | Value |
|---|---|
| Primary Actor | Finance manager |
| Trigger | "Aprobar" |

**Preconditions:** Permission `expense_report.approve`; not the submitter.

**Postconditions (Success):** The report `CONTABILIZADO`, its entry, the advance `LIQUIDADO`; one `audit_event` `expense_report.approve`.

**Rules:** BR-PAY-047, BR-APR-002, BR-JRN-018, BR-JRN-014

**Counts:** none.

**API Endpoint:** `POST /api/v1/expense-reports/{id}/approve` with `If-Match`; answers `200`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Approves |
| 2 | System | Locks the report; checks status and version |
| 3 | System | Applies the round's approval |
| 4 | System | Locks the advance |
| 5 | System | Checks it is paid and holds exactly the total |
| 6 | System | Posts the entry, sets the statuses, audits |

#### Error Flows

**E1** `AUTH_FORBIDDEN`. **E2** `RESOURCE_NOT_FOUND`, `PAY_REPORT_STATUS_INVALID`. **E3** `VERSION_CONFLICT`, `VERSION_REQUIRED`. **E4** `APR_SEGREGATION_OF_DUTIES`. **E5** `PAY_ADVANCE_STATUS_INVALID`. **E6** `PAY_REPORT_BALANCE_OPEN` (money beyond the receipts is left: invoices and a refund come first), `PAY_REPORT_ABOVE_BALANCE` (less than the receipts is left). **E7** the ledger's refusals of a posting (a closed period, an inactive account).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-044-01 | The approval needs the whole balance spent and another person | A report of 300,000 of 500,000 | Approve by the submitter, by another | `4xx`, `409` | statuses, advance still paid | api |
| TC-PAY-044-02 | An invoice applies the whole advance; a report with no receipts posts nothing and settles it | A paid employee advance | A supplier invoice naming it, the empty report, its approval and void | `201`, `201`, `200`, `200` | no entry, `LIQUIDADO`, then `PAGADO` | api |
