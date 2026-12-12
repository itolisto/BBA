### UC-COA-004: Update an account's control settings

**Goal:** The user marks a posting account as budgetable, says which dimensions its lines must carry, and names the values a new line on it starts with.

**Description:** Changes any of eight settings of a posting account: `budgetable`, `requireCostCenter`, `requireBusinessLine`, `requireProject`, the defaults `defaultCostCenterId`, `defaultBusinessLineId`, `defaultProjectId` (BR-DIM-002), and since slice 12e `partnerKind`, the kind of partner a manual entry's line on it names (`CUSTOMER`, `SUPPLIER`, since slice 14b stage 4 `EMPLOYEE`, or `null`, BR-COA-008). Nothing else of the account can be changed here: code, name, parent, role and status are the official catalogue's, or were set when the company created the account (UC-COA-005).

| Field | Value |
|---|---|
| Primary Actor | Accounting user |
| Trigger | Clicks "Guardar cambios" on the account card |

**Preconditions:** Permissions `account.read` and `account.update`. The account is a posting account.

**Postconditions (Success):** The settings are saved, `version` is one higher, `updatedAt` and `updatedBy` are set, and an `audit_event` `account.update` exists with the fields that changed. The "exigir" settings take effect at posting (a line on the account must carry the dimension, UC-JRN-001, BR-JRN-013), the defaults on the entry screen (it prefills a new line on the account with the defaults that are active, BR-DIM-002), `partnerKind` at the next manual posting (UC-JRN-001 E20, E21; an entry posted before, and its reversal, are not affected, BR-COA-008), and `budgetable` when budgets exist.

**Rules:** BR-COA-004, BR-COA-008, BR-DIM-002, BR-APR-005

**Prototype:** `a44SaveAccount` L11622, card `renderDetail41` L11656 ("Presupuesto y control", "Dimensiones y automatización"). Deliberate differences: the save needs a permission and is audited (the prototype has neither); a stale card is refused instead of overwriting; the annual budget amount is not in this slice; the default branch is not ported (the branch is the entry's); a default must be an active value (the prototype lists inactive ones, L11600). The prototype's success text says the official catalogue was not modified; that stays true here.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | On the card of a posting account, changes "Cuenta presupuestable", any of "Exigir centro de costo", "Exigir línea de negocio", "Exigir proyecto", or any of "Centro de costo predeterminado", "Línea de negocio predeterminada" ("Según operación" for none), "Proyecto predeterminado" ("Sin proyecto preasignado" for none), each offering the active values of its kind read with UC-DIM-001, or "Tipo de socio requerido" ("Ninguno", "Cliente", "Proveedor"; since slice 12e, the web with stage 2), and clicks "Guardar cambios" |
| 2 | Web | Sends `PATCH /api/v1/accounts/{id}` with only the changed fields and `If-Match: "<version>"` |
| 3 | System | Reads the account under RLS and validates the body: only the eight settings; the flags booleans, the defaults a UUID or `null` (no default), `partnerKind` `CUSTOMER`, `SUPPLIER`, `EMPLOYEE` (since slice 14b stage 4) or `null` (none) |
| 4 | System | Checks that the account's role is `POSTING` (BR-COA-004), then reads each default named through `org` (`org.api.Dimensions`): it exists in the tenant and is active (BR-DIM-002) |
| 5 | System | In one transaction: updates the row where the id and the version match, raising the version, and inserts the `audit_event` `account.update` (entity: the account; `before` and `after` hold only the changed fields, a default as the value's code or `null`, `partnerKind` as sent, and the account's `code`) |
| 6 | System | Answers `200` with the account and the new `ETag` |
| 7 | Web | Refreshes the card and the row (the "Auto" tag may change) and shows the saved notice |

The database keeps the defaults on posting accounts too (the check of BR-COA-004 on `account`; and since slice 12e the partner kind, `account_partner_kind_ck`, BR-COA-008), and a value named as a default cannot be deleted (UC-DIM-004 E3).

#### Error Flows

**E1: Grouping account** (at Step 4) [api] `COA_ACCOUNT_NOT_POSTING` (BR-COA-004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The account's role is `GROUP`. Answers `422` and changes nothing |
| 2 | Web | Does not reach this flow: on a grouping account the settings and the button are disabled, with a hint to configure a posting account |

**E2: Stale version** (at Step 5) `VERSION_CONFLICT`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No row matches the id and the version. Answers `412` with `params.current` |
| 2 | Web | Says that someone else changed the account, reloads it (UC-COA-003) and keeps the user's unsaved choices visible to apply again |

**E3: Missing `If-Match`** (at Step 3) [api] `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `428` |

**E4: Invalid body** (at Step 3) [api] `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A flag that is not a boolean, or a default that is not a UUID, gives `INVALID_FORMAT`; a `partnerKind` other than `CUSTOMER`, `SUPPLIER` and `EMPLOYEE` gives `NOT_ALLOWED_VALUE`; a flag sent as `null` gives `REQUIRED` (a default sent as `null` clears it); any other field (`name`, `code`, `status`, `role`, `parentId`, ...) gives `UNKNOWN_FIELD`. Answers `400` with `fieldErrors` and changes nothing |

**E5: Account not found** (at Step 3) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The id does not exist or belongs to another tenant. Answers `404` |

**E6: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `account.update`, whether or not the id exists |
| 2 | Web | For a user with `account.read` only, the card is read-only and has no save button |

**E7: Missing or wrong XSRF header** (at Step 3) [api] `CSRF_TOKEN_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` |

**E8: Unknown default** (at Step 4) [api] `VALIDATION_FAILED` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A default names an id that is not a value of its kind in the tenant (another kind's, another tenant's, none). Answers `400` with `REFERENCE_NOT_FOUND` on the field |

**E9: Inactive default** (at Step 4) `COA_DEFAULT_DIMENSION_INACTIVE` (BR-DIM-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A default names an inactive value. Answers `422` with `params.field` and `params.code`; nothing changes. A default that became inactive after it was set stays, and is not sent again by the card |
| 2 | Web | Does not reach this flow, except when the value is made inactive while the card is open |

#### Alternative Flows

**A1: Nothing changes** (at Step 5) [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The body is `{}` or repeats the stored values. Answers `200` with the account as it is: same `version`, no `audit_event`. The `If-Match` check still applies |

#### API Endpoint

`PATCH /api/v1/accounts/{id}`: synchronous, JSON merge patch. **`If-Match` required.** `Idempotency-Key` not used (a `PATCH` guarded by the version is safe to repeat: the second attempt gets `412`).

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "3"`

```json
{ "budgetable": true, "requireCostCenter": true, "defaultCostCenterId": "0193c1a0-1b00-7a10-8c01-000000000c02" }
```

**Sample Response** `200`, `ETag: "4"`: the account as in UC-COA-003, with `"budgetable": true`, `"requireCostCenter": true`, `defaultCostCenter` the value 02, `"version": 4`.

**Sample Error** `400`

```json
{ "code": "VALIDATION_FAILED", "params": {},
  "fieldErrors": [ { "field": "name", "code": "UNKNOWN_FIELD", "params": {} } ],
  "traceId": "4bf92f3577b34da6a3ce929d0e0e4736" }
```

**Error codes:** `COA_ACCOUNT_NOT_POSTING` (422), `COA_DEFAULT_DIMENSION_INACTIVE` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-COA-004-01 | Save settings from the card | User with `account.update`, posting account | Tick "Exigir centro de costo", save | Saved notice; the row shows "Auto" | The setting is still on after a reload | e2e |
| TC-COA-004-02 | Partial update | Posting account, version 3 | `{ "budgetable": true }`, `If-Match: "3"` | `200`, `version` 4, `ETag: "4"` | The other three settings unchanged; `updatedBy` is the caller | api |
| TC-COA-004-03 | Audit event | Posting account | Change two settings | `200` | One `audit_event` `account.update` with the actor, the account id, and `before` / `after` holding exactly the two fields and the account's `code` (so the log names it, UC-AUD-001) | api |
| TC-COA-004-04 | Stale `If-Match` gives 412 | Account at version 4 | `If-Match: "3"` | `412 VERSION_CONFLICT` | `params.current` is 4; row unchanged; no `audit_event` | api |
| TC-COA-004-05 | Stale card on screen | Two sessions on the same account | Second session saves after the first | Conflict notice, card reloaded with the first session's values | | e2e |
| TC-COA-004-06 | Missing `If-Match` | Posting account | No header | `428 VERSION_REQUIRED` | | api |
| TC-COA-004-07 | Grouping account | Account `1` (`GROUP`) | `{ "budgetable": true }` | `422 COA_ACCOUNT_NOT_POSTING` | Row unchanged; no `audit_event` | api |
| TC-COA-004-08 | Grouping account on screen | Card of a grouping account | Open it | Settings and "Guardar cambios" disabled | | e2e |
| TC-COA-004-09 | Official fields are not editable | Posting account | `{ "name": "Otro" }` | `400 VALIDATION_FAILED` | `fieldErrors` has `name` `UNKNOWN_FIELD`; the name is unchanged | api |
| TC-COA-004-10 | Wrong type and null | Posting account | `{ "budgetable": "si", "requireProject": null }` | `400 VALIDATION_FAILED` | `budgetable` `INVALID_FORMAT`, `requireProject` `REQUIRED` | api |
| TC-COA-004-11 | Nothing changes | Posting account, version 3 | `{}` with `If-Match: "3"` | `200`, `version` 3 | No `audit_event` | api |
| TC-COA-004-12 | Tenant isolation | Account of tenant A | `PATCH` as a user of B with `account.update` | `404 RESOURCE_NOT_FOUND` | A's row unchanged | api |
| TC-COA-004-13 | No permission | User with `account.read` only | Valid `PATCH` | `403 AUTH_FORBIDDEN` | `params.permission` is `account.update`; row unchanged | api |
| TC-COA-004-14 | Read-only card | User with `account.read` only | Open a posting account | Settings shown, not editable, no save button | | e2e |
| TC-COA-004-15 | Missing XSRF header | User with `account.update` | No `X-XSRF-TOKEN` | `403 CSRF_TOKEN_INVALID` | Row unchanged | api |
| TC-COA-004-16 | Defaults | Posting account, cost centre 02, business line 05 | `{ "defaultCostCenterId": <02>, "defaultBusinessLineId": <05> }`; then `{ "defaultCostCenterId": null }` | `200` twice | The account answers both defaults with code, name and state, then only the business line; the list item (UC-COA-002) carries them; the audit event's `before` and `after` hold the codes | api |
| TC-COA-004-17 | Unknown default | A business line's id; a cost centre of another tenant | As `defaultCostCenterId` | `400 VALIDATION_FAILED` | `REFERENCE_NOT_FOUND` on `defaultCostCenterId`, the same body | api |
| TC-COA-004-18 | Inactive default | An inactive project | As `defaultProjectId` | `422 COA_DEFAULT_DIMENSION_INACTIVE` | `params.field` is `defaultProjectId`, `params.code` its code; nothing changed | api |
| TC-COA-004-19 | Defaults on a grouping account | Account `1` | `{ "defaultCostCenterId": <02> }`; the same as the owner role in SQL | `422 COA_ACCOUNT_NOT_POSTING`; the database refuses the row | | api |
| TC-COA-004-20 | Defaults on the card | Posting account, seeded dimensions | Pick "02 Ventas" as the default cost centre, save, reload | Saved notice; the card shows it and the row shows "Auto" | The selects list active values only | e2e |
| TC-COA-004-21 | The partner kind is set and cleared (slice 12e) | Posting account at version 1 | `{ "partnerKind": "SUPPLIER" }`, then `{ "partnerKind": null }` | `200` both | `partnerKind` `SUPPLIER`, then `null`, saved in the row; two `account.update` events with the account's code and the kind | api |
| TC-COA-004-22 | Only a kind, only on a posting account (slice 12e) | Same; account `1` | `{ "partnerKind": "TERCERO" }` (not a kind; `EMPLOYEE` is one since slice 14b stage 4); a kind on account `1` | `400 VALIDATION_FAILED` `NOT_ALLOWED_VALUE` on `partnerKind`; `422 COA_ACCOUNT_NOT_POSTING` | Nothing changed: version 3 | api |
| TC-COA-004-23 | The employee kind (slice 14b stage 4, BR-COA-008 as revised) | Posting account at version 1 | `{ "partnerKind": "EMPLOYEE" }` | `200` | `partnerKind` `EMPLOYEE`, saved in the row (`account_partner_kind_ck` as widened by `V20261211120100`) | api |
