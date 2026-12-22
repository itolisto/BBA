# UseCase-PER

## Module Overview

The accounting periods of a tenant: the twelve calendar months of a fiscal year, each future, open or closed (BR-PER-001, BR-TAX-014, BR-PER-006 since slice 13a). A period gates the journal: an entry can only be posted into an open period (BR-JRN-004). Backend module `ledger`, package `ledger.per`; web area `ledger`.

Slice 13a (list approved by the user 2026-12-07; ADR-0023, accepted 2026-12-08): the states `FUTURE`, `OPEN`, `CLOSED` with at most two open months (R1), the automatic opening, the close checks (BR-PER-008), the reopening as a request another person approves (UC-PER-004 revised, UC-PER-005) and the checks of a period (UC-PER-006); the forced close and the warning emails are slice 13b's stage 3 (2026-12-08): the system's close is UC-PER-003 A3 and the emails UC-PER-003 A4, with "The nightly pass" below. The ids UC-PER-007 and UC-PER-008, named for them in the 13 list and ADR-0023, were never written and are not reused: a use case has an endpoint (root `CLAUDE.md`, "Contract rules"), and the system's close is a close of a period by another actor, on the same row and with the same event. Written so far (first ledger slice, designed 2026-11-17): UC-PER-001..004; the number of entries of each period was added to UC-PER-001 on 2026-11-20 (roadmap increment 0, approved by the user). The decisions below are defaults taken when the user answered "continue" to the plan, and are listed in "Open points" to confirm.

Not written yet, with where each belongs:

- The PERIOD approval plan (capture, review, approval before a close): not designed. Until then a close is one action (BR-PER-002, conflict #8). The reopening has its own one-step plan since slice 13a (`PERIOD_REOPEN`, BR-APR-001 revised by the user's Decision 1 on the 13 list).
- Checks before a close: since slice 13a, BR-PER-008 ("The close checks" below).
- A year-end closing entry: not in the prototype (no separate fiscal-year close) and not needed by the reports, which open each year by computation (BR-FIN-007). If the accountant wants one in the books, it is a new use case in UseCase-FIN.

## Open points

- **Periods in advance.** The prototype creates a month the first time something is posted into it. Here a year is opened by an action and posting into a month with no period is refused (BR-PER-004, BR-JRN-004). Since slice 13a the months after the current one are `FUTURE` and open on their own (BR-PER-006); a year never opened still answers `JRN_PERIOD_MISSING` (ADR-0023, [design]). The tenants of the demo seeds get 2026 opened by the seeds. Default taken; to confirm.
- **Close in one action.** Decided 2026-11-18 (conflict #8): one action now; when UC-APR exists a tenant can require the PERIOD approval plan.
- **Severity of the audit events.** Decided 2026-11-18: `audit_event` has a `severity` column (ADR-0010 as amended); closing and reopening write `CRITICAL` (BR-AUD-002).
- **Permissions.** `period.read`, `period.open` and `period.reopen` are new; the prototype's single `cerrar` closed and reopened. Assignment confirmed 2026-11-18 (`PERMISSIONS.md`).
- **Year range.** 2000 to the year after the current one is a proposal (BR-PER-004).
- **A request outlived by its close.** Closed by slice 13b (stage 3): the forced close writes only `OPEN` months, keeping what was pending with the close itself, and since `V20261209000900__per_forced_close` the database refuses any write of a `CLOSED` month that stays `CLOSED` (for every role but the owner), so a pending request is never outlived by a change of the version it was asked at.

## Entities

| Table | Scope | Holds |
|---|---|---|
| `accounting_period` | tenant, RLS | `year`, `month` (1 to 12), `starts_on` and `ends_on` (the first and last day, computed by the database from year and month), `status` (`FUTURE` / `OPEN` / `CLOSED`, since 13a), `closed_at` and `closed_by` (null unless closed; `closed_by` null with `forced` for the system's close), since 13a `closed_with_pending`, `forced` (false unless closed), `reopen_until` and `reopen_request_id` (set only while open by an approved reopening), `pending_snapshot` (jsonb, 13b's forced close), standard columns |
| `period_reopen_request` (slice 13a) | tenant, RLS | `period_id`, `status` (`PENDIENTE`, `APROBADA`, `RECHAZADA`), `reason` (1 to 500 characters), `requested_by`, `requested_at`, `round_id` (its `PERIOD_REOPEN` round), `period_version` (the period's version when asked: its approval reopens only the close it was asked about, which the period's guard checks, `accounting_period_guard`), `decided_by`, `decided_at`, `reject_reason`, `reopen_until` (an approval's), standard columns. One `PENDIENTE` request per period (`period_reopen_request_pending_uq`, which also serves the period's lookup); a request is never deleted |
| `period_setting` (slice 13a) | tenant, RLS | `december_until_month`, `december_until_day` (default 3 and 31: the next year's date until which December stays open, provisional a-60), standard columns; no row means the default; read by 13b's forced close, no endpoint yet |
| `period_close_warning` (slice 13b) | tenant, RLS | `period_id`, `kind` (`DAY_20`, `LAST_DAY`), `sent_on`, `recipients` (how many holders of `period.close` were written to), `created_at`; one row per period and kind (its key), inserted once by the warnings' job in the transaction that queues their emails (UC-PER-003 A4); never updated or deleted |

Index: unique `(tenant_id, year, month)`. It serves the list (one year, by month) and the lookup of the period of an entry date. EXPLAIN evidence goes at the end of the migration (`db/CLAUDE.md`, "Indexes"). A period row is never deleted. The number of entries of each period (UC-PER-001) is read through the journal's `journal_entry_period_idx` `(tenant_id, period_id)`, which already exists for the foreign key; its plan and time are asserted by `JournalIndexPlanTest`.

## Actors

| Actor | Description |
|---|---|
| Accounting user | A user whose profile grants the permission of the use case |


## Prototype parity

From the inventories of the prototype's winning definitions made for the coverage review of 2026-11-20 (`docs/reviews/2026-11-20-prototype-coverage.md`); the lines behind its findings were re-read in the file, the others come from the inventories (confirm a line before citing it in a rule). Status: `same`, `deliberate: <reason>` or `deferred: <what it waits for>` (format: `README.md`, "Prototype parity").

Screen "Períodos Contables": `ledgerPeriods` L2913 (`VISTAS.periodos` L2927), close `cerrarPeriodo` L2337, reopen `abrirPeriodo` L2343, new year `ledgerAddYear` L2914.

| Prototype (element and line) | Here | Status |
|---|---|---|
| One card per "Ejercicio YYYY", every year at once (L2913) | UC-PER-001 | deliberate: one year at a time, with the year before and after |
| Columns Período, Desde, Hasta, Estado | UC-PER-001 | same |
| Column "Partidas": the entries whose period is this one, any state, voided entries and reversals included (`S.partidas.filter(x => x.periodo === p.nombre)`, L2913) | UC-PER-001 (`entryCount`) | same |
| "Crear ejercicio": a prompt that defaults to next year, no check (L2914) | UC-PER-002 | deliberate: the year is range-checked, an existing year is refused, permission `period.open`, audit `fiscal_year.open` |
| A month is created the first time something is posted into it (`ledgerEnsurePeriod` L2838-2842) | UC-JRN-001 E4 | deliberate: a date with no period is refused (BR-PER-004; question c-06 to confirm) |
| "Cerrar" with no confirmation and no checks; `PERIODO_CERRADO`, CRITICO (L2337-2342) | UC-PER-003 | same severity (`period.close`, `CRITICAL`); deliberate: a confirmation, permission `period.close`, `If-Match`; from 7b-1 refused while a sale of the period waits for the certifier (E7, BR-PER-005) |
| Checks before a close: none | UC-PER-003 E7, E8, UC-PER-006 | deliberate since slice 13a: BR-PER-008 (c-22 c, c-72 b) |
| Months open freely; a month is created when first posted | UC-PER-001, UC-PER-002, UC-JRN-001 E22 | deliberate since slice 13a: `FUTURE` months, at most two open (R1, BR-PER-006) |
| "Reabrir": modal with a required motive ("Indique el motivo."); `PERIODO_REABIERTO`, CRITICO, with the motive (L2343-2358) | UC-PER-004, UC-PER-005, UC-PER-009 | deliberate since slice 13a: a request with a reason approved by another holder of `period.reopen`, open at most 7 days (c-21 b, c-74 b) |
| Any closed period can be reopened, not only the last one | UC-PER-004 | same |
| A closed period refuses an entry and a reversal (L2849) | UC-JRN-001 E5, UC-JRN-004 E3 | same |
| A year-end closing entry: none (no code produces a `CI` entry) | none | same: the reports open each year by computation (BR-FIN-007) |
| One permission `cerrar` for both buttons (L2913) | `period.read`, `period.open`, `period.close`, `period.reopen` | deliberate: confirmed 2026-11-18 |

---

## Use Cases by Actor

### Accounting user Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-PER-001 | List the periods of a fiscal year | `GET /api/v1/periods` | `period.read` | BR-PER-001, BR-PER-006, BR-PER-008, BR-APR-005 |
| UC-PER-002 | Open a fiscal year | `POST /api/v1/fiscal-years` | `period.open` | BR-PER-001, BR-PER-004, BR-PER-006, BR-TAX-014, BR-APR-005 |
| UC-PER-003 | Close a period | `POST /api/v1/periods/{id}/close` | `period.close` | BR-PER-002, BR-PER-005, BR-PER-008, BR-AUD-002, BR-APR-005 |
| UC-PER-004 | Request the reopening of a period | `POST /api/v1/periods/{id}/reopen-requests` | `period.reopen` | BR-PER-003, BR-PER-009, BR-APR-001, BR-AUD-002, BR-APR-005 |
| UC-PER-005 | Approve a reopening | `POST /api/v1/period-reopen-requests/{id}/approve` | `period.reopen` | BR-PER-009, BR-PER-003, BR-APR-001, BR-APR-002, BR-AUD-002, BR-APR-005 |
| UC-PER-006 | The close checks of a period | `GET /api/v1/periods/{id}/checks` | `period.read` | BR-PER-008, BR-PER-005, BR-REP-008, BR-APR-005 |
| UC-PER-009 | Reject a reopening | `POST /api/v1/period-reopen-requests/{id}/reject` | `period.reopen` | BR-PER-009, BR-APR-001, BR-APR-002, BR-AUD-002, BR-APR-005 |
| UC-PER-010 | Request a fiscal year's closing entry | `POST /api/v1/year-closes` | `year_close.post` | BR-JRN-020, BR-JRN-022, BR-PER-012, BR-PER-013, BR-FIN-015, BR-APR-001, BR-APR-002, BR-APR-005 |
| UC-PER-011 | Approve a year's closing | `POST /api/v1/year-closes/{id}/approve` | `year_close.post` | BR-JRN-020, BR-JRN-021, BR-JRN-022, BR-FIN-015, BR-APR-001, BR-APR-002, BR-APR-005 |
| UC-PER-012 | Reject a year's closing | `POST /api/v1/year-closes/{id}/reject` | `year_close.post` | BR-JRN-020, BR-APR-001, BR-APR-002, BR-APR-005 |

---

## Use Cases

Every endpoint runs the checks of `UseCase-AUTH.md`, "Every authenticated request". Their failures (`AUTH_UNAUTHENTICATED`, `CSRF_TOKEN_INVALID`, `AUTH_FORBIDDEN`) are listed once per use case below and not described again.

- [UC-PER-001: List the periods of a fiscal year](PER/UC-PER-001.md)

- [UC-PER-002: Open a fiscal year](PER/UC-PER-002.md)

- [UC-PER-003: Close a period](PER/UC-PER-003.md)

- [UC-PER-004: Request the reopening of a period](PER/UC-PER-004.md)

- [UC-PER-005: Approve a reopening](PER/UC-PER-005.md)

- [UC-PER-006: The close checks of a period](PER/UC-PER-006.md)

- [UC-PER-009: Reject a reopening](PER/UC-PER-009.md)

- [UC-PER-010: Request a fiscal year's closing entry](PER/UC-PER-010.md)

- [UC-PER-011: Approve a year's closing](PER/UC-PER-011.md)

- [UC-PER-012: Reject a year's closing](PER/UC-PER-012.md)

## The close checks (BR-PER-008, slice 13a)

`ledger.api.PeriodCloseChecks` replaces `ledger.api.PeriodHolds` (the 13 list's design; the other tracks code against this shape): `checks(period: PeriodRef, lock: Boolean): List<CloseCheck>`, a `CloseCheck` with `code`, `severity` (`BLOCKING`, `WARNING`), `count`, `holder` and `readCode`. Each implementation answers every one of its checks, `count` 0 when it passes. The close calls it with `lock = true` after it holds the period's row; UC-PER-006, UC-PER-001's summary and the control centre with `lock = false`. A module locks or reads what it needs, as the holds did: the documents that post in the period hold its row shared, so the close's lock orders them; a reconciliation's close, a cash session's opening and the weekly balance check take no period lock and are read as committed (Claude's choice, recorded). The depreciation check (6) is ordered with a generation or a void of the month and with an asset whose first month is the month (each holds the month's row shared); an asset whose first month is an earlier open month holds that month's row, so it may start waiting for this month while the close runs, uncounted, and its quota for the month is then lost as for any closed month (the 19 list's decision 7; Claude's choice at 13a's merge, recorded).

| Check | Code | Severity | Holder | Owner (class) | Counts | Read code |
|---|---|---|---|---|---|---|
| 1 | `SAL_SALES_FEL_WAITING` | BLOCKING | `SALE` | `sales` (`SalePeriodChecks`) | the sales dated in the month `PENDIENTE` or `ANULACION_PENDIENTE` (BR-PER-005) | `sale.read` |
| 1 | `POS_CLOSES_IN_REVIEW` | BLOCKING | `CASH_SESSION` | `sales` (`CashSessionPeriodChecks`) | the cash sessions `EN_REVISION` closed in the month (BR-POS-007) | `cash.read` |
| 2 | `TRE_RECONCILIATIONS_OPEN` | BLOCKING | `BANK_ACCOUNT` | `treasury` (`ReconciliationPeriodChecks`) | the bank accounts with book items of the month on their ledger account (`account_book_lines`) or a statement of the month not `DESCARTADO`, and no `CERRADO` statement of the month (Decision 5); a month the bank shows nothing in passes with an empty statement closed at the previous balance (UC-TRE-009 A5, slice 13b) | `bank.read` |
| 3 | `POS_SESSIONS_OPEN` | BLOCKING | `CASH_SESSION` | `sales` (`CashSessionPeriodChecks`) | the cash sessions opened in the month still `ABIERTA` | `cash.read` |
| 4 | `JRN_BALANCE_DIFFERENCES` | BLOCKING | `BALANCE_CHECK` | `ledger` (`BalanceCheckPeriodChecks`) | the differences of the last completed run (`OK` or `DIFFERENCES`) of the weekly check; 0 when none ever completed. A `FAILED` run leaves the last completed one in force. A difference blocks every month until a later run finds none (Claude's choice, recorded) | `report.read` |
| 5 | `PER_YEAR_CLOSE_MISSING` | BLOCKING | `YEAR_CLOSE` | `ledger` (`YearCloseCheck`) | for December only: 1 while some result account of the year has a balance and no closing entry stands, from 31 December of the year (BR-PER-012, slice 22); 0 otherwise and for every other month | `period.read` |
| 5 | `PUR_INVOICES_WAITING` | BLOCKING | `SUPPLIER_INVOICE` | `purchasing` (`WaitingInvoices`) | the supplier invoices dated in the month `PENDIENTE_AUTORIZACION` or `DIFERENCIA_RECHAZADA` (BR-PAY-021) | `supplier_invoice.read` |
| 6 | `AST_DEPRECIATION_MISSING` | BLOCKING | `ASSET` | `assets` (`DepreciationPeriodChecks`, slice 19a stage 5, built at 13a's merge) | the `ACTIVO` assets waiting for the month's depreciation (BR-AST-010: first month at or before it, no live depreciation of it, a quota above 0; `DepreciationQueue`, UC-AST-008's count) | `fixed_asset.read` |
| warning | `POS_DEPOSITS_IN_TRANSIT` | WARNING | `CASH_DEPOSIT` | `sales` (`CashSessionPeriodChecks`, slice 14e) | the cash deposits still `EN_TRANSITO` dated on or before the month's last day (BR-POS-015), with `oldestDays`, the oldest's age in days at that day (`CloseCheck.oldestDays`, null for a reader without the read code; `cash_deposit_status_date_idx`) | `cash.read` |
| 7 | `PRL_PERIODS_UNPAID` | BLOCKING | `PAYROLL` | `payroll` (`PayrollPeriodChecks`, slice 20d) | the pay periods of the month with labour files to pay that are not `VALIDADO` or have no `CERRADA` or `PAGADA` `ORDINARIA` run of their frequency (BR-PRL-037, `CERRADA` or `PAGADA` since T-PRL P1, built 2026-12-14, TC-PER-006-03; a month with no pay period holds nothing, decided under the standing decision of 2026-12-11) | `payroll.read` |
| warning | `PRL_RUNS_UNPAID` | WARNING | `PAYROLL` | `payroll` (`PayrollPeriodChecks`, slice 20d) | the runs `APROBADA` and not paid whose period ends in the month (BR-PRL-037; read as `CERRADA` and not paid since T-PRL P1, built 2026-12-14, TC-PER-006-03) | `payroll.read` |
| 8 | `ASO_MOVEMENTS_UNPOSTED` | BLOCKING | `ASSOCIATION_MOVEMENT` | `association` (`AssociationPeriodChecks`, T-ASOC S6, 2026-12-20) | the live movements of the association dated in the month and not posted: a savings record (its date), a manual payment (its paid date) and an applied lot (its payroll entry date), each once; **a lot's own `LOTE` payments never singly**, and a movement with nothing to post (a lot of zero, a record whose parts are all zero) not at all (BR-ASO-029). **Only a company that is an association answers it**: with no association settings the list holds no such line (an ASTRA close lists none), the one check that is not always listed | `association_entry.read` |

The close's refusal keeps the code `PER_DOCUMENTS_PENDING` (released with 7b-1) for every blocking check, with `params.holder`, `params.count` and, since 13a, `params.check`: the first failing check in the order of UC-PER-006 (ADR-0023, [design]). A warning not confirmed answers `PER_CLOSE_WARNINGS`.

### Plugging a check in (the hand-off of slice 13a, stage 4)

For the tracks that add a check after 13a (19's depreciation, check 6; 14e's deposits in transit, a warning):

1. **Implement** `ledger.api.PeriodCloseChecks` as a Spring `@Component` in the owning module (for `assets`, say `DepreciationPeriodChecks`), beside `sales`'s `SalePeriodChecks` and `CashSessionPeriodChecks`, `treasury`'s `ReconciliationPeriodChecks`, `purchasing`'s `WaitingInvoices` and the ledger's `BalanceCheckPeriodChecks`. `PeriodChecks` collects every bean; nothing in the ledger is edited.
2. **Answer every one of its checks** each time, `count` 0 when it passes: a period's checks always list the same lines. The `code` is stable and prefixed by the owner's use-case prefix (`AST_DEPRECIATION_MISSING`); the `holder` is the module's holder code (`ASSET`), which `PER_DOCUMENTS_PENDING` names in `params.holder`; `readCode` is the permission that reads the list the line links to (a count the session may not read is answered `null`, BR-REP-008).
3. **Order.** The checks are sorted by severity, then holder, then code (`PeriodChecks.of`): the close's refusal names the first failing blocking check of that order (`params.check`). A new holder sorts by its code; nothing else depends on the order.
4. **Locks.** With `lock` true the close holds the period's row `FOR NO KEY UPDATE` and calls the check in its transaction: count what a concurrent document could change under the lock that document takes (a posting holds the period row `FOR SHARE`, so whatever posts is counted or waits). With `lock` false (UC-PER-006, UC-PER-001's summary, UC-REP-006) it is a plain read. Count through an index (`db/CLAUDE.md`, "Counters").
5. **A period's state.** A check reads the period it is given; a module that looks for open months itself (19a-2's depreciation queue reads `accounting_period`) must treat `FUTURE` as not open: since 13a the states are `FUTURE`, `OPEN` and `CLOSED` (BR-PER-006), and a `FUTURE` month refuses postings (`JRN_PERIOD_FUTURE`).
6. **Tests.** The owner module adds its line to TC-PER-006-03 (`GET /api/v1/periods/{id}/checks` with its failing document: the line `passed` false with its count) and a close refused with `PER_DOCUMENTS_PENDING` whose `params.check` is its code (as `SupplierInvoiceWaitingApiTest`, TC-PAY-003-42).
7. **Rows and texts.** Its row in the table above (code, severity, holder, owner, counts, read code), BR-PER-008's Enforced-by line, and on the web the code's name (`ledger.periods.checks.code.<CODE>`), its link (`checkLink` in `web/projects/areas/ledger/src/periods/period-checks.ts`) and its entry in `KNOWN_CHECKS`; until then an unknown code shows as itself.

## The nightly pass (BR-PER-006, slice 13a; BR-PER-007, slice 13b)

`ledger.per.PeriodOpening`, a scheduled job at 00:30 America/Guatemala (the 13 list's Decision 4), one pass at a time across instances (a PostgreSQL advisory lock, as `BalanceCheck`), for every company with users (`ledger.api.PeriodJob.runFor`, one company's pass):

1. **The opening** (13a), in one transaction (`TenantTransaction`): the `FUTURE` periods whose first day is on or before today become `OPEN` by a conditional update, each with the audit event `period.open` (`CRITICAL`, the system actor). Idempotent: a second run, or a posting that opened the month first (UC-JRN-001 A-open), finds nothing to open.
2. **The forced close** (13b, UC-PER-003 A3): each due month in its own transaction, oldest first. A company or a month that fails is logged and the others go on.

**The catch-up** (13b): the same pass runs once when the application is ready (`ApplicationReadyEvent`), so a night the application was down is done at its next start; between starts, the first posting or period check into a started month opens it (13a). The warnings (UC-PER-003 A4, `PeriodWarnings`) run at 08:00, and once at start-up when it is 08:00 or later. Both schedules and both start-up runs are off with `bba.periods.jobs.enabled: false`: on by default (`application.yml`), off on the local and e2e stacks (the `dev` profile) and in the api tests (`application-test.yml`), which run one company's pass by hand, since a pass over the shared database would close the other tests' months; on in production and on the AWS demo (the user, 2026-12-08; ADR-0023 amendment 2, point 5). A failure at start-up is logged and never stops the application.

**The depreciation and the forced close** (noted, not locked; the advisor's call, 13b stage 3): a depreciation run holds its month's row shared while it posts, so the forced close waits for it and counts it, as a person's close does. An asset whose first month is an earlier open month may start waiting for the closing month while the pass runs, uncounted in the snapshot; its quota for that month is then lost as for any closed month (the 19 list's decision 7). Since 13b the depreciation's waiting months (`DepreciationQueue.waitingMonths`) also count a `FUTURE` month the calendar has reached (TC-AST-008-05).

---

## Implementation Status

| UC | Status |
|---|---|
| UC-PER-001 | Implemented (backend and web); slice 13a's states: backend (stage 2) and web (stage 3) implemented Revision UX-6 (people named `{ id, name }`, BR-AUD-005): the UX-6 fields built 2026-12-21; web adoption pending. |
| UC-PER-002 | Implemented (backend and web); slice 13a's `FUTURE` months: backend (stage 2) and web (stage 3) implemented |
| UC-PER-003 | Implemented (backend and web); A3 and A4 (the system's forced close and the warnings, slice 13b stage 3): backend implemented 2026-12-08 (`PeriodForcedClose`, `PeriodOpening` as `ledger.api.PeriodJob`, `PeriodWarnings`; `V20261209000900__per_forced_close`), the web's marks with stage 4; E7 (`PER_DOCUMENTS_PENDING`, BR-PER-005) designed with increment 7b-1, backend built with UC-SAL (2026-11-25: `ledger.api.PeriodHolds`, implemented by `sales`; TC-SAL-003-18, TC-SAL-004-05); the web's message for it waits for the web of 7b-1; slice 13a's checks (`ledger.api.PeriodCloseChecks`, E7..E9): backend (stage 2) and web (stage 3) implemented. T-PRL-RUN RUN-1 (built 2026-12-19): the close reads the first lot, not the run (`PRL_PERIODS_UNPAID` clears with the first lot paid; an open case or an unpaid `-Cnn` lot is the warning `PRL_RUNS_UNPAID`); TC-PER-003-27 |
| UC-PER-004 | Revised with slice 13a (a request): backend (stage 2) and web (stage 3) implemented |
| UC-PER-005 | Implemented (backend and web, slice 13a stages 2 and 3) |
| UC-PER-006 | Implemented (backend and web, slice 13a stages 2 and 3); payroll's two checks read `CERRADA` and `PAGADA` runs since T-PRL P1 (2026-12-14, TC-PER-006-03). T-PRL-RUN RUN-1 (built 2026-12-19): the preview counts lots and cases; TC-PER-006-08 |
| UC-PER-009 | Implemented (backend and web, slice 13a stages 2 and 3) |
| UC-PER-010 | Implemented (backend and web, slice 22) |
| UC-PER-011 | Implemented (backend and web, slice 22) |
| UC-PER-012 | Implemented (backend and web, slice 22) |

The web (2026-11-18): the periods screen at `/contabilidad/periodos` with the year in the URL. A year that is not opened offers "Abrir ejercicio" to a user with `period.open`. The e2e case TC-PER-002-01 opens the first unopened year in range and is skipped when there is none, because an opened year cannot be undone on a persistent stack.

The web of slice 13a (stage 3, 2026-12-08): on the periods screen each month's state with its marks under it ("Por abrir" in the info tone, "Reabierto hasta el DD/MM/YYYY" (the day before `reopenUntil`), "Cerrado por el sistema", "Con pendientes", "Reapertura solicitada" with the request's reason, and "{n} verificaciones pendientes" from `checks`); "Verificaciones" on an open month and "Cerrar" open one dialog (`period-checks-dialog.ts`) that lists the month's checks (UC-PER-006: "Correcto", "Pendiente", "Aviso", the count for who reads it, "Ver la lista" for a failing check whose list the user reads); in close mode it closes through the API, sending `confirmWarnings` when a warning fails, and shows a refusal inline with the checks read again. It replaces the 7d banner of the cash closes in review (UC-PER-003 E7): each failing check now links to its own list. "Solicitar reapertura" asks with a reason (one `Idempotency-Key` per dialog); "Aprobar" and "Rechazar" (with a reason) are offered to a holder of `period.reopen` who did not ask (the API decides, BR-APR-002), the approval saying until which day the month will be open. The requester is not named on the screen: `pendingReopen` carries the id only [design].

The number of entries (2026-11-20): `entryCount` on every period the API returns (`PeriodEntryCountApiTest`), the column "Partidas" on the screen. Below the sm width the column is hidden with the two dates, so the close and reopen buttons stay in view on a phone.

## Error Codes Used

| Code | HTTP | Used by |
|---|---|---|
| `AUTH_FORBIDDEN` | 403 | UC-PER-001..004 |
| `AUTH_UNAUTHENTICATED` | 401 | UC-PER-001..004 |
| `CSRF_TOKEN_INVALID` | 403 | UC-PER-002..004 |
| `IDEMPOTENCY_IN_PROGRESS` | 409 | UC-PER-002 |
| `IDEMPOTENCY_KEY_REUSED` | 422 | UC-PER-002 |
| `PER_ALREADY_CLOSED` | 409 | UC-PER-003 |
| `PER_ALREADY_OPEN` | 409 | UC-PER-004 |
| `PER_CLOSE_WARNINGS` | 409 | UC-PER-003 (E8, slice 13a) |
| `PER_PERIOD_FUTURE` | 409 | UC-PER-003 (E9), UC-PER-004 (E4), slice 13a |
| `PER_REOPEN_NOT_PENDING` | 409 | UC-PER-005, UC-PER-009 (slice 13a) |
| `PER_REOPEN_PENDING` | 409 | UC-PER-004 (slice 13a) |
| `PER_YEAR_CLOSE_EXISTS` | 409 | UC-PER-010 (E3, slice 22) |
| `PER_YEAR_CLOSE_STATUS_INVALID` | 409 | UC-PER-011, UC-PER-012, UC-JRN-006 (slice 22) |
| `PER_YEAR_CLOSE_CHANGED` | 409 | UC-PER-011 (E6, slice 22) |
| `PER_YEAR_CLOSE_NOTHING` | 422 | UC-PER-010 (E5, slice 22) |
| `PER_DECEMBER_CLOSED` | 409 | UC-PER-010, UC-PER-011, UC-JRN-006 (slice 22) |
| `PER_YEAR_NOT_ENDED` | 409 | UC-PER-010 (E2, slice 22) |
| `PER_YEAR_CLOSE_CHECKS_FAILED` | 409 | UC-PER-010, UC-PER-011 (slice 22) |
| `PER_SYSTEM_ACCOUNT_MISSING` | 422 | UC-PER-010, UC-PER-011 (slice 22) |
| `APR_SEGREGATION_OF_DUTIES` | 422 | UC-PER-005, UC-PER-009 (slice 13a) |
| `PER_DOCUMENTS_PENDING` | 409 | UC-PER-003 (E7, increment 7b-1; `holder` `CASH_SESSION` since the fix round of 7d, `SUPPLIER_INVOICE` since slice 12c) |
| `PER_YEAR_EXISTS` | 409 | UC-PER-002 |
| `QUERY_PARAM_INVALID` | 400 | UC-PER-001 |
| `RESOURCE_NOT_FOUND` | 404 | UC-PER-003, UC-PER-004 |
| `VALIDATION_FAILED` | 400 | UC-PER-002 (field codes `REQUIRED`, `INVALID_FORMAT`, `OUT_OF_RANGE`, `UNKNOWN_FIELD`), UC-PER-004 (`REQUIRED`, `TOO_LONG`, `UNKNOWN_FIELD`) |
| `VERSION_CONFLICT` | 412 | UC-PER-003, UC-PER-004 |
| `VERSION_REQUIRED` | 428 | UC-PER-003, UC-PER-004 |

## Permissions Summary

| Permission | Use cases | Profiles |
|---|---|---|
| `period.read` | UC-PER-001, UC-PER-006 | `ADMIN`, `CONTADOR`, `FIN_GER`, `AUDITOR` |
| `period.open` | UC-PER-002 | `ADMIN`, `FIN_GER` |
| `period.close` | UC-PER-003 | `ADMIN`, `FIN_GER` |
| `period.reopen` | UC-PER-004, UC-PER-005, UC-PER-009 (another holder than the requester) | `ADMIN`, `FIN_GER` |
| `year_close.post` | UC-PER-010, UC-PER-011, UC-PER-012, UC-JRN-006 (the approver is another holder than the requester; the voider a third) | `ADMIN`, `CONTADOR`, `FIN_GER` |

Audit actions written by this module (ADR-0010): `year_close.request`, `year_close.approve`, `year_close.reject` and `year_close.void` (since slice 22, all `CRITICAL`), `fiscal_year.open`, `period.close` (since slice 13b also the system's forced close, A3), `period.reopen` (since 13a written by the approval, UC-PER-005), and since slice 13a `period.open` (the system's opening of a `FUTURE` month, CRITICAL), `period.reopen_request` (CRITICAL) and `period.reopen_reject` (WARNING).
