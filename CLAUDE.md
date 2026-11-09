# BBA CORE

Multi-tenant cloud ERP for Guatemalan companies (accounting, partners, purchasing, sales/FEL, treasury, inventory, assets, payroll, SAT/Banguat integrations, reporting, audit). ASTRA (security-guard services) is the launch tenant. Stack: Angular · Kotlin/Spring Boot · PostgreSQL · Redis · S3 on AWS.

**Phase: design and architecture.** Allowed: docs, use cases, business rules, ADRs, harness. ADR-0001..0006 are accepted and the architecture doc is revised; scaffolding of `web/`, `backend/` or `db/` code still waits for the user's go.

## Where things live

One fact, one home: every other mention is a link. Do not copy a rule into another file.

| You need | Go to |
|----------|-------|
| What the system does (functionality + its endpoint) | `backend/usecase/` (format: `backend/usecase/README.md`) |
| Business rules and open conflicts | `backend/rules/` (format and protocol: `backend/rules/README.md`) |
| API wire contract (ids, JSON, lists, `If-Match`, idempotency, jobs, files) | `backend/API_CONVENTIONS.md` |
| Error codes the API returns | `backend/ERROR_CODES.md` |
| Permission codes and profiles | `backend/PERMISSIONS.md` |
| Design system (tokens, components, patterns) | `.claude/skills/design-system/` (tokens, components, patterns in `references/`) |
| Rules for writing code | this file, then `web/`, `backend/`, `db/` `CLAUDE.md` |
| A step-by-step procedure | `.claude/skills/` (`write-usecase`, `add-business-rule`, `write-adr`) |
| Sub-agent definitions | `.claude/agents/` (`prototype-scout`) |
| Which model runs a session, the advisor, agent models | `.claude/settings.json`; rules below under "Models and the advisor"; how it grows in `docs/harness.md` |
| Why we decided X | `docs/adr/` |
| How the prototype file works | `docs/prototype-map.md` |
| ES domain term ↔ EN identifier | `docs/domain/glossary.md` |
| SAT / FEL / IVA / ISR / IGSS / Banguat | `docs/domain/guatemala.md` |
| Client-facing architecture (Spanish) | `docs/architecture/arquitectura-tecnica.md` |
| How the harness grows | `docs/harness.md` |

## Contract rules

- **No endpoint without a use case, no use case without an endpoint.** They are written together. In the design phase the use case's `API Endpoint` section is the proposed contract.
- Every use case has a main flow, **error flows** and **alternative flows**.
- Every use case lists the business rules it enforces (`**Rules:** BR-...`), and each error flow cites the rule it protects.
- **Before writing or changing any use case, search `backend/rules/`** for overlapping or contradicting rules. New rule: use the `add-business-rule` skill. A conflict goes to the Open conflicts table for the user to decide; never resolve one silently, never edit a Confirmed rule to fit a use case.
- Use case and rule ids (`UC-XXX-NNN`, `BR-XXX-NNN`) are stable and never reused.

## Cross-cutting invariants

- Money is integer cents, quantities are integer thousandths. No floating point for either.
- Every tenant-owned row and query is scoped by tenant: shared schema, `tenant_id` on every row, Postgres RLS, tenant taken from the token only, another tenant's id answers 404 (ADR-0004). One company per tenant.
- Authorization is always decided on the server (RBAC, fine-grained permissions such as `journal.post`). The UI hiding something is never the control.
- Segregation of duties in approvals: the creator cannot validate, the validator cannot give final approval.
- Dates are stored ISO `YYYY-MM-DD`, shown `DD/MM/YYYY`, locale `es-GT`, currency GTQ.

## Language

Harness, code identifiers, commits and ADRs in English. UI strings, domain terms (póliza, partida, NIT, ...) and client-facing docs in Spanish. Map them in `docs/domain/glossary.md`; add a term there before using a new one. The backend sends codes, never user-facing text (`backend/CLAUDE.md`); the web translates.

## Models and the advisor

Sessions run on `opusplan` (Opus plans, Sonnet executes) with Fable as the built-in advisor (`advisorModel` in `.claude/settings.json`). The advisor is consulted, with the evidence gathered so far, **before**:

- opening a conflict in `backend/rules/` or proposing an ADR;
- asking the user to commit code that touches money, posting or void, RLS/tenancy, approvals (segregation of duties) or migrations;
- starting a change whose scope is large or could disrupt: many files, the dir-guard hook, settings, anything irreversible.

The advisor's answer is advice: the main model still verifies it against the repo and the rules before acting. Sub-agents inherit the advisor and keep their pinned model and effort (`prototype-scout` on Haiku, `db-reviewer` on Sonnet).

For a big task, start the session as the orchestrator: `claude --model fable`. The orchestrator delegates legwork (locating in the prototype, broad searches, mechanical edits, database review) to the cheaper agents and keeps design, conflict resolution and the final review for itself.

Off switch: `/advisor off` for one session, `CLAUDE_CODE_DISABLE_ADVISOR_TOOL=1` on a machine. The advisor needs the Anthropic API; it is not available through Bedrock, Vertex or Foundry gateways.

## The prototype

`docs/prototype/ASTRA_V52_CAJONES_LATERALES_CORREGIDOS.html` is a frozen functional reference (editing it is denied in `.claude/settings.json`).

- It is 1.9 MB of about 50 layered patches: **the last definition in the file wins**. Never read it whole; use the `prototype-scout` agent.
- It contains plaintext demo passwords. Never copy them into any file.
- Port only the official V41 chart of accounts (9-digit); the 4-digit legacy codes are dead.

## Docs that drift

`docs/architecture/arquitectura-tecnica.md` (v1.2, 2026-11-04) reflects Angular, Kotlin, tenancy and the API conventions (ADR-0002..0004, ADR-0009). Session tokens are httpOnly cookies per ADR-0006 (§3.4): 15 min access token, 4 h idle and 8 h absolute session limits enforced by the refresh token. A decision that contradicts the document gets an ADR and a revision of the document in the same change.

## Directory access

Enforced by the `dir-guard` hook (`.claude/hooks/dir_guard.py`; tests: `python3 -I .claude/hooks/test_dir_guard.py`). The wiring and the read-only git permissions are **local**: they live in `.claude/settings.local.json` (gitignored, per machine). A fresh clone copies `.claude/settings.local.example.json` to that name. The shared `.claude/settings.json` holds only the model, the advisor and the prototype freeze. Same policy as the global rule in `~/.claude/CLAUDE.md`; nothing is configured in `~/.claude/settings.json`.

- **Reads:** the current worktree, every other worktree of this repo, `~/.claude` and this session's scratchpad.
- **Writes:** the current worktree, `~/.claude`, the session scratchpad and `~/.Trash`. Other worktrees are read-only.
- Everything else is denied, including sibling projects (ResidentialView, BIA One). Secrets (`.env*`, `*.pem`, `credenciales*`, `~/.claude/rv-*`, prod query dirs) are never readable.
- **Escape hatch:** only the user can grant access, by adding an absolute path to `.claude/dir-guard.allow` (one per line, optional `# until YYYY-MM-DD`; untracked). The agent cannot edit that file or the guard, and must stop and ask rather than work around a denial.
- Shell commands are only partly checked (absolute, `~` and `../` paths); reads inside scripts and interpreters are not visible. Treat the shell as an honour system.

## Git

Work on `main`; commit only when the user asks. Directories `web/`, `backend/`, `db/` must stay split-ready (ADR-0001): nothing inside one may reference `../` except root contract docs.
