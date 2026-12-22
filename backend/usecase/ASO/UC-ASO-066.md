### UC-ASO-066: Apply the lot's last clean return, once: interest first, then the oldest instalment

**Goal:** Record HR's deductions as one payment per loan of the lot and close the lot as applied.

**Description:** `POST /api/v1/association/deduction-lots/{id}/apply` with `If-Match` (the lot's `ETag`), `Idempotency-Key` (both required) and the body `{confirmTotal}`: the payroll entry's total in cents, retyped by the operator (V338's "Confirmo el total de la póliza"), which must equal the last return's. The caller needs `association_lot.create`. **Lock order** (`backend/CLAUDE.md`): the lot `FOR NO KEY UPDATE`, the lot's update to `APLICADO`, the loans in id order `FOR NO KEY UPDATE`, then each loan's payment and update, the counter of `CB-` of the year of the entry's date (one `next` per payment, the counter's row is the lock) after the loans'. The lot must be `ENVIADO`, with no cancellation request waiting, and its **last return must be clean** (`ASO_LOT_STATUS_INVALID`, `params.action` `APPLY`; `params.reason` `NO_CLEAN_RETURN` or `CANCEL_PENDING`). The apply **validates the return again** (BR-ASO-026): the entry's date against each loan's last movement (`ASO_PAYMENT_DATE_BACKWARDS`), the reference against the loans' live payments and the applied lots' (`ASO_PAYMENT_REFERENCE_DUPLICATE`), the SHA-256 of the stored copy against the one recorded (a copy that changed is `ASO_LOT_RETURN_INVALID` with a whole-file `FILE_CHANGED`) and against the applied lots' (`ASO_LOT_FILE_ALREADY_APPLIED`), and `confirmTotal` against the entry's total (`ASO_LOT_TOTAL_MISMATCH`). **It writes one `LOTE` payment per loan of the lot, zeros included**, dated at the entry's date and carrying its reference (`CB-YYYY-NNNNNN`, in the lot's row order); each takes the lot's instalment and is split as BR-ASO-023 says (interest first, oldest instalment first, what is unpaid carried as arrears, no penalty); a deduction below the requested amount carries its reason and, when the row asked an authorised exception's amount, the exception's id. Each loan's standing moves with its payment (`balance`, `interest_due`, `arrears`, `payments_applied`, `instalments_taken`), and a loan whose balance and interest due reach zero is `PAGADO`. The lot becomes `APLICADO` with `applied_return_id`, `applied_sha256`, `applied_by` and `applied_at`. **The payments' interest and capital add up to the return's total, or nothing is written** (the database's agreements at commit). No entry is posted in S5. The audit event is `association_lot.apply` (INFO: the lot's number, the row count, the total, the hash) with a log row on the lot and one on each loan. The answer is `200` with `LotResponse` (its `payments` filled) and the new `ETag`. A repeated request with the same `Idempotency-Key` answers the first result.

| Field | Value |
|---|---|
| Primary Actor | Association operator (`association_lot.create`) |
| Trigger | "Aplicar" on a sent lot whose last return is clean, after confirming the total |

**Preconditions:** Permission `association_lot.create`; the lot is `ENVIADO` with no cancellation waiting; its last return is clean.

**Postconditions (Success):** The lot `APLICADO` (version one higher); one `LOTE` payment per loan, each loan's standing moved, `PAGADO` where it reached zero; `association_lot.apply` in the audit and the log.

**Rules:** BR-ASO-023, BR-ASO-026, BR-ASO-029, BR-AUD-005

**Revision UX-6 (designed 2026-12-21; the user's decision UX-6; BR-AUD-005; backend built 2026-12-21, web adoption pending; provisional on the shape, Claude's recommendation, user pre-authorised 2026-12-21):** the lot it answers gives its events' people as `actor` `{ id, name }` (UC-ASO-075, revision UX-6).

**Prototype:** V338's association layer (`ASOC338` L41752-41865, HR's return and its validation; the list `docs/decisions/lists/v338/T-ASOC.md`, "S5: Collections (HR lots, payments, exceptions)"): ported with the deliberate changes of the list's notes (the file is the company's file store; the server keeps its own copy and its hash). The split and the standing are the list's BR-ASO-023.

**Counts:** none (an action on one lot; the loans' standing is stored on each loan, not counted).

**Implementation Status:** Backend built (S5 stage B, 2026-12-20): controller, service, api tests `TC-ASO-066-*` (the db and e2e rows are `AssociationCollectionsDatabaseTest` and the web stage). Lock order: the lot, the loans in id order, the lot's update, the payments (`CB-YYYY-NNNNNN`, one `next` of the counter per payment, in the lot's row order). A lot of 400 loans applied in 1.2 s on the shared test database (TC-ASO-066-11). A lot's zero deduction is a payment of zero (`PaymentSplit`). Web screen built (T-ASOC S5, 2026-12-20); its e2e cases are written and not yet run (web pending until the gate). Numbering since 2026-12-21 (V338:Q17): `TIPO-YYYY-NNNNNN` from `NumberSequences` (migration `V20261219062400__aso_numbering`). The month check (BR-ASO-029, 2026-12-21: strict month, recording refused too) is built with its api test. UX-6 (BR-AUD-005, built 2026-12-21; web adoption pending): the lot it answers names its events' people as UC-ASO-075.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `POST /api/v1/association/deduction-lots/{id}/apply` with `If-Match`, `Idempotency-Key` and `{confirmTotal}` |
| 2 | System | System runs the checks of "Every authenticated request" and validates the body |
| 3 | System | First transaction, **no lock**: reads the lot's last clean return and its copy's link; outside any transaction the copy is hashed (no network read under a lock) |
| 4 | System | Second transaction: locks the lot `FOR NO KEY UPDATE`, checks the version, that it is `ENVIADO`, that no cancellation waits, that its last return is the one hashed (else `VERSION_CONFLICT`) and clean, that the hash is the one recorded (`FILE_CHANGED`), the entry's date, reference and total, and `confirmTotal` |
| 5 | System | Updates the lot to `APLICADO`, then locks the loans in id order |
| 6 | System | For each loan, in the lot's row order: splits the deduction (BR-ASO-023), numbers and inserts the `LOTE` payment, and updates the loan's standing (and `PAGADO` at zero) |
| 7 | System | Writes the log rows and the audit event; the database proves at commit that the payments add up to the entry's total and that each loan's standing is what its live payments imply |
| 8 | System | Answers `200` with the lot and its new `ETag` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `association_lot.create` |

**E2: Not an association** (at Step 2) `ASO_NOT_ENABLED` (BR-ASO-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` (the administrator is refused alike) |

**E3: Not found, invalid body, version or key** (at Step 2) `RESOURCE_NOT_FOUND, VALIDATION_FAILED, VERSION_REQUIRED, VERSION_CONFLICT, IDEMPOTENCY_KEY_REUSED` (BR-ASO-026)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404` (no such lot, another company's); `400` with `fieldErrors` (`confirmTotal` missing, negative or not an integer, an unknown field); no key: `400`; no `If-Match`: `428`; a stale version: `412`; the same key with another body: `422 IDEMPOTENCY_KEY_REUSED` |

**E4: The lot cannot be applied** (at Step 3) `ASO_LOT_STATUS_INVALID, ASO_LOT_NOT_SENT` (BR-ASO-024, BR-ASO-026, BR-ASO-027)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409 ASO_LOT_NOT_SENT` for an `EMITIDO` lot; `409 ASO_LOT_STATUS_INVALID` with `params.status`, `params.action` `APPLY` and `params.reason`: `NO_CLEAN_RETURN` (no return, or the last is unclean), `CANCEL_PENDING`; the lot `APLICADO` or `ANULADO` carries only the status; nothing is written |

**E5: The total is not the entry's** (at Step 4) `ASO_LOT_TOTAL_MISMATCH` (BR-ASO-025, BR-ASO-026)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.expected` (the entry's total) and `params.actual` (`confirmTotal`); nothing is written |

**E6: The file was applied already** (at Step 4) `ASO_LOT_FILE_ALREADY_APPLIED` (BR-ASO-026)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.lot`: another applied lot holds the same SHA-256; nothing is written |

**E7: The return is not valid any more** (at Step 4) `ASO_LOT_RETURN_INVALID, ASO_PAYMENT_DATE_BACKWARDS, ASO_PAYMENT_REFERENCE_DUPLICATE` (BR-ASO-025, BR-ASO-026)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422 ASO_LOT_RETURN_INVALID` (`params.cells` `[{cell: null, code: FILE_CHANGED}]`) when the copy's bytes no longer hash to the return's SHA-256; `422 ASO_PAYMENT_DATE_BACKWARDS` and `409 ASO_PAYMENT_REFERENCE_DUPLICATE` with the params of UC-ASO-065, when a movement or a payment appeared since the return was accepted; nothing is written |

**E8: A loan is not as the lot froze it** (at Step 6) `ASO_LOT_LOANS_CHANGED` (BR-ASO-026)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.count` and `params.loanIds` (up to 20): a loan of the lot is no longer `VIGENTE` at the lot's instalment (cannot happen while the lot is open, the database refuses the loan's other movements; kept as the service's own check before the writes); nothing is written |

**E9: The month is not open** (at Step 4) `JRN_PERIOD_CLOSED, JRN_PERIOD_MISSING, JRN_PERIOD_FUTURE` (BR-ASO-029)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The return's payroll entry date now falls in a closed month, because the month closed after the return was recorded: System answers `409` with `params.year` and `params.month`, read through the ledger's period (`Postings.checkPeriod`, strict): a month the ledger does not take is refused where it is recorded, so nothing waits in the posting queue for good (the user, 2026-12-21; Open conflict #61); nothing is written |

#### Alternative Flows

**A1: A deduction of zero** (at Step 6) (BR-ASO-023)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The loan's payment has amount 0 and a reason; the instalment is taken and owed whole, so the loan's arrears rise by it; `payments_applied` and `instalments_taken` still grow by one |

**A2: A deduction above the interest, below the instalment** (at Step 6) (BR-ASO-023)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Interest is paid first, the capital with what is left, the unpaid capital carried as owed capital and counted in the arrears; the next instalment does not rise |

**A3: The last instalment is paid in full** (at Step 6) (BR-ASO-022)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The loan's balance and interest due are zero, so it becomes `PAGADO`, final |

**A4: A repeated request** (after Step 8) (BR-ASO-026)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The same `Idempotency-Key` answers the first result; the lot is applied once |


#### API Endpoint

`POST /api/v1/association/deduction-lots/{id}/apply`: synchronous. `If-Match` and `Idempotency-Key` required. Body `{ "confirmTotal": 449000 }`. Answers `200` with `LotResponse` and the new `ETag`. Writes the audit event `association_lot.apply` (INFO).

**Sample Request**

```json
{ "confirmTotal": 449000 }
```

**Sample Response** `200`

```json
{ "id": "0193d0a0-6b00-7a10-8c01-000000000601", "number": "RH-2026-000001", "month": "2026-12", "status": "APLICADO", "rowCount": 1,
  "expectedTotal": 450000, "sentReference": null, "sentAt": null, "cancelPending": false, "appliedAt": "2026-12-28T17:00:00Z",
  "rows": [ { "loanId": "0193d0a0-5a00-7a10-8c01-000000000501", "loanNumber": "PR-2026-000012", "memberCode": "E-0001", "memberName": "Asociado de prueba 001",
    "product": "ORDINARIO", "instalment": 4, "dueOn": "2026-12-30", "planned": 450000, "expected": 450000, "exceptionId": null,
    "opening": 1650000, "interest": 13750, "arrears": 0, "loanVersion": 7 } ],
  "returns": [], "cancel": null, "payments": [ { "id": "0193d0a0-6d00-7a10-8c01-000000000801", "number": "CB-2026-000001", "loanId": "0193d0a0-5a00-7a10-8c01-000000000501", "loanNumber": "PR-2026-000012", "amount": 449000, "interest": 13750, "capital": 435250, "reason": "Descuento parcial", "status": "REGISTRADO" } ], "history": [ { "action": "association_lot.issue", "at": "2026-12-20T15:00:00Z", "actorId": "0193d0a0-0000-7000-8000-0000000000a1", "flagged": false, "detail": { "number": "RH-2026-000001", "rows": 1, "total": 450000 } } ],
  "createdAt": "2026-12-20T15:00:00Z", "createdBy": "0193d0a0-0000-7000-8000-0000000000a1", "version": 1 }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `ASO_NOT_ENABLED` (409), `RESOURCE_NOT_FOUND` (404), `VALIDATION_FAILED` (400), `VERSION_REQUIRED` (428), `VERSION_CONFLICT` (412), `IDEMPOTENCY_KEY_REUSED` (422), `ASO_LOT_NOT_SENT` (409), `ASO_LOT_STATUS_INVALID` (409), `ASO_LOT_TOTAL_MISMATCH` (422), `ASO_LOT_FILE_ALREADY_APPLIED` (409), `ASO_LOT_RETURN_INVALID` (422), `ASO_PAYMENT_DATE_BACKWARDS` (422), `ASO_PAYMENT_REFERENCE_DUPLICATE` (409), `ASO_LOT_LOANS_CHANGED` (409), `JRN_PERIOD_CLOSED` (409), `JRN_PERIOD_MISSING` (409), `JRN_PERIOD_FUTURE` (409).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ASO-066-01 | A lot applied | A lot `ENVIADO` of three loans (one deducted in full, one short with a reason, one zero) and its clean return | `POST` with `If-Match`, a key and the entry's total | `200` | The lot `APLICADO` with `appliedReturnId`, `appliedBy`, the hash; three `LOTE` payments dated at the entry's date with its reference and numbers `CB-`; each loan's `payments_applied` and `instalments_taken` one higher; the payments' interest and capital add up to the return's total; one audit event and a log row per loan; no entry posted (the payments' `entry_id` empty) | api |
| TC-ASO-066-02 | Interest first, oldest first | A loan with arrears of an earlier instalment; a deduction below the interest of the lot's instalment | Apply | `200` | The deduction pays the owed interest oldest first, then capital oldest first; what is unpaid is carried and counted in `arrears`; `interest_due` is the interest still owed; the next instalment is the plan's, unchanged; no penalty line | api |
| TC-ASO-066-03 | A loan settled | A loan on its last instalment whose deduction pays everything owed | Apply | `200` | `balance` and `interest_due` zero, the loan `PAGADO`; the payment's standing after is zero | api |
| TC-ASO-066-04 | Only a clean last return | A lot with no return; a lot whose last return is unclean though an earlier one was clean; a lot `EMITIDO` | `POST` each | `409` each | `ASO_LOT_STATUS_INVALID` with `params.action` `APPLY` and `params.reason` `NO_CLEAN_RETURN`; `ASO_LOT_NOT_SENT`; nothing written | api |
| TC-ASO-066-05 | The total is retyped | A lot with a clean return of total 449000 | `POST` with `confirmTotal` 449001; then 449000 | `422`; `200` | `ASO_LOT_TOTAL_MISMATCH` with `params.expected` and `params.actual`; nothing written by the first | api |
| TC-ASO-066-06 | A file is applied once | An applied lot; another lot whose return has the same bytes | Apply the second | `409` | `ASO_LOT_FILE_ALREADY_APPLIED` with `params.lot`; nothing written; the database's unique index holds the same | api |
| TC-ASO-066-07 | A cancellation waits, a stale version, a replay | A lot with a cancellation request; a stale `If-Match`; a replayed key; the same key with another total; the lot already applied | `POST` each | `409`; `412`; `200`; `422`; `409` | `ASO_LOT_STATUS_INVALID` with `params.reason` `CANCEL_PENDING`; `VERSION_CONFLICT`; the replay answers the first result with no second payment; `IDEMPOTENCY_KEY_REUSED`; `ASO_LOT_STATUS_INVALID` with the status | api |
| TC-ASO-066-08 | The copy changed | A return whose stored copy was altered through the store's own credentials after the confirm | Apply | `422` | `ASO_LOT_RETURN_INVALID` with a whole-file `FILE_CHANGED`; nothing written | api |
| TC-ASO-066-09 | Permission, gate and tenant | A user with `association_lot.read` only; a company without settings; another company's lot | `POST` as each | `403`; `409`; `404` | `AUTH_FORBIDDEN` with `params.permission` `association_lot.create`; `ASO_NOT_ENABLED`; `RESOURCE_NOT_FOUND` | api |
| TC-ASO-066-10 | The database applies a lot once, by its last clean return | Lots in several shapes | A move to `APLICADO` with no clean last return, with another hash applied, by someone who is not the one stamped; a payment of a lot not applied, with an amount that is not the return's deduction, a second payment of one loan; a commit where the payments do not add up to the entry's total or one loan has none; a loan whose standing is not what its payments imply | Each refused; the whole apply accepted | The guards' and the agreements' messages (`AssociationCollectionsDatabaseTest`) | db |
| TC-ASO-066-11 | A lot of four hundred loans | A lot of 400 loans and its clean return | Apply | `200` | One transaction, under two seconds on the shared test database; the database's agreements run once per loan and once per lot, not once per pair | api |
| TC-ASO-066-12 | A lot's payment of a loan the lot does not hold | An applied lot of one loan, and another loan of the company | A payment of kind `LOTE` of the lot for the other loan (the lot's row that matches nothing is no row, never a blank one that passes) | Refused; the lot's own payment accepted | The guard's message "the loan is not in the lot's rows" (`AssociationCollectionsDatabaseTest`) | db |
| TC-ASO-066-13 | A lot's payment the applied return or the lot's row does not state | A lot applied with its row or its return changed with the guards that keep that from being written off: the loan absent from the deductions, a deduction with no amount, a deduction with a reason the payment lacks, a row with no instalment, a row asking another amount | A payment of the lot for the loan | Each refused: a missing value is never equal to the payment's | The guard's messages "the loan is not in the applied return's deductions", "it is what the applied return says" and "it is the lot's row of this loan" (`AssociationCollectionsDatabaseTest`) | db |
| TC-ASO-066-20 | Apply on screen | A sent lot with a clean return | "Aplicar" with a wrong total, then the right one | Screen | The wrong total is refused with the entry's total shown; the lot is `Aplicado` and its payments appear on each loan (`aso.lots.spec.ts`) | e2e |
| TC-ASO-066-14 | A month closed since the return refuses the apply | A sent lot with a clean return; the month of today closed | Apply the lot | `409` | `JRN_PERIOD_CLOSED` with `params.month`; the lot stays `ENVIADO`; no `LOTE` payment written | api |

---
