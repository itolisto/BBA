### UC-INV-044: Get a stock transfer with its lines

**Goal:** The user opens one transfer and sees every product it moves, with the state of its approval.

**Description:** Designed and built 2026-12-21 (UX audit decision UX-31; BR-INV-043; the review's INVENTORY-14, "give transfers a detail page"; provisional: Claude's recommendation, user pre-authorised 2026-12-21). Returns the transfer as UC-INV-008 lists it, with all its lines in line order and the round with its steps. A line shows the product, the quantity and, once the transfer is `COMPLETADO` and for a holder of `stock_cost.read`, the value moved. Another tenant's id answers 404.

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens a row of "Traslados" |

**Preconditions:** Permission `stock_transfer.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-INV-043, BR-INV-005, BR-APR-005

**Prototype:** none (V338 shows no transfer page). Deliberate: a read of one transfer.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks a row of "Traslados" |
| 2 | Web | Sends `GET /api/v1/stock-transfers/{id}` |
| 3 | System | Reads the transfer, its lines with their products and the round (`Approvals.history`) under RLS |
| 4 | System | Answers `200` with the transfer, `ETag` |
| 5 | Web | Shows the page: the header (number, branches, state, who requested and decided), the lines table (Código, Producto, Cantidad, Valor with `stock_cost.read`), the round's timeline, and "Autorizar" and "Rechazar" as in UC-INV-008; "Volver" returns to the list |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `stock_transfer.read` |

**E2: Not found** (at Step 3) [api] `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown id, another tenant's, or one that is not a UUID: `404` |

#### Alternative Flows

none.

#### API Endpoint

`GET /api/v1/stock-transfers/{id}`: synchronous, no parameters (one unknown parameter answers `400 QUERY_PARAM_INVALID`), no pages. Answers `ETag`. Body: UC-INV-008's item without `firstLine`, plus `lines` (in line order: `lineNo`, `product` `{ id, code, name, unit }`, `quantity`, `value` (cents; `null` while pending or without `stock_cost.read`)) and `round` (`number`, `status`, `steps` as UC-PUR-002 shows a round).

**Sample Response** `200`, `ETag: "1"`, shortened

```json
{ "id": "…", "number": "TRA-2026-000001", "status": "PENDIENTE", "requestedOn": "2026-12-21",
  "origin": { "id": "…", "code": "0101", "name": "Sucursal Centro", "active": true },
  "destination": { "id": "…", "code": "0201", "name": "Sucursal Norte", "active": true },
  "lineCount": 2, "value": null,
  "lines": [ { "lineNo": 1, "product": { "id": "…", "code": "AB-001", "name": "Agua pura 600 ml", "unit": "unidad" }, "quantity": 6000, "value": null },
             { "lineNo": 2, "product": { "id": "…", "code": "AB-002", "name": "Agua pura 1 l", "unit": "unidad" }, "quantity": 2500, "value": null } ],
  "requestedBy": { "id": "…", "name": "Compras Demo" }, "decidedBy": null, "decidedAt": null, "rejectionReason": null,
  "round": { "number": 1, "status": "OPEN", "steps": [ { "kind": "SUBMIT", "actor": { "id": "…", "name": "Compras Demo" }, "at": "2026-12-21T15:00:00Z" } ] },
  "version": 1 }
```

**Counts:** none. The lines are read by the primary key `(tenant_id, transfer_id, line_no)`.

**Error codes:** `RESOURCE_NOT_FOUND` (404), `QUERY_PARAM_INVALID` (400), `AUTH_FORBIDDEN` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-044-01 | The transfer's page on screen | A pending transfer of two lines | Open it from "Traslados" | The header, both lines, the timeline | "Volver a Traslados"; the manager sees "Autorizar" and "Rechazar" | e2e |
| TC-INV-044-02 | Body and values | A pending and a completed transfer of two lines; a reader with and without `stock_cost.read` | `GET` each | `200` | Lines in order; `value` `null` while pending and without the code, each line's value when completed with it, the transfer's `value` their sum; the round | api |
| TC-INV-044-03 | A transfer recorded before the revision | A transfer recorded with one product | `GET` | `200` | `lineCount` 1 and one line with its product and quantity | api |
| TC-INV-044-04 | Not found, parameter, no permission | none | Another tenant's id; `abc`; `?x=1`; a user without `stock_transfer.read` | `404`; `404`; `400 QUERY_PARAM_INVALID`; `403` | `params.permission` is `stock_transfer.read` | api |
| TC-INV-044-05 | Tenant isolation | Transfers in tenants A and B | `GET` A's id as a user of B | `404 RESOURCE_NOT_FOUND` | A's lines do not show | api |
