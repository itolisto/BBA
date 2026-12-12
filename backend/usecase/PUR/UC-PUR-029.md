### UC-PUR-029: Reject the close of an import file

**Goal:** Send a requested close back, with a reason.

**Description:** Another holder of `import_file.approve` rejects; the file is `ABIERTO` again and may be changed and requested again.

| Field | Value |
|---|---|
| Primary Actor | Finance manager |
| Trigger | "Rechazar cierre" |

**Preconditions:** Permission `import_file.approve`; the file `CIERRE_SOLICITADO`; not the requester.

**Postconditions (Success):** The round `REJECTED` with its reason; the file `ABIERTO` with no close columns; an `audit_event` `import_file.close_reject`.

**Rules:** BR-PUR-019

**Prototype:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/import-files/{id}/close/reject` with `If-Match` and `reason` |
| 2 | System | Locks the file; rejects the round; reopens the file; audits; answers `200` |

#### Error Flows

**E1: Not `CIERRE_SOLICITADO`** `PUR_IMPORT_STATUS_INVALID`, `409`. **E2: The rejector is the requester** `APR_SEGREGATION_OF_DUTIES`, `422`. **E3: Invalid reason; stale version; not found** `VALIDATION_FAILED`, `VERSION_CONFLICT`, `RESOURCE_NOT_FOUND`.

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/import-files/{id}/close/reject`: synchronous, **`If-Match` required**. Body: `reason` (1 to 500 characters).

**Error codes:** `PUR_IMPORT_STATUS_INVALID` (409), `APR_SEGREGATION_OF_DUTIES` (422), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PUR-029-01 | Rejected with a reason | A requested file | Reject | `200`, `ABIERTO` | The round `REJECTED`; the file may be requested again | api |
