### UC-COA-009: Reactivate an account

**Goal:** The administrator puts an inactivated account back in use.

**Description:** Sets an inactive account back to `ACTIVE` and clears its reason. A sub-account is reactivated only under an active parent (BR-COA-009); the parent is reactivated first. A seeded inactive account is reactivated the same way.

| Field | Value |
|---|---|
| Primary Actor | Administrator (the holder of `account.update`) |
| Trigger | Clicks "Reactivar" on the card of an inactive account |

**Preconditions:** Permission `account.update`. The account is inactive.

**Postconditions (Success):** The account is `ACTIVE` with no reason, `version` one up, and an `audit_event` `account.reactivate`, CRITICAL.

**Rules:** BR-COA-009

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | On the card of an inactive account, clicks "Reactivar" and confirms |
| 2 | Web | Sends `POST /api/v1/accounts/{id}/reactivate` with `If-Match`, no body |
| 3 | System | Locks the account, checks the version (E1) and that it is inactive (E2) and that its parent is active (E3) |
| 4 | System | Sets `ACTIVE`, clears the reason, raises the version and writes the audit event; the database's guard checks the parent again, locking it shared |
| 5 | System | Answers `200` with the account and `ETag` |

#### Error Flows

**E1: Stale version** `VERSION_CONFLICT` (`412`), `VERSION_REQUIRED` (`428`). **E2: Already active** `COA_ACCOUNT_STATUS_INVALID` (`409`). **E3: The parent is inactive** `COA_PARENT_INACTIVE` (`422`, BR-COA-009, reused from BR-COA-006). **E4:** `RESOURCE_NOT_FOUND` (`404`), `AUTH_FORBIDDEN` (`403`), `CSRF_TOKEN_INVALID` (`403`).

#### API Endpoint

`POST /api/v1/accounts/{id}/reactivate`: synchronous, `If-Match` required, no body. **Headers Required:** `If-Match`, `X-XSRF-TOKEN`.

**Error codes:** `COA_ACCOUNT_STATUS_INVALID` (409), `COA_PARENT_INACTIVE` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-COA-009-01 | Under an inactive parent | `4110101` inactive with its sub-accounts | Reactivate a sub-account; the parent; the sub-account | `422 COA_PARENT_INACTIVE`; `200`; `200` | | api |

---
