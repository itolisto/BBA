# Patterns

How components combine. Components: `components.md`; values: `tokens.json`; rules: `foundations.md`.

## Forms and validation

- Fields use `bba-field` with a label, never a placeholder as label. Required is the `required` validator, shown by the field.
- Client validation shows a translated message by validator key. A request failure shows the API error `code` (and `fieldErrors[]` per field, each with its own code and `params`), translated from the catalogue. Unknown code: generic message plus the `traceId`, treated as a bug. No `alert()`.
- Money and quantity fields hold integers (cents, thousandths) in the model; the user sees formatted es-GT text. Dates are ISO in the model, `DD/MM/YYYY` on screen.
- Save buttons show `[loading]` and disable while the request runs; the form is not cleared on error.
- A form in a dialog follows the dialog anatomy: title, content, right-aligned actions (text Cancel, one filled primary).

## Destructive and irreversible actions

Voiding an entry, closing a period, deactivating a supplier, deleting a draft, rejecting an approval. Always `ConfirmDialogService` with `tone: warn`, an explicit verb, the consequence in one sentence, and the count for bulk actions. Posted accounting records are never "deleted": the action is "Void", and the dialog says it creates a reversal (BR-JRN-005). Trivially reversible actions (clear a filter) need no confirmation.

## Loading, empty, error, disabled

Every screen designs all four. Content area: skeleton, not a blank screen. Empty: `bba-empty-state` with the next action; with filters active use the filtered variant. Error: `bba-error-state` with retry. A disabled action explains why in a tooltip or hint (for example "Period is closed").

## List screens

- Layout: `bba-page-header`, then `bba-filters-bar`, then `bba-table` with its paginator inside the surface.
- Sorting is server-side on the endpoint's whitelisted columns; the default order comes from the API and the UI shows it (`backend/CLAUDE.md`, "Lists always have a sort"). The sort and filters live in the URL.
- Counts come from the stored counter or `hasNext` per the use case (`backend/CLAUDE.md`, "Counts"); do not show a total that the API does not return.
- Row actions in a `bba-menu`; bulk actions appear when rows are selected.
- Amount columns right-aligned, tabular; totals in the table footer.

## Approvals

`bba-stepper` shows capture → review → approval with the actor and time of each step. The current user's available action is one filled button; segregation of duties (BR-APR-002) is enforced by the API, and the UI explains a refusal from the error code, never by hiding the reason.

## Workspace (chart of accounts, dimensions)

Three zones: record card (selected node), main `bba-tree-table`, `bba-filter-rail` with counts per family. Selecting a family filters the tree and keeps the selection in the URL. Below `md` the rail becomes a row of toggle buttons above the tree and the record card becomes a drawer.

## Responsive

xs/sm: side navigation becomes an overlay; tables become cards using `data-label`; filters collapse into a drawer; dialogs go full width with reduced padding. Test at 375, 768 and 1280 px, in light and dark.

## Print

Books and statements use the print layout: light theme, folio, page numbers, repeating header, `@page` per document. Print is generated from the same data as the screen, not a separate formatting path.

## Accessibility baseline

WCAG 2.2 AA: contrast (checked by `scripts/contrast-check.py`), one visible focus ring, everything clickable is a button or link, dialogs trap focus and return it, `h1` once per page with ordered headings, tables use real table semantics, status never by colour alone, `prefers-reduced-motion` honoured.
