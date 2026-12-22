### UC-ASO-076: Reject a lot's cancellation (another person)

**Goal:** Leave a lot as it was when another person's request to cancel it is not accepted.

**Description:** `POST /api/v1/association/deduction-lots/{id}/cancel/reject` with `If-Match` (the lot's `ETag`) and the body `{reason}` (1 to 300 characters, a single line). The caller needs `association_lot.approve`. The lot must have a request waiting (`ASO_LOT_STATUS_INVALID`, `params.action` `CANCEL_DECIDE`, `params.reason` `NO_REQUEST`). **The rejecter is not the requester, the administrator included** (`APR_SEGREGATION_OF_DUTIES`, `params.step` `REJECT`, `params.role` `SUBMITTER`). **Lock order** as UC-ASO-068. The rejection takes the round's `REJECT` step (`Approvals.reject`, the round `REJECTED` with the reason) and **leaves the lot as it was**: its four request columns are cleared (the round and the audit keep the record), its status is unchanged, and its sending, return and application are possible again; a new request opens a new round. The database accepts the clearing only against the lot's own `REJECTED` round. The audit event is `association_lot.cancel_reject` (WARN) with a flagged log row. The answer is `200` with `LotResponse` and the new `ETag`.

| Field | Value |
|---|---|
| Primary Actor | Approver of lots (`association_lot.approve`), another person than the requester |
| Trigger | "Rechazar anulación" on a lot with a request waiting |

**Preconditions:** Permission `association_lot.approve`; the lot waits for a decision; the caller did not request it.

**Postconditions (Success):** The lot as it was (status, rows, sending, returns), its request cleared, version one higher; the round `REJECTED` with the reason; `association_lot.cancel_reject` in the audit and the log.

**Rules:** BR-ASO-027, BR-APR-002, BR-AUD-005

**Revision UX-6 (designed 2026-12-21; the user's decision UX-6; BR-AUD-005; backend built 2026-12-21, web adoption pending; provisional on the shape, Claude's recommendation, user pre-authorised 2026-12-21):** the lot it answers gives its events' and its cancellation steps' people as `actor` `{ id, name }` (UC-ASO-075, revision UX-6).

**Prototype:** V338's association layer (`ASOC338` L41937, the cancellation of a lot; the list `docs/decisions/lists/v338/T-ASOC.md`, "S5: Collections (HR lots, payments, exceptions)"): ported with a deliberate change: V338 lets one person cancel, here a second person approves (BR-ASO-027).

**Counts:** none.

**Implementation Status:** Backend built (S5 stage B, 2026-12-20): controller, service, api tests `TC-ASO-076-*` (the db and e2e rows are `AssociationCollectionsDatabaseTest` and the web stage). The requester's bar is in the service and in the database. Web screen built (T-ASOC S5, 2026-12-20); its e2e cases are written and not yet run (web pending until the gate). UX-6 (BR-AUD-005, built 2026-12-21; web adoption pending): the lot it answers names its events' and its cancellation steps' people as UC-ASO-075.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `POST /api/v1/association/deduction-lots/{id}/cancel/reject` with `If-Match` and `{reason}` |
| 2 | System | System runs the checks of "Every authenticated request" and validates the body |
| 3 | System | Locks the lot `FOR NO KEY UPDATE`; checks the version, that a request waits and that the caller did not make it |
| 4 | System | Takes the round's `REJECT` step (`Approvals.reject`) |
| 5 | System | Clears the request on the lot; the database's guard re-proves the round is `REJECTED` |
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

**E3: Not found, invalid body or version** (at Step 2) `RESOURCE_NOT_FOUND, VALIDATION_FAILED, VERSION_REQUIRED, VERSION_CONFLICT` (BR-ASO-027)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404` (no such lot, another company's); `400` with `fieldErrors` (`reason` missing (`REQUIRED`), over 300 (`TOO_LONG`), a control character (`INVALID_FORMAT`), an unknown field); no `If-Match`: `428`; a stale version: `412` |

**E4: No request waits** (at Step 3) `ASO_LOT_STATUS_INVALID` (BR-ASO-027)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.status`, `params.action` `CANCEL_DECIDE` and `params.reason` `NO_REQUEST`; nothing is written |

**E5: The requester decides** (at Step 3) `APR_SEGREGATION_OF_DUTIES` (BR-APR-002, BR-ASO-027)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.step` `REJECT` and `params.role` `SUBMITTER`; nothing is written |

#### Alternative Flows

**A1: A new request** (after Step 6) (BR-ASO-027)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | UC-ASO-067 may be called again on the lot: a new round, the previous one kept as the record |


#### API Endpoint

`POST /api/v1/association/deduction-lots/{id}/cancel/reject`: synchronous. `If-Match` required; no `Idempotency-Key` (a second call finds no request waiting). Body `{ "reason": "text" }`. Answers `200` with `LotResponse` and the new `ETag`. Writes the audit event `association_lot.cancel_reject` (WARN).

**Sample Request**

```json
{ "reason": "El archivo ya está en trámite con RR. HH." }
```

**Sample Response** `200`

```json
{ "id": "0193d0a0-6b00-7a10-8c01-000000000601", "number": "RH-2026-000001", "month": "2026-12", "status": "EMITIDO", "rowCount": 1,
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
| TC-ASO-076-01 | The rejection leaves the lot as it was | A lot `ENVIADO` with O's request; a decider G who is not O | `POST` as G with `If-Match` and a reason | `200` | The lot `ENVIADO`, its rows, sending and returns unchanged, `cancelPending` false; the round `REJECTED` with the reason; version one higher; audit WARN and a flagged log row; the lot can be returned and applied again, and a new request is possible | api |
| TC-ASO-076-02 | The requester is barred, the administrator included | A lot with a request by an `ADMIN` A who also holds `association_lot.approve` | `POST` as A; as G | `422`; `200` | `APR_SEGREGATION_OF_DUTIES` with `params.step` `REJECT` and `params.role` `SUBMITTER`; the lot unchanged by the refusal; the database refuses the same write by A (TC-ASO-076-10) | api |
| TC-ASO-076-03 | No request waiting | A lot with no request | `POST` | `409` | `ASO_LOT_STATUS_INVALID` with `params.action` `CANCEL_DECIDE` and `params.reason` `NO_REQUEST` | api |
| TC-ASO-076-04 | Body and version | A missing `If-Match`; a stale one; no `reason`; a 301-character reason; an unknown field | `POST` each | `428`; `412`; `400`; `400`; `400` | `VERSION_REQUIRED`; `VERSION_CONFLICT`; `VALIDATION_FAILED` with `REQUIRED`, `TOO_LONG`, `UNKNOWN_FIELD` | api |
| TC-ASO-076-05 | Permission, gate and tenant | A user with `association_lot.cancel` only; a company without settings; another company's lot | `POST` as each | `403`; `409`; `404` | `AUTH_FORBIDDEN` with `params.permission` `association_lot.approve`; `ASO_NOT_ENABLED`; `RESOURCE_NOT_FOUND` | api |
| TC-ASO-076-10 | The database leaves a lot as it was after a rejection | A lot with a request and a round `REJECTED`; a round still `OPEN` | Clear the request against each; clear it by the requester | The first accepted; the others refused | The guard's message; the cleared lot equals the lot before the request in every other column (`AssociationCollectionsDatabaseTest`) | db |
| TC-ASO-076-20 | Reject on screen | A lot with a request by another user | The approver rejects with a reason | Screen | The lot is back to its state with its actions enabled (`aso.lots.spec.ts`) | e2e |

---
