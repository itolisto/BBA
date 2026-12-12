### UC-SUP-029: Approve an authorised third party

**Goal:** A manager other than the requester confirms the third party, so a cheque may name it (slice 14b).

**Description:** One step after the request (ADR-0017 amendment 9, Proposed): the approver checks the proof and the supplier. Approval needs the proof attached and the supplier ACTIVO, read `FOR SHARE` under the party's lock; the engine refuses the requester (BR-APR-002). Slice T-SUP; a real case to confirm with the client (UC-SUP-024).

| Field | Value |
|---|---|
| Primary Actor | Logistics manager |
| Trigger | "Aprobar" on a pending party's page |

**Preconditions:** Permission `supplier.approve`; the party is pending.

**Postconditions (Success):** `ACTIVO`; the round `APPROVED` with the approver's `APPROVE` step; `version` + 1; an `audit_event` `third_party.approve`.

**Rules:** BR-SUP-021, BR-APR-001, BR-APR-002, BR-APR-005

**Prototype:** V231 `approveThird` L27179, its log `TERCERO_ALTA_AUTORIZADA`; the demo self-approval `DEMO145_…` is not ported. Deliberate differences: rows of "Prototype parity", V231.

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the proof, then "Aprobar" and confirms |
| 2 | Web | Sends `POST /api/v1/third-parties/{id}/approve` with `If-Match` |
| 3 | System | Locks the party, then its round (the engine), then the supplier `FOR SHARE`; checks the version, the status, the proof and the supplier |
| 4 | System | `Approvals.approve` (E3); sets `ACTIVO`; writes the audit event |
| 5 | System | Answers `200` with the party and its `ETag` |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `supplier.approve` |

**E2: Not pending** (at Step 3) `SUP_THIRD_PARTY_STATUS_INVALID` (BR-SUP-021)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.status` |

**E3: Its requester** (at Step 4) `APR_SEGREGATION_OF_DUTIES` (BR-APR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` from the engine; nothing changes |
| 2 | Web | "Aprobar" is disabled for the requester: "Usted solicitó este tercero." |

**E4: No proof** (at Step 3) `SUP_THIRD_PARTY_PROOF_MISSING` (BR-SUP-021)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422`; nothing changes |

**E5: The supplier is not active** (at Step 3) `SUP_STATUS_INVALID` (BR-SUP-021, BR-SUP-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.status`, the supplier's |

**E6: Stale or missing version, not found** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412`; `428`; `404` |

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/third-parties/{id}/approve`: synchronous. **`If-Match` required.** No body.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `SUP_THIRD_PARTY_STATUS_INVALID` (409), `SUP_THIRD_PARTY_PROOF_MISSING` (422), `SUP_STATUS_INVALID` (409), `APR_SEGREGATION_OF_DUTIES` (422).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SUP-029-01 | Approved | A pending party with its proof, requested by U | Approve as V | `200` | `ACTIVO`; the round `APPROVED` with V's step; one `audit_event` `third_party.approve` | api |
| TC-SUP-029-02 | The requester, even ADMIN | A party requested by an ADMIN | Approve as that ADMIN | `422 APR_SEGREGATION_OF_DUTIES` | Still pending | api |
| TC-SUP-029-03 | No proof; supplier not active | A pending party without proof; one whose supplier was blocked | Approve each | `422 SUP_THIRD_PARTY_PROOF_MISSING`; `409 SUP_STATUS_INVALID` | | api |
| TC-SUP-029-04 | Not pending, stale, permission, isolation | An approved party | Approve again; `If-Match: "0"`; without `supplier.approve`; as a user of another tenant | `409`; `412`; `403`; `404` | | api |
| TC-SUP-029-05 | Concurrent block | A pending party with proof; its supplier ACTIVO | Approve while another transaction blocks the supplier | One waits for the other: either the block goes first and the approval answers `409 SUP_STATUS_INVALID`, or the approval goes first | The supplier is read `FOR SHARE` | api |
| TC-SUP-029-06 | The database keeps the lifecycle | As the owner role | A party `ACTIVO` with its round `OPEN`; inserted `ACTIVO`; its name changed; a second pending party with a taken DPI; a `THIRD_PARTY` round with `step_count` 2 | Refused each | BR-SUP-021 and the subject's count hold without the application | api |
