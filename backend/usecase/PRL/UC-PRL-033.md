### UC-PRL-033: Salary book of a year

**Goal:** The salary book the Labour Code requires, per employee, to print and export.

**Description:** Slice 20g. `year` required; per employee and run, every concept of the approved runs (BR-PRL-015); the same `GET` with `Accept: text/csv` gives the CSV, audited `report.export`.

**Revision, T-PRL P4 (N-44; built 2026-12-15; V270 L34748-34840).** The book's yearly page: the Acuerdo Ministerial 124-2019 keeps one folio per worker, and V270 prints, in landscape letter, one page per employee with the identity header and the year's twelve months. The answer gains `employer` (`name`, `nit`, `igssNumber` from the settings, UC-PRL-041), and each employee of `employees` gains `identity` (the code, the name, the position, the hire and termination dates, the IGSS affiliation number, `birthDate`, `gender`, `nationality`, `department`, `section`, branch, cost centre and business line codes; and, only when the new query parameter `employeeId` names one file, the employee partner's DPI, which a legal folio prints) and `months`, twelve entries each with the sixteen columns of V270's page, in cents, from the `CERRADA` and `PAGADA` runs of the month (voided runs left out) and the benefit applications: `ordinary` (the salary, the absence and the relief), `overtime` (overtime and double pay), `otherSalaries` (the commission and the extra bonus), `vacation`, `incentive` (the incentive bonus), `aguinaldo`, `bono14` and `severance` (**the cash paid in the month**: a benefit run's payment, less the applications it netted, plus the applications paid in the month by their payment date, voided ones left out, so that the year's column sums to the statutory amount: UC-PRL-017), `totalIncome`, `igss`, `isr`, `otherDeductions` (the loan, the fee and the store deductions), `totalDeductions`, `net`, `advance` (the fortnight advance paid) and `balance` (the month-end payment); and `totals`. Each employee's `rows` (per run) stay. `employeeId` narrows the book to one file; `folio` is `null` until the Ministry's authorisation and numbering are settled (BR-PRL-015: pending). The CSV form (`Accept: text/csv`) stays the per-run rows; the printed page is the web's.

**T-PRL-RUN RUN-1 (2026-12-19; V338:Q5).** A reader of posted payroll: the salary book reads `payroll_posted_line`: the lines of the `PAGADO` lots (and of a `CERRADA` run), not the lines of every closed run. `payroll_posted_line` is the view of the run lines of a `CERRADA` run (a zero-net one, or one closed before RUN-1) or of a `PAGADA` run reached from it, plus, for every `PAGADO` lot, the lines of its employees taken from their source (the run or the held case); one predicate for what is "posted" (BR-PRL-051). No other behaviour changes.

| Field | Value |
|---|---|
| Primary Actor | Payroll reader (`payroll.read`) |
| Trigger | "Reportes de nómina", "Libro de salarios" |

**Preconditions:** Permission `payroll.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-PRL-015, BR-PRL-060, BR-PRL-058

**Revised by T-PRL-RUN RUN-4 (designed 2026-12-20, not built):** the salary book's "other deductions" and the payslip show the judicial deduction, the recovered salary advance and the fee override.

**Implementation Status (T-PRL P4):** Built 2026-12-15 (T-PRL P4 stage 2, backend; web built the same day against hand-written models until the snapshot is regenerated, e2e specs written, run green with the whole suite on 2026-12-18 (releases 0.231.9 and 0.231.10)): the yearly page (`PayrollReportService.salaryBook`, `employeeId`; TC-PRL-033-02 and -03 in `PayrollContributionApiTest`, tests written, run green by `scripts/verify.sh` on 2026-12-18 (releases 0.231.9 and 0.231.10)). Provisional: the DPI appears only for one file; V270's "ensayo" footer is not taken. Revised 2026-12-18 (T-PRL P4 point b): each per-run row also carries the commission, extra bonus, productivity incentive, netted application, advance, loan instalment, association fee and advance netted (CSV columns too), so its net equals the run line's own (TC-PRL-033-05 in `PayrollConceptsRunApiTest`). Revised again the same day (provisional): `advance` (`ANTICIPO`) and `advanceApplied` (`ANTICIPO_APLICADO`) are their own fields and in neither `gross` nor `deductions`, with `net = gross - deductions + advance - advanceApplied`, so that the totals over an advance run and its settlement count the advance once (the year's `gross` is the earnings, its `net` is what was paid); the per-run `incentive` is renamed `productivityIncentive`, since the monthly page's `incentive` also holds the bonus (TC-PRL-033-06 in `PayrollAdvanceApiTest`). Revised 2026-12-18 (user): an employee's `totals` and the book's `totals` follow the monthly page: the runs' rows added **plus the cash applications paid in the year** (counted where paid, as `months` does), carried in `nettedApplication`, `gross` and `net` of the totals, so an application netted by the aguinaldo or Bono 14 run nets to zero there and the year is the statutory amount, not short by the application; the per-run `rows` are unchanged (TC-PRL-033-07 in `PayrollRunApiTest`).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `GET /api/v1/payroll/reports/salary-book?year=2026` |
| 2 | System | `200` |

#### Error Flows

**E1: No permission, no year** (at Step 1) `AUTH_FORBIDDEN`, `QUERY_PARAM_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `400` |

#### API Endpoint

`GET /api/v1/payroll/reports/salary-book?year=YYYY[&employeeId=…]` (`Accept: text/csv` for the file): synchronous; the yearly page adds `employer`, `identity` and `months` to each employee (T-PRL P4).

```json
{ "year": 2027, "employer": { "name": "Empresa demo", "nit": "1234567-8", "igssNumber": "1234567" },
  "employees": [ { "fileId": "0193…", "employeeCode": "G-0101", "identity": { "position": "Agente de seguridad", "hireDate": "2026-02-01",
      "birthDate": "1990-05-17", "gender": "M", "nationality": "Guatemalteca", "department": "Operaciones", "section": "Seguridad" },
    "months": [ { "month": 3, "ordinary": 400228, "overtime": 0, "otherSalaries": 0, "vacation": 0, "incentive": 25000, "aguinaldo": 50000,
                  "bono14": 0, "severance": 0, "totalIncome": 475228, "igss": 19330, "isr": 0, "otherDeductions": 0, "totalDeductions": 19330,
                  "net": 455898, "advance": 0, "balance": 455898 } ], "rows": [], "totals": {} } ], "totals": {} }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400) (also an `employeeId` that is not an id), `RESOURCE_NOT_FOUND` (404) for an `employeeId` that is not a file of the company.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-033-01 | The book | Two approved runs | GET; CSV | `200` | Each employee's rows; a voided run left out | api |
| TC-PRL-033-02 | The yearly page (T-PRL P4) | A file with March's closed run, an aguinaldo application of Q500.00 paid in March, the December aguinaldo run netting it, a voided run and a paid fortnight advance | GET the year with `employeeId` | `200` | `months` has twelve entries; March's `aguinaldo` 50 000 and December's the statutory amount less 50 000, so the year sums to the statutory amount; the voided run is in no month; `advance` and `balance` of the month; `identity` with the extra fields and the DPI; `employer.igssNumber` | api |
| TC-PRL-033-03 | The page without `employeeId`, a bad id, another tenant | Two files; a file of company B | GET the year; GET with `employeeId=abc`; with company B's file | `200`, `400`, `404` | No DPI in the listing; `QUERY_PARAM_INVALID`; `RESOURCE_NOT_FOUND` | api |
| TC-PRL-033-04 | On screen (T-PRL P4) | Human resources; a year with closed runs | "Libro de salarios", a file, "Imprimir folio" | One yearly page with the identity, twelve months and the totals | | e2e |
| TC-PRL-033-05 | The per-run figures carry every line (T-PRL P4) | A file with a commission, an extra bonus, an incentive, a loan and an association fee; a `MES` run closed | GET the year | `200` | The row's figures name `commission`, `extraBonus`, `productivityIncentive`, `loan` and `associationFee`, and their net is the run's | api |
| TC-PRL-033-06 | The advance counted once (T-PRL P4, 2026-12-18) | A file with a paid fortnight advance and the month's settlement, closed | GET the year | `200` | The advance run's row has `advance` 250 000, `gross` and `deductions` 0 and `net` 250 000; the settlement's `gross` is the month's earnings, its `advanceApplied` 250 000 outside `deductions`, its `net` its run line's; the employee's and the book's `totals.gross` and `totals.deductions` are the month's (the advance in neither) and `totals.net` is the month's `net` | api |
| TC-PRL-033-07 | The yearly totals count a netted application where it was paid (2026-12-18) | An aguinaldo application of Q500.00 paid on 2026-11-20 and netted by the closed November aguinaldo run | GET the year | `200` | The run's row keeps its `nettedApplication` -50 000 and its `net` (the amount less 50 000); the employee's `totals` (and the book's) have `nettedApplication` 0 and `gross` and `net` equal to the statutory amount, as `yearTotals.net` of the monthly page | api |

---
