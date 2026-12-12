### UC-PAY-023: Void a payment to SAT

**Goal:** A holder of `payment.void` other than its preparer undoes a posted payment to SAT, returning its withholdings to pending.

**Description:** Voids a `CONTABILIZADO` payment to SAT with a reason (1 to 500 characters): its entry is reversed on the entry's date, or today in the current month once that month is closed (BR-JRN-019); its withholdings return to `PENDIENTE_SAT`; it stays `ANULADO`, terminal, keeping its number and its reference. The preparer cannot void it (BR-APR-007). A bank reconciliation that matched the entry in a closed month does not stop it (conflict #14); an open one does (`TRE_ENTRY_RECONCILED`).

| Field | Value |
|---|---|
| Primary Actor | Finance manager |
| Trigger | "Anular" on a posted payment's page; writes the reason; confirms |

**Preconditions:** Permissions `payment.read` and `payment.void`; the payment is `CONTABILIZADO`.

**Postconditions (Success):** `ANULADO` with `void_reason`, `voided_at`, `voided_by`; the entry `VOIDED` with its reversal; the withholdings `PENDIENTE_SAT`; an `audit_event` `sat_payment.void` (INFO) and the ledger's `journal_entry.void`.

**Rules:** BR-PAY-027, BR-APR-007, BR-JRN-005, BR-JRN-019

**Prototype:** none.

**Lock order:** the payment, the withholdings in id order, then `Postings.voidFor`.

**Revision 14b stage 1** (2026-12-11, BR-TRE-018, decision 14 of the 14-rest list): the void releases the payment's BancaSAT reference in the bank reference registry (until then a voided payment kept it).

**Revision 14h** (2026-12-11, BR-PAY-030): A1.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Anular"; writes the reason; confirms |
| 2 | Web | Sends `POST /api/v1/sat-payments/{id}/void` with `{ "reason": "…" }` and `If-Match` |
| 3 | System | Validates the body; locks the payment; checks it is `CONTABILIZADO`, then the version |
| 4 | System | Checks the voider is not the preparer (E5); locks the withholdings |
| 5 | System | `Postings.voidFor` (the reversal's date by BR-JRN-019; the reconciliation holds, E6); sets `ANULADO`; sets the withholdings `PENDIENTE_SAT`; audit event |
| 6 | System | Answers `200` with the payment and the new `ETag` |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN` (`payment.void`). **E2: No reason** `VALIDATION_FAILED`. **E3: Wrong status** `PAY_SAT_PAYMENT_STATUS_INVALID` (409). **E4: Period** `JRN_PERIOD_CLOSED` (the current month closed too, BR-JRN-019). **E5: The preparer voids it** `JRN_VOID_BY_AUTHOR` (BR-APR-007; `params.document` `SAT_PAYMENT`). **E6: Matched in an open bank reconciliation** `TRE_ENTRY_RECONCILED` (BR-TRE-013). **E7: Stale or missing version, not found** [api]. **E8: Waited too long for a lock** [api] `SERVICE_UNAVAILABLE`.

#### Alternative Flows

**A1: Another tax (kind `IMPUESTO`)** (since slice 14h; BR-PAY-030): no withholding is locked or returned; the entry is reversed and the reference released as for every kind. Lock order: the payment, then `Postings.voidFor`.

#### API Endpoint

`POST /api/v1/sat-payments/{id}/void`: synchronous. **`If-Match` required.** Body `{ "reason": "…" }`.

**Sample Response** `200`, `ETag: "4"`: the payment `ANULADO` with `reversal`, `voidReason`.

**Error codes:** `VALIDATION_FAILED` (400), `PAY_SAT_PAYMENT_STATUS_INVALID` (409), `JRN_VOID_BY_AUTHOR` (422), `JRN_PERIOD_CLOSED` (409), `TRE_ENTRY_RECONCILED` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-023-01 | Void on screen | A posted payment to SAT by the spec | Another person voids it with a reason | "Anulado" | The withholdings show "Pendiente por enterar" | e2e |
| TC-PAY-023-02 | Voided, withholdings back | A posted payment of two withholdings | B voids | `200 ANULADO` | Reversal entry; withholdings `PENDIENTE_SAT` with no payment named; `sat_payment.void` event; a new payment can take them | api |
| TC-PAY-023-03 | The supplier payment is voided after | A supplier payment whose withholding is `PAGADA_SAT` | Void the supplier payment (`PAY_ISR_WITHHELD_PAID`); void the SAT payment; void the supplier payment | `409`; `200`; `200` | The withholding is `ANULADA` at the end (BR-PAY-028) | api |
| TC-PAY-023-04 | A closed month | The entry's month closed, the current month open | Void | `200`; the reversal dated today | | api |
| TC-PAY-023-05 | The preparer cannot | A posted payment prepared by A (an administrator) | A voids | `422 JRN_VOID_BY_AUTHOR` with `document` `SAT_PAYMENT` | The guard refuses it as the owner role too | api |
| TC-PAY-023-07 | Another tax voided (A1) | A posted IVA payment prepared by A | B voids; A voids another | `200 ANULADO` with the reversal; `422 JRN_VOID_BY_AUTHOR` | No withholding touched | api |
| TC-PAY-023-06 | Refusals | A pending payment; a voided one | Void each; no reason; as the treasurer; `If-Match: "0"` | `409`; `400`; `403`; `412` | Nothing changes after each | api |

---
