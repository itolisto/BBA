# UseCase-PRL

## Module Overview

Payroll of all staff (slice 20, gap G-48, c-121 b; the 20-21 list taken under the user's standing decision of 2026-12-11, text written with stage 20a). Guards (`TURNOS`) are paid from their attendance and shifts; administrators (`SALARIO_FIJO`) on a fixed salary with their novedades. The flow:

1. **Labour files** (20a): each employee partner (`partners.api.Employees`, slice 14b stage 4) gets one labour file with its scheme, frequency, work centre and dated salaries; the legal rates and amounts are rows of `legal_parameter` (ADR-0012 as amended), shown on "Reglas Guatemala".
2. **Posts** (20b): a guard is assigned to a contract's post (`partners`' `customer_contract_line`, UC-CLI-023).
3. **Attendance and novedades** (20c): a period's attendance file is imported and corrected, the novedades recorded, and another person validates them; the validated hours are what payroll pays and billing bills (`payroll.api.VerifiedHours`, c-123 a).
4. **The run** (20d): prepared by RRHH on a validated period, approved by Gerencia, it posts its entry PL. 20e pays it (one bank movement, a bank file, the payslips); 20f deducts associates' store credit; 20g pays the IGSS and IRTRA and gives the reports; 20h adds the aguinaldo and Bono 14 runs.

Module `payroll` (package `com.bbacore.payroll`, sub-packages `prl.settings`, `prl.employee`, `prl.attendance`, later `prl.run`); web area `payroll` (routes under `/nomina`). Payroll reads employees through `partners.api.Employees` (`find`, `byIds`, `share`, `lock`, `EmployeeRef`; UC-SUP-010..015, BR-SUP-023), contract lines through `partners.api.CustomerContracts` (20b), dimensions through `org.api.Dimensions`, holidays through `tax.api.LegalCalendar` and legal values through `tax.api.LegalParameters`. It never reads `sales`: billing reads payroll through `payroll.api.VerifiedHours`, and `sales` implements `payroll.api.AttendanceHolds` (21a) and `payroll.api.StoreCreditDeductions` (20f); `sales` also reads `payroll.api.EmployeeFiles` (`activeByCodes`: the `ACTIVO` labour files of some employee codes, with the file and its pay frequency; declared and implemented by `payroll` in 20f, for UC-SAL-047). Stage 20d adds the edges `payroll → numbering`, `payroll → approval` and `payroll → treasury` (the module table of `backend/CLAUDE.md`).

Every rule of slice 20 is Draft with **the labour reviewer: pendiente** (c-15, c-55 a). Provisional points: d-06 a (the attendance file), a-71 a (the accounts and provisions), a-72 a (BBA computes the ISR on salaries).

## Entities

| Table | Owner | Scope | Notes |
|---|---|---|---|
| `legal_parameter` | `tax` | Shared by every company: no `tenant_id`, no RLS; the application role only reads it | ADR-0012 as amended (2026-12-11, provisional). `key`, `valid_from`, `valid_to`, `value` (bigint), `unit` (`CENTS`, `BP`, `THOUSANDTHS`), `rule_id`, `citation`, `review` (`PENDIENTE`, `FIRMADO`), `reviewed_by`, `reviewed_on`. No two rows of a key overlap (a constraint trigger). Loaded by migration from `BR-TAX.md` and `BR-PRL.md` |
| `payroll_settings` | `payroll` | Tenant, RLS | One row per company, created by the first change (UC-PRL-041); standard columns. `hour_divisor` (240), `aguinaldo_bp` (833), `bono14_bp` (833), `severance_bp` (972), `vacation_bp` (417), `default_frequency` (`QUINCENAL`) |
| `payroll_employee` | `payroll` | Tenant, RLS | The labour file, one per employee partner (`employee_id`, composite FK to `partners`' `employee`); `employee_code` unique per company; `scheme`, `frequency`, `position`, `hire_date`, `termination_date`, `termination_reason`, `work_centre`, `activity`, `igss_number`, `rest_weekday`, `branch_id`, `cost_centre_id`, `business_line_id`, `project_id`, `status` (`ACTIVO`, `BAJA`); standard columns |
| `payroll_salary` | `payroll` | Tenant, RLS | Append-only: `payroll_employee_id`, `valid_from`, `monthly_salary` (cents), `kind` (`INGRESO`, `CAMBIO`), `reason`, `created_at`, `created_by` (who set it); unique `(tenant, payroll_employee_id, valid_from)`; never updated or deleted |
| `payroll_post_assignment` | `payroll` | Tenant, RLS | 20b. Append-only but for `valid_to`, set once: `payroll_employee_id`, `contract_line_id` (a `PUESTO`, composite FK to `partners`' `customer_contract_line`), `valid_from`, `valid_to`; one open per guard |
| `payroll_period` | `payroll` | Tenant, RLS | 20c. One per company, `kind` (`Q1`, `Q2`, `MES`) and `month`; `start_date`, `end_date`; `novelty_status` (`ABIERTO`, `VALIDADO`, `REABIERTO`), `validated_by`, `validated_at`, `reopen_reason`, `reopened_by`, `reopened_at`; `contributors` (the users who imported, corrected or recorded anything of it); standard columns |
| `attendance_import` | `payroll` | Tenant, RLS | 20c. Append-only: `period_id`, `file_name`, `file_sha256`, `row_count`, `created_at`, `created_by` |
| `attendance_row` | `payroll` | Tenant, RLS | 20c. `period_id`, `import_id`, `payroll_employee_id`, `contract_line_id`, `work_date`, `kind` (`TURNO`, `RELEVO`), `status` (`PRESENTE`, `AUSENCIA`), `start_time`, `end_time`, `hours` (thousandths, 0 to 24 000), `rest_day`, `holiday`, `corrected_reason`, `last_changed_by`; unique `(tenant, payroll_employee_id, work_date, contract_line_id, kind)`; standard columns |
| `payroll_novelty` | `payroll` | Tenant, RLS | 20c. `period_id`, `payroll_employee_id`, `kind` (`AUSENCIA_DIAS`, `VACACION_DIAS`, `HORAS_EXTRA`, `HORAS_DOBLES`), `quantity` (thousandths), `reason`, `last_changed_by`; unique `(tenant, period_id, payroll_employee_id, kind)`; standard columns |
| `payroll_run`, `payroll_run_line` | `payroll` | Tenant, RLS | 20d (the list's "Entities") |
| `payroll_payment` | `payroll` | Tenant, RLS | 20e |
| `payroll_contribution_payment` | `payroll` | Tenant, RLS | 20g; with its approval round `PAYROLL_CONTRIBUTION` (the coordinator's override of 2026-12-11) |

`partners` owns the contract lines and rates (`UseCase-CLI.md`, UC-CLI-023..025); `sales` owns the store-credit plans and deductions (`UseCase-SAL.md`, UC-SAL-047, UC-SAL-048) and batch billing (`UseCase-BIL.md`).

## Actors

| Actor | Profile (seeded) | Does |
|---|---|---|
| Human resources | `RRHH` | Payroll settings, labour files and salaries, post assignments, attendance and novedades, prepares runs |
| Operations head | `OPE_JEF` | Validates and reopens a period's novedades; sees attendance but no salary |
| Finance manager (Gerencia) | `FIN_GER` | Approves or rejects runs and contribution payments; voids |
| Treasury | `TESORERIA` | Pays runs; records contribution payments |
| Reader | `CONTADOR`, `AUDITOR` | `payroll.read` |
| Administrator | `ADMIN` | Every code (still bound by the segregation of BR-PRL-023 and BR-PRL-030) |

## Prototype parity

V231's "Nómina y Operación de Guardias" (`btPayrollView` L12709, tabs `btTabs` L12666) is a demo: its 14 employees are hard-coded (`BT_EMPLOYEES` L12597, real people: not copied), nothing is saved, and "Procesar planilla" posts nothing (`btProcessPayroll` L12720). No payroll function writes a `log(...)` event.

**"Expedientes"** (`btPeoplePanel` L12685, `btShowEmployee` L12721, `btNewEmployeeDemo` L12724):

| Prototype (element and line) | Here | Status |
|---|---|---|
| Column "Empleado" (avatar, name, code) | The employee's name and the company's `employeeCode`, with the partner's `EMP-` code | same |
| Column "Puesto" | `position` | same |
| Column "Cliente base" | The guard's open post assignment's customer and contract (20b) | same (20b) |
| Column "Turno" | The post's schedule (20b); an administrator's rest day | same (20b) |
| Column "Salario" | The salary in force today | same |
| Column "Ingreso" | `hireDate` | same |
| Column "Últimas vacaciones" | The vacation balance (days earned and taken, BR-PRL-011) on the file's page | deliberate: a balance, not one date (BR-PRL-011) |
| Column "IGSS" (the record's text) | `igssNumber` | same |
| Button "Abrir ficha" (modal) | The file's page `/nomina/expedientes/:id` | same |
| Modal: masked DPI and bank account | The partner's CUI and bank details stay on the employee's page (UC-SUP-011); the file links to it | deliberate: one home for the bank details (BR-SUP-023) |
| Button "Ver marcaciones" | "Asistencia y novedades" filtered by the guard (20c) | same (20c) |
| "Nuevo empleado" demo form: code, name, salary, bonus (250.00), base client, shift, hire date, last vacation; "Guardar demo" saves nothing | "Abrir expediente": an existing employee partner, the code, scheme, frequency, position, hire date, work centre, activity, IGSS number, branch and dimensions, and the first salary; the bonus is the legal parameter, the post an assignment (20b) | deliberate: real records (BR-PRL-019); the bonus is law, not typed (BR-TAX-022) |

**"Reglas Guatemala"** (`btRulesPanel` L12707, static text):

| Prototype (element and line) | Here | Status |
|---|---|---|
| Ten static rule cards (jornadas 8/6/7 hours, overtime 1.5x and 2x "configurable", IGSS 4.83 % "demo", vacations 15 days, bonus Q250 split Q125, asuetos, libro de salarios) | The legal parameters in force on a date, each with its value, rule, citation and review state (UC-PRL-002); the company's own policy (UC-PRL-001) beside them | deliberate: the values are dated data, not text (ADR-0012, BR-PRL-038) |
| Warning "the engine is a demo" | "Pendiente de revisión" on each row the reviewer has not signed | deliberate: c-55 a |
| A tab of the payroll view | A page of its own in the rail's "Nómina" until 20d's "Planillas" holds it as a tab | deliberate: 20d builds "Planillas" |

**"Asistencia integrada"** (`btAttendancePanel` L12671, `btMarkHtml` L12670, `btShowMark` L12717): see UC-PRL-012's parity notes (20c).

**Plan "Nómina"** (`PLANS27` L14828: "RRHH prepara", "Jefatura valida", "Gerencia autoriza"): BR-PRL-023 and BR-PRL-030, three people (the novedades validation as its own act, then `PAYROLL` {1}).

Kept out on purpose (the list's "V231 parity notes"): the three simulated attendance apps and "Validar integración" (d-06 a: a file), the hard-coded overtime per employee, the unexplained "other" deduction (BR-PRL-014), the demo KPIs and hero text.

---

## Use Cases by Actor

### Human resources Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-PRL-001 | See the company's payroll settings | `GET /api/v1/payroll/settings` | `payroll.read` | BR-PRL-025, BR-PRL-029 |
| UC-PRL-041 | Change the company's payroll settings | `PUT /api/v1/payroll/settings` | `payroll.settings` | BR-PRL-025, BR-PRL-029 |
| UC-PRL-002 | The legal parameters in force on a date ("Reglas Guatemala") | `GET /api/v1/payroll/legal-parameters` | `payroll.read` | BR-PRL-038 |
| UC-PRL-003 | Open an employee's labour file | `POST /api/v1/payroll/employees` | `payroll.employee` | BR-PRL-019, BR-PRL-020, BR-PRL-017, BR-PRL-038, BR-TAX-023 |
| UC-PRL-004 | List labour files | `GET /api/v1/payroll/employees` | `payroll.read` | BR-PRL-019 |
| UC-PRL-005 | See a labour file | `GET /api/v1/payroll/employees/{id}` | `payroll.read` | BR-PRL-019, BR-PRL-011 |
| UC-PRL-006 | Change a labour file (not its salary) | `PATCH /api/v1/payroll/employees/{id}` | `payroll.employee` | BR-PRL-019, BR-PRL-020, BR-PRL-017, BR-PRL-038, BR-TAX-023 |
| UC-PRL-007 | Set a salary from a date | `POST /api/v1/payroll/employees/{id}/salaries` | `payroll.employee` | BR-PRL-020, BR-PRL-017, BR-PRL-038, BR-TAX-023 |
| UC-PRL-008 | Assign a guard to a post from a date | `POST /api/v1/payroll/employees/{id}/post-assignments` | `payroll.employee` | BR-PRL-022 |
| UC-PRL-009 | End an employment | `POST /api/v1/payroll/employees/{id}/termination` | `payroll.employee` | BR-PRL-019 |
| UC-PRL-047 | Open a pay period | `POST /api/v1/payroll/periods` | `payroll.attendance` | BR-PRL-021 |
| UC-PRL-011 | Import an attendance file for a period | `POST /api/v1/payroll/periods/{id}/attendance` | `payroll.attendance` | BR-PRL-022, BR-PRL-008 |
| UC-PRL-013 | Correct an attendance row | `PATCH /api/v1/payroll/periods/{id}/attendance/{rowId}` | `payroll.attendance` | BR-PRL-022, BR-PRL-023 |
| UC-PRL-014 | Record an employee's novedades of a period | `PUT /api/v1/payroll/periods/{id}/novelties/{employeeId}` | `payroll.attendance` | BR-PRL-023, BR-PRL-011 |
| UC-PRL-017 | Prepare a run | `POST /api/v1/payroll/runs` | `payroll.prepare` | BR-PRL-024, BR-PRL-025, BR-PRL-026, BR-PRL-027, BR-PRL-028, BR-PRL-029, BR-PRL-030, BR-PRL-034, BR-PRL-036, BR-PRL-038, BR-PRL-001, BR-PRL-002, BR-PRL-003, BR-PRL-004, BR-PRL-005, BR-PRL-006, BR-PRL-007, BR-PRL-008, BR-PRL-009, BR-PRL-010, BR-PRL-011, BR-PRL-012, BR-PRL-013, BR-PRL-014, BR-PRL-018, BR-TAX-002, BR-TAX-012, BR-TAX-017, BR-TAX-018, BR-TAX-019, BR-TAX-020, BR-TAX-021, BR-TAX-022, BR-NUM-002 |
| UC-PRL-020 | Recompute a draft run | `POST /api/v1/payroll/runs/{id}/recompute` | `payroll.prepare` | BR-PRL-030 |
| UC-PRL-021 | Submit a run for approval | `POST /api/v1/payroll/runs/{id}/submit` | `payroll.prepare` | BR-PRL-030, BR-APR-001 |
| UC-PRL-024 | Discard a draft run | `POST /api/v1/payroll/runs/{id}/discard` | `payroll.prepare` | BR-PRL-030 |

### Operations head Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-PRL-010 | List pay periods with their novelty state | `GET /api/v1/payroll/periods` | `payroll.read` or `payroll.validate` or `payroll.attendance` | BR-PRL-021, BR-PRL-023, BR-PRL-003, BR-PRL-004 |
| UC-PRL-012 | See a period's attendance and novedades | `GET /api/v1/payroll/periods/{id}/attendance` | `payroll.attendance` or `payroll.validate` | BR-PRL-022, BR-PRL-023 |
| UC-PRL-015 | Validate a period's novedades | `POST /api/v1/payroll/periods/{id}/validate` | `payroll.validate` | BR-PRL-023 |
| UC-PRL-016 | Reopen a validated period with a reason | `POST /api/v1/payroll/periods/{id}/reopen` | `payroll.validate` | BR-PRL-023 |

### Finance manager Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-PRL-018 | List runs | `GET /api/v1/payroll/runs` | `payroll.read` | BR-PRL-030 |
| UC-PRL-019 | See a run | `GET /api/v1/payroll/runs/{id}` | `payroll.read` | BR-PRL-026, BR-PRL-031, BR-PRL-020 |
| UC-PRL-022 | Approve a run, which posts its entry PL | `POST /api/v1/payroll/runs/{id}/approve` | `payroll.approve` | BR-PRL-030, BR-PRL-031, BR-PRL-034, BR-APR-001, BR-COA-007, BR-JRN-016, BR-NUM-001 |
| UC-PRL-023 | Reject a run with a reason | `POST /api/v1/payroll/runs/{id}/reject` | `payroll.approve` | BR-PRL-030, BR-APR-001 |
| UC-PRL-025 | Void an approved, unpaid run | `POST /api/v1/payroll/runs/{id}/void` | `payroll.void` | BR-PRL-032 |
| UC-PRL-029 | Void a run's payment | `POST /api/v1/payroll/runs/{id}/payment/void` | `payroll.void` | BR-PRL-033 |
| UC-PRL-045 | Approve a contribution payment, which posts its entry EG | `POST /api/v1/payroll/contribution-payments/{id}/approve` | `payroll.approve` | BR-PRL-035, BR-APR-001, BR-NUM-001 |
| UC-PRL-046 | Reject a contribution payment with a reason | `POST /api/v1/payroll/contribution-payments/{id}/reject` | `payroll.approve` | BR-PRL-035, BR-APR-001 |
| UC-PRL-032 | Void a contribution payment | `POST /api/v1/payroll/contribution-payments/{id}/void` | `payroll.void` | BR-PRL-035 |

### Treasury Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-PRL-026 | Pay an approved run from a bank account | `POST /api/v1/payroll/runs/{id}/payment` | `payroll.pay` | BR-PRL-033, BR-NUM-001 |
| UC-PRL-027 | The run payment's bank file | `GET /api/v1/payroll/runs/{id}/payment/bank-file` | `payroll.pay` | BR-PRL-033 |
| UC-PRL-030 | Record a month's IGSS (with INTECAP) or IRTRA payment | `POST /api/v1/payroll/contribution-payments` | `payroll.pay` | BR-PRL-035, BR-APR-001, BR-NUM-002, BR-TAX-017, BR-TAX-019 |
| UC-PRL-031 | List contribution payments | `GET /api/v1/payroll/contribution-payments` | `payroll.read` or `payroll.pay` | BR-PRL-035 |
| UC-PRL-042 | See a contribution payment | `GET /api/v1/payroll/contribution-payments/{id}` | `payroll.read` or `payroll.pay` | BR-PRL-035 |
| UC-PRL-043 | What a month owes of IGSS and IRTRA | `GET /api/v1/payroll/contribution-payments/due` | `payroll.read` or `payroll.pay` | BR-PRL-035 |

### Reader Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-PRL-028 | Payslips to print and sign | `GET /api/v1/payroll/runs/{id}/payslips` | `payroll.read` | BR-PRL-033 |
| UC-PRL-033 | Salary book of a year | `GET /api/v1/payroll/reports/salary-book` | `payroll.read` | BR-PRL-015 |
| UC-PRL-034 | The month's IGSS payroll | `GET /api/v1/payroll/reports/igss` | `payroll.read` | BR-TAX-017 |
| UC-PRL-035 | ISR on salaries: a month's total | `GET /api/v1/payroll/reports/isr` | `payroll.read` | BR-PRL-016, BR-PRL-028, BR-TAX-012 |
| UC-PRL-044 | An employee's yearly ISR certificate | `GET /api/v1/payroll/reports/isr-certificate` | `payroll.read` | BR-PRL-016 |

Ids: the list's UC-PRL-001, 031 and 035 each had several endpoints; one endpoint per use case splits them into UC-PRL-041 (the settings' change), UC-PRL-042 and UC-PRL-043 (a contribution payment, and what a month owes) and UC-PRL-044 (the ISR certificate). The coordinator's override (a contribution payment approved by another person) adds UC-PRL-045 and UC-PRL-046; the pay period opened on demand needs UC-PRL-047. UC-PRL-036..040 stay kept for the termination settlement (the list's decision 9). The revisions of UC-PER-003, UC-PER-006 and UC-REP-004 (payroll's close check and "Por atender", BR-PRL-037) are written in their own files.

---

## Use Cases

### UC-PRL-001: See the company's payroll settings

**Goal:** Who prepares payroll sees the company's own policy beside the law: the hour divisor and the provision rates.

**Description:** Slice 20a. Answers the company's `payroll_settings`; a company that never changed them gets the defaults with `version` 0 (as UC-POS-008): `hourDivisor` 240 (30 × 8, the prototype's, BR-PRL-025), the provision rates in basis points `aguinaldoBp` 833, `bono14Bp` 833, `severanceBp` 972, `vacationBp` 417 (BR-PRL-029) and `defaultFrequency` `QUINCENAL`. All of them are company policy, not law (ADR-0012): the law's values are UC-PRL-002's.

| Field | Value |
|---|---|
| Primary Actor | Payroll reader (`payroll.read`) |
| Trigger | Opens "Reglas Guatemala" |

**Preconditions:** Permission `payroll.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-PRL-025, BR-PRL-029

**Prototype:** None: V231 hard-codes salary / 30 / 8 and computes no provision.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `GET /api/v1/payroll/settings` |
| 2 | System | Reads the company's row, or the defaults with `version` 0 |
| 3 | System | `200` with the settings and `ETag` |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.read` |

#### API Endpoint

`GET /api/v1/payroll/settings`: synchronous.

```json
{ "hourDivisor": 240, "aguinaldoBp": 833, "bono14Bp": 833, "severanceBp": 972, "vacationBp": 417,
  "defaultFrequency": "QUINCENAL", "version": 0, "updatedAt": null, "updatedBy": null }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-001-01 | The defaults, then the company's own | A new company; then UC-PRL-041 changed them | GET twice | `200` | First the defaults at `version` 0; then the stored row at `version` 1; another company still sees its defaults | api |
| TC-PRL-001-02 | No permission | A user without `payroll.read` | GET | `403 AUTH_FORBIDDEN` | `params.permission` `payroll.read` | api |

---

### UC-PRL-041: Change the company's payroll settings

**Goal:** Human resources set the company's hour divisor, provision rates and default frequency.

**Description:** Slice 20a (split from the list's UC-PRL-001: one endpoint per use case). A whole replacement of the settings at the version read; the first change creates the company's row (`If-Match: "0"`). A change applies to the runs computed after it (20d); it never touches a run computed before.

| Field | Value |
|---|---|
| Primary Actor | Human resources (`payroll.settings`) |
| Trigger | "Editar política" on "Reglas Guatemala" |

**Preconditions:** Permission `payroll.settings`.

**Postconditions (Success):** The row inserted at `version` 1 or updated one up; an `audit_event` `payroll_settings.update` with the values before and after.

**Rules:** BR-PRL-025, BR-PRL-029

**Prototype:** None.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `PUT /api/v1/payroll/settings` with `If-Match` and the five values |
| 2 | System | Reads the body; locks the company's row (or finds none); compares the version |
| 3 | System | Inserts or updates; writes the audit event |
| 4 | System | `200` with the settings and the new `ETag` |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.settings` |

**E2: Invalid body** (at Step 2) `VALIDATION_FAILED` (BR-PRL-025, BR-PRL-029)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A field missing (`REQUIRED`); `hourDivisor` not 1 to 744, a rate not 0 to 10 000 (`OUT_OF_RANGE`); `defaultFrequency` other than `QUINCENAL`, `MENSUAL` (`NOT_ALLOWED_VALUE`); an unknown field (`UNKNOWN_FIELD`). `400`, nothing written |

**E3: Stale version** (at Step 2) `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; no `If-Match` `428` |

#### API Endpoint

`PUT /api/v1/payroll/settings`: synchronous. **`If-Match` required** (`"0"` while the company has no row).

```json
{ "hourDivisor": 240, "aguinaldoBp": 833, "bono14Bp": 833, "severanceBp": 972, "vacationBp": 417, "defaultFrequency": "QUINCENAL" }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-041-01 | First change, then a second | A company with no row | PUT at `"0"`, then at `"1"` | `200` twice | `version` 1 then 2; one `audit_event` `payroll_settings.update` each, with before and after | api |
| TC-PRL-041-02 | Every field error | none | `hourDivisor` 0, `aguinaldoBp` 10 001, `defaultFrequency` `SEMANAL`, `foo` | `400 VALIDATION_FAILED` | The four field errors; nothing written | api |
| TC-PRL-041-03 | Stale version and no permission | The row at `version` 2 | PUT at `"1"`; PUT by `payroll.read` alone | `412`, `403` | `params.current` 2 | api |
| TC-PRL-041-04 | Changed on screen | Human resources signed in | "Reglas Guatemala", "Editar política", the divisor, "Guardar" | The new divisor shown | | e2e |

---

### UC-PRL-002: The legal parameters in force on a date

**Goal:** Who prepares or approves payroll sees which legal rate and amount each calculation uses, its rule, its citation and whether a reviewer signed it.

**Description:** Slice 20a. Answers every `legal_parameter` row in force on `date` (today in Guatemala by default): the row of each key whose `validFrom` ≤ `date` and whose `validTo` is null or ≥ `date`, by key. Each carries `review` `PENDIENTE` or `FIRMADO`; a pending row is still used (BR-PRL-038) and the screen marks it "Pendiente de revisión". A key with no row in force that date is listed in `missing` (the keys payroll needs, `tax.api.LegalParameters.PAYROLL_KEYS`), so the screen shows what a run of that date would refuse. The rows are shared by every company and maintained by platform staff through migrations (ADR-0012 as amended).

| Field | Value |
|---|---|
| Primary Actor | Payroll reader (`payroll.read`) |
| Trigger | Opens "Reglas Guatemala"; changes the date |

**Preconditions:** Permission `payroll.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-PRL-038

**Prototype:** "Reglas Guatemala" (`btRulesPanel` L12707), static text (parity table above).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `GET /api/v1/payroll/legal-parameters?date=2026-11-30` |
| 2 | System | Reads the rows in force through `tax.api.LegalParameters.inForce(date)`, ordered by key |
| 3 | System | `200` with the rows and the missing keys |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.read` |

**E2: Invalid date** (at Step 1) [api] `QUERY_PARAM_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `date` not an ISO date, or given twice: `400`, `params.param` `date` |

#### API Endpoint

`GET /api/v1/payroll/legal-parameters?date=YYYY-MM-DD`: synchronous; not paged (about twenty rows), sorted by `key`; filter `date` only.

```json
{ "date": "2026-11-30",
  "items": [ { "key": "IGSS_LABORAL_BP", "value": 483, "unit": "BP", "validFrom": "2026-01-01", "validTo": null,
               "ruleId": "BR-TAX-002", "citation": "Acuerdo 1520 art. 2, AG 239-2022; IGSS 2022-10-03",
               "review": "PENDIENTE", "reviewedBy": null, "reviewedOn": null } ],
  "missing": [] }
```

**Counts:** none (a bounded list).

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-002-01 | The rows of 2026 | The load of `V20261211170000` | `date=2026-11-30` | `200` | Every payroll key, by key; `IGSS_LABORAL_BP` 483 `BP`; `SALARIO_MINIMO_CE1_NO_AGRICOLA` 400228 `CENTS`; every row `PENDIENTE`; `missing` empty | api |
| TC-PRL-002-02 | 2027 has no minimum wage yet | none | `date=2027-01-15` | `200` | The six `SALARIO_MINIMO_*` keys and `ISR_ASALARIADO_DEDUCCION_UNICA` in `missing`; the open-ended rates still listed | api |
| TC-PRL-002-03 | Invalid date, no permission | none | `date=2026-13-01`; a user without `payroll.read` | `400 QUERY_PARAM_INVALID`, `403` | `params.param` `date` | api |
| TC-PRL-002-04 | On screen | Human resources signed in | "Reglas Guatemala" | The rows with "Pendiente de revisión" | | e2e |

---

### UC-PRL-003: Open an employee's labour file

**Goal:** Human resources give an employee of the company the labour data payroll needs, with the first salary.

**Description:** Slice 20a. The employee must be an `ACTIVO` employee partner (UC-SUP-012, read and locked `FOR SHARE` through `partners.api.Employees.share`) with no labour file yet. The body gives the company's `employeeCode` (1 to 20 characters, one line with no surrounding spaces, compared exactly as the customer's `employeeCode` is; unique in the company: the code a `SOCIO` customer's `employeeCode` matches, BR-PRL-034), `scheme` (`TURNOS`, `SALARIO_FIJO`), `frequency` (`QUINCENAL`, `MENSUAL`; the company's `defaultFrequency` when absent), `position`, `hireDate`, `workCentre` (`CE1`, `CE2`), `activity` (`NO_AGRICOLA`, `AGRICOLA`, `EXPORTADORA`), the optional `igssNumber` and `restWeekday` (1 Monday to 7 Sunday; null for a guard, whose rest days come from the attendance file), the `branchId` and the optional `costCentreId`, `businessLineId` and `projectId` (active values: an administrator's dimensions, BR-PRL-031), and the first `monthlySalary` (cents), in force from `salaryFrom` (on or after `hireDate`, `hireDate` when absent: an employee hired in an earlier year is opened with the salary paid now, since the minimum-wage rows start in 2026). The salary is checked against the minimum wage of the work centre and activity in force on `salaryFrom` (BR-PRL-020, BR-PRL-017): `legal_parameter` key `SALARIO_MINIMO_<workCentre>_<activity>`; a date with no such row refuses (BR-PRL-038). The check is the application's; the database keeps the salary's shape only, so a minimum wage never stored for an earlier year cannot block a fixture. The file starts `ACTIVO`.

| Field | Value |
|---|---|
| Primary Actor | Human resources (`payroll.employee`) |
| Trigger | "Abrir expediente" on "Expedientes" |

**Preconditions:** Permission `payroll.employee`.

**Postconditions (Success):** A `payroll_employee` row `ACTIVO` at `version` 1 and its first `payroll_salary` (`kind` `INGRESO`, from `salaryFrom`); an `audit_event` `payroll_employee.create` with the fields and the salary.

**Rules:** BR-PRL-019, BR-PRL-020, BR-PRL-017, BR-PRL-038, BR-TAX-023

**Prototype:** "Nuevo empleado" (`btNewEmployeeDemo` L12724), a demo that saves nothing (parity table).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/employees` with `Idempotency-Key` and the body |
| 2 | System | Reads the body field by field |
| 3 | System | Shares the employee partner (`Employees.share`); checks it is `ACTIVO` and has no file, and the code unused |
| 4 | System | Checks the dimension values active; reads the minimum wage in force on `salaryFrom`; checks the salary |
| 5 | System | Inserts the file and its first salary; writes the audit event |
| 6 | System | `201` with the file (UC-PRL-005's shape), `Location` and `ETag` |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.employee` |

**E2: Invalid body** (at Steps 2, 4) `VALIDATION_FAILED` (BR-PRL-019)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A required field missing (`REQUIRED`: `employeeId`, `employeeCode`, `scheme`, `position`, `hireDate`, `workCentre`, `activity`, `branchId`, `monthlySalary`); `employeeCode` over 20 characters, with surrounding spaces or a control character, `position` over 80 or not one line, `igssNumber` not 1 to 20 digits (`INVALID_FORMAT`, `TOO_LONG`); an enum outside its values (`NOT_ALLOWED_VALUE`); `restWeekday` not 1 to 7, `monthlySalary` not 1 to 100 000 000 cents (`OUT_OF_RANGE`); `restWeekday` given for `TURNOS` (`NOT_ALLOWED_VALUE`); a dimension value unknown or inactive (`REFERENCE_NOT_FOUND`, `REFERENCE_INACTIVE`); an employee id that is not an employee of the company (`REFERENCE_NOT_FOUND` on `employeeId`); an unknown field (`UNKNOWN_FIELD`). `400`, nothing written |

**E3: Employee not active** (at Step 3) `PRL_EMPLOYEE_NOT_ACTIVE` (BR-PRL-019)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The employee partner is `INACTIVO`: `409`, `params.status` |

**E4: A file exists** (at Step 3) `PRL_EMPLOYEE_FILE_EXISTS` (BR-PRL-019)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The employee has a file (`params.field` `employeeId`), or another file has the code (`params.field` `employeeCode`): `409`. Two requests at once: the unique index decides, the same answer |

**E5: No minimum wage for the date** (at Step 4) `PRL_LEGAL_PARAMETER_MISSING` (BR-PRL-038)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No row of `SALARIO_MINIMO_<workCentre>_<activity>` in force on `salaryFrom` (2027 before its acuerdo, or a year before 2026): `422`, `params.key`, `params.date` |

**E6: Below the minimum wage** (at Step 4) `PRL_SALARY_BELOW_MINIMUM` (BR-PRL-020, BR-PRL-017)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `monthlySalary` below the minimum: `422`, `params.minimum` (cents), `params.key` |

**E7: Idempotency** (at Step 1) [api] `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`, `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As `API_CONVENTIONS.md`, section 8 |

#### Alternative Flows

**A1: The same request again** (at Step 1): the stored answer, `201` with the same file.

**A2: No frequency** (at Step 2): the company's `defaultFrequency` (UC-PRL-001).

**A3: No `salaryFrom`** (at Step 2): the salary is in force from `hireDate`.

#### API Endpoint

`POST /api/v1/payroll/employees`: synchronous. **`Idempotency-Key` required.**

```json
{ "employeeId": "0193…", "employeeCode": "G-0101", "scheme": "TURNOS", "frequency": "QUINCENAL", "position": "Agente de seguridad",
  "hireDate": "2026-02-01", "workCentre": "CE1", "activity": "NO_AGRICOLA", "igssNumber": "1234567890", "restWeekday": null,
  "branchId": "0193…", "costCentreId": null, "businessLineId": null, "projectId": null, "monthlySalary": 400228,
  "salaryFrom": null }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `PRL_EMPLOYEE_NOT_ACTIVE` (409), `PRL_EMPLOYEE_FILE_EXISTS` (409), `PRL_LEGAL_PARAMETER_MISSING` (422), `PRL_SALARY_BELOW_MINIMUM` (422), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-003-01 | Opened, then the same request again | An active employee partner | A full body at the CE1 non-agricultural minimum; the same key again | `201` both | `ACTIVO`, `version` 1; one salary `INGRESO` from the hire date; `audit_event` `payroll_employee.create` with the salary; the replay the same id | api |
| TC-PRL-003-02 | Every field error | none | No `employeeCode`; `scheme` `X`; `restWeekday` 8; `monthlySalary` 0; an inactive branch; `foo` | `400 VALIDATION_FAILED` | The field errors at once; nothing written | api |
| TC-PRL-003-03 | Inactive partner, file exists, code taken | An inactive partner; a partner with a file; a file with code `G-1` | Open each | `409` three times | `PRL_EMPLOYEE_NOT_ACTIVE` `params.status` `INACTIVO`; `PRL_EMPLOYEE_FILE_EXISTS` `field` `employeeId`, then `employeeCode` | api |
| TC-PRL-003-04 | Below the minimum, a 2027 hire, an earlier hire | none | Q4,002.27 in CE1 non-agricultural; a hire on 2027-01-04; a hire on 2024-03-01 with no `salaryFrom`, then with `salaryFrom` 2026-01-01 | `422`, `422`, `422`, `201` | `PRL_SALARY_BELOW_MINIMUM` `minimum` 400228; `PRL_LEGAL_PARAMETER_MISSING` `key` `SALARIO_MINIMO_CE1_NO_AGRICOLA`, `date` 2027-01-04, then 2024-03-01; the last opened with its salary from 2026-01-01 | api |
| TC-PRL-003-05 | Another tenant's employee | An employee of company B | Company A opens a file on it | `400` | `REFERENCE_NOT_FOUND` on `employeeId` | api |
| TC-PRL-003-06 | Opened on screen | Human resources signed in; a demo employee with no file | "Abrir expediente", the fields, "Guardar" | The file's page | Its code and salary | e2e |

---

### UC-PRL-004: List labour files

**Goal:** Human resources find a file by code, name, status, scheme, frequency or branch.

**Description:** Slice 20a. Offset-paged list of the company's files with the employee's partner code and name (from `partners.api.Employees.byIds`), the scheme, frequency, position, branch, hire and termination dates, status and the salary in force today. Filters: `q` (the file's code, or the employee's name or `EMP-` code), `status`, `scheme`, `frequency` (each repeatable), `branchId`. Sort `employeeCode` (default), `hireDate`; the tiebreaker is the id.

| Field | Value |
|---|---|
| Primary Actor | Payroll reader (`payroll.read`) |
| Trigger | Opens "Expedientes" |

**Preconditions:** Permission `payroll.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-PRL-019

**Prototype:** "Expedientes" table (parity table).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `GET /api/v1/payroll/employees?status=ACTIVO&page=1&size=50` |
| 2 | System | Reads the page and its total; the employees' names in one call |
| 3 | System | `200` with the items and the page |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.read` |

**E2: Invalid query** (at Step 1) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A filter value outside its set, `q` over 50 characters, `branchId` not a UUID: `400 QUERY_PARAM_INVALID`; an unknown sort field: `400 SORT_FIELD_INVALID` |

#### API Endpoint

`GET /api/v1/payroll/employees`: synchronous; offset paging (`page`, `size` up to 200, default 50); filters `q`, `status`, `scheme`, `frequency`, `branchId`; sortable `employeeCode`, `hireDate` (`-` for descending), default `employeeCode`, then id.

**Counts:** `COUNT` (justified: hundreds of files per company, the page's total on one index).

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-004-01 | Default order with a tie, filters | Three files, two with one hire date | Default; `sort=hireDate`; `status=BAJA`; `q` by name | `200` | By code; by hire date then id; only the terminated; the one named; `total` | api |
| TC-PRL-004-02 | Invalid sort and filter | none | `sort=salary`; `scheme=X` | `400` | `SORT_FIELD_INVALID`; `QUERY_PARAM_INVALID` `params.param` `scheme` | api |
| TC-PRL-004-03 | Another tenant | Files in company B | Company A lists | `200` | None of B's | api |
| TC-PRL-004-04 | On screen | Human resources signed in | "Expedientes" | The demo files with their salary | | e2e |

---

### UC-PRL-005: See a labour file

**Goal:** Human resources and the approvers see one file whole: its data, salary history, post (20b), vacation balance and deductions (20f).

**Description:** Slice 20a. The file with the employee partner's `EMP-` code, name and status; `salaries`, every row newest first (with who set it and why); `salaryInForce` today; `vacation`: days earned (15 per completed year of service from `hireDate`, BR-PRL-011, in thousandths), days taken (the `VACACION_DIAS` novedades of the file, from 20c) and the balance; from 20b `postAssignments` and from 20f the store deductions. A path id that is not a file of the company answers `404`.

| Field | Value |
|---|---|
| Primary Actor | Payroll reader (`payroll.read`) |
| Trigger | Opens a file from "Expedientes" |

**Preconditions:** Permission `payroll.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-PRL-019, BR-PRL-011

**Prototype:** "Abrir ficha" (`btShowEmployee` L12721).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `GET /api/v1/payroll/employees/{id}` |
| 2 | System | Reads the file, its salaries and its employee |
| 3 | System | `200` with the file and `ETag` |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.read` |

**E2: Not found** (at Step 2) `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Not a file of the company, or not a UUID: `404` |

#### API Endpoint

`GET /api/v1/payroll/employees/{id}`: synchronous.

```json
{ "id": "0193…", "employee": { "id": "0193…", "code": "EMP-2026-000001", "name": "Colaborador demo 1", "status": "ACTIVO" },
  "employeeCode": "G-0101", "scheme": "TURNOS", "frequency": "QUINCENAL", "position": "Agente de seguridad",
  "hireDate": "2026-02-01", "terminationDate": null, "terminationReason": null, "workCentre": "CE1", "activity": "NO_AGRICOLA",
  "igssNumber": "1234567890", "restWeekday": null, "branchId": "0193…", "costCentreId": null, "businessLineId": null,
  "projectId": null, "status": "ACTIVO", "salaryInForce": 400228,
  "salaries": [ { "validFrom": "2026-02-01", "monthlySalary": 400228, "kind": "INGRESO", "reason": null,
                  "setBy": "0193…", "setAt": "2026-12-11T15:00:00Z" } ],
  "vacation": { "earned": 0, "taken": 0, "balance": 0 }, "postAssignments": [],
  "version": 1, "createdAt": "…", "createdBy": "0193…", "updatedAt": "…", "updatedBy": "0193…" }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-005-01 | A file with two salaries and a year of service | A file hired 2025-01-01 with its salary from 2026-01-01, a raise from 2026-06-01; the clock at 2026-07-01 | GET | `200` | `salaries` newest first; `salaryInForce` the raise; `vacation.earned` 15 000 | api |
| TC-PRL-005-02 | Another tenant's file, and a bad id | A file of company B | Company A GETs it; GETs `abc` | `404` twice | `RESOURCE_NOT_FOUND` | api |
| TC-PRL-005-03 | No permission | A user with `payroll.validate` alone | GET | `403` | Salaries are `payroll.read`'s (BR-PRL-019) | api |

---

### UC-PRL-006: Change a labour file (not its salary)

**Goal:** Human resources correct a file's data.

**Description:** Slice 20a. A merge patch of `employeeCode`, `scheme`, `frequency`, `position`, `hireDate`, `workCentre`, `activity`, `igssNumber`, `restWeekday`, `branchId`, `costCentreId`, `businessLineId`, `projectId` (`null` clears an optional one) at the version read, only while the file is `ACTIVO`. The salary changes by UC-PRL-007, the end by UC-PRL-009. A change of the work centre or the activity is checked against the salary in force today: below the new minimum it is refused (BR-PRL-020). A `hireDate` after the first salary's `validFrom` is refused (no salary before the hire). From 20d a change marks the employee "changed since the last approved run" on the next run (BR-PRL-020).

| Field | Value |
|---|---|
| Primary Actor | Human resources (`payroll.employee`) |
| Trigger | "Editar" on the file's page |

**Preconditions:** Permission `payroll.employee`.

**Postconditions (Success):** The file one version up; an `audit_event` `payroll_employee.update` with the fields before and after.

**Rules:** BR-PRL-019, BR-PRL-020, BR-PRL-017, BR-PRL-038, BR-TAX-023, BR-PRL-022 (from 20b)

**Prototype:** None (the demo saves nothing).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `PATCH /api/v1/payroll/employees/{id}` with `If-Match` and the changed fields |
| 2 | System | Locks the file `FOR UPDATE`; compares the version; checks it `ACTIVO` |
| 3 | System | Validates the fields; with a new work centre or activity, checks the salary in force against its minimum |
| 4 | System | Updates; writes the audit event |
| 5 | System | `200` with the file and its new `ETag` |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.employee` |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-PRL-019)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-PRL-003 E2 for the fields sent; `null` on a required field (`REQUIRED`); `hireDate` after the first salary's date or, from 20b, after the first post assignment's start (`OUT_OF_RANGE`, `max` the earlier); `restWeekday` with `TURNOS` (`NOT_ALLOWED_VALUE`); from 20b, `scheme` other than `TURNOS` while a post assignment is open (`NOT_ALLOWED_VALUE`, BR-PRL-022; the file's guard refuses it too). `400` |

**E3: File ended** (at Step 2) `PRL_EMPLOYEE_NOT_ACTIVE` (BR-PRL-019)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The file is `BAJA`: `409`, `params.status` |

**E4: Code taken** (at Step 4) `PRL_EMPLOYEE_FILE_EXISTS` (BR-PRL-019)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another file has the new code: `409`, `params.field` `employeeCode` |

**E5: No minimum wage for today** (at Step 3) `PRL_LEGAL_PARAMETER_MISSING` (BR-PRL-038)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422`, `params.key`, `params.date` |

**E6: Below the new minimum** (at Step 3) `PRL_SALARY_BELOW_MINIMUM` (BR-PRL-020, BR-PRL-017)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422`, `params.minimum`, `params.key` |

**E7: Not found, stale** (at Step 2) `RESOURCE_NOT_FOUND`, `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404`; `412` with `params.current`; `428` |

#### Alternative Flows

**A1: Nothing changed** (at Step 3): `200` with the file as it is, no new version, no audit event.

#### API Endpoint

`PATCH /api/v1/payroll/employees/{id}`: synchronous, a merge patch. **`If-Match` required.**

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `PRL_EMPLOYEE_NOT_ACTIVE` (409), `PRL_EMPLOYEE_FILE_EXISTS` (409), `PRL_LEGAL_PARAMETER_MISSING` (422), `PRL_SALARY_BELOW_MINIMUM` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-006-01 | Changed, then the same again | An active file | `position` and `projectId`; the same body at the new version | `200` twice | `version` up once; one `audit_event` with before and after; the second no new version | api |
| TC-PRL-006-02 | The new work centre's minimum | A file in CE2 non-agricultural at its minimum (381 690) | `workCentre` `CE1` | `422 PRL_SALARY_BELOW_MINIMUM` | `minimum` 400228; the file unchanged | api |
| TC-PRL-006-03 | Ended file, taken code, stale version | A `BAJA` file; another file's code | PATCH each; PATCH at an old version | `409`, `409`, `412` | `PRL_EMPLOYEE_NOT_ACTIVE`; `PRL_EMPLOYEE_FILE_EXISTS`; `VERSION_CONFLICT` | api |
| TC-PRL-006-04 | Another tenant's file | A file of company B | Company A patches it | `404` | | api |
| TC-PRL-006-05 | A guard's post keeps the file (20b) | A `TURNOS` file with an open post from 2026-03-01 | `hireDate` 2026-03-15; `scheme` `SALARIO_FIJO`; then the same as direct SQL, a `BAJA` with the post open, and an overlapping assignment | `400` twice; the database refuses each | `hireDate` `OUT_OF_RANGE`, `scheme` `NOT_ALLOWED_VALUE`; `23514` from the guards | api |

---

### UC-PRL-007: Set a salary from a date

**Goal:** Human resources record a salary change from a date, with its reason, keeping the history.

**Description:** Slice 20a. Adds a `payroll_salary` row (`kind` `CAMBIO`) to an `ACTIVO` file: `validFrom` on or after the hire date and after the opening salary's date (an employee opened with a 2026 salary has no earlier history), not a date the file has a salary from already; `monthlySalary` 1 to 100 000 000 cents, not below the minimum wage in force on `validFrom` (BR-PRL-020); `reason` 1 to 200 characters. A salary is never changed or deleted: a mistaken amount is corrected by a row from a later date (one row per date, so the same date cannot be typed again; the run of the mistaken period is then corrected by a `COMPLEMENTARIA` run, 20d). The file's version goes one up (the salary is part of what a reader saw). From 20d a run marks the employee "salary changed since the last approved run" (BR-PRL-020).

| Field | Value |
|---|---|
| Primary Actor | Human resources (`payroll.employee`) |
| Trigger | "Nuevo salario" on the file's page |

**Preconditions:** Permission `payroll.employee`.

**Postconditions (Success):** A `payroll_salary` row; the file one version up; an `audit_event` `payroll_employee.salary` with the salary in force before (on `validFrom`) and the new one (the log's readers, `audit.read`, are ADMIN and AUDITOR, who both hold `payroll.read` in the seeded profiles; a per-event gate on the log waits for the company's own profiles, slice 23b).

**Rules:** BR-PRL-020, BR-PRL-017, BR-PRL-038, BR-TAX-023

**Prototype:** None.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/employees/{id}/salaries` with `If-Match` (the file's version) and the body |
| 2 | System | Locks the file; compares the version; checks it `ACTIVO` |
| 3 | System | Checks the date and the amount against the minimum in force on `validFrom` |
| 4 | System | Inserts the salary; raises the file's version; writes the audit event |
| 5 | System | `201` with the file (UC-PRL-005's shape) and its new `ETag` |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.employee` |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-PRL-020)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A field missing (`REQUIRED`); `validFrom` before the hire date or before the opening salary's date (`OUT_OF_RANGE` with `params.min`: the history starts at the `INGRESO`, BR-PRL-020), or a date the file has a salary from (`NOT_UNIQUE`); `monthlySalary` out of range; `reason` too long or not one line. `400` |

**E3: File ended** (at Step 2) `PRL_EMPLOYEE_NOT_ACTIVE` (BR-PRL-019)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409`, `params.status` `BAJA` |

**E4: Below the minimum** (at Step 3) `PRL_SALARY_BELOW_MINIMUM` (BR-PRL-020, BR-PRL-017)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422`, `params.minimum`, `params.key` |

**E5: No minimum wage for the date** (at Step 3) `PRL_LEGAL_PARAMETER_MISSING` (BR-PRL-038)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422`, `params.key`, `params.date` |

**E6: Not found, stale** (at Step 2) `RESOURCE_NOT_FOUND`, `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404`; `412`; `428` |

#### API Endpoint

`POST /api/v1/payroll/employees/{id}/salaries`: synchronous. **`If-Match` required** (the file's version; it stands for the idempotency of this write: a replay finds the version moved, `412`).

```json
{ "validFrom": "2026-07-01", "monthlySalary": 450000, "reason": "Ajuste por desempeño" }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `PRL_EMPLOYEE_NOT_ACTIVE` (409), `PRL_SALARY_BELOW_MINIMUM` (422), `PRL_LEGAL_PARAMETER_MISSING` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-007-01 | A raise | An active file at its opening salary | A raise from 2026-07-01 | `201` | Two salaries; `salaryInForce` the raise when today is after it; the file one version up; `audit_event` `payroll_employee.salary` with before and after | api |
| TC-PRL-007-02 | Dates and amounts refused | A file hired 2026-02-01 with a salary from that date | `validFrom` 2026-01-15; 2026-02-01 again; Q3,000.00 in 2026; a 2027 date | `400`, `400`, `422`, `422` | `OUT_OF_RANGE`; `NOT_UNIQUE` on `validFrom`; `PRL_SALARY_BELOW_MINIMUM`; `PRL_LEGAL_PARAMETER_MISSING` | api |
| TC-PRL-007-03 | Ended file, stale version | A `BAJA` file; an active one read before a change | POST each | `409`, `412` | | api |
| TC-PRL-007-04 | The database keeps salaries | A salary row | `UPDATE` and `DELETE` as the application role | Refused | No privilege; the owner's update refused by the guard | api |
| TC-PRL-007-05 | On screen | Human resources signed in; a demo file | "Nuevo salario", the date, amount and reason, "Guardar" | The history with the new row | | e2e |

---

### UC-PRL-008: Assign a guard to a post from a date

**Goal:** Human resources place a guard at a contract's post, so the guard's shifts there are its own (`TURNO`) and its pay and hours go to that contract's project.

**Description:** Slice 20b. For an `ACTIVO` `TURNOS` file: `contractLineId` names a `PUESTO` line of an `INSTITUCIONAL` customer's contract (UC-CLI-023), in force with its contract on `validFrom` (read and shared through `partners.api.CustomerContracts`); `validFrom` on or after the hire date and after the open assignment's own `validFrom`. The open assignment, if any, is ended the day before (`validTo` = `validFrom` − 1), and the new one opens. One open assignment per guard (a partial unique index). An assignment is never deleted.

| Field | Value |
|---|---|
| Primary Actor | Human resources (`payroll.employee`) |
| Trigger | "Asignar puesto" on the file's page |

**Preconditions:** Permission `payroll.employee`.

**Postconditions (Success):** The previous open assignment ended; a new `payroll_post_assignment` row; the file one version up; an `audit_event` `payroll_employee.assign_post` with the posts before and after.

**Rules:** BR-PRL-022

**Prototype:** "Cliente base" and "Turno" of `BT_EMPLOYEES` (hard-coded).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/employees/{id}/post-assignments` with `If-Match` (the file's) and `{contractLineId, validFrom}` |
| 2 | System | Locks the file; compares its version; checks it `ACTIVO` and `TURNOS` |
| 3 | System | Shares the line through `CustomerContracts.shareLine`; checks a `PUESTO` in force on `validFrom` |
| 4 | System | Ends the open assignment; inserts the new one; raises the file's version; writes the audit event |
| 5 | System | `201` with the file and its `ETag` |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.employee` |

**E2: Invalid body** (at Steps 2-4) `VALIDATION_FAILED` (BR-PRL-022)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A field missing (`REQUIRED`); `contractLineId` not a line of the company (`REFERENCE_NOT_FOUND`); `validFrom` before the hire date or not after the open assignment's start (`OUT_OF_RANGE`); the file `SALARIO_FIJO` (`NOT_ALLOWED_VALUE` on `contractLineId`). `400` |

**E3: File ended** (at Step 2) `PRL_EMPLOYEE_NOT_ACTIVE` (BR-PRL-019)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409`, `params.status` |

**E4: Not a post in force** (at Step 3) `PRL_POST_NOT_IN_FORCE` (BR-PRL-022)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The line is a `RENTA`, or it or its contract is not in force on `validFrom`, or its customer is not `INSTITUCIONAL`: `422` |

**E5: Not found, stale** (at Step 2) `RESOURCE_NOT_FOUND`, `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404`; `412`; `428` |

#### API Endpoint

`POST /api/v1/payroll/employees/{id}/post-assignments`: synchronous. **`If-Match` required** (the file's).

```json
{ "contractLineId": "0193…", "validFrom": "2026-12-01" }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `PRL_EMPLOYEE_NOT_ACTIVE` (409), `PRL_POST_NOT_IN_FORCE` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-008-01 | Assigned, then moved | A guard's file; two posts in force | Assign from 2026-11-01; then from 2026-12-01 to the other | `201` twice | The first ended 2026-11-30; one open; `audit_event` each | api |
| TC-PRL-008-02 | A rental, an ended contract, an administrator | A `RENTA` line; a contract ended; a `SALARIO_FIJO` file | Assign each | `422`, `422`, `400` | `PRL_POST_NOT_IN_FORCE` twice; `NOT_ALLOWED_VALUE` | api |
| TC-PRL-008-03 | A date before the open one, another tenant's line | An open assignment from 2026-12-01; a line of company B | From 2026-11-15; B's line | `400` twice | `OUT_OF_RANGE`; `REFERENCE_NOT_FOUND` | api |
| TC-PRL-008-04 | On screen | Human resources; the demo contract's post | "Asignar puesto", the post and date, "Guardar" | The file shows the post | | e2e |

---

### UC-PRL-009: End an employment

**Goal:** Human resources end a file with its date and reason, so no later run takes the employee.

**Description:** Slice 20a. For an `ACTIVO` file: `terminationDate` on or after the hire date and on or after the last salary's `validFrom`, `reason` 1 to 200 characters. The file turns `BAJA` for good (BR-PRL-019; a re-hire is not designed). From 20b the open post assignment ends on the termination date. A run of a period that ends on or after the termination date still takes the employee up to that date; a run of a later period does not (20d). The settlement (finiquito) waits for its own slice: until then a manual entry consumes the severance and vacation provisions (the list's decision 9). The employee partner keeps its status (`partners`' own, UC-SUP-015).

| Field | Value |
|---|---|
| Primary Actor | Human resources (`payroll.employee`) |
| Trigger | "Dar de baja" on the file's page |

**Preconditions:** Permission `payroll.employee`.

**Postconditions (Success):** The file `BAJA` with its date and reason, one version up; an `audit_event` `payroll_employee.terminate` (WARNING).

**Rules:** BR-PRL-019

**Prototype:** None.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/employees/{id}/termination` with `If-Match` and `{terminationDate, reason}` |
| 2 | System | Locks the file; compares its version; checks it `ACTIVO` |
| 3 | System | Checks the date; updates the file `BAJA`; writes the audit event |
| 4 | System | `200` with the file and its `ETag` |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.employee` |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-PRL-019)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A field missing; `terminationDate` before the hire date or the last salary's date, or (20b) before the open post assignment's start (`OUT_OF_RANGE`); `reason` too long. `400` |

**E3: Already ended** (at Step 2) `PRL_EMPLOYEE_NOT_ACTIVE` (BR-PRL-019)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409`, `params.status` `BAJA` |

**E4: Not found, stale** (at Step 2) `RESOURCE_NOT_FOUND`, `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404`; `412`; `428` |

#### API Endpoint

`POST /api/v1/payroll/employees/{id}/termination`: synchronous. **`If-Match` required.**

```json
{ "terminationDate": "2026-11-30", "reason": "Renuncia voluntaria" }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `PRL_EMPLOYEE_NOT_ACTIVE` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-009-01 | Ended | An active file | A date and reason | `200` | `BAJA` with them; `audit_event` `payroll_employee.terminate` WARNING; a later salary or change answers `PRL_EMPLOYEE_NOT_ACTIVE` | api |
| TC-PRL-009-02 | Date refused, ended twice | A file hired 2026-02-01; a `BAJA` file | 2026-01-31; end it again | `400`, `409` | `OUT_OF_RANGE`; `PRL_EMPLOYEE_NOT_ACTIVE` | api |
| TC-PRL-009-03 | The database keeps `BAJA` | A `BAJA` file | `UPDATE` its status back to `ACTIVO` as the application role | Refused by the guard | | api |
| TC-PRL-009-04 | On screen | Human resources; a demo file | "Dar de baja", date and reason, "Confirmar" | The file "Baja" | | e2e |

---

### UC-PRL-047: Open a pay period

**Goal:** Human resources open the period whose attendance and novedades they will record.

**Description:** Slice 20c. `kind` (`Q1`, `Q2`, `MES`) and `month` (`YYYY-MM`) name one period of the company (BR-PRL-021): `Q1` from the 1st to the 15th, `Q2` from the 16th to the month's end, `MES` the whole month; its dates never change. Opening one that exists answers it as it is (`200`), so two people opening it at once get the same period; a new one starts `ABIERTO`. The list's "created on demand" becomes this explicit act because every later endpoint names the period by its id.

| Field | Value |
|---|---|
| Primary Actor | Human resources (`payroll.attendance`) |
| Trigger | "Abrir período" on "Asistencia y novedades" |

**Preconditions:** Permission `payroll.attendance`.

**Postconditions (Success):** A `payroll_period` `ABIERTO` at `version` 1 and an `audit_event` `payroll_period.create`; or nothing when it existed.

**Rules:** BR-PRL-021

**Prototype:** V231's quincena selector (`btHalfDay`, `btInHalf`), a view of hard-coded days.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/periods` with `Idempotency-Key` and `{kind, month}` |
| 2 | System | Reads the body; inserts the period unless the company has it (`ON CONFLICT DO NOTHING`), then reads it |
| 3 | System | `201` with the period, `Location` and `ETag` (or `200` when it existed) |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.attendance` |

**E2: Invalid body** (at Step 2) `VALIDATION_FAILED` (BR-PRL-021)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A field missing (`REQUIRED`); `kind` outside its values (`NOT_ALLOWED_VALUE`); `month` not `YYYY-MM` (`INVALID_FORMAT`) or before 2000 or after next year (`OUT_OF_RANGE`); an unknown field. `400` |

#### Alternative Flows

**A1: The period exists** (at Step 2): `200` with it; no audit event.

#### API Endpoint

`POST /api/v1/payroll/periods`: synchronous. **`Idempotency-Key` required** (a create, `API_CONVENTIONS.md` section 8); a second key for the same kind and month answers the existing period, `200` (the OpenAPI document declares the `201` alone, whose body it shares, so the generated web client has one success type). The answer is UC-PRL-010's item.

```json
{ "kind": "Q1", "month": "2026-11" }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-047-01 | Opened, replayed, then again | none | `Q2` of 2026-02; the same key again; a new key | `201`, `201`, `200` | 2026-02-16 to 2026-02-28, `ABIERTO`; the same id; one `audit_event` | api |
| TC-PRL-047-02 | Every field error, no permission | none | `kind` `Q3`, `month` `2026-13`; a user without `payroll.attendance` | `400`, `403` | | api |

---

### UC-PRL-010: List pay periods with their novelty state

**Goal:** Human resources and the operations head find the periods and see which wait for validation.

**Description:** Slice 20c. Offset-paged list of the company's periods: kind, month, dates, `noveltyStatus`, who validated and when, the counts of attendance rows and novedades, and from 20d the runs. Filters: `month` (`YYYY-MM`), `kind`, `noveltyStatus` (repeatable). Default sort `-startDate`, then `kind`, then id. Open to a holder of `payroll.read`, `payroll.validate` or `payroll.attendance` (`@AuthenticatedOnly` with the check in the service, as UC-POS-008).

| Field | Value |
|---|---|
| Primary Actor | Operations head (`payroll.validate`) |
| Trigger | Opens "Asistencia y novedades" |

**Preconditions:** One of `payroll.read`, `payroll.validate`, `payroll.attendance`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-PRL-021, BR-PRL-023, BR-PRL-003, BR-PRL-004

**Prototype:** The quincena header of "Asistencia integrada" (`btAttendancePanel` L12671).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `GET /api/v1/payroll/periods?page=1&size=50` |
| 2 | System | Checks one of the three codes; reads the page with its total |
| 3 | System | `200` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.read` |

**E2: Invalid query** (at Step 1) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` |

#### API Endpoint

`GET /api/v1/payroll/periods`: synchronous; offset paging; filters `month`, `kind`, `noveltyStatus`; sortable `startDate`, default `-startDate`, then `kind`, then id. Each item names its validator and its reopener (`validatedByName`, `reopenedByName`, from `audit.api.ActorDirectory`) and says whether the caller is among its contributors (`contributed`: the web disables "Validar novedades" for them, BR-PRL-023); the contributors themselves are not sent.

```json
{ "items": [ { "id": "0193…", "kind": "Q1", "month": "2026-11", "startDate": "2026-11-01", "endDate": "2026-11-15",
               "noveltyStatus": "ABIERTO", "validatedBy": null, "validatedByName": null, "validatedAt": null,
               "reopenReason": null, "reopenedBy": null, "reopenedByName": null, "reopenedAt": null, "contributed": false,
               "attendanceRows": 42, "novelties": 1, "version": 3 } ],
  "page": 1, "size": 50, "total": 1 }
```

**Counts:** `COUNT` for the page (a few dozen periods a year). A period's rows are the sum of its imports' `row_count` (`attendance_import_period_idx`), not a `COUNT` of the rows: an import's `row_count` is proved at commit against its rows, a row enters only an import of its own transaction, and rows are never deleted nor moved (V20261211170500). Measured by `PeriodApiTest`'s volume test (`-PvolumeTests`, 2026-12-11) at 48 quincenas of about 9 000 rows (the launch tenant, 600 guards): a `COUNT` of a page of 50 periods' rows took 98.9 ms, above `db/CLAUDE.md`'s rule 3 (20 % of the 60 ms budget); the sum takes 0.18 ms, and the page of 50 through the API 4 to 6 ms (median of 5). The novedades per period by `COUNT` on `payroll_novelty_period_uq` (a few per employee).

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-010-01 | Default order, filters, the three permissions | Three periods, two of one month; users holding each code alone | Default; `noveltyStatus=VALIDADO`; each user | `200` | Newest first, `Q1` before `Q2` on a tie; the counts; each of the three users answered | api |
| TC-PRL-010-02 | Invalid sort, no permission, another tenant | A user with none of the codes; company B's periods | `sort=foo`; GET; company A lists | `400`, `403`, `200` | `SORT_FIELD_INVALID`; none of B's | api |

---

### UC-PRL-011: Import an attendance file for a period

**Goal:** Human resources load the attendance app's file of a period, so its shifts and reliefs are recorded once (c-123 a).

**Description:** Slice 20c (d-06 a, provisional: the app exports a file each quincena, its layout unknown). The browser reads the file (CSV by header name with aliases, like the SAT import) and sends its rows: `employeeCode`, `customerCode`, `contractReference`, `postNumber`, `date`, `start` and `end` (`HH:MM`, optional), `hours` (thousandths, 0 to 24 000), `kind` (`TURNO`, `RELEVO`), `status` (`PRESENTE`, `AUSENCIA`) and `restDay`; at most 2 500 rows, with the file's name and SHA-256 (slice 20c: the list's 10 000 does not fit the platform's 1 MB body limit, `API_CONVENTIONS.md` section 12; a row at its fields' maximums is about 355 bytes, so the web also refuses a request over 960 000 bytes, as UC-INT-002, and says to split the file by dates or customers: an import attaches its rows, so a quincena of the launch tenant, about 9 000 rows, comes in four imports). Every row is checked (BR-PRL-022): a known `TURNOS` labour file hired on or before the date and not terminated before it (`UNKNOWN_EMPLOYEE`; a `BAJA` file still takes its rows up to its termination date, slice 20c), of the period's frequency (a `QUINCENAL` file in a `Q1` or `Q2` period, a `MENSUAL` one in `MES`; otherwise `OUT_OF_PERIOD`), a known contract `PUESTO` line in force on the date (`UNKNOWN_POST`, resolved in one call to `partners.api.CustomerContracts.linesByRef`), for a `TURNO` the guard's assigned post that day (`NOT_ASSIGNED`), the date within the period (`OUT_OF_PERIOD`), the hours in range and an `AUSENCIA` with 0 hours (`HOURS_OUT_OF_RANGE`), and no second row of the same employee, date, post and kind in the file or the period (`DUPLICATE`). Any issue refuses the whole file with every row's issues (a row with several issues is listed once per issue; `row` is the row's index in the request, from 0); nothing is written. Otherwise the rows are attached (an import never replaces rows), each `holiday` taken from `tax.api.LegalCalendar` and never typed, and the importer joins the period's `contributors`. Only while the period is `ABIERTO` or `REABIERTO`.

| Field | Value |
|---|---|
| Primary Actor | Human resources (`payroll.attendance`) |
| Trigger | "Importar asistencia" on the period |

**Preconditions:** Permission `payroll.attendance`.

**Postconditions (Success):** An `attendance_import` and its `attendance_row`s; the period one version up; an `audit_event` `attendance_import.create` with the file's name, hash and row count.

**Rules:** BR-PRL-022, BR-PRL-008

**Prototype:** "Validar integración" over three simulated apps (`btAttendancePanel` L12671): not ported (d-06 a).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/periods/{id}/attendance` with `Idempotency-Key` and `{fileName, fileSha256, rows}` |
| 2 | System | Reads the body; locks the period `FOR NO KEY UPDATE`; checks its status |
| 3 | System | Resolves the codes, posts and assignments set-based; checks every row |
| 4 | System | Inserts the import and its rows with their holiday flag; adds the importer to the contributors; raises the period's version; writes the audit event |
| 5 | System | `201` with the import (its id, file name, hash, row count and the period's new `periodVersion`) |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.attendance` |

**E2: Invalid body** (at Step 2) `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `fileName` or `rows` missing, no rows or over 2 500 (`OUT_OF_RANGE`; a body over 1 MB is `413 PAYLOAD_TOO_LARGE` before it is read), `fileSha256` not 64 hex characters, a row's field missing or malformed (on `rows[n].<field>`). `400` |

**E3: Period frozen** (at Step 2) `PRL_PERIOD_STATUS_INVALID` (BR-PRL-023)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `VALIDADO`: `409`, `params.status` |

**E4: Rows refused** (at Step 3) `PRL_ATTENDANCE_ROW_INVALID` (BR-PRL-022)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422`, `params.rows` every `{row, issue}`; nothing written |

**E5: Not found, idempotency** (at Steps 1-2) `RESOURCE_NOT_FOUND`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404`; `422`; `409` |

#### Alternative Flows

**A1: The same request again** (at Step 1): the stored answer.

**A2: A row on a holiday or rest day** (at Step 4): flagged; it pays double from 20d (BR-PRL-024).

#### API Endpoint

`POST /api/v1/payroll/periods/{id}/attendance`: synchronous. **`Idempotency-Key` required.**

```json
{ "fileName": "asistencia-2026-11-q1.csv", "fileSha256": "…",
  "rows": [ { "employeeCode": "G-0101", "customerCode": "CLI-2026-000004", "contractReference": "C-01", "postNumber": 1,
              "date": "2026-11-02", "start": "06:00", "end": "18:00", "hours": 12000, "kind": "TURNO", "status": "PRESENTE",
              "restDay": false } ] }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `PRL_PERIOD_STATUS_INVALID` (409), `PRL_ATTENDANCE_ROW_INVALID` (422), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-011-01 | Imported, then the same request again | A guard assigned to a post; an open `Q1` | Three rows, one on 2026-11-01 (All Saints, a holiday) | `201` both | Three rows; the holiday flagged; the importer a contributor; one import on replay | api |
| TC-PRL-011-02 | Every row issue at once | As above; a second import | Rows: an unknown code, an unknown post, a `TURNO` at another post, 2026-11-20, 25 000 hours, a duplicate of an imported row | `422 PRL_ATTENDANCE_ROW_INVALID` | Six issues by row; nothing written | api |
| TC-PRL-011-03 | A relief anywhere, a frozen period | A guard assigned elsewhere; a `VALIDADO` period | A `RELEVO` at another post; any row | `201`, `409` | The relief taken; `PRL_PERIOD_STATUS_INVALID` | api |
| TC-PRL-011-04 | Imported on screen | Human resources; a guard of the spec's own on the hotel's first post; its own `Q1` of 2026-10 | "Importar asistencia", a CSV file of three rows | The marks in the matrix, the totals | | e2e |

---

### UC-PRL-012: See a period's attendance and novedades

**Goal:** Human resources and the operations head check a period's attendance by guard, by post and by day, and each employee's novedades, before the validation.

**Description:** Slice 20c. The period with its rows (employee code and name, customer, contract and post, date, kind, status, hours, rest day, holiday, correction reason), filtered by `employeeId` or `contractLineId`, ordered by employee code, date, post, kind, then id; the novedades per employee; and the totals per employee (shift hours, relief hours, absences, holiday hours). Not paged: one period's rows, about 9 000 a quincena at the launch tenant (four imports of UC-PRL-011's bound). Measured by `PeriodApiTest`'s volume test (2026-12-11): a quincena of 9 000 rows through the API in 77 to 85 ms (median of 5), above the 60 ms budget; recorded, not held to it, as a whole quincena's matrix is read when a person opens it (the filters `employeeId` and `contractLineId` bound it). The four imports that filled it took 176 to 233 ms each (2 100 to 2 400 rows, every row through `attendance_row_guard` and the duplicate check against the rows already there). No salary is shown, so the operations head sees attendance only (BR-PRL-019). Open to a holder of `payroll.attendance` or `payroll.validate`.

| Field | Value |
|---|---|
| Primary Actor | Operations head (`payroll.validate`) |
| Trigger | Opens a period |

**Preconditions:** `payroll.attendance` or `payroll.validate`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-PRL-022, BR-PRL-023

**Prototype:** The matrix of clients by days (`btAttendancePanel` L12671, `btMarkHtml` L12670), statuses VALIDADO, AUSENCIA, RELEVO and ROT: here `PRESENTE`, `AUSENCIA`, `RELEVO` (the kind) and the rest day; the matrix is drawn by the web from the rows.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `GET /api/v1/payroll/periods/{id}/attendance` |
| 2 | System | Checks a code; reads the period, its rows, novedades and totals; names from `partners` |
| 3 | System | `200` with `ETag` (the period's version) |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.attendance` |

**E2: Not found, bad filter** (at Step 2) `RESOURCE_NOT_FOUND`, `QUERY_PARAM_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404`; a filter not a UUID `400` |

#### API Endpoint

`GET /api/v1/payroll/periods/{id}/attendance`: synchronous; not paged; filters `employeeId`, `contractLineId`.

**Counts:** none stored; the totals are sums over the period's rows.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404), `QUERY_PARAM_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-012-01 | The rows, novedades and totals | An imported period with a relief, an absence and a novelty | GET; `employeeId` | `200` | The order; the totals; no salary field; the filter | api |
| TC-PRL-012-02 | The operations head, no permission, another tenant | A user with `payroll.validate` alone; one with `payroll.read` alone; company B's period | GET each | `200`, `403`, `404` | | api |
| TC-PRL-012-03 | The matrix on screen | The operations head | The demo period | The guards by day with their marks | | e2e |

---

### UC-PRL-013: Correct an attendance row

**Goal:** Human resources correct a row the file got wrong, with the reason.

**Description:** Slice 20c. A merge patch of `hours`, `status`, `kind`, `start`, `end`, `restDay` with a required `reason` (1 to 200), at the row's version, only while the period is `ABIERTO` or `REABIERTO`. The row is checked again (BR-PRL-022: a `TURNO` only at the guard's assigned post, the hours in range, no duplicate); the corrector joins the period's `contributors` and is the row's `lastChangedBy`. The period's version rises too, so a validator who read it before sees a conflict.

| Field | Value |
|---|---|
| Primary Actor | Human resources (`payroll.attendance`) |
| Trigger | "Corregir" on a row |

**Preconditions:** Permission `payroll.attendance`.

**Postconditions (Success):** The row one version up with its reason; the period one version up; an `audit_event` `attendance_row.update` with before and after.

**Rules:** BR-PRL-022, BR-PRL-023

**Prototype:** `btShowMark` L12717 shows a mark; nothing is corrected.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `PATCH /api/v1/payroll/periods/{id}/attendance/{rowId}` with `If-Match` (the row's) |
| 2 | System | Locks the period, then the row; compares the version; checks the status |
| 3 | System | Checks the row again; updates it; adds the contributor; writes the audit event |
| 4 | System | `200` with the row and its `ETag` |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.attendance` |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `reason` missing; a field malformed or unknown. `400` |

**E3: Period frozen** (at Step 2) `PRL_PERIOD_STATUS_INVALID` (BR-PRL-023)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409`, `params.status` |

**E4: Row refused** (at Step 3) `PRL_ATTENDANCE_ROW_INVALID` (BR-PRL-022)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422`, `params.rows` with row 0 |

**E5: Not found, stale** (at Step 2) `RESOURCE_NOT_FOUND`, `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A row of another period or company `404`; `412`; `428` |

#### API Endpoint

`PATCH /api/v1/payroll/periods/{id}/attendance/{rowId}`: synchronous, a merge patch. **`If-Match` required.**

```json
{ "hours": 8000, "reason": "Salida anticipada autorizada" }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `PRL_PERIOD_STATUS_INVALID` (409), `PRL_ATTENDANCE_ROW_INVALID` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-013-01 | Corrected | An imported row | New hours with a reason | `200` | The reason kept; the corrector a contributor; the period's version up; `audit_event` with before and after | api |
| TC-PRL-013-02 | Refused | A row; a `VALIDADO` period's row | A `TURNO` moved to `RELEVO` duplicating a row; any change on the frozen one; no reason | `422`, `409`, `400` | | api |
| TC-PRL-013-03 | Stale, another period | A row read before a change; a row id under another period | PATCH each | `412`, `404` | | api |

---

### UC-PRL-014: Record an employee's novedades of a period

**Goal:** Human resources record an employee's days of absence and vacation and the overtime and double hours of a period, mostly for staff on a fixed salary.

**Description:** Slice 20c. A whole replacement of the employee's novedades of the period: `AUSENCIA_DIAS`, `VACACION_DIAS`, `HORAS_EXTRA`, `HORAS_DOBLES`, each a quantity in thousandths (0 removes it; days up to the period's days, hours up to 24 000 a day of the period) with a `reason`, for an `ACTIVO` file (or one ended within the period) of the period's frequency (`NOT_ALLOWED_VALUE` on `employeeId` otherwise, slice 20c), at the period's version, while it is `ABIERTO` or `REABIERTO`. The answer is the employee's novedades now and the period's new version (`periodVersion`, also the `ETag`); they are replaced by deleting the employee's rows of the period and inserting the kept ones. Vacation days count against the balance (UC-PRL-005; a balance below zero is shown, not refused: the labour reviewer's point). The recorder joins the period's `contributors`.

| Field | Value |
|---|---|
| Primary Actor | Human resources (`payroll.attendance`) |
| Trigger | "Novedades" on an employee of the period |

**Preconditions:** Permission `payroll.attendance`.

**Postconditions (Success):** The employee's `payroll_novelty` rows replaced; the period one version up; an `audit_event` `payroll_novelty.update` with before and after.

**Rules:** BR-PRL-023, BR-PRL-011

**Prototype:** None: V231 hard-codes each employee's overtime (`BT_EMPLOYEES`).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `PUT /api/v1/payroll/periods/{id}/novelties/{employeeId}` with `If-Match` (the period's) and `{items}` |
| 2 | System | Locks the period; compares its version; checks the status and the file |
| 3 | System | Replaces the rows; adds the contributor; raises the period's version; writes the audit event |
| 4 | System | `200` with the employee's novedades and the period's new `ETag` |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.attendance` |

**E2: Invalid body** (at Step 2) `VALIDATION_FAILED` (BR-PRL-023)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A kind repeated (`NOT_UNIQUE`) or unknown; a quantity out of range; a reason missing for a quantity above 0; the employee id not a labour file of the company (`REFERENCE_NOT_FOUND`), or one ended before the period (`OUT_OF_RANGE`). `400` |

**E3: Period frozen** (at Step 2) `PRL_PERIOD_STATUS_INVALID` (BR-PRL-023)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409`, `params.status` |

**E4: Not found, stale** (at Step 2) `RESOURCE_NOT_FOUND`, `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404`; `412`; `428` |

#### API Endpoint

`PUT /api/v1/payroll/periods/{id}/novelties/{employeeId}`: synchronous; `{employeeId}` is the labour file's id. **`If-Match` required** (the period's).

```json
{ "items": [ { "kind": "HORAS_EXTRA", "quantity": 6000, "reason": "Inventario de cierre" },
             { "kind": "VACACION_DIAS", "quantity": 2000, "reason": "Vacaciones" } ] }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `PRL_PERIOD_STATUS_INVALID` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-014-01 | Recorded, then replaced | An open period; an administrator's file | Overtime and vacation; then absence alone | `200` twice | The second leaves one row; the vacation balance moves on the file; the recorder a contributor | api |
| TC-PRL-014-02 | Refused | A frozen period; an open one | Any; a kind twice; a file ended before the period | `409`, `400`, `400` | | api |
| TC-PRL-014-03 | On screen | Human resources; an administrator's file of the spec's own; its own `MES` of 2026-08 | "Registrar novedades", the employee, overtime, "Guardar novedades" | The employee's novedades | | e2e |

---

### UC-PRL-015: Validate a period's novedades

**Goal:** The operations head confirms a period's attendance and novedades; they freeze and become the verified hours payroll pays and billing bills (c-123 a).

**Description:** Slice 20c. At the period's version, while `ABIERTO` or `REABIERTO`, by a holder of `payroll.validate` who is none of the period's `contributors` (BR-PRL-023; the validation guard checks it in the database too). The period turns `VALIDADO` with who and when; its rows and novedades are frozen by their guards. From then `payroll.api.VerifiedHours` answers its hours (per guard, contract line and day). A period with no row and no novelty may be validated (a month of administrators alone).

| Field | Value |
|---|---|
| Primary Actor | Operations head (`payroll.validate`) |
| Trigger | "Validar novedades" on the period |

**Preconditions:** Permission `payroll.validate`.

**Postconditions (Success):** The period `VALIDADO`, one version up; an `audit_event` `payroll_period.validate` with its counts.

**Rules:** BR-PRL-023

**Prototype:** "Jefatura valida" (`PLANS27` L14828); V231's attendance shows a static "VALIDADO" mark.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/periods/{id}/validate` with `If-Match` |
| 2 | System | Locks the period; compares the version; checks the status and the caller against the contributors |
| 3 | System | Updates it `VALIDADO`; writes the audit event |
| 4 | System | `200` with the period and its `ETag` |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.validate` |

**E3: Not open** (at Step 2) `PRL_PERIOD_STATUS_INVALID` (BR-PRL-023)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Already `VALIDADO`: `409`, `params.status` |

**E4: A contributor** (at Step 2) `PRL_VALIDATOR_IS_CONTRIBUTOR` (BR-PRL-023)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`; ADMIN included |

**E5: Not found, stale** (at Step 2) `RESOURCE_NOT_FOUND`, `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404`; `412`; `428` |

#### API Endpoint

`POST /api/v1/payroll/periods/{id}/validate`: synchronous, no body. **`If-Match` required.**

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `PRL_PERIOD_STATUS_INVALID` (409), `PRL_VALIDATOR_IS_CONTRIBUTOR` (403), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-015-01 | Validated; the rows frozen | An imported period; a validator who did nothing in it | Validate; then a correction, a novelty and an import | `200`; then `409` three times | `VALIDADO` with who and when; `VerifiedHours` answers its hours; the guards refuse a direct `UPDATE` of a row | api |
| TC-PRL-015-02 | A contributor, twice | The importer holds `payroll.validate` too; a validated period | The importer validates; validate again | `403`, `409` | `PRL_VALIDATOR_IS_CONTRIBUTOR`; `PRL_PERIOD_STATUS_INVALID` | api |
| TC-PRL-015-03 | The database bars a contributor | A period with a contributor | `UPDATE` to `VALIDADO` with `validated_by` the contributor, as the owner | Refused by the guard | | api |
| TC-PRL-015-04 | On screen | The operations head; a `MES` of 2026-07 opened by human resources (reopened afterwards) | "Validar novedades", "Validar" | "Validado" | | e2e |

---

### UC-PRL-016: Reopen a validated period with a reason

**Goal:** The operations head reopens a validated period to correct it, while nothing uses its hours yet.

**Description:** Slice 20c. At the period's version, while `VALIDADO`, with a `reason` (1 to 200), by a holder of `payroll.validate`. Refused while a live run of the period is past `BORRADOR` (20d) or a live pre-invoice uses its hours (21a, through `payroll.api.AttendanceHolds`, implemented by `sales`; none wired answers no hold). The period turns `REABIERTO` with the reason, who and when; its rows and novedades may change again and it must be validated again (the same bar: the validator is no contributor). A draft run of the period keeps its figures until recomputed (20d).

| Field | Value |
|---|---|
| Primary Actor | Operations head (`payroll.validate`) |
| Trigger | "Reabrir" on a validated period |

**Preconditions:** Permission `payroll.validate`.

**Postconditions (Success):** The period `REABIERTO`, one version up; an `audit_event` `payroll_period.reopen` (WARNING) with the reason.

**Rules:** BR-PRL-023

**Prototype:** None.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/periods/{id}/reopen` with `If-Match` and `{reason}` |
| 2 | System | Locks the period; compares the version; checks it `VALIDADO` |
| 3 | System | Asks the runs and every `AttendanceHolds` for a hold |
| 4 | System | Updates it `REABIERTO`; writes the audit event |
| 5 | System | `200` with the period and its `ETag` |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.validate` |

**E2: Invalid body** (at Step 1) `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `reason` missing or too long. `400` |

**E3: Not validated** (at Step 2) `PRL_PERIOD_STATUS_INVALID` (BR-PRL-023)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409`, `params.status` |

**E4: In use** (at Step 3) `PRL_NOVELTIES_IN_USE` (BR-PRL-023)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409`, `params.reason` `RUN` or `BILL` |

**E5: Not found, stale** (at Step 2) `RESOURCE_NOT_FOUND`, `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404`; `412`; `428` |

#### API Endpoint

`POST /api/v1/payroll/periods/{id}/reopen`: synchronous. **`If-Match` required.**

```json
{ "reason": "Relevo no registrado el 12/11" }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `PRL_PERIOD_STATUS_INVALID` (409), `PRL_NOVELTIES_IN_USE` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-016-01 | Reopened, corrected, validated again | A validated period | Reopen; correct a row; validate by the same validator | `200` each | `REABIERTO` with the reason; `VALIDADO` again | api |
| TC-PRL-016-02 | Held | A validated period; a stub `AttendanceHolds` answering a hold | Reopen | `409 PRL_NOVELTIES_IN_USE` | `reason` `BILL` | api |
| TC-PRL-016-03 | Not validated, no reason | An open period | Reopen; reopen a validated one with no reason | `409`, `400` | | api |

---

## Use cases designed for slices 20d to 20g

These are written with the text of slice 20 (2026-12-11) and built in their stages; each stage completes its own error-code rows, entities and test details when it is built. The figures are computed as BR-PRL-024..031 state them.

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

### UC-PRL-018: List runs

**Goal:** Who prepares, approves or pays payroll finds its runs.

**Description:** Slice 20d. Offset-paged list: number, period, kind, frequency, status (`BORRADOR`, `EN_APROBACION`, `APROBADA`, `PAGADA`, `ANULADA`, `DESCARTADA`), totals, preparer. Filters `status`, `kind`, `periodId`, `year`; default sort `-number`, then id.

| Field | Value |
|---|---|
| Primary Actor | Finance manager (`payroll.read`) |
| Trigger | Opens "Planillas" |

**Preconditions:** Permission `payroll.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-PRL-030

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `GET /api/v1/payroll/runs` |
| 2 | System | `200` with the page |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` |

**E2: Invalid query** (at Step 1) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` |

#### API Endpoint

`GET /api/v1/payroll/runs`: synchronous; offset paging; sortable `number`, `periodStart`.

**Counts:** `COUNT` (a few dozen runs a year).

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-018-01 | Default order and filters | Three runs | Default; `status=APROBADA` | `200` | | api |
| TC-PRL-018-02 | Invalid sort | none | `sort=foo` | `400` | | api |

---

### UC-PRL-019: See a run

**Goal:** The approver checks a run whole before approving it.

**Description:** Slice 20d. The run with each employee's concepts (salary, overtime, double pay, relief, absences, bonus, IGSS, ISR, store deductions, net), the employer's contributions and provisions, the totals, the entry's preview grouped by account and dimensions (BR-PRL-031), the approval round, and the flags (salary or file changed since the last approved run, BR-PRL-020; a parameter `PENDIENTE`, BR-PRL-038).

| Field | Value |
|---|---|
| Primary Actor | Finance manager (`payroll.read`) |
| Trigger | Opens a run |

**Preconditions:** Permission `payroll.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-PRL-026, BR-PRL-031, BR-PRL-020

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

---

### UC-PRL-020: Recompute a draft run

**Goal:** Human resources compute a draft run again after a correction (a reopened and revalidated period, a salary, a rejected approval).

**Description:** Slice 20d. At the run's version, while `BORRADOR`, by the run's own preparer (a holder of `payroll.prepare` who is not the period's validator; another holder is refused `AUTH_FORBIDDEN`, so no one rewrites a draft he will later approve, BR-PRL-030); the period must be `VALIDADO` again. The lines are replaced as UC-PRL-017 computes them; the number stays.

| Field | Value |
|---|---|
| Primary Actor | Human resources (`payroll.prepare`) |
| Trigger | "Recalcular" on a draft run |

**Preconditions:** Permission `payroll.prepare`.

**Postconditions (Success):** The run's lines replaced, one version up; an `audit_event` `payroll_run.recompute` with the totals before and after.

**Rules:** BR-PRL-030

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/runs/{id}/recompute` with `If-Match` |
| 2 | System | Locks the period, then the run; checks; computes as UC-PRL-017; replaces the lines |
| 3 | System | `200` with the run |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` |

**E2: Not a draft, not validated, the validator, a parameter missing** (at Step 2) `PRL_RUN_STATUS_INVALID`, `PRL_NOVELTIES_NOT_VALIDATED`, `PRL_PREPARER_IS_VALIDATOR`, `PRL_LEGAL_PARAMETER_MISSING` (BR-PRL-030)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409`, `409`, `403`, `422` |

**E3: Not found, stale** (at Step 2) `RESOURCE_NOT_FOUND`, `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404`; `412`; `428` |

#### API Endpoint

`POST /api/v1/payroll/runs/{id}/recompute`: synchronous, no body. **`If-Match` required.**

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `PRL_RUN_STATUS_INVALID` (409), `PRL_NOVELTIES_NOT_VALIDATED` (409), `PRL_PREPARER_IS_VALIDATOR` (403), `PRL_LEGAL_PARAMETER_MISSING` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-020-01 | Recomputed after a correction | A draft run; the period reopened, corrected and validated | Recompute | `200` | The new figures; the same number | api |
| TC-PRL-020-02 | Refused | An approved run; a reopened period's draft | Recompute each | `409` twice | | api |

---

### UC-PRL-021: Submit a run for approval

**Goal:** Human resources send a draft run to Gerencia.

**Description:** Slice 20d. At the run's version, while `BORRADOR`; opens a `PAYROLL` round of one step (BR-APR-001); the run turns `EN_APROBACION`.

| Field | Value |
|---|---|
| Primary Actor | Human resources (`payroll.prepare`) |
| Trigger | "Enviar a aprobación" |

**Preconditions:** Permission `payroll.prepare`.

**Postconditions (Success):** The run `EN_APROBACION` with its round; an `audit_event` `payroll_run.submit`.

**Rules:** BR-PRL-030, BR-APR-001

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/runs/{id}/submit` with `If-Match` |
| 2 | System | Locks the period, then the run; opens the round; updates the status |
| 3 | System | `200` with the run |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` |

**E2: Not a draft** (at Step 2) `PRL_RUN_STATUS_INVALID` (BR-PRL-030)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409`, `params.status` |

**E3: Not found, stale** (at Step 2) `RESOURCE_NOT_FOUND`, `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404`; `412`; `428` |

#### API Endpoint

`POST /api/v1/payroll/runs/{id}/submit`: synchronous, no body. **`If-Match` required.**

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `PRL_RUN_STATUS_INVALID` (409), `PRL_ENTRY_TOO_LARGE` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-021-01 | Submitted | A draft run | Submit | `200` | `EN_APROBACION`; a round of one step | api |
| TC-PRL-021-02 | Twice | A submitted run | Submit | `409` | | api |

---

### UC-PRL-022: Approve a run, which posts its entry PL

**Goal:** Gerencia approves a submitted run; its entry posts.

**Description:** Slice 20d (20f adds the store deductions). At the run's version, while `EN_APROBACION`, by a holder of `payroll.approve` who is neither its preparer (the engine, BR-APR-002) nor the period's validator (the subject's bar, `Approvals.segregationOfDuties`). In one transaction: the run locked, the engine's step, from 20f `StoreCreditDeductions.apply` (a changed amount refuses with `PRL_DEDUCTION_CHANGED`), `Postings.post` of the entry PL (origin `PAYROLL`, document `PAYROLL_RUN`, dated on the period's end, BR-JRN-018; BR-PRL-031's lines; a role with no account refuses with the ledger's code), the run `APROBADA`.

| Field | Value |
|---|---|
| Primary Actor | Finance manager (`payroll.approve`) |
| Trigger | "Aprobar" on a submitted run |

**Preconditions:** Permission `payroll.approve`.

**Postconditions (Success):** The run `APROBADA` with its entry; the round closed; an `audit_event` `payroll_run.approve`.

**Rules:** BR-PRL-030, BR-PRL-031, BR-PRL-034, BR-APR-001, BR-COA-007, BR-JRN-016, BR-NUM-001

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/runs/{id}/approve` with `If-Match` |
| 2 | System | Locks the period, then the run; the engine's step; the bars |
| 3 | System | Posts the entry; updates the run; writes the audit event |
| 4 | System | `200` with the run and its entry's number |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` |

**E2: Not submitted** (at Step 2) `PRL_RUN_STATUS_INVALID` (BR-PRL-030)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` |

**E3: The preparer approves** (at Step 2) `APR_SEGREGATION_OF_DUTIES` (BR-APR-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` |

**E4: The validator approves** (at Step 2) `PRL_APPROVER_IS_VALIDATOR` (BR-PRL-030)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` |

**E5: A role without account, a closed period** (at Step 3) `PRL_SYSTEM_ACCOUNT_MISSING` (BR-COA-007) and the ledger's codes

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A role the entry posts to names no account: `422`, `params.role`; else as `Postings.post` answers; nothing written. The preview (UC-PRL-019) shows the roles with no account |

**E7: Too many lines** (at Step 3, and at the submission, UC-PRL-021) `PRL_ENTRY_TOO_LARGE` (BR-PRL-031, BR-JRN-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The entry PL, one line per role, branch, cost centre, business line and project, would hold more than 500 lines: `422`, `params.lines`, `params.maximum`; nothing is written and the run stays `EN_APROBACION`. Taken under the standing decision of 2026-12-11; a run over some 60 to 85 projects hits it, to be settled with the accountant (split the entry, or post the project split apart) |

**E6: A deduction changed** (at Step 3) `PRL_DEDUCTION_CHANGED` (BR-PRL-034)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409`, `params.employees` (from 20f) |

#### API Endpoint

`POST /api/v1/payroll/runs/{id}/approve`: synchronous, no body. **`If-Match` required.**

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `PRL_RUN_STATUS_INVALID` (409), `APR_SEGREGATION_OF_DUTIES` (422), `PRL_APPROVER_IS_VALIDATOR` (403), `PRL_SYSTEM_ACCOUNT_MISSING` (422), `PRL_ENTRY_TOO_LARGE` (422), `PRL_DEDUCTION_CHANGED` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-022-01 | Approved and posted | A submitted run; a third person | Approve | `200` | `APROBADA`; one PL entry that balances, its lines by role and project | api |
| TC-PRL-022-02 | The three people | The preparer; the validator | Approve each | `403` twice | | api |
| TC-PRL-022-03 | On screen | Gerencia | "Aprobar" | "Aprobada" with the entry | | e2e |
| TC-PRL-022-04 | The database refuses | The owner role breaks each guard: a status not allowed, a stamp copied wrongly, a voider who prepared the run, an entry that is not the run's own PL | Write each | Refused, with the guard's own text | | api |
| TC-PRL-022-05 | An entry over the cap | A run over so many projects that its entry would hold more than 500 lines | Approve | `422` `PRL_ENTRY_TOO_LARGE` with the count; the run stays `EN_APROBACION` | The unit test builds the entry and shows the cap is passed; the answer is the service's one check | api |

---

### UC-PRL-023: Reject a run with a reason

**Goal:** Gerencia sends a run back to draft.

**Description:** Slice 20d. While `EN_APROBACION`, by a holder of `payroll.approve` (the same bars as UC-PRL-022), with a `reason`; the round closes rejected and the run returns to `BORRADOR`, to be recomputed or discarded.

| Field | Value |
|---|---|
| Primary Actor | Finance manager (`payroll.approve`) |
| Trigger | "Rechazar" |

**Preconditions:** Permission `payroll.approve`.

**Postconditions (Success):** The run `BORRADOR`; the round rejected with its reason; an `audit_event` `payroll_run.reject`.

**Rules:** BR-PRL-030, BR-APR-001

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/runs/{id}/reject` with `If-Match` and `{reason}` |
| 2 | System | Locks the period, then the run; the engine's rejection; updates the run |
| 3 | System | `200` with the run |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` |

**E2: No reason, not submitted, a barred person** (at Step 2) `VALIDATION_FAILED`, `PRL_RUN_STATUS_INVALID`, `APR_SEGREGATION_OF_DUTIES`, `PRL_APPROVER_IS_VALIDATOR`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400`, `409`, `403`, `403` |

#### API Endpoint

`POST /api/v1/payroll/runs/{id}/reject`: synchronous. **`If-Match` required.**

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `PRL_RUN_STATUS_INVALID` (409), `APR_SEGREGATION_OF_DUTIES` (422), `PRL_APPROVER_IS_VALIDATOR` (403), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-023-01 | Rejected, resubmitted | A submitted run | Reject; recompute; submit | `200` each | A new round | api |
| TC-PRL-023-02 | No reason | A submitted run | Reject without one | `400` | | api |

---

### UC-PRL-024: Discard a draft run

**Goal:** Human resources drop a draft run, so the period may be prepared again.

**Description:** Slice 20d. While `BORRADOR`, at its version; the run turns `DESCARTADA` (its number kept) and no longer counts as live.

| Field | Value |
|---|---|
| Primary Actor | Human resources (`payroll.prepare`) |
| Trigger | "Descartar" |

**Preconditions:** Permission `payroll.prepare`.

**Postconditions (Success):** The run `DESCARTADA`; an `audit_event` `payroll_run.discard`.

**Rules:** BR-PRL-030

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/runs/{id}/discard` with `If-Match` |
| 2 | System | Locks the period, then the run; updates it |
| 3 | System | `200` |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` |

**E2: Not a draft** (at Step 2) `PRL_RUN_STATUS_INVALID` (BR-PRL-030)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` |

#### API Endpoint

`POST /api/v1/payroll/runs/{id}/discard`: synchronous, no body. **`If-Match` required.**

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `PRL_RUN_STATUS_INVALID` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-024-01 | Discarded, prepared again | A draft run | Discard; prepare the period | `200`, `201` | | api |

---

### UC-PRL-025: Void an approved, unpaid run

**Goal:** Gerencia undoes an approved run before it is paid.

**Description:** Slice 20d. While `APROBADA` and unpaid, by a holder of `payroll.void` other than its preparer (BR-APR-007), with a reason: `Postings.voidFor` reverses its entry (BR-JRN-019), and from 20f its store deductions are released. The run turns `ANULADA`; the period may be prepared again.

| Field | Value |
|---|---|
| Primary Actor | Finance manager (`payroll.void`) |
| Trigger | "Anular" |

**Preconditions:** Permission `payroll.void`.

**Postconditions (Success):** The run `ANULADA`; its entry reversed; an `audit_event` `payroll_run.void` (WARNING).

**Rules:** BR-PRL-032

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/runs/{id}/void` with `If-Match` and `{reason}` |
| 2 | System | Locks the period, then the run; checks; reverses the entry; updates the run |
| 3 | System | `200` |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` |

**E2: The preparer voids** (at Step 2) `JRN_VOID_BY_AUTHOR` (BR-PRL-032)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` |

**E3: Paid, not approved** (at Step 2) `PRL_RUN_PAID`, `PRL_RUN_STATUS_INVALID` (BR-PRL-032)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` |

**E4: A first half with a second half after it** (at Step 2) `PRL_BENEFIT_HALF_IN_USE` (BR-PRL-036, slice 20h)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A `FIRST_HALF` aguinaldo run is not voided while a live second half of its year pays one of its employees. `409`, `params.run` (the second half's id). The database proves it too (`payroll_run_benefit_agrees`) |

#### API Endpoint

`POST /api/v1/payroll/runs/{id}/void`: synchronous. **`If-Match` required.**

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `JRN_VOID_BY_AUTHOR` (403), `PRL_RUN_PAID` (409), `PRL_RUN_STATUS_INVALID` (409), `PRL_BENEFIT_HALF_IN_USE` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-025-01 | Voided | An approved run | Void by another person | `200` | The entry reversed | api |
| TC-PRL-025-02 | Refused | The preparer; a paid run (the paid half is slice 20e's, once a run can be paid) | Void each | `403`, `409` | | api |

---

### UC-PRL-026: Pay an approved run from a bank account

**Goal:** Treasury pays a run's whole net in one bank movement (c-124 b).

**Description:** Slice 20e. For an `APROBADA` run, unpaid, from an active GTQ bank account (`BankAccounts` shared, `markUsed`), only while every employee has verified bank details (BR-SUP-023): one EG entry (origin `PAYROLL`) debiting `SALARIES_PAYABLE` and crediting the bank's account on the payment's date. The run turns `PAGADA`; its number is the bank file's reference.

| Field | Value |
|---|---|
| Primary Actor | Treasury (`payroll.pay`) |
| Trigger | "Pagar planilla" |

**Preconditions:** Permission `payroll.pay`.

**Postconditions (Success):** A `payroll_payment` with its entry; the run `PAGADA`; an `audit_event` `payroll_payment.create`.

**Rules:** BR-PRL-033, BR-NUM-001

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/runs/{id}/payment` with `Idempotency-Key` and `{bankAccountId, date}` |
| 2 | System | Locks the period, then the run (it must be `APROBADA`), the employees in id order (their bank details verified, BR-SUP-023), the bank account (shared, `markUsed`); posts the entry EG (debit `SALARIES_PAYABLE` per branch, cost centre and business line of the run's lines, credit the bank) dated on the payment's date, not before the period's end (field `date`, `OUT_OF_RANGE`) |
| 3 | System | `201` with the run (`PAGADA`, its `payments` listing the payment), `ETag` the run's version; a run with a net of 0 answers `PRL_RUN_EMPTY` (built, slice 20e) |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` |

**E2: Not approved or paid** (at Step 2) `PRL_RUN_STATUS_INVALID` (BR-PRL-033)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` |

**E3: An inactive or foreign-currency account** (at Step 2) `VALIDATION_FAILED` (BR-PRL-033)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `REFERENCE_INACTIVE` or `NOT_ALLOWED_VALUE` on `bankAccountId`. `400` |

**E4: Bank details not verified** (at Step 2) `PRL_BANK_NOT_VERIFIED` (BR-PRL-033)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422`, `params.employees` |

**E5: A date before the period's end, or nothing to pay** (at Step 2) `VALIDATION_FAILED`, `PRL_RUN_EMPTY` (BR-PRL-033)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `OUT_OF_RANGE` on `date` (`400`); a run whose net is 0 answers `PRL_RUN_EMPTY` (`422`) |

#### API Endpoint

`POST /api/v1/payroll/runs/{id}/payment`: synchronous. **`Idempotency-Key` required.**

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `PRL_RUN_STATUS_INVALID` (409), `PRL_BANK_NOT_VERIFIED` (422), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-026-01 | Paid | An approved run, all details verified | Pay | `201` | One EG entry for the net; `PAGADA` | api |
| TC-PRL-026-02 | Unverified details | One employee unverified | Pay | `422` | Its code | api |
| TC-PRL-026-03 | The database's guards | Owner SQL breaking each clause of the payment's guard and agreement | Write | Refused with the clause's own text | Nothing commits; no payment of a run that is not approved, of another net, before its period's end, from an inactive or foreign-currency account, with another document's entry, or voided alone; the run `PAGADA` exactly while one live payment stands | api |

---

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

### UC-PRL-028: Payslips to print and sign

**Goal:** Each employee gets a payslip with every concept and a signature line.

**Description:** Slice 20e. For an `APROBADA` or `PAGADA` run: one page per employee (V231's "Imprimir / PDF"), filtered by `employeeId`.

| Field | Value |
|---|---|
| Primary Actor | Payroll reader (`payroll.read`) |
| Trigger | "Boletas" |

**Preconditions:** Permission `payroll.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-PRL-033

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `GET /api/v1/payroll/runs/{id}/payslips` |
| 2 | System | `200` with the payslips |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` |

**E2: A draft** (at Step 1) `PRL_RUN_STATUS_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` |

#### API Endpoint

`GET /api/v1/payroll/runs/{id}/payslips`: synchronous.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404), `PRL_RUN_STATUS_INVALID` (409).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-028-01 | The payslips | An approved run | GET | `200` | One per employee, its net the run's | api |

---

### UC-PRL-029: Void a run's payment

**Goal:** Treasury's error is undone: the payment's entry reversed, the run back to `APROBADA`.

**Description:** Slice 20e. By a holder of `payroll.void` other than the payment's recorder, with a reason; refused while its entry is matched in a closed reconciliation (`EntryVoidHolds`, BR-TRE-013).

| Field | Value |
|---|---|
| Primary Actor | Finance manager (`payroll.void`) |
| Trigger | "Anular pago" |

**Preconditions:** Permission `payroll.void`.

**Postconditions (Success):** The payment voided, its entry reversed; the run `APROBADA`; an `audit_event` `payroll_payment.void` (WARNING).

**Rules:** BR-PRL-033

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/runs/{id}/payment/void` with `If-Match` and `{reason}` |
| 2 | System | Locks the period, then the run (it must be `PAGADA`); refuses the payment's recorder; `Postings.voidFor` reverses the entry; the payment `ANULADO` and the run back to `APROBADA`, which may be paid again |
| 3 | System | `200` with the run (its `payments` list both), `ETag` its version |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` |

**E2: The recorder, reconciled** (at Step 2) `JRN_VOID_BY_AUTHOR`, `TRE_ENTRY_RECONCILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` `JRN_VOID_BY_AUTHOR` (the registry's status), `409` `TRE_ENTRY_RECONCILED` |

#### API Endpoint

`POST /api/v1/payroll/runs/{id}/payment/void`: synchronous. **`If-Match` required.**

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `JRN_VOID_BY_AUTHOR` (403), `TRE_ENTRY_RECONCILED` (409), `PRL_RUN_STATUS_INVALID` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-029-01 | Voided | A paid run | Void by another person | `200` | `APROBADA`; the entry reversed | api |

---

### UC-PRL-030: Record a month's IGSS (with INTECAP) or IRTRA payment

**Goal:** Treasury records what a month's approved runs owe the IGSS or the IRTRA, for Gerencia to approve.

**Description:** Slice 20g. `kind` (`IGSS`, `IRTRA`), `month`, `bankAccountId`, `date` and the optional bank reference; the amount is what the month's approved runs owe of the kind less what was paid, never typed; one live per kind and month. Numbered `PCS`; it waits for a `PAYROLL_CONTRIBUTION` round of one step (BR-APR-001; the coordinator's override of 2026-12-11) and posts nothing until approved (UC-PRL-045). Its due date, the 20th of the next month, is shown and blocks nothing.

| Field | Value |
|---|---|
| Primary Actor | Treasury (`payroll.pay`) |
| Trigger | "Registrar pago de cuotas" |

**Preconditions:** Permission `payroll.pay`.

**Postconditions (Success):** A `payroll_contribution_payment` `PENDIENTE_APROBACION` with its round; an `audit_event` `payroll_contribution.create`.

**Rules:** BR-PRL-035, BR-APR-001, BR-NUM-002, BR-TAX-017, BR-TAX-019

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/contribution-payments` with `Idempotency-Key` |
| 2 | System | Computes what is due; checks no live payment; takes the `PCS` number; opens the round |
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

#### API Endpoint

`POST /api/v1/payroll/contribution-payments`: synchronous. **`Idempotency-Key` required.**

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `PRL_CONTRIBUTION_NOTHING_DUE` (422), `PRL_CONTRIBUTION_EXISTS` (409), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-030-01 | Recorded | A month's approved runs | IGSS | `201` | The worker's and employer's shares with INTECAP; no entry yet | api |
| TC-PRL-030-02 | Twice, nothing due | A live payment; a month with no run | Record each | `409`, `422` | | api |

---

### UC-PRL-045: Approve a contribution payment, which posts its entry EG

**Goal:** Gerencia approves a recorded contribution payment; it posts.

**Description:** Slice 20g (the coordinator's override of 2026-12-11). While `PENDIENTE_APROBACION`, by a holder of `payroll.approve` other than its recorder (BR-APR-002): the engine's step, then one EG entry (origin `PAYROLL`) debiting the liability roles (`IGSS_EMPLOYEE_PAYABLE` and `IGSS_EMPLOYER_PAYABLE`, or `IRTRA_PAYABLE`) and crediting the bank, on the payment's date; the payment turns `APROBADO`.

| Field | Value |
|---|---|
| Primary Actor | Finance manager (`payroll.approve`) |
| Trigger | "Aprobar" on a contribution payment |

**Preconditions:** Permission `payroll.approve`.

**Postconditions (Success):** The payment `APROBADO` with its entry; an `audit_event` `payroll_contribution.approve`.

**Rules:** BR-PRL-035, BR-APR-001, BR-NUM-001

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/contribution-payments/{id}/approve` with `If-Match` |
| 2 | System | Locks the payment; the engine's step; posts |
| 3 | System | `200` |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` |

**E2: The recorder approves** (at Step 2) `APR_SEGREGATION_OF_DUTIES` (BR-PRL-035)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` |

**E3: Not pending** (at Step 2) `PRL_CONTRIBUTION_STATUS_INVALID` (BR-PRL-035)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` |

#### API Endpoint

`POST /api/v1/payroll/contribution-payments/{id}/approve`: synchronous, no body. **`If-Match` required.**

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `APR_SEGREGATION_OF_DUTIES` (422), `PRL_CONTRIBUTION_STATUS_INVALID` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-045-01 | Approved and posted | A recorded IGSS payment | Approve by another person | `200` | One EG entry | api |
| TC-PRL-045-02 | The recorder | A recorded payment | The recorder approves | `403` | | api |

---

### UC-PRL-046: Reject a contribution payment with a reason

**Goal:** Gerencia refuses a recorded contribution payment.

**Description:** Slice 20g. While `PENDIENTE_APROBACION`, by a holder of `payroll.approve` other than its recorder, with a reason; the payment turns `RECHAZADO` (its number kept, no longer live) and posts nothing.

| Field | Value |
|---|---|
| Primary Actor | Finance manager (`payroll.approve`) |
| Trigger | "Rechazar" |

**Preconditions:** Permission `payroll.approve`.

**Postconditions (Success):** The payment `RECHAZADO`; an `audit_event` `payroll_contribution.reject`.

**Rules:** BR-PRL-035, BR-APR-001

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/contribution-payments/{id}/reject` with `If-Match` and `{reason}` |
| 2 | System | Locks; the engine's rejection; updates |
| 3 | System | `200` |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` |

**E2: No reason, the recorder, not pending** (at Step 2) `VALIDATION_FAILED`, `APR_SEGREGATION_OF_DUTIES`, `PRL_CONTRIBUTION_STATUS_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400`, `403`, `409` |

#### API Endpoint

`POST /api/v1/payroll/contribution-payments/{id}/reject`: synchronous. **`If-Match` required.**

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `APR_SEGREGATION_OF_DUTIES` (422), `PRL_CONTRIBUTION_STATUS_INVALID` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-046-01 | Rejected, recorded again | A recorded payment | Reject; record again | `200`, `201` | | api |

---

### UC-PRL-031: List contribution payments

**Goal:** Treasury and the readers see the contribution payments.

**Description:** Slice 20g. Offset-paged; filters `kind`, `month`, `status`; default sort `-month`, then `kind`, then id. Open to `payroll.read` or `payroll.pay`.

| Field | Value |
|---|---|
| Primary Actor | Treasury (`payroll.pay`) |
| Trigger | Opens "Pagos de cuotas" |

**Preconditions:** `payroll.read` or `payroll.pay`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-PRL-035

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `GET /api/v1/payroll/contribution-payments` |
| 2 | System | `200` |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` |

**E2: Invalid query** (at Step 1) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` |

#### API Endpoint

`GET /api/v1/payroll/contribution-payments`: synchronous; offset paging.

**Counts:** `COUNT` (two a month).

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-031-01 | Default order | Three payments | Default | `200` | | api |

---

### UC-PRL-042: See a contribution payment

**Goal:** One payment whole: its amounts per share, its runs, its round and entry.

**Description:** Slice 20g (split from the list's UC-PRL-031).

| Field | Value |
|---|---|
| Primary Actor | Treasury (`payroll.pay`) |
| Trigger | Opens a payment |

**Preconditions:** `payroll.read` or `payroll.pay`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-PRL-035

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `GET /api/v1/payroll/contribution-payments/{id}` |
| 2 | System | `200` with `ETag` |

#### Error Flows

**E1: No permission, not found** (at Step 1) `AUTH_FORBIDDEN`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `404` |

#### API Endpoint

`GET /api/v1/payroll/contribution-payments/{id}`: synchronous.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-042-01 | Seen | A payment | GET | `200` | | api |

---

### UC-PRL-043: What a month owes of IGSS and IRTRA

**Goal:** Treasury sees what to pay before recording it.

**Description:** Slice 20g (split from the list's UC-PRL-031). `month` required: per kind, what the month's approved runs owe, what live payments cover and the rest, with the due date.

| Field | Value |
|---|---|
| Primary Actor | Treasury (`payroll.pay`) |
| Trigger | "Pagos de cuotas", a month |

**Preconditions:** `payroll.read` or `payroll.pay`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-PRL-035

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `GET /api/v1/payroll/contribution-payments/due?month=2026-11` |
| 2 | System | `200` |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` |

**E2: No month** (at Step 1) [api] `QUERY_PARAM_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` |

#### API Endpoint

`GET /api/v1/payroll/contribution-payments/due?month=YYYY-MM`: synchronous.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-043-01 | Owed less paid | Approved runs; an IGSS payment | GET | `200` | IGSS 0 left, IRTRA all | api |

---

### UC-PRL-032: Void a contribution payment

**Goal:** A mistaken contribution payment is undone.

**Description:** Slice 20g. An `APROBADO` payment, by a holder of `payroll.void` other than its recorder, with a reason; its entry reversed; refused while matched in a closed reconciliation (BR-TRE-013).

| Field | Value |
|---|---|
| Primary Actor | Finance manager (`payroll.void`) |
| Trigger | "Anular" |

**Preconditions:** Permission `payroll.void`.

**Postconditions (Success):** The payment `ANULADO`; an `audit_event` `payroll_contribution.void` (WARNING).

**Rules:** BR-PRL-035

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/contribution-payments/{id}/void` with `If-Match` and `{reason}` |
| 2 | System | Locks; `Postings.voidFor`; updates |
| 3 | System | `200` |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` |

**E2: The recorder, reconciled, not approved** (at Step 2) `JRN_VOID_BY_AUTHOR`, `TRE_ENTRY_RECONCILED`, `PRL_CONTRIBUTION_STATUS_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `409`, `409` |

#### API Endpoint

`POST /api/v1/payroll/contribution-payments/{id}/void`: synchronous. **`If-Match` required.**

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `JRN_VOID_BY_AUTHOR` (403), `TRE_ENTRY_RECONCILED` (409), `PRL_CONTRIBUTION_STATUS_INVALID` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-032-01 | Voided | An approved payment | Void by another person | `200` | Reversed | api |

---

### UC-PRL-033: Salary book of a year

**Goal:** The salary book the Labour Code requires, per employee, to print and export.

**Description:** Slice 20g. `year` required; per employee and run, every concept of the approved runs (BR-PRL-015); `format=csv` gives the CSV.

| Field | Value |
|---|---|
| Primary Actor | Payroll reader (`payroll.read`) |
| Trigger | "Reportes de nómina", "Libro de salarios" |

**Preconditions:** Permission `payroll.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-PRL-015

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `GET /api/v1/payroll/reports/salary-book?year=2026` |
| 2 | System | `200` |

#### Error Flows

**E1: No permission, no year** (at Step 1) `AUTH_FORBIDDEN`, `QUERY_PARAM_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `400` |

#### API Endpoint

`GET /api/v1/payroll/reports/salary-book?year=YYYY[&format=csv]`: synchronous.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-033-01 | The book | Two approved runs | GET; CSV | `200` | Each employee's rows; a voided run left out | api |

---

### UC-PRL-034: The month's IGSS payroll

**Goal:** The file for the IGSS filing of a month.

**Description:** Slice 20g. `month` required: per employee, IGSS number, the base and the worker's and employer's shares of the month's approved runs; `format=csv` for the filing (its layout a client point).

| Field | Value |
|---|---|
| Primary Actor | Payroll reader (`payroll.read`) |
| Trigger | "Reportes de nómina", "Planilla IGSS" |

**Preconditions:** Permission `payroll.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-TAX-017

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

`GET /api/v1/payroll/reports/igss?month=YYYY-MM[&format=csv]`: synchronous.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-034-01 | The month | Two approved runs of the month | GET | `200` | The totals equal the runs' | api |

---

### UC-PRL-035: ISR on salaries: a month's total

**Goal:** The ISR withheld on salaries in a month, typed into 14h's SAT payment.

**Description:** Slice 20g (split: the certificate is UC-PRL-044). `month` required: per employee and in total, the ISR the month's approved runs withheld (BR-PRL-028).

| Field | Value |
|---|---|
| Primary Actor | Payroll reader (`payroll.read`) |
| Trigger | "Reportes de nómina", "ISR asalariados" |

**Preconditions:** Permission `payroll.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-PRL-016, BR-PRL-028, BR-TAX-012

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

### UC-PRL-044: An employee's yearly ISR certificate

**Goal:** The certificate of the ISR withheld from an employee in a year.

**Description:** Slice 20g (split from the list's UC-PRL-035). `employeeId` and `year` required: the year's taxable income, deductions, tax and withholdings (BR-PRL-016); a print view.

| Field | Value |
|---|---|
| Primary Actor | Payroll reader (`payroll.read`) |
| Trigger | The file's page, "Constancia ISR" |

**Preconditions:** Permission `payroll.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-PRL-016

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `GET /api/v1/payroll/reports/isr-certificate?employeeId=…&year=2026` |
| 2 | System | `200` |

#### Error Flows

**E1: No permission, missing parameter, unknown employee** (at Step 1) `AUTH_FORBIDDEN`, `QUERY_PARAM_INVALID`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `400`, `404` |

#### API Endpoint

`GET /api/v1/payroll/reports/isr-certificate?employeeId=&year=`: synchronous.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-044-01 | The certificate | A year's approved runs | GET | `200` | The withholdings sum to the year's | api |

---

## Implementation Status

| UC | Status |
|---|---|
| UC-PRL-001 | Implemented (backend and web, slice 20a, 2026-12-11) |
| UC-PRL-002 | Implemented (backend and web, slice 20a, 2026-12-11) |
| UC-PRL-003 | Implemented (backend and web, slice 20a, 2026-12-11) |
| UC-PRL-004 | Implemented (backend and web, slice 20a, 2026-12-11) |
| UC-PRL-005 | Implemented (backend and web, slice 20a, 2026-12-11) |
| UC-PRL-006 | Implemented (backend and web, slice 20a, 2026-12-11) |
| UC-PRL-007 | Implemented (backend and web, slice 20a, 2026-12-11) |
| UC-PRL-008 | Implemented (backend and web, slice 20b, 2026-12-11) |
| UC-PRL-009 | Implemented (backend and web, slice 20a, 2026-12-11) |
| UC-PRL-010 | Implemented (backend and web, slice 20c, 2026-12-11) |
| UC-PRL-011 | Implemented (backend and web, slice 20c, 2026-12-11) |
| UC-PRL-012 | Implemented (backend and web, slice 20c, 2026-12-11) |
| UC-PRL-013 | Implemented (backend and web, slice 20c, 2026-12-11) |
| UC-PRL-014 | Implemented (backend and web, slice 20c, 2026-12-11) |
| UC-PRL-015 | Implemented (backend and web, slice 20c, 2026-12-11) |
| UC-PRL-016 | Implemented (backend and web, slice 20c, 2026-12-11) |
| UC-PRL-017 | Implemented (backend and web, slice 20d, 2026-12-11; the kinds AGUINALDO and BONO14 in 20h) |
| UC-PRL-018 | Implemented (backend and web, slice 20d, 2026-12-11) |
| UC-PRL-019 | Implemented (backend and web, slice 20d, 2026-12-11) |
| UC-PRL-020 | Implemented (backend and web, slice 20d, 2026-12-11) |
| UC-PRL-021 | Implemented (backend and web, slice 20d, 2026-12-11) |
| UC-PRL-022 | Implemented (backend and web, slice 20d, 2026-12-11) |
| UC-PRL-023 | Implemented (backend and web, slice 20d, 2026-12-11) |
| UC-PRL-024 | Implemented (backend and web, slice 20d, 2026-12-11) |
| UC-PRL-025 | Implemented (backend and web, slice 20d, 2026-12-11) |
| UC-PRL-026 | Implemented (backend and web, slice 20e, 2026-12-12) |
| UC-PRL-027 | Implemented (backend and web, slice 20e, 2026-12-12) |
| UC-PRL-028 | Implemented (backend and web, slice 20e, 2026-12-12) |
| UC-PRL-029 | Implemented (backend and web, slice 20e, 2026-12-12) |
| UC-PRL-030 | Designed (slice 20g, 2026-12-11) |
| UC-PRL-031 | Designed (slice 20g, 2026-12-11) |
| UC-PRL-032 | Designed (slice 20g, 2026-12-11) |
| UC-PRL-033 | Designed (slice 20g, 2026-12-11) |
| UC-PRL-034 | Designed (slice 20g, 2026-12-11) |
| UC-PRL-035 | Designed (slice 20g, 2026-12-11) |
| UC-PRL-041 | Implemented (backend and web, slice 20a, 2026-12-11) |
| UC-PRL-042 | Designed (slice 20g, 2026-12-11) |
| UC-PRL-043 | Designed (slice 20g, 2026-12-11) |
| UC-PRL-044 | Designed (slice 20g, 2026-12-11) |
| UC-PRL-045 | Designed (slice 20g, 2026-12-11) |
| UC-PRL-046 | Designed (slice 20g, 2026-12-11) |
| UC-PRL-047 | Implemented (backend and web, slice 20c, 2026-12-11) |
