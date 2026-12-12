### UC-PUR-031: Attach an advance to an import file

**Goal:** Tie an import advance to the file.

**Description:** An `IMPORTACION` advance of the file's supplier (UC-PAY-029), paid, with a balance and attached to no file, is attached whole to an `ABIERTO` file, to one file at a time. Detaching is UC-PUR-026.

| Field | Value |
|---|---|
| Primary Actor | Purchasing assistant, logistics manager |
| Trigger | "Asociar anticipo" |

**Preconditions:** Permission `import_file.create`; the file `ABIERTO`.

**Postconditions (Success):** An `import_file_advance` row; an `audit_event` `import_file.advance_attach`.

**Rules:** BR-PUR-021

**Prototype:** V231's advances card of the file.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/import-files/{id}/advances` with `advanceId` |
| 2 | System | Locks the file, then the advance `FOR SHARE`; checks them; writes the row; bumps the file's version; audits; answers `200` with the file |

#### Error Flows

**E1: Not an import advance of the supplier, not paid or without balance** `VALIDATION_FAILED`, `400` (`REFERENCE_NOT_ALLOWED` on `advanceId`).

**E2: Already attached** `PUR_IMPORT_ADVANCE_ATTACHED`, `409`.

**E3: The file is not `ABIERTO`** `PUR_IMPORT_STATUS_INVALID`, `409`.

**E4: Not found** `RESOURCE_NOT_FOUND`.

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/import-files/{id}/advances`: synchronous. Body: `advanceId`.

**Error codes:** `VALIDATION_FAILED` (400), `PUR_IMPORT_ADVANCE_ATTACHED` (409), `PUR_IMPORT_STATUS_INVALID` (409), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PUR-031-01 | Attached once, detached with a reason | An import advance of the supplier | Attach; attach again; attach on another file; another supplier's advance; cancel the file | `200`; `409 PUR_IMPORT_ADVANCE_ATTACHED` twice; `400`; `409 PUR_IMPORT_NOT_EMPTY` | The database's attachment guard broken as the owner role, each clause | api |
