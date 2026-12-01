# Print

Light theme, `@page` size per document, folio and "Página x / y" header, repeating table header, no UI chrome.

One print stylesheet, not a pop-up window per screen. **Built** (`web/projects/ui/src/styles/_print.scss`): letter portrait, "Página x / y" in the bottom margin, the shell's menu and top bar hidden, tables without their scroll box and with the header on every sheet; `.no-print` on anything that is only a control (filters, buttons), `.print-only` on the document's heading (company, report, range); `ThemeService` paints the light tokens between `beforeprint` and `afterprint`, so paper is light whatever the theme. The reports' heading and the two actions are `bba-report-header` in the `reporting` area; a per-document `@page` size waits for the first document that is not letter portrait

This piece is not built yet: this card is the contract its first implementation meets. The preview is static markup styled by `components/bundle.css`.
