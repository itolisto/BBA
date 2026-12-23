# ADR-0011: Development environment and test strategy

- **Status:** Accepted (2026-11-11)
- **Date:** 2026-11-04
- **Deciders:** Mauricio Flores

## Context
`backend/usecase/README.md` already tags test cases by layer (`e2e`, `api`) and ADR-0004 requires RLS isolation tests, but nothing says how the local stack runs, where seed data lives, or which tools implement each layer. Scaffolding `web/`, `backend/` and `db/` needs these decided.

## Options considered
1. Everyone installs PostgreSQL, Redis and an S3 stand-in by hand: no setup file, drift between machines.
2. Docker Compose for the local stack and Testcontainers for tests: reproducible, close to production, needs Docker.
3. Shared dev environment on AWS: closest to production, slow loop, costs money, and tests would share state.

## Decision
Option 2.

- **Local stack:** `docker compose` with PostgreSQL (the RDS major version), Redis and MinIO (S3 stand-in). The app and the API share one origin through a dev proxy (ADR-0006).
- **Seeds:** `db/seeds/`, never run in production and never part of migrations (`db/CLAUDE.md`). They hold one demo tenant, synthetic users with generated passwords, and the V41 chart of accounts. Passwords from the prototype are never copied.
- **Test layers**, matching the use case `Layer` column:
  - backend unit tests: JUnit 5;
  - `api` tests: Testcontainers PostgreSQL, connected as the **non-owner application role**, so RLS is really exercised;
  - web unit tests: the Angular default runner;
  - `e2e` tests: Playwright, driven by the use cases.
- Test names carry the `TC` id of the use case so `scripts/contract-check.py` can report coverage.
- **CI skeleton:** lint, unit, `api`, e2e smoke, OpenAPI snapshot diff, and `contract-check`.

**Amended 2026-11-11.**
- There is no git host yet, so the CI skeleton runs locally: `scripts/verify.sh` runs the same list before each commit request. It moves to CI when a host is chosen. Built 2026-11-14; the e2e specs run with `--e2e` because they need the local stack.
- "Lint" means a formatter check: ktlint for Kotlin, Prettier for the web, one `.editorconfig`. Uniform formatting removes noise diffs between developers.
- The web unit runner is Vitest through the Angular `unit-test` builder, as in residentialview-web.
- Module boundaries add two checks to the list: the backend architecture test and the web boundary script (ADR-0013).

**Amended 2026-11-13** (skeleton).
- PostgreSQL **18** is the working choice for the compose image and the test container: `uuidv7()` needs it (ADR-0009). To confirm against the RDS version when the AWS account exists.
- The local stack has PostgreSQL and Redis. The S3 stand-in is not in it yet: the MinIO images could not be pulled on 2026-11-13 and nothing in the first slice stores files. It is chosen with the first use case that needs it (chosen 2026-12-04, below).
- Seeds hold **two** demo tenants, so a person with users in two companies can be seeded (BR-AUTH-005).
- Testcontainers runs at the version of the Spring Boot BOM, not ResidentialView's pinned 1.20.4.
- The dir-guard hook and its tests were removed for good on 2026-11-16, so they are not in the check list; the directory policy is the global rule's (root `CLAUDE.md`, "Directory access").

**Amended 2026-11-24.**
- The `e2e` tests run on a stack of their own, never the development one: `scripts/e2e.sh` starts a second copy of the compose file (project `bba-e2e`, other ports), seeds it, starts the API and the web server on their own ports, runs the specs and removes it. The `e2e` specs write data that cannot be deleted (entries, invoices, users), and sharing the development stack had filled its database with test leftovers (found 2026-11-23). The `api` tests were already isolated (Testcontainers). `scripts/verify.sh --e2e` runs the script.

**Amended 2026-12-04** (slice 12a-3, ADR-0019).
- The S3 stand-in is MinIO through the community build `pgsty/silo:RELEASE.2026-09-16T00-00-00Z` (MinIO's own images are gone from Docker Hub; ResidentialView runs the same build): the `storage` service of the compose file, in the e2e project on a moved port, and a Testcontainers instance shared by the `api` tests. Versity S3 Gateway and RustFS passed the same checks and are the fallbacks (ADR-0019, "Context").

**Amended 2026-12-23** (the gate's speed, user 2026-12-22; measures: `docs/reviews/2026-12-23-gate-benchmark.md`).
- `scripts/verify.sh --e2e` runs the backend check beside the e2e specs (the e2e API runs from its boot jar, so no second Gradle build is open), and the specs on the production build it has just made, served by `web/e2e/support/serve-dist.mjs` instead of `ng serve`.
- `--e2e` runs only the spec files a change can affect (`scripts/e2e-affected.mjs`: content-hash keys per spec over its inputs, a ledger of the keys each last passed with, the backend modules taken from the API calls each spec made); `--e2e-all` runs every spec, at the end of each wave and before each parity release. The selector lives in the root `scripts/`, the repository's tooling, because it reads `web/`, `backend/` and `db/` together; nothing inside the three directories reads another.

## Consequences
- One line of each rule goes into `backend/CLAUDE.md`, `web/CLAUDE.md` and `db/CLAUDE.md`, linking here; `docs/harness.md` "Foundation" lists the CI checks.
- Accepting this unblocks scaffolding together with ADR-0007 and ADR-0009.
- Open: the exact PostgreSQL major version, and whether e2e runs on every pull request or nightly.
