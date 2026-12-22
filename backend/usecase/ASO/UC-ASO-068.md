### UC-ASO-068: Approve a lot's cancellation (another person)

**Goal:** Cancel a lot that someone else asked to cancel, freeing its month and its loans.

**Description:** `POST /api/v1/association/deduction-lots/{id}/cancel/approve` with `If-Match` (the lot's `ETag`) and an empty body. The caller needs `association_lot.approve` (held in the demo association by `ASO_GERENCIA` and `ADMIN`; provisional). The lot must be `EMITIDO` or `ENVIADO` with a request waiting (`ASO_LOT_STATUS_INVALID`, `params.action` `CANCEL_DECIDE`, `params.reason` `NO_REQUEST`). **The approver is not the requester, the administrator included** (BR-ASO-027, BR-APR-002, BR-APR-007): the engine bars the round's submitter (`APR_SEGREGATION_OF_DUTIES`, `params.step` `APPROVE`, `params.role` `SUBMITTER`), the service checks it before the call, and the database refuses it again (`association_lot_cancel_author_ck`, and the guard). **Lock order:** the lot `FOR NO KEY UPDATE`, the engine's round and step, the lot's update. The approval takes the round's `APPROVE` step (`Approvals.approve`, the round `APPROVED`) and moves the lot to `ANULADO` with `cancelled_by` and `cancelled_at`; the request's columns stay as the record. The month's other loans and the lot's loans are free (UC-ASO-061 may issue the month again, taking the next number). A cancelled lot never changes again and keeps its file and rows. The audit event is `association_lot.cancel_approve` (WARN) with a flagged log row. The answer is `200` with `LotResponse` and the new `ETag`.

| Field | Value |
|---|---|
| Primary Actor | Approver of lots (`association_lot.approve`), another person than the requester |
| Trigger | "Aprobar anulación" on a lot with a request waiting |

**Preconditions:** Permission `association_lot.approve`; the lot waits for a decision; the caller did not request it.

**Postconditions (Success):** The lot `ANULADO` with `cancelled_by` and `cancelled_at`, version one higher; the round `APPROVED`; `association_lot.cancel_approve` in the audit and the log.

**Rules:** BR-ASO-027, BR-APR-002, BR-APR-007, BR-AUD-005

**Revision UX-6 (designed 2026-12-21; the user's decision UX-6; BR-AUD-005; backend built 2026-12-21, web adoption pending; provisional on the shape, Claude's recommendation, user pre-authorised 2026-12-21):** the lot it answers gives its events' and its cancellation steps' people as `actor` `{ id, name }` (UC-ASO-075, revision UX-6).

**Prototype:** V338's association layer (`ASOC338` L41937, the cancellation of a lot; the list `docs/decisions/lists/v338/T-ASOC.md`, "S5: Collections (HR lots, payments, exceptions)"): ported with a deliberate change: V338 lets one person cancel, here a second person approves (BR-ASO-027).

**Counts:** none.

**Implementation Status:** Backend built (S5 stage B, 2026-12-20): controller, service, api tests `TC-ASO-068-*` (the db and e2e rows are `AssociationCollectionsDatabaseTest` and the web stage). The requester's bar is in the service and in the database. Web screen built (T-ASOC S5, 2026-12-20); its e2e cases are written and not yet run (web pending until the gate). UX-6 (BR-AUD-005, built 2026-12-21; web adoption pending): the lot it answers names its events' and its cancellation steps' people as UC-ASO-075.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `POST /api/v1/association/deduction-lots/{id}/cancel/approve` with `If-Match` |
| 2 | System | System runs the checks of "Every authenticated request" |
| 3 | System | Locks the lot `FOR NO KEY UPDATE`; checks the version, that a request waits and that the caller did not make it |
| 4 | System | Takes the round's `APPROVE` step (`Approvals.approve`) |
| 5 | System | Updates the lot to `ANULADO`; the database's guard re-proves the round and the two people |
| 6 | System | Writes the log row and the audit event and answers `200` with the lot and its new `ETag` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `association_lot.approve` |

**E2: Not an association** (at Step 2) `ASO_NOT_ENABLED` (BR-ASO-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` (the administrator is refused alike) |

**E3: Not found, version or body** (at Step 2) `RESOURCE_NOT_FOUND, VALIDATION_FAILED, VERSION_REQUIRED, VERSION_CONFLICT` (BR-ASO-027)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404` (no such lot, another company's); `400` for a body with a field (`UNKNOWN_FIELD`); no `If-Match`: `428`; a stale version: `412` |

**E4: No request waits** (at Step 3) `ASO_LOT_STATUS_INVALID` (BR-ASO-027)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.status`, `params.action` `CANCEL_DECIDE` and `params.reason` `NO_REQUEST`: the lot has no request, or is `APLICADO` or `ANULADO`; nothing is written |

**E5: The requester decides** (at Step 3) `APR_SEGREGATION_OF_DUTIES` (BR-APR-002, BR-APR-007, BR-ASO-027)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.step` `APPROVE` and `params.role` `SUBMITTER`: whoever asked for the cancellation, an administrator holding both permissions included, cannot approve it; nothing is written |

#### Alternative Flows

**A1: Another request after a cancellation** (after Step 6) (BR-ASO-024)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A new lot of the month may be issued: it takes the next number; this lot's file stays downloadable |


#### API Endpoint

`POST /api/v1/association/deduction-lots/{id}/cancel/approve`: synchronous. `If-Match` required; no body; no `Idempotency-Key` (a second call finds the lot `ANULADO`). Answers `200` with `LotResponse` and the new `ETag`. Writes the audit event `association_lot.cancel_approve` (WARN).

**Sample Response** `200`

```json
{ "id": "0193d0a0-6b00-7a10-8c01-000000000601", "number": "RH-2026-000001", "month": "2026-12", "status": "ANULADO", "rowCount": 1,
  "expectedTotal": 450000, "sentReference": null, "sentAt": null, "cancelPending": false, "appliedAt": null,
  "rows": [ { "loanId": "0193d0a0-5a00-7a10-8c01-000000000501", "loanNumber": "PR-2026-000012", "memberCode": "E-0001", "memberName": "Asociado de prueba 001",
    "product": "ORDINARIO", "instalment": 4, "dueOn": "2026-12-30", "planned": 450000, "expected": 450000, "exceptionId": null,
    "opening": 1650000, "interest": 13750, "arrears": 0, "loanVersion": 7 } ],
  "returns": [], "cancel": null, "payments": [], "history": [ { "action": "association_lot.issue", "at": "2026-12-20T15:00:00Z", "actorId": "0193d0a0-0000-7000-8000-0000000000a1", "flagged": false, "detail": { "number": "RH-2026-000001", "rows": 1, "total": 450000 } } ],
  "createdAt": "2026-12-20T15:00:00Z", "createdBy": "0193d0a0-0000-7000-8000-0000000000a1", "version": 1 }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `ASO_NOT_ENABLED` (409), `RESOURCE_NOT_FOUND` (404), `VALIDATION_FAILED` (400), `VERSION_REQUIRED` (428), `VERSION_CONFLICT` (412), `ASO_LOT_STATUS_INVALID` (409), `APR_SEGREGATION_OF_DUTIES` (422).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ASO-068-01 | The approval | A lot `ENVIADO` with O's request; an approver G who is not O | `POST` as G with `If-Match` | `200` | `ANULADO` with `cancelledBy` G and the time; the round `APPROVED`; version one higher; audit WARN and a flagged log row; the lot's loans are in the next preview (UC-ASO-060) and the month can be issued again | api |
| TC-ASO-068-02 | The requester is barred, the administrator included | A lot with a request by an `ADMIN` A who also holds `association_lot.approve` | `POST` as A; as G | `422`; `200` | `APR_SEGREGATION_OF_DUTIES` with `params.step` `APPROVE` and `params.role` `SUBMITTER`; the lot unchanged by the refusal; the database refuses the same write by A (TC-ASO-067-10) | api |
| TC-ASO-068-03 | No request waiting | Lots `EMITIDO` with no request, `APLICADO`, `ANULADO` | `POST` on each | `409` each | `ASO_LOT_STATUS_INVALID` with `params.action` `CANCEL_DECIDE` and `params.reason` `NO_REQUEST`; nothing written | api |
| TC-ASO-068-04 | Version and body | A missing `If-Match`; a stale one; a body with a field | `POST` each | `428`; `412`; `400` | `VERSION_REQUIRED`; `VERSION_CONFLICT`; `VALIDATION_FAILED` `UNKNOWN_FIELD` | api |
| TC-ASO-068-05 | Permission, gate and tenant | A user with `association_lot.cancel` only; a company without settings; another company's lot | `POST` as each | `403`; `409`; `404` | `AUTH_FORBIDDEN` with `params.permission` `association_lot.approve`; `ASO_NOT_ENABLED`; `RESOURCE_NOT_FOUND` | api |
| TC-ASO-068-20 | Approve on screen | A lot with a request by another user | The approver opens "Por atender" and approves | Screen | The lot is `Anulado`; the requester sees the action disabled with the reason (`aso.lots.spec.ts`) | e2e |

---
