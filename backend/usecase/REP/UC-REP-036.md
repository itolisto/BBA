### UC-REP-036: Send a segment for approval

**Goal:** One of the people who prepared the segment sends it to be approved.

**Description:** *V270, N-25 (T-BUD B2).* Opens a `BUDGET_SEGMENT` round of one step (ADR-0017, amendment 19) with the caller's `SUBMIT` and notes every other editor with `recordEdit`, so the engine bars each of them from approving or rejecting it (BR-REP-031). The segment becomes `EN_APROBACION` and keeps its lines. A rejected segment, back in draft, is sent again in a new round.

| Field | Value |
|---|---|
| Primary Actor | Editor of the segment (`budget_segment.prepare` or `budget.prepare`) |
| Trigger | "Enviar a aprobación" |

**Preconditions:** Permission `budget_segment.prepare` or `budget.prepare`; the user is an editor; the segment is `BORRADOR` with a line at least.

**Postconditions (Success):** A new `OPEN` round with its `SUBMIT` step; the segment `EN_APROBACION` naming it; `version` one higher; an `audit_event` `budget_segment.submit` with the round's number.

**Rules:** BR-REP-030, BR-REP-031, BR-APR-001, BR-APR-005

**Prototype:** V270 `bgSegments` (the segment workflow of the budget manual), the approval key not ported.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Enviar" and confirms |
| 2 | Web | Sends `POST /api/v1/budget-segments/{id}/submit` with `If-Match` |
| 3 | System | Locks the segment where the version matches and checks the status, the editor and the lines |
| 4 | System | `Approvals.submit`, then `recordEdit` for each other editor, sets the segment `EN_APROBACION` and writes the `audit_event` |
| 5 | System | Answers `200` with the segment and its `ETag` |

#### Error Flows

**E1: Not an editor** (at Step 3) `REP_BUDGET_NOT_EDITOR` (BR-REP-031): `403`; a user who never saved the segment does not send it.

**E2: Not a draft** (at Step 3) `REP_BUDGET_STATUS_INVALID`: `409`.

**E3: A year out of range** (at Step 3) `REP_BUDGET_YEAR_INVALID`: `422`.

**E4: No line** (at Step 3) `REP_BUDGET_EMPTY` (BR-REP-030): `422`.

**E5: No permission, stale or missing version** [api] `AUTH_FORBIDDEN`, `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`: `403`; `412`; `428`; `404`.

#### Alternative Flows

None.

#### API Endpoint

`POST /api/v1/budget-segments/{id}/submit`: synchronous, no body, **`If-Match` required**. `200` with UC-REP-033's body and `ETag`.

**Error codes:** `AUTH_FORBIDDEN` (403), `REP_BUDGET_NOT_EDITOR` (403), `REP_BUDGET_STATUS_INVALID` (409), `REP_BUDGET_YEAR_INVALID` (422), `REP_BUDGET_EMPTY` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404)

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-REP-036-01 | An editor sends it | A segment saved by a preparer and a manager | The manager sends an empty one (refused), then the saved one | `422 REP_BUDGET_EMPTY`; `200` `EN_APROBACION`, `rounds[0].submittedBy` the manager, `stepCount` 1 | `audit_event` `budget_segment.submit`; a save then answers `409 REP_BUDGET_STATUS_INVALID` | api |
| TC-REP-036-02 | Only an editor sends it | A segment; another preparer; a user with `budget.read` | Each sends | `403 REP_BUDGET_NOT_EDITOR`; `403 AUTH_FORBIDDEN` | The segment stays `BORRADOR` | api |

---
