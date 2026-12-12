### UC-AST-003: View an asset

**Goal:** The user sees one asset in full: its data, its class's accounts, its book value and its depreciation month by month.

**Description:** The asset with everything UC-AST-002 lists, plus its reference, its rate, the class's three accounts, its start month, the opening amounts (`openingAccumulated`, `depreciatedThrough`), its first month to depreciate (`null` when fully depreciated), who loaded and last changed it, and for an `ANULADO` asset the reason, who and when. `depreciation` lists the asset's live depreciation by month, oldest first, each with its amount, its run and the run's entry (id and number `DEP-…`; since stage 4). Since stage 2 an invoice asset carries `invoice`: its supplier invoice's id, number (`CMP-…`), line number, DTE series and number and the supplier's name as the invoice copied it (`null` for an opening asset), shown to every holder of `fixed_asset.read` whether or not they read supplier invoices (the user's decision 2026-12-08, as built: the asset's origin is part of its record; the link to the invoice's page is offered only to who reads invoices); a `PENDIENTE` asset has no `branch`, `costCenter`, `startMonth` nor `firstMonth`. The book value is the cost less the accumulated depreciation at today (BR-AST-012).

| Field | Value |
|---|---|
| Primary Actor | Asset reader |
| Trigger | Clicks an asset on the master or the location view |

**Preconditions:** Permission `fixed_asset.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-AST-005, BR-AST-012, BR-AST-016

**Revision 19b stage 1 (BR-AST-016):** the asset also carries `pendingMovement` (as UC-AST-002) and `movements`, its movements newest first, each as UC-AST-012 answers it (`mayDecide` and `barredReason` for the session), so the page shows the section "Movimientos" and, for a waiting one, its decision.

**Prototype:** none in V136's winning screens; `controlAssetDetail` (L3528, unreachable) showed the class, invoice, cost, rate, posted depreciation and the history "Mes | Partida | Depreciación".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/fixed-assets/{id}` |
| 2 | System | Reads the asset under RLS with its class, accounts and dimension values, its live depreciation lines with their runs' entries, and the names of who created, changed or voided it |
| 3 | System | Answers `200` with the asset and its `ETag` |
| 4 | Web | Shows the asset's page: "Datos del activo" (code, previous code, description, serial, custodian, reference, class and rate, branch, cost centre, business line, origin "Carga inicial"), "Valores" (cost, accumulated depreciation, book value; the opening amount "depreciado hasta {mes}"; the start month and the first month to depreciate), "Cuentas" (the class's three), "Depreciación mensual" (month, entry, amount; when empty "Aún no se ha generado depreciación para este activo."), and for its holder the actions "Editar" and "Anular carga" (UC-AST-005) |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `fixed_asset.read` |

**E2: Not found** (at Step 2) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The id does not exist, belongs to another tenant, or is not a UUID: `404` |

#### API Endpoint

`GET /api/v1/fixed-assets/{id}`: synchronous; `ETag` with the version.

**Sample Response** `200`, `ETag: "1"`

```json
{ "id": "0193e2a0-…", "code": "AF-2026-000002", "previousCode": "ANT-0002", "description": "Servidor de archivos Dell PowerEdge",
  "serial": "SN7Q2K9", "custodian": "Tecnología", "origin": "CARGA_INICIAL", "reference": "FAC 33-0912", "status": "ACTIVO",
  "class": { "id": "…", "code": "COMP", "name": "Equipo de computación", "rateBp": 3333 }, "rateBp": 3333,
  "assetAccount": { "id": "…", "code": "121010103", "name": "Equipo de Computación" },
  "accumulatedAccount": { "id": "…", "code": "121010187", "name": "Depreciación acumulada Eq. de Compu. en prop." },
  "expenseAccount": { "id": "…", "code": "612010146", "name": "Depreciación de Equipo de Computación" },
  "branch": { "id": "…", "code": "0101", "name": "ASTRA Zona 12" }, "costCenter": { "id": "…", "code": "06", "name": "Tecnología" },
  "businessLine": null, "acquisitionDate": "2024-06-20", "startMonth": "2024-07", "cost": 4200000,
  "openingAccumulated": 2099790, "depreciatedThrough": "2025-12", "firstMonth": "2026-01",
  "accumulated": 2099790, "bookValue": 2100210, "depreciation": [],
  "voidReason": null, "voidedAt": null, "voidedBy": null, "voidedByName": null,
  "createdAt": "2026-12-07T15:00:00Z", "createdBy": "…", "createdByName": "Contador Demo",
  "updatedAt": "2026-12-07T15:00:00Z", "updatedBy": "…", "version": 1 }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-AST-003-01 | The asset's page | The seeded server (ANT-0002) | Open it from the master | Its data, values, accounts and the empty monthly depreciation | Book value Q21,002.10; "depreciado hasta 12/2025" | e2e |
| TC-AST-003-02 | Body | An opening asset with an opening amount, and a fully depreciated one | `GET` each | `200`, `ETag: "1"` | Every field of the sample; `firstMonth` the month after `depreciatedThrough`, and `null` for the fully depreciated one; an asset without opening amount has `firstMonth` its start month; `depreciation` empty | api |
| TC-AST-003-03 | Not found | none | A random UUID; `abc` | `404 RESOURCE_NOT_FOUND` each | | api |
| TC-AST-003-04 | No permission and tenant isolation | Tenants A and B | `GET` A's asset as B; as a user of A without `fixed_asset.read` | `404 RESOURCE_NOT_FOUND`; `403 AUTH_FORBIDDEN` | | api |
| TC-AST-003-06 | Its depreciation (stage 4) | An asset depreciated for June | `GET` | `depreciation` with June, its amount and `entryNumber` `DEP-2026-000001`; `accumulated` and `bookValue` count it; after the run's void, empty again | Covered by TC-AST-007-01 and TC-AST-009-01 | api |
| TC-AST-003-07 | The months on screen (stage 4) | January 2026 generated for the seeded assets (UC-AST-007) | Open ANT-0002's page; its month's entry; the entry's document | One row "01/2026" with the entry `DEP-…`; the note that its figures are frozen and no "Anular" (UC-AST-005 E12); the entry's page; "Depreciación" | The finance manager voids the run afterwards | e2e |
| TC-AST-003-08 | Its movements (slice 19b) | An asset with a waiting transfer; another with none | `GET` as another holder of `fixed_asset.move`; approve the transfer; `GET` as a reader; `GET` the other | `pendingMovement` the transfer, `movements` one row with `mayDecide` true; then no `pendingMovement`, the asset at 0201, the movement `APROBADO` with its `effectiveDate`; `movements` empty | | api |
| TC-AST-003-05 | An invoice asset (stage 2) | A pending asset of a posted invoice | `GET` | `200` with `status` `PENDIENTE`, `invoice` (number `CMP-2026-000001`, `lineNo`, `supplierName`), no `startMonth` nor `firstMonth`, the line's description | Covered by TC-AST-004-02 | api |
