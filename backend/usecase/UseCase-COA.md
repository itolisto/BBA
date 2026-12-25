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
- Account lookup for pickers in other screens (server-side search): written 2026-12-21 as UC-COA-010 (BR-AUTH-017): active posting accounts, strict for a holder of `account.lookup` without `account.read`.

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
| "+ Nueva subcuenta" in the chart's header, enabled only while a grouping account is selected, with a hint while disabled (L11708, L11717); V338: always enabled, with a "Cuenta superior" picker preselected to the selected group or to a selected posting account's parent (ASTRA338 L20948, L20968-21150) | UC-COA-005, A3 | V338 wins (V338:Q6, 2026-12-19): the header button and the picker, shown only to who holds `account.create`, enabled once the drawer is loaded and picking from the active grouping accounts of the open drawer; deliberate: the card's button stays, on an active grouping account only; no disabled button with a hover-only hint; V338's weaker parent check (`eligible`, L20972, L21094) is not ported: E1 to E4 stand |
| Dialog "Nueva subcuenta" (V338 adds, L21031-21037: the three defaults and the three "Exigir" for a posting account, L21055 the level; the "Sucursal" default is not ported, see the row above): "Cuenta superior oficial" read only, "Código (N dígitos)" filled with the largest suffix plus one, "Rol" (agrupación / movimiento), "Nombre de la cuenta", the note "Esta cuenta se añadirá como extensión local y no modificará el catálogo recibido del cliente.", "Cancelar" and "Crear" (L11729-11732) | UC-COA-005 step 2 | same fields; since 2026-12-19 the settings of a posting account (A4), shown only to a holder of `account.update`, which the API also demands (E9); deliberate: no "Rol", the role follows the level (BR-COA-006); when the largest suffix plus one does not fit, the first free code is proposed (the prototype proposes one a digit too long) |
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
| UC-COA-005 | Create a sub-account | `POST /api/v1/accounts` | `account.create` (and `account.update` when the body carries a setting) | BR-COA-006, BR-COA-004, BR-DIM-002, BR-COA-001, BR-COA-005, BR-APR-005 |
| UC-COA-006 | List the system accounts | `GET /api/v1/system-accounts` | `account.read` | BR-COA-007, BR-APR-005 |
| UC-COA-007 | Change a system account | `PUT /api/v1/system-accounts/{role}` | `account.update` | BR-COA-007, BR-TRE-007, BR-INV-015, BR-APR-005 |
| UC-COA-008 | Inactivate an account, with a reason | `POST /api/v1/accounts/{id}/deactivate` | `account.update` | BR-COA-009 |
| UC-COA-009 | Reactivate an account | `POST /api/v1/accounts/{id}/reactivate` | `account.update` | BR-COA-009 |
| UC-COA-010 | Look up accounts for a form's pickers | `GET /api/v1/account-lookup` | `account.lookup` or `account.read` (decided by the service) | BR-AUTH-017, BR-COA-007, BR-INV-032, BR-APR-005 |

---

## Use Cases

All five endpoints run the checks of `UseCase-AUTH.md`, "Every authenticated request". Their failures (`AUTH_UNAUTHENTICATED`, `CSRF_TOKEN_INVALID`, `AUTH_FORBIDDEN`) are listed once per use case below and not described again.

- [UC-COA-001: List account families with their counts](COA/UC-COA-001.md)

- [UC-COA-002: List the accounts of a family](COA/UC-COA-002.md)

- [UC-COA-003: Get one account](COA/UC-COA-003.md)

- [UC-COA-004: Update an account's control settings](COA/UC-COA-004.md)

- [UC-COA-005: Create a sub-account](COA/UC-COA-005.md)


- [UC-COA-006: List the system accounts](COA/UC-COA-006.md)

- [UC-COA-007: Change a system account](COA/UC-COA-007.md)

- [UC-COA-008: Inactivate an account, with a reason](COA/UC-COA-008.md)

- [UC-COA-009: Reactivate an account](COA/UC-COA-009.md)

- [UC-COA-010: Look up accounts for a form's pickers](COA/UC-COA-010.md)

## Implementation Status

| UC | Status |
|---|---|
| UC-COA-001 | Implemented (backend and web). Revised 2026-12-19 (T-ASOC S1): the family is the account's own `chart_family` when it names one (BR-COA-005); `family` is `COALESCE(chart_family, <first digit>)`, so a V41 company's counts do not move |
| UC-COA-002 | Implemented (backend and web); 2026-12-21 (BR-AUTH-017): a holder of `account.lookup` alone answers `403` with `account.read`; TC-COA-002-13 (`AccountListApiTest`) |
| UC-COA-003 | Implemented (backend and web). Revision designed and built 2026-12-08 (slice 18c, web only; stage 5): A1, the annual budget in force on the card (`chart/account-card.ts`, UC-REP-010 with `accountId` through `@bba/api/rep`), for a posting account of families 4 to 6 and `budget.read`; e2e TC-COA-003-11 (`web/e2e/reporting.budget.spec.ts`). Departure from the test case as designed: the e2e stack seeds no budget, so the spec marks its accounts budgetable as `admin@` and approves a first version of the current year when there is none (an approved version is never undone; no other spec reads it). |
| UC-COA-004 | Implemented (backend and web); slice 12e: `partnerKind` (BR-COA-008), backend built (stage 1), web built (stage 2: "Tipo de socio requerido" on the account card) |
| UC-COA-005 | Implemented (backend and web); revised 2026-12-19 (V338 F3, C-COA1 and C-COA2): A3 from the chart's header with a parent picker, A4 the three "Exigir" flags and three defaults at creation (E9 to E11, TC-COA-005-19..24), migration `V20261219030000__coa_account_create_settings`; and revised and built 2026-12-19 (T-ASOC S1 stage 1, V338:Q8 and Q14): A5, the role chosen in a company with its own chart, migration `V20261219040000__coa_own_chart` (`account.chart_family`, `account.result_section`, `ledger_chart_setting`), `AccountOwnChartApiTest` (TC-COA-005-25..28) |
| UC-COA-006 | Revised, built 2026-12-14 (T-PRL P2: the fifty-first role `PAYROLL_ADVANCES` on 112040113, BR-COA-007); as built before it: built (backend and web); the role `YEAR_RESULT` built with slice 22 (2026-12-12; provisional on a-55, V41's 311040101, its label on "Cuentas del sistema" with it); the thirtieth and thirty-first roles `CUSTOMER_ADVANCES` and `VAT_WITHHELD_RECEIVED` built with slice 14f stage 1 (2026-12-11; provisional on a-63 and a-39, their labels on "Cuentas del sistema" with them); the twenty-eighth role `ADVANCES` built with slice 14c-1 (2026-12-11; provisional on a-52, its label on "Cuentas del sistema" with it); the twenty-third to twenty-seventh roles, the five tax roles of BR-TAX-026, built with slice 14h (2026-12-11; provisional on N-9, their labels on "Cuentas del sistema" with them); the twenty-first and twenty-second roles `CASH_SHORTAGE_RECEIVABLE` and `CASH_OVERAGE` built with slice 15b stage 4 (2026-12-11; provisional on a-32, their labels on "Cuentas del sistema" with them); the twentieth role `FUEL_IDP` built with slice 17-rest stage 5 (2026-12-10; provisional on a-66, its label on "Cuentas del sistema" with it); the eighteenth and nineteenth roles `ASSET_SALE_REVENUE` and `ASSET_SALE_COST` built with slice 19c stage 1 (2026-12-09; their labels on "Cuentas del sistema" with them); the seventeenth role `INVENTORY_ADJUSTMENT` built with slice 17-adj stage 2 (2026-12-08; its label on "Cuentas del sistema" with it); the sixteenth role `ASSET_WRITE_OFF` built with slice 19b stage 2 (2026-12-08); the fifteenth role `SUPPLIERS_FOREIGN` built with slice T-SUP stage 2 (2026-12-08; its label on "Cuentas del sistema" with it; TC-COA-007-16); the two roles of increment 7d built 2026-11-26 (`CASH_DIFFERENCE`, `CARD_RECEIVABLES`; TC-POS-003-12; migration `coa_cash_roles`), their labels on "Cuentas del sistema" with it (web 2026-11-26); the fourteenth role `CARD_FEES` designed with increment 10a (2026-11-26; TC-TRE-015-04; migration `coa_card_fees_role`), backend built 2026-11-26 (10a stage 2, `V20261126140000__coa_card_fees_role`; TC-COA-006-02 counts fourteen; seeded on the provisional company sub-account 613010109 until the fix round of 10a, 2026-11-27, then on V41's 613010104, a-33 asking the accountant to confirm it; a database seeded before keeps 613010109 until the role is moved through UC-COA-007); its label on "Cuentas del sistema" added to the web's translations, the e2e TC-COA-006-01 counting fourteen Revision UX-16 (the chip "Por confirmar", web only): designed 2026-12-21, not built. |
| UC-COA-008 | Implemented (backend and web); slice T1-inact, 2026-12-12 (`V20261212075000__coa_account_inactivation`, `account_status_guard`; holds through `ledger.api.AccountInactivationHolds`, answered by `treasury`, `inventory`, `partners` and `assets`) |
| UC-COA-009 | Implemented (backend and web); slice T1-inact, 2026-12-12 |
| UC-COA-010 | Implemented (backend and web) 2026-12-21 (BR-AUTH-017, register GEN-8): `ledger.coa`'s `AccountLookupController`/`AccountLookupService`, `GET /api/v1/account-lookup`; BR-INV-032's test moved to `ledger.api.ConsumptionAccounts` (one copy, called by `inventory`'s `StockAdjustmentService` as well); web: `lookUpAccountsByRole`/`lookUpAccountsById`/`lookUpConsumptionAccounts` in `widgets`; TC-COA-010-01..06 in `AccountLookupApiTest` (`ledger`), TC-COA-010-07 in `AccountLookupConsumptionApiTest` (`inventory`, which sees both paths) |
| UC-COA-007 | Implemented (backend and web); sets the two roles of increment 7d, built 2026-11-26; one role per account (E7, A2, TC-COA-007-14), fix round of 7d 2026-11-26 (backend and web); slice 12a stage 3 (2026-12-02): the accounts of catalogue nodes and products controlled (BR-INV-015) through `ledger.api.ControlledAccounts`, answered by `inventory` (E6, TC-COA-007-15); T-REF stage 4 (2026-12-24): the role `CUSTOMER_REFUNDS_PAYABLE` (BR-SAL-050, demo account 211020114; TC-COA-007 e2e counts 56 roles) |

Backend built on 2026-11-13 in `backend/modules/ledger` (package `ledger.coa`); every `api` test case above is a test named by its `TC` id, run against the real V41 chart. Web built on 2026-11-14 in `web/projects/areas/ledger` (route `/contabilidad/plan-de-cuentas?familia=<family>&cuenta=<id>`); every `e2e` test case above is a Playwright spec named by its `TC` id (`web/e2e/coa.chart.spec.ts`), run against the seeded V41 chart. TC-COA-004-14 signs in as the seeded `AUDITOR`, who holds `account.read` without `account.update`; the server's refusal of a write is TC-COA-004-13. Below md the account card follows the tree instead of opening as a drawer (design-system skill, `components.md`, "Built").

UC-COA-006..007 (2026-11-20): backend in `ledger.coa` (`SystemAccounts.kt`), the rule kept by the database too (TC-COA-007-10); web page `chart/system-accounts-page.ts` at `/contabilidad/cuentas-del-sistema`, reached from the chart's header (the proposal said a tab of the chart: a page of its own keeps the chart's three zones as they are). The response names a role, not an id, so the web sends the role's version as `If-Match` itself.

UC-COA-005 (2026-11-20): backend in `ledger.coa` (`AccountService.create`), the rule kept by the database as well (`AccountDatabaseTest`, TC-COA-005-15) and seen in the books from `reporting` (`CompanyAccountReportApiTest`, TC-COA-005-16); web in `chart/sub-account-dialog.ts`, opened from the card. An account cannot be deleted, so TC-COA-005-01 creates in the second demo company (`admin2@example.test`), whose counts no spec asserts, and is skipped when no code is left under `1110102`.

## Error Codes Used

| Code | HTTP | Used by |
|---|---|---|
| `AUTH_FORBIDDEN` | 403 | UC-COA-001..007 (UC-COA-005 also for `account.update`, E9), UC-COA-010 (E1, and E2 with `params.permission` `account.read`) |
| `AUTH_UNAUTHENTICATED` | 401 | UC-COA-001..007, UC-COA-010 |
| `COA_ACCOUNT_HELD` | 422 | UC-COA-007 |
| `COA_ACCOUNT_ROLE_TAKEN` | 422 | UC-COA-007 (fix round of 7d, 2026-11-26) |
| `COA_ACCOUNT_INACTIVE` | 422 | UC-COA-007 |
| `COA_ACCOUNT_HAS_BALANCE` | 422 | UC-COA-008 |
| `COA_ACCOUNT_STATUS_INVALID` | 409 | UC-COA-008, UC-COA-009 |
| `COA_GROUP_HAS_ACTIVE_CHILD` | 409 | UC-COA-008 |
| `COA_INACTIVATION_HELD` | 409 | UC-COA-008 |
| `COA_ACCOUNT_NOT_POSTING` | 422 | UC-COA-004, UC-COA-005, UC-COA-007 |
| `COA_CODE_IN_USE` | 409 | UC-COA-005 |
| `COA_CODE_NOT_UNDER_PARENT` | 422 | UC-COA-005 |
| `COA_PARENT_INACTIVE` | 422 | UC-COA-005, UC-COA-009 |
| `COA_PARENT_NOT_GROUP` | 422 | UC-COA-005 |
| `CSRF_TOKEN_INVALID` | 403 | UC-COA-004, UC-COA-005, UC-COA-007 |
| `IDEMPOTENCY_IN_PROGRESS` | 409 | UC-COA-005 |
| `IDEMPOTENCY_KEY_REUSED` | 422 | UC-COA-005 |
| `PAGE_SIZE_INVALID` | 400 | UC-COA-002, UC-COA-010 |
| `QUERY_PARAM_INVALID` | 400 | UC-COA-001, UC-COA-002, UC-COA-006, UC-COA-010 |
| `RESOURCE_NOT_FOUND` | 404 | UC-COA-003, UC-COA-004, UC-COA-007 |
| `SORT_FIELD_INVALID` | 400 | UC-COA-001, UC-COA-002, UC-COA-010 |
| `VALIDATION_FAILED` | 400 | UC-COA-004 (field codes `INVALID_FORMAT`, `REQUIRED`, `UNKNOWN_FIELD`), UC-COA-005 (also `TOO_LONG`, `REFERENCE_NOT_FOUND`), UC-COA-007 |
| `VERSION_CONFLICT` | 412 | UC-COA-004, UC-COA-007 |
| `VERSION_REQUIRED` | 428 | UC-COA-004, UC-COA-007 |

## Permissions Summary

| Permission | Use cases | Profiles |
|---|---|---|
| `account.read` | UC-COA-001, UC-COA-002, UC-COA-003, UC-COA-006; also opens UC-COA-010 with any filter | `ADMIN`, `AUDITOR`, `CONTADOR`, `FIN_GER` (confirmed 2026-11-16 and 2026-11-18), and the profiles `PERMISSIONS.md` lists; no longer `CAJERO` nor `SUPERVISOR_TIENDA` (2026-12-21) |
| `account.lookup` | UC-COA-010 (a targeted question: `systemRole`, `id` or `purpose`) | `ADMIN` (every code), `CAJERO`, `SUPERVISOR_TIENDA` (user decision 2026-12-21) |
| `account.update` | UC-COA-004, UC-COA-007, UC-COA-008, UC-COA-009 | `ADMIN` only (user decision 2026-11-20) |
| `account.create` | UC-COA-005 | `ADMIN` only (user decision 2026-11-20) |

Audit actions written by this module (ADR-0010): `account.update`, `account.create`, `system_account.update`, and since slice T1-inact `account.deactivate` and `account.reactivate` (CRITICAL).
