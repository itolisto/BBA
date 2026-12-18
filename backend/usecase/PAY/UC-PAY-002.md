### UC-PAY-002: See a supplier invoice

**Goal:** The user reads an invoice, its lines with the IVA split, its entry and the order it bills.

**Description:** Returns the invoice with its lines, its totals, its balance and due date, the entry it posted (number and state) and, once voided, the reversal's number, the reason and who voided it. The page shows the header, the lines (Tipo, Artículo or Descripción, Cuenta, Cantidad, Precio unitario, Importe, Base, IVA), the totals (Base, IVA, Total), "Saldo", "Vence", links to the entry (for a user with `journal.read`, UC-JRN-003) and to the order (with `purchase_order.read`, UC-PUR-002), and "Anular factura" for a user with `supplier_invoice.void` while it is `CONTABILIZADA` (UC-PAY-004). **6c-2 (built):** the balance subtracts the posted payments, and for a user with `payment.read` the page has a section "Pagos" (Fecha, Número, Método, Referencia, Monto aplicado, Estado, each row a link to the payment, UC-PAY-007; "Sin pagos." when none); "Anular factura" is offered only while the balance equals the total and no payment is pending (UC-PAY-004 E4, E12). Tested under UC-PAY-009 (TC-PAY-009-02).

**Revision 12c (slice 12c stage 2, list approved by the user 2026-12-07; BR-PUR-008, BR-INV-016):** each line also answers `presentation`, `factor`, `quantity` in presentations and `baseQuantity`; `unitPrice` is per presentation.

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens an invoice from the list, from an order's page or from its entry (UC-JRN-003) |

**Preconditions:** Permission `supplier_invoice.read`.

**Postconditions (Success):** none; a read.

**Revision 12c, the waiting invoice (slice 12c stage 3, list approved by the user 2026-12-07; BR-PUR-009, BR-PAY-021..023):** the invoice also answers `postedAt` and `postedBy` (`null` while it waits; for an invoice recorded before 12c, its recording), `discardReason`, `discardedAt` and `discardedBy` (once discarded), `stockDate` and `entry` `null` until it posts, each line's `authorizedExcess` (thousandths of the base unit its authorisation let it bill above its order line's pending, BR-PUR-004), `rounds` (its authorisation's rounds, newest first, each with its steps: kind, actor, time and a rejection's reason) and, while it is `PENDIENTE_AUTORIZACION` or `DIFERENCIA_RECHAZADA`, `differences`: its differences with its order **as they stand now**, compared again under no lock (`kind` `PRICE` with the order line's and the invoice line's price and units per presentation, `QUANTITY` with the order line's pending and what the line bills, both in thousandths of the base unit, or `OPEN_ORDER_NOT_BILLED` for a bulk-recorded DTE, UC-INT-005 A3); an empty list means the differences its round was opened on are gone, and its authorisation answers `PAY_DIFFERENCES_CHANGED` (UC-PAY-012 E6). Since the user decisions of 2026-12-07 it also answers, while it waits, `differencesChanged` (`PENDIENTE_AUTORIZACION` only: true when the differences as they stand are not those its round was opened on, so it is compared again, UC-PAY-014 A2; `null` otherwise) and `orderPendingRevision` (the number of its order's pending revision, during which nothing is authorised or compared, UC-PAY-012 E9, UC-PAY-014 E4; `null` when none). Web (stage 5): the section "Diferencias con la orden" and the actions "Autorizar", "Rechazar diferencia", "Comparar con la orden" and "Descartar". Tested by TC-PAY-003-40, TC-PAY-012-01, TC-PAY-012-07, TC-PAY-013-01, TC-PAY-014-05, TC-PAY-015-01.

**Revision 14b stage 2 (BR-PAY-041):** the invoice answers `support` as UC-PAY-001; the page shows "Documento no FEL", the support with "Ver soporte" (a PDF downloads, an image opens, ADR-0019) and "Soporte revisado por {name} el {date}", or "Marcar soporte revisado" (UC-PAY-037) to a holder of `supplier_invoice.post` who did not record it.

**Revision 14c-1 stage b (2026-12-11; BR-PAY-032, BR-PAY-046):** the answer adds `payable`, `advance` `{ id, number, applied, isr }` or null and `independentOfAdvance` (true when the supplier had open advances and the invoice applied none, else null); `balance` is the payable part less what is paid; the ISR withheld at the application is in `isr.withheld`, and `isr.suggested` is 0 then (TC-PAY-003-61).

**Revision B3 (V270, T-BUD B3, the list approved 2026-12-14; ADR-0029, BR-PUR-026, BR-PUR-027, BR-REP-034):** each line answers its `cell` `{ account, costCenter, businessLine }`, the account and dimensions the line posts, or will post, to (BR-PUR-027): a posted invoice's, as its entry line carries them; a waiting one's, resolved as the posting would (an `INVENTARIO` line the item's inventory account and business line, else the invoice's; the others their account and the invoice's business line; the cost centre the invoice's; an `IMPORTACION` line and a late cost the role's account, so `cell.account` is null); `account` keeps its meaning.

**Rules:** BR-PAY-008, BR-PAY-013, BR-PAY-021, BR-PUR-009, BR-PAY-041, BR-APR-005, BR-PUR-027, BR-REP-034

**Prototype:** the row of "Documentos contabilizados" L7736 with its "Partida" button (the prototype has no invoice page). Deliberate differences: rows of "Prototype parity".

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens an invoice |
| 2 | Web | Sends `GET /api/v1/supplier-invoices/{id}` |
| 3 | System | Reads the invoice under RLS with its lines, their products and accounts, the supplier, the branch, the cost centre, the business line, the project, the order, the entry's and the reversal's numbers (`Postings.states`) and the names of who recorded and voided it; 6c-2: its payments' lines through `supplier_payment_line_invoice_idx` (the balance, `pendingPayments`, and `payments` with `payment.read`) |
| 4 | System | Answers `200` with the invoice's shape plus `lines`, and `ETag` |
| 5 | Web | Shows the page; "Anular factura" follows the status and the user's permissions (the API decides), disabled with the reason for its recorder (BR-APR-007, UC-PAY-004 E13) |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `supplier_invoice.read`, whether or not the id exists |

**E2: Not found** (at Step 3) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The id does not exist, belongs to another tenant, or is not a UUID. Answers `404` |
| 2 | Web | Shows the not-found state with a link to the list |

#### Alternative Flows

**A1: A voided invoice** (at Step 5)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Shows "Anulada" with the reason, who voided it and when, and the reversal's number as a link; no action is offered |

**A2: The budget hint** (at Step 2) (BR-REP-034, ADR-0029; web, B3 stage 4): with `budget_availability.read` or `budget.read`, the web asks UC-PUR-033 for the cells of the invoice's lines and UC-REP-040 for each cell with an account, with the invoice date's month and the line's base (IVA credited out); beside the line it shows "Disponible Q…" and the state, and a notice when the line would leave the cell below zero or at or above the year's threshold. Authorising and posting go on exactly as without it: nothing is stored on the invoice and nothing is refused because of a budget (R-24). It shows on an invoice that waits (`PENDIENTE_AUTORIZACION`, `DIFERENCIA_RECHAZADA`); a posted one is in the Real, so no amount is added (UC-REP-040 A1).

#### API Endpoint

`GET /api/v1/supplier-invoices/{id}`: synchronous. Answers the invoice's shape plus `lines`. `ETag` is the version.

**Sample Response** `200`, `ETag: "1"`, the lines only

```json
{ "lines": [ { "lineNo": 1, "kind": "INVENTARIO", "orderLineNo": null,
               "product": { "id": "…", "code": "AB-001", "name": "Agua pura 600 ml", "unit": "unidad", "active": true },
               "description": null, "account": { "id": "…", "code": "113010201", "name": "…" },
               "quantity": 12000, "unitPrice": 44800, "amount": 537600, "base": 480000, "vat": 57600 },
             { "lineNo": 2, "kind": "GASTO", "orderLineNo": null, "product": null, "description": "Servicio de fumigación de bodega",
               "account": { "id": "…", "code": "…", "name": "…" },
               "quantity": 1000, "unitPrice": 112000, "amount": 112000, "base": 100000, "vat": 12000 } ] }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-002-01 | Invoice page on screen | An invoice the spec records as the accountant, billing part of an order | Open it from the list | The header, the lines with base and IVA, the totals, "Saldo", "Vence", the entry's number and the order's number as links | The accountant sees no "Anular factura"; the finance manager (`finanzas@example.test`) does | e2e |
| TC-PAY-002-02 | Body with lines and entry | A recorded invoice of two lines, one `INVENTARIO` | `GET /supplier-invoices/{id}` | `200`, `ETag` | Lines in order with `amount`, `base`, `vat`; the `INVENTARIO` line's `account` is the `INVENTORY` role's; `entry` `POSTED`; `reversal` null; `recordedBy` the caller's name | api |
| TC-PAY-002-03 | A voided invoice | A voided invoice | `GET` it | `200` | `status` `ANULADA`, `balance` 0, `entry.status` `VOIDED`, `reversal` with its `RV` number, `voidReason`, `voidedBy` | api |
| TC-PAY-002-04 | Not found, tenant isolation, no permission | An invoice of tenant A; a user without `supplier_invoice.read` | `GET` it as a user of B; a random id; `abc`; as the user without the permission | `404 RESOURCE_NOT_FOUND` three times; `403 AUTH_FORBIDDEN` with `supplier_invoice.read` | | api |
| TC-PAY-002-05 | The support on the page (revision 14b stage 2) | A `NOFEL` invoice with a PDF support | Read it; open it on screen | `support.download` a link that saves the file | The page shows the type "Documento no FEL", "Ver soporte" and, to another person, "Marcar soporte revisado" | api, e2e |
| TC-PAY-002-06 | A waiting invoice's cells are resolved as its posting will (B3; BR-PUR-027) | An approved order; an item with its own account and business line; a price above the order's | Record the invoice (it waits); read it | `lines[0].cell`: the item's account and business line, the invoice's cost centre | No entry yet | api |
