### UC-CLI-029: Submit a matrix draft for approval

**Goal:** The draft's creator sends the matrix's ranges to be approved by another person.

**Description:** Moves a draft from `BORRADOR` to `EN_APROBACION` and opens its approval round with the creator as submitter (`Approvals.submit`, subject `STORE_CREDIT_MATRIX`, one step: ADR-0017, amendment 21). A rejected version, back in draft, is submitted again in a new round (A2). Once submitted its ranges never change (BR-CLI-020). A draft needs at least one range.

| Field | Value |
|---|---|
| Primary Actor | Matrix preparer (the draft's creator) |
| Trigger | "Enviar a aprobación" on the draft, confirms |

**Preconditions:** Permission `store_credit_matrix.prepare`; the version is `BORRADOR` and the caller created it.

**Postconditions (Success):** Status `EN_APROBACION`; `current_round_id` names a new round, `OPEN`, `step_count` 1, with the `SUBMIT` step by the creator; `version` one higher; an `audit_event` `store_credit_matrix.submit` with the number and the round's number.

**Rules:** BR-CLI-020, BR-CLI-019, BR-APR-001, BR-APR-002, BR-APR-005

**Prototype:** none (V270 saves with no approval, L28866-28871; parity table "V270 (`PlanillaBBA`, slice A1)").

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Enviar a aprobación"; the confirmation says who approves (`store_credit_matrix.approve`, never the submitter) and that the ranges then freeze; confirms |
| 2 | Web | Sends `POST /api/v1/store-credit-matrices/{id}/submit` with `If-Match` |
| 3 | System | Locks the version `FOR NO KEY UPDATE` where the id and the version match; checks it is `BORRADOR`, the caller is its creator, and it has at least one range |
| 4 | System | In one transaction: opens the round (`Approvals.submit`; the database sets its count, 1); sets `EN_APROBACION` and `current_round_id`; inserts the `audit_event` |
| 5 | System | Answers `200` with the version and its new `ETag` |
| 6 | Web | Shows "Se envió la matriz a aprobación." and the round in the `bba-stepper` |

#### Error Flows

**E1: Not the creator** (at Step 3) `CLI_MATRIX_NOT_DRAFT_CREATOR` (BR-CLI-020): `403`. Without `store_credit_matrix.prepare`: `403 AUTH_FORBIDDEN` (BR-APR-005).

**E2: Not a draft** (at Step 3) `CLI_MATRIX_STATUS_INVALID` (BR-CLI-020): `409` with `params.status`.

**E3: No range** (at Step 3) [api] `CLI_MATRIX_RANGES_INVALID` (BR-CLI-019): `422` with `params.row` 0 and `params.reason` `EMPTY`. Unreachable through UC-CLI-027 and UC-CLI-028 (a draft is created with ranges and a save of none is refused); the database's guard refuses `EN_APROBACION` for a matrix with no range too (TC-CLI-029-03).

**E4: Stale or missing version, not found** [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`: `412`; `428`; `404`.

#### Alternative Flows

**A1: The database ties the status to the round** (at Step 4) [api]: whoever writes it, `store_credit_matrix_guard` lets `EN_APROBACION` name only an `OPEN` `STORE_CREDIT_MATRIX` round of the version submitted by its creator (TC-CLI-030-06).

**A2: Resubmission** (at Step 4): a version rejected (UC-CLI-033) is back in `BORRADOR`; its creator changes its ranges (UC-CLI-028) and submits it again, which opens a new round (number 2, and so on); the earlier rounds stay `REJECTED` with their reasons.

#### API Endpoint

`POST /api/v1/store-credit-matrices/{id}/submit`: synchronous, no body. **`If-Match` required.** `Idempotency-Key` not used (guarded by the version: a second call finds it `EN_APROBACION` and answers `409`). `200` with the version and `ETag`.

**Error codes:** `AUTH_FORBIDDEN` (403), `CLI_MATRIX_NOT_DRAFT_CREATOR` (403), `CLI_MATRIX_STATUS_INVALID` (409), `CLI_MATRIX_RANGES_INVALID` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-CLI-029-01 | Prepare and submit on screen | The demo company; `comercial@` (`store_credit_matrix.prepare`); no version in the works | "Descuentos por planilla", tab "Matriz general de cuotas": "Nueva versión"; "Agregar rango" and types a ceiling and the two counts; "Guardar"; "Enviar a aprobación", confirms | The draft is saved with its ranges, then "En aprobación" with its round | The ranges are no longer editable; in `finally` the version is rejected by `finanzas@` and discarded by `comercial@`, so the company is free again | e2e |
| TC-CLI-029-02 | Submit | U's draft with ranges | `POST …/submit` as U | `200 EN_APROBACION` | Round 1 `OPEN`, `stepCount` 1, submitted by U; `audit_event` `store_credit_matrix.submit`; a `PUT …/ranges` now answers `409 CLI_MATRIX_STATUS_INVALID` | api |
| TC-CLI-029-03 | Refusals | A draft of U whose ranges were deleted as the owner role; a version in approval | As V; the empty draft as U; as U on the version in approval | `403 CLI_MATRIX_NOT_DRAFT_CREATOR`; `422 CLI_MATRIX_RANGES_INVALID` `row` 0, `reason` `EMPTY`; `409 CLI_MATRIX_STATUS_INVALID` | As the owner role the empty draft set `EN_APROBACION` is refused | api |
| TC-CLI-029-04 | Resubmission after a rejection | A version rejected (UC-CLI-033) | U changes a range and submits | `200`, round 2 `OPEN` | Round 1 stays `REJECTED` with its reason | api |
| TC-CLI-029-05 | Concurrency, permission and tenant | | A stale `If-Match`; none; a user without `store_credit_matrix.prepare`; another company's id | `412`; `428`; `403`; `404` | | api |

---
