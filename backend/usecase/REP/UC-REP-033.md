### UC-REP-033: See a segment

**Goal:** A reader sees, for each cell of a segment, what is in force and what the segment sends, month by month, with its editors and rounds.

**Description:** *V270, N-25 (T-BUD B2).* One segment with its `before` and `after` per cell (cents, the twelve months and the annual), the version it is based on, the version its approval made, its editors and the rounds of the approval engine with their reasons. `closedMonths` names the months of the year whose period is closed, which the segment cannot change (BR-REP-018). `ETag` is the segment's `version`.

| Field | Value |
|---|---|
| Primary Actor | Budget reader or line manager |
| Trigger | Opening a row of UC-REP-032 |

**Preconditions:** As UC-REP-032; a user without `budget.read` sees only a segment of theirs.

**Postconditions (Success):** None (a read).

**Rules:** BR-REP-030, BR-REP-031, BR-REP-018

**Prototype:** V270 `bgSegments` (the segment workflow of the budget manual), the approval key not ported.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens a segment |
| 2 | Web | Sends `GET /api/v1/budget-segments/{id}` |
| 3 | System | Reads the segment, its lines in the order of a version's (section, account, cost centre, business line, "Sin asignar" last), editors and rounds |
| 4 | System | Answers `200` with the segment and its `ETag` |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN`: `403` with `params.permission` `budget.read`, for a user with neither `budget.read` nor `budget_segment.prepare`.

**E2: Not found, or not theirs** `RESOURCE_NOT_FOUND`: `404`, another company's id included (ADR-0004). Also a segment the user may not see: without `budget.read` or `budget.approve`, one they neither created nor saved and that names no business line they manage (BR-REP-030); the same `404` answers every action on it (UC-REP-035..039), before its version is compared.

#### Alternative Flows

None.

#### API Endpoint

`GET /api/v1/budget-segments/{id}`: synchronous. `200` with the segment, its lines (`before`, `after`), `editors`, `closedMonths`, `rounds` and `ETag`.

**Error codes:** `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404)

**What a line manager sees (BR-REP-030):** without `budget.read`, `budget.approve` and `budget.prepare`, a user who neither created nor saved the segment and sees it only because it names a business line they manage gets the cells of the lines they manage; `lines` and the list's `lineCount` (UC-REP-032) hold those cells alone. Its creator and its editors see every cell. The `simulation` saved with the segment (UC-REP-035) carries the whole set's cells and amounts, so that reader gets it `null` (V270 T-BUD B4; TC-REP-033-02).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-REP-033-01 | One segment, who may read it, another company's | A segment with a cell and February closed; a reader; a user of `budget_segment.prepare` with no line; another company | `GET` as each; a malformed id | `200` with `closedMonths` [2], the cell's account, no merged version and an `ETag`; `404` (not theirs); `404`; `404` |  | api |
| TC-REP-033-02 | A line manager sees only their lines' cells | A segment of a preparer with cells of lines 01 and 02; a manager of 01 and one of 03, neither with `budget.read` | `GET` the segment and the list as the preparer, as each manager | `200`; the manager of 01: `lines` holds line 01's cell and `lineCount` 1 (the preparer's 2); the manager of 03: an empty list and `404` |  | api |

---
