### UC-TRE-018: Void a card settlement

**Goal:** A person other than its recorder cancels a settlement recorded by mistake, without erasing it.

**Description:** Voids a `REGISTRADA` settlement with a reason, reversing its entry through `ledger.api.Postings.voidFor` on its date (BR-TRE-014, BR-JRN-014): a closed period refuses it, and so does a reconciliation in which its bank line is matched and which is closed (BR-TRE-013; answered by treasury's `EntryVoidHolds`, before anything is written). Its match in an open reconciliation is removed by the void, in the same transaction, with the void's reason (`bank_match.remove`), so its line is pending again and can take a corrected settlement (the caller's decision of 2026-11-26, built with stage 2; it departs from the design's "the match stays, naming a voided entry, and is removed before that month closes", UC-TRE-011 A2, which still holds for every other document). The whole match goes, with any other line or item a user added to it (the audit event lists them). The card receivable goes back up by the gross. The settlement stays listed as `ANULADA`.

| Field | Value |
|---|---|
| Primary Actor | Finance manager |
| Trigger | "Anular liquidación" on the settlement's page, writes the reason and confirms |

**Preconditions:** Permissions `bank.read` and `bank_movement.void`. The user did not record it (BR-APR-007). It is `REGISTRADA`; its period open; its bank line not matched in a closed reconciliation.

**Postconditions (Success):** The settlement `ANULADA` with `void_reason`, `voided_at`, `voided_by`, its `version` one higher; its entry `VOIDED` with a reversal `RV`; an `audit_event` `card_settlement.void` (INFO) with the reason and the reversal's number, and the ledger's `journal_entry.void` and `journal_entry.post`.

**Rules:** BR-TRE-014, BR-TRE-013, BR-JRN-014, BR-APR-005, BR-APR-007

**Prototype:** none.

**Lock order:** the settlement `FOR NO KEY UPDATE` → (since stage 2) its match's bank account `FOR SHARE`, the match's statement (its previous `FOR SHARE`, then itself `FOR NO KEY UPDATE`), the match and its line `FOR UPDATE` → the company's settlement lock → `Postings.voidFor` (the period shared, the `RV` counter, the entry, then `EntryVoidHolds`). A match in a `CERRADO` statement is left as it is and the hold refuses the void (E8).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Anular liquidación"; the dialog names the settlement and its entry, says the entry is reversed and the card receivable goes back up, asks for the reason; confirms |
| 2 | Web | Sends `POST /api/v1/card-settlements/{id}/void` with `{ "reason": "…" }` and `If-Match: "<version>"` |
| 3 | System | Validates the body (`reason` 1 to 500 after trimming) |
| 4 | System | In one transaction: locks the settlement `FOR NO KEY UPDATE`; checks the user did not record it (E5), that it is `REGISTRADA` (E3), the version (E7); removes the live match of its entry's bank line (line 1) when its statement is `ABIERTO` (since stage 2: the line `PENDIENTE`, the statement's version one higher, `bank_match.remove`); takes the company's settlement lock; `Postings.voidFor(CARD_SETTLEMENT, id, reason)` (the period open, E4; the entry not reconciled, E8; the next `RV` number; the reversal on the entry's date); refuses the void when its line was matched again while it waited (E11); sets `ANULADA` with the reason, who and when; inserts the `audit_event` |
| 5 | System | Answers `200` with the settlement and the new `ETag` |
| 6 | Web | Shows "Se anuló la liquidación." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `bank_movement.void` |

**E2: Not found** (at Step 4) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Unknown, another tenant's, or not a UUID: `404` |

**E3: Already voided** (at Step 4) `TRE_CARD_SETTLEMENT_STATUS_INVALID` (BR-TRE-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | It is `ANULADA`, also when two voids run at once. Answers `409` with `params.status` |

**E4: Period closed** (at Step 4) `JRN_PERIOD_CLOSED` (BR-JRN-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `409` with `year` and `month`; nothing changes, no number taken Since slice 13b the entry's closed month alone no longer refuses: the reversal is dated today in the current month (UC-JRN-004 A4, BR-JRN-019); `JRN_PERIOD_CLOSED` then names the current month, closed too. |

**E5: The recorder voids it** (at Step 4) `JRN_VOID_BY_AUTHOR` (BR-APR-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The user recorded it (`created_by`), administrator included. Answers `422` with `params.document` `CARD_SETTLEMENT`. The database refuses it too (the settlement's guard: `voided_by` equal to `created_by`) |

**E6: No reason** (at Step 3) [api] `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A missing, `null` or blank `reason`: `REQUIRED`; over 500: `TOO_LONG`; any other field: `UNKNOWN_FIELD` |

**E7: Stale version** (at Step 4) `VERSION_CONFLICT`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `412` with `params.current` |

**E8: Matched in a closed reconciliation** (at Step 4) `TRE_ENTRY_RECONCILED` (BR-TRE-013)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Its bank line is in a live match of a `CERRADO` statement and the reversal would fall on or before that statement's month end (since slice 13b a void across a closed month is dated today: a closed statement of a month before it keeps its match and the void goes through, the reversal an unmatched book item of its own month; BR-TRE-013 as revised by conflict #14, the user 2026-12-08; TC-TRE-013-18). Answers `409` with `params.year` and `params.month`, and `params.bankAccountId` and `params.statementId` only for a holder of `bank.read` (the user's rule "bank detail only with bank.read", fix round of 10a); nothing changes, no number taken |
| 2 | Web | Says the month's reconciliation must be reopened first (UC-TRE-024), with a link |

**E9: Missing `If-Match`** (at Step 3) [api] `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `428` |

**E10: Waited too long for a lock** (at Step 4) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `503` with `Retry-After: 1`; nothing changes |

**E11: Its line matched while the void waited** (at Step 4) [api] `TRE_MATCH_STATUS_INVALID` (BR-TRE-011; stage 2, db-reviewer 2026-11-26)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A match of the entry's bank line, in a statement that is not `CERRADO`, committed between the void's look for it and its lock of the entry (a closed statement's match that E8 let stay is not one: `MatchService.liveOpenMatchOf`, slice 13b). Answers `409` with `params.status` `ACTIVA` and `params.matchId`; nothing changes; the void is sent again and removes that match |

#### Alternative Flows

**A1: The user cancels** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Chooses "Cancelar". Nothing is sent |

#### API Endpoint

`POST /api/v1/card-settlements/{id}/void`: synchronous. **`If-Match` required.** `Idempotency-Key` not used: the version guards it. Body `{ "reason": "…" }` (1 to 500).

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Response** `200`, `ETag: "2"`: the settlement with `"status": "ANULADA"`, `voidReason`, `voidedAt`, `voidedBy`, `entry.status` `VOIDED` and `reversal` `{ "number": "RV-2026-000040" }`.

**Error codes:** `TRE_CARD_SETTLEMENT_STATUS_INVALID` (409), `TRE_ENTRY_RECONCILED` (409), `TRE_MATCH_STATUS_INVALID` (409), `JRN_VOID_BY_AUTHOR` (422), `JRN_PERIOD_CLOSED` (409), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `SERVICE_UNAVAILABLE` (503), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-018-01 | Void on screen | A settlement the spec records as the treasurer | The finance manager: "Anular liquidación", a reason, confirm | The notice; the page reads "Anulada" with the reversal's number | The list shows it "Anulada" | e2e |
| TC-TRE-018-02 | Void and its reversal | A settlement of gross 1 250 000 at version 1 | `POST` with a reason, `If-Match: "1"` | `200`, `ETag: "2"` | `ANULADA`; the entry `VOIDED` with an `RV` reversal on its date mirroring its three lines; the card receivable's balance up by 1250000; `card_settlement.void`, `journal_entry.void`, `journal_entry.post` | api |
| TC-TRE-018-03 | The recorder, the state, the period | A settlement recorded by the finance manager; a voided one; one in a closed period; one voided by two requests at once | Void each (the first by its recorder, then by another person) | `422 JRN_VOID_BY_AUTHOR` with `document` `CARD_SETTLEMENT`, then `200`; `409 TRE_CARD_SETTLEMENT_STATUS_INVALID`; `409 JRN_PERIOD_CLOSED` for November while October and November are closed, then `200` with November open, the reversal dated today (slice 13b, BR-JRN-019); one `200` and one `409` or `412` | No number taken by the refusals; one reversal; as the owner role the guard refuses `voided_by` equal to `created_by` | api |
| TC-TRE-018-04 | Reconciled (E8, BR-TRE-013) | A settlement matched in November's statement; November closed; then reopened | Void it; reopen (UC-TRE-024) and void it | `409 TRE_ENTRY_RECONCILED` with the statement's ids and month; then `200` | After the refusal the settlement, its entry, its match and the `RV` counter unchanged; after the void the match is removed (stage 2, the caller's decision: the design said it names a voided entry and November's close is refused, UC-TRE-013 E7) and November closes with the payout line outstanding; `bankAccountId` and `statementId` only for a voider with `bank.read`, the month to all (fix round of 10a) | api |
| TC-TRE-018-06 | A void mirrors the withholding (slice 14f) | A settlement of 100 000, fee 3 000, `vatWithheld` 2 000 | The void | `200` `ANULADA` | The reversal mirrors the four lines; the card receivable 100 000 higher | api |
| TC-TRE-018-05 | Body, versions, isolation, permission | A settlement of tenant A at version 1 | No reason; 501 characters; `If-Match: "2"`; no header; as B; as the treasurer | `400` twice; `412`; `428`; `404`; `403` with `bank_movement.void` | Unchanged | api |
