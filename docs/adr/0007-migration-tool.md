# ADR-0007: Migration tool

- **Status:** Accepted
- **Date:** 2026-11-04
- **Deciders:** Mauricio Flores

## Context
`db/CLAUDE.md` fixes the migration conventions (forward-only, timestamped `V<yyyyMMddHHmmss>__slug.sql`, header citing `BR-`/`UC-` ids, no seed data, repeatable migrations for functions and views) adapted from BIA-cxp. The tool that runs them is not chosen. Migrations also have to create RLS policies, triggers and `security_invoker` views (ADR-0004), and must run with an owner role distinct from the application role.

## Options considered
1. Flyway: plain SQL files, versioned and repeatable migrations, native to the file naming above, first-class Spring Boot support. Paid features not needed.
2. Liquibase: changelog formats (XML/YAML/SQL), rollbacks, more ceremony; SQL-only use works but adds a layer.
3. Hand-rolled scripts (as in ResidentialView's `scripts/migrate.py`): no dependency, but locking, checksums and ordering become our code.

## Decision
Option 1, decided by the user on 2026-11-04: Flyway, with SQL migrations and repeatable `R__` files for functions and views. The migration runner is a **separate deploy step** that uses the owner role; the application never runs migrations and never holds owner credentials.

## Consequences
`db/CLAUDE.md` "Migrations" names the tool and the deploy-step rule. The first migration file is no longer blocked by this ADR. The deploy pipeline (once AWS infrastructure exists) needs a migration job with its own credentials, run before the new application version receives traffic.
