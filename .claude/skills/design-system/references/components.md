# Component catalogue

Every reusable piece the app uses, with its variants, states, the Material/CDK building block it wraps, and the prototype families it replaces (traceability: `prototype-audit.md`). Angular components are prefixed `bba-`. A new component is added here first; a pattern that appears in two features is promoted to a shared component. Never restyle Material locally for a one-off look.

All components: every state in the right column is designed (default, hover, focus-visible, active, disabled; plus loading/error where it applies), tokens only, light and dark, keyboard reachable, translated labels (the API sends codes, the web owns text).

## Actions

| Component | Variants and sizes | Notes | Wraps | Replaces |
|---|---|---|---|---|
| `bba-button` | `filled` (primary, navy), `accent` (gold), `outlined`, `text`, `icon`; `tone: warn` for destructive; sizes md and sm (compact); `[loading]` | One `filled` primary per view or dialog. Loading shows a spinner and disables. Icon buttons require `ariaLabel`. Raw `mat-*-button` only inside `shared` and for menu triggers | `MatButton` | ~14 button families (`.sec .oro .rojo .mini`, `.coa22-btn`, `.p38-btn`, ...) |
| `bba-button-toggle-group` | single and multi select | Segmented choices (payment method, condition) | `MatButtonToggle` | `.p38-switch`, `.p38-methods`, `.p40-condition` |
| `bba-menu` | action menu, split by dividers | Trigger is a native `<button mat-icon-button [matMenuTriggerFor]>` with `aria-label` | `MatMenu` | ad hoc suggestion lists and row action buttons |

## Form controls

All fields sit in one `bba-field` wrapper: label linked to the control, a required marker driven by the `required` validator (not a typed `*`), one hint line, and an error line that shows the translated API/validation **code** (`role="alert"` for request errors). Never use `alert()`, `confirm()` or `prompt()`.

| Component | Notes | Wraps | Replaces |
|---|---|---|---|
| `bba-field` | outline appearance; label is `mat-label`, never a placeholder | `MatFormField` | 14 field wrappers |
| text input, textarea | max length counter when limited | `MatInput` | `input`, `textarea`, `.campo` |
| `bba-money-input` | integer cents in the model, formatted es-GT on blur, right-aligned tabular, no spinners | `MatInput` + directive | `moneyBlur18` and per-screen amount inputs |
| `bba-quantity-input` | integer thousandths model | same | |
| `bba-date-input`, range | `DD/MM/YYYY` display, ISO model, es-GT, min/max (accounting period) | `MatDatepicker` | native `type=date` (53) |
| `bba-select`, `bba-combobox` | combobox = type-ahead with server search for accounts, suppliers, products, NIT | `MatSelect`, `MatAutocomplete` | 292 selects, `.j18-suggest`, `.p38-suggest`, `<datalist>` |
| checkbox, radio group, `bba-switch` | | `MatCheckbox`, `MatRadio`, `MatSlideToggle` | six checkbox classes, `.p38-switch` |
| `bba-search` | debounced, clearable, `role="search"` | `MatInput` | 17 search-box classes |
| `bba-file-upload` | drop zone and button, type/size limits, progress, error code | CDK + `MatProgressBar` | bare `type=file` |

## Display

| Component | Variants | Notes | Wraps | Replaces |
|---|---|---|---|---|
| `bba-text` | title, subtitle, section, cardHeading, body, caption, note, overline | Page title is one `h1` | | `.cabecera`, `*-title` classes |
| `bba-status-tag` | tone: success, warning, danger, info, neutral, accent | One set for every state in the system (supplier, PO, invoice, period, entry). Text always present, never colour alone. Mapping state → tone lives in one table, not per screen | | 12 status pills, 12 chip families, `.marca` |
| `bba-card` | default, `record` (header + key/value grid), `selectable` | Header slot, body, footer actions | `MatCard` | ~40 card/panel classes |
| `bba-kpi-tile` | value, label, delta, tone, loading skeleton | Value uses `bba-amount` when monetary; click-through optional | | ~20 KPI tile classes |
| `bba-amount` | debit, credit, neutral, total | Tabular, right-aligned, es-GT, sign shown with text (minus), not colour alone | | `.cifra`, `.monto`, `.neg`, 20 formatters |
| `bba-page-header` | title, subtitle, actions, `showBack`, breadcrumbs | Nested pages show the trail from the nav root; top-level pages have neither | | `cab()`, ~15 `*-hero` banners, breadcrumbs |
| `bba-key-value` | label/value grid | Read-only record details | | per-screen detail grids |
| `bba-tooltip` | | Never the only place for essential information | CDK Overlay | native `title=` (73) |

## Feedback and overlays

| Component | Notes | Wraps | Replaces |
|---|---|---|---|
| `bba-dialog` (via `dialogSize`) | sizes sm / md / lg / xl; a task needing more than xl is a page. Focus trap, Escape, focus returns to the trigger, `aria-modal`. Actions right-aligned: text Cancel, filled confirm | `MatDialog` | `#velo .modal` (620 to 1500px), `confirm()` |
| `ConfirmDialogService` | destructive confirm names the verb and the count ("Void 12 entries?"), `tone: warn`, explains consequence | `MatDialog` | `confirm()`, `prompt()` |
| `bba-drawer` | slide-over for detail or edit, from the right, same a11y as the dialog | `MatSidenav` / CDK Overlay | detail panels |
| `bba-filter-rail` | toggle buttons (`aria-pressed`) with stored counts, filters the tree or list by family. This is what the prototype calls "cajones laterales" | | `#a41Side`, `.coa22-drawer` |
| `ToastService` / `bba-toast` | success 5 s, errors 8 s, with Close; important information is never only in a toast | `MatSnackBar` | `alert()` for success |
| `bba-banner` | inline, tone, optional action, `role="status"` or `alert` | | `.aviso`, `.rbac27-banner`, `.bt-warnbox` |
| `bba-popover` | non-modal anchored panel | CDK Overlay | ad hoc dropdowns |

## Loading, empty, error

| Component | Notes | Replaces |
|---|---|---|
| `bba-spinner` | content area, `role="status"` | none existed |
| `bba-skeleton` | table rows, cards, KPI tiles | none |
| `bba-progress` | determinate for uploads and batch jobs (batch billing, SAT import) | none |
| button `[loading]` | see actions | none |
| `bba-empty-state` | `variant="filtered"` when filters are active; one primary action | `.vacio` and ~10 copies |
| `bba-error-state` | message from the error code, retry, `traceId` shown | `alert()` |

## Tables and lists

| Component | Notes | Wraps | Replaces |
|---|---|---|---|
| `bba-table` | sticky header, **server-side sort** on whitelisted columns (default sort from the API), pagination (`hasNext` or total), row selection with bulk actions, totals row (`tfoot`), column alignment (amounts right), compact density, `data-label` for the small-screen card form | `MatTable`, `MatSort`, `MatPaginator` | ~35 table classes, ~12 sticky-header rules |
| `bba-tree-table` | chart of accounts: expand/collapse, level indent, arrow-key navigation (`role="tree"`), selected node, posting vs grouping icon | CDK Tree | `.a43-node`, `.coa22-row` |
| `bba-filters-bar` | above the table surface; applied filters shown as removable tags | | per-screen filter rows |

## Navigation

| Component | Notes | Wraps | Replaces |
|---|---|---|---|
| `bba-sidenav` | grouped, collapsible menu with search, permission-filtered, one active item, collapses to icons, overlay below `md` | `MatSidenav` | three generations (`construirMenu`, `.v6-module`, `.v17-group`) |
| `bba-topbar` | user menu, theme switch, tenant name, sign out | `MatToolbar` | `.rail-pie`, hidden `.bba16-topbar` |
| `bba-tabs` | one style; the active state is the same everywhere | `MatTabs` | 9 tab implementations |
| `bba-stepper` | read-only progress for approval plans (capture, review, approve) with who/when | | ~14 stepper classes |
| `bba-wizard` | linear multi-step form, save-and-continue | `MatStepper` | decorative steppers |

## Icons

One set (*Proposed*: Material Symbols Outlined, self-hosted subset), used through `mat-icon`; names added to the subset list; sizes from tokens; accessible name on icon-only controls.

## Specialised

| Component | Notes |
|---|---|
| Print layout (books, statements, invoices) | Light theme, `@page` size per document, folio and "Página x / y" header, repeating table header, no UI chrome. One print stylesheet, not a pop-up window per screen |
| Login | tenant-neutral, form with the field wrapper, error code translated, lockout and MFA states from ADR-0006 follow-ups |
| Workspace layout (`bba-workspace`) | the three-zone layout reused by chart of accounts and dimensions: record card, main tree/list, filter rail; optional "focus mode" that hides the side navigation instead of a fullscreen takeover |
