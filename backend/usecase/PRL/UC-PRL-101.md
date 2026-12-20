### UC-PRL-101: Record a Baja (or save its draft)

**Goal:** Human resources record the termination of an employee's employment in the open fortnight, with its document reference. The Baja is authorised when Gerencia approves the fortnight's run.

**Description:** V338 HR-1 stage 1 (V338:Q6; the days worked are paid, V338:Q10; ASTRA338 L37257-37440, L38610-38612). Replaces UC-PRL-009 ("Dar de baja" on the file), which stage 3 retires with its endpoint (its id never reused). A **Baja** is a personnel movement (kind `BAJA`) over an `ACTIVO` labour file. Stage 1 only registers it: the file stays `ACTIVO` and turns `BAJA` when the run is approved (stage 3), so the run of the fortnight still pays the days worked up to the termination date (BR-PRL-074; UC-PRL-017: a `SALARIO_FIJO` file prorated to the date, a guard his validated attendance up to it); no run of a later period takes the person. The body:

| Field | Value |
|---|---|
| `employeeId` | the labour file's id (required, also on a draft) |
| `terminationDate` | ISO date, on or after the file's `hireDate`, inside the open fortnight of the file's frequency (required unless a draft) |
| `reference` | the document that supports the Baja, 3 to 100 characters, one line (required unless a draft) |
| `reason` | optional, up to 200 characters; the file's `termination_reason` takes it, else "Documento <reference>" when authorised |
| `draft` | boolean, default `false` |

The open fortnight is the one of UC-PRL-100 (`MovementWindow`, BR-PRL-071), read with the file's frequency. A **draft** saves `employeeId` and the typed values (bounded) in `draft_data`, takes the number `MOV-YYYY-NNNNNN` and counts as the employee's live movement (one live movement per employee, `BORRADOR` or `REGISTRADA`); it takes no period lock and needs only a file that exists and is `ACTIVO`. A registered Baja inserts the movement `REGISTRADA` with its period, frequency and `effective_from` the termination date.

| Field | Value |
|---|---|
| Primary Actor | Human resources (`payroll.employee`) |
| Trigger | "Registrar baja" on "Bajas" (`/nomina/personal/bajas`, web stage 5), or "Guardar borrador" |

**Preconditions:** Permission `payroll.employee`; an `ACTIVO` file with no live movement.

**Postconditions (Success):** A `payroll_personnel_movement` `BAJA`, `REGISTRADA` (or `BORRADOR`), revision 1, with its number; the file unchanged; an `audit_event` `payroll_movement.create` with the employee, the date, the reference and the reason.

**Entities:** `payroll_personnel_movement`; `payroll_employee` (read and locked).

**Lock order:** the period `FOR SHARE`; the file `FOR UPDATE`; the movement (`backend/CLAUDE.md`, "Lock orders").

**Rules:** BR-PRL-071, BR-PRL-074, BR-PRL-078, BR-PRL-019

**Prototype:** V338's Baja form and its draft (ASTRA338 L37257-37440); one live movement per employee (L37405). V338 drops such a person from that fortnight's run; the user kept ours paying the days worked (V338:Q10, BR-PRL-074), so no conflict is opened.

**Implementation Status:** Backend implemented 2026-12-19 (V338 HR-1 stage 1; stage 3 adds the date floor `LabourFileService.terminationFloor` at record, correction and approval, and the authorisation that ends the file, `MovementAuthorisation`, TC-PRL-101-08 to -10); web built 2026-12-20 (stage 5): "Bajas" (`/nomina/personal/bajas`), `TerminationDialog` (an active file picked by code or name), e2e TC-PRL-101-11. `com.bbacore.payroll.prl.hr`: `MovementController`, `MovementService`, `MovementWindow`; `MovementApiTest` TC-PRL-101-01 to -07.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/movements/terminations` with `Idempotency-Key` and the body |
| 2 | System | Checks `payroll.employee`; reads the body field by field and validates it (a draft: the bounds only, and `employeeId`) |
| 3 | System | Reads the file's frequency; locks the period `FOR SHARE` and reads the open fortnight for `terminationDate`; a draft takes no period lock |
| 4 | System | Locks the file `FOR UPDATE`; checks it `ACTIVO`, the date on or after `hireDate`, and that no live movement of the employee exists |
| 5 | System | Takes the number; inserts the movement `REGISTRADA` (or `BORRADOR`), revision 1; writes the audit event |
| 6 | System | `201` with the movement and `ETag` its version |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.employee` |

**E2: Invalid body** (at Step 2) `VALIDATION_FAILED` (BR-PRL-074)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `employeeId` missing or not a UUID (`REQUIRED`, `INVALID_FORMAT`); outside a draft `terminationDate` or `reference` missing (`REQUIRED`), `terminationDate` not an ISO date (`INVALID_FORMAT`), `reference` outside 3 to 100 characters or with a control character (`TOO_SHORT`, `TOO_LONG`, `INVALID_FORMAT`), `reason` over 200 (`TOO_LONG`); an unknown field (`UNKNOWN_FIELD`). `400` with every `fieldErrors` entry; a file id that is not the company's file (another tenant's included): `REFERENCE_NOT_FOUND` on `employeeId` |

**E3: The file is not `ACTIVO`** (at Step 4) `PRL_EMPLOYEE_NOT_ACTIVE` (BR-PRL-019)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409`, `params.status` the file's status (`ALTA_REGISTRADA`, `BAJA`, `ALTA_RETIRADA`) |

**E4: A live movement exists** (at Step 4) `PRL_MOVEMENT_PENDING` (BR-PRL-071)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The employee has a `BORRADOR` or `REGISTRADA` movement of any kind: `409`, `params.movement` its id |

**E5: The date** (at Steps 3, 4) `PRL_MOVEMENT_DATE_INVALID`, `PRL_MOVEMENT_PERIOD_CLOSED` (BR-PRL-071, BR-PRL-074)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `terminationDate` before the file's `hireDate`: `422` `PRL_MOVEMENT_DATE_INVALID` with `params.min` the hire date and `params.max` the latest end of the open periods. Outside every open period: `PRL_MOVEMENT_DATE_INVALID` with `params.min` and `params.max` the earliest start and the latest end of the open periods; the period of the date past `BORRADOR`: `409` `PRL_MOVEMENT_PERIOD_CLOSED`, `params.reason` `RUN_PAST_DRAFT`; no open period: `NO_PERIOD` (as UC-PRL-100 E5) |

**E6: Idempotency** (at Step 1) `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422`; `409`, as `API_CONVENTIONS.md`, section 8 |

#### Alternative Flows

**A1: The same request again** (at Step 1): the stored answer and no second movement.

**A2: A draft** (at Step 2): `draft: true` saves `employeeId` and the typed values, takes the number and answers `201` `BORRADOR`; the draft is the employee's live movement (E4) until it is completed (UC-PRL-104) or discarded (UC-PRL-105).

#### API Endpoint

`POST /api/v1/payroll/movements/terminations`: synchronous. **`Idempotency-Key` required.** No `If-Match`.

```json
{ "employeeId": "0193…", "terminationDate": "2026-12-18", "reference": "Carta de renuncia 2026-114", "reason": "Renuncia voluntaria", "draft": false }
```

The answer is UC-PRL-100's movement with `kind` `BAJA`, `employeeCode` the file's, `effectiveFrom` the termination date, `reference` and `reason`, and `values` `{ "terminationDate", "reference", "reason" }`.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `PRL_EMPLOYEE_NOT_ACTIVE` (409), `PRL_MOVEMENT_PENDING` (409), `PRL_MOVEMENT_DATE_INVALID` (422), `PRL_MOVEMENT_PERIOD_CLOSED` (409), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-101-01 | Record a Baja | An `ACTIVO` `SALARIO_FIJO` file hired earlier; an open fortnight | A Baja dated inside it with a reference and a reason | `201` | `REGISTRADA`, revision 1, `number` `MOV-YYYY-NNNNNN`, `employeeCode` the file's, `effectiveFrom` the date; the file still `ACTIVO` with no termination date; `audit_event` `payroll_movement.create` | api |
| TC-PRL-101-02 | A draft | An `ACTIVO` file | `draft: true` with `employeeId` only; then a Baja for the same employee | `201`; `409` | `BORRADOR`, a number taken, `employeeId` the file's, no period; the draft counts as the live movement: `PRL_MOVEMENT_PENDING` with `params.movement` the draft's id | api |
| TC-PRL-101-03 | Validation errors | None | No `employeeId`; no `reference`; a reference of 2 and of 101 characters; a `reason` of 201; an unknown field; `terminationDate` "18/12/2026" | `400` each | `REQUIRED`, `REQUIRED`, `TOO_SHORT`, `TOO_LONG`, `TOO_LONG`, `UNKNOWN_FIELD`, `INVALID_FORMAT`; nothing written | api |
| TC-PRL-101-04 | The date rules | A file hired on 2026-12-10; Q1 `BORRADOR`, Q2's run `EN_REVISION`; a date past every period | A date before the hire; a date in Q2; a date past every period; with the fortnight's run past draft; with no period | `422`; `409`; `422`; `409`; `409` | `PRL_MOVEMENT_DATE_INVALID` with `params.min` the hire date; `PRL_MOVEMENT_PERIOD_CLOSED` `RUN_PAST_DRAFT`; `PRL_MOVEMENT_DATE_INVALID` with `min` and `max`; `NO_PERIOD`; nothing written | api |
| TC-PRL-101-05 | Refusals | A `BAJA` file; an `ALTA_REGISTRADA` file; a file of company B; an unknown id | A Baja for each | `409`, `409`, `400`, `400` | `PRL_EMPLOYEE_NOT_ACTIVE` with `params.status` `BAJA`, `ALTA_REGISTRADA`; `REFERENCE_NOT_FOUND` on `employeeId` twice; nothing written | api |
| TC-PRL-101-06 | One live movement per employee | A file with a `REGISTRADA` Baja; a file with a Baja draft | A second Baja for the first; a Baja for the second; after the first Baja is withdrawn (UC-PRL-105), a Baja for the first again | `409`; `409`; `201` | `PRL_MOVEMENT_PENDING` with `params.movement`; a withdrawn movement frees the slot; the database refuses a second live row written by the owner role | api |
| TC-PRL-101-07 | Permissions and replay | A user with `payroll.read` only | The Baja as that user; the same key twice, then with another body | `403`; `201` and the replay `201`; `422` | `params.permission` `payroll.employee`; one movement for the key; `IDEMPOTENCY_KEY_REUSED` | api |
| TC-PRL-101-08 | A file ends only with an authorised Baja on its date | An active file with an authorised Alta | The owner role sets the file `BAJA` with no Baja; with one on another date; with the right one; the authorised Baja alone | Refused by `payroll_employee_guard`; refused; allowed; refused at commit ("the authorised Baja and its file move together") | | api |
| TC-PRL-101-09 | A Baja before the file's latest salary | A file with a salary from 2026-11-20 | A Baja on 2026-11-18; on 2026-11-20 | `422` `PRL_MOVEMENT_DATE_INVALID` with `params.min` 2026-11-20; `201` | The floor is the latest of the hire, the salaries (every kind) and the posts' dates | api |
| TC-PRL-101-10 | A Baja overtaken at the approval | A registered Baja; a salary added after it, dated later | Approve the run | `422` `PRL_MOVEMENT_DATE_INVALID` | The approval rolls back whole (TC-PRL-022-58) | api |
| TC-PRL-101-11 | A Baja on screen | An active file; the open month | "Registrar baja" on "Bajas": the employee, the date, the document | The row | `Registrada` with the date; the file stays `ACTIVO` until the approval | e2e |
