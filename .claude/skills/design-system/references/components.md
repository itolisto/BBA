# Component catalogue

Every reusable piece the app uses, with its variants, states, the Material/CDK building block it wraps, and the prototype families it replaces (traceability: `prototype-audit.md`). Angular components are prefixed `bba-`. A new component is added here first; a pattern that appears in two features is promoted to a shared component. Never restyle Material locally for a one-off look.

Each entry is the contract its first implementation must meet. What exists is listed under "Built" below; everything else is not built yet.

## Built

Built on 2026-11-14 for the first slice (sign-in and the chart of accounts), in `web/projects/ui/src/lib/`:

| Component | Built as | Not built yet |
|---|---|---|
| `bba-button` | `filled`, `accent`, `outlined`, `text`, `icon`; `tone: warn`; sizes md and sm; `loading`, `fullWidth` | `routerLink` navigation, `[dialogClose]` |
| `bba-field` | `multiline` text areas with a limit; a text, email, password or search input with its label, required marker from the validator, hint, and error line (`ui.validation.<key>`, or `setErrors({ server: { key, params } })` for an API field error) | money, quantity, date, select and combobox variants |
| `bba-switch` | the switch with its state word ("Sí" / "No") and an optional hint | |
| `bba-theme-toggle` (2026-12-21, the user's request) | The light/dark toggle as one icon button over `bba-button` `icon` and `ThemeService`: `dark_mode` while the theme is light, `light_mode` while it is dark, its translated name saying where the click goes (`ui.themeToggle.*`), `data-testid="theme-toggle"`. `tone`: `default` (the panel's colours) or `navy` (compact, `nav-footer-text` glyph, `nav-footer-hover` ground, the footer's focus ring). On the rail's footer (the name's row, right) and in the corner of `bba-auth-card`'s form panel; "Mi cuenta"'s `bba-switch` follows the same signal | |
| `bba-search` | debounced 300 ms, clearable, compact height | |
| `bba-page-header` | title (the one `h1`, in a white card: V136's `.cabecera`), subtitle, `[meta]`, `[actions]`, `[back]` (origin-aware, below) | breadcrumbs and `showBack`, which were never built (UX-2) |
| `bba-auth-card` | `title`, `subtitle`, projected content | V338's entry frame (ADR-0020 amendment 2026-12-19): a two-column card (`auth-card-width`) with the splash's brand panel (wordmark, the client's image, "BBA CORE", the platform line and the app's release number, "Versión 0.200.0", `APP_VERSION` of `core`, written once in `web/package.json`) and the white form panel: "Acceso seguro", the page's one `h1`, then the page's form, and `bba-theme-toggle` in the panel's top-right corner (out of the h1 and the fields; last in the markup, so the focus order of the form is unchanged); one column below `sm`; it owns the `<main>`. Used by sign-in, "Elija la empresa", recovery and the two emailed links only; the brand panel names no company. It provides `ShowOnSubmitOrEditErrorStateMatcher` (`@bba/ui/entry-error-matcher`) to the fields inside it: an entry field shows its error only after the form was submitted or after the person typed in it and left it, never for an empty field they only passed through |
| `bba-hero` | title (the one `h1`), subtitle, `pills` (short facts: the company, today) | no user since ADR-0024 ("Inicio" became the splash and "Inicio ejecutivo", which uses `bba-page-header`); kept for round 7's boards. Was the blue gradient panel of "Inicio" only (V136's `.hero`, radius `hero`, `shadow.hero`, text `on-hero`, the same in both themes); every other page uses `bba-page-header` |
| `bba-card` | heading, `[meta]`, body, `[footer]` | `record` and `selectable` variants as named options |
| `bba-key-value` | label/value grid, "—" when empty, mono values, a status tag beside a value (slice 11a-1); an item may carry `link` (the value is a link to the record it names: `route`, `queryParams`, `state` from `OriginNav.from()`) and `infoTip` (an ⓘ after the label, a translation key) (2026-12-22) | |
| `bba-kpi-tile` (2026-11-21, the supplier list) | label, a formatted value, an optional caption; with `pressed` a toggle button (`aria-pressed`, the selection colour and an action-blue border when on) that filters what it counts. Since 2026-11-30 (slice 11a-2, the home page "Inicio" and the board) a plain tile (no `pressed`) takes projected content under its caption: the figure's level as a `bba-status-tag` (a row of the tone table: "Key figure") and the link to the list or report that explains the figure (the dashboards' click-through, `patterns.md` "Dashboards"); a toggle tile takes none, since a link cannot sit inside its button; `infoTip` (a translation key) puts an ⓘ on the tile's corner, a sibling of the tile and never inside a toggle's button (2026-12-22) | delta, tone on the tile itself, loading skeleton (the dashboard's region shows `bba-spinner` while it loads), `bba-amount` values; the dimensions overview still draws its own tiles and moves to it when next touched |
| `bba-status-tag` | the six tones | |
| Native disclosure `<details>` with a `<summary>` (2026-12-14, the income statement's "Ver cuentas de gastos de operación", UC-FIN-004; first used by the bank statement's reopenings, UC-TRE-019) | a closed-by-default extra the page does not need at first sight: the summary is a real, keyboard-operable control with the text of the action, the content is a `bba-table` or a list, spacing and colour from tokens, `no-print` is not set (a closed one prints closed) | |
| `bba-print-header` (2026-11-25, the receivables aging; promoted from the purchasing area's copy, which the payables aging now uses) | the page header of a screen that prints, with "Imprimir" after the screen's own `[actions]` (a CSV download), `prepare` to load every row before the print dialog, and the `.print-only` heading (company, document, cut); `label` renames the button ("Imprimir / PDF", the loan simulator, 2026-12-19) and `printTitle` the document's name on paper when it is not the screen's title; `[back]` (a `PageOrigin`, as `bba-page-header`) and a `[meta]` slot go to the page header, so a record that prints draws no link or tags of its own (2026-12-22: the customer statement, the quote and the reconciliation report) | the reports' `bba-report-header` (`reporting`) and the inventory's document header keep their own copies and move to it when next touched |
| `bba-banner` | four tones, `role` from the tone, `[action]` slot | |
| `bba-spinner`, `bba-error-state`, `bba-empty-state` | as in "Loading, empty, error"; the error state hides Retry for `AUTH_FORBIDDEN` and `RESOURCE_NOT_FOUND` | `bba-skeleton`, `bba-progress` |
| `bba-filter-rail` | toggle buttons with counts and a check mark when pressed; a column from xl, a row below | |
| `bba-tree-table` | flat ARIA tree: levels, expand and collapse, one tab stop, Up, Down, Left, Right, Home, End, Enter, Space; row content from a `bbaTreeCell` template | |
| `bba-workspace` | rail, main and record zones; three columns from xl, the rail above below xl, one column below md | the record card as a `bba-drawer` below md (it follows the tree), focus mode |
| `bba-sidenav` | The rail and its side panel (ADR-0020, ADR-0024, ADR-0028's V270 menu): a brand card (83 px, radius 9, no shadow; the product row a link to the landing, the splash) with the company name, a search ("Buscar módulo o reporte...", accent-insensitive; its matches show in the panel under one block per group, "Resultados de búsqueda"), the groups of `web/projects/web/src/app/shell/rail.ts` (V270's 16) as headers only (40 px, radius 4, a Material icon at 24 px in `accent-light`, the title in Arial 700 at `font-size-rail-title`, a chevron), `[company-switch]` between the brand card and the search ("Cambiar empresa", an outlined button on the footer's `nav-footer-*` tokens, projected by the shell only when the person has several companies: ADR-0028 amendment 1, item 7, UC-AUTH-020), and `[footer]` on V231's navy (`nav-footer-*`, ADR-0024: the name in capitals with the `bba-theme-toggle` (`tone="navy"`) at its right on the same row, the profile and an outlined "Cerrar sesión"). A click on a header opens that group's panel (`[data-panel]`, a `nav` labelled by its title): beside the rail, over the page (nothing shifts), full height, `min(nav-panel-width, 100vw - rail)` wide, shadow `lg`, z `nav-panel`; a header band with "‹ Menú principal" and the group's name, then the entries (45 px, a hairline between, an icon, the label), headings inside a group (`[data-heading]`, 11 px uppercase, `nav-panel-heading`; Presupuestos' "Preparación" and "Después de la aprobación"), and entries "Próximamente" (no link, greyed, `aria-disabled`, not focusable; shown only to a user who holds the codes the entry names, and giving way to a real entry with the same id). One panel at a time; it closes on a second click on its header, Escape, ArrowLeft, "‹ Menú principal", a pointer or focus outside, or choosing an entry; the first four return focus to the header; opening moves focus to the first entry; ArrowUp and ArrowDown walk the entries and wrap. The open header sits on `nav-head-open-bg` with a 3 px inset edge in `splash-accent`; the header of the group holding the active entry carries `data-current`, a dot in `accent-light` and the hidden text "(grupo de la página actual)", distinct from the open state; an entry listed in two groups (the books) is active in the group it was chosen from, else the first. The active entry: `nav-panel-hover-bg`, the dot, filled icon, `aria-current` (the entry with the longest route the path is under, and among entries of one route the one whose `query` the URL holds). Below md the panel replaces the group list inside the rail's overlay (a drill-in: Escape or the back button returns to the list, a second Escape closes the overlay; choosing an entry closes it). Print hides it with the rail. The focus ring is `focus-ring-on-dark`. A group's panel may hold one **submenu** (ADR-0028 amendment 1; `RailSubmenu`, Nóminas' "Proceso de grabación de nóminas"): a disclosure entry, `button[data-submenu]` with `aria-expanded`, `aria-controls`, `data-entries` (its entries' ids) and a trailing chevron, its open state `nav-panel-hover-bg` with the 3 px `splash-accent` edge. Its entries open in a second panel, `nav[data-subpanel]`, labelled by its title: beside the first, over the page (nothing shifts), the first panel's width, surface and entries, a left border `nav-panel-border`, z `nav-panel` and above the first by DOM order; a header band with `[data-subpanel-back]` ("‹ Menú de nóminas") and the title ("Procesos de nómina"). A click, Enter, Space or ArrowRight on the trigger opens it and focuses its first entry; ArrowUp and ArrowDown wrap; Escape, ArrowLeft inside it or the back control close only it and return focus to the trigger; a second Escape closes the first panel; a pointer or focus outside, or choosing an entry, closes both. The first panel stays operable and is never inert (from md the room is always there). Below md it is a third drill-in level (the list, the group, the submenu; Escape goes back one level at a time). The trigger shows only when one of its entries shows, each by its permission codes; a submenu holds no submenu; the search lists its entries flat under their group and never the trigger. The 17th group, "Atención al asociado" (`associates`), is empty in the catalogue and shows only when an area's entries name it | menu collapsing to icons |
| `bba-tabs` (2026-11-20, users and profiles) | navigation tabs, one route each (`TabLink`: id, label, route), so the chosen tab is in the URL; `wrap` lets the tabs flow onto a second line instead of scrolling behind arrows, for a screen whose last views would hide at 1280 px (the pricing page, INVENTORY-10); Material's tab nav bar with its indicator and `aria-current`; the content projected into the tab panel. Since 2026-11-27 (the bank statement's "Pendientes", "Conciliadas", "Descartadas", UC-TRE-019) a tab may carry `queryParams` (the views of one page in the query string, so the page is not rebuilt) and `active`, which the page computes from that query instead of the route match | tabs inside one page without the URL, counts on a tab |
| `bba-checkbox` (2026-11-27, the bank reconciliation's line and book item selection, UC-TRE-011, and the lines to discard, UC-TRE-025; `indeterminate` 2026-11-28, the received DTEs' rows for "Registrar listas", UC-INT-005) | one checkbox with its label (visible, or read only by screen readers with `labelHidden` when a table row names it), `checked`, `indeterminate` (some of what a header box picks is picked: drawn as a dash, `aria-checked="mixed"`; a click then picks all), `disabled`, `checkedChange`; the hit area is `--control-height`; wraps `MatCheckbox`. A select-all header is the screen's own box in the column's `th` (its label says what it picks, e.g. the page's ready rows) | — |
| `bba-file-upload` (2026-11-27, "Importar estado de cuenta", UC-TRE-009) | a drop zone with "Elegir archivo" (the native input hidden, opened by the button), the chosen file's name, `accept`, `extensions` and `maxBytes` refused in words (`ui.fileUpload.*`); emits the `File`, which the screen reads: nothing is uploaded; since slice 17-rest (2026-12-10, SAT's XML files, UC-INT-002) `multiple` takes several files at once, by the picker or a drop, each checked against `extensions` and `maxBytes` (one refused refuses the pick), shown as "N archivos" and emitted together as `filesChange` (with `fileChange` the first); `disabled` (GEN-10) locks the button and the input and ignores picks and drops | progress, an upload to the API |
| `bba-filters-bar` (2026-11-20, the audit log and the users list) | `role="search"` row of the screen's own filters, wrapping at narrow widths; "Limpiar filtros" while `[active]`, emitting `clear`; `[actions]` at the end | applied filters as removable tags |
| `ConfirmDialogService`, `dialogSize()` (also `reason`: a required written reason, a void or a reopen) | the contract of `destructive-actions.md`: title, message, optional warning, `tone`, confirm label, icon, optional `action` and `refresh` (`destructive-actions.md`) (progress, blocked Escape, inline error code translated with the API's `params`, or with what `errorParams` makes of them when the text shows money or dates (2026-11-23, the supplier invoice's void); `errorKey` names another text when the code's `params` narrow its meaning (a collected sale's void, UC-SAL-004 E6); it answers `true` only after success; since 2026-11-27 `errorLink` turns a refusal into a link under its text, which closes the dialog and navigates: the voids of every module link `TRE_ENTRY_RECONCILED` to the month's reconciliation for a holder of `bank.read`, through `reconciledVoidLink` of `@bba/widgets`; since 2026-11-27 (10a-2) `reason.singleLine` asks for the reason in a one-line input instead of the text area, for a reason the API keeps on one line (a deposit correction's void, UC-POS-011: a line break is `INVALID_FORMAT`), and an API field error on `reason` shows under the field, translated by its field code; since slice 12e (2026-12-07) `date` asks for a date too, prefilled (`label`, `initial`, optional `min` and `hint`), through `bba-date-input`: the confirm button stays disabled while it is not a valid date on or after `min`, and the date is the second argument of `action` (a manual entry's reversal date, UC-JRN-004 A3); a refusal shows in the dialog's error line. The dialog is in the initial bundle (sign-out uses it), which sits just under its 1.2 MB error budget (104 bytes over before the date option was trimmed, 2026-12-07): keep additions small); size `sm` is 400 px and the sizes are capped to the viewport; the safe button (Cancelar) takes the focus first; Material's dialog theme reads our tokens (`_material.scss`) and tightens at xs | a dedicated dialog with input (`bba-dialog`), `[dialogClose]` on `bba-button`. The first form dialog, "Nueva subcuenta" (`web/projects/areas/ledger/src/chart/sub-account-dialog.ts`), follows the anatomy of `dialogs.md` with Material's dialog directives; its `<form [formGroup]>` wraps content and actions with `display: contents`, because `bba-button` has no `form` attribute. Without `[formGroup]` (or `ngForm`) the browser submits the form itself and reloads the page |
| `bba-radio-group` (2026-11-27, "¿Qué hizo el banco?" of a deposit's correction, UC-POS-010) | 2–5 exclusive visible options under a visible label (a `fieldset` and its `legend`), each with an optional hint under it and `disabled` with the reason in that hint; one tab stop, arrows move the choice (`MatRadioGroup`); bound to a `FormControl` whose `required` puts the marker on the label; its error line below the options as `bba-field`'s (`server` key or the validator's) | a horizontal layout, an option with an icon |
| `ToastService` | success 5 s, error 8 s, with Close | |
| `ThemeService` | body class from `prefers-color-scheme`, then the remembered choice; light while a page prints | |
| `formatCount`, `formatMoney`, `formatQuantity`, `formatDate`, `formatInstant`, `todayInGuatemala` (`format.ts`) | whole numbers, integer cents as `1,234.56` (integer arithmetic, no `toFixed`), integer thousandths as `1,250` or `12.5` (only the decimals it has, at most three), ISO date as `DD/MM/YYYY` by splitting the text, an instant in Guatemala time, today's date in the Guatemala calendar; since 2026-12-01 (`bba-column-chart`) `formatAmount`, integer cents with the currency and the sign before it (`Q 1,234.56`, `-Q 1,234.56`), and `formatAxisMoney`, a money axis's tick labels in one style (in full under Q 10,000, else `Q 150 mil` or `Q 1.25 M` with the fewest decimals that write every tick exactly) | `bba-amount` |
| `bba-money-input` | integer cents in the model, text parsed by `parseMoney` (no float step), formatted on blur, right-aligned tabular, "Q" prefix; text that is not an amount puts the `format` error on the control; an optional `ariaLabel` names the input for assistive technology when the visible label is short and repeated (one per table row: "Monto" shown, "Monto a pagar de CMP-…" read); `allowNegative` (V270 T-BUD B1, a budget cell may be below zero) reads one leading minus sign, off by default, so no other amount field accepts a negative. The box follows its control's disabled state (since 10b: a field the page fixes shows disabled; before, a disabled control kept an enabled box). | |
| `bba-date-input` | a date typed as `DD/MM/YYYY` or picked in a calendar popup (`MatDatepicker`, es-GT), ISO model; typed text parsed by hand (`parseDisplayDate`), a picked day read through its local year, month and day, so no time zone moves it (e2e in UTC+14 and UTC-11); `min`/`max`; the `date` error on the control The box follows its control's disabled state (since 10b: a field the page fixes shows disabled; before, a disabled control kept an enabled box). | range |
| `bba-combobox` | type-ahead over `options` (`value`, `label`, optional mono `code`), filters by code and name ignoring case and accents, 50 shown, keyboard complete, model is the chosen `value` or null; `serverFilter` hands the filtering to the parent through `searchChange` (a list too big to load); a value whose option arrives later (the account of a URL while the chart loads) gets its text when the options do; `enterPicksCode` (7d fix round, the counter's barcode reader) turns off the first option's auto-highlight and makes Enter choose the option whose code equals the text (case-folded), else the only match, else emit `enterAmbiguous` and keep the list open; `openOnFocus` (default true) set false keeps the list closed on focus (it opens on typing, a click or an arrow), for a box focused as its dialog opens whose list would hide the fields below (PAY-12); `infoTip` puts an ⓘ at the field's end; `focus()` (the counter's "Identificar al cliente") puts the focus in the box with its text selected, so typing replaces a choice already made. The box follows its control's disabled state (since 10b: a field the page fixes shows disabled; before, a disabled control kept an enabled box). | |
| `bba-select` | a choice among a few known values (`MatSelect`), `emptyLabel` for a filter's "Todos"; a dozen options at most, more is a combobox; an option may be `disabled` (2026-11-23, the payment method, UC-PAY-008), its reason in the hint; `infoTip` puts an ⓘ at the field's end | multiple selection |
| `bba-table`, `th[bba-sort-header]` | the data table: caption for screen readers, `.data-table` styles in a wrapper that scrolls the table and never the page, sortable headers (a button with `aria-sort` and an arrow; the sort is the API's wire form and `sortChange` asks the screen to reload), a previous/next pager (`paged`, `page`, `hasNext`); `stickyHead` (2026-12-14, UC-REP-016's cells) makes the wrapper scroll vertically up to 70 % of the viewport with the column headers kept in view (on paper the table prints whole and the tabs' bar is left out); rows are the screen's own `<thead>` and `<tbody>`; helper classes `.num`, `.actions`, `.cell-nowrap`, `.hide-xs` | column chooser, row selection, totals row as an input (a `tfoot` is projected) |
| `bba-button-toggle-group` (2026-11-23, the purchase orders' status chips) | a wrapping row of native toggle buttons (`role="group"` with a name, `aria-pressed`, a check icon and `bg-selected` with the action-blue border when on); `multiple` (default) lets any number be on, none meaning "all"; single mode turns the pressed one off on a second press; model `selected` is the list of values on. Not `MatButtonToggleGroup`: a segmented group cannot wrap at 375 px | icons inside the buttons, counts |
| `bba-stepper` (2026-11-23, the purchase order's approval) | read-only steps fed already-translated by the screen (`label`, `state` `done` / `rejected` / `current` / `pending`, `detail` for who and when, `note` for a reason); each step says its state in words (`ui.stepper.*`) beside its icon (`check_circle`, `cancel`, `schedule`); one step under the other, so it fits a half-width record card at every width; the step that waits for someone is `bg-sunken`. The customer page (2026-11-24, UC-CLI-002) shows one per approval round, newest first, each under its "Ronda N" heading and round tag; the supplier page still lists its rounds inline and moves to it when next touched | connector lines, a horizontal compact variant |
| `parseQuantity`, `quantityText`, `MAX_QUANTITY` (`quantity.ts`, 2026-11-23, promoted from the inventory area for the purchase order) | text typed by a person as integer thousandths (at most three decimals, no float), and back as editable text | `bba-quantity-input` |
| `.table-wrap` + `.data-table` (global classes, `_base.scss`) | the same look for a table that is a form (the entry screen's lines), where the inputs need their own column widths | |
| Table header (ADR-0020) | `thead th` of a `.data-table`: the navy band `table-head-bg`, white `table-head-text`, bold uppercase caption with the overline letter-spacing; it wraps when its column is narrow. A `tfoot` or a row's `th` keeps the plain look; print draws a hairline instead of the band | |
| `bba-column-chart` (2026-12-01, slice 11b; first consumers the same day, stage 2: "Ventas y resultado por mes" on "Inicio" and "Junta directiva" through the reporting area's `bba-monthly-card`, "Comparación de años" on the board, "Antigüedad" on both agings) and its arithmetic `chart-scale.ts` (`niceAxis`, `scaleLinear`, `barPath`, `labelStride`, `placeLabels`, `ChartColor`, `chartColor`; shared with `bba-bar-chart`) | the row in "Charts", below, with these choices: inputs `categories`, `series` (`ColumnChartSeries`: `key`, `label`, `values`, `kind` `column` \| `line`, `color` a `ChartColor` **or one per category**, the `single` variant's `chart-seq-*` steps), `accessibleName` (required), `caption`, `tableHeadings` (the category column's first, then one per series, a missing one falling back to the series' label), `totalRow`, `emptyTitle` (the empty state's title naming what has no figures, "Sin ventas ni resultados registrados en 2026."; `ui.chart.empty` by default; stage 2), `format` (a value in full: default `formatAmount` on integer cents; any formatter for plain integers) and `axisFormat` (the ticks' labels: default `formatAxisMoney` with the default `format`, else `format` per tick); no outputs. Ticks: 1, 2, 2.5 or 5 × 10ⁿ chosen on the integers with at most five intervals, the axis spanning zero; floats only for pixels. Drawn 1:1 at the host's width (`ResizeObserver`, `viewBox` with `width: 100%`; 640 until measured); 236 px high with the axis band. On paper it is redrawn at 680 px inside `beforeprint` (the change detection run there), back on `afterprint`: the browser lays the sheet out without telling the observer, and the screen's drawing scaled to the sheet had unreadable labels (seen on the board, stage 2); it is kept whole on one sheet (`break-inside: avoid`). Category labels thinned to every Nth (never rotated) from an estimated 7 px a character, the stride chosen for every label but the last, and the last always written (`placeLabels`: a cut month "dic (al 1)", the longest, had thinned every month and was itself dropped, stage 2), an earlier label it would overlap left out. Keyboard and names: the categories are an HTML layer of bands over the SVG (`role="list"`, each band a `listitem` with a roving `tabindex`, so one tab stop), each named "<category>: <series> <value>, …"; Left, Right, Home, End move, Escape hides the tooltip; focusing a band clears the hover, so the latest gesture's band shows its tooltip (stage 2: the keyboard showed the band the pointer had left); the hovered or focused band is shaded `bg-sunken` and the focused one has the `focus-ring`. No live region: focus lands on the named band, which says the same. Tooltip: its own element on `tooltip-bg` / `tooltip-text` (no `bba-tooltip` exists yet), the value leading by weight, a line key or swatch per series, beside the band and kept inside the host, `.no-print`. "Ver tabla" / "Ver gráfica": a `bba-button` `text` `sm` in the component's own top row with the caption (not the card's header), the label naming the action (no `aria-pressed`: `bba-button` has none, and a toggle's label should not change), `.no-print`; the table is a `bba-table` with formatted text in `.num` cells and the total in the `tfoot`, its cells `bg-sunken`, semibold, `text-primary` at the body size like the reports' totals rows (the global header styling of `th` had made "Total" a column header, stage 2). Empty: `bba-empty-state` (`ui.chart.empty`) with no categories or every value 0. Since stage 3: `axisLabels`, shorter labels under the columns, one per category (the cut month "dic*", which had made the axis drop "nov" at 768 px and on paper), the tooltip, the names and the table keeping `categories`; a swatch in the tooltip ringed 1 px in `tooltip-text` (the darkest ramp step, "Más de 90", had vanished on the light theme's dark tooltip; `tooltip-text` on `tooltip-bg` is a verified pair); the width, the print redraw and the bands' keyboard and pointer state moved to `chart-view.ts` (`chartWidth`, `ChartBands`), shared with `bba-bar-chart` | `bba-amount` in the table, the refetch's reduced opacity (the card's; the cards of stage 2 keep the previous drawing undimmed, no opacity token exists), direct value labels (none: the tooltip and the table carry them) |
| `bba-thumbnail` (2026-12-04, slice 12a-3: the product's photo on its page and in the products list) | `sm` and `lg`, the placeholder, `openable` with its translated name, a broken link shown as the placeholder | a skeleton while the picture loads |
| `bba-bar-chart` (2026-12-01, slice 11b stage 3; consumers the same day: "Ingresos por región" on "Junta directiva", `ranked`, and "Resultado por {tipo}" on the result by dimension, `diverging`) and the pure `rankRows` | the row in "Charts", below, with these choices: inputs `rows` (`BarChartRow`: `label`, `value`, optional `note`), `variant` `ranked` \| `diverging`, `color` (a `ChartColor`, `ranked`; `chart-series-1` by default), `order` `value` (the highest first, ties in the given order: a stable sort) \| `given`, `accessibleName` (required), `caption`, `tableHeadings` (the rows', the value's, then the note's; the value's heading also names the figure in the tooltip and the bands), `format` (default `formatAmount`) and `emptyTitle`; no outputs. One geometry for both variants: the bars run from the zero line over the values' own extent (`scaleLinear` over the smallest value or 0 to the largest or 0), so the zero line, `border-strong`, lies where the values put it (the bars' left edge when none is negative), not at the middle; `diverging` paints a value above 0 in `chart-positive` and one below in `chart-negative`, `ranked` every bar in `color`; `barPath` rounds the end away from zero 4 px. Rows 32 px apart, bars 20 px thick (the catalogue's 2 px gap is a minimum: the names need the row's height). No ticks or gridlines: every row carries its figure at the bar's end, always outside it in `text-secondary` at the caption size (the note, else the value with its sign; a row at 0 has no bar and its "Q 0.00" beside the zero line), in a gutter reserved on the side of the bars it labels; when the names, the gutters and 96 px of bars do not fit (a phone with losses and profits), the end figures give way and the names, the tooltip, the bands and the table carry them. Names on the left in HTML over the drawing (`aria-hidden`), `text-primary` at the small size, cut with a CSS ellipsis, in a column as wide as the longest name estimates and at most 45 % of the width; the whole name is in the tooltip, the band's name and the table (no `bba-tooltip` exists yet). Keyboard, hover, tooltip (beside the row, above it in the lower half, ringed swatch), "Ver tabla" (rows in the drawn order, the note's column only when there are notes; no total row) and print (redrawn at 680 px, kept whole) as `bba-column-chart`, with Up and Down. Empty: no row, or every value 0 | `bba-tooltip` on a cut name |
| `bba-info-tip` (UX audit, 2026-12-21) | `ui/src/lib/info-tip.ts`; see "Help" below | a rich popover (links, lists), none planned |
| `bba-reason` (UX audit, 2026-12-21) | `ui/src/lib/reason.ts`; see "Help" below | |
| the event formatter (UX-6, 2026-12-21) | `widgets/src/lib/events/`, `EventFormatter`; see "Events" below | the area histories' migration (the audit log and the association request history are the proof; the rest follow with their areas) |

The shell has no top bar since ADR-0024 (1f): below md one floating menu button (`bba-button` `icon`, on `bg-surface` with a hairline, fixed at the content's top left, `data-testid="open-menu"`) opens the rail's overlay, and the page's content starts under it. The landing `/` is V231's splash, the shell's own page (`web/projects/web/src/app/splash/`): dark in both themes on the `splash-*` tokens, the signature "Blue Business" in Open Sans 800, the client's artwork (decorative, `alt=""`), "BBA CORE" (its one `h1`) and "Plataforma de gestión empresarial"; no figure and no link. Since ADR-0024 the theme switch, the password change and the version are on the page "Mi cuenta" (`/mi-cuenta`, the last entry of Configuración, every signed-in user's). Sign-out asks first through `ConfirmDialogService` (user decision, 2026-11-16; UC-AUTH-003 step 1), and the "Cerrar sesión" button (V231's label; "Salir" until ADR-0024) sits at the foot of the side navigation, not in a top bar.

All components: every state in the right column is designed (default, hover, focus-visible, active, disabled; plus loading/error where it applies), tokens only, light and dark, keyboard reachable, translated labels (the API sends codes, the web owns text).

## Navy workspace variants

ADR-0024 (1i), built 2026-12-08: the catalogue's components have a second look inside `.navy-workspace` (a page's root, `host: { class: 'navy-workspace' }`) or a dialog's pane `.navy-dialog` (`dialogSize(size, { look: 'navy' })`). The tokens they read are re-mapped there (`foundations.md`, "Navy workspace"); what each component does itself, through `:host-context(...)`:

| Component | Navy variant |
|---|---|
| `bba-page-header` | V231's flat navy header: `ws-header-bg`, the `h1`, subtitle and meta in `on-ws-header`; outlined and text actions white on it with the `ws-header-control` outline; the filled action orange (`ws-action` with `on-ws-action`, 3:1 on the navy); focus ring `focus-ring-on-dark`. Corners and no shadow from the re-map |
| `bba-card` | the heading as a navy title band across the card's top (`ws-header-bg`, `on-ws-header`, its `[meta]` too); corners `lg`, no shadow |
| `bba-kpi-tile` | flat `bg-surface` with the 4 px `ws-header-bg` rule on the left (the one left edge the audit allows, `foundations.md`); a toggle's selection unchanged |
| `bba-button` | `filled`: flat (no gradient, no shadow), `ws-action` with `on-ws-action` on a page, the accent (`ws-accent` with `on-ws-accent`) in a navy dialog; `text`: the accent, navy; corners `ws` (6 px) for every variant; 36 px high |
| `bba-table` | the head on `ws-table-head-bg` (the re-mapped `table-head-bg`), the rows' hairlines `ws-border` |
| Dialogs | the title on a navy band (`ws-header-bg`, `on-ws-header`), corners `lg`, `shadow.ws-dialog`, the confirm navy (`dialogs.md`) |
| Form fields, `bba-select`, `bba-date-input` | 36 px high (`ws-control-height`, V231's `.bp137` fields), corners 11 px (`ws-control`; 6 px in the boards' frame), the focus outline and the chosen marks in the re-mapped accent; the boundary stays `border-control` (V231's `#CFDCE9` is 1.39:1). The label still floats on the outline (V231's sits above it, 12 px bold: not ported) |
| `bba-tabs` | V231's tabs (`.bp137-tabs`, `.ex-nav`; skinned in `_base.scss`, as Material's tab nav): a bar under a `ws-border` hairline, each tab an outlined button (`border-control`, corners `ws`, 13 px semibold), the chosen one filled `ws-accent` with `on-ws-accent`; no ink bar |
| `bba-status-tag` | V231's square chip (`.bp137-chip`): corners `md` (4 px); the status colours unchanged |
| `bba-table` (head) | at the body's size, bold, in sentence case (V231's `.ex-section thead th`), on `ws-table-head-bg` |
| `ConfirmDialogService` | asked on a navy screen (a `.navy-workspace` or `.navy-dialog` in the page), the confirmation opens as a navy dialog; a `warn` confirm stays `danger` |

Not varied: a select's open panel and the date picker's calendar, toasts (`foundations.md`). Stage 5b (2026-12-08) took V231's measured values for the tabs, pills, fields, table head and confirmations. Not varied, the user's accepted deviations (2026-12-08, stage 5c): the pill's 12 px text and padding, the table head's 15 px, radius 6 on tabs and the boards' fields, the floating label, `border-control`. First users: the supplier list and page with their dialogs, and since stage 5c the supplier approvals page with its tabs (`partners`), and the boards' frame (`patterns.md`, "Dashboards").

## Sizes

Every size comes from a token (`foundations.md`, "Density"); a feature never writes one.

| Component | Height | Text | Radius |
|---|---|---|---|
| `bba-button` filled / accent / outlined / text | `--control-height` (40); `size="sm"` `--control-height-compact` (32) in filters bars, table cells and toolbars | body / 600 | `--radius-md` |
| `bba-button` icon, menu trigger | hit area `--control-height`; icon `--icon-lg` | — | `--radius-md` |
| `bba-field` controls, `bba-search`, `bba-select` | `--control-height`; compact variant in filters bars | body | `--radius-md` |
| `bba-status-tag` | 24 px line in a `--row-height` row (padding `--space-1` `--space-2`) | caption / 600 | `--radius-sm` |
| Table row, menu item | `--row-height` (32); `--row-height-comfortable` (44) for two-line list items | body | — |
| Table cell padding | `--space-2` × `--space-3` | — | — |
| Checkbox, radio, switch | drawn `--icon-md`; hit area `--control-height` | — | checkbox `--radius-sm`, switch `--radius-full` |
| Sidenav item | `--control-height` | small / 500 (600 active) | — |
| Topbar | 56 px (`layout`, to add) | body / 600 | — |
| Card, table surface | content; padding `--space-4` | — | `--radius-md` |
| Dialog | `dialogSize()` width; padding `--space-6` | heading | `--radius-lg` |
| KPI tile | content; padding `--space-4`; value `display` / 700 tabular | — | `--radius-md` |
| Toast | `--control-height` | body | `--radius-md` |
| Tooltip | content; padding `--space-1` `--space-2` | caption | `--radius-sm` |

## Actions

| Component | Variants and sizes | Notes | Wraps | Replaces |
|---|---|---|---|---|
| `bba-button` | `filled` (primary: the blue gradient `accent-top`→`accent` with `shadow.button`), `accent` (the same button under its older name; never beside a `filled` one), `outlined`, `text`, `icon`; `tone: warn` for destructive; sizes md and sm; `[loading]`; `fullWidth`; `[dialogClose]`; `routerLink` for navigation | One `filled` primary per view or dialog; `accent` is the same button under its older name (sign-in, approve), never beside a `filled` one. Loading shows a spinner and disables. Icon buttons require `ariaLabel`. Labels are verbs in sentence case ("Guardar cambios", never "OK"). Navigation is a link (`routerLink`), not a click handler. Raw `mat-*-button` only inside `shared` and for menu triggers | `MatButton` | ~14 button families (`.sec .oro .rojo .mini`, `.coa22-btn`, `.p38-btn`, ...) |
| `bba-button-toggle-group` | single and multi select | Segmented choices (payment method, condition) | `MatButtonToggle` | `.p38-switch`, `.p38-methods`, `.p40-condition` |
| `bba-menu` | action menu, split by dividers | Trigger is a native `<button mat-icon-button [matMenuTriggerFor]>` with a translated `aria-label`; destructive items last after a divider in `danger`; items hidden without permission; a blocked action is disabled with its `bba-reason` line on the page, never a tooltip | `MatMenu` | ad hoc suggestion lists and row action buttons |

## Form controls

All fields sit in one `bba-field` wrapper: label linked to the control, a required marker driven by the `required` validator (not a typed `*`; `[required]` forces it where the rule is not a validator on the control, UX audit theme 11), one hint line, and an error line that shows the translated API/validation **code** (`role="alert"` for request errors). The hint and error area is in flow: a long message grows the field, never clips or overlaps the next one. Never use `alert()`, `confirm()` or `prompt()`.

| Component | Notes | Wraps | Replaces |
|---|---|---|---|
| `bba-field` | outline appearance; label is `mat-label`, never a placeholder; placeholder only for a format example ("1234567-8"). Inputs added 2026-12-21: `required` (true / false forces the asterisk; unset follows `Validators.required`) and `infoTip` (a translation key: a `bba-info-tip` as the field's end icon, outside the label because a label takes no pointer events). `bba-money-input`, `bba-date-input`, `bba-select` and `bba-combobox` take `required` the same way; `bba-money-input` takes `infoTip` too | `MatFormField` | 14 field wrappers |
| text input, textarea | max length counter when limited | `MatInput` | `input`, `textarea`, `.campo` |
| `bba-money-input` | integer cents in the model, formatted es-GT on blur, right-aligned tabular, `inputmode="decimal"`, "Q" prefix (text in `text-secondary`, `aria-hidden`, followed by a hairline and never a glyph that reads as an icon: UX audit theme 11), no spinners | `MatInput` + directive | `moneyBlur18` and per-screen amount inputs |
| `bba-quantity-input` | integer thousandths model | same | |
| `bba-date-input`, range | `DD/MM/YYYY` display, ISO model, es-GT, min/max (accounting period) | `MatDatepicker` | native `type=date` (53) |
| `bba-select`, `bba-combobox` | combobox = type-ahead with server search for accounts, suppliers, products, NIT; shows code and name; keyboard complete; a select's option may be `disabled` (still listed, not choosable), with the reason in the field's hint, never only in the option (the payment methods a supplier's unverified bank details bar, UC-PAY-008) | `MatSelect`, `MatAutocomplete` | 292 selects, `.j18-suggest`, `.p38-suggest`, `<datalist>` |
| checkbox, radio group, `bba-switch` | checkbox = pick several; switch = a yes/no setting with its state word (Sí / No) right after its label, the switch at the row's end; radio = 2–5 visible exclusive options | `MatCheckbox`, `MatRadio`, `MatSlideToggle` | six checkbox classes, `.p38-switch` |
| `bba-search` | debounced (300 ms), clearable, `role="search"`; the same height as the selects beside it (`--control-height`, UX audit theme 11) | `MatInput` | 17 search-box classes |
| `bba-file-upload` | drop zone and button, type/size limits, progress, error code | CDK + `MatProgressBar` | bare `type=file` |

## Display

| Component | Variants | Notes | Wraps | Replaces |
|---|---|---|---|---|
| `bba-text` | title, subtitle, section, cardHeading, body, caption, note, overline, figure | Page title is one `h1`; `figure` is the KPI value (display size, tabular) | | `.cabecera`, `*-title` classes |
| `bba-status-tag` | tone: success, warning, danger, info, neutral, accent | One set for every state in the system. Text always present, never colour alone. Mapping state → tone lives in the table below, not per screen. Read-only; filters use `bba-select` or `bba-filter-rail` | | 12 status pills, 12 chip families, `.marca` |
| `bba-card` | default, `record` (header + key/value grid), `selectable` | Header slot, body, footer actions; hairline and V136's soft `shadow.card`, radius `card`; one background | `MatCard` | ~40 card/panel classes |
| `bba-kpi-tile` | value, label, delta, tone, loading skeleton | Value uses `bba-amount` when monetary; click-through optional | | ~20 KPI tile classes |
| `bba-amount` | debit, credit, neutral, total | Tabular, right-aligned, es-GT from integer cents, sign shown with text (minus), not colour alone; `debit`/`credit` colour only in accounting views | | `.cifra`, `.monto`, `.neg`, 20 formatters |
| `bba-page-header` | title, subtitle, actions, `[back]` (a `PageOrigin` from `OriginNav.back` of `@bba/core`: one link row "← Volver a …" above the title, UX-2), `meta` slot | Record and sub-pages pass `[back]`; top-level pages have none (`patterns.md`) | | `cab()`, ~15 `*-hero` banners, breadcrumbs |
| `bba-key-value` | label/value grid | Read-only record details; empty value "—" | | per-screen detail grids |
| `bba-thumbnail` | `sm` (a list row, `--space-10`), `lg` (a record page, twice `--space-16`) | A picture from a presigned link (ADR-0019), `object-fit: cover` on `bg-sunken` with a hairline; `lg` with no picture shows the placeholder (an icon and "Sin foto"), `sm` shows nothing (the prototype's list); with `openable` the picture is a button named "Ver {{alt}}" that emits `open`; a link that fails to load shows the placeholder | native `img` | `.i62-photo`, `.i62-thumb` |
| `bba-tooltip` | **Not built and not planned (UX-1, 2026-12-21)**: help is a `bba-info-tip` and a reason is a `bba-reason` line, so no hover tooltip exists; the charts' value tooltips are their own element | | native `title=` (73) |

### Status tone table

One table for the whole system. A state not listed here renders `neutral` and is a bug; add the row with the use case that introduces the state.

| Entity | State | Tone | Spanish label |
|---|---|---|---|
| Journal entry | `BORRADOR` (design addition: the prototype posts on save and has no drafts, only `CONTABILIZADA` and `ANULADA`; confirm with UC-JRN) | neutral | Borrador |
| Journal entry | posted | success | Contabilizada |
| Journal entry | voided (reversed, BR-JRN-005) | neutral | Anulada |
| Journal entry | reversal | info | Reversión |
| Accounting period | `OPEN` | success | Abierto |
| Accounting period | `CLOSED` | neutral | Cerrado |
| Accounting period | `FUTURE` (the calendar has not reached it, slice 13a) | info | Por abrir (UC-PER-001) |
| Accounting period | a reopening requested (`pendingReopen`, waits for another person, BR-PER-009) | warning | Reapertura solicitada (UC-PER-004) |
| Accounting period | `closedWithPending` (closed by the system with blocking checks failing, slice 13b) | warning | Con pendientes (UC-PER-001) |
| Period close check | passed | success | Correcto (UC-PER-006) |
| Period close check | a blocking check failing (the close is refused) | warning | Pendiente (UC-PER-006) |
| Period close check | a warning failing (the close asks to accept it) | info | Aviso (UC-PER-006) |
| Approval step | `PENDIENTE_VALIDACION`, `PENDIENTE_REVISION`, `PENDIENTE_AUTORIZACION`, `PENDIENTE_APROBACION` | warning | Pendiente de … |
| Approval | `APROBADA` | success | Aprobada |
| Approval | `RECHAZADA` / `RECHAZADO` | danger | Rechazada |
| Purchase order | `BORRADOR` | neutral | Borrador (UC-PUR-001) |
| Purchase order | `PENDIENTE_REVISION` | warning | Pendiente de revisión (UC-PUR-001) |
| Purchase order | `PENDIENTE_AUTORIZACION` | warning | Pendiente de autorización (UC-PUR-001) |
| Purchase order | `APROBADA` | success | Aprobada (UC-PUR-001) |
| Purchase order | `RECHAZADA` (terminal, BR-PUR-002) | danger | Rechazada (UC-PUR-001) |
| Purchase order | `CANCELADA` (its number kept, BR-NUM-002) | neutral | Cancelada (UC-PUR-009) |
| Purchase order | `FACTURADA_PARCIAL` | info | Facturada parcialmente (UC-PAY-003) |
| Purchase order | `FACTURADA` (fully billed, closed) | neutral | Facturada (UC-PAY-003) |
| Purchase order revision | `PENDIENTE_REVISION`, `PENDIENTE_AUTORIZACION` (holds its order, BR-PUR-010) | warning | Pendiente de revisión / autorización (UC-PUR-011) |
| Purchase order revision | `APROBADA` (applied to its order) | success | Aprobada (UC-PUR-013) |
| Purchase order revision | `RECHAZADA` | danger | Rechazada (UC-PUR-014) |
| Purchase order revision | `RETIRADA` (withdrawn by its proposer) | neutral | Retirada (UC-PUR-015) |
| Supplier invoice | `CONTABILIZADA` (posted with its entry, UC-PAY-003) | success | Contabilizada (UC-PAY-001) |
| Supplier invoice | `ANULADA` (its entry reversed and its stock taken out, BR-PAY-011) | neutral | Anulada (UC-PAY-004) |
| Supplier invoice | `PENDIENTE_AUTORIZACION` (differs from its order, waits for an authorisation; nothing posted, BR-PAY-021, slice 12c) | warning | Por autorizar (UC-PAY-001) |
| Supplier invoice | `DIFERENCIA_RECHAZADA` (its differences rejected, waits for its order's revision, BR-PAY-022) | danger | Diferencia rechazada (UC-PAY-013) |
| Supplier invoice | `DESCARTADA` (discarded with a reason, terminal; its number kept, BR-PAY-023) | neutral | Descartada (UC-PAY-015) |
| Supplier invoice | paid in full (`CONTABILIZADA` with balance 0; computed, no stored status, BR-PAY-013), a tag beside the status | info | Pagada (UC-PAY-001, UC-PAY-002) |
| Supplier invoice | DTE type inferred (`dteTypeInferred`: typed by the migration of slice 11a-1, not read from its DTE), a tag beside the type | warning | Tipo inferido (UC-PAY-002) |
| Supplier payment | `PENDIENTE_APROBACION` (prepared, holds its invoices' amounts, BR-PAY-013) | warning | Pendiente de aprobación (UC-PAY-006) |
| Supplier payment | `CONTABILIZADO` (approved, its entry posted, UC-PAY-009) | success | Contabilizado (UC-PAY-006) |
| Supplier payment | `RECHAZADO` (terminal, its number kept, BR-PAY-017) | danger | Rechazado (UC-PAY-011) |
| Supplier payment | `ANULADO` (its entry reversed, BR-PAY-019) | neutral | Anulado (UC-PAY-010) |
| Advance (anticipo) | `PENDIENTE_PAGO` (recorded, waits for a payment's `ANTICIPO` line, BR-PAY-045) | warning | Pendiente de pago (UC-PAY-027) |
| Advance (anticipo) | `PAGADO` with an open balance | info | Pagado (UC-PAY-027) |
| Advance (anticipo) | `PAGADO` with balance 0 (applied or refunded whole; computed, the 14-rest list), or `LIQUIDADO` | success | Liquidado (UC-PAY-027) |
| Advance (anticipo) | `CANCELADO` (terminal, its number kept, UC-PAY-040) | neutral | Cancelado (UC-PAY-040) |
| Advance refund (reintegro) | `CONTABILIZADO` (its entry `IN` posted at once, BR-PAY-031) | success | Contabilizado (UC-PAY-031) |
| Advance refund (reintegro) | `ANULADO` (its entry reversed, by another person, UC-PAY-034) | neutral | Anulado (UC-PAY-034) |
| Quote (cotización) | `ABIERTA` (open, its validity not ended, no live sale names it, BR-SAL-030) | info | Abierta (UC-SAL-020, UC-SAL-021) |
| Quote (cotización) | `VENCIDA` (open, not converted, `validUntil` before today; still convertible at the day's prices) | warning | Vencida (UC-SAL-020, UC-SAL-021) |
| Quote (cotización) | `CONVERTIDA` (a live sale names it, BR-SAL-031) | success | Convertida (UC-SAL-020, UC-SAL-021) |
| Quote (cotización) | `ANULADA` (cancelled with a reason, terminal, UC-SAL-024) | neutral | Anulada (UC-SAL-020, UC-SAL-021) |
| Customer note (nota de cargo o abono) | `PENDIENTE` (requested, waits for another person's approval, BR-SAL-036) | warning | Por aprobar (UC-SAL-027, UC-SAL-030) |
| Customer note (nota de cargo o abono) | `CONTABILIZADA` (approved, its entry posted, UC-SAL-030) | success | Contabilizada (UC-SAL-027, UC-SAL-030) |
| Customer note (nota de cargo o abono) | `RECHAZADA` (terminal, its number kept) | danger | Rechazada (UC-SAL-027, UC-SAL-031) |
| Customer note (nota de cargo o abono) | `RETIRADA` (withdrawn by its requester) or `ANULADA` (a posted note voided) | neutral | Retirada, Anulada (UC-SAL-027, UC-SAL-032, UC-SAL-033) |
| Sale note (nota de crédito o débito) | `PENDIENTE` (requested, waits for another person's authorisation, BR-SAL-039) | warning | Por autorizar (UC-SAL-034, UC-SAL-038) |
| Sale note (nota de crédito o débito) | `AUTORIZADA` (authorised, its entry posted, its DTE certified after the commit) | success | Autorizada (UC-SAL-034, UC-SAL-038); its DTE tag reuses the sale's FEL tones (`FEL_TONE`) |
| Sale note (nota de crédito o débito) | `RECHAZADA` (terminal, its number kept) | danger | Rechazada (UC-SAL-034, UC-SAL-039) |
| Sale note (nota de crédito o débito) | `RETIRADA` (withdrawn by its requester) or `ANULADA` (cancelled, or rejected by the certifier) | neutral | Retirada, Anulada (UC-SAL-034, UC-SAL-040, UC-SAL-041) |
| Customer refund (reembolso) | `PENDIENTE` (prepared, waits for another person's approval, BR-SAL-051) | warning | Pendiente de aprobación (UC-SAL-060, UC-SAL-064) |
| Customer refund (reembolso) | `CONTABILIZADO` (approved, its entry posted) | success | Contabilizado (UC-SAL-060, UC-SAL-064) |
| Customer refund (reembolso) | `RECHAZADO` (terminal, its number kept) | danger | Rechazado (UC-SAL-060, UC-SAL-065) |
| Customer refund (reembolso) | `RETIRADO` (withdrawn by its preparer) or `ANULADO` (its entry reversed) | neutral | Retirado, Anulado (UC-SAL-060, UC-SAL-066, UC-SAL-067) |
| Receipt (cobro) | `CONTABILIZADO` (its entry `IN` posted at once, BR-SAL-019) | success | Contabilizado (UC-SAL-007, UC-SAL-008) |
| Receipt (cobro) | `ANULADO` (its entry reversed, the sales' balances restored, BR-SAL-020) | neutral | Anulado (UC-SAL-010) |
| Receipt (cobro) | `DEVUELTO` (its cheque returned by the bank, the sales owed again, BR-SAL-022; 10a-2) | warning | Devuelto (UC-SAL-011) |
| Cash session | `ABIERTA` (its figures computed now, BR-POS-001) | success | Abierta (UC-POS-001, UC-POS-002) |
| Cash session | `EN_REVISION` (counted above the company's limit, nothing posted, waits for a second person's review; BR-POS-007, 7d fix round) | warning | Pendiente de revisión (UC-POS-001, UC-POS-002, UC-POS-007) |
| Cash session | `CERRADA` (its figures frozen at the close, BR-POS-006) | neutral | Cerrada (UC-POS-001, UC-POS-002) |
| Cash session difference | 0 (the count equals the expected cash) | success | Cuadra (UC-POS-001, UC-POS-005) |
| Cash session difference | below 0, a shortage (faltante) posted to "Diferencias de caja" | danger | Faltante de Q… (UC-POS-001, UC-POS-005) |
| Cash session difference | above 0, an overage (sobrante) posted to "Diferencias de caja" | warning | Sobrante de Q… (UC-POS-001, UC-POS-005) |
| Cash deposit | `PENDIENTE_CONCILIACION` (posted at once, waits for the bank reconciliation, increment 10) | info | Pendiente de conciliación (UC-POS-002, UC-POS-004) |
| Cash deposit | matched in a bank statement (`reconciliation` set, its month `ABIERTO`; 10a) | info | Conciliado en {mes}, mes abierto (UC-POS-002) |
| Cash deposit | matched in a bank statement whose month is `CERRADO` (10a) | success | Conciliado en {mes} (UC-POS-002) |
| Cash deposit | `ANULADO` (its entry reversed while the session was open, UC-POS-006) | neutral | Anulado (UC-POS-006) |
| Deposit correction | `REGISTRADA` (its entry `TB`, `EG` or `IN` posted at once; the deposit's "Acreditado en su cuenta" follows it, BR-POS-009; 10a-2) | success | Registrada (UC-POS-002, UC-POS-010) |
| Deposit correction | `ANULADA` (its entry reversed, listed with its reversal, UC-POS-011) | neutral | Anulada (UC-POS-011) |
| Returned cheque (devolución) | `REGISTRADA` (its entry `EG` posted, the receipt `DEVUELTO`, BR-SAL-022; 10a-2) | warning | Registrada (UC-SAL-008, UC-SAL-011) |
| Returned cheque (devolución) | `ANULADA` (its entry reversed, the receipt applied again, UC-SAL-012) | neutral | Anulada (UC-SAL-012) |
| Received DTE (row of a batch) | `LISTA` (can be recorded now; "Para registro masivo" beside it, neutral, when `bulkReady`; BR-INT-004, increment 10b) | info | Lista (UC-INT-003) |
| Received DTE (row of a batch) | `CON_OC` (an open order of the supplier pends the same total) | info | Con OC sugerida (UC-INT-003) |
| Received DTE (row of a batch) | `EXCEPCION` (unknown NIT, a note, another type, currency or IDP) | warning | Excepción (UC-INT-003) |
| Received DTE (row of a batch) | `BLOQUEADA` (its supplier is not active or must be withheld ISR) | danger | Proveedor bloqueado (UC-INT-003) |
| Received DTE (row of a batch) | `DUPLICADA` (a live supplier invoice already records it) | neutral | Ya registrada (UC-INT-003) |
| Received DTE (row of a batch) | `ANULADA_SAT` (SAT shows it annulled; never recorded) | danger | Anulada en SAT (UC-INT-003) |
| Received DTE (row of a batch) | `ANULADA_SAT_REGISTRADA` alert (annulled in SAT and recorded as a live invoice), a tag beside the state | danger | Factura vigente (UC-INT-003) |
| Received DTE (row of a batch) | `DUPLICADA_DIFIERE` alert (a `DUPLICADA` row whose live invoice has another DTE type or claims IVA credit the DTE does not give), a tag beside the state | danger | Factura distinta (UC-INT-003) |
| Received DTE (row of a batch) | `REGISTRADA` (recorded as its supplier invoice, UC-INT-004, UC-INT-005) | success | Registrada (UC-INT-003) |
| Received DTE (row of a batch) | `DESCARTADA` (taken out with a reason, for good, UC-INT-006) | neutral | Descartada (UC-INT-003) |
| A row of SAT's file in the import's preview | read (sent) / not readable (left out, its reason as the tag's text) | success / warning | Se importa / the reason (UC-INT-002) |
| Supplier's bank details | verified (BR-PAY-015) | success | Datos bancarios verificados (UC-PAY-007, UC-PAY-008) |
| Supplier's bank details | not verified | warning | Sin verificar (UC-PAY-007, UC-PAY-008) |
| Supplier, user | `ACTIVO` | success | Activo |
| Supplier, user | inactive | neutral | Inactivo |
| Supplier | `PENDIENTE_VALIDACION` | warning | Pendiente de revisión (UC-SUP-001) |
| Supplier | `PENDIENTE_APROBACION` | warning | Pendiente de aprobación (UC-SUP-001) |
| Supplier | `RECHAZADO` | danger | Rechazado (UC-SUP-001) |
| Supplier | `INACTIVO` | neutral | Inactivo (UC-SUP-001) |
| Supplier | `BLOQUEADO` | danger | Bloqueado (UC-SUP-001) |
| Customer | `ACTIVO` | success | Activo (UC-CLI-001) |
| Customer | `PENDIENTE_VALIDACION` | warning | Pendiente de revisión (UC-CLI-001) |
| Customer | `PENDIENTE_APROBACION` | warning | Pendiente de aprobación (UC-CLI-001) |
| Customer | `RECHAZADO` | danger | Rechazado (UC-CLI-001) |
| Customer | `INACTIVO` | neutral | Inactivo (UC-CLI-001) |
| Customer | `BLOQUEADO` | danger | Bloqueado (UC-CLI-001) |
| Customer | the company's consumer final (`finalConsumer`, BR-CLI-007), a tag beside the name and the status | info | Consumidor final (UC-CLI-001, UC-CLI-002) |
| Sale invoice | `felStatus` `PENDIENTE` (committed, in the books and the stock, sent to the certifier; no DTE yet, BR-SAL-011) | warning | Pendiente de certificar (UC-SAL-001, UC-SAL-002) |
| Sale invoice | `felStatus` `CERTIFICADO` (a DTE with its authorisation) | success | Certificada (UC-SAL-001, UC-SAL-002) |
| Sale invoice | `felStatus` `RECHAZADO` (the certifier refused it and the system voided it, BR-SAL-013; the certifier's code beside it) | danger | Rechazada (UC-SAL-001, UC-SAL-002) |
| Sale invoice | `felStatus` `ANULACION_PENDIENTE` (a void asked, the DTE not cancelled yet, BR-SAL-012) | warning | Anulación pendiente (UC-SAL-001, UC-SAL-002) |
| Sale invoice | `felStatus` `ANULADO` (the DTE cancelled and the sale reversed) | neutral | Anulada (UC-SAL-001, UC-SAL-002) |
| Sale invoice | collected in full (a live `CREDITO` sale with balance 0; computed, no stored status, BR-SAL-017), a tag beside the FEL state | info | Pagada (UC-SAL-001, UC-SAL-002) |
| Sale invoice | voided and owing again (its cheque returned after the refund, BR-SAL-050), on the receipt form's line | warning | Anulada, con saldo (UC-SAL-009) |
| Sales book row | a cancelled DTE (`cancelled`), its amounts as dashes | neutral | Anulada (UC-SAL-005) |
| Approval round | `OPEN` | warning | En curso (UC-SUP-002) |
| Approval round | `APPROVED` | success | Aprobada (UC-SUP-002) |
| Approval round | `REJECTED` | danger | Rechazada (UC-SUP-002) |
| Approval round | `SUPERSEDED` | neutral | Reemplazada por otra ronda (UC-SUP-002) |
| Account (card) | `ACTIVE` | success | Activa (UC-COA-003) |
| Account (card) | `INACTIVE` | neutral | Inactiva (UC-COA-003) |
| Account (tree row) | `INACTIVE` | neutral | Baja (UC-COA-002) |
| Account (tree row) | posting account with an "exigir" setting on | info | Auto (UC-COA-002) |
| Account (tree row) | `origin` `COMPANY`: the company's own, not the official catalogue's | accent (action blue: "yours") | Propia (UC-COA-005) |
| Account (card) | `origin` `COMPANY` | accent | Cuenta propia (UC-COA-005) |
| User | `ACTIVE` | success | Activo (UC-AUTH-005) |
| User | `PENDING`, invitation still live | warning | Pendiente, with "Vence el {time}" (UC-AUTH-005) |
| User | `PENDING`, invitation expired | danger | Invitación vencida (UC-AUTH-005) |
| User | `INACTIVE` | neutral | Inactivo (UC-AUTH-005) |
| Dimension value | `active` true | success | Activo (UC-DIM-001) |
| Dimension value | `active` false | neutral | Inactivo (UC-DIM-001; beside an inactive value that has lines in the range of the result by dimension, UC-REP-002) |
| Bank account | `active` true | success | Activa (UC-TRE-001) |
| Bank account | `active` false | neutral | Inactiva (UC-TRE-001) |
| Bank movement | `REGISTRADO` | success | Registrado (UC-TRE-005) |
| Bank movement | `ANULADO` (its entry reversed, BR-TRE-006) | neutral | Anulado (UC-TRE-005) |
| Bank statement | `ABIERTO` (its month's reconciliation in progress, figures live) | warning | Abierto (UC-TRE-010, UC-TRE-019) |
| Bank statement | `CERRADO` (bank and books agree, figures frozen, matched items locked against voids, BR-TRE-012, BR-TRE-013) | success | Conciliado (UC-TRE-010, UC-TRE-019) |
| Bank statement | `DESCARTADO` (every line discarded, its month free again, UC-TRE-025 A1) | neutral | Descartado (UC-TRE-010) |
| Bank statement line | `PENDIENTE` (not matched yet) | warning | Pendiente (UC-TRE-020) |
| Bank statement line | `CONCILIADA` (in a live match) | success | Conciliada (UC-TRE-020) |
| Bank statement line | `DESCARTADA` (taken out with a reason, UC-TRE-025) | neutral | Descartada (UC-TRE-020) |
| Bank statement line | carried from an earlier month (a kind, beside the date) | info | Mes anterior (UC-TRE-020) |
| Bank statement line | the opening balance line (`SALDO_INICIAL`, a kind, beside the description) | info | Saldo inicial (UC-TRE-020) |
| Bank match | `ACTIVA` | success | Conciliada (UC-TRE-011) |
| Bank match | `DESHECHA` (removed with a reason, UC-TRE-023) | neutral | Deshecha (UC-TRE-023) |
| Bank match item | its entry `VOIDED` since the match (UC-TRE-011 A2: the close is refused until the match is removed) | danger | Partida anulada (UC-TRE-019, UC-TRE-013) |
| Bank reconciliation report | `final` false (an open month's live figures) | warning | Borrador (UC-TRE-014) |
| Card settlement | `REGISTRADA` (its entry posted, matched with its payout line, BR-TRE-014) | success | Registrada (UC-TRE-016) |
| Card settlement | `ANULADA` (its entry reversed, its match removed, UC-TRE-018) | neutral | Anulada (UC-TRE-016) |
| Product | `active` true | success | Activo (UC-INV-001) |
| Product | `active` false | neutral | Inactivo (UC-INV-001) |
| Product | kind `SERVICIO` (a kind, not a state: beside the name) | info | Servicio (UC-INV-001) |
| Stock at a branch | low (BR-INV-004: at or below the minimum), on the cell, never on the total | warning | Bajo; on the products list "Bajo en N sucursales" (UC-INV-001, UC-INV-006) |
| Stock transfer | `PENDIENTE` | warning | Pendiente (UC-INV-008) |
| Stock transfer | `COMPLETADO` | success | Completado (UC-INV-008) |
| Stock transfer | `RECHAZADO` | danger | Rechazado (UC-INV-008) |
| Fixed asset | `ACTIVO` | success | Activo (UC-AST-002, UC-AST-003) |
| Fixed asset | `ANULADO` (an opening asset loaded by mistake, voided with a reason, UC-AST-005 A2) | neutral | Anulado (UC-AST-002, UC-AST-003) |
| Fixed asset | `PENDIENTE` (created by a supplier invoice's asset line, waiting for its location and start month, slice 19a stage 2) | warning | Por completar (UC-AST-002, UC-AST-003, UC-AST-004) |
| Depreciation run | `CONTABILIZADA` (its entry `DEP` posted, slice 19a stage 4) | success | Contabilizada (UC-AST-008) |
| Depreciation run | `ANULADA` (its entry reversed, its month waiting again) | neutral | Anulada (UC-AST-008, UC-AST-009) |
| Budget version | `BORRADOR` (its creator edits its lines, slice 18c) | neutral | Borrador (UC-REP-010, UC-REP-011) |
| Budget version | `EN_APROBACION` (one round open, its lines fixed, BR-REP-015) | warning | En aprobación (UC-REP-010, UC-REP-011) |
| Budget version | `APROBADA` (the year's version in force, BR-REP-017) | success | Aprobada (UC-REP-010, UC-REP-011) |
| Budget version | `REEMPLAZADA` (a later version was approved) | neutral | Reemplazada (UC-REP-010, UC-REP-011) |
| Payroll run | `BORRADOR` | info | Borrador (UC-PRL-018) |
| Payroll run | `EN_REVISION` (waits for the accountant's review, T-PRL P1) | warning | En revisión (UC-PRL-048) |
| Payroll run | `VALIDADA` (reviewed, waits for its authorization) | warning | Validada (UC-PRL-022) |
| Payroll run | `APROBADA` (authorized, waits for its close) | success | Autorizada (UC-PRL-022, UC-PRL-049) |
| Payroll run | `CERRADA` (closed, its entry PL posted, waits for its payment) | success | Cerrada (UC-PRL-049) |
| Payroll run | `PAGADA` | success | Pagada (UC-PRL-026) |
| Payroll run | `ANULADA` | danger | Anulada (UC-PRL-025) |
| Payroll run | `DESCARTADA` | neutral | Descartada (UC-PRL-024) |
| Personnel movement (V338 HR-1, `MOVEMENT_TONE`) | `BORRADOR` (typed values, no effect) | neutral | Borrador (UC-PRL-100, UC-PRL-101, UC-PRL-103) |
| Personnel movement | `REGISTRADA` (in the fortnight's run, waits for its approval) | warning | Registrada (UC-PRL-100) |
| Personnel movement | `AUTORIZADA` (Gerencia approved the run) | success | Autorizada (UC-PRL-022) |
| Personnel movement | `RETIRADA` (withdrawn with a reason) | danger | Retirada (UC-PRL-105) |
| Personnel control declaration (V338 HR-2, `STANDING_TONE`) | `NONE` (never declared) | neutral | Sin declarar (UC-PRL-109) |
| Personnel control declaration | `CURRENT` (the answer saw the movements as they are) | success | Declarado: Sí / No (UC-PRL-110) |
| Personnel control declaration | `STALE` (the movements changed since: declare again) | warning | Desactualizado (era Sí / No) (UC-PRL-110) |
| Personnel movement | `DESCARTADA` (a discarded draft) | neutral | Descartada (UC-PRL-105) |
| Labour file (V338 HR-1, `FILE_STATUS_TONE`) | `ACTIVO` | success | Activo (UC-PRL-004) |
| Labour file | `BAJA` | neutral | Baja (UC-PRL-004) |
| Labour file | `ALTA_REGISTRADA` (an Alta waiting for the run's approval) | warning | Alta registrada (UC-PRL-100) |
| Labour file | `ALTA_RETIRADA` | neutral | Alta retirada (UC-PRL-105) |
| Advance cut, a file's mark (`bba-advance-cut-panel`) | an amount above what the file earned to the 15th | warning | Excedente (UC-PRL-081, BR-PRL-054) |
| Advance cut, a file's mark | an amount above what the file earns to the month's end (the API refuses it) | danger | Sobre el tope (UC-PRL-081) |
| Advance cut, the load's seal (`SealState`) | `MINE` (current, the sender's) / `OTHER` or `STALE` / `NONE` | success / warning / neutral | Carga confirmada y vigente / Confirmada por otra persona o Confirmación desactualizada / Carga sin confirmar (UC-PRL-082) |
| Advance ledger, an account's reconciliation (`RECONCILIATION_TONE`) | `RECONCILED` (payroll's balance equals what the entries hold) / `DIFFERENCE` | success / danger | Conciliada / Diferencia (UC-PRL-084, BR-PRL-056) |
| Payment control, the run's state (`PAYMENT_STATE_TONE`, UC-PRL-094) | `PAID` / `PARTIAL_PAYMENT`, `PENDING_PAYMENT` / `DIFFERENCE`, `PENDING_LOT` / `PENDING_AUTHORISATION`, `NO_DISBURSEMENT`, `VOIDED` | success / warning / danger / neutral | Pagada / Pago parcial, Pendiente de pago / Con diferencia, Falta el lote / Pendiente de autorización, Sin desembolso, Anulada |
| Payment control, an employee's mark (`EMPLOYEE_MARK_TONE`) | `RECONCILED` / `HELD` (a held case explains the difference) / `DIFFERENCE` (the lot's net is not the authorised one) / `OPEN` | success / warning / danger / neutral | Conciliado / Retenido / Diferencia / Por pagar (UC-PRL-094) |
| Operator card, an employee's (`CARD_TONE`, `bba-operator-cards-panel`) | `CURRENT` / `STALE` (the figures moved after it was saved) / `MISSING` / `FROZEN` (the run has left its draft: nothing to compare) | success / warning / neutral / info | Guardada / Desactualizada / Pendiente / Guardada (UC-PRL-091) |
| Operator report (`REPORT_TONE`, `bba-operator-report-panel`) | `CURRENT` / `STALE` / `FROZEN` | success / warning / info | Vigente / Desactualizado / Congelado con la planilla (UC-PRL-092, UC-PRL-093) |
| Four-dimension readout, a tuple (`TUPLE_TONE`, `bba-dimension-readout`) | `BALANCED` / `UNBALANCED` (a readout, never a refusal) | success / warning | Cuadra / No cuadra (UC-PRL-019, UC-PRL-093, V3-C11) |
| Benefit opening balance (T-PRL P4, `OPENING_TONE`) | `PENDIENTE` (recorded, waits for another person's approval, BR-PRL-048) | warning | Pendiente (UC-PRL-061, UC-PRL-073) |
| Benefit opening balance | `APROBADO` (the account opens with it) | success | Aprobado (UC-PRL-062) |
| Benefit opening balance | `RECHAZADO` (terminal, its reason kept) | danger | Rechazado (UC-PRL-063) |
| Benefit application (T-PRL P4, `APPLICATION_TONE`) | `PENDIENTE` (requested, waits for another person's approval, BR-PRL-050) | warning | Pendiente (UC-PRL-067, UC-PRL-069) |
| Finiquito draft (V338 HR-5, `DECISION_TONE`) | `SI` (severance applies, with its documented basis) | success | Sí, con fundamento documentado (UC-PRL-038) |
| Finiquito draft (`DECISION_TONE`) | `PENDIENTE` (the legal criterion is not decided: the total is a subtotal) | warning | Pendiente de criterio jurídico (UC-PRL-038) |
| Finiquito draft (`DECISION_TONE`) | `NO` (no severance, with its basis) | neutral | Sin indemnización, con fundamento (UC-PRL-038) |
| Benefit application | `AUTORIZADA` (approved, waits for Treasury's payment) | info | Autorizada (UC-PRL-069, UC-PRL-071) |
| Benefit application | `PAGADA` (paid by an entry EG, or netted in a 20h run) | success | Pagada (UC-PRL-071) |
| Benefit application | `RECHAZADA` (terminal, its reason kept) | danger | Rechazada (UC-PRL-070) |
| Benefit application | `ANULADA` (its payment voided, terminal) | neutral | Anulada (UC-PRL-072) |
| Budget version | `DESCARTADA` (a draft set aside, terminal, UC-REP-023) | neutral | Descartada (UC-REP-010, UC-REP-011) |
| Budget cell | `SIN_PRESUPUESTO` (nothing authorized and something spent, BR-REP-028) | danger | Sin presupuesto (UC-REP-016) |
| Budget cell | `SOBREGIRADO` (available below 0) | danger | Sobregirado (UC-REP-016) |
| Budget cell | `SIN_ASIGNACION` (nothing authorized and nothing spent) | neutral | Sin asignación (UC-REP-016) |
| Budget cell | `AGOTADO` (available 0) | warning | Agotado (UC-REP-016) |
| Budget cell | `ALERTA` (used at or above the year's threshold, BR-REP-029) | warning | Alerta (UC-REP-016) |
| Budget cell | `DISPONIBLE` | success | Disponible (UC-REP-016) |
| Budget cell (the hint beside a document's line) | the same six states, as `HINT_TONES` of `@bba/widgets` (`bba-budget-hint`) | as the cell's | as the cell's (UC-REP-040) |
| Budget reservation | `PENDIENTE` (counts as Comprometido) | warning | Pendiente (UC-REP-041) |
| Budget reservation | `LIBERADA` (final) | neutral | Liberada (UC-REP-041) |
| Budget reservation | settled (its document posted and not voided; a tag beside the state, never stored) | success | Liquidada (UC-REP-041) |
| Store-credit matrix version (V270 build, slice A1) | `BORRADOR` (its creator edits its ranges, UC-CLI-028) | neutral | Borrador (UC-CLI-026, UC-CLI-031) |
| Store-credit matrix version | `EN_APROBACION` (one round open, its ranges fixed, BR-CLI-020) | warning | En aprobación (UC-CLI-026, UC-CLI-031) |
| Store-credit matrix version | `APROBADA` (the version in force, tagged "Vigente" beside it) | success | Aprobada (UC-CLI-026, UC-CLI-031) |
| Store-credit matrix version | `REEMPLAZADA` (a later version was approved) | neutral | Reemplazada (UC-CLI-026, UC-CLI-031) |
| Store-credit matrix version | `DESCARTADA` (a draft set aside, terminal, UC-CLI-032) | neutral | Descartada (UC-CLI-026, UC-CLI-031) |
| Store-credit plan (V270 build, slice A1) | `PROGRAMADA` (its schedule is computed) | info | Programada (UC-SAL-049) |
| Store-credit plan | `SOUVENIRS_PENDIENTES` (its Souvenirs have no instalment plan yet, BR-SAL-046) | warning | Souvenirs pendientes (UC-SAL-049) |
| Store-credit batch (V270 build, slice A2) | `EMITIDA` (sent to RR.HH., waiting for its return and its application, BR-SAL-048) | warning | Emitida (UC-SAL-051, UC-SAL-052) |
| Store-credit batch | `APLICADA` (the return applied: one receipt per associate) | success | Aplicada (UC-SAL-051, UC-SAL-052) |
| Store-credit batch | `APLICADA` with `received` 0 (RR.HH. deducted nothing: no receipt, no entry) | neutral | Cerrada sin descuentos (UC-SAL-051, UC-SAL-052, UC-SAL-056) |
| Store-credit hold (V270 build, slice A2) | each reason of a held invoice: `OTHER`, `OUTSIDE_PAYMENT`, `CHANGED`, `NO_MATRIX`, `OUT_OF_RANGE`, `THIRD_PURCHASE` (BR-SAL-047) | warning | Se cobra con cobros ordinarios, Pago fuera de la planilla, Factura modificada, Sin matriz vigente, Compra fuera de la matriz, Tercera compra (UC-SAL-050, UC-SAL-058) |
| Pre-invoice (batch billing, slice 21a) | `BORRADOR` (waiting for its review) | warning | Borrador (UC-BIL-006, UC-BIL-013) |
| Pre-invoice | `REVISADA` | info | Revisada (UC-BIL-006, UC-BIL-013) |
| Pre-invoice | `EMITIDA` (its sale issued, slice 21b) | success | Emitida (UC-BIL-006, UC-BIL-013) |
| Pre-invoice | `DESCARTADA` | neutral | Descartada (UC-BIL-006, UC-BIL-013) |
| Pre-invoice | `ANULADA` (its sale voided, slice 21b) | neutral | Anulada (UC-BIL-006, UC-BIL-013) |
| Pre-invoice line | its rate in force now differs from the one billed (`rateNow`) | warning | Tarifa cambió: Q {amount} (UC-BIL-006) |
| Additional service | `PENDIENTE` | info | Pendiente (UC-BIL-002) |
| Additional service | `FACTURADO` (in a live pre-invoice) | success | Facturado (UC-BIL-002) |
| Additional service | `CANCELADO` | neutral | Cancelado (UC-BIL-002) |
| Post coverage | below 100 % of the contracted hours, beside the figure | warning | Incompleta (UC-BIL-012) |
| Fixed asset class | inactive (a kind beside the class in "Parámetros de depreciación") | neutral | Inactiva (UC-AST-001) |
| Asset book, a class against the ledger | agrees (both differences 0) | success | Cuadra (UC-AST-010) |
| Asset book, a class against the ledger | a difference (shown, not blocking, BR-AST-012) | warning | Difiere (UC-AST-010) |
| A row of the opening load's preview | no problem (sendable) | success | Lista (UC-AST-006); a marked row lists its problems in words, with no tag |
| Audit event | `INFO` | neutral | Información (UC-AUD-001, BR-AUD-001) |
| Audit event | `WARNING` | warning | Alerta (UC-AUD-001) |
| Audit event | `CRITICAL` | danger | Crítico (UC-AUD-001) |
| Balance check | balanced | success | Cuadra |
| Balance check | unbalanced | danger | Descuadra |
| Key figure (a margin or a ratio of the home page and the board, BR-REP-007) | `GOOD` | success | Sano (UC-REP-003, UC-REP-005) |
| Key figure | `WARNING` | warning | Atención (UC-REP-003, UC-REP-005) |
| Key figure | `BAD` | danger | Riesgo (UC-REP-003, UC-REP-005) |
| Key figure | no value (`level` null: net sales or current liabilities at 0 or below); the figure reads "—" and carries no tag | — | — (UC-REP-003) |
| Dashboard figures | `preliminary` (BR-FIN-004, BR-REP-006 Draft), beside the section heading or the page title, as the statements' | warning | Preliminar (UC-REP-003, UC-REP-005) |
| Weekly balance check (`balance_check_run`, the control centre) | `OK` | success | Sin diferencias (UC-REP-006) |
| Weekly balance check | `DIFFERENCES` | danger | {n} saldos no coinciden con sus partidas (UC-REP-006) |
| Weekly balance check | `FAILED` | danger | La verificación no pudo completarse (UC-REP-006) |
| Weekly balance check | never ran (`balanceCheck` null) | neutral | Aún no se ha ejecutado (UC-REP-006) |
| Weekly balance check | `stale` (the last run more than eight days ago): a warning `bba-banner` under the status, not a second tag | warning | — (UC-REP-006) |
| Association member (T-ASOC S1, `MEMBER_STATUS_TONE`) | `POR_CONFIRMAR` | warning | Por confirmar (UC-ASO-003) |
| Association member | `ACTIVO` | success | Activo (UC-ASO-003) |
| Association member | `INACTIVO` | neutral | Inactivo (UC-ASO-003) |
| Member's bank details (`BANK_STATE_TONE`) | none / `POR_VERIFICAR` / `VERIFICADA` | neutral / warning / success | Sin datos / Por verificar / Verificados (UC-ASO-004, UC-ASO-008) |
| Payroll instruction (`INSTRUCTION_STATE_TONE`) | `PENDIENTE` / `HABILITADA` / `SUSPENDIDA` | warning / success / neutral | Pendiente / Habilitada / Suspendida (UC-ASO-009, UC-ASO-010) |
| Association savings record (T-ASOC S2, `SAVING_STATUS_TONE`) | `REGISTRADO` | success | Registrado (UC-ASO-022, UC-ASO-026) |
| Association savings record | `ANULADO` (its number stays, UC-ASO-025) | neutral | Anulado (UC-ASO-022, UC-ASO-026) |
| Association savings record | `flagged` (a payroll record that differs from what the instruction expects), beside its status, with its reason in words | warning | Con diferencia (UC-ASO-020, UC-ASO-026) |
| Savings yield simulation | `rateSource` `AGREEMENT` / `SCENARIO` (a rate typed for the simulation) | success / warning | Acuerdo / Escenario (UC-ASO-023) |
| Association loan request (T-ASOC S4 stage 4, `LOAN_STATUS_TONE`) | `COTIZACION` / `DESCARTADO` | neutral | Cotización / Descartado (UC-ASO-042, UC-ASO-043) |
| Association loan request | `EN_APROBACION` / `EN_LIBERACION` (waiting for a decision or for signatures) | warning | En aprobación / En liberación |
| Association loan request | `APROBADO` | info | Aprobado |
| Association loan request | `AUTORIZADO` / `VIGENTE` | success | Autorizado / Vigente |
| Association loan request | `RECHAZADO` | danger | Rechazado |
| Association disbursement order's payee (T-ASOC S4 stage 4, `PAYEE_TONE`) | `NONE` (no bank details) | neutral | Sin datos bancarios (UC-ASO-052) |
| Association disbursement order's payee | `UNVERIFIED` (not verified by another person) | warning | Sin verificar |
| Association disbursement order's payee | `CHANGED` (changed since the release: a transfer needs a new release) | danger | Cambiaron |
| Association disbursement order's payee | `READY` (verified and still the order's) | success | Verificados |
| Association deduction lot (T-ASOC S5, `LOT_TONE`) | `EMITIDO` / `ENVIADO` / `APLICADO` / `ANULADO` | info / warning / success / neutral | Emitido / Enviado / Aplicado / Anulado (UC-ASO-062, UC-ASO-075) |
| Association instalment exception (T-ASOC S5, `EXCEPTION_TONE`) | `PENDIENTE` / `AUTORIZADA` / `RECHAZADA` / `REVOCADA` | warning / success / danger / neutral | Pendiente / Autorizada / Rechazada / Revocada (UC-ASO-073) |
| Association loan payment (T-ASOC S5, `PAYMENT_TONE`) | `REGISTRADO` / `ANULADO` | success / neutral | Registrado / Anulado (UC-ASO-043, UC-ASO-070) |
| Job | running | info | En proceso |
| Job | failed | danger | Falló |
| Selection | selected | accent | — (the row's own text) |

## Charts

Status: `bba-column-chart` and `bba-bar-chart` **built** 2026-12-01 (stages 2 and 3 of slice 11b; "Built", above, says how and who uses each), designed with slice 11b (ADR-0008, amendment of 2026-12-01: our own SVG, no chart library). The method is the `dataviz` skill's; the colours are the `chart-*` tokens (`foundations.md`, "Chart colours"); where each chart is used: `backend/usecase/UseCase-REP.md`, "Web of slice 11b". Both are generic (`@bba/ui`): they take numbers and labels, never call the API, and know nothing of accounts or permissions.

| Component | Variants and inputs | Notes | Wraps | Replaces |
|---|---|---|---|---|
| `bba-column-chart` | Inputs: `categories` (ordered labels: months, years, buckets), `axisLabels` (shorter labels under the columns, one per category; the tooltip, the names and the table keep `categories`), `series` (each `{ key, label, values: integer cents per category, kind: 'column' \| 'line', color: a chart token, or one per category, style?: 'solid' \| 'outlined' \| 'dashed' }`; one or two columns per category, grouped, and at most two lines), `caption` (the cut, "Del … al …"), `accessibleName` (required), `tableHeadings`, `totalRow` (whether the table view adds a "Total" row: only where the series add up, as months and buckets do), `emptyTitle`, and `format` / `axisFormat` for values that are not cents; no outputs. Variants: `single` (one column series: the agings' buckets, each column its own `chart-seq-*` step), `grouped` (two column series: the years), `with-line` (columns and one line on the same axis: "Ventas y resultado por mes"), `with-plan` (since slice 18d: a figure and its plan in the same colour, the plan told apart by its style: "Ventas y resultado por mes" with the budget). **Series styles** (slice 18d, 2026-12-08): `solid` by default; `outlined`, a column drawn as its outline only, 2 px in the series' colour on `bg-surface`, for the planned figure beside the actual's solid column of the same colour (the budgeted net sales); `dashed`, a line dashed 6 on 4 with hollow points (`bg-surface` inside, 2 px ring in the series' colour), for the planned line beside the actual's solid line of the same colour (the budgeted result). The colour names the measure and the style says plan or actual, so a plan never takes a colour of its own; the legend's key, the tooltip's swatch and the line key draw the same style; the style is never the only cue: the series' name ("Presupuesto ventas", "Presupuesto resultado") is in the legend, the tooltip, the band's name and the table | One y-axis in GTQ, its ticks round amounts chosen from the integer cents, compact on the axis (`formatAxisMoney`, "mil" and "M") and in full elsewhere (`formatAmount`); the zero line `border-strong`, the axis spanning below zero when a value is negative; gridlines hairline `border`; columns at most 24 px wide, 4 px rounded at the data end and square at the baseline, a 2 px gap between grouped columns; the line 2 px with points of 8 px ringed in the surface colour; no number on every column (the tooltip and the table carry them). **Tooltip** on hover and on keyboard focus, its own element on `tooltip-bg` / `tooltip-text` (no `bba-tooltip` exists yet): the category, then each series' value (leading, by weight) and name with a line key or a ringed swatch, a negative as "-Q 1,234.00"; the hit area is the whole category band. **Keyboard:** one tab stop on the plot; Left and Right move between categories, Home and End to the ends, Escape hides the tooltip; the focused band has the `focus-ring`. **"Ver tabla"**: a `bba-button` `text` `sm` in the chart's own top row, beside the caption, swaps the plot for a `bba-table` of the same figures (formatted text in `.num` cells, the "Total" row in the `tfoot`), "Ver gráfica" swaps back. **States:** loading and errors are the card's (`bba-spinner`, `bba-error-state` with retry); the chart's own empty state (`bba-empty-state`, `emptyTitle`) when every value is 0 or there is no category; a refetch is the card's or the page's to show, and nothing is dimmed (no opacity token). **Both themes** from the tokens; **print**: on the light theme with its page, redrawn at 680 px and kept whole on one sheet, the toggle and the tooltip `.no-print`. A legend (swatch or line key with the series' name) for two series or more, none for one. The geometry and each stage's choices: the row in "Built", above | Plain SVG (`viewBox`, scaled to the card's width; the height includes the axis band, so the card never scrolls), Angular signals; no library | The prototype's `div` column pairs (`corrPanelDireccion` L4480, the dead `svgBars` L2626) |
| `bba-bar-chart` | Inputs: `rows` (each `{ label, value: integer cents, note?: text at the bar's end, e.g. the share "80.0 %" }`), `variant`, `color` (a chart token, `ranked`), `order` (`value`, the highest first and ties in the given order, or `given`), `caption`, `accessibleName` (required), `tableHeadings`, `format` and `emptyTitle`; no outputs. Variants: `ranked` (one colour, largest first, the parts of a whole or a ranking: "Ingresos por región"), `diverging` (`chart-positive` above 0 and `chart-negative` below, ranked from the highest to the lowest: "Resultado por dimensión") | Horizontal bars 20 px thick in rows 32 px apart, 4 px rounded at the end away from zero, from a zero line in `border-strong` that lies where the values put it (the bars' left edge when none is negative, not the middle); the row's name on the left in `text-primary`, cut with a CSS ellipsis (the whole name in the tooltip, the band's name and the table); the figure (the `note`, else the value with its sign) always outside the bar's end in `text-secondary`, giving way when the bars would get under 96 px; a row at 0 draws no bar and still shows its name and "Q 0.00"; the height grows with the rows (no inner scroll; tens of rows at most). The sign is text ("-Q …") as well as side and colour. **Tooltip, keyboard, "Ver tabla" (no total row), states, themes and print** as `bba-column-chart`, with Up and Down moving between rows. The geometry and the choices: the row in "Built", above | Plain SVG, no library | The prototype's `div` bars (Rentabilidad por Cliente `rbView` L4800, deferred) and the tables-only results by region and by line (L4076, L4081, L4092) |

## Feedback and overlays

| Component | Notes | Wraps | Replaces |
|---|---|---|---|
| `bba-dialog` (via `dialogSize`) | sizes sm / md / lg / xl; a task needing more than xl is a page. Focus trap, Escape, focus returns to the trigger, `aria-modal`. Actions right-aligned: text Cancel, filled confirm (`dialogs.md`) | `MatDialog` | `#velo .modal` (620 to 1500px), `confirm()` |
| `ConfirmDialogService` | destructive confirm names the verb and the count, `tone: warn`, explains the consequence, runs the action (`destructive-actions.md`) | `MatDialog` | `confirm()`, `prompt()` |
| `leaveGuard` with `PageLeave` | a route's `canDeactivate` for a page with unsaved work (`@bba/ui/leave-guard`, built 2026-12-24); the page hands `PageLeave` (`@bba/core`) its state, `free`, `open` (the question's texts) or `busy` (a message), and the same state drives the browser's prompt, "Cerrar sesión" and "Cambiar empresa" (`patterns.md`, "Leaving with unsaved work") | `CanDeactivate`, `ConfirmDialogService`, `ToastService`, `beforeunload` | V344's `confirm()` on its menu and sign-out |
| `bba-drawer` | slide-over for detail or edit, from the right, same a11y as the dialog. Built as `drawerSize(width)` (`dialog.ts`) over `MatDialog`: a full-height pane `bba-drawer` pinned right, square-cornered at xs, slides in with `motion-slow`; the content is the screen's own component (title, scrolling body, a close icon button) | `MatDialog` | detail panels |
| `bba-filter-rail` | toggle buttons (`aria-pressed`) with stored counts, filters the tree or list by family. This is what the prototype calls "cajones laterales" | | `#a41Side`, `.coa22-drawer` |
| `ToastService` / `bba-toast` | success 5 s, errors 8 s, with Close; important information is never only in a toast; one sentence, past tense | `MatSnackBar` | `alert()` for success |
| `bba-banner` | inline, tone, optional action, `role="status"` or `alert`; the `412` conflict notice, period warnings | | `.aviso`, `.rbac27-banner`, `.bt-warnbox` |
| `bba-popover` | non-modal anchored panel; not built on its own: `bba-info-tip` is its only use | CDK Overlay | ad hoc dropdowns |
| `bba-info-tip` | An ⓘ icon button (`icon: info`, `--icon-md`, 24 px target, `text-secondary`) that opens a click / focus popover. Inputs: `text` (a translation key, required), `params`, `topic` (an already translated name of what it explains: the button's accessible name is "Más información: {topic}", else "Más información"). Opens on click, Enter or Space; closes on Escape (focus returns to the button), a click outside or when focus leaves the button and the panel; touch works as a click. The panel is a CDK overlay on `tooltip-bg` / `tooltip-text` (a verified pair), caption size, at most 20 rem, `role="status"` so a reader announces it when it opens, `aria-expanded` and `aria-controls` on the button. Text only (no links or lists); a longer explanation is a section on the page. | CDK Overlay | `title=`, `matTooltip`, the unbuilt `bba-tooltip`, 28 ad hoc info icons |
| `bba-reason` | A short line saying why an action is disabled or blocked (`states.md`, "Disabled with a reason"). Inputs: `text` (a translation key, or null: renders nothing), `params`, `tone` `default` or `warning`. An `info` (`warning`: `warning`) icon, `aria-hidden`, then the text in `text-secondary` (`warning`: `text-primary` beside the icon in `warning`) at the small size; `role="status"` only when the text changes while it is shown. In a dialog's action row it takes the free space at the start (`margin-inline-end: auto`) and wraps above the buttons on a phone. | | `title=` on a disabled button, the unbuilt `bba-tooltip` |

**`bba-month-input` (2026-12-22, PAY-20).** A month is chosen, never typed: previous and next arrows around a month select and a year select, the model the ISO month `YYYY-MM` (`''` while it is half chosen), `min` / `max` bounding the years and the arrows, `required`, `infoTip`, `hint`. It shows in a table as `MM/AAAA` (`formatYearMonth`) and in a title or a sentence as "diciembre 2026" (`monthName`), never as ISO.

**`bba-row-menu` (2026-12-22, INVENTORY-11, AUTH-07).** The actions of one list row behind a `more_vert` icon (its `aria-label` names the row): `items` of `{ id, label, icon?, tone?, disabled?, route? }`, each a button that answers `selected` with its id or, with `route`, a link; `tone: 'warn'` reads in the danger colour. For two or more actions in a row that would double its height, or the destructive one that should not stand beside the common one. A single safe action stays a visible button; a red button beside "Editar" on every row is what it replaces.

## Help (UX-1)

Two rules, no hover tooltip: **why** an action is unavailable is a visible `bba-reason` line (`states.md`); **what** a field, a computed figure or a term of art means is a `bba-info-tip` (the "Feedback and overlays" table). Where an ⓘ goes: after the label text of a section, a KPI tile, a column header or a status tag (inline, `margin-inline-start: space-1`); at a field's end through `[infoTip]` of `bba-field` / `bba-money-input`, or beside the field in a `.form-row` for the other controls (never inside a `mat-label`, which takes no pointer events). A figure that is computed (a balance, a difference, a total) names its formula in its ⓘ ("Saldo inicial + ingresos − egresos"). The tip's text is a translation key in the screen's own namespace, one to three sentences, never a permission code or a rule id (UX-6). A status the user may not understand ("Preliminar", "Sano", "Simulado", "Por confirmar") has its ⓘ next to its `bba-status-tag`, not inside it.

## Events (UX-6)

`@bba/widgets` (`web/projects/widgets/src/lib/events/`) is the one place that turns an audit or history event into Spanish: a history, a bitácora, an event detail or a "who did what" row never shows a raw action code, an id, cents, an ISO date, a constant or a payload dump. The areas feed it the event; they keep no label map of their own.

- **`EventFormatter`** (injectable, wraps `TranslateService`; the pure functions below take an `EventTranslator` so they are tested without a browser):
  - `label(action, context?)`: the action's Spanish name; an action the catalogue lacks answers `{ text: <the raw code>, known: false }` and **never goes through `translate`** (a raw-code fallback calls no translation).
  - `describe({ action, payload }, options?)`: `{ label, known, rows }`, each row `{ field, label, value, known }` (the field's Spanish name and its value formatted by the field's kind).
  - `change(before, after, options?)`: the rows of "Campo, Antes, Después" with both sides formatted, a key equal on both sides left out.
  - `format(field, value, options?)`: one value, or `null` when it must not be shown.
- **Options:** `context` (a screen's own wording, "loan" for the association's request history: `widgets.event.context.<context>.<code>` wins over `widgets.event.action.<code>`), `people` (`(id) => name | null`: a person's id shown as the name the response or the payload has; the payload's own `<field>Name`, `<field>Label` or the same key without `Id` is tried first), `unknownFields` (`'omit'` by default: a field the catalogue does not name is left out; `'raw'` for the audit log, which is the record of everything and shows it as stored, still without ids or dumps).
- **Value kinds** (the catalogue's `EVENT_FIELDS` names each field's): `money` (integer cents, `Q 1,234.56`), `quantity` (thousandths), `date` (`DD/MM/YYYY`), `instant` (`DD/MM/YYYY HH:mm`), `percent` (basis points as `8.50 %`), `boolean` (Sí / No), `enum` (the label `widgets.event.enum.<group>.<VALUE>`; an unlabelled value shows as stored, raw, no translate), `count` (an array as "3 elementos"), `person`, `text`, `hidden` (never shown: identifiers, hashes, internal keys). A value shaped like a UUID is never shown (it is a person only if `people` resolves it, else the row is left out); an object is never printed.
- **Catalogue:** `widgets.event.action.*` (one key per audit action code), `widgets.event.context.<ctx>.*`, `widgets.event.field.*`, `widgets.event.enum.<group>.*` in `widgets/i18n/es.json`. A slice that adds an audit action adds its label there and, if its payload has a new field, the field's kind in `EVENT_FIELDS`; `describe.spec.ts` of the audit area and the formatter's own spec fail when a code of the audit's `ACTIONS` has no label.
- **Migrated so far:** the audit log's event dialog and the association's three histories (the loan request's, the Junta's bitácora and the lot page's). The others move onto it with their areas.

## Loading, empty, error

| Component | Notes | Replaces |
|---|---|---|
| `bba-spinner` | content area, `role="status"`, `compact` | none existed |
| `bba-skeleton` | table rows, cards, KPI tiles; the first-load state of lists | none |
| `bba-progress` | indeterminate at the top of a reloading table; determinate for uploads and polled jobs (batch billing, SAT import) | none |
| button `[loading]` | see actions | none |
| `bba-empty-state` | `variant="filtered"` when filters are active; one primary action; `role="status"` | `.vacio` and ~10 copies |
| `bba-error-state` | message from the error code, `traceId` shown, retry unless forbidden | `alert()` |

## Tables and lists

| Component | Notes | Wraps | Replaces |
|---|---|---|---|
| `bba-table` | optional `[stickyFirstColumn]` (the first `th` / `td` of every row stays at the start edge on an opaque `bg-surface` with a hairline, so a document number or a name stays in view while the figures scroll), and an edge cue: a soft shadow along the side that has more to scroll, set by the table's own scroll position and width, never by the screen (UX audit theme 8); sticky header, **server-side sort** on whitelisted columns (default sort from the API, `aria-sort`), pagination (`hasNext` or total), row selection with bulk actions, totals row (`tfoot`), column alignment (amounts right), compact density, `data-label` for the small-screen card form, `.table-scroll` variant for reports | `MatTable`, `MatSort`, `MatPaginator` | ~35 table classes, ~12 sticky-header rules |
| `bba-tree-table` | chart of accounts: expand/collapse, level indent, arrow-key navigation (`role="tree"`), selected node, posting vs grouping icon, code in mono | CDK Tree | `.a43-node`, `.coa22-row` |
| `bba-filters-bar` | above the table surface; search first, then selects, Clear filters when active, actions right; applied filters shown as removable tags | | per-screen filter rows |

## Navigation

| Component | Notes | Wraps | Replaces |
|---|---|---|---|
| `bba-sidenav` | the rail's group headers and the side panel they open (ADR-0028: a non-modal disclosure, drill-in below md), with search, permission-filtered, one active entry (`aria-current`), the group of the page marked (`data-current`); the tenant's company name in the brand card | `MatSidenav` | three generations (`construirMenu`, `.v6-module`, `.v17-group`) |
| `bba-topbar` | menu button below md, user menu, theme switch, open period, sign out (destructive, confirms) | `MatToolbar` | `.rail-pie`, hidden `.bba16-topbar` |
| `bba-tabs` | one style; the active state is the same everywhere; lazy content | `MatTabs` | 9 tab implementations |
| `bba-stepper` | read-only progress for approval plans (capture, review, approve) with who/when | | ~14 stepper classes |
| `bba-wizard` | linear multi-step form, save-and-continue, review step before the primary action | `MatStepper` | decorative steppers |

## Icons

One set: Material Symbols Outlined, weight 400, `FILL=1` only on the active navigation item, self-hosted subset listed in `web/projects/web/src/index.html` and fetched into `web/projects/ui/fonts/` by `npm run icons:fetch` (a name not in the subset renders as text; the audit checks it). Sizes `--icon-sm|md|lg|xl|2xl` (16/20/24/48/64); set `font-size`, `width` and `height` together. Colour: inherit from the text; `text-muted` for decorative glyphs; a status colour for status icons; never `accent` on an icon.

| Meaning | Icon | | Meaning | Icon |
|---|---|---|---|---|
| Add | `add` | | Post (contabilizar) | `task_alt` |
| Edit | `edit` | | Approve | `check_circle` |
| Void (anular) | `block` | | Reject | `cancel` |
| Delete a draft | `delete` | | Close period | `lock` |
| More | `more_vert` | | Reopen period | `lock_open` |
| Back | `arrow_back` | | Print | `print` |
| Close | `close` | | Export | `download` |
| Search | `search` | | Import / upload | `upload` |
| Clear filters | `filter_alt_off` | | Attachment | `attach_file` |
| Photo (none yet, add or change) | `image` | | Remove a photo | `hide_image` |
| Refresh | `refresh` | | Journal / entries | `receipt_long` |
| Success | `check_circle` | | Chart of accounts | `account_tree` |
| Warning | `warning` | | Supplier / partner | `storefront` |
| Error | `error` | | Bank / treasury | `account_balance` |
| Info | `info` | | Empty | `inbox` |
| No results | `search_off` | | Theme | `dark_mode` / `light_mode` |
| Home | `home` | | Menu (below md) | `menu` |
| Sign out | `logout` | | Company | `domain` |
| Collapsed / expanded tree row | `chevron_right` / `expand_more` | | Expand all / collapse all | `unfold_more` / `unfold_less` |
| Grouping account | `folder` | | Posting account | `description` |
| Trial balance | `balance` | | Journal book | `menu_book` |
| General ledger, a list | `list_alt` | | Income statement | `trending_up` |
| Balance sheet | `data_table` | | Equity | `savings` |
| Bank movements | `payments` | | Purchase orders | `shopping_cart` |
| Submit for review | `send` | | Review (revisar) | `fact_check` |
| Authorise (autorizar) | `verified` | | Waiting step (stepper) | `schedule` |
| Supplier invoices, record an invoice | `receipt` | | Payables (cuentas por pagar); receivables (cuentas por cobrar) | `request_quote` |
| Supplier payments, pay (pagar); receipts, collect (cobrar) | `paid` | | Approve a payment | `check_circle` |
| Customers (clientes) | `badge` | | Sale invoices, invoice a customer (facturar) | `sell` |
| Sales book (libro de ventas) | `library_books` | | Cash desk (caja), open a cash session | `point_of_sale` |
| Point of sale counter (punto de venta) | `shopping_basket` | | Cash sessions (sesiones de caja) | `work_history` |
| Deposit cash to a bank | `account_balance` | | Close a cash session (arqueo) | `lock` |
| Bank reconciliation (conciliación bancaria) | `rule` | | Card settlements (liquidaciones de tarjetas) | `credit_card` |
| Import a bank statement | `upload` | | Match (conciliar), confirm a suggestion | `link` |
| Remove a match (desconciliar) | `link_off` | | Suggest matches (sugerencias) | `lightbulb` |
| Discard statement lines (descartar) | `playlist_remove` | | Close a month's reconciliation; reopen it | `lock`; `lock_open` |
| Correct a cash deposit (corregir depósito; also from a statement line, 10a-2) | `edit` (on the session's page); `point_of_sale` (on a statement line, beside the other documents recorded from it) | | Record a returned cheque (cheque devuelto, 10a-2) | `undo` |
| Board view (junta directiva, 11a-2) | `groups` | | Control centre (centro de control, 11a-2) | `monitor_heart` |
| Fixed assets (activos fijos, 19a) | `domain` | | Assets by location (existencias por ubicación, 19a) | `warehouse` |
| Depreciation (depreciación, a month's run, 19a stage 4) | `event` | | Complete a pending asset (completar, 19a stage 2) | `task_alt` |

## Specialised

| Component | Notes |
|---|---|
| Print layout (books, statements, invoices) | Light theme, `@page` size per document, folio and "Página x / y" header, repeating table header, no UI chrome. One print stylesheet, not a pop-up window per screen. **Built** (`web/projects/ui/src/styles/_print.scss`): letter portrait, "Página x / y" in the bottom margin, the shell's menu and top bar hidden, tables without their scroll box and with the header on every sheet; `.no-print` on anything that is only a control (filters, buttons), `.print-only` on the document's heading (company, report, range); `ThemeService` paints the light tokens between `beforeprint` and `afterprint`, so paper is light whatever the theme. The reports' heading and the two actions are `bba-report-header` in the `reporting` area; a per-document `@page` size waits for the first document that is not letter portrait |
| Sign-in | tenant-neutral, form with the field wrapper, error code translated, lockout and MFA states from ADR-0006 follow-ups (`patterns.md`) |
| Workspace layout (`bba-workspace`) | the three-zone layout reused by chart of accounts and dimensions: record card, main tree/list, filter rail; optional "focus mode" that hides the side navigation instead of a fullscreen takeover |
