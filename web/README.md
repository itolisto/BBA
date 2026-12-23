# web

Angular frontend of BBA CORE: one application, lazy areas named like the backend modules (`CLAUDE.md`, "Workspace layout"; ADR-0013).

## Setup

- Node 26.13.1 (`.nvmrc`; Angular 22 needs `^22.22.3 || ^24.15.0 || >=26`), then `npm ci`.
- Browser for the e2e specs, installed inside `node_modules`: `npm run e2e:install`.

## Commands

| Command                                   | Does                                                                                                     |
| ----------------------------------------- | -------------------------------------------------------------------------------------------------------- |
| `npm start`                               | `ng serve` on `http://localhost:4200`, `/api` proxied to `http://localhost:8080`                         |
| `npm run build`                           | production build into `dist/`                                                                            |
| `npm test`                                | every unit spec (`ng test`); one project: `npx ng test ledger --no-watch`                                |
| `npm run test:affected`                   | only the test projects whose inputs changed since they last passed                                       |
| `npm run e2e`                             | the e2e specs, on a stack that already runs on the e2e ports (normally run `../scripts/e2e.sh`, below)   |
| `npm run api:generate`                    | regenerates `projects/api/` from `../backend/openapi.json` (also runs before start, build, test and e2e) |
| `npm run boundaries`                      | the import rules                                                                                         |
| `npm run i18n:check`                      | the translation catalogues against the code and `../backend/ERROR_CODES.md`                              |
| `npm run format:check` / `npm run format` | Prettier                                                                                                 |
| `npm run icons:fetch`                     | downloads the icon subset listed in `projects/web/src/index.html` into `projects/ui/fonts/`              |

Before a commit request, from the repository root: `scripts/verify.sh` (add `--e2e` when the change touches a screen: the e2e specs the change can affect, `--e2e-all` for all of them; it runs the checks of this table, the design-system checks and the backend's). The design-system checks on their own, from the repository root: `bash .claude/skills/design-system/scripts/design-audit.sh` and `python3 -I .claude/skills/design-system/scripts/export-css.py --check` (the token stylesheet `projects/ui/src/styles/_tokens.scss` is generated from the skill's `tokens.json`).

## Running against the local stack (development)

From the repository root: `docker compose --profile seed up -d && docker compose wait seed` (migrations, then the demo seeds; `../db/README.md`). Then the API from `backend/`: `./gradlew :app:bootRun --args='--spring.profiles.active=dev'`. Then `npm start` here and sign in with a demo user of `../db/seeds/README.md` ("Demo users").

## Running the e2e specs

The specs never use the development stack: they create users, entries and invoices that cannot be deleted. From the repository root, `BBA_DEMO_PASSWORD=... scripts/e2e.sh` (the password is in `../db/seeds/README.md`) starts a stack of its own, runs the specs and removes it: a second copy of the compose file (project `bba-e2e`, PostgreSQL on 54330, Mailpit on 10260 and 18035), the API on 18080 and the web on 14200 (`ng serve`; with `BBA_E2E_DIST=1`, which `scripts/verify.sh --e2e` sets, the production build of `dist/web/browser` served by `e2e/support/serve-dist.mjs`, and `scripts/e2e.sh` refuses a build older than the sources), loaded from `db/migrations` and `db/seeds`. Your development stack on 54320, 8080 and 4200 can stay up and is not touched. `scripts/e2e.sh -- e2e/journal.spec.ts` runs one spec, `--keep` leaves the stack up to look at a failure, and `--replace` removes the one an earlier `--keep` left. Several worktrees can run their specs at once on separate lanes: `--lane auto` (or `BBA_E2E_LANE=auto`, which `scripts/verify.sh --e2e` passes through) takes the first free lane from 0 to 9; lane N is project `bba-e2e-N` with every port above plus N, and lane 0 is the stack described here. Run bare, `npx playwright test` aims at those same e2e ports and stops in `global-setup` when nothing is there; it refuses ports 4200 and 8080 unless `BBA_E2E_ALLOW_DEV_STACK=1`.

Which specs to run: `scripts/e2e.sh --affected` (what `scripts/verify.sh --e2e` runs) runs only the spec files a change can affect, and `scripts/e2e.sh --all` (`scripts/verify.sh --e2e-all`) runs the whole suite; with nothing affected the stack is not started. `scripts/e2e-affected.mjs` (repository root) keys each spec on a content hash of its inputs: the spec and its support files, the web areas it opens, the backend modules and migrations behind them, and what every spec shares (the shell, the seeds, the build config). The backend modules come from the spec's footprint, the `/api` calls it made on its last passing run (`serve-dist.mjs` logs them when `BBA_E2E_API_LOG` is set, joined to Playwright's JSON report), and from the static imports of its areas until it has one. A spec is skipped while its key is in the ledger `e2e-ledger.json` of the gitignored `.state` folder, which a run records only for the specs whose every test passed; `e2e/areas.json` holds what the code does not show, `node scripts/e2e-affected.mjs check` verifies the map and `explain <spec>` says why a spec is selected. The five smoke specs of `areas.json` rerun after any change.
