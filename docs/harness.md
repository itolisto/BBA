# Harness: how it grows

Principle: a skill is a **procedure** (ordered steps and a checklist); **rules** live in `CLAUDE.md` and `backend/rules/`; **templates** live in agents. Create a skill only after doing the task by hand once.

## Now

| Item | Purpose |
|---|---|
| `CLAUDE.md` + area `CLAUDE.md` | Routing table, contract rules, invariants |
| `.claude/settings.json` | Model (`opus`: Opus orchestrates; agents `builder` on Sonnet and `researcher` on Opus), advisor (`advisorModel: fable`, consulted on the triggers in the root `CLAUDE.md` "Models and the advisor"), effort, prototype freeze and the Vercel plugin turned off for this project (read-only git permissions are local: copy `.claude/settings.local.example.json` to `.claude/settings.local.json`). |
| agent `prototype-scout` | Locate a view or rule in the 4.6 MB prototype V231 (V136, V52 for history); report last-wins definition and lines |
| skill `write-usecase` | Prototype + rules → `UseCase-<module>.md`, UC and endpoint together |
| skill `add-business-rule` | Check the registry for overlap or conflict, then add the rule or open a conflict |
| skill `write-adr` | Record a decision |
| agent `db-reviewer` | Read-only review of migrations, SQL, views, indexes, counters and scripts against `db/CLAUDE.md` |
| backend architecture tests | `backend/app`: `ModuleDependencyTest` (Gradle edges against the table in `backend/CLAUDE.md`) and `ModuleEncapsulationTest` (Konsist: `internal` outside `api`, pure `kernel`, no feature code in `app`). Built 2026-11-13, each rule proven with a deliberate violation |
| backend registry tests | `backend/app`: `ErrorCodeRegistryTest`, `PermissionRegistryTest` compare the enums with `ERROR_CODES.md` and `PERMISSIONS.md` and fail on duplicated or unsorted rows (what `merge=union` in `.gitattributes` can leave) |
| formatter check | ktlint in every backend module (`./gradlew check`), one `.editorconfig` at the root |
| access declaration check | `backend/modules/platform`: the application does not start when a controller method lacks its access annotation or asks for a permission no module declares. Built 2026-11-13 |
| `api` tests by `TC` id | `backend/modules/auth`, `ledger`: every `api` test case of UC-AUTH and UC-COA, through the whole request pipeline, as the non-owner database role (`test-support`: `AbstractApiTest`, `TestClient`). Thirteen deliberate breaks of the code were each caught, 2026-11-13 |
| OpenAPI snapshot test | `backend/app`, `OpenApiSnapshotTest`: fails when `backend/openapi.json` differs from the build; `-PupdateApiSnapshot` regenerates it |
| web import boundaries | `web/scripts/check-boundaries.sh` (`npm run boundaries`): areas never import each other, `core` imports only the generated client, `ui` only `core`, the shell reaches an area only through its two entry points, a menu file holds type imports only, and (2026-12-07) the shell never imports the `@bba/ui` barrel. Each rule failed on a planted violation, 2026-11-14 (the last on 2026-12-07) |
| web initial bundle | `web/scripts/check-initial.mjs` (`npm run initial:check`), after the production build with `--stats-json`: the chunks `main` loads statically hold no area code but the menus, nothing of `widgets`, no generated service but `AuthApi`, and `main` does not reach the `@bba/ui` barrel; it names the import chain. Built 2026-12-07; a planted service import and a planted barrel import were each caught |
| web translations | `web/scripts/i18n-check.mjs` (`npm run i18n:check`): every code of `backend/ERROR_CODES.md` and every literal key in the code has a Spanish text; each namespace file keeps to its name. Built 2026-11-14 |
| web generated client | `web/scripts/generate-api.mjs`: the client is rebuilt from `backend/openapi.json` before start, build, test and e2e, so a changed contract breaks the web's compile, not its run |
| `e2e` tests by `TC` id | `web/e2e/`: every `e2e` test case of UC-AUTH and UC-COA, Playwright against the real local stack. Built 2026-11-14 |
| design-system checks on the web | `.claude/skills/design-system/scripts/design-audit.sh` at zero hits on `web/projects`; `export-css.py --check` (token stylesheet current); `contrast-check.py` (94 pairs, both themes) |
| gate `scripts/verify.sh` | Runs everything below in one go and lists every failure: contract check, contrast pairs, token inventory and stylesheet, design audit, the web's client generation, formatter, boundaries, translations, affected unit tests, production build and initial bundle check, and the backend's `./gradlew check`. `--e2e` adds the e2e specs (needs the stack), `--full` runs every web unit test, `--no-backend` / `--no-web` skip a side. Built 2026-11-14 |
| `scripts/contract-check.py` | Every `BR-` mention resolves; a Confirmed rule has an enforcing use case or declares the gap; a use case and its rules name each other; each use case has its endpoint row; permissions and error codes the use cases cite are in the registries; every operation in `backend/openapi.json` belongs to a use case with the same method and path, and every implemented use case has its operation; every `api` / `e2e` test case of an implemented use case has a test named by its `TC` id, no test names an unknown id, and no test case id is defined twice. Nine planted violations were each caught, 2026-11-14. Since 2026-11-20 it also warns when a "Not written yet" item or a `deferred:` parity row waits for a prefix that already has an implemented use case (the review of that day found three such deferrals gone stale) |
| web `test:affected` | `web/scripts/test-affected.mjs`: reruns only the test projects whose files, or the files of a project below them, changed since they last passed |
| skills `add-entity`, `add-endpoint`, `add-screen` | The procedures done by hand for the first slice (table + entity, backend endpoint, Angular screen), each with the slice as its worked example and a checklist ending in `scripts/verify.sh`. Written 2026-11-14 |
| `docs/status.md`, `backend/MODULE_API.md`, `db/SCHEMA_NOTES.md` | The on-demand homes of what used to swell the CLAUDE.md files (2026-12-12): what is built and the history; what each module's `api` offers; the schema register by table. Read when needed, never loaded by default |
| `scripts/doc-budget.sh` (in `verify.sh`) | Size budgets of the files loaded into context: root `CLAUDE.md` 12.5 KB, `web/` 20 KB, `backend/` 28 KB, `db/` 30 KB, each `SKILL.md` 15 KB. Over budget means history or a catalogue crept back in |
| use cases one file per UC | `backend/usecase/<MOD>/UC-<MOD>-NNN.md`, the module file `UseCase-<MOD>.md` its index (link lines). `scripts/contract-check.py` expands the links, so it reads each module as one text; `scripts/split-usecases.py` did the split (2026-12-12) |
