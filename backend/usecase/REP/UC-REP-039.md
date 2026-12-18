### UC-REP-039: Discard a segment draft

**Goal:** A segment that will not be sent leaves the list of what is open, freeing its cells.

**Description:** *V270, N-25 (T-BUD B2).* Sets a `BORRADOR` segment `DESCARTADA`: it decides nothing and frees its cells for another segment (BR-REP-030). Its creator, or a holder of `budget.approve`, may discard it. A segment in approval is rejected first (UC-REP-038).

| Field | Value |
|---|---|
| Primary Actor | The creator, or a budget approver |
| Trigger | "Descartar" |

**Preconditions:** The segment is `BORRADOR`; the caller created it or holds `budget.approve`.

**Postconditions (Success):** The segment `DESCARTADA` with `discarded_by` and `discarded_at`; an `audit_event` `budget_segment.discard`.

**Rules:** BR-REP-030, BR-REP-031

**Prototype:** V270 `bgSegments` (the segment workflow of the budget manual), the approval key not ported.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Descartar" and confirms |
| 2 | Web | Sends `POST /api/v1/budget-segments/{id}/discard` with `If-Match` |
| 3 | System | Locks the segment and checks the status and who the caller is |
| 4 | System | Sets it `DESCARTADA` and writes the `audit_event` |
| 5 | System | Answers `200` with the segment |

#### Error Flows

**E1: Neither its creator nor an approver** (at Step 3) `AUTH_FORBIDDEN`: `403` with `params.permission` `budget.approve`.

**E2: Not a draft** (at Step 3) `REP_BUDGET_STATUS_INVALID`: `409`.

**E3: Stale or missing version** [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`: `412`; `428`; `404`.

#### Alternative Flows

None.

#### API Endpoint

`POST /api/v1/budget-segments/{id}/discard`: synchronous, no body, **`If-Match` required**. `200` with UC-REP-033's body and `ETag`.

**Error codes:** `AUTH_FORBIDDEN` (403), `REP_BUDGET_STATUS_INVALID` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404)

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-REP-039-01 | Discard | A draft by one preparer; another preparer; an approver | The other preparer; the creator; again; the approver on a second draft; no `If-Match` | `403` with `params.permission` `budget.approve`; `200` `DESCARTADA`; `409`; `200`; `428` | Two `audit_event`s `budget_segment.discard` | api |

---
