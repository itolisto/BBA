### UC-SAL-040: Withdraw a sale's note

**Goal:** The requester takes back a note nobody has decided.

**Description:** Designed with slice 15d, built in stage 2. Withdraws the round (ADR-0017 amendment 5, extended to `SALE_NOTE` by amendment 16) and sets the note `RETIRADA`.

| Field | Value |
|---|---|
| Primary Actor | The requester, holder of `sale_note.create` |
| Trigger | The note's page |

**Preconditions:** The note `PENDIENTE`; the actor requested it.

**Postconditions (Success):** `RETIRADA`; a bank refund's reference freed (BR-TRE-018); audit `sale_note.withdraw`.

**Rules:** BR-SAL-002, BR-TRE-018

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `POST /api/v1/sale-notes/{id}/withdraw` with `If-Match` |
| 2 | System | Withdraws the round, writes the decision, answers `200` |

#### Error Flows

**E1: Not its requester, or no permission** `AUTH_FORBIDDEN` (403). **E2: Decided** `SAL_SALE_NOTE_STATUS_INVALID` (409). **E3: Stale** `VERSION_CONFLICT` (412).

#### API Endpoint

`POST /api/v1/sale-notes/{id}/withdraw`: `@RequiresPermission("sale_note.create")`; `If-Match`.

**Error codes:** `AUTH_FORBIDDEN` (403), `SAL_SALE_NOTE_STATUS_INVALID` (409), `VERSION_CONFLICT` (412).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-040-01 | The requester withdraws | A pending note | An authoriser; an administrator who did not request it; the requester; then authorise | `403`; `403`; `200` `RETIRADA`; `409` | The credit is free again | api |
