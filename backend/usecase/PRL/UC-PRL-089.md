### UC-PRL-089: Record an employee's ISR for the month (the rule's figure or the operator's amount)

**Goal:** The preparer states, for one employee of the month's closing run, the ISR the run withholds when the operator, not the rule, sets it.

**Description:** T-PRL-RUN RUN-4 (2026-12-20; V338:Q7, V3-C5; V338 L35124-L35139; BR-PRL-061, BR-PRL-028). A labour file whose `isr_method` is `OPERADOR` needs an entry in every settlement: the operator's amount (0 allowed) with a reference of 3 to 160 characters; an `AUTOMATICO` file may take one too. The run withholds the typed amount; the rule's figure is kept beside it as `estimated`. A run with an `OPERADOR` file and no entry is not submitted. Designed 2026-12-20.

| Field | Value |
|---|---|
| Primary Actor | Human resources (`payroll.prepare`) |
| Trigger | "ISR del mes" on an employee of the draft settlement |

**Preconditions:** Permission `payroll.prepare`; the run is an `ORDINARIA` run of a `Q2` or `MES` period, `BORRADOR`; the employee is one of the run's.

**Postconditions (Success):** The employee's ISR entry is stored with the rule's figure; an `audit_event` `payroll_run.isr_entry`.

**Rules:** BR-PRL-061, BR-PRL-028, BR-PRL-070

**Prototype:** V338 `PayrollGT` L35124-L35139 (the ISR method and the operator's amount).

**Implementation Status:** Built (T-PRL-RUN RUN-4 stage 1, 2026-12-20; stage 3 added the screen: "ISR del mes" on each row of the "Descuentos del mes" panel, `isr-dialog.ts`, which starts from the entry the run stores (UC-PRL-127) or, with none, from the run's ISR line, TC-PRL-089-07 in `web/e2e/payroll.runs.spec.ts`; whoever saves an ISR entry is recorded as a maker of the run, source `ISR`, BR-PRL-053, and can neither approve it nor release a held case of it): `RunDeductionService.saveIsr`, `RunDeductionController`, `RunDeductionChecks`, migration `V20261219062100__prl_run_deductions` (`payroll_run_isr_entry`, its guard); TC-PRL-089-01..06 (the screen, 089-07, is stage 3).

**Implementation Status (GEN-11):** Web 2026-12-22: the conflict step of the errors (`web/projects/areas/payroll/src/conflict/`). Another person's save of the same entry is caught by the entry's own version (`expectedRowVersion` in, `rowVersion` out; `RunDeductionService.rowCheck`; TC-PRL-089-05, 089-08..10).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `PUT /api/v1/payroll/runs/{id}/isr/{employeeId}` with `{mode, amount?, reference?, expectedRowVersion}` and the run's `If-Match` |
| 2 | System | Holds the period and the run `FOR NO KEY UPDATE`; checks the run is a `BORRADOR` settlement and the run's version (E2, E3); then, before anything is written, that the version of the employee's stored entry is `expectedRowVersion`, 0 meaning no entry (E3) |
| 3 | System | `OPERADOR`: the amount (0 to Q1,000,000.00) and the reference (3 to 160 characters) are required (E4); `AUTOMATICO`: the entry stays as a tombstone with no amount (never deleted: its `saved_at` is what the staleness check compares, so a removal after the computation is a change, `PRL_DEDUCTION_CHANGED`) |
| 4 | System | Replaces the employee's entry, keeping the rule's figure of the last computation as `estimated`; raises its version by one (a save that changes nothing keeps it) and moves its `saved_at` after the lock. The run's version does not move |
| 5 | System | Writes the audit event; `200` with the entry, its `rowVersion` (0 when nothing is stored) and the run's version |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` |

**E2: The run is not a draft settlement** (at Step 2) `PRL_RUN_STATUS_INVALID` (BR-PRL-030)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` |

**E3: Stale, unknown** (at Step 2) `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` (the run's `If-Match` is stale, or `expectedRowVersion` is not the stored entry's version, `params.current` that version; nothing written), `428`, `404` |
| 2 | Web | The answer never overwrites by itself (GEN-9, GEN-11, case 2; two versions are sent, the run's `If-Match` and the row's `expectedRowVersion`): the dialog reads the run's stored ISR entries (UC-PRL-127) again and takes both versions from that read. Another employee's save is no conflict; after a recomputation this employee's data did not move: it says so and "Guardar" saves. This employee's data moved: it lists those fields, "Guardado ahora" against "Lo que usted guardará", offers "Usar lo guardado", and only "Sobrescribir" writes over them. A read that fails keeps the old versions |

**E4: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-PRL-061)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400`: a mode unknown; no amount or reference with `OPERADOR`; an amount out of range; a reference outside 3 to 160 characters; `expectedRowVersion` absent (`REQUIRED`) or below 0 |

#### Alternative Flows

**A1: An `AUTOMATICO` file with an entry** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Allowed (`mode` `OPERADOR` for the month on an automatic file); the run withholds the typed amount for that month only |

#### API Endpoint

`PUT /api/v1/payroll/runs/{id}/isr/{employeeId}`: synchronous, `If-Match` the run's version, and `expectedRowVersion` in the body for the employee's entry (`API_CONVENTIONS.md`, section 7). A recomputation that changes `estimated` raises the entry's version too.

**Error codes:** `VALIDATION_FAILED` (400), `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404), `PRL_RUN_STATUS_INVALID` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-089-01 | The operator's ISR | An `OPERADOR` file in a draft settlement | An amount of Q120.00 and a reference | `200`; recompute | The line `ISR` is 12 000; `estimated` holds the rule's figure; one audit event | api |
| TC-PRL-089-02 | An ISR of 0 | The same | Amount 0 with a reference | `200` | The line is absent; no refusal | api |
| TC-PRL-089-03 | An `OPERADOR` file with no entry | The same, no entry | Submit | `422` `PRL_ISR_ENTRY_MISSING` with `params.employees` (UC-PRL-021) | Nothing frozen | api |
| TC-PRL-089-04 | The body | The same | No amount; a reference of 2 characters; an amount of Q1,000,000.01 | `400` | Nothing written | api |
| TC-PRL-089-05 | The run is not a draft; stale | A submitted run; a stale run version; another person's save of the same entry | Each | `409`; `412`; `412` | Row unchanged | api |
| TC-PRL-089-06 | Another company's run; no permission | Two companies | Each | `404`; `403` | Nothing written | api |
| TC-PRL-089-07 | On screen | A draft settlement | "ISR del mes": an amount and a reference | The row shows the typed ISR | | e2e |
| TC-PRL-089-08 | Two saves from one row version | A draft settlement | Two saves with `expectedRowVersion` 0, then two from 1; an unchanged save; a recomputation | `200`, `412` each pair | Nothing written by a refused save; the run's version does not move on a save; the recomputation raises both | api |
| TC-PRL-089-09 | No row version | A draft settlement | A body without `expectedRowVersion`, and with -1 | `400`, `REQUIRED` | Nothing written | api |
| TC-PRL-089-10 | The same employee's entry saved while editing (GEN-11) | The dialog open | Guardar; Sobrescribir | The table with the stored and the typed amount and reference; then saved | Nothing written by the refused press | e2e |

---
