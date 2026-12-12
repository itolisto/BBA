### UC-INV-034: Reject a stock adjustment

**Goal:** Another person rejects a requested adjustment, with a reason.

**Description:** Moves an adjustment from `PENDIENTE` to `RECHAZADO` with its reason, when the person is not its requester (BR-APR-002). Nothing moves and nothing posts. A rejected adjustment keeps its number and is never reopened; the requester asks again.

| Field | Value |
|---|---|
| Primary Actor | Approver |
| Trigger | "Rechazar" on the adjustment, writes the reason, confirms |

**Preconditions:** Permissions `stock_adjustment.read` and `stock_adjustment.approve`; the adjustment is `PENDIENTE`.

**Postconditions (Success):** The adjustment `RECHAZADO` with `rejection_reason`; the round `REJECTED` with the `REJECT` step by that person and its reason; `version` one higher; an `audit_event` `stock_adjustment.reject` (WARNING) with the number and the reason.

**Rules:** BR-INV-030, BR-APR-002, BR-APR-005

**Prototype:** V231's rejection of an adjustment.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Rechazar"; the dialog asks for the reason (1 to 500 characters); confirms |
| 2 | Web | Sends `POST /api/v1/stock-adjustments/{id}/reject` with `If-Match` |
| 3 | System | Validates the body; locks the adjustment where the id and version match; checks it is `PENDIENTE` |
| 4 | System | Adds the `REJECT` step with the reason (`Approvals.reject`, BR-APR-002); sets `RECHAZADO` and the reason; inserts the `audit_event` |
| 5 | System | Answers `200` with the adjustment and the new `ETag` |
| 6 | Web | Shows "Se rechazó el ajuste." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `stock_adjustment.approve` |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-INV-030)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `REQUIRED` (`reason` missing or blank), `TOO_LONG` (over 500), `INVALID_FORMAT` (control characters), `UNKNOWN_FIELD` |

**E3: Wrong status** (at Step 3) `INV_ADJUSTMENT_STATUS_INVALID` (BR-INV-030)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Not `PENDIENTE`: `409` with `params.status` |

**E4: Segregation of duties** (at Step 4) `APR_SEGREGATION_OF_DUTIES` (BR-APR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The requester rejects their own request: `422` with `params.step` `REJECT` and `params.role` `SUBMITTER`. (A requester who changes their mind waits for another person: an adjustment has no withdrawal, as a transfer has none) |

**E5: Stale or missing version, not found** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412`; `428`; `404` |

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/stock-adjustments/{id}/reject`: synchronous. **`If-Match` required.** Body: `{ "reason": "…" }`.

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Response** `200`, `ETag: "2"`: UC-INV-031's shape with `status` `RECHAZADO`, `rejectionReason`, the round `REJECTED`.

**Error codes:** `VALIDATION_FAILED` (400), `INV_ADJUSTMENT_STATUS_INVALID` (409), `APR_SEGREGATION_OF_DUTIES` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-034-01 | Reject on screen | In the second demo company, an adjustment the spec requests as the assistant | The logistics manager "Rechazar", a reason, confirms | The notice; "Rechazado" with the reason | No stock moved | e2e |
| TC-INV-034-02 | Reject, round, audit | A pending adjustment by A | B rejects with a reason | `200`, `RECHAZADO`, `version` +1 | `rejectionReason`; round `REJECTED` with `REJECT` by B and the reason; one `audit_event` `stock_adjustment.reject` WARNING; no entry, no movement | api |
| TC-INV-034-03 | Refusals | A pending adjustment by B (who holds `.create` and `.approve`); one by A; an applied one | B rejects its own; no reason; 501 characters; reject the applied one; `If-Match: "0"`; as A (without `.approve`) | `422 APR_SEGREGATION_OF_DUTIES`; `400` `REQUIRED`; `400` `TOO_LONG`; `409 INV_ADJUSTMENT_STATUS_INVALID`; `412`; `403` | Nothing changed | api |
