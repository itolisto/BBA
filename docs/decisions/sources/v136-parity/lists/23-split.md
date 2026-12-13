# Increment 23 "admin and integrations" split into slices (draft for approval, 2026-12-07)

Track T7. Ids reserved for 23 (plan §5e, shared with 16 and 17): UC-ORG-001..009, UC-AUTH-017..022, UC-AUD-003..005, UC-INT-007..014,
BR-ORG-002..009, BR-AUTH-012..015, BR-AUD-004..006, BR-INT-008..014. Answers: c-132 c, c-133 a, c-134 a, c-135 b, c-136 c, c-137 b,
c-57 a. No card of 23 is unanswered. Out of 23: expenses without a supplier invoice (c-108 c, a petty-cash fund) go to 17; the
Asociación Solidarista as another company (c-58 b) is not a slice (plan §5e: the onboarding plan creates companies).

**One id question for the orchestrator.** No track holds a UC-APR range, yet ADR-0017 ("Not built now ... the plans screen ... as UC-APR")
and `UseCase-AUTH.md:110` put the approval-plans screen under UC-APR, and `backend/usecase/README.md` lists UC-APR "Approval plans, Not
started". The screen's data belongs to `approval` and its subject modules, which `auth` cannot read (`auth` is base). 23a therefore
proposes **UC-APR-001** in a new `UseCase-APR.md`, served by `approval`. It needs a reservation (e.g. UC-APR-001..005 for T7). If the
reservation is refused, the fallback is UC-AUTH-017 served by `auth` through an `auth.api` interface the subject modules implement. That
fallback leaves custom profiles (23b) five ids and puts a use case in `auth` that reads no `auth` data.

## Slices, in dependency order

**23a: company profile with FEL establishments, audit-log export, approval-plans screen (read-only).** These three pieces are small and
independent, and none touches posting, voids, the period close, sign-in or the approval engine's writes. The company profile is new: one
row per company in `org` with legal name, trade name, NIT, fiscal address and DTE email. The FEL establishments are a list in `org`, and
each branch points to one (c-132 c). The branch pointer revises UC-DIM-001..003. Nothing sends an establishment to a certifier yet: the
certifier stays simulated (c-57 a), and the DTE wiring waits for the connector (23e). The audit export is a CSV with the before and
after values, under its own permission `audit.export` (c-136 c). It is bounded like the books' CSV, and the export itself is audited.
The plans screen shows what the engine and the subject modules enforce today (c-133 a; ADR-0017 unchanged). Each subject module
publishes its plan through a new `approval.api` interface, so a later amount change (R3 in 12c) or a new subject type cannot leave the
screen wrong. Full list: `23a.md`. Ids: UC-ORG-001..004, UC-AUD-003, UC-APR-001 (pending reservation), BR-ORG-002..003, BR-AUD-004.

**23b: custom profiles (c-137 b). Serial core: auth.** The administrator copies a seeded profile and adds or removes permissions. Seeded
profiles never change, and every change is audited. Expected use cases:
- UC-AUTH-017: copy a profile, `POST /api/v1/profiles` with `copyOf`.
- UC-AUTH-018: change a custom profile's name and permissions (`PATCH`, `If-Match`).
- UC-AUTH-019: deactivate a custom profile no active user holds.
- Revised: UC-AUTH-014 (seeded or custom, and what a copy was based on) and UC-AUTH-008 (assign a custom profile).

Expected rules:
- BR-AUTH-012: a custom profile is a copy, under its own code; only declared codes; seeded profiles are frozen by a database guard.
- BR-AUTH-013: no escalation; an editor grants only codes they hold.
- BR-AUTH-009 gains enforcers: a profile change may not leave the company without its last user administrator.
- BR-APR-005 (Confirmed) is revised by c-137 b, cited as the user's decision.

Why it is the serial core:
- The application role holds only `SELECT` on `profile` and `profile_permission` today (`V20261113120100__auth_profile_and_user.sql:33,58`).
  The slice grants writes behind a guard.
- Check 5 of "Every authenticated request" (`UseCase-AUTH.md:29`) reads `profile_permission` on every request, so a change reaches every
  session at its next request.

Order and dependencies:
- It runs one at a time against T2's UC-AUTH-015..016 (12d, a supervisor's credentials on the seller's screen).
- The advisor sees the list before it goes to the user.
- It makes c-136 c complete: until 23b, only `ADMIN` holds `audit.export`.
- It can run in parallel with 23c, which touches other modules.

**23c: integrations centre (c-135 b), read-only.** Expected use case UC-INT-007, `GET /api/v1/integrations/status`, one figure set per
connection, each linking to its screen:
- FEL: sales pending certification and those the certifier rejected recently, from a new `sales.api` read. UC-REP-006 already counts
  pending sales by reading `sale`; the centre asks `sales` instead and does not copy that SQL.
- Received DTEs: the latest batches and their alerts, `integrations`' own data.
- Bank statements: the latest per active account, from a new `treasury.api` read. This needs the new edge
  `integrations -> treasury` in the module table of `backend/CLAUDE.md`. The edge points down and has no cycle.
- Banguat: the latest exchange rate, from `ledger`'s exchange-rate lookup, which 16 (10c) builds.

Each part is shown only with its owner's read permission, as BR-REP-008 does for the dashboards. Expected rule BR-INT-008. It can run
before 16: the Banguat card then reads "no conectado" and 16's FX slice fills it. Or it runs after 16 with every card live.
Recommendation: after 16's FX slice, so no card is built twice.

**23d: data export for backups (c-134 a).** Admin only, audited, no restore and no reset. Expected use case UC-ORG-005: ask for an export
of the company's data and download it. Expected rule BR-ORG-004: what is exported and what never is. Never exported: credentials,
tokens, sessions, links, throttles, idempotency keys, outbox rows, platform tables. Design questions:
- It is the first asynchronous job. `API_CONVENTIONS.md` §9 describes jobs, but `platform` has no jobs package and no `/api/v1/jobs`
  endpoint exists (checked 2026-12-07). The slice builds the job runner and the job poll, and delivers the file through the file store
  (ADR-0019, presigned `GET`). Batch billing (21, T4) will be the second user of the runner: agree the runner with T4.
- The export touches every module's tables. Under "one owner per table", each module would contribute its own tables through an export
  interface. The interface lives in `platform.api` (as `FileStorage` does), so the base modules (`auth`, `audit`) can implement it too.
  `org` runs the job.

This needs an ADR (the job runner and the export interface) and the advisor. It goes last among the buildable slices: it benefits from the
other tracks' tables having settled, and each new table afterwards adds its part. Ids: UC-ORG-005..006, BR-ORG-004.

**23e: the INFILE connector (c-57 a). Blocked outside.** It is built when ASTRA delivers the contract and test credentials (a-11 a). It
implements `sales.api.FelCertifier` against INFILE and fills the DTE's issuer and establishment from the company profile and the branch's
establishment (23a). Neither is in `FelDocument` today
(`backend/modules/sales/src/main/kotlin/com/bbacore/sales/api/FelCertifier.kt:24-35` carries no issuer NIT and no establishment). That
is a change to a T4 port and an ADR-0018 amendment, which also designs the contingency (BR-INT-002) and verifies the Draft parameters.
Until then the simulator stays (ADR-0018). No ids are taken now. Its ids come from the UC-INT and BR-INT ranges T7 shares with 16 and
17, which are allotted when its list is written.

## Not slices
- c-58 b (the Asociación as another company): the onboarding plan (plan §5e). The company profile of 23a is the row that plan fills for
  each new company.
- c-108 c (petty cash): 17.
