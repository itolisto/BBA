### UC-PAY-049: List the vouchers of the petty-cash funds

**Goal:** See what each custodian spent and what is waiting to be replenished.

**Description:** Slice 14c-3 (BR-PAY-048). Offset paging, default sort `-voucherDate` (then number and id), sortable `voucherDate` and `amount`; filters `fundId`, `status` (several) and `q` (part of the document reference or description). One voucher is UC-PAY-067.

| Field | Value |
|---|---|
| Primary Actor | Custodian, treasurer, accountant, auditor |
| Trigger | The vouchers of a fund |

**Preconditions:** Permission `petty_cash.read`.

**Postconditions (Success):** None.

**Rules:** BR-PAY-048

**Counts:** none.

**API Endpoint:** `GET /api/v1/petty-cash-vouchers`; answers `200` with the list envelope.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the vouchers |
| 2 | System | Checks the permission and the filters |
| 3 | System | Reads the page with each voucher's fund, account, dimensions and holding report |

#### Error Flows

**E1** `AUTH_FORBIDDEN`. **E2** `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-049-01 | The list by fund and status, an invalid sort | Two vouchers | `GET` | `200`, `400` | two rows, `SORT_FIELD_INVALID` | api |
| TC-PAY-049-02 | On screen: the vouchers' list (slice W2) | A fund with an open voucher; the treasurer | "Comprobantes de caja chica", filtered by the fund; the voucher discarded | The open voucher by default; after the discard, under "Descartado" | The row, its status, its amount | e2e |
