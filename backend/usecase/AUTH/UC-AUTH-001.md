### UC-AUTH-001: Sign in

**Goal:** A person proves who they are and gets a session in one of their companies.

**Description:** The visitor sends an email and a password. The system identifies the person by the email alone and verifies the password. A person with one company enters it directly; a person with several chooses one and the web repeats the call with the choice. The session is held in httpOnly cookies. Every refusal looks the same, and repeated failures from one network address lock sign-in from that address for a while.

| Field | Value |
|---|---|
| Primary Actor | Visitor |
| Trigger | Submits the sign-in form, or picks a company in the chooser |

**Preconditions:** The browser has the `XSRF-TOKEN` cookie (set by the shell's first call, UC-AUTH-004 E1).

**Postconditions (Success):** A session exists for the person's user in one company (`auth_session` with its first refresh token). The access and refresh cookies are set. The failure count of the address is left as it is (a success does not reset it, BR-AUTH-003). An `audit_event` `auth.sign_in` exists in that company and in no other.

**Rules:** BR-AUTH-001, BR-AUTH-003, BR-AUTH-004, BR-AUTH-014, BR-APR-006

**Prototype:** sign-in form L518-526, `findUser28` L6897, `installLogin28` L6900, `showERP28` L6899. Deliberate differences: only the email identifies the person (the prototype also accepts code and name); passwords are hashed on the server (the prototype compares plaintext in the browser and prefills the form); lockout exists; sign-in and its failures are audited (the prototype logs neither); a person can have several companies (the prototype has one install); no cashier demo login without a password (`demoLogin38` L10997); no fallback to the first user or to `ADMIN` (L6839, L6899).

**Web, ADR-0020 amendment 1 (2026-12-19, V338):** the entry screen takes V338's layout (a two-column card: the splash's brand panel and the form panel; one column below `sm`), shared by sign-in, "Elija la empresa", recovery, reset and the invitation. It asks for the email and the password before any company (BR-AUTH-004), shows no company field and no demo access; V338's pre-authentication "Empresa" select and its "Accesos de ensayo" are not ported.

#### Main Success Scenario (Basic Flow)

The usual case: the person has a user in one company.

| Step | Actor/System | Action |
|---|---|---|
| 1 | Visitor | Types email and password and submits. The fields start empty |
| 2 | Web | Sends `POST /api/v1/auth/sign-in` with the `X-XSRF-TOKEN` header and no `tenantId` |
| 3 | System | Checks `Origin` and the XSRF header, then validates the body: email and password present, email at most 254 characters, password at most 128, `tenantId` a UUID when sent |
| 4 | System | Normalises the email: trim, lower-case (BR-AUTH-001) |
| 5 | System | Claims one attempt of the caller's network address (BR-AUTH-003) with one atomic operation, before anything is checked; the address is not locked. Attempts sent at the same moment cannot all be told "not locked": only the claims the limit allows go on. The address is the connection's; a forwarded header counts only from a configured proxy, and an IPv6 address counts by its /64 network |
| 6 | System | Looks the email up in `auth_identity` and gets the person and the password hash (BR-AUTH-001) |
| 7 | System | Checks that the password matches the hash |
| 8 | System | Reads the companies where the person is an active user (BR-AUTH-014). There is exactly one, so that user is the one to sign in |
| 9 | System | Binds that tenant (ADR-0004) and, in one transaction: creates the session and its first refresh token, inserts the `audit_event` `auth.sign_in` (actor: the user; entity: the session; with `ip` and `user_agent`) |
| 10 | System | Sets the access cookie (15 min) and the refresh cookie, both httpOnly (ADR-0006), and answers `200` with `status` `SIGNED_IN` and the current user in `me` (same object as UC-AUTH-004) |
| 11 | Web | Keeps the user and permissions in memory, builds the menu from the permissions, and opens the route the visitor asked for, or home. Until that screen opens, the form stays as typed, with the button loading |

#### Error Flows

**E1: Refused credentials** (at Step 6, 7 or 8) `AUTH_INVALID_CREDENTIALS` (BR-AUTH-004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Finds one of: the email is unknown; the password does not match; the person is an active user of no company; a `tenantId` was sent and the person is not an active user there (the company does not exist, is another person's, or the user is inactive). For an unknown email it still runs one password-hash verification against a fixed dummy hash, so every case takes the same time |
| 2 | System | Keeps the attempt claimed in Step 5 counted against the caller's address, whatever the email (BR-AUTH-003). A count whose last claim is older than 15 minutes restarts at 1 |
| 3 | System | When the person is an active user somewhere: inserts the `audit_event` `auth.sign_in_failed` in each of those companies, one transaction per company (actor: system; entity: that company's user; `after.reason` is `WRONG_PASSWORD` or `COMPANY_NOT_ALLOWED`). Otherwise: writes the security log with the action and the caller's address, never the typed email or a hash of it |
| 4 | System | Answers `401 AUTH_INVALID_CREDENTIALS`, the same body in every case, and sets no cookie |
| 5 | Web | Shows the translated message for the code, keeps the email, clears the password |

**E2: Fifth failure locks the address** (at E1 Step 2) `AUTH_ACCOUNT_LOCKED` (BR-AUTH-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The attempt claimed in Step 5 was the fifth, so that claim has already set "locked until" to now plus 15 minutes (the sixth attempt, even a millisecond later, is refused in Step 5) |
| 2 | System | Where E1 would write `auth.sign_in_failed`, writes `auth.sign_in_locked` instead |
| 3 | System | Answers `429 AUTH_ACCOUNT_LOCKED` with `params.retryAfterSeconds` and the `Retry-After` header |
| 4 | Web | Shows the translated message with the waiting time in minutes |

**E3: The address is locked** (at Step 5) `AUTH_ACCOUNT_LOCKED` (BR-AUTH-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The claim of Step 5 finds "locked until" in the future and is refused. Does not look the person up and does not check the password, so a correct password is refused too, for any email |
| 2 | System | Claims nothing and does not extend the lock. Writes no `audit_event` (the lock was audited once, in E2) |
| 3 | System | Answers `429 AUTH_ACCOUNT_LOCKED` with the remaining seconds. When the lock ends, the counter starts again at zero |

**E4: Invalid body** (at Step 3) [api] `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A field is missing (`REQUIRED`), too long (`TOO_LONG`), `tenantId` is not a UUID (`INVALID_FORMAT`), or the body has a field other than the three (`UNKNOWN_FIELD`). The email's format is not validated: a malformed email is simply unknown (E1) |
| 2 | System | Answers `400` with `fieldErrors`. The attempt is not counted |

**E5: Missing or wrong XSRF header, or foreign `Origin`** (at Step 3) [api] `CSRF_TOKEN_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403`. Nothing is read or counted. This keeps another site from signing a visitor into an account they did not choose |

**E6: Too many requests from one address** (at Step 2) [api] `RATE_LIMITED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `429 RATE_LIMITED` (`API_CONVENTIONS.md`, section 12). A flood limit on requests, apart from the lock: the lock already bounds one address to 5 failed attempts per 15 minutes, with any emails, but it does not slow requests that never fail (or arrive while it is locked, which are cheap). **Not implemented yet**: see Implementation Status |

#### Alternative Flows

**A1: The person has several companies** (at Step 8) (BR-AUTH-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Finds more than one company where the person is an active user, and no `tenantId` in the request. Creates no session, sets no cookie, writes no `audit_event`, and gives back the attempt claimed in Step 5 (the password was right) |
| 2 | System | Answers `200` with `status` `TENANT_SELECTION_REQUIRED` and those companies in `tenants` (id and name, ordered by name, then id) |
| 3 | Web | Shows "Elija la empresa" with the list. It keeps the password in the page's memory until the page is left (going back to the form clears it), never in browser storage |
| 4 | Visitor | Picks a company |
| 5 | Web | Repeats the request with the same email and password plus `tenantId` |
| 6 | System | Runs the flow again from Step 3. At Step 8 it takes the person's user in that company and continues at Step 9. A company that is not in the person's list is E1 |

**A2: `tenantId` sent by a person with one company** (at Step 8) [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The value names the person's only company: continues at Step 9. Any other value is E1 |

**A3: The browser already has a session** (at Step 9)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Starts the new session and, after it, revokes the one in the request's cookies (reason `REPLACED`) and inserts the `audit_event` `auth.session_revoked` in that session's company (actor: its user). When the two sessions are in different companies, each change runs in its own transaction with its own tenant bound |

**A4: User without a profile** (at Step 10) (BR-APR-006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Signs the user in. `me` has `profile: null` and `permissions: []` |
| 2 | Web | Shows the shell with an empty menu and a notice that no access has been assigned |

#### API Endpoint

`POST /api/v1/auth/sign-in`: public, synchronous. No `If-Match`, no `Idempotency-Key` (a repeated sign-in starts another session). It is the only endpoint that takes a tenant id (`API_CONVENTIONS.md`, section 1; ADR-0004, amended 2026-11-12): `tenantId` is optional and is accepted only if the person is an active user of that company.

**Headers Required:** `Content-Type: application/json`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "email": "contador@example.test", "password": "<password>", "tenantId": null }
```

**Sample Response** `200`, signed in, with `Set-Cookie` for the access and refresh cookies

```json
{
  "status": "SIGNED_IN",
  "me": {
    "user": { "id": "0193a5c2-7d10-7c3a-9f41-2b6e8d0c1a11", "email": "contador@example.test", "name": "Usuario Contador" },
    "tenant": { "id": "0193a5c2-7d10-7001-8a00-000000000001", "name": "Empresa Demo, S.A." },
    "profile": { "id": "0193a5c2-7d10-7455-b2c0-5e1f3a7d9c22", "code": "CONTADOR", "name": "Contador" },
    "permissions": ["journal.create", "journal.post", "journal.read", "report.read"],
    "session": { "idleExpiresAt": "2026-11-12T19:30:00Z", "absoluteExpiresAt": "2026-11-12T23:30:00Z" },
    "companies": [ { "id": "0193a5c2-7d10-7001-8a00-000000000001", "name": "Empresa Demo, S.A." } ]
  },
  "tenants": null
}
```

`me.user.id` is the id of the user in that company, not of the person. The `permissions` shown are an example: which stored codes are effective is UC-AUTH-004, A2.

**Sample Response** `200`, several companies, no cookie

```json
{
  "status": "TENANT_SELECTION_REQUIRED",
  "me": null,
  "tenants": [
    { "id": "0193a5c2-7d10-7001-8a00-000000000001", "name": "Empresa Demo, S.A." },
    { "id": "0193a5c2-7d10-7001-8a00-000000000002", "name": "Otra Empresa, S.A." }
  ]
}
```

**Sample Error** `429`, with `Retry-After: 900`

```json
{ "code": "AUTH_ACCOUNT_LOCKED", "params": { "retryAfterSeconds": 900 }, "fieldErrors": [], "traceId": "4bf92f3577b34da6a3ce929d0e0e4736" }
```

**Counts:** none. `tenants` is a plain array, not the list shape: it holds one person's companies.

**Error codes:** `AUTH_INVALID_CREDENTIALS` (401), `AUTH_ACCOUNT_LOCKED` (429), `VALIDATION_FAILED` (400), `CSRF_TOKEN_INVALID` (403), `RATE_LIMITED` (429).

#### Test Cases

Fixtures: tenants A and B; a person with one active user in A; a person with active users in A and B (different profiles); a person whose only user is inactive.

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-AUTH-001-01 | Sign in and land on home | Person with one company | Email and password | Home screen with the user's name and profile in the rail | No company chooser; menu shows only permitted items | e2e |
| TC-AUTH-001-02 | Cookies and body | Person with one company | Valid credentials | `200`, `status` `SIGNED_IN`, `me` as in the sample | Both cookies are `HttpOnly`, `SameSite=Lax`; the refresh cookie's path is the refresh endpoint; no token in the body | api |
| TC-AUTH-001-03 | Email is trimmed and case-insensitive | Person `ana@example.test` | `"  ANA@Example.test "` | `200` | Same user as the exact email | api |
| TC-AUTH-001-04 | Wrong password | Person with one company | Wrong password | `401 AUTH_INVALID_CREDENTIALS` | No cookie set; message shown, password cleared | e2e |
| TC-AUTH-001-05 | The refusals are identical | Unknown email; wrong password; person whose only user is inactive; valid credentials with a `tenantId` of a company the person is not in; the same with a random `tenantId`; a person invited who never set a password (UC-AUTH-007), with any password | One request each | `401 AUTH_INVALID_CREDENTIALS` six times | Status, body (except `traceId`) and headers are the same | api |
| TC-AUTH-001-06 | Fifth failure locks | Person with one company, no failures | 5 wrong passwords from one address | Attempts 1 to 4 give `401`; the 5th gives `429 AUTH_ACCOUNT_LOCKED` | `retryAfterSeconds` is 900; `Retry-After` present | api |
| TC-AUTH-001-07 | Correct password while locked | Address locked | Correct password | `429 AUTH_ACCOUNT_LOCKED` | No session created; remaining seconds lower than 900; lock end unchanged | api |
| TC-AUTH-001-08 | Lock ends | Address locked, clock moved 15 min | Correct password | `200` | Four more wrong passwords do not lock (the count started again) | api |
| TC-AUTH-001-09 | Unknown email counts too | Email not registered | 6 attempts from one address | 5th and 6th give `429 AUTH_ACCOUNT_LOCKED` | Same answers as for a registered email | api |
| TC-AUTH-001-11 | Failures older than 15 min do not add up | 4 failures, clock moved 16 min | 1 wrong password | `401` | Counter is 1 | api |
| TC-AUTH-001-12 | Audit of success | Person with one company | Valid credentials | `200` | One `audit_event` `auth.sign_in` in that company with the user as actor, session id, `ip`, `user_agent`; no password or token in it | api |
| TC-AUTH-001-13 | Audit of failure and lock | Person with one company | 5 wrong passwords | 4 `auth.sign_in_failed`, 1 `auth.sign_in_locked` | `after.reason` set; the typed password appears nowhere | api |
| TC-AUTH-001-14 | Missing field | none | Body without `password` | `400 VALIDATION_FAILED` | `fieldErrors` has `password` `REQUIRED`; counter unchanged | api |
| TC-AUTH-001-15 | Missing XSRF header | none | Valid credentials, no header | `403 CSRF_TOKEN_INVALID` | No session, counter unchanged | api |
| TC-AUTH-001-16 | Several companies: the chooser is required | Person in A and B | Valid credentials, no `tenantId` | `200`, `status` `TENANT_SELECTION_REQUIRED` | `tenants` is exactly A and B, ordered by name; no cookie, no session, no `audit_event`; the failure count of the address is unchanged | api |
| TC-AUTH-001-17 | Several companies: enter the chosen one | Person in A and B | Valid credentials, `tenantId` of B | `200`, `status` `SIGNED_IN`, `me.tenant.id` is B | `me.user.id`, profile and permissions are those of the user in B; the session row is visible under tenant B and invisible under A; `auth.sign_in` exists in B only | api |
| TC-AUTH-001-18 | Choose a company on screen | Person in A and B | Sign in, pick B in "Elija la empresa" | Home of B, rail shows B's profile | The password is not in browser storage at any moment | e2e |
| TC-AUTH-001-19 | Inactive in one of two companies | Person in A and B, user in B inactive | Valid credentials, no `tenantId` | `200`, `status` `SIGNED_IN` in A | No chooser; with `tenantId` of B the answer is `401 AUTH_INVALID_CREDENTIALS` | api |
| TC-AUTH-001-20 | A wrong company counts as a failure | Person with one company | Valid credentials with a foreign `tenantId`, 5 times | Four `401`, then `429 AUTH_ACCOUNT_LOCKED` | `auth.sign_in_failed` has reason `COMPANY_NOT_ALLOWED` | api |
| TC-AUTH-001-21 | Failure of a person in two companies | Person in A and B | Wrong password | `401` | One `auth.sign_in_failed` in A and one in B, each with that company's user | api |
| TC-AUTH-001-22 | User without a profile | Active user, no profile | Valid credentials | `200`, `profile` null, `permissions` empty | A permission-checked endpoint then answers `403 AUTH_FORBIDDEN` | api |
| TC-AUTH-001-23 | Signing in again replaces the session | Signed in to A | Valid credentials with the old cookies, `tenantId` of B | `200` in B | The session in A is revoked; its refresh token is refused | api |
| TC-AUTH-001-24 | Unknown field | none | Body with an extra field `role` | `400 VALIDATION_FAILED` | `fieldErrors` has `role` `UNKNOWN_FIELD` | api |
| TC-AUTH-001-25 | The lock is per address | Address X locked | Correct password from address Y, then from X | `200` from Y, `429 AUTH_ACCOUNT_LOCKED` from X | The success from Y does not lift the lock of X | api |
| TC-AUTH-001-26 | A forwarded header does not change the address | Person with one company, no configured proxy | 5 wrong passwords from one address, each with a different `X-Forwarded-For` | The 5th gives `429 AUTH_ACCOUNT_LOCKED` | The `audit_event` rows carry the connection's address | api |
| TC-AUTH-001-27 | Success does not clear the counter | 4 failures from one address | Correct password, then a wrong one | `200`, then `429 AUTH_ACCOUNT_LOCKED` | A person holding a valid account cannot reset the count of the address between guesses; no database function exists that could | api |
| TC-AUTH-001-28 | A locked address refuses every email | Address X locked by failures for person P | Correct password of another person Q from X, then from Y | `429 AUTH_ACCOUNT_LOCKED` from X, `200` from Y | No session for Q from X | api |
| TC-AUTH-001-29 | Failures for different emails add up | One address | 4 wrong passwords for 4 different unknown emails, then a wrong password for a registered email | Four `401`, then `429 AUTH_ACCOUNT_LOCKED` | | api |
| TC-AUTH-001-30 | Behind a trusted proxy the lock is per forwarded client address | `bba.http.trusted-proxies` names the balancer; two computers behind it | 5 wrong passwords from the first computer (balancer connection, its own `X-Forwarded-For`), then the correct password from the second, from a request with no forwarded header, and again from the first | `429 AUTH_ACCOUNT_LOCKED` for the first; `200` for the second and for the unforwarded request; `429` for the first again | One computer's failures do not lock the others behind the same balancer | api |
| TC-AUTH-001-31 | A burst of parallel attempts cannot check more passwords than the limit allows | An address with no failures | 60 wrong passwords sent at the same instant from that address | Four `401` and fifty-six `429 AUTH_ACCOUNT_LOCKED` | At most 5 passwords were checked (counted at the hasher); 4 `auth.sign_in_failed` and 1 `auth.sign_in_locked`; a correct password afterwards is refused | api |
| TC-AUTH-001-32 | The security log never holds the email | Email not registered | One wrong password | `401 AUTH_INVALID_CREDENTIALS` | One security-log line with `auth.sign_in_failed` and the caller's address; neither the email, its local part, `emailHash` nor any prefix of its SHA-256 appears | api |
| TC-AUTH-001-33 | The entry page's theme toggle works before signing in (ADR-0024, amendment 2026-12-21) | Not signed in, on `/ingresar` | Click the theme icon in the card's corner, reload, sign in | `<body>` swaps the theme at once and keeps it after the reload; after sign-in the app is in the same theme and the rail footer's toggle names the way back | One storage key (`bba.theme`) for the entry card and the app; no request is made by the toggle | e2e |
| TC-AUTH-001-34 | The form stays as typed until the landing opens | Not signed in, on `/ingresar`; the answer of `GET /api/v1/reports/pending` held back | Valid credentials | Email and password keep what was typed, no field error and no banner, the button is loading; releasing the answer opens the landing | The button cannot be pressed again meanwhile | e2e |

TC-AUTH-001-10 ("Success clears the counter") was retired on 2026-11-16 when the lock became per address (BR-AUTH-003); its id is not reused, and TC-AUTH-001-27 says the opposite.
