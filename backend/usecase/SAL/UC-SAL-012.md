### UC-SAL-012: Void a returned cheque's record

**Goal:** A finance manager undoes a cheque's return recorded by mistake (the bank's error, or the wrong receipt), so the receipt pays its sales again.

**Description:** Designed and built with increment 10a-2 (2026-11-27, BR-SAL-022). On a `DEVUELTO` receipt, a holder of `receipt.void` other than the return's author voids its live return with a reason: in one transaction it reverses the return's entry through `ledger.api.Postings.voidFor(RECEIPT_RETURN, returnId)`, dated like the entry, so a closed period refuses it (BR-JRN-005); the return becomes `ANULADA` and stays in the receipt's `returns`; the receipt is `CONTABILIZADO` again, so its applications count again: each sale's balance and the customer's stored balance fall back by them. It is refused while a sale the receipt applies to is no longer `EMITIDA` / `CERTIFICADO` (it was voided, or its void is pending, since the return: A4 of UC-SAL-011) or its open balance is below what the receipt applies to it (it was collected again since): the receipt's applications are checked as a new receipt's are (UC-SAL-009 E6, E7), under the sales' locks. Refused also while the return's entry is matched in a closed reconciliation month (BR-TRE-013). A return recorded from a statement line frees the line (BR-TRE-016); its match, if the statement is open, stays and names the voided entry, as a bank movement's void.

| Field | Value |
|---|---|
| Primary Actor | Finance manager |
| Trigger | "Anular devolución" on a returned receipt's page; writes the reason and confirms |

**Preconditions:** Permissions `receipt.read` and `receipt.void`. The caller did not record the return (BR-APR-007). The receipt `DEVUELTO`; each of its sales `EMITIDA` / `CERTIFICADO` with a balance not below its application; the period of the return's date open.

**Postconditions (Success):** The return `ANULADA` with `void_reason`, `voided_at`, `voided_by`; its entry `VOIDED` with a reversal `RV`; the receipt `CONTABILIZADO`, its `version` one higher; each sale's balance lower by its application; `customer_balance` lower by the amount; a claimed line released; an `audit_event` `receipt.return_void` (INFO) with the receipt's number, the reason and the reversal's number; the ledger's `journal_entry.void` and `journal_entry.post`.

**Rules:** BR-SAL-022, BR-SAL-037, BR-SAL-017, BR-CLI-005, BR-APR-007, BR-JRN-004, BR-JRN-005, BR-JRN-014, BR-TRE-013, BR-TRE-016, BR-APR-005, BR-SAL-050, BR-SAL-053

**Prototype:** none (UC-SAL-011).

**Lock order:** the receipt `FOR NO KEY UPDATE` → its live return `FOR NO KEY UPDATE` → its sales in id order `FOR NO KEY UPDATE` → the customer (`Customers.lock`) → `Postings.voidFor` (the period shared, the `RV` counter, the entry `FOR NO KEY UPDATE`, `EntryVoidHolds` read) → `StatementPostings.release` (the claim, never the line) → the updates ("Entities", "The returned cheques", "Lock order").

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | On a returned receipt's page, clicks "Anular devolución" (for `receipt.void`, disabled for the return's author with the reason). The dialog names the return, its entry and the sales it pays again with their balances after the void, and asks for the reason (required, up to 500). Confirms |
| 2 | Web | Sends `POST /api/v1/receipts/{id}/return/void` with `{ "reason": "…" }` and `If-Match: "<the receipt's version>"` |
| 3 | System | Validates the body (`reason` 1 to 500 after trimming) |
| 4 | System | In one transaction: locks the receipt `FOR NO KEY UPDATE`; checks it is `DEVUELTO` (E4), then its version (E5); locks its live return `FOR NO KEY UPDATE` and checks the caller did not record it (E6, `ledger.api.refuseVoidByAuthor`); locks its sales in id order and checks each is `EMITIDA` / `CERTIFICADO` (E8) with room, read under its lock, for its application (E7); locks the customer |
| 5 | System | Reverses the return's entry through `Postings.voidFor(RECEIPT_RETURN, returnId, reason)` (the period shared and open, E9; the next `RV` number; `EntryVoidHolds`, E10); releases the line's claim when it has one; sets the return `ANULADA` with the reason, who and when, and the receipt `CONTABILIZADO`, raising its version (the balance trigger lowers `customer_balance`; the sales' receipts hold checks the applications at commit); inserts the `audit_event` `receipt.return_void` |
| 6 | System | Answers `200` with the receipt and the new `ETag` |
| 7 | Web | Shows "Se anuló la devolución del cobro {REC}; el cobro vuelve a aplicarse a sus facturas." and the page |

**What is owed to the customer** (BR-SAL-050, BR-SAL-022 as revised, T-REF stage 4): the receipt counts again, and what is then above the sale's total less its credits is owed again, moved by an `AJ` transfer in the same transaction. A credit note made since the return therefore no longer refuses the void (E7); it is refused only when the money received, the IVA withheld and the abonos would exceed the total (or, for a receipt that withheld, when the credit notes, the IVA withheld and the abonos would), or when something would be owed and there is no payable account (`SAL_SYSTEM_ACCOUNT_MISSING`, 422, `params.role`). Each transfer writes the `audit_event` `customer_refund_payable.transfer` (WARNING) on the sale, with its number, the signed amount, the entry and the causing document.

#### Error Flows

Every refusal changes nothing and takes no number.

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `receipt.void` |

**E2: Not found** (at Step 4) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown id, another tenant's, or not a UUID: `404` |

**E3: No reason** (at Step 3) [api] `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A missing, `null` or blank `reason`: `REQUIRED`; over 500: `TOO_LONG`; any other field: `UNKNOWN_FIELD`. Answers `400` |

**E4: No live return** (at Step 4) `SAL_RECEIPT_STATUS_INVALID` (BR-SAL-022)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The receipt is `CONTABILIZADO` (no return, or its return already voided, also when two voids run at once) or `ANULADO`. Answers `409` with `params.status` |

**E5: Stale or missing version** (at Steps 3 and 4) `VERSION_CONFLICT`, [api] `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `If-Match` differs from the receipt's version while it is still `DEVUELTO`: `412` with `params.current`. No `If-Match`: `428` |

**E6: The return's author voids it** (at Step 4) `JRN_VOID_BY_AUTHOR` (BR-APR-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The caller recorded the return (`created_by`), the administrator included. Answers `422` with `params.document` `RECEIPT_RETURN`. The database refuses it too (the return's guard) |
| 2 | Web | "Anular devolución" disabled with "Usted registró esta devolución: debe anularla otra persona." |

**E7: No room for the receipt again** (at Step 4) `SAL_RECEIPT_ABOVE_BALANCE` (BR-SAL-017, BR-SAL-022, BR-SAL-050: a sale collected again, or credited so that the money, the IVA withheld and the abonos would exceed its total)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A sale's balance, read under its lock, is below the receipt's application to it (another receipt collected it after the return). Answers `422` with `params.line` (the application's, 1-based), `params.sale`, `params.balance` and `params.amount`. The database refuses it too (the sale's receipts hold at commit). The later receipt is voided first, or the return stays |

**E8: A sale no longer collectable** (at Step 4) `SAL_SALE_NOT_COLLECTABLE` (BR-SAL-011, BR-SAL-022)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A sale the receipt applies to was voided since the return, or before it, or its void is pending (UC-SAL-011 A4); a voided sale that owes again takes a new receipt, never its returned one back. Answers `409` with `params.line`, `params.sale`, `params.status` and `params.felStatus`. The return stays |

**E9: Period closed** (at Step 5) `JRN_PERIOD_CLOSED` (BR-JRN-004, BR-JRN-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The period of the return's date is closed. Answers `409` with `year` and `month` Since slice 13b the entry's closed month alone no longer refuses: the reversal is dated today in the current month (UC-JRN-004 A4, BR-JRN-019); `JRN_PERIOD_CLOSED` then names the current month, closed too. |

**E10: Matched in a closed bank reconciliation** (at Step 5) `TRE_ENTRY_RECONCILED` (BR-TRE-013)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The return's entry has a line in a live match of a `CERRADO` statement: `Postings.voidFor` asks treasury's `EntryVoidHolds` after locking the entry. Answers `409` with `params.year` and `params.month`, and `params.bankAccountId` and `params.statementId` only for `bank.read`. The database refuses it too. Since slice 13b (BR-TRE-013 as revised by conflict #14, the user 2026-12-08) only while the reversal would fall on or before that statement's month end: a void across the entry's closed month is dated today (BR-JRN-019), so a closed statement of a month before it keeps its match and the void goes through, the line's claim released (TC-JRN-004-38) |
| 2 | Web | Says the bank reconciliation of that month must be reopened first (UC-TRE-024) |

**E12: The sale's IVA withheld again since** (at Step 4, since slice 14f) `SAL_VAT_WITHHOLDING_TAKEN` (BR-SAL-035)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The returned receipt withheld a sale's IVA and another live receipt withholds it now (read under the sale's lock, after E8 and E7): `409` with `params.line`, `params.sale`, `params.receiptId` and `params.receipt`; nothing changes |
| 2 | Web | Names the receipt; that receipt's void comes first |

**E13: A fee note names the return** (at Step 4, since slice 15c) `SAL_CUSTOMER_NOTE_FEE_HELD` (BR-SAL-037)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A live customer note (the returned cheque's fee, `PENDIENTE` or `CONTABILIZADA`) names the return, read under the return's lock: `409` with `params.note` and `params.status`; nothing changes. The database refuses it too (`receipt_return_fee_hold_tg`). The choice is to refuse, not to withdraw the note's round: the person withdraws or voids the note first |
| 2 | Web | Names the note, with a link to it |

**E14: No payable account** (at Step 4) `SAL_SYSTEM_ACCOUNT_MISSING` (BR-SAL-050, BR-COA-007), T-REF stage 4

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The void would make something owed on a sale that has no movement yet, and the role `CUSTOMER_REFUNDS_PAYABLE` names no account, or the sale's receivable account. Answers `422` with `params.role`; nothing is saved |

**E11: Waited too long for a lock** (at Steps 4 and 5) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A receipt or a void of one of the sales, a writer of the customer, the `RV` counter or a close of the period held past the lock timeout: `503` with `Retry-After: 1`; nothing changes |

#### Alternative Flows

**A1: A return matched in an open statement** (at Step 5) (BR-TRE-013, BR-TRE-016)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The void goes on; the match stays and shows the item `VOIDED`, so that month does not close until the treasurer removes it (UC-TRE-023); the line is no longer claimed |

**A2: The cheque is returned again later** (after Step 7) (BR-SAL-022)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | A new return is recorded (UC-SAL-011); the receipt's `returns` keeps the voided one with its reversal |

**A3: The cheque was confirmed before it came back** (at Step 4; V344 T-REF part 5a, BR-SAL-053)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The receipt applies again **unconfirmed**: the void clears its `chequeConfirmation` in the same change, and the `audit_event` `receipt.return_void` keeps in `before` the date, who and when. Treasury confirms it again (UC-SAL-068) once the bank releases the funds. `receipt_guard` refuses a voided return that keeps a confirmation |
| 2 | Web | The dialog says the confirmation is removed and must be made again |

#### API Endpoint

`POST /api/v1/receipts/{id}/return/void`: synchronous. `@RequiresPermission("receipt.void")`. **`If-Match` required** (the receipt's version). `Idempotency-Key` not used: the version guards it (a repeat finds the receipt `CONTABILIZADO` and answers `409 SAL_RECEIPT_STATUS_INVALID`), as a receipt's void (UC-SAL-010). Body `{ "reason": "…" }` (1 to 500).

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "2"`

```json
{ "reason": "El banco reversó la devolución: el cheque 004512 sí tenía fondos (nota de crédito NC-90211)." }
```

**Sample Response** `200`, `ETag: "3"`: the receipt `CONTABILIZADO`, `return` `null`, and in `returns` the voided one `{ "status": "ANULADA", "voidReason": "…", "voidedBy": { … }, "entry": { "status": "VOIDED" }, "reversal": { "number": "RV-2026-000044" } }`; its `applications` with each sale's `balance` lowered again.

**Error codes:** `SAL_RECEIPT_STATUS_INVALID` (409), `JRN_VOID_BY_AUTHOR` (422), `SAL_RECEIPT_ABOVE_BALANCE` (422), `SAL_SALE_NOT_COLLECTABLE` (409), `JRN_PERIOD_CLOSED` (409), `TRE_ENTRY_RECONCILED` (409), `SAL_CUSTOMER_NOTE_FEE_HELD` (409), `SAL_SYSTEM_ACCOUNT_MISSING` (422), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `SERVICE_UNAVAILABLE` (503), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-012-01 | Void on screen | A cheque receipt the spec records and returns as the treasurer | The finance manager: "Anular devolución", a reason, confirm | The notice; the receipt "Contabilizado" again, the voided return listed with its reversal | The sale's balance back to what the receipt left; in `finally` the finance manager voids the receipt and the sale | e2e |
| TC-SAL-012-02 | The void undoes the return | A returned receipt of two sales (TC-SAL-011-02) | The finance manager voids the return | `200`, `ETag: "3"` | The return's entry `VOIDED` with an `RV` reversal on its date mirroring it; the receipt `CONTABILIZADO`, `return` `null`, `returns` one `ANULADA`; the receipt's own entry `POSTED` throughout; the sales' balances 0 and 250000 again; `customer_balance` 1400000 lower; one `audit_event` `receipt.return_void` INFO with the fields of the postconditions | api |
| TC-SAL-012-03 | The return's author cannot void it (E1, E6) | A return recorded by an administrator; the treasurer (no `receipt.void`) | The administrator voids it; the treasurer; then the finance manager | `422 JRN_VOID_BY_AUTHOR` with `document` `RECEIPT_RETURN`; `403 AUTH_FORBIDDEN` with `receipt.void`; `200` | Nothing changed by the refusals; as the owner role the guard refuses `voided_by` equal to `created_by` | api |
| TC-SAL-012-04 | A sale collected again since (E7) | A sale of 100 000 collected in full by a cheque receipt R, R returned, then a transfer receipt T of 100 000 on the sale | Void R's return; void T (UC-SAL-010); void R's return again | `422 SAL_RECEIPT_ABOVE_BALANCE` with `line` 1, `balance` 0, `amount` 100000; `200`; `200` | The sale's balance 0 at the end; no posted receipts above its total | api |
| TC-SAL-012-05 | A sale voided since (E8, UC-SAL-011 A4) | A returned receipt of a certified sale within its cancellation window; another whose sale's void is pending (the certifier unreachable) | The finance manager voids the first sale (UC-SAL-004: no `SAL_HAS_COLLECTIONS`); then the return's void; the second return's void | `200`; `409 SAL_SALE_NOT_COLLECTABLE` with `ANULADA` / `ANULADO`; `409` with `EMITIDA` / `ANULACION_PENDIENTE` | The returns stay `REGISTRADA` | api |
| TC-SAL-012-06 | The void frees the line (BR-TRE-016, A1) | A return recorded from a line of an open statement | Void it; remove the match (UC-TRE-023); a bank movement from the line (UC-TRE-012) | `200`; `200`; `201` | Before the removal the month does not close (`409 TRE_RECONCILIATION_MATCH_VOIDED`); the claim released at the void | api |
| TC-SAL-012-07 | Reconciled, period closed (E9, E10) | A return matched in a closed reconciliation; another dated in a month closed since | A void of each | `409 TRE_ENTRY_RECONCILED` with `year` and `month`; `409 JRN_PERIOD_CLOSED` | No number taken | api |
| TC-SAL-012-08 | States, two at once (E4) | A posted receipt never returned; a voided one; a returned one voided by two requests at once | A void of each | `409 SAL_RECEIPT_STATUS_INVALID` with `CONTABILIZADO`, then `ANULADO`; one `200` and one `409` or `412` | One reversal only; `customer_balance` lowered once | api |
| TC-SAL-012-09 | Body and versions (E3, E5) | A returned receipt at version 2 | No reason; 501 characters; an extra field; `If-Match: "1"`; no `If-Match` | `400` (`REQUIRED`, `TOO_LONG`, `UNKNOWN_FIELD`); `412` with `current` 2; `428` | Unchanged | api |
| TC-SAL-012-10 | Tenant isolation | A returned receipt of tenant A | A void as a finance manager of B | `404 RESOURCE_NOT_FOUND` | Nothing changes in either tenant | api |
| TC-SAL-012-11 | At once (the races) | A returned receipt R of a sale of 100 000; another returned receipt S of a certified sale within its window | R's return void and a new receipt of 100 000 on the sale at once; S's return void and S's sale's void (UC-SAL-004) at once | Exactly one of the void `200` and the receipt `201`, the other `422 SAL_RECEIPT_ABOVE_BALANCE`; the sale's void `200` in either order: after the return's void its receipt's money is owed to the customer, before it the return's void answers `409 SAL_SALE_NOT_COLLECTABLE` | No deadlock; no sale's posted receipts above its total; `customer_balance_drift()` empty | api |
| TC-SAL-012-13 | A newer withholding refuses the return's void (E12; slice 14f) | An agent's sale of 600 000; a cheque receipt applying 300 000 withholding 4000, returned; a cash receipt of 100 000 withholding 3000 | Void the return; void the cash receipt; void the return | `409 SAL_VAT_WITHHOLDING_TAKEN` with `receiptId` the cash receipt; `200`; `200` | The receipt `DEVUELTO` after the refusal, `CONTABILIZADO` at the end; no drift | api |
| TC-SAL-012-14 | A fee note names the return (E13; slice 15c) | A returned receipt whose return a pending fee note names; then the note posted; then voided | The return's void each time; as the owner role, its `UPDATE` to `ANULADA` | `409 SAL_CUSTOMER_NOTE_FEE_HELD` twice, then `200`; refused at commit with "a live customer note" | The return `REGISTRADA` until the note is voided | api |
| TC-SAL-012-12 | Returned again (A2) | A return voided | A second return (UC-SAL-011); `GET /receipts/{id}` | `200`; `200` | `returns` two, newest first, the first `ANULADA` with its reversal; one live return at a time (as the owner role a second live one is refused) | api |
| TC-SAL-012-21 | A return void after a note (BR-SAL-050) | A returned cheque's sale credited since | Void the return | `200`, the difference owed | The sale's first movement | api |
| TC-SAL-012-22 | No payable account | The same with the role empty | Void the return | `422 SAL_SYSTEM_ACCOUNT_MISSING` | Nothing saved | api |
| TC-SAL-012-23 | The withholding no longer fits (E7) | A withheld receipt returned, then credited | Void the return | `422 SAL_RECEIPT_ABOVE_BALANCE` | The return stays | api |
| TC-SAL-012-24 | A voided sale (E8) | A returned cheque's sale then voided; a voided sale refunded and its cheque returned | Void each return | `409 SAL_SALE_NOT_COLLECTABLE` | The returns stay; nothing moved for the returned cheque at the void | api |
| TC-SAL-012-15 | A voided return clears the confirmation (A3) | A confirmed cheque receipt, returned | Void the return; then confirm again | `200`; `chequeConfirmation` `null`; `200` | The receipt is listed by `awaitingConfirmation=true` between them; `receipt.return_void`'s `before` holds the date and who | api |
