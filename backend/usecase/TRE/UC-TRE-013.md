### UC-TRE-013: Close a month's reconciliation

**Goal:** The treasurer closes the month: the bank and the books agree, the differences are only the items in transit, and what was matched stays matched.

**Description:** Closes an `ABIERTO` statement whose previous month is `CERRADO` (or that is the account's first) with the closing balance the bank's statement shows (BR-TRE-012). The checks: the opening balance plus the movement lines equals that closing balance (every line imported); the book balance of the bank account's ledger account at the month end, less the unmatched book items dated on or before it, plus the unmatched statement lines of the account up to this statement, equals it too; no match names an entry voided since; and no matched entry's document waits for an outside party (a sale pending certification or cancellation, asked of `treasury.api.ReconciliationHolds`, which `sales` implements). The close freezes the closing balance, the book balance, the four outstanding totals and the list of outstanding items (`bank_statement_outstanding`), and from then on the matched items cannot be voided (BR-TRE-013). The book balance and the outstanding book items are read in one statement (one moment of the books: a posting that commits meanwhile is in both or in neither; security review LOW-1, fix round of 10a); the close does not hold the account's postings. The second check follows from the first: with every match balanced and the bank account's ledger account frozen, the book balance less the outstanding book items plus the outstanding bank lines always equals the opening plus the lines (the matched items and lines are equal, and each side's remainder is outstanding). It is kept as a cross-check, computed independently from the ledger, so data broken outside the rules (a row changed by hand, a defect) is refused rather than frozen; through the API it cannot fail, since the opening line, its one way to fail, cannot be discarded (UC-TRE-025 E4).

| Field | Value |
|---|---|
| Primary Actor | Treasurer |
| Trigger | "Cerrar conciliación" on the statement's page; types the bank's final balance; confirms |

**Preconditions:** Permissions `bank.read` and `bank.reconcile`. The statement `ABIERTO`, its previous `CERRADO` or none.

**Postconditions (Success):** The statement `CERRADO` with `closing_balance`, `book_balance`, the outstanding totals, `closed_at`, `closed_by`, its `version` one higher; the outstanding items frozen with the close's number; an `audit_event` `bank_statement.close` (WARNING, like a period's close but not critical: it can be reopened by another person) with the bank account, the month and the figures.

**Rules:** BR-TRE-012, BR-TRE-011, BR-APR-005

**Prototype:** none: the sketch has no close.

**Lock order:** the bank account `FOR SHARE` → the statement `FOR NO KEY UPDATE` → its previous `FOR SHARE` → the entries of its live matches `FOR SHARE` in id order (`AccountLines.lock`) → the reads (`ReconciliationHolds`, the balance, the outstanding items) → the writes ("Entities", "Lock order").

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Cerrar conciliación": the dialog shows the opening balance, the lines' total, the computed final balance, the book balance, the outstanding totals and the difference, and asks for "Saldo final según el banco" (prefilled with the last line's running balance when the lines carry one). Confirms |
| 2 | Web | Sends `POST /api/v1/bank-statements/{id}/close` with `{ "closingBalance": … }` and `If-Match: "<version>"` |
| 3 | System | Validates the body (`closingBalance` an integer within ±100 000 000 000 000) |
| 4 | System | In one transaction, in the lock order above: the statement `ABIERTO` (E3) and the version (E9); the previous `CERRADO` (E4); the lines (E5); the matches' entries locked and live (E7); the documents' holds (E8); the book balance at the month end (`AccountLines.balance`) and the outstanding items, and the equation (E6) |
| 5 | System | Sets `CERRADO` with the figures, who and when, raising the version; inserts the outstanding items with the close's number; inserts the `audit_event`; the database checks the close at commit |
| 6 | System | Answers `200` with the statement's shape (frozen figures, `difference` 0) and the new `ETag` |
| 7 | Web | Shows "Se cerró la conciliación de {mes}." and offers the report (UC-TRE-014) |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `bank.reconcile` |

**E2: Invalid body or not found** (at Steps 3 and 4) [api] `VALIDATION_FAILED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `REQUIRED`, `INVALID_FORMAT` or `OUT_OF_RANGE` on `closingBalance`; `UNKNOWN_FIELD`; `400`. The statement unknown or another tenant's: `404` |

**E3: Not open** (at Step 4) `TRE_STATEMENT_STATUS_INVALID` (BR-TRE-012)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The statement is `CERRADO` or `DESCARTADO`, also when two closes run at once and the other got there first. Answers `409` with `params.status` |

**E4: The previous month is open** (at Step 4) `TRE_STATEMENT_PREVIOUS_OPEN` (BR-TRE-012)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `409` with the previous statement's `statementId`, `year` and `month` |

**E5: The lines do not reach the bank's balance** (at Step 4) `TRE_RECONCILIATION_LINES_INCOMPLETE` (BR-TRE-012)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The opening balance plus the movement lines is not `closingBalance`. Answers `422` with `params.openingBalance`, `params.linesTotal` and `params.closingBalance`; nothing changes |
| 2 | Web | Says a line is missing or wrong, or the typed balance is |

**E6: The reconciliation does not balance** (at Step 4) `TRE_RECONCILIATION_UNBALANCED` (BR-TRE-012)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `bookBalance − (bookDebits − bookCredits) + (bankCredits − bankDebits)` is not `closingBalance`. Answers `422` with `params.bookBalance`, `params.outstandingBook`, `params.outstandingBank`, `params.closingBalance` and `params.difference`. A defence in depth: with E5 passed and the matches balanced it holds by construction, so it fails only on data changed outside the API (a discarded opening line, a match row edited by hand); an unexplained posting on the account is not a failure but an outstanding book item |

**E7: A match names a voided entry** (at Step 4) `TRE_RECONCILIATION_MATCH_VOIDED` (BR-TRE-012, BR-TRE-013)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A live match of the statement holds an item whose entry is `VOIDED` (voided while the statement was open, UC-TRE-011 A2), unless (since slice 12e stage 1b, user decision 2026-12-07, conflict #13) the entry's reversal is dated after the month's end or the same match holds that reversal: such a match stays valid. Answers `409` with `params.entries` (their numbers) |
| 2 | Web | Lists the matches to remove (UC-TRE-023) |

**E8: A matched document waits for an outside party** (at Step 4) `TRE_RECONCILIATION_DOCUMENT_PENDING` (BR-TRE-012)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `ReconciliationHolds` (sales) names matched entries of sales pending certification or with their cancellation pending (ADR-0018): their entries may still be reversed by the certifier's answer. Answers `409` with `params.holder` `SALE` and `params.entries` |
| 2 | Web | Says to wait for the certifier and close again |

**E9: Stale version** (at Step 4) `VERSION_CONFLICT`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The statement changed since it was read (a match, an import). Answers `412` with `params.current` |
| 2 | Web | Reloads the figures and asks again |

**E10: Missing `If-Match`** (at Step 3) [api] `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `428` |

**E11: Waited too long for a lock** (at Step 4) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A void of a matched document holds its entry past the lock timeout: `503` with `Retry-After: 1`; nothing changes (after the void the close finds the match voided, E7) |

#### Alternative Flows

**A1: A void and the close at the same moment** (at Step 4) [api] (BR-TRE-013)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The close holds the matched entries `FOR SHARE`; a void locks its entry `FOR NO KEY UPDATE`. Whichever comes first wins: a void first makes the close find the match voided (E7); a close first makes the void find the reconciliation closed (`TRE_ENTRY_RECONCILED`) |

**A2: The month with nothing outstanding** (at Step 6)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Every line and every book item of the month matched: the outstanding totals are 0 and the book balance equals the bank's |

#### API Endpoint

`POST /api/v1/bank-statements/{id}/close`: synchronous. **`If-Match` required** (the statement's version: a close confirms the figures the user saw). `Idempotency-Key` not used: the version makes a repeat harmless (`409` or `412`). Body `{ "closingBalance": <cents> }`.

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "14"`

```json
{ "closingBalance": 1650400 }
```

**Sample Response** `200`, `ETag: "15"`: the statement with `"status": "CERRADO"`, `closingBalance` 1650400, the frozen `bookBalance` and `outstanding`, `difference` 0, `closedAt`, `closedBy`.

**Error codes:** `TRE_STATEMENT_STATUS_INVALID` (409), `TRE_STATEMENT_PREVIOUS_OPEN` (409), `TRE_RECONCILIATION_LINES_INCOMPLETE` (422), `TRE_RECONCILIATION_UNBALANCED` (422), `TRE_RECONCILIATION_MATCH_VOIDED` (409), `TRE_RECONCILIATION_DOCUMENT_PENDING` (409), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `SERVICE_UNAVAILABLE` (503), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-013-01 | Close on screen | A statement the spec imports and matches fully, for the seeded "BAC Monetaria quetzales" | "Cerrar conciliación", the final balance, confirm | The notice; the statement "Conciliado" with its figures | "Importar" and "Conciliar" no longer offered; in `finally` the administrator reopens it (UC-TRE-024) and the spec discards its lines | e2e |
| TC-TRE-013-02 | Close with items outstanding | A first statement: opening 1 000 000 matched with the go-live entry; a deposit in the books not in the bank (+200 000); a cheque in the books not cleared (−150 000); a bank fee not in the books (−4 500); the rest matched | Close with the bank's balance | `200`, `ETag` +1 | `bookBalance` at the month end; `outstanding` `bookDebits` 200000, `bookCredits` 150000, `bankDebits` 4500; `difference` 0; four outstanding items frozen with close number 1; one `audit_event` `bank_statement.close` WARNING with the figures | api |
| TC-TRE-013-03 | The checks (E3 to E6) | A closed statement; one whose previous is open; one with a line missing; a first statement whose opening line is left unmatched while the book's opening is too; a first statement whose opening line the owner role set `DESCARTADA` by SQL | Close each | `409 TRE_STATEMENT_STATUS_INVALID`; `409 TRE_STATEMENT_PREVIOUS_OPEN`; `422 TRE_RECONCILIATION_LINES_INCOMPLETE` with the three figures; the fourth closes (both openings outstanding: the opening line under bank credits, the book's opening under book debits); the fifth `422 TRE_RECONCILIATION_UNBALANCED` with `difference` the opening | Nothing changes for the refusals | api |
| TC-TRE-013-04 | A voided match and a pending sale (E7, E8) | A match of a payment voided since; a match of a cash sale received on the bank account and still `PENDIENTE` (the certifier unreachable) | Close; remove the first match and close; certify the sale and close | `409 TRE_RECONCILIATION_MATCH_VOIDED` with the entry's number; `409 TRE_RECONCILIATION_DOCUMENT_PENDING` with `holder` `SALE`; `200` | | api |
| TC-TRE-013-05 | Versions | A statement at version 7 | `If-Match: "6"`; no header | `412` with `current` 7; `428` | Unchanged | api |
| TC-TRE-013-06 | A void and the close at once (A1) | A statement whose match holds a bank movement | The close and the movement's void (UC-TRE-008) together, many times | Either the close `200` and the void `409 TRE_ENTRY_RECONCILED`, or the void `200` and the close `409 TRE_RECONCILIATION_MATCH_VOIDED` | Never a closed statement with a voided match; no deadlock | api |
| TC-TRE-013-07 | The database keeps the close | An open statement | As the owner role: set `CERRADO` with figures that disagree with its lines and matches; with the previous open; change a frozen figure of a closed one; set `closed_by` to someone else than the updater | The database refuses each | The statement's guard and its commit-time check name the failure | api |
| TC-TRE-013-08 | Tenant isolation and no permission | A statement of tenant A | Close as B; as the auditor | `404 RESOURCE_NOT_FOUND`; `403 AUTH_FORBIDDEN` with `bank.reconcile` | A's statement unchanged | api |
| TC-TRE-013-09 | Every module's void is refused while its item is reconciled (BR-TRE-013; UC-PAY-010 E10, UC-SAL-010 E10, UC-POS-006 E10, UC-JRN-004 E12) | November closed with matches of: a posted supplier payment; a receipt by transfer; a cash deposit of a session still open; a deposit made after a session's close; a manual entry on the bank's ledger account | Void each, each by a person other than its author; then reopen November (UC-TRE-024) and void each again | `409 TRE_ENTRY_RECONCILED` with `bankAccountId`, `statementId`, `year` 2026 and `month` 11 for each; after the reopening `200` for each | After each refusal the document, its entry, its balances and the `RV` counter unchanged (no number taken); after the voids each match names a voided entry and November's close is refused (E7); `bankAccountId` and `statementId` only for a voider with `bank.read`, the month to all (fix round of 10a) | api |
| TC-TRE-013-10 | A reconciled sale is refused before the certifier (UC-SAL-004 E16) | A certified cash sale received on the bank account, matched in November, November closed | Void it as the finance manager; reopen November and void it again | `409 TRE_ENTRY_RECONCILED`; then the void proceeds (`200`) | The simulator counted no `find` and no `cancel` for the refused attempt; the sale `CERTIFICADO` at its version, no `CANCEL` outbox row, no `sale.void_request` | api |
| TC-TRE-013-11 | The database refuses a reconciled void (BR-TRE-013) | An entry matched in a closed statement; another matched in an open one | As the owner role, the void as the ledger writes it (the mirrored reversal, the original `VOIDED`) on each | The first refused naming BR-TRE-013; the second passes the guard (rolled back) | Treasury's guard on `journal_entry` | api |
| TC-TRE-013-12 | The close reads the books at one moment (fix round of 10a, security review LOW-1) | A first statement (opening 300, a line of 1 000) with a deposit of 1 000 unmatched | A second session holds `journal_entry` with a posting of 500 on the bank's ledger account, uncommitted; the close starts, waits for the table, and the session commits | `200`; `bookBalance` 1 500 and outstanding book debits 1 500 | Read in two statements the close answers `TRE_RECONCILIATION_UNBALANCED` (the deliberate break) | api |
| TC-TRE-013-13 | The frozen book balance is the ledger's | A movement voided in the month | Close | `200` | `bookBalance` equals the ledger's balance of the account at the month end (the voided entry and its reversal left out on one side, cancelling on the other) | api |
| TC-TRE-013-14 | A month between an entry and its later reversal ties (user decision 2026-12-07, conflict #13) | A manual entry of 30 000 dated 15 October voided with its reversal on 5 December; November's first statement (a deposit of 1 000 matched) | List November's pending items, close it; in December match the entry with its reversal and close | The entry pending in November; `200` with `bookBalance` 31 000 and `bookDebits` 30 000; both pending in December, matched as one chain, `200` with nothing outstanding | Before slice 12e stage 1b November would not tie (the balance held the entry, the book items neither line) | api |
| TC-TRE-013-15 | A closed month that held the entry outstanding is unchanged (user decision 2026-12-07, conflict #13) | November closed with a manual entry of 30 000 outstanding | Void it with a December reversal; read the report; reopen November and close it again | `200`; the report's book balance, groups and items unchanged, the frozen outstanding rows unchanged; the close `200` with the same figures | The entry is still November's book item | api |
| TC-TRE-013-16 | A match of an open month stays when the reversal falls in a later month, not in the same month (BR-TRE-013, user decision 2026-12-07, conflict #13) | A manual entry matched in open November; another matched in BAC's open November | Void the first with a December reversal, close November, read December's pending items, close December; void the second with a November reversal, close BAC's November, remove the match, match the entry alone with the line, match it with its reversal, close | `200`, `200`, the reversal alone pending (-30 000), `200`; `200`, `409 TRE_RECONCILIATION_MATCH_VOIDED`, `200`, `422 TRE_MATCH_ITEM_INVALID` `VOIDED`, `201`, `200` | The month closes with the match of an entry voided later | api |
| TC-TRE-013-18 | A reconciled document of every module voided across its closed month (BR-TRE-013, BR-TRE-011, BR-JRN-019; user decision 2026-12-08, conflict #14) | In November: a supplier payment, a receipt by transfer, a closed session's deposit, a bank movement, a named customer's cash sale into the bank account and a card settlement from its payout line, each matched in November's statement, which is closed; then 3 December with November closed | Void each, as another person with each void's permission; import December's statement | Each `200`, except the sale's, `409 JRN_PERIOD_CLOSED` with `month` 11 (its month is closed, UC-SAL-004 E7, though its void window runs to 31 December; the sale stays `CERTIFICADO`); each other entry `VOIDED` with a reversal dated 03/12; November's statement `CERRADO` with its six matches `ACTIVA`; December's unmatched book items are exactly the five reversals, each naming its original | The card settlement's agreement accepts the closed statement's match (`V20261209000800`); its claim released | api (`integrations`) |
| TC-TRE-013-17 | A closed month's match holds a void only when the reversal would fall in it (BR-TRE-013, user decision 2026-12-07, conflict #13) | A manual entry matched in November, November closed | As the owner role, the void as the ledger writes it with a November and with a December reversal; then the application's void with no date, with 25 November, with 3 December; reopen November and close it again | The database refuses the first (BR-TRE-013) and passes the second; `409 TRE_ENTRY_RECONCILED` twice, then `200`; the statement `CERRADO` and its match `ACTIVA`; the close `200` | `bank_statement_close_verify` accepts the match | api |

**Where these tests live.** A test reaches no module above its own (`ModuleDependencyTest`), so the cases that involve the documents of `purchasing` and `sales` (TC-TRE-011-02, TC-TRE-013-04, TC-TRE-013-09, TC-TRE-013-10, TC-TRE-013-18, TC-TRE-022-02) run in `integrations`, the lowest module above both, as the cash-session tests do; the others run in `treasury`.
