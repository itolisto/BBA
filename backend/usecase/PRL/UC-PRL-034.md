### UC-PRL-034: The month's IGSS payroll

**Goal:** The file for the IGSS filing of a month.

**Description:** Slice 20g. `month` required: per employee, IGSS number, the base (the contribution base the runs took, BR-PRL-044 and BR-PRL-045: the salary, absences, relief, overtime, double pay, vacation, commission, extra bonus and productivity incentive, and the incentive bonus only for a file whose `COTIZACION_INCENTIVO` opt-in was in force on the month's end; the list is `PayrollCalculator.CONTRIBUTION_CONCEPTS`, the one the run uses) and the worker's and employer's shares of the month's approved runs; `Accept: text/csv` for the filing (its layout a client point).

**Revision, T-PRL P4 (N-44; built 2026-12-15).** The answer and the CSV's header also carry the company's `employerIgssNumber` from the payroll settings (UC-PRL-041), `null` while unset: the filing names its employer.

**T-PRL-RUN RUN-1 (2026-12-19; V338:Q5).** A reader of posted payroll: the month's IGSS payroll reads `payroll_posted_line`. `payroll_posted_line` is the view of the run lines of a `CERRADA` run (a zero-net one, or one closed before RUN-1) or of a `PAGADA` run reached from it, plus, for every `PAGADO` lot, the lines of its employees taken from their source (the run or the held case); one predicate for what is "posted" (BR-PRL-051). No other behaviour changes.

| Field | Value |
|---|---|
| Primary Actor | Payroll reader (`payroll.read`) |
| Trigger | "Reportes de nómina", "Planilla IGSS" |

**Preconditions:** Permission `payroll.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-TAX-017, BR-PRL-044, BR-PRL-045

**Implementation Status (T-PRL P4):** Built 2026-12-15 (T-PRL P4 stage 2, backend; web built the same day against hand-written models until the snapshot is regenerated, e2e specs written, run green with the whole suite on 2026-12-18 (releases 0.231.9 and 0.231.10)): `employerIgssNumber` in the answer and the CSV (TC-PRL-034-03 in `PayrollContributionApiTest`, tests written, run green by `scripts/verify.sh` on 2026-12-18 (releases 0.231.9 and 0.231.10)).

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
| TC-PRL-034-03 | The employer's number (T-PRL P4) | The number set in the settings; another company with none | GET; CSV | `200` | `employerIgssNumber` in the answer and in the CSV's header; `null` for the other company | api |
| TC-PRL-034-04 | The base is the contribution's (RUN-5; BR-PRL-044, BR-PRL-045) | Four files of one month's approved run: salary Q5,000.00 plain; with a commission and an extra bonus; with those and a productivity incentive; with those, the incentive and the opt-in | GET | `200` | The bases read Q5,000.00, Q6,800.00, Q7,000.00 and Q7,250.00, and each times 4.83 % equals the file's `IGSS_LABORAL` line | api |

---
