### UC-SAL-070: Preview a credit note

**Goal:** Whoever requests a credit note sees what it would post before requesting it: the amounts, what lowers the sale's balance, what becomes owed back to the customer and the accounting entry.

**Description:** V344 N-108 (T-NOTE stage N2; decisions V344:N-108a, R-88). The request's body (UC-SAL-036) without the co-signature. The system prices the note, splits it and builds its lines with the same code the request and the authorisation use (`SaleNotePosting`), and values returned goods with the same database function the stock movement's trigger uses (`stock_sale_return_value`), so the answer is what would post. It reads one snapshot in a read-only transaction: it writes nothing, takes no number, claims no reference, records no audit event and takes no lock a writer could wait for; it needs no `Idempotency-Key`. **The figures are as of that moment:** a receipt, a note, a void or a stock movement recorded before the authorisation changes them (a receipt moves the split from the balance to what is owed back), and notes still pending are not counted in the split until they are authorised. The preview does not run the ledger's own checks of the entry (an inactive account or dimension, a required dimension, a closed month and its late dating): the authorisation may still be refused by one of them.

| Field | Value |
|---|---|
| Primary Actor | Holder of `sale_note.create` |
| Trigger | The credit note's form, before "request" |

**Preconditions:** Permission `sale_note.create`; the sale is the company's. `refundForm` `BANCO` also needs `bank.read`, `EFECTIVO` also `cash.operate` and the requester's open cash session at the sale's branch.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-SAL-038, BR-SAL-039, BR-SAL-040, BR-SAL-044, BR-SAL-050

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `POST /api/v1/sale-notes/credit/preview` with the request's body without `coSignatureId` |
| 2 | System | Applies the request's checks and prices the note (UC-SAL-036) |
| 3 | System | Builds what the authorisation would post: the split between balance and payable (BR-SAL-050), the MAIN entry's lines and, for returned goods with a value, the COST entry's lines |
| 4 | System | Answers `200` with `base`, `vat`, `total`, `balanceLowered`, `refundOwed`, `entry`, `costEntry`, `entryHidden`, `costEntryHidden` and, when the entry could not post, `refusal` |

**The answer.** Amounts in cents. `entry` and `costEntry` are lists of `{accountId, accountCode, accountName, debit, credit}` in the order they would post, one line per posting line (the screen groups them, R-88). `balanceLowered` plus `refundOwed` is `total` for `SALDO`; both are 0 for a cash or bank refund. A field that does not apply or that the session may not see is **absent**, never 0 or empty: without `journal.read`, `entryHidden` is true and neither `entry` nor `costEntry` is sent; when goods come back and the session lacks `journal.read` or `stock_cost.read`, `costEntryHidden` is true and `costEntry` is not sent (V344:N-108a, no new access). With nothing returned, `costEntry` is empty. `refusal` is `{code, params, fieldErrors}`; with it, `entry` and `costEntry` are absent, and `balanceLowered` and `refundOwed` too when the refusal came before the split.

#### Error Flows

**A1: The review step on the form** (at Step 1) (V344 N-108, T-NOTE stage N2, web)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Solicitar nota" on UC-SAL-036's form, or the till's cash refund |
| 2 | Web | Makes the page's checks, then sends the preview with the body it would request; a refusal shows where the request's does (under the line, the date, or above the button) and no review opens |
| 3 | Web | Opens "Revise la nota de crédito": what happened to the goods and the receipt's number when units come back (UC-SAL-036 A7), base, IVA and total from the server, "Baja el saldo" and "Por devolver al cliente" (a cash or bank refund shows what is paid back instead, since both answer 0), the entry and the cost's entry apart, the lines of one account summed by side (R-88). A hidden entry or cost says in one line that it needs another permission; a `refusal` says why the note could not be authorised today, and the note can still be requested |
| 4 | User | "Volver" goes back to the form with everything typed; "Solicitar" requests that same body. A cash refund asks the supervisor's co-signature after this, for the previewed total |

**E1: A bad body** (at Step 1) `VALIDATION_FAILED` (400), as UC-SAL-036 E1; `coSignatureId` is an unknown field here. `goodsOutcome` and `goodsReference` are accepted and checked as the request's (UC-SAL-036 E11, BR-SAL-039): a preview that takes units back needs them too.

**E2: No permission** `AUTH_FORBIDDEN` (403). A sale unknown or of another company: `400 VALIDATION_FAILED` on `saleId`.

**E3: The request's refusals** (at Step 2) [api] as UC-SAL-036 E3 to E7, E9 and E11, with the same codes and params (BR-SAL-039, BR-SAL-040, BR-SAL-044), except those of the co-signature (`CASH_NEEDS_COSIGN`, `SAL_COSIGNATURE_INVALID`) and a repeated bank reference (`TRE_REFERENCE_DUPLICATE`), which only the request answers. A cash refund with no open session: `POS_SESSION_REQUIRED` (409).

**E4: The entry could not post** (at Step 3) [api] the role that names what is owed back is empty or names the sale's own account (`SAL_SYSTEM_ACCOUNT_MISSING`, BR-SAL-050, UC-SAL-038 E8), a role of the note's accounts is missing, or the stock refuses the return's date (`INV_MOVEMENT_BEFORE_LAST`): a note refunded to the balance or to a bank answers `200` with `refusal`, since it can still be requested; a cash note posts with its request, so the preview answers the error itself.

#### API Endpoint

`POST /api/v1/sale-notes/credit/preview`: synchronous, writes nothing. `@RequiresPermission("sale_note.create")`. No `Idempotency-Key`, no `If-Match`.

**Error codes:** `VALIDATION_FAILED` (400), `AUTH_FORBIDDEN` (403), `POS_SESSION_REQUIRED` (409), `SAL_SALE_NOTE_NOT_ALLOWED` (409), `SAL_SALE_NOTE_REFUND_NOT_ALLOWED` (422), `SAL_SALE_NOTE_WINDOW_CLOSED` (409), `SAL_SALE_NOTE_ABOVE_SALE` (422), `SAL_SALE_NOTE_ANNULMENT_TOTAL` (422), `SAL_SALE_NOTE_RETURN_ABOVE_SOLD` (422), `SAL_SYSTEM_ACCOUNT_MISSING` (422, cash only), `INV_MOVEMENT_BEFORE_LAST` (409, cash only).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-070-01 | The previewed entry is the posted one | Unpaid, part-paid and paid credit sales; goods; a cash sale refunded to a bank and at the till; an advance | Preview, then request and authorise the same note | `200` | `entry` and `costEntry` equal the posted entries line by line; `base`, `vat`, `total` equal the note's; the split equals what the balance and the payable moved | api |
| TC-SAL-070-02 | Random partial returns | A product whose cost does not divide evenly, on two lines; a fixed seed; some notes cancelled between | Preview, request, authorise, repeatedly | `200` | The previewed cost equals the posted cost each time, the last unit's remainder included | api |
| TC-SAL-070-03 | Nothing written, nothing waited for, who sees what | Another transaction holds every row a writer would lock | Preview; sessions without `journal.read`, without `stock_cost.read`, without `sale_note.create`, of another company | `200`; hidden fields absent with their flags; `403`; `400` on `saleId` | Row counts, counters and versions unchanged; the next request takes the first number | api |

The review on screen is tested in UC-SAL-036 (TC-SAL-036-64..68).
