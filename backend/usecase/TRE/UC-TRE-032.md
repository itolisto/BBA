### UC-TRE-032: List the petty-cash funds

**Goal:** See the company's boxes, what each should hold and what the ledger says it holds.

**Description:** Slice 14c-3 (BR-TRE-019). Offset paging, default sort `name`, sortable `name` and `amount`; filters `status` (`ACTIVO`, `CERRADO`) and `custodian` (a user id). Each row carries the account, the branch, the custodian, the authorised amount, the ledger balance (`petty_cash_fund_balance`) and the cents of open vouchers.

| Field | Value |
|---|---|
| Primary Actor | Treasurer, accountant, finance manager, auditor |
| Trigger | The list of funds |

**Preconditions:** Permission `petty_cash.read`.

**Postconditions (Success):** None.

**Rules:** BR-TRE-019

**Counts:** none (a company has a handful of funds; the balance is one indexed read of the fund's account per row).

**API Endpoint:** `GET /api/v1/petty-cash-funds`; answers `200` with the list envelope.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the funds |
| 2 | System | Checks the permission and the filters |
| 3 | System | Reads the page with each fund's ledger balance and open vouchers |

#### Error Flows

**E1** `AUTH_FORBIDDEN`. **E2** `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-032-01 | The list by status | A fund | `GET ?status=ACTIVO` | `200` | one fund | api |
| TC-TRE-032-02 | On screen: the funds' list and its status (slice W2) | A fund of Q3,000.00; the administrator | "Fondos de caja chica"; the fund's row; the fund closed | The active funds by default, the closed ones under "Cerrado"; the row opens the fund's page | The row, its status, its amount, the URL | e2e |
