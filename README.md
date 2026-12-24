# BBA CORE

**BBA CORE** is a multi-tenant cloud ERP for Guatemalan companies: double-entry accounting on the official chart of accounts, accounting periods and financial statements; business partners with approval workflows; purchasing (POs, supplier invoices, payables, ISR withholding); sales, FEL invoicing, batch billing and POS; treasury and bank reconciliation; inventory and fixed assets; payroll; SAT/Banguat integrations; and executive reporting and audit.

ASTRA (Administradora de Servicios ASTRA, security-guard services) is the launch tenant. The prototype `docs/prototype6/BBA_CORE_V344.html` is the frozen functional reference (packed: unpack with `scripts/prototype-unpack.py`; V338 in `docs/prototype5/`, V270 in `docs/prototype4/`, V231 in `docs/prototype3/`, V136 in `docs/prototype2/` and V52 in `docs/prototype/` are kept for history).

**Stack:** Angular · Kotlin/Spring Boot · PostgreSQL (RDS) · Redis · S3, on AWS.

**Phase:** implementation; parity with prototype V231 was reached in release 0.231.0 (2026-12-12). What is built, the ADR states and the history are in `docs/status.md`. The module layout is `docs/adr/0013-modularization.md`.

## Layout

| Path | What |
|---|---|
| `backend/usecase/` | Use cases, each tied to its endpoint |
| `backend/rules/` | Business rules registry and open conflicts |
| `docs/adr/` | Architecture decisions |
| `docs/architecture/` | Client-facing architecture (Spanish) |
| `docs/prototype6/` | Frozen BBA CORE V344 prototype (ASTRA and the Asociación Solidarista), the functional reference (`docs/prototype-map.md` explains the layering) |
| `docs/prototype5/` | BBA CORE V338, kept for history |
| `docs/prototype4/` | ASTRA V270 and its payroll and budget manuals, kept for history |
| `docs/prototype3/` | ASTRA V231, kept for history |
| `docs/prototype2/` | ASTRA V136 and the CFO/CPA manuals, kept for history |
| `docs/prototype/` | ASTRA V52, kept for history |
| `docs/reviews/` | Reviews of the prototypes and the manuals, and the conflicts they raised |
| `docs/decisions/` | Decision register, pending decisions and archived sources |
| `docs/status.md` | What is built, the ADR states and the history |
| `docs/backlog.md` | Work the user deferred |
| `docs/domain/` | Glossary and Guatemala tax rules |
| `docs/harness.md` | How the Claude Code harness grows |
| `backend/` | Kotlin / Spring Boot API: Gradle modules, `README.md` has the commands |
| `db/` | Migrations, role bootstrap and seeds: `README.md` has the commands |
| `web/` | Angular app (`web/README.md`) |
| `docker-compose.yml` | Local PostgreSQL and Redis |
| `infra/` | The AWS demo environment: Terraform and the deploy (`infra/aws-demo/README.md`, ADR-0022) |
| `docs/demo/` | `manual-demo.md`: step-by-step demo manual (actors, menu paths, what to type, scripts) |
| `scripts/` | `verify.sh` (the gate before each commit), `contract-check.py` (use cases, rules, endpoints and tests agree), `version.py` (the release number the web, backend and database share), `doc-budget.sh` (size limits of the `CLAUDE.md` files), `e2e.sh` (the browser specs against the real stack), `catalogue-seed.py` (writes the demo item catalogue's seed data), `split-usecases.py` (splits a module's use case file into one file per use case) and `demo-data.py` (loads the demo story through the API, local only) |

See `CLAUDE.md` for working rules.
