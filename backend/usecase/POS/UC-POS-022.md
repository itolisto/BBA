### UC-POS-022: Void a deposit's confirmation

**Goal:** A confirmation made with the wrong line or the wrong difference is undone, and the deposit waits in transit again.

**Description:** Designed and built with slice 14e stage 1 (BR-POS-015, BR-APR-007). Voids a `REGISTRADA` confirmation with a reason: its entry is reversed through `Postings.voidFor(CASH_DEPOSIT_CONFIRMATION, id)` on its date while that month is open, else today (BR-JRN-019); the line's claim is released (`StatementPostings.release`, BR-TRE-016), so the line takes another posting once its match is removed: the match stays and shows the voided entry until a reconciler removes it (UC-TRE-011 A2, UC-TRE-023), as for any voided document; the deposit is `EN_TRANSITO` again and may be confirmed anew.

| Field | Value |
|---|---|
| Primary Actor | Treasurer (bank reconciler), another than the confirmer |
| Trigger | "Anular confirmación" on a confirmed deposit |

**Preconditions:** `bank.reconcile`. The caller is neither the confirmation's author nor the session's cashier. The confirmation `REGISTRADA`.

**Postconditions (Success):** The confirmation `ANULADA` with `void_reason`, `voided_at`, `voided_by`, its `version` one higher; its entry `VOIDED` with a reversal `RV`; the line's claim released; the deposit `EN_TRANSITO`; a shortage put on the cashier no longer owed; an `audit_event` `cash_deposit.confirm_void` on the deposit.

**Rules:** BR-POS-015, BR-POS-014, BR-APR-007, BR-TRE-013, BR-TRE-016, BR-JRN-014, BR-JRN-019, BR-AUD-002, BR-APR-005

**Prototype:** none.

**Lock order:** the session `FOR SHARE` → the deposit `FOR NO KEY UPDATE` → the confirmation → `refuseVoidByAuthor`, the cashier, the status, the version → for a shortage on the cashier, the cashier's advisory lock and what the cashier owes → `Postings.voidFor` (`EntryVoidHolds`) → `StatementPostings.release` → the updates.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Anular confirmación" (disabled with its reason for its author and the cashier); the dialog says the entry is reversed, the line's match must then be removed in the reconciliation, and the deposit is in transit again, and asks the reason (required, up to 500) |
| 2 | Web | Sends `POST /api/v1/cash-deposit-confirmations/{id}/void` with `{ "reason": "…" }` and `If-Match: "<version>"` (the confirmation's) |
| 3 | System | Validates, takes the locks, checks E1 to E8, reverses the entry, releases the claim, updates the confirmation and the deposit, writes the audit event |
| 4 | System | Answers `200` with the deposit as UC-POS-023 lists it (`confirmation` null) and its `ETag` |
| 5 | Web | Shows "Confirmación anulada: el depósito vuelve a estar en tránsito." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Without `bank.reconcile`: `403` |

**E2: Not found, the body** (at Step 3) [api] `RESOURCE_NOT_FOUND`, `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown confirmation or another company's: `404`. `reason` missing or blank (`REQUIRED`), over 500 (`TOO_LONG`), a line break (`INVALID_FORMAT`), another field (`UNKNOWN_FIELD`): `400` |

**E4: Its author or the cashier voids it** (at Step 3) `JRN_VOID_BY_AUTHOR`, `POS_CONFIRMATION_SAME_PERSON` (BR-APR-007, BR-POS-015)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Its author: `422 JRN_VOID_BY_AUTHOR` with `params.document` `CASH_DEPOSIT_CONFIRMATION`; the session's cashier: `422 POS_CONFIRMATION_SAME_PERSON` with `role` `CASHIER`. The database refuses both |

**E5: Already voided** (at Step 3) `POS_CONFIRMATION_STATUS_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.status` `ANULADA` |

**E6: The cashier repaid the shortage** (at Step 3) `POS_CONFIRMATION_SHORTAGE_REPAID` (BR-POS-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A shortage put on the cashier whose void would leave the cashier owing below zero (repaid since, UC-POS-017): `409` with `params.owed` and `params.shortage`; a repayment's void comes first. The database refuses it too |

**E7: Matched in a closed reconciliation** (at Step 3) `TRE_ENTRY_RECONCILED` (BR-TRE-013)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The entry's line is in a live match of a `CERRADO` statement whose month the reversal would fall in: `409` with treasury's `params` |

**E8: Versions** (at Step 2) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A stale `If-Match`: `412` with `current`; none: `428` |

#### API Endpoint

`POST /api/v1/cash-deposit-confirmations/{id}/void`, `If-Match` required. Request `{ "reason": "Confirmada con la línea equivocada" }`.

**Sample Response** `200`, `ETag: "3"` (the deposit's): the deposit with `"status": "EN_TRANSITO"`, `"ageDays": 1` and `"confirmation": null`. Its voided confirmations are listed on the session's page (UC-POS-002, `confirmations`), with `"status": "ANULADA"`, `voidReason`, `voidedAt`, `voidedBy` and `reversal` `{ "number": "RV-2026-000012" }`.

**Error codes:** `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404), `VALIDATION_FAILED` (400), `JRN_VOID_BY_AUTHOR` (422), `POS_CONFIRMATION_SAME_PERSON` (422), `POS_CONFIRMATION_STATUS_INVALID` (409), `POS_CONFIRMATION_SHORTAGE_REPAID` (409), `TRE_ENTRY_RECONCILED` (409), `JRN_PERIOD_CLOSED` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401), `SERVICE_UNAVAILABLE` (503).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-POS-022-01 | The void undoes it | A deposit confirmed from a line | A second reconciler voids it; confirms it again `NO_ACREDITADO`; a confirmed deposit of an open session voided (UC-POS-006) | `200`; `201`; `409 POS_DEPOSIT_CONFIRMED` | `EN_TRANSITO`, the confirmation `ANULADA`, its entry `VOIDED`, the claim released; the audit names the reversal | api |
| TC-POS-022-02 | Who voids, and what holds it (E1, E4..E8) | A shortage on the cashier; a cashier's own confirmation; a closed reconciliation | Without `bank.reconcile`; its author; the cashier; `If-Match "0"`; after a repayment; matched in a closed month; twice | `403`; `422 JRN_VOID_BY_AUTHOR`; `422` `CASHIER`; `412`; `409 POS_CONFIRMATION_SHORTAGE_REPAID`; `409 TRE_ENTRY_RECONCILED`; `409 POS_CONFIRMATION_STATUS_INVALID` | | api |
| TC-POS-022-03 | The database keeps a repaid shortage | A `NO_ACREDITADO` on the cashier, repaid | As the owner, its void | Refused | "would leave the cashier owing" | api |
| TC-POS-022-04 | Void on screen | A confirmation of the demo | Another user: "Anular confirmación", a reason | The notice; the deposit "En tránsito" | | e2e |

---
