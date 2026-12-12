### UC-TRE-009: Import a bank statement

**Goal:** The treasurer brings the bank's movements of a month for one bank account into the system, from the bank's CSV file or typed in, without importing any line twice.

**Description:** Creates the month's statement of the bank account, or appends to it while it is `ABIERTO` (BR-TRE-009). **How the file travels** (Claude's choice for the user): the browser reads the CSV file, applies the bank account's column mapping, shows a preview of every line with its errors, and sends the lines as JSON (dates ISO, amounts as integer cents built from the decimal text, never through a floating-point number). Reasons: the server never parses an untrusted spreadsheet format (encodings, separators, formula cells), every line is validated with a field error on its own path (`lines[12].date`), no file storage is needed (the presigned upload of `API_CONVENTIONS.md`, section 10, is not built, and the file would be kept for nobody: the lines are the record), and a request holds at most 3 000 lines under the 1 MB JSON limit, more than a month of the company's busiest account. A larger file is split by dates into separate files, each imported on its own, never one day split across two: the dedupe key counts a line's occurrence within one request (BR-TRE-010), so equal lines of one day sent in two requests would be taken as duplicates. For the same reason a genuine second line equal to one already imported (same date, amount and reference: a second Q45 fee of the day typed later) cannot be appended alone: it is refused as a duplicate (E5) or skipped (A3), and the month does not close until it is in (E5 of UC-TRE-013, `TRE_RECONCILIATION_LINES_INCOMPLETE`); the way out is to discard the first line and import the day's lines together, or to give the later line a distinct reference. The web refuses a file over 3 000 lines, or whose request would pass 960 000 bytes (3 000 lines at the field maximums with accented text do not fit 1 MB; a typical bank export is about 150 bytes a line), with the advice to split it by dates. The file is not kept: its name, its SHA-256 (computed by the browser, informational) and its line count go into the audit event. **The column mapping** is part of this use case, not its own (Claude's choice): the body of a CSV import carries the mapping it used (`format`), and a successful import saves it as the bank account's (one row per bank account, `bank_statement_format`), which UC-TRE-002 returns as `statementFormat` so the next import starts from it; no endpoint writes it alone. A line already imported for the bank account is a duplicate (BR-TRE-010): the request is refused naming them, or, when it asks to skip them, the others are imported and the skipped ones are named. The account's first statement takes the bank's opening balance (`openingBalance`), kept as a line `SALDO_INICIAL` to be matched with the book's opening (go-live note in "Entities"); a later month needs the previous month's statement and opens at its closing balance. The first statement of an account marks it as having movements (BR-TRE-008: its ledger account never changes afterwards).

| Field | Value |
|---|---|
| Primary Actor | Treasurer |
| Trigger | "Importar estado de cuenta" on the statements list or on a bank account's page; picks the month and a CSV file (or "Digitar líneas"), checks the preview, "Importar" |

**Preconditions:** Permissions `bank.read` and `bank.reconcile`. The statement of that month is `ABIERTO` or does not exist.

**Postconditions (Success):** The statement `ABIERTO` (created, or `version` one higher), with the new lines `PENDIENTE` in a new batch; on a CSV import, the bank account's mapping saved; on the account's first statement, a `SALDO_INICIAL` line and the account's `has_movements`; an `audit_event` `bank_statement.import` (INFO) with the bank account, the month, the source (`CSV` or `MANUAL`), the file's name and SHA-256, the lines imported and skipped, and their total.

**Rules:** BR-TRE-009, BR-TRE-010, BR-TRE-002, BR-TRE-008, BR-APR-005

**Prototype:** "Cargar estado de cuenta" (`reconciliation` L5336), a button with no handler: the sketch, designed here.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Importar estado de cuenta": the bank account (the page's when opened from one), the month (the month after the account's latest statement by default), "Archivo CSV" or "Digitar líneas". For a file: picks it; the dialog applies the account's saved mapping (or asks for one: the columns of the date, description, reference, and either debit and credit or one signed amount, and optionally the balance; the date format `DD/MM/YYYY` by default; the decimal separator; the rows to skip at the top) and shows the preview: each line's date, description, reference, amount and balance, the lines outside the month and those that do not parse marked, the count and the total. For the account's first statement it asks for the opening balance. The user clicks "Importar" |
| 2 | Web | Sends `POST /api/v1/bank-accounts/{id}/statements` with the body and an `Idempotency-Key` |
| 3 | System | Validates the body (types, limits, each line's date within the month, amounts not zero, the mapping's shape; unknown fields refused) |
| 4 | System | In one transaction: the bank account (E11: inactive and never with a movement, refused) read `FOR SHARE` (`FOR NO KEY UPDATE` when it has no movements yet, to set `has_movements`, and, since stage 2, when the import creates the month's statement, so two imports creating the account's first statements of different months serialise); finds the account's statements: none (the first: `openingBalance` required), or the month's (locked `FOR NO KEY UPDATE`; it must be `ABIERTO`, E4), or none for the month (the previous month's must exist, E7, and the month may not be before the first, E8). Computes each line's dedupe key (BR-TRE-010) and looks for duplicates among the account's live lines (E5, A3); checks each running balance when every line carries one (E6) |
| 5 | System | Creates the statement when new (with the `SALDO_INICIAL` line on the account's first, when the opening is not zero) or raises its version; inserts the lines in a new batch, numbered in the request's order; saves the mapping on a CSV import; inserts the `audit_event` |
| 6 | System | Answers `201` (statement created) or `200` (lines appended) with the statement's shape, `Location: /api/v1/bank-statements/{id}`, `ETag`, and `import: { batch, imported, skipped: [indexes] }` |
| 7 | Web | Shows "Se importaron {n} líneas al estado de cuenta de {mes}." and opens the statement (UC-TRE-019) |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `bank.reconcile` |
| 2 | Web | A user without it sees no "Importar estado de cuenta" |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-TRE-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Every field error in one answer: `REQUIRED` (`year`, `month`, `source`, `lines`, `lines[n].date`, `lines[n].amount`; `fileName` and `format` for `CSV`), `INVALID_FORMAT` (a date; an amount that is not an integer; `fileSha256` not 64 hexadecimal characters), `OUT_OF_RANGE` (`month` outside 1 to 12; `year` before 2026 or a month after the current one; `lines` over 3 000, or empty for a `CSV` import (`params.min` 1; a `MANUAL` import may have none, A5); `lines[n].date` outside the month; `lines[n].amount` 0 or beyond ±1 000 000 000 000; `lines[n].balance` beyond ±100 000 000 000 000; `openingBalance` beyond the same), `TOO_LONG` (`lines[n].description` over 200, `lines[n].reference` over 40, `fileName` over 200), `NOT_ALLOWED_VALUE` (`source` outside `CSV`, `MANUAL`; a `format` member outside its set), `UNKNOWN_FIELD` (`format` or `fileName` on a `MANUAL` import, `status`, `kind`, or an unknown field). A text holding a control character other than a tab: `INVALID_FORMAT` |
| 2 | Web | The preview marks the same lines before anything is sent |

**E3: Bank account not found** (at Step 4) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The id does not exist, belongs to another tenant, or is not a UUID. Answers `404`. An inactive bank account with movements takes statements (its last months still reconcile); one that never had a movement is refused (E11) |

**E4: The month is closed** (at Step 4) `TRE_STATEMENT_STATUS_INVALID` (BR-TRE-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The month's statement is `CERRADO`. Answers `409` with `params.status`; nothing is imported |
| 2 | Web | Says the month's reconciliation is closed and, for a holder of `bank.approve`, that it can be reopened (UC-TRE-024) |

**E5: Lines already imported** (at Step 4) `TRE_STATEMENT_LINE_DUPLICATE` (BR-TRE-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Lines of the request have the key of a live line of the bank account and `skipDuplicates` is not true. Answers `409` with `params.indexes` (in `lines`, from 0) and `params.count`; nothing is imported |
| 2 | Web | Marks those lines in the preview "Ya importada" and offers "Omitir las ya importadas e importar las demás" (A3) |

**E6: The running balances do not follow** (at Step 4) `TRE_STATEMENT_BALANCE_CHAIN` (BR-TRE-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Every line carries `balance` and one, from the second on, is not the line before's balance plus its own amount. Answers `422` with `params.index`, `params.expected` and `params.balance`. Lines with no balance, or some with and some without, are not checked |
| 2 | Web | Says the mapping is probably wrong (a debit read as a credit, a column swapped) and keeps the dialog |

**E7: The previous month is missing** (at Step 4) `TRE_STATEMENT_PREVIOUS_MISSING` (BR-TRE-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The bank account has statements, none for the month asked nor for the month before it, and the month is after its first. Answers `409` with the missing `year` and `month` |

**E8: Before the account's first statement** (at Step 4) [api] `TRE_STATEMENT_BEFORE_FIRST` (BR-TRE-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The month is before the bank account's first live statement. Answers `409` with that statement's `year` and `month` |

**E9: Missing, replayed or reused key** (at Step 2) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-TRE-003 E5: the same key and body answer the stored `201` or `200` again, with no second batch |

**E10: Waited too long for a lock** (at Step 4) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another writer of the statement (a match, a close) holds it past the lock timeout: `503` with `Retry-After: 1`; nothing is imported |

**E11: An inactive bank account that never had a movement** (at Step 4) [api] `TRE_BANK_ACCOUNT_INACTIVE` (BR-TRE-008)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The bank account is inactive and has no movements: it takes no statement, since its first statement would have to mark it as having movements (BR-TRE-008, which marks only an active account) and an unmarked account's ledger account could still change under its reconciliation. Answers `409`; nothing is imported. Added with stage 2 (2026-11-26, the user's decision on stage 1's follow-ups), replacing stage 1's "a live statement keeps the ledger account of an unmarked account" (UC-TRE-004 E6 means movements only again; the database refuses such a statement too, `bank_statement_guard`) |
| 2 | Web | Says to activate the account first |

#### Alternative Flows

**A1: Lines typed in** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Chooses "Digitar líneas" and types each line: date, description, reference, "Crédito" or "Débito" and the amount |
| 2 | Web | Sends `source` `MANUAL`, no `format`, no `fileName` |

**A2: More lines for the same month** (at Step 4) (BR-TRE-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The month's statement exists and is `ABIERTO`: the lines go into a new batch of it; the answer is `200`. On the account's first statement an `openingBalance` sent again while its `SALDO_INICIAL` line is unmatched replaces it: the old line `DESCARTADA` (reason "Saldo inicial corregido"), a new one in the batch; once that line is matched, `openingBalance` is refused with `NOT_ALLOWED_VALUE`. On a later month `openingBalance` is `UNKNOWN_FIELD` |

**A3: Skip the duplicates** (at Step 4) (BR-TRE-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends the same lines with `skipDuplicates: true` (and a new `Idempotency-Key`: another request) |
| 2 | System | Imports the lines that are not duplicates and answers their count, with `import.skipped` the indexes left out; a request whose every line is a duplicate answers `200` with `imported` 0 and writes no batch, only the `audit_event` |

**A4: An overlapping export** (at Step 4) (BR-TRE-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A file from the 1st to the 20th was imported, then one from the 1st to the 31st: with `skipDuplicates` the lines up to the 20th are found again (same date, amount, reference and occurrence) and only the rest is imported. Two equal fees of one day are two lines in both files (occurrences 1 and 2) |

**A5: A month with no movement in the bank** (at Step 4) (BR-TRE-009 as revised, slice 13b stage 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Types the month in with no lines (`source` `MANUAL`, `lines` `[]`): the bank shows nothing, while the books may (a cheque not yet cashed). On screen (since stage 4): "Sin movimientos en el mes" under the typed lines, which sends none of them (TC-TRE-009-15) |
| 2 | System | Creates the month's statement with no line (`201`, `import.batch` null, `imported` 0; its audit event `bank_statement.import` with `lines` 0); on a month that has its statement it changes nothing (`200`, `imported` 0). The statement opens at the previous month's close, or at the account's opening for its first statement, whose opening line is written as in the main flow |
| 3 | User | Closes it at the same balance (UC-TRE-013), its book items outstanding: the month's check 2 passes (BR-PER-008). Closed at another balance it is refused (UC-TRE-013 E5: its lines do not reach the balance); a mistaken empty statement is discarded whole (UC-TRE-025) |

#### API Endpoint

`POST /api/v1/bank-accounts/{id}/statements`: synchronous. **`Idempotency-Key` required** (a create). No `If-Match` (it creates or appends; the statement is locked, and the dedupe key makes a repeat harmless). Body: `year`, `month`, `source` (`CSV`, `MANUAL`), `fileName` and `fileSha256` (`CSV` only; the SHA-256 optional), `format` (`CSV` only: `{ "dateColumn", "descriptionColumn", "referenceColumn", "amountColumn" | ("debitColumn", "creditColumn"), "balanceColumn", "dateFormat" (`DD/MM/YYYY`, `D/M/YYYY`, `YYYY-MM-DD`, `DD-MM-YYYY`, `MM/DD/YYYY`), "decimalSeparator" (`.`, `,`), "skipRows" (0 to 50), "headerRow" (boolean), "debitPositive" (boolean: a signed amount whose debits come positive) }`, columns 1 to 100 by position), `openingBalance` (the account's first statement only), `skipDuplicates` (default `false`), `lines` (1 to 3 000, each `{ "date", "description", "reference", "amount", "balance" }`, `description`, `reference` and `balance` optional, texts trimmed).

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "year": 2026, "month": 11, "source": "CSV", "fileName": "BI-noviembre.csv",
  "fileSha256": "9f2c1b0d4e8a7c6b5a4f3e2d1c0b9a8f7e6d5c4b3a2f1e0d9c8b7a6f5e4d3c2b",
  "format": { "dateColumn": 1, "descriptionColumn": 2, "referenceColumn": 3, "debitColumn": 4, "creditColumn": 5,
              "balanceColumn": 6, "dateFormat": "DD/MM/YYYY", "decimalSeparator": ".", "skipRows": 0, "headerRow": true },
  "lines": [ { "date": "2026-11-03", "description": "DEPOSITO EFECTIVO", "reference": "778812", "amount": 500000, "balance": 2500000 },
             { "date": "2026-11-05", "description": "CHEQUE PAGADO", "reference": "000123", "amount": -849600, "balance": 1650400 } ] }
```

**Sample Response** `201`, `Location: /api/v1/bank-statements/{id}`, `ETag: "1"`

```json
{ "id": "0193e2a0-1c00-7a10-8c01-000000000s01", "version": 1, "bankAccount": { "id": "…", "name": "BI Monetaria principal", "bankName": "Banco Industrial", "active": true },
  "year": 2026, "month": 11, "status": "ABIERTO", "openingBalance": null, "linesTotal": -349600, "lineCount": 2, "unmatchedCount": 2,
  "discardedCount": 0, "closingBalance": null, "bookBalance": 1650400,
  "outstanding": { "bookDebits": 500000, "bookCredits": 849600, "bankCredits": 500000, "bankDebits": 849600 }, "lastBalance": 1650400, "difference": null,
  "previous": { "id": "…", "year": 2026, "month": 10, "status": "ABIERTO" }, "canMatch": false,
  "closedAt": null, "closedBy": null, "closedByName": null, "reopenings": [],
  "import": { "batch": 1, "imported": 2, "skipped": [] } }
```

**Error codes:** `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `TRE_BANK_ACCOUNT_INACTIVE` (409), `TRE_STATEMENT_STATUS_INVALID` (409), `TRE_STATEMENT_LINE_DUPLICATE` (409), `TRE_STATEMENT_BALANCE_CHAIN` (422), `TRE_STATEMENT_PREVIOUS_MISSING` (409), `TRE_STATEMENT_BEFORE_FIRST` (409), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-009-01 | Import a CSV on screen | The treasurer; the seeded "BAC Monetaria quetzales" of the first demo company with no live statement; a CSV fixture of 5 lines with debit and credit columns | "Importar estado de cuenta", the file, map the columns, the opening balance, "Importar" | The preview shows 5 lines and the total; the notice; the statement's page with 6 lines (the opening one first) | A second import of the same file offers "Omitir las ya importadas" and then imports 0; the mapping is proposed on the next import; in `finally` the lines are discarded (UC-TRE-025), so the account has no live statement again | e2e |
| TC-TRE-009-02 | The first statement, its opening line and the freeze | A bank account without movements | The sample with `openingBalance` 2 000 000 | `201`, `Location`, `ETag: "1"` | `ABIERTO`; three lines: the `SALDO_INICIAL` of 2000000 dated the 1st, then the two in order with `batch` 1 and `position` 1 and 2; `linesTotal` −349600; `openingBalance` 2000000; the account's `hasMovements` true (UC-TRE-004 then refuses a new ledger account with `409 TRE_BANK_ACCOUNT_HAS_MOVEMENTS`); the mapping saved and returned by `GET /bank-accounts/{id}` as `statementFormat`; one `audit_event` `bank_statement.import` with source, file name, SHA-256, 2 imported, 0 skipped, the total | api |
| TC-TRE-009-03 | Append, then the next month | The statement of November with one batch | Another import of November; an import of December; an import of February 2027 (no January) | `200` with `batch` 2; `201` for December with `previous` November and `openingBalance` `null` (November open); `409 TRE_STATEMENT_PREVIOUS_MISSING` with `year` 2027 and `month` 1 | December has no `SALDO_INICIAL` line; `openingBalance` on December is `UNKNOWN_FIELD` | api |
| TC-TRE-009-04 | Duplicates (BR-TRE-010) | November imported with two equal fees of −4500 on the 30th, no reference | The same file again; with `skipDuplicates`; a file with three equal fees of that day; a file with the first fee's reference `"00 123"` and the stored `"123"` | `409 TRE_STATEMENT_LINE_DUPLICATE` with `indexes` and `count`; `200` with `imported` 0 and every index in `skipped`; `200` with one imported (the third occurrence); the reference variant is a duplicate | A discarded line no longer counts (its file imports again); another bank account's identical line is not a duplicate; as the owner role, a second live line with the same key is refused by the unique index | api |
| TC-TRE-009-05 | Validation | none | Each missing field; `month` 13; a month after today; a line dated in another month; amount 0; amount 12.5; 3 001 lines; a `CSV` import with no line (since 13b a `MANUAL` one may have none, TC-TRE-009-14); a 201-character description; `format` on a `MANUAL` import; `"status": "CERRADO"`; a description with a control character | `400 VALIDATION_FAILED` each | Each field error on its path (`lines[n].date` …), every error in one answer; nothing saved | api |
| TC-TRE-009-06 | Running balances | Lines with balances, the second off by 100 | Import | `422 TRE_STATEMENT_BALANCE_CHAIN` with `index` 1, `expected`, `balance` | Lines where only some carry a balance are not checked and import | api |
| TC-TRE-009-07 | A closed month, before the first, the opening corrected | November `CERRADO`; the account's first statement October | Import into November; into September; on October (open, its opening line unmatched) `openingBalance` again; then with the opening line matched | `409 TRE_STATEMENT_STATUS_INVALID` with `status` `CERRADO`; `409 TRE_STATEMENT_BEFORE_FIRST` with October; `200` with the old opening line `DESCARTADA` and a new one; `400` with `NOT_ALLOWED_VALUE` on `openingBalance` | Nothing imported by the refusals | api |
| TC-TRE-009-08 | Idempotent replay | none | The same key and body twice; the same key with another body | The stored answer twice, one batch; `422 IDEMPOTENCY_KEY_REUSED` | One `audit_event` | api |
| TC-TRE-009-09 | Tenant isolation and no permission | Tenants A and B | As B, an import on A's bank account; as the auditor (`bank.read` only) | `404 RESOURCE_NOT_FOUND`; `403 AUTH_FORBIDDEN` with `bank.reconcile` | Nothing saved in A | api |
| TC-TRE-009-10 | Two imports at once | November open | Two imports of the same new lines at once, both with `skipDuplicates` | Both `200`; one holds the lines, the other `imported` 0 | No line twice; batches 2 and (when it wrote one) 3 | api |
| TC-TRE-009-11 | An inactive bank account that never had a movement (E11; stage 2) | An inactive bank account without movements; an active one deactivated after a movement | Import into each | `409 TRE_BANK_ACCOUNT_INACTIVE`; `201` | Nothing written by the refusal, the account still unmarked and its ledger account changeable (UC-TRE-004); as the owner role a statement of an unmarked account, active or not, is refused naming BR-TRE-008 | api |
| TC-TRE-009-12 | Two first statements at once (stage 2) | An active bank account with a movement and no statement | Two imports at once, of November and of December, each with an opening balance, several times | One `201`, the other `409 TRE_STATEMENT_BEFORE_FIRST` (November after December) or `400` with `UNKNOWN_FIELD` on `openingBalance` (December after November) | Never a `500`; one first statement | api |
| TC-TRE-009-14 | A month with no movement in the bank (A5; slice 13b stage 3) | November reconciled and closed; a cheque of December the bank has not cashed | Import December `MANUAL` with `lines` `[]`, twice; close it at November's balance; reopen; close at another balance; discard it | `201` with `import.batch` null and `imported` 0; `200` with `imported` 0; `200` `CERRADO`; `422 TRE_RECONCILIATION_LINES_INCOMPLETE`; `200` `DESCARTADO` | No line; one import event; the statement's version unchanged by the second import; the close's `linesTotal` 0, `bookBalance` with the cheque, `outstanding.bookCredits` the cheque and `difference` 0; December's check `TRE_RECONCILIATIONS_OPEN` counts 1, then 0 once closed, then 1 again once discarded | api |
| TC-TRE-009-15 | A month with no movement on screen (A5; slice 13b stage 4) | No live statement on the account | "Importar estado de cuenta", "Digitar líneas", the opening balance, "Sin movimientos en el mes" (the blank typed row not sent) | "Estado de cuenta de {mes} registrado sin movimientos."; the statement `Abierto` with its opening line only | Discarded afterwards | e2e |
| TC-TRE-009-13 | A first import and the account's deactivation at once (E11; owed from stage 2) | An active bank account without movements or statement | Its first import and its deactivation at once, several times | The import `201` (the deactivation `200`, or `412` on the version the mark moved) or `409 TRE_BANK_ACCOUNT_INACTIVE` (the deactivation `200`) | Never a `500`; a statement exactly when the account is marked | api |
