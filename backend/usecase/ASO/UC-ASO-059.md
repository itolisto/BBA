### UC-ASO-059: Ask to upload the signed pagaré

**Goal:** The association operator gets the link to send the signed pagaré of an approved loan to the file store.

**Description:** The first of the two calls of an upload (`API_CONVENTIONS.md`, section 10; ADR-0019); the second is UC-ASO-049. Body: `contentType` and `size` (bytes) of the one file, the part `pagare`. The server checks them against the pagaré's policy (BR-ASO-019: `application/pdf`, `image/jpeg` or `image/png`, at most 8 000 000 bytes) and answers one `uploadId` and a presigned `PUT` valid 15 minutes. Nothing on the loan changes here and nothing is audited (the confirm is). The loan must be `APROBADO` with its pagaré issued (UC-ASO-047) and must hold no signed pagaré yet. No `If-Match` (nothing changes) and no `Idempotency-Key` (asking again makes another upload, which the nightly housekeeping removes if it is never confirmed). This use case is the ask half of what the T-ASOC list calls UC-ASO-049; a use case has one endpoint in `scripts/contract-check.py`, so the ask has its own id (the next free one, 059).

| Field | Value |
|---|---|
| Primary Actor | Association operator (`association_loan.create`) |
| Trigger | "Adjuntar pagaré firmado" on an approved loan whose pagaré is issued, then a file chosen |

**Preconditions:** Permission `association_loan.create`; the loan is `APROBADO`, its pagaré issued, no signed pagaré filed.

**Postconditions (Success):** One `stored_file` row `PENDING` (purpose `association-promissory-note`, part `pagare`, owned by the loan, asked by this person, expiring 15 minutes after the clock). No audit event, no log row.

**Rules:** BR-ASO-019

**Prototype:** V338's association layer (`ASOC338` L42203-42227 the signed pagaré's upload; the list `docs/decisions/lists/v338/T-ASOC.md`, "S4: The credit workflow and the disbursement"): ported with the deliberate changes of the list's notes (the file is the company's file store, not the browser's IndexedDB; V338's re-signing path is not ported, BR-ASO-019).

**Counts:** none (an action on one loan).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | The user picks the file; the web refuses a type other than PDF, JPEG or PNG and a file over 8 MB before sending (the API checks again) |
| 2 | Web | Sends `POST /api/v1/association/loans/{id}/promissory-note/upload` with the declared `contentType` and `size` |
| 3 | System | System runs the checks of "Every authenticated request", validates the body and finds the loan (another company's is `404`) |
| 4 | System | System checks that the loan is `APROBADO` with its pagaré issued and that no signed pagaré is filed |
| 5 | System | Through `platform.api.files.FileStorage.prepare`: checks the declared type and size against the policy, writes the `PENDING` row and signs a `PUT` for its key (`t/<tenant>/association-promissory-note/<loan id>/<file id>`) with the `Content-Type` and the `Content-Length` signed |
| 6 | System | Answers `201` with `uploadId`, `expiresAt` and `pagare` (`url`, `headers`) |
| 7 | Web | Sends the file with a `PUT` to the `url` and the `headers`, then confirms (UC-ASO-049) |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `association_loan.create` |

**E2: Not an association** (at Step 3) `ASO_NOT_ENABLED` (BR-ASO-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` (the administrator is refused alike) |

**E3: Not found, invalid body** (at Step 3) `RESOURCE_NOT_FOUND, VALIDATION_FAILED` (BR-ASO-019)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404` (no such loan, another company's, not a UUID); `400` with `fieldErrors` (`contentType` or `size` missing (`REQUIRED`), a size below 1 (`OUT_OF_RANGE`), a size that is not an integer (`INVALID_FORMAT`), an unknown field (`UNKNOWN_FIELD`)) |

**E4: The loan cannot take a pagaré** (at Step 4) `ASO_LOAN_STATUS_INVALID` (BR-ASO-015)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.status` and `params.action` `PROMISSORY_UPLOAD`: the loan is not `APROBADO`, or its pagaré is not issued yet (`params.status` `APROBADO`) |

**E5: A signed pagaré is filed already** (at Step 4) `ASO_PROMISSORY_ALREADY_FILED` (BR-ASO-019)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409`: the signed pagaré is taken once; a loan holding one (it is then `EN_LIBERACION` or later) refuses another upload |

**E6: A type or a size not allowed** (at Step 5) `FILE_TYPE_NOT_ALLOWED, FILE_TOO_LARGE` (BR-ASO-019)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422 FILE_TYPE_NOT_ALLOWED` with `params.part` `pagare` and `params.allowed`; `422 FILE_TOO_LARGE` with `params.max` 8 000 000 and `params.part`; nothing is written |

#### Alternative Flows

**A1: Asked and never confirmed** (after Step 6)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The row stays `PENDING`; an hour past its expiry the nightly housekeeping deletes the object, if one was sent, and then the row (ADR-0019) |

#### API Endpoint

`POST /api/v1/association/loans/{id}/promissory-note/upload`: synchronous. Body: `{contentType, size}`. No `If-Match` and no `Idempotency-Key`. Answers `201` with `{uploadId, expiresAt, pagare: {url, headers}}`. No audit event.

**Sample Request**

```json
{ "contentType": "application/pdf", "size": 1483320 }
```

**Sample Response** `201`

```json
{ "uploadId": "0193d0a0-2b00-7a10-8c01-0000000000u1", "expiresAt": "2026-12-19T16:15:00Z",
  "pagare": { "url": "https://…/t/…/association-promissory-note/…?X-Amz-…", "headers": { "Content-Type": "application/pdf" } } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `ASO_NOT_ENABLED` (409), `RESOURCE_NOT_FOUND` (404), `VALIDATION_FAILED` (400), `ASO_LOAN_STATUS_INVALID` (409), `ASO_PROMISSORY_ALREADY_FILED` (409), `FILE_TYPE_NOT_ALLOWED` (422), `FILE_TOO_LARGE` (422).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ASO-059-01 | The link | A loan `APROBADO` with its pagaré issued | `POST` with `application/pdf` and 1 483 320 bytes | `201` | One row `PENDING`, purpose `association-promissory-note`, owned by the loan, asked by the caller, expiring 15 minutes after the clock; the key starts `t/<tenant>/association-promissory-note/<loan>/`; the `url` signs `content-type` and `content-length`; a `PUT` of the declared bytes is accepted by the store; no audit event and no log row; the loan's version is unchanged | api |
| TC-ASO-059-02 | Types and sizes refused | The same loan | `text/html`; `image/webp`; `application/zip`; 8 000 001 bytes; 0 bytes | `422`, `422`, `422`, `422`, `400` | `FILE_TYPE_NOT_ALLOWED` with `params.part` `pagare` and `params.allowed`; `FILE_TOO_LARGE` with `params.max` 8 000 000; `VALIDATION_FAILED` `OUT_OF_RANGE` on `size`; no row written; 8 000 000 bytes and `image/jpeg`, `image/png` are accepted | api |
| TC-ASO-059-03 | A loan that cannot take it | Loans `COTIZACION`, `EN_APROBACION`, `RECHAZADO`, `DESCARTADO`; an `APROBADO` loan with no pagaré issued; a loan `EN_LIBERACION` holding its signed pagaré | `POST` on each | `409` each | `ASO_LOAN_STATUS_INVALID` with `params.status` and `params.action` `PROMISSORY_UPLOAD` for the first five; `ASO_PROMISSORY_ALREADY_FILED` for the last; no row written | api |
| TC-ASO-059-04 | The body | An approved loan | No body; no `size`; a text `size`; an unknown field | `400` | `VALIDATION_FAILED` with the field errors `REQUIRED` on the body (or `MALFORMED_REQUEST` for no body), `REQUIRED` on `size`, `INVALID_FORMAT` on `size` and `UNKNOWN_FIELD`; no row written | api |
| TC-ASO-059-05 | Permission, gate and tenant | A user holding `association_loan.read` only; a company without settings; another company's loan; a random id | `POST` as each | `403`; `409`; `404`; `404` | `AUTH_FORBIDDEN` with `params.permission` `association_loan.create`; `ASO_NOT_ENABLED`; `RESOURCE_NOT_FOUND`; no row written | api |

---
