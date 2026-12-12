### UC-BIL-008: Rebuild a pre-invoice

**Goal:** The preparer recomputes a pre-invoice from the current hours, rates and extras, dropping its corrections.

**Description:** For a pre-invoice whose contract, rates or extras changed since it was generated (a new rate from inside the period shows as `rateNow`, UC-BIL-006). The lines are computed again exactly as UC-BIL-004 step 5 does (BR-BIL-008), the period's `PENDIENTE` extras are taken and the corrections dropped. The rebuilder joins `changed_by` (BR-BIL-009).

| Field | Value |
|---|---|
| Primary Actor | Billing preparer |
| Trigger | "Reconstruir" on a pre-invoice's page |

**Preconditions:** Permission `billing.prepare`; the pre-invoice `BORRADOR` or `REVISADA`.

**Postconditions (Success):** New lines and total; `BORRADOR`; `changed_by` holds the person; version one higher; an `audit_event` `billing_bill.rebuild` with the totals before and after.

**Rules:** BR-BIL-008, BR-BIL-001, BR-BIL-007, BR-BIL-009, BR-SAL-005, BR-PRL-023, BR-APR-005

**Prototype:** V231 rebuilds a draft by generating it again.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `POST /api/v1/billing/bills/{id}/rebuild` with `If-Match` |
| 2 | System | Locks the pre-invoice `FOR UPDATE`; compares the version (E2); checks its status (E3) |
| 3 | System | Reads the verified hours as UC-BIL-004 step 4 (E4), then locks the customer `FOR SHARE` and reads the contract, its lines and rates (E5), then locks the period's extras (its own and the `PENDIENTE` ones) `FOR UPDATE` in id order, and computes the lines as UC-BIL-004 step 5. Lock order, built in 21a: the pre-invoice, payroll's periods, the customer, the extras |
| 4 | System | Updates the pre-invoice first, in one update (`BORRADOR`, the review cleared, the person added to `changed_by`, the new total, the version one up), then replaces the lines, gives its own extras back (`PENDIENTE`) and takes the period's `PENDIENTE` extras again, keeps the invoice date and description, writes the audit event; answers `200` with the pre-invoice |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `billing.prepare` |

**E2: Version or not found** (at Step 2) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412`; `428`; `404` |

**E3: Not rebuildable** (at Step 2) `BIL_STATUS_INVALID` (BR-BIL-004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.status` |

**E4: Hours not validated** (at Step 3) [api] `BIL_HOURS_NOT_VALIDATED` (BR-BIL-008, BR-PRL-023)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `from` and `to`. Kept as a check though payroll refuses to reopen a period a live pre-invoice uses (`AttendanceHolds`, UC-PRL-016) |

**E5: The contract no longer billable** (at Step 3) `BIL_CONTRACT_NOT_BILLABLE`, `SERVICE_UNAVAILABLE` (BR-BIL-005, BR-BIL-008; built in 21a)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.reason` and `params.contract` as UC-BIL-004 E4 (its frequency, its customer or its validity changed since the generation, or it was left with no line in force or a line without a rate; a new rate is what the rebuild takes, TC-BIL-008-01); the pre-invoice is left as it was and can be discarded. A post in force that the hours' read did not cover `503` |

#### Alternative Flows

**A1: Nothing moved** (at Step 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The same lines are written again; the review is still cleared, since the rebuilder changed it |

#### API Endpoint

`POST /api/v1/billing/bills/{id}/rebuild`: synchronous, no body. **`If-Match` required.** Answers `200` with UC-BIL-006's shape.

**Headers Required:** `If-Match`, `X-XSRF-TOKEN`.

**Error codes:** `BIL_STATUS_INVALID` (409), `BIL_HOURS_NOT_VALIDATED` (409), `BIL_CONTRACT_NOT_BILLABLE` (422), `SERVICE_UNAVAILABLE` (503), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-BIL-008-01 | Rebuilt from the new rate and extras | A corrected `REVISADA` pre-invoice; then post A's rate changed from inside the period and a new extra recorded | Rebuild | `200`, `BORRADOR` | The new rate on A's line; the correction dropped; the extra `FACTURADO`; `changed_by` holds the rebuilder | api |
| TC-BIL-008-02 | Status, version, tenancy | An `EMITIDA` one; a draft at version 3 | Rebuild each; `If-Match: "2"`; as company B | `409 BIL_STATUS_INVALID`; `412`; `404` | | api |
