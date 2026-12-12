# UseCase-AUTH

## Module Overview

Authentication and the session: sign-in with email and password, the session cookies and their renewal (ADR-0006), sign-out, and the current user with their effective permissions (BR-APR-005). Backend module `auth`; on the web, the shell (sign-in screen, company chooser, session bootstrap, rail).

Two words are kept apart in this file (BR-AUTH-005). A **person** holds an email and a password, once for the whole platform. A **user** is that person inside one company (tenant), with a profile and an active flag. Most people have one user; a few, such as an outside accountant, have one in several companies. A session always belongs to one user, so to one company.

Written: UC-AUTH-001..004 (first slice: sign-in and the session) and UC-AUTH-005..014 (increment 1, 2026-11-20: the company's users, invitations by email, password reset and change, the profiles). Not written yet:

- Switching company inside a session. Until then the person signs out and signs in again.
- Editing a profile's permissions. Decided 2026-11-20: a company assigns the seeded profiles and does not edit them; editing can come later as its own use case.
- MFA, and platform staff access (ADR-0004).

**Passwords and links.** Only the person sets their password (BR-AUTH-006): through the link of an invitation when they have never had one (UC-AUTH-010), through a reset link they ask for (UC-AUTH-011, UC-AUTH-012), or while signed in (UC-AUTH-013). Links go out by email (ADR-0014), work once and expire (BR-AUTH-007); only a hash of their token is stored. A password set or changed ends the person's sessions in every company in the same transaction (the current one is kept on a change made while signed in).

**Invitations reveal nothing.** Inviting an email answers the administrator the same whether or not a person already has it, and the user stays "Pendiente" until the person accepts. A person who already has a password accepts by typing it, and the invitation never touches it.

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
| `auth_identity` | **platform, outside RLS** | One row per person: normalised email (unique across the platform, BR-AUTH-001) and password hash (Argon2id), empty for a person invited who has not set one yet |
| `auth_password_history` | **platform, outside RLS** | The hashes of the person's last 5 passwords, the current one included (BR-AUTH-002). Written only by the database functions that set a password |
| `auth_link_token` | **platform, outside RLS** | One row per link sent (BR-AUTH-007): hash of its token, kind (`INVITE` or `RESET`), person, and for an invitation the company and its user; creation, expiry, use and replacement times. Read and written only through definer functions |
| `auth_membership` | **platform, outside RLS** | Which person is a user of which company: person, tenant, tenant name, user id, active flag. A copy kept in step with `app_user` and `tenant` by database triggers; never written by the application |
| `auth_sign_in_throttle` | **platform, outside RLS** | One row per network address (a hash of it), failures, last failure, locked until (BR-AUTH-003). Expired rows are purged by a job. The other limits keep their counts here under keys of their own (a hash of the limit's name and its subject): the password checks of BR-AUTH-008 by address, and since slice 12d the co-signatures of BR-AUTH-010 by requester and by typed email, each with the company |
| `tenant` | RLS on its own id | Id and name. Written only by seeds until tenant provisioning is designed |
| `app_user` | tenant, RLS | A person's user in one company: the person, name, email (a copy for the company's own lists), profile (nullable), active flag, when the last invitation was sent and when the person accepted it (set once), permission version, standard columns. One row per tenant and person (BR-AUTH-005). Written by UC-AUTH-007..010 |
| `profile` | tenant, RLS | Code and name, `origin` (`SEEDED`: seeded per tenant from `PERMISSIONS.md`, "Seeded profiles", never changed by the application; `CUSTOM`: a copy the company made, since slice 23b, BR-AUTH-012), `based_on_id` (the profile a custom one was copied from), `active`, standard columns. The application inserts custom profiles and changes their name and `active`; never a seeded one, never deletes (`profile_guard`) |
| `profile_permission` | tenant, RLS | One row per permission code a profile grants. The application inserts and deletes the rows of custom profiles only (`profile_permission_guard`) |
| `co_signature` | tenant, RLS | One row per co-signature that succeeded (UC-AUTH-015, BR-AUTH-011): the proof (a random UUID v4), the purpose, the requester and the co-signer (users of the company, never the same), the bound values (`jsonb`), the reason, creation and expiry (5 minutes), and the one document that used it (type, id, line), set once. No delete; the database refuses any other change. No secret: the password reaches no row |
| `auth_session` | tenant, RLS | One row per sign-in (the refresh-token family): user, sign-in time, absolute limit, revocation time and reason. Revoking is one-way: the database refuses to change a revoked session |
| `auth_refresh_token` | tenant, RLS | Token hash, session, issue time, idle expiry, time it was used (set once: the database refuses to clear it). A session has at most one token that was never used |

Sign-in runs before any tenant is bound, so it reads outside RLS in two places, both recorded as exceptions in ADR-0004 (amended 2026-11-12): the person by email (with the password hash), and the companies where that person is an active user. The second read cannot come from `app_user`: under forced RLS not even a function owned by the table owner reads it across tenants (verified 2026-11-13), which is why `auth_membership` exists. The application has no grant on the platform tables; it calls two functions that return the rows of one email or one person. Their design comes with the migrations and is reviewed by `db-reviewer`.

## Actors

| Actor | Description |
|---|---|
| Visitor | A person who is not signed in, including one who holds an invitation or reset link |
| Signed-in user | Any user with a session, whatever the profile |
| Administrator | A user whose profile grants the `user.*` and `profile.read` codes (`ADMIN` in the seeds) |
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
| Users table columns: Usuario (avatar initials, name and email), Perfil (name and description), Estado (L6810) | UC-AUTH-005 | same for name, email, profile name and status; deliberate: no avatar (the design system has no avatar component, and the name is the identification) |
| Header "Usuarios, perfiles y autorizaciones" with the session's name, profile and level chips (L6808) | UC-AUTH-005 | deliberate: the session's user and profile are in the rail on every screen; the title loses "autorizaciones" until UC-APR brings the plans |
| Users table columns Código, Área and Nivel, the profile's description (L6810), and the profile options' "name · area · level" (L7009) | none | deliberate for Código: sign-in is by email (BR-AUTH-001); deferred for area, level and description: a profile here has a code and a name (`PERMISSIONS.md`), and levels belong to the approval plans (UC-APR) |
| Estado ACTIVO or INACTIVO (L6810) | UC-AUTH-005 | same, plus `PENDING` ("Pendiente", with "Vence el …") until the person accepts, and "Invitación vencida" once its link expired |
| KPI tiles: users and active users, profiles, active plans, "RBAC" (L6810) | UC-AUTH-005 | deliberate: the list shows how many users it holds ("Coinciden" when filtered) and the status filter gives the active ones; the profiles tab shows them all; the plans tile waits for UC-APR, the "RBAC" tile is static text |
| "+ Nuevo usuario" and the form: Nombre completo, Correo, Perfil (all required) (L7010, L7011) | UC-AUTH-007, UC-AUTH-008 | same; deliberate: the email is checked for format and for being a user of the company already (the winning save checks neither, L7012), and it cannot be edited afterwards, because it is the person's (BR-AUTH-001) |
| Form field "Código / usuario", required, unique (L7011, L7012) | none | deliberate: sign-in is by email |
| Form field "Sucursal / agencia predeterminada" (L7011) | none | deliberate (decided with the design of increment 7d, 2026-11-26): not ported. Its only readers are the POS header and the sales postings (L7002, L3959, L7006); from 7d a cash sale's branch is its cashier's open cash session's, and the issue page proposes that branch (BR-SAL-016, `UseCase-POS.md`) |
| Form field "Contraseña temporal", four digits shown in clear and in an alert (L7011, L7012) | UC-AUTH-007, UC-AUTH-010 | deliberate: never ported; the person sets their own password from the invitation's link (BR-AUTH-006) |
| Create default profile `VENTAS_AUX` (L7011, L6958) | UC-AUTH-007 | deliberate: no default, the administrator picks one; `VENTAS_AUX` is not seeded (`PERMISSIONS.md`) |
| "Editar" with the Estado select Activo/Inactivo, so a user can even be created inactive (L6810, L7011) | UC-AUTH-008 | same for Editar; deliberate: no Estado in the form: an invitation makes a pending user, and deactivating is its own action that asks first and ends the user's sessions at once (A1); a user cannot deactivate themselves or change their own profile (BR-AUTH-009) |
| No log of a user created or edited (L7012; the log calls of L6896 are superseded) | UC-AUTH-007, UC-AUTH-008 | deliberate: audited (ADR-0010) |
| "Simular perfil" switches the session to another user's profile without a password, the button reads "Sesión activa" on one's own row, and it logs `CAMBIO_PERFIL_DEMO` (L6807, L6810) | none | deliberate: never ported: it would give a user another profile's permissions with no password and no change on the server, against BR-APR-005 (the server decides) |
| No delete of a user (L6810) | none | same: a user is deactivated, never deleted |
| No reset button and no email anywhere; the edit form's temporary password overwrites the person's password (L7011-7012) | UC-AUTH-011, UC-AUTH-012, UC-AUTH-013 | deliberate: reset by a link the person asks for, change while signed in; no administrator sets a password (BR-AUTH-006, ADR-0014) |
| Tab "Perfiles y permisos": cards with name, area, level, description and up to six permission chips plus "+N", and a matrix of 15 functions by six profiles, read only (L6811, L6814) | UC-AUTH-014 | same, read only; deliberate: one card per profile of the company with every permission that takes effect (declared by the backend, UC-AUTH-004 A2), grouped by what it applies to, no "+N"; deferred: area, level and description (as above) and the side-by-side matrix, which can come with editing profiles (decided 2026-11-20: not now) |
| Tabs "Planes de autorización" and "Segregación de funciones" (L6815, L6816) | UC-APR-001 | same, read only (slice 23a): the tabs of "Usuarios y perfiles" for `approval_plan.read`; deliberate: the plans the engine runs, not V136's eight text plans (UseCase-APR.md, "Prototype parity") |

---

## Use Cases by Actor

### Visitor Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-AUTH-001 | Sign in | `POST /api/v1/auth/sign-in` | none (public) | BR-AUTH-001, BR-AUTH-003, BR-AUTH-004, BR-AUTH-005, BR-APR-006 |
| UC-AUTH-010 | Accept an invitation | `POST /api/v1/auth/invitations/accept` | none (public, the link) | BR-AUTH-002, BR-AUTH-005, BR-AUTH-006, BR-AUTH-007, BR-AUTH-008 |
| UC-AUTH-011 | Ask for a reset link | `POST /api/v1/auth/password-reset` | none (public) | BR-AUTH-004, BR-AUTH-007, BR-AUTH-008 |
| UC-AUTH-012 | Set a new password with the link | `POST /api/v1/auth/password-reset/confirm` | none (public, the link) | BR-AUTH-002, BR-AUTH-006, BR-AUTH-007 |

### Signed-in user Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-AUTH-003 | Sign out | `POST /api/v1/auth/sign-out` | none (session) | none (ADR-0006, ADR-0010) |
| UC-AUTH-004 | Get the current user and permissions | `GET /api/v1/me` | none (session) | BR-APR-005, BR-APR-006 |
| UC-AUTH-013 | Change my password | `POST /api/v1/me/password` | none (session) | BR-AUTH-002, BR-AUTH-006, BR-AUTH-007, BR-AUTH-008 |
| UC-AUTH-015 | A supervisor co-signs an operation on another user's screen | `POST /api/v1/auth/co-signatures` | none (session); the purpose names the requester's and the co-signer's codes | BR-AUTH-010, BR-AUTH-011, BR-AUTH-004 |

### Administrator Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-AUTH-005 | List the company's users | `GET /api/v1/users` | `user.read` | BR-AUTH-004, BR-APR-005 |
| UC-AUTH-006 | Get a user | `GET /api/v1/users/{id}` | `user.read` | BR-APR-005 |
| UC-AUTH-007 | Invite a user | `POST /api/v1/users` | `user.create` | BR-AUTH-001, BR-AUTH-004, BR-AUTH-005, BR-AUTH-006, BR-AUTH-007, BR-APR-005 |
| UC-AUTH-008 | Change a user | `PATCH /api/v1/users/{id}` | `user.update` | BR-AUTH-007, BR-AUTH-009, BR-APR-005 |
| UC-AUTH-009 | Send the invitation again | `POST /api/v1/users/{id}/invitation` | `user.create` | BR-AUTH-007, BR-APR-005 |
| UC-AUTH-014 | List the profiles and what they grant | `GET /api/v1/profiles` | `profile.read` | BR-APR-005, BR-APR-006 |
| UC-AUTH-016 | Copy a profile as one of the company's own | `POST /api/v1/profiles` | `profile.update` | BR-AUTH-012, BR-AUTH-013, BR-APR-005 |
| UC-AUTH-017 | Change a custom profile's name and codes | `PUT /api/v1/profiles/{id}` | `profile.update` | BR-AUTH-012, BR-AUTH-013, BR-AUTH-009, BR-APR-005 |
| UC-AUTH-018 | Deactivate a custom profile | `POST /api/v1/profiles/{id}/deactivate` | `profile.update` | BR-AUTH-012 |
| UC-AUTH-019 | Reactivate a custom profile | `POST /api/v1/profiles/{id}/reactivate` | `profile.update` | BR-AUTH-012 |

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

**Web, ADR-0024 1g (2026-12-08):** the menu is V231's rail (`MENU22` L14399 with its later patches): 15 groups in V231's order and labels (`web/projects/web/src/app/shell/rail.ts`), our screens with no V231 slot at the end of the nearest group. A screen not built is greyed with "Próximamente", shown only to a user who holds at least one permission; one that names codes (the pricing group's, ADR-0024 1h: `stock_cost.read`, and `sale_price.update` for "Modificar precios") only to a user who holds them all, so a group stays hidden from whoever may open nothing in it.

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

### UC-AUTH-005: List the company's users

**Goal:** The administrator sees who can enter the company, with what profile, and who has not accepted an invitation yet.

**Description:** Lists the users of the session's company, by name, with their profile and status. A user is `PENDING` from the invitation until the person accepts it, `ACTIVE` afterwards, and `INACTIVE` when deactivated (at any point). Whether an invited email already belonged to a person is never shown.

| Field | Value |
|---|---|
| Primary Actor | Administrator |
| Trigger | Opens "Usuarios y perfiles" |

**Preconditions:** Permission `user.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-AUTH-004 (a pending user looks the same whether or not the person existed), BR-APR-005

**Prototype:** tab "Usuarios" of `VISTAS.seguridadUsuarios` L6817 (table L6810). Differences: "Prototype parity" above.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Administrator | Opens "Usuarios y perfiles"; the tab "Usuarios" is shown |
| 2 | Web | Sends `GET /api/v1/users` with the sort, filters and page in the address bar |
| 3 | System | Validates the parameters, then reads the company's users under RLS in the requested order, with their profile, one row more than the page |
| 4 | System | Answers `200` with the items, `hasNext` and `total` |
| 5 | Web | Shows a table: Usuario (name and email), Perfil, Estado ("Activo", "Pendiente", "Inactivo"); a pending user also shows until when the invitation works, or "Invitación vencida". The header says how many users the company has |

#### Error Flows

**E1: Unknown sort field or filter** (at Step 3) [api] `SORT_FIELD_INVALID`, `QUERY_PARAM_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `400` with `params.field` and `params.allowed`, or `params.param` |

**E2: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `user.read` |
| 2 | Web | The menu has no "Usuarios y perfiles" for a user without `user.read` |

#### Alternative Flows

**A1: Filtered** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Administrator | Picks a status or a profile, or types in "Buscar" |
| 2 | System | Lists only the matching users; with none, the web says no user matches and offers to clear the filters |

#### API Endpoint

`GET /api/v1/users`: offset mode (a company has tens to a few hundred users).

**Query parameters:** `sort` (default `name`; whitelist `name`, `email`, `createdAt`; the id is always the last key); `status` (`PENDING`, `ACTIVE`, `INACTIVE`, repeatable); `profileId` (UUID); `q` (case-insensitive, in the name or the email, at most 100 characters); `page`, `size`.

**Sample Response** `200`

```json
{
  "items": [
    {
      "id": "0193c1a0-0000-7000-8000-000000000201",
      "name": "Ana López",
      "email": "ana@example.test",
      "profile": { "id": "0193c1a0-0000-7000-8000-000000000101", "code": "CONTADOR", "name": "Contador" },
      "status": "PENDING",
      "invitationExpiresAt": "2026-11-23T15:00:00Z",
      "acceptedAt": null,
      "createdAt": "2026-11-20T15:00:00Z",
      "createdBy": "0193c1a0-0000-7000-8000-000000000200",
      "updatedAt": "2026-11-20T15:00:00Z",
      "updatedBy": "0193c1a0-0000-7000-8000-000000000200",
      "version": 1
    }
  ],
  "page": { "size": 50, "hasNext": false, "total": 1 }
}
```

`invitationExpiresAt` is set only while the user is `PENDING`: the time the last invitation's link stops working (BR-AUTH-007), possibly already past. `profile` is null for a user without one (BR-APR-006).

**Counts:** `total` is a COUNT (justified: one company's users, in the hundreds at most, read when an administrator opens the screen; db/CLAUDE.md, "Counters", rule 5).

**Error codes:** `SORT_FIELD_INVALID` (400), `QUERY_PARAM_INVALID` (400), `PAGE_SIZE_INVALID` (400), `AUTH_FORBIDDEN` (403).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-AUTH-005-01 | See the users | Administrator of the demo company | Open "Usuarios y perfiles" | The table lists the company's users with profile and status | Name, email, profile and an "Activo" tag on each seeded user | e2e |
| TC-AUTH-005-02 | Default order and a tie | Users "Beatriz", "ana" and two named "Carlos" | `GET /users` | `200` | Ordered by name case-insensitively, then id; `total` 4 plus the caller | api |
| TC-AUTH-005-03 | Sort by email descending, invalid sort | Several users | `sort=-email`; then `sort=password` | `200` ordered by email descending; then `400 SORT_FIELD_INVALID` | `params.allowed` is `name`, `email`, `createdAt` | api |
| TC-AUTH-005-04 | Filters | An active, a pending and an inactive user, two profiles | `status=PENDING`, `status=INACTIVE&status=PENDING`, `profileId`, `q=LÓPEZ`, an unknown parameter | Only the matching users; the unknown parameter gives `400 QUERY_PARAM_INVALID` | `total` follows the filter | api |
| TC-AUTH-005-05 | Tenant isolation | A person with users in A and B, named differently in each | `GET /users` as A's administrator | Only A's users | The shared person appears once, with A's name and profile; no row of B | api |
| TC-AUTH-005-06 | No permission | User without `user.read` | `GET /users` | `403 AUTH_FORBIDDEN` | `params.permission` is `user.read` | api |
| TC-AUTH-005-07 | A pending user reveals nothing | Two invitations: an email nobody has, and the email of a person who is a user of another company | `GET /users` | Both `PENDING` | The two items have the same fields and differ only in ids, names, emails and times | api |

### UC-AUTH-006: Get a user

**Goal:** The administrator opens one user to change it.

**Description:** Returns one user of the company, with its version as `ETag` for the next change.

| Field | Value |
|---|---|
| Primary Actor | Administrator |
| Trigger | Opens a user from the list, or follows a link to it |

**Preconditions:** Permission `user.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-APR-005

**Prototype:** "Editar" opens the form with the user's data (L6810, L7011).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/users/{id}` |
| 2 | System | Reads the user under RLS with its profile |
| 3 | System | Answers `200` with the user (same object as an item of UC-AUTH-005) and `ETag: "<version>"` |

#### Error Flows

**E1: Unknown id or another company's** (at Step 2) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `404`, the same for an id of another company and an id that does not exist |

**E2: No permission** (at Step 2) [api] `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `user.read` |

#### Alternative Flows

**A1: The user was changed by someone else meanwhile** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | A later change answers `412 VERSION_CONFLICT` (UC-AUTH-008); the web reads the user again with this endpoint |

#### API Endpoint

`GET /api/v1/users/{id}`. **Sample Response** `200`, `ETag: "1"`: one item of UC-AUTH-005.

**Error codes:** `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-AUTH-006-01 | Read a user | An active user with a profile | `GET /users/{id}` | `200` | Every field of the sample; `ETag` equals `version` | api |
| TC-AUTH-006-02 | Tenant isolation | A user of tenant B | `GET /users/{id}` as A's administrator; then a random id | `404 RESOURCE_NOT_FOUND` twice | Same status and body (except `traceId`) | api |
| TC-AUTH-006-03 | No permission | User without `user.read` | `GET /users/{id}` | `403 AUTH_FORBIDDEN` | | api |

### UC-AUTH-007: Invite a user

**Goal:** The administrator gives a person access to the company with a profile, and the person receives a link to accept.

**Description:** Creates the user of the company for an email, in status `PENDING`, and sends an invitation by email (ADR-0014). If no person has that email, one is created with no password: the link lets them set their first one (BR-AUTH-006). If a person already has it (a user of another company), the same person is used and their password is never touched: the link lets them accept by typing it. The administrator gets the same answer in both cases (BR-AUTH-004).

| Field | Value |
|---|---|
| Primary Actor | Administrator |
| Trigger | Clicks "Invitar usuario" in "Usuarios y perfiles" |

**Preconditions:** Permissions `user.read` and `user.create`. The profile is one of the company's.

**Postconditions (Success):** The user exists with status `PENDING`, the chosen profile, `version` 1 and `createdBy` the caller. A link of kind `INVITE` exists for the person and this company, valid 72 hours (BR-AUTH-007); only its hash is stored. One email is queued for the address, in the same transaction. An `audit_event` `user.invite` holds the name, the email and the profile, never the link.

**Rules:** BR-AUTH-001, BR-AUTH-004, BR-AUTH-005, BR-AUTH-006, BR-AUTH-007, BR-APR-005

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

**A1: The email belongs to a person already** (at Step 6) (BR-AUTH-004, BR-AUTH-005)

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

### UC-AUTH-009: Send the invitation again

**Goal:** The administrator sends a fresh link to a person who has not accepted yet, because the first expired or was lost.

**Description:** Only for a `PENDING` user. Creates a new link valid 72 hours, which replaces the previous one (BR-AUTH-007), and queues the email again.

| Field | Value |
|---|---|
| Primary Actor | Administrator |
| Trigger | Clicks "Reenviar invitación" on a pending user |

**Preconditions:** Permissions `user.read` and `user.create`. The web holds the user's version.

**Postconditions (Success):** A new `INVITE` link exists for the person and the company, the previous one no longer works, one email is queued, the user's invitation time is now and `version` is one higher. An `audit_event` `user.invitation_resend`.

**Rules:** BR-AUTH-007, BR-APR-005

**Prototype:** none (the prototype sends no email).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Administrator | Clicks "Reenviar invitación" on a user shown "Pendiente" or "Invitación vencida" |
| 2 | Web | Sends `POST /api/v1/users/{id}/invitation` with `If-Match` |
| 3 | System | Reads the user with a lock, checks the version and that the user is active and has not accepted |
| 4 | System | In one transaction: a new link (72 hours) that replaces the person's earlier live invitation link for this company; the email, with the template that fits whether the person has a password now; the user's invitation time and version; the `audit_event` `user.invitation_resend` |
| 5 | System | Answers `200` with the user (new `invitationExpiresAt`) and the new `ETag` |
| 6 | Web | Shows "Se reenvió la invitación a {email}." |

#### Error Flows

**E1: The user is not pending** (at Step 3) `AUTH_USER_NOT_PENDING` (BR-AUTH-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The person already accepted, or the user is inactive (reactivate first). Answers `409` with `params.status`; nothing is sent |
| 2 | Web | Offers "Reenviar invitación" only on pending users |

**E2: Stale or missing version, unknown id** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412`, `428` or `404`; nothing is sent. A repeated click with the old version gets `412`, so it cannot send two emails |

**E3: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `user.create` |

#### Alternative Flows

**A1: The person set a password elsewhere meanwhile** (at Step 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Accepted another company's invitation since the first email: the new email uses the template for a person with a password |

#### API Endpoint

`POST /api/v1/users/{id}/invitation`: an action. **`If-Match` required**; no body, no `Idempotency-Key` (the version makes a repeat fail).

**Headers Required:** `If-Match`, `X-XSRF-TOKEN`.

**Sample Response** `200`, `ETag: "2"`: the user as in UC-AUTH-006.

**Error codes:** `AUTH_USER_NOT_PENDING` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-AUTH-009-01 | Resend on screen | A pending user | "Reenviar invitación" | Toast shown | The catcher holds a second message to the email | e2e |
| TC-AUTH-009-02 | The new link replaces the old | A pending user, clock moved 80 h (the first link expired) | `POST .../invitation` | `200`, `version` +1 | New `invitationExpiresAt`; the old link answers `AUTH_LINK_INVALID`, the new one works (UC-AUTH-010); one more queued email; `user.invitation_resend` | api |
| TC-AUTH-009-03 | Not pending | An accepted user; an inactive pending user | `POST .../invitation` | `409 AUTH_USER_NOT_PENDING` both | `params.status` `ACTIVE`, `INACTIVE`; nothing queued | api |
| TC-AUTH-009-04 | Stale version, other company, no permission | A pending user | Old `If-Match`; B's user; a caller without `user.create` | `412`; `404`; `403` | Nothing queued | api |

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

**Rules:** BR-AUTH-002, BR-AUTH-005, BR-AUTH-006, BR-AUTH-007, BR-AUTH-008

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

#### Alternative Flows

**A1: The person already has a password** (at Step 4) (BR-AUTH-005, BR-AUTH-006)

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

### UC-AUTH-011: Ask for a reset link

**Goal:** A person who forgot the password gets a link to set a new one.

**Description:** The visitor types an email. The answer is the same whether or not the email is registered (BR-AUTH-004). When it belongs to a person who has a password and is an active user of some company, the system queues an email with a link valid 60 minutes, which replaces the person's earlier live reset links (BR-AUTH-007). Requests are limited per network address and per person (BR-AUTH-008).

| Field | Value |
|---|---|
| Primary Actor | Visitor |
| Trigger | Clicks "¿Olvidó su contraseña?" on the sign-in screen and submits an email |

**Preconditions:** The browser has the `XSRF-TOKEN` cookie.

**Postconditions (Success):** When the person qualifies and is under the per-person limit: a `RESET` link exists, the earlier live ones do not work, one email is queued, and an `audit_event` `auth.password_reset_requested` exists in each company where the person is an active user (actor: system; entity: the user). Otherwise nothing is written apart from the address's count. The caller cannot tell the cases apart.

**Rules:** BR-AUTH-004, BR-AUTH-007, BR-AUTH-008

**Prototype:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Visitor | On "¿Olvidó su contraseña?", types the email and clicks "Enviar enlace" |
| 2 | Web | Sends `POST /api/v1/auth/password-reset` with `email` |
| 3 | System | Checks the XSRF header and validates the body (`email` required, at most 254 characters) |
| 4 | System | Claims one request of the address's reset limit (BR-AUTH-008); every request counts |
| 5 | System | Normalises the email and looks for the person; continues only if the person has a password and is an active user of at least one company |
| 6 | System | Under the person's limit (3 links in 60 minutes), in one transaction: the `RESET` link (60 minutes) replacing the earlier live ones, the email "Restablecer su contraseña" with `{web}/restablecer#t={token}`, and `auth.password_reset_requested` in each of the person's companies |
| 7 | System | Answers `202` with no body, in every case |
| 8 | Web | Shows "Si el correo está registrado, le enviamos un enlace. Vence en 60 minutos." |

#### Error Flows

**E1: Too many requests from the address** (at Step 4) `RATE_LIMITED` (BR-AUTH-008)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The sixth request in 15 minutes, and every request while the address is held: `429` with `params.retryAfterSeconds` and `Retry-After`. It depends on the address only, so it reveals nothing about the email |
| 2 | Web | Shows "Demasiadas solicitudes. Intente de nuevo en {minutes} minutos." |

**E2: Invalid body, missing XSRF header** (at Step 3) [api] `VALIDATION_FAILED`, `CSRF_TOKEN_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` with the field error, or `403`; nothing is counted |

#### Alternative Flows

**A1: Nobody to send to** (at Step 5) (BR-AUTH-004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Unknown email, a person invited who never set a password (the invitation is their way in), or a person with no active user anywhere: nothing is sent; the security log gets the action and the address, never the email (as UC-AUTH-001, "Open points"). Answers `202` |

**A2: Over the person's limit** (at Step 6) (BR-AUTH-008)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A fourth link in 60 minutes is not created and nothing is sent; answers `202` |

#### API Endpoint

`POST /api/v1/auth/password-reset`: public; `202 Accepted`, no body.

**Headers Required:** `Content-Type: application/json`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "email": "ana@example.test" }
```

**Email:** subject "Restablecer su contraseña de BBA CORE"; the link and its expiry, and a line saying to ignore the email if the person did not ask. Template `auth/password-reset`.

**Error codes:** `RATE_LIMITED` (429), `VALIDATION_FAILED` (400), `CSRF_TOKEN_INVALID` (403).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-AUTH-011-01 | Ask on screen | A demo user, local mail catcher | "¿Olvidó su contraseña?", the email | The confirmation text | The catcher holds a message with a link to `/restablecer` | e2e |
| TC-AUTH-011-02 | A registered person | A person with users in A and B | `{email}` | `202` | One queued email with template `auth/password-reset`; a `RESET` link expiring 60 min after the clock whose hash matches the email's token; `auth.password_reset_requested` in A and in B; no token in either | api |
| TC-AUTH-011-03 | The same answer for nobody | Unknown email; a person invited who never set a password; a person whose only user is inactive; a registered person | `{email}` each | `202` four times | Status, headers and body identical; nothing queued for the first three | api |
| TC-AUTH-011-04 | Per-person limit | A registered person | Four requests from four addresses; then the clock moves 61 min and one more | `202` five times | Three emails, then none, then one; only the last link works | api |
| TC-AUTH-011-05 | Per-address limit | One address | Six requests for six unknown emails | Five `202`, then `429 RATE_LIMITED` with `Retry-After` | Sign-in from that address still answers normally | api |
| TC-AUTH-011-06 | A new link replaces the previous one | A registered person | Two requests | `202` twice | The first link answers `AUTH_LINK_INVALID` at UC-AUTH-012; the second works | api |
| TC-AUTH-011-07 | Invalid body, no XSRF header | none | No `email`; an extra field; no header | `400 VALIDATION_FAILED`; `400`; `403 CSRF_TOKEN_INVALID` | The address's count unchanged | api |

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

### UC-AUTH-014: List the profiles and what they grant

**Goal:** The administrator sees each profile's permissions before assigning it.

**Description:** Lists the company's profiles with the permission codes each grants (only codes the backend declares, as in UC-AUTH-004) and how many users hold it. Read only: the seeded profiles are assigned, not edited (decided 2026-11-20); since slice 23b (UC-AUTH-016..019, BR-AUTH-012) each profile also carries `origin` (`SEEDED` or `CUSTOM`), `basedOnId` (the profile a custom one was copied from), `active` and `version` (the `ETag` of the edit), and an inactive profile is listed but not offered to UC-AUTH-007 and UC-AUTH-008.

| Field | Value |
|---|---|
| Primary Actor | Administrator |
| Trigger | Opens the tab "Perfiles y permisos", or the profile picker of UC-AUTH-007 and UC-AUTH-008 |

**Preconditions:** Permission `profile.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-APR-005, BR-APR-006

**Prototype:** tab "Perfiles y permisos" (L6814, matrix L6811). Differences: "Prototype parity" above.

**Web, revised with slice 23a (2026-12-07):** "Usuarios y perfiles" shows each tab only to a user who may open it: "Usuarios" with `user.read`, "Perfiles y permisos" with `profile.read`, and the two tabs of UC-APR-001, "Planes de autorización" (`/usuarios/planes`) and "Segregación de funciones" (`/usuarios/segregacion`), with `approval_plan.read`; the menu entry "Planes de autorización" opens the first of them, so an auditor without `user.read` reaches only those two.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Administrator | Opens "Perfiles y permisos" |
| 2 | Web | Sends `GET /api/v1/profiles` |
| 3 | System | Reads the company's profiles under RLS, each with its declared permission codes sorted and its count of users that are not inactive |
| 4 | System | Answers `200` with the profiles ordered by name, then id |
| 5 | Web | Shows one card per profile: its name and code, its user count, and its permissions grouped by what they apply to ("Catálogo de cuentas": "Ver", "Crear"); an unknown code shows raw |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `profile.read` |
| 2 | Web | No "Perfiles y permisos" tab without `profile.read`; the invite dialog cannot be opened without it |

#### Alternative Flows

**A1: A profile with no permissions** (at Step 5) (BR-APR-006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | The card says it grants nothing |

#### API Endpoint

`GET /api/v1/profiles`: not paged (a company has about ten profiles); no sort parameter, the order is fixed (name, then id); no filters.

**Sample Response** `200`

```json
{
  "items": [
    { "id": "0193c1a0-0000-7000-8000-000000000105", "code": "AUDITOR", "name": "Auditor", "permissions": ["account.read", "audit.read", "journal.read"], "userCount": 1 }
  ]
}
```

**Counts:** `userCount` is a COUNT grouped by profile (justified: one company's users, hundreds at most, read when the tab opens; db/CLAUDE.md, "Counters", rule 5).

**Error codes:** `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-AUTH-014-01 | See the profiles | Administrator | Open "Perfiles y permisos" | A card per seeded profile with its permissions | The tab is in the URL; the `AUDITOR` card lists "Bitácora" with "Ver" | e2e |
| TC-AUTH-014-02 | Order, codes and counts | Profiles "Zeta" and "Alfa" with codes, one stored code the backend does not declare; an active, a pending and an inactive user of "Alfa" | `GET /profiles` | `200` | "Alfa" first; `permissions` sorted, without the unknown code; "Alfa" `userCount` 2 | api |
| TC-AUTH-014-03 | Tenant isolation, no permission, a parameter | Profiles in A and B | As A's administrator; as a user without `profile.read`; `?sort=name` | Only A's profiles; `403 AUTH_FORBIDDEN`; `400 QUERY_PARAM_INVALID` | | api |

---

### UC-AUTH-015: A supervisor co-signs an operation on another user's screen

**Goal:** A supervisor authorises one operation of another user (the requester) on the requester's own screen, without signing in there.

**Description:** The requester's screen asks the supervisor for their email, their password and a reason (c-66 a: a price other than the list, a manual discount; slice 15 adds its own). The server checks the requester's request first, then the supervisor's credentials and permission under two limits of their own, the requester's and the pair's (BR-AUTH-010, revised 2026-12-07), and keeps a proof that the requester's next request uses once (BR-AUTH-011). Each operation is a **purpose**, declared by the module that owns it (`auth.api.CoSignPurpose`): it reads the request's `subject`, checks it for the requester, and states the values the proof binds and the permission the co-signer needs. A later purpose is a new declaration, never a new endpoint. Since slice 12d stage 3 (built 2026-12-07) `sales` declares `PRICE_OVERRIDE` (subject `branchId`, `customerId`, `productId`, `quantity`, `unitPrice`; bound with the server's `listPrice`, refused at the list price with `NOT_ALLOWED_VALUE` on `subject.unitPrice`) and `SALE_DISCOUNT` (subject `branchId`, `customerId`, `subtotal`, `discount`, the discount below the subtotal), each for `sale.create` and co-signed with `price_override.approve` (BR-SAL-023; UC-SAL-003 consumes them, TC-SAL-003-35..37).

| Field | Value |
|---|---|
| Primary Actor | Signed-in user (the requester), with a supervisor beside them (the co-signer) |
| Trigger | The requester's screen needs an authorisation (stage 3: "Autorización del supervisor" on a sale line or the discount) |

**Preconditions:** A session (checks 1 to 3 of "Every authenticated request"; no permission: the purpose names the requester's and the co-signer's codes, the stated exception of `PERMISSIONS.md`).

**Postconditions (Success):** A `co_signature` row, unused, expiring 5 minutes after it was made; an `audit_event` `auth.cosign` (INFO) in the company, actor the requester, entity the proof, `after` `{purpose, cosignerId, bound, reason, expiresAt}`; both attempts given back. No session, cookie or token is made, and no session is touched.

**Postconditions (Failure):** Nothing is created. A failure at steps 6 and 7 stays counted on both limits and on the email's alert count (A3) and writes `auth.cosign_failed` (WARNING) in the company, actor the requester; a limit's stop writes it too, and counts on nothing.

**Rules:** BR-AUTH-010, BR-AUTH-011, BR-AUTH-004

**Prototype:** none (V136's till cannot change a price, L11464).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Supervisor | Types "Correo", "Contraseña" and "Motivo" in the requester's dialog and confirms |
| 2 | Web | Sends `POST /api/v1/auth/co-signatures` with `purpose`, `subject`, `reason`, `email` and `password`, and clears the password field at once |
| 3 | System | Validates the body (E1); checks the requester holds the purpose's own code (E2); asks the purpose's owner to read and check `subject` for the requester, which answers the bound values and the co-signer's code (E2). Nothing is counted |
| 4 | System | Refuses an email that is the requester's own, or names the requester's own person (E3), uncounted |
| 5 | System | Claims one attempt on the requester's limit, then one on the pair's, the requester with the email (BR-AUTH-010: 5 and 3 failures in 15 minutes). Both are keyed on the requester's person, never the company or the session's user, so one person in several companies has one budget. The email counts on the person it names, so every spelling of one person's email shares it, and as typed when it names nobody. A limit in force refuses (E5) |
| 6 | System | Checks the password against the person the email names, with the same work for an unknown email (BR-AUTH-004) |
| 7 | System | Finds the person's user in this company: active, accepted, and granted the co-signer's code now (`auth.api.UserGrants`' test) (E4) |
| 8 | System | In one transaction: inserts the proof (a random UUID v4, `expires_at` 5 minutes after the application's clock) and writes `auth.cosign`; then gives both attempts back |
| 9 | System | Answers `201` with `{id, purpose, expiresAt, cosigner: {id, name}, bound}` |
| 10 | Web | Keeps only `id` on the line or the document it authorises, and sends it with the operation (stage 3: UC-SAL-003, which consumes it, BR-AUTH-011) |

#### Error Flows

**E1: Body not valid** (at Step 3) `VALIDATION_FAILED` (400)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` with the body's field errors: `purpose` `REQUIRED` or `NOT_ALLOWED_VALUE` (no such purpose; answered alone, since there is nothing to read the subject against); `subject` `REQUIRED`, and `UNKNOWN_FIELD` for a field of `subject.` the purpose does not take; `reason` `REQUIRED`, `TOO_SHORT` (5), `TOO_LONG` (200) or `INVALID_FORMAT` (a control character or a line break); `email` `REQUIRED` or `TOO_LONG` (254); `password` `REQUIRED` or `TOO_LONG` (128); `UNKNOWN_FIELD`. The purpose's own field errors in `subject.` (a value out of range, say) come only once the body is clean and the requester may ask, in a second answer (step 3's order). Nothing counted |

**E2: The requester may not ask, or the subject is refused** (at Step 3) `AUTH_FORBIDDEN` (403), or the purpose's own codes

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Without the purpose's requester code: `403 AUTH_FORBIDDEN` with `params.permission`. A subject the purpose refuses answers the purpose's code (stage 3: `VALIDATION_FAILED` for a price equal to the list). Nothing counted |

**E3: The requester's own email** (at Step 4) `AUTH_COSIGN_SELF` (422) (BR-AUTH-010, BR-APR-002, BR-APR-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422`, before the password is looked at; nothing counted, nothing audited. The administrator is bound like anyone else |
| 2 | Web | "No puede autorizar su propia operación." |

**E4: Not authorised** (at Steps 6 and 7) `AUTH_COSIGN_REFUSED` (422) (BR-AUTH-010, BR-AUTH-004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown email, a wrong password, a person with no user here, a user inactive or not yet accepted, and a user whose profile lacks the co-signer's code all answer the same `422` with no params: never `401`, which the web reads as the end of the session. Both attempts stay counted, the one that reaches a limit included, and the failure counts toward the email's alert (A3) |
| 2 | System | `auth.cosign_failed` (WARNING), actor the requester, entity the co-signer's user when this company has one (`USER`, else no entity), `after` `{purpose, reason}`: `NOT_A_USER` for an unknown email and for a person with no user here alike, so this company's audit never tells whether an email exists elsewhere; otherwise `WRONG_PASSWORD`, `INACTIVE` or `NOT_PERMITTED`. The typed email and the password are never recorded |
| 3 | Web | "No se pudo autorizar. Verifique el correo y la contraseña del supervisor." and clears the password |

**E5: A limit in force** (at Step 5) `AUTH_COSIGN_LOCKED` (429) (BR-AUTH-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The requester has 5 failures in the window, in any company, or 3 naming this email: `429` with `params.retryAfterSeconds` and `params.scope` `REQUESTER` or `PAIR`, and the `Retry-After` header; the password is not checked. A requester's claim made before the pair's stop is given back. `auth.cosign_failed` with `after.reason` `LOCKED` and `after.scope`, the co-signer's user as entity for `PAIR` when this company has one. Other requesters naming the email are not stopped. Sign-in is never affected, the supervisor's included |
| 2 | Web | `REQUESTER`: "Demasiados intentos fallidos desde su usuario. Intente de nuevo en N minutos."; `PAIR`: "Demasiados intentos fallidos con este supervisor desde su usuario. Intente de nuevo en N minutos." |

**E6: No session, or a missing XSRF header** (at Step 2) [api] `AUTH_UNAUTHENTICATED` (401), `CSRF_TOKEN_INVALID` (403)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As every request; nothing counted |

#### Alternative Flows

**A1: The supervisor cancels** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Supervisor | Clicks "Cancelar"; nothing is sent |

**A2: A repeat** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A second request is a second co-signature: a second proof, counted and audited as its own. The first expires unused |

**A3: Many failures naming one email** (at E4) (BR-AUTH-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Each E4 failure counts once on the company and the email (the person it names, or the email as typed), from any requester of this company, each less than an hour after the one before; each company counts only its own (user decision 2026-12-07); never given back, so a success does not lower it, and a stop (E5) does not count |
| 2 | System | The tenth writes `auth.cosign_alert` (WARNING) in this company, for its administrator, in the same transaction as its `auth.cosign_failed`: actor the requester, entity the co-signer's user when this company has one, `after` `{purpose, failures: 10, windowMinutes: 60}`; never the typed email. No other alert for that email in this company in the hour that follows. Nothing is stopped, and the request answers E4 as any failure |

#### API Endpoint

`POST /api/v1/auth/co-signatures`: open to a session; the purpose names the codes. **No `Idempotency-Key`**: API_CONVENTIONS §8 stores a hash of the request, which here would derive from the password, so this endpoint never calls the store and ignores the header (as `POST /me/password`, UC-AUTH-013); a repeat is A2. No `Location`: a proof is not read on its own (stage 3: UC-SAL-013 lists the co-signatures).

**Headers Required:** `Content-Type: application/json`, `X-XSRF-TOKEN`.

**Sample Request** (stage 3's purpose)

```json
{
  "purpose": "PRICE_OVERRIDE",
  "subject": { "branchId": "0190f0a0-0000-7000-8000-000000000001", "customerId": "0190f0a0-0000-7000-8000-000000000002", "productId": "0190f0a0-0000-7000-8000-000000000003", "quantity": 2000, "unitPrice": 4250 },
  "reason": "Cliente frecuente, precio acordado",
  "email": "supervisora@example.test",
  "password": "la clave de la supervisora"
}
```

**Sample Response** `201`

```json
{
  "id": "6f1d2c3b-4a59-4e8f-9a0b-1c2d3e4f5a6b",
  "purpose": "PRICE_OVERRIDE",
  "expiresAt": "2026-12-07T21:05:00Z",
  "cosigner": { "id": "0190f0a0-0000-7000-8000-000000000009", "name": "Supervisora de tienda" },
  "bound": { "branchId": "0190f0a0-0000-7000-8000-000000000001", "customerId": "0190f0a0-0000-7000-8000-000000000002", "productId": "0190f0a0-0000-7000-8000-000000000003", "quantity": 2000, "listPrice": 4500, "unitPrice": 4250 }
}
```

**Error codes:** `VALIDATION_FAILED` (400), `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_COSIGN_SELF` (422), `AUTH_COSIGN_REFUSED` (422), `AUTH_COSIGN_LOCKED` (429), and the purpose's own codes.

#### Test Cases

The api tests use a purpose declared in the tests only (`TEST_PURPOSE`); the sale's purposes are tested with UC-SAL-003 (TC-SAL-003-35..37, in `integrations`).

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-AUTH-015-01 | Co-sign | A requester with the purpose's code; a co-signer with the co-signer's code | Their email, password, a reason | `201` with id, `expiresAt` 5 minutes ahead, the co-signer and `bound` | One unused `co_signature`; `auth.cosign` (actor the requester, entity the proof); no `Set-Cookie`; both sessions as they were; no idempotency record | api |
| TC-AUTH-015-02 | One identical refusal | A wrong password; an unknown email; a person of another company only; an inactive user; a pending user; a user without the code | Each in turn, from fresh requesters; then a malformed body | `422 AUTH_COSIGN_REFUSED`, the same body each time | `auth.cosign_failed` reasons `WRONG_PASSWORD`, `NOT_A_USER` twice, `INACTIVE` twice, `NOT_PERMITTED`; the email and password in no `audit_event` and no `co_signature`, and the passwords in no log line | api |
| TC-AUTH-015-03 | The pair's limit (revised 2026-12-07) | One requester, one email | Three wrong passwords naming it, then the right one | Three `422`, then `429 AUTH_COSIGN_LOCKED` `scope` `PAIR` | An upper-case, padded spelling of the email is stopped too; the requester co-signs with another supervisor; another requester co-signs with this one; the co-signer still signs in; the stops audited with `scope` `PAIR`; an unknown email stops after three as well; past 15 minutes (clock moved) the right password co-signs | api |
| TC-AUTH-015-04 | The requester's limit | One requester, five emails | Five wrong passwords, then a right one naming a sixth co-signer | Five `422`, then `429` `scope` `REQUESTER` | Another requester co-signs; the requester and the co-signers still sign in; past 15 minutes it works | api |
| TC-AUTH-015-05 | Sign-in is never affected | Six failed co-signatures from one address | Sign-in from that address | `200` | The sign-in lock's count for the address is untouched | api |
| TC-AUTH-015-06 | Self | A requester who also holds the co-signer's code | Their own email | `422 AUTH_COSIGN_SELF` | Nothing counted (a right co-signature follows on both limits), nothing audited | api |
| TC-AUTH-015-07 | The requester may not ask; the body | A requester without the purpose's code; bodies with errors | — | `403 AUTH_FORBIDDEN`; `400 VALIDATION_FAILED`: `reason` `TOO_SHORT`; `purpose` `NOT_ALLOWED_VALUE`; `subject.x` `UNKNOWN_FIELD`; then, the body clean, `subject.amount` `OUT_OF_RANGE` | Nothing counted, nothing audited | api |
| TC-AUTH-015-08 | Another company | The co-signer is a user of another company only, with the code there | Their email and right password | `422 AUTH_COSIGN_REFUSED` | Reason `NOT_A_USER` | api |
| TC-AUTH-015-09 | The proof, once | A proof for the requester | By another user, an unknown id, another company's transaction, other values, another purpose; in a transaction rolled back; by the requester (`CoSignatures.consume`); again; a second proof after 5 minutes | `NOT_FOUND` three times, `MISMATCH` twice; the rolled-back use leaves it unused; the requester's use works; then `USED`; then `EXPIRED` | The row's `used_*` set once; the database refuses a second use and any other change; (slice 12d stage 3) `MISMATCH` carries the proof's bound values (`stored`), `NOT_FOUND` none; `CoSignatures.find` answers who co-signed both proofs, used or not, and nothing for an unknown id or in another company | api |
| TC-AUTH-015-10 | No session, no XSRF header | none; then signed in without the header | `POST /auth/co-signatures` | `401 AUTH_UNAUTHENTICATED`; `403 CSRF_TOKEN_INVALID` | Nothing counted | api |
| TC-AUTH-015-11 | The alert, once (A3) | Four requesters, one co-signer | Three wrong passwords from each of three, then one from the fourth; then a success, a failure and two more from new requesters | Every failure `422`; the success `201` | No `auth.cosign_alert` after nine; exactly one after the tenth (actor the fourth requester, entity the co-signer, WARNING, no email); still one at the end; the co-signer still signs in | api |
| TC-AUTH-015-12 | One budget in every company | One person, a requester in companies A and B; a co-signer in both | Two wrong passwords from A and one from B naming the co-signer; then one failure on an unknown email from each | `429` `scope` `PAIR` in both companies after the third; `429` `scope` `REQUESTER` in both after the fifth | Each failure audited in the company where it happened; sign-in untouched in both | api |
| TC-AUTH-015-13 | The alert counts per company (A3) | A co-signer with a user in companies A and B; three requesters in each | Three wrong passwords from each requester, nine per company; then one more in A | Every failure `422` | No `auth.cosign_alert` in either company after eighteen; after the tenth in A, one in A and none in B | api |

---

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

### UC-AUTH-017: Change a custom profile's name and codes

**Goal:** The administrator adjusts what a profile of the company's own grants.

**Description:** The body carries the name and the whole set of codes the profile is to hold (a replacement, so the screen's matrix is the request). A code is only added by someone who holds it (BR-AUTH-013); a code the profile already holds stays whoever edits it, and removing is always allowed. The change reaches the profile's users at once (the permission version of each goes up; check 5 of "Every authenticated request" reads the rows on every request). Seeded profiles never change.

| Field | Value |
|---|---|
| Primary Actor | Administrator |
| Trigger | "Editar" on a custom profile's card, then "Guardar" |

**Preconditions:** Permission `profile.update`; the version read (`If-Match`).

**Postconditions (Success):** The name and the codes as sent; the profile's version one higher when anything changed; each of its users' permission version one higher; an audit event `profile.update`, CRITICAL.

**Rules:** BR-AUTH-012, BR-AUTH-013, BR-AUTH-009, BR-APR-005

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Administrator | Opens "Editar", changes the name and ticks or unticks codes in the matrix of modules (a code the administrator lacks is shown disabled) |
| 2 | Web | Sends `PUT /api/v1/profiles/{id}` with `{ name, permissions }` and `If-Match` |
| 3 | System | Validates the body (E8), takes the company's user-change lock and the profile `FOR NO KEY UPDATE` (E2), refuses a seeded one (E3) and a stale version (E1) |
| 4 | System | Refuses a code the backend does not declare (E5), and a code added that the editor does not hold, read again after the locks (E4) |
| 5 | System | Refuses a set that breaks the needs of BR-AUTH-012 (E6) |
| 6 | System | Writes the name, the removed and the added codes, raises the permission version of the profile's users, and refuses the change if it leaves no active, accepted user with `user.update` (E7) |
| 7 | System | Writes the audit event and answers `200` with the profile and its new `ETag` |

#### Error Flows

**E1: Stale or missing version** `VERSION_CONFLICT` `412` with `params.current`; `VERSION_REQUIRED` `428`.

**E2: Not found** `RESOURCE_NOT_FOUND` `404`, also another company's profile.

**E3: A seeded profile** `AUTH_PROFILE_SEEDED` `409` (BR-AUTH-012).

**E4: A code added that the editor lacks** `AUTH_PERMISSION_NOT_HELD` `403`, `params.code` (BR-AUTH-013). A code kept does not need to be held.

**E5: An undeclared code** `AUTH_PERMISSION_UNKNOWN` `422`, `params.code`.

**E6: A code without the code it needs** `AUTH_PERMISSION_NEEDS` `422`, `params.code`, `params.needs`: adding `receipt.create` or `receipt.void` without `sale.read` and `receipt.read`, adding `purchase_order.approve_unlimited` without `purchase_order.approve`, or removing a needed code while its key stays.

**E7: The last user administrator** `AUTH_LAST_USER_ADMIN` `422` (BR-AUTH-009); the change is rolled back.

**E8: Invalid body** `VALIDATION_FAILED` `400`: `name` empty or over 120, `permissions` absent, not an array, over 500 items, or an item not of the shape `module.action`.

**E9: No permission** `AUTH_FORBIDDEN` `403`.

#### Alternative Flows

**A1: Nothing changes** (at Step 6) The same name and set: `200` with the profile as it is, no new version, no audit event, no permission version raised.

#### API Endpoint

`PUT /api/v1/profiles/{id}`, header `If-Match`. Body `{ "name": "Contador junior", "permissions": ["account.read", "journal.read"] }`. Answer `200`, the profile, `ETag`.

**Counts:** none stored.

**Error codes:** `AUTH_FORBIDDEN` (403), `AUTH_PERMISSION_NEEDS` (422), `AUTH_PERMISSION_NOT_HELD` (403), `AUTH_PERMISSION_UNKNOWN` (422), `AUTH_PROFILE_SEEDED` (409), `AUTH_LAST_USER_ADMIN` (422), `RESOURCE_NOT_FOUND` (404), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

**Audit:** `profile.update`, CRITICAL: `before` the old name and the codes removed, `after` the new name and the codes added.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-AUTH-017-01 | Rename, add and remove | A custom profile held by a signed-in user | `PUT` with another name, one code added, one removed | `200`, version +1 | The codes and name as sent; the holder's `GET /me` shows them at once; the holder's permission version +1; one `profile.update` CRITICAL event with the added and removed codes | api |
| TC-AUTH-017-02 | Seeded, stale, missing and foreign | A seeded profile; a custom one | `PUT` the seeded one; with an old `If-Match`; with none; another company's id | `409 AUTH_PROFILE_SEEDED`; `412`; `428`; `404` | The seeded profile's rows unchanged | api |
| TC-AUTH-017-03 | No escalation at the edit | An editor holding `profile.update` and some codes; a profile holding a code the editor lacks | `PUT` adding a code the editor lacks; `PUT` keeping that code and changing the name | `403 AUTH_PERMISSION_NOT_HELD`; `200` | Nothing written in the first | api |
| TC-AUTH-017-04 | Unknown, malformed and needed codes | A custom profile | An undeclared code; `Receipt`; `receipt.create` without `sale.read`; removing `sale.read` from a profile that keeps `receipt.create`; `purchase_order.approve_unlimited` alone | `422 AUTH_PERMISSION_UNKNOWN`; `400`; `422 AUTH_PERMISSION_NEEDS` three times with `code` and `needs` | Nothing written | api |
| TC-AUTH-017-05 | The last user administrator | The only user holding `user.update` has a custom profile | `PUT` removing `user.update` | `422 AUTH_LAST_USER_ADMIN` | The profile and the permission versions unchanged | api |
| TC-AUTH-017-06 | Nothing changes | A custom profile | `PUT` with its own name and codes | `200`, the same `ETag` | No audit event, version unchanged | api |
| TC-AUTH-017-07 | Edit on screen | The administrator and a custom profile | "Editar", tick one code, "Guardar" | The card shows the code | The code is in the list | e2e |

---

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

### UC-AUTH-019: Reactivate a custom profile

**Goal:** A profile put aside is offered again.

**Description:** The reverse of UC-AUTH-018, with no further condition (BR-AUTH-012).

| Field | Value |
|---|---|
| Primary Actor | Administrator |
| Trigger | "Reactivar" on an inactive custom profile's card |

**Preconditions:** Permission `profile.update`; the version read (`If-Match`).

**Postconditions (Success):** `active` true, version +1; an audit event `profile.reactivate`, CRITICAL.

**Rules:** BR-AUTH-012

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Administrator | "Reactivar" |
| 2 | Web | Sends `POST /api/v1/profiles/{id}/reactivate` with `If-Match` |
| 3 | System | Takes the locks, refuses a seeded profile (E2) and a stale version (E1), sets `active`, writes the event, answers `200` |

#### Error Flows

**E1:** `VERSION_CONFLICT` `412`, `VERSION_REQUIRED` `428`, `RESOURCE_NOT_FOUND` `404`. **E2:** `AUTH_PROFILE_SEEDED` `409`. **E3:** `AUTH_FORBIDDEN` `403`.

#### Alternative Flows

**A1: Already active** `200`, no event.

#### API Endpoint

`POST /api/v1/profiles/{id}/reactivate`, header `If-Match`. Answer `200`, the profile, `ETag`.

**Error codes:** `AUTH_FORBIDDEN` (403), `AUTH_PROFILE_SEEDED` (409), `RESOURCE_NOT_FOUND` (404), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

**Audit:** `profile.reactivate`, CRITICAL.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-AUTH-019-01 | Reactivate, then assign | An inactive custom profile | `POST .../reactivate`; invite a user on it; invite on it while inactive (before) | `200` `active` true; `201`; `422 AUTH_PROFILE_INACTIVE` while inactive | The event; the inactive profile is refused by UC-AUTH-007 and by UC-AUTH-008 (assignment and reactivating a user of it) | api |

---

## Implementation Status

| UC | Status |
|---|---|
| UC-AUTH-001 | Implemented (backend and web), except E6 |
| UC-AUTH-002 | Implemented (backend and web) |
| UC-AUTH-003 | Implemented (backend and web) |
| UC-AUTH-004 | Implemented (backend and web) |
| UC-AUTH-005 | Implemented (backend and web) |
| UC-AUTH-006 | Implemented (backend and web) |
| UC-AUTH-007 | Implemented (backend and web) |
| UC-AUTH-008 | Implemented (backend and web) |
| UC-AUTH-009 | Implemented (backend and web) |
| UC-AUTH-010 | Implemented (backend and web) |
| UC-AUTH-011 | Implemented (backend and web) |
| UC-AUTH-012 | Implemented (backend and web) |
| UC-AUTH-013 | Implemented (backend and web) |
| UC-AUTH-014 | Implemented (backend and web) |
| UC-AUTH-015 | Backend implemented 2026-12-07 (slice 12d stage 2); the sale's purposes `PRICE_OVERRIDE` and `SALE_DISCOUNT` with stage 3 (2026-12-07), and since slice 15d stage 4 (2026-12-12) `CREDIT_NOTE` (requester `sale_note.create`, co-signer `sale_note.authorize`, bound `{saleId, refundForm, total}`: a cash refund at the till, BR-SAL-042), with `CoSignatures.find` (who authorised a set of proofs, for UC-SAL-002 and UC-SAL-013) and the refusal `MISMATCH` carrying the proof's stored values (so the sale tells a moved list price, `SAL_LIST_PRICE_CHANGED`); the supervisor's dialog comes with stage 4; web 2026-12-07 (slice 12d stage 4): the dialog "Autorización del supervisor" of the sales area (`cosign/cosign-dialog.ts`: Correo with `autocomplete="off"`, Contraseña with `autocomplete="new-password"`, cleared as soon as it is sent, Motivo 5..200; `AUTH_COSIGN_LOCKED` in minutes, by `scope`), used by "Nueva factura" and the counter (TC-SAL-003-40, TC-SAL-003-41, e2e, not run). Limits revised 2026-12-07 ("C revised"): the pair's lock in place of the email's, keys on the requester's person, the alert A3, counted per company (user decision 2026-12-07) (TC-AUTH-015-03, -11, -12, -13); the audit log names the three `auth.cosign*` actions |
| UC-AUTH-016 | Implemented (backend and web, 2026-12-11, slice 23b) |
| UC-AUTH-017 | Implemented (backend and web, 2026-12-11, slice 23b) |
| UC-AUTH-018 | Implemented (backend and web, 2026-12-11, slice 23b) |
| UC-AUTH-019 | Implemented (backend and web, 2026-12-11, slice 23b) |

Backend built on 2026-11-13 in `backend/modules/auth`, with the request checks in `backend/modules/platform`; every `api` test case above is a test named by its `TC` id. Not built yet:

- **UC-AUTH-001 E6, a flood limit by address.** It needs a counter shared by every instance (Redis) and its limits are not decided. Since 2026-11-16 the lock already bounds one address to 5 failed attempts per 15 minutes whatever the emails, so this limit is no longer what stops one address trying many emails; it only slows requests that do not fail. Before production, but no longer for that reason.
- **The cache of the session probe** (ADR-0006). The probe reads the database on every request, which is correct and immediate, only not cached.

The jobs that purge expired sessions, refresh tokens and lock rows were built on 2026-11-18 (`Housekeeping.kt`, nightly).

UC-AUTH-005..014 built on 2026-11-20: backend in `auth` (`UserController`, `CredentialController`), the outbox of ADR-0014 in `platform`; web in the area `auth` (`/usuarios`, `/usuarios/perfiles`) and the shell (`/invitacion`, `/recuperar`, `/restablecer`, "Cambiar contraseña" in the rail). Notes:

- **A password change keeps the current session** and ends every other one of the person, in every company (UC-AUTH-013). The line approved on 2026-11-20 said a reset or a change ends the person's sessions; for a change made while signed in, the session that made it stays.
- **The e2e specs create people they cannot delete**, in the second demo company (and, for TC-AUTH-010-10, one user in the first); each is deactivated at the end of its spec. A user is never deleted (prototype parity above).
- Each e2e spec of a password flow works on a person of its own, so the demo users' shared password never changes.

Web built on 2026-11-14 (`web/projects/web` for the sign-in screen, the company chooser and the menu; `web/projects/core` for the session, the shared renewal and the guards). Every `e2e` test case above is a Playwright spec named by its `TC` id (`web/e2e/auth.*.spec.ts`), run against the real local stack. Two notes on them:

- TC-AUTH-002-09: opening the chart sends two requests at once, so the e2e spec proves that two concurrent 401s share one renewal; the unit spec `web/projects/core/src/lib/session/session-renewal.spec.ts` proves it with three.
- The renewal across tabs (UC-AUTH-002 A1) uses the Web Locks API and is covered by TC-AUTH-002-12, which opens two tabs of one browser.

## Error Codes Used

| Code | HTTP | Used by |
|---|---|---|
| `AUTH_ACCOUNT_LOCKED` | 429 | UC-AUTH-001 |
| `AUTH_COSIGN_LOCKED` | 429 | UC-AUTH-015 |
| `AUTH_COSIGN_REFUSED` | 422 | UC-AUTH-015 |
| `AUTH_COSIGN_SELF` | 422 | UC-AUTH-015 |
| `AUTH_FORBIDDEN` | 403 | "Every authenticated request", UC-AUTH-005..009, UC-AUTH-014..019 |
| `AUTH_INVALID_CREDENTIALS` | 401 | UC-AUTH-001 |
| `AUTH_LAST_USER_ADMIN` | 422 | UC-AUTH-008, UC-AUTH-017 |
| `AUTH_LINK_INVALID` | 400 | UC-AUTH-010, UC-AUTH-012 |
| `AUTH_OWN_USER_CHANGE` | 422 | UC-AUTH-008 |
| `AUTH_PASSWORD_INCORRECT` | 422 | UC-AUTH-010, UC-AUTH-013 |
| `AUTH_PASSWORD_REUSED` | 422 | UC-AUTH-012, UC-AUTH-013 |
| `AUTH_PERMISSION_NEEDS` | 422 | UC-AUTH-017 |
| `AUTH_PERMISSION_NOT_HELD` | 403 | UC-AUTH-016, UC-AUTH-017 |
| `AUTH_PERMISSION_UNKNOWN` | 422 | UC-AUTH-017 |
| `AUTH_PROFILE_CODE_TAKEN` | 409 | UC-AUTH-016 |
| `AUTH_PROFILE_INACTIVE` | 422 | UC-AUTH-007, UC-AUTH-008 |
| `AUTH_PROFILE_IN_USE` | 409 | UC-AUTH-018 |
| `AUTH_PROFILE_SEEDED` | 409 | UC-AUTH-017..019 |
| `AUTH_SESSION_EXPIRED` | 401 | UC-AUTH-002 |
| `AUTH_UNAUTHENTICATED` | 401 | UC-AUTH-002, UC-AUTH-004, UC-AUTH-013, UC-AUTH-015, "Every authenticated request" |
| `AUTH_USER_NOT_PENDING` | 409 | UC-AUTH-009 |
| `CSRF_TOKEN_INVALID` | 403 | UC-AUTH-001, UC-AUTH-002, UC-AUTH-003, UC-AUTH-007..013, UC-AUTH-015 |
| `IDEMPOTENCY_IN_PROGRESS` | 409 | UC-AUTH-007, UC-AUTH-016 |
| `IDEMPOTENCY_KEY_REUSED` | 422 | UC-AUTH-007, UC-AUTH-016 |
| `PAGE_SIZE_INVALID` | 400 | UC-AUTH-005 |
| `QUERY_PARAM_INVALID` | 400 | UC-AUTH-005, UC-AUTH-014 |
| `RATE_LIMITED` | 429 | UC-AUTH-001, UC-AUTH-010, UC-AUTH-011, UC-AUTH-013 |
| `RESOURCE_NOT_FOUND` | 404 | UC-AUTH-006, UC-AUTH-008, UC-AUTH-009, UC-AUTH-017..019 |
| `SORT_FIELD_INVALID` | 400 | UC-AUTH-005 |
| `VALIDATION_FAILED` | 400 | UC-AUTH-001, UC-AUTH-007, UC-AUTH-008, UC-AUTH-010..013, UC-AUTH-015..017 |
| `VERSION_CONFLICT` | 412 | UC-AUTH-008, UC-AUTH-009, UC-AUTH-017..019 |
| `VERSION_REQUIRED` | 428 | UC-AUTH-008, UC-AUTH-009, UC-AUTH-017..019 |

## Permissions Summary

Sign-in and the link flows (UC-AUTH-001, 010, 011, 012) are public; renewal, sign-out, `GET /me` and the change of one's own password need only a session. A co-signature (UC-AUTH-015) needs a session too, and its purpose names the codes the requester and the co-signer must hold, checked by the service (the stated exception of `PERMISSIONS.md`, "Naming"). `GET /api/v1/me` is where the codes of `PERMISSIONS.md` reach the web.

| Code | Use cases |
|---|---|
| `user.read` | UC-AUTH-005, UC-AUTH-006 |
| `user.create` | UC-AUTH-007, UC-AUTH-009 |
| `user.update` | UC-AUTH-008 |
| `profile.read` | UC-AUTH-014 |
| `profile.update` | UC-AUTH-016..019 |

Audit actions written by this module (ADR-0010): `profile.create`, `profile.update`, `profile.deactivate`, `profile.reactivate` (all CRITICAL, slice 23b), `auth.sign_in`, `auth.sign_in_failed`, `auth.sign_in_locked`, `auth.sign_out`, `auth.session_revoked`, `auth.password_reset_requested`, `auth.password_reset`, `auth.password_change`, `auth.password_check_failed`, `auth.cosign`, `auth.cosign_failed` and `auth.cosign_alert` (WARNING, BR-AUTH-010; outside BR-AUD-002's list, as `sale.reject`), `user.invite`, `user.invitation_resend`, `user.update`, `user.accept`.
