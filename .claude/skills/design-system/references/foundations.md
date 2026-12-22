# Foundations

Source of truth for every value: [`tokens.json`](tokens.json). This file explains what each token is for and the rules for using it; it does not repeat the values. A token change goes through `tokens.json` first, then `python3 -I .claude/skills/design-system/scripts/contrast-check.py` must pass and the inventory at the end of this file is regenerated (`--inventory`).

Status: since ADR-0020 (2026-12-07) the light values are measured on the rendered look of the prototype V136's shell (each token's `prototype` field names the element); the dark values are ours (V136 has no dark mode). Before it, they came from the prototype's original paper/navy/gold base block (ADR-0008). Since ADR-0024 (2026-12-08, Accepted) the splash, the rail's footer and the navy workspace are measured on the rendered V231 (their `prototype` fields say "V231"); V231 has no dark mode either.

## Theming

- `body.light-theme` / `body.dark-theme`, set at startup by a `ThemeService` (first visit follows `prefers-color-scheme`, then the user's choice is remembered), so every page including login has tokens. Without the body class every colour token is undefined: the service is provided in `app.config.ts`, never per feature.
- Light and dark define exactly the same token names (the script fails if they differ).
- Angular Material reads its own `--mat-sys-*` colours from a Material 3 theme generated from the brand colours (`ng generate @angular/material:theme-color --primary-color=<brand> --neutral-color=<text-muted> --error-color=<danger> --is-scss --directory=projects/ui/src/styles/`, run in `web/`), scoped under the two body classes in `web/projects/ui/src/styles/_material.scss`. Regenerate it when `brand`, `text-muted` or `danger` change. Features never use `--mat-sys-*`; Material components are re-skinned once through `mat.*-overrides` token APIs that read our tokens.
- Print uses the light theme (`patterns.md`, "Print").
- CSS variables are generated from `tokens.json` and named as the inventory below lists them; they are never edited by hand and no other variable names exist. The generated files are `web/projects/ui/src/styles/_tokens.scss` and, since 2026-12-08, `_breakpoint-values.scss`, the breakpoint map alone, which the bp mixins load so a component stylesheet no longer carries a copy of every token (`python3 -I .claude/skills/design-system/scripts/export-css.py`; `--check` fails when either is stale).

## Colour roles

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

### One colour, one meaning

- **The action blue (`accent*`) = "do this / here / chosen":** the primary button, a link, the active navigation item's dot, the selected row or tree node (`bg-selected` plus a cue that is not colour), the focus ring. Never a status. (Gold held this meaning before ADR-0020.)
- **Status colour = the state of a thing**, through `bba-status-tag` in tables and lists; on a card that already carries a colour the state is written in words.
- **Debit/credit colour = the side of an amount**, only in accounting views (`bba-amount`); a plain total is `text-primary`.
- **A card has one background.** Never a tinted card plus a status tag plus a filled button.

### Rules

- No hex, `rgb()` or named colours in feature styles (only `transparent`); no `var(--token, #fallback)`; for a tint of an arbitrary token use `color-mix(in srgb, var(--token) 12%, transparent)`.
- Contrast is proven by the script, not by eye: every pair in `tokens.json` `pairs` is checked in both themes on every run; `--report` prints the ratios. A new text-on-surface combination is added to `pairs` before it is used.
- Never a left colour edge on a card, row or menu item: the active item is marked by the `nav-active-bg` gradient and its dot, a selection by `bg-selected`.

### Chart colours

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

## Typography

- One body family, Arial, a system font (user decision 2026-12-07, ADR-0020; Inter, self-hosted, before): `font-family.body`. Monospace (`font-family.mono`) only for account codes, NIT, document numbers and similar identifiers.
- **Display** (ADR-0024, amended by ADR-0028): Open Sans 800, self-hosted as one Latin-subset woff2 (`web/projects/ui/fonts/`, its licence beside it), `font-family.display` with `font-weight.extrabold` and `letter-spacing.display`, **only** for the splash's signature (`font-size.splash-signature`, `letter-spacing.splash`) and the entry screen's wordmark (ADR-0020 amendment, 2026-12-19). The rail's group titles are Arial 700 at `font-size.rail-title` (a fixed 13 px, ADR-0028 option 6); the side panel uses `font-size.nav-panel-title` (21), `nav-panel-entry` (14) and `nav-heading` (11, uppercase with `letter-spacing.nav-heading`), all Arial. Nothing else uses the display face (the entry's wordmark is set at `font-size.heading`); the face has no other weight.
- Eight sizes, no others: caption, small, table (a data table's cells), body (the default, 15 px), subheading, heading, title (the page's `h1`, 27 px), display. Arial has regular and bold only: the weights `medium` (400) and `semibold` (700) exist so features name an intent, and nothing relies on a weight the face lacks; 700 for emphasis. Line heights 1.5 body, 1.3 headings, 1.2 tight (display, KPI values).
- Use the `bba-text` component (`variant`) or the matching class; features never set font sizes or families.
- Overline (field group labels, table group headers): caption size, 600, uppercase, `letter-spacing.overline`.
- **Amounts:** `font-variant-numeric: tabular-nums`, right-aligned, never wrapped. One `formatMoney`/`formatQuantity` utility (es-GT, from integer cents and thousandths, ADR-0005) replaces the prototype's ~20 formatters. The sign is shown as text (a minus), never by colour alone.
- Truncate single-line values with ellipsis only where the whole value is shown elsewhere on the page (a detail, a dialog); the full value is never only in a tooltip (UX-1). Long free values (an email, a description) wrap with `overflow-wrap: anywhere` instead.
- *Open question:* the scale is in `px`; whether to move to `rem` with a user text-size setting is decided on the artifact.

## Spacing, shape, elevation

- Spacing: 4 px base, steps in `space`; no 7, 9, 11, 13, 15. Page content padding and side-navigation widths come from `layout`.
- Radius (ADR-0020, rounded like V136's shell): `button` for buttons, `control` for inputs and selects, `card` for cards and KPI tiles, `dialog` for dialogs, `hero` for the home hero, `nav` for rail items, `full` for pills. `sm`, `md` and `lg` stay for small marks (a checkbox, a tag, a table wrapper) until a component moves to a role radius. In the navy workspace (ADR-0024) `ws` (6 px) is the buttons' and controls' radius and `lg` (8 px) the cards' and dialogs'; the class re-maps the role radii, features never pick them.
- Elevation: `sm` (table surface), `md` (drawers), `lg` (menus, popovers), `xl` (dialogs), and the V136 shadows: `card` (cards and KPI tiles at rest), `button` (the primary button), `hero`, `dialog`. Elevate with `bg-surface` plus a shadow; do not rely on borders alone in dark. A card at rest has a hairline (`border`) and the `card` shadow. The navy workspace has **no shadows** on cards and buttons; its dialogs use `ws-dialog`.

## Navy workspace

ADR-0024 (1i), as amended by UX-5 (2026-12-21): the boards and Cuentas por cobrar (customers and their approvals included) wear a second style; V231 also restyled the suppliers and the stock adjustments; those, like Cajas, are light. It is one class, `navy-workspace`, on a page's root element (or a dialog's pane: `dialogSize(size, { look: 'navy' })`), never a per-feature restyle. The class (global styles, `_base.scss`; a dialog's pane gets `navy-dialog`) re-maps tokens for everything inside it: `bg-page` → `ws-page-bg` (pages only), `border` → `ws-border`, `table-head-bg` → `ws-table-head-bg`, `radius-card` and `radius-dialog` → `lg`, `radius-button` → `ws`, `radius-control` → `ws-control` (11 px; the boards' frame squares it to `ws`, as V231's boards), `control-height` → `ws-control-height` (36 px), `shadow-card` and `shadow-button` → none, `shadow-dialog` → `ws-dialog`, and (stage 5b, the user's "match V231", 2026-12-08) the accent: `accent`, `accent-top`, `accent-text` → `ws-accent`, `on-accent` → `on-ws-accent`, `bg-selected` → `ws-selected-bg` (V231's workspace has no blue: its tabs, confirm and chosen items are navy; in dark a light blue, as the navy vanishes on the dark surface). Material's overrides are declared on `<body>` and a custom property's `var()` resolves where it is declared, so `_material.scss` emits the overrides again inside both classes (a field's vertical padding is what 36 px leaves its text line, and a select's line and arrow box are set to that text line, not Material's 24 px, so a select measures 36 px like a text field or a date field), and sets the filled button to `ws-action`/`on-ws-action` on a page; in a dialog the filled confirm is the re-mapped accent (V231's navy "Guardar solicitud"; `dialogs.md`). The focus ring keeps `focus-ring` (ADR-0024, deviation 5). The components switch to their navy variant themselves (`:host-context(.navy-workspace)`, `components.md`). The shell's content area takes `ws-page-bg` around such a page (`.mat-drawer-content:has(.navy-workspace)`). A confirmation through `ConfirmDialogService` asked on a navy screen (or from its dialog) opens as a navy dialog. Other overlays (a select's open panel, the date picker's calendar, a toast) keep Look A: they read the theme's primary, and V231 measured none.

Exception to "never a left colour edge": a navy-workspace KPI tile carries V231's 4 px navy rule on its left. It is the same on every tile, a frame and never a state.

## Density

Two heights in `density`, both used on one screen, never chosen by a feature:

| Variable | Default for | Value |
|---|---|---|
| `--control-height` | buttons, inputs, selects (forms are **comfortable**) | `density.comfortable.control-height` |
| `--control-height-compact` | controls inside a filters bar, a table cell or a toolbar | `density.compact.control-height` |
| `--row-height` | table rows, menu items (tables are **compact**) | `density.compact.table-row` |
| `--row-height-comfortable` | lists with a two-line item, touch-first screens | `density.comfortable.table-row` |

A feature never writes `height`, `min-height`, `font-size` or `line-height` in px; the only `px` allowed in feature styles are 1 px and 2 px hairlines. A user-level density switch and a large-text setting are open questions, not planned.

## Motion

`fast` for hover and colour, `base` for most UI, `slow` for panels; one easing. `prefers-reduced-motion: reduce` disables animation globally; never convey state by motion alone. No hover "lift" (`translateY`) on buttons or cards: hover changes colour only.

## Layering, breakpoints, icons

- Z-index only from the `z-index` scale; Material/CDK overlays manage their own stacking. No raw numbers.
- Breakpoints: xs ≤599, sm ≤959, md ≥960, lg ≥1280, xl ≥1600 (wide accounting grids). Same ranges in the SCSS mixins (`bp.down(xs|sm)`, `bp.up(md|lg|xl)`) and CDK `BreakpointObserver`; no literal widths in features (`responsive.md`).
- Icons: Material Symbols Outlined via `mat-icon`, self-hosted subset listed in `web/projects/web/src/index.html` and fetched by `npm run icons:fetch` (decided, ADR-0008); weight 400, `FILL=1` only on the active navigation item; sizes from `icon-size`; decorative icons `aria-hidden="true"`; icon-only controls carry an accessible name. The canonical names are in `components.md`, "Icons". The prototype's letter-abbreviation and Unicode glyph icons are not ported.

## Where a new token goes

| Kind | Where in `tokens.json` | Then |
|---|---|---|
| A colour | `themes.light` **and** `themes.dark` (same name), `prototype` note if it comes from the base block | add the pairs it must pass to `pairs`; run the script; `--inventory` into this file; describe its role above |
| A size, radius, shadow, duration, z-index, icon size | `scale.<family>` | `--inventory` into this file; describe its use above |
| A density-dependent height | `scale.density.comfortable` and `.compact` | the table in "Density" |
| A breakpoint | `scale.breakpoint` | the SCSS mixin and the `BreakpointObserver` map in the same change |
| A Material size or colour | nowhere: a `mat.*-overrides` entry in the global overrides reading an existing token | nothing else; features never touch Material internals |

A token wanted by one screen is a smell: use an existing one, or take it to the artifact for a decision. A token never leaves `tokens.json` without a note here under "Retired" so the audit can flag its old name.

Retired: none. Changed values: `border-control` light `#7A93AD` → `#758EA8` and `chart-negative` (orange → red), ADR-0024.

## Token inventory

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
