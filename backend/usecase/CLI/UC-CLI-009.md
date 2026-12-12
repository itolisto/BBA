### UC-CLI-009: Reactivate a customer

**Goal:** The commercial manager returns a stopped customer to use.

**Description:** An INACTIVO customer becomes ACTIVO at once. A BLOQUEADO customer goes back through approval: a new round with the manager as submitter, status PENDIENTE_VALIDACION (BR-CLI-008). The stop fields are cleared either way.

| Field | Value |
|---|---|
| Primary Actor | Commercial manager |
| Trigger | "Reactivar" on a stopped customer's page, then confirms |

**Preconditions:** Permissions `customer.read` and `customer.block`; the customer is INACTIVO or BLOQUEADO.

**Postconditions (Success):** ACTIVO (from INACTIVO) or PENDIENTE_VALIDACION with a new `OPEN` round (from BLOQUEADO); stop fields `null`; `version` one higher; an `audit_event` `customer.reactivate` with the old and new status.

**Rules:** BR-CLI-001, BR-CLI-008, BR-APR-005

**Prototype:** none (the prototype cannot reactivate a customer, L6994). Deliberate differences: rows of "Prototype parity".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Reactivar"; for a blocked customer the confirmation says it goes to review first; confirms |
| 2 | Web | Sends `POST /api/v1/customers/{id}/reactivate` with `If-Match` |
| 3 | System | Locks the customer where the id and the version match; checks it is INACTIVO or BLOQUEADO |
| 4 | System | In one transaction: sets ACTIVO, or PENDIENTE_VALIDACION with `Approvals.submit`; clears the stop fields; inserts the `audit_event` |
| 5 | System | Answers `200` with the customer and the new `ETag` |
| 6 | Web | Shows "Se reactivó el cliente." or "El cliente quedó pendiente de revisión." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `customer.block` |

**E2: Wrong status** (at Step 3) `CLI_STATUS_INVALID` (BR-CLI-001, BR-CLI-008)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Not INACTIVO nor BLOQUEADO (a pending or rejected customer is not reactivated: it goes through its round). Answers `409` with `params.status` |

**E3: Stale or missing version, not found** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428`; `404` |

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/customers/{id}/reactivate`: synchronous, no body. **`If-Match` required.**

**Headers Required:** `If-Match`, `X-XSRF-TOKEN`.

**Sample Response** `200`, `ETag: "5"`: the customer with `status` `ACTIVO`, or `PENDIENTE_VALIDACION` with `round` `{ "number": 2, "status": "OPEN", … }`.

**Error codes:** `CLI_STATUS_INVALID` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-CLI-009-01 | Reactivate a blocked customer on screen | A blocked customer of the second demo company | The commercial manager "Reactivar", confirms | "Pendiente de revisión"; the history shows a new round submitted by the manager | The stop reason no longer shows | e2e |
| TC-CLI-009-02 | From INACTIVO at once | An inactive customer | Reactivate | `200`, ACTIVO | Stop fields `null`; no new round; `audit_event` `customer.reactivate` | api |
| TC-CLI-009-03 | From BLOQUEADO through approval | A blocked customer | Reactivate as C; then C validates | `200`, PENDIENTE_VALIDACION, round 2 `OPEN` submitted by C; then `422 APR_SEGREGATION_OF_DUTIES` | Round 1 still `APPROVED` | api |
| TC-CLI-009-04 | Wrong status | A customer under review; a rejected one; an active one | Reactivate each | `409 CLI_STATUS_INVALID` each | | api |
| TC-CLI-009-05 | Stale version, no permission, not found | An inactive customer | `If-Match: "0"`; as the assistant; another tenant's id | `412`; `403` with `customer.block`; `404` | | api |
