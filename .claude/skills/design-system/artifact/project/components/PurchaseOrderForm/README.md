# PurchaseOrderForm

A showcase page: how the catalogue composes into the «Forms and validation» pattern of the brand book. Fields use `bba-field` with a label, never a placeholder as label.

- Fields use `bba-field` with a label, never a placeholder as label. Required is the `required` validator, shown by the field.
- Client validation shows a translated message by validator key. A request failure shows the API error `code` (and `fieldErrors[]` per field, each with its own code and `params`), translated from the catalogue. Unknown code: generic message plus the `traceId`, treated as a bug (`web/CLAUDE.md`).
- Money and quantity fields hold integers (cents, thousandths) in the model; the user sees formatted es-GT text. Dates are ISO in the model, `DD/MM/YYYY` on screen.
- `.form-stack` for a vertical form (gap `space.3`), `.form-row` for related short fields side by side (collapses at xs). Group long forms under `bba-text variant="section"`.
- Save buttons show `[loading]` and disable while the request runs; the form is not cleared on error. Every submit handler starts with the in-flight guard (`dialogs.md`).
- A value the user can never edit in this context is shown as text in a `bba-key-value`, not as a disabled input.

Static markup styled by `components/bundle.css`; the screen is not built yet.
