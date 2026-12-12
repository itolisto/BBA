### UC-PUR-007: Authorise a purchase order

**Goal:** The logistics manager (up to Q25,000.00) or management (above) gives a reviewed order its final approval.

**Description:** Since R3 (slice 12c stage 1) also approves the single step of a one-step round straight from `PENDIENTE_REVISION`: always for a level-2 order, and for a level-1 order as the review's alternative ("Who takes the next step"); a two-step round still needs its review first. Moves a `PENDIENTE_AUTORIZACION` order to `APROBADA` with the round's `APPROVE` step (`Approvals.approve`), when the supplier is still `ACTIVO` (BR-PUR-007). Level 2 needs `purchase_order.approve`; level 3 needs `purchase_order.approve_unlimited` as well, checked by the application after reading the order's level (BR-PUR-001; the engine checks only order and segregation, ADR-0017). The authoriser is neither the submitter nor the reviewer (BR-APR-002).

| Field | Value |
|---|---|
| Primary Actor | Logistics manager (levels 1 and 2) or management (level 3) |
| Trigger | "Autorizar" on an order of the tray "Por autorizar", confirms |

**Preconditions:** Permissions `purchase_order.read` and `purchase_order.approve` (and `purchase_order.approve_unlimited` for level 3); the order is `PENDIENTE_AUTORIZACION`, or `PENDIENTE_REVISION` with a one-step round (R3).

**Postconditions (Success):** Status `APROBADA`; the round `APPROVED` with the `APPROVE` step by the authoriser; `version` one higher; an `audit_event` `purchase_order.approve` with the number, the total and the level.

**Rules:** BR-PUR-001, BR-PUR-002, BR-PUR-007, BR-SUP-003, BR-APR-002, BR-APR-005

**Prototype:** `bba34POApprove` L7318, the button of `actionButtons` L7312. Deliberate differences: rows of "Prototype parity".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Autorizar"; the confirmation shows the supplier, the total and the level; confirms |
| 2 | Web | Sends `POST /api/v1/purchase-orders/{id}/approve` with `If-Match` |
| 3 | System | Locks the order where the id and the version match; checks it is `PENDIENTE_AUTORIZACION`, or `PENDIENTE_REVISION` with a one-step round (R3); at level 3 checks the caller holds `purchase_order.approve_unlimited`; reads the supplier `FOR SHARE` and checks it is `ACTIVO` |
| 4 | System | In one transaction: adds the `APPROVE` step (`Approvals.approve`, which applies BR-APR-002 and closes the round `APPROVED`); sets `APROBADA`; inserts the `audit_event` |
| 5 | System | Answers `200` with the order and the new `ETag` |
| 6 | Web | Shows "Se autorizó la orden." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `purchase_order.approve` |

**E2: Level 3 without the higher permission** (at Step 3) `AUTH_FORBIDDEN` (BR-PUR-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The order is level 3 and the caller holds `purchase_order.approve` only. Answers `403` with `params.permission` = `purchase_order.approve_unlimited`; nothing changes |
| 2 | Web | "Autorizar" was already disabled with "Requiere autorización de Dirección" |

**E3: Segregation of duties** (at Step 4) `APR_SEGREGATION_OF_DUTIES` (BR-APR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The authoriser submitted or reviewed the round. Answers `422` with `params.step` `APPROVE` and `params.role` `SUBMITTER` or `VALIDATOR`; nothing changes |
| 2 | Web | "Autorizar" was already disabled with "Usted envió esta orden" or "Usted revisó esta orden" |

**E4: Wrong status** (at Step 3) `PUR_ORDER_STATUS_INVALID` (BR-PUR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The order is neither `PENDIENTE_AUTORIZACION` nor `PENDIENTE_REVISION` with a one-step round (a two-step round not yet reviewed, an approved, rejected or cancelled order). Answers `409` with `params.status` |

**E5: Supplier not active** (at Step 3) `PUR_SUPPLIER_NOT_ACTIVE` (BR-PUR-007, BR-SUP-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `422` with `params.supplier` and `params.status`; nothing changes |

**E6: Stale or missing version, not found** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428`; `404` |

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/purchase-orders/{id}/approve`: synchronous, no body. **`If-Match` required.** `Idempotency-Key` not used (guarded by the version). Access: `purchase_order.approve` by annotation; `purchase_order.approve_unlimited` checked by the use case for a level-3 order (E2).

**Headers Required:** `If-Match`, `X-XSRF-TOKEN`.

**Sample Response** `200`, `ETag: "4"`: the order with `status` `APROBADA`, `round.status` `APPROVED`, `round.closedBy` the caller.

**Error codes:** `PUR_ORDER_STATUS_INVALID` (409), `PUR_SUPPLIER_NOT_ACTIVE` (422), `APR_SEGREGATION_OF_DUTIES` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PUR-007-01 | Full flow on screen: draft, submit, authorise (R3: level 2 in one step, slice 12c) | First demo company: a seeded `ACTIVO` supplier (seed `080`), branch and products; the users `compras@example.test` (COMPRAS_AUX), `revisor@example.test` (COMPRAS_REV), `logistica@example.test` (LOG_GER) | The assistant creates a level-2 order with a quote reference and clicks "Guardar y enviar a revisión"; the reviewer opens the tray "Por revisar" and the order; the logistics manager opens the tray "Por autorizar", the order, "Autorizar" | "Pendiente de revisión", then "Aprobada" | The order is not in the reviewer's tray and the reviewer has no action; the timeline shows two steps, the submission by the assistant and the authorisation by the logistics manager | e2e |
| TC-PUR-007-02 | Level 3 needs management on screen | A level-3 order the spec creates, submits and reviews as above | The logistics manager opens it; then the administrator (`admin@example.test`) "Autorizar" | The manager sees "Autorizar" disabled with "Requiere autorización de Dirección"; the administrator authorises: "Aprobada" | | e2e |
| TC-PUR-007-03 | Authorised at level 2 in one step (R3, slice 12c) | A level-2 order submitted by A; a level-1 one submitted by A; a level-1 one submitted by the administrator | C (`purchase_order.approve`) authorises the first two; the administrator the third | `200`, `APROBADA`, `version` 3, twice; `422 APR_SEGREGATION_OF_DUTIES` with `SUBMITTER` | Round `APPROVED` of 1 step, `closedAt` set, steps SUBMIT A, APPROVE C; one `audit_event` `purchase_order.approve` with `total`, `approvalLevel` and `stepCount` | api |
| TC-PUR-007-04 | Level-3 permission | A level-3 order submitted by A, reviewed by B | C with `purchase_order.approve` only; then D with both | `403 AUTH_FORBIDDEN` with `params.permission` `purchase_order.approve_unlimited`; then `200`, `APROBADA` | Nothing changed after the `403`: no step, round `OPEN` | api |
| TC-PUR-007-05 | Three people | A level-3 order (two steps, R3) submitted by A, reviewed by B, with `purchase_order.approve_unlimited` given where needed; A and B given `purchase_order.approve` | A authorises; B authorises; the administrator who submitted another order authorises it | `422 APR_SEGREGATION_OF_DUTIES` with `params.role` `SUBMITTER`, `VALIDATOR`, `SUBMITTER` | The administrator is bound too | api |
| TC-PUR-007-06 | Wrong status, supplier not active | A level-3 order pending review (two steps); an approved one; one pending authorisation whose supplier was then inactivated | C authorises each | `409 PUR_ORDER_STATUS_INVALID` twice; `422 PUR_SUPPLIER_NOT_ACTIVE` | Nothing changed | api |
| TC-PUR-007-07 | Stale version, not found, no permission | An order pending authorisation | `If-Match: "0"`; no header; another tenant's id; as the reviewer (no `purchase_order.approve`) | `412`; `428`; `404`; `403` with `purchase_order.approve` | | api |
| TC-PUR-007-08 | The database keeps the steps and the status | As the owner role | An `APPROVE` step on a two-step `PURCHASE_ORDER` round with no `VALIDATE`; a `VALIDATE` on a one-step one; an `APPROVE` by the validator; an order set to `APROBADA` while its round is `OPEN`; to `RECHAZADA` while it is `APPROVED`; an `APROBADA` order set back to `PENDIENTE_AUTORIZACION`; a `SUPPLIER` round inserted with `step_count` 1 | The database refuses each | BR-APR-002 and BR-PUR-002 hold without the application; a supplier round still has two steps (ADR-0017, amendment 2) | api |
