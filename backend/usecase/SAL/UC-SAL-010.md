### UC-SAL-010: Void a receipt

**Goal:** A finance manager cancels a receipt recorded by mistake (the wrong customer, sale, amount or account), without erasing it. A cheque the bank returned is not voided: it is returned (UC-SAL-011, designed with increment 10a-2, backend and web built 2026-11-27).

**Description:** Voids a `CONTABILIZADO` receipt with a reason (BR-SAL-020). In one transaction: reverses its entry through `ledger.api.Postings.voidFor` (BR-JRN-014), dated like the entry, so a closed period refuses the void (BR-JRN-005); raises its sales' balances and the customer's balance back by its amounts (C-005). The receipt stays listed as `ANULADO` with its number (BR-NUM-002); a bank account keeps its movements. Later receipts of the same sales do not limit it, and neither does the customer's status. A sale whose receipts are all voided can be voided (UC-SAL-004).

| Field | Value |
|---|---|
| Primary Actor | Finance manager |
| Trigger | "Anular cobro" on a posted receipt's page, writes the reason and confirms |

**Preconditions:** Permissions `receipt.read` and `receipt.void`. The user did not record the receipt (BR-APR-007). The receipt is `CONTABILIZADO`. The period of its date is open.

**Postconditions (Success):** The receipt `ANULADO` with `void_reason`, `voided_at`, `voided_by`, its `version` one higher; its entry `VOIDED` with a reversal `RV` (UC-JRN-004's postconditions); each sale's balance higher by its application; `customer_balance` higher by the amount; an `audit_event` `receipt.void` (INFO) with the number, the reason and the reversal's number, and the ledger's `journal_entry.void` and `journal_entry.post`.

**Rules:** BR-SAL-020, BR-SAL-022, BR-CLI-005, BR-JRN-004, BR-JRN-005, BR-JRN-014, BR-NUM-002, BR-APR-005, BR-APR-007, BR-POS-005, BR-TRE-013, BR-SAL-048, BR-SAL-050, BR-SAL-053

**Prototype:** none: the prototype voids no receipt (the parity table "Registrar cobro").

**Lock order:** the receipt `FOR NO KEY UPDATE` → its sales in id order → the customer (`Customers.lock`) → (7d) the cash session of an `EFECTIVO` receipt `FOR SHARE` → `Postings.voidFor` ("Entities", "The receipts", "Lock order").

**7d** (built 2026-11-26, BR-POS-005; TC-POS-005-08): a cash receipt counted in an open session drops out of its expected cash once `ANULADO`; one counted in a closed session leaves the session's figures as frozen.

**Revision 14b stage 1** (2026-12-11, BR-TRE-018): the void releases the receipt's reference in the bank reference registry.

**Revision A2** (designed 2026-12-14, BR-SAL-048, BR-APR-007; V270 build, track T-AR): a receipt of a store-credit batch (UC-SAL-056) is voided here like any other, by a person other than its recorder, who is the person that applied the batch (E9, BR-APR-007). The batch stays `APLICADA`, its `store_credit_application` rows stay as history, and the void releases no reference (the batch holds the one claim). Its invoices' lines come back as arrears: the next preview (UC-SAL-050) and the ledger (UC-SAL-058) count only the applications of receipts that are `CONTABILIZADO` (A4). The test cases of this revision are UC-SAL-056's (TC-SAL-056-17, TC-SAL-056-18), so this use case keeps its built status.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Anular cobro"; the dialog names the receipt, its customer and its entry, says the entry will be reversed and the sales' balances restored, and that the receipt stays visible as annulled; asks for the reason (required, up to 500 characters). The user writes it and confirms |
| 2 | Web | Sends `POST /api/v1/receipts/{id}/void` with `{ "reason": "…" }` and `If-Match: "<version>"` |
| 3 | System | Validates the body (`reason` 1 to 500 after trimming) |
| 4 | System | In one transaction: locks the receipt `FOR NO KEY UPDATE` by its id; checks the user did not record it (E9), that it is `CONTABILIZADO`, then the version; locks its sales in id order and the customer (`Customers.lock`); reverses the entry through `Postings.voidFor(RECEIPT, id, reason)` (the period shared and open, the next `RV` number, the reversal on the entry's date, UC-JRN-004 step 5); sets the receipt `ANULADO` with the reason, who and when, raising its version (the balance trigger raises `customer_balance`); inserts the `audit_event` `receipt.void` |
| 5 | System | Answers `200` with the receipt and the new `ETag` |
| 6 | Web | Shows "Se anuló el cobro {REC}." and the page in its new state |

**What is owed to the customer** (BR-SAL-050, T-REF stage 4): when a sale the receipt applies to owes the customer (a credit note on what was already paid), the void first takes it from the payable and only the rest reopens the sale's balance: one `AJ` transfer per sale from the payable to its receivable, in the same transaction, dated as the reversal (today once that month is closed; never before the sale's latest movement or its entry, so the payable is never below 0 at any date). Each transfer writes the `audit_event` `customer_refund_payable.transfer` (WARNING) on the sale, with its number, the signed amount, the entry and the causing document.

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `receipt.void` |
| 2 | Web | A user without it sees no "Anular cobro" |

**E2: Not found** (at Step 4) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `404` for an unknown id, another tenant's, or not a UUID |

**E3: Already voided** (at Step 4) `SAL_RECEIPT_STATUS_INVALID` (BR-SAL-020)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The receipt is `ANULADO`, also when two voids run at once and the other got there first; or, since 10a-2 (built 2026-11-27, tested under UC-SAL-011, TC-SAL-011-08), `DEVUELTO`: its return is voided first (UC-SAL-012). Answers `409` with `params.status`; nothing changes |
| 2 | Web | Reloads the receipt |

**E4: Period closed** (at Step 4) `JRN_PERIOD_CLOSED` (BR-JRN-004, BR-JRN-005, BR-SAL-020)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The period of the receipt's date is closed. Answers `409` with `year` and `month`; nothing changes and no number is taken Since slice 13b the entry's closed month alone no longer refuses: the reversal is dated today in the current month (UC-JRN-004 A4, BR-JRN-019); `JRN_PERIOD_CLOSED` then names the current month, closed too. |
| 2 | Web | Says the period is closed |

**E5: No reason** (at Step 3) [api] `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A missing, `null` or blank `reason`: `REQUIRED`; over 500: `TOO_LONG`; any other field: `UNKNOWN_FIELD`. Answers `400` |
| 2 | Web | The dialog keeps the confirm button disabled until there is a reason |

**E6: Stale version** (at Step 4) `VERSION_CONFLICT`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The version does not match and the receipt is still `CONTABILIZADO`. Answers `412` with `params.current` |
| 2 | Web | Reloads the receipt |

**E7: Missing `If-Match`** (at Step 3) [api] `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `428` |

**E8: Waited too long for a lock** (at Step 4) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A close of the period, or another writer of a sale or the customer, holds it past the lock timeout: `503` with `Retry-After: 1`; nothing changes |

**E9: The recorder voids it** (at Step 4) `JRN_VOID_BY_AUTHOR` (BR-APR-007), the user's decision 2026-11-25

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The user recorded the receipt (`created_by`), administrator included. Answers `422` with `params.document` `RECEIPT`; nothing changes. The database refuses it too (`receipt_guard`: `voided_by` equal to `created_by`) |
| 2 | Web | For its recorder, the receipt's page shows "Anular cobro" disabled with "Usted registró este cobro: debe anularlo otra persona." (UC-SAL-008) |

**E10: Matched in a closed bank reconciliation** (at Step 4) `TRE_ENTRY_RECONCILED` (BR-TRE-013), built with increment 10a (2026-11-26)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A receipt into a bank account whose bank line is matched in a `CERRADO` bank reconciliation: `Postings.voidFor` asks treasury's `ledger.api.EntryVoidHolds` after locking the entry. Tested under UC-TRE-013 (TC-TRE-013-09). Answers `409` with `params.year` and `params.month`, and `params.bankAccountId` and `params.statementId` only for a holder of `bank.read` (the user's rule "bank detail only with bank.read", fix round of 10a); nothing changes and no number is taken. The database refuses it too (treasury's guard on `journal_entry`). A match in an `ABIERTO` reconciliation does not stop the void (the match then names a voided entry, UC-TRE-011 A2). Since slice 13b (BR-TRE-013 as revised by conflict #14, the user 2026-12-08) it refuses only while the reversal would fall on or before that statement's month end: a void across the entry's closed month is dated today (BR-JRN-019), so a closed statement of a month before it keeps its match and the void goes through, the reversal an unmatched book item of its own month (TC-TRE-013-18) |
| 2 | Web | Says the bank reconciliation of that month must be reopened first (UC-TRE-024, by a holder of `bank.approve`) |

#### Alternative Flows

**A1: The user cancels** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Chooses "Cancelar". Nothing is sent |

**A2: A sale collected again since** (at Step 4) (BR-SAL-020)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A later receipt of the same sale does not stop the void: the sale's balance rises by this receipt's amount and stays at most its total, since the posted receipts never exceeded it (BR-SAL-017) |

**A3: The customer was stopped since** (at Step 4) (BR-SAL-020, BR-CLI-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The customer was made `INACTIVO` or `BLOQUEADO` once its balance reached 0. The void goes on: the receipt was a mistake, so the customer owes again (a returned cheque is UC-SAL-011, A3 there). Its balance is above 0 while stopped; an `INACTIVO` customer is reactivated at once to sell to it again (UC-CLI-009), and it can be collected in any status (UC-SAL-009 A4) |
| 2 | Web | The dialog adds that the customer is stopped and will show a balance again |

**A4: A receipt of a store-credit batch** (at Step 4, since slice A2; BR-SAL-048, BR-APR-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Steps 3 and 4 run as for any receipt: the recorder (the batch's applier) is refused (E9), and the void reverses the receipt's entry and raises its sales' balances and the customer's balance as always. The reference is not released: the receipt claimed none (UC-SAL-009 A8) |
| 2 | System | The receipt is `ANULADO`; the batch stays `APLICADA` with its `received`, `reference` and applications as they were; the lines the receipt collected are due again as arrears, oldest first, in the next batch. Voiding every receipt of a batch does not reopen it: there is no undo (BR-SAL-048) |
| 3 | Web | The batch's page (UC-SAL-052) lists the receipt as `ANULADO`; the receipt's page says it belongs to the batch of its month |

**A6: A receipt of a voided sale** (at Step 4; V344 T-REF stage 6, BR-SAL-050)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A sale the receipt applies to was voided with it applied (UC-SAL-004 A7): the void is as for any receipt, and what is owed to the customer on the sale falls by it (a transfer back to the receivable). A live refund, pending or posted, holds it (`409 SAL_HAS_REFUNDS`, BR-SAL-052), so a receipt's void never leaves the voided sale owing again |

**A5: A confirmed cheque's receipt** (at Step 4; V344 T-REF part 5a, BR-SAL-053)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The void runs as always; the `ANULADO` receipt keeps its `chequeConfirmation` as history and its money counts nowhere. A live refund will refuse the void (V344:Q3c, part 5b) |

#### API Endpoint

`POST /api/v1/receipts/{id}/void`: synchronous. **`If-Match` required.** `Idempotency-Key` not used: the version guards it (a repeat finds the receipt `ANULADO` and answers `409 SAL_RECEIPT_STATUS_INVALID`), as the supplier payment's void (UC-PAY-010). Body `{ "reason": "…" }` (1 to 500 characters).

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "1"`

```json
{ "reason": "Se aplicó al cliente equivocado; se registra de nuevo." }
```

**Sample Response** `200`, `ETag: "2"`: the receipt with `"status": "ANULADO"`, `voidReason`, `voidedAt`, `voidedBy`, `entry.status` `VOIDED`, `reversal` `{ "number": "RV-2026-000014" }`, and its `applications` with each sale's `balance` raised back.

**Error codes:** `TRE_ENTRY_RECONCILED` (409, 10a), `SAL_RECEIPT_STATUS_INVALID` (409), `JRN_VOID_BY_AUTHOR` (422), `JRN_PERIOD_CLOSED` (409), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `SERVICE_UNAVAILABLE` (503), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-010-01 | Void on screen | A receipt the spec records as the treasurer of a credit sale the spec issues as the seller | The finance manager: "Anular cobro", a reason, confirm | The notice; the page reads "Anulado" with the reason and the reversal's number | The sale's balance is back to its total on its page and "Anular venta" enabled again; the treasurer sees no "Anular cobro"; in `finally` the sale is voided | e2e |
| TC-SAL-010-02 | Void reverses everything (UC-SAL-001) | A posted bank receipt of two sales (1 400 000) | Void it | `200`, `ETag: "2"` | The entry `VOIDED` with a reversal `RV` on its date whose lines mirror it; `ANULADO`, `voidReason`, `voidedBy`; UC-SAL-001: both sales back to their balances before, in `open=true` again; `customer_balance` 1400000 higher; the bank account keeps `hasMovements` | api |
| TC-SAL-010-03 | Closed period, already voided, two at once | A posted receipt in a closed period; a voided one; a posted one voided by two requests at once | `POST` each | `409 JRN_PERIOD_CLOSED` (no number taken); `409 SAL_RECEIPT_STATUS_INVALID` with `status` `ANULADO`; one `200` and one `409 SAL_RECEIPT_STATUS_INVALID` or `412` | One reversal only; `customer_balance` raised once | api |
| TC-SAL-010-04 | Body and versions | A posted receipt at version 1 | No reason; `"   "`; 501 characters; an extra field; `If-Match: "0"`; no header | `400` (`REQUIRED`, `REQUIRED`, `TOO_LONG`, `UNKNOWN_FIELD`); `412` with `current` 1; `428` | Receipt unchanged | api |
| TC-SAL-010-05 | Tenant isolation and no permission | A posted receipt of tenant A | `POST` as a user of B with `receipt.void`; as the treasurer and as the accountant (no `receipt.void`) | `404 RESOURCE_NOT_FOUND`; `403 AUTH_FORBIDDEN` with `receipt.void` twice | Nothing changes | api |
| TC-SAL-010-06 | A sale collected again since; a customer stopped since (A2, A3) | A sale of 100 000 with receipt R1 of 60 000 and R2 of 40 000; another customer with its one sale collected by R3, then deactivated | Void R1; void R3 | `200` twice | The first sale's balance 60 000 (R2 still applies); the stopped customer's `customer_balance` back to the sale's total while `INACTIVO`; reactivated (UC-CLI-009) it can be collected again | api |
| TC-SAL-010-07 | Audit event | A posted receipt | Void it | `200` | One `audit_event` `receipt.void` INFO with `number`, the reason and the reversal's number; `before` and `after` status; the ledger's `journal_entry.void` and `journal_entry.post` | api |
| TC-SAL-010-09 | The recorder cannot void it (E9, BR-APR-007) | A posted receipt recorded by a person holding `receipt.create` and `receipt.void` | The recorder voids it; then the finance manager | `422 JRN_VOID_BY_AUTHOR` with `document` `RECEIPT`; then `200` | After the refusal the receipt, its entry, the sales' balances and `customer_balance` unchanged, no `RV` number taken | api |
| TC-SAL-010-10 | The database refuses the recorder's void (BR-APR-007) | A posted receipt | As the owner role, the void's `UPDATE` (`ANULADO`, reason, time, version + 1) with `voided_by` = `created_by`; the same with another user id | The first refused naming BR-APR-007; the second gets past the guard (rolled back) | `receipt_guard` | api |
| TC-SAL-010-08 | The journal does not void it alone (UC-JRN-004) | A posted receipt | `POST /journal-entries/{its entry}/void` with `journal.void` | `409 JRN_ENTRY_BELONGS_TO_DOCUMENT` with `documentType` `RECEIPT` and `documentId` | The entry and the receipt unchanged | api |
| TC-SAL-010-12 | A void frees the withholding (BR-SAL-035; slice 14f) | An agent's receipt of 100 000 withholding 4000 | Void it; then a receipt of 300 000 withholding 3000 | `200`; `201` | `customer_balance` 100000 higher (the applications' sum); the reversal mirrors the three lines; no drift | api |
| TC-SAL-010-11 | At once: the last balance, a receipt's void and a new receipt, a receipt and the sale's void (security review, 2026-11-25) | Three rounds of: a sale of 100 000 collected 60 000; a sale of 80 000 collected in full by R1; a certified sale of 50 000 | Two receipts of 40 000 on the first at once (two people); R1's void and a new receipt of 80 000 at once; a receipt of the third and its void (UC-SAL-004) at once | One `201` and one `422 SAL_RECEIPT_ABOVE_BALANCE` with `balance` 0; the void `200` always and the new receipt `201` or `422 SAL_RECEIPT_ABOVE_BALANCE`; the void `200` always, and the receipt `201` (then owed to the customer) or `409 SAL_SALE_NOT_COLLECTABLE` | After each pair: no sale's posted receipts above its total, no posted receipt on a sale that is neither `EMITIDA`/`CERTIFICADO` nor voided with what it applied moved to what is owed, `customer_balance_drift()` empty | api |
| TC-SAL-010-13 | A void and what is owed (BR-SAL-050) | A note on a paid sale | Void the receipt | What is owed falls first, the rest reopens the balance | An `AJ` transfer and its `customer_refund_payable.transfer` audit event; none when nothing was owed | api |
| TC-SAL-010-14 | The month closed between | A note and a receipt of November | Void in December with November closed | The transfer is dated today | No entry in the closed month | api |
| TC-SAL-010-15 | A note booked late in a closed month (BR-SAL-050) | A November note authorised on 10 December with November closed, a receipt of 2 December | Void the receipt | The transfer takes the note's entry date, 10 December | The payable is never below 0 at any date | api |
| TC-SAL-010-16 | A confirmed cheque's receipt voided (A5) | A confirmed cheque receipt | Void it | `200`; `chequeConfirmation` kept | The receipt is not listed by `awaitingConfirmation=true`; the sale's money counts nothing of it | api |
| TC-SAL-010-30 | A live refund holds the receipt (BR-SAL-052) | A sale with something owed; a refund of it pending, then posted, then voided | Void the receipt each time | `409 SAL_HAS_REFUNDS` with `refunds`, twice; then `200` | The invariants of BR-SAL-050 hold | api |
| TC-SAL-010-32 | A receipt of a voided sale (A6) | A voided sale with two receipts; a refund of part pending, then posted, then voided | Void one receipt before the refund, the other with it pending, posted and voided | `200`; `409 SAL_HAS_REFUNDS` twice; `200` | What is owed follows each step; no drift | api |
