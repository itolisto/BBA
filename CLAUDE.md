# BBA CORE

Multi-tenant cloud ERP for Guatemalan companies (accounting, partners, purchasing, sales/FEL, treasury, inventory, assets, payroll, SAT/Banguat integrations, reporting, audit). ASTRA (security-guard services) is the launch tenant. Stack: Angular · Kotlin/Spring Boot · PostgreSQL · Redis · S3 on AWS.

**Phase: implementation; parity with prototype V338 reached in release 0.338.0 (2026-12-21; V270's in 0.270.0, V231's in 0.231.0).** What is built: each module's "Implementation Status" in `backend/usecase/UseCase-<MOD>.md`; a summary, the ADR states and the history in `docs/status.md` (read on demand). New work follows the skills; each stage stops for the user's review, and `scripts/verify.sh` passes before each commit request. A module outside the slice gets code only after its use case is written.

**CLAUDE.md files hold rules and routing, never history.** What a slice built goes to its use cases' "Implementation Status" and one line of `docs/status.md`; what a module's `api` offers to `backend/MODULE_API.md`; schema facts by table to `db/SCHEMA_NOTES.md`.

**Read big files by section, never whole.** Use cases, rules and the registries run to hundreds of KB: find the heading with `grep -n '^### UC-PAY-016' backend/usecase/...` (or `BR-`, an error code, a permission) and read that range.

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
| Which module or area owns what, and what may depend on what | `backend/CLAUDE.md` "Modules", `web/CLAUDE.md` "Workspace layout" (decision: ADR-0013) |
| A step-by-step procedure | `.claude/skills/` (`write-usecase`, `add-business-rule`, `write-adr`, `add-entity`, `add-endpoint`, `add-screen`) |
| The gate before a commit request | `scripts/verify.sh` (what it runs: its header; `scripts/contract-check.py` is one of its steps) |
| Sub-agent definitions | `.claude/agents/` (`builder` on Sonnet, `researcher` on Opus, `prototype-scout`, `db-reviewer`) |
| Which model runs a session, the advisor, agent models | `.claude/settings.json`; rules below under "Models and the advisor"; how it grows in `docs/harness.md` |
| The AWS demo environment (Terraform, deploy, load the demo story) | `infra/aws-demo/README.md` (decision: ADR-0022) |
| Why we decided X | `docs/adr/` |
| Business decisions (asked, answered, by whom) and every decision still pending | `docs/decisions/` (`register.md`, `pending.md`; the original question pages and lists in `sources/`, frozen) |
| What is built, ADR states, history | `docs/status.md` |
| Work the user deferred (the backlog) | `docs/backlog.md` |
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
- Segregation of duties: in approvals the creator cannot validate and the validator cannot give final approval; whoever recorded a document or posted a manual entry cannot void it, ADMIN included (BR-APR-007, user decision 2026-11-25).
- Dates are stored ISO `YYYY-MM-DD`, shown `DD/MM/YYYY`, locale `es-GT`, currency GTQ.

## Language

Harness, code identifiers, commits and ADRs in English. UI strings, domain terms (póliza, partida, NIT, ...) and client-facing docs in Spanish. Map them in `docs/domain/glossary.md`; add a term there before using a new one. The backend sends codes, never user-facing text (`backend/CLAUDE.md`); the web translates.

## Models and the advisor

Roles (user, 2026-12-12): **Opus orchestrates every session** (`model: opus` in `.claude/settings.json`): it plans, decides, delegates and reviews, and keeps its own context small. **Implementation runs in Sonnet sub-agents** (the `builder` agent, or `model: sonnet` on an Agent call); **research and planning in a sub-agent run on Opus** (the `researcher` agent). Pinned helpers keep their model: `prototype-scout` on Haiku, `db-reviewer` on Sonnet. **Fable is only the advisor** (`advisorModel`), never a session or agent model. Each advisor call forwards the whole transcript, so it is consulted only, with the evidence gathered so far, **before**:

- opening a conflict in `backend/rules/` or proposing an ADR;
- asking the user to commit code that touches money, posting or void, RLS/tenancy, approvals (segregation of duties) or migrations;
- starting a change whose scope is large or could disrupt: many files, settings, anything irreversible.

The advisor's answer is advice: the orchestrator still verifies it against the repo and the rules before acting. Sub-agents inherit the advisor.

Off switch: `/advisor off` for one session, `CLAUDE_CODE_DISABLE_ADVISOR_TOOL=1` on a machine. The advisor needs the Anthropic API; it is not available through Bedrock, Vertex or Foundry gateways.

## The prototype

`docs/prototype5/BBA_CORE_V338.html` is the frozen functional reference since 2026-12-19 (V338:Q3; editing every prototype is denied in `.claude/settings.json`). What changed from V270 and every conflict: `docs/reviews/2026-12-19-prototype-v338.md`; the answers: `docs/decisions/register.md`, "V338". `docs/prototype4/` (V270 and its manuals), `docs/prototype3/` (V231), `docs/prototype2/` (V136 and the CFO/CPA manuals) and `docs/prototype/` (V52) are history, each with its review in `docs/reviews/`: older use cases cite their lines. A manual's statement tagged PROPUESTA is a recommendation; what one says against a Confirmed rule goes to the user, never into a rule silently.

- **V338 is packed**: one 4.3 MB line holding a loader and two gzip payloads, `core-astra` (ASTRA) and `core-asoc` (the Asociación Solidarista, tenant `…0003`). Never grep the committed file: unpack it with `python3 -I scripts/prototype-unpack.py <scratchpad-dir>` and cite `ASTRA338 L<n>`, `ASOC338 L<n>`.
- **The last definition in a file wins.** Never read a prototype whole; use the `prototype-scout` agent.
- **Real personal data, committed as is** (user, 2026-12-08 and V338:Q3): V231/V270/V338 name the 183 associates with SAP codes and three payroll samples (EM-D01..03); V338's ASOC payload holds another company's 369 staff with emails and phones, 368 encrypted bank accounts, two members' statements and a real trial balance; all hold demo passwords, V270 a budget "approval key", V338 seat passwords. Never copy any of it into another file, seed, demo, test or card: counts, structure and EM-D codes only.
- The client's item master (2,641 items) may seed the demo without costs or stock (V231 round 6, N-2), only through `db/seeds/140_demo_astra_items.sql`, written by `scripts/catalogue-seed.py` (`db/seeds/README.md`).
- Port only the official V41 chart (9-digit) for ASTRA; the 4-digit legacy codes are dead. The ASOC tenant uses its own chart, codes and names only (V338:Q8, ADR-0030), written by `scripts/asoc-chart-seed.py` into `db/seeds/data/asoc_chart.csv`: never a balance, the entity or a person's or another company's name.

## Docs that drift

`docs/architecture/arquitectura-tecnica.md` (client-facing, Spanish; v1.45, 2026-12-15) drifts behind the code. A decision that contradicts it gets an ADR and a revision of the document in the same change; what each version added is listed in `docs/status.md`.

## Directory access

No hook enforces this (the `dir-guard` hook was removed, user 2026-11-16): the policy is the global rule in `~/.claude/CLAUDE.md`, an honour system.

- **Reads:** the current worktree, every other worktree of this repo, `~/.claude` and this session's scratchpad.
- **Writes:** the current worktree, `~/.claude`, the session scratchpad and `~/.Trash`. Other worktrees are read-only.
- Everything else is denied, including sibling projects (ResidentialView, BIA One) unless the user has opened them for the session. Secrets (`.env*`, `*.pem`, `credenciales*`, `~/.claude/rv-*`, prod query dirs) are never readable.
- A denial or a missing permission is a stop: ask the user rather than work around it.

## Git

Work on `main`; commit only when the user asks, after `scripts/verify.sh` passes (with `--e2e` when the change touches a screen). The remote `origin` is a private GitHub repository (user, 2026-12-08); push only when the user asks. The pull and rebase flow and CI start when the user chooses them (ADR-0013).

Release numbers (ADR-0025): until production the web, the backend and the database carry one version, `0.MINOR.PATCH`. Every merge into main that changes `web/`, `backend/` or `db/` is followed by its own commit `(release) 0.200.N` made with `python3 -I scripts/version.py patch`; a track never bumps on its branch. Full parity with prototype V231 sets 0.231.0 (`scripts/version.py set`; the user approved setting it on 2026-12-12 with G-17, G-18, G-51 and G-55 as named exceptions); production is 1.0.0, after which each part versions on its own. Each parity release's `(release)` commit gets an annotated tag `vX.Y.Z`, pushed with it (user, 2026-12-21; patches are not tagged). `scripts/verify.sh` checks that the three agree.

Parallel tracks (user, 2026-12-06): each runs in its own git worktree on a branch `track/<name>`, and Claude merges it into `main` locally once its slice passes `scripts/verify.sh` and, for screens, the e2e specs of the areas it touched plus those asserting counts its seeds move (`verify.sh --e2e` selects them; it runs before a push, and `--e2e-all`, every spec, at the end of each wave and before a parity release, user 2026-12-22); a merge touching money, posting or void, RLS/tenancy, approvals or migrations goes to the advisor first. A session writes only in its own worktree. Migrations keep timestamp order. Ledger-core work (journal guards, period and posting-date rules) runs one track at a time; the others rebase onto it.

Directories `web/`, `backend/`, `db/` must stay split-ready (ADR-0001): nothing inside one may reference `../` except root contract docs and the three inputs listed in ADR-0013, "Cross-directory references" (the backend tests read `../db/migrations`, `../db/bootstrap` and `../db/seeds/data`; the web reads `../backend/openapi.json`, `../backend/ERROR_CODES.md` and `../backend/PERMISSIONS.md`).

Files several people edit (`backend/openapi.json`, `backend/ERROR_CODES.md`, `backend/PERMISSIONS.md`) follow ADR-0013, "Shared files": the snapshot is regenerated, never merged by hand; the registries keep one code per row under their module heading.
