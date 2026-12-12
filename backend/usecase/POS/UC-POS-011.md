### UC-POS-011: Void a deposit correction

**Goal:** A person other than its author and the session's cashier cancels a deposit correction recorded by mistake, without erasing it.

**Description:** Designed and built with increment 10a-2 (2026-11-27, BR-POS-009). Voids a `REGISTRADA` correction with a reason: in one transaction it reverses its entry through `ledger.api.Postings.voidFor(CASH_DEPOSIT_CORRECTION, id)`, dated like the entry, so a closed period refuses it (BR-JRN-005); the correction becomes `ANULADA` and stays listed with its entry and reversal; the deposit's `credited` returns. Refused for the correction's author (BR-APR-007) and for the session's cashier, while the entry is matched in a closed reconciliation month (BR-TRE-013), and for an overage whose void would leave the deposit crediting less than zero (an `OTRA_CUENTA` or `FALTANTE` recorded since used it). A correction recorded from a statement line frees the line (BR-TRE-016); its match, if the statement is still open, stays and names the voided entry, and that month does not close until the match is removed (UC-TRE-011 A2, UC-TRE-023), as for a bank movement's void.

| Field | Value |
|---|---|
| Primary Actor | Cash supervisor |
| Trigger | "Anular corrección" on a correction of a deposit on the session's page; writes the reason and confirms |

**Preconditions:** Permissions `cash.read` and `cash.operate`. The caller recorded neither the correction nor opened the session. The correction `REGISTRADA`; the period of its date open.

**Postconditions (Success):** The correction `ANULADA` with `void_reason`, `voided_at`, `voided_by`, its `version` one higher; its entry `VOIDED` with a reversal `RV`; the deposit's `credited` back; a claimed line released; an `audit_event` `cash_deposit_correction.void` (CRITICAL for `FALTANTE` and `SOBRANTE`, INFO for `OTRA_CUENTA`) with the session's number, the slip reference, the kind, the amount, the reason and the reversal's number; the ledger's `journal_entry.void` and `journal_entry.post`.

**Rules:** BR-POS-009, BR-APR-007, BR-JRN-004, BR-JRN-005, BR-JRN-014, BR-TRE-013, BR-TRE-016, BR-AUD-002, BR-APR-005

**Prototype:** none (UC-POS-010).

**Lock order:** the session `FOR SHARE` → the deposit `FOR NO KEY UPDATE` → the correction `FOR NO KEY UPDATE` → `Postings.voidFor` (the period shared, the `RV` counter, the entry `FOR NO KEY UPDATE`, `EntryVoidHolds` read) → `StatementPostings.release` (the claim `FOR UPDATE`; the line itself is not locked) → the update ("Entities", "Deposit corrections", "Lock order").

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | On the session's page, clicks "Anular corrección" on a live correction (shown to who holds `cash.read` and `cash.operate`, disabled with the reason for its author and for the session's cashier). The dialog names the correction, its kind, amount and entry, says the entry is reversed and the deposit's "Acreditado en su cuenta" returns, and asks for the reason (required, up to 500). Confirms |
| 2 | Web | Sends `POST /api/v1/cash-sessions/{id}/deposits/{depositId}/corrections/{correctionId}/void` with `{ "reason": "…" }` and `If-Match: "<the correction's version>"` |
| 3 | System | Validates the body (`reason` 1 to 500 after trimming) |
| 4 | System | In one transaction: locks the session `FOR SHARE` and checks the caller may see it (E2) and is not its cashier (E5); locks the deposit `FOR NO KEY UPDATE` (of that session) and the correction `FOR NO KEY UPDATE` (of that deposit, E2); checks the caller did not record the correction (E4, `ledger.api.refuseVoidByAuthor`), that it is `REGISTRADA` (E6), then its version (E10); for a `SOBRANTE`, that the deposit's `credited` less its amount is not below zero (E7); reverses the entry through `Postings.voidFor(CASH_DEPOSIT_CORRECTION, correctionId, reason)` (the period shared and open, E9; the next `RV` number; `EntryVoidHolds`, E8); releases the line's claim (`StatementPostings.release`) when it has one; sets the correction `ANULADA` with the reason, who and when, raising its version; inserts the `audit_event` |
| 5 | System | Answers `200` with the session (UC-POS-002's shape; the correction at its new version with its `reversal`) and the session's `ETag` |
| 6 | Web | Shows "Se anuló la corrección; acreditado en su cuenta: Q…." and the page |

#### Error Flows

Every refusal changes nothing and takes no number.

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Without `cash.operate`: `403` with `params.permission` `cash.operate` |

**E2: Not found** (at Step 4) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The session, the deposit or the correction does not exist, belongs to another tenant, is not of the one before it in the path, an id is not a UUID, or the caller holds `cash.operate` without `cash.read` and the session is not their own. Answers `404` |

**E3: No reason** (at Step 3) [api] `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A missing, `null` or blank `reason`: `REQUIRED`; over 500: `TOO_LONG`; a line break or another control character: `INVALID_FORMAT` (one line); any other field: `UNKNOWN_FIELD`. Answers `400` |

**E4: Its author voids it** (at Step 4) `JRN_VOID_BY_AUTHOR` (BR-APR-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The caller recorded the correction (`created_by`), the administrator included. Answers `422` with `params.document` `CASH_DEPOSIT_CORRECTION`. The database refuses it too (the correction's guard) |
| 2 | Web | "Anular corrección" disabled with "Usted registró esta corrección: debe anularla otra persona." |

**E5: The session's cashier voids it** (at Step 4) `POS_CORRECTION_SAME_PERSON` (BR-POS-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The caller opened the session. Answers `422` with `params.role` `CASHIER`. The database refuses it too |

**E6: Already voided** (at Step 4) `POS_CORRECTION_STATUS_INVALID` (BR-POS-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The correction is `ANULADA`, also when two voids run at once and the other got there first. Answers `409` with `params.status` |

**E7: An overage another correction relies on** (at Step 4) `POS_CORRECTION_ABOVE_DEPOSIT` (BR-POS-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A `SOBRANTE` whose void would leave the deposit's `credited` below zero (an `OTRA_CUENTA` or `FALTANTE` recorded since moved the overage). Answers `422` with `params.available` (the `credited` now), `params.amount` and `params.kind` `SOBRANTE`; the later correction is voided first |

**E8: Matched in a closed bank reconciliation** (at Step 4) `TRE_ENTRY_RECONCILED` (BR-TRE-013)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The correction's entry has a line in a live match of a `CERRADO` statement: `Postings.voidFor` asks treasury's `EntryVoidHolds` after locking the entry. Answers `409` with `params.year` and `params.month`, and `params.bankAccountId` and `params.statementId` only for `bank.read`. The database refuses it too. Since slice 13b (BR-TRE-013 as revised by conflict #14, the user 2026-12-08) only while the reversal would fall on or before that statement's month end: a void across the entry's closed month is dated today (BR-JRN-019), so a closed statement of a month before it keeps its match and the void goes through, the line's claim released (TC-JRN-004-38) |
| 2 | Web | Says the bank reconciliation of that month must be reopened first (UC-TRE-024) |

**E9: Period closed** (at Step 4) `JRN_PERIOD_CLOSED` (BR-JRN-004, BR-JRN-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The period of the correction's date is closed. Answers `409` with `year` and `month` Since slice 13b the entry's closed month alone no longer refuses: the reversal is dated today in the current month (UC-JRN-004 A4, BR-JRN-019); `JRN_PERIOD_CLOSED` then names the current month, closed too. |

**E10: Stale or missing version** (at Steps 3 and 4) `VERSION_CONFLICT`, [api] `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `If-Match` differs from the correction's version while it is still `REGISTRADA`: `412` with `params.current`. No `If-Match`: `428` |

**E11: Waited too long for a lock** (at Step 4) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another correction of the deposit or its void, the `RV` counter, a close of the period or of the reconciliation held past the lock timeout: `503` with `Retry-After: 1`; nothing changes |

#### Alternative Flows

**A1: A correction matched in an open statement** (at Step 4) (BR-TRE-013, BR-TRE-016)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The void goes on; the match stays and shows the item `VOIDED`, so that month does not close until the treasurer removes it (UC-TRE-023); the line is no longer claimed, so once unmatched it takes a new posting |

**A2: Recorded again** (after Step 6) (BR-POS-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | The right correction is recorded (UC-POS-010); the voided one stays listed with its reversal |

#### API Endpoint

`POST /api/v1/cash-sessions/{id}/deposits/{depositId}/corrections/{correctionId}/void`: synchronous. `@RequiresPermission("cash.operate")`, and the service requires `cash.read` (E2). **`If-Match` required** (the correction's version, which UC-POS-002 gives with each correction). `Idempotency-Key` not used: the version guards it (a repeat finds the correction `ANULADA` and answers `409 POS_CORRECTION_STATUS_INVALID`), as a deposit's void (UC-POS-006). Body `{ "reason": "…" }` (1 to 500).

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "1"`

```json
{ "reason": "El banco reversó su nota: acreditó el depósito completo." }
```

**Sample Response** `200`, `ETag: "3"` (the session's): the deposit with `credited` back, and the correction `{ "status": "ANULADA", "version": 2, "voidReason": "…", "voidedAt": "…", "voidedBy": { … }, "entry": { "status": "VOIDED" }, "reversal": { "number": "RV-2026-000031" } }`.

**Error codes:** `JRN_VOID_BY_AUTHOR` (422), `POS_CORRECTION_SAME_PERSON` (422), `POS_CORRECTION_STATUS_INVALID` (409), `POS_CORRECTION_ABOVE_DEPOSIT` (422), `TRE_ENTRY_RECONCILED` (409), `JRN_PERIOD_CLOSED` (409), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `SERVICE_UNAVAILABLE` (503), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-POS-011-01 | Void on screen | A correction the spec records as the treasurer on the seeded cashier's closed session | The accountant: "Anular corrección", a reason, confirm | The notice; the correction "Anulada" with its reversal's number; "Acreditado en su cuenta" back | The treasurer sees "Anular corrección" disabled with the reason | e2e |
| TC-POS-011-02 | The void reverses the entry | A `FALTANTE` of 10 000 on a deposit of 100 000, `credited` 90 000 | The accountant voids it | `200` | The entry `VOIDED` with an `RV` reversal on its date mirroring it; the correction `ANULADA` with `voidReason`, `voidedBy`, `version` 2; `credited` 100000; one `audit_event` `cash_deposit_correction.void` CRITICAL with the fields of the postconditions; the ledger's `journal_entry.void` and `journal_entry.post` | api |
| TC-POS-011-03 | Its author and the cashier cannot void it (E4, E5) | A correction recorded by an administrator; a session whose cashier is a second administrator, with a correction by the treasurer | The first administrator voids theirs; the second administrator voids the treasurer's; then the accountant both | `422 JRN_VOID_BY_AUTHOR` with `document` `CASH_DEPOSIT_CORRECTION`; `422 POS_CORRECTION_SAME_PERSON` with `CASHIER`; `200` twice | After the refusals nothing changed and no `RV` number was taken; as the owner role the guard refuses `voided_by` equal to `created_by` or to the cashier | api |
| TC-POS-011-04 | Who may void (E1, E2) | A correction of C1's session; cashier C2 (`CAJERO`); the auditor | A void as each | `404 RESOURCE_NOT_FOUND`; `403 AUTH_FORBIDDEN` with `cash.operate` | Nothing changed | api |
| TC-POS-011-05 | Already voided, two at once (E6) | A voided correction; a live one voided by two requests at once | A void of each | `409 POS_CORRECTION_STATUS_INVALID` with `ANULADA`; one `200` and one `409` or `412` | One reversal only | api |
| TC-POS-011-06 | The void frees the line (BR-TRE-016, A1) | An `OTRA_CUENTA` recorded from a line of B's open statement | Void it; a bank movement from the line (UC-TRE-012); remove the match (UC-TRE-023); a bank movement from the line again | `200`; `409 TRE_LINE_STATUS_INVALID` `MATCHED`; `200`; `201` | Before the removal B's statement does not close (`409 TRE_RECONCILIATION_MATCH_VOIDED`); the claim released at the void | api |
| TC-POS-011-07 | An overage relied on (E7) | A deposit of 50 000 with a `SOBRANTE` of 10 000, then an `OTRA_CUENTA` of 60 000 | Void the `SOBRANTE`; void the `OTRA_CUENTA`; void the `SOBRANTE` | `422 POS_CORRECTION_ABOVE_DEPOSIT` with `available` 0, `amount` 10000; `200`; `200` | `credited` 0, 60000, 50000 | api |
| TC-POS-011-08 | Reconciled, period closed (E8, E9) | A correction matched in a closed reconciliation; another dated in a month closed since | A void of each | `409 TRE_ENTRY_RECONCILED` with `year` and `month` (and `bankAccountId`, `statementId` for the treasurer, not for the accountant); `409 JRN_PERIOD_CLOSED` | No number taken | api |
| TC-POS-011-09 | Body and versions (E3, E10) | A correction at version 1 | No reason; 501 characters; an extra field; `If-Match: "0"`; no `If-Match` | `400` (`REQUIRED`, `TOO_LONG`, `UNKNOWN_FIELD`); `412` with `current` 1; `428` | Unchanged | api |
| TC-POS-011-10 | Tenant isolation | A correction of tenant A | A void as a treasurer of B; with B's session and deposit ids and A's correction id | `404 RESOURCE_NOT_FOUND` twice | Nothing changes in either tenant | api |
| TC-POS-011-11 | The database keeps the void | A live and a voided correction | As the owner role: `ANULADA` without a reason; an `ANULADA` one set back; its entry left `POSTED` while `ANULADA`; a void of a `SOBRANTE` that leaves `credited` below zero; its claim left `ACTIVA` while `ANULADA` | The database refuses each | The guard and the deferred checks name the failure | api |

---
