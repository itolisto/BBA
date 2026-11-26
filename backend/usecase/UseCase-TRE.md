# UseCase-TRE

## Module Overview

The company's bank accounts: the master list of the accounts the company holds at banks, each pointing to the ledger account its movements are posted to, and the bank's own movements on them (deposits, bank notes, transfers between the company's accounts), each posted to the journal when it is recorded. A bank account here is a record of its own (bank, type, number, a name people use) tied to one posting account of the chart; its balance is the balance of that account, and its whole ledger (the supplier payments of increment 6c-2 included) is the general ledger of that account, which the page links to (UC-FIN-003). Backend module `treasury`, package `com.bbacore.treasury.tre`. Web area `treasury` ("Tesorería y Bancos"), routes `/tesoreria/...`.

Written 2026-11-21 (roadmap increment 5, approved by the user: "continue with recommended"); UC-TRE-005..008 written 2026-11-22 (increment 6a, approved by the user: "go with recommendation"), the first module that posts through `ledger.api.Postings` (ADR-0016).

Not written yet, with where each belongs:

- Withdrawals and cheques other than supplier payments, and the ISR to SAT: UC-PAY (the ISR to SAT later). Supplier payments are UC-PAY-006..011 (increment 6c-2, built 2026-11-23, backend and web): they post to the bank account's ledger account and so show in its balance and its general ledger, not in this module's movement list (BR-TRE-004), and a posted one counts as a movement of the account for the freeze of its ledger account (BR-TRE-008). A cheque register and cheque printing come later.
- A bank fee's IVA: a debit note posts its whole amount to the account picked; whether the IVA on bank fees is credited is a question for the accountant, and such a fee can be recorded as a supplier expense with 6b.
- Bank reconciliation (statement import, matching) and the cash-flow statement: later use cases of this module and UC-REP; the prototype's reconciliation is a static mock-up (`BR-TRE.md`, introduction).
- Foreign-currency accounts (USD): increment 10, with the exchange-rate lookup; until then a bank account is in quetzales only (BR-TRE-002).
- Choosing a bank account in a payment: the supplier payment picks one of this module's bank accounts (UC-PAY-008, increment 6c-2, through `treasury.api.BankAccounts`); the ISR to SAT later. The supplier's `paymentAccount` stays a ledger account, which the payment's page uses only to propose the bank account that names it.
- The point-of-sale till: designed with increment 7d (2026-11-26, `UseCase-POS.md`): a cash session's deposit into a bank account, the only route for cash to a bank from 7d (UC-TRE-007 E4), posts at once, is not a bank movement (BR-TRE-004) and counts as a movement of the account for BR-TRE-002 (BR-TRE-008). Petty cash: not planned.

## Entities

| Table | Scope | Holds |
|---|---|---|
| `bank_account` | tenant, RLS (owner `treasury`) | `bank_name` (1 to 80), `account_type` (`MONETARIA` or `AHORRO`), `account_number` (1 to 30; digits, spaces and dashes), `name` (1 to 80, how people call it, e.g. "BI Monetaria principal"), `currency` (`GTQ` only, by a check), `ledger_account_id` (a composite foreign key to `account`, unique per tenant), `active`, `has_movements` (set by the application with the row locked on its first movement, never unset, BR-TRE-002; since increment 6c-2, also on its first posted supplier payment, BR-TRE-008); standard columns |
| `bank_movement` | tenant, RLS (owner `treasury`) | `kind` (`DEPOSITO`, `NOTA_CREDITO_BANCARIA`, `NOTA_DEBITO_BANCARIA`, `TRANSFERENCIA`), `bank_account_id`, `destination_bank_account_id` (a transfer's only), `counterpart_account_id` (the other kinds' only; a composite foreign key to `account`), `movement_date`, `amount` (cents, 1 to 1 000 000 000 000), `bank_reference` (1 to 30), `concept` (1 to 200), `branch_id`, `cost_center_id`, `business_line_id`, `project_id` (nullable, composite foreign keys to the tables of `org`), `status` (`REGISTRADO`, `ANULADO`), `entry_id` (a composite foreign key to `journal_entry`, unique), `void_reason`, `voided_at`, `voided_by`; standard columns |

Checks and indexes: `currency = 'GTQ'`; unique `(tenant_id, ledger_account_id) WHERE active OR has_movements` (BR-TRE-002: no two active bank accounts name one ledger account, and one with movements keeps its own) with a plain index for the foreign key; unique `(tenant_id, lower(bank_name), translate(account_number, ' -', '')) WHERE active` (BR-TRE-002: the number is unique per bank among the active accounts, whatever the case of the bank's name and the spaces and dashes of the number). A closed account frees both, so the e2e specs can deactivate what they create and run again; `(tenant_id, name, id)` serves the default sort and `(tenant_id, bank_name, name, id)` the other. No delete grant on `bank_account` for the application role (BR-TRE-003). A company has a handful of bank accounts. The posting-active-asset condition on the ledger account is checked by the application when the account is set (reading the account shared, as UC-SUP does for its accounts); a guard trigger checks again that it is a posting asset account, and keeps the currency and the id unchanged. EXPLAIN evidence: the migration `tre_bank_account`.

`bank_movement`: the kind decides which of the two references is set (a check); the amount and the reference by checks; a guard trigger lets only the void's columns change, and only from `REGISTRADO` to `ANULADO`; a deferred constraint trigger checks at commit that a `REGISTRADO` movement's entry is `POSTED` and names the movement as its document (`BANK_MOVEMENT`, `MAIN`), that an `ANULADO` one's entry is `VOIDED`, that line 1 of the entry is the bank account's ledger account on the movement's side, and that its bank accounts have `has_movements` (set by the application, with the row locked, in the transaction of the account's first movement); a second deferred constraint trigger, on `journal_entry`, runs the same check when an entry of a bank movement changes state, so the entry cannot be voided without its movement. No delete grant. Indexes: `(tenant_id, movement_date, id)` for the default sort and the date range, `(tenant_id, amount, id)` for the amount sort, `(tenant_id, bank_account_id, movement_date, id)` and `(tenant_id, destination_bank_account_id, movement_date, id) WHERE destination_bank_account_id IS NOT NULL` for the account filter (and the foreign keys), the unique `(tenant_id, entry_id)`, and partial indexes for the foreign keys of the other account and the dimension values. EXPLAIN evidence: the migration `tre_bank_movement`.

Read by other modules through `treasury.api`: since increment 6c-2, `treasury.api.BankAccounts` for the supplier payments (`find(ids, forShare)`, the accounts, shared-locked on request, with their ledger account, state, currency and name; `markUsed(id, ledgerAccountId, actor)`, the row locked `FOR NO KEY UPDATE` and `has_movements` set only when the account is active and still names that ledger account, at the payment's approval; `UseCase-PAY.md`, "Entities"); later the reconciliation.

## Actors

| Actor | Description |
|---|---|
| Finance manager | Creates and changes bank accounts (`bank_account.create`, `bank_account.update`) and voids bank movements (`bank_movement.void`); profile `FIN_GER` (and `ADMIN`) |
| Treasurer | Records bank movements (`bank_movement.create`); profile `TESORERIA` (and `FIN_GER`, `ADMIN`) |
| Reader | Sees the bank accounts (`bank.read`): `TESORERIA`, `FIN_GER`, `AUDITOR`, `ADMIN` |

## Prototype parity

From the prototype inventory of 2026-11-21 (`prototype-scout`, treasury section). **The prototype has no bank-account master**: no bank-account table, no screen to create or edit one, no bank movement register, no cheque book, no bank transfer, no fee, balance or reconciliation logic. A "bank account" in the prototype is a V41 ledger account picked by a name filter on `/banco/i` (`bankOptions` L5833, which wrongly offers the investments account `1310102` and misses G&T): `111020101` BI, `111020102` BAC Q, `111020103` BAC $ (its currency field says Q), `111020104` G&T, `111020105` and `111020106` Internacional Q and $, `111020115` deposits in transit. That filter is used only in the supplier payment (`s18PayBank` L5835) and the ISR payment to SAT (L5935); the rest use `CTA.BANCO`, `CTA.CAJA` or the supplier's `ctaBancoDefault`. Status: `same`, `deliberate: <reason>` or `deferred: <what it waits for>` (format: `README.md`, "Prototype parity").

| Prototype (element and line) | Here | Status |
|---|---|---|
| No bank-account master, no screen: a bank account is a ledger account whose name matches `/banco/i` (`bankOptions` L5833) | UC-TRE-001..004 | deliberate: a master of its own (bank, type, number, name, ledger account, active) so a payment picks a bank account, not a name filter; the filter's mistakes (an investments account offered, G&T missed) are not ported |
| The accounts the prototype's regex finds: `111020101` BI, `111020102` BAC Q, `111020103` BAC $, `111020104` G&T, `111020105` and `111020106` Internacional, `111020115` deposits in transit | UC-TRE-003 (the demo seeds) | deliberate: the demo seeds two bank accounts, Banco Industrial on `111020101` and BAC on `111020102`, both monetarias in quetzales; the company adds the others |
| `111020103` BAC $ and `111020106` Internacional $ with `moneda` Q | UC-TRE-003 (BR-TRE-002) | deliberate: quetzales only for now, `currency` is `GTQ`; dollar accounts come with increment 10 and the exchange-rate lookup |
| Supplier payment: PAG number, method, reference, "Cuenta bancaria" picked by name, posts D PROVEEDORES / H bank, no balance check (`s18PayBank` L5835, `S.pagosProveedores` L5837) | UC-PAY-008, UC-PAY-009 | deliberate: built with increment 6c-2: a bank account of this master, credited on its ledger account at the approval; no balance check, as the prototype (`UseCase-PAY.md`, "Prototype parity", "Payments") |
| ISR payment to SAT picks the bank by the same filter (L5935) | none | deferred: UC-PAY (ISR withholding, after 6c-2) |
| Bank reconciliation sketch: account, period, "Cargar estado de cuenta", "Reglas de match", fixed pairs with scores (`reconciliation` L5332-5375) | none | deferred: UC-TRE (a later increment; the sketch holds no rule, `BR-TRE.md` introduction) |
| Cash flow (`cashFlowRender` L3829, `cashBalance` L2628, legacy codes) | none | deferred: UC-REP (BR-TRE-001) |
| Customer receipt `registrarCobro` L1049: orphaned in the winning UI | UC-SAL-009 | built 2026-11-25 (increment 7b-2): a receipt into a bank account is in its balance and sets `hasMovements` (UC-TRE-002, UC-TRE-004) |
| POS till `S.caja` L1976 and shifts L10990-10994 (deposits with no entry); petty cash: no module | UC-POS-001..006 | designed with 7d (`UseCase-POS.md`); petty cash not planned |
| Currency: GTQ only; FX table and Banguat fetch L7195-7212 (sales only) | UC-TRE-003 | deliberate: quetzales only (BR-TRE-002); exchange rates are UC-INT and increment 10 |
| Permissions `PROFILES27` `bank.view`, `bank.approve`, `bank.reconcile`, `payment.*`; no screen checks them | `bank.read`, `bank_account.create`, `bank_account.update`, `bank_movement.create`, `bank_movement.void` | deliberate: BR-APR-005; `bank.read` renamed from `bank.view`; `bank.approve` and `bank.reconcile` wait for the reconciliation; a movement needs no approval (BR-TRE-004) |
| No deposit, bank note, interest, fee or transfer between own accounts anywhere (scout 2026-11-22); `LEDGER_DOCS` has `IN` Ingresos and `EG` Egresos (L2778, L2779); V41 has `613010102` Comisiones Bancarias and `613010201` Intereses Ganados, which `MAP41` does not name | UC-TRE-005..008 | deliberate: designed, not ported (plan, item 8): four kinds posted at once as `IN`, `EG` and a new `TB`; the other account picked by the user within BR-TRE-005, no new system role |
| The till's declared deposit, "sin asiento bancario automático" (`deposit38` L10993) | UC-POS-004 | designed with 7d (BR-POS-002): it posts `IN` at once from the session, not as a bank movement; from 7d a bank movement may not post against the cash account (BR-TRE-005 as revised by the user, 2026-11-26): cash reaches a bank only through a session's deposit |
| Menu entries "Caja y Bancos" (a POS till session) and "Conciliación Bancaria" under "Tesorería y Bancos" | UC-TRE-001, UC-TRE-002 | deliberate: the new screen "Cuentas bancarias" under "Tesorería y Bancos"; "Caja y Bancos" is the till (UC-POS) and the reconciliation is deferred |

---

## Use Cases by Actor

### Finance manager Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-TRE-003 | Create a bank account | `POST /api/v1/bank-accounts` | `bank_account.create` | BR-TRE-002, BR-TRE-007, BR-APR-005 |
| UC-TRE-004 | Change a bank account | `PATCH /api/v1/bank-accounts/{id}` | `bank_account.update` | BR-TRE-002, BR-TRE-003, BR-TRE-007, BR-TRE-008, BR-APR-005 |
| UC-TRE-008 | Void a bank movement | `POST /api/v1/bank-movements/{id}/void` | `bank_movement.void` | BR-TRE-006, BR-JRN-004, BR-JRN-005, BR-JRN-014, BR-APR-005, BR-APR-007 |

### Treasurer Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-TRE-007 | Record a bank movement | `POST /api/v1/bank-movements` | `bank_movement.create` | BR-TRE-002, BR-TRE-004, BR-TRE-005, BR-TRE-006, BR-JRN-001, BR-JRN-003, BR-JRN-004, BR-JRN-011, BR-JRN-013, BR-JRN-014, BR-PER-004, BR-NUM-001, BR-APR-005 |

### Reader Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-TRE-001 | List bank accounts | `GET /api/v1/bank-accounts` | `bank.read` | BR-TRE-003, BR-APR-005 |
| UC-TRE-002 | See a bank account | `GET /api/v1/bank-accounts/{id}` | `bank.read` | BR-APR-005 |
| UC-TRE-005 | List bank movements | `GET /api/v1/bank-movements` | `bank.read` | BR-TRE-004, BR-TRE-006, BR-APR-005 |
| UC-TRE-006 | See a bank movement | `GET /api/v1/bank-movements/{id}` | `bank.read` | BR-TRE-006, BR-APR-005 |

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
| `hasMovements` | Boolean: once true, the ledger account never changes (BR-TRE-002) |

### UC-TRE-001: List bank accounts

**Goal:** The user finds a bank account of the company.

**Description:** Returns the company's bank accounts by name by default, with a search and a state filter. An inactive account is listed like any other, with its state (BR-TRE-003). The screen "Cuentas bancarias" shows the table; a row opens the account's page. For a user with `report.read` the table also shows each account's balance, read by the web from the trial balance at level 6 for the current year (UC-FIN-001), as the chart does (review P1); this endpoint carries no balance.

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

**Description:** Returns the bank account with its ledger account. The page shows the data, "Editar" for a user with `bank_account.update`, its balance and a link "Ver libro mayor" to the general ledger of its ledger account (UC-FIN-001, UC-FIN-003; for a user with `report.read`: the web decides to show them, the report checks the permission itself), the bank movements recorded on it (UC-TRE-005 filtered by the account) and "Registrar movimiento" for a user with `bank_movement.create` (UC-TRE-007). **6c-2 (built 2026-11-23):** the supplier payments posted from it lower its balance and show in its general ledger (they are not bank movements, BR-TRE-004); for a user with `payment.read` the page has "Ver pagos a proveedores" to the supplier payments filtered by the account (UC-PAY-006 with `bankAccountId`); `hasMovements` is also set by its first posted payment (BR-TRE-008). Tested under UC-PAY-009 (TC-PAY-009-02, TC-PAY-009-06).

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

**Rules:** BR-TRE-002, BR-TRE-007, BR-APR-005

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

**E3: Ledger account cannot be used** (at Step 3) `VALIDATION_FAILED` (BR-TRE-002, BR-TRE-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An id that is not an account of the company: `REFERENCE_NOT_FOUND`; a grouping account, one that is not an asset account (not family 1), one named by a system role other than `BANK`, or one in the group of the receivables, suppliers or inventory account (BR-TRE-007): `REFERENCE_NOT_ALLOWED`; an inactive account: `REFERENCE_INACTIVE`; an account another bank account already names: `NOT_UNIQUE` on `ledgerAccountId`. All on `ledgerAccountId` |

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
| TC-TRE-003-06 | A controlled ledger account | The chart with the system roles of the demo (cash `111010101`, bank `111020101`, receivables `112010102`, inventory `113010201`, IVA credit `112020101`) | Ledger account `111010101`; `112010102`; `112010103` (beside receivables); `112020101` (IVA credit); then `111020101` (the bank role) and, as the owner, an insert on `113010201` | `400 VALIDATION_FAILED` with `REFERENCE_NOT_ALLOWED` on `ledgerAccountId` for the first four; `201` for the bank role's account; the database refuses the insert | Nothing written by the refusals | api |

### UC-TRE-004: Change a bank account

**Goal:** The finance manager corrects a bank account or takes it out of use.

**Description:** Changes any of the name, bank, type, number, ledger account and the active flag. The currency is not changeable (quetzales only, BR-TRE-002) and is refused as an unknown field. A bank account is never deleted: it is deactivated (BR-TRE-003) and stays in the list. The same rules as at creation apply to a ledger account that is changed. The movements already posted to the old ledger account stay there: the link is only the pointer to read them.

| Field | Value |
|---|---|
| Primary Actor | Finance manager |
| Trigger | "Editar" on the account's page, changes, "Guardar"; or "Desactivar" / "Activar" |

**Preconditions:** Permissions `bank.read` and `bank_account.update`.

**Postconditions (Success):** The bank account changed, `version` one higher; an `audit_event` `bank_account.update` with the name and the changed fields before and after.

**Rules:** BR-TRE-002, BR-TRE-003, BR-TRE-007, BR-TRE-008, BR-APR-005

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
| 1 | System | As UC-TRE-003 E2 to E4 for the fields that can change; `currency` gives `UNKNOWN_FIELD`; a field that is `null` gives `REQUIRED`; keeping the same ledger account is not a clash with itself; an inactive account's new ledger account may be shared with another inactive account without movements, never with one that has movements (`NOT_UNIQUE`) |

**E4: Not found** (at Step 3) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `404` for an unknown id, another tenant's, or not a UUID |

**E5: Missing `If-Match`** (at Step 3) [api] `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `428` |

**E6: A bank account with movements keeps its ledger account** (at Step 4) [api] `TRE_BANK_ACCOUNT_HAS_MOVEMENTS` (BR-TRE-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `ledgerAccountId` other than the stored one on a bank account with `hasMovements`: answers `409`; nothing changes; the database guard refuses it too. **6c-2 (built):** a posted supplier payment sets `hasMovements` too (BR-TRE-008); a bank account with only pending payments can still change its ledger account or be deactivated, and those payments' approval is then refused (UC-PAY-009 E6, E7); tested under UC-PAY-009 (TC-PAY-009-06). **7b-1** (designed with UC-SAL, built with it): a cash sale received on the bank account sets `hasMovements` as well (BR-TRE-008 as revised; UC-SAL-003 A6, tested by TC-SAL-003-05). **7b-2** (designed with UC-SAL, 2026-11-25): so does a customer's receipt into it (UC-SAL-009 A3, tested by TC-SAL-009-03). **7d** (designed with UC-POS, 2026-11-26): so does a cash session's deposit into it (UC-POS-004 step 5, tested by TC-POS-004-02); the web's E6 text names the deposits too |
| 2 | Web | The dialog shows the ledger account read-only on such an account |

#### Alternative Flows

**A1: Nothing changes** (at Step 4) [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The body is `{}` or repeats the stored values. Answers `200` with the bank account as it is: same `version`, no `audit_event`. The `If-Match` check still applies |

**A2: Deactivate or reactivate** (at Step 1) (BR-TRE-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | "Desactivar" or "Activar" sends `{ "active": false }` or `{ "active": true }`; an inactive account stays in the list with its state; closing it frees its number for another account and, when it has no movements, its ledger account too (BR-TRE-002); reactivating it is refused with `NOT_UNIQUE` while another active account holds either |

#### API Endpoint

`PATCH /api/v1/bank-accounts/{id}`: synchronous, JSON merge patch. **`If-Match` required.** `Idempotency-Key` not used (guarded by the version). Body: any of `name`, `bankName`, `accountType`, `accountNumber`, `ledgerAccountId`, `active`.

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "1"`

```json
{ "name": "BAC Monetaria operaciones", "active": true }
```

**Sample Response** `200`, `ETag: "2"`: the bank account with the new name.

**Error codes:** `TRE_BANK_ACCOUNT_HAS_MOVEMENTS` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-004-01 | Change on screen | A bank account the spec creates in the second demo company as its administrator (deactivated in `finally`) | "Editar", change the name, "Guardar" | The notice; the page shows the new name | The list shows it | e2e |
| TC-TRE-004-02 | Change and audit | A bank account | `{ "name": "…", "accountNumber": "…" }` | `200`, `version` +1 | One `audit_event` `bank_account.update` with before and after of the changed fields; `{}` and the stored values again give `200` at the same `version` and no event | api |
| TC-TRE-004-03 | Stale and missing `If-Match` | A bank account at version 2 | `If-Match: "1"`; no header | `412 VERSION_CONFLICT` with `params.current` 2; `428 VERSION_REQUIRED` | Account unchanged; no audit event | api |
| TC-TRE-004-04 | Deactivate | An active bank account | `{ "active": false }` | `200`, inactive | Still listed and returned by id; a new account may take its ledger account, and then reactivating it is refused with `NOT_UNIQUE` on both fields; there is no endpoint that deletes it; not found for another tenant's id (`404`), no permission `403` with `bank_account.update` | api |
| TC-TRE-004-06 | A bank account with movements | A bank account with a recorded deposit, then deactivated | Change its `ledgerAccountId`; a new bank account on its ledger account; an inactive bank account without movements changed to its ledger account | `409 TRE_BANK_ACCOUNT_HAS_MOVEMENTS`; `400 VALIDATION_FAILED` with `NOT_UNIQUE` on `ledgerAccountId` (both) | Its other fields still change; as the owner role, the database refuses the change of ledger account | api |
| TC-TRE-004-05 | Validation | Two bank accounts; a grouping account | `currency`; `"accountNumber": null`; the other account's number at the same bank; the other account's ledger account; the grouping account | `400 VALIDATION_FAILED` for each | `UNKNOWN_FIELD`, `REQUIRED`, `NOT_UNIQUE` on `accountNumber`, `NOT_UNIQUE` on `ledgerAccountId`, `REFERENCE_NOT_ALLOWED`; the account unchanged | api |

**The bank movement's shape** (`BankMovementResponse`), in every answer of UC-TRE-005 to UC-TRE-008:

| Field | Holds |
|---|---|
| `id`, `version`, `createdAt`, `createdBy`, `updatedAt`, `updatedBy` | As in `API_CONVENTIONS.md`, section 3 |
| `kind` | `DEPOSITO`, `NOTA_CREDITO_BANCARIA`, `NOTA_DEBITO_BANCARIA` or `TRANSFERENCIA` |
| `bankAccount` | `{ id, name, bankName, active }` of the bank account the movement is recorded on (for a transfer, the one the money leaves) |
| `destinationBankAccount` | The same for the account a transfer pays into; `null` for the other kinds |
| `counterpartAccount` | `{ id, code, name }` of the other side of a deposit or a bank note; `null` for a transfer |
| `date` | ISO date: the day of the movement at the bank and of its entry |
| `amount` | Cents, above zero |
| `bankReference` | The bank's slip, note or transfer number |
| `concept` | Text, the entry's concept |
| `branch`, `costCenter`, `businessLine`, `project` | `{ id, code, name, active }` of each dimension value the movement carries, or `null` |
| `status` | `REGISTRADO` or `ANULADO` |
| `entry` | `{ id, number, status }` of its journal entry |
| `reversal` | `{ id, number }` of the entry's reversal once voided, else `null` |
| `voidReason`, `voidedAt`, `voidedBy`, `voidedByName` | Set once voided, else `null`; the name read through the audit module's directory of people |

### UC-TRE-005: List bank movements

**Goal:** The user finds the movements recorded on the company's bank accounts.

**Description:** Returns the bank movements, newest first, in pages, with filters by bank account, dates, kind and state. A transfer is listed under both of its bank accounts when the list is filtered by one. A voided movement is listed with its state. The screen "Movimientos bancarios" (Tesorería y Bancos) shows the table; a bank account's page shows the same list filtered by it (UC-TRE-002).

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens Tesorería y Bancos, Movimientos bancarios, or a bank account's page; changes a filter |

**Preconditions:** Permission `bank.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-TRE-004, BR-TRE-006, BR-APR-005

**Prototype:** none: the prototype has no bank movement (see "Prototype parity").

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Movimientos bancarios" |
| 2 | Web | Sends `GET /api/v1/bank-movements` |
| 3 | System | Validates the parameters; reads the tenant's movements under RLS with the filters, ordered, one page plus one row, each with its bank accounts, its other account and its entry's number |
| 4 | System | Answers `200` with the page |
| 5 | Web | Shows the table (Fecha, Cuenta bancaria, Tipo, Referencia, Concepto, Entrada, Salida, Estado, Partida); the amount goes under "Entrada" or "Salida" as the movement brings money into or takes it out of the account shown (a transfer is "Salida" on its sending account and "Entrada" on its receiving one); a row opens the movement's page (UC-TRE-006) |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `bank.read` |
| 2 | Web | The menu entry is hidden for a user without it |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown parameter, a malformed `bankAccountId`, a date that does not parse, `from` after `to`, a `kind` or `status` outside its set: `400 QUERY_PARAM_INVALID` with `params.param`. A sort field outside the whitelist: `400 SORT_FIELD_INVALID`. A `size` above 200: `400 PAGE_SIZE_INVALID`. A `page` whose rows lie past the first 10 000: `400 QUERY_PARAM_INVALID` (a narrower range finds them) |

#### Alternative Flows

**A1: Filters** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends any of `bankAccountId`, `from`, `to`, `kind`, `status`; they are kept in the URL |
| 2 | System | `bankAccountId` keeps the movements recorded on that account and the transfers paid into it; `from` and `to` bound the date, both ends included; `kind` and `status` are repeatable |

#### API Endpoint

`GET /api/v1/bank-movements`: synchronous. **Offset pagination** (`page`, `size`; default 50, at most 200). Filter whitelist: `bankAccountId` (UUID), `from` and `to` (dates; no default: all dates), `kind` (repeatable), `status` (repeatable). Sortable fields: `date`, `amount`; default `-date` (date descending, then `id` descending, so the latest recorded comes first inside a day). `date` is served by `bank_movement_date_idx (tenant_id, movement_date, id)`, the account filter by `bank_movement_account_idx (tenant_id, bank_account_id, movement_date, id)` and `bank_movement_destination_idx (tenant_id, destination_bank_account_id, movement_date, id) WHERE destination_bank_account_id IS NOT NULL` (one `OR` of the two, a bitmap of both); `amount` by `bank_movement_amount_idx (tenant_id, amount, id)`.

**Counts:** none (`hasNext`): the list grows with the company and its filters are free, so no total is kept (`backend/CLAUDE.md`, "Counts").

**Sample Response** `200`, shortened to one item

```json
{ "items": [ { "id": "0193d0b1-2c00-7a10-8c01-000000000m01", "kind": "DEPOSITO",
               "bankAccount": { "id": "…", "name": "BI Monetaria principal", "bankName": "Banco Industrial", "active": true },
               "destinationBankAccount": null,
               "counterpartAccount": { "id": "…", "code": "111010101", "name": "Caja General" },
               "date": "2026-11-12", "amount": 500000, "bankReference": "BOL-778812", "concept": "Depósito de efectivo",
               "branch": null, "costCenter": null, "businessLine": null, "project": null, "status": "REGISTRADO",
               "entry": { "id": "…", "number": "IN-2026-000001", "status": "POSTED" }, "reversal": null,
               "voidReason": null, "voidedAt": null, "voidedBy": null, "version": 1 } ],
  "page": { "size": 50, "hasNext": false } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-005-01 | List on screen | A deposit the spec records on the first demo bank account (voided in `finally`) | Open "Movimientos bancarios", filter by the bank account | The deposit's row under "Entrada" with its entry's number | The filter is in the URL; a row opens the movement's page | e2e |
| TC-TRE-005-02 | Default order, tie and pages | Five movements on two dates, two on one date | none; `size=2` and `page=2`, `page=3` | Date descending, then id descending | No movement repeated or skipped across pages; `hasNext` true, true, false | api |
| TC-TRE-005-03 | Filters | A deposit and a debit note on account A, a transfer from A to B, a voided deposit on B | `bankAccountId=B`; `kind=TRANSFERENCIA`; `status=ANULADO`; `from` and `to` around one date; `sort=amount` and `sort=-amount` | B's list holds the transfer and the voided deposit; the other filters keep their matches | Two filters narrow together; `amount` ascending and descending with the id as tie break | api |
| TC-TRE-005-04 | Invalid parameters | none | `bankAccountId=abc`; `from=2026-13-01`; `from` after `to`; `kind=RETIRO`; `status=OTHER`; `sort=concept`; `size=201`; `foo=1` | `400` each | `QUERY_PARAM_INVALID` with `params.param`; `SORT_FIELD_INVALID` with `allowed` `["date","amount"]`; `PAGE_SIZE_INVALID` | api |
| TC-TRE-005-05 | Tenant isolation | Movements in tenants A and B | `GET` as a user of B, also with `bankAccountId` of A's account | Only B's; nothing for A's account | No id of A appears | api |
| TC-TRE-005-06 | No permission | A user without `bank.read` | `GET` | `403 AUTH_FORBIDDEN` | `params.permission` is `bank.read` | api |

### UC-TRE-006: See a bank movement

**Goal:** The user reads a bank movement and goes to its entry.

**Description:** Returns the movement with its accounts, its entry and, once voided, its reversal and reason. The page shows the data, a link to the entry (for a user with `journal.read`), and "Anular movimiento" for a user with `bank_movement.void` while it is `REGISTRADO` (UC-TRE-008), disabled for its recorder with "Usted registró este movimiento: debe anularlo otra persona." (BR-APR-007, UC-TRE-008 E8).

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens a movement from a list, or follows the link of its entry (UC-JRN-003) |

**Preconditions:** Permission `bank.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-TRE-006, BR-APR-005

**Prototype:** none (see "Prototype parity").

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens a movement |
| 2 | Web | Sends `GET /api/v1/bank-movements/{id}` |
| 3 | System | Reads the movement under RLS with its bank accounts, its other account, its dimension values and its entry |
| 4 | System | Answers `200` with the movement's shape and `ETag` |
| 5 | Web | Shows kind, date, bank account (and the receiving one for a transfer), amount, the bank's reference, concept, the other account, the dimensions it carries, the state, the entry's number as a link, and for a voided movement its reason, who voided it and when, and the reversal's number |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `bank.read`, whether or not the id exists |

**E2: Not found** (at Step 3) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The id does not exist, belongs to another tenant, or is not a UUID. Answers `404` |
| 2 | Web | Shows the not-found state with a link to the list |

#### Alternative Flows

none.

#### API Endpoint

`GET /api/v1/bank-movements/{id}`: synchronous. Answers the movement's shape. `ETag` is the version.

**Sample Response** `200`, `ETag: "1"`: the item of UC-TRE-005's sample.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-006-01 | Page on screen | A transfer the spec records as the finance manager between the two demo bank accounts (voided in `finally` by the administrator: its recorder cannot void it, BR-APR-007) | Open it from the list | Kind, both bank accounts, amount, reference, the entry's number `TB-…` as a link | The link opens the entry (UC-JRN-003) | e2e |
| TC-TRE-006-02 | Body, not found and tenant isolation | A deposit of tenant A carrying a branch | `GET` it (`200`, `ETag`); as a user of B; a random id; `abc` | `200` with the whole shape; `404 RESOURCE_NOT_FOUND` each time | `entry` has `id`, `number`, `status`; `branch` has code and name; `reversal` null; no permission gives `403` with `bank.read` | api |

### UC-TRE-007: Record a bank movement

**Goal:** The treasurer records what the bank did on an account of the company, and it is in the books at once.

**Description:** Records a deposit, a bank credit note, a bank debit note or a transfer between two of the company's bank accounts (BR-TRE-004), and posts its journal entry in the same transaction through `ledger.api.Postings` (BR-TRE-006, ADR-0016). A deposit or a credit note posts `IN` (debit the bank account's ledger account, credit the other account); a debit note posts `EG` (debit the other account, credit the bank account); a transfer posts `TB` (debit the receiving bank account, credit the sending one). Line 1 of the entry is always the bank account the movement is recorded on, line 2 the other side. The other account of a deposit or a note is any active posting account except a bank account's, those the system roles name (cash aside) and those beside a receivables, suppliers or inventory account (BR-TRE-005). The movement's dimension values go on both lines; each line must carry the values its account requires (BR-JRN-013). The movement has no number of its own: the entry's number and the bank's reference identify it. It needs no approval.

| Field | Value |
|---|---|
| Primary Actor | Treasurer |
| Trigger | "Registrar movimiento" on the list or on a bank account's page, fills the dialog, "Registrar" |

**Preconditions:** Permissions `bank.read` and `bank_movement.create`; for the pickers, `account.read` (the other account) and `dimension.read` (the dimension values). An open accounting period for the date.

**Postconditions (Success):** A movement `REGISTRADO`; its journal entry `POSTED` with origin `TREASURY`, the document `BANK_MOVEMENT` and purpose `MAIN`, the next number of its type and year, `reference` the bank's reference; the bank account (both, for a transfer) marked as having movements (BR-TRE-002); an `audit_event` `bank_movement.create` and the ledger's `journal_entry.post`.

**Rules:** BR-TRE-002, BR-TRE-004, BR-TRE-005, BR-TRE-006, BR-JRN-001, BR-JRN-003, BR-JRN-004, BR-JRN-011, BR-JRN-013, BR-JRN-014, BR-PER-004, BR-NUM-001, BR-APR-005

**Prototype:** none: no screen or function records a bank movement (see "Prototype parity"). The nearest are the supplier payment (`bba18PostPayment` L5837: date, amount, bank, method, reference required, "El período del pago no está abierto.", entry `EG`) and the customer receipt (L1049, entry `IN`), whose shape this follows.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Registrar movimiento": bank account (the page's, when opened from a bank account), kind (Depósito by default), date (today), amount, the bank's reference, concept, and either the other account or, for a transfer, the receiving bank account; then sucursal, centro de costo, línea de negocio and proyecto, prefilled from the other account's defaults (BR-DIM-002); fills it and clicks "Registrar" |
| 2 | Web | Sends `POST /api/v1/bank-movements` with the body and an `Idempotency-Key` |
| 3 | System | Validates the body (types, limits, codes; the fields of the kind; unknown fields refused) |
| 4 | System | In one transaction: reads the bank account (and the receiving one), locked shared in id order, and checks each is the company's and active, and that a transfer's two differ (BR-TRE-004); reads the other account locked shared and checks it (BR-TRE-005); checks the dimension values are the company's |
| 5 | System | Posts the entry through `Postings.post` (UC-JRN-001's checks and SQL: the accounts posting and active, the dimensions each line requires and their state, the period of the date open under a shared lock, the next number of `IN`, `EG` or `TB` for the year); inserts the movement `REGISTRADO` with its entry (a trigger marks its bank accounts as having movements); inserts the `audit_event` `bank_movement.create` (kind, bank account, amount, the bank's reference, the entry's number) |
| 6 | System | Answers `201` with the movement, `Location` and `ETag` |
| 7 | Web | Closes the dialog, shows "Se registró el movimiento <número de partida>." and opens the movement's page |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `bank_movement.create` |
| 2 | Web | A user without it sees no "Registrar movimiento" |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-TRE-004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Every field error in one answer: `REQUIRED` (`kind`, `bankAccountId`, `date`, `amount`, `bankReference`, `concept`; `counterpartAccountId` for a deposit or a note; `destinationBankAccountId` for a transfer), `INVALID_FORMAT` (a date, a UUID, an amount that is not an integer), `OUT_OF_RANGE` (`amount` below 1 or above 1 000 000 000 000, with `min` and `max`), `TOO_LONG` (`bankReference` over 30, `concept` over 200), `NOT_ALLOWED_VALUE` (`kind` outside the four), `UNKNOWN_FIELD` (`counterpartAccountId` on a transfer, `destinationBankAccountId` on the other kinds, `status`, `id` or an unknown field) |

**E3: Bank account cannot be used** (at Step 4) `VALIDATION_FAILED` (BR-TRE-004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | On `bankAccountId` or `destinationBankAccountId`: `REFERENCE_NOT_FOUND` for an id that is not a bank account of the company, `REFERENCE_INACTIVE` for an inactive one; a transfer to the same account: `NOT_ALLOWED_VALUE` on `destinationBankAccountId` |

**E4: The other account cannot be used** (at Step 4) `VALIDATION_FAILED` (BR-TRE-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | On `counterpartAccountId`: `REFERENCE_NOT_FOUND` for an id that is not an account of the company; `REFERENCE_NOT_ALLOWED` for a grouping account, the ledger account of any bank account of the company (active or not), an account a system role other than `CASH` names (**7d**, designed 2026-11-26, the user's decision: any system role, the cash account included, so cash reaches a bank only through a cash session's deposit, UC-POS-004; BR-TRE-005 as revised; tested under UC-POS-004, TC-POS-004-11), or an account in the group (same parent) of the account the role `RECEIVABLES`, `SUPPLIERS` or `INVENTORY` names; `REFERENCE_INACTIVE` for an inactive account. A dimension id that is not a value of its kind in the company: `REFERENCE_NOT_FOUND` on `branchId`, `costCenterId`, `businessLineId` or `projectId` |
| 2 | Web | The picker offers active posting accounts and leaves out the bank accounts' and the system roles' (cash aside); a refusal reads "Esta cuenta no se puede usar en un movimiento bancario" |

**E5: The posting is refused** (at Step 5) `JRN_PERIOD_MISSING`, `JRN_PERIOD_CLOSED`, `JRN_ACCOUNT_INACTIVE`, `JRN_LINE_DIMENSION_REQUIRED`, `JRN_LINE_DIMENSION_INACTIVE` (BR-PER-004, BR-JRN-004, BR-JRN-011, BR-JRN-013)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The ledger's answer, unchanged: no period for the date (`409`), the period closed (`409`, `year` and `month`), the bank account's ledger account inactive (`422`, its code), a line without a value its account requires or with an inactive value (`422`, `line` 1 for the bank account and 2 for the other side). Nothing is saved and no number is taken |
| 2 | Web | Shows the ledger's message for the code in the dialog and keeps the values |

**E6: Missing, replayed or reused key** (at Step 2) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-TRE-003 E5: the same key with the same body answers the stored `201` again, with no second movement and no second entry |

**E7: Waited too long for a lock** (at Step 5) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-JRN-001 E16 (a close of the period holds it): `503` with `Retry-After`; nothing is saved |

#### Alternative Flows

**A1: A transfer between own accounts** (at Step 1) (BR-TRE-004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Chooses "Transferencia entre cuentas propias": the other account gives way to "Cuenta destino", the other active bank accounts of the company |
| 2 | System | Posts `TB`: line 1 credits the sending bank account's ledger account, line 2 debits the receiving one's; both bank accounts are marked as having movements |

**A2: A debit note** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Chooses "Nota de débito bancaria" (a fee, a charge) and picks the expense account |
| 2 | System | Posts `EG`: line 1 credits the bank account, line 2 debits the other account. A fee's IVA is not split: the whole amount goes to the account picked (the accountant's question on bank fees' IVA is open) |

#### API Endpoint

`POST /api/v1/bank-movements`: synchronous. **`Idempotency-Key` required** (it posts an entry: a retry must not post twice). Body: `kind`, `bankAccountId`, `date`, `amount` (cents), `bankReference` (1 to 30, trimmed), `concept` (1 to 200, trimmed), `counterpartAccountId` (deposit and notes) or `destinationBankAccountId` (transfer), and optionally `branchId`, `costCenterId`, `businessLineId`, `projectId`.

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "kind": "NOTA_DEBITO_BANCARIA", "bankAccountId": "0193c1a0-2b00-7a10-8c01-000000000k01", "date": "2026-11-30",
  "amount": 4500, "bankReference": "ND-30112026", "concept": "Comisión por manejo de cuenta",
  "counterpartAccountId": "0193a5c2-8a00-7b10-9c01-0000000006c2", "costCenterId": "0193c1a0-1b00-7a10-8c01-000000000c01" }
```

**Sample Response** `201`, `Location: /api/v1/bank-movements/{id}`, `ETag: "1"`: the movement's shape with `status` `REGISTRADO` and `entry` `{ "number": "EG-2026-000001", "status": "POSTED" }`.

**Error codes:** `VALIDATION_FAILED` (400), `JRN_PERIOD_MISSING` (409), `JRN_PERIOD_CLOSED` (409), `JRN_ACCOUNT_INACTIVE` (422), `JRN_LINE_DIMENSION_REQUIRED` (422), `JRN_LINE_DIMENSION_INACTIVE` (422), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

**7d** (designed): from the build of 7d the cash account is refused as the other side (E4), so TC-TRE-007-01 and TC-TRE-007-02 deposit against another account ("Depósitos en tránsito"), and TC-TRE-007-06 expects `REFERENCE_NOT_ALLOWED` for the cash account too; the new case is UC-POS-004's (TC-POS-004-11).

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-007-01 | Record on screen | The treasurer of the first demo company; an open period | "Registrar movimiento", a deposit of Q5,000.00 against cash with a reference, "Registrar" | The notice with the entry's number; the movement's page | The movement shows on the bank account's page; in `finally` it is voided as the finance manager | e2e |
| TC-TRE-007-02 | A deposit posts its entry | An active bank account on `111020101`; the cash account | The sample, as a deposit of 500000 against cash | `201`, `Location`, `ETag: "1"` | `REGISTRADO`; the entry `IN-<year>-…` is `POSTED`, origin `TREASURY`, `reference` the bank's reference, `document` the movement; line 1 debits `111020101` 500000, line 2 credits cash; the bank account's `hasMovements` true; one `bank_movement.create` and one `journal_entry.post` | api |
| TC-TRE-007-03 | Each kind's sides and type | Two active bank accounts; an income and an expense account | A credit note; a debit note; a transfer | `201` each | `IN` debit bank / credit income; `EG` debit expense / credit bank; `TB` debit the receiving ledger account / credit the sending one, line 1 the sending; both accounts of the transfer marked | api |
| TC-TRE-007-04 | Validation | none | Each missing field; `amount` 0 and 1 000 000 000 001; `kind` `RETIRO`; a 31-character reference; `counterpartAccountId` on a transfer; `destinationBankAccountId` on a deposit; `"status": "ANULADO"` | `400 VALIDATION_FAILED` each | The field codes of E2 on their fields; every error in one answer; nothing saved | api |
| TC-TRE-007-05 | Bank accounts that cannot be used | An inactive bank account; another tenant's | Record on each; a transfer to the same account | `400 VALIDATION_FAILED` | `REFERENCE_INACTIVE`, `REFERENCE_NOT_FOUND`, `NOT_ALLOWED_VALUE` on `destinationBankAccountId`; nothing saved | api |
| TC-TRE-007-06 | The other account (BR-TRE-005) | The accounts the system roles name; a bank account's ledger account (an inactive bank account's too); a grouping account; another receivables and another suppliers account beside the role's; an inactive account; the cash account; deposits in transit | A deposit against each | `400 VALIDATION_FAILED` with `REFERENCE_NOT_ALLOWED` for the roles (receivables, suppliers, inventory, IVA, sales), the bank ledger accounts, the grouping account and the two siblings, `REFERENCE_INACTIVE` for the inactive one; `201` for cash and for deposits in transit | Nothing saved for the refusals; an unknown dimension id gives `REFERENCE_NOT_FOUND` on its field | api |
| TC-TRE-007-07 | The ledger refuses | A closed period; a month with no period; an expense account that requires a cost centre; an inactive cost centre | A movement on each | `409 JRN_PERIOD_CLOSED`, `409 JRN_PERIOD_MISSING`, `422 JRN_LINE_DIMENSION_REQUIRED` with `line` 2, `422 JRN_LINE_DIMENSION_INACTIVE` | No movement, no entry, no number taken (the next movement takes the number the refused one would have) | api |
| TC-TRE-007-08 | Idempotent replay | none | The same key and body twice; the same key with another body | The stored `201` twice; then `422 IDEMPOTENCY_KEY_REUSED` | One movement and one entry | api |
| TC-TRE-007-09 | Tenant isolation and no permission | Tenants A and B | As B, a movement on A's bank account and against A's account; as a user with `bank.read` only | `400` with `REFERENCE_NOT_FOUND` on both fields; `403 AUTH_FORBIDDEN` with `bank_movement.create` | Nothing saved in A | api |
| TC-TRE-007-10 | The database keeps the movement and its entry together | A recorded deposit | As the owner role: a movement whose entry does not exist or names another document; a movement `ANULADO` whose entry is `POSTED`; a change of the amount, the kind or the bank account; a delete; the movement's entry voided alone by SQL, with a proper reversal; an entry inserted with the document of a movement that does not exist, or of a voided movement whose entry it is not | The database refuses each at commit or at once | The deferred checks (the movement's and the journal's side) and the guard name the failure; the entry stays `POSTED`; no delete grant for the application role | api |

### UC-TRE-008: Void a bank movement

**Goal:** A person other than the one who usually records movements cancels one recorded by mistake, without erasing it.

**Description:** Voids the movement and reverses its entry in the same transaction, through `ledger.api.Postings.voidFor` (BR-TRE-006, BR-JRN-014): the reversal is dated like the entry, so a closed period refuses the void (the period is reopened first, UC-PER-004). The movement stays listed as `ANULADO` with its reason; its bank accounts keep their mark of having movements.

| Field | Value |
|---|---|
| Primary Actor | Finance manager |
| Trigger | "Anular movimiento" on the movement's page, writes the reason and confirms |

**Preconditions:** Permissions `bank.read` and `bank_movement.void`. The user did not record the movement (BR-APR-007). The movement is `REGISTRADO`. The period of its date is open.

**Postconditions (Success):** The movement `ANULADO` with `void_reason`, `voided_at`, `voided_by`, its `version` one higher; its entry `VOIDED` with a reversal `AJ` (UC-JRN-004's postconditions); an `audit_event` `bank_movement.void` and the ledger's `journal_entry.void` and `journal_entry.post`.

**Rules:** BR-TRE-006, BR-JRN-004, BR-JRN-005, BR-JRN-014, BR-APR-005, BR-APR-007

**Prototype:** none (see "Prototype parity"). The sale's void (`anularVenta` L1018) is the prototype's one document that reverses its entries.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Anular movimiento"; the dialog names the movement and its entry, says the entry will be reversed and the movement stays visible as annulled, and asks for the reason. The user writes it and confirms |
| 2 | Web | Sends `POST /api/v1/bank-movements/{id}/void` with `{ "reason": "..." }` and `If-Match: "<version>"` |
| 3 | System | Validates the body (`reason` 1 to 200 after trimming) |
| 4 | System | In one transaction, locking in this order: the movement (`FOR UPDATE`, where the id matches; the user is not its recorder (E8), then `REGISTRADO` and the version checked); then `Postings.voidFor(BANK_MOVEMENT, id, reason)`, which locks the entry's period shared and checks it is open, takes the next `AJ` number, locks the entry and reverses it as UC-JRN-004 step 5; then updates the movement to `ANULADO` with the reason, who and when, raising its version; inserts the `audit_event` `bank_movement.void` (the reason and the reversal's number). A close of the period waits on the shared lock, as for a void from the journal |
| 5 | System | Answers `200` with the movement and the new `ETag` |
| 6 | Web | Shows "Se anuló el movimiento." and the page in its new state |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `bank_movement.void` |
| 2 | Web | A user without it sees no "Anular movimiento" |

**E2: Not found** (at Step 4) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `404` for an unknown id, another tenant's, or not a UUID |

**E3: Already voided** (at Step 4) `TRE_MOVEMENT_STATUS_INVALID` (BR-TRE-006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The movement is `ANULADO`, also when two voids run at once and the other got there first. Answers `409` with `params.status`; nothing changes |

**E4: Period closed** (at Step 4) `JRN_PERIOD_CLOSED` (BR-JRN-004, BR-JRN-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The period of the movement's date is closed. Answers `409` with `year` and `month`; nothing changes and no number is taken |
| 2 | Web | Says the period is closed and, for a user with `period.reopen`, points to the periods screen |

**E5: No reason** (at Step 3) [api] `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A missing, `null` or blank `reason`: `REQUIRED`; over 200: `TOO_LONG`; any other field: `UNKNOWN_FIELD`. Answers `400` |
| 2 | Web | The dialog keeps the confirm button disabled until there is a reason |

**E6: Stale version** (at Step 4) `VERSION_CONFLICT`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The version does not match and the movement is still `REGISTRADO`. Answers `412` with `params.current` |
| 2 | Web | Reloads the movement |

**E7: Missing `If-Match`** (at Step 3) [api] `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `428` |

**E8: The recorder voids it** (at Step 4) `JRN_VOID_BY_AUTHOR` (BR-APR-007), the user's decision 2026-11-25

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The user recorded the movement (`created_by`; `FIN_GER` holds both `bank_movement.create` and `bank_movement.void`), administrator included. Answers `422` with `params.document` `BANK_MOVEMENT`; nothing changes and no number is taken. The database refuses it too (`bank_movement_guard: `voided_by` equal to `created_by``) |
| 2 | Web | For its recorder, the movement's page shows "Anular movimiento" disabled with "Usted registró este movimiento: debe anularlo otra persona." (UC-TRE-006) |

#### Alternative Flows

**A1: The user cancels** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Chooses "Cancelar". Nothing is sent |

#### API Endpoint

`POST /api/v1/bank-movements/{id}/void`: synchronous. **`If-Match` required.** `Idempotency-Key` not used: the version makes a repeat harmless.

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "1"`

```json
{ "reason": "Se registró en la cuenta equivocada" }
```

**Sample Response** `200`, `ETag: "2"`: the movement with `"status": "ANULADO"`, `voidReason`, `voidedAt`, `voidedBy`, `entry.status` `VOIDED` and `reversal` `{ "number": "AJ-2026-000004" }`.

**Error codes:** `TRE_MOVEMENT_STATUS_INVALID` (409), `JRN_VOID_BY_AUTHOR` (422), `JRN_PERIOD_CLOSED` (409), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `SERVICE_UNAVAILABLE` (503), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-008-01 | Void on screen | A deposit the spec records as the treasurer; the finance manager | "Anular movimiento", a reason, confirm | The notice; the page reads "Anulado" with the reason and the reversal's number | The list shows it "Anulado"; the treasurer sees no "Anular movimiento" | e2e |
| TC-TRE-008-02 | Void and its reversal | A deposit at version 1 | `POST` with a reason, `If-Match: "1"` | `200`, `ETag: "2"` | `ANULADO`, `voidReason`, `voidedBy`; the entry `VOIDED` with a reversal `AJ` on its date whose lines mirror it; one `bank_movement.void`, one `journal_entry.void`, one `journal_entry.post`; the bank account keeps `hasMovements` | api |
| TC-TRE-008-03 | Closed period, already voided, two at once | A deposit in a closed period; a voided movement; a deposit voided by two requests at once | `POST` each | `409 JRN_PERIOD_CLOSED` (nothing changes, no number taken); `409 TRE_MOVEMENT_STATUS_INVALID` with `status` `ANULADO`; one `200` and one `409 TRE_MOVEMENT_STATUS_INVALID` or `412` | One reversal only | api |
| TC-TRE-008-04 | A void and a close at the same moment | A deposit in an open period | A void and a close of its period together | Either the void succeeded and the period closed after it, or the period closed and the void got `409 JRN_PERIOD_CLOSED` | No half-done void: the movement is `ANULADO` exactly when its entry is `VOIDED` | api |
| TC-TRE-008-05 | Body and versions | A deposit at version 1 | No reason; `"   "`; 201 characters; an extra field; `If-Match: "2"`; no header | `400` (`REQUIRED`, `REQUIRED`, `TOO_LONG`, `UNKNOWN_FIELD`); `412` with `current` 1; `428` | Movement unchanged | api |
| TC-TRE-008-06 | Tenant isolation and no permission | A deposit of tenant A | `POST` as a user of B with `bank_movement.void`; as the treasurer (`bank_movement.create` only) | `404 RESOURCE_NOT_FOUND`; `403 AUTH_FORBIDDEN` with `bank_movement.void` | Nothing changes | api |
| TC-TRE-008-07 | The recorder cannot void it (E8, BR-APR-007) | A deposit recorded by the finance manager (`bank_movement.create` and `bank_movement.void`) | The finance manager voids it; then another person with `bank_movement.void` | `422 JRN_VOID_BY_AUTHOR` with `document` `BANK_MOVEMENT`; then `200` | After the refusal the movement `REGISTRADO` at version 1, its entry `POSTED`, no `bank_movement.void` | api |
| TC-TRE-008-08 | The database refuses the recorder's void (BR-APR-007) | A recorded deposit | As the owner role, the void's `UPDATE` (`ANULADO`, reason, time, version + 1) with `voided_by` = `created_by`; the same with another user id | The first refused naming BR-APR-007; the second gets past the guard (rolled back) | `bank_movement_guard` | api |

---

## Implementation Status

Backend built 2026-11-21 (roadmap increment 5, approved by the user: "continue with recommended"): module `treasury` (`tre`), the migration `tre_bank_account`, the demo seeds `db/seeds/100_demo_bank_accounts.sql` and the permissions in the seeded profiles. The reconciliation's codes `bank.approve` and `bank.reconcile` are declared by the module (the registry asks it) and checked by no endpoint yet. Web built 2026-11-21: the area `treasury` with "Cuentas bancarias" (list, page, the create and change dialog, deactivate and activate through a confirmation), e2e specs `web/e2e/treasury.bank-accounts.spec.ts`. What the web leaves out or adds: the list's state filter is "Activas" / "Inactivas" / all (`?estado=`); "Ver libro mayor" is a button shown only with `report.read`; the ledger account picker needs `account.read` (a user without it can still change the other fields, and creating is disabled with a note); "Activar" can be refused when another active account took the ledger account or the number meanwhile (BR-TRE-002), which the page says in the field's words.

Web of increment 6a built 2026-11-22: "Movimientos bancarios" (list, page, the record dialog, the void through a confirmation with a reason), the balance and the latest ten movements on the bank account's page with a link to the list filtered by it, the "Saldo" column of the list, and the ledger account read-only in the edit dialog once `hasMovements`; e2e specs `web/e2e/treasury.bank-movements.spec.ts` (TC-TRE-005-01..008-01 and TC-JRN-003-08). What the web leaves out or adds: the kind is a select, not a radio group (the catalogue has none); the other account's picker leaves out only the bank accounts' ledger accounts (active or not), and a system role's account or one beside a receivables, suppliers or inventory account is refused by the API with "Esta cuenta no se puede usar en un movimiento bancario"; the record dialog shows the dimension pickers only with `dimension.read` and fills the empty ones from the other account's active defaults; the list puts the concept under the reference from 600 to 1600 px and leaves it to the movement's page on a phone, and both amount columns sort by `amount`; the movement page names who voided from `voidedByName`; a closed period on a void is said in the confirmation, without a link to the periods screen (as the journal's void); the balance is the trial balance's at the end of the current month (UC-FIN-001, `report.read`), "—" when it cannot be read; pages have the back button of the other record pages, no breadcrumbs (`bba-page-header` has none yet). The dimension options moved from `ledger` to `@bba/widgets` (`dimension-options.ts`), now used by both areas.

| UC | Status |
|---|---|
| UC-TRE-001 | Implemented (backend and web) |
| UC-TRE-002 | Implemented (backend and web); the payments in its balance and `hasMovements` from a posted payment built with increment 6c-2 (TC-PAY-009-02), and "Ver pagos a proveedores" (`/compras/pagos?cuenta=`, for `payment.read`) in the web 2026-11-23; the cash sales received on it (in its balance, and `hasMovements`) designed with increment 7b-1; a cash sale on a bank account sets `hasMovements`: backend built 2026-11-25 (TC-SAL-003-05); a receipt into it, in its balance and setting `hasMovements`, designed and built with increment 7b-2 (2026-11-25, backend and web) (TC-SAL-009-03) |
| UC-TRE-003 | Implemented (backend and web) |
| UC-TRE-004 | Implemented (backend and web); `hasMovements` set by a posted supplier payment, built with increment 6c-2 (BR-TRE-008, TC-PAY-009-06); E6's texts name the posted payments (web, 2026-11-23), the cash sales and, since 2026-11-25, the receipts; a cash sale sets `hasMovements` too, designed with increment 7b-1 (E6); a cash sale's `hasMovements` backend built 2026-11-25 (TC-SAL-003-05); a receipt's, designed and built with increment 7b-2 (2026-11-25, TC-SAL-009-03); a cash session's deposit's, designed with increment 7d (2026-11-26, TC-POS-004-02), backend built 2026-11-26, E6's text naming the cash deposits web 2026-11-26 |
| UC-TRE-005 | Implemented (backend and web) |
| UC-TRE-006 | Implemented (backend and web) |
| UC-TRE-007 | Implemented (backend and web); the cash account refused as the other side, designed with increment 7d (2026-11-26, the user's decision; TC-POS-004-11), backend built 2026-11-26 (`BankMovementService` and, new, the database: `bank_movement_guard` refuses any system role's account at insert, `V20261126100300__tre_movement_no_role_counterpart`); TC-TRE-007-01, -02 and -06 moved to "Depósitos en tránsito"; the web's hint of a deposit's other side no longer proposes the cash account and points to "Caja" (2026-11-26) |
| UC-TRE-008 | Implemented (backend and web); E8, whoever recorded it cannot void it (BR-APR-007, `JRN_VOID_BY_AUTHOR`, application and database), built 2026-11-25, not committed until the user's review |

## Error Codes Used

| Code | HTTP | Used by |
|---|---|---|
| `AUTH_FORBIDDEN` | 403 | UC-TRE-001..008 |
| `AUTH_UNAUTHENTICATED` | 401 | UC-TRE-001..008 |
| `CSRF_TOKEN_INVALID` | 403 | UC-TRE-003, UC-TRE-004, UC-TRE-007, UC-TRE-008 |
| `IDEMPOTENCY_IN_PROGRESS` | 409 | UC-TRE-003, UC-TRE-007 |
| `IDEMPOTENCY_KEY_REUSED` | 422 | UC-TRE-003, UC-TRE-007 |
| `JRN_ACCOUNT_INACTIVE` | 422 | UC-TRE-007 |
| `JRN_LINE_DIMENSION_INACTIVE` | 422 | UC-TRE-007 |
| `JRN_LINE_DIMENSION_REQUIRED` | 422 | UC-TRE-007 |
| `JRN_PERIOD_CLOSED` | 409 | UC-TRE-007, UC-TRE-008 |
| `JRN_PERIOD_MISSING` | 409 | UC-TRE-007 |
| `JRN_VOID_BY_AUTHOR` | 422 | UC-TRE-008 (BR-APR-007) |
| `PAGE_SIZE_INVALID` | 400 | UC-TRE-001, UC-TRE-005 |
| `QUERY_PARAM_INVALID` | 400 | UC-TRE-001, UC-TRE-005 |
| `RESOURCE_NOT_FOUND` | 404 | UC-TRE-002, UC-TRE-004, UC-TRE-006, UC-TRE-008 |
| `SERVICE_UNAVAILABLE` | 503 | UC-TRE-007, UC-TRE-008 |
| `SORT_FIELD_INVALID` | 400 | UC-TRE-001, UC-TRE-005 |
| `TRE_BANK_ACCOUNT_HAS_MOVEMENTS` | 409 | UC-TRE-004 |
| `TRE_MOVEMENT_STATUS_INVALID` | 409 | UC-TRE-008 |
| `VALIDATION_FAILED` | 400 | UC-TRE-003, UC-TRE-004, UC-TRE-007, UC-TRE-008 |
| `VERSION_CONFLICT` | 412 | UC-TRE-004, UC-TRE-008 |
| `VERSION_REQUIRED` | 428 | UC-TRE-004, UC-TRE-008 |

The field errors are the generic ones (`REQUIRED`, `INVALID_FORMAT`, `TOO_LONG`, `OUT_OF_RANGE`, `NOT_ALLOWED_VALUE`, `NOT_UNIQUE`, `REFERENCE_INACTIVE`, `REFERENCE_NOT_ALLOWED`, `REFERENCE_NOT_FOUND`, `UNKNOWN_FIELD`).

## Permissions Summary

| Permission | Use cases | Profiles |
|---|---|---|
| `bank.read` | UC-TRE-001, UC-TRE-002, UC-TRE-005, UC-TRE-006 | `ADMIN`, `TESORERIA`, `FIN_GER`, `AUDITOR` |
| `bank_account.create` | UC-TRE-003 | `ADMIN`, `FIN_GER` |
| `bank_account.update` | UC-TRE-004 | `ADMIN`, `FIN_GER` |
| `bank_movement.create` | UC-TRE-007 | `ADMIN`, `TESORERIA`, `FIN_GER` |
| `bank_movement.void` | UC-TRE-008 | `ADMIN`, `FIN_GER` |

Audit actions written by this module: `bank_account.create`, `bank_account.update` (INFO), entity type `bank_account`; `bank_movement.create`, `bank_movement.void` (INFO), entity type `bank_movement`. The ledger writes `journal_entry.post` and `journal_entry.void` for the entries (UC-JRN).
