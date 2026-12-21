### UC-ASO-071: Request an exception for the loan's next instalment

**Goal:** Ask to collect less than the planned amount of a loan's next instalment, for another person to decide.

**Description:** `POST /api/v1/association/loans/{id}/exceptions` with `Idempotency-Key` (required) and the body `{amount, reason, reference}`: `amount` (cents, 0 to less than the planned instalment: 0 is a suspension), `reason` (`EMERGENCIA_FAMILIAR`, `SUSPENSION_O_ACCIDENTE`, `FALLECIMIENTO_FAMILIAR` or `OTRA`) and `reference` (1 to 90 characters, a single line: the member's written request). The caller needs `association_exception.create` (held in the demo association by `ASO_OPERACIONES` and `ADMIN`; provisional). The exception is **for the loan's next due instalment** (`taken + 1`, its due date and planned amount from the live plan, frozen on the exception) and needs a loan that is `VIGENTE` (`ASO_LOAN_STATUS_INVALID`, `params.action` `EXCEPTION_REQUEST`, and `params.reason` `NO_INSTALMENT` for a loan with none left), **outside an open lot** (`ASO_LOAN_IN_OPEN_LOT`), **with no exception open on that instalment** (`ASO_EXCEPTION_OPEN`: `PENDIENTE` or `AUTORIZADA`; the database holds one open per instalment) and a **reference unique in the company**, compared without case, accents or repeated spaces (`ASO_EXCEPTION_REFERENCE_DUPLICATE`, `params.number` the other's). **Lock order:** the loan `FOR NO KEY UPDATE`, then the counter of `EX-` (the number `EX-YYYY-NNNNNN` of the year of the request's date; its row is the lock), then the exception's insert. The exception starts `PENDIENTE`; it changes nothing in the loan. While it is open the loan takes payments from the lot only (UC-ASO-069), and no lot is issued for the month while it is `PENDIENTE` (UC-ASO-061). The audit event is `association_exception.request` (INFO: the exception's and the loan's numbers, the instalment, the amount, the reason code, never the reference's text) with a log row. The answer is `201` with `ExceptionResponse` (its `route` computed now from the loan's amount and the limit in force).

| Field | Value |
|---|---|
| Primary Actor | Association operator (`association_exception.create`) |
| Trigger | "Solicitar excepción" on a loan's next instalment |

**Preconditions:** Permission `association_exception.create`; the loan is `VIGENTE`, in no open lot, with no open exception on its next instalment.

**Postconditions (Success):** One `association_instalment_exception` `PENDIENTE` (`EX-YYYY-NNNNNN`) for the next instalment, its due date and planned amount frozen; `association_exception.request` in the audit and the log.

**Rules:** BR-ASO-028

**Prototype:** V338's association layer (`ASOC338` L42291-42341, the exception to an instalment and its decision by role; the list `docs/decisions/lists/v338/T-ASOC.md`, "S5: Collections (HR lots, payments, exceptions)"): ported with the deliberate changes of the list's notes (a second person decides, the route is the credit's).

**Counts:** none.

**Implementation Status:** Backend built (S5 stage A, 2026-12-20): controller, service, api tests `TC-ASO-071-*` (the db and e2e rows are `AssociationCollectionsDatabaseTest` and the web stage). Web screen built (T-ASOC S5, 2026-12-20); its e2e cases are written and not yet run (web pending until the gate). Numbering since 2026-12-21 (V338:Q17): `TIPO-YYYY-NNNNNN` from `NumberSequences` (migration `V20261219062400__aso_numbering`).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `POST /api/v1/association/loans/{id}/exceptions` with `Idempotency-Key` and the body |
| 2 | System | System runs the checks of "Every authenticated request" and validates the body |
| 3 | System | Locks the loan `FOR NO KEY UPDATE`; checks it is `VIGENTE`, in no open lot, with no exception open on its next instalment |
| 4 | System | Reads the instalment from the live plan and checks `amount` against it and the reference against the company's |
| 5 | System | Takes the next `EX-YYYY-NNNNNN` of its year's counter, numbers the exception and inserts it `PENDIENTE`; the database re-proves the shape |
| 6 | System | Writes the log row and the audit event and answers `201` with the exception |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `association_exception.create` |

**E2: Not an association** (at Step 2) `ASO_NOT_ENABLED` (BR-ASO-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` (the administrator is refused alike) |

**E3: Not found, invalid body or key** (at Step 2) `RESOURCE_NOT_FOUND, VALIDATION_FAILED, IDEMPOTENCY_KEY_REUSED` (BR-ASO-028)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404` (no such loan, another company's); `400` with `fieldErrors` (`amount` missing, negative, not an integer or not below the planned instalment (`OUT_OF_RANGE`), `reason` unknown (`INVALID_VALUE`), `reference` missing, empty, over 90 or with a control character, an unknown field); no key: `400`; the same key with another body: `422 IDEMPOTENCY_KEY_REUSED` |

**E4: The loan cannot take an exception** (at Step 3) `ASO_LOAN_STATUS_INVALID` (BR-ASO-028)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.status`, `params.action` `EXCEPTION_REQUEST` and, for a loan with no instalment left, `params.reason` `NO_INSTALMENT`; nothing is written |

**E5: The loan is in an open lot** (at Step 3) `ASO_LOAN_IN_OPEN_LOT` (BR-ASO-028, BR-ASO-022)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.lotId` and `params.number`; nothing is written |

**E6: An exception is open** (at Step 3) `ASO_EXCEPTION_OPEN` (BR-ASO-028)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.exceptionId`, `params.number` and `params.status`: the next instalment has one `PENDIENTE` or `AUTORIZADA`; nothing is written |

**E7: The reference is used** (at Step 4) `ASO_EXCEPTION_REFERENCE_DUPLICATE` (BR-ASO-028)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.number` of the exception that holds it; nothing is written |

#### Alternative Flows

**A1: A suspension** (at Step 4) (BR-ASO-028)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `amount` 0: the lot would ask nothing of the loan for that instalment once authorised; the instalment is still taken and owed whole when the lot is applied (BR-ASO-023) |

**A2: A rejected or revoked exception** (at Step 3) (BR-ASO-028)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | It is no longer open: a new request for the same instalment is possible |


#### API Endpoint

`POST /api/v1/association/loans/{id}/exceptions`: synchronous. `Idempotency-Key` required; no `If-Match`. Body `{amount, reason, reference}`. Answers `201` with `ExceptionResponse` and `Location: /api/v1/association/exceptions/{id}`. Writes the audit event `association_exception.request` (INFO).

**Sample Request**

```json
{ "amount": 100000, "reason": "EMERGENCIA_FAMILIAR", "reference": "SOL-2026-0031" }
```

**Sample Response** `201`

```json
{ "id": "0193d0a0-6e00-7a10-8c01-000000000901", "number": "EX-2026-000001", "loanId": "0193d0a0-5a00-7a10-8c01-000000000501", "loanNumber": "PR-2026-000012",
  "memberName": "Asociado de prueba 001", "instalment": 5, "dueOn": "2027-01-30", "planned": 450000, "amount": 100000, "reason": "EMERGENCIA_FAMILIAR",
  "reference": "SOL-2026-0031", "status": "PENDIENTE", "route": "GERENCIA", "decidedBy": null, "decidedAt": null, "decidedWith": null, "decisionReference": null,
  "revokedBy": null, "revokedAt": null, "revokeReason": null, "createdAt": "2026-12-20T15:00:00Z", "createdBy": "0193d0a0-0000-7000-8000-0000000000a1", "version": 1 }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `ASO_NOT_ENABLED` (409), `RESOURCE_NOT_FOUND` (404), `VALIDATION_FAILED` (400), `IDEMPOTENCY_KEY_REUSED` (422), `ASO_LOAN_STATUS_INVALID` (409), `ASO_LOAN_IN_OPEN_LOT` (409), `ASO_EXCEPTION_OPEN` (409), `ASO_EXCEPTION_REFERENCE_DUPLICATE` (409).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ASO-071-01 | A request | A loan `VIGENTE` with three instalments taken, the fourth Q4,500.00 | `POST` an amount of 100000, a reason and a reference | `201` | `PENDIENTE`, `EX-` number, instalment 4, its due date and `planned` 450000 frozen; `route` as the limit says; the loan unchanged (version, standing); audit `association_exception.request` and a log row without the reference's text | api |
| TC-ASO-071-02 | A suspension | The same loan, another instalment | `POST` an amount of 0 | `201` | `amount` 0 accepted | api |
| TC-ASO-071-03 | One open per instalment | The loan of TC-ASO-071-01; the same loan with its exception rejected | `POST` again; then again after the rejection | `409`; `201` | `ASO_EXCEPTION_OPEN` with the exception's id, number and status; the second request is accepted once the first is `RECHAZADA` | api |
| TC-ASO-071-04 | The amount | The same loan | An amount equal to the planned; above it; negative; text | `400` each | `VALIDATION_FAILED` `OUT_OF_RANGE` on `amount`, `INVALID_FORMAT`; nothing written | api |
| TC-ASO-071-05 | The loan cannot take one | A loan `PAGADO`; a loan `AUTORIZADO`; a loan with no instalment left to take; a loan in an `EMITIDO` lot | `POST` each | `409` each | `ASO_LOAN_STATUS_INVALID` with `params.action` `EXCEPTION_REQUEST` (and `NO_INSTALMENT`); `ASO_LOAN_IN_OPEN_LOT` with the lot's number | api |
| TC-ASO-071-06 | The reference is unique in the company | An exception of another loan with the reference `SOL-2026-0031` | `POST` with `sol-2026-0031`; with ` SOL-2026-0031 ` padded; a new one | `409`; `409`; `201` | `ASO_EXCEPTION_REFERENCE_DUPLICATE` with `params.number`; compared without case and with spaces collapsed | api |
| TC-ASO-071-07 | Body, key and idempotency | No body; an unknown reason; an empty reference; no key; a repeat; the same key with another amount | `POST` each | `400`; `400`; `400`; `400`; `201`; `422` | `VALIDATION_FAILED` with `REQUIRED`, `INVALID_VALUE`, `TOO_SHORT`; the repeat answers the first exception and writes no second; `IDEMPOTENCY_KEY_REUSED` | api |
| TC-ASO-071-08 | Permission, gate and tenant | A user with `association_loan.read` only; a company without settings; another company's loan | `POST` as each | `403`; `409`; `404` | `AUTH_FORBIDDEN` with `params.permission` `association_exception.create`; `ASO_NOT_ENABLED`; `RESOURCE_NOT_FOUND` | api |
| TC-ASO-071-10 | The database writes an exception for the next instalment, below the planned amount, one open per instalment | Exceptions written in several shapes | An instalment other than the next; an amount not below the planned amount or not the live plan's; an exception on a loan in an open lot; a second open one for the instalment; a reference repeated in other case; a decision written at the insert | Each refused; the whole request accepted | The guard's messages and the unique indexes (`AssociationCollectionsDatabaseTest`) | db |
| TC-ASO-071-20 | Request on screen | A loan `VIGENTE` | "Solicitar excepción" with a reason and an amount | Screen | The exception appears pending in the loan's detail and in the queue; the loan's payment form is disabled with the reason (`aso.payments.spec.ts`) | e2e |

---
