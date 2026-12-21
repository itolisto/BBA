### UC-ASO-072: Decide an exception: authorise or reject it, by the credit's route

**Goal:** Authorise or reject another person's request to collect less than an instalment.

**Description:** `POST /api/v1/association/exceptions/{id}/decide` with `If-Match` (the exception's `ETag`) and the body `{decision, reference}`: `decision` `AUTORIZAR` or `RECHAZAR`, `reference` (1 to 120 characters, a single line: the minute or note that decides it). **The route is the loan's, computed at the decision** (BR-ASO-016, BR-ASO-028): a loan whose amount is up to the Gerencia's limit, inclusive, is decided by a holder of `association_exception.approve`; above the limit, or whenever the limit is 0, by a holder of `association_exception.approve_unlimited` (who may decide any amount, provisionally). A caller without the route's permission is refused `AUTH_FORBIDDEN` with `params.permission` of the route. **The decider is not the requester, the administrator included** (`ASO_EXCEPTION_DECIDER_NOT_INDEPENDENT`, 422, `params.action` `DECIDE`; BR-APR-002, BR-APR-007); the database refuses it again. The exception must be `PENDIENTE` (`ASO_EXCEPTION_STATUS_INVALID`, 409, `params.status`, `params.action` `DECIDE`), its loan `VIGENTE` still at that instalment and in no open lot (`ASO_LOAN_IN_OPEN_LOT`). **Lock order:** the exception's loan id read unlocked, the loan `FOR NO KEY UPDATE`, the exception `FOR NO KEY UPDATE`, the exception's update. The exception becomes `AUTORIZADA` or `RECHAZADA` with the decider, the time, the permission used (`decided_with`) and the reference; nothing in the loan changes. An authorised exception lowers what the month's lot asks of the loan (BR-ASO-024) and is spent when its instalment is taken. The audit event is `association_exception.decide` (INFO: the numbers, the decision, the permission used) with a log row, flagged for an authorisation. The answer is `200` with `ExceptionResponse` and the new `ETag`.

| Field | Value |
|---|---|
| Primary Actor | Approver of exceptions (`association_exception.approve` up to the limit, `association_exception.approve_unlimited` above it), another person than the requester |
| Trigger | "Autorizar" or "Rechazar" on a pending exception |

**Preconditions:** The caller holds the route's permission; the exception is `PENDIENTE`; its loan is `VIGENTE` at that instalment and in no open lot; the caller did not request it.

**Postconditions (Success):** The exception `AUTORIZADA` or `RECHAZADA` with `decided_by`, `decided_at`, `decided_with` and the reference, version one higher; `association_exception.decide` in the audit and the log.

**Rules:** BR-ASO-028, BR-ASO-016, BR-APR-002, BR-APR-007

**Prototype:** V338's association layer (`ASOC338` L42291-42341, the exception to an instalment and its decision by role; the list `docs/decisions/lists/v338/T-ASOC.md`, "S5: Collections (HR lots, payments, exceptions)"): ported with the deliberate changes of the list's notes (a second person decides, the route is the credit's).

**Counts:** none.

**Implementation Status:** Backend built (S5 stage A, 2026-12-20): controller, service, api tests `TC-ASO-072-*` (the db and e2e rows are `AssociationCollectionsDatabaseTest` and the web stage). Web screen built (T-ASOC S5, 2026-12-20); its e2e cases are written and not yet run (web pending until the gate).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `POST /api/v1/association/exceptions/{id}/decide` with `If-Match` and the body |
| 2 | System | System runs the checks of "Every authenticated request" and validates the body; reads the exception's loan unlocked |
| 3 | System | Locks the loan `FOR NO KEY UPDATE`, then the exception; checks the version, `PENDIENTE`, the loan's state and the lot |
| 4 | System | Computes the route from the loan's amount and the limit now in force and checks the caller's permission |
| 5 | System | Checks that the caller did not request it |
| 6 | System | Updates the exception; the database's guard re-proves the route and the two people |
| 7 | System | Writes the log row and the audit event and answers `200` with the exception and its new `ETag` |

#### Error Flows

**E1: No permission for the route** (at Step 4) `AUTH_FORBIDDEN` (BR-APR-005, BR-ASO-016, BR-ASO-028)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `association_exception.approve` for a caller holding neither permission (refused before anything is read, as the credit's decisions are) or `association_exception.approve_unlimited` for a caller holding only the first when the loan is above the limit |

**E2: Not an association** (at Step 2) `ASO_NOT_ENABLED` (BR-ASO-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` (the administrator is refused alike) |

**E3: Not found, invalid body or version** (at Step 2) `RESOURCE_NOT_FOUND, VALIDATION_FAILED, VERSION_REQUIRED, VERSION_CONFLICT` (BR-ASO-028)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404` (no such exception, another company's); `400` with `fieldErrors` (`decision` missing or not one of the two (`INVALID_VALUE`), `reference` missing, empty, over 120 or with a control character, an unknown field); no `If-Match`: `428`; a stale version: `412` |

**E4: The requester decides** (at Step 5) `ASO_EXCEPTION_DECIDER_NOT_INDEPENDENT` (BR-APR-002, BR-APR-007, BR-ASO-028)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.action` `DECIDE`: whoever requested the exception, an administrator holding the route's permission included, cannot decide it; nothing is written |

**E5: The exception is not pending** (at Step 3) `ASO_EXCEPTION_STATUS_INVALID` (BR-ASO-028)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.status` and `params.action` `DECIDE`; nothing is written |

**E6: The loan changed or is held** (at Step 3) `ASO_LOAN_STATUS_INVALID, ASO_LOAN_IN_OPEN_LOT` (BR-ASO-028, BR-ASO-022)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409 ASO_LOAN_STATUS_INVALID` with `params.action` `EXCEPTION_DECIDE` when the loan is no longer `VIGENTE` at the exception's instalment; `409 ASO_LOAN_IN_OPEN_LOT` with the lot's number; nothing is written |

#### Alternative Flows

**A1: A decision above the limit** (at Step 4) (BR-ASO-016)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A loan above the Gerencia's limit, or any loan while the limit is 0, is decided only with `association_exception.approve_unlimited`; a lowered limit moves the route of a pending exception (the exception's `route` shows it) |

**A2: A rejection** (at Step 6) (BR-ASO-028)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The exception is `RECHAZADA` and closed; a new request for the instalment is possible |


#### API Endpoint

`POST /api/v1/association/exceptions/{id}/decide`: synchronous. `If-Match` required; no `Idempotency-Key` (a second call finds the exception decided). Body `{decision, reference}`. Answers `200` with `ExceptionResponse` and the new `ETag`. Writes the audit event `association_exception.decide` (INFO).

**Sample Request**

```json
{ "decision": "AUTORIZAR", "reference": "ACTA-GER-2026-044" }
```

**Sample Response** `200`

```json
{ "id": "0193d0a0-6e00-7a10-8c01-000000000901", "number": "EX-2026-000001", "loanId": "0193d0a0-5a00-7a10-8c01-000000000501", "loanNumber": "PR-2026-000012",
  "memberName": "Asociado de prueba 001", "instalment": 5, "dueOn": "2027-01-30", "planned": 450000, "amount": 100000, "reason": "EMERGENCIA_FAMILIAR",
  "reference": "SOL-2026-0031", "status": "AUTORIZADA", "route": "GERENCIA", "decidedBy": null, "decidedAt": null, "decidedWith": null, "decisionReference": null,
  "revokedBy": null, "revokedAt": null, "revokeReason": null, "createdAt": "2026-12-20T15:00:00Z", "createdBy": "0193d0a0-0000-7000-8000-0000000000a1", "version": 1 }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `ASO_NOT_ENABLED` (409), `RESOURCE_NOT_FOUND` (404), `VALIDATION_FAILED` (400), `VERSION_REQUIRED` (428), `VERSION_CONFLICT` (412), `ASO_EXCEPTION_STATUS_INVALID` (409), `ASO_EXCEPTION_DECIDER_NOT_INDEPENDENT` (422), `ASO_LOAN_STATUS_INVALID` (409), `ASO_LOAN_IN_OPEN_LOT` (409).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ASO-072-01 | Authorise by route | An exception on a loan of Q50,000.00 with the limit Q100,000.00, one on a loan of Q150,000.00; G holds `association_exception.approve`, J holds `.approve_unlimited` | G decides the first; G decides the second; J decides the second | `200`; `403`; `200` | `AUTORIZADA` with the decider, time, `decidedWith` `APPROVE` and the reference; `AUTH_FORBIDDEN` with `params.permission` `association_exception.approve_unlimited`; `decidedWith` `APPROVE_UNLIMITED`; the loan unchanged; audit `association_exception.decide` and a flagged log row | api |
| TC-ASO-072-02 | A limit of zero sends everything to the Junta | The limit set to 0 (UC-ASO-014); the first exception | G decides | `403` | `AUTH_FORBIDDEN` with `params.permission` `association_exception.approve_unlimited` | api |
| TC-ASO-072-03 | Reject | A pending exception | G decides `RECHAZAR` | `200` | `RECHAZADA` with the reference; a new request for the instalment is accepted afterwards (UC-ASO-071) | api |
| TC-ASO-072-04 | The requester is barred, the administrator included | An `ADMIN` A who requested an exception and holds the route's permission; another approver G | A decides; G decides | `422`; `200` | `ASO_EXCEPTION_DECIDER_NOT_INDEPENDENT` with `params.action` `DECIDE`; unchanged by the refusal; the database refuses the same write by A (TC-ASO-072-10) | api |
| TC-ASO-072-05 | Not pending, loan held | An exception already decided; an exception whose loan is now in an open lot | Decide each | `409` each | `ASO_EXCEPTION_STATUS_INVALID` with `params.status`; `ASO_LOAN_IN_OPEN_LOT`; nothing written | api |
| TC-ASO-072-06 | Body and version | A missing `If-Match`; a stale one; a bad decision; no reference; an unknown field | `POST` each | `428`; `412`; `400`; `400`; `400` | `VERSION_REQUIRED`; `VERSION_CONFLICT`; `VALIDATION_FAILED` with `INVALID_VALUE`, `REQUIRED`, `UNKNOWN_FIELD` | api |
| TC-ASO-072-07 | Permission, gate and tenant | A user with `association_exception.create` only; a company without settings; another company's exception | `POST` as each | `403`; `409`; `404` | `AUTH_FORBIDDEN` with `params.permission` the route's code; `ASO_NOT_ENABLED`; `RESOURCE_NOT_FOUND` | api |
| TC-ASO-072-10 | The database lets another person than the requester decide, by the credit's route | Exceptions in several shapes | A decision by the requester; by a person other than the one who updates; `APPROVE` for a loan above the limit or with the limit at 0; `APPROVE_UNLIMITED`; a decided exception changed again; a decision that writes revocation columns | Each refused except the correct ones | The guard's messages (`AssociationCollectionsDatabaseTest`) | db |
| TC-ASO-072-20 | Decide on screen | A pending exception requested by another user | The approver opens the exceptions panel and authorises | Screen | The exception is `Autorizada`; the requester sees the action disabled with the reason (`aso.payments.spec.ts`) | e2e |

---
