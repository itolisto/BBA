### UC-REP-047: The business lines and their budget managers

**Goal:** Finance sees who manages each business line before assigning them.

**Description:** *V270, N-25 (T-BUD B2; an id of Claude's, outside the approved list's nine, so the read of UC-REP-031 has its own operation).* Every business line by code, with the users who manage it (BR-REP-030). Unpaged: a company has tens of business lines (ADR-0015).

| Field | Value |
|---|---|
| Primary Actor | Budget reader (`budget.read`) |
| Trigger | Opening "Control presupuestario", "Gerentes de línea" |

**Preconditions:** Permission `budget.read`.

**Postconditions (Success):** None (a read).

**Rules:** BR-REP-030, BR-APR-005

**Prototype:** V270 "Control presupuestario" (the managers' assignment), not ported as it is.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the section |
| 2 | Web | Sends `GET /api/v1/budget-line-managers` |
| 3 | System | Reads the business lines ordered by code and the managers by assignment time, with the users' names |
| 4 | System | Answers `200` with `{ items: [{ businessLine, managers }] }` |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN` (BR-APR-005): `403` with `params.permission` `budget.read`.

#### Alternative Flows

None.

#### API Endpoint

`GET /api/v1/budget-line-managers`: synchronous, sorted by business-line code (unique), not paged. `200`.

**Error codes:** `AUTH_FORBIDDEN` (403)

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-REP-047-01 | The lines with their managers | Two business lines, one with two managers; a reader; a user without `budget.read` | `GET` as each | `200` by code, the managers of each; `403` with `params.permission` | | api |

---
