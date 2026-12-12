### UC-PUR-015: Withdraw one's own revision

**Goal:** The proposer takes back a revision no longer wanted.

**Description:** The proposer (with `purchase_order.create`) withdraws a pending revision: it becomes `RETIRADA` and its round `WITHDRAWN` by the engine's `WITHDRAW` step (ADR-0017, amendment 5, as extended 2026-12-07). Nobody else withdraws it (the database checks the step's actor is the revision's creator); others reject it (UC-PUR-014). The order is not touched.

| Field | Value |
|---|---|
| Primary Actor | Purchasing assistant who proposed it |
| Trigger | "Retirar" on the revision |

**Preconditions:** Permission `purchase_order.create`; the caller proposed the revision; it is pending.

**Postconditions (Success):** The revision `RETIRADA`, its round `WITHDRAWN` with the `WITHDRAW` step; an `audit_event` `purchase_order.revision.withdraw` (WARNING).

**Rules:** BR-PUR-010

**Prototype:** none (c-62 b).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Retirar" on the revision; confirms |
| 2 | Web | Sends `POST /api/v1/purchase-orders/{id}/revisions/{number}/withdraw` with `If-Match` (the revision's version) |
| 3 | System | Locks the revision; checks the version, the status and the proposer; withdraws the round (`Approvals.withdraw`); sets `RETIRADA`; inserts the `audit_event`; answers `200` with the order |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN`: without `purchase_order.create`, `403`.

**E2: Wrong status** `PUR_REVISION_STATUS_INVALID`: not pending, `409`.

**E3: Not the proposer** `PUR_NOT_DRAFT_CREATOR` (BR-PUR-010): `403`; its code is the order's "only its creator" refusal, reused.

**E4: Stale or missing version, not found** `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`.

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/purchase-orders/{id}/revisions/{number}/withdraw`: synchronous, no body. **`If-Match` required** (the revision's version).

**Error codes:** `PUR_REVISION_STATUS_INVALID` (409), `PUR_NOT_DRAFT_CREATOR` (403), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PUR-015-01 | Withdrawn | A pending revision proposed by A | A withdraws | `200`; `RETIRADA`; its round `WITHDRAWN` with the steps `SUBMIT`, `WITHDRAW` | The order unchanged; a new revision may be proposed | api |
| TC-PUR-015-02 | Refusals | The same; an approved revision | B (with `purchase_order.create`) withdraws; A withdraws the approved one | `403 PUR_NOT_DRAFT_CREATOR`; `409 PUR_REVISION_STATUS_INVALID` | — | api |
