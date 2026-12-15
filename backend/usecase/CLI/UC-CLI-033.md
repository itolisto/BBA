### UC-CLI-033: Reject a matrix version

**Goal:** A person other than the preparer sends the matrix's ranges back with a reason, for their creator to correct.

**Description:** One step after the submission (ADR-0017, amendment 21), the alternative to UC-CLI-030. Closes the round `REJECTED` with its reason and returns the version to `BORRADOR`; its creator corrects it (UC-CLI-028) and submits it again in a new round (UC-CLI-029), or discards it (UC-CLI-032). The submitter never rejects (BR-APR-002), the administrator bound like anyone. The second half of the task list's UC-CLI-030, split one operation per use case (`scripts/contract-check.py`).

| Field | Value |
|---|---|
| Primary Actor | Matrix approver |
| Trigger | "Rechazar" on a version in approval, types the reason, confirms |

**Preconditions:** Permission `store_credit_matrix.approve`; the version is `EN_APROBACION`; the caller did not submit its round.

**Postconditions (Success):** The round `REJECTED` with the `REJECT` step by the caller and its reason; the version `BORRADOR`; `version` one higher; an `audit_event` `store_credit_matrix.reject` with the reason.

**Rules:** BR-CLI-020, BR-APR-001, BR-APR-002, BR-APR-005

**Prototype:** none (parity table "V270 (`PlanillaBBA`, track T-AR slice A1)" in `UseCase-CLI.md`).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Rechazar", types the reason, confirms |
| 2 | Web | Sends `POST /api/v1/store-credit-matrices/{id}/reject` with `If-Match` and `{ "reason": "Revisar los plazos de la primera compra" }` |
| 3 | System | Validates the reason; locks the version `FOR NO KEY UPDATE` where the id and the version match, then its round; checks it is `EN_APROBACION` |
| 4 | System | In one transaction: `Approvals.reject` with the reason (the engine refuses the submitter, BR-APR-002); sets `BORRADOR`; inserts the `audit_event` |
| 5 | System | Answers `200` with the version and its new `ETag` |
| 6 | Web | Shows the rejected round with its reason; the draft is editable again by its creator |

#### Error Flows

**E1: Segregation of duties** (at Step 4) `APR_SEGREGATION_OF_DUTIES` (BR-APR-002, BR-CLI-020): the caller submitted the round: `422` with `params.step` `REJECT` and `params.role` `SUBMITTER`; nothing changes, the administrator included. Without `store_credit_matrix.approve`: `403 AUTH_FORBIDDEN` (BR-APR-005).

**E2: Not in approval** (at Step 3) `CLI_MATRIX_STATUS_INVALID` (BR-CLI-020): `409` with `params.status`.

**E3: No reason** (at Step 3) [api] `VALIDATION_FAILED` (BR-CLI-020): no `reason`, or under 5 or over 500 characters: `400` with `fieldErrors` `reason` `REQUIRED`, `TOO_SHORT` or `TOO_LONG`.

**E4: Stale or missing version, not found** [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`: `412`; `428`; `404`.

#### Alternative Flows

**A1: The database ties the status to the round** [api]: `store_credit_matrix_guard` lets `BORRADOR` follow `EN_APROBACION` only with the version's round `REJECTED` (TC-CLI-030-06).

#### API Endpoint

`POST /api/v1/store-credit-matrices/{id}/reject`: synchronous, body `{ "reason": "…" }` (5 to 500 characters). **`If-Match` required**; no `Idempotency-Key` (guarded by the version). `200` with the version and `ETag`.

**Error codes:** `AUTH_FORBIDDEN` (403), `APR_SEGREGATION_OF_DUTIES` (422), `CLI_MATRIX_STATUS_INVALID` (409), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-CLI-033-01 | Reject and resubmit | A version in approval submitted by U | Reject as A without a reason; with one; U changes a range and resubmits | `400 VALIDATION_FAILED`; `200 BORRADOR`, round `REJECTED` with the reason; a new round `OPEN` | `audit_event` `store_credit_matrix.reject` with the reason | api |
| TC-CLI-033-02 | Refusals | A version submitted by U (also `store_credit_matrix.approve`); a draft | Reject as U; the draft; a user without `store_credit_matrix.approve`; a stale `If-Match`; none; another company's id | `422 APR_SEGREGATION_OF_DUTIES` `step` `REJECT`, `role` `SUBMITTER`; `409`; `403`; `412`; `428`; `404` | | api |

---
