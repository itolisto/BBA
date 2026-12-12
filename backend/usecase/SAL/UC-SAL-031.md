### UC-SAL-031: Reject a customer note

**Goal:** An approver turns down a pending note with a reason; the requester asks again with a new note if it applies.

**Description:** Designed and built with slice 15c (2026-12-12, BR-SAL-036). The note becomes `RECHAZADA`, its round `REJECTED` with the reason; it keeps its number; nothing posts.

| Field | Value |
|---|---|
| Primary Actor | Finance manager or accountant (holder of `customer_note.approve`, not the requester) |
| Trigger | "Rechazar" on a pending note |

**Preconditions:** Permission `customer_note.approve`; the note `PENDIENTE`; the caller did not request it.

**Postconditions (Success):** The note `RECHAZADA`, its round `REJECTED` with the reason, `version` one higher; audit `customer_note.reject` (WARNING).

**Rules:** BR-SAL-036, BR-APR-002

**Prototype:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `POST /api/v1/customer-notes/{id}/reject` with `{ "reason": "…" }` and `If-Match` |
| 2 | System | Validates the reason (E3), locks the note, checks its status (E4) and version (E5), rejects the round (E6), sets the note `RECHAZADA`, writes the audit |
| 3 | System | Answers `200` with the note and the new `ETag` |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN`: `403` with `params.permission` = `customer_note.approve`. **E2: Not found** [api] `RESOURCE_NOT_FOUND`: `404`.

**E3: No reason** [api] `VALIDATION_FAILED`: missing, blank, over 500: `REQUIRED`, `TOO_LONG`; another field `UNKNOWN_FIELD`: `400`.

**E4: Not pending** `SAL_CUSTOMER_NOTE_STATUS_INVALID`: `409` with `params.status`. **E5: Version** `VERSION_CONFLICT` (`412`), [api] `VERSION_REQUIRED` (`428`).

**E6: The requester rejects** `APR_SEGREGATION_OF_DUTIES` (BR-APR-002): `422`; the requester withdraws instead (UC-SAL-032).

#### API Endpoint

`POST /api/v1/customer-notes/{id}/reject`: synchronous. `@RequiresPermission("customer_note.approve")`. **`If-Match` required.**

**Sample Request** `{ "reason": "El cliente no aceptó el cargo" }`

**Error codes:** `APR_SEGREGATION_OF_DUTIES` (422), `SAL_CUSTOMER_NOTE_STATUS_INVALID` (409), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-031-01 | Rejected with a reason | A pending note | Another person rejects | `200`, `ETag: "2"` | `RECHAZADA`; the round `REJECTED` with the reason; no entry; no balance moved; the number kept; audit `customer_note.reject` | api |
| TC-SAL-031-02 | The requester, state, version (E4..E6) | A pending note; a posted one | The requester rejects; reject a posted note; `If-Match: "0"`; none | `422`; `409`; `412`; `428` | Unchanged | api |
| TC-SAL-031-03 | The reason (E3) | A pending note | None; blank; 501 characters; an extra field | `400` each | The field and code | api |
| TC-SAL-031-04 | Permission, tenancy | A note of company A | A holder without the code; company B | `403`; `404` | | api |
