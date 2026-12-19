### UC-PRL-064: Provisions report: a month's four provisions per employee and dimension

**Goal:** The accountant and the finance manager see what each month provisioned for aguinaldo, Bono 14, vacation and severance, per employee and per dimension, to reconcile it with the ledger.

**Description:** T-PRL P4 (N-43; built 2026-12-15). `month` (`YYYY-MM`) required: for each employee, the four provisions of the `ORDINARIA` and `COMPLEMENTARIA` runs in `CERRADA` or `PAGADA` whose period ends in the month (BR-PRL-029: the `PROVISION_AGUINALDO`, `PROVISION_BONO14`, `PROVISION_VACATION` and `PROVISION_SEVERANCE` lines, in cents); voided, unclosed and `ANTICIPO` runs have none and are left out. A benefit run's shortfall line (BR-PRL-036) is a true-up of the expense, not the month's provision, and is left out: it is in the account (UC-PRL-060). Each row carries the employee's branch, cost centre and business line as the run's lines carry them. `groupBy` (`BRANCH`, `COST_CENTRE`, `BUSINESS_LINE`, optional) adds `groups`, the same four figures summed per value of the dimension (a file with none falls in the group `null`). The `Accept: text/csv` form gives the rows as a file, audited `report.export` (as UC-PRL-033).

**T-PRL-RUN RUN-1 (2026-12-19; V338:Q5).** A reader of posted payroll: the provisions report reads `payroll_posted_line` (a lot's PROV is posted by its payment). `payroll_posted_line` is the view of the run lines of a `CERRADA` run (a zero-net one, or one closed before RUN-1) or of a `PAGADA` run reached from it, plus, for every `PAGADO` lot, the lines of its employees taken from their source (the run or the held case); one predicate for what is "posted" (BR-PRL-051). No other behaviour changes.

| Field | Value |
|---|---|
| Primary Actor | Payroll reader (`payroll.read`) |
| Trigger | "Reportes de nómina", "Provisiones" |

**Preconditions:** Permission `payroll.read`.

**Postconditions (Success):** Nothing changes; the CSV form writes `audit_event` `report.export`.

**Rules:** BR-PRL-029

**Prototype:** V270's provisions report (N-43).

**Implementation Status:** Built 2026-12-15 (T-PRL P4 stage 2, backend; web built the same day against hand-written models until the snapshot is regenerated, e2e specs written, run green with the whole suite on 2026-12-18 (releases 0.231.9 and 0.231.10)): `PayrollProvisionReport`, `PayrollInsightReportController` (TC-PRL-064-01 to -05 in `PayrollContributionApiTest`, tests written, run green by `scripts/verify.sh` on 2026-12-18 (releases 0.231.9 and 0.231.10)).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `GET /api/v1/payroll/reports/provisions?month=2027-03` with the filters |
| 2 | System | Sums the provision lines of the month's closed and paid runs per employee |
| 3 | System | `200` with the rows, the groups when asked and the totals |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.read` |

**E2: A bad month, filter or sort** (at Step 1) `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `month` missing or not `YYYY-MM`, a filter that is not an id, a `groupBy` outside the three (`QUERY_PARAM_INVALID`), a sort field outside the whitelist (`SORT_FIELD_INVALID`): `400` |

#### API Endpoint

`GET /api/v1/payroll/reports/provisions` (`Accept: text/csv` for the file): synchronous; not paged (a month holds one row for each employee of the company); filters `month` (required), `groupBy`, `employeeId`, `branchId`, `costCentreId`, `businessLineId`; default sort `employeeCode` then `id`; sortable `employeeCode`, `total`, each with `id` last.

```json
{ "month": "2027-03",
  "rows": [ { "employee": { "id": "0193…", "code": "G-0101" }, "branch": { "id": "0193…", "code": "S01" }, "costCentre": { "id": "0193…", "code": "OPE" },
              "businessLine": { "id": "0193…", "code": "SEG" }, "aguinaldo": 41667, "bono14": 41667, "vacation": 20833, "severance": 48611, "total": 152778 } ],
  "groups": [ { "dimension": "BRANCH", "id": "0193…", "code": "S01", "aguinaldo": 41667, "bono14": 41667, "vacation": 20833, "severance": 48611, "total": 152778 } ],
  "totals": { "aguinaldo": 41667, "bono14": 41667, "vacation": 20833, "severance": 48611, "total": 152778 } }
```

**Counts:** none. Index: the month's runs are read through the run table's period index and their lines through `payroll_run_line`'s existing indexes, as UC-PRL-033 does (`payroll_run_line_employee_idx` for the per-employee sums); `ReportPlanTest` measures it at volume with the other payroll reports, and a new index is added with the db-reviewer only if it shows one is needed.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-064-01 | The month's provisions | Two employees on two business lines; a closed run, a paid one, an approved (unclosed) one, a voided one and an `ANTICIPO`, all of the month | GET | `200` | The four figures of the closed and paid runs only; `total` is their sum; `totals` the sum of the rows; the figures of the hand-worked Q5,000.00 salary (416.67, 416.67, 208.33, 486.11) | api |
| TC-PRL-064-02 | A benefit run's shortfall is left out | A November aguinaldo run with a shortfall line | GET November | `200` | The shortfall line is in no figure | api |
| TC-PRL-064-03 | Grouped and filtered | Three employees on two branches | `groupBy=BRANCH`; `businessLineId`; `employeeId` | `200` | `groups` sum to `totals`; each filter narrows the rows | api |
| TC-PRL-064-04 | The CSV | The month of TC-PRL-064-01 | `Accept: text/csv` | `200` | One row for each employee; `audit_event` `report.export` | api |
| TC-PRL-064-05 | Order and refusals | A tie in `total`; no `month`; `month=2027-13`; `sort=foo`; no permission; another tenant's run | GET each | `200`, `400`, `400`, `400`, `403` | The tie broken by `id`; `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`; `params.permission` `payroll.read`; none of the other tenant's | api |
| TC-PRL-064-06 | On screen | The accountant; a closed month | "Reportes de nómina", "Provisiones", the month | The rows and the totals | | e2e |

---
