# ADR-0001: Repo layout, directories now and repos later

- **Status:** Accepted
- **Date:** 2026-11-03
- **Deciders:** Mauricio Flores

## Context
The sibling project ResidentialView uses four repos. BBA CORE is in its design phase, where schema, API and screens change together. A Claude Code session may only write inside its own worktree.

## Options considered
1. Separate repos from day one: clean boundaries, but every cross-cutting change spans repos and sessions.
2. One repo with `web/`, `backend/`, `db/` directories: one commit keeps contracts consistent; split later.

## Decision
One repo with `web/`, `backend/`, `db/` directories. Each has its own `CLAUDE.md` and `README.md` and references `../` only via root contract docs. `backend/usecase/` and `backend/rules/` travel with the backend, as in ResidentialView.

Split with `git subtree split -P <dir>` (keeps history) when the first of these happens: separate CI/deploy cadence, separate contributors, or the first production release.

## Consequences
Split-readiness is a standing rule in the root `CLAUDE.md`. Shared docs (`docs/`) stay in the root repo or move to a docs repo at split time.
