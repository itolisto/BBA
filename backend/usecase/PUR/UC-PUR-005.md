### UC-PUR-005: Submit a draft for approval

**Goal:** The purchasing assistant sends their draft for review.

**Description:** Moves a draft from `BORRADOR` to `PENDIENTE_REVISION` and opens its approval round with the creator as submitter (`Approvals.submit`). The round's step count is the database's, from the order's level (ADR-0017, amendments 2 and 5): since R3 one step for level 1 and 2, two for level 3. The order must still be valid: its supplier `ACTIVO` (BR-PUR-007), its branch, cost centre and products active (BR-PUR-006), and a quote reference when the total is above Q5,000.00 (BR-PUR-003). From now on the order's content is frozen (BR-PUR-002).

| Field | Value |
|---|---|
| Primary Actor | Purchasing assistant |
| Trigger | "Enviar a revisión" on their draft's page, confirms; or "Guardar y enviar a revisión" |

**Preconditions:** Permissions `purchase_order.read` and `purchase_order.create`; the order is `BORRADOR` and the caller created it.

**Postconditions (Success):** Status `PENDIENTE_REVISION`; `current_round_id` names round 1, `OPEN`, with `step_count` 1 or 2 and the `SUBMIT` step by the creator; `version` one higher; an `audit_event` `purchase_order.submit` with the number, the total and the level.

**Rules:** BR-PUR-001, BR-PUR-002, BR-PUR-003, BR-PUR-006, BR-PUR-007, BR-SUP-003, BR-APR-001, BR-APR-005

**Prototype:** `save('SUBMIT')` L7309 (status PENDIENTE_REVISION, audit ENVIADO_REVISION). Deliberate differences: rows of "Prototype parity".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Enviar a revisión"; the confirmation shows the total, the level and who must act next; confirms |
| 2 | Web | Sends `POST /api/v1/purchase-orders/{id}/submit` with `If-Match` |
| 3 | System | Locks the order where the id and the version match; checks it is `BORRADOR` and the caller is its creator |
| 4 | System | Reads the supplier `FOR SHARE` and checks it is `ACTIVO`; checks the branch, the cost centre and each line's product are still active; checks the quote reference when the total is above 500 000 cents |
| 5 | System | In one transaction: opens the round (`Approvals.submit`; the purchasing trigger on `approval_round` sets its step count from the order's level); sets `PENDIENTE_REVISION` and `current_round_id`; inserts the `audit_event` |
| 6 | System | Answers `200` with the order and the new `ETag` |
| 7 | Web | Shows "Se envió la orden a revisión." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `purchase_order.create` |

**E2: Not a draft** (at Step 3) `PUR_ORDER_STATUS_INVALID` (BR-PUR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The order is not `BORRADOR` (already submitted, rejected or cancelled). Answers `409` with `params.status`; nothing changes |

**E3: Not the creator** (at Step 3) `PUR_NOT_DRAFT_CREATOR` (BR-PUR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403`; nothing changes |

**E4: Supplier not active** (at Step 4) `PUR_SUPPLIER_NOT_ACTIVE` (BR-PUR-007, BR-SUP-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The supplier left `ACTIVO` since the draft was saved (deactivated, blocked, or sent back to approval by a sensitive change). Answers `422` with `params.supplier` (its code) and `params.status`; nothing changes |
| 2 | Web | Says the supplier cannot be used now; the creator may wait, change the supplier (UC-PUR-004) or cancel the draft |

**E5: A reference became inactive** (at Step 4) `PUR_REFERENCE_INACTIVE` (BR-PUR-006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The branch, the cost centre or a line's product was made inactive since the draft was saved. Answers `422` with `params.fields`, the paths of the draft's body (`branchId`, `costCenterId`, `lines[n].productId`); nothing changes |
| 2 | Web | Marks those fields; the creator corrects the draft (UC-PUR-004) |

**E6: Quote reference missing** (at Step 4) `PUR_QUOTE_REFERENCE_REQUIRED` (BR-PUR-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The total is above 500 000 cents and `quoteReference` is empty. Answers `422` with `params.threshold` 500000 and `params.total`; nothing changes |
| 2 | Web | The confirmation already warned; the creator adds the reference (UC-PUR-004) |

**E7: Stale or missing version, not found** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428`; `404` |

#### Alternative Flows

**A1: The database sets and keeps the round's step count** (at Step 5) [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Whoever inserts a `PURCHASE_ORDER` round (the application or a data fix), the trigger sets `step_count` from the order's stored `approval_level`, refuses a different count and a round for an order that is missing or not a draft; the status guard refuses `PENDIENTE_REVISION` without an `OPEN` round of the order. TC-PUR-005-08 breaks each one as the owner role |

#### API Endpoint

`POST /api/v1/purchase-orders/{id}/submit`: synchronous, no body. **`If-Match` required.** `Idempotency-Key` not used (guarded by the version: a second call finds the order `PENDIENTE_REVISION` and answers `409`).

**Headers Required:** `If-Match`, `X-XSRF-TOKEN`.

**Sample Response** `200`, `ETag: "2"`: the order with `status` `PENDIENTE_REVISION` and `round` `{ "number": 1, "status": "OPEN", "stepCount": 2, "submittedBy": "<the caller>", "validatedBy": null, "closedBy": null, "rejectionReason": null }`.

**Error codes:** `PUR_ORDER_STATUS_INVALID` (409), `PUR_NOT_DRAFT_CREATOR` (403), `PUR_SUPPLIER_NOT_ACTIVE` (422), `PUR_REFERENCE_INACTIVE` (422), `PUR_QUOTE_REFERENCE_REQUIRED` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PUR-005-01 | Submit on screen | The purchasing assistant's level-1 draft, created by the spec | "Enviar a revisión", confirm | The notice; "Pendiente de revisión"; the timeline shows the submission by the assistant | "Editar" and "Enviar a revisión" are gone | e2e |
| TC-PUR-005-02 | Submitted, step count by level | Drafts of 500 000, 500 001, 2 500 000 and 2 500 001 cents (with a quote reference), created by A | A submits each | `200`, `PENDIENTE_REVISION`, `version` +1 | Rounds `OPEN` with `step_count` 1, 1, 1 and 2 (R3) and one `SUBMIT` by A; one `audit_event` `purchase_order.submit` each with `total` and `approvalLevel` | api |
| TC-PUR-005-03 | Quote reference | A draft of 500 001 cents without a reference; one of 500 000 without | Submit each | `422 PUR_QUOTE_REFERENCE_REQUIRED` with `threshold` 500000 and `total` 500001; then `200` | The first stays `BORRADOR`, no round | api |
| TC-PUR-005-04 | Supplier no longer active | A draft whose supplier was then deactivated; one whose supplier went back to `PENDIENTE_VALIDACION` | Submit each | `422 PUR_SUPPLIER_NOT_ACTIVE` with `params.supplier` and `params.status` `INACTIVO`, then `PENDIENTE_VALIDACION` | No round | api |
| TC-PUR-005-05 | References inactive since | A draft whose branch, then a line's product, was made inactive after saving | Submit | `422 PUR_REFERENCE_INACTIVE` with `params.fields` `["branchId"]`, then `["lines[1].productId"]` | No round | api |
| TC-PUR-005-06 | Not the creator, not a draft | A draft created by A; an order already pending review | B and the administrator submit the draft; A submits the pending one | `403 PUR_NOT_DRAFT_CREATOR` twice; `409 PUR_ORDER_STATUS_INVALID` with `params.status` `PENDIENTE_REVISION` | Nothing changed | api |
| TC-PUR-005-07 | Stale version, not found, no permission | A draft at version 1 | `If-Match: "0"`; no header; another tenant's id; as a reviewer without `purchase_order.create` | `412`; `428`; `404`; `403` with `purchase_order.create` | | api |
| TC-PUR-005-09 | A round opened before R3 keeps its count (slice 12c) | A scratch database migrated to the version before `V20261207234000`, with a level-2 order pending review and its two-step round; a level-2 draft | Migrate; validate and authorise the old round through the guards; open the draft's round | Each change passes | The old order `APROBADA` with its round of 2 steps `APPROVED`; the draft's round has 1 step (ADR-0017, amendment 5) | api |
| TC-PUR-005-08 | The database keeps the round and the status | As the owner role | A `PURCHASE_ORDER` round for a level-2 order with `step_count` 2, and for a level-3 order with `step_count` 1 (R3); one for a missing order; one for an order already pending; an order set to `PENDIENTE_REVISION` with no round or with another order's round; a line inserted, updated and deleted on a pending order; the `total` of a pending order changed; a draft changed with `updated_by` not its creator; a commit whose `total` differs from the sum of the lines | The database refuses each | BR-PUR-001, BR-PUR-002 and BR-PUR-006 hold without the application (ADR-0017, amendment 2) | api |
