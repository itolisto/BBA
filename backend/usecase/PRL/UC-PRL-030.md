### UC-PRL-030: Record a month's IGSS (with INTECAP) or IRTRA payment

**Goal:** Treasury pays what a month's approved runs owe the IGSS or the IRTRA.

**Description:** Slice 20g (built 2026-12-12). **Revised by T-PRL P1 (built 2026-12-14; BR-PRL-035 as revised): wherever this use case and UC-PRL-031, 032, 042 say a month's "approved" runs, the runs that count are the closed ones (`CERRADA` or `PAGADA`), and a run's close, not its approval, waits while a payment covers its month (`PRL_RUN_CONTRIBUTIONS_PAID`, UC-PRL-049 E4; TC-PRL-032-03 reads "close").** `kind` (`IGSS`, `IRTRA`), `month` (`YYYY-MM`), `bankAccountId` and `date` (not before the end of the last period of the month's runs); the amount is what the month's approved runs owe of the kind, never typed (the worker's, the employer's and INTECAP's concepts for `IGSS`, IRTRA's for `IRTRA`, the run lines' own amounts); one live per kind and month. Numbered `PCS` (BR-NUM-002, conflict #29); there is no approval round (list decision 8, kept as built and confirmed by the user on 2026-12-12): it posts one EG entry when recorded, each share debiting its liability role (`IGSS_EMPLOYEE_PAYABLE`, `IGSS_EMPLOYER_PAYABLE` with INTECAP, `IRTRA_PAYABLE`) per branch, cost centre and business line of the run lines, the bank credited. No bank reference is kept (a payment to the IGSS is an `E.G.` by number). Its due date, the 20th of the next month, is shown and blocks nothing.

**T-PRL-RUN RUN-1 (2026-12-19; V338:Q5).** What a month owes counts `payroll_posted_line`: the lines of every `PAGADO` lot of the month's runs and of a `CERRADA` run, since a run's lines are posted by its lots' payments (BR-PRL-031). The payment is **refused while a run of the month has an unpaid lot or an open held case** (`PRL_CONTRIBUTION_RUNS_PENDING`, `params.runs`): what it owes is not yet posted. Conversely, while a payment is live a lot of a run of its month that holds the kind's concepts is not paid (`PRL_RUN_CONTRIBUTIONS_PAID`, UC-PRL-026).

| Field | Value |
|---|---|
| Primary Actor | Treasury (`payroll.pay`) |
| Trigger | "Registrar pago de cuotas" |

**Preconditions:** Permission `payroll.pay`.

**Postconditions (Success):** A `payroll_contribution_payment` `PAGADO` with its entry EG posted; an `audit_event` `payroll_contribution.create`.

**Rules:** BR-PRL-035, BR-NUM-002, BR-TAX-017, BR-TAX-019

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/contribution-payments` with `Idempotency-Key` |
| 2 | System | Locks the month's periods, then the bank account; computes what is due; checks no live payment; takes the `PCS` number; posts the entry; inserts the payment |
| 3 | System | `201` |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` |

**E2: Invalid body** (at Step 1) `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` |

**E3: Nothing due** (at Step 2) `PRL_CONTRIBUTION_NOTHING_DUE` (BR-PRL-035)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` |

**E4: A live payment exists** (at Step 2) `PRL_CONTRIBUTION_EXISTS` (BR-PRL-035)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409`, `params.payment` |

**E5: Lots or cases pending** (at Step 2) `PRL_CONTRIBUTION_RUNS_PENDING` (BR-PRL-035)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A run of the month has a lot `POR_PAGAR` or a held case not `RESUELTA`: `409`, `params.runs` (their numbers, at most 100); nothing written |

#### API Endpoint

`POST /api/v1/payroll/contribution-payments`: synchronous. **`Idempotency-Key` required.**

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `PRL_CONTRIBUTION_NOTHING_DUE` (422), `PRL_CONTRIBUTION_EXISTS` (409), `PRL_CONTRIBUTION_RUNS_PENDING` (409), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-030-01 | Recorded | A month's approved runs | IGSS | `201` | The worker's and employer's shares with INTECAP; its EG entry posted on the liabilities and the bank | api |
| TC-PRL-030-02 | Twice, nothing due | A live payment; a month with no run | Record each | `409`, `422` | | api |
| TC-PRL-030-03 | The database's guards | Owner SQL | Each clause of the guard and of the agreement broken | Refused | Amount, date, bank, status, immutables, void by recorder, shares per account and dimension, the entry's shape, the journal's side | api |
| TC-PRL-030-04 | Pending lots refuse the payment (RUN-1) | A run of the month with an unpaid lot; with an open case | Record the IGSS payment | `409` | `PRL_CONTRIBUTION_RUNS_PENDING` with `params.runs`; once the lots are paid and the cases resolved it succeeds for what the lots posted | api |
| TC-PRL-032-02 | A run of a paid month | A live payment | Void the run, or set it `ANULADA` | `409` `PRL_RUN_CONTRIBUTIONS_PAID`, and the trigger refuses | | api |
| TC-PRL-032-03 | A second run, approval | A live IRTRA payment | Approve a run holding IRTRA lines | `409` `PRL_RUN_CONTRIBUTIONS_PAID` | The payment voided, it approves | api |

---

> UC-PRL-045 (approve a contribution payment) and UC-PRL-046 (reject it) were retired on 2026-12-12 when slice 20g was built: a contribution payment has no approval round (list decision 8, BR-PRL-035), so it posts when recorded (UC-PRL-030) and the approval subject `PAYROLL_CONTRIBUTION` was never registered. The ids are kept and never reused.

---
