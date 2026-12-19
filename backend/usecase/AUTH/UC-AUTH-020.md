### UC-AUTH-020: Switch to another company of mine, typing my password again

**Goal:** A signed-in person works in another company where they are an active user without signing out first.

**Description:** The person chooses one of their other companies and types their password again (V338:Q12: a session left open on a shared computer must not be a way into another company). The system checks that the company is one of the person's own active ones, checks the password under the address's password-check limit (BR-AUTH-008), starts a session in that company and revokes the current one. The company is taken only from the person's own memberships; every later request's tenant only from the new token (ADR-0004). The new session's limits start as a sign-in's (ADR-0006: the 8 h count from a sign-in with the password, which a switch now is).

| Field | Value |
|---|---|
| Primary Actor | Signed-in user of a person with two companies or more |
| Trigger | Chooses "Cambiar empresa" in the rail |

**Preconditions:** A session (checks 1 to 3 of "Every authenticated request"; non-GET, so CSRF too; no permission). The person is an active user, who accepted, in the target company.

**Postconditions (Success):** A new session in the target company (`auth_session`, signed in now); the old session revoked with reason `REPLACED`; an `audit_event` `auth.sign_in` in the target company (actor: that company's user; entity: the new session; `after.method` `SWITCH`), and `auth.session_revoked` (reason `REPLACED`, as UC-AUTH-001 A3) in the company left; neither names the other company. Both cookies are set.

**Rules:** BR-AUTH-014, BR-AUTH-008

**Prototype:** V338 switches company inside a session (ASTRA338 L40187-40235) without asking for the password and only for the user code `bba`; ours is by membership and asks for the password (V338:Q6, V338:Q12).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Cambiar empresa" in the rail, picks a company in the dialog and types their password |
| 2 | Web | Sends `POST /api/v1/auth/switch` with `tenantId` and `password` |
| 3 | System | Runs checks 1 to 3 of "Every authenticated request" and validates the body |
| 4 | System | Reads the person's active companies (the person behind the session's user) |
| 5 | System | `tenantId` must be one of them and not the session's own |
| 6 | System | Claims an attempt of the address's password-check limit and verifies the password against the session's person (BR-AUTH-008); a right one gives the attempt back |
| 7 | System | In the target company's transaction: starts a session and writes `auth.sign_in` (`SWITCH`) |
| 8 | System | In the old company's transaction: revokes the old session (`REPLACED`) and writes `auth.session_revoked` |
| 9 | System | Sets both cookies and answers `200` `{ status: "SIGNED_IN", me, tenants: null }`, UC-AUTH-001's shape |
| 10 | Web | Reloads at `/` (the old company's state must not survive) |

#### Error Flows

**E1: The company is not one of the person's** (at Step 5) `VALIDATION_FAILED` (BR-AUTH-014, BR-AUTH-004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown company, another person's, one where the person is inactive or has not accepted, or the current one: `400` with `tenantId` `REFERENCE_NOT_FOUND`, the same body in every case, no audit event. It is answered before the password is checked, so it costs no attempt |

**E1b: Wrong password, or too many** (at Step 6) `AUTH_PASSWORD_INCORRECT`, `RATE_LIMITED` (BR-AUTH-008)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Wrong: `422`, counted, `auth.password_check_failed` in the company the session is in (actor: the user; `after.reason` `SWITCH`). The fifth failure in 15 minutes and every attempt while the address is held: `429` with `params.retryAfterSeconds`. The sign-in lock is not touched and `AUTH_ACCOUNT_LOCKED` is not used. The session stays as it was |

**E2: No session, or a revoked or expired one** (at Step 3) `AUTH_UNAUTHENTICATED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `401` |

**E3: Missing or wrong XSRF header** (at Step 3) `CSRF_TOKEN_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` |

**E4: The body** (at Step 3) `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A body that is not `{ tenantId: uuid, password: string }`: `400` with `REQUIRED`, `INVALID_FORMAT` or `UNKNOWN_FIELD` |

#### Alternative Flows

**A1: The user was deactivated in the target company after the page loaded** (at Step 5 or 7)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As E1; nothing is kept. The dialog reloads `me`, whose `companies` no longer lists it |

**A2: Two switches in a row** (A to B to A)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Types the password each time; each starts fresh limits and revokes the session it carried |

#### API Endpoint

`POST /api/v1/auth/switch`: an action on the session. No `If-Match` and no `Idempotency-Key`: a repeat starts another session and revokes the one it carries, as sign-in does. The one endpoint besides sign-in that takes a tenant id; it accepts only a company of the person's (`API_CONVENTIONS.md`).

**Headers Required:** `Content-Type: application/json`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "tenantId": "0193a5c2-7d10-7001-8a00-000000000002", "password": "<password>" }
```

**Sample Response** `200`, with `Set-Cookie` for the access and refresh cookies: UC-AUTH-001's `{ "status": "SIGNED_IN", "me": { ... }, "tenants": null }`.

**Counts:** none.

**Error codes:** `VALIDATION_FAILED` (400), `AUTH_PASSWORD_INCORRECT` (422), `RATE_LIMITED` (429), `AUTH_UNAUTHENTICATED` (401), `CSRF_TOKEN_INVALID` (403).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-AUTH-020-01 | Cookies, body, the session visible only under the new company | A person in A and B signed in to A | The switch to B | `200` `SIGNED_IN`, `me.tenant` B, `me.user` B's user, `me.companies` both | Both cookies httpOnly, no token in the body; one session under B, none revoked; `GET /me` answers B | api |
| TC-AUTH-020-02 | The old session ends at once | The same, and another browser signed in to A | The switch | `200` | One session of A `REPLACED`; the old access token answers `401`; the other browser's session works | api |
| TC-AUTH-020-03 | A wrong password is refused and counted | The same | Four wrong passwords, a fifth, then the right one | `422` four times, then `429` twice | The session stays in A; no session in B; five `auth.password_check_failed` in A, none in B | api |
| TC-AUTH-020-04 | The four E1 cases answer alike | An unknown company, another person's, an inactive one and the current one | The switch with a wrong password | `400` `tenantId` `REFERENCE_NOT_FOUND`, four identical bodies | None cost an attempt: five wrong passwords are still needed to lock | api |
| TC-AUTH-020-05 | Each log holds its own side | The switch to B | | `200` | `auth.sign_in` in B with `after.method` `SWITCH`, `auth.session_revoked` `REPLACED` in A; neither names the other company | api |
| TC-AUTH-020-06 | CSRF, no session, the body | | The switch without the header; without a session; no `tenantId`; an extra field; a `tenantId` that is not a UUID | `403`; `401`; `400` `REQUIRED`, `UNKNOWN_FIELD`, `INVALID_FORMAT` | No session in B | api |
| TC-AUTH-020-07 | A deactivated target | The person's user in B deactivated | The switch to B | `400` `REFERENCE_NOT_FOUND` | `me.companies` lists one company | api |
| TC-AUTH-020-08 | Two switches in a row | | A to B to A | `200` twice | B's session `REPLACED`; A has two sessions, one live | api |
| TC-AUTH-020-10 | No row for one company | `admin@example.test` | Sign in | No "Cambiar empresa" in the rail | | e2e |
| TC-AUTH-020-09 | Switch on screen | `externo@example.test`, a user of both demo companies | "Cambiar empresa", the other company, the password | The rail shows the new company and profile | No password in browser storage; the old session's token is refused | e2e |
