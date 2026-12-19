### UC-PRL-114: Discard a draft file change

**Goal:** The proposer throws away a draft that will not be sent.

**Description:** V338 HR-3 stage A (BR-PRL-078). A `BORRADOR` request becomes `DESCARTADA`, final; it had no round, and it frees the scope for a new request. Only its proposer discards it. A pending, returned or decided request is not discarded: it is decided, or corrected (UC-PRL-113).

| Field | Value |
|---|---|
| Primary Actor | Human resources (`payroll.employee`), the draft's proposer |
| Trigger | "Descartar borrador" |

**Preconditions:** Permission `payroll.employee`; a `BORRADOR` request; the version matches.

**Postconditions (Success):** `DESCARTADA`; an `audit_event` `payroll_file_change.discard`.

**Entities:** `payroll_file_change`.

**Rules:** BR-PRL-078

**Prototype:** V338's draft of a request and its discard (ASTRA338 L38589).

**Implementation Status:** Backend implemented 2026-12-19 (V338 HR-3 stage A; web built 2026-12-19 (V338 HR-3 stage C)). `FileChangeController.discard`, `FileChangeService.discard`; `FileChangeApiTest` TC-PRL-114-01, -02. Web: "Descartar" on the request's row (`bba-request-actions`, `FileChangeActions.discard`).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/file-changes/{id}/discard` with `If-Match` |
| 2 | System | Locks the request; checks the proposer, `BORRADOR` and the version |
| 3 | System | Sets `DESCARTADA`; writes the audit event; `200` with the request |

#### Error Flows

**E1: No permission, not the proposer** (at Steps 1, 2) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.employee`; or `params.reason` `NOT_PROPOSER` |

**E2: Not a draft** (at Step 2) `PRL_FILE_CHANGE_STATUS_INVALID` (BR-PRL-078)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409`, `params.status` |

**E3: Version conflict, not found** (at Step 2) `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428` with no `If-Match`; `404` for a request that is not the company's, another tenant's included |

#### Alternative Flows

None.

#### API Endpoint

`POST /api/v1/payroll/file-changes/{id}/discard`: synchronous. **`If-Match` required.** No body. The answer is UC-PRL-112's with `status` `DESCARTADA`.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `PRL_FILE_CHANGE_STATUS_INVALID` (409).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-114-01 | Discard a draft | A `BORRADOR` request | Discard it; then propose the scope again | `200`; `201` | `DESCARTADA`, no round, version + 1, `audit_event` `payroll_file_change.discard`; the scope is free; a second discard answers `409` | api |
| TC-PRL-114-02 | The refusals | A `PENDIENTE` request; a draft of another user; a request of company B; a user with `payroll.read` only | Discard each; a stale version; none | `409`, `403`, `404`, `403`; `412`; `428` | `PRL_FILE_CHANGE_STATUS_INVALID` with `params.status` `PENDIENTE`; `NOT_PROPOSER`; `VERSION_CONFLICT`; nothing changed | api |
