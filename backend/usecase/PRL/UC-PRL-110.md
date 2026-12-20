### UC-PRL-110: Declare "Sí" or "No" for a kind of movement, on the fingerprint seen

**Goal:** A holder of `payroll.employee` states, for one kind (`ALTA`, `BAJA`, `SUSPENSION`) of a period and frequency, whether the fortnight has movements of that kind, so the control can be confirmed.

**Description:** V338 HR-2 stage 1 (BR-PRL-076; ASTRA338 L35660-35690). The body carries the `frequency` of the control, the `answer` (`true` "Sí", `false` "No") and `seen`, the kind's fingerprint as UC-PRL-109 gave it. The answer must match the kind's movements: "Sí" needs at least one `REGISTRADA` or `AUTORIZADA` movement of the kind in the control (`NONE_TO_DECLARE`); "No" needs none (`MOVEMENTS_EXIST`) and no movement draft of the kind that concerns the frequency (`DRAFTS_EXIST`). The first declaration of a fortnight creates its control (the period is locked `FOR SHARE`, then the control `FOR UPDATE`). The answer is a new row of `payroll_hr_declaration`, never an update: the old answers stay as the history. A declaration holds only while the kind's movements are exactly as it saw them; a movement recorded, corrected or withdrawn makes it `STALE` and it is declared again (nothing re-declares for the user, which V338 does at L39760). The same answer repeated while it is current changes nothing (no new row, no event). It needs the fortnight's run still in `BORRADOR` or absent (`PRL_MOVEMENT_PERIOD_CLOSED`, `RUN_PAST_DRAFT`, as UC-PRL-100). Answers `200` with UC-PRL-109's control.

| Field | Value |
|---|---|
| Primary Actor | Human resources (`payroll.employee`) |
| Trigger | "Sí" or "No" on a row of the control |

**Preconditions:** Permission `payroll.employee`; the period exists and the frequency runs on its kind; the run of the period and frequency has not left `BORRADOR`.

**Postconditions (Success):** A `payroll_hr_declaration` row (the control created when it was the first); an `audit_event` `payroll_hr_declaration.create` (control, period, frequency, kind, answer, fingerprint, the number of movements; no personal data).

**Entities:** `payroll_hr_control`, `payroll_hr_declaration`.

**Lock order:** the period `FOR SHARE`; the control `FOR UPDATE`; the declaration's insert.

**Rules:** BR-PRL-076

**Prototype:** V338's `recordAnswer` (ASTRA338 L35660-35690).

**Implementation Status:** Backend implemented 2026-12-20 (V338 HR-2 stage 1). `com.bbacore.payroll.prl.hr`: `PersonnelControlController`, `PersonnelControlService`; `PersonnelControlApiTest` TC-PRL-110-01 to -06. The web is stage 3, built 2026-12-20: `payroll/src/control` (`ControlPage`: a "Sí"/"No" choice and "Declarar" on each row for a holder of `payroll.employee`, the PUT carrying the kind's `seen`; `PRL_CONTROL_CHANGED` reloads and says so, `PRL_DECLARATION_INVALID` shows its `params.reason`), e2e TC-PRL-110-11 and -12 in `payroll.control.spec.ts`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `PUT /api/v1/payroll/periods/{id}/personnel-control/declarations/ALTA` with `{ "frequency", "answer", "seen" }` |
| 2 | System | Checks `payroll.employee`; reads the body; reads the period and checks the frequency runs on it; locks the period `FOR SHARE` and checks the run has not left `BORRADOR` |
| 3 | System | Creates the control if none; locks it `FOR UPDATE`; reads the kind's movements and its fingerprint |
| 4 | System | Checks `seen` is that fingerprint; checks the answer against the movements and the drafts |
| 5 | System | Inserts the declaration with the fingerprint and the movement ids; writes the audit event |
| 6 | System | `200` with the control |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.employee` (`payroll.read` alone is refused) |

**E2: Invalid body** (at Step 2) `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400`: `frequency` or `seen` or `answer` absent (`REQUIRED`), `answer` not a boolean or `seen` not 64 hex characters (`INVALID_FORMAT`), `frequency` unknown or not run on the period's kind (`NOT_ALLOWED_VALUE`, `params.allowed`), an unknown field (`UNKNOWN_FIELD`) |

**E3: Not found** (at Step 2) `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404` for a period that is not the company's, another tenant's included, or a `kind` that is none of the three |

**E4: The run has left `BORRADOR`** (at Step 2) `PRL_MOVEMENT_PERIOD_CLOSED` (BR-PRL-076, BR-PRL-071)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409`, `params.reason` `RUN_PAST_DRAFT` |

**E5: The control changed** (at Step 4) `PRL_CONTROL_CHANGED` (BR-PRL-076)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `seen` is not the kind's current fingerprint: `409`, `params.kind`; nothing is written and the control was not created |

**E6: The answer does not match the movements** (at Step 4) `PRL_DECLARATION_INVALID` (BR-PRL-076)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409`, `params.reason` `NONE_TO_DECLARE` ("Sí" with none), `MOVEMENTS_EXIST` ("No" with some), `DRAFTS_EXIST` ("No" with a draft of the kind), and `params.kind`; checked in that order |

#### Alternative Flows

**A1: The same answer again** (at Step 4): the kind's latest answer is current and equals the body's: `200` with the control, no row and no event.

**A2: A stale answer declared again** (at Step 5): the new row follows the old one, which stays in `history`.

#### API Endpoint

`PUT /api/v1/payroll/periods/{id}/personnel-control/declarations/{kind}` (`kind` `ALTA`, `BAJA`, `SUSPENSION`): synchronous. No `If-Match` and no `Idempotency-Key`: `seen` is the concurrency token and a repeat changes nothing (A1). Body `{ "frequency": "QUINCENAL", "answer": false, "seen": "<64 hex>" }`; the answer is UC-PRL-109's.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `PRL_MOVEMENT_PERIOD_CLOSED` (409), `PRL_CONTROL_CHANGED` (409), `PRL_DECLARATION_INVALID` (409).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-110-01 | "No" and "Sí" | A `Q1` period with a registered Baja and no Alta or suspension | "No" for `ALTA` and `SUSPENSION`; "Sí" for `BAJA` | `200` each | The control created once; three rows with the fingerprints and, for `BAJA`, the movement id; `standing` `CURRENT`, `declaredBy` the caller; `audit_event` `payroll_hr_declaration.create` three times, none with a name or a bank figure; the answer lists them in the order of the kinds | api |
| TC-PRL-110-02 | The answer turns stale and is declared again | The three declared | Record an Alta; read; declare "Sí" for `ALTA`; withdraw the Alta; read; declare "No" | `200` each | `ALTA` `STALE` after the record; the second answer is a new row and the first stays in `history`; after the withdrawal the latest "Sí" is `STALE`; the "No" is a third row | api |
| TC-PRL-110-03 | An answer that does not fit | A kind with a registered movement; one with none and an Alta draft (`ALTA`) and a Baja draft of a `MENSUAL` file | "No" with a movement; "Sí" with none; "No" with the draft; "No" for the `QUINCENAL` control with only the `MENSUAL` file's draft | `409`; `409`; `409`; `200` | `MOVEMENTS_EXIST`, `NONE_TO_DECLARE`, `DRAFTS_EXIST` each with `params.kind`; the last holds (the draft concerns another frequency); nothing was written by the refusals | api |
| TC-PRL-110-04 | The control changed under the client | A control; a movement recorded after the client read it | The declaration with the old `seen` | `409` | `PRL_CONTROL_CHANGED` with `params.kind`; no row; a declaration with the new `seen` is accepted | api |
| TC-PRL-110-05 | Refusals | A reader; the run `EN_REVISION`; a period of company B | As the reader; with the run past `BORRADOR`; no body; `answer` `"si"`; `seen` short; `frequency` `MENSUAL` on a `Q1`; kind `CAMBIO`; the foreign period | `403`; `409`; `400`; `400`; `400`; `400`; `404`; `404` | `AUTH_FORBIDDEN`; `PRL_MOVEMENT_PERIOD_CLOSED` `RUN_PAST_DRAFT`; `VALIDATION_FAILED` with `REQUIRED`, `INVALID_FORMAT`, `NOT_ALLOWED_VALUE` and an unknown field; nothing written | api |
| TC-PRL-110-06 | The same answer again | A current "No" | The same body | `200` | No second row, no second event, the same `declaredAt` | api |
| TC-PRL-110-11 | Declare on screen | A `MES` period of July 2026 with a registered Baja | "No" for `ALTA`; "No" then "Sí" for `BAJA`; "No" for `SUSPENSION` | Each row | The first and the last are `Declarado: No` with author and time; "No" for `BAJA` is refused with its reason in words and the row stays `Sin declarar`; "Sí" is `Declarado: Sí`; `3 de 3` current; the confirmation offered | e2e |
| TC-PRL-110-12 | A stale page and a stale answer | The three declared "No", the page open; a Baja recorded over the API | "Sí" for `BAJA` on the open page; then again | The row | The first is refused (`PRL_CONTROL_CHANGED`) and the page says the control changed and reloads: `BAJA` is `Desactualizado (era No)`, the confirmation off saying why; the second is `Declarado: Sí` | e2e |
