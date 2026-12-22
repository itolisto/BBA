### UC-POS-007: Review a close

**Goal:** A second person decides on a close whose difference is above the company's limit: it posts, or the drawer is counted again.

**Description:** Written in the fix round of 7d (2026-11-26, the user's decision M1 (b), BR-POS-007). A session `EN_REVISION` holds a count whose difference's absolute value is above the company's limit (UC-POS-005 A6). A person holding `cash.read` and `cash.operate` who is neither its cashier nor who counted it (`closed_by`) confirms or rejects it with a reason. **Confirm:** the difference posts as a close's does (UC-POS-005 step 5: `EG` for a shortage, `IN` for an overage, the `CASH` role's account and the difference's role's, the session's branch and the count's dimensions); since slice 15b stage 4 the reviewer who confirms a shortage names who bears it (BR-POS-013, c-94 b): `CASHIER`, posted to the `CASH_SHORTAGE_RECEIVABLE` role's account (a receivable from the cashier), or `COMPANY`, posted to the `CASH_DIFFERENCE` role's (a loss); an overage names no bearer and posts to `CASH_OVERAGE`, **dated the count's business date** (`close_date`), whose period the count held open (BR-PER-005); the session becomes `CERRADA` with the reviewer, the time and the reason. **Reject:** the count is discarded (every close column back to empty) and the session returns to `ABIERTA`: its cashier, or a supervisor for an orphaned one, counts it again (UC-POS-005), which may come back to review. **Why a rejection reopens it** (the user asked to decide): the reviewer cannot count the drawer, and the usual cause of a large gap is a miscount (a bundle counted twice, a note in the wrong slot), so the fix is a new count by who holds the drawer; the discarded count stays in the audit log. **Why the count's date:** the difference belongs to the day the drawer was counted, and the period close waits for the review (UC-PER-003 E7), so the entry fits its own month.

| Field | Value |
|---|---|
| Primary Actor | Cash supervisor |
| Trigger | "Revisar cierre" on a session's page that reads "Pendiente de revisión"; chooses "Confirmar" or "Rechazar", writes the reason and confirms |

**Preconditions:** Permissions `cash.read` and `cash.operate`. The session `EN_REVISION`; the caller is neither its cashier nor who counted it. To confirm: the `CASH` role and the difference's role (`CASH_SHORTAGE_RECEIVABLE` or `CASH_DIFFERENCE` for a shortage by its bearer, `CASH_OVERAGE` for an overage; BR-POS-013) name accounts and the period of the count's date is open.

**Postconditions (Success):**

- Confirmed: the session `CERRADA` with `close_entry_id`, `reviewed_by`, `reviewed_at`, `review_reason`, for a shortage `shortage_bearer` (slice 15b stage 4), `version` one higher; the entry `POSTED` (type `EG` or `IN`, origin `SALES`, document `CASH_SESSION`, purpose `MAIN`, the next number of its type for the year of the close date, `reference` the CAJ number, dated `close_date`); the ledger's `journal_entry.post`.
- Rejected: the session `ABIERTA` with none of the close's columns, `version` one higher, on its own terminal (slice 15b); it counts documents and takes deposits again.
- Either way an `audit_event` `cash_session.review` CRITICAL (BR-AUD-002: a cash-session difference) with the number, the decision, the reason, the count, the expected cash, the difference, the shortage's bearer (a confirmed shortage; else `null`) and the entry's number (confirmed) or `null`.

**Rules:** BR-POS-006, BR-POS-007, BR-POS-008, BR-POS-010, BR-POS-013, BR-COA-007, BR-DIM-002, BR-JRN-001, BR-JRN-004, BR-JRN-011, BR-JRN-013, BR-JRN-014, BR-PER-004, BR-PER-005, BR-NUM-001, BR-AUD-002, BR-APR-005

**Prototype:** none: neither engine has a limit or a review (the classic close logs the difference as CRITICO, L1223-1225; POS38 says "Requiere revisión." and nothing reviews it, L10994). The parity table "Caja y cierre".

**Lock order:** the session `FOR NO KEY UPDATE` → a confirmation's `Postings.post` (the accounts and dimensions shared, the period shared, the `IN` or `EG` counter), or a rejection's terminal `FOR NO KEY UPDATE` and advisory lock (E10, slice 15b) → the update ("Entities", "Lock order"; the layer of a close).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | On the session's page, clicks "Revisar cierre" (shown to who holds `cash.read` and `cash.operate` while the session is `EN_REVISION`, disabled for its cashier and for who counted it with the reason). The dialog shows the count, the expected cash, the difference ("Faltante" or "Sobrante"), the limit, the notes and who counted; asks "Confirmar" (the difference posts dated the count's date and the session closes: an overage to "Sobrantes de caja"; a shortage by who bears it) or "Rechazar" (the count is discarded and the session reopens to be counted again), the reason (required, up to 500) and, for a shortage, "¿Quién asume el faltante?" (since slice 15b stage 4, BR-POS-013: "Cajero", kept as owed by the cashier in "Faltantes de caja por cobrar a cajeros", or "Empresa", a loss in "Diferencias de caja"; required to confirm, "Elija quién asume el faltante." while unchosen). Confirms |
| 2 | Web | Sends `POST /api/v1/cash-sessions/{id}/review` with `{ decision, reason, bearer }` (`bearer` only to confirm a shortage), `If-Match: "<version>"` and an `Idempotency-Key` |
| 3 | System | Validates the body (`decision` `CONFIRM` or `REJECT`; `reason` 1 to 500 after trimming; `bearer` `CASHIER` or `COMPANY`, never with `REJECT`; unknown fields refused) |
| 4 | System | In one transaction: locks the session `FOR NO KEY UPDATE` by its id; checks the caller may see it (E2: `cash.read`, or its own cashier) and it is `EN_REVISION` (E3); checks the caller is neither its cashier nor who counted it (E4), then the version (E5) |
| 5 | System | Confirm: checks the bearer against the count's sign (E8: required for a shortage, refused for an overage); reads the `CASH` role's account and the difference's role's (E6: `CASH_SHORTAGE_RECEIVABLE` for a shortage the cashier bears, `CASH_DIFFERENCE` for one the company bears, `CASH_OVERAGE` for an overage; only that role) and posts the entry through `Postings.post` with UC-JRN-001's checks (E7): dated `close_date`; `reference` the CAJ number; `concept` "Faltante de caja {CAJ} · {cajero}" or "Sobrante de caja {CAJ} · {cajero}", cut at 200; line 1 the cash account, line 2 the role's account, both for the absolute difference, with the session's branch and the count's dimensions; updates the session to `CERRADA` with the entry, the reviewer, the time, the reason and, for a shortage, its bearer. Reject: checks it may reopen (E10), then updates the session to `ABIERTA`, every close column `NULL`. Either way raises its version; inserts the `audit_event` `cash_session.review`; stores the answer for the key. Commits |
| 6 | System | Answers `200` with the session (UC-POS-002's shape) and the new `ETag` |
| 7 | Web | "Cierre de la caja {CAJ} confirmado; se registró la partida {número}." or "Cierre de la caja {CAJ} rechazado: la caja quedó abierta para contarla de nuevo." and the page |

#### Error Flows

Every refusal changes nothing and takes no number.

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Without `cash.operate`: `403` with `params.permission` `cash.operate` |

**E2: Not found** (at Step 4) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The id does not exist, belongs to another tenant, is not a UUID, or the caller holds `cash.operate` without `cash.read` and the session is not their own. Answers `404` |

**E3: Not in review** (at Step 4) `POS_SESSION_NOT_IN_REVIEW` (BR-POS-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The session is `ABIERTA` or `CERRADA`, also when two reviews run at once and the other got there first. Answers `409` with `params.status` |
| 2 | Web | Reloads the session |

**E4: The cashier or who counted reviews it** (at Step 4) `POS_REVIEW_SAME_PERSON` (BR-POS-007, BR-POS-008)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The caller opened the session (`params.role` `CASHIER`) or counted it (`COUNTER`: a supervisor's close, BR-POS-008), the administrator included. Answers `422`. The database refuses it too (the session's guard: a review written by neither the cashier nor who counted; `cash_session_reviewer_ck` behind it) |
| 2 | Web | "Revisar cierre" disabled with "Usted abrió esta caja: debe revisarla otra persona." or "Usted contó esta caja: debe revisarla otra persona." |

**E5: Stale or missing version** (at Steps 3 and 4) `VERSION_CONFLICT`, [api] `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `If-Match` differs from the session's version while it is still `EN_REVISION`: `412` with `params.current`. No `If-Match`: `428` |

**E6: A system account is missing** (at Step 5) `SAL_SYSTEM_ACCOUNT_MISSING` (BR-COA-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Confirm only: the `CASH` role or the difference's role (`CASH_SHORTAGE_RECEIVABLE` or `CASH_DIFFERENCE` by the shortage's bearer, `CASH_OVERAGE` for an overage; slice 15b stage 4, BR-POS-013) names no account. Answers `422` with `params.role`; the session stays `EN_REVISION`. A rejection reads none |

**E7: The posting is refused** (at Step 5) `JRN_PERIOD_MISSING`, `JRN_PERIOD_CLOSED`, `JRN_ACCOUNT_INACTIVE`, `JRN_LINE_DIMENSION_REQUIRED`, `JRN_LINE_DIMENSION_INACTIVE` (BR-PER-004, BR-JRN-004, BR-JRN-011, BR-JRN-013)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The ledger's answer, unchanged: the period of the close date missing or closed (only if it was reopened and closed again by hand: the count held it, UC-PER-003 E7), an account inactive, or an account that requires a dimension the count did not name (`line` 1 the cash account, 2 the difference account). The session stays `EN_REVISION`; the reviewer may reject it so the drawer is counted again with the dimension Since slice 13b a document of a closed month is not refused for it: its entry posts today in the current month, the document keeping its date (UC-JRN-001 A-late, BR-JRN-018); `JRN_PERIOD_CLOSED` then names the current month, closed too. |

**E8: Invalid body, missing or reused key** (at Steps 2, 3 and 5) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS` (BR-POS-013)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `REQUIRED` on a missing `decision` or a missing, `null` or blank `reason`; `NOT_ALLOWED_VALUE` on a `decision` other than `CONFIRM` or `REJECT`; `TOO_LONG` on a reason over 500; `UNKNOWN_FIELD` on any other field: `400`. Since slice 15b stage 4 (BR-POS-013): `NOT_ALLOWED_VALUE` on a `bearer` other than `CASHIER` or `COMPANY` (with `allowed`) and on any `bearer` with `REJECT` (`allowed` empty); at step 5, under the lock, `REQUIRED` on `bearer` to confirm a shortage and `NOT_ALLOWED_VALUE` (`allowed` empty) on a `bearer` to confirm an overage. A missing key: `400` naming `Idempotency-Key`; as UC-POS-003 E5 otherwise; a replay answers the stored `200` |

**E9: Waited too long for a lock** (at Steps 4 and 5) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A void of a counted document, another review, the counter or a close of the period held past the lock timeout: nothing changes, `503` with `Retry-After: 1` |

**E10: The rejection cannot reopen the session** (at Step 5) `POS_TERMINAL_BUSY`, `POS_SESSION_ALREADY_OPEN` (BR-POS-001, BR-POS-010; D1, slice 15b)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Reject only: the session would reopen on its terminal at its branch. Another `ABIERTA` session holds the terminal: `409 POS_TERMINAL_BUSY` with `params.terminal` and `params.session`; or its cashier has another `ABIERTA` session at the branch: `409 POS_SESSION_ALREADY_OPEN` with `params.session`, `params.sessionId` and `params.status`. The session stays `EN_REVISION`; the reviewer waits for that shift to close (or confirms). A session opened before slice 15b has no terminal and meets only the second. A confirmation is never refused for either |
| 2 | Web | "La caja {código} está ocupada por la sesión {CAJ}: espere a que se cierre para rechazar." or "El cajero tiene abierta la caja {CAJ} en esta sucursal: espere a que se cierre para rechazar." |

#### Alternative Flows

**A1: A document voided while in review** (before Step 1) (BR-POS-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A counted sale or receipt voided by the finance manager while the session is `EN_REVISION` is a void after the count: the frozen figures keep it and its refund is paid outside the drawer (`voidedAfterClose` true). A confirmation keeps those figures; a rejection makes the figures live again, so the void drops out of the expected cash the next count sees |

**A2: The user cancels** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Chooses "Cancelar". Nothing is sent |

#### API Endpoint

`POST /api/v1/cash-sessions/{id}/review`: synchronous. `@RequiresPermission("cash.operate")`; the service requires `cash.read` for another person's session (E2). **`If-Match` required** (the session's version). **`Idempotency-Key` required** (a confirmation posts an entry, as a close may). Body: `decision` (`CONFIRM`, `REJECT`), `reason` (1 to 500), `bearer` (`CASHIER`, `COMPANY`: required to confirm a shortage, refused otherwise; slice 15b stage 4, BR-POS-013).

**Headers Required:** `Content-Type: application/json`, `If-Match`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "2"`

```json
{ "decision": "CONFIRM", "reason": "Recontado con el cajero: faltan Q150.00 de un billete entregado de más como cambio.", "bearer": "CASHIER" }
```

**Sample Response** `200`, `ETag: "3"`: the session `CERRADA` with `difference` -15000, `closeEntry` `{ "number": "EG-2026-000044", "status": "POSTED" }`, `reviewedBy` `{ "id": "…", "name": "Tesorería Demo" }`, `reviewedAt`, `reviewReason`, `shortageBearer` `CASHIER`: line 2 debits the `CASH_SHORTAGE_RECEIVABLE` account 15000.

**Error codes:** `POS_SESSION_NOT_IN_REVIEW` (409), `POS_REVIEW_SAME_PERSON` (422), `POS_TERMINAL_BUSY` (409), `POS_SESSION_ALREADY_OPEN` (409), `SAL_SYSTEM_ACCOUNT_MISSING` (422), `JRN_PERIOD_MISSING` (409), `JRN_PERIOD_CLOSED` (409), `JRN_ACCOUNT_INACTIVE` (422), `JRN_LINE_DIMENSION_REQUIRED` (422), `JRN_LINE_DIMENSION_INACTIVE` (422), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `SERVICE_UNAVAILABLE` (503), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-POS-007-01 | Review on screen | The seeded cashier's session closed above the limit by the spec (a count Q150.00 short) | The treasurer opens it; "Revisar cierre", a reason; confirm without a bearer; "Cajero"; confirm | "Elija quién asume el faltante." and nothing sent; then the notice with the entry's number; the page "Cerrada" with "Faltante de Q150.00", who reviewed it and "Faltante a cargo de" "Cajero"; the sessions list with "Faltante a cargo de" "Cajero" shows it (since slice 15b stage 4) | The cashier sees "Revisar cierre" disabled with the reason; in `finally` the sale is voided by the finance manager | e2e |
| TC-POS-007-02 | Confirm posts on the count's date | A session counted 15 000 short above the limit at version 2, the clock then moved one day | The treasurer confirms | `200`, `ETag: "3"` | `CERRADA`; the frozen figures unchanged; the entry `EG-<year>-…` `{ CASH_SESSION, id, MAIN }` dated the count's `closeDate`, not today: line 1 credit 15000 cash, line 2 debit the difference account (since slice 15b stage 4 the bearer's: `COMPANY`, `CASH_DIFFERENCE`), with the branch and the count's dimensions; `reviewedBy`, `reviewedAt`, `reviewReason`; one `cash_session.review` CRITICAL with `decision` `CONFIRM`, the reason and the entry's number; an overage confirmed with no bearer posts `IN`, line 2 on the `CASH_OVERAGE` account (slice 15b stage 4) | api |
| TC-POS-007-03 | Reject reopens it | A session counted above the limit | The accountant rejects it; then the cashier sells cash, closes it again within the limit | `200` `ABIERTA`; `201`; `200` `CERRADA` | After the rejection every close field `null`, `version` one higher, no entry; `cash_session.review` CRITICAL with `decision` `REJECT`, the discarded count and difference; the second close counts the new sale | api |
| TC-POS-007-04 | Who may review (E2, E4) | C1's session counted above the limit by C1; cashier C2 (`CAJERO`); the auditor (`cash.read` only); an administrator who opened and counted their own session | Review C1's as C1; as C2; as the auditor; the administrator's own; then the treasurer | `422 POS_REVIEW_SAME_PERSON` with `role` `CASHIER`; `404`; `403 AUTH_FORBIDDEN` with `cash.operate`; `422` with `CASHIER`; `200` | Nothing changed by the refusals | api |
| TC-POS-007-05 | Body, status, versions, key, tenant | A session in review at version 2; an open one; a closed one; a session of tenant A | No `decision`; `"decision": "MAYBE"`; no reason; 501 characters; an extra field; `If-Match: "1"`; no `If-Match`; no key; the same key and body twice; the open and the closed ones; A's as a treasurer of B | `400` (`REQUIRED`, `NOT_ALLOWED_VALUE`, `REQUIRED`, `TOO_LONG`, `UNKNOWN_FIELD`); `412` with `current` 2; `428`; `400` naming `Idempotency-Key`; the stored `200` replayed (one entry); `409 POS_SESSION_NOT_IN_REVIEW` with `status` `ABIERTA`, then `CERRADA`; `404` | No number taken by a refusal | api |
| TC-POS-007-06 | The confirmation's posting is refused (E6, E7) | A session in review; the `CASH_DIFFERENCE` role unnamed; then named on an account that requires a cost centre the count did not name; then a new count naming a cost centre deactivated before the review | Confirm; confirm; reject; count again and confirm | `422 SAL_SYSTEM_ACCOUNT_MISSING` with `role` `CASH_DIFFERENCE`; `422 JRN_LINE_DIMENSION_REQUIRED` with `line` 2; `200` `ABIERTA`; `422 JRN_LINE_DIMENSION_INACTIVE` (the ledger's code, not a field error) | The session stays `EN_REVISION` after each refusal, no number taken | api |
| TC-POS-007-07 | A void while in review (A1) | A session with two certified cash sales counted above the limit | The finance manager voids one; then the session is confirmed; another such session: a void, then a rejection | `200` each | Confirmed: the frozen `cashSales` keeps the voided sale and it shows `voidedAfterClose` true; rejected: `cashSales` live again without it | api |
| TC-POS-007-08 | The database keeps the review | A session in review and one closed within the limit | As the owner role: a close to `CERRADA` above the limit; to `EN_REVISION` within it; a confirmation by the cashier or by who counted; one that changes a frozen figure or the count; one without an entry or a reason; a rejection that keeps a close column; a direct close with a reviewer; `EN_REVISION` to `ABIERTA` of a closed session; a session of the cashier at the branch with no terminal while one is in review (slice 15b: no longer refused for the review, D1, but for the terminal) | The database refuses each | The guard and the checks name the failure | api |
| TC-POS-007-09 | At once | A session in review | Two reviews at once (a confirmation and a rejection); a review and a void of a counted sale at once | One `200` and one `409 POS_SESSION_NOT_IN_REVIEW` or `412`; both `200` in either order | One entry at most; no deadlock | api |
| TC-POS-007-10 | A rejection that cannot reopen (E10; slice 15b) | C1's session on `CAJA-01` at B1 in review; a spare `CAJA-02` | C2 opens on `CAJA-01`; reject; C2 closes; C1 opens on `CAJA-02`; reject; C1 closes; reject | `409 POS_TERMINAL_BUSY` with `terminal` and `session`; `409 POS_SESSION_ALREADY_OPEN` with `sessionId`; then `200` `ABIERTA` on `CAJA-01` | The session stays `EN_REVISION` after each refusal | api |
| TC-POS-007-11 | The shortage's bearer (E6, E8, BR-POS-013; slice 15b stage 4) | A session counted 15 000 short in review; `CASH_SHORTAGE_RECEIVABLE` unnamed; a second shortage in review; an overage in review | Confirm without `bearer`; with `"bearer": "SUPERVISOR"`; reject with `"bearer": "COMPANY"`; confirm `CASHIER`; name the role and confirm `CASHIER`; the second `COMPANY`; the overage with `COMPANY`, then without; list `shortageBearer` `CASHIER`, `COMPANY`, `SUPERVISOR` | `400` `REQUIRED` on `bearer`; `400` `NOT_ALLOWED_VALUE`; `400` `NOT_ALLOWED_VALUE`; `422 SAL_SYSTEM_ACCOUNT_MISSING` with `role` `CASH_SHORTAGE_RECEIVABLE`; `200` `shortageBearer` `CASHIER`; `200` `COMPANY`; `400` `NOT_ALLOWED_VALUE`, then `200` with none; the first session alone, the second alone, `400 QUERY_PARAM_INVALID` | The cashier's entry: line 1 credit 15000 cash, line 2 debit 15000 the `CASH_SHORTAGE_RECEIVABLE` account; the company's line 2 on `CASH_DIFFERENCE`; `cash_session.review` CRITICAL with `shortageBearer` | api |
| TC-POS-007-12 | The database keeps a confirmed shortage's bearer (BR-POS-013; slice 15b stage 4) | A session counted 15 000 short in review; an open one with a sale | As the owner role, confirmations written by hand with their entries: no bearer; `CASHIER` with line 2 on `CASH_DIFFERENCE`; `COMPANY` with line 2 on `CASH_SHORTAGE_RECEIVABLE`; `CASHIER` with that role unnamed; a count to `EN_REVISION` with a bearer; then `CASHIER` on its own account; the bearer changed after | Each refused at once or at commit (`cash_session_shortage_bearer_ck`, the agreement naming the role's account on line 2 or the roles needed, `BR-POS-001`); the control commits | | api |
| TC-POS-007-13 | "Revisar" pressed twice while the limit is read (GEN-10) | A session in review (a count Q150.00 short); by `page.route`, the settings read is slow | The treasurer double-clicks "Revisar cierre", then cancels with Escape | One dialog opens; cancelled, "Revisar cierre" has the focus again | One `GET /cash-settings`; in `finally` the close is confirmed and the sale voided | e2e |
