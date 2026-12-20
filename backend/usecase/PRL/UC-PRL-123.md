### UC-PRL-123: Correct a returned staff document and send it again

**Goal:** The person who recorded a staff document that Gerencia returned corrects it and sends it for a decision again.

**Description:** V338 HR-3 stage B (BR-PRL-047, BR-PRL-078; ASTRA338 L34862-34865). Only the recorder, a holder of `payroll.employee`, corrects a `DEVUELTA` document (another user, an administrator included, gets `AUTH_FORBIDDEN` with `params.reason` `NOT_RECORDER`, so the resolver is never the recorder through any revision). The body carries `dateFrom`, `dateTo` (absent only for a `CONTRATO`) and `reference` as UC-PRL-056, and for an `AUSENCIA_SIN_GOCE` the optional `salaryAdjustment` (cents, 0 to 100 000 000: the backed adjustment of HR-1's rule, whose use belongs to HR-1); the `kind` is fixed (it may not be sent). The days are recomputed from the dates. The file is locked and must be `ACTIVO`; an absence kind may not overlap another live document (`PENDIENTE`, `APROBADO` or `DEVUELTA`) of the file and kind, the document itself excepted; a date before the hire is refused. The revision it leaves (the dates, reference, adjustment, status and the note that returned it) is kept in `payroll_request_revision`; the document becomes `PENDIENTE` at one revision more with its resolution cleared. There is no approval round: the decision is UC-PRL-058 or UC-PRL-059 again, by a holder of `payroll_change.approve` other than the recorder.

| Field | Value |
|---|---|
| Primary Actor | Human resources (`payroll.employee`), the recorder |
| Trigger | "Corregir y enviar" on a returned document |

**Preconditions:** Permission `payroll.employee`; the caller recorded the document; the document `DEVUELTA`; the version matches; the file `ACTIVO`.

**Postconditions (Success):** The document `PENDIENTE` at `revision` + 1; one row of `payroll_request_revision`; an `audit_event` `payroll_staff_document.update`.

**Entities:** `payroll_staff_document` (`revision`, `salary_adjustment`), `payroll_request_revision`.

**Rules:** BR-PRL-047, BR-PRL-078

**Prototype:** V338's return of a staff document for correction (ASTRA338 L34862-34865).

**Implementation Status:** Backend implemented 2026-12-19 (V338 HR-3 stage B; web built 2026-12-19 (V338 HR-3 stage C)). `StaffDocumentController.update`, `StaffDocumentService.correct`; `PayChangeApiTest` TC-PRL-123-01 to -03. Web: "Corregir" on a returned document (`DocumentDialog` with `document`); `payroll.files.spec.ts` TC-PRL-056-06 and TC-PRL-059-05.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `PUT /api/v1/payroll/staff-documents/{id}` with `If-Match` and the body |
| 2 | System | Locks the document; checks the caller is its recorder, the status `DEVUELTA` and the version; locks the file and checks it `ACTIVO` |
| 3 | System | Validates the body; checks the hire date and the overlap; recomputes the days |
| 4 | System | Keeps the revision it leaves; updates the document to `PENDIENTE`, `revision` + 1; writes the audit event; `200` with the document and its `ETag` |

#### Error Flows

**E1: No permission, not the recorder** (at Steps 1, 2) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.employee`; or `params.reason` `NOT_RECORDER` for another user, an administrator included |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-PRL-047)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-PRL-056 E2 (the span, the reference), `kind` or `days` sent (`UNKNOWN_FIELD`), `salaryAdjustment` on another kind (`UNKNOWN_FIELD`) or out of range (`OUT_OF_RANGE`), a date before the hire, an overlap (`NOT_UNIQUE` on `dateFrom`): `400` |

**E3: Not returned** (at Step 2) `PRL_DOCUMENT_STATUS_INVALID` (BR-PRL-078)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409`, `params.status` |

**E4: Version conflict, not found** (at Step 2) `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428`; `404` for a document that is not the company's, another tenant's included |

**E5: File ended** (at Step 2) `PRL_EMPLOYEE_NOT_ACTIVE` (BR-PRL-019)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409`, `params.status` |

#### Alternative Flows

None.

#### API Endpoint

`PUT /api/v1/payroll/staff-documents/{id}`: synchronous. **`If-Match` required.**

```json
{ "dateFrom": "2027-03-08", "dateTo": "2027-03-10", "reference": "Acta 55 corregida", "salaryAdjustment": 120000 }
```

The answer is UC-PRL-056's shape with `status` `PENDIENTE`, `revision`, `salaryAdjustment` and the resolution cleared.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `PRL_DOCUMENT_STATUS_INVALID` (409), `PRL_EMPLOYEE_NOT_ACTIVE` (409).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-123-01 | Correct and send again | An `AUSENCIA_SIN_GOCE` returned with a note | The recorder PUTs corrected dates, reference and a salary adjustment | `200` | `PENDIENTE`, `revision` 2, the days recomputed, `rejectReason` null, `salaryAdjustment` kept; one revision row holds the old dates and the note; returned and corrected again: `revision` 3; another holder of `payroll_change.approve` approves it and the run reads its days | api |
| TC-PRL-123-02 | The refusals | A pending document; a returned one of another recorder (also an administrator); a stale version; no `If-Match`; a document of company B; a user with `payroll.read` only; a file that went to `BAJA` | PUT each | `409`, `403`, `412`, `428`, `404`, `403`, `409` | `PRL_DOCUMENT_STATUS_INVALID` with `params.status`; `params.reason` `NOT_RECORDER`; `VERSION_CONFLICT`; `VERSION_REQUIRED`; `RESOURCE_NOT_FOUND`; `params.permission` `payroll.employee`; `PRL_EMPLOYEE_NOT_ACTIVE`; nothing changed | api |
| TC-PRL-123-03 | The body | A returned absence; a live absence overlapping on another dates | PUT dates overlapping it; a date before the hire; `kind`; `salaryAdjustment` on a `PERMISO_CON_GOCE` and out of range | `400` each | `NOT_UNIQUE`, `OUT_OF_RANGE`, `UNKNOWN_FIELD` ×2, `OUT_OF_RANGE`; the document still `DEVUELTA` at its revision; the owner role writing `PENDIENTE` with no kept revision is refused by the guard | api |

---
