# UseCase-COA

## Module Overview

The chart of accounts of a tenant: the official 9-digit V41 nomenclature (BR-COA-001), shown as a tree inside side drawers, one per account family. Backend module `ledger`, package `ledger.coa`; web area `ledger`. Only V41 is modelled; the legacy 4-digit codes are not (BR-COA-002, open conflict #1).

Written so far: UC-COA-001..004 (first slice); UC-COA-005, creating a sub-account, on 2026-11-20 (roadmap increment 0, approved by the user). The number of journal lines of each account was added to UC-COA-002 and UC-COA-003 on 2026-11-20 (roadmap increment 0, approved by the user). The account's default cost centre, business line and project were added to UC-COA-002..004 on 2026-11-20 (roadmap increment 2, approved by the user; review P5). UC-COA-006..007, the system accounts, on 2026-11-20 (roadmap increment 3, approved by the user; ADR-0016). A tenant's chart comes from `db/seeds/` until an onboarding use case exists.

Not written yet, with where each belongs:

- Changing an account's name: not in the winning prototype (the `coa22` layer, `save22` L9281-9283, is unreachable since L11769). Deactivating and reactivating an account are UC-COA-008 and UC-COA-009 (slice T1-inact, 2026-12-12; V231's `toggle22` L17470 refuses any account with postings or children and its reports tag nothing, ours follows c-109 c, a deliberate difference).
- Annual budget amount: written 2026-12-08 with slice 18c. The card shows the amount in force, read only (UC-COA-003's web, A1, from UC-REP-010); a budget is changed only through a version (UC-REP-012..015).
- A default branch per account: not ported. The branch of a line comes from the entry (UC-JRN-001), and the prototype's account card offers it only as "Según usuario y documento" (L11687); a user's default branch is not ported (decided with the design of increment 7d, 2026-11-26: a cash sale's branch is its cash session's, `UseCase-POS.md`).
- The account nature (BR-COA-003) on the card. The statements do not need it: they classify by code prefix (BR-FIN-004..006).
- Locking the accounts a system role names against a change of their status: done, UC-COA-008 E4 refuses it and the database's `account_system_role_guard` keeps it.
- Account lookup for pickers in other screens (server-side search).

Never ported: opening the chart in the prototype can empty sales, purchases, entries and the audit log (`backupDemo41` L11415-11429, reached from `openPlan41` L11712). Here, reading the chart writes nothing.

## Entities

| Table | Scope | Holds |
|---|---|---|
| `account` | tenant, RLS | `code` (digits; length 1, 2, 3, 5, 7 or 9; unique per tenant), `name`, `parent_id`, `level` (1 to 6, from the code length) and `family` (from the first digit, BR-COA-005), both computed by the database from the code, `role` (`GROUP` / `POSTING`), `status` (`ACTIVE` / `INACTIVE`) with `status_reason` (BR-COA-009, UC-COA-008), `currency` (`GTQ`), `origin` (`OFFICIAL`, the catalogue's / `COMPANY`, the company's own, BR-COA-006), the four control settings (`budgetable`, `require_cost_center`, `require_business_line`, `require_project`), the three default dimensions (`default_cost_center_id`, `default_business_line_id`, `default_project_id`, nullable, composite foreign keys to the tables of `org`, BR-DIM-002), standard columns |
| `system_account` | tenant, RLS | `role` (one of the roles of BR-COA-007: eleven before 7d; `CASH_DIFFERENCE` and `CARD_RECEIVABLES` with 7d; `CARD_FEES` built with 10a; `SUPPLIERS_FOREIGN` with slice T-SUP; `ASSET_WRITE_OFF` with slice 19b; `INVENTORY_ADJUSTMENT` with slice 17-adj; unique per tenant), `account_id` (nullable: a role a company does not use), standard columns |


The official record also carries `tipoFuente`, `centro`, `pagina` and `observacion` (BR-COA-001); the seed keeps them as source columns. `observacion` is a note in words that the prototype shows on the card ("Observación del catálogo", L11701): the API returns it as `sourceNote` (three accounts have one; since 2026-11-20, review P4). The meaning of the other three is not confirmed, so the API does not expose them.

Index: unique `(tenant_id, code)`. Each default has a partial index `(tenant_id, default_x_id) WHERE default_x_id IS NOT NULL`, for its foreign key and for UC-DIM-004's check that no account names a value. The unique `(tenant_id, code)` serves the list, whose order is the code (stored in byte order, so a code sorts right before every code it prefixes). The family filter and the family counts read one tenant's rows, about 364, and need no index of their own. `EXPLAIN` evidence: the end of `db/migrations/V20261113120400__coa_account.sql` (`db/CLAUDE.md`, "Indexes").

## Actors

| Actor | Description |
|---|---|
| Accounting user | A user whose profile grants `account.read`, `account.update` to edit the settings and `account.create` to add sub-accounts |


## Prototype parity

From the inventories of the prototype's winning definitions made for the coverage review of 2026-11-20 (`docs/reviews/2026-11-20-prototype-coverage.md`); the lines behind its findings were re-read in the file, the others come from the inventories (confirm a line before citing it in a rule). Status: `same`, `deliberate: <reason>` or `deferred: <what it waits for>` (format: `README.md`, "Prototype parity").

Screen "Plan de Cuentas": `openPlan41` L11712, drawers `renderSide41` L11520, tree `renderList41` L11534, card `renderDetail41` L11656, save `a44SaveAccount` L11622.

| Prototype (element and line) | Here | Status |
|---|---|---|
| The catalogue `astraNomenclaturaOficialV41` (L11235): 364 accounts, code, name, role, status, parent, `tipoFuente`, `centro`, `pagina`, `observacion` | `account`, loaded by `db/seeds/040_demo_chart.sql` | same: 364 of 364, field by field; five corrections listed in `db/seeds/README.md` |
| Level from the code's length (`LV41` L11375); family from its first digit (`ROOT_PREFIX42` L11476) | `account.level`, `account.family` (generated) | same |
| Seven drawers with "N cuentas · M movimiento(s)" (L11520-11528) | UC-COA-001 | deliberate: the counts are shown (V52 hides them, L12544) |
| Default drawer Activo and account `111010101` (`ST41` L11383) | UC-COA-002 | same |
| Row: expand, code and name, "Auto", "Baja", "N sub." (L11555-11577); "Auto" when the account requires or names a default cost centre or business line (L11551-11554) | UC-COA-002 | same row; deliberate: "Auto" counts the project too, one rule for the three dimensions (since 2026-11-20) |
| Row balance (L11563) and card figure "Saldo" (L11672) | UC-COA-002, UC-COA-003 | same (since 2026-11-20, review P1); deliberate: only with `report.read`, at the end of the current month |
| Card figure "Partidas registradas": the lines naming the account's code, in any state (`S.partidas.reduce(...)`, L11661, shown L11672) | UC-COA-002, UC-COA-003 (`lineCount`) | deliberate: labelled "Movimientos registrados", since it counts lines, not entries; on a grouping account the total of its sub-accounts (the prototype shows 0 there: no line names a grouping account) |
| Mark on a row whose catalogue note speaks of a missing level (L11562-11569); "Observación del catálogo" on the card (L11701) | UC-COA-003 | same on the card; deliberate: no mark on the row (three accounts have a note, and the card shows it) |
| Search by code and name inside the drawer, ancestors kept (L11538-11543) | UC-COA-002 A3 | deliberate: accents are ignored too |
| "Desplegar todo", "Contraer todo" (L11514-11519) | UC-COA-002 A4 | same |
| Card identification: code, name, type, role, currency (L11675-11678) | UC-COA-003 | same |
| Card "Naturaleza" (L11676) | none | deferred: BR-COA-003 (Draft) |
| "Cuenta presupuestable" (L11681) | UC-COA-004 | same |
| "Presupuesto anual" amount (L11682) | UC-COA-003 (web, A1), UC-REP-010 | deliberate (slice 18c, decision 2, user 2026-12-08): the annual amount in force, read only, with "Ver en Presupuestos"; changed only through a budget version another person approves (BR-REP-015, BR-REP-017), never on the card |
| Section "Dimensiones y automatización": "Centro de costo predeterminado" ("Según operación"), "Dimensión / línea de negocio" ("Según operación"), "Proyecto predeterminado" ("Sin proyecto preasignado"), the note "Estos son valores predeterminados. El usuario autorizado podrá completar dimensiones específicas de cada operación.", then the subsection "Validaciones en la operación" with the three "Exigir" (L11686-11698) | UC-COA-004 | same three defaults and empty choices (since 2026-11-20); deliberate: the business line is labelled "Línea de negocio predeterminada" and the note says how the entry uses the defaults; the "Exigir" switches come first, under the existing heading, then the defaults; the selects offer active values only (the prototype lists inactive ones marked "(Inactivo)", L11600), and a default that became inactive is shown marked "(Inactivo)" |
| "Sucursal predeterminada" ("Según usuario y documento", L11687) | none | deliberate: the branch of a line is the entry's (UC-JRN-001); a user's default branch is not ported (7d: the branch of a cash sale is its cash session's, BR-SAL-016) |
| "Exigir centro de costo / línea de negocio / proyecto" (L11694-11698) | UC-COA-004 | same; deliberate: a line on such an account must carry the dimension (BR-JRN-013, since 2026-11-20; until then the account was refused, BR-JRN-009); the prototype reads two of the flags only for the "Auto" tag and never when posting |
| "Guardar cambios": budget validation and "Configuración guardada para … El catálogo oficial no se modificó." (L11622-11655); no permission, no log | UC-COA-004 | deliberate: permission `account.update`, audit `account.update` with before and after, `If-Match` |
| "Ver Mayor", "Libro Diario" (L11705), "Balance de Comprobación" (L11717) | UC-COA-003 | same (since 2026-11-20, review P1); deliberate: only with `report.read`, "Ver libro mayor" only on a posting account |
| "+ Nueva subcuenta" in the chart's header, enabled only while a grouping account is selected, with a hint while disabled (L11708, L11717) | UC-COA-005 | deliberate: on the card of the grouping account it extends, shown only to who holds `account.create` and only on an active grouping account; no disabled button with a hover-only hint |
| Dialog "Nueva subcuenta": "Cuenta superior oficial" read only, "Código (N dígitos)" filled with the largest suffix plus one, "Rol" (agrupación / movimiento), "Nombre de la cuenta", the note "Esta cuenta se añadirá como extensión local y no modificará el catálogo recibido del cliente.", "Cancelar" and "Crear" (L11729-11732) | UC-COA-005 step 2 | same fields; deliberate: no "Rol", the role follows the level (BR-COA-006); when the largest suffix plus one does not fit, the first free code is proposed (the prototype proposes one a digit too long) |
| "Seleccione una cuenta de agrupación para crear su subcuenta." (L11728); "Una cuenta de nivel 6 no admite subcuentas adicionales." (L11729); "Código o descripción inválidos." and "Ese código ya existe." (L11732) | UC-COA-005 E1, E3, E4, E5 | same |
| "Sólo se crean cuentas de movimiento en el nivel 6." (L11732); a grouping account at level 6 is accepted | UC-COA-005, BR-COA-006 | deliberate: the role follows the level, so a level-6 account always receives postings (a grouping account there could hold neither postings nor sub-accounts) |
| No check of the parent's status; no check that the code begins another account's | UC-COA-005 E2, E4 | deliberate: an inactive parent is refused, and so is a code that would sit between an account and the account its code begins with |
| The new account takes the parent's type and nature, `fuente: 'ASTRA-USUARIO-V41'`, currency Q, active (L11732) | UC-COA-005 step 8 (`origin` `COMPANY`) | same: the family follows from the code (BR-COA-005), the mark is `origin` |
| No log and no permission (L11368-11790) | `account.create`, audit `account.create` | deliberate: BR-APR-005, ADR-0010 |
| After creating, the new account is selected with its path open; no message (L11732) | UC-COA-005 step 10 | same; deliberate: a notice (design system: success is a toast) |
| Editing the name, deleting or deactivating an account: none in the live code (`coa22` L9281-9283 is unreachable, L11769) | none | same |
| Default rules of six accounts (`META41` L11378-11382): `111010101`, `112010102`, `112010103`, `113010201`, `411010101`, `511010101`; the last two require a cost centre and a business line | `db/seeds/060_demo_dimensions.sql` | same in the demo tenants (since 2026-11-20, review P5); a new tenant starts with none |
| Map of system accounts (`MAP41` L11377): ten roles with their V41 accounts (`CXC_GENTRAC` and `CXC_CARD` defined and never read); no screen | UC-COA-006, UC-COA-007, `db/seeds/070_demo_system_accounts.sql` | same ten roles and accounts in the demo tenants; deliberate: a screen to read and change them ("Cuentas del sistema", reached from the chart), the two unread roles not ported (from 7d, built: `CXC_CARD` is ported as `CARD_RECEIVABLES`, 112010103 in the demo seeds, BR-POS-003; `CXC_GENTRAC`, employee credit, stays out), a role `CASH_DIFFERENCE` added with 7d (BR-POS-006), and an eleventh, ISR withheld, with no account until the accountant answers a-01 (the prototype posts it to `2106`, L5893, which the V41 chart lacks) |
| Opening the chart can empty the demo data (`backupDemo41` L11415-11428) | none | deliberate: never ported; reading the chart writes nothing |
| No permission check (L11370-11780) | `account.read`, `account.update` | deliberate: BR-APR-005 |

---

## Use Cases by Actor

### Accounting user Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-COA-001 | List account families with their counts | `GET /api/v1/account-families` | `account.read` | BR-COA-005, BR-APR-005 |
| UC-COA-002 | List the accounts of a family | `GET /api/v1/accounts` | `account.read` | BR-COA-001, BR-COA-005, BR-APR-005 |
| UC-COA-003 | Get one account | `GET /api/v1/accounts/{id}` | `account.read` (the card's budget amount, A1: `budget.read`, UC-REP-010) | BR-COA-001, BR-APR-005, BR-REP-017 |
| UC-COA-004 | Update an account's control settings | `PATCH /api/v1/accounts/{id}` | `account.update` | BR-COA-004, BR-DIM-002, BR-APR-005 |
| UC-COA-005 | Create a sub-account | `POST /api/v1/accounts` | `account.create` | BR-COA-006, BR-COA-001, BR-COA-005, BR-APR-005 |
| UC-COA-006 | List the system accounts | `GET /api/v1/system-accounts` | `account.read` | BR-COA-007, BR-APR-005 |
| UC-COA-007 | Change a system account | `PUT /api/v1/system-accounts/{role}` | `account.update` | BR-COA-007, BR-TRE-007, BR-INV-015, BR-APR-005 |
| UC-COA-008 | Inactivate an account, with a reason | `POST /api/v1/accounts/{id}/deactivate` | `account.update` | BR-COA-009 |
| UC-COA-009 | Reactivate an account | `POST /api/v1/accounts/{id}/reactivate` | `account.update` | BR-COA-009 |

---

## Use Cases

All five endpoints run the checks of `UseCase-AUTH.md`, "Every authenticated request". Their failures (`AUTH_UNAUTHENTICATED`, `CSRF_TOKEN_INVALID`, `AUTH_FORBIDDEN`) are listed once per use case below and not described again.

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

**Counts:** COUNT (justified: about 364 rows per tenant, read through the `(tenant_id, code)` index; rule 5 of `db/CLAUDE.md`, "Counters"). Decided again on 2026-11-20 for UC-COA-005, which creates accounts: they are created by hand, a few a month, and a tenant's chart stays in the hundreds of rows, so it stays a COUNT. No row in `db/COUNTERS.md`.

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
| 6 | Web | Shows each row with code and name, "Baja" when `status` is `INACTIVE`, "Propia" when `origin` is `COMPANY` (UC-COA-005), "N sub." on a grouping account, "Auto" on a posting account with any "exigir" setting on, and, for a user with `report.read`, the balance at the end of the current month when it is not zero: read once from the trial balance at level 6 (UC-FIN-001), added up the tree, on the family's side (debit for assets, costs and expenses, credit for the rest; negative on the other side). Voided entries and their reversals both count and cancel out (BR-FIN-001) |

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
      "level": 1, "family": "ASSET", "role": "GROUP", "status": "ACTIVE", "currency": "GTQ", "origin": "OFFICIAL",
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

**Rules:** BR-COA-001, BR-APR-005, BR-REP-017 (A1)

**Prototype:** `renderDetail41` L11656 ("MANTENIMIENTO DE CUENTA"). Deliberate differences: no "Naturaleza" on the card (BR-COA-003 is a draft); "Partidas registradas" is labelled "Movimientos registrados", because it counts lines; the balance and the report links only with `report.read`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/accounts/{id}` |
| 2 | System | Reads the account under the tenant's RLS |
| 3 | System | Answers `200` with the account and `ETag: "<version>"` |
| 4 | Web | Shows the card: name, code, Activa or Inactiva, family, "Recibe movimientos" or "Cuenta de agrupación", GTQ, "Cuenta propia" when the company created it (`origin` `COMPANY`, UC-COA-005), "Nueva subcuenta" on an active grouping account for a user with `account.create` (UC-COA-005), the number of its journal lines in any state ("Movimientos registrados"; on a grouping account the total of its sub-accounts, added up by the web from the drawer's rows), the catalogue's note when there is one, for a user with `report.read` the balance at the end of the current month with its side in words ("deudor", "acreedor") and the buttons "Ver libro mayor" (posting accounts: the general ledger of the account, UC-FIN-003), "Libro diario" (UC-FIN-002) and "Balanza de comprobación" (UC-FIN-001), and the control settings with the default cost centre, business line and project (code and name; a default that became inactive is marked). The settings are editable only on a posting account and only with `account.update` |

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

#### Alternative Flows

**A1: The annual budget on the card** (at Step 4, web only; slice 18c, designed 2026-12-08, decision 2 of the 18c list) [e2e]

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | For a posting account of families 4, 5 or 6 and a user with `budget.read`, also sends `GET /api/v1/budget-versions?accountId={id}` (UC-REP-010, the current fiscal year) through `@bba/api`; this endpoint is unchanged |
| 2 | Web | Shows "Presupuesto anual {año}: Q… (versión n)", "Original: Q…" when the original differs, and "Ver en Presupuestos" (the version in force, `/reportes/presupuestos/{id}`; `/reportes/presupuestos?anio=` when the year has none); "Sin presupuesto aprobado" when the year has none, "Sin presupuesto para esta cuenta en la versión n" when the version in force carries no line for it. Read only (BR-REP-017). Hidden without `budget.read` |

#### API Endpoint

`GET /api/v1/accounts/{id}`: synchronous, nothing beyond `API_CONVENTIONS.md`.

**Sample Response** `200`, `ETag: "3"`

```json
{
  "id": "0193a5c2-8a00-7b10-9c01-0000000000a7", "code": "111010101", "name": "Caja Tienda",
  "parentId": "0193a5c2-8a00-7b10-9c01-0000000000a6",
  "level": 6, "family": "ASSET", "role": "POSTING", "status": "ACTIVE", "currency": "GTQ", "origin": "OFFICIAL",
  "budgetable": false, "requireCostCenter": true, "requireBusinessLine": false, "requireProject": false,
  "defaultCostCenter": { "id": "0193c1a0-1b00-7a10-8c01-000000000c01", "code": "01", "name": "Administración", "active": true },
  "defaultBusinessLine": { "id": "0193c1a0-1b00-7a10-8c01-000000000b05", "code": "05", "name": "Abarrotes", "active": true },
  "defaultProject": null, "sourceNote": null,
  "lineCount": 57, "version": 3, "createdAt": "2026-11-12T15:00:00Z", "createdBy": null,
  "updatedAt": "2026-11-12T16:20:00Z", "updatedBy": "0193a5c2-7d10-7c3a-9f41-2b6e8d0c1a11"
}
```

`createdBy` is `null` for accounts loaded by the seed. A default is the value's id, code, name and state, read through `org` (`org.api.Dimensions`); a user without `dimension.read` still sees it here. `origin` is `OFFICIAL` for the catalogue's accounts and `COMPANY` for those added with UC-COA-005; the card marks the latter "Cuenta propia".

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
| TC-COA-003-11 | The annual budget on the card (A1; slice 18c) | The current year's approved budget carrying `411020105` (the spec approves a first version when there is none); `411020105`, `612010110` budgetable | As `contador@`, open the card of `411020105`, then of `612010110`, which the budget does not carry; "Ver en Presupuestos"; as `tesoreria@` (`account.read`, no `budget.read`) | "Presupuesto anual {año}" with "Q… (versión n)", then "Sin presupuesto para esta cuenta en la versión n"; the link opens the version in force; nothing for `tesoreria@` | No field on the card edits the amount | e2e |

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


### UC-COA-006: List the system accounts

**Goal:** The user sees which account each system role posts to.

**Description:** Returns the system roles of BR-COA-007 (thirteen since 7d, fourteen with 10a, fifteen with slice T-SUP, sixteen with slice 19b stage 2, seventeen with slice 17-adj, nineteen with slice 19c, twenty with slice 17-rest stage 5, twenty-two with slice 15b stage 4, twenty-seven with slice 14h, twenty-eight with slice 14c-1) in a fixed order, each with the account the company names for it, or none. A module that posts by role (ADR-0016) uses these accounts. **7d** (built 2026-11-26, `UseCase-POS.md`; tested under UC-POS-003, TC-POS-003-12): two roles added, `CASH_DIFFERENCE` ("Diferencias de caja", a cash session's shortage or overage, BR-POS-006) and `CARD_RECEIVABLES` ("Clientes tarjetas de crédito", a card sale at the counter, BR-POS-003) after `COST_OF_SALES` and before `ISR_WITHHELD`; UC-COA-007 sets them as any other (BR-TRE-007 applies to them: no bank account's ledger account). The V41 chart has no cash-difference account: the company creates one of its own (UC-COA-005) and names it; which one is the accountant's question (`UseCase-POS.md`, "Module Overview"). **10a** (built 2026-11-26, `UseCase-TRE.md`; tested under UC-TRE-015, TC-TRE-015-04): a fourteenth role, `CARD_FEES` ("Comisiones por tarjetas", a card settlement's commission, BR-TRE-014), after `CARD_RECEIVABLES` and before `ISR_WITHHELD`; UC-COA-007 sets it as any other (one role per account, BR-TRE-007). Its account must not be the bank fees' account (`613010102` Comisiones Bancarias), which bank debit notes post to and which BR-TRE-005 refuses once a role names it: the company names V41's own `613010104` "Comisiones Tarjeta de credito" (the demo's since the fix round of 10a, 2026-11-27, for the accountant to confirm, a-33; stage 2 had seeded a provisional sub-account `613010109`), which BR-TRE-005 then closes to bank movements in turn. **19b stage 2** (built 2026-12-08, `UseCase-AST.md`; tested under UC-AST-013, TC-AST-013-11): a fifteenth role, `ASSET_WRITE_OFF` ("Pérdida por baja de activos", an asset's write-off's book value, BR-AST-015), after `ISR_WITHHELD`; UC-COA-007 sets it as any other. Provisional until the accountant answers a-70 a: the demo names V41's `613010106` "Perdida en venta de Activos fijos". **17-adj stage 2** (built 2026-12-08, `UseCase-INV.md`; tested under UC-INV-033, TC-INV-033-02, TC-INV-033-06): a seventeenth role, `INVENTORY_ADJUSTMENT` ("Ajuste de inventario", the counterpart of an approved stock adjustment, BR-INV-031), last; UC-COA-007 sets it as any other. Provisional until the accountant confirms R-11 a: the demo names `612010160` "Ajuste de inventario de mermas y regalías (provisional)", a company sub-account under `6120101`.

| Field | Value |
|---|---|
| Primary Actor | Accounting user |
| Trigger | Opens "Cuentas del sistema" from the chart of accounts |

**Preconditions:** Permission `account.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-COA-007, BR-APR-005

**Prototype:** `MAP41` L11377, applied at L11452; no screen shows it. Deliberate differences: rows of "Prototype parity".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/system-accounts` |
| 2 | System | Reads the company's rows under RLS and joins them to the catalogue of roles |
| 3 | System | Answers `200` with one item per role in the catalogue's order; a role the company never set has `account` `null` and `version` 0 |
| 4 | Web | Shows each role's name, what it is used for, and its account (code, name, "Inactiva" when it is), or "Sin cuenta"; "Cambiar" for a user with `account.update` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `account.read` |

**E2: Invalid parameters** (at Step 2) [api] `QUERY_PARAM_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Any query parameter answers `400`: the list is the fixed catalogue |

#### API Endpoint

`GET /api/v1/system-accounts`: synchronous. List shape with a fixed set (the catalogue, thirteen roles since 7d, fourteen with 10a, fifteen with slice T-SUP, sixteen with slice 19b stage 2, seventeen with slice 17-adj, nineteen with slice 19c stage 1, twenty with slice 17-rest stage 5, twenty-two with slice 15b stage 4, twenty-seven with slice 14h, twenty-eight with slice 14c-1): **not paginated**, no filter, sort fixed (the catalogue's order).

**Counts:** none.

**Sample Response** `200`, shortened to two items

```json
{
  "items": [
    { "role": "CASH", "account": { "id": "0193a5c2-8a00-7b10-9c01-0000000000a7", "code": "111010101", "name": "Caja Tienda", "status": "ACTIVE" },
      "version": 1, "updatedAt": "2026-11-20T16:00:00Z", "updatedBy": null },
    { "role": "ISR_WITHHELD", "account": null, "version": 0, "updatedAt": null, "updatedBy": null }
  ],
  "page": { "size": 11, "hasNext": false }
}
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400).

#### Test Cases

**Slice 14f stage 1** (2026-12-11): the list holds thirty-one roles, `CUSTOMER_ADVANCES` ("Anticipos de clientes", the liability a customer's advance invoice credits until a sale applies it, slice 14f stage 3) and `VAT_WITHHELD_RECEIVED` ("IVA retenido por clientes", the IVA an agent customer or a card processor withholds, BR-SAL-035, BR-TRE-014) last, in that order; the demo names a new 211020111 "Anticipos de clientes (provisional)" under 2110201 (a-63 a) and V41's 112020106 "IVA Retenciones" (a-39 a), both provisional (`V20261212035000__coa_customer_side_roles`); counted by `SystemAccountApiTest` and the e2e of "Cuentas del sistema". Slice 14e made it twenty-nine (`CASH_IN_TRANSIT`).

**Slice 14h** (2026-12-11): the list holds twenty-seven roles, the five tax roles last in this order: `ISR_PAYABLE` ("ISR por pagar"), `ISR_ANNUAL_PAYABLE` ("ISR por pagar anual"), `ISR_PREPAYMENT` ("ISR pagos trimestrales", an asset), `ISO_PAYABLE` ("ISO por pagar") and `VAT_SPECIAL_WITHHELD` ("IVA facturas especiales"), the accounts a payment to SAT of another tax debits (BR-TAX-026, BR-PAY-030); the demo names V41's 211020202, 211020205, 112020103, 211020209 and 211020206, provisional on N-9. No account is added, so the chart's counts stay.

**Slice 14c-1** (2026-12-11): the list holds twenty-eight roles, `ADVANCES` ("Anticipos") last: the account a supplier payment debits when it pays an advance (BR-PAY-045); the demo names V41's 112040105 "Cuentas por Liquidar", provisional on a-52. No account is added.

**Slice 16c** (2026-12-11): the list holds thirty roles with `DUCA_PAYABLE` ("DUCA por pagar") last: the payable to SAT a DUCA credits for its DAI and IVA until they are paid (BR-PUR-017, UC-PUR-024); the demo names V41's 211020208 "Impuestos arancelarios", provisional until the accountant answers a-53 (the count of 29 before it includes `CASH_IN_TRANSIT`, slice 14e).

**Slice 15b stage 4** (2026-12-11): the list holds twenty-two roles, `CASH_SHORTAGE_RECEIVABLE` ("Faltantes de caja por cobrar a cajeros", a cash shortage the reviewer puts on the cashier) and `CASH_OVERAGE` ("Sobrantes de caja", a cash overage), last, in that order (BR-POS-013); `CASH_DIFFERENCE` keeps a shortage the company bears and the deposit corrections; the demo names 112040111 and 421010105, company sub-accounts provisional until the accountant answers a-32 (`V20261211110300__coa_cash_difference_roles`); counted by `SystemAccountApiTest`, TC-POS-003-12 and the e2e of "Cuentas del sistema". **Slice 17-rest stage 5** (2026-12-10): the list holds twenty roles, `FUEL_IDP` ("IDP sobre combustibles", the account a supplier invoice's IDP debits, BR-TAX-030) last; the demo names 612010161 "IDP sobre combustibles (provisional)", a company sub-account under `6120101` (the user, 2026-12-10), provisional until the accountant answers a-66 (`V20261210130000__coa_fuel_idp_role`); counted by `SystemAccountApiTest`, TC-POS-003-12 and the e2e of "Cuentas del sistema". **Slice 19c** (stage 1, 2026-12-09): the list holds nineteen roles, `ASSET_SALE_REVENUE` ("Venta de activos fijos", the price of an asset sold on a sale invoice, IVA aside) and `ASSET_SALE_COST` ("Costo en venta de activos", the book value in the disposal's entry), last, in that order (BR-AST-017); the demo names V41's 421010101 and 511020801, provisional for the accountant (a-70 a); counted by `SystemAccountApiTest`, TC-POS-003-12 and the e2e of "Cuentas del sistema", and UC-COA-007 sets them as any other (`V20261209004000__coa_asset_sale_roles`). **Slice 17-adj** (stage 2, 2026-12-08; merged after 19b): the list holds seventeen roles, `INVENTORY_ADJUSTMENT` last, counted by `SystemAccountApiTest`, TC-POS-003-12 and the e2e of "Cuentas del sistema". **19b stage 2** (built 2026-12-08): the list holds sixteen roles (`ASSET_WRITE_OFF`, after `ISR_WITHHELD`), counted by `SystemAccountApiTest` and the e2e of "Cuentas del sistema". **Slice T-SUP** (designed 2026-12-08): the list holds fifteen roles, `SUPPLIERS_FOREIGN` ("Proveedores del exterior", the payables of an EXTERIOR supplier, BR-SUP-022, BR-SUP-010) after `SUPPLIERS`; the demo names 211010105, provisional for the accountant; the counts of TC-COA-006-01 and TC-COA-006-02 change with stage 2, and UC-COA-007's case is TC-COA-007-16. **10a** (built 2026-11-26): the list holds fourteen roles (`CARD_FEES`), and TC-COA-006-01 and TC-COA-006-02 count fourteen; the new case is UC-TRE-015's (TC-TRE-015-04). **7d** (built 2026-11-26): from the build of 7d the list holds thirteen roles, so TC-COA-006-01 and TC-COA-006-02 count thirteen (the two new roles of BR-COA-007); the new cases are UC-POS-003's (TC-POS-003-12).

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-COA-006-01 | System accounts on screen | Seeded demo tenant | Open "Cuentas del sistema" from the chart | The thirty-one roles (thirty-one since slice 14f, Anticipos de clientes on 211020111 and IVA retenido por clientes on 112020106; twenty-nine since slice 14e; twenty-eight since slice 14c-1, `ADVANCES` on V41's 112040105; sixteen since slice 19b stage 2, seventeen since slice 17-adj, nineteen since slice 19c, twenty since slice 17-rest stage 5, IDP sobre combustibles on 612010161, twenty-two since slice 15b stage 4, the cashiers' shortages on 112040111 and the overages on 421010105, twenty-seven since slice 14h, the five tax roles on V41's 211020202, 211020205, 112020103, 211020209 and 211020206); Caja shows `111010101` Caja Tienda; ISR retenido shows 211020204 (seeded since slice 14a; "Sin cuenta" before) | | e2e |
| TC-COA-006-02 | Body and order | Cash set to `111010101` | `GET` | `200`, thirty-one items in the catalogue's order (thirty-one since slice 14f, twenty-nine since slice 14e, twenty-eight since slice 14c-1; sixteen since slice 19b stage 2, seventeen since slice 17-adj, nineteen since slice 19c, twenty since slice 17-rest stage 5, twenty-two since slice 15b stage 4, twenty-seven since slice 14h) | Cash with its account and `version` 1; the others `account` `null`, `version` 0; `page.hasNext` false | api |
| TC-COA-006-03 | Invalid parameters, no permission | none | `?sort=role`; a user without `account.read` | `400 QUERY_PARAM_INVALID`; `403 AUTH_FORBIDDEN` | `params.param` is `sort`; `params.permission` is `account.read` | api |
| TC-COA-006-04 | Tenant isolation | Cash set in tenant A | `GET` as a user of B | Every role of B without an account | A's account does not show | api |
| TC-COA-006-05 | Read only for a reader | The auditor (`account.read` only) | Open "Cuentas del sistema" | The roles and their accounts | No "Cambiar" | e2e |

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

## Implementation Status

| UC | Status |
|---|---|
| UC-COA-001 | Implemented (backend and web) |
| UC-COA-002 | Implemented (backend and web) |
| UC-COA-003 | Implemented (backend and web). Revision designed and built 2026-12-08 (slice 18c, web only; stage 5): A1, the annual budget in force on the card (`chart/account-card.ts`, UC-REP-010 with `accountId` through `@bba/api/rep`), for a posting account of families 4 to 6 and `budget.read`; e2e TC-COA-003-11 (`web/e2e/reporting.budget.spec.ts`). Departure from the test case as designed: the e2e stack seeds no budget, so the spec marks its accounts budgetable as `admin@` and approves a first version of the current year when there is none (an approved version is never undone; no other spec reads it). |
| UC-COA-004 | Implemented (backend and web); slice 12e: `partnerKind` (BR-COA-008), backend built (stage 1), web built (stage 2: "Tipo de socio requerido" on the account card) |
| UC-COA-005 | Implemented (backend and web) |
| UC-COA-006 | Implemented (backend and web); the role `YEAR_RESULT` built with slice 22 (2026-12-12; provisional on a-55, V41's 311040101, its label on "Cuentas del sistema" with it); the thirtieth and thirty-first roles `CUSTOMER_ADVANCES` and `VAT_WITHHELD_RECEIVED` built with slice 14f stage 1 (2026-12-11; provisional on a-63 and a-39, their labels on "Cuentas del sistema" with them); the twenty-eighth role `ADVANCES` built with slice 14c-1 (2026-12-11; provisional on a-52, its label on "Cuentas del sistema" with it); the twenty-third to twenty-seventh roles, the five tax roles of BR-TAX-026, built with slice 14h (2026-12-11; provisional on N-9, their labels on "Cuentas del sistema" with them); the twenty-first and twenty-second roles `CASH_SHORTAGE_RECEIVABLE` and `CASH_OVERAGE` built with slice 15b stage 4 (2026-12-11; provisional on a-32, their labels on "Cuentas del sistema" with them); the twentieth role `FUEL_IDP` built with slice 17-rest stage 5 (2026-12-10; provisional on a-66, its label on "Cuentas del sistema" with it); the eighteenth and nineteenth roles `ASSET_SALE_REVENUE` and `ASSET_SALE_COST` built with slice 19c stage 1 (2026-12-09; their labels on "Cuentas del sistema" with them); the seventeenth role `INVENTORY_ADJUSTMENT` built with slice 17-adj stage 2 (2026-12-08; its label on "Cuentas del sistema" with it); the sixteenth role `ASSET_WRITE_OFF` built with slice 19b stage 2 (2026-12-08); the fifteenth role `SUPPLIERS_FOREIGN` built with slice T-SUP stage 2 (2026-12-08; its label on "Cuentas del sistema" with it; TC-COA-007-16); the two roles of increment 7d built 2026-11-26 (`CASH_DIFFERENCE`, `CARD_RECEIVABLES`; TC-POS-003-12; migration `coa_cash_roles`), their labels on "Cuentas del sistema" with it (web 2026-11-26); the fourteenth role `CARD_FEES` designed with increment 10a (2026-11-26; TC-TRE-015-04; migration `coa_card_fees_role`), backend built 2026-11-26 (10a stage 2, `V20261126140000__coa_card_fees_role`; TC-COA-006-02 counts fourteen; seeded on the provisional company sub-account 613010109 until the fix round of 10a, 2026-11-27, then on V41's 613010104, a-33 asking the accountant to confirm it; a database seeded before keeps 613010109 until the role is moved through UC-COA-007); its label on "Cuentas del sistema" added to the web's translations, the e2e TC-COA-006-01 counting fourteen |
| UC-COA-008 | Implemented (backend and web); slice T1-inact, 2026-12-12 (`V20261212075000__coa_account_inactivation`, `account_status_guard`; holds through `ledger.api.AccountInactivationHolds`, answered by `treasury`, `inventory`, `partners` and `assets`) |
| UC-COA-009 | Implemented (backend and web); slice T1-inact, 2026-12-12 |
| UC-COA-007 | Implemented (backend and web); sets the two roles of increment 7d, built 2026-11-26; one role per account (E7, A2, TC-COA-007-14), fix round of 7d 2026-11-26 (backend and web); slice 12a stage 3 (2026-12-02): the accounts of catalogue nodes and products controlled (BR-INV-015) through `ledger.api.ControlledAccounts`, answered by `inventory` (E6, TC-COA-007-15) |

Backend built on 2026-11-13 in `backend/modules/ledger` (package `ledger.coa`); every `api` test case above is a test named by its `TC` id, run against the real V41 chart. Web built on 2026-11-14 in `web/projects/areas/ledger` (route `/contabilidad/plan-de-cuentas?familia=<family>&cuenta=<id>`); every `e2e` test case above is a Playwright spec named by its `TC` id (`web/e2e/coa.chart.spec.ts`), run against the seeded V41 chart. TC-COA-004-14 signs in as the seeded `AUDITOR`, who holds `account.read` without `account.update`; the server's refusal of a write is TC-COA-004-13. Below md the account card follows the tree instead of opening as a drawer (design-system skill, `components.md`, "Built").

UC-COA-006..007 (2026-11-20): backend in `ledger.coa` (`SystemAccounts.kt`), the rule kept by the database too (TC-COA-007-10); web page `chart/system-accounts-page.ts` at `/contabilidad/cuentas-del-sistema`, reached from the chart's header (the proposal said a tab of the chart: a page of its own keeps the chart's three zones as they are). The response names a role, not an id, so the web sends the role's version as `If-Match` itself.

UC-COA-005 (2026-11-20): backend in `ledger.coa` (`AccountService.create`), the rule kept by the database as well (`AccountDatabaseTest`, TC-COA-005-15) and seen in the books from `reporting` (`CompanyAccountReportApiTest`, TC-COA-005-16); web in `chart/sub-account-dialog.ts`, opened from the card. An account cannot be deleted, so TC-COA-005-01 creates in the second demo company (`admin2@example.test`), whose counts no spec asserts, and is skipped when no code is left under `1110102`.

## Error Codes Used

| Code | HTTP | Used by |
|---|---|---|
| `AUTH_FORBIDDEN` | 403 | UC-COA-001..007 |
| `AUTH_UNAUTHENTICATED` | 401 | UC-COA-001..007 |
| `COA_ACCOUNT_HELD` | 422 | UC-COA-007 |
| `COA_ACCOUNT_ROLE_TAKEN` | 422 | UC-COA-007 (fix round of 7d, 2026-11-26) |
| `COA_ACCOUNT_INACTIVE` | 422 | UC-COA-007 |
| `COA_ACCOUNT_HAS_BALANCE` | 422 | UC-COA-008 |
| `COA_ACCOUNT_STATUS_INVALID` | 409 | UC-COA-008, UC-COA-009 |
| `COA_GROUP_HAS_ACTIVE_CHILD` | 409 | UC-COA-008 |
| `COA_INACTIVATION_HELD` | 409 | UC-COA-008 |
| `COA_ACCOUNT_NOT_POSTING` | 422 | UC-COA-004, UC-COA-007 |
| `COA_CODE_IN_USE` | 409 | UC-COA-005 |
| `COA_CODE_NOT_UNDER_PARENT` | 422 | UC-COA-005 |
| `COA_PARENT_INACTIVE` | 422 | UC-COA-005, UC-COA-009 |
| `COA_PARENT_NOT_GROUP` | 422 | UC-COA-005 |
| `CSRF_TOKEN_INVALID` | 403 | UC-COA-004, UC-COA-005, UC-COA-007 |
| `IDEMPOTENCY_IN_PROGRESS` | 409 | UC-COA-005 |
| `IDEMPOTENCY_KEY_REUSED` | 422 | UC-COA-005 |
| `PAGE_SIZE_INVALID` | 400 | UC-COA-002 |
| `QUERY_PARAM_INVALID` | 400 | UC-COA-001, UC-COA-002, UC-COA-006 |
| `RESOURCE_NOT_FOUND` | 404 | UC-COA-003, UC-COA-004, UC-COA-007 |
| `SORT_FIELD_INVALID` | 400 | UC-COA-001, UC-COA-002 |
| `VALIDATION_FAILED` | 400 | UC-COA-004 (field codes `INVALID_FORMAT`, `REQUIRED`, `UNKNOWN_FIELD`), UC-COA-005 (also `TOO_LONG`, `REFERENCE_NOT_FOUND`), UC-COA-007 |
| `VERSION_CONFLICT` | 412 | UC-COA-004, UC-COA-007 |
| `VERSION_REQUIRED` | 428 | UC-COA-004, UC-COA-007 |

## Permissions Summary

| Permission | Use cases | Profiles |
|---|---|---|
| `account.read` | UC-COA-001, UC-COA-002, UC-COA-003, UC-COA-006 | `ADMIN`, `AUDITOR`, `CONTADOR`, `FIN_GER` (confirmed 2026-11-16 and 2026-11-18) |
| `account.update` | UC-COA-004, UC-COA-007, UC-COA-008, UC-COA-009 | `ADMIN` only (user decision 2026-11-20) |
| `account.create` | UC-COA-005 | `ADMIN` only (user decision 2026-11-20) |

Audit actions written by this module (ADR-0010): `account.update`, `account.create`, `system_account.update`, and since slice T1-inact `account.deactivate` and `account.reactivate` (CRITICAL).
