### UC-PUR-013: Authorise a revision

**Goal:** The authoriser of the revised level approves the revision, which corrects the order in place.

**Description:** Approves a revision's round (a validated two-step round at `PENDIENTE_AUTORIZACION`, or the single step of a one-step round at `PENDIENTE_REVISION`, R3) and applies it in the same transaction: the order takes the revision's lines (an existing line's quantity and price updated, the new lines inserted), its total, line count and quote reference, `revisionNo` the revision's number, and its status again from what its posted invoices bill (BR-PUR-004: `APROBADA` with nothing posted, `FACTURADA` when every line's posted quantity reaches its quantity, else `FACTURADA_PARCIAL`; a raised quantity may reopen a `FACTURADA` order). Level 3 needs `purchase_order.approve_unlimited` too. The proposer and, for two steps, the validator do not authorise (BR-APR-002). The invoice that prompted it stays `DIFERENCIA_RECHAZADA` until it is compared again (UC-PAY-014, decision 5 of the 12c list); another invoice of the order still waiting whose differences the revision changed is compared again the same way (UC-PAY-014 A2, user decision 2026-12-07 (b)).

| Field | Value |
|---|---|
| Primary Actor | Logistics manager (management at level 3) |
| Trigger | "Autorizar" on the revision |

**Preconditions:** Permission `purchase_order.approve` (and `purchase_order.approve_unlimited` at level 3); the revision awaiting its authorisation.

**Postconditions (Success):** The revision `APROBADA`, its round `APPROVED`; the order's content the revision's, `revisionNo` its number, `version` one higher; an `audit_event` `purchase_order.revision.approve` with the total and the order's new status.

**Rules:** BR-PUR-010, BR-PUR-001, BR-PUR-004, BR-APR-002

**Prototype:** none (c-62 b).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Autorizar" on the revision; confirms |
| 2 | Web | Sends `POST /api/v1/purchase-orders/{id}/revisions/{number}/approve` with `If-Match` (the revision's version) |
| 3 | System | Locks the revision; checks the version, the status and the step, and `purchase_order.approve_unlimited` at level 3; locks the order; checks each changed line against what posted invoices bill (E6) |
| 4 | System | In one transaction: approves the round (`Approvals.approve`); sets the revision `APROBADA`; updates the order's header (revision number, total, line count, quote reference, status) and then its lines; inserts the `audit_event`. The database checks at commit that the order is the revision's content and its status agrees with its posted invoices |
| 5 | System | Answers `200` with the order and its new `ETag` |
| 6 | Web | Shows "Se autorizó la modificación {n}; la orden quedó corregida." |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN`: without `purchase_order.approve`, `403`.

**E2: Wrong status** `PUR_REVISION_STATUS_INVALID` (BR-PUR-010): neither awaiting its authorisation (a two-step round not yet validated included), `409` with `params.status`.

**E3: Level 3** `AUTH_FORBIDDEN` (BR-PUR-001): without `purchase_order.approve_unlimited`, `403` naming it.

**E4: Segregation of duties** `APR_SEGREGATION_OF_DUTIES` (BR-APR-002): the proposer or the validator, `422`.

**E5: Stale or missing version, not found** [api] `412`, `428`, `404`.

**E6: Below what is billed** `PUR_REVISION_BELOW_BILLED`: as UC-PUR-012 E6.

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/purchase-orders/{id}/revisions/{number}/approve`: synchronous, no body. **`If-Match` required** (the revision's version). Answers the order.

**Error codes:** `PUR_REVISION_STATUS_INVALID` (409), `PUR_REVISION_BELOW_BILLED` (422), `APR_SEGREGATION_OF_DUTIES` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PUR-013-01 | Authorise on screen | A revision the spec proposes | The manager "Autorizar" | The notice; the order's lines show the revised price | — | e2e |
| TC-PUR-013-02 | Applied | A level-2 revision (one step) of a `FACTURADA` order that raises line 1 and adds a line | C authorises | `200`; the order `FACTURADA_PARCIAL`, its total and lines the revision's, `revisionNo` 1 | The invoice still `DIFERENCIA_RECHAZADA`; UC-PUR-010 lists the order again | api |
| TC-PUR-013-03 | Level 3 | Validated by B | C without `approve_unlimited`; B; D | `403`; `422`; `200` | — | api |
| TC-PUR-013-04 | Nothing posts while it is pending (rewritten for the user decision 2026-12-07 (a); it read "an invoice of 4 posts after the proposal, the authorisation answers `PUR_REVISION_BELOW_BILLED`") | A revision lowering line 1 to 3; an invoice of 4 on line 1 waits | Authorise the invoice; withdraw the revision; authorise the invoice | `409 PAY_ORDER_UNDER_REVISION`; `200`; `200` | The revision stayed pending until withdrawn (with TC-PAY-012-07) | api |
| TC-PUR-013-05 | The order's guards | As the owner role | change an approved order's total without a revision; step `revision_no` to a pending revision; update a line's quantity to its applied revision's but its item; delete a line | Each refused | — | api |
