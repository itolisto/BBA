### UC-PRL-029: Void a run's payment

**Goal:** Treasury's error is undone: the payment's entry reversed, the run back to `CERRADA`.

**Description:** Slice 20e. **Revised by T-PRL P1 (built 2026-12-14; a consequence of UC-PRL-026, not a row of the approved list): the run returns to `CERRADA`, where its entry exists, and, with the entry's void, the payment's transfer reference is free again while its cheque numbers keep their claim (an own cheque keeps its number when voided, c-82 c, BR-TRE-018), so a new payment takes new cheque numbers.** By a holder of `payroll.void` other than the payment's recorder, with a reason; refused while its entry is matched in a closed reconciliation (`EntryVoidHolds`, BR-TRE-013).

**The advance's payment (T-PRL P2, R-44; designed 2026-12-14, not built; BR-PRL-021, BR-PRL-033).** The payment of an `ANTICIPO` run (UC-PRL-026) is voided in the same way, and its run returns to `APROBADA`, not `CERRADA`; it is **refused while a live settlement nets it** (`PRL_ADVANCE_SETTLED`, E3): the month's `ORDINARIA` run of the frequency `MENSUAL_ANTICIPO` on `MES`, in any status but `ANULADA` and `DESCARTADA`, that holds the advance as `ANTICIPO_APLICADO`. The settlement is voided or discarded first. Lock order: P1's (the period, the run, the entry, the payment), then the settlement `FOR SHARE`.

| Field | Value |
|---|---|
| Primary Actor | Finance manager (`payroll.void`) |
| Trigger | "Anular pago" |

**Preconditions:** Permission `payroll.void`.

**Postconditions (Success):** The payment voided, its entry reversed; the run `CERRADA`; an `audit_event` `payroll_payment.void` (WARNING).

**Rules:** BR-PRL-033, BR-PRL-021

**Implementation Status:** The advance's void: backend built 2026-12-14 (T-PRL P2; web built 2026-12-15, stage 3: "Anular pago" on a paid advance, with the message of the advance and `PRL_ADVANCE_SETTLED` said in the dialog; TC-PRL-029-05): the run returns to `APROBADA`, refused with `PRL_ADVANCE_SETTLED` while a live settlement nets it (read after the payment's own update, the settlement `FOR SHARE`); TC-PRL-029-03 and -04. Built (slice 20e; revised by T-PRL P1, 2026-12-14; web: the button stays, the run returns to "Cerrada"): the run returns to `CERRADA`; the transfer's bank reference is released (`BankReferences.release(document, kind, actor)`, a kind-scoped release added to treasury's api) and the cheques' numbers stay claimed. `PayrollPaymentService`; TC-PRL-029-01, TC-PRL-029-02.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/runs/{id}/payment/void` with `If-Match` and `{reason}` |
| 2 | System | Locks the period, then the run (it must be `PAGADA`); for an `ANTICIPO` run reads the month's settlement `FOR SHARE` last; refuses the payment's recorder; `Postings.voidFor` reverses the entry; the payment `ANULADO` and the run back to `CERRADA` (an `ANTICIPO` run, to `APROBADA`), which may be paid again |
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

**E3: A live settlement nets the advance** (at Step 2) `PRL_ADVANCE_SETTLED` (BR-PRL-021)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The run is an `ANTICIPO` whose month has a live settlement: `409`, `params.run` (the settlement's id); nothing written (T-PRL P2) |

#### API Endpoint

`POST /api/v1/payroll/runs/{id}/payment/void`: synchronous. **`If-Match` required.**

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `JRN_VOID_BY_AUTHOR` (403), `TRE_ENTRY_RECONCILED` (409), `PRL_RUN_STATUS_INVALID` (409), `PRL_ADVANCE_SETTLED` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-029-01 | Voided | A paid run | Void by another person | `200` | `CERRADA`; the entry reversed; the transfer reference free again, the cheque numbers still claimed | api |
| TC-PRL-029-02 | Paid again after the void | A voided payment with two cheques | Pay with the same transfer reference and the same cheque numbers; then with new cheque numbers | `409`, `201` | `TRE_REFERENCE_DUPLICATE` for the cheque numbers; the transfer reference accepted; both payments listed with their cheques | api |
| TC-PRL-029-03 | An advance's payment voided (T-PRL P2) | A paid `ANTICIPO` run with no settlement | Void by another person | `200` | The run `APROBADA`; the EG reversed; the transfer reference free, the cheque numbers still claimed; paid again with new cheque numbers | api |
| TC-PRL-029-04 | Refused while a settlement nets it (T-PRL P2) | A paid advance and a live settlement `BORRADOR` of its month | Void the payment; void the settlement; void the payment again | `409`, `200`, `200` | `PRL_ADVANCE_SETTLED` with `params.run`; nothing changes by the first; the settlement `ANULADO` or `DESCARTADO` frees the void | api |
| TC-PRL-029-05 | The advance's payment void refused, on screen (T-PRL P2) | A paid advance and a draft settlement of its month | "Anular pago" with a reason | The dialog says the settlement nets it | `PRL_ADVANCE_SETTLED`; the run stays `PAGADA` | e2e |

---
