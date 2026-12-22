# ADR-0013: Modularization of the backend and the web

- **Status:** Accepted
- **Date:** 2026-11-11
- **Deciders:** Mauricio Flores

## Context
Implementation starts. Three to five developers, split by layer (backend people and frontend people), will commit to `main`; there is no git host and no CI yet. The layout has to keep builds fast and keep people out of each other's files. ADR-0003 says the backend mirrors residentialview-backend and ADR-0002 reuses residentialview-web patterns; the user confirmed both and the same web tooling (2026-11-11).

Evidence gathered on 2026-11-11:

- **Prototype (V52).** Journal posting (`crearPartida` L2848), stock movement (`moverInventario` L846), numbering (`correlativo` L705) and the audit log (`log` L710) are each one function that every area calls, and nothing calls back. Approvals are per-entity copies of one three-stage shape. The period check is repeated in five area functions. Books and reports read sales, purchases and kardex state directly. Two-way edges: supplier balance reads purchases while purchasing reads supplier status; fiscal notes are split between the ledger and control patches.
- **Rules registry.** Cross-prefix references in `backend/rules/BR-*.md`: TAX is cited by PRL, SAL, PAY and AST; APR by SUP, PUR, INV and CLI; COA, PER and JRN cite each other.
- **ResidentialView** (one author, so it shows churn, not real merge conflicts). Twenty feature modules behind one Spring Boot app, three convention plugins, parallel builds with build and configuration cache. What hurt: modules importing other modules' repositories and entities; feature code collecting in `common` and `app`; a `test-support` module that depended on 17 modules, so any change reran every test; one `ErrorCode` enum in `common`; web libraries built into `dist/`; one central routes file and one menu file per area; boundaries enforced only by prose. Its most-changed files are the shared registries (`ERROR_CODES.md` 124 commits, `ErrorCode.kt` 111, `openapi.json` 110), not feature code.

## Options considered
Backend:
1. One Gradle module with packages per layer: simplest, but every change recompiles and retests everything and nothing enforces a boundary.
2. One Gradle module per use-case prefix (22 plus infrastructure): finest grain, but prefixes that cite each other (COA/PER/JRN, SUP/CLI) would need interface modules or cycles from day one.
3. Feature modules that group coupled prefixes, with a layered dependency graph, as in ResidentialView: about 20 modules, each owned by one area of the business.
4. Option 3 with every module split into `-api` and implementation: dependents test against fakes, so a hub change reruns fewer tests; doubles the module count before any measurement justifies it.
5. Separate services: contradicts `docs/architecture/arquitectura-tecnica.md` (one Spring Boot service) and breaks same-transaction posting and audit.

Web:
1. One app with flat feature folders and one routes file and one menu file (residentialview-web today): those two files are edited by every feature.
2. Nx workspace: affected builds and cache, but different tooling from residentialview-web.
3. One Angular CLI app with lazy areas, each owning its routes, menu and translations, reached through source path aliases.

## Decision
Backend option 3 and web option 3. The current module table and the coding rules live in `backend/CLAUDE.md` ("Modules") and `web/CLAUDE.md` ("Workspace layout"); this ADR records the principles.

**Backend**
- One deployable. Gradle multi-project: `backend/modules/<name>`, the boot jar in `backend/app`, three convention plugins in `backend/buildSrc`, versions in one catalog.
- The UC/BR prefixes stay the only taxonomy. A module groups prefixes that cite each other; inside it each prefix is a sub-package, so a later split is a move.
- Dependencies point down only, declared as `implementation`, never `api`. Work that must share a transaction (posting, numbering, approval, the audit event) is a direct call to a lower module. A lower module that needs something from above declares an interface in its own `api` package, implemented above, or publishes an event after commit.
- A module's public surface is its `api` package. Everything else is Kotlin `internal`, so importing another module's repository or entity fails at compile time.
- No feature code in `kernel`, `platform` or `app`. Each table has one owning module; only the owner writes it.
- Each module declares its own error-code enum and permission constants. A registry test compares them with the single `backend/ERROR_CODES.md` and `backend/PERMISSIONS.md`.
- One architecture test (Konsist) checks the dependency table, the `internal` rule and the no-feature rule.
- The prototype's two-way edges are resolved by placement: supplier balance is a payables read model in `purchasing`; fiscal notes belong to `sales`; books and statements live in `reporting`, the top, read-only module (amended 2026-12-08, slice 18c, the user's decision 1 on its list: `reporting` also writes its own budget tables, `budget_version`, `budget_line` and `budget_warning_threshold`, and nothing else; they feed no posting, and the module still reads the modules below it only).
- **Persistence is JPA** with `ddl-auto: validate`, plus JdbcTemplate for report and keyset queries.

**Web**
- One Angular CLI application built with esbuild. Areas are named like the backend modules and are lazy-loaded.
- Each area owns its routes, its menu entries and its translation namespaces. The shell holds one line per area.
- Imports go shell → areas → `widgets` → `ui`, `api`, `core`. Areas never import each other: data from another area comes through the generated client, and a shared component is promoted to `widgets` or `ui`.
- Path aliases point at source `public-api.ts` files. No library is built into `dist/`.
- The API client is generated from `backend/openapi.json` before start, build and test, and is not committed.
- A boundary script (ported from residentialview-web's `check-boundaries.sh`) enforces the import rules.

**Shared files** (the user keeps one `openapi.json`, one `ERROR_CODES.md` and one `PERMISSIONS.md`)
- `backend/openapi.json` is generated with sorted keys and is never merged by hand: on a conflict take either side and regenerate. A snapshot test fails when it differs from the build.
- `ERROR_CODES.md` and `PERMISSIONS.md` group their rows under one heading per module prefix, one code per row, sorted. `.gitattributes` gives them `merge=union`; because union merge keeps both versions of an edited row, the attribute is added together with the registry test.
- Migrations are timestamped and their slug starts with the module prefix.

**Cross-directory references** (each in one place; a split repo replaces it with a synced copy): backend tests read `../db/migrations` and, since 2026-11-13, `../db/bootstrap` (the role definitions, so tests and the local stack create the roles from one file) and `../db/seeds/data` (the V41 chart of accounts, so the `ledger` tests run against the same file the demo seed loads); the web generator reads `backend/openapi.json`; the web's translation check (`npm run i18n:check`) reads `backend/ERROR_CODES.md` and, since 2026-12-22 (UX final pass), `backend/PERMISSIONS.md` (every permission code has a label).

**Hand-off between layers.** The backend lands the endpoint stub first (controller signature, DTOs, permission, regenerated `openapi.json`). The web builds against the generated types, with mocked responses taken from the use case, while the behavior is filled in.

**What this does and does not buy.** A change in a leaf module recompiles and retests that module and the few above it. A change inside a hub (`ledger`, `platform`, `auth`) that keeps its public signatures skips recompiling its dependents, but Gradle reruns their tests, because the hub is on their test classpath. A hub is split into `<hub>-api` plus implementation (backend option 4) when `./gradlew check` after a body-only change in it takes more than 5 minutes on a developer machine.

**Build-time baseline, backend, 2026-11-13** (first slice: code in `kernel`, `platform`, `audit`, `auth`, `ledger`; 140 tests; one developer machine, warm Gradle daemon, Docker running):

| Run | Time | Test tasks that ran |
|---|---|---|
| `./gradlew check`, everything rerun and nothing from the cache | 17 s | all four (`platform`, `auth`, `ledger`, `app`) |
| `./gradlew check`, nothing changed | under 1 s | none |
| after a body-only change in `ledger` | 8 s | `ledger`, `app` |
| after a body-only change in `platform` (a hub) | 9 s | all four |

The hub case is the one to watch against the 5-minute trigger above. `platform`'s own tests also rerun when `auth` changes, because they use `test-support`, which depends on `auth`. The leaf-module case is measured when a leaf module has code.

**Build-time baseline, web, 2026-11-14** (shell, `core`, `ui`, `ledger`; 31 unit specs, 20 e2e specs; same machine, Angular build cache warm):

| Run | Time |
|---|---|
| `ng build` (production) | 2.0 s |
| `ng test` (every project) | 4.2 s |
| `ng test ledger` (one area) | 1.4 s |
| `npm run e2e` (20 specs, one worker, real stack) | 19 to 25 s over three runs |
| `npm run i18n:check`, `npm run boundaries` | under 0.2 s each |

Initial bundle 729 kB (158 kB transferred); the warning budget is 800 kB. `npm run test:affected` (built with the harness, 2026-11-14) skips every test project whose inputs did not change; a change in the `ledger` area reruns `ledger` and the shell (the shell's specs may import any area), and a change in `core` reruns every project.

**Merge rehearsal (2026-11-14),** in a throwaway repository with this repository's `.gitattributes` and copies of the three shared files: branch A added an error code, a permission and an endpoint; branch B added another of each next to A's; A was merged and B rebased onto it. `ERROR_CODES.md` and `PERMISSIONS.md` merged with no conflict and stayed sorted (`merge=union`). `openapi.json` conflicted, as expected for a generated file: take either side, then regenerate it from the merged code (`./gradlew :app:test --tests '*OpenApiSnapshotTest' -PupdateApiSnapshot`). When two branches insert rows at the same place, union keeps both in branch order, which can leave them unsorted; the registry tests fail on that, and the fix is moving one line.

**Web, as built (2026-11-14).** The client generator is our own script over openapi-typescript: types plus one service per tag, no generator dependency beyond the types. `If-Match` is sent by an HTTP interceptor from the versions the app has seen, as first planned (briefly built as an explicit header parameter, changed back on the user's decision of 2026-11-16; web/CLAUDE.md, "API client"). `@bba/ui` is one entry point until a screen loads pieces it does not use. The menu labels of every area load at start, since the menu shows before an area is opened.

**Web, the initial bundle (2026-12-07).** The initial bundle had grown to its 1.2 MB error budget. Measured with the build's metafile, the generated client was 27 kB of it; the largest share was the Material components behind every ui component, beside the framework that stays. The bundler places a file in every chunk whose entry reaches it by static imports, used there or not, and `core` imported the `@bba/api` barrel and the shell the `@bba/ui` barrel, so everything an area used from either sat in `main`. The split this ADR foresaw for `@bba/ui` is done, with entries per file rather than per group (`@bba/ui/<file>`, the shell's only way in), and the generated client gets the same: one entry per service (`@bba/api/<tag>`), the barrel keeping the models and helpers only, which the generator enforces. The two dialogs the shell opens on a click load then. The import directions do not change. Initial bundle 1.20 MB before, 671 kB after (159 kB transferred); `web/scripts/check-initial.mjs`, in the gate, fails when area, `widgets` or service code reaches it again (web/CLAUDE.md, "The initial bundle").

## Consequences
- Deviations from ResidentialView, on purpose: a version catalog; `internal` plus an architecture test where it has prose rules; per-module error-code enums; `api` tests inside each module, not in `app`; RLS tenant binding (it has none); a generated API client; source path aliases; routes and menu per area; a formatter check.
- ADR-0009, ADR-0010 and ADR-0011 are accepted in the same change. ADR-0010 is amended (the table is created before the retention period is decided) and ADR-0011 is amended (its checks run locally until a host exists; lint means a formatter check).
- `db/CLAUDE.md` names JPA; `backend/CLAUDE.md` gains "Modules"; `web/CLAUDE.md` gains "Workspace layout" and per-namespace translation files; the root `CLAUDE.md` phase and Git sections change; `docs/harness.md` gains the checks.
- `docs/architecture/arquitectura-tecnica.md` is not contradicted (it shows one Spring Boot service) and is not revised.
- Nothing here is exercised by more than one developer until a git host is chosen. The other developers cannot join before that; the pull and rebase flow and CI start then.
- Closed 2026-11-21: the approval engine design and the state-change guard (ADR-0017).
- Open: whether `sales` depends on `payroll` for billed hours or attendance arrives through `integrations` (UC-BIL); the base package name (`com.bbacore` is in the code since the skeleton of 2026-11-13; still to confirm, and renaming it is a mechanical move).
  - Status note (2026-12-12): `com.bbacore` is the base package of every module and has never been renamed; no separate confirmation is recorded in the repository, so treat it as settled in practice and the decision as still the user's to name.
- The build-time baseline (clean, after a leaf change, after a hub body change) is measured when the first slice exists and added here.
