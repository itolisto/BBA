# Responsive

Accountants and administrators work on desktops and laptops; approvers and managers also use tablets and phones for review and approval. Every screen works from 360 px to a wide desktop, in both themes. Data-entry screens are designed desktop-first and must degrade gracefully; approval and dashboard screens are designed for the phone as well.

## Breakpoints

Values live in `tokens.json` `scale.breakpoint`; in SCSS use `@use 'breakpoints' as bp` with `bp.down(xs|sm)` / `bp.up(md|lg|xl)`, in TypeScript CDK `BreakpointObserver` with `Breakpoints.XSmall` / `Breakpoints.Small` (or the `xl` custom query for wide grids). No other widths anywhere.

| Name | Range | What changes globally |
|---|---|---|
| xs | ≤ 599 px | Content padding becomes `space.4`. `bba-page-header` stacks and its actions go full width. `bba-filters-bar` stacks. `.form-row` becomes one column. Dialogs go near full width. |
| sm | ≤ 959 px | `bba-sidenav` becomes an overlay (opened by the shell's floating menu button; no top bar since ADR-0024); its side panel (ADR-0028) is no longer beside the rail but replaces the group list inside the overlay, with "‹ Menú principal" back. `bba-table` rows become cards. The workspace filter rail becomes a row of toggle buttons above the tree and the record card becomes a `bba-drawer`. |
| md | ≥ 960 px | Side-by-side navigation, full tables, three-zone workspace. |
| lg | ≥ 1280 px | Extra grid columns on dashboards. |
| xl | ≥ 1600 px | Wide accounting grids show every column (trial balance, ledger with dimensions). |

## Tables

- Below sm, `bba-table` renders each row as a card: the primary cell is the title, every other cell a `label: value` line from its `data-label`, the row menu pinned top right, the totals row as a footer card. A missing `data-label` is an unlabelled value and the audit flags it once code exists.
- Keep phone cards readable: at most six visible fields; hide low-value columns with `BreakpointObserver` by changing the displayed columns, not with CSS.
- **Reports and numeric matrices never become cards:** books, trial balance, ledger, aging. They use `.table-scroll` (horizontal scroll inside the surface, sticky first column and sticky header) at every width.
- Amount columns keep their right alignment and `tabular-nums` in the card form.

## Layout rules

- Flex and grid with `flex-wrap`, `minmax()` and `auto-fill`; never a fixed width on a container. Fields may have a `min-width` but also `max-width: 100%`.
- Dashboard grids: `repeat(auto-fill, minmax(280px, 1fr))` with `gap: var(--space-4)`.
- Two-column record layouts (`2fr 1fr`) collapse to one column at `bp.down(sm)`, primary content first.
- Long text wraps (`overflow-wrap: anywhere` for emails, NIT, document numbers in free cells); identifiers that are one unit use `.cell-nowrap`.
- `100dvh`, never `100vh`.
- A sticky bottom action bar is allowed on long phone flows (approval review): `position: sticky; bottom: 0; z-index: var(--z-sticky); background: var(--bg-surface); box-shadow: var(--shadow-lg)`.

## Touch

- Targets of at least `density.comfortable.control-height` on approval and dashboard screens; `space.2` between adjacent targets.
- Nothing hover-only: there is no hover tooltip (UX-1); a hover-revealed action has a visible alternative (the row menu), and help is a `bba-info-tip` (a tap or a click) or a `bba-reason` line.
- The right keyboard: `inputmode="decimal"` for amounts, `inputmode="numeric"` for codes and NIT, `type="email"`, `autocomplete` on sign-in and profile forms.

## Print

Books, statements and invoices print from the same data as the screen through the print layout (`patterns.md`, "Print"), never from a pop-up window. `@media print` hides the navigation, filters and actions and uses the light theme.

## Test matrix

Before finishing: **375 px** (phone), **768 px** (tablet: sidenav overlay, cards, filters wrap) and **1280 px** (desktop), each in light and dark. Check for horizontal scroll on `body` (none allowed outside `.table-scroll`), clipped dialogs, truncated titles and unlabelled card values. Wide grids are also checked at 1600 px.
