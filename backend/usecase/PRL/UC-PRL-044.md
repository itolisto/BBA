### UC-PRL-044: An employee's yearly ISR certificate

**Goal:** The certificate of the ISR withheld from an employee in a year.

**Description:** Slice 20g (split from the list's UC-PRL-035). `employeeId` and `year` required: the year's taxable income, deductions, tax and withholdings (BR-PRL-016); a print view.

| Field | Value |
|---|---|
| Primary Actor | Payroll reader (`payroll.read`) |
| Trigger | The file's page, "Constancia ISR" |

**Preconditions:** Permission `payroll.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-PRL-016

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `GET /api/v1/payroll/reports/isr-certificate?employeeId=…&year=2026` |
| 2 | System | `200` |

#### Error Flows

**E1: No permission, missing parameter, unknown employee** (at Step 1) `AUTH_FORBIDDEN`, `QUERY_PARAM_INVALID`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `400`, `404` |

#### API Endpoint

`GET /api/v1/payroll/reports/isr-certificate?employeeId=&year=`: synchronous.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-044-01 | The certificate | A year's approved runs | GET | `200` | The withholdings sum to the year's | api |
| TC-PRL-044-02 | On screen | | Pick the certificate | Asks for an employee first; no CSV button | | e2e |

---
