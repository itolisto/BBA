### UC-PAY-033: Record an advance's refund

**Goal:** Treasury records money a supplier gave back of an advance, so the advance's balance falls and the bank's books show the deposit.

**Description:** Designed and built with slice 14c-1 stage c (2026-12-11; BR-PAY-031, BR-PAY-045, BR-TRE-016, BR-TRE-018). The refund posts at once an `IN` entry: Dr the bank account's ledger account, Cr the account the advance lives on with the advance's branch. Its amount is at most the advance's open balance, the ISR to recover included (BR-PAY-046). It may be recorded from a bank statement line that credits the amount, and is then matched with it (BR-TRE-015). No approval (the 14-v231 list).

| Field | Value |
|---|---|
| Primary Actor | Treasurer (or the accountant) |
| Trigger | "Registrar reintegro" on a paid advance's page (stage d); a statement line's "Registrar desde la línea" (stage d) |

**Preconditions:** Permission `advance_refund.create`; from a line also `bank.read` and `bank.reconcile`. The advance is `PAGADO`.

**Postconditions (Success):** One refund `CONTABILIZADO` with its `RAN` number and its `IN` entry; the deposit reference claimed on the bank account; from a line, the line matched and claimed; one `audit_event` `advance_refund.record` (CRITICAL).

**Rules:** BR-PAY-031, BR-PAY-045, BR-PAY-046, BR-TRE-008, BR-TRE-015, BR-TRE-016, BR-TRE-018, BR-NUM-002, BR-JRN-013, BR-JRN-014, BR-JRN-018, BR-APR-005

**Prototype:** As UC-PAY-031.

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | On a paid advance's page, opens "Registrar reintegro": Cuenta bancaria (active, GTQ), Fecha (today), Monto (up to the balance), Referencia del depósito; clicks "Registrar" |
| 2 | Web | Sends `POST /api/v1/advance-refunds` with an `Idempotency-Key` |
| 3 | System | Validates the body: `advanceId`, `bankAccountId` UUIDs; `refundDate` `YYYY-MM-DD` when given; `amount` 1 to 1 000 000 000 000; `reference` 1 to 40 characters on one line; `statementLineId` a UUID when given; unknown fields refused. With a line, the session holds `bank.read`, then `bank.reconcile` (E7) |
| 4 | System | In one transaction: locks the advance `FOR NO KEY UPDATE` (the company's, E3); checks its kind `PROVEEDOR` or `IMPORTACION` (E4) and its status `PAGADO` (E5); reads the posted payment that paid it |
| 5 | System | Reads the bank account (the company's, active, GTQ, E3, E11) and holds it: `BankAccounts.markUsed` on its first movement, else `FOR SHARE` (BR-TRE-008) |
| 6 | System | The date: `refundDate`, else today; from the payment's date (and the advance's) to today (E9) |
| 7 | System | Reads the advance's open balance under its lock (`advance_balance`); the amount at most that (E6); reads the advance's account and branch `FOR SHARE`, the account an active posting account with no required dimension and the branch active (E4) |
| 8 | System | Claims the deposit reference on the bank account as `DEPOSITO` (`BankReferences.claim`, E10); takes the next `RAN` number of the date's year; posts the `IN` entry (`Postings.post`, reference the `RAN` number: line 1 Dr the bank's ledger account, line 2 Cr the advance's account with its branch; a closed month posts today, BR-JRN-018); inserts the refund; inserts the `audit_event` `advance_refund.record` (CRITICAL) |
| 9 | System | Answers `201` with the refund (UC-PAY-032), `Location` and `ETag: "1"` |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN` (BR-APR-005) (`advance_refund.create`).

**E2: Invalid body** `VALIDATION_FAILED`: each fault of step 3 at once, with its field and code.

**E3: A reference cannot be used** `VALIDATION_FAILED`: `REFERENCE_NOT_FOUND` on `advanceId`, `bankAccountId` or `statementLineId` (another company's too); `REFERENCE_INACTIVE` on `bankAccountId`; `NOT_ALLOWED_VALUE` on `bankAccountId` in another currency. No number is taken.

**E4: The advance cannot be refunded here** `PAY_ADVANCE_NOT_ALLOWED` (422) (BR-PAY-031, BR-JRN-013) with `params.reason`: `KIND` (an employee's advance, slice 14c-2's), `ACCOUNT` (the account it lives on is no longer an active posting account or requires a dimension, with `params.account`), `BRANCH_INACTIVE` (its branch is inactive, with `params.branch`); and `params.advance`.

**E5: Not paid** `PAY_ADVANCE_STATUS_INVALID` (409) with `params.status` and `params.advance` (BR-PAY-045): pending payment or cancelled.

**E6: Above the balance** `PAY_REFUND_ABOVE_BALANCE` (422) with `params.available` (cents) (BR-PAY-031); the database refuses the advance below 0 too (`advance_agrees`).

**E7: A statement line without the reconciliation's permissions** `AUTH_FORBIDDEN` with `params.permission` (`bank.read`, then `bank.reconcile`), before any lock.

**E8: The line does not fit** (A1) `TRE_LINE_AMOUNT_MISMATCH` (422) with `params.lineAmount`, `params.amount`, `params.kind` `ADVANCE_REFUND`; `TRE_LINE_STATUS_INVALID` (409) with `params.reason` `OTHER_ACCOUNT` (a line of another bank account) or the line's state (`MATCHED`, `POSTED` with the claim's document, ...); the statement's refusals (`TRE_STATEMENT_STATUS_INVALID`, `TRE_STATEMENT_PREVIOUS_OPEN`) (BR-TRE-015, BR-TRE-016).

**E9: The date out of range** `VALIDATION_FAILED` with `OUT_OF_RANGE` on `refundDate` (`params.min`, `params.max`): before the payment that paid the advance, after today, or out of the line's window (A1).

**E10: The deposit reference is taken** `TRE_REFERENCE_DUPLICATE` (409) with `params.documentType` and `params.documentId` (BR-TRE-018): another live document holds it on the bank account.

**E11: The bank account changed meanwhile** `PAY_BANK_ACCOUNT_INACTIVE` (422): deactivated or moved to another ledger account between the read and the hold.

**E12: The period refuses the date** `JRN_PERIOD_MISSING`, `JRN_PERIOD_FUTURE`; from a line, `JRN_PERIOD_CLOSED` (a refund matched with a line keeps the line's month, BR-TRE-015).

**E13: Missing, replayed or reused key** [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`.

#### Alternative Flows

**A1: From a bank statement line** (`statementLineId`): the line, read first to tell another account's (E8), is held by treasury (`StatementPostings.lockLine`), credits exactly the amount (E8), and gives the date: absent, the first day of its window not before the payment; given, within its window (E9). The period is checked open (`Postings.checkPeriod`). After the entry posts, the line is matched with line 1 of the entry and claimed for the refund (`StatementPostings.claimAndMatch`, BR-TRE-016).

**A2: The ISR to recover refunded** (BR-PAY-046): the balance includes the ISR an invoice withheld at the application; a refund may return it, and that invoice's void then waits for the refund's (UC-PAY-004 E18).

**A3: A replay** of the same key and body answers the stored `201`.

#### API Endpoint

`POST /api/v1/advance-refunds` (`createAdvanceRefund`): synchronous, `Idempotency-Key` required.

**Sample Request:**

```json
{ "advanceId": "…", "bankAccountId": "…", "refundDate": "2026-12-11", "amount": 200000, "reference": "DEP-77",
  "statementLineId": null }
```

**Sample Response** `201`: as UC-PAY-032.

**Error codes:** `VALIDATION_FAILED` (400), `AUTH_FORBIDDEN` (403), `PAY_ADVANCE_STATUS_INVALID` (409), `TRE_LINE_STATUS_INVALID` (409), `TRE_REFERENCE_DUPLICATE` (409), `TRE_STATEMENT_STATUS_INVALID` (409), `TRE_STATEMENT_PREVIOUS_OPEN` (409), `PAY_ADVANCE_NOT_ALLOWED` (422), `PAY_REFUND_ABOVE_BALANCE` (422), `PAY_BANK_ACCOUNT_INACTIVE` (422), `TRE_LINE_AMOUNT_MISMATCH` (422), `JRN_PERIOD_CLOSED`, `JRN_PERIOD_MISSING`, `JRN_PERIOD_FUTURE` (409), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-033-01 | A refund posts and lowers the balance | An advance of 500 000 paid | 200 000 with `DEP-77`; then the remaining 300 000; then 1 | `201`; `201`; `422 PAY_REFUND_ABOVE_BALANCE` with `available` 0 | `RAN` of the year, `CONTABILIZADO`, today, the payment and supplier; the entry `IN`, Dr the bank's account with no dimension, Cr 112040105 with the branch; UC-PAY-028's `refunded` and `refunds`; the reference claimed as `DEPOSITO`; the audit event CRITICAL; no drift | api |
| TC-PAY-033-02 | Refusals | An advance of 100 000 paid; one pending; another company's | An empty body; above the balance; the pending one; unknown advance and bank account; the inactive bank; yesterday and tomorrow; a reference taken (any case); a reader; a line without `bank.read`; the other company's advance; the branch inactive; the account inactive | `400` with the fields; `422 PAY_REFUND_ABOVE_BALANCE` (`available`); `409 PAY_ADVANCE_STATUS_INVALID`; `400` per field; `409 TRE_REFERENCE_DUPLICATE`; `403`; `403` naming `bank.read`; `400`; `422 PAY_ADVANCE_NOT_ALLOWED` `BRANCH_INACTIVE` and `ACCOUNT` | One refund only until the last | api |
| TC-PAY-033-03 | The ISR to recover refunded holds its invoice's void | A supplier withholding ISR; an advance of 10 000; an invoice that applies it and leaves 50 000 to recover | Refund 50 000; void the invoice; void the refund; void the invoice | `201`; `409 PAY_ADVANCE_IN_USE` naming the refund; `200`; `200` | The balance 0, then 10 000; no drift | api |
| TC-PAY-033-04 | From a statement line, matched; book items | A statement of the month with a line of 120 000 | A mismatching amount; the other bank account; the line; the line again; the book items; the void by the recorder, by another | `422 TRE_LINE_AMOUNT_MISMATCH`; `409 TRE_LINE_STATUS_INVALID` (`OTHER_ACCOUNT`); `201`; `409`; `200`; `422 JRN_VOID_BY_AUTHOR`; `200` | The line `CONCILIADA` and claimed `ACTIVA`; the item's reference and supplier, no chain for it nor for the payment; the claim `LIBERADA` after the void, the match kept | api |
| TC-PAY-033-06 | A refund dated in a closed month | An advance and its payment of last month; last month's statement with a line of 30 000; last month closed | By hand, dated last month; from the line | `201`; `409 JRN_PERIOD_CLOSED` | The entry dated today with its document date kept (BR-JRN-018); the balance 80 000 | api |
| TC-PAY-033-07 | A payment and its advance's refund are not one chain (UC-TRE-011 A5; security review of stage c) | An advance of 100 000 refunded whole by hand; a statement of the month | Match the payment's bank line and the refund's line 1 as book items alone, as a treasurer without `bank.approve`; then as one with it | `403 AUTH_FORBIDDEN` (`bank.approve`); `201` | No match, then one of two live items | api |
| TC-PAY-033-05 | The database keeps the refund | A refund of 40 000 | As the owner role: change its amount; void it with another column; void it as its recorder; void it for another person than its updater; void it as its recorder with the guard off (`advance_refund_void_ck`); delete it; truncate it; date it before the advance; its amount alone; its bank ledger account; a claim without a line; delete and insert it again naming another advance's payment, an inactive unmarked bank account, a line it is not matched with, at version 2; another payment named while the advance is checked first; its amount above the balance; void its entry alone; move its entry to another document; its entry of type `EG` (`journal_entry_document_ck`); its reference a cheque (`bank_reference_document_kind_ck`); a refund from a line with its claim released alone | Each refused with its own text | The refund still `CONTABILIZADO`; the balance unchanged | api |
| TC-PAY-033-08 | A refund by hand on screen (slice 14c-1 stage d) | An advance of 150 000 paid | The treasurer's "Registrar reintegro": the bank, 40 000, a reference | The refund posts | The dialog proposes the balance; the toast names the RAN number; refunded 400.00, balance 1,100.00; "Reintegros" finds it by its reference; its page "Contabilizado" without "Anular reintegro" for its recorder | e2e |
| TC-PAY-033-09 | From a statement line on screen (A1; slice 14c-1 stage d) | An advance of 150 000 paid; a line of 60 000 on BAC's statement of the month | The treasurer's "Registrar reintegro de anticipo" on the line; the advance; "Registrar reintegro" | The refund posts, matched with the line | The dialog says Q 600.00 of a balance of Q 1,500.00 and proposes the line's reference; the toast names the refund and its IN entry; the line is under "Conciliadas"; the balance 90 000 | e2e |

---
