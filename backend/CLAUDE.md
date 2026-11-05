# backend

Kotlin on Spring Boot, Gradle multi-module (ADR-0003). **Not scaffolded yet** (design phase; see root `CLAUDE.md`).

Lives here today: `usecase/` (functionality + endpoints, format in its README) and `rules/` (business rules, protocol in its README). Both are the contract for everything built later and travel with this directory if it becomes its own repo.

Decided: integer cents and thousandths (ADR-0005); shared-schema multi-tenancy with RLS, tenant from the token, one company per tenant (ADR-0004). Session in httpOnly cookies set by this API: 15 min access token, refresh token with 4 h idle and 8 h absolute limits, CSRF checks on non-GET (ADR-0006). Audit log (ADR-0010). Wire contract: `API_CONVENTIONS.md` (ADR-0009).

**The wire contract has one home: `API_CONVENTIONS.md`** (ids, JSON types, list shape, filters, `If-Match`, `Idempotency-Key`, async jobs, files, error envelope). This file keeps only the rules for writing the code behind it.

## Lists always have a sort

This is a code and API convention, not a business rule (it lives here, not in `rules/`).

- **Every query that can return more than one row has an explicit order**: list endpoints, internal lookups, exports, reports, batch jobs and queries that fill a cache. Never rely on insertion or physical order.
- **The last sort key is a unique column** (the id), so pages are stable: no row repeated or skipped between page 1 and page 2, even when the main key ties.
- **Every list endpoint documents its default sort** in its use case, and a **whitelist of sortable fields** (wire format: `API_CONVENTIONS.md`, section 5). An unknown field answers `SORT_FIELD_INVALID`. A client value is never concatenated into SQL; it maps to a known column.
- The default must be meaningful for the screen (for example accounts by code ascending, journal entries by date then number descending), not "by id".
- Sortable fields are backed by an index that starts with `tenant_id` (ADR-0004); see `db/CLAUDE.md`.
- Every list endpoint has an `api` test case for the default order (including a tie) and one for an invalid sort field.

## Errors are codes, not text

The API never sends text meant for a person, so the UI can be translated without touching the backend. The response shape and the generic field codes are in `API_CONVENTIONS.md`, section 11.

- No `message` field, and `params` carries machine values only, never formatted text or currency strings.
- Codes are stable, `UPPER_SNAKE_CASE`, prefixed by module (same prefixes as `usecase/`), never reused or renamed once released. The registry is `ERROR_CODES.md`; a new code goes there in the same change as the use case that raises it.
- HTTP status carries the class (400, 401, 403, 404, 409, ...); the code carries the reason. Business-rule violations name the rule in the registry (`BR-JRN-001`).
- Framework defaults must not leak text: Spring's `message`/`error` bodies, bean-validation messages and exception messages are mapped to codes in one exception handler (`server.error.include-message=never`).
- Success payloads also carry codes for states and types (enum values such as `PENDIENTE_REVISION`), never display labels.
- Log text for developers stays in English and is not part of the API.
- Open: documents and messages the server itself produces for people (emails, FEL/PDF printouts, exports) need a locale. Decide per use case; until then they are Spanish and flagged in the use case.

## Audit and tests

- Every write and state transition inserts an `audit_event` in the same transaction (ADR-0010); a failed insert fails the change. Never put passwords, tokens or whole sensitive documents in it.
- Test layers, local stack and CI checks: ADR-0011 (Proposed). `api` tests connect as the non-owner application role so RLS is exercised; test names carry the `TC` id of the use case.

## Counts: stored counters over COUNT(*)

Code and schema convention, not a business rule.

- **Default:** a count that is read often (badges, drawer counts, dashboard tiles, totals on a fixed dimension) is read from a counter column, not computed with `COUNT(*)` on each request.
- **Decide case by case** and write the decision in the use case (`**Counts:**` line), using the measured procedure and provisional thresholds in `db/CLAUDE.md`, "Counters". A counter is not a fit for arbitrary user-built filters or for a row under heavy concurrent writes.
- **Correctness:** the counter changes in the same transaction as the row it counts, with an atomic `UPDATE ... SET n = n + :delta`, never read-modify-write. Counters are tenant-scoped and under RLS (ADR-0004).
- **Paginated lists with arbitrary filters:** return `hasNext` (fetch `limit + 1`) instead of a total. Return a total only when a counter exists or a measured `COUNT` is acceptable.
- **Drift:** every counter has a reconciliation check that recomputes it and alerts on any difference (planned, `docs/harness.md`). Storage, triggers and the register: `db/CLAUDE.md`, `db/COUNTERS.md`.

Split-ready: keep this directory free of `../` references except root contract docs.
