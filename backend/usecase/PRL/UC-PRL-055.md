### UC-PRL-055: Loans and their deductions (the loan report)

**Goal:** Human resources and the finance manager see each employee's loans, what they owe and what payroll has recovered.

**Description:** T-PRL P3 (R-43, N-43; built 2026-12-15). The loans an approved `PRESTAMO` change created (UC-PRL-053), each with its employee, principal, monthly instalment, balance, what has been recovered (principal less balance), its written authorisation and its status (`ACTIVO`, `SALDADO`). The balance is lowered by the run that closes a month (UC-PRL-049) and restored by that run's void (UC-PRL-025), by the loan's own `payroll_loan.update` (BR-PRL-046). A loan's disbursement is outside payroll, so this list is payroll's balance, not the company's ledger of the money lent (`EMPLOYEE_LOANS` in the ledger holds that). The file's tab "Préstamos" reads it with `employeeId`.

**T-PRL-RUN RUN-1 (2026-12-19; V338:Q5).** A reader of posted payroll: the loans report reads the instalments of `payroll_posted_line`: a loan's balance goes down at the payment of the lot that holds the employee (BR-PRL-046). `payroll_posted_line` is the view of the run lines of a `CERRADA` run (a zero-net one, or one closed before RUN-1) or of a `PAGADA` run reached from it, plus, for every `PAGADO` lot, the lines of its employees taken from their source (the run or the held case); one predicate for what is "posted" (BR-PRL-051). No other behaviour changes.

| Field | Value |
|---|---|
| Primary Actor | Payroll reader (`payroll.read`) |
| Trigger | Opens a file's tab "Préstamos" |

**Preconditions:** Permission `payroll.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-PRL-046, BR-PRL-060

**Revised by T-PRL-RUN RUN-4 (designed 2026-12-20, not built):** the loan report shows the month's override of the instalment beside the standing one.

**Prototype:** V270's loans and their instalments' range (L33683); the report is N-43's.

**Implementation Status:** Backend built 2026-12-15 (T-PRL P3 code stage; web built 2026-12-15, T-PRL P3 web stage: `changes/loans-panel.ts`, the tab "Préstamos"; e2e TC-PRL-055-04; and 2026-12-18, V270 parity: the company-wide report "Préstamos al personal" in "Reportes de nómina" (`reports/loans-report.ts`, `?informe=LOANS`), every employee's loans with the code, principal, instalment, balance, recovered, status, authorisation and date, narrowed by status, ordered by newest, largest balance or code, read by page ("Cargar más"); the endpoint offers no CSV, so there is no download; e2e TC-PRL-055-06). `PayChangeController.loans`, `PayLoanService`; `PayChangeApiTest` TC-PRL-055-03 and TC-PRL-055-05 (the database keeps the balance, added by the code stage); the list after two closes and a void, and the last instalment, in `PayrollConceptsRunApiTest` TC-PRL-055-01 and TC-PRL-055-02; the balances through a close and a void there too, TC-PRL-049-14, TC-PRL-025-04.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `GET /api/v1/payroll/loans` with the filters |
| 2 | System | Reads the page in the order asked |
| 3 | System | `200` with the page |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.read` |

**E2: A bad filter or sort** (at Step 1) `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A status or id that is not one (`QUERY_PARAM_INVALID`), a field outside the whitelist (`SORT_FIELD_INVALID`): `400` |

#### API Endpoint

`GET /api/v1/payroll/loans`: synchronous; offset paging; filters `status` (`ACTIVO`, `SALDADO`), `employeeId`; default sort `createdAt` descending then `id`; sortable `createdAt`, `balance`, `employeeCode`.

```json
{ "items": [ { "id": "0193…", "employee": { "id": "0193…", "code": "G-0101" }, "principal": 1200000, "instalment": 100000,
               "balance": 800000, "recovered": 400000, "authorisation": "Autorización escrita, ref. AUT-0042",
               "changeId": "0193…", "status": "ACTIVO", "createdAt": "2027-02-01T15:00:00Z" } ], "hasNext": false }
```

**Counts:** `none (hasNext)`.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-055-01 | The list after closes and a void | A loan of Q12,000.00 at Q500.00 closed twice, the second close voided | Default; `status=SALDADO`; `employeeId` | `200` | Newest first with a tie broken by `id`; `balance` Q11,500.00 and `recovered` Q500.00 (the void restored the second); the filters narrow; an employee with no loan has no row | api |
| TC-PRL-055-02 | The last instalment | A loan whose balance is below its instalment | Close the month's run | The balance 0 | `SALDADO`; the instalment taken equals the balance | api |
| TC-PRL-055-03 | Invalid sort and filter, no permission, another tenant | A user with `payroll.validate` alone; a loan of company B | `sort=foo`; `status=OTRO`; GET each | `400`, `400`, `403`; none of B's | `SORT_FIELD_INVALID`, `QUERY_PARAM_INVALID`; `params.permission` `payroll.read` | api |
| TC-PRL-055-04 | On screen | Human resources; a file with a loan | The tab "Préstamos" | The principal, the instalment and the balance | | e2e |
| TC-PRL-055-05 | The database keeps the balance | An `ACTIVO` loan | The owner role raises the balance above the principal, sets it to 0 while `ACTIVO`, changes the instalment, deletes the loan | Refused each | The guard's own text | api |
| TC-PRL-055-06 | The report on screen (V270 parity) | Human resources; a new file with a loan of Q12,000.00 at Q1,000.00 approved by another person | Open "Reportes de nómina" on "Préstamos al personal"; narrow to "Saldado", then "Activo" | The newest row is the file's, with Q12,000.00, Q1,000.00 and a balance of Q12,000.00, "Activo"; no CSV button; the loan is gone under "Saldado" and back under "Activo" | | e2e |

---
