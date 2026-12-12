### UC-PAY-066: Discard an open voucher

**Goal:** Retire a voucher recorded by mistake or duplicated.

**Description:** Slice 14c-3 (BR-PAY-048). Body `{ reason }` with `If-Match`. Only the custodian and only an `ABIERTO` voucher; `DESCARTADO` is terminal and frees the fund's cap.

| Field | Value |
|---|---|
| Primary Actor | The fund's custodian |
| Trigger | "Descartar" |

**Preconditions:** Permission `petty_cash.operate`, and the caller is the custodian.

**Postconditions (Success):** The voucher `DESCARTADO`; one `audit_event` `petty_cash_voucher.discard` (severity `WARNING`).

**Rules:** BR-PAY-048

**Counts:** none.

**API Endpoint:** `POST /api/v1/petty-cash-vouchers/{id}/discard` with `If-Match`; answers `200` with `ETag`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Gives the reason |
| 2 | System | Locks the fund, then the voucher; checks the caller is the custodian |
| 3 | System | Checks the voucher is open and at the version |
| 4 | System | Marks it discarded with the reason, who and when, and audits |

#### Error Flows

**E1** `AUTH_FORBIDDEN`. **E2** `VALIDATION_FAILED` (the reason). **E3** `PAY_FUND_NOT_CUSTODIAN`. **E4** `PAY_VOUCHER_STATUS_INVALID`. **E5** `VERSION_CONFLICT`, `PRECONDITION_REQUIRED`. **E6** `RESOURCE_NOT_FOUND`.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-066-01 | An open voucher is discarded by its custodian only, once | An open voucher | The discards | `200`, `403`, `409` | status `DESCARTADO`, the cap free again | api |
| TC-PAY-066-02 | On screen: discard an open voucher with a reason (slice W2) | An open voucher; its custodian | "Descartar" on the voucher's page | The voucher discarded, its reason said, no action left | The status, the note | e2e |
