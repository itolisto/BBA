### UC-PUR-012: Review a revision

**Goal:** The purchasing reviewer approves a small revision, or validates a large one for its authorisation.

**Description:** The review of a `PENDIENTE_REVISION` revision with the order's own step table (R3, "Who takes the next step", by the revision's round's step count and the revised level): a one-step round of a level-1 revision is approved by the review, which applies it to the order (as UC-PUR-013); a two-step round (level 3) is validated, and the revision waits for its authorisation (`PENDIENTE_AUTORIZACION`); a one-step round of a level-2 revision is the authorisation's (E5). The proposer cannot review (BR-APR-002).

| Field | Value |
|---|---|
| Primary Actor | Purchasing reviewer |
| Trigger | "Revisar" on the revision, on the order's page |

**Preconditions:** Permission `purchase_order.review`; the revision `PENDIENTE_REVISION`.

**Postconditions (Success):** Level 1: the revision `APROBADA`, its round `APPROVED`, the order applied (UC-PUR-013, step 4). Level 3: `PENDIENTE_AUTORIZACION`, the round's `VALIDATE` step. The revision's `version` one higher; an `audit_event` `purchase_order.revision.review`.

**Rules:** BR-PUR-010, BR-PUR-001, BR-APR-002

**Prototype:** none (c-62 b).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Revisar" on the pending revision; confirms |
| 2 | Web | Sends `POST /api/v1/purchase-orders/{id}/revisions/{number}/review` with `If-Match` (the revision's `version`) |
| 3 | System | Locks the revision; checks the version, the status and the step awaited |
| 4 | System | One step: locks the order, checks again each changed line against what posted invoices bill (E6), approves the round and applies the revision (UC-PUR-013 step 4). Two steps: validates the round and sets `PENDIENTE_AUTORIZACION`. Inserts the `audit_event` |
| 5 | System | Answers `200` with the order and its `ETag` |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN`: without `purchase_order.review`, `403`.

**E2: Wrong status** `PUR_REVISION_STATUS_INVALID` (BR-PUR-010): not `PENDIENTE_REVISION`, `409` with `params.status`.

**E3: Segregation of duties** `APR_SEGREGATION_OF_DUTIES` (BR-APR-002): the proposer, `422` with `params.step` and `params.role` `SUBMITTER`.

**E4: Stale or missing version, not found** [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`: `412`, `428`, `404` (an unknown number or another company's order).

**E5: The authorisation's step** `AUTH_FORBIDDEN` (BR-PUR-001): a one-step level-2 revision, `403` naming `purchase_order.approve`.

**E6: Below what is billed** `PUR_REVISION_BELOW_BILLED` (BR-PUR-010): an invoice posted since the proposal bills a changed line above its revised quantity, `422` with `params.line` and `params.posted`; nothing changes (the revision stays pending; it is rejected or withdrawn and proposed again). Since the user decision of 2026-12-07 (a) nothing of the order posts while its revision is pending (UC-PAY-003 E20, UC-PAY-012 E9, UC-PAY-014 E4), so the API no longer reaches this flow: the check stays, under the order's lock, as a second line beside the order lines' guard (TC-PUR-013-05).

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/purchase-orders/{id}/revisions/{number}/review`: synchronous, no body. **`If-Match` required** (the revision's version). Answers the order.

**Error codes:** `PUR_REVISION_STATUS_INVALID` (409), `PUR_REVISION_BELOW_BILLED` (422), `APR_SEGREGATION_OF_DUTIES` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PUR-012-01 | Level 1 approved by the review | A level-1 revision proposed by A | B reviews | `200`; revision `APROBADA`; the order's lines, total and `revisionNo` its | The round `APPROVED` by B | api |
| TC-PUR-012-02 | Level 3 validated | A level-3 revision proposed by A | B reviews | `PENDIENTE_AUTORIZACION`; the order unchanged | — | api |
| TC-PUR-012-03 | Refusals | A level-2 revision; the proposer; a stale version | B reviews it; A reviews; stale | `403` naming `purchase_order.approve`; `422 APR_SEGREGATION_OF_DUTIES`; `412` | — | api |
