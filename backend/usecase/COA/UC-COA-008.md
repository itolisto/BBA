### UC-COA-008: Inactivate an account, with a reason

**Goal:** The administrator takes an account out of use without deleting it.

**Description:** Inactivates a posting account, or a grouping account whose sub-accounts are all inactive (slice T1-inact, G-01; c-109 c, user 2026-12-07). The account is never deleted, re-coded or rebalanced, and its stored balances are not touched: it stays in every report, tagged "Inactiva". A posting account of families 1 to 3 needs a zero balance counted over every dated line, later dates included; one of families 4 to 6 may be inactivated at any time. It is refused while a system role, an item, a catalogue node, a bank account, a supplier's or customer's own account or an asset class names it (BR-COA-009). It takes no new line afterwards (BR-JRN-011).

| Field | Value |
|---|---|
| Primary Actor | Administrator (the holder of `account.update`) |
| Trigger | Clicks "Inactivar" on the account's card and gives the reason |

**Preconditions:** Permission `account.update` (ADMIN only, as the system accounts). The account is active.

**Postconditions (Success):** The account is `INACTIVE` with its `statusReason`, `version` one up, and an `audit_event` `account.deactivate`, CRITICAL, holds its code, the old and the new status and the reason. Pickers of the journal entry and of the documents no longer list it; the ledger's picker keeps it, tagged.

**Rules:** BR-COA-009

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | On the card of an active account, clicks "Inactivar"; the dialog asks for the reason |
| 2 | Web | Sends `POST /api/v1/accounts/{id}/deactivate` with `If-Match` and `{ "reason" }` |
| 3 | System | Validates the body: `reason` 1 to 500 characters after trimming, on one line; no other field |
| 4 | System | Locks the account `FOR NO KEY UPDATE`, which waits for any posting that holds it `FOR SHARE`, and checks the version (E2) and that it is active (E3) |
| 5 | System | Refuses an account a system role names, then one an upper module holds, in this order: treasury, inventory, partners, assets (`ledger.api.AccountInactivationHolds`) (E4) |
| 6 | System | A grouping account needs every sub-account inactive (E5); a posting account of families 1 to 3 needs a zero net balance over every period (E6) |
| 7 | System | In one transaction: sets the status and the reason, raises the version, and writes the audit event; the database's `account_status_guard` checks the same rule again |
| 8 | System | Answers `200` with the account as in UC-COA-003 and `ETag` |

#### Error Flows

**E1: Invalid body** (at Step 3) [api] `VALIDATION_FAILED`: a missing `reason` gives `REQUIRED`, an empty one `REQUIRED`, one over 500 `TOO_LONG`, any other field `UNKNOWN_FIELD`. `400`.

**E2: Stale version** (at Step 4) [api] `VERSION_CONFLICT` (`412`), `VERSION_REQUIRED` (`428` without `If-Match`).

**E3: Already inactive** (at Step 4) `COA_ACCOUNT_STATUS_INVALID` (`409`, BR-COA-009), `params.status`.

**E4: Held** (at Step 5) `COA_INACTIVATION_HELD` (`409`, BR-COA-009), `params.account`, `params.holder` (`SYSTEM_ROLE`, `ITEM`, `ITEM_CLASS`, `BANK_ACCOUNT`, `SUPPLIER`, `CUSTOMER`, `ASSET_CLASS`) and `params.holderCode` (the role, item, node, bank account, supplier, customer or class named). The web names the holder.

**E5: A grouping account with an active sub-account** (at Step 6) `COA_GROUP_HAS_ACTIVE_CHILD` (`409`, BR-COA-009).

**E6: A balance** (at Step 6) `COA_ACCOUNT_HAS_BALANCE` (`422`, BR-COA-009), `params.balance` (cents, absolute) and `params.side` (`DEBIT` or `CREDIT`).

**E7: Not found, no permission** `RESOURCE_NOT_FOUND` (`404`, another tenant's id included), `AUTH_FORBIDDEN` (`403`, `params.permission` `account.update`), `CSRF_TOKEN_INVALID` (`403`).

#### Alternative Flows

**A1: A posting against the inactivation** (at Step 4). A posting that holds the account `FOR SHARE` commits first and its lines count in Step 6; or the inactivation commits first and the posting is refused `JRN_ACCOUNT_INACTIVE` (BR-JRN-011). Never both.

**A2: A document already copied the account** (BR-JRN-011). A supplier payment's or a receipt's copied lines (BR-JRN-015, BR-JRN-016) and a reversal's may still land on an account inactivated with a balance; its ledger shows them with the tag. A supplier invoice waiting for the authorisation of its differences holds no account: if its line's account was inactivated since, its authorisation is refused `JRN_ACCOUNT_INACTIVE` and the person reactivates the account or discards the invoice (accepted, list of slice T1-inact).

#### API Endpoint

`POST /api/v1/accounts/{id}/deactivate`: synchronous. **`If-Match` required**, no `Idempotency-Key` (a state change guarded by the version; the second try answers E3 or E2). **Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `{ "reason": "Cuenta en desuso" }`. **Sample Response** `200`, `ETag: "2"`: the account as in UC-COA-003 with `"status": "INACTIVE"`, `"statusReason": "Cuenta en desuso"`.

**Error codes:** `COA_ACCOUNT_HAS_BALANCE` (422), `COA_INACTIVATION_HELD` (409), `COA_GROUP_HAS_ACTIVE_CHILD` (409), `COA_ACCOUNT_STATUS_INVALID` (409), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-COA-008-01 | A result account with a balance, and back | V41 chart, an entry on `411010101` | Inactivate; post on it; reactivate | `200`; `422 JRN_ACCOUNT_INACTIVE`; `200` | `status`, `statusReason`, version 2 then 3; `account.deactivate` CRITICAL and `account.reactivate` events | api |
| TC-COA-008-02 | Balance sheet, zero balance over every date | `111010101` credited and `211010101` debited 12 500 on 10/03 | Inactivate each; then an entry dated 15/04 that nets both to zero; again | `422 COA_ACCOUNT_HAS_BALANCE` with `balance` 12500 and `side`; then `200` twice | The balance counts a line dated next month | api |
| TC-COA-008-03 | A system role holds it | `CASH` names `111010101` | Inactivate it | `409 COA_INACTIVATION_HELD`, `holder` `SYSTEM_ROLE`, `holderCode` `CASH` | Unchanged | api |
| TC-COA-008-04 | A grouping account | `1110101` with two active sub-accounts | Inactivate it; each child; it again | `409 COA_GROUP_HAS_ACTIVE_CHILD`; `200` all | | api |
| TC-COA-008-05 | State, version, body, permission | An account just inactivated | Again with the new version; the old version; no reason; an unknown id; a reader | `409 COA_ACCOUNT_STATUS_INVALID`; `412`; `400`; `404`; `403` | | api |
| TC-COA-008-06 | A posting and an inactivation of one account at once | Both accounts net zero | Both requests together | Exactly one of them succeeds | The balance agrees with the winner | api |
| TC-COA-008-07 | The database keeps the rule | As the application role | Inactivate a balance-sheet account with a balance, a group with an active child, a role's account; a zero or a result account; a reactivation under an inactive parent; a reason on an active account, an empty one; any other column | Each refused by the guard or the check; the accepted ones written; `permission denied` for the other columns | `account_status_guard`, `account_status_reason_ck` | api |
| TC-COA-008-08 | The holders | A bank account, an item, a node, an asset class | Ask `AccountInactivationHolds` | The bank account's name, the item's code, the node's code and the class's code, each with its kind; none for a free account | Tested in `reporting`, which sees every module | api |
| TC-COA-008-09 | Inactivate from the card | An administrator on a posting account with no balance | "Inactivar", a reason; then "Reactivar" | The tag "Inactiva" and the reason, then none; a refusal names its holder | | e2e |
