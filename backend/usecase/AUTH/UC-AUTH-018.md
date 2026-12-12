### UC-AUTH-018: Deactivate a custom profile

**Goal:** A profile nobody uses stops being offered.

**Description:** A custom profile is deactivated only while no active user holds it, and is never deleted (BR-AUTH-012). An inactive profile is not offered to the invitation and the user's edit, and no user is reactivated onto it (UC-AUTH-007, UC-AUTH-008). A seeded profile is never deactivated.

| Field | Value |
|---|---|
| Primary Actor | Administrator |
| Trigger | "Desactivar" on a custom profile's card |

**Preconditions:** Permission `profile.update`; the version read (`If-Match`).

**Postconditions (Success):** `active` false, version +1; an audit event `profile.deactivate`, CRITICAL.

**Rules:** BR-AUTH-012

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Administrator | "Desactivar" on a custom profile with no users |
| 2 | Web | Sends `POST /api/v1/profiles/{id}/deactivate` with `If-Match` |
| 3 | System | Takes the user-change lock and the profile `FOR NO KEY UPDATE`; refuses a seeded one (E2), a stale version (E1) |
| 4 | System | Refuses while an active user (active or pending) holds it (E3); the database refuses it too |
| 5 | System | Sets `active` false, writes the audit event, answers `200` |

#### Error Flows

**E1:** `VERSION_CONFLICT` `412`, `VERSION_REQUIRED` `428`, `RESOURCE_NOT_FOUND` `404`.

**E2: A seeded profile** `AUTH_PROFILE_SEEDED` `409`.

**E3: In use** `AUTH_PROFILE_IN_USE` `409`, `params.userCount`.

**E4: No permission** `AUTH_FORBIDDEN` `403`.

#### Alternative Flows

**A1: Already inactive** `200` with the profile as it is, no event.

#### API Endpoint

`POST /api/v1/profiles/{id}/deactivate`, header `If-Match`. Answer `200`, the profile, `ETag`.

**Error codes:** `AUTH_FORBIDDEN` (403), `AUTH_PROFILE_IN_USE` (409), `AUTH_PROFILE_SEEDED` (409), `RESOURCE_NOT_FOUND` (404), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

**Audit:** `profile.deactivate`, CRITICAL.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-AUTH-018-01 | Deactivate | A custom profile with no users | `POST .../deactivate` | `200`, `active` false | Version +1; the event; the profile still listed | api |
| TC-AUTH-018-02 | In use, seeded, stale | A custom profile with an active user, then with a pending one; a seeded one | `POST .../deactivate` | `409 AUTH_PROFILE_IN_USE` with `userCount`; `409 AUTH_PROFILE_SEEDED`; `412` | Nothing changed; an inactive user does not count | api |

---
