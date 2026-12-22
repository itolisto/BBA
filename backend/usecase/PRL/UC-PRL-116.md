### UC-PRL-116: See a file change with its revisions

**Goal:** See one request whole: its values, its decision and what each earlier revision said, with the round's steps.

**Description:** V338 HR-3 stage A (BR-PRL-077, BR-PRL-078). The answer is UC-PRL-112's with `revisions` (oldest first: `revision`, the `snapshot` of what that revision asked and how it ended (`before`, `after`, `support`, `status`, `decisionNote`, `decidedBy`, `decidedAt`, `roundId`), the `note` that returned it, `recordedBy`, `recordedAt`) and `rounds` (the approval engine's rounds of the request, newest first, each with its steps). The account number is masked as in UC-PRL-115.

| Field | Value |
|---|---|
| Primary Actor | Human resources, Gerencia, a reader (`payroll.read`) |
| Trigger | A request opened from the list or the file's history |

**Preconditions:** Permission `payroll.read`.

**Postconditions (Success):** None (a read).

**Entities:** `payroll_file_change`, `payroll_request_revision`, the engine's rounds.

**Rules:** BR-PRL-077, BR-PRL-078, BR-AUD-005

**Revision UX-6 (designed 2026-12-21; the user's decision UX-6; BR-AUD-005; backend built 2026-12-21, web adoption pending; provisional on the shape, Claude's recommendation, user pre-authorised 2026-12-21):** each step of a round gives `actor` `{ id, name }` instead of `actorId`; a file-change request (UC-PRL-112 and the others of the family that answer it) gives `proposer` and `decider` `{ id, name }` beside `proposedBy` and `decidedBy`, which stay as ids (as built: the web compares them).

**Prototype:** V338's request history (ASTRA338 L38589).

**Implementation Status:** Backend implemented 2026-12-19 (V338 HR-3 stage A; web built 2026-12-19 (V338 HR-3 stage C)). `FileChangeController.get`, `FileChangeService.get`; `FileChangeApiTest` TC-PRL-116-01, -02. Web: `FileChangeDetail` (values, decision note, revisions). UX-6 (BR-AUD-005, built 2026-12-21; web adoption pending): each step of a round gives `actor` `{ id, name }` in place of `actorId`, and a file change answers `proposer` and `decider` `{ id, name }` beside `proposedBy` and `decidedBy`, which stay as ids (the web compares them); the pay change and the staff document are not changed by this revision; tested in TC-PRL-116-01.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `GET /api/v1/payroll/file-changes/{id}` |
| 2 | System | Reads the request, its revisions and its rounds |
| 3 | System | `200` with the request and `ETag` its version |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.read` |

**E2: Not found** (at Step 2) `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404`: an id that is not a UUID, not a request of the company, another tenant's included |

#### Alternative Flows

None.

#### API Endpoint

`GET /api/v1/payroll/file-changes/{id}`: synchronous; the answer carries `ETag` (the version).

```json
{ "id": "0193…", "number": "FI-2026-000001", "scope": "ORGANIZACION", "status": "PENDIENTE", "revision": 2,
  "before": { "department": "Operaciones" }, "after": { "department": "Seguridad electrónica" },
  "revisions": [ { "revision": 1, "snapshot": { "status": "DEVUELTA", "decisionNote": "Falta el acta de traslado" },
                   "note": "Falta el acta de traslado", "recordedBy": "0193…", "recordedAt": "2026-12-19T16:00:00Z" } ],
  "rounds": [ { "number": 2, "status": "OPEN", "steps": [ { "kind": "SUBMIT", "actorId": "0193…" } ] } ] }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-116-01 | A request with its revisions | A request returned once and corrected | `GET` it | `200` | `revision` 2; one revision with the first values and the note that returned it; two rounds, the first `REJECTED` with its `REJECT` step; `ETag` the version | api |
| TC-PRL-116-02 | Not found, no permission | A request of company B; a user with no payroll permission | `GET` it; a text id; the request as the user | `404`, `404`; `403` | `RESOURCE_NOT_FOUND`; `params.permission` `payroll.read` | api |
