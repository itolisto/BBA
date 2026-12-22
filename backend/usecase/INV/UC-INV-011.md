### UC-INV-011: Reject a stock transfer

**Goal:** The logistics manager turns down a requested transfer, with the reason.

**Description:** Moves a transfer from `PENDIENTE` to `RECHAZADO` with a reason (1 to 500 characters) when the person is not the requester (BR-APR-002). The round closes as `REJECTED`; no stock moves. The requester asks again with a new request.

| Field | Value |
|---|---|
| Primary Actor | Logistics manager |
| Trigger | "Rechazar" on a pending row, writes the reason, confirms |

**Preconditions:** Permissions `stock_transfer.read` and `stock_transfer.approve`; the transfer is `PENDIENTE`.

**Postconditions (Success):** Transfer `RECHAZADO`; the round `REJECTED` with the `REJECT` step and its reason; `version` one higher; an `audit_event` `stock_transfer.reject` (WARNING) with the number and the reason. The stock is unchanged. Since revision UX-31 (designed 2026-12-21, BR-INV-043) the audit event also lists the lines; the rejection decides the whole transfer.

**Rules:** BR-INV-005, BR-INV-043, BR-APR-002, BR-APR-005

**Prototype:** none: the prototype has no way to reject a transfer. Deliberate differences: rows of "Prototype parity".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Rechazar"; a dialog asks for the reason; confirms |
| 2 | Web | Sends `POST /api/v1/stock-transfers/{id}/reject` with `{ "reason": "…" }` and `If-Match` |
| 3 | System | Validates the body; locks the transfer where the id and the version match; checks it is `PENDIENTE` |
| 4 | System | In one transaction: adds the `REJECT` step with the reason (`Approvals.reject`, which applies BR-APR-002), sets `RECHAZADO`, inserts the `audit_event` |
| 5 | System | Answers `200` with the transfer and the new `ETag` |
| 6 | Web | Shows "Se rechazó el traslado." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `stock_transfer.approve` |

**E2: Reason missing or too long** (at Step 3) `VALIDATION_FAILED` (BR-INV-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `REQUIRED` on `reason` when absent, `null` or blank; `TOO_LONG` over 500 characters; `UNKNOWN_FIELD` for any other field |

**E3: Segregation of duties** (at Step 4) `APR_SEGREGATION_OF_DUTIES` (BR-APR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The person submitted the round: `422` with `params.step` `REJECT` and `params.role` `SUBMITTER`; nothing changes |

**E4: Wrong status** (at Step 3) `INV_TRANSFER_STATUS_INVALID` (BR-INV-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The transfer is not `PENDIENTE`. Answers `409` with `params.status` |

**E5: Stale or missing version, not found** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428`; `404` |

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/stock-transfers/{id}/reject`: synchronous. **`If-Match` required.** `Idempotency-Key` not used (guarded by the version). Body: `reason` (1 to 500 characters).

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "1"`

```json
{ "reason": "La sucursal de destino ya recibió ese producto esta semana." }
```

**Sample Response** `200`, `ETag: "2"`: the transfer with `status` `RECHAZADO`, `rejectionReason` the reason, `decidedBy` the caller, `round` `{ "number": 1, "status": "REJECTED", "submittedBy": "<the requester>" }`.

**Error codes:** `INV_TRANSFER_STATUS_INVALID` (409), `APR_SEGREGATION_OF_DUTIES` (422), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-011-01 | Reject on screen | In the second demo company, a transfer the spec requests as the purchasing assistant (the first company's seeded one is only read) | The logistics manager clicks "Rechazar", writes a reason, confirms | The notice; the row "Rechazado" with the reason | The row has no "Autorizar" or "Rechazar" any more | e2e |
| TC-INV-011-02 | Reject with a reason | A pending transfer requested by A | B rejects with a reason | `200`, `RECHAZADO`, `version` +1 | Round `REJECTED` with the reason on its `REJECT` step; one `audit_event` `stock_transfer.reject` WARNING with the reason; no movement, the balances unchanged | api |
| TC-INV-011-03 | Requester cannot, reason required, wrong status | A transfer requested by A; a completed one | A rejects; B rejects with no reason, a blank one and 501 characters; B rejects the completed one; `If-Match: "0"`; another tenant's id; as a user without `stock_transfer.approve` | `422 APR_SEGREGATION_OF_DUTIES` with `params.step` `REJECT` and `params.role` `SUBMITTER`; `400 VALIDATION_FAILED` with `REQUIRED` and `TOO_LONG`; `409 INV_TRANSFER_STATUS_INVALID`; `412`; `404`; `403` with `stock_transfer.approve` | The pending transfer unchanged after each refusal | api |
