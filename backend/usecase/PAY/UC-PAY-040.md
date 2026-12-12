### UC-PAY-040: Cancel an advance not yet paid

**Goal:** An advance that will not be paid is closed with its reason, so it is offered to no payment.

**Description:** Designed and built with slice 14c-1 (2026-12-11; BR-PAY-045). Only a `PENDIENTE_PAGO` advance is cancelled, and not while a pending payment names it; a paid one is refunded instead (stage c, UC-PAY-033). `CANCELADO` is terminal.

| Field | Value |
|---|---|
| Primary Actor | Logistics manager or finance manager |
| Trigger | "Cancelar anticipo" on the advance's page |

**Preconditions:** Permission `advance.cancel`.

**Postconditions (Success):** The advance `CANCELADO` with its reason, who and when; one `audit_event` `advance.cancel` (WARNING).

**Rules:** BR-PAY-045, BR-APR-005

**Prototype:** As UC-PAY-027.

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Cancelar anticipo", types the reason, confirms |
| 2 | Web | Sends `POST /api/v1/advances/{id}/cancel` with `{ "reason": "…" }` and `If-Match` |
| 3 | System | Validates the body (`reason` 1 to 500 characters, one line) |
| 4 | System | Locks the advance `FOR NO KEY UPDATE`; checks it is `PENDIENTE_PAGO` (E3), at the version sent (E5), and named by no payment `PENDIENTE_APROBACION` (E4) |
| 5 | System | Sets it `CANCELADO` with the reason, who and when, the version one up; inserts the `audit_event` `advance.cancel` (WARNING) |
| 6 | System | Answers `200` with the advance and `ETag` |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN` (BR-APR-005) (`advance.cancel`).

**E2: Invalid body** [api] `VALIDATION_FAILED`: no reason, a blank one, one above 500 characters, an unknown field.

**E3: Not pending payment** `PAY_ADVANCE_STATUS_INVALID` (409) with `params.status` and `params.advance` (BR-PAY-045): already paid or cancelled.

**E4: A pending payment pays it** `PAY_ADVANCE_IN_USE` (409) with `params.advance` and `params.document` (the payment's number) (BR-PAY-045): the payment is rejected first (UC-PAY-011).

**E5: Stale or missing version, not found** [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`.

#### Alternative Flows

**A1: The user cancels the dialog**: nothing is sent.

#### API Endpoint

`POST /api/v1/advances/{id}/cancel` (`cancelAdvance`): synchronous, `If-Match` required.

**Error codes:** `VALIDATION_FAILED` (400), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404), `PAY_ADVANCE_STATUS_INVALID` (409), `PAY_ADVANCE_IN_USE` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-040-01 | Cancel an advance not yet paid, with its reason | An advance `PENDIENTE_PAGO` | A stale version; then the current one; again; a payment of it | `412`; `200`, `ETag: "2"`; `409 PAY_ADVANCE_STATUS_INVALID`; `409 PAY_ADVANCE_STATUS_INVALID` | `CANCELADO`, the reason, `cancelledBy`; the audit event `advance.cancel` | api |
| TC-PAY-040-02 | No cancel while a payment holds it or once paid, permission | A pending payment of the advance | Cancel; approve the payment, cancel; a user without `advance.cancel`; an empty reason | `409 PAY_ADVANCE_IN_USE` naming the payment; `409 PAY_ADVANCE_STATUS_INVALID`; `403`; `400` | | api |
| TC-PAY-040-03 | Cancel on screen (slice 14c-1 stage d) | An advance pending payment, recorded by the accountant | The finance manager's "Cancelar anticipo" with a reason | "Cancelado" | No "Pagar anticipo" nor "Registrar reintegro" for this profile; the note shows the reason; the action is gone | e2e |

---
