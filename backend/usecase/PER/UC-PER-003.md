### UC-PER-003: Close a period

**Goal:** The user stops a month from receiving entries.

**Description:** Sets one open period to closed. From then on no entry can be posted into it and no entry of it can be voided (BR-JRN-004, BR-JRN-008; slice 13b posts them in the current month instead). It can be reopened by a request another person approves (UC-PER-004, UC-PER-005). **13a** (BR-PER-008): the close asks every `ledger.api.PeriodCloseChecks` with `lock = true`; a blocking check that fails refuses it (E7), and a warning needs the person's confirmation (E8, `confirmWarnings`). A month reopened by an approval is closed the same way, which ends its reopening (`reopenUntil` cleared). **7b-1** (designed with UC-SAL, built with it): the close is refused while a document dated in the period waits for an outside party, a sale pending certification or with its cancellation pending (BR-PER-005, ADR-0018), asked of every implementation of `ledger.api.PeriodHolds` (E7; tested under UC-SAL-003, TC-SAL-003-18, whose test lives in `sales`, the holder).

| Field | Value |
|---|---|
| Primary Actor | Accounting user |
| Trigger | Clicks "Cerrar período" on the periods screen and confirms |

**Preconditions:** Permission `period.close`. The period is open.

**Postconditions (Success):** The period is `CLOSED` with `closedAt` and `closedBy`, its `version` is one higher, and a critical `audit_event` `period.close` exists.

**Rules:** BR-PER-002, BR-PER-005, BR-POS-007, BR-AUD-002, BR-APR-005, BR-PER-006, BR-PER-007, BR-PER-009, BR-PER-010, BR-PRL-037

**Revised with slice 20 (designed 2026-12-11, built with 20d):** `payroll` implements `ledger.api.PeriodCloseChecks` (`PayrollPeriodChecks`): BLOCKING while a pay period of the month is not `VALIDADO` or its `ORDINARIA` run, for each frequency with active labour files, is not `APROBADA`; WARNING for an approved run unpaid at the month's end (BR-PRL-037).

**Revised by T-PRL P1 (built 2026-12-14, backend; BR-PRL-037 as revised):** the check reads **closed**: BLOCKING while the `ORDINARIA` run is not `CERRADA` or `PAGADA` (an approved run has no entry yet); WARNING for a `CERRADA` run unpaid at the month's end.

**Revised by T-PRL-RUN RUN-1 (designed 2026-12-19; V338:Q5, BR-PRL-037 as revised):** there is no close of a run: the blocking check reads an `ORDINARIA` run neither `CERRADA` (a zero-net run, or one closed before RUN-1) nor with its first payment lot `PAGADO`; the warning reads a held case still open or a complementary lot (`-Cnn`) unpaid at the month's end.

**Revised by T-PRL P2 (built 2026-12-14, backend; BR-PRL-037 as revised, R-44):** for the frequency `MENSUAL_ANTICIPO` the run that blocks is the month's settlement (its `ORDINARIA` run on `MES`, which must be `CERRADA` or `PAGADA`), and an `ANTICIPO` run approved and not yet `PAGADA` at the month's end is a WARNING; a `Q1` period with no `QUINCENAL` file active is exempt from the `VALIDADO` check.

**Prototype:** `cerrarPeriodo` L2337-2342 (no confirmation, no checks, logs `PERIODO_CERRADO` as CRITICO), button in `ledgerPeriods` L2913. Deliberate differences: the web asks first (a destructive action, `destructive-actions.md`); the action needs the permission in the API and is guarded by the version; the approval plan of BR-APR-001 is not enforced yet (conflict #8).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Cerrar período" on an open month. The web asks "¿Cerrar el período 2026-10?" saying that no entry can be posted or voided in it until it is reopened, and the user confirms |
| 2 | Web | Sends `POST /api/v1/periods/{id}/close` with `If-Match: "<version>"` and `X-XSRF-TOKEN`; since 13a the dialog first shows the month's checks (UC-PER-006) and, when a warning fails, sends `{ "confirmWarnings": true }` once the user accepts it |
| 3 | System | Runs the checks of "Every authenticated request" |
| 4 | System | In one transaction, updates the row where the id and the version match and the status is `OPEN`, setting `CLOSED`, `closed_at`, `closed_by` and raising the version. The update waits for any posting in flight into this period to finish (the posting holds a shared lock on the row), so no entry can slip in after the close. 7b-1: holding the row, it then asks each `ledger.api.PeriodHolds` for the documents of the period still waiting (E7), so a sale issued or a void asked in the period meanwhile is counted. Since 13a: each `ledger.api.PeriodCloseChecks` with `lock = true` (E7, E8); a `FUTURE` period is refused first (E9); `reopen_until` and `reopen_request_id` are cleared |
| 5 | System | Inserts the `audit_event` `period.close` (entity: the period; `before` holds the status, `after` the status, the year and the month (since 13a also `forced` false and `warnings`, the codes of the warnings confirmed), which name the period in the audit log (UC-AUD-001); `severity` is `CRITICAL`) |
| 6 | System | Answers `200` with the period and the new `ETag` |
| 7 | Web | Updates the row to "Cerrado" and shows the saved notice |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `period.close`, whether or not the id exists |

**E2: Period not found** (at Step 4) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The id does not exist, belongs to another tenant or is not a UUID. Answers `404`, the same in the three cases |

**E3: Already closed** (at Step 4) `PER_ALREADY_CLOSED` (BR-PER-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The version matches but the status is `CLOSED` (the same request repeated). Answers `409`; nothing changes and no event is written |
| 2 | Web | Reloads the list |

**E4: Stale version** (at Step 4) `VERSION_CONFLICT`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `412` with `params.current` |
| 2 | Web | Reloads the list and says someone else changed the period |

**E5: Missing `If-Match`** (at Step 3) [api] `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `428` |

**E6: Missing or wrong XSRF header** (at Step 3) [api] `CSRF_TOKEN_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` |

**E7: Documents of the period wait for an outside party** (at Step 4) `PER_DOCUMENTS_PENDING` (BR-PER-005), 7b-1

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A holder answers documents of the period still waiting: `sales`, its sales dated in the month that are `PENDIENTE` (of certification) or `ANULACION_PENDIENTE` (`holder` `SALE`), and, since the fix round of 7d (2026-11-26, BR-POS-007), its cash sessions whose close waits for review with a close date in the month (`holder` `CASH_SESSION`: the review's entry posts on that date); and, since slice 12c stage 3, list approved by the user 2026-12-07 (BR-PER-005 widened by D4), `purchasing`, its supplier invoices dated in the month that wait for the authorisation of their differences (`PENDIENTE_AUTORIZACION` or `DIFERENCIA_RECHAZADA`, `holder` `SUPPLIER_INVOICE`: the authorisation posts on the invoice date; `purchasing.pay.WaitingInvoices`). The bridge until slice 13 takes the same read as its check 5. Answers `409` with `params.holder` and `params.count`; the transaction rolls back, nothing changes and no event is written |
| 1b | System | Since slice 13a every blocking check of BR-PER-008 answers this code ("The close checks"): the first failing one in the order of UC-PER-006, with `params.check` (its code), `params.holder` and `params.count` (ADR-0023, [design]: the code released with 7b-1 is kept) |
| 2 | Web | Says how many sales of the period wait for the FEL certifier and links to the sales list filtered by `felStatus` and the month (for `sale.read`); for `CASH_SESSION`, how many cash closes wait for review, with a link to "Sesiones de caja" filtered to "Pendiente de revisión" (for `cash.read`) |

**E8: A warning not confirmed** (at Step 4) `PER_CLOSE_WARNINGS` (BR-PER-008), slice 13a

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No blocking check fails but a warning does, and the body has no `"confirmWarnings": true`. Answers `409` with `params.check`, `params.holder`, `params.count` (the first failing warning) and `params.warnings` (how many fail); the transaction rolls back |
| 2 | Web | Shows the warnings and asks the user to confirm the close anyway |

**E9: A month the calendar has not reached** (at Step 4) `PER_PERIOD_FUTURE` (BR-PER-006), slice 13a

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The period is `FUTURE`. Answers `409`; nothing changes |

**E10: Invalid body** (at Step 3) [api] `VALIDATION_FAILED`, slice 13a

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The body is optional; `confirmWarnings` must be a boolean (`INVALID_FORMAT`); any other field gives `UNKNOWN_FIELD`. Answers `400` |

#### Alternative Flows

**A1: A posting is in flight** (at Step 4) [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An entry is being posted into the period at that moment. The close waits for it; the entry is posted and the period is then closed. An entry whose posting starts after the close is refused with `JRN_PERIOD_CLOSED` (UC-JRN-001, E5) |

**A2: The user cancels** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Chooses "Cancelar" in the question. Nothing is sent |

**A3: The system closes a month by force** (slice 13b; BR-PER-007, BR-PER-009, BR-PER-006) [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The nightly pass ("The nightly pass" below), for each company, after opening the started months, reads its `OPEN` months that may be due, oldest first: a month whose `reopen_until` has passed (wherever it is: the reopening's limit wins), else a December two or more back once today is after the company's December date of the next year (`period_setting`, default 31 March, a-60; 29 February read as the 28th in a common year), else any month two or more back. The previous and the current month are never closed by it unless reopened and past their limit |
| 2 | System | Each month in its own transaction: locks the row `FOR NO KEY UPDATE` as Step 4 does (a posting in flight commits first; a person's close of the same month waits, and the second to come finds it `CLOSED`), reads its state and due-ness again under the lock, and asks every `ledger.api.PeriodCloseChecks` with `lock = true`. It waits for no check: the month is `CLOSED` with `closed_by` null, `forced` true, `closed_with_pending` true when a blocking check fails, and `pending_snapshot` the failing checks as they counted (each `code`, `severity`, `holder`, `count`, `readCode`; `[]` when none failed); `reopen_until` and `reopen_request_id` are cleared and the version rises. The times are the application's clock |
| 3 | System | Inserts the `audit_event` `period.close` as the system actor, `CRITICAL`, with `after` the status, the year, the month, `forced` true, `reason` (`TWO_BACK`, `REOPEN_EXPIRED` or `DECEMBER_LIMIT`), `closedWithPending` and `pending` (the snapshot) |
| 4 | System | A month that fails (a deadlock with a document's lock, a database error) is logged and its transaction rolls back; the other months and the opening stay done, and the next pass tries it again. What the month left waiting is finished later in the current month: a sale's certification or cancellation (BR-JRN-019; a cancellation already asked, ADR-0023 amendment 2, accepted 2026-12-08), a cash close's review and a supplier invoice's authorisation (BR-JRN-018) |

**A4: The warnings to close the previous month** (slice 13b; BR-PER-010) [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | At 08:00 America/Guatemala, for each company: on the 20th (`DAY_20`) and on the month's last day (`LAST_DAY`), while the previous month is `OPEN` (UC-REP-004's `PERIOD_CLOSE_DUE` condition) |
| 2 | System | Inserts the row of `period_close_warning` for the month and the kind with `ON CONFLICT DO NOTHING`; only when it inserted, queues one email (ADR-0014, templates `ledger/period-close-due` and `ledger/period-close-last-day`) to every active user who accepted their invitation and whose profile grants `period.close` (`auth.api.UserGrants.holders`), naming the company (`tenant.name`), the month and the day the system will close it (A3: the 1st two months on, December after its date, or a reopened month's limit) |
| 3 | System | Any other day nothing is sent, and a day missed (the application down from 08:00 to the day's end) is not sent later; started on the day at 08:00 or later, the start-up run sends it |

#### API Endpoint

`POST /api/v1/periods/{id}/close`: synchronous; since 13a an optional body `{ "confirmWarnings": true }`. **`If-Match` required.** `Idempotency-Key` not used (the version makes a repeat harmless: the second attempt gets `412` or `409`).

**Headers Required:** `If-Match`, `X-XSRF-TOKEN`.

**Sample Response** `200`, `ETag: "3"`: the period as in UC-PER-001, with `"status": "CLOSED"`, `"closedAt"` and `"closedBy"` set and `"version": 3`.

**Error codes:** `PER_ALREADY_CLOSED` (409), `PER_DOCUMENTS_PENDING` (409, 7b-1; every blocking check since 13a), `PER_CLOSE_WARNINGS` (409, 13a), `PER_PERIOD_FUTURE` (409, 13a), `VALIDATION_FAILED` (400, 13a), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

E7 (7b-1) is tested under UC-SAL-003 (TC-SAL-003-18) and UC-SAL-004 (TC-SAL-004-05); its `CASH_SESSION` holder (fix round of 7d) under UC-POS-005 (TC-POS-005-14); its `SUPPLIER_INVOICE` holder (slice 12c stage 3) under UC-PAY-003 (TC-PAY-003-42) and UC-PAY-015 (TC-PAY-015-04).

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PER-003-01 | Close from the screen | User with `period.close`, an open month | Click "Cerrar período", confirm | The row shows "Cerrado" | Cancelling the question changes nothing | e2e |
| TC-PER-003-02 | Close | Open period at version 1 | `POST` with `If-Match: "1"` | `200`, `ETag: "2"` | `status` `CLOSED`, `closedBy` is the caller, `closedAt` set | api |
| TC-PER-003-03 | Audit event | Open period | `POST` | `200` | One `audit_event` `period.close` with the actor, the period id, `severity` `CRITICAL` | api |
| TC-PER-003-04 | Already closed | Closed period | `POST` with the current version | `409 PER_ALREADY_CLOSED` | No second event; `version` unchanged | api |
| TC-PER-003-05 | Stale version | Period at version 2 | `If-Match: "1"` | `412 VERSION_CONFLICT` | `params.current` is 2; status unchanged | api |
| TC-PER-003-06 | Missing `If-Match` | Open period | No header | `428 VERSION_REQUIRED` | Status unchanged | api |
| TC-PER-003-07 | A posting in flight | Open period; an entry posting held inside its transaction | `POST` close while the posting runs, then let it finish | The entry is posted, then the period is closed | The close returned only after the posting committed; a posting started after is `409 JRN_PERIOD_CLOSED` | api |
| TC-PER-003-08 | Closing and posting at the same instant | Open period | A close and 20 postings sent together | Every posting that got a number is in the books, every other is `409 JRN_PERIOD_CLOSED`, the period is closed | Every entry that got a number was committed before `closedAt` | api |
| TC-PER-003-09 | Unknown id | none | Random UUID; `abc` | `404 RESOURCE_NOT_FOUND` for both | Same body | api |
| TC-PER-003-10 | No permission | User without `period.close` | `POST` | `403 AUTH_FORBIDDEN` | `params.permission` is `period.close`; status unchanged | api |
| TC-PER-003-11 | Missing XSRF header | User with `period.close` | No header | `403 CSRF_TOKEN_INVALID` | Status unchanged | api |
| TC-PER-003-13 | A blocking check refuses (slice 13a) | A balance check run with 2 differences; an open month | `POST` close | `409 PER_DOCUMENTS_PENDING` | `params.check` `JRN_BALANCE_DIFFERENCES`, `params.holder` `BALANCE_CHECK`, `params.count` 2; status and version unchanged; no event | api |
| TC-PER-003-14 | A warning needs confirmation (slice 13a) | A test implementation answering one failing warning | `POST` close; then with `{ "confirmWarnings": true }` | `409 PER_CLOSE_WARNINGS`; then `200` | `params.check`, `params.warnings` 1; the event's `after.warnings` names the check | api |
| TC-PER-003-15 | A future month; a body (slice 13a) | A `FUTURE` period; an open one | `POST` close; `{ "confirmWarnings": "yes" }`; `{ "x": 1 }` | `409 PER_PERIOD_FUTURE`; `400 VALIDATION_FAILED` twice | `INVALID_FORMAT`, `UNKNOWN_FIELD` | api |
| TC-PER-003-16 | The checks run under the row's lock (slice 13a) | A test implementation that records how it was called | `POST` close | `200` | It was called with `lock = true` and the period's year and month | api |
| TC-PER-003-17 | The close dialog shows the checks (slice 13a) | An open month with a failing check | Click "Cerrar período" | The dialog lists the failing check and the close is refused with its message | | e2e |
| TC-PER-003-12 | Tenant isolation | Period of tenant A | `POST` as a user of B with `period.close` | `404 RESOURCE_NOT_FOUND` | A's period unchanged | api |
| TC-PER-003-18 | The months two back close by force, once (A3, slice 13b) | 2026 open; the pass of 01/12/2026 for the company | `PeriodJob.runFor` twice, and the next night | January to October `CLOSED`, November and December `OPEN`; then nothing | `forced` true, `closed_with_pending` false, `pending_snapshot` `[]`, `closed_by` null; ten `period.close` events of the system, `CRITICAL`, reason `TWO_BACK` | api |
| TC-PER-003-19 | A failing check closes it with what was pending (A3) | A weekly balance check with 3 differences | The pass of 01/12 | October `CLOSED` | `closed_with_pending` true; the snapshot holds `JRN_BALANCE_DIFFERENCES`, `BLOCKING`, count 3, `report.read`; the event names it; the list (UC-PER-001) shows `forced` and `closedWithPending` | api |
| TC-PER-003-20 | A reopened month stays open until its limit (A3, BR-PER-009) | March closed by the pass, reopened on 08/12 at 10:00 | Passes on 09/12, at 15/12 00:00 less a second, at 15/12 00:00 | Open, open, then `CLOSED` | `forced` true, `reopen_until` null; reason `REOPEN_EXPIRED` | api |
| TC-PER-003-21 | December waits for its date (A3, a-60) | 2026 and 2027 open; another company whose date is 29 February | Passes on 01/03/2027, 31/03/2027, 01/04/2027; the other's on 28/02 and 01/03/2027 | January 2027 closes on 01/03, December 2026 on 01/04; the other's December on 01/03 | Reason `DECEMBER_LIMIT` | api |
| TC-PER-003-22 | A person's close, a posting and the pass at once (A3, A1) | 01/12; October open | The close (`If-Match: "1"`), a posting dated 15/10 and the pass, together, four times | The close `200`, `409` or `412`; the posting `201` or `409`; never a `500` | October `CLOSED` with one `period.close` event; `forced` exactly when the person's close did not win | api |
| TC-PER-003-23 | The database keeps the reopening's limit and the forced marks (A3) | Months closed by the pass; March reopened | As the application role: write a closed month; set `forced` on an open one; a person's close with a snapshot; a forced close naming a person or without a snapshot; insert a closed or a reopened period; move `reopen_until` | Each refused | The guards' messages | api |
| TC-PER-003-24 | The pass at start-up catches a missed night up (A3) | No pass on 01/12; the application ready on 03/12 | The ready event's listener, enabled, over the company | January to October `CLOSED` | The listener is wired to `ApplicationReadyEvent`; it runs under the pass's advisory lock | api |
| TC-PER-003-25 | The warnings on the 20th and the last day, once each (A4) | November open; two holders of `period.close`, a reader | The job on 19, 20 (twice), 21 and 31/12; a company whose November is closed; one whose November was reopened on 18/12 | Emails on 20/12 and 31/12 only, to the two holders, once each; none for the closed one | The subject names the company and "noviembre de 2026", the text the day 01/01/2027 (the reopened one's 25/12/2026, its limit); two rows of `period_close_warning` with 2 recipients | api |
| TC-PER-003-26 | What a forced close left waiting finishes in the current month (A3) | On 20/10: a sale whose cancellation the certifier has not confirmed, a sale waiting for its certification, a cash close in review | The pass of 01/12; the certifier cancels one and rejects the other; the review confirmed | October `CLOSED` with `SAL_SALES_FEL_WAITING` and `POS_CLOSES_IN_REVIEW` pending | Both sales' entries keep 20/10 and are reversed on 01/12; the close's entry posts on 01/12 with its document date 20/10 | api |
| TC-PER-003-27 | The close check reads the first lot (RUN-1, BR-PRL-037) | A month whose `ORDINARIA` run is `APROBADA` with its first lot `POR_PAGAR`; then the lot paid with a complementary lot `-C01` unpaid and a case open | Close the month | `409` blocked with `PRL_PERIODS_UNPAID`; then closed with the warning `PRL_RUNS_UNPAID` | The first lot `PAGADO` clears the blocking check; the open case or unpaid `-Cnn` is a warning; a zero-net `CERRADA` run clears it at its approval | api |
