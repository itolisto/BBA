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

**E1: No permission, or not theirs** `AUTH_FORBIDDEN`: `403` with `params.permission` `budget.read`.

**E2: Not found** `RESOURCE_NOT_FOUND`: `404`, another company's id included (ADR-0004).

#### Alternative Flows

None.

#### API Endpoint

`GET /api/v1/budget-segments/{id}`: synchronous. `200` with the segment, its lines (`before`, `after`), `editors`, `closedMonths`, `rounds` and `ETag`.

**Error codes:** `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404)

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-REP-033-01 | One segment, who may read it, another company's | A segment with a cell and February closed; a reader; a user of `budget_segment.prepare` with no line; another company | `GET` as each; a malformed id | `200` with `closedMonths` [2], the cell's account, no merged version and an `ETag`; `403`; `404`; `404` |  | api |

---
