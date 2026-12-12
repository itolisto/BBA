### UC-PRL-033: Salary book of a year

**Goal:** The salary book the Labour Code requires, per employee, to print and export.

**Description:** Slice 20g. `year` required; per employee and run, every concept of the approved runs (BR-PRL-015); the same `GET` with `Accept: text/csv` gives the CSV, audited `report.export`.

| Field | Value |
|---|---|
| Primary Actor | Payroll reader (`payroll.read`) |
| Trigger | "Reportes de nómina", "Libro de salarios" |

**Preconditions:** Permission `payroll.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-PRL-015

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

`GET /api/v1/payroll/reports/salary-book?year=YYYY` (`Accept: text/csv` for the file): synchronous.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-033-01 | The book | Two approved runs | GET; CSV | `200` | Each employee's rows; a voided run left out | api |

---
