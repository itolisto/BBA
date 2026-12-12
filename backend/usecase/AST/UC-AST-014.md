### UC-AST-014: Reject an asset's movement

**Goal:** Another holder of `fixed_asset.move` refuses a movement with a reason; the asset stays as it is.

**Description:** A `PENDIENTE` movement's round is rejected with a reason (1 to 500 characters; the engine bars the requester, BR-APR-002); the movement becomes `RECHAZADO` with the reason, the decider and the time, and keeps its number. The asset is unchanged and may be requested again as a new movement (one round per movement, never resubmitted, BR-AST-016).

| Field | Value |
|---|---|
| Primary Actor | Asset mover |
| Trigger | "Rechazar" on a row of "Por autorizar" |

**Preconditions:** Permission `fixed_asset.move`; the movement `PENDIENTE`; the decider is not its requester.

**Postconditions (Success):** The movement `RECHAZADO`, `version` + 1, with `rejectReason`, `decidedBy`, `decidedAt`; its round `REJECTED`; an `audit_event` `fixed_asset_movement.reject` (INFO) with the reason.

**Rules:** BR-AST-016, BR-AST-017, BR-APR-001, BR-APR-002

**Prototype:** V231 L21623 ("autorización").

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Rechazar" on the row: the dialog asks "Motivo del rechazo"; "Rechazar" |
| 2 | Web | Sends `POST /api/v1/fixed-asset-movements/{id}/reject` with `{ "reason": "…" }` and `If-Match` |
| 3 | System | Checks the permission and the body; locks the movement's asset, then the movement; checks the version and that it is `PENDIENTE` |
| 4 | System | Rejects the round with the reason (`Approvals.reject`) |
| 5 | System | Sets the movement `RECHAZADO`; writes `fixed_asset_movement.reject` |
| 6 | System | Answers `200` with the movement, `ETag: "2"` |
| 7 | Web | "Movimiento rechazado."; the row leaves the tray |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `fixed_asset.move` |

**E2: Invalid body, not found, stale or missing version** (at Step 3) [api] `VALIDATION_FAILED`, `RESOURCE_NOT_FOUND`, `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `reason` missing, blank or above 500 characters, or another field: `400`; an unknown movement or another company's: `404`; `If-Match` stale: `412`; missing: `428` |

**E3: Already decided** (at Step 3) `AST_MOVEMENT_STATUS_INVALID` (BR-AST-016)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.status` |

**E4: The requester rejects it** (at Step 4) `APR_SEGREGATION_OF_DUTIES` (BR-APR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.step` `REJECT` and `params.role` `SUBMITTER` |

**E5: Waited too long for a lock** (at Steps 3 to 5) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `503` with `Retry-After: 1` |

#### Alternative Flows

**A1: The user cancels** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Cancelar". Nothing is sent |

#### API Endpoint

`POST /api/v1/fixed-asset-movements/{id}/reject`: synchronous. **`If-Match` required.** Body `{ "reason": "…" }`. The lock order of UC-AST-013.

**Sample Response** `200`, `ETag: "2"`: the movement as UC-AST-011, `status` `RECHAZADO`, `rejectReason`, `decidedBy`, `decidedByName`, `decidedAt`.

**Error codes:** `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `AST_MOVEMENT_STATUS_INVALID` (409), `APR_SEGREGATION_OF_DUTIES` (422), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-AST-014-01 | A transfer rejected | A waiting transfer | Reject it with a padded reason as another holder; request the asset again | `200`, `ETag: "2"`, `RECHAZADO` with the trimmed reason, no `effectiveDate`; `201` `MAF-2026-000002` | The asset unchanged (`version` 1, no `last_movement_id`); the round `REJECTED`; one `audit_event` `fixed_asset_movement.reject` | api |
| TC-AST-014-02 | The reason (E2) | A waiting transfer | `{}`; a blank reason; 501 characters | `400` with `REQUIRED`, `REQUIRED`, `TOO_LONG` on `reason` | | api |
| TC-AST-014-03 | Refusals and isolation (E3, E4) | A waiting transfer | Reject it as its requester; again once decided; as another company | `422`; `409`; `404` | Covered by TC-AST-013-02, TC-AST-013-04 and TC-AST-013-07 | api |
| TC-AST-014-04 | A transfer rejected on screen | A transfer requested by the accountant | As the finance manager: "Rechazar", "Motivo del rechazo", "Rechazar"; open "Historial" | "Movimiento rechazado."; the row `Rechazado` with its reason | | e2e |
