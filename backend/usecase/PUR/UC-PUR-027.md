### UC-PUR-027: Request the close of an import file

**Goal:** Ask for the file to be closed: its costs spread over its lines, its stock entered, its entry posted.

**Description:** A holder of `import_file.close` requests the close of an `ABIERTO` file. The seven checks of the control panel run (BR-PUR-018); if every one passes, the file is `CIERRE_SOLICITADO` on a new `IMPORT_CLOSE` round of one step, with the control's fingerprint stored, and no document, DUCA, advance or line of it changes until the close is approved or rejected. The control panel is part of UC-PUR-021's answer.

| Field | Value |
|---|---|
| Primary Actor | Logistics manager, accountant |
| Trigger | "Solicitar cierre" on the file |

**Preconditions:** Permission `import_file.close`; the file `ABIERTO`.

**Postconditions (Success):** The file `CIERRE_SOLICITADO` with its round, requester, time and fingerprint; an `audit_event` `import_file.close_request`.

**Rules:** BR-PUR-018, BR-PUR-019

**Prototype:** V231's tab "Control" and the button "Solicitar cierre" of the file.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/import-files/{id}/close` with `If-Match` (the file's version) |
| 2 | System | Locks the file, then the file's documents, DUCA and attached advances `FOR SHARE` in id order; runs the seven checks; opens the round; stores the fingerprint; audits; answers `200` with the file |

#### Error Flows

**E1: The file is not `ABIERTO`** `PUR_IMPORT_STATUS_INVALID`, `409`.

**E2: A check fails** `PUR_IMPORT_CHECKS_FAILED`, `422`, `params.failed` the list of the failed checks (BR-PUR-018).

**E3: Stale or missing version; not found** `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`.

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/import-files/{id}/close`: synchronous, **`If-Match` required**, no body.

**Error codes:** `PUR_IMPORT_STATUS_INVALID` (409), `PUR_IMPORT_CHECKS_FAILED` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PUR-027-01 | A request with every check passing | A file with its merchandise invoice, a cost invoice and a DUCA | Request | `200`, `CIERRE_SOLICITADO` | The round is open, the fingerprint stored | api |
| TC-PUR-027-02 | A check fails | No DUCA | Request | `422` `PUR_IMPORT_CHECKS_FAILED` | `params.failed` holds `DUCA_MISSING` | api |
| TC-PUR-027-03 | A requested file is frozen | A requested file | Record an invoice, void the DUCA | Refused | `PUR_IMPORT_STATUS_INVALID`; the database's guards | api |
