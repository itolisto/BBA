### UC-PAY-067: See a voucher of a petty-cash fund

**Goal:** See one voucher with the report that holds it.

**Description:** Slice 14c-3 (BR-PAY-048). The same row as the list (UC-PAY-049), with `ETag` for UC-PAY-066.

| Field | Value |
|---|---|
| Primary Actor | Custodian, treasurer, accountant, auditor |
| Trigger | A voucher's page |

**Preconditions:** Permission `petty_cash.read`.

**Postconditions (Success):** None.

**Rules:** BR-PAY-048

**Counts:** none.

**API Endpoint:** `GET /api/v1/petty-cash-vouchers/{id}`; answers `200` with `ETag`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the voucher |
| 2 | System | Reads the voucher with its fund, account, dimensions and holding report |

#### Error Flows

**E1** `AUTH_FORBIDDEN`. **E2** `RESOURCE_NOT_FOUND` (another company's id too).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-067-01 | A voucher's page | A voucher | `GET` | `200` | status `ABIERTO`, number 1 | api |
| TC-PAY-067-02 | On screen: the voucher's page (slice W2) | An open voucher; its custodian | The voucher's page | Its document, its amount, the account it is charged to and "Descartar" | The status, the data | e2e |
