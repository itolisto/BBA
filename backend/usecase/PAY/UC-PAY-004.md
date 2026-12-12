### UC-PAY-004: Void a supplier invoice

**Revised by slice 14d-1 (E19):** an invoice a live credit note (UC-PAY-050) or a live debit note (UC-PAY-003 `NDEB`) cites is not voided: `409` `PAY_CREDIT_NOTE_IN_USE` with `params.note` the first note's number, read after the supplier's lock; the note is voided first. Its payable part is `total - advance - credit notes` (BR-PAY-049) wherever the payables, the aging, the statements and the cash-flow projection read it.

**Goal:** A person other than the one who records invoices cancels one recorded by mistake, without erasing it.

**Description:** Voids a `CONTABILIZADA` invoice with a reason, while nothing is paid on it and, for each of its inventory lines, no movement of another document followed its stock entry, a later supplier invoice whose stock there is all undone aside, and since 2026-11-25 a later voided sale too (BR-PAY-011, BR-INV-012 as widened). In one transaction: reverses its entry through `ledger.api.Postings.voidFor` (BR-JRN-014), dated like the entry, so a closed period refuses the void (BR-JRN-005); takes its stock out with `ANULACION_COMPRA` movements of exactly the quantity and value it put in, dated the void's business date (BR-INV-012, BR-INV-009); gives the order it bills its quantities back, so the order becomes `FACTURADA_PARCIAL` or `APROBADA` (BR-PUR-004); lowers the supplier's balance by its total. The invoice stays listed as `ANULADA` with its number (BR-NUM-002); its DTE can be recorded again (BR-PAY-002). **6c-2 (built; finding L2 of the security review of 6c-1):** "nothing is paid" becomes real: an invoice with a posted payment answers `PAY_INVOICE_PAID` (E4) and one with a payment pending approval `PAY_INVOICE_PAYMENT_PENDING` (E12), both read under the invoice's lock, which every payment writer takes first, and refused again by the database at commit; a payment voided first frees it (UC-PAY-010). Tested under UC-PAY-008 (TC-PAY-008-15) and UC-PAY-010 (TC-PAY-010-03).

| Field | Value |
|---|---|
| Primary Actor | Finance manager |
| Trigger | "Anular factura" on the invoice's page, writes the reason and confirms |

**Preconditions:** Permissions `supplier_invoice.read` and `supplier_invoice.void`. The user did not record the invoice (BR-APR-007). The invoice is `CONTABILIZADA`, unpaid (6c-2: no posted and no pending payment applies to it), and its stock not moved since. The period of its date is open.

**Postconditions (Success):** The invoice `ANULADA` with `void_reason`, `voided_at`, `voided_by`, its `version` one higher; its entry `VOIDED` with a reversal `RV` (UC-JRN-004's postconditions); an `ANULACION_COMPRA` movement per inventory line; the order's status back (its `version` one higher); `supplier_balance` lowered by the total; an `audit_event` `supplier_invoice.void` (INFO) with the number, the reason, the reversal's number and the order's new status, and the ledger's `journal_entry.void` and `journal_entry.post`.

**Revision 12c (slice 12c stage 3, list approved by the user 2026-12-07; BR-PUR-004 as revised):** the order a voided invoice bills takes its status from what its posted invoices still bill: `APROBADA` when none, `FACTURADA` when every line's posted quantity reaches its quantity (an authorised excess elsewhere may cover it), else `FACTURADA_PARCIAL` (TC-PAY-012-01, TC-PAY-012-02). The stock exit and the entry's reversal are unchanged; an invoice posted at its authorisation is voided as any other.

**Revision 19a stage 2 (the 19 list approved by the user 2026-12-07; BR-AST-013, widening BR-PAY-011):** after the supplier's lock, the invoice's live assets are locked `FOR NO KEY UPDATE` in id order (`purchasing.api.FixedAssetIntake.checkVoid`), and after the entry's void they are set `ANULADO` with the invoice's reason, the voider and the time, one `audit_event` `fixed_asset.void` (WARNING) each (`FixedAssetIntake.voided`), pending and completed alike (UC-AST-004's TC-AST-004-04). Since stage 4 (built 2026-12-08) `checkVoid` refuses while one of them has a live depreciation (`409 AST_ASSET_DEPRECIATED`, E14); its runs are voided first (UC-AST-009). Since slice 19b stage 1 (built 2026-12-08) it also refuses while a movement of one of them waits (`409 AST_MOVEMENT_PENDING`, E16); the movement is decided first (UC-AST-013, UC-AST-014). An invoice without asset lines voids as before.

**Revision 16e-a (2026-12-12; BR-PUR-024, provisional on a-65):** the void of a cost after an import file's close (an invoice with `late_cost`) is allowed on the closed file: after the entry's void, each `COSTO_POSTERIOR` movement of the document is undone by an `ANULACION_COSTO_POSTERIOR` at its own value on the void's date, only while the stock stands as that movement left it and no other document moved the product at the branch since (else `409 PAY_STOCK_MOVED`, E4, with `line` 1 and the product's code, nothing written). A cost with no part in stock has no movement and voids with its entry alone. Tested by TC-PAY-004-90, TC-PAY-004-91.

**Revision 14c-1 stage b (2026-12-11; BR-PAY-032, BR-PAY-046, BR-PAY-028's stance):** an invoice applying an advance gives the application back with its void: after the supplier's lock the advance is locked `FOR NO KEY UPDATE`, and when giving its application back would leave the advance below 0 (the ISR to recover it added already applied by a later invoice) the void is refused (E18); then the invoice's withholding (source `SUPPLIER_INVOICE`) `FOR NO KEY UPDATE`; while a payment to SAT holds it (`EN_PAGO_SAT` or `PAGADA_SAT`) the void is refused (E15), else it turns `ANULADA`. The entry's reversal mirrors the advance's lines, the advance's balance comes back by the applied part less the ISR, and C-004 falls by the payable part only (E4 counts the payments of that part). The audit event adds `advanceReleased` (the applied part, when above 0). Tested by TC-PAY-004-23..25.

**Rules:** BR-PAY-011, BR-PUR-004, BR-INV-009, BR-INV-012, BR-JRN-004, BR-JRN-005, BR-JRN-014, BR-APR-005, BR-APR-007, BR-AST-013, BR-PAY-032, BR-PAY-046, BR-PAY-028

**Prototype:** none: the prototype voids no purchase document (inventory section 8). The sale's void (`anularVenta` L1018) is its one document that reverses its entries.

**Lock order:** the invoice `FOR NO KEY UPDATE` → the order (when it bills one) → the supplier → (14c-1) the advance it applies → the invoice's assets in id order (since slice 19a stage 2) → (14c-1) its withholding → `Postings.voidFor` → the stock exits in product id order ("Entities", "Lock order").

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Anular factura"; the dialog names the invoice and its entry, says the entry will be reversed, the stock taken out and the order's quantities given back, and that the invoice stays visible as annulled; asks for the reason (required, up to 500 characters). The user writes it and confirms |
| 2 | Web | Sends `POST /api/v1/supplier-invoices/{id}/void` with `{ "reason": "…" }` and `If-Match: "<version>"` |
| 3 | System | Validates the body (`reason` 1 to 500 after trimming) |
| 4 | System | In one transaction: locks the invoice `FOR NO KEY UPDATE` where the id matches; checks the user did not record it (E13), that it is `CONTABILIZADA`, then the version, then that its balance equals its total (6c-2: no posted payment applies to it, E4) and that no payment pending approval applies to it (E12), reading `supplier_payment_line` under the invoice's lock; when it bills an order, locks the order; locks the supplier (`Suppliers.lock`); reverses the entry through `Postings.voidFor(SUPPLIER_INVOICE, id, reason)` (the period shared and open, the next `RV` number, the reversal on the entry's date, UC-JRN-004 step 5); takes the stock out through `StockEntries.purchaseVoid`, which locks the products in id order, checks for each product that no movement of another document follows the invoice's first `COMPRA` movement at the branch (a movement of a supplier invoice with as many `ANULACION_COMPRA` as `COMPRA` movements of the product at the branch does not count), and inserts, in the reverse order of the entries, an `ANULACION_COMPRA` per inventory line dated today's business date with the quantity and value of its `COMPRA`; sets the invoice `ANULADA` with the reason, who and when, raising its version (the balance trigger lowers `supplier_balance`); sets the order's status from the new sums (`FACTURADA_PARCIAL` when some quantity is still billed, else `APROBADA`); inserts the `audit_event` |
| 5 | System | Answers `200` with the invoice and the new `ETag` |
| 6 | Web | Shows "Se anuló la factura." and the page in its new state |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `supplier_invoice.void` |
| 2 | Web | A user without it sees no "Anular factura" |

**E2: Not found** (at Step 4) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `404` for an unknown id, another tenant's, or not a UUID |

**E3: Already voided** (at Step 4) `PAY_INVOICE_STATUS_INVALID` (BR-PAY-011)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The invoice is `ANULADA`, also when two voids run at once and the other got there first. Answers `409` with `params.status`; nothing changes. Since slice 12c stage 3 (BR-PAY-011 as revised) also for an invoice that never posted: `PENDIENTE_AUTORIZACION`, `DIFERENCIA_RECHAZADA` or `DESCARTADA` (a waiting invoice is discarded, UC-PAY-015; TC-PAY-012-06) |

**E4: Paid** (at Step 4) [api] `PAY_INVOICE_PAID` (BR-PAY-011)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Its balance is below its total: a posted payment applies to it. Answers `409` with `params.balance` and `params.total`; nothing changes. Reachable since increment 6c-2, tested by TC-PAY-010-03 |
| 2 | Web | Says the invoice has payments applied, which must be voided first (UC-PAY-010); "Anular factura" is not offered while the balance is below the total |

**E5: Its stock has moved since** (at Step 4) `PAY_STOCK_MOVED` (BR-PAY-011, BR-INV-012)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | For an inventory line, a movement of another document (a transfer, a later purchase still recorded, a live sale, an opening, or, designed with slice 17-adj, a stock adjustment's) follows the invoice's stock entry of that product at the branch. A later supplier invoice whose stock of the product at the branch is all taken out (voided first) does not count (BR-INV-012 as revised by the user on 2026-11-23), nor, since 2026-11-25, a later sale whose stock there is all returned (voided or rejected: BR-INV-012 as widened by the user; TC-PAY-004-12). As the trigger does, the exits must also meet the stock exactly as each `COMPRA` left it: a sale fully returned whose `VENTA` came before the `COMPRA` and its `ANULACION_VENTA` after leaves the stock above that, so it blocks too, with this code and never a `500` (security review 2026-11-25, L1; TC-PAY-004-13). Answers `409` with `params.line` (1-based, the first such line) and `params.product` (code); nothing changes |
| 2 | Web | Says the product has moved since the invoice was recorded (a later purchase still recorded, a transfer or another movement), so the invoice cannot be voided; a later purchase can be voided first; otherwise a correction waits for the adjustments of increment 6 or a supplier credit note |

**E6: Period closed** (at Step 4) `JRN_PERIOD_CLOSED` (BR-JRN-004, BR-JRN-005, BR-PAY-011)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The period of the invoice's date is closed. Answers `409` with `year` and `month`; nothing changes and no number is taken Since slice 13b the entry's closed month alone no longer refuses: the reversal is dated today in the current month (UC-JRN-004 A4, BR-JRN-019); `JRN_PERIOD_CLOSED` then names the current month, closed too. |
| 2 | Web | Says the period is closed |

**E7: No reason** (at Step 3) [api] `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A missing, `null` or blank `reason`: `REQUIRED`; over 500: `TOO_LONG`; any other field: `UNKNOWN_FIELD`. Answers `400` |
| 2 | Web | The dialog keeps the confirm button disabled until there is a reason |

**E8: Stale version** (at Step 4) `VERSION_CONFLICT`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The version does not match and the invoice is still `CONTABILIZADA`. Answers `412` with `params.current` |
| 2 | Web | Reloads the invoice |

**E9: Missing `If-Match`** (at Step 3) [api] `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `428` |

**E10: Waited too long for a lock** (at Step 4) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A close of the period, or another writer of the order, the supplier or a product, holds it past the lock timeout: `503` with `Retry-After`; nothing changes |

**E11: The stock refuses the date** (at Step 4) [api] `INV_MOVEMENT_BEFORE_LAST` (BR-INV-009), decided with the build of 6c-1

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No other document moved the product, but its last movement at the branch is dated after today (a data fix or a clock moved back), so today's exit would break the sequence. `StockEntries` answers under the product's lock, never the trigger: `409` with `params.product` (code) and `params.lastDate`; nothing changes |

**E12: A payment pending approval applies to it** (at Step 4) [api] `PAY_INVOICE_PAYMENT_PENDING` (BR-PAY-011), built with increment 6c-2

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A payment `PENDIENTE_APROBACION` names the invoice (it holds part of its balance, BR-PAY-013). Answers `409` with `params.payment` (the payment's number); nothing changes. The payment is rejected first (UC-PAY-011), then the invoice can be voided. Tested by TC-PAY-008-15 |
| 2 | Web | Says which payment is pending, with a link to it for a user with `payment.read` |

**E13: The recorder voids it** (at Step 4) `JRN_VOID_BY_AUTHOR` (BR-APR-007), the user's decision 2026-11-25

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The user recorded the invoice (`created_by`), administrator included. Answers `422` with `params.document` `SUPPLIER_INVOICE`; nothing changes. The database refuses it too (`supplier_invoice_guard: `voided_by` equal to `created_by``) |
| 2 | Web | For its recorder, the invoice's page shows "Anular factura" disabled with "Usted registró esta factura: debe anularla otra persona." (UC-PAY-002) |

**E14: An asset of the invoice has a live depreciation** (at Step 4, under the assets' locks) `AST_ASSET_DEPRECIATED` (BR-AST-013; slice 19a stage 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | One of the invoice's live assets has a live depreciation: `409` with `params.code` the first such asset's code; nothing changes. The runs that depreciated it are voided first (UC-AST-009), latest month first |

**E16: A movement of one of the invoice's assets waits** (at Step 4, under the assets' locks, after E14) `AST_MOVEMENT_PENDING` (BR-AST-013; slice 19b)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | One of the invoice's live assets has a `PENDIENTE` movement (UC-AST-011), or (slice 19c) an approved authorisation of its sale in force today: `409` with `params.movementId` and `params.code` (the first by code); nothing changes. The movement is approved or rejected first (an authorisation is cancelled, UC-AST-016, or lapses). The database refuses the assets' void too (`fixed_asset_guard`; one in force on the void's date since `V20261210100000`) |

**E17: One of the invoice's assets is written off** (at Step 4, under the assets' locks, after E16) `AST_ASSET_DISPOSED` (BR-AST-013; slice 19b stage 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | One of the invoice's assets is `BAJA` (UC-AST-013): `409` with `params.code` (the first by code); nothing changes. Its write-off is voided first (UC-AST-015). The database refuses the assets' void too (`fixed_asset_guard`) |

**E15: Its withholding is in a payment to SAT** (after the advance's lock) `PAY_ISR_WITHHELD_PAID` (BR-PAY-046, BR-PAY-028) (slice 14c-1 stage b)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The ISR withheld at the application is `EN_PAGO_SAT` or `PAGADA_SAT`: `409` with `params.satPayment` (its number) and `params.status`; nothing changes. The payment to SAT is rejected or voided first (UC-PAY-022, UC-PAY-023) |

**E18: Its ISR to recover is already applied or refunded** (under the advance's lock, before E15) `PAY_ADVANCE_IN_USE` (BR-PAY-032, BR-PAY-045, BR-PAY-031) (slice 14c-1 stages b and c)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The advance's balance less the ISR the invoice withheld plus what it applied is below 0 (a later invoice applies the ISR to recover this one left on it, or since stage c a refund returned it, UC-PAY-033): `409` with `params.advance` and `params.document` (a live refund of the advance, its `RAN` number, the first by number; else another posted invoice applying it, the first by number); nothing changes. That refund (UC-PAY-034, TC-PAY-033-03) or invoice is voided first; the database refuses the advance below 0 too (`advance_agrees`) |

**E19: A live credit note or debit note cites the invoice** (after the supplier's lock, slice 14d-1) `PAY_CREDIT_NOTE_IN_USE` (409) with `params.note` (the first note's number) (BR-PAY-049, BR-PAY-050)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A credit note (UC-PAY-050) `CONTABILIZADA` or a debit note (UC-PAY-003 `NDEB`) not voided cites the invoice, read under the supplier's lock: `409`; nothing changes. The note is voided first (UC-PAY-053); the database refuses the void too (`supplier_invoice_notes_hold`, TC-PAY-004-30) |

#### Alternative Flows

**A1: The user cancels** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Chooses "Cancelar". Nothing is sent |

**A2: A direct invoice of expenses** (at Step 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | With no order and no inventory line, only the entry, the balance and the invoice change |

#### API Endpoint

`POST /api/v1/supplier-invoices/{id}/void`: synchronous. **`If-Match` required.** `Idempotency-Key` not used: the version makes a repeat harmless. Body `{ "reason": "…" }` (1 to 500 characters).

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "1"`

```json
{ "reason": "Se registró con la serie equivocada; se vuelve a registrar." }
```

**Sample Response** `200`, `ETag: "2"`: the invoice with `"status": "ANULADA"`, `balance` 0, `voidReason`, `voidedAt`, `voidedBy`, `entry.status` `VOIDED` and `reversal` `{ "number": "RV-2026-000007" }`.

**Error codes:** `PAY_INVOICE_STATUS_INVALID` (409), `JRN_VOID_BY_AUTHOR` (422), `AST_ASSET_DEPRECIATED` (409, slice 19a stage 4), `AST_MOVEMENT_PENDING` (409, slice 19b), `AST_ASSET_DISPOSED` (409, slice 19b stage 2), `PAY_ISR_WITHHELD_PAID` (409, slice 14c-1), `PAY_ADVANCE_IN_USE` (409, slice 14c-1), `PAY_INVOICE_PAID` (409), `PAY_INVOICE_PAYMENT_PENDING` (409, 6c-2), `PAY_STOCK_MOVED` (409), `JRN_PERIOD_CLOSED` (409), `INV_MOVEMENT_BEFORE_LAST` (409), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `SERVICE_UNAVAILABLE` (503), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-004-01 | Void on screen | An invoice the spec records as the accountant billing all of an approved order, with an inventory line; the finance manager | "Anular factura", a reason, confirm | The notice; the page reads "Anulada" with the reason and the reversal's number | The order's page reads "Aprobada" again; the product's stock is back; the accountant sees no "Anular factura" | e2e |
| TC-PAY-004-02 | Void reverses everything | An order of two lines billed by two invoices (the order `FACTURADA`), the second with an inventory line | Void the second, then the first | `200`, `ETag: "2"` each | The second's entry `VOIDED` with a reversal `RV` on its date whose lines mirror it; an `ANULACION_COMPRA` dated today of the `COMPRA`'s quantity and value, shown in the kardex (UC-INV-003) with the CMP number (the book is TC-PAY-003-90); the stock and value at the branch as before the invoice; the order `FACTURADA_PARCIAL`, then `APROBADA`; `supplier_balance` down by each total; `invoicedQuantity` back to 0 (UC-PUR-002) | api |
| TC-PAY-004-03 | Two lines of one product | An invoice with two lines of product P at its branch (quantities 2 000 and 3 000 at different prices) | Void it | `200` | Two `ANULACION_COMPRA` movements, the line entered last taken out first, each of its own `COMPRA`'s quantity and value; P's stock and value as before the invoice | api |
| TC-PAY-004-04 | Its stock has moved since | An invoice with lines of P and Q; then a transfer of P out of the branch, authorised | Void it; then void another invoice of Q whose movement is still the last | `409 PAY_STOCK_MOVED` with `line` 1 and `product` P's code; `200` | Nothing changed by the refusal: entry `POSTED`, no movement, balance and order as they were | api |
| TC-PAY-004-05 | Closed period, already voided, two at once | An invoice in a closed period; a voided invoice; an invoice voided by two requests at once | `POST` each | `409 JRN_PERIOD_CLOSED` (no number taken); `409 PAY_INVOICE_STATUS_INVALID` with `status` `ANULADA`; one `200` and one `409 PAY_INVOICE_STATUS_INVALID` or `412` | One reversal and one set of stock exits only | api |
| TC-PAY-004-06 | Body and versions | An invoice at version 1 | No reason; `"   "`; 501 characters; an extra field; `If-Match: "2"`; no header | `400` (`REQUIRED`, `REQUIRED`, `TOO_LONG`, `UNKNOWN_FIELD`); `412` with `current` 1; `428` | Invoice unchanged | api |
| TC-PAY-004-07 | Audit event | An invoice billing an order | Void it | `200` | One `audit_event` `supplier_invoice.void` INFO with `number`, the reason, the reversal's number and the order's new status; `before` and `after` status; the ledger's `journal_entry.void` and `journal_entry.post` | api |
| TC-PAY-004-08 | Tenant isolation and no permission | An invoice of tenant A | `POST` as a user of B with `supplier_invoice.void`; as the accountant (`supplier_invoice.post` only) | `404 RESOURCE_NOT_FOUND`; `403 AUTH_FORBIDDEN` with `supplier_invoice.void` | Nothing changes | api |
| TC-PAY-004-09 | A void and a transfer of its product at once | An invoice with an inventory line of P; a pending transfer of P out of the branch | The void and the transfer's authorisation together | Either the void and then the transfer (from the stock before the invoice, or `INV_INSUFFICIENT_STOCK`), or the transfer and then `409 PAY_STOCK_MOVED` | No deadlock; never both a stock exit of the invoice and a later transfer movement before it | api |
| TC-PAY-004-10 | A voided DTE is recorded again; an expense invoice | A direct invoice of one expense line, voided | Record its series and number again (UC-PAY-003) | `201` | The void moved no stock and changed no order (A2); the new invoice has a new number; the voided one keeps its own | api |
| TC-PAY-004-11 | A later purchase undone first no longer blocks | Invoices A (1 000 of P) and then B (2 000 of P) at one branch; later A2 (1 000 of P), B2 (2 000 of P) voided, then a transfer of 500 of P out of the branch, authorised; an invoice A3 of product Q followed by an opening of Q (owner) dated today | Void A while B is recorded; void B, then A; void A2; void A3 | `409 PAY_STOCK_MOVED` with `line` 1; `200` twice; `409 PAY_STOCK_MOVED`; `409 PAY_STOCK_MOVED` (an opening still blocks, never a `500`) | No exit written by a refusal; after both voids P's stock and value at the branch are 0 and A has its `COMPRA` and `ANULACION_COMPRA`; A2 stays `CONTABILIZADA` | api |
| TC-PAY-004-12 | A voided sale after the purchase does not block its void, a live sale does (BR-INV-012 as widened 2026-11-25) | Invoice A (2 000 of P) at a branch with opening stock; a sale of 1 000 of P after it, voided (UC-SAL-004); then invoice B (2 000 of P) and a live sale of 1 000 of P after it | Void A; void B | `200`; `409 PAY_STOCK_MOVED` | After A's void the stock and its value are as before A; the sale's `VENTA` and `ANULACION_VENTA` stay in the kardex. The test lives in `integrations`, which can issue and void a sale (a `purchasing` test cannot) | api |
| TC-PAY-004-14 | The recorder cannot void it (E13, BR-APR-007) | An invoice recorded by a person holding `supplier_invoice.post` and `supplier_invoice.void` | The recorder voids it; then the finance manager | `422 JRN_VOID_BY_AUTHOR` with `document` `SUPPLIER_INVOICE`; then `200` | After the refusal the invoice `CONTABILIZADA` at version 1, `supplier_balance` unchanged, no reversal, no `supplier_invoice.void` | api |
| TC-PAY-004-15 | The database refuses the recorder's void (BR-APR-007) | A recorded invoice | As the owner role, the void's `UPDATE` (`ANULADA`, reason, time, version + 1) with `voided_by` = `created_by`; the same with another user id | The first refused naming BR-APR-007; the second gets past the guard (rolled back) | `supplier_invoice_guard` | api |
| TC-PAY-004-13 | A voided sale that straddles the purchase blocks its void with the code (2026-11-25) | Opening stock of P at a branch; a sale of 1 000 of P; then invoice A (2 000 of P); then the sale voided (UC-SAL-004), its `ANULACION_VENTA` after A's `COMPRA` | Void A | `409 PAY_STOCK_MOVED` with `line` 1, never a `500` (the trigger's balance check, repeated by the application) | No exit written; A stays `CONTABILIZADA`; the stock as before the void. In `integrations` with TC-PAY-004-12 | api |
| TC-PAY-004-16 | A void mirrors the item's accounts and business line (revision 12b) | An invoice whose inventory line posted on its class's 113020101 with BL1; then the class names neither | Void it | `200`; the reversal's first line credits 113020101 with BL1, the amount debited | The product stays fixed on 113020101 | api |
| TC-PAY-004-17 | The invoice's assets (revision 19a stage 2, BR-AST-013) | An invoice with an asset line of two units, one asset completed | Void it as the finance user | `200`; both assets `ANULADO` with the invoice's reason | Covered by TC-AST-004-04 (assets' tests, the real intake) | api |
| TC-PAY-004-18 | An asset with a live depreciation (E14, slice 19a stage 4) | An invoice whose asset was completed and depreciated for June | Void it; void June's run (another person); void it again | `409 AST_ASSET_DEPRECIATED` with the asset's code; `200`; `200`, the asset `ANULADO` | Covered by TC-AST-004-07 (assets' tests, the real intake) | api |
| TC-PAY-004-19 | An asset with a movement waiting (E16, slice 19b) | An invoice whose asset was completed and its transfer requested | Void it; reject the transfer (another person); void it again | `409 AST_MOVEMENT_PENDING` with the movement's id and code; `200`; `200`, the asset `ANULADO` | Covered by TC-AST-004-10 (assets' tests, the real intake) | api |
| TC-PAY-004-20 | An asset written off (E17, slice 19b stage 2) | An invoice whose asset was completed from July and written off | Void it | `409 AST_ASSET_DISPOSED` with the asset's code | The invoice `CONTABILIZADA`; tested in `assets` (`AssetWriteOffApiTest`) | api |
| TC-PAY-004-21 | An asset with an authorisation of its sale in force (E16, slice 19c) | An invoice whose asset was completed from July and has an approved sale authorisation in force | Void the invoice | `409 AST_MOVEMENT_PENDING` with the authorisation's id | Nothing changes | api |
| TC-PAY-004-22 | An asset sold (E17, slice 19c) | The same asset sold on a sale (`FixedAssetSales.sold`) | Void the invoice; void the sale (`voided`), then the invoice | `409 AST_ASSET_DISPOSED` with the asset's code; then `200` | | api |
| TC-PAY-004-23 | The void gives the application back (revision 14c-1 stage b) | An invoice of 1 120 000 applying an advance of 500 000 with ISR 50 000 | Void it; a new invoice of 100 000 naming the advance | `200`; `201` applying 100 000 | The advance's balance 500 000 again; C-004 down by 620 000; the withholding `ANULADA`; the audit's `advanceReleased`; no drift | api |
| TC-PAY-004-24 | No void while its withholding is in a payment to SAT (E15) | That invoice; a payment to SAT of the month prepared | Void it | `409 PAY_ISR_WITHHELD_PAID` with the payment's number and `EN_PAGO_SAT` | Still `CONTABILIZADA`; the advance's balance 50 000 | api |
| TC-PAY-004-25 | No void that would leave the advance below 0 (E18) | An advance of 10 000; invoice A of 1 120 000 applying it and withholding 50 000; invoice B of 56 000 applying those 50 000 | Void A; void B, then A | `409 PAY_ADVANCE_IN_USE` naming B; `200`, `200` | A still posted while refused; the advance back to 10 000; no drift | api |
