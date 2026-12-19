# Accessibility (WCAG 2.2 AA)

The bar is AA everywhere: contrast, keyboard, focus, names, semantics. Ratios are never estimated: every colour pair the system relies on is listed in `tokens.json` `pairs` and checked in both themes by `scripts/contrast-check.py` on every change (`--report` prints the table).

## Contrast

- Text ≥ 4.5:1; large text (≥ 24 px, or ≥ 18.66 px bold) ≥ 3:1; UI component boundaries, focus indicators and meaningful icons ≥ 3:1.
- Verified pairs (both themes): `text-primary` and `text-secondary` on every `bg-*`; `accent-text` on every `bg-*` and on `bg-selected`; `debit`, `credit`, `success`, `danger`, `warning`, `info` on `bg-surface` and `bg-page`, and each status on its own `-bg` tint; `on-brand` on `brand`; `on-accent` on `accent`; `on-solid` on every filled status; `nav-text`, `nav-text-muted`, `nav-active-text` on their navigation grounds; `tooltip-text` on `tooltip-bg`; `focus-ring` (3:1) on `bg-page`, `bg-surface`, `bg-sunken`; `focus-ring-on-dark` on `nav-bg`; `border-control` (3:1) on `bg-surface` and `bg-page`; the chart colours on `bg-surface` (3:1 for the series and the diverging arms, 2:1 for the ordinal steps; "Charts", below).
- **Fails as text, by design:** `text-muted` (icons, placeholders, disabled only), `accent` (the action blue's fills, marks and focus; text uses `accent-text`), `border` and `border-strong` (decorative hairlines, never the only edge of a control).
- Disabled is never opacity: `text-muted` on `bg-sunken` with the outline kept.
- A new pair is added to `tokens.json` before the colours are combined on a screen; the script, not a reviewer's eye, says whether it passes.

## Keyboard and focus

- Everything clickable is a `<button>`, an `<a>` or a Material control. A clickable row has `tabindex="0"`, handles Enter and Space in a handler that returns early when `event.target !== event.currentTarget` and calls `preventDefault()`, and stops propagation from its inner menu trigger.
- One focus indicator: `focus-ring` (`focus-ring-on-dark` on the navigation) at `focus.ring-width` and `focus.ring-offset`, negative offset inside rows and cards; never removed without a replacement. It is never also the selection mark.
- Dialogs trap focus, open on the first field and return focus to the trigger (`dialogs.md`). Drawers do the same.
- `bba-tree-table` (chart of accounts): `role="tree"`, arrow keys move and expand/collapse, Home/End, type-ahead on the account code; the selected node is `aria-selected`.
- `bba-table`: sortable headers carry `aria-sort`; the row menu is a native `<button mat-icon-button [matMenuTriggerFor]>` so `aria-expanded`/`aria-haspopup` land on the focusable element.
- Tab order follows visual order; no positive `tabindex`. A skip link ("Ir al contenido") is the first focusable element of the shell.

## Names and semantics

- Icon-only controls carry a translated name (`bba-button ariaLabel`, `[attr.aria-label]="'key' | translate"` on menu triggers). Decorative icons get `aria-hidden="true"`, including the one inside `.form-error`.
- Every field has a real label (`bba-field`); hints and errors are linked by `aria-describedby`; request errors use `role="alert"`; loading regions use `role="status"` (built into `bba-spinner`, `bba-empty-state`, `bba-error-state`).
- One `h1` per page (`bba-page-header`), then h2 sections and h3 card headings in order; use `bba-text as="…"` instead of skipping levels for looks.
- The side menu is a non-modal disclosure (ADR-0028): a group's header is a `button` with `aria-expanded` and `aria-controls` naming its panel, the panel a `nav` labelled by its title with no focus trap (Tab leaves it into the page); opening moves focus to the first entry, Escape, ArrowLeft and the back button return it to the header, ArrowUp and ArrowDown walk and wrap; a submenu's trigger is a `button` with `aria-expanded` and `aria-controls` naming its second panel (a `nav` labelled by its title, no focus trap): it opens with a click, Enter, Space or ArrowRight and moves focus to its first entry, and Escape, ArrowLeft and its back button close only it and return focus to the trigger (the first panel closes on the next Escape); the group of the current page is marked by `data-current` and hidden text, not by weight or colour alone. The active navigation item carries `aria-current="page"`; a filter-rail button `aria-pressed`; a selected row or card `aria-selected` or `aria-checked`; a switch is `role="switch"` with its state word visible.
- Tables are real tables (`mat-table` on a `<table>`) with header cells; the totals row is a `tfoot`.
- Status is never colour alone: tags carry their text, amounts carry a sign and a word where it matters ("saldo a favor"), the balanced/unbalanced indicator says "Cuadra" / "Descuadra Q 0.05".
- Images and the brand mark have `alt` (empty when decorative).

## Charts

`bba-column-chart` and `bba-bar-chart` (`components.md`, "Charts"), designed and built 2026-12-01:

- The plot is one SVG with `role="img"` and an accessible name from the card's heading and the cut ("Ventas y resultado por mes, del 01/01/2026 al 17/11/2026"). Over it lies an HTML layer of category bands (`role="list"`, each band a `listitem`) that the keyboard reaches; each band is named with its category and figures ("nov: Ventas netas Q 575.00, Resultado Q 575.00"), the same text as the tooltip. In `bba-bar-chart` each row's band is named "<name>: <value's heading> <value>, <note's heading> <note>" ("Región Sur: Resultado -Q 1,850.50"); its visible names, cut with an ellipsis, are `aria-hidden`, the band carrying the whole name. There is no live region: focus lands on the named band, which a screen reader reads as it arrives (as built, 2026-12-01).
- The marks take one tab stop (a roving `tabindex` on the bands); the arrow keys move between categories (Left, Right) or rows (Up, Down, `bba-bar-chart`), Home and End to the ends, Escape hides the tooltip, with the `focus-ring` around the focused band or bar. Hover and focus show the same tooltip, the latest gesture winning (a band reached by the keyboard shows its own, not the one the pointer left); nothing is only in it.
- "Ver tabla" swaps the plot for a real table (`<table>`, header cells, the total in a `tfoot`) holding every figure the chart draws: the accessible equivalent, and the way to read a value without a pointer. Its toggle is a `bba-button` in the chart's own top row whose label says what it does ("Ver tabla", then "Ver gráfica"); it carries no `aria-pressed`, since `bba-button` has none and a pressed toggle's label should not change.
- Colour is never the only channel: a legend with each series' name for two series or more, a series' line key or swatch beside its name in the tooltip, the sign of an amount written ("-Q 1,234.00"), a diverging bar's side of the zero line. Every chart colour clears 3:1 on its card, the ordinal steps 2:1 (`foundations.md`, "Chart colours").
- `prefers-reduced-motion`: no transition when the data changes.

## Motion and time

- `prefers-reduced-motion: reduce` disables animation globally; nothing moves in data screens except colour on hover.
- Toasts stay at least 5 s (errors 8 s) with a Close action; important information is never only in a toast.
- Session expiry (ADR-0006: 15 min access, 4 h idle, 8 h absolute) is handled by the interceptor with one refresh; a sign-in prompt keeps unsaved work where it can (`web/CLAUDE.md`). No countdowns without a way to extend.

## Language

- `<html lang="es-GT">`. Spanish is the only UI language for now; domain terms follow `docs/domain/glossary.md`, Guatemalan terms (NIT, DTE, IGSS, ISR, Banguat) stay as they are (`docs/domain/guatemala.md`).
- Dates `DD/MM/YYYY`, money "Q 1,234.56" (GTQ, `es-GT`, from integer cents), quantities from integer thousandths (ADR-0005); one `formatMoney`/`formatQuantity`/`formatDate` set, never Angular's `date`/`currency` pipes with the browser locale.
- Copy is plain, sentence case, concrete verbs; an error says what to do next, never a bare code. Layouts tolerate the longer Spanish strings.
- *Open question (decided on the artifact):* the register, «usted» or impersonal, for instructions and errors.
