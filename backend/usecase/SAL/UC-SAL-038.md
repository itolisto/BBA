### UC-SAL-038: Authorise a sale's note

**Goal:** A second person (never the requester) authorises a pending note: the note posts, the sale's balance falls and the note is certified.

**Description:** Designed with slice 15d, built in stage 2. In one transaction the system locks the sale then the customer, reads again what the sale and its collections left (E4, E5), posts the note's entry type `VE` dated by BR-JRN-018 (the base debited to `SALES_RETURNS`, the IVA to `VAT_DEBIT`, the total credited to the sale's receivable account up to its open balance and to the payable `CUSTOMER_REFUNDS_PAYABLE` with the rest, either line absent at 0, BR-SAL-038, BR-SAL-050) and approves its one-step round. After the commit it asks the certifier for the NCRE once (the note row is its own queue, retried by the certification worker); an answer certifies it and sets its `bookDate` (ADR-0023); a rejection cancels it by the system and reverses its entry (BR-SAL-043); no answer leaves the DTE pending and holds the month (BR-PER-005).

| Field | Value |
|---|---|
| Primary Actor | Holder of `sale_note.authorize` (not the requester) |
| Trigger | The note's page |

**Preconditions:** Permission `sale_note.authorize`; the note `PENDIENTE` at the version of `If-Match`; an open period holds its date.

**Postconditions (Success):** The note `AUTORIZADA` with its entry and `refundPayableAmount`; the sale's balance and the customer's lowered by what was open, the rest owed to the customer (`refundOwed`, with a `customer_refund_movement`); `fel.status` `CERTIFICADO` (or `PENDIENTE`); audit `sale_note.authorize` (critical) and `sale_note.certify`.

**Rules:** BR-SAL-002, BR-SAL-038, BR-SAL-040, BR-SAL-050, BR-CLI-007, BR-APR-002, BR-JRN-016, BR-TRE-018

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `POST /api/v1/sale-notes/{id}/authorize` with `If-Match` |
| 2 | System | Locks the sale and the customer, rereads the sale, its notes and balance; since stage 3 puts the goods of each returned line back into the branch's stock (`StockEntries.saleNoteReturn`, the products locked in id order, one `DEVOLUCION_VENTA` per line at the cost its sale line's own exit left with, dated the business day of the authorisation); posts the entry and, when the returns have value, the COST entry (the inventory accounts debited and the cost accounts credited, as the sale's own cost entry named them); approves the round and writes the decision |
| 3 | System | After the commit, asks the certifier; a certification is recorded in its own transaction |
| 4 | System | Answers `200` with the note (its `ETag` the version after the DTE's answer) |

**The authoriser sees the entry and the goods first** (V344 N-108, N-103): the note carries `goodsOutcome` and `goodsReference` (UC-SAL-035; stated by the requester, not confirmed apart, provisional; the page shows both with the note's data), and its page shows `posting` of `GET /sale-notes/{id}` (UC-SAL-035), what this authorisation would post as of that moment. The entry is built by the same code (`SaleNotePosting`), so the two differ only when something was recorded in between. "Autorizar" stays enabled beside a `refusal`: the figures are a snapshot and the authorisation decides.

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN` (403). **E2: Stale version** `VERSION_CONFLICT` (412). **E3: The requester** `APR_SEGREGATION_OF_DUTIES` (422, BR-APR-002; a holder of both codes included).

**E4: The note is decided** [api] `SAL_SALE_NOTE_STATUS_INVALID` (409) with `params.status`.

**E5: What the sale left** [api] the sale was voided meanwhile: `SAL_SALE_NOTE_NOT_ALLOWED` (409); an abono or IVA withheld since leaves no room: `SAL_SALE_NOTE_REFUND_NOT_ALLOWED` `ABOVE_BALANCE` (422, `available`); a receipt since does not refuse it (what was paid over is owed, BR-SAL-050); the sale is to the consumer final (a note left pending from before V344:R-74, BR-SAL-002): `SAL_SALE_NOTE_NOT_ALLOWED` `FINAL_CONSUMER` (409). Such a note is only rejected (UC-SAL-039) or withdrawn (UC-SAL-040); one already authorised stands, is certified and is cancelled as any other (UC-SAL-041). A debit note's sale is also proved live and certified by the database at the authorisation (`sale_note_debit_sale_live`, TC-SAL-038-34).

**E6: The certifier rejects**: the note is cancelled by the system with `fel.status` `RECHAZADO`, its bank refund's reference freed (BR-TRE-018, on the request's attempt and on the worker's), its entries reversed, the returned goods out of stock again and the balance given back (still `200`); when the goods were sold meanwhile the stock refuses (`INV_INSUFFICIENT_STOCK`, `INV_RETURN_STOCK_VALUE` or `INV_MOVEMENT_BEFORE_LAST`) and the worker ends the note in a new transaction as `ANULADA` / `RECHAZADO` with `stockKept` true: its main entry reversed and the balance given back, the returned stock and its cost entry left standing, the returned quantities still counted against the sale's lines (BR-SAL-043 terminal outcome, provisional; a cancellation asked by a person is refused first with `fel.cancelRefusalCode` `STOCK_SOLD`).

**E8: No payable account** (BR-SAL-050, BR-COA-007) [api] something would be owed and the role `CUSTOMER_REFUNDS_PAYABLE` names no account, or the one the sale debited, and the sale has no movement yet: `SAL_SYSTEM_ACCOUNT_MISSING` (422, `params.role`); nothing is saved.

**E7: The stock refuses the return** [api] `INV_MOVEMENT_BEFORE_LAST` (409) when the product's last movement at the branch is later than the day of the authorisation (the clock of the authorisation never is, so only a movement dated later by hand).

**A1: A debit note** (slice 15d stage 5, UC-SAL-037, BR-SAL-041) [api] The authorisation of an `NDV` posts its `VE` entry: line 1 debits the total to the customer's own receivables account, else the RECEIVABLES role's, with the note's dimensions; one credit per note line copies the account and the four dimensions of the sale's credit line for that sale line (the sale's debit lines first, then one credit per line with a base, in line order); the IVA is credited to `VAT_DEBIT`. No goods move, no cost entry and no returns account. The customer's balance rises by the total (a receivable document of its own: the sale's own balance is unchanged). The certifier receives an `NDEB`; a rejection or a cancellation cancels the note, reverses its entry and gives the balance back; **its cancellation is refused while a posted receipt applies to it** (`SAL_HAS_COLLECTIONS` 409). The database proves the entry (`sale_note_debit_agrees`) and the note's receipts (`sale_note_holds`).

#### API Endpoint

`POST /api/v1/sale-notes/{id}/authorize`: synchronous; `@RequiresPermission("sale_note.authorize")`; `If-Match`.

**Error codes:** `AUTH_FORBIDDEN` (403), `VERSION_CONFLICT` (412), `APR_SEGREGATION_OF_DUTIES` (422), `SAL_SALE_NOTE_STATUS_INVALID` (409), `SAL_SALE_NOTE_NOT_ALLOWED` (409), `SAL_SALE_NOTE_REFUND_NOT_ALLOWED` (422), `SAL_SYSTEM_ACCOUNT_MISSING` (422), `INV_MOVEMENT_BEFORE_LAST` (409), `INV_PRODUCT_KIND_CHANGED` (409).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-038-01 | Authorising posts, lowers the balance and certifies | A pending note of Q500.00 | The authoriser | `200`, `AUTORIZADA`, `CERTIFICADO` | The entry's three lines; the sale's and the customer's balance down by Q500.00; no drift; the `bookDate`; `voidableUntil` the end of the month | api |
| TC-SAL-038-02 | Who and in which state (E1 to E4) | A pending note | The requester; version 0; no code; twice; the requester an administrator | `403`; `412`; `403`; `409 STATUS_INVALID`; `422 APR_SEGREGATION_OF_DUTIES` | | api |
| TC-SAL-038-03 | What the sale left (E5) | A note, then an abono; a sale voided | Authorise | `422 ABOVE_BALANCE`; `409 NOT_ALLOWED` | The note stays pending | api |
| TC-SAL-038-04 | The certifier's answers (E6) | The certifier down; then up; then rejecting | Authorise | `PENDIENTE` then `CERTIFICADO` by the worker; `ANULADA` `RECHAZADO` | The entry voided, the balance given back | api |
| TC-SAL-038-05 | A waiting note holds its month | The certifier down | Authorise | The note counted by the month's close check | | api |
| TC-SAL-038-10 | The database keeps the decision | Owner SQL | An authorisation without its round, a retirement, a cancellation by the requester or the authoriser, a changed reason | Each refused with the check's text | | api (database) |
| TC-SAL-038-11 | The database keeps the entry and the balance | An authorised note | Owner SQL: an entry copied under another note; a sale's void while a note holds it | Each refused | | api (database) |
| TC-SAL-038-12 | On screen | A pending note | The authoriser authorises | The tag `Certificada` | | e2e (web stage) |
| TC-SAL-038-13 | A return puts the goods back at the cost they left at (stage 3, BR-SAL-039) | A credit sale of 3 units of a product; 200 units on hand | Three `DEVOLUCION` notes of 1 unit each, authorised one after the other | Each credit a share of the line's net, the last the line's rest; each note one `DEVOLUCION_VENTA` of the unit's value, dated the day of the authorisation; a COST entry of two lines (the inventory account debited, the cost account credited, the sale's own accounts) | The stock back to what it was; the balance lowered by each credit; no drift | api |
| TC-SAL-038-14 | Each line returns against its own exit; the annulment takes every unit | A sale with the same product on lines 1 and 3 and another product on line 2 | A return of line 3; then a total annulment | The return's source is the second exit of the product; the annulment's lines are the rest of lines 1 and 2; four cost lines | The stock of both products back; nothing left to credit | api |
| TC-SAL-038-15 | A note on services only | A service sale | A discount note, authorised | No stock movement, no COST entry | | api |
| TC-SAL-038-16 | The certifier's rejection | The simulated certifier rejecting | The authorisation of a return | The note `ANULADA` / `RECHAZADO` in the same transaction, the goods out again, both entries reversed | The stock as before | api |
| TC-SAL-038-23 | A note to the consumer final left pending is not authorised (E5) | A pending bank note, then its sale made the consumer final's as the owner (a note from before) | Authorise | `409 SAL_SALE_NOTE_NOT_ALLOWED` `FINAL_CONSUMER` | The note stays pending, no entry, no drift | api |
| TC-SAL-038-24 | A note to the consumer final from before is rejected, withdrawn or cancelled | Two pending notes and an authorised one, their sales made the consumer final's | Reject one, withdraw one; certify and cancel the authorised one | `200` each | `RECHAZADA`, `RETIRADA`, `ANULADA` with its entry `VOIDED`; no drift | api |
| TC-SAL-038-30 | A debit note's authorisation (A1) | A pending debit note of Q100.00 on a Q1,000 credit sale | The authoriser; the requester | `200`, `AUTORIZADA`, `CERTIFICADO`; `403` | The entry's three lines (receivable debit, sales credit copied from the sale's, IVA credit), no cost entry, no stock movement, the customer's balance up by Q100.00, the sale's unchanged, no drift | api |
| TC-SAL-038-31 | A debit note is collected, aged and shown | An authorised debit note | A receipt on `saleNoteId` of part; above the balance; before it is authorised; the note's cancellation with the receipt standing, then after its void | Applied with its balance; `422 SAL_RECEIPT_ABOVE_BALANCE`; `409 SAL_SALE_NOT_COLLECTABLE`; `409 SAL_HAS_COLLECTIONS`, then `200` | The statement shows `DEBIT_NOTE` and its open document; no drift | api |
| TC-SAL-038-32 | The database keeps the debit note's entry | An authorised debit note | Owner SQL, the guard and the line guards off: a cost entry, an entry total changed, a sales credit moved to another account, an amount changed | Each refused by `sale_note_entry_agrees` with its text | | api (database) |
| TC-SAL-038-19 | A rejection after the goods were resold keeps the stock | A return authorised while the certifier is down; the shelf emptied; the certifier then rejecting | The worker runs | `ANULADA` / `RECHAZADO`, `stockKept` true; main entry voided, cost entry posted, balance restored, no month hold | The returned quantity still counted (a second return above the sold quantity refused `SAL_SALE_NOTE_RETURN_ABOVE_SOLD`); an amount-only note accepted | api |
| TC-SAL-041-08 | A cash refund's void puts the cash back | A cash refund at the till, certified | The note's void, then the worker | `ANULADA`, its entry `VOIDED`; the session's expected cash back to the float | | api |
| TC-SAL-041-07 | A cancellation after the goods were resold is refused first | An authorised and certified return; the shelf emptied | A void asked while the certifier is down, then the worker | The note stays `AUTORIZADA` / `CERTIFICADO` with `fel.cancelRefusalCode` `STOCK_SOLD` | No retry loop | api |
| TC-SAL-038-20 | The database: the flag is for a cancelled note | Owner SQL | `stock_kept` set on an authorised note; cleared on a cancelled one (guard); the flag off on a kept note with its returns standing | Each refused with the check's own text (`is not a change of BR-SAL-002`, `its returns are undone exactly when it is cancelled`); not broken apart: the flag on a note with no returns and `sale_note_stock_kept_ck` (shadowed by earlier checks) and the kept note's cost entry staying posted (a void needs its whole reversal, `journal_entry_void_ck`) | | api (database) |
| TC-SAL-038-17 | The database: a return is of its own exit | A goods sale with a return | Owner SQL: a return naming no exit or another kind, above the exit, of a voided sale; an undo of another quantity; the sale's `ANULACION_VENTA` while the return stands | Each refused with the check's text | | api (database) |
| TC-SAL-038-21 | The database keeps each refund form as it was proved | A cash refund | Owner SQL: the session, the bank, the form or the reference changed; `note_refunds` set on an open session | Each refused (`sale_note_refund_shape_ck`, `sale_note_refund_form_ck`, `sale_note_reference_ck`, the session's guard) | `cash_session_totals` counts the refund | api (database) |
| TC-SAL-038-22 | The authorisation proves a bank refund's account | A `BANCO` note pending; its bank account deactivated afterwards by the owner | Authorise | 400 `VALIDATION_FAILED`, `bankAccountId` `REFERENCE_INACTIVE`; the note stays `PENDIENTE`, no drift | BR-SAL-040 | api |
| TC-SAL-038-18 | The database: the returns agree with the note | An authorised return | Owner SQL: a line's quantity or the authorisation's day changed, an undo of an authorised note, the cost entry removed or its line's account changed, a cost entry on a valueless note, a movement of a pending note or of no note | Each refused by `sale_note_entry_agrees` or the movement's trigger with its text | | api (database) |
| TC-SAL-038-35 | A note on a paid sale (BR-SAL-050) | A credit sale paid whole | A credit note of Q300.00 | `200`, `refundPayableAmount` 30000, no receivable line | Balance 0, Q300.00 owed; ledger and stored balance agree | api |
| TC-SAL-038-36 | A note on a part-paid sale | Q1,000.00 with Q600.00 paid | A credit note of Q700.00 | Receivable credited Q400.00, payable Q300.00 | Balance 0 | api |
| TC-SAL-038-37 | Several notes and receipts | Notes before and after a receipt | Authorise each | Each lowers the open balance first | One `NOTA` movement per note that owes | api |
| TC-SAL-038-38 | The certifier rejects a note that owes | A paid sale | Authorise | The note `ANULADA` | `NOTA` and `NOTA_ANULADA`, nothing owed | api |
| TC-SAL-038-39 | Rejected after the split changed | The DTE pending, then the receipt voided | The worker is refused | The reversal and a transfer settle | Balance back to the total | api |
| TC-SAL-038-40 | Two notes authorised at once | A paid sale, two pending notes | Both at once | Both `200` | Owed is their sum | api |
| TC-SAL-038-41 | A note against a receipt void | A paid sale, a pending note | Both at once | Both `200` | Balance Q700.00, nothing owed | api |
| TC-SAL-038-42 | No payable account (E8) | The role empty, or the sale's receivable account | Authorise | `422 SAL_SYSTEM_ACCOUNT_MISSING` only when something would be owed | The first movement fixes the account | api |
| TC-SAL-038-43 | Hand-made rows | A sale that owes, and one with a transfer | Wrong movements, an update, a delete, a receipt voided by hand, the payable line moved, the transfer entry voided, its date moved before the sale's other movements or after its event | The database refuses each with its own guard | Nothing changes | api |
| TC-SAL-038-44 | Random events | Several sales, three customers, a fixed seed | Three hundred events in a random order | Accepted or refused by a rule | Balance, payable, ledger and stored balance agree after every one | api |
| TC-SAL-038-45 | A store-credit invoice | A part-paid associate's invoice | A credit note | The plan's balance is the sale's | What was paid over is owed | api |
| TC-SAL-038-46 | A batch-paid invoice | A store-credit invoice the batch's receipt paid in part | A note of the whole invoice, then the receipt's void | What was collected is owed, then nothing | Balance, payable and ledger agree | api |
| TC-SAL-038-47 | The two ceilings in the database (BR-SAL-050) | A sale with an abono, a receipt and a note | The amounts raised by hand past each ceiling | The database refuses | Nothing changes | api |
| TC-SAL-038-50 | A receipt before the authorisation changes the split; a refused note still opens | A pending note on an unpaid sale; then paid; the payable's role emptied; a later stock movement | `GET`, then authorise | The split moves to what is owed back; `posting.refusal` carries the code the authorisation answers | The posted entry equals the last shown one | api |
| TC-SAL-038-51 | On screen: the authoriser reads the entry before authorising | A pending return of one unit | The finance manager reads the block and authorises | The entry and the cost's entry; `AUTORIZADA` and the block gone | The posted entry equals the shown rows | e2e |
