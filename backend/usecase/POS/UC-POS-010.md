### UC-POS-010: Correct a deposit of a closed session

**Goal:** A person other than the cashier and the deposit's author puts right, in the books, a deposit of a closed session that the bank credited to another of the company's accounts, with another amount or not at all, without touching the session's close.

**Description:** Designed and built with increment 10a-2 (2026-11-27, the user's approved list; BR-POS-009). A deposit `PENDIENTE_CONCILIACION` of a `CERRADA` session, made before its close (frozen in its figures) or after it (UC-POS-004 A3), is never voided once the bank has acted on it: it is corrected. Three kinds: **`OTRA_CUENTA`** ("Se acreditó en otra cuenta"), the bank credited another active bank account of the company in GTQ: the entry `TB` debits that account's ledger account and credits the deposit's bank's; **`FALTANTE`** ("Se acreditó menos o nada"), the bank credited less, or nothing: the entry `EG` debits the account the role `CASH_DIFFERENCE` names and credits the deposit's bank's; **`SOBRANTE`** ("Se acreditó más"): the entry `IN` debits the deposit's bank's and credits the `CASH_DIFFERENCE` account. Each entry is of origin `SALES`, document `CASH_DEPOSIT_CORRECTION`, purpose `MAIN`, posted in the same transaction through `ledger.api.Postings` (ADR-0016), with a reason. It is dated the correction day, today in Guatemala; recorded from a bank statement line (A1) it is matched with that line at once, as UC-TRE-012 does for a bank movement, and dated in the line's window instead (BR-TRE-015: never after today, as revised 2026-11-27). The session's frozen figures, its `toDeposit` and the deposit's row never change; the deposit's page shows its corrections and what it still credits its own bank account (`credited`). A deposit takes several corrections, bounded so that `credited` (its amount, less its live `OTRA_CUENTA` and `FALTANTE` corrections, plus its live `SOBRANTE` ones) never falls below zero and its live overages add up to at most its amount (BR-POS-009). The session's cashier never corrects their own session's deposits, and whoever recorded the deposit (`cash_deposit.created_by`: its cashier, or after the close a supervisor, UC-POS-004 A3) never corrects it (E5; the user's decision of 2026-11-27 on the security review's H1). **Slice 14e** (BR-POS-009 as revised): only a deposit made before 14e is corrected; a deposit in transit answers `409 POS_DEPOSIT_IN_TRANSIT` (E7) and is confirmed instead (UC-POS-021).

**Why these entry types** (Claude's choice for the user): the money of an `OTRA_CUENTA` correction moves between two of the company's bank accounts, which treasury posts as `TB` (BR-NUM-001); a shortage and an overage are posted as a close's difference is, `EG` and `IN` against "Diferencias de caja" (BR-POS-006). No new type and no new series: a correction is known by its entry's number, as a bank movement is. **Why deposits made after the close too** (the user's decision of 2026-11-27, accepting the design's proposal): the user's list of races includes a correction against a deposit's void, which only a deposit made after the close can meet; and an amount the bank did not credit cannot be put right by voiding such a deposit and depositing again (the safe's remainder, `toDeposit`, would keep cash that is not there). A deposit made after the close is still voided by UC-POS-006 A3 while it has no live correction. **The user's decisions of 2026-11-27** (answers to the design) also fix: the session's cashier voids no correction either (UC-POS-011 E5); from a statement line the date is the line's window (BR-TRE-015), not today; an overage is capped at the deposit's amount (E8); an amount correction from a line is only the deposit's first live correction (E11); and **no review** above the company's cash-difference limit (BR-POS-007): a correction of any size posts at once, because it is already a second person's act (never the cashier's nor the deposit's author's), audited CRITICAL, and voidable by a third person (UC-POS-011). **The user's decision of 2026-11-27 on the security review** (H1, recommended): the deposit's author does not record a correction of it either, so one person cannot record an after-close deposit, write it off as a shortage and match the two away (UC-TRE-011 A5); only the record is in scope, since the void already bars the correction's author and the session's cashier (UC-POS-011 E4, E5).

| Field | Value |
|---|---|
| Primary Actor | Cash supervisor |
| Trigger | "Corregir depósito" on a deposit of a closed session's page; or "Corregir depósito de caja" on a pending line of a bank statement's page (A1) |

**Preconditions:** Permissions `cash.read` and `cash.operate`; `bank.read` to name another bank account (`OTRA_CUENTA`); `bank.read` and `bank.reconcile` to record from a statement line. The caller is not the session's cashier nor the deposit's author. The session `CERRADA`; the deposit `PENDIENTE_CONCILIACION`. For `FALTANTE` and `SOBRANTE`, the `CASH_DIFFERENCE` role names an account. An open period for the date.

**Postconditions (Success):**

- A correction `REGISTRADA` of the deposit with its kind, amount, accounts, date, reason and, for `OTRA_CUENTA`, the other bank account (marked as having movements, BR-TRE-008); from a line, the line it was recorded from.
- Its entry `POSTED`: type `TB`, `EG` or `IN` by the kind, origin `SALES`, document `CASH_DEPOSIT_CORRECTION`, purpose `MAIN`, the next number of its type for the date's year, `reference` the deposit's slip reference.
- The deposit's `credited` lower (`OTRA_CUENTA`, `FALTANTE`) or higher (`SOBRANTE`) by the amount; the session's figures, `toDeposit` and the deposit's row unchanged.
- From a line: a match `ACTIVA` of the line with the correction's line 1 (and, for an amount, with the deposit's line 1), the line `CONCILIADA` and claimed by the correction (BR-TRE-016), the statement's version one higher, and the `audit_event` `bank_match.create`.
- An `audit_event` `cash_deposit_correction.record`, CRITICAL for `FALTANTE` and `SOBRANTE` (a cash difference, BR-AUD-002) and INFO for `OTRA_CUENTA`, with the session's number, the deposit's slip reference and amount, the kind, the amount, the other bank account's name, the reason and the entry's number; the ledger's `journal_entry.post`.

**Rules:** BR-POS-009, BR-POS-001, BR-POS-002, BR-TRE-008, BR-TRE-011, BR-TRE-015, BR-TRE-016, BR-COA-007, BR-DIM-002, BR-JRN-001, BR-JRN-004, BR-JRN-011, BR-JRN-013, BR-JRN-014, BR-PER-004, BR-NUM-001, BR-AUD-002, BR-APR-005

**Prototype:** none: the prototype's declared deposit stays `PENDIENTE_CONCILIACION` forever and nothing adjusts a closed session (`deposit38` L10993, `closeCash38` L10994; prototype-scout 2026-11-27). Built with 10a-2, not in the prototype: the parity table "Caja y cierre".

**Period and holds:** the correction's date (today, or the line's window) must be in an open period, checked by `Postings.post` (E13). It adds no `ledger.api.PeriodHolds`: it posts at once and nothing waits for an outside party; a session `EN_REVISION`, which holds its period (BR-POS-007), takes no correction (E6); its void reverses on the entry's date, so a period closed since refuses it (UC-POS-011 E9).

**Lock order:** the session `FOR SHARE` → the deposit `FOR NO KEY UPDATE` (its corrections read under it) → the bank accounts in id order (the deposit's `FOR SHARE`; for `OTRA_CUENTA` the other one, through `markUsed` `FOR NO KEY UPDATE` on its first movement, else `FOR SHARE`) → from a line, `treasury.api.StatementPostings.lockLine` (the statement's previous `FOR SHARE`, the statement `FOR NO KEY UPDATE`, the line `FOR UPDATE`, then the deposit's entry `FOR SHARE` when it is matched too) → `Postings.post` (the accounts and dimensions shared, the period shared, the `TB`, `EG` or `IN` counter) → `StatementPostings.claimAndMatch` → the insert ("Entities", "Deposit corrections", "Lock order").

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | On a closed session's page, clicks "Corregir depósito" on a deposit (shown to who holds `cash.read` and `cash.operate`, disabled with the reason for the session's cashier and for the deposit's author). The dialog names the deposit (Fecha, Cuenta bancaria for `bank.read`, Boleta, Monto) and its "Acreditado en su cuenta" (`credited`), and asks "¿Qué hizo el banco?": "Se acreditó en otra cuenta" (only for `bank.read`: "Cuenta donde se acreditó", the company's other active bank accounts), "Se acreditó menos o nada" or "Se acreditó más"; "Monto"; "Motivo" (required, up to 500); for a shortage or an overage the cost centre, business line and project of "Diferencias de caja" as the close proposes them (the account's flags and defaults read through UC-COA-010 with `systemRole=CASH_DIFFERENCE`, the values through UC-DIM-005: `account.lookup` and `dimension.lookup` serve the dialog, BR-AUTH-017, 2026-12-21). It says the entry posts today and that the session's close does not change. Confirms |
| 2 | Web | Sends `POST /api/v1/cash-sessions/{id}/deposits/{depositId}/corrections` with `{ kind, amount, targetBankAccountId?, reason, costCenterId?, businessLineId?, projectId? }` and an `Idempotency-Key` |
| 3 | System | Validates the body (E3); for `OTRA_CUENTA` checks the session holds `bank.read`, and with `statementLineId` `bank.read` and `bank.reconcile` (E4) |
| 4 | System | In one transaction: locks the session `FOR SHARE` by its id; checks the caller may see it (E2: `cash.read`), is not its cashier (E5, `CASHIER`) and that it is `CERRADA` (E6); locks the deposit `FOR NO KEY UPDATE` (of that session, E2), checks the caller did not record it (E5, `DEPOSIT_AUTHOR`) and that it is `PENDIENTE_CONCILIACION` (E7); reads its live corrections and computes `credited` and its live overages; checks the amount (E8) |
| 5 | System | Reads the deposit's bank account `FOR SHARE` (its ledger account is the deposit's `debit_account_id`, frozen since its first movement, BR-TRE-002); for `OTRA_CUENTA` the other bank account (`BankAccounts.find`): the company's, active, in GTQ, not the deposit's (E9); on its first movement `markUsed(id, ledgerAccountId)`, else read `FOR SHARE` and checked active and on the same ledger account (BR-TRE-008); both in id order |
| 6 | System | For `FALTANTE` and `SOBRANTE` reads the `CASH_DIFFERENCE` role's account (E10) |
| 7 | System | Posts the entry through `Postings.post` with UC-JRN-001's checks (E13): dated today in Guatemala; `reference` the deposit's slip reference; `concept` "Corrección del depósito {boleta} de la caja {CAJ} · {acreditado en otra cuenta, faltante o sobrante}", cut at 200; `OTRA_CUENTA` (`TB`): line 1 the debit on the other bank account's ledger account, line 2 the credit on the deposit's bank's; `FALTANTE` (`EG`): line 1 the credit on the deposit's bank's, line 2 the debit on the `CASH_DIFFERENCE` account; `SOBRANTE` (`IN`): line 1 the debit on the deposit's bank's, line 2 the credit on the `CASH_DIFFERENCE` account; both lines for the amount, with the session's branch and the dimensions the body names (BR-DIM-002: none filled in); each line's description "Corrección boleta {boleta}"; line 1 is always the bank account whose statement shows the correction |
| 8 | System | Inserts the correction `REGISTRADA` with its entry, accounts and date; inserts the `audit_event` `cash_deposit_correction.record`; stores the answer for the key. Commits |
| 9 | System | Answers `201` with the session (UC-POS-002's shape; the deposit in its `cashDeposits` with the new correction and its `credited`), `Location: /api/v1/cash-sessions/{id}` and `ETag` |
| 10 | Web | Shows "Se registró la corrección del depósito con la partida {número}; acreditado en su cuenta: Q…." and the page |

#### Error Flows

Every refusal saves nothing and takes no number.

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Without `cash.operate`: `403` with `params.permission` = `cash.operate`; with it and without `cash.read`, another person's session answers E2 and the caller's own E5 |

**E2: Not found** (at Step 4) [api] `RESOURCE_NOT_FOUND` (ADR-0004, BR-POS-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The session or the deposit does not exist, belongs to another tenant, the deposit is not of that session, an id is not a UUID, or the caller holds `cash.operate` without `cash.read` and the session is not their own. Answers `404` |

**E3: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-POS-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Every field error in one answer: `REQUIRED` on `kind`, on a missing, `null` or blank `reason`, on `amount` without `statementLineId`, and on `targetBankAccountId` for `OTRA_CUENTA` without `statementLineId`; `NOT_ALLOWED_VALUE` on a `kind` outside the three, on `targetBankAccountId` for another kind or with `statementLineId` (the line's bank account is the other account), on `amount` with `statementLineId` (the line gives it), and on `date` without `statementLineId` (a correction is dated today); the dimensions are accepted for every kind; `INVALID_FORMAT` on a UUID, a date or a non-integer amount; `OUT_OF_RANGE` on `amount` below 1 or above 1 000 000 000 000; `TOO_LONG` on `reason` over 500; `INVALID_FORMAT` on a `reason` with a line break or another control character (one line, as the database keeps it); `UNKNOWN_FIELD` on `status`, `entryId`, `bankAccountId` or an unknown field. Answers `400` |
| 2 | Web | Shows each error under its field; the dialog keeps the confirm button disabled until there is a kind, an amount and a reason |

**E4: Bank detail without its permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005; the user's standing rule "bank detail only with `bank.read`")

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An `OTRA_CUENTA` correction, or any recorded from a statement line, from a session without `bank.read`: `403` with `params.permission` `bank.read`; from a line without `bank.reconcile`: `403` with `bank.reconcile` (as UC-TRE-012 E1). Before any lock; nothing is saved. The accountant (`CONTADOR`, no `bank.read`) records a shortage or an overage without a line |
| 2 | Web | "Se acreditó en otra cuenta" is offered only for `bank.read`; "Corregir depósito de caja" on a statement line only for `bank.reconcile` |

**E5: The session's cashier or the deposit's author corrects it** (at Step 4) `POS_CORRECTION_SAME_PERSON` (BR-POS-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The caller opened the session (its `cashier_id`), the administrator included, also when a supervisor closed it (BR-POS-008): `422` with `params.role` `CASHIER`, checked on the session before its state (E6). Or the caller recorded the deposit (its `created_by`: a supervisor's after-close deposit, UC-POS-004 A3; the user's decision of 2026-11-27, security review H1), from a statement line too (A1): `422` with `params.role` `DEPOSIT_AUTHOR`, checked once the deposit is locked, before its state (E7). The database refuses both (`cash_deposit_correction_guard`, the author's clause since `V20261127160000__pos_correction_deposit_author`) |
| 2 | Web | "Corregir depósito" disabled with the reason: for the cashier "Usted es el cajero de esta caja: debe corregir sus depósitos otra persona.", for the deposit's author "Usted registró este depósito: debe corregirlo otra persona."; a refusal from the server shows the text of its `role` |

**E6: The session is not closed** (at Step 4) `POS_SESSION_NOT_CLOSED` (BR-POS-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The session is `ABIERTA` (its deposits are voided, UC-POS-006, and recorded again) or `EN_REVISION` (its count is not settled: a rejection reopens it). Answers `409` with `params.status` |
| 2 | Web | The page offers "Corregir depósito" only on a closed session |

**E7: The deposit is voided** (at Step 4) `POS_DEPOSIT_STATUS_INVALID` (BR-POS-002, BR-POS-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The deposit is `ANULADO` (a deposit made after the close and voided, UC-POS-006 A3, also when the void ran at once with this correction). Answers `409` with `params.status` |

**E8: Above what the deposit still credits** (at Step 4, or Step 3 of A1) `POS_CORRECTION_ABOVE_DEPOSIT` (BR-POS-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An `OTRA_CUENTA` or `FALTANTE` amount above `credited` computed under the deposit's lock (also when another correction took it first), or a `SOBRANTE` that would make the deposit's live overages exceed its amount. Answers `422` with `params.available` (the deposit's `credited`, or for an overage its amount less its live overages), `params.amount` and `params.kind` |
| 2 | Web | "El banco solo tiene acreditados Q… de este depósito en su cuenta." or "Un sobrante no puede pasar del monto del depósito (Q…): regístrelo como movimiento bancario." |

**E9: The other bank account cannot be used** (at Step 5) `VALIDATION_FAILED` (BR-POS-009, BR-TRE-008)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | On `targetBankAccountId`: `REFERENCE_NOT_FOUND` for an id that is not a bank account of the company; `REFERENCE_INACTIVE` for an inactive one, or one found inactive or on another ledger account once locked; `REFERENCE_NOT_ALLOWED` for the deposit's own bank account or one in another currency. Answers `400` |

**E10: The cash difference account is missing** (at Step 6) `SAL_SYSTEM_ACCOUNT_MISSING` (BR-COA-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A `FALTANTE` or `SOBRANTE` while the `CASH_DIFFERENCE` role names no account. Answers `422` with `params.role` `CASH_DIFFERENCE` |
| 2 | Web | Says the system account is missing and, for `account.update`, points to "Cuentas del sistema" (UC-COA-007) |

**E11: The statement line cannot be used** (at Step 3 of A1) `TRE_STATEMENT_STATUS_INVALID`, `TRE_STATEMENT_PREVIOUS_OPEN`, `TRE_LINE_STATUS_INVALID`, `TRE_LINE_AMOUNT_MISMATCH`, `TRE_MATCH_ITEM_INVALID`, `POS_DEPOSIT_HAS_CORRECTIONS` (BR-TRE-011, BR-TRE-015, BR-TRE-016, BR-POS-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `statementLineId` names no line of the company: `400` with `REFERENCE_NOT_FOUND` on it. The statement takes no match (as UC-TRE-011 E3). The line is matched, discarded, the opening line, of a later statement (UC-TRE-011 E4), not of the bank account the kind needs (`OTHER_ACCOUNT`: the other account's line for `OTRA_CUENTA`, the deposit's for an amount), or a live bank movement, card settlement, deposit correction or cheque's return was recorded from it (`POSTED` with `documentType` and `documentId`, BR-TRE-016, also after that document's match was removed): `409 TRE_LINE_STATUS_INVALID`. The line is not above zero, or for an amount it equals the deposit's (nothing to correct: match them, UC-TRE-011) or does not fit the kind (below the deposit for `SOBRANTE`, above it for `FALTANTE`): `422 TRE_LINE_AMOUNT_MISMATCH` with `lineAmount`, `amount` (the deposit's) and `kind`. For an amount, the deposit's own book item is in a live match or dated after the statement's month end: `422 TRE_MATCH_ITEM_INVALID` (`MATCHED`, `AFTER_MONTH`); or the deposit has a live correction already: `409 POS_DEPOSIT_HAS_CORRECTIONS` with `params.count` (a second correction of an amount is recorded without the line and matched in the reconciliation, UC-TRE-011). Nothing is recorded or matched |

**E12: A date outside the line's window** (at Step 3 of A1) `VALIDATION_FAILED` (BR-TRE-015, BR-POS-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `date` before the later of the line's date, the statement's month's first day and the deposit's date, or after the earlier of the month's end and today (BR-TRE-015 as revised 2026-11-27: the business date of the application's clock, in the application only; the database checks the month): `OUT_OF_RANGE` on `date` with `params.min` and `params.max`. A line dated after today has an empty window (`params.min` after `params.max`), its default date refused too. The database refuses a correction dated before its deposit too (the guard, since `V20261127160000__pos_correction_deposit_author`; a correction without a line is dated today, never before) |

**E13: The posting is refused** (at Step 7) `JRN_PERIOD_MISSING`, `JRN_PERIOD_CLOSED`, `JRN_ACCOUNT_INACTIVE`, `JRN_LINE_DIMENSION_REQUIRED`, `JRN_LINE_DIMENSION_INACTIVE` (BR-PER-004, BR-JRN-004, BR-JRN-011, BR-JRN-013)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The ledger's answer, unchanged: no period or a closed one for the date (`409`); an account inactive (`422`, its code); a dimension an account requires that the correction does not name, or an inactive one (`422`, `line` 1 the bank account the statement shows, 2 the other side). No line of a correction copies another entry's, so no exemption applies Since slice 13b: recorded from a bank statement line, the document stays in its month and a closed month refuses it (UC-JRN-001 A-late step 3); otherwise its entry posts today in the current month, the document keeping its date (BR-JRN-018). |

**E14: Missing, replayed or reused key** (at Step 2) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-POS-003 E5. A replay answers the stored `201`: no second correction, entry, number or match |

**E15: Waited too long for a lock** (at Steps 4 to 8) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another correction or its void, a deposit after the close or its void, a writer of a bank account, the statement or the line, the counter or a close of the period held past the lock timeout: nothing is saved, `503` with `Retry-After: 1` |

#### Alternative Flows

**A1: Recorded from a bank statement line, matched at once** (at Steps 1 to 8) (BR-TRE-011, BR-TRE-015, BR-TRE-016)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | On a statement's page (UC-TRE-019), a pending line above zero, "Corregir depósito de caja" (for `bank.reconcile`, `cash.read` and `cash.operate`); picks the deposit among the closed sessions' live deposits; the dialog proposes the kind: on another bank account's statement `OTRA_CUENTA` for the line's amount; on the deposit's own account a `FALTANTE` or `SOBRANTE` of the difference between the deposit and the line; the date the window's first day (the later of the line's date, the month's first day and the deposit's date), changeable up to the month end or today, whichever comes first |
| 2 | Web | Sends the body with `statementLineId` and `date`, without `amount` (and without `targetBankAccountId`: the line's bank account is the other one) |
| 3 | System | After Step 4's session and deposit, in treasury's order (`StatementPostings.lockLine`): the line's statement's previous `FOR SHARE` (`CERRADO` or none), the statement `FOR NO KEY UPDATE` (`ABIERTO`), the line `FOR UPDATE` (E11); for `OTRA_CUENTA` the other bank account is the line's, the amount the line's (E8 against `credited`); for an amount the deposit's entry line 1 is held `FOR SHARE` with it, the amount is the difference (E11), and the date is checked (E12) |
| 4 | System | After Step 7, `StatementPostings.claimAndMatch` inserts the match, claims the line for the correction (BR-TRE-016), sets it `CONCILIADA`, raises the statement's version and writes `bank_match.create`: for `OTRA_CUENTA` the line with the correction's line 1 (one to one); for an amount the line with the deposit's line 1 and the correction's line 1 (one line to two items: Q1,000.00 less Q100.00 is the Q900.00 the bank shows) |
| 5 | System | The correction stores `statement_line_id`; the session page names the line's month and statement only for `bank.read` |

**A2: Credited to another account and with another amount** (at Step 1) (BR-POS-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | A deposit of Q1,000.00 to "BI Monetaria" that the bank credited as Q900.00 to "Banrural": an `OTRA_CUENTA` of Q900.00 to Banrural, then a `FALTANTE` of Q100.00; the deposit's `credited` is then 0, Banrural's book shows the Q900.00 its statement shows, and "Diferencias de caja" the Q100.00 |

**A3: A deposit made after the close** (at Step 4) (BR-POS-002, BR-POS-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A deposit with `afterClose` true is corrected the same way; while it has a live correction its void is refused (UC-POS-006 E11), and once its corrections are voided (UC-POS-011) it is voided again as UC-POS-006 A3 says. Its `toDeposit` never changes with a correction: the cash is no longer in the safe |

**A4: The deposit's entry is already matched in a closed month** (at Step 7) (BR-TRE-013)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Not a refusal: the correction is a separate book item of the bank's ledger account, dated today, and the deposit's entry is not voided, so the closed reconciliation is not touched. The correction waits as an outstanding item of the month it is dated in until it is matched with the bank's line (UC-TRE-011, or A1) |

**A5: The bank credited nothing** (at Step 1) (BR-POS-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | A `FALTANTE` of the whole deposit, without a line (there is none). The deposit's item (a debit) and the correction's (a credit of the same amount) add up to zero: the treasurer matches them together with no line (UC-TRE-011 A5, the user's decision of 2026-11-27, built with 10a-2), so neither stays outstanding; until then both are listed under "Depósitos en tránsito" and "Cheques y pagos en circulación", cancelling out. The same for a deposit moved whole to another account: its item and the `OTRA_CUENTA`'s credit line on its account |

#### API Endpoint

`POST /api/v1/cash-sessions/{id}/deposits/{depositId}/corrections`: synchronous. `@RequiresPermission("cash.operate")`; the service requires `cash.read` (E2), and `bank.read` and `bank.reconcile` as E4 says. **`Idempotency-Key` required** (it posts to a bank account and takes a number: `API_CONVENTIONS.md`, section 8). **No `If-Match`:** it creates a correction and writes nothing of the session or the deposit; its bound is checked under the deposit's lock, as a deposit's under its session's (UC-POS-004), so there is no stale version to refuse. Accepted with the security review (L2, the user's call of 2026-11-27): two people on stale screens may each post the same correction with their own keys; both are bounded by `credited` under the deposit's lock, and either is voided by a third person (UC-POS-011). Body: `kind` (`OTRA_CUENTA`, `FALTANTE`, `SOBRANTE`), `amount` (cents; without a line only), `targetBankAccountId` (`OTRA_CUENTA` without a line only), `reason` (1 to 500), `statementLineId` (optional), `date` (with a line only; by default the window's first day), `costCenterId`, `businessLineId`, `projectId` (optional). Answers `201` with the session and `Location` the session's URL (a correction has no page of its own).

**The correction's shape**, in the deposit's `corrections` (UC-POS-002), newest first: `{ id, version, kind, amount, correctionDate, reason, status (REGISTRADA, ANULADA), targetBankAccount: { id, name, bankName } (OTRA_CUENTA, only for bank.read), entry: { id, number, status }, reversal: { id, number } or null, statementLine: { statementId, year, month } or null (only for bank.read), reconciliation: { year, month, statementStatus } or null (the live match of its entry's line 1, through treasury.api.BankReconciliations, for every reader, as a deposit's), createdAt, createdBy: { id, name }, voidReason, voidedAt, voidedBy }`. The deposit gains `credited` (cents: what it still credits its own bank account) and `corrections` (`[]` when none).

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "kind": "FALTANTE", "amount": 10000, "reason": "El banco acreditó Q900.00 de la boleta BOL-778812: un billete de Q100.00 rechazado por falso." }
```

**Sample Response** `201`, `Location: /api/v1/cash-sessions/{id}`, `ETag: "3"` (the session's, unchanged by a correction), the deposit only:

```json
{ "cashDeposits": [ { "id": "…", "slipReference": "BOL-778812", "amount": 100000, "status": "PENDIENTE_CONCILIACION", "credited": 90000,
                      "corrections": [ { "id": "…", "version": 1, "kind": "FALTANTE", "amount": 10000, "correctionDate": "2026-12-02",
                                         "reason": "El banco acreditó Q900.00 …", "status": "REGISTRADA",
                                         "entry": { "id": "…", "number": "EG-2026-000061", "status": "POSTED" }, "reversal": null,
                                         "statementLine": null, "reconciliation": null,
                                         "createdBy": { "id": "…", "name": "Tesorería Demo" } } ] } ] }
```

The entry: line 1 credits `111020101` 10000, line 2 debits the `CASH_DIFFERENCE` account 10000, both with the session's branch.

**Error codes:** `POS_CORRECTION_ABOVE_DEPOSIT` (422), `POS_CORRECTION_SAME_PERSON` (422), `POS_SESSION_NOT_CLOSED` (409), `POS_DEPOSIT_STATUS_INVALID` (409), `POS_DEPOSIT_HAS_CORRECTIONS` (409), `SAL_SYSTEM_ACCOUNT_MISSING` (422), `TRE_STATEMENT_STATUS_INVALID` (409), `TRE_STATEMENT_PREVIOUS_OPEN` (409), `TRE_LINE_STATUS_INVALID` (409), `TRE_LINE_AMOUNT_MISMATCH` (422), `TRE_MATCH_ITEM_INVALID` (422), `JRN_PERIOD_MISSING` (409), `JRN_PERIOD_CLOSED` (409), `JRN_ACCOUNT_INACTIVE` (422), `JRN_LINE_DIMENSION_REQUIRED` (422), `JRN_LINE_DIMENSION_INACTIVE` (422), `VALIDATION_FAILED` (400), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `SERVICE_UNAVAILABLE` (503), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

The changes of 10a-2 to the built UC-POS-002 and UC-POS-006, and to treasury's UC-TRE-012, UC-TRE-014, UC-TRE-015 and UC-TRE-021, are tested here (TC-POS-010-07, TC-POS-010-11, TC-POS-010-16, TC-POS-010-18), so those use cases keep their built status; UC-TRE-011 A5 is tested under its own use case (TC-TRE-011-11 to TC-TRE-011-13, moved there from TC-POS-010-19 to TC-POS-010-21 with the build, ids never reused), its case with a deposit and its correction in TC-POS-010-16. The api tests live in `integrations` (`integrations.pos`: `CashCorrectionApiTest`, `CashCorrectionVoidApiTest`), as the cash sessions' do.

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-POS-010-01 | Correction on screen | A session of the seeded cashier with a cash sale and a deposit, closed balanced by the spec | The treasurer opens the session; "Corregir depósito", "Se acreditó menos o nada", Q1.00, a reason; confirm | The notice with the EG number; the deposit shows the correction and "Acreditado en su cuenta" one quetzal lower | The cashier sees "Corregir depósito" disabled with the reason; the auditor sees the correction and no action; in `finally` the correction is voided by the accountant (UC-POS-011) | e2e |
| TC-POS-010-02 | A shortage posts and freezes nothing | A closed session with a deposit of 100 000 on a bank account, `CASH_DIFFERENCE` named; the clock moved a day after the close | The treasurer: `FALTANTE` 10000 | `201` | The entry `EG-<year>-…` `POSTED`, origin `SALES`, `document` `{ CASH_DEPOSIT_CORRECTION, id, MAIN }`, `reference` the slip, dated today (not the deposit's date): line 1 credit 10000 on the deposit's bank's ledger account, line 2 debit on the `CASH_DIFFERENCE` account, both with the session's branch; the deposit's `credited` 90000, its `status` and `version` unchanged; the session's frozen figures, `toDeposit` and `version` unchanged; one `audit_event` `cash_deposit_correction.record` CRITICAL with the fields of the postconditions; the ledger's `journal_entry.post` | api |
| TC-POS-010-03 | Another bank account (`OTRA_CUENTA`, E4, E9) | A closed session's deposit of 100 000 on account A; account B active in GTQ with no movements; an inactive account C; the accountant (`cash.read`, `cash.operate`, no `bank.read`) | The treasurer: `OTRA_CUENTA` 100000 to B; to A; to C; to a random id; without `targetBankAccountId`; the accountant `OTRA_CUENTA` to B | `201`; `400` with `REFERENCE_NOT_ALLOWED`, `REFERENCE_INACTIVE`, `REFERENCE_NOT_FOUND`, `REQUIRED` on `targetBankAccountId`; `403 AUTH_FORBIDDEN` with `bank.read` | The entry `TB`: line 1 debit on B's ledger account, line 2 credit on A's; B's `hasMovements` true (UC-TRE-004 then refuses a change of its ledger account); `credited` 0; `audit_event` INFO; the accountant's answer of UC-POS-002 shows the correction without `targetBankAccount` | api |
| TC-POS-010-04 | An overage and its bound | A closed session's deposit of 50 000 | `SOBRANTE` 30000; `SOBRANTE` 20001; `SOBRANTE` 20000 | `201`; `422 POS_CORRECTION_ABOVE_DEPOSIT` with `available` 20000, `amount` 20001, `kind` `SOBRANTE`; `201` | The first entry `IN`: line 1 debit on the bank's account, line 2 credit on `CASH_DIFFERENCE`; `credited` 80000, then 100000 | api |
| TC-POS-010-05 | `credited` never below zero (E8, A2) | A deposit of 100 000 | `OTRA_CUENTA` 90000 to B; `FALTANTE` 10001; `FALTANTE` 10000; `OTRA_CUENTA` 1 | `201`; `422 POS_CORRECTION_ABOVE_DEPOSIT` with `available` 10000; `201`; `422` with `available` 0 | `credited` 10000, then 0; the refused ones took no number | api |
| TC-POS-010-06 | Who may correct (E1, E2, E5) | C1's session closed by C1, with a deposit; cashier C2 (`CAJERO`); the auditor (`cash.read` only); an administrator who opened and closed their own session with a deposit; another administrator; a session of a cashier D left orphaned (D's profile without `cash.operate`) and closed by a supervisor, then D given a profile with `cash.read` and `cash.operate` again | As C1 on their own; as C2; as the auditor; the first administrator on their own; the second administrator on it; the supervisor's closed session as D and as the supervisor | `422 POS_CORRECTION_SAME_PERSON` with `CASHIER`; `404`; `403 AUTH_FORBIDDEN` with `cash.operate`; `422` with `CASHIER`; `201`; `422` with `CASHIER` for D (a cashier also when a supervisor closed the session), `201` for the supervisor | Nothing saved by the refusals; as the owner role the guard refuses a correction whose `created_by` is the session's cashier | api |
| TC-POS-010-07 | States of the session and the deposit (E6, E7, A3; UC-POS-006 E11) | An open session with a deposit; a session in review with one; a closed session with a voided after-close deposit and a live after-close deposit | A correction of each; then UC-POS-006 on the live after-close deposit; then UC-POS-011 voids its correction and UC-POS-006 again | `409 POS_SESSION_NOT_CLOSED` with `ABIERTA`, then `EN_REVISION`; `409 POS_DEPOSIT_STATUS_INVALID` with `ANULADO`; `201` for the live after-close deposit; UC-POS-006 `409 POS_DEPOSIT_HAS_CORRECTIONS` with `count` 1; `200`; `200` | `toDeposit` unchanged by the correction and back by the deposit's amount after its void | api |
| TC-POS-010-08 | Invalid body (E3) | A closed session's deposit | No `kind`; `kind` `OTRO`; no reason; `"   "`; 501 characters; `FALTANTE` without `amount`; `amount` 0; `targetBankAccountId` on a `FALTANTE`; `date` without a line; `"status": "ANULADA"`; an unknown field | `400 VALIDATION_FAILED` for each | The field codes of E3 on their fields; every error of a body in one answer | api |
| TC-POS-010-09 | The posting is refused (E10, E13) | `CASH_DIFFERENCE` unnamed; then named on an account that requires a cost centre; today's period closed | `FALTANTE`; `FALTANTE` without a cost centre; with it; with today's period closed | `422 SAL_SYSTEM_ACCOUNT_MISSING` with `CASH_DIFFERENCE`; `422 JRN_LINE_DIMENSION_REQUIRED` with `line` 2; `201`; `409 JRN_PERIOD_CLOSED` | No correction, number or match by a refusal | api |
| TC-POS-010-10 | From a statement line (A1, E11, E12) | A deposit of 100 000 on A dated the 28th; A's statement of the month with a line +90 000 on the 29th and a line +100 000; B's statement with a line +100 000; the treasurer; a user with `cash.read`, `cash.operate`, `bank.read` and not `bank.reconcile` | From A's +90 000: `FALTANTE`; then a second correction from A's +100 000; from B's line `OTRA_CUENTA` on another deposit; a `SOBRANTE` from the +90 000 line; a line equal to the deposit; `date` the 27th; `date` after the month end; as the user without `bank.reconcile`; on a statement whose previous is open; (the clock on the deposits' day, the 26th, a line of that day and one of the 28th) `date` the day after today, the later line with no date, then `date` today | `201` (amount 10000, a match of the line with the deposit's line 1 and the correction's line 1); `409 POS_DEPOSIT_HAS_CORRECTIONS`; `201` (a match of B's line with the correction's line 1); `422 TRE_LINE_AMOUNT_MISMATCH` with `kind` `SOBRANTE`; `422 TRE_LINE_AMOUNT_MISMATCH`; `400` with `OUT_OF_RANGE` on `date` (`min` the 29th) twice; `403 AUTH_FORBIDDEN` with `bank.reconcile`; `409 TRE_STATEMENT_PREVIOUS_OPEN`; `400` with `OUT_OF_RANGE` on `date` (`max` today) twice, then `201` dated today | The lines `CONCILIADA`; the matches' `total` 90000 and 100000; the statement's version +1 each; `bank_match.create` written; the correction dated the 29th by default; a deposit whose own item is in a live match answers `422 TRE_MATCH_ITEM_INVALID` with `MATCHED`; nothing recorded by the refusals after today (BR-TRE-015 as revised 2026-11-27) | api |
| TC-POS-010-11 | One posting per line, both ways (BR-TRE-016; UC-TRE-012 E9, UC-TRE-015 E8) | A line from which a bank movement was recorded (UC-TRE-012), its match removed; a line from which a correction was recorded, its match removed | A correction from the first; a bank movement, a card settlement and a returned cheque (UC-SAL-011) from the second; a match of the second with its correction (UC-TRE-011) | `409 TRE_LINE_STATUS_INVALID` `POSTED` with `documentType` `BANK_MOVEMENT`; three times `409 TRE_LINE_STATUS_INVALID` `POSTED` with `documentType` `CASH_DEPOSIT_CORRECTION` and its id; `201` | Nothing else written; as the owner role a second live claim of a line is refused by `bank_statement_line_claim_line_uq` | api |
| TC-POS-010-12 | Idempotent replay and audit | A closed session's deposit | The same key and body twice; the same key with another body; no key | The stored `201` twice; `422 IDEMPOTENCY_KEY_REUSED`; `400 VALIDATION_FAILED` naming `Idempotency-Key` | One correction, one entry, one number, one `cash_deposit_correction.record` | api |
| TC-POS-010-13 | Tenant isolation | A closed session's deposit and a bank account of tenant A | A correction as a treasurer of B on A's session; with B's session and A's deposit; on B's deposit naming A's bank account; from A's statement line on B's deposit | `404 RESOURCE_NOT_FOUND` twice; `400` with `REFERENCE_NOT_FOUND` on `targetBankAccountId`; `400` with `REFERENCE_NOT_FOUND` on `statementLineId` | Nothing saved in either tenant | api |
| TC-POS-010-14 | At once (the races) | A deposit of 100 000; an after-close deposit of 50 000 | Two `FALTANTE` of 60000 on the first at once (two people); a correction of the after-close deposit and its void (UC-POS-006) at once; a correction and a void of an earlier correction of the same deposit (UC-POS-011) at once | One `201` and one `422 POS_CORRECTION_ABOVE_DEPOSIT` with `available` 40000; either the correction `201` and then the void `409 POS_DEPOSIT_HAS_CORRECTIONS`, or the void `200` and then the correction `409 POS_DEPOSIT_STATUS_INVALID`; both `200`/`201` in either order with `credited` exact | No deadlock in any pair; `credited` never below 0 | api |
| TC-POS-010-15 | The database keeps the correction | A recorded correction | As the owner role, each refused at commit or at once: a correction above `credited`; an overage above the deposit's amount; on an open session; on a voided deposit; by the session's cashier; `OTRA_CUENTA` to the deposit's own account; its amount, kind, accounts or date changed; a delete; its entry voided alone by SQL; an entry naming it that it does not name; an entry whose lines are not the kind's (another account, side, amount or type); a void of an after-close deposit with a live correction | The database refuses each | The guards and the deferred checks name the failure; no delete grant | api |
| TC-POS-010-16 | The reconciliation (A4; UC-TRE-014, UC-TRE-021) | A deposit whose entry is matched in a closed reconciliation of November; a `FALTANTE` recorded in December without a line | `GET` December's book items (UC-TRE-021); the report of December (UC-TRE-014); the session (UC-POS-002) | `201` for the correction (not refused by the closed month); `200` each | The item's `document` `{ CASH_DEPOSIT_CORRECTION, id }`, `bankReference` the slip (through `BookItemDetails`); the report lists it under `CHEQUES_EN_CIRCULACION` until matched; the deposit's `reconciliation` still November `CERRADO`, the correction's `null`, then `{ 2026, 12, ABIERTO }` once matched; (UC-TRE-011 A5, moved from TC-POS-010-19) a deposit the bank never credited and its `FALTANTE` of the whole deposit matched together with no line: the match's `total` 0, both `reconciliation` this month, and once the month is closed the correction's void `409 TRE_ENTRY_RECONCILED` | api |
| TC-POS-010-17 | The journal does not void it (UC-JRN-003, UC-JRN-004) | A correction's entry | `GET /journal-entries/{its entry}`; `POST /journal-entries/{it}/void` with `journal.void` | `200` with `document` `{ CASH_DEPOSIT_CORRECTION, … }`; `409 JRN_ENTRY_BELONGS_TO_DOCUMENT` with `documentType` `CASH_DEPOSIT_CORRECTION` | The entry and the correction unchanged | api |
| TC-POS-010-18 | What the session's page shows (UC-POS-002) | A deposit with an `OTRA_CUENTA` recorded from a line and a voided `FALTANTE`; its cashier (`CAJERO`), the accountant (no `bank.read`), the treasurer | `GET /cash-sessions/{id}` as each | `200` each | Each sees `credited` and both corrections, newest first, with `reconciliation`; only the treasurer's carry `targetBankAccount` and `statementLine`; the voided one with `reversal`, `voidReason`, `voidedBy`. Fix round (security review L1): a session with deposits on two accounts and an `OTRA_CUENTA` of the first to the second's account: the correction's `targetBankAccount` only for the treasurer (`bank.read`), never for the cashier, who still sees the second deposit's `bankAccount` | api |
| TC-POS-010-22 | A correction from a line and the statement's writers at once (the lock order, built 2026-11-27) | A closed session's deposits; the deposit's account's statement with a line for a shortage, a line and a book item to match, a live match; another account's statement; a third account's statement | At once, three times: a correction from a line and a match of another line of the statement; a correction from another account's line and the removal of a match of the first statement; a correction from a line and the close of its statement; a correction's void (its line's match removed) and a bank movement from its line | `201` and `201`; `201` and `200`; the correction `201` and the close `412`, or the close `200` and the correction `409`; the void `200` and the movement `201` or `409 TRE_LINE_STATUS_INVALID` `POSTED` | No deadlock (no `503`); the line's live claim, when any, the movement's | api |
| TC-POS-010-23 | The deposit's author does not correct it (E5; the user's decision of 2026-11-27, security review H1) | A session of the cashier closed with Q500.00 left in the safe; a TESORERIA-like user (`cash.read`, `cash.operate`, not the cashier) records an after-close deposit of it (UC-POS-004 A3); a second such session and a user with `bank.read` and `bank.reconcile` too who records its after-close deposit; that account's statement with a line of Q400.00 | The first user: `FALTANTE` of the whole deposit; the second from the line (A1); then the accountant on the first deposit; as the owner role a correction whose `created_by` recorded the deposit, and one dated the day before its deposit | `422 POS_CORRECTION_SAME_PERSON` with `role` `DEPOSIT_AUTHOR` twice; `201` for the accountant; the database refuses both forges | Nothing saved by the refusals: no correction, no entry, the line `PENDIENTE`; the guard names the author's and the date's failure; the same forge by another person on the deposit's day passes | api |
| TC-POS-010-24 | A correction from a statement line on screen (A1; added with the web stage of 10b, the 10a-2 carry-over) | A closed session of the seeded cashier with a deposit of Q10.00 on "BI Monetaria principal"; the treasurer; a statement of "BAC Monetaria quetzales" the spec imports with a line of +10.00 | On the statement's page, "Corregir depósito de caja" on the line; the session, the deposit, a reason; "Registrar corrección" | The notice with the slip and the entry's number; the line under "Conciliadas"; the session's page shows the correction "Acreditado en otra cuenta" and the deposit crediting Q0.00 in its own account | The dialog proposed `OTRA_CUENTA` for the whole deposit; in `finally` the statement is discarded whole (its match removed), the correction voided by the accountant and the sales voided after the close | e2e |
