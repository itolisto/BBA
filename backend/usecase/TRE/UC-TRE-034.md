### UC-TRE-034: Create a petty-cash fund

**Goal:** Open a box with its custodian and its authorised amount.

**Description:** Slice 14c-3 (BR-TRE-019, which widens BR-TRE-005: conflict #34). Body `{ name, accountId, branchId, custodianUserId, amount }`. The fund starts `ACTIVO` and empty: its balance comes from a payment to the custodian (BR-PAY-048). Posts nothing.

| Field | Value |
|---|---|
| Primary Actor | Finance manager |
| Trigger | "Nuevo fondo" |

**Preconditions:** Permission `petty_cash.configure`.

**Postconditions (Success):** The fund; one `audit_event` `petty_cash_fund.create`.

**Rules:** BR-TRE-019

**Counts:** none.

**API Endpoint:** `POST /api/v1/petty-cash-funds` with `Idempotency-Key`; answers `201` with `Location` and `ETag`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Fills the form |
| 2 | System | Validates the body (all faults in one answer) |
| 3 | System | Reads the account, the branch and the custodian `FOR SHARE`: the account an active posting account under 111 with no required dimension, no system role, no bank account and no other fund; the branch active; the custodian an active user |
| 4 | System | Writes the fund and audits |

#### Error Flows

**E1** `AUTH_FORBIDDEN`. **E2** `VALIDATION_FAILED` (fields; an unknown one). **E3** `VALIDATION_FAILED` (`REFERENCE_NOT_FOUND`, `REFERENCE_INACTIVE`, the account, branch or custodian). **E4** `VALIDATION_FAILED` (`REFERENCE_NOT_ALLOWED`: the account is not one a fund may hold). **E5** `VALIDATION_FAILED` (`NOT_UNIQUE`: the name, or the account's other fund). **E6** `IDEMPOTENCY_KEY_REQUIRED`, `IDEMPOTENCY_KEY_REUSED`.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-034-01 | A fund is created; a bank account's, a role's and a second fund's account are refused | The V41 chart | The bodies | `201`, `400` | status `ACTIVO`, audit event, the refusals | api |
| TC-TRE-034-02 | On screen: create a fund (slice W2) | The administrator; a free cash account of the pool | "Nuevo fondo" on "Fondos de caja chica" | The fund's page, active, with its amount and a ledger balance of 0 | The status, the amount, the balance | e2e |
