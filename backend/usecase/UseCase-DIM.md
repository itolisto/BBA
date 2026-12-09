# UseCase-DIM

## Module Overview

The analytic dimensions of a tenant: regions, the branches of each region, cost centres, business lines and projects (ADR-0015). Each kind has its own table, so a line cannot carry a value of the wrong kind; journal lines carry a branch, a cost centre, a business line and a project (UC-JRN-001), and an account can name default values for its lines (UC-COA-004). The organisation is company, region, branch (BR-ORG-001): the prototype's agency is the branch itself, and a branch records its department. Backend module `org`, package `org.dim`; web area `org` (`web/CLAUDE.md`, "Workspace layout").

Written 2026-11-20 (roadmap increment 2, approved by the user: "go with recommendation").

Not written yet, with where each belongs:

- The company's profile (legal name, NIT) and its FEL establishments: `UseCase-ORG.md` (slice 23a, 2026-12-07). A branch points to at most one establishment (`establishmentId`, BR-ORG-003). The tenant's name is `auth`'s.
- The default branch of a user: not ported (decided with the design of increment 7d, 2026-11-26). Its only readers in the prototype (L7002, L7006, L10977) are the counter and the sale's posting; here the counter's branch is the cashier's open cash session's, which a cash sale in Caja must match (BR-POS-004), and "Nueva factura" proposes it (BR-SAL-016). A user's branch assignment (which branches a cashier may open a session at) is not written either: any active branch (`UseCase-POS.md`).
- Statements and reports by dimension (P8): the result by dimension (Resultado por Región L4081, por Línea L4092) is UC-REP-002, built 2026-11-30 (slice 11a-1), with its "Sin asignar" row, since a line may carry no value of a kind (BR-DIM-002, BR-REP-005); the balance sheet and the changes in equity by dimension with slice 11a-2 (user, 2026-11-28; `UseCase-REP.md`, "Not written yet").
- Profit centres: not ported. No winning screen edits or reads them (`ENT` L2570).

## Entities

| Table | Scope | Holds |
|---|---|---|
| `region` | tenant, RLS (owner `org`) | `code` (2 digits), `name`, `active`, standard columns |
| `branch` | tenant, RLS (owner `org`) | `region_id` and `region_code` (a composite foreign key to the region's id and code, so the code check below holds and neither changes), `code` (4 digits beginning with `region_code`), `name`, `department` (nullable, one of the 22 codes below), `establishment_id` (nullable, the FEL establishment it issues from, a composite foreign key to `fel_establishment`, since slice 23a; BR-ORG-003, `UseCase-ORG.md`), `active`, standard columns |
| `cost_center` | tenant, RLS (owner `org`) | `code` (2 digits), `name`, `owner` (nullable), `active`, standard columns |
| `business_line` | tenant, RLS (owner `org`) | `code` (2 digits), `name`, `legacy_code` (nullable), `active`, standard columns |
| `project` | tenant, RLS (owner `org`) | `code` (3 digits), `name`, `active`, standard columns |

Each table has a unique `(tenant_id, code)`, which serves the list in code order and its search by code, and a unique `(tenant_id, id)`, the target of the composite foreign keys of `journal_entry_line` and `account` (ADR-0004). A trigger refuses a change of `code`, and of a branch's region (BR-DIM-003, BR-ORG-001). A tenant has tens of values of each kind, so the list reads a handful of pages and its filters need no other index. EXPLAIN evidence: the migration `dim_dimension_values`.

Departments (`branch.department`): the prototype's three-letter codes (`DEPTS` L3545-3546): `GUA` Guatemala, `AVE` Alta Verapaz, `BVE` Baja Verapaz, `IZA` Izabal, `CHI` Chiquimula, `ZAC` Zacapa, `PRO` El Progreso, `JUT` Jutiapa, `JAL` Jalapa, `SRO` Santa Rosa, `CHM` Chimaltenango, `SAC` Sacatepéquez, `ESC` Escuintla, `QUE` Quetzaltenango, `SMA` San Marcos, `TOT` Totonicapán, `SOL` Sololá, `RET` Retalhuleu, `SUC` Suchitepéquez, `HUE` Huehuetenango, `QUI` Quiché, `PET` Petén. The web names them. The prototype's eight administrative regions of the departments (`REGIONS` L3536) are not ported: the screen's regions are the company's own (`REGION_BASE35` L10177), which replace them on its first run (L11433-11436).

Read by other modules through `org.api.Dimensions` (the values of a kind by id, for `ledger`'s posting checks and its entry and account answers). `ledger` implements `org.api.DimensionUsage` (how many journal lines carry a value, bounded, and whether an account names it as a default), since `org` cannot read the ledger's tables (`backend/CLAUDE.md`, "Modules").

## Actors

| Actor | Description |
|---|---|
| Accounting user | A user whose profile grants `dimension.read`, and `dimension.create`, `dimension.update` or `dimension.delete` to change the values |

## Prototype parity

From the prototype inventory of 2026-11-20 (`prototype-scout`; the winning layer is the one that starts near L10175 and ends at L10276, replacing `bbaDim34` L9979-10090). Status: `same`, `deliberate: <reason>` or `deferred: <what it waits for>` (format: `README.md`, "Prototype parity").

Screen "Dimensiones y Centros de Costo": `open35` L10261 (`VISTAS.dimensionesContables` L10275, the later of its two bindings), side menu `side35` L10254, lists `standardList35` L10256 and `org35` L10255, card `detail35` L10257, new `newDetail35` L10258. Each function is defined once. Checked again by an independent parity review on 2026-11-20.

| Prototype (element and line) | Here | Status |
|---|---|---|
| Kicker "ASTRA · MANTENIMIENTO CONTABLE", title "Dimensiones y Centros de Costo", subtitle "Jerarquía administrable de regiones, sucursales, centros de costo, dimensiones de negocio y proyectos." (L10261) | UC-DIM-001 | deliberate: the design system's page header (no kicker, sentence case); the subtitle names business lines, as the rest of the screen does |
| Buttons "Plan de Cuentas" and "Regresar al ERP" (L10261) | none | deliberate: the menu reaches both screens |
| Side menu of four catalogues, each "Catálogo maestro" with its counts: "Regiones y Sucursales" (N regiones · M sucursales, active only), "Centros de Costo" (N activos), "Dimensiones de Negocio" (N activas), "Proyectos" (N) (L10254) | UC-DIM-001 (tabs) | deliberate: the four catalogues are tabs, business lines labelled "Líneas de negocio" (the name of the overview, the account card and the glossary); the counts, active and total, are on the overview tab |
| Seeded values: regions 01-04, nine branches, cost centres 01-06 with their owners, business lines 01-07 with their legacy codes, no project (`REGION_BASE35` L10177, `BRANCH_BASE35` L10183, `ccBase` L10210, `blBase` L10218) | `db/seeds/060_demo_dimensions.sql` | same values in the demo tenants, plus the business line `08` "Corporativo" (legacy `LN-CORP`) for the administrative expenses, slice 18b stage 3, demo only; a new tenant starts empty (onboarding is its own plan) |
| A branch has no department (`BRANCH_BASE35` L10183-10193) | UC-DIM-002, UC-DIM-003, `branch.department` | deliberate: a branch may record its department (BR-ORG-001, approved 2026-11-20); the seed gives each branch the department its name points to (`db/seeds/README.md`) |
| Regions as buttons with "{code} · REGIÓN" and "N sucursal(es)", counting the active branches; a region's branches listed when it is selected (L10255) | UC-DIM-001 (A1, `regionId`) | deliberate: a table of regions with "Ver sucursales"; "Sucursales" counts every branch, active or not, the number that keeps a region from being deleted (BR-DIM-001) |
| The region card's read-only "Sucursales asociadas" (L10257) | UC-DIM-001 | same figure, as the regions table's "Sucursales" column |
| Lists with no headers: code, name, a sub-line (owner, else legacy code, else "Proyecto temporal" for a project, else "Dato maestro"), a badge ("CENTRO COSTO", "NEGOCIO", "PROYECTO") and "{n} mov." (L10256) | UC-DIM-001 | deliberate: a table with headers (Código, Descripción, Responsable or Código anterior or Departamento, Estado, Movimientos); no badge, since each tab holds one kind |
| Inactive values listed, dimmed (L10256) | UC-DIM-001 A3 | deliberate: the tabs show active values; "Ver inactivos" adds the others, marked "Inactivo" |
| Search "Buscar código o descripción": code, name and owner, anywhere in them (L10256); none on the regions section | UC-DIM-001 (`q`) | same: code, name and the kind's own text (owner, legacy code), anywhere; deliberate: accents ignored |
| "{n} mov.": the journal lines whose branch, cost centre, business line or project matches the value by id or code (`usage35` L10247) | UC-DIM-001 (`lineCount`) | same count of lines; deliberate: counted to 1 000 and shown "1 000+" beyond (ADR-0015) |
| A region's usage, the sum of its branches' (L10247) | none | deliberate: a region shows its branches; the lines carry the branch, not the region |
| Card with "Movimientos", "Estado", "Tipo", "Datos maestros" and the note "Este código ya tiene N movimiento(s)…" or "…todavía no tiene movimientos…" (L10257) | UC-DIM-003, UC-DIM-004 (dialogs) | deliberate: the edit dialog shows the count and says the code cannot change; delete is offered only while nothing uses the value |
| Edit of a code while it has no movement; a branch's region while it has none (L10257, `saveItem35` L10271) | UC-DIM-003 E3 | deliberate: a code and a branch's region never change (BR-DIM-003, BR-ORG-001); the region's code was never editable, as there |
| Labels "Nombre región", "Nombre sucursal", "Descripción", "Responsable" editable; "Referencia histórica" read only (L10257) | UC-DIM-003 | deliberate: "Descripción" for every kind; the legacy code is labelled "Código anterior" (glossary) and is editable, since no other place fixes it |
| Branch card titled "Sucursal / Agencia"; an agency `A-<code>` per branch with the branch's name (L10207) | none | deliberate: the agency is the branch itself (BR-ORG-001) |
| New: "Nueva Región", "Nueva Sucursal" (with a "Región" select that proposes the code again), "Nuevo Centro de Costo", "Nueva Dimensión de Negocio", "Nuevo Proyecto"; the code prefilled with the largest plus one; the section "Nuevo dato maestro"; the placeholders "Ej. Región Norte", "Nombre de la sucursal", "Ej. Panadería"; the notes "El código se utiliza en Plan de Cuentas y Partida de Diario…" and "Use códigos cortos y estables…"; "Cancelar", "Crear" (L10258, L10268) | UC-DIM-002 | deliberate: a new branch is created from its region's section, so the region is fixed; the department (branch) and the legacy code (business line) can be given at once; the code proposed is the largest plus one, else the first free one; no placeholders (the design system: a label and a hint); the note says the code never changes |
| Code rules: branch 4 digits, project 3, the others 2 (`valid35` L10269); "Ingrese un código válido y la descripción." | UC-DIM-002 E2, BR-DIM-003 | same rules; deliberate: one error per field ("El código lleva N dígitos", the required name) |
| "Ese código de región ya existe.", "Ese código de sucursal ya existe.", "Ese código ya existe." (L10270) | UC-DIM-002 E3 | same refusal; deliberate: one text naming the code |
| "El código de sucursal debe iniciar con el código de su región." (L10270) | UC-DIM-002 E5 | same refusal; deliberate: the text names the region's code |
| A new value is selected; no message (L10270) | UC-DIM-002 step 8 | deliberate: a notice (design system: success is a toast) |
| "Inactivar" / "Reactivar" with no confirmation and no message (`toggle35` L10272) | UC-DIM-003 | deliberate: "Inactivar" asks for a confirmation (design system, destructive actions), reactivating does not; both show a notice |
| "Eliminar", disabled while the value has movements; "No puede eliminarse porque ya tiene movimientos. Inactívelo para conservar trazabilidad."; "Primero debe eliminar o reasignar las sucursales de esta región." No confirmation (`del35` L10273) | UC-DIM-004 E1, E2 | same refusals (BR-DIM-001); deliberate: "o reasignar" is dropped, since a branch never changes region (BR-ORG-001); a confirmation dialog first; a value an account names as its default is refused too (BR-DIM-002) |
| An inactive region hides its branches from the journal's branch list (`branches18` L9013) | UC-JRN-001 | deliberate: a branch is usable while it is active, whatever its region; inactivating a region does not reach its branches |
| No permission and no log on any action (L10175-10276) | `dimension.*`, audit `dimension.create`, `dimension.update`, `dimension.delete` | deliberate: BR-APR-005, ADR-0010 |

Screen "Estructura Organizacional": `corrOrganization` L4490 (`VISTAS.organizacion` L4491), read only.

| Prototype (element and line) | Here | Status |
|---|---|---|
| A screen of its own in the menu | UC-DIM-001, the first tab "Estructura" of the dimensions screen | deliberate: one screen for the organisation and its dimensions (approved 2026-11-20) |
| KPI cards "Regiones", "Departamentos", "Líneas de negocio", "Centros de costo": counts of every value, active or not | UC-DIM-001 (overview) | deliberate: regions, branches, cost centres, business lines and projects, active ones, with the total beside; departments are counted as those that have a branch |
| Table "Regiones y Departamentos", one row per department with its region, agencies and an "Operación" badge ("N SUCURSALES" or "EN OPERACIÓN", the latter also with no branch) | UC-DIM-001 (overview) | deliberate: one block per region with its branches and each branch's department; a department with no branch is not listed (the prototype's rows lose their region after its first run, L11433-11436, so it shows blank columns) |
| "N agencias · M sucursales" | UC-DIM-001 (overview) | deliberate: branches only (BR-ORG-001) |
| Cards "Centros de Costo" (Código, Centro, Responsable, "Por definir") and "Líneas de Negocio" (Código, Línea) | UC-DIM-001 (their own tabs) | deliberate: on their tabs, where they can be changed; an owner not set reads "Por definir" there |
| "Imprimir / PDF" (`bbaPrint` L4412) | none | deferred: a later reporting slice, with the other printed masters (not in 11a-1 or 11a-2) |

---

## Use Cases by Actor

### Accounting user Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-DIM-001 | List the values of one kind | `GET /api/v1/dimensions/{kind}` | `dimension.read` | BR-DIM-001, BR-ORG-001, BR-APR-005 |
| UC-DIM-002 | Create a value | `POST /api/v1/dimensions/{kind}` | `dimension.create` | BR-DIM-003, BR-ORG-001, BR-ORG-003, BR-APR-005 |
| UC-DIM-003 | Change a value | `PATCH /api/v1/dimensions/{kind}/{id}` | `dimension.update` | BR-DIM-003, BR-ORG-001, BR-ORG-003, BR-APR-005 |
| UC-DIM-004 | Delete a value nothing uses | `DELETE /api/v1/dimensions/{kind}/{id}` | `dimension.delete` | BR-DIM-001, BR-DIM-002, BR-APR-005 |

---

## Use Cases

All four endpoints run the checks of `UseCase-AUTH.md`, "Every authenticated request". Their failures (`AUTH_UNAUTHENTICATED`, `CSRF_TOKEN_INVALID`, `AUTH_FORBIDDEN`) are listed once per use case below and not described again.

`{kind}` is one of `regions`, `branches`, `cost-centers`, `business-lines`, `projects`. Any other value answers `404 RESOURCE_NOT_FOUND`, like a path that does not exist. One shape serves every kind (`DimensionValueResponse`); a field that is not of the kind is `null`:

| Field | Kinds | Holds |
|---|---|---|
| `id`, `code`, `name`, `active`, `version`, `createdAt`, `createdBy`, `updatedAt`, `updatedBy` | every kind | As in `API_CONVENTIONS.md`, section 3 |
| `regionId`, `regionCode` | branches | The branch's region |
| `department` | branches | One of the 22 codes of "Entities", or `null` |
| `establishmentId`, `establishmentCode` | branches | The FEL establishment the branch points to and its code, or `null` (since slice 23a, BR-ORG-003) |
| `owner` | cost centres | The person in charge, or `null` |
| `legacyCode` | business lines | The company's earlier code, or `null` |
| `branchCount` | regions | Its branches, active or not |
| `lineCount` | every kind but regions | The journal lines that carry the value, in any state, counted up to 1 001: 1 001 means "more than 1 000" |

### UC-DIM-001: List the values of one kind

**Goal:** The user sees the regions and branches, cost centres, business lines or projects of the company, and how much each is used.

**Description:** Returns one kind's values, in code order by default, with their usage. The screen has five tabs: "Estructura" (the overview: counts of each kind and the regions with their branches, read from the lists of regions and branches), "Regiones y sucursales", "Centros de costo", "Líneas de negocio" and "Proyectos". The entry screen and the account card read the same lists for their pickers (UC-JRN-001, UC-COA-004).

| Field | Value |
|---|---|
| Primary Actor | Accounting user |
| Trigger | Opens Organización, Dimensiones, or changes the tab, the search or the filter |

**Preconditions:** Permission `dimension.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-DIM-001, BR-ORG-001, BR-APR-005

**Prototype:** `open35` L10261, `side35` L10254, `standardList35` L10256, `org35` L10255, `usage35` L10247; overview `corrOrganization` L4490. Deliberate differences: rows of "Prototype parity".

**Counts:** `lineCount` is a bounded count (a `LIMIT 1001` over the partial index of the value's column on `journal_entry_line`), never stored on the value's row: a stored count would serialise every posting on that value (ADR-0015, `db/COUNTERS.md`). Decided by the counters rule of `db/CLAUDE.md` with the p95 measured at volume (`JournalPostingCostTest`, TC-DIM-001-09; `db/COUNTERS.md`). Each value is counted through the partial index, a sequential scan switched off for that statement. `branchCount` is a COUNT over the region's branches (tens of rows). The overview's counts are added up by the web from the lists. No `total`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the dimensions screen; it opens on "Estructura" |
| 2 | Web | Sends `GET /api/v1/dimensions/regions` and `GET /api/v1/dimensions/branches` (every page) and the three other kinds |
| 3 | System | Validates the parameters and reads the kind's values under RLS, with their usage |
| 4 | System | Answers `200` with the page |
| 5 | Web | "Estructura": one tile per kind with its active values and the total; one block per region (code, name, Activo or Inactivo) with its branches (code, name, department, Activo or Inactivo); "N sucursal(es)" per region. "Regiones y sucursales": every region with its number of branches, and the branches of the one chosen, active or not, with their department and usage. The tabs of cost centres, business lines and projects: a table of code, name, the kind's own field (owner, legacy code), the state and the usage ("1 000+" for 1 001), a search box and "Ver inactivos", off by default |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `dimension.read` |
| 2 | Web | The menu does not offer the screen; a direct link shows the no-access page |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown parameter, `active` that is not `true` or `false`, `q` over 50 characters, `regionId` that is not a UUID or given for a kind other than `branches`: `400 QUERY_PARAM_INVALID` with `params.param`. A sort field outside the whitelist: `400 SORT_FIELD_INVALID`. A `size` above 200: `400 PAGE_SIZE_INVALID` |

**E3: Unknown kind** (at Step 3) [api] `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `{kind}` is none of the five. Answers `404` |

#### Alternative Flows

**A1: The branches of one region** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | On "Regiones y sucursales", selecting a region sends `GET /api/v1/dimensions/branches?regionId=...` |
| 2 | System | Answers only that region's branches. An unknown `regionId`, or another tenant's, gives an empty list |

**A2: Search** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `q` |
| 2 | System | Keeps the values whose code, name or own text (a cost centre's owner, a business line's legacy code) contains `q`, ignoring case and accents |

**A3: Active only** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | The tabs send `active=true` unless "Ver inactivos" is on; the pickers of other screens always send it |

#### API Endpoint

`GET /api/v1/dimensions/{kind}`: synchronous. **Offset pagination** (`page`, `size` up to 200; a tenant has tens of values of a kind). Filter whitelist: `active` (`true` / `false`), `q` (at most 50 characters: code, name, owner or legacy code, anywhere), `regionId` (branches only). Sortable fields: `code`, `name`; default `code` ascending, the id last. `code` is served by the unique `(tenant_id, code)`; `name` has no index of its own, a recorded exception to `backend/CLAUDE.md`, "Lists always have a sort": tens of rows per tenant are sorted in memory. Names sort by the database's collation, which may place accented letters differently on another platform; the tests assert the order of unaccented names only.

**Sample Response** `200` for `cost-centers`, shortened to one item

```json
{
  "items": [
    { "id": "0193c1a0-1b00-7a10-8c01-000000000c02", "code": "02", "name": "Ventas", "active": true,
      "regionId": null, "regionCode": null, "department": null, "owner": "Gerencia Comercial", "legacyCode": null,
      "branchCount": null, "lineCount": 1001, "version": 1,
      "createdAt": "2026-11-20T16:00:00Z", "createdBy": null, "updatedAt": "2026-11-20T16:00:00Z", "updatedBy": null }
  ],
  "page": { "size": 50, "hasNext": false }
}
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-DIM-001-01 | Overview on screen | Seeded demo tenant | Open the dimensions screen | "Estructura" shows the tiles and region 01 with branch 0101 | The tiles count the seeded values; each region shows its branches | e2e |
| TC-DIM-001-02 | Body and default order | Cost centres 02, 01 and an inactive 03 | `GET /cost-centers` | `200`, codes 01, 02, 03 | Every field present; the fields of other kinds `null`; `lineCount` 0; `page.hasNext` false | api |
| TC-DIM-001-03 | Sort by name and an invalid sort | Three cost centres | `sort=name`; `sort=-name`; `sort=owner` | Names ascending, then descending; `400 SORT_FIELD_INVALID` for `owner` | Two values with the same name keep the id order | api |
| TC-DIM-001-04 | Filters | Two regions, three branches, one inactive | `regions`; `branches?regionId=<01>`; `branches?active=true`; `branches?q=escu` | Region items with `branchCount`; only region 01's branches; only active ones; "Escuintla" | `regionId` of another tenant gives an empty list | api |
| TC-DIM-001-05 | Usage | A cost centre on three lines, one entry voided (its reversal mirrors them) | `GET /cost-centers` | That value's `lineCount` is 5; the others 0 | Counted to 1 001 at most (TC-DIM-001-09) | api |
| TC-DIM-001-06 | Invalid parameters | none | `active=si`; `q` of 51 characters; `regionId` on `projects`; `size=201`; `foo=1` | `400` with the code of E2 | `params.param` names the parameter | api |
| TC-DIM-001-07 | Unknown kind | none | `GET /dimensions/agencies` | `404 RESOURCE_NOT_FOUND` | | api |
| TC-DIM-001-08 | No permission | User without `dimension.read` | `GET /regions` | `403 AUTH_FORBIDDEN` | `params.permission` is `dimension.read` | api |
| TC-DIM-001-09 | Bounded usage at volume | A cost centre on 60% of a year of lines | `GET /cost-centers` | Its `lineCount` is 1 001 | The count's p95 within 12 ms (`db/COUNTERS.md`) | api |
| TC-DIM-001-10 | Tenant isolation | Values in tenants A and B | `GET` each kind as a user of B | Only B's values | A's codes do not show | api |
| TC-DIM-001-11 | Tabs, search and inactive values | Seeded values, one cost centre inactive | Open "Centros de costo", search "ven", turn on "Ver inactivos" | "02 Ventas" alone; then every value with the inactive one marked | The tab, the search and the switch are in the URL | e2e |
| TC-DIM-001-13 | A branch's establishment | Establishment 1; a branch on it, one with none | `GET /branches`; `GET /cost-centers` | `establishmentId` and `establishmentCode` 1 on the first, `null` on the second | Both `null` on every other kind | api |
| TC-DIM-001-12 | Read only for a reader | The auditor (`dimension.read` only) | Open the dimensions screen and its cost centres tab | The overview and the values | No "Nuevo", "Editar", "Inactivar" or "Eliminar" anywhere | e2e |

### UC-DIM-002: Create a value

**Goal:** The user adds a region, a branch, a cost centre, a business line or a project.

**Description:** Creates one active value of a kind with its code and name, and the kind's own fields. A branch names its region, and its code begins with the region's; it may name the FEL establishment it issues from, which must be active (BR-ORG-003, since slice 23a).

| Field | Value |
|---|---|
| Primary Actor | Accounting user |
| Trigger | Clicks "Nueva región", "Nueva sucursal", "Nuevo centro de costo", "Nueva línea de negocio" or "Nuevo proyecto", fills the dialog and clicks "Crear" |

**Preconditions:** Permissions `dimension.read` and `dimension.create`.

**Postconditions (Success):** The value exists, active, with `version` 1 and `createdBy` the caller; an `audit_event` `dimension.create` holds its code, name and the kind's fields; the request's idempotency record is stored.

**Rules:** BR-DIM-003, BR-ORG-001, BR-ORG-003, BR-APR-005

**Prototype:** `newDetail35` L10258, `create35` L10270, `valid35` L10269. Deliberate differences: a permission and an audit event; the code never changes afterwards (BR-DIM-003); a notice confirms.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the dialog. The code is proposed (the next free one of the kind; for a branch, of the selected region); for a branch the region is the one selected. Fills the name and, as the kind has them, the owner, the legacy code or the department |
| 2 | Web | Sends `POST /api/v1/dimensions/{kind}` with an `Idempotency-Key` kept for the whole dialog |
| 3 | System | Validates the body: `code` and `name` required; `name` 1 to 80 characters after trimming, without control characters; `owner` at most 80, `legacyCode` at most 20, both optional; `department` one of the 22 codes, optional; `regionId` required for a branch; `establishmentId` optional, branches only; a field of another kind gives `UNKNOWN_FIELD` |
| 4 | System | Checks the code's shape for the kind (BR-DIM-003) |
| 5 | System | For a branch, reads the region under RLS and checks that the code begins with the region's code (BR-ORG-001, BR-DIM-003); with `establishmentId`, reads the establishment `FOR SHARE` and checks it is active (BR-ORG-003) |
| 6 | System | In one transaction: inserts the value (the unique code refuses a code in use) and the `audit_event` `dimension.create` (entity type: the kind's table, `region` … `project`; `after`: `code`, `name` and the kind's fields); stores the idempotency record |
| 7 | System | Answers `201` with `Location: /api/v1/dimensions/{kind}/{id}`, `ETag: "1"` and the value |
| 8 | Web | Shows "Centro de costo 07 creado" and the new row |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `dimension.create` |
| 2 | Web | A user without it sees no "Nuevo" button |

**E2: Code of the wrong shape** (at Step 4) `VALIDATION_FAILED` (BR-DIM-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The code is not 2 digits (region, cost centre, business line), 4 (branch) or 3 (project). Answers `400` with `INVALID_FORMAT` on `code` |
| 2 | Web | The dialog checks the shape before sending and shows the field error |

**E3: Code in use** (at Step 6) `DIM_CODE_TAKEN` (BR-DIM-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another value of the kind has the code, active or not. Answers `409` with `params.code`; nothing is written |
| 2 | Web | Shows the error on the code field |

**E4: Invalid body** (at Step 3) [api] `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A missing `code`, `name` or (branch) `regionId` gives `REQUIRED`; a blank or over-long text `REQUIRED` or `TOO_LONG` with `max`; a control character or an unknown department `INVALID_FORMAT`; a field of another kind, `active` or any other field `UNKNOWN_FIELD`. Answers `400` with every error found |

**E5: Branch code outside its region** (at Step 5) `DIM_BRANCH_CODE_NOT_UNDER_REGION` (BR-ORG-001, BR-DIM-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The branch's code does not begin with its region's code. Answers `422` with `params.region` (the region's code) |

**E6: Unknown region** (at Step 5) [api] `VALIDATION_FAILED` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `regionId` does not exist or belongs to another tenant. Answers `400` with `REFERENCE_NOT_FOUND` on `regionId`, the same in both cases |

**E7: Idempotency key missing or reused** (at Step 3) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As in `API_CONVENTIONS.md`, section 8 |

**E8: Missing or wrong XSRF header** (at Step 3) [api] `CSRF_TOKEN_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` and writes nothing |

**E9: An inactive establishment** (at Step 5) `DIM_BRANCH_ESTABLISHMENT_INACTIVE` (BR-ORG-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The establishment named is inactive: `422` with `params.establishment` (its code); nothing is written. The database's `branch_establishment_guard` refuses it too |
| 2 | Web | The picker offers active establishments only; the error shows on the field |

**E10: Unknown establishment** (at Step 5) [api] `VALIDATION_FAILED` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `establishmentId` does not exist or is another company's: `400` with `REFERENCE_NOT_FOUND` on `establishmentId`, the same in both cases |

#### Alternative Flows

**A1: Replayed request** (at Step 2) [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The same key with the same body returns the original `201` and writes nothing more |

#### API Endpoint

`POST /api/v1/dimensions/{kind}`: synchronous. **`Idempotency-Key` required** (a creation, `API_CONVENTIONS.md`, section 8). No `If-Match`.

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request** for `branches`

```json
{ "code": "0405", "name": "Puerto Barrios", "regionId": "0193c1a0-1b00-7a10-8c01-000000000004", "department": "IZA" }
```

**Sample Response** `201`, `Location: /api/v1/dimensions/branches/0193c1b2-...`, `ETag: "1"`: the value as in UC-DIM-001, with `regionCode` `04`, `lineCount` 0 and `version` 1.

**Error codes:** `DIM_CODE_TAKEN` (409), `DIM_BRANCH_CODE_NOT_UNDER_REGION` (422), `DIM_BRANCH_ESTABLISHMENT_INACTIVE` (422), `VALIDATION_FAILED` (400), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `RESOURCE_NOT_FOUND` (404, unknown kind), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-DIM-002-01 | Create from the screen | User with `dimension.create` | "Nuevo centro de costo", accept the proposed code, type the name and the owner, "Crear" | Notice and the new row | The code proposed is the next free one | e2e |
| TC-DIM-002-02 | Create each kind | none | One value of each kind, a branch under its region | `201`, `Location`, `ETag: "1"` | `active` true; the kind's own fields stored; `createdBy` the caller | api |
| TC-DIM-002-03 | Audit event | none | Create a business line with a legacy code | `201` | One `audit_event` `dimension.create`, entity type `business_line`, `after` holding `code`, `name`, `legacyCode` | api |
| TC-DIM-002-04 | Code shape | none | Region `1`; branch `011`; project `0001`; cost centre `A1` | `400 VALIDATION_FAILED` | `INVALID_FORMAT` on `code` each time; nothing written | api |
| TC-DIM-002-05 | Code in use | Cost centre 02, inactive | Create cost centre 02 | `409 DIM_CODE_TAKEN` | `params.code` is `02`; a business line 02 is accepted (codes are per kind) | api |
| TC-DIM-002-06 | Branch outside its region | Regions 01 and 02 | Branch `0201` under region 01 | `422 DIM_BRANCH_CODE_NOT_UNDER_REGION` | `params.region` is `01` | api |
| TC-DIM-002-07 | Unknown region and another tenant's | Region of tenant A | A random `regionId`; A's region as a user of B | `400 VALIDATION_FAILED` | `REFERENCE_NOT_FOUND` on `regionId`, the same body | api |
| TC-DIM-002-08 | Invalid body | none | No name; a name of 81 characters; `owner` on a project; an unknown department; `active: false` | `400 VALIDATION_FAILED` | `REQUIRED`, `TOO_LONG`, `UNKNOWN_FIELD`, `INVALID_FORMAT`, `UNKNOWN_FIELD` | api |
| TC-DIM-002-09 | Replayed and missing key | none | The same request twice with one key; no key | The same `201` twice; `400 VALIDATION_FAILED` | One value, one audit event | api |
| TC-DIM-002-10 | No permission | User with `dimension.read` only | `POST` | `403 AUTH_FORBIDDEN` | `params.permission` is `dimension.create` | api |
| TC-DIM-002-11 | Tenant isolation | Cost centre 02 in tenant A | Create cost centre 02 in tenant B | `201` | Codes are unique per tenant; A's value unchanged | api |
| TC-DIM-002-13 | A branch on an establishment | Establishment 1 active, 2 inactive; another company's establishment | A branch with `establishmentId` 1; with 2; with the other company's | `201` with `establishmentCode` 1; `422 DIM_BRANCH_ESTABLISHMENT_INACTIVE`; `400 VALIDATION_FAILED` | `params.establishment` is 2; `REFERENCE_NOT_FOUND` on `establishmentId`; `establishmentId` on a cost centre is `UNKNOWN_FIELD`; the audit event's `after` holds `establishmentId` | api |
| TC-DIM-002-12 | Branch on screen | Region 04 selected | "Nueva sucursal", the code proposed under 04, pick a department, "Crear" | The branch under region 04 with its department | A code typed outside the region shows the error | e2e |

### UC-DIM-003: Change a value

**Goal:** The user corrects a value's name or its own fields, or makes it inactive or active again.

**Description:** Changes `name`, `active` and the kind's own fields (`owner`, `legacyCode`, `department`), and a branch's FEL establishment (`establishmentId`, `null` clears it; since slice 23a, BR-ORG-003). The code and a branch's region never change (BR-DIM-003, BR-ORG-001). An inactive value stays on the lines that carry it and can no longer be given to a new line (BR-JRN-013); an account that names it as a default keeps it, and the entry screen does not prefill it (BR-DIM-002).

| Field | Value |
|---|---|
| Primary Actor | Accounting user |
| Trigger | Edits a row and clicks "Guardar", or clicks "Inactivar" or "Reactivar" on it |

**Preconditions:** Permissions `dimension.read` and `dimension.update`.

**Postconditions (Success):** The value is changed, `version` one higher, `updatedAt` and `updatedBy` set; an `audit_event` `dimension.update` holds the code and the changed fields before and after.

**Rules:** BR-DIM-003, BR-ORG-001, BR-ORG-003, BR-APR-005

**Prototype:** `detail35` L10257, `saveItem35` L10271, `toggle35` L10272. Deliberate differences: the code and a branch's region cannot change even with no movement; a stale row is refused instead of overwritten; a permission and an audit event; a notice confirms.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Editar" on a row: the code (and a branch's region) shown read only with the note that it never changes, the name and the kind's fields editable, and the usage; changes them and clicks "Guardar". Or clicks "Inactivar" / "Reactivar" on the row |
| 2 | Web | Sends `PATCH /api/v1/dimensions/{kind}/{id}` with only the changed fields and `If-Match: "<version>"` |
| 3 | System | Reads the value under RLS and validates the body as in UC-DIM-002 step 3, plus `active` a boolean; `code`, `regionId` or a field of another kind gives `UNKNOWN_FIELD`. A branch that will be active on an establishment, newly named or kept through a reactivation, reads it `FOR SHARE` and checks it is active (E9) |
| 4 | System | In one transaction: updates the row where the id and the version match, raising the version, and inserts the `audit_event` `dimension.update` (`before` and `after` hold `code` and the changed fields, `establishmentId` among them) |
| 5 | System | Answers `200` with the value and the new `ETag` |
| 6 | Web | Refreshes the row and shows the saved notice |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `dimension.update`, whether or not the id exists |
| 2 | Web | A user without it sees no "Editar", "Inactivar" or "Reactivar" |

**E2: Stale version** (at Step 4) `VERSION_CONFLICT`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No row matches the id and the version. Answers `412` with `params.current` |
| 2 | Web | Says someone else changed the value, reloads the list and keeps the dialog's values to apply again |

**E3: The code or the region in the body** (at Step 3) [api] `VALIDATION_FAILED` (BR-DIM-003, BR-ORG-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `code` or `regionId` gives `UNKNOWN_FIELD`; nothing changes. The database refuses the change as well (TC-DIM-003-08) |

**E4: Invalid body** (at Step 3) [api] `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-DIM-002 E4; `active` that is not a boolean gives `INVALID_FORMAT`, and `null` gives `REQUIRED`, as for `name`. `owner`, `legacyCode` and `department` accept `null`, which clears them |

**E5: Value not found** (at Step 3) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The id does not exist, belongs to another tenant, is of another kind, or is not a UUID. Answers `404` |

**E6: Missing `If-Match`** (at Step 3) [api] `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `428` |

**E7: Missing or wrong XSRF header** (at Step 3) [api] `CSRF_TOKEN_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` |

**E8: Waited too long for a lock** (at Step 4) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Postings that carry the value hold it shared until they commit, so an inactivation waits for them (BR-JRN-013). Under a steady stream of postings on one value the wait can pass the database's lock timeout (5 seconds): nothing changes and the answer is `503` with `Retry-After: 1` |
| 2 | Web | Keeps the dialog open and offers "Reintentar" |

**E9: An inactive establishment** (at Step 3) `DIM_BRANCH_ESTABLISHMENT_INACTIVE` (BR-ORG-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The branch would be active on an inactive establishment: one newly named, or the one it keeps when it is reactivated. `422` with `params.establishment` (its code); nothing changes. An establishment's deactivation at the same moment holds it, so one waits for the other (UC-ORG-004 E3) |

**E10: Unknown establishment** (at Step 3) [api] `VALIDATION_FAILED` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-DIM-002 E10, for any establishment newly named, whether the branch ends active or not. An inactive branch may name an inactive establishment: BR-ORG-003 binds only an active branch |

#### Alternative Flows

**A1: Nothing changes** (at Step 4) [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The body is `{}` or repeats the stored values. Answers `200` with the value as it is: same `version`, no `audit_event`. The `If-Match` check still applies |

#### API Endpoint

`PATCH /api/v1/dimensions/{kind}/{id}`: synchronous, JSON merge patch. **`If-Match` required.** `Idempotency-Key` not used (guarded by the version).

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "1"`

```json
{ "name": "Ventas y mercadeo", "active": false }
```

**Sample Response** `200`, `ETag: "2"`: the value as in UC-DIM-001 with the new name, `active` false and `version` 2.

**Error codes:** `DIM_BRANCH_ESTABLISHMENT_INACTIVE` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-DIM-003-01 | Edit and inactivate on screen | User with `dimension.update`, cost centre 06 | Rename it, save; "Inactivar"; "Ver inactivos"; "Reactivar" | Notices; the row's name and state follow | The code is read only in the dialog | e2e |
| TC-DIM-003-02 | Partial update | Cost centre at version 1 | `{ "owner": "Finanzas" }` | `200`, `version` 2, `ETag: "2"` | Name and state unchanged; `updatedBy` the caller | api |
| TC-DIM-003-03 | Audit event | A branch | Change its name and department | `200` | One `audit_event` `dimension.update`, entity type `branch`, `before` and `after` holding `code`, `name` and `department` | api |
| TC-DIM-003-04 | Stale `If-Match` gives 412 | Value at version 2 | `If-Match: "1"` | `412 VERSION_CONFLICT` | `params.current` is 2; row unchanged; no audit event | api |
| TC-DIM-003-05 | Missing `If-Match` | A value | No header | `428 VERSION_REQUIRED` | | api |
| TC-DIM-003-06 | Code and region refused | A branch | `{ "code": "0102" }`; `{ "regionId": "<other>" }` | `400 VALIDATION_FAILED` | `UNKNOWN_FIELD` on `code`, then `regionId`; nothing changed | api |
| TC-DIM-003-07 | Invalid body | A project | `{ "active": "no", "name": null, "owner": "x" }` | `400 VALIDATION_FAILED` | `INVALID_FORMAT`, `REQUIRED`, `UNKNOWN_FIELD` | api |
| TC-DIM-003-08 | The database keeps codes | A region with a branch | `UPDATE` of the region's code, of the branch's code and of its region, as the owner role | The database refuses each | BR-DIM-003, BR-ORG-001 hold without the application | api |
| TC-DIM-003-09 | Nothing changes | Value at version 1 | `{}` | `200`, `version` 1 | No audit event | api |
| TC-DIM-003-10 | Not found, other kind, other tenant | A cost centre of tenant A | `PATCH` it under `business-lines`; as a user of B; a random id | `404 RESOURCE_NOT_FOUND` each time | A's row unchanged | api |
| TC-DIM-003-11 | No permission | User with `dimension.read` only | Valid `PATCH` | `403 AUTH_FORBIDDEN` | `params.permission` is `dimension.update` | api |
| TC-DIM-003-12 | Missing XSRF header | User with `dimension.update` | No header | `403 CSRF_TOKEN_INVALID` | | api |
| TC-DIM-003-14 | A branch's establishment set, cleared and refused | A branch with none; establishments 1 active, 2 inactive | Set 1; set `null`; set 2; an unknown id, alone and with `"active": false`; the branch inactive on 1, then 1 inactive, then `{ "active": true }`; the inactive branch set to 2 | `200`, `200`, `422`, `400`, `400`, `422`, `200` | `DIM_BRANCH_ESTABLISHMENT_INACTIVE` with `params.establishment`; `REFERENCE_NOT_FOUND` on `establishmentId`; the `dimension.update` events hold `establishmentId` before and after | api |
| TC-DIM-003-15 | A branch's FEL establishment on screen | A branch with none; the seeded establishment 1 | "Editar", "Establecimiento FEL", pick 1, "Guardar"; then "Sin establecimiento" | Notice; the column "Establecimiento FEL" shows 1, then "—" | Only active establishments are offered | e2e |
| TC-DIM-003-13 | A lock held too long | A posting holds the value shared and does not commit | `PATCH` `{ "active": false }` | After the lock timeout, `503 SERVICE_UNAVAILABLE` with `Retry-After: 1` | Nothing changed; the same request succeeds once the posting is done | api |

### UC-DIM-004: Delete a value nothing uses

**Goal:** The user removes a value created by mistake.

**Description:** Deletes a value that no journal line carries, that no account names as a default and, for a region, that has no branch (BR-DIM-001, BR-DIM-002). A value in use is made inactive instead (UC-DIM-003).

| Field | Value |
|---|---|
| Primary Actor | Accounting user |
| Trigger | Clicks "Eliminar" on a row and confirms |

**Preconditions:** Permissions `dimension.read` and `dimension.delete`.

**Postconditions (Success):** The value no longer exists; an `audit_event` `dimension.delete` (severity `WARNING`) holds its code, name and the kind's fields in `before`.

**Rules:** BR-DIM-001, BR-DIM-002, BR-APR-005

**Prototype:** `del35` L10273, `canDelete` L10257. Deliberate differences: a confirmation first; a value an account names as its default is refused too; a permission and an audit event.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Eliminar", offered on a row whose usage is 0 (a region: no branch); a dialog names the value and says it cannot be undone; confirms |
| 2 | Web | Sends `DELETE /api/v1/dimensions/{kind}/{id}` with `If-Match: "<version>"` |
| 3 | System | Reads the value under RLS, locked for the change, and checks the version |
| 4 | System | Checks that no journal line carries it, no account names it as a default and, for a region, no branch belongs to it (BR-DIM-001, BR-DIM-002) |
| 5 | System | In one transaction: deletes the row and inserts the `audit_event` `dimension.delete`. The foreign keys refuse the delete if a line was posted with the value meanwhile (E1) |
| 6 | System | Answers `204` |
| 7 | Web | Removes the row and shows the notice |

#### Error Flows

**E1: Used by journal lines** (at Step 4 or 5) `DIM_VALUE_IN_USE` (BR-DIM-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A line carries the value, in any state. Answers `409`; nothing changes |
| 2 | Web | Says it cannot be deleted because it has movements and offers "Inactivar" |

**E2: A region with branches** (at Step 4 or 5) `DIM_REGION_HAS_BRANCHES` (BR-DIM-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A branch belongs to the region, active or not. Answers `409` with `params.branches` (their number) |
| 2 | Web | Says the branches must be deleted first |

**E3: An account's default** (at Step 4) `DIM_VALUE_IS_ACCOUNT_DEFAULT` (BR-DIM-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An account names the value as its default cost centre, business line or project. Answers `409` with `params.account` (the code of the first such account) |
| 2 | Web | Says which account uses it as a default |

**E4: Stale version** (at Step 3) `VERSION_CONFLICT`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `412` with `params.current` |
| 2 | Web | Reloads the list |

**E5: Not found, missing `If-Match`, no permission, XSRF** (at Step 3) [api] `RESOURCE_NOT_FOUND`, `VERSION_REQUIRED`, `AUTH_FORBIDDEN`, `CSRF_TOKEN_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-DIM-003 E5, E6, E1 (with `params.permission` = `dimension.delete`) and E7 |

**E6: Waited too long for a lock** (at Step 3) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-DIM-003 E8: the delete waits for the postings that hold the value; past the lock timeout it answers `503` with `Retry-After: 1` and deletes nothing |

#### API Endpoint

`DELETE /api/v1/dimensions/{kind}/{id}`: synchronous. **`If-Match` required.** Answers `204` with no body.

**Headers Required:** `If-Match`, `X-XSRF-TOKEN`.

**Error codes:** `DIM_VALUE_IN_USE` (409), `DIM_REGION_HAS_BRANCHES` (409), `DIM_VALUE_IS_ACCOUNT_DEFAULT` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-DIM-004-01 | Delete on screen | A project with no line | "Eliminar", confirm | The row is gone; notice | Values with movements offer no "Eliminar" | e2e |
| TC-DIM-004-02 | Delete and its audit event | A business line with no line | `DELETE` with its version | `204` | The row is gone; one `audit_event` `dimension.delete`, severity `WARNING`, `before` holding `code`, `name`, `legacyCode` | api |
| TC-DIM-004-03 | Used by lines | A cost centre on one line of a voided entry | `DELETE` | `409 DIM_VALUE_IN_USE` | The row is there; no audit event | api |
| TC-DIM-004-04 | Region with branches | Region 04 with an inactive branch | `DELETE` the region | `409 DIM_REGION_HAS_BRANCHES` | `params.branches` is 1 | api |
| TC-DIM-004-05 | An account's default | Project 001 the default of `411010101` | `DELETE` the project | `409 DIM_VALUE_IS_ACCOUNT_DEFAULT` | `params.account` is `411010101` | api |
| TC-DIM-004-06 | Stale and missing `If-Match` | A value at version 2 | `If-Match: "1"`; no header | `412 VERSION_CONFLICT`; `428 VERSION_REQUIRED` | Row unchanged | api |
| TC-DIM-004-07 | A posting between the check and the delete | A cost centre with no line; a posting with it held open | `DELETE`, then let the posting commit | The delete waits, then `409 DIM_VALUE_IN_USE` | The foreign key decides; the line keeps its value | api |
| TC-DIM-004-08 | Not found and tenant isolation | A value of tenant A | `DELETE` as a user of B; a random id | `404 RESOURCE_NOT_FOUND` | A's row unchanged | api |
| TC-DIM-004-09 | No permission | User with `dimension.update` only | `DELETE` | `403 AUTH_FORBIDDEN` | `params.permission` is `dimension.delete` | api |
| TC-DIM-004-10 | A lock held too long | A posting holds the value shared and does not commit | `DELETE` | After the lock timeout, `503 SERVICE_UNAVAILABLE` | Nothing deleted | api |

---

## Implementation Status

The web leaves out the overview's print (deferred to a later reporting slice, with the other printed masters) and keeps the dimension pickers in the `ledger` area, their only user (`web/CLAUDE.md`: a piece moves to `widgets` when a second area needs it).

| UC | Status |
|---|---|
| UC-DIM-001 | Implemented (backend and web) |
| UC-DIM-002 | Implemented (backend and web) |
| UC-DIM-003 | Implemented (backend and web) |
| UC-DIM-004 | Implemented (backend and web) |

Slice 23a (2026-12-07): a branch's FEL establishment (`establishmentId`, BR-ORG-003) in UC-DIM-001..003, backend built with stage 1; the branch dialog's picker "Establecimiento FEL" and the branches' column of the same name built with stage 2 (TC-DIM-003-15).

## Error Codes Used

| Code | HTTP | Used by |
|---|---|---|
| `AUTH_FORBIDDEN` | 403 | UC-DIM-001..004 |
| `AUTH_UNAUTHENTICATED` | 401 | UC-DIM-001..004 |
| `CSRF_TOKEN_INVALID` | 403 | UC-DIM-002..004 |
| `DIM_BRANCH_CODE_NOT_UNDER_REGION` | 422 | UC-DIM-002 |
| `DIM_BRANCH_ESTABLISHMENT_INACTIVE` | 422 | UC-DIM-002, UC-DIM-003 |
| `DIM_CODE_TAKEN` | 409 | UC-DIM-002 |
| `DIM_REGION_HAS_BRANCHES` | 409 | UC-DIM-004 |
| `DIM_VALUE_IN_USE` | 409 | UC-DIM-004 |
| `DIM_VALUE_IS_ACCOUNT_DEFAULT` | 409 | UC-DIM-004 |
| `IDEMPOTENCY_IN_PROGRESS` | 409 | UC-DIM-002 |
| `IDEMPOTENCY_KEY_REUSED` | 422 | UC-DIM-002 |
| `PAGE_SIZE_INVALID` | 400 | UC-DIM-001 |
| `QUERY_PARAM_INVALID` | 400 | UC-DIM-001 |
| `RESOURCE_NOT_FOUND` | 404 | UC-DIM-001..004 |
| `SERVICE_UNAVAILABLE` | 503 | UC-DIM-003, UC-DIM-004 |
| `SORT_FIELD_INVALID` | 400 | UC-DIM-001 |
| `VALIDATION_FAILED` | 400 | UC-DIM-002, UC-DIM-003 |
| `VERSION_CONFLICT` | 412 | UC-DIM-003, UC-DIM-004 |
| `VERSION_REQUIRED` | 428 | UC-DIM-003, UC-DIM-004 |

## Permissions Summary

| Permission | Use cases | Profiles |
|---|---|---|
| `dimension.read` | UC-DIM-001; the pickers of UC-JRN-001 and UC-COA-004 | `ADMIN`, `CONTADOR`, `FIN_GER`, `AUDITOR` |
| `dimension.create` | UC-DIM-002 | `ADMIN` |
| `dimension.update` | UC-DIM-003 | `ADMIN` |
| `dimension.delete` | UC-DIM-004 | `ADMIN` |

Audit actions written by this module: `dimension.create`, `dimension.update` (INFO), `dimension.delete` (WARNING), with the kind's table as entity type (`region`, `branch`, `cost_center`, `business_line`, `project`).
