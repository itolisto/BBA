### UC-PRL-006: Change a labour file (not its salary)

**Goal:** Human resources correct a file's data.

**Description:** Slice 20a. A merge patch of `employeeCode`, `scheme`, `frequency` (from T-PRL P2 also `MENSUAL_ANTICIPO`, only with the scheme `SALARIO_FIJO`; BR-PRL-021), `position`, `hireDate`, `workCentre`, `activity`, `igssNumber`, `restWeekday`, `branchId`, `costCentreId`, `businessLineId`, `projectId` (`null` clears an optional one), `paymentMethod` (`TRANSFERENCIA` or `CHEQUE`, never `null`; T-PRL P1, R-40, built 2026-12-14: a change applies to the next payment, which reads the method then, and marks the employee changed on the next run, BR-PRL-020) at the version read, only while the file is `ACTIVO`. The salary changes by UC-PRL-007, the end by UC-PRL-009. A change of the work centre or the activity is checked against the salary in force today: below the new minimum it is refused (BR-PRL-020). A `hireDate` after the first salary's `validFrom` is refused (no salary before the hire). From 20d a change marks the employee "changed since the last approved run" on the next run (BR-PRL-020).

**Revision, T-PRL P4 (N-44; built 2026-12-15).** The merge patch also takes `address` (1 to 200 characters), `phone` (1 to 30), `department` and `section` (1 to 80 each: texts, not dimensions, provisional), `licenceNumber` (1 to 30), `birthDate` (an ISO date from 1900-01-01 and before `hireDate`), `gender` (1 to 20 characters) and `nationality` (1 to 60); each a trimmed one-line text with no control character, and each optional: absent or `null` leaves it empty (`null` clears one; the file's other fields are untouched). A `hireDate` that would be on or before the file's `birthDate`, or a `birthDate` on or after the `hireDate`, answers `OUT_OF_RANGE` on the field. Changing only these fields leaves the file's salary and minimum-wage checks alone (BR-PRL-020).

**Revision, V338 PRL-0 (V338:Q6; built 2026-12-19; BR-PRL-070; until HR-3 retires this endpoint).** The patch also takes `overtimeAllowed`, `productivityAllowed`, `isrMethod`, `givenNames`, `surnames` and `licenceStatus` as UC-PRL-003 reads them, so that T-PRL-RUN's tests and the file's dialogs can set them until an authorised file change does. The permissions and the method are never null (`null` is `REQUIRED`); the names clear together (one alone is `REQUIRED` on the other); `licenceStatus` `NO` against a `licenceNumber` the file holds is `NOT_ALLOWED_VALUE` on `licenceStatus`, a number given to a file with the status `NO` on `licenceNumber`. T-PRL-RUN's tests set the flags through a test-support fixture, not through this patch (RECONCILE.md, section 4).

| Field | Value |
|---|---|
| Primary Actor | Human resources (`payroll.employee`) |
| Trigger | "Editar" on the file's page |

**Preconditions:** Permission `payroll.employee`.

**Postconditions (Success):** The file one version up; an `audit_event` `payroll_employee.update` with the fields before and after.

**Rules:** BR-PRL-021, BR-PRL-019, BR-PRL-020, BR-PRL-017, BR-PRL-038, BR-TAX-023, BR-PRL-022 (from 20b), BR-PRL-033, BR-PRL-070

**Implementation Status:** Implemented in slice 20a; T-PRL P1 (2026-12-14) added `paymentMethod` (the patch, the file's shape and the audit before and after; the file's `updated_at` marks the employee changed on the next run). `LabourFileService`; TC-PRL-006-06. Web built (T-PRL P1 stage 3, 2026-12-15): the same select in the edit dialog, sent as a changed field only.

**Implementation Status (T-PRL P2):** The frequency `MENSUAL_ANTICIPO`: backend built 2026-12-14 (web built 2026-12-15, T-PRL P2 stage 3, the edit dialog as UC-PRL-003's; TC-PRL-003-09); `NOT_ALLOWED_VALUE` on `frequency` for a `TURNOS` file, on `scheme` when only the scheme was asked to become `TURNOS`; TC-PRL-006-07. A change of frequency applies to the next run; a file already advanced in a month keeps its live advance, which its settlement still nets (BR-PRL-021).

**Implementation Status (T-PRL P4):** Built 2026-12-15 (T-PRL P4 stage 2, backend; web built the same day against hand-written models until the snapshot is regenerated, e2e specs written, run green with the whole suite on 2026-12-18 (releases 0.231.9 and 0.231.10)): the extra fields (TC-PRL-006-08 in `LabourFileApiTest`, tests written, run green by `scripts/verify.sh` on 2026-12-18 (releases 0.231.9 and 0.231.10)).

**Implementation Status (V338 PRL-0):** Built 2026-12-19 (backend): `LabourFileController.readFields` and `LabourFileService.shapeErrors`; TC-PRL-006-09 in `LabourFileApiTest`, run green 2026-12-19.

**Implementation Status (V338 HR-3 stage C):** Retired in the web 2026-12-19: "Editar" on the file's page no longer sends this patch; it opens the request of UC-PRL-112 (five scopes), approved by another person (UC-PRL-117), and the pay method, the personal, organisation and book fields reach the file only that way. The endpoint stays, with no screen, as the fixture of the backend tests (`FileChangeApiTest`, `LabourFileApiTest`, `PostAssignmentApiTest`, `PayrollAdvanceApiTest`) and of `web/e2e/support/payroll.ts` (`setPaymentMethod`); removing it, with its tests and its row, is a later cleanup (`docs/decisions/lists/v338/T-PRL-HR.md`, build log). The e2e spec of its dialog is replaced by `web/e2e/payroll.files.spec.ts` TC-PRL-112-01.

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
| 1 | System | As UC-PRL-003 E2 for the fields sent; `null` on a required field (`REQUIRED`); `hireDate` after the first salary's date or, from 20b, after the first post assignment's start (`OUT_OF_RANGE`, `max` the earlier); `restWeekday` with `TURNOS` (`NOT_ALLOWED_VALUE`); from 20b, `scheme` other than `TURNOS` while a post assignment is open (`NOT_ALLOWED_VALUE`, BR-PRL-022; the file's guard refuses it too); from P2 `frequency` `MENSUAL_ANTICIPO` with the scheme `TURNOS`, or a `scheme` `TURNOS` given to a file of `MENSUAL_ANTICIPO` (`NOT_ALLOWED_VALUE`). `400` |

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
| TC-PRL-006-06 | The payment method (T-PRL P1) | An active file | `paymentMethod` `CHEQUE`; `null`; `OTRO` | `200`, `400`, `400` | `version` up once, one `audit_event` with before and after; `REQUIRED`; `NOT_ALLOWED_VALUE` | api |
| TC-PRL-006-07 | The frequency `MENSUAL_ANTICIPO` (T-PRL P2) | A `SALARIO_FIJO` file; a `TURNOS` file | `frequency` `MENSUAL_ANTICIPO` on each; then `scheme` `TURNOS` on the first | `200`, `400`, `400` | `version` up once and one `audit_event` with before and after; `NOT_ALLOWED_VALUE` on `frequency`, then on `scheme` | api |
| TC-PRL-006-08 | The extra fields (T-PRL P4) | An active file | Patch `address`, `birthDate`; patch `address` to `null`; patch `hireDate` to a date on or before the `birthDate`; patch `licenceNumber` with 31 characters | `200`, `200`, `400`, `400` | The values answered by the file (UC-PRL-005); `null` clears; `OUT_OF_RANGE` on `hireDate`; `TOO_LONG`; one `audit_event` with before and after; the version up once each | api |
| TC-PRL-006-09 | The V338 fields (PRL-0) | An active file | Patch the flags, the method and the names; the same again; the names to `null`; the flags and the method to `null`; one name alone; `licenceStatus` `NO` against a held number; the status `NO` with the number cleared, then a number | `200`, `200` (no new version), `200`, `400`, `400`, `400`, `200`, `400` | `version` up once by the first; `REQUIRED` on `overtimeAllowed` and `isrMethod`; `REQUIRED` on `surnames`; `NOT_ALLOWED_VALUE` on `licenceStatus`; `NOT_ALLOWED_VALUE` on `licenceNumber` for the last | api |

---
