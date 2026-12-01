# IncomeStatement

A showcase page: how the catalogue composes into the «Print» pattern of the brand book. Books, statements and invoices use the print layout: light theme, `@page` size per document, folio and "Página x / y", repeating table header, no UI chrome.

Books, statements and invoices use the print layout: light theme, `@page` size per document, folio and "Página x / y", repeating table header, no UI chrome. Letter portrait by default; a book too wide for it (the purchases and sales books) puts the global class `.print-landscape` on its page's host and prints on letter landscape (`_print.scss`, since 2026-11-30). Print is generated from the same data as the screen, not a separate formatting path and never a pop-up window.

Static markup styled by `components/bundle.css`; the screen is not built yet.
