### UC-PAY-042: See an expense report

**Goal:** See a report with its receipts, its advance and what else settles it.

**Description:** Slice 14c-2 (BR-PAY-047). The answer carries the advance (number, status, amount, balance, employee), the receipts, the posted invoices that apply the advance, what was refunded, the round, the entry and its reversal.

| Field | Value |
|---|---|
| Primary Actor | Treasurer, accountant, finance manager |
| Trigger | A report's page |

**Preconditions:** Permission `advance.read`.

**Postconditions (Success):** None.

**Revision B3 (V270, T-BUD B3, the list approved 2026-12-14; ADR-0029, BR-REP-034):** the page shows the budget hint beside each line (A1); the answer is unchanged.

**Rules:** BR-PAY-047, BR-REP-034

**Counts:** none.

**API Endpoint:** `GET /api/v1/expense-reports/{id}` answers `200` with `ETag`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens a report |
| 2 | System | Reads it without a lock |

#### Error Flows

**E1** `AUTH_FORBIDDEN`. **E2** `RESOURCE_NOT_FOUND` (another tenant's id too).

#### Alternative Flows

**A1: The budget hint** (BR-REP-034, ADR-0029; web, B3 stage 4): each line already carries its account and dimensions, so with `budget_availability.read` or `budget.read` the web asks UC-REP-040 for them with the document's month, the line's base and `documentType` `EXPENSE_REPORT` with this document's id; the hint shows beside the line while the document is not posted and warns when the cell would go below zero or past the year's threshold. Nothing is stored or refused because of it.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-042-01 | The page of a report with its receipts, advance and employee | A pending report | The page | `200` | lines, employee | api |
