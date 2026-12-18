### UC-REP-032: A year's segments, by status

**Goal:** Anyone who prepares or approves the budget sees the year's segments and where each stands.

**Description:** *V270, N-25 (T-BUD B2).* Lists the year's segments by number descending with their status, scope, creator and how many cells they name. A holder of `budget.read` or `budget.approve` sees all (an approver decides every segment); a holder of `budget_segment.prepare` without it sees only the segments they created or saved, or that name a business line they manage (BR-REP-031). Unpaged: a year holds tens.

| Field | Value |
|---|---|
| Primary Actor | Budget reader or line manager |
| Trigger | "Aprobación", "Ampliaciones o disminuciones" |

**Preconditions:** Permission `budget.read` or `budget_segment.prepare`; the year defaults to the current fiscal year.

**Postconditions (Success):** None (a read).

**Rules:** BR-REP-030, BR-REP-031

**Prototype:** V270 `bgSegments` (the segment workflow of the budget manual), the approval key not ported.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the page |
| 2 | Web | Sends `GET /api/v1/budget-segments?year=&status=` |
| 3 | System | Reads the year's segments, filters by `status` when sent and, without `budget.read`, keeps the user's own |
| 4 | System | Answers `200` with `{ year, items }`, sorted `number` descending (the unique tiebreaker is the id) |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN`: `403` with `params.permission` `budget.read`.

**E2: A parameter that is not valid** (at Step 3) [api] `QUERY_PARAM_INVALID`: `400` with `params.param`: `year` not four digits, `status` not one of the four, a repeated or unknown parameter.

#### Alternative Flows

None.

#### API Endpoint

`GET /api/v1/budget-segments?year=2027&status=BORRADOR`: synchronous, sorted `number` descending, not paged. `200` with `{ year, items: [{ id, year, number, kind, status, scope, createdBy, createdAt, lineCount, version }] }`.

**Error codes:** `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400)

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-REP-032-01 | The list, by status, and a manager's own | A manager without `budget.read` of one line; two segments, one theirs; a reader | `GET` as each; `status` `BORRADOR`; `status` `NO`; `year` `x`; a user with neither permission | The reader sees both, number descending, with `lineCount`; the manager only theirs; the filter keeps drafts; `400 QUERY_PARAM_INVALID` ×2; `403` |  | api |

---
