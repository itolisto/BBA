### UC-PRL-003: Open an employee's labour file

**Goal:** Human resources give an employee of the company the labour data payroll needs, with the first salary.

**Description:** Slice 20a. *T-PRL P3 (built 2026-12-15): the first salary, from the `INGRESO` date, is still set here; every later salary is a `SUELDO` pay change that another person approves (UC-PRL-051, UC-PRL-053; BR-PRL-042), and UC-PRL-007 is retired. The file's concepts, loans and documents start empty and enter through UC-PRL-051 and UC-PRL-056.* The employee must be an `ACTIVO` employee partner (UC-SUP-012, read and locked `FOR SHARE` through `partners.api.Employees.share`) with no labour file yet. The body gives the company's `employeeCode` (1 to 20 characters, one line with no surrounding spaces, compared exactly as the customer's `employeeCode` is; unique in the company: the code a `SOCIO` customer's `employeeCode` may match; slice 20f matched it to deduct the store credit, BR-PRL-034, removed by V270 slice A3), `scheme` (`TURNOS`, `SALARIO_FIJO`), `frequency` (`QUINCENAL`, `MENSUAL`, from T-PRL P2 `MENSUAL_ANTICIPO`, allowed only with the scheme `SALARIO_FIJO`: a month's advance in `Q1` and its settlement in `MES`, BR-PRL-021, R-44; the company's `defaultFrequency` when absent), `position`, `hireDate`, `workCentre` (`CE1`, `CE2`), `activity` (`NO_AGRICOLA`, `AGRICOLA`, `EXPORTADORA`), the optional `igssNumber` and `restWeekday` (1 Monday to 7 Sunday; null for a guard, whose rest days come from the attendance file), `paymentMethod` (`TRANSFERENCIA`, the default, or `CHEQUE`: how the employee is paid, read at payment, UC-PRL-026; T-PRL P1, R-40, built 2026-12-14), the `branchId` and the optional `costCentreId`, `businessLineId` and `projectId` (active values: an administrator's dimensions, BR-PRL-031), and the first `monthlySalary` (cents), in force from `salaryFrom` (on or after `hireDate`, `hireDate` when absent: an employee hired in an earlier year is opened with the salary paid now, since the minimum-wage rows start in 2026). The salary is checked against the minimum wage of the work centre and activity in force on `salaryFrom` (BR-PRL-020, BR-PRL-017): `legal_parameter` key `SALARIO_MINIMO_<workCentre>_<activity>`; a date with no such row refuses (BR-PRL-038). The check is the application's; the database keeps the salary's shape only, so a minimum wage never stored for an earlier year cannot block a fixture. The file starts `ACTIVO`.

**Revision, T-PRL P4 (N-44; built 2026-12-15).** The body also accepts `address` (1 to 200 characters), `phone` (1 to 30), `department` and `section` (1 to 80 each: texts, not dimensions, provisional), `licenceNumber` (1 to 30), `birthDate` (an ISO date from 1900-01-01 and before `hireDate`), `gender` (1 to 20 characters) and `nationality` (1 to 60); each a trimmed one-line text with no control character, and each optional: absent or `null` leaves it empty. They are the file's own data (V270's folio and the salary book's page read them, UC-PRL-033) and are read with `payroll.read` like the rest of the file (BR-PRL-019); `partners`' `employee` is untouched. A bad value answers `VALIDATION_FAILED` with `TOO_SHORT`, `TOO_LONG`, `INVALID_FORMAT` or `OUT_OF_RANGE` (a `birthDate` before 1900-01-01 or not before `hireDate`) on the field; the audit event of the opening carries them.

**Revision UX-37 (designed 2026-12-21; the user's decision UX-37, "Altas is the path"; web only, no rule or endpoint changes; provisional, Claude's recommendation, user pre-authorised 2026-12-21):** a new hire's labour file is registered through "Altas" (UC-PRL-100, "Registrar alta"), which creates the employee partner and the file together; "Expedientes" no longer offers its own create button for a new hire and links to "Altas" instead ("Para una persona nueva, regístrela en Altas"). This use case stays for **loading the file of an employee already registered as a partner** (the initial load, as UC-PRL-100 says): its action is renamed "Cargar expediente existente" (no longer "Abrir expediente", which read as the way to start a new hire) and is offered on the employees list for an employee with no file, not on the page header. Nothing about the endpoint, its body or its rules changes.

**Revision, V338 PRL-0 (V338:Q6; built 2026-12-19; BR-PRL-070).** The body also accepts `overtimeAllowed` and `productivityAllowed` (booleans: the contract permissions; `false` when absent), `isrMethod` (`AUTOMATICO`, the default, or `OPERADOR`), `givenNames` and `surnames` (trimmed one-line texts of 1 to 120 characters, both or neither: the one missing is `REQUIRED`) and `licenceStatus` (`SI` or `NO`, optional; `NO` admits no `licenceNumber`: `NOT_ALLOWED_VALUE` on `licenceStatus`). The permissions and the method are never null (a `null` sent is as absent on a create); the pay run's slices of T-PRL-RUN read them, this slice only holds them. The audit event of the opening carries them.

| Field | Value |
|---|---|
| Primary Actor | Human resources (`payroll.employee`) |
| Trigger | "Abrir expediente" on "Expedientes" |

**Preconditions:** Permission `payroll.employee`.

**Postconditions (Success):** A `payroll_employee` row `ACTIVO` at `version` 1 and its first `payroll_salary` (`kind` `INGRESO`, from `salaryFrom`); an `audit_event` `payroll_employee.create` with the fields and the salary.

**Rules:** BR-PRL-021, BR-PRL-019, BR-PRL-020, BR-PRL-017, BR-PRL-038, BR-TAX-023, BR-PRL-033, BR-PRL-070

**Implementation Status:** Implemented in slice 20a; T-PRL P1 (2026-12-14) added `paymentMethod` (the column `payroll_employee.payment_method`, the request, the file's shape of UC-PRL-005 and the audit fields; absent or null opens it as `TRANSFERENCIA`). `LabourFileService`; TC-PRL-003-07. Web built (T-PRL P1 stage 3, 2026-12-15): the file dialog's "Forma de pago" select (`TRANSFERENCIA` by default) and the file page's "Forma de pago" line; TC-PRL-003-06 asserts both.

**Implementation Status (T-PRL P2):** The frequency `MENSUAL_ANTICIPO`: backend built 2026-12-14 (web built 2026-12-15, T-PRL P2 stage 3: the file dialog offers "Mensual con anticipo quincenal" only while the scheme is fixed salary and lets it go when the scheme turns to turns, the file page and the list show it, and "Expedientes" filters by frequency in `?frecuencia=`; TC-PRL-003-09): the enum `PayFrequency` gains the value (the filter and the body take it), a `TURNOS` file with it is `NOT_ALLOWED_VALUE` on `frequency`, and the company's default frequency still takes `QUINCENAL` or `MENSUAL` only. `LabourFileService.shapeErrors`; TC-PRL-003-08.

**Implementation Status (T-PRL P4):** Built 2026-12-15 (T-PRL P4 stage 2, backend; web built the same day against hand-written models until the snapshot is regenerated, e2e specs written, run green with the whole suite on 2026-12-18 (releases 0.231.9 and 0.231.10)): the eight extra fields and the birth-date check (`LabourFileController`, `LabourFileService.birthErrors`; TC-PRL-003-10 in `LabourFileApiTest`, tests written, run green by `scripts/verify.sh` on 2026-12-18 (releases 0.231.9 and 0.231.10); TC-PRL-003-11 in `LabourFileApiTest`, the database refusing a birth date on or after the hire date, an empty department and a nationality of 61 characters as the owner role; the migration test `P4 db - the file's extra fields and the employer's IGSS number` holds the columns and the grants).

**Implementation Status (V338 PRL-0):** Built 2026-12-19 (backend; web follows with the file page and dialog): the six fields (`FileField`, `LabourFileController.readFields`, `LabourFileService.shapeErrors`; the columns of `V20261219000100__prl_v338_file_columns`); TC-PRL-003-12 and TC-PRL-003-13 in `LabourFileApiTest`, TC-PRL-003-14 in `PayrollV338FileColumnsMigrationTest`, run green 2026-12-19.

**Implementation Status (V338 HR-1 stage 3):** Revised 2026-12-19: a file now also starts `ALTA_REGISTRADA` (an Alta's, UC-PRL-100) and is made `ACTIVO` by the run's approval (UC-PRL-022); this use case still opens a file `ACTIVO` for an existing employee partner.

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
| 1 | System | A required field missing (`REQUIRED`: `employeeId`, `employeeCode`, `scheme`, `position`, `hireDate`, `workCentre`, `activity`, `branchId`, `monthlySalary`); `employeeCode` over 20 characters, with surrounding spaces or a control character, `position` over 80 or not one line, `igssNumber` not 1 to 20 digits (`INVALID_FORMAT`, `TOO_LONG`); an enum outside its values, `paymentMethod` included (`NOT_ALLOWED_VALUE`); `frequency` `MENSUAL_ANTICIPO` with the scheme `TURNOS` (`NOT_ALLOWED_VALUE` on `frequency`, T-PRL P2); `restWeekday` not 1 to 7, `monthlySalary` not 1 to 100 000 000 cents (`OUT_OF_RANGE`); `restWeekday` given for `TURNOS` (`NOT_ALLOWED_VALUE`); `isrMethod` or `licenceStatus` outside its values (`NOT_ALLOWED_VALUE`), `overtimeAllowed` or `productivityAllowed` not a boolean (`INVALID_FORMAT`), `givenNames` over 120 characters (`TOO_LONG`), one of `givenNames` and `surnames` without the other (`REQUIRED` on the missing one), `licenceStatus` `NO` with a `licenceNumber` (`NOT_ALLOWED_VALUE` on `licenceStatus`, BR-PRL-070); a dimension value unknown or inactive (`REFERENCE_NOT_FOUND`, `REFERENCE_INACTIVE`); an employee id that is not an employee of the company (`REFERENCE_NOT_FOUND` on `employeeId`); an unknown field (`UNKNOWN_FIELD`). `400`, nothing written |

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
  "salaryFrom": null, "paymentMethod": "TRANSFERENCIA",
  "address": "5a avenida 10-20, zona 1", "phone": "22223333", "department": "Operaciones", "section": "Seguridad",
  "licenceNumber": "L-00123", "birthDate": "1990-05-17", "gender": "M", "nationality": "Guatemalteca",
  "overtimeAllowed": false, "productivityAllowed": false, "isrMethod": "AUTOMATICO", "givenNames": "Empleado", "surnames": "Demo Uno",
  "licenceStatus": "SI" }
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
| TC-PRL-003-07 | The payment method (T-PRL P1) | none | A body with no `paymentMethod`; one with `CHEQUE`; one with `EFECTIVO` | `201`, `201`, `400` | `TRANSFERENCIA` by default, then `CHEQUE`; `NOT_ALLOWED_VALUE` on `paymentMethod` | api |
| TC-PRL-003-08 | The frequency `MENSUAL_ANTICIPO` (T-PRL P2) | none | A `SALARIO_FIJO` body with `frequency` `MENSUAL_ANTICIPO`; a `TURNOS` body with it | `201`, `400` | The file opened with the frequency; `NOT_ALLOWED_VALUE` on `frequency`; nothing written by the second | api |
| TC-PRL-003-09 | The advance frequency on screen (T-PRL P2) | Human resources signed in; a demo employee with no file | "Abrir expediente" on turns, then a fixed salary; the frequency's options; the file's edit dialog back to turns | "Mensual con anticipo quincenal" is offered only with a fixed salary and the file shows it | The options of each scheme; the choice let go when the scheme turns | e2e |
| TC-PRL-003-10 | The extra fields (T-PRL P4) | An active employee partner | A body with all eight fields; one with none; one with `birthDate` equal to `hireDate`, 1899-12-31, an `address` of 201 characters, a `phone` with a control character | `201`, `201`, `400` | The first file answers every field; the second has them `null`; `OUT_OF_RANGE` on `birthDate`, `TOO_LONG` on `address`, `INVALID_FORMAT` on `phone`; `audit_event` `payroll_employee.create` carries them | api |
| TC-PRL-003-11 | The database keeps the fields (T-PRL P4) | Owner SQL | Insert a file with `birth_date` after the hire date, an empty `department`, a `nationality` of 61 characters | Refused each | The check's own text | api |
| TC-PRL-003-12 | The contract permissions, the ISR method, the names and the licence status (V338 PRL-0) | An active employee partner | A body with all six; one with none; a lone given name, a lone surname; `licenceStatus` `NO` with a licence number; `isrMethod` `MANUAL`, `licenceStatus` `TAL VEZ`, `overtimeAllowed` `"si"`; a given name of 121 characters | `201`, `201`, then `400` five times | The first file answers every field; the second `false`, `false`, `AUTOMATICO` and no names or status; `REQUIRED` on the missing name; `NOT_ALLOWED_VALUE` on `licenceStatus`; `NOT_ALLOWED_VALUE` on `isrMethod`, `NOT_ALLOWED_VALUE` on `licenceStatus` and `INVALID_FORMAT` on `overtimeAllowed` together; `TOO_LONG` on `givenNames`; only the two files exist; the audit event carries the fields | api |
| TC-PRL-003-13 | The database keeps the V338 fields | Owner SQL | A lone given name, `isr_method` `MANUAL`, `licence_status` `X`, status `NO` with a licence number, a surname with a leading space | Refused each | The checks `payroll_employee_names_ck`, `payroll_employee_isr_method_ck`, `payroll_employee_licence_status_ck`, `payroll_employee_licence_status_number_ck`, `payroll_employee_surnames_ck` | api |
| TC-PRL-003-14 | The migration keeps what existing files pay (V338 PRL-0) | A scratch database before `V20261219000100` holding an active file and a terminated one | Migrate; insert a file naming no new column | Both existing files `true`, `true`, `AUTOMATICO`, version 1; the new file `false`, `false`, `AUTOMATICO` | The terminated file untouched (the guard bars any update, so the default adds the column without a row update); the cross-column checks refuse a lone name and a licence number with the status `NO` | api |

---
