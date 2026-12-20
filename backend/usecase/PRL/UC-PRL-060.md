### UC-PRL-060: An employee's benefit account by benefit and cycle, at a date

**Goal:** Human resources and the approvers see what the company owes one employee of aguinaldo, Bono 14, vacation and severance, cycle by cycle, with the openings and the applications behind it.

**Description:** T-PRL P4 (N-41, R-47; built 2026-12-15). A read of one labour file (`{id}` is the file's id). **The account is a read, with no movement table** (BR-PRL-048): for each benefit and cycle, the figures at `date` (default today, in `America/Guatemala`; not after today plus one year, `QUERY_PARAM_INVALID`):

- `opening`: the cycle's `APROBADO` openings (cents; for `VACACION` also their days);
- `accrued`: the employee's `PROVISION_*` lines of the `CERRADA` and `PAGADA` runs whose period ends on or before `date`, a run belonging to the cycle that holds its period's end (the shortfall line of a 20h run is one of them, BR-PRL-036; an `ANTICIPO` run has none, BR-PRL-029);
- `paid`: a benefit run's `AGUINALDO_PAGO` or `BONO14_PAGO` line of the cycle, and, for `VACACION`, the `VACACION` lines of the ordinary runs (cents, and the days they carry), charged to the oldest cycle that holds a balance (BR-PRL-048);
- `applied`: the cycle's `PAGADA` applications that no run has netted (`netted_run_id` null); a netted one is already inside the run's payment line, so it is counted once;
- `authorised`: the cycle's `AUTORIZADA` applications, which reserve balance without having moved it;
- `balance = opening + accrued - paid - applied` and `available = balance - authorised` (never below 0 on the wire; a negative balance, a cycle paid beyond what it accrued, is shown as it is).

Voided runs and applications, and `PENDIENTE` ones, are left out. **Vacation** also carries `days` in thousandths (BR-PRL-049, provisional on conflict #40): `opening` (the approved openings' days), `earned` (1.25 days for each full month elapsed since the cycle start at `date`, up to 15 000; a month is full on the same day-of-month of the next month, the last day of a shorter month; **a cycle with an approved opening counts only the full months elapsed after the day the opening was recorded** (`America/Guatemala`; user, 2026-12-18: the opening already holds the days earned before it) and keeps `opening + earned` within 15 000), `taken` (the days of the `VACACION` lines of the closed runs charged to the cycle, plus the `VACACION_DIAS` novedades recorded in periods whose run has not yet closed), and `balance = opening + earned - taken`. The cycles listed are those from the earliest one with a movement or an opening up to the one that holds `date`, and a cycle with nothing in it is left out; `cycleStart` of a vacation cycle is the hire anniversary, of severance the hire date (one cycle). The answer also lists the file's openings and applications (newest first, with `id`, `status` and `version`, which the `If-Match` of UC-PRL-062, UC-PRL-063, UC-PRL-069, UC-PRL-070 and UC-PRL-072 need: this endpoint is their source).

**T-PRL-RUN RUN-1 (2026-12-19; V338:Q5).** A reader of posted payroll: an account's accruals and payments are the lines of `payroll_posted_line` (BR-PRL-048). `payroll_posted_line` is the view of the run lines of a `CERRADA` run (a zero-net one, or one closed before RUN-1) or of a `PAGADA` run reached from it, plus, for every `PAGADO` lot, the lines of its employees taken from their source (the run or the held case); one predicate for what is "posted" (BR-PRL-051). No other behaviour changes.

| Field | Value |
|---|---|
| Primary Actor | Payroll reader (`payroll.read`) |
| Trigger | Opens the file's tab "Prestaciones" |

**Preconditions:** Permission `payroll.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-PRL-048, BR-PRL-049

**Prototype:** V270's benefit account (L33774-33893): one balance per benefit with its openings and applications; the cycles are V270's (L33780-33786).

**Implementation Status:** Built 2026-12-15 (T-PRL P4 stage 2, backend; web built the same day against hand-written models until the snapshot is regenerated, e2e specs written, run green with the whole suite on 2026-12-18 (releases 0.231.9 and 0.231.10); 2026-12-18 (user): TC-PRL-060-03 in `PayrollRunApiTest` (a netted application counts once) and e2e TC-PRL-060-07 in `payroll.files.spec.ts`). The same figures for many files are `BenefitBalances` (UC-PRL-065). Revised 2026-12-18 (user): a vacation cycle with an approved opening accrues only after the day the opening was recorded (`BenefitCycles.earnedDays`, `VacationDays.earned`; TC-PRL-060-04 and -08). Design calls, provisional: the read counts a netted application once, a run belongs to the cycle that holds its period's end (a hire anniversary inside a period is approximated by it), and the vacation payments are charged oldest cycle first.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `GET /api/v1/payroll/employees/{id}/benefits?date=2027-02-20` |
| 2 | System | Reads the file, its openings and applications, and the employee's lines of the runs in `CERRADA` and `PAGADA`; computes each cycle's figures at the date |
| 3 | System | `200` with the accounts, the openings and the applications |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.read` |

**E2: Not found** (at Step 2) `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A file of another company, or not a UUID: `404` |

**E3: A bad date** (at Step 1) `QUERY_PARAM_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `date` not an ISO date or after today plus one year, or an unknown parameter: `400`, `params.param` |

#### API Endpoint

`GET /api/v1/payroll/employees/{id}/benefits`: synchronous; not a list (one file's accounts); `ETag` is not used (each opening and application carries its own version). **Counts:** none.

```json
{ "employeeId": "0193…", "date": "2027-02-20",
  "accounts": [
    { "benefit": "AGUINALDO", "cycleStart": "2026-12-01", "cycleEnd": "2027-11-30", "opening": 0, "accrued": 125001, "paid": 0,
      "applied": 50000, "authorised": 0, "balance": 75001, "available": 75001, "days": null },
    { "benefit": "VACACION", "cycleStart": "2026-03-01", "cycleEnd": "2027-02-28", "opening": 180000, "accrued": 86806, "paid": 41667,
      "applied": 0, "authorised": 0, "balance": 225139, "available": 225139,
      "days": { "opening": 6250, "earned": 13750, "taken": 4000, "balance": 16000 } } ],
  "openings": [ { "id": "0193…", "benefit": "VACACION", "cycleStart": "2026-03-01", "amount": 180000, "days": 6250, "reference": "Cierre contable 2026-11",
                  "status": "APROBADO", "recordedBy": "0193…", "resolvedBy": "0193…", "resolvedAt": "2026-12-16T15:00:00Z", "rejectReason": null, "version": 2 } ],
  "applications": [ { "id": "0193…", "benefit": "AGUINALDO", "cycleStart": "2026-12-01", "amount": 50000, "date": "2027-03-01", "status": "PAGADA", "version": 4 } ] }
```

The shapes of an opening and an application are those of UC-PRL-061 and UC-PRL-067.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404), `QUERY_PARAM_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-060-01 | The balance of a cycle | An approved opening of Q1,000.00, three closed runs with their aguinaldo provisions, a `PAGADA` application of Q500.00 and a `AUTORIZADA` one of Q200.00 | GET at the clock's date | `200` | `balance` = opening + accrued - applied; `authorised` 20 000 and `available` = `balance` - `authorised`; a `PENDIENTE` opening and a `RECHAZADA` application are not counted | api |
| TC-PRL-060-02 | Voided and unclosed left out | A voided run, an `APROBADA` run (not closed), a voided application | GET | `200` | Their lines and amounts are in no figure | api |
| TC-PRL-060-03 | A netted application counts once | A paid application of 50 000 (`applied` 50 000, `paid` 0); an aguinaldo run of 332 244 that nets it (`netted_run_id` set) | GET before and after the run's close | `200` | after: `paid` 332 244 (the run's line), `applied` 0; the netted application is not counted twice | api |
| TC-PRL-060-04 | Vacation days | A file hired 2026-02-01, an opening of 12.5 days recorded on 2026-12-01 (ten full months had run) | GET at 2027-01-20; at 2026-08-20 | `200` | `earned` 1 250 (the one month after the opening), `balance` 13 750; before the opening's date `earned` 0 | api |
| TC-PRL-060-05 | Cycles and the date | A file with aguinaldo runs across two cycles | GET with `date` in the earlier cycle; later | `200` | Runs whose period ends after `date` are not in the figures; each cycle listed once with its `cycleStart` | api |
| TC-PRL-060-06 | Another tenant, a bad date, no permission | A file of company B; `date=2026-13-01`; a user without `payroll.read` | GET each | `404`, `400`, `403` | `RESOURCE_NOT_FOUND`; `QUERY_PARAM_INVALID` with `params.param` `date`; `params.permission` `payroll.read` | api |
| TC-PRL-060-08 | An opening's cycle accrues from the opening's date | A file hired 2026-02-01 with an opening of 14 days recorded on 2026-12-01; another with 1 day | GET at 2027-01-20 and 2027-03-20; the file's vacation block (UC-PRL-005) | `200` | `earned` 1 000 (the 15 000 cap holds opening plus accrual), the next cycle (no opening) 1 250 at 2027-03-20; the block's `earned` is the opening's days with no month counted twice | api |
| TC-PRL-060-07 | On screen | Human resources; a file with an opening and an application | The tab "Prestaciones" | The four accounts, the openings and the applications | | e2e |

---
