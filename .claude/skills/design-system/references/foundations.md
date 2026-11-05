# Foundations

Source of truth for every value: [`tokens.json`](tokens.json). This file explains what each token is for and the rules for using it; it does not repeat the values. A token change goes through `tokens.json` first, then `python3 -I .claude/skills/design-system/scripts/contrast-check.py` must pass.

CSS variables are generated from `tokens.json` and named after the token (`--bg-page`, `--text-primary`, `--space-4`, `--radius-md`); they are never edited by hand and no other variable names exist. Angular Material reads its own `--mat-sys-*` colours from a Material 3 theme generated from the brand colours (`ng generate @angular/material:theme-color`); features never use `--mat-sys-*`.

Status: values for light come from the prototype's original base block; dark values and everything marked *Proposed* are new and need the user's confirmation.

## Theming

- `body.light-theme` / `body.dark-theme`, set at startup by a `ThemeService` (first visit follows `prefers-color-scheme`, then the user's choice is remembered), so every page including login has tokens.
- Light and dark define exactly the same token names (the script fails if they differ).
- Print uses the light theme.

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

Meaning: success = completed, paid, active, approved, balanced (*cuadra*); warning = pending, due, needs attention; danger = failed, rejected, unbalanced (*descuadra*), destructive; info = in progress, automatic. Always pair colour with text or an icon.

Rules: no hex, `rgb()` or named colours in feature styles (only `transparent`); no `var(--token, #fallback)`; for a tint of an arbitrary token use `color-mix(in srgb, var(--token) 12%, transparent)`.

## Typography

- One family, Inter, self-hosted (decided, ADR-0008; the prototype loads no web font and uses 19 stacks): `font-family.body` in the tokens. Monospace is only for account codes and similar identifiers.
- Seven sizes, no others: caption, small, body (the default, dense ERP size), subheading, heading, title, display. Weights 400/500/600/700; 600 for emphasis. Line heights 1.5 body, 1.3 headings.
- Use the `bba-text` component (`variant`) or the matching class; features never set font sizes.
- Overline (field group labels): caption size, 600, uppercase, positive letter spacing.
- **Amounts:** `font-variant-numeric: tabular-nums`, right-aligned, never wrapped. One `formatMoney`/`formatQuantity` utility (es-GT, from integer cents and thousandths, ADR-0005) replaces the prototype's ~20 formatters.
- Truncate single-line values with ellipsis and a tooltip carrying the full value.

## Spacing, shape, elevation

- Spacing: 4 px base, steps in `space`; no 7, 9, 11, 13, 15.
- Radius: the original sharp character: `sm`/`md` for controls and cards, `lg` for dialogs, `full` for pills.
- Elevation: `sm` (table surface), `md` (cards on hover, drawers), `lg` (menus, popovers), `xl` (dialogs). Elevate with `bg-surface` plus a shadow; do not rely on borders alone in dark.

## Motion

`fast` for hover and colour, `base` for most UI, `slow` for panels. `prefers-reduced-motion: reduce` disables animation globally; never convey state by motion alone.

## Layering, breakpoints, density, icons

- Z-index only from the `z-index` scale; Material/CDK overlays manage their own stacking. No raw numbers.
- Breakpoints: xs ≤599, sm ≤959, md ≥960, lg ≥1280, xl ≥1600 (wide accounting grids). Same ranges in SCSS and CDK `BreakpointObserver`.
- Density: forms comfortable, tables compact by default (`density` in the tokens); a user-level switch is optional later.
- Icons: Material Symbols Outlined via `mat-icon`, self-hosted subset (decided, ADR-0008; same as residentialview-web); sizes from `icon-size`; decorative icons `aria-hidden="true"`. The prototype's letter-abbreviation and Unicode glyph icons are not ported.
- Layout: side navigation width from `layout`; content padding from `layout`.
