# UseCase-COA

## Module Overview

The chart of accounts of a tenant: the official 9-digit V41 nomenclature (BR-COA-001), shown as a tree inside side drawers, one per account family. Backend module `ledger`, package `ledger.coa`; web area `ledger`. Only V41 is modelled; the legacy 4-digit codes are not (BR-COA-002, open conflict #1).

Written so far (first slice): UC-COA-001..004. The number of journal lines of each account was added to UC-COA-002 and UC-COA-003 on 2026-11-20 (roadmap increment 0, approved by the user). A tenant's chart comes from `db/seeds/` until an onboarding use case exists.

Not written yet, with where each belongs:

- Creating a sub-account (prototype "+ Nueva subcuenta", `createAccount41` L11728) and deactivating an account.
- Annual budget amount (needs a per-year budget model) and default branch, cost centre, business line and project per account (need UC-DIM).
- The account nature (BR-COA-003) on the card. The statements do not need it: they classify by code prefix (BR-FIN-004..006).
- The system-role map (`MAP41` L11377: cash, bank, IVA, sales...) and locking those accounts.
- Account lookup for pickers in other screens (server-side search).

Never ported: opening the chart in the prototype can empty sales, purchases, entries and the audit log (`backupDemo41` L11415-11429, reached from `openPlan41` L11712). Here, reading the chart writes nothing.

## Entities

| Table | Scope | Holds |
|---|---|---|
| `account` | tenant, RLS | `code` (digits; length 1, 2, 3, 5, 7 or 9; unique per tenant), `name`, `parent_id`, `level` (1 to 6, from the code length) and `family` (from the first digit, BR-COA-005), both computed by the database from the code, `role` (`GROUP` / `POSTING`), `status` (`ACTIVE` / `INACTIVE`), `currency` (`GTQ`), the four control settings (`budgetable`, `require_cost_center`, `require_business_line`, `require_project`), standard columns |

The official record also carries `tipoFuente`, `centro`, `pagina` and `observacion` (BR-COA-001); the seed keeps them as source columns. `observacion` is a note in words that the prototype shows on the card ("Observación del catálogo", L11701): the API returns it as `sourceNote` (three accounts have one; since 2026-11-20, review P4). The meaning of the other three is not confirmed, so the API does not expose them.

Index: unique `(tenant_id, code)`. It serves the list, whose order is the code (stored in byte order, so a code sorts right before every code it prefixes). The family filter and the family counts read one tenant's rows, about 364, and need no index of their own. `EXPLAIN` evidence: the end of `db/migrations/V20261113120400__coa_account.sql` (`db/CLAUDE.md`, "Indexes").

## Actors

| Actor | Description |
|---|---|
| Accounting user | A user whose profile grants `account.read`, and `account.update` to edit |


## Prototype parity

From the inventories of the prototype's winning definitions made for the coverage review of 2026-11-20 (`docs/reviews/2026-11-20-prototype-coverage.md`); the lines behind its findings were re-read in the file, the others come from the inventories (confirm a line before citing it in a rule). Status: `same`, `deliberate: <reason>` or `deferred: <what it waits for>` (format: `README.md`, "Prototype parity").

Screen "Plan de Cuentas": `openPlan41` L11712, drawers `renderSide41` L11520, tree `renderList41` L11534, card `renderDetail41` L11656, save `a44SaveAccount` L11622.

| Prototype (element and line) | Here | Status |
|---|---|---|
| The catalogue `astraNomenclaturaOficialV41` (L11235): 364 accounts, code, name, role, status, parent, `tipoFuente`, `centro`, `pagina`, `observacion` | `account`, loaded by `db/seeds/040_demo_chart.sql` | same: 364 of 364, field by field; five corrections listed in `db/seeds/README.md` |
| Level from the code's length (`LV41` L11375); family from its first digit (`ROOT_PREFIX42` L11476) | `account.level`, `account.family` (generated) | same |
| Seven drawers with "N cuentas · M movimiento(s)" (L11520-11528) | UC-COA-001 | deliberate: the counts are shown (V52 hides them, L12544) |
| Default drawer Activo and account `111010101` (`ST41` L11383) | UC-COA-002 | same |
| Row: expand, code and name, "Auto", "Baja", "N sub." (L11555-11577) | UC-COA-002 | same; "Auto" from the three "exigir" settings only (the defaults wait for UC-DIM) |
| Row balance (L11563) and card figure "Saldo" (L11672) | UC-COA-002, UC-COA-003 | same (since 2026-11-20, review P1); deliberate: only with `report.read`, at the end of the current month |
| Card figure "Partidas registradas": the lines naming the account's code, in any state (`S.partidas.reduce(...)`, L11661, shown L11672) | UC-COA-002, UC-COA-003 (`lineCount`) | deliberate: labelled "Movimientos registrados", since it counts lines, not entries; on a grouping account the total of its sub-accounts (the prototype shows 0 there: no line names a grouping account) |
| Mark on a row whose catalogue note speaks of a missing level (L11562-11569); "Observación del catálogo" on the card (L11701) | UC-COA-003 | same on the card; deliberate: no mark on the row (three accounts have a note, and the card shows it) |
| Search by code and name inside the drawer, ancestors kept (L11538-11543) | UC-COA-002 A3 | deliberate: accents are ignored too |
| "Desplegar todo", "Contraer todo" (L11514-11519) | UC-COA-002 A4 | same |
| Card identification: code, name, type, role, currency (L11675-11678) | UC-COA-003 | same |
| Card "Naturaleza" (L11676) | none | deferred: BR-COA-003 (Draft) |
| "Cuenta presupuestable" (L11681) | UC-COA-004 | same |
| "Presupuesto anual" amount (L11682) | none | deferred: UC-REP (budgets) |
| Default branch, cost centre, business line and project (L11687-11692) | none | deferred: UC-DIM |
| "Exigir centro de costo / línea de negocio / proyecto" (L11694-11698) | UC-COA-004 | same; deliberate: a posting refuses such an account until lines carry dimensions (BR-JRN-009); the prototype stores the flags and never reads them |
| "Guardar cambios": budget validation and "Configuración guardada para … El catálogo oficial no se modificó." (L11622-11655); no permission, no log | UC-COA-004 | deliberate: permission `account.update`, audit `account.update` with before and after, `If-Match` |
| "Ver Mayor", "Libro Diario" (L11705), "Balance de Comprobación" (L11717) | UC-COA-003 | same (since 2026-11-20, review P1); deliberate: only with `report.read`, "Ver libro mayor" only on a posting account |
| "+ Nueva subcuenta" (`createAccount41` L11728-11733) | none | deferred: UC-COA, increment 0 (a use case to approve) |
| Default rules of six accounts (`META41` L11378-11382) | none | deferred: UC-DIM (`db/seeds/README.md`, review P5) |
| Map of system accounts (`MAP41` L11377) | none | deferred: the first module that posts automatically (increment 3) |
| Opening the chart can empty the demo data (`backupDemo41` L11415-11428) | none | deliberate: never ported; reading the chart writes nothing |
| No permission check (L11370-11780) | `account.read`, `account.update` | deliberate: BR-APR-005 |

---

## Use Cases by Actor

### Accounting user Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-COA-001 | List account families with their counts | `GET /api/v1/account-families` | `account.read` | BR-COA-005, BR-APR-005 |
| UC-COA-002 | List the accounts of a family | `GET /api/v1/accounts` | `account.read` | BR-COA-001, BR-COA-005, BR-APR-005 |
| UC-COA-003 | Get one account | `GET /api/v1/accounts/{id}` | `account.read` | BR-COA-001, BR-APR-005 |
| UC-COA-004 | Update an account's control settings | `PATCH /api/v1/accounts/{id}` | `account.update` | BR-COA-004, BR-APR-005 |

---

## Use Cases

All four endpoints run the checks of `UseCase-AUTH.md`, "Every authenticated request". Their failures (`AUTH_UNAUTHENTICATED`, `CSRF_TOKEN_INVALID`, `AUTH_FORBIDDEN`) are listed once per use case below and not described again.

### UC-COA-001: List account families with their counts

**Goal:** The user sees the drawers of the chart and how many accounts each holds.

**Description:** Returns the six families with the number of accounts and of posting accounts in each. The web shows one drawer per family plus "Catálogo", which is the whole chart.

| Field | Value |
|---|---|
| Primary Actor | Accounting user |
| Trigger | Opens Contabilidad, Plan de cuentas |

**Preconditions:** Permission `account.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-COA-005, BR-APR-005

**Prototype:** `renderSide41` L11520 ("N cuentas · M movimiento(s)"), `ROOT_PREFIX42` L11476. Deliberate differences: the counts are shown (V52 hides them with CSS, L12544); the header figures are computed (the prototype hard-codes "364 / 113 / 251"); the chart needs a permission (the prototype checks none).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the chart of accounts |
| 2 | Web | Sends `GET /api/v1/account-families` |
| 3 | System | Counts the tenant's accounts by the first digit of the code (BR-COA-005): all accounts, and those with role `POSTING`. Inactive accounts are counted, as in the prototype |
| 4 | System | Answers `200` with six items in digit order, including a family that has no accounts (counts 0) |
| 5 | Web | Shows seven drawers: "Catálogo" with the sums, then Activo, Pasivo, Patrimonio, Ingresos, Costos, Gastos, each with "N cuentas · M de movimiento". Opens Activo (UC-COA-002) |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `account.read` |
| 2 | Web | The menu does not offer the screen to this user; on a direct link it shows the no-access page |

**E2: Unknown query parameter or sort field** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `400` |

#### API Endpoint

`GET /api/v1/account-families`: synchronous. List shape with a fixed set of six items: **not paginated** (`page` and `size` are not accepted, `page.hasNext` is always `false`). No filters. Default sort `digit` ascending; sortable fields: `digit`.

**Counts:** COUNT (justified: about 364 rows per tenant, read through the `(tenant_id, code)` index; no use case in this slice writes accounts; rule 5 of `db/CLAUDE.md`, "Counters". Decide again when a use case creates accounts). No row in `db/COUNTERS.md`.

**Sample Response** `200`, shortened to two items; the figures are the V41 seed's

```json
{
  "items": [
    { "family": "ASSET", "digit": "1", "accountCount": 124, "postingAccountCount": 86 },
    { "family": "LIABILITY", "digit": "2", "accountCount": 56, "postingAccountCount": 35 }
  ],
  "page": { "size": 6, "hasNext": false }
}
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-COA-001-01 | Drawers with counts | Seeded V41 chart | Open the chart | Seven drawers with visible counts | "Catálogo" shows 364 cuentas and 251 de movimiento | e2e |
| TC-COA-001-02 | Counts match the seed | Seeded V41 chart | `GET` | `200`, six items | `accountCount` is 124, 56, 20, 57, 27, 80 and `postingAccountCount` is 86, 35, 7, 41, 11, 71 for digits 1 to 6; each equals a recount of `account` | api |
| TC-COA-001-03 | Inactive accounts are counted | Account `4110103` is `INACTIVE` | `GET` | `200` | Family 4 still counts 57 | api |
| TC-COA-001-04 | Default order | Seeded chart | `GET` | Digits 1 to 6 in order | `sort=-digit` reverses it | api |
| TC-COA-001-05 | Invalid sort field | none | `sort=name` | `400 SORT_FIELD_INVALID` | `params.allowed` is `["digit"]` | api |
| TC-COA-001-06 | Empty chart | Tenant with no accounts | `GET` | Six items with zero counts | | api |
| TC-COA-001-07 | No permission | User without `account.read` | `GET` | `403 AUTH_FORBIDDEN` | `params.permission` is `account.read` | api |
| TC-COA-001-08 | Tenant isolation | Tenants A (364 accounts) and B (10 accounts) | `GET` as a user of B | Counts add up to 10 | No account of A is counted | api |

### UC-COA-002: List the accounts of a family

**Goal:** The user browses the accounts of a drawer as a tree and finds one.

**Description:** Returns the accounts of one family, or of the whole chart, in code order. The web builds the tree from `parentId`, and expands, collapses and searches without further requests.

| Field | Value |
|---|---|
| Primary Actor | Accounting user |
| Trigger | Opens the chart or picks a drawer |

**Preconditions:** Permission `account.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-COA-001, BR-COA-005, BR-APR-005

**Prototype:** `renderList41` L11534, `inDrawer42` L11478, level map `LV41` L11375, initial state `ST41` L11383. Deliberate differences: the balance on a row is on its family's side, as the prototype's (`sumAccount41` L11467), and only for a user with `report.read`; the search also ignores accents (the prototype only lower-cases); the "Auto" tag depends on the three "exigir" settings only, because per-account default dimensions are not in this slice.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the chart; the drawer Activo is selected |
| 2 | Web | Sends `GET /api/v1/accounts?family=ASSET&size=200` and, while `page.hasNext` is `true`, the next page |
| 3 | System | Selects the tenant's accounts whose code starts with the family's digit (BR-COA-005), ordered by `code` as text and then `id`. As text, a code sorts before every code it prefixes, so each parent comes before its sub-accounts |
| 4 | System | Answers `200` with the page. Each item is the full account, the same body as UC-COA-003, with the number of its journal lines (`lineCount`) |
| 5 | Web | Builds the tree from `parentId`, expands the path to the first posting account and selects it; its card opens beside the tree |
| 6 | Web | Shows each row with code and name, "Baja" when `status` is `INACTIVE`, "N sub." on a grouping account, "Auto" on a posting account with any "exigir" setting on, and, for a user with `report.read`, the balance at the end of the current month when it is not zero: read once from the trial balance at level 6 (UC-FIN-001), added up the tree, on the family's side (debit for assets, costs and expenses, credit for the rest; negative on the other side). Voided entries and their reversals both count and cancel out (BR-FIN-001) |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `account.read` |

**E2: Invalid list parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A `family` value outside the six codes or an unknown parameter gives `QUERY_PARAM_INVALID`; a sort field other than `code` gives `SORT_FIELD_INVALID`; a `size` above 200 gives `PAGE_SIZE_INVALID`. All `400` |

#### Alternative Flows

**A1: Another drawer** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Picks Pasivo, Patrimonio, Ingresos, Costos or Gastos |
| 2 | Web | Repeats Steps 2 to 6 with that family |

**A2: "Catálogo"** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Picks "Catálogo" |
| 2 | Web | Sends the request without `family`. The V41 chart has 364 accounts and a page holds at most 200, so it follows `hasNext` to a second page |

**A3: Search** (at Step 6)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Types in the search box |
| 2 | Web | Filters the rows already loaded for the drawer: the text must appear in the code or the name, ignoring case and accents. It keeps the ancestors of each match and expands everything. No request is sent, which is why the endpoint has no `q` filter |

**A4: Expand and collapse** (at Step 6)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Uses a row's arrow, "Desplegar todo" or "Contraer todo" |
| 2 | Web | Changes the tree locally |

#### API Endpoint

`GET /api/v1/accounts`: synchronous. Pagination mode **offset** (`page`, `size`; default 50, at most 200): a chart is bounded and browsed by a person. Filter whitelist: `family` (repeatable; omitted means the whole chart). No `q`. Default sort `code` ascending, with `id` as the last key; sortable fields: `code`.

**Counts:** none for the list (`hasNext`); the drawer totals come from UC-COA-001. `lineCount` of each item is a stored counter (`db/COUNTERS.md`, C-002): the account's rows of `account_period_balance.line_count`, summed. A page is a large share of the tenant's balance rows, so at volume the planner reads them in sequence (1 836 rows, 0.3 ms); `account_period_balance_account_idx` `(tenant_id, account_id, period_id)` serves one account or a page that is a small share. Rule 3 of `db/CLAUDE.md`, "Counters": counted from the lines, a page of 200 accounts has a p95 of 65 ms at three years of a busy tenant, more than the whole budget; from the stored counts 0.7 ms (`JournalIndexPlanTest`, 2026-11-20).

**Sample Response** `200`, shortened

```json
{
  "items": [
    { "id": "0193a5c2-8a00-7b10-9c01-000000000001", "code": "1", "name": "ACTIVO", "parentId": null,
      "level": 1, "family": "ASSET", "role": "GROUP", "status": "ACTIVE", "currency": "GTQ",
      "budgetable": false, "requireCostCenter": false, "requireBusinessLine": false, "requireProject": false, "sourceNote": null,
      "lineCount": 0, "version": 1, "createdAt": "2026-11-12T15:00:00Z", "createdBy": null,
      "updatedAt": "2026-11-12T15:00:00Z", "updatedBy": null }
  ],
  "page": { "size": 200, "hasNext": false }
}
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-COA-002-01 | Tree of the default drawer | Seeded V41 chart | Open the chart | Activo tree, path open to `111010101` "Caja Tienda", its card shown | Six levels of indentation | e2e |
| TC-COA-002-02 | Family filter | Seeded chart | `family=ASSET&size=200` | `200`, 124 items | Every code starts with 1; `hasNext` false | api |
| TC-COA-002-03 | Default order puts parents first | Seeded chart | `family=ASSET` | Codes begin `1`, `11`, `111`, `11101`, `1110101`, `111010101` | Every item appears after its parent; the order is `code, id` (a tie on `code` cannot happen inside a tenant, the unique index forbids it) | api |
| TC-COA-002-04 | Whole chart in two pages | Seeded chart | `size=200`, then `page=2` | 200 items with `hasNext` true, then 164 with `hasNext` false | No account repeated or skipped | api |
| TC-COA-002-05 | Level and parent | Seeded chart | `family=ASSET` | `level` is 1, 2, 3, 4, 5, 6 for code lengths 1, 2, 3, 5, 7, 9 | `parentId` is the account whose code is the longest prefix that exists in the chart (`113020201` hangs from `11302`, because `1130202` does not exist); null only for the six roots | api |
| TC-COA-002-06 | Invalid sort field | none | `sort=name` | `400 SORT_FIELD_INVALID` | `params.allowed` is `["code"]` | api |
| TC-COA-002-07 | Invalid family | none | `family=OTHER` | `400 QUERY_PARAM_INVALID` | `params.param` is `family` | api |
| TC-COA-002-08 | Page size too large | none | `size=201` | `400 PAGE_SIZE_INVALID` | | api |
| TC-COA-002-09 | Search keeps ancestors | Activo loaded | Type "caja" | Matching accounts with their ancestors, all expanded | No request sent; "CAJA" and an accented spelling give the same rows | e2e |
| TC-COA-002-10 | Inactive account is marked | `4110103` is `INACTIVE` | Open Ingresos | Row shows "Baja" | | e2e |
| TC-COA-002-11 | No permission | User without `account.read` | `GET` | `403 AUTH_FORBIDDEN` | | api |
| TC-COA-002-12 | Tenant isolation | Tenants A and B, both with a chart | `GET` as a user of B | Only B's accounts | No id of A appears, with or without `family` | api |

### UC-COA-003: Get one account

**Goal:** The user sees the card of an account with its current version.

**Description:** Returns one account. The web uses it for a direct link to an account and to reload the card after a version conflict; while browsing, the card is filled from the list.

| Field | Value |
|---|---|
| Primary Actor | Accounting user |
| Trigger | Opens a link to an account, or the card is reloaded |

**Preconditions:** Permission `account.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-COA-001, BR-APR-005

**Prototype:** `renderDetail41` L11656 ("MANTENIMIENTO DE CUENTA"). Deliberate differences: no "Naturaleza" on the card (BR-COA-003 is a draft); "Partidas registradas" is labelled "Movimientos registrados", because it counts lines; the balance and the report links only with `report.read`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/accounts/{id}` |
| 2 | System | Reads the account under the tenant's RLS |
| 3 | System | Answers `200` with the account and `ETag: "<version>"` |
| 4 | Web | Shows the card: name, code, Activa or Inactiva, family, "Recibe movimientos" or "Cuenta de agrupación", GTQ, the number of its journal lines in any state ("Movimientos registrados"; on a grouping account the total of its sub-accounts, added up by the web from the drawer's rows), the catalogue's note when there is one, for a user with `report.read` the balance at the end of the current month with its side in words ("deudor", "acreedor") and the buttons "Ver libro mayor" (posting accounts: the general ledger of the account, UC-FIN-003), "Libro diario" (UC-FIN-002) and "Balanza de comprobación" (UC-FIN-001), and the control settings. The settings are editable only on a posting account and only with `account.update` |

#### Error Flows

**E1: Account not found** (at Step 2) `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The id does not exist, belongs to another tenant, or is not a UUID. Answers `404`, the same in the three cases |
| 2 | Web | Shows the not-found state inside the chart screen |

**E2: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403`, whether or not the id exists |

#### API Endpoint

`GET /api/v1/accounts/{id}`: synchronous, nothing beyond `API_CONVENTIONS.md`.

**Sample Response** `200`, `ETag: "3"`

```json
{
  "id": "0193a5c2-8a00-7b10-9c01-0000000000a7", "code": "111010101", "name": "Caja Tienda",
  "parentId": "0193a5c2-8a00-7b10-9c01-0000000000a6",
  "level": 6, "family": "ASSET", "role": "POSTING", "status": "ACTIVE", "currency": "GTQ",
  "budgetable": false, "requireCostCenter": true, "requireBusinessLine": false, "requireProject": false, "sourceNote": null,
  "lineCount": 57, "version": 3, "createdAt": "2026-11-12T15:00:00Z", "createdBy": null,
  "updatedAt": "2026-11-12T16:20:00Z", "updatedBy": "0193a5c2-7d10-7c3a-9f41-2b6e8d0c1a11"
}
```

`createdBy` is `null` for accounts loaded by the seed.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-COA-003-01 | Card from a direct link | Seeded chart | Open the link of `111010101` | Card of "Caja Tienda", its drawer and path open | | e2e |
| TC-COA-003-02 | Body and ETag | Seeded chart | `GET` | `200` | `ETag` equals `version`; every field present, `null` when empty | api |
| TC-COA-003-03 | Unknown id | none | Random UUID | `404 RESOURCE_NOT_FOUND` | | api |
| TC-COA-003-04 | Tenant isolation | Account of tenant A | `GET` as a user of B | `404 RESOURCE_NOT_FOUND` | Same body as TC-COA-003-03 | api |
| TC-COA-003-05 | Id is not a UUID | none | `/accounts/abc` | `404 RESOURCE_NOT_FOUND` | | api |
| TC-COA-003-06 | No permission | User without `account.read` | Existing id | `403 AUTH_FORBIDDEN` | Same answer for a random id | api |
| TC-COA-003-07 | The catalogue's note | Seeded chart | `GET` the account `113020201` | `200` with its `sourceNote` | `111010101` has none (TC-COA-003-02) | api |
| TC-COA-003-08 | Balance, note and reports on the card | An entry on `111010101` this month; user with `report.read` | Open its card; "Ver libro mayor"; open `113020201`; then the grouping `11302` | The balance with its side in words on the card and on the row; the general ledger of the account; the catalogue's note; no "Ver libro mayor" on a grouping account, "Balanza de comprobación" opens it | | e2e |
| TC-COA-003-09 | Lines of an account | Two entries between `111010101` and `211010101`, then the first voided | `GET` `111010101`; `GET` the list of family `ASSET` | `200` | `lineCount` is 3 (two lines and the reversal's); the list's item for `111010101` carries 3; `111010102`, with no line, 0; the grouping account `1110101` 0 | api |
| TC-COA-003-10 | Lines on the card | An entry on `111010101` | Open its card; then the card of `1110101` | "Movimientos registrados" shows the API's `lineCount`; on the grouping account, the total of its sub-accounts | | e2e |

### UC-COA-004: Update an account's control settings

**Goal:** The user marks a posting account as budgetable and says which dimensions its lines must carry.

**Description:** Changes any of four settings of a posting account: `budgetable`, `requireCostCenter`, `requireBusinessLine`, `requireProject`. Nothing else of the account can be changed here: code, name, parent, role and status are the official catalogue.

| Field | Value |
|---|---|
| Primary Actor | Accounting user |
| Trigger | Clicks "Guardar cambios" on the account card |

**Preconditions:** Permissions `account.read` and `account.update`. The account is a posting account.

**Postconditions (Success):** The settings are saved, `version` is one higher, `updatedAt` and `updatedBy` are set, and an `audit_event` `account.update` exists with the fields that changed. The settings are stored and shown only: the "exigir" settings take effect when the journal-entry use cases read them (UC-JRN-001 refuses an account that requires a dimension while none can be given, BR-JRN-009; BR-DIM-002 later), and `budgetable` when budgets exist.

**Rules:** BR-COA-004, BR-APR-005

**Prototype:** `a44SaveAccount` L11622, card `renderDetail41` L11656 ("Presupuesto y control", "Dimensiones y automatización"). Deliberate differences: the save needs a permission and is audited (the prototype has neither); a stale card is refused instead of overwriting; the annual budget amount and the four default dimensions are not in this slice. The prototype's success text says the official catalogue was not modified; that stays true here.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | On the card of a posting account, changes "Cuenta presupuestable" or any of "Exigir centro de costo", "Exigir línea de negocio", "Exigir proyecto", and clicks "Guardar cambios" |
| 2 | Web | Sends `PATCH /api/v1/accounts/{id}` with only the changed fields and `If-Match: "<version>"` |
| 3 | System | Reads the account under RLS and validates the body: only the four settings, each a boolean |
| 4 | System | Checks that the account's role is `POSTING` (BR-COA-004) |
| 5 | System | In one transaction: updates the row where the id and the version match, raising the version, and inserts the `audit_event` `account.update` (entity: the account; `before` and `after` hold only the changed fields) |
| 6 | System | Answers `200` with the account and the new `ETag` |
| 7 | Web | Refreshes the card and the row (the "Auto" tag may change) and shows the saved notice |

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
| 1 | System | A setting that is not a boolean gives `INVALID_FORMAT`; a setting sent as `null` gives `REQUIRED`; any other field (`name`, `code`, `status`, `role`, `parentId`, ...) gives `UNKNOWN_FIELD`. Answers `400` with `fieldErrors` and changes nothing |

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
{ "budgetable": true, "requireCostCenter": true }
```

**Sample Response** `200`, `ETag: "4"`: the account as in UC-COA-003, with `"budgetable": true`, `"requireCostCenter": true`, `"version": 4`.

**Sample Error** `400`

```json
{ "code": "VALIDATION_FAILED", "params": {},
  "fieldErrors": [ { "field": "name", "code": "UNKNOWN_FIELD", "params": {} } ],
  "traceId": "4bf92f3577b34da6a3ce929d0e0e4736" }
```

**Error codes:** `COA_ACCOUNT_NOT_POSTING` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-COA-004-01 | Save settings from the card | User with `account.update`, posting account | Tick "Exigir centro de costo", save | Saved notice; the row shows "Auto" | The setting is still on after a reload | e2e |
| TC-COA-004-02 | Partial update | Posting account, version 3 | `{ "budgetable": true }`, `If-Match: "3"` | `200`, `version` 4, `ETag: "4"` | The other three settings unchanged; `updatedBy` is the caller | api |
| TC-COA-004-03 | Audit event | Posting account | Change two settings | `200` | One `audit_event` `account.update` with the actor, the account id, and `before` / `after` holding exactly the two fields | api |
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

---

## Implementation Status

| UC | Status |
|---|---|
| UC-COA-001 | Implemented (backend and web) |
| UC-COA-002 | Implemented (backend and web) |
| UC-COA-003 | Implemented (backend and web) |
| UC-COA-004 | Implemented (backend and web) |

Backend built on 2026-11-13 in `backend/modules/ledger` (package `ledger.coa`); every `api` test case above is a test named by its `TC` id, run against the real V41 chart. Web built on 2026-11-14 in `web/projects/areas/ledger` (route `/contabilidad/plan-de-cuentas?familia=<family>&cuenta=<id>`); every `e2e` test case above is a Playwright spec named by its `TC` id (`web/e2e/coa.chart.spec.ts`), run against the seeded V41 chart. TC-COA-004-14 signs in as the seeded `AUDITOR`, who holds `account.read` without `account.update`; the server's refusal of a write is TC-COA-004-13. Below md the account card follows the tree instead of opening as a drawer (design-system skill, `components.md`, "Built").

## Error Codes Used

| Code | HTTP | Used by |
|---|---|---|
| `AUTH_FORBIDDEN` | 403 | UC-COA-001..004 |
| `AUTH_UNAUTHENTICATED` | 401 | UC-COA-001..004 |
| `COA_ACCOUNT_NOT_POSTING` | 422 | UC-COA-004 |
| `CSRF_TOKEN_INVALID` | 403 | UC-COA-004 |
| `PAGE_SIZE_INVALID` | 400 | UC-COA-002 |
| `QUERY_PARAM_INVALID` | 400 | UC-COA-001, UC-COA-002 |
| `RESOURCE_NOT_FOUND` | 404 | UC-COA-003, UC-COA-004 |
| `SORT_FIELD_INVALID` | 400 | UC-COA-001, UC-COA-002 |
| `VALIDATION_FAILED` | 400 | UC-COA-004 (field codes `INVALID_FORMAT`, `REQUIRED`, `UNKNOWN_FIELD`) |
| `VERSION_CONFLICT` | 412 | UC-COA-004 |
| `VERSION_REQUIRED` | 428 | UC-COA-004 |

## Permissions Summary

| Permission | Use cases | Profiles |
|---|---|---|
| `account.read` | UC-COA-001, UC-COA-002, UC-COA-003 | `ADMIN`, `AUDITOR` (confirmed 2026-11-16); proposed for `CONTADOR`, `FIN_GER` (to confirm, `PERMISSIONS.md`) |
| `account.update` | UC-COA-004 | `ADMIN`; proposed for `CONTADOR` (to confirm) |

Audit actions written by this module (ADR-0010): `account.update`.
