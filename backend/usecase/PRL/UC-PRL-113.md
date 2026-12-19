### UC-PRL-113: Change a file-change request: complete a draft or correct a returned one, and send it

**Goal:** The proposer finishes a draft, or corrects what Gerencia returned, and sends the request again for authorisation.

**Description:** V338 HR-3 stage A (BR-PRL-078; ASTRA338 L38589). The body is UC-PRL-112's, without the scope (a request never changes scope): `before` (the values seen now), `after`, `support`, and `draft`. Only the proposer changes a request (`AUTH_FORBIDDEN`, `params.reason` `NOT_PROPOSER`: a provisional call of stage A). A `BORRADOR` request with `draft: true` is saved in place (same revision, no round); otherwise the request is sent: the previous revision (its values, its support, the note that returned it, who decided and when) is kept in `payroll_request_revision` with its revision number, the request takes the next revision, a new `PAYROLL_FILE_CHANGE` round is opened with the proposer's `SUBMIT` step, and the status is `PENDIENTE` with the decision cleared; the id and the number stay. A returned request cannot be saved as a draft (`draft: true` is `NOT_ALLOWED_VALUE`). Everything UC-PRL-112 checks is checked again against the values in force now, the run lock included.

| Field | Value |
|---|---|
| Primary Actor | Human resources (`payroll.employee`), the request's proposer |
| Trigger | "Enviar" on a draft, or "Corregir y reenviar" on a returned request |

**Preconditions:** Permission `payroll.employee`; the request is `BORRADOR` or `DEVUELTA`; its file is `ACTIVO`; the version matches.

**Postconditions (Success):** The request `PENDIENTE` at revision + 1 with its new `OPEN` round (or the draft saved); one `payroll_request_revision` row of the previous revision; an `audit_event` `payroll_file_change.update` (`.send` when sent).

**Entities:** `payroll_file_change`; `payroll_request_revision` (new, append-only: `subject_kind` `FILE_CHANGE`, `subject_id`, `revision`, `snapshot`, `note`, `recorded_by`, `recorded_at`; HR-3 creates it because it merges before HR-1).

**Rules:** BR-PRL-077, BR-PRL-078, BR-PRL-070, BR-PRL-020

**Prototype:** V338's "Corregir y reenviar" of a returned request (ASTRA338 L38589).

**Implementation Status:** Backend implemented 2026-12-19 (V338 HR-3 stage A; web built 2026-12-19 (V338 HR-3 stage C)). `FileChangeController.update`, `FileChangeService.update`; `FileChangeApiTest` TC-PRL-113-01 to -04. Web: the dialog opens on the returned or draft request (`FileChangeDialog` with `change`), the returned note shown; `payroll.changes.spec.ts` TC-PRL-113-02.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `PUT /api/v1/payroll/file-changes/{id}` with `If-Match` and the body |
| 2 | System | Locks the request, then its file; checks the proposer, the status and the version |
| 3 | System | Validates the body and the values in force as UC-PRL-112 does (steps 3 to 5) |
| 4 | System | A draft kept as a draft: saves it in place. Otherwise: writes the previous revision, opens a new round, updates the request to `PENDIENTE`, revision + 1 |
| 5 | System | Writes the audit event; `200` with the request |

#### Error Flows

**E1: No permission, not the proposer** (at Steps 1, 2) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.employee`; or, for another proposer's request, `params.reason` `NOT_PROPOSER` |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-PRL-077, BR-PRL-070)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-PRL-112 E2; `scope` is `UNKNOWN_FIELD`; `draft: true` on a `DEVUELTA` request is `NOT_ALLOWED_VALUE`. `400` |

**E3: Not a draft or returned request** (at Step 2) `PRL_FILE_CHANGE_STATUS_INVALID` (BR-PRL-078)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409`, `params.status` |

**E4: Version conflict** (at Step 2) `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412`, `params.current`; no `If-Match`: `428` |

**E5: File ended, stale, nothing changes, run locked, below the minimum** (at Step 3) `PRL_EMPLOYEE_NOT_ACTIVE`, `PRL_REQUEST_STALE`, `PRL_FILE_CHANGE_NO_CHANGE`, `PRL_FILE_CHANGE_RUN_LOCKED`, `PRL_SALARY_BELOW_MINIMUM`, `PRL_LEGAL_PARAMETER_MISSING` (BR-PRL-077, BR-PRL-020)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-PRL-112 E3, E5, E6, E7, E8: nothing is saved and the request keeps its status |

**E6: Not found** (at Step 2) `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404` (not a request of the company, another tenant's included) |

#### Alternative Flows

**A1: The draft stays a draft** (at Step 4): `draft: true` on a `BORRADOR` request saves it in place at the same revision; no round, no revision row.

#### API Endpoint

`PUT /api/v1/payroll/file-changes/{id}`: synchronous. **`If-Match` required** (the request's version).

```json
{ "before": { "department": "Operaciones" }, "after": { "department": "Seguridad electrónica" },
  "support": "Traslado autorizado por la gerencia, acta 14", "draft": false }
```

The answer is UC-PRL-112's, at the next `revision`, with the new `roundId`.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `PRL_EMPLOYEE_NOT_ACTIVE` (409), `PRL_FILE_CHANGE_STATUS_INVALID` (409), `PRL_REQUEST_STALE` (409), `PRL_FILE_CHANGE_NO_CHANGE` (422), `PRL_FILE_CHANGE_RUN_LOCKED` (409), `PRL_SALARY_BELOW_MINIMUM` (422), `PRL_LEGAL_PARAMETER_MISSING` (422).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-113-01 | Complete a draft and send it | A `BORRADOR` request | `PUT` with `support` and `draft: false` | `200` | `PENDIENTE`, `revision` 2, the same `id` and `number`, a new `OPEN` round with the proposer's `SUBMIT`; one `payroll_request_revision` row of revision 1; `audit_event` `payroll_file_change.send` | api |
| TC-PRL-113-02 | Correct a returned request | A request returned with a note | `PUT` with the corrected `after` | `200` | `PENDIENTE`, `revision` 3 after a second return, `decisionNote` and `decidedBy` null; round number 2 `OPEN`, the first `REJECTED`; the revision row holds the old values and the note that returned it | api |
| TC-PRL-113-03 | A draft stays a draft; a returned one cannot | A `BORRADOR` request; a `DEVUELTA` one | `draft: true` on each | `200`; `400` | `BORRADOR`, `revision` 1, no round, no revision row, `version` + 1; `NOT_ALLOWED_VALUE` on `draft` | api |
| TC-PRL-113-04 | The refusals | A `PENDIENTE` request; a draft of another user; a returned request whose value was changed since; a draft sent while a run is `EN_REVISION`; a request of company B | `PUT` each; a stale version; none | `409`, `403`, `409`, `409`, `404`; `412`; `428` | `PRL_FILE_CHANGE_STATUS_INVALID` with `params.status`; `NOT_PROPOSER`; `PRL_REQUEST_STALE`; `PRL_FILE_CHANGE_RUN_LOCKED`; `VERSION_CONFLICT`; nothing saved, no round opened | api |
