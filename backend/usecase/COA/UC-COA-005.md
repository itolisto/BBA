### UC-COA-005: Create a sub-account

**Goal:** The user adds an account of the company's own below a grouping account of the chart.

**Description:** Creates one account under a grouping account. Its code is the parent's code followed by the digits of the next level (one digit at levels 2 and 3, two at levels 4, 5 and 6), so its level, family and place in the tree follow from the code. At level 6 it receives postings; at levels 2 to 5 it groups other accounts. It is marked as the company's own (`origin` `COMPANY`); the official catalogue is not changed (BR-COA-006).

| Field | Value |
|---|---|
| Primary Actor | Accounting user |
| Trigger | Clicks "Nueva subcuenta" on the card of a grouping account |

**Preconditions:** Permissions `account.read` and `account.create`. The parent is an active grouping account of the tenant.

**Postconditions (Success):** The account exists with status `ACTIVE`, currency `GTQ`, the four control settings off, `origin` `COMPANY`, `version` 1 and `createdBy` the caller, and an `audit_event` `account.create` holds its code, name, parent and role. The family counts (UC-COA-001) include it, and a posting account can be used in an entry at once (UC-JRN-001).

**Rules:** BR-COA-006, BR-COA-001, BR-COA-005, BR-APR-005

**Prototype:** button "+ Nueva subcuenta" in the chart's header (L11717), enabled only while a grouping account is selected (L11708); `createAccount41` L11728-11733. Deliberate differences, each a row of "Prototype parity": a permission and an audit event (the prototype checks none and writes no log); the button is on the card of the grouping account it extends; the role follows from the level instead of being chosen (the prototype lets a level-6 account be a grouping account, which could hold neither postings nor sub-accounts); an inactive parent is refused; a code that would sit between an account and a sub-account it already has is refused; a toast confirms.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | On the card of an active grouping account, clicks "Nueva subcuenta" |
| 2 | Web | Opens the dialog: "Cuenta superior" (code and name, read only); "Código", filled with the next code (the parent's code followed by the largest suffix among its sub-accounts of the next level plus one, padded; when that overflows, the first free one); "Nombre de la cuenta"; a line that says whether it will receive postings or group accounts, and that it is the company's own and the official catalogue does not change |
| 3 | User | Changes the code if wanted, types the name and clicks "Crear" |
| 4 | Web | Sends `POST /api/v1/accounts` with `parentId`, `code` and `name`, and an `Idempotency-Key` kept for the whole dialog |
| 5 | System | Validates the body: `parentId` a UUID; `code` digits only, at most 9; `name` 1 to 200 characters after trimming, on one line; no other field |
| 6 | System | Reads the parent under RLS and checks that it is a grouping account (BR-COA-006) and active (BR-COA-006) |
| 7 | System | Checks that the code is the parent's code followed by the digits of the next level (BR-COA-006), and that no account has that code or a code that begins with it (BR-COA-006) |
| 8 | System | In one transaction: inserts the account, with role `POSTING` at level 6 and `GROUP` otherwise, status `ACTIVE`, the settings off and `origin` `COMPANY` (the database sets the mark; the application cannot name it), and the `audit_event` `account.create` (entity: the new account; `after`: `code`, `name`, `parentId`, `role`) |
| 9 | System | Answers `201` with `Location: /api/v1/accounts/{id}`, `ETag: "1"` and the account as in UC-COA-003 (`lineCount` 0) |
| 10 | Web | Closes the dialog, shows "Se creó la cuenta {code}.", reloads the drawer and the family counts, and selects the new account with its path open |

#### Error Flows

**E1: The parent is a posting account** (at Step 6) [api] `COA_PARENT_NOT_GROUP` (BR-COA-006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `422` and creates nothing |
| 2 | Web | Does not reach this flow: "Nueva subcuenta" is only on the card of a grouping account |

**E2: The parent is inactive** (at Step 6) [api] `COA_PARENT_INACTIVE` (BR-COA-006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `422` and creates nothing |
| 2 | Web | Does not reach this flow: an inactive account's card has no "Nueva subcuenta" |

**E3: The code does not extend the parent's** (at Step 7) `COA_CODE_NOT_UNDER_PARENT` (BR-COA-006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The code does not begin with the parent's, or its length is not the next level's. Answers `422` with `params.parentCode` and `params.length` (the length the code must have) |
| 2 | Web | Shows the error on "Código", keeps the dialog open with what the user typed |

**E4: The code is in use** (at Step 7 or 8) `COA_CODE_IN_USE` (BR-COA-006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An account has that code, or a code that begins with it (it would sit between that account and its parent). Two requests for the same code at once: the unique index lets one in and the other gets this answer. Answers `409` with `params.account`, the code found |
| 2 | Web | Shows the error on "Código"; the dialog stays open |

**E5: Invalid body** (at Step 5) [api] `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A missing field gives `REQUIRED`; a `parentId` that is not a UUID, a `code` with anything but digits and a `name` with a control character give `INVALID_FORMAT`; a `code` over 9 or a `name` over 200 characters give `TOO_LONG`; any other field (`role`, `origin`, `status`, ...) gives `UNKNOWN_FIELD`; a `parentId` that does not exist or is another tenant's gives `REFERENCE_NOT_FOUND`, the same in both cases. Answers `400` with `fieldErrors` and creates nothing |

**E6: No permission** (at Step 5) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `account.create` |
| 2 | Web | The card has no "Nueva subcuenta" for a user without `account.create` |

**E7: Idempotency key missing or reused** (at Step 5) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No header: `400`. The same key with another body: `422`. The same key while the first request runs: `409`. Nothing is created |

**E8: Missing or wrong XSRF header** (at Step 5) [api] `CSRF_TOKEN_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` |

#### Alternative Flows

**A1: A grouping sub-account** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Nueva subcuenta" on a grouping account at level 1 to 4 |
| 2 | System | Creates a grouping account (levels 2 to 5); the user can then create sub-accounts under it |

**A2: The same request again** (at Step 4) [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends the request again with the same key, after a timeout |
| 2 | System | Answers the stored `201` with the same body; nothing is created twice (`API_CONVENTIONS.md`, section 8) |

#### API Endpoint

`POST /api/v1/accounts`: synchronous. **`Idempotency-Key` required** (a creation: `API_CONVENTIONS.md`, section 8). No `If-Match` (nothing exists yet).

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Counts:** the family counts of UC-COA-001 stay a COUNT (decided again for this use case, as its "Counts" line asked): accounts are created by hand, a few a month, and a tenant's chart stays in the hundreds of rows.

**Sample Request**

```json
{ "parentId": "0193a5c2-8a00-7b10-9c01-0000000000a6", "code": "111010103", "name": "Caja Sucursal Norte" }
```

**Sample Response** `201`, `Location: /api/v1/accounts/0193b6e1-2f00-7c11-8d02-000000000101`, `ETag: "1"`

```json
{
  "id": "0193b6e1-2f00-7c11-8d02-000000000101", "code": "111010103", "name": "Caja Sucursal Norte",
  "parentId": "0193a5c2-8a00-7b10-9c01-0000000000a6",
  "level": 6, "family": "ASSET", "role": "POSTING", "status": "ACTIVE", "currency": "GTQ", "origin": "COMPANY",
  "budgetable": false, "requireCostCenter": false, "requireBusinessLine": false, "requireProject": false, "sourceNote": null,
  "lineCount": 0, "version": 1, "createdAt": "2026-11-20T16:05:00Z", "createdBy": "0193a5c2-7d10-7c3a-9f41-2b6e8d0c1a11",
  "updatedAt": "2026-11-20T16:05:00Z", "updatedBy": "0193a5c2-7d10-7c3a-9f41-2b6e8d0c1a11"
}
```

**Sample Error** `422`

```json
{ "code": "COA_CODE_NOT_UNDER_PARENT", "params": { "parentCode": "1110101", "length": 9 }, "fieldErrors": [],
  "traceId": "4bf92f3577b34da6a3ce929d0e0e4736" }
```

**Error codes:** `COA_PARENT_NOT_GROUP` (422), `COA_PARENT_INACTIVE` (422), `COA_CODE_NOT_UNDER_PARENT` (422), `COA_CODE_IN_USE` (409), `VALIDATION_FAILED` (400), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-COA-005-01 | Create from the card | A user with `account.create`; the grouping account `1110102` "CAJA CHICA" | Its card, "Nueva subcuenta", keep the proposed code, a name, "Crear" | The notice; the new account selected, "Recibe movimientos", marked as the company's own | The proposed code is `1110102` followed by the next free two digits; the drawer counts one account more | e2e |
| TC-COA-005-02 | A posting sub-account | Seeded chart; `1110101` with `111010101` and `111010102` | `{ parentId: 1110101, code: "111010103", name: "Caja Sucursal Norte" }` | `201`, `Location`, `ETag: "1"` | `level` 6, `role` `POSTING`, `origin` `COMPANY`, `status` `ACTIVE`, settings off, `lineCount` 0, `createdBy` the caller; `GET` answers the same; UC-COA-001 counts one more account and one more posting account in family 1 | api |
| TC-COA-005-03 | A grouping sub-account, then one under it | Seeded chart | `1110103` under `11101`; then `111010301` under it | `201` twice | The first is `GROUP` at level 5, the second `POSTING` at level 6 with the first as parent | api |
| TC-COA-005-04 | Audit event | As TC-COA-005-02 | Create | `201` | One `audit_event` `account.create` with the caller, the new id, and `after` holding `code`, `name`, `parentId`, `role` | api |
| TC-COA-005-05 | Parent is a posting account | Seeded chart | `parentId` of `111010101`, any code (`111010109`) | `422 COA_PARENT_NOT_GROUP`, the parent being checked before the code | Nothing created; no `audit_event` | api |
| TC-COA-005-06 | Parent is inactive | `4110103` is `INACTIVE` | A sub-account under it | `422 COA_PARENT_INACTIVE` | Nothing created | api |
| TC-COA-005-07 | Code does not extend the parent's | Seeded chart | Under `1110101`: `111020103` (another prefix); `11101013` (8 digits); `1110101031` (10 digits) | `422 COA_CODE_NOT_UNDER_PARENT` for the first two, `400 VALIDATION_FAILED` (`TOO_LONG`) for the third | `params.parentCode` is `1110101`, `params.length` 9 | api |
| TC-COA-005-08 | Code in use | Seeded chart | `111010101` under `1110101` | `409 COA_CODE_IN_USE` | `params.account` is `111010101` | api |
| TC-COA-005-09 | Code that begins an existing account | `113020201` hangs from `11302`; `1130202` does not exist | `1130202` under `11302` | `409 COA_CODE_IN_USE` | `params.account` is `113020201`; nothing created | api |
| TC-COA-005-10 | Two requests at once | Seeded chart | The same code under the same parent, two keys, at the same moment | One `201`, one `409 COA_CODE_IN_USE` | One row with that code | api |
| TC-COA-005-11 | Invalid body | Seeded chart | No `name`; `name` with a tab; `name` of 201 characters; `code` `"11101a"`; `parentId` `"x"`; a `role` field | `400 VALIDATION_FAILED` | `REQUIRED`, `INVALID_FORMAT`, `TOO_LONG`, `INVALID_FORMAT`, `INVALID_FORMAT`, `UNKNOWN_FIELD` on the fields | api |
| TC-COA-005-12 | Tenant isolation | Tenants A and B with the chart | As a user of B, `parentId` of A's `1110101`; and a random id | `400 VALIDATION_FAILED`, `REFERENCE_NOT_FOUND` on `parentId`, the same body for both | Nothing created in A or B | api |
| TC-COA-005-13 | Replayed key, missing key, reused key | Seeded chart | The same request twice with one key; no header; one key with two codes | The stored `201` again; `400 VALIDATION_FAILED`; `422 IDEMPOTENCY_KEY_REUSED` | One account created in all | api |
| TC-COA-005-14 | No permission, missing XSRF | A user with `account.read` only; a user with `account.create` without the header | Valid request | `403 AUTH_FORBIDDEN` with `params.permission` `account.create`; `403 CSRF_TOKEN_INVALID` | Nothing created | api |
| TC-COA-005-15 | The database keeps the rule | As the application role, tenant bound | Insert naming `origin`; a `GROUP` at 9 digits; a code that does not extend its parent; a parent that is a posting account | Each refused by the database | The seeded chart is unchanged | api |
| TC-COA-005-16 | A new account in the books | A posting sub-account created under `1110101`; and two chains of new accounts from a root down to level 6, `14`…`141010101` and `43`…`431010101` | An entry on each (UC-JRN-001); the trial balance at levels 5 and 6 (UC-FIN-001), the balance sheet (UC-FIN-005) and the income statement (UC-FIN-004) | `201`; `200` | At level 6 the account is a row of its own and at level 5 its amount is in `1110101`; the new asset is in "Activo no corriente" and the new income in "Otros ingresos" (BR-FIN-004, BR-FIN-005 classify by family, with a section for every code), the balance sheet's difference is 0 | api |
| TC-COA-005-17 | No button where it does not apply | A posting account's card; an inactive grouping account's; the read-only user | Open them | No "Nueva subcuenta" | | e2e |
| TC-COA-005-18 | A parent inactivated while the creation waits | A grouping account with no active sub-account, its inactivation in progress and not committed | A sub-account under it, then the inactivation commits | The creation waits for the parent's lock, then `422 COA_PARENT_INACTIVE` (E2), never a database error | Nothing created (BR-COA-009) | api |
