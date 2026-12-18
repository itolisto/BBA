### UC-PRL-017: Prepare a run

**Goal:** Human resources compute a period's payroll from its validated attendance and novedades, the salaries in force and the law's parameters.

**Description:** Slice 20d (20f's store deductions were removed by V270 slice A3, 2026-12-15: a run deducts nothing from the store credit, which the monthly batch collects, BR-SAL-048; 20h adds the `AGUINALDO` and `BONO14` kinds). The body names the `periodId`, the `kind` (`ORDINARIA`, `COMPLEMENTARIA` with its adjustment lines and their reason, from 20h `AGUINALDO` and `BONO14`, from T-PRL P2 `ANTICIPO`) and the `frequency` (`QUINCENAL`, `MENSUAL`, from P2 `MENSUAL_ANTICIPO`). The period must be `VALIDADO` (BR-PRL-030; an `ANTICIPO`'s `Q1` period excepted, P2), the preparer not its validator, and at most one live `ORDINARIA` per period and frequency.

**The benefit runs (slice 20h, BR-PRL-036; every accountant point provisional).** An `AGUINALDO` run (body field `aguinaldoPart`: `FULL`, the default, `FIRST_HALF` or `SECOND_HALF`; the halves name `employees`, 1 to 500 objects `{employeeId}`, and the other parts and kinds refuse the field) and a `BONO14` run hang on the period that closes the benefit's year: the one ending on 30 November for the aguinaldo and on 30 June for Bono 14 (`PRL_BENEFIT_PERIOD_INVALID` otherwise). Both periods are closed by the time of the payment, so the PL entry, dated on the period's end, posts today with its date kept (BR-JRN-018); the payment (UC-PRL-026) is dated on or after it. The window is the 365 days ending on the period's end (366 across a 29 February). An employee's aguinaldo is the salary in force at the window's end times the days served over the window; Bono 14 is the average of the salary in force on each day served, times the same proportion, which is the average ordinary salary of the year ending in June; both are rounded half up once, a terminated employee is prorated to the termination date and every active file of the frequency is included. `FULL` pays everyone not yet paid that year (those already paid are skipped, and a second run with nobody left is `PRL_RUN_EMPTY`); `FIRST_HALF` pays half the entitlement (rounded half up) to the employees chosen; `SECOND_HALF` pays the entitlement less what was paid, to employees with a live first half of the same year. The run's lines are per employee: one `AGUINALDO_PAGO` (or `BONO14_PAGO`) line with the whole payment, and, when the employee's provision balance does not cover it, one `PROVISION_AGUINALDO` (or `PROVISION_BONO14`) line for the shortfall, so that the entry debits the provision account for what the provision holds and the expense account for the rest, and credits `SALARIES_PAYABLE` for the payments. The provision balance of an employee is the provision lines of the live approved and paid runs up to the period's end less every live run's payment of the kind; it is read from the lines, never from the ledger's account balance. There is no ISR line in a benefit run: the excess over the exempt part (`AGUINALDO_BONO14_EXENTO_PCT`, BR-TAX-020, BR-TAX-021) feeds the projection of the month's closing ordinary run (BR-PRL-028); a benefit approved after December's closing run is therefore never taxed (a recorded gap, to the accountant). The database keeps the shape (the kind's period end, the part, one live payment per employee, kind and year but the two halves, a second half following a first) and each run's lines agree with their totals as ever; the entitlement's amount and the provision balance are the application's alone. A guard's benefit carries the labour file's project (no split by hours, provisional). Approval, entry, payment, payslips and void are those of an ordinary run (UC-PRL-020..029); a void of a paid run follows UC-PRL-025. Lock order: the period `FOR NO KEY UPDATE`, then the active files of the frequency by id; one set-based read each of attendance, novedades, salaries in force and the `legal_parameter` rows at the period's end. Each employee's earnings, contributions, ISR, provisions and net are computed per BR-PRL-024..029 by one pure function per scheme; a guard's salary lines are split by project from `VerifiedHours`. The run is numbered `NOM` (the year of the period's end) and starts `BORRADOR`; its flags show each employee whose salary or file changed since the last approved run (BR-PRL-020) and each parameter still `PENDIENTE` (BR-PRL-038).

**The fortnight advance and its settlement (T-PRL P2, R-44, N-36; built 2026-12-14; BR-PRL-021, BR-PRL-003, BR-PRL-026).** A file of the frequency `MENSUAL_ANTICIPO` (a `SALARIO_FIJO` file only, UC-PRL-003) is paid in two runs. *The advance:* a run of kind `ANTICIPO` on the month's `Q1` period, frequency `MENSUAL_ANTICIPO`, which needs no `VALIDADO` period because it reads no novelty (and has no validator to bar the preparer). It has one line `ANTICIPO` (an earning) for each file of the frequency active on the 15th, of ⌊the monthly salary in force on the 15th ÷ 2⌋ cents; a file hired after the 15th, or ended before it, gets none; there is no IGSS, ISR, bonus, provision or deduction, and the run holds no entry of its own (its EG is its payment's, UC-PRL-026). With no such file the answer is `PRL_RUN_EMPTY`. One live `ORDINARIA` or `ANTICIPO` run per period and frequency. It goes through UC-PRL-021, 048, 022 and 023 as every run does, and ends at `APROBADA`: it is never `CERRADA`, and is paid from there. *The settlement:* the `ORDINARIA` run of the frequency `MENSUAL_ANTICIPO` on the month's `MES` period (a `Q1` or a `Q2` period takes no `ORDINARIA` of this frequency), computed as a `MENSUAL` file on the whole month: earnings, the Q250 bonus whole (BR-PRL-003, BR-TAX-022), IGSS, ISR (BR-PRL-028: the month's closing run) and provisions on the whole month. Each file whose advance was paid has one more line `ANTICIPO_APLICADO`: a positive **deduction** inside `deductions`, equal to the advance actually paid, so that net = gross − deductions holds and the gross, the IGSS and ISR bases and the salary book are untouched. The settlement is prepared only once the month's live advance is `PAGADA` (E12); a month with no live advance (none prepared, or each voided or discarded) settles whole, with no `ANTICIPO_APLICADO` line; a file hired after the 15th has no advance and settles whole. A net negative is refused, naming the employees (E10, BR-PRL-026). Lock order for a settlement: the period, then the month's `ANTICIPO` run `FOR SHARE`, then the files.

**Provisions at exact fractions (T-PRL P2, R-45, provisional on a-71; BR-PRL-029).** Per employee, rounded half up to the cent from the exact value: aguinaldo and Bono 14 at the ordinary pay ÷ 12 each, vacation at the wage ÷ 24, severance at the wage ÷ 12 + the ordinary pay ÷ 72, with the ordinary pay `SALARIO` + `AUSENCIA` + `RELEVO_ORDINARIO` + `VACACION` (and, from slice P3, `COMISION` and `BONO_EXTRA`) and the wage that plus `HORAS_EXTRA` + `HORAS_DOBLES`. The four `*_bp` rates of `payroll_settings` are no longer read (UC-PRL-001, UC-PRL-041); their columns stay in the table. A salary of Q5,000.00 provisions 416.67 (aguinaldo), 416.67 (Bono 14), 486.11 (severance) and 208.33 (vacation). An `ANTICIPO` provisions nothing.

**One PL, dated at the period's end, balanced per business line and cost centre (T-PRL P2, N-45; BR-PRL-031, BR-PRL-041).** The run's PL holds what V270 posts as its NOM and PROV entries, dated on the period's end (not V270's fixed 30th), and the settlement's credits to `PAYROLL_ADVANCES` for the advance netted. Each file needs a cost centre and a business line: one without either refuses the run (E11), and the preview (UC-PRL-019) and the close (UC-PRL-049) group the lines by the pair, each of which nets to 0. A `Q1` period with no `QUINCENAL` file active is exempt from the validation check of the month's close (BR-PRL-037).

**Pay concepts, loans, fees and staff documents (T-PRL P3; N-37, N-38, N-40, R-37, R-38, R-43; built 2026-12-15; BR-PRL-042..047).** The run reads, set-based and without locking them (the close locks the loans, UC-PRL-049), what the approved pay changes wrote (UC-PRL-053) and the approved staff documents (UC-PRL-058). Salaries are read as before (BR-PRL-025: UC-PRL-053 writes the same `payroll_salary` rows, a 16th date splitting the month as that rule does for any salary row).
- *Concepts* (`payroll_pay_concept`, BR-PRL-043). Only the run that closes the month pays them: the `Q2` run of a `QUINCENAL` file, the `MES` run of a `MENSUAL` file, the settlement of a `MENSUAL_ANTICIPO` file; never an `ANTICIPO`, an `AGUINALDO`, a `BONO14` run or a `COMPLEMENTARIA` run's adjustments. One earning line for each of `COMISION`, `BONO_EXTRA` and `INCENTIVO_PRODUCTIVIDAD` in force on the period's end with an amount above 0, paid whole with no proration for a partial month. For a monthly file whose concept took effect on the 16th of that month the line is half a month each side on the ÷ 30 basis, the old value × 15 ÷ 30 plus the new one × 15 ÷ 30, rounded half up to the cent; a `QUINCENAL` file pays the value in force on the period's end whole. The lines are `COMISION`, `BONO_EXTRA` and `INCENTIVO_PRODUCTIVIDAD`; the commission is paid to `PAYROLL_COMMISSIONS` and the others to `PAYROLL_INCENTIVE_BONUS` (BR-PRL-031).
- *Contribution base* (BR-PRL-044, BR-PRL-045). The commission and the extra bonus join the base of IGSS laboral, the employer's IGSS, INTECAP and IRTRA (BR-PRL-027) for every employee. The incentive bonus (BR-PRL-003) and the productivity incentive join it only when the employee's `COTIZACION_INCENTIVO` in force on the period's end is on; the default is off, and BR-PRL-002's text and conflict #39 stand.
- *ISR and provisions* (BR-PRL-028, BR-PRL-029; provisional on a-72 and a-71). The commission and the extra bonus are taxable income of the month and of the months the projection counts; the productivity incentive and the incentive bonus are outside it. The commission and the extra bonus are ordinary pay in the provisions; the productivity incentive is not.
- *Deductions* (BR-PRL-046). In the same closing run two deductions inside `deductions`, as `ANTICIPO_APLICADO` is, so that net = gross − deductions and neither the gross, the bases nor the salary book change by them: `PRESTAMO_ABONO`, the instalment of the employee's `ACTIVO` loan capped at its balance, and `CUOTA_ASOCIACION`, the fee in force on the period's end. The net negative with the loan and the fee included refuses the run (E10). Preparing and recomputing lower no balance: the close does (UC-PRL-049) and a void restores it (UC-PRL-025).
- *Staff documents* (BR-PRL-047, BR-PRL-005). The days of each `APROBADO` `AUSENCIA_SIN_GOCE` or `SUSPENSION` inside the period (the calendar days where its span and the period overlap, in thousandths) are added to the employee's `AUSENCIA_DIAS` in memory, whatever the novelty row holds, and valued at the monthly salary ÷ 30 × days (BR-PRL-005); no `payroll_novelty` row is written, so the period's frozen novedades are not touched. Absence days from novedades and from documents add up and are never reconciled: a day in both is deducted twice, which human resources avoid by recording it once (a net that the deductions take below 0 is refused, E10). `CONTRATO` and `PERMISO_CON_GOCE` change nothing.
- *Not read here*: a pending change or document (the run is not submitted while one is pending, UC-PRL-021, E5; its preparation reads the previous value, so a draft may be prepared before the decision) and V270's overtime hours as a pay change (L33677), which stay novedades (UC-PRL-014).

**Benefit accounts and the 20h run (T-PRL P4, N-41; built 2026-12-15; provisional, money: the advisor reviews before the merge).** A run of kind `AGUINALDO` or `BONO14` now draws on the employee's account (BR-PRL-048) and nets the cash applications already paid (BR-PRL-050, BR-PRL-036). **(a) The netting.** For each employee the run pays, a `FULL` or `SECOND_HALF` run reads the employee's `PAGADA` applications of the run's benefit and of the cycle that ends at the period's end (1 December to 30 November; 1 July to 30 June) whose `netted_run_id` is null, `FOR SHARE` in id order after the files (the lock lasts the preparation: the close reads them again, UC-PRL-049); their sum is A. The employee's lines are `AGUINALDO_PAGO` (or `BONO14_PAGO`) for the statutory amount S as before, and, when A is above 0, one `APLICACION_NETEADA` line of -A (a deduction line; the run line's concept check gains it with the use case's migration), so the employee is paid S - A. A `FIRST_HALF` run nets nothing: the applications wait for the part that completes the payment. A net below 0 (A above S) refuses the run with `PRL_NET_NEGATIVE` naming the employees, nothing written: the applications are voided (UC-PRL-072) or the employee left out of a half run. **(b) The provision held includes the opening.** The provision balance of an employee is the approved openings of the benefit (cycles on or before the run's) plus the provision lines of the live approved and paid runs up to the period's end, less every live run's payment of the kind, **ignoring the applications** (their ledger debits already left the provision, so they do not change what the provision still holds for the run); the shortfall line is S less that balance, when positive, as before. The entry debits the provision account S - shortfall - A, the expense role the shortfall and credits `SALARIES_PAYABLE` S - A (BR-PRL-031); the excess over the exemption stays computed on S (BR-PRL-028, BR-PRL-036). **(c) A recompute re-reads** the applications (UC-PRL-020). The payslip (UC-PRL-028) and the run's page (UC-PRL-019) show the new line. No IGSS and no ISR line comes from the applications.

| Field | Value |
|---|---|
| Primary Actor | Human resources (`payroll.prepare`) |
| Trigger | "Preparar planilla" on "Planillas" |

**Preconditions:** Permission `payroll.prepare`.

**Postconditions (Success):** A `payroll_run` `BORRADOR` with its lines; an `audit_event` `payroll_run.create` with its totals.

**Rules:** BR-PRL-042, BR-PRL-043, BR-PRL-044, BR-PRL-045, BR-PRL-046, BR-PRL-047, BR-PRL-021, BR-PRL-031, BR-PRL-041, BR-PRL-024, BR-PRL-025, BR-PRL-026, BR-PRL-027, BR-PRL-028, BR-PRL-029, BR-PRL-030, BR-PRL-036, BR-PRL-038, BR-PRL-001, BR-PRL-002, BR-PRL-003, BR-PRL-004, BR-PRL-005, BR-PRL-006, BR-PRL-007, BR-PRL-008, BR-PRL-009, BR-PRL-010, BR-PRL-011, BR-PRL-012, BR-PRL-013, BR-PRL-014, BR-PRL-018, BR-TAX-002, BR-TAX-012, BR-TAX-017, BR-TAX-018, BR-TAX-019, BR-TAX-020, BR-TAX-021, BR-TAX-022, BR-NUM-002, BR-PRL-048, BR-PRL-050

**Implementation Status:** Revised, backend built 2026-12-15 (T-PRL P3 code stage; web built 2026-12-15 and 2026-12-18: the run's page lists the new lines through its concept labels and, since V270 parity, the loan's balance before the instalment (UC-PRL-019, TC-PRL-019-06); `PayrollRunComputation`, `PayrollCalculator`; TC-PRL-017-21 to -25 in `PayrollConceptsRunApiTest`). As built before it: Backend built 2026-12-14 (T-PRL P2; web built 2026-12-15, stage 3: "Preparar planilla" offers the kind "Anticipo quincenal" on a first fortnight in any state, and for an ordinary run of a month the frequency "Mensual con anticipo quincenal" for the settlement; `PRL_ADVANCE_UNPAID`, `PRL_NET_NEGATIVE` (naming the files) and `PRL_EMPLOYEE_DIMENSION_MISSING` are said in the dialog; the file's dialog hints that both dimensions are needed to be paid; TC-PRL-017-18, -19 and -20 on screen, the exact fractions of a Q10,000.00 salary asserted on the run's lines): the `ANTICIPO` run on a `Q1` (`Computation.advance`: one `ANTICIPO` line, ⌊salary in force on the 15th ÷ 2⌋, for each `MENSUAL_ANTICIPO` file active that day; no novelty, `validated_by/at` null, no entry), the settlement (`ORDINARIA`, `MENSUAL_ANTICIPO`, `MES`: `advance_run_id` set to the month's `PAGADA` advance, one `ANTICIPO_APLICADO` line for each advanced file, none live settles whole; an advanced file whose frequency changed since is still computed, to be netted), the provisions at exact fractions (`PayrollCalculator.provisions`; the four rates are ignored), `PRL_NET_NEGATIVE`, `PRL_ADVANCE_UNPAID`, `PRL_EMPLOYEE_DIMENSION_MISSING` (every run kind, at preparation, recompute and close) and the per-pair check before `Postings.post` (`PayrollRunEntry.checkPairs`; slice 20f's store receivable credits, which the check counted on their file's pair under conflict #42 option (a), no longer exist since slice A3). The rest built as the module's status table says. **Lock order** (a settlement's create, recompute, submit, review, approve, close and void): the period `FOR NO KEY UPDATE`, then the month's `ANTICIPO` run `FOR SHARE`, then the run's own rows (`PayrollRunService.lockRun`); the void of an advance's payment takes P1's order (period, run, entry, payment) and then reads the live settlement `FOR SHARE`, never the settlement before the advance. `PayrollRunService`, `PayrollRunComputation`; TC-PRL-017-11 to -17 (`PayrollAdvanceApiTest`, `PayrollCalculatorTest`, `PayrollRunEntryTest`); -18 is the web's.

**Implementation Status (T-PRL P4):** Built 2026-12-15 (T-PRL P4 stage 2, backend; web built the same day against hand-written models until the snapshot is regenerated, e2e specs written, run green with the whole suite on 2026-12-18 (releases 0.231.9 and 0.231.10)): the netting, the opening in the provision held, `APLICACION_NETEADA` (`PayrollRunComputation`, `BenefitRunReads`, `PayrollRunEntry`; TC-PRL-017-26 to -28 in `PayrollRunApiTest`, tests written, run green by `scripts/verify.sh` on 2026-12-18 (releases 0.231.9 and 0.231.10); the line is counted in the run's gross, a negative earning, and the entry debits the benefit's provision role with it). TC-PRL-017-10 (the e2e on the aguinaldo) also shows an application netted; the api cases are TC-PRL-017-26 to -28 (TC-PRL-017-10 already existed as the aguinaldo's screen case, so the new arithmetic is not numbered 10).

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
| 1 | System | A field missing or outside its values; adjustment lines on an `ORDINARIA`, or none on a `COMPLEMENTARIA`; from P2 an `ANTICIPO` of a frequency other than `MENSUAL_ANTICIPO` or on a period that is not a `Q1`, or an `ORDINARIA` of `MENSUAL_ANTICIPO` on a period that is not a `MES` (`NOT_ALLOWED_VALUE` on `kind`, `frequency` or `periodId`; the guard of `payroll_run` restates the tie of the frequency and the period kind). `400` |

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

**E10: A negative net** (at Step 3) `PRL_NET_NEGATIVE` (BR-PRL-026; for a benefit run, BR-PRL-036)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The earnings less IGSS, ISR, the advance netted, the loan's instalment and the association fee (T-PRL P3) leave an employee below 0: `422`, `params.employees` (their codes); nothing is written (T-PRL P2) |
| 2 | System | Benefit run (T-PRL P4, BR-PRL-036): an employee's `APLICACION_NETEADA` is above the amount the run pays (`FULL`, `SECOND_HALF`), or, for a `FIRST_HALF`, the employee's unnetted `PAGADA` applications of the cycle are above what the second half could still net (the statutory amount less this first half, provisional 2026-12-18): `422`, `params.employees` (their codes); nothing is written |

**E11: A file without its dimensions** (at Step 3) `PRL_EMPLOYEE_DIMENSION_MISSING` (BR-PRL-041)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A file of the run has no cost centre or no business line: `422`, `params.employees` (their codes); nothing is written (T-PRL P2, N-45) |

**E12: The advance is not paid** (at Step 2) `PRL_ADVANCE_UNPAID` (BR-PRL-021)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A `MENSUAL_ANTICIPO` settlement while the month's live `ANTICIPO` run is not `PAGADA`: `409`, `params.run` (the advance's id), `params.status` (T-PRL P2) |

#### Alternative Flows

**E7: Nothing to pay** (at Step 3) `PRL_RUN_EMPTY` (BR-PRL-024)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The period has no active labour file of the frequency employed in it (or, for a `COMPLEMENTARIA` run, the adjustments name none). `422`; nothing is written. Built in slice 20d, taken under the standing decision of 2026-12-11 |

**A1: The same request again** (at Step 1): the stored answer.

**A2: An employee ended within the period** (at Step 3): paid up to the termination date.

**A3: A month with no live advance** (at Step 2): a `MENSUAL_ANTICIPO` settlement with no live `ANTICIPO` run on the month's `Q1` goes through and pays the whole month (BR-PRL-021, taken provisionally).

#### API Endpoint

`POST /api/v1/payroll/runs`: synchronous. **`Idempotency-Key` required.**

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `PRL_RUN_EXISTS` (409), `PRL_NOVELTIES_NOT_VALIDATED` (409), `PRL_PREPARER_IS_VALIDATOR` (403), `PRL_LEGAL_PARAMETER_MISSING` (422), `PRL_RUN_EMPTY` (422), `PRL_BENEFIT_PERIOD_INVALID` (422), `PRL_BENEFIT_EMPLOYEE_INVALID` (409), `PRL_NET_NEGATIVE` (422), `PRL_EMPLOYEE_DIMENSION_MISSING` (422), `PRL_ADVANCE_UNPAID` (409), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409).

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
| TC-PRL-017-11 | The advance (T-PRL P2) | `MENSUAL_ANTICIPO` files: one hired before the 15th at a salary of Q5,000.01, one hired on the 16th, one ended on the 10th, one whose salary rose on the 16th; the `Q1` period `ABIERTO` | Prepare `ANTICIPO` on `Q1` | `201` | One `ANTICIPO` line for the first file, 250000 cents (⌊500001 ÷ 2⌋), and one for the fourth at its old salary's half; none for the other two; no deduction, bonus, provision or contribution; the run holds no entry; no `VALIDADO` period needed; a second live `ANTICIPO` of the period is `PRL_RUN_EXISTS` | api |
| TC-PRL-017-12 | The settlement (T-PRL P2) | The advance of TC-017-11 `PAGADA`; the `MES` period `VALIDADO` | Prepare the settlement (`ORDINARIA`, `MENSUAL_ANTICIPO`) | `201` | The month's earnings, the bonus whole, IGSS and ISR on the whole month; `ANTICIPO_APLICADO` equal to the advance paid, inside `deductions`; net = gross − deductions; gross, IGSS and ISR as without the advance; a file with no advance and a month whose advance was voided settle whole; the preview credits `PAYROLL_ADVANCES` with the sum netted | api |
| TC-PRL-017-13 | The settlement waits for the advance (T-PRL P2) | An `ANTICIPO` run `APROBADA` and unpaid | Prepare the settlement; pay the advance; prepare again | `409`, then `201` | `PRL_ADVANCE_UNPAID` with `params.run` and `params.status`; nothing written by the first | api |
| TC-PRL-017-14 | A negative net (T-PRL P2) | A `MENSUAL_ANTICIPO` file with so many absences that the earnings less IGSS, ISR and the advance are below 0; another file in order | Prepare the settlement | `422` | `PRL_NET_NEGATIVE` with `params.employees` naming the first only; no run written | api |
| TC-PRL-017-15 | The provisions at exact fractions (T-PRL P2) | A salary of Q5,000.00 with no overtime; a file with overtime and double pay; a salary whose fraction ends in a half cent | Compute the provisions | | 416.67 (aguinaldo), 416.67 (Bono 14), 486.11 (severance) and 208.33 (vacation); with overtime, aguinaldo and Bono 14 on the ordinary pay only, vacation and severance on the wage; the half cent rounded up; the `*_bp` rates ignored | unit |
| TC-PRL-017-16 | The per-dimension check (T-PRL P2) | A file with no business line; a file with no cost centre; two files on two pairs | Prepare each run | `422`, `422`, `201` | `PRL_EMPLOYEE_DIMENSION_MISSING` with `params.employees`; the preview's lines grouped by pair, each pair's debits equal to its credits; the PL dated on the period's end | api |
| TC-PRL-017-17 | The frequency's shape (T-PRL P2) | none | `ANTICIPO` on a `MES` period; an `ORDINARIA` `MENSUAL_ANTICIPO` on a `Q1`; owner SQL breaking the guard's tie of the frequency and the period kind and the live-uniqueness index | `400`, `400`; each refused | `NOT_ALLOWED_VALUE`; `23514` and `23505` from the guard and `payroll_run_live_uq`, which covers `ORDINARIA` and `ANTICIPO` | api |
| TC-PRL-017-18 | On screen (T-PRL P2) | Human resources; a `MENSUAL_ANTICIPO` file; a `Q1` period | "Preparar planilla", kind "Anticipo" on the `Q1`; later the settlement on the `MES` | The advance run in draft, then the settlement in draft with its "Anticipo aplicado" line | | e2e |
| TC-PRL-017-19 | The settlement waits for the advance, on screen (T-PRL P2) | An approved, unpaid advance | "Preparar planilla", the month, "Mensual con anticipo quincenal" | The dialog says the advance is not paid | `PRL_ADVANCE_UNPAID` | e2e |
| TC-PRL-017-20 | A negative net, on screen (T-PRL P2) | A paid advance; the file's salary lowered to the minimum after it | The same | The dialog names the file | `PRL_NET_NEGATIVE` with the file's code | e2e |
| TC-PRL-017-21 | The concepts in the closing run only (T-PRL P3) | A `QUINCENAL` file with a commission of Q1,500.00, an extra bonus of Q300.00 and a productivity incentive of Q200.00 in force; a `MENSUAL` file with the same | Prepare the `Q1` run, then the `Q2` run of the fortnightly file; the `MES` run of the monthly one; an `ANTICIPO`, an `AGUINALDO` run | `201` each | No concept line in the `Q1`, the `ANTICIPO` or the `AGUINALDO` run; the `Q2` and `MES` runs one line of each concept whole; a concept ended at 0 has no line; the lines' accounts in the preview are `PAYROLL_COMMISSIONS` and `PAYROLL_INCENTIVE_BONUS`; the commission and the extra bonus are in the ordinary pay of the provisions (BR-PRL-029), the productivity incentive is not | api |
| TC-PRL-017-22 | A change of the 16th splits a monthly month (T-PRL P3) | A `MENSUAL` file whose commission went from Q1,000.00 to Q2,000.00 from the 16th; a `QUINCENAL` file with the same | Prepare the `MES` run; the `Q2` run | `201` | The monthly line Q1,500.00 (15 ÷ 30 of each, half up to the cent, checked with an odd amount); the fortnightly line Q2,000.00 whole | api |
| TC-PRL-017-23 | The contribution base and the ISR (T-PRL P3) | Three files with the same salary: a commission and an extra bonus; the incentive opt-in on; none | Prepare the `MES` run | `201` | IGSS laboral, the employer's IGSS, INTECAP and IRTRA on a base that holds the commission and the extra bonus for the first file and the Q250 bonus and the productivity incentive too for the second (opt-in), the third on the salary alone; the ISR counts the commission and the extra bonus as income and the productivity incentive as none | api |
| TC-PRL-017-24 | The loan, the fee and the negative net (T-PRL P3) | A file with a loan of Q12,000.00 at Q500.00 (balance Q12,000.00) and a fee of Q50.00; a loan with a balance of Q300.00; a file whose earnings less IGSS, ISR and both fall below 0; a `COMPLEMENTARIA` run | Prepare the `MES` run each; the complementary run | `201`, `201`, `422` | `PRESTAMO_ABONO` Q500.00, then Q300.00 (the balance); `CUOTA_ASOCIACION` Q50.00; net = gross − deductions with the gross and the bases untouched; `PRL_NET_NEGATIVE` naming the third file; the loan's balance unchanged by the preparation; the complementary run holds neither | api |
| TC-PRL-017-25 | The documents' days (T-PRL P3) | An approved suspension of three days inside the period, one over the period's end (five days, two inside), a pending one, an approved `CONTRATO`; a novelty of one `AUSENCIA_DIAS` | Prepare the `MES` run; recompute after a rejection | `201` | `AUSENCIA_DIAS` 4 000 for the first file (the three and the one), 2 000 inside the period for the second; the deduction salary ÷ 30 × days; the pending document and the contract add nothing; no `payroll_novelty` row written | api |
| TC-PRL-017-26 | A full aguinaldo nets a paid application (T-PRL P4) | An employee with a statutory amount of Q10,000.00, a provision held of Q10,000.00 and a `PAGADA` aguinaldo application of Q3,000.00 of the cycle | Prepare `AGUINALDO` (`FULL`) | `201` | `AGUINALDO_PAGO` 1 000 000 and `APLICACION_NETEADA` -300 000; the employee's net Q7,000.00; no shortfall line; after the close the entry debits `PROVISION_AGUINALDO` Q7,000.00 and credits `SALARIES_PAYABLE` Q7,000.00 | api |
| TC-PRL-017-27 | The opening counts in the provision held (T-PRL P4) | An employee whose provision lines hold Q6,000.00, an approved opening of Q3,000.00 and a statutory amount of Q10,000.00; the same without the opening | Prepare each | `201` twice | The shortfall line is Q1,000.00 with the opening and Q4,000.00 without; a `PENDIENTE` opening is not counted | api |
| TC-PRL-017-28 | The halves and a net below 0 (T-PRL P4) | An application of Q1,000.00; a statutory amount of Q4,000.00 (a half of Q2,000.00); another employee with an application above the statutory amount | `FIRST_HALF`; `SECOND_HALF`; `FULL` for the second employee | `201`, `201`, `422` | The first half nets nothing; the second half pays Q2,000.00 less the whole application, Q1,000.00; `PRL_NET_NEGATIVE` with `params.employees` for the other and nothing written | api |
| TC-PRL-017-29 | A first half that would leave the application unnettable is refused (T-PRL P4, provisional) | A statutory amount of Q3,322.44 (a first half of Q1,661.22, so the second half can net Q1,661.22 at most); an application of Q1,661.23 for one employee and of Q1,661.22 for another | `FIRST_HALF` for the first employee; `FIRST_HALF` for the second | `422`, `201` | `PRL_NET_NEGATIVE` with `params.employees` for the first and nothing written; the other's first half is accepted and nets nothing, and its second half then pays Q1,661.22 less the whole application, net 0 | api |

---
