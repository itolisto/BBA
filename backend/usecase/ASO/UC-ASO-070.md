### UC-ASO-070: Void a manual payment (another person than its recorder)

**Goal:** Undo a manual payment recorded by mistake while it is still its loan's last one, restoring the standing before it.

**Description:** `POST /api/v1/association/payments/{id}/void` with `If-Match` (the payment's `ETag`) and the body `{reason}` (1 to 200 characters, a single line). The caller needs `association_payment.void` (held in the demo association by `CONTADOR` and `ADMIN`; provisional). **The voider is not the recorder**: `voided_by <> created_by`, the administrator included, even when one profile holds both codes (`JRN_VOID_BY_AUTHOR`, 422, `params.document` `ASSOCIATION_PAYMENT`; BR-APR-007; the check is `ledger.api.refuseVoidByAuthor`, and the database refuses it too). **Lock order:** the payment's loan id read unlocked, the loan `FOR NO KEY UPDATE`, the payment `FOR NO KEY UPDATE`, the payment's update, the loan's update. The payment must be `REGISTRADO`, **manual** (a lot's payment is not voided one by one), **unposted** (`entry_id` empty), **its loan's last live payment**, and the loan must be `VIGENTE` and in no open lot; a payment that settled the loan (`PAGADO`) is final (`ASO_PAYMENT_VOID_REFUSED`, 409, `params.reason` `ALREADY_VOIDED`, `FROM_LOT`, `POSTED`, `NOT_LAST` or `LOAN_PAID`; an open lot is `ASO_LOAN_IN_OPEN_LOT`). The void marks the payment `ANULADO` (reason, time, voider) and restores the loan's standing to what the previous live payment left (or the disbursement's opening values): `balance`, `interest_due`, `arrears` and `instalments_taken`, `payments_applied` one lower; an extra payment's revision rows stay as the record and the original plan, or the previous revision, is the live plan again. The audit event is `association_payment.void` (WARN) with a flagged log row. The answer is `200` with `PaymentResponse` and the new `ETag`.

| Field | Value |
|---|---|
| Primary Actor | The accountant (`association_payment.void`), another person than the recorder |
| Trigger | "Anular" on a loan's last manual payment |

**Preconditions:** Permission `association_payment.void`; the payment is manual, unposted, `REGISTRADO` and its loan's last live one; the loan is `VIGENTE`; the caller did not record it.

**Postconditions (Success):** The payment `ANULADO` (`voidReason`, `voidedAt`, `voidedBy`, version one higher); the loan's standing as before the payment, `payments_applied` one lower, version one higher; `association_payment.void` in the audit and the log.

**Rules:** BR-ASO-022, BR-ASO-023, BR-APR-007

**Prototype:** V338's association layer (`ASOC338` L41054-41075, L41546-41565, L40990-41015, the loan's payment form and its split; the list `docs/decisions/lists/v338/T-ASOC.md`, "S5: Collections (HR lots, payments, exceptions)"): ported with the deliberate changes of the list's notes (an extra payment of the whole balance only with no interest due, the original plan never changed, a settled loan final).

**Counts:** none.

**Implementation Status:** Backend built (S5 stage A, 2026-12-20): controller, service, api tests `TC-ASO-070-*` (the db and e2e rows are `AssociationCollectionsDatabaseTest` and the web stage); TC-ASO-069-05's UC-ASO-078 assertion waits for stage B. Web screen built (T-ASOC S5, 2026-12-20); its e2e cases are written and not yet run (web pending until the gate). **Open:** the void's `If-Match` is the payment's `version`, which the loan's `payments` rows (UC-ASO-043) do not carry, so a second person's void from the screen answers `428` until they do; TC-ASO-070-20 waits for it.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `POST /api/v1/association/payments/{id}/void` with `If-Match` and `{reason}` |
| 2 | System | System runs the checks of "Every authenticated request" and validates the body; reads the payment's loan unlocked |
| 3 | System | Locks the loan `FOR NO KEY UPDATE`, then the payment; checks the version, `REGISTRADO`, manual, unposted, last live, the loan `VIGENTE`, in no open lot, and that the caller did not record it |
| 4 | System | Marks the payment `ANULADO` |
| 5 | System | Restores the loan's standing to the previous live payment's "after" (or the opening values) and lowers `payments_applied`; the database proves the standing |
| 6 | System | Writes the log row and the audit event and answers `200` with the payment and its new `ETag` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `association_payment.void` |

**E2: Not an association** (at Step 2) `ASO_NOT_ENABLED` (BR-ASO-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` (the administrator is refused alike) |

**E3: Not found, invalid body or version** (at Step 2) `RESOURCE_NOT_FOUND, VALIDATION_FAILED, VERSION_REQUIRED, VERSION_CONFLICT` (BR-ASO-022)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404` (no such payment, another company's, not a UUID); `400` with `fieldErrors` (`reason` missing (`REQUIRED`), empty or over 200 (`TOO_SHORT`, `TOO_LONG`), a control character (`INVALID_FORMAT`), an unknown field); no `If-Match`: `428`; a stale version: `412` |

**E4: The voider recorded it** (at Step 3) `JRN_VOID_BY_AUTHOR` (BR-APR-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.document` `ASSOCIATION_PAYMENT`: the caller recorded the payment, an administrator holding both permissions included; nothing is written |

**E5: The payment cannot be voided** (at Step 3) `ASO_PAYMENT_VOID_REFUSED` (BR-ASO-022, BR-ASO-023)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.reason`: `ALREADY_VOIDED`, `FROM_LOT` (a lot's payment), `POSTED` (S6: an entry posts it), `NOT_LAST` (a later live payment exists), `LOAN_PAID` (the payment settled the loan: `PAGADO` is final); nothing is written |

**E6: The loan is in an open lot** (at Step 3) `ASO_LOAN_IN_OPEN_LOT` (BR-ASO-022)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.lotId` and `params.number`: the lot holds the loan's standing as it froze it; cancel the lot first; nothing is written |

#### Alternative Flows

**A1: A recorded payment of the last instalment, then paid again** (after Step 6) (BR-ASO-022)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | After the void the loan takes a new payment (UC-ASO-069) with a new number; the voided reference is free again |

**A2: Several payments** (at Step 3) (BR-ASO-023)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Only the last may be voided; to undo an earlier one the later ones are voided first, newest first |


#### API Endpoint

`POST /api/v1/association/payments/{id}/void`: synchronous. `If-Match` required (the payment's version); no `Idempotency-Key` (a second call finds the payment `ANULADO`). Body `{ "reason": "text" }`. Answers `200` with `PaymentResponse` and the new `ETag`. Writes the audit event `association_payment.void` (WARN).

**Sample Request**

```json
{ "reason": "Recibo duplicado" }
```

**Sample Response** `200`

```json
{ "id": "0193d0a0-6d00-7a10-8c01-000000000802", "number": "CB-000002", "loanId": "0193d0a0-5a00-7a10-8c01-000000000501", "loanNumber": "PR-000012", "seq": 1,
  "kind": "CUOTA", "lotId": null, "exceptionId": null, "paidOn": "2026-12-20", "reference": "REC-2026-0457", "instalment": 4, "planned": 450000, "requested": 450000,
  "amount": 450000, "interest": 13750, "capital": 436250, "reason": null, "lines": [ { "instalment": 4, "interest": 13750, "capital": 436250 } ],
  "standing": { "balanceBefore": 1650000, "balanceAfter": 1213750, "interestDueBefore": 0, "interestDueAfter": 0, "arrearsBefore": 0, "arrearsAfter": 0 },
  "status": "ANULADO", "voidReason": "Recibo duplicado", "voidedAt": null, "voidedBy": null, "createdAt": "2026-12-20T15:00:00Z", "createdBy": "0193d0a0-0000-7000-8000-0000000000a1", "version": 1,
  "loan": { "status": "VIGENTE", "balance": 1213750, "interestDue": 0, "arrears": 0, "paymentsApplied": 1, "instalmentsTaken": 4, "version": 8 }, "revision": null }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `ASO_NOT_ENABLED` (409), `RESOURCE_NOT_FOUND` (404), `VALIDATION_FAILED` (400), `VERSION_REQUIRED` (428), `VERSION_CONFLICT` (412), `JRN_VOID_BY_AUTHOR` (422), `ASO_PAYMENT_VOID_REFUSED` (409), `ASO_LOAN_IN_OPEN_LOT` (409).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ASO-070-01 | A void restores the standing | A loan with two manual payments recorded by R; an accountant C who is not R | `POST` void of the second as C | `200` | The payment `ANULADO` with reason, time and voider; the loan's standing equals the first payment's "after"; `paymentsApplied` 1; the voided reference is free; audit WARN and a flagged log row | api |
| TC-ASO-070-02 | Only the last, newest first | The same loan, the first payment still live | Void the first as C; then the second; then the first | `409`; `200`; `200` | `ASO_PAYMENT_VOID_REFUSED` with `params.reason` `NOT_LAST`; then each void restores its standing; the loan ends at its opening values | api |
| TC-ASO-070-03 | The recorder cannot void | R holds both codes (an `ADMIN`) and recorded a payment; another administrator A | `POST` void as R; as A | `422`; `200` | `JRN_VOID_BY_AUTHOR` with `params.document` `ASSOCIATION_PAYMENT`; the payment unchanged by the refusal; the database refuses the same write by R (TC-ASO-070-10) | api |
| TC-ASO-070-04 | A settled loan stays settled | A loan `PAGADO` by its last payment | `POST` void of that payment as C | `409` | `ASO_PAYMENT_VOID_REFUSED` with `params.reason` `LOAN_PAID`; nothing changed | api |
| TC-ASO-070-05 | A lot's payment, a voided one, a posted one | A `LOTE` payment; an `ANULADO` payment; a payment with an `entry_id` (a fixture while S6 is not built) | `POST` void on each | `409` each | `ASO_PAYMENT_VOID_REFUSED` with `params.reason` `FROM_LOT`, `ALREADY_VOIDED`, `POSTED` | api |
| TC-ASO-070-06 | The loan is in an open lot | A loan with a live manual payment, now in an `EMITIDO` lot | `POST` void | `409` | `ASO_LOAN_IN_OPEN_LOT` with the lot's number; the payment and the loan unchanged | api |
| TC-ASO-070-07 | Body, version and tenant | A missing `If-Match`; a stale one; no `reason`; a 201-character reason; an unknown field; another company's payment | `POST` each | `428`; `412`; `400`; `400`; `400`; `404` | `VERSION_REQUIRED`; `VERSION_CONFLICT`; `VALIDATION_FAILED` with `REQUIRED`, `TOO_LONG`, `UNKNOWN_FIELD`; `RESOURCE_NOT_FOUND` | api |
| TC-ASO-070-08 | Permission and gate | A user with `association_payment.create` only; a company without settings | `POST` as each | `403`; `409` | `AUTH_FORBIDDEN` with `params.permission` `association_payment.void`; `ASO_NOT_ENABLED` | api |
| TC-ASO-070-10 | The database voids a manual payment only by another person, unposted, its loan's last | Payments in several shapes | A void by the recorder; by a person other than the one who updates; a lot's payment; a posted one; one that is not the last; of a loan `PAGADO`; of a loan in an open lot; a changed column other than the void's; a loan update that does not restore the standing | Each refused; the whole void accepted | The guard's, the checks' and the agreement's messages; the owner role is bound too (`AssociationCollectionsDatabaseTest`) | db |
| TC-ASO-070-11 | The database keeps a disbursement from being voided once a payment moved the standing | A loan with a payment, voided; a loan in an open lot | A disbursement's void with `payments_applied` 0 but a standing that is not the opening one; with an open lot holding the loan; the whole void of a loan with no payment | The first two refused; the last accepted | The disbursement guard's and the loan guard's messages (`AssociationCollectionsDatabaseTest`) | db |
| TC-ASO-070-20 | Void on screen | A loan whose last payment was recorded by another user | "Anular" with a reason, as the accountant | Screen | The loan returns to its earlier standing; the action is disabled with the reason for the recorder and on a settled loan (`aso.payments.spec.ts`) | e2e |
| TC-ASO-070-21 | The version in the loan's detail is the void's `If-Match` | A loan `VIGENTE` with a payment recorded by another person than the voider | `GET` the loan; `POST` void with a stale version; with the row's `version` | `200`; `412`; `200` | The payment row carries `version`; `VERSION_CONFLICT` and nothing written; the void applied | api |

---
