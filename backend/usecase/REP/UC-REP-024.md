### UC-REP-024: Reject a budget version

**Goal:** A person other than the preparer sends the year's figures back with a reason, for their creator to correct.

**Description:** One step after the submission (ADR-0017, amendment 7), the alternative to UC-REP-015. Closes the round `REJECTED` with its reason and returns the version to `BORRADOR`; its creator corrects it (UC-REP-013) and submits it again in a new round (UC-REP-014), or discards it (UC-REP-023). The submitter never rejects (BR-APR-002). No year check: a rejection only returns a version to its creator, so a past year's version in approval can be rejected and then discarded.

| Field | Value |
|---|---|
| Primary Actor | Budget approver |
| Trigger | "Rechazar" on a version in approval, types the reason, confirms |

**Preconditions:** Permission `budget.approve`; the version is `EN_APROBACION`; the caller did not submit its round.

**Postconditions (Success):** The round `REJECTED` with the `REJECT` step by the caller and its reason; the version `BORRADOR`; `version` one higher; an `audit_event` `budget_version.reject` with the reason.

**Rules:** BR-REP-015, BR-REP-016, BR-APR-001, BR-APR-002, BR-APR-005

**Prototype:** none (parity table "Presupuestos (slice 18c)").

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Rechazar", types the reason, confirms |
| 2 | Web | Sends `POST /api/v1/budget-versions/{id}/reject` with `If-Match` and `{ reason }` |
| 3 | System | Validates the reason; locks the version `FOR NO KEY UPDATE` where the id and the version match, then its round; checks it is `EN_APROBACION` |
| 4 | System | In one transaction: `Approvals.reject` with the reason (the engine refuses the submitter, BR-APR-002); sets `BORRADOR`; inserts the `audit_event` |
| 5 | System | Answers `200` with the version and its new `ETag` |
| 6 | Web | Shows the rejected round with its reason; the draft is editable again by its creator |

#### Error Flows

**E1: Segregation of duties** (at Step 4) `APR_SEGREGATION_OF_DUTIES` (BR-APR-002, BR-REP-016): the caller submitted the round: `422` with `params.step` `REJECT` and `params.role` `SUBMITTER`. Without `budget.approve`: `403 AUTH_FORBIDDEN` (BR-APR-005).

**E2: Not in approval** (at Step 3) `REP_BUDGET_STATUS_INVALID` (BR-REP-015): `409` with `params.status`.

**E3: No reason** (at Step 3) [api] `VALIDATION_FAILED` (BR-REP-016): no `reason`, or under 5 or over 500 characters: `400` with `fieldErrors` `reason` `REQUIRED`, `TOO_SHORT` or `TOO_LONG`.

**E4: Stale or missing version, not found** [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`: `412`; `428`; `404`.

#### Alternative Flows

**A1: The database ties the status to the round** [api]: `budget_version_guard` lets `BORRADOR` follow `EN_APROBACION` only with the version's round `REJECTED` (TC-REP-015-06).

#### API Endpoint

`POST /api/v1/budget-versions/{id}/reject`: synchronous, body `{ "reason": "Revisar los gastos de personal" }`. **`If-Match` required**; no `Idempotency-Key` (guarded by the version). `200` with the version and `ETag`.

**Error codes:** `AUTH_FORBIDDEN` (403), `APR_SEGREGATION_OF_DUTIES` (422), `REP_BUDGET_STATUS_INVALID` (409), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-REP-024-01 | Reject and resubmit | A version in approval submitted by U | Reject as A without a reason; with one; U changes a line and resubmits | `400 VALIDATION_FAILED`; `200 BORRADOR`, round `REJECTED` with the reason; a new round `OPEN` | `audit_event` `budget_version.reject` | api |
| TC-REP-024-02 | Refusals | A version submitted by U (also `budget.approve`); a draft | Reject as U; the draft; a user without `budget.approve`; a stale `If-Match`; another company's id | `422 APR_SEGREGATION_OF_DUTIES` `SUBMITTER`; `409`; `403`; `412`; `404` | | api |
