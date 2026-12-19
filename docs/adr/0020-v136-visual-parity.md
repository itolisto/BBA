# ADR-0020: Visual parity with the prototype V136

- **Status:** Accepted (the decisions below were taken by the user on 2026-12-07; the three deviations from V136 listed under "Decision" are Claude's and wait for the user's review)
- **Date:** 2026-12-07
- **Deciders:** Mauricio Flores
- **Amended by:** ADR-0024 (accepted 2026-12-08): the look and the shell of V231 (the splash landing in place of the hero, Open Sans 800 for the rail titles and the splash, the navy rail footer and "Mi cuenta", no topbar, the boards full screen, the orange main action of the navy workspace, and since its stage 1g the menu: V231's 15 groups, order and labels in place of V136's). The rest of this ADR stands.
- **Amends:** ADR-0008 (design system): its visual direction, its typeface and the meaning of gold. The rest of ADR-0008 stands (Angular Material + CDK with a custom Material 3 theme, `bba-` components, tokens as the one source, light and dark, Material Symbols Outlined, the charts amendment).

## Context

ADR-0008 (2026-11-04) took the prototype's *original* paper, navy and gold look because the CSS of V52 contradicted itself across about fifty patches. On 2026-12-07 the user asked to mimic V136 more closely (`docs/prototype2/ASTRA_V136.html`, the reference since 2026-12-01).

A first reading of V136's CSS suggested orange primary buttons, `#103759` bars and Arial 15 px. Rendering V136 in Chromium (1280 px, 2026-12-07; shots and computed styles kept in the session scratchpad, summarised in `~/.claude/plans/`) showed that V136 has **three looks**:

- **A, the shell** (the home, the directories of suppliers and customers, sales, payables, the books, the journal, the audit log): a navy-gradient rail (276 px), a pale-blue page `#F7FAFE`, white cards with radius 18 and a soft shadow, a blue gradient hero, **blue** gradient primary buttons, a navy table header with small uppercase labels, green pills, a modal with grey bands and radius 20. It renders the system font stack at 14 px.
- **B, the fullscreen apps** (Compras, Tesorería, Inventarios, Precios): flat `#103759` bars, an **orange** primary, Arial 15 px, an internal sub-navigation. Not copied: module workspaces were declined (the pages stay routed).
- **C, the chart of accounts**: blue-grey with navy cards.

## Options considered

1. Keep ADR-0008's paper/navy/gold and mimic only V136's structure. Cost: the app would not look like the client's prototype, which is what the request is about.
2. Adopt look B (flat navy and orange). Cost: it is the look of four apps, not of the screens most users see, and it was read from CSS before it was seen.
3. Adopt look A, the shell. Cost: every colour token changes meaning, gold disappears, and the shared components (rail, button, table, card, dialog, page header) are restyled.

## Decision

Option 3, with the user's choices of 2026-12-07:

- **Look A**, measured on the rendered page. `tokens.json` carries the values; each token's `prototype` field names the V136 element it was measured on. Orange is not part of the palette.
- **Arial 15 px** (user decision, kept although V136's shell renders the system stack at 14 px). Inter is no longer loaded; its package, its `@font-face` and its `angular.json` asset entry are removed. Table cells use a 13.5 px token.
- **Kept although V136 lacks them:** the dark theme (surfaces were already navy; only the gold-derived tokens changed), the topbar, Material Symbols Outlined for icons, the permission-filtered menu, routed pages. The home page gets V136's blue hero; other pages keep a plain header.
- **Gold's meaning moves to the action blue.** The token names stay (`accent`, `accent-text`, `on-accent`, `accent-light`, `bg-selected`, `focus-ring`) so that about thirty files do not change; their values and meanings do. `accent` is the blue of the primary button (with `accent-top`, a gradient is two tokens), of links, of the selected mark and of the focus ring. `brand` stays the navy of titles and chrome. `variant="accent"` of `bba-button` becomes an alias of `filled`.
- **The rail's brand bar shows the signed-in company**, not "ASTRA" (the chrome stays tenant-neutral).
- **The menu follows V136's groups, order and labels**, with unbuilt entries shown greyed out as "Próximamente" (stage 2; the mapping table goes to the user first).

**Deviations from V136 (Claude's, for the user's review):**

1. The primary button's top stop is `#0A63F3`, not V136's `#1477FF`: white on `#1477FF` is 4.1:1, under the 4.5:1 the design system requires; `#0A63F3` is 5.1:1 (V136's own hero ends on it).
2. `border-control` is `#7A93AD`, not V136's `#BFD0DF` (1.6:1): a control's boundary must reach 3:1 (WCAG 1.4.11).
3. Arial has only regular and bold: the weights `medium` and `semibold` are set to 400 and 700, so nothing relies on a weight the face lacks.

Kept from ADR-0008 and not remeasured: the status colours (success, warning, danger, info), debit and credit, and the chart colours. V136's green pill `#17764F` on `#E7F5EE` is the same family as ours. The charts' blues now sit beside the action blue; they are validated against the same card surfaces as before (`#FFFFFF`, `#111F36`, unchanged) and are never used for buttons or links, so the charts amendment's rule (the chart colours never reuse the accent, a status or debit/credit) is read as "never the same value": `chart-series-2` `#2A78D6` differs from `accent` `#0756DA`.

## Consequences

- `tokens.json` (version 0.2.0), `foundations.md` (inventory, meanings), `SKILL.md`, `components.md`, `patterns.md`, `prototype-audit.md`, `accessibility.md` and `states.md` are updated in the stages of this track; the generated `_tokens.scss` is regenerated; the Design System artifact is republished in the last stage.
- `web/CLAUDE.md` ("Decided: ... paper/navy/gold ... Typeface Inter") is updated in the same change as this ADR. `docs/architecture/arquitectura-tecnica.md` names neither the palette nor the typeface (checked 2026-12-07); it is not stale.
- ADR-0008 gets a note pointing here; its "Visual direction", typeface and gold decisions are superseded by this ADR, the rest stands.
- Harder: V136 is not one look. Screens of looks B and C (a compras overlay, the chart of accounts) are not copied; if the user later wants them, that is a decision of its own.
- Each stage ends with screenshots against V136 for the user's review before it is merged.

## Amendment 1 (2026-12-19, V338:Q6, T-UI U3): the entry frame

**Proposed, for the user's review.**
- The sign-in frame takes V338's layout (ASTRA338 L8532-8611; measured 1020 × 575 px, 52 % / 48 %): a two-column card with the splash's brand panel (tokens `splash-*`, the client's image, the wordmark in Open Sans 800) and a white form panel. It stacks below `sm`.
- It still names no company, asks for the email and the password before any company (BR-AUTH-004, UC-AUTH-001 A1), shows no demo access and is shared by the five pages before sign-in.
- The rest of this ADR stands.

