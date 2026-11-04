# web

Angular frontend. **Not scaffolded yet** (design phase; see root `CLAUDE.md`).

Decided: Angular (ADR-0002), no BFF, Spanish UI. Session tokens are httpOnly cookies the app never reads; use Angular's XSRF support (ADR-0006). Design system (ADR-0008): paper/navy/gold, Angular Material + CDK with a custom theme, light and dark from day one. To decide before scaffolding: e2e coverage driven by `backend/usecase/`, typeface and icon set (both *Proposed*).

## Design system

The design system **is the `design-system` skill** (`.claude/skills/design-system/`): `SKILL.md` has the rules and procedure, `references/` has `tokens.json`, `foundations.md`, `components.md`, `patterns.md` and `prototype-audit.md` (why the prototype's styles were dropped), `scripts/` has the contrast check. Load it before any UI work. If `web/` becomes its own repo, the skill moves with it.

- Tokens only: no hex or rgb values, no ad hoc sizes, spacing or z-index, no `!important`.
- Components come from the catalogue (`bba-` prefix); add to the skill's `references/components.md` first.
- Both themes, every state, WCAG 2.2 AA. A colour change passes `python3 -I .claude/skills/design-system/scripts/contrast-check.py`.
- Accessible dialogs (focus trap, Escape, focus return), real labels, no `alert()`/`confirm()`/`prompt()`.

i18n: the API sends codes only (`backend/CLAUDE.md`, "Errors are codes, not text"; registry `backend/ERROR_CODES.md`). The web owns every user-facing string: one translation catalogue per language (Spanish first), keyed by error code and enum value, with `params` as interpolation values formatted by the web (`es-GT`, GTQ). Unknown code: show a generic localized message plus the `traceId`, and treat it as a bug.

Split-ready: keep this directory free of `../` references except root contract docs.
