### UC-AUTH-016: Copy a profile as one of the company's own

**Goal:** The administrator gives a group of people a profile of the company's own, starting from one that exists.

**Description:** Slice 23b (user decision c-137 b, 2026-12-07; the list's decisions taken under the standing decision of 2026-12-11). The company's profiles are the seeded ones, which never change, and the copies the company makes of them (BR-AUTH-012). The copy starts with the codes of its source that the backend declares, under a code and a name the administrator chooses; it is then edited (UC-AUTH-017). A copy never holds a code its maker lacks (BR-AUTH-013). A copy of a custom profile is allowed. No `permission_code` table backs the catalogue: the declared codes are the backend's `PermissionRegistry`, read in the transaction (decision recorded here, user's standing decision of 2026-12-11).

| Field | Value |
|---|---|
| Primary Actor | Administrator |
| Trigger | "Copiar perfil" on a profile's card in "Perfiles y permisos" |

**Preconditions:** Permission `profile.update`. A session with an `Idempotency-Key`.

**Postconditions (Success):** One `profile` row (`origin` `CUSTOM`, `based_on_id` the source, `active`) with the source's declared codes; an audit event `profile.create`, CRITICAL.

**Rules:** BR-AUTH-012, BR-AUTH-013, BR-APR-005

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Administrator | Chooses a profile, "Copiar perfil", types a code (3 to 30 characters: A-Z, digits and `_`, starting with a letter) and a name |
| 2 | Web | Sends `POST /api/v1/profiles` with `{ copyOf, code, name }` and an `Idempotency-Key` |
| 3 | System | Validates the body (E1), takes the company's user-change lock, reads the source `FOR SHARE` (E2) |
| 4 | System | Refuses a code already in the company (E3) |
| 5 | System | Takes the source's stored codes the backend declares (an undeclared one is dropped, A1) and reads the editor's own codes again; each code the editor does not hold refuses the copy (E4) |
| 6 | System | Inserts the profile and its codes, writes the audit event, answers `201` with the profile, its `ETag` and `Location` |
| 7 | Web | Shows the new card and opens its editor |

#### Error Flows

**E1: Invalid body** (at Step 3) `VALIDATION_FAILED`, `400`: `copyOf` not a UUID, `code` not matching `^[A-Z][A-Z0-9_]{2,29}$`, `name` empty or over 120 characters, an unknown field.

**E2: The source is not one of the company's** (at Step 3) `VALIDATION_FAILED` with `copyOf` `REFERENCE_NOT_FOUND`, `400`. Another company's profile is the same answer (ADR-0004).

**E3: The code is taken** (at Step 4) `AUTH_PROFILE_CODE_TAKEN`, `409`, `params.code`: a seeded code or another custom one (BR-AUTH-012).

**E4: A code the editor lacks** (at Step 5) `AUTH_PERMISSION_NOT_HELD`, `403`, `params.code` (the first, in order) (BR-AUTH-013); nothing is created.

**E5: No permission** `AUTH_FORBIDDEN`, `403`, `params.permission` = `profile.update`.

#### Alternative Flows

**A1: A stored code the backend does not declare** (at Step 5) It is not copied: it would become effective the day a module declares it (BR-AUTH-012).

**A2: The same attempt again** (at Step 2) The `Idempotency-Key`'s stored answer.

#### API Endpoint

`POST /api/v1/profiles`, header `Idempotency-Key`. Body `{ "copyOf": "<uuid>", "code": "CONTADOR_JR", "name": "Contador junior" }`. Answer `201` with the profile of UC-AUTH-014 (`origin` `CUSTOM`, `basedOnId`, `active`, `version`), `ETag` and `Location: /api/v1/profiles/{id}`.

**Counts:** none stored.

**Error codes:** `AUTH_FORBIDDEN` (403), `AUTH_PERMISSION_NOT_HELD` (403), `AUTH_PROFILE_CODE_TAKEN` (409), `VALIDATION_FAILED` (400), `IDEMPOTENCY_IN_PROGRESS` (409), `IDEMPOTENCY_KEY_REUSED` (422).

**Audit:** `profile.create`, entity `profile`, CRITICAL: `after` has `code`, `name`, `basedOn` (the source's code) and `permissions`.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-AUTH-016-01 | Copy a profile | A seeded-style profile with three codes; the editor holds them | `POST /profiles` | `201`, the codes copied | `origin` `CUSTOM`, `basedOnId` the source, `active`, `version` 1, the three codes, `Location` and `ETag`; one `profile.create` CRITICAL event with the codes | api |
| TC-AUTH-016-02 | Refusals of the body and the code | A custom profile `ALFA` | An existing code (as a seeded code and as `ALFA`); `ab`; `alfa`; a `copyOf` of another company; an unknown field | `409 AUTH_PROFILE_CODE_TAKEN` twice; `400 VALIDATION_FAILED` for the rest, `copyOf` `REFERENCE_NOT_FOUND` | Nothing created in any case | api |
| TC-AUTH-016-03 | No escalation at the copy | An editor with `profile.update` and one code; a source with that code and one more | `POST /profiles` | `403 AUTH_PERMISSION_NOT_HELD`, `params.code` the one missing | No profile created; a source of only held codes copies | api |
| TC-AUTH-016-04 | A stored undeclared code is dropped | A source that stores a code no module declares | `POST /profiles` | `201` | The copy holds the declared codes only; the stored rows of the copy are exactly those | api |
| TC-AUTH-016-05 | Replay, permission, tenants | A key used twice; a user without `profile.update`; another company | The same `POST` twice; as that user; the other company's administrator copying this company's profile | The same answer once; `403 AUTH_FORBIDDEN`; `400 VALIDATION_FAILED` `copyOf` | One profile created | api |
| TC-AUTH-016-06 | Copy on screen | The administrator | "Copiar perfil" on a card, a code and a name | The new card, "Personalizado", opened for editing | The copy is in the list with its codes | e2e |
| TC-AUTH-016-07 | The database refuses what BR-AUTH-012 forbids | A seeded and a custom profile, a user | As the application role: insert a seeded profile, update a seeded one, delete any, change a custom one's code, deactivate one with an active user, insert or delete a seeded profile's code, update a permission row, assign an inactive profile; as the owner: each of the clauses that hold for the owner too | `check_violation` with each clause's own text | The text of each guard's message | api |

---
