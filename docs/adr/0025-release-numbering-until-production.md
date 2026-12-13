# ADR-0025: Release numbering until production

- **Status:** Accepted
- **Date:** 2026-12-08
- **Deciders:** the user (2026-12-08, in chat: the three numbers in step and following the prototype until production; a bump on every merge into main; 0.200.N, then 0.231.0 at parity)

## Context
The web, the backend and the database are kept split-ready (ADR-0001), and each carries a release number of its own:
- the web's is `web/package.json` (the app shows it as "Versión" on sign-in and "Mi cuenta");
- the backend's is `backend/build.gradle.kts`;
- the database's is `db/VERSION`.

Until 2026-12-08 the web said 0.1.0 and the backend 0.0.1-SNAPSHOT, and neither moved as slices merged. The client's prototype is the functional reference (`CLAUDE.md`, "The prototype"), and the work is measured by parity with it: V231 since 2026-12-08. On 2026-12-08 the user set all three to 0.200.0, since the system is not yet in parity with V231.

Before production, every slice changes the three directories together, so one number says what was delivered. After production a change may touch one service only, and its number should move alone.

## Options considered
1. **One number for the three, raised on every merge into main, its minor following the prototype until production; independent numbers after.**
   - Cost: a bump commit after each merge.
   - Cost: a check in the gate that the three agree.
2. **Independent numbers from now.**
   - Cost: the numbers say nothing about parity.
   - Cost: a slice that touches all three needs three bumps decided one by one.
3. **No number in the files; git tags only.**
   - Cost: the app cannot show its version, and a split directory loses it.

## Decision
Until production, the web, the backend and the database carry the **same** version, `0.MINOR.PATCH`.

- **Patch:** every merge into main (a slice, a track or a fix) raises it by one. Commits that change only docs or the harness, with nothing under `web/`, `backend/` or `db/`, do not bump.
- **Minor:** it names the prototype the system is in parity with.
  - While parity with the reference prototype is incomplete, the minor stays 200 (0.200.N).
  - Full parity with prototype V231 sets **0.231.0**.
  - A newer reference prototype VXXX then starts the next run of patches toward 0.XXX.0.
- **Production:** the first production release is **1.0.0**. From then on each of the three versions on its own, raised only when its directory changes.

`scripts/version.py` reads, checks and raises the three numbers together: `patch`, `set X.Y.Z`, `check`. `scripts/verify.sh` runs `check` and fails while they differ.

Who bumps: the bump is a commit of its own, `(release) 0.200.N`, made right after each merge into main, by whoever merges (the orchestrator, for parallel tracks). A track never bumps on its branch, so two tracks can never claim the same number.

## Consequences
- Easier: the "Versión" on screen, the backend build and `db/VERSION` say which delivery a stack runs, and the minor says how far parity has come.
- Harder: each merge is followed by a bump commit; forgetting it is not caught by the gate (it checks agreement, not freshness).
- At production this ADR is amended. The check in `scripts/verify.sh` is dropped then, or turned into a per-directory rule.
- Documents changed with this decision:
  - root `CLAUDE.md`, "Git";
  - `db/README.md`, the `VERSION` row;
  - `scripts/verify.sh`, the "versions in step" step;
  - the build brief of the parallel tracks (`docs/decisions/sources/v136-parity/BUILD-BRIEF.md`).
- `docs/architecture/arquitectura-tecnica.md` says nothing about release numbers, so it stays correct.
