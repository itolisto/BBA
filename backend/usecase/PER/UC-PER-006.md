### UC-PER-006: The close checks of a period

**Goal:** The user sees what would stop a month's close, and where to look.

**Description:** Asks every module's `ledger.api.PeriodCloseChecks` for the period's checks (BR-PER-008), read without locks (`lock = false`): each check with its code, severity, holder, state, count and the permission that reads the list it links to. A line whose read permission the session lacks is still listed with its state, its `count` `null` (as UC-REP-006 gates each section; the close's refusal gives the same count to a holder of `period.close`). Any period: for an open month what its close would meet, for a closed one what is pending now. Slice 13a.

| Field | Value |
|---|---|
| Primary Actor | Accounting user |
| Trigger | Opens "Verificaciones" on a month of the periods screen, or the close's dialog |

**Preconditions:** Permission `period.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-PER-008, BR-PER-005, BR-REP-008, BR-APR-005, BR-PRL-037

**Revised with slice 20 (designed 2026-12-11, built with 20d):** payroll's two checks join the list (BR-PRL-037), each read with `payroll.read`.

**Revised by T-PRL P1 (built 2026-12-14, backend):** the two checks read the run's new statuses: the blocking one counts a month whose `ORDINARIA` run is not `CERRADA` or `PAGADA`, the warning a `CERRADA` run unpaid (BR-PRL-037, UC-PER-003).

**Revised by T-PRL-RUN RUN-1 (designed 2026-12-19; V338:Q5, BR-PRL-037 as revised):** there is no close of a run: the blocking check reads an `ORDINARIA` run neither `CERRADA` (a zero-net run, or one closed before RUN-1) nor with its first payment lot `PAGADO`; the warning reads a held case still open or a complementary lot (`-Cnn`) unpaid at the month's end.

**Revised by T-PRL P2 (built 2026-12-14, backend):** the blocking check counts, for the frequency `MENSUAL_ANTICIPO`, the month's settlement and leaves out a `Q1` with no `QUINCENAL` file active; the warning also counts an approved `ANTICIPO` run unpaid at the month's end (BR-PRL-037, UC-PER-003).

**Prototype:** none (no checks, `cerrarPeriodo` L2337). Deliberate: c-22 c, c-72 b, c-87 c, c-118 b.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Verificaciones" on a month |
| 2 | Web | Sends `GET /api/v1/periods/{id}/checks` |
| 3 | System | Reads the period under RLS and asks each implementation for its checks with `lock = false`, in one read-only transaction |
| 4 | System | Answers `200` with the checks: blocking first, then warnings, each by holder and code |
| 5 | Web | Lists each check with a tag "Correcto", "Pendiente" (blocking) or "Aviso", its count and a link to its list for a user who reads it |

A `FUTURE` or `CLOSED` month answers its checks as they stand now, whatever its state: the depreciation's (check 6) then counts every asset whose quota for the month is not posted, a forecast for a `FUTURE` month and a lost quota for a `CLOSED` one. The screen offers "Verificaciones" on an open month only, and the periods' summary (UC-PER-001) and the control centre ask open months and those closed with pending items (Claude's note at 13a's merge, db-reviewer 2026-12-08).

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `period.read` |

**E2: Period not found** (at Step 3) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `404`, the same for an unknown id, another tenant's id and a malformed one |

**E3: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Any query parameter answers `400` with `params.param` |

#### Alternative Flows

**A1: A check the session may not read** (at Step 4) [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The line keeps its code, severity, holder, `passed` and `readCode`, with `count` `null` (BR-REP-008), and `oldestDays` `null` too |

**A2: The oldest's age** (at Step 4) [api] (slice 14e, BR-PER-008)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A line whose owner tells an age (`POS_DEPOSITS_IN_TRANSIT`: the oldest deposit still in transit, in days at the month's last day) carries `oldestDays`; every other line, and a passing one, `null` |

#### API Endpoint

`GET /api/v1/periods/{id}/checks`: synchronous. A fixed set, not paginated; no query parameter. Order fixed: severity (`BLOCKING`, then `WARNING`), holder, code.

**Counts:** each check counts with an aggregate over its owner's indexes (`sale_fel_open_idx`, `cash_session` by status, `bank_statement` by account and month, `account_book_lines` over the journal lines of the month, `supplier_invoice_waiting_idx`, the last `balance_check_run`); a company has a handful of bank accounts and open documents (`db/CLAUDE.md`, "Counters", rule 5). The same counts serve the close and the control centre.

**Sample Response** `200`

```json
{ "periodId": "0193b1d0-3a00-7a10-8c01-000000000011", "year": 2026, "month": 11, "status": "OPEN",
  "items": [
    { "code": "SAL_SALES_FEL_WAITING", "severity": "BLOCKING", "holder": "SALE", "passed": false, "count": 2, "readCode": "sale.read" },
    { "code": "TRE_RECONCILIATIONS_OPEN", "severity": "BLOCKING", "holder": "BANK_ACCOUNT", "passed": true, "count": 0, "readCode": "bank.read" },
    { "code": "POS_DEPOSITS_IN_TRANSIT", "severity": "WARNING", "holder": "CASH_DEPOSIT", "passed": false, "count": 2, "readCode": "cash.read", "oldestDays": 4 }
  ] }
```

**Error codes:** `RESOURCE_NOT_FOUND` (404), `QUERY_PARAM_INVALID` (400), `AUTH_FORBIDDEN` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PER-006-01 | Checks on screen | The demo's current month | Open "Verificaciones" on it | Every check of the month is listed with "Correcto" or "Pendiente" | A failing line links to its list | e2e |
| TC-PER-006-02 | Every check answered | An open month with nothing pending | `GET` | `200` | One line per check of every deployed implementation, each `passed`, with `count` 0 where the user holds its read code, in the fixed order | api |
| TC-PER-006-03 | A failing check per module | A sale pending certification, a cash session open, a bank movement with no closed reconciliation, a waiting invoice, a balance check with differences | `GET` (tested in each owner module) | `200` | Each matching line `passed` false with its count | api |
| TC-PER-006-04 | Counts gated by the read code | A user with `period.read` and not `report.read`; a balance check with differences | `GET` | `200` | `JRN_BALANCE_DIFFERENCES` keeps `passed` false with `count` `null` | api |
| TC-PER-006-05 | Unknown id, parameters, no permission | | A random id; `?x=1`; without `period.read` | `404`; `400 QUERY_PARAM_INVALID`; `403 AUTH_FORBIDDEN` | | api |
| TC-PER-006-06 | Tenant isolation | A balance check with differences in tenant A | `GET` A's period as a user of B; `GET` B's own month | `404`; B's checks all pass | No count of A reaches B | api |
| TC-PER-006-07 | Deposits in transit (slice 14e) | Two deposits in transit of 26/11 and 28/11 | `GET` for November with `cash.read`; without it | `200` | `POS_DEPOSITS_IN_TRANSIT` `WARNING`, count 2, `oldestDays` 4; without `cash.read` `count` and `oldestDays` `null` (tested as TC-POS-021-07) | api |
| TC-PER-006-08 | The preview shows the lots (RUN-1, BR-PRL-037) | The same months | Read the close's checks | `200` | The same check ids, counted over lots and cases | api |
