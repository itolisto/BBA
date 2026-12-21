### UC-ASO-065: Confirm HR's return: copy, hash and validate it cell by cell

**Goal:** Take the file HR returned for a sent lot, keep the server's own copy with its hash, and validate it against the lot's rows, so a clean return can be applied.

**Description:** The second call of an upload (UC-ASO-074 asks). `POST /api/v1/association/deduction-lots/{id}/returns` with `Idempotency-Key` (required) and the body `{uploadId, payrollEntryReference, payrollEntryDate, payrollEntryTotal}`: the payroll entry's reference (1 to 80 characters, a single line), date (`YYYY-MM-DD`) and total (cents, 0 or more). No `If-Match`: a return does not change the lot (a lot may take several returns, and only the last is applied, BR-ASO-026). The caller needs `association_lot.create`. The lot must be `ENVIADO` with no cancellation waiting. **The file:** in the lot's first transaction the confirm locks the lot `FOR SHARE`, checks its state and attaches the client's upload (`FileStorage.attach`, purpose `association-lot-return`, part `retorno`); **outside any transaction** it streams the upload's bytes through its presigned link into a temporary file, **bounded to 12 MB and to a wall-clock deadline**, computing their SHA-256 while it copies, and stores that file as the server's own copy (`FileStorage.put`, part `retorno-copia`, owned by the lot, no link held by any client; the client keeps its `PUT` link until it expires and could overwrite its own object after the hash was taken, so the return names the copy and the database accepts only the copy's part); then the client's upload is released. **The reading:** the XLSX is read from the copy with `platform.api.xlsx`'s reader: one sheet `Descuentos`, the headers of UC-ASO-061 unchanged on row 5, values only (a formula or an error cell is refused), no column past J. **Per row**, columns A to H are those the lot sent (row for row, by lot and loan); the deducted amount (column I, quetzales with at most two decimals, converted to cents) is present (0 is allowed), not negative and at most the requested amount (column H); when it is less, column J holds a reason of 3 to 300 characters; a reason is at most 300 characters. Every loan of the lot has one row and no loan twice. **The errors** are `{cell, code}` (the cell as `I12`, or null for a whole-file code): `NOT_XLSX`, `NO_SHEET`, `HEADERS_CHANGED`, `EXTRA_COLUMN`, `TOO_MANY_ROWS`, `ROW_CHANGED` (a column A to H differs), `LOAN_UNKNOWN`, `LOAN_MISSING`, `LOAN_DUPLICATE`, `DEDUCTED_MISSING`, `NOT_A_NUMBER`, `NEGATIVE`, `OVER_REQUESTED`, `FORMULA`, `CELL_ERROR`, `REASON_REQUIRED`, `REASON_TOO_LONG`. **A file with errors is kept**: the return row is written with its error list (the first 50 in the answer, the count whole) and the answer is `422 ASO_LOT_RETURN_INVALID` with `params.returnId`, `params.cells` and `params.count`; the lot is not changed and a new upload follows. **A clean file** is checked against the entry: the date is not after today (in Guatemala), not before the lot's month and not before the last movement of each loan (`ASO_PAYMENT_DATE_BACKWARDS`, `params.loanId`, `params.lastOn`); the reference is used by no live payment of any loan of the lot and is no applied lot's (`ASO_PAYMENT_REFERENCE_DUPLICATE`, `params.loanId` or `params.lot`; compared without case and with spaces collapsed); the file's SHA-256 is no applied lot's (`ASO_LOT_FILE_ALREADY_APPLIED`, `params.lot`); and the rows' deducted amounts **sum to the entry's total** (`ASO_LOT_TOTAL_MISMATCH`, `params.expected` the entry's, `params.actual` the rows'). These refuse and write nothing. A clean return is written whole: the copy's file, its hash, the entry's reference, date and total, the parsed deductions per loan. The audit event is `association_lot.return` (INFO: the lot's number, the hash, the entry's reference, date and total, the error count, never a cell's content) with a log row. The answer is `201` with `ReturnResponse`. A store that does not answer is `503 SERVICE_UNAVAILABLE`.

| Field | Value |
|---|---|
| Primary Actor | Association operator (`association_lot.create`) |
| Trigger | "Subir retorno" on a sent lot, the file sent, the payroll entry's data typed |

**Preconditions:** Permission `association_lot.create`; the lot is `ENVIADO` with no cancellation waiting; the upload was asked by this person for this lot.

**Postconditions (Success):** One `association_lot_return` row (clean, or unclean with its error list), naming the server's copy and its SHA-256; the client's upload released; `association_lot.return` in the audit and the log. The lot is unchanged.

**Rules:** BR-ASO-025, BR-ASO-029

**Prototype:** V338's association layer (`ASOC338` L41752-41865, HR's return and its validation; the list `docs/decisions/lists/v338/T-ASOC.md`, "S5: Collections (HR lots, payments, exceptions)"): ported with the deliberate changes of the list's notes (the file is the company's file store; the server keeps its own copy and its hash).

**Counts:** none (an action on one lot).

**Implementation Status:** Backend built (S5 stage B, 2026-12-20): controller, service, api tests `TC-ASO-065-*` (the db and e2e rows are `AssociationCollectionsDatabaseTest` and the web stage). The upload's first bytes are sniffed at the attach (`platform` `FileSignatures` knows the ZIP header of an XLSX since this stage): a file that is no ZIP is `FILE_TYPE_NOT_ALLOWED`, and `NOT_XLSX` is a ZIP that is no workbook. The database's return guard also holds a reason's shape (one line, trimmed) for a deduction below the request. Web screen built (T-ASOC S5, 2026-12-20); its e2e cases are written and not yet run (web pending until the gate). The month check (BR-ASO-029, 2026-12-21: strict month, recording refused too) is built with its api test.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `POST /api/v1/association/deduction-lots/{id}/returns` with `Idempotency-Key` and the body |
| 2 | System | System runs the checks of "Every authenticated request" and validates the body |
| 3 | System | First transaction, **no lock** (`attach` reads the object back from the store, and a lock must not wait on the network): checks that the lot is `ENVIADO` with no cancellation waiting and the entry's date |
| 4 | System | Attaches the client's upload (`FileStorage.attach`) and commits; the upload is spent from here on |
| 5 | System | Outside any transaction, streams the upload through its presigned link into a temporary file (12 MB, a deadline) while computing the SHA-256, and stores the server's own copy (`FileStorage.put`, part `retorno-copia`) |
| 6 | System | Reads the XLSX from the copy and validates every cell against the lot's rows |
| 7 | System | Second transaction: locks the lot `FOR SHARE` again and repeats the state check; reads the loans unlocked (their standing cannot move while the lot is open); checks the date, the references, the hash and the total |
| 8 | System | Inserts the return (clean, or with its errors), releases the client's upload, writes the log row and the audit event |
| 9 | System | Answers `201` with the return, or `422 ASO_LOT_RETURN_INVALID` for a return with errors |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `association_lot.create` |

**E2: Not an association** (at Step 2) `ASO_NOT_ENABLED` (BR-ASO-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` (the administrator is refused alike) |

**E3: Not found, invalid body or key** (at Step 2) `RESOURCE_NOT_FOUND, VALIDATION_FAILED, IDEMPOTENCY_KEY_REUSED` (BR-ASO-025)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404` (no such lot, another company's); `400` with `fieldErrors` (`uploadId` not a UUID or missing (`REQUIRED`, `INVALID_FORMAT`), `payrollEntryReference` missing, empty, over 80 or with a control character, `payrollEntryDate` malformed (`INVALID_FORMAT`), after today or before the lot's month (`OUT_OF_RANGE`), `payrollEntryTotal` missing, negative or not an integer, an unknown field); no key: `400`; the same key with another body: `422 IDEMPOTENCY_KEY_REUSED` |

**E4: The sending is not recorded** (at Step 3) `ASO_LOT_NOT_SENT` (BR-ASO-024, BR-ASO-025)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.status` `EMITIDO`; nothing is attached |

**E5: The lot cannot take a return** (at Step 3) `ASO_LOT_STATUS_INVALID` (BR-ASO-025, BR-ASO-027)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.status`, `params.action` `RETURN` and, with a cancellation waiting, `params.reason` `CANCEL_PENDING`; nothing is attached |

**E6: The upload cannot be used** (at Step 4) `FILE_UPLOAD_NOT_FOUND, FILE_NOT_UPLOADED` (BR-ASO-025)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422 FILE_UPLOAD_NOT_FOUND`: the `uploadId` is unknown, another company's, another lot's, asked by another person, expired, or already attached or released; `422 FILE_NOT_UPLOADED` with `params.part` `retorno`: the file was never sent (or the store refused it) and is deleted at once; nothing changes |

**E7: Bytes that are not what was declared** (at Step 4) `FILE_TYPE_NOT_ALLOWED, FILE_TOO_LARGE` (BR-ASO-025)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The first bytes are not an XLSX's: `422 FILE_TYPE_NOT_ALLOWED` with `params.part` and `params.allowed`; larger than declared or than 12 000 000 bytes: `422 FILE_TOO_LARGE` with `params.part` and `params.max`; the object is deleted at once, nothing is attached |

**E8: The file has errors** (at Step 6) `ASO_LOT_RETURN_INVALID` (BR-ASO-025)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.returnId`, `params.cells` (up to 50 `{cell, code}`) and `params.count` (all of them): the return is kept with its list so the lot's screen shows it; the lot is unchanged and the upload spent; the client asks for a new one |

**E9: The date goes backwards** (at Step 7) `ASO_PAYMENT_DATE_BACKWARDS` (BR-ASO-022, BR-ASO-025)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.loanId` (the first loan in the lot's order) and `params.lastOn`: the entry's date is before that loan's last movement; nothing is written |

**E10: A reference already used** (at Step 7) `ASO_PAYMENT_REFERENCE_DUPLICATE` (BR-ASO-022, BR-ASO-025)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.loanId` (a loan of the lot holds a live payment with this reference) or `params.lot` (an applied lot carries it); nothing is written |

**E11: The file was applied already** (at Step 7) `ASO_LOT_FILE_ALREADY_APPLIED` (BR-ASO-026)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.lot` (the number of the applied lot whose file has the same SHA-256); nothing is written |

**E12: The total is not the rows' sum** (at Step 7) `ASO_LOT_TOTAL_MISMATCH` (BR-ASO-025)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.expected` (the entry's total) and `params.actual` (the rows' sum, cents); nothing is written |

**E13: The store does not answer** (at Step 5) `SERVICE_UNAVAILABLE` (BR-ASO-025)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `503` with `Retry-After: 5`; nothing is written; an upload attached before the failure is released |

**E14: The month is not open** (at Step 3, with the date's other checks, before the file is read) `JRN_PERIOD_CLOSED, JRN_PERIOD_MISSING, JRN_PERIOD_FUTURE` (BR-ASO-029)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The payroll entry's date falls in a closed month, one with no period or one not yet started (the entry's date is the lot's posting date): System answers `409` with `params.year` and `params.month`, read through the ledger's period (`Postings.checkPeriod`, strict): a month the ledger does not take is refused where it is recorded, so nothing waits in the posting queue for good (the user, 2026-12-21; Open conflict #61); nothing is written |

#### Alternative Flows

**A1: Several returns** (after Step 8) (BR-ASO-026)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A lot may take several returns; the last one in time is the one UC-ASO-066 applies, and only if it is clean |

**A2: A repeated request** (after Step 9) (BR-ASO-025)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The same `Idempotency-Key` and body answer the first result; the upload is spent and is not confirmed twice |


#### API Endpoint

`POST /api/v1/association/deduction-lots/{id}/returns`: synchronous. Body `{uploadId, payrollEntryReference, payrollEntryDate, payrollEntryTotal}`. `Idempotency-Key` required; no `If-Match`. Answers `201` with `ReturnResponse`, or `422 ASO_LOT_RETURN_INVALID` for a return that is kept with its errors. Writes the audit event `association_lot.return` (INFO).

**Sample Request**

```json
{ "uploadId": "0193d0a0-2b00-7a10-8c01-0000000000u2", "payrollEntryReference": "POL-2026-1240", "payrollEntryDate": "2026-12-28", "payrollEntryTotal": 449000 }
```

**Sample Response** `201`

```json
{ "id": "0193d0a0-6c00-7a10-8c01-000000000701", "lotId": "0193d0a0-6b00-7a10-8c01-000000000601", "sha256": "9f2c…e1", "payrollEntryReference": "POL-2026-1240",
  "payrollEntryDate": "2026-12-28", "payrollEntryTotal": 449000, "actualTotal": 449000, "errorCount": 0, "errors": [], "clean": true, "last": true,
  "createdAt": "2026-12-28T16:00:00Z", "createdBy": "0193d0a0-0000-7000-8000-0000000000a1" }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `ASO_NOT_ENABLED` (409), `RESOURCE_NOT_FOUND` (404), `VALIDATION_FAILED` (400), `IDEMPOTENCY_KEY_REUSED` (422), `ASO_LOT_NOT_SENT` (409), `ASO_LOT_STATUS_INVALID` (409), `FILE_UPLOAD_NOT_FOUND` (422), `FILE_NOT_UPLOADED` (422), `FILE_TYPE_NOT_ALLOWED` (422), `FILE_TOO_LARGE` (422), `ASO_LOT_RETURN_INVALID` (422), `ASO_PAYMENT_DATE_BACKWARDS` (422), `ASO_PAYMENT_REFERENCE_DUPLICATE` (409), `ASO_LOT_FILE_ALREADY_APPLIED` (409), `ASO_LOT_TOTAL_MISMATCH` (422), `SERVICE_UNAVAILABLE` (503), `JRN_PERIOD_CLOSED` (409), `JRN_PERIOD_MISSING` (409), `JRN_PERIOD_FUTURE` (409).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ASO-065-01 | A clean return | A lot `ENVIADO` of three loans; HR's XLSX with the deductions, one below the request with a reason | Ask (UC-ASO-074), `PUT`, `POST` with the entry's reference, date and total equal to the rows' sum | `201` | `clean` true, `last` true; the return names the server's copy (part `retorno-copia`, owned by the lot) and its SHA-256, which equals the hash of the uploaded bytes; the parsed deductions per loan; the client's upload released; audit `association_lot.return` and one log row; the lot's version unchanged | api |
| TC-ASO-065-02 | Cell errors are kept and listed | An XLSX with a changed code in column B, a deducted amount above the request, a negative one, text in a deducted cell, a shortfall with no reason, a formula, a loan twice and a loan missing | `POST` | `422` | `ASO_LOT_RETURN_INVALID` with `params.returnId`, the cells and codes (`ROW_CHANGED`, `OVER_REQUESTED`, `NEGATIVE`, `NOT_A_NUMBER`, `REASON_REQUIRED`, `FORMULA`, `LOAN_DUPLICATE`, `LOAN_MISSING`) and `params.count`; the return is stored unclean with its list (UC-ASO-075 shows it); with 60 errors `params.cells` has 50 and `count` 60; the lot is unchanged | api |
| TC-ASO-065-03 | A file that cannot be read | A ZIP that is no workbook (a file that is no ZIP is refused at the attach, TC-ASO-065-07); an XLSX with no sheet `Descuentos`; changed headers; a column K; more rows than the lot | `POST` each | `422` each | `ASO_LOT_RETURN_INVALID` with a code and no cell (`NOT_XLSX`, `NO_SHEET`, `HEADERS_CHANGED`, `EXTRA_COLUMN`, `TOO_MANY_ROWS`); each kept as an unclean return | api |
| TC-ASO-065-04 | The payroll entry's data | A clean file; an entry dated after today; before the lot's month; before a loan's last movement; a reference a loan already used; the reference of an applied lot; a total that is not the rows' sum | `POST` each | `400`; `400`; `422`; `409`; `409`; `422` | `VALIDATION_FAILED` `OUT_OF_RANGE` on `payrollEntryDate`; `ASO_PAYMENT_DATE_BACKWARDS` with `params.loanId` and `lastOn`; `ASO_PAYMENT_REFERENCE_DUPLICATE` with `params.loanId` or `params.lot`; `ASO_LOT_TOTAL_MISMATCH` with `expected` and `actual`; nothing stored | api |
| TC-ASO-065-05 | The lot's state | Lots `EMITIDO`, `APLICADO`, `ANULADO`; an `ENVIADO` lot with a cancellation waiting | `POST` on each | `409` each | `ASO_LOT_NOT_SENT`; `ASO_LOT_STATUS_INVALID` with `params.action` `RETURN` (and `CANCEL_PENDING` for the last); nothing attached | api |
| TC-ASO-065-06 | The server's copy is what is hashed | A clean upload; after the confirm the client overwrites its object with `PUT` through its old link | Confirm; overwrite; read the return and the copy | `201` | The return's SHA-256 and the copy's bytes are the ones validated; the client's object no longer matters; the upload cannot be confirmed again (`FILE_UPLOAD_NOT_FOUND`) | api |
| TC-ASO-065-07 | Uploads that cannot be used | An unknown `uploadId`; another lot's; another person's; an upload never sent; a file whose first bytes are a PDF's; a file over 12 000 000 bytes | `POST` each | `422` each | `FILE_UPLOAD_NOT_FOUND`; `FILE_NOT_UPLOADED` with `params.part` `retorno`; `FILE_TYPE_NOT_ALLOWED`; `FILE_TOO_LARGE`; nothing stored | api |
| TC-ASO-065-08 | The same file in another lot, and the idempotent repeat | An applied lot of an earlier month with the same bytes; a repeated `POST` with the same key; the same key with another total | `POST` each | `409`; `201`; `422` | `ASO_LOT_FILE_ALREADY_APPLIED` with `params.lot`; the repeat answers the first return and stores no second; `IDEMPOTENCY_KEY_REUSED` | api |
| TC-ASO-065-09 | Permission, gate and tenant | A user with `association_lot.read` only; a company without settings; another company's lot; no `Idempotency-Key`; no body | `POST` as each | `403`; `409`; `404`; `400`; `400` | `AUTH_FORBIDDEN` with `params.permission` `association_lot.create`; `ASO_NOT_ENABLED`; `RESOURCE_NOT_FOUND`; `VALIDATION_FAILED` naming the header; `MALFORMED_REQUEST` for no body; nothing stored | api |
| TC-ASO-065-10 | The database accepts a return only for a sent lot, as its own copy | Returns written in several shapes | A return of an `EMITIDO` lot, of an `APLICADO` one, with a cancellation waiting; naming a client's upload instead of the copy; a clean return whose rows do not cover the lot's loans, whose deduction is above the request or below it without a reason, whose total is not the entry's; an unclean return with no errors; an update or a delete | Each refused; a clean return and an unclean one with errors accepted | The guard's messages; the table is insert-only (`AssociationCollectionsDatabaseTest`) | db |
| TC-ASO-065-20 | Upload HR's return on screen | A sent lot | "Subir retorno" with a file with errors, then a clean one | Screen | The error table by cell with its codes, then the clean return with its total; "Aplicar" is offered only for the clean last return (`aso.lots.spec.ts`) | e2e |
| TC-ASO-065-11 | A closed month refuses the payroll entry's date | A sent lot; the month of today closed | Confirm the return dated today | `409` | `JRN_PERIOD_CLOSED` with `params.month`; no return written | api |

---
