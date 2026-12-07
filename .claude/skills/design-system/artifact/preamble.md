BBA CORE is a multi-tenant cloud ERP for Guatemalan companies: accounting, partners, purchasing, sales and electronic invoicing (FEL), treasury, inventory, assets and payroll, with SAT and Banguat integrations. Its users are accountants, buyers, treasurers and approvers who spend the day in dense tables of amounts. The interface is in Spanish (es-GT), amounts are in quetzales, dates read `DD/MM/YYYY`.

The look is the shell of the prototype V136 (ADR-0020, 2026-12-07): a navy-gradient rail on a pale-blue page, white cards with 18 px corners and a soft shadow, one action blue (a gradient on the primary button), navy table headers, fully rounded status pills, Arial 15 px, and a blue hero on the home page only. Debit is blue and credit red on amounts, with four status colours and their tints. Light and dark are both first-class; print stays light. The prototype's fullscreen module takeovers, its orange, the browser `alert()`/`confirm()` feedback and the fourteen button families were not ported.

## Voice

- Spanish, sentence case, concrete verbs: "Guardar cambios", "Anular partida", "Cerrar período". Never "OK", "Sí" or "Confirmar" on a destructive button.
- Domain words as the accountant says them: partida, póliza, debe/haber, cuadra/descuadra, período, proveedor, NIT, DTE. One Spanish word per idea.
- An error says what went wrong and what to do next; it never shows a bare code. A success message is one sentence in the past tense.
- No exclamation marks, no emoji, no marketing superlatives.

## Using this system

- Set every colour from a token; text is `text-primary` or `text-secondary`, action-coloured text is `accent-text` (never `accent` on a light surface), `text-muted` only on icons, placeholders and disabled controls. Each colour token's note names where it is used; every text-on-surface pair below is proven at 4.5:1 in both themes.
- Set type with the text styles (`body` is the default; `caption` the floor; `display` only for a KPI value or a page title). Amounts are tabular, right-aligned and never wrap.
- Space with the `space-*` steps (4 px base), shape with the role radii (`radius-control`, `radius-button`, `radius-card`, `radius-dialog`, `radius-hero`) and `radius-full` for pills. Elevate only what floats.
- The action blue means "do this, here, chosen": the primary button, a link, the active menu item's dot, a selected row. A status colour means the state of a thing and always comes with its word. Debit blue and credit red appear only on amounts in accounting views.
