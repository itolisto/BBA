### UC-PRL-035: ISR on salaries: a month's total

**Goal:** The ISR withheld on salaries in a month, typed into 14h's SAT payment.

**Description:** Slice 20g (split: the certificate is UC-PRL-044). `month` required: per employee and in total, the ISR the month's approved runs withheld (BR-PRL-028).

**T-PRL-RUN RUN-1 (2026-12-19; V338:Q5).** A reader of posted payroll: the month's ISR total reads `payroll_posted_line`. `payroll_posted_line` is the view of the run lines of a `CERRADA` run (a zero-net one, or one closed before RUN-1) or of a `PAGADA` run reached from it, plus, for every `PAGADO` lot, the lines of its employees taken from their source (the run or the held case); one predicate for what is "posted" (BR-PRL-051). No other behaviour changes.

| Field | Value |
|---|---|
| Primary Actor | Payroll reader (`payroll.read`) |
| Trigger | "Reportes de nómina", "ISR asalariados" |

**Preconditions:** Permission `payroll.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-PRL-016, BR-PRL-028, BR-TAX-012, BR-PRL-061

**Revised by T-PRL-RUN RUN-4 (designed 2026-12-20, not built):** the ISR total takes the typed amount of an employee's ISR entry when there is one.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `GET /api/v1/payroll/reports/isr?month=2026-11` |
| 2 | System | `200` |

#### Error Flows

**E1: No permission, no month** (at Step 1) `AUTH_FORBIDDEN`, `QUERY_PARAM_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `400` |

#### API Endpoint

`GET /api/v1/payroll/reports/isr?month=YYYY-MM`: synchronous.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-035-01 | The month | A `Q2` run with ISR | GET | `200` | The total equals the run's `ISR_SALARIES_WITHHELD` credit | api |

---
