BBA CORE is a multi-tenant cloud ERP for Guatemalan companies: accounting, partners, purchasing, sales and electronic invoicing (FEL), treasury, inventory, assets and payroll, with SAT and Banguat integrations. Its users are accountants, buyers, treasurers and approvers who spend the day in dense tables of amounts. The interface is in Spanish (es-GT), amounts are in quetzales, dates read `DD/MM/YYYY`.

The look is the prototype's original one: warm paper surfaces, navy ink, a gold accent used sparingly, blue for debit and red for credit, four status colours with their tints, sharp 3 to 4 px corners and a dense 14 px body. Light and dark are both first-class; print stays light. The later prototype patches that turned the product blue, the fullscreen module takeovers, the browser `alert()`/`confirm()` feedback and the fourteen button families were not ported.

## Voice

- Spanish, sentence case, concrete verbs: "Guardar cambios", "Anular partida", "Cerrar período". Never "OK", "Sí" or "Confirmar" on a destructive button.
- Domain words as the accountant says them: partida, póliza, debe/haber, cuadra/descuadra, período, proveedor, NIT, DTE. One Spanish word per idea.
- An error says what went wrong and what to do next; it never shows a bare code. A success message is one sentence in the past tense.
- No exclamation marks, no emoji, no marketing superlatives.

## Using this system

- Set every colour from a token; text is `text-primary` or `text-secondary`, gold text is `accent-text` (never `accent`), `text-muted` only on icons, placeholders and disabled controls. Each colour token's note names where it is used; every text-on-surface pair below is proven at 4.5:1 in both themes.
- Set type with the text styles (`body` is the default; `caption` the floor; `display` only for a KPI value or a page title). Amounts are tabular, right-aligned and never wrap.
- Space with the `space-*` steps (4 px base), shape with `radius-sm`/`radius-md` for controls and cards, `radius-lg` for dialogs, `radius-full` for pills. Elevate only what floats.
- Gold means "yours, here, chosen": the active menu item's rule, the page-title rule, a selected row. A status colour means the state of a thing and always comes with its word. Debit blue and credit red appear only on amounts in accounting views.
