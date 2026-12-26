### UC-REP-006: Control centre ("Centro de control")

**Goal:** The accountant, the finance manager or the auditor sees at a glance whether the books can be trusted and closed: the state of the year's periods, whether the stored balances still match the journal, and which documents wait for an outside party or a second person.

**Description:** At today in `America/Guatemala`, for the current year (BR-REP-010). The page needs `report.read`, and each section is also cut by the permission that shows its data (BR-REP-008; a section the person may not read is `null`):

| Section (`field`) | Shown to | Holds | From |
|---|---|---|---|
| Períodos (`periods`) | `period.read` (with `report.read`, the endpoint's: the holds are shown only here, user 2026-11-30; UC-PER-001's list carries none) | The twelve periods of the year (`month`, `status` `FUTURE`, `OPEN` or `CLOSED`, `closedAt`, since slice 13a `closedWithPending`, `forced` and `reopenUntil`) and, for each, `holds`: what would refuse its close now, since 13a the sum of the counts of the failing blocking checks of `ledger.api.PeriodCloseChecks` read with `lock = false` (BR-PER-008: the sales pending certification or cancellation and the cash sessions in review of BR-PER-005, the bank reconciliations, the open cash sessions, the balance check's differences, the waiting supplier invoices), the same checks as UC-PER-003's refusal `PER_DOCUMENTS_PENDING`; since 13a `null` for a `FUTURE` month and for a `CLOSED` one not `closedWithPending` (a "cerrado con pendientes" month shows its holds until they reach 0, c-71 a). A year not opened has `[]` | `accounting_period`; each check's own indexes (`UseCase-PER.md`, UC-PER-006, "Counts") |
| Verificación semanal (`balanceCheck`) | `report.read` | The last run of the ledger's weekly check of the stored balances (C-001) against the journal lines (`UseCase-JRN.md`, "The weekly balance check"): `ranAt`, `status` (`OK`, `DIFFERENCES`, `FAILED`), `rowsChecked`, `differences`, and `stale` (true when `ranAt` is more than eight days before now, by the application's clock). When that run is `FAILED`, also `lastCompleted`: the newest run that completed (`OK` or `DIFFERENCES`) with its `ranAt`, `status`, `rowsChecked` and `differences`, or `null` when none ever did (user, 2026-11-30: a failure does not hide the last known differences); `null` beside a completed run. `null` when it never ran for the company | `balance_check_run` (ledger), read directly |
| Ventas (`sales`) | `sale.read` | `felPending` (with `felPendingOldest`, the oldest sale date), `felRejected` (dated within the last 30 days, `since`), `voidPending` | `sale` |
| Cierres de caja (`cashReviews`) | `cash.read` | `count` of sessions `EN_REVISION`, `oldest` close date | `cash_session` |
| Conciliación bancaria (`bankStatements`) | `bank.read` | `open`: statements `ABIERTO`; `openBefore`: those of a month before the current one | `bank_statement` |
| DTE recibidos (`dteBatches`) | `dte_import.read` and `supplier_invoice.read` | `batches` with alerts and `alerts`, their rows with an alert, among the batches imported in the last 90 days (user, 2026-11-30), and `since`, the window's first day; the screen links the import list (UC-INT-001) for the older batches | `integrations.api.ReceivedDteAlerts` |
| Aprobaciones (`approvalRounds`) | per subject: `supplier.read`, `customer.read`, `purchase_order.read`, `payment.read`, `stock_transfer.read`, since V344 (2026-12-25) `customer_refund.read` for `CUSTOMER_REFUND`, and since slice 18c (designed 2026-12-08) `budget.read` for `BUDGET`, and since slice 17-adj `stock_adjustment.read` for `STOCK_ADJUSTMENT` | For each subject the person may read, `{ subject, open, oldestOpenedAt }` over its open rounds; a subject the person may not read is left out of the list | `approval_round` |

A count here is the company's: it is not cut by segregation of duties. The work a person may act on is UC-REP-004.

| Field | Value |
|---|---|
| Primary Actor | Books reader |
| Trigger | Opens Reportes, Centro de control |

**Preconditions:** Permission `report.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-REP-010, BR-REP-008, BR-PER-005, BR-SAL-010, BR-POS-007, BR-TRE-012, BR-INT-004, BR-REP-015, BR-APR-005

**Prototype:** `controlCenter` L5350-5365. Deliberate differences: the parity table "Centro de Control".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Centro de control" |
| 2 | Web | Sends `GET /api/v1/reports/controls` |
| 3 | System | Validates that the request has no parameter. In one read-only transaction (one snapshot), reads each section the session's permissions allow ("Entities", the queries); the others are `null` (the approvals: only the subjects it may read) |
| 4 | System | Answers `200` |
| 5 | Web | Shows "Centro de control" with: "Períodos {año}" (a row per month with its state, "Cerrado el {fecha}", and "{n} documentos impiden el cierre" when `holds` is above 0, since 13a "Por abrir", "Cerrado por el sistema", "Con pendientes" and "Reabierto hasta {fecha}", linking to the periods screen, `/contabilidad/periodos?anio=`). "Verificación semanal de saldos": "Sin diferencias", "{n} saldos no coinciden con sus partidas" (error tone) or "La verificación no pudo completarse" (error tone), with "Última ejecución {fecha y hora}" and "{n} saldos revisados", plus a warning "La verificación no se ha ejecutado en más de 8 días" when `stale`, and "Aún no se ha ejecutado" when `null`. Under a failed run: "Última verificación completa: {fecha y hora}, {resultado}" ("Sin diferencias" or "{n} saldos no coinciden con sus partidas"), or "Ninguna verificación se ha completado todavía." when `lastCompleted` is `null`. Then "Documentos en espera": each count with the link of UC-REP-004's lines (sales by FEL state, cash sessions in review, `/tesoreria/conciliacion?estado=ABIERTO`, each DTE batch with `?alerta=si`, the approval lists by status; the customers' round links the approvals tray only for a session that holds `customer.review`, `customer.approve` or `customer.create` (UC-CLI-001 A5), and shows the count with no link to a `customer.read` holder without them, 2026-12-21); a count of 0 shows "Ninguno" |

#### Error Flows

Beyond the common error flows of `UseCase-FIN.md` ("Common to every report": `AUTH_FORBIDDEN` with `report.read`):

**E1: A parameter** (at Step 3) [api] `QUERY_PARAM_INVALID`: `400` with `params.param` naming it; the endpoint takes none.

#### Alternative Flows

**A1: The check never ran, or failed** (at Step 3): `balanceCheck` is `null` when the company has no run yet (a new company, or one with no user, which the job skips: `UseCase-JRN.md`); a run whose check failed (a time-out, an error) is `FAILED`, with `rowsChecked` and `differences` `null`, and beside it the last completed run (`lastCompleted`), so differences found earlier stay shown until a completed run replaces them; `lastCompleted` is `null` when no run ever completed.

#### API Endpoint

`GET /api/v1/reports/controls`: synchronous, read-only, not a list.

- **Parameters:** none. No `If-Match`, no `Idempotency-Key`.
- **Answer:** `year`, `today`, `periods`, `balanceCheck` (`{ ranAt, status, rowsChecked, differences, stale, lastCompleted }`, `lastCompleted` `{ ranAt, status, rowsChecked, differences }` or `null`), `sales`, `cashReviews`, `bankStatements`, `dteBatches`, `approvalRounds`, each as the table says, `null` when the session may not read it (`approvalRounds` is a list of the subjects it may read, possibly empty). `periods` comes in month order, and `approvalRounds` in the order `SUPPLIER`, `CUSTOMER`, `PURCHASE_ORDER`, `PAYMENT`, `CUSTOMER_REFUND` (V344), `STOCK_TRANSFER`, `BUDGET` (since slice 18c), `STOCK_ADJUSTMENT` (since slice 17-adj).
- **Counts:** `COUNT`, justified as UC-REP-004's ("Entities", "Counts"); the check's figures are stored by its run.

**Sample Response** `200`, shortened, for a `CONTADOR` (no `bank.read`)

```json
{ "year": 2026, "today": "2026-11-30",
  "periods": [ { "month": 10, "status": "CLOSED", "closedAt": "2026-11-05T22:10:00Z", "closedWithPending": false, "forced": false, "reopenUntil": null, "holds": null },
               { "month": 11, "status": "OPEN", "closedAt": null, "closedWithPending": false, "forced": false, "reopenUntil": null, "holds": 2 } ],
  "balanceCheck": { "ranAt": "2026-11-29T09:47:00Z", "status": "OK", "rowsChecked": 4218, "differences": 0, "stale": false,
                    "lastCompleted": null },
  "sales": { "felPending": 1, "felPendingOldest": "2026-11-30", "felRejected": 1, "since": "2026-10-31", "voidPending": 0 },
  "cashReviews": { "count": 1, "oldest": "2026-11-29" },
  "bankStatements": null,
  "dteBatches": { "batches": 1, "alerts": 2, "since": "2026-09-01" },
  "approvalRounds": [ { "subject": "SUPPLIER", "open": 2, "oldestOpenedAt": "2026-11-27T15:02:00Z" },
                      { "subject": "CUSTOMER", "open": 0, "oldestOpenedAt": null },
                      { "subject": "PURCHASE_ORDER", "open": 1, "oldestOpenedAt": "2026-11-30T14:20:00Z" },
                      { "subject": "PAYMENT", "open": 0, "oldestOpenedAt": null },
                      { "subject": "STOCK_TRANSFER", "open": 0, "oldestOpenedAt": null },
                      { "subject": "BUDGET", "open": 1, "oldestOpenedAt": "2026-11-30T16:00:00Z" },
                      { "subject": "STOCK_ADJUSTMENT", "open": 0, "oldestOpenedAt": null } ] }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400).

#### Test Cases

The api tests live in `reporting`. The weekly check's own tests (its rows, its result, its failure, the grants) live in `ledger` with `BalanceDatabaseTest` and are named here (TC-REP-006-03), as 11a-1 named the changes it made to other modules.

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-REP-006-01 | Control centre on screen | The demo company, a run of the weekly check, a sale pending certification; signed in as `CONTADOR` | Open "Centro de control" | The periods of the year, "Sin diferencias" with the run's time, "Documentos en espera" with the sale | No "Conciliación bancaria" section (`CONTADOR` has no `bank.read`) | e2e |
| TC-REP-006-02 | Periods and what holds their close (BR-PER-005, BR-PER-008) | October closed; a sale of November pending certification; a session of November in review | `GET` | `200` | The twelve months with UC-PER-001's states; November `holds` 2, the other open months 0, October `null` (closed, not with pending); closing November is refused with `PER_DOCUMENTS_PENDING` (UC-PER-003) | api |
| TC-REP-006-07 | The states of 13a in the control centre | December `FUTURE`; the current month closed by the owner role with `closed_with_pending` and `forced` and a sale of it still pending; then a balance check with 3 differences | `GET`; the checks of the open month before | `200` | December `FUTURE` with `holds` `null`; the forced month `closedWithPending` true, `forced` true, `holds` 1; then `JRN_BALANCE_DIFFERENCES` with `count` 3 for a holder of `report.read`, the open month's `holds` 3 and the forced month's 4 | api |
| TC-REP-006-03 | The weekly check stored and shown (ledger and reporting) | A company with entries; another whose only run failed | No run: `GET`. Run the check (`BalanceCheck.run`); `GET`. Change a stored balance as the owner role; run; `GET`. Make the check fail (a statement time-out lowered for the test); run; `GET`. Move the clock nine days; `GET`. Then a completed run; `GET` | `balanceCheck` `null`; then `OK` with `rowsChecked` the company's `account_period_balance` rows and `differences` 0, `lastCompleted` `null`; then `DIFFERENCES` with 1; then `FAILED` with both figures `null` and `lastCompleted` the `DIFFERENCES` run (its time and its 1); then `stale` true; then `OK` with `lastCompleted` `null`. The other company: `FAILED` with `lastCompleted` `null` | Each run is a new row (four rows); `ranAt` is the clock's; as the application role an `UPDATE` or `DELETE` of a run is refused (no grant); a company with no user gets no row | api |
| TC-REP-006-04 | Each section by its permission (BR-REP-008) | Every kind of waiting document; users `CONTADOR`, `TESORERIA`, `AUDITOR`, `FIN_GER` | `GET` as each | `200` | `CONTADOR`: every section but `bankStatements` (`null`), the seven subjects (`BUDGET` since slice 18c, `STOCK_ADJUSTMENT` since slice 17-adj). `TESORERIA`: `periods` `null` (no `period.read`; `dteBatches` shown since slice T-SUP, which grants it `dte_import.read`), subjects `SUPPLIER`, `CUSTOMER`, `PAYMENT`. `AUDITOR`: every section, the seven subjects. `FIN_GER`: `dteBatches` `null`, subjects `PURCHASE_ORDER`, `PAYMENT`, `STOCK_TRANSFER`, `BUDGET`, `STOCK_ADJUSTMENT` (no `supplier.read` or `customer.read`) | api |
| TC-REP-006-05 | The waiting documents equal their lists | Sales pending, rejected (yesterday and 31 days ago) and with cancellation pending; two sessions in review; statements open for last month and this month; a batch with alerts; open rounds of each subject | `GET` as `ADMIN` | `200` | `sales` equals UC-SAL-001 filtered by `felStatus` (the rejected within 30 days); `cashReviews` UC-POS-001 with `status=EN_REVISION`; `bankStatements` `open` 2 and `openBefore` 1 (UC-TRE-010 with `status=ABIERTO`); `dteBatches` UC-INT-003's `counts.alert`; each subject's `open` its list with the pending statuses | api |
| TC-REP-006-06 | Permission, parameters and tenant isolation | Documents and runs in tenants A and B; a user without `report.read` | `GET` as a reader of B; `?year=2026`; as the user | B's figures and B's last run only; `400 QUERY_PARAM_INVALID` with `params.param` `year`; `403 AUTH_FORBIDDEN` with `params.permission` `report.read` | | api |
| TC-REP-006-08 | The budget's open rounds (slice 18c) | A version in approval | `GET` as a user with `report.read` and `budget.read`; as one with `report.read` only | `200` | With `budget.read`: `{ subject: "BUDGET", open: 1, oldestOpenedAt }`, its round's opening time; without it the subject is left out | api |
| TC-REP-006-09 | The customer refunds in approval (BR-REP-008) | An open `CUSTOMER_REFUND` round | `GET` with `report.read` and `customer_refund.read`, then with `report.read` and another code | `200` | The row `CUSTOMER_REFUND` `open` 1; without `customer_refund.read` no row | api |

---
