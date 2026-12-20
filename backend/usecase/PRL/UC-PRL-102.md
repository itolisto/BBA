### UC-PRL-102: Ask to upload a suspension's proof

**Goal:** The person recording an IGSS suspension sends its proof, a PDF or an image, before the suspension is recorded.

**Description:** V338 HR-1 stage 2 (designed 2026-12-19; V338:Q7, BR-PRL-073, ADR-0019; ASTRA338 L37365-37373). A suspension is recorded with its proof (UC-PRL-103), so the proof is uploaded first: the platform's file store prepares one part `file` of purpose `payroll-suspension-proof`, owned by `payroll`, under the key `t/<tenant>/payroll-suspension-proof/<ownerId>/<fileId>`, and answers a presigned `PUT` valid 15 minutes. The upload belongs to the person who asked until UC-PRL-103 attaches it to a movement (`ownerId` is that person's user id, as the supplier owns an invoice's support until an invoice cites it, UC-PAY-035; a choice of stage 2; the key is `t/<tenant>/payroll-suspension-proof/<user>/<fileId>`, the file's own id last). The policy: PDF, JPEG or PNG, at most 1 048 576 bytes, the type read from the stored bytes at the attach (UC-PRL-103), never the declared one.

| Field | Value |
|---|---|
| Primary Actor | Human resources (`payroll.employee`) |
| Trigger | "Adjuntar respaldo" on the suspension form of "Suspensiones del IGSS"; picks the file |

**Preconditions:** Permission `payroll.employee`.

**Postconditions (Success):** A `stored_file` row `PENDING` of purpose `payroll-suspension-proof`, part `file`, `created_by` the person, expiring with the upload window; nothing else. No audit event (the attach in UC-PRL-103 records it).

**Entities:** `stored_file` (`platform`, ADR-0019).

**Lock order:** none (no row of the company is changed).

**Rules:** BR-PRL-073

**Prototype:** V338's proof picker of the suspension form (ASTRA338 L37365-37373: a PDF or image up to 1 MB).

**Counts:** none.

**Implementation Status:** Backend implemented 2026-12-19 (V338 HR-1 stage 2); the authorisation with the run (UC-PRL-022) and the finality of an authorised movement in stage 3; web built 2026-12-20 (stage 5): `SuspensionDialog` asks the upload, `PUT`s the file to the link and sends its `uploadId`, keeping the same one across retries (type and 1 MB checked first). `com.bbacore.payroll.prl.hr`: `MovementController.askProofUpload`, `SuspensionService.askUpload`; `SuspensionApiTest` TC-PRL-102-01, -02. The part is `file` of the purpose `payroll-suspension-proof` (ADR-0019, `FileStorage.prepare`); the store signs the file's length into the link, so a file that differs from the declared size is refused by the store itself (403 on the `PUT`).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Picks the proof on the suspension form |
| 2 | Web | Refuses a type other than PDF, JPEG or PNG, or a file over 1 MB, before sending; sends `POST /api/v1/payroll/movements/suspension-proofs/uploads` with `{ "file": { "contentType", "size" } }` |
| 3 | System | Checks `payroll.employee`; validates the body; checks the type and the size against the policy; prepares the upload |
| 4 | System | Answers `201` with `uploadId`, `expiresAt` and `file { url, headers }` |
| 5 | Web | Sends the bytes to the link with exactly its headers, then records the suspension (UC-PRL-103) naming the `uploadId` |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.employee` |

**E2: A type or a size not allowed** (at Step 3) `FILE_TYPE_NOT_ALLOWED`, `FILE_TOO_LARGE` (BR-PRL-073)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` `FILE_TYPE_NOT_ALLOWED` (`params.allowed`: PDF, JPEG, PNG); `422` `FILE_TOO_LARGE` (`params.max` 1 048 576); nothing is prepared |

**E3: The body** (at Step 3) [api] `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `file` missing, `contentType` or `size` missing (`REQUIRED`), an unknown field (`UNKNOWN_FIELD`): `400` |

#### Alternative Flows

**A1: The upload is never used** (after Step 4): the store's nightly purge removes the pending row and its object once expired (ADR-0019).

#### API Endpoint

`POST /api/v1/payroll/movements/suspension-proofs/uploads`: synchronous. No `If-Match` (nothing changes) and no `Idempotency-Key` (asking again makes another upload, which the clean-up removes if it is never used). Body `{ "file": { "contentType": "application/pdf", "size": 182044 } }`.

**Sample Response** `201`: `{ "uploadId": "…", "expiresAt": "2026-12-19T16:15:00Z", "file": { "url": "https://…", "headers": { "Content-Type": "application/pdf" } } }`.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `FILE_TYPE_NOT_ALLOWED` (422), `FILE_TOO_LARGE` (422).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-102-01 | Ask, send, record | A holder of `payroll.employee` | Ask for a PDF of 100 000 bytes; send the bytes; record the suspension with the `uploadId` (UC-PRL-103) | `201`, then `201` | The pending row's purpose `payroll-suspension-proof`, key under `payroll-suspension-proof/<user>/`, created by the person; after UC-PRL-103 `ATTACHED` | api |
| TC-PRL-102-02 | Refusals | A user with `payroll.read` only | A `text/plain` file; 1 048 577 bytes; no `file`; an unknown field; as the reader | `422`; `422`; `400`; `400`; `403` | `FILE_TYPE_NOT_ALLOWED`; `FILE_TOO_LARGE` with `params.max`; `REQUIRED`; `UNKNOWN_FIELD`; `params.permission` `payroll.employee`; nothing prepared | api |
