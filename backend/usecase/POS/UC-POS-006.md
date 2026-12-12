### UC-POS-006: Void a deposit

**Goal:** A person other than the cashier cancels a deposit recorded by mistake (the wrong amount or bank account), while its session is still open, without erasing it.

**Description:** Voids a `PENDIENTE_CONCILIACION` deposit of an `ABIERTA` session with a reason (BR-POS-002, the user's decision 2026-11-26). In one transaction it reverses the deposit's entry through `ledger.api.Postings.voidFor`, dated like the entry, so a closed period refuses it (BR-JRN-005); the deposit becomes `ANULADO`, stays listed with its entry and reversal, and its amount returns to the session's expected cash. The bank account keeps its `has_movements` (BR-TRE-008). The cashier who recorded the deposit cannot void it (BR-APR-007); after the close a deposit counted in the close is not voided: it is corrected (UC-POS-010, built with increment 10a-2). **Slice 14e** (BR-POS-015): a deposit in transit is voided as an older one was; a `CONFIRMADO` one is refused with `409 POS_DEPOSIT_CONFIRMED` until its confirmation is voided (UC-POS-022).

**Who voids a deposit of another person's session** (the user asked to decide): a person holding both `cash.read` and `cash.operate` (`TESORERIA`, `CONTADOR`, `ADMIN`), other than the deposit's author. Reasons: voiding needs a second person (BR-APR-007), and that person must be one who reads every session (`cash.read`); a cashier with `cash.operate` alone (`CAJERO`, `VENTAS_AUX`) cannot see another person's session (UC-POS-002 E2), so for them it answers `404`, as every other action on someone else's session. This keeps BR-POS-001: only the cashier deposits from and closes their session, and the void is a correction by someone else, as every void of a document is (`receipt.void`, `sale.void`); no profile reaches a branch of its own choosing, since cash sessions carry no branch assignment.

| Field | Value |
|---|---|
| Primary Actor | Cash supervisor |
| Trigger | "Anular depósito" on a deposit of an open session's page; writes the reason and confirms |

**Preconditions:** Permissions `cash.read` and `cash.operate`. The caller did not record the deposit (BR-APR-007). The session is `ABIERTA`; the deposit `PENDIENTE_CONCILIACION`; the period of its date open.

**Postconditions (Success):** The deposit `ANULADO` with `void_reason`, `voided_at`, `voided_by`, its `version` one higher; its entry `VOIDED` with a reversal `RV` (UC-JRN-004's postconditions); the session's expected cash higher by the amount; an `audit_event` `cash_deposit.void` (INFO) with the session's number, the amount, the slip reference, the reason and the reversal's number; the ledger's `journal_entry.void` and `journal_entry.post`.

**Rules:** BR-POS-001, BR-POS-002, BR-POS-007, BR-POS-009, BR-APR-007, BR-JRN-004, BR-JRN-005, BR-JRN-014, BR-APR-005, BR-TRE-013

**Prototype:** none: the prototype's declared deposit cannot be undone (`deposit38` L10993). The parity table "Caja y cierre".

**Lock order:** the session `FOR NO KEY UPDATE` → the deposit `FOR NO KEY UPDATE` → `Postings.voidFor` (the period shared, the `RV` counter, the entry) ("Entities", "Lock order": the same layer as a deposit and a close, so no cycle).

**Revision 14b stage 1** (2026-12-11, BR-TRE-018): the void releases the deposit's slip in the bank reference registry.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | On the session's page, clicks "Anular depósito" on a deposit (shown to who holds `cash.read` and `cash.operate`, while the session is open, disabled for its author). The dialog names the deposit, its bank account and its entry, says the entry is reversed and the amount returns to the expected cash, and asks for the reason (required, up to 500 characters). Confirms |
| 2 | Web | Sends `POST /api/v1/cash-sessions/{id}/deposits/{depositId}/void` with `{ "reason": "…" }` and `If-Match: "<the deposit's version>"` |
| 3 | System | Validates the body (`reason` 1 to 500 after trimming) |
| 4 | System | In one transaction: locks the session `FOR NO KEY UPDATE` and checks the caller may see it (E2) and it is `ABIERTA` (E5); locks the deposit `FOR NO KEY UPDATE` (of that session, E2); checks the caller did not record it (E4, `ledger.api.refuseVoidByAuthor`), that it is `PENDIENTE_CONCILIACION` (E6), then its version (E7); reverses the entry through `Postings.voidFor(CASH_DEPOSIT, depositId, reason)` (the period shared and open, the next `RV` number, the reversal on the entry's date, UC-JRN-004 step 5); sets the deposit `ANULADO` with the reason, who and when, raising its version; inserts the `audit_event` `cash_deposit.void` |
| 5 | System | Answers `200` with the session (UC-POS-002's shape; the deposit in its `cashDeposits` at its new version with its `reversal`) and the session's `ETag` |
| 6 | Web | Shows "Se anuló el depósito de Q…; el efectivo esperado volvió a Q…." and the page |

#### Error Flows

Every refusal changes nothing and takes no number.

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `cash.operate` |

**E2: Not found** (at Step 4) [api] `RESOURCE_NOT_FOUND` (ADR-0004, BR-POS-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The session or the deposit does not exist, belongs to another tenant, the deposit is not of that session, an id is not a UUID, or the caller holds `cash.operate` without `cash.read` and the session is not their own. Answers `404` |

**E3: No reason** (at Step 3) [api] `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A missing, `null` or blank `reason`: `REQUIRED`; over 500: `TOO_LONG`; any other field: `UNKNOWN_FIELD`. Answers `400` |
| 2 | Web | The dialog keeps the confirm button disabled until there is a reason |

**E4: The author voids it** (at Step 4) `JRN_VOID_BY_AUTHOR` (BR-APR-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The caller recorded the deposit (`created_by`; the session's cashier, administrator included). Answers `422` with `params.document` `CASH_DEPOSIT`. The database refuses it too (the deposit's guard: `voided_by` equal to `created_by`) |
| 2 | Web | "Anular depósito" disabled for its author with "Usted registró este depósito: debe anularlo otra persona." |

**E5: The session is closed** (at Step 4) `POS_SESSION_NOT_OPEN` (BR-POS-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The session is `EN_REVISION` (its figures are frozen by the count, BR-POS-007), or `CERRADA` and the deposit was made before the close: the deposit waits for the review's rejection, which reopens the session; a deposit the bank credited to another account, with another amount or not at all is corrected (UC-POS-010, built with increment 10a-2; before it, a manual entry matched with it, UC-TRE-011 A3). Answers `409` with `params.status`. A deposit made after the close is voided (A3) |
| 2 | Web | A closed or in-review session's page offers no "Anular depósito" |

**E6: Already voided** (at Step 4) `POS_DEPOSIT_STATUS_INVALID` (BR-POS-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The deposit is `ANULADO`, also when two voids run at once and the other got there first. Answers `409` with `params.status` |
| 2 | Web | Reloads the session |

**E7: Stale or missing version** (at Steps 3 and 4) `VERSION_CONFLICT`, [api] `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `If-Match` differs from the deposit's version while it is still `PENDIENTE_CONCILIACION`: `412` with `params.current`. No `If-Match`: `428` |

**E8: Period closed** (at Step 4) `JRN_PERIOD_CLOSED` (BR-JRN-004, BR-JRN-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The period of the deposit's date is closed (a session open across a month's close). Answers `409` with `year` and `month` Since slice 13b the entry's closed month alone no longer refuses: the reversal is dated today in the current month (UC-JRN-004 A4, BR-JRN-019); `JRN_PERIOD_CLOSED` then names the current month, closed too. |

**E9: Waited too long for a lock** (at Step 4) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A sale, receipt or void of the session, its close, another deposit, the `RV` counter or a close of the period held past the lock timeout: `503` with `Retry-After: 1`; nothing changes |

**E10: Matched in a closed bank reconciliation** (at Step 4) `TRE_ENTRY_RECONCILED` (BR-TRE-013), built with increment 10a (2026-11-26)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A deposit that can be voided (of an open session, also one open across a month whose reconciliation closed, or made after its session's close, A3) whose bank line is matched in a `CERRADO` bank reconciliation: `Postings.voidFor` asks treasury's `ledger.api.EntryVoidHolds` after locking the entry. Tested under UC-TRE-013 (TC-TRE-013-09). Answers `409` with `params.year` and `params.month`, and `params.bankAccountId` and `params.statementId` only for a holder of `bank.read` (the user's rule "bank detail only with bank.read", fix round of 10a); nothing changes and no number is taken. The database refuses it too (treasury's guard on `journal_entry`). A match in an `ABIERTO` reconciliation does not stop the void (the match then names a voided entry, UC-TRE-011 A2). Since slice 13b (BR-TRE-013 as revised by conflict #14, the user 2026-12-08) it refuses only while the reversal would fall on or before that statement's month end: a void across the entry's closed month is dated today (BR-JRN-019), so a closed statement of a month before it keeps its match and the void goes through, the reversal an unmatched book item of its own month (TC-TRE-013-18) |
| 2 | Web | Says the bank reconciliation of that month must be reopened first (UC-TRE-024, by a holder of `bank.approve`) |

**E11: A deposit with live corrections** (at Step 4) `POS_DEPOSIT_HAS_CORRECTIONS` (BR-POS-002, BR-POS-009), designed and built with increment 10a-2 (2026-11-27, backend and web), tested under UC-POS-010 (TC-POS-010-07)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A deposit made after the close (A3) with a `REGISTRADA` correction (UC-POS-010), read under the deposit's lock: `409` with `params.count`; nothing changes. Its corrections are voided first (UC-POS-011). The database refuses it too (the deposit's guard) |
| 2 | Web | "Anular depósito" disabled with "Este depósito tiene correcciones vigentes: anúlelas primero." |

#### Alternative Flows

**A1: The user cancels** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Chooses "Cancelar". Nothing is sent |

**A2: Recorded again** (after Step 6) (BR-POS-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | The cashier records the deposit again with the right amount or bank account (UC-POS-004); the voided one stays listed as "Anulado" with its reversal |

**A3: A deposit made after the close** (at Step 4) (BR-POS-002, BR-APR-007; 2026-11-26)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The session is `CERRADA` and the deposit was made after its close (`afterClose`): it is voided as on an open session, by a holder of `cash.read` and `cash.operate` other than its author; its amount returns to the session's `toDeposit`. A deposit made before the close stays unvoidable (E5) |

**Why a deposit after the close can be voided** (the user asked to decide): it is not in the close's frozen figures, so its void changes nothing the close froze, and a wrong bank account or amount needs the same correction a deposit of an open session has; the cash is still in the safe to be deposited again. A deposit before the close is part of what the count was compared with, so it is corrected instead (UC-POS-010, built with increment 10a-2), and so is one made after the close once the bank has acted on it (UC-POS-010 A3; while it has a live correction it is not voided, E11).

#### API Endpoint

`POST /api/v1/cash-sessions/{id}/deposits/{depositId}/void`: synchronous. `@RequiresPermission("cash.operate")`, and the service requires `cash.read` for another person's session (E2). **`If-Match` required** (the deposit's version, which UC-POS-002 gives with each deposit). `Idempotency-Key` not used: the version guards it (a repeat finds the deposit `ANULADO` and answers `409 POS_DEPOSIT_STATUS_INVALID`), as a receipt's void (UC-SAL-010). Body `{ "reason": "…" }` (1 to 500 characters).

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "1"`

```json
{ "reason": "Se registró en la cuenta bancaria equivocada; se registra de nuevo." }
```

**Sample Response** `200`, `ETag: "1"` (the session's): the session with `deposits` and `expectedCash` back by the amount, and in its `cashDeposits` the voided one `{ "status": "ANULADO", "version": 2, "voidReason": "…", "voidedAt": "…", "voidedBy": { … }, "entry": { "status": "VOIDED" }, "reversal": { "number": "RV-2026-000020" } }`.

**Error codes:** `TRE_ENTRY_RECONCILED` (409, 10a), `POS_DEPOSIT_HAS_CORRECTIONS` (409, 10a-2), `JRN_VOID_BY_AUTHOR` (422), `POS_SESSION_NOT_OPEN` (409), `POS_DEPOSIT_STATUS_INVALID` (409), `JRN_PERIOD_CLOSED` (409), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `SERVICE_UNAVAILABLE` (503), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-POS-006-01 | Void on screen | A deposit the spec records as the seeded cashier in an open session | The treasurer opens the session; "Anular depósito", a reason, confirm | The notice; the deposit "Anulado" with its reversal's number; "Efectivo esperado" back | The cashier sees "Anular depósito" disabled with the reason; in `finally` the session is closed | e2e |
| TC-POS-006-02 | The void reverses the entry and restores the expected cash | An open session of expected 200 000 after a deposit of 300 000 | The accountant voids the deposit | `200` | The entry `VOIDED` with an `RV` reversal on its date mirroring it; the deposit `ANULADO` with `voidReason`, `voidedBy`, `version` 2; `expectedCash` 500000; the bank account keeps `hasMovements`; one `audit_event` `cash_deposit.void` INFO with the fields of the postconditions, `before` and `after` status; the ledger's `journal_entry.void` and `journal_entry.post`; a close afterwards freezes `deposits` without it | api |
| TC-POS-006-03 | The author cannot void it (E4, BR-APR-007) | A deposit recorded by a cashier who also holds `cash.read` (an administrator acting as cashier) | The author voids it; then the treasurer | `422 JRN_VOID_BY_AUTHOR` with `document` `CASH_DEPOSIT`; then `200` | After the refusal the deposit, its entry and the expected cash unchanged, no `RV` number taken; as the owner role the guard refuses `voided_by` equal to `created_by` | api |
| TC-POS-006-04 | Who may void another person's deposit | A deposit of cashier C1's open session; cashier C2 (`CAJERO`); a `VENTAS_AUX` user; the auditor (`cash.read` only); the treasurer (`cash.read`, `cash.operate`) | A void as each | `404 RESOURCE_NOT_FOUND` twice; `403 AUTH_FORBIDDEN` with `cash.operate`; `200` | Nothing changed by the refusals | api |
| TC-POS-006-05 | Closed session, already voided, two at once (E5, E6) | A deposit of a closed session; a voided deposit; a deposit voided by two requests at once | A void of each | `409 POS_SESSION_NOT_OPEN` with `status` `CERRADA`; `409 POS_DEPOSIT_STATUS_INVALID` with `status` `ANULADO`; one `200` and one `409 POS_DEPOSIT_STATUS_INVALID` or `412` | One reversal only | api |
| TC-POS-006-06 | Body, versions and period (E3, E7, E8) | A deposit at version 1; another dated in a month closed since (the session open across the close) | No reason; `"   "`; 501 characters; an extra field; `If-Match: "0"`; no `If-Match`; the second deposit | `400` (`REQUIRED`, `REQUIRED`, `TOO_LONG`, `UNKNOWN_FIELD`); `412` with `current` 1; `428`; `409 JRN_PERIOD_CLOSED` with `year` and `month` | Unchanged; no number taken | api |
| TC-POS-006-07 | Tenant isolation | A deposit of tenant A | A void as a treasurer of B; with B's session id and A's deposit id | `404 RESOURCE_NOT_FOUND` twice | Nothing changes in either tenant | api |
| TC-POS-006-08 | The database keeps the void | A deposit of an open session and one of a closed session | As the owner role: the deposit set `ANULADO` without a reason; with `voided_by` its author; on the closed session; an `ANULADO` deposit set back; its entry left `POSTED` while `ANULADO`; the entry voided alone by SQL | The database refuses each | The deposit's guard and its entry agreement check name the failure | api |
| TC-POS-006-09 | At once: a void, a deposit and the close | An open session of expected 100 000 with a deposit of 50 000 | The void and the close at once; the void and a new deposit of 100 000 at once | Either the void and then the close's `409 POS_EXPECTED_CHANGED`, or the close and then the void's `409 POS_SESSION_NOT_OPEN`; either the void and then the deposit `201`, or the deposit's `422 POS_DEPOSIT_ABOVE_EXPECTED` and then the void | No deadlock; the figures equal the live documents after each | api |
| TC-POS-006-10 | A deposit made after the close (A3, BR-APR-007; 2026-11-26) | A closed session with a deposit before its close and one after it | The treasurer voids the one before; the after one by its author (the cashier); by the treasurer; as the owner role the before one set `ANULADO` | `409 POS_SESSION_NOT_OPEN` with `CERRADA`; `422 JRN_VOID_BY_AUTHOR`; `200`; the database refuses it | After the void `toDeposit` back by the amount; the entry `VOIDED` with its reversal; the close's frozen figures unchanged | api |
