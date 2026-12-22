### UC-REP-031: Assign and remove line managers

**Goal:** Finance says who prepares the budget of each business line.

**Description:** *V270, N-25 (T-BUD B2).* Sets, for one business line, the whole set of users who manage it (BR-REP-030): the ones new are assigned and the ones missing removed, each an audited row. Per company, not per year. A manager holds `budget_segment.prepare` through their profile, which is the profile's to grant and never checked here. UC-REP-047 reads them.

| Field | Value |
|---|---|
| Primary Actor | Budget configurator (`budget.configure`) |
| Trigger | "Gerentes de línea" in "Control presupuestario" |

**Preconditions:** Permission `budget.configure`; the business line exists and is active; every user exists in the company and is active.

**Postconditions (Success):** `budget_line_manager` rows inserted or deleted; one `audit_event` `budget_line_manager.assign` or `.remove` per user.

**Rules:** BR-REP-030, BR-APR-005

**Prototype:** V270 `bgSegments` (the segment workflow of the budget manual), the approval key not ported.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Picks a business line and its managers, clicks "Guardar" (the web offers the users whose profile grants `budget_segment.prepare`, read with `profile.read`; "Ver todos los usuarios" adds the others, greyed out with "su perfil no prepara segmentos"; without `profile.read` every active user is offered; TC-REP-031-03) |
| 2 | Web | Sends `PUT /api/v1/budget-line-managers` with `{ businessLineId, userIds }` |
| 3 | System | Validates the body, locks the business line `FOR NO KEY UPDATE` (two replacements of one line wait for each other) and checks the users |
| 4 | System | Inserts the new managers and deletes the missing ones, each with its `audit_event`, in one transaction |
| 5 | System | Answers `200` with the business line and its managers |
| 6 | Web | Shows "Se guardaron los gerentes de la línea." |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN` (BR-APR-005): `403` with `params.permission`.

**E2: A business line or a user that does not exist or is inactive** (at Step 3) `REP_BUDGET_MANAGER_INVALID` (BR-REP-030): `422` with `params.field` (`businessLineId`, `userIds`), `params.reason` and, for a user, `params.userId`.

**E3: Invalid body** (at Step 3) [api] `VALIDATION_FAILED`: `businessLineId` and `userIds` absent (`REQUIRED`), not a UUID or an array (`INVALID_FORMAT`), more than 200 users (`TOO_LONG`), an unknown field (`UNKNOWN_FIELD`): `400`.

#### Alternative Flows

**A1: The same set** (at Step 4): nothing changes, no row, no audit event.

#### API Endpoint

`PUT /api/v1/budget-line-managers`: synchronous; no `If-Match` (the answer is the set) and no `Idempotency-Key` (repeating it changes nothing, A1). The managers are read by UC-REP-047. `200` with UC-REP-047's item for the line.

**Error codes:** `AUTH_FORBIDDEN` (403), `REP_BUDGET_MANAGER_INVALID` (422), `VALIDATION_FAILED` (400)

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-REP-031-01 | Assign, replace, list and empty | Two active users, a business line | `PUT` both; `PUT` one; `GET`; `PUT` none | `200` each | Two `budget_line_manager.assign` events, one `.remove`; the list holds the one left; the last answer has no manager | api |
| TC-REP-031-02 | Refusals | An unknown user, an inactive line, no `userIds`, a user without `budget.configure` | `PUT` each | `422 REP_BUDGET_MANAGER_INVALID` ×2; `400 VALIDATION_FAILED`; `403 AUTH_FORBIDDEN` |  | api |
| TC-REP-031-03 | The editor offers who may prepare segments | The administrator; users whose profiles do and do not grant `budget_segment.prepare` | "Cambiar" on a line; then "Ver todos los usuarios" | Only the users whose profile prepares segments; then all, the others disabled with their reason | Nothing is saved | e2e |

---
