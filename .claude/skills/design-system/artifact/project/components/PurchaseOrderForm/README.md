# PurchaseOrderForm

A showcase page: how the catalogue composes into the «Forms and validation» pattern of the brand book. Fields use `bba-field` with a label, never a placeholder as label.

- Fields use `bba-field` with a label, never a placeholder as label. Required is the `required` validator, shown by the field as an asterisk after the label; `bba-field`, `bba-money-input`, `bba-date-input`, `bba-select` and `bba-combobox` all show it, and take `[required]="true"` when the rule is not a validator on the control (a date range, a field required only in one mode). A form marks the required fields, not the optional ones.
- Help for one field is its `hint` (always visible, one short line) or, for more than a line or a term of art, `[infoTip]` (a `bba-info-tip` after the control, `components.md`, "Help"). Never a placeholder, never a tooltip.
- Client validation shows a translated message by validator key. A request failure shows the API error `code` (and `fieldErrors[]` per field, each with its own code and `params`), translated from the catalogue. Unknown code: generic message plus the `traceId`, treated as a bug (`web/CLAUDE.md`).
- Money and quantity fields hold integers (cents, thousandths) in the model; the user sees formatted es-GT text. Dates are ISO in the model, `DD/MM/YYYY` on screen.
- `.form-stack` for a vertical form (gap `space.3`), `.form-row` for related short fields side by side (it **wraps**: every child has a minimum width of 11 rem, so a row of four fields drops its last ones to a second line instead of overflowing a narrow card or an `md` dialog; at xs it is a column, so a page that sizes its fields with a `flex` basis resets it there, `.form-row > * { @include bp.down(xs) { flex: 0 0 auto; } }`, or the basis becomes a height). Group long forms under `bba-text variant="section"`.
- **A grid of fields** (the same columns on every row, a table of selects or comboboxes) is `.form-grid`: columns `repeat(var(--form-grid-columns, 2), minmax(0, 1fr))`, one column at xs. The rule behind it: a grid track written `1fr` has a minimum of its content's width (a combobox's, a long option's), so the grid overflows its dialog; **a track that holds a control is always `minmax(0, 1fr)`**, in `.form-grid` and in any grid a page writes.
- Save buttons show `[loading]` and disable while the request runs; the form is not cleared on error. Every submit handler starts with the in-flight guard (`dialogs.md`).
- A value the user can never edit in this context is shown as text in a `bba-key-value`, not as a disabled input.

### Capture layout (routed document pages)

V136's capture screens (ADR-0020): on a routed page (`<main>`), every `.form-row` of a `.form-stack` is a white card (hairline, radius `card`, `shadow.card`) and the lines table is another (`.table-wrap`, radius `card`, navy header). It is CSS only (`_base.scss`): a new document page that uses `.form-stack` and `.form-row` gets it, and a dialog (outside `<main>`) keeps flat rows. A row inside a `bba-card` is not a card of its own. Headings per section (V136's "Encabezado de la partida") are not drawn yet: a section heading is `bba-card [heading]`.

### Dialog skin

A header band and a footer band on `bg-page`, hairlines between the parts, radius `dialog`, `shadow.dialog`; the confirm button is last (`_base.scss`, `.mat-mdc-dialog-container`).

Static markup styled by `components/bundle.css`; the screen is not built yet.
