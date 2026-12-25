### UC-SAL-011: Record a returned cheque

**Goal:** The treasurer records that the bank returned a customer's cheque unpaid, so the sales it paid are owed again, while the receipt and its entry stay in the books as they happened.

**Description:** Designed and built with increment 10a-2 (2026-11-27, the user's approved list; BR-SAL-022). On a `CONTABILIZADO` receipt of form `CHEQUE`, a holder of `receipt.return` records the return with a reason. In one transaction it posts the return's entry `EG` through `ledger.api.Postings` (origin `SALES`, document `RECEIPT_RETURN`, purpose `MAIN`), the receipt's entry mirrored: line 1 the credit of the receipt's amount on the account the receipt debited (its bank account's ledger account), with no dimension; then one debit per application, in line order, on the account and with the dimension values of the receipt's credit line for it (each sale's own receivables account as issued and its dimensions; exempt from the active and the required-dimension checks as copies, BR-JRN-016 as widened). The receipt becomes `DEVUELTO`, keeps its number and its entry (which is not voided, so a receipt matched in a closed reconciliation month is returned too), and its applications stop counting: each sale's open balance rises back with its original due date, and the customer's stored balance rises by the amount (C-005, BR-CLI-005). The return is dated the return day, today in Guatemala; recorded from the bank's debit line of the statement (A1) it is matched with that line at once and dated in the line's window (BR-TRE-015: never after today, as revised 2026-11-27). A returned receipt is not voided (UC-SAL-010 E3) until its return is voided (UC-SAL-012).

**Why a table of its own and a document type of its own** (Claude's choice for the user): `Postings.voidFor` voids every live entry of a document (BR-JRN-014), so a return posted as a second entry of the receipt would be reversed by the receipt's void, and a return voided (the bank's error) could not be told from a return recorded again later. A `receipt_return` row per return, with its own entry, keeps that history and lets UC-SAL-012 reverse the return alone. **Why `EG`:** the money leaves the bank (BR-NUM-001; the receipt was `IN`). No new series: the return is known by its entry's number and its receipt's.

**Not part of it** (the user's approved list): the customer is not stopped by a return (the receipt's page links to "Bloquear cliente", UC-CLI-008, `customer.block`, for who holds it); charging the customer a fee for the returned cheque waits for the accountant's question a-36 and the notes of increment 7c (a debit note); the bank's own fee on the return is a bank movement, recorded from its statement line (UC-TRE-012); a cheque presented again is a new receipt (UC-SAL-009).

| Field | Value |
|---|---|
| Primary Actor | Returns recorder |
| Trigger | "Registrar cheque devuelto" on a cheque receipt's page; or "Registrar cheque devuelto" on the bank's debit line of a statement (A1) |

**Preconditions:** Permissions `receipt.read` and `receipt.return` (with `bank.read` and `bank.reconcile` to record from a statement line). The receipt `CONTABILIZADO`, of form `CHEQUE`. An open period for the date.

**Postconditions (Success):**

- A return `REGISTRADA` of the receipt with its date, reason, credit account and, from a line, the line it was recorded from; the receipt `DEVUELTO`, its `version` one higher.
- Its entry `POSTED`: type `EG`, origin `SALES`, document `RECEIPT_RETURN`, purpose `MAIN`, the next `EG` number of the date's year, `reference` the REC number; the receipt's own entry still `POSTED`.
- Each sale's balance higher by its application; `customer_balance` higher by the amount.
- From a line: a match `ACTIVA` of the line with the return's line 1, the line `CONCILIADA` and claimed by the return (BR-TRE-016), and `bank_match.create`.
- An `audit_event` `receipt.return` (INFO) with the receipt's number, the customer's code, the cheque number, the amount, the date, the reason, the entry's number and the sales' numbers with their amounts; the ledger's `journal_entry.post`.

**Rules:** BR-SAL-022, BR-SAL-017, BR-SAL-018, BR-SAL-020, BR-SAL-021, BR-CLI-005, BR-JRN-016, BR-TRE-011, BR-TRE-015, BR-TRE-016, BR-JRN-001, BR-JRN-004, BR-JRN-011, BR-JRN-013, BR-JRN-014, BR-PER-004, BR-NUM-001, BR-APR-005, BR-SAL-050, BR-SAL-053

**Prototype:** none: receipts take only Efectivo or Transferencia and nothing returns a cheque (`formCobro` L1916-1918, `registrarCobro` L1049; prototype-scout 2026-11-27). Built with 10a-2, not in the prototype: the parity table "Registrar cobro".

**Period and holds:** the return's date (today, or the line's window) must be in an open period, checked by `Postings.post` (E9); the receipt's own period may be closed (its entry is not touched). It adds no `ledger.api.PeriodHolds`: it posts at once and nothing waits; its void reverses on the entry's date, so a period closed since refuses it (UC-SAL-012 E9).

**Lock order:** the receipt `FOR NO KEY UPDATE` → its sales in id order `FOR NO KEY UPDATE` → the customer (`Customers.lock`) → the receipt's bank account `FOR SHARE` → from a line, `treasury.api.StatementPostings.lockLine` (the statement's previous `FOR SHARE`, the statement `FOR NO KEY UPDATE`, the line `FOR UPDATE`) → `Postings.post` (the accounts and dimensions shared, the period shared, the `EG` counter) → `claimAndMatch` → the insert and the update ("Entities", "The returned cheques", "Lock order").

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | On a receipt's page (`CONTABILIZADO`, `CHEQUE`), clicks "Registrar cheque devuelto" (for `receipt.return`). The dialog names the receipt, the customer, the cheque number, the amount and, for `bank.read`, the bank account; lists the sales it reopens with their balance after the return and their due dates; says the return posts today, that the customer will owe it again, and links to "Bloquear cliente" for who holds `customer.block`; asks for the reason (required, up to 500). Confirms |
| 2 | Web | Sends `POST /api/v1/receipts/{id}/return` with `{ "reason": "…" }`, `If-Match: "<the receipt's version>"` and an `Idempotency-Key` |
| 3 | System | Validates the body (E3); with `statementLineId` checks the session holds `bank.read` and `bank.reconcile` (E7) |
| 4 | System | In one transaction: locks the receipt `FOR NO KEY UPDATE` by its id; checks it is of form `CHEQUE` (E4) and `CONTABILIZADO` (E5), then its version (E6); locks its sales in id order and the customer (`Customers.lock`); reads its bank account `FOR SHARE` |
| 5 | System | Reads the receipt's entry lines (`Postings.lines(entryId)`): line 1 the debit on the bank's ledger account, lines 2 to n + 1 the credits of its applications |
| 6 | System | Posts the entry through `Postings.post` with UC-JRN-001's checks, but the active and the required-dimension checks of the copied debit lines (BR-JRN-016) (E9): dated today in Guatemala (not before the receipt date); `reference` the REC number; `concept` "Cheque devuelto {REC} · {razón social} · cheque {número}", cut at 200; line 1 the credit of the amount on the receipt's `debit_account_id`, with no dimension (description "Cheque {número} devuelto"); lines 2 to n + 1 the debits of the applications in line order, each on the account and with the four dimension values of the receipt's credit line n + 1 (description "Cheque devuelto, factura {VTA}") |
| 7 | System | Inserts the return `REGISTRADA` with its entry and accounts; sets the receipt `DEVUELTO`, raising its version (the balance trigger raises `customer_balance`); inserts the `audit_event` `receipt.return`; stores the answer for the key. Commits |
| 8 | System | Answers `200` with the receipt (UC-SAL-008's shape, its `return` set) and the new `ETag` |
| 9 | Web | Shows "Se registró el cheque devuelto del cobro {REC} con la partida {EG}; las facturas quedaron pendientes de cobro." and the page in its new state |

**What is owed to the customer** (BR-SAL-050, V344:Q3g, T-REF stage 4): a return is never refused for it. When a sale the receipt applies to owes the customer, the return takes from the payable first (an `AJ` transfer per sale, in the same transaction, dated the return's date as its `EG`, today once that month is closed) and only the rest reopens the balance. A transfer that lowers the payable is never dated before the sale's latest movement (its note's date when the cheque came back before it), so the payable is never below 0 at any date and between the two dates the sale owes its whole total. Each transfer writes the `audit_event` `customer_refund_payable.transfer` (WARNING) on the sale, with its number, the signed amount, the entry and the causing document.

#### Error Flows

Every refusal changes nothing and takes no number.

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `receipt.return` |
| 2 | Web | A user without it sees no "Registrar cheque devuelto" |

**E2: Not found** (at Step 4) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown id, another tenant's, or not a UUID: `404` |

**E3: Invalid body** (at Step 3) [api] `VALIDATION_FAILED` (BR-SAL-022)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `REQUIRED` on a missing, `null` or blank `reason`; `TOO_LONG` over 500; `INVALID_FORMAT` on `statementLineId` or `date`; `NOT_ALLOWED_VALUE` on `date` without `statementLineId` (a return is dated today); `UNKNOWN_FIELD` on `amount`, `status` or an unknown field. Answers `400` |

**E4: Not a cheque** (at Step 4) `SAL_RETURN_NOT_CHEQUE` (BR-SAL-018, BR-SAL-022)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The receipt's form is `EFECTIVO`, `TRANSFERENCIA` or `DEPOSITO`. Answers `422` with `params.form`; a mistaken receipt of another form is voided (UC-SAL-010) |
| 2 | Web | The page offers "Registrar cheque devuelto" only on a cheque receipt |

**E5: Not posted** (at Step 4) `SAL_RECEIPT_STATUS_INVALID` (BR-SAL-020, BR-SAL-022)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The receipt is `ANULADO`, or `DEVUELTO` already (also when two returns, or a return and a void, run at once and the other got there first). Answers `409` with `params.status` |
| 2 | Web | Reloads the receipt |

**E6: Stale or missing version** (at Steps 3 and 4) `VERSION_CONFLICT`, [api] `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `If-Match` differs from the receipt's version while it is still `CONTABILIZADO`: `412` with `params.current`. No `If-Match`: `428` |

**E7: A statement line without its permissions** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `statementLineId` from a session without `bank.read`, then without `bank.reconcile`: `403` with that `params.permission` (as UC-TRE-012 E1). The finance manager (`FIN_GER`, no `bank.reconcile`) records the return without the line; the treasurer matches it in the reconciliation (UC-TRE-011) |

**E8: The statement line cannot be used** (at Step 3 of A1) `TRE_STATEMENT_STATUS_INVALID`, `TRE_STATEMENT_PREVIOUS_OPEN`, `TRE_LINE_STATUS_INVALID`, `TRE_LINE_AMOUNT_MISMATCH`, `VALIDATION_FAILED` (BR-TRE-011, BR-TRE-015, BR-TRE-016)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `statementLineId` names no line of the company: `400` with `REFERENCE_NOT_FOUND` on it. The statement takes no match (UC-TRE-011 E3). The line is matched, discarded, the opening line, of a later statement, not of the receipt's bank account (`OTHER_ACCOUNT`), or a live document was recorded from it (`POSTED` with `documentType` and `documentId`, BR-TRE-016): `409 TRE_LINE_STATUS_INVALID`. Its amount is not the receipt's amount below zero: `422 TRE_LINE_AMOUNT_MISMATCH` with `lineAmount`, `amount` and `kind` `RECEIPT_RETURN`. `date` before the later of the line's date, the statement's month's first day and the receipt date, or after the month's end or today, whichever is earlier (BR-TRE-015 as revised 2026-11-27: treasury's window ends at today on every path, the business date of the application's clock; the database checks the month only): `400` with `OUT_OF_RANGE` on `date` with `params.min` and `params.max`. A line dated after today has an empty window, its default date refused too. Nothing is recorded |

**E9: The posting is refused** (at Step 6) `JRN_PERIOD_MISSING`, `JRN_PERIOD_CLOSED`, `JRN_ACCOUNT_INACTIVE`, `JRN_LINE_DIMENSION_REQUIRED` (BR-PER-004, BR-JRN-004, BR-JRN-011, BR-JRN-013, BR-JRN-016)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The ledger's answer, unchanged: no period or a closed one for the date (`409`); the bank's ledger account inactive (`422`), or requiring a dimension (`422`, `line` 1, which carries none). A receivables account or a dimension value of a copied debit line deactivated since, or a dimension the receivables account requires now that the receipt's line did not carry, is not refused (BR-JRN-016, Draft) Since slice 13b: recorded from a bank statement line, the document stays in its month and a closed month refuses it (UC-JRN-001 A-late step 3); otherwise its entry posts today in the current month, the document keeping its date (BR-JRN-018). |

**E10: Missing, replayed or reused key** (at Step 2) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No `Idempotency-Key`, or one that is not a UUID: `400` naming the header. The same key and body answer the stored `200` again, with no second return, entry or number; another body `422 IDEMPOTENCY_KEY_REUSED`; while the first runs `409 IDEMPOTENCY_IN_PROGRESS` |

**E11: Waited too long for a lock** (at Steps 4 to 7) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A void or another return of the receipt, a receipt or a void of one of its sales, a writer of the customer, the statement or the line, the `EG` counter or a close of the period held past the lock timeout: nothing is saved, `503` with `Retry-After: 1` |

#### Alternative Flows

**A1: Recorded from the bank's debit line, matched at once** (at Steps 1 to 7) (BR-TRE-011, BR-TRE-015, BR-TRE-016)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | On the receipt's bank account's statement (UC-TRE-019), a pending line below zero ("CHEQUE DEVUELTO …"), "Registrar cheque devuelto" (for `receipt.return`, `bank.read` and `bank.reconcile`); picks the receipt among the account's live cheque receipts of that amount; the date the window's first day (the later of the line's date, the month's first day and the receipt date), changeable up to the month end or today, whichever is earlier (db-reviewer 2026-11-27; BR-TRE-015 as revised the same day); the reason |
| 2 | Web | Sends the body with `statementLineId` and `date` |
| 3 | System | After the customer, in treasury's order (`StatementPostings.lockLine`): the statement's previous `FOR SHARE`, the statement `FOR NO KEY UPDATE`, the line `FOR UPDATE` (E8); after the posting, `claimAndMatch` matches the line with the return's line 1 (one to one), claims the line for the return (BR-TRE-016), sets it `CONCILIADA`, raises the statement's version and writes `bank_match.create` |

**A2: The receipt is already reconciled** (at Step 6) (BR-TRE-013)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The receipt's entry matched with the bank's credit of the cheque in a closed reconciliation month is not refused: the return is a separate book item dated today, and the receipt's entry is not voided. In the month the return is dated in, the bank's debit line and the return's item are matched (A1, or UC-TRE-011); until then the return is an outstanding item of that month ("Cheques y pagos en circulación" in the report, UC-TRE-014) |

**A3: The customer was stopped since** (at Step 7) (BR-CLI-009, BR-SAL-022)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The customer was made `INACTIVO` or `BLOQUEADO` once its balance reached 0: the return goes on, and it owes again while stopped, as after a receipt's void (UC-SAL-010 A3) |
| 2 | Web | The dialog says the customer is stopped and will show a balance again |

**A4: A sale it reopened can be voided** (after Step 7) (BR-SAL-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A sale the return reopened can be voided within its cancellation window, as any collected sale (UC-SAL-004; since T-REF stage 6 money receipts do not stop it); the return's void is then refused for that sale (UC-SAL-012 E8). A cheque of a sale already voided is returned like any other: what is owed to the customer on it falls, and the sale owes again for what was already refunded (BR-SAL-050, UC-SAL-009 A9) |

**A5: The bank's fee and a cheque presented again** (after Step 9)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | The bank's charge for the returned cheque is recorded from its own statement line as a bank debit note (UC-TRE-012); the customer's new cheque or transfer is a new receipt of the reopened sales (UC-SAL-009). Charging the customer that fee waits for a-36 and increment 7c |

**A6: A confirmed cheque comes back** (at Step 4; V344:Q3g, BR-SAL-053, BR-SAL-022)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A confirmation (UC-SAL-068) never refuses a return: the bank's fact is recorded as for any cheque. The `DEVUELTO` receipt keeps `chequeConfirmation` as history; the receipt's money counts nowhere |

#### API Endpoint

`POST /api/v1/receipts/{id}/return`: synchronous. `@RequiresPermission("receipt.return")`; the service requires `bank.read` and `bank.reconcile` with `statementLineId` (E7). **`If-Match` required** (the receipt's version; the action changes its status). **`Idempotency-Key` required** (it posts an entry and takes a number, as a close's review, UC-POS-007). Body: `reason` (1 to 500), `statementLineId` (optional), `date` (with a line only; by default the window's first day).

**The receipt's shape gains** (UC-SAL-008, "The receipt's shape"): `status` `DEVUELTO`; `return`, the live return or `null`: `{ id, returnDate, reason, status (REGISTRADA), entry: { id, number, status }, statementLine: { statementId, year, month } or null (only for bank.read), reconciliation: { year, month, statementStatus } or null, recordedBy: { id, name }, createdAt }`; the detail adds `returns`, every return of the receipt newest first, with `reversal`, `voidReason`, `voidedAt`, `voidedBy` once `ANULADA`.

**Headers Required:** `Content-Type: application/json`, `If-Match`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "1"`

```json
{ "reason": "Banco Industrial devolvió el cheque 004512 por fondos insuficientes (nota de débito ND-88123)." }
```

**Sample Response** `200`, `ETag: "2"`: the receipt with `"status": "DEVUELTO"`, its `entry` still `POSTED`, `"return": { "returnDate": "2026-12-04", "status": "REGISTRADA", "entry": { "number": "EG-2026-000072", "status": "POSTED" }, "recordedBy": { "name": "Tesorería Demo" } }`, and its `applications` with each sale's `balance` raised back. The entry: line 1 credits `111020101` 1400000; line 2 debits the receivables account `VTA-2026-000001`'s entry debited 1100000, line 3 that of `VTA-2026-000007` 300000, each with its sale's dimensions.

**Error codes:** `SAL_RETURN_NOT_CHEQUE` (422), `SAL_RECEIPT_STATUS_INVALID` (409), `TRE_STATEMENT_STATUS_INVALID` (409), `TRE_STATEMENT_PREVIOUS_OPEN` (409), `TRE_LINE_STATUS_INVALID` (409), `TRE_LINE_AMOUNT_MISMATCH` (422), `JRN_PERIOD_MISSING` (409), `JRN_PERIOD_CLOSED` (409), `JRN_ACCOUNT_INACTIVE` (422), `JRN_LINE_DIMENSION_REQUIRED` (422), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `SERVICE_UNAVAILABLE` (503), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

The changes of 10a-2 to the built UC-SAL-001, UC-SAL-002, UC-SAL-004, UC-SAL-006, UC-SAL-007, UC-SAL-008, UC-SAL-010 and UC-CLI-002, and to treasury's UC-TRE-012, UC-TRE-014 and UC-TRE-015, are tested here (TC-SAL-011-07 to TC-SAL-011-10, TC-SAL-011-16), so those use cases keep their built status. The api tests live in `integrations`, beside the receipts' own (a receipt needs certified sales).

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-011-01 | Return on screen | A cheque receipt the spec records as the treasurer of a credit sale the spec issues as the seller, certified | The treasurer opens the receipt; "Registrar cheque devuelto", a reason; confirm | The notice with the EG number; the receipt "Devuelto" with the return; the sale's page shows its balance back and the receipt "Devuelto" | The finance manager sees "Anular devolución"; "Anular cobro" is disabled with the reason; in `finally` the finance manager voids the return, the receipt and the sale | e2e |
| TC-SAL-011-02 | The return posts and reopens the sales | A cheque receipt of 1 400 000 into a bank account, of two certified credit sales (1 100 000 in full and 300 000 of 550 000), carrying a branch and a cost centre; the clock moved two days | The treasurer returns it | `200`, `ETag: "2"` | The entry `EG-<year>-…` `POSTED`, origin `SALES`, `document` `{ RECEIPT_RETURN, id, MAIN }`, `reference` the REC number, dated today: line 1 credit 1400000 on the receipt's `debitAccount`, no dimension; lines 2 and 3 debits 1100000 and 300000 on the accounts and with the dimensions of the receipt's lines 2 and 3; the receipt `DEVUELTO`, its entry still `POSTED`; the sales' `balance` 1100000 and 550000 with their `dueDate` unchanged; `customer_balance` 1400000 higher; one `audit_event` `receipt.return` INFO with the fields of the postconditions; the ledger's `journal_entry.post` | api |
| TC-SAL-011-03 | Only a posted cheque (E4, E5) | Receipts by `EFECTIVO`, `TRANSFERENCIA` and `DEPOSITO`; a voided cheque receipt; a returned one | A return of each | `422 SAL_RETURN_NOT_CHEQUE` with `form` three times; `409 SAL_RECEIPT_STATUS_INVALID` with `ANULADO`, then `DEVUELTO` | Nothing saved, no number taken | api |
| TC-SAL-011-04 | Dates and periods (E3, E9) | A cheque receipt dated in November, whose period is closed since; today's period open; then today's period closed | A return; `date` without a line; a return with today's period closed | `200` dated today (November's closed period does not matter); `400` with `NOT_ALLOWED_VALUE` on `date`; `409 JRN_PERIOD_CLOSED` | The refused ones took no `EG` number | api |
| TC-SAL-011-05 | The copied lines are not refused (BR-JRN-016) | Cheque receipts of sales whose cost centre was deactivated since; whose receivables account was deactivated as the owner role; whose receivables account then requires a project; then the bank's ledger account set to require a cost centre | A return of each of the first three; then a fourth | `200` three times, each debit on its receipt's line's account and values; `422 JRN_LINE_DIMENSION_REQUIRED` with `line` 1 | The refused one saved nothing | api |
| TC-SAL-011-06 | From the bank's debit line (A1, E7, E8) | The receipt's bank account's open statement with a line −1 400 000 and one −1 399 999; another account's line −1 400 000; the finance manager (no `bank.reconcile`) | A return from the first line; from the second; from the other account's; from the first with `date` before the line; from the first with `date` the day after today; as the finance manager with the line; as the finance manager without it; (another company) a line dated after today with no date, then a line's return dated today | `200` (a match of the line with the return's line 1; the line `CONCILIADA`; dated the line's date); `422 TRE_LINE_AMOUNT_MISMATCH` with `kind` `RECEIPT_RETURN`; `409 TRE_LINE_STATUS_INVALID` with `OTHER_ACCOUNT`; `400` `OUT_OF_RANGE` on `date` (`max` today) twice; `403 AUTH_FORBIDDEN` with `bank.reconcile`; `200`; `400` `OUT_OF_RANGE` on `date`, then `200` dated today | `bank_match.create` written; the statement's version +1; nothing recorded by the refusals (BR-TRE-015 as revised 2026-11-27) | api |
| TC-SAL-011-07 | One posting per line, both ways (BR-TRE-016; UC-TRE-012 E9, UC-TRE-015 E8) | A line a bank movement was recorded from, its match removed; a line a return was recorded from, its match removed | A return from the first; a bank movement, a card settlement and a deposit correction (UC-POS-010) from the second; a match of the second with its return (UC-TRE-011) | `409 TRE_LINE_STATUS_INVALID` `POSTED` with `BANK_MOVEMENT`; three times `POSTED` with `documentType` `RECEIPT_RETURN` and its id; `201` | Nothing else written | api |
| TC-SAL-011-08 | A reconciled receipt is returned; a returned one is not voided (A2; UC-SAL-010 E3, UC-TRE-014) | A cheque receipt matched in a closed reconciliation of November; December open | A return in December; a void of the receipt (UC-SAL-010); December's report | `200`; `409 SAL_RECEIPT_STATUS_INVALID` with `DEVUELTO`; `200` | November's frozen figures and the receipt's entry unchanged; December's report lists the return under `CHEQUES_EN_CIRCULACION` until it is matched | api |
| TC-SAL-011-09 | The aging at a date (UC-SAL-006, BR-SAL-021) | The clock at D + 10; a certified credit sale of 100 000; a cheque receipt of it dated D − 5; its return dated D + 2; the return voided on D + 8 | `GET /receivables` at `asOf` D, D + 3 and D + 10 | At D the sale has 0 (not listed); at D + 3 100 000; at D + 10 0 again | Each aged from the sale's original due date | api |
| TC-SAL-011-10 | Lists, pages and the counter (UC-SAL-001, UC-SAL-002, UC-SAL-007, UC-SAL-008, UC-CLI-002, C-005) | A returned receipt of two sales; a posted one; a voided one | `GET /receipts?status=DEVUELTO`; `GET /receipts/{id}`; `GET /sales?customerId=…&open=true`; `GET /sales/{id}`; the customer's page | `200` each | The list holds the returned one only; the page's `return` and `returns`; both sales in `open=true`; the sale's `receipts` lists the receipt `DEVUELTO` and its `balance` does not subtract it; `customer_balance` equals its live credit sales less its posted receipts and `customer_balance_drift()` returns nothing | api |
| TC-SAL-011-11 | Versions and keys (E6, E10) | A cheque receipt at version 1 | `If-Match: "0"`; no `If-Match`; no key; the same key and body twice; the same key with another body | `412` with `current` 1; `428`; `400` naming `Idempotency-Key`; the stored `200` twice (one return, one entry, one number); `422 IDEMPOTENCY_KEY_REUSED` | | api |
| TC-SAL-011-12 | Tenant isolation and no permission | A cheque receipt of tenant A; the accountant (no `receipt.return`); the seller | A return as a treasurer of B; as the accountant; as the seller | `404 RESOURCE_NOT_FOUND`; `403 AUTH_FORBIDDEN` with `receipt.return` twice | Nothing changes in either tenant | api |
| TC-SAL-011-13 | At once (the races) | A certified credit sale of 100 000 collected 60 000 by a cheque receipt R; another sale collected by a cheque receipt S | R's return and a new receipt of 40 000 on the same sale at once; S's return and S's void (UC-SAL-010) at once; two returns of S at once | Both `200`/`201` in either order, the sale's balance 60 000 at the end (100 000 then 60 000, or 0 then 60 000); exactly one of the return `200` and the void `200`, the other `409 SAL_RECEIPT_STATUS_INVALID` or `412`; one `200` and one `409` or `412` | No deadlock in any pair; no sale's posted receipts above its total; `customer_balance_drift()` empty after each pair | api |
| TC-SAL-011-14 | The database keeps the return | A returned receipt | As the owner role, each refused at commit or at once: a return of a receipt that is not `CHEQUE` or not `CONTABILIZADO`; a second live return; the receipt set `DEVUELTO` without a live return, or `CONTABILIZADO` while one lives; an `ANULADO` set on a `DEVUELTO` receipt; the return's amount, date or accounts changed; a delete; its entry voided alone; an entry whose debit lines are not copies of the receipt's credit lines (another account or other dimensions), or whose credit is not the receipt's `debit_account_id`; an update of `customer_balance` by the application role | The database refuses each | The guards and the deferred checks name the failure; no delete grant | api |
| TC-SAL-011-15 | The journal does not void it (UC-JRN-003, UC-JRN-004) | A return's entry | `GET /journal-entries/{its entry}`; `POST /journal-entries/{it}/void` with `journal.void` | `200` with `document` `{ RECEIPT_RETURN, … }`; `409 JRN_ENTRY_BELONGS_TO_DOCUMENT` with `documentType` `RECEIPT_RETURN` | The entry and the return unchanged | api |
| TC-SAL-011-16 | What each reader sees (UC-SAL-008, UC-TRE-021) | A return recorded from a line; the treasurer, the accountant (`receipt.read` without `bank.read`) | `GET /receipts/{id}` as each; the statement's book items (UC-TRE-021) as the treasurer | `200` each | The treasurer's `return` carries `statementLine`, the accountant's no `statementLine` key and no `bankAccount` (the receipt's rule); both see `reconciliation`; the book item's `document` `{ RECEIPT_RETURN, id }`, `bankReference` the cheque number and `party` the customer (through `BookItemDetails`) | api |
| TC-SAL-011-19 | A return mirrors the withholding (BR-SAL-022, BR-SAL-035; slice 14f) | An agent's cheque receipt of 296 000 applying 300 000 with 4000 withheld | The return; then a cash receipt of 300 000 withholding 3000 | `200`; `201` | The return's amount 296000; its entry total 300000: line 1 Cr bank 296000, line 2 Cr 112020106 4000, line 3 Dr receivables 300000; `customer_balance` 300000 higher; no drift | api |
| TC-SAL-011-20 | The database keeps a return's withholding (slice 14f) | An agent's cheque receipt withholding 4000 | As the owner role, a return whose line 2 credits another account; one without line 2; then one as the application writes it | Refused twice; passes | `receipt_return_agrees`' texts; the balance 100000 higher; no drift | api |
| TC-SAL-011-17 | A stopped customer owes again (A3) | A customer whose one sale is collected by a cheque receipt, then deactivated (UC-CLI-008) | The return | `200` | `customer_balance` back to the sale's total while `INACTIVO`; reactivated (UC-CLI-009) it is collected again (UC-SAL-009) | api |
| TC-SAL-011-18 | A return from the bank's debit line on screen (A1; added with the web stage of 10b, the 10a-2 carry-over) | A certified credit sale the spec issues as the seller; a cheque receipt of it the spec records as the treasurer into "BAC Monetaria quetzales"; a statement of that account with a line of the receipt's amount below zero | On the statement's page, "Cheque devuelto" on the line; the receipt proposed; a reason; "Registrar cheque devuelto" | The notice with the receipt's and the entry's numbers; the line under "Conciliadas"; the receipt "Devuelto" with its return; the sale owes its total again | In `finally` the statement is discarded whole (its match removed), then the finance manager voids the return, the receipt and the sale | e2e |
| TC-SAL-011-21 | A returned cheque and what is owed (BR-SAL-050) | A cheque-paid sale with a credit note, before and after | Return the cheque | What is owed falls first; nothing moves when the note came after | Ledger and balances agree | api |
| TC-SAL-011-22 | A cheque returned before the note's date (BR-SAL-050) | A cheque-paid sale credited on a later date than the bank's debit | Return the cheque dated before the note | The transfer takes the note's date; between the two the sale owes its total | Ledger, aging and statement agree; the payable is 0 | api |
| TC-SAL-011-23 | A confirmed cheque returned (A6) | A confirmed cheque receipt | Return it | `200`; the receipt `DEVUELTO` | `chequeConfirmation` unchanged; the sale's balance reopened as for any return | api |
| TC-SAL-011-40 | A return with something owed, its month closed (BR-SAL-052) | A confirmed cheque of November, a note that owes, November closed in December | Return it from a bank line dated in November; then by hand | `409 JRN_PERIOD_CLOSED` for the line (E9); `200` by hand | The receipt `DEVUELTO`; the transfer posts today; nothing is owed | api |
| TC-SAL-011-41 | The same with a refund pending | As above, with a refund prepared | Return it by hand | `200` | The refund stays pending | api |
| TC-SAL-011-42 | The same with a refund posted for part of what is owed | As above, with a refund of part approved | Return it by hand | `200` | Only what was not refunded moves back; the payable is 0 | api |
| TC-SAL-011-43 | A cheque of a voided sale (A4, BR-SAL-050) | Voided sales collected by cheque: with no refund, with one pending, with one posted | Return each; then void the posted refund | `200` each; the pending refund's approval refused | What is owed falls first; after the posted refund the sale owes 100 000 again, and nothing once it is voided; no drift | api |
