### UC-AUTH-007: Invite a user

**Goal:** The administrator gives a person access to the company with a profile, and the person receives a link to accept.

**Description:** Creates the user of the company for an email, in status `PENDING`, and sends an invitation by email (ADR-0014). If no person has that email, one is created with no password: the link lets them set their first one (BR-AUTH-006). If a person already has it (a user of another company), the same person is used and their password is never touched: the link lets them accept by typing it. The administrator gets the same answer in both cases (BR-AUTH-004).

| Field | Value |
|---|---|
| Primary Actor | Administrator |
| Trigger | Clicks "Invitar usuario" in "Usuarios y perfiles" |

**Preconditions:** Permissions `user.read` and `user.create`. The profile is one of the company's.

**Postconditions (Success):** The user exists with status `PENDING`, the chosen profile, `version` 1 and `createdBy` the caller. A link of kind `INVITE` exists for the person and this company, valid 72 hours (BR-AUTH-007); only its hash is stored. One email is queued for the address, in the same transaction. An `audit_event` `user.invite` holds the name, the email and the profile, never the link.

**Rules:** BR-AUTH-001, BR-AUTH-004, BR-AUTH-014, BR-AUTH-006, BR-AUTH-007, BR-APR-005

**Revised with slice 23b (BR-AUTH-012):** the profile must be active; an inactive one is refused with `AUTH_PROFILE_INACTIVE` (`422`, `params.profileId`) after the profile is found, read `FOR SHARE` so a deactivation in flight waits (TC-AUTH-019-01).

**Prototype:** "+ Nuevo usuario" (L6810, L7010), form `bba29UserForm` L7011, save `bba29SaveUser` L7012. Differences: "Prototype parity" above (no code, no temporary password, no default branch, audited).

#### Main Success Scenario (Basic Flow)

The email belongs to nobody yet.

| Step | Actor/System | Action |
|---|---|---|
| 1 | Administrator | Clicks "Invitar usuario"; a dialog asks "Nombre completo", "Correo electrónico" and "Perfil" (all required, no profile chosen beforehand) |
| 2 | Administrator | Fills them and clicks "Enviar invitación" |
| 3 | Web | Sends `POST /api/v1/users` with `name`, `email` and `profileId`, and an `Idempotency-Key` kept for the whole dialog |
| 4 | System | Validates the body: `name` 1 to 200 characters after trimming, on one line; `email` at most 254 characters, one `@` with text on both sides and no spaces; `profileId` a UUID of one of the company's profiles; no other field |
| 5 | System | Normalises the email (BR-AUTH-001) and checks that it is not the email of a user of this company, in any status |
| 6 | System | Finds the person with that email, or creates one with no password (BR-AUTH-001: one person per email, never a second one) |
| 7 | System | In one transaction: inserts the user (`active`, not accepted, the invitation's time), a link of kind `INVITE` for the person and this company expiring in 72 hours (BR-AUTH-007), the email "Invitación a {company}" with the link (the template for a person with no password: "cree su contraseña"), and the `audit_event` `user.invite` (entity: the user; `after`: `name`, `email`, `profileId`) |
| 8 | System | Answers `201` with `Location: /api/v1/users/{id}`, `ETag: "1"` and the user as in UC-AUTH-006 (`status` `PENDING`, `invitationExpiresAt`) |
| 9 | Web | Closes the dialog, shows "Se envió la invitación a {email}." and searches the list for that email, so the new user shows as "Pendiente" whatever page it would fall on |
| 10 | System | After commit, the sender delivers the email (ADR-0014); it retries on its own if the mail server is down |

#### Error Flows

**E1: The email is already a user of the company** (at Step 5) `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `400` with `fieldErrors` `email` `NOT_UNIQUE`, whatever that user's status. It says only what the company already knows |
| 2 | Web | Shows the error on "Correo electrónico"; the dialog stays open |

**E2: Invalid body** (at Step 4) `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A missing field gives `REQUIRED`; an email without the shape of step 4 and a name with a control character give `INVALID_FORMAT`; too long gives `TOO_LONG`; a `profileId` that is not one of the company's gives `REFERENCE_NOT_FOUND`; any other field (`password`, `active`, `status`) gives `UNKNOWN_FIELD`. Nothing is created and no email is queued |
| 2 | Web | Shows each error on its field |

**E3: No permission** (at Step 4) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `user.create` |
| 2 | Web | "Invitar usuario" is not shown without `user.create` |

**E4: Idempotency key missing or reused** (at Step 4) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No header: `400`. The same key with another body: `422`. The same key while the first request runs: `409`. Nothing is created |

**E5: Missing or wrong XSRF header** (at Step 4) [api] `CSRF_TOKEN_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403`; nothing is created |

#### Alternative Flows

**A1: The email belongs to a person already** (at Step 6) (BR-AUTH-004, BR-AUTH-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Uses that person; their password, their other companies and their sessions are not touched (BR-AUTH-006) |
| 2 | System | Queues the template for a person who has a password: "acepte con su contraseña de siempre" |
| 3 | System | Answers exactly as in step 8: the administrator cannot tell this case from the main flow, and the list shows the user as `PENDING` until the person accepts |

**A2: The same request again** (at Step 3) [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers the stored `201`; no second user, link or email (`API_CONVENTIONS.md`, section 8) |

#### API Endpoint

`POST /api/v1/users`: synchronous. **`Idempotency-Key` required** (a creation). The email itself is sent after commit by the outbox of ADR-0014; the answer does not wait for it.

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "name": "Ana López", "email": "Ana@Example.test", "profileId": "0193c1a0-0000-7000-8000-000000000101" }
```

**Sample Response** `201`, `Location: /api/v1/users/0193c1a0-0000-7000-8000-000000000201`, `ETag: "1"`: the item of UC-AUTH-005 (the email normalised).

**Email (Spanish only for now, ADR-0014):** subject "Invitación a {company}"; the text names the company and who invited, and carries the link `{web}/invitacion#t={token}` (in the fragment, so the token never reaches a server log) and its expiry. Templates `auth/invitation-new` and `auth/invitation-existing`.

**Error codes:** `VALIDATION_FAILED` (400), `AUTH_FORBIDDEN` (403), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `CSRF_TOKEN_INVALID` (403).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-AUTH-007-01 | Invite on screen | Administrator, local mail catcher | Invite "Prueba Invitación" with a new email and profile `AUDITOR` | The user is listed as "Pendiente" | The catcher holds one message to that email with a link to `/invitacion` | e2e |
| TC-AUTH-007-02 | Invite a new email | Email nobody has | Valid body | `201` | Every field of the sample, `status` `PENDING`, `createdBy` the caller, `invitationExpiresAt` 72 h after the clock; a person with no password exists; one queued email to the address with template `auth/invitation-new` whose link's token hash is the stored one; `user.invite` holds name, email and profile and no token | api |
| TC-AUTH-007-03 | Invite a person who exists | A person with a user in company B | Valid body with that email, in A | `201` | Same fields as TC-AUTH-007-02 apart from ids, names and times; template `auth/invitation-existing`; the person's password hash, version and sessions in B are unchanged; no second person | api |
| TC-AUTH-007-04 | Already a user of the company | The email of an active user of A; then of a pending one; then of an inactive one | Valid body each | `400 VALIDATION_FAILED` three times | `fieldErrors` `email` `NOT_UNIQUE`; nothing queued | api |
| TC-AUTH-007-05 | Invalid body | none | No name; email `ana@`; email with a space; name with a tab; a profile of tenant B; a random profile id; a field `password` | `400 VALIDATION_FAILED` each | The field and code of step 4 and E2; no user, person, link or email created | api |
| TC-AUTH-007-06 | Email normalised | A person `ana@example.test` in B | Email `"  ANA@Example.TEST "` in A | `201` | `email` is `ana@example.test`; the person of B is the one used | api |
| TC-AUTH-007-07 | Replayed key, reused key | none | The same request twice with one key; then another body with that key | `201` twice with the same id; then `422 IDEMPOTENCY_KEY_REUSED` | One user, one link, one queued email, one `user.invite` | api |
| TC-AUTH-007-08 | No permission, no XSRF header | User with `user.read` only; then with `user.create` and no header | Valid body | `403 AUTH_FORBIDDEN`; `403 CSRF_TOKEN_INVALID` | Nothing created | api |
