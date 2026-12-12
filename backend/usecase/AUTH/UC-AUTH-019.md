### UC-AUTH-019: Reactivate a custom profile

**Goal:** A profile put aside is offered again.

**Description:** The reverse of UC-AUTH-018, with no further condition (BR-AUTH-012).

| Field | Value |
|---|---|
| Primary Actor | Administrator |
| Trigger | "Reactivar" on an inactive custom profile's card |

**Preconditions:** Permission `profile.update`; the version read (`If-Match`).

**Postconditions (Success):** `active` true, version +1; an audit event `profile.reactivate`, CRITICAL.

**Rules:** BR-AUTH-012

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Administrator | "Reactivar" |
| 2 | Web | Sends `POST /api/v1/profiles/{id}/reactivate` with `If-Match` |
| 3 | System | Takes the locks, refuses a seeded profile (E2) and a stale version (E1), sets `active`, writes the event, answers `200` |

#### Error Flows

**E1:** `VERSION_CONFLICT` `412`, `VERSION_REQUIRED` `428`, `RESOURCE_NOT_FOUND` `404`. **E2:** `AUTH_PROFILE_SEEDED` `409`. **E3:** `AUTH_FORBIDDEN` `403`.

#### Alternative Flows

**A1: Already active** `200`, no event.

#### API Endpoint

`POST /api/v1/profiles/{id}/reactivate`, header `If-Match`. Answer `200`, the profile, `ETag`.

**Error codes:** `AUTH_FORBIDDEN` (403), `AUTH_PROFILE_SEEDED` (409), `RESOURCE_NOT_FOUND` (404), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

**Audit:** `profile.reactivate`, CRITICAL.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-AUTH-019-01 | Reactivate, then assign | An inactive custom profile | `POST .../reactivate`; invite a user on it; invite on it while inactive (before) | `200` `active` true; `201`; `422 AUTH_PROFILE_INACTIVE` while inactive | The event; the inactive profile is refused by UC-AUTH-007 and by UC-AUTH-008 (assignment and reactivating a user of it) | api |

---
