### UC-SAL-039: Reject a sale's note

**Goal:** The authoriser declines a pending note with a reason.

**Description:** Designed with slice 15d, built in stage 2. Rejects the note's round (one step) and sets the note `RECHAZADA` with the reason; nothing posts and the credit it held is free again.

| Field | Value |
|---|---|
| Primary Actor | Holder of `sale_note.authorize` (not the requester) |
| Trigger | The note's page |

**Preconditions:** Permission `sale_note.authorize`; the note `PENDIENTE`.

**Postconditions (Success):** `RECHAZADA` with `rejectionReason`; a bank refund's reference freed (BR-TRE-018); audit `sale_note.reject`.

**Rules:** BR-SAL-002, BR-APR-002, BR-TRE-018

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `POST /api/v1/sale-notes/{id}/reject` with `If-Match` and `{reason}` |
| 2 | System | Rejects the round, writes the decision, answers `200` |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN` (403). **E2: A missing reason** `VALIDATION_FAILED` (400). **E3: The requester** `APR_SEGREGATION_OF_DUTIES` (422). **E4: Decided** `SAL_SALE_NOTE_STATUS_INVALID` (409). **E5: Stale** `VERSION_CONFLICT` (412).

#### API Endpoint

`POST /api/v1/sale-notes/{id}/reject`: `@RequiresPermission("sale_note.authorize")`; `If-Match`.

**Error codes:** `AUTH_FORBIDDEN` (403), `VALIDATION_FAILED` (400), `APR_SEGREGATION_OF_DUTIES` (422), `SAL_SALE_NOTE_STATUS_INVALID` (409), `VERSION_CONFLICT` (412).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-039-01 | A note rejected | A pending note | The requester; an administrator who requested; an empty reason; the authoriser | `403`; `422`; `400`; `200` `RECHAZADA` | No entry | api |
