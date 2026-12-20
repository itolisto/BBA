### UC-ASO-074: Ask to upload HR's return

**Goal:** The association operator gets the link to send HR's return of a sent lot to the file store.

**Description:** The first of the two calls of an upload (`API_CONVENTIONS.md`, section 10; ADR-0019); the second is UC-ASO-065. Body: `contentType` and `size` (bytes) of the one file, the part `retorno`. The server checks them against the return's policy (BR-ASO-025: `application/vnd.openxmlformats-officedocument.spreadsheetml.sheet`, at most 12 000 000 bytes) and answers one `uploadId` and a presigned `PUT` valid 15 minutes. Nothing on the lot changes and nothing is audited (the confirm is). The lot must be `ENVIADO` (an `EMITIDO` lot answers `ASO_LOT_NOT_SENT`: the sending is recorded before a return is accepted, BR-ASO-024) with no cancellation request waiting. No `If-Match` and no `Idempotency-Key` (asking again makes another upload, which the nightly housekeeping removes if it is never confirmed). This use case is the ask half of what the T-ASOC list calls UC-ASO-065; a use case has one endpoint in `scripts/contract-check.py`, so the ask has its own id.

| Field | Value |
|---|---|
| Primary Actor | Association operator (`association_lot.create`) |
| Trigger | "Subir retorno" on a sent lot, then a file chosen |

**Preconditions:** Permission `association_lot.create`; the lot is `ENVIADO` with no cancellation waiting.

**Postconditions (Success):** One `stored_file` row `PENDING` (purpose `association-lot-return`, part `retorno`, owned by the lot, asked by this person, expiring 15 minutes after the clock). No audit event, no log row.

**Rules:** BR-ASO-025

**Prototype:** V338's association layer (`ASOC338` L41752-41865, HR's return and its validation; the list `docs/decisions/lists/v338/T-ASOC.md`, "S5: Collections (HR lots, payments, exceptions)"): ported with the deliberate changes of the list's notes (the file is the company's file store; the server keeps its own copy and its hash).

**Counts:** none (an action on one lot).

**Implementation Status:** Backend built (S5 stage B, 2026-12-20): controller, service, api tests `TC-ASO-074-*` (the db and e2e rows are `AssociationCollectionsDatabaseTest` and the web stage). Web screen built (T-ASOC S5, 2026-12-20); its e2e cases are written and not yet run (web pending until the gate).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | The user picks the XLSX; the web refuses another type and a file over 12 MB before sending (the API checks again) |
| 2 | Web | Sends `POST /api/v1/association/deduction-lots/{id}/returns/upload` with the declared `contentType` and `size` |
| 3 | System | System runs the checks of "Every authenticated request", validates the body and finds the lot (another company's is `404`) |
| 4 | System | Checks that the lot is `ENVIADO` and has no cancellation waiting |
| 5 | System | Through `platform.api.files.FileStorage.prepare`: checks the declared type and size, writes the `PENDING` row and signs a `PUT` for its key (`t/<tenant>/association-lot-return/<lot id>/<file id>`) with the `Content-Type` and the `Content-Length` signed |
| 6 | System | Answers `201` with `uploadId`, `expiresAt` and `retorno` (`url`, `headers`) |
| 7 | Web | Sends the file with a `PUT`, then confirms (UC-ASO-065) |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `association_lot.create` |

**E2: Not an association** (at Step 2) `ASO_NOT_ENABLED` (BR-ASO-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` (the administrator is refused alike) |

**E3: Not found, invalid body** (at Step 3) `RESOURCE_NOT_FOUND, VALIDATION_FAILED` (BR-ASO-025)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404` (no such lot, another company's, not a UUID); `400` with `fieldErrors` (`contentType` or `size` missing (`REQUIRED`), a size below 1 (`OUT_OF_RANGE`), not an integer (`INVALID_FORMAT`), an unknown field (`UNKNOWN_FIELD`)) |

**E4: The sending is not recorded** (at Step 4) `ASO_LOT_NOT_SENT` (BR-ASO-024, BR-ASO-025)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.status` `EMITIDO`: record the sending first (UC-ASO-064); nothing is written |

**E5: The lot cannot take a return** (at Step 4) `ASO_LOT_STATUS_INVALID` (BR-ASO-025, BR-ASO-027)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.status`, `params.action` `RETURN` and, for a lot with a cancellation request waiting, `params.reason` `CANCEL_PENDING`: the lot is `APLICADO` or `ANULADO`, or waits for a cancellation decision; nothing is written |

**E6: A type or a size not allowed** (at Step 5) `FILE_TYPE_NOT_ALLOWED, FILE_TOO_LARGE` (BR-ASO-025)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422 FILE_TYPE_NOT_ALLOWED` with `params.part` `retorno` and `params.allowed`; `422 FILE_TOO_LARGE` with `params.max` 12 000 000 and `params.part`; nothing is written |

#### Alternative Flows

**A1: Asked and never confirmed** (after Step 6) (BR-ASO-025)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The row stays `PENDING`; an hour past its expiry the nightly housekeeping deletes the object, if one was sent, and then the row (ADR-0019) |


#### API Endpoint

`POST /api/v1/association/deduction-lots/{id}/returns/upload`: synchronous. Body `{contentType, size}`. No `If-Match` and no `Idempotency-Key`. Answers `201` with `{uploadId, expiresAt, retorno: {url, headers}}`. No audit event.

**Sample Request**

```json
{ "contentType": "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "size": 48210 }
```

**Sample Response** `201`

```json
{ "uploadId": "0193d0a0-2b00-7a10-8c01-0000000000u2", "expiresAt": "2026-12-28T16:15:00Z",
  "retorno": { "url": "https://…/t/…/association-lot-return/…?X-Amz-…", "headers": { "Content-Type": "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" } } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `ASO_NOT_ENABLED` (409), `RESOURCE_NOT_FOUND` (404), `VALIDATION_FAILED` (400), `ASO_LOT_NOT_SENT` (409), `ASO_LOT_STATUS_INVALID` (409), `FILE_TYPE_NOT_ALLOWED` (422), `FILE_TOO_LARGE` (422).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ASO-074-01 | The link | A lot `ENVIADO` | `POST` with the XLSX type and 48 210 bytes | `201` | One row `PENDING`, purpose `association-lot-return`, owned by the lot, asked by the caller, expiring 15 minutes after the clock; the key starts `t/<tenant>/association-lot-return/<lot>/`; the `url` signs `content-type` and `content-length`; a `PUT` of the declared bytes is accepted; no audit event and no log row; the lot's version is unchanged | api |
| TC-ASO-074-02 | Types and sizes refused | The same lot | `text/csv`; `application/pdf`; `application/zip`; 12 000 001 bytes; 0 bytes | `422`, `422`, `422`, `422`, `400` | `FILE_TYPE_NOT_ALLOWED` with `params.part` `retorno` and `params.allowed`; `FILE_TOO_LARGE` with `params.max` 12 000 000; `VALIDATION_FAILED` `OUT_OF_RANGE` on `size`; no row written; exactly 12 000 000 bytes is accepted | api |
| TC-ASO-074-03 | A lot that cannot take it | Lots `EMITIDO`, `APLICADO`, `ANULADO`; an `ENVIADO` lot with a cancellation request waiting | `POST` on each | `409` each | `ASO_LOT_NOT_SENT` for the first; `ASO_LOT_STATUS_INVALID` with `params.status` and `params.action` `RETURN` for the others (`params.reason` `CANCEL_PENDING` for the last); no row written | api |
| TC-ASO-074-04 | The body | No body; no `size`; a text `size`; an unknown field | `POST` | `400` | `MALFORMED_REQUEST` for no body; `VALIDATION_FAILED` with `REQUIRED`, `INVALID_FORMAT`, `UNKNOWN_FIELD`; no row written | api |
| TC-ASO-074-05 | Permission, gate and tenant | A user holding `association_lot.read` only; a company without settings; another company's lot | `POST` as each | `403`; `409`; `404` | `AUTH_FORBIDDEN` with `params.permission` `association_lot.create`; `ASO_NOT_ENABLED`; `RESOURCE_NOT_FOUND`; no row written | api |

---
