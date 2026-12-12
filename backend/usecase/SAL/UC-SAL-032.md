### UC-SAL-032: Withdraw a customer note

**Goal:** The requester takes back their own pending note.

**Description:** Designed and built with slice 15c (2026-12-12, BR-SAL-036, ADR-0017 amendment 13). The round is `WITHDRAWN` (`Approvals.withdraw`, amendment 5), the note `RETIRADA`; only its requester may. The note keeps its number.

| Field | Value |
|---|---|
| Primary Actor | Treasurer or accountant (holder of `customer_note.create`, the requester) |
| Trigger | "Retirar" on one's own pending note |

**Preconditions:** Permission `customer_note.create`; the note `PENDIENTE`; the caller requested it.

**Postconditions (Success):** The note `RETIRADA`, its round `WITHDRAWN`, `version` one higher; audit `customer_note.withdraw`.

**Rules:** BR-SAL-036

**Prototype:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `POST /api/v1/customer-notes/{id}/withdraw` with `If-Match` |
| 2 | System | Locks the note, checks its status (E4) and version (E5) and that the caller requested it (E3), withdraws the round, sets the note `RETIRADA`, writes the audit |
| 3 | System | Answers `200` with the note and the new `ETag` |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN`: `403` with `params.permission` = `customer_note.create`. **E2: Not found** [api] `RESOURCE_NOT_FOUND`: `404`.

**E3: Not the requester** `AUTH_FORBIDDEN` with `params.reason` `NOT_REQUESTER`: `403`, the administrator included.

**E4: Not pending** `SAL_CUSTOMER_NOTE_STATUS_INVALID`: `409` with `params.status`. **E5: Version** `VERSION_CONFLICT` (`412`), [api] `VERSION_REQUIRED` (`428`).

#### API Endpoint

`POST /api/v1/customer-notes/{id}/withdraw`: synchronous. `@RequiresPermission("customer_note.create")`. **`If-Match` required.**

**Error codes:** `AUTH_FORBIDDEN` (403), `SAL_CUSTOMER_NOTE_STATUS_INVALID` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-032-01 | The requester withdraws | A pending note | Its requester withdraws | `200`, `ETag: "2"` | `RETIRADA`; the round `WITHDRAWN`; no entry; audit `customer_note.withdraw` | api |
| TC-SAL-032-02 | Not the requester, state, version (E3..E5) | A pending note; a posted one | Another holder; withdraw the posted note; `If-Match: "0"`; none | `403` with `reason` `NOT_REQUESTER`; `409`; `412`; `428` | Unchanged | api |
| TC-SAL-032-03 | Permission, tenancy | A note of company A | A holder without the code; company B | `403`; `404` | | api |
| TC-SAL-032-04 | The database (owner role) | None | A note `RETIRADA` whose round is `OPEN`; a round `WITHDRAWN` of another subject type | Refused at commit | `customer_note_guard`; `approval_round_withdrawn_ck` lists the subject | api |
