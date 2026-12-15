# T-PRL use-case lists (draft for approval, 2026-12-14)

T-PRL (`track/payroll-v270`) brings V270's payroll (`nomina-gt`, V270 L33548-35165; `PayrollGT` L33567) into our built payroll (slices 20a-20h).

> **Note (2026-12-14, after approval):** the V270 registration migration `V20261214000000__reg_v270_codes` (merged in 5ec0bd38; ADR-0017 amendments 19-22) widened every shared closed list this list's lines say a slice restates: the approval subjects, `system_account_role_ck`, `journal_entry_document_ck` and `bank_reference_document_kind_ck`. Those lines are superseded: no slice restates those objects, except T-PRL's P1, which restates `approval_round_step_count_ck` and `approval_subject_steps()` to take `PAYROLL` to two steps (amendment 22).

**What each slice delivers:**
- **P1:** the run's five-step flow (R-39, R-48); cheques per employee (R-40); "Lotes de nómina" (N-42).
- **P2:** the fortnight advance for `SALARIO_FIJO` (R-44, N-36); provisions at exact fractions (R-45); new account roles (R-46); PL entries balanced per business line × cost centre (N-45).
- **P3:** pay changes approved by another person (N-37); pay concepts (N-38); loans and association fees (R-43, N-39); the IGSS opt-in (R-38); staff documents (N-40, R-37).
- **P4:** benefit accounts with openings, accruals and applications (N-41); vacation days usable as accrued (R-47); reports (N-43); extra file fields and the yearly salary-book page (N-44).

**Driving answers:** the register "V270" rows R-37..R-48 and N-36..N-45, which make round 4 (review §4b row 4).

**Provisional points:**
- R-38: conflict #39; BR-PRL-002 untouched.
- R-47: conflict #40; BR-PRL-011 untouched.
- R-43: labour.
- R-45 and R-46: the accountant's a-71.
- R-42 and the concepts' ISR: a-72.
- All are tracked in `docs/decisions/pending.md` ("V270 round 4", a-71, a-72).

20f's store-credit lines are not edited here (T-AR A3 removes them).

**The prompt and the register differ on approvals.** The prompt's P3 says "file changes approval"; register N-37 says **"pay changes only"**. This list follows the register (P3 parity notes).

---

## P1: The run's flow, cheques, Lotes de nómina

### Entities
Owner `payroll`, migration `prl_run_flow_v270`.

**`payroll_run`:**
- **Status:** `BORRADOR → EN_REVISION → VALIDADA → APROBADA → CERRADA → PAGADA` (plus `ANULADA` and `DESCARTADA`). `EN_APROBACION` is dropped.
- **New columns:** `reviewed_by/at`, `closed_by/at`.
- **Checks restated for the new statuses:** `payroll_run_round_ck`, `payroll_run_approved_ck`, `payroll_run_entry_ck` and `payroll_run_live_uq`. The entry exists from `CERRADA` on; an `ANULADA` run has one only if it was closed. P2 refines the entry check by kind.
- **Restated whole:** `payroll_run_guard` (live text `V20261212076000`) and `payroll_run_entry_agrees` (`V20261212040000` L396; T-AR A3 restates it after this). The guard checks:
  - `EN_REVISION`: an `OPEN` round of the run;
  - `VALIDADA`: that round holds its `VALIDATE` step;
  - `APROBADA`: the round is `APPROVED`;
  - `CERRADA`: `closed_by` is neither the preparer nor the approver (R-48), checked on the transition.
- **Migrating existing rows:**
  - `APROBADA` runs, which already hold their entry, become `CERRADA` with `closed_by/at` = `approved_by/at`;
  - the migration refuses to run while any run is `EN_APROBACION` (the demo has none; production is not live).

**The payment:**
- `payroll_employee.payment_method`: `TRANSFERENCIA` (default) or `CHEQUE` (V270 L33575).
- `payroll_payment` gains `transfer_amount` and `transfer_reference` (3-40 characters; null when nobody is paid by transfer). It is checked by `amount = transfer_amount + Σ cheques`. Its guard adds the payer bar: `created_by` is none of the run's preparer, reviewer, approver and closer.
- New `payroll_payment_cheque`: `payment_id`, `payroll_employee_id`, `cheque_number` (1-20 digits), `amount > 0`. Unique per payment and employee.

**Lock orders:**
- Close: the period `FOR NO KEY UPDATE`; the run; 20f's sales and deductions (their block moves unchanged from the approval); the PL entry.
- Pay: the period; the run; `Employees.lockAll`; the bank account (`markUsed`); `BankReferences.claim` (the transfer, then the cheques by employee id); the posting; the payment.

**Audit:** `payroll_run.review`, `.close`, `.return` (replaces `.reject`). `payroll_payment.create` carries the method split.

### Use cases
| UC | Title | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-PRL-048 (new) | Review a run (the accountant's validation step) | `POST /api/v1/payroll/runs/{id}/review` (`If-Match`) | `payroll.review` | BR-PRL-030, BR-APR-001, BR-APR-002 |
| UC-PRL-049 (new) | Close an approved run, posting its PL | `POST /api/v1/payroll/runs/{id}/close` (`If-Match`, `Idempotency-Key`) | `payroll.close` | BR-PRL-030, BR-PRL-031, BR-PRL-040, BR-PRL-034, BR-JRN-016, BR-NUM-001 |
| UC-PRL-050 (new) | Lotes de nómina: runs waiting for payment (`CERRADA`, P2's `APROBADA` advances) and paid ones, with the total, method split, bank, reference and entry | `GET /api/v1/payroll/batches` | `payroll.pay` or `payroll.read` | BR-PRL-033 |
| UC-PRL-021, 022 (rev.) | Submit opens a two-step round; approve acts on `VALIDADA` and **no longer posts** | existing | existing | BR-PRL-030 |
| UC-PRL-023 (rev.) | Return with a reason to `BORRADOR`: the reviewer from `EN_REVISION`, the approver from `VALIDADA` | existing | `payroll.review` or `payroll.approve`, by status | BR-PRL-030 |
| UC-PRL-025 (rev.) | Void an `APROBADA` or `CERRADA` unpaid run; PL reversed if posted | existing | existing | BR-PRL-032 |
| UC-PRL-026 (rev.) | Pay a `CERRADA` run: `{bankAccountId, date, transferReference, cheques:[{employeeId, number}]}`; verified bank details only for transfer employees; payer bar | existing | existing | BR-PRL-033, BR-PRL-040 |
| UC-PRL-027, 028 (rev.) | Bank file: transfer employees only. Payslip: the method and cheque number | existing | existing | BR-PRL-033 |
| UC-PRL-003, 006, 018, 019 (rev.) | `paymentMethod`; the new statuses, the four people, the return reason | existing | existing | BR-PRL-019, BR-PRL-030 |
| UC-PRL-043 (rev.) | A month owes for **closed** runs | existing | existing | BR-PRL-035 |
| UC-REP-004, UC-PER-003, 006 (rev.) | "Por atender": runs to review, approve, close and pay. Close check reads `CERRADA` | existing | existing | BR-REP-009, BR-PRL-037 |

### Rules
- **BR-PRL-030 (rev., R-39).** RRHH submits. Another holder of `payroll.review` validates, a third holding `payroll.approve` approves, and a holder of `payroll.close` closes. A return carries a reason and goes to `BORRADOR`. The period's validator stays barred from both steps (c-123 a's novedades validation stays for guards). Source V270 L33729.
- **BR-PRL-040 (new, R-48).** The closer is neither the preparer nor the approver. The payer is none of the preparer, reviewer, approver and closer. These are payroll's own checks, not engine steps.
- **BR-PRL-031 (rev.).** The close posts the PL.
- **BR-PRL-032 (rev.).** A void applies to `APROBADA` or `CERRADA` unpaid runs. The voider is neither the closer (the entry's recorder, BR-APR-007) nor the preparer.
- **BR-PRL-033 (rev., R-40; c-124 b reversed in part).** The transfer total plus one cheque per `CHEQUE` employee, each claiming its bank reference.
- **BR-PRL-035 (rev.).** "approved" reads "closed".
- **BR-PRL-037 (rev.).** "approved" reads "closed"; a closed unpaid run is the WARNING.
- **BR-APR-001 (rev.).** `PAYROLL` has 2 steps.
- **BR-PRL-034 not revised.** Its deduction is now applied at the close; A3 removes it.

### Design
**ADR-0017 amendment (number at merge): `PAYROLL` {1} → {2}.**
- **Steps:** `SUBMIT` (preparer), `VALIDATE` (`payroll.review`), `APPROVE` (`payroll.approve`), shaped like `SUPPLIER`.
- **Step count:** a round keeps the count it opened with (`V20261123120000__apr_round_step_count.sql` L6). So `approval_subject_steps('PAYROLL')` returns 2, `approval_round_step_count_ck` allows `PAYROLL IN (1, 2)` for the closed one-step rounds, and `SubjectType.PAYROLL(setOf(1, 2))`. Live text: `V20261212000000__reg_v231_codes.sql` L194-229.
- **The validator:** amendment 12's note of the period's validator as an editor stays, so the engine bars him from both steps.
- **Close and pay:** payroll's own checks (BR-PRL-040).
- **Which runs:** every kind takes the flow (`ORDINARIA`, `COMPLEMENTARIA`, `AGUINALDO`, `BONO14`); P2's `ANTICIPO` is paid from `APROBADA`.

**The payment's EG:**
- Debit `SALARIES_PAYABLE` per branch × cost centre × business line, as built.
- Credit the bank with one line for the transfer total and one per cheque, so each bank movement is one book item (BR-TRE-011).
- `payroll_payment_agrees` is restated.

**Lotes de nómina is a `payroll` read.** `treasury` sits below `payroll` and needs nothing of it, so UC-TRE-045..049 stay unused.

**Screens:**
- The run page gets Revisar, Devolver, Autorizar, Cerrar y contabilizar and Pagar, shown by status and permission.
- New menu entries `payroll-approvals` and `payroll-batches` (see "Menu entries").

**New permissions:** `payroll.review` and `payroll.close`, both to `CONTADOR` and `ADMIN`.

**New errors:**
- `PRL_CLOSER_NOT_INDEPENDENT` (422)
- `PRL_PAYER_NOT_INDEPENDENT` (422)
- `PRL_CHEQUES_MISMATCH` (422, `params.employees`)

A reference in use answers treasury's own code.

### Stages
1. Migration (db-reviewer) and UC-PRL-021..028, 048, 049. Tests: TC-PRL-048-*, TC-PRL-049-*, and TC-PRL-026-04..06 (cheque, both bars).
2. UC-PRL-050, "Por atender", the close check.
3. Web.

**Specs:**
- `web/e2e/payroll.runs.spec.ts`
- `payroll.contributions.spec.ts`
- `sales.payroll-instalments.spec.ts` (the deduction now lands at the close)
- `apr.plans.spec.ts`
- `periods.spec.ts`
- `menu.rail.spec.ts`
- new `payroll.batches.spec.ts`

**Seeds and demo:**
- `db/seeds/020_demo_profiles.sql`
- `170_demo_payroll.sql`: one `CHEQUE` employee.
- `scripts/demo-data.py` §9a (L846-858): `contador` reviews and closes, `finanzas` approves, and the payment is left for `tesoreria`.

### Touches the serial core and other tracks
- **Approval engine:** `PAYROLL`'s count, in the orchestrator's registration migration.
- **Posting:** the PL moves from approve to close (same `Postings.post`, document and type; `journal_entry_document_ck` untouched). The EG splits its bank credit. Advisor before the merge.
- **`bank_reference_document_kind_ck`** (`treasury`; live text `V20261211200100`): gains `PAYROLL_PAYMENT` with `TRANSFERENCIA` and `CHEQUE`. T-AR A2 restates it too and regenerates at rebase.
- **T-AR:** A3 waits for P1. The 20f block moves to the close with its lines untouched.
- **`reporting`** (T-BUD and T-FIN own it): `Pending.kt` gains `PAYROLL_RUN_REVIEW` and `PAYROLL_RUN_TO_CLOSE`. Coordinate the change.

### Conflicts
None with a Confirmed rule. BR-PRL-030, BR-PRL-033 and BR-PRL-037 are Draft. The register reverses c-123 a and c-124 b in part.

### Taken provisionally
- The reviewer may close (V270: CONTADOR closes).
- The payer is not the closer either.
- Every run kind takes the flow.
- The payment method is read at payment.
- Cheque numbers are typed; there is no cheque book or printing.
- The migration refuses `EN_APROBACION` runs.

### What the user decides
None.

### V270 parity notes
- **Left out:**
  - the bank chosen at preparation (V270 L33754);
  - the "visto" on the review (L33725; ours uses `If-Match` on the reviewed version);
  - separate NOM, PROV and PAGO entry types (ours has one PL with the provisions, and EG for payments).
- **Kept from ours:** the void (UC-PRL-025, UC-PRL-029), which V270 does not have.

---

## P2: The fortnight advance, provisions, new accounts, per-dimension balance

### Entities
Owner `payroll`, migration `prl_advance_mode`, applied after P1's.
- **`payroll_employee.frequency`:** gains `MENSUAL_ANTICIPO`, allowed only with `SALARIO_FIJO`. Guards stay as built (R-44).
- **`payroll_run`:**
  - `kind` gains `ANTICIPO`; `frequency` gains `MENSUAL_ANTICIPO`.
  - The guard's `MES`↔`MENSUAL` tie is restated: an `ANTICIPO` sits on `Q1`; a `MENSUAL_ANTICIPO` settlement (`ORDINARIA`) sits on `MES`.
  - `payroll_run_live_uq` covers `ORDINARIA` and `ANTICIPO`.
  - `payroll_run_entry_ck` is restated by kind: an `ANTICIPO` never holds a run entry, because its EG is its payment's.
  - The payment guard accepts a `CERRADA` run, or an `APROBADA` one of kind `ANTICIPO`.
  - An `ANTICIPO` needs no `VALIDADO` period, since it reads no novelty.
- **`payroll_run_line.concept`:**
  - gains `ANTICIPO` (an earning of the advance run);
  - gains `ANTICIPO_APLICADO` (a positive **deduction** of the settlement, inside `deductions`), so `payroll_run_net_agrees_ck` (net = gross − deductions) holds and gross, the IGSS and ISR bases and the salary book are untouched;
  - `payroll_run_line_sign_ck` (only `AUSENCIA` is negative) is unchanged;
  - P3 restates the concept check after this.
- **`payroll_settings`:** the four `*_bp` rates are no longer read and leave the screen. They are dropped when a-71 is answered.
- **Lock orders:**
  - a settlement: the period, then the month's `ANTICIPO` `FOR SHARE`;
  - an advance's payment void: P1's order, then the settlement `FOR SHARE`.

### Use cases
| UC | Title | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-PRL-017 (rev.) | Prepare the `ANTICIPO` (`Q1`) and the settlement (`MES`); provisions at fractions; the per-dimension check | existing | existing | BR-PRL-021, BR-PRL-003, BR-PRL-026, BR-PRL-029, BR-PRL-041, BR-TAX-022 |
| UC-PRL-049 (P1) | The settlement's PL credits the advance role with what was netted | P1 | P1 | BR-PRL-031, BR-PRL-041 |
| UC-PRL-026, 029, 050 (rev.) | Pay an `APROBADA` `ANTICIPO` (EG: debit the advance role, credit the bank); the batches list and "to pay" include it; its void is refused while a live settlement nets it | existing | existing | BR-PRL-021, BR-PRL-033 |
| UC-PRL-003, 006, 047, 001, 041, 019 (rev.) | The frequency and its `Q1`/`MES` periods; the rates leave the settings; the preview by line × centre | existing | existing | BR-PRL-019, BR-PRL-021, BR-PRL-029, BR-PRL-041 |

### Rules
- **BR-PRL-021 (rev., R-44):**
  - A `MENSUAL_ANTICIPO` file is advanced ⌊salary in force on the 15th ÷ 2⌋ in `Q1`, with no deduction, bonus or provision.
  - `MES` settles the whole month, less the advance paid.
  - The settlement waits until the month's advance is `PAGADA`. A month with no live advance settles whole.
- **BR-PRL-003 (rev.):** for `MENSUAL_ANTICIPO` the bonus is paid whole at the settlement, as BR-TAX-022 says (review §3B).
- **BR-PRL-026 (rev.):**
  - Net = gross − deductions; the deductions include the advance netted.
  - A **negative net is refused**, naming the employees.
  - The store-deduction cut stays as built (20f).
- **BR-PRL-029 (rev., R-45, provisional on a-71):** provisions per employee, rounded half up to the cent.
  - Aguinaldo and Bono 14: ordinary ÷ 12.
  - Vacation: wage ÷ 24.
  - Severance: wage ÷ 12 + ordinary ÷ 72.
  - Ordinary = `SALARIO` + `AUSENCIA` + `RELEVO_ORDINARIO` + `VACACION`, plus P3's `COMISION` and `BONO_EXTRA`.
  - Wage = ordinary + `HORAS_EXTRA` + `HORAS_DOBLES`.
- **BR-PRL-031 (rev., R-46):**
  - The PL credits the advance role.
  - From P3 it also debits `PAYROLL_COMMISSIONS` and credits `EMPLOYEE_LOANS` and `ASSOCIATION_FEES_PAYABLE`.
  - IRTRA stays on 211020112 and INTECAP with the employer IGSS (BR-TAX-019 intact).
- **BR-PRL-041 (new, N-45):**
  - A PL entry nets to 0 for each business line × cost centre.
  - A file missing either dimension refuses the run.
  - This is payroll's check, made before `Postings.post`. BR-JRN-001 is unchanged.
- **BR-PRL-037 (rev.):**
  - For `MENSUAL_ANTICIPO`, the month's settlement must be `CERRADA` (BLOCKING), and an unpaid approved advance is a WARNING.
  - A `Q1` period with no `QUINCENAL` file active is exempt from the validation check.
- **BR-COA-007 (rev.):** the new roles.

### Design
- **The advance:**
  - One `ANTICIPO` line per file active on the 15th.
  - It follows P1's flow without `CERRADA`.
  - Its EG (document `PAYROLL_PAYMENT`) debits the advance role per line × centre and credits the bank in one line. The payment's entry check is restated for that role.
- **The settlement:**
  - `ANTICIPO_APLICADO` is the advance actually paid.
  - IGSS, ISR (BR-PRL-028: the month's closing run) and provisions are computed on the whole month.
- **Dates and the N-45 check:**
  - N-45 applies to the PL only; P1's EG keeps one bank line per movement.
  - The PL is dated at the period's end, not on V270's fixed 30th (L33583).
- **New errors:**
  - `PRL_ADVANCE_UNPAID` (409)
  - `PRL_ADVANCE_SETTLED` (409)
  - `PRL_NET_NEGATIVE` (422, `params.employees`)
  - `PRL_EMPLOYEE_DIMENSION_MISSING` (422)
- **Money and posting:** advisor before the merge.

### Stages
1. Migration (db-reviewer) and the computation. Tests `TC-PRL-017-*`: the advance, the settlement, a negative net, and V270's Q5,000 fractions (416.67 / 416.67 / 486.11 / 208.33).
2. Roles and the advance's payment and void.
3. Web.

**Specs:**
- `payroll.runs.spec.ts`
- `payroll.rules.spec.ts` (the rates leave)
- `payroll.files.spec.ts`
- `coa.chart.spec.ts` (the role count, L34)

**Seeds:**
- `db/seeds/070_demo_system_accounts.sql`
- `170_demo_payroll.sql` (one `MENSUAL_ANTICIPO` file)
- `scripts/demo-data.py` unchanged.

### Touches the serial core and other tracks
- **`system_account_role_ck`** (live text `V20261212035000__coa_customer_side_roles.sql`) gains the new roles, in the registration migration or restated at rebase.
- **Posting:** new PL and EG lines. `journal_entry_document_ck` is untouched.
- **Advisor** before the merge.

### Conflicts
None. BR-PRL-003 and BR-TAX-022 are two Draft rules (review §3B), settled for the new frequency only.

### Taken provisionally
- The advance is ⌊salary ÷ 2⌋; a file hired after the 15th gets none.
- A month with no live advance settles whole.
- The `*_bp` columns stay in the table, unread.
- One PL holds V270's NOM and PROV.
- The `Q1` exemption from the validation check.

### What the user decides
- **D-1: the payroll advance's account** (posting).
  - **The problem:** R-46 names 112040105. But `ADVANCES` (supplier, import and employee advances) already holds it (seed 070 L156), and `system_account_account_key` allows one role per account.
  - **Options:**
    - (a) the advance posts to `ADVANCES`, and three roles are new;
    - (b) a new role `PAYROLL_ADVANCES` on a new provisional account 112040113, "Anticipos de nómina (provisional)", under 1120401 (V41 ends at 112040110; seeds use 111 and 112).
  - **Recommendation: (b)**, so payroll's advances stay apart from those BR-PAY-045 applies.
  - The other three accounts are unclaimed in seed 070: 612010102 `PAYROLL_COMMISSIONS`, 112040101 `EMPLOYEE_LOANS`, 211020301 `ASSOCIATION_FEES_PAYABLE`.

### V270 parity notes
- **Left out:** the per-person closing (`individualClosing`, L33757).
- **Ours instead:**
  - V270's fixed rates (L33570) are dated `legal_parameter` rows in ours.
  - V270 counts the Q250 bonus in ISR (L33598). We keep R-42: the rule stands.

---

## P3: Pay changes, concepts, loans and fees, the IGSS opt-in, staff documents

### Entities
Owner `payroll`, migration `prl_pay_changes`.

**`payroll_pay_change`** (new):
- **Columns:**
  - `payroll_employee_id`;
  - `kind`: `SUELDO`, `COMISION`, `BONO_EXTRA`, `INCENTIVO_PRODUCTIVIDAD`, `COTIZACION_INCENTIVO`, `PRESTAMO` or `CUOTA_ASOCIACION`;
  - `amount`: monthly, or the loan's instalment;
  - `principal`: loans only;
  - `opt_in`;
  - `effective_from`: the 1st or the 16th, enforced by a check;
  - `support`: 3 to 160 characters;
  - `agreement` and `indicator`: required for productivity;
  - `status`: `PENDIENTE`, `APROBADO` or `RECHAZADO`;
  - `round_id`, `proposed_by`, `resolved_by/at`, `reject_reason`.
- **Uniqueness:** at most one `PENDIENTE` change per employee (V270 L33672).
- **Guard:** `PENDIENTE` needs an `OPEN` `PAYROLL_CHANGE` round; `APROBADO` needs that round `APPROVED`.

**`payroll_pay_concept`** (new, append-only like `payroll_salary`):
- **Columns:** `payroll_employee_id`, `kind`, `valid_from`, `amount`, `change_id`.
- **Written** only by an approved change. An amount of 0 ends the concept.

**`payroll_loan`** (new):
- **Columns:**
  - `payroll_employee_id`, `principal`, `instalment`;
  - `balance`: lowered by a close, restored by a void;
  - `authorisation`, `change_id`;
  - `status`: `ACTIVO` or `SALDADO`.
- **Check:** ⌈principal ÷ 24⌉ ≤ instalment ≤ ⌈principal ÷ 5⌉ (BR-PRL-014; V270 L33683).

**`payroll_salary`:** written only by an approved `SUELDO` change. Opening a file (UC-PRL-003) still sets the first salary.

**`payroll_staff_document`** (new):
- **Columns:**
  - `kind`: `CONTRATO`, `PERMISO_CON_GOCE`, `AUSENCIA_SIN_GOCE` or `SUSPENSION`;
  - `date_from`, `date_to`;
  - `days`: in thousandths;
  - `reference`;
  - `status`: `PENDIENTE`, `APROBADO` or `RECHAZADO`;
  - `recorded_by` and `resolved_by`, with the check that they differ.

**`payroll_run_line.concept`** gains `COMISION`, `BONO_EXTRA`, `INCENTIVO_PRODUCTIVIDAD`, `PRESTAMO_ABONO` and `CUOTA_ASOCIACION`. The concept check is restated after P2's.

**Lock orders:**
- Approving a change: the change, its round, the file, then the insert.
- Closing a run: the employees' loans in id order, after the run.

**Audit:** `payroll_pay_change.*`, `payroll_staff_document.*`, `payroll_loan.update`.

### Use cases
| UC | Title | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-PRL-051 (new) | Propose a pay change | `POST /api/v1/payroll/employees/{id}/pay-changes` (`Idempotency-Key`) | `payroll.employee` | BR-PRL-042, BR-PRL-020, BR-PRL-043, BR-PRL-046 |
| UC-PRL-052 (new) | List pay changes | `GET /api/v1/payroll/pay-changes` | `payroll.read` | BR-PRL-042 |
| UC-PRL-053 (new) | Approve a pay change (a salary is typed back) | `POST /api/v1/payroll/pay-changes/{id}/approve` (`If-Match`) | `payroll_change.approve` | BR-PRL-042, BR-APR-002 |
| UC-PRL-054 (new) | Reject a pay change with a reason | `POST /api/v1/payroll/pay-changes/{id}/reject` (`If-Match`) | `payroll_change.approve` | BR-PRL-042 |
| UC-PRL-055 (new) | Loans and their deductions (N-43's loan report) | `GET /api/v1/payroll/loans` | `payroll.read` | BR-PRL-046 |
| UC-PRL-056 (new) | Record a staff document | `POST /api/v1/payroll/employees/{id}/staff-documents` | `payroll.employee` | BR-PRL-047, BR-PRL-005 |
| UC-PRL-057 (new) | List staff documents | `GET /api/v1/payroll/staff-documents` | `payroll.read` | BR-PRL-047 |
| UC-PRL-058 (new) | Approve a staff document | `POST /api/v1/payroll/staff-documents/{id}/approve` (`If-Match`) | `payroll_change.approve` | BR-PRL-047 |
| UC-PRL-059 (new) | Reject a staff document with a reason | `POST /api/v1/payroll/staff-documents/{id}/reject` (`If-Match`) | `payroll_change.approve` | BR-PRL-047 |
| UC-PRL-007 (**retired**) | Replaced by UC-PRL-051 (`SUELDO`); its endpoint is removed and its id is never reused | — | — | BR-PRL-020 |
| UC-PRL-017, 021, 005 (rev.) | The run reads concepts, deductions, the opt-in base and the documents' days; a submission is refused while a change or document effective in the period is pending; the file shows them | existing | existing | BR-PRL-042..047, BR-PRL-002, BR-PRL-005 |

### Rules
- **BR-PRL-042 (new, N-37).** A pay change covers a salary or a concept.
  - A holder of `payroll.employee` proposes it; another holder of `payroll_change.approve` approves it. Approving a salary requires typing it back.
  - It takes effect on the 1st or the 16th of a month whose runs of the file's frequency are all still in `BORRADOR`; otherwise from the next month.
  - Only one change may be pending per employee. Until it is approved, the previous value is paid.
- **BR-PRL-043 (new, N-38).** Commission, the extra salary bonus and the productivity incentive are monthly amounts, in force from their date.
  - Each is paid whole in the run that closes the month.
  - A productivity incentive needs a written agreement and an indicator.
  - Accounts: commission to `PAYROLL_COMMISSIONS`; the extra bonus and the productivity incentive to `PAYROLL_INCENTIVE_BONUS` (V270 L33636).
- **BR-PRL-044 (new, R-38; labour review pending).** Commissions and the extra bonus are always in the IGSS, IRTRA and INTECAP base. See Conflicts.
- **BR-PRL-045 (new, R-38, provisional, conflict #39).** A per-employee opt-in adds the incentive bonus and the productivity incentive to that base. It is off by default.
  - BR-PRL-002's text is unchanged.
  - BR-PRL-027 only gains Related links.
- **BR-PRL-046 (new, R-43, provisional; labour).** On a written authorisation, two deductions are made in the month's closing run: a loan's instalment, capped at its balance, and an association fee. A negative net refuses the run (BR-PRL-026).
- **BR-PRL-047 (new, N-40, R-37).** A staff document is approved by another person.
  - The run adds the days inside the period of an approved `AUSENCIA_SIN_GOCE` or `SUSPENSION` to the `AUSENCIA_DIAS` novelty when it computes. The novelty row is never written.
  - Those days are valued at salary ÷ 30 × days (**BR-PRL-005 stands**).
  - `CONTRATO` and `PERMISO_CON_GOCE` are records only.
  - No document is approved for a `VALIDADO` period.
- **BR-PRL-026 (rev.).** The loan and the fee join the deductions.
- **BR-PRL-020 (rev.).** A salary row is written by its approved change.
- **BR-PRL-028 (rev., provisional on a-72).** The concepts' ISR, as under "Taken provisionally".

### Design
**ADR-0017 amendment (number at merge): `PAYROLL_CHANGE` {1}**
- Steps: `SUBMIT`, then `APPROVE` or `REJECT` by another holder of `payroll_change.approve`.
- A change cannot be withdrawn.
- Plan: `PayrollChangeApprovalPlans`.
- "Por atender" gains `PAYROLL_CHANGE_APPROVAL`.
- The registration migration adds the subject to the three checks.

**Staff documents use payroll's own check:** the database requires the recorder to differ from the resolver; there is no round. The period's validator sees their days again (BR-PRL-023).

**The run reads:**
- the concepts in force at the period's end;
- for an effective date of the 16th in a monthly file, half a month each side on the ÷ 30 basis;
- `ACTIVO` loans and `APROBADO` documents.

A void restores the loans' balances.

**Screens:** the file page gets the tabs "Cambios de pago", "Préstamos" and "Documentos", and `payroll-approvals` lists the pending changes and documents.

**Permission (new):** `payroll_change.approve`, granted to `FIN_GER` and `ADMIN`.

**Errors (new):**
- `PRL_CHANGE_PENDING` (409)
- `PRL_CHANGE_STATUS_INVALID` (409)
- `PRL_CHANGE_DATE_INVALID` (422)
- `PRL_CHANGE_CONFIRMATION_MISMATCH` (422)
- `PRL_DOCUMENT_STATUS_INVALID` (409)
- `PRL_CHANGES_PENDING` (409, `params.employees`)
- `PRL_LOAN_INSTALMENT_INVALID` (422)

The advisor reviews this slice before the merge.

### Stages
1. Migration (db-reviewer) and UC-PRL-051..054 with the subject.
2. The computation and UC-PRL-055.
3. UC-PRL-056..059.
4. Web.

**Specs:**
- `payroll.files.spec.ts`: a salary is now set through a change;
- `payroll.runs.spec.ts`: a pending change refuses the submission;
- `apr.plans.spec.ts`.

**Seeds:**
- `020_demo_profiles.sql`;
- `170_demo_payroll.sql`: salaries stay direct inserts.

**Demo:** `scripts/demo-data.py`, optionally one pending commission for `finanzas`.

### Touches the serial core and other tracks
- **Approval engine:** a new subject, in the registration migration.
- **Posting:** new PL lines.
- **Advisor:** reviews before the merge.

### Conflicts
- **#39 (BR-PRL-002, Confirmed).** Already open. BR-PRL-045 cites it and is built provisional.
- **New: BR-PRL-044 widens BR-PRL-002's enumerated IGSS base** with commissions and the extra bonus.
  - The user decided it (register R-38), and it is pending item (2) of "V270 round 4".
  - Recommendation: record it in conflict #39's row of `backend/rules/README.md` (same rule, same reviewer). BR-PRL-002's text stays.

### Taken provisionally
- Concepts recur monthly; an amount of 0 ends them.
- Concepts and deductions are paid in the month's closing run.
- An effective date of the 16th splits the month into halves.
- A loan's instalment lies between ÷ 24 and ÷ 5 of the principal.
- A loan's disbursement is outside payroll: an employee payment or a manual entry on `EMPLOYEE_LOANS`, so payroll keeps the balance only.
- ISR (a-72): commission and the extra bonus are taxable; the productivity incentive is outside, like the bonus.
- Staff documents use payroll's own check.
- V270's overtime hours as a pay change (L33677) stay novedades (UC-PRL-014).

### What the user decides
None.

### V270 parity notes
These are left out:
- Approving file assignments (`proposeAssignment`, L34491; `approveAssignment`, L34521). Register N-37 limits approval to pay changes.
- The typed salary cut of a staff document (R-37).
- The sample's floor of Q4,500 (L33681). BR-PRL-017's minimum wage applies instead.

---

## P4: Benefit accounts, applications, vacation accrual, reports, file fields, salary book

### Entities
Owner: `payroll`; migration `prl_benefit_accounts`.

**`payroll_benefit_opening`:**
- Columns: `payroll_employee_id`; `benefit` (`AGUINALDO`, `BONO14`, `VACACION`, `INDEMNIZACION`); `cycle_start`; `amount` (≥ 0); `days` (vacation only); `reference`; `status` (`PENDIENTE`, `APROBADO`, `RECHAZADO`); `recorded_by`; `resolved_by`.
- Checks: the resolver is not the recorder; one live opening per employee, benefit and cycle.

**`payroll_benefit_application`** (V270 L33840-33893):
- Columns: `payroll_employee_id`; `benefit` (`AGUINALDO`, `BONO14`, `INDEMNIZACION`); `cycle_start`; `amount` (> 0); `date`; `reference`; `status` (`PENDIENTE`, `AUTORIZADA`, `PAGADA`, `RECHAZADA`, `ANULADA`); `proposed_by`; `approved_by`; `paid_by`; `bank_account_id`; `payment_reference`; `entry_id`.
- Checks:
  - the approver is not the proposer;
  - the payer is neither of them (as V270 L33873);
  - the voider is not the payer.

**The account is a read, with no movement table.** Balance:
- the approved openings;
- **plus** the employee's `PROVISION_*` lines in `CERRADA` and `PAGADA` runs;
- **minus** 20h's `AGUINALDO_PAGO` and `BONO14_PAGO`, the `VACACION` lines (cents and days), and `PAGADA` applications;
- voided runs and applications left out.

**`payroll_employee`** (N-44) gains `address`, `phone`, `department`, `section`, `licence_number`, `birth_date`, `gender` and `nationality`, read with `payroll.read`. `partners`' `employee` is untouched.

**`payroll_settings.employer_igss_number`** is new.

**Lock orders:**
- Paying an application: the application, the bank account, the reference, the posting.
- A 20h run: its employees' `PAGADA` applications `FOR SHARE`.

**Audit:** `payroll_benefit_opening.*` and `payroll_benefit_application.*`.

### Use cases
| UC | Title | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-PRL-060 (new) | An employee's benefit account by benefit and cycle, at a date | `GET /api/v1/payroll/employees/{id}/benefits?date=` | `payroll.read` | BR-PRL-048, BR-PRL-049 |
| UC-PRL-061 (new) | Record an opening balance | `POST /api/v1/payroll/employees/{id}/benefit-openings` | `payroll.employee` | BR-PRL-048 |
| UC-PRL-062 (new) | Approve an opening | `POST /api/v1/payroll/benefit-openings/{id}/approve` (`If-Match`) | `payroll_change.approve` | BR-PRL-048 |
| UC-PRL-063 (new) | Reject an opening with a reason | `POST /api/v1/payroll/benefit-openings/{id}/reject` (`If-Match`) | `payroll_change.approve` | BR-PRL-048 |
| UC-PRL-067 (new) | Request a cash application against the cycle's balance | `POST /api/v1/payroll/employees/{id}/benefit-applications` | `payroll.employee` | BR-PRL-050 |
| UC-PRL-068 (new) | List applications (Treasury's queue: `AUTORIZADA`) | `GET /api/v1/payroll/benefit-applications` | `payroll.read` or `payroll.pay` | BR-PRL-050 |
| UC-PRL-069 (new) | Approve an application (balance checked again) | `POST /api/v1/payroll/benefit-applications/{id}/approve` (`If-Match`) | `payroll_change.approve` | BR-PRL-050 |
| UC-PRL-070 (new) | Reject an application with a reason | `POST /api/v1/payroll/benefit-applications/{id}/reject` (`If-Match`) | `payroll_change.approve` | BR-PRL-050 |
| UC-PRL-071 (new) | Pay an application from a bank account, posting EG | `POST /api/v1/payroll/benefit-applications/{id}/payment` (`Idempotency-Key`) | `payroll.pay` | BR-PRL-050, BR-TRE-008 |
| UC-PRL-072 (new) | Void a paid application | `POST /api/v1/payroll/benefit-applications/{id}/void` | `payroll.void` | BR-PRL-050, BR-APR-007, BR-TRE-013 |
| UC-PRL-064 (new) | Provisions report: a month's four provisions per employee and dimension | `GET /api/v1/payroll/reports/provisions` | `payroll.read` | BR-PRL-029 |
| UC-PRL-065 (new) | Every employee's benefit balances at a date | `GET /api/v1/payroll/reports/benefits` | `payroll.read` | BR-PRL-048 |
| UC-PRL-066 (new) | Payroll's event log (its audit events) | `GET /api/v1/payroll/reports/events` | `payroll.read` | BR-PRL-015 |
| UC-PRL-033 (rev.) | The salary book's yearly page per employee (Acuerdo 124-2019; V270 L34748-34840) | existing | existing | BR-PRL-015 |
| UC-PRL-017, 014, 005, 003, 006, 041 (rev.) | 20h nets the cycle's paid applications, and its shortfall counts the opening; vacation days are checked against the accrual; the extra fields; the employer's IGSS number | existing | existing | BR-PRL-036, BR-PRL-049, BR-PRL-011, BR-PRL-019 |

### Rules
- **BR-PRL-048 (new, N-41):** one account per employee, benefit and cycle.
  - Cycles: aguinaldo from 1 December; Bono 14 from 1 July; vacation from the hire anniversary; severance from the hire date (V270 L33780-33786).
  - Balance = approved openings + accruals − applications.
  - An opening is approved by another person and posts nothing.
- **BR-PRL-049 (new, R-47, provisional, conflict #40):** vacation days accrue at 1.25 per full month of the cycle and may be taken as they accrue. **BR-PRL-011's text is unchanged.**
- **BR-PRL-050 (new, N-41):** a cash application of aguinaldo, Bono 14 or severance.
  - Flow: requested by RRHH, approved by FIN_GER (not the requester), paid by TESORERIA (neither of them) from an active GTQ account.
  - Amount: within the cycle's balance less the other `AUTORIZADA` applications.
  - Posting: EG, debit the benefit's `PROVISION_*` on the employee's line × centre, credit the bank.
  - Void: by a holder of `payroll.void` other than the payer; refused once a 20h run nets the application.
- **Vacation has no cash application.** Days taken are already charged to the vacation provision by the run (BR-PRL-029, the `VACACION` line), which is V270's "goce" (L33885: liability against salary). One path.
- **BR-PRL-036 (rev.):** a 20h run pays the statutory amount less the cycle's `PAGADA` applications. An employee's provision includes his approved opening.
- **BR-PRL-019 (rev.):** the extra fields.

### Design
- **Applications use payroll's own check, not a round.** Reasons:
  - V270's flow already has three people;
  - the run's payer bar is also payroll's own;
  - no new subject is needed.
- **The EG takes a new document type, `PAYROLL_BENEFIT_PAYMENT`.** It touches `journal_entry_document_ck` and `bank_reference_document_kind_ck` (`TRANSFERENCIA`, `CHEQUE`).
- **The event log** reads `audit_event` for payroll's entity types. It is not verified that `audit.api` offers a filtered read; the build adds one if not.
- **Screens:**
  - on the file: a "Prestaciones" tab with the account, openings and applications;
  - `payroll-approvals` lists the pending openings and applications;
  - `payroll-batches` lists the `AUTORIZADA` applications for Treasury;
  - new menu entries `salary-book` and `payroll-entries`.
- **Errors (new):**
  - `PRL_OPENING_EXISTS` (409);
  - `PRL_BENEFIT_STATUS_INVALID` (409), for openings and applications;
  - `PRL_BENEFIT_BALANCE_EXCEEDED` (422);
  - `PRL_APPLICATION_NETTED` (409).
  - An excess of vacation days keeps UC-PRL-014's code, with the new limit.

### Stages
1. Migration, then UC-PRL-060..063.
2. UC-PRL-067..072 and the 20h revision (advisor).
3. UC-PRL-064..066 and the salary book.
4. The extra fields and the vacation check.
5. Web.

**Specs:**
- `payroll.files.spec.ts`;
- `payroll.runs.spec.ts` (TC-PRL-017-10);
- `payroll.attendance.spec.ts`;
- `payroll.batches.spec.ts`;
- `menu.rail.spec.ts`;
- a new `payroll.reports.spec.ts`.

**Seeds:** `170_demo_payroll.sql` (the fields and one approved opening).

### Touches the serial core and other tracks
- **`journal_entry_document_ck`** (live text `V20261212000000`, L116-167) gains `PAYROLL_BENEFIT_PAYMENT` (origin `PAYROLL`, type `EG`).
- **`bank_reference_document_kind_ck`** is restated again, after P1.
- **Money:** 20h's netting and the applications' posting are money. The advisor reviews before the merge.

### Conflicts
- **#40 (BR-PRL-011, Confirmed):** already open. BR-PRL-049 cites it and is built provisional. No new conflict.

### Taken provisionally
- Department and section are texts, not dimensions.
- The employer's IGSS number sits in payroll's settings.
- Openings post nothing.
- Applications use payroll's own check, not a round.
- Vacation has no cash application.
- "Partidas contables" is a filtered journal link.

### What the user decides
**D-2: severance in cash before termination.**
- V270 lets the account pay severance at any time (L33869, `cash` for every benefit but vacation).
- Ours pays severance on termination, through the finiquito (UC-PRL-036..040 reserved). Paying it yearly is a labour point.
- **Options:**
  - **(a)** severance applications only for a `BAJA` file, until the finiquito;
  - **(b)** at any time, as V270 does.
- **Recommendation: (a).** Ask the labour reviewer with c-15.

### V270 parity notes
- The opening date is no longer fixed at 2026-10-31 (L33843).
- Applications are not bound to the sample month (L33843).

---

## Menu entries
Ids are T-UI's (`docs/decisions/lists/v270/T-UI.md` L38-42). A listed id ignores `MenuEntry.group`.

| Id | Label | Group | Slice | Permission (`anyOf`) |
|---|---|---|---|---|
| `payroll` | Elaboración de nómina (relabelled) | `payroll` | built; P1 relabels | `payroll.read` |
| `labour-files` | Expedientes y sueldos (relabelled) | `payroll` | built; P1 relabels | `payroll.read` |
| `payroll-approvals` | Autorizaciones | `payroll` | **P1** (T-UI assumed P3; the run's review needs it), rows added in P3 and P4 | `payroll.read` (`payroll.review`, `payroll.approve`, `payroll.close`, `payroll_change.approve`) |
| `payroll-reports` | Reportes e impresión | `payroll` | built; P4 adds reports | `payroll.read` |
| `payroll-entries` | Partidas contables (journal list, `type=PL`) | `payroll` | **P4** | `journal.read` |
| `salary-book` | Libro de salarios | `payroll` | **P4** | `payroll.read` |
| `payroll-batches` | Lotes de nómina | `treasury` | **P1** | `payroll.pay` (`payroll.read`) |

The built entries `legal-rules`, `payroll-contributions` and `attendance` keep their ids and codes.

## Ids
- **UC-PRL:** 048..072 taken; 073..079 free.
  - 036..040 untouched.
  - UC-PRL-007 retired.
- **BR-PRL:** 040..050 taken; 051..059 free.
- **UC-TRE-045..049, BR-TRE-026..028:** unused.
- **ADR-0017:** two amendments, numbered at merge: `PAYROLL` {1, 2} and `PAYROLL_CHANGE` {1}.
