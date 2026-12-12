### UC-SUP-021: Ask to upload a supplier's document

**Goal:** The purchasing assistant gets the link to send a file to the file store.

**Description:** The first of the two calls of an upload (`API_CONVENTIONS.md`, section 10; ADR-0019). The web declares the file's type and size; the server checks them against BR-SUP-020 and answers one `uploadId` with a presigned `PUT`, valid 15 minutes. Nothing on the supplier changes. Slice T-SUP.

| Field | Value |
|---|---|
| Primary Actor | Purchasing assistant |
| Trigger | "Agregar documento" on the tab "Documentos", a name typed and a file chosen |

**Preconditions:** Permission `supplier.update`.

**Postconditions (Success):** One `stored_file` row `PENDING` of the purpose `supplier-document`, owned by the supplier, asked by this person. No audit event (the confirm is audited).

**Rules:** BR-SUP-020, BR-APR-005

**Prototype:** V231 `upload` L27139. Deliberate differences: rows of "Prototype parity", V231.

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Agregar documento": types "Nombre del documento" and picks the file |
| 2 | Web | Refuses a type other than PDF, JPEG, PNG or WebP, or a file over 10 MB, before sending (the API checks again); sends `POST /api/v1/suppliers/{id}/documents/uploads` with `{ "file": { "contentType", "size" } }` |
| 3 | System | Checks `supplier.update`; finds the supplier; checks the declared type and size (BR-SUP-020) |
| 4 | System | Through `FileStorage.prepare`: one row `PENDING` and a `PUT` signed for `t/<tenant>/supplier-document/<supplier id>/<file id>` |
| 5 | System | Answers `201` with `uploadId`, `expiresAt` and `file` (`url`, `headers`) |
| 6 | Web | Sends the file with a `PUT` to `url`, then attaches it (UC-SUP-022) |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `supplier.update` |

**E2: Not found** (at Step 3) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404` |

**E3: A type or a size not allowed** (at Step 3) `FILE_TYPE_NOT_ALLOWED`, `FILE_TOO_LARGE` (BR-SUP-020)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A type other than `application/pdf`, `image/jpeg`, `image/png`, `image/webp`: `422 FILE_TYPE_NOT_ALLOWED` with `params.part` `file` and `params.allowed`; over 10 000 000 bytes: `422 FILE_TOO_LARGE` with `params.max` |
| 2 | Web | "Seleccione un PDF o una imagen (JPG, PNG o WebP) de hasta 10 MB." |

**E4: The body** (at Step 3) [api] `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `file` missing (`REQUIRED`), a size below 1 (`OUT_OF_RANGE`), an unknown field (`UNKNOWN_FIELD`): `400` |

#### Alternative Flows

**A1: A supplier in any status** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Allowed: a document is kept whatever the supplier's status, a pending or a stopped one included (BR-SUP-020) |

#### API Endpoint

`POST /api/v1/suppliers/{id}/documents/uploads`: synchronous. No `If-Match` (nothing on the supplier changes) and no `Idempotency-Key` (asking again makes another upload, which the clean-up removes if it is never attached).

**Sample Request**

```json
{ "file": { "contentType": "application/pdf", "size": 182344 } }
```

**Sample Response** `201`: `{ "uploadId": "…", "expiresAt": "…", "file": { "url": "https://…", "headers": { "Content-Type": "application/pdf" } } }`

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `VALIDATION_FAILED` (400), `FILE_TYPE_NOT_ALLOWED` (422), `FILE_TOO_LARGE` (422).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SUP-021-01 | The link | A supplier | A PDF declared | `201` | One row `PENDING` of the purpose `supplier-document`, the key under `t/<tenant>/supplier-document/<supplier>/`; no audit event | api |
| TC-SUP-021-02 | Types, sizes, body, permission, isolation | A supplier of tenant A | `text/html`; 10 000 001 bytes; no `file`; a user without `supplier.update`; a user of B | `422 FILE_TYPE_NOT_ALLOWED`; `422 FILE_TOO_LARGE`; `400 VALIDATION_FAILED`; `403`; `404` | No row written | api |
