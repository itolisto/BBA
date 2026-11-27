# web

Angular frontend. Since 2026-11-14 the skeleton and the first slice are built: the shell (sign-in, company chooser, menu, home, no-access page), `core`, the `ui` components the slice needs, the generated client, and the `ledger` area with the chart of accounts. Commands and the local stack: `README.md`.

Decided: Angular (ADR-0002), no BFF, Spanish UI. Session tokens are httpOnly cookies the app never reads; use Angular's XSRF support (ADR-0006). Design system (ADR-0008): paper/navy/gold, Angular Material + CDK with a custom theme, light and dark from day one. Typeface Inter (self-hosted) and icon set Material Symbols Outlined are decided (ADR-0008). Tests: Vitest through the Angular `unit-test` builder, Playwright for e2e (ADR-0011).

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
                            payroll, integrations, reporting, org, auth, audit
```

Built so far: `web`, `core`, `ui`, `api`, `widgets` (the dimension options the journal, the account card, the bank movement and the purchase order share, and since 10a `reconciledVoidLink`, the link every module's void gives a `TRE_ENTRY_RECONCILED` refusal), and the areas `ledger` (chart, periods, journal), `org` (dimensions and number series), `reporting` (the books and statements of UC-FIN), `partners` (suppliers and customers, each with its approval), `treasury` (bank accounts and bank movements, and since 10a the bank reconciliation: "Conciliación bancaria", "Importar estado de cuenta", the statement's page, "Estado de conciliación bancaria", and "Liquidaciones de tarjetas"; since 10a-2 the match of book items alone and the deposit corrections and cheque returns recorded from a statement line), `purchasing` (purchase orders and their approval, supplier invoices, payables and supplier payments with their approval), `sales` (sale invoices with their FEL state, their issue and void, the customers' receipts and the receivables aging, and since 7d the cash sessions ("Caja", "Sesiones de caja") and the counter "Punto de venta", and since 10a-2 the corrections of a closed session's deposits on the session's page and the returned cheques on the receipt's page; the sales book is in `reporting`), `inventory` (products, stock, the inventory book and transfers), `auth` (users and profiles) and `audit` (the audit log); the shell holds the pages of the emailed links and the password change. An area gets a folder when its first use case is written (root `CLAUDE.md`, "Phase"). Each project with specs has an `ng test <project>` target (`web`, `core`, `ui`, `ledger`, `reporting`, `auth`, `audit`, `org`, `partners`, `treasury`, `inventory`, `purchasing`, `sales`).

- **Areas are named like the backend modules** (`backend/CLAUDE.md`, "Modules") and are lazy-loaded. `org` also holds dimensions, tax parameters and numbering series; `reporting` holds statements, books and the home dashboards; `auth` holds users, profiles and approval plans; an approval queue lives in the area of the entity it approves.
- **Each area owns** `public-api.ts` (its `ROUTES`), `<area>.routes.ts`, `<area>.menu.ts` (data only, alias `@bba/<area>/menu`) and its translation namespace files. The shell has one `loadChildren` line and one menu import per area: adding a screen never edits a shell file.
- **Imports go** shell → areas → `widgets` → `ui`, `api`, `core`. **Areas never import each other.** Data from another area comes through `@bba/api`; a component two areas need is promoted to `widgets` (domain-aware) or `ui` (generic). At the bottom, `core` imports only `@bba/api`, and `ui` imports only `@bba/core`.
- `@bba/ui` is one entry point for now; it splits into `@bba/ui/<group>` entries when one screen starts loading pieces it does not use.
- Path aliases point at source `public-api.ts` files. Nothing is built into `dist/` and no watcher is needed besides `ng serve`.
- `scripts/check-boundaries.sh` (`npm run boundaries`) enforces the import rules, including that an area's menu file holds type imports only. `npm run i18n:check` checks the catalogues. `npm run test:affected` runs only the test projects whose inputs changed since they last passed (`scripts/test-affected.mjs`, ledger in `.state/`, gitignored). All three run in the root `scripts/verify.sh`.

## API client

The typed client is **generated** from `backend/openapi.json` (ADR-0009); nobody hand-writes a client for an endpoint. Wire contract: `backend/API_CONVENTIONS.md`. `npm run api:generate` (`scripts/generate-api.mjs`) runs before start, build, test and e2e and writes `projects/api/`: the contract's types (openapi-typescript), one alias per schema (`AccountResponse`), and one service per OpenAPI tag (tag = backend module prefix: `AuthApi`, `CoaApi`) with one method per `operationId`. Path, query and header parameters go in one `params` object typed by the contract; the body is the second argument. The output is gitignored. Before an endpoint has behavior, build against the generated types with mocked responses taken from the use case (ADR-0013, "Hand-off between layers").

- **`If-Match` is sent by an interceptor** (`core`, `http/resource-versions.ts`; user decision, 2026-11-16). The generator tags every operation that declares the header with its resource id (the path parameter `id`); the interceptor reads the `version` of every object with an `id` in every response body (list items and single resources alike) and sends the newest one it has seen for that id, quoted. With no version known it sends nothing and the API answers `428 VERSION_REQUIRED`. Known edge: it is the newest version the app has seen, not necessarily the one on the user's screen, so if another view fetched the same resource after a screen opened it, a save from the stale screen passes the check. A screen that keeps a draft over a long time passes `header: { 'If-Match': ... }` itself, which wins over the interceptor. `Idempotency-Key` (one UUID per user intention, reused on a retry) is not sent by an interceptor: a page whose write takes one keeps an `IdempotencyKey` of `core` (`http/idempotency-key.ts`) per intention and reuses it on a retry (the counter and the cash dialogs, among others).
- A `412 VERSION_CONFLICT` reloads the resource and asks the user to review; it never overwrites silently.
- A `401 AUTH_UNAUTHENTICATED` on any call except the `/auth/*` calls tries one refresh shared by all concurrent requests and by the other tabs (Web Locks API; `core`, `session-renewal.ts`); a refused refresh (4 h idle or 8 h absolute, ADR-0006) goes to sign-in with the current route in `?volver=`, which only accepts a path inside the app. The session is in httpOnly cookies; the app keeps the user and permissions in memory and stores no secret in the browser.
- Calls use relative URLs. In development `ng serve` proxies `/api` to `localhost:8080` (`proxy.conf.json`, `changeOrigin: false`), so the API sees the app's own `Origin`.
- Lists use the page shape of the API (`hasNext`, `nextCursor`); an unknown enum value is shown as its raw code.
- **A file representation of an endpoint** (a report as CSV: the operation's own `GET` with `Accept: text/csv`) is downloaded through `FileDownload` of `core` (`http/file-download.ts`), the one place a path is written by hand: it must be the path of a generated operation, with the query the screen read with. A refused download answers the JSON error envelope inside a Blob; `FileDownload` gives it back as text so `toApiError` reads it like any other error.

## Design system

The design system **is the `design-system` skill** (`.claude/skills/design-system/`): `SKILL.md` has the principles, the non-negotiable rules, the decision tree and the Claude Design round-trip; `references/` has `tokens.json` (values), `foundations.md` (use, token inventory), `components.md` (catalogue, sizes, status tones, icons), `patterns.md`, `states.md`, `dialogs.md`, `destructive-actions.md`, `responsive.md`, `accessibility.md`, `review-checklist.md` and `prototype-audit.md` (why the prototype's styles were dropped); `scripts/` has `contrast-check.py` (pairs, inventory), `design-audit.sh` (grep audit of UI code) and `export-design-system.py` (the Design System artifact). Load it before any UI work. If `web/` becomes its own repo, the skill moves with it.

- Tokens only: no hex or rgb values, no ad hoc sizes, spacing or z-index, no `!important`.
- Components come from the catalogue (`bba-` prefix); add to the skill's `references/components.md` first.
- Both themes, every state, WCAG 2.2 AA. A colour change passes `python3 -I .claude/skills/design-system/scripts/contrast-check.py` and regenerates the inventory.
- Accessible dialogs (focus trap, Escape, focus return), real labels, no `alert()`/`confirm()`/`prompt()`.
- Before finishing UI work: `bash .claude/skills/design-system/scripts/design-audit.sh -v <changed paths>` adds zero hits.

i18n: the API sends codes only (`backend/CLAUDE.md`, "Errors are codes, not text"; registry `backend/ERROR_CODES.md`). The web owns every user-facing string: one translation catalogue per language (Spanish first), split into namespace files that each project owns (`projects/<core|ui|web>/i18n/<lang>.json`, `projects/areas/<area>/i18n/<lang>.json`), each holding its keys under its own name (`{ "ledger": { ... } }`). `core`, `ui` and `web` load at start, and so do the areas' files, because the menu needs their labels; an area's `loadChildren` is wrapped in `withNamespace` so its texts are there before its screens render. Keys follow error codes and enum values, with `params` as interpolation values formatted by the web (`es-GT`, GTQ). An unknown error code shows the generic message (and the `traceId` in an error state) and is logged as a bug; an enum value without a label shows its raw code. `npm run i18n:check` fails when a code in `backend/ERROR_CODES.md` has no translation, when a literal key in the code has none, or when a namespace file holds keys outside its name.

## Tests

- Unit specs (Vitest through `ng test`) sit next to the code they test; pure logic (the chart tree, the session renewal) is tested without a browser.
- e2e specs (Playwright, `e2e/`) are the use cases' `e2e` test cases, named by their `TC` id, run against a stack of their own that `scripts/e2e.sh` starts and removes (`README.md`; never the development stack, `e2e/support/stack.ts` holds its addresses): one at a time, against the freshly seeded demo tenant, and any spec that changes data puts it back in `finally`. A spec may change what the browser receives (`page.route`) only to reach a state the seeds do not have, and says so in a comment (TC-AUTH-002-10 refuses the renewal). The sign-in lock counts failures per network address and every spec connects from the same one, so a spec that fails a sign-in on purpose names its own address with `X-Forwarded-For` (TC-AUTH-001-04; the dev profile trusts the dev server's proxy).
- Playwright uses the full Chromium build (`channel: 'chromium'`): on this machine the headless shell never fires `requestAnimationFrame`, so no element counts as stable (found 2026-11-14).

Split-ready: keep this directory free of `../` references except root contract docs and the two inputs of ADR-0013 (the generator reads `backend/openapi.json`, `i18n:check` reads `backend/ERROR_CODES.md`).
