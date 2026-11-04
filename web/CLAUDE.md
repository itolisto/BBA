# web

Angular frontend. **Not scaffolded yet** (design phase; see root `CLAUDE.md`).

Decided: Angular (ADR-0002), no BFF, Spanish UI, design tokens from the prototype (navy, paper, gold; see `docs/prototype-map.md`). Tokens are httpOnly cookies the app never reads; use Angular's XSRF support (ADR-0006). To decide before scaffolding: design system (adapt residentialview-web), e2e coverage driven by `backend/usecase/`.

i18n: the API sends codes only (`backend/CLAUDE.md`, "Errors are codes, not text"; registry `backend/ERROR_CODES.md`). The web owns every user-facing string: one translation catalogue per language (Spanish first), keyed by error code and enum value, with `params` as interpolation values formatted by the web (`es-GT`, GTQ). Unknown code: show a generic localized message plus the `traceId`, and treat it as a bug.

Split-ready: keep this directory free of `../` references except root contract docs.
