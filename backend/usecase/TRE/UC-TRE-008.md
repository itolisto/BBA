### UC-TRE-008: Void a bank movement

**Goal:** A person other than the one who usually records movements cancels one recorded by mistake, without erasing it.

**Description:** Voids the movement and reverses its entry in the same transaction, through `ledger.api.Postings.voidFor` (BR-TRE-006, BR-JRN-014): the reversal is dated like the entry, so a closed period refuses the void (the period is reopened first, UC-PER-004). The movement stays listed as `ANULADO` with its reason; its bank accounts keep their mark of having movements.

| Field | Value |
|---|---|
| Primary Actor | Finance manager |
| Trigger | "Anular movimiento" on the movement's page, writes the reason and confirms |

**Preconditions:** Permissions `bank.read` and `bank_movement.void`. The user did not record the movement (BR-APR-007). The movement is `REGISTRADO`. The period of its date is open.

**Postconditions (Success):** The movement `ANULADO` with `void_reason`, `voided_at`, `voided_by`, its `version` one higher; its entry `VOIDED` with a reversal `RV` (UC-JRN-004's postconditions); an `audit_event` `bank_movement.void` and the ledger's `journal_entry.void` and `journal_entry.post`.

**Rules:** BR-TRE-006, BR-SAL-037, BR-TRE-013, BR-JRN-004, BR-JRN-005, BR-JRN-014, BR-APR-005, BR-APR-007

**Prototype:** none (see "Prototype parity"). The sale's void (`anularVenta` L1018) is the prototype's one document that reverses its entries.

**Revision 14b stage 1** (2026-12-11, BR-TRE-018): the void releases the movement's references in the bank reference registry (both accounts' for a transfer).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Anular movimiento"; the dialog names the movement and its entry, says the entry will be reversed and the movement stays visible as annulled, and asks for the reason. The user writes it and confirms |
| 2 | Web | Sends `POST /api/v1/bank-movements/{id}/void` with `{ "reason": "..." }` and `If-Match: "<version>"` |
| 3 | System | Validates the body (`reason` 1 to 200 after trimming) |
| 4 | System | In one transaction, locking in this order: the movement (`FOR UPDATE`, where the id matches; the user is not its recorder (E8), then `REGISTRADO` and the version checked); then `Postings.voidFor(BANK_MOVEMENT, id, reason)`, which locks the entry's period shared and checks it is open, takes the next `RV` number, locks the entry and reverses it as UC-JRN-004 step 5; then updates the movement to `ANULADO` with the reason, who and when, raising its version; inserts the `audit_event` `bank_movement.void` (the reason and the reversal's number). A close of the period waits on the shared lock, as for a void from the journal |
| 5 | System | Answers `200` with the movement and the new `ETag` |
| 6 | Web | Shows "Se anuló el movimiento." and the page in its new state |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `bank_movement.void` |
| 2 | Web | A user without it sees no "Anular movimiento" |

**E2: Not found** (at Step 4) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `404` for an unknown id, another tenant's, or not a UUID |

**E3: Already voided** (at Step 4) `TRE_MOVEMENT_STATUS_INVALID` (BR-TRE-006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The movement is `ANULADO`, also when two voids run at once and the other got there first. Answers `409` with `params.status`; nothing changes |

**E4: Period closed** (at Step 4) `JRN_PERIOD_CLOSED` (BR-JRN-004, BR-JRN-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The period of the movement's date is closed. Answers `409` with `year` and `month`; nothing changes and no number is taken Since slice 13b the entry's closed month alone no longer refuses: the reversal is dated today in the current month (UC-JRN-004 A4, BR-JRN-019); `JRN_PERIOD_CLOSED` then names the current month, closed too. |
| 2 | Web | Says the period is closed and, for a user with `period.reopen`, points to the periods screen |

**E5: No reason** (at Step 3) [api] `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A missing, `null` or blank `reason`: `REQUIRED`; over 200: `TOO_LONG`; any other field: `UNKNOWN_FIELD`. Answers `400` |
| 2 | Web | The dialog keeps the confirm button disabled until there is a reason |

**E6: Stale version** (at Step 4) `VERSION_CONFLICT`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The version does not match and the movement is still `REGISTRADO`. Answers `412` with `params.current` |
| 2 | Web | Reloads the movement |

**E7: Missing `If-Match`** (at Step 3) [api] `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `428` |

**E8: The recorder voids it** (at Step 4) `JRN_VOID_BY_AUTHOR` (BR-APR-007), the user's decision 2026-11-25

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The user recorded the movement (`created_by`; `FIN_GER` holds both `bank_movement.create` and `bank_movement.void`), administrator included. Answers `422` with `params.document` `BANK_MOVEMENT`; nothing changes and no number is taken. The database refuses it too (`bank_movement_guard: `voided_by` equal to `created_by``) |
| 2 | Web | For its recorder, the movement's page shows "Anular movimiento" disabled with "Usted registró este movimiento: debe anularlo otra persona." (UC-TRE-006) |

**E9: Matched in a closed reconciliation** (at Step 4) `TRE_ENTRY_RECONCILED` (BR-TRE-013), built with increment 10a (2026-11-26)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A line of the movement's entry (its bank account's, or for a transfer either one's) is in a live match of a `CERRADO` statement: `Postings.voidFor` asks treasury's `EntryVoidHolds` after locking the entry and refuses. Answers `409` with `params.year` and `params.month`, and `params.bankAccountId` and `params.statementId` only for a holder of `bank.read` (the user's rule "bank detail only with bank.read", fix round of 10a); nothing changes and no number is taken. The database refuses it too (treasury's guard on `journal_entry`). Matched in an `ABIERTO` statement, the void goes on and that match then names a voided entry (UC-TRE-011 A2). Tested under UC-TRE-013 (TC-TRE-013-06). Since slice 13b (BR-TRE-013 as revised by conflict #14, the user 2026-12-08) it refuses only while the reversal would fall on or before that statement's month end: a void across the entry's closed month is dated today (BR-JRN-019), so a closed statement of a month before it keeps its match and the void goes through, the reversal an unmatched book item of its own month (TC-TRE-013-18) |
| 2 | Web | Says the month's reconciliation must be reopened first (UC-TRE-024), with a link to it |

**E10: A fee note names the movement** (at Step 4, since slice 15c) `SAL_CUSTOMER_NOTE_FEE_HELD` (BR-SAL-037)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A live customer note (the returned cheque's fee, `PENDIENTE` or `CONTABILIZADA`) names the movement: the module that holds it (`treasury.api.BankMovementHolds`, implemented by `sales`) refuses once the movement is locked, before the entry is voided. `409` with `params.note` and `params.status`; nothing changes. The database refuses it too (`bank_movement_fee_hold_tg`). The choice is to refuse, not to withdraw the note's round: the person withdraws or voids the note first |
| 2 | Web | Names the note |

#### Alternative Flows

**A1: The user cancels** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Chooses "Cancelar". Nothing is sent |

#### API Endpoint

`POST /api/v1/bank-movements/{id}/void`: synchronous. **`If-Match` required.** `Idempotency-Key` not used: the version makes a repeat harmless.

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "1"`

```json
{ "reason": "Se registró en la cuenta equivocada" }
```

**Sample Response** `200`, `ETag: "2"`: the movement with `"status": "ANULADO"`, `voidReason`, `voidedAt`, `voidedBy`, `entry.status` `VOIDED` and `reversal` `{ "number": "RV-2026-000004" }`.

**Error codes:** `TRE_MOVEMENT_STATUS_INVALID` (409), `TRE_ENTRY_RECONCILED` (409, 10a), `SAL_CUSTOMER_NOTE_FEE_HELD` (409, 15c), `JRN_VOID_BY_AUTHOR` (422), `JRN_PERIOD_CLOSED` (409), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `SERVICE_UNAVAILABLE` (503), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-008-01 | Void on screen | A deposit the spec records as the treasurer; the finance manager | "Anular movimiento", a reason, confirm | The notice; the page reads "Anulado" with the reason and the reversal's number | The list shows it "Anulado"; the treasurer sees no "Anular movimiento" | e2e |
| TC-TRE-008-02 | Void and its reversal | A deposit at version 1 | `POST` with a reason, `If-Match: "1"` | `200`, `ETag: "2"` | `ANULADO`, `voidReason`, `voidedBy`; the entry `VOIDED` with a reversal `RV` on its date whose lines mirror it; one `bank_movement.void`, one `journal_entry.void`, one `journal_entry.post`; the bank account keeps `hasMovements` | api |
| TC-TRE-008-03 | Closed period, already voided, two at once | A deposit in a closed period, and since slice 13b the current month closed too (refused for it), then the current month reopened (`200`, the reversal dated today, BR-JRN-019); a voided movement; a deposit voided by two requests at once | `POST` each | `409 JRN_PERIOD_CLOSED` (nothing changes, no number taken); `409 TRE_MOVEMENT_STATUS_INVALID` with `status` `ANULADO`; one `200` and one `409 TRE_MOVEMENT_STATUS_INVALID` or `412` | One reversal only | api |
| TC-TRE-008-04 | A void and a close at the same moment | A deposit in an open period; since slice 13a its bank account's statement of the month closed with the deposit outstanding, so BR-PER-008's check 2 passes | A void and a close of its period together | The close passes; the void succeeds either way: before the close, reversed on the movement's date; after it, since slice 13b, dated today (BR-JRN-019). Before 13b the void after the close got `409 JRN_PERIOD_CLOSED` | No half-done void: the movement `ANULADO` and its entry `VOIDED` | api |
| TC-TRE-008-05 | Body and versions | A deposit at version 1 | No reason; `"   "`; 201 characters; an extra field; `If-Match: "2"`; no header | `400` (`REQUIRED`, `REQUIRED`, `TOO_LONG`, `UNKNOWN_FIELD`); `412` with `current` 1; `428` | Movement unchanged | api |
| TC-TRE-008-06 | Tenant isolation and no permission | A deposit of tenant A | `POST` as a user of B with `bank_movement.void`; as the treasurer (`bank_movement.create` only) | `404 RESOURCE_NOT_FOUND`; `403 AUTH_FORBIDDEN` with `bank_movement.void` | Nothing changes | api |
| TC-TRE-008-07 | The recorder cannot void it (E8, BR-APR-007) | A deposit recorded by the finance manager (`bank_movement.create` and `bank_movement.void`) | The finance manager voids it; then another person with `bank_movement.void` | `422 JRN_VOID_BY_AUTHOR` with `document` `BANK_MOVEMENT`; then `200` | After the refusal the movement `REGISTRADO` at version 1, its entry `POSTED`, no `bank_movement.void` | api |
| TC-TRE-008-09 | A fee note names the movement (E10; slice 15c) | A bank debit note a pending fee note names | The movement's void; the note posted, again; as the owner role, the void's `UPDATE` | `409 SAL_CUSTOMER_NOTE_FEE_HELD` twice; refused at commit with "a live customer note" | The movement `REGISTRADO`, its entry live | api |
| TC-TRE-008-08 | The database refuses the recorder's void (BR-APR-007) | A recorded deposit | As the owner role, the void's `UPDATE` (`ANULADO`, reason, time, version + 1) with `voided_by` = `created_by`; the same with another user id | The first refused naming BR-APR-007; the second gets past the guard (rolled back) | `bank_movement_guard` | api |
