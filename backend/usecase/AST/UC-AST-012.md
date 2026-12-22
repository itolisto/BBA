### UC-AST-012: List movements: the tray and the history

**Goal:** Who authorises sees the movements waiting for them; anyone who reads assets sees the history.

**Description:** The company's movements with their asset, kind, status, origin, destination, who requested and decided them and when, filtered and paged; the screen "Traslados y bajas" shows the tab "Por autorizar" (`status=PENDIENTE`) and the tab "Historial". Since stage 2 a write-off's row carries its cause, day, reference and, once approved, its amounts and entry (`writeOff`), its void (`voidReason`, `voidedBy`, `voidedAt`) and whether the session may void it now (`mayVoid`: an approved write-off, a holder of `fixed_asset.move` who is not its requester, UC-AST-015). Each row says whether the session may decide it now (`mayDecide`) and, for a waiting movement it may not, why (`barredReason`: `REQUESTER`, the requester, BR-APR-002; `PERMISSION`, without `fixed_asset.move`), so the screen shows the action disabled with the reason (as UC-PUR-002). There is no separate page of a movement: the row carries everything, and an asset's page lists its own (UC-AST-003).

| Field | Value |
|---|---|
| Primary Actor | Asset reader |
| Trigger | Opens "Traslados y bajas", changes tab, filters or pages |

**Preconditions:** Permission `fixed_asset.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-AST-016, BR-APR-002

**Prototype:** V231 L21623 ("historial"; no list in the prototype).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Traslados y bajas" (the tab "Por autorizar" by default) |
| 2 | Web | Sends `GET /api/v1/fixed-asset-movements?status=PENDIENTE` |
| 3 | System | Reads the page of the tenant's movements matching the filters, in the sort asked, with the total count, each with its asset's code and description, the dimension values' codes and names and the people's names |
| 4 | System | Answers `200` with the page; `mayDecide` and `barredReason` from the session |
| 5 | Web | Rows "Código", "Activo" (the asset's code opens it, its description under it), "Tipo", "Origen", "Detalle" (the destination of a transfer with its custodian; a write-off's cause, day, reference and, once approved, its book value and entry), "Solicitado por" (with the request's date and time), "Estado" (with who decided and when, and a rejection's or a void's reason), with "Aprobar" and "Rechazar" when `mayDecide`, else disabled with the reason ("Usted solicitó este movimiento"); in "Historial", "Anular baja" on an approved write-off when `mayVoid`, else disabled with the reason; an empty state "No hay movimientos por autorizar." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `fixed_asset.read` |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `kind` or `status` outside their values, an id or a date that does not parse, `to` before `from`, a single-valued parameter twice, `page` or `size` out of range, an unknown parameter: `400 QUERY_PARAM_INVALID` with `params.param`; a sort field outside the whitelist: `400 SORT_FIELD_INVALID` |

#### Alternative Flows

**A1: The history and its filters** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Historial": every status, filtered by "Tipo", "Estado", "Sucursal" (origin or destination, with `dimension.read`) and the request's dates |
| 2 | Web | Sends the filters; the page goes back to 1 |

#### API Endpoint

`GET /api/v1/fixed-asset-movements`: synchronous. **Offset pagination** (`page`, `size` up to 200, default 50) with `page.total`. Filter whitelist: `kind` (repeatable: `TRASLADO`, `BAJA` since stage 2), `status` (repeatable: `PENDIENTE`, `APROBADO`, `RECHAZADO`, `ANULADO` since stage 2), `assetId`, `branchId` (the origin's or the destination's), `from` and `to` (the request's business date, America/Guatemala). Sort: default `requestedAt` descending; sortable `requestedAt`, `code`, each with `-`, the id last in the last key's direction. Indexes: `fixed_asset_movement_requested_idx` (the default sort and the dates), `fixed_asset_movement_asset_idx`, `fixed_asset_movement_from_branch_idx` and `fixed_asset_movement_to_branch_idx`, `fixed_asset_movement_code_uq`.

**Counts:** `page.total` by `COUNT` with the same filters (a company records tens of movements a year; the tray shows its count).

**Sample Response** `200`: `{ "items": [ the movement as UC-AST-011 answers it ], "page": { "size": 50, "hasNext": false, "total": 1 } }`.

**Error codes:** `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `AUTH_FORBIDDEN` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-AST-012-01 | The default order and who may decide | Two waiting transfers by the requester, five minutes apart | `GET` as another holder, as the requester, as a reader; two more requested at one time; `sort=code`; one approved, `status=APROBADO` as the requester | The newest first, `mayDecide` true; `false` with `REQUESTER`; `false` with `PERMISSION`; the larger id first; by code; `mayDecide` false and no `barredReason` | `page.total` 2 | api |
| TC-AST-012-02 | Filters | Transfers from 0101 and 0201 to 0201, one rejected | `status`, `status` twice with `kind`, `assetId`, `branchId` each branch, `from` and `to`; invalid `status`, `kind`, `assetId`, `from`, and `to` before `from` | The matching rows each; `400 QUERY_PARAM_INVALID` with the parameter | The rejected row with its `rejectReason` | api |
| TC-AST-012-03 | An invalid sort field | none | `sort=reason` | `400 SORT_FIELD_INVALID` | | api |
| TC-AST-012-04 | Tenant isolation | Company A's movement | `GET` as company B; `assetId` A's asset | None; none | | api |
| TC-AST-012-05 | The tray on screen | A transfer requested by the accountant | As the finance manager open "Traslados y bajas"; as the accountant | The row with "Aprobar" and "Rechazar"; the same row with both disabled, "Usted solicitó este movimiento" | | e2e |
