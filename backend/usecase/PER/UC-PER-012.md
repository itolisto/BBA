### UC-PER-012: Reject a year's closing

**Goal:** Another holder refuses the closing request, with a reason.

**Description:** One step (BR-APR-002 bars the requester). Nothing posts; the requester may ask again. Slice 22.

| Field | Value |
|---|---|
| Primary Actor | Accounting user (the approver) |
| Trigger | Clicks "Rechazar" on a pending closing |

**Preconditions:** Permission `year_close.post`; the closing `PENDIENTE`; the person is not its requester.

**Postconditions (Success):** The closing `RECHAZADO` with `decidedBy`, `decidedAt` and `rejectReason`; the round `REJECTED`; an `audit_event` `year_close.reject` (`CRITICAL`).

**Rules:** BR-JRN-020, BR-APR-001, BR-APR-002, BR-AUD-002, BR-APR-005

**Prototype:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Rechazar", writes the reason and confirms |
| 2 | Web | Sends `POST /api/v1/year-closes/{id}/reject` with `{ "reason": "..." }`, `If-Match` and `X-XSRF-TOKEN` |
| 3 | System | Runs the checks and validates the body |
| 4 | System | Locks the closing, checks version and status, rejects the round with the reason, updates the closing, writes the audit event |
| 5 | System | Answers `200` with the closing |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` |

**E2: Not pending** (at Step 4) `PER_YEAR_CLOSE_STATUS_INVALID` (BR-JRN-020)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.status` |

**E3: The requester rejects** (at Step 4) `APR_SEGREGATION_OF_DUTIES` (BR-APR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` |

**E4: No reason** (at Step 3) `VALIDATION_FAILED` (BR-APR-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `reason` of 1 to 500 characters (trimmed): `REQUIRED` or `TOO_LONG`; an unknown field `UNKNOWN_FIELD`. `400` |

#### Alternative Flows

**A1: Approve** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Aprobar y contabilizar" instead: UC-PER-011 |

#### API Endpoint

`POST /api/v1/year-closes/{id}/reject`: synchronous. **`If-Match` required.**

**Headers Required:** `If-Match`, `X-XSRF-TOKEN`, `Content-Type: application/json`.

**Sample Request**

```json
{ "reason": "Falta un asiento de ajuste" }
```

**Sample Response** `200`, `ETag: "2"`: the closing with `"status": "RECHAZADO"` and `"rejectReason"`.

**Error codes:** `APR_SEGREGATION_OF_DUTIES` (422), `PER_YEAR_CLOSE_STATUS_INVALID` (409), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401)

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PER-012-01 | Reject | A pending closing | `POST reject` by another holder | `200` `RECHAZADO` | `rejectReason`; approving it later answers `409 PER_YEAR_CLOSE_STATUS_INVALID` | api |
| TC-PER-012-02 | A new request after a rejection | A rejected closing | `POST` the year again | `201` `PENDIENTE` | Two rows: `RECHAZADO`, `PENDIENTE` | api |
| TC-PER-012-03 | December does not close without its closing | December with result balances, no closing | `POST` December's close; approve a closing; close again | `409 PER_DOCUMENTS_PENDING` with `params.check` `PER_YEAR_CLOSE_MISSING`; then `200` | BR-PER-012 | api |
