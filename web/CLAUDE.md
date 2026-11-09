# web

Angular frontend. **Not scaffolded yet** (design phase; see root `CLAUDE.md`).

Decided: Angular (ADR-0002), no BFF, Spanish UI. Session tokens are httpOnly cookies the app never reads; use Angular's XSRF support (ADR-0006). Design system (ADR-0008): paper/navy/gold, Angular Material + CDK with a custom theme, light and dark from day one. Typeface Inter (self-hosted) and icon set Material Symbols Outlined are decided (ADR-0008). To decide before scaffolding: the test stack (ADR-0011, Proposed).

## API client

The typed client is **generated** from `backend/openapi.json` (ADR-0009); nobody hand-writes a client for an endpoint. Wire contract: `backend/API_CONVENTIONS.md`.

- One HTTP interceptor sends `If-Match` from the resource's `version`/`ETag` on every PATCH, DELETE and action, and `Idempotency-Key` (one UUID per user intention, reused on a retry) where the endpoint requires it.
- A `412 VERSION_CONFLICT` reloads the resource and asks the user to review; it never overwrites silently.
- A `401` on any call tries one refresh shared by all concurrent requests; a `401 AUTH_SESSION_EXPIRED` on refresh (4 h idle or 8 h absolute, ADR-0006) goes to sign-in and keeps the user's unsaved work where it can.
- Lists use the page shape of the API (`hasNext`, `nextCursor`); an unknown enum value is shown as its raw code.

## Design system

The design system **is the `design-system` skill** (`.claude/skills/design-system/`): `SKILL.md` has the principles, the non-negotiable rules, the decision tree and the Claude Design round-trip; `references/` has `tokens.json` (values), `foundations.md` (use, token inventory), `components.md` (catalogue, sizes, status tones, icons), `patterns.md`, `states.md`, `dialogs.md`, `destructive-actions.md`, `responsive.md`, `accessibility.md`, `review-checklist.md` and `prototype-audit.md` (why the prototype's styles were dropped); `scripts/` has `contrast-check.py` (pairs, inventory), `design-audit.sh` (grep audit of UI code) and `export-design-system.py` (the Design System artifact). Load it before any UI work. If `web/` becomes its own repo, the skill moves with it.

- Tokens only: no hex or rgb values, no ad hoc sizes, spacing or z-index, no `!important`.
- Components come from the catalogue (`bba-` prefix); add to the skill's `references/components.md` first.
- Both themes, every state, WCAG 2.2 AA. A colour change passes `python3 -I .claude/skills/design-system/scripts/contrast-check.py` and regenerates the inventory.
- Accessible dialogs (focus trap, Escape, focus return), real labels, no `alert()`/`confirm()`/`prompt()`.
- Before finishing UI work: `bash .claude/skills/design-system/scripts/design-audit.sh -v <changed paths>` adds zero hits.

i18n: the API sends codes only (`backend/CLAUDE.md`, "Errors are codes, not text"; registry `backend/ERROR_CODES.md`). The web owns every user-facing string: one translation catalogue per language (Spanish first), keyed by error code and enum value, with `params` as interpolation values formatted by the web (`es-GT`, GTQ). Unknown code: show a generic localized message plus the `traceId`, and treat it as a bug.

Split-ready: keep this directory free of `../` references except root contract docs.
