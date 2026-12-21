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
| UC-DIM-005 | Look up dimension values for a form's pickers | `GET /api/v1/dimension-lookup/{kind}` | `dimension.lookup` or `dimension.read` (decided by the service) | BR-AUTH-017, BR-DIM-002, BR-ORG-001, BR-APR-005 |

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

- [UC-DIM-001: List the values of one kind](DIM/UC-DIM-001.md)

- [UC-DIM-002: Create a value](DIM/UC-DIM-002.md)

- [UC-DIM-003: Change a value](DIM/UC-DIM-003.md)

- [UC-DIM-004: Delete a value nothing uses](DIM/UC-DIM-004.md)

- [UC-DIM-005: Look up dimension values for a form's pickers](DIM/UC-DIM-005.md)

## Implementation Status

The web leaves out the overview's print (deferred to a later reporting slice, with the other printed masters) and keeps the dimension pickers in the `ledger` area, their only user (`web/CLAUDE.md`: a piece moves to `widgets` when a second area needs it).

| UC | Status |
|---|---|
| UC-DIM-001 | Implemented (backend and web); 2026-12-21 (BR-AUTH-017): a holder of `dimension.lookup` alone answers `403` with `dimension.read`; TC-DIM-001-14 (`DimensionApiTest`) |
| UC-DIM-002 | Implemented (backend and web) |
| UC-DIM-003 | Implemented (backend and web) |
| UC-DIM-004 | Implemented (backend and web) |
| UC-DIM-005 | Implemented (backend and web) 2026-12-21 (BR-AUTH-017, register GEN-8): `org.dim`'s `DimensionLookupController`/`DimensionLookupService`, `GET /api/v1/dimension-lookup/{kind}`; web: `loadDimensionOptions` of `widgets` reads it, so every picker and branch filter does; TC-DIM-005-01..05 in `DimensionLookupApiTest` |

Slice 23a (2026-12-07): a branch's FEL establishment (`establishmentId`, BR-ORG-003) in UC-DIM-001..003, backend built with stage 1; the branch dialog's picker "Establecimiento FEL" and the branches' column of the same name built with stage 2 (TC-DIM-003-15).

## Error Codes Used

| Code | HTTP | Used by |
|---|---|---|
| `AUTH_FORBIDDEN` | 403 | UC-DIM-001..005 |
| `AUTH_UNAUTHENTICATED` | 401 | UC-DIM-001..005 |
| `CSRF_TOKEN_INVALID` | 403 | UC-DIM-002..004 |
| `DIM_BRANCH_CODE_NOT_UNDER_REGION` | 422 | UC-DIM-002 |
| `DIM_BRANCH_ESTABLISHMENT_INACTIVE` | 422 | UC-DIM-002, UC-DIM-003 |
| `DIM_CODE_TAKEN` | 409 | UC-DIM-002 |
| `DIM_REGION_HAS_BRANCHES` | 409 | UC-DIM-004 |
| `DIM_VALUE_IN_USE` | 409 | UC-DIM-004 |
| `DIM_VALUE_IS_ACCOUNT_DEFAULT` | 409 | UC-DIM-004 |
| `IDEMPOTENCY_IN_PROGRESS` | 409 | UC-DIM-002 |
| `IDEMPOTENCY_KEY_REUSED` | 422 | UC-DIM-002 |
| `PAGE_SIZE_INVALID` | 400 | UC-DIM-001, UC-DIM-005 |
| `QUERY_PARAM_INVALID` | 400 | UC-DIM-001, UC-DIM-005 |
| `RESOURCE_NOT_FOUND` | 404 | UC-DIM-001..005 |
| `SERVICE_UNAVAILABLE` | 503 | UC-DIM-003, UC-DIM-004 |
| `SORT_FIELD_INVALID` | 400 | UC-DIM-001, UC-DIM-005 |
| `VALIDATION_FAILED` | 400 | UC-DIM-002, UC-DIM-003 |
| `VERSION_CONFLICT` | 412 | UC-DIM-003, UC-DIM-004 |
| `VERSION_REQUIRED` | 428 | UC-DIM-003, UC-DIM-004 |

## Permissions Summary

| Permission | Use cases | Profiles |
|---|---|---|
| `dimension.read` | UC-DIM-001; also opens UC-DIM-005 | `ADMIN`, `CONTADOR`, `FIN_GER`, `AUDITOR`, and the profiles `PERMISSIONS.md` lists; no longer `CAJERO` nor `SUPERVISOR_TIENDA` (2026-12-21) |
| `dimension.lookup` | UC-DIM-005; the pickers of the forms (UC-JRN-001, UC-COA-004, the counter, the cash dialogs, the adjustment form) | `ADMIN` (every code), `CAJERO`, `SUPERVISOR_TIENDA` (user decision 2026-12-21) |
| `dimension.create` | UC-DIM-002 | `ADMIN` |
| `dimension.update` | UC-DIM-003 | `ADMIN` |
| `dimension.delete` | UC-DIM-004 | `ADMIN` |

Audit actions written by this module: `dimension.create`, `dimension.update` (INFO), `dimension.delete` (WARNING), with the kind's table as entity type (`region`, `branch`, `cost_center`, `business_line`, `project`).
