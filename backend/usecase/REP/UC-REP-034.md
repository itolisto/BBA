### UC-REP-034: Create a segment

**Goal:** A line manager or a preparer opens a segment to build or to change cells of a year.

**Description:** *V270, N-25 (T-BUD B2).* Creates a `BORRADOR` segment of a year, `INICIAL` or `AJUSTE`, with the next number of the year and its scope (1 to 300 characters). The creator is its first editor. An `AJUSTE` starts from the version in force, so the year needs one; the segment records it as its base (`based_on`).

| Field | Value |
|---|---|
| Primary Actor | Line manager (`budget_segment.prepare`) or preparer (`budget.prepare`) |
| Trigger | "Nuevo segmento" in "Ampliaciones o disminuciones" or "Aprobación" |

**Preconditions:** Permission `budget_segment.prepare` or `budget.prepare`; the year from the current fiscal year −3 to +5.

**Postconditions (Success):** A `budget_segment` row `BORRADOR`, version 1, and its creator as an editor; an `audit_event` `budget_segment.create`.

**Rules:** BR-REP-030, BR-REP-031, BR-REP-015

**Prototype:** V270 `bgSegments` (the segment workflow of the budget manual), the approval key not ported.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Picks the year and the kind, writes the scope |
| 2 | Web | Sends `POST /api/v1/budget-segments` with `Idempotency-Key` |
| 3 | System | Validates the body and the year, takes the year's advisory lock, reads the version in force |
| 4 | System | Inserts the segment with number = the year's highest + 1, adds its creator as an editor and writes the `audit_event` |
| 5 | System | Answers `201` with the segment, `Location` and `ETag` |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN` (BR-APR-005): `403` with `params.permission` `budget_segment.prepare`.

**E2: Invalid body** (at Step 3) [api] `VALIDATION_FAILED`: `year` (`REQUIRED`, `INVALID_FORMAT`), `kind` not `INICIAL` or `AJUSTE`, `scope` empty or over 300: `400`.

**E3: A year out of range** (at Step 3) `REP_BUDGET_YEAR_INVALID` (BR-REP-015): `422` with `params.year`, `params.min`, `params.max`.

**E4: An adjustment with no version in force** (at Step 3) `REP_BUDGET_NO_VERSION_IN_FORCE` (BR-REP-030): `409` with `params.year`; an `INICIAL` segment is the way to start.

#### Alternative Flows

**A1: Same key** [api]: the `Idempotency-Key` answers the same segment again.

#### API Endpoint

`POST /api/v1/budget-segments`: synchronous, `Idempotency-Key` required. Body `{ "year": 2027, "kind": "AJUSTE", "scope": "Línea Seguridad" }`. `201` with UC-REP-033's body, `Location`, `ETag`.

**Error codes:** `AUTH_FORBIDDEN` (403), `VALIDATION_FAILED` (400), `REP_BUDGET_YEAR_INVALID` (422), `REP_BUDGET_NO_VERSION_IN_FORCE` (409), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409)

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-REP-034-01 | Create | A version in force of the year | A manager creates; a preparer creates | `201` each; numbers 1 and 2; `basedOn` 1; the creator the only editor | `audit_event` `budget_segment.create` with the scope | api |
| TC-REP-034-02 | Refusals | No version in force; a year 2000; a kind `OTRO`; an empty scope; a user with `budget.read` only | `POST` each | `409 REP_BUDGET_NO_VERSION_IN_FORCE`; `422 REP_BUDGET_YEAR_INVALID`; `400 VALIDATION_FAILED` ×2; `403` with `params.permission` `budget_segment.prepare` | An `INICIAL` segment is created without a version in force | api |
| TC-REP-034-03 | A manager creates and sends a segment on screen | `logistica@` manages a business line (the demo) | "Nuevo segmento" of an adjustment, a cell of their line changed, "Enviar" | The segment is `En aprobación` and appears in "Aprobación" |  | e2e |

---
