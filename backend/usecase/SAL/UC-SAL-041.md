### UC-SAL-041: Cancel a sale's note within its month

**Goal:** Someone other than the note's requester and authoriser cancels an authorised note by the end of its own month (a-12), the certifier cancelling the DTE and the entry reversed.

**Description:** Designed with slice 15d, built in stage 2. The cancellation is asked in one transaction (`fel.status` `ANULACION_PENDIENTE`, the reason kept) and answered by the certifier after the commit: cancelled, the note is `ANULADA` and its entry reversed (dated by BR-JRN-019), the sale's balance given back and what the note made owed taken back (BR-SAL-050: the reversal's payable line, then an `AJ` transfer when what the sale's money and credits now call for differs; when the reversal would leave the payable below 0 on its date, because a later transfer had already taken back part of what the note made owed, one transfer first puts that part back on the reversal's date and another moves the rest, dated no earlier than the sale's latest movement); refused, the note stands with the certifier's code. A note whose DTE is still pending is cancelled by the certifier's rejection, not here.

| Field | Value |
|---|---|
| Primary Actor | Holder of `sale.void` who neither requested nor authorised the note |
| Trigger | The note's page |

**Preconditions:** Permission `sale.void`; the note `AUTORIZADA` and `CERTIFICADO`, within its month (E4).

**Postconditions (Success):** The note `ANULADA`, `fel.status` `ANULADO`, its entry voided; audit `sale_note.void_request` and `sale_note.void`.

**Rules:** BR-SAL-043, BR-SAL-050, BR-SAL-052, BR-APR-007, BR-JRN-019, BR-TRE-018

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `POST /api/v1/sale-notes/{id}/void` with `If-Match` and `{reason}` |
| 2 | System | Takes the sale's lock, checks the goods the note returned can go out again (`StockEntries.saleNoteReturnVoidable`, the products locked first: `INV_INSUFFICIENT_STOCK` when they were sold since, `INV_RETURN_STOCK_VALUE`), marks the cancellation requested, answers after asking the certifier |
| 3 | System | On the certifier's answer takes the returned goods out of stock again (`ANULACION_DEVOLUCION_VENTA`, at the return's value, dated today), reverses the note's entries (the credit and the cost), frees a bank refund's reference (BR-TRE-018; a refused cancellation keeps it) and writes `ANULADA` |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN` (403). **E2: Stale** `VERSION_CONFLICT` (412). **E3: The requester or the authoriser** `JRN_VOID_BY_AUTHOR` (422, BR-APR-007). **E4: After its month** [api] `SAL_VOID_WINDOW_CLOSED` (422, `params.until`). **E5: Not authorised, or already cancelled** `SAL_SALE_NOTE_STATUS_INVALID` (409). **E6: The certifier refuses**: the note stands (`200`, `fel.cancelRefusalCode`). **E7: The returned goods were sold since** (BR-SAL-043 terminal outcome): refused before the certifier is asked, the note stands (`200`, `fel.cancelRefusalCode` `STOCK_SOLD`); when the certifier's own cancellation arrives after that, the worker ends the note `ANULADA` / `ANULADO` with `stockKept` true, as UC-SAL-038 E6 does for a rejection. **E8: A debit note a receipt applies to** (slice 15d stage 5, BR-SAL-041) [api] `SAL_HAS_COLLECTIONS` (409, `params.balance`, `params.total`): an `NDV` with a posted receipt applied is not cancelled until the receipt is voided; the certifier is not asked. **E9: A live refund on the sale** (V344 T-REF 5b, BR-SAL-052) [api] `SAL_HAS_REFUNDS` (409, `params.refunds`): a credit note is not cancelled while a refund of its sale is pending or posted; reject, withdraw or void the refund first. A debit note moves nothing of the sale's figures and is not held.

#### Alternative Flows

**A1: A note past its term** (BR-TAX-003, BR-SAL-002; T-NOTE stage N1, web only)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | The page of an authorised note whose month ended says so to who could have cancelled it (E4). For a named customer's sale, while the sale's 60 days run and it takes the opposite note, it also advises it: a debit note for a credit note, a credit note for a debit note. The consumer final gets no advice |

#### API Endpoint

`POST /api/v1/sale-notes/{id}/void`: `@RequiresPermission("sale.void")`; `If-Match`.

**Error codes:** `AUTH_FORBIDDEN` (403), `VERSION_CONFLICT` (412), `JRN_VOID_BY_AUTHOR` (422), `SAL_VOID_WINDOW_CLOSED` (422), `SAL_SALE_NOTE_STATUS_INVALID` (409), `SAL_HAS_COLLECTIONS` (409), `SAL_HAS_REFUNDS` (409), `INV_INSUFFICIENT_STOCK` (422), `INV_RETURN_STOCK_VALUE` (422), `INV_MOVEMENT_BEFORE_LAST` (409).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-041-01 | Cancelled within its month | An authorised note | A third person | `200` `ANULADA` `ANULADO` | The entry voided, the balance given back, no drift; a second cancellation `409`; the credit free again | api |
| TC-SAL-041-02 | The certifier refuses; the author's bar (E3, E6) | An authorised note | The requester; the authoriser; the certifier refusing | `422`; `403`; `200` with the code, the note standing | The entry still posted; cancelled once the certifier answers | api |
| TC-SAL-041-03 | After its month (E4) | An authorised note, the clock 40 days on | The cancellation | `422 SAL_VOID_WINDOW_CLOSED` | The note stands | api |
| TC-SAL-041-04 | A cancelled note takes its goods out again (stage 3, BR-SAL-043) | An authorised return, certified | The cancellation by another person | `ANULACION_DEVOLUCION_VENTA` at the return's value; both entries reversed | The stock as before the return; its quantity free for a new note | api |
| TC-SAL-041-05 | Goods sold since stay (E: `INV_INSUFFICIENT_STOCK`) | The same, then the shelf emptied by another sale | The cancellation | `422 INV_INSUFFICIENT_STOCK`, checked at the request | The note, its entries and its movements as they were | api |
| TC-SAL-041-06 | A note's returned goods and a purchase's void (BR-INV-012) | A purchase of a product, a sale after it, a return of the sale's goods by a note | The purchase's void; then the note cancelled, the sale voided and the purchase's void again | `409 PAY_STOCK_MOVED` while the return stands; `200` once every movement after the purchase is undone | The stock as before the purchase | api |
| TC-SAL-041-09 | A bank refund's reference follows the note (BR-TRE-018) | `BANCO` notes of one reference, one after the other | A cancellation the certifier refuses, then accepts; a rejection by the certifier at once, and one by the worker | The claim kept after the refusal and while the answer is pending; freed by the cancellation and by each rejection | No drift | api |
| TC-SAL-041-20 | On screen: the advice past the term (A1) | A pending note, received by the browser as authorised, certified and past its term | Its page as the administrator: a credit note; a debit note; a sale to `CF`; a sale 61 days old | The debit note's advice; the credit note's; none; none | No clock change: the answers are rewritten in the browser | e2e |
| TC-SAL-004-18 | A sale with a live note is not voided | An authorised note | The sale's void; the note cancelled; the sale's void | `409 SAL_HAS_NOTES` (E20 since T-REF stage 6); `200`; `200` | | api |
| TC-SAL-004-19 | A note that kept its goods holds the sale (E20) | A credit sale, a return authorised, the goods sold again, the certifier rejecting the note | The sale's void | `409 SAL_HAS_NOTES` with `params.notes` | The sale stays `CERTIFICADO`; the certifier is not asked | api |
| TC-SAL-041-10 | Cancel the note that owes (BR-SAL-050) | A note on a paid sale | Cancel, also after the receipt's void | The payable is given back and the split settled | Ledger and balances agree | api |
| TC-SAL-041-11 | Cancel a note that did not owe | A later note owes | Cancel the first | What is owed returns to the balance | A `TRASLADO` movement | api |
| TC-SAL-041-12 | A note a later transfer had drawn on (BR-SAL-050) | A note, a receipt's void, a second note | Cancel the first note | Two transfers: one puts back, one moves the rest | The payable is never below 0 at any date | api |
| TC-SAL-041-30 | A live refund holds the note (BR-SAL-052) | A note on a paid sale with a refund pending | Cancel the note | `409 SAL_HAS_REFUNDS` | The note stays certified; once the refund is rejected it is cancelled. The database keeps the same hold (TC-SAL-067-24) | api |
