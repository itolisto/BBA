### UC-SUP-027: Ask to upload a third party's proof

**Goal:** The requester gets the link to send the proof.

**Description:** As UC-SUP-021, for the part `proof` of the purpose `third-party-proof`, under BR-SUP-020's policy (BR-SUP-021). Only the party's requester may, and only while it is `PENDIENTE_APROBACION`. Slice T-SUP; a real case to confirm with the client (UC-SUP-024).

| Field | Value |
|---|---|
| Primary Actor | Purchasing assistant |
| Trigger | Step 2 of UC-SUP-026, or "Adjuntar prueba" on a pending party's page |

**Preconditions:** Permission `supplier.create`; the caller requested the party; the party is pending.

**Postconditions (Success):** One `stored_file` row `PENDING` owned by the party. No audit event.

**Rules:** BR-SUP-021, BR-SUP-020, BR-APR-005

**Prototype:** V231 `readFile` L27172. Deliberate differences: rows of "Prototype parity", V231.

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `POST /api/v1/third-parties/{id}/proof/uploads` with `{ "file": { "contentType", "size" } }` |
| 2 | System | Checks `supplier.create`; finds the party; checks the caller is its requester and it is pending; checks the type and size |
| 3 | System | Answers `201` with `uploadId`, `expiresAt`, `file` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `supplier.create` |

**E2: Not found** (at Step 2) [api] `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404` |

**E3: Not pending, or not its requester** (at Step 2) `SUP_THIRD_PARTY_STATUS_INVALID` (BR-SUP-021)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.status`; a caller other than the requester gets the same code with `params.requester` false |

**E4: Type, size, body** (at Step 2) `FILE_TYPE_NOT_ALLOWED`, `FILE_TOO_LARGE`, `VALIDATION_FAILED` (BR-SUP-020)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-SUP-021 E3, E4 |

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/third-parties/{id}/proof/uploads`: synchronous; no `If-Match`, no `Idempotency-Key` (as UC-SUP-021).

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `VALIDATION_FAILED` (400), `FILE_TYPE_NOT_ALLOWED` (422), `FILE_TOO_LARGE` (422), `SUP_THIRD_PARTY_STATUS_INVALID` (409).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SUP-027-01 | The link, and who may ask | A pending party requested by U | As U, a PNG; as V with `supplier.create`; as U once the party is approved | `201`; `409 SUP_THIRD_PARTY_STATUS_INVALID`; `409` | The row's purpose `third-party-proof` | api |
