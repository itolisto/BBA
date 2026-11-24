# BBA CORE

**BBA CORE** is a multi-tenant cloud ERP for Guatemalan companies: double-entry accounting on the official chart of accounts, accounting periods and financial statements; business partners with approval workflows; purchasing (POs, supplier invoices, payables, ISR withholding); sales, FEL invoicing, batch billing and POS; treasury and bank reconciliation; inventory and fixed assets; payroll; SAT/Banguat integrations; and executive reporting and audit.

ASTRA (Administradora de Servicios ASTRA, security-guard services) is the launch tenant. The prototype `docs/prototype/ASTRA_V52_CAJONES_LATERALES_CORREGIDOS.html` is the frozen functional reference.

**Stack:** Angular · Kotlin/Spring Boot · PostgreSQL (RDS) · Redis · S3, on AWS.

**Phase:** implementation of the first slice (sign-in and chart of accounts). The module layout is `docs/adr/0013-modularization.md`.

## Layout

| Path | What |
|---|---|
| `backend/usecase/` | Use cases, each tied to its endpoint |
| `backend/rules/` | Business rules registry and open conflicts |
| `docs/adr/` | Architecture decisions |
| `docs/architecture/` | Client-facing architecture (Spanish) |
| `docs/prototype/` | Frozen ASTRA V52 prototype (`docs/prototype-map.md` explains it) |
| `docs/domain/` | Glossary and Guatemala tax rules |
| `docs/harness.md` | How the Claude Code harness grows |
| `backend/` | Kotlin / Spring Boot API: Gradle modules, `README.md` has the commands |
| `db/` | Migrations, role bootstrap and seeds: `README.md` has the commands |
| `web/` | Angular app (`web/README.md`) |
| `docker-compose.yml` | Local PostgreSQL and Redis |
| `docs/demo/` | `manual-demo.md`: step-by-step demo manual (actors, menu paths, what to type, scripts) |
| `scripts/` | `verify.sh` (the gate before each commit) and `contract-check.py` (use cases, rules, endpoints and tests agree), `demo-data.py` (loads the demo story through the API, local only) |

See `CLAUDE.md` for working rules.
