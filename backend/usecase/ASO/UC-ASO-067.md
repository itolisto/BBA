### UC-ASO-067: Request a lot's cancellation

**Goal:** Ask for a lot that is not applied to be cancelled, for another person to decide.

**Description:** `POST /api/v1/association/deduction-lots/{id}/cancel` with `If-Match` (the lot's `ETag`) and the body `{reason}` (5 to 300 characters, a single line). The caller needs `association_lot.cancel` (held in the demo association by `ASO_OPERACIONES` and `ADMIN`; provisional). The lot must be `EMITIDO` or `ENVIADO` and have no request waiting. **Lock order:** the lot `FOR NO KEY UPDATE`, the engine's round and step, the lot's update. The request submits the lot's approval round of the subject `ASOC_LOT_CANCEL` (`Approvals.submit`, one step, ADR-0017 amendment 27) with this person as the submitter, and writes `cancel_round_id`, `cancel_reason`, `cancel_requested_by` and `cancel_requested_at` on the lot (the four together, one version higher). **The lot's status does not change:** it is `ANULADO` only when another person approves (UC-ASO-068). While a request waits the lot is neither sent, returned nor applied (BR-ASO-027). The database re-proves that the round named is the lot's own `OPEN` round submitted by the person who updates. The audit event is `association_lot.cancel_request` (WARN: the lot's number and status, never the reason's text) with a flagged log row. The answer is `200` with `LotResponse` and the new `ETag`.

| Field | Value |
|---|---|
| Primary Actor | Association operator (`association_lot.cancel`) |
| Trigger | "Anular lote" on a lot not applied |

**Preconditions:** Permission `association_lot.cancel`; the lot is `EMITIDO` or `ENVIADO` with no request waiting.

**Postconditions (Success):** The lot unchanged in status, holding its cancellation request; an `OPEN` `ASOC_LOT_CANCEL` round with this person as the submitter; version one higher; `association_lot.cancel_request` in the audit and the log.

**Rules:** BR-ASO-027, BR-AUD-005

**Revision UX-6 (designed 2026-12-21; the user's decision UX-6; BR-AUD-005; backend built 2026-12-21, web adoption pending; provisional on the shape, Claude's recommendation, user pre-authorised 2026-12-21):** the lot it answers gives its events' and its cancellation steps' people as `actor` `{ id, name }` (UC-ASO-075, revision UX-6).

**Prototype:** V338's association layer (`ASOC338` L41937, the cancellation of a lot; the list `docs/decisions/lists/v338/T-ASOC.md`, "S5: Collections (HR lots, payments, exceptions)"): ported with a deliberate change: V338 lets one person cancel, here a second person approves (BR-ASO-027).

**Counts:** none (an action on one lot).

**Implementation Status:** Backend built (S5 stage B, 2026-12-20): controller, service, api tests `TC-ASO-067-*` (the db and e2e rows are `AssociationCollectionsDatabaseTest` and the web stage). `ASOC_LOT_CANCEL` is a subject type of the approval engine; the requester's bar is in the service and in the database (TC-ASO-067-10). Web screen built (T-ASOC S5, 2026-12-20); its e2e cases are written and not yet run (web pending until the gate). UX-6 (BR-AUD-005, built 2026-12-21; web adoption pending): the lot it answers names its events' and its cancellation steps' people as UC-ASO-075 (TC-ASO-067-01).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `POST /api/v1/association/deduction-lots/{id}/cancel` with `If-Match` and `{reason}` |
| 2 | System | System runs the checks of "Every authenticated request" and validates the body |
| 3 | System | Locks the lot `FOR NO KEY UPDATE`; checks the version, the status and that no request waits |
| 4 | System | Submits the `ASOC_LOT_CANCEL` round with this person as the submitter |
| 5 | System | Writes the request on the lot, the log row and the audit event and answers `200` with the lot and its new `ETag` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `association_lot.cancel` |

**E2: Not an association** (at Step 2) `ASO_NOT_ENABLED` (BR-ASO-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` (the administrator is refused alike) |

**E3: Not found, invalid body or version** (at Step 2) `RESOURCE_NOT_FOUND, VALIDATION_FAILED, VERSION_REQUIRED, VERSION_CONFLICT` (BR-ASO-027)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404` (no such lot, another company's); `400` with `fieldErrors` (`reason` missing (`REQUIRED`), under 5 or over 300 (`TOO_SHORT`, `TOO_LONG`), with a control character (`INVALID_FORMAT`), an unknown field); no `If-Match`: `428`; a stale version: `412` |

**E4: The lot cannot be cancelled** (at Step 3) `ASO_LOT_STATUS_INVALID` (BR-ASO-027)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.status`, `params.action` `CANCEL_REQUEST` and, when a request already waits, `params.reason` `CANCEL_PENDING`: the lot is `APLICADO` or `ANULADO`, or already has a request; nothing is written |

#### Alternative Flows

**A1: After a rejection** (at Step 3) (BR-ASO-027)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A lot whose request was rejected is as it was (UC-ASO-076): a new request opens a new round |

**A2: A cancelled lot frees the month** (after Step 5) (BR-ASO-024)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Once approved (UC-ASO-068) the month and the loans are free for a new lot (UC-ASO-061) |


#### API Endpoint

`POST /api/v1/association/deduction-lots/{id}/cancel`: synchronous. `If-Match` required; no `Idempotency-Key` (a second call finds the request waiting). Body `{ "reason": "text" }`. Answers `200` with `LotResponse` and the new `ETag`. Writes the audit event `association_lot.cancel_request` (WARN).

**Sample Request**

```json
{ "reason": "El archivo se envió con el mes equivocado" }
```

**Sample Response** `200`

```json
{ "id": "0193d0a0-6b00-7a10-8c01-000000000601", "number": "RH-2026-000001", "month": "2026-12", "status": "EMITIDO", "rowCount": 1,
  "expectedTotal": 450000, "sentReference": null, "sentAt": null, "cancelPending": true, "appliedAt": null,
  "rows": [ { "loanId": "0193d0a0-5a00-7a10-8c01-000000000501", "loanNumber": "PR-2026-000012", "memberCode": "E-0001", "memberName": "Asociado de prueba 001",
    "product": "ORDINARIO", "instalment": 4, "dueOn": "2026-12-30", "planned": 450000, "expected": 450000, "exceptionId": null,
    "opening": 1650000, "interest": 13750, "arrears": 0, "loanVersion": 7 } ],
  "returns": [], "cancel": null, "payments": [], "history": [ { "action": "association_lot.issue", "at": "2026-12-20T15:00:00Z", "actorId": "0193d0a0-0000-7000-8000-0000000000a1", "flagged": false, "detail": { "number": "RH-2026-000001", "rows": 1, "total": 450000 } } ],
  "createdAt": "2026-12-20T15:00:00Z", "createdBy": "0193d0a0-0000-7000-8000-0000000000a1", "version": 1 }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `ASO_NOT_ENABLED` (409), `RESOURCE_NOT_FOUND` (404), `VALIDATION_FAILED` (400), `VERSION_REQUIRED` (428), `VERSION_CONFLICT` (412), `ASO_LOT_STATUS_INVALID` (409).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ASO-067-01 | A request | A lot `ENVIADO`; the caller O holds `association_lot.cancel` | `POST` with `If-Match` and a reason | `200` | The lot still `ENVIADO` with `cancelPending` true, the reason, the requester and the time; an `OPEN` `ASOC_LOT_CANCEL` round submitted by O; version one higher; audit WARN and a flagged log row without the reason's text | api |
| TC-ASO-067-02 | A lot not yet sent | A lot `EMITIDO` | `POST` | `200` | As above; the lot has no sending | api |
| TC-ASO-067-03 | A waiting request blocks the lot | The lot of TC-ASO-067-01 | UC-ASO-064, UC-ASO-074, UC-ASO-065 and UC-ASO-066 on it | `409` each | `ASO_LOT_STATUS_INVALID` with `params.reason` `CANCEL_PENDING`; nothing written | api |
| TC-ASO-067-04 | Not cancellable | Lots `APLICADO`, `ANULADO`; a lot with a request waiting | `POST` on each | `409` each | `ASO_LOT_STATUS_INVALID` with `params.status`, `params.action` `CANCEL_REQUEST` (and `CANCEL_PENDING` for the last); no round submitted | api |
| TC-ASO-067-05 | Body and version | A missing `If-Match`; a stale one; no `reason`; a 4-character reason; a 301-character one; a line break; an unknown field | `POST` each | `428`; `412`; `400`; `400`; `400`; `400`; `400` | `VERSION_REQUIRED`; `VERSION_CONFLICT`; `VALIDATION_FAILED` with `REQUIRED`, `TOO_SHORT`, `TOO_LONG`, `INVALID_FORMAT`, `UNKNOWN_FIELD` | api |
| TC-ASO-067-06 | Permission, gate and tenant | A user with `association_lot.read` only; a user with `association_lot.approve` only; a company without settings; another company's lot | `POST` as each | `403`; `403`; `409`; `404` | `AUTH_FORBIDDEN` with `params.permission` `association_lot.cancel`; `ASO_NOT_ENABLED`; `RESOURCE_NOT_FOUND` | api |
| TC-ASO-067-10 | The database moves a lot to its cancellation round | Lots in several shapes | A request that names a round of another subject, of another lot, not `OPEN`, or submitted by another person; a request with only some of its four columns; a request on an `APLICADO` lot; a cancellation decided by the requester | Each refused; the whole request accepted | The guard's and the checks' messages (`AssociationCollectionsDatabaseTest`) | db |
| TC-ASO-067-20 | Request on screen | A sent lot | "Anular lote" with a reason | Screen | The lot shows "Anulación pendiente" and its send, upload and apply actions are disabled with the reason (`aso.lots.spec.ts`) | e2e |

---
