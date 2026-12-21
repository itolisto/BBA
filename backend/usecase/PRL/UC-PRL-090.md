### UC-PRL-090: The salary advances open for a settlement

**Goal:** The preparer sees, for the employees of the month's closing run, each salary advance of T-TRE that is open, with its decision in this run.

**Description:** T-PRL-RUN RUN-4 (2026-12-20; BR-PRL-059; T-TRE's `SalaryAdvances.open`). A read with no lock: for each employee of the run, the advances `SUELDO` confirmed and due by the month's end (number, amount, discount date, the payment's number and method), the decision of this run (`DESCONTAR`, `DIFERIR` with its reason, or none) and the number of another live run that claims it. With no implementation of the seam wired the answer is empty. Designed 2026-12-20.

| Field | Value |
|---|---|
| Primary Actor | Human resources (`payroll.read`) |
| Trigger | The "Descuentos" tab of the run's page |

**Preconditions:** Permission `payroll.read`; the run is an `ORDINARIA` run of a `Q2` or `MES` period.

**Postconditions (Success):** None (a read).

**Rules:** BR-PRL-059

**Prototype:** V338 `PayrollGT` L35155-L35158, L39710.

**Implementation Status:** Built (T-PRL-RUN RUN-4 stage 2, 2026-12-20; the web reads it in stage 3: the "Descuentos del mes" panel shows each employee's advances as discounted, deferred or undecided, and the "Descuentos" dialog decides them; a trigger that says "tab" is this panel, a card of the run's page like the month's entries): `RunDeductionService.openAdvances`, `RunDeductionController` (`listRunSalaryAdvances`); the list holds only the advances confirmed and due by the month's end, and is empty for a run that is not a settlement; TC-PRL-090-01 (`purchasing.pay.RunSalaryAdvanceApiTest`, the real seam), 090-02 and 090-03 (`PayrollConceptsRunApiTest`).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `GET /api/v1/payroll/runs/{id}/salary-advances` |
| 2 | System | Reads the run and its employees (the partner employee ids), calls `SalaryAdvances.open(employeeIds, runId)` |
| 3 | System | `200` with `{items: [{employeeId, code, advances: [{advanceId, number, amount, discountDate, accountId, paymentNumber, decision?, reason?, claimedByRunNumber?}]}]}` |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` |

**E2: Unknown run** (at Step 2) `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404` (another company's run) |

#### Alternative Flows

**A1: No seam wired** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `200` with the employees and no advances |

#### API Endpoint

`GET /api/v1/payroll/runs/{id}/salary-advances`: synchronous, not paged (the run's employees), ordered by employee code then advance number.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-090-01 | The open advances with their decision | A stub with two advances of one employee, one decided | Read | `200` | The advances in order; the decision and its reason on the decided one; `claimedByRunNumber` on a claimed one | api |
| TC-PRL-090-02 | No seam wired | The default | Read | `200` | No advance | api |
| TC-PRL-090-03 | Another company's run; no permission | Two companies | Each | `404`; `403` | Nothing | api |

---
