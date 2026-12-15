### UC-REP-014: Submit a budget version for approval

**Goal:** The draft's creator sends the year's figures to be approved by another person.

**Description:** Moves a draft from `BORRADOR` to `EN_APROBACION` and opens its approval round with the creator as submitter (`Approvals.submit`, subject `BUDGET`, one step: ADR-0017, amendment 7). A rejected version, back in draft, is submitted again in a new round. Once submitted its lines never change (BR-REP-015).

| Field | Value |
|---|---|
| Primary Actor | Budget preparer (the draft's creator) |
| Trigger | "Enviar a aprobación" on the draft's page, confirms |

**Preconditions:** Permission `budget.prepare`; the version is `BORRADOR` and the caller created it.

**Postconditions (Success):** Status `EN_APROBACION`; `current_round_id` names a new round, `OPEN`, `step_count` 1, with the `SUBMIT` step by the creator; `version` one higher; an `audit_event` `budget_version.submit` with the year, the number and the round's number.

**Rules:** BR-REP-015, BR-REP-016, BR-REP-018, BR-APR-001, BR-APR-002, BR-APR-005

**Prototype:** none (parity table "Presupuestos (slice 18c)").

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Enviar a aprobación"; the confirmation says who approves (`budget.approve`, never the submitter) and that the lines then freeze; confirms |
| 2 | Web | Sends `POST /api/v1/budget-versions/{id}/submit` with `If-Match` |
| 3 | System | Locks the version where the id and the version match; checks it is `BORRADOR`, the caller is its creator, its year from the current −3 to +5, and it has a line |
| 4 | System | For a modification, checks the closed months again (BR-REP-018) |
| 5 | System | In one transaction: opens the round (`Approvals.submit`; the database sets its count, 1); sets `EN_APROBACION` and `current_round_id`; inserts the `audit_event` |
| 6 | System | Answers `200` with the version and its new `ETag` |
| 7 | Web | Shows "Se envió el presupuesto a aprobación." |

#### Error Flows

**E1: Not the creator** (at Step 3) `REP_BUDGET_NOT_DRAFT_CREATOR` (BR-REP-016): `403`. Without `budget.prepare`: `403 AUTH_FORBIDDEN` (BR-APR-005).

**E2: Not a draft** (at Step 3) `REP_BUDGET_STATUS_INVALID` (BR-REP-015): `409` with `params.status`.

**E3: A year out of range** (at Step 3) `REP_BUDGET_YEAR_INVALID` (BR-REP-015): `422` with `params.year`, `params.min`, `params.max`.

**E4: A closed month changed** (at Step 4) `REP_BUDGET_PAST_MONTH_CHANGED` (BR-REP-018): for the current or a later year, a period closed since the draft was saved and the draft differs there: `422` with `params.accountId`, `params.month`; the creator corrects the draft.

**E5: No line** (at Step 3) `REP_BUDGET_EMPTY` (BR-REP-015): `422`.

**E6: Stale or missing version, not found** [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`: `412`; `428`; `404`.

#### Alternative Flows

**A1: The database ties the status to the round** (at Step 5) [api]: whoever writes it, `budget_version_guard` lets `EN_APROBACION` name only an `OPEN` `BUDGET` round of the version submitted by its creator (TC-REP-015-06).

#### API Endpoint

`POST /api/v1/budget-versions/{id}/submit`: synchronous, no body. **`If-Match` required.** `Idempotency-Key` not used (guarded by the version: a second call finds it `EN_APROBACION` and answers `409`). `200` with the version and `ETag`.

**Error codes:** `AUTH_FORBIDDEN` (403), `REP_BUDGET_NOT_DRAFT_CREATOR` (403), `REP_BUDGET_STATUS_INVALID` (409), `REP_BUDGET_YEAR_INVALID` (422), `REP_BUDGET_PAST_MONTH_CHANGED` (422), `REP_BUDGET_EMPTY` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-REP-014-01 | Submit | U's draft with lines | `POST …/submit` as U | `200 EN_APROBACION` | Round 1 `OPEN`, `stepCount` 1, submitted by U; `audit_event` `budget_version.submit`; a `PUT …/lines` now answers `409` | api |
| TC-REP-014-02 | Refusals | U's empty draft; U's draft of a year out of range (a fixture); a version in approval | As V; as U on each | `403 REP_BUDGET_NOT_DRAFT_CREATOR`; `422 REP_BUDGET_EMPTY`; `422 REP_BUDGET_YEAR_INVALID`; `409` | | api |
| TC-REP-014-03 | A month closed after the save (BR-REP-018) | A modification saved with March changed; March then closed | `POST …/submit` | `422 REP_BUDGET_PAST_MONTH_CHANGED` `month` 3 | | api |
| TC-REP-014-04 | Resubmission after a rejection | A version rejected (UC-REP-015) | U changes a line and submits | `200`, round 2 `OPEN`; round 1 stays `REJECTED` | | api |
| TC-REP-014-05 | Concurrency and tenant | | A stale `If-Match`; none; another company's id | `412`; `428`; `404` | | api |

---
