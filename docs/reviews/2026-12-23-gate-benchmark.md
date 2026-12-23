# Gate benchmark: before and after (2026-12-23)

The plan "a faster gate before push, and a smarter deploy" (user, 2026-12-22) is measured here: the same scenarios before and after its stages. Machine: 16 CPUs, 64 GB, macOS; no other session's build or e2e lane running during a measurement (an idle BIA-mx stack and an idle lane 8 were up).

## Before (main at c1aa63b4 and d11707b1)

| Measurement | Result |
|---|---|
| `verify.sh --e2e`, backend cached (a docs or web-only change), run 1 | passed, **2976 s (49.6 min)** |
| of which the browser suite (`e2e.sh`, lane 0) | 2935 s: compose 3, migrate 4, seed 2, API 14, web 14, specs 2908 (693 passed, 6 skipped) |
| `verify.sh --e2e` with `BBA_GRADLE_ARGS=--rerun-tasks`, run 2 | **failed**: browser suite 2956 s (693 passed, specs 2904), then the backend failed 488 tests on port exhaustion (below); not a time sample |
| Earlier full gate on ebecd6fc (2026-12-22) | passed, about 62 min: browser suite 3071 s, backend 670 s (7 of 18 test tasks ran) |
| S5, a real `ledger` edit, `verify.sh` without e2e (after d11707b1) | passed, 493 s; backend 454 s, 12 test tasks ran, 6 up to date |
| Every backend test cold, `./gradlew check --rerun-tasks` (after d11707b1) | passed, 490 s, 4,451 tests |
| Deploy dry run (`deploy.sh --dry-run`) | 16 s: build-api 2, build-web 12, bundle 2 |

Today the gate is sequential, so its time for a change is the sum: about **50 min** when the backend is cached (S1 to S3), about **57 min** for a change low in the module table (S5: 2935 + 454 + about 40 s of the other checks), about 58 min when every module reruns (S6 and anything under `kernel`, `platform` or `test-support`).

What the numbers say:
- **The browser suite is the gate**: 48.5 minutes in both runs (2908 s and 2904 s of specs). Its stack starts in about 37 s, so a database snapshot (the plan's stage 3) would save about 7 s; dropped.
- **Variance is small**: the two browser runs differ by 4 s.

### Found while measuring: a full backend run ran out of ports
Run 2 forced every module's tests at once and 488 failed with `BindException: Can't assign requested address`. Each `ownerConnection()` and `appConnection()` of the test support opened a new connection; closed connections wait 30 s in TIME_WAIT and the machine has 16,384 ephemeral ports. Normal runs rerun a few modules and never hit it; any change to `kernel`, `platform` or `test-support` would have. Fixed in d11707b1 (the test support reuses connections and resets each one with `DISCARD ALL`); the cold run then passed with TIME_WAIT peaking at 189. The backend "before" times above are taken after this fix, since without it there is no passing cold run to time.

## After stage 1: the backend beside the browser suite

`verify.sh --e2e` starts `e2e.sh` in the background, waits until its API is up, and runs `./gradlew check` beside the specs; the e2e API runs from its boot jar, so no Gradle build stays open during the specs.

| Measurement | Before | After stage 1 |
|---|---|---|
| S5, a real `ledger` edit, `verify.sh --e2e` | about 3430 s (57 min, sequential: 2935 + 454 + about 40) | passed, **2868 s (47.8 min)** |
| browser suite (specs) | 2908 s, 2904 s | 2806 s, 693 passed, no flaky failure |
| backend check (12 test tasks) | 454 s alone | 478 s beside the specs |
| API start | 14 s (`bootRun`) | 9 s (jar: build 1 s, start 8 s) |
| web start (`ng serve`) | 14 s | 21 s (the backend compiles beside it) |
| TIME_WAIT peak | (2,100 on 2026-12-18 before the pool fix) | 1,083 |

A first try failed 199 specs with connection refused: Node 26's V8 aborted inside `ng serve` (`Lazy deopt after a fast API call with return value is unsupported`) after spec 470, a random abort seen once before. Its backend half had also been restored from the build cache (the scratch edit was byte-identical to the one of the "before" sample), so it measured nothing; the rerun used a unique edit. Stage 2 takes `ng serve` out of the gate.

## After stage 2: the browser suite on the production build

`verify.sh --e2e` runs the specs on the build it has just made (`BBA_E2E_DIST=1`): `web/e2e/support/serve-dist.mjs` serves `dist/web/browser` and passes `/api` to the e2e API unchanged, in place of `ng serve`. `e2e.sh` refuses a build older than the web sources.

| Measurement | Before | After stage 2 |
|---|---|---|
| `verify.sh --e2e`, backend cached (S1 to S3 until stage 4) | 2976 s (49.6 min) | passed, **1838 s (30.6 min)** |
| browser suite (specs) | 2908 s, 2904 s | **1775 s**, 693 passed, 6 skipped, no failure |
| web start | 14 s (`ng serve`; 21 s beside the backend) | 1 s |

The gain is far larger than the start-up: every spec runs faster on the production build (minified chunks loaded whole, no development-mode checks, no Vite module graph), about 39% off the specs' time. It also takes `ng serve`, and its random V8 abort, out of the gate.

## After stages 4 and 5: affected specs only, and the web-only deploy

Main at 5e1878fa (stage 4: 065d4e15 and f4ad2336; stage 5: 5e1878fa, its security fix ecc2d712). Each scenario is one scratch line in the main worktree, `verify.sh --e2e` timed, the line reverted, and the selector's ledgers put back, so every scenario starts from the same state: all 140 spec files recorded at HEAD by an `--e2e-all` run. S3 and S6 select every spec, so they were checked for selection only; their time is the `--e2e-all` run's.

| Scenario | Before | After | Specs run | Result |
|---|---|---|---|---|
| `--e2e-all`, the whole suite (backend cached) | 2976 s (49.6 min) | **1846 s (30.8 min)** | 140 of 140 (693 tests) | passed |
| S1 docs only (`docs/backlog.md`) | 2976 s (49.6 min) | **41 s** | 0 | passed |
| S2 one web area (a payroll page) | 2976 s (49.6 min) | **413 s (6.9 min)** | 20 (150 tests in 5.8 min) | passed |
| S2b the same, with a payroll message broken on purpose | — | 418 s | 20 | **failed as it must**: TC-PRL-089-07 and TC-PRL-091-16 |
| S3 the shared `ui` library | 2976 s (49.6 min) | about 1846 s (as `--e2e-all`) | 140 | selection only |
| S4 backend, top module (`association`) | about 3110 s (52 min: 2935 + about 140 + about 40) | **698 s (11.6 min)** | 52 (299 tests in 10.6 min) | specs passed; one backend test over its time limit (below) |
| S4 again, same tree | the same | 186 s | 0 (the failed test task reran, 138 s) | passed |
| S5 backend, low module (`ledger`) | about 3430 s (57 min) | **1926 s (32.1 min)** | 132 (672 tests in 31 min; backend 499 s beside them) | passed |
| S5 again, same tree | the same | **45 s** | 0 | passed |
| S6 a seed file | about 3480 s (58 min) | about 1850 s (as `--e2e-all`, every backend module beside it) | 140 | selection only |
| D1 deploy, web-only diff (dry run) | 16 s, 97 MB bundle | **13 s, 1.8 MB** (no API build) | — | `deploy: web-only release` |
| D2 deploy, backend diff (dry run) | 16 s, 97 MB | 15 s, 97 MB | — | `deploy: full release` |

What the numbers say:
- **The gain is selection.** A change that touches nothing the specs reach costs the fixed checks only (about 40 s); one web area, about 7 minutes; a top backend module, about 12. A change low in the module table still selects nearly everything (ledger 132 of 140, `kernel` all 140), so it gains only stages 1 and 2: 57 to 32 minutes.
- **A second run on the same tree is near free** (45 s, or the failed task alone), because the ledger keeps each spec's key from its last pass.
- **The selection does not skip what it should run:** S2b's broken message failed the two specs that assert it, and the backtest over 40 commits missed none.
- **The deploy's real gain is on the box, not in the dry run:** a web-only release uploads 1.8 MB instead of 97, and skips the migration and the API restart (no downtime). It is measured on the next real deploy, which is full (no local live record exists yet).

### Found while measuring
- **Docker's disk filled up.** The first S5 run failed hundreds of backend tests ("could not extend file", then connection refused) when Docker's 55 GB disk reached 99%, after another project's stack started on the machine. The build cache (20.7 GB) was pruned with the user's approval and S5 rerun; the table holds the rerun. A gate that fails with "could not extend file" is a full Docker disk, not the code.
- **A time limit under load.** TC-ASO-066-11 requires 400 loans applied in under 2 s; with the backend running beside the browser suite (stage 1) it went over once and passed on the rerun. Three backend test files assert a time limit; if one fails again, its limit gets the headroom of a loaded machine.
- **The ledger keeps one key per spec**, so a revert or a branch switch reruns the specs the change had touched even though they passed on that tree before. Keeping the last few keys per spec would make that free; not done.
