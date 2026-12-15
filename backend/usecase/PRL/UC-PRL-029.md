### UC-PRL-029: Void a run's payment

**Goal:** Treasury's error is undone: the payment's entry reversed, the run back to `CERRADA`.

**Description:** Slice 20e. **Revised by T-PRL P1 (built 2026-12-14; a consequence of UC-PRL-026, not a row of the approved list): the run returns to `CERRADA`, where its entry exists, and, with the entry's void, the payment's transfer reference is free again while its cheque numbers keep their claim (an own cheque keeps its number when voided, c-82 c, BR-TRE-018), so a new payment takes new cheque numbers.** By a holder of `payroll.void` other than the payment's recorder, with a reason; refused while its entry is matched in a closed reconciliation (`EntryVoidHolds`, BR-TRE-013).

| Field | Value |
|---|---|
| Primary Actor | Finance manager (`payroll.void`) |
| Trigger | "Anular pago" |

**Preconditions:** Permission `payroll.void`.

**Postconditions (Success):** The payment voided, its entry reversed; the run `CERRADA`; an `audit_event` `payroll_payment.void` (WARNING).

**Rules:** BR-PRL-033

**Implementation Status:** Built (slice 20e; revised by T-PRL P1, 2026-12-14; web: the button stays, the run returns to "Cerrada"): the run returns to `CERRADA`; the transfer's bank reference is released (`BankReferences.release(document, kind, actor)`, a kind-scoped release added to treasury's api) and the cheques' numbers stay claimed. `PayrollPaymentService`; TC-PRL-029-01, TC-PRL-029-02.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/runs/{id}/payment/void` with `If-Match` and `{reason}` |
| 2 | System | Locks the period, then the run (it must be `PAGADA`); refuses the payment's recorder; `Postings.voidFor` reverses the entry; the payment `ANULADO` and the run back to `CERRADA`, which may be paid again |
| 3 | System | `200` with the run (its `payments` list both), `ETag` its version |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` |

**E2: The recorder, reconciled** (at Step 2) `JRN_VOID_BY_AUTHOR`, `TRE_ENTRY_RECONCILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` `JRN_VOID_BY_AUTHOR` (the registry's status), `409` `TRE_ENTRY_RECONCILED` |

#### API Endpoint

`POST /api/v1/payroll/runs/{id}/payment/void`: synchronous. **`If-Match` required.**

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `JRN_VOID_BY_AUTHOR` (403), `TRE_ENTRY_RECONCILED` (409), `PRL_RUN_STATUS_INVALID` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-029-01 | Voided | A paid run | Void by another person | `200` | `CERRADA`; the entry reversed; the transfer reference free again, the cheque numbers still claimed | api |
| TC-PRL-029-02 | Paid again after the void | A voided payment with two cheques | Pay with the same transfer reference and the same cheque numbers; then with new cheque numbers | `409`, `201` | `TRE_REFERENCE_DUPLICATE` for the cheque numbers; the transfer reference accepted; both payments listed with their cheques | api |

---
