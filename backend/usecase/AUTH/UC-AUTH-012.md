### UC-AUTH-012: Set a new password with the link

**Goal:** The person sets a new password from the reset email and every open session of theirs ends.

**Description:** The link opens the web's reset page, which sends the token and the new password. The password must meet the policy and differ from the last five (BR-AUTH-002). In one transaction: the link is used, the password is set, every other live reset link ends, and the person's sessions in every company are revoked (reason `PASSWORD_RESET`).

| Field | Value |
|---|---|
| Primary Actor | Visitor (holding the link) |
| Trigger | Opens the link of the reset email and submits a new password |

**Preconditions:** The browser has the `XSRF-TOKEN` cookie. The link is live (BR-AUTH-007).

**Postconditions (Success):** The password is the new one and heads the history; the link is used; the person has no live session anywhere; an `audit_event` `auth.password_reset` in each company where the person is an active user who accepted (actor: that user; `after.sessionsEnded`). A company where the user is still pending or inactive gets none: for a pending one it would reveal that the invited email was registered (BR-AUTH-004).

**Rules:** BR-AUTH-002, BR-AUTH-006, BR-AUTH-007

**Prototype:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Visitor | Opens `{web}/restablecer#t={token}` |
| 2 | Web | Keeps the token, removes it from the address bar, and shows "Nueva contraseña" and "Repita la contraseña" |
| 3 | Visitor | Types the password twice and clicks "Guardar contraseña" |
| 4 | Web | Checks the two are equal and sends `POST /api/v1/auth/password-reset/confirm` with `token` and `newPassword` |
| 5 | System | Checks the XSRF header, validates the body, and finds the live `RESET` link by the token's hash |
| 6 | System | Checks the policy: 10 to 128 characters, and different from each of the person's last five passwords, the current one included (BR-AUTH-002) |
| 7 | System | In one transaction, working through each of the person's companies in turn: uses the link (only once, BR-AUTH-007), sets the password and its history, ends the person's other live reset links, revokes every session of the person in every company, and writes `auth.password_reset` in each |
| 8 | System | Answers `204` |
| 9 | Web | Opens sign-in with "Se guardó su nueva contraseña. Inicie sesión." |

#### Error Flows

**E1: The link does not work** (at Step 5 or 7) `AUTH_LINK_INVALID` (BR-AUTH-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Unknown, an invitation's, used, replaced or expired: `400`, the same in every case. Two submits at once: the second finds the link used and nothing of it is kept |
| 2 | Web | Shows "El enlace no es válido o ya venció." with a link to ask for another |

**E2: The password does not meet the policy** (at Step 6) `VALIDATION_FAILED`, `AUTH_PASSWORD_REUSED` (BR-AUTH-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Too short or too long: `400` with `TOO_SHORT` / `TOO_LONG` on `newPassword`. One of the last five: `422 AUTH_PASSWORD_REUSED` with `params.history` 5. The link stays live |
| 2 | Web | Shows the error on "Nueva contraseña" |

**E3: Invalid body, missing XSRF header** (at Step 5) [api] `VALIDATION_FAILED`, `CSRF_TOKEN_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` or `403`; nothing changes |

#### Alternative Flows

**A1: The person has no user left** (at Step 7)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Every user of the person was deactivated after the link was sent: the password is still set (the link proved the person), no event can be written in a company, and the security log gets the action |

#### API Endpoint

`POST /api/v1/auth/password-reset/confirm`: public; `204`. No `Idempotency-Key`: the token is used once.

**Headers Required:** `Content-Type: application/json`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "token": "Zx81c0f4Lp2W9bq7Ue3kTA", "newPassword": "otra frase bastante larga" }
```

**Error codes:** `AUTH_LINK_INVALID` (400), `AUTH_PASSWORD_REUSED` (422), `VALIDATION_FAILED` (400), `CSRF_TOKEN_INVALID` (403).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-AUTH-012-01 | Reset on screen | A person of the spec's own, a reset email in the catcher | Open its link, type a new password twice, then sign in with it | Home | The token leaves the address bar; the old password is refused at sign-in afterwards | e2e |
| TC-AUTH-012-02 | Reset ends every session | A person signed in to A and to B | `{token, newPassword}` | `204` | Sign-in with the old password refused, with the new one works; the refresh tokens of A and B refused; `auth.password_reset` in A and B with `sessionsEnded` 1; the token now answers `AUTH_LINK_INVALID` | api |
| TC-AUTH-012-03 | Links that do not work | Unknown; used; replaced by a newer request; expired (clock +60 min +1 s); an invitation's token | `{token, newPassword}` each | `400 AUTH_LINK_INVALID` each | Same body for all; the password unchanged | api |
| TC-AUTH-012-04 | Password history | A person who set passwords P1 to P6 in turn (P6 current) | P6; P2; then P1 | `422 AUTH_PASSWORD_REUSED` twice; then `204` | `params.history` 5; the link survives the refusals | api |
| TC-AUTH-012-06 | A pending invitation reveals nothing in the inviting company's log | A person, a user of B, invited to A and not accepted | Ask for a reset, use it, then change the password | `202`, `204`, `204` | A's log has no `auth.password_reset_requested`, `auth.password_reset` or `auth.password_change`; B's has one of each | api |
| TC-AUTH-012-05 | Invalid body, no XSRF header | A live link | 9 characters; 129; no token; an extra field; no header | `400` with `TOO_SHORT`, `TOO_LONG`, `REQUIRED`, `UNKNOWN_FIELD`; `403 CSRF_TOKEN_INVALID` | The link still live | api |
