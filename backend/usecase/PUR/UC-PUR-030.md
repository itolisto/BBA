### UC-PUR-030: Cancel an import file

**Goal:** Cancel a file opened in error, while it holds nothing.

**Description:** A holder of `import_file.create` cancels an `ABIERTO` file with a reason, only while it has no DUCA, no live document and no attached advance. A cancelled file keeps its number and is never opened again.

| Field | Value |
|---|---|
| Primary Actor | Purchasing assistant, logistics manager |
| Trigger | "Cancelar expediente" |

**Preconditions:** Permission `import_file.create`; the file `ABIERTO` and empty.

**Postconditions (Success):** The file `CANCELADO` with its reason, time and actor; an `audit_event` `import_file.cancel` (WARNING).

**Rules:** BR-PUR-015

**Prototype:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/import-files/{id}/cancel` with `If-Match` and the reason |
| 2 | System | Locks the file; checks the version, the status and that it is empty; cancels it by a conditional update; audits; answers `200` |

#### Error Flows

**E1: Wrong status** `PUR_IMPORT_STATUS_INVALID`, `409`.

**E2: A DUCA, a live document or an advance** `PUR_IMPORT_NOT_EMPTY`, `409`.

**E3: Stale or missing version; not found; invalid reason** `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`, `VALIDATION_FAILED`.

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/import-files/{id}/cancel`: synchronous, **`If-Match` required**. Body: `reason`.

**Error codes:** `PUR_IMPORT_STATUS_INVALID` (409), `PUR_IMPORT_NOT_EMPTY` (409), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PUR-030-01 | Cancelled, then refused a DUCA | An empty file | Cancel; record a DUCA | `200`; `409 PUR_IMPORT_STATUS_INVALID` | See TC-PUR-024-02 | api |
| TC-PUR-030-02 | A file with a DUCA | A file with a DUCA | Cancel | `409 PUR_IMPORT_NOT_EMPTY` | A live invoice does the same (TC-PAY-003-90) | api |
