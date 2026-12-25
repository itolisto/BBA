# T-NOTE use-case list (approved by the user, 2026-12-25)

This is slice 2 of 0.344.0. Items N-103, N-107 to N-110 of `docs/reviews/2026-12-24-prototype-v344.md`.

**Roots**
- `WT` = the branch `track/ref-v344` with T-REF stage 4.
- `MAIN` = `main` at 0.338.22, with T-TILL stage 3.
- `S` = `backend/modules/sales/src/main/kotlin/com/bbacore/sales/sal`; `W` = `web/projects/areas/sales/src`.

**Gap found, no owner today.** Stage 4 lets a paid credit sale take a note, but the web still cannot reach it:
- `creditNoteOffered` needs a balance (`MAIN/W/sale-note-rules.ts:190`).
- The picker sends `open: true` (`MAIN/W/notes/sale-note-form-page.ts:397`).
- `WT/backend/usecase/UseCase-SAL.md` lists this as not built. I put it in stage N1; without it the split never shows.

## Ids

| Kind | Taken |
|---|---|
| Use case | UC-SAL-070 (T-REF holds 060 to 069) |
| Rules, permissions, error codes, audit events | None new |
| Tests | TC-SAL-001-07+, 002-30+, 035-02+, 036-60+, 038-50+, 041-20+, 070-01+ |

## Items

### N-107: find the invoice
- **V344:** one field for invoice, series, authorisation, NIT, code or name (L42099, L42108).
- **Today:** `GET /sales?q=` already matches our number, the DTE number, the name and the NIT (`WT/S/SaleService.kt:165-181`). Series, UUID and customer code are missing. The form asks for the customer first.
- **Change:** `q` gains the series, "serie-número" and the exact UUID. The form gets one search field; the customer becomes optional. Invoices that take no note are listed with their reason.

### N-109: whole return and live totals
- **V344:** "Devolver todo", "Todas" per line, "Limpiar cantidades", and live lines, units, credit and cost (L42173-42200).
- **Today:** a quantity per line and a credit total (`MAIN/W/notes/sale-note-form-page.html`, table footer).
- **Change (web):** the three buttons, plus live lines, units and credit. No cost, which needs `stock_cost.read`.

### N-108: the entry before confirming
- **V344:** a review step with both entries and the refund owed (L42420-42433).
- **Today:** the entry exists only after authorisation. `decide` builds its lines inline (`WT/S/SaleNoteService.kt:813`).
- **Before sending:** new `POST /sale-notes/credit/preview`. It takes the request's body without the co-signature and gives the same refusals, except the co-signature and a repeated bank reference. It writes nothing and takes no number.
- **Before authorising:** `GET /sale-notes/{id}` gains `posting` while the note is pending. If the entry could not post, it carries the refusal's code.
- **Both show** base, IVA, total, "Baja el saldo", "Por devolver al cliente" and the entry, grouped (R-88).
- **Same code as the real entry:** pricing, split and line building move to a new `SaleNotePosting.kt`, called by the request, `decide` and the preview.
- **Cost entry:** its value comes from the stock trigger (`WT/db/migrations/V20261213600000__inv_sale_note_return.sql:358`). I propose moving that formula to one SQL function, used by the trigger and by a new read in `StockEntries`. The alternative, posting and rolling back, would hold locks and number counters.
- **Limit:** the figures are as of that moment. A receipt recorded before the authorisation changes the split.

### N-103: what happened to the goods
- **V344:** received, never left, or still with the customer, which blocks; plus the receipt's number (L42231, L42259-42270). A partial return asks for the signed receipt (L42343).
- **Today:** `ANULACION` returns every unit without asking (`WT/S/SaleNoteService.kt:310-329`), and no note stores a reference.
- **Change:** `goodsOutcome` (`RECIBIDA`, `NO_SALIO`) and `goodsReference` (3 to 80 characters), required when units come back.
- "Quedan unidades con el cliente" exists only on screen. It stops the form and advises a partial return.
- Both outcomes move stock the same way, as in V344.

### N-110: why an action is not available
- **V344:** the operation stays visible, disabled, with its reason (L42146).
- **Today:** the page hides the note buttons (`MAIN/W/sales/sale-page.ts:121`, `:130`). It also reads any lowered balance as a collection (`MAIN/W/sale-rules.ts:685`), so a sale with only a note says it has receipts.
- **Change (web):** disabled buttons with the reason: not certified, voided, asset sale, advance, past 60 days, fully credited, has notes. Without the permission they stay hidden. The CF text of T-TILL stays.

### Leftover: a note past its void term
- I found no written record of this one; the reading is inferred.
- **Today:** the page says only that the term ended (`MAIN/W/notes/sale-note-page.ts:159`).
- **Change:** for a named customer, while the sale's 60 days run, a credit note's page advises a debit note, and a debit note's page a credit note. A CF note gets no advice.

## Use cases

| UC | Change | Endpoint | Permission | Rules |
|---|---|---|---|---|
| **UC-SAL-070** (new) | Preview a credit note | `POST /sale-notes/credit/preview` | `sale_note.create` | BR-SAL-038, 039, 040, 044, 050 |
| UC-SAL-001 | Wider `q` | `GET /sales` | `sale.read` | BR-SAL-010 |
| UC-SAL-002 | Reasons on the page | `GET /sales/{id}` | `sale.read` | BR-SAL-001, 002 |
| UC-SAL-035 | `posting`, the goods fields | `GET /sale-notes/{id}` | `sale.read` | BR-SAL-038, 050 |
| UC-SAL-036 | Finder, whole return, goods, review step; A4 rewritten | `POST /sale-notes/credit` | `sale_note.create` | BR-SAL-039, 044 |
| UC-SAL-037 | The same finder | `POST /sale-notes/debit` | `sale_note.create` | BR-SAL-041 |
| UC-SAL-038 | The authoriser sees the entry and the goods first | `POST /sale-notes/{id}/authorize` | `sale_note.authorize` | BR-SAL-038, 039 |
| UC-SAL-041 | The advice after the term | `POST /sale-notes/{id}/void` | `sale.void` | BR-SAL-043 |

## Rules
- **BR-SAL-039** (Draft) is revised: the outcome, the reference, and goods that never left.
- **BR-SAL-044** (Draft): no total annulment while the customer keeps units.
- I searched BR-SAL, BR-INV and BR-PUR and found no contradiction, so no new conflict. #69 (the note's window) stays with the accountant.

## Schema (one migration, after `V20261224120000`)
- `sale_note` gains `goods_outcome` and `goods_reference`, with an INSERT-only grant.
- `sale_note_insert_check` (latest in `V20261224100000`) and `sale_note_lines_agree` (`V20261213960000`) are restated. T-REF's list restates neither in stages 5 or 6.
- The stock trigger is restated to call the shared formula.
- Earlier notes stay empty and can still be authorised. No backfill. The glossary terms come first.

## Tests

| TC | Checks | Layer |
|---|---|---|
| 001-07 | Series, "serie-número", UUID; another company finds nothing | api |
| 036-60, 61 | Finder with a NIT and a FEL number; a paid sale takes a note; "Devolver todo" | e2e |
| 036-62, 63 | Goods fields required, refused on a discount; the database refuses the same | api |
| 070-01 | Preview equals the posted entry, line by line: unpaid, part-paid, paid, cash, bank, advance, goods | api |
| 070-02 | Random partial returns: previewed cost equals posted cost | api |
| 070-03 | Nothing written, no number taken; accounts hidden as decided | api |
| 035-02, 038-50 | `posting` while pending; a receipt in between changes the split | api |
| 002-30 | Each reason on the sale's page | e2e |
| 041-20 | The advice: named customer, CF, past 60 days | e2e |

## Stages

| Stage | Content | Owns | Gate |
|---|---|---|---|
| **N1** | N-107, N-109, stage 4's web gap, the leftover | `W/notes/*`, `W/sale-note-rules.ts`, `S/SaleService.kt` (list only), `S/SaleController.kt` | `--e2e` |
| **N2** | N-108 | `S/SaleNoteService.kt`, new `S/SaleNotePosting.kt`, `S/SaleNoteController.kt`, `S/SaleNoteModels.kt`, inventory's `StockEntries.kt` and `JdbcStockEntries.kt`, the formula's migration, `W/notes/*` | db-reviewer, advisor, `--e2e` |
| **N3** | N-103 | N2's `sales` files, the columns' migration, `SaleNoteFixture.kt` | db-reviewer, advisor, `--e2e` |
| **N4** | N-110, and question 3 if yes | `W/sales/sale-page.ts`, `W/sale-rules.ts` | `--e2e`; for question 3 also db-reviewer and advisor |

**N1 to N3 run in parallel with T-REF stage 5**, once stage 4 is committed and T-TILL stage 3 is merged into the branch. **N4 waits for stage 6**, which changes the same page and the void.

**Stage 5 keeps** (inferred from REF-B): the new refund files, `ReceiptService.kt`, `ReceiptReturns.kt`, `CustomerNoteService.kt`, `SaleRefundPayables.kt`, `TreasuryTray.kt`, `receipt-page.ts`, `sale-page.ts`, `SaleFixture.kt`, `RefundDesk.kt`, `demo-data.py`.

**One handover.** Stage 5 needs one call in `SaleNoteService.requestVoid` (no note cancelled while a refund stands, BR-SAL-052). It adds that call last, after N2 and N3 merge.

**Shared files that cannot be split:**
- `openapi.json` is regenerated.
- The sales `es.json` takes separate blocks.
- `BR-SAL.md`, `UseCase-SAL.md`, UC-SAL-041, `SCHEMA_NOTES.md` and `status.md` take separate rows or sections.

## Taken provisionally
1. The requester states what happened to the goods; the authoriser sees it and does not confirm it separately.
2. A partial return also accepts `NO_SALIO` (undelivered units).
3. The receipt's number is free text, not checked for repeats.
4. The co-signature does not bind the goods fields, as it does not bind the lines (BR-SAL-042).
5. A debit note shows its entry before authorising, not before sending.
6. No search by customer code; the customer picker covers it.
7. V344's "Quitar" per line is left out: an empty quantity does the same.

## What the user decided (2026-12-25)

- **The list is approved** (V344:notes-list): four stages, a local commit each, stop only for a real decision, never push.
- **The warehouse receipt's number (V344:N-103a):** required whenever goods come back, except a cash refund at the till, where it is optional. Optional too when the goods never left (V344:N-103c, the user, 2026-12-25).
- **Who sees the accounts in the preview (V344:N-108a):** everyone sees the amounts and the split; the accounts need `journal.read`, the cost entry also `stock_cost.read`. No new access.
- **Voiding a sale asks what happened to the goods too (V344:N-103b):** the same two fields, in N4, after T-REF stage 6.
