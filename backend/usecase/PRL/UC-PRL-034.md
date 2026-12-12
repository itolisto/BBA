### UC-PRL-034: The month's IGSS payroll

**Goal:** The file for the IGSS filing of a month.

**Description:** Slice 20g. `month` required: per employee, IGSS number, the base and the worker's and employer's shares of the month's approved runs; `Accept: text/csv` for the filing (its layout a client point).

| Field | Value |
|---|---|
| Primary Actor | Payroll reader (`payroll.read`) |
| Trigger | "Reportes de nómina", "Planilla IGSS" |

**Preconditions:** Permission `payroll.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-TAX-017

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `GET /api/v1/payroll/reports/igss?month=2026-11` |
| 2 | System | `200` |

#### Error Flows

**E1: No permission, no month** (at Step 1) `AUTH_FORBIDDEN`, `QUERY_PARAM_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `400` |

#### API Endpoint

`GET /api/v1/payroll/reports/igss?month=YYYY-MM` (`Accept: text/csv` for the file): synchronous.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-034-01 | The month | Two approved runs of the month | GET | `200` | The totals equal the runs' | api |
| TC-PRL-034-02 | On screen | No approved run | Pick "Planilla del IGSS" | The empty state and the CSV button | | e2e |

---
