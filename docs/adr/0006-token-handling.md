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

## Consequences
- Refresh happens about every 15 minutes while the user works; the web must treat a 401 on refresh as the end of the session, and concurrent requests must share one refresh call.
- Error code `AUTH_SESSION_EXPIRED` joins `backend/ERROR_CODES.md`.
- The idle and absolute limits are tenant-independent defaults; making them configurable per tenant is a `UC-AUTH` decision.
- BIA One's other controls are candidates for `UC-AUTH` and `BR-AUTH` (not adopted yet): lockout after 5 failed attempts for 15 min, TOTP MFA mandatory for sensitive profiles, password policy (10+ characters, history of 5), 5-minute re-authentication proof for sensitive operations, global sign-out on termination.
- Every non-GET endpoint needs the CSRF check; add an `api` test case for "missing XSRF header gives 403" to mutating use cases.
- Local development needs the API and the app on one origin (dev proxy), as in residentialview-web's `proxy.conf.json`.
- `docs/architecture/arquitectura-tecnica.md` §3.4 and §5 updated in the same change.
