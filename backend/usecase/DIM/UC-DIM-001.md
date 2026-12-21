### UC-DIM-001: List the values of one kind

**Goal:** The user sees the regions and branches, cost centres, business lines or projects of the company, and how much each is used.

**Description:** Returns one kind's values, in code order by default, with their usage. The screen has five tabs: "Estructura" (the overview: counts of each kind and the regions with their branches, read from the lists of regions and branches), "Regiones y sucursales", "Centros de costo", "Líneas de negocio" and "Proyectos". The entry screen and the account card read the same lists for their pickers (UC-JRN-001, UC-COA-004).

| Field | Value |
|---|---|
| Primary Actor | Accounting user |
| Trigger | Opens Organización, Dimensiones, or changes the tab, the search or the filter |

**Preconditions:** Permission `dimension.read`. **2026-12-21 (BR-AUTH-017):** a holder of `dimension.lookup` alone (`CAJERO`, `SUPERVISOR_TIENDA`) gets `403 AUTH_FORBIDDEN` here with `params.permission` `dimension.read`: the forms' pickers read UC-DIM-005, so the "pickers of other screens" of A3 and of the Description now send that one, with its own active-only filter.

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
| TC-DIM-001-14 | A lookup-only holder does not read the dimension screen's endpoint (BR-AUTH-017, 2026-12-21) | The cashier (`dimension.lookup`, no `dimension.read`) | `GET /dimensions/branches`; `GET /dimensions/regions` | `403 AUTH_FORBIDDEN` on each | `params.permission` is `dimension.read`; both answer `200` for a holder of `dimension.read`; `GET /dimension-lookup/branches` answers `200` to the cashier (UC-DIM-005) | api |
| TC-DIM-001-12 | Read only for a reader | The auditor (`dimension.read` only) | Open the dimensions screen and its cost centres tab | The overview and the values | No "Nuevo", "Editar", "Inactivar" or "Eliminar" anywhere | e2e |
