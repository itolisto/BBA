### UC-PAY-010: Void a supplier payment

**Goal:** A finance manager cancels a posted payment made by mistake, without erasing it.

**Description:** Voids a `CONTABILIZADO` payment with a reason (BR-PAY-019). In one transaction: reverses its entry through `ledger.api.Postings.voidFor` (BR-JRN-014), dated like the entry, so a closed period refuses the void (BR-JRN-005); raises its invoices' balances and the supplier's balance back by its amounts. The payment stays listed as `ANULADO` with its number (BR-NUM-002) and its cheque number (BR-PAY-016); the bank account keeps its movements. Later payments of the same invoices do not limit it. A pending payment is rejected instead (UC-PAY-011).

| Field | Value |
|---|---|
| Primary Actor | Finance manager |
| Trigger | "Anular pago" on a posted payment's page, writes the reason and confirms |

**Preconditions:** Permissions `payment.read` and `payment.void`. The user did not prepare the payment (BR-APR-007; its approver may void it). The payment is `CONTABILIZADO`. The period of its date is open.

**Postconditions (Success):** The payment `ANULADO` with `void_reason`, `voided_at`, `voided_by`, its `version` one higher; its entry `VOIDED` with a reversal `RV` (UC-JRN-004's postconditions); each invoice's balance higher by its amount; `supplier_balance` higher by the total; an `audit_event` `supplier_payment.void` (INFO) with the number, the reason and the reversal's number, and the ledger's `journal_entry.void` and `journal_entry.post`.

**Rules:** BR-PAY-019, BR-JRN-004, BR-JRN-005, BR-JRN-014, BR-NUM-002, BR-APR-005, BR-APR-007, BR-TRE-013, BR-PAY-045

**Prototype:** none: the prototype voids no payment (`anularPartida` L758-774 is not wired to payments).

**Lock order:** the payment `FOR NO KEY UPDATE` → its invoices in id order → the supplier → (since slice 14c-1) its advances in id order → `Postings.voidFor` ("Entities", "The payments' lock order").

**Revision 14c-1** (2026-12-11; BR-PAY-045, BR-PAY-019 as revised): the void puts each advance its `ANTICIPO` lines paid back to `PENDIENTE_PAGO`, keeping the account it lives on, so a new payment of it debits the same account. Each must still be `PAGADO` (E12). Since stage b the void is refused while a posted invoice applies an advance it paid (E13, `PAY_ADVANCE_IN_USE`); stage c adds a live refund.

**Revision 14b stage 1** (2026-12-11, BR-TRE-018, c-82 c): the void releases an `ACH` or `ELECTRONICO` payment's reference in the bank reference registry, so another document may use it; a voided cheque keeps its number (BR-PAY-016).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Anular pago"; the dialog names the payment and its entry, says the entry will be reversed and the invoices' balances restored, and that the payment stays visible as annulled; asks for the reason (required, up to 500 characters). The user writes it and confirms |
| 2 | Web | Sends `POST /api/v1/supplier-payments/{id}/void` with `{ "reason": "…" }` and `If-Match: "<version>"` |
| 3 | System | Validates the body (`reason` 1 to 500 after trimming) |
| 4 | System | In one transaction: locks the payment `FOR NO KEY UPDATE` by its id; checks the user did not prepare it (E9), that it is `CONTABILIZADO`, then the version; locks its invoices in id order and the supplier (`Suppliers.lock`); reverses the entry through `Postings.voidFor(SUPPLIER_PAYMENT, id, reason)` (the period shared and open, the next `RV` number, the reversal on the entry's date, UC-JRN-004 step 5); sets the payment `ANULADO` with the reason, who and when, raising its version (the balance trigger raises `supplier_balance`); inserts the `audit_event` |
| 5 | System | Answers `200` with the payment and the new `ETag` |
| 6 | Web | Shows "Se anuló el pago." and the page in its new state |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `payment.void` |
| 2 | Web | A user without it sees no "Anular pago" |

**E2: Not found** (at Step 4) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `404` for an unknown id, another tenant's, or not a UUID |

**E3: Not posted** (at Step 4) `PAY_PAYMENT_STATUS_INVALID` (BR-PAY-019)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The payment is pending (it is rejected instead), rejected or already voided, also when two voids run at once and the other got there first. Answers `409` with `params.status`; nothing changes |

**E4: Period closed** (at Step 4) `JRN_PERIOD_CLOSED` (BR-JRN-004, BR-JRN-005, BR-PAY-019)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The period of the payment's date is closed. Answers `409` with `year` and `month`; nothing changes and no number is taken Since slice 13b the entry's closed month alone no longer refuses: the reversal is dated today in the current month (UC-JRN-004 A4, BR-JRN-019); `JRN_PERIOD_CLOSED` then names the current month, closed too. |
| 2 | Web | Says the period is closed |

**E5: No reason** (at Step 3) [api] `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A missing, `null` or blank `reason`: `REQUIRED`; over 500: `TOO_LONG`; any other field: `UNKNOWN_FIELD`. Answers `400` |
| 2 | Web | The dialog keeps the confirm button disabled until there is a reason |

**E6: Stale version** (at Step 4) `VERSION_CONFLICT`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The version does not match and the payment is still `CONTABILIZADO`. Answers `412` with `params.current` |
| 2 | Web | Reloads the payment |

**E7: Missing `If-Match`** (at Step 3) [api] `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `428` |

**E8: Waited too long for a lock** (at Step 4) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A close of the period, or another writer of an invoice or the supplier, holds it past the lock timeout: `503` with `Retry-After: 1`; nothing changes |

**E9: The preparer voids it** (at Step 4) `JRN_VOID_BY_AUTHOR` (BR-APR-007), the user's decision 2026-11-25

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The user prepared the payment (`created_by`, the round's submitter); its approver, who posted its entry, may void it, administrator included. Answers `422` with `params.document` `SUPPLIER_PAYMENT`; nothing changes. The database refuses it too (`supplier_payment_guard: `voided_by` equal to `created_by``) |
| 2 | Web | For its preparer, the payment's page shows "Anular pago" disabled with "Usted preparó este pago: debe anularlo otra persona." (UC-PAY-007) |

**E10: Matched in a closed bank reconciliation** (at Step 4) `TRE_ENTRY_RECONCILED` (BR-TRE-013), built with increment 10a (2026-11-26)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The payment's bank line is matched in a `CERRADO` bank reconciliation: `Postings.voidFor` asks treasury's `ledger.api.EntryVoidHolds` after locking the entry, and treasury refuses. Tested under UC-TRE-013 (TC-TRE-013-09). Answers `409` with `params.year` and `params.month`, and `params.bankAccountId` and `params.statementId` only for a holder of `bank.read` (the user's rule "bank detail only with bank.read", fix round of 10a); nothing changes and no number is taken. The database refuses it too (treasury's guard on `journal_entry`). A match in an `ABIERTO` reconciliation does not stop the void (the match then names a voided entry, UC-TRE-011 A2). Since slice 13b (BR-TRE-013 as revised by conflict #14, the user 2026-12-08) it refuses only while the reversal would fall on or before that statement's month end: a void across the entry's closed month is dated today (BR-JRN-019), so a closed statement of a month before it keeps its match and the void goes through, the reversal an unmatched book item of its own month (TC-TRE-013-18) |
| 2 | Web | Says the bank reconciliation of that month must be reopened first (UC-TRE-024, by a holder of `bank.approve`) |

**E12: An advance no longer paid by it** (at Step 4, since slice 14c-1) `PAY_ADVANCE_STATUS_INVALID` (409) (BR-PAY-045)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An advance the payment paid is not `PAGADO` under its lock (a state the database's checks keep from arising): answers `409` with `params.status` and `params.advance`; nothing changes |

**E13: An invoice applies the advance, or a refund returns part of it** (at Step 4, after E12, since slice 14c-1 stages b and c) `PAY_ADVANCE_IN_USE` (409) (BR-PAY-045, BR-PAY-032, BR-PAY-031)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A posted invoice applies an advance the payment paid, read under the advance's lock: `409` with `params.advance` and `params.document` (the invoice's number, the first by number); nothing changes. The invoice is voided (UC-PAY-004) first. Since stage c, with no such invoice, a live refund of the advance (`CONTABILIZADO`) holds it the same way, `params.document` its `RAN` number, the first by number; the refund is voided (UC-PAY-034) first, and the database refuses the payment's void while a live refund names it (`advance_agrees`). A waiting invoice that names it holds nothing (it applies at its posting, which then answers UC-PAY-012 E10 `PAY_ADVANCE_STATUS_INVALID`); the database refuses the advance's way back to `PENDIENTE_PAGO` while a posted invoice applies it (`advance_agrees`) |

#### Alternative Flows

**A1: The user cancels** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Chooses "Cancelar". Nothing is sent |

**A2: An invoice paid again since** (at Step 4) (BR-PAY-019)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A later payment of the same invoice does not stop the void: the invoice's balance rises by this payment's amount and stays at most its total, since the posted and pending amounts never exceeded it (BR-PAY-013) |

#### API Endpoint

`POST /api/v1/supplier-payments/{id}/void`: synchronous. **`If-Match` required.** `Idempotency-Key` not used: the version guards it (a repeat finds the payment `ANULADO`). Body `{ "reason": "…" }` (1 to 500 characters).

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "2"`

```json
{ "reason": "Se pagó desde la cuenta bancaria equivocada; se prepara de nuevo." }
```

**Sample Response** `200`, `ETag: "3"`: the payment with `"status": "ANULADO"`, `voidReason`, `voidedAt`, `voidedBy`, `entry.status` `VOIDED`, `reversal` `{ "number": "RV-2026-000009" }`, and its `lines` with each invoice's `balance` raised back.

**Error codes:** `TRE_ENTRY_RECONCILED` (409, 10a), `PAY_PAYMENT_STATUS_INVALID` (409), `PAY_ADVANCE_STATUS_INVALID` (409, slice 14c-1), `PAY_ADVANCE_IN_USE` (409, slice 14c-1 stage b), `JRN_VOID_BY_AUTHOR` (422), `JRN_PERIOD_CLOSED` (409), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `SERVICE_UNAVAILABLE` (503), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-010-01 | Void on screen | A payment the spec prepares as the treasurer and approves as the administrator | The finance manager: "Anular pago", a reason, confirm | The notice; the page reads "Anulado" with the reason and the reversal's number | The invoice's balance is back to its total on its page; the treasurer sees no "Anular pago"; in `finally` the invoice is voided | e2e |
| TC-PAY-010-02 | Void reverses everything (UC-PAY-001) | A posted payment of two invoices (849 600) | Void it | `200`, `ETag: "3"` | The entry `VOIDED` with a reversal `RV` on its date whose lines mirror it; `ANULADO`, `voidReason`, `voidedBy`; UC-PAY-001: both invoices back to their balances before, the first in `open=true` again; `supplier_balance` 849600 higher; the bank account keeps `hasMovements` | api |
| TC-PAY-010-03 | A posted payment stops the invoice's void, a voided one does not (UC-PAY-004 E4) | An invoice of 649 600 with a posted payment of 300 000 | The finance manager voids the invoice; voids the payment; voids the invoice again | `409 PAY_INVOICE_PAID` with `balance` 349600 and `total` 649600; `200`; `200` `ANULADA` | As the owner role, setting the invoice `ANULADA` while the payment is posted is refused at commit | api |
| TC-PAY-010-04 | Closed period, not posted, two at once | A posted payment in a closed period, with the current month closed too (since slice 13b: refused for the current month, then `200` once it reopens, the reversal dated today, BR-JRN-019); a pending one; a rejected one; a voided one; a posted one voided by two requests at once | `POST` each | `409 JRN_PERIOD_CLOSED` (no number taken); `409 PAY_PAYMENT_STATUS_INVALID` with `status` `PENDIENTE_APROBACION`, `RECHAZADO`, `ANULADO`; one `200` and one `409 PAY_PAYMENT_STATUS_INVALID` or `412` | One reversal only; `supplier_balance` raised once | api |
| TC-PAY-010-05 | Body and versions | A posted payment at version 2 | No reason; `"   "`; 501 characters; an extra field; `If-Match: "1"`; no header | `400` (`REQUIRED`, `REQUIRED`, `TOO_LONG`, `UNKNOWN_FIELD`); `412` with `current` 2; `428` | Payment unchanged | api |
| TC-PAY-010-06 | Tenant isolation and no permission | A posted payment of tenant A | `POST` as a user of B with `payment.void`; as the treasurer (no `payment.void`) | `404 RESOURCE_NOT_FOUND`; `403 AUTH_FORBIDDEN` with `payment.void` | Nothing changes | api |
| TC-PAY-010-07 | The supplier's balance matches its invoices and payments (C-004, UC-PAY-005) | Three suppliers with invoices | Prepare payments across them; approve two (one in a burst with an invoice of the same supplier); reject one; void one; record one more invoice | Each `201` or `200` | After each step `supplier_balance` of each equals its live invoices' totals less its posted payments' totals; `supplier_balance_drift()` returns nothing; UC-PAY-005 at today totals each supplier at its stored balance; the application role cannot update the row | api |
| TC-PAY-010-08 | The aging at a past date subtracts the payments that counted then (UC-PAY-005, BR-PAY-007) | The test clock at D + 20; an invoice of 100 000 due on D; a payment of 40 000 dated D + 5, posted; one of 10 000 dated D + 10, posted and voided on D + 20; one of 20 000 dated D + 3, pending; a second invoice of the supplier paid in full on D + 2 | `GET /payables?asOf=` D + 4, D + 5, D + 12, D + 20 | Balances 100 000, 60 000, 50 000, 60 000 | The pending payment never counts; the voided one counts at D + 12 (voided after it), not at D + 20; the paid invoice is not counted in `invoiceCount` from D + 2 | api |
| TC-PAY-010-09 | Audit event | A posted payment | Void it | `200` | One `audit_event` `supplier_payment.void` INFO with `number`, the reason and the reversal's number; `before` and `after` status; the ledger's `journal_entry.void` and `journal_entry.post` | api |
| TC-PAY-010-10 | The preparer cannot void it, the approver can (E9, BR-APR-007) | A payment prepared by a person holding `payment.prepare` and `payment.void`, approved by the finance manager | The preparer voids it; then the finance manager | `422 JRN_VOID_BY_AUTHOR` with `document` `SUPPLIER_PAYMENT`; then `200` | After the refusal the payment `CONTABILIZADO`, its entry `POSTED`, the invoice's balance 0, no `supplier_payment.void`; after the void the balance back | api |
| TC-PAY-010-11 | The database refuses the preparer's void (BR-APR-007) | A posted payment | As the owner role, the void's `UPDATE` (`ANULADO`, reason, time, version + 1) with `voided_by` = `created_by`; the same with another user id | The first refused naming BR-APR-007; the second gets past the guard (rolled back) | `supplier_payment_guard` | api |
| TC-PAY-010-12 | The void turns the withholding `ANULADA` (BR-PAY-005; slice 14a) | A posted payment with an ISR line | Void it; pay the invoice again | `200`; the withholding `ANULADA`, the invoice's balance whole again | The second payment withholds anew: the invoice's rows read `ANULADA`, `PENDIENTE_SAT` | api |
| TC-PAY-010-13 | The void is refused while a withholding is in a payment to SAT (E11, BR-PAY-028) | A posted payment with an ISR line whose withholding is in a pending, then in a posted payment to SAT | Void the supplier payment each time | `409 PAY_ISR_WITHHELD_PAID` with `params.satPayment` (the `PSA` number) and `params.status` (`EN_PAGO_SAT`, then `PAGADA_SAT`) | The payment stays `CONTABILIZADO`, the withholding unchanged | api |
| TC-PAY-010-14 | The void goes through once the payment to SAT is rejected | The same, the payment to SAT rejected | Void the supplier payment | `200`; the withholding `ANULADA` | | api |
| TC-PAY-010-15 | The void frees an electronic reference, not a cheque's number (slice 14b) | A posted `ACH` payment `ACH-55` and a posted cheque `901` from one bank account | Void both; prepare `ACH` `ACH-55` and a cheque `901` from the account | `200` twice; `201`; `409 PAY_CHEQUE_DUPLICATE` | The first payment's registry row released with `released_by` | api |
| TC-PAY-010-16 | The void gives the advance back, its account kept (slice 14c-1) | A posted payment of an advance; then the role `ADVANCES` moved to another account | Void it; pay the advance again | `200`, `201`, `200` | The advance `PENDIENTE_PAGO` with balance 0 and its account 112040105; the second entry debits 112040105, not the role's new account; the advance `PAGADO`; C-004 without drift | api |
| TC-PAY-010-17 | The database keeps a payment's advance lines and amounts (BR-PAY-045) | A prepared payment of an advance | As the owner role: change its `bank_amount`; insert an `ANTICIPO` line with ISR; one naming an invoice and an advance | Each refused | `bank_amount` unchanged | api |
| TC-PAY-010-18 | No void of an advance's payment while an invoice applies it (E13) | An advance paid; an invoice applying 100 000 of it | Void the payment; void the invoice, then the payment | `409 PAY_ADVANCE_IN_USE` with the advance and the invoice's numbers; `200`, `200` | The payment stays `CONTABILIZADO` while refused; the advance `PENDIENTE_PAGO` at the end; no drift | api |
| TC-PAY-010-19 | No void of the payment that paid an advance a live refund returns (E13, revision 14c-1 stage c, BR-PAY-031) | A refund of 30 000 | Void the payment; void the refund; void the payment | `409 PAY_ADVANCE_IN_USE` naming the refund; `200`; `200` | The advance `PENDIENTE_PAGO` again | api |
