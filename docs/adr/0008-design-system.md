# ADR-0008: Design system

- **Status:** Accepted
- **Date:** 2026-11-04
- **Deciders:** Mauricio Flores
- **Amended by:** ADR-0020 (2026-12-07): the visual direction (paper/navy/gold becomes the look of V136's shell), the typeface (Inter becomes Arial) and the meaning of gold (the action blue). The rest of this ADR stands.
- **Amended by:** ADR-0024 (2026-12-08, Proposed): in the charts amendment, `chart-negative` (a loss) becomes a red that is neither the navy workspace's orange nor `danger` or `credit`, on every chart.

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
- **Confirmed by the user (2026-11-04):** typeface Inter, self-hosted, and the icon set Material Symbols Outlined (as in residentialview-web). The charts library is still undecided (decided 2026-12-01: "Amendment (2026-12-01)", below).

## Consequences
- `web/CLAUDE.md` and the `design-system` skill carry the rules; the skill's `references/` carries tokens, components and patterns.
- The prototype's fullscreen module takeovers, `alert()`/`confirm()` feedback and per-patch palettes are dropped, not ported.
- A future dark-mode contrast failure is a token bug, found by the script, not by a user.

## Amendment (2026-12-01): charts are our own SVG components

Status stays Accepted. Decided by the user on 2026-12-01, with the design of slice 11b ("charts", `backend/usecase/UseCase-REP.md`); it settles the one point the decision above left open.

**Context.** The first charts are few and simple: columns for ordered categories (the months of a year, the years, the five aging buckets) with at most one line on the same axis, and horizontal bars, ranked (the board's regions) or diverging around zero (the result by dimension). Every chart must follow the rules this ADR set for everything else: the tokens in both themes, WCAG 2.2 AA with a keyboard path and a table that says the same, amounts from integer cents formatted es-GT (ADR-0005), Spanish texts from the catalogue, and the print layout on the light theme (`patterns.md`, "Print"). The prototype has no chart library and no canvas; its bars are sized `div`s (`prototype-audit.md`).

**Options considered.**

1. **Our own SVG components in `@bba/ui`** (`bba-column-chart`, `bba-bar-chart`). No dependency. SVG is in the DOM: the marks read the CSS variables of the tokens, so the two themes and print need no JavaScript theming; each mark can take the focus and carry a name, and the table view is ordinary markup. Cost: we write and test the scales, the ticks, the tooltip and the keyboard ourselves, and every new form (a stacked bar, a scatter) is new code.
2. **Apache ECharts through `ngx-echarts`.** Every chart form exists. Cost: about 300 KB gzipped or more for the core and the charts used; it draws on a canvas by default (SVG is a renderer option), so colours are passed in JavaScript options and re-sent on a theme change, the marks are not focusable elements, its accessibility is a generated description rather than a keyboard path, and print needs the canvas re-rendered on the light theme.
3. **Chart.js through `ng2-charts`.** Smaller, about 70 KB gzipped. Cost: the same canvas limits as ECharts (colours in JavaScript, no focusable marks, an accessible name only through the canvas's fallback content, print re-rendered), and the line-on-columns and diverging forms need plugins or options of its own.

**Decision.** Option 1. Two components cover every chart the approved use cases ask for, and only option 1 gives tokens, both themes, the keyboard path and print through the same means as the rest of the system, with nothing added to the bundle. The method is the `dataviz` skill's (form first, colours by job, one axis, no number on every mark, the table view as the accessible twin), with BBA's own chart colours: new tokens `chart-*` that never reuse gold, the status colours or debit and credit, validated by that skill's `validate_palette.js` against BBA's card surfaces in both themes and by `contrast-check.py` (`foundations.md`, "Chart colours").

**Consequences.**

- `components.md` catalogues `bba-column-chart` and `bba-bar-chart` (built 2026-12-01, slice 11b: `bba-column-chart` in stage 1, 9da2912, first used in stage 2, 0b830ba; `bba-bar-chart` in stage 3, 069126e); `SKILL.md` no longer lists the charts library as undecided; `artifact/open-questions.md` item 9 is closed; `prototype-audit.md` maps the prototype's `div` bars to the two components; `tokens.json` gains the chart colours and `foundations.md` their section and inventory.
- A chart form the two components cannot draw is a change to the catalogue first, and a reason to look at a library again; this amendment does not forbid one later, it makes none needed now.
- Staleness check (2026-12-01): `docs/architecture/arquitectura-tecnica.md` names no chart library and no chart (searched "gráfic", "chart"), so it is not stale; `web/CLAUDE.md` names none either; `UseCase-REP.md`'s lines that deferred charts for want of a library were rewritten with slice 11b. The generated `web/projects/ui/src/styles/_tokens.scss` was regenerated from `tokens.json` (`export-css.py`) in the same change.
