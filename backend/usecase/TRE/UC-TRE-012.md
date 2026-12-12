### UC-TRE-012: Record a bank movement from a statement line

**Goal:** The treasurer books what the bank did and the books lack (a fee, interest, a deposit nobody recorded) straight from the bank's line, and it is matched at once.

**Description:** Records a bank movement through UC-TRE-007 (its checks, its posting through `ledger.api.Postings`, its codes) from an unmatched statement line, and matches the two in the same transaction (BR-TRE-015). The bank account is the statement's; the amount is the line's without its sign; a line above zero gives a deposit (`DEPOSITO`) or a bank credit note (`NOTA_CREDITO_BANCARIA`, interest), a line below zero a bank debit note (`NOTA_DEBITO_BANCARIA`, a fee) or a transfer to another of the company's bank accounts (`TRANSFERENCIA`, the line on the sending account); the date lies in the statement's month, from the later of the line's date and the month's first day to the earlier of its end and today (a line carried from an earlier month is dated in this one, BR-TRE-015 as reworded 2026-11-27; never after today, as revised the same day: today is the business date of the application's clock, checked in the application only: the database has no check of a movement's date against today), and is that first allowed day when not sent; the bank's reference is the line's (or typed when the line has none). A line that already gave a live movement or card settlement takes no second one, also after its match was removed (BR-TRE-016); since 10a-2 (built 2026-11-27), nor one that gave a live deposit correction (UC-POS-010) or cheque's return (UC-SAL-011), and such a line refuses those two in turn. The other account follows BR-TRE-005 as in UC-TRE-007.

| Field | Value |
|---|---|
| Primary Actor | Treasurer |
| Trigger | "Registrar movimiento" on a pending line of the statement's page; picks the kind and the other account; "Registrar" |

**Preconditions:** Permissions `bank.read`, `bank.reconcile` and `bank_movement.create`; for the pickers `account.read` and `dimension.read`. The statement `ABIERTO` and its previous `CERRADO` or none; the line pending; an open period for the date.

**Postconditions (Success):** As UC-TRE-007 (the movement `REGISTRADO`, its entry posted, `bank_movement.create` and `journal_entry.post`), plus a match `ACTIVA` of the line and the movement's line 1, the statement's version one higher, and the `audit_event` `bank_match.create`.

**Revision 14b (slice 14b stage 1, 2026-12-11; BR-TRE-018):** the movement claims its bank reference (the line's by default, or the one typed) in the registry as UC-TRE-007's does, on each bank account it touches; a reference another live document holds on the account as the same kind is E10. Tested by TC-TRE-012-09.

**Rules:** BR-TRE-015, BR-TRE-016, BR-TRE-011, BR-TRE-004, BR-TRE-005, BR-TRE-006, BR-APR-005, BR-TRE-018

**Prototype:** none: the sketch has no action (`reconciliation` L5338-5345).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Registrar movimiento" on a line: the dialog of UC-TRE-007 with the bank account, the amount and the reference fixed from the line, the date the window's first day (the line's, or the month's first day for a carried line; changeable up to the month end or today, whichever comes first), the kinds the line's sign allows (debit note by default for a line below zero, deposit above), the concept prefilled from the line's description; picks the other account (or the receiving bank account) and the dimensions; "Registrar" |
| 2 | Web | Sends `POST /api/v1/bank-statements/{id}/lines/{lineId}/movement` with `{ kind, date, concept, counterpartAccountId | destinationBankAccountId, bankReference?, branchId?, costCenterId?, businessLineId?, projectId? }` and an `Idempotency-Key` |
| 3 | System | Checks `bank.reconcile` besides the endpoint's `bank_movement.create` (E1); validates the body as UC-TRE-007 step 3 without `bankAccountId` and `amount` |
| 4 | System | In one transaction: the bank account `FOR SHARE`; the statement `FOR NO KEY UPDATE` and its previous `FOR SHARE` (E4); the line `FOR UPDATE` (of the bank account, of this or an earlier statement, `PENDIENTE`: E4; no live movement or settlement recorded from it: E9); the kind against the line's sign (E3); the date within the window, from the later of the line's date and the month's first day to the earlier of the month end and today (E5) |
| 5 | System | Records the movement as UC-TRE-007 steps 4 and 5 (the bank accounts shared, the other account checked, `Postings.post`: the period shared and open, the next `IN`, `EG` or `TB` number) |
| 6 | System | Inserts the match of the line and the entry's line 1 (the bank account's), sets the line `CONCILIADA`, raises the statement's version; inserts the `audit_event` `bank_match.create` |
| 7 | System | Answers `201` with the movement's shape (UC-TRE-005), `Location: /api/v1/bank-movements/{id}`, and `match: { id }` |
| 8 | Web | Shows "Se registró el movimiento {número de partida} y se concilió con la línea." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Without `bank_movement.create`: `403` with `params.permission` = `bank_movement.create`; with it but without `bank.reconcile`: `403` with `bank.reconcile` |
| 2 | Web | "Registrar movimiento" is shown only to who holds both |

**E2: Invalid body or not found** (at Steps 3 and 4) [api] `VALIDATION_FAILED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | UC-TRE-007 E2's field errors, and `UNKNOWN_FIELD` on `bankAccountId` and `amount`; `REQUIRED` on `bankReference` when the line has none. The statement or the line unknown, another tenant's, or not UUIDs: `404` |

**E3: The kind does not fit the line** (at Step 4) `TRE_LINE_AMOUNT_MISMATCH` (BR-TRE-015)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A deposit or a credit note on a line below zero, or a debit note or a transfer on a line above zero. Answers `422` with `params.lineAmount`, `params.amount` and `params.kind` |

**E4: The line or the statement takes no match** (at Step 4) `TRE_LINE_STATUS_INVALID`, `TRE_STATEMENT_STATUS_INVALID`, `TRE_STATEMENT_PREVIOUS_OPEN` (BR-TRE-011)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-TRE-011 E3 and E4. Nothing is recorded |

**E5: A date outside the line's window** (at Step 4) `VALIDATION_FAILED` (BR-TRE-015)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `date` before the line's date, before the statement's month (a carried line), after its month end, or after today (the business date of the application's clock; the database has no check against today): `OUT_OF_RANGE` on `date` with `params.min` (the later of the line's date and the month's first day) and `params.max` (the earlier of the month end and today). A line dated after today has an empty window (`params.min` after `params.max`): its default date is refused too, until that day |

**E6: UC-TRE-007's refusals** (at Step 5) `VALIDATION_FAILED`, `JRN_PERIOD_MISSING`, `JRN_PERIOD_CLOSED`, `JRN_ACCOUNT_INACTIVE`, `JRN_LINE_DIMENSION_REQUIRED`, `JRN_LINE_DIMENSION_INACTIVE` (BR-TRE-004, BR-TRE-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-TRE-007 E3 to E5: an inactive bank account (`REFERENCE_INACTIVE` on `bankAccountId`, the statement's), the other account refused by BR-TRE-005, the posting refused by the ledger. Nothing is recorded or matched and no number is taken Since slice 13b this document stays in its own month: a closed month still refuses it (strict `Postings.checkPeriod`, UC-JRN-001 A-late step 3). |
| 2 | Web | A closed period says to leave the line outstanding and record it in the next month's reconciliation (A1) |

**E7: Missing, replayed or reused key** (at Step 2) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-TRE-007 E6: a replay answers the stored `201`, with no second movement, entry or match |

**E8: Waited too long for a lock** (at Steps 4 and 5) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-TRE-007 E7, or another writer of the statement: `503` with `Retry-After: 1`; nothing is written |

**E9: The line already gave a posting** (at Step 4) `TRE_LINE_STATUS_INVALID` (BR-TRE-016; the fix round of 10a, security review LOW-2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A live bank movement or card settlement was recorded from the line (its match removed since, UC-TRE-023): `409` with `params.reason` `POSTED`, `params.documentType` (`BANK_MOVEMENT`, `CARD_SETTLEMENT`; since 10a-2 stage 1 also `CASH_DEPOSIT_CORRECTION`, tested under TC-POS-010-11; `RECEIPT_RETURN` with stage 2, TC-SAL-011-07) and `params.documentId`: the line's live claim (`bank_statement_line_claim`, read under the line's lock). Nothing is recorded. The line may still be matched with its own document again (UC-TRE-011); once that document is voided the line takes a new one. The database refuses the same (the claim's unique index `bank_statement_line_claim_line_uq` and the agreements since 10a-2; `bank_movement_line_uq` for two movements) |

**E10: Bank reference already used** (at Step 5, since slice 14b) `TRE_REFERENCE_DUPLICATE` (BR-TRE-018)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-TRE-007 E8: the reference (the line's by default) is held by another live document on the account as the same kind (a second line of the bank with the same slip, a receipt or a deposit already recorded): `409` with `params.documentType` and `params.documentId`. Nothing is recorded or matched and no number is taken |
| 2 | Web | The dialog says the reference is used; the treasurer types another in "Referencia bancaria" |

#### Alternative Flows

**A1: A line carried from an earlier month** (at Step 1) (BR-TRE-015)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | An October fee found after October's reconciliation closed (its accounting period closed or not): October closes with the line outstanding ("Débitos del banco no registrados"); in November's statement the carried line is recorded and matched there, dated in November (November 1st by default; an October date is `OUT_OF_RANGE`), so October's frozen figures keep agreeing with its ledger |

**A2: A transfer out** (at Step 1) (BR-TRE-004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | A line below zero that is a transfer to another bank account of the company: "Transferencia entre cuentas propias" and the receiving account. The movement's line 1 (the sending account's credit) is matched; the receiving account's line 2 is matched later in that account's reconciliation |

#### API Endpoint

`POST /api/v1/bank-statements/{id}/lines/{lineId}/movement`: synchronous. `@RequiresPermission("bank_movement.create")` and the service requires `bank.reconcile` (E1). **`Idempotency-Key` required** (it posts an entry). Body: UC-TRE-007's without `bankAccountId` and `amount`; `date` optional (by default the later of the line's date and the statement's month's first day); `bankReference` optional (the line's by default, required when it has none).

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "kind": "NOTA_DEBITO_BANCARIA", "concept": "Comisión por manejo de cuenta", "counterpartAccountId": "0193a5c2-8a00-7b10-9c01-0000000006c2",
  "costCenterId": "0193c1a0-1b00-7a10-8c01-000000000c01" }
```

**Sample Response** `201`, `Location: /api/v1/bank-movements/{id}`, `ETag: "1"`: the movement's shape with `amount` 4500, `date` the line's, `bankReference` the line's, `entry` `{ "number": "EG-2026-000031", "status": "POSTED" }`, and `"match": { "id": "…" }`.

**Error codes:** `TRE_LINE_AMOUNT_MISMATCH` (422), `TRE_LINE_STATUS_INVALID` (409), `TRE_STATEMENT_STATUS_INVALID` (409), `TRE_STATEMENT_PREVIOUS_OPEN` (409), `VALIDATION_FAILED` (400), `JRN_PERIOD_MISSING` (409), `JRN_PERIOD_CLOSED` (409), `JRN_ACCOUNT_INACTIVE` (422), `JRN_LINE_DIMENSION_REQUIRED` (422), `JRN_LINE_DIMENSION_INACTIVE` (422), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `SERVICE_UNAVAILABLE` (503), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-012-01 | Record a fee on screen | A statement the spec imports with a fee line of −45.00; the treasurer | "Registrar movimiento" on the line, an expense account, "Registrar" | The notice with the entry's number; the line under "Conciliadas" | The movement shows in "Movimientos bancarios"; in `finally` the match is removed and the movement voided by the finance manager | e2e |
| TC-TRE-012-02 | A debit note from a line | A line of −4 500 dated the 30th | The sample | `201`, `Location`, `ETag: "1"` | `NOTA_DEBITO_BANCARIA` of 4500 dated the 30th with the line's reference; the entry `EG` posted, line 1 crediting the bank's ledger account; a live match of the line and line 1; the line `CONCILIADA`; the statement's version +1; `bank_movement.create`, `journal_entry.post` and `bank_match.create` | api |
| TC-TRE-012-03 | Kinds and the line's sign, dates | A line above zero and one below | A deposit and a credit note on the one above; a debit note on it; a transfer on the one below with a receiving account; a date the day before the line; a date after the month end; a line with no reference and no `bankReference`; (the clock on the 20th) a date the day after today, a line dated after today with no date, then today | `201`, `201`, `422 TRE_LINE_AMOUNT_MISMATCH`, `201`; `400` with `OUT_OF_RANGE` on `date` twice; `400` with `REQUIRED` on `bankReference`; `400` with `OUT_OF_RANGE` on `date` (`max` today) twice, then `201` dated today | The transfer's match names its line 1 (the sending account); nothing recorded by the refusals (BR-TRE-015 as revised 2026-11-27) | api |
| TC-TRE-012-04 | UC-TRE-007's checks and the period | A line in a month whose period is closed; the cash account; a matched line; a statement whose previous is open | A movement on each | `409 JRN_PERIOD_CLOSED`; `400` with `REFERENCE_NOT_ALLOWED` on `counterpartAccountId`; `409 TRE_LINE_STATUS_INVALID`; `409 TRE_STATEMENT_PREVIOUS_OPEN` | No movement, entry, number or match; the same line recorded from the next month's statement (A1) with a date in it gives `201`; a carried line with an October date is `400` `OUT_OF_RANGE` on `date` (`min` November 1st), without a date `201` dated November 1st; the same while October's period is still open and only its reconciliation closed (fix round of 10a, P3) | api |
| TC-TRE-012-06 | A line posts once (BR-TRE-016) | A line recorded as a deposit, its match removed | A second movement from it; a card settlement from it; a match with its own movement; the movement voided by another person, then a movement from it | `409 TRE_LINE_STATUS_INVALID` `POSTED` with `documentType` `BANK_MOVEMENT` and its id, twice; `201`; `201` | The movement names its line (`statement_line_id`); no settlement written | api |
| TC-TRE-012-07 | The database keeps one posting per line | A movement recorded from a line | As the owner role: a second live movement of the line; a movement whose kind's sign is not the line's; a movement of a line that gave a live settlement; a void that changes the line; (10a-2) the live movement's claim released alone, and a second claim of the movement | Refused by `bank_movement_line_uq`; by the guard; by the line's live claim (`bank_statement_line_claim_line_uq`: the settlement's claim, then the movement's); by the guard (a void changes only its state); at commit by the movement's agreement ("holds the line's claim"), and by `bank_statement_line_claim_document_uq` | Since 10a-2 the third break meets the claim, not the guard: the settlement and its claim are forged as the application writes them, then a movement's claim of the same line (the guard's pairwise check is removed) | api |
| TC-TRE-012-08 | A void's release and a new posting of its line at once (BR-TRE-016; 10a-2) | A movement recorded from a line, its match removed | The movement's void and a new movement from the line, at once, four times; then, as the owner role, the claim released in one transaction and a new claim of the line inserted in another | The void `200`; the new movement `201` or `409 TRE_LINE_STATUS_INVALID` `POSTED`; the new claim waits for the releasing transaction (it never takes the line's lock) and, the release rolled back, is refused by `bank_statement_line_claim_line_uq` | Never two live claims or movements of the line; the live claim is the live movement's; no deadlock; after the void and the match's removal a new movement `201` | api |
| TC-TRE-012-09 | The line's reference once per bank account and kind (E10, BR-TRE-018) | Two lines of one statement with the slips `DEP-9` and `dep-9` | A deposit from the first line; one from the second with the line's reference; again with `bankReference` `DEP-9B` | `201`; `409 TRE_REFERENCE_DUPLICATE` with the first movement's type and id; `201` | One movement after the refusal | api |
| TC-TRE-012-05 | Permissions, replay, tenant isolation | Tenants A and B | As a user with `bank_movement.create` and not `bank.reconcile`; as one with `bank.reconcile` only; the same key and body twice; as B on A's statement and line | `403` with `bank.reconcile`; `403` with `bank_movement.create`; the stored `201`, one movement; `404 RESOURCE_NOT_FOUND` | Nothing written by the refusals | api |
