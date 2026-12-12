### UC-PRL-017: Prepare a run

**Goal:** Human resources compute a period's payroll from its validated attendance and novedades, the salaries in force and the law's parameters.

**Description:** Slice 20d (20f adds store deductions, 20h the `AGUINALDO` and `BONO14` kinds). The body names the `periodId`, the `kind` (`ORDINARIA`, `COMPLEMENTARIA` with its adjustment lines and their reason, from 20h `AGUINALDO` and `BONO14`) and the `frequency`. The period must be `VALIDADO` (BR-PRL-030), the preparer not its validator, and at most one live `ORDINARIA` per period and frequency.

**The benefit runs (slice 20h, BR-PRL-036; every accountant point provisional).** An `AGUINALDO` run (body field `aguinaldoPart`: `FULL`, the default, `FIRST_HALF` or `SECOND_HALF`; the halves name `employees`, 1 to 500 objects `{employeeId}`, and the other parts and kinds refuse the field) and a `BONO14` run hang on the period that closes the benefit's year: the one ending on 30 November for the aguinaldo and on 30 June for Bono 14 (`PRL_BENEFIT_PERIOD_INVALID` otherwise). Both periods are closed by the time of the payment, so the PL entry, dated on the period's end, posts today with its date kept (BR-JRN-018); the payment (UC-PRL-026) is dated on or after it. The window is the 365 days ending on the period's end (366 across a 29 February). An employee's aguinaldo is the salary in force at the window's end times the days served over the window; Bono 14 is the average of the salary in force on each day served, times the same proportion, which is the average ordinary salary of the year ending in June; both are rounded half up once, a terminated employee is prorated to the termination date and every active file of the frequency is included. `FULL` pays everyone not yet paid that year (those already paid are skipped, and a second run with nobody left is `PRL_RUN_EMPTY`); `FIRST_HALF` pays half the entitlement (rounded half up) to the employees chosen; `SECOND_HALF` pays the entitlement less what was paid, to employees with a live first half of the same year. The run's lines are per employee: one `AGUINALDO_PAGO` (or `BONO14_PAGO`) line with the whole payment, and, when the employee's provision balance does not cover it, one `PROVISION_AGUINALDO` (or `PROVISION_BONO14`) line for the shortfall, so that the entry debits the provision account for what the provision holds and the expense account for the rest, and credits `SALARIES_PAYABLE` for the payments. The provision balance of an employee is the provision lines of the live approved and paid runs up to the period's end less every live run's payment of the kind; it is read from the lines, never from the ledger's account balance. There is no ISR line in a benefit run: the excess over the exempt part (`AGUINALDO_BONO14_EXENTO_PCT`, BR-TAX-020, BR-TAX-021) feeds the projection of the month's closing ordinary run (BR-PRL-028); a benefit approved after December's closing run is therefore never taxed (a recorded gap, to the accountant). The database keeps the shape (the kind's period end, the part, one live payment per employee, kind and year but the two halves, a second half following a first) and each run's lines agree with their totals as ever; the entitlement's amount and the provision balance are the application's alone. A guard's benefit carries the labour file's project (no split by hours, provisional). Approval, entry, payment, payslips and void are those of an ordinary run (UC-PRL-020..029); a void of a paid run follows UC-PRL-025. Lock order: the period `FOR NO KEY UPDATE`, then the active files of the frequency by id; one set-based read each of attendance, novedades, salaries in force and the `legal_parameter` rows at the period's end. Each employee's earnings, contributions, ISR, provisions and net are computed per BR-PRL-024..029 by one pure function per scheme; a guard's salary lines are split by project from `VerifiedHours`. The run is numbered `NOM` (the year of the period's end) and starts `BORRADOR`; its flags show each employee whose salary or file changed since the last approved run (BR-PRL-020) and each parameter still `PENDIENTE` (BR-PRL-038).

| Field | Value |
|---|---|
| Primary Actor | Human resources (`payroll.prepare`) |
| Trigger | "Preparar planilla" on "Planillas" |

**Preconditions:** Permission `payroll.prepare`.

**Postconditions (Success):** A `payroll_run` `BORRADOR` with its lines; an `audit_event` `payroll_run.create` with its totals.

**Rules:** BR-PRL-024, BR-PRL-025, BR-PRL-026, BR-PRL-027, BR-PRL-028, BR-PRL-029, BR-PRL-030, BR-PRL-034, BR-PRL-036, BR-PRL-038, BR-PRL-001, BR-PRL-002, BR-PRL-003, BR-PRL-004, BR-PRL-005, BR-PRL-006, BR-PRL-007, BR-PRL-008, BR-PRL-009, BR-PRL-010, BR-PRL-011, BR-PRL-012, BR-PRL-013, BR-PRL-014, BR-PRL-018, BR-TAX-002, BR-TAX-012, BR-TAX-017, BR-TAX-018, BR-TAX-019, BR-TAX-020, BR-TAX-021, BR-TAX-022, BR-NUM-002

**Prototype:** "Procesar planilla" (`btProcessPayroll` L12720, `btPayroll` L12658): salary / 30 / 8 per hour, hard-coded overtime, an unexplained "other" deduction; posts nothing. Deliberate: BR-PRL-024..029.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/runs` with `Idempotency-Key` and `{periodId, kind, frequency}` |
| 2 | System | Locks the period and the files; checks the status, the preparer and the live run |
| 3 | System | Reads the inputs and parameters; computes each employee; takes the `NOM` number |
| 4 | System | Inserts the run and its lines; writes the audit event |
| 5 | System | `201` with the run (UC-PRL-019's shape) |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.prepare` |

**E2: Invalid body** (at Step 1) `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A field missing or outside its values; adjustment lines on an `ORDINARIA`, or none on a `COMPLEMENTARIA`. `400` |

**E3: A live run exists** (at Step 2) `PRL_RUN_EXISTS` (BR-PRL-030)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409`, `params.run` |

**E4: Not validated** (at Step 2) `PRL_NOVELTIES_NOT_VALIDATED` (BR-PRL-030)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409`, `params.status` |

**E5: The validator prepares** (at Step 2) `PRL_PREPARER_IS_VALIDATOR` (BR-PRL-030)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` |

**E6: A parameter missing** (at Step 3) `PRL_LEGAL_PARAMETER_MISSING` (BR-PRL-038)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422`, `params.key`, `params.date` |

**E8: A benefit run on another period** (at Step 2) `PRL_BENEFIT_PERIOD_INVALID` (BR-PRL-036)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An `AGUINALDO` run on a period that does not end on 30 November, or a `BONO14` run on one that does not end on 30 June. `422`, `params.expected` (`MM-DD`) |

**E9: A chosen employee cannot be paid the half** (at Step 3) `PRL_BENEFIT_EMPLOYEE_INVALID` (BR-PRL-036)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An employee of `employees` is already paid (`ALREADY_PAID`), has no live first half of the year for the second half (`NO_FIRST_HALF`) or has nothing left to pay (`NOTHING_DUE`). `409`, `params.employee`, `params.code`, `params.reason`. An id that is no active labour file of the frequency is `400 VALIDATION_FAILED` on `employees[i].employeeId` (`REFERENCE_NOT_FOUND`) |

#### Alternative Flows

**E7: Nothing to pay** (at Step 3) `PRL_RUN_EMPTY` (BR-PRL-024)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The period has no active labour file of the frequency employed in it (or, for a `COMPLEMENTARIA` run, the adjustments name none). `422`; nothing is written. Built in slice 20d, taken under the standing decision of 2026-12-11 |

**A1: The same request again** (at Step 1): the stored answer.

**A2: An employee ended within the period** (at Step 3): paid up to the termination date.

#### API Endpoint

`POST /api/v1/payroll/runs`: synchronous. **`Idempotency-Key` required.**

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `PRL_RUN_EXISTS` (409), `PRL_NOVELTIES_NOT_VALIDATED` (409), `PRL_PREPARER_IS_VALIDATOR` (403), `PRL_LEGAL_PARAMETER_MISSING` (422), `PRL_RUN_EMPTY` (422), `PRL_BENEFIT_PERIOD_INVALID` (422), `PRL_BENEFIT_EMPLOYEE_INVALID` (409), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-017-01 | A guard's and an administrator's run | A validated period with shifts past 12 hours, a relief, a holiday and an absence; a fixed salary with overtime | Prepare | `201` | Each concept as the hand-worked case (BR-PRL-024..029); `NOM` number; flags | api |
| TC-PRL-017-02 | Refused | An open period; a live run; the validator preparing; a 2027 period | Prepare each | `409`, `409`, `403`, `422` | | api |
| TC-PRL-017-03 | On screen | Human resources; a validated demo period | "Preparar planilla" | The run in draft | | e2e |
| TC-PRL-017-04 | The lines of "Por atender" | A period with novedades to validate; a run awaiting approval | Read "Por atender" as the validator, as the preparer and as the approver | The validator sees the novedades, the approver sees the run, the preparer sees neither | | api |
| TC-PRL-017-05 | The aguinaldo's and Bono 14's arithmetic | Salary histories over a 365-day and a 366-day window | Compute the entitlements, the halves and the shortfall | The hand-worked amounts (a whole year, a part year, a raised salary, half rounded half up, the provision shortfall) | | unit |
| TC-PRL-017-06 | A full aguinaldo, approved, posted, paid and voided, also when its month has closed (its entry posts today with its date kept) | A closed 30 November period and an employee with an accrued provision | Prepare `AGUINALDO`, approve, pay; void another | The payment line and the shortfall line; the preview balanced; the PL entry debits the provision for its balance and the expense for the rest; the void frees the employee; the preparer is refused its void | | api |
| TC-PRL-017-07 | The halves | Two employees, one chosen | `FIRST_HALF` then `SECOND_HALF` for the employee chosen | Half then the rest; a second half without a first, a paid employee, an unknown id refused (`PRL_BENEFIT_EMPLOYEE_INVALID`, `400`) | | api |
| TC-PRL-017-08 | Bono 14 | A June period | Prepare `BONO14`; prepare either benefit on another month | The average-salary payment; `PRL_BENEFIT_PERIOD_INVALID` with `expected` `06-30` or `11-30` | | api |
| TC-PRL-017-09 | The database's shape | Owner SQL | Break each guard: a kind with the wrong period end or part, a part changed, a second live payment of the year, a second half without a first, a provision line above its payment | Each refused | | api |
| TC-PRL-017-10 | On screen | Human resources; a validated 30 November period | "Preparar planilla", kind "Aguinaldo" | The part offered, the run in draft | | e2e |

---
