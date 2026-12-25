# Patterns

How components combine into screens. Components: `components.md`; values: `tokens.json`; rules: `foundations.md`. States: `states.md`. Dialogs: `dialogs.md`. Destructive actions: `destructive-actions.md`. Phones and tablets: `responsive.md`.

## Page anatomy

```html
<bba-page-header title="…" subtitle="…" [back]="back">   <!-- [back] only on a record or sub-page: OriginNav.back(...) -->
  <bba-status-tag meta … />          <!-- key facts under the title -->
  <bba-button actions variant="filled" … />   <!-- the one primary action -->
</bba-page-header>
…filters / content…
```

- The shell's `<main>` carries the content padding (`layout.content-padding`, `space.4` at xs); a page adds no second gutter.
- One `title` per page (the `h1`), in the white card `bba-page-header` draws (V136's `.cabecera`, ADR-0020; a flat navy band in the navy workspace, ADR-0024); the splash, the landing, has its own ("BBA CORE"), and no page uses the blue hero since ADR-0024. Sections inside the page use `bba-text variant="section"`.
- Header actions: at most one `filled`, plus `outlined` secondaries; three or more go into a `more_vert` menu. 8 px (`space-2`) between them, whether they are direct children of `[actions]` or inside one `<div actions>` wrapper (UX-7; `_base.scss` sets the gap on both, so a page adds none). On phones they stack full width. An action the page already knows will be refused is disabled with a `bba-reason` line (`states.md`).

## Navigation

The side menu (ADR-0028) is the rail's group headers plus one panel beside the rail: pick a group, then an entry; the panel closes on the choice and the page shows its group marked. It sits over the page and never pushes it; a dialog and a toast are above it. No screen asks for it to stay open, and none depends on its width. One entry of a group may open a second panel beside the first (a submenu, Nóminas' "Proceso de grabación de nóminas", ADR-0028 amendment 1); it follows the same rules, and below md it is a third level of the drill-in. Below md it takes the rail's place inside the overlay. A group may hold headings (Presupuestos has "Preparación" and "Después de la aprobación"); they are text, never a link or a stop for the keyboard. An entry whose screen is not built shows as "Próximamente" with the codes its screen will need, so it appears only to who may one day open it.

## Breadcrumbs and back navigation

Back is origin-aware (UX-2, 2026-12-21; replaces the hierarchy-only rule; a top-level list or report that others link into, such as Pagos, Pagos SAT, Comprobantes de caja chica and Libro mayor, passes `OriginNav.arrived()`: the origin when a page sent the person there, null from the menu): a record or sub-page offers **"Volver a <the page the user came from>"** (its title, with its filters), and the record's parent list on a direct link, a bookmark or an emailed link; top-level pages (a sidenav entry) have no back. The page that opens a record puts `OriginNav.from()` in the router's navigation state (`[state]="origin.from()"` on a link, or `origin.open(url)`), the record page reads `OriginNav.back({ url, label })` once when it is built and hands it to `<bba-page-header [back]="back">`, which draws the link; the origin travels in the history state, never in the address, and the router goes there with `navigateByUrl`, never `history.back()` (`projects/core/src/lib/navigation/origin-nav.ts`). The old trail of crumbs from the nav root (and the `showBack` input) are not built and not required: where a page wants to say where it sits, its lead says it.

## Leaving with unsaved work

For a page whose work is lost by leaving it and costs real effort to type again. Built on the counter's ticket (UC-SAL-003 A11, 2026-12-24); no other form uses it yet.

- **The page** holds a computed state in `PageLeave` (`@bba/core`) while it exists: `this.destroy.onDestroy(this.pageLeave.hold(this.leaveState))`. `free` with nothing to lose; `open` with the question ("¿Descartar el ticket y salir?"), what is lost, and the two verbs; `busy` while the work is being sent. Its route adds `canDeactivate: [leaveGuard]` (`@bba/ui/leave-guard`).
- **The order:** an ended session passes without a question; then busy refuses with a toast; then open asks (`warn`, "Seguir con…" focused, "Descartar y salir"). A change of the query string alone does not ask.
- **The other ways out** read the same state: closing or reloading the tab shows the browser's own prompt (its text is not ours, and while sending it only warns); "Cerrar sesión" and "Cambiar empresa" add what is lost as a warning line of their own question, never a second dialog, and are refused while busy. A reload the app orders calls `PageLeave.release()` first, so the browser never asks about it.
- The router runs with `canceledNavigationResolution: 'computed'`, so a refused Back keeps the history and the next Back goes one page back.
- Nothing is saved in the browser: an ended session or a switch made in another tab loses the work.

## Forms and validation

- Fields use `bba-field` with a label, never a placeholder as label. Required is the `required` validator, shown by the field as an asterisk after the label; `bba-field`, `bba-money-input`, `bba-date-input`, `bba-select` and `bba-combobox` all show it, and take `[required]="true"` when the rule is not a validator on the control (a date range, a field required only in one mode). A form marks the required fields, not the optional ones.
- Help for one field is its `hint` (always visible, one short line) or, for more than a line or a term of art, `[infoTip]` (a `bba-info-tip` after the control, `components.md`, "Help"). Never a placeholder, never a tooltip.
- Client validation shows a translated message by validator key. A request failure shows the API error `code` (and `fieldErrors[]` per field, each with its own code and `params`), translated from the catalogue. Unknown code: generic message plus the `traceId`, treated as a bug (`web/CLAUDE.md`).
- Money and quantity fields hold integers (cents, thousandths) in the model; the user sees formatted es-GT text. Dates are ISO in the model, `DD/MM/YYYY` on screen.
- `.form-stack` for a vertical form (gap `space.3`), `.form-row` for related short fields side by side (it **wraps**: every field (`bba-field`, the money, date, select, combobox and search controls) has a minimum width of 11 rem, so a row of four fields drops its last ones to a second line instead of overflowing a narrow card or an `md` dialog; at xs it is a column, so a page that sizes its fields with a `flex` basis resets it there, `.form-row > * { @include bp.down(xs) { flex: 0 0 auto; } }`, or the basis becomes a height). Group long forms under `bba-text variant="section"`.
- **A grid of fields** (the same columns on every row, a table of selects or comboboxes) is `.form-grid`: columns `repeat(var(--form-grid-columns), minmax(0, 1fr))` (`--form-grid-columns` is 2; a page sets another number on the element), one column at xs. The rule behind it: a grid track written `1fr` has a minimum of its content's width (a combobox's, a long option's), so the grid overflows its dialog; **a track that holds a control is always `minmax(0, 1fr)`**, in `.form-grid` and in any grid a page writes.
- Save buttons show `[loading]` and disable while the request runs; the form is not cleared on error. Every submit handler starts with the in-flight guard (`dialogs.md`).
- A value the user can never edit in this context is shown as text in a `bba-key-value`, not as a disabled input.

### Capture layout (routed document pages)

V136's capture screens (ADR-0020): on a routed page (`<main>`), every `.form-row` of a `.form-stack` is a white card (hairline, radius `card`, `shadow.card`) and the lines table is another (`.table-wrap`, radius `card`, navy header). It is CSS only (`_base.scss`): a new document page that uses `.form-stack` and `.form-row` gets it, and a dialog (outside `<main>`) keeps flat rows. A row inside a `bba-card` is not a card of its own. Headings per section (V136's "Encabezado de la partida") are not drawn yet: a section heading is `bba-card [heading]`.

### Dialog skin

A header band and a footer band on `bg-page`, hairlines between the parts, radius `dialog`, `shadow.dialog`; the confirm button is last (`_base.scss`, `.mat-mdc-dialog-container`).

## Links

One global style, `a.link` (`_base.scss`): `accent-text`, underlined (the underline is the cue that is not colour, WCAG 1.4.1), the same colour visited, the focus ring of every element, and a heavier underline on hover. Internal and external links use the same class; an external one (`target="_blank"`, always with `rel="noopener"`) shows the open-in-new mark after its text by itself. A page never defines its own link colour, underline or visited state; the ~98 page-local copies that exist are replaced by `.link` as their areas are touched (UX audit, theme 12). A link inside a navy header or a coloured card keeps `.link` and inherits that surface's `accent-text`. A link that looks like a button is a `bba-button` with a `routerLink`, not a link.

## One look per module (UX-5)

ADR-0024's navy workspace is a look of a **module**, not of a screen: every page and every dialog of a module (the module's menu group and the screens it opens) is navy or light, so the person never changes look or primary colour while moving inside it. The page's root takes `.navy-workspace`, its dialogs `dialogSize(size, { look: 'navy' })`, its confirmations take the look by themselves. The unit is the rail group. **Provisional list (to be confirmed by the user, register UX-5; ADR-0024 amendment 2026-12-21):** navy for the boards and Cuentas por cobrar, light for every other group (suppliers, stock adjustments, Cajas and the other V231-restyled screens go light); the orange main action follows the look. A new screen takes its module's look, never a third.

## Landing (UX-4)

After sign-in the person lands on "Por atender" when something waits for them, on the splash otherwise; the rail's "Por atender" entry carries a count badge with the total (ADR-0024 amendment 2026-12-21). The shell builds it (`web/projects/web/`); the design rule is that a count shown in a badge is a number in a `bba-status-tag`-sized pill with an accessible name ("12 pendientes"), never colour alone.

## List screens

- Layout: `bba-page-header`, then `bba-filters-bar` (`bba-search` first, then `bba-select` filters, then Clear filters when any is active, then Export/Refresh on the right), then `bba-table` with its paginator inside the surface.
- Sorting is server-side on the endpoint's whitelisted columns; the default order comes from the API and the UI shows it (`backend/CLAUDE.md`, "Lists always have a sort"). Sort and filters live in the URL so a view can be shared and reloaded.
- Counts come from the stored counter or `hasNext` per the use case's `**Counts:**` line (`backend/CLAUDE.md`, "Counts"); never show a total the API does not return.
- Any filter change resets the page; after a reload that lands past the end, step back to the last real page.
- Row actions in a `bba-menu` (destructive last, after a divider); bulk actions appear when rows are selected and state the count.
- A table wider than its card scrolls inside its wrapper and says so: `bba-table` draws a soft edge on the side that has more (UX audit, theme 8), and a table whose first column identifies the row (a document number, a name) sets `[stickyFirstColumn]` so the identity stays in view while the figures scroll. Columns that carry the row's actions or key money stay in the first screen of width: put them before the optional columns, or hide the optional ones with `.hide-xs`.
- Amount columns right-aligned and tabular with `bba-amount`; totals in the `tfoot`; identifiers (account code, NIT, document number) in mono and `.cell-nowrap`; the first column is the primary cell that becomes the card title on phones.
- Tabs (`bba-tabs`) instead of a select for two to four segments users switch between constantly (Pendientes / Mías / Todas).

## Record pages

- `bba-page-header` with `[back]` (origin-aware, "Volver a …"), the status tag as `meta`, Edit as `outlined` in the actions. A page that prints passes `[back]` and `[meta]` to `bba-print-header`, which hands them to the same header.
- Facts in `bba-card variant="record"` with a `bba-key-value` grid; an empty value reads "—".
- Related collections in further cards, or in `bba-tabs` when there are more than three; each tab owns its loading, empty and error state.
- Destructive actions last in the header (`outlined warn`) or in a "Zona de riesgo" card (`destructive-actions.md`).
- Audit trail (who created, validated, approved, posted, voided; `docs/adr/0010-audit-log.md`) in its own card or tab, read-only.

## Approvals

`bba-stepper` shows the plan's steps (capture → review → approval, `backend/rules/BR-APR.md`) with the actor and time of each step. The current user's available action is one filled button ("Aprobar") with "Rechazar" as `outlined warn`; a rejection asks for a reason in an `sm` dialog. Segregation of duties (BR-APR-002) is enforced by the API; the UI explains a refusal from the error code and never hides the reason. The record stays read-only while it is in a pending state.

## Workspace (chart of accounts, dimensions)

Three zones in `bba-workspace`: record card (selected node), main `bba-tree-table`, `bba-filter-rail` with counts per family (what the prototype calls "cajones laterales"). Selecting a family filters the tree and keeps the selection in the URL. From xl (1600 px) the three zones are columns; below xl the rail is a row of toggle buttons above the tree and the card, because three columns beside the side navigation leave the tree too narrow for account names (seen on the chart of accounts at 1280 px, 2026-11-14). Below md everything is one column: the rail scrolls sideways, then the tree, then the card; the card is meant to become a `bba-drawer` there, which is not built yet. An optional focus mode hides the side navigation; there is no fullscreen takeover (`prototype-audit.md`).

## Dashboards

A grid of `bba-kpi-tile`s (value through `bba-amount` when monetary, label, optional delta with an icon and a status colour, click-through to the list that explains the number), then cards. Each tile owns its loading skeleton and error state. Charts follow the `dataviz` skill's method (form first, one axis, a legend for two series or more, no number on every mark, the table view as the accessible twin) with the chart tokens (`foundations.md`, "Chart colours"), through our own SVG components `bba-column-chart` and `bba-bar-chart` (`components.md`, "Charts"; decided 2026-12-01, ADR-0008's amendment): no chart library. A chart sits in its own `bba-card` with a heading that names what it plots, "Ver tabla" in the chart's own top row beside the caption (the cut), not in the card's header, and owns its loading, error and empty states, so it never holds up the tiles; it prints with its page where the page prints, redrawn at the paper's width and kept whole on one sheet. As built in slice 11b (2026-12-01): "Ventas y resultado por mes" on "Inicio" (after "Resultado del año") and on "Junta directiva" is one component of the reporting area (`dashboards/monthly-card.ts`) with its own request, spinner, `bba-error-state` with retry and empty text; a refetch keeps the previous drawing until the answer comes (not dimmed: no opacity token exists), as the agings' pages keep theirs. A chart drawn from a report's own answer (the board's, the result by dimension's) shares its page's state: the page's spinner on a refetch, since `bba-progress`, which would show over the kept drawing (`states.md`, "Reloading"), is not built. A month cut before its end is "dic*" under its column, the caption saying where it stops ("*dic: hasta el 1"). The board's "Comparación de años" sits beside the year cards from lg (1280 px), below them under it and on paper. The agings' "Antigüedad" sits under the tiles, outside their `.no-print` row, so it prints with the report. Stage 3: the board's "Ingresos por región" (`bba-bar-chart` `ranked`) sits beside the regions table from lg (the table the wider, 3 : 2), below it under lg and on paper; "Resultado por {tipo}" (`diverging`) is a card above the result by dimension's table, inside the page's loaded state, so it follows the kind and the range and prints with the report. Sparklines on tiles are not used (deferred by the user, 2026-12-01).

As built for the home page "Inicio" (since ADR-0024, 2026-12-08, "Inicio ejecutivo", and its card "Por atender" a page of its own) and the board (slice 11a-2, 2026-11-30): each region that has its own request (the tiles of UC-REP-003, the card "Por atender" of UC-REP-004) owns its spinner and its `bba-error-state` with retry, so a slow or failing one never holds up the other; within one answer the tiles share their region's state (there is no per-tile skeleton yet). Tiles sit in sections under a `bba-text`-sized `h2` with the section's "Preliminar" tag and its links to the reports; the grid is `repeat(auto-fill, minmax(min(15rem, 100%), 1fr))` (one column on a phone). A tile the API did not send (BR-REP-008) is left out, never shown as zero; a margin or a ratio with no value reads "—" with no tag; a level is a status tag in words (Sano, Atención, Riesgo), never colour alone. Money is a formatted string "Q 1,234.56" in the tile's value (`bba-kpi-tile` takes text; `bba-amount` in a tile is not built yet, `components.md`). A board or control centre that prints uses the reports' print layout (`Print`, below); the home page did not print ("Inicio ejecutivo" prints since 2026-12-08, the user's decision, through the boards' frame). Links from one dashboard to the others sit in a "Ver también" row: a `nav` with a caption-sized heading in `text-secondary` and the links inline, wrapping on a phone, shown only to who may open them (the home page, for `report.read`; fix round of slice 11a-2).

**The boards' frame** (ADR-0024, 1d, since 2026-12-08). The boards ("Inicio ejecutivo", "Junta directiva"; V231's other three with round 7) open full screen under `/tableros`, a parent route beside the shell's with no rail and no menu button: the frame (`web/projects/web/src/app/boards/board-layout.ts`, `.navy-workspace`) is V231's navy header (`ws-header-bg`, a 3 px `ws-action` rule at its foot) with the eyebrow "BBA CORE · {empresa}", the board's title (the page's only `h1`), "Imprimir / PDF" (outlined, `ws-header-control`) and "Menú principal" (the orange `ws-action` with `on-ws-action` text, a link back to the splash), then a white tab bar (`bg-surface`, `ws-border` under it) with one outlined tab per board the user may open, the chosen one filled `ws-accent`. The board's page header and report header hand the frame their title and their print through `PageFrame` (`core`; the frame provides it, a header outside a frame draws itself): the page header then draws no band and no `h1`, only its meta (the "Preliminar" tag) and actions; the report header draws no "Imprimir". One print path: "Imprimir / PDF" runs the board's own print, which reads the legal name and NIT for the paper's heading (both boards print, "Inicio ejecutivo" since stage 5c, the user's decision of 2026-12-08). The header and the tabs are `.no-print`; the navy bands of cards and the page header are on screen only (`@media screen`), so paper gets ink on white. Since stage 3 "Por atender" is a page of its own, not a card of a board.

## Settings pages

A single column of at most 720 px, one `bba-card` per group with a heading and description, the form in `.form-stack`, each card with its own Save enabled when that group is dirty and valid, a toast on success. Display preferences (theme) apply immediately without Save. A "Zona de riesgo" card closes the page.

## Sign-in

V338's entry (ADR-0020 amendment 2026-12-19): a card centred on the pale page (`layout.auth-card-width` 1020 px, `radius-card`, a hairline), two columns, the splash's brand panel on the left (52 %: its gradient, dotted grid and 3 px `splash-accent` edge, the "Blue Business" wordmark in the display face, the client's image, "BBA CORE", "Plataforma de gestión empresarial" and the release line) and the white form panel on the right (48 %): "Acceso seguro", the one `h1`, its subtitle and the form with the two fields stacked; the form panel's top-right corner holds `bba-theme-toggle`, so the person can choose the theme before signing in (the same `ThemeService` choice carries into the app). Below `sm` one column, the brand a compact band above the form. The frame is `bba-auth-card` (`ui`), shared by sign-in, "Elija la empresa", recovery and the two emailed links. Tenant-neutral: the band says nothing of a company, because none is chosen yet. The form is `bba-field`s, the error code translated, lockout and MFA states from ADR-0006. An entry field shows its error only once the form was submitted or once the person typed in it and left it (`ShowOnSubmitOrEditErrorStateMatcher`, provided by `bba-auth-card`), so the autofocused email never flashes "required" when the person leaves for the other entry page. No demo user buttons and no demo credentials (the prototype's are dropped). Fields and the button are `--control-height`; the submit is `fullWidth`. The card's foot shows the release number ("Versión 0.200.0", caption size, `--text-secondary`); once signed in the same line is on "Mi cuenta" (ADR-0024; it closed the side menu's footer before V231's navy footer).

## Mi cuenta

ADR-0024 (1c): a page of the shell (`/mi-cuenta`), the last entry of Configuración for every signed-in user, no permission, cashiers included. `bba-page-header`, then cards at a line's width: "Su sesión" (company, user, email, profile; it was the last card of "Inicio"), "Contraseña" with the outlined "Cambiar contraseña" that opens the password dialog (UC-AUTH-013; only the person, BR-AUTH-006), "Apariencia" with the `bba-switch` "Tema oscuro" (remembered in this browser; it follows the rail footer's `bba-theme-toggle`, ADR-0024 amendment 2026-12-21), and the release number in caption size. Nothing on it needs a permission.

## Print

Books, statements and invoices use the print layout: light theme, `@page` size per document, folio and "Página x / y", repeating table header, no UI chrome. Letter portrait by default; a book too wide for it (the purchases and sales books) puts the global class `.print-landscape` on its page's host and prints on letter landscape (`_print.scss`, since 2026-11-30). Print is generated from the same data as the screen, not a separate formatting path and never a pop-up window.
