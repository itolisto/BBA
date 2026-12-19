### UC-PRL-120: Return a pay change for correction, with a note

**Goal:** Gerencia sends a pending pay change back to its proposer with the reason, so it is corrected and sent again.

**Description:** V338 HR-3 stage B (BR-PRL-042, BR-PRL-078, BR-PRL-079; ASTRA338 L34862-34865, L38589, L38858). A holder of `payroll_change.approve` other than the proposer returns a `PENDIENTE` pay change with a `note` (required, up to 300 characters, refused when it says nothing: BR-PRL-079). The engine rejects the change's `OPEN` round with the same trimmed note as its reason (the proposer is barred, an administrator included) and the change becomes `DEVUELTA` with the decider, the time and the note (in `rejectReason`); the proposer corrects it and sends it again through UC-PRL-121 (a new revision, a new round); the change still counts as the employee's open change (UC-PRL-051 E4). Nothing is applied: the previous value stays the one paid. Lock order as the approval's: the change, its round, the file.

| Field | Value |
|---|---|
| Primary Actor | Finance manager (Gerencia, `payroll_change.approve`) |
| Trigger | "Devolver" on a pending pay change |

**Preconditions:** Permission `payroll_change.approve`; the change `PENDIENTE`; the version matches; the decider is not the proposer.

**Postconditions (Success):** The change `DEVUELTA`, its round `REJECTED` with the note; an `audit_event` `payroll_pay_change.return`.

**Entities:** `payroll_pay_change`.

**Rules:** BR-PRL-042, BR-PRL-078, BR-PRL-079, BR-APR-002

**Prototype:** V338's "Devolver" with a required note (ASTRA338 L38589, L38858).

**Implementation Status:** Backend implemented 2026-12-19 (V338 HR-3 stage B; web built 2026-12-19 (V338 HR-3 stage C)). `PayChangeController.returnChange`, `PayChangeService.decide`; `PayChangeApiTest` TC-PRL-120-01 to -03. Web: "Devolver" on a pending pay change (`PayChangeActions.returnChange`); `payroll.changes.spec.ts` TC-PRL-120-01.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/pay-changes/{id}/return` with `If-Match` and `{ "note": … }` |
| 2 | System | Validates the note (BR-PRL-079); locks the change; checks `PENDIENTE` and the version |
| 3 | System | Rejects the round with the note (the proposer is barred) |
| 4 | System | Sets `DEVUELTA` with the decider, the time and the note; writes the audit event; `200` with the change |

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

**E4: Not pending** (at Step 2) `PRL_CHANGE_STATUS_INVALID` (BR-PRL-078)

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
| 1 | System | `412` with `params.current`; `428` with no `If-Match`; `404` for a change that is not the company's, another tenant's included |

#### Alternative Flows

None.

#### API Endpoint

`POST /api/v1/payroll/pay-changes/{id}/return`: synchronous. **`If-Match` required.**

```json
{ "note": "El monto no coincide con el acuerdo firmado" }
```

The answer is UC-PRL-051's shape with `status` `DEVUELTA`, `resolvedBy`, `resolvedAt` and `rejectReason` (the note).

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `APR_SEGREGATION_OF_DUTIES` (422), `PRL_CHANGE_STATUS_INVALID` (409), `PRL_DECISION_NOTE_INVALID` (422).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-120-01 | Return a change | A `PENDIENTE` raise | Another holder of `payroll_change.approve` returns it with a note | `200` | `DEVUELTA`, `rejectReason` the trimmed note, `resolvedBy` and `resolvedAt`; the round `REJECTED` with a `REJECT` step carrying the same note; no salary row; the employee still has an open change (UC-PRL-051 E4); `audit_event` `payroll_pay_change.return`; the owner role writing `DEVUELTA` over an `OPEN` round is refused by the guard | api |
| TC-PRL-120-02 | A note that says nothing | A `PENDIENTE` change | A note of 2 characters; "No procede."; " NO AUTORIZADO "; "n/a"; no note; 301 characters; a real note | `422` ×4, `400`, `400`, `200` | `PRL_DECISION_NOTE_INVALID` (case, accents and final punctuation ignored); `REQUIRED`; `TOO_LONG`; only the last is applied | api |
| TC-PRL-120-03 | The refusals | A change already decided; the proposer's own change (also by an administrator); a change of company B; a user with `payroll.read` only; a stale version; no `If-Match` | returns each | `409`, `422`, `404`, `403`, `412`, `428` | `PRL_CHANGE_STATUS_INVALID` with `params.status`; `APR_SEGREGATION_OF_DUTIES` with `params.role` `SUBMITTER`; `RESOURCE_NOT_FOUND`; `params.permission` `payroll_change.approve`; `VERSION_CONFLICT`; `VERSION_REQUIRED`; nothing changed | api |

---
