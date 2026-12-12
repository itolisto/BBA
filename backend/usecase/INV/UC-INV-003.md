### UC-INV-003: See a product's kardex at a branch

**Goal:** The user follows every movement of a product at one branch with its running balance.

**Description:** Returns the movements of one product at one branch, newest first by sequence, with the quantity in and out and the balance; with `stock_cost.read` also the unit cost and the values. The kinds are `APERTURA`, `TRASPASO_SALIDA` and `TRASPASO_ENTRADA`; with increment 6c-1 also `COMPRA` and `ANULACION_COMPRA`, each with `documentType` `SUPPLIER_INVOICE` and `documentNumber` the invoice's CMP number (UC-PAY-003, UC-PAY-004; tested by TC-PAY-003-06 and TC-PAY-004-02); the web labels them "Compra" and "Anulación de compra". **7b-1** (designed with UC-SAL, built with it): also `VENTA` (an outflow at the average cost) and `ANULACION_VENTA` (an inflow of the value its `VENTA` took), each with `documentType` `SALE` and `documentNumber` the sale's VTA number (UC-SAL-003, UC-SAL-004; BR-INV-013; tested by TC-SAL-003-07 and TC-SAL-004-02); labelled "Venta" and "Anulación de venta", the number a link to the sale (UC-SAL-002) for `sale.read`. **Revision 12f** (designed 2026-12-08): an `APERTURA` of an opening load and its `ANULACION_APERTURA` carry `documentType` `STOCK_OPENING` and `documentNumber` the load's INI number; labelled "Carga inicial" and "Anulación de carga inicial", the number a link to the load (UC-INV-020) for `stock_cost.read`; the demo seeds' `APERTURA` keep no document (BR-INV-021). **Revision 17-adj** (designed 2026-12-08): an `AJUSTE_ENTRADA` or `AJUSTE_SALIDA` carries `documentType` `STOCK_ADJUSTMENT` and `documentNumber` the adjustment's AJI number, with its reason (`documentReason`); labelled "Ajuste de inventario: entrada" and "Ajuste de inventario: salida" with the reason's label, the number a link to the adjustment (UC-INV-031) for `stock_adjustment.read`.

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens the kardex on a product's page; picks a branch; "Cargar más" |

**Preconditions:** Permission `stock.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-INV-001, BR-INV-009, BR-APR-005

**Prototype:** `verProducto` L1811-1852 (the last 14 of the current branch). Deliberate differences: rows of "Prototype parity".

**Counts:** none (`hasNext`); a kardex is unbounded.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the kardex of a branch |
| 2 | Web | Sends `GET /api/v1/products/{id}/movements?branchId=…` |
| 3 | System | Validates `branchId`; reads the movements of the product and the branch under RLS by date and sequence descending, `size + 1` rows |
| 4 | System | Answers `200` with the page and its cursor |
| 5 | Web | Shows the table (Fecha, Tipo, Documento, Entrada, Salida, Saldo; with costs, also Costo unitario, Valor entrada, Valor salida, Saldo valorizado) |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `stock.read` |
| 2 | Web | The kardex is not offered to a user without it |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `CURSOR_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `branchId` missing or not a UUID, or an unknown parameter (`sort` included: the order is fixed): `400 QUERY_PARAM_INVALID` with `params.param`. A cursor that does not belong to this query: `400 CURSOR_INVALID`. A `size` above 200: `400 PAGE_SIZE_INVALID` |

**E3: Not found** (at Step 3) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The product id does not exist, belongs to another tenant, or is not a UUID: `404`. A `branchId` that is unknown, another tenant's or without movements answers an empty list |

#### Alternative Flows

**A1: No `stock_cost.read`** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `unitCost`, `valueIn`, `valueOut` and `balanceValue` are `null` |

#### API Endpoint

`GET /api/v1/products/{id}/movements`: synchronous. **Cursor pagination** (`cursor`, `size` default 50, at most 200). Parameters: `branchId` (required). Sort: date and `sequence` descending, fixed (the order of BR-INV-009, the same as the sequence's; no `sort` parameter); the sequence is unique per product and branch, so pages are stable. Served by `stock_movement (tenant_id, product_id, branch_id, movement_date, sequence)`, read backward.

Item: `sequence`, `date` (ISO), `kind`, `documentType` (`STOCK_TRANSFER`; `SUPPLIER_INVOICE` with increment 6c-1; `SALE` with increment 7b-1), `documentNumber` (both `null` for `APERTURA`), `quantityIn`, `quantityOut` (thousandths, one of them 0), `balanceQuantity`, and with `stock_cost.read`: `unitCost` (the movement's value over its quantity, rounded half away from zero, for display), `valueIn`, `valueOut`, `balanceValue` (cents).

**Sample Response** `200`, shortened to one item

```json
{ "items": [ { "sequence": 3, "date": "2026-11-21", "kind": "TRASPASO_SALIDA", "documentType": "STOCK_TRANSFER",
               "documentNumber": "TRA-2026-000001", "quantityIn": 0, "quantityOut": 6000, "balanceQuantity": 54000,
               "unitCost": 210, "valueIn": 0, "valueOut": 1260, "balanceValue": 11340 } ],
  "page": { "size": 50, "hasNext": true, "nextCursor": "…" } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `CURSOR_INVALID` (400), `PAGE_SIZE_INVALID` (400), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-003-01 | Kardex newest first with a cursor | A product with five movements at one branch and one at another | `GET …/movements?branchId=…&size=2`, then the cursor twice | Sequences 5, 4; then 3, 2; then 1; `hasNext` false at the end | The other branch's movement does not show; the balance of each row follows the previous | api |
| TC-INV-003-02 | Cost columns gated | A caller with `stock.read` only; one with `stock_cost.read` too | `GET …/movements?branchId=…` as each | `200` | `unitCost`, `valueIn`, `valueOut`, `balanceValue` are `null` for the first and filled for the second | api |
| TC-INV-003-03 | Branch required, bad cursor, unknown sort | none | No `branchId`; `branchId=abc`; `sort=sequence`; a cursor of another query; `size=201`; a random branch id | `400 QUERY_PARAM_INVALID` three times; `400 CURSOR_INVALID`; `400 PAGE_SIZE_INVALID`; an empty list | `params.param` names the parameter | api |
| TC-INV-003-04 | Tenant isolation and no permission | A product of tenant A; a user without `stock.read` | `GET` as a user of B; as the user without the permission | `404 RESOURCE_NOT_FOUND`; `403 AUTH_FORBIDDEN` with `params.permission` `stock.read` | | api |
