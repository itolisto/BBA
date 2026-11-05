# ADR-0011: Development environment and test strategy

- **Status:** Proposed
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
- **CI skeleton:** lint, unit, `api`, e2e smoke, OpenAPI snapshot diff, `contract-check`, and the dir-guard tests (`python3 -I .claude/hooks/test_dir_guard.py`).

## Consequences
- One line of each rule goes into `backend/CLAUDE.md`, `web/CLAUDE.md` and `db/CLAUDE.md`, linking here; `docs/harness.md` "Foundation" lists the CI checks.
- Accepting this unblocks scaffolding together with ADR-0007 and ADR-0009.
- Open: the exact PostgreSQL major version, and whether e2e runs on every pull request or nightly.
