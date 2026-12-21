### UC-POS-003: Open a cash session

**Goal:** The cashier starts selling and collecting cash at a branch, with the float in the drawer.

**Description:** Opens a session at an active branch of the company with an opening float of 0 or more, 0 by default (c-10 (a)), numbered with the next `CAJ` of the year (BR-NUM-002). A person has at most one open session per branch (BR-POS-001); a second branch may have its own. Since slice 15b (BR-POS-010) the session is opened on a free active terminal of its branch (`terminalId`), and a session whose close waits for review no longer keeps its cashier from opening another at the branch (D1). Opening posts nothing: the float is cash the company already holds on the cash account (BR-POS-001). From then on the person's cash sales in Caja and card sales at that branch, and their cash receipts there, need and use this session (BR-POS-004; UC-SAL-003 E18, UC-SAL-009 E12).

**7d changes to built use cases** (their test cases are here, so those use cases keep their built status while 7d is designed, the precedent of UC-SAL-009):

- UC-SAL-003: the session (E18), the card form (A11, `CARD_RECEIVABLES`), `cashTendered` and `change`: TC-POS-003-05 to TC-POS-003-08, TC-POS-003-10, TC-POS-003-11.
- UC-SAL-009: a cash receipt's `branchId` and session (E12): TC-POS-003-05, TC-POS-003-09.
- UC-SAL-001, UC-SAL-002, UC-SAL-007, UC-SAL-008: `cashSession`, `receivedIn` `CARD`, `cashTendered`, `change`: TC-POS-002-07.
- UC-COA-006 and UC-COA-007: the two new roles: TC-POS-003-12.
- UC-SAL-004 and UC-SAL-010, the void of a counted document: TC-POS-005-08, TC-POS-005-09; UC-TRE-004 E6, a deposit sets `hasMovements`: TC-POS-004-02; UC-JRN-003 and UC-JRN-004, the documents `CASH_DEPOSIT` and `CASH_SESSION`: TC-POS-004-10, TC-POS-005-11.

The api tests that need certified sales live in `integrations` (`integrations.pos`), beside the sales' own, as UC-SAL's do (the simulated certifier is there).

| Field | Value |
|---|---|
| Primary Actor | Cashier |
| Trigger | "Abrir caja" on the counter or on "Caja"; picks the branch and the float; confirms |

**Preconditions:** Permission `cash.operate`; `dimension.lookup` or `dimension.read` for the branch picker, which reads UC-DIM-005 (`GET /dimension-lookup/branches`, BR-AUTH-017, 2026-12-21; the cashier no longer holds `dimension.read`). No open session of the person at that branch; a free active terminal at the branch.

**Postconditions (Success):** A session `ABIERTA` with its number, branch, terminal, cashier, opening date and time, and float. An `audit_event` `cash_session.open` (INFO) with the number, the branch's code, the terminal's code and the float.

**Rules:** BR-POS-001, BR-POS-004, BR-POS-007, BR-POS-010, BR-NUM-002, BR-APR-005

**Prototype:** POS38 `cashOpen38` L10990; classic `abrirCaja` L1191-1200 with its screen L1976-2018. Deliberate differences: the parity tables "Caja" and "Caja y cierre".

**Lock order:** the branch `FOR SHARE` → the terminal `FOR NO KEY UPDATE` → the advisory lock on (tenant, cashier, branch) → the `CAJ` counter → the insert ("Entities", "Cash terminals", "Lock order").

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Abrir caja". The dialog "Apertura de caja" shows Sucursal (active branches; the branches where the user already has an open session are left out; proposed: the branch of the user's last session), "Caja" (the branch's free active terminals, UC-POS-012 A1; since slice 15b) and "Fondo inicial de efectivo (Q)" (0.00), and says that the float must be in the drawer and that the sales and cash receipts of the user at that branch will count in the session. Confirms |
| 2 | Web | Sends `POST /api/v1/cash-sessions` with `{ branchId, terminalId, openingFloat }` and an `Idempotency-Key` |
| 3 | System | Validates the body (types, limits, unknown fields refused) |
| 4 | System | In one transaction: reads the branch `FOR SHARE` (an active branch of the company, E4); locks the terminal `FOR NO KEY UPDATE` (E7); takes the advisory lock on (tenant, user, branch); checks the user has no open session at the branch (E3) and no open session holds the terminal (E8); takes the next `CAJ` number of today's year in Guatemala; inserts the session `ABIERTA` with the opening date (today in Guatemala) and time (the clock); inserts the `audit_event` `cash_session.open`; stores the answer for the key. Commits |
| 5 | System | Answers `201` with the session (the detail's shape, UC-POS-002), `Location` and `ETag` |
| 6 | Web | Shows "Caja {CAJ} abierta. Ya puede registrar ventas y cobros." and the counter (or the session's page from "Caja") |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `cash.operate` |
| 2 | Web | A user without it sees no "Abrir caja" and no "Punto de venta" |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-POS-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Every field error in one answer: `REQUIRED` on `branchId` and (slice 15b) `terminalId`; `INVALID_FORMAT` on a UUID or a non-integer float; `OUT_OF_RANGE` on `openingFloat` below 0 (`params.min` 0) or above 100 000 000 (`params.max`); `UNKNOWN_FIELD` on `number`, `status`, `cashierId`, `openedAt` or an unknown field. A missing `openingFloat` is 0 |
| 2 | Web | "El fondo no puede ser negativo." under the field |

**E3: Already open** (at Step 4) `POS_SESSION_ALREADY_OPEN` (BR-POS-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The user has an open session at the branch, also when two openings run at once on two terminals (the advisory lock queues them; the unique open index is the backstop). Answers `409` with `params.session` (its number), `params.sessionId` and `params.status` (`ABIERTA`); nothing is saved and no number is kept. A session of the user whose close waits for review no longer refuses it (D1, slice 15b: before, `params.status` `EN_REVISION`) |
| 2 | Web | "Ya tiene la caja {CAJ} abierta en esta sucursal.", with a link to it |

**E4: The branch cannot be used** (at Step 4) `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `REFERENCE_NOT_FOUND` on `branchId` for an id that is not a branch of the company; `REFERENCE_INACTIVE` for an inactive branch. Answers `400` |

**E5: Missing, replayed or reused key** (at Step 2) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No `Idempotency-Key`, or not a UUID: `400 VALIDATION_FAILED` naming the header. The same key and body replay the stored `201`; another body `422 IDEMPOTENCY_KEY_REUSED`; while the first runs `409 IDEMPOTENCY_IN_PROGRESS` (`API_CONVENTIONS.md`, section 8: a create) |

**E6: Waited too long for a lock** (at Step 4) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A change of the branch, the terminal or the `CAJ` counter held past the lock timeout: nothing is saved, `503` with `Retry-After: 1` |

**E7: The terminal cannot be used** (at Step 4) `VALIDATION_FAILED`, `POS_TERMINAL_UNAVAILABLE` (BR-POS-010; slice 15b)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An id that is not a terminal of the company: `400 VALIDATION_FAILED` with `REFERENCE_NOT_FOUND` on `terminalId` (checked after the branch). An inactive terminal, or one of another branch: `422 POS_TERMINAL_UNAVAILABLE` with `params.reason` `INACTIVE` or `OTHER_BRANCH`. The database refuses both too (the session's guard) |
| 2 | Web | "La caja elegida está inactiva." or "La caja elegida es de otra sucursal.", and the terminals read again |

**E8: The terminal is taken** (at Step 4) `POS_TERMINAL_BUSY` (BR-POS-010; slice 15b)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another `ABIERTA` session holds the terminal, also when two openings on it run at once (the second waits on the terminal's lock, then sees the first). Answers `409` with `params.terminal` (its code) and `params.session` (the number holding it); nothing saved, no number kept. The unique index `cash_session_terminal_open_key` is the backstop |
| 2 | Web | "La caja {código} está ocupada por la sesión {CAJ}. Elija otra." and the terminals read again |

#### Alternative Flows

**A1: Another branch** (at Step 4) (BR-POS-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The user has an open session at another branch: the new one opens; each counts what the user does at its own branch |

**A2: Another cashier at the same branch** (at Step 4) (BR-POS-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another person has an open session at the branch: the new one opens on another terminal; each person's documents go to their own session (a drawer per cashier) |

**A3: A session of the user in review** (at Step 4) (BR-POS-001, BR-POS-010; D1, slice 15b)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The user's session at the branch waits for the review of its close: it frees its terminal and the branch, so the new session opens (on that terminal or another); the documents the user counts go to the new one |

#### API Endpoint

`POST /api/v1/cash-sessions`: synchronous. **`Idempotency-Key` required** (a create that takes a number). Body: `branchId`; `terminalId` (required since slice 15b); `openingFloat` (cents, optional, default 0).

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "branchId": "0193c1a0-2b00-7a10-8c01-000000000b01", "terminalId": "0193c1a0-2b00-7a10-8c01-0000000007e1", "openingFloat": 50000 }
```

**Sample Response** `201`, `Location: /api/v1/cash-sessions/{id}`, `ETag: "1"`: the session `CAJ-2026-000015`, `ABIERTA`, `openingFloat` 50000, every figure 0 but `expectedCash` 50000, the close's fields `null`, `sales`, `receipts` and `cashDeposits` `[]` (`receipts` `null` without `receipt.read`), `depositAccounts` the active GTQ bank accounts.

**Error codes:** `VALIDATION_FAILED` (400), `POS_SESSION_ALREADY_OPEN` (409), `POS_TERMINAL_UNAVAILABLE` (422), `POS_TERMINAL_BUSY` (409), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-POS-003-01 | Open on screen | The seeded cashier of the first demo company, no open session | "Punto de venta"; "Abrir caja"; a branch, a free terminal (since slice 15b), float 500.00; confirm | The notice with the CAJ number; the counter's header shows the session and "Efectivo esperado Q500.00" | In `finally` the cashier closes it with the count 500.00 (no difference) | e2e |
| TC-POS-003-02 | Open, number and audit | A new company; the cashier | `{ branchId, openingFloat: 50000 }`; then, with no float, at a second branch | `201` twice, `Location`, `ETag: "1"` | `CAJ-<year>-000001` and `-000002`; `ABIERTA`; `openingFloat` 50000, then 0; `cashier` the caller; `openingDate` today in Guatemala; one `audit_event` `cash_session.open` INFO each with `number`, `branch` and `openingFloat` in `after`; no journal entry | api |
| TC-POS-003-03 | One open per cashier and branch (E3, A1, A2; `params.status` since the fix round) | Cashier C1 with an open session at branch B1; cashier C2 | C1 opens at B1; C1 at B2; C2 at B1; two openings of C2 at B2 at once | `409 POS_SESSION_ALREADY_OPEN` with `session` and `sessionId`; `201`; `201`; one `201` and one `409` | The refused ones keep no `CAJ` number (the next opening takes the following one) | api |
| TC-POS-003-04 | Invalid body and branch | An inactive branch | No `branchId` (nor `terminalId`, since slice 15b); a `terminalId` `abc`; `openingFloat` −1; 100 000 001; `"abc"`; `"status": "CERRADA"`; an unknown field; a random branch id; the inactive branch | `400 VALIDATION_FAILED` for each | `REQUIRED` (twice), `INVALID_FORMAT`, `OUT_OF_RANGE` (`min` 0, `max`), `INVALID_FORMAT`, `UNKNOWN_FIELD` twice, `REFERENCE_NOT_FOUND`, `REFERENCE_INACTIVE`; nothing saved | api |
| TC-POS-003-05 | Cash in Caja needs the author's open session (UC-SAL-003 E18, UC-SAL-009 E12, BR-POS-004) | The accountant (`sale.create`, `receipt.create`, `cash.operate`) with no session; a certified credit sale of a customer; a cashier's open session at branch B1 | As the accountant: a cash sale "Caja" at B1; a card sale at B1; a cash sale on a bank account (with `bank.read` granted by the test); a credit sale; a cash receipt at B1; a receipt by transfer. Then the accountant opens at B2 and sells cash at B1; opens at B1, sells cash, closes, sells cash again | `409 POS_SESSION_REQUIRED` with `params.branch` twice; `201` twice; `409 POS_SESSION_REQUIRED`; `201`; `409 POS_SESSION_REQUIRED` at B1 (the B2 session does not count, nor the cashier's); then `201`, then `409 POS_SESSION_REQUIRED` after the close | Each refusal saves nothing and takes no `VTA`, `REC` or entry number; the accepted cash sale names the accountant's session; as the owner role, a cash sale inserted with no session, with another cashier's session, with a session of another branch or with a closed one is refused, and (L6, fix round) one whose debit is not the `CASH` role's account | api |
| TC-POS-003-06 | A card sale (UC-SAL-003 A11, BR-POS-003) | An open session; the `CARD_RECEIVABLES` role on `112010103` | A `CONTADO` sale with `receivedIn` `{ kind: "CARD" }` | `201` | The sale entry's debit on `112010103`; `receivedIn.kind` `CARD`; `cashSession` set; the session's `cardSales` raised and `expectedCash` unchanged; `customer_balance` unchanged | api |
| TC-POS-003-07 | The card role is missing (UC-SAL-003 E10) | An open session; the `CARD_RECEIVABLES` role with no account | A card sale | `422 SAL_SYSTEM_ACCOUNT_MISSING` with `role` `CARD_RECEIVABLES` | Nothing saved, no number taken | api |
| TC-POS-003-08 | Cash tendered and change (UC-SAL-003 E2) | An open session | A cash sale of 8 500 with `cashTendered` 10000; with 8500; with 8499; `cashTendered` on a card sale; on a credit sale | `201` twice (`change` 1500, then 0); `400` with `OUT_OF_RANGE` on `cashTendered` and `params.min` 8500; `NOT_ALLOWED_VALUE` on `cashTendered` twice | The tendered amount stored; the entry's debit is the total, not the tendered amount | api |
| TC-POS-003-09 | A cash receipt names its branch (UC-SAL-009) | The accountant with an open session at B1; a certified credit sale | `EFECTIVO` without `branchId`; with B1; `TRANSFERENCIA` with `branchId`; `EFECTIVO` with an inactive branch | `400 REQUIRED` on `branchId`; `201`; `400 NOT_ALLOWED_VALUE` on `branchId`; `400 REFERENCE_INACTIVE` | The `201` names the session (`cashSession`) and raises its `cashReceipts`; the receipt's entry unchanged (line 1 the cash account with no dimension, BR-SAL-019) | api |
| TC-POS-003-10 | A counter sale on screen | The seeded cashier with an open session; a product with stock | "Punto de venta"; add the product twice (one line, quantity 2); "Cobrar"; "Efectivo", 100.00 received; "Emitir factura"; then a second ticket paid by "Tarjeta" | The notice with the VTA number and the change; the header's "Efectivo esperado" raised by the first sale only | "Transferencia" not offered to the cashier (no `bank.read`); in `finally` the finance manager voids both and the session is closed | e2e |
| TC-POS-003-11 | The counter refuses without a session and below the total | The seeded cashier with no open session; then with one | Open "Punto de venta"; then a ticket with "Efectivo recibido" below the total | "Abrir caja" and no ticket; then "Emitir factura" disabled with the message of the cash received | | e2e |
| TC-POS-003-12 | The two new system roles (UC-COA-006, UC-COA-007) | A new company; the administrator | `GET /system-accounts`; `PUT CASH_DIFFERENCE` a company sub-account (UC-COA-005); `PUT CARD_RECEIVABLES` `112010103` | `200` with thirteen roles in the catalogue's order (sixteen since slice 19b stage 2, seventeen since slice 17-adj, the test counting today's) (`CASH_DIFFERENCE` and `CARD_RECEIVABLES` after `COST_OF_SALES`, before `ISR_WITHHELD`), both `account` `null`; `200` twice | `system_account.update` events; `PUT CASH_DIFFERENCE` with a bank account's ledger account is `422 COA_ACCOUNT_HELD` (BR-TRE-007) | api |
| TC-POS-003-13 | Idempotent replay, tenant isolation, no permission | A branch of tenant A; the auditor (`cash.read` only) | The same key and body twice; the same key with another body; no key; as a user of B naming A's branch; as the auditor | The stored `201` twice; `422 IDEMPOTENCY_KEY_REUSED`; `400 VALIDATION_FAILED` naming `Idempotency-Key`; `400 REFERENCE_NOT_FOUND` on `branchId`; `403 AUTH_FORBIDDEN` with `cash.operate` | One session and one number | api |
| TC-POS-003-14 | The counted document's author holds `cash.operate` (L1, BR-POS-004; fix round) | Cashier C1 with an open session at B1 and a certified credit sale of a customer; then C1's profile changed to one without `cash.operate` (with `sale.create` and `receipt.create`) | As C1: a cash sale at B1; a card sale; a cash receipt at B1; a cash sale on a bank account and a credit sale | `403 AUTH_FORBIDDEN` with `params.permission` `cash.operate` three times; the last two not refused for it | Nothing saved, no number taken by the refusals | api |
| TC-POS-003-15 | Enter at the counter (P1 of the parity check) | The seeded cashier with an open session; two products whose codes one text contains (one exactly) | Type the exact code and Enter; then a text two products contain and no code equals, and Enter | The exact product added to the ticket; then "Hay varios productos…" and nothing added | The list stays open for the choice | e2e |
| TC-POS-003-16 | On a terminal (E7, E8; slice 15b) | Terminals `CAJA-01` at B1 and at B2, `CAJA-09` at B1 deactivated; cashiers C1 and C2 and the accountant | C1 names a random terminal; `CAJA-09`; B2's terminal; then B1's `CAJA-01`; `GET /cash-sessions?terminalId=` B1's, B2's and `x`; C2 on B1's `CAJA-01`; C2 and the accountant at once on a new `CAJA-02`; then, as the owner role, a session with no terminal, on the inactive one, on another branch's, a second on the taken one, and a session's terminal changed | `400` with `REFERENCE_NOT_FOUND` on `terminalId`; `422 POS_TERMINAL_UNAVAILABLE` with `reason` `INACTIVE`, then `OTHER_BRANCH`; `201` with `terminal` `{ id, code, name }`; C1's session, none, `400 QUERY_PARAM_INVALID`; `409 POS_TERMINAL_BUSY` with `terminal` and `session`; one `201` and one `409 POS_TERMINAL_BUSY`; the database refuses each (`BR-POS-010`, `cash_session_terminal_open_key`, `BR-POS-001`) | The refusals keep no `CAJ` number; `cash_session.open` names the terminal's code | api |
| TC-POS-003-17 | A session in review frees its terminal and its cashier's branch (A3; D1) | C1's session on `CAJA-01` at B1 counted 15 000 short, above the limit | C1 opens at B1 on `CAJA-01` again; then sells cash | `201`; the sale counted in the new session | The session in review stays `EN_REVISION` | api |
| TC-POS-003-18 | The cashier opens a session from the branch picker with the lookup only (BR-AUTH-017, 2026-12-21) | The seeded cashier (`cajero`: `dimension.lookup`, no `dimension.read`) with no open session; a free terminal at 0101 | "Abrir caja" from "Caja": the branch picker offers the active branches, picks 0101 and its terminal, enters the float, confirms | The session opens with its number | The picker lists the active branches (no region, department or establishment); no `/api` answer is a 403; the session is closed or left as the seeds had it in `finally` | e2e |
