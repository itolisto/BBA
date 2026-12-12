### UC-PER-009: Reject a reopening

**Goal:** Another person refuses a reopening request, with a reason.

**Description:** A holder of `period.reopen` other than the requester rejects a pending request with a reason (one step, BR-PER-009; the engine's segregation, BR-APR-002, bars the requester). The period does not change; the requester may ask again. Split from UC-PER-005 so each endpoint has its own use case (as UC-SUP-006 and UC-SUP-007). Slice 13a.

| Field | Value |
|---|---|
| Primary Actor | Accounting user (the approver) |
| Trigger | On the periods screen, reached also from "Por atender", clicks "Rechazar" on a month with a pending request |

**Preconditions:** Permission `period.reopen`. The request is `PENDIENTE`. The person is not its requester.

**Postconditions (Success):** The request `RECHAZADA` with `decidedBy`, `decidedAt` and `rejectReason`; its round `REJECTED` with the reason; the period unchanged; an `audit_event` `period.reopen_reject` (`WARNING`).

**Rules:** BR-PER-009, BR-APR-001, BR-APR-002, BR-AUD-002, BR-APR-005

**Prototype:** none (the prototype has no request to reject). Deliberate: c-21 b, c-74 b.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Sees the month's pending request with its reason and requester, clicks "Rechazar", writes the reason and confirms |
| 2 | Web | Sends `POST /api/v1/period-reopen-requests/{id}/reject` with `{ "reason": "..." }`, `If-Match: "<request version>"` and `X-XSRF-TOKEN` |
| 3 | System | Runs the checks of "Every authenticated request" and validates the body |
| 4 | System | In one transaction, locks the request's period `FOR NO KEY UPDATE`, then the request `FOR UPDATE`; checks the version and that it is `PENDIENTE`; rejects its round through the engine with the reason (which refuses the requester); sets the request `RECHAZADA` with `rejectReason`; leaves the period as it is; inserts the `audit_event` `period.reopen_reject` (entity: the period; `after` holds the year, the month, the request id and the reason; `WARNING`) |
| 5 | System | Answers `200` with the request and the new `ETag` |
| 6 | Web | The month shows "Cerrado" with no pending request; the requester may ask again |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `period.reopen` |

**E2: Request not found** (at Step 4) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `404`, the same for an unknown id, another tenant's id and a malformed one |

**E3: The requester rejects** (at Step 4) `APR_SEGREGATION_OF_DUTIES` (BR-APR-002, BR-PER-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The requester rejects their own request. Answers `422` with `params.step` `REJECT` and `params.role` `SUBMITTER`; nothing changes (the requester cannot withdraw a request in 13a) |

**E4: Not pending** (at Step 4) `PER_REOPEN_NOT_PENDING` (BR-PER-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The request was decided already (the version matched). Answers `409` with `params.status`; nothing changes |

**E5: Stale version; missing `If-Match`** (at Step 4) `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428` without the header |

**E6: No reason** (at Step 3) [api] `VALIDATION_FAILED` (BR-APR-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No `reason` of 1 to 500 characters (trimmed): `REQUIRED` or `TOO_LONG`; an unknown field `UNKNOWN_FIELD`. Answers `400` |

**E7: Missing or wrong XSRF header** (at Step 3) [api] `CSRF_TOKEN_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` |

#### Alternative Flows

**A1: Approve** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Aprobar reapertura" instead: UC-PER-005 |

#### API Endpoint

`POST /api/v1/period-reopen-requests/{id}/reject`: synchronous. **`If-Match` required** (the request's version). `Idempotency-Key` not used (the version makes a repeat harmless).

**Headers Required:** `If-Match`, `X-XSRF-TOKEN`, `Content-Type: application/json`.

**Sample Request**

```json
{ "reason": "El ajuste puede registrarse en el mes actual" }
```

**Sample Response** `200`, `ETag: "2"`: the request as in UC-PER-004, with `"status": "RECHAZADA"`, `"decidedBy"`, `"decidedAt"`, `"rejectReason"` and `"version": 2`.

**Error codes:** `APR_SEGREGATION_OF_DUTIES` (422), `PER_REOPEN_NOT_PENDING` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PER-009-01 | Reject from the screen | A pending request by another user | Click "Rechazar", write a reason, confirm | The month shows "Cerrado" with no pending request | | e2e |
| TC-PER-009-02 | Reject | A pending request | `POST reject` by another holder with a reason | `200`, `RECHAZADA` | `rejectReason`; the period still `CLOSED`, its version unchanged; the round `REJECTED`; a new request may then be made | api |
| TC-PER-009-03 | Audit event | A pending request | Reject | `200` | One `period.reopen_reject` with `after.reason`, `WARNING` | api |
| TC-PER-009-04 | The requester cannot reject | A pending request | `reject` by its requester | `422 APR_SEGREGATION_OF_DUTIES` | `params.role` `SUBMITTER`, `params.step` `REJECT`; nothing changes | api |
| TC-PER-009-05 | Not pending | An approved request | `reject` with its current version | `409 PER_REOPEN_NOT_PENDING` | `params.status` `APROBADA` | api |
| TC-PER-009-06 | No reason, stale version | A pending request | `{}`; a blank reason; 501 characters; an extra field; `If-Match: "0"` | `400 VALIDATION_FAILED`; `412 VERSION_CONFLICT` | `REQUIRED`, `REQUIRED`, `TOO_LONG`, `UNKNOWN_FIELD`; nothing changes | api |
| TC-PER-009-07 | No permission, XSRF, unknown id, tenant isolation | A pending request of tenant A | Without `period.reopen`; without XSRF; a random id; as a holder of B | `403`; `403`; `404`; `404` | A's request pending | api |
