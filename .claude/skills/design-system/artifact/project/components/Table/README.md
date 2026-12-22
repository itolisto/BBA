# Table

Optional `[stickyFirstColumn]` (the first `th` / `td` of every row stays at the start edge on an opaque `bg-surface` with a hairline, so a document number or a name stays in view while the figures scroll), and an edge cue: a soft shadow along the side that has more to scroll, set by the table's own scroll position and width, never by the screen (UX audit theme 8); sticky header, **server-side sort** on whitelisted columns (default sort from the API, `aria-sort`), pagination (`hasNext` or total), row selection with bulk actions, totals row (`tfoot`), column alignment (amounts right), compact density, `data-label` for the small-screen card form, `.table-scroll` variant for reports.

**Wraps:** `MatTable`, `MatSort`, `MatPaginator`

**Replaces in the prototype:** ~35 table classes, ~12 sticky-header rules

Angular component `bba-table` is not built yet: this card is the contract its first implementation meets. The preview is static markup styled by `components/bundle.css`.
