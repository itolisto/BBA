### UC-PRL-118: Return a file change for correction, with a note

**Goal:** Gerencia sends a pending request back to its proposer with the reason, so it is corrected and sent again.

**Description:** V338 HR-3 stage A (BR-PRL-078, BR-PRL-079; ASTRA338 L34862-34865, L38589, L38858). A holder of `payroll_change.approve` other than the proposer returns a `PENDIENTE` request with a `note` (required, up to 300 characters, refused when it says nothing: BR-PRL-079). The engine rejects the request's `OPEN` round with the same trimmed note as its reason (the proposer is barred, an administrator included) and the request becomes `DEVUELTA` with the decider, the time and the note; the proposer corrects and sends it again through UC-PRL-113 (a new revision, a new round); the request still counts as the scope's open request. Nothing is applied: the file keeps its values.

| Field | Value |
|---|---|
| Primary Actor | Finance manager (Gerencia, `payroll_change.approve`) |
| Trigger | "Devolver" on a pending request |

**Preconditions:** Permission `payroll_change.approve`; the request `PENDIENTE`; the version matches; the decider is not the proposer.

**Postconditions (Success):** The request `DEVUELTA`, its round `REJECTED` with the note; an `audit_event` `payroll_file_change.return`.

**Entities:** `payroll_file_change`.

**Rules:** BR-PRL-078, BR-PRL-079, BR-APR-002

**Prototype:** V338's "Devolver" with a required note (ASTRA338 L38589, L38858).

**Implementation Status:** Backend implemented 2026-12-19 (V338 HR-3 stage A; web built 2026-12-19 (V338 HR-3 stage C)). `FileChangeController.returnChange`, `FileChangeService.returnChange`; `FileChangeApiTest` TC-PRL-118-01 to -03. Web: "Devolver" with a required note; `payroll.changes.spec.ts` TC-PRL-118-01.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/file-changes/{id}/return` with `If-Match` and `{ "note": … }` |
| 2 | System | Validates the note (BR-PRL-079); locks the request; checks `PENDIENTE` and the version |
| 3 | System | Rejects the round with the note (the proposer is barred) |
| 4 | System | Sets `DEVUELTA` with the decider, the time and the note; writes the audit event; `200` with the request |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll_change.approve` |

**E2: Note missing or too long** (at Step 2) `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `note` missing (`REQUIRED`) or over 300 characters or with a control character (`TOO_LONG`, `INVALID_FORMAT`): `400` |

**E3: A note that says nothing** (at Step 2) `PRL_DECISION_NOTE_INVALID` (BR-PRL-079)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Shorter than 3 characters once trimmed, or one of the stock phrases of BR-PRL-079: `422` |

**E4: Not pending** (at Step 2) `PRL_FILE_CHANGE_STATUS_INVALID` (BR-PRL-078)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409`, `params.status` |

**E5: The proposer** (at Step 3) `APR_SEGREGATION_OF_DUTIES` (BR-APR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422`, `params.step` `REJECT`, `params.role` `SUBMITTER`; an administrator included |

**E6: Version conflict, not found** (at Step 2) `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428` with no `If-Match`; `404` for a request that is not the company's, another tenant's included |

#### Alternative Flows

None.

#### API Endpoint

`POST /api/v1/payroll/file-changes/{id}/return`: synchronous. **`If-Match` required.**

```json
{ "note": "Falta el acta de traslado" }
```

The answer is UC-PRL-112's with `status` `DEVUELTA`, `decidedBy`, `decidedAt` and `decisionNote`.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `APR_SEGREGATION_OF_DUTIES` (422), `PRL_FILE_CHANGE_STATUS_INVALID` (409), `PRL_DECISION_NOTE_INVALID` (422).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-118-01 | Return a request | A `PENDIENTE` request | Another holder of `payroll_change.approve` returns it with a note | `200` | `DEVUELTA`, `decisionNote` the trimmed note, `decidedBy` and `decidedAt`; the round `REJECTED` with a `REJECT` step carrying the same note; the file unchanged; `audit_event` `payroll_file_change.return`; the scope still has an open request (UC-PRL-112 E4) | api |
| TC-PRL-118-02 | A note that says nothing | A `PENDIENTE` request | A note of 2 characters; "No procede."; " NO AUTORIZADO "; "Se negó"; "n/a"; no note; 301 characters; a real note | `422` ×5, `400`, `400`, `200` | `PRL_DECISION_NOTE_INVALID` (case, accents and final punctuation ignored); `REQUIRED`; `TOO_LONG`; only the last is applied | api |
| TC-PRL-118-03 | The refusals | A request already decided; the proposer's own request (also by an administrator); a request of company B; a user with `payroll.read` only; a stale version; no `If-Match` | returns each | `409`, `422`, `404`, `403`, `412`, `428` | `PRL_FILE_CHANGE_STATUS_INVALID` with `params.status`; `APR_SEGREGATION_OF_DUTIES` with `params.role` `SUBMITTER`; `RESOURCE_NOT_FOUND`; `params.permission` `payroll_change.approve`; `VERSION_CONFLICT`; `VERSION_REQUIRED`; nothing changed | api |
