# ADR-0004: Multi-tenancy strategy

- **Status:** Accepted
- **Date:** 2026-11-03
- **Deciders:** Mauricio Flores

## Context
BBA CORE is a multi-tenant SaaS; ASTRA is the first tenant. Accounting data must never leak across tenants. Expected scale: 10 to 100 tenants in the first two years. No tenant is expected to need its own restore point, data residency or contractual isolation. A tenant owns exactly one legal entity (one NIT, one set of books). The prototype's `ENT.companies` list (several companies in one install) is therefore not carried over.

## Options considered
1. Shared schema, `tenant_id` on every row, Postgres row-level security (RLS). Cheapest to run and migrate; isolation relies on discipline plus RLS; noisy neighbours.
2. Schema per tenant. Stronger isolation; migrations run N times; pooling is harder.
3. Database per tenant. Strongest isolation and residency; highest cost and operations load.

## Decision
Option 1, shared schema with RLS.

- Every tenant-owned table has `tenant_id NOT NULL`; primary keys stay surrogate ids, and every unique constraint and foreign key that crosses rows includes `tenant_id`.
- RLS is enabled and forced on every tenant-owned table. The policy compares `tenant_id` to `current_setting('app.tenant_id')`, set with `SET LOCAL` at the start of each transaction by the backend.
- The application connects with a role that does not own the tables and has no `BYPASSRLS`. Migrations run with a separate owner role.
- The tenant comes from the authenticated token, never from a request body, path or header the client controls.
- A resource id belonging to another tenant answers `404`, the same as a missing id.
- Cache keys (Redis), object keys (S3), queue messages and audit log entries carry the tenant.
- Numbering sequences (`BR-NUM-*`) are scoped per tenant and year.
- No `company_id` level: tenant and company are the same scope.

**Amended 2026-11-12.** Sign-in has to identify a person before any tenant is known. The user decided that the sign-in email is unique across the platform (BR-AUTH-001) and that one person can be a user of several tenants (BR-AUTH-005). Three exceptions follow, all inside the `auth` module (tables: `backend/usecase/UseCase-AUTH.md`, "Entities"):

- **Platform-level tables outside RLS:** the identity (normalised email and **password hash**, one row per person) and the failed-attempt throttle (BR-AUTH-003).
- **A platform-level list of who is a user where:** sign-in lists the tenants where the person is an active user, before any tenant is bound. That list cannot be read from the tenant tables: no role has `BYPASSRLS`, and under forced RLS a `SECURITY DEFINER` function owned by the table owner sees no rows without a tenant bound (verified on PostgreSQL 18, 2026-11-13). So it is its own table outside RLS, kept in step with the per-tenant user table by the database. The application reaches the identity and that list only through functions that return the rows of one email or one person, never through a grant on the tables.
- **A tenant id in a request body, at sign-in only:** a person with several tenants names the one to enter. The value is accepted only if the person is an active user there, and an invalid value answers like wrong credentials. Every later request takes the tenant from the token, as decided above.

Everything else stays under RLS. These exceptions are wider than a plain email lookup, so their migration is reviewed by `db-reviewer` before it is committed.

**Amended 2026-11-20 (increment 1, approved with its use cases).** A password belongs to the person, not to a company (BR-AUTH-006), so setting one must end the person's sessions in every company at once, or an old session stays open where the password changed. Two exceptions follow, both inside `auth`:

- **One transaction across the person's companies:** a reset (UC-AUTH-012) and a change while signed in (UC-AUTH-013) run in one transaction that binds each of the person's companies in turn (`set_config('app.tenant_id', ..., true)` again for each, `TenantTransaction.executeAcross` in `platform`), so the new password, the end of the sessions and the audit event of each company commit together or not at all. A session of company A thereby writes rows of company B, which the rule "the tenant comes from the token" did not foresee. That is allowed only for these writes of the person's own users, and each step is still bound to one tenant, so RLS still checks every row. The companies are those of the person (`auth_person_users`), never a value of the request.
- **Platform-level link tokens and password history:** the hashes of invitation and reset links and of the person's previous passwords live outside RLS, like the identity, reached only through definer functions that take one token, one person or one user (migration V20261120150000, reviewed by `db-reviewer`).

**Amended 2026-12-19 (V338, T-UI U2; listed in the wave-end batch).** V338 lets a person signed in to company A move to another of their companies without signing out (UC-AUTH-020, BR-AUTH-014). The switch is a third user of the transaction across companies above: after the person types their password again, one transaction binds A to end the current session (only if it is still live, else nothing is kept) and then binds B to open the new one and write its `auth.sign_in` event (method `SWITCH`). Each step is bound to one tenant, so RLS checks every row; B is one of the person's own memberships (`auth_person_users`), never a value the request names unchecked; A's rows record only that the session was replaced, nothing of B. No other feature may use `executeAcross`.

The outbox of outgoing email is platform-level too (ADR-0014).

Escape hatch: if a contract ever demands isolation, a tenant can be moved to a dedicated database behind a tenant-to-datasource router. Not built now; revisit this ADR if it happens.

## Consequences
- Unblocks `db/` schema design and the permission model.
- Whole-database restore only: restoring one tenant means restoring a copy and extracting its rows. The architecture doc's PITR statements stay true at database level.
- Platform staff (cross-tenant support access) needs its own role, path and audit trail; to be designed in `UC-AUTH`.
- Every use case needs the tenant-isolation `api` test case (already required by `backend/usecase/README.md`).
- The prototype's multi-company structure (`ENT.companies`) is dropped; regions, agencies, branches and cost/profit centers remain inside the single company.
- `docs/architecture/arquitectura-tecnica.md` v1.1 adds §3.5, a security row, two FAQ entries and a roadmap item for tenancy.
