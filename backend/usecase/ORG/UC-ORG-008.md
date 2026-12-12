### UC-ORG-008: Follow a background job

**Goal:** Whoever started a background job follows its state.

**Description:** `API_CONVENTIONS.md`, section 9, built with slice 23d (ADR-0026): any use case that can outlast a request enqueues a job in its own transaction and answers `202` with `Location: /api/v1/jobs/{id}`. The poll answers `{ id, type, status, progress: { done, total }, result, error: { code, params }, createdAt, finishedAt }`. `status` is `QUEUED`, `RUNNING`, `SUCCEEDED` or `FAILED`; a failed job carries the error code its handler raised. Only the person who started the job reads it; any other id, another company's or another person's, answers `404`. The first job type is `COMPANY_EXPORT`. A job a crash left is taken again once its lease (ten minutes without progress) ran out, so a handler must be safe to run twice.

| Field | Value |
|---|---|
| Primary Actor | Any signed-in user, for a job they started |
| Trigger | The web polls the `Location` of a `202` |

**Preconditions:** A session; the job was started by this person.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-ORG-004

**Prototype:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/jobs/{id}` |
| 2 | System | Reads the job of the company made by this person |
| 3 | System | Answers `200` with its state |

#### Error Flows

**E1: Not found** (at Step 2) [api] `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown id, another company's, another person's or not a UUID: `404` |

#### Alternative Flows

None.

#### API Endpoint

`GET /api/v1/jobs/{id}`: any session (the job's creator).

**Error codes:** `RESOURCE_NOT_FOUND` (404), `AUTH_UNAUTHENTICATED` (401)

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ORG-008-01 | Queued, run, succeeded | A job of a test handler | Poll; run the worker; poll | `QUEUED`; `SUCCEEDED` with progress 1 of 2 and the result | `error` empty; nothing left to run | api |
| TC-ORG-008-02 | A failing handler | The handler raises an `ApiException` | Run; poll | `FAILED` with the code and its params | `result` empty | api |
| TC-ORG-008-03 | Only the creator | A job of one user | Another user of the company; a user of another company; a random id; the creator | `404`; `404`; `404`; `200` | | api |
| TC-ORG-008-04 | The lease | A job `RUNNING` with a live lease, then an expired one | The worker's pass | The first is left alone; the second runs again | The result shows attempt 2 | api |
| TC-ORG-008-06 | A worker that lost its lease writes nothing | A job whose attempt is overtaken while its handler runs | The worker's pass | The handler's progress is refused; the job stays `RUNNING` at attempt 2 with no result | | api |
| TC-ORG-008-05 | The database's guards | A finished and an open job | As the owner role: change a finished job; delete; change the type; no version bump; an error code without `FAILED`; a result before success; a finish time without an end state; a lease on a `QUEUED` job; a lease missing on a `RUNNING` job; a state that goes back or skips; the attempt number going down; a job not written `QUEUED`; a bad type; a negative progress; truncate | Each refused | The guard's own text or the check's name | api |

---
