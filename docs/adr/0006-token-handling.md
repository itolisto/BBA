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
- Access token lifetime is **8 hours**, as in BIA One. Refresh is silent and server-side; refresh tokens rotate and a reused one revokes its whole family.
- Tokens are signed with an asymmetric key and validated on every request; claims carry `tenant_id` (ADR-0004), user id and profile.
- **CSRF:** `SameSite=Lax` plus an `Origin` check on every non-GET request plus Angular's built-in XSRF double-submit (`XSRF-TOKEN` cookie echoed in `X-XSRF-TOKEN`). GET endpoints never change state.
- Because an 8 h bearer outlives a revocation, the API also checks a cheap server-side probe on each request (user active, permission version, family not revoked), cached in Redis, so deactivation and permission changes bite in seconds, not hours (BIA One does the same with its permission-version and `is_active` probe).
- Strict CSP and no tokens in URLs, logs or the audit trail.

## Consequences
- Not found in BIA One's docs, so **undecided**: refresh token idle and absolute lifetime. Decide when writing `UC-AUTH`; until then no refresh lifetime is promised to clients.
- BIA One's other controls are candidates for `UC-AUTH` and `BR-AUTH` (not adopted yet): lockout after 5 failed attempts for 15 min, TOTP MFA mandatory for sensitive profiles, password policy (10+ characters, history of 5), 5-minute re-authentication proof for sensitive operations, global sign-out on termination.
- Every non-GET endpoint needs the CSRF check; add an `api` test case for "missing XSRF header gives 403" to mutating use cases.
- Local development needs the API and the app on one origin (dev proxy), as in residentialview-web's `proxy.conf.json`.
- `docs/architecture/arquitectura-tecnica.md` §3.4 and §5 updated in the same change.
