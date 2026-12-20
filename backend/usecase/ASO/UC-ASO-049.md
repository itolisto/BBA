### UC-ASO-049: File the signed pagaré, once: its hash, signing date and contract reference; it submits the release

**Goal:** Attach the signed pagaré of an approved loan, so the loan goes to its release and the two seat holders can sign it.

**Description:** The second call of an upload (UC-ASO-059 asks). Body: `uploadId`, `signedOn` (`YYYY-MM-DD`, the day the pagaré was signed) and `contractSignedReference` (1-40 characters: the reference of the signed contract). `If-Match` required (the loan's version). The loan must be `APROBADO` with its pagaré issued (UC-ASO-047) and hold no signed pagaré (`ASO_PROMISSORY_ALREADY_FILED`, whatever its later status; the signed pagaré is taken once, V338's re-signing path is not ported, BR-ASO-019). In the loan's transaction the confirm: (1) checks `signedOn` against the pagaré's issue date, the planned disbursement date and today in Guatemala (`ASO_SIGNING_DATE_INVALID`); (2) checks that the contract's signed reference is not the request's and is not another loan's (`ASO_CONTRACT_REFERENCE_DUPLICATE`); (3) attaches the file through `platform.api.files.FileStorage.attach` (purpose `association-promissory-note`, part `pagare`, owner the loan, asked by this person; it reads the object's size and first bytes back, `FILE_UPLOAD_NOT_FOUND`, `FILE_NOT_UPLOADED`, `FILE_TYPE_NOT_ALLOWED`, `FILE_TOO_LARGE`); (4) computes the file's SHA-256 (**the service's own work, the coordinator's ruling of 2026-12-19: the platform keeps no content hash**: it downloads the attached object through its presigned `GET` link, `FileStorage.downloadLinks`, and hashes the bytes) and refuses a hash already filed on another live loan of the company (`ASO_PROMISSORY_DUPLICATE`, `params.folio` the other loan's folio; a loan `RECHAZADO` or `DESCARTADO` is not live); (5) submits the loan's `ASOC_RELEASE` approval round with this person as the submitter (`Approvals.submit`, two steps, ADR-0017 amendment 26) and notes as editors (`Approvals.recordEdit`) the request's creator, every other author of the quote, the analyst and the approver of the credit, each but the submitter, so the engine bars each of them from signing (BR-ASO-020, BR-APR-002); (6) writes the hash, the file's id, who filed it and when, the signing date, the contract's signed reference and the round's id on the loan and moves it to `EN_LIBERACION` (one more version). The hash is stored on the loan (`promissory_sha256`) next to the file's id. The audit event carries the folio, the contract and pagaré numbers, the signing date and the hash, never the contract's signed reference. A store that does not answer is `503 SERVICE_UNAVAILABLE` and nothing is attached.

| Field | Value |
|---|---|
| Primary Actor | Association operator (`association_loan.create`) |
| Trigger | The browser has sent the file (UC-ASO-059, step 7) and the user gives the signing date and the contract's reference |

**Preconditions:** Permission `association_loan.create`; an `uploadId` from UC-ASO-059 for this loan, asked by this person and not expired; the loan `APROBADO` with its pagaré issued and no signed pagaré; the version the client read.

**Postconditions (Success):** The loan is `EN_LIBERACION`, version one higher, holding `promissory_file_id`, `promissory_sha256`, `promissory_uploaded_by` and `_at`, `signed_on`, `contract_signed_reference` and `release_round_id`; its file `ATTACHED`; an `ASOC_RELEASE` round `OPEN` (the submission and the editors' steps); `association_loan.promissory_upload` in the log (not flagged) and the audit (INFO).

**Rules:** BR-ASO-018, BR-ASO-019, BR-ASO-020, BR-APR-002

**Prototype:** V338's association layer (`ASOC338` L42203-42227 the file, its SHA-256 and the dates, L42264, L42276-42287 who signs; the list `docs/decisions/lists/v338/T-ASOC.md`, "S4: The credit workflow and the disbursement"): ported with the deliberate changes of the list's notes (the files are the company's file store, V338's local officer passwords are replaced by permission codes and the engine, V338's re-signing path is not ported).

**Counts:** none (an action on one loan).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `POST /api/v1/association/loans/{id}/promissory-note/confirm` with `uploadId`, `signedOn`, `contractSignedReference` and `If-Match` |
| 2 | System | System runs the checks of "Every authenticated request" and validates the body |
| 3 | System | First transaction: locks the loan `FOR NO KEY UPDATE`, checks the version, that no signed pagaré is filed and that the loan is `APROBADO` with its pagaré issued |
| 4 | System | Checks the signing date (BR-ASO-019) and the contract's signed reference against the request's and the company's other loans |
| 5 | System | Attaches the client's upload (`FileStorage.attach`) and commits; the upload is spent from here on. Outside any transaction it streams the upload's bytes through its presigned link into a temporary file while computing their SHA-256, and stores that file as the loan's own copy (`FileStorage.put`, purpose `association-promissory-note`, owned by the loan, part `pagare-copia`, no link held by any client; the upload's part is `pagare`, and the database accepts only the copy's part as the loan's file). **Why:** the client keeps its presigned `PUT` link until it expires (ADR-0019) and could overwrite its own object after the hash was taken; the loan names the server's copy, which only the store's own credentials can write |
| 6 | System | Second transaction: locks the loan again and repeats the status, "no pagaré filed" (E6) and version checks; checks the hash against the company's live loans (BR-ASO-019) |
| 7 | System | Submits the `ASOC_RELEASE` round and notes the creator, the other authors, the analyst, the approver and whoever issued the pagaré on it, each but the submitter (BR-ASO-020) |
| 8 | System | Updates the loan (`EN_LIBERACION`, naming the copy and its hash), releases the client's upload, writes the log and the audit event. A refusal after Step 5 releases the upload and the copy (the copy is kept when a re-read shows the loan names it: the second transaction may have committed and its acknowledgement been lost): the upload cannot be confirmed again, and the client asks for another |
| 9 | System | System answers `200` with the loan (UC-ASO-043's shape) and its new `ETag` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `association_loan.create` |

**E2: Not an association** (at Step 2) `ASO_NOT_ENABLED` (BR-ASO-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` (the administrator is refused alike) |

**E3: Stale or missing version** (at Step 3) `VERSION_CONFLICT, VERSION_REQUIRED` (BR-ASO-015)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428` |

**E4: Invalid body, not found** (at Step 2) `VALIDATION_FAILED, RESOURCE_NOT_FOUND` (BR-ASO-019)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` with `fieldErrors` (`uploadId` missing or not a UUID, `signedOn` missing or not a date, `contractSignedReference` missing, blank, over 40 characters or holding a control character, an unknown field); `404` (no such loan, or another company's) |

**E5: The loan cannot be filed** (at Step 3) `ASO_LOAN_STATUS_INVALID` (BR-ASO-015)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.status` and `params.action` `PROMISSORY_UPLOAD`: the loan is not `APROBADO`, or its pagaré is not issued yet |

**E6: A signed pagaré is filed already** (at Step 3) `ASO_PROMISSORY_ALREADY_FILED` (BR-ASO-019)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409`: the loan holds a signed pagaré (it is `EN_LIBERACION` or later, or was rejected at the release); checked before the status, so the answer for a filed loan is this one; nothing changes |

**E7: The signing date is out of bounds** (at Step 4) `ASO_SIGNING_DATE_INVALID` (BR-ASO-019)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.reason`: `BEFORE_ISSUE` (before the pagaré's issue date, `params.min`), `AFTER_DISBURSEMENT` (after the planned disbursement date, `params.max`) or `FUTURE` (after today in Guatemala, `params.max`); the days at the bounds are accepted |

**E8: The contract's signed reference is taken** (at Step 4) `ASO_CONTRACT_REFERENCE_DUPLICATE` (BR-ASO-019)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.reason`: `REQUEST` (it is the loan's own request reference, compared exactly) or `LOAN` (another loan of the company holds it, whatever its status, `params.folio`) |

**E9: The upload cannot be used** (at Step 5) `FILE_UPLOAD_NOT_FOUND, FILE_NOT_UPLOADED` (ADR-0019)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422 FILE_UPLOAD_NOT_FOUND`: the `uploadId` is unknown, another company's, another loan's, asked by another person, expired, or already attached or released (an upload spent by an earlier refusal, E11 for instance, is released); `422 FILE_NOT_UPLOADED` with `params.part` `pagare`: the file was never sent (or the store refused it) and is deleted from the store at once; nothing changes |

**E10: Bytes that are not what was declared** (at Step 5) `FILE_TYPE_NOT_ALLOWED, FILE_TOO_LARGE` (BR-ASO-019)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The first bytes are not a PDF's, a JPEG's or a PNG's: `422 FILE_TYPE_NOT_ALLOWED` with `params.part` and `params.allowed`; larger than declared or than 8 000 000 bytes: `422 FILE_TOO_LARGE` with `params.part` and `params.max`; the object is deleted at once, nothing is attached |

**E11: The same file is filed on another live loan** (at Step 6) `ASO_PROMISSORY_DUPLICATE` (BR-ASO-019)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.folio` (the other loan's); the attach is rolled back with the transaction and the upload stays usable until it expires |

**E12: The store does not answer** (at Step 5) [api] `SERVICE_UNAVAILABLE` (ADR-0019)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `503` with `Retry-After: 5`; nothing is attached |

#### Alternative Flows

**A1: A loan rejected at the release** (at Step 6)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The hash of a loan that ended `RECHAZADO` is free again (the unique index covers the live loans), but that loan keeps its signed pagaré and its contract reference: it cannot be filed again (E6) and its reference stays taken (E8) |

**A2: The uploader is the request's creator** (at Step 7)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Allowed: the submitter is barred from signing as such, so no edit of their own is recorded; the other people are noted as editors |

#### API Endpoint

`POST /api/v1/association/loans/{id}/promissory-note/confirm`: synchronous. Body: `{uploadId, signedOn, contractSignedReference}`. `If-Match` required (the loan's version); no `Idempotency-Key` (replayed it answers `412`, or `409 ASO_PROMISSORY_ALREADY_FILED` once the version matches). Answers `200` with `ETag` and the loan. It writes an `audit_event` (`association_loan.promissory_upload`).

**Sample Request**

```json
{ "uploadId": "0193d0a0-2b00-7a10-8c01-0000000000u1", "signedOn": "2026-12-17", "contractSignedReference": "FIRMA-2026-0042" }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `ASO_NOT_ENABLED` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `VALIDATION_FAILED` (400), `ASO_LOAN_STATUS_INVALID` (409), `ASO_PROMISSORY_ALREADY_FILED` (409), `ASO_SIGNING_DATE_INVALID` (422), `ASO_CONTRACT_REFERENCE_DUPLICATE` (409), `ASO_PROMISSORY_DUPLICATE` (409), `FILE_UPLOAD_NOT_FOUND` (422), `FILE_NOT_UPLOADED` (422), `FILE_TYPE_NOT_ALLOWED` (422), `FILE_TOO_LARGE` (422), `SERVICE_UNAVAILABLE` (503).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ASO-049-01 | The signed pagaré is filed and the release opens | An `APROBADO` loan with its pagaré issued, the file sent to the store by UC-ASO-059's link, created by U1, analysed by U2, approved by U3, filed by U4 | `POST` with the `uploadId`, a signing date between the issue and the planned date, a reference and the current version | `200` | Status `EN_LIBERACION`, version one higher; `signedPromissory` holds the file's link, `sha256` equal to the SHA-256 of the bytes sent, `signedOn`, the reference, the filer and the time; the `ASOC_RELEASE` round is `OPEN` with a `SUBMIT` by U4 and an `EDIT` for U1, U2 and U3 and no other step; the file `ATTACHED`; the loan's plan, terms, contract and pagaré are unchanged; `association_loan.promissory_upload` is audited and logged (not flagged) with the hash and never the reference | api |
| TC-ASO-049-02 | A hash already filed on a live loan is refused | Loan A filed with a file; loan B `APROBADO`; the same bytes sent for B | `POST` for B | `409` | `ASO_PROMISSORY_DUPLICATE` with `params.folio` A's; B stays `APROBADO`, no round opened, its upload and its copy `RELEASED` (the upload is spent: confirming it again is `FILE_UPLOAD_NOT_FOUND`); once A is `RECHAZADO` at the release, the same bytes sent again are accepted for B | api |
| TC-ASO-049-03 | A second filing is refused | A loan `EN_LIBERACION` holding its pagaré; another upload asked and sent | `POST` with the current version; the same request again | `409` | `ASO_PROMISSORY_ALREADY_FILED`; nothing changes (also for an `AUTORIZADO` loan and for one rejected at the release) | api |
| TC-ASO-049-04 | The signing date's bounds | An approved loan, pagaré issued 2026-12-15, disbursement planned 2026-12-20, today 2026-12-18 | `signedOn` 2026-12-14; 2026-12-19; 2026-12-15; 2026-12-18 | `422`; `422`; `200` (on a fresh loan) | `ASO_SIGNING_DATE_INVALID` with `params.reason` `BEFORE_ISSUE` and `min`; `FUTURE` and `max`; then the bounds are accepted; with today after the planned date, 2026-12-21 is `AFTER_DISBURSEMENT`; nothing changes on a refusal | api |
| TC-ASO-049-05 | The contract's signed reference | The request reference of the loan is `SOL-1`; another loan holds `FIRMA-1` | `contractSignedReference` `SOL-1`; `FIRMA-1`; `firma-1` | `409`; `409`; `200` | `ASO_CONTRACT_REFERENCE_DUPLICATE` with `params.reason` `REQUEST`, then `LOAN` and `params.folio`; the comparison is exact (`firma-1` is another reference); nothing changes on a refusal | api |
| TC-ASO-049-06 | The upload cannot be used | An approved loan | An unknown `uploadId`; another loan's; asked by another person; expired (the clock moved); never sent; confirmed twice | `422` | `FILE_UPLOAD_NOT_FOUND` (for the first five; "confirmed twice" is `FILE_UPLOAD_NOT_FOUND` for an upload spent by an earlier refusal (TC-ASO-049-02) or attached to another loan, and the loan's own `ASO_PROMISSORY_ALREADY_FILED` for a loan already filed, because the loan is read before the file); `FILE_NOT_UPLOADED` with `params.part` `pagare` for the unsent file, its object deleted; the loan stays `APROBADO` | api |
| TC-ASO-049-07 | The bytes are not what was declared | An approved loan; a text file declared `application/pdf`; a file larger than declared | `POST` for each | `422` | `FILE_TYPE_NOT_ALLOWED` with `params.part` and `params.allowed`; `FILE_TOO_LARGE` with `params.max` (at the ask: the store signs the declared length, so bytes larger than declared cannot be stored and only the ask half is tested); the objects are deleted, nothing is attached, the loan stays `APROBADO` | api |
| TC-ASO-049-08 | Only an approved loan with its pagaré, the version, the body, permission, gate and tenant | Loans `COTIZACION`, `EN_APROBACION`, `RECHAZADO`, `DESCARTADO`; an `APROBADO` loan with no pagaré issued; a user holding `association_loan.read` only; a company without settings; another company's loan | `POST` as each; a stale `If-Match`; none; a body with no `signedOn`, a 41-character reference, an unknown field | `409` each; `412`; `428`; `400`; `403`; `409`; `404` | `ASO_LOAN_STATUS_INVALID` with `params.status` and `params.action` `PROMISSORY_UPLOAD`; `VERSION_CONFLICT` with `params.current`; `VERSION_REQUIRED`; `VALIDATION_FAILED` with the field errors; `AUTH_FORBIDDEN` with `params.permission` `association_loan.create`; `ASO_NOT_ENABLED`; `RESOURCE_NOT_FOUND` | api |
| TC-ASO-049-09 | The database files the signed pagaré once, whole, by the person who updates | A loan `APROBADO` with its pagaré, its attached file and its release round | Updates to `EN_LIBERACION` with a column missing, by another person, with a date out of bounds, a file of another purpose, owner or type or not attached, a round of another subject, loan or state, a round missing an editor or holding another person's step, another column changed | Refused each, the whole one accepted | The guard's messages (the pagaré issued, filed whole by the person who updates, not signed after today, the file's own attached pagaré, the loan's OPEN `ASOC_RELEASE` round, every credit person noted, the move touches no other column) and the `signed_on` check; the submitter may be the creator; a filed loan takes no second move | db |
| TC-ASO-049-10 | The database keeps the hash unique among live loans and the references unique | Loans filed with a hash and a reference | The same hash, the same reference, the request's reference, a short or uppercase hash, a file shared by two loans, a number of a wrong shape, the filing columns partly set | Refused each | The unique indexes and the checks by name; a loan `RECHAZADO` at the release frees its hash and keeps its reference | db |
| TC-ASO-049-12 | The filed pagaré is the server's copy, out of the client's reach | An approved loan; its upload sent; the client keeps the upload's `PUT` link | `POST` to confirm; then `PUT` other bytes through the old link; `GET` the loan; the two signatures | `200` | The loan's `promissory_file_id` names a file `ATTACHED`, owned by the loan, other than the upload, whose row is `RELEASED`; the stored hash is the SHA-256 of the bytes `GET` serves; a file of part `pagare` (the upload's) is refused by the database as the loan's file (TC-ASO-049-09); a cleanup after a failure keeps a copy the loan names and releases one it does not; after the overwrite the served bytes, the hash and the signatures are unchanged and the loan is `AUTORIZADO`; a refusal after the attach (a duplicate hash, TC-ASO-049-02) leaves the upload and the copy `RELEASED`, the loan unchanged and the upload spent (`FILE_UPLOAD_NOT_FOUND`) | api |
| TC-ASO-049-11 | The association's log is append-only for every role | A log row | `UPDATE`, `DELETE`, `TRUNCATE` as the owner and as the application role | Refused each | The trigger's message for the owner, no privilege for the application role; the row is intact | db |

---
