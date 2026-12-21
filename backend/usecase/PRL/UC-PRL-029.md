### UC-PRL-029: Void a lot's payment

**Goal:** Treasury's error is undone: the payment's entry reversed, the run back to `CERRADA`.

**Description:** Slice 20e. **Revised by T-PRL P1 (built 2026-12-14; a consequence of UC-PRL-026, not a row of the approved list): the run returns to `CERRADA`, where its entry exists, and, with the entry's void, the payment's transfer reference is free again while its cheque numbers keep their claim (an own cheque keeps its number when voided, c-82 c, BR-TRE-018), so a new payment takes new cheque numbers.** By a holder of `payroll.void` other than the payment's recorder, with a reason; refused while its entry is matched in a closed reconciliation (`EntryVoidHolds`, BR-TRE-013).

**The advance's payment (T-PRL P2, R-44; built 2026-12-14; BR-PRL-021, BR-PRL-033).** The payment of an `ANTICIPO` run (UC-PRL-026) is voided in the same way, and its run returns to `APROBADA`, not `CERRADA`; it is **refused while a live settlement nets it** (`PRL_ADVANCE_SETTLED`, E3): the month's `ORDINARIA` run of the frequency `MENSUAL_ANTICIPO` on `MES`, in any status but `ANULADA` and `DESCARTADA`, that holds the advance as `ANTICIPO_APLICADO`. The settlement is voided or discarded first. Lock order: P1's (the period, the run, the entry, the payment), then the settlement `FOR SHARE`.

**T-PRL-RUN RUN-1 (2026-12-19; V338:Q5).** The payment voided is **a lot's**: `POST /api/v1/payroll/runs/{id}/payment/void?lotId=` (the lot is `PAGADO`; a legacy run has none and is voided as above). In one transaction, in this order: the period, the run, the lot, the entries (`Postings.voidFor` on **both** documents: NOM of the payment, PROV of the lot; `JRN_VOID_BY_AUTHOR`, `TRE_ENTRY_RECONCILED`), `payroll.api.SalaryAdvances.unsettle(NOM's entry id, actor)`, the payment `ANULADO`, the loans' balances restored and the applications freed for the lot's employees (BR-PRL-046, BR-PRL-036), then the lot back to `POR_PAGAR` and the run back to `APROBADA`. It is refused **while a later lot of the run exists** (`PRL_LOT_LATER_EXISTS`), so complementary lots are voided in reverse order. The transfer's reference is free again, the cheque numbers stay claimed. A re-payment posts NOM on the new payment and PROV again on the lot: the voided entries do not count as live (`journal_entry_document_uq` is partial on `POSTED`). The payment's recorder is barred (BR-APR-007).

**T-PRL-RUN RUN-2 (BR-PRL-056).** The advance's void is also refused (`PRL_ADVANCE_SETTLED`, E3) while a live settlement of a **later** month nets part of it as a carried balance; `params.run` is that settlement. The void keeps the cut's bank on the run (BR-PRL-055).

| Field | Value |
|---|---|
| Primary Actor | Finance manager (`payroll.void`) |
| Trigger | "Anular pago" |

**Preconditions:** Permission `payroll.void`.

**Postconditions (Success):** The payment voided, its entry reversed; the run `CERRADA`; an `audit_event` `payroll_payment.void` (WARNING).

**Rules:** BR-PRL-033, BR-PRL-021, BR-PRL-051, BR-PRL-056, BR-PRL-055, BR-PRL-059

**Revised by T-PRL-RUN RUN-4 (built 2026-12-20, backend):** the void of the lot's payment calls `SalaryAdvances.unsettle(entryId, actor)`.

**Implementation Status:** Built (T-PRL-RUN RUN-1, 2026-12-19; backend and web): the lot's void; TC-PRL-029-06..11 (the void leaves no live entry, 11). Before RUN-1: The advance's void: backend built 2026-12-14 (T-PRL P2; web built 2026-12-15, stage 3: "Anular pago" on a paid advance, with the message of the advance and `PRL_ADVANCE_SETTLED` said in the dialog; TC-PRL-029-05): the run returns to `APROBADA`, refused with `PRL_ADVANCE_SETTLED` while a live settlement nets it (read after the payment's own update, the settlement `FOR SHARE`); TC-PRL-029-03 and -04. Built (slice 20e; revised by T-PRL P1, 2026-12-14; web: the button stays, the run returns to "Cerrada"): the run returns to `CERRADA`; the transfer's bank reference is released (`BankReferences.release(document, kind, actor)`, a kind-scoped release added to treasury's api) and the cheques' numbers stay claimed. `PayrollPaymentService`; TC-PRL-029-01, TC-PRL-029-02.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/runs/{id}/payment/void` with `If-Match` and `{reason}` |
| 2 | System | Locks the period, then the run (`PAGADA`, or `APROBADA` with the lot `PAGADO`: RUN-1) and the lot; for an `ANTICIPO` run reads the month's settlement `FOR SHARE` last; refuses the payment's recorder; `Postings.voidFor` reverses the entry; the payment `ANULADO` and the run back to `CERRADA` (an `ANTICIPO` run, to `APROBADA`), which may be paid again |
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

**E6: A later lot exists, the lot is not paid** (at Step 2) `PRL_LOT_LATER_EXISTS`, `PRL_LOT_STATUS_INVALID` (BR-PRL-033)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A later lot (a higher `sequence`) of the run is live: `409` `PRL_LOT_LATER_EXISTS`, `params.lot`; the lot is not `PAGADO`: `409` `PRL_LOT_STATUS_INVALID`, `params.status`; nothing written |

#### API Endpoint

`POST /api/v1/payroll/runs/{id}/payment/void`: synchronous. **`If-Match` required.** Query `lotId` (required for a run with lots).

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `JRN_VOID_BY_AUTHOR` (403), `TRE_ENTRY_RECONCILED` (409), `PRL_RUN_STATUS_INVALID` (409), `PRL_ADVANCE_SETTLED` (409), `PRL_LOT_LATER_EXISTS` (409), `PRL_LOT_STATUS_INVALID` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-029-01 | Voided | A paid run | Void by another person | `200` | `CERRADA`; the entry reversed; the transfer reference free again, the cheque numbers still claimed | api |
| TC-PRL-029-02 | Paid again after the void | A voided payment with two cheques | Pay with the same transfer reference and the same cheque numbers; then with new cheque numbers | `409`, `201` | `TRE_REFERENCE_DUPLICATE` for the cheque numbers; the transfer reference accepted; both payments listed with their cheques | api |
| TC-PRL-029-03 | An advance's payment voided (T-PRL P2) | A paid `ANTICIPO` run with no settlement | Void by another person | `200` | The run `APROBADA`; the EG reversed; the transfer reference free, the cheque numbers still claimed; paid again with new cheque numbers | api |
| TC-PRL-029-04 | Refused while a settlement nets it (T-PRL P2) | A paid advance and a live settlement `BORRADOR` of its month | Void the payment; void the settlement; void the payment again | `409`, `200`, `200` | `PRL_ADVANCE_SETTLED` with `params.run`; nothing changes by the first; the settlement `ANULADO` or `DESCARTADO` frees the void | api |
| TC-PRL-029-05 | The advance's payment void refused, on screen (T-PRL P2) | A paid advance and a draft settlement of its month | "Anular pago" with a reason | The dialog says the settlement nets it | `PRL_ADVANCE_SETTLED`; the run stays `PAGADA` | e2e |
| TC-PRL-029-06 | A lot's void restores what the payment moved | A paid lot that lowered a loan and netted an application | Void the payment by another person | `200` | NOM and PROV reversed; the loan's balance and the application as before; `SalaryAdvances.unsettle` called; the lot `POR_PAGAR`; the run `APROBADA` | api |
| TC-PRL-029-07 | Paid again | The voided lot | Pay it again | `201` | NOM on the new payment and PROV posted again on the lot (the voided one does not count); the transfer reference accepted, new cheque numbers needed | api |
| TC-PRL-029-08 | Not while a later lot exists | A complementary lot paid after the first lot | Void the first lot's payment; void the complementary lot's first | `409`, `200` | `PRL_LOT_LATER_EXISTS` with `params.lot` the complementary lot's number; then the first lot's void succeeds | api |
| TC-PRL-029-09 | The recorder, reconciled | The payment's recorder; a payment matched in a closed reconciliation | Void each | `422`, `409` | `JRN_VOID_BY_AUTHOR`; `TRE_ENTRY_RECONCILED`; nothing changed | api |
| TC-PRL-029-10 | On screen | Gerencia opens a paid lot | "Anular pago" | The lot reads "Por pagar" and the run "Autorizada" | | e2e |
| TC-PRL-029-11 | The void leaves no live entry | A lot paid | Void its payment; pay it again | `200`; `201` | NOM and PROV `VOIDED`, no `POSTED` entry of the lot; the lot `POR_PAGAR`; then one live NOM and one live PROV | api |
| TC-PRL-029-12 | A run closed under the old flow | A run `CERRADA` with its one PL and no lot (the flow before RUN-1), paid by transfer and cheque | Void its payment with no `lotId`; ask again; pay it again | `200` and the run `CERRADA` with its EG voided; `409` `PRL_RUN_STATUS_INVALID`; `201` | Never an internal error; the legacy path of `PayrollPaymentService` stands | api |
| TC-PRL-029-13 | The database refuses the void of an advance a later settlement nets as a carried balance (T-PRL-RUN RUN-2) | A paid advance of November netted in part, December's settlement `BORRADOR` netting its carried balance, November's settlement voided | The owner role voids the payment and returns the run to `APROBADA` | Refused | The guard says a live settlement of a later month nets part of the advance (BR-PRL-056); with December's settlement discarded the void passes | api |
| TC-PRL-029-14 | A void and a settlement's preparation race for the advance (T-PRL-RUN RUN-2) | A paid advance of November, December's period validated | The preparation of December's settlement holds the advance `FOR SHARE` while the void of the advance's payment arrives; in a second run the void holds it and the preparation arrives | `201` and `409` `PRL_ADVANCE_SETTLED`; then `200` and `201` | The void waits for the preparation and is refused once the settlement is committed; in the other order the preparation reads the advance as voided and nets no carried balance | api |
| TC-PRL-029-15 | The database lets the void pass when no live settlement nets the advance (T-PRL-RUN RUN-2) | (a) a later settlement made before the advance was paid; (b) a later settlement netting another employee's balance, the advance holding no line of that employee; (c) the advance's own month's settlement discarded | The owner role voids the payment and returns the run to `APROBADA` | Passes | The guard of the later months and the one of the month's own settlement (TC-PRL-029-04, which refuses while that settlement is live) read live settlements only and the employees of the advance only; a case that nets the advance (b, October's) is still refused | api |
| TC-PRL-029-16 | Runs paid before the migration are voided after it (T-PRL-RUN RUN-2) | The schema of `V20261219060600` holding a paid advance and its paid settlement netting it, migrated to the latest | The advance's payment is voided first, then the settlement's payment, the settlement and the advance's payment | The first is refused with the guard's message; the others pass; no internal error | Every guard restated by the migration answers on rows with no cut, no seal and no revision | api |

---
