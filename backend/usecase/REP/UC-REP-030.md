### UC-REP-030: Set the year's warning threshold

**Goal:** Finance sets the percentage of use from which a cell of the budget in force shows "Alerta" in a fiscal year.

**Description:** *V270, N-27 (T-BUD B1).* Appends a row to the year's history (BR-REP-029): the percentage, who set it and when. The percentage in force is the newest row. Sending the percentage already in force (a row exists) changes nothing and writes nothing. No closed mode exists: nothing posts or refuses because of a budget (ADR-0029).

| Field | Value |
|---|---|
| Primary Actor | Budget configurator (`budget.configure`) |
| Trigger | "Guardar" on the threshold of "Control presupuestario" |

**Preconditions:** Permission `budget.configure`; the year from the current fiscal year −3 to +5.

**Postconditions (Success):** A `budget_warning_threshold` row (year, percent, `set_by`, `set_at`); an `audit_event` `budget_threshold.set` with the year and the old and new percentages.

**Rules:** BR-REP-029, BR-APR-005

**Prototype:** V270 "Control presupuestario" (L32396-32401), its mode toggle not ported.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Types the percentage and clicks "Guardar" |
| 2 | Web | Sends `PUT /api/v1/budget-years/2027/threshold` with `{ percent }` |
| 3 | System | Validates the body (`percent` an integer from 1 to 100) and the year (from the current −3 to +5) |
| 4 | System | Takes the year's transaction-level advisory lock, reads the newest row; when it holds the same percentage, answers as a read |
| 5 | System | Inserts the row and the `audit_event` in one transaction |
| 6 | System | Answers `200` with UC-REP-029's shape |
| 7 | Web | Shows "Se guardó el umbral." |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN` (BR-APR-005): `403` with `params.permission` = `budget.configure`.

**E2: A year out of range** (at Step 3) `REP_BUDGET_YEAR_INVALID` (BR-REP-029): `422` with `params.year`, `params.min`, `params.max`.

**E3: An invalid percentage** (at Step 3) [api] `VALIDATION_FAILED` (BR-REP-029): `percent` absent (`REQUIRED`), not an integer (`INVALID_FORMAT`), below 1 or above 100 (`OUT_OF_RANGE`); an unknown field (`UNKNOWN_FIELD`): `400` with the field codes.

#### Alternative Flows

**A1: Already in force** (at Step 4): the same percentage as the newest row: `200`, no row, no audit event.

**A2: The database keeps the history** [api]: `budget_warning_threshold` allows no update and no delete (TC-REP-030-04).

#### API Endpoint

`PUT /api/v1/budget-years/{year}/threshold`: synchronous. No `If-Match` (the answer is the history, an append) and no `Idempotency-Key` (repeating it changes nothing, A1). Body `{ "percent": 85 }`. `200` with UC-REP-029's body.

**Error codes:** `AUTH_FORBIDDEN` (403), `REP_BUDGET_YEAR_INVALID` (422), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-REP-030-01 | Set, and set again | A year with none | `PUT 85`; `PUT 85`; `PUT 90` | `200` each | Two rows (85, 90), the second `PUT` wrote none; `audit_event` `budget_threshold.set` ×2 with the old and new percentage | api |
| TC-REP-030-02 | Refusals | | `0`; `101`; `"a"`; none; `1.5`; an unknown field; a year 2000 and one past +5 | `400 VALIDATION_FAILED` ×5 with `OUT_OF_RANGE`, `OUT_OF_RANGE`, `INVALID_FORMAT`, `REQUIRED`, `INVALID_FORMAT`; `UNKNOWN_FIELD`; `422 REP_BUDGET_YEAR_INVALID` ×2 | | api |
| TC-REP-030-03 | Permission and tenant | A user with `budget.read` only; a tenant B | `PUT` as each | `403` with `params.permission`; B's rows never in A's history | | api |
| TC-REP-030-04 | The history is append-only, as the owner role | A row | As `bba_owner`: `UPDATE`, `DELETE`, `TRUNCATE`; a percentage 0 or 101; a year 1999 | Each refused | The insert of a valid row passes | api |
| TC-REP-030-05 | Set it on screen | `finanzas@` | "Control presupuestario" of a year five ahead: types a percentage other than the one in force, "Guardar umbral" | The toast says it was saved, the page says "alerta desde el N %" and the history's newest row is N | The spec appends rows it cannot remove: it sets 80 again in `finally` | e2e |

---
