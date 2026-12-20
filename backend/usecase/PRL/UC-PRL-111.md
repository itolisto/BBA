### UC-PRL-111: Confirm the roster and start recording the run ("Confirmar personal e iniciar grabación")

**Goal:** With the three declarations current and nothing pending, a holder of `payroll.employee` confirms the fortnight's roster, which opens the run's steps (from stage 2).

**Description:** V338 HR-2 stage 1 (BR-PRL-076, BR-PRL-075; ASTRA338 L35691-35697, L39076-39099). The body carries the `frequency` and `seen`, the roster fingerprint as UC-PRL-109 gave it (`PRL_CONTROL_CHANGED` when it is not the current one). The confirmation then refuses, in this order, with `PRL_PERSONNEL_NOT_CONFIRMED` and `params.reason` (and `params.kinds`) `DECLARATION_MISSING` (a kind never declared, or no control at all), `DECLARATION_STALE`, or `HR_PENDING` (a movement draft of the frequency, or a `PENDIENTE` file change of an included file). Otherwise it stores who, when and the roster fingerprint on the control (version + 1). A control may be confirmed again after its roster changed (`ROSTER_CHANGED` at the gate): the confirmation is replaced, never withdrawn; confirming a roster already confirmed changes nothing. It needs the fortnight's run still in `BORRADOR` or absent (`PRL_MOVEMENT_PERIOD_CLOSED`, `RUN_PAST_DRAFT`). Confirming does not prepare the run: the gate on the run's steps is stage 2 (`PersonnelControl.requireConfirmed`, which compares the current roster fingerprint with the confirmed one). Answers `200` with UC-PRL-109's control. The person who confirms (and those who declared) are makers of the run (`PersonnelControl.makers`, source `DECLARATION`; BR-PRL-053).

| Field | Value |
|---|---|
| Primary Actor | Human resources (`payroll.employee`) |
| Trigger | "Confirmar personal e iniciar grabación" |

**Preconditions:** Permission `payroll.employee`; the run of the period and frequency has not left `BORRADOR`.

**Postconditions (Success):** `payroll_hr_control` with `confirmed_by`, `confirmed_at` and `roster_fingerprint`, version + 1; an `audit_event` `payroll_hr_control.confirm` (before: whether it was confirmed and its fingerprint; after: period, frequency, the roster fingerprint, the numbers of included and excluded files).

**Entities:** `payroll_hr_control`; reads the declarations, the movements and the files.

**Lock order:** the period `FOR SHARE`; the control `FOR UPDATE`.

**Rules:** BR-PRL-076, BR-PRL-075

**Prototype:** V338's `startRoster` (ASTRA338 L35691-35697) and its confirm button (L39076-39099).

**Implementation Status:** Backend implemented 2026-12-20 (V338 HR-2 stage 1). `com.bbacore.payroll.prl.hr`: `PersonnelControlController`, `PersonnelControlService`, `PersonnelControlGate` (`requireConfirmed`, `roster`, `makers`); `PersonnelControlApiTest` TC-PRL-111-01 to -05. The run's steps call the gate in stage 2; the web is stage 3, built 2026-12-20: `payroll/src/control` (`ControlPage`: "Confirmar personal e iniciar grabación" for a holder of `payroll.employee`, sending the roster fingerprint the page read as `seen`; off with its reason in words while the control is not ready or is already confirmed; a refusal names its reason and kinds and reloads the control), e2e TC-PRL-111-11 and -12 in `payroll.control.spec.ts`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/periods/{id}/personnel-control/confirm` with `{ "frequency", "seen" }` |
| 2 | System | Checks `payroll.employee`; reads the body and the period; locks the period `FOR SHARE` and checks the run has not left `BORRADOR`; locks the control `FOR UPDATE` |
| 3 | System | Reads the answers, the movements, the drafts, the pending changes and the roster; checks `seen` is the roster fingerprint; checks the three answers are current and nothing is pending |
| 4 | System | Stores the confirmation; writes the audit event |
| 5 | System | `200` with the control |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.employee` |

**E2: Invalid body** (at Step 2) `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400`: `frequency` or `seen` absent (`REQUIRED`), `seen` not 64 hex characters (`INVALID_FORMAT`), `frequency` unknown or not run on the period's kind (`NOT_ALLOWED_VALUE`), an unknown field (`UNKNOWN_FIELD`) |

**E3: Not found** (at Step 2) `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404` for a period that is not the company's, another tenant's included |

**E4: The run has left `BORRADOR`** (at Step 2) `PRL_MOVEMENT_PERIOD_CLOSED` (BR-PRL-076)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409`, `params.reason` `RUN_PAST_DRAFT` |

**E5: The roster changed** (at Step 3) `PRL_CONTROL_CHANGED` (BR-PRL-076)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `seen` is not the current roster fingerprint: `409` (no `params`); nothing is written |

**E6: The control is not ready** (at Step 3) `PRL_PERSONNEL_NOT_CONFIRMED` (BR-PRL-076)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409`, `params.reason` `DECLARATION_MISSING`, `DECLARATION_STALE` or `HR_PENDING` in that order, `params.kinds` the kinds concerned (the kinds with a draft for `HR_PENDING`; empty when only a file change is pending) |

#### Alternative Flows

**A1: Confirmed again after a change** (at Step 4): the roster changed after the confirmation (the gate said `ROSTER_CHANGED`), the declarations were made current again, and the new confirmation replaces the old one on the new fingerprint.

**A2: Already confirmed on this roster** (at Step 4): `200` with the control, nothing written.

#### API Endpoint

`POST /api/v1/payroll/periods/{id}/personnel-control/confirm`: synchronous. No `If-Match` and no `Idempotency-Key` (`seen` is the token; A2 makes a repeat harmless). Body `{ "frequency": "QUINCENAL", "seen": "<64 hex>" }`; the answer is UC-PRL-109's.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `PRL_MOVEMENT_PERIOD_CLOSED` (409), `PRL_CONTROL_CHANGED` (409), `PRL_PERSONNEL_NOT_CONFIRMED` (409).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-111-01 | Confirm | The three declared, no draft, no pending change | Confirm on the roster fingerprint | `200` | `confirmation` with the caller, the time and the fingerprint, `current` true; `ready` true; `gate.reason` null; the control's version + 1; `audit_event` `payroll_hr_control.confirm`; the seam's `requireConfirmed` passes; confirming again changes nothing (A2) | api |
| TC-PRL-111-02 | Not ready | A control with `ALTA` never declared; with `BAJA` stale; with a Baja draft; with a `PENDIENTE` file change of an included file | Confirm each | `409` each | `PRL_PERSONNEL_NOT_CONFIRMED` with `DECLARATION_MISSING` and `kinds` `["ALTA"]` (also with no control at all); `DECLARATION_STALE`; `HR_PENDING` with `kinds` `["BAJA"]`; `HR_PENDING` with no kinds; nothing stored | api |
| TC-PRL-111-03 | The gate follows the roster | A confirmed control | Read the gate; record a movement; read; declare again; read; confirm again | `200` | `gate.reason` null; then `DECLARATION_STALE`; then (declared) `ROSTER_CHANGED`; after the second confirmation null again, `confirmation.current` true; the seam's `requireConfirmed` answers `PRL_PERSONNEL_NOT_CONFIRMED` with `ROSTER_CHANGED` in between; a ready but never confirmed control answers `NOT_CONFIRMED` | api |
| TC-PRL-111-04 | The roster changed under the client; the run past `BORRADOR` | A ready control | Confirm with an old `seen`; with the run `EN_REVISION` | `409`; `409` | `PRL_CONTROL_CHANGED` with no `params`; `PRL_MOVEMENT_PERIOD_CLOSED` `RUN_PAST_DRAFT`; nothing stored | api |
| TC-PRL-111-05 | Refusals and the makers | A reader; a declarant and a confirmer; a recorder of a movement; a period of company B | Confirm as the reader; no body; `seen` short; the foreign period; then the seam's `makers` | `403`; `400`; `400`; `404` | `AUTH_FORBIDDEN`; `VALIDATION_FAILED`; `RESOURCE_NOT_FOUND`; `makers` lists the recorder with source `MOVEMENT` and the declarants of the latest answers and the confirmer with source `DECLARATION`, a superseded answer's author excluded | api |
| TC-PRL-111-11 | Confirm on screen | The three declared "No", nothing pending | "Confirmar personal e iniciar grabación"; then a Baja recorded and the page reloaded | The page | The state is "Personal confirmado por" and the button is off ("ya está confirmado"); the API says `confirmation.current` and no gate reason; after the Baja the state is `CHANGED` and the `BAJA` answer `Desactualizado` | e2e |
| TC-PRL-111-12 | The confirmation refused, with its reason | The control ready and open on screen; a Baja draft saved over the API meanwhile | "Confirmar personal e iniciar grabación" | The page | The notice names the pending drafts and the kind (`HR_PENDING`, `BAJA`); the draft is listed among what blocks; the button is off with the reason; nothing stored | e2e |
