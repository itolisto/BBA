### UC-SUP-028: Attach a third party's proof

**Goal:** The proof just sent becomes the party's.

**Description:** As UC-SUP-022: the file is read back and checked; a proof already attached is released and replaced. Only the requester, while pending; the party's `version` goes up. A proof is part of the request, so attaching one records no `EDIT` step: the requester is already barred from deciding (BR-APR-002). Slice T-SUP; a real case to confirm with the client (UC-SUP-024).

| Field | Value |
|---|---|
| Primary Actor | Purchasing assistant |
| Trigger | The browser has sent the proof (UC-SUP-027) |

**Preconditions:** Permission `supplier.create`; the caller requested the party; the party is pending.

**Postconditions (Success):** `proof_file_id` names the file, `ATTACHED`; a former proof `RELEASED`; `version` + 1; an `audit_event` `third_party.proof` with the number, the type and the size.

**Rules:** BR-SUP-021, BR-SUP-020, BR-APR-005

**Prototype:** V231 `create` L27178 (the proof read with the request). Deliberate differences: rows of "Prototype parity", V231.

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `PUT /api/v1/third-parties/{id}/proof` with `{ "uploadId" }` and `If-Match` |
| 2 | System | Checks `supplier.create`; locks the party; checks the version, the requester and the status |
| 3 | System | Through `FileStorage.attach`: checks and attaches the file; releases the former proof; writes it on the party; writes the audit event |
| 4 | System | Answers `200` with the party and its `ETag` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `supplier.create` |

**E2: Not found, stale or missing version, body** (at Step 2) [api] `RESOURCE_NOT_FOUND`, `VERSION_CONFLICT`, `VERSION_REQUIRED`, `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404`; `412`; `428`; `uploadId` missing: `400` |

**E3: Not pending, or not its requester** (at Step 2) `SUP_THIRD_PARTY_STATUS_INVALID` (BR-SUP-021)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-SUP-027 E3 |

**E4: The upload cannot be attached** (at Step 3) `FILE_UPLOAD_NOT_FOUND`, `FILE_NOT_UPLOADED`, `FILE_TOO_LARGE`, `FILE_TYPE_NOT_ALLOWED` (BR-SUP-020)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-SUP-022 E3 |

#### Alternative Flows

none.

#### API Endpoint

`PUT /api/v1/third-parties/{id}/proof`: synchronous. **`If-Match` required.** Body `{ "uploadId" }`.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `SUP_THIRD_PARTY_STATUS_INVALID` (409), `FILE_UPLOAD_NOT_FOUND` (422), `FILE_NOT_UPLOADED` (422), `FILE_TOO_LARGE` (422), `FILE_TYPE_NOT_ALLOWED` (422).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SUP-028-01 | Attached and replaced | A pending party with no proof | Attach a PDF; then attach a JPEG | `200` twice | The first file `RELEASED` after the second; `version` + 1 each time; two `audit_event` `third_party.proof`; no `EDIT` step | api |
| TC-SUP-028-02 | Refused | An approved party; a pending one | Attach to the approved one; as another user; a PDF declared PNG; `If-Match: "0"` | `409`; `409`; `422 FILE_TYPE_NOT_ALLOWED`; `412` | | api |
