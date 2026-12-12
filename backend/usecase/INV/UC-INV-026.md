### UC-INV-026: See the price history

**Goal:** Anyone who reads products sees who changed a price, when, from what to what and why.

**Description:** The rows of the price history (BR-INV-025), newest first, filtered by product, branch (or `BASE`, the base and tier changes) and dates (Guatemala's days). Each row shows the product, the branch (none for a base change), the prices before and after, the reason, the below-cost mark and the average cost then (both for `stock_cost.read`), who and when. Serves V136's tab "Historial de cambios" and the product's page. Slice 12d (backend built 2026-12-07, stage 1). **Revised by T-PRICE stage 1 (2026-12-08, 4-K c):** each row also shows how the price was set, `method` (`TYPED`, or `MARGIN`; the rows before read `TYPED`) and the `costSource`, and for `stock_cost.read` the `marginBp` and the `costBasis` (BR-INV-025, BR-INV-040). The batch number and its filter follow with stage 2.

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | The tab "Historial de cambios", or the prices of a product's page |

**Preconditions:** Permission `product.read`.

**Postconditions (Success):** None (read only).

**Rules:** BR-INV-025, BR-INV-026, BR-APR-005

**Prototype:** V136 `PRICE67` L15373-15380 (Fecha, Artículo, Anterior, Nuevo, Usuario, Motivo). Deliberate differences: "Fijación de precios" in "Prototype parity".

**Counts:** none: offset pages with `hasNext`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the tab, picks the filters |
| 2 | Web | Sends `GET /api/v1/price-changes` with the filters and the page |
| 3 | System | Checks `product.read`; validates the parameters; reads the rows ordered, one page plus one row, with the products; names the branches and the users |
| 4 | System | Answers `200` |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `product.read` |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `productId` not a UUID, `branchId` neither a UUID nor `BASE`, a date not `YYYY-MM-DD`, `from` after `to`, `batchNumber` not `MP-YYYY-NNNNNN`, a filter repeated: `400 QUERY_PARAM_INVALID`; a sort other than `changedAt`: `400 SORT_FIELD_INVALID` |

#### Alternative Flows

**A1: No `stock_cost.read`** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `averageCost`, `belowCost`, `marginBp` and `costBasis` are `null` on every row (the mark, since 2026-12-07: it tells how a price compared with the cost); `method` and `costSource` are shown |

#### API Endpoint

`GET /api/v1/price-changes`: synchronous, offset pages. Filters: `productId`, `branchId` (an id or `BASE`), `from`, `to` (dates, both included), and since T-PRICE stage 2 `batchNumber` (`MP-YYYY-NNNNNN`: the rows of one batch, UC-INV-042). Each row carries `batchNumber`, null for a change made alone. Sort: `changedAt` descending (default) or ascending; the last key is the id. An unknown id in a filter answers an empty page.

**Sample Response** `200`

```json
{ "items": [ { "id": "…", "product": { "id": "…", "code": "AB-001", "name": "Agua 600 ml", "kind": "PRODUCTO", "unit": "unidad" },
  "branch": { "id": "…", "code": "0101", "name": "Central" }, "before": [ { "fromQuantity": 0, "unitPrice": 1100 } ],
  "after": [ { "fromQuantity": 0, "unitPrice": 1150 } ], "reason": "Ajuste de mercado", "belowCost": false, "averageCost": 800,
  "method": "TYPED", "marginBp": null, "costSource": null, "costBasis": null, "batchNumber": null,
  "changedBy": { "id": "…", "name": "Ana López" }, "changedAt": "2026-12-07T15:04:05Z" } ],
  "page": { "size": 50, "hasNext": false } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-026-01 | Newest first, the filters | Two products created, then a branch price for each | No filter; the branch; today; tomorrow; `sort=changedAt` with `size=1` | Four rows newest first with the user's name; two at the branch; four; none; the oldest with `hasNext` | | api |
| TC-INV-026-02 | Faults and isolation | none | `branchId=otra`; `productId=x`; a bad date; `from` after `to`; `sort=reason`; a user with `stock.read` only; another company | `400` four times; `400 SORT_FIELD_INVALID`; `403`; an empty page | | api |
| TC-INV-026-03 | The history on screen (stage 4) | The administrator of the second demo company, a price set | The tab "Historial de cambios" | The row with Anterior, Nuevo, Usuario and Motivo | | e2e |
| TC-INV-026-04 | The rows of a batch (T-PRICE stage 2) | A batch of one line; a branch price set alone | `batchNumber` of the batch; the product set alone; a number no batch has | The batch's row only; the single change with `batchNumber` null; an empty page | | api |
