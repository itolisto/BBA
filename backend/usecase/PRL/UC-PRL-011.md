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

**Implementation Status (V338 HR-1 stage 3):** Revised 2026-12-19: attendance rows are accepted for an `ALTA_REGISTRADA` guard from its hire date; a withdrawn Alta's file (`ALTA_RETIRADA`) is `UNKNOWN_EMPLOYEE` (`AttendanceService.FileRow.takesAttendance`). TC-PRL-011-05 in `PayrollRunApiTest`.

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
| TC-PRL-011-05 | A registered hire's attendance is taken, a withdrawn one's is not | The same Alta in an open period | An attendance row of the hire before and after the withdrawal | Taken; `UNKNOWN_EMPLOYEE` | | api |

---
