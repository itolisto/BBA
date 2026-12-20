### UC-PRL-065: Every employee's benefit balances at a date

**Goal:** The accountant and human resources see, for every employee, what the company owes of aguinaldo, Bono 14, vacation and severance at a date, to reconcile the provisions' ledger accounts with the people behind them.

**Description:** T-PRL P4 (N-43, N-41; built 2026-12-15). For each labour file (`ACTIVO` or `BAJA`) the sum, over the benefit's cycles, of the account's balance at `date` (default today; UC-PRL-060's definition: approved openings plus accruals less what was paid and less the paid applications that no run nets, BR-PRL-048). Vacation carries the days balance (BR-PRL-049, provisional on conflict #40). The totals add up the filtered set so that they can be compared with the four `PROVISION_*` accounts' ledger balances, which hold the openings' provisions of the books (an opening posts nothing, BR-PRL-048). The `Accept: text/csv` form gives the rows as a file, audited `report.export`.

**T-PRL-RUN RUN-1 (2026-12-19; V338:Q5).** A reader of posted payroll: the balances read `payroll_posted_line`. `payroll_posted_line` is the view of the run lines of a `CERRADA` run (a zero-net one, or one closed before RUN-1) or of a `PAGADA` run reached from it, plus, for every `PAGADO` lot, the lines of its employees taken from their source (the run or the held case); one predicate for what is "posted" (BR-PRL-051). No other behaviour changes.

| Field | Value |
|---|---|
| Primary Actor | Payroll reader (`payroll.read`) |
| Trigger | "Reportes de nómina", "Saldos de prestaciones" |

**Preconditions:** Permission `payroll.read`.

**Postconditions (Success):** Nothing changes; the CSV form writes `audit_event` `report.export`.

**Rules:** BR-PRL-048

**Prototype:** V270's benefit report (N-43).

**Implementation Status:** Built 2026-12-15 (T-PRL P4 stage 2, backend; web built the same day against hand-written models until the snapshot is regenerated, e2e specs written, run green with the whole suite on 2026-12-18 (releases 0.231.9 and 0.231.10)): `PayrollBenefitBalanceReport` over `BenefitBalances`, implemented by `BenefitAccountService` (TC-PRL-065-01 to -05 in `PayrollContributionApiTest`, tests written, run green by `scripts/verify.sh` on 2026-12-18 (releases 0.231.9 and 0.231.10)).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `GET /api/v1/payroll/reports/benefits?date=2027-03-31` with the filters |
| 2 | System | Computes each file's four balances at the date, in the order asked |
| 3 | System | `200` with the page and the totals of the filtered set |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.read` |

**E2: A bad date, filter, sort or page** (at Step 1) `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A date or id that is not one, a `status` outside `ACTIVO`, `BAJA` (`QUERY_PARAM_INVALID`), a sort field outside the whitelist (`SORT_FIELD_INVALID`), a `size` above 200 (`PAGE_SIZE_INVALID`): `400` |

#### API Endpoint

`GET /api/v1/payroll/reports/benefits` (`Accept: text/csv` for the file, every row): synchronous; offset paging (`page`, `size`); filters `date`, `status` (the file's), `branchId`, `costCentreId`, `businessLineId`; default sort `employeeCode` then `id`; sortable `employeeCode`, `aguinaldo`, `bono14`, `vacation`, `severance`, each with `id` last.

```json
{ "date": "2027-03-31",
  "items": [ { "employee": { "id": "0193…", "code": "G-0101" }, "status": "ACTIVO", "aguinaldo": 125001, "bono14": 125001,
               "vacation": 225139, "vacationDays": 16000, "severance": 145833 } ],
  "totals": { "aguinaldo": 125001, "bono14": 125001, "vacation": 225139, "vacationDays": 16000, "severance": 145833 },
  "page": { "size": 50, "hasNext": false } }
```

**Counts:** `none (hasNext)`; `totals` is one aggregate over the filtered set in the same read. The balances are computed from `payroll_run_line` (`payroll_run_line_employee_idx`) and the two benefit tables (`payroll_benefit_application_file_idx`, `payroll_benefit_opening_live_uq`); `ReportPlanTest` measures the whole company at volume.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-065-01 | The balances at a date | Three employees with openings, closed runs, a paid application and a netted one; a `BAJA` file | GET | `200` | Each file's figures equal UC-PRL-060's sums over its cycles; `totals` the sum of the filtered set; a run ending after `date` is not counted | api |
| TC-PRL-065-02 | The ledger comparison | The demo's closed runs | GET at the last closed month | `200` | The sum of the four columns less the openings equals the credits of the four `PROVISION_*` accounts from the runs, less the debits of the benefit runs and the payments | api |
| TC-PRL-065-03 | Filters, order, pages | Employees on two branches; a tie in `severance` | `status=BAJA`; `branchId`; `sort=-vacation`; `size=2` | `200` | Each narrows; the tie broken by `id`; no row repeated or skipped between pages | api |
| TC-PRL-065-04 | The CSV | The same data | `Accept: text/csv` | `200` | Every row, not a page; `audit_event` `report.export` | api |
| TC-PRL-065-05 | Refusals | `date=2027-02-30`; `sort=foo`; `size=500`; no permission; another tenant's file | GET each | `400`, `400`, `400`, `403` | `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`; `params.permission` `payroll.read`; none of the other tenant's | api |
| TC-PRL-065-06 | On screen | The accountant | "Reportes de nómina", "Saldos de prestaciones", a date | The employees' balances and the totals | | e2e |

---
