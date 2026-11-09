# Harness: how it grows

Principle: a skill is a **procedure** (ordered steps and a checklist); **rules** live in `CLAUDE.md` and `backend/rules/`; **templates** live in agents. Create a skill only after doing the task by hand once.

## Now (design and architecture)

| Item | Purpose |
|---|---|
| `CLAUDE.md` + area `CLAUDE.md` | Routing table, contract rules, invariants |
| `.claude/settings.json` | Model (`opusplan`), advisor (`advisorModel: fable`, consulted on the triggers in the root `CLAUDE.md` "Models and the advisor"), effort and prototype freeze (hook wiring and read-only git are local, `.claude/settings.local.json`). Big tasks: `claude --model fable` makes Fable the orchestrator and the pinned Haiku/Sonnet agents its legwork |
| agent `prototype-scout` | Locate a view or rule in the 1.9 MB prototype; report last-wins definition and lines |
| skill `write-usecase` | Prototype + rules → `UseCase-<module>.md`, UC and endpoint together |
| skill `add-business-rule` | Check the registry for overlap or conflict, then add the rule or open a conflict |
| skill `write-adr` | Record a decision |
| hook `dir-guard` | Fail-closed read/write containment to the worktree family (`.claude/hooks/dir_guard.py`, policy in the root `CLAUDE.md`) |
| agent `db-reviewer` | Read-only review of migrations, SQL, views, indexes, counters and scripts against `db/CLAUDE.md` |

## Foundation (next)

- Models: the `fable` alias resolves to Fable 5.2 today (2026-11-09); pin the full id `claude-fable-5-2` in `advisorModel` if a fixed version is ever needed. `ANTHROPIC_DEFAULT_OPUS_MODEL=claude-fable-5-2` would make `opusplan` plan with Fable; documented as an option, not applied. Agents on a model other than the session's do not inherit the session effort, so every agent sets `effort` explicitly.
- `rules-review` skill: sweep for unreferenced rules, Draft rules older than 30 days, open conflicts.
- `scripts/contract-check.py`: every UC has an endpoint and vice versa, every BR reference resolves, every Confirmed BR is enforced (modelled on residentialview-backend `scripts/uc-api-coverage.py`).
- Counter reconciliation job: recompute each stored counter, alert on any difference (`backend/CLAUDE.md`, "Counts: stored counters over COUNT(*)").
- Mechanical check for the sort rule once code exists: an architecture test that fails when a repository method returns a collection without an explicit sort (and an `OrderBy`-less native query check).
- CI checks once code exists (planned in BIA-cxp, not yet built there either): sorted queries, counter register vs triggers, error-code registry vs code. `scripts/contract-check.py` can host the registry checks.
- `scripts/contract-check.py` also hosts: OpenAPI snapshot vs build, endpoints vs use cases, `API_CONVENTIONS.md` and `ERROR_CODES.md` codes vs code, permission codes in use cases vs `backend/PERMISSIONS.md` (ADR-0009, ADR-0011).
- `design-schema` skill (use cases → DDL proposal with tenant scoping), after ADR-0004.
- Design system: skill `design-system` under `.claude/skills/design-system/` (ADR-0008), reshaped on 2026-11-09 after residentialview-web's: `SKILL.md` (principles, rules, decision tree), nine references, `scripts/contrast-check.py` (pairs + token inventory), `scripts/design-audit.sh` (ported; scans `web/src` once it exists) and `scripts/export-design-system.py`, which generates the Design System artifact (`https://claude.ai/artifact/1MN71kvvswYemNbDDnFNfa`) where the system is reviewed; the repository stays the source. Next: `templates.md` and the code-organisation reference once `web/` is scaffolded (a skill records a task done by hand once), a `reviewer-design` agent once Angular code exists; `parity-check` compares a ported screen against `references/prototype-audit.md`.

## Open (undecided)

- **Workflow state-change guard:** whether approvals, posting and voiding are protected beyond service code (for example a trigger that rejects status or amount changes outside the workflow). BIA-cxp does it with `SECURITY DEFINER` functions, which assumes Supabase; not adopted, to be decided with the approvals use cases (`UC-APR`).
- API conventions (ADR-0009), audit log retention and design (ADR-0010), dev environment and test strategy (ADR-0011): all Proposed, except the ids and the code-first OpenAPI decision in ADR-0009.
- Audit-log retention period (legal conservation of accounting records), to confirm in `docs/domain/guatemala.md`.

## Build

Port from ResidentialView: `add-entity`, `add-endpoint`, `write-tests`, `troubleshoot-schema`. New: `add-screen` (Angular), `parity-check` (ported screen vs prototype behavior).

## Operate

Release and deploy skills once AWS infrastructure exists.
