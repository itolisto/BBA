# backend

Kotlin on Spring Boot, Gradle multi-module (ADR-0003). **Not scaffolded yet** (design phase; see root `CLAUDE.md`).

Lives here today: `usecase/` (functionality + endpoints, format in its README) and `rules/` (business rules, protocol in its README). Both are the contract for everything built later and travel with this directory if it becomes its own repo.

Decided: integer cents and thousandths (ADR-0005); shared-schema multi-tenancy with RLS, tenant from the token, one company per tenant (ADR-0004). Session in httpOnly cookies set by this API, 8 h access token, CSRF checks on non-GET (ADR-0006).

## Lists always have a sort

This is a code and API convention, not a business rule (it lives here, not in `rules/`).

- **Every query that can return more than one row has an explicit order**: list endpoints, internal lookups, exports, reports, batch jobs and queries that fill a cache. Never rely on insertion or physical order.
- **The last sort key is a unique column** (the id), so pages are stable: no row repeated or skipped between page 1 and page 2, even when the main key ties.
- **Every list endpoint documents its default sort** in its use case, and a **whitelist of sortable fields**. The client sends `sort` only to choose among them; an unknown field answers `400` with its error code. A client value is never concatenated into SQL; it maps to a known column.
- The default must be meaningful for the screen (for example accounts by code ascending, journal entries by date then number descending), not "by id".
- Sortable fields are backed by an index that starts with `tenant_id` (ADR-0004); see `db/CLAUDE.md`.
- Every list endpoint has an `api` test case for the default order (including a tie) and one for an invalid sort field.

Split-ready: keep this directory free of `../` references except root contract docs.
