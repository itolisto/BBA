# UseCase-AUTH

## Module Overview

Authentication and the session: sign-in with email and password, the session cookies and their renewal (ADR-0006), sign-out, and the current user with their effective permissions (BR-APR-005). Backend module `auth`; on the web, the shell (sign-in screen, company chooser, session bootstrap, rail).

Two words are kept apart in this file (BR-AUTH-014). A **person** holds an email and a password, once for the whole platform. A **user** is that person inside one company (tenant), with a profile and an active flag. Most people have one user; a few, such as an outside accountant, have one in several companies. A session always belongs to one user, so to one company.

Written: UC-AUTH-001..004 (first slice: sign-in and the session) and UC-AUTH-005..014 (increment 1, 2026-11-20: the company's users, invitations by email, password reset and change, the profiles). Not written yet:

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
| `app_user` | tenant, RLS | A person's user in one company: the person, name, email (a copy for the company's own lists), profile (nullable), active flag, when the last invitation was sent and when the person accepted it (set once), permission version, standard columns. One row per tenant and person (BR-AUTH-014). Written by UC-AUTH-007..010 |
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
| The menu shows every link to every profile (`buildMenu22` L6383); V270 (L14424) gates the payroll and pricing entries by profile name | UC-AUTH-004 | deliberate: only what the user's permission codes may open, never by profile name (BR-APR-005; ADR-0028) |
| V338's `buildMenu22` (ASTRA338 L14561) gates by profile through `NominaGT.allow` and `visibleRoles` (ASTRA338 L36149, L36505); its Nóminas has ten entries, the first opening a second panel, and the association's company a 17th group | UC-AUTH-004 | same menu, gated by permission codes, never by profile name (BR-APR-005; ADR-0028 amendment 1) |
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
| UC-AUTH-001 | Sign in | `POST /api/v1/auth/sign-in` | none (public) | BR-AUTH-001, BR-AUTH-003, BR-AUTH-004, BR-AUTH-014, BR-APR-006 |
| UC-AUTH-010 | Accept an invitation | `POST /api/v1/auth/invitations/accept` | none (public, the link) | BR-AUTH-002, BR-AUTH-014, BR-AUTH-006, BR-AUTH-007, BR-AUTH-008 |
| UC-AUTH-011 | Ask for a reset link | `POST /api/v1/auth/password-reset` | none (public) | BR-AUTH-004, BR-AUTH-007, BR-AUTH-008 |
| UC-AUTH-012 | Set a new password with the link | `POST /api/v1/auth/password-reset/confirm` | none (public, the link) | BR-AUTH-002, BR-AUTH-006, BR-AUTH-007 |

### Signed-in user Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-AUTH-003 | Sign out | `POST /api/v1/auth/sign-out` | none (session) | none (ADR-0006, ADR-0010) |
| UC-AUTH-004 | Get the current user and permissions | `GET /api/v1/me` | none (session) | BR-AUTH-014, BR-APR-005, BR-APR-006 |
| UC-AUTH-020 | Switch to another company of mine, typing my password again | `POST /api/v1/auth/switch` | none (session) | BR-AUTH-014, BR-AUTH-008 |
| UC-AUTH-013 | Change my password | `POST /api/v1/me/password` | none (session) | BR-AUTH-002, BR-AUTH-006, BR-AUTH-007, BR-AUTH-008 |
| UC-AUTH-015 | A supervisor co-signs an operation on another user's screen | `POST /api/v1/auth/co-signatures` | none (session); the purpose names the requester's and the co-signer's codes | BR-AUTH-010, BR-AUTH-011, BR-AUTH-004 |

### Administrator Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-AUTH-005 | List the company's users | `GET /api/v1/users` | `user.read` | BR-AUTH-004, BR-APR-005 |
| UC-AUTH-006 | Get a user | `GET /api/v1/users/{id}` | `user.read` | BR-APR-005 |
| UC-AUTH-007 | Invite a user | `POST /api/v1/users` | `user.create` | BR-AUTH-001, BR-AUTH-004, BR-AUTH-014, BR-AUTH-006, BR-AUTH-007, BR-APR-005 |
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

- [UC-AUTH-001: Sign in](AUTH/UC-AUTH-001.md)

- [UC-AUTH-002: Renew the session](AUTH/UC-AUTH-002.md)

- [UC-AUTH-003: Sign out](AUTH/UC-AUTH-003.md)

- [UC-AUTH-004: Get the current user and permissions](AUTH/UC-AUTH-004.md)

- [UC-AUTH-005: List the company's users](AUTH/UC-AUTH-005.md)

- [UC-AUTH-006: Get a user](AUTH/UC-AUTH-006.md)

- [UC-AUTH-007: Invite a user](AUTH/UC-AUTH-007.md)

- [UC-AUTH-008: Change a user](AUTH/UC-AUTH-008.md)

- [UC-AUTH-009: Send the invitation again](AUTH/UC-AUTH-009.md)

- [UC-AUTH-010: Accept an invitation](AUTH/UC-AUTH-010.md)

- [UC-AUTH-011: Ask for a reset link](AUTH/UC-AUTH-011.md)

- [UC-AUTH-012: Set a new password with the link](AUTH/UC-AUTH-012.md)

- [UC-AUTH-013: Change my password](AUTH/UC-AUTH-013.md)

- [UC-AUTH-014: List the profiles and what they grant](AUTH/UC-AUTH-014.md)

- [UC-AUTH-015: A supervisor co-signs an operation on another user's screen](AUTH/UC-AUTH-015.md)

- [UC-AUTH-016: Copy a profile as one of the company's own](AUTH/UC-AUTH-016.md)

- [UC-AUTH-017: Change a custom profile's name and codes](AUTH/UC-AUTH-017.md)

- [UC-AUTH-018: Deactivate a custom profile](AUTH/UC-AUTH-018.md)

- [UC-AUTH-019: Reactivate a custom profile](AUTH/UC-AUTH-019.md)

- [UC-AUTH-020: Switch to another company of mine, typing my password again](AUTH/UC-AUTH-020.md)

## Implementation Status

| UC | Status |
|---|---|
| UC-AUTH-001 | Implemented (backend and web), except E6 |
| UC-AUTH-002 | Implemented (backend and web); TC-AUTH-002-13 (an ended session never asks about an open ticket, 2026-12-24) |
| UC-AUTH-003 | Implemented (backend and web); 2026-12-24 (T-TILL stage 1): the question carries an open counter ticket's warning, refused while a sale is being sent (TC-AUTH-003-09) |
| UC-AUTH-004 | Implemented (backend and web); the menu is V270's side panel with its 16 groups, headings and "Próximamente" entries gated by codes since 2026-12-14 (T-UI U1, ADR-0028); 2026-12-21 (BR-AUTH-017): the cashier's menu (16 entries) has no "Plan de cuentas", "Dimensiones" or approvals tray; e2e TC-AUTH-004-11 and TC-AUTH-004-12 (`auth.cashier-menu.spec.ts`); 2026-12-24 (T-TILL stage 3): the search finds the sales notes by "ajustes de facturas" (V344:R-90) |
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
| UC-AUTH-020 | Backend implemented 2026-12-19 (V338 build, T-UI U2: `SwitchService`, `POST /auth/switch`, `me.companies`; `auth.SwitchApiTest`, TC-AUTH-020-01..08 and TC-AUTH-004-09); web: the rail's "Cambiar empresa" row (`bba-sidenav` `[company-switch]`), `ChangeCompanyDialog`, `SessionService.switchCompany`, the reload and the `BroadcastChannel`; e2e `auth.switch.spec.ts`, TC-AUTH-020-09, -10); 2026-12-24 (T-TILL stage 1): the warning line of an open counter ticket, the refusal while a sale is being sent and the release before the reload (TC-AUTH-020-18) |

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
| `AUTH_PASSWORD_INCORRECT` | 422 | UC-AUTH-010, UC-AUTH-013, UC-AUTH-020 |
| `AUTH_PASSWORD_REUSED` | 422 | UC-AUTH-012, UC-AUTH-013 |
| `AUTH_PERMISSION_NEEDS` | 422 | UC-AUTH-017 |
| `AUTH_PERMISSION_NOT_HELD` | 403 | UC-AUTH-016, UC-AUTH-017 |
| `AUTH_PERMISSION_UNKNOWN` | 422 | UC-AUTH-017 |
| `AUTH_PROFILE_CODE_TAKEN` | 409 | UC-AUTH-016 |
| `AUTH_PROFILE_INACTIVE` | 422 | UC-AUTH-007, UC-AUTH-008 |
| `AUTH_PROFILE_IN_USE` | 409 | UC-AUTH-018 |
| `AUTH_PROFILE_SEEDED` | 409 | UC-AUTH-017..019 |
| `AUTH_SESSION_EXPIRED` | 401 | UC-AUTH-002 |
| `AUTH_UNAUTHENTICATED` | 401 | UC-AUTH-002, UC-AUTH-004, UC-AUTH-013, UC-AUTH-015, UC-AUTH-020, "Every authenticated request" |
| `AUTH_USER_NOT_PENDING` | 409 | UC-AUTH-009 |
| `CSRF_TOKEN_INVALID` | 403 | UC-AUTH-001, UC-AUTH-002, UC-AUTH-003, UC-AUTH-007..013, UC-AUTH-015 |
| `IDEMPOTENCY_IN_PROGRESS` | 409 | UC-AUTH-007, UC-AUTH-016 |
| `IDEMPOTENCY_KEY_REUSED` | 422 | UC-AUTH-007, UC-AUTH-016 |
| `PAGE_SIZE_INVALID` | 400 | UC-AUTH-005 |
| `QUERY_PARAM_INVALID` | 400 | UC-AUTH-005, UC-AUTH-014 |
| `RATE_LIMITED` | 429 | UC-AUTH-001, UC-AUTH-010, UC-AUTH-011, UC-AUTH-013, UC-AUTH-020 |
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
