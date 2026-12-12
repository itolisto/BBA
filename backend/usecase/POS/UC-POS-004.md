### UC-POS-004: Deposit cash to a bank account

**Goal:** The cashier takes cash out of the drawer to the bank, and the books show it in the bank at once.

**Description:** Records a deposit from the cashier's open session into one of the company's active bank accounts in GTQ, from the list the server gives the session's cashier (BR-POS-002), for 1 cent up to the session's document cash (its live cash sales and cash receipts less its deposits: the expected cash without the float, which stays in the drawer; M1 (a) of the fix round), with the deposit slip's reference. In one transaction it posts its entry `IN` through `ledger.api.Postings` (debit the bank account's ledger account, credit the `CASH` role's account, both with the session's branch), marks the bank account as having movements (BR-TRE-008), and lowers the session's expected cash. The deposit stays `PENDIENTE_CONCILIACION`; the bank reconciliation (UC-TRE-011, built with increment 10a) matches it, and UC-POS-002 shows that state beside it. It is not a bank movement (BR-TRE-004): it is not listed among them, and shows in the bank account's balance and general ledger. **Slice 14e** (BR-POS-015): the entry's line 1 debits the account the role `CASH_IN_TRANSIT` names, not the bank's (`SAL_SYSTEM_ACCOUNT_MISSING` with `role` `CASH_IN_TRANSIT` when unnamed); the bank account is still named, held `FOR SHARE` and checked active, but no longer marked used (its confirmation marks the account the bank credited, BR-TRE-008); the deposit is `EN_TRANSITO` until UC-POS-021 confirms it.

**Why no `bank.read`** (the user asked to decide): of the profiles holding `cash.operate`, only `ADMIN` holds `bank.read` (`CAJERO`, `VENTAS_AUX` and `CONTADOR` do not), so requiring it would leave every cashier unable to deposit. Instead the server limits the choice: `depositAccounts` (UC-POS-002) lists the active GTQ bank accounts by name and bank only, to the session's own cashier while it is open, and the deposit accepts only one of them. The decisions of 2026-11-25 stand: a cash sale or a receipt naming a bank account still needs `bank.read` (UC-SAL-003 E17, UC-SAL-009 E4), and every answer names a bank account only to `bank.read` (TC-SAL-002-05, M1) or, for a deposit, to the cashier who chose it (UC-POS-002 A4).

**A mistaken deposit** (the user's decision, 2026-11-26): while the session is open another person who reads every session voids it (UC-POS-006) and the cashier records it again; after the close, one the bank credited otherwise is corrected (UC-POS-010, built with increment 10a-2). Its entry is never voided from the journal (BR-JRN-014, UC-JRN-004 E10). **The only route for cash to the bank** (the user's decision, 2026-11-26): a bank movement may no longer post against the cash account (BR-TRE-005 as revised; UC-TRE-007 E4, TC-POS-004-11); since the fix round (M1 (a)) the float is not depositable, so the cashier deposits a session's document cash before its close; cash left in the safe after a close (undeposited document cash, an overage) is deposited from the closed session itself (A3, the user's decision 2026-11-26, "Deposit from a closed session").

| Field | Value |
|---|---|
| Primary Actor | Cashier |
| Trigger | "Registrar depósito" on the session's page; fills it; confirms |

**Preconditions:** Permission `cash.operate`. The caller's own open session. The `CASH` role names an account. An open period for today.

**Postconditions (Success):**

- A deposit `PENDIENTE_CONCILIACION` of the session, with its bank account, debit and credit accounts, date, amount and slip reference.
- Its entry `POSTED`: type `IN`, origin `SALES`, document `CASH_DEPOSIT`, purpose `MAIN`, the next `IN` number of the year, `reference` the slip reference, dated today.
- The session's expected cash lower by the amount; the bank account's `has_movements` set.
- An `audit_event` `cash_deposit.record` (INFO) with the session's number, the bank account's name, the amount, the slip reference and the entry's number; the ledger's `journal_entry.post`.

**Rules:** BR-TRE-018, BR-POS-001, BR-POS-002, BR-POS-007, BR-TRE-002, BR-TRE-008, BR-COA-007, BR-DIM-002, BR-JRN-001, BR-JRN-004, BR-JRN-011, BR-JRN-013, BR-JRN-014, BR-PER-004, BR-NUM-001, BR-APR-005

**Prototype:** POS38 `deposit38` L10993. Deliberate differences: the parity table "Caja y cierre".

**Lock order:** the session `FOR NO KEY UPDATE` → the bank account (`markUsed` on its first movement, else `FOR SHARE`) → `Postings.post` (the `IN` counter) ("Entities", "Lock order").

**Revision 14b stage 1** (2026-12-11, BR-TRE-018): the deposit's slip is claimed in the bank reference registry (`treasury.api.BankReferences`, BR-TRE-018) on its bank account as `DEPOSITO`, after the bank account is locked and before the entry (E11).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Registrar depósito". The dialog shows "Efectivo esperado en caja" and "Disponible para depositar" (the document cash: the expected cash less the float) and asks Cuenta bancaria (`depositAccounts`), Monto del depósito (Q), Número de boleta; it says the deposit posts at once to the bank account and stays pending bank reconciliation. Confirms |
| 2 | Web | Sends `POST /api/v1/cash-sessions/{id}/deposits` with `{ bankAccountId, amount, slipReference }` and an `Idempotency-Key` |
| 3 | System | Validates the body (types, limits, the reference's characters, unknown fields refused) |
| 4 | System | In one transaction: locks the session `FOR NO KEY UPDATE` by its id; checks it is the caller's (E4) and `ABIERTA` (E5); computes its document cash (cash sales and cash receipts less deposits) and checks the amount is not above it (E3) |
| 5 | System | Reads the bank account (`BankAccounts.find`): the company's, active, in GTQ (E6); on its first movement `markUsed(id, ledgerAccountId)`, else read again `FOR SHARE` and checked active and on the same ledger account (BR-TRE-008). Reads the `CASH` role's account (E7) |
| 6 | System | Posts the entry through `Postings.post` with UC-JRN-001's checks (BR-JRN-001, BR-JRN-004, BR-JRN-011, BR-JRN-013, BR-PER-004, BR-NUM-001): dated today in Guatemala; `reference` the slip reference; `concept` "Depósito de caja {CAJ} · {nombre de la cuenta bancaria}", cut at 200; line 1 the debit of the amount on the bank account's ledger account (description "Boleta {referencia}"), line 2 the credit on the cash account (description "Efectivo de caja {CAJ}"), both with the session's branch and no other dimension (BR-DIM-002) |
| 7 | System | Inserts the deposit with its entry and accounts; inserts the `audit_event` `cash_deposit.record`; stores the answer for the key. Commits |
| 8 | System | Answers `201` with the session (UC-POS-002's shape, its `cashDeposits` holding the new one), `Location: /api/v1/cash-sessions/{id}` and `ETag` |
| 9 | Web | Shows "Depósito de Q… registrado con la partida {IN}, pendiente de conciliación bancaria." and the page |

#### Error Flows

Every refusal saves nothing and takes no number.

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `cash.operate` |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-POS-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Every field error in one answer: `REQUIRED` on `bankAccountId`, `amount`, `slipReference`; `INVALID_FORMAT` on a UUID, a non-integer amount, or `slipReference` with a character outside letters, digits, dashes, slashes and spaces; `TOO_LONG` on `slipReference` over 30; `OUT_OF_RANGE` on `amount` below 1 or above 1 000 000 000 000; `UNKNOWN_FIELD` on `depositDate`, `status`, `entryId` or an unknown field |
| 2 | Web | "Indique el número de boleta." under the field |

**E3: Above the document cash** (at Step 4) `POS_DEPOSIT_ABOVE_EXPECTED` (BR-POS-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The amount is above the session's document cash computed under its lock (its cash sales and cash receipts less its deposits, without the float; also when a void lowered it since the page was read). Answers `422` with `params.available` (the document cash, cents, since the fix round; it replaces `expected`) and `params.amount` |
| 2 | Web | "El depósito no puede pasar del efectivo de las ventas y cobros de la caja (Q…); el fondo inicial queda en la caja." and keeps the dialog |

**E4: Not the cashier's session** (at Step 4) `POS_SESSION_NOT_OWN` (BR-POS-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The session was opened by another person and is open (a closed one takes the deposit of a holder of `cash.read`, A3). For a caller holding `cash.read`, who can see it, answers `403` with `params.cashier` (the cashier's name); for a caller without `cash.read`, `404 RESOURCE_NOT_FOUND`, as UC-POS-002 E2 |
| 2 | Web | The page shows no "Registrar depósito" to anyone but its cashier |

**E5: The session is closed** (at Step 4) `POS_SESSION_NOT_OPEN` (BR-POS-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The session's close waits for review, `EN_REVISION` (BR-POS-007). Answers `409` with `params.status`; nothing changes. A `CERRADA` session takes a deposit up to what remains to deposit (A3; E3 above it) |
| 2 | Web | Reloads the session |

**E6: The bank account cannot be used** (at Step 5) `VALIDATION_FAILED` (BR-POS-002, BR-TRE-008)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | On `bankAccountId`: `REFERENCE_NOT_FOUND` for an id that is not a bank account of the company; `REFERENCE_INACTIVE` for an inactive one, or one found inactive or on another ledger account once locked; `REFERENCE_NOT_ALLOWED` for one in another currency (none can exist until increment 10). Answers `400` |

**E7: The cash account is missing** (at Step 5) `SAL_SYSTEM_ACCOUNT_MISSING` (BR-COA-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The `CASH` role names no account. Answers `422` with `params.role` `CASH` |
| 2 | Web | Says the system account is missing and, for a user with `account.update`, points to "Cuentas del sistema" (UC-COA-007) |

**E8: The posting is refused** (at Step 6) `JRN_PERIOD_MISSING`, `JRN_PERIOD_CLOSED`, `JRN_ACCOUNT_INACTIVE`, `JRN_LINE_DIMENSION_REQUIRED` (BR-PER-004, BR-JRN-004, BR-JRN-011, BR-JRN-013)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The ledger's answer, unchanged: no period for today (`409`); the period closed (`409`, `year`, `month`); the bank's ledger account or the cash account inactive (`422`, its code); an account that requires a cost centre, business line or project the deposit does not carry (`422`, `line` 1 the bank account, 2 the cash account) Since slice 13b a document of a closed month is not refused for it: its entry posts today in the current month, the document keeping its date (UC-JRN-001 A-late, BR-JRN-018); `JRN_PERIOD_CLOSED` then names the current month, closed too. |
| 2 | Web | Shows the ledger's message for the code |

**E9: Missing, replayed or reused key** (at Step 2) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-POS-003 E5. A replay answers the stored `201`: no second deposit, entry or number |

**E10: Waited too long for a lock** (at Steps 4 to 7) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A sale, receipt or void of the session, a writer of the bank account, the `IN` counter or a close of the period held past the lock timeout: nothing is saved, `503` with `Retry-After: 1` |

**E11: Slip already used** (since slice 14b) `TRE_REFERENCE_DUPLICATE` (BR-TRE-018)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The slip is held on the bank account as a `DEPOSITO` by another live document (a deposit of any session, a bank movement, a receipt by deposit): `409` with `params.documentType` and `params.documentId`; nothing is saved |

#### Alternative Flows

**A1: The whole document cash** (at Step 4) (BR-POS-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An amount equal to the document cash leaves the expected cash at the float; a later sale raises it again |

**A2: A bank account with movements already** (at Step 5) (BR-TRE-008)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The account is read `FOR SHARE` and checked active and on the same ledger account; `has_movements` stays set |

**A3: A deposit from a closed session** (at Steps 1 to 7) (BR-POS-002; the user's decision 2026-11-26, "Deposit from a closed session")

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | On a `CERRADA` session whose "Por depositar" (`toDeposit`) is above 0, its cashier or a holder of `cash.read` and `cash.operate` clicks "Registrar depósito"; the dialog shows "Por depositar" as the most it takes |
| 2 | System | Step 4 runs on the closed session: the caller is its cashier, or holds `cash.read` (E4 otherwise); under the session's lock it reads what remains to deposit (`cash_session_to_deposit`: the counted cash less the opening float, less the deposits made after the close and not voided; so the documents' cash, plus an overage or less a shortage, never the float) and refuses above it with E3 (`params.available` that remainder). Steps 5 to 7 as for an open session: the same entry (`IN`, debit the bank account's ledger account, credit the `CASH` role's account, the session's branch), dated today; the deposit is marked `afterClose`. The session's frozen figures, `deposits` included, never change: its `toDeposit` falls by the amount |
| 3 | System | A session `EN_REVISION` takes no deposit (E5): its count is not settled yet |

**Why the count above the float** (Claude's choice; the user asked for "document cash plus an overage, less its live deposits, never the float"): the remainder is the cash the count found above the float, `counted_cash - opening_float`, which equals the documents' cash less the deposits before the close, plus the difference; so an overage is added as asked and a shortage is taken away, since that cash is not in the safe and depositing it would credit the cash account for money that is not there.

#### API Endpoint

`POST /api/v1/cash-sessions/{id}/deposits`: synchronous. **`Idempotency-Key` required** (it posts to a bank account: `API_CONVENTIONS.md`, section 8). **No `If-Match`:** it creates a deposit and writes nothing of the session; its check runs under the session's lock, as a receipt's does under its sales'. Body: `bankAccountId`, `amount` (cents), `slipReference` (1 to 30). Answers `201` with the session and `Location` the session's URL (a deposit has no page of its own).

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "bankAccountId": "0193c3b0-2b00-7a10-8c01-0000000000b1", "amount": 1000000, "slipReference": "BOL-778812" }
```

**Sample Response** `201`, `Location: /api/v1/cash-sessions/{id}`, `ETag: "1"`: the session with `deposits` 1000000 more and `expectedCash` 1000000 less, its `cashDeposits` list holding the new one with `entry` `{ "number": "IN-2026-000052", "status": "POSTED" }`. The entry: line 1 debits `111020101` 1000000, line 2 credits `111010101` 1000000, both with the session's branch.

**Error codes:** `VALIDATION_FAILED` (400), `POS_DEPOSIT_ABOVE_EXPECTED` (422), `POS_SESSION_NOT_OWN` (403), `POS_SESSION_NOT_OPEN` (409), `SAL_SYSTEM_ACCOUNT_MISSING` (422), `JRN_PERIOD_MISSING` (409), `JRN_PERIOD_CLOSED` (409), `JRN_ACCOUNT_INACTIVE` (422), `JRN_LINE_DIMENSION_REQUIRED` (422), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `SERVICE_UNAVAILABLE` (503), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-POS-004-01 | Deposit on screen | The seeded cashier with an open session holding a cash sale; a seeded active bank account | "Registrar depósito"; the account, an amount below the expected cash, a slip number unique to the run; confirm | The notice with the IN number; the deposit listed "Pendiente de conciliación"; "Efectivo esperado" lower | In `finally` the session is closed with the count of the rest | e2e |
| TC-POS-004-02 | The deposit posts and marks the bank account (UC-TRE-004 E6) | An open session with expected 500 000; a bank account in GTQ with no movements | `amount` 300000 | `201` | The entry `IN-<year>-…` `POSTED`, origin `SALES`, `document` `{ CASH_DEPOSIT, id, MAIN }`, `reference` the slip, dated today: line 1 debit 300000 on the bank's ledger account, line 2 credit on the `CASH` role's account, both with the branch; `expectedCash` 200000; the bank account's `hasMovements` true and UC-TRE-004 then refuses a change of its ledger account; UC-TRE-005 lists no bank movement for it; `audit_event` `cash_deposit.record` INFO with the fields of the postconditions | api |
| TC-POS-004-03 | Above the document cash (E3, A1) | An open session of float 0 with cash sales of 100 000 | 100 001; 100 000; then 1; two deposits of 60 000 at once on a new such session | `422 POS_DEPOSIT_ABOVE_EXPECTED` with `available` 100000 and `amount` 100001; `201` (expected 0); `422` with `available` 0; one `201` and one `422` with `available` 40000 | The refused ones saved nothing and took no `IN` number | api |
| TC-POS-004-04 | Not the cashier's, closed (E4, E5) | Cashier C1's open session; C2 (`CAJERO`); the accountant (`cash.read`, `cash.operate`); a closed session of C1 | A deposit on C1's session as C2; as the accountant; on the closed one as C1 | `404 RESOURCE_NOT_FOUND`; `403 POS_SESSION_NOT_OWN` with `cashier`; `422 POS_DEPOSIT_ABOVE_EXPECTED` with `available` 0 (a closed session takes only what remains to deposit, A3, 2026-11-26) | Nothing saved | api |
| TC-POS-004-05 | Body and bank account (E2, E6) | An inactive bank account | No `bankAccountId`, `amount` or `slipReference`; `amount` 0; `slipReference` with `#`; of 31; `"depositDate": …`; a random bank account; the inactive one | `400 VALIDATION_FAILED` for each | The field codes of E2 and E6 on their fields; every error of a body in one answer | api |
| TC-POS-004-06 | The posting is refused (E7, E8) | The `CASH` role with no account; then named; today's period closed; then open; the bank's ledger account set to require a cost centre | A deposit each time | `422 SAL_SYSTEM_ACCOUNT_MISSING` with `role` `CASH`; `409 JRN_PERIOD_CLOSED`; `422 JRN_LINE_DIMENSION_REQUIRED` with `line` 1 | No deposit, number or `hasMovements` by a refusal | api |
| TC-POS-004-07 | Idempotent replay and audit | An open session | The same key and body twice; the same key with another body; no key | The stored `201` twice; `422 IDEMPOTENCY_KEY_REUSED`; `400 VALIDATION_FAILED` naming `Idempotency-Key` | One deposit, one entry, one `IN` number, one `cash_deposit.record` | api |
| TC-POS-004-08 | Tenant isolation and no permission | A session and a bank account of tenant A; the treasurer (`cash.read`, no `cash.operate`) | A deposit on A's session as a cashier of B; on B's own session naming A's bank account; as the treasurer on a session of A | `404 RESOURCE_NOT_FOUND`; `400` with `REFERENCE_NOT_FOUND` on `bankAccountId`; `403 AUTH_FORBIDDEN` with `cash.operate` | Nothing saved in either tenant | api |
| TC-POS-004-09 | The database keeps the deposit and its entry | A deposit of a session | As the owner role, each refused at commit or at once: a deposit above the expected cash; on a closed session; by another user than the cashier; its amount, account or reference changed; a delete; an entry whose debit is another account, whose credit is not the cash role's account, or of another amount, type or date; the entry voided alone by SQL; an entry inserted naming the deposit; a deposit whose bank account has `has_movements` false | The database refuses each | The guards and the deferred checks name the failure | api |
| TC-POS-004-11 | A bank movement may not use the cash account (UC-TRE-007 E4, BR-TRE-005 as revised 2026-11-26) | The `CASH` role on `111010101`; an active bank account; the treasurer | A `DEPOSITO` against `111010101`; a `NOTA_DEBITO_BANCARIA` against it; a `DEPOSITO` against "Depósitos en tránsito" | `400 VALIDATION_FAILED` with `REFERENCE_NOT_ALLOWED` on `counterpartAccountId` twice; `201` | Nothing saved by the refusals; as the owner role the movement's counterpart check refuses the cash account too; the session's deposit (TC-POS-004-02) is the route | api |
| TC-POS-004-12 | The float is not deposited (M1 (a), BR-POS-002; fix round) | An open session of float 50 000 with a cash sale of 20 000 and a cash receipt of 10 000 | 30 001; 30 000; then 1; as the owner role, a deposit of 1 inserted into a session with only its float | `422` with `available` 30000; `201` (`expectedCash` 50000, the float); `422` with `available` 0; the database refuses it | Nothing saved by the refusals (a deposit on a session in review: TC-POS-005-14) | api |
| TC-POS-004-13 | A deposit from a closed session (A3, BR-POS-002; 2026-11-26) | The `CASH_OVERAGE` role named (slice 15b stage 4); sessions of float 10 000 with a cash sale of 50 000: one closed balanced, one closed 2 000 short (within the limit), one 3 000 over; one in review | On the balanced one: its cashier 50 001, then 30 000; the treasurer 20 000, then 1; another `CAJERO`; the auditor; the short one 48 001; the over one 53 001; the one in review; as the owner role a deposit above the remainder | `422 POS_DEPOSIT_ABOVE_EXPECTED` with `available` 50000; `201`; `201`; `422` with `available` 0; `404`; `403 AUTH_FORBIDDEN` with `cash.operate`; `422` with `available` 48000 (the shortage taken away); `422` with 53000; `409 POS_SESSION_NOT_OPEN` with `EN_REVISION`; the database refuses it | `toDeposit` 50000, 20000, then 0; each entry `IN`, debit the bank, credit cash; the frozen `deposits` and `expectedCash` unchanged; each deposit `afterClose` true | api |
| TC-POS-004-14 | A deposit from a closed session on screen (A3) | The seeded cashier's session with a cash sale, closed balanced by the spec | The cashier opens the closed session; "Registrar depósito" of all of "Por depositar"; confirm | The notice with the IN number; "Por depositar" Q0.00 and no "Registrar depósito" | | e2e |
| TC-POS-004-10 | The journal does not void it (UC-JRN-003, UC-JRN-004) | A deposit's entry | `GET /journal-entries/{its entry}`; `POST /journal-entries/{it}/void` with `journal.void` | `200` with `document` `{ CASH_DEPOSIT, … }`; `409 JRN_ENTRY_BELONGS_TO_DOCUMENT` with `documentType` `CASH_DEPOSIT` | The entry and the deposit unchanged | api |
| TC-POS-004-15 | A slip once per bank account (E11, BR-TRE-018) | A live deposit with slip `B-1` to account A | Another deposit `b-1` to A; void the first, then `B-1` to A | `409 TRE_REFERENCE_DUPLICATE` with the first deposit's type and id; `200`, `201` | One deposit after the refusal | api |
