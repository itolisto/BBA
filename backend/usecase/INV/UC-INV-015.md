### UC-INV-015: See a product's purchase history

**Goal:** The buyer or the logistics manager sees when a product was bought, from whom, how much and at what unit cost.

**Description:** (Slice 17-rest: UC-INV-038 lists the same lines for every item, with a range, a supplier and a search; this use case stays the product's tab.) Lists the inventory lines of the company's live supplier invoices that name the product, newest first: the invoice's date and number, the supplier's NIT and name as the invoice copied them, the branch the stock entered, the quantity, the line's base (the value its stock entered at, BR-INV-011) and the unit cost it gives. The product's page shows it in the tab "Compras". The lines live in `purchasing`, so `purchasing` serves this endpoint (package `purchasing.pay`), as `reporting` serves the inventory book of UC-INV-007; the product is read through `inventory.api.Products`. Slice 12a-2 (designed 2026-12-03, review 4k).

| Field | Value |
|---|---|
| Primary Actor | Reader (holding both codes) |
| Trigger | The tab "Compras" on the product's page |

**Preconditions:** Permissions `supplier_invoice.read` and `product.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-INV-011, BR-PAY-012, BR-APR-005

**Prototype:** V136 `astra-inv60-js`, the tab "Proveedor / historial" (L13408). Deliberate differences: rows of "Prototype parity".

**Counts:** plain COUNT of the product's live inventory lines (justified: one product's purchases, at most a few thousand rows, read when a person opens the tab; `db/CLAUDE.md`, "Counters", rule 5). `total` is always present.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the tab "Compras" on a product's page |
| 2 | Web | Sends `GET /api/v1/products/{id}/purchases` |
| 3 | System | Checks `product.read` as well; finds the product (`inventory.api.Products`) |
| 4 | System | Reads the `INVENTARIO` lines naming the product (`supplier_invoice_line_product_idx`) of the invoices `CONTABILIZADA`, joined with their invoice and branch, ordered by the invoice's date descending, its number descending and the line number, one page plus one row, and the count |
| 5 | System | Answers `200` with the page and `total` |
| 6 | Web | Shows the table: Fecha, Factura (a link to the invoice), Proveedor (name and NIT), Sucursal, Cantidad, Costo unitario sin IVA, Valor; "Cargar más" pages; empty: "Sin compras registradas para este artículo." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Without `supplier_invoice.read`: `403` with `params.permission` = `supplier_invoice.read`; with it but without `product.read`: `403` with `params.permission` = `product.read` |
| 2 | Web | The tab is hidden for a user without `supplier_invoice.read` |

**E2: Not found** (at Step 3) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The id does not exist, belongs to another tenant, or is not a UUID: `404` |

**E3: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown parameter: `400 QUERY_PARAM_INVALID`; a sort field outside the whitelist: `400 SORT_FIELD_INVALID`; a `size` above 200: `400 PAGE_SIZE_INVALID` |

#### Alternative Flows

**A1: A service, or a product never bought** (at Step 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No line names it: an empty page, `total` 0 |

**A2: A voided invoice** (at Step 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A voided invoice (`ANULADA`) bought nothing (its stock went back out, BR-INV-012): its lines are left out |

#### API Endpoint

`GET /api/v1/products/{id}/purchases`: synchronous, served by `purchasing`. **Offset pagination** (`page`, `size` up to 200, default 50). No filter. Sortable field: `invoiceDate`; default `-invoiceDate`, then the number descending and the line number, the id last (`invoiceDate` ascending reverses the date and number). Served by `supplier_invoice_line_product_idx (tenant_id, product_id)` and the invoice's primary key for a typical product; the planner chooses otherwise for a product with thousands of lines (the invoice date index backward for the first pages, a hash join for deep ones). **Plan (db-reviewer, 2026-12-03, PG 18.6; two companies of 50 000 invoices and 200 000 lines over 3 000 products, warm):** a typical product (65 lines) 0.4 ms a page, 0.13 ms the count; a product of 5 000 lines 1.3 ms the first page, 14 ms at offset 2 000, 10 ms the count; the worst, a product of 1 500 lines all in the oldest months, 27-33 ms the first page. No new index: `invoice_date` is the invoice's, so no line index can carry it, and every plan stays under 35 ms (revisit with `pg_stat_statements` after the first production month).

Item: `invoice` (`{ id, number }`), `invoiceDate`, `supplier` (`{ nit, name }`, the invoice's copies, BR-PAY-010), `branch` (`{ id, code, name }`), `lineNo`, `quantity` (thousandths), `base` (cents: the line's value without IVA when the IVA is credited, the whole amount otherwise, the value its stock entered at), `unitCost` (cents per unit, `base` × 1000 / `quantity` rounded half away from zero).

**Sample Response** `200`

```json
{
  "items": [
    { "invoice": { "id": "0193d0a0-2b00-7a10-8c01-000000000i07", "number": "CMP-2026-000007" }, "invoiceDate": "2026-11-28",
      "supplier": { "nit": "1234567K", "name": "Distribuidora La Central, S.A." },
      "branch": { "id": "…", "code": "0101", "name": "Sucursal Centro" },
      "lineNo": 1, "quantity": 24000, "base": 5040, "unitCost": 210 }
  ],
  "page": { "size": 50, "hasNext": false, "total": 1 }
}
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-015-01 | The history on screen (stage 4) | The first company's beans (AB-004), an invoice of 2 units at Q112.00 recorded by the accountant | The logistics manager opens its page, the card "Compras" | The invoice's row first, unit cost Q100.00 | The invoice's number opens the invoice; voided in `finally` | e2e |
| TC-INV-015-02 | Default order, voided left out (stage 3) | A product on three invoices: two on one date (numbers 7 and 8), one earlier with two lines of it; a fourth invoice voided | `GET /products/{id}/purchases` | `200` | Invoice 8, 7, then the earlier one's lines 1 and 2; the voided invoice's line absent; `total` 4; `unitCost` rounded half away from zero; `supplier` the invoice's copy | api |
| TC-INV-015-03 | Paging and sort (stage 3) | The same | `size=2`, `page=2`; `sort=invoiceDate`; `sort=quantity`; `size=201`; `foo=1` | The third and fourth rows; the earliest first; `400 SORT_FIELD_INVALID`; `400 PAGE_SIZE_INVALID`; `400 QUERY_PARAM_INVALID` | | api |
| TC-INV-015-04 | Permissions (stage 3) | A user with `product.read` only; one with `supplier_invoice.read` only | `GET` as each | `403` with `params.permission` `supplier_invoice.read`, then `product.read` | | api |
| TC-INV-015-05 | Not found and tenant isolation (stage 3) | A product bought in tenant A | `GET` it as a user of B; a random id; `abc` | `404 RESOURCE_NOT_FOUND` each time | | api |
| TC-INV-015-06 | A service and a product never bought (stage 3) | A service; a good with an opening movement only | `GET` each | `200`, empty, `total` 0 | | api |
