### UC-PRL-056: Record a staff document

**Goal:** Human resources record a contract, a paid leave, an unpaid absence or a suspension in an employee's file, to be approved by another person.

**Description:** T-PRL P3 (N-40, R-37; built 2026-12-15). The body names the `kind` (`CONTRATO`, `PERMISO_CON_GOCE`, `AUSENCIA_SIN_GOCE`, `SUSPENSION`), `dateFrom` and `dateTo` (ISO dates; `dateTo` may be omitted only for a `CONTRATO`, and the span is at most 366 days) and a `reference` (3 to 60 characters: the paper's number or a short note). The `days` are the calendar days of the span, `(dateTo - dateFrom + 1)` in thousandths, computed by the server and never typed (BR-PRL-047; V270's typed salary cut is left out, R-37, so no amount is kept): a `CONTRATO` and a `PERMISO_CON_GOCE` are records only, and the days of an `AUSENCIA_SIN_GOCE` or a `SUSPENSION` are what the run adds to the period's `AUSENCIA_DIAS` (UC-PRL-017) once the document is approved, valued at the monthly salary ÷ 30 × days (BR-PRL-005 stands). The document starts `PENDIENTE`, with `recorded_by` the caller. There is no approval round: payroll's own check is that the person who approves or rejects it (`resolved_by`) differs from the recorder, which the database proves (BR-PRL-047). A pending document that overlaps a period stops the run of that period from being submitted (UC-PRL-021, E5), so a document is decided before the run goes to review. The file is not changed (its version stays).

| Field | Value |
|---|---|
| Primary Actor | Human resources (`payroll.employee`) |
| Trigger | "Registrar documento" on the file's tab "Documentos" |

**Preconditions:** Permission `payroll.employee`; an `ACTIVO` file.

**Postconditions (Success):** A `payroll_staff_document` `PENDIENTE`; an `audit_event` `payroll_staff_document.record` with the kind, the dates and the days.

**Entities:** `payroll_staff_document` (new, T-PRL P3): `payroll_employee_id`, `kind`, `date_from`, `date_to`, `days` (thousandths), `reference`, `status` (`PENDIENTE`, `APROBADO`, `RECHAZADO`), `recorded_by`, `resolved_by`, `resolved_at`, `reject_reason`; a check that `resolved_by` differs from `recorded_by`; a document of an absence kind does not overlap another live (`PENDIENTE` or `APROBADO`) one of the same employee and kind.

**Rules:** BR-PRL-047, BR-PRL-005, BR-PRL-019

**Revision (V338 HR-3 stage B, 2026-12-19):** a `SUSPENSION` is no longer recorded here: V338 registers it with the run (BR-PRL-047, revised), so the body's `kind` `SUSPENSION` answers `400 VALIDATION_FAILED` with `NOT_ALLOWED_VALUE` (the allowed kinds listed in `params.allowed`) and the database guard refuses an insert of that kind. Rows that already hold it stay readable and decidable. The refusal is the whole behaviour of the route: the application answers it (`400`, not `422`, the generic field error) and the database guard refuses the insert too (`V20261219046100`), so HR-1 stage 2 changed neither. The suspension is recorded by UC-PRL-103.

**Revision (V338 HR-1 stage 2, 2026-12-19; BR-PRL-073):** the body of an `AUSENCIA_SIN_GOCE` takes `salaryAdjustment` (the backed adjustment, integer cents, 0 to the monthly salary in force on the day of recording, `OUT_OF_RANGE` with `params.max` above it; any other kind answers `UNKNOWN_FIELD`), kept in `payroll_staff_document.salary_adjustment` and in the audit event; UC-PRL-123 applies the same bound when a returned document is corrected. The run's prorated deduction of it is the run's (BR-PRL-073).

**Prototype:** V270's staff documents (the register's N-40): ours keeps the days and drops the typed cut (R-37).

**Implementation Status:** Backend built 2026-12-15 (T-PRL P3 code stage; web built 2026-12-15, T-PRL P3 web stage: `changes/document-dialog.ts`; e2e TC-PRL-056-06). `StaffDocumentController.record`, `StaffDocumentService.record`; `PayChangeApiTest` TC-PRL-056-01 to -05; V338 HR-1 stage 2: TC-PRL-056-06 (the refusal of `SUSPENSION`, HR-3) and TC-PRL-056-07 (the adjustment and its bound), migration `V20261219060400` (the INSERT grant on `salary_adjustment`). A `CONTRATO` with no `dateTo` is stored with `date_to` = `date_from` and `days` 1 000 (the table needs both). The database also refuses an overlapping live absence of the same file (guard added to the migration).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/employees/{id}/staff-documents` with `Idempotency-Key` and the body |
| 2 | System | Locks the file; checks it `ACTIVO` |
| 3 | System | Validates the body; computes the days; checks no live document of the kind overlaps |
| 4 | System | Inserts the document `PENDIENTE`; writes the audit event |
| 5 | System | `201` with the document |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.employee` |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-PRL-047)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A field missing (`REQUIRED`: `kind`, `dateFrom`, `reference`, and `dateTo` unless the kind is `CONTRATO`); an unknown `kind` (`NOT_ALLOWED_VALUE`); a date that is not ISO (`INVALID_FORMAT`); `dateTo` before `dateFrom`, a span over 366 days or a `dateFrom` before the hire date for an absence kind (`OUT_OF_RANGE`); a `reference` too short or too long; a field the endpoint does not take, `days` included (`UNKNOWN_FIELD`); a span that overlaps a live document of the same absence kind (`NOT_UNIQUE` on `dateFrom`). `400` |

**E3: File ended** (at Step 2) `PRL_EMPLOYEE_NOT_ACTIVE` (BR-PRL-019)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409`, `params.status` `BAJA` |

**E4: Not found, idempotency** (at Steps 1, 2) `RESOURCE_NOT_FOUND`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404` (another tenant's file included); `422`; `409`, as `API_CONVENTIONS.md`, section 8 |

#### Alternative Flows

**A1: The same request again** (at Step 1): the stored answer and no second document.

**A2: A document over several periods** (at Step 3): one document may overlap two periods (a suspension from the 28th to the 3rd); the run of each period adds only the days inside it (UC-PRL-017), and the document is approved or rejected whole.

#### API Endpoint

`POST /api/v1/payroll/employees/{id}/staff-documents`: synchronous. **`Idempotency-Key` required.** No `If-Match`: the file's version does not move.

```json
{ "kind": "SUSPENSION", "dateFrom": "2027-02-08", "dateTo": "2027-02-10", "reference": "Acta de suspensión 12-2027" }
```

```json
{ "id": "0193…", "employeeId": "0193…", "kind": "SUSPENSION", "dateFrom": "2027-02-08", "dateTo": "2027-02-10", "days": 3000,
  "reference": "Acta de suspensión 12-2027", "status": "PENDIENTE", "recordedBy": "0193…", "recordedAt": "2027-02-11T15:00:00Z",
  "resolvedBy": null, "resolvedAt": null, "rejectReason": null, "version": 1 }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `PRL_EMPLOYEE_NOT_ACTIVE` (409), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-056-01 | Each kind | An active file | One document of each kind | `201` four times | `PENDIENTE`, `days` the calendar days of the span in thousandths (3 000 for three days), 0 for a contract with no end; `recordedBy` the caller; `audit_event` `payroll_staff_document.record`; the file's version unchanged | api |
| TC-PRL-056-02 | Refused bodies | A file hired 2027-01-10 with a suspension 2027-02-08 to 2027-02-10 live | `dateTo` before `dateFrom`; a span of 400 days; a start before the hire; an overlapping suspension; `days` in the body; no `reference` | `400` each | `OUT_OF_RANGE`, `OUT_OF_RANGE`, `OUT_OF_RANGE`, `NOT_UNIQUE`, `UNKNOWN_FIELD`, `REQUIRED` | api |
| TC-PRL-056-03 | Ended file, replay | A `BAJA` file; the same key twice | Record each | `409`; the replay `201` with the same document | `PRL_EMPLOYEE_NOT_ACTIVE`; one document | api |
| TC-PRL-056-04 | No permission, another tenant | A user with `payroll.read` only; a file of company B | Record each | `403`, `404` | `params.permission` `payroll.employee` | api |
| TC-PRL-056-05 | The database's shape | The owner role | A document resolved by its recorder; a `days` that disagrees with its span; a second overlapping live suspension | Refused with the guard's own text | The checks of `payroll_staff_document` | api |
| TC-PRL-056-06 | On screen | Human resources signed in; a demo file | "Documentos", "Registrar documento", an absence, "Guardar" | The document "Pendiente" in the tab | | e2e |
| TC-PRL-056-07 | The backed adjustment | An active file | An `AUSENCIA_SIN_GOCE` with an adjustment equal to the salary, one above it, -1 and 1.5; a permit with an adjustment; a returned document corrected above the salary | `201`; `400` four times; `400` | the adjustment stored and answered; `OUT_OF_RANGE` with `params.max`, `INVALID_FORMAT`, `UNKNOWN_FIELD`; the correction refused too | api |

---
