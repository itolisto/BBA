BBA CORE is a multi-tenant cloud ERP for Guatemalan companies: accounting, partners, purchasing, sales and electronic invoicing (FEL), treasury, inventory, assets and payroll, with SAT and Banguat integrations. Its users are accountants, buyers, treasurers and approvers who spend the day in dense tables of amounts. The interface is in Spanish (es-GT), amounts are in quetzales, dates read `DD/MM/YYYY`.

The look is the shell of the prototype V136 (ADR-0020, 2026-12-07): a navy-gradient rail on a pale-blue page, white cards with 18 px corners and a soft shadow, one action blue (a gradient on the primary button), navy table headers, fully rounded status pills, Arial 15 px, and a blue hero on the home page only. Debit is blue and credit red on amounts, with four status colours and their tints. Light and dark are both first-class; print stays light. The prototype's fullscreen module takeovers, its orange, the browser `alert()`/`confirm()` feedback and the fourteen button families were not ported.

## Voice

- Spanish, sentence case, concrete verbs: "Guardar cambios", "Anular partida", "Cerrar período". Never "OK", "Sí" or "Confirmar" on a destructive button.
- Domain words as the accountant says them: partida, póliza, debe/haber, cuadra/descuadra, período, proveedor, NIT, DTE. One Spanish word per idea.
- An error says what went wrong and what to do next; it never shows a bare code. A success message is one sentence in the past tense.
- No exclamation marks, no emoji, no marketing superlatives.

## Using this system

- Set every colour from a token; text is `text-primary` or `text-secondary`, action-coloured text is `accent-text` (never `accent` on a light surface), `text-muted` only on icons, placeholders and disabled controls. Each colour token's note names where it is used; every text-on-surface pair below is proven at 4.5:1 in both themes.
- Set type with the text styles (`body` is the default; `caption` the floor; `display` only for a KPI value or a page title). Amounts are tabular, right-aligned and never wrap.
- Space with the `space-*` steps (4 px base), shape with the role radii (`radius-control`, `radius-button`, `radius-card`, `radius-dialog`, `radius-hero`) and `radius-full` for pills. Elevate only what floats.
- The action blue means "do this, here, chosen": the primary button, a link, the active menu item's dot, a selected row. A status colour means the state of a thing and always comes with its word. Debit blue and credit red appear only on amounts in accounting views.

## Foundations

Source of truth for every value: `tokens.json`. This file explains what each token is for and the rules for using it; it does not repeat the values. A token change goes through `tokens.json` first, then `python3 -I .claude/skills/design-system/scripts/contrast-check.py` must pass and the inventory at the end of this file is regenerated (`--inventory`).

Status: since ADR-0020 (2026-12-07) the light values are measured on the rendered look of the prototype V136's shell (each token's `prototype` field names the element); the dark values are ours (V136 has no dark mode). Before it, they came from the prototype's original paper/navy/gold base block (ADR-0008). Since ADR-0024 (2026-12-08, Accepted) the splash, the rail's footer and the navy workspace are measured on the rendered V231 (their `prototype` fields say "V231"); V231 has no dark mode either.

### Theming

- `body.light-theme` / `body.dark-theme`, set at startup by a `ThemeService` (first visit follows `prefers-color-scheme`, then the user's choice is remembered), so every page including login has tokens. Without the body class every colour token is undefined: the service is provided in `app.config.ts`, never per feature.
- Light and dark define exactly the same token names (the script fails if they differ).
- Angular Material reads its own `--mat-sys-*` colours from a Material 3 theme generated from the brand colours (`ng generate @angular/material:theme-color --primary-color=<brand> --neutral-color=<text-muted> --error-color=<danger> --is-scss --directory=projects/ui/src/styles/`, run in `web/`), scoped under the two body classes in `web/projects/ui/src/styles/_material.scss`. Regenerate it when `brand`, `text-muted` or `danger` change. Features never use `--mat-sys-*`; Material components are re-skinned once through `mat.*-overrides` token APIs that read our tokens.
- Print uses the light theme (`patterns.md`, "Print").
- CSS variables are generated from `tokens.json` and named as the inventory below lists them; they are never edited by hand and no other variable names exist. The generated files are `web/projects/ui/src/styles/_tokens.scss` and, since 2026-12-08, `_breakpoint-values.scss`, the breakpoint map alone, which the bp mixins load so a component stylesheet no longer carries a copy of every token (`python3 -I .claude/skills/design-system/scripts/export-css.py`; `--check` fails when either is stale).

### Colour roles

| Role tokens | Use |
|---|---|
| `bg-page`, `bg-surface`, `bg-sunken`, `bg-selected` | Page, cards/dialogs/menus/table surface, table header and row hover, selected row |
| `text-primary`, `text-secondary` | Body and headings; labels and supporting text (both AA on every `bg-*`) |
| `text-muted` | Icons, placeholders, disabled text. Fails 4.5:1: never body text |
| `border`, `border-strong` | Hairlines and card outlines (decorative) |
| `border-control` | Boundary of inputs, selects, checkboxes, buttons (3:1) |
| `brand`, `on-brand` | The navy of titles and chrome (page and card titles in light; a light blue in dark) |
| `accent`, `accent-top`, `on-accent` | The action blue: the primary button is a gradient from `accent-top` to `accent` with `on-accent` text; selected marks and the focus ring |
| `accent-light` | The light blue of small marks on the navy: the dot of the active navigation item |
| `accent-text` | Action-blue **text** and links (AA); never `accent` for small text |
| `debit`, `credit` | Amount columns and totals in accounting views |
| `success`, `danger`, `warning`, `info` (+ `-bg` tint) | Status text/icons/borders, and their tinted backgrounds. `on-solid` is the text on a filled status colour |
| `focus-ring`, `focus-ring-on-dark` | The one focus indicator (light surfaces; navigation) |
| `nav-bg`, `nav-bg-end` | The rail's background: a vertical gradient from `nav-bg` to `nav-bg-end` |
| `nav-text`, `nav-text-muted`, `nav-hover-bg`, `nav-head-open-bg` | Rail links, group labels and chevrons, the hovered group, the open group (ADR-0028) |
| `nav-panel-bg`, `nav-panel-head-bg`, `nav-panel-hover-bg`, `nav-panel-heading`, `nav-panel-border`, `nav-panel-divider` | The side panel (ADR-0028): its surface, its header band, an entry on hover and the current one, the search and budget headings, and its decorative edge and hairline. Darker than the rail in dark mode so the panel reads as a layer |
| `nav-active-bg`, `nav-active-bg-end`, `nav-active-text` | The active link: a horizontal gradient and its text |
| `table-head-bg`, `table-head-text` | The header row of a data table (navy, white text) |
| `hero-start`, `hero-mid`, `hero-end`, `on-hero` | The home page's hero gradient (the three stops) and the text on it; the only hero |
| `tooltip-bg`, `tooltip-text` | Inverted tooltip |
| `nav-footer-bg`, `nav-footer-text`, `nav-footer-border`, `nav-footer-control`, `nav-footer-hover` | The rail's navy footer (ADR-0024): its background, the name, profile and button label, the hairline above it, the outlined button's boundary, the button's hover |
| `ws-header-bg`, `on-ws-header`, `ws-header-control`, `ws-danger` | **Navy workspace** (ADR-0024, "Navy workspace" below): the flat page header, the title bands of cards and dialogs, their text, an outlined button's boundary on them, and a warn button's label and outline on the header (`ws-danger`) |
| `ws-action`, `on-ws-action` | The navy workspace's main action (orange, always with the dark `on-ws-action` text; white on it fails) and the 3 px rule under a board's header. Never a status, never a chart colour, never outside the navy workspace |
| `ws-accent`, `on-ws-accent`, `ws-selected-bg` | The navy workspace's accent (re-mapped there onto `accent`, `on-accent`, `accent-text`; navy in light, a light blue in dark): the active tab, the chosen marks, links and text buttons, a dialog's confirm; and a chosen row (re-mapped onto `bg-selected`) |
| `ws-page-bg`, `ws-border`, `ws-table-head-bg` | The navy workspace's page, its decorative hairlines, its table head (sentence case) |
| `splash-bg-1` … `splash-bg-4`, `splash-text`, `splash-text-muted`, `splash-accent`, `splash-dots` | The splash only (the landing): the radial stops, the title, the subtitle, the signature's and the rule's amber marks, the dotted grid. The same in both themes: the splash is dark by design |
| `chart-series-1`, `chart-series-2`, `chart-positive`, `chart-negative`, `chart-seq-1` … `chart-seq-5` | Data marks of `bba-column-chart` and `bba-bar-chart` only ("Chart colours", below); never text, never a status |

Meaning: success = completed, paid, active, approved, balanced (*cuadra*); warning = pending, due, needs attention; danger = failed, rejected, unbalanced (*descuadra*), destructive; info = in progress, automatic. Always pair colour with text or an icon (`accessibility.md`).

#### One colour, one meaning

- **The action blue (`accent*`) = "do this / here / chosen":** the primary button, a link, the active navigation item's dot, the selected row or tree node (`bg-selected` plus a cue that is not colour), the focus ring. Never a status. (Gold held this meaning before ADR-0020.)
- **Status colour = the state of a thing**, through `bba-status-tag` in tables and lists; on a card that already carries a colour the state is written in words.
- **Debit/credit colour = the side of an amount**, only in accounting views (`bba-amount`); a plain total is `text-primary`.
- **A card has one background.** Never a tinted card plus a status tag plus a filled button.

#### Rules

- No hex, `rgb()` or named colours in feature styles (only `transparent`); no `var(--token, #fallback)`; for a tint of an arbitrary token use `color-mix(in srgb, var(--token) 12%, transparent)`.
- Contrast is proven by the script, not by eye: every pair in `tokens.json` `pairs` is checked in both themes on every run; `--report` prints the ratios. A new text-on-surface combination is added to `pairs` before it is used.
- Never a left colour edge on a card, row or menu item: the active item is marked by the `nav-active-bg` gradient and its dot, a selection by `bg-selected`.

#### Chart colours

Added 2026-12-01 with slice 11b (ADR-0008, amendment of 2026-12-01). Charts follow the `dataviz` method: the form first, then each colour by its job. The action blue (`accent`; gold before ADR-0020), the status colours and debit/credit already have one meaning each and are never a series. The values are steps of the `dataviz` skill's documented palette (its `references/palette.md`), chosen for BBA's card surface (`bg-surface`, where every chart sits) and validated there.

| Token | Job | Used for |
|---|---|---|
| `chart-series-1` (aqua) | categorical | Net sales and income: the columns of "Ventas y resultado por mes" and "Comparación de años", the bars of "Ingresos por región" (one colour for every bar: the regions are not ordered) |
| `chart-series-2` (blue) | categorical | The result: the line over the monthly columns, the second column of each year |
| `chart-positive` (blue), `chart-negative` (red) | diverging | The two arms of a diverging bar chart (the result by dimension): above zero and below it. The neutral midpoint is the zero line in `border-strong`. A loss is red (ADR-0024, on every chart: the orange became the navy workspace's action); it is not `danger` (a different value), and the bar always carries its signed amount, so its red never stands alone |
| `chart-seq-1` … `chart-seq-5` (one blue) | ordinal | Ordered categories, one step each in order: the aging buckets, Corriente (`seq-1`) to Más de 90 (`seq-5`). The anchor flips in dark: `seq-1` is the step nearest the surface in both themes |

Chart chrome reuses tokens: gridlines `border` (hairline), the axis and the zero line `border-strong`, tick labels and value labels `text-secondary`, a legend's or the tooltip's text `text-primary` and `text-secondary`, the tooltip `tooltip-bg` and `tooltip-text`, a focused mark `focus-ring`. Text never wears a chart colour: a series is named by a swatch or a line key beside its text. A chart colour is never the only way to read a value: the legend (two series or more), the labels, the tooltip and "Ver tabla" carry it (`accessibility.md`, "Charts").

**Validated 2026-12-01** with the `dataviz` skill's `scripts/validate_palette.js` against `bg-surface` (light `#FFFFFF`, dark `#111F36`); the three categorical and diverging hues as one set with `--pairs all`, since they appear across the same pages; every check passes, no WARN:

| Run | Light (`#FFFFFF`) | Dark (`#111F36`) |
|---|---|---|
| `series-1`, `series-2`, `negative`, `--pairs all` | band, chroma PASS; CVD worst 8.4 (protan, orange↔aqua); normal-vision worst 21.6 (blue↔aqua); contrast all ≥ 3:1 | band, chroma PASS; CVD worst 9.4 (deutan, orange↔aqua); normal-vision worst 20.9; contrast all ≥ 3:1 |
| `series-1`, `series-2` (adjacent) | CVD 20.6, normal 21.6, all PASS | CVD 19.6, normal 20.9, all PASS |
| `positive`, `negative` (adjacent) | CVD 24.7, normal 33.6, all PASS | CVD 26.8, normal 31.8, all PASS |
| `seq-1` … `seq-5`, `--ordinal` | monotone, every ΔL ≥ 0.06, light end 2.11:1, hue spread 3°: PASS | monotone, every ΔL ≥ 0.06, light end 2.04:1, hue spread 3°: PASS |

Their distance from the colours that keep another meaning (normal-vision ΔE, the validator's measure), as measured on 2026-12-01: aqua is 15.4 / 16.2 from `success`; blue is 13.1 / 16.0 from `debit` and 14.8 / 16.6 from `info`; orange is 19.6 / 13.9 from `danger` (light / dark). The pairs under 15 never share a meaning on a screen: debit and credit are drawn only in accounting views, which have no chart; a status always carries its word (`bba-status-tag`). **After ADR-0020 (2026-12-07):** the surfaces the colours were validated on are unchanged, so the table above still holds; the distances from `accent` in that measurement were taken against gold and no longer apply. The action blue (`#0756DA`) is now close to the chart blues (`#2A78D6`, `seq-3`): it was **not re-measured** (the validator was not available on 2026-12-07; re-run it with `accent` as a fourth colour before the charts are next changed). It is a button, a link, a mark or a focus ring, never a data mark, and a chart's blue never sits on a button, so the two do not share a screen role. `contrast-check.py` holds each chart colour's pair on `bg-surface`: 3:1 for the series and the diverging arms (WCAG 1.4.11), 2:1 for the ordinal steps (the `dataviz` light-end floor; each value is also in the tooltip and the table view, and the agings' in their tiles).

**Re-validated 2026-12-08** for ADR-0024's red (`chart-negative` light `#B8433B`, dark `#E5675F`), with the same script and surfaces: light `series-1`, `series-2`, `negative` with `--pairs all`: every check PASS (CVD worst 8.4, deutan, red↔aqua; normal-vision worst 21.6); `positive`, `negative` adjacent: CVD 24.1, normal 29.0. Dark: band, chroma, normal-vision (20.9) and contrast PASS; CVD **WARN 6.7** (protan, red↔aqua, the best of the reds tried that stay red and reach 3:1), legal with secondary encoding: the red and the aqua never share a chart (the red is only a diverging arm, beside the blue: CVD 20.3, normal 29.4), and every bar is labelled with its amount. The red sits near `danger` (normal-vision ΔE 6.3 light, 8.4 dark) and `credit` (9.4 light): asked for by the user ("a loss in red"), and the same reading as a loss written in `danger` in a report's row; a status always carries its word and debit/credit appear only in accounting views, which have no chart. The orange's distances above no longer apply.

### Typography

- One body family, Arial, a system font (user decision 2026-12-07, ADR-0020; Inter, self-hosted, before): `font-family.body`. Monospace (`font-family.mono`) only for account codes, NIT, document numbers and similar identifiers.
- **Display** (ADR-0024, amended by ADR-0028): Open Sans 800, self-hosted as one Latin-subset woff2 (`web/projects/ui/fonts/`, its licence beside it), `font-family.display` with `font-weight.extrabold` and `letter-spacing.display`, **only** for the splash's signature (`font-size.splash-signature`, `letter-spacing.splash`) and the entry screen's wordmark (ADR-0020 amendment, 2026-12-19). The rail's group titles are Arial 700 at `font-size.rail-title` (a fixed 13 px, ADR-0028 option 6); the side panel uses `font-size.nav-panel-title` (21), `nav-panel-entry` (14) and `nav-heading` (11, uppercase with `letter-spacing.nav-heading`), all Arial. Nothing else uses the display face (the entry's wordmark is set at `font-size.heading`); the face has no other weight.
- Eight sizes, no others: caption, small, table (a data table's cells), body (the default, 15 px), subheading, heading, title (the page's `h1`, 27 px), display. Arial has regular and bold only: the weights `medium` (400) and `semibold` (700) exist so features name an intent, and nothing relies on a weight the face lacks; 700 for emphasis. Line heights 1.5 body, 1.3 headings, 1.2 tight (display, KPI values).
- Use the `bba-text` component (`variant`) or the matching class; features never set font sizes or families.
- Overline (field group labels, table group headers): caption size, 600, uppercase, `letter-spacing.overline`.
- **Amounts:** `font-variant-numeric: tabular-nums`, right-aligned, never wrapped. One `formatMoney`/`formatQuantity` utility (es-GT, from integer cents and thousandths, ADR-0005) replaces the prototype's ~20 formatters. The sign is shown as text (a minus), never by colour alone.
- Truncate single-line values with ellipsis only where the whole value is shown elsewhere on the page (a detail, a dialog); the full value is never only in a tooltip (UX-1). Long free values (an email, a description) wrap with `overflow-wrap: anywhere` instead.
- *Open question:* the scale is in `px`; whether to move to `rem` with a user text-size setting is decided on the artifact.

### Spacing, shape, elevation

- Spacing: 4 px base, steps in `space`; no 7, 9, 11, 13, 15. Page content padding and side-navigation widths come from `layout`.
- Radius (ADR-0020, rounded like V136's shell): `button` for buttons, `control` for inputs and selects, `card` for cards and KPI tiles, `dialog` for dialogs, `hero` for the home hero, `nav` for rail items, `full` for pills. `sm`, `md` and `lg` stay for small marks (a checkbox, a tag, a table wrapper) until a component moves to a role radius. In the navy workspace (ADR-0024) `ws` (6 px) is the buttons' and controls' radius and `lg` (8 px) the cards' and dialogs'; the class re-maps the role radii, features never pick them.
- Elevation: `sm` (table surface), `md` (drawers), `lg` (menus, popovers), `xl` (dialogs), and the V136 shadows: `card` (cards and KPI tiles at rest), `button` (the primary button), `hero`, `dialog`. Elevate with `bg-surface` plus a shadow; do not rely on borders alone in dark. A card at rest has a hairline (`border`) and the `card` shadow. The navy workspace has **no shadows** on cards and buttons; its dialogs use `ws-dialog`.

### Navy workspace

ADR-0024 (1i): the screens V231 restyled (the boards, Cuentas por cobrar, the suppliers, the third parties, the stock adjustments) wear a second style. It is one class, `navy-workspace`, on a page's root element (or a dialog's pane: `dialogSize(size, { look: 'navy' })`), never a per-feature restyle. The class (global styles, `_base.scss`; a dialog's pane gets `navy-dialog`) re-maps tokens for everything inside it: `bg-page` → `ws-page-bg` (pages only), `border` → `ws-border`, `table-head-bg` → `ws-table-head-bg`, `radius-card` and `radius-dialog` → `lg`, `radius-button` → `ws`, `radius-control` → `ws-control` (11 px; the boards' frame squares it to `ws`, as V231's boards), `control-height` → `ws-control-height` (36 px), `shadow-card` and `shadow-button` → none, `shadow-dialog` → `ws-dialog`, and (stage 5b, the user's "match V231", 2026-12-08) the accent: `accent`, `accent-top`, `accent-text` → `ws-accent`, `on-accent` → `on-ws-accent`, `bg-selected` → `ws-selected-bg` (V231's workspace has no blue: its tabs, confirm and chosen items are navy; in dark a light blue, as the navy vanishes on the dark surface). Material's overrides are declared on `<body>` and a custom property's `var()` resolves where it is declared, so `_material.scss` emits the overrides again inside both classes (a field's vertical padding is what 36 px leaves its text line, and a select's line and arrow box are set to that text line, not Material's 24 px, so a select measures 36 px like a text field or a date field), and sets the filled button to `ws-action`/`on-ws-action` on a page; in a dialog the filled confirm is the re-mapped accent (V231's navy "Guardar solicitud"; `dialogs.md`). The focus ring keeps `focus-ring` (ADR-0024, deviation 5). The components switch to their navy variant themselves (`:host-context(.navy-workspace)`, `components.md`). The shell's content area takes `ws-page-bg` around such a page (`.mat-drawer-content:has(.navy-workspace)`). A confirmation through `ConfirmDialogService` asked on a navy screen (or from its dialog) opens as a navy dialog. Other overlays (a select's open panel, the date picker's calendar, a toast) keep Look A: they read the theme's primary, and V231 measured none.

Exception to "never a left colour edge": a navy-workspace KPI tile carries V231's 4 px navy rule on its left. It is the same on every tile, a frame and never a state.

### Density

Two heights in `density`, both used on one screen, never chosen by a feature:

| Variable | Default for | Value |
|---|---|---|
| `--control-height` | buttons, inputs, selects (forms are **comfortable**) | `density.comfortable.control-height` |
| `--control-height-compact` | controls inside a filters bar, a table cell or a toolbar | `density.compact.control-height` |
| `--row-height` | table rows, menu items (tables are **compact**) | `density.compact.table-row` |
| `--row-height-comfortable` | lists with a two-line item, touch-first screens | `density.comfortable.table-row` |

A feature never writes `height`, `min-height`, `font-size` or `line-height` in px; the only `px` allowed in feature styles are 1 px and 2 px hairlines. A user-level density switch and a large-text setting are open questions, not planned.

### Motion

`fast` for hover and colour, `base` for most UI, `slow` for panels; one easing. `prefers-reduced-motion: reduce` disables animation globally; never convey state by motion alone. No hover "lift" (`translateY`) on buttons or cards: hover changes colour only.

### Layering, breakpoints, icons

- Z-index only from the `z-index` scale; Material/CDK overlays manage their own stacking. No raw numbers.
- Breakpoints: xs ≤599, sm ≤959, md ≥960, lg ≥1280, xl ≥1600 (wide accounting grids). Same ranges in the SCSS mixins (`bp.down(xs|sm)`, `bp.up(md|lg|xl)`) and CDK `BreakpointObserver`; no literal widths in features (`responsive.md`).
- Icons: Material Symbols Outlined via `mat-icon`, self-hosted subset listed in `web/projects/web/src/index.html` and fetched by `npm run icons:fetch` (decided, ADR-0008); weight 400, `FILL=1` only on the active navigation item; sizes from `icon-size`; decorative icons `aria-hidden="true"`; icon-only controls carry an accessible name. The canonical names are in `components.md`, "Icons". The prototype's letter-abbreviation and Unicode glyph icons are not ported.

### Where a new token goes

| Kind | Where in `tokens.json` | Then |
|---|---|---|
| A colour | `themes.light` **and** `themes.dark` (same name), `prototype` note if it comes from the base block | add the pairs it must pass to `pairs`; run the script; `--inventory` into this file; describe its role above |
| A size, radius, shadow, duration, z-index, icon size | `scale.<family>` | `--inventory` into this file; describe its use above |
| A density-dependent height | `scale.density.comfortable` and `.compact` | the table in "Density" |
| A breakpoint | `scale.breakpoint` | the SCSS mixin and the `BreakpointObserver` map in the same change |
| A Material size or colour | nowhere: a `mat.*-overrides` entry in the global overrides reading an existing token | nothing else; features never touch Material internals |

A token wanted by one screen is a smell: use an existing one, or take it to the artifact for a decision. A token never leaves `tokens.json` without a note here under "Retired" so the audit can flag its old name.

Retired: none. Changed values: `border-control` light `#7A93AD` → `#758EA8` and `chart-negative` (orange → red), ADR-0024.

### Token inventory

The audit (`scripts/design-audit.sh`) parses the block below: a `var(--x)` in feature code that is not here and not defined in the same file is a violation. It is **generated** by `python3 -I scripts/contrast-check.py --inventory` and checked by `--check-inventory`; never edit it by hand. Mapping (`css_variables()` in the script): theme colours keep their name (`--bg-page`); scale families are prefixed `--font-`, `--font-size-`, `--font-weight-`, `--line-height-`, `--letter-spacing-`, `--space-`, `--radius-`, `--shadow-`, `--z-`, `--motion-`, `--icon-`, `--focus-`; `layout` keys are bare (`--sidenav-width`); density emits the four variables of the "Density" table; breakpoints are not CSS variables.

<!-- tokens:start -->
```
--accent
--accent-light
--accent-text
--accent-top
--auth-card-width
--bg-page
--bg-selected
--bg-sunken
--bg-surface
--border
--border-control
--border-strong
--brand
--chart-negative
--chart-positive
--chart-seq-1
--chart-seq-2
--chart-seq-3
--chart-seq-4
--chart-seq-5
--chart-series-1
--chart-series-2
--content-padding
--control-height
--control-height-compact
--credit
--danger
--danger-bg
--debit
--focus-ring
--focus-ring-offset
--focus-ring-on-dark
--focus-ring-width
--font-body
--font-display
--font-mono
--font-size-body
--font-size-caption
--font-size-display
--font-size-heading
--font-size-nav-heading
--font-size-nav-panel-entry
--font-size-nav-panel-title
--font-size-rail-title
--font-size-small
--font-size-splash-signature
--font-size-splash-title
--font-size-subheading
--font-size-table
--font-size-title
--font-weight-bold
--font-weight-extrabold
--font-weight-medium
--font-weight-regular
--font-weight-semibold
--hero-end
--hero-mid
--hero-start
--icon-2xl
--icon-lg
--icon-md
--icon-sm
--icon-xl
--info
--info-bg
--letter-spacing-display
--letter-spacing-nav-heading
--letter-spacing-overline
--letter-spacing-splash
--letter-spacing-title
--line-height-body
--line-height-heading
--line-height-tight
--motion-base
--motion-easing
--motion-fast
--motion-slow
--nav-active-bg
--nav-active-bg-end
--nav-active-text
--nav-bg
--nav-bg-end
--nav-footer-bg
--nav-footer-border
--nav-footer-control
--nav-footer-hover
--nav-footer-text
--nav-head-open-bg
--nav-hover-bg
--nav-panel-bg
--nav-panel-border
--nav-panel-divider
--nav-panel-entry-height
--nav-panel-head-bg
--nav-panel-head-height
--nav-panel-heading
--nav-panel-hover-bg
--nav-panel-width
--nav-text
--nav-text-muted
--on-accent
--on-brand
--on-hero
--on-solid
--on-ws-accent
--on-ws-action
--on-ws-header
--radius-button
--radius-card
--radius-control
--radius-dialog
--radius-full
--radius-hero
--radius-lg
--radius-md
--radius-nav
--radius-rail-brand
--radius-sm
--radius-ws
--radius-ws-control
--rail-brand-height
--row-height
--row-height-comfortable
--shadow-button
--shadow-card
--shadow-dialog
--shadow-hero
--shadow-lg
--shadow-md
--shadow-sm
--shadow-ws-dialog
--shadow-xl
--sidenav-collapsed
--sidenav-width
--space-1
--space-10
--space-12
--space-16
--space-2
--space-3
--space-4
--space-5
--space-6
--space-8
--splash-accent
--splash-bg-1
--splash-bg-2
--splash-bg-3
--splash-bg-4
--splash-dots
--splash-text
--splash-text-muted
--success
--success-bg
--table-head-bg
--table-head-text
--text-muted
--text-primary
--text-secondary
--tooltip-bg
--tooltip-text
--warning
--warning-bg
--ws-accent
--ws-action
--ws-border
--ws-control-height
--ws-danger
--ws-header-bg
--ws-header-control
--ws-page-bg
--ws-selected-bg
--ws-table-head-bg
--z-base
--z-drawer
--z-dropdown
--z-header
--z-nav-panel
--z-overlay
--z-sticky
--z-toast
```
<!-- tokens:end -->

## Motion, breakpoints and layout (values not held by the token families of this page)

| Token | Value | Use |
|---|---|---|
| `motion-fast` | `120ms` | Hover and colour. |
| `motion-base` | `200ms` | Most UI. |
| `motion-slow` | `320ms` | Panels and drawers. |
| `motion-easing` | `cubic-bezier(0.2, 0, 0, 1)` | The one easing. |
| `breakpoint-xs-max` | `599px` | SCSS mixin and CDK BreakpointObserver; never a literal width. |
| `breakpoint-sm-max` | `959px` | SCSS mixin and CDK BreakpointObserver; never a literal width. |
| `breakpoint-md-min` | `960px` | SCSS mixin and CDK BreakpointObserver; never a literal width. |
| `breakpoint-lg-min` | `1280px` | SCSS mixin and CDK BreakpointObserver; never a literal width. |
| `breakpoint-xl-min` | `1600px` | SCSS mixin and CDK BreakpointObserver; never a literal width. |
| `font-weight` | regular 400, medium 400, semibold 700, bold 700, extrabold 800 | 600 for emphasis, 700 for titles and figures. |

## Contrast proofs (generated by scripts/contrast-check.py)

Every pair the system relies on, in both themes. A pair below its minimum fails the build.

| Foreground | Background | Min | Claro | Oscuro | Note |
|---|---|---|---|---|---|
| `text-primary` | `bg-page` | 4.5 | 13.99 | 15.49 |  |
| `text-primary` | `bg-surface` | 4.5 | 14.64 | 14.09 |  |
| `text-primary` | `bg-sunken` | 4.5 | 13.01 | 16.38 |  |
| `text-primary` | `bg-selected` | 4.5 | 12.51 | 11.07 |  |
| `text-secondary` | `bg-page` | 4.5 | 6.84 | 9.85 |  |
| `text-secondary` | `bg-surface` | 4.5 | 7.16 | 8.96 |  |
| `text-secondary` | `bg-sunken` | 4.5 | 6.36 | 10.42 |  |
| `text-secondary` | `bg-selected` | 4.5 | 6.12 | 7.04 |  |
| `danger` | `bg-sunken` | 4.5 | 6.28 | 7.95 | a loss in a report row under hover (UC-REP-002) |
| `text-muted` | `bg-surface` | 3.0 | 3.54 | 5.02 | non-text and placeholders only |
| `border-control` | `bg-surface` | 3.0 | 3.39 | 3.20 | control boundary, WCAG 1.4.11 |
| `border-control` | `bg-page` | 3.0 | 3.24 | 3.52 | control boundary, WCAG 1.4.11 |
| `on-brand` | `brand` | 4.5 | 14.55 | 9.00 |  |
| `brand` | `bg-page` | 4.5 | 13.90 | 9.00 | page titles |
| `brand` | `bg-surface` | 4.5 | 14.55 | 8.19 | card titles |
| `on-accent` | `accent` | 4.5 | 6.26 | 6.26 | primary button, bottom stop |
| `on-accent` | `accent-top` | 4.5 | 5.13 | 5.13 | primary button, top stop (V136's #1477FF fails at 4.1) |
| `accent-text` | `bg-page` | 4.5 | 7.71 | 9.00 |  |
| `accent-text` | `bg-surface` | 4.5 | 8.07 | 8.19 |  |
| `accent-text` | `bg-selected` | 4.5 | 6.89 | 6.43 |  |
| `accent-text` | `bg-sunken` | 4.5 | 7.17 | 9.52 | a link in a hovered row |
| `debit` | `bg-page` | 4.5 | 6.63 | 8.56 |  |
| `debit` | `bg-surface` | 4.5 | 6.94 | 7.79 |  |
| `credit` | `bg-page` | 4.5 | 7.27 | 8.13 |  |
| `credit` | `bg-surface` | 4.5 | 7.61 | 7.40 |  |
| `success` | `bg-surface` | 4.5 | 6.39 | 8.72 |  |
| `success` | `success-bg` | 4.5 | 5.58 | 7.56 |  |
| `danger` | `bg-surface` | 4.5 | 7.07 | 6.84 |  |
| `danger` | `danger-bg` | 4.5 | 6.19 | 6.62 |  |
| `warning` | `bg-surface` | 4.5 | 5.37 | 8.70 |  |
| `warning` | `warning-bg` | 4.5 | 4.86 | 7.43 |  |
| `info` | `bg-surface` | 4.5 | 6.92 | 7.68 |  |
| `info` | `info-bg` | 4.5 | 5.98 | 6.94 |  |
| `on-solid` | `success` | 4.5 | 6.39 | 9.58 | filled success |
| `on-solid` | `danger` | 4.5 | 7.07 | 7.52 | filled danger / destructive button |
| `on-solid` | `warning` | 4.5 | 5.37 | 9.56 | filled warning |
| `on-solid` | `info` | 4.5 | 6.92 | 8.45 | filled info |
| `focus-ring` | `bg-page` | 3.0 | 5.98 | 9.00 |  |
| `focus-ring` | `bg-surface` | 3.0 | 6.26 | 8.19 |  |
| `focus-ring` | `bg-sunken` | 3.0 | 5.57 | 9.52 |  |
| `focus-ring` | `bg-selected` | 3.0 | 5.35 | 6.43 |  |
| `focus-ring-on-dark` | `nav-bg` | 3.0 | 9.32 | 9.52 |  |
| `focus-ring-on-dark` | `nav-bg-end` | 3.0 | 11.11 | 9.79 |  |
| `focus-ring-on-dark` | `nav-active-bg` | 3.0 | 7.02 | 5.44 | ring on the active rail link |
| `nav-text` | `nav-bg` | 4.5 | 9.23 | 12.16 |  |
| `nav-text` | `nav-bg-end` | 4.5 | 11.00 | 12.50 |  |
| `nav-text-muted` | `nav-bg` | 4.5 | 5.99 | 7.89 |  |
| `nav-text-muted` | `nav-bg-end` | 4.5 | 7.14 | 8.11 |  |
| `nav-active-text` | `nav-active-bg` | 4.5 | 10.97 | 10.97 |  |
| `nav-active-text` | `nav-active-bg-end` | 4.5 | 13.27 | 13.27 |  |
| `nav-text` | `nav-hover-bg` | 4.5 | 7.31 | 8.36 | sidenav item on hover |
| `nav-text` | `nav-active-bg` | 4.5 | 6.95 | 6.95 |  |
| `nav-active-text` | `nav-bg` | 4.5 | 14.55 | 19.18 | company and user name in the sidenav |
| `accent-light` | `nav-active-bg` | 3.0 | 7.02 | 7.02 | the dot of the active rail link (non-text) |
| `accent-light` | `nav-bg` | 3.0 | 9.32 | 12.28 | the icon of a rail group's tile (non-text); the tile's own 8% tint was measured at 7.8 to 11.1 |
| `accent-light` | `nav-bg-end` | 3.0 | 11.11 | 12.63 | the same, at the foot of the rail |
| `accent-light` | `nav-hover-bg` | 3.0 | 7.38 | 8.44 | the tile's icon on the open group's heading |
| `nav-active-text` | `nav-hover-bg` | 4.5 | 11.52 | 13.19 | a rail group's title on hover (ADR-0028) |
| `nav-active-text` | `nav-head-open-bg` | 4.5 | 8.19 | 10.97 | the open group's title |
| `nav-active-text` | `nav-panel-bg` | 4.5 | 11.60 | 19.70 | a panel entry |
| `nav-active-text` | `nav-panel-head-bg` | 4.5 | 12.77 | 20.17 | the panel's title |
| `nav-active-text` | `nav-panel-hover-bg` | 4.5 | 7.81 | 13.19 | a panel entry on hover and the current one |
| `nav-text` | `nav-panel-head-bg` | 4.5 | 8.10 | 12.79 | "Menú principal" back button |
| `nav-text-muted` | `nav-panel-bg` | 4.5 | 4.77 | 8.11 | a Próximamente entry and its tag |
| `nav-panel-heading` | `nav-panel-bg` | 4.5 | 8.34 | 14.16 | the budget group's headings and the search results' group names |
| `focus-ring-on-dark` | `nav-head-open-bg` | 3.0 | 5.25 | 5.44 | ring on the open group's header |
| `focus-ring-on-dark` | `nav-panel-bg` | 3.0 | 7.43 | 9.78 | ring on a panel entry |
| `focus-ring-on-dark` | `nav-panel-head-bg` | 3.0 | 8.18 | 10.01 | ring on the back button |
| `focus-ring-on-dark` | `nav-panel-hover-bg` | 3.0 | 5.00 | 6.55 | ring on a hovered or current panel entry |
| `accent-light` | `nav-head-open-bg` | 3.0 | 5.25 | 7.02 | the open group's icon and the current-group dot (non-text) |
| `accent-light` | `nav-panel-bg` | 3.0 | 7.43 | 12.62 | a panel entry's icon (non-text) |
| `nav-text-muted` | `nav-hover-bg` | 4.5 | 4.74 | 5.43 | the chevron and the Próximamente tag if hovered; the company band (8% tint of nav-text) and the search field (10%) were measured at 4.75 to 7.1 |
| `table-head-text` | `table-head-bg` | 4.5 | 11.53 | 12.70 |  |
| `on-hero` | `hero-start` | 4.5 | 14.11 | 14.11 |  |
| `on-hero` | `hero-mid` | 4.5 | 7.43 | 7.43 |  |
| `on-hero` | `hero-end` | 4.5 | 5.13 | 5.13 | the lightest stop of the home hero |
| `tooltip-text` | `tooltip-bg` | 4.5 | 14.55 | 15.49 |  |
| `text-primary` | `success-bg` | 4.5 | 12.79 | 12.22 | bba-banner body |
| `text-primary` | `danger-bg` | 4.5 | 12.83 | 13.64 | bba-banner body |
| `text-primary` | `warning-bg` | 4.5 | 13.25 | 12.04 | bba-banner body |
| `text-primary` | `info-bg` | 4.5 | 12.65 | 12.72 | bba-banner body |
| `text-secondary` | `warning-bg` | 4.5 | 6.48 | 7.66 | bba-banner supporting line (412 notice) |
| `chart-series-1` | `bg-surface` | 3.0 | 3.41 | 4.84 | chart mark on its card (WCAG 1.4.11; dataviz check 5); ranked bars |
| `chart-series-2` | `bg-surface` | 3.0 | 4.42 | 4.53 | chart mark on its card; a 2 px line |
| `chart-positive` | `bg-surface` | 3.0 | 4.42 | 4.53 | diverging bar on its card |
| `chart-negative` | `bg-surface` | 3.0 | 5.38 | 5.06 | diverging bar on its card |
| `nav-footer-text` | `nav-footer-bg` | 4.5 | 12.26 | 12.26 | the rail footer's name, profile and button label |
| `nav-footer-text` | `nav-footer-hover` | 4.5 | 9.46 | 9.46 | the footer button on hover |
| `nav-footer-control` | `nav-footer-bg` | 3.0 | 4.82 | 4.82 | the footer button's boundary |
| `focus-ring-on-dark` | `nav-footer-bg` | 3.0 | 7.85 | 6.09 | focus on the footer button |
| `on-ws-header` | `ws-header-bg` | 4.5 | 12.26 | 12.26 | navy header, title bands, active tab |
| `ws-header-control` | `ws-header-bg` | 3.0 | 5.33 | 5.33 | outlined button on the navy header |
| `ws-danger` | `ws-header-bg` | 4.5 | 5.08 | 5.08 | a warn button's label and outline on the navy header |
| `focus-ring-on-dark` | `ws-header-bg` | 3.0 | 7.85 | 6.09 | focus on the navy header |
| `on-ws-action` | `ws-action` | 4.5 | 6.25 | 6.25 | the navy workspace's main action (white on it is 2.09:1: never) |
| `ws-action` | `ws-header-bg` | 3.0 | 5.86 | 5.86 | the orange button and rule on the navy header |
| `ws-accent` | `bg-surface` | 4.5 | 12.26 | 8.19 | the navy workspace's accent as text (links, text buttons) and the active tab's boundary |
| `ws-accent` | `ws-page-bg` | 4.5 | 11.18 | 9.00 | the accent as text on the workspace's page |
| `ws-accent` | `ws-selected-bg` | 4.5 | 10.42 | 6.43 | the accent as text on a chosen row |
| `on-ws-accent` | `ws-accent` | 4.5 | 12.26 | 9.00 | the active tab's label, a dialog's confirm, a chosen mark's check |
| `text-primary` | `ws-selected-bg` | 4.5 | 12.44 | 11.07 | a chosen row in the navy workspace |
| `text-secondary` | `ws-selected-bg` | 4.5 | 6.08 | 7.04 |  |
| `focus-ring` | `ws-selected-bg` | 3.0 | 5.32 | 6.43 |  |
| `text-primary` | `ws-page-bg` | 4.5 | 13.35 | 15.49 |  |
| `text-secondary` | `ws-page-bg` | 4.5 | 6.53 | 9.85 |  |
| `accent-text` | `ws-page-bg` | 4.5 | 7.36 | 9.00 |  |
| `border-control` | `ws-page-bg` | 3.0 | 3.09 | 3.52 | control boundary, WCAG 1.4.11 |
| `focus-ring` | `ws-page-bg` | 3.0 | 5.71 | 9.00 |  |
| `table-head-text` | `ws-table-head-bg` | 4.5 | 10.21 | 12.70 |  |
| `splash-text` | `splash-bg-1` | 4.5 | 9.08 | 9.08 | the splash's lightest stop, behind the title |
| `splash-text` | `splash-bg-4` | 4.5 | 14.91 | 14.91 |  |
| `splash-text-muted` | `splash-bg-1` | 4.5 | 6.30 | 6.30 | the subtitle |
| `splash-text-muted` | `splash-bg-4` | 4.5 | 10.33 | 10.33 |  |
| `chart-seq-1` | `bg-surface` | 2.0 | 2.11 | 2.04 | ordinal ramp: the end nearest the surface still reads as a mark (dataviz light-end floor); each value also in the tooltip and the table view |
| `chart-seq-2` | `bg-surface` | 2.0 | 2.99 | 3.06 | ordinal ramp |
| `chart-seq-3` | `bg-surface` | 2.0 | 4.42 | 4.53 | ordinal ramp |
| `chart-seq-4` | `bg-surface` | 2.0 | 6.63 | 6.59 | ordinal ramp |
| `chart-seq-5` | `bg-surface` | 2.0 | 9.91 | 9.23 | ordinal ramp |

## Patterns

How components combine into screens. Components: `components.md`; values: `tokens.json`; rules: `foundations.md`. States: `states.md`. Dialogs: `dialogs.md`. Destructive actions: `destructive-actions.md`. Phones and tablets: `responsive.md`.

### Page anatomy

```html
<bba-page-header title="…" subtitle="…" [showBack]="…" [breadcrumbs]="…">
  <bba-status-tag meta … />          <!-- key facts under the title -->
  <bba-button actions variant="filled" … />   <!-- the one primary action -->
</bba-page-header>
…filters / content…
```

- The shell's `<main>` carries the content padding (`layout.content-padding`, `space.4` at xs); a page adds no second gutter.
- One `title` per page (the `h1`), in the white card `bba-page-header` draws (V136's `.cabecera`, ADR-0020; a flat navy band in the navy workspace, ADR-0024); the splash, the landing, has its own ("BBA CORE"), and no page uses the blue hero since ADR-0024. Sections inside the page use `bba-text variant="section"`.
- Header actions: at most one `filled`, plus `outlined` secondaries; three or more go into a `more_vert` menu. 8 px (`space-2`) between them, whether they are direct children of `[actions]` or inside one `<div actions>` wrapper (UX-7; `_base.scss` sets the gap on both, so a page adds none). On phones they stack full width. An action the page already knows will be refused is disabled with a `bba-reason` line (`states.md`).

### Navigation

The side menu (ADR-0028) is the rail's group headers plus one panel beside the rail: pick a group, then an entry; the panel closes on the choice and the page shows its group marked. It sits over the page and never pushes it; a dialog and a toast are above it. No screen asks for it to stay open, and none depends on its width. One entry of a group may open a second panel beside the first (a submenu, Nóminas' "Proceso de grabación de nóminas", ADR-0028 amendment 1); it follows the same rules, and below md it is a third level of the drill-in. Below md it takes the rail's place inside the overlay. A group may hold headings (Presupuestos has "Preparación" and "Después de la aprobación"); they are text, never a link or a stop for the keyboard. An entry whose screen is not built shows as "Próximamente" with the codes its screen will need, so it appears only to who may one day open it.

### Breadcrumbs and back navigation

- **Top-level pages** (a sidenav entry) have no breadcrumbs and no back arrow. **Nested pages** (a record, a sub-page of a record) have both.
- The trail is the information hierarchy from the sidenav root, not click history; crossing into another section starts a new trail. The root crumb reads exactly like the menu entry; middle crumbs are links; the last crumb is the current page with `aria-current="page"`.
- **Back is origin-aware (UX-2).** A link to a nested page carries where the person is: `<a routerLink="…" [state]="originState(router.url, label)">` (`@bba/ui/origin`, `label` already translated: "Libro de ventas · diciembre 2026"). The page asks `backTarget(router, { url: parentList, label: parentName })`, which answers that origin, or the page's parent list on a direct link, a reload or a bookmark, and hands it to `<bba-page-header [back]="…">`, which draws "← label" as a link row above the title (one component for every page; never in the action slot, never `history.back()`; a state that is not an in-app path is ignored). `?volver=` stays the sign-in's own return path. A page opened from a record of another area (a document from its partner, an entry from a book) uses the same state, so the back link names that record's screen.
- Entity names fall back to the page's title key while loading. Phones show only the parent crumb.

### Forms and validation

- Fields use `bba-field` with a label, never a placeholder as label. Required is the `required` validator, shown by the field as an asterisk after the label; `bba-field`, `bba-money-input`, `bba-date-input`, `bba-select` and `bba-combobox` all show it, and take `[required]="true"` when the rule is not a validator on the control (a date range, a field required only in one mode). A form marks the required fields, not the optional ones.
- Help for one field is its `hint` (always visible, one short line) or, for more than a line or a term of art, `[infoTip]` (a `bba-info-tip` after the control, `components.md`, "Help"). Never a placeholder, never a tooltip.
- Client validation shows a translated message by validator key. A request failure shows the API error `code` (and `fieldErrors[]` per field, each with its own code and `params`), translated from the catalogue. Unknown code: generic message plus the `traceId`, treated as a bug (`web/CLAUDE.md`).
- Money and quantity fields hold integers (cents, thousandths) in the model; the user sees formatted es-GT text. Dates are ISO in the model, `DD/MM/YYYY` on screen.
- `.form-stack` for a vertical form (gap `space.3`), `.form-row` for related short fields side by side (it **wraps**: every child has a minimum width of 11 rem, so a row of four fields drops its last ones to a second line instead of overflowing a narrow card or an `md` dialog; at xs it is a column, so a page that sizes its fields with a `flex` basis resets it there, `.form-row > * { @include bp.down(xs) { flex: 0 0 auto; } }`, or the basis becomes a height). Group long forms under `bba-text variant="section"`.
- **A grid of fields** (the same columns on every row, a table of selects or comboboxes) is `.form-grid`: columns `repeat(var(--form-grid-columns, 2), minmax(0, 1fr))`, one column at xs. The rule behind it: a grid track written `1fr` has a minimum of its content's width (a combobox's, a long option's), so the grid overflows its dialog; **a track that holds a control is always `minmax(0, 1fr)`**, in `.form-grid` and in any grid a page writes.
- Save buttons show `[loading]` and disable while the request runs; the form is not cleared on error. Every submit handler starts with the in-flight guard (`dialogs.md`).
- A value the user can never edit in this context is shown as text in a `bba-key-value`, not as a disabled input.

#### Capture layout (routed document pages)

V136's capture screens (ADR-0020): on a routed page (`<main>`), every `.form-row` of a `.form-stack` is a white card (hairline, radius `card`, `shadow.card`) and the lines table is another (`.table-wrap`, radius `card`, navy header). It is CSS only (`_base.scss`): a new document page that uses `.form-stack` and `.form-row` gets it, and a dialog (outside `<main>`) keeps flat rows. A row inside a `bba-card` is not a card of its own. Headings per section (V136's "Encabezado de la partida") are not drawn yet: a section heading is `bba-card [heading]`.

#### Dialog skin

A header band and a footer band on `bg-page`, hairlines between the parts, radius `dialog`, `shadow.dialog`; the confirm button is last (`_base.scss`, `.mat-mdc-dialog-container`).

### Links

One global style, `a.link` (`_base.scss`): `accent-text`, underlined (the underline is the cue that is not colour, WCAG 1.4.1), the same colour visited, the focus ring of every element, and a heavier underline on hover. Internal and external links use the same class; an external one (`target="_blank"`, always with `rel="noopener"`) shows the open-in-new mark after its text by itself. A page never defines its own link colour, underline or visited state; the ~98 page-local copies that exist are replaced by `.link` as their areas are touched (UX audit, theme 12). A link inside a navy header or a coloured card keeps `.link` and inherits that surface's `accent-text`. A link that looks like a button is a `bba-button` with a `routerLink`, not a link.

### One look per module (UX-5)

ADR-0024's navy workspace is a look of a **module**, not of a screen: every page and every dialog of a module (the module's menu group and the screens it opens) is navy or light, so the person never changes look or primary colour while moving inside it. The page's root takes `.navy-workspace`, its dialogs `dialogSize(size, { look: 'navy' })`, its confirmations take the look by themselves. The unit is the rail group. **Provisional list (to be confirmed by the user, register UX-5; ADR-0024 amendment 2026-12-21):** navy for the boards and Cuentas por cobrar, light for every other group (suppliers, stock adjustments, Cajas and the other V231-restyled screens go light); the orange main action follows the look. A new screen takes its module's look, never a third.

### Landing (UX-4)

After sign-in the person lands on "Por atender" when something waits for them, on the splash otherwise; the rail's "Por atender" entry carries a count badge with the total (ADR-0024 amendment 2026-12-21). The shell builds it (`web/projects/web/`); the design rule is that a count shown in a badge is a number in a `bba-status-tag`-sized pill with an accessible name ("12 pendientes"), never colour alone.

### List screens

- Layout: `bba-page-header`, then `bba-filters-bar` (`bba-search` first, then `bba-select` filters, then Clear filters when any is active, then Export/Refresh on the right), then `bba-table` with its paginator inside the surface.
- Sorting is server-side on the endpoint's whitelisted columns; the default order comes from the API and the UI shows it (`backend/CLAUDE.md`, "Lists always have a sort"). Sort and filters live in the URL so a view can be shared and reloaded.
- Counts come from the stored counter or `hasNext` per the use case's `**Counts:**` line (`backend/CLAUDE.md`, "Counts"); never show a total the API does not return.
- Any filter change resets the page; after a reload that lands past the end, step back to the last real page.
- Row actions in a `bba-menu` (destructive last, after a divider); bulk actions appear when rows are selected and state the count.
- A table wider than its card scrolls inside its wrapper and says so: `bba-table` draws a soft edge on the side that has more (UX audit, theme 8), and a table whose first column identifies the row (a document number, a name) sets `[stickyFirstColumn]` so the identity stays in view while the figures scroll. Columns that carry the row's actions or key money stay in the first screen of width: put them before the optional columns, or hide the optional ones with `.hide-xs`.
- Amount columns right-aligned and tabular with `bba-amount`; totals in the `tfoot`; identifiers (account code, NIT, document number) in mono and `.cell-nowrap`; the first column is the primary cell that becomes the card title on phones.
- Tabs (`bba-tabs`) instead of a select for two to four segments users switch between constantly (Pendientes / Mías / Todas).

### Record pages

- `bba-page-header` with `showBack` and breadcrumbs, the status tag as `meta`, Edit as `outlined` in the actions.
- Facts in `bba-card variant="record"` with a `bba-key-value` grid; an empty value reads "—".
- Related collections in further cards, or in `bba-tabs` when there are more than three; each tab owns its loading, empty and error state.
- Destructive actions last in the header (`outlined warn`) or in a "Zona de riesgo" card (`destructive-actions.md`).
- Audit trail (who created, validated, approved, posted, voided; `docs/adr/0010-audit-log.md`) in its own card or tab, read-only.

### Approvals

`bba-stepper` shows the plan's steps (capture → review → approval, `backend/rules/BR-APR.md`) with the actor and time of each step. The current user's available action is one filled button ("Aprobar") with "Rechazar" as `outlined warn`; a rejection asks for a reason in an `sm` dialog. Segregation of duties (BR-APR-002) is enforced by the API; the UI explains a refusal from the error code and never hides the reason. The record stays read-only while it is in a pending state.

### Workspace (chart of accounts, dimensions)

Three zones in `bba-workspace`: record card (selected node), main `bba-tree-table`, `bba-filter-rail` with counts per family (what the prototype calls "cajones laterales"). Selecting a family filters the tree and keeps the selection in the URL. From xl (1600 px) the three zones are columns; below xl the rail is a row of toggle buttons above the tree and the card, because three columns beside the side navigation leave the tree too narrow for account names (seen on the chart of accounts at 1280 px, 2026-11-14). Below md everything is one column: the rail scrolls sideways, then the tree, then the card; the card is meant to become a `bba-drawer` there, which is not built yet. An optional focus mode hides the side navigation; there is no fullscreen takeover (`prototype-audit.md`).

### Dashboards

A grid of `bba-kpi-tile`s (value through `bba-amount` when monetary, label, optional delta with an icon and a status colour, click-through to the list that explains the number), then cards. Each tile owns its loading skeleton and error state. Charts follow the `dataviz` skill's method (form first, one axis, a legend for two series or more, no number on every mark, the table view as the accessible twin) with the chart tokens (`foundations.md`, "Chart colours"), through our own SVG components `bba-column-chart` and `bba-bar-chart` (`components.md`, "Charts"; decided 2026-12-01, ADR-0008's amendment): no chart library. A chart sits in its own `bba-card` with a heading that names what it plots, "Ver tabla" in the chart's own top row beside the caption (the cut), not in the card's header, and owns its loading, error and empty states, so it never holds up the tiles; it prints with its page where the page prints, redrawn at the paper's width and kept whole on one sheet. As built in slice 11b (2026-12-01): "Ventas y resultado por mes" on "Inicio" (after "Resultado del año") and on "Junta directiva" is one component of the reporting area (`dashboards/monthly-card.ts`) with its own request, spinner, `bba-error-state` with retry and empty text; a refetch keeps the previous drawing until the answer comes (not dimmed: no opacity token exists), as the agings' pages keep theirs. A chart drawn from a report's own answer (the board's, the result by dimension's) shares its page's state: the page's spinner on a refetch, since `bba-progress`, which would show over the kept drawing (`states.md`, "Reloading"), is not built. A month cut before its end is "dic*" under its column, the caption saying where it stops ("*dic: hasta el 1"). The board's "Comparación de años" sits beside the year cards from lg (1280 px), below them under it and on paper. The agings' "Antigüedad" sits under the tiles, outside their `.no-print` row, so it prints with the report. Stage 3: the board's "Ingresos por región" (`bba-bar-chart` `ranked`) sits beside the regions table from lg (the table the wider, 3 : 2), below it under lg and on paper; "Resultado por {tipo}" (`diverging`) is a card above the result by dimension's table, inside the page's loaded state, so it follows the kind and the range and prints with the report. Sparklines on tiles are not used (deferred by the user, 2026-12-01).

As built for the home page "Inicio" (since ADR-0024, 2026-12-08, "Inicio ejecutivo", and its card "Por atender" a page of its own) and the board (slice 11a-2, 2026-11-30): each region that has its own request (the tiles of UC-REP-003, the card "Por atender" of UC-REP-004) owns its spinner and its `bba-error-state` with retry, so a slow or failing one never holds up the other; within one answer the tiles share their region's state (there is no per-tile skeleton yet). Tiles sit in sections under a `bba-text`-sized `h2` with the section's "Preliminar" tag and its links to the reports; the grid is `repeat(auto-fill, minmax(min(15rem, 100%), 1fr))` (one column on a phone). A tile the API did not send (BR-REP-008) is left out, never shown as zero; a margin or a ratio with no value reads "—" with no tag; a level is a status tag in words (Sano, Atención, Riesgo), never colour alone. Money is a formatted string "Q 1,234.56" in the tile's value (`bba-kpi-tile` takes text; `bba-amount` in a tile is not built yet, `components.md`). A board or control centre that prints uses the reports' print layout (`Print`, below); the home page did not print ("Inicio ejecutivo" prints since 2026-12-08, the user's decision, through the boards' frame). Links from one dashboard to the others sit in a "Ver también" row: a `nav` with a caption-sized heading in `text-secondary` and the links inline, wrapping on a phone, shown only to who may open them (the home page, for `report.read`; fix round of slice 11a-2).

**The boards' frame** (ADR-0024, 1d, since 2026-12-08). The boards ("Inicio ejecutivo", "Junta directiva"; V231's other three with round 7) open full screen under `/tableros`, a parent route beside the shell's with no rail and no menu button: the frame (`web/projects/web/src/app/boards/board-layout.ts`, `.navy-workspace`) is V231's navy header (`ws-header-bg`, a 3 px `ws-action` rule at its foot) with the eyebrow "BBA CORE · {empresa}", the board's title (the page's only `h1`), "Imprimir / PDF" (outlined, `ws-header-control`) and "Menú principal" (the orange `ws-action` with `on-ws-action` text, a link back to the splash), then a white tab bar (`bg-surface`, `ws-border` under it) with one outlined tab per board the user may open, the chosen one filled `ws-accent`. The board's page header and report header hand the frame their title and their print through `PageFrame` (`core`; the frame provides it, a header outside a frame draws itself): the page header then draws no band and no `h1`, only its meta (the "Preliminar" tag) and actions; the report header draws no "Imprimir". One print path: "Imprimir / PDF" runs the board's own print, which reads the legal name and NIT for the paper's heading (both boards print, "Inicio ejecutivo" since stage 5c, the user's decision of 2026-12-08). The header and the tabs are `.no-print`; the navy bands of cards and the page header are on screen only (`@media screen`), so paper gets ink on white. Since stage 3 "Por atender" is a page of its own, not a card of a board.

### Settings pages

A single column of at most 720 px, one `bba-card` per group with a heading and description, the form in `.form-stack`, each card with its own Save enabled when that group is dirty and valid, a toast on success. Display preferences (theme) apply immediately without Save. A "Zona de riesgo" card closes the page.

### Sign-in

V338's entry (ADR-0020 amendment 2026-12-19): a card centred on the pale page (`layout.auth-card-width` 1020 px, `radius-card`, a hairline), two columns, the splash's brand panel on the left (52 %: its gradient, dotted grid and 3 px `splash-accent` edge, the "Blue Business" wordmark in the display face, the client's image, "BBA CORE", "Plataforma de gestión empresarial" and the release line) and the white form panel on the right (48 %): "Acceso seguro", the one `h1`, its subtitle and the form with the two fields stacked; the form panel's top-right corner holds `bba-theme-toggle`, so the person can choose the theme before signing in (the same `ThemeService` choice carries into the app). Below `sm` one column, the brand a compact band above the form. The frame is `bba-auth-card` (`ui`), shared by sign-in, "Elija la empresa", recovery and the two emailed links. Tenant-neutral: the band says nothing of a company, because none is chosen yet. The form is `bba-field`s, the error code translated, lockout and MFA states from ADR-0006. An entry field shows its error only once the form was submitted or once the person typed in it and left it (`ShowOnSubmitOrEditErrorStateMatcher`, provided by `bba-auth-card`), so the autofocused email never flashes "required" when the person leaves for the other entry page. No demo user buttons and no demo credentials (the prototype's are dropped). Fields and the button are `--control-height`; the submit is `fullWidth`. The card's foot shows the release number ("Versión 0.200.0", caption size, `--text-secondary`); once signed in the same line is on "Mi cuenta" (ADR-0024; it closed the side menu's footer before V231's navy footer).

### Mi cuenta

ADR-0024 (1c): a page of the shell (`/mi-cuenta`), the last entry of Configuración for every signed-in user, no permission, cashiers included. `bba-page-header`, then cards at a line's width: "Su sesión" (company, user, email, profile; it was the last card of "Inicio"), "Contraseña" with the outlined "Cambiar contraseña" that opens the password dialog (UC-AUTH-013; only the person, BR-AUTH-006), "Apariencia" with the `bba-switch` "Tema oscuro" (remembered in this browser; it follows the rail footer's `bba-theme-toggle`, ADR-0024 amendment 2026-12-21), and the release number in caption size. Nothing on it needs a permission.

### Print

Books, statements and invoices use the print layout: light theme, `@page` size per document, folio and "Página x / y", repeating table header, no UI chrome. Letter portrait by default; a book too wide for it (the purchases and sales books) puts the global class `.print-landscape` on its page's host and prints on letter landscape (`_print.scss`, since 2026-11-30). Print is generated from the same data as the screen, not a separate formatting path and never a pop-up window.

## Open questions for this round

Decide these on this page (a comment on the token, card or paragraph); the repository is updated from the decision and the page republished.

1. **Type scale in px or rem.** The scale is Arial 15 px body in `px` (ADR-0020). ResidentialView moved to `rem` with a user text-size setting. Keep px (fixed, dense) or move to rem (user-scalable)?
2. **One density or two.** Today: forms comfortable (40 px controls), tables compact (32 px rows), both on one screen, no user switch. Add a user-level density setting?
3. **Corner radius.** Closed by ADR-0020 (2026-12-07): V136's roles, control 10, button 11, card 18, dialog 20, hero 30.
4. **The dark palette.** Every dark value is new (the prototype had no dark mode) and has only been seen on this page. Navy-black surfaces, the action blue brightened for contrast, the hero unchanged: approve, or change the direction?
5. **Gold.** Closed by ADR-0020: gold is gone; the action blue takes its roles and the `accent` button is an alias of `filled`.
6. **Side navigation width.** Closed by ADR-0020: 276 px expanded (V136's measured rail), 56 px collapsed.
7. **Dialog widths.** Closed by stage 3 of ADR-0020: sm 440 / md 640 / lg 760 / xl 1060; long documents stay routed pages.
8. **Spanish register.** «usted» ("Revise su conexión") or impersonal ("No se pudo guardar") for instructions and errors?
9. **Charts library.** Decided by the user on 2026-12-01 (ADR-0008, amendment of 2026-12-01): no library; our own SVG components `bba-column-chart` and `bba-bar-chart`, with the chart tokens `chart-*`. Closed.
