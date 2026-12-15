### UC-PAY-067: See a voucher of a petty-cash fund

**Goal:** See one voucher with the report that holds it.

**Description:** Slice 14c-3 (BR-PAY-048). The same row as the list (UC-PAY-049), with `ETag` for UC-PAY-066.

| Field | Value |
|---|---|
| Primary Actor | Custodian, treasurer, accountant, auditor |
| Trigger | A voucher's page |

**Preconditions:** Permission `petty_cash.read`.

**Postconditions (Success):** None.

**Revision B3 (V270, T-BUD B3, the list approved 2026-12-14; ADR-0029, BR-REP-034):** the page shows the budget hint beside each line of a voucher not yet posted by a fund report (A1); the answer is unchanged.

**Rules:** BR-PAY-048, BR-REP-034

**Counts:** none.

**API Endpoint:** `GET /api/v1/petty-cash-vouchers/{id}`; answers `200` with `ETag`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the voucher |
| 2 | System | Reads the voucher with its fund, account, dimensions and holding report |

#### Error Flows

**E1** `AUTH_FORBIDDEN`. **E2** `RESOURCE_NOT_FOUND` (another company's id too).

#### Alternative Flows

**A1: The budget hint** (BR-REP-034, ADR-0029; web, B3 stage 4): each line already carries its account and dimensions, so with `budget_availability.read` or `budget.read` the web asks UC-REP-040 for them with the document's month, the line's base and `documentType` `PETTY_CASH_VOUCHER` with this document's id; the hint shows beside the line while the document is not posted and warns when the cell would go below zero or past the year's threshold. Nothing is stored or refused because of it.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-067-01 | A voucher's page | A voucher | `GET` | `200` | status `ABIERTO`, number 1 | api |
| TC-PAY-067-02 | On screen: the voucher's page (slice W2) | An open voucher; its custodian | The voucher's page | Its document, its amount, the account it is charged to and "Descartar" | The status, the data | e2e |
