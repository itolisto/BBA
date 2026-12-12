### UC-TRE-011: Match statement lines with book items

**Goal:** The treasurer ties what the bank shows to what the books hold, so the month's differences are only the items still in transit.

**Description:** Creates a match in an `ABIERTO` statement whose previous month is `CERRADO` (or that is the account's first): one or more statement lines, of this statement or left unmatched by an earlier one of the same bank account, with one or more book items, the journal lines on the bank account's ledger account whose entry is posted and not a reversal, dated on or before the statement's month end (BR-TRE-011). The amounts must add up to the same cents; one to one, one to many (a deposit slip the bank shows as one line for two receipts) or many to one (a supplier payment the bank shows in two charges), never many to many. **How treasury reads the books** (Claude's choice, approved with the use cases 2026-11-26): the book items are journal lines, the common ground of every module's posting, read through `ledger.api.AccountLines` (see "Entities"); treasury depends on no upper module, and a manual entry on the bank's account is matched like a document's. What each line belongs to is the entry's document (type and id), its number and reference; the cheque, transfer or slip number and the partner's name the document holds are asked of the module that owns it through `treasury.api.BookItemDetails`, which `purchasing` and `sales` implement (they depend on treasury, ADR-0013). A suggested pair (UC-TRE-022) is confirmed through this same use case.

**10a-2: book items alone** (designed 2026-11-27, backend built 2026-11-27 with 10a-2 stage 1; the user's decision of 2026-11-27, answer 2 to the 10a-2 design; BR-TRE-011 as revised; A5). Two or more book items of the statement's bank account whose amounts add up to zero are matched together with no statement line: a deposit of a closed cash session the bank never credited and its `FALTANTE` correction (UC-POS-010 A5), a deposit moved whole to another account and its `OTRA_CUENTA` correction, a cheque receipt the bank neither credited nor debited and its return (UC-SAL-011), or two lines of one entry that cancel out. Without it those pairs stay outstanding in both groups of the report for ever, cancelling out. The request is the same one with `lineIds` empty. The match belongs to the statement it is made in (`ABIERTO`, its previous `CERRADO` or none, as every match), its items are dated on or before that month's end and each is in no other live match, and it is removed (UC-TRE-023), frozen by the close (UC-TRE-013), reopened (UC-TRE-024) and protects its items from a void once closed (BR-TRE-013) exactly as a match with lines. It changes no figure of the close: its items are matched, so they are not outstanding, and they add up to zero, so the book side of the balance is the same; the report lists it apart, "Partidas compensadas sin línea del banco" (UC-TRE-014, `offsetMatches`). The suggestions (UC-TRE-022) do not propose it. **Who may make it** (the user's decision of 2026-11-27 on the security review's M1 and I6, all recommended): it is free, for a holder of `bank.reconcile`, only within one document chain: a cash deposit's entry and its corrections' entries (and corrections of one deposit among themselves, UC-POS-010), a receipt's entry and its returns' entries (UC-SAL-011), or lines of one single entry (I6: two cancelling lines of one entry are kept); all its items must belong to that one chain (a chain's pair with an unrelated pair is not free). Any other set needs `bank.approve` as well (`403 AUTH_FORBIDDEN` with `params.permission` `bank.approve`, E1), with no approval round; the check is the application's only, since the database cannot see permissions, and it runs after the items are locked, checked (E5) and balanced (E6, E7), so those refusals come first. The chain is answered by the module that owns the documents through `treasury.api.BookItemChains` (`sales`: a deposit heads itself and its corrections, a receipt itself and its returns), so treasury reads no upper module's table; treasury's own documents (bank movements, card settlements), a supplier payment, a sale and a manual entry have no chain beyond their own entry. **Narrowed** from the user's option, which also named "an entry and the manual entry that corrects it": a manual entry holds no durable link to the entry it corrects (the journal's only links are `reversal_of` and `reversed_by`, and a reversal is not a book item; the reference is free text), so no link is inferred and that case needs `bank.approve`. The audit event says which it was (`bookItemsAlone`: `CHAIN` or `APPROVER`). Its test cases are TC-TRE-011-11 to TC-TRE-011-17 (TC-TRE-011-11 to -13 filed as TC-POS-010-19 to TC-POS-010-21 by the design, moved here with the build so that they sit under this use case; with treasury's own items, a deposit and the debit note that undoes it, made by an approver since the fix round; TC-TRE-011-14 the lines of one entry; TC-TRE-011-15 to -17 the chains of `sales`, in `integrations`; the case of a deposit and its correction is also TC-POS-010-16). **As built:** the database allows a match of no line (`bank_match_line_count_ck` from `BETWEEN 1 AND 200` to `BETWEEN 0 AND 200`; `bank_match_shape_ck` from `line_count = 1 OR item_count = 1` to `(line_count >= 1 AND (line_count = 1 OR item_count = 1))` or `line_count = 0 AND item_count >= 2 AND total = 0`; and, a departure of the build, `bank_match_total_ck` from `total <> 0` to `total <> 0 OR line_count = 0`, since a match of no line totals zero; `V20261127120000__tre_match_book_items_alone`, db-reviewer 2026-11-27), the match's commit-time check accepts no line when the items add up to zero (it already compares the sums), and `MatchService` and the web's "Conciliar" accept an empty side of lines with two or more items of total zero; the db-reviewer reviewed the migration.

| Field | Value |
|---|---|
| Primary Actor | Treasurer |
| Trigger | On the statement's page, selects lines on the left ("Estado de cuenta") and book items on the right ("Libros"), the totals equal, "Conciliar"; or "Confirmar" on a suggestion |

**Preconditions:** Permissions `bank.read` and `bank.reconcile`; for book items alone that are not one document chain, `bank.approve` too (A5). The statement `ABIERTO` and its previous month `CERRADO` or none.

**Postconditions (Success):** A match `ACTIVA` with its lines `CONCILIADA` and its items; the statement's `version` one higher; an `audit_event` `bank_match.create` (INFO) with the statement's bank account and month, the lines (date, reference, amount), the items (entry number, line, amount) and the total.

**Rules:** BR-TRE-011, BR-APR-005

**Prototype:** the sketch's two fixed pairs, "BANCO · DEPÓSITO / TRANSFERENCIA" ↔ "ERP · CUENTA POR COBRAR" and "BANCO · PAGO PROVEEDOR" ↔ "ERP · CUENTA POR PAGAR", with "Acción sugerida" (`reconciliation` L5338-5345): designed here.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | On the statement's page (UC-TRE-019) the pending lines (UC-TRE-020, `status=PENDIENTE`, with the carried ones of earlier months) and the pending book items (UC-TRE-021) side by side; selects some of each; the bar shows both totals and the difference; "Conciliar" is enabled when it is zero |
| 2 | Web | Sends `POST /api/v1/bank-statements/{id}/matches` with `{ "lineIds": [...], "items": [{ "entryId", "lineNo" }] }` and an `Idempotency-Key` |
| 3 | System | Validates the body (1 to 200 lines, 1 to 200 items, UUIDs, no repeats) |
| 4 | System | In one transaction, in the order of "Entities", "Lock order": the bank account `FOR SHARE`; the statement `FOR NO KEY UPDATE` (`ABIERTO`, E3) and its previous `FOR SHARE` (`CERRADO`, E3); the lines `FOR UPDATE` in id order (each of the bank account, of this or an earlier statement, `PENDIENTE`: E4); the items' entries `FOR SHARE` in id order through `AccountLines.lock` (each on the bank account's ledger account, `POSTED`, not a reversal, dated on or before the month end, in no live match: E5); the shape (E6) and the sums (E7) |
| 5 | System | Inserts the match and its items, sets the lines `CONCILIADA` with the match, raises the statement's version, inserts the `audit_event`; the database checks the match at commit |
| 6 | System | Answers `201` with the match's shape, `Location: /api/v1/bank-statements/{id}/matches/{matchId}` |
| 7 | Web | Moves the pair to "Conciliadas" and refreshes the figures |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `bank.reconcile`. Book items alone that are not one document chain (A5) from a session without `bank.approve`: `403` with `params.permission` = `bank.approve`, after Step 4's checks; nothing is written |
| 2 | Web | A user without `bank.reconcile` sees the statement read-only; without `bank.approve`, "Conciliar sin línea del banco" is disabled for a selection that is not one chain, saying why |

**E2: Invalid body or not found** (at Steps 3 and 4) [api] `VALIDATION_FAILED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `REQUIRED` (`lineIds`, `items`, `items[n].entryId`, `items[n].lineNo`; since 10a-2, `lineIds` may be `[]`, A5), `INVALID_FORMAT` (a UUID, a `lineNo` that is not a positive integer), `OUT_OF_RANGE` (more than 200 of either), `NOT_UNIQUE` (a line or an item twice), `REFERENCE_NOT_FOUND` (a line id that is no statement line of the company, an item that is no journal line of the company), `UNKNOWN_FIELD`; `400`. The statement unknown or another tenant's: `404` |

**E3: The statement takes no match** (at Step 4) `TRE_STATEMENT_STATUS_INVALID`, `TRE_STATEMENT_PREVIOUS_OPEN` (BR-TRE-011)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The statement is not `ABIERTO`: `409 TRE_STATEMENT_STATUS_INVALID` with `params.status`. The previous month's statement is `ABIERTO`: `409 TRE_STATEMENT_PREVIOUS_OPEN` with its `statementId`, `year` and `month` |
| 2 | Web | The page offers no "Conciliar" and says the previous month is to be closed first, with a link to it |

**E4: A line cannot be matched** (at Step 4) `TRE_LINE_STATUS_INVALID` (BR-TRE-011)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A line is already in a live match (`MATCHED`), discarded (`DISCARDED`), of another bank account (`OTHER_ACCOUNT`) or of a later statement (`LATER_STATEMENT`). Answers `409` with `params.lineId` and `params.reason`; nothing is written |

**E5: A book item cannot be matched** (at Step 4) `TRE_MATCH_ITEM_INVALID` (BR-TRE-011)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The journal line is not on the bank account's ledger account (`NOT_BANK_ACCOUNT`), its entry is `VOIDED` (`VOIDED`) or a reversal (`REVERSAL`) (since slice 12e stage 1b, user decision 2026-12-07, conflict #13: except a voided entry whose reversal is dated after it, and that reversal, which are book items; such a voided entry is still `VOIDED` in a month its reversal also falls in, unless the same match holds the reversal), it is dated after the statement's month end (`AFTER_MONTH`: it waits for the next month's reconciliation), or it is in a live match (`MATCHED`). Answers `422` with `params.entryId`, `params.lineNo` and `params.reason` |

**E6: Many to many, or an empty side** (at Step 3) `TRE_MATCH_SHAPE_INVALID` (BR-TRE-011)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | More than one line and more than one item, or no item; or no line and fewer than two items (since 10a-2, A5: a match of book items alone needs two or more). Answers `422` with `params.lines` and `params.items` (their counts) |
| 2 | Web | "Conciliar" stays disabled for such a selection, with the reason |

**E7: The totals differ** (at Step 4) `TRE_MATCH_UNBALANCED` (BR-TRE-011)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The lines' amounts and the items' amounts (debit less credit) do not add up to the same cents; since 10a-2 (A5), a match of book items alone whose items do not add up to zero. Answers `422` with `params.linesTotal` (0 for no line) and `params.itemsTotal` |

**E8: Missing, replayed or reused key** (at Step 2) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-TRE-003 E5: a replay answers the stored `201`, with no second match |

**E9: Waited too long for a lock** (at Step 4) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A void of an item's document holds its entry, or another writer the statement, past the lock timeout: `503` with `Retry-After: 1`; nothing is written |

#### Alternative Flows

**A1: A line of an earlier month** (at Step 1) (BR-TRE-011)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | A cheque booked in October and cleared in November: October closed with it outstanding; in November's statement the October line (if the bank showed it then) or November's line is matched with the October book item. A November line the books record only in December stays outstanding in November and is matched in December's statement, where the line is carried |

**A2: A voided item in a live match** (after Step 6) (BR-TRE-013)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A document whose entry is in a match of this open statement is voided by its module (a void is not stopped while the reconciliation is open): the match shows the item with `entryStatus` `VOIDED`, and the close is refused until the match is removed (UC-TRE-013 E7, UC-TRE-023) |

**A3: A deposit of a closed cash session with another amount** (at Step 1) (BR-POS-002, BR-POS-009; replaced by UC-POS-010 A1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | The bank shows Q900.00 for a session's deposit of Q1,000.00 made before the session's close (it cannot be voided, UC-POS-006 E5). Since increment 10a-2 (built 2026-11-27) the treasurer records a deposit correction from the bank's line (UC-POS-010 A1, a `FALTANTE` of Q100.00), which matches the line with both book items at once (one line to two items: 1 000 − 100 = 900) |

**A4: The opening line** (at Step 1) (BR-TRE-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | On the account's first statement, matches the `SALDO_INICIAL` line with the book's opening of the bank account (the go-live entry's line, "Entities", "Go-live") |

**A5: Book items alone whose total is zero** (at Steps 1 to 5) (BR-TRE-011), designed with increment 10a-2 (2026-11-27), backend and web built the same day (TC-TRE-011-11 to TC-TRE-011-13; since the fix round, free only within one document chain, else `bank.approve`, TC-TRE-011-14 to TC-TRE-011-17)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Selects two or more pending book items and no line; the bar shows the items' total; "Conciliar sin línea del banco" is enabled when it is zero and, without `bank.approve`, when the items are one chain (each book item's `chain`, UC-TRE-021; disabled otherwise with the reason) |
| 2 | Web | Sends `{ "lineIds": [], "items": [...] }` |
| 3 | System | Step 4 without the lines: the bank account `FOR SHARE`, the statement and its previous, the items' entries `FOR SHARE` in id order (each on the bank account's ledger account, `POSTED`, not a reversal, dated on or before the month end, in no live match: E5, so an item of another bank account answers `NOT_BANK_ACCOUNT`); the shape (E6: two or more items) and the total zero (E7); then whether all the items are one document chain (all of one entry, or all of documents whose module names one head through `BookItemChains`, or, since slice 12e stage 1b, all of exactly one entry and its own reversal, user decision 2026-12-07, conflict #13), and if not, `bank.approve` (E1) |
| 4 | System | Inserts the match with `line_count` 0 and `total` 0 and its items; raises the statement's version; `bank_match.create` with `lines` empty and `bookItemsAlone` `CHAIN` or `APPROVER`. Answers `201` with the match's shape, `lines` `[]` |
| 5 | System | The close, its reopening, the match's removal and the void hold treat it as any match; the report (UC-TRE-014) lists none of its items among the outstanding ones and lists the match apart, "Partidas compensadas sin línea del banco" |

#### API Endpoint

`POST /api/v1/bank-statements/{id}/matches`: synchronous. **`Idempotency-Key` required** (a create). No `If-Match`: the statement's lock and the lines' and items' uniqueness make a concurrent match safe, and two people may reconcile one statement. Body: `lineIds` (1 to 200; since 10a-2, `[]` with two or more items of total zero, A5), `items` (1 to 200 of `{ entryId, lineNo }`).

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "lineIds": ["0193e2a0-1c00-7a10-8c01-000000000l02"], "items": [ { "entryId": "0193d0b1-2c00-7a10-8c01-000000000e09", "lineNo": 2 } ] }
```

**Sample Response** `201`, `Location: /api/v1/bank-statements/{id}/matches/{matchId}`

```json
{ "id": "0193e2a0-1c00-7a10-8c01-000000000x01", "version": 1, "statementId": "…", "status": "ACTIVA",
  "lines": [ { "id": "…l02", "statementId": "…", "date": "2026-11-05", "reference": "000123", "amount": -849600 } ],
  "items": [ { "entryId": "…e09", "lineNo": 2, "entryNumber": "EG-2026-000014", "date": "2026-11-02", "amount": -849600, "entryStatus": "POSTED" } ],
  "total": -849600, "createdAt": "2026-12-03T15:00:00Z", "createdBy": "…", "removedAt": null, "removedBy": null, "removeReason": null }
```

**Error codes:** `TRE_STATEMENT_STATUS_INVALID` (409), `TRE_STATEMENT_PREVIOUS_OPEN` (409), `TRE_LINE_STATUS_INVALID` (409), `TRE_MATCH_ITEM_INVALID` (422), `TRE_MATCH_SHAPE_INVALID` (422), `TRE_MATCH_UNBALANCED` (422), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-011-01 | Match on screen | A statement the spec imports with a deposit line of Q5,000.00 and a bank movement of that amount it records | Select both, "Conciliar" | The pair under "Conciliadas"; the pending counts fall by one each | "Conciliar" disabled while the totals differ; in `finally` the match is removed and the movement voided | e2e |
| TC-TRE-011-02 | Each kind of book item | One bank account; a bank movement, a supplier payment, a cash sale received on it, a receipt into it, a cash-session deposit, a card settlement and a manual entry on its ledger account; a statement line for each | A one-to-one match of each | `201` each | Each line `CONCILIADA`; each item's `match` set (UC-TRE-021); the `document` of each item names its type (`BANK_MOVEMENT`, `SUPPLIER_PAYMENT`, `SALE`, `RECEIPT`, `CASH_DEPOSIT`, `CARD_SETTLEMENT`, `null` for the manual one); `bankReference` of the payment is its cheque number, of the deposit its slip; one `audit_event` `bank_match.create` each with lines, items and total | api |
| TC-TRE-011-03 | One to many and many to one | A line of 300 000 and two receipts of 100 000 and 200 000; two lines of −50 000 and −30 000 and a payment of −80 000 | Both matches; then two lines with two items | `201` twice; `422 TRE_MATCH_SHAPE_INVALID` with `lines` 2 and `items` 2 | The match's `total` 300000 and −80000 | api |
| TC-TRE-011-04 | Lines and items that cannot be matched | A matched line; a discarded line; another account's line; December's line from November's statement; a voided payment's line and its reversal's; a line on another ledger account; a payment dated December 1 in November's statement; a matched item | A match with each | `409 TRE_LINE_STATUS_INVALID` with `MATCHED`, `DISCARDED`, `OTHER_ACCOUNT`, `LATER_STATEMENT`; `422 TRE_MATCH_ITEM_INVALID` with `VOIDED`, `REVERSAL`, `NOT_BANK_ACCOUNT`, `AFTER_MONTH`, `MATCHED` | Nothing written by any | api |
| TC-TRE-011-05 | Totals, body, statement state | November open with October open; then October closed; November closed | A match in November while October is open; amounts differing by one cent; each body error; a match in closed November | `409 TRE_STATEMENT_PREVIOUS_OPEN` with October; `422 TRE_MATCH_UNBALANCED` with both totals; `400` with the field codes of E2; `409 TRE_STATEMENT_STATUS_INVALID` | The statement's version unchanged by the refusals | api |
| TC-TRE-011-06 | A carried line (A1) | October closed with a line of −20 000 unmatched; a payment of −20 000 dated November 2 | In November's statement, match October's line with the payment | `201` | The match belongs to November; October's frozen figures unchanged; October's line `CONCILIADA` with `match.statementId` November | api |
| TC-TRE-011-07 | A match and a void at once | A payment's line and its statement line | The match and the payment's void (UC-PAY-010) together, many times | Either the match `201` and then the void `200` (the match then names a voided entry, A2), or the void and then `422 TRE_MATCH_ITEM_INVALID` with `VOIDED` | No deadlock | api |
| TC-TRE-011-08 | Idempotent replay | none | The same key and body twice; the same key with another body | The stored `201` twice, one match; `422 IDEMPOTENCY_KEY_REUSED` | | api |
| TC-TRE-011-09 | Tenant isolation and no permission | A statement of tenant A | As B, a match on A's statement; on B's statement with A's line and A's entry; as the auditor | `404 RESOURCE_NOT_FOUND`; `400` with `REFERENCE_NOT_FOUND` on both; `403 AUTH_FORBIDDEN` with `bank.reconcile` | Nothing written in A | api |
| TC-TRE-011-11 | Book items alone whose total is zero, by an approver (A5, E1; 10a-2, moved from TC-POS-010-19; the fix round) | A deposit (a bank movement) of 100 000 and a debit note of 100 000 that undoes it on BI (no chain); November's statement `ABIERTO` with one fee line, the account's first; the treasurer (`bank.reconcile`); an approver (`bank.reconcile` and `bank.approve`, as `ADMIN`) | `POST /bank-statements/{id}/matches` with `lineIds` `[]` and the two items as the treasurer; as the approver; then the close; the report of the closed month as JSON and CSV; then the deposit's void | `403 AUTH_FORBIDDEN` with `bank.approve`, nothing written; `201`; `200`; `200` twice; `409 TRE_ENTRY_RECONCILED` | The match `ACTIVA` with `lines` `[]`, `total` 0, two items; the statement's version +1; one `bank_match.create` with `lines` empty and `bookItemsAlone` `APPROVER`; the items no longer pending (UC-TRE-021) nor in the draft report's groups, listed apart in its `offsetMatches` with signed amounts (UC-TRE-014); the close's book balance 0 and only the fee outstanding (the figures without the two items); the closed month's report lists the match in `offsetMatches` and its CSV under "Partidas compensadas sin línea del banco" | api |
| TC-TRE-011-12 | Book items alone: what is refused (A5, E5 to E7; moved from TC-POS-010-20) | As TC-TRE-011-11 (the refusals come before the chain's check, so the treasurer meets them; the match of the deposit and the note by the approver); an item of another bank account's ledger account; an item dated after the month end; a statement whose previous is `ABIERTO` | `lineIds` `[]` with one item; with two items adding to 1; with the other account's item; with one dated December 1; a matched item; on that statement | `422 TRE_MATCH_SHAPE_INVALID` with `lines` 0 and `items` 1; `422 TRE_MATCH_UNBALANCED` with `linesTotal` 0 and `itemsTotal` 1; `422 TRE_MATCH_ITEM_INVALID` with `NOT_BANK_ACCOUNT`, `AFTER_MONTH`, `MATCHED`; `409 TRE_STATEMENT_PREVIOUS_OPEN` | Nothing written by the refusals; UC-TRE-022 proposes no match without a line | api |
| TC-TRE-011-13 | Book items alone: removal, reopening and the database (A5; moved from TC-POS-010-21) | A match of book items alone in an open statement; then one in a statement closed, reopened and closed again (each made by the approver: treasury's own items are no chain) | Remove the first (UC-TRE-023); close and reopen the second (UC-TRE-013, UC-TRE-024) and close it again; as the owner role a match of no line and one item, of no line and a total other than zero, a second live match of one of its items, a match of no line whose items do not add up to zero | `200`; `200` each, the match kept `ACTIVA` across the reopening and its items never frozen as outstanding; the database refuses each of the four | `bank_match_shape_ck` twice, `bank_match_item_line_uq`, the match's commit-time check name the failure | api |
| TC-TRE-011-14 | One entry's cancelling lines are free; a manual entry is no chain (A5, I6; the fix round) | A manual entry of four lines, two of them on BI's ledger account cancelling out (Dr 30 000, Cr 30 000); a deposit (a bank movement) of 20 000 and a manual entry that undoes it; the treasurer and the approver of TC-TRE-011-11 | `GET` the book items; the treasurer matches the entry's two bank lines with no line; the treasurer, then the approver, match the deposit and the manual entry | `200`; `201`; `403 AUTH_FORBIDDEN` with `bank.approve`, then `201` | Every item's `chain` `null` (their chain is their entry); the first `bank_match.create` with `bookItemsAlone` `CHAIN`, the last `APPROVER` (`MatchBookItemsApiTest`) | api |
| TC-TRE-011-15 | A deposit and its corrections are one chain (A5; the fix round) | A closed session's deposit of 100 000 and its `FALTANTE` of all of it (UC-POS-010); a second deposit with a `SOBRANTE` and a `FALTANTE` of 3 000 each; November's statement; the treasurer (`bank.reconcile`, no `bank.approve`) | `GET` the book items; the treasurer matches the deposit and its shortage with no line; then the overage and the shortage of the second deposit, its deposit left out; the draft report | `200`; `201`; `201`; `200` | The deposit's and the shortage's `chain` `{ CASH_DEPOSIT, the deposit }`; `bookItemsAlone` `CHAIN` both times; the report's `offsetMatches` lists both matches, the first's items 100 000 and −100 000 (`integrations`, `MatchChainApiTest`) | api |
| TC-TRE-011-16 | A receipt and its return are one chain (A5; the fix round) | A cheque receipt of 50 000 and its return (UC-SAL-011); November's statement; the treasurer | `GET` the book items; the treasurer matches the receipt and its return with no line | `200`; `201` with `total` 0 | Both items' `chain` `{ RECEIPT, the receipt }`; `bookItemsAlone` `CHAIN` (`MatchChainApiTest`) | api |
| TC-TRE-011-17 | Two chains, or a chain and unrelated items, need `bank.approve` (A5, E1; the fix round) | A deposit and its shortage; a cheque receipt and its return; a deposit and a debit note (bank movements) of 7 000 each; the treasurer; the approver | The treasurer: the four items of both chains; the deposit's chain with the two movements; the approver: the latter; the treasurer: the receipt's chain alone | `403 AUTH_FORBIDDEN` with `bank.approve` twice; `201`; `201` | Nothing written by the refusals; `bookItemsAlone` `APPROVER`, then `CHAIN` (`MatchChainApiTest`) | api |
| TC-TRE-011-18 | An entry and its own reversal are one chain, nothing more (A5, E5; slice 12e stage 1b, user decision 2026-12-07, conflict #13) | A manual entry of 30 000 voided with its reversal ten days later, both in November; a manual entry voided on its own date; two entries voided with later reversals; a manual entry of two bank lines (20 000 and 10 000) voided later and a third manual entry of -10 000; the treasurer; the approver | `GET` the book items; the same-day pair as the approver; the pair as the treasurer; the two reversals; the two voided entries alone as the approver; the first line of the split entry, the second of its reversal and the third entry, as the treasurer and then the approver | Both of the later pair listed, the entry `VOIDED`, each naming the other in `counterpartEntryId`, the same-day pair absent; `422 TRE_MATCH_ITEM_INVALID` `VOIDED`; `201` (`CHAIN`); `403 AUTH_FORBIDDEN` `bank.approve`; `422` `VOIDED`; `403`, then `201` (`APPROVER`) | Nothing written by the refusals (`LaterReversalApiTest`) | api |
| TC-TRE-011-10 | The database keeps the match | A live match | As the owner role: a match whose sums differ; whose item is on another account, voided or dated after the month; a line set `CONCILIADA` with no match; a second live match of a line or an item; a match inserted in a closed statement; a delete of a match row | The database refuses each at commit or at once | The match's commit-time check, the line's guard and the unique indexes name the failure; no delete grant | api |
