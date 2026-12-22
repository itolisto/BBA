### UC-INV-030: List stock adjustments

**Goal:** The user follows the company's stock adjustments and finds those waiting for approval.

**Description:** Returns the company's adjustments, newest first by default, with their reason, branch, status, who requested and who decided them. The screen "Ajustes de inventario" shows V231's four tiles (Entradas, Salidas, Autorizaciones, Historial) as filters of one table: entries are the reasons that bring stock in (and `CAMBIO_PROVEEDOR`), exits those that take it out (and `CAMBIO_PROVEEDOR`), authorisations the `PENDIENTE` ones, history every one. A pending row offers "Aprobar" and "Rechazar" to a holder of `stock_adjustment.approve` (disabled with the reason "Usted solicitó este ajuste" for the requester). The screen replaces the rail's greyed placeholder `stock-adjustments` ("Próximamente", Inventarios) under the same id, never a second entry, and is the navy workspace of ADR-0024 ("W", which names the stock adjustments), routed with the rail, the side menu kept (the user's decision, 2026-12-08: the boards stay the only full-screen pages, ADR-0024 1d a), though V231 opens the adjustments full screen.

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens Inventarios, Ajustes de inventario; searches or filters |

**Preconditions:** Permission `stock_adjustment.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-INV-030, BR-APR-005, BR-APR-008

**Revision UX-19 (designed 2026-12-21; the user's decision UX-19, "show, marked"; BR-APR-008; backend built 2026-12-21 (track `api-queues`), web adoption pending; provisional on the field's name and shape, Claude's recommendation, user pre-authorised 2026-12-21):** each item also answers `barred`: `null` when the session may act on it or it is not waiting for a decision the session holds the permission for, else `{ "role": "SUBMITTER" | "EDITOR" | "VALIDATOR" }`, the role BR-APR-002 bars the user as on that item's open round. The web shows the row marked ("Usted lo registró", "Usted lo modificó" or "Usted lo revisó") with no action; the server refuses the action as before. No parameter, filter or error changes.

**Prototype:** V231 "Ajustes de inventario" (its tiles and lists, `astra-inv-adjust` ~L27562). Deliberate differences: the V231 parity notes of the list (the number by year, stock on the approval's date, no self-approval).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Ajustes de inventario" |
| 2 | Web | Sends `GET /api/v1/stock-adjustments` |
| 3 | System | Validates the parameters; reads the tenant's adjustments with the filters, ordered, one page plus one row, the count, the branches and people; values only for a caller who may see them (above) |
| 4 | System | Answers `200` with the page and `total` |
| 5 | Web | Shows four tiles that count and filter the table ("Entradas", "Salidas", "Por aprobar" ("En espera de aprobación" for who cannot approve) and "Todos"; a tile pressed again removes its filter), then the table (Folio, Fecha, Sucursal, Motivo (with the supplier or the count's reference under it), Líneas, Estado (with who decided and when, and a rejection's reason), Solicitó, Valor ("Entradas" and "Salidas" separately), Acciones); a pending row offers "Aprobar" and "Rechazar" for `stock_adjustment.approve`, for its requester disabled with "Usted solicitó este ajuste" |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `stock_adjustment.read` |
| 2 | Web | The menu entry is hidden for a user without it |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown parameter, a `status`, `reason` or `direction` outside its values, a `branchId` that is not a UUID, a date that does not parse or `from` after `to`, `q` over 50 characters: `400 QUERY_PARAM_INVALID` with `params.param`. A sort field outside the whitelist: `400 SORT_FIELD_INVALID`. A `size` above 200: `400 PAGE_SIZE_INVALID` |

#### Alternative Flows

**A1: Filters** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends any of `q`, `status` (repeatable), `reason` (repeatable), `direction` (`ENTRADA` keeps the reasons with entry lines, `SALIDA` those with exit lines), `branchId`, `from`, `to` (on `requestedOn`) |
| 2 | System | Keeps the adjustments whose number, count reference or a line's product code or name contain `q` (ignoring case and accents) and that match every other filter |

#### API Endpoint

`GET /api/v1/stock-adjustments`: synchronous. **Offset pagination** (`page`, `size` up to 200). Filter whitelist as A1. Sortable fields: `number`, `requestedOn`; default `number` descending, the id last (`number` is unique per tenant; `requestedOn` by `(tenant_id, requested_on, id)`; the status filter by `(tenant_id, status, number)`).

Item: `id`, `number`, `requestedOn`, `branch` `{ id, code, name, active }`, `costCenter` `{ id, code, name }` or `null`, `reason`, `supplier` `{ id, code, name }` or `null` (`null` also without `supplier.read`), `countReference`, `lineCount`, `status`, `valueIn`, `valueOut` (cents; `null` while pending and for a caller who may not see values), `requestedBy` `{ id, name }`, `decidedBy` `{ id, name }` (null while pending), `decidedAt`, `appliedOn`, `rejectionReason`, `entry` `{ id, number }` (null unless applied; `null` also without `journal.read`), `version`, `createdAt`, `updatedAt`.

**Sample Response** `200`, shortened to one item

```json
{ "items": [ { "id": "0193c1a0-2b00-7a10-8c01-000000000a01", "number": "AJI-2026-000001", "requestedOn": "2026-12-09",
               "branch": { "id": "…", "code": "0101", "name": "Sucursal Centro", "active": true }, "costCenter": null,
               "reason": "PRODUCTO_DANADO", "supplier": null, "countReference": null, "lineCount": 2, "status": "PENDIENTE",
               "valueIn": null, "valueOut": null, "requestedBy": { "id": "…", "name": "Compras Demo" }, "decidedBy": null,
               "decidedAt": null, "appliedOn": null, "rejectionReason": null, "entry": null, "version": 1 } ],
  "page": { "size": 50, "hasNext": false, "total": 1 } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-030-01 | List on screen | An adjustment the spec requests as the purchasing assistant in the second demo company | Open "Ajustes de inventario" as the logistics manager and as the assistant; "Autorizaciones" | The row "Pendiente"; the manager sees "Aprobar" and "Rechazar" | The assistant (no `stock_adjustment.approve`) sees neither | e2e |
| TC-INV-030-02 | Filters, sort and invalid parameters | Adjustments of several reasons in the three statuses, two on one date | Each filter of A1; none; `sort=requestedOn`; `sort=-requestedOn`; `sort=value`; `status=X`; `from` after `to`; `size=201` | The matching rows; number descending by default; the date order with the id as tie break; `400 SORT_FIELD_INVALID`; `400 QUERY_PARAM_INVALID` twice; `400 PAGE_SIZE_INVALID` | `direction=ENTRADA` and `direction=SALIDA` each keep `CAMBIO_PROVEEDOR` | api |
| TC-INV-030-03 | Who sees the values | An applied adjustment requested by A; a user B with `stock_adjustment.read` and `.create` only; COMPRAS_REV; CONTADOR | `GET` as A, as B, as COMPRAS_REV, as CONTADOR | `valueIn` and `valueOut` for A (its own request), COMPRAS_REV (`.approve`) and CONTADOR (`stock_cost.read`); `null` for B | The keys are present for B | api |
| TC-INV-030-04 | Tenant isolation and no permission | Adjustments in tenants A and B; a user without `stock_adjustment.read` | `GET` as a user of B; as the user without it | Only B's; `403 AUTH_FORBIDDEN` with `params.permission` `stock_adjustment.read` | A's numbers do not show | api |
| TC-INV-030-05 | An adjustment the session requested | An approver requested one adjustment, another person another | The list and the page as the requester, another approver and a reader; the requester approves and rejects | `barred.role` `SUBMITTER` for the requester only; `422 APR_SEGREGATION_OF_DUTIES` on both actions | The page and the list agree; a decided adjustment is not marked | api |
