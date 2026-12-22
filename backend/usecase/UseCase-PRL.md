# UseCase-PRL

## Module Overview

Payroll of all staff (slice 20, gap G-48, c-121 b; the 20-21 list taken under the user's standing decision of 2026-12-11, text written with stage 20a). Guards (`TURNOS`) are paid from their attendance and shifts; administrators (`SALARIO_FIJO`) on a fixed salary with their novedades. The flow:

1. **Labour files** (20a): each employee partner (`partners.api.Employees`, slice 14b stage 4) gets one labour file with its scheme, frequency, work centre and dated salaries; the legal rates and amounts are rows of `legal_parameter` (ADR-0012 as amended), shown on "Reglas Guatemala".
2. **Posts** (20b): a guard is assigned to a contract's post (`partners`' `customer_contract_line`, UC-CLI-023).
3. **Attendance and novedades** (20c): a period's attendance file is imported and corrected, the novedades recorded, and another person validates them; the validated hours are what payroll pays and billing bills (`payroll.api.VerifiedHours`, c-123 a).
4. **The run** (20d; **V338:Q5 (2026-12-19, T-PRL-RUN RUN-1, built): no month-end close, a run is paid by payment lots (UC-PRL-074), held cases (UC-PRL-075..080) and a wider bar on the makers; UC-PRL-049 retired**; its flow reworked by T-PRL P1, R-39, **built 2026-12-14**): prepared by RRHH on a validated period and submitted (`EN_REVISION`), reviewed by the accountant (`VALIDADA`, UC-PRL-048), approved by Gerencia (`APROBADA`, UC-PRL-022), closed by the accountant, which posts its entry PL (`CERRADA`, UC-PRL-049), then paid by treasury (`PAGADA`, UC-PRL-026), a fourth person (R-48). A return with a reason sends the run to `BORRADOR` (UC-PRL-023). The slice 20d flow, now superseded, was: prepared, submitted, approved by Gerencia, which posted the entry. 20e pays it (T-PRL P1: one bank transfer and a cheque per employee paid by cheque, a bank file of the transfer employees, the payslips); 20f deducted associates' store credit (removed by V270 slice A3, 2026-12-15: payroll deducts nothing of the store credit, BR-SAL-048); 20g pays the IGSS and IRTRA and gives the reports; 20h adds the aguinaldo and Bono 14 runs. "Lotes de nómina" (UC-PRL-050) lists the batches waiting for payment and the paid ones. **T-PRL P2 (R-44, R-45, R-46, N-36, N-45; built 2026-12-14):** the frequency `MENSUAL_ANTICIPO` for `SALARIO_FIJO` files (an `ANTICIPO` run on `Q1`, paid from `APROBADA`, and a `MES` settlement that nets it as `ANTICIPO_APLICADO`, UC-PRL-017), provisions at V270's exact fractions (the rates leave the settings, UC-PRL-001, UC-PRL-041), the new account role `PAYROLL_ADVANCES` (112040113, the user's decision T-PRL D-1; BR-COA-007), and the PL balanced per business line × cost centre (BR-PRL-041); the use cases UC-PRL-001, 003, 006, 017, 019, 026, 029, 041, 047, 049 and 050 carry the revisions.
5. **Pay changes, concepts, loans and staff documents** (T-PRL P3: N-37, N-38, N-40, R-37, R-38, R-43; built 2026-12-15): every salary after the file's first and every pay concept (commission, extra bonus, productivity incentive, the incentive opt-in, a loan, an association fee) is a pay change that a holder of `payroll_change.approve` other than the proposer approves (UC-PRL-051..054, a `PAYROLL_CHANGE` round of one step, ADR-0017 amendment 20), which retires UC-PRL-007; the loans are listed (UC-PRL-055); the staff documents (contract, paid leave, unpaid absence, suspension) are recorded and approved by another person with no round (UC-PRL-056..059). The run reads the concepts, the deductions, the contribution base and the documents' days (UC-PRL-017), is not submitted while a change or document is pending (UC-PRL-021) and the close lowers the loans (UC-PRL-049). UC-PRL-005, 015, 019, 021 and 025 carry the revisions.
6. **Benefit accounts** (T-PRL P4: N-41, N-42, N-43, N-44, R-47 and the user's decision T-PRL D-2; built 2026-12-15): an account for each employee, benefit and cycle, a read with no movement table (UC-PRL-060, BR-PRL-048): approved openings (UC-PRL-061..063, which post nothing) plus the provisions accrued less what was paid. A cash application of aguinaldo, Bono 14 or severance is requested by human resources, approved by the finance manager and paid by Treasury (UC-PRL-067..071, BR-PRL-050; severance at any time, provisional on open conflict #41) and voided by someone other than the payer (UC-PRL-072); the 20h run nets the applications it finds paid (UC-PRL-017, UC-PRL-049, UC-PRL-025; BR-PRL-036). Vacation accrues 1.25 days a month and may be taken as it accrues (BR-PRL-049, provisional on open conflict #40; UC-PRL-014, UC-PRL-005). The reports: a month's provisions (UC-PRL-064), every employee's balances (UC-PRL-065), payroll's event log (UC-PRL-066) and the salary book's yearly page (UC-PRL-033). The file gains its extra fields (UC-PRL-003, UC-PRL-005, UC-PRL-006) and the settings the employer's IGSS number (UC-PRL-001, UC-PRL-041, UC-PRL-034).

Module `payroll` (package `com.bbacore.payroll`, sub-packages `prl.settings`, `prl.employee`, `prl.attendance`, later `prl.run`); web area `payroll` (routes under `/nomina`). Payroll reads employees through `partners.api.Employees` (`find`, `byIds`, `share`, `lock`, `EmployeeRef`; UC-SUP-010..015, BR-SUP-023), contract lines through `partners.api.CustomerContracts` (20b), dimensions through `org.api.Dimensions`, holidays through `tax.api.LegalCalendar` and legal values through `tax.api.LegalParameters`. It never reads `sales`: billing reads payroll through `payroll.api.VerifiedHours`, and `sales` implements `payroll.api.AttendanceHolds` (21a); slice 20f's `payroll.api.StoreCreditDeductions` and the read of `payroll.api.EmployeeFiles` by `sales` (UC-SAL-047) were removed by V270 slice A3. Stage 20d adds the edges `payroll → numbering`, `payroll → approval` and `payroll → treasury` (the module table of `backend/CLAUDE.md`).

Every rule of slice 20 is Draft with **the labour reviewer: pendiente** (c-15, c-55 a). Provisional points: d-06 a (the attendance file), a-71 a (the accounts and provisions), a-72 a (BBA computes the ISR on salaries).

## Entities

| Table | Owner | Scope | Notes |
|---|---|---|---|
| `legal_parameter` | `tax` | Shared by every company: no `tenant_id`, no RLS; the application role only reads it | ADR-0012 as amended (2026-12-11, provisional). `key`, `valid_from`, `valid_to`, `value` (bigint), `unit` (`CENTS`, `BP`, `THOUSANDTHS`), `rule_id`, `citation`, `review` (`PENDIENTE`, `FIRMADO`), `reviewed_by`, `reviewed_on`. No two rows of a key overlap (a constraint trigger). Loaded by migration from `BR-TAX.md` and `BR-PRL.md` |
| `payroll_settings` | `payroll` | Tenant, RLS | One row per company, created by the first change (UC-PRL-041); standard columns. `hour_divisor` (240), `aguinaldo_bp` (833), `bono14_bp` (833), `severance_bp` (972), `vacation_bp` (417), `default_frequency` (`QUINCENAL`). T-PRL P2 (R-45, built 2026-12-14): the four `*_bp` columns stay, unread (provisions are V270's fractions, BR-PRL-029), and leave UC-PRL-001 and UC-PRL-041; they are dropped when a-71 is answered. T-PRL P4 (built 2026-12-15): `employer_igss_number` (digits, 1 to 20; UC-PRL-001, UC-PRL-041, UC-PRL-034) |
| `payroll_employee` | `payroll` | Tenant, RLS | The labour file (V338 PRL-0 adds `overtime_allowed`, `productivity_allowed`, `isr_method`, `given_names`, `surnames`, `licence_status`: BR-PRL-070), one per employee partner (`employee_id`, composite FK to `partners`' `employee`); `employee_code` unique per company; `scheme`, `frequency`, `position`, `hire_date`, `termination_date`, `termination_reason`, `work_centre`, `activity`, `igss_number`, `rest_weekday`, `branch_id`, `cost_centre_id`, `business_line_id`, `project_id`, `status` (`ACTIVO`, `BAJA`), and from T-PRL P1 (built 2026-12-14) `payment_method` (`TRANSFERENCIA`, the default, or `CHEQUE`, V270 L33575); T-PRL P2 (migration `prl_advance_mode`, built 2026-12-14): `frequency` gains `MENSUAL_ANTICIPO`, allowed only with `SALARIO_FIJO`, the guards as built (R-44); standard columns T-PRL P4 (N-44, built 2026-12-15): `address`, `phone`, `department`, `section`, `licence_number`, `birth_date`, `gender`, `nationality`, all optional, read with `payroll.read` (UC-PRL-003, UC-PRL-005, UC-PRL-006; BR-PRL-019); `partners`' `employee` is untouched |
| `payroll_salary` | `payroll` | Tenant, RLS | T-PRL P3 (built 2026-12-15): written by the opening of a file (UC-PRL-003) and by an approved `SUELDO` change (UC-PRL-053) only. Append-only: `payroll_employee_id`, `valid_from`, `monthly_salary` (cents), `kind` (`INGRESO`, `CAMBIO`), `reason`, `created_at`, `created_by` (who set it); unique `(tenant, payroll_employee_id, valid_from)`; never updated or deleted |
| `payroll_post_assignment` | `payroll` | Tenant, RLS | 20b. Append-only but for `valid_to`, set once: `payroll_employee_id`, `contract_line_id` (a `PUESTO`, composite FK to `partners`' `customer_contract_line`), `valid_from`, `valid_to`; one open per guard |
| `payroll_period` | `payroll` | Tenant, RLS | 20c. One per company, `kind` (`Q1`, `Q2`, `MES`) and `month`; `start_date`, `end_date`; `novelty_status` (`ABIERTO`, `VALIDADO`, `REABIERTO`), `validated_by`, `validated_at`, `reopen_reason`, `reopened_by`, `reopened_at`; `contributors` (the users who imported, corrected or recorded anything of it); standard columns |
| `attendance_import` | `payroll` | Tenant, RLS | 20c. Append-only: `period_id`, `file_name`, `file_sha256`, `row_count`, `created_at`, `created_by` |
| `attendance_row` | `payroll` | Tenant, RLS | 20c. `period_id`, `import_id`, `payroll_employee_id`, `contract_line_id`, `work_date`, `kind` (`TURNO`, `RELEVO`), `status` (`PRESENTE`, `AUSENCIA`), `start_time`, `end_time`, `hours` (thousandths, 0 to 24 000), `rest_day`, `holiday`, `corrected_reason`, `last_changed_by`; unique `(tenant, payroll_employee_id, work_date, contract_line_id, kind)`; standard columns |
| `payroll_novelty` | `payroll` | Tenant, RLS | 20c. `period_id`, `payroll_employee_id`, `kind` (`AUSENCIA_DIAS`, `VACACION_DIAS`, `HORAS_EXTRA`, `HORAS_DOBLES`), `quantity` (thousandths), `reason`, `last_changed_by`; unique `(tenant, period_id, payroll_employee_id, kind)`; standard columns |
| `payroll_run`, `payroll_run_line` | `payroll` | Tenant, RLS | 20d (the list's "Entities"). T-PRL P1 (migration `prl_run_flow_v270`, built 2026-12-14): `status` `BORRADOR`, `EN_REVISION`, `VALIDADA`, `APROBADA`, `CERRADA`, `PAGADA`, `ANULADA`, `DESCARTADA` (`EN_APROBACION` dropped); new `reviewed_by`, `reviewed_at`, `closed_by`, `closed_at`; the entry exists from `CERRADA` on (an `ANULADA` run has one only if it was closed); `payroll_run_guard` ties `EN_REVISION` to an `OPEN` round of the run, `VALIDADA` to a round holding its `VALIDATE` step, `APROBADA` to an `APPROVED` round and checks `closed_by` is neither the preparer nor the approver; `payroll_run_entry_agrees` and the round, approved, entry and live-uniqueness checks are restated; existing `APROBADA` runs become `CERRADA` with `closed_by/at` = `approved_by/at`. T-PRL P2 (migration `prl_advance_mode`, built 2026-12-14): `kind` gains `ANTICIPO` and `frequency` `MENSUAL_ANTICIPO`; the guard ties an `ANTICIPO` to `Q1` and a `MENSUAL_ANTICIPO` settlement (`ORDINARIA`) to `MES`; `payroll_run_live_uq` covers `ORDINARIA` and `ANTICIPO`; `payroll_run_entry_ck` is restated by kind (an `ANTICIPO` never holds a run entry: its EG is its payment's); the payment guard accepts a `CERRADA` run or an `APROBADA` one of kind `ANTICIPO`; an `ANTICIPO` needs no `VALIDADO` period; `payroll_run_line.concept` gains `ANTICIPO` (an earning) and `ANTICIPO_APLICADO` (a positive deduction of the settlement, inside `deductions`, so `payroll_run_net_agrees_ck` holds; `payroll_run_line_sign_ck` unchanged) |
| `payroll_payment` | `payroll` | Tenant, RLS | 20e. T-PRL P1 (built 2026-12-14): `transfer_amount`, `transfer_reference` (3 to 40 characters, null when nobody is paid by transfer), checked by `amount = transfer_amount + Σ cheques`; its guard adds the payer bar (`created_by` is none of the run's preparer, reviewer, approver and closer, BR-PRL-040) |
| `payroll_payment_cheque` | `payroll` | Tenant, RLS | T-PRL P1 (new, built 2026-12-14): `payment_id`, `payroll_employee_id`, `cheque_number` (1 to 20 digits), `amount` (> 0); unique per payment and employee |
| `payroll_contribution_payment` | `payroll` | Tenant, RLS | 20g; with its approval round `PAYROLL_CONTRIBUTION` (the coordinator's override of 2026-12-11) |
| `payroll_pay_change` | `payroll` | Tenant, RLS | T-PRL P3 (new, built 2026-12-15; migration `prl_pay_changes`). `payroll_employee_id`, `kind` (`SUELDO`, `COMISION`, `BONO_EXTRA`, `INCENTIVO_PRODUCTIVIDAD`, `COTIZACION_INCENTIVO`, `PRESTAMO`, `CUOTA_ASOCIACION`), `amount` (monthly, or the loan's instalment), `principal` (loans), `opt_in`, `effective_from` (the 1st or the 16th, a check), `support` (3 to 160 characters), `agreement` and `indicator` (productivity), `status` (`PENDIENTE`, `APROBADO`, `RECHAZADO`), `round_id`, `proposed_by`, `resolved_by`, `resolved_at`, `reject_reason`; at most one `PENDIENTE` per employee; a guard ties `PENDIENTE` to an `OPEN` `PAYROLL_CHANGE` round and `APROBADO` to that round `APPROVED` |
| `payroll_file_change` | `payroll` | Tenant, RLS | V338 HR-3 stage A (new, built 2026-12-19; migration `prl_file_changes`). `number` (`FI-YYYY-NNNNNN`), `payroll_employee_id`, `scope` (`IDENTIDAD`, `CONTRATO`, `PAGO`, `ORGANIZACION`, `LIBRO`), `before`, `after` (jsonb, the changed fields), `support` (3 to 160; optional for `LIBRO` and a draft), `status` (`BORRADOR`, `PENDIENTE`, `DEVUELTA`, `AUTORIZADA`, `NO_AUTORIZADA`, `DESCARTADA`), `round_id` (null while a draft), `revision`, `decision_note` (up to 300), `proposed_by`, `decided_by`, `decided_at`; one open request (`BORRADOR`, `PENDIENTE`, `DEVUELTA`) per employee and scope, one `PENDIENTE` change of the employer's IGSS number per company; the guard `payroll_file_change_guard` ties each status to its `PAYROLL_FILE_CHANGE` round (BR-PRL-077, BR-PRL-078) |
| `payroll_settlement_draft` | `payroll` | Tenant, RLS | V338 HR-5 stage 1 (new, built 2026-12-19; migration `prl_settlement_draft`). One finiquito draft per labour file (`payroll_employee_id` unique), `ACTIVO` or `BAJA`: `last_day`, `cause`, `severance_decision` (`SI`, `NO`, `PENDIENTE`), `basis`, the typed figures (aguinaldo, Bono 14, vacation, severance; cents, days in thousandths, each bounded by a check), `saved_by`, `saved_at`, standard columns. Nothing computed is stored (BR-PRL-082); the guard keeps the file, tenant and creation fixed, the version rising by one and `last_day` on or after the hire. Written by UC-PRL-036, read by UC-PRL-037 and UC-PRL-038 |
| `payroll_request_revision` | `payroll` | Tenant, RLS | V338 HR-3 stage A (new, built 2026-12-19; same migration). Append-only, written with the request it records: `subject_kind` (`MOVEMENT`, `FILE_CHANGE`, `PAY_CHANGE`, `STAFF_DOCUMENT`), `subject_id`, `revision`, `snapshot` (jsonb), `note`, `recorded_by`, `recorded_at`; unique per subject and revision. HR-3 creates it because it merges before HR-1; HR-3 stage A writes `FILE_CHANGE` rows only; V338 HR-1 stage 1 writes `MOVEMENT` rows (a correction of a registered movement, UC-PRL-104) |
| `payroll_personnel_movement` | `payroll` | Tenant, RLS | V338 HR-1 stage 1 (new, built 2026-12-19; migration `V20261219060300__prl_personnel_movements`). `number` (`MOV-YYYY-NNNNNN`, taken when first saved, a draft included; a discarded draft keeps it), `kind` (`ALTA`, `BAJA`, `SUSPENSION`), `status` (`BORRADOR`, `REGISTRADA`, `AUTORIZADA`, `RETIRADA`, `DESCARTADA`), `period_id`, `frequency`, `payroll_employee_id` (null only on an Alta draft), `effective_from`, `effective_to` (a suspension), `reference` (3 to 100), `reason` (a Baja, up to 200), `employer_igss_number` (an Alta that proposes the company's number while the settings hold none), `salary_adjustment` (a suspension, cents), `proof_key`, `proof_name`, `proof_mime`, `proof_size` (a suspension), `draft_data` (jsonb, a draft's typed values), `revision`, `run_id`, `authorised_by`/`authorised_at`, `withdrawn_by`/`withdrawn_at`, `withdraw_reason` (3 to 300), `recorded_by`; a draft holds `draft_data` and none of the registered columns, a registered movement holds its employee, period, frequency and `effective_from` and no `draft_data`; one live (`BORRADOR` with an employee, or `REGISTRADA`) movement per employee (partial unique index); `payroll_personnel_movement_guard` moves `BORRADOR` to `REGISTRADA` or `DESCARTADA`, `REGISTRADA` to itself (a correction: revision + 1), `AUTORIZADA` (a run of the same period and frequency with its `PAYROLL` round `APPROVED`; stage 3) or `RETIRADA`, and freezes the final statuses (BR-PRL-071). The same migration: `payroll_employee.status` gains `ALTA_REGISTRADA` and `ALTA_RETIRADA` (its guard: `ALTA_REGISTRADA` to `ACTIVO` only with an `AUTORIZADA` hire, to `ALTA_RETIRADA` only with a `RETIRADA` one; `ACTIVO` to `BAJA` stays until stage 3), `payroll_employee_employee_uq` partial and the new `payroll_employee_igss_uq`; `payroll_salary` accepts the `INGRESO` row of an `ALTA_REGISTRADA` file and its correction; `payroll_pay_concept` gains `movement_id` (an Alta's `BONO_EXTRA`; `change_id` becomes nullable, exactly one of the two) |
| `payroll_hr_control` | `payroll` | Tenant, RLS | V338 HR-2 stage 1 (new, built 2026-12-20; migration `V20261219061100__prl_personnel_control`). One per `(period_id, frequency)`, created by the first declaration: the confirmation (`confirmed_by`, `confirmed_at`, `roster_fingerprint`, all set or all null; replaced by a later one, never withdrawn; the guard needs the three kinds declared), standard columns. Whether it is current is never stored (UC-PRL-109) |
| `payroll_hr_declaration` | `payroll` | Tenant, RLS | V338 HR-2 stage 1 (new, same migration). Append-only (update, delete and truncate refused): `control_id`, `kind` (`ALTA`, `BAJA`, `SUSPENSION`), `answer`, `fingerprint` (of the kind's movements it saw), `movement_ids` (uuid[]), `declared_by`, `declared_at`; the latest per kind is the answer. No standard columns: an append-only record with its own who and when |
| `payroll_run_annex` | `payroll` | Tenant, RLS | V338 HR-4 (new, designed 2026-12-20; migration slug `prl_run_annex`, stamp `061800`). The personnel annex a submission froze (BR-PRL-081): `run_id`, `submission` (1, 2, ... per run), `folio` (the run's number and `-R<submission>`), `annex` jsonb, `fingerprint` (64 hex), `created_by`, `created_at`; unique `(tenant_id, run_id, submission)`; append-only (update, delete and truncate refused); only `ORDINARIA` and `ANTICIPO` runs; claimed in `PayrollExportPart`. No standard columns: an append-only record with its own who and when |
| `payroll_run_card` | `payroll` | Tenant, RLS | T-PRL-RUN RUN-5 (new, designed 2026-12-20; migration slug `prl_operator_report`, stamp `V20261219062200`). The operator's check of one employee (BR-PRL-062): `run_id`, `payroll_employee_id`, `stamp` (64 lowercase hex, UC-PRL-091), `saved_by`, `saved_at`; primary key `(tenant_id, run_id, payroll_employee_id)`; written only while the run is `BORRADOR` and only for an employee with a line in it; replaced by a new save, never deleted; claimed in `PayrollExportPart`. Not a standard-columns table: it has its own who and when |
| `payroll_operator_report` | `payroll` | Tenant, RLS | T-PRL-RUN RUN-5 (new, same migration). One row per revision of a run's operator report (BR-PRL-062): `id`, `run_id`, `revision` (1, 2, ...), `number` (`<run number>-OP<revision>`), `stamp` (64 hex, UC-PRL-092), `generated_by`, `generated_at`, `checked_by`, `checked_at` (set once, by the submission; both or neither); unique `(tenant_id, run_id, revision)` and `(tenant_id, number)`; only `ORDINARIA` and `ANTICIPO` runs; append-only apart from the checked columns; holds no copy of the figures (UC-PRL-093 rebuilds them); claimed in `PayrollExportPart` |
| `payroll_pay_concept` | `payroll` | Tenant, RLS | T-PRL P3 (new, built 2026-12-15). Append-only like `payroll_salary`: `payroll_employee_id`, `kind`, `valid_from`, `amount`, `change_id`; written only by an approved change; an amount of 0 ends the concept |
| `payroll_loan` | `payroll` | Tenant, RLS | T-PRL P3 (new, built 2026-12-15). `payroll_employee_id`, `principal`, `instalment`, `balance` (lowered by a close, restored by a void), `authorisation`, `change_id`, `status` (`ACTIVO`, `SALDADO`); check ⌈principal ÷ 24⌉ ≤ instalment ≤ ⌈principal ÷ 5⌉ |
| `payroll_staff_document` | `payroll` | Tenant, RLS | T-PRL P3 (new, built 2026-12-15). `payroll_employee_id`, `kind` (`CONTRATO`, `PERMISO_CON_GOCE`, `AUSENCIA_SIN_GOCE`, `SUSPENSION`), `date_from`, `date_to`, `days` (thousandths), `reference`, `status`, `recorded_by`, `resolved_by`, `resolved_at`, `reject_reason`, with the check that `resolved_by` differs from `recorded_by` (no round) |
| `payroll_benefit_opening` | `payroll` | Tenant, RLS | T-PRL P4 (new, built 2026-12-15; migration `prl_benefit_accounts`, `V20261214580100`). `payroll_employee_id`, `benefit` (`AGUINALDO`, `BONO14`, `VACACION`, `INDEMNIZACION`), `cycle_start` (a 1 December for the aguinaldo, a 1 July for Bono 14), `amount` (cents, ≥ 0), `days` (thousandths, exactly for `VACACION`), `reference`, `status` (`PENDIENTE`, `APROBADO`, `RECHAZADO`), `recorded_by`, `resolved_by`, `resolved_at`, `reject_reason`; the check that the resolver differs from the recorder; one live opening per file, benefit and cycle (unique index); posts nothing |
| `payroll_benefit_application` | `payroll` | Tenant, RLS | T-PRL P4 (new, built 2026-12-15; same migration). `payroll_employee_id`, `benefit` (`AGUINALDO`, `BONO14`, `INDEMNIZACION`), `cycle_start`, `amount` (cents, > 0), `application_date`, `reference`, `status` (`PENDIENTE`, `AUTORIZADA`, `PAGADA`, `RECHAZADA`, `ANULADA`), `proposed_by`, `approved_by`/`approved_at`, `rejected_by`/`rejected_at`/`reject_reason`, `paid_by`/`paid_at`, `bank_account_id`, `payment_kind`, `payment_reference`, `payment_date`, `entry_id`, `voided_by`/`voided_at`/`void_reason`, `netted_run_id` (set by a 20h run's close, cleared by its void); the checks that the approver is not the proposer, the payer neither, the voider not the payer; each status's columns. The account is a read of these tables and the run lines: there is no movement table |

`partners` owns the contract lines and rates (`UseCase-CLI.md`, UC-CLI-023..025); `sales` owns the store-credit plans and the monthly batch (`UseCase-SAL.md`, UC-SAL-049..059) and batch billing (`UseCase-BIL.md`).

## Actors

| Actor | Profile (seeded) | Does |
|---|---|---|
| Human resources | `RRHH` | Payroll settings, labour files, post assignments, attendance and novedades, prepares runs; from T-PRL P3 proposes pay changes (UC-PRL-051) and records staff documents (UC-PRL-056); from T-PRL P4 records openings (UC-PRL-061) and requests benefit applications (UC-PRL-067) |
| Operations head | `OPE_JEF` | Validates and reopens a period's novedades; sees attendance but no salary |
| Accountant | `CONTADOR` | From T-PRL P1 (built 2026-12-14): reviews a submitted run (UC-PRL-048), from T-PRL-RUN RUN-1 answers held cases (UC-PRL-077; the close, UC-PRL-049 and `payroll.close` are retired); reads |
| Finance manager (Gerencia) | `FIN_GER` | Approves a reviewed run or returns it, from T-PRL P1 (UC-PRL-022, UC-PRL-023); voids; from T-PRL P3 approves or rejects pay changes and staff documents (`payroll_change.approve`, UC-PRL-053, UC-PRL-054, UC-PRL-058, UC-PRL-059); from T-PRL P4 approves or rejects openings and applications (UC-PRL-062, 063, 069, 070) and voids a paid application (UC-PRL-072) |
| Treasury | `TESORERIA` | Pays closed runs; records contribution payments; sees the batches (UC-PRL-050); from T-PRL P4 pays benefit applications (UC-PRL-071) |
| Reader | `AUDITOR` (and `CONTADOR`) | `payroll.read` |
| Administrator | `ADMIN` | Every code (still bound by the segregation of BR-PRL-023, BR-PRL-030 and BR-PRL-040) |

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

**Plan "Nómina"** (`PLANS27` L14828: "RRHH prepara", "Jefatura valida", "Gerencia autoriza"): slice 20d built BR-PRL-023 and BR-PRL-030 as three people (the novedades validation as its own act, then `PAYROLL` {1}). V270 (L33729: RRHH sends, CONTADOR reviews, FIN_GER approves, CONTADOR or ADMIN closes and posts, TESORERIA pays) replaced it in T-PRL P1 (R-39, R-48, **built 2026-12-14**): `PAYROLL` {2} (`SUBMIT`, `VALIDATE`, `APPROVE`), a closer, and a payer who is none of the four people (BR-PRL-030, BR-PRL-040). The period's novedades validation stays for guards (c-123 a).

**V270 and T-PRL P1** (built 2026-12-14; the list's "V270 parity notes"): left out on purpose, the bank chosen when the run is prepared (V270 L33754; ours is chosen at payment, UC-PRL-026), the reviewer's "visto" tick (L33725; the `If-Match` on the version read does its work, UC-PRL-048) and V270's separate NOM, PROV and PAGO entry types (ours posts one PL with the provisions, and EG for payments). Kept from ours, which V270 does not have: the void of a run and of its payment (UC-PRL-025, UC-PRL-029).

**V270 and T-PRL P3** (built 2026-12-15; the list's "V270 parity notes"): left out on purpose, the approval of file assignments (`proposeAssignment` L34491, `approveAssignment` L34521: N-37 limits approval to pay changes), the typed salary cut of a staff document (R-37: days ÷ 30, BR-PRL-005), V270's overtime hours as a pay change (L33677: they stay novedades, UC-PRL-014) and the sample's floor of Q4,500 (L33681: BR-PRL-017's minimum wage applies).

**V270 and T-PRL P4** (built 2026-12-15; the list's "V270 parity notes"): taken, the benefit account per employee, benefit and cycle with the cycles of L33780-33786 (UC-PRL-060), the opening (L33843, UC-PRL-061..063: its date is no longer fixed at 2026-10-31, each opening carries its own cycle and posts nothing), the application (L33840-33893, UC-PRL-067..072: not bound to the sample month, the flow of three people of L33873 with payroll's own check and no approval round), cash for severance at any time (L33869; T-PRL D-2, provisional on open conflict #41), the benefit, provisions, loan and event reports (N-42, N-43), the extra file fields and the yearly salary-book page of the Acuerdo Ministerial 124-2019 (N-44, V270 L34748-34840: UC-PRL-033, one folio per employee per year in landscape letter, printed by the web). Left out on purpose: a cash application of vacation (one path: the days taken are paid as salary and charged to the vacation provision by the run, V270's "goce", L33885; BR-PRL-049), V270's status "Aplicada" (ours: `PAGADA`, then netted by the 20h run), the sample employees' folios and the editable "Completar datos del folio" form (the identity data is the file's and the partner's), V270's "Ensayo sin autorización ministerial" footer (the folio number and the authorisation are pending, BR-PRL-015). Deliberate differences: the account is a read of the runs' lines (no movement table), an application's payer is a third person checked by payroll and not a round, and an authorised application that nobody should pay has no way out yet (reported).

**V338 and HR-1** (stage 1 built 2026-12-19, stage 2 designed; the list's "HR-1" and "V338 parity notes"):

| Prototype (element and line) | Here | Status |
|---|---|---|
| The "Alta" form in four groups, with its draft ("Guardar borrador") (ASTRA338 L37257-37267, L37353-37357) | UC-PRL-100, UC-PRL-104: one body with the person, the contract, the organisation, the pay and the payment; a draft keeps typed values unvalidated | same |
| The movement number `MOV-0001` (L37406) | `MOV-YYYY-NNNNNN` (BR-NUM-002, Open conflict #50) | deliberate: every number carries the year |
| One live movement per employee (L37405) | `PRL_MOVEMENT_PENDING`, a draft counts (UC-PRL-100, UC-PRL-101) | same |
| The open fortnight (L37377-37381) | `MovementWindow` (BR-PRL-071): the periods of the employee's frequency whose live run is absent or `BORRADOR` | same |
| The employee's code one more than the highest (L35677-35681) | `EXP-YYYY-NNNNNN` from the company's `EXP` counter (BR-PRL-072, BR-NUM-002; user, 2026-12-21, V338:Q17; typed codes stay free text) | same |
| The DPI and IGSS check against every file, terminated ones included (L38610-38612, L37409-37414) | `PRL_HIRE_IDENTITY_TAKEN`; a terminated person is not hired again (backlog) | same |
| The employer's IGSS number carried by every pending hire (L37238-37243, L37423-37426) | `PRL_EMPLOYER_IGSS_MISMATCH` (BR-PRL-072); written to the settings by the first authorised Alta (stage 3) | same |
| A suspension's proof, PDF or image up to 1 MB (L37365-37373) | UC-PRL-102, UC-PRL-103, UC-PRL-108 (ADR-0019, built 2026-12-19, stage 2) | same |
| "Ajuste salarial respaldado" (L37360, L38577-38582) | `salaryAdjustment` of a suspension (BR-PRL-073, provisional, Open conflict #48; stage 2) | same, provisional |
| "Retirar" with a reason of three characters or more (L39751-39762) | UC-PRL-105 (BR-PRL-079's stock phrases refused) | same, plus the stock phrases |
| The roster projects the hire at once and the run's approval installs it (L36424-36459) | The file is created `ALTA_REGISTRADA` at once, so the run pays it; the run's approval authorises it (stage 3, UC-PRL-022) | deliberate: a file must exist for the run's lines |
| The one-by-one decision `decidePersonnel` and "Pendiente"/"Devuelta" (L37429-37440, L36413-36421) | none: a movement is authorised with the run | left out (V338:Q6) |
| "Gerencia cerró el alta de esta persona para este mes" (L37400) | none: no route closes a movement unauthorised (the held case withdraws it, T-PRL-RUN) | left out |
| The pre-filled sample hire, practice books and the staff-login role switch (L36271-36330, L36695-36705) | none | left out (scaffolding) |
| A DPI with spaces or dashes | 13 digits (spaces and hyphens removed) | deliberate |

**V338 and HR-2** (stage 1 built 2026-12-20; the list's "HR-2"):

| Prototype (element and line) | Here | Status |
|---|---|---|
| The three declarations Alta, Baja, Suspensión with author and time, the "Cambio" fourth left out (L35619-35621, L35660-35690) | UC-PRL-109, UC-PRL-110: `declarations` and `history` (BR-PRL-076) | same, three kinds |
| The answer's `stamp` and the client's `seen` (L35664, L35693) | the fingerprints of UC-PRL-109 and `PRL_CONTROL_CHANGED` | same |
| "Confirmar personal e iniciar grabación" (`startRoster`, L35691-35697, L39076-39099) | UC-PRL-111 | same; the gate on the run's steps is stage 2 |
| The roster and its reasons (`rosterReason`, L35600-35609) | `roster` of UC-PRL-109 (BR-PRL-075): `ALTA_POSTERIOR`, `SUSPENSION_VIGENTE` for `SALARIO_FIJO` only (V338:Q11) | deliberate: a Baja file stays in (V338:Q10), "Baja efectiva" and "Pendiente de sueldo autorizado" are not built, "Sin importe devengado al 15" is RUN-2's |
| A new declaration drops the confirmation, a withdrawal re-declares (L35675, L39760) | none: the answer turns stale and is declared again; the confirmation is replaced | deliberate (provisional) |

**V338 and HR-4** (designed 2026-12-20; the list's "HR-4"):

| Prototype (element and line) | Here | Status |
|---|---|---|
| The staff annex frozen when the cut is sent, its folio `<cut>-R<n>` (`staffAnnex`, L35570-35591, L35597-35598) | `payroll_run_annex`, UC-PRL-021, UC-PRL-126 (BR-PRL-081): one row per submission | same; the folio is the run's number and `-R<submission>` |
| "Cambió el anexo de personal. Devuelva el reporte a preparación y solicite una nueva revisión" at the review and the approval (L35897) | `PRL_ANNEX_CHANGED` in UC-PRL-048 (E7) and UC-PRL-022 (E14); the way out is the return | same; also a run with no annex (`NO_ANNEX`) |
| The records: `Alta`, `Baja`, `Suspensión` in `Registrada`, `Autorizada` or `En expediente` (L35577, L35633) | `records` of the annex: movements `REGISTRADA` or `AUTORIZADA`, and files with a hire or termination date in the window and no movement of that kind | same; the file's own status is never the criterion |
| The compensation changes authorised with an effective cut (`changes`, L35582-35588) | `payChanges`: approved, dated in the run's period, not a loan | deliberate: the period, not every earlier cut (V338 `r.effective>i`) |
| The annex's view and print with the four signatures (`annexView`, L39139-39161) | UC-PRL-126's page and print (letter, portrait): "Preparó", "Revisó · Contabilidad", "Autorizó · Gerencia", "Junta Directiva" | same |
| The per-person cases listed under the annex (`b.exceptions`, L39157) | the run's held cases (UC-PRL-075..080), beside the annex on the run's page, never frozen in it | deliberate: they happen after the approval |
| The management board (`managementBoard`, L38798-38889): requests of staff, pay changes and file assignments with a choice per row | UC-PRL-124 and UC-PRL-125: pay changes, file changes and staff documents; an Alta is authorised with the run (UC-PRL-022) | deliberate: the Alta is not a board row |
| "Verifiqué el sueldo y el respaldo" check box (L38815) | the salary typed back (UC-PRL-053, UC-PRL-125) | deliberate (provisional) |
| "Guardar decisiones (n)", all or nothing, re-reads each folio (L38873-38889) | UC-PRL-125: each item's `version`, one transaction | same |

**V338 and RUN-5, read-only half** (designed 2026-12-20; the list's "RUN-5"; ASTRA338 L35273-35329, L35927-35929, L39133, L39183-39215):

| Prototype (element and line) | Here | Status |
|---|---|---|
| The report's rows (`operatorReportData` `rows`, L35273-35274) | `employees` of UC-PRL-093: code, name, gross, deductions, net, card | same |
| `excluded`: who the roster leaves out, with the reason (L35275) | `excluded` and `excludedSource` | same while a draft; deliberate after it: the frozen annex's `outOfPay` records (no copy of the report's figures is stored) |
| `annex` inside the report (L35276, `staffAnnex`) | `annexFingerprint`, and the annex itself at UC-PRL-126 | deliberate: the fingerprint is in the stamp, the annex is read where it is stored |
| `changes`: the pay changes of the cut (L35274) | none in the report: the annex's `payChanges` (UC-PRL-126) and the board (UC-PRL-124) | deliberate: one home |
| `cards`: each employee's card with its user and time (L35275) | `employees[].card` and `PRL_CARDS_UNSAVED` | same |
| `hr` (the declarations) and `roster` (L35276) | the control (UC-PRL-109) and the annex's `declarations` | deliberate: one home, and the roster's exclusions are in the stamp |
| `bank`, `account`, `rate`, `rules`, `load` (the advance's cut, L35276-35277) | the advance's cut in UC-PRL-019 `advance` (UC-PRL-081); the load's seal is a precondition of generating an advance's report (UC-PRL-092, E7) | deliberate: one home |
| The report's id `<cut>-OP<n>`, `reportRevision` (L35297-35298) | `number` `<run number>-OP<n>`, `revision`; a new row per revision | same |
| "Reporte de nómina generado" event (L35300) | `audit_event` `payroll_operator_report.generate` | same |
| Only the operator may generate, on a draft cut (L35285) | `payroll.prepare`, a `BORRADOR` run | same |
| `verifyRoster` before generating (L35286) | `PRL_PERSONNEL_NOT_CONFIRMED` (UC-PRL-092, E5) | same |
| The first fortnight must be paid before the month's report (L35288) | `PRL_ADVANCE_UNPAID` at the settlement's preparation (UC-PRL-017, E12) | deliberate: refused earlier, once |
| Every card saved before generating the month's report (L35289-35291) | `PRL_CARDS_UNSAVED` (UC-PRL-092, E8) | same |
| `proposals(s, true)` of the pay changes at the generation (L35292) | none: the annex freezes them at the submission (UC-PRL-021, UC-PRL-126) | deliberate |
| `verifyExtraordinary`: the deductions still the ones computed (L35294, L35185) | the deductions' check of RUN-4 (`PRL_DEDUCTION_CHANGED`, UC-PRL-021) | deferred: RUN-4 |
| The load confirmed by the same user (L35295) | `PRL_ADVANCE_LOAD_UNCONFIRMED` (UC-PRL-092, E7) | same |
| The same author and the same data return the existing report (L35296) | `200` with the existing report (UC-PRL-092, A1) | same |
| `currentOperatorReport`: a deep comparison of the data (L35280-35283) | the stamp (a SHA-256 of the canonical lines) and `current` | deliberate: a hash, a smaller stored row |
| The check at the send: the named report, `checked`, the author is the sender, `authors` and `excluded` kept (L35303-35310) | `{operatorReportId, checked: true}`, `checked_by`, `checked_at`, the makers (UC-PRL-021, gate) | same; the gate is built after RUN-4 |
| A card: its stamp, user and time; "Ficha de nómina guardada" (L35324-35329) | `payroll_run_card`, UC-PRL-091, `audit_event` `payroll_run_card.save` | same |
| The card's stamp over the person's variables, row, error, deductions and advances (L35318-35319) | a SHA-256 of the employee's lines and monthly entry (UC-PRL-091) | deliberate: what is on main; RUN-4's deductions, ISR and advances join it |
| Cards only for the month's closing cut; the advance has none (L35927-35929) | `ORDINARIA` of a `Q2` or `MES` period | same |
| `mayReadPaymentControl`: ADMIN, FIN_GER, CONTADOR, AUDITOR (L39133) | `payroll.payment_control` held by those four profiles (BR-PRL-063) | deliberate: a permission code, never a profile's name |
| The folio of the control, the authorised bank, the lot's reference, the entry of the payment (`managementReport` context, L39202-39203) | `lots` with the bank account, the transfer reference and the entry numbers; no "folio of the review" | deliberate: the lot's number and the payment's references are the control; the review's folio is the annex's (UC-PRL-126) |
| The people: prepared, reviewed, authorised, registered the payment, with their time (L39206) | `people` | same |
| The table "Autorizado y registrado por empleado" with its total row (L39207-39213) | `employees` and `totals` | same |
| `compensationReview` (L39170, L39215) and `annexView` (L39139-39161) under the report | none here: UC-PRL-126 and UC-PRL-124 | deliberate: one home |
| The status line (L39202) | `state` (eight values, `VOIDED` added) | same, with one addition |

Kept out on purpose (the list's "V231 parity notes"): the three simulated attendance apps and "Validar integración" (d-06 a: a file), the hard-coded overtime per employee, the unexplained "other" deduction (BR-PRL-014), the demo KPIs and hero text.

---

## Use Cases by Actor

### Human resources Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-PRL-001 | See the company's payroll settings | `GET /api/v1/payroll/settings` | `payroll.read` | BR-PRL-025, BR-PRL-029 |
| UC-PRL-041 | Change the company's payroll settings | `PUT /api/v1/payroll/settings` | `payroll.settings` | BR-PRL-025, BR-PRL-029 |
| UC-PRL-002 | The legal parameters in force on a date ("Reglas Guatemala") | `GET /api/v1/payroll/legal-parameters` | `payroll.read` | BR-PRL-038 |
| UC-PRL-003 | Open an employee's labour file | `POST /api/v1/payroll/employees` | `payroll.employee` | BR-PRL-019, BR-PRL-020, BR-PRL-017, BR-PRL-038, BR-TAX-023, BR-PRL-070 |
| UC-PRL-004 | List labour files | `GET /api/v1/payroll/employees` | `payroll.read` | BR-PRL-019, BR-PRL-070 |
| UC-PRL-005 | See a labour file | `GET /api/v1/payroll/employees/{id}` | `payroll.read` | BR-PRL-019, BR-PRL-011, BR-PRL-070 |
| UC-PRL-006 | Retired 2026-12-19 (V338 HR-3), id never reused (endpoint removed): was "Change a labour file (not its salary)"; replaced by UC-PRL-112 and UC-PRL-117 | `PATCH /api/v1/payroll/employees/{id}` | `payroll.employee` | BR-PRL-019, BR-PRL-020, BR-PRL-017, BR-PRL-038, BR-TAX-023, BR-PRL-070 |
| UC-PRL-007 | Set a salary from a date (retired by T-PRL P3: replaced by UC-PRL-051; the endpoint is removed with the code stage) | `POST /api/v1/payroll/employees/{id}/salaries` | `payroll.employee` | BR-PRL-020, BR-PRL-017, BR-PRL-038, BR-TAX-023 |
| UC-PRL-051 | Propose a pay change (or save its draft) | `POST /api/v1/payroll/employees/{id}/pay-changes` | `payroll.employee` | BR-PRL-042, BR-PRL-043, BR-PRL-045, BR-PRL-046, BR-PRL-020, BR-PRL-017, BR-PRL-038, BR-PRL-019, BR-APR-001, BR-PRL-078 |
| UC-PRL-112 | Propose a file change in one scope, with its reason (or save its draft) | `POST /api/v1/payroll/employees/{id}/file-changes` | `payroll.employee` | BR-PRL-077, BR-PRL-078, BR-PRL-070, BR-PRL-019, BR-PRL-020, BR-APR-001 |
| UC-PRL-113 | Change a file-change request: complete a draft or correct a returned one, and send it | `PUT /api/v1/payroll/file-changes/{id}` | `payroll.employee` | BR-PRL-077, BR-PRL-078, BR-PRL-070, BR-PRL-020 |
| UC-PRL-114 | Discard a draft file change | `POST /api/v1/payroll/file-changes/{id}/discard` | `payroll.employee` | BR-PRL-078 |
| UC-PRL-100 | Record an Alta (or save its draft) | `POST /api/v1/payroll/movements/hires` | `payroll.employee` | BR-PRL-071, BR-PRL-072, BR-PRL-078, BR-PRL-070, BR-PRL-019, BR-PRL-020, BR-PRL-017, BR-SUP-023, BR-NUM-002 |
| UC-PRL-101 | Record a Baja (or save its draft) | `POST /api/v1/payroll/movements/terminations` | `payroll.employee` | BR-PRL-071, BR-PRL-074, BR-PRL-078, BR-PRL-019 |
| UC-PRL-102 | Ask to upload a suspension's proof | `POST /api/v1/payroll/movements/suspension-proofs/uploads` | `payroll.employee` | BR-PRL-073 |
| UC-PRL-103 | Record an IGSS suspension with its proof (or save its draft) | `POST /api/v1/payroll/movements/suspensions` | `payroll.employee` | BR-PRL-071, BR-PRL-073, BR-PRL-078 |
| UC-PRL-104 | Change a movement: complete a draft, or correct a registered one (a new revision) | `PUT /api/v1/payroll/movements/{id}` | `payroll.employee` | BR-PRL-071, BR-PRL-072, BR-PRL-073, BR-PRL-074, BR-PRL-078 |
| UC-PRL-105 | Withdraw a registered movement with a reason ("Retirada"), or discard a draft | `POST /api/v1/payroll/movements/{id}/withdraw` | `payroll.employee` | BR-PRL-071, BR-PRL-078, BR-PRL-079 |
| UC-PRL-110 | Declare "Sí" or "No" for a kind of movement, on the fingerprint seen | `PUT /api/v1/payroll/periods/{id}/personnel-control/declarations/{kind}` | `payroll.employee` | BR-PRL-076 |
| UC-PRL-111 | Confirm the roster and start recording the run ("Confirmar personal e iniciar grabación") | `POST /api/v1/payroll/periods/{id}/personnel-control/confirm` | `payroll.employee` | BR-PRL-076, BR-PRL-075 |
| UC-PRL-121 | Change a pay change: complete a draft or correct a returned one, and send it | `PUT /api/v1/payroll/pay-changes/{id}` | `payroll.employee` | BR-PRL-042, BR-PRL-078 |
| UC-PRL-122 | Discard a draft pay change | `POST /api/v1/payroll/pay-changes/{id}/discard` | `payroll.employee` | BR-PRL-078 |
| UC-PRL-123 | Correct a returned staff document and send it again | `PUT /api/v1/payroll/staff-documents/{id}` | `payroll.employee` | BR-PRL-047, BR-PRL-078 |
| UC-PRL-036 | Save an employee's finiquito draft (computed and checked) | `PUT /api/v1/payroll/employees/{id}/settlement-draft` | `payroll.employee` | BR-PRL-082, BR-PRL-013, BR-PRL-011, BR-PRL-050 |
| UC-PRL-056 | Record a staff document | `POST /api/v1/payroll/employees/{id}/staff-documents` | `payroll.employee` | BR-PRL-047, BR-PRL-005, BR-PRL-019 |
| UC-PRL-061 | Record an opening balance | `POST /api/v1/payroll/employees/{id}/benefit-openings` | `payroll.employee` | BR-PRL-048 |
| UC-PRL-067 | Request a cash application against the cycle's balance | `POST /api/v1/payroll/employees/{id}/benefit-applications` | `payroll.employee` | BR-PRL-050, BR-PRL-048 |
| UC-PRL-008 | Assign a guard to a post from a date | `POST /api/v1/payroll/employees/{id}/post-assignments` | `payroll.employee` | BR-PRL-022 |
| UC-PRL-009 | Retired 2026-12-19 (V338 HR-1 stage 3), id never reused (endpoint removed): was "End an employment"; replaced by UC-PRL-101 and UC-PRL-022 | `POST /api/v1/payroll/employees/{id}/termination` | `payroll.employee` | BR-PRL-019 |
| UC-PRL-047 | Open a pay period | `POST /api/v1/payroll/periods` | `payroll.attendance` | BR-PRL-021 |
| UC-PRL-011 | Import an attendance file for a period | `POST /api/v1/payroll/periods/{id}/attendance` | `payroll.attendance` | BR-PRL-022, BR-PRL-008 |
| UC-PRL-013 | Correct an attendance row | `PATCH /api/v1/payroll/periods/{id}/attendance/{rowId}` | `payroll.attendance` | BR-PRL-022, BR-PRL-023 |
| UC-PRL-014 | Record an employee's novedades of a period | `PUT /api/v1/payroll/periods/{id}/novelties/{employeeId}` | `payroll.attendance` | BR-PRL-023, BR-PRL-011 |
| UC-PRL-017 | Prepare a run | `POST /api/v1/payroll/runs` | `payroll.prepare` | BR-PRL-024, BR-PRL-025, BR-PRL-026, BR-PRL-027, BR-PRL-028, BR-PRL-029, BR-PRL-030, BR-PRL-036, BR-PRL-038, BR-PRL-001, BR-PRL-002, BR-PRL-003, BR-PRL-004, BR-PRL-005, BR-PRL-006, BR-PRL-007, BR-PRL-008, BR-PRL-009, BR-PRL-010, BR-PRL-011, BR-PRL-012, BR-PRL-013, BR-PRL-014, BR-PRL-018, BR-TAX-002, BR-TAX-012, BR-TAX-017, BR-TAX-018, BR-TAX-019, BR-TAX-020, BR-TAX-021, BR-TAX-022, BR-NUM-002 |
| UC-PRL-020 | Recompute a draft run | `POST /api/v1/payroll/runs/{id}/recompute` | `payroll.prepare` | BR-PRL-030 |
| UC-PRL-021 | Submit a run for review and approval | `POST /api/v1/payroll/runs/{id}/submit` | `payroll.prepare` | BR-PRL-030, BR-PRL-081, BR-APR-001; revised by T-PRL-RUN RUN-1 (built 2026-12-19) and V338 HR-4 (designed 2026-12-20: the annex frozen); revised by T-PRL-RUN RUN-5 (designed 2026-12-20; the gate is built after RUN-4): BR-PRL-062, BR-PRL-053 |
| UC-PRL-091 | Save an employee's card: the operator's check of one computed employee (RUN-5) | `POST /api/v1/payroll/runs/{id}/cards/{employeeId}` | `payroll.prepare` | BR-PRL-062, BR-PRL-053, BR-PRL-030 |
| UC-PRL-092 | Generate the operator report of a draft run (RUN-5) | `POST /api/v1/payroll/runs/{id}/operator-reports` | `payroll.prepare` | BR-PRL-062, BR-PRL-053, BR-PRL-030, BR-PRL-054, BR-PRL-057, BR-PRL-076 |
| UC-PRL-024 | Discard a draft run | `POST /api/v1/payroll/runs/{id}/discard` | `payroll.prepare` | BR-PRL-030 |

### Operations head Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-PRL-010 | List pay periods with their novelty state | `GET /api/v1/payroll/periods` | `payroll.read` or `payroll.validate` or `payroll.attendance` | BR-PRL-021, BR-PRL-023, BR-PRL-003, BR-PRL-004 |
| UC-PRL-012 | See a period's attendance and novedades | `GET /api/v1/payroll/periods/{id}/attendance` | `payroll.attendance` or `payroll.validate` | BR-PRL-022, BR-PRL-023 |
| UC-PRL-015 | Validate a period's novedades | `POST /api/v1/payroll/periods/{id}/validate` | `payroll.validate` | BR-PRL-023 |
| UC-PRL-016 | Reopen a validated period with a reason | `POST /api/v1/payroll/periods/{id}/reopen` | `payroll.validate` | BR-PRL-023 |

### Accountant Use Cases

From T-PRL P1 (built 2026-12-14).

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-PRL-048 | Review a run (the accountant's validation step) | `POST /api/v1/payroll/runs/{id}/review` | `payroll.review` | BR-PRL-030, BR-PRL-081, BR-APR-001, BR-APR-002, BR-PRL-071; revised by T-PRL-RUN RUN-1 and V338 HR-1 stage 3 (built 2026-12-19) and V338 HR-4 (designed 2026-12-20: the annex compared); T-PRL-RUN RUN-5 (designed 2026-12-20): BR-PRL-062 (the reviewer reads the checked report) |
| UC-PRL-049 | Retired 2026-12-19 (V338:Q5, RUN-1), id never reused (endpoint removed): was "Close an approved run, posting its PL"; replaced by UC-PRL-026 (the lot's payment) and UC-PRL-022 | `POST /api/v1/payroll/runs/{id}/close` | none (retired) | BR-PRL-030 |
| UC-PRL-077 | Answer a held case with an outcome (the accountant), opening its round | `POST /api/v1/payroll/held-cases/{id}/answer` | `payroll.review` | BR-PRL-052, BR-PRL-053, BR-APR-002 |

### Finance manager Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-PRL-053 | Approve a pay change (a salary is typed back) | `POST /api/v1/payroll/pay-changes/{id}/approve` | `payroll_change.approve` | BR-PRL-042, BR-PRL-043, BR-PRL-045, BR-PRL-046, BR-PRL-020, BR-PRL-017, BR-PRL-038, BR-PRL-019, BR-APR-001, BR-APR-002 |
| UC-PRL-054 | Close a pay change unauthorised ("No autorizada"), with a note | `POST /api/v1/payroll/pay-changes/{id}/reject` | `payroll_change.approve` | BR-PRL-042, BR-PRL-078, BR-PRL-079, BR-APR-001, BR-APR-002 |
| UC-PRL-120 | Return a pay change for correction, with a note | `POST /api/v1/payroll/pay-changes/{id}/return` | `payroll_change.approve` | BR-PRL-042, BR-PRL-078, BR-PRL-079, BR-APR-002 |
| UC-PRL-117 | Authorise a file change (values in force checked unchanged) | `POST /api/v1/payroll/file-changes/{id}/approve` | `payroll_change.approve` | BR-PRL-077, BR-PRL-019, BR-PRL-020, BR-PRL-070, BR-SUP-023, BR-APR-001, BR-APR-002 |
| UC-PRL-118 | Return a file change for correction, with a note | `POST /api/v1/payroll/file-changes/{id}/return` | `payroll_change.approve` | BR-PRL-078, BR-PRL-079, BR-APR-002 |
| UC-PRL-119 | Close a file change unauthorised ("No autorizada"), with a note | `POST /api/v1/payroll/file-changes/{id}/close` | `payroll_change.approve` | BR-PRL-078, BR-PRL-079, BR-APR-002 |
| UC-PRL-058 | Approve a staff document | `POST /api/v1/payroll/staff-documents/{id}/approve` | `payroll_change.approve` | BR-PRL-047, BR-PRL-023, BR-PRL-005 |
| UC-PRL-059 | Return a staff document for correction, with a note | `POST /api/v1/payroll/staff-documents/{id}/reject` | `payroll_change.approve` | BR-PRL-047, BR-PRL-078, BR-PRL-079 |
| UC-PRL-124 | Gerencia's board: every request waiting for her (pay changes, file changes, staff documents), with what to review | `GET /api/v1/payroll/decisions` | `payroll_change.approve` | BR-PRL-080, BR-PRL-042, BR-PRL-047, BR-PRL-077, BR-APR-002 |
| UC-PRL-125 | Decide several requests at once (authorise, return or close, each with its note) | `POST /api/v1/payroll/decisions` | `payroll_change.approve` | BR-PRL-080, BR-PRL-079, BR-PRL-042, BR-PRL-047, BR-PRL-077, BR-PRL-078, BR-APR-002 |
| UC-PRL-062 | Approve an opening | `POST /api/v1/payroll/benefit-openings/{id}/approve` | `payroll_change.approve` | BR-PRL-048 |
| UC-PRL-063 | Reject an opening with a reason | `POST /api/v1/payroll/benefit-openings/{id}/reject` | `payroll_change.approve` | BR-PRL-048 |
| UC-PRL-069 | Approve an application (balance checked again) | `POST /api/v1/payroll/benefit-applications/{id}/approve` | `payroll_change.approve` | BR-PRL-050 |
| UC-PRL-070 | Reject an application with a reason | `POST /api/v1/payroll/benefit-applications/{id}/reject` | `payroll_change.approve` | BR-PRL-050 |
| UC-PRL-018 | List runs | `GET /api/v1/payroll/runs` | `payroll.read` | BR-PRL-030 |
| UC-PRL-019 | See a run | `GET /api/v1/payroll/runs/{id}` | `payroll.read` | BR-PRL-026, BR-PRL-031, BR-PRL-020; revised by T-PRL-RUN RUN-5 (designed 2026-12-20): BR-PRL-041 (the four-dimension readout), BR-PRL-062 (each card and the latest report) |
| UC-PRL-094 | Management payment-control report: authorised, batched, posted and the difference per employee (RUN-5) | `GET /api/v1/payroll/reports/payment-control` | `payroll.payment_control` | BR-PRL-063, BR-PRL-051, BR-PRL-031, BR-PRL-052, BR-PRL-026 |
| UC-PRL-022 | Approve a reviewed run (Gerencia's final step; makes the first payment lot) | `POST /api/v1/payroll/runs/{id}/approve` | `payroll.approve` | BR-PRL-030, BR-PRL-081, BR-APR-001, BR-APR-002; revised by T-PRL-RUN RUN-1 (built 2026-12-19) and V338 HR-4 (designed 2026-12-20: the annex compared) |
| UC-PRL-023 | Return a run to draft with a reason (also from `APROBADA`, RUN-1) | `POST /api/v1/payroll/runs/{id}/reject` | `payroll.review` or `payroll.approve`, by the run's status | BR-PRL-030, BR-APR-001, BR-APR-002; revised by T-PRL-RUN RUN-1 (built 2026-12-19) |
| UC-PRL-025 | Void an approved run with no paid lot, or a closed one | `POST /api/v1/payroll/runs/{id}/void` | `payroll.void` | BR-PRL-032, BR-APR-007; revised by T-PRL-RUN RUN-1 (built 2026-12-19) |
| UC-PRL-029 | Void a lot's payment | `POST /api/v1/payroll/runs/{id}/payment/void` | `payroll.void` | BR-PRL-033; revised by T-PRL-RUN RUN-1 (built 2026-12-19) |
| UC-PRL-072 | Void a paid application | `POST /api/v1/payroll/benefit-applications/{id}/void` | `payroll.void` | BR-PRL-050, BR-APR-007, BR-TRE-013, BR-TRE-018 |
| UC-PRL-032 | Void a contribution payment | `POST /api/v1/payroll/contribution-payments/{id}/void` | `payroll.void` | BR-PRL-035 |
| UC-PRL-075 | Hold an employee out of a run under review (Gerencia's note) | `POST /api/v1/payroll/runs/{id}/held-cases` | `payroll.approve` | BR-PRL-052, BR-PRL-053, BR-APR-002 |
| UC-PRL-076 | Take a hold back before the approval | `POST /api/v1/payroll/held-cases/{id}/remove` | `payroll.approve` | BR-PRL-052 |
| UC-PRL-078 | Release a held case: the outcome is applied and the employee joins a lot | `POST /api/v1/payroll/held-cases/{id}/release` | `payroll.approve` | BR-PRL-052, BR-PRL-051, BR-PRL-053, BR-PRL-031, BR-APR-002 |
| UC-PRL-079 | Send a held case back to the accountant with a note | `POST /api/v1/payroll/held-cases/{id}/ask` | `payroll.approve` | BR-PRL-052, BR-PRL-053, BR-APR-002 |

### Treasury Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-PRL-026 | Pay a payment lot: one transfer and a cheque per employee paid by cheque | `POST /api/v1/payroll/runs/{id}/payment` | `payroll.pay` | BR-PRL-033, BR-PRL-040, BR-NUM-001, BR-TRE-011, BR-SUP-023; revised by T-PRL-RUN RUN-1 (built 2026-12-19) |
| UC-PRL-027 | The lot payment's bank file | `GET /api/v1/payroll/runs/{id}/payment/bank-file` | `payroll.pay` | BR-PRL-033; revised by T-PRL-RUN RUN-1 (built 2026-12-19) |
| UC-PRL-050 | Lotes de pago: the lots waiting for payment and the paid ones | `GET /api/v1/payroll/batches` | `payroll.pay` or `payroll.read` | BR-PRL-033; revised by T-PRL-RUN RUN-1 (built 2026-12-19) |
| UC-PRL-071 | Pay an application from a bank account, posting EG | `POST /api/v1/payroll/benefit-applications/{id}/payment` | `payroll.pay` | BR-PRL-050, BR-TRE-008, BR-TRE-011, BR-TRE-018, BR-NUM-001 |
| UC-PRL-030 | Record a month's IGSS (with INTECAP) or IRTRA payment | `POST /api/v1/payroll/contribution-payments` | `payroll.pay` | BR-PRL-035, BR-NUM-002, BR-TAX-017, BR-TAX-019 |
| UC-PRL-031 | List contribution payments | `GET /api/v1/payroll/contribution-payments` | `payroll.read` or `payroll.pay` | BR-PRL-035 |
| UC-PRL-042 | See a contribution payment | `GET /api/v1/payroll/contribution-payments/{id}` | `payroll.read` or `payroll.pay` | BR-PRL-035 |
| UC-PRL-043 | What a month owes of IGSS and IRTRA | `GET /api/v1/payroll/contribution-payments/due` | `payroll.read` or `payroll.pay` | BR-PRL-035 |
| UC-PRL-074 | See a payment lot with its lines (method and the bank details' snapshot) | `GET /api/v1/payroll/lots/{id}` | `payroll.pay` or `payroll.read` | BR-PRL-051, BR-PRL-033 |
| UC-PRL-080 | List held cases (the ones to answer or release) | `GET /api/v1/payroll/held-cases` | `payroll.read` | BR-PRL-052 |
| UC-PRL-081 | Set a cut's advance: the rate, the rules, the account, the bank and the confirmations | `PUT /api/v1/payroll/runs/{id}/advance-rules` | `payroll.prepare` | BR-PRL-054, BR-PRL-055 |
| UC-PRL-082 | Confirm the advance's load | `POST /api/v1/payroll/runs/{id}/load-confirmation` | `payroll.prepare` | BR-PRL-054 |
| UC-PRL-083 | Recall a submitted advance to edit it | `POST /api/v1/payroll/runs/{id}/recall` | `payroll.prepare` | BR-PRL-054, BR-PRL-030 |
| UC-PRL-084 | The advance ledger of a month, with its reconciliation with the books | `GET /api/v1/payroll/advances` | `payroll.read` | BR-PRL-056, BR-PRL-021, BR-PRL-026 |
| UC-PRL-085 | The accounts and banks an advance's cut may name | `GET /api/v1/payroll/advance-options` | `payroll.prepare` | BR-PRL-055 |
| UC-PRL-086 | List a period's monthly entries with the values they replace (RUN-3) | `GET /api/v1/payroll/periods/{id}/monthly-entries` | `payroll.read` | BR-PRL-057, BR-PRL-043 |
| UC-PRL-087 | Discard a draft monthly entry (RUN-3) | `POST /api/v1/payroll/monthly-entries/{id}/discard` | `payroll.prepare` | BR-PRL-057 |
| UC-PRL-088 | Record an employee's deductions in a settlement: judicial, loan and fee overrides, salary advances (RUN-4) | `PUT /api/v1/payroll/runs/{id}/deductions/{employeeId}` | `payroll.prepare` | BR-PRL-058, BR-PRL-059, BR-PRL-060 |
| UC-PRL-089 | Record an employee's ISR for the month: the rule's figure or the operator's amount (RUN-4) | `PUT /api/v1/payroll/runs/{id}/isr/{employeeId}` | `payroll.prepare` | BR-PRL-061 |
| UC-PRL-090 | The salary advances open for a settlement (RUN-4) | `GET /api/v1/payroll/runs/{id}/salary-advances` | `payroll.read` | BR-PRL-059 |
| UC-PRL-095 | Save an employee's monthly entry of a period: hours, extra bonus, productivity (RUN-3) | `PUT /api/v1/payroll/periods/{id}/monthly-entries/{employeeId}` | `payroll.prepare` | BR-PRL-057, BR-PRL-043, BR-PRL-070 |

### Reader Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-PRL-028 | Payslips to print and sign | `GET /api/v1/payroll/runs/{id}/payslips` | `payroll.read` | BR-PRL-033; revised by T-PRL-RUN RUN-1 (built 2026-12-19) |
| UC-PRL-033 | Salary book of a year | `GET /api/v1/payroll/reports/salary-book` | `payroll.read` | BR-PRL-015 |
| UC-PRL-034 | The month's IGSS payroll | `GET /api/v1/payroll/reports/igss` | `payroll.read` | BR-TAX-017 |
| UC-PRL-035 | ISR on salaries: a month's total | `GET /api/v1/payroll/reports/isr` | `payroll.read` | BR-PRL-016, BR-PRL-028, BR-TAX-012 |
| UC-PRL-044 | An employee's yearly ISR certificate | `GET /api/v1/payroll/reports/isr-certificate` | `payroll.read` | BR-PRL-016 |
| UC-PRL-052 | List pay changes | `GET /api/v1/payroll/pay-changes` | `payroll.read` | BR-PRL-042 |
| UC-PRL-115 | List file changes | `GET /api/v1/payroll/file-changes` | `payroll.read` | BR-PRL-077 |
| UC-PRL-116 | See a file change with its revisions | `GET /api/v1/payroll/file-changes/{id}` | `payroll.read` | BR-PRL-077, BR-PRL-078 |
| UC-PRL-106 | List movements | `GET /api/v1/payroll/movements` | `payroll.read` | BR-PRL-071 |
| UC-PRL-107 | See a movement with its revisions | `GET /api/v1/payroll/movements/{id}` | `payroll.read` | BR-PRL-071, BR-PRL-078 |
| UC-PRL-108 | Download a suspension's proof | `GET /api/v1/payroll/movements/{id}/proof` | `payroll.read` | BR-PRL-073 |
| UC-PRL-109 | See a fortnight's control: declarations, movements, roster, pending items and fingerprints | `GET /api/v1/payroll/periods/{id}/personnel-control` | `payroll.read` | BR-PRL-075, BR-PRL-076 |
| UC-PRL-126 | A run's personnel annex as submitted, to read and print | `GET /api/v1/payroll/runs/{id}/personnel-annex` | `payroll.read` | BR-PRL-081, BR-PRL-053, BR-PRL-076 |
| UC-PRL-127 | What a settlement has stored of the deductions and the ISR (RUN-4) | `GET /api/v1/payroll/runs/{id}/deductions` | `payroll.read` | BR-PRL-058, BR-PRL-060, BR-PRL-061, BR-PRL-059 |
| UC-PRL-093 | See an operator report: what the reviewer reads, with the four-dimension readout (RUN-5) | `GET /api/v1/payroll/operator-reports/{id}` | `payroll.read` | BR-PRL-062, BR-PRL-041, BR-PRL-031, BR-PRL-075 |
| UC-PRL-093 | See an operator report: what the reviewer reads, with the four-dimension readout (RUN-5) | `GET /api/v1/payroll/operator-reports/{id}` | `payroll.read` | BR-PRL-062, BR-PRL-031, BR-PRL-075 |
| UC-PRL-037 | See an employee's finiquito draft and its computation, to print | `GET /api/v1/payroll/employees/{id}/settlement-draft` | `payroll.read` | BR-PRL-082 |
| UC-PRL-038 | List the finiquito drafts | `GET /api/v1/payroll/settlement-drafts` | `payroll.read` | BR-PRL-082 |
| UC-PRL-055 | Loans and their deductions (the loan report) | `GET /api/v1/payroll/loans` | `payroll.read` | BR-PRL-046 |
| UC-PRL-057 | List staff documents | `GET /api/v1/payroll/staff-documents` | `payroll.read` | BR-PRL-047 |
| UC-PRL-060 | An employee's benefit account by benefit and cycle, at a date | `GET /api/v1/payroll/employees/{id}/benefits` | `payroll.read` | BR-PRL-048, BR-PRL-049 |
| UC-PRL-064 | Provisions report: a month's four provisions per employee and dimension | `GET /api/v1/payroll/reports/provisions` | `payroll.read` | BR-PRL-029 |
| UC-PRL-065 | Every employee's benefit balances at a date | `GET /api/v1/payroll/reports/benefits` | `payroll.read` | BR-PRL-048 |
| UC-PRL-066 | Payroll's event log (its audit events) | `GET /api/v1/payroll/reports/events` | `payroll.read` | BR-PRL-015 |
| UC-PRL-068 | List applications (Treasury's queue: `AUTORIZADA`) | `GET /api/v1/payroll/benefit-applications` | `payroll.read` or `payroll.pay` | BR-PRL-050 |
| UC-PRL-073 | List the opening balances (the pending ones to decide) | `GET /api/v1/payroll/benefit-openings` | `payroll.read` | BR-PRL-048 |

Ids: the list's UC-PRL-001, 031 and 035 each had several endpoints; one endpoint per use case splits them into UC-PRL-041 (the settings' change), UC-PRL-042 and UC-PRL-043 (a contribution payment, and what a month owes) and UC-PRL-044 (the ISR certificate). The coordinator's override (a contribution payment approved by another person) adds UC-PRL-045 and UC-PRL-046; the pay period opened on demand needs UC-PRL-047. UC-PRL-036..038 are the termination settlement (the finiquito, V338 HR-5, 2026-12-19: the 20-21 list's decision 9, fulfilled); UC-PRL-039 and UC-PRL-040 stay unused. The revisions of UC-PER-003, UC-PER-006 and UC-REP-004 (payroll's close check and "Por atender", BR-PRL-037) are written in their own files. T-PRL P1 (2026-12-14, the list `docs/decisions/lists/v270/T-PRL.md`) adds UC-PRL-048 (review), UC-PRL-049 (close) and UC-PRL-050 (Lotes de nómina); UC-PRL-051..059 are T-PRL P3's (2026-12-14: pay changes, loans, staff documents; UC-PRL-007 is retired by it) and UC-PRL-060..072 belong to the later slices.

---

## Use Cases

- [UC-PRL-001: See the company's payroll settings](PRL/UC-PRL-001.md)

- [UC-PRL-041: Change the company's payroll settings](PRL/UC-PRL-041.md)

- [UC-PRL-002: The legal parameters in force on a date](PRL/UC-PRL-002.md)

- [UC-PRL-003: Open an employee's labour file](PRL/UC-PRL-003.md)

- [UC-PRL-004: List labour files](PRL/UC-PRL-004.md)

- [UC-PRL-005: See a labour file](PRL/UC-PRL-005.md)

- [UC-PRL-006: Retired: Change a labour file (not its salary)](PRL/UC-PRL-006.md)

- [UC-PRL-007: Set a salary from a date (retired)](PRL/UC-PRL-007.md)

- [UC-PRL-008: Assign a guard to a post from a date](PRL/UC-PRL-008.md)

- [UC-PRL-009: Retired: End an employment](PRL/UC-PRL-009.md)

- [UC-PRL-047: Open a pay period](PRL/UC-PRL-047.md)

- [UC-PRL-010: List pay periods with their novelty state](PRL/UC-PRL-010.md)

- [UC-PRL-011: Import an attendance file for a period](PRL/UC-PRL-011.md)

- [UC-PRL-012: See a period's attendance and novedades](PRL/UC-PRL-012.md)

- [UC-PRL-013: Correct an attendance row](PRL/UC-PRL-013.md)

- [UC-PRL-014: Record an employee's novedades of a period](PRL/UC-PRL-014.md)

- [UC-PRL-015: Validate a period's novedades](PRL/UC-PRL-015.md)

- [UC-PRL-016: Reopen a validated period with a reason](PRL/UC-PRL-016.md)

## Use cases designed for slices 20d to 20g

These are written with the text of slice 20 (2026-12-11) and built in their stages; each stage completes its own error-code rows, entities and test details when it is built. The figures are computed as BR-PRL-024..031 state them.

- [UC-PRL-017: Prepare a run](PRL/UC-PRL-017.md)

- [UC-PRL-018: List runs](PRL/UC-PRL-018.md)

- [UC-PRL-019: See a run](PRL/UC-PRL-019.md)

- [UC-PRL-020: Recompute a draft run](PRL/UC-PRL-020.md)

- [UC-PRL-021: Submit a run for review and approval](PRL/UC-PRL-021.md)

- [UC-PRL-022: Approve a reviewed run (Gerencia's final step)](PRL/UC-PRL-022.md)

- [UC-PRL-023: Return a run to draft with a reason](PRL/UC-PRL-023.md)

- [UC-PRL-024: Discard a draft run](PRL/UC-PRL-024.md)

- [UC-PRL-025: Void an approved or closed, unpaid run](PRL/UC-PRL-025.md)

- [UC-PRL-026: Pay a closed run: one transfer and a cheque per employee paid by cheque](PRL/UC-PRL-026.md)

- [UC-PRL-027: The run payment's bank file](PRL/UC-PRL-027.md)

- [UC-PRL-028: Payslips to print and sign](PRL/UC-PRL-028.md)

- [UC-PRL-029: Void a run's payment](PRL/UC-PRL-029.md)

- [UC-PRL-030: Record a month's IGSS (with INTECAP) or IRTRA payment](PRL/UC-PRL-030.md)

- [UC-PRL-031: List contribution payments](PRL/UC-PRL-031.md)

- [UC-PRL-042: See a contribution payment](PRL/UC-PRL-042.md)

- [UC-PRL-043: What a month owes of IGSS and IRTRA](PRL/UC-PRL-043.md)

- [UC-PRL-032: Void a contribution payment](PRL/UC-PRL-032.md)

- [UC-PRL-033: Salary book of a year](PRL/UC-PRL-033.md)

- [UC-PRL-034: The month's IGSS payroll](PRL/UC-PRL-034.md)

- [UC-PRL-035: ISR on salaries: a month's total](PRL/UC-PRL-035.md)

- [UC-PRL-044: An employee's yearly ISR certificate](PRL/UC-PRL-044.md)

## Use cases of T-PRL P1 (built 2026-12-14)

The run's flow, cheques and Lotes de nómina (R-39, R-40, R-48, N-42); the list is `docs/decisions/lists/v270/T-PRL.md`, "P1". The use cases UC-PRL-021, 022, 023, 025, 026, 027, 028, 029 (consequence), 003, 006, 018, 019, 043 above carry the revisions.

- [UC-PRL-048: Review a run (the accountant's validation step)](PRL/UC-PRL-048.md)

- [UC-PRL-049: Retired: Close an approved run, posting its PL](PRL/UC-PRL-049.md)

- [UC-PRL-050: Lotes de nómina: the runs waiting for payment and the paid ones](PRL/UC-PRL-050.md)

## Use cases of T-PRL P3 (built 2026-12-15)

Pay changes, pay concepts, loans and association fees, the IGSS opt-in and staff documents (N-37, N-38, N-40, R-37, R-38, R-43); the list is `docs/decisions/lists/v270/T-PRL.md`, "P3". UC-PRL-007 is retired (replaced by UC-PRL-051 for `SUELDO`); UC-PRL-003, 005, 014, 015, 017, 019, 021, 025 and 049 above carry the revisions.

- [UC-PRL-051: Propose a pay change](PRL/UC-PRL-051.md)

- [UC-PRL-052: List pay changes](PRL/UC-PRL-052.md)

- [UC-PRL-053: Approve a pay change (a salary is typed back)](PRL/UC-PRL-053.md)

- [UC-PRL-054: Close a pay change unauthorised ("No autorizada"), with a note](PRL/UC-PRL-054.md)

- [UC-PRL-055: Loans and their deductions (the loan report)](PRL/UC-PRL-055.md)

- [UC-PRL-056: Record a staff document](PRL/UC-PRL-056.md)

- [UC-PRL-057: List staff documents](PRL/UC-PRL-057.md)

- [UC-PRL-058: Approve a staff document](PRL/UC-PRL-058.md)

- [UC-PRL-059: Return a staff document for correction, with a note](PRL/UC-PRL-059.md)

## Use cases of T-PRL P4 (built 2026-12-15)

Benefit accounts, applications, vacation accrual, reports, the file's extra fields and the salary book's yearly page (N-41, N-42, N-43, N-44, R-47, T-PRL D-2); the list is `docs/decisions/lists/v270/T-PRL.md`, "P4". UC-PRL-003, 005, 006, 001, 041, 034, 014, 017, 020, 025, 033 and 049 carry the revisions. UC-PRL-036..040 stay reserved for the finiquito.

- [UC-PRL-060: An employee's benefit account by benefit and cycle, at a date](PRL/UC-PRL-060.md)

- [UC-PRL-061: Record an opening balance](PRL/UC-PRL-061.md)

- [UC-PRL-062: Approve an opening](PRL/UC-PRL-062.md)

- [UC-PRL-063: Reject an opening with a reason](PRL/UC-PRL-063.md)

- [UC-PRL-064: Provisions report: a month's four provisions per employee and dimension](PRL/UC-PRL-064.md)

- [UC-PRL-065: Every employee's benefit balances at a date](PRL/UC-PRL-065.md)

- [UC-PRL-066: Payroll's event log (its audit events)](PRL/UC-PRL-066.md)

- [UC-PRL-067: Request a cash application against the cycle's balance](PRL/UC-PRL-067.md)

- [UC-PRL-068: List applications (Treasury's queue: `AUTORIZADA`)](PRL/UC-PRL-068.md)

- [UC-PRL-069: Approve an application (balance checked again)](PRL/UC-PRL-069.md)

- [UC-PRL-070: Reject an application with a reason](PRL/UC-PRL-070.md)

- [UC-PRL-071: Pay an application from a bank account, posting EG](PRL/UC-PRL-071.md)

- [UC-PRL-072: Void a paid application](PRL/UC-PRL-072.md)

- [UC-PRL-073: List the opening balances (the pending ones to decide)](PRL/UC-PRL-073.md)

## Use cases of T-PRL-RUN RUN-1 (built 2026-12-19)

The run without the month-end close (V338:Q5): payment lots and the recipients' snapshot, held cases, the makers' bar, `payroll.close` and UC-PRL-049 retired. The list is `docs/decisions/lists/v338/T-PRL-RUN.md`, "RUN-1"; `RECONCILE.md` wins. UC-PRL-021, 022, 023, 025, 026, 027, 028, 029, 048, 050, 018, 019, 030, 043 and the readers of posted payroll (033, 034, 035, 044, 055, 060, 064, 065) are revised in place; UC-REP-004, UC-PER-003 and UC-PER-006 carry the pending kinds and the close check.

- [UC-PRL-074: See a payment lot with its lines (method and the bank details' snapshot)](PRL/UC-PRL-074.md)

- [UC-PRL-075: Hold an employee out of a run under review (Gerencia's note)](PRL/UC-PRL-075.md)

- [UC-PRL-076: Take a hold back before the approval](PRL/UC-PRL-076.md)

- [UC-PRL-077: Answer a held case with an outcome (the accountant), opening its round](PRL/UC-PRL-077.md)

- [UC-PRL-078: Release a held case: the outcome is applied and the employee joins a lot](PRL/UC-PRL-078.md)

- [UC-PRL-079: Send a held case back to the accountant with a note](PRL/UC-PRL-079.md)

- [UC-PRL-080: List held cases (the ones to answer or release)](PRL/UC-PRL-080.md)
- [UC-PRL-081: Set a cut's advance: the rate, the rules, the account, the bank and the confirmations](PRL/UC-PRL-081.md)
- [UC-PRL-082: Confirm the advance's load](PRL/UC-PRL-082.md)
- [UC-PRL-083: Recall a submitted advance to edit it](PRL/UC-PRL-083.md)
- [UC-PRL-084: The advance ledger of a month, with its reconciliation with the books](PRL/UC-PRL-084.md)
- [UC-PRL-085: The accounts and banks an advance's cut may name](PRL/UC-PRL-085.md)
- [UC-PRL-086: List a period's monthly entries with the values they replace](PRL/UC-PRL-086.md)
- [UC-PRL-087: Discard a draft monthly entry](PRL/UC-PRL-087.md)
- [UC-PRL-088: Record an employee's deductions in a settlement](PRL/UC-PRL-088.md)
- [UC-PRL-089: Record an employee's ISR for the month](PRL/UC-PRL-089.md)
- [UC-PRL-090: The salary advances open for a settlement](PRL/UC-PRL-090.md)
- [UC-PRL-095: Save an employee's monthly entry of a period](PRL/UC-PRL-095.md)

## Use cases of V338 HR-3 (stages A and B, backend built 2026-12-19)

File-change requests in five scopes, with drafts, return for correction and "No autorizada" (V338:Q6, BR-PRL-077..079); the list is `docs/decisions/lists/v338/T-PRL-HR.md`, "HR-3". Stage A is the backend of the file changes; stage B (UC-PRL-120..123 and the revisions of UC-PRL-051 to 054, 057 and 059) is the backend of the pay changes' and the documents' drafts, returns and corrections; the plans screen's web side and the screens follow in later stages. UC-PRL-006's direct change stays until the web stage moves the screens, and is retired then.

- [UC-PRL-112: Propose a file change in one scope, with its reason (or save its draft)](PRL/UC-PRL-112.md)

- [UC-PRL-113: Change a file-change request: complete a draft or correct a returned one, and send it](PRL/UC-PRL-113.md)

- [UC-PRL-114: Discard a draft file change](PRL/UC-PRL-114.md)

- [UC-PRL-115: List file changes](PRL/UC-PRL-115.md)

- [UC-PRL-116: See a file change with its revisions](PRL/UC-PRL-116.md)

- [UC-PRL-117: Authorise a file change (values in force checked unchanged)](PRL/UC-PRL-117.md)

- [UC-PRL-118: Return a file change for correction, with a note](PRL/UC-PRL-118.md)

- [UC-PRL-119: Close a file change unauthorised ("No autorizada"), with a note](PRL/UC-PRL-119.md)

- [UC-PRL-120: Return a pay change for correction, with a note](PRL/UC-PRL-120.md)

- [UC-PRL-121: Change a pay change: complete a draft or correct a returned one, and send it](PRL/UC-PRL-121.md)

- [UC-PRL-122: Discard a draft pay change](PRL/UC-PRL-122.md)

- [UC-PRL-123: Correct a returned staff document and send it again](PRL/UC-PRL-123.md)

## Use cases of V338 HR-1 (stage 1 backend built 2026-12-19; stage 2 designed)

Alta, Baja and IGSS suspension as personnel movements authorised with the run (V338:Q6, BR-PRL-071..074; the suspension labour items provisional on V338:Q7, Open conflict #48); the list is `docs/decisions/lists/v338/T-PRL-HR.md`, "HR-1". Stage 1 is the backend of the Alta and the Baja (UC-PRL-100, 101, 104..107); the suspension's proof and its record (UC-PRL-102, 103, 108, and 104..107 for a suspension) are stage 2, built 2026-12-19, and UC-PRL-056 takes the backed adjustment of an `AUSENCIA_SIN_GOCE`; the authorisation with the run's approval and the retirement of UC-PRL-009 are stage 3, built 2026-12-19 (UC-PRL-022, migration `V20261219060500`); the web is stage 5.

- [UC-PRL-100: Record an Alta (or save its draft)](PRL/UC-PRL-100.md)

- [UC-PRL-101: Record a Baja (or save its draft)](PRL/UC-PRL-101.md)

- [UC-PRL-102: Ask to upload a suspension's proof](PRL/UC-PRL-102.md)

- [UC-PRL-103: Record an IGSS suspension with its proof (or save its draft)](PRL/UC-PRL-103.md)

- [UC-PRL-104: Change a movement: complete a draft, or correct a registered one (a new revision)](PRL/UC-PRL-104.md)

- [UC-PRL-105: Withdraw a registered movement with a reason ("Retirada"), or discard a draft](PRL/UC-PRL-105.md)

- [UC-PRL-106: List movements](PRL/UC-PRL-106.md)

- [UC-PRL-107: See a movement with its revisions](PRL/UC-PRL-107.md)

- [UC-PRL-108: Download a suspension's proof](PRL/UC-PRL-108.md)

## Use cases of V338 HR-2 (stage 1, backend built 2026-12-20)

The "Control de personal" of a fortnight: three declarations, the roster and its confirmation (V338:Q7, V338:Q10, V338:Q11, BR-PRL-075, BR-PRL-076); the list is `docs/decisions/lists/v338/T-PRL-HR.md`, "HR-2". Stage 1 is these three endpoints and the seam `PersonnelControl`; the gate in the run's steps (UC-PRL-017, 020, 021, 048, 022) and the run's use of the roster are stage 2; the web is stage 3.

- [UC-PRL-109: See a fortnight's control: declarations, movements, roster, pending items and fingerprints](PRL/UC-PRL-109.md)

- [UC-PRL-110: Declare "Sí" or "No" for a kind of movement, on the fingerprint seen](PRL/UC-PRL-110.md)

- [UC-PRL-111: Confirm the roster and start recording the run ("Confirmar personal e iniciar grabación")](PRL/UC-PRL-111.md)

## Use cases of V338 HR-4 (designed 2026-12-20)

Gerencia's decision board and the run's personnel annex (V338:Q6, BR-PRL-080, BR-PRL-081); the list is `docs/decisions/lists/v338/T-PRL-HR.md`, "HR-4". The annex's freeze and its two comparisons are written into UC-PRL-021, UC-PRL-048 and UC-PRL-022 (one line each in `PayrollRunService`); the cases of all three are under UC-PRL-126.

- [UC-PRL-124: Gerencia's board: every request waiting for her (pay changes, file changes, staff documents), with what to review](PRL/UC-PRL-124.md)

- [UC-PRL-125: Decide several requests at once (authorise, return or close, each with its note)](PRL/UC-PRL-125.md)

- [UC-PRL-126: A run's personnel annex as submitted, to read and print](PRL/UC-PRL-126.md)
- [UC-PRL-127: What a settlement has stored of the deductions and the ISR](PRL/UC-PRL-127.md)

## Use cases of V338 HR-5 (stage 1, backend built 2026-12-19)

The finiquito: a draft of the benefits owed at termination (aguinaldo, Bono 14, vacation, severance), computed exactly and checked, that posts and pays nothing (V338:Q7, V338:Q10, BR-PRL-082); the list is `docs/decisions/lists/v338/T-PRL-HR.md`, "HR-5". Stage 2, the web and the print, is built (2026-12-19).

- [UC-PRL-036: Save an employee's finiquito draft (computed and checked)](PRL/UC-PRL-036.md)

- [UC-PRL-037: See an employee's finiquito draft and its computation, to print](PRL/UC-PRL-037.md)

- [UC-PRL-038: List the finiquito drafts](PRL/UC-PRL-038.md)

## Use cases of T-PRL-RUN RUN-5 (read-only half, designed 2026-12-20)

The operator's check before the submission and Gerencia's payment control (V338:Q6, V3-C12, C-L6, C-L5; BR-PRL-062, BR-PRL-063); the list is `docs/decisions/lists/v338/T-PRL-RUN.md`, "RUN-5". UC-PRL-019 (the four-dimension readout and the cards on the run), UC-PRL-021 (the submission's gate: built last, after RUN-4 lands) and UC-PRL-048 (the reviewer reads the checked report) are revised; the cases of the gate are under UC-PRL-091 and UC-PRL-092. Stage 3 (the proportional split of a guard's lines by project and the four-dimension refusal, posting) and stage 1 (the IGSS base, UC-PRL-017) are not these use cases.

- [UC-PRL-091: Save an employee's card (the operator's check of one computed employee)](PRL/UC-PRL-091.md)
- [UC-PRL-092: Generate the operator report of a draft run](PRL/UC-PRL-092.md)
- [UC-PRL-093: See an operator report (what the reviewer reads)](PRL/UC-PRL-093.md)
- [UC-PRL-094: Management payment-control report](PRL/UC-PRL-094.md)

## Implementation Status

| UC | Status |
|---|---|
| UC-PRL-001 | Revised, built 2026-12-14 (backend) and 2026-12-15 (web) (T-PRL P2: the rates leave); as built before it: built (backend and web, slice 20a, 2026-12-11); revised by T-PRL P4 (built 2026-12-15, backend and web): the employer's IGSS number |
| UC-PRL-002 | Implemented (backend and web, slice 20a, 2026-12-11) |
| UC-PRL-003 | Revised, backend built 2026-12-19 (V338 PRL-0: the contract permissions, ISR method, names and licence status; BR-PRL-070; web pending); as built before it: revised, built 2026-12-15 (T-PRL P3: a note, the first salary only; no code beyond the retirement of UC-PRL-007); as built before it: Revised, built 2026-12-14 (backend) and 2026-12-15 (web) (T-PRL P2: the frequency `MENSUAL_ANTICIPO`); as built before it: built 2026-12-15 (T-PRL P1: `paymentMethod`, backend and web); first built in backend and web, slice 20a, 2026-12-11; revised by T-PRL P4 (built 2026-12-15, backend and web): the extra fields; V270 slice A3 (built 2026-12-15) removed slice 20f's store deduction from the text, the code and the tests of this use case Revision UX-37 (web: the action reads "Cargar expediente existente", a new hire goes through Altas): designed 2026-12-21, not built. |
| UC-PRL-004 | Revised, backend built 2026-12-19 (V338 PRL-0: the list carries the names; web pending); as built before it: implemented (backend and web, slice 20a, 2026-12-11) |
| UC-PRL-005 | Revised, backend built 2026-12-19 (V338 PRL-0: the contract permissions, ISR method, names and licence status; BR-PRL-070; web pending); as built before it: revised, backend built 2026-12-15 (T-PRL P3 code stage; web built 2026-12-15, T-PRL P3 web stage); as built before it: built (backend and web, slice 20a, 2026-12-11); revised by T-PRL P4 (built 2026-12-15, backend and web): the extra fields, the benefits link and the vacation block; V270 slice A3 (built 2026-12-15) removed slice 20f's store deduction from the text, the code and the tests of this use case |
| UC-PRL-006 | Retired 2026-12-19 (V338 HR-3): the endpoint `PATCH /api/v1/payroll/employees/{id}`, its schema `LabourFilePatch` and its test cases TC-PRL-006-01..09 are removed (they moved to TC-PRL-112-12..14 and TC-PRL-117-10 and the existing 112 and 117 cases; the use case file lists where); the use case file keeps the id. Built until then in slice 20a (2026-12-11) |
| UC-PRL-007 | Retired by T-PRL P3 (built 2026-12-15): replaced by UC-PRL-051 for `SUELDO`, its endpoint and its tests (TC-PRL-007-01 to -03) removed, TC-PRL-007-04 moved to TC-PRL-005-05 and its id never reused; as built before it: built (backend and web, slice 20a, 2026-12-11) |
| UC-PRL-008 | Implemented (backend and web, slice 20b, 2026-12-11) |
| UC-PRL-009 | Retired 2026-12-19 (V338 HR-1 stage 3): the endpoint `POST /api/v1/payroll/employees/{id}/termination`, `TerminationRequest` and `LabourFileService.terminate` are removed; a file ends only with an authorised Baja (UC-PRL-101, UC-PRL-022); the use case file lists where its tests went |
| UC-PRL-010 | Implemented (backend and web, slice 20c, 2026-12-11) |
| UC-PRL-011 | Implemented (backend and web, slice 20c, 2026-12-11) |
| UC-PRL-012 | Implemented (backend and web, slice 20c, 2026-12-11) |
| UC-PRL-013 | Implemented (backend and web, slice 20c, 2026-12-11) |
| UC-PRL-014 | Revised, built 2026-12-15 (T-PRL P3: a note, V270's overtime change stays here; no code beyond the retirement of UC-PRL-007); as built before it: built (backend and web, slice 20c, 2026-12-11); revised by T-PRL P4 (built 2026-12-15, backend and web): vacation days checked against the accrual |
| UC-PRL-015 | Revised, backend built 2026-12-15 (T-PRL P3 code stage) and web built 2026-12-18 (V270 parity: the documents' days on the attendance screen); as built before it: built (backend and web, slice 20c, 2026-12-11) |
| UC-PRL-016 | Implemented (backend and web, slice 20c, 2026-12-11) |
| UC-PRL-017 | Revised, backend built 2026-12-15 (T-PRL P3 code stage; web built 2026-12-15, T-PRL P3 web stage); as built before it: Revised, built 2026-12-14 (backend) and 2026-12-15 (web) (T-PRL P2: the `ANTICIPO` run, the settlement, the provisions at exact fractions, the per-dimension check); as built before it: built (backend and web, slice 20d, 2026-12-11; the kinds AGUINALDO and BONO14 in 20h); revised by T-PRL P4 (built 2026-12-15, backend and web): a 20h run nets the cycle's paid applications; V270 slice A3 (built 2026-12-15) removed slice 20f's store deduction from the text, the code and the tests of this use case |
| UC-PRL-018 | Built 2026-12-19 (T-PRL-RUN RUN-1, backend and web): the lots and cases on the run; before RUN-1: Implemented 2026-12-15 (T-PRL P1, backend and web); first built in backend and web, slice 20d, 2026-12-11 |
| UC-PRL-019 | Built 2026-12-19 (T-PRL-RUN RUN-1, backend and web): the lots, the cases, the NOM and PROV preview; before RUN-1: Revised, backend built 2026-12-15 (T-PRL P3 code stage) and web built 2026-12-18 (V270 parity: the loan's balance and the pending-changes warning on the run's page); as built before it: Revised, built 2026-12-14 (backend) and 2026-12-15 (web) (T-PRL P2: the advance, `ANTICIPO_APLICADO`, the preview by pair); as built before it: Backend built 2026-12-14 (T-PRL P1: the statuses, the four people, the last return's reason, each employee's payment method and cheque, the payment's split; web built 2026-12-15); first built in backend and web, slice 20d, 2026-12-11; V270 slice A3 (built 2026-12-15) removed slice 20f's store deduction from the text, the code and the tests of this use case. **T-PRL-RUN RUN-5 read-only half (designed 2026-12-20, not built):** `dimensionBalance` and `dimensionBalanced` on the response (the NOM and PROV net per branch x cost centre x business line x project, a readout that never refuses), `employees[].card` and `operatorReport`; TC-PRL-019-30..34 |
| UC-PRL-020 | Built (backend and web, slice 20d, 2026-12-11); revised by T-PRL P4 (built 2026-12-15, backend and web): a recompute re-reads the applications |
| UC-PRL-021 | Built 2026-12-19 (T-PRL-RUN RUN-1, backend and web): the recipients' snapshot, the makers; TC-PRL-021-06..10; before RUN-1: Revised, backend built 2026-12-15 (T-PRL P3 code stage; web built 2026-12-15, T-PRL P3 web stage); as built before it: built 2026-12-15 (T-PRL P1, backend and web); first built in backend and web, slice 20d, 2026-12-11; V338 HR-4 designed 2026-12-20: the annex (frozen at the submission; TC-PRL-126-xx). **T-PRL-RUN RUN-5 (designed 2026-12-20): gate not built (waits for RUN-4's merge):** the body `{operatorReportId, checked: true}`, `PRL_CARDS_UNSAVED`, `PRL_OPERATOR_REPORT_STALE`, `PRL_OPERATOR_REPORT_NOT_CHECKED`, the card savers and the report's generator as makers; its cases are TC-PRL-091-11..14 and TC-PRL-092-09..12 |
| UC-PRL-022 | Revised 2026-12-19 (V338 HR-1 stage 3, backend): the approval authorises the fortnight's movements (TC-PRL-022-55..59). Built 2026-12-19 (T-PRL-RUN RUN-1, backend and web): the first lot, the held marks sent, the zero-net run; TC-PRL-022-21..29; before RUN-1: Implemented 2026-12-15 (T-PRL P1, backend and web); first built in backend and web, slice 20d, 2026-12-11; V270 slice A3 (built 2026-12-15) removed slice 20f's store deduction from the text, the code and the tests of this use case; V338 HR-4 designed 2026-12-20: the annex (compared; TC-PRL-126-xx) |
| UC-PRL-023 | Built 2026-12-19 (T-PRL-RUN RUN-1, backend and web): the return from `APROBADA`; TC-PRL-023-06..10; before RUN-1: Implemented 2026-12-15 (T-PRL P1, backend and web); first built in backend and web, slice 20d, 2026-12-11 |
| UC-PRL-024 | Implemented (backend and web, slice 20d, 2026-12-11) |
| UC-PRL-025 | Built 2026-12-19 (T-PRL-RUN RUN-1, backend and web): lots and held cases; TC-PRL-025-06..09; before RUN-1: Revised, backend built 2026-12-15 (T-PRL P3 code stage; no web to build: the restored balance is read in UC-PRL-055's tab and report); as built before it: built 2026-12-15 (T-PRL P1, backend and web); first built in backend and web, slice 20d, 2026-12-11; revised by T-PRL P4 (built 2026-12-15, backend and web): a void frees the applications the run netted; V270 slice A3 (built 2026-12-15) removed slice 20f's store deduction from the text, the code and the tests of this use case |
| UC-PRL-026 | Built 2026-12-19 (T-PRL-RUN RUN-1, backend and web): lots, NOM and PROV, the payer bar; TC-PRL-026-13..24; before RUN-1: Revised, built 2026-12-14 (backend) and 2026-12-15 (web) (T-PRL P2: the advance's payment); as built before it: Backend built 2026-12-14 (T-PRL P1: one transfer and a cheque per cheque employee, bank references, the payer bar; web built 2026-12-15); first built in backend and web, slice 20e, 2026-12-12 |
| UC-PRL-027 | Built 2026-12-19 (T-PRL-RUN RUN-1, backend and web): the lot's bank file; TC-PRL-027-03; before RUN-1: Backend implemented 2026-12-14 (T-PRL P1: the transfer employees only; web built 2026-12-15); first built in backend and web, slice 20e, 2026-12-12 |
| UC-PRL-028 | Built 2026-12-19 (T-PRL-RUN RUN-1, backend and web): payslips by lot; TC-PRL-028-05; before RUN-1: Backend implemented 2026-12-14 (T-PRL P1: the method and the cheque number; web built 2026-12-15); first built in backend and web, slice 20e, 2026-12-12 |
| UC-PRL-029 | Built 2026-12-19 (T-PRL-RUN RUN-1, backend and web): the lot's void; TC-PRL-029-06..10; before RUN-1: Revised, built 2026-12-14 (backend) and 2026-12-15 (web) (T-PRL P2: the advance's void); as built before it: Backend built 2026-12-14 (T-PRL P1: the run returns to `CERRADA`, the transfer reference is released and the cheque numbers stay claimed; web built 2026-12-15); slice 20 built the flow it replaces (backend and web, slice 20e, 2026-12-12) |
| UC-PRL-030 | Implemented (backend and web, slice 20g, 2026-12-12) |
| UC-PRL-031 | Implemented (backend and web, slice 20g, 2026-12-12) |
| UC-PRL-032 | Implemented (backend and web, slice 20g, 2026-12-12) |
| UC-PRL-033 | Built (backend and web, slice 20g, 2026-12-12); revised by T-PRL P4 (built 2026-12-15, backend and web): the yearly page per employee |
| UC-PRL-034 | Built (backend and web, slice 20g, 2026-12-12); revised by T-PRL P4 (built 2026-12-15, backend and web): the employer's IGSS number |
| UC-PRL-035 | Implemented (backend and web, slice 20g, 2026-12-12) |
| UC-PRL-041 | Revised, built 2026-12-14 (backend) and 2026-12-15 (web) (T-PRL P2: the rates leave the body); as built before it: built (backend and web, slice 20a, 2026-12-11); revised by T-PRL P4 (built 2026-12-15, backend and web): the employer's IGSS number |
| UC-PRL-042 | Implemented (backend and web, slice 20g, 2026-12-12) |
| UC-PRL-043 | Implemented 2026-12-15 (T-PRL P1, backend and web); first built in backend and web, slice 20g, 2026-12-12 |
| UC-PRL-044 | Implemented (backend and web, slice 20g, 2026-12-12) |
| UC-PRL-047 | Revised, built 2026-12-14 (backend) and 2026-12-15 (web) (T-PRL P2: `Q1` and `MES` for the new frequency); as built before it: built (backend and web, slice 20c, 2026-12-11) |
| UC-PRL-048 | Built 2026-12-19 (T-PRL-RUN RUN-1, backend and web): the makers' bar; TC-PRL-048-08; before RUN-1: Implemented 2026-12-15 (T-PRL P1, backend and web); V338 HR-4 designed 2026-12-20: the annex (compared; TC-PRL-126-xx). **T-PRL-RUN RUN-5 (designed 2026-12-20, not built):** the reviewer reads the checked report (UC-PRL-093); no change to the review itself; its cases are TC-PRL-091-14 and TC-PRL-093-08 |
| UC-PRL-049 | Retired 2026-12-19 (T-PRL-RUN RUN-1: the endpoint, `payroll.close` and the close are removed when RUN-1 is built; the id is never reused). Was: Revised, backend built 2026-12-15 (T-PRL P3 code stage; web built 2026-12-15, T-PRL P3 web stage); as built before it: Revised, built 2026-12-14 (backend) and 2026-12-15 (web) (T-PRL P2: the advance credit, the per-dimension check); as built before it: built 2026-12-15 (T-PRL P1, backend and web); revised by T-PRL P4 (built 2026-12-15, backend and web): the close nets and re-reads the applications; V270 slice A3 (built 2026-12-15) removed slice 20f's store deduction from the text, the code and the tests of this use case |
| UC-PRL-050 | Built 2026-12-19 (T-PRL-RUN RUN-1, backend and web): lots in the list; TC-PRL-050-11; before RUN-1: Revised, built 2026-12-14 (backend) and 2026-12-15 (web) (T-PRL P2: the advances in the list); as built before it: built 2026-12-15 (T-PRL P1, backend stage 2 and web stage 3) |
| UC-PRL-051 | Revised, backend built 2026-12-19 (V338 HR-3 stage B: the draft, the open change counting drafts and returned ones, `previous_amount`; web pending); as built before it: backend built 2026-12-15 (T-PRL P3 code stage; web built 2026-12-15, T-PRL P3 web stage) |
| UC-PRL-052 | Revised, backend built 2026-12-19 (V338 HR-3 stage B: the new statuses and revisions; web pending); as built before it: backend built 2026-12-15 (T-PRL P3 code stage; web built 2026-12-15, T-PRL P3 web stage) |
| UC-PRL-053 | Revised, backend built 2026-12-19 (V338 HR-3 stage B: the stale check and the approver's comment; web pending); as built before it: backend built 2026-12-15 (T-PRL P3 code stage; web built 2026-12-15, T-PRL P3 web stage) |
| UC-PRL-054 | Revised, backend built 2026-12-19 (V338 HR-3 stage B: "Cerrar sin autorizar", the note checked; web pending); as built before it: backend built 2026-12-15 (T-PRL P3 code stage; web built 2026-12-15, T-PRL P3 web stage) |
| UC-PRL-055 | Backend built 2026-12-15 (T-PRL P3 code stage; web built 2026-12-15, T-PRL P3 web stage: the file's tab; the company-wide report built 2026-12-18, V270 parity) |
| UC-PRL-056 | Backend built 2026-12-15 (T-PRL P3 code stage; web built 2026-12-15, T-PRL P3 web stage) |
| UC-PRL-057 | Revised, backend built 2026-12-19 (V338 HR-3 stage B: the returned status and the revision; web pending); as built before it: backend built 2026-12-15 (T-PRL P3 code stage; web built 2026-12-15, T-PRL P3 web stage) |
| UC-PRL-058 | Backend built 2026-12-15 (T-PRL P3 code stage; web built 2026-12-15, T-PRL P3 web stage) |
| UC-PRL-059 | Revised, backend built 2026-12-19 (V338 HR-3 stage B: "Devolver", the note checked; web pending); as built before it: backend built 2026-12-15 (T-PRL P3 code stage; web built 2026-12-15, T-PRL P3 web stage) |
| UC-PRL-060 | Built 2026-12-15 (T-PRL P4 stage 2, backend and web) |
| UC-PRL-061 | Built 2026-12-15 (T-PRL P4 stage 2, backend and web) |
| UC-PRL-062 | Built 2026-12-15 (T-PRL P4 stage 2, backend and web) |
| UC-PRL-063 | Built 2026-12-15 (T-PRL P4 stage 2, backend and web) |
| UC-PRL-064 | Built 2026-12-15 (T-PRL P4 stage 2, backend and web) |
| UC-PRL-065 | Built 2026-12-15 (T-PRL P4 stage 2, backend and web) |
| UC-PRL-066 | Built 2026-12-15 (T-PRL P4 stage 2, backend and web) |
| UC-PRL-067 | Built 2026-12-15 (T-PRL P4 stage 2, backend and web) |
| UC-PRL-068 | Built 2026-12-15 (T-PRL P4 stage 2, backend and web) |
| UC-PRL-069 | Built 2026-12-15 (T-PRL P4 stage 2, backend and web) |
| UC-PRL-070 | Built 2026-12-15 (T-PRL P4 stage 2, backend and web) |
| UC-PRL-071 | Built 2026-12-15 (T-PRL P4 stage 2, backend and web) |
| UC-PRL-072 | Built 2026-12-15 (T-PRL P4 stage 2, backend and web) |
| UC-PRL-073 | Built 2026-12-15 (T-PRL P4 stage 2, backend and web) |
| UC-PRL-074 | Built 2026-12-19 (T-PRL-RUN RUN-1, backend and web) Final pass 2026-12-22 (track `ux-final-adopt`): `payment.entryId` and `provisionEntryId` (backend and web: the entry numbers link). |
| UC-PRL-075 | Built 2026-12-19 (T-PRL-RUN RUN-1, backend and web) |
| UC-PRL-076 | Built 2026-12-19 (T-PRL-RUN RUN-1, backend and web) |
| UC-PRL-077 | Built 2026-12-19 (T-PRL-RUN RUN-1, backend and web) |
| UC-PRL-078 | Built 2026-12-19 (T-PRL-RUN RUN-1, backend and web) |
| UC-PRL-079 | Built 2026-12-19 (T-PRL-RUN RUN-1, backend and web) |
| UC-PRL-080 | Built 2026-12-19 (T-PRL-RUN RUN-1, backend and web) |
| UC-PRL-081 | Built 2026-12-19 (T-PRL-RUN RUN-2, backend and web) |
| UC-PRL-082 | Built 2026-12-19 (T-PRL-RUN RUN-2, backend and web) |
| UC-PRL-083 | Built 2026-12-19 (T-PRL-RUN RUN-2, backend and web) |
| UC-PRL-084 | Built 2026-12-19 (T-PRL-RUN RUN-2, backend and web) |
| UC-PRL-085 | Built 2026-12-19 (T-PRL-RUN RUN-2, backend and web) |
| UC-PRL-086 | Implemented (backend and web, T-PRL-RUN RUN-3, 2026-12-20) |
| UC-PRL-087 | Implemented (backend and web, T-PRL-RUN RUN-3, 2026-12-20) |
| UC-PRL-088 | Implemented (backend and web, T-PRL-RUN RUN-4, 2026-12-21) |
| UC-PRL-089 | Implemented (backend and web, T-PRL-RUN RUN-4, 2026-12-21) |
| UC-PRL-090 | Implemented (backend and web, T-PRL-RUN RUN-4, 2026-12-21) |
| UC-PRL-095 | Implemented (backend and web, T-PRL-RUN RUN-3, 2026-12-20) |
| UC-PRL-112 | Backend implemented 2026-12-19 (V338 HR-3 stage A; web pending) |
| UC-PRL-113 | Backend implemented 2026-12-19 (V338 HR-3 stage A; web pending) |
| UC-PRL-114 | Backend implemented 2026-12-19 (V338 HR-3 stage A; web pending) |
| UC-PRL-115 | Backend implemented 2026-12-19 (V338 HR-3 stage A; web pending) |
| UC-PRL-116 | Backend implemented 2026-12-19 (V338 HR-3 stage A; web pending) Revision UX-6 (people named `{ id, name }`, BR-AUD-005): the UX-6 fields built 2026-12-21; web adoption pending. Final pass 2026-12-22 (track `ux-final-adopt`): web: the proposer, the decider and the approval rounds named in the request's detail. |
| UC-PRL-117 | Backend implemented 2026-12-19 (V338 HR-3 stage A; web pending) |
| UC-PRL-118 | Backend implemented 2026-12-19 (V338 HR-3 stage A; web pending) |
| UC-PRL-119 | Backend implemented 2026-12-19 (V338 HR-3 stage A; web pending) |
| UC-PRL-120 | Backend implemented 2026-12-19 (V338 HR-3 stage B; web pending) |
| UC-PRL-121 | Backend implemented 2026-12-19 (V338 HR-3 stage B; web pending) |
| UC-PRL-122 | Backend implemented 2026-12-19 (V338 HR-3 stage B; web pending) |
| UC-PRL-123 | Backend implemented 2026-12-19 (V338 HR-3 stage B; web pending) |
| UC-PRL-036 | Implemented 2026-12-19 (V338 HR-5: backend stage 1, web stage 2, `payroll.settlements.spec.ts`) |
| UC-PRL-037 | Implemented 2026-12-19 (V338 HR-5: backend stage 1, web stage 2, `payroll.settlements.spec.ts`) |
| UC-PRL-038 | Implemented 2026-12-19 (V338 HR-5: backend stage 1, web stage 2, `payroll.settlements.spec.ts`) |
| UC-PRL-100 | Backend implemented 2026-12-19 (V338 HR-1 stage 1; authorised with the run in stage 3; web in stage 5) Final pass 2026-12-22 (track `ux-final-adopt`): `PRL_MOVEMENT_PERIOD_CLOSED` carries `params.frequency` (backend, TC-PRL-100-07; the web names the period kind from it). |
| UC-PRL-101 | Backend implemented 2026-12-19 (V338 HR-1 stage 1; its date floor and authorisation in stage 3; web in stage 5) |
| UC-PRL-104 | Backend implemented 2026-12-19 (V338 HR-1 stage 1; the authorisation with the run, stage 3; web in stage 5) |
| UC-PRL-105 | Backend implemented 2026-12-19 (V338 HR-1 stage 1; the authorisation with the run, stage 3; web in stage 5) |
| UC-PRL-106 | Backend implemented 2026-12-19 (V338 HR-1 stage 1; the authorisation with the run, stage 3; web in stage 5) |
| UC-PRL-107 | Backend implemented 2026-12-19 (V338 HR-1 stage 1; the authorisation with the run, stage 3; web in stage 5) |
| UC-PRL-102 | Backend implemented 2026-12-19 (V338 HR-1 stage 2; the authorisation with the run, stage 3; web in stage 5) |
| UC-PRL-103 | Backend implemented 2026-12-19 (V338 HR-1 stage 2; the authorisation with the run, stage 3; web in stage 5) |
| UC-PRL-108 | Backend implemented 2026-12-19 (V338 HR-1 stage 2; the authorisation with the run, stage 3; web in stage 5) |
| UC-PRL-109 | Backend implemented 2026-12-20 (V338 HR-2 stage 1; the run's use in stage 2; web in stage 3) |
| UC-PRL-110 | Backend implemented 2026-12-20 (V338 HR-2 stage 1; web in stage 3) |
| UC-PRL-111 | Backend implemented 2026-12-20 (V338 HR-2 stage 1; the gate in the run's steps in stage 2; web in stage 3) |
| UC-PRL-124 | Designed 2026-12-20 (V338 HR-4 docs) Revision UX-6 (people named `{ id, name }`, BR-AUD-005): built 2026-12-21 for the board's `proposedBy` and the file change's people only; the `review` of a pay change and of a document is not yet named (open); web adoption pending. |
| UC-PRL-125 | Designed 2026-12-20 (V338 HR-4 docs) |
| UC-PRL-126 | Designed 2026-12-20 (V338 HR-4 docs) |
| UC-PRL-127 | Implemented (backend and web, T-PRL-RUN RUN-4, 2026-12-21) |
| UC-PRL-091 | Not built (designed 2026-12-20, T-PRL-RUN RUN-5) |
| UC-PRL-092 | Not built (designed 2026-12-20, T-PRL-RUN RUN-5) |
| UC-PRL-093 | Not built (designed 2026-12-20, T-PRL-RUN RUN-5) |
| UC-PRL-094 | Not built (designed 2026-12-20, T-PRL-RUN RUN-5) |
