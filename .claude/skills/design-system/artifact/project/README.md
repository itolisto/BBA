BBA CORE is a multi-tenant cloud ERP for Guatemalan companies: accounting, partners, purchasing, sales and electronic invoicing (FEL), treasury, inventory, assets and payroll, with SAT and Banguat integrations. Its users are accountants, buyers, treasurers and approvers who spend the day in dense tables of amounts. The interface is in Spanish (es-GT), amounts are in quetzales, dates read `DD/MM/YYYY`.

The look is the prototype's original one: warm paper surfaces, navy ink, a gold accent used sparingly, blue for debit and red for credit, four status colours with their tints, sharp 3 to 4 px corners and a dense 14 px body. Light and dark are both first-class; print stays light. The later prototype patches that turned the product blue, the fullscreen module takeovers, the browser `alert()`/`confirm()` feedback and the fourteen button families were not ported.

## Voice

- Spanish, sentence case, concrete verbs: "Guardar cambios", "Anular partida", "Cerrar período". Never "OK", "Sí" or "Confirmar" on a destructive button.
- Domain words as the accountant says them: partida, póliza, debe/haber, cuadra/descuadra, período, proveedor, NIT, DTE. One Spanish word per idea.
- An error says what went wrong and what to do next; it never shows a bare code. A success message is one sentence in the past tense.
- No exclamation marks, no emoji, no marketing superlatives.

## Using this system

- Set every colour from a token; text is `text-primary` or `text-secondary`, gold text is `accent-text` (never `accent`), `text-muted` only on icons, placeholders and disabled controls. Each colour token's note names where it is used; every text-on-surface pair below is proven at 4.5:1 in both themes.
- Set type with the text styles (`body` is the default; `caption` the floor; `display` only for a KPI value or a page title). Amounts are tabular, right-aligned and never wrap.
- Space with the `space-*` steps (4 px base), shape with `radius-sm`/`radius-md` for controls and cards, `radius-lg` for dialogs, `radius-full` for pills. Elevate only what floats.
- Gold means "yours, here, chosen": the active menu item's rule, the page-title rule, a selected row. A status colour means the state of a thing and always comes with its word. Debit blue and credit red appear only on amounts in accounting views.

## Foundations

Source of truth for every value: `tokens.json`. This file explains what each token is for and the rules for using it; it does not repeat the values. A token change goes through `tokens.json` first, then `python3 -I .claude/skills/design-system/scripts/contrast-check.py` must pass and the inventory at the end of this file is regenerated (`--inventory`).

Status: light values come from the prototype's original base block (`docs/prototype/…V52….html` L11-23); dark values and everything marked *Proposed* are new and are being decided on the Design System artifact (`SKILL.md`, "Polishing in Claude Design").

### Theming

- `body.light-theme` / `body.dark-theme`, set at startup by a `ThemeService` (first visit follows `prefers-color-scheme`, then the user's choice is remembered), so every page including login has tokens. Without the body class every colour token is undefined: the service is provided in `app.config.ts`, never per feature.
- Light and dark define exactly the same token names (the script fails if they differ).
- Angular Material reads its own `--mat-sys-*` colours from a Material 3 theme generated from the brand colours (`ng generate @angular/material:theme-color --primary-color=<brand> --neutral-color=<text-muted> --error-color=<danger> --is-scss --directory=projects/ui/src/styles/`, run in `web/`), scoped under the two body classes in `web/projects/ui/src/styles/_material.scss`. Regenerate it when `brand`, `text-muted` or `danger` change. Features never use `--mat-sys-*`; Material components are re-skinned once through `mat.*-overrides` token APIs that read our tokens.
- Print uses the light theme (`patterns.md`, "Print").
- CSS variables are generated from `tokens.json` and named as the inventory below lists them; they are never edited by hand and no other variable names exist. The generated file is `web/projects/ui/src/styles/_tokens.scss` (`python3 -I .claude/skills/design-system/scripts/export-css.py`; `--check` fails when it is stale).

### Colour roles

| Role tokens | Use |
|---|---|
| `bg-page`, `bg-surface`, `bg-sunken`, `bg-selected` | Page, cards/dialogs/menus/table surface, table header and row hover, selected row |
| `text-primary`, `text-secondary` | Body and headings; labels and supporting text (both AA on every `bg-*`) |
| `text-muted` | Icons, placeholders, disabled text. Fails 4.5:1: never body text |
| `border`, `border-strong` | Hairlines and card outlines (decorative) |
| `border-control` | Boundary of inputs, selects, checkboxes, buttons (3:1) |
| `brand`, `on-brand` | Primary button fill and its text; the navigation background in light |
| `accent`, `accent-light`, `on-accent` | Gold fills, rules, selected-item borders; text placed on a gold fill |
| `accent-text` | Gold-coloured **text** and links (AA); never `accent` for small text |
| `debit`, `credit` | Amount columns and totals in accounting views |
| `success`, `danger`, `warning`, `info` (+ `-bg` tint) | Status text/icons/borders, and their tinted backgrounds. `on-solid` is the text on a filled status colour |
| `focus-ring`, `focus-ring-on-dark` | The one focus indicator (light surfaces; navigation) |
| `nav-*` | Side navigation background, text, muted group labels, active item |
| `tooltip-bg`, `tooltip-text` | Inverted tooltip |
| `chart-series-1`, `chart-series-2`, `chart-positive`, `chart-negative`, `chart-seq-1` … `chart-seq-5` | Data marks of `bba-column-chart` and `bba-bar-chart` only ("Chart colours", below); never text, never a status |

Meaning: success = completed, paid, active, approved, balanced (*cuadra*); warning = pending, due, needs attention; danger = failed, rejected, unbalanced (*descuadra*), destructive; info = in progress, automatic. Always pair colour with text or an icon (`accessibility.md`).

#### One colour, one meaning

- **Gold (`accent*`) = "yours / here / chosen":** the active navigation item's rule, the page-title rule, the selected row or tree node (`bg-selected` plus a cue that is not colour), the `accent` button variant for the one primary action a gold screen needs. Never a status.
- **Status colour = the state of a thing**, through `bba-status-tag` in tables and lists; on a card that already carries a colour the state is written in words.
- **Debit/credit colour = the side of an amount**, only in accounting views (`bba-amount`); a plain total is `text-primary`.
- **A card has one background.** Never a tinted card plus a status tag plus a filled button.

#### Rules

- No hex, `rgb()` or named colours in feature styles (only `transparent`); no `var(--token, #fallback)`; for a tint of an arbitrary token use `color-mix(in srgb, var(--token) 12%, transparent)`.
- Contrast is proven by the script, not by eye: every pair in `tokens.json` `pairs` is checked in both themes on every run; `--report` prints the ratios. A new text-on-surface combination is added to `pairs` before it is used.
- Never a left colour edge on a card, row or menu item: the active item is marked by its gold rule under the label and `nav-active-bg`, a selection by `bg-selected`.

#### Chart colours

Added 2026-12-01 with slice 11b (ADR-0008, amendment of 2026-12-01). Charts follow the `dataviz` method: the form first, then each colour by its job. Gold, the status colours and debit/credit already have one meaning each and are never a series. The values are steps of the `dataviz` skill's documented palette (its `references/palette.md`), chosen for BBA's card surface (`bg-surface`, where every chart sits) and validated there.

| Token | Job | Used for |
|---|---|---|
| `chart-series-1` (aqua) | categorical | Net sales and income: the columns of "Ventas y resultado por mes" and "Comparación de años", the bars of "Ingresos por región" (one colour for every bar: the regions are not ordered) |
| `chart-series-2` (blue) | categorical | The result: the line over the monthly columns, the second column of each year |
| `chart-positive` (blue), `chart-negative` (orange) | diverging | The two arms of a diverging bar chart (the result by dimension): above zero and below it. The neutral midpoint is the zero line in `border-strong`; red is not a pole, since it means danger |
| `chart-seq-1` … `chart-seq-5` (one blue) | ordinal | Ordered categories, one step each in order: the aging buckets, Corriente (`seq-1`) to Más de 90 (`seq-5`). The anchor flips in dark: `seq-1` is the step nearest the surface in both themes |

Chart chrome reuses tokens: gridlines `border` (hairline), the axis and the zero line `border-strong`, tick labels and value labels `text-secondary`, a legend's or the tooltip's text `text-primary` and `text-secondary`, the tooltip `tooltip-bg` and `tooltip-text`, a focused mark `focus-ring`. Text never wears a chart colour: a series is named by a swatch or a line key beside its text. A chart colour is never the only way to read a value: the legend (two series or more), the labels, the tooltip and "Ver tabla" carry it (`accessibility.md`, "Charts").

**Validated 2026-12-01** with the `dataviz` skill's `scripts/validate_palette.js` against `bg-surface` (light `#FFFFFF`, dark `#111F36`); the three categorical and diverging hues as one set with `--pairs all`, since they appear across the same pages; every check passes, no WARN:

| Run | Light (`#FFFFFF`) | Dark (`#111F36`) |
|---|---|---|
| `series-1`, `series-2`, `negative`, `--pairs all` | band, chroma PASS; CVD worst 8.4 (protan, orange↔aqua); normal-vision worst 21.6 (blue↔aqua); contrast all ≥ 3:1 | band, chroma PASS; CVD worst 9.4 (deutan, orange↔aqua); normal-vision worst 20.9; contrast all ≥ 3:1 |
| `series-1`, `series-2` (adjacent) | CVD 20.6, normal 21.6, all PASS | CVD 19.6, normal 20.9, all PASS |
| `positive`, `negative` (adjacent) | CVD 24.7, normal 33.6, all PASS | CVD 26.8, normal 31.8, all PASS |
| `seq-1` … `seq-5`, `--ordinal` | monotone, every ΔL ≥ 0.06, light end 2.11:1, hue spread 3°: PASS | monotone, every ΔL ≥ 0.06, light end 2.04:1, hue spread 3°: PASS |

Their distance from the colours that keep another meaning (normal-vision ΔE, the validator's measure): aqua is 15.4 / 16.2 from `success` and 15.2 / 18.8 from `accent` (light / dark); blue is 13.1 / 16.0 from `debit` and 14.8 / 16.6 from `info`; orange is 12.5 / 16.3 from `accent` and 19.6 / 13.9 from `danger`. The pairs under 15 never share a meaning on a screen: debit and credit are drawn only in accounting views, which have no chart; a status always carries its word (`bba-status-tag`); gold is a rule, a fill or a border, never a data mark. `contrast-check.py` holds each chart colour's pair on `bg-surface`: 3:1 for the series and the diverging arms (WCAG 1.4.11), 2:1 for the ordinal steps (the `dataviz` light-end floor; each value is also in the tooltip and the table view, and the agings' in their tiles).

### Typography

- One family, Inter, self-hosted (decided, ADR-0008; the prototype loads no web font and uses 19 stacks): `font-family.body`. Monospace (`font-family.mono`) only for account codes, NIT, document numbers and similar identifiers.
- Seven sizes, no others: caption, small, body (the default, dense ERP size), subheading, heading, title, display. Weights 400/500/600/700; 600 for emphasis. Line heights 1.5 body, 1.3 headings, 1.2 tight (display, KPI values).
- Use the `bba-text` component (`variant`) or the matching class; features never set font sizes or families.
- Overline (field group labels, table group headers): caption size, 600, uppercase, `letter-spacing.overline`.
- **Amounts:** `font-variant-numeric: tabular-nums`, right-aligned, never wrapped. One `formatMoney`/`formatQuantity` utility (es-GT, from integer cents and thousandths, ADR-0005) replaces the prototype's ~20 formatters. The sign is shown as text (a minus), never by colour alone.
- Truncate single-line values with ellipsis and a `bba-tooltip` carrying the full value. Long free values (an email, a description) wrap with `overflow-wrap: anywhere` instead.
- *Open question:* the scale is in `px` (the prototype's dense 14 px); whether to move to `rem` with a user text-size setting is decided on the artifact.

### Spacing, shape, elevation

- Spacing: 4 px base, steps in `space`; no 7, 9, 11, 13, 15. Page content padding and side-navigation widths come from `layout`.
- Radius: the original sharp character: `sm`/`md` for controls and cards, `lg` for dialogs, `full` for pills.
- Elevation: `sm` (table surface), `md` (cards on hover, drawers), `lg` (menus, popovers), `xl` (dialogs). Elevate with `bg-surface` plus a shadow; do not rely on borders alone in dark. Cards at rest have a hairline (`border`) and no shadow.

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

Retired: none yet.

### Token inventory

The audit (`scripts/design-audit.sh`) parses the block below: a `var(--x)` in feature code that is not here and not defined in the same file is a violation. It is **generated** by `python3 -I scripts/contrast-check.py --inventory` and checked by `--check-inventory`; never edit it by hand. Mapping (`css_variables()` in the script): theme colours keep their name (`--bg-page`); scale families are prefixed `--font-`, `--font-size-`, `--font-weight-`, `--line-height-`, `--letter-spacing-`, `--space-`, `--radius-`, `--shadow-`, `--z-`, `--motion-`, `--icon-`, `--focus-`; `layout` keys are bare (`--sidenav-width`); density emits the four variables of the "Density" table; breakpoints are not CSS variables.

<!-- tokens:start -->
```
--accent
--accent-light
--accent-text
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
--font-mono
--font-size-body
--font-size-caption
--font-size-display
--font-size-heading
--font-size-small
--font-size-subheading
--font-size-title
--font-weight-bold
--font-weight-medium
--font-weight-regular
--font-weight-semibold
--icon-2xl
--icon-lg
--icon-md
--icon-sm
--icon-xl
--info
--info-bg
--letter-spacing-overline
--letter-spacing-title
--line-height-body
--line-height-heading
--line-height-tight
--motion-base
--motion-easing
--motion-fast
--motion-slow
--nav-active-bg
--nav-active-text
--nav-bg
--nav-text
--nav-text-muted
--on-accent
--on-brand
--on-solid
--radius-full
--radius-lg
--radius-md
--radius-sm
--row-height
--row-height-comfortable
--shadow-lg
--shadow-md
--shadow-sm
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
--success
--success-bg
--text-muted
--text-primary
--text-secondary
--tooltip-bg
--tooltip-text
--warning
--warning-bg
--z-base
--z-drawer
--z-dropdown
--z-header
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
| `font-weight` | regular 400, medium 500, semibold 600, bold 700 | 600 for emphasis, 700 for titles and figures. |

## Contrast proofs (generated by scripts/contrast-check.py)

Every pair the system relies on, in both themes. A pair below its minimum fails the build.

| Foreground | Background | Min | Claro | Oscuro | Note |
|---|---|---|---|---|---|
| `text-primary` | `bg-page` | 4.5 | 13.89 | 14.82 |  |
| `text-primary` | `bg-surface` | 4.5 | 15.14 | 13.48 |  |
| `text-primary` | `bg-sunken` | 4.5 | 12.59 | 15.67 |  |
| `text-primary` | `bg-selected` | 4.5 | 12.50 | 11.75 |  |
| `text-secondary` | `bg-page` | 4.5 | 7.11 | 9.85 |  |
| `text-secondary` | `bg-surface` | 4.5 | 7.75 | 8.96 |  |
| `text-secondary` | `bg-sunken` | 4.5 | 6.45 | 10.42 |  |
| `text-secondary` | `bg-selected` | 4.5 | 6.40 | 7.81 |  |
| `danger` | `bg-sunken` | 4.5 | 5.88 | 7.95 | a loss in a report row under hover (UC-REP-002) |
| `text-muted` | `bg-surface` | 3.0 | 3.44 | 5.02 | non-text and placeholders only |
| `border-control` | `bg-surface` | 3.0 | 3.66 | 3.20 | control boundary, WCAG 1.4.11 |
| `border-control` | `bg-page` | 3.0 | 3.36 | 3.52 | control boundary, WCAG 1.4.11 |
| `on-brand` | `brand` | 4.5 | 15.14 | 10.56 |  |
| `on-accent` | `accent` | 4.5 | 5.11 | 7.56 |  |
| `accent-text` | `bg-page` | 4.5 | 5.70 | 10.10 |  |
| `accent-text` | `bg-surface` | 4.5 | 6.22 | 9.19 |  |
| `accent-text` | `bg-selected` | 4.5 | 5.13 | 8.01 |  |
| `debit` | `bg-page` | 4.5 | 6.36 | 8.56 |  |
| `debit` | `bg-surface` | 4.5 | 6.94 | 7.79 |  |
| `credit` | `bg-page` | 4.5 | 6.98 | 8.13 |  |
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
| `focus-ring` | `bg-page` | 3.0 | 6.36 | 10.10 |  |
| `focus-ring` | `bg-surface` | 3.0 | 6.94 | 9.19 |  |
| `focus-ring` | `bg-sunken` | 3.0 | 5.77 | 10.69 |  |
| `focus-ring-on-dark` | `nav-bg` | 3.0 | 8.82 | 10.69 |  |
| `nav-text` | `nav-bg` | 4.5 | 9.88 | 12.52 |  |
| `nav-text-muted` | `nav-bg` | 4.5 | 5.94 | 7.52 |  |
| `nav-active-text` | `nav-active-bg` | 4.5 | 11.56 | 16.45 |  |
| `tooltip-text` | `tooltip-bg` | 4.5 | 15.14 | 14.82 |  |
| `text-primary` | `success-bg` | 4.5 | 13.23 | 11.69 | bba-banner body |
| `text-primary` | `danger-bg` | 4.5 | 13.27 | 13.05 | bba-banner body |
| `text-primary` | `warning-bg` | 4.5 | 13.70 | 11.52 | bba-banner body |
| `text-primary` | `info-bg` | 4.5 | 13.08 | 12.17 | bba-banner body |
| `text-secondary` | `warning-bg` | 4.5 | 7.01 | 7.66 | bba-banner supporting line (412 notice) |
| `nav-text` | `nav-active-bg` | 4.5 | 7.55 | 10.74 | sidenav item on hover |
| `nav-active-text` | `nav-bg` | 4.5 | 15.14 | 19.18 | company and user name in the sidenav |
| `chart-series-1` | `bg-surface` | 3.0 | 3.41 | 4.84 | chart mark on its card (WCAG 1.4.11; dataviz check 5); ranked bars |
| `chart-series-2` | `bg-surface` | 3.0 | 4.42 | 4.53 | chart mark on its card; a 2 px line |
| `chart-positive` | `bg-surface` | 3.0 | 4.42 | 4.53 | diverging bar on its card |
| `chart-negative` | `bg-surface` | 3.0 | 3.20 | 4.25 | diverging bar on its card |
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
- One `title` per page (the `h1`), with the gold rule under the header: the same gesture as the active navigation item. Sections inside the page use `bba-text variant="section"`.
- Header actions: at most one `filled`, plus `outlined` secondaries; three or more go into a `more_vert` menu. On phones they stack full width.

### Breadcrumbs and back navigation

- **Top-level pages** (a sidenav entry) have no breadcrumbs and no back arrow. **Nested pages** (a record, a sub-page of a record) have both.
- The trail is the information hierarchy from the sidenav root, not click history; crossing into another section starts a new trail. The root crumb reads exactly like the menu entry; middle crumbs are links; the last crumb is the current page with `aria-current="page"`.
- The back arrow goes to the parent crumb through the router, never `history.back()`. Entity names fall back to the page's title key while loading. Phones show only the parent crumb.

### Forms and validation

- Fields use `bba-field` with a label, never a placeholder as label. Required is the `required` validator, shown by the field.
- Client validation shows a translated message by validator key. A request failure shows the API error `code` (and `fieldErrors[]` per field, each with its own code and `params`), translated from the catalogue. Unknown code: generic message plus the `traceId`, treated as a bug (`web/CLAUDE.md`).
- Money and quantity fields hold integers (cents, thousandths) in the model; the user sees formatted es-GT text. Dates are ISO in the model, `DD/MM/YYYY` on screen.
- `.form-stack` for a vertical form (gap `space.3`), `.form-row` for related short fields side by side (collapses at xs). Group long forms under `bba-text variant="section"`.
- Save buttons show `[loading]` and disable while the request runs; the form is not cleared on error. Every submit handler starts with the in-flight guard (`dialogs.md`).
- A value the user can never edit in this context is shown as text in a `bba-key-value`, not as a disabled input.

### List screens

- Layout: `bba-page-header`, then `bba-filters-bar` (`bba-search` first, then `bba-select` filters, then Clear filters when any is active, then Export/Refresh on the right), then `bba-table` with its paginator inside the surface.
- Sorting is server-side on the endpoint's whitelisted columns; the default order comes from the API and the UI shows it (`backend/CLAUDE.md`, "Lists always have a sort"). Sort and filters live in the URL so a view can be shared and reloaded.
- Counts come from the stored counter or `hasNext` per the use case's `**Counts:**` line (`backend/CLAUDE.md`, "Counts"); never show a total the API does not return.
- Any filter change resets the page; after a reload that lands past the end, step back to the last real page.
- Row actions in a `bba-menu` (destructive last, after a divider); bulk actions appear when rows are selected and state the count.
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

As built for the home page "Inicio" and the board (slice 11a-2, 2026-11-30): each region that has its own request (the tiles of UC-REP-003, the card "Por atender" of UC-REP-004) owns its spinner and its `bba-error-state` with retry, so a slow or failing one never holds up the other; within one answer the tiles share their region's state (there is no per-tile skeleton yet). Tiles sit in sections under a `bba-text`-sized `h2` with the section's "Preliminar" tag and its links to the reports; the grid is `repeat(auto-fill, minmax(min(15rem, 100%), 1fr))` (one column on a phone). A tile the API did not send (BR-REP-008) is left out, never shown as zero; a margin or a ratio with no value reads "—" with no tag; a level is a status tag in words (Sano, Atención, Riesgo), never colour alone. Money is a formatted string "Q 1,234.56" in the tile's value (`bba-kpi-tile` takes text; `bba-amount` in a tile is not built yet, `components.md`). A board or control centre that prints uses the reports' print layout (`Print`, below); the home page does not print. Links from one dashboard to the others sit in a "Ver también" row: a `nav` with a caption-sized heading in `text-secondary` and the links inline, wrapping on a phone, shown only to who may open them (the home page, for `report.read`; fix round of slice 11a-2).

### Settings pages

A single column of at most 720 px, one `bba-card` per group with a heading and description, the form in `.form-stack`, each card with its own Save enabled when that group is dirty and valid, a toast on success. Display preferences (theme) apply immediately without Save. A "Zona de riesgo" card closes the page.

### Sign-in

Tenant-neutral: the product name in plain type (no logo exists yet), the form in `bba-field`s, the error code translated, lockout and MFA states from ADR-0006. No demo user buttons (the prototype's are dropped). Fields and the button are `--control-height`; the submit is `fullWidth`.

### Print

Books, statements and invoices use the print layout: light theme, `@page` size per document, folio and "Página x / y", repeating table header, no UI chrome. Letter portrait by default; a book too wide for it (the purchases and sales books) puts the global class `.print-landscape` on its page's host and prints on letter landscape (`_print.scss`, since 2026-11-30). Print is generated from the same data as the screen, not a separate formatting path and never a pop-up window.

## Open questions for this round

Decide these on this page (a comment on the token, card or paragraph); the repository is updated from the decision and the page republished.

1. **Type scale in px or rem.** The scale is the prototype's dense 14 px body in `px`. ResidentialView moved to `rem` with a user text-size setting. Keep px (fixed, dense) or move to rem (user-scalable)?
2. **One density or two.** Today: forms comfortable (40 px controls), tables compact (32 px rows), both on one screen, no user switch. Add a user-level density setting?
3. **Corner radius.** The prototype's 3 and 4 px sharpness is kept (`radius-sm`, `radius-md`), dialogs 8 px. Keep the sharp character or soften?
4. **The dark palette.** Every dark value is new (the prototype had no dark mode) and has only been seen on this page. Navy-black surfaces with paper-coloured text, gold brightened for contrast: approve, or change the direction?
5. **Gold: fills or rules only.** The `accent` button variant (gold fill) exists for the one action a gold screen needs (sign-in, approve). Keep gold fills, or restrict gold to rules, selection and text?
6. **Side navigation width.** 240 px expanded, 56 px collapsed (the prototype used 240, 274, 304 and 276 across patches). Confirm 240 / 56.
7. **Dialog widths.** sm 400 / md 560 / lg 720 / xl 960 (the prototype used one 620 px modal, later 780, 1060 and 1500). Confirm, or follow the prototype's larger widths?
8. **Spanish register.** «usted» ("Revise su conexión") or impersonal ("No se pudo guardar") for instructions and errors?
9. **Charts library.** Decided by the user on 2026-12-01 (ADR-0008, amendment of 2026-12-01): no library; our own SVG components `bba-column-chart` and `bba-bar-chart`, with the chart tokens `chart-*`. Closed.
