### UC-AST-002: List assets: the master and the location view

**Goal:** The user finds an asset and sees where each asset is.

**Description:** The company's assets with their class, location (branch and cost centre), cost, accumulated depreciation and book value, filtered and paged. The master ("Maestro de activos fijos") sorts them by code; the location view ("Existencias por ubicación") sorts them by branch code, then cost centre code, then asset code (`sort=location`) and groups them on screen. The accumulated depreciation is the opening amount (and, from stage 4, the live depreciation): computed, never stored. An asset `ANULADO` (a mistaken opening asset, BR-AST-008, or an invoice asset whose invoice was voided, BR-AST-013) is listed only when asked for. Since stage 2 an invoice asset is listed from its invoice's posting as `PENDIENTE` (the tab "Por completar", `status=PENDIENTE`), with `branch`, `costCenter` and `businessLine` `null` until it is completed (BR-AST-005, BR-AST-006); `invoiceId` lists one invoice's assets (the invoice's page links its asset lines to them). The `location` sort puts the pending assets, which have no location, last ascending (PostgreSQL's nulls order).

| Field | Value |
|---|---|
| Primary Actor | Asset reader |
| Trigger | Opens "Maestro de activos fijos" or "Existencias por ubicación", searches, filters, sorts or pages |

**Preconditions:** Permission `fixed_asset.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-AST-005, BR-AST-012, BR-AST-016

**Prototype:** `assetView` L4237 (the master's table), `existenciasAF63` L13489 (the location view).

**Revision 19b stage 1 (BR-AST-016):** each row carries `pendingMovement` (its waiting movement's `id`, `code` and `kind`, else `null`), read by a join on `fixed_asset_movement_pending_uq`, so the master marks an asset that waits for a transfer.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the master (the status "Activos" by default) or the location view |
| 2 | Web | Sends `GET /api/v1/fixed-assets?status=ACTIVO` (the location view adds `sort=location`) |
| 3 | System | Reads the page of the tenant's assets matching the filters, in the sort asked, with the total count |
| 4 | System | Answers `200` with the page |
| 5 | Web | The master (tab "Activos") shows "Código" (an imported asset's previous code under it), "Activo" (with the branch below), "Clase", "Fecha de adquisición", "Costo", "Dep. acumulada", "Valor en libros", "Estado"; its tab "Por completar" (`status=PENDIENTE`) shows "Código", "Activo", "Clase", "Fecha de adquisición", "Costo" and a "Completar" action instead of the state; the location view groups the rows under "Sucursal · Centro de costo" headings with "Código", "Activo", "Clase", "Custodio", "Estado"; the tabs and the views show "{n} activos" and an empty state "No hay activos registrados con estos filtros." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `fixed_asset.read` |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `q` over 50 characters or holding a control character, `status` outside `PENDIENTE`, `ACTIVO`, `ANULADO`, `BAJA` (slice 19b stage 2), an id that is not a UUID, a single-valued parameter given twice, `page` or `size` out of range, an unknown parameter: `400 QUERY_PARAM_INVALID` with `params.param`; a sort field outside the whitelist: `400 SORT_FIELD_INVALID` |

#### Alternative Flows

**A1: Search and filters** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Types in "Buscar" (code, previous code, description, serial or custodian, accents and case ignored), picks a class, a branch, a cost centre (the last two only with `dimension.read`, whose lists they read) or "Anulados" |
| 2 | Web | Sends the filters; the page goes back to 1 |

#### API Endpoint

`GET /api/v1/fixed-assets`: synchronous. **Offset pagination** (`page`, `size` up to 200, default 50) with `page.total`. Filter whitelist: `q` (text, at most 50), `status` (repeatable: `PENDIENTE`, `ACTIVO`, `ANULADO`; none means every status, `BAJA` since slice 19b stage 2, its `disposedOn` on the row and the page), `classId`, `branchId`, `costCenterId`, `invoiceId` (each one id; `invoiceId` reads `fixed_asset_invoice_idx`). Sort: default `code` ascending; sortable `code`, `acquisitionDate`, `location` (branch code, cost centre code, asset code), each with `-` for descending, the id last. Indexes: `fixed_asset_code_uq`, `fixed_asset_acquisition_idx`, `fixed_asset_branch_idx`, `fixed_asset_class_idx`, `fixed_asset_cost_center_idx`; the text search scans the tenant's rows (hundreds).

**Counts:** `page.total` by `COUNT` with the same filters (justified: hundreds of assets per company, the screens show the count).

**Sample Response** `200`

```json
{
  "items": [
    { "id": "0193e2a0-…", "code": "AF-2026-000001", "previousCode": "ANT-0001", "description": "Pick-up Toyota Hilux 2023",
      "serial": "MR0FB8CD5P0123456", "custodian": "Gerencia de operaciones", "origin": "CARGA_INICIAL", "status": "ACTIVO",
      "class": { "id": "…", "code": "VEH", "name": "Vehículos" },
      "branch": { "id": "…", "code": "0101", "name": "ASTRA Zona 12" },
      "costCenter": { "id": "…", "code": "03", "name": "Operaciones" },
      "businessLine": { "id": "…", "code": "01", "name": "Transporte" },
      "acquisitionDate": "2023-03-15", "cost": 28500000, "accumulated": 15675000, "bookValue": 12825000, "version": 1 }
  ],
  "page": { "size": 50, "hasNext": false, "total": 1 }
}
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-AST-002-01 | The master on screen | The three seeded opening assets of the first demo company; the accountant | Open "Maestro de activos fijos"; search "hilux" | The three assets with their book value; then the Hilux alone | The count reads "3 activos", then "1 activo" | e2e |
| TC-AST-002-02 | The location view on screen | The seeded assets | Open "Existencias por ubicación" | Rows grouped under "0101 ASTRA Zona 12 · 03 Operaciones" and the others, in branch then cost centre order | | e2e |
| TC-AST-002-03 | Body and default order | Three assets, one `ANULADO` | `GET` | `200`, the three in code order with `page.total` 3 | `accumulated` the opening amount, `bookValue` cost less it; `class`, `branch`, `costCenter` with code and name; `businessLine` `null` when none | api |
| TC-AST-002-04 | Filters | Assets of two classes, branches and cost centres, one `ANULADO` | `status=ACTIVO`; `status=ACTIVO&status=ANULADO`; `classId`; `branchId`; `costCenterId`; `q` with an accentless word of a description, a serial, a previous code and a custodian | Each answers only the matching assets, `page.total` with them | A `%` in `q` matches only itself | api |
| TC-AST-002-05 | Sorts | Assets at two branches with ties on branch and cost centre | `sort=location`; `sort=-acquisitionDate`; `sort=cost` | Branch code, cost centre code, then code; acquisition dates descending, the id last on a tie; `400 SORT_FIELD_INVALID` | | api |
| TC-AST-002-06 | Paging | Five assets | `size=2` pages 1 to 3 | 2, 2, 1 items; `hasNext` true, true, false; `total` 5 each time | No asset repeated or skipped | api |
| TC-AST-002-07 | Invalid parameters | none | `status=PERDIDO`; `classId=x`; `q` of 51 characters; `branchId` twice; `size=500`; `foo=1` | `400 QUERY_PARAM_INVALID` with `params.param` each | | api |
| TC-AST-002-08 | No permission | A user without `fixed_asset.read` | `GET` | `403 AUTH_FORBIDDEN` | `params.permission` is `fixed_asset.read` | api |
| TC-AST-002-09 | Tenant isolation | Assets in tenants A and B | `GET` as B; `GET ?classId=` A's class as B | Only B's assets; none | | api |
| TC-AST-002-11 | An asset's waiting movement (slice 19b) | Two assets, one with a waiting transfer | `GET ?sort=code` | The first with `pendingMovement` (id, `MAF-2026-000001`, `TRASLADO`), the second `null` | | api |
| TC-AST-002-10 | Pending assets and an invoice's assets (stage 2) | An invoice with an asset line of three units | `status=PENDIENTE`; `invoiceId` the invoice; `invoiceId` a random id; `invoiceId=x` | The three, `origin` `FACTURA`, no `branch` nor `costCenter`; the three; none; `400 QUERY_PARAM_INVALID` | Covered by TC-AST-004-02 | api |
