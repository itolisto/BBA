### UC-COA-010: Look up accounts for a form's pickers

**Goal:** A form offers the accounts it needs (the ones a system role names, the ones a document already names, the ones a purpose allows) to a user who holds the lookup code and not the chart's screen.

**Description:** Designed 2026-12-21 (BR-AUTH-017; the user's decision of that day, register GEN-8). The cashier and the store supervisor held `account.read` only so the counter, the cash close and the adjustment form could load their accounts, and that code also opened the whole chart ("Plan de cuentas") and the system accounts. This use case is the narrow read those forms use instead, for everyone: it answers **active posting accounts only**, with the fields a form needs, and asks a holder of `account.lookup` without `account.read` for a **targeted** question. It replaces, in the forms, `GET /accounts` (UC-COA-002), `GET /accounts/{id}` (UC-COA-003) and `GET /system-accounts` (UC-COA-006), which keep their code `account.read` and their screens.

- **Roles.** `systemRole` (repeatable) answers the account that holds each role (BR-COA-007), each row carrying `systemRoles`. A company names one account per role and an account holds at most one role (`system_account_account_key`), so `systemRoles` has zero or one element today; the array keeps the shape of `ledger.api.AccountRef`. A role with no account, or whose account is not an active posting account, answers nothing: the page is empty for it. The lookup therefore shows a lookup-only holder which account each system role names; that is the price of a form that posts by role and previews its entries.
- **Ids.** `id` (repeatable, at most 100) answers those accounts: the ones a document names (the customer's own sales, receivables and IVA accounts, a bank account's ledger account, an item's accounts, a difference account found by role). An id that is another company's, a group account, an inactive account or unknown is absent from the answer, never a 404 (it is a filter of a list, as UC-DIM-001's `regionId`, A1).
- **Purpose.** `purpose=CONSUMPTION` answers the accounts that BR-INV-032's test allows as a consumption account of an internal-consumption adjustment (UC-INV-032): active posting, family `EXPENSE`, no system role names it, not in the group of a subledger role's account, not a bank account's ledger account, not an item's or a node's account. The test is one function (below), so the picker never offers what the request would refuse (UC-INV-032 E5).
- **Who may ask what.** A holder of `account.read` (for example `ADMIN`, `CONTADOR`, `FIN_GER`, `AUDITOR`, `TESORERIA`, `COMPRAS_AUX`, `VENTAS_AUX`, `LOG_GER`) may use any filter, the bare list included: the chart's account pickers read this endpoint too. A holder of `account.lookup` alone (`CAJERO`, `SUPERVISOR_TIENDA`) must send at least one of `systemRole`, `id` or `purpose`; `family` and `q` then only narrow it.

| Field | Value |
|---|---|
| Primary Actor | Any user whose form has an account picker (the counter's cashier, the store supervisor, the accountant, the seller) |
| Trigger | A form that previews an entry, proposes the dimensions an account carries or offers an account to choose opens or changes the document's party |

**Preconditions:** Permission `account.lookup` or `account.read` (the service accepts either; the endpoint is `@AuthenticatedOnly`, as UC-POS-012's).

**Postconditions (Success):** none; a read. No `audit_event`.

**Rules:** BR-AUTH-017, BR-COA-007, BR-INV-032, BR-APR-005

**Prototype:** none. V338's menu is not filtered by profile (`buildMenu22`, ASTRA338 L14561, over `MENU22` L14538-14558) and its demo cashier `FACTURADOR_DEMO` (ASTRA338 L20234) reaches almost every screen, so it has no lookup. The narrower menu and this endpoint are a deviation the user decided on 2026-12-21, not a conflict (register GEN-8).

**Counts:** none (`hasNext`).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | A form needs accounts and sends `GET /api/v1/account-lookup` with `systemRole`, `id` or `purpose` (A1 to A3); a form never sends a bare list |
| 2 | System | Checks the session holds `account.lookup` or `account.read` (E1) |
| 3 | System | Validates the parameters (E3) |
| 4 | System | For a session without `account.read`, checks that the question is targeted: at least one of `systemRole`, `id`, `purpose` (E2) |
| 5 | System | Reads the company's accounts under RLS: active, `role` `POSTING`, matching every filter given (a repeated filter is an OR, different filters an AND, `API_CONVENTIONS.md` section 6). With `purpose=CONSUMPTION` it keeps the candidates (family `EXPENSE`, no system role, not a subledger group) and takes out those that a bank account (`ledger.api.AccountHolds`) or an item or node (`ledger.api.ControlledAccounts`) names, **before** paging |
| 6 | System | Orders by `code` (as text, so a parent comes before its sub-accounts), then `id`; takes `size + 1` rows |
| 7 | System | Answers `200` with the page; each item carries the three default dimensions with their `active` flag |
| 8 | Web | Builds its maps from the items: the account of each role, the flags and defaults of each account named by a document, the list of a picker |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-AUTH-017, BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The session holds neither `account.lookup` nor `account.read`: `403` with `params.permission` = `account.lookup` |
| 2 | Web | The form's account pickers stay empty and the form says the accounts cannot be read; the menu already hides what the user cannot use |

**E2: An untargeted question from a lookup-only holder** (at Step 4) [api] `AUTH_FORBIDDEN` (BR-AUTH-017)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The session holds `account.lookup` and not `account.read`, and the request has none of `systemRole`, `id`, `purpose` (a bare list, `family` alone, `q` alone, or only `page` and `size`): `403` with `params.permission` = `account.read` |

*Why this code and no other* (the choice the plan left open): the registry has no `INVALID_QUERY`; `QUERY_PARAM_INVALID` (400, `params.param`) is for an unknown parameter or a value that does not parse, and a bare list has no parameter to name and is valid for a holder of `account.read`. The same request succeeds or fails by the user's permission, so it is a permission matter: `AUTH_FORBIDDEN` with the code that would open it, as UC-SAL-003 E17 answers `bank.read`. No new code. The web never sends such a request, so the refusal is a guard against a client bug and a probe of the chart.

**E3: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown parameter; `id` not a UUID or more than 100 of them; `systemRole` outside the catalogue of BR-COA-007; `purpose` other than `CONSUMPTION` or repeated; `family` outside the six codes; `q` over 50 characters: `400 QUERY_PARAM_INVALID` with `params.param`. A sort field other than `code`: `400 SORT_FIELD_INVALID`. A `size` above 200: `400 PAGE_SIZE_INVALID`. A lookup-only holder is told this before E2, so an error never depends on the permission |

#### Alternative Flows

**A1: The accounts of system roles** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `systemRole=CASH&systemRole=SALES&...`: the counter and the sale form's preview (`CASH`, `CARD_RECEIVABLES`, `RECEIVABLES`, `SALES`, `VAT_DEBIT`, `COST_OF_SALES`, `INVENTORY`, `CUSTOMER_ADVANCES`), the cash close and the deposit correction (`CASH_DIFFERENCE`, `CASH_OVERAGE`) |
| 2 | System | Answers the accounts that hold those roles, each with `systemRoles` naming its role; a role that names no account has no item |

**A2: The accounts a document names** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `id=...` repeated, up to 100 per request, and splits a larger set into requests: the counter asks for the chosen customer's own accounts (its sales, receivables and IVA accounts) and, for a user with `bank.read`, the chosen bank account's ledger account, when the customer or the bank account changes; the sale form also asks for each line's item accounts (`effective` in the item's answer) |
| 2 | System | Answers the accounts that are active posting accounts of the company; the web treats an id that did not come back as "no flags known" and the server decides at the posting |

**A3: The consumption accounts** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | "Nuevo ajuste" with the reason `CONSUMO_INTERNO` sends `purpose=CONSUMPTION` and follows `hasNext` (UC-INV-032) |
| 2 | System | Answers only the accounts of BR-INV-032's test; a picker that offers one of them is never refused for the account's own reason (E5 of UC-INV-032 stays for the race: an account that changed since) |

**A4: A holder of `account.read`** (at Step 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Any filter, or none: `family`, `q` (code or name, anywhere, ignoring case and accents), paging. The entry screen's, a document's and a master's account pickers read this lookup |
| 2 | System | Skips the check of Step 4 |

**A5: An empty page** (at Step 5)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No account matches (a role with no account, an id of another company, an inactive account, a group account): `200` with `items: []` and `hasNext` false |

#### API Endpoint

`GET /api/v1/account-lookup`: synchronous. Access: `@AuthenticatedOnly`, decided by the service (`account.lookup` or `account.read`, E1; the targeted-question check, E2). **Offset pagination** (`page`, `size`; default 50, at most 200), `hasNext`, no total. Filter whitelist: `systemRole` (repeatable, a role of BR-COA-007), `id` (repeatable, at most 100), `purpose` (`CONSUMPTION`), `family` (repeatable, the six codes), `q` (at most 50 characters). A repeated parameter is an OR, different parameters an AND: asking for a role and an id together answers the account that holds that role and has that id, so a form sends one request for the roles and another for the ids. No `If-Match`, no `Idempotency-Key`, no async job.

- **Default sort:** `code` ascending, then `id`. **Sortable fields:** `code`, served by the unique `(tenant_id, code)`.
- **Indexes:** the roles through `system_account_tenant_role_uq` and `system_account_account_key`; the ids through the primary key; `family`, `q` and `purpose` read one company's accounts (about 364 rows, one family of them for a purpose), so they need no index of their own (UC-COA-001, UC-COA-002). A candidate set of `purpose` is read whole, filtered by the two interfaces and then paged, so `hasNext` is right.
- **The consumption test has one home.** BR-INV-032's test today is `StockAdjustmentService.consumptionAccountRefusal` in `inventory`; the lookup lives in `ledger`, which may not depend on `inventory`. `ledger` already declares the two interfaces the test reads (`AccountHolds`, implemented by `treasury`; `ControlledAccounts`, implemented by `inventory`). Where the one function lives (the SQL part in `ledger`, the two interface calls composed there and called by `inventory` as well, or the reverse) is **not settled by this design**; the build must leave one copy and TC-COA-010-07 holds the two together.

**Response item** (`AccountLookupResponse`): `id`; `code`; `name`; `family` (`ASSET`, `LIABILITY`, `EQUITY`, `INCOME`, `COST`, `EXPENSE`, as UC-COA-002); `systemRoles` (array, zero or one role); `requireCostCenter`, `requireBusinessLine`, `requireProject`; `defaultCostCenter`, `defaultBusinessLine`, `defaultProject`, each `{ id, code, name, active }` or `null`. No `version`, no `lineCount`, no balance, no `parentId`, no status or origin: the lookup is not the account's resource, and the id of another form's use is the only handle.

**Sample Response** `200` for `?systemRole=CASH_DIFFERENCE&systemRole=CASH_OVERAGE`, shortened

```json
{
  "items": [
    { "id": "0193a5c2-8a00-7b10-9c01-0000000000b4", "code": "511010101", "name": "Diferencias de caja", "family": "EXPENSE",
      "systemRoles": ["CASH_DIFFERENCE"],
      "requireCostCenter": true, "requireBusinessLine": false, "requireProject": false,
      "defaultCostCenter": { "id": "0193c1a0-1b00-7a10-8c01-000000000c01", "code": "01", "name": "Administración", "active": true },
      "defaultBusinessLine": null, "defaultProject": null }
  ],
  "page": { "size": 50, "hasNext": false }
}
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-COA-010-01 | Fields and rows | The seeded V41 chart; `CASH_DIFFERENCE` on an account that requires a cost centre and names a default one; an inactive account; a group account; the cashier (`account.lookup`) | `GET ?systemRole=CASH_DIFFERENCE`; `GET ?id=<the inactive>&id=<the group>&id=<a posting account>` | `200` with the role's account and every field of the response item; only the posting account of the second request | `systemRoles` is `["CASH_DIFFERENCE"]`; the three flags and the three defaults (with `active`) are those of UC-COA-003's answer; an account with no role has `systemRoles` `[]`; no `version`, `lineCount` or balance field in any item | api |
| TC-COA-010-02 | Targeted filters and the empty page | The cashier; roles `CASH` and `SALES` named, `RECEIVABLES` named, `CASH_OVERAGE` without an account | `?systemRole=CASH&systemRole=SALES`; `?id=` of two accounts; `?purpose=CONSUMPTION`; `?systemRole=CASH_OVERAGE`; `?systemRole=CASH&id=<SALES' account>`; `?systemRole=CASHX`; `?id=nope`; 101 ids; `?purpose=OTHER` | The two role accounts, the two ids, the consumption accounts; `200` with `items: []` for the unset role and for the AND of role and a different account; `400 QUERY_PARAM_INVALID` for each of the last four | `params.param` names `systemRole`, `id`, `id`, `purpose`; `family` and `q` narrow a targeted question (`?purpose=CONSUMPTION&q=energ`) | api |
| TC-COA-010-03 | No permission, and an untargeted question | A user with neither code; the cashier | `GET` as the first; `GET` bare, `?family=EXPENSE`, `?q=caja`, `?page=1&size=50` and `?family=BAD` as the cashier | `403 AUTH_FORBIDDEN` with `params.permission` `account.lookup`; `403 AUTH_FORBIDDEN` with `params.permission` `account.read` for the four well-formed ones; `400 QUERY_PARAM_INVALID` for `family=BAD` | No account is read before the refusal; the same four requests answer `200` for a holder of `account.read` (TC-COA-010-04) | api |
| TC-COA-010-04 | A holder of `account.read` is accepted | The accountant (`account.read`, no lookup code); the seeded chart | `GET` bare with `size=200` and `page=2`; `?family=EXPENSE&q=caja`; `?systemRole=CASH` | `200` each; the bare list pages through every active posting account with no repeat or gap | No group or inactive account appears; the same accounts and fields the cashier got for the role | api |
| TC-COA-010-05 | Tenant isolation | Tenants A and B, both with a chart and system roles; the cashier of B | `?id=<A's account>&id=<B's account>`; `?systemRole=CASH` | `200` with B's account only; B's role account | A's id is absent, never a 404 or a 403; no id of A appears in any answer | api |
| TC-COA-010-06 | Default order, paging and an invalid sort | The seeded chart; the accountant | `?family=ASSET&size=50`, then `page=2`; `sort=name`; `sort=-code`; `size=201` | Codes ascending, a parent before its sub-accounts, no repeat or gap across pages; `400 SORT_FIELD_INVALID` with `params.allowed` `["code"]` for `sort=name`; `-code` descending; `400 PAGE_SIZE_INVALID` | The order is `code`, `id` | api |
| TC-COA-010-07 | `purpose=CONSUMPTION` is UC-INV-032's test | An expense account named by a system role, one in a subledger group, one that is a bank account's ledger account, one an item names (the three last built by the fixtures), an inactive one, and allowed ones | `?purpose=CONSUMPTION` as the cashier; then each returned account and each excluded one named as `consumptionAccountId` of a `CONSUMO_INTERNO` request | Only the allowed accounts come back; each of them is accepted (`201`); each excluded one is refused with `INV_CONSUMPTION_ACCOUNT_NOT_ALLOWED` | The two paths agree on every account of the chart (the lookup never offers one the request refuses, and the request refuses none the lookup omits for the test's reason); `hasNext` is right when the allowed accounts exceed one page | api |

---
