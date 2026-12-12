### UC-PUR-014: Reject a revision

**Goal:** A reviewer or the authoriser turns a revision down with the reason; the order stays as it was.

**Description:** Moves a pending revision to `RECHAZADA` with a reason (1 to 500 characters), closing its round `REJECTED`, with the permission of the step it replaces exactly as UC-PUR-008 (R3; a level-1 revision's single step takes either code; at authorisation the validator does not reject, BR-PUR-002). The order is not touched; the rejected invoice still waits, so another revision may be proposed or the invoice discarded (UC-PAY-015).

| Field | Value |
|---|---|
| Primary Actor | Purchasing reviewer or logistics manager |
| Trigger | "Rechazar" on the revision, writes the reason |

**Preconditions:** The permission of the step; the revision pending.

**Postconditions (Success):** The revision `RECHAZADA`, its round `REJECTED` with the reason; an `audit_event` `purchase_order.revision.reject` (WARNING).

**Rules:** BR-PUR-010, BR-PUR-001, BR-PUR-002, BR-APR-002

**Prototype:** none (c-62 b).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Rechazar" on the revision; "Motivo del rechazo"; confirms |
| 2 | Web | Sends `POST /api/v1/purchase-orders/{id}/revisions/{number}/reject` with `{ "reason" }` and `If-Match` (the revision's version) |
| 3 | System | As UC-PUR-008 step 3 on the revision |
| 4 | System | Rejects the round (`Approvals.reject`), sets `RECHAZADA`, inserts the `audit_event`; answers `200` with the order |

#### Error Flows

**E1: No permission for the step** `AUTH_FORBIDDEN`: as UC-PUR-008 E1.

**E2: Wrong status** `PUR_REVISION_STATUS_INVALID`: not pending, `409`.

**E3: Segregation of duties** `APR_SEGREGATION_OF_DUTIES`: the proposer, or the validator at authorisation, `422`.

**E4: No reason; stale or missing version; not found** `VALIDATION_FAILED`, `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`.

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/purchase-orders/{id}/revisions/{number}/reject`: synchronous. **`If-Match` required** (the revision's version). Body `{ "reason": "…" }`. Access: any session, the permission checked by the step (E1).

**Error codes:** `VALIDATION_FAILED` (400), `PUR_REVISION_STATUS_INVALID` (409), `APR_SEGREGATION_OF_DUTIES` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PUR-014-01 | Rejected | A pending level-1 revision | B rejects with a reason | `200`; `RECHAZADA`; the order unchanged | A second revision may be proposed | api |
| TC-PUR-014-02 | Refusals | A level-3 revision validated by B | B rejects; a reader rejects; a stale version | `422` `VALIDATOR`; `403`; `412` | — | api |
