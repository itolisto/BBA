# ADR-0006: Session tokens live in httpOnly cookies

- **Status:** Accepted
- **Date:** 2026-11-03
- **Deciders:** Mauricio Flores

## Context
With Angular and no BFF (ADR-0002), the browser calls the Spring Boot API directly, through the same CloudFront domain as the app (so cookies are first-party). Something has to hold the session. BIA One (`~/Documents/BIAmx-hr`, `docs/overview/seguridad.md` §12) keeps the session in an `httpOnly`, `SameSite=Lax`, `Secure` (production) cookie that JavaScript never reads, revalidates the token on every route, and uses a token expiry of 8 h (`jwt_expiry`). The user asked to follow BIA One. Difference: BIA One's cookie is handled by a Next.js server; here Spring Boot sets and reads it.

## Options considered
1. Tokens in `localStorage`: any XSS steals them. Rejected for a financial system.
2. Access token in JS memory plus refresh cookie: smaller CSRF surface, but XSS can still use the access token while the page is open.
3. Tokens in `httpOnly` cookies (BIA One model): JavaScript cannot read them; every mutating endpoint needs CSRF defense.

## Decision
Option 3, following BIA One.

- Spring Boot sets the session cookies: `httpOnly`, `Secure`, `SameSite=Lax`. The access token cookie is sent with `/api/v1`; the refresh token cookie is restricted to the refresh endpoint path (adaptation, BIA One's refresh is handled server-side by its Next.js layer).
- **Amended 2026-11-04.** The access token lives **15 minutes** (BIA One uses 8 h; we differ on purpose). Refresh is silent and server-side; refresh tokens rotate and a reused one revokes its whole family.
- **Session limits:** a session ends after **4 h without activity** (idle) or **8 h after sign-in** (absolute), whichever comes first. They are enforced by the refresh token, not by the access token:
  - each refresh token is valid for the idle window (4 h from its issue, so every refresh slides it);
  - the family carries the sign-in time, and a refresh after sign-in + 8 h is refused, whatever the activity;
  - when either limit is reached the refresh endpoint answers `AUTH_SESSION_EXPIRED` (401) and the web goes to sign-in.
  Why: with an 8 h access token the 8 h absolute limit made refresh redundant and nothing enforced the 4 h idle limit; a short access token makes the refresh token the enforcement point.
- Tokens are signed with an asymmetric key and validated on every request; claims carry `tenant_id` (ADR-0004), user id and profile.
- **CSRF:** `SameSite=Lax` plus an `Origin` check on every non-GET request plus Angular's built-in XSRF double-submit (`XSRF-TOKEN` cookie echoed in `X-XSRF-TOKEN`). GET endpoints never change state.
- A bearer outlives a revocation until it expires, so the API also checks a cheap server-side probe on each request (user active, permission version, family not revoked), cached in Redis, so deactivation and permission changes bite in seconds, not minutes (BIA One does the same with its permission-version and `is_active` probe). The probe also stops a session whose family has passed its idle or absolute limit, so the limits hold even for an access token that has not expired yet.
- Strict CSP and no tokens in URLs, logs or the audit trail.

**Amended 2026-11-13** (first slice built; rules in `backend/rules/BR-AUTH.md`, flows in `backend/usecase/UseCase-AUTH.md`).
- Tokens are RS256. Their claims carry the tenant, the user of that tenant and the session, not the profile: the profile and its permissions are read by the probe on every request, so a change applies at once.
- The probe reads the database directly. The Redis cache described above is not built yet; it is an optimisation, and the uncached probe is the stricter behaviour.
- The lockout candidate is adopted as BR-AUTH-003. Amended 2026-11-16: it is counted per network address alone, whatever the email (on 2026-11-13 it was per email and address, first per email alone), and a successful sign-in does not reset the count (an attempt is claimed atomically before its password is checked, and given back only by its own correct password, so parallel attempts cannot exceed the limit), because a key shared by every email would let anyone with one valid account reset it between guesses. The address is the connection's; `X-Forwarded-For` is believed only from the proxies named in `bba.http.trusted-proxies`, which every deployment must state (the application does not start without it; `none` means clients connect directly) and which a load balancer's range must be in; a forwarded header from an untrusted private address is logged once as a warning. A flood limit by address (UC-AUTH-001, E6) is not built yet; it is no longer what bounds one address trying many emails, since the lock now does.
- The password-policy candidate is adopted as BR-AUTH-002, and BR-AUTH-006 adds that only the person changes their own password (a requested link, or from inside the application).
- CSRF is checked by the API's own code (`Origin` plus the XSRF double-submit), after the session check and before the permission check; `bba.http.allowed-origins` names the web application's origin, and an empty value refuses every non-GET.
- The signing key is configuration (`bba.auth.jwt.private-key`); without it the application does not start, except in development and tests, where a key is made at start-up. Key rotation is not designed.

**Amended 2026-12-07** (slice 12d: a supervisor's co-signature at the till, with a limit of its own; accepted by the user the same day; rules BR-AUTH-010 and BR-AUTH-011, flow UC-AUTH-015).
- **Context.** c-66 a: a supervisor types their own email and password on the seller's screen to authorise a price other than the list or a manual discount, and later a credit note (slice 15, c-51 a). The user did not let these attempts count on the sign-in lock (BR-AUTH-003 unchanged) and chose a limit per supervisor, then, the same day, a limit per seller and supervisor with an alert (below).
- **Decision.** `POST /api/v1/auth/co-signatures`, inside the seller's session (the CSRF checks of any request). It checks the supervisor's credentials and their permission for the purpose (`price_override.approve`, later the note's). It creates no session and sets no cookie. It returns a server-held proof: single use, 5 minutes, usable only by that seller and bound to the one change (branch, customer, product, quantity, list price and authorised price; or the note's sale and amount). The sale or note consumes it in its own transaction. A purpose is declared by the module that owns the operation (`auth.api.CoSignPurpose`), so a later one is a new declaration, not a new endpoint. The 5-minute re-authentication proof among the candidates above is adopted in part: for another user's authorisation, not for one's own sensitive operations.
- **Limits (BR-AUTH-010, revised by the user the same day, "C revised", after the lockout note).** The pair's lock: 3 failed co-signatures by one seller naming one supervisor's email in 15 minutes stop that seller's requests naming that email for 15 minutes; other sellers are unaffected. The seller's cap: 5 failed co-signatures by one seller in 15 minutes, across every email, stop that seller's co-signature requests for 15 minutes. Both are keyed on the seller's person, never the company, so one person in several companies has one budget; unknown emails are counted the same way, so the limits reveal nothing (BR-AUTH-004). Sign-in is never affected. Both are claimed atomically before the password is checked, as the sign-in lock is, and only a success gives its attempts back. The alert: 10 failures naming one email in an hour, from any sellers of one company, write one WARNING audit event (`auth.cosign_alert`) for that company's administrator, once per hour; each company counts only its own tills' failures (user decision 2026-12-07), while the two locks follow the seller's person across companies. It locks nothing. The text first accepted had a lock per email in place of the pair's.
- Every failure is audited in the seller's company with the seller's identity, and gives one identical refusal (422, never 401, which the web reads as the end of the session). A limit in force answers 429.
- **The lockout, and why the limit changed.** The sign-in lock moved from per email to per address because a per-email count let anyone who knew an email lock its owner out (2026-11-16). The first text's lock per email brought that back in a weaker form (a seller could block a supervisor's co-signatures for every till for 15 minutes), so the user replaced it with the pair's lock: a seller now stops only themselves. What remains: many sellers together can try one supervisor's password 3 times each per 15 minutes; the alert reports it, and every try is audited with the seller's name.
- **Rejected.** Counting on the sign-in lock (not approved). A lock per supervisor's email (the first text: it let a seller lock a supervisor out). A limit per address only: one store's address would share it. A PIN instead of the password: a second secret to manage. A token held by the browser: it cannot be single-use without server state.
- **Consequences.** No `Idempotency-Key` on the endpoint: the store keeps a hash of the request, which would derive from the password (`backend/API_CONVENTIONS.md` §8). `docs/architecture/arquitectura-tecnica.md` §3.4 is to be revised for this amendment when the slice merges.

## Consequences
- Refresh happens about every 15 minutes while the user works; the web must treat a 401 on refresh as the end of the session, and concurrent requests must share one refresh call.
- Error code `AUTH_SESSION_EXPIRED` joins `backend/ERROR_CODES.md`.
- The idle and absolute limits are tenant-independent defaults; making them configurable per tenant is a `UC-AUTH` decision.
- BIA One's other controls are candidates for `UC-AUTH` and `BR-AUTH` (not adopted yet): lockout after 5 failed attempts for 15 min, TOTP MFA mandatory for sensitive profiles, password policy (10+ characters, history of 5), 5-minute re-authentication proof for sensitive operations, global sign-out on termination.
- Every non-GET endpoint needs the CSRF check; add an `api` test case for "missing XSRF header gives 403" to mutating use cases.
- Local development needs the API and the app on one origin (dev proxy), as in residentialview-web's `proxy.conf.json`.
- `docs/architecture/arquitectura-tecnica.md` §3.4 and §5 updated in the same change.
