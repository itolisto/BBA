### UC-AUTH-010: Accept an invitation

**Goal:** The invited person enters the company: a new person by setting a first password, a person who already has one by typing it.

**Description:** The link of the invitation email opens the web's acceptance page. The page sends the link's token alone first, and the answer says which step the person needs: create a password (a person who never had one) or type the current one (a person who already has one, from another company). The second call carries that password and accepts. A first password is set only if the person still has none; an existing password is only verified, never changed (BR-AUTH-006). Afterwards the web signs the person in to the company (UC-AUTH-001).

**Clients:** web (the acceptance page) and api

| Field | Value |
|---|---|
| Primary Actor | Visitor (holding the link) |
| Trigger | Opens the link of the invitation email |

**Preconditions:** The browser has the `XSRF-TOKEN` cookie. The link is live: not used, not replaced, not expired, and its user is active and has not accepted (BR-AUTH-007).

**Postconditions (Success):** The user is accepted (`ACTIVE`), so the person can sign in to the company; the link is used. For a new person: the password is set, the first of the history (BR-AUTH-002). For a person who had a password: the password is unchanged. An `audit_event` `user.accept` in the company, the user as actor.

**Rules:** BR-AUTH-002, BR-AUTH-014, BR-AUTH-006, BR-AUTH-007, BR-AUTH-008

**Prototype:** none (the prototype has no invitation; the administrator typed a temporary password, L7011).

#### Main Success Scenario (Basic Flow)

The person has no password yet.

| Step | Actor/System | Action |
|---|---|---|
| 1 | Visitor | Opens `{web}/invitacion#t={token}` from the email |
| 2 | Web | Reads the token from the fragment, removes it from the address bar, and sends `POST /api/v1/auth/invitations/accept` with `token` only |
| 3 | System | Checks the XSRF header, validates the body, and finds the live link of kind `INVITE` by the hash of the token (BR-AUTH-007) |
| 4 | System | The person has no password: answers `200` with `status` `NEW_PASSWORD_REQUIRED`, the email and the company. Nothing is used |
| 5 | Web | Shows "Bienvenido a {company}", the email (read only), "Contraseña" and "Repita la contraseña", with the rule "al menos 10 caracteres" |
| 6 | Visitor | Types the password twice and clicks "Crear contraseña y entrar" |
| 7 | Web | Checks the two are equal and sends `token` and `newPassword` |
| 8 | System | Checks the password's length (BR-AUTH-002: 10 to 128 characters) and hashes it |
| 9 | System | In one transaction bound to the link's company: uses the link and sets the password only if the person still has none (BR-AUTH-006); marks the user accepted; inserts the `audit_event` `user.accept` (actor and entity: the user) |
| 10 | System | Answers `200` with `status` `ACCEPTED`, the email and the company |
| 11 | Web | Signs in with the email, the new password and the company's id (UC-AUTH-001) and opens home |

#### Error Flows

**E1: The link does not work** (at Step 3) `AUTH_LINK_INVALID` (BR-AUTH-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Unknown token, a reset link, used, replaced by a newer invitation, expired, or its user deactivated or already accepted: answers `400`, the same in every case |
| 2 | Web | Shows "El enlace no es válido o ya venció. Pida al administrador de la empresa una nueva invitación." with a link to sign in |

**E2: The new password does not meet the policy** (at Step 8) `VALIDATION_FAILED` (BR-AUTH-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Under 10 characters: `fieldErrors` `newPassword` `TOO_SHORT` with `params.min` 10; over 128: `TOO_LONG`. Nothing is used |
| 2 | Web | Shows the error on "Contraseña" |

**E3: Wrong current password** (at A1 Step 4) `AUTH_PASSWORD_INCORRECT` (BR-AUTH-008)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Counts the failure against the address's password-check limit (not the sign-in lock, BR-AUTH-003), writes the action and the address to the security log, and answers `422`. The link stays live. No event goes to the inviting company: only a person who already had a password can fail here, so it would tell the administrator that the email was registered (BR-AUTH-004) |
| 2 | Web | Shows "La contraseña no es correcta." and clears the field |

**E4: Too many wrong passwords from the address** (at A1 Step 4) `RATE_LIMITED` (BR-AUTH-008)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The fifth failure in 15 minutes, and every attempt while the address is held: `429` with `params.retryAfterSeconds` and `Retry-After`; the password is not checked |

**E5: Invalid body, missing XSRF header** (at Step 3) [api] `VALIDATION_FAILED`, `CSRF_TOKEN_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No `token`: `REQUIRED`; both `newPassword` and `currentPassword`: `UNKNOWN_FIELD` on the second; any other field: `UNKNOWN_FIELD`. No header: `403` |

**E6: The sign-in fails after the acceptance** (at Step 11, or A1 Step 6) [web]

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Shows the error. The link is used, so a retry only signs in; a new person's form then asks for "Contraseña", the one just set |

#### Alternative Flows

**A1: The person already has a password** (at Step 4) (BR-AUTH-014, BR-AUTH-006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `200` with `status` `CURRENT_PASSWORD_REQUIRED`, the email and the company |
| 2 | Web | Shows "{company} lo invitó. Ingrese su contraseña de siempre para aceptar." with the email and "Contraseña" |
| 3 | Visitor | Types the password; the web sends `token` and `currentPassword` |
| 4 | System | Claims an attempt of the address's password-check limit (BR-AUTH-008) and verifies the password; a right one gives the attempt back |
| 5 | System | Steps 9 and 10 without setting any password |
| 6 | Web | Signs in with the email, that password and the company's id |

**A2: The step changed meanwhile** (at Step 9) (BR-AUTH-006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `newPassword` came for a person who now has a password (another tab, or another company's invitation, set it first): nothing is set or used; answers `200` with `status` `CURRENT_PASSWORD_REQUIRED` |
| 2 | Web | Says the account already has a password and shows the form of A1. The person never believes in a password that was not set |
| 3 | System | The reverse (`currentPassword` for a person with no password) answers `200` with `NEW_PASSWORD_REQUIRED` |

#### API Endpoint

`POST /api/v1/auth/invitations/accept`: public. No `If-Match` and no `Idempotency-Key`: the token is used once, so a repeat answers E1.

**Headers Required:** `Content-Type: application/json`, `X-XSRF-TOKEN`.

**Sample Request** (step 7)

```json
{ "token": "q3V8f0yT1h3w9mJ5c2Lr7A", "newPassword": "una frase larga" }
```

**Sample Response** `200`

```json
{ "status": "ACCEPTED", "email": "ana@example.test", "tenant": { "id": "0193c1a0-0000-7000-8000-000000000001", "name": "ASTRA Seguridad" } }
```

`status` is `NEW_PASSWORD_REQUIRED`, `CURRENT_PASSWORD_REQUIRED` or `ACCEPTED`. The token is at most 64 characters.

**Error codes:** `AUTH_LINK_INVALID` (400), `AUTH_PASSWORD_INCORRECT` (422), `RATE_LIMITED` (429), `VALIDATION_FAILED` (400), `CSRF_TOKEN_INVALID` (403).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-AUTH-010-01 | A new person accepts on screen | An invitation to a new email in the catcher | Open its link, type a password twice | Home of the company with the person's name in the rail | The token is gone from the address bar; the user is "Activo" in the administrator's list | e2e |
| TC-AUTH-010-02 | The first call uses nothing | An invitation to a new email | `{token}` twice | `200 NEW_PASSWORD_REQUIRED` twice | `email` and `tenant` as in the sample; the link is still live; the user is still `PENDING` | api |
| TC-AUTH-010-03 | Set the first password | Same | `{token, newPassword}` | `200 ACCEPTED` | Sign-in with that password enters the company; the user is `ACTIVE` with `acceptedAt`; the new hash is the person's current one and the history is empty; `user.accept` with the user as actor and no password in it; the same token now answers `400 AUTH_LINK_INVALID` | api |
| TC-AUTH-010-04 | A person with a password accepts | A person with a user in B, invited to A | `{token}`; then `{token, currentPassword}` | `200 CURRENT_PASSWORD_REQUIRED`; then `200 ACCEPTED` | The password hash and version are unchanged; sign-in with `tenantId` of A works; B untouched | api |
| TC-AUTH-010-05 | A new password for a person who has one | Same as TC-AUTH-010-04 | `{token, newPassword}` | `200 CURRENT_PASSWORD_REQUIRED` | Hash unchanged; link still live; user still `PENDING` | api |
| TC-AUTH-010-06 | Links that do not work | An unknown token; a used one; one replaced by a resend; one expired (clock +72 h +1 s); one whose user was deactivated; a reset token | `{token}` each | `400 AUTH_LINK_INVALID` each | Same status and body (except `traceId`) for all six | api |
| TC-AUTH-010-07 | Wrong current password, then the limit | As TC-AUTH-010-04 | Wrong `currentPassword` five times, then the right one | Four `422 AUTH_PASSWORD_INCORRECT`, then `429 RATE_LIMITED`, then `429` | No event in A's log; sign-in from that address still works (the sign-in lock is separate); the link stays live | api |
| TC-AUTH-010-08 | Invalid body | An invitation | 9-character `newPassword`; 129 characters; no token; both password fields; a field `email` | `400 VALIDATION_FAILED` each | `TOO_SHORT` with `params.min` 10; `TOO_LONG`; `REQUIRED`; `UNKNOWN_FIELD` twice; nothing used | api |
| TC-AUTH-010-09 | Two tabs set a first password at once | An invitation to a new email | Two `{token, newPassword}` with different passwords at the same instant | One `200 ACCEPTED`, the other `200 CURRENT_PASSWORD_REQUIRED` or `400 AUTH_LINK_INVALID` | Exactly one hash set, and it is the accepted one's | api |
| TC-AUTH-010-10 | A person with a password accepts on screen | A person of the spec's own, a user of the second demo company, invited to the first | Open the link, type the password | Home of the first company | | e2e |
