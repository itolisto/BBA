### UC-AUTH-006: Get a user

**Goal:** The administrator opens one user to change it.

**Description:** Returns one user of the company, with its version as `ETag` for the next change.

| Field | Value |
|---|---|
| Primary Actor | Administrator |
| Trigger | Opens a user from the list, or follows a link to it |

**Preconditions:** Permission `user.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-APR-005

**Prototype:** "Editar" opens the form with the user's data (L6810, L7011).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/users/{id}` |
| 2 | System | Reads the user under RLS with its profile |
| 3 | System | Answers `200` with the user (same object as an item of UC-AUTH-005) and `ETag: "<version>"` |

#### Error Flows

**E1: Unknown id or another company's** (at Step 2) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `404`, the same for an id of another company and an id that does not exist |

**E2: No permission** (at Step 2) [api] `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `user.read` |

#### Alternative Flows

**A1: The user was changed by someone else meanwhile** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | A later change answers `412 VERSION_CONFLICT` (UC-AUTH-008); the web reads the user again with this endpoint |

#### API Endpoint

`GET /api/v1/users/{id}`. **Sample Response** `200`, `ETag: "1"`: one item of UC-AUTH-005.

**Error codes:** `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-AUTH-006-01 | Read a user | An active user with a profile | `GET /users/{id}` | `200` | Every field of the sample; `ETag` equals `version` | api |
| TC-AUTH-006-02 | Tenant isolation | A user of tenant B | `GET /users/{id}` as A's administrator; then a random id | `404 RESOURCE_NOT_FOUND` twice | Same status and body (except `traceId`) | api |
| TC-AUTH-006-03 | No permission | User without `user.read` | `GET /users/{id}` | `403 AUTH_FORBIDDEN` | | api |
