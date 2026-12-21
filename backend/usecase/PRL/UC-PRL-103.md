### UC-PRL-103: Record an IGSS suspension with its proof (or save its draft)

**Goal:** Human resources record that an employee is suspended by the IGSS for a stretch of days, with its document and its proof, so that the fortnight's run treats the person accordingly.

**Description:** V338 HR-1 stage 2 (designed 2026-12-19; V338:Q6, V338:Q7 provisional on Open conflict #48, V338:Q11 for guards; ASTRA338 L37257-37440, L37360, L37365-37373, L38577-38582). Replaces the staff document of kind `SUSPENSION` (UC-PRL-056 no longer takes it: `NOT_ALLOWED_VALUE`; an existing one stays readable and decidable). A **suspension** is a personnel movement (kind `SUSPENSION`) over an `ACTIVO` labour file of any scheme. It takes effect in the fortnight's run at once, with no approval of its own; the run's approval authorises it (stage 3). What the run does with it (a person of any scheme whose suspension is in force on the cut-off date is paid to the day before it begins, and not after, V338:Q7-SUSP, the user's decision of 2026-12-20; a guard's suspended days are absence days, V338:Q11) is BR-PRL-073's, built with the run's slices (the roster of HR-2 and T-PRL-RUN). The body:

| Field | Value |
|---|---|
| `employeeId` | the labour file's id (required, also on a draft) |
| `dateFrom`, `dateTo` | ISO dates, `dateTo` on or after `dateFrom`; the suspension may start before the fortnight and span months, its last day on or after the fortnight's start (required unless a draft) |
| `reference` | the IGSS document, 3 to 100 characters, one line (required unless a draft) |
| `uploadId` | the proof's upload (UC-PRL-102), attached here (required unless a draft) |
| `salaryAdjustment` | the backed salary adjustment, integer cents from 0 up to the monthly salary in force on the business date; absent is 0 ("Ajuste salarial respaldado", ASTRA338 L37360, L38582) |
| `proofName` | the proof's file name, 1 to 100 characters, one line; absent gives `respaldo-<number>` and the type's extension (`.pdf`, `.jpg`, `.png`) (a choice of stage 2: the upload carries no name) |
| `draft` | boolean, default `false` |

The open fortnight is UC-PRL-100's (`MovementWindow`): the movement belongs to the earliest open period of the file's frequency that the suspension overlaps (`dateTo` on or after the period's start and `dateFrom` on or before its end); `effective_from` is `dateFrom` and `effective_to` is `dateTo`. A **draft** saves the typed values in `draft_data`, holds no proof (the file is attached when the draft is completed, so the upload is asked again then) and counts as the employee's live movement. The proof is attached through `FileStorage.attach` in this transaction, with its type read from the stored bytes (BR-PRL-073). The movement keeps the proof's object key in `proof_key` (the register's `t/<tenant>/payroll-suspension-proof/<user>/<fileId>`); no endpoint, audit event, export or log carries it. A draft with an `uploadId` is `NOT_ALLOWED_VALUE` on `uploadId`. The adjustment's bound is the monthly salary in force on the day of recording (the opening salary when none has started yet).

| Field | Value |
|---|---|
| Primary Actor | Human resources (`payroll.employee`) |
| Trigger | "Registrar suspensión" on "Suspensiones del IGSS" (`/nomina/personal/suspensiones`), or "Guardar borrador" |

**Preconditions:** Permission `payroll.employee`; an `ACTIVO` file with no live movement; for a registered suspension, an upload of UC-PRL-102 by the same person.

**Postconditions (Success):** A `payroll_personnel_movement` `SUSPENSION`, `REGISTRADA` (or `BORRADOR`), revision 1, with its number, the four proof columns (`proof_key`, `proof_name`, `proof_mime`, `proof_size`) and `salary_adjustment`; the proof `ATTACHED`; an `audit_event` `payroll_movement.create` with the employee, the dates, the reference, the adjustment and the proof's name, type and size.

**Entities:** `payroll_personnel_movement`; `stored_file`.

**Lock order:** the period `FOR SHARE`; the file `FOR UPDATE`; the upload's rows; the movement.

**Rules:** BR-PRL-071, BR-PRL-073, BR-PRL-078

**Prototype:** V338's suspension form with its dates, reference, proof and backed adjustment (ASTRA338 L37257-37440, L37360, L37365-37373, L38577-38582). The drop from the fortnight (L35604-35605) and the prorated deduction (L34866-34871) are the run's (BR-PRL-073, Open conflict #48).

**Implementation Status:** Backend implemented 2026-12-19 (V338 HR-1 stage 2); the authorisation with the run (UC-PRL-022) and the finality of an authorised movement in stage 3; web built 2026-12-20 (stage 5): "Suspensiones del IGSS" (`/nomina/personal/suspensiones`), `SuspensionDialog` with the proof upload, e2e TC-PRL-103-07. `com.bbacore.payroll.prl.hr`: `MovementController.suspension`, `SuspensionService`, `SuspensionProof`, `MovementWindow.resolve` (the overlap form), `LabourFileService.salaryInForce`; `SuspensionApiTest` TC-PRL-103-01 to -06. **Closed in V338 HR-2 stage 2a (2026-12-20):** what the run does with a registered suspension (the drop of a `SALARIO_FIJO` person in force on the cut-off, a guard's attendance cut to the days outside the suspension, the prorated adjustment) is built: UC-PRL-017, TC-PRL-017-34..38 (BR-PRL-073).

**Implementation Status (V338 wave end, Q4):** Built 2026-12-21 (`track/prl-sec-v338`): the proof's swap window is closed. `SuspensionProofCopier` makes the server-owned copy before the movement's transaction (`MovementController` calls it, then `SuspensionService.record` and `.update` take its result; `SuspensionProofHasher` streams the object through its presigned link, as the association's pagaré does, `PromissoryHasher`); `finish` releases the upload and, unless a movement names it, the copy. An upload is spent from the attach on, whatever the movement answers (the web asks another one after any refusal). TC-PRL-103-09, TC-PRL-103-10; TC-PRL-102-01, 103-01, 104-11 and 105-10 read the upload `RELEASED` and the movement's own object `ATTACHED`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/movements/suspensions` with `Idempotency-Key` and the body |
| 2 | System | Checks `payroll.employee`; reads and validates the body |
| 3 | System | Locks the period `FOR SHARE` and reads the open fortnight for the dates; locks the file `FOR UPDATE`; checks it `ACTIVO` and no live movement |
| 4 | System | Checks the adjustment against the salary in force |
| 5 | System | The proof is the server's own copy of the upload, made **before** the movement's transaction and outside any (BR-PRL-073): a short transaction runs `FileStorage.attach` (reads the upload back, checks its size and type), the object is streamed into a file of the server's, its first bytes are checked again against the declared type, and `FileStorage.put` stores it as the proof's own object under a key no client holds a link for; the client's upload is released afterwards. The movement names the copy, never the upload. A refusal of this step is answered here, at the place the attach was, so the body's own errors still come first |
| 6 | System | Takes the number; inserts the movement `REGISTRADA`; writes the audit event |
| 7 | System | `201` with the movement and `ETag` its version |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.employee` |

**E2: Invalid body** (at Step 2) `VALIDATION_FAILED` (BR-PRL-073)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `employeeId`, and outside a draft `dateFrom`, `dateTo`, `reference` and `uploadId`, missing (`REQUIRED`); a date not ISO (`INVALID_FORMAT`); `dateTo` before `dateFrom` (`OUT_OF_RANGE`); `reference` outside 3 to 100 characters (`TOO_SHORT`, `TOO_LONG`); an unknown field (`UNKNOWN_FIELD`); a file id that is not the company's (`REFERENCE_NOT_FOUND`). `400` |

**E3: Not active, a live movement** (at Step 3) `PRL_EMPLOYEE_NOT_ACTIVE`, `PRL_MOVEMENT_PENDING` (BR-PRL-019, BR-PRL-071)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-PRL-101 E3 and E4: `409` with `params.status`; `409` with `params.movement` |

**E4: The dates** (at Step 3) `PRL_MOVEMENT_DATE_INVALID`, `PRL_MOVEMENT_PERIOD_CLOSED` (BR-PRL-071, BR-PRL-073)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `dateTo` before every open period's start, or `dateFrom` after every open period's end: `422` with `params.min` and `params.max`; the overlapped period's run past `BORRADOR`: `409` `RUN_PAST_DRAFT`; no open period: `NO_PERIOD` (as UC-PRL-100 E5) |

**E5: The adjustment is out of bounds** (at Step 4) `VALIDATION_FAILED` (BR-PRL-073)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `salaryAdjustment` negative or above the monthly salary in force (`OUT_OF_RANGE`), not an integer (`INVALID_FORMAT`): `400` |

**E6: The proof is refused** (at Step 5) `FILE_UPLOAD_NOT_FOUND`, `FILE_NOT_UPLOADED`, `FILE_TOO_LARGE`, `FILE_TYPE_NOT_ALLOWED` (BR-PRL-073, ADR-0019)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The upload is not the person's, expired or already used (`FILE_UPLOAD_NOT_FOUND`), or the bytes were never sent (`FILE_NOT_UPLOADED`): `422`; the stored object over 1 048 576 bytes (`FILE_TOO_LARGE`; the store signs the declared length into the link, so this answers only a file that went around it and UC-PRL-102 already refuses a declared size over the limit), or its bytes are not a PDF, a JPEG or a PNG whatever was declared (`FILE_TYPE_NOT_ALLOWED`): `422`. Nothing is attached; the movement is not written |

**E7: Idempotency** (at Step 1) `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422`; `409`, as `API_CONVENTIONS.md`, section 8 |

#### Alternative Flows

**A1: The same request again** (at Step 1): the stored answer and no second movement.

**A2: A draft** (at Step 2): `draft: true` saves `employeeId` and the typed values, bounded, takes the number and answers `201` `BORRADOR`; it takes no period lock and no proof; it is the employee's live movement until completed (UC-PRL-104) or discarded (UC-PRL-105).

#### API Endpoint

`POST /api/v1/payroll/movements/suspensions`: synchronous. **`Idempotency-Key` required.** No `If-Match`.

```json
{ "employeeId": "0193…", "dateFrom": "2026-12-10", "dateTo": "2027-01-20", "reference": "Constancia IGSS 55-2026",
  "uploadId": "0193…", "salaryAdjustment": 120000, "proofName": "constancia-igss-55.pdf", "draft": false }
```

The answer is UC-PRL-100's movement with `kind` `SUSPENSION`, `effectiveFrom`, `effectiveTo`, `reference`, `salaryAdjustment` and `proof` `{ "name", "mime", "size" }` (never the key), and `values` (`dateFrom`, `dateTo`, `reference`, `salaryAdjustment`, `proofName`).

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `PRL_EMPLOYEE_NOT_ACTIVE` (409), `PRL_MOVEMENT_PENDING` (409), `PRL_MOVEMENT_DATE_INVALID` (422), `PRL_MOVEMENT_PERIOD_CLOSED` (409), `FILE_UPLOAD_NOT_FOUND` (422), `FILE_NOT_UPLOADED` (422), `FILE_TOO_LARGE` (422), `FILE_TYPE_NOT_ALLOWED` (422), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-103-01 | Record a suspension with its proof | An `ACTIVO` file; an open fortnight; an upload of a PDF (UC-PRL-102) | A suspension from before the fortnight to the next month, with an adjustment | `201` | `REGISTRADA`, revision 1, a `MOV` number, `effectiveFrom`, `effectiveTo`, the proof's name, type and size, the adjustment; the file unchanged and `ACTIVO`; the stored file `ATTACHED`; `audit_event` `payroll_movement.create` | api |
| TC-PRL-103-02 | A draft | An `ACTIVO` file | `draft: true` with the employee only | `201` | `BORRADOR`, a number, no proof, no period; the draft is the employee's live movement (`PRL_MOVEMENT_PENDING` on a Baja) | api |
| TC-PRL-103-09 | The proof is the server's copy, out of the client's reach (BR-PRL-073) | A suspension recorded with a PDF; the client still holds its presigned `PUT` | Overwrite the uploaded object through the link; read the proof; correct the suspension with a JPEG and overwrite that upload too | `200` for the writes | The proof's bytes and SHA-256 are the original's; the movement's key is not the upload's; the upload is `RELEASED` and the copy `ATTACHED`; the corrected proof's bytes stand and the replaced copy stays attached with the revision | api |
| TC-PRL-103-10 | A refused record spends its upload and keeps no copy | An open `Q1` and a PDF upload | Record with dates outside the fortnight; record again with the same upload; with another | `422 PRL_MOVEMENT_DATE_INVALID`, `422 FILE_UPLOAD_NOT_FOUND`, `201` | The upload `RELEASED`, no copy attached, no movement; the web asks another upload after any refusal | api |
| TC-PRL-103-03 | The proof is refused | An upload of a text file declared as a PDF; an upload never sent; another user's upload; an unknown upload id; a file of exactly 1 048 576 bytes | Record with each | `422` four times, then `201` | `FILE_TYPE_NOT_ALLOWED`, `FILE_NOT_UPLOADED`, `FILE_UPLOAD_NOT_FOUND` twice; no movement, no number taken, nothing attached; the limit is inclusive (a longer file is refused at the ask, TC-PRL-102-02) | api |
| TC-PRL-103-04 | The dates and the adjustment bound | A file with a salary of 380 000; an open fortnight | `dateTo` before `dateFrom`; both before every open period; an adjustment of 380 001; of 380 000; of -1; a run past draft | `400`; `422`; `400`; `201`; `400`; `409` | `OUT_OF_RANGE` on `dateTo`; `PRL_MOVEMENT_DATE_INVALID` with `params.min`, `params.max`; `OUT_OF_RANGE` on `salaryAdjustment`; the bound is the salary in force, inclusive; `PRL_MOVEMENT_PERIOD_CLOSED` `RUN_PAST_DRAFT` | api |
| TC-PRL-103-05 | Body, permission, replay | A holder of `payroll.employee`; a reader | An empty body with unknown field; a reader; the same key twice; an ended file; a file of another company | `400`; `403`; `201` twice; `409`; `400` | the field errors listed in E2; the same movement; `PRL_EMPLOYEE_NOT_ACTIVE`; `REFERENCE_NOT_FOUND` | api |
| TC-PRL-103-06 | The database | The owner role | An insert of a registered suspension with no end date, proof or adjustment | refused | `payroll_movement_suspension_ck` | api |
| TC-PRL-103-07 | A suspension with its proof on screen | An active file | "Registrar suspensión": the employee, the dates, the document, the adjustment, a small PDF; then the detail and "Descargar constancia" | The row; the proof | `Registrada` with both dates; the detail names the PDF, the download opens and `GET .../proof` answers `200` | e2e |
