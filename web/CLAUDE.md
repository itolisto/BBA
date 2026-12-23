# web

Angular frontend. Commands and the local stack: `README.md`.

Decided: Angular (ADR-0002), no BFF, Spanish UI. Session tokens are httpOnly cookies the app never reads; use Angular's XSRF support (ADR-0006). Design system (ADR-0008, amended by ADR-0020 on 2026-12-07, by ADR-0024 on 2026-12-08 and by ADR-0028 on 2026-12-14 and 2026-12-19): the look of the prototype V136's shell (navy rail, pale-blue page, blue action) with V231's changes (the splash as the landing, since the UX audit only when nothing waits: sign-in lands on Por atender when it has actionable lines, ADR-0024 and ADR-0028 amendments of 2026-12-21, the navy rail footer, the boards full screen, the navy workspace with its orange main action on the screens V231 restyled) and V270's menu (ADR-0028: the rail lists V270's 16 groups and V338's 17th, "Atención al asociado", in `web/projects/web/src/app/shell/rail.ts`, and a click on a group opens its entries in a side panel beside the rail; Nóminas has V338's ten entries, the first a submenu that opens a second panel, amendment 1), Angular Material + CDK with a custom theme, light and dark from day one. Typeface Arial for the body (a system font) and icon set Material Symbols Outlined are decided (ADR-0020, ADR-0008); Open Sans 800, one self-hosted Latin woff2 with its licence (`projects/ui/fonts/`), only for the splash's signature and the entry's wordmark (ADR-0024, ADR-0028, ADR-0020 amendment; the rail's titles are Arial 700). Tests: Vitest through the Angular `unit-test` builder, Playwright for e2e (ADR-0011).

## Workspace layout

One Angular CLI application built with esbuild, npm, standalone components and signals, same tooling as residentialview-web (decision and reasons: ADR-0013).

```
projects/
  web/        shell: app.config, root routes, sign-in, rail layout, /me bootstrap
  core/       @bba/core     session, interceptors, permission guard and directive, i18n loader
  api/        @bba/api      generated client, not committed
  ui/         @bba/ui       design-system components (bba- prefix), tokens, theme
  widgets/    @bba/widgets  domain-aware shared pieces (account, partner and dimension pickers; the approval
                            timeline is the generic bba-stepper of ui, fed by each area)
  areas/<area>/             ledger, partners, purchasing, sales, treasury, inventory, assets,
                            payroll, integrations, reporting, org, auth, audit, association
```

What each area holds: its folder under `projects/areas/` (history: `docs/status.md`, "Web: built so far").

**Rules for every slice**

- An area gets a folder when its first use case is written.
- An area's new menu id also goes in the `built` list of `e2e/auth.sign-in.spec.ts` (TC-AUTH-001-01).
- The shell's `ALWAYS` entries, which show with no code, are `fx-rates` and `integrations-centre` (`rail.ts`, and `ALWAYS_IDS` in `e2e/support/menu.ts`); an entry that needs no code is the one case where a screen edits a shell file.
- An entry the rail's catalogue does not list takes its group from `MenuEntry.group`; `MenuEntry.anyOf` is for an entry any of several codes opens (`projects/core/src/lib/access/menu.ts`). A screen built for an entry the rail shows as "Próximamente" (`COMING_SOON` in `rail.ts`) uses the same menu id.
- Every slice's audit actions and event fields have their labels in the shared event catalogue of `widgets` (`projects/widgets/src/lib/events/`, keys `widgets.event.*`, the action list `EVENT_ACTIONS`); entity types stay in `projects/areas/audit/src/log/describe.ts`; histories render through the event formatter, never a raw code (UX-6).
- A path the shell serves from an area's routes (`/por-atender`, `/tableros` with reporting's `BOARD_ROUTES`) wraps them in `withNamespace` like an area's own; the shell holds the pages of the emailed links and the password change.
- The AWS demo is plain HTTP, not a secure context: `crypto.randomUUID`, `crypto.subtle`, `navigator.clipboard` and the like are undefined there, so such APIs are used only through the core/ui wrappers (`randomUuid` behind core's `IdempotencyKey`, `sha256Hex` in `@bba/ui`); `scripts/secure-context-check.mjs` enforces it. The fallbacks are temporary: remove them once every environment serves TLS (`docs/backlog.md` B-074).
- Each project with specs has an `ng test <project>` target (a new area adds its own).
- A status tone map a screen defines (for example `CUSTOMER_NOTE_TONE`, `SALE_NOTE_TONE`) is listed in the design system's status tone table (`components.md`).

**Shared pieces to reuse** (promote a second use to `widgets` or `ui`, never import another area)

- `projects/ui/src/lib/csv.ts`, `xlsx.ts` and `xml.ts`: the generic readers of an imported file; `file-upload.ts` is `bba-file-upload` (`multiple`).
- `projects/ui/src/lib/column-chart.ts` and `bar-chart.ts` (`bba-column-chart`, `bba-bar-chart`) with `chart-scale.ts` and `chart-view.ts`; `formatAmount` and `formatAxisMoney` in `format.ts`.
- `projects/ui/src/lib/stepper.ts` (`bba-stepper`): the approval timeline, fed by each area; `tabs.ts` (`bba-tabs`, `?vista=`).
- `projects/widgets/src/lib/dimension-options.ts`: the dimension, account and partner pickers' options.
- `projects/widgets/src/lib/reconciled-void.ts`: `reconciledVoidLink`, the link every module's void gives a `TRE_ENTRY_RECONCILED` refusal.
- `projects/widgets/src/lib/purchasing/invoice-form.ts`: `bba-invoice-form`, the supplier invoice form shared by purchasing and integrations (with the advance panel).
- `projects/widgets/src/lib/bank-institutions.ts`: the provisional list of banks, the web twin of `org.api.BankInstitutions`.
- `projects/areas/purchasing/src/list-rules.ts` (`statusesOf`, `sortIn`, `DocActionState`, `authorBarred`), `doc-actions.ts` (`confirmAndRun`, `shapedParams`, `ADVISED_REFUSALS`) and `account-choices.ts` (posting-account and dimension pickers' loaders) are shared by the payables screens.
- `projects/areas/reporting/src/shared/dimension-filter.ts`: `bba-dimension-filter`, the dimension filter bar of the reports (`?region=&sucursal=&centro=&linea=`).
- `projects/areas/auth/src/plans/plan-texts.ts`: the approval subject types' texts, to extend when a subject is added.

- **Areas are named like the backend modules** (`backend/CLAUDE.md`, "Modules") and are lazy-loaded. `org` also holds dimensions, tax parameters and numbering series; `reporting` holds statements, books and the home dashboards; `auth` holds users, profiles and approval plans; an approval queue lives in the area of the entity it approves.
- **Each area owns** `public-api.ts` (its `ROUTES`; `reporting` also exports "Por atender" and `BOARD_ROUTES`, which the shell's own paths load), `<area>.routes.ts`, `<area>.menu.ts` (data only, alias `@bba/<area>/menu`) and its translation namespace files. The shell has one `loadChildren` line and one menu import per area: adding a screen never edits a shell file.
- **Imports go** shell → areas → `widgets` → `ui`, `api`, `core`. **Areas never import each other.** Data from another area comes through `@bba/api`; a component two areas need is promoted to `widgets` (domain-aware) or `ui` (generic). At the bottom, `core` imports only `@bba/api`, and `ui` imports only `@bba/core`.
- `@bba/ui` has its barrel and one entry per file (`@bba/ui/<file>`, `import { ButtonComponent } from '@bba/ui/button'`). Areas and `widgets` may use either; the shell imports by file only (see "The initial bundle").
- Path aliases point at source files: each project's `public-api.ts`, and the two per-file entries, `@bba/api/<tag>` and `@bba/ui/<file>` (one wildcard alias each, so a new service or ui file needs no `tsconfig.json` edit). Nothing is built into `dist/` and no watcher is needed besides `ng serve`.
- `scripts/check-boundaries.sh` (`npm run boundaries`) enforces the import rules, including that an area's menu file holds type imports only and that the shell never imports the `@bba/ui` barrel. `npm run i18n:check` checks the catalogues. `npm run test:affected` runs only the test projects whose inputs changed since they last passed (`scripts/test-affected.mjs`, ledger in `.state/`, gitignored). All three run in the root `scripts/verify.sh`, and so does `scripts/check-initial.mjs` after the production build ("The initial bundle").

### The initial bundle

What loads before the first screen is `main` and the chunks it imports statically: the framework, the shell, `core`, the menus and the ui pieces the shell shows (1.2 MB error budget in `angular.json`). Everything else loads with the area that uses it.

- **Why it needs care.** The bundler (esbuild) places a file in the chunks of every entry that reaches it through static imports, used there or not, and keeps a `providedIn: 'root'` service wherever it is reached. A barrel reached from `main` therefore pulls into the initial bundle every file behind it that any area uses: until 2026-12-07 `core` imported `@bba/api` and the shell `@bba/ui`, and the initial bundle held every generated service, every ui component and the Material behind them (1.2 MB).
- **The rules.** A generated service is imported from its own entry, `@bba/api/<tag>`; `@bba/api` holds the models, `Params` and the `If-Match` helpers, never a service (the generator does it, "API client"). The shell and `core` import `AuthApi` only; the shell imports ui by file. A dialog the shell opens on a click (the password change, the sign-out confirmation) is loaded then, with `import()`, so its form stays out of `main`.
- **The check.** `scripts/check-initial.mjs` (`npm run initial:check`) reads the metafile of the production build (`ng build --stats-json`) and fails, naming the import chain, when the initial chunks hold an area's code other than its menu, anything of `widgets`, a generated service other than `AuthApi`, or when `main` reaches the `@bba/ui` barrel. The size budget alone would not notice one area slipping in now that the initial bundle is far below it.
- **Where it lands.** A service used by one area lands in that area's chunk; one used by several, in a small chunk they share. The ui barrel that areas import puts the ui components and their Material in one chunk shared by the areas (about 380 kB, loaded with the first area, usually "Inicio"); importing ui by file in the areas would split it further, not done yet.

## API client

The typed client is **generated** from `backend/openapi.json` (ADR-0009); nobody hand-writes a client for an endpoint. Wire contract: `backend/API_CONVENTIONS.md`. `npm run api:generate` (`scripts/generate-api.mjs`) runs before start, build, test and e2e and writes `projects/api/`: the contract's types (openapi-typescript), one alias per schema (`AccountResponse`), and one service per OpenAPI tag (tag = backend module prefix: `AuthApi`, `CoaApi`) with one method per `operationId`. Each service is imported from its own entry, `import { CoaApi } from '@bba/api/coa'`; the models come from `@bba/api` ("The initial bundle" says why). Path, query and header parameters go in one `params` object typed by the contract; the body is the second argument. The output is gitignored. Before an endpoint has behavior, build against the generated types with mocked responses taken from the use case (ADR-0013, "Hand-off between layers").

- **`If-Match` is sent by an interceptor** (`core`, `http/resource-versions.ts`; user decision, 2026-11-16). The generator tags every operation that declares the header with its resource id (the path parameter `id`); the interceptor reads the `version` of every object with an `id` in every response body (list items and single resources alike) and sends the newest one it has seen for that id, quoted. With no version known it sends nothing and the API answers `428 VERSION_REQUIRED`. Known edge: it is the newest version the app has seen, not necessarily the one on the user's screen, so if another view fetched the same resource after a screen opened it, a save from the stale screen passes the check. A screen that keeps a draft over a long time passes `header: { 'If-Match': ... }` itself, which wins over the interceptor; an empty `If-Match` set by the caller means "no version" and is removed (the first save of a draft that a `PUT` creates under its parent's id, UC-PRL-036). `Idempotency-Key` (one UUID per user intention, reused on a retry) is not sent by an interceptor: a page whose write takes one keeps an `IdempotencyKey` of `core` (`http/idempotency-key.ts`) per intention and reuses it on a retry (the counter and the cash dialogs, among others).
- A `412 VERSION_CONFLICT` reloads the resource and asks the user to review; it never overwrites silently.
- A `401 AUTH_UNAUTHENTICATED` on any call except the `/auth/*` calls tries one refresh shared by all concurrent requests and by the other tabs (Web Locks API; `core`, `session-renewal.ts`); a refused refresh (4 h idle or 8 h absolute, ADR-0006) goes to sign-in with the current route in `?volver=`, which only accepts a path inside the app. The session is in httpOnly cookies; the app keeps the user and permissions in memory and stores no secret in the browser.
- Calls use relative URLs. In development `ng serve` proxies `/api` to `localhost:8080` (`proxy.conf.json`, `changeOrigin: false`), so the API sees the app's own `Origin`.
- Lists use the page shape of the API (`hasNext`, `nextCursor`); an unknown enum value is shown as its raw code.
- **A file representation of an endpoint** (a report as CSV: the operation's own `GET` with `Accept: text/csv`) is downloaded through `FileDownload` of `core` (`http/file-download.ts`), the one place a path is written by hand: it must be the path of a generated operation, with the query the screen read with. A refused download answers the JSON error envelope inside a Blob; `FileDownload` gives it back as text so `toApiError` reads it like any other error. An operation whose only answer is a file (the audit log's CSV, UC-AUD-003) gets no method in the generated client: `FileDownload` takes its path from `backend/openapi.json` like a report's.

## Design system

The design system **is the `design-system` skill** (`.claude/skills/design-system/`): `SKILL.md` has the principles, the non-negotiable rules, the decision tree and the Claude Design round-trip; `references/` has `tokens.json` (values), `foundations.md` (use, token inventory), `components.md` (catalogue, sizes, status tones, icons), `patterns.md`, `states.md`, `dialogs.md`, `destructive-actions.md`, `responsive.md`, `accessibility.md`, `review-checklist.md` and `prototype-audit.md` (why the prototype's styles were dropped); `scripts/` has `contrast-check.py` (pairs, inventory), `design-audit.sh` (grep audit of UI code) and `export-design-system.py` (the Design System artifact). Load it before any UI work. If `web/` becomes its own repo, the skill moves with it.

- Tokens only: no hex or rgb values, no ad hoc sizes, spacing or z-index, no `!important`.
- Components come from the catalogue (`bba-` prefix); add to the skill's `references/components.md` first.
- Both themes, every state, WCAG 2.2 AA. A colour change passes `python3 -I .claude/skills/design-system/scripts/contrast-check.py` and regenerates the inventory.
- Accessible dialogs (focus trap, Escape, focus return), real labels, no `alert()`/`confirm()`/`prompt()`.
- Before finishing UI work: `bash .claude/skills/design-system/scripts/design-audit.sh -v <changed paths>` adds zero hits.

i18n: the API sends codes only (`backend/CLAUDE.md`, "Errors are codes, not text"; registry `backend/ERROR_CODES.md`). The web owns every user-facing string: one translation catalogue per language (Spanish first), split into namespace files that each project owns (`projects/<core|ui|widgets|web>/i18n/<lang>.json`, `projects/areas/<area>/i18n/<lang>.json`), each holding its keys under its own name (`{ "ledger": { ... } }`). `core`, `ui`, `widgets` and `web` load at start, and so do the areas' files, because the menu needs their labels; an area's `loadChildren` is wrapped in `withNamespace` so its texts are there before its screens render. Keys follow error codes and enum values, with `params` as interpolation values formatted by the web (`es-GT`, GTQ). An unknown error code shows the generic message (and the `traceId` in an error state) and is logged as a bug; an enum value without a label shows its raw code. `npm run i18n:check` fails when a code in `backend/ERROR_CODES.md` has no translation, when a permission code in `backend/PERMISSIONS.md` has no label (`auth.resources.<resource>`, `auth.actions.<action>`), when a literal key in the code has none, when a key built in the code (`'x.y.' + …`) has no object under its prefix, or when a namespace file holds keys outside its name.

## Tests

- Unit specs (Vitest through `ng test`) sit next to the code they test; pure logic (the chart tree, the session renewal) is tested without a browser.
- e2e specs (Playwright, `e2e/`) are the use cases' `e2e` test cases, named by their `TC` id, run against a stack of their own that `scripts/e2e.sh` starts and removes (`README.md`; never the development stack, `e2e/support/stack.ts` holds its addresses): one at a time, against the freshly seeded demo tenant, and any spec that changes data puts it back in `finally`. A spec may change what the browser receives (`page.route`) only to reach a state the seeds do not have, and says so in a comment (TC-AUTH-002-10 refuses the renewal). The sign-in lock counts failures per network address and every spec connects from the same one, so a spec that fails a sign-in on purpose names its own address with `X-Forwarded-For` (TC-AUTH-001-04; the dev profile trusts the dev server's proxy).
- `scripts/verify.sh --e2e` runs only the spec files a change can affect (`scripts/e2e-affected.mjs`, how: `README.md`), `--e2e-all` every one; both on the production build beside the backend check.
- Playwright uses the full Chromium build (`channel: 'chromium'`): on this machine the headless shell never fires `requestAnimationFrame`, so no element counts as stable (found 2026-11-14).

Split-ready: keep this directory free of `../` references except root contract docs and the two inputs of ADR-0013 (the generator reads `backend/openapi.json`, `i18n:check` reads `backend/ERROR_CODES.md` and `backend/PERMISSIONS.md`).
