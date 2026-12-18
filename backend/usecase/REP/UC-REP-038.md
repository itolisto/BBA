### UC-REP-038: Return a segment with a reason

**Goal:** The approver sends a segment back to its editors with what to correct.

**Description:** *V270, N-25 (T-BUD B2).* Closes the round `REJECTED` with the reason (5 to 500 characters) and returns the segment to `BORRADOR`; its lines and editors stay, and a resubmission opens a new round (BR-REP-031). The engine bars the submitter and every editor from rejecting.

| Field | Value |
|---|---|
| Primary Actor | Budget approver (`budget.approve`), none of the editors |
| Trigger | "Devolver" in "Aprobación" |

**Preconditions:** Permission `budget.approve`; the segment is `EN_APROBACION`; the caller is none of its editors.

**Postconditions (Success):** The round `REJECTED` with the reason; the segment `BORRADOR`; `version` one higher; an `audit_event` `budget_segment.reject` with the reason.

**Rules:** BR-REP-031, BR-APR-002, BR-APR-005

**Prototype:** V270 `bgSegments` (the segment workflow of the budget manual), the approval key not ported.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Devolver", writes the reason |
| 2 | Web | Sends `POST /api/v1/budget-segments/{id}/reject` with `If-Match` and `{ reason }` |
| 3 | System | Locks the segment, validates the reason, `Approvals.reject` |
| 4 | System | Sets the segment `BORRADOR` and writes the `audit_event` |
| 5 | System | Answers `200` with the segment and its `ETag` |

#### Error Flows

**E1: Segregation of duties** (at Step 3) `APR_SEGREGATION_OF_DUTIES` (BR-APR-002): `422` with `params.step` `REJECT` and `params.role`.

**E2: Not in approval** (at Step 3) `REP_BUDGET_STATUS_INVALID`: `409`.

**E3: No reason** (at Step 3) [api] `VALIDATION_FAILED` (`REQUIRED`, `TOO_SHORT`, `TOO_LONG`): `400`.

**E4: No permission, stale or missing version** [api] `AUTH_FORBIDDEN`, `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`: `403`; `412`; `428`; `404`.

#### Alternative Flows

None.

#### API Endpoint

`POST /api/v1/budget-segments/{id}/reject`: synchronous, **`If-Match` required**, body `{ "reason": "..." }`. `200` with UC-REP-033's body and `ETag`.

**Error codes:** `AUTH_FORBIDDEN` (403), `APR_SEGREGATION_OF_DUTIES` (422), `REP_BUDGET_STATUS_INVALID` (409), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404)

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-REP-038-01 | Return, correct and send again | A sent segment | Reject with no reason, with a reason; the editor saves and sends | `400 VALIDATION_FAILED`; `200` `BORRADOR`, the round `REJECTED` with its reason; then two rounds | `audit_event` `budget_segment.reject` | api |

---
