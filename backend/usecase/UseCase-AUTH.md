# UseCase-AUTH

## Module Overview

Authentication and the session: sign-in with email and password, the session cookies and their renewal (ADR-0006), sign-out, and the current user with their effective permissions (BR-APR-005). Backend module `auth`; on the web, the shell (sign-in screen, company chooser, session bootstrap, rail).

Two words are kept apart in this file (BR-AUTH-005). A **person** holds an email and a password, once for the whole platform. A **user** is that person inside one company (tenant), with a profile and an active flag. Most people have one user; a few, such as an outside accountant, have one in several companies. A session always belongs to one user, so to one company.

Written so far (first slice): UC-AUTH-001..004. Not written yet:

- People, users and profiles: create, edit, deactivate, assign a profile. Until then they come only from `db/seeds/`.
- Adding a person who already exists to a second company. It needs an invitation that does not reveal whether an email is registered.
- Switching company inside a session. Until then the person signs out and signs in again.
- Change and reset password (BR-AUTH-002, BR-AUTH-006). Only the person changes their password: by a reset link they request, or from inside the application. No administrator does it. The link needs outgoing email, which is not designed.
- MFA, and platform staff access (ADR-0004).

### Every authenticated request

Every endpoint of every module, except UC-AUTH-001, 002 and 003, runs these checks in this order. Other use cases do not repeat them; they list only the resulting error flows.

| # | Check | Failure |
|---|---|---|
| 1 | The access cookie holds a token with a valid signature that has not expired (ADR-0006). Its claims name the tenant, the user of that tenant and the session | `401 AUTH_UNAUTHENTICATED` |
| 2 | Session probe: the user is active in that company, the session is not revoked and has not passed its idle or absolute limit (ADR-0006) | `401 AUTH_UNAUTHENTICATED` |
| 3 | Non-GET only: `Origin` is the application's and `X-XSRF-TOKEN` equals the `XSRF-TOKEN` cookie | `403 CSRF_TOKEN_INVALID` |
| 4 | The tenant in the token is bound to the transaction (`SET LOCAL app.tenant_id`, ADR-0004) | none |
| 5 | The user's profile grants the endpoint's permission (BR-APR-005, BR-APR-006); there is no fallback profile | `403 AUTH_FORBIDDEN`, `params.permission` |

Check 2 is read from the database on every request, so a sign-out, a deactivation or a permission change applies to the very next request. ADR-0006 expects that probe to be cached in Redis; the cache is not built yet (Implementation Status).

The web answers a `401 AUTH_UNAUTHENTICATED` by renewing the session once (UC-AUTH-002) and repeating the request. The API sets the `XSRF-TOKEN` cookie on any response when the browser does not have it yet, including a `401`.

The actor of every `audit_event` is the user of the session's company, never the person, so one company's log never shows what the same person did in another.

### Open points

- **Owner of `tenant`.** `auth` cannot depend on `org` (ADR-0013), yet it needs the tenant row. Decided 2026-11-16: `auth` owns the tenant identity (id, name) and `org` will own the company profile (NIT, legal name, addresses). The module index still lists "Tenants" under UC-ORG; it follows when UC-ORG is written.
- **Suspending a tenant** is not designed (platform staff use cases).
- **Concurrent sessions** of one person (two devices, or two companies in two browsers) are allowed and not limited. One browser holds one session, because the cookies are shared by its tabs.
- **Failed sign-ins with no company to record them in** (unknown email, or a person with no active user) cannot be an `audit_event`, which is tenant-scoped (ADR-0010 audits "authentication events"). They go to the application's security log with the action and the caller's address only: the email is not logged, not even hashed, because an unsalted hash of a guessable email can be confirmed by anyone who reads the log (decided 2026-11-17, after an automated review). A platform-level authentication log belongs with the platform staff design.
- **The caller's address behind a proxy.** The lock (BR-AUTH-003) and `audit_event.ip` use the address the connection comes from. In production that is the load balancer, so the deployment must name it in `bba.http.trusted-proxies` (ADR-0006, amended 2026-11-13); otherwise every person shares the load balancer's address and five failures by anyone lock everybody. So the setting has no default: the application does not start until it is set to the balancer's addresses or to `none` (clients connect directly), and the first forwarded request from an untrusted private address is logged once as a warning (TC-AUTH-001-30 covers the working setup).
- **Two tabs renewing at once.** See UC-AUTH-002, A1. If the cross-tab lock proves not to be enough, a short grace window for a just-rotated refresh token would be an amendment of ADR-0006.

## Entities

| Table | Scope | Holds |
|---|---|---|
| `auth_identity` | **platform, outside RLS** | One row per person: normalised email (unique across the platform, BR-AUTH-001) and password hash (Argon2id) |
| `auth_membership` | **platform, outside RLS** | Which person is a user of which company: person, tenant, tenant name, user id, active flag. A copy kept in step with `app_user` and `tenant` by database triggers; never written by the application |
| `auth_sign_in_throttle` | **platform, outside RLS** | One row per network address (a hash of it), failures, last failure, locked until (BR-AUTH-003). Expired rows are purged by a job |
| `tenant` | RLS on its own id | Id and name. Written only by seeds until tenant provisioning is designed |
| `app_user` | tenant, RLS | A person's user in one company: the person, name, email (a copy for the company's own lists), profile (nullable), active flag, permission version, standard columns. One row per tenant and person (BR-AUTH-005) |
| `profile` | tenant, RLS | Code and name. Seeded per tenant from `PERMISSIONS.md`, "Seeded profiles"; whether a tenant can edit them is not decided |
| `profile_permission` | tenant, RLS | One row per permission code a profile grants |
| `auth_session` | tenant, RLS | One row per sign-in (the refresh-token family): user, sign-in time, absolute limit, revocation time and reason. Revoking is one-way: the database refuses to change a revoked session |
| `auth_refresh_token` | tenant, RLS | Token hash, session, issue time, idle expiry, time it was used (set once: the database refuses to clear it). A session has at most one token that was never used |

Sign-in runs before any tenant is bound, so it reads outside RLS in two places, both recorded as exceptions in ADR-0004 (amended 2026-11-12): the person by email (with the password hash), and the companies where that person is an active user. The second read cannot come from `app_user`: under forced RLS not even a function owned by the table owner reads it across tenants (verified 2026-11-13), which is why `auth_membership` exists. The application has no grant on the platform tables; it calls two functions that return the rows of one email or one person. Their design comes with the migrations and is reviewed by `db-reviewer`.

## Actors

| Actor | Description |
|---|---|
| Visitor | A person who is not signed in |
| Signed-in user | Any user with a session, whatever the profile |
| Web application | The Angular shell acting for the user without a screen action (session renewal, bootstrap) |


## Prototype parity

From the inventories of the prototype's winning definitions made for the coverage review of 2026-11-20 (`docs/reviews/2026-11-20-prototype-coverage.md`); the lines behind its findings were re-read in the file, the others come from the inventories (confirm a line before citing it in a rule). Status: `same`, `deliberate: <reason>` or `deferred: <what it waits for>` (format: `README.md`, "Prototype parity").

Sign-in `login28` L6900 (`findUser28` L6897, `showERP28` L6899), sign-out `window.salir` L5472, profiles `PROFILES27` L6768-6776, the rail `setRail27` L6803, the permission check `can27` L6801, users and profiles `VISTAS.seguridadUsuarios` L6817.

| Prototype (element and line) | Here | Status |
|---|---|---|
| The user is found by code, name or email (L6897) | UC-AUTH-001 | deliberate: the email only (BR-AUTH-001) |
| The password compared in plain text in the browser, the form prefilled (L6898) | UC-AUTH-001 | deliberate: a hash checked on the server, never prefilled |
| One message for an unknown user, an inactive one and a wrong password (L6900) | UC-AUTH-001 | same (BR-AUTH-004) |
| No attempt limit | UC-AUTH-001 | deliberate: a lock per network address (BR-AUTH-003) |
| Nothing logged at sign-in or sign-out on the winning path (L6899, L5472) | UC-AUTH-001, UC-AUTH-003 | deliberate: audited |
| `#testlogin` and the cashier's demo button sign in with no password (L5474, L10997) | none | deliberate: never ported |
| A missing or unknown profile falls back to `ADMIN` (L6800); `ADMIN` holds `*` | UC-AUTH-004 | deliberate: no profile means no permission (BR-APR-006); `ADMIN` lists its codes |
| The menu shows every link to every profile (`buildMenu22` L6383) | UC-AUTH-004 | deliberate: only what the profile may open |
| The rail shows the user's and the profile's names and "Cerrar sesión" (L546-549) | the shell | same; deliberate: sign-out asks first |
| No session limit; a reload signs out | UC-AUTH-002 | deliberate: cookies, a 15-minute token renewed, 4 h idle and 8 h absolute limits (ADR-0006) |
| The eight profiles and their permissions (L6769-6776) | `PERMISSIONS.md`, seeds | same, with the codes renamed |
| Three sales profiles added later (L6958-6960) | none | deferred: confirmation (`PERMISSIONS.md`) |
| Users and profiles screen: create, edit, deactivate, profile, default branch, a temporary password typed by the administrator, "Simular perfil" (L6810-6817, L7011) | none | deferred: UC-AUTH, increment 1; deliberate: no administrator sets a password (BR-AUTH-006), no profile simulation |
| A profile's area and level shown in the users table (L6810) | none | deferred: UC-AUTH, increment 1 |
| A default branch per user (L7011) | none | deferred: UC-DIM |

---

## Use Cases by Actor

### Visitor Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-AUTH-001 | Sign in | `POST /api/v1/auth/sign-in` | none (public) | BR-AUTH-001, BR-AUTH-003, BR-AUTH-004, BR-AUTH-005, BR-APR-006 |

### Signed-in user Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-AUTH-003 | Sign out | `POST /api/v1/auth/sign-out` | none (session) | none (ADR-0006, ADR-0010) |
| UC-AUTH-004 | Get the current user and permissions | `GET /api/v1/me` | none (session) | BR-APR-005, BR-APR-006 |

### Web application Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-AUTH-002 | Renew the session | `POST /api/v1/auth/refresh` | none (refresh cookie) | none (ADR-0006) |

---

## Use Cases

### UC-AUTH-001: Sign in

**Goal:** A person proves who they are and gets a session in one of their companies.

**Description:** The visitor sends an email and a password. The system identifies the person by the email alone and verifies the password. A person with one company enters it directly; a person with several chooses one and the web repeats the call with the choice. The session is held in httpOnly cookies. Every refusal looks the same, and repeated failures from one network address lock sign-in from that address for a while.

| Field | Value |
|---|---|
| Primary Actor | Visitor |
| Trigger | Submits the sign-in form, or picks a company in the chooser |

**Preconditions:** The browser has the `XSRF-TOKEN` cookie (set by the shell's first call, UC-AUTH-004 E1).

**Postconditions (Success):** A session exists for the person's user in one company (`auth_session` with its first refresh token). The access and refresh cookies are set. The failure count of the address is left as it is (a success does not reset it, BR-AUTH-003). An `audit_event` `auth.sign_in` exists in that company and in no other.

**Rules:** BR-AUTH-001, BR-AUTH-003, BR-AUTH-004, BR-AUTH-005, BR-APR-006

**Prototype:** sign-in form L518-526, `findUser28` L6897, `installLogin28` L6900, `showERP28` L6899. Deliberate differences: only the email identifies the person (the prototype also accepts code and name); passwords are hashed on the server (the prototype compares plaintext in the browser and prefills the form); lockout exists; sign-in and its failures are audited (the prototype logs neither); a person can have several companies (the prototype has one install); no cashier demo login without a password (`demoLogin38` L10997); no fallback to the first user or to `ADMIN` (L6839, L6899).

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
| 8 | System | Reads the companies where the person is an active user (BR-AUTH-005). There is exactly one, so that user is the one to sign in |
| 9 | System | Binds that tenant (ADR-0004) and, in one transaction: creates the session and its first refresh token, inserts the `audit_event` `auth.sign_in` (actor: the user; entity: the session; with `ip` and `user_agent`) |
| 10 | System | Sets the access cookie (15 min) and the refresh cookie, both httpOnly (ADR-0006), and answers `200` with `status` `SIGNED_IN` and the current user in `me` (same object as UC-AUTH-004) |
| 11 | Web | Keeps the user and permissions in memory, builds the menu from the permissions, and opens the route the visitor asked for, or home |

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

**A1: The person has several companies** (at Step 8) (BR-AUTH-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Finds more than one company where the person is an active user, and no `tenantId` in the request. Creates no session, sets no cookie, writes no `audit_event`, and gives back the attempt claimed in Step 5 (the password was right) |
| 2 | System | Answers `200` with `status` `TENANT_SELECTION_REQUIRED` and those companies in `tenants` (id and name, ordered by name, then id) |
| 3 | Web | Shows "Elija la empresa" with the list. It keeps the password in memory for this step only, never in browser storage |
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
    "session": { "idleExpiresAt": "2026-11-12T19:30:00Z", "absoluteExpiresAt": "2026-11-12T23:30:00Z" }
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
| TC-AUTH-001-05 | The refusals are identical | Unknown email; wrong password; person whose only user is inactive; valid credentials with a `tenantId` of a company the person is not in; the same with a random `tenantId` | One request each | `401 AUTH_INVALID_CREDENTIALS` five times | Status, body (except `traceId`) and headers are the same | api |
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

TC-AUTH-001-10 ("Success clears the counter") was retired on 2026-11-16 when the lock became per address (BR-AUTH-003); its id is not reused, and TC-AUTH-001-27 says the opposite.

### UC-AUTH-002: Renew the session

**Goal:** A working user keeps the session without typing the password again, inside the idle and absolute limits.

**Description:** The access token lasts 15 minutes. When it expires, the web exchanges the refresh cookie for a new pair. Each refresh token works once; the limits of ADR-0006 are enforced here.

**Clients:** api (no screen; the web's HTTP interceptor calls it)

| Field | Value |
|---|---|
| Primary Actor | Web application |
| Trigger | A request answers `401 AUTH_UNAUTHENTICATED`, or the shell starts and UC-AUTH-004 answers `401` |

**Preconditions:** The browser holds a refresh cookie.

**Postconditions (Success):** The presented refresh token is marked used; a new one exists with a fresh idle expiry (4 h, never past the absolute limit); new cookies are set. No `audit_event`: a renewal happens every 15 minutes and changes no business data.

**Rules:** none. The limits are ADR-0006.

**Prototype:** none. The prototype has no session expiry.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Holds the requests that got a `401`, takes the cross-tab lock, and sends one `POST /api/v1/auth/refresh` for all of them, with `X-XSRF-TOKEN` |
| 2 | System | Checks `Origin` and the XSRF header, then the signature of the refresh token. Its signed claims carry the tenant, the session id and the token id |
| 3 | System | Binds the tenant (ADR-0004) and reads the token and its session under RLS |
| 4 | System | Checks: the token was never used and has not passed its idle expiry; the session is not revoked and is younger than 8 h; the user is active in the session's company |
| 5 | System | In one transaction: marks the token used and creates the next one |
| 6 | System | Sets the new cookies and answers `204` |
| 7 | Web | Releases the lock and repeats the held requests |

#### Error Flows

Every error flow also clears the access and refresh cookies. The web then drops its in-memory user and shows the sign-in screen, remembering the current route.

**E1: No refresh cookie, or a token with a bad signature** (at Step 2) [api] `AUTH_UNAUTHENTICATED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `401 AUTH_UNAUTHENTICATED` |

**E2: Idle limit reached** (at Step 4) `AUTH_SESSION_EXPIRED` (ADR-0006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The token is more than 4 h old. Answers `401 AUTH_SESSION_EXPIRED` |

**E3: Absolute limit reached** (at Step 4) `AUTH_SESSION_EXPIRED` (ADR-0006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The session started more than 8 h ago, whatever the activity. Answers `401 AUTH_SESSION_EXPIRED` |

**E4: Refresh token presented a second time** (at Step 4) [api] `AUTH_SESSION_EXPIRED` (ADR-0006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The token is already marked used. Revokes the whole session (reason `REUSE_DETECTED`) and inserts the `audit_event` `auth.session_revoked` (actor: system; entity: the session) |
| 2 | System | Answers `401 AUTH_SESSION_EXPIRED`. Every token of the session, including the newest, is refused from now on |

**E5: Session revoked or user deactivated** (at Step 4) [api] `AUTH_SESSION_EXPIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The session was revoked (sign-out in another tab, UC-AUTH-003; replaced, UC-AUTH-001 A3) or the user is no longer active in the session's company. Answers `401 AUTH_SESSION_EXPIRED` |

**E6: Missing or wrong XSRF header** (at Step 2) [api] `CSRF_TOKEN_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403`. The token is not consumed and the cookies are kept |

#### Alternative Flows

**A1: Two tabs need a renewal at the same moment** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | The tabs share the cookies, so only one may renew. Each tab takes a browser-wide lock (Web Locks API) before calling the endpoint |
| 2 | Web | The tab that waited repeats its held requests first; the cookies were already renewed by the other tab, so it does not call the endpoint |
| 3 | System | If two calls with the same token arrive anyway, the second one is E4 and both tabs return to sign-in |

#### API Endpoint

`POST /api/v1/auth/refresh`: synchronous, no body, answers `204`. No `If-Match`, no `Idempotency-Key`. The refresh cookie is sent only to this path (ADR-0006).

**Headers Required:** `X-XSRF-TOKEN`.

**Sample Error** `401`

```json
{ "code": "AUTH_SESSION_EXPIRED", "params": {}, "fieldErrors": [], "traceId": "4bf92f3577b34da6a3ce929d0e0e4736" }
```

**Error codes:** `AUTH_SESSION_EXPIRED` (401), `AUTH_UNAUTHENTICATED` (401), `CSRF_TOKEN_INVALID` (403).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-AUTH-002-01 | Renewal | Session, access token expired | Refresh cookie | `204`, new cookies | The old token is marked used; the new idle expiry is now plus 4 h | api |
| TC-AUTH-002-02 | Idle limit | Clock moved 4 h 1 min after the last renewal | Refresh cookie | `401 AUTH_SESSION_EXPIRED` | Cookies cleared | api |
| TC-AUTH-002-03 | Absolute limit | Renewals every 30 min, clock at sign-in plus 8 h 1 min | Refresh cookie | `401 AUTH_SESSION_EXPIRED` | The last token was otherwise valid | api |
| TC-AUTH-002-04 | Idle expiry never passes the absolute limit | Renewal at sign-in plus 7 h | Refresh cookie | `204` | The new token expires at sign-in plus 8 h | api |
| TC-AUTH-002-05 | Reused token revokes the session | Token already exchanged | The old token, then the newest one | `401 AUTH_SESSION_EXPIRED` twice | Session revoked with `REUSE_DETECTED`; `audit_event` `auth.session_revoked` exists | api |
| TC-AUTH-002-06 | No cookie | none | No refresh cookie | `401 AUTH_UNAUTHENTICATED` | | api |
| TC-AUTH-002-07 | Deactivated user | Person in A and B, signed in to A; the user in A is set inactive | Valid refresh cookie | `401 AUTH_SESSION_EXPIRED` | An access token issued earlier is refused by the probe within seconds; the same person can still sign in to B | api |
| TC-AUTH-002-08 | Missing XSRF header | Session | No header | `403 CSRF_TOKEN_INVALID` | The token still works afterwards | api |
| TC-AUTH-002-09 | Concurrent requests share one renewal | Access token expired | Three requests at once | One call to the endpoint, three requests repeated | | e2e |
| TC-AUTH-002-10 | Expired session returns to sign-in | Refresh answers `401` (mocked) | Any navigation | Sign-in screen; after signing in, the original route opens | | e2e |
| TC-AUTH-002-11 | Token of one tenant under another | Sessions in tenants A and B | Token whose tenant claim is altered | `401 AUTH_UNAUTHENTICATED` (bad signature) | Rows of tenant A's session are invisible when tenant B is bound | api |
| TC-AUTH-002-12 | Two tabs that need a renewal at the same moment make one call | Signed in in two tabs of one browser, access token expired, the renewal slow | Both tabs open the chart at the same time | One call to the endpoint in total; both tabs show the chart | The second tab waits for the browser-wide lock and repeats its requests without calling the endpoint (A1) | e2e |

### UC-AUTH-003: Sign out

**Goal:** The user ends the session on purpose, and no token of it works afterwards.

**Description:** The system revokes the session named in the access token, clears the cookies and records the event. Signing out is safe to repeat.

| Field | Value |
|---|---|
| Primary Actor | Signed-in user |
| Trigger | Clicks "Salir" in the rail |

**Preconditions:** none. The endpoint also answers when the session is already over.

**Postconditions (Success):** The session is revoked (reason `SIGNED_OUT`), so its refresh tokens are refused and the probe stops its access tokens within seconds (ADR-0006). The access and refresh cookies are cleared. An `audit_event` `auth.sign_out` exists.

**Rules:** none (ADR-0006, ADR-0010)

**Prototype:** rail button L548, `window.salir` L5472. Deliberate differences: the sign-out is audited (the winning prototype code logs nothing) and nothing identifying the user stays in browser storage (the prototype leaves `bba27_demo_user`).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Salir". The web asks "¿Salir de BBA CORE?" (a confirmation, `destructive-actions.md`, with "Cancelar" focused first) and the user confirms with "Salir" |
| 2 | Web | Sends `POST /api/v1/auth/sign-out` with `X-XSRF-TOKEN` |
| 3 | System | Checks `Origin` and the XSRF header. Reads the access token and checks its signature; the session id is one of its claims. The refresh cookie does not reach this path (ADR-0006), so the access token is what names the session |
| 4 | System | Binds the tenant and, in one transaction, revokes the session and inserts the `audit_event` `auth.sign_out` (actor: the user; entity: the session) |
| 5 | System | Clears the access and refresh cookies and answers `204` |
| 6 | Web | Drops the in-memory user and permissions, shows the sign-in screen and focuses the email field |

#### Error Flows

**E1: Missing or wrong XSRF header, or foreign `Origin`** (at Step 3) [api] `CSRF_TOKEN_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` and keeps the session, so another site cannot sign the user out |

#### Alternative Flows

**A1: The access token has expired** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Accepts a token whose signature is valid even though it expired: an expired token can end its own session and do nothing else. Continues at Step 4 |

**A2: No session to end** (at Step 3) [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | There is no access cookie, its signature is invalid, or the session is already revoked. Clears the cookies and answers `204`, with no `audit_event` |

**A3: The user cancels** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Chooses "Cancelar", presses Escape or clicks outside the question |
| 2 | Web | Closes it, sends nothing and returns the focus to "Salir". The session is untouched |

#### API Endpoint

`POST /api/v1/auth/sign-out`: synchronous, no body, answers `204`. No `If-Match`, no `Idempotency-Key`. It is the one endpoint that accepts an expired access token.

**Headers Required:** `X-XSRF-TOKEN`.

**Error codes:** `CSRF_TOKEN_INVALID` (403).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-AUTH-003-01 | Sign out from the rail | Signed in | Click "Salir", confirm "Salir" in the question | Sign-in screen, email field focused | Opening an inner route shows sign-in again | e2e |
| TC-AUTH-003-02 | Session is revoked | Signed in | Sign-out | `204`, cookies cleared | The refresh token gives `401 AUTH_SESSION_EXPIRED`; the old access token gives `401 AUTH_UNAUTHENTICATED` | api |
| TC-AUTH-003-03 | Audit | Signed in | Sign-out | `204` | One `audit_event` `auth.sign_out` with the actor and the session id | api |
| TC-AUTH-003-04 | Expired access token | Access token expired, session alive | Sign-out | `204` | Session revoked, event written | api |
| TC-AUTH-003-05 | Repeated sign-out | Already signed out | Sign-out | `204` | No second `audit_event` | api |
| TC-AUTH-003-06 | Missing XSRF header | Signed in | No header | `403 CSRF_TOKEN_INVALID` | Session still valid | api |
| TC-AUTH-003-07 | Only the own session ends | Sessions of two users, tenants A and B | User of A signs out | `204` | The session of B's user still renews | api |
| TC-AUTH-003-08 | Cancelling keeps the session | Signed in | Click "Salir", then Enter on the focused button, then Escape the second time | The question closes both times, focus returns to "Salir" | The user is still signed in after a reload; no request to the sign-out endpoint | e2e |

### UC-AUTH-004: Get the current user and permissions

**Goal:** The web knows who is signed in and what to show.

**Description:** Returns the user, the tenant, the profile and the effective permission codes of the session's company. The list only drives what the UI shows; every endpoint still decides on the server (BR-APR-005).

| Field | Value |
|---|---|
| Primary Actor | Signed-in user |
| Trigger | The application starts or the page is reloaded |

**Preconditions:** A session (checks 1 and 2 of "Every authenticated request").

**Postconditions (Success):** none; a read.

**Rules:** BR-APR-005, BR-APR-006

**Prototype:** `showERP28` L6899 (rail name and profile), `can27` L6805, `profile27` L6801, `can` L7272. Deliberate differences: no profile means no permissions (the prototype falls back to `ADMIN`, and its check passes when the function is missing); `ADMIN` holds an explicit list, not `*`; the menu shows only what the user may open (the prototype shows everything).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | On start, sends `GET /api/v1/me` |
| 2 | System | Runs the checks of "Every authenticated request" |
| 3 | System | Reads the user, the tenant, the profile and the permission codes the profile grants, sorted by code |
| 4 | System | Answers `200` |
| 5 | Web | Shows the name and the profile name in the rail, builds the menu from the permissions and opens the requested route |

#### Error Flows

**E1: No valid session** (at Step 2) `AUTH_UNAUTHENTICATED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `401 AUTH_UNAUTHENTICATED`, and sets the `XSRF-TOKEN` cookie if the browser has none |
| 2 | Web | Tries one renewal (UC-AUTH-002). If it fails, shows the sign-in screen |

#### Alternative Flows

**A1: User without a profile** (at Step 3) (BR-APR-006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `200` with `profile: null` and `permissions: []`. No default profile is applied |

**A2: A stored permission is not in the registry** (at Step 3) [api] (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Leaves out any stored code that no module of the running backend declares, and no check accepts it. That covers a code `PERMISSIONS.md` does not list (the wildcard `*` cannot even be stored) and, while the system is being built, a code of the registry whose module has no code yet: it appears in `permissions` when its module lands |

#### API Endpoint

`GET /api/v1/me`: synchronous. The body is a read model, not a persisted resource: no `version`, no `ETag`, no standard resource fields. `permissions` is a plain array sorted by code, not the list shape.

**Sample Response** `200`: the `me` object shown in UC-AUTH-001, on its own (no `status`, no `tenants`).

**Counts:** none.

**Error codes:** `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-AUTH-004-01 | Reload keeps the session | Signed in | Reload the page | Same screen, rail shows name and profile | | e2e |
| TC-AUTH-004-02 | Effective permissions | User with profile `CONTADOR` | `GET /me` | `200` | `permissions` equals the profile's codes that the backend declares, sorted; no `*` | api |
| TC-AUTH-004-03 | No session | none | `GET /me` | `401 AUTH_UNAUTHENTICATED` | `XSRF-TOKEN` cookie is set | api |
| TC-AUTH-004-04 | No profile, no permissions | User without a profile | `GET /me` | `200`, empty `permissions` | A permission-checked endpoint answers `403 AUTH_FORBIDDEN` with `params.permission` | api |
| TC-AUTH-004-05 | `ADMIN` is explicit | User with `ADMIN` | `GET /me` | `200` | `permissions` equals every code the backend declares, one by one | api |
| TC-AUTH-004-06 | Unknown stored code is ignored | Profile row with a code outside the registry | `GET /me` | `200` | The code is absent | api |
| TC-AUTH-004-07 | Tenant isolation | Person in A and B with different profiles, signed in to A | `GET /me` | Tenant, user, profile and permissions of A only | This module has no by-id endpoint, so this replaces "id of another tenant gives 404": with tenant A bound, no row of B's users, profiles or sessions is visible, even for the same person | api |
| TC-AUTH-004-08 | Menu follows permissions | User without `account.read` | Open the application | The chart of accounts is not in the menu | Opening its route directly shows the no-access page | e2e |

---

## Implementation Status

| UC | Status |
|---|---|
| UC-AUTH-001 | Implemented (backend and web), except E6 |
| UC-AUTH-002 | Implemented (backend and web) |
| UC-AUTH-003 | Implemented (backend and web) |
| UC-AUTH-004 | Implemented (backend and web) |

Backend built on 2026-11-13 in `backend/modules/auth`, with the request checks in `backend/modules/platform`; every `api` test case above is a test named by its `TC` id. Not built yet:

- **UC-AUTH-001 E6, a flood limit by address.** It needs a counter shared by every instance (Redis) and its limits are not decided. Since 2026-11-16 the lock already bounds one address to 5 failed attempts per 15 minutes whatever the emails, so this limit is no longer what stops one address trying many emails; it only slows requests that do not fail. Before production, but no longer for that reason.
- **The cache of the session probe** (ADR-0006). The probe reads the database on every request, which is correct and immediate, only not cached.

The jobs that purge expired sessions, refresh tokens and lock rows were built on 2026-11-18 (`Housekeeping.kt`, nightly).

Web built on 2026-11-14 (`web/projects/web` for the sign-in screen, the company chooser and the menu; `web/projects/core` for the session, the shared renewal and the guards). Every `e2e` test case above is a Playwright spec named by its `TC` id (`web/e2e/auth.*.spec.ts`), run against the real local stack. Two notes on them:

- TC-AUTH-002-09: opening the chart sends two requests at once, so the e2e spec proves that two concurrent 401s share one renewal; the unit spec `web/projects/core/src/lib/session/session-renewal.spec.ts` proves it with three.
- The renewal across tabs (UC-AUTH-002 A1) uses the Web Locks API and is covered by TC-AUTH-002-12, which opens two tabs of one browser.

## Error Codes Used

| Code | HTTP | Used by |
|---|---|---|
| `AUTH_ACCOUNT_LOCKED` | 429 | UC-AUTH-001 |
| `AUTH_FORBIDDEN` | 403 | "Every authenticated request" |
| `AUTH_INVALID_CREDENTIALS` | 401 | UC-AUTH-001 |
| `AUTH_SESSION_EXPIRED` | 401 | UC-AUTH-002 |
| `AUTH_UNAUTHENTICATED` | 401 | UC-AUTH-002, UC-AUTH-004, "Every authenticated request" |
| `CSRF_TOKEN_INVALID` | 403 | UC-AUTH-001, UC-AUTH-002, UC-AUTH-003 |
| `RATE_LIMITED` | 429 | UC-AUTH-001 |
| `VALIDATION_FAILED` | 400 | UC-AUTH-001 |

## Permissions Summary

None of the four endpoints needs a permission code: sign-in is public, and the other three need only a session. `GET /api/v1/me` is where the codes of `PERMISSIONS.md` reach the web.

Audit actions written by this module (ADR-0010): `auth.sign_in`, `auth.sign_in_failed`, `auth.sign_in_locked`, `auth.sign_out`, `auth.session_revoked`.
