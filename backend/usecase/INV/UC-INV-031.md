### UC-INV-031: See a stock adjustment

**Goal:** The user sees one adjustment with its lines, its round and its entry, and the approver sees what the approval will move and value.

**Description:** Returns the adjustment with its lines. While it is `PENDIENTE` each line also carries the product's stock at the branch now (`available`) and, for a caller who may see values, its average cost there now (`averageCost`) and, for an exit, the value it would leave at (`estimatedValue`); once applied each line carries the value it moved. The page "Ajuste AJI-…" shows them, the approval round (`bba-stepper`), and, applied, the link to its entry; "Aprobar" and "Rechazar" follow UC-INV-030's rule.

| Field | Value |
|---|---|
| Primary Actor | Reader; the approver |
| Trigger | Opens an adjustment from the list or from "Por atender" |

**Preconditions:** Permission `stock_adjustment.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-INV-030, BR-INV-031, BR-APR-005

**Prototype:** V231's adjustment detail and approval modal. Deliberate differences: the values are shown to the approver on this document only (the user's decision 1).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the adjustment |
| 2 | Web | Sends `GET /api/v1/stock-adjustments/{id}` |
| 3 | System | Reads the adjustment, its lines with their products, its round with its steps, the people; for a pending one the stock balance of each line's product at the branch; values only for a caller who may see them |
| 4 | System | Answers `200` with the adjustment and its `ETag` |
| 5 | Web | Shows the page |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `stock_adjustment.read` |

**E2: Not found** (at Step 3) [api] `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404` for an unknown id, another tenant's, or not a UUID |

#### Alternative Flows

**A1: An exit larger than the stock now** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The line's `available` is below its `quantity` (another movement took stock since the request); `estimatedValue` is `null` |
| 2 | Web | Marks the line: the approval will be refused (UC-INV-033 E4) until stock enters, or the approver rejects it |

#### API Endpoint

`GET /api/v1/stock-adjustments/{id}`: synchronous.

The adjustment of UC-INV-030's shape plus `notes`, `consumptionAccount` `{ id, code, name }` or `null`, `round` `{ number, status, steps: [{ kind, by: { id, name }, at, reason }] }`, `canSeeValues` (whether the caller sees the values, so the web tells "hidden" from "not set"), and `lines`: `[{ lineNo, product: { id, code, name, unit, consumable }, direction, quantity, value, available, averageCost, estimatedValue }]` by `lineNo`; `value`, `averageCost` and `estimatedValue` (cents) are `null` for a caller who may not see values; `available`, `averageCost` and `estimatedValue` are `null` once the adjustment is decided.

**Sample Response** `200`, `ETag: "1"`

```json
{ "id": "…", "number": "AJI-2026-000001", "status": "PENDIENTE", "reason": "PRODUCTO_DANADO", "canSeeValues": true,
  "lines": [ { "lineNo": 1, "product": { "id": "…", "code": "AB-001", "name": "Agua pura 600 ml", "unit": "unidad", "consumable": false },
               "direction": "SALIDA", "quantity": 6000, "value": null, "available": 120000, "averageCost": 240,
               "estimatedValue": 1440 } ],
  "round": { "number": 1, "status": "OPEN", "steps": [ { "kind": "SUBMIT", "by": { "id": "…", "name": "Compras Demo" }, "at": "…", "reason": null } ] },
  "version": 1 }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-031-01 | The page on screen | A pending exit requested by the assistant in the second demo company | The logistics manager opens it | The lines with their stock, average and estimated value; the round with the submission | "Aprobar" and "Rechazar" offered | e2e |
| TC-INV-031-02 | A pending adjustment's lines | A product with 60 000 at value 12 600 at the branch; a pending exit of 6 000 of it and an entry with no value | `GET` as an approver | `available` 60 000, `averageCost` 210 (per unit, cents), `estimatedValue` 1 260 for the exit; the entry's `value` `null` | The round `OPEN` with its `SUBMIT` | api |
| TC-INV-031-03 | Who sees the values on the page | The adjustment above; COMPRAS_REV; a user with `stock_adjustment.read` and `.create` who did not request it; the requester without `stock_cost.read` | `GET` as each | COMPRAS_REV and the requester: values and averages, `canSeeValues` true; the other: `null` and `canSeeValues` false | `available` shown to all three | api |
| TC-INV-031-04 | Not found and no permission | Another tenant's adjustment; a user without `stock_adjustment.read` | `GET` it; a random id; `not-a-uuid`; as the user without it | `404` three times; `403` | | api |
