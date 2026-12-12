### UC-SAL-013: List the price changes at sale

**Goal:** A manager or the auditor sees every price sold off the list and every manual discount, who sold it, who authorised it and why.

**Description:** Slice 12d (the user's approved list of 2026-12-07; backend built 2026-12-07, stage 3). "Ventas › Cambios de precio": one row per sale line sold at a price other than its list price (`LINE_PRICE`) and per manual discount (`DISCOUNT`), each co-signed (BR-SAL-023), whatever the sale's state now. Columns: Fecha, Factura (a link to UC-SAL-002), Sucursal, Cliente, Vendedor, Autorizó, Motivo, and for a line Producto, Cantidad, Precio de lista, Precio vendido and the difference; for a discount Subtotal and Descuento. Filters: dates, branch, seller, kind. The associate discount is not listed: it is no one's decision (BR-SAL-024).

| Field | Value |
|---|---|
| Primary Actor | Price-change reader |
| Trigger | Opens "Cambios de precio" under Ventas |

**Preconditions:** Permission `price_override.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-SAL-023, BR-AUTH-011, BR-APR-005

**Prototype:** none (V136 records no authorisation of a price). Deliberate: the list's c-66 a.

**Counts:** none. Paged with `hasNext`, no total.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Cambios de precio"; sets the filters |
| 2 | Web | Sends `GET /api/v1/sale-price-changes` with the filters, `page`, `size` and `sort` |
| 3 | System | Reads, under RLS, the company's sale lines and sales that name a co-signature (served by `sale_line_price_cosignature_uq` and `sale_discount_cosignature_uq`, which hold only those), filtered and sorted, one page plus one row; then who co-signed each, why and when (`auth.api.CoSignatures.find`), the customers, branches, products and people's names in one read each |
| 4 | System | Answers `200` with `items` and `page` |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` `price_override.read` |
| 2 | Web | The menu shows no "Cambios de precio" |

**E2: Invalid query** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A date not ISO, `from` after `to`, a `branchId` or `sellerId` not a UUID, a `kind` outside the two: `400 QUERY_PARAM_INVALID` with `params.param`; a sort outside `saleDate`, `number`: `400 SORT_FIELD_INVALID`; a size outside 1 to 200: `400 PAGE_SIZE_INVALID` |

#### Alternative Flows

**A1: Nothing found** (at Step 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | "No hay cambios de precio en el período." |

#### API Endpoint

`GET /api/v1/sale-price-changes`: synchronous, offset paging (`page`, `size` up to 200, default 50).

**Filters:** `from`, `to` (the sale date, inclusive), `branchId`, `sellerId` (who issued the sale), `kind` (`LINE_PRICE`, `DISCOUNT`).

**Sort:** `saleDate` (default, descending, then the number), `number`; then the line ascending (the discount, line 0, first) and the sale's id, so the order is stable.

**Sample Response** `200`

```json
{ "items": [ { "kind": "LINE_PRICE", "sale": { "id": "…", "number": "VTA-2026-000014", "status": "EMITIDA", "saleDate": "2026-12-07" },
               "branch": { "id": "…", "code": "01", "name": "Central", "active": true },
               "customer": { "id": "…", "code": "CLI-0004", "legalName": "Comercial La Ceiba", "nit": "1234567", "status": "ACTIVO", "finalConsumer": false },
               "seller": { "id": "…", "name": "Ana López" }, "cosigner": { "id": "…", "name": "Luis Pérez" },
               "reason": "Cliente frecuente, precio de temporada", "authorizedAt": "2026-12-07T15:02:11Z", "lineNo": 1,
               "product": { "id": "…", "code": "AB-001", "name": "Agua pura 600 ml", "unit": "unidad", "kind": "PRODUCTO", "active": true },
               "quantity": 2000, "listPrice": 5000, "unitPrice": 4500, "subtotal": null, "discount": null } ],
  "page": { "size": 50, "hasNext": false } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-013-01 | The list, its filters and order (with TC-SAL-003-35, in `integrations`) | A sale with two co-signed lines and a co-signed discount; a reader with `price_override.read`; the seller without it; another company | `GET` with no filter; by kind; by seller; by another branch; from tomorrow; sorted by `total`; `kind=OTRO`; as the seller; as the other company's reader | `200` with the discount (line 0) then lines 1 and 2; 1, 2, 3, 0 and 0 rows; `400 SORT_FIELD_INVALID`; `400 QUERY_PARAM_INVALID`; `403`; `200` empty | List and unit prices, subtotal and discount, the seller and the reason on each row | api |
| TC-SAL-013-02 | "Cambios de precio" on screen | The demo's finance manager; a sale the spec issues with a line co-signed by the commercial manager | Open "Ventas › Cambios de precio" | The row with the seller, the supervisor, the reason, the list and sold prices | Not in the menu for the seller (`sale.create` only) | e2e |
