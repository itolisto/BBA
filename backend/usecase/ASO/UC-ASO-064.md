### UC-ASO-064: Record the sending of the lot to HR

**Goal:** Record that the lot was sent to HR, with HR's reference, so its return can be accepted.

**Description:** `POST /api/v1/association/deduction-lots/{id}/send` with `If-Match` (the lot's `ETag`) and the body `{reference}` (1 to 80 characters: the reference under which HR received the file; a single line, no control character). The caller needs `association_lot.create`. The lot must be `EMITIDO` and have **no cancellation request waiting** (`ASO_LOT_STATUS_INVALID`, `params.status`, `params.action` `SEND`, and `params.reason` `CANCEL_PENDING` for the second). It moves to `ENVIADO` with `sent_reference`, `sent_by` and `sent_at` (the three together, BR-ASO-024); the lot's rows and file stay as they were. The audit event is `association_lot.send` (INFO) with a log row. The answer is `200` with `LotResponse` and the new `ETag`.

| Field | Value |
|---|---|
| Primary Actor | Association operator (`association_lot.create`) |
| Trigger | "Registrar envío" on an issued lot |

**Preconditions:** Permission `association_lot.create`; the lot is `EMITIDO` with no cancellation waiting.

**Postconditions (Success):** The lot `ENVIADO` with `sent_reference`, `sent_by`, `sent_at`, version one higher; `association_lot.send` in the audit and the log.

**Rules:** BR-ASO-024, BR-AUD-005

**Revision UX-6 (designed 2026-12-21; the user's decision UX-6; BR-AUD-005; backend built 2026-12-21, web adoption pending; provisional on the shape, Claude's recommendation, user pre-authorised 2026-12-21):** the lot it answers gives its events' people as `actor` `{ id, name }` (UC-ASO-075, revision UX-6).

**Prototype:** V338's association layer (`ASOC338` L41620-41700, the month's lot and its file; the list `docs/decisions/lists/v338/T-ASOC.md`, "S5: Collections (HR lots, payments, exceptions)"): ported with the deliberate changes of the list's notes (the lot's rows are frozen, the file is the company's file store).

**Counts:** none (an action on one lot).

**Implementation Status:** Backend built (S5 stage B, 2026-12-20): controller, service, api tests `TC-ASO-064-*` (the db and e2e rows are `AssociationCollectionsDatabaseTest` and the web stage). Web screen built (T-ASOC S5, 2026-12-20); its e2e cases are written and not yet run (web pending until the gate). UX-6 (BR-AUD-005, built 2026-12-21; web adoption pending): the lot it answers names its events' people as UC-ASO-075.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `POST /api/v1/association/deduction-lots/{id}/send` with `If-Match` and `{reference}` |
| 2 | System | System runs the checks of "Every authenticated request" and validates the body |
| 3 | System | Locks the lot `FOR NO KEY UPDATE`, checks the version, the status and that no cancellation waits |
| 4 | System | Updates the lot to `ENVIADO` with the reference, the caller and the time |
| 5 | System | Writes the log row and the audit event and answers `200` with the lot and its new `ETag` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `association_lot.create` |

**E2: Not an association** (at Step 2) `ASO_NOT_ENABLED` (BR-ASO-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` (the administrator is refused alike) |

**E3: Not found, invalid body or version** (at Step 2) `RESOURCE_NOT_FOUND, VALIDATION_FAILED, VERSION_REQUIRED, VERSION_CONFLICT` (BR-ASO-024)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404` (no such lot, another company's); `400` with `fieldErrors` (`reference` missing (`REQUIRED`), empty or over 80 (`TOO_SHORT`, `TOO_LONG`), with a line break or control character (`INVALID_FORMAT`), an unknown field (`UNKNOWN_FIELD`)); no `If-Match`: `428`; a stale version: `412` |

**E4: The lot cannot be sent** (at Step 3) `ASO_LOT_STATUS_INVALID` (BR-ASO-024, BR-ASO-027)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.status`, `params.action` `SEND` and, when a cancellation request waits, `params.reason` `CANCEL_PENDING`: the lot is not `EMITIDO` (already `ENVIADO`, `APLICADO` or `ANULADO`); nothing is written |

#### Alternative Flows

**A1: A second call** (after Step 5) (BR-ASO-024)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A repeated request finds the lot `ENVIADO` and answers `409`; the first sending's reference is never overwritten |


#### API Endpoint

`POST /api/v1/association/deduction-lots/{id}/send`: synchronous. `If-Match` required (the lot's version); no `Idempotency-Key` (a second call finds the lot `ENVIADO`). Body `{ "reference": "text" }`. Answers `200` with `LotResponse` and the new `ETag`. Writes the audit event `association_lot.send` (INFO).

**Sample Request**

```json
{ "reference": "RRHH-2026-117" }
```

**Sample Response** `200`

```json
{ "id": "0193d0a0-6b00-7a10-8c01-000000000601", "number": "RH-2026-000001", "month": "2026-12", "status": "ENVIADO", "rowCount": 1,
  "expectedTotal": 450000, "sentReference": "RRHH-2026-117", "sentAt": "2026-12-21T14:00:00Z", "cancelPending": false, "appliedAt": null,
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
| TC-ASO-064-01 | The sending | A lot `EMITIDO` | `POST` with `If-Match` and a reference | `200` | `ENVIADO` with the reference, sender and time; version one higher; the rows and the file unchanged; audit `association_lot.send` and one log row | api |
| TC-ASO-064-02 | Not in the right state | Lots `ENVIADO`, `APLICADO`, `ANULADO`; an `EMITIDO` lot with a cancellation request waiting | `POST` on each | `409` each | `ASO_LOT_STATUS_INVALID` with `params.status` and `params.action` `SEND`; `params.reason` `CANCEL_PENDING` for the last; nothing written | api |
| TC-ASO-064-03 | Body and version | A missing `If-Match`; a stale one; no `reference`; an 81-character one; a reference with a line break; an unknown field | `POST` each | `428`; `412`; `400`; `400`; `400`; `400` | `VERSION_REQUIRED`; `VERSION_CONFLICT`; `VALIDATION_FAILED` with `REQUIRED`, `TOO_LONG`, `INVALID_FORMAT`, `UNKNOWN_FIELD` | api |
| TC-ASO-064-04 | Permission, gate and tenant | A user with `association_lot.read` only; a company without settings; another company's lot | `POST` as each | `403`; `409`; `404` | `AUTH_FORBIDDEN` with `params.permission` `association_lot.create`; `ASO_NOT_ENABLED`; `RESOURCE_NOT_FOUND` | api |
| TC-ASO-064-20 | Send on screen | An issued lot | "Registrar envío" with a reference | Screen | The lot is `Enviado` with the reference; the return's upload is enabled (`aso.lots.spec.ts`) | e2e |

---
