### UC-ORG-006: List the company's exports

**Goal:** The administrator sees the exports of the company, their state and progress.

**Description:** A paged list, newest first (`sort=createdAt` or `-createdAt`, default `-createdAt`, ties by id), with each export's state (`PENDING`, `READY`, `FAILED`, `EXPIRED`) and, while `PENDING`, its job's progress (tables done and total).

| Field | Value |
|---|---|
| Primary Actor | Administrator |
| Trigger | Opens "Configuración y respaldos" |

**Preconditions:** Permission `company.export`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-ORG-004, BR-APR-005

**Prototype:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/company/exports`, again every few seconds while one is `PENDING` |
| 2 | System | Reads the company's exports with their jobs' progress and answers the page |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `company.export` |

**E2: Invalid query** (at Step 2) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown parameter or a sort field other than `createdAt`: `400` |

#### Alternative Flows

None.

#### API Endpoint

`GET /api/v1/company/exports?page=&size=&sort=`: a paged list (`API_CONVENTIONS.md`, section 5), sortable by `createdAt`.

**Error codes:** `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `AUTH_FORBIDDEN` (403), `AUTH_UNAUTHENTICATED` (401)

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ORG-006-01 | Default order, sort and isolation | Three exports of A (one `FAILED`), one of B | `GET`; `?sort=createdAt`; `?sort=state`; as B | Newest first; oldest first; `400 SORT_FIELD_INVALID`; only B's own | Ties by id; the `FAILED` one is listed | api |
