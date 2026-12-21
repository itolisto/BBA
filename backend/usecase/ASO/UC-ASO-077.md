### UC-ASO-077: Revoke an authorised exception (another person than its requester)

**Goal:** Take back an authorised exception before its instalment is collected.

**Description:** `POST /api/v1/association/exceptions/{id}/revoke` with `If-Match` (the exception's `ETag`) and the body `{reason}` (1 to 300 characters, a single line). The caller needs the loan's route permission, as UC-ASO-072 (`association_exception.approve` up to the limit, `association_exception.approve_unlimited` above it; `AUTH_FORBIDDEN` with `params.permission` of the route). **The revoker is not the requester, the administrator included** (`ASO_EXCEPTION_DECIDER_NOT_INDEPENDENT`, `params.action` `REVOKE`). The exception must be `AUTORIZADA` (`ASO_EXCEPTION_STATUS_INVALID`, `params.action` `REVOKE`: a pending, rejected, revoked or spent one is not revoked; spent means its instalment was taken), its loan `VIGENTE` and in no open lot (`ASO_LOAN_IN_OPEN_LOT`: a lot that froze the amount is cancelled first). **Lock order** as UC-ASO-072. The exception becomes `REVOCADA` with `revoked_by`, `revoked_at` and the reason; the decision is kept as it was. The loan takes manual payments again (UC-ASO-069) and the month's lot asks the planned amount. The audit event is `association_exception.revoke` (WARN) with a flagged log row. The answer is `200` with `ExceptionResponse` and the new `ETag`.

| Field | Value |
|---|---|
| Primary Actor | Approver of exceptions (the loan's route), another person than the requester |
| Trigger | "Revocar" on an authorised exception |

**Preconditions:** The caller holds the route's permission; the exception is `AUTORIZADA`, its instalment still the loan's next, the loan in no open lot; the caller did not request it.

**Postconditions (Success):** The exception `REVOCADA` with `revoked_by`, `revoked_at`, `revoke_reason`, its decision kept, version one higher; `association_exception.revoke` in the audit and the log.

**Rules:** BR-ASO-028, BR-ASO-016, BR-APR-002, BR-APR-007

**Prototype:** V338's association layer (`ASOC338` L42291-42341, the exception to an instalment and its decision by role; the list `docs/decisions/lists/v338/T-ASOC.md`, "S5: Collections (HR lots, payments, exceptions)"): ported with the deliberate changes of the list's notes (a second person decides, the route is the credit's).

**Counts:** none.

**Implementation Status:** Backend built (S5 stage B, 2026-12-20): controller, service, api tests `TC-ASO-077-*` (the db and e2e rows are `AssociationCollectionsDatabaseTest` and the web stage). `ASO_EXCEPTION_STATUS_INVALID` carries `action` `REVOKE`; a caller with neither permission is refused `association_exception.approve` before anything is read. Web screen built (T-ASOC S5, 2026-12-20); its e2e cases are written and not yet run (web pending until the gate).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `POST /api/v1/association/exceptions/{id}/revoke` with `If-Match` and `{reason}` |
| 2 | System | System runs the checks of "Every authenticated request" and validates the body; reads the exception's loan unlocked |
| 3 | System | Locks the loan `FOR NO KEY UPDATE`, then the exception; checks the version, `AUTORIZADA`, the instalment still next and the lot |
| 4 | System | Computes the route and checks the caller's permission and that the caller did not request it |
| 5 | System | Updates the exception to `REVOCADA`; the database's guard re-proves the two people and that the decision is kept |
| 6 | System | Writes the log row and the audit event and answers `200` with the exception and its new `ETag` |

#### Error Flows

**E1: No permission for the route** (at Step 4) `AUTH_FORBIDDEN` (BR-APR-005, BR-ASO-016, BR-ASO-028)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `association_exception.approve` or `association_exception.approve_unlimited`, the loan's route |

**E2: Not an association** (at Step 2) `ASO_NOT_ENABLED` (BR-ASO-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` (the administrator is refused alike) |

**E3: Not found, invalid body or version** (at Step 2) `RESOURCE_NOT_FOUND, VALIDATION_FAILED, VERSION_REQUIRED, VERSION_CONFLICT` (BR-ASO-028)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404` (no such exception, another company's); `400` with `fieldErrors` (`reason` missing, empty, over 300 or with a control character, an unknown field); no `If-Match`: `428`; a stale version: `412` |

**E4: The requester revokes** (at Step 5) `ASO_EXCEPTION_DECIDER_NOT_INDEPENDENT` (BR-APR-002, BR-APR-007, BR-ASO-028)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.action` `REVOKE`; nothing is written |

**E5: The exception cannot be revoked** (at Step 3) `ASO_EXCEPTION_STATUS_INVALID` (BR-ASO-028)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.status` and `params.action` `REVOKE`: not `AUTORIZADA`, or its instalment was taken; nothing is written |

**E6: The loan is held** (at Step 3) `ASO_LOAN_IN_OPEN_LOT` (BR-ASO-028, BR-ASO-022)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with the lot's number; nothing is written |

#### Alternative Flows

**A1: A new request after a revocation** (after Step 6) (BR-ASO-028)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The instalment has no open exception: a new request is possible |


#### API Endpoint

`POST /api/v1/association/exceptions/{id}/revoke`: synchronous. `If-Match` required; no `Idempotency-Key` (a second call finds the exception `REVOCADA`). Body `{ "reason": "text" }`. Answers `200` with `ExceptionResponse` and the new `ETag`. Writes the audit event `association_exception.revoke` (WARN).

**Sample Request**

```json
{ "reason": "El asociado regularizó su pago" }
```

**Sample Response** `200`

```json
{ "id": "0193d0a0-6e00-7a10-8c01-000000000901", "number": "EX-2026-000001", "loanId": "0193d0a0-5a00-7a10-8c01-000000000501", "loanNumber": "PR-2026-000012",
  "memberName": "Asociado de prueba 001", "instalment": 5, "dueOn": "2027-01-30", "planned": 450000, "amount": 100000, "reason": "EMERGENCIA_FAMILIAR",
  "reference": "SOL-2026-0031", "status": "REVOCADA", "route": "GERENCIA", "decidedBy": null, "decidedAt": null, "decidedWith": null, "decisionReference": null,
  "revokedBy": null, "revokedAt": null, "revokeReason": null, "createdAt": "2026-12-20T15:00:00Z", "createdBy": "0193d0a0-0000-7000-8000-0000000000a1", "version": 1 }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `ASO_NOT_ENABLED` (409), `RESOURCE_NOT_FOUND` (404), `VALIDATION_FAILED` (400), `VERSION_REQUIRED` (428), `VERSION_CONFLICT` (412), `ASO_EXCEPTION_STATUS_INVALID` (409), `ASO_EXCEPTION_DECIDER_NOT_INDEPENDENT` (422), `ASO_LOAN_IN_OPEN_LOT` (409).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ASO-077-01 | A revocation | An `AUTORIZADA` exception requested by O; an approver G who is not O | `POST` as G with `If-Match` and a reason | `200` | `REVOCADA` with the revoker, time and reason; the decision columns unchanged; the loan takes manual payments again; the next preview asks the planned amount; audit WARN and a flagged log row | api |
| TC-ASO-077-02 | The requester is barred, the administrator included | An `ADMIN` A who requested an exception, authorised by G, and holds the route's permission | `POST` as A; as G | `422`; `200` | `ASO_EXCEPTION_DECIDER_NOT_INDEPENDENT` with `params.action` `REVOKE`; unchanged by the refusal; the database refuses the same write by A (TC-ASO-077-10) | api |
| TC-ASO-077-03 | Not revocable | A `PENDIENTE`, a `RECHAZADA`, a `REVOCADA` exception; one whose instalment was taken; one whose loan is in an open lot | `POST` on each | `409` each | `ASO_EXCEPTION_STATUS_INVALID` with `params.status` and `params.action` `REVOKE`; `ASO_LOAN_IN_OPEN_LOT` | api |
| TC-ASO-077-04 | Body, version, permission and tenant | A missing `If-Match`; a stale one; no `reason`; a user without the route's permission; another company's exception | `POST` each | `428`; `412`; `400`; `403`; `404` | `VERSION_REQUIRED`; `VERSION_CONFLICT`; `VALIDATION_FAILED` `REQUIRED`; `AUTH_FORBIDDEN` with `params.permission` the route's code; `RESOURCE_NOT_FOUND` | api |
| TC-ASO-077-10 | The database lets another person than the requester revoke an authorised exception | An authorised exception | A revocation by the requester; by a person other than the one who updates; of a pending exception; one that rewrites the decision; one that leaves out the reason | Each refused; the correct revocation accepted | The guard's and the checks' messages (`AssociationCollectionsDatabaseTest`) | db |
| TC-ASO-077-20 | Revoke on screen | An authorised exception | "Revocar" with a reason, as another approver | Screen | The exception is `Revocada` and the loan's payment form is enabled again (`aso.payments.spec.ts`) | e2e |

---
