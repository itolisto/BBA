### UC-SAL-066: Withdraw a pending refund

**Goal:** The preparer takes back a refund not yet decided.

**Description:** As a rejection, by its preparer: the amount and the reference are free again, the number stays used.

| Field | Value |
|---|---|
| Primary Actor | Treasurer who prepared it |
| Trigger | "Retirar" on the refund's page |

**Preconditions:** Permission `customer_refund.prepare`; the session prepared it; it is `PENDIENTE`.

**Postconditions (Success):** The refund `RETIRADO`, the round withdrawn, the reference released; `audit_event` `customer_refund.withdraw`.

**Rules:** BR-SAL-051, BR-APR-001, BR-TRE-018

**Prototype:** V344 `reembolso` (one person records it, L27655-27656); ours takes two people (BR-APR-002), pays one sale (V344:Q3e) and never refunds withheld IVA.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Retirar" and confirms |
| 2 | Web | Sends `POST /api/v1/customer-refunds/{id}/withdraw` with `If-Match` |
| 3 | System | In one transaction locks the refund, withdraws the round, releases the reference, updates and audits |
| 4 | Web | Shows it withdrawn |

#### Error Flows

**E1: No permission** (at Step 3) [api] `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` `customer_refund.prepare`, before any row is read |
| 2 | Web | Hides the menu entry and the button |

**E2: Not found** (at Step 3) [api] `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `404` for an unknown id, another tenant's, or not a UUID (ADR-0004) |

**E3: Not its preparer** (at Step 3) [api] `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `reason` `NOT_REQUESTER`, `ADMIN` included |

**E4: Not pending, or stale** (at Step 3) [api] `SAL_REFUND_STATUS_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-SAL-064 E6 |

#### API Endpoint

`POST /api/v1/customer-refunds/{id}/withdraw`: synchronous; **`If-Match` required**; no body.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-066-01 | Only its preparer | A pending refund | Another user, `ADMIN`, the preparer | `403`; `403`; `200` | The amount is free again | api |
