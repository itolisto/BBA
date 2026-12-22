### UC-POS-017: Record a cashier's shortage repayment

**Goal:** A supervisor, the treasurer or the accountant takes at the till the cash a cashier hands over for a shortage the reviewer put on that cashier, so the debt goes down and the cash joins a session that deposits it.

**Description:** Designed and built with slice 15b stage 5 (2026-12-11; the user's D5, the list's "Raised" 1 to 4 on their recommendations by the user's word of 2026-12-11). What a cashier owes is the shortages put on them (BR-POS-013, `shortage_bearer` `CASHIER`) less their live repayments (BR-POS-014). The recorder holds `cash.read` and `cash.operate`, is not the debtor and has their own open session at a branch: the repayment is counted there as a cash receipt is (BR-POS-004), so the repaid cash raises that session's expected cash and the document cash a deposit may take (BR-POS-002), and the close freezes it (`shortageRepayments`, BR-POS-006). It posts at once one entry `IN` (origin `SALES`, document `CASH_SHORTAGE_REPAYMENT`): debit `CASH`, credit `CASH_SHORTAGE_RECEIVABLE`, both with the session's branch. No approval round (BR-POS-009's precedent); its void is UC-POS-019.

| Field | Value |
|---|---|
| Primary Actor | Cash supervisor (`ADMIN`, `TESORERIA`, `CONTADOR`, `SUPERVISOR_TIENDA`) |
| Trigger | "Registrar reintegro" on "Faltantes de cajeros" (`/ventas/caja/faltantes`) |

**Preconditions:** Permissions `cash.read` and `cash.operate`; the dialog's dimension pickers read UC-DIM-005 (`dimension.lookup` or `dimension.read`, BR-AUTH-017, 2026-12-21: `SUPERVISOR_TIENDA` holds the lookup code, no longer `dimension.read`). The caller's own `ABIERTA` session (the seeds give each branch a spare terminal, `CAJA-03`, for it). The cashier owes something. The roles `CASH` and `CASH_SHORTAGE_RECEIVABLE` name accounts; the period of today open (or the document's date posts today, BR-JRN-018).

**Postconditions (Success):** A `cash_shortage_repayment` `REGISTRADO`, version 1, numbered `RF-YYYY-NNNNNN` (BR-NUM-002), dated the business date; its entry `IN` `POSTED` (line 1 Dr the `CASH` role's account, line 2 Cr the `CASH_SHORTAGE_RECEIVABLE` role's, the amount, the session's branch and the dimensions named); the session's expected cash raised by the amount; what the cashier owes lowered by it; an `audit_event` `cash_shortage_repayment.record` CRITICAL with the number, the cashier, the session's number, the amount and `owedBefore` (BR-AUD-002).

**Rules:** BR-POS-014, BR-POS-004, BR-POS-002, BR-POS-013, BR-NUM-001, BR-NUM-002, BR-COA-007, BR-JRN-013, BR-JRN-018, BR-AUD-002, BR-APR-005

**Prototype:** V231's cashier debts (the user's D5, against the recommendation); no screen ported as is.

**Lock order:** the session `FOR SHARE` (as every counted document's writer holds it; a close takes it `FOR NO KEY UPDATE`, so the two serialise there) → `pg_advisory_xact_lock` on (tenant, cashier) → what is owed read (`cash_shortage_owed`) → `SystemAccounts` (`CASH`, `CASH_SHORTAGE_RECEIVABLE`) → the `RF` counter → `Postings.post` (accounts and dimensions shared, the period shared, the `IN` counter) → the insert (the guard takes the same advisory lock, a no-op in the same transaction). A review that makes a cashier owe more takes no advisory lock: it only raises the bound.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | On "Faltantes de cajeros" clicks "Registrar reintegro". The dialog lists the cashiers who owe (never the user), shows "Debe Q…" for the one chosen, the user's own open sessions ("Sesión de caja" with its number and branch; with none, "Necesita una sesión de caja abierta propia para recibir el efectivo." and "Ir a Caja"), "Monto" (up to what is owed), "Motivo (opcional)" (up to 500) and "Dimensiones de la partida". Clicks "Registrar" |
| 2 | Web | Sends `POST /api/v1/cash-shortage-repayments` with `{ cashierId, sessionId, amount, reason?, costCenterId?, businessLineId?, projectId? }` and one `Idempotency-Key` per intention |
| 3 | System | Validates the body (E2) and the permission pair (E1); the debtor is not the caller (E4) and is a user of the company (E2) |
| 4 | System | In one transaction: locks the session `FOR SHARE`; it must be the caller's and `ABIERTA` (E3); checks the dimensions (E2); takes the cashier's advisory lock and reads what the cashier owes (E5); reads the two roles' accounts (E7); takes the `RF` number; posts the entry (E8); inserts the repayment; writes the audit event |
| 5 | System | Answers `201` with the repayment (UC-POS-018's item) and its `ETag` |
| 6 | Web | Shows "Reintegro RF-… de Q … registrado." and reloads the balances and the list |

#### Error Flows

Every refusal changes nothing and takes no number.

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Without `cash.operate` (the endpoint) or without `cash.read` (the service): `403` with `params.permission` |

**E2: Invalid body** (at Steps 3 and 4) [api] `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `cashierId`, `sessionId` missing (`REQUIRED`) or not a UUID (`INVALID_FORMAT`); an unknown cashier or session, or another company's (`REFERENCE_NOT_FOUND`); `amount` outside 1 to 1 000 000 000 000 (`OUT_OF_RANGE`); `reason` over 500 (`TOO_LONG`) or with a line break (`INVALID_FORMAT`); a dimension unknown, inactive or not allowed (the generic codes); any other field `UNKNOWN_FIELD`. Answers `400` with every field error at once |

**E3: Not the caller's open session** (at Step 4) `POS_SESSION_REQUIRED` (BR-POS-004, BR-POS-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The session is another person's, `EN_REVISION` or `CERRADA`. Answers `409` with `params.branch` (the session's branch code). The database refuses it too |
| 2 | Web | The dialog offers only the user's open sessions; with none it says "Necesita una sesión de caja abierta propia para recibir el efectivo." with "Ir a Caja" |

**E4: The debtor records it** (at Step 3) `POS_REPAYMENT_SAME_PERSON` (BR-POS-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `cashierId` is the caller. Answers `422` with `params.role` `DEBTOR`. The database refuses it too |

**E5: Above what is owed** (at Step 4) `POS_REPAYMENT_ABOVE_OWED` (BR-POS-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The amount is above what the cashier owes now (0 included: a shortage the company bears, or one closed within the limit, is owed by no one), read under the cashier's lock, so of two repayments at once whose sum passes the debt one is refused. Answers `422` with `params.owed` and `params.amount`. The database refuses it too |
| 2 | Web | "El reintegro supera lo que el cajero debe (Q….)." with the figure refreshed |

**E6: Idempotency** (at Step 2) `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The same key with the same body answers the first answer again; with another body `422`; while the first runs `409` |
| 2 | Web | Keeps one key for the dialog, after any failure too. After a refusal the corrected data is saved with it; after a lost answer, saving again gets the first answer; with changed data it shows `IDEMPOTENCY_KEY_REUSED`'s text, since the first one was saved |

**E7: A role names no account** (at Step 4) `SAL_SYSTEM_ACCOUNT_MISSING` (BR-COA-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `CASH` or `CASH_SHORTAGE_RECEIVABLE` names no account. Answers `422` with `params.role` |

**E8: The posting refuses** (at Step 4) `JRN_PERIOD_MISSING`, `JRN_PERIOD_CLOSED`, `JRN_ACCOUNT_INACTIVE`, `JRN_LINE_DIMENSION_REQUIRED`, `JRN_LINE_DIMENSION_INACTIVE` (BR-JRN)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The ledger's answer, `line` 1 the cash account, 2 the receivable |

**E9: Waited too long for a lock** (at Step 4) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A close of the session, another repayment of the cashier or the counters held past the lock timeout: `503` with `Retry-After: 1` |

#### Alternative Flows

**A1: A partial repayment** (at Step 1) (BR-POS-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Records less than what is owed; the rest stays on the cashier's balance for a later repayment (or, from slice 20, a payroll deduction) |

**A2: The repaid cash deposited** (after Step 6) (BR-POS-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Deposits from the session (UC-POS-004): the repaid cash is part of its document cash, and its close counts it |

#### API Endpoint

`POST /api/v1/cash-shortage-repayments`: synchronous. `@RequiresPermission("cash.operate")`, and the service requires `cash.read` (E1). **`Idempotency-Key` required.**

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "cashierId": "0193…", "sessionId": "0193…", "amount": 1000, "reason": "Primer abono" }
```

**Sample Response** `201`, `ETag: "1"`:

```json
{ "id": "0193…", "number": "RF-2026-000001", "status": "REGISTRADO", "cashier": { "id": "0193…", "name": "…" },
  "session": { "id": "0193…", "number": "CAJ-2026-000042", "branch": { "id": "0193…", "code": "0101", "name": "…" } },
  "repaymentDate": "2026-12-11", "amount": 1000, "reason": "Primer abono", "costCenterId": null, "businessLineId": null,
  "projectId": null, "entry": { "id": "0193…", "number": "IN-2026-000120", "status": "POSTED" }, "reversal": null,
  "voidReason": null, "voidedAt": null, "voidedBy": null, "version": 1, "createdAt": "…", "createdBy": { "id": "0193…", "name": "…" } }
```

**Error codes:** `POS_SESSION_REQUIRED` (409), `POS_REPAYMENT_SAME_PERSON` (422), `POS_REPAYMENT_ABOVE_OWED` (422), `SAL_SYSTEM_ACCOUNT_MISSING` (422), the ledger's posting codes, `VALIDATION_FAILED` (400), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-POS-017-01 | The repayment posts and is counted | A shortage of 15 000 on the cashier; the accountant's open session with a float of 5 000 | Repay 6 000 with a reason; then deposits of 6 001 and 6 000 | `201` `RF-2026-…`, `REGISTRADO`; `422 POS_DEPOSIT_ABOVE_EXPECTED`; `201` | The entry `IN` `POSTED` `SALES` of 6 000: Dr cash, Cr the receivable, both at the session's branch; owed 9 000; the session's `shortageRepayments` 6 000, `expectedCash` 11 000; one `cash_shortage_repayment.record` CRITICAL with `owedBefore` 15 000 | api |
| TC-POS-017-02 | Not above what is owed (E5) | Nothing owed; then a shortage the company bears and one within the limit; then one of 12 000 on the cashier | Repay 1; 1 for each; 12 001; 12 000 | `422 POS_REPAYMENT_ABOVE_OWED` with `owed` 0, `amount` 1; the same twice; with `owed` 12 000; `201` | Owed 0; the `RF` counter at 1 | api |
| TC-POS-017-03 | A second person with `cash.read` (E1, E4) | The accountant bears a shortage | The accountant repays their own; a cashier and the auditor repay it; the treasurer repays it | `422 POS_REPAYMENT_SAME_PERSON` `DEBTOR`; `403` with `cash.read`; `403`; `201` | | api |
| TC-POS-017-04 | The recorder's own open session (E2, E3) | Another person's open session; the recorder's closed one and one in review | A repayment into each; unknown cashier and session; a bad body; the recorder's open session at the other branch | `409 POS_SESSION_REQUIRED` with `branch` three times; `400` `cashierId` `REFERENCE_NOT_FOUND`, then `sessionId`; `400` with `INVALID_FORMAT`, `REQUIRED`, `OUT_OF_RANGE`, `TOO_LONG`, `UNKNOWN_FIELD`; `201` | | api |
| TC-POS-017-05 | The role is named (E7) | `CASH_SHORTAGE_RECEIVABLE` cleared | A repayment | `422 SAL_SYSTEM_ACCOUNT_MISSING` with `role` | No `RF` taken | api |
| TC-POS-017-06 | Two at once (E5, E9) | 15 000 owed; two recorders' sessions | 10 000 each at once | One `201`, one `422` | Owed 5 000 | api |
| TC-POS-017-07 | A replayed key (E6) | 15 000 owed | 2 000 twice with one key; 3 000 with it | The same id twice; `422 IDEMPOTENCY_KEY_REUSED` | One `RF`; owed 13 000 | api |
| TC-POS-017-08 | The database keeps BR-POS-014 | A registered repayment of 4 000 (11 000 owed) | As the owner role: insert 11 001; as the debtor (into another's session, then into the debtor's own open one); into another's session; into the recorder's own closed session; on the wrong account; with a sale's entry; change its amount; a void that changes the amount; a void by the debtor or its author; a void leaving its entry posted; a delete; a truncate; an open session's `shortage_repayments` set | Each refused, the guard or the deferred check naming the failure | | api |
| TC-POS-017-09 | Repayment on screen | A shortage of Q25.00 the treasurer puts on the seeded cashier (`cajero@`) | The treasurer opens "Faltantes de cajeros", "Registrar reintegro", the cashier, Q10.00, a reason, confirms | The notice "Reintegro RF-… de Q 10.00 registrado."; the row "Registrado" with "Anular" disabled for its author; the treasurer's session shows "Reintegros de faltantes" Q 10.00 | The administrator voids it in `finally` | e2e |
| TC-POS-017-10 | A session holding a repayment through review (BR-POS-006, BR-POS-007) | 15 000 owed; the treasurer's session takes all of it | Close 11 000 short; the accountant rejects; as the owner role close it freezing 0 repayments; close short again; the accountant confirms on the company | `EN_REVISION` with `shortageRepayments` 15 000 frozen; `ABIERTA`, the column back to 0 and the live figure 15 000; refused ("freezes the totals", BR-POS-014); `EN_REVISION`; `CERRADA` with 15 000 and a difference of −11 000 | Owed 0 | api |
| TC-POS-017-11 | The answer is lost, saved again (E6) | A shortage on the seeded cashier; the first `201` never reaches the page | The treasurer registers Q10.00 twice | The dialog closes on the second | One repayment; both requests carry the same key | e2e |
| TC-POS-017-12 | Refused, corrected and saved again (E5, E6) | The page reads what is owed; Q1.00 of it is repaid elsewhere | The treasurer registers all of it; lowers it to Q10.00; saves | The refusal in the dialog; the dialog closes on the second | `422` then `201` with the same key; one repayment of Q10.00 | e2e |

---
