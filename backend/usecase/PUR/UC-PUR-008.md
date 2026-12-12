### UC-PUR-008: Reject a purchase order

**Goal:** The reviewer, or the authoriser of the order's level, turns a submitted order down with the reason.

**Description:** Moves a `PENDIENTE_REVISION` or `PENDIENTE_AUTORIZACION` order to `RECHAZADA` with a reason (1 to 500 characters), closing the round `REJECTED` (`Approvals.reject`). It needs the permission of the step it replaces ("Who takes the next step", R3): a step awaiting the review needs `purchase_order.review` (a level-1 order's single step takes `purchase_order.approve` too); a step awaiting the authorisation, a level-2 order's single step included, needs `purchase_order.approve`, and `purchase_order.approve_unlimited` too at level 3 (ADR-0017: "a rejection needs the permission of the step it replaces"). The submitter cannot reject (the engine, BR-APR-002), and at authorisation the reviewer cannot either (BR-PUR-002; checked by purchasing, since the engine lets a validator reject). A rejected order is terminal: the buyer creates a new one.

| Field | Value |
|---|---|
| Primary Actor | Purchasing reviewer or logistics manager (management at level 3) |
| Trigger | "Rechazar" on the order's page, writes the reason, confirms |

**Preconditions:** Permission `purchase_order.read`, and the permission of the status (above); the order is `PENDIENTE_REVISION` or `PENDIENTE_AUTORIZACION`.

**Postconditions (Success):** Status `RECHAZADA`; the round `REJECTED` with the `REJECT` step and its reason; `version` one higher; an `audit_event` `purchase_order.reject` (WARNING) with the number, the status it left and the reason.

**Rules:** BR-PUR-001, BR-PUR-002, BR-APR-002, BR-APR-005

**Prototype:** `bba34POReject` L7319, the button of `actionButtons` L7312. Deliberate differences: rows of "Prototype parity".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Rechazar"; a dialog asks for "Motivo del rechazo" (required, up to 500 characters); confirms |
| 2 | Web | Sends `POST /api/v1/purchase-orders/{id}/reject` with `{ "reason": "…" }` and `If-Match` |
| 3 | System | Refuses a caller with neither `purchase_order.review` nor `purchase_order.approve` before reading the order; validates the reason; locks the order by its id; checks the status, then the permission of the step awaited (the status, the round's step count and the level), then the version (the permission depends on the status, so the status is read first); at `PENDIENTE_AUTORIZACION`, checks the caller is not the round's validator |
| 4 | System | In one transaction: adds the `REJECT` step with the reason (`Approvals.reject`, which applies BR-APR-002 and closes the round `REJECTED`); sets `RECHAZADA`; inserts the `audit_event` |
| 5 | System | Answers `200` with the order and the new `ETag` |
| 6 | Web | Shows "Se rechazó la orden."; the page shows the reason |

#### Error Flows

**E1: No permission for the step** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005, BR-PUR-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Neither `purchase_order.review` nor `purchase_order.approve`: `403` with `params.permission` `purchase_order.review`, before the order is read, so its existence and status do not show. Since R3 (slice 12c) the permission is the step's ("Who takes the next step"): a one-step level-1 round takes either code; a one-step level-2 round needs `purchase_order.approve` (`403` naming it); a two-step round pending review without `purchase_order.review`: `403` naming it. Pending authorisation without `purchase_order.approve`: `403` naming it; at level 3 without `purchase_order.approve_unlimited`: `403` naming it. The endpoint is open to any session; this check is the use case's, since the permission depends on the status and the level (as UC-SUP-007) |

**E2: No reason** (at Step 3) `VALIDATION_FAILED` (BR-PUR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `reason` absent, `null` or blank: `REQUIRED`; over 500 characters: `TOO_LONG`; any other field: `UNKNOWN_FIELD` |

**E3: Segregation of duties** (at Step 4) `APR_SEGREGATION_OF_DUTIES` (BR-APR-002, BR-PUR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The rejecter submitted the round: `422` with `params.step` `REJECT` and `params.role` `SUBMITTER` (the engine). Pending authorisation, the rejecter reviewed it: `422` with `params.step` `REJECT` and `params.role` `VALIDATOR` (purchasing, before calling the engine). Nothing changes |

**E4: Wrong status** (at Step 3) `PUR_ORDER_STATUS_INVALID` (BR-PUR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Neither pending status: `409` with `params.status` |

**E5: Stale or missing version, not found** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428`; `404` |

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/purchase-orders/{id}/reject`: synchronous. **`If-Match` required.** `Idempotency-Key` not used (guarded by the version). Body `{ "reason": "…" }` (1 to 500 characters). Access: any session, the permission checked by status and level (E1).

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "2"`

```json
{ "reason": "El precio cotizado supera el de la última compra; solicitar otra cotización." }
```

**Sample Response** `200`, `ETag: "3"`: the order with `status` `RECHAZADA`, `round.status` `REJECTED`, `round.closedBy` the caller and `round.rejectionReason` the reason.

**Error codes:** `VALIDATION_FAILED` (400), `APR_SEGREGATION_OF_DUTIES` (422), `PUR_ORDER_STATUS_INVALID` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PUR-008-01 | Reject on screen | An order the spec creates and submits as the purchasing assistant | The reviewer opens it, "Rechazar", writes a reason, confirms | The notice; "Rechazada" with the reason | No action is left on the page; the assistant's page shows the reason too | e2e |
| TC-PUR-008-02 | Rejected at review | Submitted by A | B (`purchase_order.review`) rejects with a reason | `200`, `RECHAZADA` | Round `REJECTED` with the reason on its `REJECT` step; one `audit_event` `purchase_order.reject` WARNING with the reason and `fromStatus` `PENDIENTE_REVISION` | api |
| TC-PUR-008-03 | Rejected at authorisation, permission by level | A level-2 order submitted by A (one step, R3) and a level-3 one submitted by A and reviewed by B | B (`purchase_order.review` only) rejects the level-2 one (`403` naming `purchase_order.approve`); C (`purchase_order.approve` only) rejects the level-2 one, then the level-3 one; D (both permissions) rejects the level-3 one | `200`; `403 AUTH_FORBIDDEN` with `params.permission` `purchase_order.approve_unlimited`; `200` | The level-3 order unchanged after the `403` | api |
| TC-PUR-008-04 | Permission by status | A level-3 order pending review; pending authorisation; a level-1 order pending review; a reader with `purchase_order.read` only | The reader rejects the first and a random id; the logistics manager (no `purchase_order.review`) the first; the reviewer (no `purchase_order.approve`) the second; the logistics manager the level-1 one | `403` naming `purchase_order.review` both times for the reader (no `404`); `403` with `purchase_order.review`; `403` with `purchase_order.approve`; `200` (R3: either code at a level-1 order's single step) | Nothing changed but the level-1 one | api |
| TC-PUR-008-05 | Segregation | Submitted by A; a level-3 one (two steps, R3) submitted by A and reviewed by B (B given `purchase_order.approve` and `purchase_order.approve_unlimited`) | A rejects the first; B rejects the second | `422 APR_SEGREGATION_OF_DUTIES` with `params.step` `REJECT` and `params.role` `SUBMITTER`, then `VALIDATOR` | Rounds still `OPEN` | api |
| TC-PUR-008-06 | Reason, status, version, tenant | Pending review at version 2; an approved order; an order of tenant B | `{}`; `{ "reason": "  " }`; 501 characters; reject the approved one; `If-Match: "1"`; no header; B's id as a user of A | `400` with `REQUIRED` twice and `TOO_LONG`; `409 PUR_ORDER_STATUS_INVALID`; `412`; `428`; `404` | Nothing changed | api |
