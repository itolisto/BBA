### UC-PUR-033: The budget cells of a document's draft lines, as they would post

**Goal:** The screen that writes an order or an invoice learns, before saving, which account, cost centre and business line each line would post to, so the budget hint (UC-REP-040) asks about the right cell without copying the posting's rules.

**Description:** *V270, R-24 and ADR-0029 (T-BUD B3).* For a document's cost centre, business line and 1 to 50 lines (`KIND:id`), answers each line's cell as `purchasing` resolves it (BR-PUR-027): an `INVENTARIO` line (the id is a product) takes the item's inventory account and the item's business line, else the document's (`inventory.api.ItemAccounts`, BR-INV-015, BR-DIM-002 as revised); a `GASTO` or `ACTIVO_FIJO` line (the id is an account) the account named and the document's business line; the cost centre is always the document's; a value that is none is empty, "Sin asignar". It validates nothing about the account (the save does, BR-PUR-026, BR-PAY-009) and stores, audits and approves nothing. The cells of a saved order or invoice are in its own answer (UC-PUR-002, UC-PAY-002).

| Field | Value |
|---|---|
| Primary Actor | Purchasing assistant, accountant |
| Trigger | The `budget-hint` of a draft order, revision or invoice, when a line or the document's dimensions change |

**Preconditions:** Permission `purchase_order.create` or `supplier_invoice.post`.

**Postconditions (Success):** none.

**Rules:** BR-PUR-027, BR-REP-034, BR-APR-005

**Prototype:** none (V270's expense form resolves the allocation in the browser; ours is the server's).

**Counts:** none; the products in one read of `ItemAccounts.posting` and the named dimensions and accounts in one read each.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Changes a line or the document's cost centre or business line |
| 2 | Web | Sends `GET /api/v1/purchasing/budget-cells?costCenterId=…&businessLineId=…&line=GASTO:<accountId>&line=INVENTARIO:<productId>` |
| 3 | System | Validates the parameters; reads the products' posting accounts without a lock (`ItemAccounts.posting`) and the named accounts and dimensions |
| 4 | System | Answers `200` with each line's cell in the order asked |
| 5 | Web | Asks UC-REP-040 for the cells with an account, with the document's month and the line's amount |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN` (BR-APR-005): without `purchase_order.create` and without `supplier_invoice.post`: `403` with `params.permission` `purchase_order.create`.

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID` (BR-PUR-027): no `line` or more than 50, a `line` that is not `KIND:uuid`, a kind other than `INVENTARIO`, `GASTO` or `ACTIVO_FIJO`, a repeated or malformed `costCenterId` or `businessLineId`, any other parameter: `400`, `params.param` naming it.

**E3: Not found** `RESOURCE_NOT_FOUND` (ADR-0004): a product, account, cost centre or business line that does not exist or belongs to another company, or a product of kind `SERVICIO`: `404`, the same in every case.

#### Alternative Flows

**A1: An item with no account** (at Step 3): an `INVENTARIO` line whose item has no inventory account and none its stock would post to has `cell.account` null.

**A2: An inactive dimension** (at Step 3): a named cost centre or business line that is inactive is answered with `active` false; the save refuses it, not this read.

#### API Endpoint

`GET /api/v1/purchasing/budget-cells`: synchronous, no paging, `200`. Parameters: `line` (required, repeated, 1 to 50, `KIND:id`), `costCenterId` and `businessLineId` (optional, the document's).

**Sample Response** `200`

```json
{
  "items": [
    { "kind": "GASTO", "id": "0193a5c2-8a00-7b10-9c01-0000000000a1",
      "cell": { "account": { "id": "0193a5c2-8a00-7b10-9c01-0000000000a1", "code": "611010101", "name": "Servicios" },
                "costCenter": { "id": "0193a5c2-8a00-7b10-9c01-0000000000d1", "code": "CC-01", "name": "Operaciones", "active": true },
                "businessLine": null } },
    { "kind": "INVENTARIO", "id": "0193a5c2-8a00-7b10-9c01-0000000000c1",
      "cell": { "account": { "id": "0193a5c2-8a00-7b10-9c01-0000000000a2", "code": "114010101", "name": "Inventario de uniformes" },
                "costCenter": { "id": "0193a5c2-8a00-7b10-9c01-0000000000d1", "code": "CC-01", "name": "Operaciones", "active": true },
                "businessLine": { "id": "0193a5c2-8a00-7b10-9c01-0000000000e1", "code": "LN-02", "name": "Uniformes", "active": true } } }
  ]
}
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `RESOURCE_NOT_FOUND` (404)

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PUR-033-01 | The cells of the three kinds | An item with an inventory account and its own business line; one with none of its own; a `GASTO` account; an asset account; a cost centre and a business line of the document | `GET` the four lines | The first takes the item's account and line; the second the item's account and the document's line; the others their account and the document's line | The cost centre is the document's on every line; the order of the answer is the order asked | api |
| TC-PUR-033-02 | The cell is the cell the posting uses | The same draft recorded as an invoice | `GET`, then record and post; read the invoice's lines | Each `cell` equals the account and dimensions of its entry line | BR-PUR-027 | api |
| TC-PUR-033-03 | Empty is "Sin asignar" | No cost centre and no business line | `GET` a `GASTO` line | `costCenter` and `businessLine` null | | api |
| TC-PUR-033-04 | Not found, invalid, permissions | Another company's account and product; a service; no `line`; 51 lines; `line=MAL`; `line=IMPORTACION:…`; a user with neither code; one with `supplier_invoice.post` only | `GET` each | `404 RESOURCE_NOT_FOUND`; `400 QUERY_PARAM_INVALID` with `params.param`; `403` with `params.permission` `purchase_order.create`; `200` | Same body for a missing and a foreign id | api |

---
