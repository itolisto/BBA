### UC-INV-001: List products

**Goal:** The user finds a product or a service, sees its price and how much is in stock, and which ones are low.

**Description:** Returns the company's products by code by default, with a search, filters and the stock summary. The screen "Artículos / Productos" shows the table; a product that is inactive is listed like any other, with its state (BR-INV-010).

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens Inventarios, Artículos / Productos; searches or filters |

**Preconditions:** Permission `product.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-INV-004, BR-INV-010, BR-INV-014, BR-INV-017, BR-INV-019, BR-APR-005

**Revision 12a (designed 2026-12-01; backend built 2026-12-01, stage 2a):** the list filters by `classId` (the products on that node or on a node under it, served by `product (tenant_id, class_id)` and the node's descendants from `item_class (tenant_id, parent_id)`, the tenant bound in both subqueries; measured by the db-reviewer 2026-12-01 on 22k products and 420 nodes: 9 ms and 4.7k buffers for an empty subfamily, the worst case, about 3 ms for a class with many products) and each item carries `itemClass` (`{ id, code, name, path }` or `null`; named `itemClass`, not `class`, a reserved word on the JVM). A `classId` that is not a node of the company answers an empty list; the filter is a UUID (`QUERY_PARAM_INVALID` otherwise).

**Revision 12a-2 (designed 2026-12-03; built 2026-12-03, stage 2, the pickers' filters included):** the list filters by `purchasable`, `sellable` and `consumable` (`true` or `false`) and by `origin` (`LOCAL` or `IMPORTADO`, repeatable); each item carries the fields of the shape added by 12a-2 (`mainSupplier` included, under the same visibility). The pickers of the documents ask for what the document may name, so a product that is not for purchase or not for sale is not offered (BR-INV-017): the purchase order and the supplier invoice forms (the shared purchasing widget) `purchasable=true`, the sale and the counter `sellable=true`; a transfer asks for neither. The filters read the catalogue's own rows (hundreds to a few thousand per company, already filtered by the tenant's index): no new index.

**Revision 12a-3 (designed 2026-12-04; backend built 2026-12-04, stage 2):** each item carries `photo`: `null` when the product has none, else `{ thumbnailUrl, url, expiresAt }` with `url` `null` in the list (the thumbnail only; the page reads the photo, UC-INV-002): a presigned `GET` of 15 minutes, signed after the permission check without a call to the store (ADR-0019, BR-INV-019). The table shows the thumbnail at 40 px before the code; nothing for a product without one, as V136. The thumbnails' files are read by the page's products ids in one statement (the primary key of `stored_file`). Its test case is UC-INV-017's (TC-INV-017-10), which gives a product its photo. Signing is local but not free: 200 links take 30 to 60 ms once the client is warm (186 ms the first time after start-up; measured 2026-12-04 on the development machine, AWS SDK 2.59.16), so a page of 50 products all with a photo adds about 10 ms and the worst page, 200 with a photo each, about 45 ms; accepted, revisit with the first production month (a stable signing time per hour would also let the browser cache the thumbnails, ADR-0019).

**Prototype:** `VISTAS.productos` L1787-1809. Deliberate differences: rows of "Prototype parity".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Artículos / Productos" |
| 2 | Web | Sends `GET /api/v1/products` |
| 3 | System | Validates the parameters; reads the tenant's products under RLS with the filters, ordered, one page plus one row, and the count; joins the stored balances (`stock_balance`) for `quantity`, `lowBranches`, `averageCost` and `value`; the base price is the tier from 0 |
| 4 | System | Answers `200` with the page and `total` |
| 5 | Web | Shows the table (Código, Producto with a "Servicio" badge, Categoría, Existencia with "Bajo en N sucursales", Costo, Precio base, Estado); a row opens the product's page |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `product.read` |
| 2 | Web | The menu entry is hidden for a user without it |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown parameter, a `kind` outside the two, `active` or `low` (and, from revision 12a-2, `purchasable`, `sellable` or `consumable`) that is not `true` or `false`, an `origin` outside the two, `q` over 50 characters: `400 QUERY_PARAM_INVALID` with `params.param`. A sort field outside the whitelist: `400 SORT_FIELD_INVALID`. A `size` above 200: `400 PAGE_SIZE_INVALID` |

#### Alternative Flows

**A1: Search** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `q` |
| 2 | System | Keeps the products whose code, name, barcode or category contain `q`, ignoring case and accents |

**A2: Filters** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `kind` (repeatable), `active`, `low` |
| 2 | System | Keeps the products of the kinds given, the active or inactive ones, and with `low=true` those that are low at some branch (BR-INV-004: a stock record at the branch, a minimum above 0 and a quantity at or below it) |

#### API Endpoint

`GET /api/v1/products`: synchronous. **Offset pagination** (`page`, `size` up to 200; a company has hundreds to a few thousand products). Filter whitelist: `q` (at most 50 characters), `kind` (repeatable), `active` (`true` or `false`), `low` (`true`); from revision 12a-2 `purchasable`, `sellable`, `consumable` (`true` or `false`) and `origin` (repeatable). Sortable fields: `code`, `name`; default `code` ascending, the id last. `code` is served by the unique `(tenant_id, code)`; `name` by `(tenant_id, name, id)` (migration `inv_sort_indexes`).

Item: the product's shape plus `basePrice` (cents, the tier from 0), `quantity` (the total of the branches, thousandths; `null` for a SERVICIO), `lowBranches` (how many branches it is low at; 0 for a SERVICIO) and, with `stock_cost.read`, `averageCost` (cents per unit, the company's total value over its total quantity, rounded half away from zero; `null` when the quantity is 0) and `value` (the company's total, cents); both `null` without it and for a SERVICIO.

**Counts:** plain COUNT under the filters (justified: one company's catalogue, hundreds to a few thousand rows, read when a person opens the screen; `db/CLAUDE.md`, "Counters", rule 5). `total` is always present.

**Sample Response** `200`, shortened to one item

```json
{
  "items": [
    { "id": "0193c1a0-2b00-7a10-8c01-000000000p01", "code": "AB-001", "name": "Agua pura 600 ml", "barcode": "7401234500012",
      "category": "Bebidas", "kind": "PRODUCTO", "unit": "unidad", "minimum": 20000, "active": true,
      "basePrice": 350, "quantity": 85000, "lowBranches": 1, "averageCost": 210, "value": 17850,
      "priceTiers": [ { "fromQuantity": 0, "unitPrice": 350 }, { "fromQuantity": 12000, "unitPrice": 325 } ],
      "version": 2, "…": "the other fields of the product's shape" }
  ],
  "page": { "size": 50, "hasNext": false, "total": 8 }
}
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-001-01 | List on screen | The seeded demo products of the first company (since slice 12g also the client's catalogue, seed 140, whose codes sort first) | Open "Artículos / Productos", search the service's code, then "agua pura 600" | The table lists the products; the search leaves the matching rows | A row opens the product's page; the service has a "Servicio" badge and no stock | e2e |
| TC-INV-001-02 | Filters and paging | Products of both kinds, one inactive, one low at a branch | `q` by code, name, barcode and category (with accents); `kind=SERVICIO`; `active=false`; `low=true`; `size=2` with `page=2` | The matching rows each time | `total` counts all matches; the inactive product is listed by default; `low=true` keeps only the one low at a branch (a minimum of 0 is never low) | api |
| TC-INV-001-03 | Cost hidden without `stock_cost.read` | A caller with `product.read` and `stock.read` only; one with `stock_cost.read` | `GET /products` as each | `200` | `averageCost` and `value` are `null` for the first and filled for the second; `basePrice` and `quantity` present for both; both `null` for the service | api |
| TC-INV-001-04 | Default sort and invalid parameters | Two products with codes `B-1`, `A-1`; two with the same name | none; `sort=name`; `sort=-name`; `sort=barcode`; `kind=OTRO`; `low=maybe`; `size=201`; `foo=1` | Code ascending; names ascending then descending with the id as the tie break; `400 SORT_FIELD_INVALID`; `400 QUERY_PARAM_INVALID` for the others and `400 PAGE_SIZE_INVALID` | `params.param` names the parameter | api |
| TC-INV-001-05 | Tenant isolation | Products in tenants A and B | `GET /products` as a user of B | Only B's | A's codes do not show; `total` counts B's | api |
| TC-INV-001-06 | No permission | A user without `product.read` | `GET /products` | `403 AUTH_FORBIDDEN` | `params.permission` is `product.read` | api |
| TC-INV-001-07 | Class filter (revision 12a) | A class, a family under it, a subfamily under that; products on the class, the subfamily, another class and none | `classId` = the class; = the family; another company's node; `x` | The class and the subfamily's product; the subfamily's only; no item; `400 QUERY_PARAM_INVALID` | `itemClass` carries the path; a product with no class has `itemClass` null | api |
| TC-INV-001-08 | Use and origin filters (revision 12a-2, stage 2) | A good for purchase and sale, a good not for purchase, a good not for sale, a service, one good `IMPORTADO`, one with no origin | `purchasable=true`; `sellable=false`; `consumable=false`; `origin=IMPORTADO`; `purchasable=maybe`; `origin=OTRO` | The matching rows each time; `400 QUERY_PARAM_INVALID` twice | The service is never `purchasable`; the product with no origin matches no `origin` filter; each item carries the flags and `origin` | api |
