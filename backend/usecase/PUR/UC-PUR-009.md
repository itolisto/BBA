### UC-PUR-009: Cancel a purchase order

**Goal:** A draft that will not be sent, or an approved order that will not be used, is closed for good with the reason.

**Description:** Moves a `BORRADOR` order (by its creator, with `purchase_order.create`) or an `APROBADA` order (with `purchase_order.cancel`) to `CANCELADA` with a reason (1 to 500 characters). The number is kept, so the series has no gap (BR-NUM-002). A pending order is not cancelled: it is rejected (UC-PUR-008). An approved order can be cancelled only while nothing is invoiced against it (BR-PUR-002): from increment 6c-1 an order with a live supplier invoice is `FACTURADA_PARCIAL` or `FACTURADA`, which E3 refuses, and the invoice and the cancellation lock the order's row, so they never cross; the status guard refuses it too (tested by TC-PAY-003-09). An order whose invoices are all voided is `APROBADA` again and can be cancelled. The round of an approved order stays `APPROVED`: the cancellation is the order's, not a step of its approval.

| Field | Value |
|---|---|
| Primary Actor | Purchasing assistant (own draft); purchasing reviewer or logistics manager (approved order) |
| Trigger | "Cancelar" on the draft's page or "Cancelar orden" on the approved order's page, writes the reason, confirms |

**Preconditions:** Permission `purchase_order.read`, and `purchase_order.create` (own draft) or `purchase_order.cancel` (approved order).

**Postconditions (Success):** Status `CANCELADA`; `cancelReason`, `cancelledAt`, `cancelledBy` set; `version` one higher; an `audit_event` `purchase_order.cancel` (WARNING) with the number, the status it left and the reason.

**Revision 12c (slice 12c stage 3, list approved by the user 2026-12-07; BR-PUR-002 as revised by the user 2026-12-07):** an `APROBADA` order is not cancelled while a waiting supplier invoice bills it (E7); a discard (UC-PAY-015) frees it. The order's live revision (stage 4) refuses it too.

**Rules:** BR-PUR-002, BR-PAY-021, BR-PUR-010, BR-APR-005

**Prototype:** none: the prototype cannot cancel an order. Deliberate differences: rows of "Prototype parity".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Cancelar orden"; a dialog asks for "Motivo de la cancelación" (required, up to 500 characters) and says the number is kept; confirms |
| 2 | Web | Sends `POST /api/v1/purchase-orders/{id}/cancel` with `{ "reason": "…" }` and `If-Match` |
| 3 | System | Refuses a caller with neither `purchase_order.create` nor `purchase_order.cancel` before reading the order; validates the reason; locks the order by its id; checks the status, then the permission of that status (a draft: `purchase_order.create` and its creator; an approved order: `purchase_order.cancel`), then the version |
| 4 | System | In one transaction: sets `CANCELADA` with the reason, the time and the caller; inserts the `audit_event` |
| 5 | System | Answers `200` with the order and the new `ETag` |
| 6 | Web | Shows "Se canceló la orden."; the page shows the reason |

#### Error Flows

**E1: No permission for the status** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Neither `purchase_order.create` nor `purchase_order.cancel`: `403` with `params.permission` `purchase_order.cancel`, before the order is read. A draft without `purchase_order.create`, or an approved order without `purchase_order.cancel`: `403` naming the one missing. The endpoint is open to any session; this check is the use case's, since the permission depends on the status |

**E2: Not the creator of the draft** (at Step 3) `PUR_NOT_DRAFT_CREATOR` (BR-PUR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The order is a draft and the caller did not create it. Answers `403`; nothing changes |

**E3: Wrong status** (at Step 3) `PUR_ORDER_STATUS_INVALID` (BR-PUR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The order is pending, rejected or already cancelled, or (from increment 6c-1) invoiced: `FACTURADA_PARCIAL` or `FACTURADA`. Answers `409` with `params.status` |
| 2 | Web | A pending order offers "Rechazar", not "Cancelar"; an invoiced order offers neither |

**E4: No reason** (at Step 3) `VALIDATION_FAILED` (BR-PUR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `reason` absent, `null` or blank: `REQUIRED`; over 500 characters: `TOO_LONG`; any other field: `UNKNOWN_FIELD` |

**E5: Stale or missing version, not found** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428`; `404` |

**E6: A revision is pending** (at Step 3) `PUR_REVISION_PENDING` (BR-PUR-010), slice 12c stage 4

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An `APROBADA` or `FACTURADA_PARCIAL` order with a pending revision (UC-PUR-011), read under the order's lock (a revision's actions lock it too): `409` with `params.revision` (its number); nothing changes. The order's guard refuses it too. The revision is rejected or withdrawn first |
| 2 | Web | (stage 5) Says the revision waits, naming it |

**E7: An invoice waits on the order** (at Step 3) `PUR_ORDER_HAS_WAITING_INVOICE` (BR-PUR-002, BR-PAY-021), slice 12c stage 3

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An `APROBADA` order billed by a `PENDIENTE_AUTORIZACION` or `DIFERENCIA_RECHAZADA` invoice, read under the order's lock (an invoice's record, authorisation and discard take the order's lock too). Answers `409` with `params.invoice` (its number); nothing changes. The order's guard refuses it too |
| 2 | Web | (stage 5) Says an invoice waits on the order, naming it |

(E6 is kept for the order's live revision, stage 4.)

#### Alternative Flows

**A1: Cancel own draft** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | The creator clicks "Cancelar" on their draft; the same dialog |
| 2 | System | Checks `purchase_order.create` and that the caller created it; sets `CANCELADA`. No round exists |

#### API Endpoint

`POST /api/v1/purchase-orders/{id}/cancel`: synchronous. **`If-Match` required.** `Idempotency-Key` not used (guarded by the version). Body `{ "reason": "…" }` (1 to 500 characters). Access: any session, the permission checked by status (E1).

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "4"`

```json
{ "reason": "El proveedor no puede entregar antes de la fecha requerida." }
```

**Sample Response** `200`, `ETag: "5"`: the order with `status` `CANCELADA`, `cancelReason` the reason, `cancelledBy` the caller; `round.status` still `APPROVED`.

**Error codes:** `VALIDATION_FAILED` (400), `PUR_NOT_DRAFT_CREATOR` (403), `PUR_ORDER_STATUS_INVALID` (409), `PUR_ORDER_HAS_WAITING_INVOICE` (409, slice 12c), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PUR-009-01 | Cancel a draft on screen | The purchasing assistant's draft, created by the spec | "Cancelar", a reason, confirm | The notice; "Cancelada" with the reason | The number still shows; no action is left | e2e |
| TC-PUR-009-02 | Cancel an approved order | An approved order (level 1) | The logistics manager (`purchase_order.cancel`) cancels with a reason | `200`, `CANCELADA` | `cancelReason`, `cancelledAt`, `cancelledBy`; the round still `APPROVED`; one `audit_event` `purchase_order.cancel` WARNING with `fromStatus` `APROBADA` and the reason; the `OC` series' last value unchanged | api |
| TC-PUR-009-03 | Own draft only | A draft created by A | B (with `purchase_order.create` and `purchase_order.cancel`) and the administrator cancel it; then A | `403 PUR_NOT_DRAFT_CREATOR` twice; then `200`, `CANCELADA` | No round; one `audit_event` `purchase_order.cancel` WARNING with `fromStatus` `BORRADOR` and the reason, none for the refusals | api |
| TC-PUR-009-04 | Permission by status | A draft by A; an approved order; a reader with `purchase_order.read` only | The reader cancels a random id; the reviewer cancels A's draft (no `purchase_order.create`); A (no `purchase_order.cancel`) cancels the approved one | `403` naming `purchase_order.cancel` (no `404`); `403` with `purchase_order.create`; `403` with `purchase_order.cancel` | Nothing changed | api |
| TC-PUR-009-05 | Wrong status | Orders pending review, pending authorisation, rejected, cancelled | Cancel each with `purchase_order.cancel` | `409 PUR_ORDER_STATUS_INVALID` with `params.status` each | | api |
| TC-PUR-009-07 | Not while an invoice waits on it (E7, slice 12c stage 3) | An approved order billed by a waiting invoice | Cancel it with `purchase_order.cancel`; as the owner role, set it `CANCELADA` | `409 PUR_ORDER_HAS_WAITING_INVOICE` with `params.invoice` its number; the guard refuses | The order `APROBADA`; once the invoice is discarded the cancel passes (TC-PAY-015-02) | api |
| TC-PUR-009-08 | Not while a revision is pending (E6, slice 12c stage 4) | An approved order with a pending revision | Cancel it with `purchase_order.cancel`; as the owner, set its status `CANCELADA` | `409 PUR_REVISION_PENDING` with `params.revision`; the guard refuses | The order unchanged | api |
| TC-PUR-009-06 | Reason, version, tenant | An approved level-3 order at version 4 (two steps, R3); an order of tenant B | `{}`; 501 characters; `If-Match: "3"`; no header; B's id as a user of A | `400` with `REQUIRED`, `TOO_LONG`; `412` with `params.current` 4; `428`; `404` | Nothing changed | api |
