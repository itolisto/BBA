### UC-REP-035: Change a segment's lines

**Goal:** The people who prepare a segment write the cells it sends, one after another.

**Description:** *V270, N-25 (T-BUD B2).* Replaces the segment's whole set of cells (as UC-REP-013 does a version's), each with its annual or its twelve months, in cents. For each cell the amounts in force are kept as its `before` (0 for a cell the version in force does not carry). Whoever saves is added to the segment's editors (BR-REP-031). A line manager may name only cells of a business line assigned to them; a holder of `budget.prepare` any cell. Closed months bind the segment like any modification (BR-REP-018). Only a `BORRADOR` segment changes. *Revised V270 (T-BUD B4):* the body may also carry the `simulation` that produced the lines (BR-REP-035, UC-REP-045: the parameters, a JSON object of at most 64 KB, kept for the record and never recomputed; absent keeps, `null` clears). A segment saves no `goal`: the goal belongs to the version (BR-REP-037), and the merge of an approved segment copies the one in force; a `goal` in the body is an unknown field.

| Field | Value |
|---|---|
| Primary Actor | Line manager or preparer |
| Trigger | "Guardar" in the segment |

**Preconditions:** Permission `budget_segment.prepare` or `budget.prepare`; the segment is `BORRADOR`.

**Postconditions (Success):** The segment's `budget_segment_line` rows replaced; the user among its `budget_segment_editor` rows; `version` one higher; an `audit_event` `budget_segment.update` with `simulation` `SET` or `CLEARED` when the body sent it.

**Rules:** BR-REP-014, BR-REP-018, BR-REP-030, BR-REP-031, BR-REP-035, BR-REP-037

**Prototype:** V270 `bgSegments` (the segment workflow of the budget manual), the approval key not ported.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Changes the cells and clicks "Guardar" |
| 2 | Web | Sends `PUT /api/v1/budget-segments/{id}/lines` with `If-Match` and the lines (UC-REP-013's shape) and, optionally, `simulation` |
| 3 | System | Locks the segment `FOR NO KEY UPDATE` where the version matches, takes the year's advisory lock and parses the lines (at most 2 000, one per cell) |
| 4 | System | Checks that the user may edit each cell, that a new cell's account is a budgetable posting account and its dimensions exist, that no other open segment names a cell, that an `INICIAL` segment names none in force and that no closed month changes |
| 5 | System | Replaces the lines with their `before`, sets or clears the `simulation` when sent, adds the user as an editor, raises the version and writes the `audit_event` |
| 6 | System | Answers `200` with the segment and its new `ETag` |

#### Error Flows

**E0: A segment the user may not see** (at Step 3, before the version is compared) `RESOURCE_NOT_FOUND`: `404`, as UC-REP-033 E2 says; the same for submit, approve, reject and discard.

**E1: A cell of a business line the user does not manage** (at Step 4) `REP_BUDGET_LINE_NOT_MANAGED` (BR-REP-030): `403` with `params.businessLineId`, absent for a cell with no business line; no manager edits an empty line, and no cell the save removes may be another line's either.

**E2: Not a draft** (at Step 3) `REP_BUDGET_STATUS_INVALID` (BR-REP-030): `409` with `params.status`.

**E3: A year out of range** (at Step 3) `REP_BUDGET_YEAR_INVALID` (BR-REP-015): `422`.

**E4: An account or a dimension that does not fit** (at Step 4) `REP_BUDGET_ACCOUNT_NOT_BUDGETABLE`, `REP_BUDGET_DIMENSION_INVALID` (BR-REP-014): `422`, as UC-REP-013.

**E5: A cell in another open segment** (at Step 4) `REP_BUDGET_SEGMENT_OVERLAP` (BR-REP-030): `409` with `params.segmentId` and the cell.

**E6: A cell the version in force carries, in an initial segment** (at Step 4) `REP_BUDGET_SEGMENT_CELL_IN_FORCE` (BR-REP-030): `422` with the cell.

**E7: A closed month changed** (at Step 4) `REP_BUDGET_PAST_MONTH_CHANGED` (BR-REP-018): `422` with `params.accountId`, `params.month` and the dimensions; the cells the segment does not name keep their closed months.

**E8: Invalid lines** (at Step 3) [api] `VALIDATION_FAILED`, `REP_BUDGET_MONTHS_MISMATCH`, `REP_BUDGET_CELL_DUPLICATE`, `REP_BUDGET_TOO_MANY_LINES`: as UC-REP-013.

**E9: Stale or missing version** [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`: `412`; `428`.

**E10: An invalid simulation, or a goal** (at Step 3) [api] `VALIDATION_FAILED` (BR-REP-035, BR-REP-037): `simulation` not a JSON object (`INVALID_FORMAT`) or over 64 KB (`TOO_LONG` with `max` 65 536); a `goal` field (`UNKNOWN_FIELD`, a segment has no goal): `400` with the field codes; nothing is saved.

#### Alternative Flows

**A1: The database keeps the draft** [api]: `budget_segment_line_guard` and `budget_segment_editor_guard` refuse a change of a line or an editor of a segment that is not `BORRADOR`, a group account, a changed key, and a status that jumps past its round (TC-REP-035-06).

#### API Endpoint

`PUT /api/v1/budget-segments/{id}/lines`: synchronous, **`If-Match` required**, no `Idempotency-Key` (the version guards it). Body `{ "lines": [{ "accountId", "costCenterId"?, "businessLineId"?, "annual" | "months" }], "simulation"? }` as UC-REP-013 (no `goal`). `200` with UC-REP-033's body and `ETag`.

**Error codes:** `AUTH_FORBIDDEN` (403), `REP_BUDGET_LINE_NOT_MANAGED` (403), `REP_BUDGET_STATUS_INVALID` (409), `REP_BUDGET_SEGMENT_OVERLAP` (409), `REP_BUDGET_YEAR_INVALID` (422), `REP_BUDGET_ACCOUNT_NOT_BUDGETABLE` (422), `REP_BUDGET_DIMENSION_INVALID` (422), `REP_BUDGET_SEGMENT_CELL_IN_FORCE` (422), `REP_BUDGET_PAST_MONTH_CHANGED` (422), `REP_BUDGET_MONTHS_MISMATCH` (422), `REP_BUDGET_CELL_DUPLICATE` (422), `REP_BUDGET_TOO_MANY_LINES` (422), `VALIDATION_FAILED` (400, E10 too), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404)

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-REP-035-01 | A manager changes a cell of their line | A line manager; a version in force | `PUT` one cell of their line; `PUT` two | `200`; `before` is the amount in force, `after` the one sent; the manager an editor | `audit_event` `budget_segment.update`; the version in force untouched; a save replaces the set | api |
| TC-REP-035-02 | A cell of another line | A manager of line 01; a cell of line 02; a cell with no line; a preparer | `PUT` each | `403 REP_BUDGET_LINE_NOT_MANAGED` with `params.businessLineId`; `403` with none; the preparer `200` |  | api |
| TC-REP-035-03 | No two open segments share a cell | Segment 1 names a cell; segment 2 | `PUT` the same cell in 2; discard 1; again | `409 REP_BUDGET_SEGMENT_OVERLAP` with `params.segmentId`; then `200` | The same segment may save its cell again | api |
| TC-REP-035-04 | An initial segment | A cell in force; an `INICIAL` segment | `PUT` that cell; `PUT` a new one | `422 REP_BUDGET_SEGMENT_CELL_IN_FORCE`; `200` with `before` 0 |  | api |
| TC-REP-035-05 | A closed month | March closed; an adjustment | `PUT` a cell changing March; `PUT` one changing January | `422 REP_BUDGET_PAST_MONTH_CHANGED` `month` 3; `200` | The cells the segment does not name are untouched | api |
| TC-REP-035-06 | The database refuses what the application would not, as the owner role | A segment with a line; one in approval | A status past its round; a changed key; a group account; a duplicate cell; an editor deleted or updated; a line or an editor of a segment in approval; a version for a segment with no approved round; a segment's version left in the works, or whose segment is not `APROBADA` naming it | Each refused with its guard's text; the version whose segment is approved and naming it is whole |  | api |
| TC-REP-035-07 | Two segments saved at once | Two segments, two editors | Both `PUT` the same cell at once | One `200`, one `409` | One line in all | api |
| TC-REP-035-08 | A segment one may not see | A preparer's segment; a manager of a line it does not name, with a stale `If-Match` | `PUT` the cells, `POST` submit and discard | `404 RESOURCE_NOT_FOUND` each, before the version is compared | The segment stays `BORRADOR`; no `budget_segment.update` event of the manager | api |
| TC-REP-035-09 | A manager who sees part of a segment replaces its set | A preparer's segment with cells of lines 01 and 02; a manager of 01 | `PUT` the manager's visible cell alone | `403 REP_BUDGET_LINE_NOT_MANAGED` naming line 02 (the dropped cell is not theirs to drop); the segment unchanged. Unsettled: keeping the cells they do not see untouched is the alternative | The segment keeps its two cells | api |
| TC-REP-035-10 | The simulation saved with the segment | A segment in `BORRADOR` with lines | `PUT` the lines with a `simulation` object; the lines alone; `simulation` `null`; `simulation` of 65 537 bytes; `simulation` an array; a `goal` | `200` and the segment shows the `simulation`; `200` and it is kept; `200` and cleared; `400 VALIDATION_FAILED` `simulation` `TOO_LONG` with `max` 65 536; `simulation` `INVALID_FORMAT`; `goal` `UNKNOWN_FIELD` | `audit_event` `budget_segment.update` carries `simulation` `SET` then `CLEARED`; a refused save changes nothing | api |

---
