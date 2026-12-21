### UC-POS-005: Close a cash session

**Goal:** The cashier counts the drawer and closes the session; any shortage or overage is in the books at once.

**Description:** The cashier of an open session, or a supervisor for an orphaned one (A5, BR-POS-008), sends the cash counted (arqueo) and the expected cash the screen showed (BR-POS-006). In one transaction, under the session's lock: the expected cash is computed and must equal what the screen showed (E3); no counted sale may still be pending certification or cancellation (E5); the session's float, cash sales, cash receipts, shortage repayments (since slice 15b stage 5, BR-POS-014), card sales, deposits, expected cash, count and difference (counted − expected) are frozen; a non-zero difference needs a note and posts one entry through `ledger.api.Postings`: a shortage (faltante) `EG`, crediting the `CASH` role's account and debiting the `CASH_DIFFERENCE` role's (since slice 15b stage 4 the shortage is the company's, `shortageBearer` `COMPANY`, BR-POS-013); an overage (sobrante) `IN`, debiting cash and crediting the `CASH_OVERAGE` role's account (since slice 15b stage 4; `CASH_DIFFERENCE` before), both lines with the session's branch and the dimensions the close names. So the ledger's cash moves as the drawer did. A difference whose absolute value is above the company's limit (UC-POS-008; Q100.00 by default) posts nothing: the session becomes `EN_REVISION` with the count frozen, and a second person confirms or rejects it (A6, UC-POS-007, BR-POS-007). After the count the session's figures never change (but a rejection's, which discards the count): a counted document voided later is reversed outside it (BR-POS-005).

**Why the hold while a sale is pending certification:** a counted cash sale still `PENDIENTE` may be rejected (BR-SAL-011, BR-SAL-013). Rejected after the close, its reversal would lower the ledger's cash while the cash stays in the counted drawer, and the corrected invoice issued in the next session would count the same cash again as a false shortage. Rejected before the close, it drops out of the expected cash and the drawer still holds the money for the corrected sale. Held, as a period's close is held by such sales (BR-PER-005). The certifier usually answers within the request; the worker settles the rest. **A pending cancellation holds it too** (L3 of the fix round, the user's call): a counted sale `ANULACION_PENDIENTE` is cancelled or kept by the certifier; cancelled before the close, it drops out of the expected cash (the refund leaves the drawer), after the close it is reversed outside the drawer, so the close waits for the answer as the period's close does (ADR-0018, amendment 1 (b)). What operations do when the certifier is down: "Module Overview", "When the certifier is down".

**Open question for the accountant:** see "Module Overview".

| Field | Value |
|---|---|
| Primary Actor | Cashier |
| Trigger | "Cerrar caja / arqueo" on the session's page or the counter; counts; confirms |

**Preconditions:** Permission `cash.operate`. The caller's own open session (or, with `cash.read`, an orphaned one: A5), with no counted sale pending certification or cancellation. For a non-zero difference within the limit: the `CASH` role and the difference's role (`CASH_DIFFERENCE` for a shortage, `CASH_OVERAGE` for an overage, BR-POS-013) name accounts, and an open period for today; above it, an open period for today (A6).

**Postconditions (Success):**

- The session `CERRADA` (or `EN_REVISION` above the limit, A6) with its frozen figures, `counted_cash`, `difference`, `close_notes`, `closed_at`, `closed_by`, `close_date`, the close's dimensions, and `version` one higher; a shortage closed `CERRADA` has `shortage_bearer` `COMPANY` (BR-POS-013, slice 15b stage 4).
- With a difference within the limit: its entry `POSTED` (type `EG` or `IN`, origin `SALES`, document `CASH_SESSION`, purpose `MAIN`, the next number of its type for the year, `reference` the CAJ number, dated today).
- An `audit_event` `cash_session.close`, CRITICAL with a difference and INFO without (BR-AUD-002), with the number, the status it leaves (`CERRADA` or `EN_REVISION`), the float, the four totals, the expected and counted cash, the difference, the limit, the notes, the shortage's bearer (`COMPANY` for a shortage closed `CERRADA`, else `null`; slice 15b stage 4) and the entry's number (`null` in review); the ledger's `journal_entry.post`.
- No more document can be counted in the session (BR-POS-004).

**Rules:** BR-POS-001, BR-POS-005, BR-POS-006, BR-POS-007, BR-POS-008, BR-POS-013, BR-SAL-011, BR-COA-007, BR-DIM-002, BR-JRN-001, BR-JRN-004, BR-JRN-011, BR-JRN-013, BR-JRN-014, BR-PER-004, BR-PER-005, BR-NUM-001, BR-AUD-002, BR-APR-005

**Prototype:** POS38 `closeCash38` L10994; classic `cerrarCaja` L1218-1228 with `hacerCerrarCaja` L2019-2030. Deliberate differences: the parity tables "Caja" and "Caja y cierre".

**Lock order:** the session `FOR NO KEY UPDATE` → its documents read → with a difference, `Postings.post` (the `EG` or `IN` counter) ("Entities", "Lock order").

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Cerrar caja / arqueo". The dialog shows "Efectivo esperado", "Tarjetas · Depósitos" for reference, and asks "Conteo físico de efectivo (Q)"; as the user types it shows the difference ("Cuadra", "Faltante de Q…", "Sobrante de Q…") and, with a difference, "Observaciones" (required) and Centro de costo, Línea de negocio and Proyecto (each proposed from the default of the account the difference posts to, UC-COA-004: `CASH_DIFFERENCE` for a shortage, `CASH_OVERAGE` for an overage since slice 15b stage 4, a picker the user has not changed following the sign as the count is typed; for who may use the lookups, and required where that account requires it: the two accounts' flags and defaults are read through UC-COA-010 with `systemRole=CASH_DIFFERENCE&systemRole=CASH_OVERAGE`, and the values through UC-DIM-005, BR-AUTH-017, 2026-12-21). It says a difference within the limit posts at once, a shortage to "Diferencias de caja" borne by the company and an overage to "Sobrantes de caja", and is logged as critical, and the session cannot be reopened. Confirms |
| 2 | Web | Sends `POST /api/v1/cash-sessions/{id}/close` with `{ countedCash, expectedCash, notes, costCenterId, businessLineId, projectId }`, `If-Match: "<version>"` and an `Idempotency-Key` |
| 3 | System | Validates the body |
| 4 | System | In one transaction: locks the session `FOR NO KEY UPDATE` by its id; checks it is the caller's, or an orphaned one closed by a holder of `cash.read` (E4, A5), and `ABIERTA` (E7), then the version (E8); reads its documents (every writer of a counted document holds the session `FOR SHARE`, so they are all committed or not); checks no counted sale is `PENDIENTE` or `ANULACION_PENDIENTE` (E5); computes its totals and expected cash and checks the expected cash equals the body's (E3); computes the difference; with a difference checks the notes (E2); reads the company's limit (its `cash_setting` row `FOR SHARE`, 10 000 cents without one): above it, A6 |
| 5 | System | With a difference: reads the `CASH` role's account and the difference's role's (BR-POS-013: `CASH_DIFFERENCE` for a shortage, which the company bears, `CASH_OVERAGE` for an overage; only that role, E6) and the close's dimensions (active values of the company, E9); posts the entry through `Postings.post` with UC-JRN-001's checks: dated today in Guatemala; `reference` the CAJ number; `concept` "Faltante de caja {CAJ} · {cajero}" or "Sobrante de caja {CAJ} · {cajero}", cut at 200; line 1 the cash account (a credit for a shortage, a debit for an overage), line 2 the role's account on the other side, both for the absolute difference, with the session's branch and the close's dimensions, nothing filled in (BR-DIM-002) |
| 6 | System | Updates the session to `CERRADA` with the frozen figures, the count, the difference, the notes, who and when, the dimensions and the entry, and for a shortage `shortage_bearer` `COMPANY` (BR-POS-013), raising its version; inserts the `audit_event` `cash_session.close`; stores the answer for the key. Commits |
| 7 | System | Answers `200` with the session (UC-POS-002's shape) and the new `ETag` |
| 8 | Web | Shows "Caja {CAJ} cerrada: cuadra." or "Caja {CAJ} cerrada con un faltante (sobrante) de Q…; se registró la partida {número}." (or, A6, "El cierre de la caja {CAJ} quedó pendiente de revisión: la diferencia de Q… supera el límite de Q….") and the session's page |

#### Error Flows

Every refusal changes nothing and takes no number.

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `cash.operate` |

**E2: Invalid body** (at Steps 3 and 4) `VALIDATION_FAILED` (BR-POS-006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Every field error in one answer: `REQUIRED` on `countedCash` and `expectedCash`; `INVALID_FORMAT` on a non-integer amount or a UUID; `OUT_OF_RANGE` on `countedCash` below 0 or above 100 000 000 000; `TOO_LONG` on `notes` over 500; `UNKNOWN_FIELD` on `difference`, `status` or an unknown field. At step 4, with a difference, `REQUIRED` on a missing or blank `notes` |
| 2 | Web | "Ingrese el efectivo contado."; "Explique la diferencia." |

**E3: The expected cash changed** (at Step 4) `POS_EXPECTED_CHANGED` (BR-POS-006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The expected cash computed under the lock differs from the body's (a sale, receipt or void since the screen was read, perhaps from another tab). Answers `409` with `params.expected` (cents, now) |
| 2 | Web | Shows the new expected cash and asks the cashier to count again before closing |

**E4: Not the cashier's session** (at Step 4) `POS_SESSION_NOT_OWN` (BR-POS-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-POS-004 E4: `403` with `params.cashier` for a caller with `cash.read` while the cashier can still close it (an active user holding `cash.operate`; else A5), else `404` |

**E5: Sales pending certification or cancellation** (at Step 4) `POS_SALES_PENDING_CERTIFICATION` (BR-POS-006, BR-SAL-011)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A sale the session counts is still `PENDIENTE` or, since the fix round (L3), `ANULACION_PENDIENTE`. Answers `409` with `params.count` |
| 2 | Web | "Hay {n} venta(s) pendientes de certificar o de anular: la caja se podrá cerrar cuando el certificador responda." with the sales listed on the page |

**E6: A system account is missing** (at Step 5) `SAL_SYSTEM_ACCOUNT_MISSING` (BR-POS-006, BR-COA-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | With a difference, the `CASH` role or the difference's role (`CASH_DIFFERENCE` for a shortage, `CASH_OVERAGE` for an overage since slice 15b stage 4, BR-POS-013) names no account. Answers `422` with `params.role`. A close without a difference needs none, and a close names no role it does not post to |
| 2 | Web | Says the system account "Diferencias de caja", "Sobrantes de caja" (or "Caja") is missing and, for `account.update`, points to "Cuentas del sistema" (UC-COA-007); the cashier keeps the count and tries again once it is named |

**E7: Already closed** (at Step 4) `POS_SESSION_NOT_OPEN` (BR-POS-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The session is `CERRADA` or `EN_REVISION`, also when two closes run at once and the other got there first. Answers `409` with `params.status` |

**E8: Stale or missing version** (at Steps 3 and 4) `VERSION_CONFLICT`, [api] `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `If-Match` differs from the session's version while it is still `ABIERTA`: `412` with `params.current`. No `If-Match`: `428` |

**E9: The posting is refused** (at Step 5) `VALIDATION_FAILED`, `JRN_PERIOD_MISSING`, `JRN_PERIOD_CLOSED`, `JRN_ACCOUNT_INACTIVE`, `JRN_LINE_DIMENSION_REQUIRED`, `JRN_LINE_DIMENSION_INACTIVE` (BR-PER-004, BR-JRN-004, BR-JRN-011, BR-JRN-013, BR-DIM-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A close dimension that is not a value of the company (`400`, `REFERENCE_NOT_FOUND`) or is inactive (`REFERENCE_INACTIVE`); the ledger's answer, unchanged: no period for today (`409`); the period closed (`409`); an account inactive (`422`); an account that requires a dimension the close does not name (`422`, `line` 1 the cash account, 2 the difference account) Since slice 13b a document of a closed month is not refused for it: its entry posts today in the current month, the document keeping its date (UC-JRN-001 A-late, BR-JRN-018); `JRN_PERIOD_CLOSED` then names the current month, closed too. |
| 2 | Web | Marks the dimension the account requires and keeps the count |

**E10: Missing, replayed or reused key** (at Step 2) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-POS-003 E5. A replay answers the stored `200`: no second entry |

**E11: Waited too long for a lock** (at Steps 4 to 6) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A sale, receipt, void or deposit of the session, the counter or a close of the period held past the lock timeout: nothing changes, `503` with `Retry-After: 1` |

#### Alternative Flows

**A1: The drawer balances** (at Step 4) (BR-POS-006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The difference is 0: no entry, no notes needed (they are kept if sent), no system account read; the event `cash_session.close` is INFO |

**A2: An overage** (at Step 5) (BR-POS-006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The count is above the expected cash: the entry is `IN`, debiting the cash account and crediting the `CASH_OVERAGE` role's account (since slice 15b stage 4, BR-POS-013; the `CASH_DIFFERENCE` account before); the session has no bearer |

**A3: The expected cash is below zero** (at Step 4) (BR-POS-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A counted document was voided after its cash was deposited: the expected cash is negative and the close runs the same way; the difference is the count less it (a refund paid from outside the drawer shows as an overage, and the note says so) |

**A4: The user cancels** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Chooses "Cancelar". Nothing is sent |

**A5: A supervisor closes an orphaned session** (at Step 4) (BR-POS-008, fix round 2026-11-26)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | A holder of `cash.read` and `cash.operate` opens a session whose page says its cashier is orphaned (`cashierOrphaned`), counts the drawer and closes it with "Cerrar caja / arqueo" |
| 2 | System | The cashier is no longer an active user of the company or no longer holds `cash.operate` (`auth.api.UserGrants`, read under the session's lock): the close runs as the cashier's would, `closed_by` the supervisor; the same limit applies, and a close above it waits for a third person (UC-POS-007 E4). While the cashier can still close it, E4 |

**A6: The difference is above the limit** (at Steps 4 to 6) (BR-POS-007, fix round 2026-11-26)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The difference's absolute value is above the company's limit: no system account is read and nothing posts; the close's dimensions are checked (E9's field codes) and the period of today is checked and held shared (`Postings.checkPeriod`: E9's `JRN_PERIOD_MISSING`, `JRN_PERIOD_CLOSED`), so the period cannot close while the session waits (BR-PER-005); the session becomes `EN_REVISION` with the frozen figures, the count, the notes, who and when, the close date and the dimensions; `cash_session.close` CRITICAL with `status` `EN_REVISION` and the limit. The answer is `200` with the session |
| 2 | Web | "El cierre de la caja {CAJ} quedó pendiente de revisión: la diferencia de Q… supera el límite de Q…."; the page shows "Pendiente de revisión" |

#### API Endpoint

`POST /api/v1/cash-sessions/{id}/close`: synchronous. `@RequiresPermission("cash.operate")`; the service requires `cash.read` too for an orphaned session of another person (A5). **`If-Match` required** (an action). **`Idempotency-Key` required** (it may post an entry). Body: `countedCash` (cents), `expectedCash` (cents, what the screen showed), `notes` (optional, up to 500; required with a difference), `costCenterId`, `businessLineId`, `projectId` (optional; used only with a difference).

**Headers Required:** `Content-Type: application/json`, `If-Match`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "1"`

```json
{ "countedCash": 595000, "expectedCash": 600000, "notes": "Billete de Q50 faltante" }
```

**Sample Response** `200`, `ETag: "2"`: the session `CERRADA` with `expectedCash` 600000, `countedCash` 595000, `difference` -5000, `closeNotes`, `closedAt`, `closedBy`, `closeEntry` `{ "number": "EG-2026-000031", "status": "POSTED" }`, `shortageBearer` `COMPANY`. The entry: line 1 credits `111010101` 5000, line 2 debits the `CASH_DIFFERENCE` account 5000, both with the session's branch.

**Error codes:** `VALIDATION_FAILED` (400), `POS_EXPECTED_CHANGED` (409), `POS_SALES_PENDING_CERTIFICATION` (409), `POS_SESSION_NOT_OWN` (403), `POS_SESSION_NOT_OPEN` (409), `SAL_SYSTEM_ACCOUNT_MISSING` (422), `JRN_PERIOD_MISSING` (409), `JRN_PERIOD_CLOSED` (409), `JRN_ACCOUNT_INACTIVE` (422), `JRN_LINE_DIMENSION_REQUIRED` (422), `JRN_LINE_DIMENSION_INACTIVE` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `SERVICE_UNAVAILABLE` (503), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-POS-005-01 | Close with a shortage on screen | The seeded cashier's open session with a cash sale; the demo's `CASH_DIFFERENCE` named | "Cerrar caja / arqueo"; a count Q1.00 below the expected; "Observaciones"; confirm | The notice with the shortage and the entry's number; the page "Cerrada" with "Faltante de Q1.00" | No close on the closed session; "Por depositar" shows the count above the float and "Registrar depósito" is offered (UC-POS-004 A3); the sale is voided in `finally` by the finance manager | e2e |
| TC-POS-005-02 | A balanced close (A1) | An open session: float 50 000, a cash sale 20 000, a deposit 10 000 | `countedCash` 60000, `expectedCash` 60000, no notes | `200`, `ETag: "2"` | `CERRADA`; the frozen `openingFloat`, `cashSales` 20000, `deposits` 10000, `expectedCash` 60000, `difference` 0; `closeEntry` `null`; `audit_event` `cash_session.close` INFO with the figures; no system account read (the `CASH_DIFFERENCE` role unnamed in this company) | api |
| TC-POS-005-03 | A shortage and an overage post (A2, BR-AUD-002, BR-POS-013) | Two open sessions of expected 40 000; `CASH` and `CASH_DIFFERENCE` named, `CASH_OVERAGE` not | Counts 35000 with notes; 41000 with notes; `CASH_OVERAGE` named; 41000 again | `200`; `422 SAL_SYSTEM_ACCOUNT_MISSING` with `role` `CASH_OVERAGE`; `200` | The first: entry `EG-<year>-…` `{ CASH_SESSION, id, MAIN }`, `reference` the CAJ number: line 1 credit 5000 on the cash account, line 2 debit 5000 on the `CASH_DIFFERENCE` account, with the branch; `shortageBearer` `COMPANY` (and in the audit); the shortage read no `CASH_OVERAGE`; the second `IN`, line 1 debit 1000 cash, line 2 credit 1000 on the `CASH_OVERAGE` account, no bearer; `difference` −5000 and 1000; both `cash_session.close` CRITICAL | api |
| TC-POS-005-04 | The expected cash changed (E3) | An open session of expected 40 000 read by the page | A cash sale of 1 000 issued in another tab; then close with `expectedCash` 40000; then with 41000 | `409 POS_EXPECTED_CHANGED` with `expected` 41000; `200` | Nothing changed by the refusal | api |
| TC-POS-005-05 | Held while a sale is pending (E5) | An open session; the simulated certifier unreachable; a cash sale left `PENDIENTE` | Close; set the certifier to succeed and run the worker; close again | `409 POS_SALES_PENDING_CERTIFICATION` with `count` 1; then `200` | UC-POS-002 showed `pendingCertification` 1 between; a sale rejected while pending dropped out of the expected cash before the close (TC-POS-005-08) | api |
| TC-POS-005-06 | The difference account is missing; its dimensions (E6, E9) | An open session of expected 40 000; the `CASH_DIFFERENCE` role with no account; then named on an account that requires a cost centre | Close at 39000 with notes; then at 39000 without a cost centre; then with an inactive cost centre; then with an active one; and a session closed at its expected cash while the role is unnamed | `422 SAL_SYSTEM_ACCOUNT_MISSING` with `role` `CASH_DIFFERENCE`; `422 JRN_LINE_DIMENSION_REQUIRED` with `line` 2; `400 REFERENCE_INACTIVE` on `costCenterId`; `200`; `200` | Both entry lines carry the branch and the cost centre; the refusals changed nothing and took no number | api |
| TC-POS-005-07 | Body, notes, versions, key | An open session at version 1 | No `countedCash`; −1; a difference without `notes`; `notes` of 501; `"difference": 0`; `If-Match: "0"`; no `If-Match`; no key; the same key and body twice | `400` (`REQUIRED`, `OUT_OF_RANGE`, `REQUIRED` on `notes`, `TOO_LONG`, `UNKNOWN_FIELD`); `412` with `current` 1; `428`; `400` naming `Idempotency-Key`; the stored `200` replayed | One close, one entry | api |
| TC-POS-005-08 | A counted document voided while open (BR-POS-005, UC-SAL-004, UC-SAL-010) | The `CASH_OVERAGE` role named (slice 15b stage 4); an open session: float 0; certified cash sales of 10 000 and 20 000; a cash receipt of 5 000; a deposit of 30 000; a cash sale rejected by the simulated certifier at issue | The finance manager voids the 10 000 sale (UC-SAL-004) and the receipt (UC-SAL-010); then the session is closed | `200` each | After the rejection the expected cash did not count the rejected sale (35 000 before the deposit); after the voids `expectedCash` is −10000 (20 000 − 30 000), accepted; the close with count 0 and notes posts an overage of 10 000 (A3) | api |
| TC-POS-005-09 | A counted document voided after the close (BR-POS-005) | A closed session with a certified cash sale of 10 000 counted | The finance manager voids the sale | `200` | The session's frozen figures, version and entry unchanged; the sale's reversal credits the cash account on the sale's date; UC-POS-002 lists it with `voidedAfterClose` true; the cashier (its issuer) voiding it is still `422 JRN_VOID_BY_AUTHOR` (BR-APR-007) | api |
| TC-POS-005-10 | Not the cashier's, closed, tenant isolation, no permission | C1's open session; C2 (`CAJERO`); the accountant; a closed session; a session of tenant A; the auditor | Close C1's as C2; as the accountant; close the closed one; A's as a cashier of B; as the auditor; two closes of one session at once | `404`; `403 POS_SESSION_NOT_OWN`; `409 POS_SESSION_NOT_OPEN`; `404`; `403 AUTH_FORBIDDEN` with `cash.operate`; one `200` and one `409 POS_SESSION_NOT_OPEN` or `412` | One entry only | api |
| TC-POS-005-11 | The journal does not void the close's entry (UC-JRN-003, UC-JRN-004) | A close with a shortage | `GET` its entry; `POST /journal-entries/{it}/void` | `200` with `document` `{ CASH_SESSION, … }`; `409 JRN_ENTRY_BELONGS_TO_DOCUMENT` with `documentType` `CASH_SESSION` | Unchanged | api |
| TC-POS-005-12 | The database keeps the session | An open and a closed session | As the owner role, each refused at once or at commit: a second open session of the cashier at the branch; a session inserted `CERRADA`; a close with frozen totals other than its documents', an `expected_cash` or a `difference` that breaks its formula, a difference without notes or without an entry, an entry without a difference, `closed_by` another than the cashier; a closed session changed or reopened; a delete; the close entry voided alone by SQL, of the wrong type for its sign, or on other accounts (since slice 15b stage 4 the message names the role's account on line 2, `CASH_DIFFERENCE` for the company's shortage); a sale or a receipt inserted into the closed session | The database refuses each | The guards and the deferred checks name the failure | api |
| TC-POS-005-13 | At once: sales, receipts, voids, a deposit and the close | An open session with sales; the certifier succeeding | Rounds of: a cash sale and the close at once; a sale's void reversal and a deposit of the whole document cash at once; a cash receipt and the close at once; two cash sales of the cashier in two tabs | Each pair serialises: either the document and then the close's `409 POS_SALES_PENDING_CERTIFICATION` (the sale still pending when the close gets the lock) or `409 POS_EXPECTED_CHANGED` (once certified, or a receipt: the page's figure), or the close and then the document's `409 POS_SESSION_REQUIRED`; either the reversal and then the deposit's `422`, or the deposit and then the reversal (expected below 0); both sales `201` without waiting for each other | No deadlock in any round; after each the frozen or computed figures equal the sums of the live documents | api |
| TC-POS-005-14 | Above the limit (A6, BR-POS-007; fix round) | Sessions of expected 40 000; the company's limit unset (Q100.00), then set to 5 000 | Count 30 000 (−10 000, at the limit) with notes; another 29 999 (−10 001) with notes; then with the limit 5 000 a count of 45 001; on the session in review: a deposit, a cash sale, a cash receipt, a deposit's void, a close, a new opening of the cashier at the branch, the period's close (UC-PER-003) | `200` `CERRADA` with its `EG` entry; `200` `EN_REVISION` with `closeEntry` `null`; `200` `EN_REVISION`; `409 POS_SESSION_NOT_OPEN` with `status` `EN_REVISION` for the deposit, the void and the close; `409 POS_SESSION_REQUIRED` for the sale and the receipt; `409 POS_SESSION_ALREADY_OPEN` with `status` `EN_REVISION`; `409 PER_DOCUMENTS_PENDING` with `holder` `CASH_SESSION`; then, with today's period closed, a close above the limit `409 JRN_PERIOD_CLOSED` and the session still `ABIERTA` (A6's `Postings.checkPeriod`) | No entry, no system account read for the two in review; `cash_session.close` CRITICAL with `status` `EN_REVISION`, the difference and the limit; the frozen figures and the count kept | api |
| TC-POS-005-15 | A pending cancellation holds the close (L3; fix round) | An open session with a certified cash sale; its void requested by the finance manager with the certifier slow, so it is `ANULACION_PENDIENTE` | Close; then the certifier answers and the worker settles the cancellation; close again with the new expected cash | `409 POS_SALES_PENDING_CERTIFICATION` with `count` 1; then `200` | UC-POS-002 showed `pendingCertification` 1 between; the cancelled sale is out of the frozen `cashSales`; as the owner role the guard refuses the close while the sale is `ANULACION_PENDIENTE` | api |
| TC-POS-005-16 | A supervisor closes an orphaned session (A5, BR-POS-008; fix round) | Cashier C1's open session of expected 40 000; the treasurer (`cash.read`, `cash.operate`); cashier C2 (`CAJERO`) | The treasurer closes it while C1 is active with `cash.operate`; C1 set inactive: C2 closes it; the treasurer closes it at 39 000 with notes; another orphaned session (C1's profile without `cash.operate`) closed by the treasurer at 20 000; that one reviewed by the treasurer, then by the accountant | `403 POS_SESSION_NOT_OWN`; `404`; `200` `CERRADA` with its `EG` entry and `closedBy` the treasurer; `200` `EN_REVISION`; `422 POS_REVIEW_SAME_PERSON` with `role` `COUNTER`; `200` `CERRADA` | As the owner role, a close with `closed_by` another than the cashier is refused while the cashier is an active user holding `cash.operate` | api |
| TC-POS-005-17 | A close above the limit on screen (A6; fix round) | The seeded cashier's open session with a cash sale | "Cerrar caja / arqueo"; a count Q150.00 below the expected; notes; confirm | The dialog warned the close waits for review; the notice; the page "Pendiente de revisión" with no deposit or close action | In `finally` the treasurer confirms it (UC-POS-007) and the finance manager voids the sale | e2e |
| TC-POS-005-18 | The database keeps the shortage's bearer and the difference's account (BR-POS-013; slice 15b stage 4) | Two open sessions of float 10 000; the three roles named | As the owner role, closes written by hand with their entries: a shortage within the limit borne by the cashier, or by no one; an overage or a balanced close with a bearer; an overage with line 2 on `CASH_DIFFERENCE`; the company's shortage with line 2 on `CASH_SHORTAGE_RECEIVABLE`; an overage with `CASH_OVERAGE` unnamed; then each close as the application writes it; a closed session's bearer changed | Each refused at once or at commit, naming the guard (`borne by the company`), `cash_session_shortage_bearer_ck`, or the agreement (the role's account on line 2, the roles needed); the two controls commit | The bearer never changes after the close (`BR-POS-001`) | api |
| TC-POS-005-19 | The bearer of the shortages closed before (BR-POS-013; slice 15b stage 4) | A scratch database migrated to the version before `V20261211110400`, holding two companies' sessions: closed with a shortage, an overage and none, in review, open | Migrate | The closed shortages of both companies `COMPANY`, every other session none, versions untouched; FORCE and the two triggers the backfill disabled restored | `cash_session_shortage_bearer_ck` refuses a bearer on an overage, a balanced close, a session in review or open, none on a closed shortage, and another value | api |
| TC-POS-005-20 | A session closes holding a cash refund of a credit note (slice 15d stage 4) | A cash sale, a cash credit note of 4 000 at the till from a session with a float of 10 000 | Deposit 6 001 (refused), close with 6 000 counted, then void the note | Expected cash 6 000; `noteRefunds` 4 000 frozen (the database refuses to rewrite it); the later void reverses to the cash account outside the session and the closed session is as counted; no drift | BR-POS-001, BR-POS-005 | api |
| TC-POS-005-21 | The cashier closes with a difference, the dimensions prefilled from the lookups (BR-AUTH-017, 2026-12-21) | The seeded cashier (`cajero`: the lookup codes only) with an open session; `CASH_DIFFERENCE`'s account requires a cost centre and names one as its default (the seeds or set by the administrator and restored in `finally`) | "Cerrar caja / arqueo": a count Q5.00 short, "Observaciones" | "Centro de costo" is prefilled with the account's default and marked required; the close is accepted | A count turned into an overage proposes `CASH_OVERAGE`'s defaults while the picker is untouched; no `/api` answer is a 403; the session and the account's setting are put back in `finally` | e2e |
