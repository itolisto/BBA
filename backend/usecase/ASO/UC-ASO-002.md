### UC-ASO-002: Set an operation's default account

**Goal:** The accountant names the account each association operation posts to by default.

**Description:** `key` is one of `SAVINGS_ORDINARY`, `SAVINGS_EXTRAORDINARY`, `EMPLOYER_CONTRIBUTION`, `EMPLOYER_RECEIVABLE`, `LOAN_FINANCIAMIENTO`, `LOAN_EXTRAFINANCIAMIENTO`, `LOAN_BONO14`, `LOAN_AGUINALDO`, `INTEREST_INCOME`. The body is `{accountId}`: an active posting account of the company's chart. The settings row is locked `FOR NO KEY UPDATE` and its `version` is the `If-Match`; the change raises it (BR-ASO-002; BR-COA-007's pattern for the role accounts).

| Field | Value |
|---|---|
| Primary Actor | Accountant (`association_settings.update`) |
| Trigger | "Cuentas por operación" on the settings screen |

**Preconditions:** Permission `association_settings.update`; the version the client read.

**Postconditions (Success):** The key's default is the account; settings `version` + 1; a row in the association's log (`association_settings.accounts`) and an `audit_event` of the same name (INFO).

**Rules:** BR-ASO-002

**Prototype:** V338's association layer (`ASOC338`, the list `docs/decisions/lists/v338/T-ASOC.md`): ported with the deliberate changes of its "V338 parity notes".

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Web sends `PUT .../settings/accounts/{key}` with `{accountId}` and `If-Match` |
| 2 | System | System runs the checks of "Every authenticated request" |
| 3 | System | System locks the settings row, checks the version and the account |
| 4 | System | System inserts or updates the default, raises the version, writes the log and the audit event |
| 5 | System | System answers `200` with the settings and `ETag` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `association_settings.update` |

**E2: Not an association** (at Step 2) `ASO_NOT_ENABLED` (BR-ASO-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` (the administrator is refused alike) |

**E3: Not an active posting account** (at Step 2) `VALIDATION_FAILED` (BR-ASO-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` with `fieldErrors` on `accountId`: `REFERENCE_NOT_FOUND`, `REFERENCE_INACTIVE` or `REFERENCE_NOT_ALLOWED` (a grouping account) |

**E4: Unknown key** (at Step 2) `RESOURCE_NOT_FOUND` (BR-ASO-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404` |

**E5: Stale or missing version** (at Step 2) `VERSION_CONFLICT, VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428` |

#### Alternative Flows

none.

#### API Endpoint

`PUT /api/v1/association/settings/accounts/{key}`: synchronous. Body: `{"accountId": "…"}`.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `ASO_NOT_ENABLED` (409), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ASO-002-01 | A default is set and changed | An association with posting accounts | `PUT` the key with an account; then with another | `200`, `ETag` `"2"` then `"3"` | One row for the key; two `association_settings.accounts` events in the log and in the audit | api |
| TC-ASO-002-02 | Refusals | As above | A grouping account; an unknown id; an unknown key; a stale version; a reader | `400` `REFERENCE_NOT_ALLOWED` / `REFERENCE_NOT_FOUND`; `404`; `412`; `403` |  | api |

---
