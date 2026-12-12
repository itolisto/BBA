### UC-POS-019: Void a shortage repayment

**Goal:** A third person cancels a repayment recorded by mistake, without erasing it; the cashier owes the amount again.

**Description:** Designed and built with slice 15b stage 5 (BR-POS-014, BR-APR-007). Voids a `REGISTRADO` repayment with a reason: its entry is reversed through `Postings.voidFor(CASH_SHORTAGE_REPAYMENT, id)` on its date while that month is open, else today (BR-JRN-019); the repayment becomes `ANULADO` and stays listed with its reversal. Voided while its session is open, it leaves the session's expected cash; after the session's close the frozen figures stay (BR-POS-005).

| Field | Value |
|---|---|
| Primary Actor | Cash supervisor |
| Trigger | "Anular" on a repayment of "Faltantes de cajeros"; writes the reason and confirms |

**Preconditions:** `cash.read` and `cash.operate`. The caller neither recorded the repayment nor owes it. The repayment `REGISTRADO`.

**Postconditions (Success):** The repayment `ANULADO` with `void_reason`, `voided_at`, `voided_by`, its `version` one higher; its entry `VOIDED` with a reversal `RV`; what the cashier owes raised by the amount; an `audit_event` `cash_shortage_repayment.void` CRITICAL with the number, the cashier, the amount and the reason.

**Rules:** BR-POS-014, BR-POS-005, BR-APR-007, BR-JRN-004, BR-JRN-014, BR-JRN-019, BR-TRE-013, BR-AUD-002, BR-APR-005

**Prototype:** none.

**Lock order:** the session `FOR SHARE` → the repayment `FOR NO KEY UPDATE` → `refuseVoidByAuthor`, the debtor, the status, the version → `Postings.voidFor` (the period shared, the `RV` counter, the entry `FOR NO KEY UPDATE`, `EntryVoidHolds`) → the conditional update.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Anular" on a live repayment (disabled with the reason for its author and for its debtor); the dialog names the repayment and its amount, says its entry is reversed and the cashier owes it again, and asks for the reason (required, up to 500). Confirms |
| 2 | Web | Sends `POST /api/v1/cash-shortage-repayments/{id}/void` with `{ "reason": "…" }` and `If-Match: "<version>"` |
| 3 | System | Validates the body; in one transaction takes the locks, checks E3 to E5, reverses the entry, updates the row and writes the audit event |
| 4 | System | Answers `200` with the repayment and its `ETag` |
| 5 | Web | Shows "Reintegro RF-… anulado." and reloads |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Without `cash.operate` or `cash.read`: `403` |

**E2: Not found, no reason** (at Step 3) [api] `RESOURCE_NOT_FOUND`, `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown repayment or another company's: `404`. A missing or blank `reason` (`REQUIRED`), over 500 (`TOO_LONG`), a line break (`INVALID_FORMAT`), another field (`UNKNOWN_FIELD`): `400` |

**E3: Its author or its debtor voids it** (at Step 3) `JRN_VOID_BY_AUTHOR`, `POS_REPAYMENT_SAME_PERSON` (BR-APR-007, BR-POS-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The caller recorded it: `422 JRN_VOID_BY_AUTHOR` with `params.document` `CASH_SHORTAGE_REPAYMENT`. The caller owes it: `422 POS_REPAYMENT_SAME_PERSON` with `role` `DEBTOR`. The database refuses both |
| 2 | Web | "Anular" disabled with "Usted registró este reintegro: debe anularlo otra persona." or "Este reintegro es suyo: debe anularlo otra persona." |

**E4: Already voided** (at Step 3) `POS_REPAYMENT_STATUS_INVALID` (BR-POS-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The repayment is `ANULADO`, also when two voids run at once. Answers `409` with `params.status` |

**E5: Stale or missing version** (at Steps 2 and 3) `VERSION_CONFLICT`, [api] `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `If-Match` differs while the repayment is still `REGISTRADO`: `412` with `params.current`. None: `428` |

**E6: The reversal refuses** (at Step 3) `JRN_PERIOD_CLOSED`, `TRE_ENTRY_RECONCILED`, [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The current month closed too (`409`); the entry matched in a closed bank reconciliation (`409`, BR-TRE-013); a lock held past the timeout (`503`) |

#### Alternative Flows

**A1: Across a closed month** (at Step 3) (BR-JRN-019)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The repayment's month is closed: the reversal is dated today in the current month |

**A2: Its session closed** (at Step 3) (BR-POS-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The session's frozen `shortageRepayments` and expected cash stay; the cash it counted was deposited or is a difference already decided |

#### API Endpoint

`POST /api/v1/cash-shortage-repayments/{id}/void`: synchronous. `@RequiresPermission("cash.operate")`, and the service requires `cash.read`. **`If-Match` required.** `Idempotency-Key` not used: the version guards it.

**Sample Request** `If-Match: "1"`: `{ "reason": "Registrado al cajero equivocado." }`. **Sample Response** `200`, `ETag: "2"`: the repayment with `status` `ANULADO`, `voidReason`, `voidedAt`, `voidedBy`, `reversal: { "number": "RV-2026-000040" }` and `entry.status` `VOIDED`.

**Error codes:** `JRN_VOID_BY_AUTHOR` (422), `POS_REPAYMENT_SAME_PERSON` (422), `POS_REPAYMENT_STATUS_INVALID` (409), `JRN_PERIOD_CLOSED` (409), `TRE_ENTRY_RECONCILED` (409), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-POS-019-01 | The void reverses, owed again (E3 author, E4, E5) | A repayment of 5 000 by the accountant into their open session | Its author voids it; the cashier; a stale version; no reason; the treasurer; again | `422 JRN_VOID_BY_AUTHOR` `CASH_SHORTAGE_REPAYMENT`; `403`; `412`; `400` `REQUIRED`; `200` `ANULADO` version 2; `409 POS_REPAYMENT_STATUS_INVALID` `ANULADO` | The entry `VOIDED`, its reversal on its date; owed 15 000 again; the session's expected cash back to 0; one `.void` CRITICAL | api |
| TC-POS-019-02 | The debtor, a closed session (E3 debtor, A2) | The accountant owes; the treasurer records 4 000 into their session | The accountant voids it; the treasurer closes the session; a third person voids it | `422 POS_REPAYMENT_SAME_PERSON` `DEBTOR`; the close `CERRADA` with `shortageRepayments` 4 000 frozen; `200` | Owed again; the closed session's `shortageRepayments` and expected cash stay 4 000 | api |
| TC-POS-019-03 | Across a closed month (A1) | A repayment of 2026-11-26; ten days later November closed | A third person voids it | `200` | The reversal dated 2026-12-06; the entry's date kept | api |

---
