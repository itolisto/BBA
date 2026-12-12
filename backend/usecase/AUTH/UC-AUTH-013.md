### UC-AUTH-013: Change my password

**Goal:** A signed-in user changes the password of their person.

**Description:** The user types the current password and a new one. The current one is checked under a limit of its own (BR-AUTH-008); the new one must meet the policy (BR-AUTH-002). The change ends every other session of the person, in this company and in every other, and every live reset link; the session that made the change stays open.

| Field | Value |
|---|---|
| Primary Actor | Signed-in user |
| Trigger | Chooses "Cambiar contraseña" in the rail's user menu |

**Preconditions:** A session (checks 1 to 3 of "Every authenticated request"; no permission).

**Postconditions (Success):** The password is the new one and heads the history; the person's other sessions are revoked (reason `PASSWORD_CHANGED`) and the current one is not; live reset links end; an `audit_event` `auth.password_change` in each company where the person is an active user who accepted (actor: that user; `after.sessionsEnded`); none where the user is pending or inactive, as in UC-AUTH-012.

**Rules:** BR-AUTH-002, BR-AUTH-006, BR-AUTH-007, BR-AUTH-008

**Prototype:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Chooses "Cambiar contraseña"; a dialog asks "Contraseña actual", "Nueva contraseña" and "Repita la nueva contraseña" |
| 2 | Web | Checks the new two are equal and sends `POST /api/v1/me/password` with `currentPassword` and `newPassword` |
| 3 | System | Validates the body; claims an attempt of the address's password-check limit (BR-AUTH-008) and verifies the current password; a right one gives the attempt back |
| 4 | System | Checks the new password's policy (BR-AUTH-002: 10 to 128 characters, not one of the last five) |
| 5 | System | In one transaction, working through each of the person's companies: sets the password only if it is still the one just verified, appends the history, ends live reset links, revokes every session of the person except this one, and writes `auth.password_change` in each company |
| 6 | System | Answers `204` |
| 7 | Web | Closes the dialog and shows "Se cambió su contraseña. Sus otras sesiones se cerraron." |

#### Error Flows

**E1: No session** (at Step 3) `AUTH_UNAUTHENTICATED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `401`; the web renews once and repeats (UC-AUTH-002) |

**E2: Wrong current password, or too many** (at Step 3) `AUTH_PASSWORD_INCORRECT`, `RATE_LIMITED` (BR-AUTH-008)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Wrong: `422`, counted, `auth.password_check_failed` in the company (actor: the user; `after.reason` `CHANGE`). The fifth failure in 15 minutes and every attempt while the address is held: `429` with `params.retryAfterSeconds`; nothing is checked. Sign-in's lock is not touched |
| 2 | Web | Shows the error on "Contraseña actual" and clears it |

**E3: The new password does not meet the policy** (at Step 4) `VALIDATION_FAILED`, `AUTH_PASSWORD_REUSED` (BR-AUTH-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-AUTH-012 E2 |

**E4: The password changed meanwhile** (at Step 5) [api] `AUTH_PASSWORD_INCORRECT`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A reset or another change set a different password between steps 3 and 5: nothing is set, `422` |

**E5: Missing or wrong XSRF header** (at Step 3) [api] `CSRF_TOKEN_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` |

#### Alternative Flows

**A1: The user cancels** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Cancelar"; nothing is sent |

#### API Endpoint

`POST /api/v1/me/password`: an action on the person. No `If-Match` (the person's version is not a client value) and no `Idempotency-Key` (a repeat checks the old current password, which is no longer right).

**Headers Required:** `Content-Type: application/json`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "currentPassword": "una frase larga", "newPassword": "otra frase bastante larga" }
```

**Error codes:** `AUTH_PASSWORD_INCORRECT` (422), `AUTH_PASSWORD_REUSED` (422), `RATE_LIMITED` (429), `VALIDATION_FAILED` (400), `AUTH_UNAUTHENTICATED` (401), `CSRF_TOKEN_INVALID` (403).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-AUTH-013-01 | Change on screen | A person of the spec's own signed in (the demo users' password is never changed) | "Cambiar contraseña" with the current and a new one | Toast shown, still signed in | Sign out and in with the new password works | e2e |
| TC-AUTH-013-02 | Other sessions end, this one stays | A person signed in twice to A and once to B | `{currentPassword, newPassword}` from the first session of A | `204` | The first session keeps working; the second of A and the one of B are refused; `auth.password_change` in A (`sessionsEnded` 1) and B (`sessionsEnded` 1); sign-in with the old password refused | api |
| TC-AUTH-013-03 | Wrong current password, then the limit | Signed in | Five wrong current passwords, then the right one | Four `422 AUTH_PASSWORD_INCORRECT`, then `429 RATE_LIMITED`, then `429` | Four `auth.password_check_failed`; sign-in from the same address still works | api |
| TC-AUTH-013-04 | Policy | Signed in, password history P1 to P5 with P5 current | P5 as new; P1 as new; 9 characters | `422 AUTH_PASSWORD_REUSED` twice; `400 VALIDATION_FAILED` `TOO_SHORT` | Nothing changed, the sessions alive | api |
| TC-AUTH-013-05 | A live reset link ends | A reset link asked before the change | Change, then use the link | `204`; then `400 AUTH_LINK_INVALID` | | api |
| TC-AUTH-013-06 | No session, no XSRF header | none; then signed in without the header | `POST /me/password` | `401 AUTH_UNAUTHENTICATED`; `403 CSRF_TOKEN_INVALID` | | api |
