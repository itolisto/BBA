### UC-PRL-027: The run payment's bank file

**Goal:** Treasury downloads the file the bank pays the employees from.

**Description:** Slice 20e. For a `PAGADA` run: a CSV of account, account type, name, amount and reference (the run's number), one row per employee with a net above 0; its layout per bank is a client point. Not stored.

| Field | Value |
|---|---|
| Primary Actor | Treasury (`payroll.pay`) |
| Trigger | "Archivo del banco" |

**Preconditions:** Permission `payroll.pay`.

**Postconditions (Success):** Nothing changes; an `audit_event` `payroll_payment.export` (the file holds account numbers).

**Rules:** BR-PRL-033

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `GET /api/v1/payroll/runs/{id}/payment/bank-file` |
| 2 | System | `200` `text/csv` |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` |

**E2: Not paid** (at Step 1) `PRL_RUN_STATUS_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` |

**E3: A detail changed after the payment** (at Step 2) `PRL_BANK_NOT_VERIFIED` (BR-PRL-033)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An employee whose bank details lost their verification since the payment is not paid from a file: `422`, `params.employees` |

#### API Endpoint

`GET /api/v1/payroll/runs/{id}/payment/bank-file`: synchronous; `text/csv`.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404), `PRL_RUN_STATUS_INVALID` (409).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-027-01 | The file | A paid run | GET | `200` | One row per employee; the sum is the net | api |

---
