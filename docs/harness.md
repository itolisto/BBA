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
| hook `dir-guard` | Fail-closed read/write containment to the worktree family (`.claude/hooks/dir_guard.py`, policy in the root `CLAUDE.md`) |
| agent `db-reviewer` | Read-only review of migrations, SQL, views, indexes, counters and scripts against `db/CLAUDE.md` |

## Foundation (next)

- `rules-review` skill: sweep for unreferenced rules, Draft rules older than 30 days, open conflicts.
- `scripts/contract-check.py`: every UC has an endpoint and vice versa, every BR reference resolves, every Confirmed BR is enforced (modelled on residentialview-backend `scripts/uc-api-coverage.py`).
- Counter reconciliation job: recompute each stored counter, alert on any difference (`backend/CLAUDE.md`, "Counts: stored counters over COUNT(*)").
- Mechanical check for the sort rule once code exists: an architecture test that fails when a repository method returns a collection without an explicit sort (and an `OrderBy`-less native query check).
- CI checks once code exists (planned in BIA-cxp, not yet built there either): sorted queries, counter register vs triggers, error-code registry vs code. `scripts/contract-check.py` can host the registry checks.
- `design-schema` skill (use cases → DDL proposal with tenant scoping), after ADR-0004.
- Design system: skill `design-system` and `references/` exist under `.claude/skills/design-system/` (ADR-0008). Next: port residentialview-web `design-audit.sh` (run on UI diffs, plus a check that `tokens.json` light and dark stay in step) and add a `reviewer-design` agent once Angular code exists; `parity-check` compares a ported screen against `.claude/skills/design-system/references/prototype-audit.md`.

## Open (undecided)

- **Workflow state-change guard:** whether approvals, posting and voiding are protected beyond service code (for example a trigger that rejects status or amount changes outside the workflow). BIA-cxp does it with `SECURITY DEFINER` functions, which assumes Supabase; not adopted, to be decided with the approvals use cases (`UC-APR`).
- Migration tool: ADR-0007 (Proposed).
- Refresh-token idle and absolute lifetime (ADR-0006).

## Build

Port from ResidentialView: `add-entity`, `add-endpoint`, `write-tests`, `troubleshoot-schema`. New: `add-screen` (Angular), `parity-check` (ported screen vs prototype behavior).

## Operate

Release and deploy skills once AWS infrastructure exists.
