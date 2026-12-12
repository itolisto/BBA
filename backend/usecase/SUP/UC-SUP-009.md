### UC-SUP-009: Reactivate a supplier

**Goal:** The logistics manager returns a stopped supplier to use.

**Description:** An INACTIVO supplier becomes ACTIVO at once. A BLOQUEADO supplier goes back through approval: a new round with the manager as submitter, status PENDIENTE_VALIDACION (BR-SUP-005). The stop fields are cleared either way.

| Field | Value |
|---|---|
| Primary Actor | Logistics manager |
| Trigger | "Reactivar" on a stopped supplier's page, then confirms |

**Preconditions:** Permissions `supplier.read` and `supplier.block`; the supplier is INACTIVO or BLOQUEADO.

**Postconditions (Success):** ACTIVO (from INACTIVO) or PENDIENTE_VALIDACION with a new `OPEN` round (from BLOQUEADO); stop fields `null`; `version` one higher; an `audit_event` `supplier.reactivate` with the old and new status.

**Rules:** BR-SUP-003, BR-SUP-005, BR-APR-005

**Prototype:** `toggle` L5928-5929. Deliberate differences: rows of "Prototype parity".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Reactivar"; for a blocked supplier the confirmation says it goes to review first; confirms |
| 2 | Web | Sends `POST /api/v1/suppliers/{id}/reactivate` with `If-Match` |
| 3 | System | Locks the supplier where the id and the version match; checks it is INACTIVO or BLOQUEADO |
| 4 | System | In one transaction: sets ACTIVO, or PENDIENTE_VALIDACION with `Approvals.submit`; clears the stop fields; inserts the `audit_event` |
| 5 | System | Answers `200` with the supplier and the new `ETag` |
| 6 | Web | Shows "Se reactivó el proveedor." or "El proveedor quedó pendiente de revisión." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `supplier.block` |

**E2: Wrong status** (at Step 3) `SUP_STATUS_INVALID` (BR-SUP-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Not INACTIVO nor BLOQUEADO (a pending or rejected supplier is not reactivated: it goes through its round). Answers `409` with `params.status` |

**E3: Stale or missing version, not found** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428`; `404` |

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/suppliers/{id}/reactivate`: synchronous, no body. **`If-Match` required.**

**Headers Required:** `If-Match`, `X-XSRF-TOKEN`.

**Sample Response** `200`, `ETag: "5"`: the supplier with `status` `ACTIVO`, or `PENDIENTE_VALIDACION` with `round` `{ "number": 2, "status": "OPEN", … }`.

**Error codes:** `SUP_STATUS_INVALID` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SUP-009-01 | Reactivate a blocked supplier on screen | A blocked supplier of the second demo company | The logistics manager "Reactivar", confirms | "Pendiente de revisión"; the history shows a new round submitted by the manager | The stop reason no longer shows | e2e |
| TC-SUP-009-02 | From INACTIVO at once | An inactive supplier | Reactivate | `200`, ACTIVO | Stop fields `null`; no new round; `audit_event` `supplier.reactivate` | api |
| TC-SUP-009-03 | From BLOQUEADO through approval | A blocked supplier | Reactivate as C; then C validates | `200`, PENDIENTE_VALIDACION, round 2 `OPEN` submitted by C; then `422 APR_SEGREGATION_OF_DUTIES` | Round 1 still `APPROVED` | api |
| TC-SUP-009-04 | Wrong status | A supplier under review; a rejected one; an active one | Reactivate each | `409 SUP_STATUS_INVALID` each | | api |
| TC-SUP-009-05 | Stale version, no permission, not found | An inactive supplier | `If-Match: "0"`; as the assistant; another tenant's id | `412`; `403` with `supplier.block`; `404` | | api |
