# Prototype audit: is there a design system in V52?

Question asked 2026-11-04: does `docs/prototype/ASTRA_V52_CAJONES_LATERALES_CORREGIDOS.html` give us the full design system (typography, sizes, colours, shapes, buttons, labels, loaders, cards, dialogs, inputs, icons)?

**Answer: no.** It has a small base kit from its first patch and about 50 patches that each restyle the same components. The design system is therefore designed (ADR-0008), keeping the prototype's original paper/navy/gold intent. Counts below come from two read-only audits of the file; the "last definition wins" rule applies throughout.

## Findings

| Area | What the prototype has |
|---|---|
| Styles | 72 `<style>` blocks; 10 redefine `:root`; one 48-line `.coa22` chunk pasted 48 times; 3,005 `!important` |
| Tokens | 129 CSS variables, 61 never used, `--route` used but undefined; 12 module palettes repeating each other; names no longer match (`--oro` holds blue after V6); no tokens for spacing, type, z-index, motion |
| Colour | 1,910 distinct hex colours; hard-coded about 12:1 over `var()`; the effective look is blue, the original base look was paper/navy/gold |
| Typography | no web font; 19 font stacks; 66 distinct px sizes; 28 weights; 25 line heights; no type scale; body 14px |
| Spacing, shape | 307 distinct paddings, no grid; 33 radii; 195 shadows; 29 z-index values up to 2147483200 |
| Layout | 41 media queries, no consistent breakpoints; sidebar width changed 240, 274, 304, 276 px; six fullscreen "apps in the app" |
| Themes | no dark mode, no theme switch, no density option; 11 print blocks plus print pop-ups |
| Buttons | about 14 families; hover only; no loading state; primary colour changed four times |
| Forms | 14 field wrappers; about 15 different focus rings; no `required`, no `:invalid`, no `aria-invalid`; 3 of 175 labels linked to inputs; native date inputs; no combobox, no upload component |
| Status tags | about 12 pill families with conflicting variant names and greens |
| Cards, KPIs | about 40 card and 20 KPI variants; radius from 3 to 26 px |
| Dialogs | one `#velo .modal` (620, 780, 1060, then 1500 px for all modals); no focus trap, no Escape, no `aria-modal`; `alert()`/`confirm()`/`prompt()` for feedback |
| Loading | none: no spinner, skeleton, progress bar or button loading state |
| Tables | about 35 table classes, about 12 sticky-header rules; no sorting, no pagination, no `aria-sort`; tree table with ARIA but no keyboard navigation |
| Navigation | sidebar rebuilt three times; 9 tab implementations; about 14 stepper classes; no topbar |
| Icons | three approaches (letters, Unicode glyphs, one 12-icon inline SVG registry) |
| Amounts | `.cifra`/`.monto` mono tabular right-aligned is the one consistent idea; about 20 duplicate formatters |
| Accessibility | 19 `aria-*` and 8 `role=` in 12.5k lines, mostly POS and the tree; no `tabindex`; `prefers-reduced-motion` honoured |
| "Cajones laterales" | not slide-out drawers: a right-hand column of `aria-pressed` toggle buttons filtering the chart-of-accounts tree by family |

## What we keep from the prototype

The original base block: palette (navy ink, warm paper, gold, debit/credit blues and reds, success/danger/warning/info with tints), the sharp 3 to 4 px character, the dense 14 px body, uppercase small labels, the mono tabular amount style, the debit/credit colour semantics, the base kit's variant ideas (primary, secondary, accent, danger, small), the three-zone workspace, and the status-tag concept.

## Traceability: prototype family to catalogue

| Prototype family | Decision | Catalogue entry |
|---|---|---|
| `button.sec/.oro/.rojo/.mini` and ~14 scoped button families | Replaced | `bba-button` |
| Segmented buttons (`.p38-switch`, `.p40-condition`) | Replaced | `bba-button-toggle-group` |
| Row action buttons, suggestion lists | Replaced | `bba-menu`, `bba-combobox` |
| 14 field wrappers, labels, `*` markers, helper-text classes | Replaced | `bba-field` |
| Native date/number/file inputs, `moneyBlur18` | Replaced | `bba-date-input`, `bba-money-input`, `bba-quantity-input`, `bba-file-upload` |
| 17 search boxes | Replaced | `bba-search` |
| Checkbox classes, `.p38-switch` toggles | Replaced | checkbox, radio group, `bba-switch` |
| `.marca`, 12 status pills, 12 chip families | Replaced | `bba-status-tag` |
| `.tarjeta` and ~40 card/panel classes | Replaced | `bba-card` |
| `.ind`, `.kpi` and ~20 KPI tiles | Replaced | `bba-kpi-tile` |
| `.cabecera`, `cab()`, ~15 `*-hero`, breadcrumbs | Replaced | `bba-page-header` |
| `.cifra`, `.monto`, `.neg`, ~20 formatters | Replaced | `bba-amount`, `formatMoney` |
| `#velo .modal` and its skins | Replaced | `bba-dialog` |
| `confirm()`, `prompt()` | Replaced | `ConfirmDialogService` |
| `alert()` for success | Replaced | `ToastService` |
| `.aviso` banners, `.rbac27-banner`, `.bt-warnbox` | Replaced | `bba-banner` |
| Detail panels | New | `bba-drawer` |
| `#a41Side`, `.coa22-drawer` ("cajones laterales") | Replaced | `bba-filter-rail` |
| Ad hoc dropdowns | Replaced | `bba-popover`, `bba-menu` |
| Native `title=` tooltips | Replaced | `bba-tooltip` |
| (none) | New: missing in prototype | `bba-spinner`, `bba-skeleton`, `bba-progress`, button loading |
| `.vacio`, ~10 empty-state copies | Replaced | `bba-empty-state` |
| (none) | New | `bba-error-state` |
| ~35 table classes | Replaced | `bba-table` |
| `.a43-node`, `.coa22-row` tree | Replaced | `bba-tree-table` |
| Per-screen filter rows | Replaced | `bba-filters-bar` |
| Three sidebar generations | Replaced | `bba-sidenav` |
| `#bbaPayrollSubmenu` (V338's second-level panel, ASTRA338 L22494-22760, CSS L31074-31102) | Adopted (ADR-0028 amendment 1) | `bba-sidenav`'s second panel for a submenu entry: V338's width, surface, entries and keys; ours: the 648 px content shift (dead CSS in V338) and the covering mode (under 238 px, never reached from md) are not built, a drill-in level below md, 45 px entries, `splash-accent` edge, dark values of the first panel |
| `#bbaSubmenu` (V270's side panel, `astra-v63-menu-script`, `bba-menu-columnas`) | Adopted (ADR-0028) | `bba-sidenav`'s panel: V270's width, header, entry height, hover and keys; ours: over the page on every screen (no shift, no work mode), a drill-in below md, the current-group mark, dark values, Arial 700 titles, `focus-ring-on-dark` |
| `.rail-pie` | Replaced | `bba-topbar` |
| 9 tab implementations | Replaced | `bba-tabs` |
| ~14 stepper classes | Replaced | `bba-stepper`, `bba-wizard` |
| Letter, Unicode and 12-icon SVG registry | Replaced | Material Symbols (*Proposed*) |
| 11 print blocks, print pop-ups | Replaced | print layout |
| `#acceso`, `.access-shell`, `.bba16-login-*` | Replaced | login |
| Three-zone layout (chart of accounts, dimensions) | Kept as a pattern | `bba-workspace` |
| Fullscreen module takeovers (`position:fixed;inset:0`, huge z-index) | **Dropped** | routed pages; optional focus mode |
| Per-patch palettes (`--suite-*`, `--final-*`, `--s22-*`, ...) | **Dropped** | semantic tokens |
| CSS div bar charts | Replaced | `bba-column-chart`, `bba-bar-chart` (our own SVG, no library; ADR-0008, amendment of 2026-12-01) |
| Sidebar letter-abbreviation icons | **Dropped** | icon set |

Missing in the prototype and added to the catalogue: toasts, accessible confirm and modal dialogs, slide-over drawer, combobox, date range, file upload, table sorting and pagination, selection with bulk actions, inline validation, tooltip, popover, loading indicators, error state, wizard, topbar, dark theme.

## What the Design System mock-ups change against V52 (2026-11-09)

The showcase pages on the artifact follow the winning V52 screens (`docs/prototype-map.md`, "Key screens") except where the system decides otherwise:

| V52 | Mock-up | Why |
|---|---|---|
| Sign-in shows demo-user buttons, a pre-filled form and a blue gradient button | Tenant-neutral card, empty fields, navy `filled` button, translated error with attempts left | ADR-0006 lockout; no demo credentials |
| No topbar; user and sign-out in the rail footer | `bba-topbar` with company, open period, search, theme switch, user menu | Dark theme and the period need a home; the rail keeps navigation only |
| Entries post on save; no drafts, no void button | "Guardar y contabilizar" kept as the primary; a `BORRADOR` state and "Anular" (reversal) exist in the catalogue, pending UC-JRN | BR-JRN-005 voids by reversal; drafts are a design addition to confirm |
| Journal capture is a fullscreen overlay | A routed page with the page header | Fullscreen takeovers are dropped |
| Drawer counts hidden by V52 CSS | Counts shown ("124 cuentas · 86 de movimiento") | They exist in the DOM and orient the user |
| Role S/M only in the ficha; blue selection with a left bar | Role badge in the tree row; selection is `bg-selected`, no left edge | One selection treatment system-wide |
| Libro diario prints without NIT | NIT added to the organisation line | Legal books carry it (`docs/domain/guatemala.md`) |
| Source account names with encoding errors | Shown corrected ("OPERACIÓN") | The official V41 data is cleaned on import, not displayed raw |
| POS is a fullscreen takeover; FEL queue knows only "Pendiente integración" | "Nueva venta" is a routed page; the DTE column and the FEL queue carry Pendiente / Certificado / Rechazado / Anulado | Fullscreen takeovers are dropped; the FEL use cases define certification states |
| Cartera ages from the sale date minus 30 days | Aging from each invoice's due date | Accounting correctness; the CxP screen already did it this way |
| Legacy 4-digit accounts on screen (ISR `2106`, CTA defaults) | Official 9-digit codes | Only the V41 chart is ported (root `CLAUDE.md`) |
| Supplier pending state labelled two ways ("PENDIENTE REVISIÓN" / "PENDIENTE VALIDACIÓN") | One label per state in the tone table | One table for every state |
| Bitácora has no entity column | Entity and traceId columns | ADR-0010 audit log |
| "Cerrar" period runs without confirmation; "Reabrir" asks a motive | Both confirm; closing is destructive (`tone: warn`), reopening asks the motive and logs a critical event | `destructive-actions.md` |
| Traspasos quantities are integers; folio TRI-/TRA- mismatch | Thousandths and one folio prefix | ADR-0005 |
