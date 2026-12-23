### UC-PRL-127: What a settlement has stored of the deductions and the ISR

**Goal:** The preparer opens an employee's "Descuentos" or "ISR del mes" and finds what was saved there whole: the judicial amount and its court order, the loan and fee overrides with their references, the decisions on the salary advances, and the ISR entry, so that a save never replaces what the person did not see.

**Description:** T-PRL-RUN RUN-4 stage 3 (2026-12-21; BR-PRL-058, BR-PRL-060, BR-PRL-061; the orchestrator's decision after the stage 3 review: UC-PRL-088 and UC-PRL-089 replace the employee's whole row, and without a read a screen that was reloaded would send defaults over a stored override). A read with no lock of the run's `payroll_run_deduction` and `payroll_run_isr_entry` rows, which are kept for the run's life (a row of defaults is a tombstone). The deductions rows carry, as the save answers them, the decisions that T-TRE's seam holds for the employee (one `SalaryAdvances.open` call for all the employees that have a row). An employee with no row is absent from its list. The answer is empty for a run that is not a settlement (not an `ORDINARIA` run of a `Q2` or `MES` period).

| Field | Value |
|---|---|
| Primary Actor | Human resources (`payroll.read`) |
| Trigger | Opening "Descuentos" or "ISR del mes" of an employee on the run's page |

**Preconditions:** Permission `payroll.read`.

**Postconditions (Success):** None (a read).

**Rules:** BR-PRL-058, BR-PRL-060, BR-PRL-061, BR-PRL-059

**Prototype:** None (V338 keeps these values in the browser's state; the server's own read is new).

**Implementation Status:** Built (T-PRL-RUN RUN-4 stage 3, 2026-12-21): `RunDeductionService.readDeductions`, `RunDeductionController` (`listRunDeductions`); TC-PRL-127-01..03 (`PayrollConceptsRunApiTest`, no seam wired) and 127-04 (`purchasing.pay.RunSalaryAdvanceApiTest`, the real seam), the web reads it to start both dialogs (`run-deductions.ts`).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `GET /api/v1/payroll/runs/{id}/deductions` |
| 2 | System | Reads the run (E2) and, for a settlement, its stored deductions rows and ISR entries in employee-code order |
| 3 | System | Asks `SalaryAdvances.open(the partners of the rows, runId)` once and keeps the decided advances of each employee |
| 4 | System | `200` with `{runVersion, deductions: [RunDeductionResponse], isrEntries: [RunIsrEntryResponse]}`: each element is what its `PUT` answers (UC-PRL-088, UC-PRL-089), `employeeId` being the labour file's id, `rowVersion` the stored row's (what the next save sends as `expectedRowVersion`; an employee with none is absent and sends 0), `runVersion` the run's |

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

**A1: Not a settlement, or nothing stored** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `200` with both lists empty and the run's version |

**A2: No seam wired** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `200`; every row carries no decisions |

#### API Endpoint

`GET /api/v1/payroll/runs/{id}/deductions`: synchronous, not paged (the run's employees), ordered by employee code.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-127-01 | A saved row reads back whole | A draft `MES` settlement; two employees; one saved with a judicial amount of Q500.00 and its court order, a loan instalment with its reference, a fee `MONTO` of Q75.00 with its authorisation and a discounted advance; the other with an ISR entry `OPERADOR` of Q120.00 and its reference | Save each, read | `200` | The first row holds each value as saved (amounts in cents, references, the decision); the ISR entry holds the mode, the amount, the reference and `estimated`; each holds `rowVersion` 1; `runVersion` is the run's; the employee with nothing stored is absent | api |
| TC-PRL-127-02 | A save then a second save reads the second | The same | A second save with the judicial amount 0 | `200` | The row holds the second values, not the first; one row per employee | api |
| TC-PRL-127-03 | Another company's run; no permission; an unknown run | Two companies | Each | `404`; `403`; `404` | Nothing read | api |
| TC-PRL-127-04 | The decisions on the advances read back | A discounted advance and a deferred one of an employee, with the real seam | Save the decisions, read | `200` | The row's `advances` hold both decisions with their numbers and the deferral's reason | api |
