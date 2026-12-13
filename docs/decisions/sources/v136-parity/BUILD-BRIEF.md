# Brief: build one track's slice (V136 parity plan, 2026-12-07)

You are building one approved slice of BBA CORE in your own git worktree. The user approved the list you build from. This brief and the
slice's list are your whole instructions; when they disagree with the repo's `CLAUDE.md` files, the repo wins and you stop and report.

## First, before anything else
1. You run in an isolated git worktree. Run `git status` and `git log --oneline -1`: the head must be `main`'s (0a87007 or later),
   clean. Then `git switch -c track/<name>` with the branch your prompt names, and confirm with `git rev-parse --abbrev-ref HEAD`.
2. Every file you write is inside this worktree. Nothing outside it, except the npm cache below. Other worktrees, including the main one
   at `/Users/mauricioflores/Documents/BBA`, are read-only for you: you may read them (for example to copy caches from), never write.
3. Read the repo's `CLAUDE.md`, `backend/CLAUDE.md`, `db/CLAUDE.md`, `web/CLAUDE.md`, then your list
   (`/Users/mauricioflores/.claude/plans/v136-parity/lists/<slice>.md`, including its "Approved" section at the end), and plan
   `/Users/mauricioflores/.claude/plans/v136-parity-plan.md` sections 5c, 5e and 5f (the user's answers on the lists override a list's
   recommendation).

## Setting up the build in your worktree (memory: local build env)
- JDK 21: Gradle needs `-Dorg.gradle.java.installations.paths=/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home` (pass it in
  `BBA_GRADLE_ARGS` for `scripts/verify.sh`).
- Gradle home: `GRADLE_USER_HOME=<your worktree>/backend/.gradle-user-home` (gitignored). Seed it by copying the main worktree's
  `backend/.gradle-user-home` (`cp -R`, a cache, 2.4 GB) into yours once; builds then run offline. Never point at the main worktree's
  home.
- Node 26.13.1 from nvm first on PATH (`~/.nvm/versions/node/v26.13.1/bin`). `web/node_modules`: copy the main worktree's (`cp -R`); if
  `npm ls` complains, `npm ci` with `npm_config_cache=/private/tmp/claude-501/s/425313951059/scratchpad/npm-<name>`,
  `NG_CLI_ANALYTICS=false`, `PLAYWRIGHT_BROWSERS_PATH=0`.
- zsh does not word-split variables: wrap long Gradle commands in a small script inside your worktree's gitignored build directory or
  pass them inline.
- Docker is shared with other tracks and projects: Testcontainers uses random ports, fine. **Do not run e2e** (`--e2e`, `scripts/e2e.sh`,
  `ng serve`, `bootRun`): ports are shared; the orchestrator runs e2e on the rebased branch before merging. Write the e2e specs your list
  names; they run later.

## How to build
- Follow the skills in `.claude/skills/` for each step: `write-usecase`, `add-business-rule`, `add-entity`, `add-endpoint`,
  `add-screen`, `design-system`. Glossary first for any new term.
- Ids only from your list and your track's range (plan §5e). Error and permission codes under your module's heading.
- Migrations: a timestamp after the newest in `db/migrations` at your start. If you can launch the `db-reviewer` agent, have it review
  each migration before you commit it; if you cannot, list the migrations in your report for review at merge.
- Consult the advisor (if you have it) before committing code that touches money, posting or void, RLS/tenancy, approvals or
  migrations, as `CLAUDE.md` says.
- `backend/openapi.json`: regenerate it after changing an endpoint (`./gradlew :app:test --tests '*OpenApiSnapshotTest' -PupdateApiSnapshot`),
  then `./gradlew ktlintFormat`.
- **Do not edit** the root `CLAUDE.md`, the long "What a module offers" paragraph of `backend/CLAUDE.md`, or
  `docs/architecture/arquitectura-tecnica.md`: write what they need in your report; the orchestrator updates them at merge. You may edit
  `backend/CLAUDE.md`'s module table row when your list adds a dependency edge (the architecture test reads it).
- Demo passwords: never typed, never copied anywhere.

## Gate and commits
- Each stage ends with `bash scripts/verify.sh` (no `--e2e`) green. Then commit on your branch with the repo's message style (see
  `git log`: `(scope) slice <id> stage <n>: <what>`), ending with these two lines:
  ```
  Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>
  Claude-Session: https://claude.ai/code/session_01B2uCXU6yco8WL52ep5jn9y
  ```
  Commit every green stage: an uncommitted worktree may be cleaned up.
- Never merge, rebase onto, push to or touch `main`; never force anything; never `rm -r`, `rm -rf`, `git clean`, `git reset --hard`,
  `find -delete` (global rule). To remove a file: `rm <file>` or move it to `~/.Trash`.

## Stop and report instead of guessing
- A rule conflict the list does not settle, an ADR the list did not plan, a change to a Confirmed rule beyond the user's answers, a
  design point the list leaves open that changes what the user sees or the accounting, or a stage the list says waits for another
  slice. Stop at the last green commit and report.

## Your final report
Branch name; each commit hash with its stage; the gate's last summary (steps passed and failed); the stages left and why; migrations
to review; what the orchestrator must update at merge (CLAUDE.md lines, the architecture document, shared registries); e2e specs written
but not run; anything not verified.

## e2e lanes (since 2026-12-08, main 2d7d1de)
Run every e2e with `BBA_E2E_LANE=auto` (e.g. `BBA_E2E_LANE=auto bash scripts/verify.sh --e2e`, or `scripts/e2e.sh --lane auto -- <spec>`): each worktree takes its own lane (project bba-e2e-N, ports plus N), so tracks no longer queue. Never `--replace`; never kill processes you did not start.

## Merge gate: the backend must really run (since 2026-12-08)
A merge request's gate log must show `./gradlew check` actually running tests on the final tree (minutes, not a 5 s cache hit). If Gradle reports it up to date, run `./gradlew check --rerun-tasks` (or `:modules:<m>:test --rerun-tasks` for each touched module plus ledger) before reporting green. 13a merged with a cached backend step and broke TC-TRE-008-04 on main.

## Migration numbers at merge (since 2026-12-08)
The last step of every merge prep: rename the branch's migrations into the next free slots after main's latest migration at that moment (e.g. main ends at V20261209000200 → yours become 000300, 000400 ...), update their references, and rerun the backend with --rerun-tasks. Ranges handed out earlier are only for building; they never decide the final number. A number above main's latest that another branch will undercut breaks Flyway on an already-migrated database (dev stack, AWS demo).

## ADR-0017 amendment numbers (assigned 2026-12-08)
6 PERIOD_REOPEN (13a, accepted) · 7 BUDGET (18c) · 8 STOCK_ADJUSTMENT (T-INV) · 9 THIRD_PARTY (T-SUP, unbuilt). The next one takes 10.

## Company 1's catalogue (after T-INV's merge)
Seed 140 adds about 2,567 unpriced goods (for purchase, not for sale) to the first demo company. Tests must search by code or name, never count all rows of company 1's products.

## Waiting on a run (since 2026-12-08)
Wait on the run's own background-task notice or on its pid (`while kill -0 $pid; do sleep 15; done`). Never on `pgrep -f "<pattern>"` (it matches the waiting shell's own command line and loops forever), and never on a log line a crashed or overwritten run may never write. Four such loops ran for up to six hours on 2026-12-08.

## Gates under load (since 2026-12-08)
Several gates at once exhaust the machine's local ports: backend tests fail with `BindException` / "Can't assign requested address" and no assertion of their own. Run Gradle with `--max-workers=3` and, at merge time, the coordinator gives the rebase go to one track at a time so only one full gate runs.

## Release numbers (ADR-0025, since 2026-12-08)
Tracks never change the version (`web/package.json`, `backend/build.gradle.kts`, `db/VERSION`) on their branch. The orchestrator commits `(release) 0.200.N` with `python3 -I scripts/version.py patch` right after each merge into main. `scripts/verify.sh` fails if the three numbers differ.
