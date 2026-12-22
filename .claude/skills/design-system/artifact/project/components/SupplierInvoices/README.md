# SupplierInvoices

A showcase page: how the catalogue composes into the «List screens» pattern of the brand book. Layout: `bba-page-header`, then `bba-filters-bar` (`bba-search` first, then `bba-select` filters, then Clear filters when any is active, then Export/Refresh on the right), then `bba-table` with its paginator inside the surface.

- Layout: `bba-page-header`, then `bba-filters-bar` (`bba-search` first, then `bba-select` filters, then Clear filters when any is active, then Export/Refresh on the right), then `bba-table` with its paginator inside the surface.
- Sorting is server-side on the endpoint's whitelisted columns; the default order comes from the API and the UI shows it (`backend/CLAUDE.md`, "Lists always have a sort"). Sort and filters live in the URL so a view can be shared and reloaded.
- Counts come from the stored counter or `hasNext` per the use case's `**Counts:**` line (`backend/CLAUDE.md`, "Counts"); never show a total the API does not return.
- Any filter change resets the page; after a reload that lands past the end, step back to the last real page.
- Row actions in a `bba-menu` (destructive last, after a divider); bulk actions appear when rows are selected and state the count.
- A table wider than its card scrolls inside its wrapper and says so: `bba-table` draws a soft edge on the side that has more (UX audit, theme 8), and a table whose first column identifies the row (a document number, a name) sets `[stickyFirstColumn]` so the identity stays in view while the figures scroll. Columns that carry the row's actions or key money stay in the first screen of width: put them before the optional columns, or hide the optional ones with `.hide-xs`.
- Amount columns right-aligned and tabular with `bba-amount`; totals in the `tfoot`; identifiers (account code, NIT, document number) in mono and `.cell-nowrap`; the first column is the primary cell that becomes the card title on phones.
- Tabs (`bba-tabs`) instead of a select for two to four segments users switch between constantly (Pendientes / Mías / Todas).

Static markup styled by `components/bundle.css`; the screen is not built yet.
