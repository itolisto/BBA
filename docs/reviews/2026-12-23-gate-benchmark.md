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

## After

(Filled in once stages 4 and 5 are in: S1 to S6 with `verify.sh --e2e`, S5 and S6 twice, `--e2e-all` once, D1 and D2.)
