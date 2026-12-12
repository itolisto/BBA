### UC-BIL-011: Discard a pre-invoice

**Goal:** The preparer drops a pre-invoice that should not be billed, so the period can be billed again or left unbilled.

**Description:** A `BORRADOR` or `REVISADA` pre-invoice becomes `DESCARTADA` with a reason (BR-BIL-004); its extras go back to `PENDIENTE`; the contract's period is free for a new generation (UC-BIL-004 A2).

| Field | Value |
|---|---|
| Primary Actor | Billing preparer |
| Trigger | "Descartar" on a pre-invoice's page |

**Preconditions:** Permission `billing.prepare`.

**Postconditions (Success):** The pre-invoice `DESCARTADA` with its reason; its extras `PENDIENTE` without a pre-invoice; version one higher; an `audit_event` `billing_bill.discard` (WARNING).

**Rules:** BR-BIL-004, BR-BIL-007, BR-APR-005

**Prototype:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Gives a reason and confirms |
| 2 | Web | Sends `POST /api/v1/billing/bills/{id}/discard` with `{ reason }` and `If-Match` |
| 3 | System | Validates the body (E2); locks the pre-invoice `FOR UPDATE`; compares the version (E4); checks the status (E3) |
| 4 | System | Sets it `DESCARTADA`, gives its extras back, writes the audit event; answers `200` with it |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `billing.prepare` |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `reason` `REQUIRED`, `TOO_SHORT` (5), `TOO_LONG` (200) |

**E3: Not discardable** (at Step 3) `BIL_STATUS_INVALID` (BR-BIL-004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.status`: an emitted one is undone only by voiding its sale (UC-SAL-004) |

**E4: Version or not found** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412`; `428`; `404` |

#### Alternative Flows

**A1: The user cancels** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Closes the dialog; nothing is sent |

#### API Endpoint

`POST /api/v1/billing/bills/{id}/discard` with `{ "reason": "El contrato se factura por separado este mes." }`: synchronous. **`If-Match` required.** Answers `200` with UC-BIL-006's shape.

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Error codes:** `VALIDATION_FAILED` (400), `BIL_STATUS_INVALID` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-BIL-011-01 | Discarded, the extras given back | A `REVISADA` pre-invoice with an extras line | Discard it | `200`, `DESCARTADA` | The extras `PENDIENTE`; the period due again (TC-BIL-004-04) | api |
| TC-BIL-011-02 | Status, body, version | An `EMITIDA` one; a draft at version 2 | Discard each; no reason; `If-Match: "1"` | `409`; `400`; `412` | | api |
