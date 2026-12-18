### UC-REP-037: Approve a segment

**Goal:** Another person approves the segment, and its cells become part of the year's budget in force.

**Description:** *V270, N-25 (T-BUD B2).* In one transaction: the engine approves the round (it bars the submitter and every editor), the year is locked and the version in force too, each cell's `before` is compared with the amount in force (`REP_BUDGET_BASE_CHANGED`), closed months are checked again (BR-REP-018), the floor of every month the segment lowers or newly sets is checked against the cell's Real + Comprometido (BR-REP-032), and a copy of the version in force receives the segment's cells (replacing theirs, every other cell kept). The old version becomes `REEMPLAZADA`, the copy `APROBADA` with the segment's round, number = the year's highest + 1, `based_on` the old one and the reason "Segmento {n}: {scope}"; the segment becomes `APROBADA` naming it.

| Field | Value |
|---|---|
| Primary Actor | Budget approver (`budget.approve`), none of the segment's editors |
| Trigger | "Aprobar" in "Aprobación" or from "Por atender" |

**Preconditions:** Permission `budget.approve`; the segment is `EN_APROBACION`; the caller is not its submitter nor an editor.

**Postconditions (Success):** The round `APPROVED`; a new version `APROBADA` (the year's version in force), the previous one `REEMPLAZADA` with `superseded_at`; the segment `APROBADA` with `merged_version_id`; an `audit_event` `budget_segment.approve` with the version's number and the one it replaced.

**Rules:** BR-REP-030, BR-REP-031, BR-REP-032, BR-REP-018, BR-APR-002, BR-APR-005, BR-REP-033

**Prototype:** V270 `bgSegments` (the segment workflow of the budget manual), the approval key not ported.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Aprobar" and confirms (the confirmation names the version the merge makes) |
| 2 | Web | Sends `POST /api/v1/budget-segments/{id}/approve` with `If-Match` |
| 3 | System | Locks the segment, `Approvals.approve`, the year's advisory lock, the version in force `FOR NO KEY UPDATE`, the year's periods `FOR SHARE` |
| 4 | System | Compares each `before` with the version in force, checks the closed months and the floor, and counts at most 2 000 cells in the merge |
| 5 | System | Inserts the version with the copy of the lines and the segment's cells, sets the old one `REEMPLAZADA` then the new one `APROBADA`, the segment `APROBADA`, and writes the `audit_event` |
| 6 | System | Answers `200` with the segment (its `mergedVersion`) and `ETag` |

#### Error Flows

**E1: Segregation of duties** (at Step 3) `APR_SEGREGATION_OF_DUTIES` (BR-APR-002, BR-REP-031): the caller submitted or edited the segment: `422` with `params.step` `APPROVE` and `params.role` `SUBMITTER` or `EDITOR`; an administrator is bound like anyone. The web shows the action disabled with the reason.

**E2: Not in approval** (at Step 3) `REP_BUDGET_STATUS_INVALID`: `409` with `params.status`.

**E3: A year out of range** (at Step 3) `REP_BUDGET_YEAR_INVALID`: `422`.

**E4: A cell is not what the segment saw** (at Step 4) `REP_BUDGET_BASE_CHANGED` (BR-REP-030): `409` with the cell; another version took the place of the one the segment copied. The approver rejects it (UC-REP-038) for its editors to save it again from the new version.

**E5: An initial segment's cell is now in force** (at Step 4) `REP_BUDGET_SEGMENT_CELL_IN_FORCE`: `422` with the cell.

**E6: A closed month changed** (at Step 4) `REP_BUDGET_PAST_MONTH_CHANGED` (BR-REP-018): `422`.

**E7: Under the floor** (at Step 4) `REP_BUDGET_BELOW_FLOOR` (BR-REP-032): `422` with `params.accountId`, the dimensions, `params.month`, `params.amount` (what the segment sets) and `params.floor` (the cell's Real + Comprometido), cents; the round stays open and the approver rejects the segment.

**E8: Too many cells** (at Step 4) `REP_BUDGET_TOO_MANY_LINES`: `422` with `params.max` 2000.

**E9: No permission, stale or missing version** [api] `AUTH_FORBIDDEN`, `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`: `403`; `412`; `428`; `404`.

#### Alternative Flows

**A1: The year's first version** (at Step 5): an `INICIAL` segment with no version in force: the merge is version 1 with `based_on` empty, and is the year's original (BR-REP-017).

#### API Endpoint

`POST /api/v1/budget-segments/{id}/approve`: synchronous, no body, **`If-Match` required**; no `Idempotency-Key` (a second call finds it `APROBADA`, `409`). `200` with UC-REP-033's body and `ETag`.

**Error codes:** `AUTH_FORBIDDEN` (403), `APR_SEGREGATION_OF_DUTIES` (422), `REP_BUDGET_STATUS_INVALID` (409), `REP_BUDGET_BASE_CHANGED` (409), `REP_BUDGET_YEAR_INVALID` (422), `REP_BUDGET_SEGMENT_CELL_IN_FORCE` (422), `REP_BUDGET_PAST_MONTH_CHANGED` (422), `REP_BUDGET_BELOW_FLOOR` (422), `REP_BUDGET_TOO_MANY_LINES` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404)

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-REP-037-01 | Approve: the merge is the new version in force | A manager's segment of two cells; a version in force of three | The approver approves | `200` `APROBADA`, `mergedVersion` 2; version 1 `REEMPLAZADA` | Version 2's lines: the segment's two cells and the one it did not name, kept; the list shows `APROBADA`, `REEMPLAZADA`; `audit_event` `budget_segment.approve`; the reason starts "Segmento 1:" | api |
| TC-REP-037-02 | The editors and the submitter cannot approve or reject (BR-REP-031) | A segment saved by two holders of `budget.approve` and `budget_segment.prepare`, sent by one | Each approves; the second rejects; another approver approves; again | `422 APR_SEGREGATION_OF_DUTIES` `role` `SUBMITTER` and `EDITOR`; the reject `422`; `200`; `409 REP_BUDGET_STATUS_INVALID` |  | api |
| TC-REP-037-03 | The floor (BR-REP-032) | 300 000 of Real in March of a cell; a segment lowering March to 90 000 and another cell's March to 0 (no Real) | Approve; reject; raise March to 350 000; send; approve | `422 REP_BUDGET_BELOW_FLOOR` `month` 3, `floor` 300 000, `amount` 90 000, the round open; then `200` |  | api |
| TC-REP-037-04 | A cell that is not what the segment saw | A sent segment; another version in force | Approve | `409 REP_BUDGET_BASE_CHANGED` with the account | The segment stays `EN_APROBACION` | api |
| TC-REP-037-05 | Another person approves on screen | `logistica@` sent a segment; `finanzas@` | From "Por atender" or "Aprobación": the before and after of the cell, "Aprobar" | The segment shows "Aprobada" and the cell's amount in force is the new one | `logistica@` and `contador@` hold no `budget.approve`, so the page shows them no approval action; whoever saved or sent the segment and holds it sees the action disabled with the reason | e2e |
| TC-REP-037-06 | The floor on screen | A cell with Real in a month; a segment lowering it under the Real | "Aprobar" | The refusal names the cell, the month, the amount and the floor |  | e2e |

---
