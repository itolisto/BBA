### UC-PRL-012: See a period's attendance and novedades

**Goal:** Human resources and the operations head check a period's attendance by guard, by post and by day, and each employee's novedades, before the validation.

**Description:** Slice 20c. The period with its rows (employee code and name, customer, contract and post, date, kind, status, hours, rest day, holiday, correction reason), filtered by `employeeId` or `contractLineId`, ordered by employee code, date, post, kind, then id; the novedades per employee; and the totals per employee (shift hours, relief hours, absences, holiday hours). Not paged: one period's rows, about 9 000 a quincena at the launch tenant (four imports of UC-PRL-011's bound). Measured by `PeriodApiTest`'s volume test (2026-12-11): a quincena of 9 000 rows through the API in 77 to 85 ms (median of 5), above the 60 ms budget; recorded, not held to it, as a whole quincena's matrix is read when a person opens it (the filters `employeeId` and `contractLineId` bound it). The four imports that filled it took 176 to 233 ms each (2 100 to 2 400 rows, every row through `attendance_row_guard` and the duplicate check against the rows already there). No salary is shown, so the operations head sees attendance only (BR-PRL-019). Open to a holder of `payroll.attendance` or `payroll.validate`.

| Field | Value |
|---|---|
| Primary Actor | Operations head (`payroll.validate`) |
| Trigger | Opens a period |

**Preconditions:** `payroll.attendance` or `payroll.validate`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-PRL-022, BR-PRL-023

**Prototype:** The matrix of clients by days (`btAttendancePanel` L12671, `btMarkHtml` L12670), statuses VALIDADO, AUSENCIA, RELEVO and ROT: here `PRESENTE`, `AUSENCIA`, `RELEVO` (the kind) and the rest day; the matrix is drawn by the web from the rows.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `GET /api/v1/payroll/periods/{id}/attendance` |
| 2 | System | Checks a code; reads the period, its rows, novedades and totals; names from `partners` |
| 3 | System | `200` with `ETag` (the period's version) |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.attendance` |

**E2: Not found, bad filter** (at Step 2) `RESOURCE_NOT_FOUND`, `QUERY_PARAM_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404`; a filter not a UUID `400` |

#### API Endpoint

`GET /api/v1/payroll/periods/{id}/attendance`: synchronous; not paged; filters `employeeId`, `contractLineId`.

**Counts:** none stored; the totals are sums over the period's rows.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404), `QUERY_PARAM_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-012-01 | The rows, novedades and totals | An imported period with a relief, an absence and a novelty | GET; `employeeId` | `200` | The order; the totals; no salary field; the filter | api |
| TC-PRL-012-02 | The operations head, no permission, another tenant | A user with `payroll.validate` alone; one with `payroll.read` alone; company B's period | GET each | `200`, `403`, `404` | | api |
| TC-PRL-012-03 | The matrix on screen | The operations head | The demo period | The guards by day with their marks | | e2e |

---
