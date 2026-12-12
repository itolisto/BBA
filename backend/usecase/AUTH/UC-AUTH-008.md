### UC-AUTH-008: Change a user

**Goal:** The administrator renames a user, changes their profile, or deactivates or reactivates them.

**Description:** Changes the name, the profile or the active flag of one user of the company. A deactivated user cannot sign in to this company and their sessions in it end at once; their other companies are untouched (BR-AUTH-005). Nobody changes their own profile or deactivates themselves, and no change may leave the company without a user who can manage users (BR-AUTH-009). The email is not editable: it identifies the person (BR-AUTH-001).

| Field | Value |
|---|---|
| Primary Actor | Administrator |
| Trigger | Clicks "Editar" on a user, or "Desactivar" / "Reactivar" |

**Preconditions:** Permissions `user.read` and `user.update`. The web holds the user's version.

**Postconditions (Success):** The changed fields are stored, `version` is one higher and `updatedBy` is the caller. A profile change raises the user's permission version, so the next request of that user already uses the new permissions (ADR-0006). A deactivation revokes the user's sessions in this company (reason `DEACTIVATED`) and ends a live invitation link (BR-AUTH-007). An `audit_event` `user.update` holds the changed fields before and after.

**Rules:** BR-AUTH-007, BR-AUTH-009, BR-APR-005

**Revised with slice 23b (BR-AUTH-012):** a new profile must be active (`AUTH_PROFILE_INACTIVE`, `422`), and so must the profile of a user who is reactivated (`active` true on an inactive user keeping an inactive profile), which the database refuses too (`app_user_profile_active_guard`) (TC-AUTH-019-01).

**Prototype:** "Editar" (L6810) and the form's Estado select (L7011). Differences: "Prototype parity" above.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Administrator | Clicks "Editar" on a user; the dialog shows the email (read only), "Nombre completo" and "Perfil" |
| 2 | Administrator | Changes the name or the profile and clicks "Guardar cambios" |
| 3 | Web | Sends `PATCH /api/v1/users/{id}` with only the changed fields and `If-Match` |
| 4 | System | Validates the body: `name` as in UC-AUTH-007; `profileId` a UUID of one of the company's profiles, not null; `active` a boolean; no other field |
| 5 | System | Reads the user under RLS with a lock, checks the version, and refuses a change of the caller's own profile or active flag (BR-AUTH-009) |
| 6 | System | Takes the company's lock for user changes, applies the change, and checks that at least one active user who has accepted holds `user.update` through their profile (BR-AUTH-009) |
| 7 | System | In the same transaction: a profile change raises `permission_version`; a deactivation revokes the user's sessions in this company and ends a live invitation link; the `audit_event` `user.update` (`before` and `after`: the changed fields; a profile change also holds both profiles' names, so the audit log can show them) |
| 8 | System | Answers `200` with the user and the new `ETag` |
| 9 | Web | Closes the dialog, shows "Se guardaron los cambios de {name}." and refreshes the row |

#### Error Flows

**E1: Stale or missing version** (at Step 5) `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`, or `428` without the header; nothing changes |
| 2 | Web | On `412`, reads the user again (UC-AUTH-006) and asks the administrator to apply the change again |

**E2: Unknown id or another company's** (at Step 5) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `404` |

**E3: Invalid body** (at Step 4) `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `profileId` null gives `REQUIRED`; a profile that is not the company's gives `REFERENCE_NOT_FOUND`; `email`, `status` or any other field gives `UNKNOWN_FIELD`; a name as in UC-AUTH-007 E2 |

**E4: Own profile or own active flag** (at Step 5) `AUTH_OWN_USER_CHANGE` (BR-AUTH-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `422` with `params.field` (`profileId` or `active`); nothing changes. Renaming oneself is allowed |
| 2 | Web | The caller's own row has no "Desactivar", and its profile is read only |

**E5: The company would be left with no user administrator** (at Step 6) `AUTH_LAST_USER_ADMIN` (BR-AUTH-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Two administrators deactivate each other, or demote each other, at the same moment: the company's lock makes the second wait, and it then finds no other administrator left. Answers `422`; nothing changes |
| 2 | Web | Shows the error above the dialog's actions |

**E6: No permission** (at Step 4) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `user.update` |
| 2 | Web | No "Editar", "Desactivar" or "Reactivar" without `user.update` |

**E7: Missing or wrong XSRF header** (at Step 4) [api] `CSRF_TOKEN_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` |

#### Alternative Flows

**A1: Deactivate** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Administrator | Clicks "Desactivar" on a user and confirms "¿Desactivar a {name}? No podrá entrar a esta empresa y sus sesiones abiertas terminan ahora." |
| 2 | Web | Sends `{ "active": false }` |
| 3 | System | Steps 5 to 8: the user's sessions in this company are revoked, a pending invitation's link stops working, and the user shows `INACTIVE` |

**A2: Reactivate** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Administrator | Clicks "Reactivar" on an inactive user |
| 2 | System | Sends and stores `{ "active": true }`: the user is `ACTIVE` again if the person had accepted, otherwise `PENDING`. An ended invitation link stays ended: the administrator sends a new one (UC-AUTH-009) |

**A3: Nothing changed** (at Step 3) [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A body whose values equal the stored ones answers `200` with the same version and writes no event |

#### API Endpoint

`PATCH /api/v1/users/{id}`: merge patch. **`If-Match` required.**

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "profileId": "0193c1a0-0000-7000-8000-000000000102" }
```

**Sample Response** `200`, `ETag: "2"`: the user as in UC-AUTH-006.

**Error codes:** `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `AUTH_OWN_USER_CHANGE` (422), `AUTH_LAST_USER_ADMIN` (422), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-AUTH-008-01 | Edit and deactivate on screen | Administrator of the second demo company, an active user of the spec's own | Change the profile; then "Desactivar" and confirm; then "Reactivar" | The row shows the new profile, then "Inactivo", then "Activo" | The caller's own row has no "Desactivar" | e2e |
| TC-AUTH-008-02 | Change name and profile | An active user signed in | `PATCH` name and profile | `200`, `version` +1 | `ETag`; `user.update` with both fields before and after; the user's next `GET /me` lists the new profile's permissions; `permission_version` raised | api |
| TC-AUTH-008-03 | Deactivate and reactivate | An active user signed in to A and also a user of B | `PATCH active false`; then `true` | `200` both | After the first: the user's request in A answers `401`, its refresh is refused, sign-in to A is refused, sign-in to B works and B's session is untouched; after the second: sign-in to A works | api |
| TC-AUTH-008-04 | Own user | The caller | `PATCH active false`; `PATCH profileId`; `PATCH name` | `422 AUTH_OWN_USER_CHANGE` twice (`params.field` `active`, `profileId`); `200` for the name | Nothing else changed | api |
| TC-AUTH-008-05 | Two administrators deactivate each other at once | The company's only two administrators, both signed in | Each deactivates the other at the same instant | One `200`, one `422 AUTH_LAST_USER_ADMIN` | Exactly one administrator stays active | api |
| TC-AUTH-008-06 | Stale version, missing version, other company, invalid body | A user | Old `If-Match`; no `If-Match`; B's user id; `profileId` null; B's profile; field `email` | `412` with `params.current`; `428`; `404`; `400` with `REQUIRED`, `REFERENCE_NOT_FOUND`, `UNKNOWN_FIELD` | Nothing changed | api |
| TC-AUTH-008-07 | No permission, no XSRF header | User with `user.read` only | `PATCH name` | `403 AUTH_FORBIDDEN`; with the permission and no header, `403 CSRF_TOKEN_INVALID` | | api |
| TC-AUTH-008-08 | Deactivating a pending user ends the link | A pending user with a live invitation | `PATCH active false`, then `true` | `200`, `200` (`PENDING`) | Accepting with the old link answers `400 AUTH_LINK_INVALID` after either change | api |
| TC-AUTH-008-09 | An unchanged body | A user | `PATCH` with the stored name | `200` | Same version; no `user.update` | api |
