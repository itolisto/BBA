### UC-ASO-069: Record a manual payment: an instalment, a recovery of arrears or an extra capital payment

**Goal:** Apply a payment received outside a lot to a loan, split as the association's rules say, and move the loan's standing.

**Description:** `POST /api/v1/association/loans/{id}/payments` with `Idempotency-Key` (required) and the body `{kind, amount, paidOn, reference, reason}`: `kind` `CUOTA`, `RECUPERACION` or `ABONO_CAPITAL`; `amount` (cents, at least 1); `paidOn` (`YYYY-MM-DD`); `reference` (1 to 80 characters, a single line: the receipt or deposit); `reason` (3 to 300 characters, only for a `CUOTA` below the planned amount). No `If-Match`: the standing under the loan's lock decides. The caller needs `association_payment.create` (held in the demo association by `ASO_OPERACIONES`, `TESORERIA` and `ADMIN`; provisional). **Lock order:** the loan `FOR NO KEY UPDATE`, then the counter of `CB-` (the number `CB-YYYY-NNNNNN` of the year of the payment's date, BR-NUM-002; its row is the lock), the payment's insert, an extra payment's revision rows in number order, then the loan's update; whether an open lot holds the loan is read unlocked after the loan lock (a lot's apply takes the lot, then the loans). **The loan** must be `VIGENTE` (`ASO_LOAN_STATUS_INVALID`, `params.action` `PAYMENT`: a `PAGADO` loan takes nothing), **in no open lot** (`ASO_LOAN_IN_OPEN_LOT`, `params.lotId`, `params.number`: it takes payments from the lot only, BR-ASO-022) and **with no open exception on its next instalment** (`ASO_EXCEPTION_OPEN`, `params.exceptionId`, `params.number`, `params.status`). **`CUOTA`** takes the loan's next instalment (the one after the instalments taken, from the live plan, BR-ASO-023): `amount` at most the planned amount (`ASO_PAYMENT_OVER_PLANNED`, `params.max`), and a lower one needs its `reason` (`ASO_PAYMENT_DIFFERENCE_REASON`, `params.planned`); a loan with no instalment left to take refuses it (`ASO_PAYMENT_KIND_INVALID`, `params.kind`, `params.reason` `NO_INSTALMENT`). **`RECUPERACION`** pays arrears: it needs some (`ASO_PAYMENT_KIND_INVALID`, `params.reason` `NO_ARREARS`) and `amount` is at most the arrears (`ASO_PAYMENT_OVER_PLANNED`, `params.max`). **`ABONO_CAPITAL`** pays owed capital first, oldest first, and the rest reduces the plan: `amount` is at most the balance (`ASO_PAYMENT_OVER_PLANNED`, `params.max`), and **equal to the balance only when no interest is due** (`ASO_INTEREST_DUE_FIRST`, `params.interestDue`: settle it first); it takes no `reason`. **The date** is not before the loan's last movement, its disbursement date or its last live payment's (`ASO_PAYMENT_DATE_BACKWARDS`, `params.lastOn`), and not after today in Guatemala (`VALIDATION_FAILED`, `OUT_OF_RANGE`). **The reference** is unique among the loan's live payments and is not the loan's disbursement reference (`ASO_PAYMENT_REFERENCE_DUPLICATE`, `params.number`), compared without case and with spaces collapsed. **The split** is BR-ASO-023's: interest first, oldest instalment first, then capital; the unpaid carries as arrears, no penalty, and the next instalment does not rise. **An extra payment** keeps the instalment and shortens the plan: the revised instalments are written with it (`association_loan_plan_revision`); the original instalments are never changed. The loan becomes `PAGADO` when its balance and interest due reach zero, and is then final. The payment freezes the loan's standing before and after and the split per instalment; its `entry_id` stays empty (S5 posts nothing; S6 does). The audit event is `association_payment.create` (INFO: the payment's number, the loan's number, the kind, the amount, never the reason's text) with a log row, flagged when the amount differs from the planned. The answer is `201` with `PaymentResponse`, `Location` and the loan's new `ETag`.

| Field | Value |
|---|---|
| Primary Actor | Association operator or treasurer (`association_payment.create`) |
| Trigger | "Registrar pago" on a loan's detail |

**Preconditions:** Permission `association_payment.create`; the loan is `VIGENTE`, in no open lot, with no open exception on its next instalment.

**Postconditions (Success):** One `association_loan_payment` `REGISTRADO` (number `CB-YYYY-NNNNNN`) with its standing before and after, its split and (an extra payment's) its revision rows; the loan's `balance`, `interest_due`, `arrears`, `payments_applied` and `instalments_taken` moved, `PAGADO` at zero; `association_payment.create` in the audit and the log.

**Rules:** BR-ASO-022, BR-ASO-023, BR-ASO-029

**Prototype:** V338's association layer (`ASOC338` L41054-41075, L41546-41565, L40990-41015, the loan's payment form and its split; the list `docs/decisions/lists/v338/T-ASOC.md`, "S5: Collections (HR lots, payments, exceptions)"): ported with the deliberate changes of the list's notes (an extra payment of the whole balance only with no interest due, the original plan never changed, a settled loan final).

**Counts:** none (the standing is stored on the loan, moved in the payment's transaction; the loan's payments are read by their loan index).

**Implementation Status:** Backend built (S5 stage A, 2026-12-20): controller, service, api tests `TC-ASO-069-*` (the db and e2e rows are `AssociationCollectionsDatabaseTest` and the web stage); TC-ASO-069-05's UC-ASO-078 assertion is TC-ASO-078-02 (stage B). Web screen built (T-ASOC S5, 2026-12-20); its e2e cases are written and not yet run (web pending until the gate). Numbering since 2026-12-21 (V338:Q17): `TIPO-YYYY-NNNNNN` from `NumberSequences` (migration `V20261219062400__aso_numbering`). The month check (BR-ASO-029, 2026-12-21: strict month, recording refused too) is built with its api test.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `POST /api/v1/association/loans/{id}/payments` with `Idempotency-Key` and the body |
| 2 | System | System runs the checks of "Every authenticated request" and validates the body |
| 3 | System | Locks the loan `FOR NO KEY UPDATE`; checks it is `VIGENTE`, in no open lot and with no open exception on its next instalment |
| 4 | System | Checks the kind's rules (the amount against the instalment, the arrears or the balance, the reason), the date and the reference |
| 5 | System | Splits the payment (BR-ASO-023) and, for an extra payment, computes the shortened plan |
| 6 | System | Takes the next `CB-YYYY-NNNNNN` of its year's counter, numbers the payment and inserts it, then the revision rows, then updates the loan's standing (and `PAGADO` at zero); the database proves the chain and the split |
| 7 | System | Writes the log row and the audit event and answers `201` with the payment |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `association_payment.create` |

**E2: Not an association** (at Step 2) `ASO_NOT_ENABLED` (BR-ASO-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` (the administrator is refused alike) |

**E3: Not found, invalid body or key** (at Step 2) `RESOURCE_NOT_FOUND, VALIDATION_FAILED, IDEMPOTENCY_KEY_REUSED` (BR-ASO-022)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404` (no such loan, another company's); `400` with `fieldErrors` (`kind` unknown (`INVALID_VALUE`) or missing, `amount` below 1 or not an integer, `paidOn` malformed or after today (`INVALID_FORMAT`, `OUT_OF_RANGE`), `reference` missing, empty, over 80 or with a control character, `reason` under 3 or over 300, a `reason` on a recovery or an extra payment (`NOT_ALLOWED`), an unknown field); no key: `400`; the same key with another body: `422 IDEMPOTENCY_KEY_REUSED` |

**E4: The loan takes no payment** (at Step 3) `ASO_LOAN_STATUS_INVALID` (BR-ASO-022)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.status` and `params.action` `PAYMENT`: the loan is not `VIGENTE`; nothing is written |

**E5: The loan is in an open lot** (at Step 3) `ASO_LOAN_IN_OPEN_LOT` (BR-ASO-022, BR-ASO-024)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.lotId` and `params.number`: payments come from the lot only; nothing is written |

**E6: An exception is open** (at Step 3) `ASO_EXCEPTION_OPEN` (BR-ASO-022, BR-ASO-028)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.exceptionId`, `params.number` and `params.status` (`PENDIENTE` or `AUTORIZADA`): the loan's next instalment is collected from the lot at the amount decided; nothing is written |

**E7: The kind does not apply** (at Step 4) `ASO_PAYMENT_KIND_INVALID` (BR-ASO-022)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.kind` and `params.reason` `NO_INSTALMENT` (an instalment with none left to take) or `NO_ARREARS` (a recovery with no arrears); nothing is written |

**E8: More than is asked or owed** (at Step 4) `ASO_PAYMENT_OVER_PLANNED` (BR-ASO-022)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.max` (cents): over the planned instalment, the arrears or the balance; nothing is written |

**E9: A difference with no reason** (at Step 4) `ASO_PAYMENT_DIFFERENCE_REASON` (BR-ASO-022)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.planned`: a `CUOTA` below the planned amount and no `reason`; nothing is written |

**E10: Interest is due first** (at Step 4) `ASO_INTEREST_DUE_FIRST` (BR-ASO-022, BR-ASO-023)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.interestDue`: an extra payment of the whole balance while interest is due; nothing is written |

**E11: The date goes backwards** (at Step 4) `ASO_PAYMENT_DATE_BACKWARDS` (BR-ASO-022)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.lastOn` and `params.paidOn`; nothing is written |

**E12: The reference is used** (at Step 4) `ASO_PAYMENT_REFERENCE_DUPLICATE` (BR-ASO-022)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.number` (the payment or the disbursement that holds it); nothing is written |

**E13: The month is not open** (at Step 4) `JRN_PERIOD_CLOSED, JRN_PERIOD_MISSING, JRN_PERIOD_FUTURE` (BR-ASO-029)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The payment's date falls in a closed month, one with no period or one not yet started: System answers `409` with `params.year` and `params.month`, read through the ledger's period (`Postings.checkPeriod`, strict): a month the ledger does not take is refused where it is recorded, so nothing waits in the posting queue for good (the user, 2026-12-21; Open conflict #61); nothing is written |

#### Alternative Flows

**A1: A payment of less than the interest due** (at Step 5) (BR-ASO-023)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | It pays the owed interest oldest first and nothing of capital; the rest stays owed and counts in the arrears |

**A2: An extra payment** (at Step 5) (BR-ASO-023)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | It pays owed capital oldest first, then the balance not yet due; the instalment is kept and the plan ends sooner; the answer's `revision` holds the new instalments and `GET .../remaining-plan` (UC-ASO-078) shows the live plan |

**A3: The last payment** (at Step 6) (BR-ASO-022)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The balance and the interest due reach zero: the loan is `PAGADO`, no payment is voided and nothing changes it |

**A4: A repeated request** (after Step 7) (BR-ASO-022)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The same `Idempotency-Key` answers the first `201`; one payment is written |


#### API Endpoint

`POST /api/v1/association/loans/{id}/payments`: synchronous. `Idempotency-Key` required; no `If-Match`. Body `{kind, amount, paidOn, reference, reason}`. Answers `201` with `PaymentResponse`, `Location: /api/v1/association/payments/{id}` and the `ETag` of the loan. Writes the audit event `association_payment.create` (INFO).

**Sample Request**

```json
{ "kind": "CUOTA", "amount": 450000, "paidOn": "2026-12-20", "reference": "REC-2026-0457" }
```

**Sample Response** `201`

```json
{ "id": "0193d0a0-6d00-7a10-8c01-000000000802", "number": "CB-2026-000002", "loanId": "0193d0a0-5a00-7a10-8c01-000000000501", "loanNumber": "PR-2026-000012", "seq": 1,
  "kind": "CUOTA", "lotId": null, "exceptionId": null, "paidOn": "2026-12-20", "reference": "REC-2026-0457", "instalment": 4, "planned": 450000, "requested": 450000,
  "amount": 450000, "interest": 13750, "capital": 436250, "reason": null, "lines": [ { "instalment": 4, "interest": 13750, "capital": 436250 } ],
  "standing": { "balanceBefore": 1650000, "balanceAfter": 1213750, "interestDueBefore": 0, "interestDueAfter": 0, "arrearsBefore": 0, "arrearsAfter": 0 },
  "status": "REGISTRADO", "voidReason": null, "voidedAt": null, "voidedBy": null, "createdAt": "2026-12-20T15:00:00Z", "createdBy": "0193d0a0-0000-7000-8000-0000000000a1", "version": 1,
  "loan": { "status": "VIGENTE", "balance": 1213750, "interestDue": 0, "arrears": 0, "paymentsApplied": 1, "instalmentsTaken": 4, "version": 8 }, "revision": null }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `ASO_NOT_ENABLED` (409), `RESOURCE_NOT_FOUND` (404), `VALIDATION_FAILED` (400), `IDEMPOTENCY_KEY_REUSED` (422), `ASO_LOAN_STATUS_INVALID` (409), `ASO_LOAN_IN_OPEN_LOT` (409), `ASO_EXCEPTION_OPEN` (409), `ASO_PAYMENT_KIND_INVALID` (422), `ASO_PAYMENT_OVER_PLANNED` (422), `ASO_PAYMENT_DIFFERENCE_REASON` (422), `ASO_INTEREST_DUE_FIRST` (422), `ASO_PAYMENT_DATE_BACKWARDS` (422), `ASO_PAYMENT_REFERENCE_DUPLICATE` (409), `JRN_PERIOD_CLOSED` (409), `JRN_PERIOD_MISSING` (409), `JRN_PERIOD_FUTURE` (409).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ASO-069-01 | An instalment in full | A loan `VIGENTE` disbursed on 2026-09-30, its next instalment (the fourth) Q4,500.00 (interest Q137.50) | `POST` `CUOTA` of 450000 | `201` | `CB-` number; interest 13750 and capital 436250; the loan's balance down by the capital, `interestDue` and `arrears` 0, `paymentsApplied` 1, `instalmentsTaken` 4; the payment's standing before and after; the instalment rows unchanged; audit `association_payment.create` and a log row; the payment's `entry_id` empty and no entry posted | api |
| TC-ASO-069-02 | Less than the instalment, with its reason | The same loan | `POST` `CUOTA` of 300000 with a reason; the same without a reason; 450001 | `201`; `422`; `422` | The split pays the interest first (13750) then 286250 of capital, the rest of the instalment owed capital counted in `arrears` and the loan's `interestDue` 0; `ASO_PAYMENT_DIFFERENCE_REASON` with `params.planned`; `ASO_PAYMENT_OVER_PLANNED` with `params.max` 450000; the flagged log row for the first | api |
| TC-ASO-069-03 | A payment of less than the interest | A loan whose next instalment's interest is 13750 | `CUOTA` of 10000 with a reason; then `RECUPERACION` of 3750 | `201`; `201` | The first leaves `interestDue` 3750 and the capital owed whole in `arrears`; the second pays the interest first; the next instalment's amount is the plan's, not higher; no penalty line anywhere | api |
| TC-ASO-069-04 | Recovery of arrears | A loan with arrears from TC-ASO-069-02; a loan with none | `RECUPERACION` of 100000; of more than the arrears; on the loan with none | `201`; `422`; `422` | Owed interest then owed capital, oldest first, `arrears` down; `ASO_PAYMENT_OVER_PLANNED` with `params.max` the arrears; `ASO_PAYMENT_KIND_INVALID` with `params.reason` `NO_ARREARS` | api |
| TC-ASO-069-05 | An extra payment shortens the plan | A loan of 12 equal-capital instalments after its third | `ABONO_CAPITAL` of 300000 | `201` | The balance down by 300000; the instalment amount kept and the plan ends sooner: `revision` holds the new instalments with the original numbers and dates; the original `association_loan_instalment` rows are unchanged; UC-ASO-078 shows the revised plan and `source` `REVISED`; no interest paid by it | api |
| TC-ASO-069-06 | An extra payment and the interest due | A loan with interest due; the same with none | `ABONO_CAPITAL` of the whole balance; of the balance less one cent; of the whole balance with no interest due | `422`; `201`; `201` | `ASO_INTEREST_DUE_FIRST` with `params.interestDue`; the second is accepted; the third makes the loan `PAGADO` with balance and interest due 0, and a later payment is `ASO_LOAN_STATUS_INVALID` with `params.action` `PAYMENT` | api |
| TC-ASO-069-07 | The loan is held | A loan in an `EMITIDO` lot; a loan with a `PENDIENTE` exception on its next instalment; one with an `AUTORIZADA` exception | `POST` each | `409` each | `ASO_LOAN_IN_OPEN_LOT` with the lot's number; `ASO_EXCEPTION_OPEN` with the exception's number and status; nothing written | api |
| TC-ASO-069-08 | Date and reference | A payment dated 2026-12-20 | `paidOn` 2026-12-19; tomorrow; the same reference again; the loan's disbursement reference; the same reference differing in case and spaces | `422`; `400`; `409`; `409`; `409` | `ASO_PAYMENT_DATE_BACKWARDS` with `params.lastOn`; `VALIDATION_FAILED` `OUT_OF_RANGE`; `ASO_PAYMENT_REFERENCE_DUPLICATE` with `params.number`; nothing written | api |
| TC-ASO-069-09 | Body, key and idempotency | A bad kind; no amount; an amount of 0; a reason on an extra payment; an unknown field; no key; the same key and body; the same key with another amount | `POST` each | `400`; `400`; `400`; `400`; `400`; `400`; `201`; `422` | `VALIDATION_FAILED` with `INVALID_VALUE`, `REQUIRED`, `OUT_OF_RANGE`, `NOT_ALLOWED`, `UNKNOWN_FIELD`; the repeat answers the first payment and writes no second; `IDEMPOTENCY_KEY_REUSED` | api |
| TC-ASO-069-14 | Permission, gate and tenant | A user with `association_loan.read` only; a company without settings; another company's loan; a loan `AUTORIZADO` | `POST` as each | `403`; `409`; `404`; `409` | `AUTH_FORBIDDEN` with `params.permission` `association_payment.create`; `ASO_NOT_ENABLED`; `RESOURCE_NOT_FOUND`; `ASO_LOAN_STATUS_INVALID` with `params.action` `PAYMENT` | api |
| TC-ASO-069-10 | The database writes a payment only for a VIGENTE loan, from the standing the last payment left, in its shape | Payments written in several shapes | A payment of a loan not `VIGENTE`; whose "before" is not the previous live payment's "after"; a kind in the wrong shape; a date before the last movement or after today; a reference used; a loan in an open lot or with an open exception; an instalment other than the next; an amount that is not interest plus capital | Each refused; the whole payment accepted | The guard's and the checks' messages (`AssociationCollectionsDatabaseTest`) | db |
| TC-ASO-069-11 | The database splits a payment by instalment, interest first | Loans with owed instalments | Splits that pay capital before interest, a younger instalment before an older one, more than is owed, or lose a cent | Each refused; the correct split accepted | `association_payment_split_check`'s messages; every cent accounted for per instalment (`AssociationCollectionsDatabaseTest`) | db |
| TC-ASO-069-12 | The database keeps the standing in agreement with the payments | A loan and its payments | A loan update that moves `payments_applied` by two, or sets a standing the live payments do not imply, or `PAGADO` with a balance, or a payment with no loan update at commit | Each refused; the whole move accepted | The loan guard's and the deferred agreement's messages; `PAGADO` exactly at zero balance and zero interest due (`AssociationCollectionsDatabaseTest`) | db |
| TC-ASO-069-13 | The database proves the plan after an extra payment | A loan after an extra payment | Revision rows that skip a number, change a date, break the chain of balances, a period's interest, the instalment kept or the end at zero; a payment of another kind with revision rows | Each refused; the correct revision accepted | `association_plan_revision_guard`'s messages; the original rows never change (`AssociationCollectionsDatabaseTest`) | db |
| TC-ASO-069-20 | Record a payment on screen | A loan `VIGENTE` | "Registrar pago": an instalment, then an extra payment | Screen | The form shows the planned amount and the split's preview; the loan's standing and plan change (`aso.payments.spec.ts`) | e2e |
| TC-ASO-069-21 | An instalment below the planned amount asks its reason; a recovery over the arrears is refused | A loan `VIGENTE` | "Registrar pago": 100.00 as an instalment, without then with the reason; a recovery of 999,999.00 | Screen | The reason field appears only below the planned amount; the server refuses the payment without it and the dialog says so; the payment is recorded with it; the recovery is refused with `ASO_PAYMENT_OVER_PLANNED` and nothing is written (`aso.payments.spec.ts`) | e2e |
| TC-ASO-069-15 | A closed month refuses the payment | A `VIGENTE` loan; the month of today closed | `POST` a payment of today | `409` | `JRN_PERIOD_CLOSED` with `params.month`; no payment written | api |

---
