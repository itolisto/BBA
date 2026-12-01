# Dimensions

A showcase page: how the catalogue composes into the «Workspace (chart of accounts, dimensions)» pattern of the brand book. Three zones in `bba-workspace`: record card (selected node), main `bba-tree-table`, `bba-filter-rail` with counts per family (what the prototype calls "cajones laterales").

Three zones in `bba-workspace`: record card (selected node), main `bba-tree-table`, `bba-filter-rail` with counts per family (what the prototype calls "cajones laterales"). Selecting a family filters the tree and keeps the selection in the URL. From xl (1600 px) the three zones are columns; below xl the rail is a row of toggle buttons above the tree and the card, because three columns beside the side navigation leave the tree too narrow for account names (seen on the chart of accounts at 1280 px, 2026-11-14). Below md everything is one column: the rail scrolls sideways, then the tree, then the card; the card is meant to become a `bba-drawer` there, which is not built yet. An optional focus mode hides the side navigation; there is no fullscreen takeover (`prototype-audit.md`).

Static markup styled by `components/bundle.css`; the screen is not built yet.
