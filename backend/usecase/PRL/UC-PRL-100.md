### UC-PRL-100: Record an Alta (or save its draft)

**Goal:** Human resources record a new hire in the open fortnight: the person, the contract, the organisation, the pay and the payment, in one form. The hire is authorised when Gerencia approves the fortnight's run.

**Description:** V338 HR-1 stage 1 (V338:Q6, reversing the one-by-one recommendation of lane P2; labour items provisional, V338:Q7; ASTRA338 L37257-37440, L35677-35681, L38610-38612). Replaces the opening of a file for a new hire by UC-PRL-003, which stays for loading an existing employee's file (the initial load). An **Alta** is a personnel movement (`payroll_personnel_movement`, kind `ALTA`) that registers the person and opens the file at once, `ALTA_REGISTRADA`, so that the fortnight's run can pay it; the file turns `ACTIVO` when the run is approved (stage 3, UC-PRL-022). Nothing else reaches an `ALTA_REGISTRADA` file: every use case on files keeps refusing a file that is not `ACTIVO` (`PRL_EMPLOYEE_NOT_ACTIVE`), but a guard's post (UC-PRL-008) and attendance (UC-PRL-011) are accepted, and its corrections go through UC-PRL-104.

The body (BR-PRL-072):

| Group | Fields |
|---|---|
| The person | `givenNames`, `surnames` (1 to 120 characters each, required), `cui` (13 digits once spaces and hyphens are removed, required), `birthDate` (ISO, from 1900-01-01 and before `hireDate`), `address` (200), `phone` (30), `igssNumber` (1 to 20 digits), `licenceStatus` (`SI`, `NO`; `NO` admits no number), `licenceNumber` (30), `gender` (20), `nationality` (60); the last seven optional |
| The contract | `position` (80, required), `scheme` (`TURNOS`, `SALARIO_FIJO`, required), `frequency` (`QUINCENAL`, `MENSUAL`, `MENSUAL_ANTICIPO` for `SALARIO_FIJO` only; the company's default when absent), `hireDate` (required, inside the open fortnight), `workCentre` (`CE1`, `CE2`, required), `activity` (`NO_AGRICOLA`, `AGRICOLA`, `EXPORTADORA`, required), `restWeekday` (1 Monday to 7 Sunday, `SALARIO_FIJO` only, optional) |
| The organisation | `branchId`, `businessLineId`, `costCentreId` (required, active values of the company's dimensions, BR-PRL-031), `projectId` (optional), `department`, `section` (80 each, optional texts) |
| The pay | `monthlySalary` (cents, 1 to 100 000 000, required), `extraBonus` (monthly cents, optional), `overtimeAllowed`, `productivityAllowed` (booleans, `false` when absent), `isrMethod` (`AUTOMATICO`, the default, or `OPERADOR`; BR-PRL-070) |
| The payment | `paymentMethod` (`TRANSFERENCIA`, the default, or `CHEQUE`); for a transfer `bankName`, `bankAccountType` (`MONETARIA`, `AHORRO`) and `bankAccountNumber`, all three; a cheque needs none |
| The employer | `employerIgssNumber` (1 to 20 digits; BR-PRL-072) |
| The draft | `draft` (boolean, default `false`) |

`employeeCode` is not accepted: it is generated. **A draft** (`draft: true`) saves the typed scalar values as they are, each bounded in length, unvalidated, in `draft_data`: it takes the number `MOV-YYYY-NNNNNN` (the year of the business date) when first saved, but registers no partner, no file and no salary, takes no period lock and no `employee.create`, and is not the live movement of any employee (it has none). It is completed or discarded by UC-PRL-104 and UC-PRL-105.

**A registered Alta** is validated whole and then: takes the period lock, registers the person as an employee partner through `partners.api.Employees` (a new `ACTIVO` partner numbered `EMP-YYYY-NNNNNN` whose bank details the actor sets, unverified; or, for a known `ACTIVO` CUI with no file, or only a withdrawn Alta's, that partner reused, its name and bank details updated by the partner's own rules: BR-SUP-023), opens the file `ALTA_REGISTRADA` with the code `EXP-YYYY-NNNNNN` (the company's `EXP` counter of the year of the request, `numbering`, BR-NUM-002; V338 had `EXP-YYYY-NNNNNN`, one more than the highest; the user's decision of 2026-12-21, V338:Q17; BR-PRL-072), writes the `INGRESO` salary row from the hire date, writes the `extraBonus`, if any, as a `BONO_EXTRA` concept from the hire date (linked to the movement, with no approved change: BR-PRL-043), and inserts the movement `REGISTRADA`, revision 1, with its number. The CUI and the IGSS affiliation are unique among the company's files, terminated ones and pending hires included, a withdrawn Alta's excepted (`PRL_HIRE_IDENTITY_TAKEN`, `params.field`); a terminated person therefore cannot be hired again (V338 refuses the same, ASTRA338 L38610-38612; a re-hire is a backlog item).

**The open fortnight** (class `MovementWindow`, also read by UC-PRL-101, UC-PRL-103 and UC-PRL-104; BR-PRL-071): the periods of the file's frequency are `Q1` and `Q2` for `QUINCENAL`, `MES` for `MENSUAL`, and `Q1` (the advance run) and `MES` (the settlement) for `MENSUAL_ANTICIPO`. A period is open when its live run (neither `ANULADA` nor `DESCARTADA`) of that kind and frequency is absent or `BORRADOR`. The date is accepted when an open period of the frequency contains it (the earliest by start when two do) and that period is the movement's `period_id`. The period is locked `FOR SHARE` before anything else (a run's status change locks it `FOR NO KEY UPDATE`, so a movement and a run's submission never cross).

**The employer's IGSS number** (BR-PRL-072): while the company's settings hold none, `employerIgssNumber` is required and a second pending Alta (`REGISTRADA`) must carry the same number as the first; when the settings hold one, an Alta may omit it (stored empty) or carry that same number. Any other value is refused (`PRL_EMPLOYER_IGSS_MISMATCH`, `params.expected` the number to carry). The first authorised Alta writes the number to the settings (stage 3).

| Field | Value |
|---|---|
| Primary Actor | Human resources (`payroll.employee`; and `employee.create` for a new CUI or `employee.update` for a known employee, when the Alta is not a draft) |
| Trigger | "Registrar alta" on "Altas" (`/nomina/personal/altas`, web stage 5), or "Guardar borrador" |

**Preconditions:** Permission `payroll.employee`; for a registered Alta also `employee.create` when no partner has the CUI, `employee.update` when one does.

**Postconditions (Success):** A `payroll_personnel_movement` `ALTA`, `REGISTRADA` (or `BORRADOR`), revision 1, `version` 1, with its `MOV` number; for a registered Alta also the partner (new, or reused and updated), the file `ALTA_REGISTRADA` with its code, the `INGRESO` salary row and the `BONO_EXTRA` concept. Audit events in the same transaction: `payroll_movement.create` (with the fields, the bank account number masked), `payroll_employee.create` for the file and the partner's own `employee.create` (or `employee.update`) event; a draft writes `payroll_movement.create` only, flagged as a draft.

**Entities:** `payroll_personnel_movement` (new, `V20261219060300__prl_personnel_movements`; see `UseCase-PRL.md`, "Entities"), `payroll_employee` (the new status `ALTA_REGISTRADA`; `payroll_employee_employee_uq` partial; `payroll_employee_igss_uq`), `payroll_salary` (its guard accepts the `INGRESO` row of an `ALTA_REGISTRADA` file), `payroll_pay_concept` (`movement_id`, `change_id` nullable), the partners' `employee`.

**Lock order:** the period `FOR SHARE`; the partner (`Employees.findByCui` `FOR NO KEY UPDATE`, or the insert); the file insert; the salary and concept inserts; the movement (`backend/CLAUDE.md`, "Lock orders").

**Rules:** BR-PRL-071, BR-PRL-072, BR-PRL-078, BR-PRL-070, BR-PRL-019, BR-PRL-020, BR-PRL-017, BR-SUP-023, BR-NUM-002

**Prototype:** V338's "Alta" form in four groups and its draft (ASTRA338 L37257-37440; the sample hire, the practice books and the one-by-one decision `decidePersonnel` are left out, see `docs/decisions/lists/v338/T-PRL-HR.md`, HR-1 "V338 parity notes"); the file code `EM-` one more than the highest (L35677-35681); the check of the CUI and the IGSS number against every file (L38610-38612, L37409-37414); the employer's IGSS number (L37238-37243, L37423-37426). The number `MOV-0001` (L37406) is ours `MOV-YYYY-NNNNNN` (BR-NUM-002, Open conflict #50).

**Implementation Status:** Backend implemented 2026-12-19 (V338 HR-1 stage 1; its authorisation with the run, stage 3: the file `ACTIVO`, the bank details verified when the approver may, the employer number set once, `MovementAuthorisation`, TC-PRL-100-17 and -18 in `PayrollRunApiTest`); web built 2026-12-20 (V338 HR-1 stage 5): `payroll/src/movements` (`MovementsPage` on "Altas", `/nomina/personal/altas`; `HireDialog` with the four groups and the draft; the employer's IGSS number asked only while the settings hold none; a masked account is never prefilled or sent), e2e TC-PRL-100-19 to -21 in `payroll.movements.spec.ts`. `com.bbacore.payroll.prl.hr`: `MovementController`, `HireService`, `MovementService`, `MovementWindow`; `MovementApiTest` TC-PRL-100-01 to -13.

**Implementation Status (V338 wave end, Q17):** Built 2026-12-21 (`track/prl-exp-v338`): the file's code is `EXP-YYYY-NNNNNN` from `numbers.next("EXP", the year of the request)` (`HireService`); the advisory lock `payroll.employee-code:<tenant>` is gone (the counter's own row lock serialises the codes; a duplicate CUI is the partner's unique key, `EmployeeService`). Codes typed by hand (UC-PRL-003, the seeds' `A-0001`, `G-0001` and `EM-D01`..) stay free text, 1 to 20 characters: a named exception, provisional. Existing files are not renumbered. Readers keyed on the code (the attendance import, the IGSS and ISR reports' "Código") match the whole string and read no format. TC-PRL-100-10 rewritten.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/movements/hires` with `Idempotency-Key` and the body |
| 2 | System | Checks `payroll.employee`; reads the body field by field; a draft: bounds the values, takes the number, inserts `BORRADOR`, writes the audit event, and answers (Step 11) |
| 3 | System | Validates the body whole: required fields, formats, enumerations, the file's own checks (BR-PRL-019, BR-PRL-031, BR-PRL-070), the bank trio for a transfer |
| 4 | System | Locks the period `FOR SHARE` and reads the open fortnight for `hireDate` and the frequency |
| 5 | System | Reads the partner by CUI (`Employees.findByCui`, locked); checks `employee.create` (none) or `employee.update` (one); a known partner must be `ACTIVO` with no file, or only a withdrawn Alta's |
| 6 | System | Checks the CUI and the IGSS number against every file (`payroll_employee`, a withdrawn Alta's excepted), the employer's IGSS number, and the salary against the minimum wage of the work centre and activity on `hireDate` (BR-PRL-020, BR-PRL-017) |
| 7 | System | Registers or updates the partner (`Employees.register` or `updateIdentity` and `setBank`), writing the partner's own audit event |
| 8 | System | Takes the code `EXP-YYYY-NNNNNN`; inserts the file `ALTA_REGISTRADA` and its audit event; inserts the `INGRESO` row and, with an `extraBonus`, the `BONO_EXTRA` concept |
| 9 | System | Takes the number `MOV-YYYY-NNNNNN`; inserts the movement `REGISTRADA`, revision 1 |
| 10 | System | Writes `payroll_movement.create` |
| 11 | System | `201` with the movement and `ETag` its version |

#### Error Flows

**E1: No permission** (at Steps 2, 5) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.employee`; or, for a registered Alta, `employee.create` when no partner has the CUI, `employee.update` when one does (a holder of `employee.create` alone does not reuse a known employee; a holder of `employee.update` alone does not register a new one) |

**E2: Invalid body** (at Steps 2, 3) `VALIDATION_FAILED` (BR-PRL-072, BR-PRL-070, BR-PRL-019)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A required field missing (`REQUIRED`: `givenNames`, `surnames`, `cui`, `position`, `scheme`, `hireDate`, `workCentre`, `activity`, `branchId`, `businessLineId`, `costCentreId`, `monthlySalary`; `employerIgssNumber` while the settings hold none); a `cui` that is not 13 digits, an `igssNumber` or `employerIgssNumber` that is not 1 to 20 digits (`INVALID_FORMAT`); a text over its length (`TOO_LONG`); an enumeration outside its values (`NOT_ALLOWED_VALUE`); `frequency` `MENSUAL_ANTICIPO` with `TURNOS`, `restWeekday` on a guard, `licenceStatus` `NO` with a number (`NOT_ALLOWED_VALUE`); `restWeekday` outside 1 to 7, `monthlySalary` or `extraBonus` outside 1 to 100 000 000, a `birthDate` before 1900-01-01 or not before `hireDate` (`OUT_OF_RANGE`); `paymentMethod` `TRANSFERENCIA` without all three bank fields (`REQUIRED` on the missing ones); `givenNames` without `surnames` or the reverse (`REQUIRED`); a dimension value unknown or inactive (`REFERENCE_NOT_FOUND`, `REFERENCE_INACTIVE`); `employeeCode`, or any other field the endpoint does not take (`UNKNOWN_FIELD`). `400` with every `fieldErrors` entry, nothing written |

**E3: A known employee that cannot be hired** (at Step 5) `PRL_EMPLOYEE_NOT_ACTIVE`, `PRL_HIRE_IDENTITY_TAKEN` (BR-PRL-019, BR-PRL-072)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The partner with the CUI is not `ACTIVO`: `409` `PRL_EMPLOYEE_NOT_ACTIVE`, `params.status` its status. The partner has a file that is not a withdrawn Alta's (any status, `BAJA` included): `409` `PRL_HIRE_IDENTITY_TAKEN`, `params.field` `cui` |

**E4: CUI or IGSS number taken** (at Step 6) `PRL_HIRE_IDENTITY_TAKEN` (BR-PRL-072)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another file (of any status but `ALTA_RETIRADA`, a `BAJA` one included) holds the `igssNumber`: `409`, `params.field` `igssNumber`; the CUI, as in E3, `params.field` `cui` |

**E5: Date outside the open fortnight** (at Step 4) `PRL_MOVEMENT_DATE_INVALID`, `PRL_MOVEMENT_PERIOD_CLOSED` (BR-PRL-071)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No open period of the frequency contains `hireDate`, and some period is open: `422` `PRL_MOVEMENT_DATE_INVALID`, `params.min` and `params.max` the earliest start and the latest end of the open periods (ISO dates). A period of the frequency contains the date but its run is past `BORRADOR`: `409` `PRL_MOVEMENT_PERIOD_CLOSED`, `params.reason` `RUN_PAST_DRAFT`. No period of the frequency is open at all (none opened, UC-PRL-047, or every run past draft): `409`, `params.reason` `NO_PERIOD`. Both carry `params.frequency`, the pay frequency whose periods were looked at (final pass, GAP-PAY-02: the screen names it, `QUINCENAL` or `MENSUAL`, instead of always saying "quincena") |

**E6: Salary below the minimum** (at Step 6) `PRL_SALARY_BELOW_MINIMUM`, `PRL_LEGAL_PARAMETER_MISSING` (BR-PRL-020, BR-PRL-017)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The minimum wage of the work centre and activity on `hireDate` is above `monthlySalary`: `422`, `params.minimum` (cents), `params.key`; no minimum row in force on that date: `422`, `params.key`, `params.date` |

**E7: The employer's IGSS number** (at Step 6) `PRL_EMPLOYER_IGSS_MISMATCH` (BR-PRL-072)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The settings hold a number and the Alta carries another; or they hold none and another pending Alta carries a number different from this one: `422`, `params.expected` the number the Alta must carry |

**E8: Idempotency** (at Step 1) `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422`; `409`, as `API_CONVENTIONS.md`, section 8 |

#### Alternative Flows

**A1: The same request again** (at Step 1): the stored answer, `201`'s body, and no second movement, number or code.

**A2: A draft** (at Step 2): `draft: true` saves the typed values unvalidated (bounded scalars only), takes the number and answers `201` with `status` `BORRADOR` and the typed values; no period lock, no partner, no file.

**A3: A known employee, no file** (at Step 5): the partner is reused; its name (`givenNames surnames`) and bank details are set through `Employees.updateIdentity` and `setBank` (by the actor, the verification cleared, BR-SUP-023); the file is created as for a new person. The same flow reuses the partner of a withdrawn Alta whose file is `ALTA_RETIRADA`.

**A4: A cheque** (at Step 3): `paymentMethod` `CHEQUE` needs no bank field; the partner is registered with no bank details.

#### API Endpoint

`POST /api/v1/payroll/movements/hires`: synchronous. **`Idempotency-Key` required.** No `If-Match` (a new row).

```json
{ "draft": false, "givenNames": "Ana María", "surnames": "López Pérez", "cui": "2345678901234", "birthDate": "1995-04-12",
  "position": "Auxiliar administrativo", "scheme": "SALARIO_FIJO", "frequency": "QUINCENAL", "hireDate": "2026-12-16",
  "workCentre": "CE1", "activity": "NO_AGRICOLA", "restWeekday": 7, "branchId": "0193…", "businessLineId": "0193…", "costCentreId": "0193…",
  "monthlySalary": 380000, "extraBonus": 25000, "overtimeAllowed": false, "productivityAllowed": false, "isrMethod": "AUTOMATICO",
  "paymentMethod": "TRANSFERENCIA", "bankName": "Banco Industrial", "bankAccountType": "MONETARIA", "bankAccountNumber": "0012345678",
  "employerIgssNumber": "12345678" }
```

```json
{ "id": "0193…", "number": "MOV-2026-000001", "kind": "ALTA", "status": "REGISTRADA", "periodId": "0193…", "frequency": "QUINCENAL",
  "employeeId": "0193…", "employeeCode": "EXP-2026-000001", "effectiveFrom": "2026-12-16", "effectiveTo": null, "reference": null, "reason": null,
  "employerIgssNumber": "12345678", "salaryAdjustment": null, "proof": null, "revision": 1, "runId": null,
  "recordedBy": "0193…", "recordedAt": "2026-12-19T15:00:00Z", "authorisedBy": null, "authorisedAt": null,
  "withdrawnBy": null, "withdrawnAt": null, "withdrawReason": null, "values": { "givenNames": "Ana María", "bankAccountNumber": "****5678", "…": "…" },
  "version": 1 }
```

The answer is the movement as UC-PRL-107 shows it, without `revisions`; the account number is masked as there. `employeeId` is the labour file's id (not the partner's). A draft's answer has `employeeId`, `employeeCode`, `periodId`, `frequency`, `effectiveFrom` and `employerIgssNumber` null and `values` the typed ones.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `PRL_EMPLOYEE_NOT_ACTIVE` (409), `PRL_HIRE_IDENTITY_TAKEN` (409), `PRL_MOVEMENT_DATE_INVALID` (422), `PRL_MOVEMENT_PERIOD_CLOSED` (409), `PRL_SALARY_BELOW_MINIMUM` (422), `PRL_LEGAL_PARAMETER_MISSING` (422), `PRL_EMPLOYER_IGSS_MISMATCH` (422), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-100-01 | Record an Alta | An open `QUINCENAL` fortnight; the settings hold the employer's IGSS number | A complete Alta for a new CUI, hired inside the fortnight, with a bank transfer | `201` | `REGISTRADA`, revision 1, `number` `MOV-YYYY-NNNNNN`; the file `ALTA_REGISTRADA` with code `EXP-2026-000001` and the typed fields (`overtimeAllowed` and `productivityAllowed` as sent); one `INGRESO` salary row from the hire date; the partner `ACTIVO` numbered `EMP-` with the bank details unverified; `audit_event` `payroll_movement.create`, `payroll_employee.create` and `employee.create` in the same transaction, the account number masked | api |
| TC-PRL-100-02 | The extra bonus, the permissions and the ISR method | The same | An Alta with `extraBonus` 25 000, `overtimeAllowed` `true`, `isrMethod` `OPERADOR`; one with none of them | `201` twice | A `BONO_EXTRA` concept from the hire date linked to the movement (`movement_id`, no `change_id`) with the amount; the permissions and the method as typed; the second: no concept, `false`, `false`, `AUTOMATICO` | api |
| TC-PRL-100-03 | A draft is saved unvalidated | None | `draft: true` with two fields, one of them invalid; then with a field of 5 000 characters | `201`; `400` | `BORRADOR`, a `MOV` number taken, no file, no partner, no salary row, `employeeId` null; `draft_data` holds the typed values; no `payroll_employee.create` event; the second refused as too long | api |
| TC-PRL-100-04 | Validation errors | None | No `givenNames`; a CUI of 12 digits; a transfer with no bank number; `restWeekday` 3 on a `TURNOS` guard; no `costCentreId`; a `branchId` of another company; `employeeCode`; an unknown field | `400` each | `REQUIRED`, `INVALID_FORMAT`, `REQUIRED` on `bankAccountNumber`, `NOT_ALLOWED_VALUE`, `REQUIRED`, `REFERENCE_NOT_FOUND`, `UNKNOWN_FIELD`, `UNKNOWN_FIELD`; every error in one answer; nothing written, no number taken | api |
| TC-PRL-100-05 | CUI or IGSS number taken | A file with the CUI and IGSS number of an earlier hire; a `BAJA` file with its own | An Alta with the first CUI; with the first IGSS number; with the `BAJA` file's CUI; with the `BAJA` file's IGSS number | `409` four times | `PRL_HIRE_IDENTITY_TAKEN` with `params.field` `cui`, `igssNumber`, `cui`, `igssNumber`; nothing written; no code taken | api |
| TC-PRL-100-06 | A known employee with no file is reused | An `ACTIVO` employee partner with a CUI and no file; an `INACTIVO` one | An Alta for the first with another name and a new bank, as a holder of `employee.update` and `payroll.employee`; the same as a holder of `employee.create` alone; an Alta for a new CUI as a holder of `employee.update` alone; an Alta for the `INACTIVO` one | `201`; `403`; `403`; `409` | The partner reused (no second `EMP-` number), its name and bank updated and unverified, an `employee.update` event; `params.permission` `employee.update`; `params.permission` `employee.create`; `PRL_EMPLOYEE_NOT_ACTIVE` with `params.status`; nothing written when refused | api |
| TC-PRL-100-07 | The open fortnight | `QUINCENAL` periods Q1 and Q2 of a month, Q1's run `EN_REVISION`, Q2's absent; a frequency with no period; a company with no period at all | A hire date in Q1; in Q2; a date in the month after Q2 with Q2 open; a `MENSUAL` Alta with no month period | `409`; `201`; `422`; `409` | `PRL_MOVEMENT_PERIOD_CLOSED` `RUN_PAST_DRAFT` with `params.frequency` `QUINCENAL`; `201` with `periodId` Q2's; `PRL_MOVEMENT_DATE_INVALID` with `params.min` Q2's start and `params.max` Q2's end; `PRL_MOVEMENT_PERIOD_CLOSED` `NO_PERIOD` with `params.frequency` `MENSUAL`; a `BORRADOR` run does not close its period | api |
| TC-PRL-100-08 | The minimum wage | A minimum for `CE1`, `NO_AGRICOLA`; none for `AGRICOLA` on the date | A salary one cent below it; the minimum itself; `AGRICOLA` with no row | `422`; `201`; `422` | `PRL_SALARY_BELOW_MINIMUM` with `params.minimum` and `params.key`; `PRL_LEGAL_PARAMETER_MISSING` with `params.key` and `params.date`; nothing written when refused | api |
| TC-PRL-100-09 | The employer's IGSS number | The settings hold none; then one | With none held: an Alta without `employerIgssNumber`; one with "111"; a second with "111"; a third with "222". With one held ("999"): an Alta without it; one with "999"; one with "111" | `400`; `201`; `201`; `422`; `201`; `201`; `422` | `REQUIRED` on `employerIgssNumber`; the second Alta's column "111"; `PRL_EMPLOYER_IGSS_MISMATCH` with `params.expected` "111"; when the settings hold "999" the column is null, and the mismatch has `params.expected` "999" | api |
| TC-PRL-100-10 | The codes follow one another | Files with codes typed by hand (`EM-000007`, `EM-D01`, `EXP-12`: free text, never counted) | An Alta; two Altas at the same time on two connections | `201`; `201` twice | `EXP-2026-000001`; then `EXP-2026-000002` and `EXP-2026-000003`, one each, none repeated, none skipped; the `EXP` counter of 2026 reads 3 | api |
| TC-PRL-100-11 | The same request again | An open fortnight | The same key twice, then with another body | `201`; the replay `201`; `422` | One movement, one file and one code for the key; the replay carries the same `id`; `IDEMPOTENCY_KEY_REUSED` for the changed body | api |
| TC-PRL-100-12 | Permissions and tenant isolation | A user with `payroll.read` only; a user of company B | The Alta as the first; as the second, with the dimension ids of company A | `403`; `400` | `params.permission` `payroll.employee`; `REFERENCE_NOT_FOUND` on each dimension; nothing written in company A | api |
| TC-PRL-100-13 | The run's selection | An open `QUINCENAL` fortnight; an Alta hired inside it, `ALTA_REGISTRADA`; a second Alta withdrawn (`ALTA_RETIRADA`) | Prepare the fortnight's run (UC-PRL-017) | `201` | The first file has a line in the run; the withdrawn one has none | api |
| TC-PRL-100-14 | The IGSS unique index on a database that holds a number twice | A database migrated to the version before, two files (an `ACTIVO` and a `BAJA`) sharing an IGSS number | Run migration `prl_personnel_movements` | Migrates | The index covers only the files created later (a new file holding a number another new file holds is refused; two `ALTA_RETIRADA` files may share one); the two old files are unchanged | migration |
| TC-PRL-100-15 | The same index on a database with no number twice | The same, no number shared | Run the migration | Migrates | The index covers every file not `ALTA_RETIRADA`: a `BAJA` file's number is refused to another file | migration |
| TC-PRL-100-16 | A draft's audit and the company export hold no whole account number | A draft with a bank account number | Save the draft; read its audit event; export the company's data | `201` | The audit event holds the number masked `****NNNN`; the export's `payroll_personnel_movement` file has no `draft_data` column and no whole number (ExportCoverageTest) | api |
| TC-PRL-100-17 | A transfer hire's bank details are verified before the submission | A prepared run; a transfer Alta recorded after it; the run recomputed (the hire is in its snapshot) | Submit; a holder of `employee.verify` who did not set the details verifies them (`POST /api/v1/employees/{id}/verify-bank`); submit, review, approve | `422` `PRL_BANK_NOT_VERIFIED` first; then `200` | The Alta `AUTORIZADA`, `bank_verified` true; the audit event `payroll_movement.authorise` carries `bankVerified` true and no whole account number | api |
| TC-PRL-100-18 | The employer number is set once | A company whose settings hold "888"; an Alta with no number; an Alta with "777" | Record both; approve | `422` `PRL_EMPLOYER_IGSS_MISMATCH` for "777"; `200` | The settings keep "888"; one `payroll_settings.update` event (the owner's own) | api |
| TC-PRL-100-19 | An Alta on screen | Human resources; the open fortnight Q1 of December 2026 | "Registrar alta" on "Altas"; the four groups; "Registrar alta" | The dialog closes; the row | The row is `Registrada` with "Corregir" and "Retirar"; the file is `ALTA_REGISTRADA` ("Alta registrada" on its page) | e2e |
| TC-PRL-100-20 | An Alta draft, saved and completed | The same | "Guardar borrador" with a name only; "Completar" on its row; the rest of the form | The draft row; then the registered one | `Borrador` with no employee and "Completar", "Descartar"; the same number `Registrada` in the fortnight of its date | e2e |
| TC-PRL-100-21 | The run's approval authorises the Alta | A registered Alta of the second fortnight; its period validated | Submit, review and approve the `QUINCENAL` run | The Alta's row; the file | `Autorizada` with no action; the file `ACTIVO` ("Activo") | e2e |
