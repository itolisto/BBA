### UC-SAL-004: Void a sale

**Goal:** A person other than the issuer annuls a certified sale while its DTE can still be cancelled. The DTE is cancelled at SAT and the sale is reversed, without erasing it.

**Description:** Voids a `CERTIFICADO` sale with a reason. It works in the order of BR-SAL-012 (ADR-0018) and never asks the certifier before the local checks pass:

1. In one transaction, the local checks: the person may void this sale (`sale.void`, or `sale.void_till` for a sale the till covers, A6, V344:R-74a); the person is not the sale's issuer (BR-APR-007, the user's decision 2026-11-25; checked before A3's `find` as well, so the issuer's attempt asks no certifier); the sale's state and version; today within its cancellation window (BR-SAL-001); no IVA withheld and no abono applied to it (BR-SAL-009, E6; money receipts do not stop it, A7); no note standing on it (E20); what happened to the goods, when units come back (E23); when money is applied, the payable's account (E22); its period open (`Postings.checkVoid`, BR-JRN-005). Then the sale is marked `ANULACION_PENDIENTE` with the reason (and what happened to the goods), with a `CANCEL` outbox row and the `audit_event` `sale.void_request`, and committed. From then on its period cannot be closed (BR-PER-005).
2. After that commit, `FelCertifier.cancel`.
3. On `CANCELLED`, in one transaction, the reversal:
   - both entries through `Postings.voidFor`, on the sale's date (BR-JRN-014);
   - the stock of its product lines given back at the value it took, dated the void's business date (BR-INV-013);
   - on credit, a transfer to what is owed to the customer for each posted receipt applied (A7, BR-SAL-050), and the customer's balance lowered by what was not collected;
   - the sale `ANULADA` / `ANULADO`, and the `audit_event` `sale.void` (CRITICAL, BR-AUD-002).

A refused cancellation returns the sale to `CERTIFICADO`. An unreachable certifier leaves it `ANULACION_PENDIENTE` for the worker, which completes the same steps. A sale still `PENDIENTE` is first resolved with `find` (A3). The sale stays listed as `ANULADA` with its number (BR-NUM-002). After the window a sale to a named customer is corrected only by a credit note (7c); a sale to the consumer final takes none (V344:R-74), so it has no route.

**Slice 19c** (built 2026-12-09): the void of a sale of fixed assets, by a person (this use case) or by the system when the certifier rejects the DTE (BR-SAL-013), also reverses the asset's disposal entry `BAJ` (BR-JRN-019), sets the authorisation `ANULADO` with the void's reason and the asset `ACTIVO` again, in the same transaction as the sale's reversal (`FixedAssetSales.voided`); a closed month of the sale refuses the void as for any sale (`JRN_PERIOD_CLOSED`, E7), and nothing of the asset changes. BR-AST-017.

| Field | Value |
|---|---|
| Primary Actor | Finance manager; the store supervisor for a cash sale to the consumer final whose cash session is open (A6) |
| Trigger | "Anular venta" on the sale's page, writes the reason and confirms |

**Preconditions:** Permissions `sale.read` and `sale.void`, or `sale.read` and `sale.void_till` for a sale the till covers (A6). The user did not issue the sale (BR-APR-007). A certifier configured. The sale `CERTIFICADO` within its window, with no IVA withheld and no abono applied (a receipt that withheld, or the abono, is voided first), in an open period. Money receipts may apply (A7).

**Postconditions (Success):**

- The sale `ANULADA` / `ANULADO` with `void_reason`, `goods_outcome` and `goods_reference` (when units came back, E23), `void_requested_*`, `fel_cancelled_at`, `voided_at` and `voided_by`; its `version` raised by each step.
- Both entries `VOIDED`, with reversals `RV` (UC-JRN-004's postconditions).
- An `ANULACION_VENTA` movement per `VENTA`.
- On credit, `customer_balance` lowered by the total less what the posted receipts applied (A7). Each such receipt stays `CONTABILIZADO` and applied, and has one `TRASLADO` movement of its application's amount with its entry `AJ` (debit the sale's receivable line, credit the payable).
- `audit_event` `sale.void_request` (WARNING, with the number and the reason) and `sale.void` (CRITICAL, with the number, the reason, the reversals' numbers and the DTE's cancellation), and the ledger's `journal_entry.void` and `journal_entry.post`.

**Rules:** BR-SAL-001, BR-SAL-033, BR-SAL-034, BR-SAL-009, BR-SAL-010, BR-SAL-012, BR-SAL-039, BR-SAL-048, BR-SAL-050, BR-SAL-052, BR-JRN-016, BR-JRN-018, BR-INT-006, BR-INV-009, BR-INV-013, BR-JRN-005, BR-JRN-014, BR-PER-005, BR-AUD-002, BR-APR-005, BR-APR-007, BR-POS-005, BR-TRE-013, BR-AST-019, BR-BIL-011

**Prototype:** `anularVenta` L1018 with `pedirAnular` L1772, unreachable from the live screen. Deliberate differences: the parity table "Anular venta".

**Lock order:** the first transaction: the sale `FOR NO KEY UPDATE`, (A6, `sale.void_till`) its cash session `FOR SHARE` (before the ledger's period, as a close takes them), (money applied, A7) the payable account `FOR SHARE`, (slice 19c, an asset sale) the depreciation's advisory lock, its assets and their movements, `Postings.checkVoid` (the period shared; **10a**, built: then the sale's live entries `FOR NO KEY UPDATE` and treasury's `EntryVoidHolds`, read without a lock), then (A7) the period of the latest transfer's date. The reversal: the sale, the pre-invoice it emitted, the customer (credit), (7d) the session of a sale it counted `FOR SHARE`, an asset sale's assets, (A7) the payable account `FOR SHARE`, `Postings.voidFor`, `StockEntries.saleReturn`, then, per receipt in the order of its entry's date and number, the accounts and the period `FOR SHARE` and the `AJ` counter (the transfers come after the stock: an inventory adjustment takes products, then that counter), the movements and the sale ("Entities", "Lock order"). The void never locks a receipt: every receipt writer takes the receipt first, then the sale.

**7d** (built 2026-11-26, BR-POS-005; tested under UC-POS-005, TC-POS-005-08, TC-POS-005-09): a cash sale counted in an open cash session drops out of its expected cash once `ANULADA` (its money is handed back from the drawer); one counted in a closed session leaves the session's frozen figures as they are, and its reversal credits the cash account outside any session. The issuer, the session's cashier, still cannot void it (E15). The same holds for the system's void of a rejected sale (UC-SAL-003 A2).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Anular venta". The dialog names the sale, its DTE and its entries, and says: the DTE is cancelled at SAT through the certifier, which cannot be undone; the entries are reversed and the stock returns; the sale stays visible as annulled; the deadline (`voidableUntil`). It asks for the reason (required, up to 500 characters). When the void puts units back (`voidReturnsGoods`) it also asks what happened to them and the warehouse's receipt (E23). The user writes it and confirms |
| 2 | Web | Sends `POST /api/v1/sales/{id}/void` with `{ "reason": "…" }` (and `goodsOutcome`, `goodsReference` when `voidReturnsGoods`, E23), `If-Match: "<version>"` and an `Idempotency-Key` |
| 3 | System | Checks the person holds `sale.void`, or `sale.void_till` with `sale.read` (E1); checks a certifier is configured (E13); validates the body (`reason` 1 to 500 after trimming; the form of the goods fields); reads the sale, refuses its issuer (E15) and checks what happened to the goods (E23) before A3 asks the certifier anything |
| 4 | System | In one transaction, locks the sale `FOR NO KEY UPDATE` where the id matches and checks, in this order:<br>- only without `sale.void`: the sale is one the till covers (E1, A6);<br>- the user is not its issuer (E15, again under the lock);<br>- it is `EMITIDA` / `CERTIFICADO` (E3, E4);<br>- what happened to the goods, again (E23);<br>- the version (E9);<br>- today in Guatemala is on or before `SalesParameters.dteCancellationDeadline(saleDate, finalConsumer)`, `finalConsumer` from the sale's customer (E5);<br>- it has no line in a store-credit batch still `EMITIDA` (E21; a certified sale only reaches a batch, so A3's `find`, of a pending one, needs no such check);<br>- no IVA withheld by a live receipt and no live abono apply to it (E6; read under the sale's lock, which every receipt and note writer takes first);
<br>- no live note stands on it (E20), and no live refund (BR-SAL-052);
<br>- when money receipts apply, the sale's payable account: the one its first movement fixed, else the role `CUSTOMER_REFUNDS_PAYABLE`'s (E22);<br>- an asset sale only (slice 19c): `FixedAssetSales.checkVoid`, under the depreciation's advisory lock and its assets' locks, refuses a later open month's run that skipped one of them (E17) and checks the disposal entries' period;<br>- `Postings.checkVoid(SALE, id)` finds its period open, holding the period shared (E7);<br>- when money receipts apply, the date of their latest transfer can be posted (`Postings.postingDate`), so a closed current month is refused before the certifier is asked (E7).<br>Then sets `ANULACION_PENDIENTE` with the reason, the goods fields, who and when, raising the version; inserts the `CANCEL` outbox row and the `audit_event` `sale.void_request`; stores the answer for the key. Commits |
| 5 | System | After the commit, claims the outbox row and calls `FelCertifier.cancel(sale, reason)` |
| 6 | System | The certifier answers `CANCELLED`. In one transaction:<br>- locks the sale (still `ANULACION_PENDIENTE`) and, on credit, the customer;<br>- reverses the entries through `Postings.voidFor(SALE, id, reason)`: the period shared and open, the next `RV` numbers, each reversal on its entry's date (UC-JRN-004 step 5);<br>- gives the stock back through `StockEntries.saleReturn`: an `ANULACION_VENTA` per `VENTA`, in the reverse order of the exits, dated today's business date, each of its `VENTA`'s quantity and value;<br>- on credit, posts one transfer per posted receipt applied (A7): its movement, caused by the receipt, shown by the receivables reports on the day of the void;<br>- sets `ANULADA` / `ANULADO` with `fel_cancelled_at`, who and when, raising the version (on credit the balance trigger lowers `customer_balance` by the total, after the transfers raised it);<br>- marks the outbox row done and inserts the `audit_event` `sale.void` |
| 7 | System | Answers `200` with the sale and the new `ETag` |
| 8 | Web | Shows "Se anuló la factura {VTA} y se canceló su DTE." and the page in its new state |

#### Error Flows

Every refusal of steps 3 and 4 changes nothing and calls no certifier.

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A user with neither `sale.void` nor `sale.void_till` answers `403` with `params.permission` = `sale.void`, before anything else; one with `sale.void_till` and no `sale.read`, `403` with `sale.read`. With `sale.void_till` alone, a sale the till does not cover (A6) answers `403` with `sale.void` too: not the consumer final's, on credit, received by card (in part or whole) or at a bank, counted in no cash session, or counted in one that is closed or waits for review. Nothing changes and the certifier is not asked (V344:R-74a, BR-POS-005) |
| 2 | Web | A user without the permission sees no "Anular venta"; the supervisor's button is built with the till (T-TILL) |

**E2: Not found** (at Step 4) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `404` for an unknown id, another tenant's, or not a UUID |

**E3: Not voidable in its state** (at Step 4) `SAL_STATUS_INVALID` (BR-SAL-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The sale is `ANULADA` (rejected or voided), or `ANULACION_PENDIENTE` (a void already asked), also when two voids run at once and the other got there first. Answers `409` with `params.status` and `params.felStatus` |
| 2 | Web | Reloads the sale |

**E4: Certification still pending** (at Step 4) `SAL_FEL_PENDING` (BR-SAL-012)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The sale is `PENDIENTE` and A3 could not resolve it (the certifier holds no DTE for it yet, or did not answer). Answers `409`; nothing changes. The worker keeps certifying it; once it is `CERTIFICADO` it can be voided, and a rejection voids it by itself (BR-SAL-013) |
| 2 | Web | Says the invoice is still waiting for the certifier and can be voided once certified |

**E5: Cancellation window over** (at Step 4) `SAL_VOID_WINDOW_CLOSED` (BR-SAL-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Today is after the sale's cancellation deadline: **the last day of the month following the sale's month**, and for a sale to the consumer final the last day of the sale's own month (V344:R-76, R-76b, V344 T-REF stage 3; a-12, the sale's own month for every sale, reversed for the others; conflicts #65, #68; Draft, SAT's term is with the accountant). The sale's month must also still be open (E7). A sale note keeps its own month (BR-SAL-043). Answers `422` with `params.until` (ISO date) |
| 2 | Web | Says the DTE can no longer be cancelled ("El plazo para anular el DTE venció el {until}."; the refusal cannot know the customer, so it advises nothing). The sale's page adds, for a named customer, that a credit note is the route (UC-SAL-036, slice 15d); a sale to the consumer final takes none (UC-SAL-002 A5). After `voidableUntil` the page shows "Anular venta" disabled with that date (UC-SAL-002 A6); the consumer final's has no button (A5) |

**E6: IVA withheld or an abono applied** (at Step 4) [api] `SAL_HAS_COLLECTIONS` (BR-SAL-009), live with 7b-2, narrowed by V344 T-REF stage 6

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A posted receipt applied to the sale withheld its IVA (`params.reason` `VAT_WITHHELD`), else a posted abono applies to it (`ABONO`). Answers `409` with `params.reason`, `params.balance` and `params.total`; nothing changes and the certifier is not asked. That receipt or abono is voided first (UC-SAL-010, UC-SAL-033); a DTE used in a withholding certificate is not cancelled (BR-SAL-001). Money receipts do not refuse (A7). The database refuses both too (`sale_guard`, the void's proof). Tested by TC-SAL-004-32 |
| 2 | Web | The sale's page disables "Anular venta" with the reason (`voidBlockedBy`, UC-SAL-002) |

**E7: Period closed** (at Step 4) `JRN_PERIOD_CLOSED` (BR-JRN-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The period of the sale's date is closed (`Postings.checkVoid`), or, with money applied, no open period can take the latest transfer (`Postings.postingDate`, BR-JRN-018). Answers `409` with `year` and `month`; nothing changes, the certifier is not asked. Since slice 13b the month checked is that of the sale's entries (a sale posted late is in the month it posted, BR-JRN-018), and it stays strict for a sale (`Postings.checkVoid` with `keepDate`): a sale of a closed month is not voided, though its window runs to the end of the following month: its entries reverse on the sale's date (BR-JRN-019; TC-SAL-004-25, TC-JRN-004-38). Only a credit note then corrects it, and a sale to the consumer final has none. Only a cancellation already pending when a forced close shuts its month is reversed today, when the certifier confirms it (BR-SAL-013; ADR-0023 amendment 2, accepted 2026-12-08; TC-PER-003-26). |
| 2 | Web | Says the period is closed |

**E8: No reason** (at Step 3) [api] `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A missing, `null` or blank `reason` answers `REQUIRED`; one over 500 `TOO_LONG`; any other field `UNKNOWN_FIELD`. Answers `400` |
| 2 | Web | The dialog keeps the confirm button disabled until there is a reason |

**E9: Stale version** (at Step 4) `VERSION_CONFLICT`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The version does not match and the sale is still `CERTIFICADO`. Answers `412` with `params.current` (the worker's certification raised it, for one) |
| 2 | Web | Reloads the sale |

**E10: Missing `If-Match`** (at Step 3) [api] `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `428` |

**E11: Missing, replayed or reused key** (at Step 2) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-SAL-003 E15. A replay answers the stored `200` of step 4 (`ANULACION_PENDIENTE`) and never calls `cancel` again: the outbox row carries it |

**E12: The certifier refuses the cancellation** (at Step 5) `SAL_FEL_CANCEL_REFUSED` (BR-SAL-001, BR-SAL-012)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The certifier answers `REFUSED` (SAT's window over, or a DTE already in a filing). In one transaction: the sale back to `CERTIFICADO` with `fel_cancel_refusal_code`, the request fields cleared (the goods fields too), the outbox row done, and the `audit_event` `sale.void_refused` (WARNING, with the code). Answers `422` with `params.felCode`; nothing is reversed |
| 2 | Web | Says the certifier refused the cancellation, with its code, and that the sale stands. The sale's page adds, for a named customer only, that a credit note is the route (UC-SAL-002 A5) |

**E13: No certifier** (at Step 3) `SAL_CERTIFIER_NOT_CONFIGURED` (BR-INT-006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-SAL-003 E4: `503`, nothing changes |

**E15: The issuer voids it** (at Steps 3 and 4) `JRN_VOID_BY_AUTHOR` (BR-APR-007), the user's decision 2026-11-25

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The user issued the sale (`created_by`), administrator included. Answers `422` with `params.document` `SALE`; nothing changes, no certifier is asked (not even A3's `find` for a pending sale) and no outbox row is written. The database refuses the void request too (`sale_guard`: `void_requested_by` equal to `created_by`). The system's void of a rejected sale (BR-SAL-013) is not a person's void and is not barred |
| 2 | Web | For the issuer, the sale's page shows "Anular venta" disabled with "Usted emitió esta factura: debe anularla otra persona." under the header (UC-SAL-002) |

**E14: Waited too long for a lock** (at Steps 4 and 6) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A close of the period, or another writer of the sale, the customer or a product, holds it past the lock timeout. At step 4: `503` with `Retry-After`, nothing changes. At step 6: the sale stays `ANULACION_PENDIENTE` with the DTE cancelled, and the worker completes the reversal (A2) |

**E16: Matched in a closed bank reconciliation** (at Step 4) `TRE_ENTRY_RECONCILED` (BR-TRE-013), built with increment 10a (2026-11-26)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A sale received on a bank account whose bank line is matched in a `CERRADO` bank reconciliation: `Postings.checkVoid` locks the sale's live entries `FOR NO KEY UPDATE` and asks treasury's `ledger.api.EntryVoidHolds`, among the local checks of step 4, so the certifier is never asked to cancel the DTE. A reconciliation cannot close while the sale is `ANULACION_PENDIENTE` (UC-TRE-013 E8), so the reversal of step 6 is never refused by it. Tested under UC-TRE-013 (TC-TRE-013-10; the close's hold, TC-TRE-013-04). Answers `409` with `params.year` and `params.month`, and `params.bankAccountId` and `params.statementId` only for a holder of `bank.read` (the user's rule "bank detail only with bank.read", fix round of 10a); nothing changes and no number is taken. The database refuses it too (treasury's guard on `journal_entry`). A match in an `ABIERTO` reconciliation does not stop the void (the match then names a voided entry, UC-TRE-011 A2). Since slice 13b unchanged for a sale: its void keeps its entries' month, a closed one refusing first (E7, BR-JRN-019, a-12), so its reversal never falls after a closed statement's month (BR-TRE-013 as revised by conflict #14; TC-TRE-013-18) |
| 2 | Web | Says the bank reconciliation of that month must be reopened first (UC-TRE-024, by a holder of `bank.approve`) |

**E17: A later month's depreciation run skipped a sold asset** (at Step 4) `AST_LATER_RUN_SKIPPED` (BR-AST-019), since 2026-12-10

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An asset sale only (slice 19c), in `FixedAssetSales.checkVoid` before the sale's own period check (E7; the depreciation's advisory lock comes before the period's row, as at the issue): under that lock and the assets' locks, a live run of a month that starts after the sale's date and is still `OPEN` skipped one of its assets that would depreciate in it once `ACTIVO` (a month closed since does not hold it, BR-AST-018). `409` with `params.year` and `params.month` of the latest such month and `params.movement` (the asset's disposal movement); nothing changes and the certifier is not asked. The certifier's rejection, and a certified sale's cancellation once requested, are not refused: the asset returns `ACTIVO` and the close's depreciation check shows the month it missed (user, 2026-12-10). Tested by TC-SAL-004-16 |
| 2 | Web | Says that month's depreciation is voided first (UC-AST-009) |

**E18: Retired** (V270 slice A3, 2026-12-15; the id is never reused). Slice 20f's flow refused the void of a sale that a live payroll deduction applied to (`SAL_SALE_HAS_PAYROLL_DEDUCTION`, retired, never reused). No payroll deduction exists any more; a sale whose receipts apply to it is refused by E6, and a batch receipt is voided by UC-SAL-010 A4 (BR-SAL-048).

**E19: A live sale applies the advance** (at Step 4) `SAL_ADVANCE_APPLIED` (BR-SAL-033, BR-SAL-034) (slice 14f stage 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Beside E6, under the sale's lock (an applying sale locks its advances first): an advance some `EMITIDA` sale applies: `409` with `params.sales` (their numbers); nothing changes and the certifier is not asked. The applying sale's void frees it; the database's `sale_advance_holds` refuses a void request on an applied advance too (TC-SAL-003-81). Tested by TC-SAL-003-78 |
| 2 | Web | Says which invoices apply the advance |

**E20: A note stands on the sale** (at Step 4, since slice 15d) `SAL_HAS_NOTES` (BR-SAL-043)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Beside E6, under the sale's lock: a note of the sale `AUTORIZADA` (refunded to the balance too), or `ANULADA` with `stock_kept` (its returned goods stay in stock, so the sale's own exit cannot be returned): `409` with `params.notes` (their numbers); nothing changes and the certifier is not asked. A note's void frees it (a kept one never does: a correcting amount-only note is the path) |
| 2 | Web | The sale's page shows "Anular venta" disabled with the standing notes' numbers (UC-SAL-002 A6) |

**E22: No payable account** (at Step 4, V344 T-REF stage 6) `SAL_SYSTEM_ACCOUNT_MISSING` (BR-SAL-050, BR-COA-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Money receipts apply and the sale has no payable account: the role `CUSTOMER_REFUNDS_PAYABLE` names none, or names the sale's receivable account. Answers `422` with `params.role`; nothing changes and the certifier is not asked (TC-SAL-004-32) |

**E21: The sale is in a batch sent to RR.HH.** (at Step 4, V344 T-REF) `SAL_IN_STORE_CREDIT_BATCH` (BR-SAL-048)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Under the sale's lock: a line of the sale in a store-credit batch still `EMITIDA` (UC-SAL-053): `409` with `params.month` (the batch's, `YYYY-MM`); nothing changes and the certifier is not asked. Without this the batch's return could be neither loaded nor applied (UC-SAL-055 E4), a batch is never cancelled and no later month is emitted (UC-SAL-053 E2). The emission takes each invoice it sends `FOR SHARE` before it writes the lines, so the two never both take a sale |
| 2 | Web | "No se puede anular: la venta está en el lote de descuento por planilla de {month}, ya enviado a RR.HH. Aplique primero su devolución." Once the batch is `APLICADA` the sale follows the other rules: what it paid is owed back to the associate (A7), and one left in arrears is voided as usual |

**E23: What happened to the goods** (at Step 3, checked again at Step 4) [api] `VALIDATION_FAILED` (BR-SAL-039, V344:N-103a, N-103b, N-103c; T-NOTE stage N4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A void puts units back in stock when the sale has a product line (each has its `VENTA`, which `StockEntries.saleReturn` gives back; an asset sale, a service sale and an advance have none). It then requires `goodsOutcome`, `RECIBIDA` (the warehouse received them) or `NO_SALIO` (they never left), and with `RECIBIDA` `goodsReference`, the warehouse's receipt number, trimmed, one line of 3 to 80 characters. The reference is optional on a cash sale counted in a cash session (`CONTADO`, paid whole in cash, whatever its session's state now) and with `NO_SALIO`. With no units to return both fields are refused. `400` on `goodsOutcome` (`REQUIRED`, `NOT_ALLOWED_VALUE`) and `goodsReference` (`REQUIRED`, `NOT_ALLOWED_VALUE`; in the body itself, with E8, `TOO_SHORT`, `TOO_LONG`, `INVALID_FORMAT`); a blank reference is read as absent. Checked after E1, E2 and E15 and before E9 and every later check, so before the certifier is asked, A3's `find` included; a sale that can no longer be voided answers E3 instead. Both outcomes move the stock and post the same entry. The requester states them; the request's and the void's audit events hold them; a refused cancellation clears them and the next request says them again. A void already pending when this was added, a sale voided before and a rejected sale carry neither. The database holds the rule on the request (`sale_guard`, `sale_goods_shape_ck`). Tested by TC-SAL-004-40 to 004-46 |
| 2 | Web | While `voidReturnsGoods`, "Anular venta" opens a dialog of its own, the same title, message, warning and reason, then the credit note form's question "¿Qué pasó con la mercadería?" ("Bodega recibió las unidades", "La mercadería nunca salió", "Quedan unidades con el cliente") and "Número de recepción o acta": required with the first except on a cash sale counted in a cash session and received wholly in cash, optional with the second. The third is never sent: the confirm is disabled ("No se puede anular la venta por unidades que siguen con el cliente.") and the dialog says what to do instead: a named customer whose sale takes a credit note, a partial one ("Devolución de mercadería"); any other, the consumer final included, the goods come back before the void. The API's field errors show on their fields. With no units to return the window is the plain confirmation. The page of a voiding or voided sale shows the outcome and the receipt's number among the sale's data |

#### Alternative Flows

**A1: The user cancels** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Chooses "Cancelar". Nothing is sent |

**A2: The certifier is unreachable or times out** (at Step 5) (BR-SAL-012)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The sale stays `ANULACION_PENDIENTE`, with the outbox row's `last_error`. Answers `200` with the sale `ANULACION_PENDIENTE` |
| 2 | Web | "La anulación quedó pendiente del certificador; se completará automáticamente." |
| 3 | System | `SaleFelWorker` claims the row; after a `TIMEOUT` it asks `find` first. `CANCELLED` runs step 6; `VALID` calls `cancel`; a `REFUSED` answer runs E12, with actor type `system` |

**A3: A pending sale is resolved first** (at Step 4) (BR-SAL-012)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The sale is `PENDIENTE`. Before its transaction the request claims the sale's `CERTIFY` row and asks `find`. `VALID` records `CERTIFICADO` with the data found (`sale.certify`), and the void goes on from step 4 with the version just raised: the web's `If-Match` is accepted when it was the pending sale's. `NONE` or no answer releases the claim, and the void answers E4 |

**A4: A cash sale, or one without products** (at Step 6)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A cash sale locks no customer and changes no balance; a sale without products moves no stock and has one entry to reverse |

**A5: A pre-invoice's sale** (at Step 6, and in UC-SAL-003 A2's rejection) (BR-BIL-011) (revision 21b, designed 2026-12-11)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | When the sale is an `EMITIDA` pre-invoice's (`billing_bill.sale_id`), the transaction that sets it `ANULADA` also locks that pre-invoice `FOR UPDATE` (after the sale and the customer), sets it `ANULADA` and gives its extra services back (`PENDIENTE`), raising its version; the contract's period may then be generated again (UC-BIL-004 A2). The same holds for the system's void of a rejected sale. Tested by TC-BIL-010-05, TC-BIL-010-06 |

**A6: The store supervisor voids at the till** (at Steps 3 and 4) (V344:R-74a, BR-POS-005, BR-APR-007; `sale.void_till`, V344 T-REF stage 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The person holds `sale.void_till` and `sale.read` and not `sale.void`. The sale is covered when it is `CONTADO`, to the consumer final, received whole in Caja (cash, not card, not mixed, not a bank account), counted in a cash session, and that session is `ABIERTA`. The issuer is refused all the same (E15), and another company's sale is `404` (E2). A pending sale is checked before A3's `find`, so an uncovered one asks the certifier nothing |
| 2 | System | At step 4, under the sale's lock, locks the session `FOR SHARE` and reads its state (a close in progress is waited for and the state read as it committed), then goes on as for anyone. Once `ANULACION_PENDIENTE` commits, the session cannot be closed or sent to review until the sale is reversed or certified again (BR-POS-006, `POS_SALES_PENDING_CERTIFICATION`), so the certifier's call holds no lock |
| 3 | System | A sale already voided or with its void pending is answered by its state (E3), whatever its session is now; a replay with the same key gets the stored answer (E11), its session closed or not |
| 4 | Web | T-TILL stage 3: "Anular venta" is offered to a holder of `sale.void_till` without `sale.void` only on a sale the till covers (`coveredByTill`, `sale-rules.ts`), disabled with its reason for the issuer. A session closed while the confirmation is open answers `403`: the dialog says "No tiene permiso para esta acción.", and cancelling it reads the page again, without the button (TC-SAL-002-21) |

**A7: A collected sale** (at Steps 4 and 6) (BR-SAL-009, BR-SAL-012, BR-SAL-050; V344 T-REF stage 6, REF-C)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A credit sale with posted receipts, none withholding IVA, is voided like any other. Nothing is posted at the request (step 4); `voidWouldOwe` tells the web what will be owed (UC-SAL-002) |
| 2 | System | At step 6, after the entries reverse and the stock returns: for each posted receipt applied, an entry `AJ` debits the sale's receivable line and credits the payable for what it applies to this sale, with the movement it causes (BR-JRN-016). The entry is dated the later of the sale's reversal and the receipt's entry date (BR-JRN-018 when that month is closed), so the payable never precedes the money; the movement's day is the day of the void, so a refund is never dated before it. The receipts stay posted and applied, and other sales of the same receipt are untouched. The sale's balance is 0 and `refundOwed` is what was applied; the customer's balance loses the uncollected part only |
| 3 | System | What is computed is what is live at step 6: while the void is pending a receipt may be voided or its cheque returned (they are not moved), and no new receipt applies (UC-SAL-009 E6) |
| 4 | System | If the role `CUSTOMER_REFUNDS_PAYABLE` lost its account after the DTE was cancelled, the sale stays `ANULACION_PENDIENTE` (`RECORD_FAILED`) and the worker finishes it once the role names one. A refusal of the certifier posts nothing (E12) |
| 5 | System | Afterwards a receipt of the sale may be voided (UC-SAL-010, unless a refund is live, BR-SAL-052) or its cheque returned (UC-SAL-011): what was owed back falls by a transfer in the other direction. A return's void stays refused (UC-SAL-012 E8). A cash sale (`CONTADO`) voids as before |
| 6 | Web | The confirmation adds "Q {monto} cobrados quedarán por devolver al cliente." when `voidWouldOwe` is above 0 |

#### API Endpoint

`POST /api/v1/sales/{id}/void`: `sale.void`, or `sale.void_till` with `sale.read` for a sale the till covers (A6; checked in the endpoint and under the sale's lock, since it takes two codes); synchronous; the cancellation is attempted after the first commit within the request, A2 covers the rest. **`If-Match` required.** **`Idempotency-Key` required** (an action with an external, irreversible effect, `API_CONVENTIONS.md`, section 8). Body `{ "reason": "…", "goodsOutcome": "RECIBIDA", "goodsReference": "…" }`: `reason` 1 to 500 characters; `goodsOutcome` (`RECIBIDA`, `NO_SALIO`) and `goodsReference` (3 to 80 characters) only when the void puts units back (E23).

**Headers Required:** `Content-Type: application/json`, `If-Match`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "2"`

```json
{ "reason": "Se facturó al cliente equivocado; se emite de nuevo.", "goodsOutcome": "RECIBIDA", "goodsReference": "REC-0042" }
```

**Sample Response** `200`, `ETag: "4"`: the sale with `"status": "ANULADA"`, `"felStatus": "ANULADO"`, `balance` 0 (`refundOwed` what its receipts had applied, A7), `voidReason`, `goodsOutcome`, `goodsReference`, `voidReturnsGoods` `false`, `voidRequestedBy`, `voidedAt`, `voidedBy`, `fel.cancelledAt`, both entries `VOIDED`, and `reversal` `{ "number": "RV-2026-000011" }` and `costReversal` `{ "number": "RV-2026-000012" }`.

**Error codes:** `AST_LATER_RUN_SKIPPED` (409, slice 19c, an asset sale), `TRE_ENTRY_RECONCILED` (409, 10a), `JRN_VOID_BY_AUTHOR` (422), `SAL_STATUS_INVALID` (409), `SAL_FEL_PENDING` (409), `SAL_VOID_WINDOW_CLOSED` (422), `SAL_HAS_COLLECTIONS` (409, live with 7b-2; `reason` since T-REF stage 6), `SAL_HAS_NOTES` (409), `SAL_HAS_REFUNDS` (409), `SAL_SYSTEM_ACCOUNT_MISSING` (422, E22), `SAL_IN_STORE_CREDIT_BATCH` (409, E21), `SAL_FEL_CANCEL_REFUSED` (422), `SAL_CERTIFIER_NOT_CONFIGURED` (503), `JRN_PERIOD_CLOSED` (409), `INV_MOVEMENT_BEFORE_LAST` (409), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `SERVICE_UNAVAILABLE` (503), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

`INV_MOVEMENT_BEFORE_LAST` comes only from the reversal of step 6, when a product's last movement is dated after today: the sale then stays `ANULACION_PENDIENTE` for the worker and an ops alert. `saleReturn` is an inflow, so no stock check refuses it.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-004-01 | Void on screen | A credit sale the spec issues as the seller, certified; the finance manager | "Anular venta", a reason, confirm | The notice; the page reads "Anulada" with the reason and the reversals' numbers | The customer's balance is back; the product's stock is back; the seller sees no "Anular venta" | e2e |
| TC-SAL-004-02 | Void reverses everything (UC-INV-003) | A certified credit sale with two product lines of one product and a service line | Void it | `200` | Both entries `VOIDED` with `RV` reversals dated the sale date mirroring them; two `ANULACION_VENTA` dated today, the last exit returned first, each of its `VENTA`'s quantity and value, shown in the kardex with the VTA number; the stock and value at the branch as before the sale; `customer_balance` down by the total; `ANULADA`/`ANULADO` with `fel.cancelledAt`; the simulator counted one `cancel` | api |
| TC-SAL-004-03 | The local checks come before the certifier | Sales: one rejected; one with a void already asked (the certifier unreachable); one dated in a closed period (closed after it was certified); one past its window (the test clock moved to two months later) | Void each | `409 SAL_STATUS_INVALID` with `status` and `felStatus` twice; `409 JRN_PERIOD_CLOSED`; `422 SAL_VOID_WINDOW_CLOSED` with `until` | The simulator counted no `cancel` for any; nothing changed; no `RV` number taken | api |
| TC-SAL-004-04 | The certifier refuses (E12) | The simulated certifier set to refuse the cancellation with `"5.3"` | Void a certified sale | `422 SAL_FEL_CANCEL_REFUSED` with `felCode` `5.3` | The sale back to `CERTIFICADO` with `fel.cancelRefusalCode`; the entries `POSTED`; no stock movement; `audit_event` `sale.void_request` and `sale.void_refused` WARNING | api |
| TC-SAL-004-05 | Unreachable, then the worker completes it (A2) | The certifier unreachable at the void | Void a certified sale; set it to succeed; run the worker | `200` with `ANULACION_PENDIENTE`; after the run `ANULADA`/`ANULADO` | During the pending state, UC-PER-003 on the sale's period answers `409 PER_DOCUMENTS_PENDING`; the reversal on the sale's date in its open period; `sale.void` CRITICAL with actor type `system`; a second void during the pending state `409 SAL_STATUS_INVALID` | api |
| TC-SAL-004-06 | A pending sale: resolved by `find`, or refused (A3, E4) | Sale P1 `PENDIENTE` after a timeout-after-success; sale P2 `PENDIENTE` after an unreachable certifier, the certifier still holding nothing | Void P1 with the version read while pending; void P2 | `200` (P1 certified by `find`, then voided); `409 SAL_FEL_PENDING` for P2 | P1's `sale.certify` and `sale.void` events; P2 unchanged and still `PENDIENTE` with its outbox row | api |
| TC-SAL-004-07 | Body, versions, key, audit | A certified sale at version 2 | No reason; `"   "`; 501 characters; an extra field; `If-Match: "1"`; no `If-Match`; no key; the same key and body twice | `400` (`REQUIRED`, `REQUIRED`, `TOO_LONG`, `UNKNOWN_FIELD`); `412` with `current` 2; `428`; `400` naming `Idempotency-Key`; the stored answer replayed | One `cancel` and one set of reversals only; `sale.void_request` WARNING and `sale.void` CRITICAL with the number, the reason and the reversals' numbers; the ledger's `journal_entry.void` and `journal_entry.post`; UC-JRN-004 never voids the entries by itself | api |
| TC-SAL-004-08 | Tenant isolation and no permission | A sale of tenant A | `POST` as a user of B with `sale.void`; as the seller (`sale.create` only); as the accountant | `404 RESOURCE_NOT_FOUND`; `403 AUTH_FORBIDDEN` with `sale.void` twice | Nothing changes | api |
| TC-SAL-004-10 | The issuer cannot void it (E15, BR-APR-007) | A certified sale issued by a person holding `sale.create` and `sale.void`; a pending sale they issued (the certifier unreachable) | The issuer voids each; then the finance manager voids the certified one | `422 JRN_VOID_BY_AUTHOR` with `document` `SALE` twice; then `200` | The simulator counted no `find` and no `cancel` for the issuer's attempts; the sales unchanged (version, `fel_status`, no `CANCEL` outbox row, no `sale.void_request`); the finance manager's void completes | api |
| TC-SAL-004-11 | The database refuses the issuer's void request (BR-APR-007) | A certified sale | As the owner role: the request's `UPDATE` (`ANULACION_PENDIENTE` with reason, time, version + 1) with `void_requested_by` = `created_by`; the same with another user id | The first refused naming BR-APR-007; the second accepted (rolled back) | `sale_guard` | api |
| TC-SAL-004-09 | Two voids at once; a void and a stock movement at once | A certified sale; another with a product line, and a transfer of that product authorised at the same moment | Two voids of the first together; the void of the second and the transfer's authorisation together | One `200` (or `ANULACION_PENDIENTE`) and one `409 SAL_STATUS_INVALID` or `412`; the second pair both succeed in some order | One `cancel` only; no deadlock; the stock after both equals the stock before the sale less the transfer | api |
| TC-SAL-004-12 | A void mirrors the item's accounts and business lines (revision 12b) | A sale of an item whose class named its sales and cost accounts and BL1; then the class names none | Void it | `200`; each reversal mirrors its entry line by line, accounts and business lines included | The product stays fixed on 113010201 | api |
| TC-SAL-004-13 | A void returns the stock of a product no longer for sale (revision 12a-2, stage 2; BR-INV-017; in `integrations`) | A sale of a good, then the good turned off | Void the sale | `200` | The stock returns (`ANULACION_VENTA`) | api |
| TC-SAL-004-14 | A rejected asset sale is voided by the system and gives the asset back (slice 19c) | A certifier that rejects; an authorised asset | Issue the sale | `201`, the sale `ANULADA` / `RECHAZADO`; the asset `ACTIVO`, its movement `ANULADO` with the reason `Rechazo FEL …` | Both entries `VOIDED`; a new authorisation and sale go through | api |
| TC-SAL-004-15 | An asset sale whose month is closed is not voided (slice 19c, E7) | A certified asset sale in June; June closed | Void it | `409 JRN_PERIOD_CLOSED` | The asset `VENDIDO`, the movement `APLICADO`, the sale `EMITIDA` | api |
| TC-SAL-004-16 | An asset sale in the following month is not voided while that month's run skipped its asset (slice 19c E17; V344:R-76; in `assets`) | A certified asset sale in June; another asset depreciated in July's run | In July, void the sale | `409 AST_LATER_RUN_SKIPPED` naming July | The asset `VENDIDO` and the sale `EMITIDA` / `CERTIFICADO` after the refusal | api |
| TC-SAL-004-17 | The deadline (V344:R-76, R-76b; in `tax`, a unit test) | Sale dates on the first and the last day of a month, in December and around a leap February | `dteCancellationDeadline` of each, for a named customer and for the consumer final | The last day of the following month, a new year and 29 February included; for the consumer final, of the same month; `voidableUntil` of UC-SAL-002 the same (TC-SAL-004-26) | `SalesParametersTest` |
| TC-SAL-004-24 | A void in the following month (V344:R-76) | A credit sale of goods and a service on 20/10, certified | On 12/11, void it | `200` `ANULADO` | `voidableUntil` 30/11; both entries reversed on 20/10; `ANULACION_VENTA` dated 12/11 and the stock as before; no balance drift. October's close checks and its close: TC-SAL-005-07 | api |
| TC-SAL-004-25 | The sale's month closed (E7) | A sale on 20/10; October closed | On 12/11, void it | `409 JRN_PERIOD_CLOSED` for month 10 | No `cancel` asked, no `CANCEL` outbox row, the sale `CERTIFICADO`, its entries `POSTED` | api |
| TC-SAL-004-26 | The last day and the day after (E5) | Two sales to a named customer and two to the consumer final on 20/10 | Void one of the consumer final's on 31/10 at 23:00, the other on 01/11 at 00:00; one of the customer's on 30/11 at 23:00, the other on 01/12 | `200`; `422` `until` 31/10; `200`; `422` `until` 30/11 | `voidableUntil` 31/10 and 30/11; two `cancel` only; the refused sales `CERTIFICADO` | api |
| TC-SAL-004-27 | An asset sale voided in the following month (in `assets`) | A certified asset sale in June; no run of July | On 15/07, void it | `200` `ANULADO` | The asset `ACTIVO`, its movement `ANULADO`; the sale's and the disposal's entries reversed on June's date | api |
| TC-SAL-004-28 | A sale sent to RR.HH. is not voided until its batch is applied (E21) | Two associates' credit sales in an emitted batch | Void one; load a return without its associate, void it again; apply; void the sale the batch paid, then the one left in arrears | `409 SAL_IN_STORE_CREDIT_BATCH` twice; `200` `ANULADA` twice (what the batch paid is owed to the associate, A7) | `params.month` is the batch's; while refused no `cancel` asked, no `CANCEL` outbox row, no `sale.void_request`, the sale `CERTIFICADO` | api |
| TC-SAL-004-29 | The void and the emission do not both take a sale (E21) | Two companies; the associate's row held so the emission waits with its invoices locked; the periods held so a void waits with its sale locked | In each, the void and the emission one behind the other | The emission first: the void waits, then `409 SAL_IN_STORE_CREDIT_BATCH`. The void first: the emission waits, then sends the other associate alone | The sale is in the batch and `CERTIFICADO`, or `ANULADO` and in no line | api |
| TC-SAL-004-20 | The store supervisor voids a cash sale to the consumer final in an open session (A6) | A sale issued by a cashier with an open session of Q100.00 float | The supervisor voids; closes are then allowed; the same request with the same key after the session closed; a new request | `200` `ANULADO`; the stored `200`; `409 SAL_STATUS_INVALID` | `voidedBy` the supervisor; the entries `VOIDED`; the session's expected cash back to the float; `cashSession.status`; one `cancel` | api |
| TC-SAL-004-21 | The till's permission covers no other sale (E1, E2, E15) | Card, mixed, bank, credit and named-customer sales; a sale of a closed session and of one in review; the supervisor's own sale; another company's; `sale.void_till` without `sale.read` | The supervisor voids each | `403` `sale.void` each; `422 JRN_VOID_BY_AUTHOR`; `404`; `403` `sale.read` | Versions unchanged, no `cancel`, no `sale.void_request`; a holder of `sale.void` voids them as before | api |
| TC-SAL-004-22 | Pending certification or cancellation by the till's permission (A2, A3, A6) | A pending sale to a named customer; pending sales to the consumer final, unknown to and held by the certifier; a void with the certifier unreachable | The supervisor voids each; the session is closed while the cancellation is pending | `403` with no `find`; `409 SAL_FEL_PENDING`; `200`; `200` pending, `409 SAL_STATUS_INVALID`, the close `409 POS_SALES_PENDING_CERTIFICATION` | The worker completes the void with the session still open | api |
| TC-SAL-004-23 | The void and the session's close do not both happen (A6) | A covered sale in an open session, four times; then the session's row held by another transaction | The void and the close at once; the void while held | Exactly one succeeds: the other is refused (`403`, or `409` for the close); the held void waits, asking the certifier nothing, and completes once released | A closed session's sales stay `CERTIFICADO`; a voided sale's session stays open | api |
| TC-SAL-004-30 | A wholly and a partly collected sale (A7) | A sale of 1 000,00 collected in full, one collected 600,00, November open | Void each | `200`, `balance` 0, `refundOwed` 100000 and 60000 | The sale's reversal dated its date; one `AJ` transfer per sale dated the receipt's date, debit receivable, credit payable; the customer's balance loses the uncollected part; the aging and statement; no drift | api |
| TC-SAL-004-31 | Several receipts on several dates; one receipt over two sales (A7) | A sale with receipts of two dates; a receipt applied to two sales | Void each | `200` | A transfer per receipt, each of its application's amount and dated its entry's date; `event_date` the void's day; the other sale untouched | api |
| TC-SAL-004-32 | Refused: IVA withheld, abono, note, no payable account (E6, E20, E22) | One sale of each kind | Void each | `409 SAL_HAS_COLLECTIONS` `VAT_WITHHELD`, `ABONO`; `409 SAL_HAS_NOTES`; `422 SAL_SYSTEM_ACCOUNT_MISSING` | No `cancel` asked, no `CANCEL` outbox row, nothing changed | api |
| TC-SAL-004-33 | The certifier refuses; unreachable then the worker (A7, A2, E12) | A collected sale | Void with a refusing certifier; void with the certifier unreachable, void a receipt and return a cheque meanwhile, run the worker | `422`; `200` pending; `ANULADA` | Nothing posted while refused or pending; only the receipts live at the acceptance are moved | api |
| TC-SAL-004-34 | The role cleared while pending (A7) | A void pending with money applied | Clear the role, run the worker; name it, run again | `ANULACION_PENDIENTE` `RECORD_FAILED`; `ANULADA` | Nothing posted until it completes | api |
| TC-SAL-004-35 | The months (E7, A7) | A sale's month closed; a forced close while pending; only the receipt's month closed | Void each | `409 JRN_PERIOD_CLOSED`; `200`; `200` | The forced close posts reversal and transfers today; the receipt's closed month posts its transfer today, keeping `document_date` | api |
| TC-SAL-004-36 | An associate paid by payroll; a pre-invoice's sale billed again (A7, A5) | As said | Void each | `200` | The money is owed to the associate; the pre-invoice annulled and its period generated again | api |
| TC-SAL-004-37 | The database keeps the void and the money together (A7) | Collected sales | As the owner: a void with a transfer missing, doubled, of another amount or wrong date; an early `SET CONSTRAINTS`; a switched tenant; repeatable read; a receipt transfer on a live sale; on a voided sale that owes again, an abono, a credit note to its balance or a receipt that withholds IVA; a receipt on a voided cash sale | Each refused | `sale_note_applications_check`, `sale_receipts_hold`, `customer_refund_movement_check` | api |
| TC-SAL-004-38 | Races (A7) | Collected sales | A receipt and the void request at once; a cheque's return and the acceptance; two workers; a refund and the void | Each pair serialises | One state or the other; no deadlock; no drift | api |
| TC-SAL-004-39 | Random operations with voids (BR-SAL-050) | Several credit sales, a fixed seed | Hundreds of events: the void accepted, refused, pending, the worker, receipts on a voided sale that owes again | Each `2xx`, `409` or `422` | The invariants of TC-SAL-038-44 after each, voided sales included | api |
| TC-SAL-004-40 | What happened to the goods (E23) | Three credit sales of goods | Void without the outcome, without the receipt, with a wrong outcome, a short, long, two-line or numeric receipt, a stale version and no goods; then each outcome | `400` with each field; `200` `RECIBIDA` with the receipt, `NO_SALIO` without and with one | No `cancel` asked while refused; page, `sale.void_request` and `sale.void` carry them; both outcomes return the stock alike | api |
| TC-SAL-004-41 | No units to return, and the order of the refusals (E23) | A service sale; a voided goods sale; a sale its own issuer voids | Void with the fields; with a blank receipt; void the voided ones; the issuer and a holder of no permission without them | `400` `NOT_ALLOWED_VALUE`; `200`; `409 SAL_STATUS_INVALID`; `422 JRN_VOID_BY_AUTHOR`; `403` | `voidReturnsGoods` `false`, both `null` | api |
| TC-SAL-004-42 | The receipt at the till (E23, V344:N-103a) | Cash sales counted in a session, to the consumer final and a named customer; card, mixed, bank and credit sales | Void each with `RECIBIDA` and no receipt, the till's supervisor one of them | `200` for the cash sales; `400` `goodsReference` `REQUIRED` for the others | `NO_SALIO` with no receipt is taken on any | api |
| TC-SAL-004-43 | A refusal, a pending void, a pending sale (E23, E12, A2, A3) | A certifier that refuses, then unreachable; a sale pending certification | Void, void again with another outcome, run the worker; void the pending sale without and with the fields | Cleared after the refusal; kept by the worker; `400` with no `find`, then `200` | `voidReturnsGoods` `true` again after the refusal, `false` while pending | api |
| TC-SAL-004-44 | A void pending from before the goods were asked | Two voids pending with both fields empty | The worker completes one; the certifier refuses the other | `ANULADO` with both `null`; `CERTIFICADO` | `voidReturnsGoods` `true` again on the refused one | api |
| TC-SAL-004-45 | Another company (E2) | A goods sale of company A | B voids it with and without the fields | `404 RESOURCE_NOT_FOUND` | Nothing changes | api |
| TC-SAL-004-46 | The database keeps the goods of a void | Goods, service and cash sales | As the owner and as `bba_app`: a request without the outcome, one on a service sale, early `SET CONSTRAINTS`, a switched tenant, a bad value or receipt, the fields outside a request, a refusal that keeps them, a change once voided | Each refused or writing nothing | `sale_guard`, `sale_goods_outcome_ck`, `sale_goods_reference_ck`, `sale_goods_shape_ck` | api |
| TC-SAL-004-47 | A sale of goods voided with each outcome on screen (E23) | Two credit sales of goods | On the dialog: confirm with nothing answered, choose units with the customer, then received without and with a short receipt, then with one refused by the server field by field (a patched answer), then accepted; void the other as never left; read each page, and one as voiding | Each fault on its field; the confirm disabled while units are with the customer; both `ANULADA` | The stock as before both sales; the page shows the outcome and the receipt; `voidReturnsGoods` `false` | e2e |
