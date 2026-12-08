# BBA CORE

Multi-tenant cloud ERP for Guatemalan companies (accounting, partners, purchasing, sales/FEL, treasury, inventory, assets, payroll, SAT/Banguat integrations, reporting, audit). ASTRA (security-guard services) is the launch tenant. Stack: Angular · Kotlin/Spring Boot · PostgreSQL · Redis · S3 on AWS.

**Phase: implementation.** Built: sign-in, the company's users and profiles with invitations and passwords by email, the audit log, the dimensions (regions, branches, cost centres, business lines, projects) carried by journal lines, chart of accounts with its system accounts, accounting periods, the journal, number series, the books and financial statements (since slice 18a, 2026-12-07, the trial balance on any two dates of one year, the income statement and balance sheet compared with another period, and the general ledger of every account or a range of codes, UC-FIN-010), the suppliers with their approval, the customers with their approval, the bank accounts and the bank's own movements (each posted to the journal through the posting mechanism of ADR-0016), the inventory: products, stock per branch, the inventory book and transfers between branches, and since slice 12a (2026-12-02) the item catalogue (classes, families and subfamilies) with the accounts and business line its items inherit, a product's class, own accounts and kind (changeable only without history), and those accounts closed to bank movements, expense lines and other system roles, and since slice 12b (2026-12-03) purchases and sales posted to each item's accounts and business line, with an item's inventory account fixed at its first stock movement, and since slice 12a-2 (2026-12-03) the item card (an item's use flags enforced on purchase and sale lines, its origin, main supplier and coverage days, a code generated from its class and family, and its purchase history), and since slice 12a-3 (2026-12-04) an item's photo and its thumbnail on the shared file store (S3 through presigned links, ADR-0019; locally MinIO), the purchase orders with their approval by amount, the supplier invoices with the payables they leave, the supplier payments with their approval and void, the sale invoices with their FEL certification (a simulated certifier until one is chosen), their void and the sales book, the customers' receipts with the receivables aging, the cash sessions with the point of sale and the correction of a closed session's deposits, the returned cheques, and the bank reconciliation (statements imported from the bank's CSV or typed, matched with the books, closed and reopened, with its report; matches of book items alone within one document chain, else with `bank.approve`, listed apart in the report; one posting per statement line) with the card settlements, and the DTEs received from SAT (the file read in the browser, each row analysed and recorded as a supplier invoice, one by one through the invoice form or the ready ones in bulk, or discarded), the purchases book and the result by dimension (by region, branch, cost centre, business line or project), and the dashboards: the home page "Inicio" with the company's key figures and the work waiting for each person, the board view and the control centre, and the results month by month with the charts on "Inicio", the board, the result by dimension and both agings (slice 11b), and since slice 12d (2026-12-07) sale prices per branch with their history and margins (a goods price set only by someone who sees its cost), the associate discount at the till, and a supervisor's co-signature at the seller's screen for a price other than the list price or a manual discount, with limits of its own that never touch sign-in (ADR-0006 as amended), and since slice 12e (2026-12-07) the manual entry's class (diario, ajuste, apertura), one partner per manual entry that an account may require, reversals of their own class RV, and a manual entry's void on a later date in an open month (ADR-0021), reconciled as a pair in the bank reconciliation, and since slice 23a (2026-12-07) the company's profile with its FEL establishments (each branch pointing to one; legal name and NIT on the printed books), the audit log's export (`audit.export`) and the approval plans, read only, with the segregation of duties, and a third demo company, the Asociación Solidarista, seeded with its own users (UC-ORG-001..004, UC-AUD-003, UC-APR-001), and since slice 19a (2026-12-07) the fixed assets: their classes with rates and accounts, the register by location, an asset's page and its change or the void of a mistaken opening asset, the opening load of existing assets and the asset book at a date against the ledger, its ledger side only for `report.read` (UC-AST-001..003, 005, 006, 010; the monthly depreciation follows in stage 4), and since slice 15a (2026-12-07) the quotes with their print, cancellation and conversion into a sale (a converted line off today's list price, or the quote's discount, asks for the supervisor's co-signature of slice 12d) and the statements of account of a customer and of a supplier (UC-SAL-020..025, UC-PAY-030), and since slice 12c (2026-12-07) purchase orders approved in one step up to Q25,000 (R3), an item's purchase presentation and its units, a supplier invoice that bills above its order waiting for the authorisation of its differences, which posts only when authorised and holds the month's close while it waits (authorised, rejected, compared again or discarded), and an approved order's revision with its own approval (UC-PUR-011..015, UC-PAY-012..015) (UC-AUTH, UC-AUD, UC-DIM, UC-COA, UC-PER, UC-JRN, UC-NUM, UC-FIN (UC-FIN-001..010), UC-SUP, UC-CLI, UC-TRE-001..025, UC-INV, UC-PUR-001..015, UC-PAY-001..015, UC-PAY-030, UC-SAL-001..013, UC-SAL-020..025, UC-POS-001..011, UC-INT-001..006, UC-AST-001..003, UC-AST-005, UC-AST-006, UC-AST-010, UC-REP-001..007; the approval engine of ADR-0017, amended). ADR-0001..0018 are accepted (ADR-0012 on 2026-12-02). Code is scaffolded in the stages of the approved plan (docs, use cases, backend and db skeleton, backend slice, web skeleton and slice, harness); each stage stops for the user's review. All stages are built (2026-11-14); new work follows the skills, and `scripts/verify.sh` passes before each commit request. A module outside the slice gets code only after its use case is written.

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
- Segregation of duties: in approvals the creator cannot validate and the validator cannot give final approval; whoever recorded a document or posted a manual entry cannot void it, ADMIN included (BR-APR-007, user decision 2026-11-25).
- Dates are stored ISO `YYYY-MM-DD`, shown `DD/MM/YYYY`, locale `es-GT`, currency GTQ.

## Language

Harness, code identifiers, commits and ADRs in English. UI strings, domain terms (póliza, partida, NIT, ...) and client-facing docs in Spanish. Map them in `docs/domain/glossary.md`; add a term there before using a new one. The backend sends codes, never user-facing text (`backend/CLAUDE.md`); the web translates.

## Models and the advisor

Sessions run on `opusplan` (Opus plans, Sonnet executes) with Fable as the built-in advisor (`advisorModel` in `.claude/settings.json`). The advisor is consulted, with the evidence gathered so far, **before**:

- opening a conflict in `backend/rules/` or proposing an ADR;
- asking the user to commit code that touches money, posting or void, RLS/tenancy, approvals (segregation of duties) or migrations;
- starting a change whose scope is large or could disrupt: many files, settings, anything irreversible.

The advisor's answer is advice: the main model still verifies it against the repo and the rules before acting. Sub-agents inherit the advisor and keep their pinned model and effort (`prototype-scout` on Haiku, `db-reviewer` on Sonnet).

For a big task, start the session as the orchestrator: `claude --model fable`. The orchestrator delegates legwork (locating in the prototype, broad searches, mechanical edits, database review) to the cheaper agents and keeps design, conflict resolution and the final review for itself.

Off switch: `/advisor off` for one session, `CLAUDE_CODE_DISABLE_ADVISOR_TOOL=1` on a machine. The advisor needs the Anthropic API; it is not available through Bedrock, Vertex or Foundry gateways.

## The prototype

`docs/prototype2/ASTRA_V136.html` is the frozen functional reference since 2026-12-01 (editing it is denied in `.claude/settings.json`). `docs/prototype/ASTRA_V52_CAJONES_LATERALES_CORREGIDOS.html` is kept for history: older use cases and parity tables cite its line numbers. Beside V136 are five technical manuals from the client's CFO/CPA (`docs/prototype2/*.pdf`, written from V135, 2026-11-29); their statements are tagged V135 (what the prototype does) or PROPUESTA (a recommendation, not a requirement), and what they say against a Confirmed rule goes to the user as a decision, never into a rule silently (review: `docs/reviews/2026-12-01-prototype-v136-and-manuals.md`).

- V136 is 2.8 MB of about 55 layered patches (V52: 1.9 MB, about 50): **the last definition in the file wins**. Never read either whole; use the `prototype-scout` agent.
- Both contain plaintext demo passwords. Never copy them into any file.
- Port only the official V41 chart of accounts (9-digit); the 4-digit legacy codes are dead.

## Docs that drift

`docs/architecture/arquitectura-tecnica.md` (v1.20, 2026-12-04) reflects Angular, Kotlin, tenancy and the API conventions (ADR-0002..0004, ADR-0009), since v1.6 outgoing email (ADR-0014, §3.4.1), the three ways a person sets a password and the end of their sessions in every company (BR-AUTH-006, ADR-0004 as amended 2026-11-20), since v1.5 what the ledger and the reports added (stored idempotent answers, numbering without gaps, request limits and the 503 on a lock wait, the accounting invariants the database enforces in section 3.6, stored balances and their weekly check, the nightly purge, CSV and print for the books and statements), since v1.7 the entries a module posts for its documents and their agreement with them (ADR-0016, section 3.6), since v1.8 a supplier payment's debit lines copied from its invoices and not refused for an account or value deactivated since, and since v1.9 nor for a dimension the account requires now (BR-JRN-015, section 3.6), since v1.10 the certification of sale invoices: commit as pending, certify after the commit through an outbox and a worker, the rejection voided by the system, the void's order, the period close held while a sale waits, and production failing closed (ADR-0018, §3.4.2), since v1.11 a receipt's credit lines copied from its sales and not refused for an account or value deactivated since (BR-JRN-016, designed with 7b-2, section 3.6), since v1.12 the period close held while a cash session's close waits for its review, and the documents' entries now including cash deposits and cash differences (BR-POS-007, section 3.6), since v1.13 a void an upper module may refuse: the ledger asks it inside every void after locking the entry, the bank reconciliation refuses while the entry is matched in a closed month, and a database guard backs it (ADR-0016 amendment 2, BR-TRE-013, section 3.6), since v1.14 a card settlement among the documents' entries (section 3.6) and the bank reconciliation answered synchronously, not through the queues (section 6.5), since v1.15 (designed with 10a-2) and v1.16 (10a-2 built, 2026-11-27) a closed session's deposit correction and a returned cheque among the documents' entries, each a new entry that voids none, the returned cheque's debit lines copied from its receipt's credit lines (exempt as the receipt's are), one claim per statement line across the four kinds recorded from a line, and a match of book items alone free only within one document chain, else with `bank.approve`, listed apart in the reconciliation report (section 3.6), since v1.17 (designed with 10b) and v1.18 (10b built, 2026-11-28) the import of SAT's received DTEs answered synchronously like the statement import, the file read in the browser and sent as rows (§3.4, §6.5), since v1.19 (2026-11-30, 11a-1 built) the result by dimension read from the journal lines by date, with no stored balance per dimension and no new index (a year 55-71 ms, accepted by the user), the purchases and sales books read from their documents (§6.5), since v1.20 (2026-12-04, slice 12a-3) the file store: presigned upload and download, the confirm reading each file back, the keys under the company's prefix and the nightly clean-up (ADR-0019, §3.4.3), and since v1.3 the sign-in decisions: one person in several companies, the platform-level identity data outside RLS, the lock per network address (v1.4: no longer per email), and password change only by the person (ADR-0004 and ADR-0006 as amended, BR-AUTH). Session tokens are httpOnly cookies per ADR-0006 (§3.4): 15 min access token, 4 h idle and 8 h absolute session limits enforced by the refresh token. A decision that contradicts the document gets an ADR and a revision of the document in the same change.

## Directory access

No hook enforces this: the `dir-guard` hook and its tests were removed for good (user decision, 2026-11-16). The policy stands as the global rule in `~/.claude/CLAUDE.md`, which every session follows; the shell and interpreters were never fully checked even when the hook existed, so treat it as an honour system. Nothing is configured in `~/.claude/settings.json`; the shared `.claude/settings.json` holds only the model, the advisor and the prototype freeze, and `.claude/settings.local.example.json` the read-only git permissions to copy to the gitignored `.claude/settings.local.json`.

- **Reads:** the current worktree, every other worktree of this repo, `~/.claude` and this session's scratchpad.
- **Writes:** the current worktree, `~/.claude`, the session scratchpad and `~/.Trash`. Other worktrees are read-only.
- Everything else is denied, including sibling projects (ResidentialView, BIA One) unless the user has opened them for the session. Secrets (`.env*`, `*.pem`, `credenciales*`, `~/.claude/rv-*`, prod query dirs) are never readable.
- A denial or a missing permission is a stop: ask the user rather than work around it.

## Git

Work on `main`; commit only when the user asks, after `scripts/verify.sh` passes (with `--e2e` when the change touches a screen). There is no remote yet; the pull and rebase flow and CI start when a host is chosen (ADR-0013).

Parallel tracks (user, 2026-12-06; plan `~/.claude/plans/v136-parity-plan.md` §5c): each track runs in its own git worktree on a branch `track/<name>`, and Claude merges it into `main` locally once its slice passes `scripts/verify.sh` (`--e2e` for screens); a merge touching money, posting or void, RLS/tenancy, approvals or migrations goes to the advisor first. A session writes only in its own worktree. `backend/openapi.json` is regenerated after a merge, never merged by hand; migrations keep timestamp order. Ledger-core work (journal guards, period and posting-date rules) runs one track at a time; the others rebase onto it.

Directories `web/`, `backend/`, `db/` must stay split-ready (ADR-0001): nothing inside one may reference `../` except root contract docs and the three inputs listed in ADR-0013, "Cross-directory references" (the backend tests read `../db/migrations`, `../db/bootstrap` and `../db/seeds/data`; the web reads `../backend/openapi.json` and `../backend/ERROR_CODES.md`).

Files several people edit (`backend/openapi.json`, `backend/ERROR_CODES.md`, `backend/PERMISSIONS.md`) follow ADR-0013, "Shared files": the snapshot is regenerated, never merged by hand; the registries keep one code per row under their module heading.
