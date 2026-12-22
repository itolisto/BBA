### UC-PAY-034: Void an advance's refund

**Goal:** A refund recorded by mistake is undone: its entry reversed, the advance's balance given back, its reference and its line freed.

**Description:** Designed and built with slice 14c-1 stage c (2026-12-11; BR-PAY-031, BR-APR-007, BR-JRN-019, BR-TRE-013, BR-TRE-016, BR-TRE-018). Another person than its recorder voids it; the reversal is dated on the entry's date while its month is open, else today (BR-JRN-019). A refund matched in a closed reconciliation is refused (`TRE_ENTRY_RECONCILED`). `ANULADO` is terminal.

| Field | Value |
|---|---|
| Primary Actor | Finance manager or accountant |
| Trigger | "Anular reintegro" on the refund (stage d) |

**Preconditions:** Permission `advance_refund.void`; not the refund's recorder.

**Postconditions (Success):** The refund `ANULADO` with its reason, who and when; its entry `VOIDED` with its reversal; the line's claim released (the match stays, UC-TRE-011 A2); the deposit reference released; one `audit_event` `advance_refund.void` (CRITICAL).

**Rules:** BR-PAY-031, BR-APR-007, BR-JRN-019, BR-TRE-013, BR-TRE-016, BR-TRE-018, BR-APR-005

**Prototype:** As UC-PAY-031.

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Anular reintegro", types the reason and confirms the question "¿Anular el reintegro …?" |
| 2 | Web | Sends `POST /api/v1/advance-refunds/{id}/void` with `{ "reason": "…" }` and `If-Match` |
| 3 | System | Validates the body (`reason` 1 to 500 characters, one line); locks the refund `FOR NO KEY UPDATE` (E2); refuses its recorder (E4); checks it `CONTABILIZADO` (E3) at the version sent (E5) |
| 4 | System | Locks the advance `FOR NO KEY UPDATE`; reverses the entry (`Postings.voidFor`, E6); releases the line's claim when it was recorded from one (`StatementPostings.release`); releases the deposit reference (`BankReferences.release`) |
| 5 | System | Sets the refund `ANULADO` with the reason, who and when, the version one up; inserts the `audit_event` `advance_refund.void` (CRITICAL); answers `200` with the refund and `ETag` |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN` (BR-APR-005) (`advance_refund.void`).

**E2: Not found** `RESOURCE_NOT_FOUND` (404); an invalid body [api] `VALIDATION_FAILED`.

**E3: Already voided** `PAY_REFUND_STATUS_INVALID` (409) with `params.status` (BR-PAY-031).

**E4: The recorder voids it** `JRN_VOID_BY_AUTHOR` (422) with `params.document` `ADVANCE_REFUND` (BR-APR-007); the database refuses it too (`advance_refund_guard`).

**E5: Stale or missing version** [api] `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

**E6: The ledger or the reconciliation refuses** `JRN_PERIOD_CLOSED` (the period of the reversal's date), `TRE_ENTRY_RECONCILED` (409; its entry matched in a closed reconciliation, BR-TRE-013).

#### Alternative Flows

**A1: The user cancels the dialog**: nothing is sent.

#### API Endpoint

`POST /api/v1/advance-refunds/{id}/void` (`voidAdvanceRefund`): synchronous, `If-Match` required.

**Error codes:** `VALIDATION_FAILED` (400), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404), `PAY_REFUND_STATUS_INVALID` (409), `TRE_ENTRY_RECONCILED` (409), `JRN_PERIOD_CLOSED` (409), `VERSION_CONFLICT` (412), `JRN_VOID_BY_AUTHOR` (422), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-034-02 | No void of a refund matched in a closed reconciliation (E6) | A refund from a line; the statement closed | The void | `409 TRE_ENTRY_RECONCILED` | Still `CONTABILIZADO`; the balance unchanged | api |
| TC-PAY-034-01 | Another person voids it; its reference freed | A refund of 40 000 with `DEP-9`; one recorded by a person holding both permissions | That person voids their own; without `advance_refund.void`; a stale version; the void; again; a new refund with `DEP-9` | `422 JRN_VOID_BY_AUTHOR`; `403`; `412`; `200`; `409 PAY_REFUND_STATUS_INVALID`; `201` | `ANULADO`, entry `VOIDED` with its reversal, the reason and voider; the balance back; `refunded` 0; the audit event CRITICAL; no drift | api |
| TC-PAY-034-03 | Void on screen by another person (slice 14c-1 stage d) | A refund of 50 000 recorded by the treasurer | The finance manager's "Anular reintegro" with a reason on "Comprobante de reintegro" | "Anulado" | The note shows the reason; the action is gone; the advance's balance 150 000 again | e2e |

---
