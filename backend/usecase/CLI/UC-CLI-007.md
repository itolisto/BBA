### UC-CLI-007: Reject a customer

**Goal:** The reviewer or the approver turns a request down, with the reason, so it can be corrected.

**Description:** Moves a customer under review or awaiting approval to RECHAZADO with a reason, closing the round as `REJECTED`. Under review it needs `customer.review`, awaiting approval `customer.approve` (the permission of the step it replaces). The person who submitted or edited the round cannot reject it either (BR-APR-002). A rejected customer is resubmitted by changing it (UC-CLI-004 A2).

| Field | Value |
|---|---|
| Primary Actor | Sales reviewer or commercial manager |
| Trigger | "Rechazar" on the customer's page, writes the reason, confirms |

**Preconditions:** Permission `customer.read`, and `customer.review` or `customer.approve` by the status; the customer is PENDIENTE_VALIDACION or PENDIENTE_APROBACION.

**Postconditions (Success):** Status RECHAZADO; the round `REJECTED` with the `REJECT` step and its reason; `version` one higher; an `audit_event` `customer.reject` (WARNING) with the reason.

**Rules:** BR-CLI-001, BR-APR-002, BR-APR-005

**Prototype:** `bba29RejectClient` L6999. Deliberate differences: rows of "Prototype parity".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Rechazar" opens a dialog with "Motivo del rechazo" (required, up to 500 characters); confirms |
| 2 | Web | Sends `POST /api/v1/customers/{id}/reject` with `{ "reason": "…" }` and `If-Match` |
| 3 | System | Validates the reason; locks the customer where the id and the version match; checks the status and the permission of that status |
| 4 | System | In one transaction: adds the `REJECT` step (`Approvals.reject`, which applies BR-APR-002 and closes the round), sets RECHAZADO, inserts the `audit_event` |
| 5 | System | Answers `200` with the customer and the new `ETag` |
| 6 | Web | Shows "Se rechazó el cliente."; the page shows the reason |

#### Error Flows

**E1: No permission for the step** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Neither `customer.review` nor `customer.approve`: `403` with `params.permission` `customer.review`, before the customer is read, so its existence and status do not show. Under review without `customer.review`, or awaiting approval without `customer.approve`: `403` naming the one missing. The endpoint is open to any session; this check is the use case's, since the permission depends on the status (as UC-SUP-007) |

**E2: No reason** (at Step 3) `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `reason` absent, blank or `null`: `REQUIRED`; over 500 characters: `TOO_LONG` |

**E3: Segregation of duties** (at Step 4) `APR_SEGREGATION_OF_DUTIES` (BR-APR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The rejecter submitted or edited the round: `422` with `params.step` `REJECT` |

**E4: Wrong status** (at Step 3) `CLI_STATUS_INVALID` (BR-CLI-001)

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

`POST /api/v1/customers/{id}/reject`: synchronous. **`If-Match` required.** Body `{ "reason": "…" }`. Access: any session, the permission checked by status (E1).

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "2"`

```json
{ "reason": "La constancia de exención no corresponde al NIT del cliente." }
```

**Sample Response** `200`, `ETag: "3"`: the customer with `status` `RECHAZADO` and `round.status` `REJECTED`.

**Error codes:** `VALIDATION_FAILED` (400), `APR_SEGREGATION_OF_DUTIES` (422), `CLI_STATUS_INVALID` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-CLI-007-01 | Reject and resubmit on screen | A customer of the second demo company under review | The reviewer rejects with a reason; the assistant opens it, "Corregir y reenviar", saves | "Rechazado" with the reason; then "Pendiente de revisión" | The history shows rounds 1 (rejected, with the reason) and 2 | e2e |
| TC-CLI-007-02 | Rejected at review | Requested by A | B (`customer.review`) rejects with a reason | `200`, RECHAZADO | Round `REJECTED` with the reason; `audit_event` `customer.reject` WARNING with the reason | api |
| TC-CLI-007-03 | Rejected at approval | Validated by B | C (`customer.approve`) rejects | `200`, RECHAZADO | | api |
| TC-CLI-007-04 | Permission by status | Under review; awaiting approval; a reader with `customer.read` only | The reader rejects the first and a random id; the commercial manager (no `customer.review`) rejects the first; the reviewer (no `customer.approve`) the second | `403` for the reader both times (no `404`); then `403` with `params.permission` `customer.review`, then `customer.approve` | Nothing changed | api |
| TC-CLI-007-05 | No reason, own request | Under review, requested by A | `{}`; `{ "reason": "  " }`; A rejects with a reason | `400 VALIDATION_FAILED` with `REQUIRED` twice; `422 APR_SEGREGATION_OF_DUTIES` | | api |
| TC-CLI-007-06 | Wrong status, stale version | An active customer; one under review at version 1 | Reject the first; the second with `If-Match: "0"` | `409 CLI_STATUS_INVALID`; `412 VERSION_CONFLICT` | | api |
