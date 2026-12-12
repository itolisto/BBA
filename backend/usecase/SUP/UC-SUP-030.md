### UC-SUP-030: Reject an authorised third party

**Goal:** A manager other than the requester refuses the third party, with a reason.

**Description:** The one step's other end: `RECHAZADO` with the reason, the round `REJECTED`. A rejected party frees its DPI for a new request (BR-SUP-021). Slice T-SUP; a real case to confirm with the client (UC-SUP-024).

| Field | Value |
|---|---|
| Primary Actor | Logistics manager |
| Trigger | "Rechazar" on a pending party's page |

**Preconditions:** Permission `supplier.approve`; the party is pending.

**Postconditions (Success):** `RECHAZADO`, `rejectReason`; the round `REJECTED` with the step and the reason; `version` + 1; an `audit_event` `third_party.reject` (WARNING) with the reason.

**Rules:** BR-SUP-021, BR-APR-002, BR-APR-005

**Prototype:** V231 `rejectThird` L27180, its log `TERCERO_ALTA_RECHAZADA`. Deliberate differences: rows of "Prototype parity", V231.

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `POST /api/v1/third-parties/{id}/reject` with `{ "reason" }` and `If-Match` |
| 2 | System | Locks the party; checks version and status; `Approvals.reject` (E3); sets `RECHAZADO`; writes the audit event |
| 3 | System | Answers `200` with the party |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `supplier.approve` |

**E2: Invalid body, not pending** (at Step 2) `VALIDATION_FAILED`, `SUP_THIRD_PARTY_STATUS_INVALID` (BR-SUP-021)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `reason` missing or over 500: `400`; not pending: `409` |

**E3: Its requester** (at Step 2) `APR_SEGREGATION_OF_DUTIES` (BR-APR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` |

**E4: Stale or missing version, not found** (at Step 2) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412`; `428`; `404` |

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/third-parties/{id}/reject`: synchronous. **`If-Match` required.** Body `{ "reason" }`.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `SUP_THIRD_PARTY_STATUS_INVALID` (409), `APR_SEGREGATION_OF_DUTIES` (422).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SUP-030-01 | Rejected, and the DPI freed | A pending party requested by U | Reject as V with a reason; then request another with the same DPI | `200`; `201` | `RECHAZADO` with the reason; the round `REJECTED`; `audit_event` `third_party.reject` WARNING | api |
| TC-SUP-030-02 | Refused | A pending party requested by U | As U; without a reason; once rejected, again | `422 APR_SEGREGATION_OF_DUTIES`; `400`; `409` | | api |
