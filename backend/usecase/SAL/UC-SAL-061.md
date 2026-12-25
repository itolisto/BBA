### UC-SAL-061: See a refund to a customer

**Goal:** See one refund with who prepared it, who decided it, its entry and why an action is not available.

**Description:** The refund's page, from the list, the tray (UC-REP-025) or after its preparation. Its print is this page.

| Field | Value |
|---|---|
| Primary Actor | Treasurer, finance manager, accountant, auditor |
| Trigger | A row of the list, or the tray's link |

**Preconditions:** Permission `customer_refund.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-SAL-051, BR-APR-002, BR-APR-005

**Prototype:** V344 `reembolso` (one person records it, L27655-27656); ours takes two people (BR-APR-002), pays one sale (V344:Q3e) and never refunds withheld IVA.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens a refund |
| 2 | Web | Sends `GET /api/v1/customer-refunds/{id}` |
| 3 | System | Answers `200` with the refund, its `ETag`, `round` (who prepared, who decided, the reason), `entry`, `reversal` and, for a session that holds `customer_refund.approve` on a pending refund it may not approve, `barred.role` (`SUBMITTER`, or `CONFIRMER` for who confirmed a cheque counted in it) |
| 4 | Web | Shows it, with the buttons its status and the session allow, and "Imprimir" |

#### Error Flows

**E1: No permission** (at Step 3) [api] `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` `customer_refund.read`, before any row is read |
| 2 | Web | Hides the menu entry and the button |

**E2: Not found** (at Step 3) [api] `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `404` for an unknown id, another tenant's, or not a UUID (ADR-0004) |

#### API Endpoint

`GET /api/v1/customer-refunds/{id}`: synchronous; answers `ETag`.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-061-01 | Who prepared and who decided | A pending and an approved refund | `GET` | `round.requestedBy`, `decidedBy`, `decidedAt` | `bankAccount` only with `bank.read`; another tenant `404` | api |
