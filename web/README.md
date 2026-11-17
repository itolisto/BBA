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
| `npm run e2e`                             | the e2e specs against the local stack (below)                                                            |
| `npm run api:generate`                    | regenerates `projects/api/` from `../backend/openapi.json` (also runs before start, build, test and e2e) |
| `npm run boundaries`                      | the import rules                                                                                         |
| `npm run i18n:check`                      | the translation catalogues against the code and `../backend/ERROR_CODES.md`                              |
| `npm run format:check` / `npm run format` | Prettier                                                                                                 |
| `npm run icons:fetch`                     | downloads the icon subset listed in `projects/web/src/index.html` into `projects/ui/fonts/`              |

Before a commit request, from the repository root: `scripts/verify.sh` (add `--e2e` when the change touches a screen; it runs the checks of this table, the design-system checks and the backend's). The design-system checks on their own, from the repository root: `bash .claude/skills/design-system/scripts/design-audit.sh` and `python3 -I .claude/skills/design-system/scripts/export-css.py --check` (the token stylesheet `projects/ui/src/styles/_tokens.scss` is generated from the skill's `tokens.json`).

## Running against the local stack

From the repository root: `docker compose up -d`, `docker compose run --rm migrate`, `docker compose run --rm seed`. Then the API from `backend/`: `./gradlew :app:bootRun --args='--spring.profiles.active=dev'`. Then `npm start` here and sign in with a demo user of `../db/seeds/README.md` ("Demo users").

The e2e specs need the demo password in `BBA_DEMO_PASSWORD` (it is in `../db/seeds/README.md`): `BBA_DEMO_PASSWORD=... npm run e2e`. They start `ng serve` when it is not running, and they fail at once with the reason when the API is not up.
