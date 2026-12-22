### UC-INV-008: List stock transfers

**Goal:** The user follows the transfers of stock between branches and finds those waiting for authorisation.

**Description:** Returns the company's transfers, newest first by default, with their state, who requested them, who decided and why. The screen "Traslados" shows the table with "Autorizar" and "Rechazar" on a pending row for a user with `stock_transfer.approve` (disabled with the reason "Usted solicitó este traslado" when the user requested it).

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens Inventarios, Traslados; searches or filters |

**Preconditions:** Permission `stock_transfer.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-INV-005, BR-INV-043, BR-APR-005, BR-APR-008

**Revision UX-19 (designed 2026-12-21; the user's decision UX-19, "show, marked"; BR-APR-008; backend built 2026-12-21 (track `api-queues`), web adoption pending; provisional on the field's name and shape, Claude's recommendation, user pre-authorised 2026-12-21):** each item also answers `barred`: `null` when the session may act on it or it is not waiting for a decision the session holds the permission for, else `{ "role": "SUBMITTER" | "EDITOR" | "VALIDATOR" }`, the role BR-APR-002 bars the user as on that item's open round. The web shows the row marked ("Usted lo registró", "Usted lo modificó" or "Usted lo revisó") with no action; the server refuses the action as before. No parameter, filter or error changes.

**Revision UX-31 (designed 2026-12-21; BR-INV-043; built 2026-12-21, backend and web: migration `inv_transfer_lines`, the transfer form and page):** a transfer has lines, so each item answers `lineCount` and `firstLine` (`{ product, quantity }` of its first line) in place of the one `product` and `quantity`; the whole lines are UC-INV-044. The `q` search also matches the code or name of any line's product. The table shows "Producto" as the first product with "+N más" when there are more, the quantity of the first line, and a row opens the transfer's page (UC-INV-044). The sample below is the shape before the revision; its `product` and `quantity` move into `firstLine`.

**Prototype:** `VISTAS.traspasos` L2699. Deliberate differences: rows of "Prototype parity".

**Counts:** plain COUNT under the filters (justified: a company's transfers are a few hundred a year, filtered by the tenant's indexes, read when a person opens the screen; `db/CLAUDE.md`, "Counters", rule 5). The status filter is served by `(tenant_id, status, number)`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Traslados" |
| 2 | Web | Sends `GET /api/v1/stock-transfers` |
| 3 | System | Validates the parameters; reads the tenant's transfers with the filters, ordered, one page plus one row, the count, the branches, products and people |
| 4 | System | Answers `200` with the page and `total` |
| 5 | Web | Shows the table (Folio, Fecha, Trayecto, Producto, Cantidad, Estado, Solicitó, Valor); the row actions follow the status and the user's permission |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `stock_transfer.read` |
| 2 | Web | The menu entry is hidden for a user without it |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown parameter, a `status` outside the three, `q` over 50 characters: `400 QUERY_PARAM_INVALID` with `params.param`. A sort field outside the whitelist: `400 SORT_FIELD_INVALID`. A `size` above 200: `400 PAGE_SIZE_INVALID` |

#### Alternative Flows

**A1: Search and status** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `q` and one or more `status` (repeated) |
| 2 | System | Keeps the transfers whose number or any line's product code or name contain `q`, ignoring case and accents, and those in any of the statuses |

#### API Endpoint

`GET /api/v1/stock-transfers`: synchronous. **Offset pagination** (`page`, `size` up to 200). Filter whitelist: `q` (at most 50 characters), `status` (repeatable). Sortable fields: `number`, `requestedOn`; default `number` descending, the id last (`number` is unique per tenant, `(tenant_id, number)`; `requestedOn` by `(tenant_id, requested_on, id)`, migration `inv_sort_indexes`).

Item: `id`, `number`, `requestedOn`, `origin` `{ id, code, name, active }`, `destination`, `product` `{ id, code, name, unit }`, `quantity`, `status`, `value` (cents; `null` without `stock_cost.read` and while pending), `requestedBy` `{ id, name }`, `decidedBy` `{ id, name }` (null while pending), `decidedAt`, `rejectionReason` (null unless rejected), `completedOn`, `version`, `createdAt`, `updatedAt` (the screen tells the requester, who may not act, by `requestedBy.id`).

**Sample Response** `200`, shortened to one item

```json
{ "items": [ { "id": "0193c1a0-2b00-7a10-8c01-000000000t01", "number": "TRA-2026-000001", "requestedOn": "2026-11-21",
               "origin": { "id": "…", "code": "0101", "name": "Sucursal Centro", "active": true },
               "destination": { "id": "…", "code": "0201", "name": "Sucursal Norte", "active": true },
               "product": { "id": "…", "code": "AB-001", "name": "Agua pura 600 ml", "unit": "unidad" },
               "quantity": 6000, "status": "PENDIENTE", "value": null,
               "requestedBy": { "id": "…", "name": "Compras Demo" }, "decidedBy": null, "decidedAt": null, "rejectionReason": null,
               "version": 1 } ],
  "page": { "size": 50, "hasNext": false, "total": 1 } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-008-01 | List on screen | The seeded pending transfer requested by the purchasing assistant | Open "Traslados" as the logistics manager and as the purchasing assistant | The row with "Pendiente"; the logistics manager sees "Autorizar" and "Rechazar" | The assistant (no `stock_transfer.approve`) sees neither | e2e |
| TC-INV-008-02 | Filters, sort and invalid parameters | Transfers in the three statuses, two with the same date | `status=PENDIENTE`; `status=COMPLETADO&status=RECHAZADO`; `q` by number and by product; none; `sort=requestedOn`; `sort=-requestedOn`; `sort=value`; `status=X`; `size=201` | The matching rows; number descending by default; the date order with the id as tie break; `400 SORT_FIELD_INVALID`; `400 QUERY_PARAM_INVALID`; `400 PAGE_SIZE_INVALID` | `value` is `null` for a pending one and without `stock_cost.read`; `decidedBy` and `rejectionReason` filled for the decided ones | api |
| TC-INV-008-03 | Tenant isolation and no permission | Transfers in tenants A and B; a user without `stock_transfer.read` | `GET /stock-transfers` as a user of B; as the user without the permission | Only B's; `403 AUTH_FORBIDDEN` with `params.permission` `stock_transfer.read` | A's numbers do not show | api |
| TC-INV-008-04 | Lines in the list (revision UX-31) | A transfer of three lines | `GET /stock-transfers`; `q` by the code of the third line's product | `200` | `lineCount` 3 and `firstLine` the first; `product` and `quantity` no longer at the top; the search finds it | api (designed UX-31, not built) |
| TC-INV-008-05 | A transfer the session requested | A manager requested one transfer; another was requested by someone else | The list as the requester, as another approver and as a reader; the requester approves and rejects | `barred` is `{ "role": "SUBMITTER" }` for the requester, `null` for the approver and the reader; both actions answer `422 APR_SEGREGATION_OF_DUTIES` | The mark describes, the server refuses; a decided transfer is not marked | api |
| TC-INV-008-06 | The requester sees why they cannot decide (revision UX-19) | A pending transfer the session requested | Open the queue as the requester | The row shows the reason line from `barred` ("Usted lo registró: debe decidirlo otra persona") and no approve or reject button | e2e (built 2026-12-22) |
