### UC-PRL-105: Withdraw a registered movement with a reason ("Retirada"), or discard a draft

**Goal:** The recorder takes back a movement registered by mistake while the fortnight's run is still a draft, or throws away a draft that will not be completed.

**Description:** V338 HR-1 stage 1 (V338:Q6; BR-PRL-071, BR-PRL-078, BR-PRL-079; ASTRA338 L39751-39762). A `REGISTRADA` movement becomes `RETIRADA`, final, with the recorder's reason (3 to 300 characters, trimmed, one of BR-PRL-079's stock phrases refused: `PRL_DECISION_NOTE_INVALID`); it frees the employee's slot (one live movement per employee), and the movement keeps its number and its revisions. A withdrawn **Alta** turns its file `ALTA_RETIRADA` (the file, the salary row and the bonus stay as history, never deleted; the partner is kept and may be hired again: a new Alta for the same CUI and IGSS number is accepted and reuses the partner, UC-PRL-100 A3), so the person no longer takes part in the run. A withdrawn **Baja** leaves the file `ACTIVO`. A `BORRADOR` movement becomes `DESCARTADA`, final, and needs no reason (one sent is ignored); it keeps its number and frees the employee's slot. Only the recorder withdraws or discards (`AUTH_FORBIDDEN`, `params.reason` `NOT_RECORDER`). A registered movement is withdrawn only while the run of its period has not left `BORRADOR` (`PRL_MOVEMENT_PERIOD_CLOSED`, `RUN_PAST_DRAFT`); an `AUTORIZADA` movement is never undone (a mistaken hire is ended by a Baja).

| Field | Value |
|---|---|
| Primary Actor | Human resources (`payroll.employee`), the movement's recorder |
| Trigger | "Retirar" on a registered row; "Descartar borrador" on a draft |

**Preconditions:** Permission `payroll.employee`; the movement is `BORRADOR` or `REGISTRADA`; the version matches.

**Postconditions (Success):** `RETIRADA` with `withdrawn_by`, `withdrawn_at` and `withdraw_reason` (an Alta's file `ALTA_RETIRADA`), or `DESCARTADA`; an `audit_event` `payroll_movement.withdraw` (with the reason) or `payroll_movement.discard`, and for an Alta the file's `payroll_employee.update` event.

**Entities:** `payroll_personnel_movement`; `payroll_employee` (an Alta's file status).

**Lock order:** the period `FOR SHARE` (a registered movement); the file `FOR UPDATE`; the movement.

**Rules:** BR-PRL-071, BR-PRL-078, BR-PRL-079

**Prototype:** V338's "Retirar" with a reason of three characters or more, and the draft's discard (ASTRA338 L39751-39762, L37257-37267).

**Implementation Status:** Backend implemented 2026-12-19 (V338 HR-1 stage 1); the authorisation with the run (UC-PRL-022) and the finality of an authorised movement in stage 3; web built 2026-12-20 (stage 5): "Retirar" with a reason of 3 to 300 characters and "Descartar" on a draft, e2e TC-PRL-105-11. `com.bbacore.payroll.prl.hr`: `MovementController`, `MovementService`; `MovementApiTest` TC-PRL-105-01 to -04. Stage 2: a suspension is withdrawn and discarded the same way and its proof stays attached; `SuspensionApiTest` TC-PRL-105-10.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/movements/{id}/withdraw` with `If-Match` and, for a registered movement, `{ "reason" }` |
| 2 | System | Checks `payroll.employee`; reads the movement (404 when not the company's); locks the period `FOR SHARE` and the file `FOR UPDATE` for a registered movement; locks the movement; checks the recorder, the status and the version |
| 3 | System | A registered movement: checks the reason and that the run of its period has not left `BORRADOR`; sets `RETIRADA` with the withdrawal stamps; an Alta's file turns `ALTA_RETIRADA`. A draft: sets `DESCARTADA` |
| 4 | System | Writes the audit event; `200` with the movement and `ETag` its version |

#### Error Flows

**E1: No permission, not the recorder** (at Steps 1, 2) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.employee`; or, for another person's movement, `params.reason` `NOT_RECORDER` |

**E2: The reason is missing or too long** (at Step 3) `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A registered movement with no `reason` (`REQUIRED`), over 300 characters or with a control character (`TOO_LONG`, `INVALID_FORMAT`), an unknown field (`UNKNOWN_FIELD`): `400` |

**E3: A reason that says nothing** (at Step 3) `PRL_DECISION_NOTE_INVALID` (BR-PRL-079)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Shorter than 3 characters once trimmed, or one of the stock phrases of BR-PRL-079: `422` |

**E4: Not a draft or registered movement** (at Step 2) `PRL_MOVEMENT_STATUS_INVALID` (BR-PRL-071)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `AUTORIZADA`, `RETIRADA` or `DESCARTADA`: `409`, `params.status` |

**E5: The run has left `BORRADOR`** (at Step 3) `PRL_MOVEMENT_PERIOD_CLOSED` (BR-PRL-071)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409`, `params.reason` `RUN_PAST_DRAFT` |

**E6: Version conflict, not found** (at Step 2) `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428` with no `If-Match`; `404` for a movement that is not the company's, another tenant's included |

#### Alternative Flows

**A1: A draft needs no reason** (at Step 3): a `BORRADOR` movement is discarded with no body; `RETIRADA` is never reached from a draft.

**A2: A withdrawn Alta is hired again** (after Step 3): the file `ALTA_RETIRADA` no longer holds the CUI or the IGSS number (UC-PRL-100 E4), so a new Alta for the same person is accepted, reuses the partner and opens a new file with the next code.

#### API Endpoint

`POST /api/v1/payroll/movements/{id}/withdraw`: synchronous. **`If-Match` required**; no `Idempotency-Key` (the version makes a repeat a `412`/`409`). Body `{ "reason": "Registrada por error: la persona no se presentó" }` for a registered movement; none for a draft.

The answer is UC-PRL-100's movement with `status` `RETIRADA` (`withdrawnBy`, `withdrawnAt`, `withdrawReason`) or `DESCARTADA`.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `PRL_MOVEMENT_STATUS_INVALID` (409), `PRL_MOVEMENT_PERIOD_CLOSED` (409), `PRL_DECISION_NOTE_INVALID` (422).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-105-01 | Withdraw a registered Baja | A `REGISTRADA` Baja, the run `BORRADOR` | Withdraw it with a reason; then a new Baja for the employee | `200`; `201` | `RETIRADA`, `withdrawn_by`, `withdrawn_at`, `withdraw_reason`, version + 1, the file still `ACTIVO`; the slot is free; `audit_event` `payroll_movement.withdraw` with the reason | api |
| TC-PRL-105-02 | Withdraw a registered Alta | A `REGISTRADA` Alta | Withdraw it; record a new Alta for the same CUI and IGSS number | `200`; `201` | The file `ALTA_RETIRADA` with its salary row and bonus kept; the partner kept; the new Alta accepted, reusing the partner (no second `EMP-` number), a new file with the next `EM-` code; the withdrawn file takes no line in a run | api |
| TC-PRL-105-03 | Discard a draft | An Alta draft; a Baja draft | Discard each with no body; then a Baja for the employee of the second | `200`; `201` | `DESCARTADA`, the number kept, version + 1; `audit_event` `payroll_movement.discard`; the employee's slot is free; a second discard answers `409` | api |
| TC-PRL-105-04 | Refusals | A `REGISTRADA` movement; a draft of another user; an `AUTORIZADA`, a `RETIRADA` and a `DESCARTADA` one; a registered one whose run is `EN_REVISION`; a movement of company B | No reason; "ab"; "No procede"; a reason of 301 characters; as the other user; each of the three; the run one; a stale version; no `If-Match`; the company B movement | `400`; `422`; `422`; `400`; `403`; `409`; `409`; `412`; `428`; `404` | `REQUIRED`; `PRL_DECISION_NOTE_INVALID`; `PRL_DECISION_NOTE_INVALID`; `TOO_LONG`; `NOT_RECORDER`; `PRL_MOVEMENT_STATUS_INVALID` with `params.status`; `PRL_MOVEMENT_PERIOD_CLOSED` `RUN_PAST_DRAFT`; `VERSION_CONFLICT`; `VERSION_REQUIRED`; nothing changed | api |
| TC-PRL-105-10 | Withdraw and discard a suspension | A `REGISTRADA` suspension; a suspension draft | Withdraw as another user; as the recorder; download the proof; discard the draft | `403`; `200`; `200`; `200` | `RETIRADA`; the proof still `ATTACHED` and downloadable; `DESCARTADA`; the audit events carry no key | api |
| TC-PRL-105-11 | An Alta withdrawn with a reason on screen | A registered Alta | "Retirar" on its row with a reason | The row; the file | `Retirada` with no actions, the reason in the detail; the file `ALTA_RETIRADA` ("Alta retirada") | e2e |
