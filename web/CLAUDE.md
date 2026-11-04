# web

Angular frontend. **Not scaffolded yet** (design phase; see root `CLAUDE.md`).

Decided: Angular (ADR-0002), no BFF, Spanish UI, design tokens from the prototype (navy, paper, gold; see `docs/prototype-map.md`). Tokens are httpOnly cookies the app never reads; use Angular's XSRF support (ADR-0006). To decide before scaffolding: design system (adapt residentialview-web), e2e coverage driven by `backend/usecase/`.

Split-ready: keep this directory free of `../` references except root contract docs.
