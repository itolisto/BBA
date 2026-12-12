### UC-POS-021: Confirm a deposit in transit

**Goal:** Treasury confirms with the bank's own figures a cash deposit sent from a session, so the transit account empties and the bank holds what the bank credited.

**Description:** Designed and built with slice 14e stage 1 (2026-12-11; gap G-06; A3, a-46 a, c-85 a, c-86 a; BR-POS-015, BR-POS-016). From 14e a session's deposit debits the transit account (`CASH_IN_TRANSIT`, UC-POS-004 as revised) and stays `EN_TRANSITO` until this use case confirms it, once: `ACREDITADO` from an unmatched credit line of an imported statement of any active GTQ bank account of the company (the deposit's intended one by default on the web, another when the bank credited elsewhere), dated in the line's window and matched with the line in the same act; or `NO_ACREDITADO`, the bank never credited it, with no line, dated today. The credited amount is the line's; a difference posts in the same act with its reason, a shortage with its bearer (BR-POS-016). The confirmation is a sales document recorded through `treasury.api.StatementPostings`, as UC-POS-010's correction is (`treasury` cannot see `sales`). A deposit made before 14e (`PENDIENTE_CONCILIACION`, posted straight to its bank) is never confirmed: it keeps its reconciliation and its corrections (UC-POS-010).

| Field | Value |
|---|---|
| Primary Actor | Treasurer (bank reconciler) |
| Trigger | "Confirmar" or "Sin acreditar" on "Depósitos en tránsito"; or "Confirmar depósito" on a credit line of the bank reconciliation |

**Preconditions:** `bank.reconcile`. The caller neither recorded the deposit nor is its session's cashier. The deposit `EN_TRANSITO`, its session `ABIERTA` or `CERRADA`.

**Postconditions (Success):** A `cash_deposit_confirmation` `REGISTRADA` with its entry (`TB` credited, `EG` not; origin `SALES`, document `CASH_DEPOSIT_CONFIRMATION`); from a line, the line matched with the entry's line 1 and its claim held (BR-TRE-016), and the bank account marked used (BR-TRE-008); the deposit `CONFIRMADO`; a shortage put on the cashier owed (BR-POS-014); an `audit_event` `cash_deposit.confirm` on the deposit, `CRITICAL` when not credited or with a difference, else `INFO`.

**Rules:** BR-POS-015, BR-POS-016, BR-POS-014, BR-TRE-008, BR-TRE-015, BR-TRE-016, BR-APR-002, BR-JRN-018, BR-COA-007, BR-NUM-001, BR-AUD-002, BR-APR-005

**Prototype:** none (V231's `deposit38` L19658 posts nothing and nothing confirms it; the reconciliation's text L26348-26377).

**Lock order:** the deposit's session `FOR SHARE` → the deposit `FOR NO KEY UPDATE` (the order of the deposit's own writers) → from a line, its bank account (`markUsed`, or `FOR SHARE` once marked) → `StatementPostings.lockLine` → the dimensions `FOR SHARE` → `SystemAccounts` → for a shortage on the cashier, the advisory lock on (tenant, cashier) of 15b → `Postings.post` → `claimAndMatch` → the insert → the deposit's conditional update.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | On "Depósitos en tránsito", clicks "Confirmar" on a deposit; the dialog names the deposit (slip, session, amount, intended bank) and lists the unmatched credit lines of the open statements of the active GTQ bank accounts, the intended account first, nearest amount first |
| 2 | User | Picks a line; the dialog shows the credited amount and the difference; for a difference asks the reason, for a shortage "¿Quién asume el faltante?" (the cashier or the company); the date defaults to the first day of the line's window not before the deposit |
| 3 | Web | Sends `POST /api/v1/cash-deposits/{id}/confirmations` with `Idempotency-Key` and `{ "kind": "ACREDITADO", "statementLineId": "…", "date"?, "shortageBearer"?, "reason"?, "costCenterId"?, "businessLineId"?, "projectId"? }` |
| 4 | System | In one transaction takes the locks, checks E1 to E11, posts the entry (Dr the line's bank's ledger account the credited amount, Dr or Cr the difference's account, Cr the transit account the deposit's amount; every line with the session's branch and the dimensions sent), matches and claims the line, inserts the confirmation, sets the deposit `CONFIRMADO` and writes the audit event |
| 5 | System | Answers `201` with the deposit as UC-POS-023 lists it, its `confirmation` included, `ETag` the deposit's version and `Location` `/api/v1/cash-deposits?status=CONFIRMADO` |
| 6 | Web | Shows "Depósito confirmado con la partida TB-…." and reloads the list |

#### Error Flows

**E1: No permission** (at Step 4) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Without `bank.reconcile`: `403` with `params.permission` `bank.reconcile`, before anything is read |

**E2: Not found** (at Step 4) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown deposit, another company's or a malformed id: `404` |

**E3: The body** (at Step 4) [api] `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `kind` missing (`REQUIRED`) or not `ACREDITADO`/`NO_ACREDITADO` (`NOT_ALLOWED_VALUE`); `ACREDITADO` without `statementLineId` (`REQUIRED`); `NO_ACREDITADO` with a line or a date (`NOT_ALLOWED_VALUE`); `shortageBearer` not `CASHIER`/`COMPANY` (`NOT_ALLOWED_VALUE`); a reason over 500 (`TOO_LONG`) or with a line break; another field (`UNKNOWN_FIELD`); then, against the line's amount: a shortage without `shortageBearer` (`REQUIRED`), a bearer without a shortage (`NOT_ALLOWED_VALUE`), a difference without `reason` (`REQUIRED`); a line not found (`REFERENCE_NOT_FOUND`); a dimension value not the company's or inactive (`REFERENCE_NOT_FOUND`, `REFERENCE_INACTIVE`). Every fault of one kind in one answer |

**E4: The depositor or the cashier confirms it** (at Step 4) `POS_CONFIRMATION_SAME_PERSON` (BR-POS-015, BR-APR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The caller is the session's cashier: `422` with `params.role` `CASHIER`; the caller recorded the deposit (an after-close deposit by a supervisor): `role` `DEPOSITOR`. The database refuses both |

**E5: Not in transit** (at Step 4) `POS_DEPOSIT_NOT_IN_TRANSIT` (BR-POS-015)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The deposit is `CONFIRMADO`, `ANULADO` or a deposit made before 14e (`PENDIENTE_CONCILIACION`): `409` with `params.status`. Two confirmations at once: the second waits on the deposit's lock and answers this |

**E6: The session in review** (at Step 4) `POS_SESSION_NOT_CLOSED` (BR-POS-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The session's close waits for review: `409` with `params.status` `EN_REVISION`; the review decides first |

**E7: The line's bank account** (at Step 4) [api] `VALIDATION_FAILED` (BR-POS-015, BR-TRE-008)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The line's statement is of a bank account not in GTQ (`statementLineId` `REFERENCE_NOT_ALLOWED`) or inactive, or no longer on the ledger account read (`REFERENCE_INACTIVE`) |

**E8: The line taken** (at Step 4) `TRE_LINE_STATUS_INVALID`, `TRE_LINE_AMOUNT_MISMATCH` (BR-TRE-015, BR-TRE-016)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The line is matched, claimed by another document or of a statement no longer open: `409 TRE_LINE_STATUS_INVALID` (treasury's `params`). A debit line (amount 0 or below): `422 TRE_LINE_AMOUNT_MISMATCH`. Any other amount is the confirmation's difference, never this error |

**E9: The date** (at Step 4) [api] `VALIDATION_FAILED` (BR-TRE-015)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A `date` outside the line's window or before the deposit: `OUT_OF_RANGE` with `params.min` and `params.max` |

**E10: A role with no account** (at Step 4) `SAL_SYSTEM_ACCOUNT_MISSING` (BR-COA-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The difference's role (`CASH_OVERAGE`, `CASH_SHORTAGE_RECEIVABLE`, `CASH_DIFFERENCE`) names no account: `422` with `params.role` |

**E11: The period** (at Step 4) `JRN_PERIOD_CLOSED`, `JRN_PERIOD_FUTURE` (BR-TRE-015, BR-JRN-018)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | From a line, the date's month is not open: `409`; a line is matched in its own month, so the entry is never posted later. `NO_ACREDITADO` is dated today |

#### Alternative Flows

**A1: Never credited** (at Step 1) [web]

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Sin acreditar"; the dialog says the whole amount is a shortage and asks the bearer and the reason |
| 2 | Web | Sends `{ "kind": "NO_ACREDITADO", "shortageBearer": "…", "reason": "…" }` |
| 3 | System | Posts `EG` dated today: Dr the bearer's account (`CASH_SHORTAGE_RECEIVABLE` or `CASH_DIFFERENCE`) the amount, Cr the transit account; no line, no claim, no bank marked |

**A2: From the reconciliation** (at Step 1) [web]

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | On an unmatched credit line of an open statement, "Confirmar depósito" lists the deposits in transit (UC-POS-023), the statement's bank account's first and nearest amount first; picks one |
| 2 | Web | Continues at Step 2 with that line |

**A3: Two deposits credited as one line** (at Step 2) [web] (BR-POS-016)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Ticks "Acreditado junto con otro depósito" and names the other deposit in transit |
| 2 | Web | Confirms the first from the line (the second's amount an overage, with both slips in the reason), then the second `NO_ACREDITADO` with the bearer `COMPANY` and the same reason; the two difference lines net to zero |

**A4: Replay** (at Step 3) [api] (ADR-0009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The same `Idempotency-Key` and body answers the stored `201`; another body under the key `422 IDEMPOTENCY_KEY_REUSED` |

#### API Endpoint

`POST /api/v1/cash-deposits/{id}/confirmations`, `Idempotency-Key` required.

**Request**

```json
{ "kind": "ACREDITADO", "statementLineId": "0193b1d0-…", "date": "2026-11-26", "shortageBearer": "CASHIER", "reason": "Faltó un billete de Q100",
  "costCenterId": null, "businessLineId": null, "projectId": null }
```

**Sample Response** `201`, `ETag: "2"`, `Location: /api/v1/cash-deposits?status=CONFIRMADO`

```json
{ "id": "…", "version": 2, "session": { "id": "…", "number": "CAJ-2026-000014", "branch": { "id": "…", "code": "B1", "name": "Central" }, "cashier": { "id": "…", "name": "…" } },
  "depositDate": "2026-11-25", "ageDays": null, "amount": 100000, "slipReference": "BOL-100", "status": "CONFIRMADO", "inTransit": true,
  "bankAccount": { "id": "…", "name": "BI Monetaria" }, "entry": { "id": "…", "number": "IN-2026-000031" },
  "confirmation": { "id": "…", "version": 1, "kind": "ACREDITADO", "confirmationDate": "2026-11-26", "creditedAmount": 90000, "difference": -10000,
    "shortageBearer": "CASHIER", "reason": "Faltó un billete de Q100", "status": "REGISTRADA", "bankAccount": { "id": "…", "name": "BI Monetaria" },
    "statementLine": { "id": "…", "statementId": "…", "year": 2026, "month": 11 }, "entry": { "id": "…", "number": "TB-2026-000004", "status": "POSTED" },
    "reversal": null, "reconciliation": { "matchId": "…", "statementStatus": "ABIERTO" }, "createdAt": "…", "createdBy": { "id": "…", "name": "…" } } }
```

`bankAccount`, `statementLine` and `reconciliation` are shown only with `bank.read` or `bank.reconcile`.

**Error codes:** `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404), `VALIDATION_FAILED` (400), `POS_CONFIRMATION_SAME_PERSON` (422), `POS_DEPOSIT_NOT_IN_TRANSIT` (409), `POS_SESSION_NOT_CLOSED` (409), `TRE_LINE_STATUS_INVALID` (409), `TRE_LINE_AMOUNT_MISMATCH` (422), `SAL_SYSTEM_ACCOUNT_MISSING` (422), `JRN_PERIOD_CLOSED` (409), `JRN_PERIOD_FUTURE` (409), `IDEMPOTENCY_KEY_REQUIRED` (428), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401), `SERVICE_UNAVAILABLE` (503).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-POS-021-01 | Credited in full from a line | A closed session's deposit of 100 000 in transit into BI; a statement line of 100 000 on the 26th | Confirm `ACREDITADO` from the line | `201`, `ETag "2"` | `CONFIRMADO`; one `TB` of origin `SALES`: Dr the bank, Cr transit, with the session's branch, the slip as its reference; the line matched and claimed `CASH_DEPOSIT_CONFIRMATION`; the audit `INFO`; the session's page shows the confirmation; the default list empty | api |
| TC-POS-021-02 | A shortage on the cashier, an overage, never credited | Three deposits of 100 000; lines of 90 000 and 105 000 | Confirm with `CASHIER`; confirm the overage; `NO_ACREDITADO` with `COMPANY` | `201` each | The lines Dr bank 90 000, Dr `CASH_SHORTAGE_RECEIVABLE` 10 000, Cr transit; Cr `CASH_OVERAGE` 5 000; `EG` Dr `CASH_DIFFERENCE` 100 000 with no claim; the cashier owes 10 000; three `CRITICAL` events | api |
| TC-POS-021-03 | Who confirms (E1, E2, E4) | A deposit in transit | The treasurer without `bank.reconcile`; a cashier holding it on their own session; the author of an after-close deposit; another tenant; a random id | `403`; `422` `CASHIER`; `422` `DEPOSITOR`; `404`; `404` | Nothing written | api |
| TC-POS-021-04 | The body (E3, E9) | A deposit; lines of 90 000 and 100 000 | Each fault of E3 and E9 | `400` with the field codes | Still `EN_TRANSITO`; no `TB` number taken | api |
| TC-POS-021-05 | What is confirmed, from which line (E5, E8, E10) | A debit line; a confirmed deposit; a matched line; a deposit made before 14e; `CASH_DIFFERENCE` unnamed; an in-transit deposit asked a correction | Each | `422 TRE_LINE_AMOUNT_MISMATCH`; `409 POS_DEPOSIT_NOT_IN_TRANSIT` `CONFIRMADO`; `409 TRE_LINE_STATUS_INVALID`; `409` `PENDIENTE_CONCILIACION`; `422 SAL_SYSTEM_ACCOUNT_MISSING`; `409 POS_DEPOSIT_IN_TRANSIT` | | api |
| TC-POS-021-06 | In review, replay (E6, A4) | A session in review with a deposit; another deposit | Confirm each; the second twice with one key, then another body | `409 POS_SESSION_NOT_CLOSED`; `201` twice with one id; `422 IDEMPOTENCY_KEY_REUSED` | One audit event | api |
| TC-POS-021-07 | The period close's warning (BR-PER-008) | Deposits in transit of the 26th and the 28th | UC-PER-006 for November with `cash.read`; without | `200` | `POS_DEPOSITS_IN_TRANSIT` `WARNING`, count 2, `oldestDays` 4; without the code `null` | api |
| TC-POS-021-08 | The database keeps a confirmation's rules | A live confirmation, a pending deposit | As the owner: each clause of `cash_deposit_confirmation_guard` (status, deposit in transit, cashier, people, difference, date, accounts, bank, review, void's columns, updater, people, delete) and of `cash_deposit_confirmation_agrees` (its entry, lines, bank marked, the deposit `CONFIRMADO` both ways, the match, the claim both ways, an entry naming a confirmation not its own) broken one by one | Each refused with its own text | The confirmation still `REGISTRADA` | api |
| TC-POS-021-09 | Confirm on screen | The demo's deposit in transit | "Depósitos en tránsito", "Confirmar", a line, confirm | The notice; the deposit "Confirmado" | The reconciliation shows the line matched | e2e |

---
