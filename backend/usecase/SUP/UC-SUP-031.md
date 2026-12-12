### UC-SUP-031: Inactivate an authorised third party

**Goal:** A third party may no longer collect cheques for its supplier.

**Description:** An `ACTIVO` party becomes `INACTIVO` for good, with a reason (BR-SUP-021): a party authorised again is a new request. Slice 14b refuses a cheque naming it from then on. Slice T-SUP; a real case to confirm with the client (UC-SUP-024).

| Field | Value |
|---|---|
| Primary Actor | Logistics manager |
| Trigger | "Inactivar" on an active party's page |

**Preconditions:** Permission `supplier.block`; the party is `ACTIVO`.

**Postconditions (Success):** `INACTIVO` with `deactivateReason`, `deactivatedAt`, `deactivatedBy`; `version` + 1; an `audit_event` `third_party.deactivate` (WARNING) with the reason.

**Rules:** BR-SUP-021, BR-APR-005

**Prototype:** V231 `disable` L27181, its log `TERCERO_INACTIVADO`. Deliberate differences: rows of "Prototype parity", V231.

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `POST /api/v1/third-parties/{id}/deactivate` with `{ "reason" }` and `If-Match` |
| 2 | System | Locks the party; checks version and status; sets `INACTIVO`; writes the audit event |
| 3 | System | Answers `200` with the party |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `supplier.block` |

**E2: Invalid body, not active** (at Step 2) `VALIDATION_FAILED`, `SUP_THIRD_PARTY_STATUS_INVALID` (BR-SUP-021)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `reason` missing or over 500: `400`; not `ACTIVO`: `409` with `params.status` |

**E3: Stale or missing version, not found** (at Step 2) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412`; `428`; `404` |

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/third-parties/{id}/deactivate`: synchronous. **`If-Match` required.** Body `{ "reason" }`.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `SUP_THIRD_PARTY_STATUS_INVALID` (409).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SUP-031-01 | Inactivated for good | An active party | Inactivate with a reason; then again; then approve | `200`; `409`; `409` | `INACTIVO` with who, when and why; `audit_event` `third_party.deactivate` WARNING | api |
| TC-SUP-031-02 | Refused | A pending party; an active one | Inactivate the pending one; without `supplier.block`; `If-Match: "0"` | `409`; `403`; `412` | | api |

---
