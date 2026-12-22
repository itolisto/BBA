### UC-AST-001: List asset classes, rates and accounts

**Goal:** The user sees the classes an asset can belong to, each with its annual rate and its three accounts.

**Description:** Every class of the company in code order, with its rate (basis points), its asset, accumulated depreciation and expense accounts, whether it is active, and how many assets it holds (`ACTIVO` ones). The classes are the nine own-property classes of the V41 chart, provisional until the accountant answers a-69 (BR-AST-001); nothing changes them from here. The web shows them as the master's panel "Parámetros de depreciación" and as the opening load's class list.

| Field | Value |
|---|---|
| Primary Actor | Asset reader |
| Trigger | Opens "Maestro de activos fijos" (the panel) or "Carga inicial" |

**Preconditions:** Permission `fixed_asset.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-AST-001

**Prototype:** "Parámetros de depreciación" (`assetView` L4237).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/fixed-asset-classes` |
| 2 | System | Reads the tenant's classes with their accounts and their `ACTIVO` asset count, in code order |
| 3 | System | Answers `200` with every class (unpaged) |
| 4 | Web | Shows "Clase", "Tasa anual" (`33.33 %`), "Cuenta de activo", "Cuenta de depreciación acumulada", "Cuenta de gasto por depreciación" (code and name), "Activos" (the master's tab "Clases y tasas"; the opening load lists the same classes); an inactive class is marked; the note "Tasas provisionales: pendientes de validar con la política contable y fiscal (a-69)" |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `fixed_asset.read` |
| 2 | Web | The menu group "Activos fijos" is hidden without it |

**E2: Invalid parameters** (at Step 2) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `active` not `true` or `false`, a parameter given twice, an unknown parameter (`page` and `size` included: the list is not paged): `400 QUERY_PARAM_INVALID` with `params.param`; a sort field outside the whitelist: `400 SORT_FIELD_INVALID` |

#### API Endpoint

`GET /api/v1/fixed-asset-classes`: synchronous. **Not paginated** (tens of classes at most). Filter whitelist: `active` (boolean). Sort: default `code` ascending; sortable `code`, `name` (with `-` for descending), the id last.

**Counts:** `assetCount` by `COUNT` per class over `fixed_asset_class_idx` (justified: tens of classes, hundreds of assets, read on two screens).

**Sample Response** `200`, shortened to one item

```json
{
  "items": [
    { "id": "0193e2a0-…", "code": "COMP", "name": "Equipo de computación", "rateBp": 3333,
      "assetAccount": { "id": "…", "code": "121010103", "name": "Equipo de Computación" },
      "accumulatedAccount": { "id": "…", "code": "121010187", "name": "Depreciación acumulada Eq. de Compu. en prop." },
      "expenseAccount": { "id": "…", "code": "612010146", "name": "Depreciación de Equipo de Computación" },
      "active": true, "assetCount": 1, "version": 1 }
  ],
  "page": { "size": 9, "hasNext": false }
}
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-AST-001-01 | The classes on screen | The seeded classes of the first demo company; the accountant | Open "Maestro de activos fijos" | The panel "Parámetros de depreciación" lists the nine classes with their rates and accounts | "Equipo de computación" shows `33.33 %` and 121010103 | e2e |
| TC-AST-001-02 | Body and order | The nine classes; an `ACTIVO` and an `ANULADO` asset of COMP | `GET` | `200`, nine items in code order (CAM, COMP, HERR, INM, LAV, MOB, MOTO, OTR, VEH) | Each with its three accounts' code and name and `rateBp`; COMP `assetCount` 1 (the `ANULADO` one not counted); `page.hasNext` false | api |
| TC-AST-001-03 | Filter and sort | One class made inactive as the owner role | `?active=false`; `?sort=-name`; `?sort=rate`; `?page=2`; `?active=si` | The inactive class only; names descending; `400 SORT_FIELD_INVALID`; `400 QUERY_PARAM_INVALID` (`page`); `400 QUERY_PARAM_INVALID` (`active`) | | api |
| TC-AST-001-04 | The class guard (BR-AST-001) | As the owner role | Insert a class on an inactive account; on a group account; a second class on COMP's asset account; one with two equal accounts; with an `ACTIVO` asset of COMP at 3000, change COMP's asset account, lower its rate to 2500, set it to 3000 | Each refused by the database but the last | The guard's and the constraints' messages | api |
| TC-AST-001-05 | No permission | A user without `fixed_asset.read` | `GET` | `403 AUTH_FORBIDDEN` | `params.permission` is `fixed_asset.read` | api |
| TC-AST-001-06 | Tenant isolation | Classes in tenants A and B | `GET` as a user of B | Only B's classes | A's ids do not show | api |
