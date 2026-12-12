### UC-PUR-006: Review a purchase order

**Goal:** The purchasing reviewer checks a submitted order: at level 1 this approves it; at level 3 it goes on to authorisation; a level-2 order is not the review's (R3).

**Description:** For a `PENDIENTE_REVISION` order whose supplier is still `ACTIVO` (BR-PUR-007), the round's own step count decides ("Who takes the next step", R3 since slice 12c): on a one-step round of a level-1 order the review is the round's single `APPROVE` step (`Approvals.approve`), the round closes `APPROVED` and the order is `APROBADA`; on a two-step round (level 3, or a level-2 round opened before R3) it is the `VALIDATE` step (`Approvals.validate`) and the order is `PENDIENTE_AUTORIZACION` (BR-PUR-001); a one-step round of a level-2 order is the authorisation's, so the review is refused (E6). The reviewer cannot be the submitter (BR-APR-002, kept by the engine and its trigger).

| Field | Value |
|---|---|
| Primary Actor | Purchasing reviewer |
| Trigger | "Revisar" on an order of the tray "Por revisar", confirms |

**Preconditions:** Permissions `purchase_order.read` and `purchase_order.review`; the order is `PENDIENTE_REVISION`.

**Postconditions (Success):** A one-step round (level 1): status `APROBADA`, the round `APPROVED` with the `APPROVE` step by the reviewer. A two-step round: status `PENDIENTE_AUTORIZACION`, the round's `VALIDATE` step by the reviewer. `version` one higher; an `audit_event` `purchase_order.review` with the number, the level and the new status.

**Rules:** BR-PUR-001, BR-PUR-002, BR-PUR-007, BR-SUP-003, BR-APR-002, BR-APR-005

**Prototype:** `bba34POReview` L7317. Deliberate differences: rows of "Prototype parity".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Revisar"; the confirmation says "Con su revisión la orden queda aprobada" (a one-step round) or "Pasará a autorización" (a two-step round); confirms |
| 2 | Web | Sends `POST /api/v1/purchase-orders/{id}/review` with `If-Match` |
| 3 | System | Locks the order where the id and the version match; checks it is `PENDIENTE_REVISION`; reads the supplier `FOR SHARE` and checks it is `ACTIVO` |
| 4 | System | In one transaction: a one-step round, `Approvals.approve` and status `APROBADA`; a two-step round, `Approvals.validate` and status `PENDIENTE_AUTORIZACION` (each applies BR-APR-002); inserts the `audit_event` |
| 5 | System | Answers `200` with the order and the new `ETag` |
| 6 | Web | Shows "Se aprobó la orden." or "La orden pasó a autorización." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `purchase_order.review` |

**E2: Wrong status** (at Step 3) `PUR_ORDER_STATUS_INVALID` (BR-PUR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The order is not `PENDIENTE_REVISION` (a draft, already reviewed, decided or cancelled). Answers `409` with `params.status`; nothing changes |

**E3: Segregation of duties** (at Step 4) `APR_SEGREGATION_OF_DUTIES` (BR-APR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The reviewer submitted the round (the administrator included). Answers `422` with `params.step` `APPROVE` (a one-step round) or `VALIDATE` (a two-step round) and `params.role` `SUBMITTER`; nothing changes. A pending order is never changed, so no `EDITOR` |
| 2 | Web | "Revisar" was already disabled with "Usted envió esta orden" |

**E4: Supplier not active** (at Step 3) `PUR_SUPPLIER_NOT_ACTIVE` (BR-PUR-007, BR-SUP-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `422` with `params.supplier` and `params.status`; nothing changes |
| 2 | Web | Says the supplier cannot be used now; the reviewer may reject the order (UC-PUR-008) or wait |

**E5: Stale or missing version, not found** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428`; `404` |
| 2 | Web | On `412` reloads the order and asks again |

**E6: A level-2 order's single step is the authorisation's** (at Step 3) `AUTH_FORBIDDEN` (BR-PUR-001, R3; slice 12c)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The order is `PENDIENTE_REVISION` with a one-step round and level 2. Answers `403` with `params.permission` = `purchase_order.approve`, checked after the status and before the supplier; nothing changes |
| 2 | Web | "Revisar" is not shown for such an order; "Autorizar" is, to a holder of `purchase_order.approve` |

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/purchase-orders/{id}/review`: synchronous, no body. **`If-Match` required.** `Idempotency-Key` not used (guarded by the version).

**Headers Required:** `If-Match`, `X-XSRF-TOKEN`.

**Sample Response** `200`, `ETag: "3"`: the order with `status` `PENDIENTE_AUTORIZACION` and `round.validatedBy` the caller (a two-step round), or `status` `APROBADA` and `round.status` `APPROVED`, `round.closedBy` the caller (level 1).

**Error codes:** `PUR_ORDER_STATUS_INVALID` (409), `PUR_SUPPLIER_NOT_ACTIVE` (422), `APR_SEGREGATION_OF_DUTIES` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PUR-006-01 | Level 1 approved by the review on screen | A level-1 order the spec creates and submits as the purchasing assistant | The reviewer (`revisor@example.test`) opens the tray "Por revisar" (`?bandeja=revisar`, R3), the order, "Revisar", confirms | The notice; "Aprobada" | The timeline has two stages, the submission and the review; no "Autorizar" | e2e |
| TC-PUR-006-02 | Level 1: the review approves | A level-1 order submitted by A | B reviews | `200`, `APROBADA`, `version` +1 | Round `APPROVED` with SUBMIT by A and APPROVE by B, no VALIDATE; one `audit_event` `purchase_order.review` with `approvalLevel` 1 and `status` `APROBADA` | api |
| TC-PUR-006-03 | Level 3: the review validates (R3: level 2 is TC-PUR-006-07) | A level-3 order submitted by A | B reviews it | `200`, `PENDIENTE_AUTORIZACION` | Rounds still `OPEN` with VALIDATE by B; `audit_event` with `status` `PENDIENTE_AUTORIZACION` | api |
| TC-PUR-006-04 | Submitter cannot review | An order submitted by the administrator; one submitted by A | The administrator reviews the first; A (given `purchase_order.review`) the second | `422 APR_SEGREGATION_OF_DUTIES` with `params.role` `SUBMITTER` and `params.step` `APPROVE` (level 1) or `VALIDATE` | Nothing changed; no step | api |
| TC-PUR-006-05 | Wrong status, supplier not active | A draft; an order pending authorisation; a pending order whose supplier was then blocked | B reviews each | `409 PUR_ORDER_STATUS_INVALID` twice with `params.status`; `422 PUR_SUPPLIER_NOT_ACTIVE` with `params.status` `BLOQUEADO` | Nothing changed | api |
| TC-PUR-006-07 | A level-2 order is the authorisation's (R3, slice 12c) | A level-2 order submitted by A (one-step round) | The reviewer, and a user with `purchase_order.review` only, review it | `403 AUTH_FORBIDDEN` with `params.permission` `purchase_order.approve` | Still `PENDIENTE_REVISION`, only the `SUBMIT` step, no `purchase_order.review` event | api |
| TC-PUR-006-06 | Stale version, not found, no permission | An order pending review | `If-Match: "0"`; no header; another tenant's id; as the logistics manager (no `purchase_order.review`) | `412`; `428`; `404`; `403` with `purchase_order.review` | | api |
