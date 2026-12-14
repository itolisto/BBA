# T-UI use-case lists (draft for approval, 2026-12-14)

T-UI (`track/ui-v270`) builds ADR-0028 as accepted in one slice, U1. U1 replaces the accordion in `bba-sidenav` with V270's side panel and restyles the rail with the measured values. It adds V270's 16 groups, with "Presupuestos" and its two headings, and shows V270's entries that have no screen yet as "Próximamente", gated by permission codes. Driving answers: R-51, R-49 (ADR-0024 1d stands), R-50, "V270 menu groups", "ADR-0028 op. 6" (Arial 700), and "ADR-0028, ADR-0029" (`docs/decisions/register.md:550-558`). U1 is web and docs only: no endpoint, table, rule, permission or error code, so it takes no id. Provisional points: the soon ids and their codes, the group mark's form, the token reuses, and the Escape key below md.

## U1: the side panel, the rail's restyle and the 16 groups

### 1. Entities
None. No backend, endpoint or migration (ADR-0028, Consequences).

### 2. Use cases
| UC | Title | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-AUTH-004 (rev., web text only) | Get the current user and permissions: the menu becomes V270's panel and 16 groups | `GET /api/v1/me`, unchanged | none (session) | BR-APR-005, BR-APR-006 |

The text changes at `backend/usecase/AUTH/UC-AUTH-004.md:20` ("Web, ADR-0024 1g" becomes "Web, ADR-0028": the panel, the 16 groups, the headings, "Próximamente" gated by codes) and in the parity rows `backend/usecase/UseCase-AUTH.md:90-91` (V270's `buildMenu22`, L14424, gates by profile name; ours by code). TC-AUTH-004-08 is unchanged. No new TC id: the menu e2e are named by UC id (`web/e2e/menu.rail.spec.ts`), as today.

### 3. Rules
None new or revised. BR-APR-005 holds as written: the gating stays by code, never by profile name.

### 4. Design
- **Group ids** (`RAIL_GROUP_IDS`, `web/projects/core/src/lib/access/menu.ts:37`), in V270's order: `dashboards, finance, budgets, payables, purchases, sales, receivables, treasury, inventory, pricing, assets, payroll, integrations, reports, audit, settings`.
  - The only new id is `budgets`; the `payroll` group's label becomes "Nóminas". Other tracks put these ids in `MenuEntry.group`: **`budgets`** (T-BUD), **`payroll`** (T-PRL), **`receivables`** (T-AR), **`treasury`** (T-PRL's batches).
  - An id `rail.ts` lists ignores `MenuEntry.group`, so the soon ids below are the real cross-track contract.
- **Headings.** In `rail.ts`, `RailGroupDefinition.entries` becomes `readonly (string | { readonly heading: string })[]` (the heading is a translation key). `core` gains `RailHeading { kind: 'heading'; id; label }`, and `RailGroup.entries` becomes `RailLink | RailSoon | RailHeading`.
  - `buildRail` appends the unlisted extras first, then drops a heading with no visible entry before the next one.
  - An unlisted `group: 'budgets'` entry goes last, under "Después de la aprobación".
  - `links()`, `activeEntry` and the search skip headings.
- **V270's new slots.** Each soon id is the id its screen must declare. The codes are all-of (`web/projects/web/src/app/shell/rail.ts:265`).

| Group · heading | V270 entry (place) | Our id | State | Codes |
|---|---|---|---|---|
| budgets · Preparación | Plan operativo · creación mensual y anual (1) | `budgets` | built (UC-REP-010..015) | area's entry |
| | Simulación (2) / Aprobación (3) | `budget-simulation` / `budget-approvals` | soon, T-BUD B4 / B2 | `budget.prepare` / `budget.approve` |
| budgets · Después de la aprobación | Mantenimiento (4) / Ampliaciones o disminuciones (5) | `budget-maintenance` / `budget-revisions` | soon, T-BUD | `budget.prepare` |
| | Control presupuestario (6) / Reservas y compromisos (7) | `budget-control` / `budget-reservations` | soon, T-BUD / T-BUD B3 | `budget.read` (floor; exact code unknown) |
| | Ejecución y alertas (8) | `budget-execution` | built (UC-REP-016) | area's entry |
| receivables | Descuentos por planilla (3rd, after `receivables`) | `payroll-deductions` | soon, T-AR A2 | `customer.read` (floor; T-AR sets it) |
| treasury | Lotes de nómina (2nd, after `bank-accounts`) | `payroll-batches` | soon, T-PRL P1 | `payroll.pay` (pays a run, UC-PRL-026) |
| payroll | Expedientes y sueldos (1) / Elaboración de nómina (2) | `labour-files` / `payroll` | built | area's entries |
| | Autorizaciones (3) | `payroll-approvals` | soon, T-PRL P3 | `payroll.read` (floor; N-37's code unknown) |
| | Reportes e impresión (4) | `payroll-reports` | built | area's entry |
| | Partidas contables (5) / Libro de salarios (6) | `payroll-entries` / `salary-book` | soon, no slice yet / T-PRL P4 | `payroll.read` (floor) |

- **Around the slots:**
  - Our payroll entries with no V270 slot follow it: `employees`, `legal-rules`, `attendance`, `payroll-contributions` (ADR-0024 1g c).
  - Every soon entry names a code. One with none would show its group to every user who holds any permission (`showSoon`): "Presupuestos" would reach a warehouse clerk. Where the screen's code is unknown, the entry names its module's read code, the least it will need.
  - The other groups keep today's `rail.ts`. MENU22 (L14405) is the base menu before the later patches, so it was used only for the new slots.
  - `payroll-instalments` (20f, `rail.ts:143`) is taken off the list. It already declares `group: 'sales'` (`web/projects/areas/sales/src/sales.menu.ts:94`), so it stays last in Ventas, and T-AR's A3 removes it without a `rail.ts` edit.
  - In `web/projects/areas/reporting/src/reporting.menu.ts:124` and `:134`, `group: 'reports'` becomes `'budgets'`: ignored once listed, but honest. The labels stay the area's until T-BUD takes V270's.
- **The panel (md up).**
  - `bba-sidenav` keeps the brand card, the search, the group list (`[data-group]` with `[data-group-head]`) and the footer. It adds a `nav` labelled by its title, `[data-panel="<groupId>"]`, holding `[data-menu]`, `[data-soon]` and `[data-heading]`. Behaviour, keys and focus are as ADR-0028 sets them.
  - `position: fixed` at `left: var(--sidenav-width)`, full height, `min(var(--nav-panel-width), 100vw - var(--sidenav-width))` wide, shadow `lg`. Print hides it with `mat-sidenav` (`web/projects/ui/src/styles/_print.scss:45`; the fallback below adds it there).
  - It sits inside `mat-sidenav` (z 2 within the container), so the CDK overlay (dialogs, toasts; z 1000) is above it. `z-index.nav-panel` 300 sits above `header`, below `drawer`.
  - Stage 1 proves, by e2e, that the drawer does not clip it and that a dialog sits above it. Otherwise the shell renders it as a sibling of `mat-sidenav`, and `bba-sidenav` emits the open group.
  - The effect that opens the active group on each navigation (`web/projects/ui/src/lib/sidenav.ts:377-380`) goes. A `from` signal records the group an entry was chosen from, for `activeEntry`'s `prefer` (the books in Finanzas and Reportería).
- **The current-group mark** (ours): `data-current` on the active entry's group header, a dot in `accent-light`, and hidden text (`ui.sidenav.currentGroup`). It stays distinct from the open state (`aria-expanded`, `nav-head-open-bg`, the edge). ADR-0028's "text weight" is not usable: the titles are already Arial 700, the only bold.
- **Search.** The field stays at the rail's top and still ignores accents. While it has text, `[data-panel="search"]` ("Resultados de búsqueda") lists the matches under one `[data-results-group]` per group, with no header open; "Ningún módulo o reporte coincide…" moves into it. Escape clears it.
- **Below md (drill-in).** Inside the `MatSidenav` overlay, a header replaces the group list with the same `[data-panel]`. Escape or "‹ Menú principal" goes back to the list, with focus on the header; a second Escape closes the overlay (`shell-layout.html:2`). Choosing an entry closes the overlay (`shell-layout.ts:63`).
- **Rail restyle** (review §2.6):
  - Headers: `control-height` (40 px), `radius.md` (4 px), hover `nav-hover-bg`. Open: `nav-head-open-bg` with a 3 px inset left edge in `splash-accent`.
  - Icon `icon-size.lg` (24 px) in `accent-light`.
  - Titles: Arial `bold`, `font-size.rail-title` 13 px, `nav-active-text`; no `--font-display`.
  - Brand card: `layout.rail-brand-height` 83 px, `radius.rail-brand` 9 px (CSS `--rail-brand-height`, `--radius-rail-brand`), no shadow, at the rail's inner width. The rail stays 276 px: V270's 288 px card sat in a 317 px rail, as V231's did under ADR-0024.
  - The focus ring stays `focus-ring-on-dark`.
- **Tokens** (`.claude/skills/design-system/references/tokens.json`). Light values are V270's. Dark values are ours, darker than the rail so the panel reads as a layer, and final once `contrast-check.py` passes.

| Token | Light | Dark (starting) |
|---|---|---|
| `nav-hover-bg` (revised from `#0C3157`) | `#153C59` | `#0C3157` |
| `nav-head-open-bg` | `#165476` | `#123E68` |
| `nav-panel-bg` / `nav-panel-head-bg` | `#123C57` / `#10354F` | `#050B16` / `#03070F` |
| `nav-panel-border` / `nav-panel-divider` | `#42627A` / `#33566D` | `#22354A` / `#1A2A3C` |
| `nav-panel-hover-bg` (hover and current) | `#215776` | `#0C3157` |
| `nav-panel-heading` (search and budget headings) | `#BEE0EF` | `#BEE0EF` |

- **Around the tokens:**
  - Reused, one value per role (ADR-0024 dev. 2): `nav-active-text` for the titles and entries (V270 `#F7FBFF`, `#F3F8FC`); `nav-text` for "‹ Menú principal" (`#D1E2EC`); `nav-text-muted` for "›"; `splash-accent` for the edge; `accent-light` for the icon (`#A4D2EF`). The hairline is a decorative `color-mix` of `nav-active-text`.
  - Scale: `font-size.rail-title` goes from 15 to 13 px. New: `font-size.nav-panel-title` 21, `.nav-panel-entry` 14 and `.nav-heading` 11 px; `letter-spacing.nav-heading` 0.05em; `layout.nav-panel-width` 324, `.nav-panel-entry-height` 45, `.nav-panel-head-height` 95 and `.rail-brand-height` 83 px; `radius.rail-brand` 9 px; `z-index.nav-panel` 300. "‹ Menú principal" uses `caption`.
  - Pairs at 4.5: `nav-active-text` on the four new backgrounds; `nav-text` on `nav-panel-head-bg`; `nav-text-muted` and `nav-panel-heading` on `nav-panel-bg`.
  - Pairs at 3: `focus-ring-on-dark` on the four new backgrounds; `accent-light` on `nav-head-open-bg`. The edge and the borders are decorative.
- **Files that change:**
  - Design system: `tokens.json` and `web/projects/ui/src/styles/_tokens.scss` (via `export-css.py`); `foundations.md:32` and `:89` (Open Sans for the splash's signature only); `components.md:30`, `:54` and `:378` (the panel, disclosure, drill-in, mark); `patterns.md` (navigation); `responsive.md:12`; `accessibility.md` (a non-modal disclosure, no trap); `prototype-audit.md` (`#bbaSubmenu`). The artifact is republished at merge.
  - Other docs: `web/CLAUDE.md` "Decided"; `docs/architecture/arquitectura-tecnica.md` L33, with its version line in `docs/status.md`; UC-AUTH-004's Implementation Status; `docs/demo/manual-demo.es.md` (L174 "quince grupos"; L861, L876, L1011, L1013: Presupuestos moves from Reportería to its own group).

### 5. Stages (each green on `scripts/verify.sh --e2e`; no seed changes, so no counts move)
1. **Panel and shell.** `bba-sidenav` is rebuilt on today's tokens (panel, keys, outside click, search results, `data-current`, drill-in), with the `shell-layout.*` changes.
   - Unit: `sidenav.spec.ts` (`activeEntry` with `prefer` from the chosen group).
   - `web/e2e/support/menu.ts`: `openMenuEntry` keeps its body, since the header still carries `aria-expanded`; only its comment changes. A new `expectCurrentEntry(page, id)` checks the header's `data-current`, opens the panel, checks `aria-current` and presses Escape. It replaces the direct `[data-menu]` `aria-current` checks, which fail once the panel closes on navigation, at `reporting.results-by-dimension.spec.ts:119`, `reporting.controls.spec.ts:44` and `reporting.cash-flow.spec.ts:36`.
   - `menu.rail.spec.ts`: the accordion tests are rewritten for the panel (open and close by click, Escape, ArrowLeft and outside; focus return; ArrowUp/Down wrap; the book active where opened; search by group; a narrow viewport, which no spec sets today; a dialog above the panel). Scopes go from `[data-group=x] [data-menu]` to `[data-panel=x] [data-menu]`.
   - Checked, unchanged: `reporting.home.spec.ts:218`; `coa.chart.spec.ts:182` (the tree's own `aria-expanded`); `sales.quotes.spec.ts:92` (the first `navigation` is still the rail); `reporting.board.spec.ts:212`; `auth.sign-in.spec.ts` `built` (no built id changes).
2. **Tokens and restyle.** The tokens, their pairs and inventory, `_tokens.scss` and the sidenav styles. `design-audit.sh -v` adds no hits. The design-system files change. e2e: a dark case in `menu.rail.spec.ts`.
3. **Groups and specs.**
   - Code: `RAIL_GROUP_IDS` (+`budgets`), `RailHeading`, `buildRail`; `rail.ts` (16 groups, the slots, `COMING_SOON` with codes); the two lines of `reporting.menu.ts`.
   - i18n: the `web` labels and headings; the `ui` panel texts.
   - `rail.spec.ts`: `:107` becomes the 16 groups in V270's order; `:113` adds `payroll-deductions` 3rd. New cases: the headings and the empty-heading drop, each soon entry by its codes, the payroll order.
   - `menu.rail.spec.ts`: `:83` becomes 16 groups and "Nóminas". New: an ADMIN case for Presupuestos' headings and soon entries. `:61` and `:72` still expect no `[data-soon]` (one panel in the DOM), but `:54`'s title ("nothing is greyed out… for ADMIN") is retitled.
   - The UC-AUTH-004 text and the docs.

### 6. Touches the serial core and other tracks
- **Serial core:** none (no posting, void, close, sign-in, approval engine or shared constraint).
- **Other tracks:** `group: 'budgets'` compiles only after U1 merges; U1 merges first (review §5), then T-BUD, T-PRL and T-AR rebase. They declare their screens with the soon ids above and never edit `rail.ts`; renaming an id changes this list. T-AR's A3 relies on `payroll-instalments` coming off the list. U1 edits two lines of `reporting.menu.ts` ahead of T-BUD.

### 7. Conflicts
None. `backend/rules/` searched for menu, rail and Próximamente: no rule governs the menu's form; BR-APR-005 (Confirmed) is the gate and holds. V270's gating by profile name stays a recorded difference (ADR-0024 1h b).

### 8. Taken provisionally (Claude's, provisional, V270 build plan)
- The soon ids, places and codes in the slot table. **A departure from the brief's "else none":** an unknown code falls back to the module's read code, since an entry with none would show its group to every user with any permission.
- `budgets` takes slot 1 and `budget-execution` slot 8.
- Built entries keep their areas' labels; the payroll entries are reordered to V270's slots.
- The group mark: `data-current`, a dot and hidden text, no change of weight.
- Below md: the first Escape goes back to the list, the second closes the overlay.
- Reused tokens one step from V270's: white text, a `#A9D3FF` icon at 24 px, "‹ Menú principal" in `#BFD0E0`.
- The dark starting values, `z-index.nav-panel` 300, and the brand card at the rail's inner width (276 px rail kept).

### 9. What the user decides
Nothing new. ADR-0028 settled the scope; the provisional points go to the user at the wave's end.

### 10. V270 parity notes
- Left out by decision: the work mode and full screen (R-49); the start page shifting under the panel (ADR-0028); system-ui 650 (op. 6); the orange focus outline; gating by profile name.
- Left to other tracks: every "Próximamente" screen (T-BUD, T-PRL, T-AR). One no slice of the build plan names (`payroll-entries`, and `budget-maintenance`, `budget-revisions`, `budget-control` unless T-BUD's list takes them) stays "Próximamente". Not ported, as today: "Centro de Reportería" and "Organización y Centros" (`rail.ts:13`). The group subtitles (`desc`) are not shown, as in V270 (`display:none`, V270 L21675).
