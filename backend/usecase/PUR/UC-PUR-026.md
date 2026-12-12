### UC-PUR-026: Detach an advance's leftover from an import file

**Goal:** Release the leftover of an advance from the file, with a reason.

**Description:** A leftover is detached with a reason (3.14 b, widening c-77 a): the advance stays open for its partner and no longer counts in the file. Attaching is UC-PUR-031. Applying an attached advance through the file's invoices is UC-PAY-003 as revised by slice 16f-a: the application shows on the file's page, `applied` of each advance and `advanceApplied` of each document, and the control's `advancesApplied`; a leftover is detached after it.

| Field | Value |
|---|---|
| Primary Actor | Purchasing assistant, logistics manager |
| Trigger | "Desasociar" on an advance of the file |

**Preconditions:** Permission `import_file.create`; the file `ABIERTO`; the advance attached.

**Postconditions (Success):** The `import_file_advance` row detached with its reason and actor; an `audit_event` `import_file.advance_detach`.

**Rules:** BR-PUR-021

**Prototype:** V231's advances card of the file.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/import-files/{id}/advances/{advanceId}/detach` with `If-Match` (the file's version) and the reason |
| 2 | System | Locks the file, then the advance `FOR SHARE`; checks them; marks the row detached; bumps the file's version; audits; answers `200` with the file |

#### Error Flows

**E1: The file is not `ABIERTO`** `PUR_IMPORT_STATUS_INVALID`, `409`.

**E2: Stale or missing version; not found; invalid reason** `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`, `VALIDATION_FAILED`.

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/import-files/{id}/advances/{advanceId}/detach`: synchronous, **`If-Match` required** (the file's version). Body: `reason`.

**Error codes:** `PUR_IMPORT_STATUS_INVALID` (409), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| — | Detached with a reason | An advance attached | Detach with the file's version; detach again | `200`; `404`; the advance may be attached again | Tested with the attach, TC-PUR-031-01 | — |
