# UseCase-TRE

## Module Overview

The company's bank accounts: the master list of the accounts the company holds at banks, each pointing to the ledger account its movements are posted to. A bank account here is a record of its own (bank, type, number, a name people use) tied to one posting account of the chart; its balance and its movements are the ledger of that account, which the page links to (UC-FIN-003). Backend module `treasury`, package `com.bbacore.treasury.tre`. Web area `treasury` ("Tesorería y Bancos"), routes `/tesoreria/...`.

Written 2026-11-21 (roadmap increment 5, approved by the user: "continue with recommended").

Not written yet, with where each belongs:

- Bank movements (deposits, withdrawals, transfers, fees, cheques) and the balance a bank account shows: increment 6, with the payments that make them (UC-PAY). Nothing posts to a bank account in this increment, so the page shows no balance of its own: it links to the account's general ledger.
- Bank reconciliation (statement import, matching) and the cash-flow statement: later use cases of this module and UC-REP; the prototype's reconciliation is a static mock-up (`BR-TRE.md`, introduction).
- Foreign-currency accounts (USD): increment 10, with the exchange-rate lookup; until then a bank account is in quetzales only (BR-TRE-002).
- Choosing a bank account in a payment (supplier payment, ISR to SAT): UC-PAY (increment 6); the supplier's `paymentAccount` stays a ledger account until then.
- The petty cash and the point-of-sale till: UC-POS.

## Entities

| Table | Scope | Holds |
|---|---|---|
| `bank_account` | tenant, RLS (owner `treasury`) | `bank_name` (1 to 80), `account_type` (`MONETARIA` or `AHORRO`), `account_number` (1 to 30; digits, spaces and dashes), `name` (1 to 80, how people call it, e.g. "BI Monetaria principal"), `currency` (`GTQ` only, by a check), `ledger_account_id` (a composite foreign key to `account`, unique per tenant), `active`; standard columns |

Checks and indexes: `currency = 'GTQ'`; unique `(tenant_id, ledger_account_id) WHERE active` (BR-TRE-002: no two active bank accounts name one ledger account) with a plain index for the foreign key; unique `(tenant_id, lower(bank_name), translate(account_number, ' -', '')) WHERE active` (BR-TRE-002: the number is unique per bank among the active accounts, whatever the case of the bank's name and the spaces and dashes of the number). A closed account frees both, so the e2e specs can deactivate what they create and run again; `(tenant_id, name, id)` serves the default sort and `(tenant_id, bank_name, name, id)` the other. No delete grant on `bank_account` for the application role (BR-TRE-003). A company has a handful of bank accounts. The posting-active-asset condition on the ledger account is checked by the application when the account is set (reading the account shared, as UC-SUP does for its accounts); a guard trigger checks again that it is a posting asset account, and keeps the currency and the id unchanged. EXPLAIN evidence: the migration `tre_bank_account`.

Read by other modules, later, through `treasury.api` (payments, reconciliation).

## Actors

| Actor | Description |
|---|---|
| Finance manager | Creates and changes bank accounts (`bank_account.create`, `bank_account.update`); profile `FIN_GER` (and `ADMIN`) |
| Reader | Sees the bank accounts (`bank.read`): `TESORERIA`, `FIN_GER`, `AUDITOR`, `ADMIN` |

## Prototype parity

From the prototype inventory of 2026-11-21 (`prototype-scout`, treasury section). **The prototype has no bank-account master**: no bank-account table, no screen to create or edit one, no bank movement register, no cheque book, no bank transfer, no fee, balance or reconciliation logic. A "bank account" in the prototype is a V41 ledger account picked by a name filter on `/banco/i` (`bankOptions` L5833, which wrongly offers the investments account `1310102` and misses G&T): `111020101` BI, `111020102` BAC Q, `111020103` BAC $ (its currency field says Q), `111020104` G&T, `111020105` and `111020106` Internacional Q and $, `111020115` deposits in transit. That filter is used only in the supplier payment (`s18PayBank` L5835) and the ISR payment to SAT (L5935); the rest use `CTA.BANCO`, `CTA.CAJA` or the supplier's `ctaBancoDefault`. Status: `same`, `deliberate: <reason>` or `deferred: <what it waits for>` (format: `README.md`, "Prototype parity").

| Prototype (element and line) | Here | Status |
|---|---|---|
| No bank-account master, no screen: a bank account is a ledger account whose name matches `/banco/i` (`bankOptions` L5833) | UC-TRE-001..004 | deliberate: a master of its own (bank, type, number, name, ledger account, active) so a payment picks a bank account, not a name filter; the filter's mistakes (an investments account offered, G&T missed) are not ported |
| The accounts the prototype's regex finds: `111020101` BI, `111020102` BAC Q, `111020103` BAC $, `111020104` G&T, `111020105` and `111020106` Internacional, `111020115` deposits in transit | UC-TRE-003 (the demo seeds) | deliberate: the demo seeds two bank accounts, Banco Industrial on `111020101` and BAC on `111020102`, both monetarias in quetzales; the company adds the others |
| `111020103` BAC $ and `111020106` Internacional $ with `moneda` Q | UC-TRE-003 (BR-TRE-002) | deliberate: quetzales only for now, `currency` is `GTQ`; dollar accounts come with increment 10 and the exchange-rate lookup |
| Supplier payment: PAG number, method, reference, "Cuenta bancaria" picked by name, posts D PROVEEDORES / H bank, no balance check (`s18PayBank` L5835, `S.pagosProveedores` L5837) | none | deferred: UC-PAY |
| ISR payment to SAT picks the bank by the same filter (L5935) | none | deferred: UC-PAY |
| Bank reconciliation sketch: account, period, "Cargar estado de cuenta", "Reglas de match", fixed pairs with scores (`reconciliation` L5332-5375) | none | deferred: UC-TRE (a later increment; the sketch holds no rule, `BR-TRE.md` introduction) |
| Cash flow (`cashFlowRender` L3829, `cashBalance` L2628, legacy codes) | none | deferred: UC-REP (BR-TRE-001) |
| Customer receipt `registrarCobro` L1049: orphaned in the winning UI | none | deferred: UC-CLI, UC-SAL |
| POS till `S.caja` L1976 and shifts L10990-10994 (deposits with no entry); petty cash: no module | none | deferred: UC-POS |
| Currency: GTQ only; FX table and Banguat fetch L7195-7212 (sales only) | UC-TRE-003 | deliberate: quetzales only (BR-TRE-002); exchange rates are UC-INT and increment 10 |
| Permissions `PROFILES27` `bank.view`, `bank.approve`, `bank.reconcile`, `payment.*`; no screen checks them | `bank.read`, `bank_account.create`, `bank_account.update` | deliberate: BR-APR-005; `bank.read` renamed from `bank.view`; `bank.approve` and `bank.reconcile` wait for the reconciliation |
| Menu entries "Caja y Bancos" (a POS till session) and "Conciliación Bancaria" under "Tesorería y Bancos" | UC-TRE-001, UC-TRE-002 | deliberate: the new screen "Cuentas bancarias" under "Tesorería y Bancos"; "Caja y Bancos" is the till (UC-POS) and the reconciliation is deferred |

---

## Use Cases by Actor

### Finance manager Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-TRE-003 | Create a bank account | `POST /api/v1/bank-accounts` | `bank_account.create` | BR-TRE-002, BR-APR-005 |
| UC-TRE-004 | Change a bank account | `PATCH /api/v1/bank-accounts/{id}` | `bank_account.update` | BR-TRE-002, BR-TRE-003, BR-APR-005 |

### Reader Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-TRE-001 | List bank accounts | `GET /api/v1/bank-accounts` | `bank.read` | BR-TRE-003, BR-APR-005 |
| UC-TRE-002 | See a bank account | `GET /api/v1/bank-accounts/{id}` | `bank.read` | BR-APR-005 |

---

## Use Cases

Every endpoint runs the checks of `UseCase-AUTH.md`, "Every authenticated request". Their failures (`AUTH_UNAUTHENTICATED`, `CSRF_TOKEN_INVALID`, `AUTH_FORBIDDEN`) are listed once per use case and not described again.

**The bank account's shape** (`BankAccountResponse`), in every answer:

| Field | Holds |
|---|---|
| `id`, `version`, `createdAt`, `createdBy`, `updatedAt`, `updatedBy` | As in `API_CONVENTIONS.md`, section 3 |
| `name`, `bankName` | Texts |
| `accountType` | `MONETARIA` or `AHORRO` |
| `accountNumber` | Text: digits, spaces and dashes |
| `currency` | `GTQ` |
| `ledgerAccount` | `{ id, code, name, status }` of the account the movements are posted to |
| `active` | Boolean |

### UC-TRE-001: List bank accounts

**Goal:** The user finds a bank account of the company.

**Description:** Returns the company's bank accounts by name by default, with a search and a state filter. An inactive account is listed like any other, with its state (BR-TRE-003). The screen "Cuentas bancarias" shows the table; a row opens the account's page.

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens Tesorería y Bancos, Cuentas bancarias; searches or filters |

**Preconditions:** Permission `bank.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-TRE-003, BR-APR-005

**Prototype:** none: the prototype has no bank-account master (see "Prototype parity").

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Cuentas bancarias" |
| 2 | Web | Sends `GET /api/v1/bank-accounts` |
| 3 | System | Validates the parameters; reads the tenant's bank accounts under RLS with the filters, ordered, one page plus one row, the count, and each one's ledger account |
| 4 | System | Answers `200` with the page and `total` |
| 5 | Web | Shows the table (Nombre, Banco, Tipo, Número, Cuenta contable, Estado) |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `bank.read` |
| 2 | Web | The menu entry is hidden for a user without it |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown parameter, `active` that is not `true` or `false`, `q` over 50 characters: `400 QUERY_PARAM_INVALID` with `params.param`. A sort field outside the whitelist: `400 SORT_FIELD_INVALID`. A `size` above 200: `400 PAGE_SIZE_INVALID` |

#### Alternative Flows

**A1: Search and state** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `q` and `active` |
| 2 | System | Keeps the accounts whose name, bank or number contain `q`, ignoring case and accents, and the active or inactive ones (BR-TRE-003: an inactive account is listed unless `active=true`) |

#### API Endpoint

`GET /api/v1/bank-accounts`: synchronous. **Offset pagination** (`page`, `size` up to 200; a company has a handful). Filter whitelist: `q` (at most 50 characters), `active` (`true` or `false`). Sortable fields: `name`, `bankName`; default `name` ascending, the id last. Both are served by the indexes of "Entities".

**Counts:** plain COUNT under the filters (justified: a handful of rows per company, read when a person opens the screen; `db/CLAUDE.md`, "Counters", rule 5). `total` is always present.

**Sample Response** `200`, shortened to one item

```json
{ "items": [ { "id": "0193c1a0-2b00-7a10-8c01-000000000k01", "name": "BI Monetaria principal", "bankName": "Banco Industrial",
               "accountType": "MONETARIA", "accountNumber": "000-123456-7", "currency": "GTQ",
               "ledgerAccount": { "id": "…", "code": "111020101", "name": "Banco Industrial, S.A.", "status": "ACTIVE" },
               "active": true, "version": 1 } ],
  "page": { "size": 50, "hasNext": false, "total": 2 } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-001-01 | List on screen | The two seeded bank accounts of the first company | Open "Cuentas bancarias", search "BAC" | The table lists both; the search leaves one | A row opens the account's page | e2e |
| TC-TRE-001-02 | Filters, default order and sort | Three accounts, one inactive, two with the same name at different banks | none; `q` by name, bank and number (with accents); `active=false`; `sort=bankName`; `sort=-name`; `sort=accountNumber`; `size=201`; `foo=1` | Name ascending by default with the id as tie break; the matching rows; `400 SORT_FIELD_INVALID`; `400 PAGE_SIZE_INVALID`; `400 QUERY_PARAM_INVALID` | `total` counts the matches; the inactive account is listed by default; the ledger account's code and status present | api |
| TC-TRE-001-03 | Tenant isolation | Bank accounts in tenants A and B | `GET /bank-accounts` as a user of B | Only B's | A's names do not show; `total` counts B's | api |
| TC-TRE-001-04 | No permission | A user without `bank.read` | `GET /bank-accounts` | `403 AUTH_FORBIDDEN` | `params.permission` is `bank.read` | api |

### UC-TRE-002: See a bank account

**Goal:** The user reads a bank account's data and goes to its movements.

**Description:** Returns the bank account with its ledger account. The page shows the data, "Editar" for a user with `bank_account.update`, and a link "Ver libro mayor" to the general ledger of its ledger account (UC-FIN-003), which is where its balance and movements are read (for a user with `report.read`; the web decides to show the link, the report checks the permission itself).

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens a bank account from the list |

**Preconditions:** Permission `bank.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-APR-005

**Prototype:** none (see "Prototype parity").

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens a bank account |
| 2 | Web | Sends `GET /api/v1/bank-accounts/{id}` |
| 3 | System | Reads the bank account under RLS and its ledger account |
| 4 | System | Answers `200` with the bank account's shape and `ETag` |
| 5 | Web | Shows the page and the link to the general ledger of the ledger account |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `bank.read` |

**E2: Not found** (at Step 3) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The id does not exist, belongs to another tenant, or is not a UUID. Answers `404` |
| 2 | Web | Shows the not-found state with a link to the list |

#### Alternative Flows

none.

#### API Endpoint

`GET /api/v1/bank-accounts/{id}`: synchronous. Answers the bank account's shape. `ETag` is the version.

**Sample Response** `200`, `ETag: "1"`: the shape of the sample of UC-TRE-001.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-002-01 | Page on screen | A seeded bank account; the administrator (the demo tenants have no finance manager user) | Open it from the list | Its data and the link "Ver libro mayor" to its ledger account; "Editar" shown | The link goes to the general ledger of `111020101` | e2e |
| TC-TRE-002-02 | Body, not found and tenant isolation | A bank account of tenant A | `GET` it (`200`, `ETag`); as a user of B; a random id; `abc` | `200` with the whole shape; `404 RESOURCE_NOT_FOUND` each time | `ledgerAccount` has `id`, `code`, `name`, `status`; no permission gives `403` with `bank.read` | api |

### UC-TRE-003: Create a bank account

**Goal:** The finance manager registers a bank account of the company and ties it to its ledger account.

**Description:** Creates the bank account with its bank, type, number, name and ledger account. The ledger account must be a posting, active asset account (family 1) of the company that no other bank account names (BR-TRE-002). The currency is quetzales.

| Field | Value |
|---|---|
| Primary Actor | Finance manager |
| Trigger | "Nueva cuenta bancaria" on the list, fills the dialog, "Crear" |

**Preconditions:** Permissions `bank.read` and `bank_account.create`; for the picker of the ledger account, `account.read`.

**Postconditions (Success):** A bank account; an `audit_event` `bank_account.create` with the name, the bank, the number and the ledger account's code.

**Rules:** BR-TRE-002, BR-APR-005

**Prototype:** none: the prototype has no bank-account master (see "Prototype parity").

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Nueva cuenta bancaria": name, bank, type (Monetaria by default), number, and the ledger account picked from the active posting asset accounts; fills it and clicks "Crear" |
| 2 | Web | Sends `POST /api/v1/bank-accounts` with the body and an `Idempotency-Key` |
| 3 | System | Validates the body (types, limits, codes; unknown fields refused); checks the ledger account (BR-TRE-002), reading it shared |
| 4 | System | In one transaction: inserts the bank account (the unique indexes refuse a number already used at the bank and a ledger account already named) and the `audit_event` `bank_account.create` |
| 5 | System | Answers `201` with the bank account, `Location` and `ETag` |
| 6 | Web | Closes the dialog, shows "Se creó la cuenta bancaria." and opens its page |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `bank_account.create` |
| 2 | Web | A user without it sees no "Nueva cuenta bancaria" |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-TRE-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Every field error in one answer: `REQUIRED` (`name`, `bankName`, `accountNumber`, `ledgerAccountId`), `TOO_LONG`, `INVALID_FORMAT` (`accountNumber` with a character other than digits, spaces and dashes; a UUID), `NOT_ALLOWED_VALUE` (`accountType` outside the two; `currency` other than `GTQ`), `UNKNOWN_FIELD` (`active`, `id` or an unknown field) |

**E3: Ledger account cannot be used** (at Step 3) `VALIDATION_FAILED` (BR-TRE-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An id that is not an account of the company: `REFERENCE_NOT_FOUND`; a grouping account, or one that is not an asset account (not family 1): `REFERENCE_NOT_ALLOWED`; an inactive account: `REFERENCE_INACTIVE`; an account another bank account already names: `NOT_UNIQUE` on `ledgerAccountId`. All on `ledgerAccountId` |

**E4: Number already used at the bank** (at Step 4) `VALIDATION_FAILED` (BR-TRE-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another bank account of the company has the same bank (ignoring case) and the same number: field error `NOT_UNIQUE` on `accountNumber`. Two requests at once: the unique index refuses the second the same way |

**E5: Missing, replayed or reused key** (at Step 2) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No `Idempotency-Key` header, or one that is not a UUID: `400 VALIDATION_FAILED` with the field error on `Idempotency-Key`. The same key with the same body answers the stored `201` again, with no second bank account; with another body `422 IDEMPOTENCY_KEY_REUSED`; while the first is running `409 IDEMPOTENCY_IN_PROGRESS` (`API_CONVENTIONS.md`, section 8) |

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/bank-accounts`: synchronous. **`Idempotency-Key` required.** Body: `name`, `bankName`, `accountType` (default `MONETARIA`), `accountNumber`, `currency` (default `GTQ`, the only value), `ledgerAccountId`. Limits: `name` 1 to 80, `bankName` 1 to 80, `accountNumber` 1 to 30 (digits, spaces, dashes; trimmed).

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "name": "BAC Monetaria", "bankName": "BAC Credomatic", "accountType": "MONETARIA", "accountNumber": "90-123-456-7",
  "ledgerAccountId": "0193c1a0-2b00-7a10-8c01-000000000a02" }
```

**Sample Response** `201`, `Location: /api/v1/bank-accounts/{id}`, `ETag: "1"`: the bank account with `currency` `GTQ` and `active` true.

**Error codes:** `VALIDATION_FAILED` (400), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-003-01 | Create on screen | The administrator of the second demo company | "Nueva cuenta bancaria", fill the data, pick an account, "Crear" | The notice; the account's page | The account shows in the list; in `finally` it is deactivated, which frees its ledger account and number for the next run (BR-TRE-002) | e2e |
| TC-TRE-003-02 | Created with audit | An active posting asset account | The sample request | `201`, `Location`, `ETag: "1"` | `currency` `GTQ`, `accountType` `MONETARIA`, active; one `audit_event` `bank_account.create` with name, bank, number and ledger account code in `after` | api |
| TC-TRE-003-03 | Validation | A bank account at the same bank with number `90-123-456-7` on account `111020102`; a grouping account, an inactive account, a liability account | Number `12 AB`; `accountType` `CORRIENTE`; `currency` `USD`; `"active": false`; the same number at the same bank in other case; a ledger account that is grouping, inactive, a liability, already named, unknown | `400 VALIDATION_FAILED` for each | `INVALID_FORMAT`, `NOT_ALLOWED_VALUE` twice, `UNKNOWN_FIELD`, `NOT_UNIQUE` on `accountNumber`, then on `ledgerAccountId`, `REFERENCE_NOT_ALLOWED` twice, `REFERENCE_INACTIVE`, `REFERENCE_NOT_FOUND`; nothing saved | api |
| TC-TRE-003-04 | Idempotent replay | none | The same key and body twice; the same key with another body | The stored `201` twice, one bank account; then `422 IDEMPOTENCY_KEY_REUSED` | One bank account | api |
| TC-TRE-003-05 | No permission | A user with `bank.read` only | `POST /bank-accounts` | `403 AUTH_FORBIDDEN` | `params.permission` is `bank_account.create` | api |

### UC-TRE-004: Change a bank account

**Goal:** The finance manager corrects a bank account or takes it out of use.

**Description:** Changes any of the name, bank, type, number, ledger account and the active flag. The currency is not changeable (quetzales only, BR-TRE-002) and is refused as an unknown field. A bank account is never deleted: it is deactivated (BR-TRE-003) and stays in the list. The same rules as at creation apply to a ledger account that is changed. The movements already posted to the old ledger account stay there: the link is only the pointer to read them.

| Field | Value |
|---|---|
| Primary Actor | Finance manager |
| Trigger | "Editar" on the account's page, changes, "Guardar"; or "Desactivar" / "Activar" |

**Preconditions:** Permissions `bank.read` and `bank_account.update`.

**Postconditions (Success):** The bank account changed, `version` one higher; an `audit_event` `bank_account.update` with the name and the changed fields before and after.

**Rules:** BR-TRE-002, BR-TRE-003, BR-APR-005

**Prototype:** none (see "Prototype parity").

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Editar" opens the dialog with the account's data; changes fields; clicks "Guardar" |
| 2 | Web | Sends `PATCH /api/v1/bank-accounts/{id}` with the changed fields and `If-Match: "<version>"` |
| 3 | System | Validates as UC-TRE-003 step 3 (no field can be `null`) |
| 4 | System | In one transaction: locks the bank account where the id and the version match; updates it; inserts the `audit_event` |
| 5 | System | Answers `200` with the bank account and the new `ETag` |
| 6 | Web | Shows "Se guardó la cuenta bancaria." and refreshes the page |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `bank_account.update` |
| 2 | Web | A user without it sees no "Editar" |

**E2: Stale version** (at Step 4) `VERSION_CONFLICT`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No row matches the id and the version. Answers `412` with `params.current` |
| 2 | Web | Says someone else changed the account, reloads it and keeps the dialog's values to apply again |

**E3: Invalid body, number used, ledger account cannot be used** (at Step 3) [api] `VALIDATION_FAILED` (BR-TRE-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-TRE-003 E2 to E4 for the fields that can change; `currency` gives `UNKNOWN_FIELD`; a field that is `null` gives `REQUIRED`; keeping the same ledger account is not a clash with itself |

**E4: Not found** (at Step 3) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `404` for an unknown id, another tenant's, or not a UUID |

**E5: Missing `If-Match`** (at Step 3) [api] `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `428` |

#### Alternative Flows

**A1: Nothing changes** (at Step 4) [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The body is `{}` or repeats the stored values. Answers `200` with the bank account as it is: same `version`, no `audit_event`. The `If-Match` check still applies |

**A2: Deactivate or reactivate** (at Step 1) (BR-TRE-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | "Desactivar" or "Activar" sends `{ "active": false }` or `{ "active": true }`; an inactive account stays in the list with its state; closing it frees its ledger account and its number for another account (BR-TRE-002), and reactivating it is refused with `NOT_UNIQUE` while another active account holds either |

#### API Endpoint

`PATCH /api/v1/bank-accounts/{id}`: synchronous, JSON merge patch. **`If-Match` required.** `Idempotency-Key` not used (guarded by the version). Body: any of `name`, `bankName`, `accountType`, `accountNumber`, `ledgerAccountId`, `active`.

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "1"`

```json
{ "name": "BAC Monetaria operaciones", "active": true }
```

**Sample Response** `200`, `ETag: "2"`: the bank account with the new name.

**Error codes:** `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-004-01 | Change on screen | A bank account the spec creates in the second demo company as its administrator (deactivated in `finally`) | "Editar", change the name, "Guardar" | The notice; the page shows the new name | The list shows it | e2e |
| TC-TRE-004-02 | Change and audit | A bank account | `{ "name": "…", "accountNumber": "…" }` | `200`, `version` +1 | One `audit_event` `bank_account.update` with before and after of the changed fields; `{}` and the stored values again give `200` at the same `version` and no event | api |
| TC-TRE-004-03 | Stale and missing `If-Match` | A bank account at version 2 | `If-Match: "1"`; no header | `412 VERSION_CONFLICT` with `params.current` 2; `428 VERSION_REQUIRED` | Account unchanged; no audit event | api |
| TC-TRE-004-04 | Deactivate | An active bank account | `{ "active": false }` | `200`, inactive | Still listed and returned by id; a new account may take its ledger account, and then reactivating it is refused with `NOT_UNIQUE` on both fields; there is no endpoint that deletes it; not found for another tenant's id (`404`), no permission `403` with `bank_account.update` | api |
| TC-TRE-004-05 | Validation | Two bank accounts; a grouping account | `currency`; `"accountNumber": null`; the other account's number at the same bank; the other account's ledger account; the grouping account | `400 VALIDATION_FAILED` for each | `UNKNOWN_FIELD`, `REQUIRED`, `NOT_UNIQUE` on `accountNumber`, `NOT_UNIQUE` on `ledgerAccountId`, `REFERENCE_NOT_ALLOWED`; the account unchanged | api |

---

## Implementation Status

Backend built 2026-11-21 (roadmap increment 5, approved by the user: "continue with recommended"): module `treasury` (`tre`), the migration `tre_bank_account`, the demo seeds `db/seeds/100_demo_bank_accounts.sql` and the permissions in the seeded profiles. The reconciliation's codes `bank.approve` and `bank.reconcile` are declared by the module (the registry asks it) and checked by no endpoint yet. Web built 2026-11-21: the area `treasury` with "Cuentas bancarias" (list, page, the create and change dialog, deactivate and activate through a confirmation), e2e specs `web/e2e/treasury.bank-accounts.spec.ts`. What the web leaves out or adds: the list's state filter is "Activas" / "Inactivas" / all (`?estado=`); "Ver libro mayor" is a button shown only with `report.read`; the ledger account picker needs `account.read` (a user without it can still change the other fields, and creating is disabled with a note); "Activar" can be refused when another active account took the ledger account or the number meanwhile (BR-TRE-002), which the page says in the field's words.

| UC | Status |
|---|---|
| UC-TRE-001 | Implemented (backend and web) |
| UC-TRE-002 | Implemented (backend and web) |
| UC-TRE-003 | Implemented (backend and web) |
| UC-TRE-004 | Implemented (backend and web) |

## Error Codes Used

| Code | HTTP | Used by |
|---|---|---|
| `AUTH_FORBIDDEN` | 403 | UC-TRE-001..004 |
| `AUTH_UNAUTHENTICATED` | 401 | UC-TRE-001..004 |
| `CSRF_TOKEN_INVALID` | 403 | UC-TRE-003, UC-TRE-004 |
| `IDEMPOTENCY_IN_PROGRESS` | 409 | UC-TRE-003 |
| `IDEMPOTENCY_KEY_REUSED` | 422 | UC-TRE-003 |
| `PAGE_SIZE_INVALID` | 400 | UC-TRE-001 |
| `QUERY_PARAM_INVALID` | 400 | UC-TRE-001 |
| `RESOURCE_NOT_FOUND` | 404 | UC-TRE-002, UC-TRE-004 |
| `SORT_FIELD_INVALID` | 400 | UC-TRE-001 |
| `VALIDATION_FAILED` | 400 | UC-TRE-003, UC-TRE-004 |
| `VERSION_CONFLICT` | 412 | UC-TRE-004 |
| `VERSION_REQUIRED` | 428 | UC-TRE-004 |

No code of its own: the field errors are the generic ones (`REQUIRED`, `INVALID_FORMAT`, `TOO_LONG`, `NOT_ALLOWED_VALUE`, `NOT_UNIQUE`, `REFERENCE_INACTIVE`, `REFERENCE_NOT_ALLOWED`, `REFERENCE_NOT_FOUND`, `UNKNOWN_FIELD`).

## Permissions Summary

| Permission | Use cases | Profiles |
|---|---|---|
| `bank.read` | UC-TRE-001, UC-TRE-002 | `ADMIN`, `TESORERIA`, `FIN_GER`, `AUDITOR` |
| `bank_account.create` | UC-TRE-003 | `ADMIN`, `FIN_GER` |
| `bank_account.update` | UC-TRE-004 | `ADMIN`, `FIN_GER` |

Audit actions written by this module: `bank_account.create`, `bank_account.update` (INFO), entity type `bank_account`.
