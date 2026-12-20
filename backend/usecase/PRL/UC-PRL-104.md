### UC-PRL-104: Change a movement: complete a draft, or correct a registered one (a new revision)

**Goal:** The recorder finishes a draft, or corrects a movement registered by mistake while the fortnight's run is still a draft.

**Description:** V338 HR-1 stage 1 (V338:Q6; BR-PRL-071, BR-PRL-078; ASTRA338 L37257-37267, L39751-39762). Only the recorder changes a movement (`AUTH_FORBIDDEN`, `params.reason` `NOT_RECORDER`: a provisional call, as UC-PRL-113's proposer). The body is the kind's own, as UC-PRL-100 (an Alta) or UC-PRL-101 (a Baja) takes it, with `draft`; `employeeId` is not accepted on a Baja (its employee is fixed when first saved: discard and record again to change it) and neither is the kind. A suspension's body is UC-PRL-103's, changed from stage 2 (no movement of that kind exists before it). By status:

| The movement is | `draft: true` | `draft: false` |
|---|---|---|
| `BORRADOR` | saved again in place: the same revision 1, `version` + 1, no validation but the bounds, no period lock | **completed**: validated whole and registered as UC-PRL-100 or UC-PRL-101 do (period, partner, file, salary, bonus), its number kept, revision 1, status `REGISTRADA` |
| `REGISTRADA` | `NOT_ALLOWED_VALUE` (a registered movement does not go back to a draft) | **corrected**: validated whole; the previous revision (the movement's values as they were) is kept in `payroll_request_revision` (`subject_kind` `MOVEMENT`, with its revision number), the movement takes revision + 1 |
| `AUTORIZADA`, `RETIRADA`, `DESCARTADA` | refused: `PRL_MOVEMENT_STATUS_INVALID` | refused: `PRL_MOVEMENT_STATUS_INVALID` |

A correction is allowed while the run of the movement's period has not left `BORRADOR` (otherwise `PRL_MOVEMENT_PERIOD_CLOSED`, `RUN_PAST_DRAFT`), and the open fortnight is read again for the new date and frequency (`MovementWindow`, UC-PRL-100): the movement's `period_id` follows. **Correcting an Alta** updates, in this transaction: the file (every field of UC-PRL-100's body, its hire date included, so the file stays hired on the movement's `effective_from`), the `INGRESO` salary row (`valid_from` and `monthly_salary`, allowed only while the file is `ALTA_REGISTRADA`), the `BONO_EXTRA` concept written by the movement (its amount; a bonus added by the correction is inserted, a bonus dropped is set to 0, which ends the concept; its date follows the hire date) and, with `employee.update`, the partner (name, CUI, bank details, through `Employees.updateIdentity` and `setBank`, the verification cleared, BR-SUP-023); a correction that touches the partner's name, CUI or bank details without `employee.update` is `AUTH_FORBIDDEN` with `params.permission` `employee.update`. The checks of UC-PRL-100 run again against the values in force now (the minimum wage, the CUI and IGSS number taken by another file, the employer's IGSS number against the other pending Altas). **Correcting a Baja** changes the date, the reference and the reason, the date checked as UC-PRL-101 does.

| Field | Value |
|---|---|
| Primary Actor | Human resources (`payroll.employee`), the movement's recorder |
| Trigger | "Completar" on a draft, "Corregir" on a registered row |

**Preconditions:** Permission `payroll.employee`; the movement is `BORRADOR` or `REGISTRADA`; the version matches; the recorder is the caller.

**Postconditions (Success):** The movement saved (a draft kept), registered (a draft completed: also as UC-PRL-100 or UC-PRL-101 write) or corrected at revision + 1 with one `payroll_request_revision` row of the previous revision; `audit_event` `payroll_movement.update` (with the fields that changed, the account number masked), and for a completed Alta the file's `payroll_employee.create` and the partner's own event.

**Entities:** `payroll_personnel_movement`; `payroll_request_revision` (kind `MOVEMENT`, written in this transaction; the guard admits it for a `BORRADOR` or `REGISTRADA` movement at that revision); `payroll_employee`, `payroll_salary`, `payroll_pay_concept`, the partner (an Alta).

**Lock order:** the period `FOR SHARE`; for an Alta the advisory lock `payroll.employee-code:<tenant>` (a completion), the partner, the file, the salary and concept rows; for a Baja the file `FOR UPDATE`; then the movement (`backend/CLAUDE.md`, "Lock orders").

**Rules:** BR-PRL-071, BR-PRL-072, BR-PRL-073, BR-PRL-074, BR-PRL-078

**Prototype:** V338's draft completion and the correction of a registered movement before the run leaves draft (ASTRA338 L37257-37267, L39751-39762).

**Implementation Status:** Backend implemented 2026-12-19 (V338 HR-1 stage 1); the authorisation with the run (UC-PRL-022) and the finality of an authorised movement in stage 3; web built 2026-12-20 (stage 5): "Completar" and "Corregir" on the recorder's rows (the Alta in a large dialog with its draft, the others in a medium one), e2e TC-PRL-100-20 and TC-PRL-104-12. `com.bbacore.payroll.prl.hr`: `MovementController`, `HireService`, `MovementService`, `MovementWindow`; `MovementApiTest` TC-PRL-104-01 to -06. Stage 2 (2026-12-19): a suspension's completion and correction (`SuspensionService.update`; its dates, document reference, adjustment, `proofName` and proof; a correction with no `uploadId` keeps the proof, a draft's completion needs one; the replaced proof's object stays attached and its revision names its file id, never its key); `SuspensionApiTest` TC-PRL-104-10, -11.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `PUT /api/v1/payroll/movements/{id}` with `If-Match` and the body |
| 2 | System | Checks `payroll.employee`; reads the movement (404 when not the company's); reads the body for its kind |
| 3 | System | Locks the period `FOR SHARE` (not for a draft kept as a draft) and, by kind, the file or the partner; locks the movement; checks the recorder, the status and the version |
| 4 | System | A draft kept as a draft: bounds the values, saves them in place. Otherwise validates the body whole and reads the open fortnight for the date |
| 5 | System | Registered (a completion): writes what UC-PRL-100 or UC-PRL-101 write. Corrected: writes the previous revision, updates the file, the salary row, the concept and the partner as above, takes revision + 1 |
| 6 | System | Writes the audit event; `200` with the movement and `ETag` its new version |

#### Error Flows

**E1: No permission, not the recorder** (at Steps 2, 3) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.employee`; `employee.update` for a correction of the partner's name, CUI or bank details, `employee.create` or `employee.update` for a completed Alta as UC-PRL-100 E1; for another person's movement `params.reason` `NOT_RECORDER` |

**E2: Invalid body** (at Steps 2, 4) `VALIDATION_FAILED` (BR-PRL-072, BR-PRL-074)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-PRL-100 E2 or UC-PRL-101 E2; `employeeId`, `kind` or any field of the other kind is `UNKNOWN_FIELD`; `draft: true` on a `REGISTRADA` movement is `NOT_ALLOWED_VALUE`. `400` with every `fieldErrors` entry |

**E3: Not a draft or registered movement** (at Step 3) `PRL_MOVEMENT_STATUS_INVALID` (BR-PRL-071)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `AUTORIZADA`, `RETIRADA` or `DESCARTADA`: `409`, `params.status` |

**E4: The fortnight is closed** (at Steps 3, 4) `PRL_MOVEMENT_PERIOD_CLOSED`, `PRL_MOVEMENT_DATE_INVALID` (BR-PRL-071)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The run of the movement's period is past `BORRADOR`: `409`, `params.reason` `RUN_PAST_DRAFT`; the new date outside every open period, or no period open: as UC-PRL-100 E5 |

**E5: Version conflict** (at Step 3) `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412`, `params.current`; no `If-Match`: `428` |

**E6: The checks of the kind** (at Step 4) `PRL_EMPLOYEE_NOT_ACTIVE`, `PRL_HIRE_IDENTITY_TAKEN`, `PRL_EMPLOYER_IGSS_MISMATCH`, `PRL_SALARY_BELOW_MINIMUM`, `PRL_LEGAL_PARAMETER_MISSING`, `PRL_MOVEMENT_PENDING` (BR-PRL-072, BR-PRL-074, BR-PRL-020)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-PRL-100 E3 to E7 and UC-PRL-101 E3 to E5, against the values in force now; nothing is saved and the movement keeps its status and revision |

**E7: Not found** (at Step 2) `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404`: not a movement of the company, another tenant's included |

#### Alternative Flows

**A1: A draft stays a draft** (at Step 4): `draft: true` on a `BORRADOR` movement saves it in place at revision 1 with `version` + 1; no revision row, no period lock.

#### API Endpoint

`PUT /api/v1/payroll/movements/{id}`: synchronous. **`If-Match` required** (the movement's version); no `Idempotency-Key` (the version makes a repeat a `412`).

```json
{ "draft": false, "monthlySalary": 395000, "hireDate": "2026-12-17", "extraBonus": 25000, "…": "the rest of UC-PRL-100's body" }
```

The answer is UC-PRL-100's, at the new `revision` and `version`, with `ETag`.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `PRL_MOVEMENT_STATUS_INVALID` (409), `PRL_MOVEMENT_PERIOD_CLOSED` (409), `PRL_MOVEMENT_DATE_INVALID` (422), `PRL_MOVEMENT_PENDING` (409), `PRL_EMPLOYEE_NOT_ACTIVE` (409), `PRL_HIRE_IDENTITY_TAKEN` (409), `PRL_EMPLOYER_IGSS_MISMATCH` (422), `PRL_SALARY_BELOW_MINIMUM` (422), `PRL_LEGAL_PARAMETER_MISSING` (422).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-104-01 | Complete an Alta draft | An Alta draft (UC-PRL-100 A2) with its typed values; an open fortnight | `PUT` with the whole body and `draft: false` | `200` | `REGISTRADA`, revision 1, the same `id` and `number`; the file `ALTA_REGISTRADA` with a code, the `INGRESO` row, the partner; `audit_event` `payroll_movement.update`; a Baja draft completed the same way keeps its employee | api |
| TC-PRL-104-02 | Save a draft again | A `BORRADOR` movement | `PUT` with `draft: true` and a changed field | `200` | Still `BORRADOR`, `revision` 1, `version` + 1, the values replaced; no revision row, no file, no partner; no period lock taken | api |
| TC-PRL-104-03 | Correct a registered Alta | A `REGISTRADA` Alta with a bonus, the run `BORRADOR`; a holder of `employee.update` | `PUT` with a salary changed; a later hire date inside the fortnight; an earlier one in the other open fortnight; the bonus changed, then dropped; the names and the bank changed; without `employee.update` the same names | `200` each; `403` | `revision` 2, 3, …, each keeping the previous in `payroll_request_revision` (revision 1 holds the first values, the salary included); the file, the `INGRESO` row (`valid_from` and amount), the concept's amount and the movement's `period_id` follow; the partner updated, its bank unverified; the same names without `employee.update`: `params.permission` `employee.update`, nothing changed | api |
| TC-PRL-104-04 | Correct a Baja | A `REGISTRADA` Baja | `PUT` with another date, reference and reason; `employeeId` | `200`; `400` | `revision` 2, the old values in the revision row, `effectiveFrom` moved and checked as UC-PRL-101; `UNKNOWN_FIELD` on `employeeId`; the file unchanged | api |
| TC-PRL-104-05 | Refusals | A movement of another user; a `RETIRADA`, an `AUTORIZADA` and a `DESCARTADA` one; a `REGISTRADA` one whose period's run is `EN_REVISION`; a stale version; none; a movement of company B; a `REGISTRADA` one with `draft: true` | `PUT` each | `403`; `409` three times; `409`; `412`; `428`; `404`; `400` | `NOT_RECORDER`; `PRL_MOVEMENT_STATUS_INVALID` with `params.status`; `PRL_MOVEMENT_PERIOD_CLOSED` `RUN_PAST_DRAFT`; `VERSION_CONFLICT`; `VERSION_REQUIRED`; `RESOURCE_NOT_FOUND`; `NOT_ALLOWED_VALUE` on `draft` | api |
| TC-PRL-104-06 | A refused correction writes nothing | A `REGISTRADA` Alta | A salary below the minimum; an IGSS number held by another file; a hire date outside the fortnight; a bank change by a caller without `employee.update` | `422`; `409`; `422`; `403` | `PRL_SALARY_BELOW_MINIMUM`; `PRL_HIRE_IDENTITY_TAKEN` `igssNumber`; `PRL_MOVEMENT_DATE_INVALID`; `AUTH_FORBIDDEN`; the movement, the file, the salary row and the partner as before, `revision` and `version` unchanged, no revision row, no audit event | api |
| TC-PRL-104-10 | Complete a suspension draft | A suspension draft | `PUT` the dates and reference with no `uploadId`; then with a PNG upload and an adjustment; a draft kept a draft | `400`; `200` | `uploadId` `REQUIRED`; `REGISTRADA`, revision 1, the same number, the period of the dates, the proof's type and the default name `respaldo-<number>.png` | api |
| TC-PRL-104-11 | Correct a suspension | A `REGISTRADA` suspension with a PDF | `PUT` new dates with no `uploadId`; again with a JPEG upload; as another user; a stale version; the period's run `EN_REVISION` | `200`; `200`; `403`; `412`; `409` | revision 2 keeps the proof; revision 3 holds the JPEG; the replaced proof stays `ATTACHED`; two revision rows, whose snapshot names `proofFileId` and never a key; `NOT_RECORDER`; `VERSION_CONFLICT`; `PRL_MOVEMENT_PERIOD_CLOSED` | api |
| TC-PRL-104-12 | A registered Alta corrected on screen | A registered Alta | "Corregir" on its row, change the position, "Guardar corrección" | The row and the detail | Revision 2; the detail shows the new position and keeps the earlier revision with its own value | e2e |
