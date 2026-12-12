### UC-BIL-003: Cancel an extra service

**Goal:** The preparer withdraws an extra service the customer cancelled or that was recorded by mistake.

**Description:** Only a `PENDIENTE` one is cancelled, with a reason (BR-BIL-007). A billed one is not: its pre-invoice is discarded (UC-BIL-011) or its sale voided first, which gives it back.

| Field | Value |
|---|---|
| Primary Actor | Billing preparer |
| Trigger | "Cancelar" on a row of "Servicios adicionales" |

**Preconditions:** Permission `billing.prepare`.

**Postconditions (Success):** The extra `CANCELADO` with its reason; its version one higher; an `audit_event` `billing_extra.cancel`.

**Rules:** BR-BIL-007, BR-APR-005

**Prototype:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Gives a reason and confirms |
| 2 | Web | Sends `POST /api/v1/billing/extra-services/{id}/cancel` with `{ reason }` and `If-Match` |
| 3 | System | Validates the body (E2); locks the extra `FOR UPDATE`; compares the version (E4); checks it is `PENDIENTE` (E3) |
| 4 | System | Sets it `CANCELADO` with the reason; writes the audit event; answers `200` with it and its `ETag` |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `billing.prepare` |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `reason` `REQUIRED`, `TOO_SHORT` (5), `TOO_LONG` (200); an unknown field `UNKNOWN_FIELD` |

**E3: Billed or cancelled already** (at Step 3) `BIL_EXTRA_BILLED` (BR-BIL-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.status` (`FACTURADO` or `CANCELADO`) |

**E4: Version or not found** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428`; `404` (another company's included) |

#### Alternative Flows

**A1: The user cancels** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Closes the dialog; nothing is sent |

#### API Endpoint

`POST /api/v1/billing/extra-services/{id}/cancel` with `{ "reason": "El cliente retiró la solicitud." }`: synchronous. **`If-Match` required.** Answers `200` with UC-BIL-001's shape.

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Error codes:** `VALIDATION_FAILED` (400), `BIL_EXTRA_BILLED` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-BIL-003-01 | Cancelled, then refused | A pending extra; a billed one | Cancel the first; again; cancel the billed one | `200`; `409 BIL_EXTRA_BILLED` `CANCELADO`; `409` `FACTURADO` | One `billing_extra.cancel` | api |
| TC-BIL-003-02 | Body, version, tenancy | A pending extra at version 1 | No reason; `If-Match: "0"`; none; another company's id | `400`; `412`; `428`; `404` | Nothing changed | api |
