### UC-SAL-065: Reject a refund to a customer

**Goal:** The approver refuses a prepared refund with a reason.

**Description:** Rejecting frees the amount and the bank reference; the number stays used.

| Field | Value |
|---|---|
| Primary Actor | Finance manager |
| Trigger | "Rechazar" on the refund's page |

**Preconditions:** Permission `customer_refund.approve`; the refund is `PENDIENTE`; not its preparer.

**Postconditions (Success):** The refund `RECHAZADO` with the reason, the round rejected, the reference released; `audit_event` `customer_refund.reject` (WARNING).

**Rules:** BR-SAL-051, BR-APR-002, BR-TRE-018

**Prototype:** V344 `reembolso` (one person records it, L27655-27656); ours takes two people (BR-APR-002), pays one sale (V344:Q3e) and never refunds withheld IVA.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Rechazar" and writes the reason |
| 2 | Web | Sends `POST /api/v1/customer-refunds/{id}/reject` with `{ "reason": "…" }` and `If-Match` |
| 3 | System | In one transaction locks the refund, rejects the round, releases the reference, updates and audits |
| 4 | Web | Shows it rejected |

#### Error Flows

**E1: No permission** (at Step 3) [api] `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` `customer_refund.approve`, before any row is read |
| 2 | Web | Hides the menu entry and the button |

**E2: Not found** (at Step 3) [api] `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `404` for an unknown id, another tenant's, or not a UUID (ADR-0004) |

**E3: No reason** (at Step 3) [api] `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `reason` `REQUIRED` or `TOO_LONG` (500) |

**E4: Its preparer** (at Step 3) [api] `APR_SEGREGATION_OF_DUTIES`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `role` `SUBMITTER` (BR-APR-002); the preparer withdraws instead (UC-SAL-066) |

**E5: Not pending, or stale** (at Step 3) [api] `SAL_REFUND_STATUS_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-SAL-064 E6 |

#### API Endpoint

`POST /api/v1/customer-refunds/{id}/reject`: synchronous; **`If-Match` required**.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-065-01 | Reject | A pending refund | `POST` with a reason | `RECHAZADO` | The amount and the reference are free again | api |
| TC-SAL-010-31 | A rejected refund holds nothing |  | Void the receipt | `200` |  | api |
