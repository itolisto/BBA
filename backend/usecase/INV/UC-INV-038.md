### UC-INV-038: Purchase price and cost history of every item

**Goal:** The buyer or the accountant finds what was paid for any item, when and to whom, across items and suppliers.

**Description:** Lists the `INVENTARIO` lines of the company's supplier invoices `CONTABILIZADA` dated in a range (BR-INV-035), any item: the invoice's date and number, the supplier as the invoice copied it, the branch, the item, the presentation with its units, the quantity in presentations and in base units, the price per presentation (IVA included), the line's base and the net unit cost per base unit (BR-INV-011). Filters: the range (`from`, `to`, by invoice date; the last 90 days by default, at most three years), the supplier, the item, and `q` (contains, ignoring case and accents: the item's code or name, or the invoice's number or the DTE's series and number). UC-INV-015 is the same lines for one product, on its page. Served by `reporting`. The page "Historial de compras" (`/reportes/compras/historial`), V231's "Historial de costos".

| Field | Value |
|---|---|
| Primary Actor | Reader (holding both codes) |
| Trigger | Opens "Compras › Historial de compras" |

**Preconditions:** Permissions `supplier_invoice.read` and `product.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-INV-035, BR-INV-011, BR-PUR-008, BR-APR-005

**Prototype:** V231 `histRender` L21690 ("Historial de precios y compras", the search "Buscar artículo, proveedor o factura"). Deliberate differences: rows of "Prototype parity", "Reportes de compras".

**Counts:** none: `hasNext` only (arbitrary filters; `backend/CLAUDE.md`, "Counts").

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Historial de compras"; the range defaults to the last 90 days |
| 2 | Web | Sends `GET /api/v1/purchase-history` with the filters and page of the URL |
| 3 | System | Checks `product.read` as well (E1); validates the parameters (E2) |
| 4 | System | Reads the lines of the range with the filters, ordered, one page plus one row (`supplier_invoice_date_idx`, or `supplier_invoice_line_product_idx` with an item, or `supplier_invoice_supplier_idx` with a supplier) |
| 5 | System | Answers `200` with the page (`hasNext`) |
| 6 | Web | Shows the table: Fecha, Factura (number, a link to the invoice; DTE series and number under it), Proveedor (name and NIT), Sucursal, Artículo (code and name), Presentación, Cantidad, Precio unitario con IVA, Costo unitario sin IVA, Valor; "Cargar más"; empty: "Sin compras en este rango." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Without `supplier_invoice.read`: `403` with `params.permission` = `supplier_invoice.read`; with it but without `product.read`: `403` with `product.read` |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown parameter, a malformed date, `from` after `to`, a range longer than three years, `supplierId` or `productId` not a UUID, `q` empty or over 100 characters: `400 QUERY_PARAM_INVALID` with `params.param`; a sort field outside the whitelist: `SORT_FIELD_INVALID`; `size` above 200: `PAGE_SIZE_INVALID` |

#### Alternative Flows

**A1: An unknown supplier or item** (at Step 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A `supplierId` or `productId` of no invoice line of the company (another tenant's included): an empty page, never a `404` (a filter, not a resource) |

**A2: A voided or waiting invoice** (at Step 4) (BR-INV-035)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Its lines are left out |

#### API Endpoint

`GET /api/v1/purchase-history`: synchronous, served by `reporting` (tag `INV`). The answer is `{ from, to, items, page }` (the range used, then the list shape). **Offset pagination** (`page`, `size` up to 200, default 50). Filters: `from`, `to` (ISO dates; default today less 89 days to today in Guatemala; at most three years apart), `supplierId`, `productId`, `q` (1 to 100). Sortable field: `invoiceDate`; default `-invoiceDate`, then the invoice's number descending, the line number descending, the line's invoice id last. Item: `invoice` (`{ id, number, dteSeries, dteNumber }`), `invoiceDate`, `supplier` (`{ id, nit, name }`, the invoice's copies), `branch` (`{ id, code, name }`), `product` (`{ id, code, name, unit }`), `lineNo`, `presentation`, `factor`, `presentationQuantity` (thousandths of presentations), `quantity` (thousandths of the base unit), `unitPrice` (cents per presentation, IVA included), `amount` (cents), `base` (cents), `unitCost` (cents per base unit, `base × 1000 / quantity` half away from zero, as UC-INV-015).

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

**Plan (to measure at stage 2, `-PvolumeTests`):** three years of invoices (about 100 000 inventory lines): the default 90-day page, an item filter, a supplier filter, and `q` over a year (a scan of the range, its cost stated).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-038-01 | The history on screen | The first demo company; the accountant | Open "Historial de compras"; search an item's name | The table filtered; "Cargar más" when there are more | The filters in the URL | e2e |
| TC-INV-038-02 | What is listed and its figures (BR-INV-035, A2) | Invoices: one with two inventory lines in boxes of 24 and a GASTO line; one voided; one waiting for authorisation; one dated 100 days ago | `GET` | `200` | The two inventory lines only, newest first; `unitPrice` per box with IVA, `quantity` in base units, `unitCost` per unit without IVA; the voided, the waiting and the old invoice's lines absent (the old one present with `from` 100 days back) | api |
| TC-INV-038-03 | Filters, order and pages | Lines of two suppliers and three items over two dates, a tie on date | `supplierId`; `productId`; `q` an item's name without accents in lower case; `q` an invoice's number; `size=2&page=2`; `sort=invoiceDate` | Each filtered; pages stable | No line repeated across pages; ascending reverses the date and number | api |
| TC-INV-038-04 | Invalid parameters | none | `from` after `to`; a range of three years and a day; `from=2026-13-01`; `q` of 101; `sort=total`; `size=201`; `foo=1` | `400` each | `QUERY_PARAM_INVALID` with `param`; `SORT_FIELD_INVALID`; `PAGE_SIZE_INVALID` | api |
| TC-INV-038-05 | Permissions and tenants | A user with `product.read` only; one with `supplier_invoice.read` only; lines in tenant A | `GET` as each; as a user of B with A's `productId` | `403` with `supplier_invoice.read`, then `product.read`; `200` empty | Nothing of A in B's answer | api |
