### UC-PRL-019: See a run

**Goal:** The reviewer and the approver check a run whole before acting on it; the closer and the payer see who did what.

**Description:** Slice 20d. The run with each employee's concepts (salary, overtime, double pay, relief, absences, bonus, IGSS, ISR, store deductions, net), the employer's contributions and provisions, the totals, the entry's preview grouped by account and dimensions (BR-PRL-031), the approval round with its steps and the people who acted (preparer, reviewer, approver, closer, each with the time), the reason of the last return (BR-PRL-030), each employee's payment method (read at payment, UC-PRL-026), the entry's number once the run is `CERRADA` (until then the preview), and the flags (salary or file changed since the last approved run, BR-PRL-020; a parameter `PENDIENTE`, BR-PRL-038).

| Field | Value |
|---|---|
| Primary Actor | Finance manager (`payroll.read`) |
| Trigger | Opens a run |

**Preconditions:** Permission `payroll.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-PRL-026, BR-PRL-031, BR-PRL-020, BR-PRL-030, BR-PRL-019

**Implementation Status:** Built (slice 20d, revised by T-PRL P1 on 2026-12-14): the statuses, the reviewer, approver and closer, and the step count and validator of the round. Also built (2026-12-14): `returnReason`, the reason of the last return to draft (the newest rejected round, kept after the run is sent again), and each employee's `paymentMethod` and `chequeNumber`, the run's `payments` with their `transferAmount`, `transferReference` and `cheques`. `PayrollRunService.get`; TC-PRL-019-03, TC-PRL-021-01, TC-PRL-049-01. Web built (T-PRL P1 stage 3, 2026-12-15): the run's page shows the four people with their times (preparer, reviewer, approver, closer), the return reason (a banner on a draft and a line of the people's card), each employee's method and cheque number, the payments' split (transfer and reference, one line per cheque) and the entry's number only from `CERRADA`; its route opens for the holders of `payroll.read` and of a step's permission (treasury pays without reading salaries).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `GET /api/v1/payroll/runs/{id}` |
| 2 | System | `200` with the run and `ETag` |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` |

**E2: Not found** (at Step 1) `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404` |

#### API Endpoint

`GET /api/v1/payroll/runs/{id}`: synchronous.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-019-01 | The run, its preview and flags | A draft run after a raise | GET | `200` | The preview balances; the raise flagged | api |
| TC-PRL-019-02 | Another tenant | Company B's run | GET | `404` | | api |
| TC-PRL-019-03 | The four people and the return (T-PRL P1) | A run returned once, then reviewed, approved and closed by four people | GET | `200` | `reviewedBy`, `approvedBy`, `closedBy` and their times; the last return's reason; the entry's number; each employee's `paymentMethod` | api |

---
