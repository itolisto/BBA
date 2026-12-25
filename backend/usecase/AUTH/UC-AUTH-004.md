### UC-AUTH-004: Get the current user and permissions

**Goal:** The web knows who is signed in and what to show.

**Description:** Returns the user, the tenant, the profile and the effective permission codes of the session's company. The list only drives what the UI shows; every endpoint still decides on the server (BR-APR-005).

| Field | Value |
|---|---|
| Primary Actor | Signed-in user |
| Trigger | The application starts or the page is reloaded |

**Preconditions:** A session (checks 1 and 2 of "Every authenticated request").

**Postconditions (Success):** none; a read.

**Rules:** BR-AUTH-014, BR-APR-005, BR-APR-006

**Prototype:** `showERP28` L6899 (rail name and profile), `can27` L6805, `profile27` L6801, `can` L7272. Deliberate differences: no profile means no permissions (the prototype falls back to `ADMIN`, and its check passes when the function is missing); `ADMIN` holds an explicit list, not `*`; the menu shows only what the user may open (the prototype shows everything).

**Web, ADR-0028 (2026-12-14, amends ADR-0024 1g):** the menu is V270's side panel and its 16 groups in V270's order (`web/projects/web/src/app/shell/rail.ts`; `MENU22` L14405, the base menu before the later patches, gives the new slots, and the other groups keep their entries and order). The rail lists only the groups; a click on a group's header opens its entries in a panel beside the rail, with the group of the page marked. Presupuestos is its own group, with two headings ("Preparación", "Después de la aprobación"); "Nómina y Operación" is "Nóminas"; our screens with no V270 slot go after its slots. A screen not built is greyed with "Próximamente", shown only to a user who holds every code the entry names (the codes that exist today: the screen's own code replaces it when its track builds it), so a group stays hidden from whoever may open nothing in it. The gating is by permission code, never by profile name (BR-APR-005): V270's `buildMenu22` (L14424) gates the payroll and pricing entries by profile name, a recorded difference.

**Web, ADR-0028 amendment 1 (2026-12-19, V338):** the rail has 17 groups (V338's "Atención al asociado", `associates`, after Nóminas, empty in the catalogue and shown only to who holds an entry that names it). Nóminas lists V338's ten entries in V338's order under its labels (`rail.ts`'s overrides: "Grabación de nóminas", "Reportes e impresión", "Lotes de pago", "Rubros y tablas"); the first, "Proceso de grabación de nóminas", is a submenu whose entries open in a second panel beside the first ("Altas", "Bajas", "Suspensiones del IGSS", "Control de personal" and "Grabación de nóminas"; the first four "Próximamente" until T-PRL-HR builds them). The trigger shows only when one of its entries does, each by its permission codes (BR-APR-005); `ASTRA338 L14561` gates by profile name (`NominaGT.allow`, L36149, L36505), which stays a recorded difference. Keys and focus follow V338 (Escape, ArrowLeft or "‹ Menú de nóminas" close only the second panel); below md the second panel is a third drill-in level.

**Web, V344 (R-90; T-TILL stage 3, 2026-12-24):** the menu search also finds "Notas de crédito y débito" by "ajustes de facturas", V344's name for its notes module (a keyword, `web.menu.keywords`; `menu.rail.spec.ts`).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | On start, sends `GET /api/v1/me` |
| 2 | System | Runs the checks of "Every authenticated request" |
| 3 | System | Reads the user, the tenant, the profile and the permission codes the profile grants, sorted by code, and the person's active companies (`companies`, by name then id, the current one included: BR-AUTH-014, UC-AUTH-020) |
| 4 | System | Answers `200` |
| 5 | Web | Shows the name and the profile name in the rail, builds the menu from the permissions and opens the requested route |

#### Error Flows

**E1: No valid session** (at Step 2) `AUTH_UNAUTHENTICATED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `401 AUTH_UNAUTHENTICATED`, and sets the `XSRF-TOKEN` cookie if the browser has none |
| 2 | Web | Tries one renewal (UC-AUTH-002). If it fails, shows the sign-in screen |

#### Alternative Flows

**A1: User without a profile** (at Step 3) (BR-APR-006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `200` with `profile: null` and `permissions: []`. No default profile is applied |

**A2: A stored permission is not in the registry** (at Step 3) [api] (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Leaves out any stored code that no module of the running backend declares, and no check accepts it. That covers a code `PERMISSIONS.md` does not list (the wildcard `*` cannot even be stored) and, while the system is being built, a code of the registry whose module has no code yet: it appears in `permissions` when its module lands |

#### API Endpoint

`GET /api/v1/me`: synchronous. The body is a read model, not a persisted resource: no `version`, no `ETag`, no standard resource fields. `permissions` is a plain array sorted by code, not the list shape.

**Sample Response** `200`: the `me` object shown in UC-AUTH-001, on its own (no `status`, no `tenants`).

**Counts:** none.

**Error codes:** `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-AUTH-004-01 | Reload keeps the session | Signed in | Reload the page | Same screen, rail shows name and profile | | e2e |
| TC-AUTH-004-02 | Effective permissions | User with profile `CONTADOR` | `GET /me` | `200` | `permissions` equals the profile's codes that the backend declares, sorted; no `*` | api |
| TC-AUTH-004-03 | No session | none | `GET /me` | `401 AUTH_UNAUTHENTICATED` | `XSRF-TOKEN` cookie is set | api |
| TC-AUTH-004-04 | No profile, no permissions | User without a profile | `GET /me` | `200`, empty `permissions` | A permission-checked endpoint answers `403 AUTH_FORBIDDEN` with `params.permission` | api |
| TC-AUTH-004-05 | `ADMIN` is explicit | User with `ADMIN` | `GET /me` | `200` | `permissions` equals every code the backend declares, one by one | api |
| TC-AUTH-004-06 | Unknown stored code is ignored | Profile row with a code outside the registry | `GET /me` | `200` | The code is absent | api |
| TC-AUTH-004-07 | Tenant isolation | Person in A and B with different profiles, signed in to A | `GET /me` | Tenant, user, profile and permissions of A only | This module has no by-id endpoint, so this replaces "id of another tenant gives 404": with tenant A bound, no row of B's users, profiles or sessions is visible, even for the same person | api |
| TC-AUTH-004-09 | `companies` | A person with one company; a person with two | `GET /me` | `200` | `companies` lists the one, and both by name then id, the current one included | api |
| TC-AUTH-004-08 | Menu follows permissions | User without `account.read` | Open the application | The chart of accounts is not in the menu | Opening its route directly shows the no-access page | e2e |
| TC-AUTH-004-10 | The rail's footer toggles the theme (ADR-0024, amendment 2026-12-21) | Signed in on "Mi cuenta" | Click the footer's theme icon | `<body>` swaps `light-theme` and `dark-theme`; the icon and its name say the way back; "Mi cuenta"'s "Tema oscuro" switch follows | The choice survives a reload (`localStorage` `bba.theme`); the footer keeps the name, the profile and "Cerrar sesión" | e2e |
| TC-AUTH-004-11 | The cashier's menu and the approvals queue (BR-AUTH-017, 2026-12-21) | The seeded cashier (`cajero`, profile `CAJERO`: `cash.operate`, `sale.create`, `sale.read`, `sale_note.create`, `customer.read`, `product.read`, `stock.read`, `receipt.create`, `receipt.read`, `stock_adjustment.read`, `stock_adjustment.create`, `account.lookup`, `dimension.lookup`) | Sign in; read `menuIds`; open `/socios/clientes/aprobaciones` and `/socios/clientes/aprobaciones/lotes` directly | The menu is exactly `cash-desk`, `catalogue`, `counter`, `credit-debit-notes`, `customer-notes`, `customers`, `fel-queue`, `products`, `quotes`, `receipts`, `receivables`, `sale-invoices`, `segment-discounts`, `stock`, `stock-adjustments`, `treasury-tray` (16 entries; the always-on ones left out as `menuIds` does); both routes show the no-access page | Neither `chart-of-accounts` nor `dimensions` nor `customer-approvals` is offered; the list is derived from `cajero`'s codes and the menu files on 2026-12-21 (an entry needs its `permission`, any of its `anyOf` and all of its `alsoRequires`: the price screens need `stock_cost.read`) and the build re-derives it before asserting it | e2e |
| TC-AUTH-004-12 | The cashier meets no 403 (BR-AUTH-017, 2026-12-21) | The same cashier with an open session | Open every entry of the menu in turn, then the counter with a product in the ticket and the cash close dialog (a difference typed), then "Nuevo ajuste" with the reason "Consumo interno" | Every page loads | No request to `/api` answers `403` (the spec listens to the responses and fails on the first); the pickers of the counter, the close and the adjustment form are filled from `/account-lookup` and `/dimension-lookup`; the session is closed or left as the seeds had it in `finally` | e2e |
