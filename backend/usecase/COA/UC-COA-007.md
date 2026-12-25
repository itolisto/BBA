### UC-COA-007: Change a system account

**Goal:** The user names the account a system role posts to, or leaves the role without one.

**Description:** Sets or clears the account of one role. The account must be an active posting account of the company that no other role names (BR-COA-007; one role per account, the user's decision 2026-11-26, M2 of the 7d fix round). The first change of a role creates its row. To swap the accounts of two roles, one is first set to "Sin cuenta" (A2).

| Field | Value |
|---|---|
| Primary Actor | Accounting user |
| Trigger | Clicks "Cambiar" on a role, picks an account (or "Sin cuenta") and saves |

**Preconditions:** Permissions `account.read` and `account.update`.

**Postconditions (Success):** The role names the account, or none; `version` one higher; an `audit_event` `system_account.update` holds the role and the account's code before and after.

**Rules:** BR-COA-007, BR-TRE-007, BR-INV-015, BR-APR-005

**Prototype:** `MAP41` L11377 is a constant; nothing changes it. Deliberate differences: a company can change it, with a permission and an audit event.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | In the dialog of a role, picks an active posting account (code or name) or "Sin cuenta", and saves |
| 2 | Web | Sends `PUT /api/v1/system-accounts/{role}` with `{ "accountId": ... }` and `If-Match: "<version>"` (`"0"` for a role never set) |
| 3 | System | Validates the role (one of the catalogue) and the body (`accountId` a UUID or `null`; required) |
| 4 | System | Reads the account under RLS: it exists, is a posting account and is active (BR-COA-007), no other role names it (E7), and no other module holds it for this role (BR-TRE-007: asked of each module that implements `ledger.api.AccountHolds`, today `treasury`) |
| 5 | System | In one transaction: creates the role's row when its version is 0, or updates it where the version matches, raising the version; inserts the `audit_event` `system_account.update` (`before` and `after`: `role` and `account`, the code or `null`) |
| 6 | System | Answers `200` with the role as UC-COA-006 shows it and the new `ETag` |
| 7 | Web | Refreshes the row and shows the saved notice |

**Since T-REF stage 4** (BR-SAL-050): the role `CUSTOMER_REFUNDS_PAYABLE`, what the company owes back to its customers (the demo's provisional 211020114); a sale keeps the account its first movement took.

#### Error Flows

**E1: Not a posting account** (at Step 4) `COA_ACCOUNT_NOT_POSTING` (BR-COA-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The account is a grouping account. Answers `422` with `params.account` (its code) |
| 2 | Web | Does not reach this flow: the picker offers posting accounts only |

**E2: Inactive account** (at Step 4) `COA_ACCOUNT_INACTIVE` (BR-COA-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The account is inactive. Answers `422` with `params.account` |

**E3: Unknown account** (at Step 4) [api] `VALIDATION_FAILED` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The id is not an account of the company (another tenant's, none). Answers `400` with `REFERENCE_NOT_FOUND` on `accountId` |

**E4: Stale or missing version** (at Step 5) `VERSION_CONFLICT`, [api] `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `If-Match` differs from the role's version, including `"0"` for a role someone set meanwhile: `412` with `params.current`. No `If-Match`: `428` |
| 2 | Web | Says someone else changed the role and reloads the list |

**E5: Unknown role, invalid body, no permission, XSRF** (at Step 3) [api] `RESOURCE_NOT_FOUND`, `VALIDATION_FAILED`, `AUTH_FORBIDDEN`, `CSRF_TOKEN_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A role outside the catalogue: `404`. A missing `accountId` gives `REQUIRED`, a value that is not a UUID `INVALID_FORMAT`, another field `UNKNOWN_FIELD`: `400`. Without `account.update`: `403` with `params.permission`. Without the XSRF header: `403` |

**E6: Account held by a bank account or by an item** (at Step 4) `COA_ACCOUNT_HELD` (BR-TRE-007, BR-INV-015)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A role other than `BANK` named an account a bank account of the company names (active or not), or the role `RECEIVABLES`, `SUPPLIERS` or `INVENTORY` named an account in the group of a bank account's ledger account. Answers `422` with `params.account` (code) and `params.holder` `BANK_ACCOUNT`; nothing is written. The database refuses the same change for the owner too (`system_account_bank_guard`). **Since slice 12a stage 3 (built 2026-12-02):** a role also cannot name an account a catalogue node or a product names as inventory, sales or cost unless the role is that kind's (INVENTORY, SALES, COST_OF_SALES): `422` with `params.account` and `params.holder` `ITEM_ACCOUNT` (asked through `ledger.api.ControlledAccounts`, which `inventory` answers; the node or product active or not), and the database refuses it for the owner too (`system_account_item_guard`, `V20261202120000__inv_item_controlled_accounts`); and a node or a product cannot name an account another role names (UC-INV-013 E5, reason `OTHER_ROLE`) |

**E7: Another role names the account** (at Steps 4 and 5) `COA_ACCOUNT_ROLE_TAKEN` (BR-COA-007), fix round of 7d (2026-11-26)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another role of the company names the account (read at step 4; when two changes name one account at once, the second waits on the database's unique index and is refused the same way). Answers `422` with `params.account` (code) and `params.role` (the role that names it); nothing is written. The database refuses it for the owner too (`system_account_account_key`, unique per account) |
| 2 | Web | "La cuenta {account} ya es la cuenta del sistema de {role}: déjela sin cuenta allí primero." |

#### Alternative Flows

**A1: Nothing changes** (at Step 5) [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The role already names that account (or none): `200` as it is, same version, no audit event; the version check still applies |

**A2: Swapping the accounts of two roles** (at Step 1) (BR-COA-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Sets the first role to "Sin cuenta", then the second role to the first's account, then the first to the second's old account: three changes, each audited; between them a module posting by the first role finds no account and refuses (`SAL_SYSTEM_ACCOUNT_MISSING`, `PAY_SYSTEM_ACCOUNT_MISSING`), never a wrong one |

#### API Endpoint

`PUT /api/v1/system-accounts/{role}`: synchronous. **`If-Match` required** (`"0"` for a role never set). `Idempotency-Key` not used (guarded by the version: a repeat gets `412`). The whole state of the role is sent, hence `PUT`.

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "0"`

```json
{ "accountId": "0193a5c2-8a00-7b10-9c01-0000000000a7" }
```

**Sample Response** `200`, `ETag: "1"`: the role as in UC-COA-006, with its account and `version` 1.

**Error codes:** `COA_ACCOUNT_NOT_POSTING` (422), `COA_ACCOUNT_INACTIVE` (422), `COA_ACCOUNT_HELD` (422), `COA_ACCOUNT_ROLE_TAKEN` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-COA-007-01 | Change on screen | Seeded demo tenant, an administrator | "Cambiar" on Devoluciones, pick another posting account, save; then put the seeded one back | Notices; the row shows each account | Only posting, active accounts are offered | e2e |
| TC-COA-007-02 | Set, change, clear | A tenant with the chart | `PUT CASH` `111010101` with `"0"`; then `111020101` with `"1"`; then `null` with `"2"` | `200` each; `ETag` 1, 2, 3 | The list follows each; `updatedBy` the caller | api |
| TC-COA-007-03 | Audit event | As TC-COA-007-02 | The first change | `200` | One `audit_event` `system_account.update` with `before` `{ role, account: null }` and `after` `{ role, account: "111010101" }` | api |
| TC-COA-007-04 | Grouping and inactive accounts | The chart; `111010102` set inactive by a fixture | Account `11101`; then `111010102` | `422 COA_ACCOUNT_NOT_POSTING`; `422 COA_ACCOUNT_INACTIVE` | `params.account` is the code; nothing written | api |
| TC-COA-007-05 | Unknown account and another tenant's | Tenants A and B | A random id; A's account as a user of B | `400 VALIDATION_FAILED` for both | `REFERENCE_NOT_FOUND` on `accountId`, the same body | api |
| TC-COA-007-06 | Stale and missing version | Cash at version 1 | `If-Match: "0"`; no header | `412 VERSION_CONFLICT` with `params.current` 1; `428 VERSION_REQUIRED` | Row unchanged | api |
| TC-COA-007-07 | Nothing changes | Cash at version 1 on `111010101` | The same account with `"1"` | `200`, version 1 | No audit event | api |
| TC-COA-007-08 | Unknown role, invalid body | none | `PUT /system-accounts/PETTY_CASH`; `{}`; `{ "accountId": "x" }`; `{ "accountId": null, "x": 1 }` | `404`; `400` with `REQUIRED`, `INVALID_FORMAT`, `UNKNOWN_FIELD` | | api |
| TC-COA-007-09 | No permission, missing XSRF | A user with `account.read` only; an administrator without the header | A valid `PUT` | `403 AUTH_FORBIDDEN` with `params.permission` `account.update`; `403 CSRF_TOKEN_INVALID` | | api |
| TC-COA-007-10 | The database keeps the rule | As the owner role | A row naming a grouping account; one naming an inactive account; a second row for the same role; a row changed to a grouping or inactive account, to another role, or without raising its version; the named account made inactive | The database refuses each | An account no role names can still be made inactive | api |
| TC-COA-007-11 | Tenant isolation | Cash set in tenant A | `PUT CASH` in tenant B | `200` with B's own row | A's row unchanged | api |
| TC-COA-007-12 | Two first changes at once | A role never set; another session sets it, changes it again (version 2) and has not committed | `PUT` with `"0"`, then the other session commits | The `PUT` waits, then `412 VERSION_CONFLICT` with `params.current` 2, read, not guessed | The other session's account stays | api |
| TC-COA-007-13 | An account a bank account holds | A bank account on `111020102`; the chart | `PUT CASH` `111020102`; `PUT RECEIVABLES` `111020103` (beside it); `PUT BANK` `111020102`; as the owner, the same rows for `CASH` and `RECEIVABLES` | `422 COA_ACCOUNT_HELD` with `params.account` and `params.holder` `BANK_ACCOUNT` twice; `200` for `BANK`; the database refuses both | Nothing written by the refusals; the bank role names `111020102` | api |
| TC-COA-007-14 | One role per account (E7, A2; fix round 2026-11-26) | `CASH` on `111010101`; `CASH_DIFFERENCE` unset | `PUT CASH_DIFFERENCE` `111010101`; two `PUT`s of `SALES` and `SALES_RETURNS` naming `411010101` at once; the swap of A2 for `CASH` and `BANK`; as the owner, a second row naming `111010101` | `422 COA_ACCOUNT_ROLE_TAKEN` with `params.account` `111010101` and `params.role` `CASH`; one `200` and one `422 COA_ACCOUNT_ROLE_TAKEN` (`role` the first's); `200` three times; the database refuses the row | Nothing written by the refusals; after the swap each role names the other's old account and three `system_account.update` events | api |
| TC-COA-007-15 | An account a node or a product names (E6, slice 12a stage 3) | A class naming 411010202 as sales; a product naming 511010101 as cost | Name 411010202 for `COST_OF_SALES`; 511010101 for `SALES`; the class deactivated, 411010202 for `CASH`; as the owner, insert those roles; then 411010202 for `SALES` and 511010101 for `COST_OF_SALES` | `422 COA_ACCOUNT_HELD` with `params.account` and `params.holder` `ITEM_ACCOUNT` three times; the database refuses the inserts; `200` twice | No role row written by a refusal; an inactive node still holds; tested in `inventory`, which answers the interface | api |
| TC-COA-007-16 | The suppliers from abroad (slice T-SUP; BR-COA-007 widened) | The V41 chart | `PUT SUPPLIERS_FOREIGN` 211010105; then `SUPPLIERS` 211010105; as the owner, a role `SUPPLIERS_FOREIGNX` | `200`, listed after `SUPPLIERS`; `422 COA_ACCOUNT_ROLE_TAKEN` (one role per account); refused by `system_account_role_ck` | `coa_suppliers_foreign_role` | api |
