# Foundations

Source of truth for every value: [`tokens.json`](tokens.json). This file explains what each token is for and the rules for using it; it does not repeat the values. A token change goes through `tokens.json` first, then `python3 -I .claude/skills/design-system/scripts/contrast-check.py` must pass and the inventory at the end of this file is regenerated (`--inventory`).

Status: light values come from the prototype's original base block (`docs/prototype/…V52….html` L11-23); dark values and everything marked *Proposed* are new and are being decided on the Design System artifact (`SKILL.md`, "Polishing in Claude Design").

## Theming

- `body.light-theme` / `body.dark-theme`, set at startup by a `ThemeService` (first visit follows `prefers-color-scheme`, then the user's choice is remembered), so every page including login has tokens. Without the body class every colour token is undefined: the service is provided in `app.config.ts`, never per feature.
- Light and dark define exactly the same token names (the script fails if they differ).
- Angular Material reads its own `--mat-sys-*` colours from a Material 3 theme generated from the brand colours (`ng generate @angular/material:theme-color --primary-color=<brand> --neutral-color=<text-muted> --error-color=<danger> --is-scss --directory=projects/ui/src/styles/`, run in `web/`), scoped under the two body classes in `web/projects/ui/src/styles/_material.scss`. Regenerate it when `brand`, `text-muted` or `danger` change. Features never use `--mat-sys-*`; Material components are re-skinned once through `mat.*-overrides` token APIs that read our tokens.
- Print uses the light theme (`patterns.md`, "Print").
- CSS variables are generated from `tokens.json` and named as the inventory below lists them; they are never edited by hand and no other variable names exist. The generated file is `web/projects/ui/src/styles/_tokens.scss` (`python3 -I .claude/skills/design-system/scripts/export-css.py`; `--check` fails when it is stale).

## Colour roles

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

Meaning: success = completed, paid, active, approved, balanced (*cuadra*); warning = pending, due, needs attention; danger = failed, rejected, unbalanced (*descuadra*), destructive; info = in progress, automatic. Always pair colour with text or an icon (`accessibility.md`).

### One colour, one meaning

- **Gold (`accent*`) = "yours / here / chosen":** the active navigation item's rule, the page-title rule, the selected row or tree node (`bg-selected` plus a cue that is not colour), the `accent` button variant for the one primary action a gold screen needs. Never a status.
- **Status colour = the state of a thing**, through `bba-status-tag` in tables and lists; on a card that already carries a colour the state is written in words.
- **Debit/credit colour = the side of an amount**, only in accounting views (`bba-amount`); a plain total is `text-primary`.
- **A card has one background.** Never a tinted card plus a status tag plus a filled button.

### Rules

- No hex, `rgb()` or named colours in feature styles (only `transparent`); no `var(--token, #fallback)`; for a tint of an arbitrary token use `color-mix(in srgb, var(--token) 12%, transparent)`.
- Contrast is proven by the script, not by eye: every pair in `tokens.json` `pairs` is checked in both themes on every run; `--report` prints the ratios. A new text-on-surface combination is added to `pairs` before it is used.
- Never a left colour edge on a card, row or menu item: the active item is marked by its gold rule under the label and `nav-active-bg`, a selection by `bg-selected`.

## Typography

- One family, Inter, self-hosted (decided, ADR-0008; the prototype loads no web font and uses 19 stacks): `font-family.body`. Monospace (`font-family.mono`) only for account codes, NIT, document numbers and similar identifiers.
- Seven sizes, no others: caption, small, body (the default, dense ERP size), subheading, heading, title, display. Weights 400/500/600/700; 600 for emphasis. Line heights 1.5 body, 1.3 headings, 1.2 tight (display, KPI values).
- Use the `bba-text` component (`variant`) or the matching class; features never set font sizes or families.
- Overline (field group labels, table group headers): caption size, 600, uppercase, `letter-spacing.overline`.
- **Amounts:** `font-variant-numeric: tabular-nums`, right-aligned, never wrapped. One `formatMoney`/`formatQuantity` utility (es-GT, from integer cents and thousandths, ADR-0005) replaces the prototype's ~20 formatters. The sign is shown as text (a minus), never by colour alone.
- Truncate single-line values with ellipsis and a `bba-tooltip` carrying the full value. Long free values (an email, a description) wrap with `overflow-wrap: anywhere` instead.
- *Open question:* the scale is in `px` (the prototype's dense 14 px); whether to move to `rem` with a user text-size setting is decided on the artifact.

## Spacing, shape, elevation

- Spacing: 4 px base, steps in `space`; no 7, 9, 11, 13, 15. Page content padding and side-navigation widths come from `layout`.
- Radius: the original sharp character: `sm`/`md` for controls and cards, `lg` for dialogs, `full` for pills.
- Elevation: `sm` (table surface), `md` (cards on hover, drawers), `lg` (menus, popovers), `xl` (dialogs). Elevate with `bg-surface` plus a shadow; do not rely on borders alone in dark. Cards at rest have a hairline (`border`) and no shadow.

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

Retired: none yet.

## Token inventory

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
