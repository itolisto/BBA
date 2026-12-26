### UC-SAL-002: See a sale

**Goal:** The user reads a sale, its lines with the IVA split, its DTE, its entries and what happened to it.

**Description:** Returns the sale with its lines, totals, balance and due date, its FEL data, its entries (numbers and states) and, once reversed, the reversals, the reason and who voided it. The page shows the header, the receiver and the DTE (authorisation, series, number, certification date), and the lines: Producto, Descripción, Cantidad, Precio unitario, Importe, Descuento, Base, IVA, and Costo with `stock_cost.read`. Then the totals (Subtotal, Descuento, Base, IVA, Total; "Bienes" and "Servicios" under the base) and "Saldo" and "Vence" on credit. Since T-REF stage 4 (BR-SAL-050) the answer carries `refundOwed` (what the company owes back on the sale, 0 when nothing) and, on a live credit sale, `creditNoteAvailable` (what a further credit note can take: the total less the credit notes, pending ones included, the IVA withheld and the abonos; null otherwise); UC-SAL-001 takes `creditable=true` to list the sales a note can still take from. It links to each entry (with `journal.read`, UC-JRN-003) and to the customer (with `customer.read`, UC-CLI-002). "Anular venta" shows for a user with `sale.void`, or with `sale.void_till` for a sale the till covers (UC-SAL-004 A6), and the note buttons for `sale_note.create`; what is not available stays disabled with its reason (A6). Since V344 T-REF stage 1, `cashSession` carries the session's `status` (`ABIERTA`, `EN_REVISION`, `CERRADA`), for the store supervisor's button (`sale.void_till`, UC-SAL-004 A6; the button: T-TILL stage 3). **7b-2** (designed and built 2026-11-25): "Saldo" is the total less the sale's receipts, abonos and credit notes (BR-SAL-017, BR-SAL-050), "Pagada" when it is 0 and collected (A7); for a user with `receipt.read`, a section "Cobros" lists the receipts applied to the sale (Número, Fecha, Forma, Referencia, Monto aplicado, Estado; each a link to UC-SAL-008; "Sin cobros." when none), and "Registrar cobro" opens `/ventas/cobros/nuevo?cliente={customerId}&venta={id}` with this sale's balance prefilled for a user with `receipt.create` while it is `CERTIFICADO` with a balance. Its test cases are UC-SAL-009's (TC-SAL-009-01, TC-SAL-009-21). **12d** (built 2026-12-07, stage 3): a line sold off its list price shows its list price beside the unit price and "Autorizado por {supervisor}" with the reason and the time (`priceAuthorization`), and a discount its kind ("Descuento de asociado" with the rate, or "Descuento autorizado por {supervisor}" with the reason, `discountAuthorization`); the supervisor's name is read through `auth.api.CoSignatures.find` and `ActorDirectory`.

**V344 T-REF part 5b (web):** while `refundOwed` is above 0, the page shows "Por devolver al cliente" once (BR-SAL-050; on screen in TC-SAL-036-61, TC-SAL-064-10 and TC-SAL-064-12), with "Preparar reembolso" (`customer_refund.prepare` and `bank.read`; UC-SAL-063). On a credit sale, for a user with `customer_refund.read`, the card "Reembolsos de la factura" lists its refunds (Número, a link to UC-SAL-061; Fecha, Forma de pago, Monto, Estado), oldest refund date first, read through UC-SAL-060 (`saleId`), so a sale refunded in full still shows them; no card when there are none or the read fails, and "Ver los reembolsos de la factura" (`?venta=`) only when they do not fit one page of 50. On screen in TC-SAL-064-10.

**Slice 19c** (built 2026-12-09): the page of a sale of fixed assets (`assetSale` true) shows, for each line, the asset (`fixedAsset`: `id`, `code`, `description`) where a product would be, `product` absent; quantity 1, list price equal to the price, no discount, no cost. Its summary says so: "Venta de activos fijos", with the disposal entry's number among the entries of the asset's movement (UC-AST-013). The sale's void shows the asset back (UC-SAL-004).

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens a sale from the list, from a customer's page, from its entries (UC-JRN-003, for `sale.read`) or from the book; 7b-2: from a receipt's page (UC-SAL-008) |

**Preconditions:** Permission `sale.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-SAL-050, BR-SAL-001, BR-SAL-005, BR-SAL-010, BR-SAL-017, BR-SAL-023, BR-SAL-024, BR-SAL-031, BR-SAL-033, BR-SAL-034, BR-APR-005, BR-APR-007

**Prototype:** `verVenta` L3115. Deliberate differences: the parity table "Facturación y Ventas".

**Counts:** none.

**Slice 14f stage 3** (2026-12-11, BR-SAL-033, BR-SAL-034): the page shows the sale's `kind`; a sale applying advances "Anticipos aplicados" (each advance's number, date, amount, base and IVA) and its lines' advance share; an advance its balance and the sales that applied it, each with its status. Tested by TC-SAL-003-77 and TC-SAL-003-78.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens a sale |
| 2 | Web | Sends `GET /api/v1/sales/{id}` |
| 3 | System | Reads the sale under RLS with its lines and their products, the customer, the bank account (when cash on one, and only for `bank.read`), the branch and dimensions, the entries' and reversals' numbers (`Postings.states`), the names of who issued, asked the void and voided it, and the cancellation deadline (`SalesParameters.dteCancellationDeadline` of the sale's date and whether its customer is the consumer final: the end of the following month, or of the sale's own, BR-SAL-001); 7b-2: its receipts' applications through `receipt_application_sale_idx` (the balance, and `receipts` with `receipt.read`) |
| 4 | System | Answers `200` with the sale's shape plus `lines` and `voidableUntil` (ISO date, `null` unless `CERTIFICADO`), and `ETag` |
| 5 | Web | Shows the page; the state's tag and its note ("Pendiente de certificar: la factura se envió al certificador y se reintentará automáticamente."; "Anulación pendiente: …"); The note buttons and "Anular venta" follow the state, the term and the user's permissions (A6; the API decides); the void's confirmation says what would be owed back (`voidWouldOwe`, UC-SAL-004 A7). A voided sale that owes again shows it in a warning banner and offers "Registrar cobro" (a money receipt only, V344:R-79b; BR-SAL-050, UC-SAL-009 A9) |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `sale.read`, whether or not the id exists |

**E2: Not found** (at Step 3) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The id does not exist, belongs to another tenant, or is not a UUID. Answers `404` |
| 2 | Web | Shows the not-found state with a link to the list |

#### Alternative Flows

**A1: A rejected or voided sale** (at Step 5)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | "Rechazada" with the certifier's code and the note that the system reversed it and a new invoice must be issued with the data corrected; or "Anulada" with the reason, who voided it, when, and the reversals' numbers as links. No action is offered |

**A2: A cancellation refused** (at Step 5)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | A `CERTIFICADO` sale with `fel.cancelRefusalCode` shows the certifier's code of the last refused cancellation |

**A3: The ticket** (at Step 5) (slice 15b stage 6, D9; V231's `FacturaTienda`)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Imprimir ticket" |
| 2 | Web | Reads the company's legal name and NIT once (UC-ORG-001; a refusal keeps the company's name in the system), puts the ticket in the page and opens the browser's print: on paper only the ticket (the screen is `.no-print`, the ticket `.print-only`), letter portrait as every print (patterns.md, "Print"): the company, its NIT and the branch; "Factura electrónica" with the DTE's series, number, authorisation and certification (or "Pendiente de certificación"), "ANULADA" for a voided sale (`status` `ANULADA`, a rejected one too, whose DTE line reads "Rechazada por el certificador"); the sale's number and date, the cash session, who attended and the receiver; the lines (quantity, description with the unit price, amount); subtotal, discount, IVA and total; "Forma de pago" (Caja with the cash received and the change, card or bank with the reference, a mixed sale's two parts, or "Crédito, vence el …"). From the sale's own answer: no request of its own besides the company's profile. The ticket leaves the page when the print dialog closes (`afterprint`), so the browser's own print shows the page again |

**A4: Back, the entries and the focus** (at Step 5) (V338, C-BIL-1; web only)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Volver": the web returns to the sales list with its query, or to the cash session, the sale was opened from; when neither precedes it (a reload, a link from elsewhere) it goes to the sales list |
| 2 | User | Opens the sale's entry (accounting, cost or reversal) with `journal.read`: the link carries `?volver=/ventas/{id}?foco=<link>`; the entry's "Regresar al comprobante" (UC-JRN-003 A2) comes back here and the link that opened it takes the focus (the parameter `foco` is then dropped) |
| 3 | Web | After the ticket's print dialog closes (`afterprint`) the ticket leaves the page and the focus is on "Imprimir ticket", which is the reprint. There is no print window (patterns.md: never a pop-up) |

**A5: A sale to the consumer final** (at Step 5) (V344:R-74, R-74a; T-TILL stage 3, web only: the page says what UC-SAL-036 E3 and UC-SAL-004 A6 enforce)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | A certified sale whose receiver is `CF` offers neither "Crear nota de crédito" nor "Crear nota de débito", and tells a holder of `sale_note.create`, `sale.void` or `sale.void_till`, while today is within `voidableUntil`: "Consumidor Final: no admite notas de crédito ni de débito; solo se puede anular, hasta el {voidableUntil}. La anula el supervisor de tienda si se pagó toda en efectivo y esa caja sigue abierta, y si no, Finanzas; nunca quien la emitió." |
| 2 | Web | After that date: "Consumidor Final: el plazo para anular el DTE venció el {date}.", and nothing else. A named customer's sale keeps "… venció el {date}: corresponde una nota de crédito." for a holder of `sale.void`. The date is the server's: the web computes no term |
| 3 | Web | A refused cancellation (A2) says "… La factura sigue vigente." for the consumer final, and adds "corresponde una nota de crédito" only for a named customer |

**A6: An action that is not available** (at Step 5) (V344 N-110, T-NOTE stage N4; web only)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | With the permission, "Crear nota de crédito", "Crear nota de débito" (`sale_note.create`) and "Anular venta" (`sale.void`, or `sale.void_till` on a sale the till covers) that are not available stay, disabled, with one reason in words under the header, the most final first (the table); both note buttons share a line when they share the reason |
| 2 | Web | Without the permission they are hidden. The API decides what a button that is enabled may do |

| Action | Reason, in order | Line |
|---|---|---|
| Either note | The sale is `ANULACION_PENDIENTE` (said once, for the void too) | "La anulación está pendiente del certificador: no se emiten notas ni se pide otra anulación." |
| Either note | A sale of fixed assets | "{Notas}: la factura es una venta de activos fijos." |
| Either note | A sale that applied advances; a debit note on an advance | "…: la factura es un anticipo o aplica anticipos." |
| Either note | Not certified yet | "…: la factura aún no está certificada." |
| Credit note | Nothing left to credit (`creditNoteAvailable` 0, or an advance with no balance) | "…: no queda nada por acreditar." |
| Either note, enabled | The sale is more than 60 days old: a note dated within them is still taken (UC-SAL-036 E5, BR-TAX-003) | "…: pasaron los 60 días de la factura; solo se puede fechar hasta el {date}." |
| Void | `ANULACION_PENDIENTE` | the line above |
| Void | Today is after `voidableUntil` | "El plazo para anular el DTE venció el {date}: corresponde una nota de crédito." (without the advice on a sale that takes no credit note) |
| Void | The user issued it (E15) | "Usted emitió esta factura: debe anularla otra persona." |
| Void | Not certified yet | "Anular venta: la factura aún no está certificada." |
| Void | A note stands on it (UC-SAL-004 E20), read from the sale's notes (`GET /sale-notes?saleId=`; a failed read leaves the button and the dialog answers) | "Anular venta: no se puede mientras la factura tenga notas vigentes ({numbers})." |
| Void | `voidBlockedBy` (E6) | "Un cobro retuvo IVA de esta factura: anule primero ese cobro." / "Tiene una nota de abono aplicada: anúlela primero." |

An annulled or rejected sale shows none of the three: its banner says why (A1). A sale to the consumer final shows no note button and, past its term, no void button: A5's text says why. The page does not know a closed month, a live refund, a store-credit batch or a cash sale already credited in full: there the button stays and the API answers.

**A7: What lowered the balance** (at Step 5) (V344 N-110; web only)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | A live credit sale whose "Saldo" is below its total says under it "Rebajado por …" (BR-SAL-017, BR-SAL-050): "cobros" (`voidWouldOwe` or a listed posted receipt), "notas de crédito" (an authorised credit note of the sale, unless the collections cover the total: the note is then owed to the customer), "notas de abono" (`voidBlockedBy` `ABONO`) |
| 2 | Web | "Pagada" shows only when the balance is 0 and the collections cover the total, never for a sale a credit note brought to 0 (nor in "Facturas de venta", UC-SAL-001) |

**A8: A voided or voiding sale of goods** (at Step 5) (UC-SAL-004 E23; web)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | When the answer carries `goodsOutcome`, the sale's data says what happened to the goods ("Mercadería": "Bodega recibió las unidades" or "La mercadería nunca salió") and, when `goodsReference` is sent, "Recepción o acta" with its number |

#### API Endpoint

`GET /api/v1/sales/{id}`: synchronous. Answers the sale's shape plus `lines` and `voidableUntil`, and from 7b-2 `receipts` (`null` without `receipt.read`); `voidBlockedBy` (`VAT_WITHHELD`, `ABONO` or `null`) and `voidWouldOwe` (cents; `null` unless a live certified credit sale; UC-SAL-004 A7); `voidReturnsGoods` (a void would put units back, so it asks what happened to them: a live `PENDIENTE` or `CERTIFICADO` sale with product lines) and `goodsOutcome`, `goodsReference` (what the void's request said, else `null`; UC-SAL-004 E23; the list, UC-SAL-001, carries the three too); 12d: `discountKind`, `associateRate`, (stage 5) `discountSegment`, `segmentRate`, `discountAuthorization` and each line's `priceAuthorization` (`{ cosigner { id, name }, reason, authorizedAt }` or `null`; the list, UC-SAL-001, carries `discountKind`, `associateRate`, `discountSegment` and `segmentRate`, its authorisations `null`). `ETag` is the version (a receipt does not change the sale's version: the sale's row is not written).

**Sample Response** `200`, `ETag: "2"`, the lines only

```json
{ "lines": [ { "lineNo": 1, "product": { "id": "…", "code": "AB-001", "name": "Agua pura 600 ml", "unit": "unidad", "kind": "PRODUCTO", "active": true },
               "description": null, "quantity": 120000, "listPrice": 5000, "unitPrice": 5000, "amount": 600000, "discount": 10714,
               "base": 526148, "vat": 63138, "cost": 312000 },
             { "lineNo": 2, "product": { "id": "…", "code": "S001", "name": "Servicio de seguridad", "unit": "mes", "kind": "SERVICIO", "active": true },
               "description": "Noviembre 2026, puesto 3", "quantity": 1000, "listPrice": 520000, "unitPrice": 520000, "amount": 520000, "discount": 9286,
               "base": 455995, "vat": 54719, "cost": null } ],
  "voidableUntil": "2026-12-31" }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-002-01 | Sale page on screen | A sale the spec issues as the seller with a product line and a service line, certified | Open it from the list | The header, the DTE's authorisation, series and number, the lines with discount, base and IVA, the totals, "Saldo", "Vence", the two entries' numbers | The seller sees no "Anular venta"; the finance manager (`finanzas@example.test`) does | e2e |
| TC-SAL-002-02 | Body with lines and entries | A certified credit sale of two lines, one `PRODUCTO` | `GET /sales/{id}` as the accountant (`stock_cost.read`), then as a seller (no `stock_cost.read`) | `200`, `ETag` | Lines in order with `amount`, `discount`, `base`, `vat`, `listPrice`; `cost` set for the product line, then `null`; `entry` and `costEntry` `POSTED`; `voidableUntil` the last day of next month; `issuedBy` the issuer's name | api |
| TC-SAL-002-03 | A rejected and a voided sale | A sale rejected by the simulated certifier; a voided sale | `GET` each | `200` | `ANULADA`/`RECHAZADO` with `fel.rejectCode`, `balance` 0, both entries `VOIDED` with reversals, `voidedBy` `null`; `ANULADA`/`ANULADO` with `voidReason`, `voidedBy`, `fel.cancelledAt`; `voidableUntil` `null` | api |
| TC-SAL-002-05 | The bank account only for `bank.read` (2026-11-25) | A cash sale received on a bank account; the accountant (`bank.read`) and the auditor (`sale.read` only) | `GET /sales/{id}` and `GET /sales` as each | `200` each | The accountant's answers name `receivedIn.bankAccount` (id and name), the auditor's carry `receivedIn.kind` `BANK_ACCOUNT` and no `bankAccount` key, on the page and in the list | api |
| TC-SAL-002-06 | Who authorised the prices and the discount (12d; with TC-SAL-003-35, in `integrations`) | A sale with two lines off their list prices and a manual discount, each co-signed | `GET /sales/{id}` | `200` | Each line's and the discount's authorisation with the supervisor (not the seller), the reason and the time | api |
| TC-SAL-002-07 | The ticket (A3) | A card sale the seeded cashier issues at the counter in an open session | On its page "Imprimir ticket" (the browser's print replaced) | The print runs once; in the print media the ticket alone, with the DTE's series and number, the receiver, the total, "Tarjeta" and the voucher's reference | No ticket in the page before the click | e2e |
| TC-SAL-002-08 | Back from the sale and from its entry; the focus after the ticket (A4, V338 C-BIL-1) | A sale a cashier issued; a reader with `journal.read` | Opens the sale from the sales list with a query, "Volver"; opens it again, the entry link, "Regresar al comprobante"; reloads the sale, "Volver"; "Imprimir ticket", the dialog closes (`afterprint`), "Imprimir ticket" again | The list with its query; the entry with `volver` and the button "Regresar al comprobante"; the sale with the focus on the entry link; the sales list when nothing precedes the sale; the ticket leaves the page, the focus is on "Imprimir ticket" and the second press prints again | | e2e |
| TC-SAL-002-04 | Not found, tenant isolation, no permission | A sale of tenant A; a user without `sale.read` | `GET` it as a user of B; a random id; `abc`; as the user without the permission | `404 RESOURCE_NOT_FOUND` three times; `403 AUTH_FORBIDDEN` with `sale.read` | | api |
| TC-SAL-002-20 | A sale to the consumer final takes no note (A5) | A cash sale to the consumer final and one to a named customer, issued by the cashier | Open them as the cashier and as the finance manager; then with `voidableUntil` past and a refused cancellation (by `page.route`) | No note button; the text with `voidableUntil`; "Anular venta" for the finance manager only; after the term only that it ended, and no advice of a credit note; the named customer keeps the button and the advice | BR-SAL-001, V344:R-74 | e2e |
| TC-SAL-002-21 | The store supervisor voids at the till on screen (UC-SAL-004 A6) | Two cash sales and a card sale to the consumer final in the cashier's open session | The supervisor voids one; opens the card sale; opens "Anular venta" on the other, the cashier closes the session, confirms, cancels | The first `ANULADA`; no button on the card sale; the dialog says "No tiene permiso para esta acción.", and the page read again offers no button | V344:R-74a | e2e |
| TC-SAL-002-22 | What a void would meet and would owe | An untouched credit sale, one partly collected, one with an abono, one whose receipt withheld IVA, a cash sale and a voided one | `GET /sales/{id}` of each | `200` | `voidBlockedBy` `null`, `null`, `ABONO`, `VAT_WITHHELD`; `voidWouldOwe` 0, what was received, 0, the whole applied; both `null` on the cash sale and the voided one | api |
| TC-SAL-002-30 | Why an action is not available (A6, A7) | A credit sale of the seller, an advance and a sale the administrator issued; the states the seeds lack (pending, being voided, an asset sale, past the terms) set in the answer by `page.route` | As the administrator: each state; a discount note of the whole sale requested, then authorised; as the auditor; after the void | Each button enabled, disabled with its line, or absent; "Rebajado por notas de crédito." and no "Pagada"; the auditor and the voided sale see no button and no line | V344 N-110 | e2e |
| TC-SAL-002-09 | What is owed and the note's ceiling (BR-SAL-050) | A paid sale, a credited one and a cash sale | `GET` the sales and the list with `creditable=true` | `refundOwed`, `creditNoteAvailable`; only sales a note can take from | The ceiling counts pending notes | api |
| TC-SAL-002-10 | Another company | Two companies, one with something owed | Read as the other | `404` | No movement of another company is seen | api |
