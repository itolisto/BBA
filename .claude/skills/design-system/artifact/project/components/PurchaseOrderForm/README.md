# PurchaseOrderForm

A showcase page: how the catalogue composes into the «Forms and validation» pattern of the brand book. Fields use `bba-field` with a label, never a placeholder as label.

- Fields use `bba-field` with a label, never a placeholder as label. Required is the `required` validator, shown by the field.
- Client validation shows a translated message by validator key. A request failure shows the API error `code` (and `fieldErrors[]` per field, each with its own code and `params`), translated from the catalogue. Unknown code: generic message plus the `traceId`, treated as a bug (`web/CLAUDE.md`).
- Money and quantity fields hold integers (cents, thousandths) in the model; the user sees formatted es-GT text. Dates are ISO in the model, `DD/MM/YYYY` on screen.
- `.form-stack` for a vertical form (gap `space.3`), `.form-row` for related short fields side by side (collapses at xs: it becomes a column, so a page that sizes its fields with a `flex` basis resets it there, `.form-row > * { @include bp.down(xs) { flex: 0 0 auto; } }`, or the basis becomes a height). Group long forms under `bba-text variant="section"`.
- Save buttons show `[loading]` and disable while the request runs; the form is not cleared on error. Every submit handler starts with the in-flight guard (`dialogs.md`).
- A value the user can never edit in this context is shown as text in a `bba-key-value`, not as a disabled input.

### Capture layout (routed document pages)

V136's capture screens (ADR-0020): on a routed page (`<main>`), every `.form-row` of a `.form-stack` is a white card (hairline, radius `card`, `shadow.card`) and the lines table is another (`.table-wrap`, radius `card`, navy header). It is CSS only (`_base.scss`): a new document page that uses `.form-stack` and `.form-row` gets it, and a dialog (outside `<main>`) keeps flat rows. A row inside a `bba-card` is not a card of its own. Headings per section (V136's "Encabezado de la partida") are not drawn yet: a section heading is `bba-card [heading]`.

### Dialog skin

A header band and a footer band on `bg-page`, hairlines between the parts, radius `dialog`, `shadow.dialog`; the confirm button is last (`_base.scss`, `.mat-mdc-dialog-container`).

Static markup styled by `components/bundle.css`; the screen is not built yet.
