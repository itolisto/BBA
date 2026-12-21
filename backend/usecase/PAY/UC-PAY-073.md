### UC-PAY-073: The employees who may receive a salary advance on a date

**Goal:** The treasurer preparing a salary advance (UC-PAY-071) picks the employee among those payroll lets receive one on the advance date.

**Description:** Designed 2026-12-19 (T-TRE, V338:Q16 a; the window it reads, `payroll.api.SalaryAdvanceWindow.eligible`, is built by stage 1; the endpoint, built 2026-12-19 by stage 2). Answers, for the query `date` (default today, not after today), the employees with an active labour file hired on or before the date whose month's closing run is not past `BORRADOR`, and with no `REGISTRADA` personnel movement (BR-PAY-053, T-PRL-HR HR-1): `{ id, code, name }`, in the order of the company codes. A read without a lock: UC-PAY-071 asks the window again.

| Field | Value |
|---|---|
| Primary Actor | Treasurer |
| Trigger | The employee picker of "Anticipo extraordinario de sueldo" and each change of its date |

**Preconditions:** Permission `payment.prepare`.

**Postconditions (Success):** none (a read).

**Rules:** BR-PAY-053

**Prototype:** V338 `salaryDirectory` (ASTRA338 L36400-36410).

**Counts:** none (an unpaged list, at most the company's employees).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/salary-advances/eligible-employees?date=2026-12-10` |
| 2 | System | Checks `payment.prepare` and the date (E2) |
| 3 | System | Reads `SalaryAdvanceWindow.eligible(date)` and the employees' codes and names |
| 4 | System | Answers `200` with `{ "items": [...] }` |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN` (`payment.prepare`). **E2: Bad date** `QUERY_PARAM_INVALID` with `params.param` `date` (not a date, or after today).

#### Alternative Flows

**A1: None eligible:** `items` is empty; the form says so.

#### API Endpoint

`GET /api/v1/salary-advances/eligible-employees` (`listSalaryAdvanceEmployees`): synchronous. Query `date` (ISO `YYYY-MM-DD`, default today). **Pagination:** none (one answer of every eligible employee); **filters:** none; **sort:** fixed, by the file's code then id (no client sort, so no `sort` parameter).

**Error codes:** `QUERY_PARAM_INVALID` (400), `AUTH_FORBIDDEN` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-073-01 | The window answers each reason in order and lists the eligible employees | Files of each frequency, a `BAJA`, a hire after the date, an employee with no file; runs of the month's closing period in each state | `SalaryAdvanceWindow.check` and `eligible` | `NO_FILE`, `FILE_NOT_ACTIVE`, `HIRED_AFTER`, `MONTH_IN_PROCESS` or eligible | the reason of each, the hire date and the month's bounds, the list in code order; a `BORRADOR`, `DESCARTADA` or another frequency's run holds nothing back | api |
| TC-PAY-073-02 | The endpoint lists the eligible employees in the order of their codes | Two employees with a file, one without | `GET /api/v1/salary-advances/eligible-employees`; a date after today; a non-date; a reader | the two ids in order; `400 QUERY_PARAM_INVALID`; `403` | the order | api |
| TC-PAY-073-03 | A registered personnel movement answers `PENDING_MOVEMENT`, last in the order | Files with a `REGISTRADA`, a `BORRADOR`, an `AUTORIZADA` and a `RETIRADA` movement; one not `ACTIVO`, one whose month is in process; another company's registered movement | `SalaryAdvanceWindow.check` and `eligible` | `PENDING_MOVEMENT` only for the `REGISTRADA` one, whatever its date; the earlier reasons answer first; another company's movement holds nothing back | the reason, the list in code order, the other company's file answers `NO_FILE` here | api |

#### Implementation Status

The window is built by T-TRE stage 1 (TC-PAY-073-01) and the endpoint by stage 2 (TC-PAY-073-02). Built 2026-12-20 by T-PRL-HR HR-1 stage 4: `JdbcSalaryAdvanceWindow` answers `PENDING_MOVEMENT` from the tenant's `REGISTRADA` movements (TC-PAY-073-03, `SalaryAdvanceWindowTest`).
