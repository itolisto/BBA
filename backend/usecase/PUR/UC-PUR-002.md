### UC-PUR-002: See a purchase order and its approval

**Goal:** The user reads an order, its lines, its level and who did each step of its approval.

**Description:** Returns the order with its lines and every approval round with its steps (`approval.api.Approvals.history`), each step with its actor's name; with increment 6c-1 also the supplier invoices that bill it and, per line, the invoiced quantity (BR-PUR-004; tested by TC-PAY-003-07 and TC-PAY-004-02). The page then shows an "Facturas" section (number, date, DTE, total, status, each a link for a user with `supplier_invoice.read`), "Facturado" per line, and "Registrar factura" on an `APROBADA` or `FACTURADA_PARCIAL` order for a user with `supplier_invoice.post` (UC-PAY-003 A1). An order has one round at most (a rejected order is terminal), but the history keeps the engine's shape. The order's page shows the header, the lines with their amounts, the total with IVA, the level and the steps it needs ("Nivel 2: revisión y autorización del gerente de logística" in the web's words, from the level), the timeline Carga, Revisión, Autorización with who and when, a rejection's or a cancellation's reason, and the actions the user may take in the order's status: "Editar", "Enviar a revisión", "Cancelar" (own draft); "Revisar", "Rechazar" (pending review); "Autorizar", "Rechazar" (pending authorisation); "Cancelar orden" (approved). An action the user is barred from by segregation of duties or by the level is shown disabled with the reason ("Usted envió esta orden", "Usted revisó esta orden", "Requiere autorización de Dirección"). Since slice 12c stage 4 (BR-PUR-010) also `revisionNo` (the approved revision its content is, 0 the original), `pendingRevision` (the number of its pending revision, or `null`) and `revisions`, newest first, each with its number, status, reason, invoice, quote reference, total, level, proposer, `version` (the `If-Match` of its actions), its rounds with their steps and its lines as proposed, each existing line with its base quantity and price at the proposal (`baseQuantityBefore`, `unitPriceBefore`; `null` on a new line); tested by TC-PUR-011-02, TC-PUR-015-01.

**Revision 12c (slice 12c stage 2, list approved by the user 2026-12-07; BR-PUR-008, BR-INV-016):** each line also answers `presentation` and `factor` (copied from the item's card when the line was saved), `quantity` in presentations, `baseQuantity` (quantity × factor) and `unitPrice` per presentation; `invoicedQuantity` stays in base units. The web shows the presentation beside the quantity ("12 Caja (288 u.)").

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens an order from the list |

**Preconditions:** Permission `purchase_order.read`.

**Postconditions (Success):** none; a read.

**Revision 12c, the waiting invoice (slice 12c stage 3, list approved by the user 2026-12-07; BR-PUR-004 as revised, BR-PAY-021):** each line's `invoicedQuantity` is what **posted** invoices bill; it also answers `heldQuantity` (what waiting invoices, `PENDIENTE_AUTORIZACION` or `DIFERENCIA_RECHAZADA`, hold of it) and `authorizedExcess` (what authorisations let posted invoices bill above its quantity, UC-PAY-012 A1); `invoices` lists every invoice of the order with its status, the waiting and discarded ones included. The order's status counts posted invoices only. Web (stage 5): "Retenido" per line and the invoice's status chip. Tested by TC-PAY-003-40, TC-PAY-012-02, TC-PAY-015-01.

**Revision B3 (V270, T-BUD B3, the list approved 2026-12-14; ADR-0029, BR-PUR-026, BR-PUR-027, BR-REP-034):** the order answers its `businessLine` (`{ id, code, name, active }` or null) and each line its `account` (`{ id, code, name }`, the one a `GASTO` or `ACTIVO_FIJO` line names; null on an `INVENTARIO` line and on a line of an order saved before B3) and its `cell` `{ account, costCenter, businessLine }`, the account and dimensions the line posts, or will post, to (BR-PUR-027): an `INVENTARIO` line the item's inventory account and business line (else the order's), the others their account and the order's business line, the cost centre always the order's; an empty one is "Sin asignar". Resolved by the server, never by the web.

**Rules:** BR-PUR-001, BR-PUR-004, BR-PAY-021, BR-APR-002, BR-APR-005, BR-PUR-026, BR-PUR-027, BR-REP-034

**Prototype:** the row of `orders()` L7313 with `stages` L7311 and `actionButtons` L7312 (the prototype has no order page). Deliberate differences: rows of "Prototype parity".

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens an order |
| 2 | Web | Sends `GET /api/v1/purchase-orders/{id}` |
| 3 | System | Reads the order under RLS, its lines with their products, its rounds and steps, and the names of the steps' actors; with increment 6c-1, its supplier invoices (`supplier_invoice_order_idx`) and each line's quantity billed by the live ones |
| 4 | System | Answers `200` with the order's shape plus `lines` and `rounds`, and `ETag` |
| 5 | Web | Shows the page; the actions follow the status, the user's permissions, the level and the round (the step awaited by `round.stepCount`, "Who takes the next step"; `creator.id`, `round.submittedBy`, `round.validatedBy` compared with the signed-in user; the API decides). The timeline shows Carga, then one stage for a one-step round (Revisión at level 1, Autorización at level 2) or Revisión and Autorización for a two-step one |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `purchase_order.read` |

**E2: Not found** (at Step 3) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The id does not exist, belongs to another tenant, or is not a UUID. Answers `404` |
| 2 | Web | Shows the not-found state with a link to the list |

#### Alternative Flows

**A1: Product made inactive since** (at Step 5)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | A line's product with `active` false shows "Inactivo"; on a draft, the creator must replace it before submitting (UC-PUR-005 E5) |

**A2: The budget hint** (at Step 5) (BR-REP-034, ADR-0029; web, B3 stage 4): with `budget_availability.read` or `budget.read`, the web asks UC-PUR-033 for the cells of the order's lines and UC-REP-040 for each cell with an account, with the order's date month and the line's base (IVA credited out); beside the line it shows "Disponible Q…" and the state, and a notice when the line would leave the cell below zero or at or above the year's threshold. Submitting, approving and invoicing go on exactly as without it: nothing is stored on the order and nothing is refused because of a budget (R-24). For an order already invoiced in part the server takes the invoiced base off the amount (UC-REP-040 A6).

#### API Endpoint

`GET /api/v1/purchase-orders/{id}`: synchronous. Answers the order's shape plus `lines`, `invoices` (increment 6c-1) and `rounds`: `[{ number, status, stepCount, openedAt, closedAt, steps: [{ kind, actor: { id, name }, occurredAt, reason }] }]`, rounds newest first, steps in the order they happened; `[]` for a draft. `ETag` is the version.

**Sample Response** `200`, `ETag: "4"`, the lines and rounds only

```json
{ "lines": [ { "lineNo": 1, "kind": "INVENTARIO", "product": { "id": "…", "code": "AB-001", "name": "Agua pura 600 ml", "unit": "unidad", "active": true },
               "description": null, "quantity": 12000, "unitPrice": 45000, "amount": 540000 },
             { "lineNo": 2, "kind": "GASTO", "product": null, "description": "Servicio de fumigación de bodega",
               "quantity": 1000, "unitPrice": 150000, "amount": 150000 } ],
  "rounds": [ { "number": 1, "status": "APPROVED", "stepCount": 2, "openedAt": "2026-11-23T15:00:00Z", "closedAt": "2026-11-23T17:30:00Z",
    "steps": [ { "kind": "SUBMIT", "actor": { "id": "…", "name": "Compras Demo" }, "occurredAt": "2026-11-23T15:00:00Z", "reason": null },
               { "kind": "VALIDATE", "actor": { "id": "…", "name": "Revisor Demo" }, "occurredAt": "2026-11-23T16:10:00Z", "reason": null },
               { "kind": "APPROVE", "actor": { "id": "…", "name": "Logística Demo" }, "occurredAt": "2026-11-23T17:30:00Z", "reason": null } ] } ] }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PUR-002-01 | Order page with its actions | In the first demo company, a level-2 order the spec creates and submits as the purchasing assistant | Open it as the assistant, then as the reviewer (`revisor@example.test`), then as the logistics manager (`logistica@example.test`) | The header, the two lines with their amounts, "Total (IVA incluido)", "Nivel 2" and the timeline with the submission and one stage left, "Autorización" (R3, slice 12c) | The assistant sees no "Revisar" and no "Editar"; the reviewer sees no action; the logistics manager sees "Autorizar" and "Rechazar" | e2e |
| TC-PUR-002-02 | Body with lines and rounds | An order approved at level 2 in one step (R3): submitted by A, approved by C | `GET /purchase-orders/{id}` | `200`, `ETag: "3"`; lines in order with `amount`; one round `APPROVED`, `stepCount` 1, two steps (SUBMIT, APPROVE) | Actor names resolved; `round.closedBy` C, `round.validatedBy` null | api |
| TC-PUR-002-03 | Not found and tenant isolation | An order of tenant A | `GET` it as a user of B; a random id; `abc` | `404 RESOURCE_NOT_FOUND` each time | | api |
| TC-PUR-002-04 | No permission | A user without `purchase_order.read` | `GET /purchase-orders/{id}` | `403 AUTH_FORBIDDEN` | `params.permission` is `purchase_order.read` | api |
| TC-PUR-002-05 | Read only for a reader | The auditor (`purchase_order.read` only), an order pending review | Open it | Its data and its timeline | No "Editar", "Enviar a revisión", "Revisar", "Autorizar", "Rechazar" or "Cancelar" | e2e |
| TC-PUR-002-06 | The order's business line and each line's account and cell (B3; BR-PUR-026, BR-PUR-027) | A product naming its inventory account and its own business line; one naming none | Create an order with a business line, a cost centre, both products, two `GASTO` lines on two accounts; read it and the list | `businessLine` on the order and the list; each line's `account` (null on `INVENTARIO` lines) and `cell`: the item's account and business line else the order's, the cost centre the order's; null where the order names none; the database refuses an account on an inventory line | A line of an item with no account has `cell.account` null | api |
