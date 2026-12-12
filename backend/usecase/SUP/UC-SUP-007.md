### UC-SUP-007: Reject a supplier

**Goal:** The reviewer or the approver turns a request down, with the reason, so it can be corrected.

**Description:** Moves a supplier under review or awaiting approval to RECHAZADO with a reason, closing the round as `REJECTED`. Under review it needs `supplier.review`, awaiting approval `supplier.approve` (the permission of the step it replaces). The person who submitted or edited the round cannot reject it either (BR-APR-002). A rejected supplier is resubmitted by changing it (UC-SUP-004 A2).

| Field | Value |
|---|---|
| Primary Actor | Purchasing reviewer or logistics manager |
| Trigger | "Rechazar" on the supplier's page, writes the reason, confirms |

**Preconditions:** Permission `supplier.read`, and `supplier.review` or `supplier.approve` by the status; the supplier is PENDIENTE_VALIDACION or PENDIENTE_APROBACION.

**Postconditions (Success):** Status RECHAZADO; the round `REJECTED` with the `REJECT` step and its reason; `version` one higher; an `audit_event` `supplier.reject` (WARNING) with the reason.

**Rules:** BR-SUP-003, BR-APR-002, BR-APR-005

**Prototype:** `reject27` L6830-6832. Deliberate differences: rows of "Prototype parity".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Rechazar" opens a dialog with "Motivo del rechazo" (required, up to 500 characters); confirms |
| 2 | Web | Sends `POST /api/v1/suppliers/{id}/reject` with `{ "reason": "…" }` and `If-Match` |
| 3 | System | Validates the reason; locks the supplier where the id and the version match; checks the status and the permission of that status |
| 4 | System | In one transaction: adds the `REJECT` step (`Approvals.reject`, which applies BR-APR-002 and closes the round), sets RECHAZADO, inserts the `audit_event` |
| 5 | System | Answers `200` with the supplier and the new `ETag` |
| 6 | Web | Shows "Se rechazó el proveedor."; the page shows the reason |

#### Error Flows

**E1: No permission for the step** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Neither `supplier.review` nor `supplier.approve`: `403` with `params.permission` `supplier.review`, before the supplier is read, so its existence and status do not show. Under review without `supplier.review`, or awaiting approval without `supplier.approve`: `403` naming the one missing. The endpoint is open to any session; this check is the use case's, since the permission depends on the status |

**E2: No reason** (at Step 3) `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `reason` absent, blank or `null`: `REQUIRED`; over 500 characters: `TOO_LONG` |

**E3: Segregation of duties** (at Step 4) `APR_SEGREGATION_OF_DUTIES` (BR-APR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The rejecter submitted or edited the round: `422` with `params.step` `REJECT` |

**E4: Wrong status** (at Step 3) `SUP_STATUS_INVALID` (BR-SUP-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Not under review nor awaiting approval: `409` with `params.status` |

**E5: Stale or missing version, not found** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428`; `404` |

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/suppliers/{id}/reject`: synchronous. **`If-Match` required.** Body `{ "reason": "…" }`. Access: any session, the permission checked by status (E1).

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "2"`

```json
{ "reason": "Falta la constancia del RTU actualizada." }
```

**Sample Response** `200`, `ETag: "3"`: the supplier with `status` `RECHAZADO` and `round.status` `REJECTED`.

**Error codes:** `VALIDATION_FAILED` (400), `APR_SEGREGATION_OF_DUTIES` (422), `SUP_STATUS_INVALID` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SUP-007-01 | Reject and resubmit on screen | A supplier of the second demo company under review | The reviewer rejects with a reason; the assistant opens it, "Corregir y reenviar", saves | "Rechazado" with the reason; then "Pendiente de revisión" | The history shows rounds 1 (rejected, with the reason) and 2 | e2e |
| TC-SUP-007-02 | Rejected at review | Requested by A | B (`supplier.review`) rejects with a reason | `200`, RECHAZADO | Round `REJECTED` with the reason; `audit_event` `supplier.reject` WARNING with the reason | api |
| TC-SUP-007-03 | Rejected at approval | Validated by B | C (`supplier.approve`) rejects | `200`, RECHAZADO | | api |
| TC-SUP-007-04 | Permission by status | Under review; awaiting approval; a reader with `supplier.read` only | The reader rejects the first and a random id; the logistics manager (no `supplier.review`) rejects the first; the reviewer (no `supplier.approve`) the second | `403` for the reader both times (no `404`); then `403` with `params.permission` `supplier.review`, then `supplier.approve` | Nothing changed | api |
| TC-SUP-007-05 | No reason, own request | Under review, requested by A | `{}`; `{ "reason": "  " }`; A rejects with a reason | `400 VALIDATION_FAILED` with `REQUIRED` twice; `422 APR_SEGREGATION_OF_DUTIES` | | api |
| TC-SUP-007-06 | Wrong status, stale version | An active supplier; one under review at version 1 | Reject the first; the second with `If-Match: "0"` | `409 SUP_STATUS_INVALID`; `412 VERSION_CONFLICT` | | api |
