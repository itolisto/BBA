### UC-PUR-010: List a supplier's orders open for invoicing

**Goal:** The accountant finds the orders of a supplier that an invoice may bill, with what is still pending on each line.

**Description:** For one supplier, returns its orders in `APROBADA` or `FACTURADA_PARCIAL` that still have a pending quantity (BR-PUR-005), oldest first, each with its lines that have a pending quantity: the ordered, invoiced and pending quantities, the unit price and the amount pending. The pending quantity is the line's quantity minus what the live supplier invoices bill (BR-PUR-004), summed when asked, never stored. The record page's "Facturar una OC" (UC-PAY-003 A1) lists them for the supplier chosen and fills the invoice's lines from the one picked. A read: nothing is locked; UC-PAY-003 checks the pending quantity again under the order's lock. Since slice 12c stage 4 an order with a pending revision is not listed until the revision is approved, rejected or withdrawn (BR-PUR-010; tested by TC-PUR-011-02).

**Revision 12c (slice 12c stage 2, list approved by the user 2026-12-07; BR-PUR-008, BR-INV-016):** each open line also answers its `presentation` and `factor`; `quantity`, `invoicedQuantity` and `pendingQuantity` are base units, `unitPrice` is per presentation, and `pendingAmount` is pending × price / (1000 × factor), half up once. The invoice form converts the pending to the invoice line's presentation, or puts it in the base unit when it is not a whole number of them. Tested by TC-PUR-010-05.

| Field | Value |
|---|---|
| Primary Actor | Accountant |
| Trigger | Chooses a supplier on the record page of a supplier invoice; opens "Facturar una OC" |

**Preconditions:** Permission `supplier_invoice.post` (who may bill an order; `purchase_order.read` is not needed).

**Postconditions (Success):** none; a read.

**Revision 12c, the waiting invoice (slice 12c stage 3, list approved by the user 2026-12-07; BR-PUR-004 as revised):** the pending is the line's quantity plus the authorised excess of its posted lines, minus what posted invoices bill and what waiting invoices hold, never below 0; each line also answers `heldQuantity`, and `invoicedQuantity` counts posted invoices only. An order whose lines are all held by waiting invoices is not listed. Tested by TC-PAY-003-40.

**Revision B3 (V270, T-BUD B3, the list approved 2026-12-14; ADR-0029, BR-PUR-026, BR-PUR-027, BR-REP-034):** each open order answers its `businessLine` and each open line its `account` (the order line's, null for `INVENTARIO` and for an order saved before B3) and its `cell` (BR-PUR-027), so the invoice that bills the order proposes the account and the business line (editable) and the web can ask the hint (UC-REP-040) with them.

**Rules:** BR-PUR-004, BR-PUR-005, BR-APR-005, BR-PUR-026, BR-PUR-027

**Prototype:** "Órdenes de compra disponibles para convertir" of `invoicesView` L7735, `openOrdersForSupplier` L7724, `pendingQty` L7720, `pendingAmount` L7721. Deliberate differences: rows of "Prototype parity" (here and in `UseCase-PAY.md`).

**Counts:** none: the list is bounded (a supplier's open orders, tens at most) and not paged.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Chooses a supplier on the record page and opens "Facturar una OC" |
| 2 | Web | Sends `GET /api/v1/purchase-orders/open-for-invoice?supplierId=…` |
| 3 | System | Validates the parameters; reads under RLS the supplier's orders in `APROBADA` or `FACTURADA_PARCIAL` (`purchase_order_supplier_idx`), their lines, and the quantities their live supplier invoice lines bill (`supplier_invoice_order_idx`); keeps the lines with a pending quantity above 0 and the orders with such a line; computes each line's pending amount (pending quantity × unit price / 1000, rounded half up) and the order's |
| 4 | System | Answers `200` with the orders, oldest order date first |
| 5 | Web | Offers the orders in the combobox "Facturar una OC", one option each: the order's number, then "fecha · sucursal · pendiente Q…" (`invoiceForm.orderOption`; no order total, and no lines until one is picked); picking one fills the invoice's lines with the pending quantities and the order's prices, each with "Línea N de la orden · pendiente X" under it |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `supplier_invoice.post` |
| 2 | Web | A user without it never reaches the record page |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `supplierId` missing or not a UUID, or an unknown parameter (`sort`, `page` and `size` included: the order is fixed and the list is not paged): `400 QUERY_PARAM_INVALID` with `params.param` |

#### Alternative Flows

**A1: Nothing open** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A supplier with no open order, an unknown supplier or another tenant's answers `200` with no items |
| 2 | Web | "Facturar una OC" says the supplier has no approved orders pending invoicing; the invoice is direct |

#### API Endpoint

`GET /api/v1/purchase-orders/open-for-invoice`: synchronous. **Not paged** (a bounded list, at most the supplier's open orders). Parameters: `supplierId` (required). Sort: order date ascending, then number ascending, fixed (no `sort` parameter); lines by `lineNo`. Served by `purchase_order_supplier_idx (tenant_id, supplier_id, order_date)` and, for the billed sums, `supplier_invoice_order_idx` with the lines' primary key.

**Sample Response** `200`

```json
{ "items": [ { "id": "…", "number": "OC-2026-000001", "orderDate": "2026-11-23", "status": "FACTURADA_PARCIAL",
               "branch": { "id": "…", "code": "0101", "name": "Sucursal Centro", "active": true },
               "total": 690000, "pendingAmount": 420000,
               "lines": [ { "lineNo": 1, "kind": "INVENTARIO",
                            "product": { "id": "…", "code": "AB-001", "name": "Agua pura 600 ml", "unit": "unidad", "active": true },
                            "description": null, "quantity": 12000, "invoicedQuantity": 6000, "pendingQuantity": 6000,
                            "unitPrice": 45000, "pendingAmount": 270000 },
                          { "lineNo": 2, "kind": "GASTO", "product": null, "description": "Servicio de fumigación de bodega",
                            "quantity": 1000, "invoicedQuantity": 0, "pendingQuantity": 1000, "unitPrice": 150000, "pendingAmount": 150000 } ] } ] }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400).

#### Test Cases

The screen path is TC-PAY-003-02 (billing part of an order, then the rest).

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PUR-010-01 | Open orders and their pending | Orders of supplier S: one `APROBADA`; one `FACTURADA_PARCIAL` billed 6 000 of 12 000 on line 1 by a live invoice and 1 000 more by a voided one; one `FACTURADA`; one pending review; one cancelled; an `APROBADA` order of another supplier | `GET …/open-for-invoice?supplierId=S` | `200` with the `APROBADA` and the `FACTURADA_PARCIAL` orders only | The partial order's line 1 has `invoicedQuantity` 6 000 and `pendingQuantity` 6 000 (the voided invoice does not count) and `pendingAmount` 270000; a fully billed line is left out; the order's `pendingAmount` sums its lines' | api |
| TC-PUR-010-02 | Fixed order and no sort | Two open orders of S on two dates, two on one date | none; `sort=number`; `page=2` | Oldest date first, then number ascending; `400 QUERY_PARAM_INVALID` with `params.param` `sort`, then `page` | | api |
| TC-PUR-010-03 | Invalid parameters | none | No `supplierId`; `supplierId=abc`; `foo=1` | `400 QUERY_PARAM_INVALID` each | `params.param` names the parameter | api |
| TC-PUR-010-04 | Tenant isolation and no permission | An open order of a supplier of tenant A; the purchasing reviewer (no `supplier_invoice.post`) | `GET` as the accountant of B with A's supplier; as the reviewer | `200` with no items; `403 AUTH_FORBIDDEN` with `params.permission` `supplier_invoice.post` | A's order does not show | api |
| TC-PUR-010-05 | Pending in base units, priced per presentation (slice 12c stage 2) | An approved order with 2 `CAJA` of 24 at Q240.00, 30 units invoiced | `GET …/open-for-invoice` | The line: `presentation` `CAJA`, `factor` 24, `quantity` 48000, `invoicedQuantity` 30000, `pendingQuantity` 18000, `pendingAmount` 18000 (18 units at Q10.00) | | api |
| TC-PUR-010-06 | An open order proposes its lines' accounts and cells and its business line (B3; BR-PUR-026, BR-PUR-027) | An approved order with an inventory line (an item with its own account and business line) and a `GASTO` line, a business line and a cost centre | `GET …/open-for-invoice`; then record the invoice that bills it with those proposals | `businessLine` on the order, `account` and `cell` on each line; the posted invoice's `cell`s equal the proposals and the order's own | Item's account and line; the others the order's line | api |

---
