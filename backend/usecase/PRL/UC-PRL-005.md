### UC-PRL-005: See a labour file

**Goal:** Human resources and the approvers see one file whole: its data, salary history, post (20b), vacation balance.

**Description:** Slice 20a. The file with the employee partner's `EMP-` code, name and status; `salaries`, every row newest first (with who set it and why); `salaryInForce` today; `vacation`: days earned (15 per completed year of service from `hireDate`, BR-PRL-011, in thousandths), days taken (the `VACACION_DIAS` novedades of the file, from 20c) and the balance; from 20b `postAssignments` (slice 20f's store deductions were removed by V270 slice A3). A path id that is not a file of the company answers `404`.

**Revision, T-PRL P3 (N-37, N-38, N-40, R-43; built 2026-12-15).** The file also answers what the tabs "Cambios de pago", "Préstamos" and "Documentos" need: `pendingChange` (the one `PENDIENTE` pay change, UC-PRL-051's shape, or `null`: the previous value is still the one paid, BR-PRL-042); `concepts`, the concepts and the opt-in in force today (`kind`, `amount` or `optIn`, `validFrom`, `changeId`; those the last approved change ended are absent, BR-PRL-043, BR-PRL-045); `loans`, the file's loans (UC-PRL-055's items, BR-PRL-046); and `pendingDocuments`, the count of its `PENDIENTE` staff documents (the list is UC-PRL-057 with `employeeId`, BR-PRL-047). Each row of `salaries` gains `changeId` (null for the opening salary): `setBy` is the approver of its change, who differs from the proposer. A run's submission is refused while the change or a document is pending (UC-PRL-021), so the page shows both so that human resources can chase them.

**Revision, T-PRL P4 (N-44, N-41, R-47; built 2026-12-15).** The file also answers `address` (1 to 200 characters), `phone` (1 to 30), `department` and `section` (1 to 80 each: texts, not dimensions, provisional), `licenceNumber` (1 to 30), `birthDate` (an ISO date from 1900-01-01 and before `hireDate`), `gender` (1 to 20 characters) and `nationality` (1 to 60) (the eight fields of UC-PRL-003, each `null` while empty) and `benefits`, the link to the file's accounts: `href` (UC-PRL-060's endpoint) with `pendingOpenings` and `pendingApplications`, the counts of the file's `PENDIENTE` openings and applications, as `pendingDocuments` does for the documents. **`vacation` is restated under BR-PRL-049** (provisional on open conflict #40; BR-PRL-011's text is unchanged): `earned` is the days accrued over the file's vacation cycles, 1.25 for each full month of each cycle up to 15 per cycle (in a cycle with an approved opening, only the months after the day the opening was recorded: user, 2026-12-18), plus the days of the approved openings; `taken` the days charged (the `VACACION` lines of the closed runs and the `VACACION_DIAS` novedades not yet in one); `balance` their difference, in thousandths. It is the sum of UC-PRL-060's `days` over the cycles at today.

**Revision, V338 PRL-0 (V338:Q6; built 2026-12-19; BR-PRL-070).** The file also answers `overtimeAllowed` and `productivityAllowed` (booleans: the contract permissions; `true` for every file that existed before V338), `isrMethod` (`AUTOMATICO` or `OPERADOR`), `givenNames` and `surnames` (`null` while empty, both or neither) and `licenceStatus` (`SI`, `NO` or `null`).

| Field | Value |
|---|---|
| Primary Actor | Payroll reader (`payroll.read`) |
| Trigger | Opens a file from "Expedientes" |

**Preconditions:** Permission `payroll.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-PRL-019, BR-PRL-011, BR-PRL-042, BR-PRL-043, BR-PRL-046, BR-PRL-047, BR-PRL-049, BR-PRL-048, BR-PRL-070

**Implementation Status:** Revised, backend built 2026-12-15 (T-PRL P3 code stage; web built 2026-12-15, T-PRL P3 web stage: the tabs "Cambios de pago", "Préstamos" and "Documentos" of `files/file-page.ts`; `LabourFileService.responseOf` reads `pendingChange`, `concepts`, `loans`, `pendingDocuments` and `changeId` on each salary; TC-PRL-005-04 and TC-PRL-005-05 (the database keeps salaries, moved from TC-PRL-007-04) in `PayChangeApiTest` and `LabourFileApiTest`); as built before it: built (backend and web, slice 20a, 2026-12-11).

**Implementation Status (T-PRL P4):** Built 2026-12-15 (T-PRL P4 stage 2, backend; web built the same day against hand-written models until the snapshot is regenerated, e2e specs written, run green with the whole suite on 2026-12-18 (releases 0.231.9 and 0.231.10)): the extra fields, `benefits` (`href` and the two pending counts) and the vacation block under BR-PRL-049 (`VacationDays.kt`; TC-PRL-005-06 and -07 in `LabourFileApiTest`, tests written, run green by `scripts/verify.sh` on 2026-12-18 (releases 0.231.9 and 0.231.10)). TC-PRL-005-01 changed: its `vacation.earned` of 15 000 becomes 22 500 under the accrual (a full first cycle and six months of the second).

**Implementation Status (V338 PRL-0):** Built 2026-12-19 (backend; the web shows them with the file page, not yet): `LabourFileService.responseOf`; TC-PRL-005-08 in `LabourFileApiTest`, run green 2026-12-19.

**Implementation Status (V338 HR-1 stage 3):** Revised 2026-12-19: the file's page has no termination button (UC-PRL-009 is retired); its status tag shows `ALTA_REGISTRADA` and `ALTA_RETIRADA` too. A `BAJA` file shows its date and reason as before; the Baja comes from UC-PRL-022.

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
  "address": "5a avenida 10-20, zona 1", "phone": "22223333", "department": "Operaciones", "section": "Seguridad", "licenceNumber": "L-00123",
  "birthDate": "1990-05-17", "gender": "M", "nationality": "Guatemalteca",
  "overtimeAllowed": false, "productivityAllowed": false, "isrMethod": "AUTOMATICO", "givenNames": "Empleado", "surnames": "Demo Uno",
  "licenceStatus": "SI",
  "benefits": { "href": "/api/v1/payroll/employees/0193…/benefits", "pendingOpenings": 0, "pendingApplications": 1 },
  "pendingChange": null, "concepts": [ { "kind": "COMISION", "amount": 150000, "validFrom": "2027-02-01", "changeId": "0193…" } ],
  "loans": [], "pendingDocuments": 0,
  "version": 1, "createdAt": "…", "createdBy": "0193…", "updatedAt": "…", "updatedBy": "0193…" }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-005-01 | A file with two salaries and a year of service | A file hired 2025-01-01 with its salary from 2026-01-01, a raise from 2026-06-01; the clock at 2026-07-01 | GET | `200` | `salaries` newest first; `salaryInForce` the raise; `vacation.earned` 15 000 (T-PRL P4: 22 500 under BR-PRL-049, a full first cycle and six months of the second) | api |
| TC-PRL-005-02 | Another tenant's file, and a bad id | A file of company B | Company A GETs it; GETs `abc` | `404` twice | `RESOURCE_NOT_FOUND` | api |
| TC-PRL-005-03 | No permission | A user with `payroll.validate` alone | GET | `403` | Salaries are `payroll.read`'s (BR-PRL-019) | api |
| TC-PRL-005-04 | The pending change, the concepts and the documents (T-PRL P3) | A file with a pending salary change, a commission in force, an ended fee, a loan and two pending documents | GET | `200` | `pendingChange` the pending one; `concepts` holds the commission and not the fee; `loans` the loan; `pendingDocuments` 2; the raise's row of `salaries` has its `changeId` | api |
| TC-PRL-005-05 | The database keeps salaries | A file with its opening salary | The application role updates and deletes it; the owner role updates and deletes it | Refused each | `permission denied`; the table is append-only (moved from TC-PRL-007-04) | api |
| TC-PRL-005-06 | The extra fields and the benefits link (T-PRL P4) | A file with all eight fields, a pending opening and two pending applications; a file with none | GET each | `200` | The values and `null`s; `benefits.pendingOpenings` 1 and `pendingApplications` 2; `href` is UC-PRL-060's | api |
| TC-PRL-005-07 | The vacation accrual (T-PRL P4) | A file hired 2026-03-15, the clock at 2026-09-14 (five full months), two days taken in a closed run, one recorded in an open period, an approved opening of 4.5 days | GET | `200` | `earned` 10 750 (6 250 accrued + 4 500 opening), `taken` 3 000, `balance` 7 750; the day before the sixth month adds nothing | api |
| TC-PRL-005-08 | The V338 fields (PRL-0) | A file opened with the six fields; a file opened with none | GET each | `200` | The values; `false`, `false`, `AUTOMATICO` and no names or licence status on the second | api |

---
