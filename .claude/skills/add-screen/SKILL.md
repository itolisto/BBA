---
name: add-screen
description: Use when building an Angular screen for a use case in web/: a new area if needed, routes and menu entry behind a permission guard, components from the design-system catalogue, every state, Spanish translations, and Playwright e2e specs named by TC id against the real stack.
---

# Add a screen (web)

The rules are in `web/CLAUDE.md` (layout, imports, API client, i18n, tests) and the `design-system` skill (load it first). This skill is the order of the steps. Worked example: the chart of accounts in `web/projects/areas/ledger/` (`chart/chart-page.ts`, `chart/account-card.ts`, `chart/chart-tree.ts`, `ledger.routes.ts`, `ledger.menu.ts`, `i18n/es.json`) and its specs `web/e2e/coa.chart.spec.ts`.

## Before

1. The use case is approved and its endpoint is in `backend/openapi.json` (a stub is enough, `add-endpoint` step 2). `npm run api:generate` gives the typed service (`CoaApi`, imported from its own entry `@bba/api/coa`) and models (from `@bba/api`).
2. The prototype behavior was checked with the `prototype-scout` agent and the differences are in the use case.
3. Every component the screen needs is in the design-system catalogue (`references/components.md`); a missing one is added there first, then built in `web/projects/ui/src/lib/` and exported from its `public-api.ts`.

## Steps

1. **Area** (only if it does not exist; named like the backend module): `projects/areas/<area>/src/public-api.ts` (exports `<AREA>_ROUTES` only), `<area>.routes.ts`, `<area>.menu.ts` (a `MenuGroup`, type imports only), `i18n/es.json` (keys under `"<area>"`), `tsconfig.spec.json`; the aliases `@bba/<area>` and `@bba/<area>/menu` in `web/tsconfig.json`; a test project in `angular.json`; in the shell, one `loadChildren` line wrapped in `withNamespace('areas/<area>', ...)` in `app.routes.ts` and one import in `shell/menu.ts`.
2. **Route and menu:** the route in the area's routes file with `canActivate: [requirePermission('<code>')]`; the menu entry with the same permission, an icon from the subset, a Spanish slug. State that must survive a reload (selection, filters, sort) goes in the query string.
3. **Logic apart from the template:** pure functions (tree building, search, mapping) in their own file with a unit spec next to them.
4. **Page:** `bba-page-header` (one `h1`), then the pattern of `patterns.md`; data through the generated service only; loading, error (`bba-error-state` with retry), empty and filtered-empty for every region; actions with `[loading]` and an in-flight guard; the server decides permissions, the UI only hides what the user cannot do (`*bbaCan`, `SessionStore.can`).
5. **Writes:** only the changed fields (the interceptor of `core` adds `If-Match` from the version the app last saw; a screen that keeps a draft for long may pass its own `header: { 'If-Match': ... }`), the answer replaces the local copy, `412` reloads and keeps the user's choices to apply again, other errors show their translated code, success is a `ToastService` toast. Every write button stays locked until the failure, the fresh data or the next screen (`design-system`, `states.md`, "Write buttons").
6. **Texts:** every string is a key in the area's `es.json`; enum values have labels (an unknown one shows its raw code); error codes are already in `core`. Run `npm run i18n:check`.
7. **Icons:** a new name goes into `icon_names=` in `projects/web/src/index.html` (sorted), then `npm run icons:fetch`, and into the catalogue's icon table.
8. **Look at it:** light and dark at 375, 768, 1280 and 1600 px, plus every state (loading, error, empty, disabled, conflict). No horizontal page scroll. Fix what you see before writing specs.
9. **e2e specs** in `web/e2e/<area>.<screen>.spec.ts`: one test per `e2e` test case, titled `TC-XXX-NNN-NN <scenario>`, against the real stack; restore any data you change in `finally` (`e2e/support/api.ts`); `page.route` only to reach a state the seeds lack, with a comment saying why.
10. **Use case status:** "Implemented (backend and web)" in the module file and the index; note anything the web leaves out.
11. **Gate:** `npm run format`, then `scripts/verify.sh --e2e` with the stack up (it runs boundaries, i18n, affected unit tests, the production build, the design audit, the contract check, and the e2e specs).

## Checklist

- [ ] Use case approved; generated client used, nothing hand-written for the endpoint
- [ ] Area files and the shell's two lines only if the area is new; the area imports no other area
- [ ] Route guarded by the permission; menu entry with the same permission
- [ ] Components from the catalogue; tokens only; `.claude/skills/design-system/scripts/design-audit.sh` at zero
- [ ] Every state designed; writes send `If-Match`, handle `412`, toast on success
- [ ] Every string translated; `i18n:check` passes
- [ ] Looked at in both themes and four widths
- [ ] An e2e spec per `TC` id, data restored
- [ ] `scripts/verify.sh --e2e` passes
