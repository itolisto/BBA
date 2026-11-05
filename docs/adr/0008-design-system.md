# ADR-0008: Design system

- **Status:** Accepted
- **Date:** 2026-11-04
- **Deciders:** Mauricio Flores

## Context
An audit of the ASTRA V52 prototype found no design system: 72 style blocks, 1,910 distinct hex colours, 66 font sizes, 14 button families, 12 status pills, 9 tab styles, no dark mode, no loading indicators, no accessible dialog (details: `.claude/skills/design-system/references/prototype-audit.md`). Angular is the frontend (ADR-0002). `residentialview-web` already runs Angular 21 with Angular Material, CDK and a documented design-system skill.

## Options considered
1. Extract the design from the prototype CSS: not possible, the CSS contradicts itself across patches.
2. Design a system from the prototype's intent, built on Angular Material + CDK with a custom theme.
3. CDK only with fully custom components, or another library such as PrimeNG.

## Decision
Option 2.

- **Visual direction:** the prototype's original look: warm paper surfaces, navy ink, gold accent (not the blue the later patches switched to).
- **Foundation:** Angular Material + CDK with a custom Material 3 theme; `bba-` wrapper components for anything the app uses more than once.
- **Light and dark from day one.** Every colour is a semantic token with a light and a dark value; print stays light.
- **Tokens are the single source of truth:** `.claude/skills/design-system/references/tokens.json`. Contrast is checked by `.claude/skills/design-system/scripts/contrast-check.py` (WCAG AA) and must pass before a token change is accepted.
- **Rules for application code:** no hex or rgb values, no `!important`, no ad hoc sizes, spacing or z-index; every state (loading, empty, error, disabled) designed.
- **Confirmed by the user (2026-11-04):** typeface Inter, self-hosted, and the icon set Material Symbols Outlined (as in residentialview-web). The charts library is still undecided.

## Consequences
- `web/CLAUDE.md` and the `design-system` skill carry the rules; the skill's `references/` carries tokens, components and patterns.
- The prototype's fullscreen module takeovers, `alert()`/`confirm()` feedback and per-patch palettes are dropped, not ported.
- A future dark-mode contrast failure is a token bug, found by the script, not by a user.
