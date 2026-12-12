### UC-TRE-015: Record a card settlement

**Goal:** The treasurer records what a card processor paid for the card sales, with its commission, and the card receivable goes down by what was settled.

**Description:** Records the payout and posts its entry `IN` in the same transaction through `ledger.api.Postings` (BR-TRE-014): line 1 the debit of the net on the bank account's ledger account, line 2 the debit of the commission on the account the system role `CARD_FEES` names (no line when it is 0), line 3 the credit of the gross on the account the role `CARD_RECEIVABLES` names. The commission's IVA, if the processor charges any, stays inside the commission until the accountant answers a-31: today it is all expense, and no IVA credit is taken. Which account `CARD_FEES` names is a-33; whether the processor withholds IVA or ISR from the payout, which this entry has no line for, is a-34. The gross may not exceed the card receivables still unsettled, the balance of the `CARD_RECEIVABLES` account (read through `ledger.api.AccountLines.balance`) both up to the settlement's date and over all dates; the company's settlements are taken one at a time (a transaction-level advisory lock per company, as `auth` does for its user changes), so two settlements cannot both use the same balance. **How the unsettled amount is known** (Claude's choice for the user): the account's balance, not a list of the card sales a settlement clears. Reasons: a processor pays a batch whose sales the company does not pick one by one (a payout mixes days and branches), the account holds only card sales and their settlements while the role names it, and its balance is what the books say is owed by the processors; a list of sales would need a sales-to-settlement link the processors' reports do not give. It is not a bank movement (BR-TRE-004, BR-TRE-005). **It is recorded only from its payout line on an imported statement, and matched with it at once** (the user's decision 2026-11-26): the bank account is the statement's, the net is the line's amount, and there is no settlement without a line nor one matched later.

| Field | Value |
|---|---|
| Primary Actor | Treasurer |
| Trigger | "Registrar liquidación de tarjetas" on a pending statement line above zero (the statement's page, UC-TRE-019); fills the dialog; "Registrar" |

**Preconditions:** Permissions `bank.read`, `bank.reconcile` and `bank_movement.create`; for the pickers `dimension.read`. A pending payout line above zero in a statement where matching is allowed (BR-TRE-011). The roles `CARD_RECEIVABLES` and `CARD_FEES` (when the commission is above 0) name accounts; an open period for the date.

**Postconditions (Success):** A settlement `REGISTRADA`; its entry `POSTED` with origin `TREASURY`, document `CARD_SETTLEMENT`, purpose `MAIN`, type `IN`, `reference` the processor's reference; the bank account marked as having movements (BR-TRE-008); a match of the payout line and the entry's line 1, the line `CONCILIADA`, the statement's version one higher; an `audit_event` `card_settlement.create` (INFO) with the bank account, the processor, its reference, gross, commission, net and the entry's number, the ledger's `journal_entry.post`, and `bank_match.create`.

**Rules:** BR-TRE-014, BR-TRE-015, BR-TRE-016, BR-TRE-008, BR-COA-007, BR-JRN-013, BR-SAL-035, BR-APR-005

**Revision 14f stage 2** (2026-12-11, BR-TRE-014 as revised; c-50 a provisional): the body may carry `vatWithheld`, the IVA the processor withheld; the net is the gross less the commission less it (E10 when nothing is left, checked before the line's amount, E8); step 4 reads the role `VAT_WITHHELD_RECEIVED`'s account when it is above 0 (E6 with that role); the entry debits it after the commission's line (or as line 2) and credits the gross last; the response and UC-TRE-016/017 carry `vatWithheld`, and a void (UC-TRE-018) reverses its line with the others. The dialog suggests 15 % of the IVA inside the gross (slice 14f stage 4).

**Prototype:** none: card sales post to `112010103` "Tarjetas por liquidar - POS" (`postSale38` L10972-10974) and nothing ever settles them (prototype-scout 2026-11-26).

**Lock order:** the bank account (`markUsed` on its first movement, else `FOR SHARE`) → the statement `FOR NO KEY UPDATE`, its previous `FOR SHARE` and the line `FOR UPDATE` → the company's settlement lock (`pg_advisory_xact_lock` of `treasury.card-settlement:<tenant>`) → the balances read → `Postings.post` (the accounts and dimensions shared, the period shared, the `IN` counter).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Registrar liquidación de tarjetas" on a pending line above zero: the bank account is the statement's and the net the line's amount, both fixed; the date the line's (changeable up to the month end or today, whichever comes first); the processor's reference the line's (changeable); the user types the processor, the gross and the commission, whose difference must be the line's amount, the concept and the dimensions; "Registrar" |
| 2 | Web | Sends `POST /api/v1/card-settlements` with the body, `statementLineId`, and an `Idempotency-Key` |
| 3 | System | Checks `bank.reconcile` besides the endpoint's `bank_movement.create` (E1); validates the body (types, limits; `fee` below `gross`; unknown fields refused) |
| 4 | System | In one transaction, in the lock order above: the bank account the company's, active and in GTQ (E3; `markUsed` on its first movement); the statement and the line (E8: the line pending, above zero, of that bank account, in a statement where matching is allowed; the net equal to the line's amount; the date within the line's date and the earlier of the statement's month end and today); the dimension values the company's; the roles' accounts (`SystemAccounts.accountFor`, E6); takes the company's settlement lock; reads the `CARD_RECEIVABLES` account's balance up to the date and over all dates (E5) |
| 5 | System | Posts the entry through `Postings.post` (UC-JRN-001's checks: the accounts posting and active, the dimensions each line requires and their state, the period of the date open, the next `IN` number; E7); inserts the settlement `REGISTRADA` with its entry and its line; inserts the match of the line and the entry's line 1, sets the line `CONCILIADA`, raises the statement's version; inserts the `audit_event`s |
| 6 | System | Answers `201` with the settlement (`statementLine` and `match` set), `Location` and `ETag` |
| 7 | Web | Shows "Se registró la liquidación {número de partida}." and opens its page (UC-TRE-017) |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Without `bank_movement.create`: `403` with `params.permission` = `bank_movement.create`; with it but without `bank.reconcile`: `403` with `bank.reconcile` |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-TRE-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Every field error in one answer: `REQUIRED` (`statementLineId`, `bankAccountId`, `date`, `processor`, `processorReference`, `gross`, `fee`, `concept`), `INVALID_FORMAT` (a date, a UUID, an amount not an integer), `OUT_OF_RANGE` (`gross` below 1 or above 1 000 000 000 000; `fee` below 0 or not below `gross`, with `params.max`; `date` after today), `TOO_LONG` (`processor` over 80, `processorReference` over 30, `concept` over 200), `UNKNOWN_FIELD` (`net`, `status`, or an unknown field) |

**E3: The bank account cannot be used** (at Step 4) `VALIDATION_FAILED` (BR-TRE-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | On `bankAccountId`: `REFERENCE_NOT_FOUND` (not a bank account of the company), `REFERENCE_INACTIVE`; a dimension id not a value of its kind: `REFERENCE_NOT_FOUND` on its field |

**E4: Waited too long for a lock** (at Step 4) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another settlement of the company, a close of the period or another writer holds a lock past the timeout: `503` with `Retry-After: 1`; nothing is saved |

**E5: Above the unsettled card receivables** (at Step 4) `TRE_CARD_SETTLEMENT_ABOVE_RECEIVABLE` (BR-TRE-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The gross is above the `CARD_RECEIVABLES` account's balance up to the date, or over all dates. Answers `422` with `params.gross` and, for a holder of `report.read` only, `params.available` (the lower of the two; the account's balance, which the screen too shows only with `report.read`, fix round of 10a, security review INFO-4); nothing is saved |
| 2 | Web | Says the card sales pending settlement total Q{available} |

**E6: A role names no account** (at Step 4) `TRE_SYSTEM_ACCOUNT_MISSING` (BR-COA-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `CARD_RECEIVABLES`, or `CARD_FEES` with a commission above 0, names no account. Answers `422` with `params.role`; nothing is saved |
| 2 | Web | Points a holder of `account.update` to "Cuentas del sistema" (UC-COA-007) |

**E7: The posting is refused** (at Step 5) `JRN_PERIOD_MISSING`, `JRN_PERIOD_CLOSED`, `JRN_ACCOUNT_INACTIVE`, `JRN_LINE_DIMENSION_REQUIRED`, `JRN_LINE_DIMENSION_INACTIVE` (BR-JRN-013)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The ledger's answer, unchanged; `line` 1 the bank's, 2 the commission's (or the receivable's when there is no commission line), 3 the receivable's. Nothing is saved and no number is taken Since slice 13b this document stays in its own month: a closed month still refuses it (strict `Postings.checkPeriod`, UC-JRN-001 A-late step 3). |

**E8: The statement line cannot be used** (at Step 4) `TRE_LINE_AMOUNT_MISMATCH`, `TRE_LINE_STATUS_INVALID`, `TRE_STATEMENT_STATUS_INVALID`, `TRE_STATEMENT_PREVIOUS_OPEN` (BR-TRE-015, BR-TRE-016)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `statementLineId` names no line of the company: `400` with `REFERENCE_NOT_FOUND` on it. The net is not the line's amount, or the line is below zero (`422 TRE_LINE_AMOUNT_MISMATCH` with `lineAmount`, `amount` the net and `kind` `CARD_SETTLEMENT`); the line or the statement takes no match (as UC-TRE-011 E3 and E4); the line's bank account is not `bankAccountId` (`TRE_LINE_STATUS_INVALID` with `OTHER_ACCOUNT`); the line already gave a registered settlement (`SETTLED`) or a live bank movement (`POSTED`, BR-TRE-016, fix round of 10a; since 10a-2 stage 1 also a live deposit correction, `POSTED` with `CASH_DEPOSIT_CORRECTION`, the line's live claim; a cheque's return, `RECEIPT_RETURN`, with stage 2), both with `documentType` and `documentId`, also after that document's match was removed; the date outside the line's window, the later of the line's date and the first day of the month of the statement it is matched in, to the earlier of that month's end and today (`400` with `OUT_OF_RANGE` on `date`; the window UC-TRE-012 shares; a date after today is refused first by E2, with `params.max` today) |

**E9: Missing, replayed or reused key** (at Step 2) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-TRE-003 E5: a replay answers the stored `201`, with no second settlement or entry |

**E10: The withholding leaves the bank nothing** (at Step 4, since slice 14f) `TRE_SETTLEMENT_VAT_WITHHELD_TOO_HIGH` (BR-TRE-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The commission plus the IVA withheld is not below the gross: `422` with `params.gross`, `params.fee`, `params.vatWithheld` and `params.max` (the gross less the commission less 1); nothing is saved |
| 2 | Web | Marks "IVA retenido" with the highest it allows |

#### Alternative Flows

**A1: No commission** (at Step 5)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `fee` 0: the entry has two lines, the bank's debit and the receivable's credit, and `CARD_FEES` is not read |

#### API Endpoint

`POST /api/v1/card-settlements`: synchronous. **`Idempotency-Key` required** (it posts an entry). Body: `bankAccountId`, `date`, `processor` (1 to 80, trimmed), `processorReference` (1 to 30, trimmed), `gross`, `fee` (cents), since slice 14f `vatWithheld` (cents, 0 or more, optional: absent or `null` is 0; the IVA the processor withheld, BR-TRE-014 as revised), `concept` (1 to 200), `statementLineId` (required: the payout line; `bankAccountId` must be its statement's), and optionally `branchId`, `costCenterId`, `businessLineId`, `projectId`. `@RequiresPermission("bank_movement.create")` and the service requires `bank.reconcile` (E1).

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "statementLineId": "0193e2a0-1c00-7a10-8c01-000000000l07", "bankAccountId": "0193c1a0-2b00-7a10-8c01-000000000k01", "date": "2026-11-04", "processor": "VisaNet", "processorReference": "LIQ-20261104-0032",
  "gross": 1250000, "fee": 43750, "concept": "Liquidación de ventas con tarjeta del 01/11/2026 al 03/11/2026",
  "branchId": "0193c1a0-1b00-7a10-8c01-000000000b01" }
```

**Sample Response** `201`, `Location: /api/v1/card-settlements/{id}`, `ETag: "1"`: the settlement's shape with `net` 1206250, `status` `REGISTRADA`, `entry` `{ "number": "IN-2026-000052", "status": "POSTED" }`, `statementLine` `{ id, statementId }` and `match` `{ id, statementId, year: 2026, month: 11 }`.

**Error codes:** `VALIDATION_FAILED` (400), `TRE_CARD_SETTLEMENT_ABOVE_RECEIVABLE` (422), `TRE_SYSTEM_ACCOUNT_MISSING` (422), `TRE_SETTLEMENT_VAT_WITHHELD_TOO_HIGH` (422, 14f), `TRE_LINE_AMOUNT_MISMATCH` (422), `TRE_LINE_STATUS_INVALID` (409), `TRE_STATEMENT_STATUS_INVALID` (409), `TRE_STATEMENT_PREVIOUS_OPEN` (409), `JRN_PERIOD_MISSING` (409), `JRN_PERIOD_CLOSED` (409), `JRN_ACCOUNT_INACTIVE` (422), `JRN_LINE_DIMENSION_REQUIRED` (422), `JRN_LINE_DIMENSION_INACTIVE` (422), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-015-01 | Record on screen | The treasurer; card sales of Q500.00 at the counter (UC-SAL-003 A11) in the first demo company; `CARD_FEES` named; a statement the spec imports with a payout line of Q482.50 | "Registrar liquidación de tarjetas" on the line, gross Q500.00, commission Q17.50, "Registrar" | The notice with the entry's number; the line under "Conciliadas"; the settlement's page shows net Q482.50 | In `finally` the match is removed, the finance manager voids it and the lines are discarded | e2e |
| TC-TRE-015-02 | The entry and its match | `CARD_RECEIVABLES` on `112010103` with a balance of 1 500 000; `CARD_FEES` on a company account; a payout line of 1 206 250 | The sample | `201`, `Location`, `ETag: "1"` | `net` 1206250; the entry `IN` posted, origin `TREASURY`, document `{ CARD_SETTLEMENT, id, MAIN }`, `reference` the processor's; line 1 debit 1206250 on the bank's ledger account, line 2 debit 43750 on `CARD_FEES`'s, line 3 credit 1250000 on `112010103`, each with the branch; the card receivable's balance 250000 after; the bank account's `hasMovements` true; a live match of the line and line 1, the line `CONCILIADA`, the statement's version +1; `card_settlement.create`, `journal_entry.post` and `bank_match.create` | api |
| TC-TRE-015-03 | The unsettled amount (E5) | `CARD_RECEIVABLES` balance 100 000, of which 30 000 from a sale dated after the 4th; payout lines for each settlement below | A settlement of 100 000 dated the 4th; of 70 000 dated the 4th; then of 30 001 dated today; two settlements of 20 000 at once on the rest | `422 TRE_CARD_SETTLEMENT_ABOVE_RECEIVABLE` with `available` 70000; `201`; `422` with `available` 30000; both `201` only if the balance allows both, else one `201` and one `422` | Never a settlement above the balance: the settlements serialised; a card sale voided after its settlement leaves the account below zero, which no settlement can then use | api |
| TC-TRE-015-04 | No commission, roles missing | `CARD_FEES` without an account; payout lines of the nets | `fee` 0; `fee` 100; `CARD_RECEIVABLES` cleared too and `fee` 0 | `201` with a two-line entry; `422 TRE_SYSTEM_ACCOUNT_MISSING` with `role` `CARD_FEES`; `422` with `CARD_RECEIVABLES` | Nothing saved by the refusals, no number taken | api |
| TC-TRE-015-05 | The payout line (E8) | A line of 1 206 250; a line of −500; a matched line; a line of another bank account; a statement whose previous is open; no line | The sample with the first line; with the net 1 206 249; on the line below zero; on the matched one; on the other account's; in that statement; without `statementLineId`; with an unknown one; a date before the line's; (the clock on the 26th, a line of the 20th) a date the day after today, then today | `201` with `statementLine` and `match` set, the line `CONCILIADA`; `422 TRE_LINE_AMOUNT_MISMATCH` twice; `409 TRE_LINE_STATUS_INVALID` with `MATCHED` and `OTHER_ACCOUNT`; `409 TRE_STATEMENT_PREVIOUS_OPEN`; `400` with `REQUIRED` and `REFERENCE_NOT_FOUND` on `statementLineId`; `400` with `OUT_OF_RANGE` on `date`; `400` with `OUT_OF_RANGE` on `date` (`max` today), then `201` dated today | The statement's version +1 for the first only; nothing saved by the refusals (BR-TRE-015 as revised 2026-11-27) | api |
| TC-TRE-015-06 | Validation and the ledger | A closed period; an expense account for `CARD_FEES` that requires a cost centre | Each missing field; `fee` equal to `gross`; `"net": 1`; a closed period's date; no cost centre | `400` with the field codes of E2; `409 JRN_PERIOD_CLOSED`; `422 JRN_LINE_DIMENSION_REQUIRED` with `line` 2 | Nothing saved | api |
| TC-TRE-015-07 | Replay, isolation, permission | Tenants A and B | The same key and body twice; another body with that key; as B on A's bank account and line; as the auditor; as a user with `bank_movement.create` and not `bank.reconcile` | The stored `201`, one settlement, one match; `422 IDEMPOTENCY_KEY_REUSED`; `400` with `REFERENCE_NOT_FOUND` on `bankAccountId` and `statementLineId`; `403` with `bank_movement.create`; `403` with `bank.reconcile` | | api |
| TC-TRE-015-08 | The database keeps the settlement and its entry | A recorded settlement | As the owner role: a settlement with no `statement_line_id`, or whose net is not its line's amount; whose net is not gross less fee; whose entry names another document, or debits another account on line 1, or credits another than the role's; a change of the gross; a delete; its entry voided alone; its match written in a savepoint, with the match's and the line's guards off (the settlement's own test that the match is of its transaction, `xmin`, owed from stage 2); a settlement of a line that gave a live bank movement (BR-TRE-016, fix round of 10a); (10a-2) a settlement without its line's claim | The database refuses each | The checks, the guard and the deferred agreement checks name the failure; no delete grant. Since 10a-2 the forge writes the payout line's claim as `StatementPostings` does (without it the forge itself fails at commit), and a settlement of a line that gave a live movement (the movement's match removed first) meets the line's live claim, `bank_statement_line_claim_line_uq` (the guard's pairwise check, which refused it before, is removed) | api |
| TC-TRE-015-09 | A voided settlement frees its line (BR-TRE-016) | A settlement voided (its match removed by the void); then a deposit recorded from its line and its match removed | A movement from the line; a settlement from it | `201`; `409 TRE_LINE_STATUS_INVALID` `POSTED` with `documentType` `BANK_MOVEMENT` | A line whose settlement lives refuses a movement (`POSTED`, `CARD_SETTLEMENT`), TC-TRE-015-05 | api |
| TC-TRE-015-11 | The IVA withheld (BR-TRE-014 as revised; slice 14f) | Card sales of 2 000 000; payout lines of 1 186 161 and 49 000; the role `VAT_WITHHELD_RECEIVED` first naming no account | Gross 1 250 000, fee 43 750, `vatWithheld` 20 089 (15 % of the IVA inside); the role named, the same; gross 50 000, fee 0, `vatWithheld` 1 000 | `422 TRE_SYSTEM_ACCOUNT_MISSING` with `role` `VAT_WITHHELD_RECEIVED`; `201` with `net` 1 186 161 and `vatWithheld` 20 089; `201` | Lines bank 1 186 161 Dr, fees 43 750 Dr, 112020106 20 089 Dr, receivables 1 250 000 Cr; without a fee the withholding is line 2; the row keeps the role's account; the audit event names it | api |
| TC-TRE-015-12 | What the withholding refuses (E2, E8, E10) | A payout line of 10 000 | Gross 10 000, fee 500, `vatWithheld` 9 500; `vatWithheld` -1; `"x"`; 100 (the net 9 900 not the line's); `null` | `422 TRE_SETTLEMENT_VAT_WITHHELD_TOO_HIGH` with `max` 9 499; `400 OUT_OF_RANGE`; `400 INVALID_FORMAT`; `422 TRE_LINE_AMOUNT_MISMATCH` with `amount` 9 900; `201` with `vatWithheld` 0 | Nothing saved by the refusals | api |
| TC-TRE-015-13 | The database keeps the withholding (slice 14f) | A statement with pending payout lines | As the owner role: a withholding with the role naming no account, or on another account; with no account; the net not the gross less both; the commission and the withholding not below the gross; the entry's withholding line on another account; a void that changes the withholding; then as the application writes it, with and without a commission | Each refused; the last two pass | The refusing check's own text (`card_settlement_guard`, `card_settlement_vat_withheld_account_ck`, `card_settlement_net_ck`, `card_settlement_amounts_ck`, `card_settlement_entry_agrees`); in TC-TRE-015-08's test | api |
| TC-TRE-015-10 | The balance only for `report.read` (fix round of 10a) | 70 000 of card sales; a payout line of 100 000 | A settlement of 100 000 by a holder of `report.read`, and by one without | `422 TRE_CARD_SETTLEMENT_ABOVE_RECEIVABLE` with `available` 70 000; the same with `gross` only | | api |
| TC-TRE-015-14 | The IVA withheld on screen (E10; slice 14f stage 4) | A card sale of the seeded cashier at the counter; its payout line the gross less Q1.75 and 15 % of the IVA inside the gross | From the line, the processor and the gross; "Usar sugerido"; "Registrar" | Before it the whole difference reads as the commission and the suggestion is offered; after it "IVA retenido" filled, the commission Q1.75; the settlement's page and the list show the IVA withheld beside the commission | The finance manager voids the settlement and the sale, the session is closed and the statement discarded, in `finally` | e2e |
