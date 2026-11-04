# backend

Kotlin on Spring Boot, Gradle multi-module (ADR-0003). **Not scaffolded yet** (design phase; see root `CLAUDE.md`).

Lives here today: `usecase/` (functionality + endpoints, format in its README) and `rules/` (business rules, protocol in its README). Both are the contract for everything built later and travel with this directory if it becomes its own repo.

Decided: integer cents and thousandths (ADR-0005); shared-schema multi-tenancy with RLS, tenant from the token, one company per tenant (ADR-0004). Session in httpOnly cookies set by this API, 8 h access token, CSRF checks on non-GET (ADR-0006).

Split-ready: keep this directory free of `../` references except root contract docs.
