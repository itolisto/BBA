# Harness: how it grows

Principle: a skill is a **procedure** (ordered steps and a checklist); **rules** live in `CLAUDE.md` and `backend/rules/`; **templates** live in agents. Create a skill only after doing the task by hand once.

## Now (design and architecture)

| Item | Purpose |
|---|---|
| `CLAUDE.md` + area `CLAUDE.md` | Routing table, contract rules, invariants |
| `.claude/settings.json` | Model, read-only git, prototype freeze |
| agent `prototype-scout` | Locate a view or rule in the 1.9 MB prototype; report last-wins definition and lines |
| skill `write-usecase` | Prototype + rules → `UseCase-<module>.md`, UC and endpoint together |
| skill `add-business-rule` | Check the registry for overlap or conflict, then add the rule or open a conflict |
| skill `write-adr` | Record a decision |

## Foundation (next)

- `rules-review` skill: sweep for unreferenced rules, Draft rules older than 30 days, open conflicts.
- `scripts/contract-check.py`: every UC has an endpoint and vice versa, every BR reference resolves, every Confirmed BR is enforced (modelled on residentialview-backend `scripts/uc-api-coverage.py`).
- Counter reconciliation job: recompute each stored counter, alert on any difference (`backend/CLAUDE.md`, "Counts: stored counters over COUNT(*)").
- Mechanical check for the sort rule once code exists: an architecture test that fails when a repository method returns a collection without an explicit sort (and an `OrderBy`-less native query check).
- `design-schema` skill (use cases → DDL proposal with tenant scoping), after ADR-0004.
- Web design-system skill, adapted from residentialview-web.

## Build

Port from ResidentialView: `add-entity`, `add-endpoint`, `write-tests`, `troubleshoot-schema`. New: `add-screen` (Angular), `parity-check` (ported screen vs prototype behavior).

## Operate

Release and deploy skills once AWS infrastructure exists.
