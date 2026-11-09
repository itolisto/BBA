# RecordPage

A showcase page: how the catalogue composes into the «Record pages» pattern of the brand book. `bba-page-header` with `showBack` and breadcrumbs, the status tag as `meta`, Edit as `outlined` in the actions.

- `bba-page-header` with `showBack` and breadcrumbs, the status tag as `meta`, Edit as `outlined` in the actions.
- Facts in `bba-card variant="record"` with a `bba-key-value` grid; an empty value reads "—".
- Related collections in further cards, or in `bba-tabs` when there are more than three; each tab owns its loading, empty and error state.
- Destructive actions last in the header (`outlined warn`) or in a "Zona de riesgo" card (`destructive-actions.md`).
- Audit trail (who created, validated, approved, posted, voided; `docs/adr/0010-audit-log.md`) in its own card or tab, read-only.

Static markup styled by `components/bundle.css`; the screen is not built yet.
