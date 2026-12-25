### UC-SAL-036: Request a credit note on a sale

**Goal:** A seller or accountant asks to credit part or all of a certified credit sale (a discount, a billing error, a total annulment), to be authorised by another person.

**Description:** Designed with slice 15d, built in stage 2 (2026-12-12) for the refund form `SALDO` (the credit lowers what the sale owes, so only a credit sale, and at most its open balance, BR-SAL-040). The note takes the sale's customer, receiver, branch and dimensions, is dated today or up to 60 days after the sale and never before it (BR-TAX-003: the window is the sale's date plus 60 days), and credits lines of the sale for an amount each, IVA included, at most what the line carries after the earlier live notes (BR-SAL-044); the base and IVA are split at the sale's rate (BR-SAL-005). The reason kinds are `DESCUENTO`, `DEVOLUCION` and `ANULACION` (the whole open total, no lines). `DEVOLUCION` of goods, the sale of an asset, an advance and the refund forms `EFECTIVO` and `BANCO` come in later stages and answer their own refusals.

| Field | Value |
|---|---|
| Primary Actor | Holder of `sale_note.create` |
| Trigger | "Crear nota de crédito" on a sale's page; "Devoluciones y notas" at the counter's header (T-TILL stage 3); "Nueva nota de crédito" on the list of notes |

**Preconditions:** Permission `sale_note.create`; the sale is `EMITIDA` and `CERTIFICADO` and not to the consumer final (V344:R-74); an open period holds the note's date (checked at authorisation).

**Postconditions (Success):** A `PENDIENTE` note with its number `NCV-<year>-<n>` and its approval round submitted by the requester; nothing posted, no balance changed; an audit event `sale_note.request`.

**Rules:** BR-SAL-002, BR-SAL-033, BR-SAL-038, BR-SAL-040, BR-SAL-044, BR-CLI-007, BR-TAX-003, BR-TRE-018, BR-NUM-002

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `POST /api/v1/sale-notes/credit` with `Idempotency-Key` and `{saleId, reasonKind, reason, noteDate, refundForm, lines[{saleLineNo, amount?, quantityReturned?}]}` (no `lines` for `ANULACION`). Since stage 3 a goods line under `DEVOLUCION` sends `quantityReturned` (thousandths) and no amount: the credit is that quantity's share of the line's net, half up, or the line's rest when the quantity is every unit left (an `amount` sent with it is not read); any other line (a service, a discount, an error) sends its `amount` and no quantity. Under `ANULACION` the server takes every line's rest, money and units |
| 2 | System | Validates the body (E1), locks the sale then reads what its live notes already carry and its open balance (E3 to E7) |
| 3 | System | Takes the next `NCV` number, splits each line at the sale's rate, writes the note with its lines and submits its round |
| 4 | System | Answers `201` with the note and its `ETag` (`"1"`, pending; a cash note at the till is already `AUTORIZADA`, A1) |

#### Error Flows

**E1: A bad body** (at Step 1) `VALIDATION_FAILED` (400): `reason` required and at most 500, `noteDate` not in the future nor before the sale's, `reasonKind` or `refundForm` not allowed, `lines` required (or forbidden for `ANULACION`), a line's `amount` above zero and `saleLineNo` once, an unknown field.

**E2: No permission** `AUTH_FORBIDDEN` (403). A sale unknown or of another company: `400 VALIDATION_FAILED` on `saleId`.

**E3: The sale takes no note** [api] `SAL_SALE_NOTE_NOT_ALLOWED` (409) with `params.reason`: `ANNULLED`, `NOT_CERTIFIED`, `ASSET_SALE`, `ADVANCE` (a sale that applied advances, or a debit note on an advance; an advance takes a credit note, A3), `FINAL_CONSUMER` (a sale to the consumer final, credit or debit note, whatever the refund form, BR-SAL-002, V344:R-74; answered before the refund form is looked at, E4; nothing is taken: no number, no proof, no cash. The sale is corrected by voiding it, UC-SAL-004). (`STOCK_RETURN_NOT_BUILT`, a goods line's refusal of stage 2, is gone: stage 3 returns the stock.)

**E4: The refund form** [api] `SAL_SALE_NOTE_REFUND_NOT_ALLOWED` (422, BR-SAL-040) with `params.reason`: `NOT_CREDIT` (`SALDO` on a cash sale), `NOT_PAID` (`EFECTIVO` or `BANCO` on a credit sale: a credit sale refunds to its balance), `ABOVE_BALANCE` (with `params.available`, the open balance less the pending notes), `NOT_CASH_SALE` (`EFECTIVO` on a sale that took no cash in), `CASH_NEEDS_COSIGN` (`EFECTIVO` with no `coSignatureId`), `ABOVE_CASH` (with `params.available`: the cash the sale brought in, or the cash part of a mixed sale, less the earlier cash refunds), `FORM_FIELDS` (the fields of another form), `CASH_AT_THE_TILL` (a cash note authorised from a queue).

**A1: A cash refund at the till** (at Step 1, UC-SAL-036 A1, BR-SAL-040, BR-SAL-042; slice 15d stage 4; a sale to a named customer only, E3) `refundForm` `EFECTIVO` needs `cash.operate`, `coSignatureId` (purpose `CREDIT_NOTE`, `POST /auth/co-signatures` with `{saleId, refundForm, total}`, the co-signer holding `sale_note.authorize`) and the requester's open cash session at the sale's branch (`POS_SESSION_REQUIRED` otherwise, shared so a close waits). In the same transaction the proof is consumed, the co-signer approves the note's round and authorises it: `201` with the note `AUTORIZADA`, `cashSessionId` set, its entry credited to the CASH role's account, the session's expected cash lowered by the refund (`cash_session_totals.note_refunds`, frozen at the close). A proof is used once and is for that sale, form and total (`SAL_COSIGNATURE_INVALID`). **A2: A refund to a bank account** `refundForm` `BANCO` needs `bank.read`, `bankAccountId` (active, GTQ) and `reference` (1 to 30 characters, `[A-Za-z0-9/ -]`); the note waits for another person's authorisation (UC-SAL-038) and credits the bank account's ledger account; the bank account is marked used (BR-TRE-008). Since V344 T-REF stage 2 the reference is claimed in the bank reference registry as `TRANSFERENCIA` on that account (BR-TRE-018), after the sale's and the account's locks and before the number; a rejection, a withdrawal, a cancellation and the certifier's rejection free it (E10).

**A3: A customer's advance** (at Step 1, UC-SAL-036 A3, BR-SAL-033 as revised; slice 15d stage 5, 2026-12-12, decided under the standing decision of 2026-12-11) a sale of kind `ANTICIPO` (UC-SAL-003 A18) takes a credit note that returns its unused balance, refunded in cash at the till (A1) or to a bank account (A2), never to a customer's balance (an advance is a cash sale: `SALDO` answers `NOT_CREDIT`). Its reason kind is `ERROR` or `DESCUENTO` (an advance has no goods to return, and an unapplied advance is voided whole, UC-SAL-004): `DEVOLUCION` and `ANULACION` answer `400` on `reasonKind`. The note's amount is capped by what the advance still holds: its total less its live applications and its authorised credit notes, the pending ones taken into the lines' room (`SAL_SALE_NOTE_ABOVE_SALE`, E6, `SAL_SALE_NOTE_REFUND_NOT_ALLOWED` `ABOVE_BALANCE` once the applications leave less than the lines' room). Its entry (UC-SAL-038) debits the base to the account the role `CUSTOMER_ADVANCES` names, the IVA to `VAT_DEBIT`'s and credits the cash or the bank, in place of the returns account. A sale that applied advances stays refused (`ADVANCE`, E3, as before); a debit note is refused on an advance (UC-SAL-037 E3). Once a note is authorised on the advance the balance, the list (UC-SAL-026's `credited`) and the sale's `advanceBalance` count it, a later application is cut to what remains (`SAL_ADVANCE_ABOVE_BALANCE`), and the advance's void is refused while a note stands (`SAL_HAS_NOTES`, UC-SAL-004 E20).

**E5: The window** [api] `SAL_SALE_NOTE_WINDOW_CLOSED` (409, BR-TAX-003) with `params.deadline`.

**E6: Above the sale** [api] `SAL_SALE_NOTE_ABOVE_SALE` (422, BR-SAL-044) with `params.available` and `params.line`: a line, or the whole sale, carries less than asked after the live notes (pending and authorised).

**E7: A total annulment** [api] `SAL_SALE_NOTE_ANNULMENT_TOTAL` (422, BR-SAL-044): the annulment is for the sale's whole open total; when the sale has a receipt applied the refusal is E4 `ABOVE_BALANCE`; and a goods line with money left but no units (or units but no money) is refused the same way, since the annulment takes both whole.

**E9: Above what the line sold** [api] `SAL_SALE_NOTE_RETURN_ABOVE_SOLD` (422, BR-SAL-039) with `params.line`, `params.available` (thousandths the line may still take back, less the live notes') and `params.index`: a returned quantity above it. A goods line under `DEVOLUCION` without `quantityReturned`, or any other line with one, is `400 VALIDATION_FAILED` on `lines[i].quantityReturned` (`REQUIRED`, `NOT_ALLOWED_VALUE`).

**E10: The reference is taken** [api] `TRE_REFERENCE_DUPLICATE` (409, BR-TRE-018) with `params.documentType` and `params.documentId`: another live document of the bank account holds the `BANCO` reference as a `TRANSFERENCIA` (compared upper-cased without spaces). No number is taken.

**A4: The form opened with no sale, from the counter or the list** (at Step 1) (BR-SAL-002, V344:R-74; V344 N-113; T-TILL stage 3, web only)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | A holder of `sale_note.create` presses "Devoluciones y notas" in the counter's header; with an open ticket the counter asks first (UC-SAL-003 A11 step 6). The form's "Volver a Punto de venta" goes back |
| 2 | Web | "Cliente" offers every customer but the consumer final (it needs `customer.read`) |
| 3 | Web | "Factura" offers the chosen customer's certified sales a note may be requested on, newest first: on credit with a balance, and cash of the last 60 days (`GET /api/v1/sales`, `condition` `CONTADO`, `from` today less 60 days) as "{number} · {date} · contado Q {total}". A cash sale leads to the refund forms of A1 and A2 |
| 4 | Web | Opened by its address on a sale to the consumer final (`?venta=`), it shows why the sale takes no note (with the date and who voids it while it can be, UC-SAL-002 A5), no form, and "Volver" |

#### API Endpoint

`POST /api/v1/sale-notes/credit`: synchronous, idempotent. `@RequiresPermission("sale_note.create")`.

**Error codes:** `VALIDATION_FAILED` (400), `AUTH_FORBIDDEN` (403), `SAL_SALE_NOTE_NOT_ALLOWED` (409), `SAL_SALE_NOTE_REFUND_NOT_ALLOWED` (422), `SAL_SALE_NOTE_WINDOW_CLOSED` (409), `SAL_SALE_NOTE_ABOVE_SALE` (422), `SAL_SALE_NOTE_ANNULMENT_TOTAL` (422), `SAL_SALE_NOTE_RETURN_ABOVE_SOLD` (422), `TRE_REFERENCE_DUPLICATE` (409).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-036-01 | A note requested on a credit sale | A certified credit sale of Q1,000.00 | A discount of Q500.00 on line 1 | `201`, `PENDIENTE`, `NCV-<year>-`, `ETag` `"1"` | The split 44,643 + 5,357; no entry; the balance unchanged; one audit event | api |
| TC-SAL-036-02 | The body (E1) | As above | Each bad body | `400 VALIDATION_FAILED` with the field | No note, no number consumed | api |
| TC-SAL-036-03 | The sale it may be made on (E3, E4) | A cash sale to a named customer, a voided sale | A note on each; `EFECTIVO`; the debit endpoint | `409`/`422` with their reasons | Nothing written | api |
| TC-SAL-036-04 | The window, the lines and the balance (E4 to E6) | A sale 70 days old; a sale with a note of Q700; a sale part collected | Each | `409 WINDOW_CLOSED` with the deadline; `422 ABOVE_SALE` with `available`; `422 REFUND_NOT_ALLOWED` `ABOVE_BALANCE` | The available amounts | api |
| TC-SAL-036-15 | A cash refund at the till (A1) | A cash sale to a named customer; the cashier's open session with a float of Q100.00 | `EFECTIVO` of Q40.00 with a supervisor's proof | `201` `AUTORIZADA`, `authorisedBy` the co-signer, its `cashSessionId`; expected cash Q60.00 | The entry's credit is the whole note; no drift | api |
| TC-SAL-036-16 | The till's refusals (E4) | A cash sale to a named customer, a credit sale, a mixed sale of Q100.00 with Q40.00 in cash | No session; no proof; a proof of another total; a credit sale; no `cash.operate`; Q50.00 of the mixed sale's cash; a proof twice | `POS_SESSION_REQUIRED`; `CASH_NEEDS_COSIGN`; `SAL_COSIGNATURE_INVALID`; `NOT_PAID`; `403`; `ABOVE_CASH` with `available` 4000; `SAL_COSIGNATURE_INVALID` | | api |
| TC-SAL-036-17 | A refund to a bank account (A2) | A cash sale to a named customer | `BANCO` with no account or reference; an inactive account; then the right body, authorised by another person, then cancelled | `400` with each field; `PENDIENTE`; `AUTORIZADA` with the bank's ledger account credited; `ANULADA` | No drift | api |
| TC-SAL-036-21 | A bank refund's reference once per account (A2, E10) | A cash sale to a named customer | `BANCO` with a reference; the same again, and in lower case with a space; a transfer receipt with it; reject, request and withdraw; record the receipt, request again | `409 TRE_REFERENCE_DUPLICATE` naming the holder while it lives; `201` once freed; the receipt's refusal and then the note's | No number for a refused request; one live claim at a time | api |
| TC-SAL-036-18 | On screen: a cash sale offers a note with a refund choice (A1, A2) | A cash sale issued by the seller | The sale's page, "Crear nota de crédito"; a note request `EFECTIVO` with no co-signature | The form shows the refund select, not the balance's; `422` `SAL_SALE_NOTE_REFUND_NOT_ALLOWED` `CASH_NEEDS_COSIGN` | BR-SAL-040, BR-SAL-042 | e2e |
| TC-SAL-036-19 | A sale to the consumer final takes no credit note (E3, V344:R-74) | A cash sale to the consumer final; an open session and a supervisor's proof | `BANCO`, `SALDO`, `EFECTIVO` for a total annulment, and `EFECTIVO` with the proof; then `BANCO` on a named customer's cash sale | `409 SAL_SALE_NOTE_NOT_ALLOWED` `FINAL_CONSUMER` each; `201` for the named customer | No note, no `NCV` number, the session's expected cash unchanged | api |
| TC-SAL-036-20 | The database refuses a new credit note to the consumer final | A pending note of a named customer's sale; a sale to the consumer final | Owner SQL: the same note written for the consumer final's sale | Refused by `sale_note_insert_check` with its text | | api (database) |
| TC-SAL-036-05 | A total annulment (E3, E4, E6) | A sale; a goods sale; a part-collected sale | `ANULACION` | `201` for the whole total; `ABOVE_SALE` for the second; the goods sale `201` with every unit of its line; `REFUND_NOT_ALLOWED` | The total is the sale's open total | api |
| TC-SAL-036-10 | The database keeps the lines | A pending note | Owner SQL: change or delete a line, add a stray one | Each refused with the check's text | | api (database) |
| TC-SAL-036-11 | On screen | A certified credit sale | The seller requests a note | The note pending | | e2e (web stage) |
| TC-SAL-036-12 | A note copies its sale, and its DTE is booked as the sale's is (slice 15d) | A requested note on a sale | Owner SQL: a whole note written as the application writes it, with its number and round, but for another customer than its sale's | Refused at commit with the check's text ("a note copies its sale's customer") | | api (database) |
| TC-SAL-036-13 | The quantity of a return (E9) | The same sale with a service line | 3 001 units; 2 000 pending then 1 001; a goods line with an amount only; a quantity on a discount or a service; neither | `422 SAL_SALE_NOTE_RETURN_ABOVE_SOLD` with `available` 3 000 then 1 000; the others `400 VALIDATION_FAILED`; the amount sent with a quantity is not read | No note for a refused body | api |
| TC-SAL-036-14 | The database: the lines and the caps | Pending and authorised notes | Owner SQL, the line guard off for the transaction: a goods line with none, a service with some, above what was sold, an annulment short of a unit | Each refused by `sale_note_lines_agree` or `sale_note_caps` with its text | | api (database) |
| TC-SAL-036-30 | A credit note on a customer's advance (A3) | An advance of 11 200 (base 10 000, IVA 1 200); a requester with `bank.read` | Request a `DEVOLUCION` (400), a `SALDO` (422 `NOT_CREDIT`), 11 201 (422 `SAL_SALE_NOTE_ABOVE_SALE`), then 4 480 `DESCUENTO` to a bank account, authorised by another; an application of 6 721 and of 6 720; one more cent | The entry debits `CUSTOMER_ADVANCES` 4 000 and the IVA debit account 480 and credits the bank 4 480; the advance's balance, on its page and the list, 6 720 then 0; `SAL_ADVANCE_ABOVE_BALANCE` for 6 721; a further note `ABOVE_BALANCE`; the advance's void `SAL_HAS_NOTES`; no drift | The sale's own entry and stock untouched | api |
| TC-SAL-036-31 | A debit note is refused on an advance (UC-SAL-037 E3) | The same advance | `POST /sale-notes/debit` | `409 SAL_SALE_NOTE_NOT_ALLOWED`, `params.reason` `ADVANCE` | No note | api |
| TC-SAL-036-32 | The database: the advance's debit account and balance (A3) | An advance with an authorised note of 4 480, a pending one, and an application of 6 720 | Owner SQL: the pending note authorised with the returns account; the application raised by 2 000, then `sale_advance_holds` and `sale_note_caps` | The guard's text for the account; `sale_advance_holds` and `sale_note_caps` each refuse by their own text | Nothing changed | api |
| TC-SAL-036-33 | A cash refund of an advance at the till (A3, A1) | An advance of 11 200 received in cash; a cashier with an open session of 10 000 and a supervisor's proof for 4 480 | `POST /sale-notes/credit` `EFECTIVO`, `ERROR` | `201` `AUTORIZADA` at once; the session's expected cash 5 520; the entry debits `CUSTOMER_ADVANCES` 4 000 and the IVA 480 and credits the cash 4 480; the advance's balance 6 720 | No drift | api |
| TC-SAL-036-40 | On screen: an advance's credit note (A3) | The seller issues an advance of Q 112.00; its page | "Crear nota de crédito"; the form | Offers two reasons, an error and a discount, and an open balance of Q 112.00 | The advance voided in `finally` | e2e |
| TC-SAL-036-50 | On screen: from the counter to the form (A4) | The seeded cashier with a session and a line in the ticket; a cash sale to a named customer | "Devoluciones y notas", "Descartar y salir"; the customer and the sale; "Volver a Punto de venta" | No consumer final among the customers; the sale offered with its total; the cash refund (the cashier holds no `bank.read`); back on the counter | BR-SAL-002, BR-SAL-040 | e2e |
| TC-SAL-036-51 | On screen: the form on a sale to the consumer final (A4) | A cash sale to the consumer final | Open the form by its address; "Volver a la factura" | The text with `voidableUntil`, no form | BR-SAL-002 | e2e |
